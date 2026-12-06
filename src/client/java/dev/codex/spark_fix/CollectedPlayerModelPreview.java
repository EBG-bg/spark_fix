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
    private static final Quaternionf ROTATE_Z_PI = new Quaternionf().rotateZ((float) Math.PI);
    private static final Quaternionf IDENTITY_QUAT = new Quaternionf();
    private static final AtomicInteger NEXT_ENTITY_ID = new AtomicInteger(-1);
    private static final AtomicLong NEXT_TEXTURE = new AtomicLong();
    private final Minecraft client;
    private final PreviewPlayer entity;
    private final Identifier skinTexture;
    private final UUID previewUuid;
    private Vector3f cachedTranslation;
    private float cachedTargetY = Float.NaN;
    private boolean emfLocked;
    private boolean etfFeatureDetected;
    private boolean etfBootstrapped;
    private int etfProbeTicks;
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
        if (targetY != cachedTargetY) {
            cachedTargetY = targetY;
            // Extracted GUI states may retain this value; never mutate an already published vector.
            cachedTranslation = new Vector3f(0f, targetY, 0f);
        }
        // Scale 1.25 * size frames the 0.527-block head+hat at ~75% of the portrait box without clipping corners.
        float entityScale = size * 1.25f;
        graphics.entity(state, entityScale, cachedTranslation, ROTATE_Z_PI, IDENTITY_QUAT, x, y, x + size, y + size);
        return true;
    }

    void rotate(int delta) {
        rotation = Math.floorMod(rotation + delta, 360);
        float bodyYaw = 180f + rotation;
        entity.setYRot(bodyYaw);
        entity.setYBodyRot(bodyYaw);
        entity.setYHeadRot(bodyYaw);
    }

    void tick() {
        if (closed) return;
        entity.tickCount++;
        // Probe on ticks instead of every rendered frame. Keep a sparse late probe
        // for asynchronously initialized ETF textures, and retry a failed EMF lock.
        int tick = etfProbeTicks++;
        int interval = tick < 40 ? 10 : 100;
        if (EtfHandles.LOADED && ((!etfBootstrapped && !etfFeatureDetected) || etfFeatureDetected != emfLocked)
                && tick % interval == 0) updateEmfPriority();
    }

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
        if (!EtfHandles.CAN_BOOTSTRAP) return;
        NativeImage etfCopy = null;
        try {
            Object manager = EtfHandles.MANAGER_GET_INSTANCE.invoke(null);
            Object rawPlayerMap = EtfHandles.PLAYER_TEXTURE_MAP.get(manager);
            if (!(rawPlayerMap instanceof Map<?, ?>)) return;
            Map<Object, Object> playerMap = (Map<Object, Object>) rawPlayerMap;

            Object etfTexture = EtfHandles.TEXTURE_CTOR.newInstance(skinTexture, false);
            etfCopy = NativeImage.read(normalizedPng);
            EtfHandles.PLAYER_FIELD.set(etfTexture, entity);
            EtfHandles.ORIGINAL_SKIN_FIELD.set(etfTexture, etfCopy);
            // Ownership of etfCopy is now held by ETFPlayerTexture.
            etfCopy = null;

            playerMap.put(previewUuid, etfTexture);
            EtfHandles.CHECK_TEXTURE_METHOD.invoke(etfTexture, true);
            etfBootstrapped = true;

            if (EtfHandles.HAS_FEATURES_FIELD != null && EtfHandles.HAS_FEATURES_FIELD.getBoolean(etfTexture)) {
                playerMap.put(previewUuid, etfTexture);
                if (EtfHandles.BASE_SKIN_FIELD != null) {
                    Object baseSkin = EtfHandles.BASE_SKIN_FIELD.get(etfTexture);
                    if (baseSkin != null && EtfHandles.GUI_BLINK_METHOD != null) {
                        try { EtfHandles.GUI_BLINK_METHOD.invoke(baseSkin); }
                        catch (ReflectiveOperationException ignored) { }
                    }
                }
                etfFeatureDetected = true;
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException | java.io.IOException failure) {
            if (etfCopy != null) etfCopy.close();
            SparkFixClient.LOGGER.debug("Direct ETF preview texture bootstrap unavailable, using standard lookup", failure);
        }
    }

    private static void clearEtfPlayerTexture(Minecraft client, UUID uuid, Identifier skinId) {
        if (!EtfHandles.LOADED || EtfHandles.MANAGER_GET_INSTANCE == null || EtfHandles.PLAYER_TEXTURE_MAP == null) return;
        try {
            Object manager = EtfHandles.MANAGER_GET_INSTANCE.invoke(null);
            Object textures = EtfHandles.PLAYER_TEXTURE_MAP.get(manager);
            Object removed = textures instanceof Map<?, ?> cache ? cache.remove(uuid) : null;
            if (removed != null) {
                releaseEtfResources(client, removed, uuid);
            }
            if (EtfHandles.ETF_TEXTURE_CACHE != null) {
                Object etfCache = EtfHandles.ETF_TEXTURE_CACHE.get(manager);
                if (etfCache instanceof Map<?, ?> cache) cache.remove(skinId);
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            SparkFixClient.LOGGER.debug("Could not clear ETF player texture cache for preview", failure);
        }
    }

    private static void releaseEtfResources(Minecraft client, Object etfPlayerTexture, UUID uuid) {
        if (EtfHandles.ORIGINAL_SKIN_FIELD != null) {
            try {
                Object original = EtfHandles.ORIGINAL_SKIN_FIELD.get(etfPlayerTexture);
                if (original instanceof NativeImage image) {
                    EtfHandles.ORIGINAL_SKIN_FIELD.set(etfPlayerTexture, null);
                    image.close();
                }
            } catch (ReflectiveOperationException | RuntimeException failure) {
                SparkFixClient.LOGGER.debug("Could not release the ETF preview skin image", failure);
            }
        }
        String namespace = EtfHandles.SKIN_NAMESPACE;
        if (namespace == null) return;
        try {
            // ETF 7.2.7 generates skins under etf_skin, including blink/emissive
            // identifiers stored on the final base texture rather than the player object.
            Set<Identifier> textures = new HashSet<>();
            collectEtfIdentifiers(etfPlayerTexture, namespace, uuid.toString(), textures);
            if (EtfHandles.BASE_SKIN_FIELD != null) {
                Object base = EtfHandles.BASE_SKIN_FIELD.get(etfPlayerTexture);
                if (base != null) collectEtfIdentifiers(base, namespace, uuid.toString(), textures);
            }
            for (Identifier id : textures) {
                client.getTextureManager().release(id);
            }
        } catch (ReflectiveOperationException | RuntimeException failure) {
            SparkFixClient.LOGGER.debug("Could not release generated ETF preview textures", failure);
        }
    }

    private static void collectEtfIdentifiers(Object source, String namespace, String owner, Set<Identifier> textures)
            throws ReflectiveOperationException {
        for (Field field : EtfHandles.IDENTIFIER_FIELDS.get(source.getClass())) {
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
        if (!EtfHandles.LOADED || EtfHandles.MANAGER_GET_INSTANCE == null
                || EtfHandles.GET_PLAYER_TEXTURE_METHOD == null) return false;
        try {
            Object manager = EtfHandles.MANAGER_GET_INSTANCE.invoke(null);
            Object playerTexture = EtfHandles.GET_PLAYER_TEXTURE_METHOD.invoke(
                    manager, entity, entity.getSkin().body().texturePath());
            if (playerTexture == null) return false;
            if (EtfHandles.HAS_FEATURES_FIELD != null && EtfHandles.HAS_FEATURES_FIELD.getBoolean(playerTexture)) {
                return true;
            }
            if (EtfHandles.BASE_HEAD_METHOD != null) {
                return EtfHandles.BASE_HEAD_METHOD.invoke(playerTexture) != null;
            }
            return false;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            SparkFixClient.LOGGER.debug("Could not inspect ETF player skin features for preview", failure);
            return false;
        }
    }

    /** Resolves ETF reflection handles once with per-member fallback so minor version changes fail safely. */
    private static final class EtfHandles {
        static final boolean LOADED = FabricLoader.getInstance().isModLoaded("entity_texture_features");
        static final Method MANAGER_GET_INSTANCE;
        static final Field PLAYER_TEXTURE_MAP;
        static final Field ETF_TEXTURE_CACHE;
        static final Method GET_PLAYER_TEXTURE_METHOD;
        static final Constructor<?> TEXTURE_CTOR;
        static final Field PLAYER_FIELD;
        static final Field ORIGINAL_SKIN_FIELD;
        static final Method CHECK_TEXTURE_METHOD;
        static final Field HAS_FEATURES_FIELD;
        static final Field BASE_SKIN_FIELD;
        static final Method GUI_BLINK_METHOD;
        static final Method BASE_HEAD_METHOD;
        static final String SKIN_NAMESPACE;
        static final boolean CAN_BOOTSTRAP;
        static final ClassValue<Field[]> IDENTIFIER_FIELDS = new ClassValue<>() {
            @Override
            protected Field[] computeValue(Class<?> type) {
                java.util.List<Field> found = new java.util.ArrayList<>();
                for (Field field : type.getDeclaredFields()) {
                    if (field.getType() == Identifier.class && !Modifier.isStatic(field.getModifiers())) {
                        field.setAccessible(true);
                        found.add(field);
                    }
                }
                return found.toArray(Field[]::new);
            }
        };

        static {
            Method getInstance = null, getPlayerTexture = null, checkTexture = null, guiBlink = null, baseHead = null;
            Field playerMap = null, etfCache = null, player = null, originalSkin = null, hasFeatures = null, baseSkin = null;
            Constructor<?> ctor = null;
            String namespace = null;
            if (LOADED) {
                try {
                    Class<?> managerType = Class.forName("traben.entity_texture_features.features.ETFManager");
                    getInstance = optionalMethod(managerType, "getInstance");
                    playerMap = optionalField(managerType, "PLAYER_TEXTURE_MAP", false);
                    etfCache = optionalField(managerType, "ETF_TEXTURE_CACHE", false);
                    try {
                        Class<?> etfPlayerType = Class.forName("traben.entity_texture_features.features.player.ETFPlayerEntity");
                        getPlayerTexture = optionalMethod(managerType, "getPlayerTexture", etfPlayerType, Identifier.class);
                    } catch (ReflectiveOperationException | LinkageError ignored) { }

                    Class<?> textureType = Class.forName("traben.entity_texture_features.features.player.ETFPlayerTexture");
                    try {
                        ctor = textureType.getDeclaredConstructor(Identifier.class, boolean.class);
                        ctor.setAccessible(true);
                    } catch (ReflectiveOperationException | LinkageError ignored) { }
                    player = optionalField(textureType, "player", false);
                    originalSkin = optionalField(textureType, "originalSkin", true);
                    checkTexture = optionalMethod(textureType, "checkTexture", boolean.class);
                    hasFeatures = optionalField(textureType, "hasFeatures", false);
                    baseSkin = optionalField(textureType, "etfTextureOfFinalBaseSkin", false);
                    baseHead = optionalMethod(textureType, "getBaseHeadTextureIdentifierOrNullForVanilla");
                    Field nsField = optionalField(textureType, "SKIN_NAMESPACE", false);
                    if (nsField != null) {
                        try { namespace = (String) nsField.get(null); }
                        catch (ReflectiveOperationException | RuntimeException ignored) { }
                    }
                    try {
                        Class<?> baseTexType = Class.forName("traben.entity_texture_features.features.texture_handlers.ETFTexture");
                        guiBlink = optionalMethod(baseTexType, "setGUIBlink");
                    } catch (ReflectiveOperationException | LinkageError ignored) { }
                } catch (ReflectiveOperationException | LinkageError failure) {
                    SparkFixClient.LOGGER.debug("ETF reflection handle resolution fell back", failure);
                }
            }
            MANAGER_GET_INSTANCE = getInstance;
            PLAYER_TEXTURE_MAP = playerMap;
            ETF_TEXTURE_CACHE = etfCache;
            GET_PLAYER_TEXTURE_METHOD = getPlayerTexture;
            TEXTURE_CTOR = ctor;
            PLAYER_FIELD = player;
            ORIGINAL_SKIN_FIELD = originalSkin;
            CHECK_TEXTURE_METHOD = checkTexture;
            HAS_FEATURES_FIELD = hasFeatures;
            BASE_SKIN_FIELD = baseSkin;
            GUI_BLINK_METHOD = guiBlink;
            BASE_HEAD_METHOD = baseHead;
            SKIN_NAMESPACE = namespace;
            CAN_BOOTSTRAP = LOADED && MANAGER_GET_INSTANCE != null && PLAYER_TEXTURE_MAP != null
                    && TEXTURE_CTOR != null && PLAYER_FIELD != null && ORIGINAL_SKIN_FIELD != null
                    && CHECK_TEXTURE_METHOD != null;
        }

        private static Method optionalMethod(Class<?> owner, String name, Class<?>... params) {
            try { return owner.getMethod(name, params); }
            catch (ReflectiveOperationException | LinkageError ignored) { return null; }
        }

        private static Field optionalField(Class<?> owner, String name, boolean declared) {
            try {
                Field f = declared ? owner.getDeclaredField(name) : owner.getField(name);
                if (declared) f.setAccessible(true);
                return f;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                return null;
            }
        }
    }
}
