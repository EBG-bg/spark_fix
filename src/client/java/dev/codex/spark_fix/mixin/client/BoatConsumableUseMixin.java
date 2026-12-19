// SPDX-License-Identifier: CC0-1.0

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.codex.spark_fix.BoatConsumableSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Minecraft.class)
abstract class BoatConsumableUseMixin {
    @ModifyExpressionValue(
            method = "startUseItem",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/player/LocalPlayer;isHandsBusy()Z"
            )
    )
    private boolean sparkFix$allowConsumablesWhileRowing(boolean handsBusy) {
        LocalPlayer player = ((Minecraft) (Object) this).player;
        return handsBusy && (player == null || !BoatConsumableSupport.canStartUsingItem(player));
    }

    @WrapOperation(
            method = "startUseItem",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;useItemOn(Lnet/minecraft/client/player/LocalPlayer;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"
            )
    )
    private InteractionResult sparkFix$fallThroughFailedBlockUse(
            MultiPlayerGameMode gameMode,
            LocalPlayer player,
            InteractionHand hand,
            BlockHitResult hitResult,
            Operation<InteractionResult> original
    ) {
        InteractionResult result = original.call(gameMode, player, hand, hitResult);
        return BoatConsumableSupport.shouldPassFailedBlockUse(player, result)
                ? InteractionResult.PASS
                : result;
    }
}
