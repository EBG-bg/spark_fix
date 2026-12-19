// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.SimpleReloadListener;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.PreparableReloadListener.SharedState;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Visible portraits and server favicons use the same bounded preview cache. */
final class CollectedPlayerTextures {
    private static final int ICON_SIZE = CollectedPlayerStore.SERVER_ICON_SIZE;
    private static final Identifier UNKNOWN_SERVER = Identifier.withDefaultNamespace("textures/misc/unknown_server.png");
    private static final Identifier SKIN_CHECKERBOARD = Identifier.fromNamespaceAndPath("spark_fix", "skin_checkerboard");
    private static final Set<CollectedPlayerTextures> INSTANCES = Collections.newSetFromMap(new WeakHashMap<>());
    private static int nextTexture;
    private static boolean reloadListenerRegistered;
    private final Minecraft client;
    private final LinkedHashMap<CollectedPlayerStore.Preview, Picture> pictures = new LinkedHashMap<>(16, 0.75f, true);
    private final LinkedHashMap<CollectedPlayerStore.Preview, Picture> layeredHeads = new LinkedHashMap<>(16, 0.75f, true);
    private final LinkedHashMap<CollectedPlayerStore.Preview, Picture> skins = new LinkedHashMap<>(8, 0.75f, true);
    private final LinkedHashMap<Path, Picture> photos = new LinkedHashMap<>(4, 0.75f, true);
    private int loading;

    CollectedPlayerTextures(Minecraft client) {
        this.client = client;
        synchronized (INSTANCES) { INSTANCES.add(this); }
    }

    static synchronized void registerReloadListener() {
        if (reloadListenerRegistered) return;
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath("spark_fix", "collected_player_textures"),
                new SimpleReloadListener<Void>() {
                    @Override protected Void prepare(SharedState sharedState) { return null; }
                    @Override protected void apply(Void ignored, SharedState sharedState) {
                        clearAll();
                        CollectPlayers.resourcesReloaded();
                    }
                });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> clearAll());
        reloadListenerRegistered = true;
    }

    private static void clearAll() {
        synchronized (INSTANCES) {
            for (var textures : INSTANCES) textures.clear();
        }
    }

    /** Client-thread counters only; no texture readback or cache traversal per frame. */
    static void updateMetrics() {
        int previews = 0, originals = 0, photoCount = 0, pending = 0;
        synchronized (INSTANCES) {
            for (var textures : INSTANCES) {
                previews += textures.pictures.size() + textures.layeredHeads.size();
                originals += textures.skins.size();
                photoCount += textures.photos.size();
                pending += textures.loading;
            }
        }
        RuntimeMetrics.gauge("collection.cached_previews", previews);
        RuntimeMetrics.gauge("collection.cached_originals", originals);
        RuntimeMetrics.gauge("collection.cached_photos", photoCount);
        RuntimeMetrics.gauge("collection.texture_loads", pending);
    }

    void drawIcon(GuiGraphicsExtractor graphics, CollectedPlayerStore.Preview icon, int x, int y, int size) {
        var picture = get(icon, ICON_SIZE);
        var id = picture == null || picture.id == null ? UNKNOWN_SERVER : picture.id;
        graphics.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0, 0, size, size, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
    }

    boolean drawPortrait(GuiGraphicsExtractor graphics, CollectedPlayerStore.Preview portrait, int x, int y, int size) {
        if (portrait == null) return false;
        int pixels = portraitSize(portrait);
        var picture = get(portrait, pixels);
        if (picture == null || picture.id == null) return false;
        graphics.blit(RenderPipelines.GUI_TEXTURED, picture.id, x, y, 0, 0, size, size, pixels, pixels, pixels, pixels);
        return true;
    }

    /** Small gallery tiles prefer the saved preview. Only regenerate when that file is unreadable. */
    void drawThumbnail(GuiGraphicsExtractor graphics, CollectedSkinHistory.Entry entry, int x, int y, int size) {
        var picture = get(entry.preview(), entry.size());
        if (picture == null) return;
        if (picture.failed && entry.skin() != null) {
            picture = getLayeredHead(new CollectedPlayerStore.Preview(entry.skin(), entry.firstSeen()));
        }
        if (picture != null && picture.id != null) {
            int source = entry.size();
            graphics.blit(RenderPipelines.GUI_TEXTURED, picture.id, x, y, 0, 0, size, size, source, source, source, source);
        }
    }

    boolean drawLayeredHead(GuiGraphicsExtractor graphics, CollectPlayers.ModulePortrait portrait, int x, int y, int size) {
        if (portrait == null) return false;
        if (portrait.skin() != null) {
            var picture = getLayeredHead(portrait.skin());
            if (picture != null && picture.id != null) {
                int headSize = CollectedPlayerImages.HEAD_SIZE;
                graphics.blit(RenderPipelines.GUI_TEXTURED, picture.id, x, y, 0, 0, size, size,
                        headSize, headSize, headSize, headSize);
                return true;
            }
        }
        return drawPortrait(graphics, portrait.fallback(), x, y, size);
    }

    boolean layeredHeadReady(CollectPlayers.ModulePortrait portrait) {
        if (portrait == null) return false;
        if (portrait.skin() != null) {
            var picture = getLayeredHead(portrait.skin());
            if (picture != null && picture.id != null) return true;
            if (picture == null || !picture.failed) return false;
        }
        return portraitReady(portrait.fallback());
    }

    boolean portraitReady(CollectedPlayerStore.Preview portrait) {
        if (portrait == null) return false;
        var picture = get(portrait, portraitSize(portrait));
        return picture != null && picture.id != null;
    }

    boolean drawSkin(GuiGraphicsExtractor graphics, CollectedPlayerStore.Preview skin, int x, int y,
                     int maxWidth, int maxHeight) {
        return drawFitted(graphics, getSkin(skin), x, y, maxWidth, maxHeight, true);
    }
    boolean skinFailed(CollectedPlayerStore.Preview skin) {
        Picture picture = skins.get(skin);
        return picture != null && picture.failed;
    }

    private static int portraitSize(CollectedPlayerStore.Preview portrait) {
        String name = portrait.path().getFileName().toString();
        return name.endsWith(".tab.png") || name.endsWith(".face.png") ? CollectedPlayerImages.FACE_SIZE
                : CollectedPlayerImages.HEAD_SIZE;
    }

    boolean drawPhoto(GuiGraphicsExtractor graphics, Path photoPath, int x, int y, int maxWidth, int maxHeight) {
        if (photoPath == null || maxWidth <= 0 || maxHeight <= 0) return false;
        return drawFitted(graphics, getPhoto(photoPath), x, y, maxWidth, maxHeight, false);
    }

    private static boolean drawFitted(GuiGraphicsExtractor graphics, Picture picture, int x, int y,
                                      int maxWidth, int maxHeight, boolean checkerboard) {
        if (picture == null || picture.id == null || picture.width <= 0 || picture.height <= 0
                || maxWidth <= 0 || maxHeight <= 0) return false;
        float scale = Math.min(maxWidth / (float) picture.width, maxHeight / (float) picture.height);
        int width = Math.max(1, Math.round(picture.width * scale));
        int height = Math.max(1, Math.round(picture.height * scale));
        int left = x + (maxWidth - width) / 2;
        int top = y + (maxHeight - height) / 2;
        if (checkerboard) graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SKIN_CHECKERBOARD, left, top, width, height);
        graphics.blit(RenderPipelines.GUI_TEXTURED, picture.id, left, top, 0, 0, width, height,
                picture.width, picture.height, picture.width, picture.height);
        return true;
    }
    boolean photoFailed(Path photoPath) {
        Picture picture = photos.get(photoPath);
        return picture != null && picture.failed;
    }

    void invalidatePhoto(Path photoPath) {
        if (photoPath == null) return;
        Picture removed = photos.remove(photoPath);
        if (removed != null) release(removed);
    }

    private Picture getPhoto(Path photoPath) {
        Picture previous = photos.get(photoPath);
        if (previous != null || loading >= 4) return previous;
        return load(photos, photoPath, 4, "photo", () -> {
            return CollectPlayerDetailsScreen.decodePhotoThumbnail(photoPath, 512, 320);
        });
    }

    private Picture getLayeredHead(CollectedPlayerStore.Preview skin) {
        if (skin == null) return null;
        Picture previous = layeredHeads.get(skin);
        if (previous != null || loading >= 4) return previous;
        return load(layeredHeads, skin, 64, "layered_head", () -> {
            try (var input = Files.newInputStream(skin.path())) {
                var head = CollectedPlayerImages.renderHead(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1));
                // The preview never goes to disk. Avoid a PNG encode/decode round trip.
                var pixels = new NativeImage(head.getWidth(), head.getHeight(), false);
                try {
                    for (int y = 0; y < head.getHeight(); y++) {
                        for (int x = 0; x < head.getWidth(); x++) pixels.setPixel(x, y, head.getRGB(x, y));
                    }
                    return pixels;
                } catch (RuntimeException | Error failure) {
                    pixels.close();
                    throw failure;
                }
            }
        });
    }

    Picture get(CollectedPlayerStore.Preview image, int size) {
        if (image == null) return null;
        Picture previous = pictures.get(image);
        if (previous != null || loading >= 4) return previous;
        return load(pictures, image, 64, "preview", () -> {
            try (var input = Files.newInputStream(image.path())) {
                return NativeImage.read(CollectedPlayerImages.checkedPreview(
                        input.readNBytes(CollectedPlayerImages.MAX_PNG_BYTES + 1), size));
            }
        });
    }

    private Picture getSkin(CollectedPlayerStore.Preview image) {
        if (image == null) return null;
        Picture previous = skins.get(image);
        if (previous != null || loading >= 4) return previous;
        return load(skins, image, 16, "skin", () -> {
            try (var input = Files.newInputStream(image.path())) {
                return NativeImage.read(CollectedPlayerImages.checkedSkin(
                        input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1)));
            }
        });
    }

    @FunctionalInterface
    private interface Decoder { NativeImage decode() throws IOException; }

    private <K> Picture load(LinkedHashMap<K, Picture> cache, K key, int capacity, String kind, Decoder decoder) {
        if (cache.size() == capacity) release(cache.pollFirstEntry().getValue());
        var picture = new Picture();
        cache.put(key, picture);
        loading++;
        CompletableFuture.runAsync(() -> {
            if (picture.retired) return;
            try {
                picture.stage(decoder.decode());
            } catch (IOException error) {
                throw new CompletionException(error);
            }
        }, Util.nonCriticalIoPool().forName("spark_fix/collection_" + kind)).whenComplete((unused, error) ->
                client.execute(() -> {
                    loading--;
                    if (picture.retired) return;
                    if (error != null) {
                        picture.failed = true;
                        SparkFixClient.LOGGER.debug("Could not load collection {} {}", kind, key, error);
                        return;
                    }
                    var pixels = picture.take();
                    picture.width = pixels.getWidth();
                    picture.height = pixels.getHeight();
                    picture.id = register(client, kind, pixels);
                }));
        return picture;
    }

    /** Render-thread handoff. The texture manager owns the pixels once registration succeeds. */
    static Identifier register(Minecraft client, String kind, NativeImage pixels) {
        var id = Identifier.fromNamespaceAndPath("spark_fix", "collected/" + kind + "_" + nextTexture++);
        DynamicTexture texture = null;
        try {
            texture = new DynamicTexture(id::toString, pixels);
            client.getTextureManager().register(id, texture);
            return id;
        } catch (RuntimeException | Error failure) {
            if (texture == null) pixels.close();
            else texture.close();
            throw failure;
        }
    }

    void clear() {
        for (var cache : java.util.List.of(pictures, layeredHeads, skins, photos)) {
            for (Picture picture : cache.values()) release(picture);
            cache.clear();
        }
    }

    private void release(Picture picture) {
        picture.discard();
        if (picture.id != null) client.getTextureManager().release(picture.id);
    }

    static final class Picture extends PendingImage {
        Identifier id;
        int width;
        int height;
        boolean failed;
    }

    static class PendingImage {
        volatile boolean retired;
        private NativeImage pending;

        // Eviction, reload or shutdown can happen on either side of the worker handoff.
        synchronized void stage(NativeImage pixels) {
            if (retired) pixels.close();
            else pending = pixels;
        }

        synchronized NativeImage take() {
            var result = pending;
            pending = null;
            return result;
        }

        synchronized void discard() {
            retired = true;
            if (pending != null) pending.close();
            pending = null;
        }
    }
}
