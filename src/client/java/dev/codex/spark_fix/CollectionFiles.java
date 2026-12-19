// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Disk-thread helpers for portable archives. Never follows links or overwrites unrelated files. */
final class CollectionFiles {
    static final long MAX_FILE = 64L * 1024 * 1024, MAX_TOTAL = 4L * 1024 * 1024 * 1024;
    static final int MAX_FILES = 100_000, MAX_DEPTH = 32;
    private CollectionFiles() { }

    static List<Path> files(Path root) throws IOException {
        var result = new ArrayList<Path>();
        if (Files.notExists(root)) return result;
        if (Files.isSymbolicLink(root)) throw new CollectionOperationException("ARCHIVE_SYMBOLIC_LINK");
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                if (root.relativize(directory).getNameCount() > MAX_DEPTH) throw new CollectionOperationException("ARCHIVE_TOO_DEEP");
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (!attributes.isRegularFile() || attributes.isSymbolicLink())
                    throw new CollectionOperationException("ARCHIVE_SYMBOLIC_LINK");
                if (attributes.size() > MAX_FILE || result.size() >= MAX_FILES)
                    throw new CollectionOperationException("ARCHIVE_TOO_LARGE");
                result.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        result.sort(Comparator.comparing(path -> relative(root, path)));
        long size = 0;
        for (Path file : result) if ((size += Files.size(file)) > MAX_TOTAL) throw new CollectionOperationException("ARCHIVE_TOO_LARGE");
        return result;
    }

    static String relative(Path root, Path file) { return root.relativize(file).toString().replace('\\', '/'); }

    static void validatePath(String name) throws IOException {
        if (name == null || name.isBlank() || name.length() > 2048 || name.startsWith("/") || name.contains("\\"))
            throw new CollectionOperationException("ARCHIVE_INVALID_PATH");
        for (String part : name.split("/", -1)) {
            if (part.isBlank() || part.equals(".") || part.equals("..") || part.endsWith(".") || part.endsWith(" ")
                    || part.chars().anyMatch(c -> c < 32 || ":<>|?*\"".indexOf(c) >= 0)
                    || part.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?"))
                throw new CollectionOperationException("ARCHIVE_INVALID_PATH");
        }
    }

    static Path resolve(Path root, String name) throws IOException {
        validatePath(name);
        Path base = root.toAbsolutePath().normalize(), destination = base.resolve(name).normalize();
        if (!destination.startsWith(base)) throw new CollectionOperationException("ARCHIVE_INVALID_PATH");
        Path current = destination;
        while (current != null && current.startsWith(base)) {
            if (Files.isSymbolicLink(current)) throw new CollectionOperationException("ARCHIVE_SYMBOLIC_LINK");
            current = current.getParent();
        }
        return destination;
    }

    static String digest(Path path) throws IOException {
        MessageDigest digest = sha256();
        try (var input = Files.newInputStream(path)) {
            byte[] buffer = new byte[65536];
            int count;
            long bytes = 0;
            while ((count = input.read(buffer)) != -1) {
                if ((bytes += count) > MAX_FILE) throw new CollectionOperationException("ARCHIVE_TOO_LARGE");
                digest.update(buffer, 0, count);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static String copyAndDigest(Path source, OutputStream output, long expectedBytes) throws IOException {
        MessageDigest digest = sha256();
        byte[] buffer = new byte[65536];
        long copied = 0;
        try (var input = Files.newInputStream(source)) {
            int count;
            while ((count = input.read(buffer)) != -1) {
                if ((copied += count) > expectedBytes)
                    throw new CollectionOperationException("ARCHIVE_SOURCE_CHANGED");
                digest.update(buffer, 0, count);
                output.write(buffer, 0, count);
            }
        }
        if (copied != expectedBytes) throw new CollectionOperationException("ARCHIVE_SOURCE_CHANGED");
        return HexFormat.of().formatHex(digest.digest());
    }

    static String fingerprint(Path root) throws IOException {
        return fingerprint(root, Set.of());
    }
    static String fingerprint(Path root, Set<String> excluded) throws IOException {
        return fingerprint(root, excluded, null, null);
    }

    record ImportFingerprint(String files, Map<String, String> locations) { }

    static ImportFingerprint importFingerprint(Path root, Runnable check) throws IOException {
        var locations = new LinkedHashMap<String, String>();
        String files = fingerprint(root, Set.of(), locations, check);
        return new ImportFingerprint(files, Map.copyOf(locations));
    }

    static String previewFingerprint(Path root, Runnable check) throws IOException {
        return fingerprint(root, Set.of(), null, check);
    }

    private static String fingerprint(Path root, Set<String> excluded, Map<String, String> locations,
                                      Runnable check) throws IOException {
        MessageDigest digest = sha256();
        for (Path file : files(root)) {
            if (check != null) check.run();
            String name = relative(root, file);
            if (excluded.contains(name)) continue;
            if (locations != null && file.getFileName().toString().equals(CollectedHeadLocations.FILE)) {
                locations.put(name, digest(file));
                continue;
            }
            digest.update(name.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(digest(file).getBytes(StandardCharsets.US_ASCII));
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static void copyTree(Path source, Path target, Runnable check) throws IOException {
        copyTree(source, target, java.util.function.UnaryOperator.identity(), check);
    }

    static void copyTree(Path source, Path target, java.util.function.UnaryOperator<String> destination,
                         Runnable check) throws IOException {
        Files.createDirectories(target);
        for (Path file : files(source)) {
            check.run();
            Path output = resolve(target, destination.apply(relative(source, file)));
            Files.createDirectories(output.getParent());
            Files.copy(file, output, StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    static void move(Path source, Path target) throws IOException {
        // No REPLACE_EXISTING: ATOMIC_MOVE may replace a competing target on some providers.
        Files.move(source, target);
    }

    /** Only for a freshly-created private staging directory, never the user's collection. */
    static void removeWorkspace(Path directory, Path parent) throws IOException {
        Path base = parent.toAbsolutePath().normalize(), target = directory.toAbsolutePath().normalize();
        if (target.equals(base) || !target.startsWith(base) || Files.isSymbolicLink(target))
            throw new IOException("Invalid staging directory");
        if (Files.notExists(target)) return;
        Files.walkFileTree(target, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Files.delete(file); return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path file, IOException failure) throws IOException {
                if (failure != null) throw failure;
                Files.delete(file); return FileVisitResult.CONTINUE;
            }
        });
    }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
