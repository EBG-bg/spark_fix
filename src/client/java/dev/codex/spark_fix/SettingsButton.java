package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Shared rounded action control for Spark Fix settings pages. */
final class SettingsButton extends Button {
    private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();

    SettingsButton(int x, int y, int width, int height, Component label, Runnable action) {
        super(x, y, width, height, label, ignored -> action.run(), DEFAULT_NARRATION);
    }

    @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        float hover = hoverFade.sample(isHoveredOrFocused() && active);
        int background = active
                ? IntegrationSettingsStyle.blend(IntegrationSettingsStyle.CONTROL_NORMAL,
                        IntegrationSettingsStyle.CONTROL_HOVER, hover)
                : IntegrationSettingsStyle.CONTROL_DISABLED;
        IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6, background);
        int textColor = active ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.SECONDARY;
        var font = Minecraft.getInstance().font;
        var message = Component.literal(IntegrationSettingsStyle.fit(font, getMessage().getString(), Math.max(1, getWidth() - 12)));
        graphics.centeredText(font, message, getX() + getWidth() / 2,
                getY() + (getHeight() - font.lineHeight) / 2, textColor);
    }
}
