package dev.codex.spark_fix;

import java.io.IOException;
import java.util.*;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** A reversible display grouping. Original images and history filenames are never deleted. */
final class CollectionSkinMerge {
    private static final String FILE = "skin-merges.json";
    record Link(String target) {
        Link { if (!isValidSkinMarkKey(target)) throw new IllegalArgumentException("Invalid skin alias"); }
    }
    private CollectionSkinMerge() { }

    static Map<String, String> links(CollectedPlayerStore store, Server server, Player player, Player head) throws IOException {
        var all = CollectionSidecar.read(store, server, FILE, Link.class);
        var links = new LinkedHashMap<String, String>();
        for (Player owner : head == null ? List.of(player) : List.of(head, player)) {
            String prefix = owner.key() + "/";
            for (var e : all.entrySet()) if (e.getKey().startsWith(prefix)) {
                String key = e.getKey().substring(prefix.length());
                if (!isValidSkinMarkKey(key)) throw new IOException("Invalid skin alias key");
                links.put(key, e.getValue().target());
            }
        }
        for (String key : links.keySet()) resolve(links, key);
        return links;
    }

    static String resolve(Map<String, String> links, String key) throws IOException {
        Set<String> visited = new HashSet<>();
        while (links.containsKey(key) && !key.equals(links.get(key))) {
            if (!visited.add(key)) throw new IOException("Cyclic skin aliases");
            key = links.get(key);
        }
        return key;
    }

    static Set<String> members(Map<String, String> links, String key) throws IOException {
        String target = resolve(links, key);
        var group = new LinkedHashSet<String>(); group.add(target); group.add(key);
        for (String from : links.keySet()) if (resolve(links, from).equals(target)) group.add(from);
        return group;
    }

    static void save(CollectedPlayerStore store, Server server, Player player, Player head, Map<String, String> links) throws IOException {
        var all = CollectionSidecar.read(store, server, FILE, Link.class);
        for (Player owner : head == null ? List.of(player) : List.of(player, head))
            for (var e : links.entrySet()) all.put(owner.key() + "/" + e.getKey(), new Link(e.getValue()));
        CollectionSidecar.write(store.directory(server).resolve(FILE), all);
    }

    static Map<String, List<String>> identical(List<CollectedSkinHistory.Entry> entries) throws IOException {
        var groups = new LinkedHashMap<String, List<String>>();
        for (var entry : entries) {
            // A matching face alone is never evidence that two different full skins are identical.
            String identity = entry.skin() == null ? entry.kind() + ":" + CollectedSkinHistory.pixelHash(entry.preview().path(),
                    entry.kind().equals("head") ? ImageKind.HEAD : entry.kind().equals("stamp") ? ImageKind.STAMP : ImageKind.TAB)
                    : "skin:" + CollectedSkinHistory.pixelHash(entry.skin(), ImageKind.SKIN) + ":" + entry.model();
            groups.computeIfAbsent(identity, ignored -> new ArrayList<>()).add(entry.markKey());
        }
        groups.values().removeIf(group -> group.size() < 2);
        return groups;
    }

    static List<CollectedSkinHistory.Entry> collapse(List<CollectedSkinHistory.Entry> entries, Map<String, String> links) throws IOException {
        var result = new LinkedHashMap<String, CollectedSkinHistory.Entry>();
        var firstSeen = new HashMap<String, Long>();
        for (var e : entries) {
            String key = resolve(links, e.markKey());
            firstSeen.merge(key, e.firstSeen(), Math::min);
            var old = result.get(key);
            if (old == null || e.markKey().equals(key) || !old.markKey().equals(key) && old.skin() == null && e.skin() != null) result.put(key, e);
        }
        var collapsed = new ArrayList<CollectedSkinHistory.Entry>();
        for (var item : result.entrySet()) {
            var e = item.getValue();
            collapsed.add(new CollectedSkinHistory.Entry(firstSeen.get(item.getKey()), e.hash(), e.preview(), e.kind(), e.skin(), e.model(), item.getKey()));
        }
        collapsed.sort(Comparator.comparingLong(CollectedSkinHistory.Entry::firstSeen).reversed());
        return List.copyOf(collapsed);
    }
}
