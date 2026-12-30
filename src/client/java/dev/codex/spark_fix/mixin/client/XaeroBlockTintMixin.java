// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import xaero.map.MapProcessor;
import xaero.map.biome.BiomeColorCalculator;
import xaero.map.region.MapTile;

@Pseudo
@Mixin(targets = "xaero.map.biome.BlockTintProvider", remap = false)
abstract class XaeroBlockTintMixin {
    @Redirect(method = "getBlockTint(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/ColorResolver;)I",
            at = @At(value = "INVOKE", target = "Lxaero/map/biome/BiomeColorCalculator;getBiomeColor("
                    + "Lnet/minecraft/world/level/ColorResolver;ZLnet/minecraft/core/BlockPos$MutableBlockPos;"
                    + "Lxaero/map/region/MapTile;ILnet/minecraft/core/Registry;Lxaero/map/MapProcessor;)I"),
            require = 1, allow = 1)
    private int sparkFix$sampleTint(BiomeColorCalculator calculator, ColorResolver resolver, boolean overlay,
                                    BlockPos.MutableBlockPos pos, MapTile tile, int layer,
                                    Registry<Biome> registry, MapProcessor processor) {
        if (calculator.getClass() == BiomeColorCalculator.class
                && calculator instanceof XaeroBiomeBlendAccessor blend && blend.sparkFix$blendRadius() == 1) {
            int color = sparkFix$blendTile(calculator, resolver, pos, tile, registry);
            if (color >= 0) return color;
        }
        return calculator.getBiomeColor(resolver, overlay, pos, tile, layer, registry, processor);
    }

    // World Map 1.47.3 averages a five-pixel cross. Check only live cells of this
    // tile, leaving cross-tile, missing-biome and custom tint handling to Xaero.
    @Unique
    private static int sparkFix$blendTile(BiomeColorCalculator calculator, ColorResolver resolver,
                                         BlockPos pos, MapTile tile, Registry<Biome> registry) {
        boolean grass = resolver == BiomeColors.GRASS_COLOR_RESOLVER;
        if (!grass && resolver != BiomeColors.WATER_COLOR_RESOLVER && resolver != BiomeColors.FOLIAGE_COLOR_RESOLVER
                && resolver != BiomeColors.DRY_FOLIAGE_COLOR_RESOLVER) return -1;
        int x = pos.getX(), z = pos.getZ();
        int u = x & 15, v = z & 15;
        if (u == 0 || u == 15 || v == 0 || v == 15 || !tile.isLoaded()
                || tile.getChunkX() != (x >> 4) || tile.getChunkZ() != (z >> 4)) return -1;

        ResourceKey<Biome> key = tile.getBlock(u, v).getBiome();
        if (key == null || key == calculator.UNREACHABLE_BIOME) return -1;
        Biome center = registry.getValue(key);
        if (center == null) return -1;
        Biome west = sparkFix$neighbor(tile.getBlock(u - 1, v).getBiome(), key, center, registry, calculator);
        Biome north = sparkFix$neighbor(tile.getBlock(u, v - 1).getBiome(), key, center, registry, calculator);
        Biome south = sparkFix$neighbor(tile.getBlock(u, v + 1).getBiome(), key, center, registry, calculator);
        Biome east = sparkFix$neighbor(tile.getBlock(u + 1, v).getBiome(), key, center, registry, calculator);
        if (west == center && north == center && south == center && east == center
                && (!grass || center.getSpecialEffects().grassColorModifier() == BiomeSpecialEffects.GrassColorModifier.NONE)) {
            return resolver.getColor(center, x, z) & 0xFFFFFF;
        }
        if (west == null || north == null || south == null || east == null) return -1;

        // Grass modifiers can depend on the position, even within one biome.
        return sparkFix$average(resolver.getColor(west, x - 1, z), resolver.getColor(north, x, z - 1),
                resolver.getColor(center, x, z), resolver.getColor(south, x, z + 1), resolver.getColor(east, x + 1, z));
    }

    @Unique
    private static Biome sparkFix$neighbor(ResourceKey<Biome> key, ResourceKey<Biome> centerKey, Biome center,
                                          Registry<Biome> registry, BiomeColorCalculator calculator) {
        if (key == centerKey) return center;
        return key == null || key == calculator.UNREACHABLE_BIOME ? null : registry.getValue(key);
    }

    @Unique
    private static int sparkFix$average(int a, int b, int c, int d, int e) {
        int red = (a & 0xFF0000) + (b & 0xFF0000) + (c & 0xFF0000) + (d & 0xFF0000) + (e & 0xFF0000);
        int green = (a & 0xFF00) + (b & 0xFF00) + (c & 0xFF00) + (d & 0xFF00) + (e & 0xFF00);
        int blue = (a & 255) + (b & 255) + (c & 255) + (d & 255) + (e & 255);
        return (red / 5 & 0xFF0000) | (green / 5 & 0xFF00) | blue / 5;
    }
}
