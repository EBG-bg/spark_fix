// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

/** Fixed rows need no index. Variable rows add cumulative extra height to the base stride. */
final class CollectionCardLayout {
    private static final int GAP = 6;
    private int[] extra;
    private int stride;
    private int size;

    void uniform(int count, int height) { rows(count, height, null); }

    void rows(int count, int height, int[] cumulativeExtra) {
        size = count;
        stride = height + GAP;
        extra = cumulativeExtra;
    }

    int size() { return size; }
    int top(int index) { return index * stride + (extra == null ? 0 : extra[index]); }
    int height(int index) { return top(index + 1) - top(index) - GAP; }
    int contentHeight() { return size == 0 ? 0 : top(size) - GAP; }

    // Exclusive row bottom. The gap belongs to neither card.
    int firstVisible(int scroll) {
        if (extra == null) return Math.min(size, (scroll + GAP) / stride);
        int low = 0, high = size;
        while (low < high) {
            int mid = (low + high + 1) >>> 1;
            if (top(mid) <= scroll + GAP) low = mid;
            else high = mid - 1;
        }
        return low;
    }
}
