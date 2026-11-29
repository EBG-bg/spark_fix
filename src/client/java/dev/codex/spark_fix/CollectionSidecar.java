package dev.codex.spark_fix;

import com.google.gson.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Disk-queue only. Local decisions override linked/imported copies, including tombstones. */
final class CollectionSidecar {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_BYTES = 16 * 1024 * 1024, MAX_ENTRIES = 50_000;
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

    static <T> LinkedHashMap<String, T> readFile(Path file, Class<T> type) throws IOException {
        var result = new LinkedHashMap<String, T>();
        if (Files.notExists(file)) return result;
        if (Files.size(file) > MAX_BYTES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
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
        return result;
    }

    static void write(Path file, Map<String, ?> values) throws IOException {
        if (values.size() > MAX_ENTRIES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
        var root = new JsonObject(); root.addProperty("format", 1); root.add("entries", JSON.toJsonTree(values));
        byte[] bytes = JSON.toJson(root).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
        CollectedPlayerStore.write(file, bytes);
    }

    static void validate(CollectedPlayerStore store, Server server) throws IOException {
        read(store, server, "skin-merges.json", CollectionSkinMerge.Link.class);
        read(store, server, "wishlist.json", CollectionWishlist.Rule.class);
        read(store, server, "wishlist-events.json", CollectionWishlist.Notice.class);
        read(store, server, "head-locations.json", CollectedHeadLocations.Sighting.class);
        read(store, server, CollectedSkinSources.FILE, CollectedSkinSources.Source.class);
    }
}
