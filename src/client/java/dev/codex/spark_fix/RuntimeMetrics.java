// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.util.LinkedHashMap;
import java.util.Map;

/** Low-cost counters only; no player names, URLs, or unbounded timing samples. */
public final class RuntimeMetrics {
    public record Timing(long count, long failures, double averageMillis, double maximumMillis, double lastMillis) { }
    public record Snapshot(Map<String, Timing> timings, Map<String, Long> gauges) { }
    private static final Map<String, long[]> TIMES = new LinkedHashMap<>();
    private static final Map<String, Long> GAUGES = new LinkedHashMap<>();
    private RuntimeMetrics() { }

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
