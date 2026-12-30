// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "fi.dy.masa.litematica.schematic.placement.PlacementManagerDaemonHandler", remap = false)
abstract class LitematicaPlacementStartupMixin {
    // This call is inside the empty thread-map branch immediately before
    // buildThreadMap(). Thread creation, pool resets and shutdown are untouched.
    @WrapWithCondition(method = "checkThreadCount(Z)V", at = @At(value = "INVOKE",
            target = "Lfi/dy/masa/litematica/schematic/placement/PlacementManagerDaemonHandler;gc()V"),
            require = 1, allow = 1)
    private boolean sparkFix$skipEmptyPoolGc(@Coerce Object handler) {
        return false;
    }
}
