// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package cn.reibridge.mixin;

import dev.codex.spark_fix.SparkFixConfig;
import me.shedaniel.rei.impl.client.registry.display.DisplayRegistryImpl;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.Set;

@Mixin(targets = "me.shedaniel.rei.impl.client.registry.display.ClientRecipeFallback", remap = false)
public abstract class ClientRecipeFallbackMixin {
    @Redirect(
            method = "injectInto",
            at = @At(
                    value = "INVOKE",
                    target = "Lme/shedaniel/rei/impl/client/registry/display/DisplayRegistryImpl;addFallbackRecipes(Ljava/util/List;Ljava/util/Set;)V"
            ),
            remap = false,
            require = 0
    )
    private static void sparkFix$includeServerUnlockedRecipes(
            DisplayRegistryImpl registry,
            List<RecipeDisplayEntry> entries,
            Set<RecipeDisplayId> excludedIds
    ) {
        if (!SparkFixConfig.reiRecipeBridgeEnabledAtStartup()) {
            registry.addFallbackRecipes(entries, excludedIds);
            return;
        }
        registry.addFallbackRecipes(entries, Set.of());
    }

    @Redirect(
            method = "onServerRecipeBookAdd",
            at = @At(
                    value = "INVOKE",
                    target = "Lme/shedaniel/rei/impl/client/registry/display/DisplayRegistryImpl;addJob(Ljava/lang/Runnable;)V"
            ),
            remap = false,
            require = 0
    )
    private static void sparkFix$keepFallbackOnServerRecipeAdd(
            DisplayRegistryImpl registry,
            Runnable job
    ) {
        if (!SparkFixConfig.reiRecipeBridgeEnabledAtStartup()) {
            registry.addJob(job);
        }
    }
}

