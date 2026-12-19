// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** Floating-label underlined text field with tight text-to-underline alignment and smooth focus motion. */
class SettingsSearchBox extends EditBox {
    private static final float FLOAT_SCALE = 0.75f;
    private static final int TEXT_UNDERLINE_GAP = 2;
    private final Font font;
    private final Component label;
    private final Component hint;
    private final IntegrationSettingsStyle.Caption labelText = new IntegrationSettingsStyle.Caption();
    private final IntegrationSettingsStyle.Caption hintText = new IntegrationSettingsStyle.Caption();
    private final IntegrationSettingsStyle.HoverFade floatFade = new IntegrationSettingsStyle.HoverFade(150_000_000f);
    private final IntegrationSettingsStyle.HoverFade focusFade = new IntegrationSettingsStyle.HoverFade(150_000_000f);
    private boolean invalid;

    SettingsSearchBox(Font font, int x, int y, int width, int height, Component label) {
        this(font, x, y, width, height, label, label);
    }

    SettingsSearchBox(Font font, int x, int y, int width, int height, Component label, Component hint) {
        super(font, x, y, width, height, label);
        this.font = font;
        this.label = label;
        this.hint = hint.equals(label) ? label : hint;
        setBordered(false);
        setTextShadow(false);
        setHint(Component.empty());
    }

    @Override
    public void setWidth(int width) {
        if (getWidth() == width) return;
        super.setWidth(width);
        // EditBox keeps its horizontal scroll offset when only the width changes.
        // Reflow restored text at the new width without changing the selection or value.
        moveCursorTo(getCursorPosition(), true);
    }

    void setInvalid(boolean invalid) {
        this.invalid = invalid;
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        boolean floating = isFocused() || !getValue().isEmpty();
        float progress = floatFade.sample(floating);
        float focus = focusFade.sample(isFocused());

        // Anchor the underline at the bottom of the control and keep typed text strictly 2px above it,
        // so the text baseline and underline always sit tightly together with zero awkward gap.
        int underlineY = getY() + getHeight() - 1;
        int restTextY = Math.max(getY() + 1, underlineY - font.lineHeight - TEXT_UNDERLINE_GAP);
        int textTranslateY = restTextY - getY();

        graphics.pose().pushMatrix();
        graphics.pose().translate(0, textTranslateY);
        super.extractWidgetRenderState(graphics, mouseX, mouseY, tick);
        graphics.pose().popMatrix();

        // Float label cleanly into the reserved top band above the text without clipping outside bounds.
        float floatTopY = Math.max(getY() - 2f, restTextY - font.lineHeight * FLOAT_SCALE - 1.5f);
        float labelY = restTextY + (floatTopY - restTextY) * progress;
        float labelScale = 1f - (1f - FLOAT_SCALE) * progress;
        int labelColor = invalid
                ? IntegrationSettingsStyle.CONTROL_ERROR
                : IntegrationSettingsStyle.blend(IntegrationSettingsStyle.SECONDARY, IntegrationSettingsStyle.ACCENT, focus);

        if (hint == label) {
            drawLabel(graphics, label, labelY, labelScale, labelColor);
        } else {
            if (progress < 0.99f) {
                drawLabel(graphics, hint, restTextY, 1f,
                        IntegrationSettingsStyle.withAlpha(IntegrationSettingsStyle.SECONDARY, 1f - progress));
            }
            if (progress > 0.01f) {
                drawLabel(graphics, label, labelY, labelScale,
                        IntegrationSettingsStyle.withAlpha(labelColor, progress));
            }
        }

        IntegrationSettingsStyle.underlineAt(graphics, getX(), underlineY, getInnerWidth(),
                isMouseOver(mouseX, mouseY), invalid, focus);
    }

    private void drawLabel(GuiGraphicsExtractor graphics, Component text, float y, float scale, int color) {
        if ((color >>> 24) < 4) return;
        int maxWidth = Math.round(getInnerWidth() / scale);
        String visible = (text == label ? labelText : hintText).fitText(font, text, maxWidth);
        if (visible.isEmpty()) return;
        if (scale == 1f) {
            graphics.text(font, visible, getX(), Math.round(y), color, false);
            return;
        }
        graphics.pose().pushMatrix();
        graphics.pose().translate(getX(), y);
        graphics.pose().scale(scale, scale);
        graphics.text(font, visible, 0, 0, color, false);
        graphics.pose().popMatrix();
    }
}

