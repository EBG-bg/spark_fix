// SPDX-License-Identifier: CC0-1.0

package dev.codex.spark_fix;

/** Iris 1.11.2 uses the world depth convention even for the independent vanilla GUI item atlas. */
public final class GuiItemAtlasDepth {
    private static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);
    private GuiItemAtlasDepth() { }
    public static void enter() { DEPTH.set(DEPTH.get() + 1); }
    public static void leave() {
        int remaining = DEPTH.get() - 1;
        if (remaining <= 0) DEPTH.remove();
        else DEPTH.set(remaining);
    }
    public static boolean drawingItems() { return DEPTH.get() > 0; }
}
