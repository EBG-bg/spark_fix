// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** A read-only skin operation's cancellation and total budget, starting at submission. */
final class SkinRequest implements AutoCloseable {
    // Native DNS and Authlib expose blocking calls without a cancellable transport.
    // Isolate and bound them; a cancelled lookup never holds a collection skin worker.
    private static final ThreadPoolExecutor NATIVE_READS = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), Thread.ofPlatform().daemon().name("spark-fix-skin-native-", 1).factory());
    static { NATIVE_READS.allowCoreThreadTimeOut(true); }
    private final long deadline;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final CompletableFuture<Void> cancellation = new CompletableFuture<>();
    private final Set<Runnable> cleanup = ConcurrentHashMap.newKeySet();

    SkinRequest(long seconds) { deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds); }

    void check() throws IOException {
        if (cancelled.get() || Thread.currentThread().isInterrupted())
            throw new CancellationException("Collection skin request cancelled");
        if (deadline - System.nanoTime() <= 0) throw new SocketTimeoutException("Collection skin operation timed out");
    }

    interface Registration extends AutoCloseable { @Override void close(); }

    Registration onCancel(Runnable action) {
        cleanup.add(action);
        if (cancelled.get() && cleanup.remove(action)) action.run();
        return () -> cleanup.remove(action);
    }

    <T> T await(CompletableFuture<T> future) throws IOException { return await(future, Long.MAX_VALUE); }

    <T> T await(CompletableFuture<T> future, long timeoutMillis) throws IOException {
        check();
        long remaining = Math.min(deadline - System.nanoTime(), TimeUnit.MILLISECONDS.toNanos(timeoutMillis));
        try {
            CompletableFuture.anyOf(future, cancellation).get(Math.max(1, remaining), TimeUnit.NANOSECONDS);
            check();
            return future.join();
        } catch (TimeoutException timeout) {
            throw new SocketTimeoutException("Collection skin operation timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Collection skin request interrupted");
        } catch (ExecutionException | CompletionException failure) {
            Throwable cause = failure.getCause();
            while (cause instanceof ExecutionException || cause instanceof CompletionException) cause = cause.getCause();
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IOException("Collection skin request failed", cause);
        }
    }

    <T> T blocking(Callable<T> read) throws IOException {
        check();
        var result = new CompletableFuture<T>();
        var task = new FutureTask<Void>(() -> {
            try { check(); result.complete(read.call()); }
            catch (Exception failure) { result.completeExceptionally(failure); }
            return null;
        });
        try {
            NATIVE_READS.execute(task);
        } catch (RejectedExecutionException full) {
            throw new IOException("Skin native lookup queue is full", full);
        }
        try (var registration = onCancel(() -> { task.cancel(true); NATIVE_READS.remove(task); })) {
            return await(result);
        } finally {
            if (!task.isDone()) task.cancel(true);
            NATIVE_READS.remove(task);
        }
    }

    void cancel() {
        if (!cancelled.compareAndSet(false, true)) return;
        cancellation.completeExceptionally(new CancellationException("Collection skin context changed"));
        for (Runnable action : cleanup) if (cleanup.remove(action)) action.run();
    }

    @Override public void close() { cancel(); }
}
