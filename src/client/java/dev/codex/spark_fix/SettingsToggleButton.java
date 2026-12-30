// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.function.BooleanSupplier;

/** Shared binary setting control with smooth sliding thumb and track color interpolation. */
final class SettingsToggleButton extends Button {
    private final BooleanSupplier selected;
    private boolean compact;
    private final IntegrationSettingsStyle.Caption caption = new IntegrationSettingsStyle.Caption();
    private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();
    private final IntegrationSettingsStyle.HoverFade stateFade;

    SettingsToggleButton(int x, int y, int width, int height, Component label,
                         BooleanSupplier selected, Runnable action) {
        super(x, y, width, height, label, ignored -> action.run(), DEFAULT_NARRATION);
        this.selected = selected;
        this.stateFade = new IntegrationSettingsStyle.HoverFade(selected.getAsBoolean());
    }

    static SettingsToggleButton checkbox(int x, int y, int width, Component label,
                                         BooleanSupplier selected, Runnable action) {
        var button = new SettingsToggleButton(x, y, width, 20, label, selected, action);
        button.compact = true;
        return button;
    }

    @Override protected MutableComponent createNarrationMessage() {
        return CommonComponents.optionStatus(getMessage(), selected.getAsBoolean());
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        var font = Minecraft.getInstance().font;
        boolean checked = selected.getAsBoolean();
        float hover = hoverFade.sample(isHoveredOrFocused() && active);
        if (compact) {
            var icon = checked ? IntegrationSettingsStyle.Glyph.CHECK : IntegrationSettingsStyle.Glyph.BOX;
            int color = checked ? IntegrationSettingsStyle.blend(IntegrationSettingsStyle.ACCENT,
                    IntegrationSettingsStyle.ACCENT_HOVER, hover)
                    : IntegrationSettingsStyle.blend(IntegrationSettingsStyle.SECONDARY, IntegrationSettingsStyle.TITLE, hover);
            icon.draw(graphics, getX(), getY() + 2, color);
            caption.draw(graphics, font, getMessage(), getX() + 20, getY() + 6, getWidth() - 20,
                    IntegrationSettingsStyle.blend(IntegrationSettingsStyle.MUTED, IntegrationSettingsStyle.TITLE, hover), false);
        } else {
            IntegrationSettingsStyle.toggle(graphics, font, getMessage(), caption,
                    getX(), getY(), getWidth(), getHeight(), stateFade.sample(checked), hover);
        }
    }
}

