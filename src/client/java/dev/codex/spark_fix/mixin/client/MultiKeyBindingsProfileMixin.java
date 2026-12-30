// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "us.kenny.ProfileManager", remap = false)
abstract class MultiKeyBindingsProfileMixin {
    // PatPat stores its chord separately. Its vanilla UNKNOWN placeholder means reset
    // to defaults in setKey(), which also polls GLFW before a window exists at startup.
    @WrapWithCondition(method = "applyProfile(Lus/kenny/core/profile/Profile;)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;setKey(Lcom/mojang/blaze3d/platform/InputConstants$Key;)V"),
            require = 1)
    private static boolean sparkFix$keepPatPatCombination(KeyMapping binding, InputConstants.Key key) {
        return !InputConstants.UNKNOWN.equals(key) || !"patpat.keybinding.pat".equals(binding.getName());
    }
}
