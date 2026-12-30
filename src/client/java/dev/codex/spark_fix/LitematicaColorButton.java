// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class LitematicaColorButton extends Button {
    private final Object option;
    private final Font font;

    LitematicaColorButton(Font font, Object option, int width, Runnable open) {
        super(0, 0, width, 20, Component.translatable("config.spark_fix.litematica_color_open"), ignored -> open.run(), DEFAULT_NARRATION);
        this.font = font;
        this.option = option;
    }

    @Override protected void extractContents(GuiGraphicsExtractor graphics, int x, int y, float tick) {
        IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6,
                isHoveredOrFocused() ? IntegrationSettingsStyle.CONTROL_HOVER : IntegrationSettingsStyle.CONTROL_NORMAL);
        int color = (int) LitematicaConfigDiscovery.number(option, "getIntegerValue");
        swatch(graphics, getX() + 4, getY() + 4, 12, 12, color);
        String value = new LitematicaColorState(color).hex();
        graphics.text(font, font.plainSubstrByWidth(value, Math.max(1, getWidth() - 23)), getX() + 20, getY() + 6,
                IntegrationSettingsStyle.TITLE, false);
    }

    static void swatch(GuiGraphicsExtractor graphics, int x, int y, int width, int height, int color) {
        graphics.fill(x - 1, y - 1, x + width + 1, y + height + 1, 0xCCC7D1C9);
        for (int row = 0; row < height; row += 4) for (int col = 0; col < width; col += 4) {
            graphics.fill(x + col, y + row, x + Math.min(width, col + 4), y + Math.min(height, row + 4),
                    ((row / 4 + col / 4) & 1) == 0 ? 0xFFAAB2AA : 0xFF626A63);
        }
        graphics.fill(x, y, x + width, y + height, color);
    }
}
