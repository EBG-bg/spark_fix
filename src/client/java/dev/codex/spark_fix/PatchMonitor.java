// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Describes installed repair hooks; it never loads an optional target just to inspect it. */
final class PatchMonitor {
    private static final String CLIENT = "dev.codex.spark_fix.mixin.client.";
    private static final String BRIDGE = "cn.reibridge.mixin.";

    enum State {
        LOADED, WAITING, PARTIAL, UNMATCHED, ABSENT, UNSUPPORTED, DISABLED, SKIPPED, READY;

        boolean needsAttention() { return this == PARTIAL || this == UNMATCHED || this == UNSUPPORTED; }
        String key() { return "gui.spark_fix.patch_monitor.state." + name().toLowerCase(java.util.Locale.ROOT); }
    }

    record Hook(String mixin, List<String> methods, String optionalMod, Set<String> optionalVersions) {
        Hook(String mixin, List<String> methods) { this(mixin, methods, "", Set.of()); }
        boolean applies(Map<String, String> mods) {
            return optionalMod.isEmpty() || mods.containsKey(optionalMod)
                    && (optionalVersions.isEmpty() || optionalVersions.contains(mods.get(optionalMod)));
        }
    }
    record Patch(String id, String mod, String version, String integration, List<Hook> hooks) {
        String titleKey() { return "gui.spark_fix.patch_monitor." + id + ".title"; }
        String descriptionKey() { return "gui.spark_fix.patch_monitor." + id + ".description"; }
    }
    record Report(Patch patch, State state, int found, int expected, String target) { }

    private static Hook hook(String mixin, String... methods) {
        return new Hook(CLIENT + mixin, List.of(methods));
    }
    private static Hook bridge(String mixin, String... methods) {
        return new Hook(BRIDGE + mixin, List.of(methods));
    }
    private static Patch patch(String id, String mod, Hook... hooks) {
        return new Patch(id, mod, "", "", List.of(hooks));
    }

    static final List<Patch> PATCHES = List.of(
            new Patch("modmenu_badge", "modmenu", PatchSelection.MOD_MENU_VERSION, "", List.of(
                    hook("ModMenuUpdateBadgeMixin", "sparkFix$lookupBadgeConfig", "sparkFix$formatModCount"))),
            new Patch("modernfix_startup", "modernfix", PatchSelection.MODERNFIX_VERSION, "", List.of(
                    hook("ModernFixStartupMixin", "sparkFix$releaseStartupReserve"))),
            new Patch("placement_startup", "litematica", PatchSelection.LITEMATICA_VERSION, "litematica", List.of(
                    new Hook(CLIENT + "LitematicaPlacementStartupMixin", List.of("sparkFix$skipEmptyPoolGc"),
                            "malilib", Set.of(PatchSelection.MALILIB_VERSION)))),
            patch("chunk_grid", "", hook("ChunkLoadingGridMixin", "sparkFix$drawChunkRuns")),
            patch("nbt_writes", "", hook("NbtFileWriteMixin", "sparkFix$combineCompressedWrites")),
            patch("chunk_tickets", "", hook("EmptyChunkTicketsMixin", "sparkFix$writeTickets")),
            patch("gui_layers", "", hook("GuiLayerLookupMixin", "sparkFix$startLayer", "sparkFix$rememberLayer",
                    "sparkFix$checkLayer", "sparkFix$clearLayers")),
            new Patch("continuity_overlay", "continuity", PatchSelection.CONTINUITY_VERSION, "", List.of(
                    hook("ContinuityOverlayMixin", "sparkFix$overlayBlocks"))),
            new Patch("sodium_color_slices", "sodium", PatchSelection.SODIUM_VERSION, "", List.of(
                    hook("SodiumLevelColorCacheMixin", "sparkFix$hasColorSlices", "sparkFix$colorSlices"))),
            new Patch("sodium_material", "sodium", PatchSelection.SODIUM_VERSION, "", List.of(
                    hook("SodiumQuadRenderTypeMixin", "sparkFix$itemRenderType"))),
            new Patch("sodium_culling", "sodium", PatchSelection.SODIUM_VERSION, "", List.of(
                    hook("SodiumOcclusionCullerMixin", "sparkFix$hasOutgoingPath"))),
            new Patch("iris_tangents", "iris", PatchSelection.IRIS_TANGENT_VERSION, "", List.of(
                    new Hook(CLIENT + "IrisTangentMixin", List.of("sparkFix$inverseLength"),
                            "sodium", Set.of(PatchSelection.SODIUM_VERSION)))),
            new Patch("iris_gui_items", "iris", "1.11.2+mc26.2", "", List.of(
                    hook("IrisGuiItemAtlasMixin", "sparkFix$clearItemAtlas", "sparkFix$drawItemSlot"),
                    hook("IrisGuiDepthQueryMixin", "sparkFix$useAtlasDepth"),
                    new Hook(CLIENT + "ImmediatelyFastAnimatedAtlasMixin", List.of("sparkFix$clearAnimatedItemAtlas"),
                            "immediatelyfast", Set.of("1.16.5+26.2")))),
            patch("singleplayer_exit", "", hook("IntegratedServerThreadFixMixin", "sparkFix$refreshChatOnRenderThread")),
            patch("tabtps_exit", "tabtps-fabric", hook("TabTpsShutdownMixin", "sparkFix$shutdownTabTps")),
            new Patch("patpat_keys", "multi-key-bindings", PatchHooks.MULTI_KEY_BINDINGS_VERSION, "", List.of(
                    new Hook(CLIENT + "MultiKeyBindingsProfileMixin", List.of("sparkFix$keepPatPatCombination"),
                            "patpat", Set.of(PatchHooks.PATPAT_VERSION)))),
            new Patch("zoomify_keys", "zoomify", PatchHooks.ZOOMIFY_VERSION, "", List.of(
                    hook("ZoomifyKeyLabelsMixin", "sparkFix$translateZoomKeys"))),
            patch("ali_wait", "ali", hook("AliJeiClientCompatibilityMixin", "sparkFix$skipUnavailableServerWait")),
            new Patch("ali_recipe_font", "ali", "2.5.0", "", List.of(
                    hook("AliFontInitializationMixin", "sparkFix$deferEllipsisWidth", "sparkFix$currentEllipsisWidth"))),
            patch("chat_history", "chatpatches",
                    hook("ChatPatchesHolderSetCodecMixin", "sparkFix$allowChatPatchesHolderSet"),
                    new Hook(CLIENT + "ChatPatchesSaveMixin", List.of("sparkFix$rememberRegistries",
                            "sparkFix$bindSaveRegistries", "sparkFix$saveJsonOps"), "chatpatches", ChatPatchesCodecSupport.SAVE_VERSIONS)),
            patch("waypoint_updates", "", hook("ClientWaypointManagerFixMixin", "sparkFix$recoverOrphanWaypointUpdate")),
            new Patch("locator", "player-locator-plus", "2.4.0", "", List.of(hook("PlayerLocatorPlusProjectionMixin",
                    "sparkFix$rememberUpdatedMarker", "sparkFix$forgetRemovedMarkers", "sparkFix$clearProjectionOrigins",
                    "sparkFix$selectMarkerOrigin", "sparkFix$projectFromMarkerOrigin", "sparkFix$useMainCameraViewVector"))),
            new Patch("axiom_font_inputs", "axiom", PatchSelection.AXIOM_VERSION, "", List.of(
                    hook("AxiomFontAtlasMixin", "sparkFix$keepFontInputs", "sparkFix$freeFontInputs"))),
            new Patch("flashback_font_inputs", "flashback", PatchSelection.FLASHBACK_VERSION, "", List.of(
                    hook("FlashbackFontAtlasMixin", "sparkFix$keepGlyphRanges", "sparkFix$freeGlyphRanges"),
                    hook("FlashbackReplayFontsMixin", "sparkFix$deferReplayFonts", "sparkFix$prepareReplayFonts"))),
            patch("axiom_fonts", "axiom", hook("AxiomEditorUIFontMixin", "sparkFix$recoverFailedChineseAtlas"),
                    hook("AxiomImAssertCallbackMixin", "sparkFix$captureFontAtlasOverflow")),
            patch("axiom_labels", "axiom", hook("AxiomLiteralTextMixin", "sparkFix$copyAirLabel",
                    "sparkFix$copyEntitiesLabel", "sparkFix$keepExistingLabel")),
            patch("rei_placement", "roughlyenoughitems", hook("ReiClientTransferMixin", "sparkFix$useVanillaContainerClicks")),
            patch("boat_use", "", hook("BoatHandsBusyMixin", "sparkFix$recordBoatHandsBusy", "sparkFix$clearBoatHandsBusy",
                    "sparkFix$ignoreStaleRowingState"), hook("BoatConsumableUseMixin", "sparkFix$allowConsumablesWhileRowing",
                    "sparkFix$fallThroughFailedBlockUse"),
                    hook("BoatConsumableRendererMixin", "sparkFix$showConsumableUseAnimation")),
            patch("printer_scan", "litematica-printer", hook("PrinterInvalidBoundsMixin", "sparkFix$skipInvalidBounds"),
                    hook("PrinterScanBoundsMixin", "sparkFix$preserveEmptyIntersection"),
                    hook("PrinterIteratorBudgetMixin", "sparkFix$pauseFilteredScan"),
                    hook("PrinterScanPhaseMixin", "sparkFix$boundInnerScan")),
            patch("printer_connection", "litematica-printer", hook("PrinterMovementPacketFixMixin", "sparkFix$preserveStatusPacket")),
            patch("printer_settings", "litematica-printer", hook("PrinterConfigSaveMixin", "sparkFix$selectPrinterSettings",
                    "sparkFix$loadHiddenOptions", "sparkFix$saveHiddenOptions", "sparkFix$preserveOtherPrinterSettings")),
            new Patch("xaero_regions", "xaeroworldmap", PatchSelection.WORLD_MAP_VERSION, "", List.of(
                    hook("XaeroRegionLookupMixin", "sparkFix$findNearbyRegion", "sparkFix$regionStored", "sparkFix$regionRemoved"))),
            new Patch("xaero_chunk_flag", "xaeroworldmap", PatchSelection.WORLD_MAP_VERSION, "", List.of(
                    hook("XaeroMapWriterMixin", "sparkFix$readMapChunkFlag"))),
            new Patch("xaero_tint", "xaeroworldmap", PatchSelection.WORLD_MAP_VERSION, "", List.of(
                    hook("XaeroBlockTintMixin", "sparkFix$sampleTint"))),
            new Patch("xaero_radar", "xaerominimap", PatchSelection.MINIMAP_VERSION, "", List.of(
                    hook("XaeroRadarListMixin", "sparkFix$resetRadarSettings"),
                    hook("XaeroRadarUpdateMixin", "sparkFix$readRadarSetting"),
                    hook("XaeroRadarCategoryMixin", "sparkFix$prepareRules"),
                    hook("XaeroRadarResolverMixin", "sparkFix$activeIncludes", "sparkFix$activeExcludes"))),
            patch("xaero_cleanup", "xaerominimap", hook("XaeroGuiWaypointsMixin", "sparkFix$addDeathpointButton",
                    "sparkFix$updateDeathpointButton", "sparkFix$refreshDeleteButtons", "sparkFix$clickDeleteButton")),
            new Patch("rei_history", "roughlyenoughitems", "", "rei", List.of(
                    bridge("ClientPacketListenerMixin", "reiRecipeBridge$mergeCapturedRecipes", "reiRecipeBridge$removeCapturedRecipes",
                            "reiRecipeBridge$snapshotUnlockedRecipes"),
                    bridge("REIConfigObjectMixin", "reiRecipeBridge$provideLocalRecipes"))),
            new Patch("rei_menus", "roughlyenoughitems", "", "rei", List.of(
                    bridge("REIFreshScissorStackMixin", "reiRecipeBridge$useFullGuiScissorRoot"),
                    bridge("REIMenuTooltipMixin", "reiRecipeBridge$deferMenuTooltip"),
                    bridge("REISubMenuEntryMixin", "reiRecipeBridge$keepSubmenuOnScreen"),
                    bridge("REIMenuRenderMixin", "reiRecipeBridge$renderDeferredSubmenus"))),
            new Patch("rei_recipe_fallback", "roughlyenoughitems", "", "rei", List.of(
                    bridge("ClientRecipeFallbackMixin", "sparkFix$includeServerUnlockedRecipes",
                            "sparkFix$keepFallbackOnServerRecipeAdd"),
                    bridge("DisplayRegistryImplMixin", "sparkFix$removeFallbackBeforeServerRecipes",
                            "sparkFix$restoreUnlockedServerRecipes"))),
            new Patch("litematica_page", "litematica", "", "litematica", List.of(
                    hook("LitematicaMainMenuMixin", "sparkFix$addSettingsButton"),
                    hook("LitematicaEntryRenderMixin", "sparkFix$drawProjectionEntry")))
    );

    private PatchMonitor() { }

    static List<Report> snapshot() {
        var loader = FabricLoader.getInstance();
        Map<String, String> mods = new java.util.HashMap<>();
        loader.getAllMods().forEach(mod -> mods.put(mod.getMetadata().getId(), mod.getMetadata().getVersion().getFriendlyString()));
        var hooks = PatchHooks.snapshot();
        List<Report> reports = new ArrayList<>();
        for (Patch patch : PATCHES) {
            boolean enabled = switch (patch.integration()) {
                case "rei" -> SparkFixConfig.reiRecipeBridgeEnabledAtStartup();
                case "litematica" -> SparkFixConfig.litematicaEnabledAtStartup();
                default -> true;
            };
            reports.add(evaluate(patch, mods, enabled, hooks, PatchHooks.isRuntimeReady(patch.id())));
        }
        return List.copyOf(reports);
    }

    static String diagnostic(List<Report> reports) {
        var result = new StringBuilder("Spark Fix");
        FabricLoader.getInstance().getModContainer("spark_fix").ifPresent(mod ->
                result.append(' ').append(mod.getMetadata().getVersion().getFriendlyString()));
        for (Report report : reports) {
            result.append('\n').append(report.patch().id()).append(": ").append(report.state())
                    .append(" | ").append(report.target());
            if (report.expected() > 0) result.append(" | ").append(report.found()).append('/').append(report.expected());
        }
        result.append('\n').append(ItemTextureDiagnostics.summary());
        RuntimeMetrics.snapshot().timings().forEach((name, timing) -> result.append('\n').append(name)
                .append(": n=").append(timing.count()).append(", avg_ms=")
                .append(String.format(java.util.Locale.ROOT, "%.3f", timing.averageMillis()))
                .append(", max_ms=").append(String.format(java.util.Locale.ROOT, "%.3f", timing.maximumMillis())));
        return result.toString();
    }

    static Report evaluate(Patch patch, Map<String, String> mods, boolean enabled,
                           Map<String, Set<String>> observations, boolean runtimeReady) {
        List<Hook> hooks = patch.hooks().stream().filter(hook -> hook.applies(mods)).toList();
        int expected = hooks.stream().mapToInt(hook -> hook.methods().size()).sum();
        String target = patch.mod().isEmpty() ? "Minecraft " + mods.getOrDefault("minecraft", "")
                : patch.mod() + (mods.containsKey(patch.mod()) ? " " + mods.get(patch.mod()) : "");
        String skipped = PatchHooks.skippedTarget(patch.id());
        if (skipped != null) return new Report(patch, State.SKIPPED, 0, 0, target + " · " + skipped);
        if (!patch.mod().isEmpty() && !mods.containsKey(patch.mod())) return new Report(patch, State.ABSENT, 0, expected, target);
        if (hooks.isEmpty() && !patch.hooks().isEmpty()) return new Report(patch, State.SKIPPED, 0, 0, target);
        if (!patch.version().isEmpty() && !patch.version().equals(mods.get(patch.mod()))) {
            return new Report(patch, State.UNSUPPORTED, 0, expected, target);
        }
        if (!enabled) return new Report(patch, State.DISABLED, 0, expected, target);
        if (hooks.isEmpty()) return new Report(patch, runtimeReady ? State.READY : State.WAITING, 0, 0, target);
        int found = 0;
        boolean waiting = false;
        for (Hook hook : hooks) {
            Set<String> calls = observations.get(hook.mixin());
            if (calls == null) { waiting = true; continue; }
            for (String method : hook.methods()) if (calls.contains(method)) found++;
        }
        State state = found == expected ? State.LOADED : waiting ? State.WAITING : found > 0 ? State.PARTIAL : State.UNMATCHED;
        return new Report(patch, state, found, expected, target);
    }
}
