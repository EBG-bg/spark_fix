// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.entity.player.PlayerModelType;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Client-thread observation and bounded background I/O for the selected server. */
final class CollectPlayers {
    static final String NAME = "Collect Players";
    static final Identifier MODULE_ICON = Identifier.withDefaultNamespace("textures/entity/player/wide/steve.png");
    private static final int SKIN_WORKERS = 2;
    private static final int MAX_SKULL_REQUESTS = 256;
    private static final int MAX_STATUS_SAMPLE = 1000;
    private static final int UPDATE_TICKS = 20;
    private static final long LOOKUP_RETRY = TimeUnit.MINUTES.toNanos(2);
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static CollectPlayers instance;

    private final CollectedPlayerStore store;
    private final CollectionArchiveTransfer transfers;
    private CollectionArchiveTransfer.PreviewRequest activePreview;
    private final CollectionIntegrity integrity = new CollectionIntegrity();
    private Set<String> locationScopes = Set.of();
    private List<CollectedHeadLocations.Sighting> locationSample = List.of();
    private long locationsSavedAt;
    private volatile CollectedHeadLocations.Sighting selectedHeadLocation;
    private long wishlistCheckedAt;
    private boolean wishlistPending;
    private long wishlistRevision;
    private boolean recovered;
    private boolean importInProgress;
    private boolean repairPending;
    private final ExecutorService disk = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("spark-fix-player-files").factory());
    private final ExecutorService skins = Executors.newFixedThreadPool(SKIN_WORKERS, Thread.ofPlatform().daemon().name("spark-fix-player-skin-", 1).factory());
    private final Set<SkinRequest> skinRequests = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<String, Candidate> seen = new HashMap<>();
    private final Map<UUID, Candidate> liveById = new HashMap<>();
    private final Set<Candidate> pendingPlayers = new LinkedHashSet<>();
    private long rosterScan;
    private final Map<String, CompletableFuture<List<CollectedSkinHistory.Entry>>> historyRequests = new HashMap<>();
    private final Map<String, SkinStatus> skinStates = new HashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger diskQueued = new java.util.concurrent.atomic.AtomicInteger();
    private Set<UUID> online = Set.of();
    private final Set<StampWrite> stampWrites = new HashSet<>();
    private final Map<CollectPlayersHeadOwners.Owner, CollectedPlayerStore.Player> observedHeads = new HashMap<>();
    private final Map<SkullKey, SkullJob> skullJobs = new LinkedHashMap<>(16, 0.75f, true);
    private final Set<String> seenInContainer = new HashSet<>();
    private final Set<String> containerHeads = new LinkedHashSet<>();
    private final Set<String> promptedContainerHeads = new HashSet<>();
    private final Set<String> pendingContainers = new HashSet<>();
    private net.minecraft.world.inventory.AbstractContainerMenu lastMenu;
    private int lastMenuState;
    private ContainerStampPrompt containerPrompt;
    private boolean triedPortableSelection;
    private Set<String> recycled = Set.of();
    private CollectedPlayerStore.Server target;
    private CollectedPlayerStore.ServerView appearance;
    private volatile long targetVersion;
    private volatile long skinEpoch;
    private int metricsTicks;
    private ClientPacketListener live;
    private List<CollectedPlayerStore.View> views = List.of();
    private List<CollectedPlayerStore.View> sortedViews = List.of();
    private Map<String, CollectedPlayerStore.View> viewsByKey = Map.of();
    private Map<String, CollectedPlayerStore.View> displayViewsByKey = Map.of();
    private Map<String, CollectedPlayerStore.View> uniqueAccountsByName = Map.of();
    private long revision;
    private long stampVersion;
    private String failedStamp;
    private boolean recycleFailed;
    private int ticks;
    private final SkinQueue skinQueue = new SkinQueue();
    private boolean dirty;
    private boolean viewsDirty;
    private boolean viewsPending;
    private boolean archiveRefreshPending;
    private boolean archiveRefreshAgain;
    private long archiveRefreshRequest;
    private long archiveRevision;
    private boolean storageFailed;
    private boolean enabled;
    private volatile boolean stopping;
    private CollectPlayersStatusRequest probe;
    private int statusOnline = -1;
    private int statusSample;
    private PingState ping = PingState.IDLE;

    enum PingState { IDLE, WAITING, RECEIVED, UNAVAILABLE }

    private CollectPlayers(Path root) {
        store = new CollectedPlayerStore(root);
        transfers = new CollectionArchiveTransfer(root, Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots"));
    }

    static CollectPlayers get() {
        if (instance == null) instance = new CollectPlayers(FabricLoader.getInstance().getConfigDir().resolve("spark_fix/collected"));
        return instance;
    }

    record ModulePortrait(CollectedPlayerStore.Preview skin, CollectedPlayerStore.Preview fallback) { }

    private List<ModulePortrait> portraits = List.of();
    private long portraitCycle;
    private int portraitIndex;

    static ModulePortrait modulePortrait(long cycle) {
        if (SettingsContract.collectionReplaced()) return null;
        if (instance == null && SparkFixConfig.collectPlayersEnabled()) {
            var collector = get();
            var client = Minecraft.getInstance();
            if (client != null) {
                collector.selectSavedIfNeeded(client);
                collector.refreshViews(client);
            }
        } else if (instance != null && instance.portraits.isEmpty() && SparkFixConfig.collectPlayersEnabled()) {
            var client = Minecraft.getInstance();
            if (client != null) {
                instance.selectSavedIfNeeded(client);
                instance.refreshViews(client);
            }
        }
        if (instance == null || instance.portraits.isEmpty()) return null;
        int size = instance.portraits.size();
        if (size > 1 && cycle != instance.portraitCycle) {
            instance.portraitIndex = (instance.portraitIndex
                    + java.util.concurrent.ThreadLocalRandom.current().nextInt(1, size)) % size;
        }
        instance.portraitCycle = cycle;
        return instance.portraits.get(instance.portraitIndex);
    }

    static void register() {
        CollectPlayersHeadOwners.register();
        CollectedPlayerTextures.registerReloadListener();
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // One final tick releases the previous session when collection is switched off.
            if (instance != null && instance.enabled) instance.tick(client);
            else if (SparkFixConfig.collectPlayersEnabled()) get().tick(client);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> client.execute(() -> {
            if (instance != null && listener == instance.live) instance.setLive(null);
        }));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (instance != null) instance.stop(client);
        });
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen<?> container && client.player != null
                    && container.getMenu() != client.player.inventoryMenu && SparkFixConfig.collectPlayersEnabled()) {
                var collector = get();
                collector.removeContainerPrompt();
                collector.containerPrompt = collector.new ContainerStampPrompt(container);
            }
        });
    }

    static CollectedPlayerStore.Server server(ServerData data) {
        ServerAddress address = ServerAddress.parseString(data.ip);
        String host = address.getHost().toLowerCase(Locale.ROOT);
        String key = host.indexOf(':') < 0 ? host + ":" + address.getPort() : "[" + host + "]:" + address.getPort();
        return new CollectedPlayerStore.Server(key, data.ip, cleanName(data.name, CollectedDisplayText.LIMIT, data.ip));
    }

    CollectedPlayerStore.Server target() { return target; }
    Path directory() { return target == null ? null : store.directory(target); }
    List<CollectedPlayerStore.View> views() { return views; }
    List<CollectedPlayerStore.View> sortedViews() { return sortedViews; }

    static CollectionAliases.Query playerSearch(String text) { return CollectionAliases.query(text); }

    CompletableFuture<CollectionAliases.Names> playerNames(String serverKey, CollectedPlayerStore.Player player) {
        return selectedOperation(serverKey, "collection.aliases", server -> {
            var roster = store.roster(server);
            var stored = roster.players().get(player.key());
            if (stored == null) throw new CollectionOperationException("PLAYER_STALE");
            return CollectionAliases.effective(CollectionAliases.read(store, server), stored, roster.linkedHeads().get(stored.key()));
        });
    }

    CompletableFuture<CollectionAliases.Names> setPlayerNames(String serverKey, CollectedPlayerStore.Player player,
                                                             List<String> mainNames, List<String> aliases) {
        // Copy caller-owned editor lists before handing them to the disk queue.
        var mainCopy = new ArrayList<>(mainNames); var aliasCopy = new ArrayList<>(aliases);
        return selectedOperation(serverKey, "collection.aliases_save", server -> {
            CollectionAliases.Names names;
            try { names = new CollectionAliases.Names(mainCopy, aliasCopy); }
            catch (IllegalArgumentException | NullPointerException invalid) {
                throw new CollectionOperationException("ALIAS_LIMIT".equals(invalid.getMessage()) ? "ALIAS_LIMIT" : "ALIAS_INVALID");
            }
            return CollectionAliases.set(store, server, player, names);
        }, true);
    }
    CollectedPlayerStore.ServerView appearance() { return appearance; }
    CompletableFuture<List<CollectedPlayerStore.ServerView>> listServers() { return submit(store::servers); }

    CompletableFuture<List<CollectedSkinHistory.Entry>> mergeSkins(String serverKey, CollectedPlayerStore.Player player,
                                                                  String keep, List<String> merge) {
        List<String> keys = List.copyOf(merge);
        return selectedOperation(serverKey, "collection.skin_merge", server -> {
            store.mergeSkins(server, player, keep, keys);
            return store.history(server, player);
        }, true);
    }

    CompletableFuture<List<CollectedHeadLocations.Sighting>> headLocations(String serverKey) {
        return selectedOperation(serverKey, "collection.locations", server -> CollectedHeadLocations.list(store, server));
    }
    CompletableFuture<List<CollectedSkinHistory.Entry>> skinMergeMembers(String serverKey, CollectedPlayerStore.Player player, String key) {
        return selectedOperation(serverKey, "collection.skin_merge_members", server -> store.skinMergeMembers(server, player, key));
    }
    CompletableFuture<List<CollectedSkinHistory.Entry>> unmergeSkins(String serverKey, CollectedPlayerStore.Player player, String key) {
        return selectedOperation(serverKey, "collection.skin_unmerge", server -> {
            store.unmergeSkins(server, player, key); return store.history(server, player);
        }, true);
    }

    CompletableFuture<CollectionWishlist.Snapshot> wishlist(String serverKey) {
        return selectedOperation(serverKey, "collection.wishlist", server -> CollectionWishlist.snapshot(store, server));
    }
    CompletableFuture<CollectionIntegrity.Report> inspectCollection(String serverKey) {
        Path photos = Minecraft.getInstance().gameDirectory.toPath().resolve("screenshots");
        return selectedOperation(serverKey, "collection.integrity_scan", server -> integrity.inspect(store, server, photos));
    }
    CompletableFuture<CollectionIntegrity.RepairResult> repairCollection(String serverKey, String reportToken,
                                                                       Set<String> issueIds, boolean allowNetwork) {
        var server = target; long selection = targetVersion, epoch = skinEpoch;
        if (server == null || !server.key().equals(serverKey) || importInProgress)
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException("Collection selection changed"));
        if (repairPending) return CompletableFuture.failedFuture(new CollectionOperationException("INTEGRITY_REPAIR_RUNNING"));
        var selected = Set.copyOf(issueIds); var proxy = Minecraft.getInstance().getProxy();
        var skinRequest = newSkinRequest(120);
        repairPending = true;
        long request = BackendOperations.begin("collection.integrity_repair");
        var future = submit(() -> {
            checkSkinSelection(selection, epoch); return integrity.plan(reportToken, serverKey, selected);
        }).thenApplyAsync(plan -> {
            checkSkinSelection(selection, epoch);
            try { return CollectionIntegrity.prepare(plan, allowNetwork, proxy, skinRequest); }
            catch (IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
        }, skins).thenCompose(prepared -> submit(() -> {
            checkSkinSelection(selection, epoch);
            skinRequest.check();
            return integrity.apply(store, server, prepared);
        }));
        future.whenComplete((result, failure) -> {
            finishSkinRequest(skinRequest);
            BackendOperations.finish("collection.integrity_repair", request, result != null && result.repaired() == 0,
                    failure != null ? failure : result != null && !result.unresolved().isEmpty()
                            ? new CollectionOperationException("INTEGRITY_PARTIAL") : null);
            Minecraft.getInstance().execute(() -> { repairPending = false; if (selection == targetVersion) { viewsDirty = true; revision++; } });
        });
        return future.copy();
    }
    CompletableFuture<CollectionWishlist.Rule> setWish(String serverKey, CollectedPlayerStore.Player player, String skinKey,
                                                      boolean newSkins, boolean enabled, long mutedUntil, long cooldownMillis) {
        return wishlistChanged(selectedOperation(serverKey, "collection.wishlist_save", server ->
                CollectionWishlist.set(store, server, player, skinKey, newSkins, enabled, mutedUntil, cooldownMillis)));
    }
    CompletableFuture<CollectionWishlist.Rule> setNewSkinWish(String serverKey, CollectedPlayerStore.Player player,
                                                             boolean enabled, long mutedUntil, long cooldownMillis) {
        return wishlistChanged(selectedOperation(serverKey, "collection.wishlist_save", server ->
                CollectionWishlist.setNewSkins(store, server, player, enabled, mutedUntil, cooldownMillis)));
    }
    CompletableFuture<CollectionWishlist.Rule> updateWish(String serverKey, String ruleId, boolean newSkins,
                                                          boolean enabled, long mutedUntil, long cooldownMillis) {
        return wishlistChanged(selectedOperation(serverKey, "collection.wishlist_save", server ->
                CollectionWishlist.update(store, server, ruleId, newSkins, enabled, mutedUntil, cooldownMillis)));
    }
    CompletableFuture<Void> removeWish(String serverKey, String id) {
        return wishlistChanged(selectedOperation(serverKey, "collection.wishlist_save", server -> { CollectionWishlist.remove(store, server, id); return null; }));
    }
    CompletableFuture<Void> acknowledgeWish(String serverKey, String noticeId) {
        return wishlistChanged(selectedOperation(serverKey, "collection.wishlist_ack", server -> { CollectionWishlist.acknowledge(store, server, noticeId); return null; }));
    }
    long wishlistRevision() { return wishlistRevision; }
    private <T> CompletableFuture<T> wishlistChanged(CompletableFuture<T> future) {
        long selection = targetVersion;
        return future.thenApply(result -> {
            Minecraft.getInstance().execute(() -> {
                if (selection == targetVersion) { wishlistCheckedAt = 0; wishlistRevision++; }
            });
            return result;
        });
    }

    CompletableFuture<CollectedHeadLocations.Sighting> selectHeadLocation(String serverKey, String id) {
        long selection = targetVersion;
        return selectedOperation(serverKey, "collection.location_select",
                server -> id == null ? null : CollectedHeadLocations.find(store, server, id))
                .thenApplyAsync(selected -> {
                    if (selection != targetVersion) throw new java.util.concurrent.CancellationException("Collection selection changed");
                    selectedHeadLocation = selected;
                    return selected;
                }, Minecraft.getInstance());
    }

    String selectedLocationId() {
        var selected = selectedHeadLocation;
        return selected == null ? null : selected.id();
    }

    /** UI may render its own highlight; null means unknown position, wrong dimension or cleared selection. */
    CollectedHeadLocations.Sighting headHighlightTarget() {
        var selected = selectedHeadLocation;
        var level = Minecraft.getInstance().level;
        return selected != null && live != null && level != null && selected.place().x() != null
                && selected.place().dimension().equals(level.dimension().identifier().toString()) ? selected : null;
    }

    @FunctionalInterface private interface SelectedAction<T> { T run(CollectedPlayerStore.Server server) throws Exception; }
    private <T> CompletableFuture<T> selectedOperation(String serverKey, String operation, SelectedAction<T> action) {
        return selectedOperation(serverKey, operation, action, false);
    }
    private <T> CompletableFuture<T> selectedOperation(String serverKey, String operation, SelectedAction<T> action, boolean refresh) {
        var server = target; long selection = targetVersion;
        if (server == null || !server.key().equals(serverKey) || importInProgress)
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException("Collection selection changed"));
        return tracked(operation, () -> {
            if (selection != targetVersion) throw new java.util.concurrent.CancellationException("Collection selection changed");
            T result = action.run(server);
            if (refresh) Minecraft.getInstance().execute(() -> { if (selection == targetVersion) { viewsDirty = true; revision++; } });
            return result;
        }).thenApply(result -> {
            if (selection != targetVersion) throw new java.util.concurrent.CancellationException("Collection selection changed");
            return result;
        });
    }
    CompletableFuture<List<CollectedSkinHistory.Entry>> history(String serverKey, CollectedPlayerStore.Player player) {
        return history(serverKey, player, false);
    }
    private CompletableFuture<List<CollectedSkinHistory.Entry>> history(String serverKey, CollectedPlayerStore.Player player, boolean refresh) {
        var server = target;
        if (server == null || !store.sameServer(server,
                new CollectedPlayerStore.Server(serverKey, server.address(), server.name())))
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException("Collection selection changed"));
        String key = historyOperation(serverKey, player.key());
        var pending = historyRequests.get(key);
        if (pending != null) return pending.copy();
        long selection = targetVersion;
        long request = BackendOperations.begin(key);
        CompletableFuture<List<CollectedSkinHistory.Entry>> future = new CompletableFuture<>();
        historyRequests.put(key, future);
        submit(() -> {
            if (selection != targetVersion) throw new java.util.concurrent.CancellationException("Collection selection changed");
            if (refresh) store.invalidateHistory();
            return store.history(server, player);
        }).whenComplete((entries, failure) -> Minecraft.getInstance().execute(() -> {
            Throwable resultFailure = selection == targetVersion ? failure
                    : new java.util.concurrent.CancellationException("Collection selection changed");
            historyRequests.remove(key, future);
            BackendOperations.finish(key, request, entries != null && entries.isEmpty(), resultFailure);
            if (resultFailure == null) { viewsDirty = true; revision++; future.complete(entries); }
            else future.completeExceptionally(resultFailure);
        }));
        return future.copy();
    }
    static String historyOperation(String serverKey, String playerKey) { return "history:" + serverKey + "/" + playerKey; }
    BackendOperations.State historyState(String serverKey, String playerKey) {
        return BackendOperations.state(historyOperation(serverKey, playerKey));
    }
    CompletableFuture<List<CollectedSkinHistory.Entry>> retryHistory(String serverKey, CollectedPlayerStore.Player player) {
        return history(serverKey, player, true);
    }

    enum SkinPhase { NAME_ONLY, AVATAR_ONLY, QUEUED, DOWNLOADING, READY, FAILED }
    record SkinStatus(SkinPhase phase, boolean originalAvailable, String errorCode, long retryAtMillis) { }
    SkinStatus skinStatus(String playerKey) {
        var row = findView(playerKey);
        boolean original = row != null && (row.skin() != null || row.skullSkin() != null);
        var saved = skinStates.get(playerKey);
        if (row != null && row.headOwner() != null) {
            var head = skinStates.get(row.headOwner().key());
            if (saved == null || head != null && (head.phase() == SkinPhase.DOWNLOADING || head.phase() == SkinPhase.QUEUED)) saved = head;
        }
        if (saved != null) return new SkinStatus(saved.phase(), original || saved.originalAvailable(), saved.errorCode(), saved.retryAtMillis());
        boolean avatar = row != null && (row.head() != null || row.skullHead() != null || row.tab() != null || row.skullFace() != null);
        return new SkinStatus(original ? SkinPhase.READY : avatar ? SkinPhase.AVATAR_ONLY : SkinPhase.NAME_ONLY, original, null, 0);
    }
    private boolean rateLimited(String key) {
        var status = skinStates.get(key);
        return status != null && "SKIN_RATE_LIMITED".equals(status.errorCode()) && status.retryAtMillis() > System.currentTimeMillis();
    }

    boolean retrySkin(Minecraft client, String serverKey, String playerKey) {
        if (stopping || !SparkFixConfig.collectPlayersEnabled() || target == null
                || !target.key().equals(serverKey) || recycled.contains(playerKey)) return false;
        if (rateLimited(playerKey)) return false;
        Candidate candidate = seen.get(playerKey);
        if (candidate == null) {
            var row = findView(playerKey);
            if (row == null || row.deleted()) return false;
            candidate = new Candidate(row.player(), null);
            seen.put(playerKey, candidate);
        }
        boolean queued = false;
        if (!skinQueue.running.contains(candidate) && candidate.player.source() != CollectedPlayerStore.Source.HEAD) {
            skinQueue.request(candidate, true);
            queued = true;
        }
        var row = findView(playerKey);
        String headKey = row != null && row.headOwner() != null ? row.headOwner().key() : playerKey;
        for (SkullJob job : skullJobs.values()) {
            String key = job.player.key();
            if (job == skinQueue.activeHead || !key.equals(playerKey) && !key.equals(headKey) || rateLimited(key)) continue;
            job.notBefore = 0;
            skinQueue.heads.addFirst(job);
            queued = true;
        }
        if (queued) { skinStates.put(playerKey, new SkinStatus(SkinPhase.QUEUED, skinStatus(playerKey).originalAvailable(), null, 0)); revision++; }
        return queued;
    }
    CompletableFuture<CollectedPlayerStore.StoredSkin> readPreviewSkin(String serverKey,
                                                                        CollectedPlayerStore.Player player,
                                                                        boolean skull) {
        var server = target;
        if (server == null || !server.key().equals(serverKey)) return CompletableFuture.completedFuture(null);
        return submit(() -> store.readPreviewSkin(server, player, skull));
    }
    boolean sameServer(CollectedPlayerStore.Server a, CollectedPlayerStore.Server b) { return store.sameServer(a, b); }
    CompletableFuture<Void> linkServer(CollectedPlayerStore.Server collection, CollectedPlayerStore.Server alias) {
        return tracked("collection.link_server", () -> { store.linkServer(collection, alias); return null; });
    }
    CompletableFuture<CollectedServerIndex.LinkUndoAction> serverLinkUndo() {
        return tracked("collection.server_undo_state", store::serverLinkUndo);
    }
    CompletableFuture<Void> undoServerLink(Minecraft client, String token) {
        return tracked("collection.server_undo", () -> { store.undoServerLink(token); return null; }).thenApply(ignored -> {
            client.execute(() -> { changeSelection(); archiveRevision++; stampVersion++; viewsDirty = true; refreshViews(client); });
            return (Void) null;
        }).copy();
    }

    CompletableFuture<CollectionArchiveTransfer.Exported> exportCollection(Path destination) {
        return tracked("collection.export", () -> transfers.exportArchive(destination));
    }
    CompletableFuture<CollectionArchiveTransfer.ImportPreview> previewImport(CollectionArchiveTransfer.PreviewRequest request) {
        if (activePreview != null) activePreview.cancel();
        activePreview = request;
        return tracked("collection.import_preview", () -> transfers.preview(request));
    }
    CompletableFuture<Void> discardImportPreview(CollectionArchiveTransfer.PreviewRequest request) {
        if (activePreview == request) activePreview = null;
        request.cancel();
        return tracked("collection.import_discard", () -> { transfers.discardPreview(request); return null; });
    }
    CompletableFuture<CollectionArchiveTransfer.Imported> importCollection(Minecraft client, String token) {
        if (importInProgress) return CompletableFuture.failedFuture(new CollectionOperationException("ARCHIVE_IMPORT_RUNNING"));
        activePreview = null;
        flush(client);
        importInProgress = true;
        changeSelection();
        skinEpoch++;
        skinStates.clear();
        var result = tracked("collection.import", () -> {
            try { return transfers.apply(token); }
            finally { store.invalidateAfterImport(); recovered = false; }
        });
        result.whenComplete((imported, failure) -> client.execute(() -> {
            importInProgress = false;
            stampVersion++; archiveRevision++; revision++;
            wishlistCheckedAt = 0; wishlistRevision++;
            viewsDirty = true;
            refreshViews(client);
        }));
        return result.copy();
    }

    CompletableFuture<CollectedPlayerStore.LinkEvidence> linkEvidence(String serverKey, String playerKey) {
        var server = target;
        if (server == null || !server.key().equals(serverKey))
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException("Collection selection changed"));
        return tracked("collection.link_evidence:" + serverKey + "/" + playerKey, () -> store.linkEvidence(server, playerKey));
    }
    CompletableFuture<List<CollectedPlayerStore.UndoAction>> undoActions(String serverKey) {
        var server = target;
        if (server == null || !server.key().equals(serverKey))
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException("Collection selection changed"));
        return tracked("collection.undo_list", () -> store.undoActions(server));
    }
    CompletableFuture<Void> undoAction(Minecraft client, String serverKey, String token) {
        var server = target;
        if (server == null || !server.key().equals(serverKey))
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException("Collection selection changed"));
        return tracked("collection.undo", () -> { store.undo(server, token); return null; }).thenApply(ignored -> {
            client.execute(() -> {
                stampVersion++; revision++; viewsDirty = true;
                if (isTarget(server)) refreshViews(client);
            });
            return (Void) null;
        }).copy();
    }

    static void resourcesReloaded() {
        if (instance == null) return;
        instance.skinEpoch++;
        instance.cancelSkinRequests();
        instance.skinStates.clear();
        instance.skinQueue.clear();
        for (Candidate candidate : instance.seen.values()) {
            candidate.rendered = null;
            candidate.notBefore = 0;
            if (candidate.player.source() != CollectedPlayerStore.Source.HEAD) instance.skinQueue.request(candidate, false);
        }
        instance.revision++;
    }

    private <T> CompletableFuture<T> tracked(String key, Callable<T> action) {
        long request = BackendOperations.begin(key);
        var future = submit(action);
        future.whenComplete((result, failure) -> BackendOperations.finish(key, request,
                result instanceof java.util.Collection<?> values && values.isEmpty()
                        || result instanceof CollectionArchiveTransfer.ImportPreview preview && preview.files() == 0
                        || result instanceof CollectionArchiveTransfer.Exported exported && exported.files() == 0, failure));
        return future.copy();
    }
    long revision() { return revision; }
    long archiveRevision() { return archiveRevision; }
    int statusOnline() { return statusOnline; }
    int statusSample() { return statusSample; }
    int liveCount() { return online.size(); }
    Set<UUID> onlinePlayers() { return online; }
    boolean isLive() { return live != null; }
    boolean isOnline(UUID id) { return id != null && online.contains(id); }
    boolean storageFailed() { return storageFailed; }
    boolean stampFailed() { return failedStamp != null; }
    boolean stampFailed(String key) { return Objects.equals(failedStamp, key); }

    /** List-only hint. Explicitly separated heads remain eligible for a manual link in details. */
    boolean needsHeadLinkReview(CollectedPlayerStore.Player head) {
        if (head == null || head.separate() || head.headLink() != null) return false;
        var target = headLinkTarget(head);
        if (target == null) return false;
        var row = findView(target.key());
        return row != null && row.headOwner() == null;
    }

    /** Manual relink candidate; deliberately includes heads the user previously separated. */
    CollectedPlayerStore.Player headLinkTarget(CollectedPlayerStore.Player head) {
        if (head == null) return null;
        if (head.uuid() != null || head.source() != CollectedPlayerStore.Source.HEAD || recycled.contains(head.key())) return null;
        var row = uniqueAccountsByName.get(head.name().toLowerCase(Locale.ROOT));
        if (row == null) return null;
        var match = row.player();
        if (match.source() != CollectedPlayerStore.Source.TAB || recycled.contains(match.key())) return null;
        return row.headOwner() == null || row.headOwner().key().equals(head.key()) ? match : null;
    }

    CollectedPlayerStore.View headLinkedView(CollectedPlayerStore.Player head) {
        return head.headLink() == null ? null : findView(head.headLink());
    }

    CollectedPlayerStore.View displayView(String key) {
        return displayViewsByKey.get(key);
    }

    Map<String, CollectedPlayerStore.View> displayViews() {
        return displayViewsByKey;
    }

    CollectedPlayerStore.View findView(String key) {
        return viewsByKey.get(key);
    }
    boolean recycleFailed() { return recycleFailed; }
    boolean stampPending(String serverKey, String key) { return stampWrites.contains(new StampWrite(serverKey, key)); }
    int pendingSkins() { return skinQueue.pending(); }
    PingState ping() { return ping; }

    void open(Minecraft client) {
        selectSavedIfNeeded(client);
        if (target == null) {
            viewsDirty = true;
            return;
        }
        refreshArchive(client);
    }

    void refreshArchive(Minecraft client) {
        if (target == null || stopping) return;
        if (archiveRefreshPending) {
            archiveRefreshAgain = true;
            return;
        }
        CollectedPlayerStore.Server server = target;
        long selection = targetVersion;
        long request = ++archiveRefreshRequest;
        archiveRefreshPending = true;
        viewsDirty = false;
        submit(() -> {
            store.refreshArchive();
            return null;
        }).whenComplete((ignored, failure) -> client.execute(() -> {
            if (selection != targetVersion || request != archiveRefreshRequest) return;
            archiveRefreshPending = false;
            if (archiveRefreshAgain) {
                archiveRefreshAgain = false;
                refreshArchive(client);
                return;
            }
            if (failure != null) {
                storageFailure(server, "Could not refresh collected player archive", failure);
                return;
            }
            storageFailed = false;
            archiveRevision++;
            wishlistCheckedAt = 0;
            wishlistRevision++;
            revision++;
            if (dirty) flush(client);
            viewsDirty = true;
            refreshViews(client);
        }));
    }

    private void selectSavedIfNeeded(Minecraft client) {
        if (target != null) return;
        String saved = SparkFixConfig.collectPlayersServer();
        if (saved.isBlank() || !ServerAddress.isValidAddress(saved)) {
            if (!triedPortableSelection) {
                triedPortableSelection = true;
                submit(store::preferredServer).whenComplete((preferred, failure) -> client.execute(() -> {
                    if (failure != null) { SparkFixClient.LOGGER.warn("Could not read portable collection table", failure); storageFailed = true; revision++; }
                    else if (target == null && preferred != null && SparkFixConfig.collectPlayersEnabled()) select(client, preferred);
                }));
            }
            return;
        }
        select(client, new ServerData(SparkFixConfig.collectPlayersServerName(), saved, ServerData.Type.OTHER));
    }

    void select(Minecraft client, ServerData data) {
        select(client, server(data));
    }

    void select(Minecraft client, CollectedPlayerStore.Server server) {
        if (target != null && store.sameServer(target, server)) {
            if (!target.equals(server)) {
                target = server;
                changeSelection();
                submit(() -> { store.selectServer(server); return null; }).whenComplete((ignored, failure) -> {
                    if (failure != null) client.execute(() -> storageFailure(server, "Could not update portable collection table", failure));
                });
            }
            refreshArchive(client);
            observeLive(client);
            revision++;
            return;
        }
        if (target != null && target.key().equals(server.key())) {
            if (!target.equals(server)) {
                target = server;
                dirty = true;
                revision++;
                flush(client);
            }
            observeLive(client);
            return;
        }
        // Commit the old server's observed names before dropping its in-memory roster.
        flush(client);
        cancelProbe();
        target = server;
        changeSelection();
        selectedHeadLocation = null; locationScopes = Set.of(); locationSample = List.of(); locationsSavedAt = 0;
        wishlistCheckedAt = 0;
        wishlistRevision++;
        long selection = targetVersion;
        submit(() -> { store.selectServer(server); return null; }).whenComplete((ignored, failure) -> client.execute(() -> {
            if (selection != targetVersion) return;
            if (failure != null) storageFailure(server, "Could not update portable collection table", failure);
            else {
                archiveRevision++;
                revision++;
                viewsDirty = true;
                refreshViews(client);
            }
        }));
        appearance = null;
        skinStates.clear();
        skinQueue.clear();
        seen.clear();
        liveById.clear();
        pendingPlayers.clear();
        observedHeads.clear();
        seenInContainer.clear();
        containerHeads.clear();
        promptedContainerHeads.clear();
        pendingContainers.clear();
        setLive(null);
        showViews(prepareViews(List.of()));
        statusOnline = -1;
        statusSample = 0;
        ping = PingState.IDLE;
        storageFailed = false;
        failedStamp = null;
        recycleFailed = false;
        dirty = true;
        viewsDirty = true;
        revision++;
        observeLive(client);
        flush(client);
    }

    void showSavedAppearance(CollectedPlayerStore.ServerView saved) {
        if (isTarget(saved.server())) showAppearance(saved);
    }

    void rememberIcon(Minecraft client, ServerData data) {
        rememberAppearance(client, null, CollectPlayersStatusRequest.Result.from(data).icon());
    }

    private void rememberAppearance(Minecraft client, CollectedDisplayText motd, byte[] icon) {
        if (target == null || (motd == null && icon == null)) return;
        var server = target;
        submit(() -> {
            store.updateAppearance(server, motd, icon);
            return null;
        }).whenComplete((ignored, failure) -> client.execute(() -> {
            if (failure != null) storageFailure(server, "Could not save collected server details", failure);
            else if (isTarget(server)) viewsDirty = true;
        }));
    }

    void pingServer(Minecraft client, ServerData data) {
        cancelProbe();
        ping = PingState.WAITING;
        statusOnline = -1;
        statusSample = 0;
        revision++;
        queueMissingSkins();
        // A just-selected vanilla list entry may already have completed the
        // exact same status request. LAN/direct entries need their own probe.
        if (data.state() == ServerData.State.SUCCESSFUL
                || (data.state() == ServerData.State.INCOMPATIBLE && data.players != null)) {
            receiveStatus(client, CollectPlayersStatusRequest.Result.from(data));
        } else {
            probe = new CollectPlayersStatusRequest(client, data, (request, response) -> {
                if (probe != request) return;
                cancelProbe();
                receiveStatus(client, response);
            });
        }
    }

    private void queueMissingSkins() {
        long now = System.nanoTime();
        for (Candidate candidate : seen.values()) {
            if (candidate.player.source() != CollectedPlayerStore.Source.HEAD && !candidate.hasSkin
                    && !skinQueue.running.contains(candidate) && (candidate.notBefore == 0 || now - candidate.notBefore >= 0)) {
                skinQueue.request(candidate, false);
            }
        }
    }

    private void cancelProbe() {
        if (probe != null) probe.close();
        probe = null;
    }

    private void receiveStatus(Minecraft client, CollectPlayersStatusRequest.Result status) {
        if (target == null) return;
        rememberAppearance(client, CollectedDisplayText.read(status.motd()), status.icon());
        ServerStatus.Players players = status.players();
        ping = PingState.RECEIVED;
        statusOnline = players == null ? -1 : Math.max(0, players.online());
        var sample = new HashSet<String>();
        if (players != null) {
            int remaining = MAX_STATUS_SAMPLE;
            for (var profile : players.sample()) {
                if (remaining-- == 0) break;
                if (net.minecraft.server.MinecraftServer.ANONYMOUS_PLAYER_PROFILE.equals(profile)) continue;
                var candidate = observe(profile.id(), profile.name(), CollectedPlayerStore.Source.STATUS, null, null);
                if (candidate != null) sample.add(candidate.player.key());
            }
        }
        statusSample = sample.size();
        revision++;
        flush(client);
    }

    private void tick(Minecraft client) {
        long started = System.nanoTime();
        boolean failed = true;
        try { tickMeasured(client); failed = false; }
        finally {
            RuntimeMetrics.record("collection.client_tick", started, failed);
            if (++metricsTicks >= UPDATE_TICKS) {
                metricsTicks = 0;
                RuntimeMetrics.gauge("collection.disk_queue", diskQueued.get());
                RuntimeMetrics.gauge("collection.skin_in_flight", skinQueue.inFlight());
                RuntimeMetrics.gauge("collection.pending_skins", pendingSkins());
                RuntimeMetrics.gauge("collection.players", views.size());
                CollectedPlayerTextures.updateMetrics();
            }
        }
    }

    private void tickMeasured(Minecraft client) {
        if (stopping || importInProgress) return;
        if (containerPrompt != null && client.gui.screen() != containerPrompt.screen) removeContainerPrompt();
        if (!SparkFixConfig.collectPlayersEnabled()) {
            if (enabled) {
                skinEpoch++;
                cancelSkinRequests();
                skinStates.clear();
                removeContainerPrompt();
                setLive(null);
                cancelProbe();
                ping = PingState.IDLE;
                skinQueue.clear();
                lastMenu = null;
                CollectPlayersHeadOwners.reset();
                revision++;
            }
            enabled = false;
            return;
        }
        if (!enabled) selectSavedIfNeeded(client);
        enabled = true;
        if (probe != null && !probe.tick()) {
            cancelProbe();
            ping = PingState.UNAVAILABLE;
            revision++;
        }
        if (target == null) return;
        var menu = client.player == null ? null : client.player.containerMenu;
        if (menu != lastMenu) {
            CollectPlayersHeadOwners.clearMenu();
            seenInContainer.clear();
            containerHeads.clear();
            promptedContainerHeads.clear();
        }
        boolean containerChanged = menu != null && menu != client.player.inventoryMenu && (menu != lastMenu || menu.getStateId() != lastMenuState);
        lastMenu = menu;
        lastMenuState = menu == null ? 0 : menu.getStateId();
        boolean periodic = ++ticks >= UPDATE_TICKS;
        if (live != null && live != client.getConnection()) setLive(null);
        if (periodic || containerChanged) observeChanges(client, periodic);
        if (!storageFailed) startSkinJobs(client);
    }

    private void observeChanges(Minecraft client, boolean periodic) {
        // Frequent container packets should not repeatedly rescan the whole TAB roster.
        if (periodic) { ticks = 0; observeLive(client); }
        containerHeads.clear();
        long scanStarted = System.nanoTime();
        var headScan = live == null ? null : CollectPlayersHeadOwners.scanDetailed(client);
        if (headScan != null) {
            var sightings = headScan.heads().isEmpty() ? List.<CollectedHeadLocations.Sighting>of()
                    : observeHeads(headScan, client);
            RuntimeMetrics.record("collection.head_observation", scanStarted, false);
            if (headScan.heads().isEmpty()) RuntimeMetrics.gauge("collection.head_profiles", 0);
            flush(client);
            saveHeadLocations(client, headScan.scopes(), sightings);
        } else flush(client);
        if (periodic && live != null) evaluateWishlist(client);
        refreshViews(client);
        maybePromptContainerStamps(client);
    }

    private List<CollectedHeadLocations.Sighting> observeHeads(CollectPlayersHeadOwners.Scan headScan, Minecraft client) {
        var sightings = new ArrayList<CollectedHeadLocations.Sighting>(headScan.heads().size());
        var sources = new java.util.IdentityHashMap<ResolvableProfile, CollectedSkullSkin.Source>();
        for (var found : headScan.heads()) {
            boolean container = found.place().kind() == CollectedHeadLocations.Kind.CONTAINER
                    || found.place().kind() == CollectedHeadLocations.Kind.UNKNOWN_CONTAINER;
            var player = observedHeads.computeIfAbsent(found.owner(), owner -> {
                var observed = observe(owner.uuid(), owner.name(), CollectedPlayerStore.Source.HEAD, null, null);
                // Ownership is a separate source even when TAB has already identified the same UUID.
                if (observed.player.source() == CollectedPlayerStore.Source.HEAD) return observed.player;
                return CollectedPlayerStore.Player.of(owner.uuid(), owner.name(), CollectedPlayerStore.Source.HEAD, null);
            });
            if (!sources.containsKey(found.profile())) sources.put(found.profile(), CollectedSkullSkin.observe(client, found.profile()));
            SkullJob job = observeHead(player, sources.get(found.profile()), container && found.owned());
            if (job != null && found.owned() && !job.owned) {
                job.owned = true;
                if (job.skinKey != null) {
                    var server = target; String skinKey = job.skinKey;
                    submit(() -> { store.stampOwnedSkin(server, player, skinKey); return null; })
                            .whenComplete((unused, failure) -> client.execute(() -> {
                                if (failure != null) storageFailure(server, "Could not mark owned skin", failure);
                                else if (isTarget(server)) { viewsDirty = true; revision++; }
                            }));
                }
            }
            if (!recycled.contains(player.key())) sightings.add(new CollectedHeadLocations.Sighting(
                    found.place().scope() + "/" + found.place().slot(), player.key(), job == null ? "" : job.token,
                    job == null ? null : job.skinKey, found.place(), 0, true));
        }
        RuntimeMetrics.gauge("collection.head_profiles", sources.size());
        return sightings;
    }

    /** Client-thread queues. Capturing textures stays on the client, fetching stays on the two workers. */
    private final class SkinQueue {
        final LinkedHashSet<Candidate> rendered = new LinkedHashSet<>();
        final LinkedHashSet<Candidate> profiles = new LinkedHashSet<>();
        final LinkedHashSet<Candidate> names = new LinkedHashSet<>();
        final LinkedHashSet<SkullJob> heads = new LinkedHashSet<>();
        final ArrayList<Candidate> running = new ArrayList<>(SKIN_WORKERS);
        SkullJob activeHead;

        void request(Candidate candidate, boolean manual) {
            if (recycled.contains(candidate.player.key()) || rateLimited(candidate.player.key())) return;
            candidate.notBefore = 0;
            if (running.contains(candidate)) {
                // A new texture arrived while the old one was being saved. Re-read only the latest.
                candidate.repeat = true;
                return;
            }
            if (manual || candidate.rendered != null) {
                profiles.remove(candidate);
                names.remove(candidate);
                if (manual) rendered.addFirst(candidate);
                else rendered.add(candidate);
            } else if (candidate.profile != null) {
                names.remove(candidate);
                if (!rendered.contains(candidate)) profiles.add(candidate);
            } else if (!rendered.contains(candidate) && !profiles.contains(candidate)) {
                names.add(candidate);
            }
        }

        Candidate next() {
            if (!rendered.isEmpty()) return rendered.removeFirst();
            if (!profiles.isEmpty()) return profiles.removeFirst();
            return names.isEmpty() ? null : names.removeFirst();
        }

        int inFlight() { return running.size() + (activeHead == null ? 0 : 1); }

        int pending() {
            int count = rendered.size() + profiles.size() + names.size() + heads.size();
            if (activeHead != null && !recycled.contains(activeHead.player.key()) && skullJobs.get(activeHead.key) == activeHead) count++;
            for (int i = 0; i < running.size(); i++) {
                var candidate = running.get(i);
                String key = candidate.player.key();
                if (!recycled.contains(key) && seen.get(key) == candidate) count++;
            }
            return count;
        }

        void clear() {
            rendered.clear();
            profiles.clear();
            names.clear();
            heads.clear();
            skullJobs.clear();
            // Cancelled workers still occupy their slots until their completion callbacks arrive.
            for (Candidate candidate : running) candidate.repeat = false;
        }
    }

    private void startSkinJobs(Minecraft client) {
        // Limit submissions per tick even if a future completes inline during capture.
        int slots = SKIN_WORKERS - skinQueue.inFlight();
        if (slots > 0 && skinQueue.activeHead == null && !skinQueue.heads.isEmpty()) {
            lookupSkull(client, skinQueue.heads.removeFirst());
            slots--;
        }
        for (int i = 0; i < slots; i++) {
            Candidate next = skinQueue.next();
            if (next == null) break;
            lookup(client, next);
        }
    }

    private void observeLive(Minecraft client) {
        ClientPacketListener connection = client.getConnection();
        if (connection == null || connection.getServerData() == null || target == null
                || !store.sameServer(target, server(connection.getServerData()))) {
            setLive(null);
            return;
        }
        setLive(connection);
        long started = System.nanoTime();
        long scan = ++rosterScan;
        int listed = 0;
        for (PlayerInfo info : connection.getListedOnlinePlayers()) {
            GameProfile profile = info.getProfile();
            var label = client.gui.hud.getTabList().getNameForDisplay(info);
            var tabName = CollectedDisplayText.readTab(label, profile.name());
            Candidate candidate = observe(profile.id(), profile.name(), CollectedPlayerStore.Source.TAB, profile, tabName);
            if (candidate == null) continue;
            if (!profile.equals(candidate.modelProfile)) {
                candidate.modelProfile = profile;
                candidate.suppliedModel = CollectedPlayerSkin.suppliedModel(profile);
            }
            candidate.skinModel = candidate.suppliedModel == null ? info.getSkin().model() : candidate.suppliedModel;
            if (candidate.lastScan != scan) {
                candidate.lastScan = scan;
                listed++;
            }
            if (storageFailed || recycled.contains(candidate.player.key())) continue;
            var texture = CollectedPlayerSkin.actualTexture(info);
            var rendered = CollectedPlayerSkin.observe(client, profile.id(), texture);
            if (rendered != null && !rendered.equals(candidate.rendered)) {
                updateSkinKey(candidate, null);
                candidate.rendered = rendered;
                skinQueue.request(candidate, false);
            } else if (rendered == null && candidate.rendered != null) {
                candidate.rendered = null;
                updateSkinKey(candidate, null);
            }
            if (rendered != null && rendered.readyImage() == 0 && !candidate.hasSkin && !candidate.hasTab && !candidate.tabPending) {
                captureTab(client, candidate, info, texture);
            }
        }
        // New IDs extend the map before departures are pruned, also detecting one-for-one swaps.
        if (listed != liveById.size() || listed != online.size()) {
            if (listed != liveById.size()) liveById.values().removeIf(c -> c.lastScan != scan);
            online = Set.copyOf(liveById.keySet());
            wishlistCheckedAt = 0;
            revision++;
        }
        RuntimeMetrics.record("collection.roster_observation", started, false);
    }

    private void setLive(ClientPacketListener listener) {
        if (live == listener) return;
        // Queued resource paths belong to this connection's resource pack, which can change on leave.
        if (live != null) {
            skinEpoch++;
            cancelSkinRequests();
            skinQueue.clear();
            skinStates.clear();
            lastMenu = null;
            for (Candidate candidate : seen.values()) candidate.rendered = null;
        }
        live = listener;
        CollectPlayersHeadOwners.reset();
        locationScopes = Set.of(); locationSample = List.of(); locationsSavedAt = 0; selectedHeadLocation = null;
        wishlistCheckedAt = 0; wishlistRevision++;
        if (target != null) {
            var server = target;
            tracked("collection.wishlist_observe", () -> { CollectionWishlist.observe(store, server, List.of()); return null; });
        }
        liveById.clear();
        online = Set.of();
        // Recheck reconnects; a player can have changed their skin between sessions.
        if (listener != null) for (Candidate candidate : seen.values()) { candidate.profile = null; candidate.currentSkinKey = null; }
        revision++;
    }

    private void updateSkinKey(Candidate candidate, String key) {
        if (Objects.equals(candidate.currentSkinKey, key)) return;
        candidate.currentSkinKey = key;
        wishlistCheckedAt = 0;
    }

    private void evaluateWishlist(Minecraft client) {
        // Membership, names, skins and rule edits invalidate the last check. Keep the
        // periodic pass for time-based cooldowns even when the roster is unchanged.
        long now = System.currentTimeMillis();
        if (wishlistPending || now - wishlistCheckedAt < 30_000) return;
        var players = new ArrayList<CollectionWishlist.Live>(online.size());
        for (UUID id : online) {
            Candidate candidate = liveById.get(id);
            if (candidate == null) continue;
            var player = candidate.player;
            players.add(new CollectionWishlist.Live(player.key(), player.name(), candidate.currentSkinKey));
        }
        wishlistCheckedAt = now;
        wishlistPending = true;
        var server = target;
        long selection = targetVersion, epoch = skinEpoch;
        tracked("collection.wishlist_observe", () -> {
            checkSkinSelection(selection, epoch);
            return CollectionWishlist.observe(store, server, players);
        }).whenCompleteAsync((changed, failure) -> {
            wishlistPending = false;
            if (selection != targetVersion || epoch != skinEpoch) return;
            if (failure != null) SparkFixClient.LOGGER.warn("Could not update collection wishlist", failure);
            else if (changed) wishlistRevision++;
        }, client);
    }

    private void saveHeadLocations(Minecraft client, Set<String> scopes, List<CollectedHeadLocations.Sighting> sightings) {
        long now = System.currentTimeMillis();
        if (scopes.equals(locationScopes) && sightings.equals(locationSample) && now - locationsSavedAt < 30_000) return;
        locationScopes = Set.copyOf(scopes); locationSample = List.copyOf(sightings); locationsSavedAt = now;
        var rows = sightings.stream().map(s -> new CollectedHeadLocations.Sighting(s.id(), s.playerKey(), s.token(),
                s.skinKey(), s.place(), now, s.present())).toList();
        var server = target; long selection = targetVersion, epoch = skinEpoch;
        tracked("collection.locations_save", () -> {
            checkSkinSelection(selection, epoch);
            CollectedHeadLocations.observe(store, server, scopes, rows);
            return null;
        }).whenComplete((unused, failure) -> client.execute(() -> {
            if (failure != null && selection == targetVersion && epoch == skinEpoch) { locationsSavedAt = 0;
                SparkFixClient.LOGGER.warn("Could not save head locations", failure); }
            if (selection == targetVersion && epoch == skinEpoch && selectedHeadLocation != null && scopes.contains(selectedHeadLocation.place().scope())) {
                String id = selectedHeadLocation.id();
                selectedHeadLocation = rows.stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
            }
        }));
    }

    private SkullJob observeHead(CollectedPlayerStore.Player player, CollectedSkullSkin.Source source, boolean inContainer) {
        if (inContainer) {
            containerHeads.add(player.key());
            if (seenInContainer.add(player.key())) {
                pendingContainers.add(player.key());
                dirty = true;
            }
        }
        if (storageFailed || recycled.contains(player.key()) || source == null) return null;
        var key = new SkullKey(player.key(), source);
        var previous = skullJobs.get(key);
        if (previous != null) {
            if (previous.notBefore != 0 && System.nanoTime() - previous.notBefore >= 0 && previous != skinQueue.activeHead) {
                previous.notBefore = 0;
                skinQueue.heads.add(previous);
                revision++;
            }
            return previous;
        }
        if (skullJobs.size() >= MAX_SKULL_REQUESTS) {
            var old = skullJobs.entrySet().stream().filter(entry -> !skinQueue.heads.contains(entry.getValue()) && entry.getValue() != skinQueue.activeHead)
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            if (old == null) return null;
            skullJobs.remove(old);
        }
        var job = new SkullJob(player, key);
        skullJobs.put(key, job);
        skinQueue.heads.add(job);
        revision++;
        return job;
    }

    private void lookupSkull(Minecraft client, SkullJob job) {
        var server = target;
        long selection = targetVersion, epoch = skinEpoch, started = System.nanoTime();
        var player = job.player;
        var request = CollectedSkullSkin.capture(client, job.key.source());
        var proxy = client.getProxy();
        revision++;
        if (request == null) {
            job.notBefore = System.nanoTime() + LOOKUP_RETRY;
            skinStates.put(player.key(), new SkinStatus(SkinPhase.FAILED, skinStatus(player.key()).originalAvailable(),
                    "SKIN_SOURCE_UNAVAILABLE", System.currentTimeMillis() + TimeUnit.NANOSECONDS.toMillis(LOOKUP_RETRY)));
            return;
        }
        skinQueue.activeHead = job;
        skinStates.put(player.key(), new SkinStatus(SkinPhase.DOWNLOADING, skinStatus(player.key()).originalAvailable(), null, 0));
        var skinRequest = newSkinRequest(30);
        CompletableFuture.supplyAsync(() -> {
            checkSkinSelection(selection, epoch);
            try { return CollectedSkullSkin.fetch(request, proxy, skinRequest); }
            catch (IOException failure) { throw new java.util.concurrent.CompletionException(failure); }
        }, skins).thenCompose(result -> {
            checkSkinSelection(selection, epoch);
            if (result == null) return CompletableFuture.<CollectedSkullSkin.Result>completedFuture(null);
            return submit(() -> {
                checkSkinSelection(selection, epoch);
                skinRequest.check();
                store.saveSkull(server, player, result.skin(), result.head(), result.face(), result.model());
                if (result.skin() != null) CollectedSkinSources.remember(store, server, player, true, result.skin(), result.url(), result.model());
                String skinKey = result.skin() != null ? "head:" + CollectedSkinHistory.pixelHash(result.skin())
                        : result.face() != null ? "face:" + CollectedSkinHistory.pixelHash(result.face()) : null;
                job.skinKey = skinKey;
                if (skinKey != null) {
                    if (job.owned) store.stampOwnedSkin(server, player, skinKey);
                    CollectedHeadLocations.resolveSkin(store, server, job.token, skinKey);
                }
                return result;
            });
        }).whenComplete((result, failure) -> { finishSkinRequest(skinRequest); client.execute(() -> {
            skinQueue.activeHead = null;
            RuntimeMetrics.record("collection.skull_lookup", started, failure != null);
            if (selection != targetVersion || epoch != skinEpoch) return;
            if (failure != null && !stopping) {
                SparkFixClient.LOGGER.warn("Could not fetch or save collected head preview for {}", player.name(), failure);
            }
            boolean retry = failure != null || result == null;
            long retryAt = retry ? BackendOperations.retryAt(failure) : 0;
            job.notBefore = retry ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0, retryAt - System.currentTimeMillis())) : 0;
            skinStates.put(player.key(), new SkinStatus(retry ? SkinPhase.FAILED
                    : result.skin() != null ? SkinPhase.READY : SkinPhase.AVATAR_ONLY,
                    skinStatus(player.key()).originalAvailable() || result != null && result.skin() != null,
                    retry ? failure == null ? "SKIN_SOURCE_UNAVAILABLE" : BackendOperations.errorCode(failure) : null,
                    retryAt));
            if (isTarget(server)) { viewsDirty = true; revision++; }
        }); });
    }

    private record SkullKey(String playerKey, CollectedSkullSkin.Source source) { }

    private static final class SkullJob {
        final CollectedPlayerStore.Player player;
        final SkullKey key;
        final String token = UUID.randomUUID().toString();
        volatile boolean owned;
        volatile String skinKey;
        long notBefore;

        SkullJob(CollectedPlayerStore.Player player, SkullKey key) {
            this.player = player;
            this.key = key;
        }
    }

    private Candidate observe(UUID id, String rawName, CollectedPlayerStore.Source source, GameProfile profile, CollectedDisplayText tabName) {
        String name = cleanName(rawName, 128, "");
        if (id != null && id.getMostSignificantBits() == 0 && id.getLeastSignificantBits() == 0) id = null;
        if (source == CollectedPlayerStore.Source.HEAD ? id == null && name.isEmpty() : id == null || name.isEmpty()) return null;
        var previous = profile == null ? null : liveById.get(id);
        if (previous == null) {
            previous = seen.get(CollectedPlayerStore.Player.keyFor(id, name));
            if (profile != null && previous != null) liveById.put(id, previous);
        }
        if (previous == null) {
            var player = CollectedPlayerStore.Player.of(id, name, source, tabName);
            var candidate = new Candidate(player, profile);
            if (source != CollectedPlayerStore.Source.HEAD) skinQueue.request(candidate, false);
            seen.put(player.key(), candidate);
            if (profile != null) liveById.put(id, candidate);
            pendingPlayers.add(candidate);
            dirty = true;
            return candidate;
        }
        var updated = previous.player.observe(name, source, tabName);
        if (updated != previous.player) {
            if (!updated.name().equals(previous.player.name())) wishlistCheckedAt = 0;
            previous.player = updated;
            pendingPlayers.add(previous);
            dirty = true;
        }
        if (profile != null && !profile.equals(previous.profile)) {
            updateSkinKey(previous, null);
            previous.profile = profile;
            skinQueue.request(previous, false);
        } else if (source != CollectedPlayerStore.Source.HEAD && previous.notBefore != 0 && System.nanoTime() - previous.notBefore >= 0) {
            skinQueue.request(previous, false);
        }
        return previous;
    }

    private void lookup(Minecraft client, Candidate candidate) {
        var server = target;
        long selection = targetVersion;
        long epoch = skinEpoch;
        long started = System.nanoTime();
        var player = candidate.player;
        var profile = candidate.profile;
        var observedTexture = candidate.rendered;
        var rendered = CollectedPlayerSkin.capture(client, observedTexture);
        var model = candidate.skinModel;
        var session = client.services().sessionService();
        var proxy = client.getProxy();
        skinQueue.running.add(candidate);
        skinStates.put(player.key(), new SkinStatus(SkinPhase.DOWNLOADING, candidate.hasSkin, null, 0));
        revision++;
        var skinRequest = newSkinRequest(30);
        CompletableFuture.supplyAsync(() -> {
            checkSkinSelection(selection, epoch);
            boolean saved = false;
            try {
                saved = store.hasSkin(server, player);
                var fetched = CollectedPlayerSkin.fetchWithSource(session, proxy, profile, rendered, player, saved, skinRequest);
                byte[] bytes = fetched == null ? null : fetched.png();
                if (bytes == null && !saved) bytes = store.readStoredSkin(server, player);
                byte[] portraitSkin = rendered != null && rendered.featureSkin() != null ? rendered.featureSkin() : bytes;
                return bytes == null ? new SkinResult(null, null, saved, false, model)
                        : new SkinResult(bytes, CollectedPlayerImages.head(portraitSkin), saved, false, model, null, 0, null,
                                fetched == null ? null : fetched.url());
            }
            catch (java.util.concurrent.CancellationException cancelled) { throw cancelled; }
            catch (IOException | RuntimeException e) {
                SparkFixClient.LOGGER.debug("Could not obtain skin for collected player {}", player.name(), e);
                return new SkinResult(null, null, saved, true, model, BackendOperations.errorCode(e), BackendOperations.retryAt(e));
            }
        }, skins).thenCompose(result -> {
            checkSkinSelection(selection, epoch);
            if (stopping || !SparkFixConfig.collectPlayersEnabled() || result.skin() == null) {
                return CompletableFuture.completedFuture(result);
            }
            return submit(() -> {
                checkSkinSelection(selection, epoch);
                skinRequest.check();
                store.saveSkin(server, player, result.skin(), result.head(), result.model());
                CollectedSkinSources.remember(store, server, player, false, result.skin(), result.sourceUrl(), result.model());
                return new SkinResult(null, null, true, false, result.model(), null, 0,
                        "head:" + CollectedSkinHistory.pixelHash(result.skin()), result.sourceUrl());
            });
        }).whenComplete((saved, failure) -> { finishSkinRequest(skinRequest); client.execute(() -> {
            skinQueue.running.remove(candidate);
            boolean repeat = candidate.repeat;
            candidate.repeat = false;
            RuntimeMetrics.record("collection.skin_lookup", started, failure != null || saved != null && saved.retry());
            if (selection != targetVersion || epoch != skinEpoch) {
                // A reload can queue the new texture while the cancelled worker still holds the slot.
                if (repeat) skinQueue.request(candidate, false);
                return;
            }
            if (saved != null) {
                if (saved.skinKey() != null && Objects.equals(profile, candidate.profile)
                        && Objects.equals(observedTexture, candidate.rendered)) updateSkinKey(candidate, saved.skinKey());
                candidate.hasSkin = saved.saved();
                candidate.notBefore = saved.retry() ? System.nanoTime()
                        + TimeUnit.MILLISECONDS.toNanos(Math.max(0, saved.retryAtMillis() - System.currentTimeMillis())) : 0;
                skinStates.put(player.key(), new SkinStatus(saved.retry() ? SkinPhase.FAILED : saved.saved() ? SkinPhase.READY
                        : candidate.hasTab ? SkinPhase.AVATAR_ONLY : SkinPhase.NAME_ONLY, saved.saved(),
                        saved.errorCode(), saved.retryAtMillis()));
            }
            if (repeat) skinQueue.request(candidate, false);
            if (failure != null) skinStates.put(player.key(), new SkinStatus(SkinPhase.FAILED, candidate.hasSkin, "SKIN_SAVE_FAILED", 0));
            if (failure != null && !stopping) storageFailure(server, "Could not save collected skin for " + player.name(), failure);
            if (isTarget(server)) { viewsDirty = true; revision++; }
        }); });
    }

    private record SkinResult(byte[] skin, byte[] head, boolean saved, boolean retry, PlayerModelType model, String errorCode,
                              long retryAtMillis, String skinKey, String sourceUrl) {
        SkinResult(byte[] skin, byte[] head, boolean saved, boolean retry, PlayerModelType model, String errorCode, long retryAtMillis) {
            this(skin, head, saved, retry, model, errorCode, retryAtMillis, null, null);
        }
        SkinResult(byte[] skin, byte[] head, boolean saved, boolean retry, PlayerModelType model) {
            this(skin, head, saved, retry, model, retry ? "SKIN_FETCH_FAILED" : null,
                    retry ? System.currentTimeMillis() + 120_000 : 0);
        }
    }

    private void checkSkinSelection(long selection, long epoch) {
        if (selection != targetVersion || epoch != skinEpoch || stopping || !SparkFixConfig.collectPlayersEnabled())
            throw new java.util.concurrent.CancellationException("Collection skin context changed");
    }

    private SkinRequest newSkinRequest(long seconds) {
        var request = new SkinRequest(seconds);
        skinRequests.add(request);
        return request;
    }

    private void finishSkinRequest(SkinRequest request) {
        skinRequests.remove(request);
        request.close();
    }

    private void cancelSkinRequests() { skinRequests.forEach(SkinRequest::cancel); }

    private void changeSelection() {
        targetVersion++;
        cancelSkinRequests();
        // A stale refresh callback must not leave the new selection permanently pending.
        archiveRefreshRequest++;
        archiveRefreshPending = false;
        archiveRefreshAgain = false;
    }

    private void captureTab(Minecraft client, Candidate candidate, PlayerInfo info, ClientAsset.Texture texture) {
        var face = captureFace(client, texture.texturePath(), info.showHat());
        if (face == null) return;
        candidate.tabPending = true;
        var server = target;
        var player = candidate.player;
        submit(() -> {
            return store.hasTab(server, player) || store.saveTab(server, player, face.encode());
        }).whenComplete((saved, failure) -> client.execute(() -> {
            candidate.tabPending = false;
            if (failure != null) {
                storageFailure(server, "Could not save TAB avatar for " + player.name(), failure);
            } else candidate.hasTab = Boolean.TRUE.equals(saved);
            if (candidate.hasTab && isTarget(server)) viewsDirty = true;
        }));
    }

    private record TabFace(int[] pixels, boolean hat) {
        byte[] encode() throws IOException { return CollectedPlayerImages.tabFace(pixels, 48, hat); }
    }

    private static TabFace captureFace(Minecraft client, Identifier id, boolean hat) {
        // The renderer owns the image; copy just the two 8x8 face regions before returning.
        if (!(client.getTextureManager().getTexture(id) instanceof DynamicTexture dynamic)) return null;
        var image = dynamic.getPixels();
        if (image == null || image.getWidth() < 48 || image.getHeight() < 16) return null;
        int scale = Math.max(1, image.getWidth() / 64);
        if (image.getWidth() < 48 * scale || image.getHeight() < 16 * scale) scale = 1;
        var pixels = new int[48 * 16];
        boolean hasHatPixels = false;
        for (int y = 8; y < 16; y++) {
            int sy = y * scale + scale / 2;
            for (int x = 8; x < 16; x++) pixels[y * 48 + x] = image.getPixel(x * scale + scale / 2, sy);
            for (int x = 40; x < 48; x++) {
                int argb = image.getPixel(x * scale + scale / 2, sy);
                pixels[y * 48 + x] = argb;
                if ((argb >>> 24) != 0) hasHatPixels = true;
            }
        }
        return new TabFace(pixels, hat || hasHatPixels);
    }

    private record StampWrite(String serverKey, String playerKey) { }

    void setStamped(Minecraft client, String serverKey, CollectedPlayerStore.Player player, boolean stamped) {
        var texture = stamped && target != null && target.key().equals(serverKey) ? liveTexture(player.uuid()) : null;
        var rendered = texture == null ? null : CollectedPlayerSkin.capture(client,
                CollectedPlayerSkin.observe(client, player.uuid(), texture));
        var face = texture != null && (rendered == null || rendered.pixels() == null)
                ? captureFace(client, texture.texturePath(), liveHat(player.uuid())) : null;
        updatePlayer(client, serverKey, player.key(), server -> {
            byte[] portrait = CollectedPlayerSkin.stampPortrait(rendered);
            if (portrait == null && face != null) portrait = CollectedPlayerImages.stampPortrait(face.encode(), CollectedPlayerImages.FACE_SIZE);
            store.setStamped(server, player, stamped, portrait);
        });
    }

    void setIgnored(Minecraft client, String serverKey, CollectedPlayerStore.Player player, boolean ignored) {
        updatePlayer(client, serverKey, player.key(), server -> store.setIgnored(server, player, ignored));
    }

    void setSkinMark(Minecraft client, String serverKey, CollectedPlayerStore.Player player,
                     String skinKey, CollectedPlayerStore.SkinMark mark) {
        updatePlayer(client, serverKey, player.key(), server -> store.setSkinMark(server, player, skinKey, mark));
    }

    void setHeadLink(Minecraft client, String serverKey, CollectedPlayerStore.Player nameOnly, String tabKeyOrNull) {
        updatePlayer(client, serverKey, nameOnly.key(), server -> store.setHeadLink(server, nameOnly, tabKeyOrNull));
    }

    void setStampDetails(Minecraft client, String serverKey, CollectedPlayerStore.Player player, String note, String photo) {
        updatePlayer(client, serverKey, player.key(), server -> store.setStampDetails(server, player, note, photo));
    }

    @FunctionalInterface
    private interface PlayerUpdate { void write(CollectedPlayerStore.Server server) throws IOException; }

    private void updatePlayer(Minecraft client, String serverKey, String key, PlayerUpdate update) {
        var server = target;
        if (stopping || server == null || !server.key().equals(serverKey)) return;
        var write = new StampWrite(serverKey, key);
        if (!stampWrites.add(write)) return;
        revision++;
        tracked("collection.player:" + serverKey + "/" + key, () -> {
            update.write(server);
            return null;
        }).whenComplete((ignored, failure) -> client.execute(() -> {
            stampWrites.remove(write);
            if (failure != null) SparkFixClient.LOGGER.warn("Could not update collected player ({}, {})", server.address(), key, failure);
            if (!isTarget(server)) return;
            revision++;
            if (failure != null) {
                failedStamp = key;
                return;
            }
            if (key.equals(failedStamp)) failedStamp = null;
            // Refresh committed data and ignore any snapshot taken before the write.
            stampVersion++;
            viewsDirty = true;
            refreshViews(client);
        }));
    }

    void setDeleted(Minecraft client, String serverKey, CollectedPlayerStore.Player player, boolean deleted) {
        var server = target;
        if (stopping || server == null || !server.key().equals(serverKey)) return;
        var write = new StampWrite(serverKey, player.key());
        if (!stampWrites.add(write)) return;
        tracked("collection.recycle:" + serverKey + "/" + player.key(), () -> {
            store.setDeleted(server, player, deleted);
            return null;
        }).whenComplete((ignored, failure) -> client.execute(() -> {
            stampWrites.remove(write);
            if (failure != null) SparkFixClient.LOGGER.warn("Could not update player recycle bin ({}, {})", server.address(), player.key(), failure);
            if (!isTarget(server)) return;
            recycleFailed = failure != null;
            revision++;
            if (failure != null) return;
            stampVersion++;
            viewsDirty = true;
            if (!deleted) {
                skullJobs.values().removeIf(job -> job != skinQueue.activeHead && job.player.key().equals(player.key()));
            }
            refreshViews(client);
        }));
    }

    void retryStorage(Minecraft client) {
        if (target == null) return;
        storageFailed = false;
        pendingPlayers.addAll(seen.values());
        dirty = true;
        revision++;
        queueMissingSkins();
        flush(client);
    }

    private void flush(Minecraft client) {
        if (target == null || !dirty || storageFailed) return;
        var server = target;
        List<CollectedPlayerStore.Player> names = new ArrayList<>(pendingPlayers.size());
        for (Candidate candidate : pendingPlayers) names.add(candidate.player);
        pendingPlayers.clear();
        var containers = Set.copyOf(pendingContainers);
        pendingContainers.clear();
        dirty = false;
        submit(() -> {
            store.record(server, names, containers);
            return null;
        }).whenComplete((rows, failure) -> client.execute(() -> {
            if (failure != null) {
                if (isTarget(server)) pendingContainers.addAll(containers);
                storageFailure(server, "Could not save collected player names", failure);
            } else if (isTarget(server)) {
                viewsDirty = true;
                if (containerPrompt != null && !containerHeads.isEmpty()) refreshViews(client);
            }
        }));
    }

    void refreshViews(Minecraft client) {
        if (target == null || !viewsDirty || viewsPending || storageFailed) return;
        var server = target;
        viewsDirty = false;
        viewsPending = true;
        long stampAtRead = stampVersion;
        long selection = targetVersion;
        // Compare immutable snapshots and build the indexes on the collection worker.
        // A superseded read must never replace a newer server or stamp selection.
        var previous = views;
        submit(() -> {
            var snapshot = store.snapshot(server);
            return new ViewUpdate(snapshot.server(), previous.equals(snapshot.players())
                    ? null : prepareViews(snapshot.players()));
        }).whenComplete((snapshot, failure) -> client.execute(() -> {
            viewsPending = false;
            if (selection != targetVersion) return;
            if (failure != null) storageFailure(server, "Could not read collected player list", failure);
            else if (stampAtRead == stampVersion) {
                showAppearance(snapshot.server());
                if (snapshot.index() != null) showViews(snapshot.index());
                maybePromptContainerStamps(client);
            } else viewsDirty = true;
        }));
    }

    private void maybePromptContainerStamps(Minecraft client) {
        if (containerPrompt == null) return;
        boolean current = target != null && live != null && live == client.getConnection()
                && client.gui.screen() == containerPrompt.screen && client.player != null
                && containerPrompt.screen.getMenu() == client.player.containerMenu && client.player.containerMenu == lastMenu;
        containerPrompt.show(current ? containerCandidates(containerHeads) : Map.of());
    }

    /** A count is per archive row, even when both its named head and UUID appear in the chest. */
    private Map<String, String> containerCandidates(Set<String> owners) {
        if (owners.isEmpty() || storageFailed) return Map.of();
        var candidates = new LinkedHashMap<String, String>();
        for (String owner : owners) {
            var view = displayViewsByKey.get(owner);
            if (view == null || view.deleted() || promptedContainerHeads.contains(owner)) continue;
            var player = view.player();
            if (player.stamped() || player.ignored() || promptedContainerHeads.contains(player.key())
                    || !stampWrites.isEmpty() && stampWrites.contains(new StampWrite(target.key(), player.key()))) continue;
            candidates.put(owner, player.key());
        }
        return candidates;
    }

    private void removeContainerPrompt() {
        if (containerPrompt != null) {
            containerPrompt.show(Map.of());
            var widgets = Screens.getWidgets(containerPrompt.screen);
            widgets.remove(containerPrompt.accept);
            widgets.remove(containerPrompt.dismiss);
            containerPrompt = null;
        }
    }

    private void stampContainerPlayers(Minecraft client, Map<String, String> confirmed) {
        var server = target;
        var menu = lastMenu;
        var writes = confirmed.values().stream().distinct().map(key -> new StampWrite(server.key(), key)).toList();
        stampWrites.addAll(writes);
        tracked("collection.container_stamps", () -> {
            store.stampContainerPlayers(server, confirmed);
            return null;
        }).whenComplete((ignored, failure) -> client.execute(() -> {
            stampWrites.removeAll(writes);
            if (!isTarget(server)) return;
            if (failure != null) {
                SparkFixClient.LOGGER.warn("Could not mark heads found in a container as collected ({})", server.address(), failure);
                failedStamp = writes.getFirst().playerKey();
                if (menu == lastMenu) {
                    promptedContainerHeads.removeAll(confirmed.keySet());
                    promptedContainerHeads.removeAll(confirmed.values());
                }
            }
            revision++;
            stampVersion++;
            viewsDirty = true;
            refreshViews(client);
        }));
    }

    private void storageFailure(CollectedPlayerStore.Server server, String message, Throwable failure) {
        SparkFixClient.LOGGER.warn("{} ({})", message, server.address(), failure);
        if (isTarget(server)) {
            storageFailed = true;
            revision++;
        }
    }

    private record ViewUpdate(CollectedPlayerStore.ServerView server, ViewIndex index) {}
    private record ViewIndex(List<CollectedPlayerStore.View> rows, List<CollectedPlayerStore.View> sorted,
                             Map<String, CollectedPlayerStore.View> byKey, Map<String, CollectedPlayerStore.View> displayByKey,
                             Map<String, CollectedPlayerStore.View> byName,
                             Set<String> recycled, List<ModulePortrait> portraits) {}

    private static ViewIndex prepareViews(List<CollectedPlayerStore.View> rows) {
        record Named(String label, CollectedPlayerStore.View view) {}
        var sorted = new ArrayList<Named>(rows.size());
        var byKey = HashMap.<String, CollectedPlayerStore.View>newHashMap(rows.size());
        var displayByKey = HashMap.<String, CollectedPlayerStore.View>newHashMap(rows.size());
        var byName = HashMap.<String, CollectedPlayerStore.View>newHashMap(rows.size());
        var ambiguous = new HashSet<String>();
        var deleted = new HashSet<String>();
        var available = new ArrayList<ModulePortrait>();
        for (var row : rows) {
            sorted.add(new Named(row.displayName(), row));
            byKey.put(row.player().key(), row);
            displayByKey.put(row.player().key(), row);
            if (row.headOwner() != null) displayByKey.put(row.headOwner().key(), row);
            if (row.player().uuid() != null) {
                String name = row.player().name().toLowerCase(Locale.ROOT);
                if (byName.putIfAbsent(name, row) != null) ambiguous.add(name);
            }
            if (row.deleted()) {
                deleted.add(row.player().key());
                if (row.headOwner() != null) deleted.add(row.headOwner().key());
                continue;
            }
            var skin = row.skin() != null ? row.skin() : row.skullSkin();
            var fallback = row.head() != null ? row.head() : row.skullHead() != null ? row.skullHead()
                    : row.tab() != null ? row.tab() : row.skullFace();
            if (skin != null || fallback != null) available.add(new ModulePortrait(skin, fallback));
        }
        ambiguous.forEach(byName::remove);
        // Preserve archive order for other consumers and for equal display names.
        sorted.sort(Comparator.comparing(Named::label, String.CASE_INSENSITIVE_ORDER));
        return new ViewIndex(rows, sorted.stream().map(Named::view).toList(), Map.copyOf(byKey), Map.copyOf(displayByKey),
                Map.copyOf(byName), Set.copyOf(deleted), List.copyOf(available));
    }

    private void showViews(ViewIndex index) {
        views = index.rows();
        sortedViews = index.sorted();
        viewsByKey = index.byKey();
        displayViewsByKey = index.displayByKey();
        uniqueAccountsByName = index.byName();
        if (!recycled.equals(index.recycled())) {
            var previous = recycled;
            recycled = index.recycled();
            if (!recycled.isEmpty()) {
                skinQueue.rendered.removeIf(c -> recycled.contains(c.player.key()));
                skinQueue.profiles.removeIf(c -> recycled.contains(c.player.key()));
                skinQueue.names.removeIf(c -> recycled.contains(c.player.key()));
                skinQueue.heads.removeIf(job -> recycled.contains(job.player.key()));
            }
            for (String key : previous) {
                Candidate candidate = seen.get(key);
                if (!recycled.contains(key) && candidate != null && !candidate.hasSkin
                        && candidate.player.source() != CollectedPlayerStore.Source.HEAD) {
                    skinQueue.request(candidate, false);
                }
            }
        }
        portraits = index.portraits();
        portraitIndex = portraits.isEmpty() ? 0 : Math.floorMod(portraitIndex, portraits.size());
        revision++;
    }

    private void showAppearance(CollectedPlayerStore.ServerView server) {
        if (!Objects.equals(appearance, server)) { appearance = server; revision++; }
    }

    private boolean isTarget(CollectedPlayerStore.Server server) {
        return store.sameServer(target, server);
    }

    private <T> CompletableFuture<T> submit(Callable<T> operation) {
        diskQueued.incrementAndGet();
        long queuedAt = System.nanoTime();
        try {
            return CompletableFuture.supplyAsync(() -> {
                diskQueued.decrementAndGet();
                RuntimeMetrics.record("collection.disk_wait", queuedAt, false);
                long started = System.nanoTime();
                boolean failed = false;
                try {
                    if (!recovered) { CollectionArchiveTransfer.recover(store.root()); recovered = true; }
                    return operation.call();
                }
                catch (Exception e) { failed = true; throw new java.util.concurrent.CompletionException(e); }
                finally { RuntimeMetrics.record("collection.disk_work", started, failed); }
            }, disk);
        } catch (java.util.concurrent.RejectedExecutionException failure) {
            diskQueued.decrementAndGet();
            return CompletableFuture.failedFuture(failure);
        }
    }

    private void stop(Minecraft client) {
        removeContainerPrompt();
        cancelProbe();
        flush(client);
        stopping = true;
        if (activePreview != null) activePreview.cancel();
        cancelSkinRequests();
        skins.shutdown(); // Drain queued readers so their Futures complete as cancelled.
        disk.execute(() -> {
            try { transfers.discardPreview(); }
            catch (IOException failure) { SparkFixClient.LOGGER.warn("Could not clean up collection import preview", failure); }
        });
        disk.shutdown();
        boolean interrupted = false;
        while (!disk.isTerminated()) {
            try {
                if (!disk.awaitTermination(1, TimeUnit.MINUTES)) {
                    SparkFixClient.LOGGER.warn("Waiting for collected player files to finish saving during shutdown");
                }
            } catch (InterruptedException exception) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    Identifier liveAvatar(UUID id) {
        var texture = liveTexture(id);
        return texture == null ? null : texture.texturePath();
    }

    private ClientAsset.Texture liveTexture(UUID id) {
        if (live == null || !isOnline(id)) return null;
        PlayerInfo info = live.getPlayerInfo(id);
        return info == null ? null : CollectedPlayerSkin.actualTexture(info);
    }

    boolean liveHat(UUID id) {
        PlayerInfo info = live == null || id == null ? null : live.getPlayerInfo(id);
        return info != null && info.showHat();
    }

    private static String cleanName(String text, int limit, String fallback) {
        if (text == null) return fallback;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < ' ' || c == 127) {
                text = CONTROL.matcher(text).replaceAll("");
                break;
            }
        }
        String value = text.strip();
        if (value.isEmpty()) return fallback;
        int end = Math.min(limit, value.length());
        if (Character.isHighSurrogate(value.charAt(end - 1))) end--;
        return end == 0 ? fallback : value.substring(0, end);
    }

    private final class ContainerStampPrompt {
        private final AbstractContainerScreen<?> screen;
        private final Button accept;
        private final Button dismiss;
        private final Set<Integer> capturedButtons = new HashSet<>();
        private final IntegrationSettingsStyle.HoverFade visibleFade = new IntegrationSettingsStyle.HoverFade(160_000_000f);
        private Map<String, String> displayed = Map.of();
        private int bannerX, bannerY, bannerWidth, bannerHeight;

        ContainerStampPrompt(AbstractContainerScreen<?> screen) {
            this.screen = screen;
            accept = new SettingsButton(0, 0, 1, 20, Component.empty(), () -> answer(true));
            dismiss = new SettingsButton(0, 0, 1, 20,
                    Component.translatable("gui.spark_fix.collect_players.container_skip"), () -> answer(false));
            accept.visible = dismiss.visible = false;
            Screens.getWidgets(screen).add(accept);
            Screens.getWidgets(screen).add(dismiss);
            // Draw a subtle translucent cool-glass banner behind the prompt controls with smooth entrance.
            ScreenEvents.beforeExtract(screen).register((unused, graphics, mouseX, mouseY, tick) -> {
                if (containerPrompt != this || !accept.visible) return;
                float alpha = visibleFade.sample(true);
                int slide = Math.round((1f - alpha) * -4f);
                int bg = IntegrationSettingsStyle.withAlpha(IntegrationSettingsStyle.SHEET, alpha);
                int border = IntegrationSettingsStyle.withAlpha(IntegrationSettingsStyle.SHEET_BORDER, alpha);
                int accent = IntegrationSettingsStyle.withAlpha(IntegrationSettingsStyle.ACCENT, alpha);
                IntegrationSettingsStyle.roundedRect(graphics, bannerX - 1, bannerY + slide - 1,
                        bannerWidth + 2, bannerHeight + 2, 8, border);
                IntegrationSettingsStyle.roundedRect(graphics, bannerX, bannerY + slide,
                        bannerWidth, bannerHeight, 8, bg);
                graphics.fill(bannerX + 8, bannerY + slide, bannerX + bannerWidth - 8, bannerY + slide + 1, accent);
            });
            // Menu release handlers process slots even after a widget consumed the press.
            ScreenMouseEvents.allowMouseClick(screen).register((unused, event) -> {
                Button button = accept.isMouseOver(event.x(), event.y()) ? accept
                        : dismiss.isMouseOver(event.x(), event.y()) ? dismiss : null;
                if (button == null) return true;
                capturedButtons.add(event.button());
                screen.setFocused(button);
                button.mouseClicked(event, false);
                return false;
            });
            ScreenMouseEvents.allowMouseDrag(screen).register((unused, event, dx, dy) -> !capturedButtons.contains(event.button()));
            ScreenMouseEvents.allowMouseRelease(screen).register((unused, event) -> !capturedButtons.remove(event.button()));
        }

        void show(Map<String, String> candidates) {
            if (displayed.equals(candidates)) return;
            displayed = Map.copyOf(candidates);
            boolean showing = !candidates.isEmpty();
            accept.visible = dismiss.visible = showing;
            visibleFade.sample(showing);
            if (!showing) {
                if (screen.getFocused() == accept || screen.getFocused() == dismiss) screen.setFocused(null);
                return;
            }
            int count = new HashSet<>(candidates.values()).size();
            accept.setMessage(Component.translatable("gui.spark_fix.collect_players.container_collect", count));
            accept.setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.collect_players.container_stamp_message", count)));
            var font = Minecraft.getInstance().font;
            int maxWidth = Math.max(2, screen.width - 16);
            int gap = Math.min(6, maxWidth - 2);
            int skipWidth = Math.min(font.width(dismiss.getMessage()) + 16, (maxWidth - gap) / 2);
            int acceptWidth = Math.min(font.width(accept.getMessage()) + 18, maxWidth - gap - skipWidth);
            int totalButtonsWidth = acceptWidth + gap + skipWidth;
            int x = (screen.width - totalButtonsWidth) / 2;
            int y = 6;
            bannerX = x - 6;
            bannerY = y - 4;
            bannerWidth = totalButtonsWidth + 12;
            bannerHeight = 28;
            accept.setRectangle(acceptWidth, 20, x, y);
            dismiss.setRectangle(skipWidth, 20, x + acceptWidth + gap, y);
        }

        private void answer(boolean collect) {
            var client = Minecraft.getInstance();
            if (containerPrompt != this || client.gui.screen() != screen || client.player == null || live == null
                    || live != client.getConnection() || target == null || !SparkFixConfig.collectPlayersEnabled()
                    || screen.getMenu() != lastMenu || client.player.containerMenu != lastMenu) return;
            containerHeads.clear();
            CollectPlayersHeadOwners.scan(client, (owner, profile, stored) -> {
                if (stored) containerHeads.add(CollectedPlayerStore.Player.keyFor(owner.uuid(), owner.name()));
            });
            var current = containerCandidates(containerHeads);
            var confirmed = new LinkedHashMap<>(current);
            confirmed.entrySet().retainAll(displayed.entrySet());
            promptedContainerHeads.addAll(confirmed.keySet());
            promptedContainerHeads.addAll(confirmed.values());
            if (collect && !confirmed.isEmpty()) stampContainerPlayers(client, confirmed);
            show(containerCandidates(containerHeads));
        }
    }

    private static final class Candidate {
        CollectedPlayerStore.Player player;
        GameProfile profile;
        GameProfile modelProfile;
        PlayerModelType suppliedModel;
        CollectedPlayerSkin.Observed rendered;
        long lastScan;
        boolean repeat;
        boolean hasSkin;
        boolean hasTab;
        boolean tabPending;
        long notBefore;
        PlayerModelType skinModel = PlayerModelType.WIDE;
        String currentSkinKey;

        Candidate(CollectedPlayerStore.Player player, GameProfile profile) {
            this.player = player;
            this.profile = profile;
        }
    }
}
