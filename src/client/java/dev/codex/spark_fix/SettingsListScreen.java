// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Common viewport for settings pages that draw their rows separately from the fixed controls. */
abstract class SettingsListScreen extends ThemedScreen {
    protected int panelLeft, panelWidth, viewportTop, viewportBottom;
    protected int wheelStep = 30;
    private int maxScroll;
    private double scroll, target;
    private long lastFrame;
    private double grip = -1;

    SettingsListScreen(Component title) {
        super(title);
    }

    SettingsListScreen(Component title, Screen parent) {
        super(title, parent);
    }

    @Override protected void repositionElements() {
        grip = -1;
        rebuildWidgets();
    }

    protected abstract void positionRows(int offset);
    protected abstract void extractRows(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick);

    protected double scrollSpeed() { return SparkFixConfig.scrollSensitivity(); }

    /** A page with a fixed detail pane can end its scrollable column before that pane. */
    protected int scrollbarX() { return panelLeft + panelWidth - 10; }

    protected final void restoreScroll(int offset) {
        grip = -1;
        target = Math.clamp(offset, 0, maxScroll);
        moveTo(target);
    }

    protected final void resetScroll() {
        scroll = target = 0;
        lastFrame = 0;
        grip = -1;
    }

    protected final void layoutRows(int contentHeight) {
        maxScroll = Math.max(0, contentHeight - (viewportBottom - viewportTop));
        target = Math.clamp(target, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        positionRows((int) Math.round(scroll));
    }

    protected final void reveal(int top, int height) {
        if (top < target) target = top;
        else target = Math.max(target, top + height - (viewportBottom - viewportTop));
        target = Math.clamp(target, 0, maxScroll);
    }

    protected final boolean inViewport(double x, double y) {
        return x >= panelLeft + 10 && x < scrollbarX() && y >= viewportTop && y < viewportBottom;
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!inViewport(x, y)) return super.mouseScrolled(x, y, horizontal, vertical);
        target = Math.clamp(target - vertical * wheelStep * scrollSpeed(), 0, maxScroll);
        return true;
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        int track = scrollbarX();
        if (maxScroll > 0 && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && event.x() >= track - 4 && event.x() < track + 5
                && event.y() >= viewportTop && event.y() < viewportBottom) {
            int thumb = IntegrationSettingsStyle.scrollThumbHeight(viewportTop, viewportBottom, maxScroll);
            int y = IntegrationSettingsStyle.scrollThumbY(viewportTop, viewportBottom, maxScroll, thumb, (int) Math.round(scroll));
            double offset = event.y() - y;
            grip = offset >= 0 && offset < thumb ? offset : thumb / 2.0;
            target = scroll;
            if (offset < 0 || offset >= thumb) dragTo(event.y());
            return true;
        }
        return super.mouseClicked(event, doubled);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (grip < 0 || event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseDragged(event, dx, dy);
        dragTo(event.y());
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (grip < 0 || event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseReleased(event);
        grip = -1;
        return true;
    }

    private void dragTo(double y) {
        int thumb = IntegrationSettingsStyle.scrollThumbHeight(viewportTop, viewportBottom, maxScroll);
        int travel = Math.max(1, viewportBottom - viewportTop - thumb);
        target = Math.clamp((y - viewportTop - grip) / travel, 0, 1) * maxScroll;
        moveTo(target);
    }

    private void moveTo(double next) {
        int before = (int) Math.round(scroll);
        scroll = next;
        int offset = (int) Math.round(scroll);
        if (before != offset) positionRows(offset);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractBackground(graphics, mouseX, mouseY, tick);
        if (target == scroll) {
            lastFrame = 0;
            return;
        }
        long now = System.nanoTime();
        double elapsed = lastFrame == 0 ? 1.0 / 60 : Math.min(0.1, (now - lastFrame) / 1_000_000_000.0);
        lastFrame = now;
        double next = target + (scroll - target) * Math.exp(-elapsed * 22);
        moveTo(Math.abs(target - next) < 0.1 ? target : next);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractRenderState(graphics, mouseX, mouseY, tick);
        graphics.enableScissor(panelLeft + 10, viewportTop, scrollbarX() - 4, viewportBottom);
        extractRows(graphics, mouseX, mouseY, tick);
        graphics.disableScissor();
        IntegrationSettingsStyle.scrollbar(graphics, scrollbarX(), viewportTop, viewportBottom,
                maxScroll, (int) Math.round(scroll));
    }
}
