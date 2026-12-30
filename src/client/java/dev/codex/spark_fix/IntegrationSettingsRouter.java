// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;

/** Selects the enhanced screen only when the optional owo library is present. */
public final class IntegrationSettingsRouter {
    private IntegrationSettingsRouter() {
    }

    public static Screen create(Screen parent) {
        Screen enhanced = optional(parent, "dev.codex.spark_fix.OwoIntegrationSettingsScreen");
        return enhanced != null ? enhanced : new VanillaIntegrationSettingsScreen(parent);
    }

    public static Screen createLitematica(Screen parent) {
        Screen enhanced = optional(parent, "dev.codex.spark_fix.OwoLitematicaSettingsScreen");
        return enhanced != null ? enhanced : new VanillaLitematicaSettingsScreen(parent);
    }

    private static Screen optional(Screen parent, String name) {
        if (!FabricLoader.getInstance().isModLoaded("owo")) return null;
        try {
            return Class.forName(name, true, IntegrationSettingsRouter.class.getClassLoader())
                    .asSubclass(Screen.class).getDeclaredConstructor(Screen.class).newInstance(parent);
        } catch (ReflectiveOperationException | ClassCastException | LinkageError exception) {
            SparkFixClient.LOGGER.warn("Could not load {}. Using vanilla settings.", name, exception);
            return null;
        }
    }
}
