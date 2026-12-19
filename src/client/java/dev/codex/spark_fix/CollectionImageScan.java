// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Inventory for one inspection. Current images belong to a folder, historical images to a pixel hash. */
final class CollectionImageScan {
    private static final Pattern HISTORY = Pattern.compile("([0-9]{1,16})-([0-9a-f]{64})[.](skin|head|face|stamp)[.]png");
    private static final Pattern SIGNATURE = Pattern.compile("[0-9]+:[0-9a-f]{64}");
    private static final List<ImageKind> PORTRAITS = List.of(ImageKind.TAB, ImageKind.SKULL_FACE, ImageKind.STAMP);

    record Marker(Path path, List<String> lines) {
        String expectedHash() {
            if (lines == null || lines.size() != 3 || !"v2".equals(lines.getFirst())) return null;
            String signature = lines.get(1);
            return SIGNATURE.matcher(signature).matches() ? signature.substring(signature.indexOf(':') + 1) : null;
        }

        boolean matches(String original, String preview) {
            if (lines == null) return true;
            if (lines.size() != 3) return false;
            return "v1".equals(lines.getFirst()) || "v2".equals(lines.getFirst())
                    && lines.get(1).equals(original) && lines.get(2).equals(preview);
        }
    }

    record Bundle(String owner, Path raw, Path head, Marker marker, String expected, String url) {
        Path markerPath() { return marker == null ? null : marker.path(); }
    }
    record Portrait(String owner, Path path, ImageKind kind) { }

    final List<Bundle> bundles = new ArrayList<>();
    final List<Portrait> portraits = new ArrayList<>();
    int size() { return 2 * bundles.size() + portraits.size(); }

    CollectionImageScan(CollectedPlayerStore store, Server server, List<Player> players) throws IOException {
        List<Path> folders = store.archiveDirectories(server);
        var sources = CollectionSidecar.snapshot(folders, store.directory(server), CollectedSkinSources.FILE,
                CollectedSkinSources.Source.class);
        var files = new CollectedFileIndex(folders);
        for (Path folder : folders) {
            var current = sources.byFolder().get(folder);
            Path history = folder.resolve("history");
            boolean hasHistory = Files.isDirectory(history);
            for (Player player : players) {
                String key = player.key();
                current(files, folder, key, false, current.get(CollectedSkinSources.currentKey(key, false)));
                current(files, folder, key, true, current.get(CollectedSkinSources.currentKey(key, true)));
                for (ImageKind kind : PORTRAITS) {
                    Path path = folder.resolve(key + "." + kind.suffix + ".png");
                    if (files.attributes(path) != null) portraits.add(new Portrait(key, path, kind));
                }
                if (hasHistory) history(history.resolve(key), key, sources.merged());
                checkLimit();
            }
        }
    }

    private void checkLimit() throws IOException {
        if (size() > CollectionFiles.MAX_FILES) throw new CollectionOperationException("INTEGRITY_TOO_LARGE");
    }

    private void current(CollectedFileIndex files, Path folder, String key, boolean skull,
                         CollectedSkinSources.Source source) throws IOException {
        String prefix = key + (skull ? ".skull." : ".");
        Path raw = folder.resolve(prefix + "skin.png"), head = folder.resolve(prefix + "head.png");
        String name = key + (skull ? ".skull.checksum" : ".skin.checksum");
        Path nested = metaPath(folder, name), legacy = folder.resolve(name);
        var nestedAttributes = files.attributes(nested);
        var legacyAttributes = files.attributes(legacy);
        boolean old = preferLegacy(nestedAttributes, legacyAttributes);
        Path path = old ? legacy : nested;
        var attributes = old ? legacyAttributes : nestedAttributes;
        if (source == null && attributes == null && files.attributes(raw) == null && files.attributes(head) == null) return;

        List<String> lines = null;
        if (attributes != null) {
            lines = attributes.isRegularFile() && attributes.size() <= 512 ? Files.readAllLines(path) : List.of();
        }
        var marker = new Marker(path, lines);
        String hash = marker.expectedHash();
        boolean bound = source != null && (hash == null || hash.equals(source.byteHash()));
        String expected = bound ? "p:" + source.pixelHash() : hash == null ? null : "b:" + hash;
        bundles.add(new Bundle(key, raw, head, marker, expected, bound ? source.url() : null));
    }

    private void history(Path folder, String key, Map<String, CollectedSkinSources.Source> sources) throws IOException {
        if (!Files.isDirectory(folder)) return;
        var seen = new HashSet<String>();
        try (var files = Files.newDirectoryStream(folder, "*.png")) {
            for (Path path : files) {
                var match = HISTORY.matcher(path.getFileName().toString());
                if (!match.matches()) continue;
                String type = match.group(3);
                if ("skin".equals(type) || "head".equals(type)) {
                    String hash = match.group(2), stem = match.group(1) + "-" + hash;
                    if (!seen.add(stem)) continue;
                    var source = sources.get("hash/" + key + "/" + hash);
                    String url = source != null && hash.equals(source.pixelHash()) ? source.url() : null;
                    bundles.add(new Bundle(key, folder.resolve(stem + ".skin.png"), folder.resolve(stem + ".head.png"),
                            null, "p:" + hash, url));
                } else {
                    portraits.add(new Portrait(key, path, "face".equals(type) ? ImageKind.TAB : ImageKind.STAMP));
                }
                checkLimit();
            }
        }
    }
}
