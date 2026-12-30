// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** One client-thread recording. Keep relative times and numeric counters only. */
final class PerformanceRecording {
    static final int SECONDS = 60;
    private static final long SECOND = 1_000_000_000L;
    private static final long DURATION = SECONDS * SECOND;
    // Bound even uncapped menu rendering. Each second still counts every frame.
    private final int[] frameMicros = new int[SECONDS * 2_048];
    private final List<Second> history = new ArrayList<>(SECONDS);
    private final long started;
    private boolean primed;
    private int frames, slowFrames, second, bucketCount;
    private long totalNanos, bucketNanos, peakNanos;
    private long stoppedAfter = -1;
    private Counters baseline;

    record Counters(long clientTime, long workerTime, long diskTime, Long activeJobs, Long diskQueue) {}
    record Second(int second, int frames, double meanMs, double peakMs, double scanTickMs,
                  double completedScanWorkMs, Long activeJobsBefore, Long activeJobsAfter,
                  double completedDiskWorkMs, Long diskQueueBefore, Long diskQueueAfter) {}
    record Report(long elapsedMillis, int frames, int percentileSamples, int framesAtLeast50Ms,
                  double meanMs, double p95Ms, double p99Ms, double slowestOnePercentMeanMs,
                  List<Second> seconds) {}

    PerformanceRecording(long now) {
        started = now;
        baseline = RuntimeMetrics.counters();
    }

    boolean running() { return stoppedAfter < 0; }

    void frame(long now, long duration) {
        long elapsed = now - started;
        if (elapsed > DURATION) {
            stop(now);
            return;
        }
        // The interval delivered by the first callback started before the button press.
        if (!primed) {
            primed = true;
            return;
        }
        if (duration <= 0) return;
        int index = (int) (Math.max(0, elapsed - 1) / SECOND);
        if (index != second) {
            closeBucket();
            second = index;
        }
        frameMicros[frames % frameMicros.length] = (int) ((duration + 500) / 1_000);
        frames++;
        if (duration >= 50_000_000L) slowFrames++;
        totalNanos += duration;
        bucketCount++;
        bucketNanos += duration;
        peakNanos = Math.max(peakNanos, duration);
        if (elapsed == DURATION) stop(now);
    }

    void stop(long now) {
        if (!running()) return;
        stoppedAfter = Math.min(DURATION, now - started);
        closeBucket();
    }

    private void closeBucket() {
        Counters current = RuntimeMetrics.counters();
        if (bucketCount > 0) history.add(point(current));
        baseline = current;
        bucketCount = 0;
        bucketNanos = peakNanos = 0;
    }

    private Second point(Counters current) {
        return new Second(second + 1, bucketCount, bucketNanos / 1_000_000.0 / bucketCount, peakNanos / 1_000_000.0,
                (current.clientTime - baseline.clientTime) / 1_000_000.0,
                (current.workerTime - baseline.workerTime) / 1_000_000.0, baseline.activeJobs, current.activeJobs,
                (current.diskTime - baseline.diskTime) / 1_000_000.0, baseline.diskQueue, current.diskQueue);
    }

    /** Sorting happens only when viewing the report, never in the frame callback. */
    Report report(long now) {
        long elapsed = (running() ? Math.min(DURATION, now - started) : stoppedAfter) / 1_000_000;
        if (frames == 0) return new Report(elapsed, 0, 0, 0, 0, 0, 0, 0, List.of());
        List<Second> seconds = new ArrayList<>(history);
        if (bucketCount > 0) seconds.add(point(RuntimeMetrics.counters()));
        int size = Math.min(frameMicros.length, frames);
        int[] sorted = Arrays.copyOf(frameMicros, size);
        Arrays.sort(sorted);
        int tail = Math.ceilDiv(size, 100);
        long slow = 0;
        for (int i = size - tail; i < size; i++) slow += sorted[i];
        return new Report(elapsed, frames, size, slowFrames, totalNanos / 1_000_000.0 / frames,
                sorted[Math.ceilDiv(size * 95, 100) - 1] / 1_000.0,
                sorted[Math.ceilDiv(size * 99, 100) - 1] / 1_000.0,
                slow / (tail * 1_000.0), List.copyOf(seconds));
    }
}
