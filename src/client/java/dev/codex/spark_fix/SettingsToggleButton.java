package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

import java.util.function.BooleanSupplier;

/** Shared binary setting control with smooth sliding thumb and track color interpolation. */
final class SettingsToggleButton extends Button {
    private final BooleanSupplier selected;
    private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();
    private final IntegrationSettingsStyle.HoverFade stateFade;

    SettingsToggleButton(int x, int y, int width, int height, Component label,
                         BooleanSupplier selected, Runnable action) {
        super(x, y, width, height, label, ignored -> action.run(), DEFAULT_NARRATION);
        this.selected = selected;
        this.stateFade = new IntegrationSettingsStyle.HoverFade(selected.getAsBoolean());
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        IntegrationSettingsStyle.toggle(graphics, Minecraft.getInstance().font, getMessage(),
                getX(), getY(), getWidth(), getHeight(),
                stateFade.sample(selected.getAsBoolean()),
                hoverFade.sample(isHoveredOrFocused() && active));
    }
}

