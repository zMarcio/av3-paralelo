package contagem;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Execução simples dos três métodos sobre um arquivo e uma palavra.
 *
 * <pre>
 * java -cp "bin:lib/jocl-2.0.4.jar" contagem.Main Amostras/MobyDick-217452.txt whale [threads]
 * </pre>
 */
public final class Main {

    /** Formato brasileiro: vírgula decimal e ponto como separador de milhar. */
    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Uso: contagem.Main <arquivo.txt> <palavra> [threads]");
            System.exit(1);
        }
        Path arquivo = Path.of(args[0]);
        if (!Files.isRegularFile(arquivo)) {
            System.err.println("Arquivo não encontrado: " + arquivo.toAbsolutePath());
            System.exit(1);
        }
        int threads = args.length > 2 ? Integer.parseInt(args[2]) : Runtime.getRuntime().availableProcessors();
        char[] texto = TextoUtil.carregar(arquivo);
        char[] palavra = TextoUtil.normalizarPalavra(args[1]);

        System.out.printf(PT_BR, "Arquivo: %s (%,d caracteres) | palavra: \"%s\"%n%n",
                arquivo.getFileName(), texto.length, args[1]);
        for (String linha : executarTodos(texto, palavra, threads)) {
            System.out.println(linha);
        }
    }

    /** Executa os três métodos e devolve as linhas de saída (usado também pela interface Swing). */
    static String[] executarTodos(char[] texto, char[] palavra, int threads) {
        String[] saida = new String[3];

        long t0 = System.nanoTime();
        int c = SerialCPU.contar(texto, palavra);
        saida[0] = linha("SerialCPU", c, t0);

        try (ParallelCPU p = new ParallelCPU(threads)) {
            t0 = System.nanoTime();
            c = p.contar(texto, palavra);
            saida[1] = linha("ParallelCPU", c, t0) + " (" + threads + " threads)";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            saida[1] = "ParallelCPU: interrompido";
        }

        // Para o tempo da GPU, a inicialização do OpenCL também conta (como no exemplo do enunciado).
        t0 = System.nanoTime();
        try (ParallelGPU g = new ParallelGPU()) {
            c = g.contar(texto, palavra, 256);
            saida[2] = linha("ParallelGPU", c, t0) + String.format(PT_BR,
                    " [%s: %s | setup %.1f ms, kernel %.3f ms]", g.getTipoDispositivo(),
                    g.getNomeDispositivo(), g.getTempoSetupMs(), g.getUltimoTempoKernelMs());
        } catch (Throwable e) {
            saida[2] = "ParallelGPU: indisponível (" + e.getClass().getSimpleName() + ": " + e.getMessage() + ")";
        }
        return saida;
    }

    private static String linha(String metodo, int ocorrencias, long t0) {
        double ms = (System.nanoTime() - t0) / 1e6;
        return String.format(PT_BR, "%s: %d ocorrências em %.3f ms", metodo, ocorrencias, ms);
    }
}
