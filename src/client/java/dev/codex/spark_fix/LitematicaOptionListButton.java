// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** Uses the option's own display name, cycle order and change callbacks. */
final class LitematicaOptionListButton extends Button {
    private final Object option;
    private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();
    private Component hoverText;

    LitematicaOptionListButton(Object option, int width) {
        super(0, 0, width, 20, Component.empty(), ignored -> { }, DEFAULT_NARRATION);
        this.option = option;
        refresh();
    }

    @Override
    public void onPress(InputWithModifiers event) {
        cycle(event instanceof KeyEvent ? !event.hasShiftDown() : event.input() == GLFW.GLFW_MOUSE_BUTTON_LEFT);
    }

    @Override
    protected boolean isValidClickButton(MouseButtonInfo event) {
        return event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT || event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (active && visible && isFocused()
                && (event.key() == GLFW.GLFW_KEY_LEFT || event.key() == GLFW.GLFW_KEY_RIGHT)) {
            cycle(event.key() == GLFW.GLFW_KEY_RIGHT);
            return true;
        }
        return super.keyPressed(event);
    }

    private void cycle(boolean forward) {
        LitematicaConfigDiscovery.cycleOptionList(option, forward);
        refresh();
    }

    private void refresh() {
        var tooltip = Component.literal(LitematicaConfigDiscovery.optionListDisplayName(option));
        setMessage(tooltip.copy().withColor(IntegrationSettingsStyle.TITLE));
        Component hover = LitematicaConfigDiscovery.optionListHover(option);
        if (!hover.getString().isBlank()) tooltip.append("\n").append(hover);
        tooltip.append("\n").append(Component.translatable("config.spark_fix.litematica_option_cycle_hint"));
        hoverText = tooltip;
    }

    Component hoverText() { return hoverText; }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        float hover = hoverFade.sample(active && isHoveredOrFocused());
        IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6,
                IntegrationSettingsStyle.blend(IntegrationSettingsStyle.CONTROL_BORDER_REST,
                        IntegrationSettingsStyle.CONTROL_BORDER, hover));
        IntegrationSettingsStyle.roundedRect(graphics, getX() + 1, getY() + 1,
                getWidth() - 2, getHeight() - 2, 5,
                IntegrationSettingsStyle.blend(IntegrationSettingsStyle.CONTROL_NORMAL,
                        IntegrationSettingsStyle.CONTROL_HOVER, hover));
        extractDefaultLabel(graphics.textRenderer());
    }
}
