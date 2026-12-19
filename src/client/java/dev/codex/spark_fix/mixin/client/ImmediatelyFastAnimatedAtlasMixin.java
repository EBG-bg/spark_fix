// SPDX-License-Identifier: CC0-1.0

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.textures.GpuTexture;
import dev.codex.spark_fix.GuiItemAtlasDepth;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "net.raphimc.immediatelyfast.feature.batch_animated_item_updates.AnimatedItemAtlas", remap = false)
abstract class ImmediatelyFastAnimatedAtlasMixin {
    // ImmediatelyFast clears the whole atlas here, then marks each slot fresh so its next draw skips a per-slot clear.
    @WrapOperation(method = "endFrame()V", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;Lorg/joml/Vector4fc;Lcom/mojang/blaze3d/textures/GpuTexture;D)V"))
    private void sparkFix$clearAnimatedItemAtlas(CommandEncoder encoder, GpuTexture color, Vector4fc rgba,
                                                 GpuTexture depth, double clear, Operation<Void> call) {
        GuiItemAtlasDepth.enter();
        try {
            call.call(encoder, color, rgba, depth, clear);
        } finally {
            GuiItemAtlasDepth.leave();
        }
    }
}
