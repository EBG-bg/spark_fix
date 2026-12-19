// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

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
        var rules = CollectionSidecar.view(store, server, FILE, Rule.class);
        var notices = CollectionSidecar.view(store, server, EVENTS, Notice.class);
        long now = System.currentTimeMillis();
        return new Snapshot(rules.values().stream().filter(r -> !r.deleted()).toList(), notices.values().stream()
                .filter(n -> {
                    Rule rule = rules.get(n.ruleId());
                    return !n.acknowledged() && rule != null && !rule.deleted() && rule.enabled()
                            && now >= rule.mutedUntil() && rule.lastNotification() == n.at() && n.at() > 0;
                })
                .sorted(Comparator.comparingLong(Notice::at).reversed()).toList());
    }

    static Rule set(CollectedPlayerStore store, Server server, Player player, String skinKey, boolean newSkins,
                    boolean enabled, long mutedUntil, long cooldownMillis) throws IOException {
        return set(store, server, CollectionSidecar.read(store, server, FILE, Rule.class), player.key(),
                skinKey, newSkins, false, enabled, mutedUntil, cooldownMillis);
    }

    static Rule setNewSkins(CollectedPlayerStore store, Server server, Player player,
                            boolean enabled, long mutedUntil, long cooldownMillis) throws IOException {
        return set(store, server, CollectionSidecar.read(store, server, FILE, Rule.class), player.key(),
                null, true, true, enabled, mutedUntil, cooldownMillis);
    }

    static Rule update(CollectedPlayerStore store, Server server, String id, boolean newSkins,
                       boolean enabled, long mutedUntil, long cooldownMillis) throws IOException {
        var rules = CollectionSidecar.read(store, server, FILE, Rule.class);
        Rule old = rules.get(id);
        if (old == null || old.deleted()) throw new CollectionOperationException("WISHLIST_RULE_STALE");
        return set(store, server, rules, old.playerKey(), old.skinKey(), old.newSkinsOnly() || newSkins,
                old.newSkinsOnly(), enabled, mutedUntil, cooldownMillis);
    }

    private static Rule set(CollectedPlayerStore store, Server server, Map<String, Rule> all, String playerKey,
                            String skinKey, boolean newSkins, boolean only, boolean enabled,
                            long mutedUntil, long cooldownMillis) throws IOException {
        var roster = store.roster(server);
        Player player = roster.players().get(playerKey);
        if (player == null) throw new CollectionOperationException("PLAYER_STALE");
        if (roster.deleted().contains(playerKey)) throw new CollectionOperationException("PLAYER_DELETED");
        String id = player.key() + "/" + (only ? "new-skins" : skinKey == null ? "*" : skinKey);
        Rule old = all.get(id);
        if (old == null && all.size() >= 4096) throw new CollectionOperationException("WISHLIST_RULE_LIMIT");
        Set<String> baseline = old == null ? Set.of() : old.seenSkins();
        boolean freshRule = old == null || old.deleted();
        boolean reset = freshRule || enabled && !old.enabled() || newSkins && !old.newSkins();
        if (reset) {
            var history = store.history(server, player);
            baseline = new HashSet<>(baseline);
            var links = CollectionSkinMerge.links(store, server, player, roster.linkedHeads().get(playerKey));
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
        var rules = CollectionSidecar.view(store, server, FILE, Rule.class);
        if (rules.values().stream().noneMatch(r -> r.enabled() && !r.deleted())) return false;
        var events = CollectionSidecar.view(store, server, EVENTS, Notice.class);
        var online = HashMap.<String, Live>newHashMap(live.size());
        for (Live item : live) online.put(item.playerKey(), item);
        var roster = store.roster(server);
        var accountsByHead = new HashMap<String, String>();
        roster.linkedHeads().forEach((account, head) -> accountsByHead.put(head.key(), account));
        var mergeIndex = CollectionSkinMerge.index(store, server);
        var mergeByAccount = new HashMap<String, Map<String, String>>();
        Map<String, Rule> updated = null;
        Map<String, Notice> notices = null;
        long now = System.currentTimeMillis();
        for (Rule rule : rules.values()) {
            if (!rule.enabled() || rule.deleted()) continue;
            String accountKey = accountsByHead.getOrDefault(rule.playerKey(), rule.playerKey());
            Player account = roster.players().get(accountKey), head = roster.linkedHeads().get(accountKey);
            boolean deleted = roster.deleted().contains(accountKey);
            Live current = account == null || deleted ? null : online.get(accountKey);
            Map<String, String> aliases = Map.of();
            if (account != null && (mergeIndex.containsKey(accountKey) || head != null && mergeIndex.containsKey(head.key()))) {
                aliases = mergeByAccount.get(accountKey);
                if (aliases == null) {
                    aliases = CollectionSkinMerge.links(mergeIndex, account, head);
                    mergeByAccount.put(accountKey, aliases);
                }
            }
            Change change = observe(rule, account, head, current, deleted, aliases, now);
            if (change == null) continue;
            if (updated == null) updated = new LinkedHashMap<>(rules);
            updated.put(rule.id(), change.rule());
            if (change.reason() == null) continue;

            String key = change.rule().lastSkinKey();
            String id = rule.id() + "/" + (change.reason() == Reason.NEW_SKIN ? "skin/" + key : now / rule.cooldownMillis());
            Notice previous = events.get(rule.id());
            // A recreated rule may trigger in the same cooldown window. Its old acknowledgement must not apply.
            if (rule.lastNotification() == 0 && previous != null) id += "/" + UUID.randomUUID();
            if (previous == null || !previous.id().equals(id)) {
                if (notices == null) notices = new LinkedHashMap<>(events);
                notices.put(rule.id(), new Notice(id, rule.id(), accountKey, current.name(),
                        current.skinKey() == null ? null : key, change.reason(), now, false));
            }
        }
        if (notices != null) CollectionSidecar.write(store.directory(server).resolve(EVENTS), notices);
        if (updated != null) CollectionSidecar.write(store.directory(server).resolve(FILE), updated);
        return updated != null;
    }

    private record Change(Rule rule, Reason reason) { }

    private static Change observe(Rule rule, Player account, Player head, Live current, boolean deleted,
                                  Map<String, String> aliases, long now) throws IOException {
        String raw = current == null ? null : current.skinKey();
        String key = raw == null ? null : CollectionSkinMerge.resolve(aliases, raw);
        boolean muted = deleted || now < rule.mutedUntil() || account != null && account.ignored() || head != null && head.ignored();
        boolean eligible = current != null && !muted;
        SkinMark mark = key == null ? null : decision(aliases, account, head, key);

        // Keep original keys on disk so later unmerging does not make an old skin look new.
        Set<String> seen = rule.seenSkins();
        Set<String> pending = rule.pendingSkins();
        if (raw != null && seen.size() < MAX_SKINS && !seen.contains(raw)) {
            if (eligible && rule.newSkins() && mark == null && pending.size() < MAX_SKINS
                    && !containsGroup(seen, aliases, key)) pending = plus(pending, raw);
            seen = plus(seen, raw);
        }
        if (!rule.newSkins() || muted) pending = Set.of();
        else if (mark != null) pending = withoutGroup(pending, aliases, key);

        Reason reason = null;
        boolean cooled = rule.lastNotification() == 0 || now - rule.lastNotification() >= rule.cooldownMillis();
        if (eligible && cooled && mark == null) {
            if (key != null && containsGroup(pending, aliases, key)) {
                reason = Reason.NEW_SKIN;
                pending = withoutGroup(pending, aliases, key);
            } else if (rule.skinKey() != null && key != null && (!rule.wasOnline() || !key.equals(rule.lastSkinKey()))
                    && CollectionSkinMerge.resolve(aliases, rule.skinKey()).equals(key)) {
                reason = Reason.REQUESTED_SKIN;
            } else if (!rule.newSkinsOnly() && rule.skinKey() == null && !rule.wasOnline()
                    && !account.stamped() && (head == null || !head.stamped())) {
                reason = Reason.ONLINE;
            }
        }
        String lastKey = current == null ? null : key == null ? rule.lastSkinKey() : key;
        if (reason == null && rule.wasOnline() == (current != null) && Objects.equals(rule.lastSkinKey(), lastKey)
                && seen == rule.seenSkins() && pending.equals(rule.pendingSkins())) return null;

        return new Change(new Rule(rule.id(), rule.playerKey(), rule.skinKey(), rule.newSkins(), rule.enabled(),
                rule.deleted(), rule.mutedUntil(), rule.cooldownMillis(), reason == null ? rule.lastNotification() : now,
                current != null, seen, rule.newSkinsOnly(), pending, lastKey), reason);
    }

    private static Set<String> plus(Set<String> keys, String key) {
        if (keys.isEmpty()) return Set.of(key);
        var result = new HashSet<>(keys);
        result.add(key);
        return result;
    }

    private static boolean containsGroup(Set<String> keys, Map<String, String> aliases, String canonical) throws IOException {
        if (keys.contains(canonical)) return true;
        if (aliases.isEmpty()) return false;
        for (String key : keys) if (canonical.equals(CollectionSkinMerge.resolve(aliases, key))) return true;
        return false;
    }

    private static Set<String> withoutGroup(Set<String> keys, Map<String, String> aliases, String canonical) throws IOException {
        if (keys.isEmpty()) return keys;
        Set<String> result = keys;
        for (String key : keys) {
            if (!canonical.equals(CollectionSkinMerge.resolve(aliases, key))) continue;
            if (result == keys) result = new HashSet<>(keys);
            result.remove(key);
        }
        return result;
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
