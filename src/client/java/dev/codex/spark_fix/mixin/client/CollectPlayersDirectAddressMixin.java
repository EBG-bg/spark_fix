// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.CollectPlayersServerPicker;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DirectJoinServerScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DirectJoinServerScreen.class)
abstract class CollectPlayersDirectAddressMixin {
    @Shadow @Final private Screen lastScreen;
    @Shadow private Button selectButton;

    @Inject(method = "init()V", at = @At("TAIL"))
    private void sparkFix$labelSelection(CallbackInfo ci) {
        if (lastScreen instanceof CollectPlayersServerPicker) {
            selectButton.setMessage(Component.translatable("gui.spark_fix.collect_players.select"));
        }
    }
}
