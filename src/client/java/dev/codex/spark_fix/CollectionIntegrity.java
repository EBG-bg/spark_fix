// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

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
    private record Image(String pixelHash, String byteHash, int size) {
        String signature() { return size + ":" + byteHash; }
    }
    private record Work(Issue issue, Path target, String before, Path source, String sourceBefore,
                        String url, String expected, boolean generateHead, Path marker, String markerBefore,
                        Path raw, String rawBefore, Path preview, String previewBefore) { }
    record Plan(String token, List<Work> work) { }
    private record Prepared(Work work, byte[] png) { }
    record PreparedPlan(String token, List<Prepared> repairs, List<String> unresolved) { }
    private record Stored(Report report, String serverKey, List<Work> work) { }
    private final LinkedHashMap<String, Stored> reports = new LinkedHashMap<>();

    Report inspect(CollectedPlayerStore store, Server server, Path screenshots) throws IOException {
        var issues = new ArrayList<Issue>();
        var work = new ArrayList<Work>();
        var players = store.activePlayers(server);
        var scan = new CollectionImageScan(store, server, players);
        for (Player player : players) {
            if (player.stamp() == null || player.stamp().photo() == null) continue;
            String file = player.stamp().photo();
            Path photo = CollectionFiles.resolve(screenshots, file);
            Kind problem = !Files.isRegularFile(photo) ? Kind.MISSING_PHOTO : validPhoto(photo) ? null : Kind.INVALID_PHOTO;
            if (problem != null) issues.add(new Issue(UUID.randomUUID().toString(), player.key(),
                    "screenshots/" + file, problem, false, false));
        }

        // Decode each PNG once. A missing original can use a matching file later in the archive.
        var originals = new ArrayList<Image>(scan.bundles.size());
        var needed = new HashSet<String>();
        for (var bundle : scan.bundles) {
            Image original = inspectImage(bundle.raw(), ImageKind.SKIN, true);
            originals.add(original);
            if (original == null && bundle.expected() != null) needed.add(bundle.expected());
        }
        Map<String, Path> donors = donors(scan, originals, needed);
        for (int i = 0; i < scan.bundles.size(); i++) {
            var bundle = scan.bundles.get(i);
            Path raw = bundle.raw(), head = bundle.head(), marker = bundle.markerPath();
            Image original = originals.get(i);
            Image preview = inspectImage(head, ImageKind.HEAD, marker != null);
            if (original == null) {
                Path donor = bundle.expected() == null ? null : donors.get(bundle.expected());
                add(store, issues, work, bundle.owner(), raw, Files.exists(raw) ? Kind.INVALID_ORIGINAL : Kind.MISSING_ORIGINAL,
                        donor, donor == null ? bundle.url() : null, bundle.expected(), false, marker, raw, head);
            }
            if (preview == null || original != null && marker != null
                    && !bundle.marker().matches(original.signature(), preview.signature())) {
                Kind kind = preview == null ? Files.exists(head) ? Kind.INVALID_PREVIEW : Kind.MISSING_PREVIEW : Kind.BUNDLE_MISMATCH;
                add(store, issues, work, bundle.owner(), head, kind, original == null ? null : raw, null,
                        original == null ? null : "p:" + original.pixelHash(), true, marker, raw, head);
            }
        }
        for (var portrait : scan.portraits) {
            if (inspectImage(portrait.path(), portrait.kind(), false) == null) {
                issues.add(new Issue(UUID.randomUUID().toString(), portrait.owner(),
                        CollectionFiles.relative(store.root(), portrait.path()), Kind.INVALID_PREVIEW, false, false));
            }
        }
        Report report = new Report(UUID.randomUUID().toString(), System.currentTimeMillis(), scan.size(), List.copyOf(issues));
        reports.put(report.token(), new Stored(report, server.key(), List.copyOf(work)));
        while (reports.size() > 4) reports.pollFirstEntry();
        return report;
    }

    private static Map<String, Path> donors(CollectionImageScan scan, List<Image> originals, Set<String> needed) {
        if (needed.isEmpty()) return Map.of();
        var result = new HashMap<String, Path>();
        for (int i = 0; i < originals.size() && !needed.isEmpty(); i++) {
            Image image = originals.get(i);
            if (image == null) continue;
            Path raw = scan.bundles.get(i).raw();
            String pixels = "p:" + image.pixelHash(), bytes = "b:" + image.byteHash();
            if (needed.remove(pixels)) result.put(pixels, raw);
            if (needed.remove(bytes)) result.put(bytes, raw);
        }
        return result;
    }

    private static void add(CollectedPlayerStore store, List<Issue> issues, List<Work> work, String player, Path target,
                            Kind kind, Path source, String url, String expected, boolean head, Path marker, Path raw, Path preview) throws IOException {
        Issue issue = new Issue(UUID.randomUUID().toString(), player, CollectionFiles.relative(store.root(), target), kind,
                source != null || url != null, source == null && url != null);
        issues.add(issue);
        if (!issue.repairable()) return;
        String rawBefore = signature(raw), previewBefore = signature(preview);
        String sourceBefore = source == null ? null : source.equals(raw) ? rawBefore : signature(source);
        work.add(new Work(issue, target, head ? previewBefore : rawBefore, source, sourceBefore, url, expected, head,
                marker, marker == null ? null : signature(marker), raw, rawBefore, preview, previewBefore));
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
                    png = readBytes(w.source());
                } else {
                    if (!allowNetwork || !java.net.Proxy.NO_PROXY.equals(proxy)) { unresolved.add(w.issue().id() + ":NETWORK_DISABLED"); continue; }
                    png = CollectedSkinDownload.fetch(java.net.URI.create(w.url()), request);
                    if (png == null) throw new CollectionOperationException("SKIN_SOURCE_UNAVAILABLE");
                }
                String pixels = "p:" + CollectedSkinHistory.pixelHash(CollectedPlayerImages.checkedSkin(png));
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
                byte[] encoded = marker.getBytes(StandardCharsets.UTF_8);
                // Rewriting an identical legacy marker could let an older copy in meta/ win by timestamp.
                if (!bytesHash(encoded).equals(w.markerBefore())) outputs.put(w.marker(), encoded);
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
    private static String signature(Path path) throws IOException {
        if (Files.notExists(path)) return "missing";
        if (!Files.isRegularFile(path) || Files.isSymbolicLink(path)) throw new CollectionOperationException("INTEGRITY_UNSAFE_FILE");
        return CollectionFiles.digest(path);
    }
    private static byte[] readBytes(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Missing image");
        try (var in = Files.newInputStream(path)) {
            return in.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1);
        }
    }

    private static byte[] checkedHeader(byte[] png, ImageKind kind) throws IOException {
        if (kind == ImageKind.SKIN) return CollectedPlayerImages.checkedSkin(png);
        boolean head = kind == ImageKind.HEAD || kind == ImageKind.STAMP && png.length > 23 && png[19] == 96;
        return CollectedPlayerImages.checkedPreview(png, head ? CollectedPlayerImages.HEAD_SIZE : CollectedPlayerImages.FACE_SIZE);
    }

    private static byte[] readImage(Path path, ImageKind kind) throws IOException {
        byte[] png = checkedHeader(readBytes(path), kind);
        CollectedPlayerImages.decode(png).flush();
        return png;
    }

    private static Image inspectImage(Path path, ImageKind kind, boolean digest) {
        try {
            byte[] png = checkedHeader(readBytes(path), kind);
            var image = CollectedPlayerImages.decode(png);
            try {
                String pixels = kind == ImageKind.SKIN ? CollectedSkinHistory.pixelHash(image) : null;
                return new Image(pixels, digest ? bytesHash(png) : null, png.length);
            } finally { image.flush(); }
        } catch (IOException invalid) {
            return null; // The caller distinguishes missing files from damaged ones.
        }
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
