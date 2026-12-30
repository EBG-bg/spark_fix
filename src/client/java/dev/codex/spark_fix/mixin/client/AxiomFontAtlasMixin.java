// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.AxiomFontInputs;
import dev.codex.spark_fix.FontAtlasBuffers;
import imgui.moulberry92.ImFont;
import imgui.moulberry92.ImFontAtlas;
import imgui.moulberry92.ImFontConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "imgui.moulberry92.ImFontAtlas", remap = false)
abstract class AxiomFontAtlasMixin {
    @Inject(method = "addFontFromMemoryTTF([BFLimgui/moulberry92/ImFontConfig;[S)Limgui/moulberry92/ImFont;",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void sparkFix$keepFontInputs(byte[] data, float size, ImFontConfig config, short[] ranges,
                                         CallbackInfoReturnable<ImFont> cir) {
        ImFont font = AxiomFontInputs.add((ImFontAtlas) (Object) this, data, size, config, ranges);
        if (font != null) cir.setReturnValue(font);
    }

    @Inject(method = "clear()V", at = @At("RETURN"), require = 1, allow = 1)
    private void sparkFix$freeFontInputs(CallbackInfo ci) {
        FontAtlasBuffers.cleared(((ImFontAtlas) (Object) this).ptr);
    }
}
