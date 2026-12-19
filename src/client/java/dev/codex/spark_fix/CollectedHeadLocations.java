// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.util.*;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Last observed storage, not a claim about containers the client cannot currently inspect. */
final class CollectedHeadLocations {
    static final String FILE = "head-locations.json";
    enum Kind { INVENTORY, CONTAINER, BLOCK, UNKNOWN_CONTAINER }
    record Place(String scope, Kind kind, String dimension, Integer x, Integer y, Integer z,
                 String label, String slot, int count, boolean inferredPosition) {
        Place {
            Objects.requireNonNull(scope); Objects.requireNonNull(kind); Objects.requireNonNull(dimension);
            Objects.requireNonNull(slot);
            if (scope.length() > 512 || slot.length() > 128 || count < 1 || count > 9999)
                throw new IllegalArgumentException("Invalid head position");
            if ((x == null || y == null || z == null) && !(x == null && y == null && z == null))
                throw new IllegalArgumentException("Incomplete head coordinates");
        }
        Place nested(int index, int amount) { return new Place(scope, kind, dimension, x, y, z, label, slot + "/" + index, amount, inferredPosition); }
    }
    record Sighting(String id, String playerKey, String token, String skinKey, Place place, long lastSeen, boolean present) {
        Sighting {
            Objects.requireNonNull(id); Objects.requireNonNull(playerKey); Objects.requireNonNull(token); Objects.requireNonNull(place);
            if (id.length() > 1024 || playerKey.length() > 128 || token.length() > 128 || lastSeen < 0
                    || skinKey != null && !isValidSkinMarkKey(skinKey)) throw new IllegalArgumentException("Invalid head sighting");
        }
    }
    private CollectedHeadLocations() { }

    static boolean sameLocations(java.nio.file.Path before, java.nio.file.Path after) throws IOException {
        var previous = CollectionSidecar.viewFile(before, Sighting.class);
        var current = CollectionSidecar.viewFile(after, Sighting.class);
        if (!previous.keySet().equals(current.keySet())) return false;
        for (var entry : previous.entrySet()) {
            Sighting a = entry.getValue(), b = current.get(entry.getKey());
            if (b.lastSeen() < a.lastSeen() || !b.equals(new Sighting(a.id(), a.playerKey(), a.token(),
                    a.skinKey(), a.place(), b.lastSeen(), a.present()))) return false;
        }
        return true;
    }

    static List<Sighting> list(CollectedPlayerStore store, Server server) throws IOException {
        return CollectionSidecar.view(store, server, FILE, Sighting.class).values().stream()
                .filter(Sighting::present).sorted(Comparator.comparingLong(Sighting::lastSeen).reversed()).toList();
    }

    static Sighting find(CollectedPlayerStore store, Server server, String id) throws IOException {
        var sighting = CollectionSidecar.view(store, server, FILE, Sighting.class).get(id);
        if (sighting == null || !sighting.present() || !sighting.id().equals(id)) {
            throw new CollectionOperationException("LOCATION_STALE");
        }
        return sighting;
    }

    static void observe(CollectedPlayerStore store, Server server, Set<String> scopes, List<Sighting> sightings) throws IOException {
        var all = CollectionSidecar.read(store, server, FILE, Sighting.class);
        Set<String> now = new HashSet<>();
        boolean changed = false;
        for (var sighting : sightings) {
            now.add(sighting.id());
            if (!sighting.equals(all.put(sighting.id(), sighting))) changed = true;
        }
        for (var entry : all.entrySet()) {
            var old = entry.getValue();
            if (old.present() && scopes.contains(old.place().scope()) && !now.contains(entry.getKey())) {
                entry.setValue(new Sighting(old.id(), old.playerKey(), old.token(), old.skinKey(), old.place(), old.lastSeen(), false));
                changed = true;
            }
        }
        if (changed) CollectionSidecar.write(store.directory(server).resolve(FILE), all);
    }
    static void resolveSkin(CollectedPlayerStore store, Server server, String token, String skinKey) throws IOException {
        var all = CollectionSidecar.read(store, server, FILE, Sighting.class);
        boolean changed = false;
        for (var entry : all.entrySet()) {
            var old = entry.getValue();
            if (old.present() && old.token().equals(token) && !Objects.equals(old.skinKey(), skinKey)) {
                entry.setValue(new Sighting(old.id(), old.playerKey(), old.token(), skinKey, old.place(), old.lastSeen(), true));
                changed = true;
            }
        }
        if (changed) CollectionSidecar.write(store.directory(server).resolve(FILE), all);
    }
}
