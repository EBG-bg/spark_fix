// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;

/** Shared, bounded operation state. Values contain error codes rather than private paths or URLs. */
public final class BackendOperations {
    public enum Phase { IDLE, RUNNING, SUCCEEDED, EMPTY, FAILED, CANCELLED }
    public record State(long request, Phase phase, String errorCode, long startedAt, long finishedAt) {
        public boolean loading() { return phase == Phase.RUNNING; }
        public boolean retryable() { return phase == Phase.FAILED || phase == Phase.CANCELLED; }
    }
    private static final State IDLE = new State(0, Phase.IDLE, null, 0, 0);
    private static final Map<String, State> STATES = new LinkedHashMap<>();
    private static long sequence;
    private BackendOperations() { }

    public static synchronized State state(String key) {
        return STATES.getOrDefault(key, IDLE);
    }
    public static synchronized long begin(String key) {
        long request = ++sequence;
        STATES.remove(key);
        STATES.put(key, new State(request, Phase.RUNNING, null, System.currentTimeMillis(), 0));
        while (STATES.size() > 256) {
            String oldestFinished = STATES.entrySet().stream().filter(e -> !e.getValue().loading())
                    .map(Map.Entry::getKey).findFirst().orElse(STATES.keySet().iterator().next());
            STATES.remove(oldestFinished);
        }
        return request;
    }
    public static synchronized void finish(String key, long request, boolean empty, Throwable failure) {
        State old = STATES.get(key);
        if (old == null || old.request() != request) return;
        Throwable cause = unwrap(failure);
        Phase phase = cause == null ? empty ? Phase.EMPTY : Phase.SUCCEEDED
                : cause instanceof CancellationException ? Phase.CANCELLED : Phase.FAILED;
        STATES.put(key, new State(request, phase, errorCode(cause),
                old.startedAt(), System.currentTimeMillis()));
    }

    private static Throwable unwrap(Throwable failure) {
        while ((failure instanceof CompletionException || failure instanceof java.util.concurrent.ExecutionException)
                && failure.getCause() != null) failure = failure.getCause();
        return failure;
    }

    public static String errorCode(Throwable failure) {
        failure = unwrap(failure);
        return failure == null ? null : failure instanceof CollectionOperationException coded ? coded.code()
                : failure instanceof SkinFetchException skin ? skin.code()
                : failure instanceof java.net.UnknownHostException ? "SKIN_DNS_FAILED"
                : failure instanceof java.net.SocketTimeoutException ? "SKIN_TIMEOUT" : failure.getClass().getSimpleName();
    }

    static long retryAt(Throwable failure) {
        failure = unwrap(failure);
        return failure instanceof SkinFetchException skin ? skin.retryAtMillis() : System.currentTimeMillis() + 120_000;
    }
}
