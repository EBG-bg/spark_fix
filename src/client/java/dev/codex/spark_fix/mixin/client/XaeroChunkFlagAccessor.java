// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = LevelChunk.class, priority = 900)
public interface XaeroChunkFlagAccessor {
    @Accessor(value = "xaero_wm_chunkClean", remap = false)
    boolean sparkFix$isMapChunkClean();
}
