package cn.reibridge.mixin;

import me.shedaniel.rei.impl.client.registry.display.DisplayRegistryImpl;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Mixin(value = DisplayRegistryImpl.class, remap = false)
public abstract class DisplayRegistryImplMixin {
    @Shadow(remap = false)
    public abstract void removeFallbackRecipes(Set<RecipeDisplayId> recipeIds);

    @Inject(method = "addRecipes", at = @At("HEAD"), remap = false, require = 1)
    private void sparkFix$removeFallbackBeforeServerRecipes(List<RecipeDisplayEntry> entries, CallbackInfo callbackInfo) {
        removeFallbackRecipes(entries.stream().map(RecipeDisplayEntry::id).collect(Collectors.toSet()));
    }
}
