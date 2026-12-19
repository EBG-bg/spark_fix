// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Editable alias deltas, separate from packaged defaults and primary names. */
final class LitematicaCustomAliases {
    static final String FILE_NAME = "常用别名_自定义.json";

    private final Path file;
    private final List<String> discoveredKeys;
    private final Map<String, List<String>> presetAliases;
    private final Map<String, List<String>> values = new LinkedHashMap<>();
    private final Map<String, List<String>> savedAliases = new LinkedHashMap<>();
    private final Map<String, List<String>> deletedAliases = new LinkedHashMap<>();
    private final Map<String, List<String>> newAliases = new LinkedHashMap<>();
    private boolean deletionHandled;
    private boolean writable = true;

    static LitematicaCustomAliases load(List<String> discoveredKeys, Map<String, List<String>> aliases,
                                        Map<String, List<String>> presetAliases, Map<String, List<String>> mainNames) {
        return new LitematicaCustomAliases(FabricLoader.getInstance().getConfigDir().resolve("spark_fix"),
                discoveredKeys, aliases, presetAliases, mainNames, SparkFixConfig.litematicaCustomAliasesSaved());
    }

    LitematicaCustomAliases(Path directory, List<String> discoveredKeys, Map<String, List<String>> aliases,
                            Map<String, List<String>> presetAliases, Map<String, List<String>> mainNames) {
        this(directory, discoveredKeys, aliases, presetAliases, mainNames, null);
    }

    LitematicaCustomAliases(Path directory, List<String> discoveredKeys, Map<String, List<String>> aliases,
                            Map<String, List<String>> presetAliases, Map<String, List<String>> mainNames,
                            Map<String, List<String>> previouslySaved) {
        this.file = directory.resolve(FILE_NAME);
        this.discoveredKeys = List.copyOf(discoveredKeys);
        this.presetAliases = presetAliases;
        if (previouslySaved != null) savedAliases.putAll(previouslySaved);
        // Older versions have no ownership snapshot. Missing JSON must not revive cached personal words.
        else savedAliases.putAll(personalAliases(aliases));
        if (refreshDeletedFile(aliases)) return;
        try {
            values.putAll(readOriginal());
            savedAliases.clear();
            savedAliases.putAll(values);
            for (String key : discoveredKeys) {
                Set<String> packaged = names(presetAliases.getOrDefault(key, List.of()));
                List<String> merged = new ArrayList<>();
                // The JSON owns personal aliases; cached personal words removed from it must stay removed.
                for (String alias : aliases.getOrDefault(key, List.of())) {
                    if (packaged.contains(LitematicaAliasPresets.normalizedName(alias))) merged.add(alias);
                }
                merged.addAll(values.getOrDefault(key, List.of()));
                putAliases(aliases, key, clean(key, merged, mainNames.getOrDefault(key, List.of())));
            }
        } catch (IOException | RuntimeException exception) {
            writable = false;
            SparkFixClient.LOGGER.warn("Could not read custom Litematica aliases; preserving the file and cached aliases", exception);
        }
    }

    /** Check at editing/closing boundaries, without polling the filesystem during rendering. */
    boolean refreshDeletedFile(Map<String, List<String>> aliases) {
        if (deletionHandled || !Files.notExists(file)) return false;
        Map<String, List<String>> removedAliases = personalAliases(savedAliases);
        removedAliases.forEach((key, entries) -> {
            List<String> removed = new ArrayList<>(deletedAliases.getOrDefault(key, List.of()));
            removed.addAll(entries);
            deletedAliases.put(key, List.copyOf(removed));
        });
        removeSavedAliases(aliases, removedAliases, newAliases);
        values.clear();
        savedAliases.clear();
        deletionHandled = true;
        writable = true;
        return true;
    }

    private Map<String, List<String>> personalAliases(Map<String, List<String>> source) {
        var available = SparkFixConfig.availableOptionKeys(discoveredKeys);
        Map<String, List<String>> result = new LinkedHashMap<>();
        source.forEach((key, entries) -> {
            String resolved = available.resolve(key);
            Set<String> packaged = names(presetAliases.getOrDefault(resolved == null ? key : resolved, List.of()));
            putAliases(result, key, entries.stream()
                    .filter(alias -> !packaged.contains(LitematicaAliasPresets.normalizedName(alias))).toList());
        });
        return result;
    }

    void recordEdit(String key, List<String> before, List<String> after) {
        Set<String> oldNames = names(before);
        List<String> additions = new ArrayList<>(newAliases.getOrDefault(key, List.of()));
        after.stream().filter(alias -> !oldNames.contains(LitematicaAliasPresets.normalizedName(alias)))
                .forEach(additions::add);
        putAliases(newAliases, key, List.copyOf(additions));
    }

    Map<String, List<String>> savedAliases() { return new LinkedHashMap<>(savedAliases); }

    Map<String, List<String>> deletedAliases() { return new LinkedHashMap<>(deletedAliases); }

    static void removeSavedAliases(Map<String, List<String>> target, Map<String, List<String>> saved) {
        removeSavedAliases(target, saved, Map.of());
    }

    private static void removeSavedAliases(Map<String, List<String>> target, Map<String, List<String>> saved,
                                          Map<String, List<String>> additions) {
        var available = SparkFixConfig.availableOptionKeys(new ArrayList<>(target.keySet()));
        saved.forEach((oldKey, entries) -> {
            String key = available.resolve(oldKey);
            if (key == null) return;
            Set<String> removed = names(entries);
            removed.removeAll(names(additions.getOrDefault(key, List.of())));
            putAliases(target, key, target.getOrDefault(key, List.of()).stream()
                    .filter(alias -> !removed.contains(LitematicaAliasPresets.normalizedName(alias))).toList());
        });
    }

    void save(Map<String, List<String>> aliases, Map<String, List<String>> mainNames) { trySave(aliases, mainNames); }

    boolean trySave(Map<String, List<String>> aliases, Map<String, List<String>> mainNames) {
        refreshDeletedFile(aliases);
        if (!writable && !retryReadOriginal()) return false;
        // Retain entries for temporarily unavailable mods, but export only personal words for loaded options.
        for (String key : discoveredKeys) {
            Set<String> packaged = names(presetAliases.getOrDefault(key, List.of()));
            Set<String> personal = names(values.getOrDefault(key, List.of()));
            List<String> additions = clean(key, aliases.getOrDefault(key, List.of()), mainNames.getOrDefault(key, List.of()))
                    .stream().filter(alias -> {
                        String name = LitematicaAliasPresets.normalizedName(alias);
                        return personal.contains(name) || !packaged.contains(name);
                    }).toList();
            putAliases(values, key, additions);
        }
        Path temporary = null;
        try {
            Files.createDirectories(file.getParent());
            temporary = Files.createTempFile(file.getParent(), "custom-aliases-", ".tmp");
            String json = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create().toJson(values) + "\n";
            Files.writeString(temporary, json, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
            savedAliases.clear();
            savedAliases.putAll(values);
            newAliases.clear();
            deletionHandled = false;
            return true;
        } catch (IOException | RuntimeException exception) {
            SparkFixClient.LOGGER.warn("Could not save custom Litematica aliases", exception);
            return false;
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException exception) {
                    SparkFixClient.LOGGER.warn("Could not remove custom alias temporary file", exception);
                }
            }
        }
    }

    /** Unlock Retry only after the whole repaired original is readable and valid. */
    private boolean retryReadOriginal() {
        Map<String, List<String>> repaired;
        try {
            repaired = readOriginal();
        } catch (IOException | RuntimeException exception) {
            SparkFixClient.LOGGER.warn("Custom Litematica aliases are still unreadable; preserving the original", exception);
            return false;
        }
        // Existing editor values remain authoritative for loaded options. Keep
        // repaired records for missing mods, which the editor cannot display.
        values.clear();
        values.putAll(repaired);
        writable = true;
        return true;
    }

    private Map<String, List<String>> readOriginal() throws IOException {
        Map<String, List<String>> result = new LinkedHashMap<>();
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            var object = JsonParser.parseReader(reader).getAsJsonObject();
            var available = SparkFixConfig.availableOptionKeys(discoveredKeys);
            for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
                if (!entry.getValue().isJsonArray()) throw new IllegalArgumentException("Expected an alias array");
                List<String> entries = new ArrayList<>();
                for (JsonElement value : entry.getValue().getAsJsonArray()) {
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                        throw new IllegalArgumentException("Expected an alias string");
                    }
                    entries.add(value.getAsString());
                }
                String resolved = available.resolve(entry.getKey());
                String key = resolved == null ? entry.getKey() : resolved;
                List<String> cleaned = clean(key, entries, List.of());
                if (!cleaned.isEmpty()) {
                    if (key.equals(entry.getKey())) result.put(key, cleaned);
                    else result.putIfAbsent(key, cleaned);
                }
            }
        }
        return result;
    }

    private static List<String> clean(String key, List<String> aliases, List<String> mainNames) {
        Set<String> known = names(mainNames);
        String[] identity = key.split("::", 3);
        if (identity.length == 3) known.add(LitematicaAliasPresets.normalizedName(identity[2]));
        List<String> result = new ArrayList<>();
        for (String value : aliases) {
            String alias = value.strip();
            String normalized = LitematicaAliasPresets.normalizedName(alias);
            if (!normalized.isEmpty() && alias.length() <= 256 && known.add(normalized)) result.add(alias);
        }
        return result;
    }

    private static Set<String> names(List<String> aliases) {
        Set<String> result = new HashSet<>();
        aliases.forEach(alias -> result.add(LitematicaAliasPresets.normalizedName(alias)));
        return result;
    }

    private static void putAliases(Map<String, List<String>> target, String key, List<String> aliases) {
        if (aliases.isEmpty()) target.remove(key);
        else target.put(key, aliases);
    }
}
