package contagem;

import java.util.Arrays;

/** Estatística descritiva das amostras de tempo de uma configuração. */
public record Estatistica(int n, double media, double desvio, double minimo, double maximo,
        double mediana, double cvPct, double ic95) {

    // t de Student bicaudal (95%) para gl = 1..30
    private static final double[] T95 = {12.706, 4.303, 3.182, 2.776, 2.571, 2.447, 2.365, 2.306, 2.262,
        2.228, 2.201, 2.179, 2.160, 2.145, 2.131, 2.120, 2.110, 2.101, 2.093, 2.086, 2.080, 2.074, 2.069,
        2.064, 2.060, 2.056, 2.052, 2.048, 2.045, 2.042};

    public static Estatistica de(double[] valores) {
        int n = valores.length;
        double[] v = valores.clone();
        Arrays.sort(v);
        double soma = 0;
        for (double x : v) {
            soma += x;
        }
        double media = soma / n;
        double sq = 0;
        for (double x : v) {
            sq += (x - media) * (x - media);
        }
        double desvio = n > 1 ? Math.sqrt(sq / (n - 1)) : 0;
        double mediana = n % 2 == 1 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2;
        double t = n > 1 ? (n - 1 <= T95.length ? T95[n - 2] : 1.96) : 0;
        double ic = t * desvio / Math.sqrt(n);
        return new Estatistica(n, media, desvio, v[0], v[n - 1], mediana,
                media > 0 ? 100 * desvio / media : 0, ic);
    }
}
