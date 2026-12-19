// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.world.entity.player.PlayerModelType;

/** One local index and a small set of PNGs per server. The collector owns all writes. */
final class CollectedPlayerStore {
    static final int MAX_TAB_NAME = CollectedDisplayText.LIMIT;
    static final int SERVER_ICON_SIZE = 64;
    static final int MAX_STAMP_NOTE = 320;
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String CATALOG = "players.json";
    private static final String SERVER_ICON = "server-icon.png";
    static final String META_DIR = "meta";
    private final Path root;
    private final CollectedServerIndex index;
    private final CollectedSkinHistory history = new CollectedSkinHistory();
    private final LinkedHashMap<String, Catalog> loaded = new LinkedHashMap<>(8, 0.75f, true);
    private final Map<String, Map<Path, FileStamp>> catalogFiles = new HashMap<>();
    private final ThreadLocal<CollectedFileIndex> fileIndex = new ThreadLocal<>();
    private final LinkedHashMap<String, HistoryCache> histories = new LinkedHashMap<>(16, 0.75f, true);
    private record HistoryCache(long expiresAt, List<CollectedSkinHistory.Entry> entries) { }
    private final Map<Path, BundleCheck> verifiedBundles = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Set<Path> migratedMetadataDirs = java.util.concurrent.ConcurrentHashMap.newKeySet();

    CollectedPlayerStore(Path root) { this.root = root; this.index = new CollectedServerIndex(root); }

    enum Source { HEAD, STATUS, TAB }
    // CLEARED is a persisted decision, so older linked archives cannot restore a cancelled mark.
    enum SkinMark { STAMPED, IGNORED, CLEARED }
    enum ImageKind {
        SKIN("skin"), HEAD("head"), TAB("tab"),
        SKULL_SKIN("skull.skin"), SKULL_HEAD("skull.head"), SKULL_FACE("skull.face"), STAMP("stamp");
        final String suffix;

        ImageKind(String suffix) { this.suffix = suffix; }
    }

    enum SkullPreview { NONE, FACE, HEAD }

    record Server(String key, String address, String name) {
        Server {
            if (key == null || key.isBlank() || address == null || address.isBlank() || name == null) {
                throw new IllegalArgumentException("Invalid collected server identity");
            }
        }

        String folderName() {
            String prefix = key.replaceAll("[^a-z0-9-]+", "-");
            return prefix.substring(0, Math.min(prefix.length(), 40)) + "-" + hash(key).substring(0, 16);
        }
    }

    record Stamp(long atMillis, String note, String photo, boolean hasPortrait) {
        Stamp {
            if (atMillis < 0 || (note != null && (note.length() > MAX_STAMP_NOTE || note.codePoints().anyMatch(Character::isISOControl)))
                    || (photo != null && !screenshotName(photo))) throw new IllegalArgumentException("Invalid collection stamp");
        }

        Stamp withDetails(String note, String photo) { return new Stamp(atMillis, note, photo, hasPortrait); }
    }

    static boolean screenshotName(String name) {
        return name != null && name.length() <= 255 && name.toLowerCase(Locale.ROOT).endsWith(".png")
                && name.length() > 4 && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf(':') < 0
                && name.codePoints().noneMatch(Character::isISOControl);
    }

    static String skinMarkKey(String kind, String hash) {
        String key = kind + ":" + hash;
        if (!isValidSkinMarkKey(key)) {
            throw new IllegalArgumentException("Invalid skin mark key");
        }
        return key;
    }

    static boolean isValidSkinMarkKey(String key) {
        if (key == null) return false;
        if (key.startsWith("head:") || key.startsWith("face:")) return validHash(key, 5);
        return key.startsWith("stamp:") && validHash(key, 6);
    }

    static boolean validHash(String value, int start) {
        if (value == null || value.length() != start + 64) return false;
        for (int i = start; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    private static Map<String, SkinMark> normalizeSkinMarks(Map<String, SkinMark> marks) {
        if (marks == null || marks.isEmpty()) return null;
        var cleaned = new LinkedHashMap<String, SkinMark>();
        for (var entry : marks.entrySet()) {
            if (isValidSkinMarkKey(entry.getKey()) && entry.getValue() != null) {
                cleaned.put(entry.getKey(), entry.getValue());
            }
        }
        return cleaned.isEmpty() ? null : java.util.Collections.unmodifiableMap(cleaned);
    }

    record Player(String key, UUID uuid, String name, Source source, String tabName, boolean stamped, CollectedDisplayText tabStyle,
                  boolean ignored, Stamp stamp, String headLink, boolean separate, boolean containerFound,
                  Map<String, SkinMark> skinMarks) {
        Player {
            if (name == null || (name.isBlank() && (uuid == null || !name.isEmpty() || source != Source.HEAD))
                    || name.length() > 128 || source == null || !keyFor(uuid, name).equals(key)) {
                throw new IllegalArgumentException("Invalid collected player identity");
            }
            if (tabName != null && (tabName.isBlank() || tabName.length() > MAX_TAB_NAME)) {
                throw new IllegalArgumentException("Invalid collected TAB name");
            }
            if (headLink != null && (uuid != null || source != Source.HEAD)) throw new IllegalArgumentException("Invalid collection head link");
            skinMarks = normalizeSkinMarks(skinMarks);
        }

        Player(String key, UUID uuid, String name, Source source, String tabName, boolean stamped, CollectedDisplayText tabStyle,
               boolean ignored, Stamp stamp, String headLink, boolean separate, boolean containerFound) {
            this(key, uuid, name, source, tabName, stamped, tabStyle, ignored, stamp, headLink, separate, containerFound, null);
        }

        static Player of(UUID id, String name, Source source, CollectedDisplayText display) {
            if (id != null && id.getMostSignificantBits() == 0 && id.getLeastSignificantBits() == 0) id = null;
            String tabName = display == null ? null : display.plain();
            return new Player(keyFor(id, name), id, name, source, name.equals(tabName) ? null : tabName,
                    false, display != null && display.styled() ? display : null, false, null, null, false, false, null);
        }

        Player observe(Player observation) {
            return observe(observation.name, observation.source, observation.tabName, observation.tabStyle);
        }

        Player observe(String nextName, Source nextSource, CollectedDisplayText display) {
            String plain = display == null ? null : display.plain();
            return observe(nextName, nextSource, nextName.equals(plain) ? null : plain,
                    display != null && display.styled() ? display : null);
        }

        private Player observe(String nextName, Source nextSource, String label, CollectedDisplayText style) {
            if (source.ordinal() > nextSource.ordinal() || nextName.isEmpty()) return this;
            if (source == Source.HEAD && nextSource == Source.HEAD && !name.isEmpty()) return this;
            // A plain TAB update before team data arrives must preserve a known nickname.
            if (label == null && style == null) {
                label = tabName;
                if (tabName != null || name.equals(nextName)) style = tabStyle;
            }
            if (source == nextSource && name.equals(nextName) && Objects.equals(tabName, label)
                    && Objects.equals(tabStyle, style)) return this;
            return new Player(key, uuid, nextName, nextSource, label, stamped, style, ignored, stamp, headLink,
                    separate, containerFound, skinMarks);
        }

        Player withStamp(boolean value, Stamp record) {
            return new Player(key, uuid, name, source, tabName, value, tabStyle, ignored, record, headLink, separate, containerFound, skinMarks);
        }

        Player withIgnored(boolean value) {
            return new Player(key, uuid, name, source, tabName, stamped, tabStyle, value, stamp, headLink, separate, containerFound, skinMarks);
        }

        Player withHeadLink(String value) {
            return new Player(key, uuid, name, source, tabName, stamped, tabStyle, ignored, stamp, value, value == null, containerFound, skinMarks);
        }

        Player foundInContainer() {
            return new Player(key, uuid, name, source, tabName, stamped, tabStyle, ignored, stamp, headLink, separate, true, skinMarks);
        }

        SkinMark skinMark(String skinKey) {
            SkinMark mark = skinMarks == null || skinKey == null ? null : skinMarks.get(skinKey);
            return mark == SkinMark.CLEARED ? null : mark;
        }

        Player withSkinMark(String skinKey, SkinMark mark) {
            if (!isValidSkinMarkKey(skinKey)) throw new IllegalArgumentException("Invalid skin mark key");
            var next = new LinkedHashMap<String, SkinMark>();
            if (skinMarks != null) next.putAll(skinMarks);
            next.put(skinKey, mark == null ? SkinMark.CLEARED : mark);
            return new Player(key, uuid, name, source, tabName, stamped, tabStyle, ignored, stamp, headLink, separate, containerFound, next);
        }

        Player withSkinMarks(Map<String, SkinMark> marks) {
            return new Player(key, uuid, name, source, tabName, stamped, tabStyle, ignored, stamp, headLink, separate, containerFound, marks);
        }

        static String keyFor(UUID uuid, String name) {
            return uuid == null ? "name-" + hash(name.toLowerCase(Locale.ROOT)).substring(0, 24) : uuid.toString();
        }
    }

    record Preview(Path path, long modifiedMillis) { }
    record StoredSkin(byte[] png, PlayerModelType model) { }
    record View(Player player, Preview head, Preview tab, Preview skin, Preview skullHead, Preview skullFace,
                Preview skullSkin, boolean deleted, Preview stampPortrait, Player headOwner,
                CollectionAliases.Names names, String searchText) {
        View(Player player, Preview head, Preview tab, Preview skin, Preview skullHead, Preview skullFace,
             Preview skullSkin, boolean deleted, Preview stampPortrait, Player headOwner) {
            this(player, head, tab, skin, skullHead, skullFace, skullSkin, deleted, stampPortrait, headOwner,
                    CollectionAliases.EMPTY, CollectionAliases.searchText(player, headOwner, CollectionAliases.EMPTY));
        }
        String displayName() { return names.displayName(player); }
    }
    record ServerView(Server server, CollectedDisplayText motd, Preview icon, int stamped, int total) { }
    record Snapshot(ServerView server, List<View> players) { }
    private record Catalog(Server server, Map<String, Player> players, CollectedDisplayText motd, Map<String, Boolean> deleted) {
        Catalog {
            if (deleted != null && (players == null || deleted.values().stream().anyMatch(value -> !Boolean.TRUE.equals(value))
                    || !players.keySet().containsAll(deleted.keySet()))) throw new IllegalArgumentException("Invalid collection recycle bin");
        }
        boolean isDeleted(String key) { return deleted != null && deleted.containsKey(key); }
    }
    private record CatalogFile(Catalog catalog, long modified) { }
    private record ImageBundle(Path skin, Path head, long modified) { }
    private record FileStamp(long size, FileTime modified, Object fileKey) {
        static FileStamp of(Path path) throws IOException {
            var attributes = Files.readAttributes(path, BasicFileAttributes.class);
            return new FileStamp(attributes.size(), attributes.lastModifiedTime(), attributes.fileKey());
        }
    }
    private record BundleCheck(FileStamp marker, FileStamp skin, FileStamp head, boolean valid) { }

    Path directory(Server server) { return index.directory(server); }
    List<Path> archiveDirectories(Server server) throws IOException { index.load(); return index.directories(server); }
    Path existingPath(Server server, Player player, ImageKind kind) throws IOException {
        index.load();
        Path newest = path(server, player, kind);
        long modified = Long.MIN_VALUE;
        String filename = player.key() + "." + kind.suffix + ".png";
        for (Path folder : archiveDirectories(server)) {
            Path candidate = folder.resolve(filename);
            BasicFileAttributes attributes = imageAttributes(candidate);
            if (attributes == null || !attributes.isRegularFile()) continue;
            long candidateModified = attributes.lastModifiedTime().toMillis();
            if (candidateModified > modified) {
                newest = candidate;
                modified = candidateModified;
            }
        }
        return newest;
    }
    static Path metaPath(Path folder, String filename) {
        return folder.resolve(META_DIR).resolve(filename);
    }

    static Path existingMetaPath(Path folder, String filename) throws IOException {
        Path nested = metaPath(folder, filename);
        Path legacy = folder.resolve(filename);
        if (!Files.isRegularFile(legacy)) return nested;
        if (!Files.isRegularFile(nested)) return legacy;
        return Files.getLastModifiedTime(legacy).compareTo(Files.getLastModifiedTime(nested)) > 0 ? legacy : nested;
    }

    private synchronized void migrateLegacyMetadata(Path folder) {
        if (folder == null || migratedMetadataDirs.contains(folder) || !Files.isDirectory(folder)) return;
        Path metaDir = folder.resolve(META_DIR);
        boolean complete = true;
        try (var stream = Files.newDirectoryStream(folder)) {
            for (Path entry : stream) {
                if (!Files.isRegularFile(entry)) continue;
                String name = entry.getFileName().toString();
                if (!name.endsWith(".skin-model") && !name.endsWith(".skull-model")
                        && !name.endsWith(".skin.checksum") && !name.endsWith(".skull.checksum")) continue;
                if (!moveToMetaDir(entry, metaDir)) complete = false;
            }
        } catch (IOException | java.nio.file.DirectoryIteratorException failure) {
            complete = false;
            SparkFixClient.LOGGER.warn("Could not tidy legacy collection metadata in {}; keeping legacy files", folder, failure);
        }
        Path historyRoot = folder.resolve("history");
        if (Files.isDirectory(historyRoot)) {
            try (var playerDirs = Files.newDirectoryStream(historyRoot)) {
                for (Path playerDir : playerDirs) {
                    if (!Files.isDirectory(playerDir)) continue;
                    Path historyMeta = playerDir.resolve(META_DIR);
                    try (var models = Files.newDirectoryStream(playerDir, "*.model")) {
                        for (Path modelFile : models) {
                            if (Files.isRegularFile(modelFile) && !moveToMetaDir(modelFile, historyMeta)) complete = false;
                        }
                    } catch (IOException | java.nio.file.DirectoryIteratorException failure) {
                        complete = false;
                        SparkFixClient.LOGGER.warn("Could not tidy legacy history models in {}; keeping legacy files", playerDir, failure);
                    }
                }
            } catch (IOException | java.nio.file.DirectoryIteratorException failure) {
                complete = false;
                SparkFixClient.LOGGER.warn("Could not scan history directory {}", historyRoot, failure);
            }
        }
        if (complete) migratedMetadataDirs.add(folder);
    }

    static boolean moveToMetaDir(Path legacyFile, Path metaDir) {
        try {
            // Moving a relative symlink would change its target. Keep it readable in place.
            if (Files.isSymbolicLink(legacyFile)) return true;
            Files.createDirectories(metaDir);
            Path target = metaDir.resolve(legacyFile.getFileName());
            if (Files.isRegularFile(target)) {
                if (Files.isSameFile(legacyFile, target)) return true;
                if (Files.mismatch(legacyFile, target) == -1) Files.deleteIfExists(legacyFile);
                else SparkFixClient.LOGGER.warn("Keeping conflicting collection metadata files {} and {}", legacyFile, target);
            } else {
                // Keep the source until the copy is verified; never request replacement.
                // ATOMIC_MOVE may overwrite an existing target depending on the provider.
                Files.copy(legacyFile, target, StandardCopyOption.COPY_ATTRIBUTES);
                if (Files.mismatch(legacyFile, target) != -1) throw new IOException("Metadata changed while copying: " + legacyFile);
                Files.delete(legacyFile);
            }
            return true;
        } catch (IOException failure) {
            SparkFixClient.LOGGER.warn("Could not move legacy metadata file {} to {}; keeping it for retry", legacyFile, metaDir, failure);
            return false;
        }
    }

    static void writeMetadata(Path folder, String filename, byte[] bytes) throws IOException {
        writeIfChanged(metaPath(folder, filename), bytes);
        try {
            Files.deleteIfExists(folder.resolve(filename));
        } catch (IOException failure) {
            // Cleanup is optional; it must not prevent committing the image bundle checksum.
            SparkFixClient.LOGGER.warn("Saved collection metadata but could not remove legacy file {}", folder.resolve(filename), failure);
        }
    }

    private synchronized ImageBundle imageBundle(Server server, Player player, ImageKind skinKind, ImageKind headKind,
                                    String markerName) throws IOException {
        ImageBundle newest = null;
        for (Path folder : archiveDirectories(server)) {
            Path skin = folder.resolve(player.key() + "." + skinKind.suffix + ".png");
            Path head = folder.resolve(player.key() + "." + headKind.suffix + ".png");
            BasicFileAttributes rawAttributes = imageAttributes(skin), headAttributes = imageAttributes(head);
            if (rawAttributes == null || !rawAttributes.isRegularFile() || headAttributes == null || !headAttributes.isRegularFile()) continue;
            if (!bundleMetadataMatches(folder, player.key() + markerName, skin, head)) continue;
            long modified = Math.max(rawAttributes.lastModifiedTime().toMillis(), headAttributes.lastModifiedTime().toMillis());
            if (newest == null || modified > newest.modified()) newest = new ImageBundle(skin, head, modified);
        }
        return newest;
    }
    private boolean bundleMetadataMatches(Path folder, String filename, Path skin, Path head) throws IOException {
        Path nested = metaPath(folder, filename), legacy = folder.resolve(filename);
        BasicFileAttributes nestedAttributes = imageAttributes(nested), legacyAttributes = imageAttributes(legacy);
        boolean useLegacy = preferLegacy(nestedAttributes, legacyAttributes);
        Path marker = useLegacy ? legacy : nested;
        BasicFileAttributes attributes = useLegacy ? legacyAttributes : nestedAttributes;
        if (attributes == null || !attributes.isRegularFile() || bundleMarkerMatches(marker, skin, head)) return true;
        // A copied legacy archive can coexist with stale metadata in meta/. Validate both
        // against the actual PNGs instead of hiding a valid skin because one marker is old.
        Path alternative = marker.equals(nested) ? folder.resolve(filename) : nested;
        BasicFileAttributes alternativeAttributes = imageAttributes(alternative);
        return alternativeAttributes != null && alternativeAttributes.isRegularFile() && bundleMarkerMatches(alternative, skin, head);
    }
    static boolean preferLegacy(BasicFileAttributes nested, BasicFileAttributes legacy) {
        return legacy != null && legacy.isRegularFile() && (nested == null || !nested.isRegularFile()
                || legacy.lastModifiedTime().compareTo(nested.lastModifiedTime()) > 0);
    }

    private boolean bundleMarkerMatches(Path marker, Path skin, Path head) throws IOException {
        FileStamp mark = imageStamp(marker), raw = imageStamp(skin), preview = imageStamp(head);
        BundleCheck cached = verifiedBundles.get(marker);
        if (cached != null && cached.marker().equals(mark) && cached.skin().equals(raw) && cached.head().equals(preview))
            return cached.valid();
        boolean valid = false;
        if (mark.size() <= 512 && raw.size() <= CollectedPlayerImages.MAX_SKIN_PNG_BYTES
                && preview.size() <= CollectedPlayerImages.MAX_PNG_BYTES) {
            var lines = Files.readAllLines(marker, StandardCharsets.UTF_8);
            if (lines.size() == 3) {
                if (lines.getFirst().equals("v2")) {
                    valid = lines.get(1).equals(fileSignature(skin)) && lines.get(2).equals(fileSignature(head));
                } else if (lines.getFirst().equals("v1") && lines.get(1).startsWith(raw.size() + ":")
                        && lines.get(2).startsWith(preview.size() + ":")) {
                    valid = lines.get(1).equals(raw.size() + ":" + raw.modified())
                            && lines.get(2).equals(preview.size() + ":" + preview.modified());
                    // Copying can round timestamps. The old format recorded lengths but no digest;
                    // verify the two images without requiring an ETF portrait to match the vanilla rendering.
                    if (!valid) {
                        try {
                            var rawPng = CollectedPlayerImages.checkedSkin(Files.readAllBytes(skin));
                            var headPng = CollectedPlayerImages.checkedPreview(Files.readAllBytes(head), CollectedPlayerImages.HEAD_SIZE);
                            CollectedPlayerImages.decode(rawPng).flush();
                            CollectedPlayerImages.decode(headPng).flush();
                            valid = true;
                        } catch (IOException invalidImage) {
                            SparkFixClient.LOGGER.debug("Could not validate copied collection images for {}", marker, invalidImage);
                        }
                    }
                }
            }
        }
        verifiedBundles.put(marker, new BundleCheck(mark, raw, preview, valid));
        return valid;
    }
    private synchronized void saveBundleMarker(Server server, Player player, ImageKind skinKind, ImageKind headKind,
                                  String markerName, byte[] skinBytes, byte[] headBytes) throws IOException {
        Path folder = directory(server);
        String marker = "v2\n" + fileSignature(skinBytes) + "\n" + fileSignature(headBytes) + "\n";
        Path markerFile = metaPath(folder, player.key() + markerName);
        writeMetadata(folder, player.key() + markerName, marker.getBytes(StandardCharsets.UTF_8));
        Path legacyMarker = folder.resolve(player.key() + markerName);
        verifiedBundles.remove(markerFile);
        verifiedBundles.remove(legacyMarker);
    }
    private static String fileSignature(Path file) throws IOException {
        long size = Files.size(file);
        if (size > CollectedPlayerImages.MAX_SKIN_PNG_BYTES) throw new IOException("Collected image is too large: " + file);
        return size + ":" + hash(Files.readAllBytes(file));
    }
    private static String fileSignature(byte[] bytes) throws IOException {
        if (bytes.length > CollectedPlayerImages.MAX_SKIN_PNG_BYTES) throw new IOException("Collected image is too large");
        return bytes.length + ":" + hash(bytes);
    }
    byte[] savedHead(Path skin, Player player, ImageKind kind) throws IOException {
        boolean skull = kind == ImageKind.SKULL_SKIN;
        Path head = skin.resolveSibling(player.key() + "." + (skull ? ImageKind.SKULL_HEAD : ImageKind.HEAD).suffix + ".png");
        if (!Files.isRegularFile(head) || !bundleMetadataMatches(skin.getParent(),
                player.key() + (skull ? ".skull.checksum" : ".skin.checksum"), skin, head)) return null;
        try (var input = Files.newInputStream(head)) {
            return CollectedPlayerImages.checkedPreview(input.readNBytes(CollectedPlayerImages.MAX_PNG_BYTES + 1),
                    CollectedPlayerImages.HEAD_SIZE);
        }
    }
    boolean sameServer(Server a, Server b) { return index.sameServer(a, b); }
    Server preferredServer() throws IOException { index.load(); return index.preferred(); }
    void refreshArchive() throws IOException {
        CollectionSidecar.invalidate(root);
        CollectedSkinHistory.invalidateAll();
        histories.clear();
        loaded.clear();
        verifiedBundles.clear();
        migratedMetadataDirs.clear();
        index.refresh();
    }
    void selectServer(Server server) throws IOException {
        CollectionSidecar.invalidate(root);
        CollectedSkinHistory.invalidateAll();
        histories.clear();
        index.refresh();
        loaded.clear();
        verifiedBundles.clear();
        migratedMetadataDirs.clear();
        index.remember(server, true);
    }
    void linkServer(Server collection, Server alias) throws IOException {
        histories.clear();
        index.link(collection, alias);
        loaded.clear();
        verifiedBundles.clear();
        migratedMetadataDirs.clear();
    }
    CollectedServerIndex.LinkUndoAction serverLinkUndo() throws IOException { return index.serverLinkUndo(); }
    void undoServerLink(String token) throws IOException {
        index.undoServerLink(token);
        invalidateAfterImport();
    }
    void invalidateAfterImport() {
        CollectionSidecar.invalidate(root);
        CollectedSkinHistory.invalidateAll();
        histories.clear(); loaded.clear(); verifiedBundles.clear(); migratedMetadataDirs.clear(); index.invalidate();
    }

    Path path(Server server, Player player, ImageKind kind) {
        return directory(server).resolve(player.key() + "." + kind.suffix + ".png");
    }

    void record(Server server, List<Player> players) throws IOException {
        record(server, players, java.util.Set.of());
    }

    void record(Server server, List<Player> observations, java.util.Set<String> containers) throws IOException {
        Catalog previous = catalog(server);
        var updated = new LinkedHashMap<>(previous.players());
        for (Player candidate : observations) updated.merge(candidate.key(), candidate, Player::observe);
        Server identity = index.identity(server);
        var next = new Catalog(identity, updated, previous.motd(), previous.deleted());
        if (!containers.isEmpty()) {
            for (String key : containers) {
                Player p = updated.get(key);
                if (p == null || p.containerFound()) continue;
                updated.put(key, p.foundInContainer());
            }
        }
        if (!next.equals(previous) || !Files.isRegularFile(directory(server).resolve(CATALOG))) saveCatalog(next);
        index.remember(identity, false);
    }

    void stampContainerPlayers(Server server, Map<String, String> confirmed) throws IOException {
        Catalog entry = catalog(server);
        var updated = new LinkedHashMap<>(entry.players());
        var links = headLinks(entry);
        var accountsByHead = new HashMap<String, String>();
        links.forEach((account, head) -> accountsByHead.put(head.key(), account));
        boolean changed = false;
        for (var observation : confirmed.entrySet()) {
            String owner = observation.getKey();
            String key = accountsByHead.getOrDefault(owner, owner);
            if (!key.equals(observation.getValue()) || entry.isDeleted(owner) || entry.isDeleted(key)) continue;
            Player player = updated.get(key);
            Player head = links.get(key);
            if (player == null || player.stamped() || player.ignored()
                    || head != null && (head.stamped() || head.ignored())) continue;
            updated.put(key, player.withStamp(true, newStamp(entry, player, head, null)));
            changed = true;
        }
        if (changed) saveUndoable(entry, new Catalog(entry.server(), updated, entry.motd(), entry.deleted()), "CONTAINER_STAMPS");
    }

    /** Group only an unambiguous account name from TAB on this server. The two original records stay reversible. */
    private static Map<String, Player> headLinks(Catalog c) {
        Map<String, Player> byName = new HashMap<>();
        var ambiguous = new java.util.HashSet<String>();
        for (Player p : c.players().values()) if (p.uuid() != null && !p.name().isEmpty()) {
            String name = p.name().toLowerCase(Locale.ROOT);
            if (byName.putIfAbsent(name, p) != null) ambiguous.add(name);
        }
        Map<String, Player> links = new HashMap<>();
        for (Player head : c.players().values()) {
            if (head.uuid() != null || head.source() != Source.HEAD || head.separate()) continue;
            String name = head.name().toLowerCase(Locale.ROOT);
            Player tab = head.headLink() != null ? c.players().get(head.headLink()) : ambiguous.contains(name) ? null : byName.get(name);
            if (tab != null && tab.source() == Source.TAB && c.isDeleted(head.key()) == c.isDeleted(tab.key()))
                links.put(tab.key(), head);
        }
        return links;
    }

    private static Player confirmedNamedPlayer(Map<String, Player> players, String name) {
        Player match = null;
        for (Player player : players.values()) {
            if (player.uuid() == null || !name.equalsIgnoreCase(player.name())) continue;
            if (match != null) return null;
            match = player;
        }
        return match != null && match.source() == Source.TAB ? match : null;
    }

    void setStamped(Server server, Player observed, boolean stamped) throws IOException {
        setStamped(server, observed, stamped, null);
    }

    void setStamped(Server server, Player observed, boolean stamped, byte[] livePortrait) throws IOException {
        Catalog entry = catalog(server);
        Player player = requirePlayer(entry, observed);
        if (entry.isDeleted(player.key())) return;
        Player head = headLinks(entry).get(player.key());
        if (stamped == (player.stamped() || head != null && head.stamped())) return;
        var updated = new LinkedHashMap<>(entry.players());
        if (stamped) updated.put(player.key(), player.withStamp(true, newStamp(entry, player, head, livePortrait)));
        else {
            if (player.stamped()) updated.put(player.key(), clearStamp(player));
            if (head != null && head.stamped()) updated.put(head.key(), clearStamp(head));
        }
        saveCatalog(new Catalog(entry.server(), updated, entry.motd(), entry.deleted()));
    }

    private Stamp newStamp(Catalog entry, Player p, Player head, byte[] portrait) throws IOException {
        // Inherit the details visible on the merged row, including an un-stamped head.
        // Keep its original record intact so unlinking remains reversible.
        Stamp old = stampOwner(p, head).stamp();
        return new Stamp(System.currentTimeMillis(), old == null ? null : old.note(), old == null ? null : old.photo(),
                saveStampPortrait(entry, p, portrait));
    }

    private static Player clearStamp(Player p) {
        Stamp old = p.stamp();
        return p.withStamp(false, new Stamp(System.currentTimeMillis(), old == null ? null : old.note(),
                old == null ? null : old.photo(), false));
    }

    private static Player stampOwner(Player p, Player head) {
        return head != null && !p.stamped() && (head.stamped() || p.stamp() == null && head.stamp() != null) ? head : p;
    }

    void setStampDetails(Server server, Player observed, String note, String photo) throws IOException {
        Catalog entry = catalog(server);
        Player player = requirePlayer(entry, observed);
        if (entry.isDeleted(player.key())) return;
        player = stampOwner(player, headLinks(entry).get(player.key()));
        note = note == null || note.isBlank() ? null : note.strip();
        photo = photo == null || photo.isEmpty() ? null : photo;
        Stamp existing = player.stamp();
        Stamp next = existing == null ? new Stamp(0, note, photo, false) : existing.withDetails(note, photo);
        if (next.atMillis() == 0 && note == null && photo == null && !next.hasPortrait()) next = null;
        if (!java.util.Objects.equals(next, existing)) replacePlayer(entry, player.withStamp(player.stamped(), next));
    }

    void setIgnored(Server server, Player observed, boolean ignored) throws IOException {
        Catalog entry = catalog(server);
        Player player = requirePlayer(entry, observed);
        if (entry.isDeleted(player.key())) return;
        Player head = headLinks(entry).get(player.key());
        var updated = new LinkedHashMap<>(entry.players());
        updated.put(player.key(), player.withIgnored(ignored));
        if (!ignored && head != null) updated.put(head.key(), head.withIgnored(false));
        if (!updated.equals(entry.players())) saveCatalog(new Catalog(entry.server(), updated, entry.motd(), entry.deleted()));
    }

    void setSkinMark(Server server, Player observed, String skinKey, SkinMark mark) throws IOException {
        if (!isValidSkinMarkKey(skinKey)) throw new IOException("Invalid skin mark key");
        Catalog entry = catalog(server);
        Player player = requirePlayer(entry, observed);
        if (entry.isDeleted(player.key())) return;
        Player head = headLinks(entry).get(player.key());
        var members = CollectionSkinMerge.members(CollectionSkinMerge.links(this, server, player, head), skinKey);
        var updated = new LinkedHashMap<>(entry.players());
        Player nextPlayer = player, nextHead = head;
        // Persist the same decision on the actual head owner so it survives unlinking.
        // Keep a decision on the account too: CLEARED must not mask a newly stamped head,
        // and cancelling must continue to mask marks imported from older linked archives.
        for (String member : members) {
            nextPlayer = nextPlayer.withSkinMark(member, mark);
            boolean headOwns = head != null && history.ownsSkin(this, entry.server(), head, member);
            if (head != null && (headOwns || (mark == null || mark == SkinMark.CLEARED) && head.skinMark(member) != null))
                nextHead = nextHead.withSkinMark(member, mark);
        }
        updated.put(player.key(), nextPlayer);
        if (nextHead != null) updated.put(head.key(), nextHead);
        if (!updated.equals(entry.players())) saveCatalog(new Catalog(entry.server(), updated, entry.motd(), entry.deleted()));
    }

    /** Records physical ownership of this exact image only. Explicit cleared/ignored decisions survive rescans. */
    void stampOwnedSkin(Server server, Player observed, String skinKey) throws IOException {
        Catalog entry = catalog(server);
        Player player = requirePlayer(entry, observed);
        if (entry.isDeleted(player.key()) || player.ignored()) return;
        Player account = player;
        var linked = headLinks(entry);
        for (var link : linked.entrySet()) if (link.getValue().key().equals(player.key())) {
            account = entry.players().get(link.getKey()); break;
        }
        Player head = linked.get(account.key());
        if (account.ignored() || head != null && head.ignored()) return;
        var links = CollectionSkinMerge.links(this, server, account, head);
        for (String key : CollectionSkinMerge.members(links, skinKey)) {
            if (skinDecisions(account).containsKey(key) || head != null && skinDecisions(head).containsKey(key)) return;
        }
        setSkinMark(server, account, skinKey, SkinMark.STAMPED);
    }

    void mergeSkins(Server server, Player observed, String keep, java.util.Collection<String> keys) throws IOException {
        Catalog c = catalog(server);
        Player p = requirePlayer(c, observed), head = headLinks(c).get(p.key());
        if (c.isDeleted(p.key())) throw new CollectionOperationException("PLAYER_DELETED");
        var raw = history.entries(this, server, p, head);
        var available = raw.stream().map(CollectedSkinHistory.Entry::markKey).collect(java.util.stream.Collectors.toSet());
        if (!available.contains(keep) || keys.isEmpty() || !available.containsAll(keys))
            throw new CollectionOperationException("SKIN_MERGE_STALE");
        mergeSkinKeys(c, p, head, keep, keys);
        histories.clear();
    }

    List<CollectedSkinHistory.Entry> skinMergeMembers(Server server, Player observed, String key) throws IOException {
        Catalog c = catalog(server); Player p = requirePlayer(c, observed), head = headLinks(c).get(p.key());
        var members = CollectionSkinMerge.members(CollectionSkinMerge.links(this, server, p, head), key);
        return history.entries(this, server, p, head).stream().filter(e -> members.contains(e.markKey())).toList();
    }
    void unmergeSkins(Server server, Player observed, String key) throws IOException {
        Catalog c = catalog(server); Player p = requirePlayer(c, observed), head = headLinks(c).get(p.key());
        if (c.isDeleted(p.key())) throw new CollectionOperationException("PLAYER_DELETED");
        var links = CollectionSkinMerge.links(this, server, p, head);
        for (String member : CollectionSkinMerge.members(links, key)) links.put(member, member);
        CollectionSkinMerge.save(this, server, p, head, links); histories.clear();
    }

    private void mergeSkinKeys(Catalog c, Player p, Player head, String keep, java.util.Collection<String> keys) throws IOException {
        var links = CollectionSkinMerge.links(this, c.server(), p, head);
        var group = new java.util.LinkedHashSet<String>(CollectionSkinMerge.members(links, keep));
        for (String key : keys) group.addAll(CollectionSkinMerge.members(links, key));
        if (group.size() < 2) return;
        boolean changed = group.stream().anyMatch(key -> !keep.equals(links.get(key)));
        if (!changed) return;
        Map<String, SkinMark> combined = mergeSkinMarks(p.skinMarks(), head == null ? null : head.skinMarks());
        Map<String, SkinMark> marks = combined == null ? Map.of() : combined;
        SkinMark decision = marks.get(keep);
        if (decision == null) {
            for (SkinMark candidate : List.of(SkinMark.STAMPED, SkinMark.IGNORED, SkinMark.CLEARED))
                if (group.stream().anyMatch(key -> marks.get(key) == candidate)) { decision = candidate; break; }
        }
        // Save the decisions first. A failed alias write can only leave duplicate rows, never lose a mark.
        if (decision != null) {
            var updated = new LinkedHashMap<>(c.players());
            Player next = p, nextHead = head;
            for (String key : group) {
                next = next.withSkinMark(key, decision);
                if (nextHead != null) nextHead = nextHead.withSkinMark(key, decision);
            }
            updated.put(p.key(), next);
            if (nextHead != null) updated.put(head.key(), nextHead);
            saveCatalog(new Catalog(c.server(), updated, c.motd(), c.deleted()));
        }
        for (String key : group) links.put(key, keep);
        CollectionSkinMerge.save(this, c.server(), p, head, links);
    }

    void setHeadLink(Server server, Player observed, String tabKey) throws IOException {
        Catalog entry = catalog(server);
        Player head = requirePlayer(entry, observed);
        if (head.uuid() != null || head.source() != Source.HEAD) throw new IOException("Expected a name-only player head");
        if (java.util.Objects.equals(head.headLink(), tabKey) && (tabKey != null || head.separate())) return;
        if (tabKey != null) {
            Player target = confirmedNamedPlayer(entry.players(), head.name());
            if (target == null || !target.key().equals(tabKey) || entry.isDeleted(tabKey) || entry.isDeleted(head.key())
                    || (linkedHead(entry, tabKey) != null && !linkedHead(entry, tabKey).key().equals(head.key()))) throw new IOException("Player head link is no longer available");
        }
        var updated = new LinkedHashMap<>(entry.players());
        updated.put(head.key(), head.withHeadLink(tabKey));
        saveUndoable(entry, new Catalog(entry.server(), updated, entry.motd(), entry.deleted()), "HEAD_LINK");
    }

    record UndoAction(String token, String kind, long atMillis, int players, boolean available, String errorCode) { }
    private record UndoRecord(String token, String kind, long atMillis, Map<String, Player> before,
                              Map<String, Player> after, Map<String, Boolean> deleted) { }
    private record UndoLog(List<UndoRecord> actions) { }

    private List<UndoRecord> undoRecords(Server server) throws IOException {
        Path file = directory(server).resolve("undo.json");
        if (Files.notExists(file)) return new ArrayList<>();
        if (Files.size(file) > CollectionFiles.MAX_FILE) throw new CollectionOperationException("UNDO_INVALID");
        try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            UndoLog log = JSON.fromJson(input, UndoLog.class);
            if (log == null || log.actions() == null || log.actions().size() > 20
                    || log.actions().stream().anyMatch(action -> action == null || action.before() == null || action.after() == null
                    || action.deleted() == null || action.token() == null || action.kind() == null
                    || !action.before().keySet().equals(action.after().keySet())
                    || action.before().values().stream().anyMatch(java.util.Objects::isNull)
                    || action.after().values().stream().anyMatch(java.util.Objects::isNull)))
                throw new CollectionOperationException("UNDO_INVALID");
            return new ArrayList<>(log.actions());
        } catch (JsonParseException invalid) { throw new CollectionOperationException("UNDO_INVALID"); }
    }

    private void writeUndo(Server server, List<UndoRecord> records) throws IOException {
        write(directory(server).resolve("undo.json"), JSON.toJson(new UndoLog(records)).getBytes(StandardCharsets.UTF_8));
    }

    private void saveUndoable(Catalog before, Catalog after, String kind) throws IOException {
        var oldPlayers = new LinkedHashMap<String, Player>();
        var newPlayers = new LinkedHashMap<String, Player>();
        var deleted = new LinkedHashMap<String, Boolean>();
        for (var item : after.players().entrySet()) {
            Player old = before.players().get(item.getKey());
            if (old != null && !old.equals(item.getValue())) {
                oldPlayers.put(item.getKey(), old); newPlayers.put(item.getKey(), item.getValue());
                deleted.put(item.getKey(), before.isDeleted(item.getKey()));
            }
        }
        if (oldPlayers.isEmpty()) return;
        var records = undoRecords(before.server());
        records.add(new UndoRecord(UUID.randomUUID().toString(), kind, System.currentTimeMillis(), oldPlayers, newPlayers, deleted));
        while (records.size() > 20) records.removeFirst();
        // Write the intent first. A failed/interrupted catalog commit never offers an applicable undo.
        writeUndo(before.server(), records);
        saveCatalog(after);
    }

    private static boolean sameDecisions(Player a, Player b) {
        return a != null && b != null && a.stamped() == b.stamped() && a.ignored() == b.ignored()
                && java.util.Objects.equals(a.stamp(), b.stamp()) && java.util.Objects.equals(a.headLink(), b.headLink())
                && a.separate() == b.separate() && java.util.Objects.equals(a.skinMarks(), b.skinMarks());
    }

    private static boolean undoAvailable(Catalog current, UndoRecord action) {
        for (var item : action.after().entrySet()) {
            if (!sameDecisions(current.players().get(item.getKey()), item.getValue())
                    || current.isDeleted(item.getKey()) != Boolean.TRUE.equals(action.deleted().get(item.getKey()))) return false;
            Player previous = action.before().get(item.getKey());
            if (previous == null || !item.getKey().equals(previous.key()) || !item.getKey().equals(item.getValue().key())) return false;
            if (previous.headLink() != null) {
                Player match = confirmedNamedPlayer(current.players(), previous.name());
                Player linked = linkedHead(current, previous.headLink());
                if (match == null || !match.key().equals(previous.headLink()) || current.isDeleted(match.key())
                        || linked != null && !linked.key().equals(previous.key())) return false;
            }
        }
        return true;
    }

    List<UndoAction> undoActions(Server server) throws IOException {
        Catalog current = catalog(server);
        var records = undoRecords(current.server());
        var actions = new ArrayList<UndoAction>();
        for (UndoRecord action : records.reversed()) {
            boolean available = undoAvailable(current, action);
            actions.add(new UndoAction(action.token(), action.kind(), action.atMillis(), action.after().size(),
                    available, available ? null : "UNDO_CONFLICT"));
        }
        return List.copyOf(actions);
    }

    void undo(Server server, String token) throws IOException {
        Catalog current = catalog(server);
        var records = undoRecords(current.server());
        UndoRecord action = records.stream().filter(record -> record.token().equals(token)).findFirst()
                .orElseThrow(() -> new CollectionOperationException("UNDO_EXPIRED"));
        if (!undoAvailable(current, action)) throw new CollectionOperationException("UNDO_CONFLICT");
        var players = new LinkedHashMap<>(current.players());
        for (var item : action.before().entrySet()) {
            Player old = item.getValue(), latest = players.get(item.getKey());
            Stamp stamp = old.stamp();
            if (!old.stamped() && latest.stamped())
                stamp = new Stamp(System.currentTimeMillis(), stamp == null ? null : stamp.note(), stamp == null ? null : stamp.photo(), false);
            players.put(item.getKey(), new Player(latest.key(), latest.uuid(), latest.name(), latest.source(), latest.tabName(),
                    old.stamped(), latest.tabStyle(), old.ignored(), stamp, old.headLink(), old.separate(),
                    latest.containerFound(), old.skinMarks()));
        }
        saveCatalog(new Catalog(current.server(), players, current.motd(), current.deleted()));
        records.remove(action);
        try { writeUndo(current.server(), records); }
        catch (IOException cleanup) { SparkFixClient.LOGGER.warn("Undo committed; spent undo entry retained as unavailable", cleanup); }
    }

    enum LinkReason { UUID_IDENTITY, UNIQUE_NAME, MANUAL, SEPARATED, AMBIGUOUS, OCCUPIED, NO_MATCH, NOT_A_HEAD, DELETED }
    record LinkEvidence(LinkReason reason, String targetKey, String playerName, boolean linked, boolean needsReview, boolean canLink) { }
    LinkEvidence linkEvidence(Server server, String playerKey) throws IOException {
        Catalog current = catalog(server);
        Player head = current.players().get(playerKey);
        if (head == null) throw new CollectionOperationException("PLAYER_MISSING");
        if (current.isDeleted(playerKey)) return new LinkEvidence(LinkReason.DELETED, null, head.name(), false, false, false);
        if (head.uuid() != null)
            return new LinkEvidence(LinkReason.UUID_IDENTITY, head.key(), head.name(), false, false, false);
        if (head.source() != Source.HEAD) return new LinkEvidence(LinkReason.NOT_A_HEAD, null, head.name(), false, false, false);
        long count = current.players().values().stream().filter(p -> p.uuid() != null && p.name().equalsIgnoreCase(head.name())).count();
        Player match = head.headLink() == null ? confirmedNamedPlayer(current.players(), head.name()) : current.players().get(head.headLink());
        if (head.headLink() == null && count > 1) return new LinkEvidence(head.separate() ? LinkReason.SEPARATED : LinkReason.AMBIGUOUS, null, head.name(), false, false, false);
        if (match == null || current.isDeleted(match.key()))
            return new LinkEvidence(head.separate() ? LinkReason.SEPARATED : LinkReason.NO_MATCH, null, head.name(), false, false, false);
        Player linked = linkedHead(current, match.key());
        boolean owns = linked != null && linked.key().equals(head.key());
        boolean canLink = linked == null || owns;
        LinkReason reason = head.separate() ? LinkReason.SEPARATED : !canLink ? LinkReason.OCCUPIED
                : head.headLink() != null ? LinkReason.MANUAL : LinkReason.UNIQUE_NAME;
        return new LinkEvidence(reason, match.key(), head.name(), owns, !head.separate() && head.headLink() == null && !owns && canLink, canLink);
    }

    private static Player requirePlayer(Catalog entry, Player observed) throws IOException {
        Player player = entry.players().get(observed.key());
        if (player == null) throw new IOException("Collected player is missing: " + observed.key());
        return player;
    }

    private void replacePlayer(Catalog entry, Player player) throws IOException {
        var players = new LinkedHashMap<>(entry.players());
        players.put(player.key(), player);
        saveCatalog(new Catalog(entry.server(), players, entry.motd(), entry.deleted()));
    }

    void setDeleted(Server server, Player player, boolean deleted) throws IOException {
        Catalog previous = catalog(server);
        Player stored = requirePlayer(previous, player);
        if (previous.isDeleted(stored.key()) == deleted) return;
        var flags = new LinkedHashMap<String, Boolean>();
        if (previous.deleted() != null) flags.putAll(previous.deleted());
        Player head = headLinks(previous).get(stored.key());
        for (Player p : head == null ? List.of(stored) : List.of(stored, head)) {
            if (deleted) flags.put(p.key(), true); else flags.remove(p.key());
        }
        saveCatalog(new Catalog(previous.server(), previous.players(), previous.motd(), flags.isEmpty() ? null : flags));
    }

    private void saveCatalog(Catalog next) throws IOException {
        write(directory(next.server()).resolve(CATALOG), JSON.toJson(next).getBytes(StandardCharsets.UTF_8));
        histories.clear();
        cache(next);
    }

    void updateAppearance(Server server, CollectedDisplayText motd, byte[] icon) throws IOException {
        Catalog previous = catalog(server);
        if (motd != null && !motd.equals(previous.motd())) {
            saveCatalog(new Catalog(previous.server(), previous.players(), motd, previous.deleted()));
        }
        if (icon == null) return;
        try {
            CollectedPlayerImages.checkedPreview(icon, SERVER_ICON_SIZE);
            CollectedPlayerImages.decode(icon).flush();
        } catch (IOException invalidIcon) {
            SparkFixClient.LOGGER.debug("Ignoring invalid icon for collected server {}", server.address(), invalidIcon);
            return;
        }
        // A missing or invalid icon must not wipe an earlier valid icon.
        writeIfChanged(directory(server).resolve(SERVER_ICON), icon);
    }

    List<ServerView> servers() throws IOException {
        index.refresh();
        loaded.clear();
        verifiedBundles.clear();
        var servers = new ArrayList<ServerView>();
        for (Server server : index.servers()) {
            if (index.directories(server).stream().anyMatch(folder -> Files.isRegularFile(folder.resolve(CATALOG)))) {
                servers.add(serverView(catalog(server)));
            }
        }
        return List.copyOf(servers);
    }

    Snapshot snapshot(Server server) throws IOException {
        Catalog entry = displayCatalog(server);
        return withFileIndex(entry.server(), () -> new Snapshot(serverView(entry), views(entry)));
    }

    List<View> views(Server server) throws IOException {
        Catalog entry = displayCatalog(server);
        return withFileIndex(entry.server(), () -> views(entry));
    }

    @FunctionalInterface private interface ImageRead<T> { T get() throws IOException; }

    private <T> T withFileIndex(Server server, ImageRead<T> read) throws IOException {
        long started = System.nanoTime();
        boolean failed = true;
        CollectedFileIndex previous = fileIndex.get();
        try {
            fileIndex.set(new CollectedFileIndex(archiveDirectories(server)));
            T result = read.get();
            failed = false;
            return result;
        } finally {
            CollectedFileIndex current = fileIndex.get();
            if (current != null && current != previous) RuntimeMetrics.add("collection.image_file_reads", current.reads());
            if (previous == null) fileIndex.remove(); else fileIndex.set(previous);
            RuntimeMetrics.record("collection.image_snapshot", started, failed);
        }
    }

    private BasicFileAttributes imageAttributes(Path path) throws IOException {
        CollectedFileIndex current = fileIndex.get();
        return current == null ? CollectedFileIndex.read(path) : current.attributes(path);
    }

    private FileStamp imageStamp(Path path) throws IOException {
        BasicFileAttributes attributes = imageAttributes(path);
        if (attributes == null) throw new java.nio.file.NoSuchFileException(path.toString());
        return new FileStamp(attributes.size(), attributes.lastModifiedTime(), attributes.fileKey());
    }

    private List<View> views(Catalog entry) throws IOException {
        Server server = entry.server();
        var headLinks = headLinks(entry);
        var aliases = CollectionAliases.read(this, server);
        var hidden = new java.util.HashSet<>(headLinks.values());
        var views = new ArrayList<View>();
        for (Player raw : entry.players().values()) {
            if (hidden.contains(raw)) continue;
            Player headOwner = headLinks.get(raw.key());
            Player stamp = stampOwner(raw, headOwner);
            Map<String, SkinMark> mergedSkinMarks = mergeSkinMarks(raw.skinMarks(), headOwner == null ? null : headOwner.skinMarks());
            Player player = raw.withStamp(stamp.stamped(), stamp.stamp())
                    .withIgnored(raw.ignored() || headOwner != null && headOwner.ignored())
                    .withSkinMarks(mergedSkinMarks);
            if (headOwner != null) headOwner = headOwner.withHeadLink(raw.key());
            Player previewOwner = skullPreviewOwner(entry, player, headOwner);
            ImageBundle playerSkin = imageBundle(server, player, ImageKind.SKIN, ImageKind.HEAD, ".skin.checksum");
            ImageBundle skullSkin = imageBundle(server, previewOwner, ImageKind.SKULL_SKIN,
                    ImageKind.SKULL_HEAD, ".skull.checksum");
            Preview stampPortrait = player.stamped() && player.stamp() != null && player.stamp().hasPortrait()
                    ? preview(existingPath(server, stamp, ImageKind.STAMP)) : null;
            Preview head = playerSkin == null ? null : preview(playerSkin.head());
            Preview skin = preview(playerSkin == null ? existingPath(server, player, ImageKind.SKIN) : playerSkin.skin());
            Preview skullHead = skullSkin == null ? null : preview(skullSkin.head());
            Preview rawSkullSkin = preview(skullSkin == null
                    ? existingPath(server, previewOwner, ImageKind.SKULL_SKIN) : skullSkin.skin());
            var names = CollectionAliases.effective(aliases, raw, headOwner);
            views.add(new View(player, head, preview(existingPath(server, player, ImageKind.TAB)),
                    skin, skullHead, preview(existingPath(server, previewOwner, ImageKind.SKULL_FACE)), rawSkullSkin,
                    entry.isDeleted(player.key()), stampPortrait, headOwner, names,
                    CollectionAliases.searchText(player, headOwner, names)));
        }
        return List.copyOf(views);
    }

    private static Player linkedHead(Catalog entry, String targetKey) {
        return entry.players().values().stream().filter(player -> targetKey.equals(player.headLink())).findFirst().orElse(null);
    }

    private Player skullPreviewOwner(Catalog entry, Player player, Player headOwner) throws IOException {
        if (headOwner == null) return player;
        return storedSkullPreview(entry.server(), player) == SkullPreview.NONE ? headOwner : player;
    }

    private boolean saveStampPortrait(Catalog entry, Player player, byte[] livePortrait) throws IOException {
        Server server = entry.server();
        byte[] portrait = livePortrait;
        if (portrait == null) portrait = readStampPortrait(existingPath(server, player, ImageKind.HEAD), CollectedPlayerImages.HEAD_SIZE);
        if (portrait == null) portrait = readStampPortrait(existingPath(server, player, ImageKind.TAB), CollectedPlayerImages.FACE_SIZE);
        // A borrowed head can be unlinked later; do not freeze it into a different player's stamp.
        if (portrait == null) portrait = readStampPortrait(existingPath(server, player, ImageKind.SKULL_HEAD), CollectedPlayerImages.HEAD_SIZE);
        if (portrait == null) portrait = readStampPortrait(existingPath(server, player, ImageKind.SKULL_FACE), CollectedPlayerImages.FACE_SIZE);
        if (portrait == null) return false;
        writeIfChanged(path(server, player, ImageKind.STAMP), portrait);
        return true;
    }

    private static byte[] readStampPortrait(Path file, int size) {
        if (!Files.isRegularFile(file)) return null;
        try (var input = Files.newInputStream(file)) {
            return CollectedPlayerImages.stampPortrait(input.readNBytes(CollectedPlayerImages.MAX_PNG_BYTES + 1), size);
        } catch (IOException error) {
            SparkFixClient.LOGGER.debug("Could not read collected portrait for stamp {}", file, error);
            return null;
        }
    }

    private ServerView serverView(Catalog entry) throws IOException {
        Path iconPath = directory(entry.server()).resolve(SERVER_ICON);
        BasicFileAttributes currentIcon = imageAttributes(iconPath);
        long newestIconTime = currentIcon != null && currentIcon.isRegularFile() ? currentIcon.lastModifiedTime().toMillis() : Long.MIN_VALUE;
        for (Path folder : archiveDirectories(entry.server())) {
            Path candidate = folder.resolve(SERVER_ICON);
            BasicFileAttributes attributes = imageAttributes(candidate);
            if (attributes == null || !attributes.isRegularFile()) continue;
            long candidateTime = attributes.lastModifiedTime().toMillis();
            if (candidateTime > newestIconTime) {
                iconPath = candidate;
                newestIconTime = candidateTime;
            }
        }
        var icon = preview(iconPath);
        var links = headLinks(entry);
        var hidden = new java.util.HashSet<>(links.values());
        int total = 0, stamped = 0;
        for (Player p : entry.players().values()) if (!entry.isDeleted(p.key()) && !hidden.contains(p)) {
            total++;
            if (p.stamped() || links.containsKey(p.key()) && links.get(p.key()).stamped()) stamped++;
        }
        return new ServerView(entry.server(), entry.motd(), icon, stamped, total);
    }

    boolean hasSkin(Server server, Player player) throws IOException {
        return imageBundle(server, player, ImageKind.SKIN, ImageKind.HEAD, ".skin.checksum") != null;
    }

    byte[] readStoredSkin(Server server, Player player) throws IOException {
        ImageBundle bundle = imageBundle(server, player, ImageKind.SKIN, ImageKind.HEAD, ".skin.checksum");
        Path file = bundle == null ? existingPath(server, player, ImageKind.SKIN) : bundle.skin();
        return readSkinFile(file);
    }

    byte[] readStoredSkullSkin(Server server, Player player) throws IOException {
        ImageBundle bundle = imageBundle(server, player, ImageKind.SKULL_SKIN, ImageKind.SKULL_HEAD, ".skull.checksum");
        Path file = bundle == null ? existingPath(server, player, ImageKind.SKULL_SKIN) : bundle.skin();
        return readSkinFile(file);
    }

    StoredSkin readPreviewSkin(Server server, Player player, boolean skull) throws IOException {
        ImageKind skinKind = skull ? ImageKind.SKULL_SKIN : ImageKind.SKIN;
        ImageKind headKind = skull ? ImageKind.SKULL_HEAD : ImageKind.HEAD;
        String checksum = skull ? ".skull.checksum" : ".skin.checksum";
        ImageBundle bundle = imageBundle(server, player, skinKind, headKind, checksum);
        Path file = bundle == null ? existingPath(server, player, skinKind) : bundle.skin();
        byte[] png = readSkinFile(file);
        if (png == null) return null;
        return new StoredSkin(png, readSkinModel(file, player, skull));
    }

    PlayerModelType readSkinModel(Path skinFile, Player player, boolean skull) throws IOException {
        Path folder = skinFile.getParent();
        String filename = player.key() + (skull ? ".skull-model" : ".skin-model");
        Path file = existingMetaPath(folder, filename);
        Path nested = metaPath(folder, filename), legacy = folder.resolve(filename);
        Path head = folder.resolve(player.key() + (skull ? ".skull.head.png" : ".head.png"));
        if (Files.isRegularFile(nested) && Files.isRegularFile(legacy) && Files.isRegularFile(head)) {
            String markerName = player.key() + (skull ? ".skull.checksum" : ".skin.checksum");
            Path nestedMarker = metaPath(folder, markerName), legacyMarker = folder.resolve(markerName);
            if (Files.isRegularFile(nestedMarker) && Files.isRegularFile(legacyMarker)) {
                boolean nestedMatches = bundleMarkerMatches(nestedMarker, skinFile, head);
                boolean legacyMatches = bundleMarkerMatches(legacyMarker, skinFile, head);
                // When only one side belongs to the current PNG pair, use that side's model
                // even if a folder copy preserved an older timestamp on its metadata.
                if (nestedMatches != legacyMatches) file = nestedMatches ? nested : legacy;
            }
        }
        if (!Files.isRegularFile(file)) return null;
        return switch (Files.readString(file, StandardCharsets.UTF_8).trim()) {
            case "slim" -> PlayerModelType.SLIM;
            case "wide" -> PlayerModelType.WIDE;
            default -> null;
        };
    }

    private byte[] readSkinFile(Path file) throws IOException {
        if (!Files.isRegularFile(file)) return null;
        try (var input = Files.newInputStream(file)) {
            return CollectedPlayerImages.checkedSkin(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1));
        }
    }

    boolean hasTab(Server server, Player player) throws IOException {
        return Files.isRegularFile(existingPath(server, player, ImageKind.TAB));
    }

    void saveSkin(Server server, Player player, byte[] skin, byte[] head) throws IOException {
        saveSkin(server, player, skin, head, PlayerModelType.WIDE);
    }

    void saveSkin(Server server, Player player, byte[] skin, byte[] head, PlayerModelType model) throws IOException {
        histories.clear();
        history.replace(this, server, player, ImageKind.SKIN, skin, head, model);
        Path folder = directory(server);
        writeIfChanged(path(server, player, ImageKind.SKIN), skin);
        writeIfChanged(path(server, player, ImageKind.HEAD), head);
        writeMetadata(folder, player.key() + ".skin-model",
                (model == PlayerModelType.SLIM ? "slim\n" : "wide\n").getBytes(StandardCharsets.UTF_8));
        saveBundleMarker(server, player, ImageKind.SKIN, ImageKind.HEAD, ".skin.checksum", skin, head);
    }

    boolean saveTab(Server server, Player player, byte[] face) throws IOException {
        histories.clear();
        if (hasSkin(server, player)) return false;
        history.replace(this, server, player, ImageKind.TAB, face, null, null);
        writeIfChanged(path(server, player, ImageKind.TAB), face);
        return true;
    }

    SkullPreview skullPreview(Server server, Player observed) throws IOException {
        Player player = skullOwner(server, observed);
        return player == null ? null : storedSkullPreview(server, player);
    }

    void saveSkull(Server server, Player observed, byte[] skin, byte[] head, byte[] face) throws IOException {
        saveSkull(server, observed, skin, head, face, PlayerModelType.WIDE);
    }

    void saveSkull(Server server, Player observed, byte[] skin, byte[] head, byte[] face,
                   PlayerModelType model) throws IOException {
        histories.clear();
        Player player = skullOwner(server, observed);
        if (player == null) return;
        if (skin != null && head != null) {
            history.replace(this, server, player, ImageKind.SKULL_SKIN, skin, head, model);
            Path folder = directory(server);
            writeIfChanged(path(server, player, ImageKind.SKULL_SKIN), skin);
            writeIfChanged(path(server, player, ImageKind.SKULL_HEAD), head);
            writeMetadata(folder, player.key() + ".skull-model",
                    (model == PlayerModelType.SLIM ? "slim\n" : "wide\n").getBytes(StandardCharsets.UTF_8));
            saveBundleMarker(server, player, ImageKind.SKULL_SKIN, ImageKind.SKULL_HEAD,
                    ".skull.checksum", skin, head);
        } else if (face != null) {
            history.replace(this, server, player, ImageKind.SKULL_FACE, face, null, null);
            writeIfChanged(path(server, player, ImageKind.SKULL_FACE), face);
        }
    }

    private Player skullOwner(Server server, Player observed) throws IOException {
        Catalog entry = catalog(server);
        Player player = entry.players().get(observed.key());
        return player == null || entry.isDeleted(player.key()) ? null : player;
    }

    private SkullPreview storedSkullPreview(Server server, Player player) throws IOException {
        if (imageBundle(server, player, ImageKind.SKULL_SKIN, ImageKind.SKULL_HEAD, ".skull.checksum") != null) {
            return SkullPreview.HEAD;
        }
        BasicFileAttributes attributes = imageAttributes(existingPath(server, player, ImageKind.SKULL_FACE));
        return attributes != null && attributes.isRegularFile() ? SkullPreview.FACE : SkullPreview.NONE;
    }

    List<CollectedSkinHistory.Entry> history(Server server, Player observed) throws IOException {
        Catalog c = catalog(server);
        Player p = requirePlayer(c, observed);
        String key = c.server().key() + "/" + p.key();
        HistoryCache cached = histories.get(key);
        if (cached != null && cached.expiresAt() > System.nanoTime()) return cached.entries();
        Player head = headLinks(c).get(p.key());
        var entries = history.entries(this, server, p, head);
        for (var group : CollectionSkinMerge.identical(entries).values()) {
            c = catalog(server); p = requirePlayer(c, observed); head = headLinks(c).get(p.key());
            var links = CollectionSkinMerge.links(this, server, p, head);
            String keep = CollectionSkinMerge.resolve(links, group.getFirst());
            mergeSkinKeys(c, p, head, keep, group);
        }
        entries = CollectionSkinMerge.collapse(entries, CollectionSkinMerge.links(this, server, p, head));
        histories.put(key, new HistoryCache(System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5), entries));
        while (histories.size() > 32) histories.pollFirstEntry();
        return entries;
    }

    void invalidateHistory() { histories.clear(); CollectedSkinHistory.invalidateAll(); }

    Path root() { return root; }
    static Map<String, SkinMark> skinDecisions(Player player) { return player.skinMarks() == null ? Map.of() : player.skinMarks(); }
    Map<String, Player> rawPlayers(Server server) throws IOException { return Map.copyOf(catalog(server).players()); }
    List<Player> activePlayers(Server server) throws IOException {
        Catalog current = catalog(server);
        return current.players().values().stream().filter(player -> !current.isDeleted(player.key())).toList();
    }
    Map<String, Player> linkedHeads(Server server) throws IOException { return Map.copyOf(headLinks(catalog(server))); }
    boolean deleted(Server server, String key) throws IOException { return catalog(server).isDeleted(key); }

    record Roster(Map<String, Player> players, Map<String, Player> linkedHeads, java.util.Set<String> deleted) { }
    Roster roster(Server server) throws IOException {
        Catalog c = catalog(server);
        return new Roster(Map.copyOf(c.players()), Map.copyOf(headLinks(c)),
                c.deleted() == null ? java.util.Set.of() : java.util.Set.copyOf(c.deleted().keySet()));
    }

    /** Validate and remap references while the imported catalog is still outside the live archive. */
    void prepareImportedCatalog(Path file, Map<String, Server> targets, Map<String, String> photos,
                                List<CollectionArchiveTransfer.Conflict> conflicts) throws IOException {
        Catalog imported = read(file);
        FileTime modified = Files.getLastModifiedTime(file);
        Server target = targets.getOrDefault(file.getParent().toAbsolutePath().normalize().toString(),
                targets.getOrDefault(imported.server().key(), imported.server()));
        Catalog local = catalog(target);
        var players = new LinkedHashMap<String, Player>();
        var originals = new LinkedHashMap<String, Player>();
        var deleted = new LinkedHashMap<String, Boolean>();
        boolean decisionConflict = false;
        for (Player original : imported.players().values()) {
            Player player = original;
            Stamp stamp = player.stamp();
            if (stamp != null && stamp.photo() != null && photos.containsKey(stamp.photo()))
                player = player.withStamp(player.stamped(), stamp.withDetails(stamp.note(), photos.get(stamp.photo())));
            originals.put(player.key(), player);
            Player kept = local.players().get(player.key());
            if (kept != null) {
                if (!kept.equals(player) || local.isDeleted(player.key()) != imported.isDeleted(player.key())) {
                    conflicts.add(new CollectionArchiveTransfer.Conflict("PLAYER", target.key() + "/" + player.key(), "KEEP_LOCAL_DECISIONS"));
                    decisionConflict = true;
                }
                // The untouched imported record is retained separately for recovery.
                // Sanitise duplicates so timestamp-based archive merging cannot revive cancelled decisions.
                player = kept;
                Path portrait = file.getParent().resolve(player.key() + ".stamp.png");
                if (Files.isRegularFile(portrait)) {
                    Path retained = file.getParent().resolve("import-original-images")
                            .resolve(player.key() + "-" + UUID.randomUUID() + ".stamp.png");
                    Files.createDirectories(retained.getParent());
                    Files.move(portrait, retained);
                    conflicts.add(new CollectionArchiveTransfer.Conflict("STAMP_PORTRAIT", target.key() + "/" + player.key(), "KEEP_LOCAL_PORTRAIT"));
                }
            }
            players.put(player.key(), player);
            if (kept != null ? local.isDeleted(player.key()) : imported.isDeleted(player.key())) deleted.put(player.key(), true);
        }
        if (decisionConflict) {
            Path retained = file.resolveSibling("import-original-" + UUID.randomUUID() + ".json");
            write(retained, JSON.toJson(new Catalog(imported.server(), originals, imported.motd(), imported.deleted()))
                    .getBytes(StandardCharsets.UTF_8));
        }
        write(file, JSON.toJson(new Catalog(target, players, imported.motd(), deleted.isEmpty() ? null : deleted))
                .getBytes(StandardCharsets.UTF_8));
        Files.setLastModifiedTime(file, modified);
    }

    static java.util.Set<String> referencedPhotos(Path root) throws IOException {
        var photos = new java.util.TreeSet<String>();
        for (Path file : CollectionFiles.files(root)) {
            String name = file.getFileName().toString();
            if (name.equals("undo.json")) {
                try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    UndoLog undo = JSON.fromJson(input, UndoLog.class);
                    if (undo == null || undo.actions() == null) throw new CollectionOperationException("UNDO_INVALID");
                    for (UndoRecord action : undo.actions()) {
                        if (action == null || action.before() == null || action.after() == null) throw new CollectionOperationException("UNDO_INVALID");
                        for (Player player : action.before().values()) addPhoto(photos, player);
                        for (Player player : action.after().values()) addPhoto(photos, player);
                    }
                } catch (JsonParseException invalid) { throw new CollectionOperationException("UNDO_INVALID"); }
                continue;
            }
            if (!name.equals(CATALOG) && !name.startsWith("import-original-")) continue;
            Catalog catalog = read(file);
            for (Player player : catalog.players().values()) addPhoto(photos, player);
        }
        return photos;
    }

    private static void addPhoto(java.util.Set<String> photos, Player player) throws IOException {
        if (player == null) throw new CollectionOperationException("ARCHIVE_INVALID_PLAYER");
        if (player.stamp() != null && player.stamp().photo() != null) photos.add(player.stamp().photo());
    }

    static void remapImportedPhotos(Path root, Map<String, String> photos) throws IOException {
        if (photos.isEmpty()) return;
        for (Path file : CollectionFiles.files(root)) {
            String name = file.getFileName().toString();
            FileTime modified = Files.getLastModifiedTime(file);
            if (name.equals(CATALOG) || name.startsWith("import-original-")) {
                Catalog catalog = read(file);
                write(file, JSON.toJson(new Catalog(catalog.server(), remapPhotos(catalog.players(), photos),
                        catalog.motd(), catalog.deleted())).getBytes(StandardCharsets.UTF_8));
            } else if (name.equals("undo.json")) {
                try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    UndoLog log = JSON.fromJson(input, UndoLog.class);
                    if (log == null || log.actions() == null) throw new CollectionOperationException("UNDO_INVALID");
                    var actions = new ArrayList<UndoRecord>();
                    for (UndoRecord action : log.actions()) {
                        if (action == null || action.before() == null || action.after() == null) throw new CollectionOperationException("UNDO_INVALID");
                        actions.add(new UndoRecord(action.token(), action.kind(), action.atMillis(),
                                remapPhotos(action.before(), photos), remapPhotos(action.after(), photos), action.deleted()));
                    }
                    // Close the input before replacing its file (required on Windows).
                    input.close();
                    write(file, JSON.toJson(new UndoLog(actions)).getBytes(StandardCharsets.UTF_8));
                } catch (JsonParseException invalid) { throw new CollectionOperationException("UNDO_INVALID"); }
            } else continue;
            Files.setLastModifiedTime(file, modified);
        }
    }

    private static Map<String, Player> remapPhotos(Map<String, Player> players, Map<String, String> photos) {
        var result = new LinkedHashMap<String, Player>();
        players.forEach((key, player) -> {
            Stamp stamp = player.stamp();
            result.put(key, stamp == null || stamp.photo() == null || !photos.containsKey(stamp.photo()) ? player
                    : player.withStamp(player.stamped(), stamp.withDetails(stamp.note(), photos.get(stamp.photo()))));
        });
        return result;
    }

    private Catalog displayCatalog(Server server) throws IOException {
        try { return catalog(server); }
        catch (CollectionOperationException failure) {
            if (!failure.code().equals("COLLECTION_INVALID_CATALOG")) throw failure;
            Catalog previous = loaded.get(index.identity(server).key());
            if (previous == null) throw failure;
            SparkFixClient.LOGGER.warn("Invalid players.json file type; displaying the last saved collection", failure);
            return previous;
        }
    }

    private Catalog catalog(Server server) throws IOException {
        index.load();
        server = index.identity(server);
        Catalog cached = loaded.get(server.key());
        if (cached != null && currentCatalogFiles(server).equals(catalogFiles.get(server.key()))) return cached;
        if (cached != null) {
            loaded.remove(server.key());
            histories.clear();
            verifiedBundles.clear();
        }
        var files = new ArrayList<CatalogFile>();
        for (Path folder : index.directories(server)) {
            migrateLegacyMetadata(folder);
            Path file = folder.resolve(CATALOG);
            if (catalogAttributes(file) == null) continue;
            Catalog catalog = read(file);
            if (!index.sameServer(server, catalog.server())) {
                SparkFixClient.LOGGER.info("Recognizing copied collected archive from {} inside linked folder {}",
                        catalog.server().address(), folder);
            }
            files.add(new CatalogFile(catalog, Files.getLastModifiedTime(file).toMillis()));
        }
        files.sort(java.util.Comparator.comparingLong(CatalogFile::modified).reversed());
        Catalog catalog = mergeCatalogs(server, files);
        cache(catalog);
        return catalog;
    }

    private static Catalog mergeCatalogs(Server server, List<CatalogFile> files) {
        if (files.isEmpty()) return new Catalog(server, Map.of(), null, null);
        var players = new LinkedHashMap<String, Player>();
        var deleted = new LinkedHashMap<String, Boolean>();
        var resolvedKeys = new java.util.HashSet<String>();
        CollectedDisplayText motd = null;
        for (CatalogFile file : files) {
            Catalog source = file.catalog();
            if (motd == null) motd = source.motd();
            for (var entry : source.players().entrySet()) {
                Player previous = players.putIfAbsent(entry.getKey(), entry.getValue());
                if (previous != null) players.put(entry.getKey(), mergePlayer(previous, entry.getValue()));
                if (resolvedKeys.add(entry.getKey()) && source.isDeleted(entry.getKey())) {
                    deleted.put(entry.getKey(), true);
                }
            }
        }
        return new Catalog(server, players, motd, deleted.isEmpty() ? null : deleted);
    }

    private static Player mergePlayer(Player current, Player fallback) {
        Source source = current.source().ordinal() >= fallback.source().ordinal()
                ? current.source() : fallback.source();
        String name = current.name().isEmpty() || fallback.source().ordinal() > current.source().ordinal()
                && !fallback.name().isEmpty() ? fallback.name() : current.name();
        Player decision = stampDecision(current) >= stampDecision(fallback) ? current : fallback;
        return new Player(current.key(), current.uuid() == null ? fallback.uuid() : current.uuid(), name, source,
                current.tabName() == null ? fallback.tabName() : current.tabName(), decision.stamped(),
                current.tabStyle() == null ? fallback.tabStyle() : current.tabStyle(), current.ignored(),
                decision.stamp() == null && !current.stamped() && !fallback.stamped()
                        ? (current.stamp() == null ? fallback.stamp() : current.stamp()) : decision.stamp(),
                current.headLink() == null && !current.separate() ? fallback.headLink() : current.headLink(), current.separate(),
                current.containerFound() || fallback.containerFound(),
                mergeSkinMarks(current.skinMarks(), fallback.skinMarks()));
    }

    private static Map<String, SkinMark> mergeSkinMarks(Map<String, SkinMark> primary, Map<String, SkinMark> fallback) {
        if ((primary == null || primary.isEmpty()) && (fallback == null || fallback.isEmpty())) return null;
        var merged = new LinkedHashMap<String, SkinMark>();
        if (fallback != null) merged.putAll(fallback);
        if (primary != null) merged.putAll(primary);
        return normalizeSkinMarks(merged);
    }

    private static long stampDecision(Player player) {
        long time = player.stamp() == null ? 0 : player.stamp().atMillis();
        return time > 0 ? time : player.stamped() ? 0 : -1;
    }

    private static BasicFileAttributes catalogAttributes(Path path) throws IOException {
        BasicFileAttributes attributes = CollectedFileIndex.read(path);
        if (attributes != null && !attributes.isRegularFile())
            throw new CollectionOperationException("COLLECTION_INVALID_CATALOG");
        return attributes;
    }

    private Map<Path, FileStamp> currentCatalogFiles(Server server) throws IOException {
        Map<Path, FileStamp> stamps = new HashMap<>();
        for (Path folder : index.directories(server)) {
            Path file = folder.resolve(CATALOG);
            BasicFileAttributes attributes = catalogAttributes(file);
            if (attributes != null)
                stamps.put(file, new FileStamp(attributes.size(), attributes.lastModifiedTime(), attributes.fileKey()));
        }
        return Map.copyOf(stamps);
    }

    private void cache(Catalog catalog) throws IOException {
        catalogFiles.put(catalog.server().key(), currentCatalogFiles(catalog.server()));
        loaded.put(catalog.server().key(), catalog);
        if (loaded.size() > 4) {
            var removed = loaded.pollFirstEntry();
            catalogFiles.remove(removed.getKey());
        }
        catalogFiles.keySet().retainAll(loaded.keySet());
    }

    private static Catalog read(Path file) throws IOException {
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Catalog catalog = JSON.fromJson(reader, Catalog.class);
            if (catalog == null || catalog.server() == null || catalog.players() == null
                    || catalog.players().entrySet().stream().anyMatch(e -> e.getValue() == null || !e.getKey().equals(e.getValue().key()))) {
                throw new IOException("Invalid collected players catalog: " + file);
            }
            return catalog;
        } catch (JsonParseException e) {
            // Never replace a damaged existing catalog with an empty one.
            throw new IOException("Could not decode collected players catalog: " + file, e);
        }
    }

    private Preview preview(Path file) throws IOException {
        BasicFileAttributes attributes = imageAttributes(file);
        return attributes != null && attributes.isRegularFile() ? new Preview(file, attributes.lastModifiedTime().toMillis()) : null;
    }

    static void writeIfChanged(Path file, byte[] bytes) throws IOException {
        if (!Files.isRegularFile(file) || Files.size(file) != bytes.length || !Arrays.equals(bytes, Files.readAllBytes(file))) {
            write(file, bytes);
        }
    }

    static void write(Path file, byte[] bytes) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), ".collect-", ".tmp");
        try {
            Files.write(temp, bytes);
            try { Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally {
            CollectedSkinHistory.invalidate(file);
            Files.deleteIfExists(temp);
        }
    }

    private static String hash(String text) {
        return hash(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
}
