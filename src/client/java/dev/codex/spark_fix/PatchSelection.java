// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.FabricUtil;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

import java.util.Set;

/** Called once during Mixin preparation, before loading the Minecraft classes. */
public final class PatchSelection {
    public static final String MOD_MENU_VERSION = "20.0.5";
    public static final String CONTINUITY_VERSION = "3.0.1+26.2";
    public static final String IRIS_TANGENT_VERSION = "1.11.4+mc26.2";
    public static final String SODIUM_VERSION = "0.9.2+mc26.2";
    public static final String WORLD_MAP_VERSION = "1.47.3";
    public static final String MINIMAP_VERSION = "26.6.3";
    public static final String AXIOM_VERSION = "6.2.1";
    public static final String FLASHBACK_VERSION = "0.43.6";
    public static final String MODERNFIX_VERSION = "5.29.1-build.2+mc26.2";
    public static final String LITEMATICA_VERSION = "0.28.10";
    public static final String MALILIB_VERSION = "0.29.8";
    private static final String MOD_MENU = "com.terraformersmc.modmenu.ModMenu";
    private static final String CTM_PARSER = "me.pepperbell.continuity.client.properties.PropertiesParsingHelper";
    private static final String CTM_OVERLAY = "me.pepperbell.continuity.client.processor.overlay.StandardOverlayQuadProcessor";
    private static final String COLOR_CACHE = "net.caffeinemc.mods.sodium.client.world.biome.LevelColorCache";
    private static final String MUTABLE_QUAD = "net.caffeinemc.mods.sodium.client.render.model.MutableQuadViewImpl";
    private static final String ITEM_RENDER_TYPE = "net.caffeinemc.mods.sodium.client.render.model.ItemRenderType";
    private static final String CULLER = "net.caffeinemc.mods.sodium.client.render.chunk.occlusion.OcclusionCuller";
    private static final String DIRECTIONS = "net.caffeinemc.mods.sodium.client.render.chunk.occlusion.GraphDirectionSet";
    private static final String IRIS_NORMALS = "net.irisshaders.iris.vertices.NormalHelper";
    private static final String MODERNFIX = "org.embeddedt.modernfix.ModernFixClient";
    private static final String RESERVE = "net.minecraft.util.MemoryReserve";
    private static final String AXIOM_EDITOR = "com.moulberry.axiom.editor.EditorUI";
    private static final String REPLAY_EDITOR = "com.moulberry.flashback.editor.ui.ReplayUI";
    private static final String PLACEMENT = "fi.dy.masa.litematica.schematic.placement.PlacementManagerDaemonHandler";
    private static final String DAEMON = "fi.dy.masa.malilib.interfaces.IThreadDaemonHandler";
    private static final String GRID = "net.minecraft.client.gui.screens.LevelLoadingScreen";
    private static final String GUI = "net.minecraft.client.renderer.state.gui.GuiRenderState";
    private static final String REGIONS = "xaero.map.region.LeveledRegionManager";
    private static final String RADAR = "xaero.hud.minimap.radar.state.RadarStateUpdater";
    private static final String RADAR_LIST = "xaero.hud.minimap.radar.state.RadarList";
    private static final String RADAR_CATEGORY = "xaero.hud.minimap.radar.category.EntityRadarCategory";
    private static final String RADAR_RULE = "xaero.hud.category.rule.ObjectCategoryListRule";
    private static final String RADAR_RESOLVER = "xaero.hud.category.rule.resolver.ObjectCategoryRuleResolver";
    private static final String WRITER = "xaero.map.MapWriter";
    private static final String TINT = "xaero.map.biome.BlockTintProvider";
    private static final String BLEND = "xaero.map.biome.BiomeColorCalculator";
    private static final String COLORS = "net.minecraft.client.renderer.BiomeColors";
    private static final String BIOME = "net.minecraft.world.level.biome.Biome";
    private static final String NBT = "net.minecraft.nbt.NbtIo";
    private static final String STORAGE = "net.minecraft.world.level.storage.SavedDataStorage";
    private static final Set<String> READ_ONLY_BUILDERS = Set.of("24.1.0+6fcd5f039e", "24.1.3+6fcd5f039e");

    private PatchSelection() {}

    public static void select(Set<String> ours, Set<String> others) {
        if (!skipConflict(ours, others, CTM_PARSER, CTM_PARSER, "continuity_overlay")) {
            skipConflict(ours, others, CTM_PARSER, CTM_OVERLAY, "continuity_overlay");
        }
        skipConflict(ours, others, COLOR_CACHE, COLOR_CACHE, "sodium_color_slices");
        if (!skipConflict(ours, others, MUTABLE_QUAD, MUTABLE_QUAD, "sodium_material")) {
            skipConflict(ours, others, MUTABLE_QUAD, ITEM_RENDER_TYPE, "sodium_material");
        }
        if (!skipConflict(ours, others, CULLER, CULLER, "sodium_culling")) {
            skipConflict(ours, others, CULLER, DIRECTIONS, "sodium_culling");
        }
        if (ours.contains(IRIS_NORMALS)) {
            for (String target : new String[]{IRIS_NORMALS,
                    "net.irisshaders.iris.vertices.sodium.ModelToEntityVertexSerializer",
                    "net.irisshaders.iris.vertices.sodium.EntityToTerrainVertexSerializer",
                    "net.irisshaders.iris.vertices.sodium.terrain.XHFPTerrainVertex"}) {
                if (skipConflict(ours, others, IRIS_NORMALS, target, "iris_tangents")) break;
            }
        }
        if (ours.contains(MOD_MENU)) {
            for (String target : new String[]{MOD_MENU, "com.terraformersmc.modmenu.config.ModMenuConfig$LibraryVisibility",
                    "com.terraformersmc.modmenu.gui.widget.ModMenuButtonWidget",
                    "com.terraformersmc.modmenu.gui.widget.SmallModMenuButtonWidget",
                    "com.mrcrayfish.configured.integration.ModMenuConfigFactory"}) {
                if (skipConflict(ours, others, MOD_MENU, target, "modmenu_badge")) break;
            }
        }
        if (skipConflict(ours, others, MODERNFIX, MODERNFIX, "modernfix_startup")
                || skipConflict(ours, others, MODERNFIX, RESERVE, "modernfix_startup")) {
            ours.remove(RESERVE);
        }
        if (!skipConflict(ours, others, PLACEMENT, PLACEMENT, "placement_startup")) {
            skipConflict(ours, others, PLACEMENT, DAEMON, "placement_startup");
        }
        skipConflict(ours, others, NBT, NBT, "nbt_writes");
        if (!skipConflict(ours, others, STORAGE, NBT, "chunk_tickets")) {
            skipConflict(ours, others, STORAGE, STORAGE, "chunk_tickets");
        }
        skipConflict(ours, others, REGIONS, REGIONS, "xaero_regions");
        if (ours.contains(RADAR)) selectRadar(ours, others);
        skipFontConflict(ours, others, "imgui.moulberry92.", AXIOM_EDITOR, "axiom_font_inputs");
        if (skipFontConflict(ours, others, "imgui.moulberry90.", REPLAY_EDITOR, "flashback_font_inputs")) {
            ours.remove(REPLAY_EDITOR);
        }
        if (skipConflict(ours, others, TINT, TINT, "xaero_tint")
                || skipConflict(ours, others, TINT, BLEND, "xaero_tint")
                || skipConflict(ours, others, TINT, COLORS, "xaero_tint")
                || skipConflict(ours, others, TINT, BIOME, "xaero_tint")) {
            ours.remove(BLEND);
        }
        if (skipConflict(ours, others, WRITER, WRITER, "xaero_chunk_flag")) {
            // The accessor belongs exclusively to the writer in the Xaero config.
            ours.remove("net.minecraft.world.level.chunk.LevelChunk");
        }
        skipConflict(ours, others, GRID, GRID, "chunk_grid");
        // ImmediatelyFast's layer optimization changes the node lists as well.
        // Its earlier animated-item and map patches leave both targets alone.
        String shared = others.contains(GUI + "$Node") ? GUI + "$Node" : GUI;
        skipConflict(ours, others, GUI, shared, "gui_layers");
    }

    private static boolean skipFontConflict(Set<String> ours, Set<String> others, String binding, String editor, String patch) {
        String atlas = binding + "ImFontAtlas";
        return skipConflict(ours, others, atlas, atlas, patch)
                || skipConflict(ours, others, atlas, binding + "ImFontConfig", patch)
                || skipConflict(ours, others, atlas, editor, patch);
    }

    private static void selectRadar(Set<String> ours, Set<String> others) {
        for (String target : new String[]{RADAR, RADAR_LIST, RADAR_CATEGORY, RADAR_RULE, RADAR_RESOLVER,
                "xaero.hud.category.ObjectCategory", "xaero.hud.category.FilterObjectCategory",
                "xaero.hud.category.rule.ObjectCategoryIncludeList", "xaero.hud.category.rule.ObjectCategoryExcludeList"}) {
            if (skipConflict(ours, others, RADAR, target, "xaero_radar")) {
                ours.remove(RADAR_LIST);
                ours.remove(RADAR_CATEGORY);
                ours.remove(RADAR_RULE);
                ours.remove(RADAR_RESOLVER);
                return;
            }
        }
    }

    private static boolean skipConflict(Set<String> ours, Set<String> others, String target, String shared, String patch) {
        if (!ours.contains(target) || !others.contains(shared)) return false;
        String blocker = conflictingOwner(shared);
        if (blocker == null) return false;
        ours.remove(target);
        PatchHooks.skip(patch, blocker);
        return true;
    }

    private static String conflictingOwner(String shared) {
        String fallback = shared.substring(shared.lastIndexOf('.') + 1);
        boolean verified = false;
        for (Object candidate : preparedMixins(shared)) {
            if (!(candidate instanceof IMixinInfo mixin)) return fallback;
            String modId = FabricUtil.getModId(mixin.getConfig(), null);
            if ("spark_fix".equals(modId)) continue;
            String name = mixin.getClassName();
            // Flashback checks editor activation. IMBlocker handles the IME overlay
            // and window size. Neither changes initFonts or the font atlas.
            if ((shared.equals(AXIOM_EDITOR) || shared.equals(REPLAY_EDITOR)) && compatibleEditorHook(name, modId)) {
                verified = true;
                continue;
            }
            if ((shared.equals(COLORS) || shared.equals(BIOME)) && compatibleBiomeHook(name, modId)) {
                verified = true;
                continue;
            }
            // Sodium's Fabric Renderer API bridge only adds a lazy quad wrapper.
            if (shared.equals(MUTABLE_QUAD) && "sodium".equals(modId)
                    && name.equals("net.caffeinemc.mods.sodium.mixin.frapi.MutableQuadViewImplMixin")
                    && SODIUM_VERSION.equals(modVersion(modId))) {
                verified = true;
                continue;
            }
            // This fog hook adds vertical paths before visitNeighbors. Its distance
            // check runs only after Sodium has rejected directions with no path.
            if (shared.equals(CULLER) && "sodium-extra".equals(modId)
                    && name.equals("me.flashyreese.mods.sodiumextra.mixin.fog.MixinOcclusionCuller")
                    && "0.9.5+mc26.2".equals(modVersion(modId))) {
                verified = true;
                continue;
            }
            // Fabric's object builder handles a missing data fixer during reads only.
            if (shared.equals(STORAGE) && "fabric-object-builder-api-v1".equals(modId)
                    && name.equals("net.fabricmc.fabric.mixin.object.builder.SavedDataStorageMixin")
                    && READ_ONLY_BUILDERS.contains(modVersion(modId))) {
                verified = true;
                continue;
            }
            // This XaeroPlus build changes roof rendering and dimension selection,
            // leaving the World Map clean-flag test in writeChunk untouched.
            if (shared.equals(WRITER) && "xaeroplus".equals(modId)
                    && name.equals("xaeroplus.mixin.client.MixinMapWriter")
                    && "2.37.4".equals(modVersion(modId))) {
                verified = true;
                continue;
            }
            // These hooks only maintain extra render data or process pickup notifications.
            if (shared.equals(GUI) && (name.equals("net.fabricmc.fabric.mixin.client.rendering.renderstate.GuiRenderStateMixin")
                    || name.equals("net.fabricmc.fabric.mixin.client.rendering.renderstate.RenderStateMixin")
                    || name.equals("fuzs.pickupnotifier.common.mixin.client.GuiRenderStateMixin"))) {
                verified = true;
                continue;
            }
            if (modId == null) return fallback;
            return FabricLoader.getInstance().getModContainer(modId)
                    .map(mod -> mod.getMetadata().getName() + " " + mod.getMetadata().getVersion().getFriendlyString())
                    .orElse(modId);
        }
        // A shared target without identifiable owners is unsafe to redirect.
        return verified ? null : fallback;
    }

    private static boolean compatibleEditorHook(String name, String modId) {
        return switch (name) {
            case "com.moulberry.flashback.mixin.compat.axiom.MixinAxiomEditorUI" ->
                    "flashback".equals(modId) && FLASHBACK_VERSION.equals(modVersion(modId));
            case "io.github.reserveword.imblocker.mixin.compat.imgui.AxiomEditorUIMixin",
                 "io.github.reserveword.imblocker.mixin.compat.imgui.FlashbackReplayUIMixin" ->
                    "imblocker".equals(modId) && "7.3.4".equals(modVersion(modId));
            default -> false;
        };
    }

    // Accessors, temperature caching and ice formation don't change tinting.
    // Sodium retains the grass modifier. Sodium Extra checks its toggle upstream.
    private static boolean compatibleBiomeHook(String name, String modId) {
        return switch (name) {
            case "dev.architectury.mixin.fabric.BiomeAccessor",
                 "net.irisshaders.iris.mixin.MixinBiome",
                 "org.embeddedt.modernfix.common.mixin.perf.remove_biome_temperature_cache.BiomeMixin" -> true;
            case "net.caffeinemc.mods.lithium.mixin.world.chunk_ticking.spread_ice.BiomeMixin",
                 "net.caffeinemc.mods.lithium.mixin.world.temperature_cache.BiomeMixin" ->
                    "lithium".equals(modId) && "0.25.3+mc26.2".equals(modVersion(modId));
            case "net.caffeinemc.mods.sodium.mixin.features.world.biome.BiomeMixin" ->
                    "sodium".equals(modId) && SODIUM_VERSION.equals(modVersion(modId));
            case "me.flashyreese.mods.sodiumextra.mixin.biome_colors.MixinBiomeColors" ->
                    "sodium-extra".equals(modId) && "0.9.5+mc26.2".equals(modVersion(modId));
            default -> false;
        };
    }

    public static String modVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id)
                .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("");
    }

    private static Set<?> preparedMixins(String name) {
        // acceptTargets provides class names only. getAppliedMixins() is still
        // empty before transformation. Read just the prepared entries of the
        // shared target, without opening jars or loading other mods' classes.
        ClassInfo target = ClassInfo.fromCache(name);
        if (target == null) return Set.of();
        try {
            var field = ClassInfo.class.getDeclaredField("mixins");
            if (field.trySetAccessible() && field.get(target) instanceof Set<?> mixins) return mixins;
        } catch (ReflectiveOperationException | SecurityException e) {
            LoggerFactory.getLogger("spark_fix").warn("Cannot identify mixins for {}. Skipping this optimization.", name, e);
        }
        return Set.of();
    }
}
