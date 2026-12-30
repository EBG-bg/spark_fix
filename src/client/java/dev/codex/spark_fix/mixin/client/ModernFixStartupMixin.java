// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "org.embeddedt.modernfix.ModernFixClient", remap = false)
abstract class ModernFixStartupMixin {
    // Keep ModernFix's option and release the same 10 MiB reference. The three
    // explicit collections in vanilla's emergency release are only needed on OOM.
    @Redirect(method = "<init>()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/MemoryReserve;release()V"), require = 1, allow = 1)
    private void sparkFix$releaseStartupReserve() {
        StartupReserveAccessor.sparkFix$setReserve(null);
    }
}
