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
