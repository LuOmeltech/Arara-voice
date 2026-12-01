package br.arara.core;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Pergunta ao sistema se há um campo de texto em foco, logo antes de colar. Só {@link Result#NO} gera o aviso
 * "Não colou"; na dúvida ({@link Result#UNKNOWN}) o Arara cola como sempre e não avisa.
 */
public interface FocusProbe {
    enum Result { YES, NO, UNKNOWN }

    /** Rápido e sem lançar: erro, falta de permissão ou sistema sem suporte = UNKNOWN. */
    Result focusedTextInput();

    /** Prova do sistema atual: Accessibility no macOS, User32 no Windows, UNKNOWN no resto (Linux por enquanto). */
    static FocusProbe system() {
        try {
            if (AraraCore.MAC) return new MacFocusProbe();
            if (System.getProperty("os.name", "").startsWith("Windows")) return new WindowsFocusProbe();
        } catch (Throwable e) { // biblioteca nativa indisponível
            // cai no UNKNOWN
        }
        return () -> Result.UNKNOWN;
    }

    /** Roda a consulta numa thread à parte com prazo: se demorar, vale UNKNOWN e a transcrição segue. */
    static FocusProbe withTimeout(FocusProbe inner, long millis) {
        ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "arara-foco");
            t.setDaemon(true);
            return t;
        });
        return () -> {
            Future<Result> f = pool.submit(inner::focusedTextInput);
            try {
                Result r = f.get(millis, TimeUnit.MILLISECONDS);
                return r == null ? Result.UNKNOWN : r;
            } catch (TimeoutException e) {
                f.cancel(true);
                return Result.UNKNOWN;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Result.UNKNOWN;
            } catch (ExecutionException | RuntimeException e) {
                return Result.UNKNOWN;
            }
        };
    }
}
