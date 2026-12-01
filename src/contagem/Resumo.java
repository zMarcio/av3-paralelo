package contagem;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Uma linha do arquivo resumo.csv: estatística de todas as amostras de uma
 * combinação (método, configuração, conjunto de dados, palavra).
 */
public record Resumo(String metodo, String config, int threads, int local, String conjunto, String tipo,
        long tamanho, String palavra, int ocorrencias, int n, double mediaMs, double desvioMs, double minMs,
        double maxMs, double medianaMs, double cvPct, double ic95Ms, double mediaKernelMs, double speedup,
        double eficiencia) {

    public static final String CABECALHO = "metodo,config,threads,local,conjunto,tipo,tamanho_chars,palavra,"
            + "ocorrencias,amostras,media_ms,desvio_ms,min_ms,max_ms,mediana_ms,cv_pct,ic95_ms,"
            + "media_kernel_ms,speedup_vs_serial,eficiencia";

    public String csv() {
        return String.format(Locale.ROOT,
                "%s,%s,%d,%d,%s,%s,%d,%s,%d,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.2f,%.4f,%s,%.4f,%s",
                metodo, config, threads, local, conjunto, tipo, tamanho, palavra, ocorrencias, n, mediaMs,
                desvioMs, minMs, maxMs, medianaMs, cvPct, ic95Ms,
                Double.isNaN(mediaKernelMs) ? "" : String.format(Locale.ROOT, "%.4f", mediaKernelMs),
                speedup, Double.isNaN(eficiencia) ? "" : String.format(Locale.ROOT, "%.4f", eficiencia));
    }

    public double tamanhoMB() {
        return tamanho / 1_000_000.0;
    }

    public static void salvar(Path arquivo, List<Resumo> linhas) throws IOException {
        List<String> out = new ArrayList<>();
        out.add(CABECALHO);
        for (Resumo r : linhas) {
            out.add(r.csv());
        }
        Files.write(arquivo, out);
    }

    public static List<Resumo> ler(Path arquivo) throws IOException {
        List<String> linhas = Files.readAllLines(arquivo);
        String[] cab = linhas.get(0).split(",", -1);
        Map<String, Integer> idx = new HashMap<>();
        for (int i = 0; i < cab.length; i++) {
            idx.put(cab[i], i);
        }
        List<Resumo> r = new ArrayList<>();
        for (String l : linhas.subList(1, linhas.size())) {
            if (l.isBlank()) {
                continue;
            }
            String[] c = l.split(",", -1);
            r.add(new Resumo(c[idx.get("metodo")], c[idx.get("config")], i(c[idx.get("threads")]),
                    i(c[idx.get("local")]), c[idx.get("conjunto")], c[idx.get("tipo")],
                    Long.parseLong(c[idx.get("tamanho_chars")]), c[idx.get("palavra")],
                    i(c[idx.get("ocorrencias")]), i(c[idx.get("amostras")]), d(c[idx.get("media_ms")]),
                    d(c[idx.get("desvio_ms")]), d(c[idx.get("min_ms")]), d(c[idx.get("max_ms")]),
                    d(c[idx.get("mediana_ms")]), d(c[idx.get("cv_pct")]), d(c[idx.get("ic95_ms")]),
                    d(c[idx.get("media_kernel_ms")]), d(c[idx.get("speedup_vs_serial")]),
                    d(c[idx.get("eficiencia")])));
        }
        return r;
    }

    private static int i(String s) {
        return Integer.parseInt(s.trim());
    }

    private static double d(String s) {
        return s.isBlank() ? Double.NaN : Double.parseDouble(s.trim());
    }
}
