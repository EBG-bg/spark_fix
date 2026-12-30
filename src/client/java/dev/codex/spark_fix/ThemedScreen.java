// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Keep Screen's panorama and subtitles. Only the current SparkFix page owns the blur pass. */
abstract class ThemedScreen extends Screen {
    private final boolean allowPause;

    ThemedScreen(Component title) {
        super(title);
        allowPause = true;
    }

    // Collection pages can be opened from either the pause menu or live gameplay.
    // Remember the entry state once, even when several child screens are stacked.
    ThemedScreen(Component title, Screen parent) {
        super(title);
        allowPause = parent != null && parent.isPauseScreen();
    }

    @Override public boolean isPauseScreen() { return allowPause && super.isPauseScreen(); }

    @Override protected void extractBlurredBackground(GuiGraphicsExtractor graphics) {
        if (minecraft.gui.screen() == this) IntegrationSettingsStyle.blur(graphics);
    }

    @Override protected void extractMenuBackground(GuiGraphicsExtractor graphics) {
        IntegrationSettingsStyle.background(graphics, width, height);
    }
}
