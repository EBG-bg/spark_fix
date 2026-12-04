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

    static <T> LinkedHashMap<String, T> read(CollectedPlayerStore store, Server server, String name, Class<T> type) throws IOException {
        var folders = new LinkedHashSet<>(store.archiveDirectories(server));
        Path local = store.directory(server);
        folders.remove(local); folders.add(local);
        var result = new LinkedHashMap<String, T>();
        for (Path folder : folders) result.putAll(readFile(folder.resolve(name), type));
        if (result.size() > MAX_ENTRIES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
        return result;
    }

    static synchronized <T> LinkedHashMap<String, T> readFile(Path file, Class<T> type) throws IOException {
        var result = new LinkedHashMap<String, T>();
        var key = new Key(file.toAbsolutePath().normalize(), type);
        Version version = Version.read(file);
        if (version == null) { CACHE.remove(key); return result; }
        if (version.size() > MAX_BYTES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
        Cached cached = CACHE.get(key);
        if (cached != null && cached.version().equals(version) && System.nanoTime() - cached.at() < CACHE_RECHECK) {
            cached.entries().forEach((name, value) -> result.put(name, type.cast(value)));
            RuntimeMetrics.add("collection.sidecar_cache_hits", 1);
            return result;
        }
        CACHE.remove(key);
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
        if (version.size() <= CACHE_BYTES && result.size() <= CACHE_ENTRIES) {
            CACHE.put(key, new Cached(version, System.nanoTime(), Collections.unmodifiableMap(new LinkedHashMap<>(result))));
            long bytes = 0, entries = 0;
            for (Cached value : CACHE.values()) { bytes += value.version().size(); entries += value.entries().size(); }
            while (CACHE.size() > 32 || bytes > CACHE_BYTES || entries > CACHE_ENTRIES) {
                Cached evicted = CACHE.pollFirstEntry().getValue();
                bytes -= evicted.version().size(); entries -= evicted.entries().size();
            }
        }
        return result;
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
        read(store, server, "skin-merges.json", CollectionSkinMerge.Link.class);
        read(store, server, "wishlist.json", CollectionWishlist.Rule.class);
        read(store, server, "wishlist-events.json", CollectionWishlist.Notice.class);
        read(store, server, "head-locations.json", CollectedHeadLocations.Sighting.class);
        read(store, server, CollectedSkinSources.FILE, CollectedSkinSources.Source.class);
    }
}
