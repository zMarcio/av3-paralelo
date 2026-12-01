# Análise comparativa de algoritmos com uso de paralelismo

**Contagem de palavras em Java: SerialCPU × ParallelCPU (pool de threads) × ParallelGPU (OpenCL/JOCL)**

> **Autor:** Márcio Lima
> **Repositório:** https://github.com/zMarcio/av3-paralelo

---

## Resumo

Este trabalho compara três implementações em Java de um mesmo problema: contar quantas vezes uma palavra aparece em um texto. São elas uma versão **serial na CPU**, uma versão **paralela na CPU** com pool de threads (`ExecutorService`) e uma versão **paralela na GPU** com OpenCL (biblioteca JOCL 2.0.4). Desenvolvemos um framework de teste que executa as três versões sobre cinco conjuntos de dados, de 0,9 a 43 milhões de caracteres, com duas palavras de frequências bem diferentes. O framework também varia o número de threads (1 a 24) e o tamanho do work-group da GPU (32 a 256) e coleta 10 amostras por configuração, depois de descartar 3 execuções de aquecimento. Os resultados ficam em CSV (`resultados/`) e os gráficos são gerados em Java2D/Swing (`graficos/`).

Nas três versões, as contagens foram idênticas em todas as 120 configurações. No processador testado (Intel Core i5-1235U, 12 threads lógicas), a **ParallelCPU** (24 threads) ficou entre **3,7× e 5,4× de speedup** sobre a versão serial, com os maiores ganhos nos textos maiores. A **ParallelGPU** (Intel Iris Xe integrada, work-group de 128) ficou entre **1,7× e 3,0×** quando se mede o tempo total. Se contarmos apenas o kernel, ela chega a 4,4×–6,1×, ou seja, cerca de metade (47–59 %) do tempo da GPU é gasta fora do kernel, criando os buffers e copiando o texto para o dispositivo. Para textos pequenos, o custo fixo de inicializar o OpenCL (≈ 50–190 ms) faz a GPU perder até para a versão serial.

## 1. Introdução

A contagem de ocorrências de uma palavra é um problema **embaraçosamente paralelo**: dividido o texto em partes, cada parte pode ser contada de forma independente e os resultados parciais são somados no final (padrão *map-reduce*). A tarefa faz pouquíssimo cálculo por byte lido, então o desempenho tende a depender mais da **memória** do que da capacidade de processamento. Isso a torna um bom caso para observar quando o paralelismo compensa e quando os custos extras (criar tarefas, sincronizar, transferir dados para a GPU) passam a dominar.

### 1.1 Regra de contagem (comum aos três métodos)

Para que as três versões fossem comparáveis, todas seguem exatamente a mesma definição de "palavra", implementada em `TextoUtil` e replicada no kernel OpenCL:

* **Caractere de palavra:** letra ASCII, dígito ou letra latina acentuada (U+00C0–U+024F, exceto `×` e `÷`). Isso é importante porque um dos textos está em espanhol.
* **Qualquer outro caractere separa palavras:** espaço, pontuação, apóstrofo, aspas e `_`. Assim, `whale's` conta como `whale` + `s`, e `_whale_` (itálico do Gutenberg) conta como `whale`.
* **Maiúsculas e minúsculas são equivalentes:** `The`, `THE` e `the` contam igual.
* A palavra buscada deve ser uma única palavra. Se contiver um separador, o programa recusa.

### 1.2 Métodos implementados

| Método | Classe | Abordagem |
|---|---|---|
| **SerialCPU** | `SerialCPU.java` | Um único laço percorre o texto, pula separadores, delimita cada palavra e a compara (sem diferenciar maiúsculas) com a palavra buscada. |
| **ParallelCPU** | `ParallelCPU.java` | Um `Executors.newFixedThreadPool(t)` recebe `t` tarefas. Cada tarefa conta uma fatia de `n/t` caracteres usando o mesmo laço da versão serial. O fim de cada fatia é deslocado até o próximo separador, para não cortar palavras. Os `Future<Integer>` são somados no final. |
| **ParallelGPU** | `ParallelGPU.java` | O texto (UTF-16, `ushort`) é copiado para a GPU e cada *work-item* testa uma posição `i`: há ocorrência quando `texto[i-1]` e `texto[i+m]` são separadores e os `m` caracteres coincidem. Cada work-group soma seus acertos por **redução em memória local** (`__local`, `barrier`), e o host soma os parciais dos grupos. |

A saída segue o formato pedido no enunciado:

```
$ ./run.sh Amostras/MobyDick-217452.txt whale
Arquivo: MobyDick-217452.txt (1.260.539 caracteres) | palavra: "whale"

SerialCPU: 1244 ocorrências em 9,251 ms
ParallelCPU: 1244 ocorrências em 28,801 ms (12 threads)
ParallelGPU: 1244 ocorrências em 65,803 ms [GPU: Intel(R) Iris(R) Xe Graphics | setup 55,4 ms, kernel 2,743 ms]
```

Nessa execução avulsa, cada método roda **uma única vez, com a JVM "fria"**. O tempo da ParallelCPU mede só a contagem (o pool já está criado), enquanto o da GPU inclui a inicialização do OpenCL e a compilação do kernel, como no exemplo do enunciado. As medições confiáveis estão na seção 3, feitas pelo `Benchmark`.

### 1.3 Abordagem do trabalho

1. Implementar os três métodos com a mesma regra de tokenização e conferir que produzem a mesma contagem. A contagem também foi validada externamente com `rg`, chegando a 1244 ocorrências de "whale" em Moby Dick.
2. Desenvolver um **framework de teste** (`Benchmark.java`) que varre conjuntos de dados × palavras × configurações, faz aquecimento da JVM, mede com `System.nanoTime()` e grava os CSVs.
3. Variar o **tamanho** e a **natureza** das entradas, o **número de threads** e o **tamanho do work-group** da GPU.
4. Calcular as estatísticas descritivas, gerar os gráficos e discutir os padrões observados.

## 2. Metodologia

### 2.1 Ambiente de execução

| Item | Valor |
|---|---|
| CPU | 12th Gen Intel Core i5-1235U: 2 núcleos P (com Hyper-Threading) + 8 núcleos E = 10 núcleos / **12 threads lógicas** |
| GPU | Intel Iris Xe Graphics (integrada, compartilha a RAM com a CPU), OpenCL via `intel-compute-runtime` |
| Memória | 15 GiB |
| SO | Fedora Linux 43, kernel 7.3.4 |
| JVM | OpenJDK 25.0.5, `-Xmx3g` |
| OpenCL (Java) | JOCL 2.0.4 (`lib/jocl-2.0.4.jar`) |

O arquivo [`resultados/ambiente.txt`](resultados/ambiente.txt) é gerado a cada execução do benchmark.

### 2.2 Conjuntos de dados

| Conjunto | Tipo | Caracteres | Idioma / natureza |
|---|---|---:|---|
| `Dracula` | original (Amostras) | 881.021 | inglês, romance epistolar |
| `MobyDick` | original (Amostras) | 1.260.539 | inglês, vocabulário náutico ("whale") |
| `DonQuixote` | original (Amostras) | 2.168.073 | **espanhol** (*Don Quijote*, Gutenberg #2000), com acentos |
| `Todos_x1` | sintético | 4.309.636 | concatenação dos três livros |
| `Todos_x10` | sintético | 43.096.360 | concatenação ×10 (≈ 86 MB em memória como UTF-16) |

Os conjuntos sintéticos são montados em memória pelo próprio benchmark e servem para estender a faixa de tamanhos em quase duas ordens de grandeza. Foram usadas duas palavras com **naturezas diferentes**:

* **`the`**: muito frequente em inglês (230 mil ocorrências em `Todos_x10`) e quase ausente no texto em espanhol (188, quase todas na licença do Gutenberg);
* **`whale`**: frequente apenas em Moby Dick (1244), e 0 ou 1 vez nos demais.

### 2.3 Protocolo de medição

* Antes de qualquer medição, os métodos rodam 5 vezes para que o compilador JIT otimize o código.
* Para cada combinação (conjunto × palavra × método × configuração): **3 execuções de aquecimento descartadas** e depois **10 amostras medidas** (o enunciado pede no mínimo 3).
* Os tempos são medidos com `System.nanoTime()` e incluem apenas a contagem. A leitura do arquivo fica de fora, pois é igual para os três métodos.
* **ParallelCPU:** o pool é criado uma vez e reaproveitado. O tempo inclui o particionamento, a submissão das tarefas e a junção dos `Future`. Configurações testadas: **t = 1, 2, 4, 6, 8, 12 e 24 threads**. Com 24 threads há sobreinscrição: 2 threads por núcleo lógico.
* **ParallelGPU:** contexto, fila e compilação do kernel são feitos uma vez (*setup*, medido à parte). O **tempo total** de cada amostra inclui criar os buffers e copiar o texto para a GPU, executar o kernel e ler os resultados parciais. O **tempo de kernel** vem do *profiling* de eventos do OpenCL (`CL_PROFILING_COMMAND_START/END`). Tamanhos de work-group testados: **32, 64, 128 e 256**.
* Total: 5 conjuntos × 2 palavras × 12 configurações × 10 amostras = **1200 medições** ([`resultados/resultados.csv`](resultados/resultados.csv)).

### 2.4 Análise estatística

Para cada configuração, `Estatistica.java` calcula: **média, desvio-padrão amostral, mínimo, máximo, mediana, coeficiente de variação (CV = dp/média)** e o **intervalo de confiança de 95 %** da média, usando *t* de Student com n − 1 = 9 graus de liberdade (t = 2,262). A partir das médias são derivados:

* **Speedup** = T<sub>serial</sub> / T<sub>método</sub> (no mesmo conjunto e com a mesma palavra);
* **Eficiência** = speedup / número de threads (apenas para a ParallelCPU).

Tudo isso é gravado em [`resultados/resumo.csv`](resultados/resumo.csv). O CV mediano foi de **6 %**. Os maiores valores, até 35 %, aparecem nas medições abaixo de 1,5 ms, em que interrupções do sistema operacional têm peso relativo grande. Por isso, as comparações foram feitas sempre considerando os intervalos de confiança.

### 2.5 Arquivos CSV gerados

| Arquivo | Conteúdo |
|---|---|
| `resultados/resultados.csv` | uma linha por amostra: `metodo, config, threads, local, conjunto, tipo, tamanho_chars, palavra, amostra, ocorrencias, tempo_ms, tempo_kernel_ms` |
| `resultados/resumo.csv` | uma linha por configuração: estatísticas, `speedup_vs_serial` e `eficiencia` |
| `resultados/ambiente.txt` | hardware, JVM, dispositivo OpenCL e parâmetros da execução |

## 3. Resultados e Discussão

Os oito gráficos abaixo foram gerados automaticamente pelo `Benchmark` (classes `Grafico` e `Graficos`, em Java2D, sem bibliotecas externas). Eles também podem ser vistos de forma interativa na interface Swing (`./run.sh gui`). Nos gráficos, "ParallelCPU" e "ParallelGPU" usam a configuração com **maior speedup médio** entre os conjuntos (calculado com a palavra `the`): t = 24 e local = 128.

### 3.1 Tempo dos três métodos

![Tempo médio por método](graficos/01_tempo_por_metodo.png)

**Tabela 1.** Tempo médio ± IC 95 % (ms), palavra `the`:

| Conjunto | Caracteres | Ocorrências | SerialCPU | ParallelCPU t=12 | ParallelCPU t=24 | ParallelGPU total (local=128) | GPU só kernel |
|---|---:|---:|---:|---:|---:|---:|---:|
| Dracula | 881.021 | 8.104 | 2,52 ± 0,04 | 0,82 ± 0,04 | 0,64 ± 0,08 | 1,28 ± 0,29 | 0,54 |
| MobyDick | 1.260.539 | 14.727 | 3,32 ± 0,05 | 0,98 ± 0,12 | 0,84 ± 0,07 | 1,79 ± 0,07 | 0,76 |
| DonQuixote | 2.168.073 | 188 | 6,21 ± 0,22 | 1,46 ± 0,07 | 1,36 ± 0,04 | 2,49 ± 0,09 | 1,01 |
| Todos_x1 | 4.309.636 | 23.019 | 12,34 ± 0,38 | 2,92 ± 0,53 | 3,13 ± 0,36 | 4,59 ± 0,09 | 2,16 |
| Todos_x10 | 43.096.360 | 230.190 | 121,00 ± 0,97 | 23,20 ± 2,01 | 22,94 ± 0,69 | 40,59 ± 0,80 | 21,67 |

**Tabela 2.** Tempo médio ± IC 95 % (ms), palavra `whale`:

| Conjunto | Ocorrências | SerialCPU | ParallelCPU t=12 | ParallelCPU t=24 | ParallelGPU total (local=128) | GPU só kernel |
|---|---:|---:|---:|---:|---:|---:|
| Dracula | 1 | 2,55 ± 0,18 | 0,69 ± 0,04 | 0,68 ± 0,03 | 1,53 ± 0,21 | 0,49 |
| MobyDick | 1.244 | 3,33 ± 0,16 | 1,28 ± 0,32 | 0,90 ± 0,10 | 1,92 ± 0,17 | 0,70 |
| DonQuixote | 0 | 6,81 ± 0,85 | 1,77 ± 0,08 | 1,61 ± 0,19 | 2,77 ± 0,34 | 1,23 |
| Todos_x1 | 1.245 | 11,65 ± 0,24 | 2,24 ± 0,08 | 2,16 ± 0,09 | 4,82 ± 0,47 | 2,17 |
| Todos_x10 | 12.450 | 118,09 ± 0,59 | 21,67 ± 1,26 | 21,96 ± 0,81 | 39,43 ± 0,53 | 20,10 |

Em todos os conjuntos, a ordem foi **ParallelCPU < ParallelGPU < SerialCPU**, e os intervalos de confiança não se sobrepõem.

### 3.2 Efeito do tamanho da entrada

![Tempo x tamanho](graficos/02_tempo_vs_tamanho.png)

* A versão serial cresce de forma **linear** com o tamanho, como esperado de um algoritmo O(n): ≈ 2,8 ns por caractere, de 2,5 ms para 0,88 M caracteres a 121 ms para 43 M (49× mais dados, 48× mais tempo).
* Para entradas pequenas, os custos fixos das versões paralelas (submeter tarefas, criar buffers, enfileirar o kernel) pesam mais. Por isso o ganho é menor em `Dracula` do que em `Todos_x10`.
* A curva "GPU só kernel" fica praticamente sobre a da ParallelCPU. A diferença entre "GPU total" e "GPU só kernel" é o custo de transferência, que cresce junto com o texto.

### 3.3 Speedup em relação à versão serial

![Speedup](graficos/03_speedup.png)

* A **ParallelCPU** (t = 24) obteve entre **3,7× e 5,4×** considerando as duas palavras (3,9× a 5,3× só com `the`), e o ganho aumenta com o tamanho do texto.
* A **ParallelGPU (total, local = 128)** obteve entre **1,7× e 3,0×** (com local = 32, o máximo chega a 3,2×). Se contarmos apenas o kernel, o speedup seria de 4,4× a 6,1×, ligeiramente acima da CPU em alguns conjuntos. A diferença entre as duas barras verde/laranja mostra que **cerca de metade (47–59 %) do tempo da GPU é gasta fora do kernel**, principalmente criando buffers e copiando o texto: em `Todos_x10`, são ≈ 19 ms fora do kernel contra 21,7 ms de kernel.

### 3.4 Variação do número de núcleos/threads (ParallelCPU)

Para simular diferentes quantidades de núcleos disponíveis, variamos o **número de threads do pool** (t). O sistema operacional continua livre para escalonar essas threads em qualquer um dos 12 núcleos lógicos, já que não fixamos afinidade de CPU (por exemplo, com `taskset`). Assim, t = 4 significa "no máximo 4 núcleos trabalhando ao mesmo tempo", e não 4 núcleos físicos específicos.

![Speedup x threads](graficos/04_speedup_threads.png)

![Eficiência x threads](graficos/05_eficiencia_threads.png)

**Tabela 3.** Speedup (eficiência) da ParallelCPU, palavra `the`:

| Conjunto | t=1 | t=2 | t=4 | t=6 | t=8 | t=12 | t=24 |
|---|---:|---:|---:|---:|---:|---:|---:|
| Dracula | 0,92× (92 %) | 1,16× (58 %) | 2,13× (53 %) | 2,54× (42 %) | 2,13× (27 %) | 3,09× (26 %) | 3,92× (16 %) |
| MobyDick | 0,95× (95 %) | 1,62× (81 %) | 1,99× (50 %) | 2,33× (39 %) | 3,34× (42 %) | 3,39× (28 %) | 3,94× (16 %) |
| DonQuixote | 1,03× (103 %) | 1,72× (86 %) | 2,32× (58 %) | 2,72× (45 %) | 3,47× (43 %) | 4,25× (35 %) | 4,57× (19 %) |
| Todos_x1 | 1,00× (100 %) | 1,87× (94 %) | 2,30× (58 %) | 3,14× (52 %) | 3,84× (48 %) | 4,22× (35 %) | 3,95× (16 %) |
| Todos_x10 | 1,02× (102 %) | 1,86× (93 %) | 2,85× (71 %) | 3,85× (64 %) | 4,70× (59 %) | 5,22× (43 %) | 5,27× (22 %) |

O que se observa:

1. **Com t = 1, o pool não ajuda.** O tempo é igual ao serial ou até um pouco pior (0,92×), porque se paga o custo de submeter a tarefa e esperar o `Future` sem nenhum paralelismo.
2. **De 1 para 2 threads, o ganho é quase ideal** nos textos grandes (1,86×–1,87×, eficiência > 90 %).
3. **A eficiência cai de forma contínua a partir de 4 threads.** Há três causas para isso:
   * **Arquitetura híbrida:** o i5-1235U tem apenas 2 núcleos de alto desempenho (P) e 8 núcleos de eficiência (E), mais lentos. Como as fatias têm o mesmo tamanho, as threads que caem nos núcleos E terminam por último e determinam o tempo total (**desbalanceamento de carga**). Isso explica por que t = 24 às vezes supera t = 12: fatias menores reduzem o tempo ocioso de quem termina primeiro.
   * **Hyper-Threading:** os 12 "núcleos" são 10 núcleos físicos; as duas threads de um núcleo P disputam as mesmas unidades de execução.
   * **Gargalo de memória:** a contagem lê ~2 bytes e faz poucas instruções por caractere. Com muitas threads, o limite passa a ser a largura de banda da RAM de um notebook, e não o processamento. O speedup estabiliza em ≈ 5,2–5,3× a partir de 12 threads.
4. **Quanto maior o texto, melhor a escalabilidade:** com 4 threads, a eficiência vai de 53 % (`Dracula`) para 71 % (`Todos_x10`), porque o custo fixo de coordenação é diluído.

### 3.5 Configuração da GPU (tamanho do work-group)

![Work-group](graficos/06_gpu_work_group.png)

**Tabela 4.** ParallelGPU, palavra `the`, tempo total / tempo de kernel (ms):

| Conjunto | local=32 | local=64 | local=128 | local=256 |
|---|---:|---:|---:|---:|
| Dracula | 2,45 / 1,30 | 1,61 / 0,70 | 1,28 / 0,54 | 1,45 / 0,57 |
| MobyDick | 1,91 / 0,63 | 1,82 / 0,66 | 1,79 / 0,76 | 1,88 / 0,78 |
| DonQuixote | 2,73 / 1,10 | 2,61 / 0,95 | 2,49 / 1,01 | 2,93 / 1,11 |
| Todos_x1 | 4,82 / 2,31 | 4,81 / 2,10 | 4,59 / 2,16 | 4,98 / 2,45 |
| Todos_x10 | 37,43 / 16,96 | 39,03 / 19,38 | 40,59 / 21,67 | 42,81 / 23,88 |

O tamanho do work-group tem efeito pequeno nos textos menores; as diferenças ficam quase todas dentro do IC 95 %. No maior texto há uma tendência clara: **grupos menores são mais rápidos** (kernel de 17,0 ms com 32 contra 23,9 ms com 256). Isso acontece porque a redução em memória local executa log<sub>2</sub>(local) etapas, cada uma com uma barreira (`barrier`) que sincroniza o grupo inteiro, além de uma barreira inicial. Com 256, são 9 barreiras por grupo; com 32, são 6. Como o trabalho útil por work-item é mínimo, esse custo de sincronização aparece no tempo.

### 3.6 Custo de transferência e de inicialização da GPU

![Transferência](graficos/07_gpu_transferencia.png)

* **Transferência:** em todos os conjuntos, o tempo total é cerca de 2× o tempo do kernel. Mesmo sendo uma GPU **integrada**, que usa a mesma RAM da CPU, a implementação usa `CL_MEM_COPY_HOST_PTR`, então o driver faz uma cópia física do texto (86 MB em `Todos_x10`).
* **Inicialização:** escolher a plataforma, criar o contexto e a fila e compilar o kernel custou **47,5 ms** no benchmark e **193 ms** na primeira execução "fria" do `Main`, que inclui carregar o driver. Esse valor é maior que o tempo serial completo de qualquer um dos três livros (2,5–6,8 ms). **Para uma única consulta em um texto pequeno, a GPU é a opção mais lenta.** Esse é o mesmo fenômeno mostrado no exemplo do enunciado (ParallelGPU: 2705 ms).

### 3.7 Natureza dos dados (palavra buscada e idioma)

![Palavras](graficos/08_palavras.png)

* **O tempo praticamente não depende de qual palavra é buscada nem de quantas vezes ela aparece.** Comparando `the` (230.190 ocorrências) com `whale` (12.450) em `Todos_x10`, os tempos seriais foram 121,0 ± 1,0 ms e 118,1 ± 0,6 ms, uma diferença de apenas 2,4 %. O custo dominante é **percorrer e tokenizar** todos os caracteres, o que é feito de qualquer forma; a comparação só acontece para palavras do mesmo tamanho, e o incremento do contador é desprezível. Na GPU vale o mesmo: cada work-item faz o mesmo trabalho, haja acerto ou não.
* O **texto em espanhol** (`DonQuixote`) não mudou o comportamento: os tempos seguem a mesma reta tempo × tamanho dos textos em inglês. Como o tratamento de letras acentuadas é idêntico nas três versões, as contagens coincidiram também nesse texto.

### 3.8 Síntese

| Cenário | Melhor escolha nesta máquina | Por quê |
|---|---|---|
| Texto pequeno, consulta única | **SerialCPU** ou ParallelCPU | o setup do OpenCL (≥ 47 ms) é 7–70× o tempo da contagem |
| Muitas consultas / textos grandes, só CPU | **ParallelCPU com 8–12 threads** | 4,7–5,4× de speedup; acima de 12 threads não há ganho |
| GPU com o texto já residente no dispositivo | **ParallelGPU** | o kernel sozinho iguala ou supera a CPU paralela, mas só compensa se a transferência e o setup forem amortizados (várias buscas sobre o mesmo buffer) |

## 4. Conclusão

Os três algoritmos foram implementados com uma regra de contagem única e produziram **contagens idênticas em todas as 1200 medições**. O framework de teste mostrou que:

1. **O paralelismo em CPU é a opção mais vantajosa** para este problema neste hardware, com até **5,4×** de speedup. O ganho é limitado pela arquitetura híbrida (núcleos P e E), pelo Hyper-Threading e, principalmente, pela largura de banda da memória, já que o problema faz pouco cálculo por byte lido.
2. **A GPU integrada acelera o cálculo, mas não o processo como um todo.** O kernel sozinho é tão rápido quanto 24 threads de CPU, mas a cópia do texto dobra o tempo e a inicialização do OpenCL o torna inviável para consultas isoladas em textos pequenos. Para um problema *memory-bound* como este, a GPU só compensa quando o custo de transferência é amortizado, por exemplo ao fazer várias buscas sobre o mesmo buffer ou ao usar memória compartilhada (`CL_MEM_USE_HOST_PTR`/SVM) em GPUs integradas.
3. **O tamanho dos dados determina quando o paralelismo compensa:** em textos de ~1 M caracteres os custos fixos consomem boa parte do ganho, enquanto em 43 M caracteres a escalabilidade é bem melhor. A **natureza** dos dados (palavra rara ou frequente, inglês ou espanhol) quase não influenciou o tempo.
4. Configurações "maiores" nem sempre são melhores: mais threads que núcleos lógicos e work-groups maiores não trouxeram ganho e, em alguns casos, pioraram o tempo.

Como trabalhos futuros, sugerimos: evitar a cópia na GPU integrada (`CL_MEM_USE_HOST_PTR`), usar divisão dinâmica do trabalho na CPU (*work stealing* com `ForkJoinPool`/`parallelStream`) para compensar os núcleos E e repetir o experimento em uma GPU dedicada, com maior largura de banda de memória.

## 5. Referências

1. GOETZ, B. et al. *Java Concurrency in Practice*. Addison-Wesley, 2006.
2. ORACLE. *Java SE 25 API: `java.util.concurrent.ExecutorService`*. Disponível em: <https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/util/concurrent/ExecutorService.html>.
3. KHRONOS GROUP. *The OpenCL Specification, version 3.0*. Disponível em: <https://registry.khronos.org/OpenCL/>.
4. HUTTER, M. *JOCL: Java bindings for OpenCL*, versão 2.0.4. Disponível em: <http://www.jocl.org/>.
5. GASTER, B. et al. *Heterogeneous Computing with OpenCL*. Morgan Kaufmann, 2. ed., 2013.
6. AMDAHL, G. M. Validity of the single processor approach to achieving large scale computing capabilities. *AFIPS Conference Proceedings*, v. 30, p. 483–485, 1967.
7. INTEL. *Intel Core i5-1235U Processor: Specifications*. Disponível em: <https://ark.intel.com/>.
8. PROJECT GUTENBERG. *Dracula* (#345), *Moby Dick* (#2701) e *Don Quijote* (#2000). Disponível em: <https://www.gutenberg.org/>.

## 6. Como executar

### 6.1 Requisitos

* **JDK 17 ou superior** (testado com OpenJDK 25).
* **Biblioteca JOCL 2.0.4**, que **já está no repositório em `lib/jocl-2.0.4.jar`**. Não é preciso baixar nada: o JAR já traz as bibliotecas nativas para Windows x64, Linux x64 e macOS (x64/arm64) e as extrai sozinho. Ele só precisa estar no *classpath*; os scripts já fazem isso.
* **Para a versão GPU:** um driver/runtime OpenCL instalado no sistema.
  * Windows: o driver de vídeo da Intel/NVIDIA/AMD já inclui o OpenCL.
  * Linux (Fedora), GPU Intel: `sudo dnf install intel-compute-runtime ocl-icd`
  * Linux (Ubuntu/Debian), GPU Intel: `sudo apt install intel-opencl-icd ocl-icd-libopencl1`
  * Sem GPU/driver, o programa **não quebra**: a ParallelGPU aparece como "indisponível" e as outras versões rodam normalmente.

### 6.2 Estrutura

```
├── Amostras/                 # textos de entrada (.txt)
├── lib/jocl-2.0.4.jar        # biblioteca OpenCL para Java (manter nesta pasta!)
├── src/contagem/
│   ├── TextoUtil.java        # regras de tokenização comuns
│   ├── SerialCPU.java        # método serial
│   ├── ParallelCPU.java      # método paralelo (pool de threads)
│   ├── ParallelGPU.java      # método paralelo OpenCL (kernel + host)
│   ├── Main.java             # execução simples: arquivo + palavra
│   ├── Benchmark.java        # framework de teste -> CSV + gráficos
│   ├── Estatistica.java      # média, dp, mediana, CV, IC 95 %
│   ├── Resumo.java           # leitura/escrita do resumo.csv
│   ├── Grafico.java          # gráfico de barras/linhas em Java2D/Swing
│   ├── Graficos.java         # monta os 8 gráficos da análise
│   └── InterfaceSwing.java   # interface gráfica (extra)
├── resultados/               # CSVs gerados
├── graficos/                 # PNGs gerados
├── build.sh / build.bat      # compilação
└── run.sh / run.bat          # execução
```

### 6.3 Comandos

Linux/macOS:

```bash
./build.sh                                             # compila para bin/
./run.sh Amostras/MobyDick-217452.txt whale            # 3 métodos, threads = núcleos
./run.sh Amostras/Dracula-165307.txt Dracula 4         # com 4 threads
./run.sh benchmark                                     # bateria completa (~20 s) -> resultados/ e graficos/
./run.sh benchmark --amostras 5 --palavras the,love --threads 1,2,4 --locais 64,256 --repeticoes 1
./run.sh gui                                           # interface Swing (executar + gráficos)
```

Windows: `build.bat`, `run.bat Amostras\MobyDick-217452.txt whale`, `run.bat benchmark` (aceita as mesmas opções, ex.: `run.bat benchmark --threads 1,2,4`), `run.bat gui`.

Manualmente (qualquer SO; no Windows troque `:` por `;`):

```bash
javac -encoding UTF-8 -d bin -cp lib/jocl-2.0.4.jar src/contagem/*.java
java -cp "bin:lib/jocl-2.0.4.jar" contagem.Main Amostras/MobyDick-217452.txt whale
```

**IDE (Eclipse/IntelliJ/NetBeans):** marque `src` como pasta de código-fonte, adicione `lib/jocl-2.0.4.jar` como biblioteca do projeto (*Build Path → Add JARs* / *Project Structure → Libraries*) e execute `contagem.Main` (com argumentos), `contagem.Benchmark` ou `contagem.InterfaceSwing`, sempre com a **raiz do projeto como diretório de trabalho**, para que as pastas `Amostras/`, `resultados/` e `graficos/` sejam encontradas.

## 7. Anexos: códigos das implementações

Os arquivos completos estão em [`src/contagem/`](src/contagem/). A seguir, os três métodos analisados.


### 7.1 TextoUtil.java — regra de tokenização comum

```java
package contagem;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Regras de tokenização compartilhadas pelos três métodos (SerialCPU,
 * ParallelCPU e ParallelGPU). O kernel OpenCL em {@link ParallelGPU}
 * replica exatamente estas mesmas regras, garantindo que as três versões
 * produzam a mesma contagem.
 *
 * <ul>
 *   <li>Caractere de palavra: letra ASCII, dígito ou letra latina acentuada
 *       (U+00C0..U+024F, exceto × e ÷).</li>
 *   <li>Qualquer outro caractere (espaço, pontuação, apóstrofo, aspas...)
 *       separa palavras. Assim, "whale's" conta como "whale" + "s".</li>
 *   <li>A comparação ignora maiúsculas/minúsculas (ASCII e Latin-1).</li>
 * </ul>
 */
public final class TextoUtil {

    private TextoUtil() {
    }

    public static boolean ehLetra(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || (c >= 0xC0 && c <= 0x24F && c != 0xD7 && c != 0xF7);
    }

    public static char minuscula(char c) {
        if (c >= 'A' && c <= 'Z') {
            return (char) (c + 32);
        }
        if (c >= 0xC0 && c <= 0xDE && c != 0xD7) {
            return (char) (c + 32);
        }
        return c;
    }

    /** Lê o arquivo como UTF-8 (bytes inválidos são substituídos). */
    public static char[] carregar(Path arquivo) throws IOException {
        byte[] bytes = Files.readAllBytes(arquivo);
        return new String(bytes, StandardCharsets.UTF_8).toCharArray();
    }

    /** Normaliza a palavra buscada; ela deve conter apenas caracteres de palavra. */
    public static char[] normalizarPalavra(String palavra) {
        String p = palavra == null ? "" : palavra.strip();
        if (p.isEmpty()) {
            throw new IllegalArgumentException("A palavra buscada não pode ser vazia.");
        }
        char[] r = new char[p.length()];
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (!ehLetra(c)) {
                throw new IllegalArgumentException("A palavra \"" + palavra
                        + "\" contém um separador ('" + c + "'). Informe uma única palavra.");
            }
            r[i] = minuscula(c);
        }
        return r;
    }
}
```

### 7.2 SerialCPU.java

```java
package contagem;

/**
 * Versão serial na CPU: um único laço percorre o texto palavra por palavra
 * e compara cada uma com a palavra buscada.
 */
public final class SerialCPU {

    private SerialCPU() {
    }

    public static int contar(char[] texto, char[] palavra) {
        return contarIntervalo(texto, 0, texto.length, palavra);
    }

    /**
     * Conta as ocorrências de {@code palavra} entre as posições [ini, fim).
     * Também é usado por cada tarefa da versão {@link ParallelCPU}.
     */
    static int contarIntervalo(char[] texto, int ini, int fim, char[] palavra) {
        int contagem = 0;
        int m = palavra.length;
        int i = ini;
        while (i < fim) {
            // pula separadores
            while (i < fim && !TextoUtil.ehLetra(texto[i])) {
                i++;
            }
            // delimita a próxima palavra [inicio, i)
            int inicio = i;
            while (i < fim && TextoUtil.ehLetra(texto[i])) {
                i++;
            }
            if (i - inicio == m && igual(texto, inicio, palavra)) {
                contagem++;
            }
        }
        return contagem;
    }

    private static boolean igual(char[] texto, int pos, char[] palavra) {
        for (int k = 0; k < palavra.length; k++) {
            if (TextoUtil.minuscula(texto[pos + k]) != palavra[k]) {
                return false;
            }
        }
        return true;
    }
}
```

### 7.3 ParallelCPU.java

```java
package contagem;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Versão paralela na CPU: um pool fixo de threads recebe uma parte do texto
 * por thread. Os limites de cada parte são deslocados até o próximo
 * separador, para que nenhuma palavra seja cortada ao meio. Cada tarefa
 * executa a contagem serial na sua parte e os resultados são somados.
 */
public final class ParallelCPU implements AutoCloseable {

    private final int threads;
    private final ExecutorService pool;

    public ParallelCPU(int threads) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads deve ser >= 1");
        }
        this.threads = threads;
        this.pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "contador");
            t.setDaemon(true);
            return t;
        });
    }

    public int getThreads() {
        return threads;
    }

    public int contar(char[] texto, char[] palavra) throws InterruptedException {
        int n = texto.length;
        List<Future<Integer>> tarefas = new ArrayList<>(threads);
        int ini = 0;
        for (int parte = 1; parte <= threads && ini < n; parte++) {
            int fim = (parte == threads) ? n : (int) ((long) n * parte / threads);
            fim = Math.max(fim, ini);
            while (fim < n && TextoUtil.ehLetra(texto[fim])) {
                fim++; // não corta palavra
            }
            final int a = ini;
            final int b = fim;
            tarefas.add(pool.submit(() -> SerialCPU.contarIntervalo(texto, a, b, palavra)));
            ini = fim;
        }
        int total = 0;
        try {
            for (Future<Integer> f : tarefas) {
                total += f.get();
            }
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        }
        return total;
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
```

### 7.4 ParallelGPU.java (host + kernel OpenCL)

```java
package contagem;

import static org.jocl.CL.*;

import org.jocl.CL;
import org.jocl.Pointer;
import org.jocl.Sizeof;
import org.jocl.cl_command_queue;
import org.jocl.cl_context;
import org.jocl.cl_context_properties;
import org.jocl.cl_device_id;
import org.jocl.cl_event;
import org.jocl.cl_kernel;
import org.jocl.cl_mem;
import org.jocl.cl_platform_id;
import org.jocl.cl_program;

/**
 * Versão paralela na GPU usando OpenCL (biblioteca JOCL 2.0.4).
 *
 * <p>Cada work-item verifica uma posição {@code i} do texto: há ocorrência
 * quando o caractere anterior e o posterior são separadores e os {@code m}
 * caracteres a partir de {@code i} coincidem com a palavra. Os acertos de
 * cada work-group são somados por redução em memória local e o host soma os
 * parciais dos grupos.</p>
 *
 * <p>A inicialização (plataforma, contexto, compilação do kernel) é feita
 * uma vez no construtor e medida em {@link #getTempoSetupMs()}. O tempo de
 * cada contagem inclui: cópia do texto para a GPU, execução do kernel e
 * leitura dos resultados parciais.</p>
 */
public final class ParallelGPU implements AutoCloseable {

    private static final String KERNEL = """
            inline int eh_letra(ushort c) {
                return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || (c >= 0xC0 && c <= 0x24F && c != 0xD7 && c != 0xF7);
            }
            inline ushort minuscula(ushort c) {
                if (c >= 'A' && c <= 'Z') return c + 32;
                if (c >= 0xC0 && c <= 0xDE && c != 0xD7) return c + 32;
                return c;
            }
            __kernel void contar(__global const ushort* texto, const int n,
                                 __constant ushort* palavra, const int m,
                                 __global int* parciais, __local int* soma) {
                int i   = get_global_id(0);
                int lid = get_local_id(0);
                int achou = 0;
                if (i <= n - m
                        && (i == 0 || !eh_letra(texto[i - 1]))
                        && (i + m == n || !eh_letra(texto[i + m]))) {
                    achou = 1;
                    for (int k = 0; k < m; k++) {
                        if (minuscula(texto[i + k]) != palavra[k]) { achou = 0; break; }
                    }
                }
                soma[lid] = achou;
                barrier(CLK_LOCAL_MEM_FENCE);
                for (int s = get_local_size(0) / 2; s > 0; s >>= 1) {
                    if (lid < s) soma[lid] += soma[lid + s];
                    barrier(CLK_LOCAL_MEM_FENCE);
                }
                if (lid == 0) parciais[get_group_id(0)] = soma[0];
            }
            """;

    private final cl_context contexto;
    private final cl_command_queue fila;
    private final cl_program programa;
    private final cl_kernel kernel;
    private final String nomeDispositivo;
    private final String tipoDispositivo;
    private final int localMax;
    private final double tempoSetupMs;
    private double ultimoTempoKernelMs;

    public ParallelGPU() {
        long t0 = System.nanoTime();
        CL.setExceptionsEnabled(true);

        int[] num = new int[1];
        clGetPlatformIDs(0, null, num);
        if (num[0] == 0) {
            throw new IllegalStateException("Nenhuma plataforma OpenCL encontrada.");
        }
        cl_platform_id[] plataformas = new cl_platform_id[num[0]];
        clGetPlatformIDs(num[0], plataformas, null);

        // Prefere uma GPU; se não houver, usa qualquer dispositivo OpenCL.
        cl_platform_id plataforma = null;
        cl_device_id dispositivo = null;
        for (long tipo : new long[] {CL_DEVICE_TYPE_GPU, CL_DEVICE_TYPE_ALL}) {
            for (cl_platform_id p : plataformas) {
                int[] nd = new int[1];
                try {
                    clGetDeviceIDs(p, tipo, 0, null, nd);
                } catch (Exception e) {
                    continue; // CL_DEVICE_NOT_FOUND
                }
                if (nd[0] > 0) {
                    cl_device_id[] ds = new cl_device_id[nd[0]];
                    clGetDeviceIDs(p, tipo, nd[0], ds, null);
                    plataforma = p;
                    dispositivo = ds[0];
                    break;
                }
            }
            if (dispositivo != null) {
                break;
            }
        }
        if (dispositivo == null) {
            throw new IllegalStateException("Nenhum dispositivo OpenCL encontrado.");
        }
        nomeDispositivo = textoInfo(dispositivo, CL_DEVICE_NAME);
        long[] tipo = new long[1];
        clGetDeviceInfo(dispositivo, CL_DEVICE_TYPE, Sizeof.cl_long, Pointer.to(tipo), null);
        tipoDispositivo = (tipo[0] & CL_DEVICE_TYPE_GPU) != 0 ? "GPU"
                : (tipo[0] & CL_DEVICE_TYPE_CPU) != 0 ? "CPU" : "OUTRO";

        cl_context_properties props = new cl_context_properties();
        props.addProperty(CL_CONTEXT_PLATFORM, plataforma);
        contexto = clCreateContext(props, 1, new cl_device_id[] {dispositivo}, null, null, null);
        @SuppressWarnings("deprecation")
        cl_command_queue q = clCreateCommandQueue(contexto, dispositivo, CL_QUEUE_PROFILING_ENABLE, null);
        fila = q;

        programa = clCreateProgramWithSource(contexto, 1, new String[] {KERNEL}, null, null);
        try {
            clBuildProgram(programa, 0, null, null, null, null);
        } catch (RuntimeException e) {
            long[] tam = new long[1];
            clGetProgramBuildInfo(programa, dispositivo, CL_PROGRAM_BUILD_LOG, 0, null, tam);
            byte[] log = new byte[(int) tam[0]];
            clGetProgramBuildInfo(programa, dispositivo, CL_PROGRAM_BUILD_LOG, tam[0], Pointer.to(log), null);
            throw new IllegalStateException("Falha ao compilar kernel:\n" + new String(log).trim(), e);
        }
        kernel = clCreateKernel(programa, "contar", null);

        long[] wg = new long[1];
        clGetKernelWorkGroupInfo(kernel, dispositivo, CL_KERNEL_WORK_GROUP_SIZE, Sizeof.size_t,
                Pointer.to(wg), null);
        localMax = (int) Long.highestOneBit(wg[0]);
        tempoSetupMs = (System.nanoTime() - t0) / 1e6;
    }

    /** Conta as ocorrências usando work-groups de {@code tamanhoLocal} (potência de 2). */
    public int contar(char[] texto, char[] palavra, int tamanhoLocal) {
        int n = texto.length;
        int m = palavra.length;
        ultimoTempoKernelMs = 0;
        if (n < m) {
            return 0;
        }
        int local = Math.min(Integer.highestOneBit(Math.max(1, tamanhoLocal)), localMax);
        long posicoes = (long) n - m + 1;
        int grupos = (int) ((posicoes + local - 1) / local);
        long global = (long) grupos * local;

        cl_mem bTexto = clCreateBuffer(contexto, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                (long) Sizeof.cl_ushort * n, Pointer.to(texto), null);
        cl_mem bPalavra = clCreateBuffer(contexto, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                (long) Sizeof.cl_ushort * m, Pointer.to(palavra), null);
        cl_mem bParciais = clCreateBuffer(contexto, CL_MEM_WRITE_ONLY,
                (long) Sizeof.cl_int * grupos, null, null);
        cl_event evento = new cl_event();
        try {
            clSetKernelArg(kernel, 0, Sizeof.cl_mem, Pointer.to(bTexto));
            clSetKernelArg(kernel, 1, Sizeof.cl_int, Pointer.to(new int[] {n}));
            clSetKernelArg(kernel, 2, Sizeof.cl_mem, Pointer.to(bPalavra));
            clSetKernelArg(kernel, 3, Sizeof.cl_int, Pointer.to(new int[] {m}));
            clSetKernelArg(kernel, 4, Sizeof.cl_mem, Pointer.to(bParciais));
            clSetKernelArg(kernel, 5, (long) Sizeof.cl_int * local, null);

            clEnqueueNDRangeKernel(fila, kernel, 1, null, new long[] {global}, new long[] {local},
                    0, null, evento);
            int[] parciais = new int[grupos];
            clEnqueueReadBuffer(fila, bParciais, CL_TRUE, 0, (long) Sizeof.cl_int * grupos,
                    Pointer.to(parciais), 0, null, null);

            long[] ini = new long[1];
            long[] fim = new long[1];
            clGetEventProfilingInfo(evento, CL_PROFILING_COMMAND_START, Sizeof.cl_ulong, Pointer.to(ini), null);
            clGetEventProfilingInfo(evento, CL_PROFILING_COMMAND_END, Sizeof.cl_ulong, Pointer.to(fim), null);
            ultimoTempoKernelMs = (fim[0] - ini[0]) / 1e6;

            int total = 0;
            for (int p : parciais) {
                total += p;
            }
            return total;
        } finally {
            clReleaseEvent(evento);
            clReleaseMemObject(bTexto);
            clReleaseMemObject(bPalavra);
            clReleaseMemObject(bParciais);
        }
    }

    public String getNomeDispositivo() {
        return nomeDispositivo;
    }

    public String getTipoDispositivo() {
        return tipoDispositivo;
    }

    public int getLocalMax() {
        return localMax;
    }

    public double getTempoSetupMs() {
        return tempoSetupMs;
    }

    /** Tempo apenas do kernel (perfil OpenCL) na última chamada de {@link #contar}. */
    public double getUltimoTempoKernelMs() {
        return ultimoTempoKernelMs;
    }

    private static String textoInfo(cl_device_id d, int param) {
        long[] tam = new long[1];
        clGetDeviceInfo(d, param, 0, null, tam);
        byte[] buf = new byte[(int) tam[0]];
        clGetDeviceInfo(d, param, buf.length, Pointer.to(buf), null);
        return new String(buf, 0, Math.max(0, buf.length - 1)).trim();
    }

    @Override
    public void close() {
        clReleaseKernel(kernel);
        clReleaseProgram(programa);
        clReleaseCommandQueue(fila);
        clReleaseContext(contexto);
    }
}
```

---

**Link do projeto no GitHub:** https://github.com/zMarcio/av3-paralelo
