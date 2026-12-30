// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.ChatPatchesCodecSupport;
import dev.codex.spark_fix.PatchHooks;
import dev.codex.spark_fix.SettingsContract;
import dev.codex.spark_fix.PatchSelection;
import dev.codex.spark_fix.SparkFixConfig;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Select compatible hooks before transformation and record the hooks actually applied. */
public final class PatchMonitorMixinPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) { PatchHooks.installObserver(); }
    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.endsWith(".XaeroGuiWaypointsMixin"))
            return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("xaerominimap");
        if (mixinClassName.endsWith(".CollectPlayersServerPickerMixin")
                || mixinClassName.endsWith(".CollectPlayersDirectAddressMixin")
                || mixinClassName.endsWith(".CollectionListAccessor")
                || mixinClassName.endsWith(".CollectedSkullRenderCacheAccessor")
                || mixinClassName.endsWith(".CollectedSkullTextureManagerAccessor"))
            return !SettingsContract.collectionReplaced();
        // SPDX-SnippetBegin
        // SPDX-License-Identifier: CC0-1.0
        // SPDX-SnippetCopyrightText: 2026 DianBing
        if (mixinClassName.endsWith(".TabTpsShutdownMixin"))
            return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("tabtps-fabric");
        if (mixinClassName.endsWith(".ModMenuUpdateBadgeMixin"))
            return hasVersion("modmenu", PatchSelection.MOD_MENU_VERSION);
        if (mixinClassName.endsWith(".ContinuityOverlayMixin"))
            return hasVersion("continuity", PatchSelection.CONTINUITY_VERSION);
        if (mixinClassName.endsWith(".SodiumLevelColorCacheMixin")
                || mixinClassName.endsWith(".SodiumQuadRenderTypeMixin")
                || mixinClassName.endsWith(".SodiumOcclusionCullerMixin"))
            return hasVersion("sodium", PatchSelection.SODIUM_VERSION);
        if (mixinClassName.endsWith(".IrisTangentMixin"))
            return hasVersion("iris", PatchSelection.IRIS_TANGENT_VERSION)
                    && hasVersion("sodium", PatchSelection.SODIUM_VERSION);
        if (mixinClassName.endsWith(".ModernFixStartupMixin") || mixinClassName.endsWith(".StartupReserveAccessor"))
            return hasVersion("modernfix", PatchSelection.MODERNFIX_VERSION);
        if (mixinClassName.endsWith(".LitematicaPlacementStartupMixin"))
            return hasVersion("litematica", PatchSelection.LITEMATICA_VERSION)
                    && hasVersion("malilib", PatchSelection.MALILIB_VERSION)
                    && SparkFixConfig.litematicaEnabledAtStartup();
        if (mixinClassName.startsWith("dev.codex.spark_fix.mixin.client.XaeroRadar"))
            return hasVersion("xaerominimap", PatchSelection.MINIMAP_VERSION);
        if (mixinClassName.endsWith(".AxiomFontAtlasMixin"))
            return hasVersion("axiom", PatchSelection.AXIOM_VERSION);
        if (mixinClassName.endsWith(".FlashbackFontAtlasMixin") || mixinClassName.endsWith(".FlashbackReplayFontsMixin"))
            return hasVersion("flashback", PatchSelection.FLASHBACK_VERSION);
        if (mixinClassName.endsWith(".XaeroBlockTintMixin") || mixinClassName.endsWith(".XaeroBiomeBlendAccessor")
                || mixinClassName.endsWith(".XaeroRegionLookupMixin") || mixinClassName.endsWith(".XaeroMapWriterMixin")
                || mixinClassName.endsWith(".XaeroChunkFlagAccessor"))
            return hasVersion("xaeroworldmap", PatchSelection.WORLD_MAP_VERSION);
        if (mixinClassName.endsWith(".ChatPatchesSaveMixin"))
            return ChatPatchesCodecSupport.SAVE_VERSIONS.contains(PatchSelection.modVersion("chatpatches"));
        if (mixinClassName.endsWith(".ZoomifyKeyLabelsMixin"))
            return hasVersion("zoomify", PatchHooks.ZOOMIFY_VERSION);
        if (mixinClassName.endsWith(".MultiKeyBindingsProfileMixin"))
            return hasVersion("multi-key-bindings", PatchHooks.MULTI_KEY_BINDINGS_VERSION)
                    && hasVersion("patpat", PatchHooks.PATPAT_VERSION);
        if (mixinClassName.endsWith(".AliFontInitializationMixin"))
            return hasVersion("ali", "2.5.0");
        // SPDX-SnippetEnd
        if (mixinClassName.endsWith(".ClientRecipeFallbackMixin")
                || mixinClassName.endsWith(".DisplayRegistryImplMixin"))
            return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("roughlyenoughitems");
        // SPDX-SnippetBegin
        // SPDX-License-Identifier: CC0-1.0
        // SPDX-SnippetCopyrightText: 2026 DianBing
        if (mixinClassName.endsWith(".ImmediatelyFastAnimatedAtlasMixin"))
            return hasVersion("iris", "1.11.2+mc26.2") && hasVersion("immediatelyfast", "1.16.5+26.2");
        if (mixinClassName.endsWith(".IrisGuiItemAtlasMixin") || mixinClassName.endsWith(".IrisGuiDepthQueryMixin"))
            return hasVersion("iris", "1.11.2+mc26.2");
        // SPDX-SnippetEnd
        return true;
    }

    private static boolean hasVersion(String id, String version) {
        return version.equals(PatchSelection.modVersion(id));
    }
    // SPDX-SnippetBegin
    // SPDX-License-Identifier: CC0-1.0
    // SPDX-SnippetCopyrightText: 2026 DianBing
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
        PatchSelection.select(myTargets, otherTargets);
    }
    // SPDX-SnippetEnd
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) { }
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        PatchHooks.watch(mixinClassName, targetClass);
    }
}
