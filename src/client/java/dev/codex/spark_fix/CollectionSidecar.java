// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import dev.codex.spark_fix.CollectedPlayerStore.Server;
import static dev.codex.spark_fix.MetadataFiles.viewFile;

/** Disk-queue only. Local decisions override linked/imported copies, including tombstones. */
final class CollectionSidecar {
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
            if (merged.size() > MetadataFiles.MAX_ENTRIES) throw new CollectionOperationException("COLLECTION_METADATA_LIMIT");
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

    static void write(Path file, Map<String, ?> values) throws IOException {
        MetadataFiles.write(file, values);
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
