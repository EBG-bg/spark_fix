// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

/** Client-thread admission limits. Already running workers finish their current chunk. */
final class StructureFinderBudget {
    private int workerLimit = 1;
    private int clientMicros = 1_500;
    private int spareTicks;
    private long lastTick;
    private double load;

    int workerLimit() { return workerLimit; }
    int clientMicros() { return clientMicros; }

    void cap(int maximum) {
        workerLimit = Math.min(workerLimit, maximum);
    }

    static int targetFps(int limit, int displayHz, boolean vsync) {
        if (limit <= 0) return displayHz;
        return vsync ? Math.min(limit, displayHz) : limit;
    }

    void sample(long now, long frameNanos, int target, int maximum, int pending) {
        cap(maximum);
        // 26.2 measures frame work before the FPS limiter, excluding the window's
        // wait for the next surface. Slow client ticks can still signal contention.
        if (frameNanos <= 0) return;
        long interval = now - lastTick;
        double pressure = Math.min(2.0, frameNanos * (target / 1_000_000_000.0));
        if (interval > 75_000_000L && interval < 1_000_000_000L) pressure = Math.max(pressure, 1.25);
        load = lastTick == 0 ? pressure : load + (pressure - load) / 8;
        lastTick = now;
        // At high refresh rates keep even an uncongested tick near a fifth of a frame.
        int available = Math.clamp(200_000 / target, 750, 3_000);
        if (load >= 0.90) {
            workerLimit = 1;
            clientMicros = 750;
            spareTicks = 0;
        } else if (load >= 0.75) {
            clientMicros = Math.min(available, 1_500);
            spareTicks = 0;
        } else {
            clientMicros = available;
            if (pending <= workerLimit || workerLimit == maximum) spareTicks = 0;
            else if (++spareTicks >= 20) {
                workerLimit++;
                spareTicks = 0;
            }
        }
    }
}
