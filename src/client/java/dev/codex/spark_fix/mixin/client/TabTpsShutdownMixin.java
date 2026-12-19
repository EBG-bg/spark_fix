// SPDX-License-Identifier: CC0-1.0

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.SparkFixClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class TabTpsShutdownMixin {
    // CLIENT_STOPPING fires before the integrated server removes players. TabTPS
    // clears those users in shutdown(), so wait for exitWorldAndClose to disconnect.
    @Inject(method = "close()V", at = @At("HEAD"))
    private void sparkFix$shutdownTabTps(CallbackInfo ci) {
        SparkFixClient.shutdownTabTps();
    }
}
