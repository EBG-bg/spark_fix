package dev.codex.spark_fix;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** All methods run on the collector's disk queue. Preview never changes the live collection. */
final class CollectionArchiveTransfer {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_MANIFEST = 16 * 1024 * 1024;
    record Exported(Path file, int files, long bytes, List<String> missingPhotos) { }
    static final class PreviewRequest {
        private final String token = UUID.randomUUID().toString();
        private final Path archive;
        private volatile boolean cancelled;

        PreviewRequest(Path archive) {
            this.archive = archive.toAbsolutePath().normalize();
        }

        static Path parsePath(String input) {
            String path = input.strip();
            if (path.length() >= 2 && path.startsWith("\"") && path.endsWith("\""))
                path = path.substring(1, path.length() - 1);
            if (path.isBlank() || path.indexOf('"') >= 0)
                throw new InvalidPathException(input, "Invalid archive path");
            return Path.of(path).toAbsolutePath().normalize();
        }

        boolean matches(ImportPreview preview, String input) {
            if (cancelled || preview == null || !token.equals(preview.token())) return false;
            try { return archive.equals(parsePath(input)); }
            catch (InvalidPathException invalid) { return false; }
        }

        void cancel() { cancelled = true; }
        void check() {
            if (cancelled) throw new java.util.concurrent.CancellationException("Import preview cancelled");
        }
    }
    record Conflict(String kind, String identity, String resolution) { }
    record ImportPreview(String token, int files, long bytes, List<Conflict> conflicts, List<String> missingPhotos) { }
    record Imported(Path backup, int files, List<Conflict> conflicts) { }
    private record Entry(String path, long size, String sha256, long modified) { }
    private record Manifest(int format, List<Entry> files, List<String> missingPhotos) { }
    private record Recovery(String staging, String previous) { }
    private record Preview(ImportPreview info, Path workspace, Path staged, Path photos, CollectionFiles.ImportFingerprint fingerprint,
                           String stagedFingerprint, String photosFingerprint) { }
    private final Path root, screenshots, backups;
    private Preview pending;

    CollectionArchiveTransfer(Path root, Path screenshots) {
        this.root = root.toAbsolutePath().normalize();
        this.screenshots = screenshots.toAbsolutePath().normalize();
        backups = this.root.resolveSibling("collection-backups");
    }

    Exported exportArchive(Path destination) throws IOException {
        recover(root);
        destination = destination.toAbsolutePath().normalize();
        if (destination.startsWith(root) || destination.startsWith(screenshots))
            throw new CollectionOperationException("ARCHIVE_OUTPUT_INSIDE_SOURCE");
        if (Files.exists(destination)) throw new CollectionOperationException("ARCHIVE_OUTPUT_EXISTS");
        var sources = new LinkedHashMap<String, Path>();
        for (Path file : CollectionFiles.files(root)) sources.put("collected/" + CollectionFiles.relative(root, file), file);
        var missing = new ArrayList<String>();
        for (String photo : CollectedPlayerStore.referencedPhotos(root)) {
            Path source = CollectionFiles.resolve(screenshots, photo);
            if (Files.notExists(source)) { missing.add(photo); continue; }
            if (!Files.isRegularFile(source)) throw new CollectionOperationException("ARCHIVE_PHOTO_UNREADABLE");
            sources.put("photos/" + photo, source);
        }
        if (sources.size() > CollectionFiles.MAX_FILES) throw new CollectionOperationException("ARCHIVE_TOO_LARGE");
        var entries = new ArrayList<Entry>();
        Set<String> names = new HashSet<>();
        long bytes = 0;
        for (var source : sources.entrySet()) {
            CollectionFiles.validatePath(source.getKey());
            if (!names.add(source.getKey().toLowerCase(Locale.ROOT)))
                throw new CollectionOperationException("ARCHIVE_INVALID_ENTRY");
            long size = Files.size(source.getValue());
            bytes += size;
            checkSize(false, size, bytes);
            entries.add(new Entry(source.getKey(), size, CollectionFiles.digest(source.getValue()),
                    Math.max(0, Files.getLastModifiedTime(source.getValue()).toMillis())));
        }
        byte[] manifest = JSON.toJson(new Manifest(1, entries, List.copyOf(missing))).getBytes(StandardCharsets.UTF_8);
        checkSize(true, manifest.length, bytes + manifest.length);
        Files.createDirectories(destination.getParent());
        Path temporary = Files.createTempFile(destination.getParent(), ".collection-export-", ".tmp");
        try {
            try (var zip = new ZipOutputStream(Files.newOutputStream(temporary), StandardCharsets.UTF_8)) {
                put(zip, "manifest.json", manifest);
                for (Entry entry : entries) {
                    ZipEntry item = new ZipEntry(entry.path()); item.setTime(entry.modified());
                    zip.putNextEntry(item);
                    if (Files.copy(sources.get(entry.path()), zip) != entry.size())
                        throw new CollectionOperationException("ARCHIVE_SOURCE_CHANGED");
                    zip.closeEntry();
                    if (!CollectionFiles.digest(sources.get(entry.path())).equals(entry.sha256()))
                        throw new CollectionOperationException("ARCHIVE_SOURCE_CHANGED");
                }
            }
            // Ordinary move does not replace a user file created while the ZIP was being built.
            Files.move(temporary, destination);
            return new Exported(destination, entries.size(), bytes, List.copyOf(missing));
        } finally { Files.deleteIfExists(temporary); }
    }

    ImportPreview preview(Path archive) throws IOException {
        return preview(new PreviewRequest(archive));
    }

    ImportPreview preview(PreviewRequest request) throws IOException {
        request.check();
        recover(root);
        discardPreview();
        Files.createDirectories(backups);
        Path work = Files.createTempDirectory(backups, "work-");
        try {
            Path incoming = work.resolve("incoming");
            Manifest manifest = unpack(request, incoming);
            request.check();
            Path imported = incoming.resolve("collected");
            Files.createDirectories(imported);
            // Parse every player catalog before building a staged view.
            CollectedPlayerStore.referencedPhotos(imported);
            var before = CollectionFiles.importFingerprint(root, request::check);
            Path staged = work.resolve("next");
            CollectionFiles.copyTree(root, staged, request::check);
            request.check();
            var conflicts = new ArrayList<Conflict>();
            var photoNames = new HashMap<String, String>();
            Path photos = work.resolve("photos");
            Files.createDirectories(photos);
            for (Path photo : CollectionFiles.files(incoming.resolve("photos"))) {
                request.check();
                String name = photo.getFileName().toString();
                if (!CollectedPlayerStore.screenshotName(name) || !photo.getParent().equals(incoming.resolve("photos")))
                    throw new CollectionOperationException("ARCHIVE_INVALID_PHOTO");
                Path existing = CollectionFiles.resolve(screenshots, name);
                if (Files.exists(existing) && !CollectionFiles.digest(existing).equals(CollectionFiles.digest(photo))) {
                    String renamed = "collection-" + CollectionFiles.digest(photo) + ".png";
                    conflicts.add(new Conflict("PHOTO", name, "RENAME_IMPORTED:" + renamed));
                    photoNames.put(name, renamed);
                    name = renamed;
                }
                Path output = CollectionFiles.resolve(photos, name);
                if (Files.notExists(output)) Files.copy(photo, output);
                else if (Files.mismatch(photo, output) != -1) throw new CollectionOperationException("ARCHIVE_PHOTO_CONFLICT");
            }
            CollectedPlayerStore.remapImportedPhotos(imported, photoNames);
            boolean empty;
            try (var existing = Files.list(staged)) { empty = existing.findAny().isEmpty(); }
            // A restore into an empty collection must not add directory levels on every round trip.
            if (empty) CollectionFiles.copyTree(imported, staged, request::check);
            else mergeInto(staged, imported, conflicts, request);
            request.check();
            // Re-read the merged result, including all index aliases and catalog validation.
            var stagedStore = new CollectedPlayerStore(staged);
            for (var server : stagedStore.servers()) {
                request.check();
                stagedStore.snapshot(server.server());
                CollectionSidecar.validate(stagedStore, server.server());
            }
            var missing = new TreeSet<String>();
            for (String photo : CollectedPlayerStore.referencedPhotos(staged)) {
                if (!Files.isRegularFile(CollectionFiles.resolve(photos, photo))
                        && !Files.isRegularFile(CollectionFiles.resolve(screenshots, photo))) missing.add(photo);
            }
            if (!before.equals(CollectionFiles.importFingerprint(root, request::check)))
                throw new CollectionOperationException("ARCHIVE_PREVIEW_STALE");
            ImportPreview info = new ImportPreview(request.token, manifest.files().size(),
                    manifest.files().stream().mapToLong(Entry::size).sum(), List.copyOf(conflicts), List.copyOf(missing));
            Preview ready = new Preview(info, work, staged, photos, before,
                    CollectionFiles.previewFingerprint(staged, request::check),
                    CollectionFiles.previewFingerprint(photos, request::check));
            request.check();
            pending = ready;
            return info;
        } catch (IOException | RuntimeException failure) {
            try { CollectionFiles.removeWorkspace(work, backups); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    private static void mergeInto(Path staged, Path imported, List<Conflict> conflicts, PreviewRequest request) throws IOException {
        String prefix = "imports/" + UUID.randomUUID();
        // A deep top-level tree gets its own sibling instead of two more parent directories.
        // Use exactly the same mapping for server bindings and copied files.
        Map<String, String> siblings = new HashMap<>();
        for (Path file : CollectionFiles.files(imported)) {
            Path relative = imported.relativize(file);
            if (relative.getNameCount() - 1 + 2 > CollectionFiles.MAX_DEPTH)
                siblings.computeIfAbsent(relative.getName(0).toString(), key -> "import-" + UUID.randomUUID());
        }
        java.util.function.UnaryOperator<String> destination = relative -> {
            if (relative.isEmpty()) return prefix;
            int slash = relative.indexOf('/');
            String sibling = siblings.get(slash < 0 ? relative : relative.substring(0, slash));
            return sibling == null ? prefix + "/" + relative : sibling + (slash < 0 ? "" : relative.substring(slash));
        };
        var index = new CollectedServerIndex(staged);
        var targets = index.importPortable(imported, destination, conflicts);
        var store = new CollectedPlayerStore(staged);
        for (Path file : CollectionFiles.files(imported)) {
            request.check();
            if (file.getFileName().toString().equals("players.json"))
                store.prepareImportedCatalog(file, targets, Map.of(), conflicts);
        }
        CollectionFiles.copyTree(imported, staged, destination, request::check);
    }

    Imported apply(String token) throws IOException {
        Preview preview = pending;
        if (preview == null || !preview.info().token().equals(token)) throw new CollectionOperationException("ARCHIVE_PREVIEW_EXPIRED");
        try {
            recover(root);
            return commit(preview);
        } catch (IOException | RuntimeException failure) {
            try { discardPreview(); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    // The live collector refreshes timestamps even while the user reviews the preview.
    // Carry those updates into the verified staging copy without ignoring actual slot changes.
    private CollectionFiles.ImportFingerprint verifySource(Preview preview) throws IOException {
        var before = preview.fingerprint();
        var current = CollectionFiles.importFingerprint(root, null);
        if (!before.files().equals(current.files()) || !before.locations().keySet().equals(current.locations().keySet()))
            throw new CollectionOperationException("ARCHIVE_PREVIEW_STALE");
        for (var location : current.locations().entrySet()) {
            String name = location.getKey(), original = before.locations().get(name);
            if (original.equals(location.getValue())) continue;
            Path live = CollectionFiles.resolve(root, name);
            Path staged = CollectionFiles.resolve(preview.staged(), name);
            if (!original.equals(CollectionFiles.digest(staged)) || !CollectedHeadLocations.sameLocations(staged, live))
                throw new CollectionOperationException("ARCHIVE_PREVIEW_STALE");
            Files.copy(live, staged, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            if (!location.getValue().equals(CollectionFiles.digest(staged)))
                throw new CollectionOperationException("ARCHIVE_PREVIEW_STALE");
        }
        return current;
    }

    private Imported commit(Preview preview) throws IOException {
        if (!preview.stagedFingerprint().equals(CollectionFiles.fingerprint(preview.staged()))
                || !preview.photosFingerprint().equals(CollectionFiles.fingerprint(preview.photos())))
            throw new CollectionOperationException("ARCHIVE_PREVIEW_STALE");
        var verified = verifySource(preview);
        List<Path> photos = CollectionFiles.files(preview.photos());
        for (Path photo : photos) {
            Path target = CollectionFiles.resolve(screenshots, photo.getFileName().toString());
            if (Files.exists(target) && Files.mismatch(photo, target) != -1)
                throw new CollectionOperationException("ARCHIVE_PREVIEW_STALE");
        }
        Path backup = backups.resolve("before-import-" + System.currentTimeMillis() + "-" + UUID.randomUUID() + ".zip");
        exportArchive(backup);
        if (!verified.equals(CollectionFiles.importFingerprint(root, null)))
            throw new CollectionOperationException("ARCHIVE_PREVIEW_STALE");
        Files.createDirectories(screenshots);
        for (Path photo : photos) {
            Path target = CollectionFiles.resolve(screenshots, photo.getFileName().toString());
            if (Files.notExists(target)) Files.copy(photo, target);
            else if (Files.mismatch(photo, target) != -1) throw new CollectionOperationException("ARCHIVE_PREVIEW_STALE");
        }
        Files.createDirectories(root);
        Path previous = backups.resolve("before-" + UUID.randomUUID());
        Path marker = recoveryFile(root);
        CollectedPlayerStore.write(preview.staged().resolve(".import-receipt"),
                previous.getFileName().toString().getBytes(StandardCharsets.UTF_8));
        Recovery recovery = new Recovery(CollectionFiles.relative(backups, preview.staged()),
                previous.getFileName().toString());
        CollectedPlayerStore.write(marker, JSON.toJson(recovery).getBytes(StandardCharsets.UTF_8));
        try {
            CollectionFiles.move(root, previous);
            CollectionFiles.move(preview.staged(), root);
        } catch (IOException failure) {
            try { recover(root); } catch (IOException rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
        pending = null;
        try { Files.deleteIfExists(marker); }
        catch (IOException cleanup) { SparkFixClient.LOGGER.warn("Import committed; recovery marker retained", cleanup); }
        try { CollectionFiles.removeWorkspace(preview.workspace(), backups); }
        catch (IOException cleanup) { SparkFixClient.LOGGER.warn("Import committed; staging cleanup deferred", cleanup); }
        return new Imported(backup, preview.info().files(), preview.info().conflicts());
    }

    void discardPreview(PreviewRequest request) throws IOException {
        if (pending != null && pending.info().token().equals(request.token)) discardPreview();
    }

    void discardPreview() throws IOException {
        if (pending == null) return;
        CollectionFiles.removeWorkspace(pending.workspace(), backups);
        pending = null;
    }

    /** Must run before the first collector read, so an interrupted swap is never treated as an empty archive. */
    static void recover(Path collection) throws IOException {
        Path root = collection.toAbsolutePath().normalize(), marker = recoveryFile(root);
        if (Files.notExists(marker)) return;
        Recovery recovery = readJson(marker, Recovery.class, 16384);
        if (recovery == null || recovery.staging() == null || recovery.previous() == null
                || !recovery.staging().matches("work-[^/]+/next") || !recovery.previous().matches("before-[0-9a-f-]+"))
            throw new CollectionOperationException("ARCHIVE_RECOVERY_INVALID");
        Path backups = root.resolveSibling("collection-backups");
        Path previous = CollectionFiles.resolve(backups, recovery.previous());
        if (Files.notExists(root) && Files.isDirectory(previous)) CollectionFiles.move(previous, root);
        else if (Files.exists(root) && Files.exists(previous)) {
            Path receipt = root.resolve(".import-receipt");
            if (!Files.isRegularFile(receipt) || Files.size(receipt) > 128
                    || !Files.readString(receipt, StandardCharsets.UTF_8).equals(recovery.previous()))
                throw new CollectionOperationException("ARCHIVE_RECOVERY_CONFLICT");
        }
        else if (Files.notExists(root)) throw new CollectionOperationException("ARCHIVE_RECOVERY_MISSING");
        Files.delete(marker);
    }

    private static Path recoveryFile(Path root) { return root.resolveSibling("collection-import-recovery.json"); }

    static void checkSize(boolean manifest, long entrySize, long total) throws IOException {
        if (entrySize > (manifest ? MAX_MANIFEST : CollectionFiles.MAX_FILE) || total > CollectionFiles.MAX_TOTAL)
            throw new CollectionOperationException("ARCHIVE_TOO_LARGE");
    }

    private static Manifest unpack(PreviewRequest request, Path destination) throws IOException {
        Files.createDirectories(destination);
        Set<String> names = new HashSet<>();
        long total = 0;
        int count = 0;
        try (var zip = new ZipInputStream(Files.newInputStream(request.archive), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            byte[] buffer = new byte[65536];
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory() || !names.add(name.toLowerCase(Locale.ROOT))
                        || ++count > CollectionFiles.MAX_FILES + 1
                        || (!name.equals("manifest.json") && !name.startsWith("collected/") && !name.startsWith("photos/")))
                    throw new CollectionOperationException("ARCHIVE_INVALID_ENTRY");
                Path output = CollectionFiles.resolve(destination, name);
                // ZIP entries have a leading collected/ or photos/ component and a final file name.
                if (destination.relativize(output).getNameCount() > CollectionFiles.MAX_DEPTH + 2)
                    throw new CollectionOperationException("ARCHIVE_TOO_DEEP");
                Files.createDirectories(output.getParent());
                long size = 0;
                try (var stream = Files.newOutputStream(output, StandardOpenOption.CREATE_NEW)) {
                    int read;
                    while ((read = zip.read(buffer)) != -1) {
                        request.check();
                        size += read; total += read;
                        checkSize(name.equals("manifest.json"), size, total);
                        stream.write(buffer, 0, read);
                    }
                }
                zip.closeEntry();
            }
        }
        Manifest manifest = readJson(destination.resolve("manifest.json"), Manifest.class, MAX_MANIFEST);
        if (manifest == null || manifest.format() != 1 || manifest.files() == null || manifest.files().size() != count - 1)
            throw new CollectionOperationException("ARCHIVE_INVALID_MANIFEST");
        Set<String> declared = new HashSet<>();
        for (Entry entry : manifest.files()) {
            request.check();
            if (entry == null || entry.path() == null || entry.path().equals("manifest.json")
                    || !declared.add(entry.path().toLowerCase(Locale.ROOT)) || entry.size() < 0
                    || entry.modified() < 0 || entry.sha256() == null)
                throw new CollectionOperationException("ARCHIVE_INVALID_MANIFEST");
            Path file = CollectionFiles.resolve(destination, entry.path());
            if (!Files.isRegularFile(file) || Files.size(file) != entry.size()
                    || !CollectionFiles.digest(file).equals(entry.sha256()))
                throw new CollectionOperationException("ARCHIVE_CHECKSUM_MISMATCH");
            Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(entry.modified()));
        }
        return manifest;
    }

    private static <T> T readJson(Path file, Class<T> type, long limit) throws IOException {
        if (Files.size(file) > limit) throw new CollectionOperationException("ARCHIVE_TOO_LARGE");
        try (var input = Files.newBufferedReader(file, StandardCharsets.UTF_8)) { return JSON.fromJson(input, type); }
        catch (JsonParseException malformed) { throw new CollectionOperationException("ARCHIVE_INVALID_MANIFEST"); }
    }
    private static void put(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data); zip.closeEntry();
    }
}
