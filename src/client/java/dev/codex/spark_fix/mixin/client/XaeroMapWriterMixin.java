// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.lang.reflect.Field;

@Pseudo
@Mixin(targets = "xaero.map.MapWriter", remap = false)
abstract class XaeroMapWriterMixin {
    // World Map owns both the flag and all writes to it. Read the live value
    // each time, including immediately after block and lighting updates.
    @Redirect(method = "writeChunk", at = @At(value = "INVOKE",
            target = "Ljava/lang/reflect/Field;get(Ljava/lang/Object;)Ljava/lang/Object;"), require = 1, allow = 1)
    private Object sparkFix$readMapChunkFlag(Field field, Object chunk) throws IllegalAccessException {
        // LevelChunk is transformed separately by an optional mixin.
        return chunk instanceof XaeroChunkFlagAccessor access ? access.sparkFix$isMapChunkClean() : field.get(chunk);
    }
}
