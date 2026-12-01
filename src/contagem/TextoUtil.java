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
