package dev.codex.spark_fix;

import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.SignatureState;
import com.mojang.authlib.minecraft.MinecraftSessionService;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.ClientAsset;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.server.packs.resources.Resource;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.regex.Pattern;
import java.util.UUID;

/** Uses the texture shown by Minecraft or supplied by the selected server before any public-profile lookup. */
final class CollectedPlayerSkin {
    private static final String MOJANG_HOST = "textures.minecraft.net";
    private static final Pattern MOJANG_TEXTURE = Pattern.compile("/texture/[0-9a-fA-F]{32,64}");
    private static final Pattern CACHE_TEXTURE = Pattern.compile("skins/[0-9a-f]{40}");
    private static final Pattern DEFAULT_TEXTURE = Pattern.compile("textures/entity/player/(wide|slim)/(alex|ari|efe|kai|makena|noor|steve|sunny|zuri)\\.png");
    private static final int MAX_PROFILE_BYTES = 32 * 1024;

    private CollectedPlayerSkin() { }

    record Observed(UUID playerId, ClientAsset.Texture texture, int readyImage) { }
    record Rendered(Path cache, Resource resource, String url, int[] pixels, int width, int height, byte[] featureSkin) { }

    static ClientAsset.Texture actualTexture(PlayerInfo info) {
        var body = info.getSkin().body();
        Identifier path = body.texturePath();
        return path.equals(DefaultPlayerSkin.get(info.getProfile()).body().texturePath())
                || (path.getNamespace().equals("minecraft") && DEFAULT_TEXTURE.matcher(path.getPath()).matches()) ? null : body;
    }

    static Observed observe(Minecraft client, UUID playerId, ClientAsset.Texture texture) {
        if (texture == null) return null;
        int readyImage = 0;
        if (client.getTextureManager().getTexture(texture.texturePath()) instanceof DynamicTexture dynamic) {
            var image = dynamic.getPixels();
            if (image != null && CollectedPlayerImages.skinSize(image.getWidth(), image.getHeight())) readyImage = System.identityHashCode(image);
        }
        return new Observed(playerId, texture, readyImage);
    }

    static Rendered capture(Minecraft client, Observed observed) {
        if (observed == null) return null;
        var texture = observed.texture();
        var id = texture.texturePath();
        Path cache = null;
        if (texture instanceof ClientAsset.DownloadedTexture && id.getNamespace().equals("minecraft") && CACHE_TEXTURE.matcher(id.getPath()).matches()) {
            String hash = id.getPath().substring("skins/".length());
            cache = client.gameDirectory.toPath().resolve("skins").resolve(hash.substring(0, 2)).resolve(hash);
        }
        String url = texture instanceof ClientAsset.DownloadedTexture downloaded ? downloaded.url() : null;
        if (client.getTextureManager().getTexture(id) instanceof DynamicTexture dynamic) {
            var image = dynamic.getPixels();
            if (image != null && CollectedPlayerImages.skinSize(image.getWidth(), image.getHeight())) {
                return new Rendered(cache, null, url, image.getPixels(), image.getWidth(), image.getHeight(),
                        featureSkin(client, observed.playerId()));
            }
        }
        return new Rendered(cache, client.getResourceManager().getResource(id).orElse(null), url, null, 0, 0,
                featureSkin(client, observed.playerId()));
    }

    private static byte[] featureSkin(Minecraft client, UUID playerId) {
        if (playerId == null || !FabricLoader.getInstance().isModLoaded("entity_texture_features")) return null;
        try {
            Class<?> managerType = Class.forName("traben.entity_texture_features.features.ETFManager");
            Object manager = managerType.getMethod("getInstance").invoke(null);
            Object textures = managerType.getField("PLAYER_TEXTURE_MAP").get(manager);
            Object playerTexture = textures.getClass().getMethod("get", Object.class).invoke(textures, playerId);
            if (playerTexture == null) return null;
            Identifier textureId = (Identifier) playerTexture.getClass()
                    .getMethod("getBaseHeadTextureIdentifierOrNullForVanilla").invoke(playerTexture);
            if (textureId == null) return null;
            Identifier emissiveId = etfEmissiveIdentifier(playerTexture);
            if (client.getTextureManager().getTexture(textureId) instanceof DynamicTexture dynamic) {
                var image = dynamic.getPixels();
                if (image != null && CollectedPlayerImages.skinSize(image.getWidth(), image.getHeight())) {
                    int[] merged = image.getPixels();
                    compositeEtfEmissive(client, emissiveId, merged, image.getWidth(), image.getHeight());
                    return CollectedPlayerImages.skinPng(merged, image.getWidth(), image.getHeight());
                }
            }
            var resource = client.getResourceManager().getResource(textureId).orElse(null);
            if (resource == null) return null;
            try (var input = resource.open()) { return readPng(input); }
        } catch (ReflectiveOperationException | IOException failure) {
            SparkFixClient.LOGGER.debug("Could not read the active ETF player skin texture for {}", playerId, failure);
            return null;
        }
    }

    private static Identifier etfEmissiveIdentifier(Object playerTexture) {
        try {
            Object baseSkin = playerTexture.getClass().getField("etfTextureOfFinalBaseSkin").get(playerTexture);
            if (baseSkin == null) return null;
            for (String fieldName : new String[]{"eSuffixIdentifier", "emissiveIdentifier"}) {
                try {
                    var field = baseSkin.getClass().getDeclaredField(fieldName);
                    field.setAccessible(true);
                    if (field.get(baseSkin) instanceof Identifier id) return id;
                } catch (NoSuchFieldException ignored) { }
            }
            for (String methodName : new String[]{"getEmissiveIdentifierOfCurrentState"}) {
                try {
                    if (baseSkin.getClass().getMethod(methodName).invoke(baseSkin) instanceof Identifier id) return id;
                } catch (NoSuchMethodException ignored) { }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) { }
        return null;
    }

    private static void compositeEtfEmissive(Minecraft client, Identifier emissiveId, int[] basePixels,
                                             int width, int height) {
        if (emissiveId == null) return;
        if (!(client.getTextureManager().getTexture(emissiveId) instanceof DynamicTexture dynamic)) return;
        var emissive = dynamic.getPixels();
        if (emissive == null || emissive.getWidth() != width || emissive.getHeight() != height) return;
        int[] ePixels = emissive.getPixels();
        int len = Math.min(basePixels.length, ePixels.length);
        for (int i = 0; i < len; i++) {
            int ep = ePixels[i];
            int ea = ep >>> 24;
            if (ea == 0) continue;
            if (ea == 255 || (basePixels[i] >>> 24) == 0) {
                basePixels[i] = ep;
            } else {
                int bp = basePixels[i];
                int r = ((bp >> 16 & 255) * (255 - ea) + (ep >> 16 & 255) * ea) / 255;
                int g = ((bp >> 8 & 255) * (255 - ea) + (ep >> 8 & 255) * ea) / 255;
                int b = ((bp & 255) * (255 - ea) + (ep & 255) * ea) / 255;
                int a = Math.min(255, ea + (bp >>> 24) * (255 - ea) / 255);
                basePixels[i] = a << 24 | r << 16 | g << 8 | b;
            }
        }
    }

    static byte[] fetch(MinecraftSessionService session, Proxy proxy, GameProfile profile, Rendered rendered,
                        CollectedPlayerStore.Player player, boolean alreadySaved) throws IOException {
        Fetched fetched = fetchWithSource(session, proxy, profile, rendered, player, alreadySaved);
        return fetched == null ? null : fetched.png();
    }
    record Fetched(byte[] png, String url) { }
    static Fetched fetchWithSource(MinecraftSessionService session, Proxy proxy, GameProfile profile, Rendered rendered,
                                   CollectedPlayerStore.Player player, boolean alreadySaved) throws IOException {
        if (rendered != null) {
            byte[] raw = readOriginal(rendered);
            if (raw != null) return new Fetched(raw, rendered.url());
            if (rendered.pixels() != null) return new Fetched(CollectedPlayerImages.skinPng(rendered.pixels(), rendered.width(), rendered.height()), rendered.url());
        }
        String supplied = profile == null ? null : suppliedUrl(profile);
        String loadedUrl = rendered == null ? null : rendered.url();
        if (loadedUrl != null) {
            byte[] skin = fetchUrl(loadedUrl, proxy);
            if (skin != null) return new Fetched(skin, loadedUrl);
        }
        if (supplied != null && !supplied.equals(loadedUrl)) return fetchedUrl(supplied, proxy);
        // A status response only contains an ID and a name. Any public lookup
        // must agree with both; never guess an account for a live/default avatar.
        if (alreadySaved || player.source() != CollectedPlayerStore.Source.STATUS || player.uuid() == null || player.uuid().version() != 4) return null;
        var result = session.fetchProfile(player.uuid(), true);
        if (result == null || !player.uuid().equals(result.profile().id()) || !player.name().equalsIgnoreCase(result.profile().name())) return null;
        var textures = session.getTextures(result.profile());
        return textures.signatureState() != SignatureState.INVALID && textures.skin() != null ? fetchedUrl(textures.skin().getUrl(), proxy) : null;
    }
    private static Fetched fetchedUrl(String url, Proxy proxy) throws IOException {
        byte[] bytes = fetchUrl(url, proxy);
        return bytes == null ? null : new Fetched(bytes, url);
    }

    static byte[] stampPortrait(Rendered rendered) {
        if (rendered == null) return null;
        try {
            if (rendered.featureSkin() != null) return CollectedPlayerImages.head(rendered.featureSkin());
            if (rendered.pixels() != null) {
                return CollectedPlayerImages.head(CollectedPlayerImages.skinPng(rendered.pixels(), rendered.width(), rendered.height()));
            }
            byte[] raw = readOriginal(rendered);
            return raw == null ? null : CollectedPlayerImages.head(raw);
        } catch (IOException error) {
            SparkFixClient.LOGGER.debug("Could not capture current skin for collection stamp", error);
            return null;
        }
    }

    private static byte[] readOriginal(Rendered rendered) {
        try {
            if (rendered.cache() != null && Files.isRegularFile(rendered.cache())) {
                try (var input = Files.newInputStream(rendered.cache())) { return readPng(input); }
            }
            if (rendered.resource() != null) {
                try (var input = rendered.resource().open()) { return readPng(input); }
            }
        } catch (IOException error) {
            SparkFixClient.LOGGER.debug("Could not read original loaded skin, trying captured pixels", error);
        }
        return null;
    }

    static String suppliedUrl(GameProfile profile) {
        for (var skin : suppliedSkins(profile)) {
            var url = skin.get("url");
            if (url == null || !url.isJsonPrimitive() || !url.getAsJsonPrimitive().isString()) continue;
            String value = url.getAsString();
            if (CollectedSkinDownload.supported(resolve(null, value))) return value;
        }
        return null;
    }

    static PlayerModelType suppliedModel(GameProfile profile) {
        for (var skin : suppliedSkins(profile)) {
            var metadata = skin.get("metadata");
            if (metadata == null || !metadata.isJsonObject()) continue;
            var model = metadata.getAsJsonObject().get("model");
            if (model == null || !model.isJsonPrimitive() || !model.getAsJsonPrimitive().isString()) continue;
            if ("slim".equalsIgnoreCase(model.getAsString())) return PlayerModelType.SLIM;
            if ("wide".equalsIgnoreCase(model.getAsString())) return PlayerModelType.WIDE;
        }
        return null;
    }

    private static java.util.List<com.google.gson.JsonObject> suppliedSkins(GameProfile profile) {
        var skins = new java.util.ArrayList<com.google.gson.JsonObject>();
        for (var property : profile.properties().get("textures")) {
            if (property.value().length() > MAX_PROFILE_BYTES) continue;
            try {
                var decoded = new String(Base64.getDecoder().decode(property.value()), StandardCharsets.UTF_8);
                var root = JsonParser.parseString(decoded);
                if (!root.isJsonObject()) continue;
                var textures = root.getAsJsonObject().get("textures");
                if (textures == null || !textures.isJsonObject()) continue;
                var skin = textures.getAsJsonObject().get("SKIN");
                if (skin != null && skin.isJsonObject()) skins.add(skin.getAsJsonObject());
            } catch (JsonParseException | IllegalArgumentException malformed) {
                // Ignore malformed server-supplied texture properties.
            }
        }
        return skins;
    }

    static URI resolve(URI base, String text) {
        if (text == null || text.length() > 4096) return null;
        try { return base == null ? URI.create(text) : base.resolve(text); }
        catch (IllegalArgumentException malformed) { return null; }
    }

    private static byte[] fetchUrl(String url, Proxy proxy) throws IOException {
        URI uri = resolve(null, url);
        if (!CollectedSkinDownload.supported(uri)) return null;
        if (MOJANG_HOST.equalsIgnoreCase(uri.getHost()) && uri.getRawQuery() == null && MOJANG_TEXTURE.matcher(uri.getRawPath()).matches()) {
            var connection = (HttpURLConnection) URI.create("https://" + MOJANG_HOST + uri.getRawPath()).toURL().openConnection(proxy);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            try {
                int status = connection.getResponseCode();
                if (status != 200) throw SkinFetchException.http(status, connection.getHeaderField("Retry-After"));
                try (var input = connection.getInputStream()) { return readPng(input); }
            } finally { connection.disconnect(); }
        }
        // A configured game proxy is respected: rely on the client's already-loaded skin instead of bypassing it.
        if (!Proxy.NO_PROXY.equals(proxy)) return null;
        byte[] png = CollectedSkinDownload.fetch(uri);
        return png == null ? null : CollectedPlayerImages.checkedSkin(png);
    }

    private static byte[] readPng(InputStream input) throws IOException {
        return CollectedPlayerImages.checkedSkin(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1));
    }
}
