package contagem;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Framework de teste: executa os três métodos sobre vários conjuntos de
 * dados, várias palavras e várias configurações de paralelismo, registra
 * cada amostra em resultados/resultados.csv, a estatística de cada
 * configuração em resultados/resumo.csv e gera os gráficos em graficos/.
 *
 * <pre>
 * Opções (todas opcionais):
 *   --dir Amostras            pasta com os .txt
 *   --amostras 10             execuções medidas por configuração (mínimo 3)
 *   --aquecimento 3           execuções descartadas antes de medir (JIT)
 *   --palavras the,whale      palavras buscadas
 *   --threads 1,2,4,8,12      quantidades de threads da ParallelCPU
 *   --locais 32,64,128,256    tamanhos de work-group da ParallelGPU
 *   --repeticoes 1,10         textos sintéticos = todas as amostras concatenadas N vezes (0 desliga)
 *   --sem-gpu                 não executa a versão OpenCL
 * </pre>
 */
public final class Benchmark {

    private record Conjunto(String nome, String tipo, char[] texto) {
    }

    private record Config(String metodo, String nome, int threads, int local) {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> op = opcoes(args);
        Path dir = Path.of(op.getOrDefault("dir", "Amostras"));
        int amostras = Math.max(3, Integer.parseInt(op.getOrDefault("amostras", "10")));
        int aquecimento = Integer.parseInt(op.getOrDefault("aquecimento", "3"));
        String[] palavras = op.getOrDefault("palavras", "the,whale").split(",");
        int nucleos = Runtime.getRuntime().availableProcessors();
        int[] threads = inteiros(op.getOrDefault("threads", padraoThreads(nucleos)));
        int[] locais = inteiros(op.getOrDefault("locais", "32,64,128,256"));
        int[] repeticoes = inteiros(op.getOrDefault("repeticoes", "1,10"));
        boolean usarGpu = !op.containsKey("sem-gpu");

        Path pastaResultados = Path.of("resultados");
        Path pastaGraficos = Path.of("graficos");
        Files.createDirectories(pastaResultados);
        Files.createDirectories(pastaGraficos);

        List<Conjunto> conjuntos = carregarConjuntos(dir, repeticoes);

        // ---------- dispositivo OpenCL ----------
        ParallelGPU gpu = null;
        String infoGpu;
        if (usarGpu) {
            try {
                gpu = new ParallelGPU();
                infoGpu = String.format(Locale.ROOT, "%s (%s), work-group máx. %d, setup %.1f ms",
                        gpu.getNomeDispositivo(), gpu.getTipoDispositivo(), gpu.getLocalMax(),
                        gpu.getTempoSetupMs());
            } catch (Throwable e) {
                infoGpu = "indisponível: " + e.getClass().getSimpleName() + ": " + e.getMessage();
            }
        } else {
            infoGpu = "desativada (--sem-gpu)";
        }
        System.out.println("OpenCL: " + infoGpu);

        List<Config> configs = new ArrayList<>();
        configs.add(new Config("SerialCPU", "serial", 1, 0));
        for (int t : threads) {
            configs.add(new Config("ParallelCPU", "t=" + t, t, 0));
        }
        if (gpu != null) {
            for (int l : locais) {
                int efetivo = Math.min(Integer.highestOneBit(l), gpu.getLocalMax());
                if (configs.stream().noneMatch(c -> c.local() == efetivo)) {
                    configs.add(new Config("ParallelGPU", "local=" + efetivo, 0, efetivo));
                }
            }
        }

        Map<Integer, ParallelCPU> pools = new HashMap<>();
        for (int t : threads) {
            pools.put(t, new ParallelCPU(t));
        }

        // ---------- aquecimento global da JVM ----------
        char[] p0 = TextoUtil.normalizarPalavra(palavras[0]);
        for (int i = 0; i < 5; i++) {
            SerialCPU.contar(conjuntos.get(0).texto(), p0);
            pools.get(threads[threads.length - 1]).contar(conjuntos.get(0).texto(), p0);
        }

        List<String> brutos = new ArrayList<>();
        brutos.add("metodo,config,threads,local,conjunto,tipo,tamanho_chars,palavra,amostra,ocorrencias,"
                + "tempo_ms,tempo_kernel_ms");
        List<Resumo> resumos = new ArrayList<>();
        boolean tudoConfere = true;

        for (Conjunto cj : conjuntos) {
            for (String palavraTxt : palavras) {
                char[] palavra = TextoUtil.normalizarPalavra(palavraTxt);
                String pal = palavraTxt.strip().toLowerCase(Locale.ROOT);
                System.out.printf(Locale.ROOT, "%n== %s (%,d caracteres) | \"%s\" ==%n", cj.nome(),
                        cj.texto().length, pal);
                double mediaSerial = Double.NaN;
                Integer referencia = null;

                for (Config cfg : configs) {
                    double[] tempos = new double[amostras];
                    double[] kernels = new double[amostras];
                    int ocorrencias = -1;
                    for (int a = -aquecimento; a < amostras; a++) {
                        long t0 = System.nanoTime();
                        int c = switch (cfg.metodo()) {
                            case "SerialCPU" -> SerialCPU.contar(cj.texto(), palavra);
                            case "ParallelCPU" -> pools.get(cfg.threads()).contar(cj.texto(), palavra);
                            default -> gpu.contar(cj.texto(), palavra, cfg.local());
                        };
                        double ms = (System.nanoTime() - t0) / 1e6;
                        double kms = cfg.metodo().equals("ParallelGPU") ? gpu.getUltimoTempoKernelMs() : Double.NaN;
                        ocorrencias = c;
                        if (a >= 0) {
                            tempos[a] = ms;
                            kernels[a] = kms;
                            brutos.add(String.format(Locale.ROOT, "%s,%s,%d,%d,%s,%s,%d,%s,%d,%d,%.4f,%s",
                                    cfg.metodo(), cfg.nome(), cfg.threads(), cfg.local(), cj.nome(), cj.tipo(),
                                    cj.texto().length, pal, a + 1, c, ms,
                                    Double.isNaN(kms) ? "" : String.format(Locale.ROOT, "%.4f", kms)));
                        }
                    }
                    if (referencia == null) {
                        referencia = ocorrencias;
                    } else if (referencia != ocorrencias) {
                        tudoConfere = false;
                        System.out.printf("  !! DIVERGÊNCIA: %s %s contou %d (serial: %d)%n", cfg.metodo(),
                                cfg.nome(), ocorrencias, referencia);
                    }
                    Estatistica e = Estatistica.de(tempos);
                    double mediaKernel = cfg.metodo().equals("ParallelGPU") ? Estatistica.de(kernels).media()
                            : Double.NaN;
                    if (cfg.metodo().equals("SerialCPU")) {
                        mediaSerial = e.media();
                    }
                    double speedup = mediaSerial / e.media();
                    double eficiencia = cfg.metodo().equals("ParallelCPU") ? speedup / cfg.threads() : Double.NaN;
                    resumos.add(new Resumo(cfg.metodo(), cfg.nome(), cfg.threads(), cfg.local(), cj.nome(),
                            cj.tipo(), cj.texto().length, pal, ocorrencias, e.n(), e.media(), e.desvio(),
                            e.minimo(), e.maximo(), e.mediana(), e.cvPct(), e.ic95(), mediaKernel, speedup,
                            eficiencia));
                    System.out.printf(Locale.ROOT, "  %-11s %-10s %7d ocorrências | média %9.3f ms ± %7.3f "
                            + "(dp %.3f) | speedup %5.2fx%s%n", cfg.metodo(), cfg.nome(), ocorrencias, e.media(),
                            e.ic95(), e.desvio(), speedup,
                            Double.isNaN(mediaKernel) ? "" : String.format(Locale.ROOT, " | kernel %.3f ms",
                                    mediaKernel));
                }
            }
        }

        Files.write(pastaResultados.resolve("resultados.csv"), brutos);
        Resumo.salvar(pastaResultados.resolve("resumo.csv"), resumos);
        salvarAmbiente(pastaResultados.resolve("ambiente.txt"), infoGpu, amostras, aquecimento, conjuntos);
        Graficos.gerarTodos(resumos, pastaGraficos);

        pools.values().forEach(ParallelCPU::close);
        if (gpu != null) {
            gpu.close();
        }
        System.out.println();
        System.out.println(tudoConfere ? "Contagens idênticas nos três métodos."
                : "ATENÇÃO: houve divergência nas contagens.");
        System.out.println("CSV em resultados/ e gráficos em graficos/");
    }

    private static List<Conjunto> carregarConjuntos(Path dir, int[] repeticoes) throws IOException {
        List<Path> arquivos;
        try (Stream<Path> s = Files.list(dir)) {
            arquivos = s.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(".txt")).toList();
        }
        if (arquivos.isEmpty()) {
            throw new IllegalStateException("Nenhum .txt encontrado em " + dir.toAbsolutePath());
        }
        List<Conjunto> lista = new ArrayList<>();
        StringBuilder todos = new StringBuilder();
        for (Path p : arquivos) {
            char[] t = TextoUtil.carregar(p);
            String nome = p.getFileName().toString().replaceFirst("(?i)\\.txt$", "").replaceFirst("-\\d+$", "");
            lista.add(new Conjunto(nome, "original", t));
            todos.append(t).append('\n');
        }
        lista.sort(Comparator.comparingInt(c -> c.texto().length));
        for (int r : repeticoes) {
            if (r <= 0) {
                continue;
            }
            char[] base = todos.toString().toCharArray();
            char[] t = new char[base.length * r];
            for (int i = 0; i < r; i++) {
                System.arraycopy(base, 0, t, i * base.length, base.length);
            }
            lista.add(new Conjunto("Todos_x" + r, "sintetico", t));
        }
        return lista;
    }

    private static void salvarAmbiente(Path arq, String infoGpu, int amostras, int aquecimento,
            List<Conjunto> conjuntos) throws IOException {
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(arq))) {
            w.println("Data: " + LocalDateTime.now().withNano(0));
            w.println("SO: " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
                    + System.getProperty("os.arch"));
            w.println("CPU: " + modeloCpu());
            w.println("Núcleos lógicos (availableProcessors): " + Runtime.getRuntime().availableProcessors());
            w.println("JVM: " + System.getProperty("java.vm.name") + " " + System.getProperty("java.version"));
            w.printf(Locale.ROOT, "Heap máx.: %d MB%n", Runtime.getRuntime().maxMemory() / (1024 * 1024));
            w.println("OpenCL: " + infoGpu);
            w.println("Amostras medidas por configuração: " + amostras + " (aquecimento descartado: "
                    + aquecimento + ")");
            for (Conjunto c : conjuntos) {
                w.printf(Locale.ROOT, "Conjunto %s (%s): %,d caracteres%n", c.nome(), c.tipo(), c.texto().length);
            }
        }
    }

    private static String modeloCpu() {
        try {
            for (String l : Files.readAllLines(Path.of("/proc/cpuinfo"))) {
                if (l.startsWith("model name")) {
                    return l.substring(l.indexOf(':') + 1).trim();
                }
            }
        } catch (IOException | RuntimeException ignorado) {
            // fora do Linux
        }
        String env = System.getenv("PROCESSOR_IDENTIFIER");
        return env != null ? env : System.getProperty("os.arch");
    }

    private static String padraoThreads(int nucleos) {
        List<Integer> l = new ArrayList<>(List.of(1, 2, 4, 6, 8));
        l.removeIf(x -> x >= nucleos);
        l.add(nucleos);
        l.add(nucleos * 2);
        return String.join(",", l.stream().map(String::valueOf).toList());
    }

    private static int[] inteiros(String s) {
        return Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty())
                .mapToInt(Integer::parseInt).toArray();
    }

    private static Map<String, String> opcoes(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].startsWith("--")) {
                String k = args[i].substring(2);
                String v = (i + 1 < args.length && !args[i + 1].startsWith("--")) ? args[++i] : "true";
                m.put(k, v);
            }
        }
        return m;
    }
}
