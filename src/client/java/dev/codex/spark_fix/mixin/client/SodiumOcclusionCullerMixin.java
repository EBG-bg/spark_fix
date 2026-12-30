// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.occlusion.OcclusionCuller", remap = false)
abstract class SodiumOcclusionCullerMixin {
    @WrapWithCondition(method = "visitNeighbors(Lnet/caffeinemc/mods/sodium/client/util/collections/WriteQueue;"
            + "Lnet/caffeinemc/mods/sodium/client/render/chunk/RenderSection;IIILnet/minecraft/core/SectionPos;)V",
            at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/occlusion/"
                    + "OcclusionCuller;tryVisitNode(Lnet/caffeinemc/mods/sodium/client/util/collections/WriteQueue;"
                    + "Lnet/caffeinemc/mods/sodium/client/render/chunk/RenderSection;III"
                    + "Lnet/caffeinemc/mods/sodium/client/render/chunk/RenderSection;I)V"),
            require = 6, allow = 6)
    private static boolean sparkFix$hasOutgoingPath(@Coerce Object culler, @Coerce Object queue,
            @Coerce Object origin, int wide, int regular, int local, @Coerce Object neighbor, int direction) {
        // With all three bits clear, Sodium neither updates slopes nor visits the neighbor.
        // Test the final masks here so Sodium Extra's vertical paths are included.
        return ((wide | regular | local) & (1 << direction)) != 0;
    }
}
