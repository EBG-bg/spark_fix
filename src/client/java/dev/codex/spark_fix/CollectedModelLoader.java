// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.PlayerModelType;

import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import java.util.function.Supplier;

import dev.codex.spark_fix.CollectedPlayerTextures.PendingImage;

import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** One active model per screen. Decode off-thread, and install only the most recent selection. */
final class CollectedModelLoader {
    private final Screen owner;
    private PendingImage pending;
    private Object key;
    private CollectedPlayerModelPreview model;

    CollectedModelLoader(Screen owner) { this.owner = owner; }

    CollectedPlayerModelPreview model() { return model; }

    void history(Player player, CollectedSkinHistory.Entry entry) {
        if (entry == null || entry.skin() == null) {
            clear();
            return;
        }
        load(player, entry, request -> CompletableFuture.supplyAsync(() -> {
            if (request.retired) return null;
            try (var input = Files.newInputStream(entry.skin())) {
                return decode(request, new StoredSkin(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1), entry.model()));
            } catch (IOException failure) {
                throw new CompletionException(failure);
            }
        }, Util.nonCriticalIoPool()));
    }

    void request(Player player, Object nextKey, Supplier<CompletableFuture<StoredSkin>> source) {
        load(player, nextKey, request -> source.get().thenApplyAsync(stored -> decode(request, stored), Util.nonCriticalIoPool()));
    }

    private static PlayerModelType decode(PendingImage request, StoredSkin stored) {
        if (request.retired || stored == null) return null;
        try {
            request.stage(decodeSkin(stored.png()));
            return stored.model();
        } catch (IOException failure) {
            throw new CompletionException(failure);
        }
    }

    private void load(Player player, Object nextKey, Function<PendingImage, CompletableFuture<PlayerModelType>> source) {
        var client = Minecraft.getInstance();
        var level = client.level;
        if (level == null) {
            clear();
            return;
        }
        if (nextKey.equals(key)) return;
        clear();
        key = nextKey;
        var request = new PendingImage();
        pending = request;
        source.apply(request).whenCompleteAsync((type, failure) -> {
            if (request != pending) return;
            if (client.gui.screen() != owner || client.level != level) {
                clear();
                return;
            }
            pending = null;
            if (failure != null) {
                SparkFixClient.LOGGER.debug("Could not load a model preview for {}", player.key(), failure);
                return;
            }
            var image = request.take();
            if (image != null) model = CollectedPlayerModelPreview.create(client, player, image, type);
        }, client);
    }

    static NativeImage decodeSkin(byte[] png) throws IOException {
        NativeImage skin = NativeImage.read(CollectedPlayerImages.checkedSkin(png));
        int width = skin.getWidth();
        if (skin.getHeight() == width) return skin;
        // Copy the top half once. The empty lower half keeps the modern model's UV coordinates valid.
        try (skin) {
            var square = new NativeImage(width, width, true);
            try {
                square.copyFrom(skin);
                if (CollectedPlayerImages.opaqueLegacyHat(width, skin::getPixel)) {
                    square.fillRect(width / 2, 0, width / 2, width / 4, 0);
                }
                return square;
            } catch (RuntimeException | Error failure) {
                square.close();
                throw failure;
            }
        }
    }

    void clear() {
        if (pending != null) pending.discard();
        pending = null;
        key = null;
        if (model != null) {
            model.close();
            model = null;
        }
    }
}
