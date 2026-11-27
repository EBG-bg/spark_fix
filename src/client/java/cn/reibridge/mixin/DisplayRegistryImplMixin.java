package cn.reibridge.mixin;

import dev.codex.spark_fix.SparkFixConfig;
import me.shedaniel.rei.impl.client.registry.display.DisplayRegistryImpl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Mixin(value = DisplayRegistryImpl.class, remap = false)
public abstract class DisplayRegistryImplMixin {
    @Shadow(remap = false)
    public abstract void removeFallbackRecipes(Set<RecipeDisplayId> recipeIds);

    @Shadow(remap = false)
    public abstract void addRecipes(List<RecipeDisplayEntry> entries);

    @Inject(method = "addRecipes", at = @At("HEAD"), remap = false, require = 0)
    private void sparkFix$removeFallbackBeforeServerRecipes(List<RecipeDisplayEntry> entries, CallbackInfo callbackInfo) {
        if (!SparkFixConfig.reiRecipeBridgeEnabledAtStartup() || entries == null || entries.isEmpty()) {
            return;
        }
        removeFallbackRecipes(entries.stream().map(RecipeDisplayEntry::id).collect(Collectors.toSet()));
    }

    @Inject(
            method = "endReload",
            at = @At(
                    value = "INVOKE",
                    target = "Lme/shedaniel/rei/impl/client/registry/display/ClientRecipeFallback;injectInto(Lme/shedaniel/rei/impl/client/registry/display/DisplayRegistryImpl;)V",
                    shift = At.Shift.AFTER
            ),
            remap = false,
            require = 0
    )
    private void sparkFix$restoreUnlockedServerRecipes(CallbackInfo callbackInfo) {
        if (!SparkFixConfig.reiRecipeBridgeEnabledAtStartup()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null || client.getConnection() == null || client.isLocalServer()) {
            return;
        }
        List<RecipeDisplayEntry> live = new ArrayList<>();
        for (RecipeCollection collection : client.player.getRecipeBook().getCollections()) {
            live.addAll(collection.getRecipes());
        }
        if (!live.isEmpty()) {
            addRecipes(live);
        }
    }
}
