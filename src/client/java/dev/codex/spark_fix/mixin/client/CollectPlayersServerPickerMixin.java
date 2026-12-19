// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.CollectPlayersServerPicker;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(JoinMultiplayerScreen.class)
abstract class CollectPlayersServerPickerMixin {
    @Shadow private Button selectButton;
    @Shadow private ServerData editingServer;

    @Inject(method = "init()V", at = @At("TAIL"))
    private void sparkFix$labelCollectionAction(CallbackInfo ci) {
        if (!((Object) this instanceof CollectPlayersServerPicker)) return;
        selectButton.setMessage(Component.translatable("gui.spark_fix.collect_players.select"));
        selectButton.setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.collect_players.select_hint")));
    }

    @Inject(method = "refreshServerList()V", at = @At("HEAD"), cancellable = true)
    private void sparkFix$keepCollectionPicker(CallbackInfo ci) {
        if (!((Object) this instanceof CollectPlayersServerPicker picker)) return;
        ci.cancel();
        picker.refreshForCollection();
    }

    @Inject(method = "directJoinCallback(Z)V", at = @At("HEAD"), cancellable = true)
    private void sparkFix$selectWithoutWritingServerList(boolean accepted, CallbackInfo ci) {
        if (!accepted || !((Object) this instanceof CollectPlayersServerPicker picker)) return;
        ci.cancel();
        picker.chooseAddress(editingServer);
    }
}
