// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.editor.ui.ReplayUI;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.moulberry.flashback.editor.ui.ReplayUI", remap = false)
abstract class FlashbackReplayFontsMixin {
    @Shadow private static String languageCode;

    // initFonts has already saved the language here. Leave the renderer's small
    // default atlas in place until a replay opens. Later reloads work as usual.
    @Inject(method = "initFonts(Ljava/lang/String;)V", at = @At(value = "INVOKE",
            target = "Lcom/moulberry/flashback/editor/ui/ReplayUI;getIO()Limgui/moulberry90/ImGuiIO;"),
            cancellable = true, require = 1, allow = 1)
    private static void sparkFix$deferReplayFonts(String language, CallbackInfo ci) {
        if (ReplayUI.font == null && !Flashback.isInReplay()) ci.cancel();
    }

    // This runs with the replay's ImGui context already selected, before NewFrame.
    @Inject(method = "drawOverlayInternal()V", at = @At("HEAD"), require = 1, allow = 1)
    private static void sparkFix$prepareReplayFonts(CallbackInfo ci) {
        if (ReplayUI.font == null && Flashback.isInReplay()) ReplayUI.initFonts(languageCode);
    }
}
