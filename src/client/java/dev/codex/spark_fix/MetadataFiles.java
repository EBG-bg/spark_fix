// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.gson.*;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.MalformedJsonException;
import java.io.BufferedWriter;
import java.io.EOFException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Bounded metadata files shared by exploration and collection. */
final class MetadataFiles {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    static final int MAX_ENTRIES = 50_000;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int CACHE_BYTES = 8 * 1024 * 1024, CACHE_ENTRIES = 20_000;
    private static final long CACHE_RECHECK = java.util.concurrent.TimeUnit.MINUTES.toNanos(5);
    private record Key(Path path, Class<?> type) { }
    private record Version(long size, FileTime modified, FileTime created, Object identity) {
        static Version read(Path path) throws IOException {
            BasicFileAttributes a;
            try { a = Files.readAttributes(path, BasicFileAttributes.class); }
            catch (NoSuchFileException absent) { return null; }
            if (!a.isRegularFile()) throw new IOException("Not a metadata file: " + path.getFileName());
            return new Version(a.size(), a.lastModifiedTime(), a.creationTime(), a.fileKey());
        }
    }
    private record Cached(Version version, long at, Map<String, ?> entries) { }
    private static final LinkedHashMap<Key, Cached> CACHE = new LinkedHashMap<>(32, .75f, true);
    private MetadataFiles() { }

    static <T> LinkedHashMap<String, T> readFile(Path file, Class<T> type) throws IOException {
        return new LinkedHashMap<>(viewFile(file, type));
    }

    static synchronized <T> Map<String, T> viewFile(Path file, Class<T> type) throws IOException {
        var key = new Key(file.toAbsolutePath().normalize(), type);
        Version version = Version.read(file);
        if (version == null) { CACHE.remove(key); return Map.of(); }
        if (version.size() > MAX_BYTES) throw new BackendOperationException("COLLECTION_METADATA_LIMIT");
        Cached cached = CACHE.get(key);
        if (cached != null && cached.version().equals(version) && System.nanoTime() - cached.at() < CACHE_RECHECK) {
            RuntimeMetrics.add("collection.sidecar_cache_hits", 1);
            // The cache key includes this exact class and entries are immutable after decoding.
            @SuppressWarnings("unchecked") var entries = (Map<String, T>) cached.entries();
            return entries;
        }
        CACHE.remove(key);
        var result = new LinkedHashMap<String, T>();
        try (var reader = JSON.newJsonReader(Files.newBufferedReader(file, StandardCharsets.UTF_8))) {
            // Match JsonParser.parseString's document mode and trailing-data check.
            reader.setStrictness(Strictness.LENIENT);
            reader.beginObject();
            JsonElement format = null;
            boolean hasEntries = false;
            TypeAdapter<T> adapter = JSON.getAdapter(type);
            while (reader.hasNext()) {
                switch (reader.nextName()) {
                    case "format" -> format = JsonParser.parseReader(reader);
                    case "entries" -> {
                        reader.beginObject();
                        hasEntries = true;
                        result.clear();
                        while (reader.hasNext()) {
                            String name = reader.nextName();
                            if (name.length() > 1024) throw new JsonParseException("Invalid record");
                            if (result.size() == MAX_ENTRIES && !result.containsKey(name)) {
                                throw new BackendOperationException("COLLECTION_METADATA_LIMIT");
                            }
                            T value = adapter.read(reader);
                            if (value == null) throw new JsonParseException("Invalid record");
                            result.put(name, value);
                        }
                        reader.endObject();
                    }
                    default -> reader.skipValue();
                }
            }
            reader.endObject();
            reader.setStrictness(Strictness.LEGACY_STRICT);
            if (format == null || format.getAsInt() != 1 || !hasEntries || reader.peek() != JsonToken.END_DOCUMENT) {
                throw new JsonParseException("Unsupported metadata format");
            }
        } catch (RuntimeException | EOFException | MalformedJsonException invalid) {
            throw new IOException("Invalid metadata: " + file.getFileName(), invalid);
        }
        if (!version.equals(Version.read(file))) throw new IOException("Metadata changed while reading: " + file.getFileName());
        RuntimeMetrics.add("collection.sidecar_decodes", 1);
        var view = Collections.unmodifiableMap(result);
        if (version.size() <= CACHE_BYTES && result.size() <= CACHE_ENTRIES) {
            CACHE.put(key, new Cached(version, System.nanoTime(), view));
            long bytes = 0, entries = 0;
            for (Cached value : CACHE.values()) { bytes += value.version().size(); entries += value.entries().size(); }
            while (CACHE.size() > 32 || bytes > CACHE_BYTES || entries > CACHE_ENTRIES) {
                Cached evicted = CACHE.pollFirstEntry().getValue();
                bytes -= evicted.version().size(); entries -= evicted.entries().size();
            }
        }
        return view;
    }

    static synchronized void write(Path file, Map<String, ?> values) throws IOException {
        if (values.size() > MAX_ENTRIES) throw new BackendOperationException("COLLECTION_METADATA_LIMIT");
        replace(file, temp -> {
            try (var bytes = new LimitedOutput(Files.newOutputStream(temp));
                 var writer = JSON.newJsonWriter(new BufferedWriter(new OutputStreamWriter(bytes, StandardCharsets.UTF_8)))) {
                writer.beginObject().name("format").value(1).name("entries");
                JSON.getAdapter(Map.class).write(writer, values);
                writer.endObject();
            }
        });
        Path normalized = file.toAbsolutePath().normalize();
        CACHE.keySet().removeIf(key -> key.path().equals(normalized));
    }

    static synchronized void invalidate(Path root) {
        Path normalized = root.toAbsolutePath().normalize();
        CACHE.keySet().removeIf(key -> key.path().startsWith(normalized));
    }

    static void replace(Path file, byte[] bytes) throws IOException {
        replace(file, temp -> Files.write(temp, bytes));
    }

    @FunctionalInterface
    private interface TempWriter { void write(Path temp) throws IOException; }

    private static void replace(Path file, TempWriter writer) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), ".spark-fix-", ".tmp");
        try {
            writer.write(temp);
            try { Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Apply the file cap after JSON escaping and UTF-8 encoding, before replacement. */
    private static final class LimitedOutput extends FilterOutputStream {
        private int remaining = MAX_BYTES;
        LimitedOutput(OutputStream out) { super(out); }

        private void reserve(int length) throws IOException {
            if (length > remaining) throw new BackendOperationException("COLLECTION_METADATA_LIMIT");
            remaining -= length;
        }

        @Override public void write(int value) throws IOException {
            reserve(1);
            out.write(value);
        }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            reserve(length);
            out.write(bytes, offset, length);
        }
    }
}
