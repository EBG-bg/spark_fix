package dev.codex.spark_fix;

import com.mojang.blaze3d.platform.NativeImage;
import dev.codex.spark_fix.mixin.client.CollectedSkullRenderCacheAccessor;
import dev.codex.spark_fix.mixin.client.CollectedSkullTextureManagerAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.entity.player.PlayerModelType;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Future;
import java.util.regex.Pattern;

/** Captures only an asset the observed skull supplies or vanilla has already resolved. */
final class CollectedSkullSkin {
    private static final Pattern VANILLA_CACHE = Pattern.compile("skins/[0-9a-f]{40}");
    private static final Pattern DEFAULT_TEXTURE = Pattern.compile("textures/entity/player/(wide|slim)/(alex|ari|efe|kai|makena|noor|steve|sunny|zuri)\\.png");

    private CollectedSkullSkin() { }

    record Source(ClientAsset.Texture texture, String url, int readyImage, PlayerModelType model) { }
    record Request(Path cache, Resource resource, String url, int[] pixels, int width, int height,
                   PlayerModelType model, String boundUrl) { }
    record Result(byte[] skin, byte[] head, byte[] face, PlayerModelType model, String url) {
        Result(byte[] skin, byte[] head, byte[] face, PlayerModelType model) { this(skin, head, face, model, null); }
    }

    static Source observe(Minecraft client, ResolvableProfile profile) {
        ClientAsset.Texture texture = profile.skinPatch().body().orElse(null);
        if (texture == null) {
            // Calling lookup/getOrDefault for a cache miss would resolve identities by name or UUID.
            var renderCache = ((CollectedSkullRenderCacheAccessor) client.playerSkinRenderCache()).sparkFix$renderInfoCache();
            var pending = renderCache.getIfPresent(profile);
            if (pending != null && pending.state() == Future.State.SUCCESS) {
                texture = pending.resultNow().map(info -> info.playerSkin().body()).orElse(null);
            }
        }
        var partial = profile.partialProfile();
        if (texture != null && isDefault(texture.texturePath(), DefaultPlayerSkin.get(partial).body().texturePath())) texture = null;
        String url = texture instanceof ClientAsset.DownloadedTexture downloaded ? downloaded.url() : null;
        if (!supported(url)) url = CollectedPlayerSkin.suppliedUrl(partial);
        if (!supported(url)) url = null;
        if (texture == null && url == null) return null;
        var image = texture == null ? null : loadedPixels(client, texture.texturePath());
        var model = CollectedPlayerSkin.suppliedModel(partial);
        return new Source(texture, url, image == null ? 0 : System.identityHashCode(image),
                model == null ? PlayerModelType.WIDE : model);
    }

    /** Take a bounded snapshot on the client thread only when we have a free save worker. */
    static Request capture(Minecraft client, Source source) {
        if (source == null) return null;
        if (source.texture() == null) return new Request(null, null, source.url(), null, 0, 0, source.model(), null);
        String boundUrl = source.texture() instanceof ClientAsset.DownloadedTexture downloaded ? downloaded.url() : null;
        var id = source.texture().texturePath();
        Path cache = null;
        if (source.texture() instanceof ClientAsset.DownloadedTexture && id.getNamespace().equals("minecraft") && VANILLA_CACHE.matcher(id.getPath()).matches()) {
            String hash = id.getPath().substring("skins/".length());
            cache = client.gameDirectory.toPath().resolve("skins").resolve(hash.substring(0, 2)).resolve(hash);
        }
        var resource = client.getResourceManager().getResource(id).orElse(null);
        var image = loadedPixels(client, id);
        if (image != null) return new Request(cache, resource, source.url(), image.getPixels(), image.getWidth(), image.getHeight(), source.model(), boundUrl);
        return cache == null && resource == null && source.url() == null ? null
                : new Request(cache, resource, source.url(), null, 0, 0, source.model(), boundUrl);
    }

    /* Read local material first; only a supplied image URL can trigger an HTTP request. */
    static Result fetch(Request request, Proxy proxy) throws IOException {
        try (var scope = new SkinRequest(30)) { return fetch(request, proxy, scope); }
    }

    static Result fetch(Request request, Proxy proxy, SkinRequest scope) throws IOException {
        scope.check();
        if (request == null) return null;
        Result flat = null;
        IOException localFailure = null;
        if (request.cache() != null && Files.isRegularFile(request.cache())) {
            try (var input = Files.newInputStream(request.cache())) {
                var image = image(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1), request.model());
                if (image.head() != null) return withSource(image, request.boundUrl());
                flat = image;
            } catch (IOException error) { localFailure = error; }
        }
        if (request.resource() != null) {
            try (var input = request.resource().open()) {
                var image = image(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1), request.model());
                if (image.head() != null) return withSource(image, request.boundUrl());
                flat = image;
            } catch (IOException error) { localFailure = error; }
        }
        if (request.pixels() != null) {
            if (CollectedPlayerImages.skinSize(request.width(), request.height())) {
                var skin = CollectedPlayerImages.skinPng(request.pixels(), request.width(), request.height());
                return new Result(skin, CollectedPlayerImages.head(skin), null, request.model(), request.boundUrl());
            }
            if (flat == null) flat = new Result(null, null, flatPixels(request), request.model());
        }
        // Respect an explicit Minecraft proxy as the normal third-party skin downloader does.
        if (request.url() != null && Proxy.NO_PROXY.equals(proxy)) {
            try {
                byte[] png = CollectedSkinDownload.fetch(CollectedPlayerSkin.resolve(null, request.url()), scope);
                if (png != null) {
                    var image = image(png, request.model());
                    if (image.head() != null || flat == null) return new Result(image.skin(), image.head(), image.face(), image.model(), request.url());
                }
            } catch (IOException error) {
                if (flat == null) throw error;
            }
        }
        if (flat == null && localFailure != null) throw localFailure;
        return flat;
    }

    private static Result image(byte[] png, PlayerModelType model) throws IOException {
        try {
            CollectedPlayerImages.checkedSkin(png);
        } catch (IOException wrongSkinSize) {
            CollectedPlayerImages.checkedPreview(png, CollectedPlayerImages.FACE_SIZE);
            if (ImageIO.read(new ByteArrayInputStream(png)) == null) throw wrongSkinSize;
            return new Result(null, null, png, model);
        }
        return new Result(png, CollectedPlayerImages.head(png), null, model);
    }

    private static Result withSource(Result result, String url) {
        return new Result(result.skin(), result.head(), result.face(), result.model(), url);
    }

    private static byte[] flatPixels(Request request) throws IOException {
        if (request.width() == CollectedPlayerImages.FACE_SIZE && request.height() == CollectedPlayerImages.FACE_SIZE) {
            var face = new BufferedImage(request.width(), request.height(), BufferedImage.TYPE_INT_ARGB);
            face.setRGB(0, 0, request.width(), request.height(), request.pixels(), 0, request.width());
            var output = new ByteArrayOutputStream();
            if (!ImageIO.write(face, "png", output)) throw new IOException("No PNG writer available");
            return output.toByteArray();
        }
        return CollectedPlayerImages.tabFace(request.pixels(), request.width(), true);
    }

    private static boolean supported(String url) {
        return url != null && CollectedSkinDownload.supported(CollectedPlayerSkin.resolve(null, url));
    }

    private static boolean isDefault(Identifier path, Identifier fallback) {
        return path.equals(fallback) || (path.getNamespace().equals("minecraft") && DEFAULT_TEXTURE.matcher(path.getPath()).matches());
    }

    private static NativeImage loadedPixels(Minecraft client, Identifier path) {
        var manager = (CollectedSkullTextureManagerAccessor) client.getTextureManager();
        if (!(manager.sparkFix$textures().get(path) instanceof DynamicTexture texture)) return null;
        var image = texture.getPixels();
        if (image == null) return null;
        int width = image.getWidth(), height = image.getHeight();
        return CollectedPlayerImages.skinSize(width, height) || (width == CollectedPlayerImages.FACE_SIZE && height == CollectedPlayerImages.FACE_SIZE) || (width == 64 && height == 16) ? image : null;
    }
}
