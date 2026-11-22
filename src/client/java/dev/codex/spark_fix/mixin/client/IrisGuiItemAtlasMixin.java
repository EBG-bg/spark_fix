package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.textures.GpuTexture;
import dev.codex.spark_fix.GuiItemAtlasDepth;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GuiItemAtlas.class)
abstract class IrisGuiItemAtlasMixin {
    @WrapOperation(method = "<init>", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;Lorg/joml/Vector4fc;Lcom/mojang/blaze3d/textures/GpuTexture;D)V"))
    private void sparkFix$clearItemAtlas(CommandEncoder encoder, GpuTexture color, Vector4fc rgba, GpuTexture depth, double clear, Operation<Void> call) {
        Thread previous = GuiItemAtlasDepth.enter();
        try { call.call(encoder, color, rgba, depth, clear); } finally { GuiItemAtlasDepth.leave(previous); }
    }
    @WrapMethod(method = "drawToSlot")
    private void sparkFix$drawItemSlot(int x, int y, boolean clear, ItemStackRenderState item, Operation<Void> call) {
        Thread previous = GuiItemAtlasDepth.enter();
        try { call.call(x, y, clear, item); } finally { GuiItemAtlasDepth.leave(previous); }
    }
}
