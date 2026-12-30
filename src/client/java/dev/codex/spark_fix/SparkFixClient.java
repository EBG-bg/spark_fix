// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import cn.reibridge.config.BridgeConfig;
import cn.reibridge.recipe.RecipeCaptureStore;
import com.adofaigo.client.AdofoigoLaunchHud;
import com.adofaigo.client.SteamLauncher;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.PauseScreen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Stops TabTPS's non-daemon schedulers before the JVM waits for them to exit.
 */
public final class SparkFixClient implements ClientModInitializer {
    static final Logger LOGGER = LoggerFactory.getLogger("spark_fix");
    private static final String LEGACY_COMPAT_PACK = "file/spark_fix-26.2-resource-compat.zip";
    // SPDX-SnippetBegin
    // SPDX-License-Identifier: CC0-1.0
    // SPDX-SnippetCopyrightText: 2026 DianBing
    private static final AtomicBoolean CLEANUP_STARTED = new AtomicBoolean();
    // SPDX-SnippetEnd

    @Override
    public void onInitializeClient() {
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
            var repository = client.getResourcePackRepository();
            if (repository.removePack(LEGACY_COMPAT_PACK)) {
                client.options.updateResourcePacks(repository);
                client.options.save();
                client.reloadResourcePacks();
                LOGGER.info("Disabled the obsolete external spark_fix compatibility pack.");
            }
        });
        SparkFixConfig.load();
        RuntimeMetrics.register();
        SparkFixQuickSearchScreen.register();
        ItemTextureDiagnostics.register();
        StructureFinderXaeroBridge.register();
        if (SparkFixConfig.adofaigoEnabledAtStartup()) AdofoigoLaunchHud.register();
        if (SparkFixConfig.structureFinderEnabledAtStartup()) StructureFinder.register();
        // The pause-menu shortcut for Structure Finder is independent of collection ownership.
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof PauseScreen pause) PauseMenuTools.add(client, pause);
        });
        if (SettingsContract.collectionReplaced()) {
            LOGGER.info("Detected collect_players. Skipping SparkFix's built-in collection module.");
        } else {
            CollectPlayers.register();
            CollectHeadHighlight.register();
        }
        if (FabricLoader.getInstance().isModLoaded("roughlyenoughitems")) {
            BridgeConfig.load();
            if (SparkFixConfig.reiRecipeBridgeEnabledAtStartup()) {
                ClientTickEvents.END_CLIENT_TICK.register(client -> RecipeCaptureStore.tick());
                ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> RecipeCaptureStore.disconnect(connection));
                ClientLifecycleEvents.CLIENT_STOPPING.register(client -> RecipeCaptureStore.shutdown());
            }
        }
        LOGGER.info(
            "Loaded. ADOFAI={}, REI recipe bridge={}, REI transfer fallback and client compatibility fixes are ready.",
            SparkFixConfig.adofaigoEnabledAtStartup(),
            SparkFixConfig.reiRecipeBridgeEnabledAtStartup()
        );
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> SteamLauncher.cancelPendingLaunch());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> SteamLauncher.cancelPendingLaunch());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> SparkFixConfig.flushPendingSaves());
    }

    // SPDX-SnippetBegin
    // SPDX-License-Identifier: CC0-1.0
    // SPDX-SnippetCopyrightText: 2026 DianBing
    public static void shutdownTabTps() {
        if (!FabricLoader.getInstance().isModLoaded("tabtps-fabric") || !CLEANUP_STARTED.compareAndSet(false, true)) {
            return;
        }

        try {
            Class<?> fabricClass = Class.forName("xyz.jpenilla.tabtps.fabric.TabTPSFabric");
            Object fabricInstance = fabricClass.getMethod("get").invoke(null);
            Object tabTps = fabricClass.getMethod("tabTPS").invoke(fabricInstance);
            tabTps.getClass().getMethod("shutdown").invoke(tabTps);
            LOGGER.info("Cleaned up TabTPS.");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
            // An optional compatibility failure must not interrupt Minecraft's shutdown.
            LOGGER.error("Failed to clean up TabTPS. Minecraft will continue shutting down.", exception);
        }
    }
    // SPDX-SnippetEnd
}
