// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A fresh directory index for one player-list snapshot or integrity scan. */
final class CollectedFileIndex {
    private final Map<Path, BasicFileAttributes> files = new HashMap<>();
    private final Set<Path> directories = new HashSet<>();
    private long reads;

    CollectedFileIndex(List<Path> folders) throws IOException {
        for (Path folder : folders) {
            index(folder);
            index(folder.resolve(CollectedPlayerStore.META_DIR));
        }
    }

    private void index(Path folder) throws IOException {
        if (!directories.add(folder)) return;
        try (var entries = Files.newDirectoryStream(folder)) {
            for (Path path : entries) {
                String name = path.getFileName().toString();
                if (!imageFile(name)) continue;
                BasicFileAttributes attributes = read(path);
                if (attributes != null) files.put(path, attributes);
                reads++;
            }
        } catch (NoSuchFileException missing) {
            // Archives may legitimately have no metadata folder yet.
        } catch (IOException failure) {
            directories.remove(folder);
            SparkFixClient.LOGGER.warn("Could not index collected image directory {}; checking requested files individually", folder, failure);
        }
    }

    BasicFileAttributes attributes(Path path) throws IOException {
        if (directories.contains(path.getParent()) && imageFile(path.getFileName().toString())) return files.get(path);
        if (files.containsKey(path)) return files.get(path);
        BasicFileAttributes attributes = read(path);
        files.put(path, attributes);
        reads++;
        return attributes;
    }

    private static boolean imageFile(String name) {
        return name.regionMatches(true, name.length() - 4, ".png", 0, 4)
                || name.regionMatches(true, name.length() - 9, ".checksum", 0, 9);
    }

    long reads() { return reads; }

    static BasicFileAttributes read(Path path) throws IOException {
        try { return Files.readAttributes(path, BasicFileAttributes.class); }
        catch (NoSuchFileException missing) { return null; }
    }
}
