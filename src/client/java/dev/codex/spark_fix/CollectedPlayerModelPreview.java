package dev.codex.spark_fix;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.loader.api.FabricLoader;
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

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Renders archived player skins through the regular avatar renderer with 2nd-layer hat,
 * direct ETF skin-feature compatibility (even for offline/skull/historical skins),
 * and FA+/EMF eye animations (strictly prioritizing ETF whenever both exist).
 */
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
    private boolean etfBootstrapped;
    private boolean closed;
    private int rotation = 22;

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
        entity.setYRot(180f + rotation);
        entity.setYBodyRot(180f + rotation);
        entity.setYHeadRot(180f + rotation);
        bootstrapEtfTexture(normalizedPng);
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

    /** Computes the positive screen-space Y translation needed to center the player head in GuiEntityRenderer. */
    static float headCenterTranslationY(float boundingBoxHeight) {
        // GuiEntityRenderer applies translation BEFORE rotateZ(PI) in screen-space Y-down coordinates:
        // screenOffsetY = (translationY - entityY) * entityScale.
        // For a player (boundingBoxHeight == 1.8f), the head cube spans ~[1.406, 1.875] with center ~1.64,
        // and the 2nd-layer hat spans ~[1.377, 1.904]. +0.90 * height = +1.62 centers head + hat cleanly.
        float height = boundingBoxHeight > 0.1f ? boundingBoxHeight : 1.8f;
        return height * 0.90f;
    }

    /** Computes relative head yaw (yRot - bodyRot) steered gently toward the cursor. */
    static float headLookYaw(int boxX, int boxSize, int mouseX) {
        if (mouseX < 0 || boxSize <= 0) return 0f;
        float offset = (boxX + boxSize / 2.0f) - mouseX;
        return Math.clamp((float) Math.atan(offset / 48.0) * 26f, -30f, 30f);
    }

    /** Computes subtle head pitch steered toward the cursor Y (or neutral -4° if unavailable). */
    static float headLookPitch(int boxY, int boxSize, int mouseY) {
        if (mouseY < 0 || boxSize <= 0) return -4f;
        float offset = (boxY + boxSize / 2.0f) - mouseY;
        return Math.clamp(-(float) Math.atan(offset / 48.0) * 18f, -20f, 20f);
    }

    boolean draw(GuiGraphicsExtractor graphics, int x, int y, int size, int mouseX, float delta) {
        return draw(graphics, x, y, size, mouseX, -1, delta);
    }

    boolean draw(GuiGraphicsExtractor graphics, int x, int y, int size, int mouseX, int mouseY, float delta) {
        if (closed || size <= 0) return false;
        updateEmfPriority();
        float bodyYaw = 180f + rotation;
        float headTurn = headLookYaw(x, size, mouseX);
        float headPitch = headLookPitch(y, size, mouseY);
        // Sync entity orientation before extracting state so EMF/FA+ and ETF see the exact relative yaw/pitch.
        entity.yBodyRotO = bodyYaw;
        entity.yBodyRot = bodyYaw;
        entity.yHeadRotO = bodyYaw + headTurn;
        entity.yHeadRot = bodyYaw + headTurn;
        entity.setYRot(bodyYaw + headTurn);
        entity.setXRot(headPitch);

        var renderer = client.getEntityRenderDispatcher().getRenderer(entity);
        if (!(renderer.createRenderState(entity, delta) instanceof AvatarRenderState state)) return false;
        state.shadowPieces.clear();
        state.outlineColor = 0;
        state.nameTag = null;
        state.isSpectator = false;
        state.isInvisible = false;
        state.isInvisibleToPlayer = false;
        state.showHat = true;
        state.showJacket = true;
        state.showLeftSleeve = true;
        state.showRightSleeve = true;
        state.showLeftPants = false;
        state.showRightPants = false;
        state.showCape = false;
        state.showExtraEars = false;
        state.ageInTicks = entity.tickCount + delta;
        // In MC 26.2 LivingEntityRenderState, yRot is RELATIVE to bodyRot (headYaw - bodyRot).
        state.bodyRot = bodyYaw;
        state.yRot = headTurn;
        state.xRot = headPitch;
        state.scale = 1f;
        state.shadowRadius = 0f;
        float targetY = headCenterTranslationY(state.boundingBoxHeight);
        // Scale 1.25 * size frames the 0.527-block head+hat at ~75% of the portrait box without clipping corners.
        float entityScale = size * 1.25f;
        graphics.entity(state, entityScale, new Vector3f(0f, targetY, 0f),
                new Quaternionf().rotateZ((float) Math.PI),
                new Quaternionf().rotateX(0f), x, y, x + size, y + size);
        return true;
    }

    void rotate(int delta) {
        rotation = Math.floorMod(rotation + delta, 360);
        float bodyYaw = 180f + rotation;
        entity.setYRot(bodyYaw);
        entity.setYBodyRot(bodyYaw);
        entity.setYHeadRot(bodyYaw);
    }

    void tick() { entity.tickCount++; }

    void close() {
        if (closed) return;
        closed = true;
        if (emfLocked) invokeEmf(EMF_UNLOCK, entity);
        clearEtfPlayerTexture(client, previewUuid, skinTexture);
        client.getTextureManager().release(skinTexture);
    }

    /**
     * Feeds our archived/normalized skin directly into ETF's ETFPlayerTexture pipeline so ETF markers
     * (blinking, emissives, enchanted glint, noses, coats, transparency) work even for offline players,
     * skull skins, and historical skins without hitting Mojang's SkinManager cache.
     */
    @SuppressWarnings("unchecked")
    private void bootstrapEtfTexture(byte[] normalizedPng) {
        if (!FabricLoader.getInstance().isModLoaded("entity_texture_features")) return;
        NativeImage etfCopy = null;
        try {
            Class<?> managerType = Class.forName("traben.entity_texture_features.features.ETFManager");
            Object manager = managerType.getMethod("getInstance").invoke(null);
            Object rawPlayerMap = managerType.getField("PLAYER_TEXTURE_MAP").get(manager);
            if (!(rawPlayerMap instanceof Map<?, ?>)) return;
            Map<Object, Object> playerMap = (Map<Object, Object>) rawPlayerMap;

            Class<?> textureType = Class.forName("traben.entity_texture_features.features.player.ETFPlayerTexture");
            Constructor<?> ctor = textureType.getDeclaredConstructor(Identifier.class, boolean.class);
            ctor.setAccessible(true);
            Object etfTexture = ctor.newInstance(skinTexture, false);

            etfCopy = NativeImage.read(normalizedPng);
            Field playerField = textureType.getField("player");
            playerField.set(etfTexture, entity);
            Field originalSkinField = textureType.getDeclaredField("originalSkin");
            originalSkinField.setAccessible(true);
            originalSkinField.set(etfTexture, etfCopy);
            // Ownership of etfCopy is now held by ETFPlayerTexture.
            etfCopy = null;

            playerMap.put(previewUuid, etfTexture);
            textureType.getMethod("checkTexture", boolean.class).invoke(etfTexture, true);
            etfBootstrapped = true;

            boolean hasFeatures = textureType.getField("hasFeatures").getBoolean(etfTexture);
            if (hasFeatures) {
                // Ensure the verified featured ETFPlayerTexture stays mapped for this preview entity,
                // and enable GUI blinking so eyes animate smoothly inside the collection screen.
                playerMap.put(previewUuid, etfTexture);
                Object baseSkin = textureType.getField("etfTextureOfFinalBaseSkin").get(etfTexture);
                if (baseSkin != null) {
                    try { baseSkin.getClass().getMethod("setGUIBlink").invoke(baseSkin); }
                    catch (NoSuchMethodException ignored) { }
                }
                etfFeatureDetected = true;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException | java.io.IOException failure) {
            if (etfCopy != null) etfCopy.close();
            SparkFixClient.LOGGER.debug("Direct ETF preview texture bootstrap unavailable, using standard lookup", failure);
        }
    }

    private static void clearEtfPlayerTexture(Minecraft client, UUID uuid, Identifier skinId) {
        if (!FabricLoader.getInstance().isModLoaded("entity_texture_features")) return;
        try {
            Class<?> managerType = Class.forName("traben.entity_texture_features.features.ETFManager");
            Object manager = managerType.getMethod("getInstance").invoke(null);
            Object textures = managerType.getField("PLAYER_TEXTURE_MAP").get(manager);
            Object removed = textures instanceof Map<?, ?> cache ? cache.remove(uuid) : null;
            if (removed != null) {
                releaseEtfResources(client, removed, uuid);
            }
            try {
                Object etfCache = managerType.getField("ETF_TEXTURE_CACHE").get(manager);
                if (etfCache instanceof Map<?, ?> cache) cache.remove(skinId);
            } catch (NoSuchFieldException ignored) { }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            SparkFixClient.LOGGER.debug("Could not clear ETF player texture cache for preview", failure);
        }
    }

    private static void releaseEtfResources(Minecraft client, Object etfPlayerTexture, UUID uuid) {
        try {
            Field originalSkinField = etfPlayerTexture.getClass().getDeclaredField("originalSkin");
            originalSkinField.setAccessible(true);
            Object original = originalSkinField.get(etfPlayerTexture);
            if (original instanceof NativeImage image) {
                originalSkinField.set(etfPlayerTexture, null);
                image.close();
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            SparkFixClient.LOGGER.debug("Could not release the ETF preview skin image", failure);
        }
        try {
            // ETF 7.2.7 generates skins under etf_skin, including blink/emissive
            // identifiers stored on the final base texture rather than the player object.
            String namespace = (String) etfPlayerTexture.getClass().getField("SKIN_NAMESPACE").get(null);
            Set<Identifier> textures = new HashSet<>();
            collectEtfIdentifiers(etfPlayerTexture, namespace, uuid.toString(), textures);
            Object base = etfPlayerTexture.getClass().getField("etfTextureOfFinalBaseSkin").get(etfPlayerTexture);
            if (base != null) collectEtfIdentifiers(base, namespace, uuid.toString(), textures);
            for (Identifier id : textures) {
                client.getTextureManager().release(id);
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            SparkFixClient.LOGGER.debug("Could not release generated ETF preview textures", failure);
        }
    }

    private static void collectEtfIdentifiers(Object source, String namespace, String owner, Set<Identifier> textures)
            throws ReflectiveOperationException {
        for (Field field : source.getClass().getDeclaredFields()) {
            if (field.getType() != Identifier.class || Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            if (field.get(source) instanceof Identifier id
                    && (namespace.equals(id.getNamespace()) || ("etf_patched_" + namespace).equals(id.getNamespace()))
                    && (id.getPath().equals(owner + ".png") || id.getPath().startsWith(owner + "_"))) {
                textures.add(id);
            }
        }
    }

    private static PlayerSkin installSkin(Minecraft client, Identifier id, byte[] png, PlayerModelType model) throws java.io.IOException {
        var image = NativeImage.read(png);
        try {
            var texture = new DynamicTexture(id::toString, image);
            client.getTextureManager().register(id, texture);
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
        if (!FabricLoader.getInstance().isModLoaded("entity_model_features")) return null;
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
        if (!etfFeatureDetected && !etfBootstrapped && etfFeaturesReady()) {
            etfFeatureDetected = true;
        }
        boolean useVanilla = etfFeatureDetected;
        if (useVanilla == emfLocked) return;
        if (invokeEmf(useVanilla ? EMF_LOCK : EMF_UNLOCK, entity)) emfLocked = useVanilla;
    }

    private boolean etfFeaturesReady() {
        if (!FabricLoader.getInstance().isModLoaded("entity_texture_features")) return false;
        try {
            Class<?> managerType = Class.forName("traben.entity_texture_features.features.ETFManager");
            Object manager = managerType.getMethod("getInstance").invoke(null);
            Method getPlayerTexture = managerType.getMethod("getPlayerTexture",
                    Class.forName("traben.entity_texture_features.features.player.ETFPlayerEntity"), Identifier.class);
            Object playerTexture = getPlayerTexture.invoke(manager, entity, entity.getSkin().body().texturePath());
            if (playerTexture == null) return false;
            Field hasFeatures = playerTexture.getClass().getField("hasFeatures");
            if (hasFeatures.getBoolean(playerTexture)) return true;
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
