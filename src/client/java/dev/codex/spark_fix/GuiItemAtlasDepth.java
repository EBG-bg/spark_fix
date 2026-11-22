package dev.codex.spark_fix;

/** Iris 1.11.2 uses the world depth convention even for the independent vanilla GUI item atlas. */
public final class GuiItemAtlasDepth {
    private static volatile Thread owner;
    private GuiItemAtlasDepth() { }
    public static Thread enter() { Thread previous = owner; owner = Thread.currentThread(); return previous; }
    public static void leave(Thread previous) { owner = previous; }
    public static boolean drawingItems() { return owner == Thread.currentThread(); }
}
