// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import dev.codex.spark_fix.CollectedHeadLocations.Place;
import dev.codex.spark_fix.CollectedHeadLocations.Sighting;
import dev.codex.spark_fix.CollectedPlayerStore.View;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/** Built from immutable snapshots on the worker. The UI owns the filter buffers after publication. */
final class HeadLocationIndex {
    record Owner(int index, View view, String name, String search) {}
    record Row(Sighting sighting, Owner owner, String search) {}

    private final Owner[] owners;
    private final Row[] rows;
    private final boolean[] nameMatches;
    private final int[] extra;
    private int[] matches, filteredExtra;
    private boolean unfiltered;

    HeadLocationIndex(List<Sighting> sightings, Map<String, View> views, BooleanSupplier current) {
        var byKey = new HashMap<String, Owner>();
        rows = new Row[sightings.size()];
        extra = new int[rows.length + 1];
        for (int i = 0; i < rows.length; ++i) {
            if ((i & 255) == 0 && !current.getAsBoolean()) throw new CancellationException();
            var sighting = sightings.get(i);
            String key = sighting.playerKey();
            var owner = byKey.get(key);
            if (owner == null) {
                var view = views.get(key);
                String name = CollectedDisplayText.playerLabel(view, key);
                owner = new Owner(byKey.size(), view, name, (name + "\n" + key).toLowerCase(Locale.ROOT));
                byKey.put(key, owner);
            }
            var place = sighting.place();
            extra[i + 1] = extra[i] + (place.inferredPosition() ? 13 : 0);
            String search = place.dimension() + "\n" + Objects.toString(place.label(), "") + "\n"
                    + place.slot() + "\n" + coords(place);
            rows[i] = new Row(sighting, owner, search.toLowerCase(Locale.ROOT));
        }
        owners = byKey.values().toArray(Owner[]::new);
        nameMatches = new boolean[owners.length];
    }

    static String coords(Place place) {
        return place.x() == null ? "" : place.x() + ", " + place.y() + ", " + place.z();
    }

    int size() { return rows.length; }
    Row get(int index) { return rows[unfiltered ? index : matches[index]]; }

    void filter(String query, String playerKey, View player, boolean compact, CollectionCardLayout layout) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        int base = compact ? 74 : 54;
        unfiltered = playerKey == null && needle.isEmpty();
        if (unfiltered) {
            layout.rows(rows.length, base, extra[rows.length] == 0 ? null : extra);
            return;
        }
        if (matches == null) {
            matches = new int[rows.length];
            filteredExtra = new int[rows.length + 1];
        }
        if (!needle.isEmpty()) {
            var aliases = CollectPlayers.playerSearch(query);
            for (Owner owner : owners) {
                nameMatches[owner.index] = owner.search.contains(needle)
                        || owner.view != null && aliases.matches(owner.view);
            }
        }
        String mainKey = player == null ? null : player.player().key();
        String headKey = player == null || player.headOwner() == null ? null : player.headOwner().key();
        int count = 0;
        for (int i = 0; i < rows.length; i++) {
            Row row = rows[i];
            if (playerKey != null) {
                String key = row.sighting.playerKey();
                if (!key.equals(playerKey) && !key.equals(mainKey) && !key.equals(headKey)) continue;
            }
            if (!needle.isEmpty() && !nameMatches[row.owner.index] && !row.search.contains(needle)) continue;
            matches[count] = i;
            filteredExtra[count + 1] = filteredExtra[count] + extra[i + 1] - extra[i];
            count++;
        }
        layout.rows(count, base, filteredExtra[count] == 0 ? null : filteredExtra);
    }
}
