// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.gson.GsonBuilder;
import dev.codex.spark_fix.mixin.client.ItemDiagnosticLayerAccessor;
import dev.codex.spark_fix.mixin.client.ItemDiagnosticStateAccessor;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.reloader.SimpleReloadListener;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.PreparableReloadListener.SharedState;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Bounded observation of real model resolution. No replacement pack and no changes to rendering state. */
public final class ItemTextureDiagnostics {
    public record ResourceTrace(String resource, String selectedPack, List<String> stackAsReturned) { }
    public record Sprite(String id, String atlas, int width, int height, boolean animated, boolean missing,
                         ResourceTrace directPngCandidate, ResourceTrace atlasDefinition) { }
    public record Item(String key, String item, String model, int variantHash, String context, String implementation,
                       boolean empty, int layers, List<Sprite> quadSprites, Sprite particleSample,
                       List<String> specialRenderers, boolean truncated, ResourceTrace definition, long observedAt) { }
    public record Frame(long generation, long capturedAt, List<String> packOrderAsReturned, List<Item> items) { }
    public record Difference(String key, String kind) { }
    public record Snapshot(int format, Map<String, String> versions, Frame beforeReload, Frame current,
                           List<Difference> differences, long observationFailures, RuntimeMetrics.Snapshot performance,
                           List<SettingsContract.Module> settings, String scope) { }
    private static final int MAX_ITEMS = 512, MAX_SPRITES = 64, MAX_QUADS = 4096;
    private static final long RESAMPLE_NANOS = TimeUnit.SECONDS.toNanos(2);
    private record SampleKey(net.minecraft.world.item.Item type, Identifier model, ItemDisplayContext context, int variant) {}
    private record RecentSample(SampleKey key, long nanos) {
        boolean matches(Identifier model, ItemDisplayContext context, int variant, long now) {
            return now - nanos < RESAMPLE_NANOS && key.context == context && key.variant == variant
                    && Objects.equals(key.model, model);
        }
    }
    private record SpriteKey(Identifier atlas, Identifier id) {}
    private static final LinkedHashMap<SampleKey, Item> ITEMS = new LinkedHashMap<>();
    // One fast check per item type for repeated renders. Keep neither stacks nor model data.
    private static final Map<net.minecraft.world.item.Item, RecentSample> RECENT = new IdentityHashMap<>();
    // Resource pack provenance is shared by models and variants until the next reload.
    // Retain sanitized names only. Model layers and texture observations are always sampled anew.
    private static final LinkedHashMap<Identifier, ResourceTrace> TRACES = new LinkedHashMap<>();
    private static final Pattern DRIVE_PATH = Pattern.compile(".*[A-Za-z]:[\\\\/].*");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final RandomSource SAMPLE_RANDOM = RandomSource.create(0);
    private static long generation, window, failures;
    private static int windowSamples;
    private static boolean registered;
    private static Frame before;
    private static final Map<String, Item> BEFORE_ITEMS = new HashMap<>();
    private static Map<String, String> observedVersions = Map.of();
    private static List<String> packs = List.of();
    private static CompletableFuture<Path> exporting;
    private ItemTextureDiagnostics() { }

    static synchronized void register() {
        if (registered) return;
        registered = true;
        var versions = new TreeMap<String, String>();
        for (String id : List.of("spark_fix", "minecraft", "fabricloader", "iris", "sodium", "immediatelyfast",
                "entity_texture_features", "entity_model_features", "roughlyenoughitems"))
            FabricLoader.getInstance().getModContainer(id).ifPresent(mod -> versions.put(id, mod.getMetadata().getVersion().getFriendlyString()));
        observedVersions = Map.copyOf(versions);
        TextureFaultJournal.start(FabricLoader.getInstance().getConfigDir().resolve("spark_fix/diagnostics"));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(client -> TextureFaultJournal.close());
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath("spark_fix", "item_texture_diagnostics"), new SimpleReloadListener<Frame>() {
                    @Override protected Frame prepare(SharedState state) { return frame(); }
                    @Override protected void apply(Frame previous, SharedState state) {
                        synchronized (ItemTextureDiagnostics.class) {
                            before = previous;
                            BEFORE_ITEMS.clear();
                            for (Item item : previous.items()) BEFORE_ITEMS.put(item.key(), item);
                            generation++;
                            ITEMS.clear();
                            RECENT.clear();
                            TRACES.clear();
                            packs = state.resourceManager().listPacks().map(PackResources::packId).map(ItemTextureDiagnostics::safeName).toList();
                            windowSamples = 0; window = 0;
                        }
                    }
                });
    }

    public static void observe(ItemStackRenderState state, ItemStack stack, ItemDisplayContext context) {
        if (!registered || stack.isEmpty()) return;
        var client = Minecraft.getInstance();
        if (client == null || !client.isSameThread()) return;
        synchronized (ItemTextureDiagnostics.class) {
            long now = System.nanoTime();
            if (now - window >= TimeUnit.SECONDS.toNanos(1)) { window = now; windowSamples = 0; }
            if (windowSamples >= 32) return;
            var type = stack.getItem();
            Identifier model = stack.get(DataComponents.ITEM_MODEL);
            int variant = Objects.hashCode(stack.get(DataComponents.CUSTOM_MODEL_DATA));
            RecentSample recent = RECENT.get(type);
            if (recent != null && recent.matches(model, context, variant, now)) return;
            var sampleKey = new SampleKey(type, model, context, variant);
            Item previous = ITEMS.get(sampleKey);
            if (previous != null && System.currentTimeMillis() - previous.observedAt() < TimeUnit.NANOSECONDS.toMillis(RESAMPLE_NANOS)) return;
            windowSamples++;
            long started = System.nanoTime();
            boolean failed = false;
            try {
                Identifier item = BuiltInRegistries.ITEM.getKey(type);
                ResourceManager resources = client.getResourceManager();
                var accessor = (ItemDiagnosticStateAccessor) state;
                var layers = accessor.sparkFix$layers();
                int count = accessor.sparkFix$layerCount();
                var sprites = new LinkedHashMap<SpriteKey, Sprite>();
                var special = new LinkedHashSet<String>();
                int quads = 0;
                boolean truncated = count > 128;
                for (int i = 0; i < Math.min(count, 128); i++) {
                    var layer = (ItemDiagnosticLayerAccessor) layers[i];
                    if (layer.sparkFix$specialRenderer() != null) special.add(layer.sparkFix$specialRenderer().getClass().getName());
                    for (var quad : layer.sparkFix$quads()) {
                        if (++quads > MAX_QUADS) { truncated = true; break; }
                        TextureAtlasSprite sprite = quad.materialInfo().sprite();
                        var spriteKey = new SpriteKey(sprite.atlasLocation(), sprite.contents().name());
                        if (sprites.containsKey(spriteKey)) continue;
                        if (sprites.size() >= MAX_SPRITES) { truncated = true; continue; }
                        sprites.put(spriteKey, sprite(sprite, resources));
                    }
                    if (quads > MAX_QUADS) break;
                }
                var particle = state.isEmpty() ? null : state.pickParticleMaterial(SAMPLE_RANDOM);
                Sprite particleSample = null;
                if (particle != null) {
                    var image = particle.sprite();
                    particleSample = sprites.get(new SpriteKey(image.atlasLocation(), image.contents().name()));
                    if (particleSample == null) particleSample = sprite(image, resources);
                }
                String key = item + "|" + model + "|" + context.getSerializedName() + "|" + variant;
                String implementation = model == null ? null : client.getModelManager().getItemModel(model).getClass().getName();
                Item observed = new Item(key, item.toString(), model == null ? null : model.toString(), variant,
                        context.getSerializedName(), implementation, state.isEmpty(), count, List.copyOf(sprites.values()),
                        particleSample, List.copyOf(special), truncated,
                        model == null ? null : trace(resources, Identifier.fromNamespaceAndPath(model.getNamespace(), "items/" + model.getPath() + ".json")),
                        System.currentTimeMillis());
                ITEMS.putLast(sampleKey, observed);
                RECENT.put(type, new RecentSample(sampleKey, now));
                if (ITEMS.size() > MAX_ITEMS) RECENT.remove(ITEMS.pollFirstEntry().getKey().type());
                TextureFaultJournal.observe(observed, BEFORE_ITEMS.get(key), generation,
                        before == null ? List.of() : before.packOrderAsReturned(), packs, observedVersions);
            } catch (RuntimeException failure) {
                failed = true;
                if (failures++ == 0) SparkFixClient.LOGGER.warn("Item texture observation failed; renderer left untouched", failure);
            } finally { RuntimeMetrics.record("render.item_diagnostic", started, failed); }
        }
    }

    private static Sprite sprite(TextureAtlasSprite sprite, ResourceManager resources) {
        Identifier id = sprite.contents().name(), atlas = sprite.atlasLocation();
        String atlasPath = atlas.getPath();
        ResourceTrace declaration = atlasPath.startsWith("textures/atlas/") && atlasPath.endsWith(".png")
                ? trace(resources, Identifier.fromNamespaceAndPath(atlas.getNamespace(),
                "atlases/" + atlasPath.substring("textures/atlas/".length(), atlasPath.length() - 4) + ".json")) : null;
        return new Sprite(id.toString(), atlas.toString(), sprite.contents().width(), sprite.contents().height(),
                sprite.isAnimated(), id.getNamespace().equals("minecraft") && id.getPath().equals("missingno"),
                trace(resources, Identifier.fromNamespaceAndPath(id.getNamespace(), "textures/" + id.getPath() + ".png")), declaration);
    }
    private static ResourceTrace trace(ResourceManager resources, Identifier id) {
        ResourceTrace cached = TRACES.get(id);
        if (cached != null) return cached;
        ResourceTrace trace = new ResourceTrace(id.toString(), resources.getResource(id).map(Resource::sourcePackId).map(ItemTextureDiagnostics::safeName).orElse(null),
                resources.getResourceStack(id).stream().map(Resource::sourcePackId).map(ItemTextureDiagnostics::safeName).toList());
        if (TRACES.size() >= MAX_ITEMS) TRACES.pollFirstEntry();
        TRACES.put(id, trace);
        return trace;
    }
    private static String safeName(String name) {
        if (name.contains("://") || DRIVE_PATH.matcher(name).matches()) return "<private-path>";
        String clean = CONTROL.matcher(name).replaceAll("");
        return clean.substring(0, Math.min(clean.length(), 256));
    }
    private static synchronized Frame frame() {
        return new Frame(generation, System.currentTimeMillis(), packs, List.copyOf(ITEMS.values()));
    }
    public static synchronized Snapshot snapshot() {
        var differences = new ArrayList<Difference>();
        if (before != null && !before.items().isEmpty()) {
            var byKey = HashMap.<String, Item>newHashMap(ITEMS.size());
            for (Item item : ITEMS.values()) byKey.put(item.key(), item);
            for (Item old : before.items()) {
                Item current = byKey.get(old.key());
                if (current == null) differences.add(new Difference(old.key(), "NOT_REOBSERVED"));
                else if (old.empty() != current.empty() || old.layers() != current.layers()
                        || !Objects.equals(old.implementation(), current.implementation())
                        || !old.quadSprites().equals(current.quadSprites()) || !Objects.equals(old.definition(), current.definition())
                        || !old.specialRenderers().equals(current.specialRenderers()))
                    differences.add(new Difference(old.key(), "RESOLUTION_CHANGED"));
            }
        }
        return new Snapshot(1, observedVersions, before, frame(), List.copyOf(differences), failures,
                RuntimeMetrics.snapshot(), SettingsContract.modules(),
                "Observed model layers and quad sprites; particle is one sample. Special-renderer textures and final GPU output are not verified. Direct PNG paths are candidates; atlas sources can remap them.");
    }
    static synchronized String summary() {
        long missing = ITEMS.values().stream().filter(item -> item.quadSprites().stream().anyMatch(Sprite::missing)).count();
        return "texture observations: generation=" + generation + ", items=" + ITEMS.size() + ", missing-sprite=" + missing
                + ", empty=" + ITEMS.values().stream().filter(Item::empty).count() + ", failures=" + failures;
    }
    public static synchronized CompletableFuture<Path> export(Path destination) {
        if (exporting != null && !exporting.isDone()) return CompletableFuture.failedFuture(new IllegalStateException("DIAGNOSTIC_EXPORT_RUNNING"));
        Snapshot snapshot = snapshot();
        long request = BackendOperations.begin("diagnostic.export");
        exporting = CompletableFuture.supplyAsync(() -> {
            Path temporary = null;
            try {
                Path target = destination.toAbsolutePath().normalize();
                Files.createDirectories(target.getParent());
                temporary = Files.createTempFile(target.getParent(), ".texture-diagnostic-", ".tmp");
                Files.writeString(temporary, new GsonBuilder().setPrettyPrinting().create().toJson(snapshot), StandardCharsets.UTF_8);
                Files.move(temporary, target);
                return target;
            } catch (IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
            finally {
                if (temporary != null) try { Files.deleteIfExists(temporary); }
                catch (IOException cleanup) { SparkFixClient.LOGGER.warn("Could not remove temporary texture diagnostic", cleanup); }
            }
        }, Util.ioPool());
        exporting.whenComplete((path, failure) -> BackendOperations.finish("diagnostic.export", request, false, failure));
        return exporting.copy();
    }
}
