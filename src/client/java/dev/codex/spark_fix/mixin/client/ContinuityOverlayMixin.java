// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Properties;
import java.util.function.Predicate;

@Pseudo
@Mixin(targets = "me.pepperbell.continuity.client.properties.PropertiesParsingHelper", remap = false)
abstract class ContinuityOverlayMixin {
    // Only the built-in block set and property map branches. The null,
    // single-block and EMPTY_BLOCK_STATE_PREDICATE returns keep their identity.
    @ModifyReturnValue(method = "parseBlockStates(Ljava/util/Properties;Ljava/lang/String;"
            + "Lnet/minecraft/resources/Identifier;Ljava/lang/String;)Ljava/util/function/Predicate;",
            at = {@At(value = "RETURN", ordinal = 2), @At(value = "RETURN", ordinal = 3)},
            require = 2, allow = 2)
    private static Predicate<BlockState> sparkFix$overlayBlocks(Predicate<BlockState> original,
            Properties properties, String key, @Local ReferenceOpenHashSet<Block> blocks,
            @Local Reference2ObjectOpenHashMap<Block, ?> filtered) {
        if (!"matchBlocks".equals(key) || !"overlay".equals(properties.getProperty("method", "").trim())) {
            return original;
        }

        // Keep one exact match per occupied slot. Other identities, including
        // hash collisions, still take the full test. A rejected default needs
        // a non-null marker because another state of that block may match.
        Object[] slots = new Object[HashCommon.nextPowerOfTwo((blocks.size() + filtered.size()) * 4)];
        int mask = slots.length - 1;
        for (Block block : blocks) {
            slots[System.identityHashCode(block) & mask] = block;
        }
        for (Block block : filtered.keySet()) {
            BlockState state = block.defaultBlockState();
            slots[System.identityHashCode(block) & mask] = original.test(state) ? state : original;
        }
        return state -> {
            Block block = state.getBlock();
            Object entry = slots[System.identityHashCode(block) & mask];
            return entry != null && (entry == block || entry == state || original.test(state));
        };
    }
}
