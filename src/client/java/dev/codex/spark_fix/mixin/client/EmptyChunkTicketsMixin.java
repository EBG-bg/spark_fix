// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;

@Mixin(SavedDataStorage.class)
abstract class EmptyChunkTicketsMixin {
    // Each storage serializes successive saves through pendingWriteFuture.
    // Only its IO worker accesses this dimension's last successful empty write.
    @Unique private IntTag sparkFix$emptyTicketVersion;
    @Unique private byte[] sparkFix$ticketBytes;

    @Redirect(method = "tryWrite(Lnet/minecraft/world/level/saveddata/SavedDataType;Lnet/minecraft/nbt/CompoundTag;)V",
            at = @At(value = "INVOKE",
            target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/nio/file/Path;)V"),
            require = 1, allow = 1)
    private void sparkFix$writeTickets(CompoundTag tag, Path path, SavedDataType<?> type, CompoundTag original) throws IOException {
        // Virtual file systems such as ZIP can reject NOFOLLOW_LINKS.
        if (type != TicketStorage.TYPE || path.getFileSystem() != FileSystems.getDefault()) {
            NbtIo.writeCompressed(tag, path);
            return;
        }
        IntTag version = tag.size() == 2 && tag.get("DataVersion") instanceof IntTag value
                && tag.get("data") instanceof CompoundTag data && data.isEmpty() ? value : null;
        if (version != null && version.equals(sparkFix$emptyTicketVersion) && sparkFix$matchesTicketFile(tag, path)) return;

        // Clearing the last forced chunk and retrying a failed save must always write.
        sparkFix$emptyTicketVersion = null;
        sparkFix$ticketBytes = null;
        NbtIo.writeCompressed(tag, path);
        sparkFix$emptyTicketVersion = version;
    }

    @Unique
    private boolean sparkFix$matchesTicketFile(CompoundTag tag, Path path) {
        try (InputStream file = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            if (sparkFix$ticketBytes == null) {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
                // A copied tag can iterate its keys in a different order with Lithium.
                NbtIo.writeCompressed(tag, bytes);
                sparkFix$ticketBytes = bytes.toByteArray();
            }
            // One extra byte rejects appended data without reading an unbounded file.
            return Arrays.equals(sparkFix$ticketBytes, file.readNBytes(sparkFix$ticketBytes.length + 1));
        } catch (IOException unavailable) {
            // A missing or unreadable file still goes through vanilla's write and error handling.
            return false;
        }
    }
}
