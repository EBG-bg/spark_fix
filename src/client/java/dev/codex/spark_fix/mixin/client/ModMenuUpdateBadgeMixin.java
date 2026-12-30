// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.terraformersmc.modmenu.ModMenu;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.config.ModMenuConfig;
import com.terraformersmc.modmenu.util.mod.Mod;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Pseudo
@Mixin(targets = "com.terraformersmc.modmenu.ModMenu", remap = false)
abstract class ModMenuUpdateBadgeMixin {
    @Shadow @Final private static Map<String, ConfigScreenFactory<?>> configScreenFactories;
    @Shadow private static int cachedDisplayedModCount;
    @Unique private static String sparkFix$displayedCount;

    // Mod Menu resets the numeric count to -1 when filters change. Let the
    // original method recount and format it, then reuse its text on later frames.
    @WrapMethod(method = "getDisplayedModCount()Ljava/lang/String;", require = 1, allow = 1, remap = false)
    private static String sparkFix$formatModCount(Operation<String> original) {
        if (cachedDisplayedModCount == -1 || sparkFix$displayedCount == null) {
            sparkFix$displayedCount = original.call();
        }
        return sparkFix$displayedCount;
    }

    // Enter after Mod Menu's update-checker switch. Keep its live update and visibility rules.
    @Inject(method = "areModUpdatesAvailable()Z", at = @At(value = "FIELD",
            target = "Lcom/terraformersmc/modmenu/ModMenu;MODS:Ljava/util/Map;"),
            cancellable = true, require = 1, allow = 1)
    private static void sparkFix$lookupBadgeConfig(CallbackInfoReturnable<Boolean> result) {
        var visibility = ModMenuConfig.SHOW_LIBRARIES.getValue();
        List<String> unresolved = null;
        for (Mod mod : ModMenu.MODS.values()) {
            if (mod.isHidden()) continue;
            boolean hiddenWithoutConfig = visibility.hideMod(mod, false);
            if (hiddenWithoutConfig && visibility != ModMenuConfig.LibraryVisibility.WITH_CONFIG) continue;
            if (!mod.hasUpdate() && !mod.getChildHasUpdate()) continue;
            if (hiddenWithoutConfig) {
                String id = mod.getId();
                if (ModMenuConfig.HIDDEN_CONFIGS.getValue().contains(id)) continue;
                if (configScreenFactories.get(id) == null) {
                    if (unresolved == null) unresolved = new ArrayList<>();
                    unresolved.add(id);
                    continue;
                }
            }
            result.setReturnValue(true);
            return;
        }
        result.setReturnValue(unresolved != null && sparkFix$hasLibraryConfig(unresolved));
    }

    // One lookup merges all providers' maps via putIfAbsent. Only do it if
    // no other update already warrants a badge. Never retain a missing ID.
    @Unique
    private static boolean sparkFix$hasLibraryConfig(List<String> ids) {
        if (ModMenu.hasConfigScreen(ids.getFirst())) return true;
        for (int i = 1; i < ids.size(); i++) {
            if (configScreenFactories.get(ids.get(i)) != null) return true;
        }
        return false;
    }
}
