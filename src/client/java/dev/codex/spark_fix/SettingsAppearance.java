// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.util.Locale;
import java.util.Properties;

/** A draft stays independent of the shared configuration until the player saves it. */
record SettingsAppearance(Theme theme, int brightness, int transparency, int blur) {
    enum Theme {
        SKY, DUSK, NIGHT;

        String key() { return name().toLowerCase(Locale.ROOT); }
    }

    static final int GAME_BLUR = -1;
    static final int MAX_BLUR = 10;
    // At least 60% panel opacity keeps text readable against high-contrast worlds.
    static final int MAX_TRANSPARENCY = 40;
    static final SettingsAppearance DEFAULT = new SettingsAppearance(Theme.DUSK, 65, 27, GAME_BLUR);

    SettingsAppearance {
        brightness = Math.clamp(brightness, 0, 100);
        transparency = Math.clamp(transparency, 0, MAX_TRANSPARENCY);
        blur = Math.clamp(blur, GAME_BLUR, MAX_BLUR);
    }

    static SettingsAppearance read(Properties properties) {
        Theme theme;
        try {
            theme = Theme.valueOf(properties.getProperty("ui.theme", DEFAULT.theme.key()).strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            theme = DEFAULT.theme;
        }
        return new SettingsAppearance(theme, number(properties, "ui.background_brightness", DEFAULT.brightness),
                number(properties, "ui.panel_transparency", DEFAULT.transparency),
                number(properties, "ui.background_blur", DEFAULT.blur));
    }

    private static int number(Properties properties, String key, int fallback) {
        String value = properties.getProperty(key);
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    void write(Properties properties) {
        properties.setProperty("ui.theme", theme.key());
        properties.setProperty("ui.background_brightness", Integer.toString(brightness));
        properties.setProperty("ui.panel_transparency", Integer.toString(transparency));
        properties.setProperty("ui.background_blur", Integer.toString(blur));
    }
}
