// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.world.biome.LevelColorCache", remap = false)
abstract class SodiumLevelColorCacheMixin {
    // Each worker owns a LevelColorCache. Its identity map only adds non-null
    // arrays. Section updates invalidate their contents via Sodium's stamps.
    @Unique private Object sparkFix$lastResolver;
    @Unique private Object sparkFix$lastSlices;

    @Redirect(method = "getColor(Lnet/minecraft/world/level/ColorResolver;III)I",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/objects/Reference2ReferenceOpenHashMap;"
                    + "containsKey(Ljava/lang/Object;)Z"), require = 1, allow = 1)
    private boolean sparkFix$hasColorSlices(Reference2ReferenceOpenHashMap<?, ?> slices, Object resolver) {
        return sparkFix$colorSlices(slices, resolver) != null;
    }

    @Redirect(method = "getColor(Lnet/minecraft/world/level/ColorResolver;III)I",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/objects/Reference2ReferenceOpenHashMap;"
                    + "get(Ljava/lang/Object;)Ljava/lang/Object;"), require = 1, allow = 1)
    private Object sparkFix$colorSlices(Reference2ReferenceOpenHashMap<?, ?> slices, Object resolver) {
        if (resolver == sparkFix$lastResolver && sparkFix$lastSlices != null) return sparkFix$lastSlices;

        Object value = slices.get(resolver);
        if (value != null) {
            sparkFix$lastResolver = resolver;
            sparkFix$lastSlices = value;
        }
        return value;
    }
}
