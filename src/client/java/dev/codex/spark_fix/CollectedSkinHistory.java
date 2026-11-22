package dev.codex.spark_fix;

import javax.imageio.ImageIO;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.world.entity.player.PlayerModelType;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** First-seen dates live in the relative filenames and survive ordinary folder copies. */
final class CollectedSkinHistory {
    private static final Pattern PREVIEW = Pattern.compile("([0-9]{1,16})-([0-9a-f]{64})[.](head|face|stamp)[.]png");
    record Entry(long firstSeen, String hash, Preview preview, String kind, Path skin, PlayerModelType model) {
        int size() { return kind.equals("face") ? CollectedPlayerImages.FACE_SIZE : CollectedPlayerImages.HEAD_SIZE; }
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
                    if (Files.isRegularFile(current)) add(dir, kind, read(current, kind),
                            full(kind) ? store.savedHead(current, owner, kind) : null, Files.getLastModifiedTime(current).toMillis(),
                            full(kind) ? store.readSkinModel(current, owner, kind == ImageKind.SKULL_SKIN) : null);
                }
                Path stamp = archive.resolve(owner.key() + "." + ImageKind.STAMP.suffix + ".png");
                if (Files.isRegularFile(stamp)) stamps.add(stamp);
            }
            for (Path archive : store.archiveDirectories(s)) {
                Path archiveDir = archive.resolve("history").resolve(owner.key());
                if (Files.isDirectory(archiveDir)) try (var files = Files.newDirectoryStream(archiveDir, "*.png")) {
                    for (Path file : files) {
                        var m = PREVIEW.matcher(file.getFileName().toString());
                        if (!m.matches() || !Files.isRegularFile(file)) continue;
                        long date = Long.parseLong(m.group(1));
                        String kind = m.group(3), hash = m.group(2);
                        Path raw = kind.equals("head") ? archiveDir.resolve(date + "-" + hash + ".skin.png") : null;
                        PlayerModelType model = raw == null ? null : readModel(archiveDir.resolve(date + "-" + hash + ".model"));
                        Entry e = new Entry(date, hash, new Preview(file, Files.getLastModifiedTime(file).toMillis()), kind, raw, model);
                        unique.merge(kind + hash, e, (a,b) -> a.firstSeen <= b.firstSeen ? a : b);
                    }
                }
            }
        }
        // Older saves may have only a stamp for a lost skin. Show that picture without inventing a full skin.
        if (!stamps.isEmpty()) {
            var portraits = new HashSet<String>();
            for (Entry e : unique.values()) portraits.add(pixelHash(read(e.preview.path(), ImageKind.STAMP)));
            for (Path stamp : stamps) {
                String hash = pixelHash(read(stamp, ImageKind.STAMP));
                if (portraits.add(hash)) {
                    long t = Files.getLastModifiedTime(stamp).toMillis();
                    unique.put("stamp" + hash, new Entry(t, hash, new Preview(stamp, t), "stamp", null, null));
                }
            }
        }
        return unique.values().stream().sorted(Comparator.comparingLong(Entry::firstSeen).reversed().thenComparing(Entry::hash)).toList();
    }
    private static Path directory(CollectedPlayerStore store, Server server, Player player) {
        return store.directory(server).resolve("history").resolve(player.key());
    }
    private static boolean full(ImageKind kind) { return kind == ImageKind.SKIN || kind == ImageKind.SKULL_SKIN; }
    private static byte[] read(Path file, ImageKind kind) throws IOException {
        int limit = full(kind) ? CollectedPlayerImages.MAX_SKIN_PNG_BYTES : CollectedPlayerImages.MAX_PNG_BYTES;
        try (var in = Files.newInputStream(file)) {
            byte[] bytes = in.readNBytes(limit + 1);
            if (full(kind)) return CollectedPlayerImages.checkedSkin(bytes);
            return CollectedPlayerImages.checkedPreview(bytes, kind == ImageKind.STAMP && bytes.length > 23 && bytes[19] == 96 ? 96 : 8);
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
            if (model != null) CollectedPlayerStore.writeIfChanged(dir.resolve(stem + ".model"),
                    (model == PlayerModelType.SLIM ? "slim\n" : "wide\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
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
    private static String pixelHash(byte[] png) throws IOException {
        var image = ImageIO.read(new ByteArrayInputStream(png));
        if (image == null) throw new IOException("Unreadable collection image");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            int w = image.getWidth(), h = image.getHeight();
            digest.update((byte)(w >> 8)); digest.update((byte)w); digest.update((byte)(h >> 8)); digest.update((byte)h);
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                image.getRGB(0, y, w, 1, row, 0, w);
                for (int argb : row) {
                    if ((argb >>> 24) == 0) argb = 0;
                    digest.update((byte)(argb >>> 24)); digest.update((byte)(argb >>> 16));
                    digest.update((byte)(argb >>> 8)); digest.update((byte)argb);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
