package dev.codex.spark_fix;

import java.io.IOException;
import java.util.*;
import static dev.codex.spark_fix.CollectedPlayerStore.*;

/** Local notification queue. Only the live TAB roster can produce an online reminder. */
final class CollectionWishlist {
    private static final String FILE = "wishlist.json", EVENTS = "wishlist-events.json";
    private static final int MAX_SKINS = 4096;
    record Rule(String id, String playerKey, String skinKey, boolean newSkins, boolean enabled, boolean deleted,
                long mutedUntil, long cooldownMillis, long lastNotification, boolean wasOnline, Set<String> seenSkins,
                boolean newSkinsOnly, Set<String> pendingSkins, String lastSkinKey) {
        Rule {
            Objects.requireNonNull(id); Objects.requireNonNull(playerKey);
            seenSkins = Set.copyOf(seenSkins);
            pendingSkins = pendingSkins == null ? Set.of() : Set.copyOf(pendingSkins);
            if (skinKey != null && !isValidSkinMarkKey(skinKey) || cooldownMillis < 30_000 || cooldownMillis > 30L * 86400_000
                    || seenSkins.size() > MAX_SKINS || seenSkins.stream().anyMatch(key -> !isValidSkinMarkKey(key))
                    || pendingSkins.size() > MAX_SKINS || pendingSkins.stream().anyMatch(key -> !isValidSkinMarkKey(key))
                    || lastSkinKey != null && !isValidSkinMarkKey(lastSkinKey)
                    || newSkinsOnly && (!newSkins || skinKey != null)
                    || id.length() > 256 || playerKey.length() > 128 || mutedUntil < 0 || lastNotification < 0)
                throw new IllegalArgumentException("Invalid wishlist rule");
        }
        Rule(String id, String playerKey, String skinKey, boolean newSkins, boolean enabled, boolean deleted,
             long mutedUntil, long cooldownMillis, long lastNotification, boolean wasOnline, Set<String> seenSkins) {
            this(id, playerKey, skinKey, newSkins, enabled, deleted, mutedUntil, cooldownMillis, lastNotification,
                    wasOnline, seenSkins, false, Set.of(), null);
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
                        && rules.get(n.ruleId()).enabled() && now >= rules.get(n.ruleId()).mutedUntil()
                        && rules.get(n.ruleId()).lastNotification() == n.at() && n.at() > 0)
                .sorted(Comparator.comparingLong(Notice::at).reversed()).toList());
    }

    static Rule set(CollectedPlayerStore store, Server server, Player player, String skinKey, boolean newSkins,
                    boolean enabled, long mutedUntil, long cooldownMillis) throws IOException {
        return set(store, server, player, skinKey, newSkins, false, enabled, mutedUntil, cooldownMillis);
    }

    static Rule setNewSkins(CollectedPlayerStore store, Server server, Player player,
                            boolean enabled, long mutedUntil, long cooldownMillis) throws IOException {
        return set(store, server, player, null, true, true, enabled, mutedUntil, cooldownMillis);
    }

    static Rule update(CollectedPlayerStore store, Server server, String id, boolean newSkins,
                       boolean enabled, long mutedUntil, long cooldownMillis) throws IOException {
        Rule old = CollectionSidecar.read(store, server, FILE, Rule.class).get(id);
        if (old == null || old.deleted()) throw new CollectionOperationException("WISHLIST_RULE_STALE");
        Player player = store.roster(server).players().get(old.playerKey());
        if (player == null) throw new CollectionOperationException("PLAYER_STALE");
        return set(store, server, player, old.skinKey(), old.newSkinsOnly() || newSkins,
                old.newSkinsOnly(), enabled, mutedUntil, cooldownMillis);
    }

    private static Rule set(CollectedPlayerStore store, Server server, Player player, String skinKey, boolean newSkins,
                            boolean only, boolean enabled, long mutedUntil, long cooldownMillis) throws IOException {
        var roster = store.roster(server);
        if (!roster.players().containsKey(player.key())) throw new CollectionOperationException("PLAYER_STALE");
        if (roster.deleted().contains(player.key())) throw new CollectionOperationException("PLAYER_DELETED");
        var all = CollectionSidecar.read(store, server, FILE, Rule.class);
        String id = player.key() + "/" + (only ? "new-skins" : skinKey == null ? "*" : skinKey);
        Rule old = all.get(id);
        if (old == null && all.size() >= 4096) throw new CollectionOperationException("WISHLIST_RULE_LIMIT");
        Set<String> baseline = old == null ? new HashSet<>() : new HashSet<>(old.seenSkins());
        boolean freshRule = old == null || old.deleted();
        boolean reset = freshRule || enabled && !old.enabled() || newSkins && !old.newSkins();
        if (reset) {
            var history = store.history(server, player);
            var currentRoster = store.roster(server);
            var links = CollectionSkinMerge.links(store, server, currentRoster.players().get(player.key()),
                    currentRoster.linkedHeads().get(player.key()));
            // Include hidden group members, otherwise unmerging an existing group creates false 'new' skins.
            for (var entry : history) {
                for (String key : CollectionSkinMerge.members(links, entry.markKey())) {
                    if (baseline.size() >= MAX_SKINS) break;
                    baseline.add(key);
                }
                if (baseline.size() >= MAX_SKINS) break;
            }
        }
        Set<String> pending = reset || !enabled || !newSkins || mutedUntil > System.currentTimeMillis()
                ? Set.of() : old.pendingSkins();
        Rule next = new Rule(id, player.key(), skinKey, newSkins, enabled, false, Math.max(0, mutedUntil),
                cooldownMillis, freshRule ? 0 : old.lastNotification(), !freshRule && old.wasOnline(), baseline,
                only, pending, freshRule ? null : old.lastSkinKey());
        all.put(id, next);
        if (!next.equals(old)) CollectionSidecar.write(store.directory(server).resolve(FILE), all);
        return next;
    }

    static void remove(CollectedPlayerStore store, Server server, String id) throws IOException {
        var all = CollectionSidecar.read(store, server, FILE, Rule.class);
        Rule old = all.get(id);
        if (old == null || old.deleted()) return;
        all.put(id, new Rule(old.id(), old.playerKey(), old.skinKey(), old.newSkins(), false, true, old.mutedUntil(),
                old.cooldownMillis(), 0, false, old.seenSkins(), old.newSkinsOnly(), Set.of(), null));
        CollectionSidecar.write(store.directory(server).resolve(FILE), all);
    }

    static void acknowledge(CollectedPlayerStore store, Server server, String id) throws IOException {
        var all = CollectionSidecar.read(store, server, EVENTS, Notice.class);
        Notice n = all.values().stream().filter(e -> e.id().equals(id)).findFirst().orElse(null);
        if (n == null || n.acknowledged()) return;
        all.put(n.ruleId(), new Notice(n.id(), n.ruleId(), n.playerKey(), n.name(), n.skinKey(), n.reason(), n.at(), true));
        CollectionSidecar.write(store.directory(server).resolve(EVENTS), all);
    }

    /** Returns whether persisted rule/notice state changed. Caller publishes a separate wishlist revision. */
    static boolean observe(CollectedPlayerStore store, Server server, List<Live> live) throws IOException {
        var rules = CollectionSidecar.read(store, server, FILE, Rule.class);
        if (rules.values().stream().noneMatch(r -> r.enabled() && !r.deleted())) return false;
        var events = CollectionSidecar.read(store, server, EVENTS, Notice.class);
        var online = new HashMap<String, Live>(); for (Live item : live) online.put(item.playerKey(), item);
        var roster = store.roster(server);
        var players = roster.players(); var linked = roster.linkedHeads();
        var accountsByHead = new HashMap<String, String>();
        linked.forEach((account, head) -> accountsByHead.put(head.key(), account));
        var mergeIndex = CollectionSkinMerge.index(store, server);
        var mergeByAccount = new HashMap<String, Map<String, String>>();
        boolean changed = false, notified = false;
        long now = System.currentTimeMillis();
        for (var rule : rules.values().toArray(Rule[]::new)) {
            if (!rule.enabled() || rule.deleted()) continue;
            String accountKey = accountsByHead.getOrDefault(rule.playerKey(), rule.playerKey());
            Player account = players.get(accountKey), head = linked.get(accountKey);
            Live current = online.get(accountKey);
            if (account == null || roster.deleted().contains(accountKey)) current = null;
            var aliases = mergeByAccount.get(accountKey);
            if (aliases == null) {
                aliases = account == null ? Map.<String, String>of() : CollectionSkinMerge.links(mergeIndex, account, head);
                mergeByAccount.put(accountKey, aliases);
            }
            // Keep original keys on disk so later unmerging does not make an old skin look new.
            Set<String> seen = new HashSet<>(rule.seenSkins());
            Set<String> pending = new HashSet<>(rule.pendingSkins());
            String currentKey = current == null || current.skinKey() == null ? null : CollectionSkinMerge.resolve(aliases, current.skinKey());
            boolean freshSkin = currentKey != null && !canonicalKeys(aliases, seen).contains(currentKey) && seen.size() < MAX_SKINS;
            if (current != null && current.skinKey() != null && seen.size() < MAX_SKINS) seen.add(current.skinKey());
            boolean eligible = current != null && account != null && !account.ignored()
                    && (head == null || !head.ignored()) && now >= rule.mutedUntil();
            SkinMark mark = currentKey == null || account == null ? null : decision(aliases, account, head, currentKey);
            // Remember new skins observed during cooldown; becoming 'seen' must not silently discard their reminder.
            if (freshSkin && rule.newSkins() && eligible && mark == null && pending.size() < MAX_SKINS) pending.add(current.skinKey());
            if (currentKey != null && mark != null) removeGroup(pending, aliases, currentKey);
            if (!rule.newSkins() || now < rule.mutedUntil() || account != null && account.ignored()
                    || head != null && head.ignored() || roster.deleted().contains(accountKey)) pending.clear();
            Reason reason = null;
            boolean cooled = rule.lastNotification() == 0 || now - rule.lastNotification() >= rule.cooldownMillis();
            if (eligible && cooled) {
                if (rule.newSkins() && currentKey != null && canonicalKeys(aliases, pending).contains(currentKey) && mark == null) reason = Reason.NEW_SKIN;
                if (reason == null && mark == null && rule.skinKey() != null && currentKey != null
                        && CollectionSkinMerge.resolve(aliases, rule.skinKey()).equals(currentKey)
                        && (!rule.wasOnline() || !currentKey.equals(rule.lastSkinKey()))) reason = Reason.REQUESTED_SKIN;
                if (reason == null && mark == null && !rule.newSkinsOnly() && rule.skinKey() == null && !rule.wasOnline()
                        && !account.stamped() && (head == null || !head.stamped())) reason = Reason.ONLINE;
            }
            long last = rule.lastNotification();
            if (reason != null) {
                String id = rule.id() + "/" + (reason == Reason.NEW_SKIN ? "skin/" + currentKey : now / rule.cooldownMillis());
                Notice previous = events.get(rule.id());
                // A recreated rule may trigger in the same cooldown window. Its old acknowledgement must not apply.
                if (last == 0 && previous != null) id += "/" + UUID.randomUUID();
                if (previous == null || !previous.id().equals(id)) {
                    events.put(rule.id(), new Notice(id, rule.id(), accountKey, current.name(), currentKey, reason, now, false));
                    notified = true;
                }
                if (reason == Reason.NEW_SKIN) removeGroup(pending, aliases, currentKey);
                last = now;
            }
            String lastKey = current == null ? null : currentKey == null ? rule.lastSkinKey() : currentKey;
            var next = new Rule(rule.id(), rule.playerKey(), rule.skinKey(), rule.newSkins(), rule.enabled(), rule.deleted(),
                    rule.mutedUntil(), rule.cooldownMillis(), last, current != null, seen, rule.newSkinsOnly(), pending, lastKey);
            if (!next.equals(rule)) { rules.put(rule.id(), next); changed = true; }
        }
        if (notified) CollectionSidecar.write(store.directory(server).resolve(EVENTS), events);
        if (changed) CollectionSidecar.write(store.directory(server).resolve(FILE), rules);
        return notified || changed;
    }

    private static Set<String> canonicalKeys(Map<String, String> aliases, Set<String> keys) throws IOException {
        if (aliases.isEmpty()) return keys;
        var result = new HashSet<String>();
        for (String key : keys) result.add(CollectionSkinMerge.resolve(aliases, key));
        return result;
    }

    private static void removeGroup(Set<String> keys, Map<String, String> aliases, String canonical) throws IOException {
        var iterator = keys.iterator();
        while (iterator.hasNext()) if (CollectionSkinMerge.resolve(aliases, iterator.next()).equals(canonical)) iterator.remove();
    }

    private static SkinMark decision(Map<String, String> aliases, Player player, Player head, String key) throws IOException {
        // An explicit canonical decision takes priority over the original members of a merged group.
        SkinMark direct = skinDecisions(player).get(key);
        if (direct == null && head != null) direct = skinDecisions(head).get(key);
        if (direct != null) return direct;
        if (aliases.isEmpty()) return null;
        for (Player owner : head == null ? List.of(player) : List.of(player, head))
            for (var entry : skinDecisions(owner).entrySet())
                if (CollectionSkinMerge.resolve(aliases, entry.getKey()).equals(key)) return entry.getValue();
        return null;
    }
}
