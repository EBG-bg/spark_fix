// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets = "xaero.map.biome.BiomeColorCalculator", remap = false)
public interface XaeroBiomeBlendAccessor {
    @Accessor("endO")
    int sparkFix$blendRadius();
}
