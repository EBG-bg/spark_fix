// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Persistent user decisions, independent of matcher versions and highlight expiry. */
public final class StructureExploration {
    public enum Status { UNEXPLORED, EXPLORED }
    public record Entry(String id, String type, int x, int y, int z, long firstSeen, long updatedAt,
                        Status status, boolean favorite, String note, boolean deleted, String mergedInto, List<String> pieces) {
        public Entry {
            Objects.requireNonNull(id); Objects.requireNonNull(type); Objects.requireNonNull(status);
            Objects.requireNonNull(note); pieces = List.copyOf(pieces);
            if (pieces.isEmpty() || pieces.size() > 4096 || note.length() > 320 || id.length() > 128)
                throw new IllegalArgumentException("Invalid exploration record");
        }
    }
    private static final ScheduledExecutorService IO = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("spark-fix-exploration").factory());
    private final Path file;
    private final CompletableFuture<Void> ready;
    private final Map<String, String> byPiece = new HashMap<>();
    private LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
    // Only the checklist queue advances this value, including edits kept as failed drafts.
    private volatile long revision;
    record Snapshot(long revision, List<Entry> entries) {}
    long revision() { return revision; }
    private record PendingEdit(Entry before, Entry desired) {
        boolean matches(Entry current) {
            return current != null && current.mergedInto() == null && current.status() == before.status()
                    && current.favorite() == before.favorite() && current.deleted() == before.deleted()
                    && current.note().equals(before.note());
        }

        // Keep discoveries made since the failed write, applying only the user's decisions.
        Entry applyTo(Entry current) {
            return new Entry(current.id(), current.type(), current.x(), current.y(), current.z(), current.firstSeen(),
                    desired.updatedAt(), desired.status(), desired.favorite(), desired.note(), desired.deleted(),
                    current.mergedInto(), current.pieces());
        }
    }
    private final Map<String, PendingEdit> failedEdits = new LinkedHashMap<>();
    private volatile boolean manualRetryPending;
    private ScheduledFuture<?> pending;
    private volatile boolean dirty;
    private volatile boolean closed;
    // Session-only, owned by this world's checklist. Never serialized into the user's records.
    record Target(String id, String type, int x, int y, int z) {}
    private final AtomicReference<Target> target = new AtomicReference<>();

    Target target() { return closed ? null : target.get(); }

    void toggleTarget(Entry entry) {
        if (closed || entry.deleted() || entry.mergedInto() != null) return;
        Target next = target.updateAndGet(old -> old != null && old.id().equals(entry.id()) ? null
                : new Target(entry.id(), entry.type(), entry.x(), entry.y(), entry.z()));
        if (next != null) IO.execute(this::validateTarget); // A visible row may already have merged.
    }

    /** Only run on the checklist thread, alongside changes to the ID index and pending edits. */
    private void validateTarget() {
        Target current = target.get();
        if (current == null) return;
        Entry entry = entries.get(current.id());
        PendingEdit edit = failedEdits.get(current.id());
        if (entry == null || entry.deleted() || entry.mergedInto() != null
                || edit != null && edit.matches(entry) && edit.desired().deleted()) {
            target.compareAndSet(current, null);
        }
    }

    StructureExploration(Path file) {
        this.file = file;
        long request = BackendOperations.begin("structure.exploration_load");
        ready = CompletableFuture.runAsync(() -> {
            try {
                entries = MetadataFiles.readFile(file, Entry.class);
                for (var entry : entries.values()) if (entry.mergedInto() == null)
                    for (String piece : entry.pieces()) byPiece.put(piece, entry.id());
                BackendOperations.finish("structure.exploration_load", request, entries.isEmpty(), null);
            } catch (IOException | RuntimeException failure) {
                BackendOperations.finish("structure.exploration_load", request, false, failure);
                SparkFixClient.LOGGER.warn("Could not read exploration checklist; preserving original file", failure);
                throw new CompletionException(failure);
            }
        }, IO);
    }

    void observe(List<StructureFinder.Detection> pieces, long firstSeen) {
        List<StructureFinder.Detection> captured = List.copyOf(pieces);
        if (captured.isEmpty() || closed) return;
        CompletableFuture.runAsync(() -> {
            ready.join();
            var keys = new LinkedHashSet<String>(); var related = new LinkedHashSet<String>();
            boolean allKnown = true;
            for (var p : captured) {
                String key = StructureFinderScanCache.detectionKey(p); keys.add(key);
                String owner = byPiece.get(key);
                if (owner == null) allKnown = false;
                else related.add(owner);
            }
            // Each key is indexed to its surviving record when loaded and after every merge.
            if (allKnown && related.size() == 1) return;
            Entry old = related.stream().map(entries::get).min(Comparator.comparingLong(Entry::firstSeen)).orElse(null);
            var representative = captured.getFirst();
            String id = old == null ? UUID.randomUUID().toString() : old.id();
            Status status = old == null ? Status.UNEXPLORED : old.status();
            boolean favorite = old != null && old.favorite(), deleted = old != null && old.deleted();
            long at = Math.max(0, firstSeen);
            String note = old == null ? "" : old.note();
            for (String relatedId : related) {
                Entry e = entries.get(relatedId); keys.addAll(e.pieces());
                at = Math.min(at, e.firstSeen()); favorite |= e.favorite(); deleted |= e.deleted();
                if (e.status() == Status.EXPLORED) status = Status.EXPLORED;
            }
            if (keys.size() > 4096 || entries.size() >= 50_000 && old == null) {
                SparkFixClient.LOGGER.warn("Exploration checklist capacity reached; retaining saved decisions"); return;
            }
            for (String relatedId : related) {
                Entry e = entries.get(relatedId);
                if (!e.id().equals(id)) entries.put(e.id(), new Entry(e.id(), e.type(), e.x(), e.y(), e.z(), e.firstSeen(),
                        e.updatedAt(), e.status(), e.favorite(), e.note(), true, id, e.pieces()));
            }
            Entry next = new Entry(id, representative.type(), old == null ? representative.pos().getX() : old.x(),
                    old == null ? representative.pos().getY() : old.y(), old == null ? representative.pos().getZ() : old.z(),
                    at, System.currentTimeMillis(), status, favorite, note, deleted, null, List.copyOf(keys));
            entries.put(id, next); for (String key : keys) byPiece.put(key, id);
            validateTarget();
            revision++;
            dirty = true;
            if (pending == null && !closed && !IO.isShutdown()) pending = IO.schedule(this::saveObserved, 2, TimeUnit.SECONDS);
        }, IO).whenComplete((unused, failure) -> {
            if (failure != null && !ready.isCompletedExceptionally()) SparkFixClient.LOGGER.warn("Could not record discovered structure", failure);
        });
    }

    public CompletableFuture<List<Entry>> entries(boolean includeDeleted) {
        return snapshot(includeDeleted).thenApply(Snapshot::entries);
    }

    CompletableFuture<Snapshot> snapshot(boolean includeDeleted) {
        return CompletableFuture.supplyAsync(() -> {
            ready.join();
            if (closed) throw new CancellationException("Exploration context changed");
            var visible = entries.values().stream().map(current -> {
                PendingEdit draft = failedEdits.get(current.id());
                return draft != null && draft.matches(current) ? draft.applyTo(current) : current;
            }).filter(e -> includeDeleted || !e.deleted())
                    .sorted(Comparator.comparingLong(Entry::firstSeen).reversed()).toList();
            return new Snapshot(revision, visible);
        }, IO);
    }

    public CompletableFuture<Entry> update(String id, Status status, boolean favorite, String note) {
        return change(id, Objects.requireNonNull(status), favorite, Objects.requireNonNull(note));
    }

    // Buttons can outlive the snapshot they were built from. Only change the field the user edited.
    CompletableFuture<Entry> change(String id, Status status, Boolean favorite, String note) {
        if (note != null && (note.length() > 320 || note.codePoints().anyMatch(Character::isISOControl)))
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid exploration note"));
        return edit(id, old -> new Entry(old.id(), old.type(), old.x(), old.y(), old.z(), old.firstSeen(),
                System.currentTimeMillis(), status == null ? old.status() : status,
                favorite == null ? old.favorite() : favorite, note == null ? old.note() : note,
                old.deleted(), old.mergedInto(), old.pieces()));
    }

    /** Deletes one explored site; its tombstone prevents unchanged rescans from recreating it. */
    public CompletableFuture<Entry> deleteExplored(String id) {
        return edit(id, old -> {
            if (old.status() != Status.EXPLORED) throw new BackendOperationException("STRUCTURE_NOT_EXPLORED");
            return deleted(old, true);
        });
    }
    public CompletableFuture<Entry> restore(String id) { return edit(id, old -> deleted(old, false)); }
    private static Entry deleted(Entry old, boolean deleted) {
        return new Entry(old.id(), old.type(), old.x(), old.y(), old.z(), old.firstSeen(), System.currentTimeMillis(),
                old.status(), old.favorite(), old.note(), deleted, old.mergedInto(), old.pieces());
    }
    @FunctionalInterface private interface Edit { Entry apply(Entry entry) throws IOException; }
    private CompletableFuture<Entry> edit(String id, Edit edit) {
        if (closed) return CompletableFuture.failedFuture(new CancellationException("Exploration context changed"));
        long request = BackendOperations.begin("structure.exploration_save");
        var future = CompletableFuture.supplyAsync(() -> {
            ready.join();
            // Already accepted writes belong to this checklist even if the world changes.
            Entry old = entries.get(id);
            try {
                if (old == null || old.mergedInto() != null) throw new BackendOperationException("STRUCTURE_STALE");
                PendingEdit draft = failedEdits.get(id);
                if (draft != null && !draft.matches(old)) throw new BackendOperationException("STRUCTURE_RETRY_CONFLICT");
                Entry next = edit.apply(draft == null ? old : draft.applyTo(old));
                var staged = new LinkedHashMap<>(entries); staged.put(id, next);
                try { MetadataFiles.write(file, staged); }
                catch (IOException | RuntimeException failure) {
                    failedEdits.put(id, new PendingEdit(old, next));
                    manualRetryPending = true;
                    revision++;
                    throw failure;
                }
                entries = staged; dirty = false;
                failedEdits.remove(id);
                manualRetryPending = !failedEdits.isEmpty();
                revision++;
                return next;
            } catch (IOException failure) { throw new CompletionException(failure); }
            finally { validateTarget(); }
        }, IO);
        future.whenComplete((value, failure) -> BackendOperations.finish("structure.exploration_save", request, false,
                failure != null ? failure : manualRetryPending ? new BackendOperationException("STRUCTURE_EDIT_PENDING") : null));
        return future.copy();
    }
    private void saveObserved() {
        try { save(); }
        catch (IOException | RuntimeException failure) { SparkFixClient.LOGGER.warn("Could not save exploration checklist", failure); }
    }
    private void save() throws IOException {
        pending = null;
        if (!dirty) return;
        // An automatic observation save must not erase a failed manual edit's retry state.
        long request = failedEdits.isEmpty() ? BackendOperations.begin("structure.exploration_save") : 0;
        try { MetadataFiles.write(file, entries); dirty = false;
            if (request != 0) BackendOperations.finish("structure.exploration_save", request, entries.isEmpty(), null);
        } catch (IOException | RuntimeException failure) {
            if (request != 0) BackendOperations.finish("structure.exploration_save", request, false, failure);
            throw failure;
        }
    }
    /** Whether this world's checklist still has an actual operation to save. */
    public boolean canRetrySave() { return !closed && (dirty || manualRetryPending); }

    public CompletableFuture<Void> retrySave() {
        if (closed) return CompletableFuture.failedFuture(new CancellationException("Exploration context changed"));
        long request = BackendOperations.begin("structure.exploration_save");
        var future = CompletableFuture.runAsync(() -> {
            ready.join();
            try {
                if (failedEdits.isEmpty() && !dirty) throw new BackendOperationException("STRUCTURE_NOTHING_TO_RETRY");
                var staged = new LinkedHashMap<>(entries);
                for (var edit : failedEdits.values()) {
                    Entry current = staged.get(edit.before().id());
                    if (!edit.matches(current)) throw new BackendOperationException("STRUCTURE_RETRY_CONFLICT");
                    staged.put(current.id(), edit.applyTo(current));
                }
                MetadataFiles.write(file, staged);
                entries = staged; dirty = false; failedEdits.clear(); manualRetryPending = false;
                validateTarget();
                revision++;
            } catch (IOException failure) { throw new CompletionException(failure); }
        }, IO);
        future.whenComplete((unused, failure) -> BackendOperations.finish("structure.exploration_save", request, false, failure));
        return future.copy();
    }
    void close() {
        closed = true;
        target.set(null);
        IO.execute(() -> {
            if (pending != null) { pending.cancel(false); pending = null; }
            if (!ready.isCompletedExceptionally()) saveObserved();
            if (!failedEdits.isEmpty()) SparkFixClient.LOGGER.warn(
                    "Closing exploration checklist with {} unsaved manual edits for {}", failedEdits.size(), file);
        });
    }
    static void shutdown() {
        IO.shutdown();
        try { if (!IO.awaitTermination(5, TimeUnit.SECONDS)) SparkFixClient.LOGGER.warn("Exploration checklist still saving at shutdown"); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }
}
