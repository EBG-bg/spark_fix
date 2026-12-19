// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Five marked column counts; persisted together when the screen closes. */
final class LitematicaCompactnessSlider extends SettingsSlider {
    private static final int LEVELS = 5;
    private final Runnable changed;

    LitematicaCompactnessSlider(int x, int y, int width, Runnable changed) {
        super(x, y, width, 20, normalizedValue());
        this.changed = changed;
        setTooltip(Tooltip.create(Component.translatable("config.spark_fix.litematica_compactness_hint")));
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        setMessage(Component.translatable("config.spark_fix.litematica_compactness", level()));
    }

    @Override
    protected void applyValue() {
        SparkFixConfig.setLitematicaCompactness(level());
        changed.run();
    }

    @Override
    public void setValue(double next) {
        super.setValue(snap(next));
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (active && isFocused() && (event.isLeft() || event.isRight())) {
            setValue(value + (event.isRight() ? 1.0 : -1.0) / (LEVELS - 1));
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    protected void drawMarks(GuiGraphicsExtractor graphics, int y) {
        for (int i = 1; i < LEVELS - 1; i++) {
            if (i == level() - 1) continue;
            int x = stopLeft(i) + HANDLE_WIDTH / 2;
            graphics.fill(x, y - 2, x + 1, y + 2, IntegrationSettingsStyle.MUTED);
        }
    }

    private int stopLeft(int index) {
        return getX() + (int) Math.round(index / (double) (LEVELS - 1) * (getWidth() - HANDLE_WIDTH));
    }

    private int level() {
        return 1 + (int) Math.round(value * (LEVELS - 1));
    }

    private static double snap(double normalized) {
        int index = Math.clamp((int) Math.round(normalized * (LEVELS - 1)), 0, LEVELS - 1);
        return index / (double) (LEVELS - 1);
    }

    private static double normalizedValue() {
        return (Math.clamp((int) Math.round(SparkFixConfig.litematicaCompactness()), 1, LEVELS) - 1.0) / (LEVELS - 1);
    }
}
