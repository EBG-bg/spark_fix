package dev.codex.spark_fix;

import com.mojang.blaze3d.platform.NativeImage;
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
    private final LinkedHashMap<CollectedPlayerStore.Preview, SkinPicture> skins = new LinkedHashMap<>(8, 0.75f, true);
    private final LinkedHashMap<Path, SkinPicture> photos = new LinkedHashMap<>(4, 0.75f, true);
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
        SkinPicture picture = getSkin(skin);
        if (picture == null || picture.id == null) return false;
        float scale = Math.min(maxWidth / (float) picture.width, maxHeight / (float) picture.height);
        int width = Math.max(1, Math.round(picture.width * scale));
        int height = Math.max(1, Math.round(picture.height * scale));
        int left = x + (maxWidth - width) / 2;
        int top = y + (maxHeight - height) / 2;
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SKIN_CHECKERBOARD, left, top, width, height);
        graphics.blit(RenderPipelines.GUI_TEXTURED, picture.id, left, top, 0, 0, width, height,
                picture.width, picture.height, picture.width, picture.height);
        return true;
    }

    boolean skinFailed(CollectedPlayerStore.Preview skin) {
        SkinPicture picture = skins.get(skin);
        return picture != null && picture.failed;
    }

    private static int portraitSize(CollectedPlayerStore.Preview portrait) {
        String name = portrait.path().getFileName().toString();
        return name.endsWith(".tab.png") || name.endsWith(".skull.face.png") ? CollectedPlayerImages.FACE_SIZE
                : CollectedPlayerImages.HEAD_SIZE;
    }

    boolean drawPhoto(GuiGraphicsExtractor graphics, Path photoPath, int x, int y, int maxWidth, int maxHeight) {
        if (photoPath == null || maxWidth <= 0 || maxHeight <= 0) return false;
        SkinPicture picture = getPhoto(photoPath);
        if (picture == null || picture.id == null || picture.width <= 0 || picture.height <= 0) return false;
        float scale = Math.min(maxWidth / (float) picture.width, maxHeight / (float) picture.height);
        int width = Math.max(1, Math.round(picture.width * scale));
        int height = Math.max(1, Math.round(picture.height * scale));
        int left = x + (maxWidth - width) / 2;
        int top = y + (maxHeight - height) / 2;
        graphics.blit(RenderPipelines.GUI_TEXTURED, picture.id, left, top, 0, 0, width, height,
                picture.width, picture.height, picture.width, picture.height);
        return true;
    }

    boolean photoFailed(Path photoPath) {
        SkinPicture picture = photos.get(photoPath);
        return picture != null && picture.failed;
    }

    void invalidatePhoto(Path photoPath) {
        if (photoPath == null) return;
        SkinPicture removed = photos.remove(photoPath);
        if (removed != null) release(removed);
    }

    private SkinPicture getPhoto(Path photoPath) {
        if (photoPath == null) return null;
        SkinPicture previous = photos.get(photoPath);
        if (previous != null || loading >= 4) return previous;
        if (photos.size() == 4) release(photos.pollFirstEntry().getValue());
        var picture = new SkinPicture();
        photos.put(photoPath, picture);
        loading++;
        CompletableFuture.supplyAsync(() -> {
            try {
                if (!Files.isRegularFile(photoPath, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Screenshot missing");
                long size = Files.size(photoPath);
                if (size <= 0 || size > 16L * 1024L * 1024L) throw new IOException("Screenshot too large");
                try (var input = Files.newInputStream(photoPath)) {
                    return NativeImage.read(input);
                }
            } catch (IOException e) { throw new CompletionException(e); }
        }, Util.nonCriticalIoPool().forName("spark_fix/collection_photo")).whenComplete((pixels, error) -> client.execute(() -> {
            loading--;
            if (photos.get(photoPath) != picture) {
                if (pixels != null) pixels.close();
                return;
            }
            if (error != null || pixels == null) {
                if (pixels != null) pixels.close();
                picture.failed = true;
                SparkFixClient.LOGGER.debug("Could not load commemorative screenshot {}", photoPath, error);
                return;
            }
            picture.width = pixels.getWidth();
            picture.height = pixels.getHeight();
            var id = Identifier.fromNamespaceAndPath("spark_fix", "collected/photo_" + nextTexture++);
            client.getTextureManager().register(id, new DynamicTexture(id::toString, pixels));
            picture.id = id;
        }));
        return picture;
    }

    private Picture getLayeredHead(CollectedPlayerStore.Preview skin) {
        if (skin == null) return null;
        Picture previous = layeredHeads.get(skin);
        if (previous != null || loading >= 4) return previous;
        if (layeredHeads.size() == 64) release(layeredHeads.pollFirstEntry().getValue());
        var picture = new Picture();
        layeredHeads.put(skin, picture);
        loading++;
        CompletableFuture.supplyAsync(() -> {
            try (var input = Files.newInputStream(skin.path())) {
                byte[] skinBytes = CollectedPlayerImages.checkedSkin(
                        input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1));
                return CollectedPlayerImages.head(skinBytes);
            } catch (IOException e) { throw new CompletionException(e); }
        }, Util.nonCriticalIoPool().forName("spark_fix/collection_layered_head")).whenComplete((bytes, error) -> client.execute(() -> {
            loading--;
            if (layeredHeads.get(skin) != picture) return;
            if (error != null) {
                picture.failed = true;
                SparkFixClient.LOGGER.debug("Could not render 2-layer head icon from {}", skin.path(), error);
                return;
            }
            try {
                var pixels = NativeImage.read(bytes);
                var id = Identifier.fromNamespaceAndPath("spark_fix", "collected/layered_head_" + nextTexture++);
                client.getTextureManager().register(id, new DynamicTexture(id::toString, pixels));
                picture.id = id;
            } catch (IOException e) {
                picture.failed = true;
                SparkFixClient.LOGGER.debug("Could not decode 2-layer head icon {}", skin.path(), e);
            }
        }));
        return picture;
    }

    Picture get(CollectedPlayerStore.Preview image, int size) {
        if (image == null) return null;
        Picture previous = pictures.get(image);
        if (previous != null || loading >= 4) return previous;
        if (pictures.size() == 64) release(pictures.pollFirstEntry().getValue());
        var picture = new Picture();
        pictures.put(image, picture);
        loading++;
        CompletableFuture.supplyAsync(() -> {
            try (var input = Files.newInputStream(image.path())) {
                return CollectedPlayerImages.checkedPreview(input.readNBytes(CollectedPlayerImages.MAX_PNG_BYTES + 1), size);
            } catch (IOException e) { throw new CompletionException(e); }
        }, Util.nonCriticalIoPool().forName("spark_fix/collection_preview")).whenComplete((bytes, error) -> client.execute(() -> {
            loading--;
            if (pictures.get(image) != picture) return;
            if (error != null) {
                picture.failed = true;
                SparkFixClient.LOGGER.debug("Could not load collection preview {}", image.path(), error);
                return;
            }
            try {
                var pixels = NativeImage.read(bytes);
                var id = Identifier.fromNamespaceAndPath("spark_fix", "collected/preview_" + nextTexture++);
                client.getTextureManager().register(id, new DynamicTexture(id::toString, pixels));
                picture.id = id;
            } catch (IOException e) {
                picture.failed = true;
                SparkFixClient.LOGGER.debug("Could not decode collection preview {}", image.path(), e);
            }
        }));
        return picture;
    }

    private SkinPicture getSkin(CollectedPlayerStore.Preview image) {
        if (image == null) return null;
        SkinPicture previous = skins.get(image);
        if (previous != null || loading >= 4) return previous;
        if (skins.size() == 16) release(skins.pollFirstEntry().getValue());
        var picture = new SkinPicture();
        skins.put(image, picture);
        loading++;
        CompletableFuture.supplyAsync(() -> {
            try (var input = Files.newInputStream(image.path())) {
                return CollectedPlayerImages.checkedSkin(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1));
            } catch (IOException e) { throw new CompletionException(e); }
        }, Util.nonCriticalIoPool().forName("spark_fix/collection_skin")).whenComplete((bytes, error) -> client.execute(() -> {
            loading--;
            if (skins.get(image) != picture) return;
            if (error != null) {
                picture.failed = true;
                SparkFixClient.LOGGER.debug("Could not load original collection skin {}", image.path(), error);
                return;
            }
            try {
                var pixels = NativeImage.read(bytes);
                picture.width = pixels.getWidth();
                picture.height = pixels.getHeight();
                var id = Identifier.fromNamespaceAndPath("spark_fix", "collected/skin_" + nextTexture++);
                client.getTextureManager().register(id, new DynamicTexture(id::toString, pixels));
                picture.id = id;
            } catch (IOException e) {
                picture.failed = true;
                SparkFixClient.LOGGER.debug("Could not decode original collection skin {}", image.path(), e);
            }
        }));
        return picture;
    }

    void clear() {
        for (Picture picture : pictures.values()) release(picture);
        for (Picture picture : layeredHeads.values()) release(picture);
        for (SkinPicture picture : skins.values()) release(picture);
        for (SkinPicture picture : photos.values()) release(picture);
        pictures.clear();
        layeredHeads.clear();
        skins.clear();
        photos.clear();
    }

    private void release(Picture picture) {
        if (picture.id != null) client.getTextureManager().release(picture.id);
    }

    private void release(SkinPicture picture) {
        if (picture.id != null) client.getTextureManager().release(picture.id);
    }

    static final class Picture {
        Identifier id;
        boolean failed;
    }

    private static final class SkinPicture {
        Identifier id;
        int width;
        int height;
        boolean failed;
    }
}
