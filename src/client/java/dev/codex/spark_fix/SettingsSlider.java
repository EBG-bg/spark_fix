// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

/** Keep the native handle's travel and keyboard behavior, with a separate readout above the track. */
abstract class SettingsSlider extends AbstractSliderButton {
    private final IntegrationSettingsStyle.Caption caption = new IntegrationSettingsStyle.Caption();

    SettingsSlider(int x, int y, int width, int height, double initial) {
        super(x, y, width, height, Component.empty(), initial);
    }

    @Override public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        var font = Minecraft.getInstance().font;
        boolean focused = active && (isHoveredOrFocused() || canChangeValue);
        int accent = !active ? IntegrationSettingsStyle.DISABLED
                : IntegrationSettingsStyle.light() ? IntegrationSettingsStyle.ACCENT_INK
                : focused ? IntegrationSettingsStyle.ACCENT_HOVER : IntegrationSettingsStyle.ACCENT;
        int left = getX() + HANDLE_WIDTH / 2;
        int right = Math.max(left, getRight() - HANDLE_WIDTH / 2);
        int middle = left + (int) Math.round(value * (right - left));
        int y = getBottom() - 5;
        int labelY = getY() + Math.max(0, (getHeight() - 8 - font.lineHeight) / 2);
        caption.draw(graphics, font, getMessage(), getX(), labelY, getWidth(),
                focused ? IntegrationSettingsStyle.ACCENT_INK
                        : active ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.DISABLED, true);
        if (middle < right) graphics.fill(middle, y - 1, right, y + 1, IntegrationSettingsStyle.CONTROL_TRACK);
        if (middle > left) graphics.fill(left, y - 1, middle, y + 1, accent);
        drawMarks(graphics, y);
        IntegrationSettingsStyle.thumb(graphics, middle, y, focused ? 8 : 6,
                focused ? IntegrationSettingsStyle.TITLE : accent);
        handleCursor(graphics);
    }

    protected void drawMarks(GuiGraphicsExtractor graphics, int y) {}
}
