package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.MouseButtonEvent;
import org.lwjgl.glfw.GLFW;

abstract class CollectionList<E extends ObjectSelectionList.Entry<E>> extends ObjectSelectionList<E> {
    private double grabbedAt = -1;
    private double targetScroll;
    private boolean smoothScrollActive;
    private long lastScrollNanos;

    CollectionList(Minecraft client, int width, int height, int top, int rowHeight) {
        super(client, width, height, top, rowHeight);
    }

    @Override public int getRowWidth() { return Math.max(1, getWidth() - 24); }
    @Override protected int scrollBarX() { return getRight() - scrollbarWidth() - 1; }
    @Override protected double scrollRate() { return defaultEntryHeight * SparkFixConfig.collectionScroll(); }

    @Override
    public void setScrollAmount(double amount) {
        smoothScrollActive = false;
        super.setScrollAmount(amount);
        targetScroll = scrollAmount();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (!visible || !isMouseOver(mouseX, mouseY)) return false;
        double base = smoothScrollActive ? targetScroll : scrollAmount();
        targetScroll = Math.clamp(base - vertical * scrollRate(), 0.0, maxScrollAmount());
        smoothScrollActive = true;
        lastScrollNanos = System.nanoTime();
        return true;
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (smoothScrollActive) {
            long now = System.nanoTime();
            double dt = lastScrollNanos == 0L ? 1.0 / 60.0
                    : Math.clamp((now - lastScrollNanos) / 1_000_000_000.0, 0.0, 0.1);
            lastScrollNanos = now;
            targetScroll = Math.clamp(targetScroll, 0.0, maxScrollAmount());
            double current = scrollAmount();
            double next = current + (targetScroll - current) * (1.0 - Math.exp(-18.0 * dt));
            if (Math.abs(targetScroll - next) < 0.25) {
                super.setScrollAmount(targetScroll);
                smoothScrollActive = false;
            } else {
                super.setScrollAmount(next);
            }
        }
        super.extractWidgetRenderState(graphics, mouseX, mouseY, partialTick);
    }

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
