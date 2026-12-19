// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.PatchHooks;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Observes actual applied hooks without changing which patches are selected. */
public final class PatchMonitorMixinPlugin implements IMixinConfigPlugin {
    @Override public void onLoad(String mixinPackage) { PatchHooks.installObserver(); }
    @Override public String getRefMapperConfig() { return null; }
    @Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        // SPDX-SnippetBegin
        // SPDX-License-Identifier: CC0-1.0
        // SPDX-SnippetCopyrightText: 2026 DianBing
        if (mixinClassName.endsWith(".TabTpsShutdownMixin"))
            return net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("tabtps-fabric");
        if (mixinClassName.endsWith(".ChatPatchesSaveMixin"))
            return hasVersion("chatpatches", "8.0.0");
        if (mixinClassName.endsWith(".AliFontInitializationMixin"))
            return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("ali")
                    .map(m -> m.getMetadata().getVersion().getFriendlyString().equals("2.5.0")).orElse(false);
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
        return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(id)
                .map(m -> m.getMetadata().getVersion().getFriendlyString().equals(version)).orElse(false);
    }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) { }
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) { }
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        PatchHooks.watch(mixinClassName, targetClass);
    }
}
