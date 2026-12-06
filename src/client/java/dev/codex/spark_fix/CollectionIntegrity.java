package dev.codex.spark_fix;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Explicit inspect -> prepare -> apply flow. Preparation may download, application stays on the disk queue. */
final class CollectionIntegrity {
    enum Kind { MISSING_ORIGINAL, INVALID_ORIGINAL, MISSING_PREVIEW, INVALID_PREVIEW, BUNDLE_MISMATCH, MISSING_PHOTO, INVALID_PHOTO }
    record Issue(String id, String playerKey, String relativePath, Kind kind, boolean repairable, boolean requiresDownload) { }
    record Report(String token, long at, int filesChecked, List<Issue> issues) { }
    record RepairResult(int repaired, List<String> unresolved, Path backup, List<String> changedPaths, boolean rescanRequired) {
        RepairResult(int repaired, List<String> unresolved, Path backup) { this(repaired, unresolved, backup, List.of(), repaired > 0); }
    }
    private record Image(Path path, ImageKind kind, String pixelHash) { }
    private record Work(Issue issue, Path target, String before, Path source, String sourceBefore,
                        String url, String expected, boolean generateHead, Path marker, String markerBefore,
                        Path raw, String rawBefore, Path preview, String previewBefore) { }
    record Plan(String token, List<Work> work) { }
    private record Prepared(Work work, byte[] png) { }
    record PreparedPlan(String token, List<Prepared> repairs, List<String> unresolved) { }
    private record Stored(Report report, String serverKey, List<Work> work) { }
    private final LinkedHashMap<String, Stored> reports = new LinkedHashMap<>();

    Report inspect(CollectedPlayerStore store, Server server, Path screenshots) throws IOException {
        var issues = new ArrayList<Issue>(); var work = new ArrayList<Work>(); var valid = new ArrayList<Image>();
        var expected = new HashMap<Path, String>();
        var sourceByPath = new HashMap<Path, CollectedSkinSources.Source>();
        var imageKinds = new LinkedHashMap<Path, ImageKind>(); var owners = new HashMap<Path, String>();
        var pairs = new ArrayList<Path[]>();
        var sources = CollectionSidecar.read(store, server, CollectedSkinSources.FILE, CollectedSkinSources.Source.class);
        for (var player : store.rawPlayers(server).values()) {
            if (store.deleted(server, player.key())) continue;
            for (Path folder : store.archiveDirectories(server)) {
                for (boolean skull : List.of(false, true)) {
                    ImageKind skinKind = skull ? ImageKind.SKULL_SKIN : ImageKind.SKIN;
                    ImageKind headKind = skull ? ImageKind.SKULL_HEAD : ImageKind.HEAD;
                    Path raw = folder.resolve(player.key() + "." + skinKind.suffix + ".png");
                    Path head = folder.resolve(player.key() + "." + headKind.suffix + ".png");
                    Path marker = existingMetaPath(folder, player.key() + (skull ? ".skull.checksum" : ".skin.checksum"));
                    var source = CollectedSkinSources.current(folder, player.key(), skull);
                    if (!Files.exists(raw) && !Files.exists(head) && !Files.exists(marker) && source == null) continue;
                    imageKinds.put(raw, skinKind); imageKinds.put(head, headKind);
                    owners.put(raw, player.key()); owners.put(head, player.key());
                    String bundleHash = null;
                    if (Files.isRegularFile(marker) && Files.size(marker) < 512) {
                        var lines = Files.readAllLines(marker);
                        if (lines.size() == 3 && lines.getFirst().equals("v2") && lines.get(1).matches("[0-9]+:[0-9a-f]{64}"))
                            bundleHash = lines.get(1).substring(lines.get(1).indexOf(':') + 1);
                    }
                    if (source != null && (bundleHash == null || bundleHash.equals(source.byteHash()))) {
                        expected.put(raw, "p:" + source.pixelHash()); sourceByPath.put(raw, source);
                    } else if (bundleHash != null) expected.put(raw, "b:" + bundleHash);
                    pairs.add(new Path[]{raw, head, marker});
                }
                for (ImageKind kind : List.of(ImageKind.TAB, ImageKind.SKULL_FACE, ImageKind.STAMP)) {
                    Path file = folder.resolve(player.key() + "." + kind.suffix + ".png");
                    if (Files.exists(file)) { imageKinds.put(file, kind); owners.put(file, player.key()); }
                }
                Path history = folder.resolve("history").resolve(player.key());
                if (Files.isDirectory(history)) try (var files = Files.newDirectoryStream(history, "*.png")) {
                    for (Path file : files) {
                        var m = java.util.regex.Pattern.compile("([0-9]{1,16})-([0-9a-f]{64})[.](skin|head|face|stamp)[.]png")
                                .matcher(file.getFileName().toString());
                        if (!m.matches()) continue;
                        String stem = m.group(1) + "-" + m.group(2), type = m.group(3);
                        ImageKind kind = switch (type) { case "skin" -> ImageKind.SKIN; case "head" -> ImageKind.HEAD;
                            case "face" -> ImageKind.TAB; default -> ImageKind.STAMP; };
                        imageKinds.put(file, kind); owners.put(file, player.key());
                        if (type.equals("head") || type.equals("skin")) {
                            Path raw = history.resolve(stem + ".skin.png"), head = history.resolve(stem + ".head.png");
                            if (!imageKinds.containsKey(raw)) { imageKinds.put(raw, ImageKind.SKIN); owners.put(raw, player.key()); }
                            if (!imageKinds.containsKey(head)) { imageKinds.put(head, ImageKind.HEAD); owners.put(head, player.key()); }
                            expected.put(raw, "p:" + m.group(2));
                            var source = sources.get("hash/" + player.key() + "/" + m.group(2));
                            if (source != null) sourceByPath.put(raw, source);
                            if (pairs.stream().noneMatch(pair -> pair[0].equals(raw))) pairs.add(new Path[]{raw, head, null});
                        }
                    }
                }
            }
            if (player.stamp() != null && player.stamp().photo() != null) {
                Path photo = CollectionFiles.resolve(screenshots, player.stamp().photo());
                Kind problem = !Files.isRegularFile(photo) ? Kind.MISSING_PHOTO : validPhoto(photo) ? null : Kind.INVALID_PHOTO;
                if (problem != null) issues.add(new Issue(UUID.randomUUID().toString(), player.key(), "screenshots/" + player.stamp().photo(), problem, false, false));
            }
        }
        if (imageKinds.size() > 100_000) throw new CollectionOperationException("INTEGRITY_TOO_LARGE");
        var validByPath = new HashMap<Path, Image>();
        for (var item : imageKinds.entrySet()) {
            try {
                byte[] png = readImage(item.getKey(), item.getValue());
                Image image = new Image(item.getKey(), item.getValue(), CollectedSkinHistory.pixelHash(png));
                valid.add(image); validByPath.put(item.getKey(), image);
            } catch (IOException invalid) { /* Classified below; the original file is left untouched. */ }
        }
        var paired = new HashSet<Path>();
        for (Path[] pair : pairs) {
            Path raw = pair[0], head = pair[1], marker = pair[2];
            if (!paired.add(raw)) continue;
            paired.add(head);
            String owner = owners.get(raw);
            Image original = validByPath.get(raw), preview = validByPath.get(head);
            if (original == null) {
                String expectation = expected.get(raw);
                Image donor = null;
                if (expectation != null) for (var image : valid) {
                    if (image.kind() != ImageKind.SKIN && image.kind() != ImageKind.SKULL_SKIN) continue;
                    if (expectation.equals("p:" + image.pixelHash()) || expectation.equals("b:" + CollectionFiles.digest(image.path()))) { donor = image; break; }
                }
                var source = sourceByPath.get(raw);
                String url = source == null || expectation == null || !expectation.equals("p:" + source.pixelHash()) ? null : source.url();
                add(store, issues, work, owner, raw, Files.exists(raw) ? Kind.INVALID_ORIGINAL : Kind.MISSING_ORIGINAL,
                        donor == null ? null : donor.path(), donor == null ? url : null, expectation, false, marker, raw, head);
            }
            if (preview == null || original != null && marker != null && !markerMatches(marker, raw, head)) {
                Kind kind = preview == null ? Files.exists(head) ? Kind.INVALID_PREVIEW : Kind.MISSING_PREVIEW : Kind.BUNDLE_MISMATCH;
                add(store, issues, work, owner, head, kind, original == null ? null : raw, null,
                        original == null ? null : "p:" + original.pixelHash(), true, marker, raw, head);
            }
        }
        for (var item : imageKinds.entrySet()) if (!paired.contains(item.getKey()) && !validByPath.containsKey(item.getKey()))
            issues.add(new Issue(UUID.randomUUID().toString(), owners.get(item.getKey()), CollectionFiles.relative(store.root(), item.getKey()),
                    Kind.INVALID_PREVIEW, false, false));
        Report report = new Report(UUID.randomUUID().toString(), System.currentTimeMillis(), imageKinds.size(), List.copyOf(issues));
        reports.put(report.token(), new Stored(report, server.key(), List.copyOf(work)));
        while (reports.size() > 4) reports.pollFirstEntry();
        return report;
    }

    private static void add(CollectedPlayerStore store, List<Issue> issues, List<Work> work, String player, Path target,
                            Kind kind, Path source, String url, String expected, boolean head, Path marker, Path raw, Path preview) throws IOException {
        Issue issue = new Issue(UUID.randomUUID().toString(), player, CollectionFiles.relative(store.root(), target), kind,
                source != null || url != null, source == null && url != null);
        issues.add(issue);
        if (issue.repairable()) work.add(new Work(issue, target, signature(target), source, source == null ? null : signature(source),
                url, expected, head, marker, marker == null ? null : signature(marker), raw, signature(raw), preview, signature(preview)));
    }
    Plan plan(String token, String serverKey, Set<String> selected) throws IOException {
        Stored report = reports.get(token);
        if (report == null || !report.serverKey().equals(serverKey) || System.currentTimeMillis() - report.report().at() > 15 * 60_000)
            throw new CollectionOperationException("INTEGRITY_REPORT_EXPIRED");
        Set<String> available = report.work().stream().map(w -> w.issue().id()).collect(java.util.stream.Collectors.toSet());
        if (selected.isEmpty() || !available.containsAll(selected)) throw new CollectionOperationException("INTEGRITY_NOT_REPAIRABLE");
        if (selected.size() > 64) throw new CollectionOperationException("INTEGRITY_BATCH_LIMIT");
        return new Plan(token, report.work().stream().filter(w -> selected.contains(w.issue().id())).toList());
    }
    static PreparedPlan prepare(Plan plan, boolean allowNetwork, java.net.Proxy proxy) throws IOException {
        try (var request = new SkinRequest(120)) { return prepare(plan, allowNetwork, proxy, request); }
    }
    static PreparedPlan prepare(Plan plan, boolean allowNetwork, java.net.Proxy proxy, SkinRequest request) throws IOException {
        var repairs = new ArrayList<Prepared>(); var unresolved = new ArrayList<String>();
        long preparedBytes = 0;
        for (Work w : plan.work()) {
            request.check();
            try {
                byte[] png;
                if (w.source() != null) {
                    if (!signature(w.source()).equals(w.sourceBefore())) throw new CollectionOperationException("INTEGRITY_SOURCE_CHANGED");
                    png = readImage(w.source(), ImageKind.SKIN);
                } else {
                    if (!allowNetwork || !java.net.Proxy.NO_PROXY.equals(proxy)) { unresolved.add(w.issue().id() + ":NETWORK_DISABLED"); continue; }
                    png = CollectedSkinDownload.fetch(java.net.URI.create(w.url()), request);
                    if (png == null) throw new CollectionOperationException("SKIN_SOURCE_UNAVAILABLE");
                    validate(png, ImageKind.SKIN);
                }
                String pixels = "p:" + CollectedSkinHistory.pixelHash(png);
                if (w.expected() != null && (w.expected().startsWith("p:") ? !w.expected().equals(pixels)
                        : !w.expected().equals("b:" + bytesHash(png)))) throw new CollectionOperationException("INTEGRITY_SOURCE_CHANGED");
                byte[] output = w.generateHead() ? CollectedPlayerImages.head(png) : png;
                if (preparedBytes + output.length > 32L * 1024 * 1024) throw new CollectionOperationException("INTEGRITY_BATCH_LIMIT");
                repairs.add(new Prepared(w, output)); preparedBytes += output.length;
            } catch (IOException failure) { unresolved.add(w.issue().id() + ":" + BackendOperations.errorCode(failure)); }
        }
        return new PreparedPlan(plan.token(), List.copyOf(repairs), List.copyOf(unresolved));
    }
    RepairResult apply(CollectedPlayerStore store, Server server, PreparedPlan prepared) throws IOException {
        Stored report = reports.get(prepared.token());
        if (report == null || !report.serverKey().equals(server.key()) || System.currentTimeMillis() - report.report().at() > 15 * 60_000)
            throw new CollectionOperationException("INTEGRITY_REPORT_EXPIRED");
        var unresolved = new ArrayList<>(prepared.unresolved());
        Path backup = store.directory(server).resolve("repair-backups").resolve(UUID.randomUUID().toString());
        var expected = new LinkedHashMap<Path, String>();
        // Validate every dependency before the first write. The report is a capability, not a path supplied by the UI.
        for (Prepared p : prepared.repairs()) {
            Work w = p.work();
            CollectionFiles.resolve(store.root(), CollectionFiles.relative(store.root(), w.target()));
            if (!signature(w.target()).equals(w.before()) || !signature(w.raw()).equals(w.rawBefore())
                    || !signature(w.preview()).equals(w.previewBefore())
                    || w.marker() != null && !signature(w.marker()).equals(w.markerBefore())
                    || w.source() != null && !signature(w.source()).equals(w.sourceBefore()))
                throw new CollectionOperationException("INTEGRITY_REPORT_STALE");
            expected.put(w.target(), w.before());
            expected.put(w.raw(), w.rawBefore());
            expected.put(w.preview(), w.previewBefore());
            if (w.marker() != null) expected.put(w.marker(), w.markerBefore());
        }
        var outputs = new LinkedHashMap<Path, byte[]>();
        var attempted = new ArrayList<Path>();
        Set<Path> backedUp = new HashSet<>();
        try {
            // Prepare every PNG and marker before changing any archive file.
            for (Prepared p : prepared.repairs()) {
                outputs.put(p.work().target(), p.png());
                if (!p.work().generateHead()) outputs.put(p.work().preview(), CollectedPlayerImages.head(p.png()));
            }
            for (Prepared p : prepared.repairs()) {
                Work w = p.work();
                if (w.marker() == null) continue;
                byte[] raw = outputs.containsKey(w.raw()) ? outputs.get(w.raw()) : readImage(w.raw(), ImageKind.SKIN);
                byte[] head = outputs.containsKey(w.preview()) ? outputs.get(w.preview()) : readImage(w.preview(), ImageKind.HEAD);
                String marker = "v2\n" + raw.length + ":" + bytesHash(raw) + "\n" + head.length + ":" + bytesHash(head) + "\n";
                outputs.put(w.marker(), marker.getBytes(StandardCharsets.UTF_8));
            }
            if (outputs.isEmpty()) return new RepairResult(0, List.copyOf(unresolved), null);
            for (Path path : outputs.keySet()) {
                backup(store.root(), backup, path, backedUp);
                String saved = backedUp.contains(path)
                        ? signature(CollectionFiles.resolve(backup, CollectionFiles.relative(store.root(), path))) : "missing";
                if (!saved.equals(expected.get(path))) throw new CollectionOperationException("INTEGRITY_REPORT_STALE");
            }
            // The receipt also records files that did not exist before the repair.
            var receipt = new LinkedHashMap<String, Boolean>();
            for (Path path : outputs.keySet()) receipt.put(CollectionFiles.relative(store.root(), path), backedUp.contains(path));
            CollectedPlayerStore.write(backup.resolve("repair-files.json"), new com.google.gson.GsonBuilder().setPrettyPrinting()
                    .create().toJson(receipt).getBytes(StandardCharsets.UTF_8));
            for (var output : outputs.entrySet()) {
                if (!signature(output.getKey()).equals(expected.get(output.getKey())))
                    throw new CollectionOperationException("INTEGRITY_REPORT_STALE");
                attempted.add(output.getKey()); // write() can fail during cleanup after the replacement committed.
                CollectedPlayerStore.write(output.getKey(), output.getValue());
            }
            reports.remove(prepared.token());
            return new RepairResult(prepared.repairs().size(), List.copyOf(unresolved), backup,
                    attempted.stream().map(path -> CollectionFiles.relative(store.root(), path)).toList(), true);
        } catch (IOException | RuntimeException failure) {
            SparkFixClient.LOGGER.warn("Collection repair failed; restoring changed files from {}", backup, failure);
            var remaining = new ArrayList<String>();
            for (int i = attempted.size() - 1; i >= 0; i--) {
                Path path = attempted.get(i);
                try {
                    String current = signature(path), replacement = bytesHash(outputs.get(path));
                    Path original = CollectionFiles.resolve(backup, CollectionFiles.relative(store.root(), path));
                    if (backedUp.contains(path)) {
                        if (current.equals(CollectionFiles.digest(original))) continue;
                        if (!current.equals(replacement)) throw new IOException("Repair file changed externally: " + path);
                        CollectedPlayerStore.write(path, Files.readAllBytes(original));
                    } else {
                        if (current.equals("missing")) continue;
                        if (!current.equals(replacement)) throw new IOException("Repair file changed externally: " + path);
                        Files.delete(path);
                    }
                } catch (IOException | RuntimeException rollback) {
                    remaining.add(CollectionFiles.relative(store.root(), path));
                    failure.addSuppressed(rollback);
                    SparkFixClient.LOGGER.warn("Could not restore repair file {}; backup retained at {}", path, backup, rollback);
                }
            }
            String code = remaining.isEmpty() ? BackendOperations.errorCode(failure) : "INTEGRITY_ROLLBACK_FAILED";
            for (Prepared p : prepared.repairs()) unresolved.add(p.work().issue().id() + ":" + code);
            boolean rescan = !attempted.isEmpty() || "INTEGRITY_REPORT_STALE".equals(code);
            if (rescan) reports.remove(prepared.token());
            return new RepairResult(0, List.copyOf(unresolved), Files.isDirectory(backup) ? backup : null,
                    List.copyOf(remaining), rescan);
        } finally {
            if (!attempted.isEmpty()) store.invalidateHistory();
        }
    }
    private static void backup(Path root, Path backup, Path source, Set<Path> saved) throws IOException {
        if (saved.contains(source) || Files.notExists(source)) return;
        Path output = CollectionFiles.resolve(backup, CollectionFiles.relative(root, source));
        Files.createDirectories(output.getParent()); Files.copy(source, output, StandardCopyOption.COPY_ATTRIBUTES);
        saved.add(source);
    }
    private static boolean markerMatches(Path marker, Path raw, Path head) throws IOException {
        if (!Files.exists(marker)) return true;
        if (!Files.isRegularFile(marker) || Files.size(marker) > 512 || !Files.isRegularFile(head)) return false;
        var lines = Files.readAllLines(marker);
        if (lines.size() != 3) return false;
        if (lines.getFirst().equals("v1")) return true; // Legacy markers have no content digest.
        return lines.getFirst().equals("v2") && lines.get(1).equals(Files.size(raw) + ":" + CollectionFiles.digest(raw))
                && lines.get(2).equals(Files.size(head) + ":" + CollectionFiles.digest(head));
    }
    private static String signature(Path path) throws IOException {
        if (Files.notExists(path)) return "missing";
        if (!Files.isRegularFile(path) || Files.isSymbolicLink(path)) throw new CollectionOperationException("INTEGRITY_UNSAFE_FILE");
        return CollectionFiles.digest(path);
    }
    private static byte[] readImage(Path path, ImageKind kind) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Missing image");
        try (var in = Files.newInputStream(path)) {
            byte[] bytes = in.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1); validate(bytes, kind); return bytes;
        }
    }
    private static void validate(byte[] png, ImageKind kind) throws IOException {
        if (kind == ImageKind.SKIN || kind == ImageKind.SKULL_SKIN) CollectedPlayerImages.checkedSkin(png);
        else {
            int size = kind == ImageKind.HEAD || kind == ImageKind.SKULL_HEAD ? 96 : 8;
            if (kind == ImageKind.STAMP && png.length > 23 && png[19] == 96) size = 96;
            CollectedPlayerImages.checkedPreview(png, size);
        }
        var image = ImageIO.read(new ByteArrayInputStream(png));
        if (image == null) throw new IOException("Unreadable image");
        image.flush();
    }
    private static boolean validPhoto(Path path) throws IOException {
        if (Files.size(path) > 32 * 1024 * 1024) return false;
        try (var input = ImageIO.createImageInputStream(path.toFile())) {
            if (input == null) return false;
            var readers = ImageIO.getImageReaders(input); if (!readers.hasNext()) return false;
            var reader = readers.next();
            try { reader.setInput(input); int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w < 1 || h < 1 || (long) w * h > 32_000_000) return false;
                var decoded = reader.read(0); if (decoded == null) return false; decoded.flush(); return true;
            } finally { reader.dispose(); }
        } catch (IOException invalid) { return false; }
    }
    static String bytesHash(byte[] bytes) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
