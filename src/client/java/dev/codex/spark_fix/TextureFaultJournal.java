// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Bounded local evidence. Observations describe symptoms, never attribute blame to a mod. */
public final class TextureFaultJournal {
    public enum Kind { MISSING_QUAD_SPRITE, EMPTY_AFTER_RELOAD }
    public record Fault(String id, Kind kind, long firstSeen, long lastSeen, long observations,
                        long generation, ItemTextureDiagnostics.Item previous, ItemTextureDiagnostics.Item current,
                        List<String> previousPacks, List<String> currentPacks, Map<String, String> versions) { }
    private record FileData(int format, List<Fault> faults) { }
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_FAULTS = 48, MAX_BYTES = 4 * 1024 * 1024;
    private static final LinkedHashMap<String, Fault> FAULTS = new LinkedHashMap<>();
    private static final Map<String, String> CURRENT = new HashMap<>();
    private static final ScheduledExecutorService IO = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("spark-fix-texture-evidence").factory());
    private static Path file;
    private static ScheduledFuture<?> pending;
    private static boolean unreadable;
    private static long revision, savedRevision;
    private TextureFaultJournal() { }

    static synchronized void start(Path directory) {
        if (file != null) return;
        file = directory.resolve("item-texture-faults.json");
        IO.execute(() -> {
            long request = BackendOperations.begin("diagnostic.faults.load");
            try {
                List<Fault> prior = List.of();
                if (Files.exists(file)) {
                    if (Files.size(file) > MAX_BYTES) throw new IOException("Texture journal exceeds limit");
                    FileData data = JSON.fromJson(Files.readString(file), FileData.class);
                    if (data == null || data.format != 1 || data.faults == null || data.faults.size() > MAX_FAULTS)
                        throw new IOException("Invalid texture journal");
                    prior = data.faults;
                }
                synchronized (TextureFaultJournal.class) {
                    var fresh = new ArrayList<>(FAULTS.values());
                    for (Fault fault : prior) {
                        if (fault == null || fault.id == null || fault.kind == null || fault.current == null)
                            throw new IOException("Invalid texture evidence record");
                    }
                    FAULTS.clear();
                    for (Fault fault : prior) FAULTS.put(fault.id, fault);
                    for (Fault fault : fresh) FAULTS.put(fault.id, fault);
                    trim();
                }
                BackendOperations.finish("diagnostic.faults.load", request, prior.isEmpty(), null);
            } catch (IOException | RuntimeException failure) {
                synchronized (TextureFaultJournal.class) { unreadable = true; }
                SparkFixClient.LOGGER.warn("Could not read texture fault journal; preserving its file", failure);
                BackendOperations.finish("diagnostic.faults.load", request, false, failure);
            }
        });
    }

    static synchronized void observe(ItemTextureDiagnostics.Item item, ItemTextureDiagnostics.Item previous,
                                     long generation, List<String> previousPacks, List<String> packs,
                                     Map<String, String> versions) {
        Kind kind = item.quadSprites().stream().anyMatch(ItemTextureDiagnostics.Sprite::missing)
                ? Kind.MISSING_QUAD_SPRITE
                : previous != null && !previous.empty() && item.empty() ? Kind.EMPTY_AFTER_RELOAD : null;
        if (kind == null || file == null) return;
        String key = generation + "|" + kind + "|" + item.key();
        Fault old = FAULTS.get(CURRENT.get(key));
        long now = System.currentTimeMillis();
        // Persistent failures are sampled, not written for every rendered frame.
        if (old != null && now - old.lastSeen < 60_000) return;
        String id = old == null ? UUID.randomUUID().toString() : old.id;
        Fault next = new Fault(id, kind, old == null ? now : old.firstSeen, now,
                old == null ? 1 : old.observations + 1, generation,
                old == null ? previous : old.previous, item, List.copyOf(previousPacks), List.copyOf(packs), versions);
        FAULTS.remove(id); FAULTS.put(id, next); CURRENT.put(key, id);
        trim(); revision++;
        if (pending == null || pending.isDone()) pending = IO.schedule(TextureFaultJournal::saveTracked, 2, TimeUnit.SECONDS);
    }

    private static void trim() {
        while (FAULTS.size() > MAX_FAULTS) FAULTS.pollFirstEntry();
        CURRENT.values().removeIf(id -> !FAULTS.containsKey(id));
    }

    public static synchronized List<Fault> faults() { return List.copyOf(FAULTS.sequencedValues().reversed()); }

    public static CompletableFuture<Path> retrySave() {
        return CompletableFuture.supplyAsync(TextureFaultJournal::saveTracked, IO);
    }

    private static Path saveTracked() {
        long request = BackendOperations.begin("diagnostic.faults.save");
        try {
            List<Fault> entries;
            long saving;
            synchronized (TextureFaultJournal.class) {
                pending = null;
                if (file == null) throw new CollectionOperationException("DIAGNOSTIC_NOT_READY");
                if (unreadable) throw new CollectionOperationException("DIAGNOSTIC_JOURNAL_UNREADABLE");
                if (revision == savedRevision) {
                    BackendOperations.finish("diagnostic.faults.save", request, FAULTS.isEmpty(), null);
                    return file;
                }
                entries = new ArrayList<>(FAULTS.values()); saving = revision;
            }
            byte[] bytes = encode(entries);
            CollectedPlayerStore.write(file, bytes);
            synchronized (TextureFaultJournal.class) {
                savedRevision = saving;
                if (revision != saving && pending == null && !IO.isShutdown())
                    pending = IO.schedule(TextureFaultJournal::saveTracked, 2, TimeUnit.SECONDS);
            }
            BackendOperations.finish("diagnostic.faults.save", request, entries.isEmpty(), null);
            return file;
        } catch (IOException | RuntimeException failure) {
            SparkFixClient.LOGGER.warn("Could not save texture fault evidence", failure);
            BackendOperations.finish("diagnostic.faults.save", request, false, failure);
            throw new CompletionException(failure);
        }
    }

    private static byte[] encode(List<Fault> entries) throws IOException {
        byte[] bytes;
        do {
            bytes = JSON.toJson(new FileData(1, entries)).getBytes(StandardCharsets.UTF_8);
            if (bytes.length <= MAX_BYTES) return bytes;
            if (entries.size() <= 1) throw new IOException("Texture evidence exceeds limit");
            entries.removeFirst();
        } while (true);
    }

    public static CompletableFuture<Path> export(Path destination) {
        List<Fault> captured;
        synchronized (TextureFaultJournal.class) { captured = new ArrayList<>(FAULTS.values()); }
        long request = BackendOperations.begin("diagnostic.faults.export");
        return CompletableFuture.supplyAsync(() -> {
            Path temporary = null;
            try {
                Path target = destination.toAbsolutePath().normalize();
                Files.createDirectories(target.getParent());
                temporary = Files.createTempFile(target.getParent(), ".fault-export-", ".tmp");
                Files.write(temporary, encode(captured));
                Files.move(temporary, target);
                BackendOperations.finish("diagnostic.faults.export", request, captured.isEmpty(), null);
                return target;
            } catch (IOException | RuntimeException failure) {
                BackendOperations.finish("diagnostic.faults.export", request, false, failure);
                throw new CompletionException(failure);
            } finally {
                if (temporary != null) try { Files.deleteIfExists(temporary); }
                catch (IOException failure) { SparkFixClient.LOGGER.warn("Could not remove texture export temporary file", failure); }
            }
        }, IO);
    }

    static void close() {
        retrySave(); IO.shutdown();
        try {
            if (!IO.awaitTermination(5, TimeUnit.SECONDS)) SparkFixClient.LOGGER.warn("Texture evidence is still being saved at shutdown");
        } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }
}
