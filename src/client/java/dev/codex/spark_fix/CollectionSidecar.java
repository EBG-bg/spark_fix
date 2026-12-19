// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Disk-queue only. Local decisions override linked/imported copies, including tombstones. */
final class CollectionSidecar {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_BYTES = 16 * 1024 * 1024, MAX_ENTRIES = 50_000;
    private static final int CACHE_BYTES = 8 * 1024 * 1024, CACHE_ENTRIES = 20_000;
    private static final long CACHE_RECHECK = java.util.concurrent.TimeUnit.MINUTES.toNanos(5);
    private record Key(Path path, Class<?> type) { }
    private record Version(long size, FileTime modified, FileTime created, Object identity) {
        static Version read(Path path) throws IOException {
            BasicFileAttributes a;
            try { a = Files.readAttributes(path, BasicFileAttributes.class); }
            catch (NoSuchFileException absent) { return null; }
            if (!a.isRegularFile()) throw new IOException("Not a collection metadata file: " + path.getFileName());
            return new Version(a.size(), a.lastModifiedTime(), a.creationTime(), a.fileKey());
        }
    }
    private record Cached(Version version, long at, Map<String, ?> entries) { }
    private static final LinkedHashMap<Key, Cached> CACHE = new LinkedHashMap<>(32, .75f, true);
    private CollectionSidecar() { }

    record Snapshot<T>(Map<Path, Map<String, T>> byFolder, Map<String, T> merged) { }

    static <T> Snapshot<T> snapshot(List<Path> folders, Path local, String name, Class<T> type) throws IOException {
        // Apply local records last. Keep each folder's own bindings for current image checks.
        var byFolder = new LinkedHashMap<Path, Map<String, T>>();
        for (Path folder : folders) {
            if (!folder.equals(local)) byFolder.put(folder, viewFile(folder.resolve(name), type));
        }
        byFolder.put(local, viewFile(local.resolve(name), type));
        Map<String, T> first = Map.of();
        LinkedHashMap<String, T> merged = null;
        for (var entries : byFolder.values()) {
            if (entries.isEmpty()) continue;
            if (first.isEmpty()) {
                first = entries;
                continue;
            }
            if (merged == null) merged = new LinkedHashMap<>(first);
            merged.putAll(entries);
            if (merged.size() > MAX_ENTRIES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
        }
        return new Snapshot<>(Collections.unmodifiableMap(byFolder),
                merged == null ? first : Collections.unmodifiableMap(merged));
    }

    static <T> Map<String, T> view(CollectedPlayerStore store, Server server, String name, Class<T> type) throws IOException {
        List<Path> folders = store.archiveDirectories(server);
        Path local = store.directory(server);
        if (folders.size() == 1 && folders.getFirst().equals(local)) return viewFile(local.resolve(name), type);
        return snapshot(folders, local, name, type).merged();
    }

    static <T> LinkedHashMap<String, T> read(CollectedPlayerStore store, Server server, String name, Class<T> type) throws IOException {
        return new LinkedHashMap<>(view(store, server, name, type));
    }

    static <T> LinkedHashMap<String, T> readFile(Path file, Class<T> type) throws IOException {
        return new LinkedHashMap<>(viewFile(file, type));
    }

    static synchronized <T> Map<String, T> viewFile(Path file, Class<T> type) throws IOException {
        var key = new Key(file.toAbsolutePath().normalize(), type);
        Version version = Version.read(file);
        if (version == null) { CACHE.remove(key); return Map.of(); }
        if (version.size() > MAX_BYTES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
        Cached cached = CACHE.get(key);
        if (cached != null && cached.version().equals(version) && System.nanoTime() - cached.at() < CACHE_RECHECK) {
            RuntimeMetrics.add("collection.sidecar_cache_hits", 1);
            // The cache key includes this exact class and entries are immutable after decoding.
            @SuppressWarnings("unchecked") var entries = (Map<String, T>) cached.entries();
            return entries;
        }
        CACHE.remove(key);
        var result = new LinkedHashMap<String, T>();
        try {
            var root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.get("format").getAsInt() != 1) throw new JsonParseException("Unsupported format");
            var entries = root.getAsJsonObject("entries");
            if (entries.size() > MAX_ENTRIES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
            for (var e : entries.entrySet()) {
                T value = JSON.fromJson(e.getValue(), type);
                if (e.getKey().length() > 1024 || value == null) throw new JsonParseException("Invalid record");
                result.put(e.getKey(), value);
            }
        } catch (RuntimeException invalid) { throw new IOException("Invalid collection metadata: " + file.getFileName(), invalid); }
        if (!version.equals(Version.read(file))) throw new IOException("Collection metadata changed while reading: " + file.getFileName());
        RuntimeMetrics.add("collection.sidecar_decodes", 1);
        var view = Collections.unmodifiableMap(result);
        if (version.size() <= CACHE_BYTES && result.size() <= CACHE_ENTRIES) {
            CACHE.put(key, new Cached(version, System.nanoTime(), view));
            long bytes = 0, entries = 0;
            for (Cached value : CACHE.values()) { bytes += value.version().size(); entries += value.entries().size(); }
            while (CACHE.size() > 32 || bytes > CACHE_BYTES || entries > CACHE_ENTRIES) {
                Cached evicted = CACHE.pollFirstEntry().getValue();
                bytes -= evicted.version().size(); entries -= evicted.entries().size();
            }
        }
        return view;
    }

    static synchronized void write(Path file, Map<String, ?> values) throws IOException {
        if (values.size() > MAX_ENTRIES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
        var root = new JsonObject(); root.addProperty("format", 1); root.add("entries", JSON.toJsonTree(values));
        byte[] bytes = JSON.toJson(root).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
        Path normalized = file.toAbsolutePath().normalize();
        CACHE.keySet().removeIf(key -> key.path().equals(normalized));
        CollectedPlayerStore.write(file, bytes);
    }

    static synchronized void invalidate(Path root) {
        Path normalized = root.toAbsolutePath().normalize();
        CACHE.keySet().removeIf(key -> key.path().startsWith(normalized));
    }

    static void validate(CollectedPlayerStore store, Server server) throws IOException {
        CollectionAliases.read(store, server);
        view(store, server, "skin-merges.json", CollectionSkinMerge.Link.class);
        view(store, server, "wishlist.json", CollectionWishlist.Rule.class);
        view(store, server, "wishlist-events.json", CollectionWishlist.Notice.class);
        view(store, server, "head-locations.json", CollectedHeadLocations.Sighting.class);
        view(store, server, CollectedSkinSources.FILE, CollectedSkinSources.Source.class);
    }
}
