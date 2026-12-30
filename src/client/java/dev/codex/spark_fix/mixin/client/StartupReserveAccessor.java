// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import net.minecraft.util.MemoryReserve;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MemoryReserve.class)
public interface StartupReserveAccessor {
    @Accessor("reserve")
    static void sparkFix$setReserve(byte[] reserve) {
        throw new AssertionError();
    }
}
