package contagem;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

/** Monta os gráficos de análise a partir das linhas de resumo.csv. */
public final class Graficos {

    private Graficos() {
    }

    public static void gerarTodos(List<Resumo> resumos, Path pasta) throws IOException {
        for (Map.Entry<String, Grafico> e : montar(resumos).entrySet()) {
            e.getValue().salvarPng(pasta.resolve(e.getKey() + ".png"), 1100, 620);
        }
    }

    /** Mapa nome-do-arquivo -> gráfico, na ordem em que devem aparecer. */
    public static Map<String, Grafico> montar(List<Resumo> todos) {
        Map<String, Grafico> g = new LinkedHashMap<>();
        if (todos.isEmpty()) {
            return g;
        }
        List<String> palavras = todos.stream().map(Resumo::palavra).distinct().toList();
        String p = palavras.get(0);
        List<Resumo> rs = todos.stream().filter(r -> r.palavra().equals(p)).toList();

        List<Resumo> serial = rs.stream().filter(r -> r.metodo().equals("SerialCPU"))
                .sorted(Comparator.comparingLong(Resumo::tamanho)).toList();
        List<String> conjuntos = serial.stream().map(Resumo::conjunto).toList();
        List<String> rotulos = serial.stream()
                .map(r -> r.conjunto() + "\n" + String.format(Locale.ROOT, "%.1f M chars", r.tamanhoMB())).toList();

        String melhorCpu = melhorConfig(rs, "ParallelCPU");
        String melhorGpu = melhorConfig(rs, "ParallelGPU");
        boolean temGpu = melhorGpu != null;
        String nomeCpu = "ParallelCPU (" + melhorCpu + ")";
        String nomeGpu = temGpu ? "ParallelGPU (" + melhorGpu + ")" : null;

        // 1. tempo médio dos três métodos por conjunto
        Grafico g1 = new Grafico(Grafico.Tipo.BARRAS, "Tempo médio de contagem por método - palavra \"" + p + "\"",
                "Conjunto de dados", "Tempo médio (ms)", rotulos).escalaLog()
                .serie("SerialCPU", valores(rs, conjuntos, "SerialCPU", "serial", Resumo::mediaMs))
                .serie(nomeCpu, valores(rs, conjuntos, "ParallelCPU", melhorCpu, Resumo::mediaMs));
        if (temGpu) {
            g1.serie(nomeGpu, valores(rs, conjuntos, "ParallelGPU", melhorGpu, Resumo::mediaMs));
        }
        g.put("01_tempo_por_metodo", g1);

        // 2. crescimento do tempo com o tamanho
        Grafico g2 = new Grafico(Grafico.Tipo.LINHAS, "Tempo x tamanho da entrada - palavra \"" + p + "\"",
                "Conjunto de dados (ordenado por tamanho)", "Tempo médio (ms)", rotulos).escalaLog()
                .serie("SerialCPU", valores(rs, conjuntos, "SerialCPU", "serial", Resumo::mediaMs))
                .serie(nomeCpu, valores(rs, conjuntos, "ParallelCPU", melhorCpu, Resumo::mediaMs));
        if (temGpu) {
            g2.serie(nomeGpu + " total", valores(rs, conjuntos, "ParallelGPU", melhorGpu, Resumo::mediaMs));
            g2.serie(nomeGpu + " só kernel", valores(rs, conjuntos, "ParallelGPU", melhorGpu, Resumo::mediaKernelMs));
        }
        g.put("02_tempo_vs_tamanho", g2);

        // 3. speedup em relação à versão serial
        Grafico g3 = new Grafico(Grafico.Tipo.BARRAS, "Speedup em relação ao SerialCPU - palavra \"" + p + "\"",
                "Conjunto de dados", "Speedup (x)", rotulos)
                .serie(nomeCpu, valores(rs, conjuntos, "ParallelCPU", melhorCpu, Resumo::speedup));
        if (temGpu) {
            g3.serie(nomeGpu + " total", valores(rs, conjuntos, "ParallelGPU", melhorGpu, Resumo::speedup));
            g3.serie(nomeGpu + " só kernel", valores(rs, conjuntos, "ParallelGPU", melhorGpu,
                    r -> serialDe(rs, r.conjunto()) / r.mediaKernelMs()));
        }
        g.put("03_speedup", g3);

        // 4 e 5. variação do número de threads
        List<Integer> threads = new ArrayList<>(new TreeSet<>(rs.stream()
                .filter(r -> r.metodo().equals("ParallelCPU")).map(Resumo::threads).toList()));
        List<String> rotThreads = threads.stream().map(String::valueOf).toList();
        Grafico g4 = new Grafico(Grafico.Tipo.LINHAS, "Speedup da ParallelCPU x número de threads - palavra \""
                + p + "\"", "Threads no pool", "Speedup (x)", rotThreads);
        Grafico g5 = new Grafico(Grafico.Tipo.LINHAS, "Eficiência da ParallelCPU (speedup / threads) - palavra \""
                + p + "\"", "Threads no pool", "Eficiência", rotThreads);
        for (String cj : conjuntos) {
            double[] sp = new double[threads.size()];
            double[] ef = new double[threads.size()];
            for (int i = 0; i < threads.size(); i++) {
                Optional<Resumo> r = busca(rs, cj, "ParallelCPU", "t=" + threads.get(i));
                sp[i] = r.map(Resumo::speedup).orElse(Double.NaN);
                ef[i] = r.map(Resumo::eficiencia).orElse(Double.NaN);
            }
            g4.serie(cj, sp);
            g5.serie(cj, ef);
        }
        int nucleos = Runtime.getRuntime().availableProcessors();
        g4.tracejada("ideal (linear até " + nucleos + " núcleos)",
                threads.stream().mapToDouble(t -> Math.min(t, nucleos)).toArray());
        g.put("04_speedup_threads", g4);
        g.put("05_eficiencia_threads", g5);

        // 6 e 7. GPU
        if (temGpu) {
            List<Resumo> gpus = rs.stream().filter(r -> r.metodo().equals("ParallelGPU")).toList();
            List<String> locais = gpus.stream().sorted(Comparator.comparingInt(Resumo::local))
                    .map(Resumo::config).distinct().toList();
            Grafico g6 = new Grafico(Grafico.Tipo.BARRAS, "ParallelGPU: tamanho do work-group - palavra \"" + p
                    + "\"", "Conjunto de dados", "Tempo médio total (ms)", rotulos).escalaLog();
            for (String l : locais) {
                g6.serie(l, valores(rs, conjuntos, "ParallelGPU", l, Resumo::mediaMs));
            }
            g.put("06_gpu_work_group", g6);

            Grafico g7 = new Grafico(Grafico.Tipo.BARRAS, "ParallelGPU (" + melhorGpu
                    + "): custo de transferência x kernel", "Conjunto de dados", "Tempo médio (ms)", rotulos)
                    .escalaLog()
                    .serie("total (cópia + kernel + leitura)",
                            valores(rs, conjuntos, "ParallelGPU", melhorGpu, Resumo::mediaMs))
                    .serie("só kernel", valores(rs, conjuntos, "ParallelGPU", melhorGpu, Resumo::mediaKernelMs));
            g.put("07_gpu_transferencia", g7);
        }

        // 8. natureza dos dados: palavras diferentes
        if (palavras.size() > 1) {
            Grafico g8 = new Grafico(Grafico.Tipo.BARRAS, "Efeito da palavra buscada no tempo",
                    "Conjunto de dados", "Tempo médio (ms)", rotulos).escalaLog();
            for (String pal : palavras) {
                List<Resumo> rp = todos.stream().filter(r -> r.palavra().equals(pal)).toList();
                g8.serie("SerialCPU \"" + pal + "\"", valores(rp, conjuntos, "SerialCPU", "serial", Resumo::mediaMs));
                if (temGpu) {
                    g8.serie("GPU \"" + pal + "\"", valores(rp, conjuntos, "ParallelGPU", melhorGpu, Resumo::mediaMs));
                }
            }
            g.put("08_palavras", g8);
        }
        return g;
    }

    /** Configuração do método com maior speedup médio entre os conjuntos. */
    private static String melhorConfig(List<Resumo> rs, String metodo) {
        Map<String, double[]> soma = new LinkedHashMap<>();
        for (Resumo r : rs) {
            if (r.metodo().equals(metodo)) {
                double[] s = soma.computeIfAbsent(r.config(), k -> new double[2]);
                s[0] += r.speedup();
                s[1]++;
            }
        }
        return soma.entrySet().stream().max(Comparator.comparingDouble(e -> e.getValue()[0] / e.getValue()[1]))
                .map(Map.Entry::getKey).orElse(null);
    }

    private static double serialDe(List<Resumo> rs, String conjunto) {
        return busca(rs, conjunto, "SerialCPU", "serial").map(Resumo::mediaMs).orElse(Double.NaN);
    }

    private static Optional<Resumo> busca(List<Resumo> rs, String conjunto, String metodo, String config) {
        return rs.stream().filter(r -> r.conjunto().equals(conjunto) && r.metodo().equals(metodo)
                && r.config().equals(config)).findFirst();
    }

    private static double[] valores(List<Resumo> rs, List<String> conjuntos, String metodo, String config,
            java.util.function.ToDoubleFunction<Resumo> f) {
        return conjuntos.stream()
                .mapToDouble(c -> busca(rs, c, metodo, config).map(f::applyAsDouble).orElse(Double.NaN))
                .toArray();
    }
}
