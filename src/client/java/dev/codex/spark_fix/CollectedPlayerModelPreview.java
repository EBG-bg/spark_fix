package dev.codex.spark_fix;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Renders archived player skins through the regular avatar renderer with 2nd-layer hat, ETF features, and FA+/EMF eye animations (ETF prioritized when both exist). */
final class CollectedPlayerModelPreview {
    private static final Method EMF_LOCK = emfMethod("lockEntityToVanillaModel");
    private static final Method EMF_UNLOCK = emfMethod("unlockEntityToVanillaModel");
    private static final AtomicInteger NEXT_ENTITY_ID = new AtomicInteger(-1);
    private static final AtomicLong NEXT_TEXTURE = new AtomicLong();
    private final Minecraft client;
    private final PreviewPlayer entity;
    private final Identifier skinTexture;
    private final UUID previewUuid;
    private boolean emfLocked;
    private boolean etfFeatureDetected;
    private boolean closed;
    private int rotation = 25;

    private CollectedPlayerModelPreview(Minecraft client, CollectedPlayerStore.Player player, byte[] skinPng,
                                        PlayerModelType storedModel) throws java.io.IOException {
        this.client = client;
        UUID uuid = player.uuid() == null ? UUID.nameUUIDFromBytes(player.key().getBytes(java.nio.charset.StandardCharsets.UTF_8)) : player.uuid();
        String name = player.name().isBlank() ? "CollectedPlayer" : player.name();
        var info = client.getConnection() == null ? null : client.getConnection().getPlayerInfo(uuid);
        var sourceProfile = info == null ? new GameProfile(uuid, name) : info.getProfile();
        previewUuid = UUID.randomUUID();
        var profile = new GameProfile(previewUuid, sourceProfile.name());
        PlayerModelType model = storedModel != null ? storedModel
                : info == null ? PlayerModelType.WIDE : info.getSkin().model();
        skinTexture = Identifier.fromNamespaceAndPath("spark_fix", "collected/model_" + NEXT_TEXTURE.getAndIncrement());
        byte[] normalizedPng = CollectedPlayerImages.normalizedSkinPng(skinPng);
        entity = new PreviewPlayer(client, profile, installSkin(client, skinTexture, normalizedPng, model));
        entity.setXRot(0);
        entity.setYRot(rotation);
        entity.setYBodyRot(rotation);
        entity.setYHeadRot(rotation);
        updateEmfPriority();
    }

    static CollectedPlayerModelPreview create(Minecraft client, CollectedPlayerStore.Player player, byte[] skinPng,
                                              PlayerModelType model) {
        if (client == null || client.level == null || player == null || skinPng == null) return null;
        try {
            CollectedPlayerImages.checkedSkin(skinPng);
            return new CollectedPlayerModelPreview(client, player, skinPng, model);
        } catch (Exception failure) {
            SparkFixClient.LOGGER.debug("Could not prepare a player model preview for {}", player.key(), failure);
            return null;
        }
    }

    void draw(GuiGraphicsExtractor graphics, int x, int y, int size, int mouseX, float delta) {
        updateEmfPriority();
        var renderer = client.getEntityRenderDispatcher().getRenderer(entity);
        if (!(renderer.createRenderState(entity, delta) instanceof AvatarRenderState state)) return;
        state.shadowPieces.clear();
        state.outlineColor = 0;
        state.nameTag = null;
        state.isSpectator = false;
        state.showHat = true;
        state.showJacket = false;
        state.showLeftPants = false;
        state.showRightPants = false;
        state.showLeftSleeve = false;
        state.showRightSleeve = false;
        state.showCape = false;
        state.showExtraEars = false;
        state.ageInTicks = entity.tickCount + delta;
        // Keep bodyRot stable while mouse steers head yaw (yRot) so FA+/EMF eye tracking responds naturally.
        float headTurn = mouseX < 0 ? 0f
                : Math.clamp((float) Math.atan((x + size / 2.0f - mouseX) / 48.0) * 24f, -28f, 28f);
        state.bodyRot = 180 + rotation;
        state.yRot = 180 + rotation + headTurn;
        state.xRot = -6f;
        state.scale = 1;
        state.shadowRadius = 0;
        float targetY = -state.boundingBoxHeight * 0.7f;
        graphics.entity(state, size * 2.0f, new Vector3f(0, targetY, 0),
                new Quaternionf().rotateZ((float) Math.PI),
                new Quaternionf().rotateX(0), x, y, x + size, y + size);
    }

    void rotate(int delta) {
        rotation = Math.floorMod(rotation + delta, 360);
        entity.setYRot(rotation);
        entity.setYBodyRot(rotation);
        entity.setYHeadRot(rotation);
    }

    void tick() { entity.tickCount++; }

    void close() {
        if (closed) return;
        closed = true;
        if (emfLocked) invokeEmf(EMF_UNLOCK, entity);
        clearEtfPlayerTexture(previewUuid);
        client.getTextureManager().release(skinTexture);
    }

    private static void clearEtfPlayerTexture(UUID uuid) {
        if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("entity_texture_features")) return;
        try {
            Class<?> managerType = Class.forName("traben.entity_texture_features.features.ETFManager");
            Object manager = managerType.getMethod("getInstance").invoke(null);
            Object textures = managerType.getField("PLAYER_TEXTURE_MAP").get(manager);
            if (textures instanceof Map<?, ?> cache) cache.remove(uuid);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            SparkFixClient.LOGGER.debug("Could not clear ETF player texture cache for preview", failure);
        }
    }

    private static PlayerSkin installSkin(Minecraft client, Identifier id, byte[] png, PlayerModelType model) throws java.io.IOException {
        var image = com.mojang.blaze3d.platform.NativeImage.read(png);
        try {
            var texture = new DynamicTexture(id::toString, image);
            client.getTextureManager().register(id, texture);
            // Register as a local ResourceTexture backed by TextureManager instead of a synthetic HTTP URL,
            // so ETF reads the registered DynamicTexture directly instead of failing an HTTP 404 fetch.
            return PlayerSkin.insecure(new ClientAsset.ResourceTexture(id, id), null, null, model);
        } catch (RuntimeException failure) {
            image.close();
            throw failure;
        }
    }

    private static final class PreviewPlayer extends net.minecraft.client.player.RemotePlayer {
        private final PlayerSkin skin;

        private PreviewPlayer(Minecraft client, GameProfile profile, PlayerSkin skin) {
            super(client.level, profile);
            setId(NEXT_ENTITY_ID.getAndDecrement());
            this.skin = skin;
        }

        @Override public PlayerSkin getSkin() { return skin == null ? super.getSkin() : skin; }
    }

    private static Method emfMethod(String name) {
        if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("entity_model_features")) return null;
        try {
            return Class.forName("traben.entity_model_features.EMFAnimationApi")
                    .getMethod(name, Class.forName("traben.entity_model_features.utils.EMFEntity"));
        } catch (ReflectiveOperationException failure) {
            SparkFixClient.LOGGER.debug("EMF animation API method {} is unavailable", name, failure);
            return null;
        }
    }

    private static boolean invokeEmf(Method method, Object entity) {
        if (method == null) return false;
        try { return Boolean.TRUE.equals(method.invoke(null, entity)); }
        catch (ReflectiveOperationException failure) {
            SparkFixClient.LOGGER.debug("Could not apply EMF player model preview policy", failure);
            return false;
        }
    }

    private void updateEmfPriority() {
        if (!etfFeatureDetected && etfFeaturesReady()) {
            etfFeatureDetected = true;
        }
        boolean useVanilla = etfFeatureDetected;
        if (useVanilla == emfLocked) return;
        if (invokeEmf(useVanilla ? EMF_LOCK : EMF_UNLOCK, entity)) emfLocked = useVanilla;
    }

    private boolean etfFeaturesReady() {
        if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("entity_texture_features")) return false;
        try {
            Class<?> managerType = Class.forName("traben.entity_texture_features.features.ETFManager");
            Object manager = managerType.getMethod("getInstance").invoke(null);
            Method getPlayerTexture = managerType.getMethod("getPlayerTexture",
                    Class.forName("traben.entity_texture_features.features.player.ETFPlayerEntity"), Identifier.class);
            Object playerTexture = getPlayerTexture.invoke(manager, entity, entity.getSkin().body().texturePath());
            if (playerTexture == null) return false;
            Field hasFeatures = playerTexture.getClass().getField("hasFeatures");
            if (hasFeatures.getBoolean(playerTexture)) return true;
            // Fallback check in case ETF reports custom base/emissive head texture via accessor.
            try {
                Object baseHead = playerTexture.getClass()
                        .getMethod("getBaseHeadTextureIdentifierOrNullForVanilla").invoke(playerTexture);
                return baseHead != null;
            } catch (NoSuchMethodException ignored) {
                return false;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            SparkFixClient.LOGGER.debug("Could not inspect ETF player skin features for preview", failure);
            return false;
        }
    }
}
