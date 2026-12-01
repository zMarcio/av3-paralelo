package contagem;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import javax.swing.JComponent;

/**
 * Gráfico de barras agrupadas ou de linhas desenhado com Java2D/Swing,
 * sem bibliotecas externas. Pode ser exibido em uma janela Swing
 * ({@link #comoPainel()}) ou exportado como PNG ({@link #salvarPng}).
 */
public final class Grafico {

    public enum Tipo {
        BARRAS, LINHAS
    }

    private static final Color[] CORES = {new Color(0x2F6FB0), new Color(0xE07B28), new Color(0x3A9A5B),
        new Color(0xB8433F), new Color(0x7B5EA7), new Color(0x8C6D3F), new Color(0xC45A9A), new Color(0x5F6B73)};

    private final String titulo;
    private final String rotuloX;
    private final String rotuloY;
    private final Tipo tipo;
    private final List<String> categorias;
    private final Map<String, double[]> series = new LinkedHashMap<>();
    private final Set<String> tracejadas = new HashSet<>();
    private boolean log;

    public Grafico(Tipo tipo, String titulo, String rotuloX, String rotuloY, List<String> categorias) {
        this.tipo = tipo;
        this.titulo = titulo;
        this.rotuloX = rotuloX;
        this.rotuloY = rotuloY;
        this.categorias = new ArrayList<>(categorias);
    }

    public Grafico serie(String nome, double[] valores) {
        series.put(nome, valores);
        return this;
    }

    public Grafico tracejada(String nome, double[] valores) {
        tracejadas.add(nome);
        return serie(nome, valores);
    }

    public Grafico escalaLog() {
        this.log = true;
        return this;
    }

    public String getTitulo() {
        return titulo;
    }

    public void salvarPng(Path arquivo, int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        desenhar(g, w, h);
        g.dispose();
        ImageIO.write(img, "png", arquivo.toFile());
    }

    public JComponent comoPainel() {
        JComponent c = new JComponent() {
            @Override
            protected void paintComponent(Graphics g) {
                desenhar((Graphics2D) g.create(), getWidth(), getHeight());
            }
        };
        c.setPreferredSize(new Dimension(1000, 600));
        return c;
    }

    // ------------------------------------------------------------------ desenho

    public void desenhar(Graphics2D g, int w, int h) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);

        // título
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
        g.setColor(new Color(0x222222));
        FontMetrics fm = g.getFontMetrics();
        g.drawString(titulo, (w - fm.stringWidth(titulo)) / 2, 30);

        // legenda (quebra em várias linhas se necessário)
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
        fm = g.getFontMetrics();
        List<String> nomes = new ArrayList<>(series.keySet());
        int lx = 70;
        int ly = 56;
        for (int s = 0; s < nomes.size(); s++) {
            int larg = 22 + fm.stringWidth(nomes.get(s)) + 22;
            if (lx + larg > w - 20) {
                lx = 70;
                ly += 20;
            }
            g.setColor(cor(s));
            if (tipo == Tipo.LINHAS) {
                g.setStroke(tracejadas.contains(nomes.get(s)) ? tracejado() : new BasicStroke(2.5f));
                g.drawLine(lx, ly - 4, lx + 16, ly - 4);
            } else {
                g.fillRect(lx, ly - 11, 14, 12);
            }
            g.setColor(new Color(0x333333));
            g.drawString(nomes.get(s), lx + 22, ly);
            lx += larg;
        }

        int esq = 85;
        int dir = 30;
        int topo = ly + 22;
        int base = 78;
        int pw = w - esq - dir;
        int ph = h - topo - base;
        if (pw <= 10 || ph <= 10 || categorias.isEmpty()) {
            return;
        }

        // faixa do eixo Y
        double max = 0;
        double minPos = Double.MAX_VALUE;
        for (double[] v : series.values()) {
            for (double x : v) {
                if (!Double.isNaN(x)) {
                    max = Math.max(max, x);
                    if (x > 0) {
                        minPos = Math.min(minPos, x);
                    }
                }
            }
        }
        if (max <= 0) {
            max = 1;
        }
        double yMin;
        double yMax;
        List<Double> ticks = new ArrayList<>();
        if (log) {
            yMin = Math.floor(Math.log10(minPos == Double.MAX_VALUE ? 1 : minPos));
            yMax = Math.ceil(Math.log10(max));
            if (yMax <= yMin) {
                yMax = yMin + 1;
            }
            for (double e = yMin; e <= yMax + 1e-9; e++) {
                ticks.add(e);
            }
        } else {
            double passo = passoBonito(max / 5);
            yMin = 0;
            yMax = Math.ceil(max * 1.08 / passo) * passo;
            for (double t = 0; t <= yMax + passo / 2; t += passo) {
                ticks.add(t);
            }
        }

        // grade e eixo Y
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        fm = g.getFontMetrics();
        for (double t : ticks) {
            int y = topo + ph - (int) Math.round((t - yMin) / (yMax - yMin) * ph);
            g.setColor(new Color(0xE6E6E6));
            g.setStroke(new BasicStroke(1f));
            g.drawLine(esq, y, esq + pw, y);
            String r = log ? formatar(Math.pow(10, t)) : formatar(t);
            g.setColor(new Color(0x555555));
            g.drawString(r, esq - 8 - fm.stringWidth(r), y + 4);
        }
        g.setColor(new Color(0x888888));
        g.drawLine(esq, topo, esq, topo + ph);
        g.drawLine(esq, topo + ph, esq + pw, topo + ph);

        // rótulos dos eixos
        g.setColor(new Color(0x333333));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
        fm = g.getFontMetrics();
        g.drawString(rotuloX, esq + (pw - fm.stringWidth(rotuloX)) / 2, h - 14);
        AffineTransform orig = g.getTransform();
        g.rotate(-Math.PI / 2);
        g.drawString(rotuloY + (log ? " (escala log)" : ""), -(topo + ph / 2) - fm.stringWidth(rotuloY) / 2, 20);
        g.setTransform(orig);

        // categorias no eixo X
        int nc = categorias.size();
        double larguraCat = (double) pw / nc;
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
        fm = g.getFontMetrics();
        for (int c = 0; c < nc; c++) {
            String[] partes = categorias.get(c).split("\n");
            int cx = esq + (int) (larguraCat * (c + 0.5));
            for (int k = 0; k < partes.length; k++) {
                g.drawString(partes[k], cx - fm.stringWidth(partes[k]) / 2, topo + ph + 18 + k * 15);
            }
        }

        int ns = nomes.size();
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 10));
        fm = g.getFontMetrics();
        if (tipo == Tipo.BARRAS) {
            double grupo = larguraCat * 0.82;
            double lb = grupo / ns;
            for (int s = 0; s < ns; s++) {
                double[] v = series.get(nomes.get(s));
                for (int c = 0; c < nc && c < v.length; c++) {
                    if (Double.isNaN(v[c])) {
                        continue;
                    }
                    int y = yPix(v[c], yMin, yMax, topo, ph);
                    int x = esq + (int) (larguraCat * c + (larguraCat - grupo) / 2 + lb * s);
                    g.setColor(cor(s));
                    g.fillRect(x, y, Math.max(1, (int) lb - 2), topo + ph - y);
                    if (lb >= 26) {
                        String r = formatar(v[c]);
                        g.setColor(new Color(0x333333));
                        g.drawString(r, x + ((int) lb - 2 - fm.stringWidth(r)) / 2, y - 3);
                    }
                }
            }
        } else {
            for (int s = 0; s < ns; s++) {
                double[] v = series.get(nomes.get(s));
                Stroke st = tracejadas.contains(nomes.get(s)) ? tracejado() : new BasicStroke(2.5f);
                int px = -1;
                int py = -1;
                for (int c = 0; c < nc && c < v.length; c++) {
                    if (Double.isNaN(v[c])) {
                        px = -1;
                        continue;
                    }
                    int x = esq + (int) (larguraCat * (c + 0.5));
                    int y = yPix(v[c], yMin, yMax, topo, ph);
                    g.setColor(cor(s));
                    g.setStroke(st);
                    if (px >= 0) {
                        g.drawLine(px, py, x, y);
                    }
                    if (!tracejadas.contains(nomes.get(s))) {
                        g.fillOval(x - 4, y - 4, 8, 8);
                    }
                    px = x;
                    py = y;
                }
            }
        }
        g.dispose();
    }

    private int yPix(double v, double yMin, double yMax, int topo, int ph) {
        double t = log ? Math.log10(Math.max(v, Math.pow(10, yMin))) : v;
        return topo + ph - (int) Math.round((t - yMin) / (yMax - yMin) * ph);
    }

    private static Color cor(int i) {
        return CORES[i % CORES.length];
    }

    private static Stroke tracejado() {
        return new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] {8f, 6f}, 0f);
    }

    private static double passoBonito(double bruto) {
        double exp = Math.pow(10, Math.floor(Math.log10(bruto)));
        double f = bruto / exp;
        double nf = f <= 1 ? 1 : f <= 2 ? 2 : f <= 5 ? 5 : 10;
        return nf * exp;
    }

    static String formatar(double v) {
        double a = Math.abs(v);
        if (a >= 100 || a == 0) {
            return String.format(Locale.ROOT, "%.0f", v);
        }
        if (a >= 10) {
            return String.format(Locale.ROOT, "%.1f", v);
        }
        if (a >= 0.1) {
            return String.format(Locale.ROOT, "%.2f", v);
        }
        return String.format(Locale.ROOT, "%.3f", v);
    }
}
