// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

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
    private record SuppliedSkin(String url, PlayerModelType model) { }
    private static final SuppliedSkin NO_SUPPLIED_SKIN = new SuppliedSkin(null, null);
    private static final java.util.LinkedHashMap<String, SuppliedSkin> SUPPLIED_SKINS = new java.util.LinkedHashMap<>(128, .75f, true);
    private static int suppliedCharacters;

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
        try (var request = new SkinRequest(30)) {
            return fetchWithSource(session, proxy, profile, rendered, player, alreadySaved, request);
        }
    }
    static Fetched fetchWithSource(MinecraftSessionService session, Proxy proxy, GameProfile profile, Rendered rendered,
                                   CollectedPlayerStore.Player player, boolean alreadySaved, SkinRequest request) throws IOException {
        request.check();
        if (rendered != null) {
            byte[] raw = readOriginal(rendered);
            if (raw != null) return new Fetched(raw, rendered.url());
            if (rendered.pixels() != null) return new Fetched(CollectedPlayerImages.skinPng(rendered.pixels(), rendered.width(), rendered.height()), rendered.url());
        }
        String supplied = profile == null ? null : suppliedUrl(profile);
        String loadedUrl = rendered == null ? null : rendered.url();
        if (loadedUrl != null) {
            byte[] skin = fetchUrl(loadedUrl, proxy, request);
            if (skin != null) return new Fetched(skin, loadedUrl);
        }
        if (supplied != null && !supplied.equals(loadedUrl)) return fetchedUrl(supplied, proxy, request);
        // A status response only contains an ID and a name. Any public lookup
        // must agree with both; never guess an account for a live/default avatar.
        if (alreadySaved || player.source() != CollectedPlayerStore.Source.STATUS || player.uuid() == null || player.uuid().version() != 4) return null;
        var result = request.blocking(() -> session.fetchProfile(player.uuid(), true));
        if (result == null || !player.uuid().equals(result.profile().id()) || !player.name().equalsIgnoreCase(result.profile().name())) return null;
        var textures = session.getTextures(result.profile());
        return textures.signatureState() != SignatureState.INVALID && textures.skin() != null ? fetchedUrl(textures.skin().getUrl(), proxy, request) : null;
    }
    private static Fetched fetchedUrl(String url, Proxy proxy, SkinRequest request) throws IOException {
        byte[] bytes = fetchUrl(url, proxy, request);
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
        for (var property : profile.properties().get("textures")) {
            String url = suppliedSkin(property.value()).url();
            if (url != null) return url;
        }
        return null;
    }

    static PlayerModelType suppliedModel(GameProfile profile) {
        for (var property : profile.properties().get("textures")) {
            PlayerModelType model = suppliedSkin(property.value()).model();
            if (model != null) return model;
        }
        return null;
    }

    /** Cache immutable payload contents, not accounts or assumed skin-site URLs. */
    private static synchronized SuppliedSkin suppliedSkin(String encoded) {
        if (encoded.length() > MAX_PROFILE_BYTES) return NO_SUPPLIED_SKIN;
        SuppliedSkin cached = SUPPLIED_SKINS.get(encoded);
        if (cached != null) { RuntimeMetrics.add("collection.profile_cache_hits", 1); return cached; }
        SuppliedSkin parsed = decodeSuppliedSkin(encoded);
        RuntimeMetrics.add("collection.profile_decodes", 1);
        SUPPLIED_SKINS.put(encoded, parsed); suppliedCharacters += encoded.length();
        while (SUPPLIED_SKINS.size() > 1024 || suppliedCharacters > 512 * 1024)
            suppliedCharacters -= SUPPLIED_SKINS.pollFirstEntry().getKey().length();
        return parsed;
    }

    private static SuppliedSkin decodeSuppliedSkin(String encoded) {
        try {
            var root = JsonParser.parseString(new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8));
            if (!root.isJsonObject()) return NO_SUPPLIED_SKIN;
            var textures = root.getAsJsonObject().get("textures");
            if (textures == null || !textures.isJsonObject()) return NO_SUPPLIED_SKIN;
            var entry = textures.getAsJsonObject().get("SKIN");
            if (entry == null || !entry.isJsonObject()) return NO_SUPPLIED_SKIN;
            var skin = entry.getAsJsonObject(); var url = skin.get("url");
            String value = url != null && url.isJsonPrimitive() && url.getAsJsonPrimitive().isString() ? url.getAsString() : null;
            if (!CollectedSkinDownload.supported(resolve(null, value))) value = null;
            PlayerModelType model = null;
            var metadata = skin.get("metadata");
            if (metadata != null && metadata.isJsonObject()) {
                var shape = metadata.getAsJsonObject().get("model");
                if (shape != null && shape.isJsonPrimitive() && shape.getAsJsonPrimitive().isString()) {
                    if ("slim".equalsIgnoreCase(shape.getAsString())) model = PlayerModelType.SLIM;
                    else if ("wide".equalsIgnoreCase(shape.getAsString())) model = PlayerModelType.WIDE;
                }
            }
            return new SuppliedSkin(value, model);
        } catch (JsonParseException | IllegalArgumentException malformed) {
            // Preserve the existing fallback for malformed server texture metadata.
            return NO_SUPPLIED_SKIN;
        }
    }

    static URI resolve(URI base, String text) {
        if (text == null || text.length() > 4096) return null;
        try { return base == null ? URI.create(text) : base.resolve(text); }
        catch (IllegalArgumentException malformed) { return null; }
    }

    private static byte[] fetchUrl(String url, Proxy proxy, SkinRequest request) throws IOException {
        request.check();
        URI uri = resolve(null, url);
        if (!CollectedSkinDownload.supported(uri)) return null;
        if (MOJANG_HOST.equalsIgnoreCase(uri.getHost()) && uri.getRawQuery() == null && MOJANG_TEXTURE.matcher(uri.getRawPath()).matches()) {
            uri = URI.create("https://" + MOJANG_HOST + uri.getRawPath());
            if (!Proxy.NO_PROXY.equals(proxy)) {
                URI proxied = uri;
                return request.blocking(() -> {
                    var connection = (HttpURLConnection) proxied.toURL().openConnection(proxy);
                    connection.setInstanceFollowRedirects(false);
                    connection.setConnectTimeout(5000);
                    connection.setReadTimeout(5000);
                    try {
                        request.check();
                        int status = connection.getResponseCode();
                        if (status != 200) throw SkinFetchException.http(status, connection.getHeaderField("Retry-After"));
                        try (var input = new java.io.FilterInputStream(connection.getInputStream()) {
                            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                                request.check(); return super.read(bytes, offset, length);
                            }
                        }) { return readPng(input); }
                    } finally { connection.disconnect(); }
                });
            }
        }
        // A configured game proxy is respected: rely on the client's already-loaded skin instead of bypassing it.
        if (!Proxy.NO_PROXY.equals(proxy)) return null;
        byte[] png = CollectedSkinDownload.fetch(uri, request);
        return png == null ? null : CollectedPlayerImages.checkedSkin(png);
    }

    private static byte[] readPng(InputStream input) throws IOException {
        return CollectedPlayerImages.checkedSkin(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1));
    }
}
