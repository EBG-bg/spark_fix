// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import dev.codex.spark_fix.StructureExploration.Entry;
import dev.codex.spark_fix.StructureExploration.Status;

import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Built on a worker, then owned by one screen on the client thread. */
final class ExplorationIndex {
    static final int GAP = 6;

    enum Filter {
        ALL, UNEXPLORED, EXPLORED, FAVORITE, DELETED;

        boolean accepts(Entry entry) {
            if (entry.deleted() || entry.mergedInto() != null) return this == DELETED;
            return switch (this) {
                case ALL -> true;
                case UNEXPLORED -> entry.status() == Status.UNEXPLORED;
                case EXPLORED -> entry.status() == Status.EXPLORED;
                case FAVORITE -> entry.favorite();
                case DELETED -> false;
            };
        }
    }

    private static final Filter[] FILTERS = Filter.values();
    record Row(Entry entry, String name, String searchText, int height, int slot) {}

    private final Row[] rows;
    private final BitSet[] groups = new BitSet[FILTERS.length];
    private final int[] matches;
    private final int[] offsets;
    private final Map<String, String> prefixes = new HashMap<>();
    private Filter scope;
    private String needle = "";
    private int size;
    int active, explored, favorites;

    ExplorationIndex(List<Entry> entries, Map<String, String> names) {
        rows = new Row[entries.size()];
        matches = new int[rows.length];
        offsets = new int[rows.length + 1];
        for (Filter filter : FILTERS) groups[filter.ordinal()] = new BitSet(rows.length);
        for (int slot = 0; slot < entries.size(); slot++) {
            Entry entry = entries.get(slot);
            String name = names.getOrDefault(entry.type(), entry.type());
            if (!prefixes.containsKey(entry.type())) {
                prefixes.put(entry.type(), (name + "\n" + entry.type() + "\n").toLowerCase(Locale.ROOT));
            }
            put(slot, entry, name);
        }
        recount();
    }

    private void put(int slot, Entry entry, String name) {
        for (Filter filter : FILTERS) groups[filter.ordinal()].set(slot, filter.accepts(entry));
        String search = prefixes.get(entry.type()) + entry.note().toLowerCase(Locale.ROOT) + "\n"
                + entry.x() + " " + entry.y() + " " + entry.z();
        int height = (entry.note().isBlank() ? 44 : 56) + (entry.mergedInto() == null ? 24 : 0);
        rows[slot] = new Row(entry, name, search, height, slot);
    }

    private void recount() {
        active = groups[Filter.ALL.ordinal()].cardinality();
        explored = groups[Filter.EXPLORED.ordinal()].cardinality();
        favorites = groups[Filter.FAVORITE.ordinal()].cardinality();
    }

    boolean filter(Filter filter, String query) {
        String next = query.strip().toLowerCase(Locale.ROOT);
        if (filter == scope && next.equals(needle)) return false;
        boolean narrow = filter == scope && next.startsWith(needle);
        scope = filter;
        needle = next;
        int previous = size;
        size = 0;
        if (narrow) {
            // Appending text can only remove matches. Compact in place without allocating a result list.
            for (int i = 0; i < previous; i++) {
                Row row = rows[matches[i]];
                if (row.searchText().contains(needle)) add(row);
            }
        } else {
            collect();
        }
        return true;
    }

    private void collect() {
        BitSet group = groups[scope.ordinal()];
        size = 0;
        for (int slot = group.nextSetBit(0); slot >= 0; slot = group.nextSetBit(slot + 1)) {
            Row row = rows[slot];
            if (needle.isEmpty() || row.searchText().contains(needle)) add(row);
        }
    }

    private void add(Row row) {
        matches[size] = row.slot();
        offsets[size + 1] = offsets[size] + row.height() + GAP;
        size++;
    }

    /** Manual edits keep the sorted position. Discovery or merge changes require a fresh snapshot. */
    boolean replace(Row old, Entry updated) {
        int slot = old.slot();
        if (slot >= rows.length || rows[slot] != old || !old.entry().id().equals(updated.id())
                || !old.entry().type().equals(updated.type()) || old.entry().firstSeen() != updated.firstSeen()) return false;
        put(slot, updated, old.name());
        recount();
        if (scope != null) {
            int at = Arrays.binarySearch(matches, 0, size, slot);
            boolean included = scope.accepts(updated) && (needle.isEmpty() || rows[slot].searchText().contains(needle));
            if ((at >= 0) != included) collect();
            else if (included && old.height() != rows[slot].height()) {
                int change = rows[slot].height() - old.height();
                for (int i = at + 1; i <= size; i++) offsets[i] += change;
            }
        }
        return true;
    }

    int positionOf(Row previous) {
        if (previous == null) return -1;
        int slot = previous.slot();
        String id = previous.entry().id();
        if (slot < rows.length && id.equals(rows[slot].entry().id())) {
            return Arrays.binarySearch(matches, 0, size, slot);
        }
        // A fresh snapshot can insert a new structure before the old selection.
        for (int i = 0; i < size; i++) if (get(i).entry().id().equals(id)) return i;
        return -1;
    }

    int size() { return size; }
    Row get(int index) { return rows[matches[index]]; }
    int offset(int index) { return offsets[index]; }
    int height() { return size == 0 ? 0 : offsets[size] - GAP; }

    int firstVisible(int scroll) {
        if (size == 0 || scroll >= height()) return size;
        int index = Arrays.binarySearch(offsets, 0, size + 1, Math.max(0, scroll));
        if (index >= 0) return index;
        int previous = -index - 2;
        return scroll < offsets[previous + 1] - GAP ? previous : previous + 1;
    }
}
