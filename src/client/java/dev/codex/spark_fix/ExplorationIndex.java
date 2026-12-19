// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import dev.codex.spark_fix.StructureExploration.Entry;
import dev.codex.spark_fix.StructureExploration.Status;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One snapshot of a checklist. Only the result order and offsets change as the user types. */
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

    record Row(Entry entry, String name, String searchText, int height) {}

    private final Row[] rows;
    private final int[] matches;
    private final int[] offsets;
    private int size;
    final int active;
    final int explored;
    final int favorites;

    // Built off-thread from immutable entries and a snapshot of the translated names.
    ExplorationIndex(List<Entry> entries, Map<String, String> names) {
        rows = new Row[entries.size()];
        matches = new int[rows.length];
        offsets = new int[rows.length + 1];
        int count = 0, visited = 0, starred = 0, index = 0;
        for (Entry entry : entries) {
            if (Filter.ALL.accepts(entry)) {
                count++;
                if (entry.status() == Status.EXPLORED) visited++;
                if (entry.favorite()) starred++;
            }
            String name = names.getOrDefault(entry.type(), entry.type());
            String search = (name + "\n" + entry.type() + "\n" + entry.note() + "\n"
                    + entry.x() + " " + entry.y() + " " + entry.z()).toLowerCase(Locale.ROOT);
            int height = (entry.note().isBlank() ? 44 : 56) + (entry.mergedInto() == null ? 24 : 0);
            rows[index++] = new Row(entry, name, search, height);
        }
        active = count;
        explored = visited;
        favorites = starred;
    }

    void filter(Filter filter, String query) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        size = 0;
        for (int i = 0; i < rows.length; i++) {
            Row row = rows[i];
            if (!filter.accepts(row.entry()) || !row.searchText().contains(needle)) continue;
            matches[size] = i;
            offsets[size + 1] = offsets[size] + row.height() + GAP;
            size++;
        }
    }

    int size() { return size; }
    Row get(int index) { return rows[matches[index]]; }
    int offset(int index) { return offsets[index]; }
    int height() { return size == 0 ? 0 : offsets[size] - GAP; }

    int firstVisible(int scroll) {
        int index = Arrays.binarySearch(offsets, 0, size + 1, scroll);
        if (index >= 0) return index;
        int previous = -index - 2;
        return scroll < offsets[previous + 1] - GAP ? previous : previous + 1;
    }
}
