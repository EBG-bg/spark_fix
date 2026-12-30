// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.RuntimeMetrics;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(DebugScreenOverlay.class)
abstract class PerformanceFrameMixin {
    // Minecraft supplies one elapsed interval after frame limiting, including
    // when the debug overlay is hidden. Pass it through without a callback object.
    @ModifyVariable(method = "logFrameDuration(J)V", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private long sparkFix$observeFrame(long nanos) {
        RuntimeMetrics.frame(nanos);
        return nanos;
    }
}
