package contagem;

import static org.jocl.CL.*;

import org.jocl.CL;
import org.jocl.Pointer;
import org.jocl.Sizeof;
import org.jocl.cl_command_queue;
import org.jocl.cl_context;
import org.jocl.cl_context_properties;
import org.jocl.cl_device_id;
import org.jocl.cl_event;
import org.jocl.cl_kernel;
import org.jocl.cl_mem;
import org.jocl.cl_platform_id;
import org.jocl.cl_program;

/**
 * Versão paralela na GPU usando OpenCL (biblioteca JOCL 2.0.4).
 *
 * <p>Cada work-item verifica uma posição {@code i} do texto: há ocorrência
 * quando o caractere anterior e o posterior são separadores e os {@code m}
 * caracteres a partir de {@code i} coincidem com a palavra. Os acertos de
 * cada work-group são somados por redução em memória local e o host soma os
 * parciais dos grupos.</p>
 *
 * <p>A inicialização (plataforma, contexto, compilação do kernel) é feita
 * uma vez no construtor e medida em {@link #getTempoSetupMs()}. O tempo de
 * cada contagem inclui: cópia do texto para a GPU, execução do kernel e
 * leitura dos resultados parciais.</p>
 */
public final class ParallelGPU implements AutoCloseable {

    private static final String KERNEL = """
            inline int eh_letra(ushort c) {
                return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || (c >= 0xC0 && c <= 0x24F && c != 0xD7 && c != 0xF7);
            }
            inline ushort minuscula(ushort c) {
                if (c >= 'A' && c <= 'Z') return c + 32;
                if (c >= 0xC0 && c <= 0xDE && c != 0xD7) return c + 32;
                return c;
            }
            __kernel void contar(__global const ushort* texto, const int n,
                                 __constant ushort* palavra, const int m,
                                 __global int* parciais, __local int* soma) {
                int i   = get_global_id(0);
                int lid = get_local_id(0);
                int achou = 0;
                if (i <= n - m
                        && (i == 0 || !eh_letra(texto[i - 1]))
                        && (i + m == n || !eh_letra(texto[i + m]))) {
                    achou = 1;
                    for (int k = 0; k < m; k++) {
                        if (minuscula(texto[i + k]) != palavra[k]) { achou = 0; break; }
                    }
                }
                soma[lid] = achou;
                barrier(CLK_LOCAL_MEM_FENCE);
                for (int s = get_local_size(0) / 2; s > 0; s >>= 1) {
                    if (lid < s) soma[lid] += soma[lid + s];
                    barrier(CLK_LOCAL_MEM_FENCE);
                }
                if (lid == 0) parciais[get_group_id(0)] = soma[0];
            }
            """;

    private final cl_context contexto;
    private final cl_command_queue fila;
    private final cl_program programa;
    private final cl_kernel kernel;
    private final String nomeDispositivo;
    private final String tipoDispositivo;
    private final int localMax;
    private final double tempoSetupMs;
    private double ultimoTempoKernelMs;

    public ParallelGPU() {
        long t0 = System.nanoTime();
        CL.setExceptionsEnabled(true);

        int[] num = new int[1];
        clGetPlatformIDs(0, null, num);
        if (num[0] == 0) {
            throw new IllegalStateException("Nenhuma plataforma OpenCL encontrada.");
        }
        cl_platform_id[] plataformas = new cl_platform_id[num[0]];
        clGetPlatformIDs(num[0], plataformas, null);

        // Prefere uma GPU; se não houver, usa qualquer dispositivo OpenCL.
        cl_platform_id plataforma = null;
        cl_device_id dispositivo = null;
        for (long tipo : new long[] {CL_DEVICE_TYPE_GPU, CL_DEVICE_TYPE_ALL}) {
            for (cl_platform_id p : plataformas) {
                int[] nd = new int[1];
                try {
                    clGetDeviceIDs(p, tipo, 0, null, nd);
                } catch (Exception e) {
                    continue; // CL_DEVICE_NOT_FOUND
                }
                if (nd[0] > 0) {
                    cl_device_id[] ds = new cl_device_id[nd[0]];
                    clGetDeviceIDs(p, tipo, nd[0], ds, null);
                    plataforma = p;
                    dispositivo = ds[0];
                    break;
                }
            }
            if (dispositivo != null) {
                break;
            }
        }
        if (dispositivo == null) {
            throw new IllegalStateException("Nenhum dispositivo OpenCL encontrado.");
        }
        nomeDispositivo = textoInfo(dispositivo, CL_DEVICE_NAME);
        long[] tipo = new long[1];
        clGetDeviceInfo(dispositivo, CL_DEVICE_TYPE, Sizeof.cl_long, Pointer.to(tipo), null);
        tipoDispositivo = (tipo[0] & CL_DEVICE_TYPE_GPU) != 0 ? "GPU"
                : (tipo[0] & CL_DEVICE_TYPE_CPU) != 0 ? "CPU" : "OUTRO";

        cl_context_properties props = new cl_context_properties();
        props.addProperty(CL_CONTEXT_PLATFORM, plataforma);
        contexto = clCreateContext(props, 1, new cl_device_id[] {dispositivo}, null, null, null);
        @SuppressWarnings("deprecation")
        cl_command_queue q = clCreateCommandQueue(contexto, dispositivo, CL_QUEUE_PROFILING_ENABLE, null);
        fila = q;

        programa = clCreateProgramWithSource(contexto, 1, new String[] {KERNEL}, null, null);
        try {
            clBuildProgram(programa, 0, null, null, null, null);
        } catch (RuntimeException e) {
            long[] tam = new long[1];
            clGetProgramBuildInfo(programa, dispositivo, CL_PROGRAM_BUILD_LOG, 0, null, tam);
            byte[] log = new byte[(int) tam[0]];
            clGetProgramBuildInfo(programa, dispositivo, CL_PROGRAM_BUILD_LOG, tam[0], Pointer.to(log), null);
            throw new IllegalStateException("Falha ao compilar kernel:\n" + new String(log).trim(), e);
        }
        kernel = clCreateKernel(programa, "contar", null);

        long[] wg = new long[1];
        clGetKernelWorkGroupInfo(kernel, dispositivo, CL_KERNEL_WORK_GROUP_SIZE, Sizeof.size_t,
                Pointer.to(wg), null);
        localMax = (int) Long.highestOneBit(wg[0]);
        tempoSetupMs = (System.nanoTime() - t0) / 1e6;
    }

    /** Conta as ocorrências usando work-groups de {@code tamanhoLocal} (potência de 2). */
    public int contar(char[] texto, char[] palavra, int tamanhoLocal) {
        int n = texto.length;
        int m = palavra.length;
        ultimoTempoKernelMs = 0;
        if (n < m) {
            return 0;
        }
        int local = Math.min(Integer.highestOneBit(Math.max(1, tamanhoLocal)), localMax);
        long posicoes = (long) n - m + 1;
        int grupos = (int) ((posicoes + local - 1) / local);
        long global = (long) grupos * local;

        cl_mem bTexto = clCreateBuffer(contexto, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                (long) Sizeof.cl_ushort * n, Pointer.to(texto), null);
        cl_mem bPalavra = clCreateBuffer(contexto, CL_MEM_READ_ONLY | CL_MEM_COPY_HOST_PTR,
                (long) Sizeof.cl_ushort * m, Pointer.to(palavra), null);
        cl_mem bParciais = clCreateBuffer(contexto, CL_MEM_WRITE_ONLY,
                (long) Sizeof.cl_int * grupos, null, null);
        cl_event evento = new cl_event();
        try {
            clSetKernelArg(kernel, 0, Sizeof.cl_mem, Pointer.to(bTexto));
            clSetKernelArg(kernel, 1, Sizeof.cl_int, Pointer.to(new int[] {n}));
            clSetKernelArg(kernel, 2, Sizeof.cl_mem, Pointer.to(bPalavra));
            clSetKernelArg(kernel, 3, Sizeof.cl_int, Pointer.to(new int[] {m}));
            clSetKernelArg(kernel, 4, Sizeof.cl_mem, Pointer.to(bParciais));
            clSetKernelArg(kernel, 5, (long) Sizeof.cl_int * local, null);

            clEnqueueNDRangeKernel(fila, kernel, 1, null, new long[] {global}, new long[] {local},
                    0, null, evento);
            int[] parciais = new int[grupos];
            clEnqueueReadBuffer(fila, bParciais, CL_TRUE, 0, (long) Sizeof.cl_int * grupos,
                    Pointer.to(parciais), 0, null, null);

            long[] ini = new long[1];
            long[] fim = new long[1];
            clGetEventProfilingInfo(evento, CL_PROFILING_COMMAND_START, Sizeof.cl_ulong, Pointer.to(ini), null);
            clGetEventProfilingInfo(evento, CL_PROFILING_COMMAND_END, Sizeof.cl_ulong, Pointer.to(fim), null);
            ultimoTempoKernelMs = (fim[0] - ini[0]) / 1e6;

            int total = 0;
            for (int p : parciais) {
                total += p;
            }
            return total;
        } finally {
            clReleaseEvent(evento);
            clReleaseMemObject(bTexto);
            clReleaseMemObject(bPalavra);
            clReleaseMemObject(bParciais);
        }
    }

    public String getNomeDispositivo() {
        return nomeDispositivo;
    }

    public String getTipoDispositivo() {
        return tipoDispositivo;
    }

    public int getLocalMax() {
        return localMax;
    }

    public double getTempoSetupMs() {
        return tempoSetupMs;
    }

    /** Tempo apenas do kernel (perfil OpenCL) na última chamada de {@link #contar}. */
    public double getUltimoTempoKernelMs() {
        return ultimoTempoKernelMs;
    }

    private static String textoInfo(cl_device_id d, int param) {
        long[] tam = new long[1];
        clGetDeviceInfo(d, param, 0, null, tam);
        byte[] buf = new byte[(int) tam[0]];
        clGetDeviceInfo(d, param, buf.length, Pointer.to(buf), null);
        return new String(buf, 0, Math.max(0, buf.length - 1)).trim();
    }

    @Override
    public void close() {
        clReleaseKernel(kernel);
        clReleaseProgram(programa);
        clReleaseCommandQueue(fila);
        clReleaseContext(contexto);
    }
}
