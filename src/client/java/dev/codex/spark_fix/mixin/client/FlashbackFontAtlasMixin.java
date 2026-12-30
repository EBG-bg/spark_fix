// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.FlashbackFontInputs;
import dev.codex.spark_fix.FontAtlasBuffers;
import imgui.moulberry90.ImFont;
import imgui.moulberry90.ImFontAtlas;
import imgui.moulberry90.ImFontConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "imgui.moulberry90.ImFontAtlas", remap = false)
abstract class FlashbackFontAtlasMixin {
    @Inject(method = "addFontFromMemoryTTF([BFLimgui/moulberry90/ImFontConfig;[S)Limgui/moulberry90/ImFont;",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void sparkFix$keepGlyphRanges(byte[] data, float size, ImFontConfig config, short[] ranges,
                                         CallbackInfoReturnable<ImFont> cir) {
        ImFont font = FlashbackFontInputs.add((ImFontAtlas) (Object) this, data, size, config, ranges);
        if (font != null) cir.setReturnValue(font);
    }

    @Inject(method = "clear()V", at = @At("RETURN"), require = 1, allow = 1)
    private void sparkFix$freeGlyphRanges(CallbackInfo ci) {
        FontAtlasBuffers.cleared(((ImFontAtlas) (Object) this).ptr);
    }
}
