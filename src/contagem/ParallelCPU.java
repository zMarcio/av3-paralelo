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
