// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.gson.GsonBuilder;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Low-cost counters only; no player names, URLs, or unbounded timing samples. */
public final class RuntimeMetrics {
    public record Timing(long count, long failures, double averageMillis, double maximumMillis, double lastMillis) { }
    public record Snapshot(Map<String, Timing> timings, Map<String, Long> gauges) { }
    private static final Map<String, long[]> TIMES = new LinkedHashMap<>();
    private static final Map<String, Long> GAUGES = new LinkedHashMap<>();
    static final String EXPORT = "diagnostic.performance.export";
    private static PerformanceRecording recording;
    private static PerformanceRecording.Report finished;
    private static CompletableFuture<Path> exporting;
    private RuntimeMetrics() { }

    static void register() {
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> stopRecording());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (exporting != null) exporting.handle((path, failure) -> null).join();
            clearRecording();
        });
    }

    // The frame callback, controls and lifecycle handlers all run on the client thread.
    public static void frame(long nanos) {
        if (recording()) recording.frame(System.nanoTime(), nanos);
    }

    static boolean recording() { return recording != null && recording.running(); }

    static void startRecording() {
        if (recording() || exportRunning()) return;
        clearRecording();
        recording = new PerformanceRecording(System.nanoTime());
    }

    static void stopRecording() {
        if (recording()) recording.stop(System.nanoTime());
    }

    static void clearRecording() {
        if (exportRunning()) return;
        recording = null;
        finished = null;
        exporting = null;
    }

    static PerformanceRecording.Report report() {
        if (recording == null) return finished;
        var view = recording.report(System.nanoTime());
        if (!recording.running()) {
            finished = view;
            recording = null;
        }
        return view;
    }

    static synchronized PerformanceRecording.Counters counters() {
        return new PerformanceRecording.Counters(elapsed("structure.client_tick"), elapsed("structure.worker_job"),
                elapsed("collection.disk_work"), GAUGES.get("structure.active_jobs"), GAUGES.get("collection.disk_queue"));
    }

    private static long elapsed(String key) {
        long[] timing = TIMES.get(key);
        return timing == null ? 0 : timing[2];
    }

    static boolean hasExport() { return exporting != null; }

    private static boolean exportRunning() { return exporting != null && !exporting.isDone(); }

    static String exportedFile() { return exporting.join().getFileName().toString(); }

    static void export(Path directory, String base) {
        if (recording() || finished == null || finished.frames() == 0 || exportRunning()) return;
        var snapshot = finished;
        long request = BackendOperations.begin(EXPORT);
        exporting = CompletableFuture.supplyAsync(() -> {
            Path temporary = null;
            try {
                Files.createDirectories(directory);
                temporary = Files.createTempFile(directory, ".performance-", ".tmp");
                Files.writeString(temporary, new GsonBuilder().setPrettyPrinting().create().toJson(snapshot));
                Path target = directory.resolve(base + ".json");
                for (int suffix = 1; Files.exists(target); suffix++) target = directory.resolve(base + "-" + suffix + ".json");
                return Files.move(temporary, target);
            } catch (IOException failure) {
                throw new CompletionException(failure);
            } finally {
                if (temporary != null) try { Files.deleteIfExists(temporary); }
                catch (IOException cleanup) { SparkFixClient.LOGGER.warn("Could not remove temporary performance report", cleanup); }
            }
        }, Thread::startVirtualThread);
        exporting.whenComplete((path, failure) -> {
            BackendOperations.finish(EXPORT, request, false, failure);
            if (failure != null) SparkFixClient.LOGGER.warn("Could not export performance recording", failure);
        });
    }

    static synchronized void record(String name, long started, boolean failed) {
        recordElapsed(name, Math.max(0, System.nanoTime() - started), failed);
    }
    static synchronized void recordElapsed(String name, long elapsed, boolean failed) {
        elapsed = Math.max(0, elapsed);
        long[] t = TIMES.computeIfAbsent(name, ignored -> new long[5]);
        t[0]++; if (failed) t[1]++;
        t[2] += elapsed; t[3] = Math.max(t[3], elapsed); t[4] = elapsed;
    }
    static synchronized void gauge(String name, long value) { GAUGES.put(name, Math.max(0, value)); }
    /** Merge task-local counters once per batch, never once per sampled block. */
    static synchronized void add(String name, long value) {
        if (value > 0) GAUGES.merge(name, value, Long::sum);
    }
    public static synchronized Snapshot snapshot() {
        var timings = new LinkedHashMap<String, Timing>();
        TIMES.forEach((key, t) -> timings.put(key, new Timing(t[0], t[1],
                t[0] == 0 ? 0 : t[2] / (double) t[0] / 1_000_000, t[3] / 1_000_000d, t[4] / 1_000_000d)));
        return new Snapshot(Map.copyOf(timings), Map.copyOf(GAUGES));
    }
}
