// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.NbtPayloadStream;
import net.minecraft.nbt.NbtIo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.io.OutputStream;

@Mixin(NbtIo.class)
abstract class NbtFileWriteMixin {
    // Only the Path overload owns an outer buffer and closes it on every exit.
    // Keep vanilla's SYNC open options, error propagation and file replacement.
    @ModifyArg(method = "writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/nio/file/Path;)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/io/OutputStream;)V"),
            index = 1, require = 1, allow = 1)
    private static OutputStream sparkFix$combineCompressedWrites(OutputStream buffer) {
        return new NbtPayloadStream(buffer);
    }
}
