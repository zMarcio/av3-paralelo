package contagem;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Font;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

/**
 * Interface Swing (extra): aba "Executar" para contar uma palavra em um
 * arquivo com os três métodos e uma aba para cada gráfico gerado a partir de
 * resultados/resumo.csv.
 */
public final class InterfaceSwing {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(InterfaceSwing::abrir);
    }

    private static void abrir() {
        JFrame janela = new JFrame("Contagem de palavras - Serial x Paralelo (CPU/GPU)");
        janela.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        JTabbedPane abas = new JTabbedPane();
        abas.addTab("Executar", painelExecutar());
        carregarGraficos(abas);
        janela.add(abas);
        janela.setSize(1150, 720);
        janela.setLocationRelativeTo(null);
        janela.setVisible(true);
    }

    private static JPanel painelExecutar() {
        JPanel p = new JPanel(new BorderLayout(8, 8));
        JPanel topo = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JTextField arquivo = new JTextField(new File("Amostras/MobyDick-217452.txt").getPath(), 32);
        JButton escolher = new JButton("Escolher...");
        JTextField palavra = new JTextField("whale", 10);
        int nucleos = Runtime.getRuntime().availableProcessors();
        JSpinner threads = new JSpinner(new SpinnerNumberModel(nucleos, 1, 256, 1));
        JButton executar = new JButton("Executar os três métodos");
        topo.add(new JLabel("Arquivo:"));
        topo.add(arquivo);
        topo.add(escolher);
        topo.add(new JLabel("Palavra:"));
        topo.add(palavra);
        topo.add(new JLabel("Threads:"));
        topo.add(threads);
        topo.add(executar);

        JTextArea saida = new JTextArea();
        saida.setEditable(false);
        saida.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        p.add(topo, BorderLayout.NORTH);
        p.add(new JScrollPane(saida), BorderLayout.CENTER);

        escolher.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(new File("Amostras"));
            if (fc.showOpenDialog(p) == JFileChooser.APPROVE_OPTION) {
                arquivo.setText(fc.getSelectedFile().getPath());
            }
        });
        executar.addActionListener(e -> {
            executar.setEnabled(false);
            new SwingWorker<String, Void>() {
                @Override
                protected String doInBackground() {
                    try {
                        Path arq = Path.of(arquivo.getText());
                        char[] texto = TextoUtil.carregar(arq);
                        char[] pal = TextoUtil.normalizarPalavra(palavra.getText());
                        String[] linhas = Main.executarTodos(texto, pal, (Integer) threads.getValue());
                        return String.format("%s (%,d caracteres) | \"%s\"%n%s%n%n", arq.getFileName(),
                                texto.length, palavra.getText().strip(), String.join("\n", linhas));
                    } catch (Exception ex) {
                        return "Erro: " + ex.getMessage() + "\n\n";
                    }
                }

                @Override
                protected void done() {
                    try {
                        saida.append(get());
                    } catch (Exception ex) {
                        saida.append("Erro: " + ex.getMessage() + "\n");
                    }
                    executar.setEnabled(true);
                }
            }.execute();
        });
        return p;
    }

    private static void carregarGraficos(JTabbedPane abas) {
        Path csv = Path.of("resultados", "resumo.csv");
        if (!Files.isRegularFile(csv)) {
            abas.addTab("Gráficos", new JLabel("  Execute o Benchmark para gerar " + csv + "."));
            return;
        }
        try {
            List<Resumo> resumos = Resumo.ler(csv);
            for (Map.Entry<String, Grafico> e : Graficos.montar(resumos).entrySet()) {
                abas.addTab(e.getKey().replaceFirst("^\\d+_", "").replace('_', ' '), e.getValue().comoPainel());
            }
        } catch (Exception ex) {
            abas.addTab("Gráficos", new JLabel("  Erro ao ler " + csv + ": " + ex.getMessage()));
        }
    }
}
