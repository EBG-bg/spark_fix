// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Persistent completion records; callers verify content signatures before reusing them. */
final class StructureFinderScanCache implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("spark_fix/structure-cache");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int FORMAT = 1;
    private static final int DICTIONARY_FORMAT = 2;
    private static final int PARTS = 32;
    private static final int MAX_RECORDS = 100_000;
    private static final int MAX_HISTORY = 100_000;
    private static final int MAX_LINE_CHARS = 1_048_576;
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private static final long SAVE_DELAY_SECONDS = 5;
    private static final ScheduledExecutorService IO = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "spark_fix-structure-cache");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    record Entry(long chunk, Map<Long, String> content,
                 Map<String, List<StructureFinder.Detection>> scanned,
                 Map<String, Long> scannedAt, Set<String> dismissed) {
        Entry(long chunk, Map<Long, String> content, Map<String, List<StructureFinder.Detection>> scanned) {
            this(chunk, content, scanned, Map.of(), Set.of());
        }

        Entry {
            Objects.requireNonNull(content);
            Objects.requireNonNull(scanned);
            Objects.requireNonNull(scannedAt);
            Objects.requireNonNull(dismissed);
            if (content.isEmpty() || content.size() > 121 || scanned.size() > 256) {
                throw new IllegalArgumentException("Invalid structure cache record size");
            }
            var signatures = new LinkedHashMap<Long, String>();
            content.forEach((coordinate, signature) -> {
                if (coordinate == null || signature == null || signature.isEmpty() || signature.length() > 256) {
                    throw new IllegalArgumentException("Invalid chunk signature");
                }
                signatures.put(coordinate, signature);
            });
            var types = new LinkedHashMap<String, List<StructureFinder.Detection>>();
            scanned.forEach((type, detections) -> {
                if (type == null || type.isEmpty() || type.length() > 128 || detections == null
                        || detections.size() > 4096) {
                    throw new IllegalArgumentException("Invalid cached structure type");
                }
                var copy = new ArrayList<StructureFinder.Detection>(detections.size());
                for (var detection : detections) {
                    if (detection == null || !type.equals(detection.type()) || detection.pos() == null
                            || detection.bounds() == null || detection.similarity() < 0 || detection.similarity() > 100
                            || !validBounds(detection.bounds())) {
                        throw new IllegalArgumentException("Invalid cached structure detection");
                    }
                    copy.add(new StructureFinder.Detection(type, detection.pos().immutable(),
                            detection.bounds(), detection.similarity()));
                }
                types.put(type, List.copyOf(copy));
            });
            var times = new LinkedHashMap<String, Long>();
            long now = System.currentTimeMillis();
            for (String type : types.keySet()) {
                long timestamp = scannedAt.getOrDefault(type, now);
                if (timestamp < 0) throw new IllegalArgumentException("Invalid scan timestamp");
                times.put(type, timestamp);
            }
            var validDismissals = new HashSet<String>();
            for (var detections : types.values()) {
                for (var detection : detections) {
                    String key = detectionKey(detection);
                    if (dismissed.contains(key)) validDismissals.add(key);
                }
            }
            content = Map.copyOf(signatures);
            scanned = Map.copyOf(types);
            scannedAt = Map.copyOf(times);
            dismissed = Set.copyOf(validDismissals);
        }
    }

    /** User state is independent of the block signatures that may be invalidated. */
    record Observation(long firstDetectedAt, boolean dismissed) {
        Observation {
            if (firstDetectedAt < 0) throw new IllegalArgumentException("Invalid discovery timestamp");
        }
    }

    private final Path file;
    private final Path historyFile;
    private final Path historyRecoveryFile;
    private boolean historyReadable = true;
    private boolean historyRecoveryReadable = true;
    private final Path partsDirectory;
    private final String rules;
    private final ScheduledExecutorService io = IO;
    private final LinkedHashMap<Long, Entry> entries = new LinkedHashMap<>(128, 0.75F, true);
    private final LinkedHashMap<String, Observation> observations = new LinkedHashMap<>(128, 0.75F, true);
    private final Set<Long> removedDuringLoad = new HashSet<>();
    private final Map<Integer, LinkedHashMap<Long, Entry>> partitions = new HashMap<>();
    private final BitSet dirtyParts = new BitSet(PARTS);
    private boolean historyDirty;
    private boolean manifestSaved;
    private ScheduledFuture<?> pendingSave;
    private volatile boolean ready;
    private boolean closed;
    private long revision;
    private long savedRevision;

    StructureFinderScanCache(Path file, String rules) {
        this(file, rules, file.resolveSibling(file.getFileName() + ".history.jsonl.gz"));
    }

    StructureFinderScanCache(Path file, String rules, Path historyFile) {
        this.file = Objects.requireNonNull(file).toAbsolutePath().normalize();
        this.historyFile = Objects.requireNonNull(historyFile).toAbsolutePath().normalize();
        this.historyRecoveryFile = this.historyFile.resolveSibling(this.historyFile.getFileName() + ".pending");
        this.partsDirectory = this.file.resolveSibling(this.file.getFileName() + ".parts");
        this.rules = Objects.requireNonNull(rules);
        if (rules.length() > 4096) throw new IllegalArgumentException("Invalid cache rules identifier");
        io.execute(this::load);
    }

    boolean ready() {
        return ready;
    }

    synchronized Entry get(long chunk) {
        // Live discovery state is merged per detection when results are collected.
        Entry entry = entries.get(chunk);
        var partition = partitions.get(partition(chunk));
        if (partition != null) partition.get(chunk); // Retain the same LRU order inside each shard.
        return entry;
    }

    synchronized Observation observation(StructureFinder.Detection detection, long fallbackTime, boolean dismissed) {
        Observation stored = observations.get(detectionKey(detection));
        return stored == null ? new Observation(Math.max(0, fallbackTime), dismissed) : stored;
    }

    synchronized void remember(Collection<StructureFinder.Detection> detections, long discoveredAt, boolean dismissed) {
        if (closed) return;
        boolean changed = false;
        for (var detection : detections) {
            changed |= mergeObservation(observations, detectionKey(detection), new Observation(discoveredAt, dismissed));
        }
        if (changed) {
            historyDirty = true;
            revision++;
            scheduleSave();
        }
    }

    synchronized void put(Entry entry) {
        if (closed) return;
        boolean historyChanged = rememberEntry(observations, entry);
        Entry previous = entries.put(entry.chunk(), entry);
        partitionEntries(partition(entry.chunk())).put(entry.chunk(), entry);
        historyDirty |= historyChanged;
        if (!entry.equals(previous) || historyChanged) {
            if (!entry.equals(previous)) dirtyParts.set(partition(entry.chunk()));
            while (entries.size() > MAX_RECORDS) {
                long oldest = entries.keySet().iterator().next();
                entries.remove(oldest);
                partitionEntries(partition(oldest)).remove(oldest);
                dirtyParts.set(partition(oldest));
            }
            revision++;
            scheduleSave();
        }
    }

    synchronized void remove(long chunk) {
        if (closed) return;
        boolean removed = entries.remove(chunk) != null;
        var part = partitions.get(partition(chunk));
        if (part != null) part.remove(chunk);
        if (!ready) removed |= removedDuringLoad.add(chunk);
        if (removed) {
            dirtyParts.set(partition(chunk));
            revision++;
            scheduleSave();
        }
    }

    synchronized void dismiss(Collection<StructureFinder.Detection> detections) {
        if (closed || detections.isEmpty()) return;
        remember(detections, System.currentTimeMillis(), true);
    }

    static String detectionKey(StructureFinder.Detection detection) {
        BlockPos pos = detection.pos();
        return detection.type() + ':' + pos.getX() + ',' + pos.getY() + ',' + pos.getZ();
    }

    CompletableFuture<Void> flushAsync() {
        synchronized (this) {
            if (closed) return CompletableFuture.completedFuture(null);
            if (pendingSave != null) pendingSave.cancel(false);
            pendingSave = null;
            return CompletableFuture.runAsync(this::save, io);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (pendingSave != null) pendingSave.cancel(false);
        pendingSave = null;
        io.execute(this::save);
    }

    static void shutdown() {
        IO.shutdown();
        boolean interrupted = false;
        while (!IO.isTerminated()) {
            try {
                if (!IO.awaitTermination(1, TimeUnit.MINUTES)) {
                    LOGGER.warn("Waiting for Structure Finder scan cache to finish saving during shutdown");
                }
            } catch (InterruptedException exception) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void scheduleSave() {
        if (pendingSave == null || pendingSave.isDone()) {
            pendingSave = io.schedule(this::save, SAVE_DELAY_SECONDS, TimeUnit.SECONDS);
        }
    }

    private void load() {
        var loaded = new LinkedHashMap<Long, Entry>(128, 0.75F, true);
        var originalHistory = loadHistory(historyFile);
        var pendingHistory = loadHistory(historyRecoveryFile);
        historyReadable = originalHistory.complete();
        historyRecoveryReadable = pendingHistory.complete();
        var history = originalHistory.entries();
        pendingHistory.entries().forEach((key, state) -> mergeObservation(history, key, state));
        boolean sharded = false;
        if (Files.isRegularFile(file)) {
            try (var input = new LimitedInputStream(new GZIPInputStream(Files.newInputStream(file)));
                 var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
                String headerLine = readLine(reader);
                JsonObject header = JsonParser.parseString(headerLine == null ? "{}" : headerLine).getAsJsonObject();
                sharded = header.has("format") && header.get("format").getAsInt() == 2
                        && header.has("parts") && header.get("parts").getAsInt() == PARTS
                        && header.has("rules") && rules.equals(header.get("rules").getAsString());
                if (header.has("format") && header.get("format").getAsInt() == FORMAT
                        && header.has("rules") && rules.equals(header.get("rules").getAsString())) {
                    String line;
                    int malformed = 0;
                    while ((line = readLine(reader)) != null) {
                        try {
                            Entry entry = decode(JsonParser.parseString(line).getAsJsonObject());
                            loaded.put(entry.chunk(), entry);
                            trim(loaded);
                        } catch (RuntimeException exception) {
                            malformed++;
                        }
                    }
                    if (malformed != 0) LOGGER.warn("Ignored {} invalid Structure Finder cache records", malformed);
                }
            } catch (IOException | RuntimeException exception) {
                LOGGER.warn("Could not fully read Structure Finder scan cache {}; valid records remain available",
                        file.getFileName(), exception);
            }
        }
        if (sharded) for (int part = 0; part < PARTS; part++) loadPart(part, loaded);
        synchronized (this) {
            manifestSaved = sharded;
            // Migrate old per-chunk timestamps/flags before accepting newly produced state.
            boolean migrated = false;
            for (Entry entry : loaded.values()) migrated |= rememberEntry(history, entry);
            for (var state : observations.entrySet()) mergeObservation(history, state.getKey(), state.getValue());
            observations.clear();
            observations.putAll(history);
            // Records produced during asynchronous loading take precedence over the file.
            removedDuringLoad.forEach(loaded::remove);
            removedDuringLoad.clear();
            loaded.putAll(entries);
            entries.clear();
            entries.putAll(loaded);
            trim(entries);
            partitions.clear();
            for (Entry entry : entries.values()) partitionEntries(partition(entry.chunk())).put(entry.chunk(), entry);
            if (!sharded) dirtyParts.set(0, PARTS);
            historyDirty |= migrated || pendingHistory.exists();
            if (migrated || pendingHistory.exists() || !sharded && !loaded.isEmpty()) {
                // A read-only migration must survive close or a switch to another rules file.
                revision++;
                if (!closed) scheduleSave();
            }
            ready = true;
        }
    }

    private static int partition(long chunk) {
        // Adjacent 32x32 chunk regions normally dirty only one shard during exploration.
        int hash = Integer.rotateLeft(ChunkPos.getX(chunk) >> 5, 16) ^ (ChunkPos.getZ(chunk) >> 5);
        hash ^= hash >>> 16;
        hash *= 0x7feb352d;
        hash ^= hash >>> 15;
        return hash & (PARTS - 1);
    }

    private LinkedHashMap<Long, Entry> partitionEntries(int part) {
        return partitions.computeIfAbsent(part, ignored -> new LinkedHashMap<>(64, 0.75f, true));
    }

    private Path partFile(int part) { return partsDirectory.resolve(Integer.toString(part) + ".jsonl.gz"); }

    private void loadPart(int part, LinkedHashMap<Long, Entry> loaded) {
        Path source = partFile(part);
        if (!Files.isRegularFile(source)) return;
        try (var input = new LimitedInputStream(new GZIPInputStream(Files.newInputStream(source)), MAX_BYTES / PARTS);
             var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String line = readLine(reader);
            JsonObject header = JsonParser.parseString(line == null ? "{}" : line).getAsJsonObject();
            int format = header.has("format") ? header.get("format").getAsInt() : -1;
            if (format != FORMAT && format != DICTIONARY_FORMAT
                    || !header.has("rules") || !rules.equals(header.get("rules").getAsString())) {
                throw new IOException("Unsupported structure cache shard header");
            }
            List<String> dictionary = new ArrayList<>();
            int malformed = 0;
            while ((line = readLine(reader)) != null) {
                JsonObject object;
                try { object = JsonParser.parseString(line).getAsJsonObject(); }
                catch (RuntimeException exception) {
                    // A corrupt dictionary row can shift all subsequent identifiers.
                    if (format == DICTIONARY_FORMAT) throw new IOException("Invalid cache dictionary stream", exception);
                    malformed++;
                    continue;
                }
                if (format == DICTIONARY_FORMAT && object.has("signature")) {
                    try {
                        JsonElement value = object.get("signature");
                        if (object.size() != 2 || !object.has("id") || !object.get("id").isJsonPrimitive()
                                || !object.get("id").getAsJsonPrimitive().isNumber()
                                || object.get("id").getAsBigDecimal().intValueExact() != dictionary.size()
                                || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                                || dictionary.size() >= MAX_RECORDS) throw new IllegalArgumentException("Invalid signature dictionary");
                        String signature = value.getAsString();
                        if (signature.isEmpty() || signature.length() > 256) throw new IllegalArgumentException("Invalid signature");
                        dictionary.add(signature);
                    } catch (RuntimeException exception) { throw new IOException("Invalid signature dictionary entry", exception); }
                    continue;
                }
                try {
                    Entry entry = decode(object, format == DICTIONARY_FORMAT ? dictionary : null);
                    if (partition(entry.chunk()) != part) throw new IllegalArgumentException("Wrong cache shard");
                    loaded.put(entry.chunk(), entry);
                    trim(loaded);
                } catch (RuntimeException exception) { malformed++; }
            }
            if (malformed != 0) LOGGER.warn("Ignored {} invalid Structure Finder records in shard {}", malformed, part);
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("Could not fully read Structure Finder shard {}; other shards remain available", source.getFileName(), exception);
        }
    }

    private void save() {
        Map<Integer, List<Entry>> snapshot = new LinkedHashMap<>();
        Map<String, Observation> history;
        long savingRevision;
        boolean writeManifest;
        synchronized (this) {
            pendingSave = null;
            if (revision == savedRevision) return;
            for (int part = dirtyParts.nextSetBit(0); part >= 0; part = dirtyParts.nextSetBit(part + 1)) {
                var contents = partitions.get(part);
                snapshot.put(part, contents == null ? List.of() : new ArrayList<>(contents.values()));
            }
            dirtyParts.clear();
            history = historyDirty ? new LinkedHashMap<>(observations) : null;
            historyDirty = false;
            savingRevision = revision;
            writeManifest = !manifestSaved;
        }
        long started = System.nanoTime();
        boolean failed = true;
        try {
            if (history != null) saveHistory(history);
            for (var shard : snapshot.entrySet()) savePart(shard.getKey(), shard.getValue());
            if (writeManifest) {
                JsonObject header = new JsonObject();
                header.addProperty("format", 2);
                header.addProperty("parts", PARTS);
                header.addProperty("rules", rules);
                writeCompressed(file, List.of(GSON.toJson(header)));
            }
            synchronized (this) {
                manifestSaved = true;
                savedRevision = savingRevision;
                if (!closed && revision != savedRevision) scheduleSave();
            }
            failed = false;
        } catch (IOException | RuntimeException exception) {
            LOGGER.warn("Could not save Structure Finder scan cache {}; preserving prior shard files", file.getFileName(), exception);
            synchronized (this) {
                for (int part : snapshot.keySet()) dirtyParts.set(part);
                historyDirty |= history != null;
                if (!closed && revision != savedRevision) scheduleSave();
            }
        } finally {
            RuntimeMetrics.record("structure.cache_save", started, failed);
            RuntimeMetrics.add("structure.cache_shards_written", failed ? 0 : snapshot.size());
        }
    }

    private void savePart(int part, List<Entry> snapshot) throws IOException {
        JsonObject header = new JsonObject();
        header.addProperty("format", DICTIONARY_FORMAT);
        header.addProperty("rules", rules);
        String headerLine = GSON.toJson(header);
        long remaining = MAX_BYTES / PARTS - headerLine.getBytes(StandardCharsets.UTF_8).length - 1;
        List<String> entries = new ArrayList<>();
        Map<String, Integer> dictionary = new LinkedHashMap<>();
        List<String> definitions = new ArrayList<>();
        long references = 0;
        for (int i = snapshot.size() - 1; i >= 0; i--) {
            Entry entry = snapshot.get(i);
            List<String> added = new ArrayList<>();
            List<String> newDefinitions = new ArrayList<>();
            long length = 0;
            for (String signature : entry.content().values()) {
                if (dictionary.containsKey(signature)) continue;
                dictionary.put(signature, dictionary.size());
                added.add(signature);
                JsonObject definition = new JsonObject();
                definition.addProperty("id", dictionary.get(signature));
                definition.addProperty("signature", signature);
                String definitionLine = GSON.toJson(definition);
                newDefinitions.add(definitionLine);
                length += definitionLine.getBytes(StandardCharsets.UTF_8).length + 1;
            }
            String line = GSON.toJson(encode(entry, dictionary));
            length += line.getBytes(StandardCharsets.UTF_8).length + 1;
            if (line.length() > MAX_LINE_CHARS || length > remaining) {
                added.forEach(dictionary::remove);
                continue;
            }
            remaining -= length;
            definitions.addAll(newDefinitions);
            entries.add(line);
            references += entry.content().size();
        }
        List<String> lines = new ArrayList<>(entries.size() + definitions.size() + 1);
        lines.add(headerLine);
        lines.addAll(definitions);
        for (int i = entries.size() - 1; i >= 0; i--) lines.add(entries.get(i));
        writeCompressed(partFile(part), lines);
        RuntimeMetrics.add("structure.cache_signature_references", references);
        RuntimeMetrics.add("structure.cache_unique_signatures", dictionary.size());
    }

    private static void writeCompressed(Path destination, List<String> lines) throws IOException {
        Files.createDirectories(destination.getParent());
        Path temporary = Files.createTempFile(destination.getParent(), destination.getFileName().toString(), ".tmp");
        try {
            try (var writer = new BufferedWriter(new OutputStreamWriter(
                    new GZIPOutputStream(Files.newOutputStream(temporary)), StandardCharsets.UTF_8))) {
                for (String line : lines) { writer.write(line); writer.write('\n'); }
            }
            long bytes = Files.size(temporary);
            try {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
            RuntimeMetrics.add("structure.cache_bytes_written", bytes);
        } finally { Files.deleteIfExists(temporary); }
    }

    private static boolean mergeObservation(LinkedHashMap<String, Observation> history,
                                            String key, Observation incoming) {
        Observation previous = history.get(key);
        Observation merged = previous == null ? incoming : new Observation(
                Math.min(previous.firstDetectedAt(), incoming.firstDetectedAt()), previous.dismissed() || incoming.dismissed());
        if (merged.equals(previous)) return false;
        history.put(key, merged);
        while (history.size() > MAX_HISTORY) history.remove(history.keySet().iterator().next());
        return true;
    }

    private static boolean rememberEntry(LinkedHashMap<String, Observation> history, Entry entry) {
        boolean changed = false;
        for (var type : entry.scanned().entrySet()) {
            long discovered = Math.min(System.currentTimeMillis(), entry.scannedAt().get(type.getKey()));
            for (var detection : type.getValue()) {
                String key = detectionKey(detection);
                changed |= mergeObservation(history, key, new Observation(discovered, entry.dismissed().contains(key)));
            }
        }
        return changed;
    }

    private record HistoryRead(LinkedHashMap<String, Observation> entries, boolean complete, boolean exists) { }

    private HistoryRead loadHistory(Path source) {
        var history = new LinkedHashMap<String, Observation>(128, 0.75F, true);
        if (Files.notExists(source)) return new HistoryRead(history, true, false);
        boolean complete = true;
        try (var input = new LimitedInputStream(new GZIPInputStream(Files.newInputStream(source)));
             var reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            String header = readLine(reader);
            if (header == null || JsonParser.parseString(header).getAsJsonObject().get("format").getAsInt() != 1) {
                throw new IOException("Unsupported discovery history format");
            }
            String line;
            int malformed = 0;
            while ((line = readLine(reader)) != null) {
                try {
                    var item = JsonParser.parseString(line).getAsJsonArray();
                    String key = item.get(0).getAsString();
                    if (item.size() != 3 || key.isEmpty() || key.length() > 192) throw new IllegalArgumentException();
                    mergeObservation(history, key, new Observation(item.get(1).getAsLong(), item.get(2).getAsBoolean()));
                } catch (RuntimeException exception) { malformed++; }
            }
            if (malformed != 0) {
                complete = false;
                LOGGER.warn("Preserving {} invalid Structure Finder discovery records in {}", malformed, source.getFileName());
            }
        } catch (IOException | RuntimeException exception) {
            complete = false;
            LOGGER.warn("Could not fully read Structure Finder discovery history {}; valid records remain available",
                    source.getFileName(), exception);
        }
        return new HistoryRead(history, complete, true);
    }

    private void saveHistory(Map<String, Observation> history) throws IOException {
        if (!historyReadable) {
            // Recheck transient failures before committing. A still unreadable original
            // stays untouched; new observations go to a separately recoverable overlay.
            var reread = loadHistory(historyFile);
            historyReadable = reread.complete();
            var merged = reread.entries();
            history.forEach((key, state) -> mergeObservation(merged, key, state));
            history = merged;
            synchronized (this) {
                reread.entries().forEach((key, state) -> mergeObservation(observations, key, state));
            }
        }
        if (!historyRecoveryReadable) {
            Path backup = historyRecoveryFile.resolveSibling(historyRecoveryFile.getFileName()
                    + ".unreadable-" + java.util.UUID.randomUUID());
            Files.copy(historyRecoveryFile, backup, StandardCopyOption.COPY_ATTRIBUTES);
            historyRecoveryReadable = true;
            LOGGER.warn("Preserved unreadable discovery recovery data at {}", backup);
        }
        writeHistory(historyReadable ? historyFile : historyRecoveryFile, history);
        if (historyReadable) Files.deleteIfExists(historyRecoveryFile);
    }

    private static void writeHistory(Path destination, Map<String, Observation> history) throws IOException {
        Files.createDirectories(destination.getParent());
        Path temporary = Files.createTempFile(destination.getParent(), "discovery-", ".tmp");
        try {
            try (var writer = new BufferedWriter(new OutputStreamWriter(
                    new GZIPOutputStream(Files.newOutputStream(temporary)), StandardCharsets.UTF_8))) {
                writer.write("{\"format\":1}\n");
                for (var state : history.entrySet()) {
                    var item = new JsonArray();
                    item.add(state.getKey());
                    item.add(state.getValue().firstDetectedAt());
                    item.add(state.getValue().dismissed());
                    writer.write(GSON.toJson(item));
                    writer.write('\n');
                }
            }
            try {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temporary); }
    }

    private static JsonObject encode(Entry entry, Map<String, Integer> dictionary) {
        var object = new JsonObject();
        object.addProperty("chunk", entry.chunk());
        var content = new JsonObject();
        entry.content().forEach((chunk, signature) -> content.addProperty(Long.toString(chunk), dictionary.get(signature)));
        object.add("content", content);
        var types = new JsonObject();
        entry.scanned().forEach((type, detections) -> {
            var items = new JsonArray();
            for (var detection : detections) {
                var item = new JsonArray();
                item.add(detection.pos().getX());
                item.add(detection.pos().getY());
                item.add(detection.pos().getZ());
                item.add(detection.bounds().minX);
                item.add(detection.bounds().minY);
                item.add(detection.bounds().minZ);
                item.add(detection.bounds().maxX);
                item.add(detection.bounds().maxY);
                item.add(detection.bounds().maxZ);
                item.add(detection.similarity());
                items.add(item);
            }
            types.add(type, items);
        });
        object.add("scanned", types);
        var scannedAt = new JsonObject();
        entry.scannedAt().forEach(scannedAt::addProperty);
        object.add("scannedAt", scannedAt);
        var dismissed = new JsonArray();
        entry.dismissed().forEach(dismissed::add);
        object.add("dismissed", dismissed);
        return object;
    }

    private static Entry decode(JsonObject object) {
        return decode(object, null);
    }

    private static Entry decode(JsonObject object, List<String> dictionary) {
        long chunk = object.get("chunk").getAsLong();
        var content = new LinkedHashMap<Long, String>();
        if (object.getAsJsonObject("content").size() > 121
                || object.getAsJsonObject("scanned").size() > 256) {
            throw new IllegalArgumentException("Invalid cache record size");
        }
        for (var signature : object.getAsJsonObject("content").entrySet()) {
            String value;
            if (dictionary == null) value = signature.getValue().getAsString();
            else {
                JsonElement reference = signature.getValue();
                if (!reference.isJsonPrimitive() || !reference.getAsJsonPrimitive().isNumber())
                    throw new IllegalArgumentException("Invalid signature reference");
                int id = reference.getAsBigDecimal().intValueExact();
                if (id < 0 || id >= dictionary.size()) throw new IllegalArgumentException("Unknown signature reference");
                value = dictionary.get(id);
            }
            content.put(Long.parseLong(signature.getKey()), value);
        }
        var scanned = new LinkedHashMap<String, List<StructureFinder.Detection>>();
        for (var type : object.getAsJsonObject("scanned").entrySet()) {
            var detections = new ArrayList<StructureFinder.Detection>();
            if (type.getValue().getAsJsonArray().size() > 4096) {
                throw new IllegalArgumentException("Too many cached detections");
            }
            for (JsonElement element : type.getValue().getAsJsonArray()) {
                var item = element.getAsJsonArray();
                if (item.size() != 10) throw new IllegalArgumentException("Invalid detection fields");
                var pos = new BlockPos(item.get(0).getAsInt(), item.get(1).getAsInt(), item.get(2).getAsInt());
                double minX = item.get(3).getAsDouble();
                double minY = item.get(4).getAsDouble();
                double minZ = item.get(5).getAsDouble();
                double maxX = item.get(6).getAsDouble();
                double maxY = item.get(7).getAsDouble();
                double maxZ = item.get(8).getAsDouble();
                if (minX > maxX || minY > maxY || minZ > maxZ) {
                    throw new IllegalArgumentException("Invalid detection bounds");
                }
                var bounds = new AABB(minX, minY, minZ, maxX, maxY, maxZ);
                detections.add(new StructureFinder.Detection(type.getKey(), pos, bounds, item.get(9).getAsInt()));
            }
            scanned.put(type.getKey(), detections);
        }
        var times = new LinkedHashMap<String, Long>();
        if (object.has("scannedAt")) {
            for (var time : object.getAsJsonObject("scannedAt").entrySet()) {
                times.put(time.getKey(), time.getValue().getAsLong());
            }
        }
        var dismissed = new HashSet<String>();
        if (object.has("dismissed")) {
            for (var value : object.getAsJsonArray("dismissed")) dismissed.add(value.getAsString());
        }
        return new Entry(chunk, content, scanned, times, dismissed);
    }

    private static boolean validBounds(AABB bounds) {
        return Double.isFinite(bounds.minX) && Double.isFinite(bounds.minY) && Double.isFinite(bounds.minZ)
                && Double.isFinite(bounds.maxX) && Double.isFinite(bounds.maxY) && Double.isFinite(bounds.maxZ);
    }

    private static void trim(LinkedHashMap<Long, Entry> entries) {
        while (entries.size() > MAX_RECORDS) entries.remove(entries.keySet().iterator().next());
    }

    private static String readLine(BufferedReader reader) throws IOException {
        var line = new StringBuilder();
        int character;
        while ((character = reader.read()) != -1 && character != '\n') {
            if (line.length() >= MAX_LINE_CHARS) throw new IOException("Structure cache line exceeds limit");
            if (character != '\r') line.append((char) character);
        }
        return character == -1 && line.isEmpty() ? null : line.toString();
    }

    private static final class LimitedInputStream extends FilterInputStream {
        private long count;
        private final long limit;

        LimitedInputStream(InputStream input) {
            this(input, MAX_BYTES);
        }

        LimitedInputStream(InputStream input, long limit) {
            super(input);
            this.limit = limit;
        }

        @Override
        public int read() throws IOException {
            int value = in.read();
            if (value != -1 && ++count > limit) throw new IOException("Structure cache exceeds limit");
            return value;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            int read = in.read(buffer, offset, (int) Math.min(length, limit - count + 1));
            if (read > 0 && (count += read) > limit) throw new IOException("Structure cache exceeds limit");
            return read;
        }
    }
}
