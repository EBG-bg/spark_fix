// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.world.entity.player.PlayerModelType;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** First-seen dates live in the relative filenames and survive ordinary folder copies. */
final class CollectedSkinHistory {
    private static final Pattern PREVIEW = Pattern.compile("([0-9]{1,16})-([0-9a-f]{64})[.](head|face|stamp)[.]png");
    private static final int MAX_PIXEL_HASHES = 2048;
    private static final long HASH_RECHECK_NANOS = java.util.concurrent.TimeUnit.MINUTES.toNanos(5);
    private static final LinkedHashMap<HashKey, PixelHash> PIXEL_HASHES = new LinkedHashMap<>(128, .75f, true);
    private record HashKey(Path path, ImageKind kind) { }
    private record FileVersion(Object identity, FileTime modified, FileTime created, long size) {
        static FileVersion read(Path path) throws IOException {
            BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
            if (!attributes.isRegularFile()) throw new IOException("Not a collection image: " + path);
            return new FileVersion(attributes.fileKey(), attributes.lastModifiedTime(),
                    attributes.creationTime(), attributes.size());
        }
    }
    private record PixelHash(FileVersion version, long checkedAt, String hash) { }
    record Entry(long firstSeen, String hash, Preview preview, String kind, Path skin, PlayerModelType model, String markKey) {
        Entry(long firstSeen, String hash, Preview preview, String kind, Path skin, PlayerModelType model) {
            this(firstSeen, hash, preview, kind, skin, model, CollectedPlayerStore.skinMarkKey(kind, hash));
        }
        int size() { return kind.equals("face") ? CollectedPlayerImages.FACE_SIZE : CollectedPlayerImages.HEAD_SIZE; }
        Preview original() { return skin == null ? null : new Preview(skin, firstSeen); }
    }

    void replace(CollectedPlayerStore store, Server s, Player p, ImageKind kind, byte[] raw, byte[] head,
                 PlayerModelType model) throws IOException {
        Path current = store.existingPath(s, p, kind);
        Path dir = directory(store, s, p);
        // Archive the previous version first, including saves created before history existed.
        if (Files.isRegularFile(current)) {
            byte[] previous = read(current, kind);
            long observed = Files.getLastModifiedTime(current).toMillis();
            if (Arrays.equals(raw, previous)) {
                byte[] savedHead = full(kind) ? store.savedHead(current, p, kind) : null;
                add(dir, kind, raw, savedHead == null ? head : savedHead, observed, model);
                return;
            }
            add(dir, kind, previous, full(kind) ? store.savedHead(current, p, kind) : null, observed,
                    store.readSkinModel(current, p, kind == ImageKind.SKULL_SKIN));
        }
        add(dir, kind, raw, head, System.currentTimeMillis(), model);
    }
    List<Entry> entries(CollectedPlayerStore store, Server s, Player p, Player linked) throws IOException {
        Map<String, Entry> unique = new HashMap<>();
        List<Player> players = linked == null ? List.of(p) : List.of(p, linked);
        List<Path> stamps = new ArrayList<>();
        for (Player owner : players) {
            Path dir = directory(store, s, owner);
            for (Path archive : store.archiveDirectories(s)) {
                for (ImageKind kind : List.of(ImageKind.SKIN, ImageKind.SKULL_SKIN, ImageKind.SKULL_FACE, ImageKind.TAB)) {
                    Path current = archive.resolve(owner.key() + "." + kind.suffix + ".png");
                    if (Files.isRegularFile(current)) archiveCurrent(store, owner, dir, current, kind);
                }
                Path stamp = archive.resolve(owner.key() + "." + ImageKind.STAMP.suffix + ".png");
                if (Files.isRegularFile(stamp)) stamps.add(stamp);
            }
            for (Path archive : store.archiveDirectories(s)) {
                Path archiveDir = archive.resolve("history").resolve(owner.key());
                if (Files.isDirectory(archiveDir)) {
                    migrateLegacyModels(archiveDir);
                    try (var files = Files.newDirectoryStream(archiveDir, "*.png")) {
                        for (Path file : files) {
                            var m = PREVIEW.matcher(file.getFileName().toString());
                            if (!m.matches() || !Files.isRegularFile(file)) continue;
                            long date = Long.parseLong(m.group(1));
                            String kind = m.group(3), hash = m.group(2);
                            Path raw = kind.equals("head") ? archiveDir.resolve(date + "-" + hash + ".skin.png") : null;
                            if (raw != null && !Files.isRegularFile(raw)) raw = null;
                            PlayerModelType model = raw == null ? null : readModel(
                                    CollectedPlayerStore.existingMetaPath(archiveDir, date + "-" + hash + ".model"));
                            Entry e = new Entry(date, hash, new Preview(file, Files.getLastModifiedTime(file).toMillis()), kind, raw, model);
                            unique.merge(kind + hash, e, CollectedSkinHistory::mergeEntry);
                        }
                    }
                }
            }
        }
        // Older saves may have only a stamp for a lost skin. Show that picture without inventing a full skin.
        if (!stamps.isEmpty()) {
            var portraits = new HashSet<String>();
            for (Entry e : unique.values()) portraits.add(pixelHash(e.preview.path(), ImageKind.STAMP));
            for (Path stamp : stamps) {
                String hash = pixelHash(stamp, ImageKind.STAMP);
                if (portraits.add(hash)) {
                    long t = Files.getLastModifiedTime(stamp).toMillis();
                    unique.put("stamp" + hash, new Entry(t, hash, new Preview(stamp, t), "stamp", null, null));
                }
            }
        }
        return unique.values().stream().sorted(Comparator.comparingLong(Entry::firstSeen).reversed().thenComparing(Entry::hash)).toList();
    }
    private static Entry mergeEntry(Entry a, Entry b) {
        Entry earlier = a.firstSeen() <= b.firstSeen() ? a : b;
        Entry other = earlier == a ? b : a;
        // A copied preview-only record must not hide the full skin in another linked archive.
        Entry complete = earlier.skin() == null && other.skin() != null ? other : earlier;
        PlayerModelType model = complete.model() == null ? other.model() : complete.model();
        return new Entry(earlier.firstSeen(), earlier.hash(), complete.preview(), earlier.kind(), complete.skin(), model);
    }
    private static Path directory(CollectedPlayerStore store, Server server, Player player) {
        return store.directory(server).resolve("history").resolve(player.key());
    }
    private static boolean full(ImageKind kind) { return kind == ImageKind.SKIN || kind == ImageKind.SKULL_SKIN; }
    private static void archiveCurrent(CollectedPlayerStore store, Player owner, Path dir, Path current,
                                       ImageKind kind) throws IOException {
        boolean full = full(kind);
        String suffix = full ? ".skin.png" : ".face.png";
        String hash = pixelHash(current, kind);
        PlayerModelType model = full ? store.readSkinModel(current, owner, kind == ImageKind.SKULL_SKIN) : null;
        if (Files.isDirectory(dir)) {
            try (var existing = Files.newDirectoryStream(dir, "*-" + hash + suffix)) {
                for (Path file : existing) {
                    String name = file.getFileName().toString();
                    String stem = name.substring(0, name.length() - suffix.length());
                    if (Files.isRegularFile(file) && (!full || Files.isRegularFile(dir.resolve(stem + ".head.png")))) {
                        saveModel(dir, stem, model);
                        return;
                    }
                }
            }
        }
        // Read only when archiving or repairing a missing preview. Hash these exact bytes
        // again in add(): an external replacement must never get the previous image's name.
        add(dir, kind, read(current, kind), full ? store.savedHead(current, owner, kind) : null,
                Files.getLastModifiedTime(current).toMillis(), model);
    }
    private static byte[] read(Path file, ImageKind kind) throws IOException {
        int limit = full(kind) ? CollectedPlayerImages.MAX_SKIN_PNG_BYTES : CollectedPlayerImages.MAX_PNG_BYTES;
        try (var in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(limit + 1);
            if (full(kind)) return CollectedPlayerImages.checkedSkin(bytes);
            return CollectedPlayerImages.checkedPreview(bytes, kind == ImageKind.HEAD || kind == ImageKind.SKULL_HEAD
                    || kind == ImageKind.STAMP && bytes.length > 23 && bytes[19] == 96 ? 96 : 8);
        }
    }
    private static void add(Path dir, ImageKind kind, byte[] raw, byte[] head, long at, PlayerModelType model) throws IOException {
        boolean full = full(kind);
        if (full) CollectedPlayerImages.checkedSkin(raw); else CollectedPlayerImages.checkedPreview(raw, CollectedPlayerImages.FACE_SIZE);
        String hash = pixelHash(raw), suffix = full ? ".skin.png" : ".face.png";
        Files.createDirectories(dir);
        String stem = Math.max(0, at) + "-" + hash;
        try (var existing = Files.newDirectoryStream(dir, "*-" + hash + suffix)) {
            for (Path file : existing) {
                String name = file.getFileName().toString();
                stem = name.substring(0, name.length() - suffix.length());
                break;
            }
        }
        Path original = dir.resolve(stem + suffix);
        if (!Files.isRegularFile(original)) CollectedPlayerStore.write(original, raw);
        if (full) {
            if (!Files.isRegularFile(dir.resolve(stem + ".head.png")))
                CollectedPlayerStore.write(dir.resolve(stem + ".head.png"), head == null ? CollectedPlayerImages.head(raw) : head);
            saveModel(dir, stem, model);
        }
    }
    private static void saveModel(Path dir, String stem, PlayerModelType model) throws IOException {
        if (model != null) CollectedPlayerStore.writeMetadata(dir, stem + ".model",
                (model == PlayerModelType.SLIM ? "slim\n" : "wide\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    boolean ownsSkin(CollectedPlayerStore store, Server server, Player owner, String skinKey) throws IOException {
        if (owner == null || !isValidSkinMarkKey(skinKey)) return false;
        int colon = skinKey.indexOf(':');
        String kind = skinKey.substring(0, colon);
        String hash = skinKey.substring(colon + 1);
        String suffix = "." + kind + ".png";
        for (Path archive : store.archiveDirectories(server)) {
            if (kind.equals("stamp")) {
                Path stamp = archive.resolve(owner.key() + "." + ImageKind.STAMP.suffix + ".png");
                if (Files.isRegularFile(stamp) && hash.equals(pixelHash(stamp, ImageKind.STAMP))) return true;
                continue;
            }
            Path archiveDir = archive.resolve("history").resolve(owner.key());
            if (!Files.isDirectory(archiveDir)) continue;
            try (var matches = Files.newDirectoryStream(archiveDir, "*-" + hash + suffix)) {
                for (Path match : matches) {
                    if (PREVIEW.matcher(match.getFileName().toString()).matches() && Files.isRegularFile(match)) return true;
                }
            }
        }
        return false;
    }

    private static void migrateLegacyModels(Path archiveDir) {
        Path metaDir = archiveDir.resolve(CollectedPlayerStore.META_DIR);
        try (var models = Files.newDirectoryStream(archiveDir, "*.model")) {
            for (Path modelFile : models) {
                if (Files.isRegularFile(modelFile)) CollectedPlayerStore.moveToMetaDir(modelFile, metaDir);
            }
        } catch (IOException | DirectoryIteratorException failure) {
            SparkFixClient.LOGGER.warn("Could not tidy legacy skin history models in {}; keeping legacy files", archiveDir, failure);
        }
    }
    private static PlayerModelType readModel(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return null;
        return switch (Files.readString(file, java.nio.charset.StandardCharsets.UTF_8).trim()) {
            case "slim" -> PlayerModelType.SLIM;
            case "wide" -> PlayerModelType.WIDE;
            default -> null;
        };
    }
    static void invalidate(Path path) {
        if (!path.getFileName().toString().endsWith(".png")) return;
        Path normalized = path.toAbsolutePath().normalize();
        synchronized (PIXEL_HASHES) {
            for (ImageKind kind : ImageKind.values()) PIXEL_HASHES.remove(new HashKey(normalized, kind));
        }
    }
    static void invalidateAll() {
        synchronized (PIXEL_HASHES) { PIXEL_HASHES.clear(); }
    }
    static String pixelHash(Path path, ImageKind kind) throws IOException {
        HashKey key = new HashKey(path.toAbsolutePath().normalize(), kind);
        FileVersion before = FileVersion.read(key.path());
        long now = System.nanoTime();
        PixelHash cached;
        synchronized (PIXEL_HASHES) { cached = PIXEL_HASHES.get(key); }
        if (cached != null && cached.version().equals(before) && now - cached.checkedAt() < HASH_RECHECK_NANOS) {
            RuntimeMetrics.add("collection.pixel_hash_hits", 1);
            return cached.hash();
        }
        long started = System.nanoTime();
        boolean failed = true;
        try {
            String hash = pixelHash(read(key.path(), kind));
            if (before.equals(FileVersion.read(key.path()))) {
                synchronized (PIXEL_HASHES) {
                    PIXEL_HASHES.put(key, new PixelHash(before, now, hash));
                    while (PIXEL_HASHES.size() > MAX_PIXEL_HASHES) PIXEL_HASHES.pollFirstEntry();
                }
            }
            failed = false;
            return hash;
        } finally { RuntimeMetrics.record("collection.pixel_hash_decode", started, failed); }
    }
    static String pixelHash(byte[] png) throws IOException {
        var image = CollectedPlayerImages.decode(png);
        try { return pixelHash(image); }
        finally { image.flush(); }
    }

    static String pixelHash(BufferedImage image) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            int w = image.getWidth(), h = image.getHeight();
            digest.update((byte)(w >> 8)); digest.update((byte)w); digest.update((byte)(h >> 8)); digest.update((byte)h);
            int[] row = new int[w];
            byte[] bytes = new byte[w * 4];
            for (int y = 0; y < h; y++) {
                image.getRGB(0, y, w, 1, row, 0, w);
                int i = 0;
                for (int argb : row) {
                    if ((argb >>> 24) == 0) argb = 0;
                    bytes[i++] = (byte)(argb >>> 24);
                    bytes[i++] = (byte)(argb >>> 16);
                    bytes[i++] = (byte)(argb >>> 8);
                    bytes[i++] = (byte)argb;
                }
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
