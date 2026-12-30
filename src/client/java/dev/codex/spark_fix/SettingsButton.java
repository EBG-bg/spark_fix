// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/** Shared rounded action control for Spark Fix settings pages. */
final class SettingsButton extends Button {
    private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();

    private final IntegrationSettingsStyle.Caption caption = new IntegrationSettingsStyle.Caption();
    private boolean primary, selected;
    private IntegrationSettingsStyle.Glyph icon;

    SettingsButton primary() {
        primary = true;
        return this;
    }

    void setSelectedTab(boolean value) {
        selected = value;
        active = !value;
    }

    SettingsButton navigation(IntegrationSettingsStyle.Glyph icon) {
        this.icon = icon;
        return this;
    }

    SettingsButton(int x, int y, int width, int height, Component label, Runnable action) {
        super(x, y, width, height, label, ignored -> action.run(), DEFAULT_NARRATION);
    }

    @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        float hover = hoverFade.sample(isHoveredOrFocused() && active);
        int x = getX(), y = getY(), w = getWidth(), h = getHeight();
        if (selected) {
            IntegrationSettingsStyle.roundedRect(graphics, x, y, w, h, 6, IntegrationSettingsStyle.LIST_ROW_SELECTED);
            graphics.fill(x + w / 4, y + h - 1, x + w - w / 4, y + h, IntegrationSettingsStyle.ACCENT);
        } else {
            IntegrationSettingsStyle.button(graphics, x, y, w, h, primary, active, hover);
        }
        var font = Minecraft.getInstance().font;
        int ink = selected ? IntegrationSettingsStyle.TITLE : !active ? IntegrationSettingsStyle.DISABLED
                : primary ? IntegrationSettingsStyle.PRIMARY_INK : IntegrationSettingsStyle.TITLE;
        int textY = y + (h - font.lineHeight + 1) / 2;
        if (icon != null && w <= 32) {
            icon.draw(graphics, x + (w - 16) / 2, y + (h - 16) / 2, IntegrationSettingsStyle.ACCENT_INK);
        } else if (icon != null && w >= 84) {
            icon.draw(graphics, x + 7, y + (h - 16) / 2, IntegrationSettingsStyle.ACCENT_INK);
            IntegrationSettingsStyle.Glyph.NEXT.draw(graphics, x + w - 20, y + (h - 16) / 2,
                    IntegrationSettingsStyle.SECONDARY);
            caption.draw(graphics, font, getMessage(), x + 28, textY, w - 49, ink, false);
        } else {
            int pad = w < 68 ? 3 : 5;
            caption.draw(graphics, font, getMessage(), x + pad, textY, w - 2 * pad, ink, true);
        }
    }
}

