// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A streamlined numeric editor opened by a brief right-click on the pause-menu icon. */
public final class AdofoigoLaunchDelayScreen extends ThemedScreen {
    private static final int[] QUICK_PRESETS = {0, 5, 15, 30};
    private final Screen parent;
    private int seconds = SparkFixConfig.adofaigoLaunchDelaySeconds();
    private int panelLeft;
    private int panelTop;
    private int panelWidth;
    private int panelHeight;
    private SettingsSearchBox input;
    private Button done;

    public AdofoigoLaunchDelayScreen(Screen parent) {
        super(Component.translatable("config.spark_fix.adofaigo_delay_title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        String draft = input == null ? Integer.toString(seconds) : input.getValue();
        panelWidth = Math.min(220, Math.max(1, width - 16));
        panelHeight = Math.min(124, Math.max(106, height - 16));
        panelLeft = (width - panelWidth) / 2;
        panelTop = (height - panelHeight) / 2;

        int innerWidth = Math.max(1, panelWidth - 32);
        int unitWidth = font.width(Component.translatable("config.spark_fix.adofaigo_delay_unit"));
        int inputWidth = Math.max(48, Math.min(innerWidth - unitWidth - 8, 96));
        int inputLeft = panelLeft + (panelWidth - inputWidth - 6 - unitWidth) / 2;
        int inputTop = panelTop + 30;
        input = addRenderableWidget(new SettingsSearchBox(font, inputLeft, inputTop, inputWidth, 21,
                Component.translatable("config.spark_fix.adofaigo_delay_title")));
        input.setMaxLength(4);
        input.setValue(draft);

        int presetY = inputTop + 37;
        int presetGap = 4;
        int presetWidth = Math.max(1, (innerWidth - presetGap * (QUICK_PRESETS.length - 1)) / QUICK_PRESETS.length);
        int presetLeft = panelLeft + (panelWidth - (presetWidth * QUICK_PRESETS.length
                + presetGap * (QUICK_PRESETS.length - 1))) / 2;
        for (int i = 0; i < QUICK_PRESETS.length; i++) {
            int preset = QUICK_PRESETS[i];
            addRenderableWidget(new SettingsButton(presetLeft + i * (presetWidth + presetGap), presetY,
                    presetWidth, 16, Component.literal(preset + "s"), () -> {
                        input.setValue(Integer.toString(preset));
                        input.moveCursorToEnd(false);
                    }));
        }

        int buttonTop = panelTop + panelHeight - 28;
        int buttonGap = Math.min(8, Math.max(1, panelWidth / 12));
        int buttonWidth = Math.max(1, (innerWidth - buttonGap) / 2);
        int buttonLeft = panelLeft + (panelWidth - buttonWidth * 2 - buttonGap) / 2;
        addRenderableWidget(new SettingsButton(buttonLeft, buttonTop, buttonWidth, 20,
                Component.translatable("config.spark_fix.cancel"), this::onClose));
        done = addRenderableWidget(new SettingsButton(buttonLeft + buttonWidth + buttonGap, buttonTop, buttonWidth, 20,
                Component.translatable("config.spark_fix.done"), this::saveAndClose));
        input.setResponder(this::updateValue);
        updateValue(draft);
    }

    @Override
    protected void setInitialFocus() {
        setInitialFocus(input);
        input.moveCursorToEnd(false);
        input.setHighlightPos(0);
    }

    private void updateValue(String text) {
        try {
            int value = Integer.parseInt(text.trim());
            if (value < 0 || value > SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS) {
                throw new NumberFormatException();
            }
            seconds = value;
            input.setTextColor(IntegrationSettingsStyle.TITLE);
            input.setInvalid(false);
            done.active = true;
        } catch (NumberFormatException ignored) {
            input.setTextColor(IntegrationSettingsStyle.CONTROL_ERROR);
            input.setInvalid(true);
            done.active = false;
        }
    }

    private void saveAndClose() {
        if (!done.active) return;
        int previous = SparkFixConfig.adofaigoLaunchDelaySeconds();
        SparkFixConfig.setAdofoigoLaunchDelaySeconds(seconds);
        if (SparkFixConfig.trySave()) {
            if (parent instanceof PauseScreen pauseScreen) {
                pauseScreen.children().stream()
                        .filter(widget -> widget instanceof com.adofaigo.client.AdofoigoIconButton)
                        .map(widget -> (com.adofaigo.client.AdofoigoIconButton) widget)
                        .forEach(com.adofaigo.client.AdofoigoIconButton::refreshDelayTooltip);
            }
            onClose();
        } else {
            SparkFixConfig.setAdofoigoLaunchDelaySeconds(previous);
            SettingsSaveFeedback.showFailure(this, this::saveAndClose);
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(parent);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if ((event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)
                && getFocused() == input) {
            saveAndClose();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractBackground(graphics, mouseX, mouseY, tick);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, panelTop, panelWidth, panelHeight);
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 16, panelTop + 12, panelWidth - 32);
        int unitY = input.getBottom() - font.lineHeight - 3;
        graphics.text(font, Component.translatable("config.spark_fix.adofaigo_delay_unit"),
                input.getRight() + 6, unitY, IntegrationSettingsStyle.SECONDARY, false);
        Component hint = done.active ? Component.translatable("config.spark_fix.adofaigo_delay_zero")
                : Component.translatable("config.spark_fix.adofaigo_delay_range", SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS);
        graphics.centeredText(font, IntegrationSettingsStyle.fit(font, hint.getString(), panelWidth - 24),
                width / 2, input.getBottom() + 4,
                done.active ? IntegrationSettingsStyle.SECONDARY : IntegrationSettingsStyle.CONTROL_ERROR);
    }
}
