package dev.codex.spark_fix;

import java.io.IOException;
import java.util.*;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Local notification queue. Only the live TAB roster can produce an online reminder. */
final class CollectionWishlist {
    private static final String FILE = "wishlist.json", EVENTS = "wishlist-events.json";
    record Rule(String id, String playerKey, String skinKey, boolean newSkins, boolean enabled, boolean deleted,
                long mutedUntil, long cooldownMillis, long lastNotification, boolean wasOnline, Set<String> seenSkins) {
        Rule {
            Objects.requireNonNull(id); Objects.requireNonNull(playerKey); seenSkins = Set.copyOf(seenSkins);
            if (skinKey != null && !isValidSkinMarkKey(skinKey) || cooldownMillis < 30_000 || cooldownMillis > 30L * 86400_000
                    || seenSkins.size() > 4096 || seenSkins.stream().anyMatch(key -> !isValidSkinMarkKey(key))
                    || id.length() > 256 || playerKey.length() > 128 || mutedUntil < 0 || lastNotification < 0)
                throw new IllegalArgumentException("Invalid wishlist rule");
        }
    }
    enum Reason { ONLINE, REQUESTED_SKIN, NEW_SKIN }
    record Notice(String id, String ruleId, String playerKey, String name, String skinKey, Reason reason, long at, boolean acknowledged) {
        Notice {
            Objects.requireNonNull(id); Objects.requireNonNull(ruleId); Objects.requireNonNull(playerKey);
            Objects.requireNonNull(name); Objects.requireNonNull(reason);
            if (id.length() > 512 || ruleId.length() > 256 || playerKey.length() > 128 || name.length() > 128 || at < 0
                    || skinKey != null && !isValidSkinMarkKey(skinKey)) throw new IllegalArgumentException("Invalid wishlist notice");
        }
    }
    record Live(String playerKey, String name, String skinKey) { }
    record Snapshot(List<Rule> rules, List<Notice> notices) { }
    private CollectionWishlist() { }

    static Snapshot snapshot(CollectedPlayerStore store, Server server) throws IOException {
        var rules = CollectionSidecar.read(store, server, FILE, Rule.class);
        var notices = CollectionSidecar.read(store, server, EVENTS, Notice.class);
        long now = System.currentTimeMillis();
        return new Snapshot(rules.values().stream().filter(r -> !r.deleted()).toList(), notices.values().stream()
                .filter(n -> !n.acknowledged() && rules.containsKey(n.ruleId()) && !rules.get(n.ruleId()).deleted()
                        && rules.get(n.ruleId()).enabled() && now >= rules.get(n.ruleId()).mutedUntil())
                .sorted(Comparator.comparingLong(Notice::at).reversed()).toList());
    }
    static Rule set(CollectedPlayerStore store, Server server, Player player, String skinKey, boolean newSkins,
                    boolean enabled, long mutedUntil, long cooldownMillis) throws IOException {
        var all = CollectionSidecar.read(store, server, FILE, Rule.class);
        String id = player.key() + "/" + (skinKey == null ? "*" : skinKey);
        Rule old = all.get(id);
        if (old == null && all.size() >= 4096) throw new CollectionOperationException("WISHLIST_RULE_LIMIT");
        Set<String> baseline = old == null ? new HashSet<>() : new HashSet<>(old.seenSkins());
        if (old == null) for (var entry : store.history(server, player)) baseline.add(entry.markKey());
        Rule next = new Rule(id, player.key(), skinKey, newSkins, enabled, false, Math.max(0, mutedUntil),
                cooldownMillis, old == null ? 0 : old.lastNotification(), old != null && old.wasOnline(), baseline);
        all.put(id, next); CollectionSidecar.write(store.directory(server).resolve(FILE), all); return next;
    }
    static void remove(CollectedPlayerStore store, Server server, String id) throws IOException {
        var all = CollectionSidecar.read(store, server, FILE, Rule.class);
        Rule old = all.get(id);
        if (old == null) return;
        all.put(id, new Rule(old.id(), old.playerKey(), old.skinKey(), old.newSkins(), false, true, old.mutedUntil(),
                old.cooldownMillis(), old.lastNotification(), false, old.seenSkins()));
        CollectionSidecar.write(store.directory(server).resolve(FILE), all);
    }
    static void acknowledge(CollectedPlayerStore store, Server server, String id) throws IOException {
        var all = CollectionSidecar.read(store, server, EVENTS, Notice.class);
        Notice n = all.values().stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
        if (n == null || n.acknowledged()) return;
        all.put(n.ruleId(), new Notice(n.id(), n.ruleId(), n.playerKey(), n.name(), n.skinKey(), n.reason(), n.at(), true));
        CollectionSidecar.write(store.directory(server).resolve(EVENTS), all);
    }

    static void observe(CollectedPlayerStore store, Server server, List<Live> live) throws IOException {
        var rules = CollectionSidecar.read(store, server, FILE, Rule.class);
        if (rules.isEmpty()) return;
        var events = CollectionSidecar.read(store, server, EVENTS, Notice.class);
        var online = new HashMap<String, Live>(); for (Live item : live) online.put(item.playerKey(), item);
        var players = store.rawPlayers(server);
        var linked = store.linkedHeads(server);
        boolean changed = false, notified = false;
        long now = System.currentTimeMillis();
        for (var rule : new ArrayList<>(rules.values())) {
            String accountKey = rule.playerKey();
            for (var link : linked.entrySet()) if (link.getValue().key().equals(accountKey)) { accountKey = link.getKey(); break; }
            Player account = players.get(accountKey), head = linked.get(accountKey);
            Live current = online.get(accountKey);
            if (account == null || store.deleted(server, account.key())) current = null;
            var aliases = account == null ? Map.<String, String>of() : CollectionSkinMerge.links(store, server, account, head);
            Set<String> seen = new HashSet<>(rule.seenSkins());
            String canonical = current == null || current.skinKey() == null ? null : CollectionSkinMerge.resolve(aliases, current.skinKey());
            boolean freshSkin = canonical != null;
            if (freshSkin) for (String known : seen) if (CollectionSkinMerge.resolve(aliases, known).equals(canonical)) { freshSkin = false; break; }
            // Keep a bounded baseline; after saturation, refrain from repeated 'new skin' notifications.
            if (freshSkin && seen.size() < 4096) seen.add(current.skinKey());
            else if (seen.size() >= 4096) freshSkin = false;
            Reason reason = null;
            if (current != null && account != null && rule.enabled() && !rule.deleted() && !account.ignored()
                    && (head == null || !head.ignored()) && now >= rule.mutedUntil()
                    && now - rule.lastNotification() >= rule.cooldownMillis()) {
                String currentKey = current.skinKey() == null ? null : CollectionSkinMerge.resolve(aliases, current.skinKey());
                SkinMark mark = currentKey == null ? null : skinDecisions(account).get(currentKey);
                if (mark == null && head != null && currentKey != null) mark = skinDecisions(head).get(currentKey);
                boolean ignoredSkin = mark == SkinMark.IGNORED || mark == SkinMark.CLEARED;
                if (!ignoredSkin && rule.newSkins() && freshSkin && mark != SkinMark.STAMPED) reason = Reason.NEW_SKIN;
                if (!ignoredSkin && rule.skinKey() != null && currentKey != null
                        && CollectionSkinMerge.resolve(aliases, rule.skinKey()).equals(currentKey)
                        && mark != SkinMark.STAMPED && (!rule.wasOnline() || freshSkin)) reason = Reason.REQUESTED_SKIN;
                if (rule.skinKey() == null && !rule.wasOnline() && !account.stamped()
                        && (head == null || !head.stamped())) reason = Reason.ONLINE;
            }
            long last = rule.lastNotification();
            if (reason != null) {
                // Deterministic identity prevents duplicates after an events-write/rules-write interruption.
                String id = rule.id() + "/" + now / rule.cooldownMillis();
                Notice previous = events.get(rule.id());
                if (previous == null || !previous.id().equals(id))
                    events.put(rule.id(), new Notice(id, rule.id(), accountKey, current.name(), current.skinKey(), reason, now, false));
                last = now; notified = true;
            }
            var next = new Rule(rule.id(), rule.playerKey(), rule.skinKey(), rule.newSkins(), rule.enabled(), rule.deleted(),
                    rule.mutedUntil(), rule.cooldownMillis(), last, current != null, seen);
            if (!next.equals(rule)) { rules.put(rule.id(), next); changed = true; }
        }
        if (notified) {
            // An acknowledgement remains a tombstone so an imported queue cannot replay it.
            CollectionSidecar.write(store.directory(server).resolve(EVENTS), events);
        }
        if (changed) CollectionSidecar.write(store.directory(server).resolve(FILE), rules);
    }
}
