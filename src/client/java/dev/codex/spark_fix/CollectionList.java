// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import dev.codex.spark_fix.mixin.client.CollectionListAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.input.MouseButtonEvent;
import org.lwjgl.glfw.GLFW;

import java.util.List;

abstract class CollectionList<E extends ObjectSelectionList.Entry<E>> extends ObjectSelectionList<E> {
    // children() returns a new read-only wrapper around the same backing list on every call.
    private final List<E> rows = children();
    private double grabbedAt = -1;
    private double targetScroll;
    private boolean smoothScrollActive;
    private long lastScrollNanos;

    CollectionList(Minecraft client, int width, int height, int top, int rowHeight) {
        super(client, width, height, top, rowHeight);
    }

    @Override public int getRowWidth() { return Math.max(1, getWidth() - 12); }
    @Override protected int scrollBarX() { return getRight() - scrollbarWidth() - 1; }
    @Override protected double scrollRate() { return defaultEntryHeight * SparkFixConfig.collectionScroll(); }

    // All three collection lists use fixed-height entries. 26.2 normally walks every
    // preceding entry on each addEntry(), even inside replaceEntries().
    @Override public int getNextY() {
        return rows.isEmpty() ? super.getNextY() : getRowBottom(rows.size() - 1);
    }

    @Override protected int contentHeight() { return getItemCount() * defaultEntryHeight + 4; }

    @Override protected void clearEntries() {
        // 26.2's TrackedList inherits AbstractList.clear(), which removes from the
        // front of its ArrayList and shifts the entire remaining roster each time.
        var entries = ((CollectionListAccessor) this).sparkFix$entries();
        while (!entries.isEmpty()) entries.removeLast();
        super.clearEntries(); // Preserve vanilla selection cleanup.
    }

    @Override protected void extractListBackground(GuiGraphicsExtractor graphics) {}
    @Override protected void extractListSeparators(GuiGraphicsExtractor graphics) {}

    @Override protected void extractScrollbar(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!scrollable()) return;
        int x = scrollBarX() + scrollbarWidth() / 2;
        int top = scrollBarY();
        graphics.fill(x, getY(), x + 1, getBottom(), IntegrationSettingsStyle.SCROLL_TRACK);
        graphics.fill(x - 1, top, x + 2, top + scrollerHeight(),
                grabbedAt >= 0 || isOverScrollbar(mouseX, mouseY)
                        ? IntegrationSettingsStyle.ACCENT : IntegrationSettingsStyle.SCROLL_THUMB);
    }

    @Override protected void extractListItems(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        if (rows.isEmpty()) return;
        // Keep the vanilla inclusive clip edges, narration, selection and hit testing.
        int first = Math.max(0, Math.floorDiv(getY() - getRowTop(0) - 1, defaultEntryHeight));
        for (int i = first; i < rows.size() && getRowTop(i) <= getBottom(); i++) {
            extractItem(graphics, mouseX, mouseY, tick, rows.get(i));
        }
    }

    @Override
    public void setScrollAmount(double amount) {
        smoothScrollActive = false;
        // The vanilla setter repositions the whole list, even for a repeated value.
        if (amount != scrollAmount()) super.setScrollAmount(amount);
        targetScroll = scrollAmount();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (!visible || !isMouseOver(mouseX, mouseY)) return false;
        double base = smoothScrollActive ? targetScroll : scrollAmount();
        targetScroll = Math.clamp(base - vertical * scrollRate(), 0.0, maxScrollAmount());
        if (!smoothScrollActive) lastScrollNanos = 0;
        smoothScrollActive = targetScroll != scrollAmount();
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
            double next = current + (targetScroll - current) * (1.0 - Math.exp(-24.0 * dt));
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
