package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.MouseButtonEvent;
import org.lwjgl.glfw.GLFW;

abstract class CollectionList<E extends ObjectSelectionList.Entry<E>> extends ObjectSelectionList<E> {
    private double grabbedAt = -1;
    CollectionList(Minecraft client, int width, int height, int top, int rowHeight) { super(client, width, height, top, rowHeight); }
    @Override public int getRowWidth() { return Math.max(1, getWidth() - 24); }
    @Override protected int scrollBarX() { return getRight() - scrollbarWidth() - 1; }
    @Override protected double scrollRate() { return defaultEntryHeight * SparkFixConfig.collectionScroll(); }
    @Override public boolean mouseClicked(MouseButtonEvent click, boolean twice) {
        if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT || !isOverScrollbar(click.x(), click.y())) return super.mouseClicked(click, twice);
        double offset = click.y() - scrollBarY();
        grabbedAt = offset >= 0 && offset < scrollerHeight() ? offset : scrollerHeight() / 2.0;
        dragThumb(click.y());
        return true;
    }
    private void dragThumb(double y) {
        setScrollAmount((y - grabbedAt - getY()) * maxScrollAmount() / Math.max(1, getHeight() - scrollerHeight()));
    }
    @Override public boolean mouseDragged(MouseButtonEvent click, double dx, double dy) {
        if (grabbedAt < 0) return super.mouseDragged(click, dx, dy);
        dragThumb(click.y());
        return true;
    }
    @Override public boolean mouseReleased(MouseButtonEvent click) {
        if (grabbedAt < 0) return super.mouseReleased(click);
        grabbedAt = -1;
        return true;
    }
}
