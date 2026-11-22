package dev.codex.spark_fix;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/** A native text field with the same underline and focus feedback as the settings editors. */
class SettingsSearchBox extends EditBox {
    private static final long LABEL_TRANSITION_NANOS = 140_000_000L;
    private static final float FLOAT_OFFSET = 8;
    private final Font font;
    private final Component label;
    private final Component hint;
    private long labelChangedAt;
    private float labelFrom;
    private boolean labelTarget;
    private boolean labelInitialized;

    SettingsSearchBox(Font font, int x, int y, int width, int height, Component label) {
        this(font, x, y, width, height, label, label);
    }

    SettingsSearchBox(Font font, int x, int y, int width, int height, Component label, Component hint) {
        super(font, x, y, width, height, label);
        this.font = font;
        this.label = label.copy();
        this.hint = hint.copy();
        labelChangedAt = System.nanoTime();
        setBordered(false);
        setTextShadow(false);
        setHint(Component.empty());
    }

    @Override public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        float progress = labelProgress();
        float maxOffset = Math.max(0, getHeight() - font.lineHeight - 1);
        float textOffset = Math.min(FLOAT_OFFSET, maxOffset) * progress;
        graphics.pose().pushMatrix();
        graphics.pose().translate(0, textOffset);
        super.extractWidgetRenderState(graphics, mouseX, mouseY, tick);
        graphics.pose().popMatrix();
        if (hint.getString().equals(label.getString())) {
            drawLabel(graphics, label, -progress * 2, 1 - progress * 0.45f,
                    IntegrationSettingsStyle.blend(IntegrationSettingsStyle.SECONDARY, IntegrationSettingsStyle.ACCENT, progress));
        } else {
            drawLabel(graphics, hint, 0, 1, withAlpha(IntegrationSettingsStyle.SECONDARY, 1 - progress));
            drawLabel(graphics, label, -progress * 2, 1 - progress * 0.45f,
                    withAlpha(IntegrationSettingsStyle.blend(IntegrationSettingsStyle.SECONDARY,
                            IntegrationSettingsStyle.ACCENT, progress), progress));
        }
        IntegrationSettingsStyle.underline(graphics, this, isMouseOver(mouseX, mouseY), false,
                Math.round(textOffset));
    }

    private void drawLabel(GuiGraphicsExtractor graphics, Component text, float yOffset, float scale, int color) {
        String visible = IntegrationSettingsStyle.fit(font, text.getString(), getInnerWidth());
        if (visible.isEmpty()) return;
        graphics.pose().pushMatrix();
        graphics.pose().translate(getX(), getY() + yOffset);
        graphics.pose().scale(scale, scale);
        graphics.text(font, visible, 0, 0, color, false);
        graphics.pose().popMatrix();
    }

    private static int withAlpha(int color, float amount) {
        int alpha = Math.round(((color >>> 24) & 0xFF) * Math.clamp(amount, 0, 1));
        return (color & 0x00FFFFFF) | alpha << 24;
    }

    private float labelProgress() {
        long now = System.nanoTime();
        boolean target = isFocused() || !getValue().isEmpty();
        if (!labelInitialized) {
            labelInitialized = true;
            labelTarget = target;
            labelFrom = target ? 1 : 0;
            labelChangedAt = now;
            return labelFrom;
        }
        float elapsed = Math.clamp((now - labelChangedAt) / (float) LABEL_TRANSITION_NANOS, 0, 1);
        float eased = elapsed * elapsed * (3 - 2 * elapsed);
        float value = labelFrom + ((labelTarget ? 1 : 0) - labelFrom) * eased;
        if (target != labelTarget) {
            labelFrom = value;
            labelTarget = target;
            labelChangedAt = now;
        }
        return value;
    }
}
