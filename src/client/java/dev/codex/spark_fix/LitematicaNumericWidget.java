// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Numeric editing with MaLiLib's own bounds and slider/text preference. */
final class LitematicaNumericWidget extends AbstractWidget {
    private static final SystemToast.SystemToastId INVALID_INPUT_TOAST = new SystemToast.SystemToastId();
    private final Font font;
    private final Object option;
    private final boolean integer;
    private final double minimum;
    private final double maximum;
    private final EditBox input;
    private final ValueSlider slider;
    private final SettingsIconButton toggle;
    private AbstractWidget focused;
    private boolean syncing;
    private boolean draftDirty;
    private boolean invalidDraft;
    private Component feedback;

    LitematicaNumericWidget(Font font, Object option, String name, int width) {
        super(0, 0, width, heightFor(width), Component.literal(name));
        this.font = font;
        this.option = option;
        integer = LitematicaConfigDiscovery.integerOption(option);
        minimum = LitematicaConfigDiscovery.number(option, integer ? "getMinIntegerValue" : "getMinDoubleValue");
        maximum = LitematicaConfigDiscovery.number(option, integer ? "getMaxIntegerValue" : "getMaxDoubleValue");
        input = new EditBox(font, 0, (20 - font.lineHeight) / 2, width, font.lineHeight + 2, getMessage());
        IntegrationSettingsStyle.textField(input);
        input.setMaxLength(64);
        input.setValue(LitematicaConfigDiscovery.value(option));
        input.setResponder(this::edit);
        slider = new ValueSlider();
        toggle = new SettingsIconButton(0, 0, 18, SettingsIconButton.Icon.MODE,
                Component.translatable("config.spark_fix.litematica_numeric_mode"), () -> {
                    if (!LitematicaConfigDiscovery.usesSlider(option)) commitDraft();
                    LitematicaConfigDiscovery.toggleSlider(option);
                    syncFromOption();
                    focus(body());
                }, true) {
            // The containing screen draws this at screen coordinates after its scissor is removed.
            @Override protected void extractTooltipForNextRenderPass(GuiGraphicsExtractor graphics, int x, int y) { }
        };
        setWidth(width);
    }

    static int heightFor(int width) { return width < 58 ? 42 : 20; }

    @Override public void setWidth(int width) {
        super.setWidth(width);
        setHeight(heightFor(width));
        if (input == null) return;
        int bodyWidth = width < 58 ? width : width - 22;
        input.setWidth(Math.max(1, bodyWidth));
        slider.setWidth(Math.max(1, bodyWidth));
        toggle.setX(width < 58 ? 0 : width - 18);
        toggle.setY(width < 58 ? 24 : 1);
    }

    private AbstractWidget body() { return LitematicaConfigDiscovery.usesSlider(option) ? slider : input; }

    Component hoverText(double x, double y) {
        if (toggle.isMouseOver(x, y)) return toggle.getMessage();
        return feedback == null ? rangeHint() : feedback.copy().append("\n").append(rangeHint());
    }

    private Component rangeHint() {
        return Component.translatable(integer ? "config.spark_fix.litematica_numeric_range_integer"
                : "config.spark_fix.litematica_numeric_range_decimal", bound(minimum), bound(maximum));
    }

    private String bound(double value) { return integer ? Long.toString((long) value) : Double.toString(value); }

    private double current() {
        return LitematicaConfigDiscovery.number(option, integer ? "getIntegerValue" : "getDoubleValue");
    }

    private void edit(String text) {
        if (syncing) return;
        draftDirty = true;
        feedback = null;
        invalidDraft = parseDraft(text) == null;
        input.setTextColor(invalidDraft ? IntegrationSettingsStyle.CONTROL_ERROR : IntegrationSettingsStyle.TITLE);
    }

    private Double parseDraft(String text) {
        try {
            String value = text.strip();
            double number = integer ? Integer.parseInt(value) : Double.parseDouble(value);
            if (!Double.isFinite(number) || number < minimum || number > maximum) throw new NumberFormatException();
            return number;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** Native text stays a draft until Enter, blur or switching to the slider. */
    private void commitDraft() {
        if (!draftDirty) return;
        String draft = input.getValue();
        Double value = parseDraft(draft);
        if (value != null) LitematicaConfigDiscovery.setNumber(option, value, integer);
        String actual = LitematicaConfigDiscovery.value(option);
        syncFromOption();
        if (value == null) {
            feedback = Component.translatable("config.spark_fix.litematica_numeric_rejected", draft, actual);
        } else if (Double.compare(current(), value) != 0) {
            feedback = Component.translatable("config.spark_fix.litematica_numeric_adjusted", actual);
        }
        if (feedback != null) {
            input.setTextColor(IntegrationSettingsStyle.WARNING);
            Minecraft client = Minecraft.getInstance();
            if (client != null && client.gui != null && client.gui.toastManager() != null) {
                SystemToast.addOrUpdate(client.gui.toastManager(), INVALID_INPUT_TOAST,
                        Component.translatable("config.spark_fix.litematica_numeric_not_applied", getMessage()),
                        feedback.copy().append("\n").append(rangeHint()));
            }
        }
    }

    private void focus(AbstractWidget widget) {
        if (focused == input && widget != input) commitDraft();
        if (focused != null) focused.setFocused(false);
        focused = widget;
        focused.setFocused(isFocused());
    }

    @Override public void setFocused(boolean focused) {
        if (!focused) commitDraft();
        super.setFocused(focused);
        if (this.focused == null) this.focused = body();
        this.focused.setFocused(focused);
        if (!focused && option instanceof LitematicaRenderLayerSettings.Setting) syncFromOption();
    }

    private void syncFromOption() {
        String current = LitematicaConfigDiscovery.value(option);
        syncing = true;
        try { if (!input.getValue().equals(current)) input.setValue(current); }
        finally { syncing = false; }
        draftDirty = false;
        invalidDraft = false;
        input.setTextColor(IntegrationSettingsStyle.TITLE);
        slider.sync();
    }

    @Override protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int x, int y, float tick) {
        if (!input.isFocused() && option instanceof LitematicaRenderLayerSettings.Setting) syncFromOption();
        var body = body();
        body.extractRenderState(graphics, x, y, tick);
        if (body == input) IntegrationSettingsStyle.underline(graphics, input, input.isMouseOver(x, y), invalidDraft);
        toggle.extractRenderState(graphics, x, y, tick);
    }

    @Override public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
        if (toggle.mouseClicked(click, doubled)) return true;
        AbstractWidget body = body();
        if (!body.mouseClicked(click, doubled)) return false;
        focus(body);
        return true;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) { return body().mouseDragged(event, dx, dy); }
    @Override public boolean mouseReleased(MouseButtonEvent event) { return body().mouseReleased(event); }
    @Override public boolean keyPressed(KeyEvent event) {
        if (focused == input && (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)) {
            commitDraft();
            return true;
        }
        if (event.key() == GLFW.GLFW_KEY_TAB) {
            if (event.hasShiftDown() ? focused != toggle : focused == toggle) return false;
            focus(focused == toggle ? body() : toggle);
            return true;
        }
        return focused != null && focused.keyPressed(event);
    }
    @Override public boolean charTyped(CharacterEvent event) { return focused != null && focused.charTyped(event); }
    @Override public boolean preeditUpdated(PreeditEvent event) { return focused != null && focused.preeditUpdated(event); }
    @Override protected void updateWidgetNarration(NarrationElementOutput output) { defaultButtonNarrationText(output); }

    private final class ValueSlider extends AbstractSliderButton {
        ValueSlider() {
            super(0, 0, LitematicaNumericWidget.this.getWidth(), 20, Component.empty(), 0);
            sync();
        }
        void sync() {
            value = maximum > minimum ? Math.clamp((current() - minimum) / (maximum - minimum), 0, 1) : 0;
            updateMessage();
        }
        @Override protected void updateMessage() { setMessage(Component.literal(LitematicaConfigDiscovery.value(option))); }
        @Override public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
            int center = getX() + HANDLE_WIDTH / 2
                    + (int) Math.round(value * (getWidth() - HANDLE_WIDTH));
            int trackLeft = getX() + HANDLE_WIDTH / 2;
            int trackRight = getX() + getWidth() - HANDLE_WIDTH / 2;
            int trackY = getY() + 15;
            graphics.fill(trackLeft, trackY, trackRight, trackY + 2, IntegrationSettingsStyle.SCROLL_TRACK);
            graphics.fill(trackLeft, trackY, center, trackY + 2, IntegrationSettingsStyle.ACCENT);
            IntegrationSettingsStyle.roundedRect(graphics, center - 2, getY() + 11, 4, 8, 2,
                    isHovered() || isFocused() ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.MUTED);
            graphics.text(font, getMessage(), getX() + (getWidth() - font.width(getMessage())) / 2,
                    getY() + 1, IntegrationSettingsStyle.TITLE);
            handleCursor(graphics);
        }
        @Override protected void applyValue() {
            double next = minimum * (1 - value) + maximum * value;
            if (integer) next = Math.round(next);
            LitematicaConfigDiscovery.setNumber(option, Math.clamp(next, minimum, maximum), integer);
            feedback = null;
            syncFromOption();
        }
        @Override public boolean keyPressed(KeyEvent event) {
            if (event.key() == GLFW.GLFW_KEY_LEFT || event.key() == GLFW.GLFW_KEY_RIGHT) {
                double step = integer ? 1 : (maximum - minimum) / 100.0;
                double next = Math.clamp(current() + (event.key() == GLFW.GLFW_KEY_RIGHT ? step : -step), minimum, maximum);
                if (maximum > minimum) setValue((next - minimum) / (maximum - minimum));
                return true;
            }
            return super.keyPressed(event);
        }
        @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) { return false; }
    }
}
