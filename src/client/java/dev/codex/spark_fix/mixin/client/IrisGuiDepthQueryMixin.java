// SPDX-License-Identifier: CC0-1.0

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.codex.spark_fix.GuiItemAtlasDepth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.Iris", remap = false)
abstract class IrisGuiDepthQueryMixin {
    @ModifyReturnValue(method = "isPackInUseQuick()Z", at = @At("RETURN"))
    private static boolean sparkFix$useAtlasDepth(boolean active) { return active && !GuiItemAtlasDepth.drawingItems(); }
}
