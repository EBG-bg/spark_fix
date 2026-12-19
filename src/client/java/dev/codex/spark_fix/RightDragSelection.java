// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.util.BitSet;
import java.util.function.BiConsumer;

/** One right-button hold paints a consistent selection across every crossed row. */
final class RightDragSelection {
    private static final long HOLD_NANOS = 350_000_000L;
    private final BitSet visited = new BitSet();
    private long pressedAt;
    private int anchor = -1, last = -1;
    private boolean active, select;

    void begin(int index, boolean selected, long now) {
        reset();
        anchor = last = index;
        select = !selected;
        pressedAt = now;
    }

    boolean pending() { return anchor >= 0; }
    boolean active() { return active; }

    boolean update(int index, long now, BiConsumer<Integer, Boolean> setSelected) {
        if (!pending() || now - pressedAt < HOLD_NANOS) return false;
        boolean changed = false;
        if (!active) { active = true; changed = paint(anchor, setSelected); }
        if (index < 0) return changed; // Gaps between rows must not break a continuous sweep.
        int start = last < 0 ? index : Math.min(last, index), end = last < 0 ? index : Math.max(last, index);
        for (int row = start; row <= end; row++) changed |= paint(row, setSelected);
        last = index;
        return changed;
    }

    private boolean paint(int row, BiConsumer<Integer, Boolean> setSelected) {
        if (visited.get(row)) return false;
        visited.set(row);
        setSelected.accept(row, select);
        return true;
    }

    double scrollStep(double y, int top, int bottom, double elapsedSeconds) {
        if (!active) return 0;
        double edge = Math.min(24, Math.max(1, (bottom - top) / 3.0));
        double direction = y < top + edge ? -Math.clamp((top + edge - y) / edge, 0, 1)
                : y > bottom - edge ? Math.clamp((y - bottom + edge) / edge, 0, 1) : 0;
        return direction * 240 * Math.clamp(elapsedSeconds, 0, 0.1);
    }

    void reset() { anchor = last = -1; active = false; visited.clear(); }
}
