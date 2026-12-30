// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

/** Settings metadata shared by vanilla and optional UI implementations. */
public final class SettingsContract {
    public enum Application { IMMEDIATE, RESTART }
    public record Module(String id, Application application, boolean configured, boolean active,
                         boolean dependencyPresent) {
        public boolean pendingRestart() { return dependencyPresent && application == Application.RESTART && configured != active; }
    }
    // Fabric's mod set is fixed before mixins are selected. Share that decision with the UI and registration.
    private static final boolean STANDALONE_COLLECT_PLAYERS = installed("collect_players");

    private SettingsContract() { }
    public static boolean collectionReplaced() { return STANDALONE_COLLECT_PLAYERS; }
    static boolean collectionActive() { return !collectionReplaced() && SparkFixConfig.collectPlayersEnabled(); }

    public static List<Module> modules() {
        return List.of(
                new Module("adofaigo", Application.RESTART, SparkFixConfig.adofaigoEnabled(), SparkFixConfig.adofaigoEnabledAtStartup(), true),
                new Module("rei_recipe_bridge", Application.RESTART, SparkFixConfig.reiRecipeBridgeEnabled(), SparkFixConfig.reiRecipeBridgeEnabledAtStartup() && installed("roughlyenoughitems"), installed("roughlyenoughitems")),
                new Module("litematica", Application.RESTART, SparkFixConfig.litematicaEnabled(), SparkFixConfig.litematicaEnabledAtStartup() && installed("litematica"), installed("litematica")),
                new Module("structure_finder", Application.RESTART, SparkFixConfig.structureFinderEnabled(), SparkFixConfig.structureFinderEnabledAtStartup(), true),
                new Module("collect_players", Application.IMMEDIATE, SparkFixConfig.collectPlayersEnabled(), collectionActive(), true));
    }
    public static Application application(String setting) {
        return switch (setting) {
            case "adofaigo", "rei_recipe_bridge", "litematica", "structure_finder" -> Application.RESTART;
            case "collect_players", "collect_players.original_skin", "rei.capture_unlocked_recipes",
                    "adofaigo.delay", "scroll_speed", "structure_finder.scan_threads", "structure_finder.similarity",
                    "structure_finder.paused" -> Application.IMMEDIATE;
            default -> throw new IllegalArgumentException("Unknown setting: " + setting);
        };
    }
    private static boolean installed(String id) { return FabricLoader.getInstance().isModLoaded(id); }
}
