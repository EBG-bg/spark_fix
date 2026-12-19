// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.util.*;
import java.util.regex.Pattern;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Personal display names and search terms; never used as player identity or head-link evidence. */
final class CollectionAliases {
    static final String FILE = "player-aliases.json";
    static final int MAX_NAMES = 16, MAX_LENGTH = 128;
    private static final Pattern COLORS = Pattern.compile("(?i)§[0-9a-fk-orx]");
    private static final Pattern SEARCH_COLORS = Pattern.compile("(?i)([§&])(?:#[0-9a-f]{6}|x(?:\\1[0-9a-f]){6}|[0-9a-fk-or])");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern NAME_KEY = Pattern.compile("name-[0-9a-f]{24}");
    static final Names EMPTY = new Names(List.of(), List.of());

    record Names(List<String> mainNames, List<String> aliases) {
        Names {
            mainNames = clean(mainNames, new HashSet<>());
            var known = new HashSet<String>();
            mainNames.forEach(name -> known.add(normalize(name)));
            aliases = clean(aliases, known);
        }
        String displayName(Player player) {
            return mainNames.isEmpty() ? player.name().isEmpty() ? player.key() : player.name() : String.join(" / ", mainNames);
        }
    }

    /** Compile once per query, then reuse for every row in the immutable list snapshot. */
    record Query(List<String> terms) {
        Query { terms = List.copyOf(terms); }
        boolean matches(View view) {
            for (int i = 0; i < terms.size(); i++) if (!view.searchText().contains(terms.get(i))) return false;
            return true;
        }
    }

    private CollectionAliases() { }

    static Query query(String text) {
        String value = searchable(text == null ? "" : text).strip();
        return new Query(value.isEmpty() ? List.of() : List.of(WHITESPACE.split(value)));
    }

    static String searchText(Player player, Player head, Names names) {
        var text = new StringBuilder(player.name()).append(' ').append(player.tabName() == null ? "" : player.tabName());
        if (player.uuid() != null) text.append(' ').append(player.uuid());
        if (head != null) text.append(' ').append(head.name());
        names.mainNames().forEach(name -> text.append(' ').append(name));
        names.aliases().forEach(name -> text.append(' ').append(name));
        return searchable(text.toString());
    }

    // Match the color codes accepted by the display preview without changing saved alias identity.
    private static String searchable(String value) {
        if (value.indexOf('§') >= 0 || value.indexOf('&') >= 0) value = SEARCH_COLORS.matcher(value).replaceAll("");
        return value.toLowerCase(Locale.ROOT);
    }

    static Map<String, Names> read(CollectedPlayerStore store, Server server) throws IOException {
        var result = CollectionSidecar.view(store, server, FILE, Names.class);
        for (String key : result.keySet()) {
            boolean named = NAME_KEY.matcher(key).matches();
            if (!named) try {
                if (!UUID.fromString(key).toString().equals(key)) throw new IllegalArgumentException();
            } catch (IllegalArgumentException invalid) { throw new IOException("Invalid player alias identity", invalid); }
        }
        return result;
    }

    static Names effective(Map<String, Names> all, Player player, Player head) {
        // An explicitly empty local record is a reset, and must not revive a linked head's names.
        Names own = all.get(player.key());
        return own != null ? own : head == null ? EMPTY : all.getOrDefault(head.key(), EMPTY);
    }

    static Names set(CollectedPlayerStore store, Server server, Player observed, Names names) throws IOException {
        var roster = store.roster(server);
        if (!roster.players().containsKey(observed.key())) throw new CollectionOperationException("PLAYER_STALE");
        if (roster.deleted().contains(observed.key())) throw new CollectionOperationException("PLAYER_DELETED");
        var values = new LinkedHashMap<>(read(store, server));
        if (names.equals(values.put(observed.key(), names))) return names;
        // Keep empty records as tombstones when merging copied archives.
        CollectionSidecar.write(store.directory(server).resolve(FILE), values);
        return names;
    }

    private static List<String> clean(List<String> values, Set<String> known) {
        Objects.requireNonNull(values, "Alias list");
        if (values.size() > MAX_NAMES) throw new IllegalArgumentException("ALIAS_LIMIT");
        var result = new ArrayList<String>();
        for (String value : values) {
            Objects.requireNonNull(value, "Alias");
            String name = value.strip();
            if (name.length() > MAX_LENGTH || name.codePoints().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("ALIAS_INVALID");
            String normalized = normalize(name).strip();
            if (!normalized.isEmpty() && known.add(normalized)) result.add(name);
        }
        return List.copyOf(result);
    }

    private static String normalize(String text) {
        return (text.indexOf('§') < 0 ? text : COLORS.matcher(text).replaceAll("")).toLowerCase(Locale.ROOT);
    }
}
