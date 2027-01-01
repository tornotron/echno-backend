package org.tornotron.echno_backend.modules.assistant.api;

import java.util.concurrent.Callable;
import java.util.function.IntConsumer;

/**
 * Carries a per-invocation embedding-token recorder across the current provider call so usage is
 * captured as soon as an embeddings call completes, even if later retrieval work fails or times
 * out and its future is cancelled.
 */
public final class EmbeddingUsageTracker {

    private static final ThreadLocal<IntConsumer> CURRENT = new ThreadLocal<>();

    private EmbeddingUsageTracker() {
    }

    /** Records completed embedding tokens on the current invocation's tracker, if one is bound. */
    public static void record(int tokens) {
        if (tokens <= 0) {
            return;
        }
        IntConsumer recorder = CURRENT.get();
        if (recorder != null) {
            recorder.accept(tokens);
        }
    }

    /** Runs {@code work} with {@code recorder} bound on the current thread, restoring any prior binding. */
    public static <T> T callWith(IntConsumer recorder, Callable<T> work) throws Exception {
        IntConsumer previous = CURRENT.get();
        CURRENT.set(recorder);
        try {
            return work.call();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }
}
