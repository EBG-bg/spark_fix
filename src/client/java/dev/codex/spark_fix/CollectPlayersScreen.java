package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Vanilla controls and a scrollable gallery of the selected server's local collection. */
final class CollectPlayersScreen extends Screen {
    private static final String PREFIX = "gui.spark_fix.collect_players.";
    private static final int LIST_TOP = 102;
    private static final int CHECK_SIZE = 17;
    private static final Identifier UNCHECKED = Identifier.withDefaultNamespace("widget/checkbox");
    private static final Identifier UNCHECKED_FOCUSED = Identifier.withDefaultNamespace("widget/checkbox_highlighted");
    private static final Identifier CHECKED = Identifier.withDefaultNamespace("widget/checkbox_selected");
    private static final Identifier CHECKED_FOCUSED = Identifier.withDefaultNamespace("widget/checkbox_selected_highlighted");
    private final Screen parent;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectedPlayerTextures textures;
    private ServerButton serverButton;
    private PlayerList list;
    private Button join;
    private Button refresh;
    private Button folder;
    private Button undoButton;
    private EditBox search;
    private Button stampFilterButton;
    private Button recycleButton;
    private Button speed;
    private Button wishlistButton;
    private Button locationsButton;
    private Button integrityButton;
    private int wishlistNoticeCount;
    private String wishlistLoadedServer;
    private int wishlistRequest;
    private StampFilter stampFilter = StampFilter.ALL;
    private boolean recycleBin;
    private int activeCount;
    private int recycledCount;
    private int stampedCount;
    private int nowCount;
    private ServerData selection;
    private List<CollectedPlayerStore.View> displayed = List.of();
    private long revision = -1;
    private long wishlistRevision = -1;
    private long archiveRevision = -1;
    private Set<UUID> previousOnline = Set.of();
    private int viewTicks;
    private int left;
    private int panelWidth;
    private int listTop = LIST_TOP;
    private boolean directoryFailed;
    private boolean invalidServer;
    private String serverKey;
    private Component status = Component.empty();

    private static Component speedLabel() {
        double speed = SparkFixConfig.collectionScroll();
        return Component.literal((speed == (int)speed ? Integer.toString((int)speed) : Double.toString(speed)) + "\u00d7");
    }
    private enum StampFilter {
        ALL("filter_all"), NOW("filter_now"), TODO("filter_todo"), STAMPED("filter_stamped"), IGNORED("filter_ignored");

        private final String label;
        StampFilter(String label) { this.label = label; }
        Component label() { return text(label); }
        boolean includes(CollectedPlayerStore.Player player, boolean canStampNow) {
            return switch (this) {
                case ALL -> true;
                case NOW -> canStampNow;
                case TODO -> !player.ignored() && !player.stamped();
                case STAMPED -> player.stamped();
                case IGNORED -> player.ignored();
            };
        }
    }

    CollectPlayersScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
        this.stampFilter = parseFilter(SparkFixConfig.collectPlayersFilter());
    }

    private static StampFilter parseFilter(String name) {
        if (name == null || name.isBlank()) return StampFilter.ALL;
        try { return StampFilter.valueOf(name); }
        catch (IllegalArgumentException ignored) { return StampFilter.ALL; }
    }

    @Override protected void init() {
        if (textures == null) textures = new CollectedPlayerTextures(minecraft);
        updateArchiveRevision();
        String filter = search == null ? "" : search.getValue();
        double scroll = list == null ? 0 : list.scrollAmount();
        panelWidth = Math.min(500, Math.max(1, width - 42));
        left = (width - panelWidth) / 2;
        boolean compactToolbar = panelWidth < 240;
        int toolsY = compactToolbar ? 124 : 100;
        listTop = toolsY + 22;
        int column = Math.max(1, (panelWidth - 16) / 5);
        int footer = height - 27;
        serverButton = addRenderableWidget(new ServerButton());
        int filterWidth = Math.min(panelWidth / 3, 14 + Arrays.stream(StampFilter.values())
                .mapToInt(value -> font.width(value.label())).max().orElseThrow());
        int trashWidth = Math.min(panelWidth / 3, 16 + Math.max(font.width(text("recycle_open")), font.width(text("recycle_back"))));
        search = addRenderableWidget(new SettingsSearchBox(font, left, 77, 1, 19, text("search"), text("search")));
        search.setMaxLength(CollectedPlayerStore.MAX_TAB_NAME);
        search.setTooltip(Tooltip.create(text("alias_search_box_hint")));
        search.setValue(filter);
        search.setResponder(ignored -> rebuildRows());
        int trashLeft = left + panelWidth - trashWidth;
        stampFilterButton = addRenderableWidget(new SettingsButton(trashLeft - filterWidth - 4, 77, filterWidth, 20,
                stampFilter.label(), () -> cycleStampFilter(1)));
        stampFilterButton.setTooltip(Tooltip.create(text("filter_help")));
        recycleButton = addRenderableWidget(new SettingsButton(trashLeft, 77, trashWidth, 20, text("recycle_open"), () -> {
            recycleBin = !recycleBin;
            list.setScrollAmount(0);
            rebuildRows();
            updateStatus();
        }));
        speed = addRenderableWidget(new SettingsButton(left, compactToolbar ? 101 : 77, 33, 20, speedLabel(), () -> {
            boolean saved = SparkFixConfig.cycleCollectionScroll();
            speed.setMessage(speedLabel());
            speed.setTooltip(Tooltip.create(text(saved ? "wheel_help" : "wheel_failed")));
        }));
        speed.setTooltip(Tooltip.create(text("wheel_help")));
        int toolGap = 4;
        int toolW = Math.max(1, (panelWidth - toolGap * 2) / 3);
        int toolLastW = Math.max(1, panelWidth - (toolW + toolGap) * 2);
        wishlistButton = addRenderableWidget(new SettingsButton(left, toolsY, toolW, 18,
                text("wishlist_open"), this::openWishlist));
        wishlistButton.setTooltip(Tooltip.create(text("wishlist_open_hint")));
        locationsButton = addRenderableWidget(new SettingsButton(left + toolW + toolGap, toolsY, toolW, 18,
                text("location_open"), this::openHeadLocations));
        locationsButton.setTooltip(Tooltip.create(text("location_open_hint")));
        integrityButton = addRenderableWidget(new SettingsButton(left + (toolW + toolGap) * 2, toolsY, toolLastW, 18,
                text("integrity_open"), this::openIntegrity));
        integrityButton.setTooltip(Tooltip.create(text("integrity_open_hint")));
        list = addRenderableWidget(new PlayerList(Math.max(1, footer - listTop - 9)));
        list.setX(left);
        refresh = addRenderableWidget(footerButton("refresh", "refresh_short", left, footer, column, this::refresh));
        join = addRenderableWidget(footerButton("join", "join_short", left + column + 4, footer, column, this::joinServer));
        folder = addRenderableWidget(footerButton("folder", "folder_short", left + (column + 4) * 2, footer, column, this::openFolder));
        undoButton = addRenderableWidget(new SettingsButton(left + (column + 4) * 3, footer, column, 20,
                Component.translatable("config.spark_fix.collect.undo.button"), this::openUndoScreen));
        addRenderableWidget(new SettingsButton(left + (column + 4) * 4, footer,
                panelWidth - (column + 4) * 4, 20, CommonComponents.GUI_DONE, this::onClose));
        collector.open(minecraft);
        rebuildRows();
        list.setScrollAmount(scroll);
        updateStatus();
        refreshWishlistBadge(true);
    }

    @Override protected void repositionElements() { rebuildWidgets(); }

    @Override public void tick() {
        super.tick();
        updateArchiveRevision();
        if (++viewTicks >= 5) {
            viewTicks = 0;
            collector.refreshViews(minecraft);
        }
        if (revision != collector.revision()) {
            if (displayed != collector.views() || (!recycleBin && stampFilter == StampFilter.NOW
                    && !collector.onlinePlayers().equals(previousOnline))) rebuildRows();
            updateStatus();
        }
        long currentWishlistRevision = collector.wishlistRevision();
        if (wishlistRevision != currentWishlistRevision) {
            wishlistRevision = currentWishlistRevision;
            refreshWishlistBadge(true);
        }
    }

    private void updateArchiveRevision() {
        long current = collector.archiveRevision();
        if (archiveRevision != current && textures != null) textures.clear();
        archiveRevision = current;
    }

    private void updateStatus() {
        revision = collector.revision();
        var target = collector.target();
        serverButton.setServer(target, collector.appearance());
        recycleButton.active = target != null;
        recycleButton.setMessage(text(recycleBin ? "recycle_back" : "recycle_open"));
        recycleButton.setTooltip(Tooltip.create(text(recycleBin ? "recycle_back" : "recycle_count", recycledCount)));
        stampFilterButton.visible = !recycleBin;
        int toolbarRight = recycleBin ? recycleButton.getX() : stampFilterButton.getX();
        if (panelWidth < 240) {
            speed.setX(left);
            search.setWidth(Math.max(1, toolbarRight - left - 4));
        } else {
            speed.setX(toolbarRight - speed.getWidth() - 4);
            search.setWidth(Math.max(1, speed.getX() - left - 4));
        }
        join.active = target != null && !collector.isLive() && minecraft.allowsMultiplayer();
        refresh.active = target != null && (collector.storageFailed() || collector.ping() != CollectPlayers.PingState.WAITING);
        String refreshKey = collector.storageFailed() ? "retry_write" : "refresh";
        refresh.setMessage(footerLabel(refreshKey, collector.storageFailed() ? "retry_short" : "refresh_short", refresh.getWidth()));
        refresh.setTooltip(Tooltip.create(text(refreshKey)));
        folder.active = target != null;
        if (undoButton != null) undoButton.active = target != null;
        if (wishlistButton != null) {
            wishlistButton.active = target != null;
            wishlistButton.setMessage(wishlistNoticeCount > 0
                    ? text("wishlist_open_count", wishlistNoticeCount) : text("wishlist_open"));
        }
        if (locationsButton != null) {
            locationsButton.active = target != null;
            boolean highlighted = collector.headHighlightTarget() != null;
            locationsButton.setMessage(text(highlighted ? "location_open_active" : "location_open"));
        }
        if (integrityButton != null) integrityButton.active = target != null;
        refreshWishlistBadge(false);
        if (invalidServer) status = text("invalid_address");
        else if (collector.recycleFailed()) status = text("recycle_failed");
        else if (collector.stampFailed()) status = text("stamp_failed");
        else if (recycleBin && !collector.storageFailed()) status = text("recycle_hint");
        else if (collector.storageFailed() || directoryFailed) status = text("storage_failed");
        else if (target == null) status = text("select_first");
        else if (!recycleBin && stampFilter == StampFilter.NOW) status = collector.isLive() ? text("now_hint") : text("now_offline");
        else if (collector.isLive()) status = text("live", collector.liveCount());
        else status = switch (collector.ping()) {
            case IDLE -> text("saved");
            case WAITING -> text("pinging");
            case UNAVAILABLE -> text("ping_failed");
            case RECEIVED -> collector.statusSample() != 0 ? text("sample", collector.statusSample(), collector.statusOnline())
                    : collector.statusOnline() == 0 ? text("no_online") : text("no_sample");
        };
        int pending = collector.pendingSkins();
        if (!recycleBin && pending > 0 && !collector.storageFailed() && !collector.stampFailed() && !collector.recycleFailed()) status = status.copy().append("  ·  ").append(text("pending", pending));
    }

    private void rebuildRows() {
        var target = collector.target();
        String key = target == null ? null : target.key();
        boolean sameServer = Objects.equals(serverKey, key);
        if (!sameServer) {
            textures.clear();
            serverKey = key;
        }
        displayed = collector.views();
        previousOnline = collector.onlinePlayers();
        CollectionAliases.Query query = CollectPlayers.playerSearch(search.getValue());
        int recycled = 0;
        int stamped = 0;
        int now = 0;
        var matchedViews = new ArrayList<CollectedPlayerStore.View>();
        for (var view : displayed) {
            var player = view.player();
            if (view.deleted()) {
                recycled++;
                if (recycleBin && query.matches(view)) matchedViews.add(view);
            } else {
                if (player.stamped()) stamped++;
                boolean canNow = canStampNow(player);
                if (canNow) now++;
                if (!recycleBin && stampFilter.includes(player, canNow) && query.matches(view)) {
                    matchedViews.add(view);
                }
            }
        }
        recycledCount = recycled;
        activeCount = displayed.size() - recycled;
        stampedCount = stamped;
        nowCount = now;
        matchedViews.sort(Comparator.comparing(CollectedPlayerStore.View::displayName, String.CASE_INSENSITIVE_ORDER));
        double scroll = sameServer ? list.scrollAmount() : 0;
        Row selected = sameServer ? list.getSelected() : null;
        boolean focused = getFocused() == list;
        int previousIndex = selected != null && focused ? list.children().indexOf(selected) : -1;
        List<Row> matches = new ArrayList<>(matchedViews.size());
        Row next = null;
        String selectedKey = selected == null ? null : selected.player().key();
        for (var view : matchedViews) {
            Row row = new Row(view);
            matches.add(row);
            if (selectedKey != null && selectedKey.equals(row.player().key())) next = row;
        }
        list.replaceEntries(matches);
        if (next == null && previousIndex >= 0 && !matches.isEmpty()) next = matches.get(Math.min(previousIndex, matches.size() - 1));
        list.setFocused(focused ? next : null);
        list.setSelected(next);
        list.setScrollAmount(scroll);
    }

    private boolean canStampNow(CollectedPlayerStore.Player player) {
        return !player.stamped() && !player.ignored() && player.uuid() != null && previousOnline.contains(player.uuid())
                && !player.uuid().equals(minecraft.getGameProfile().id());
    }

    void showInvalidServer() {
        invalidServer = true;
        minecraft.setScreenAndShow(this);
        updateStatus();
    }

    void choose(CollectedPlayerStore.Server server, CollectedPlayerStore.ServerView known, ServerData data) {
        if (!ServerAddress.isValidAddress(server.address())) { showInvalidServer(); return; }
        directoryFailed = false;
        invalidServer = false;
        if (!SparkFixConfig.trySetCollectPlayersServer(server.address(), server.name())) {
            SettingsSaveFeedback.showFailure(this, () -> choose(server, known, data));
            return;
        }
        boolean changed = collector.target() == null || !server.key().equals(collector.target().key());
        if (changed || data != null) selection = data;
        collector.select(minecraft, server);
        if (known != null) collector.showSavedAppearance(known);
        if (data != null && (collector.isLive() || data.state() != ServerData.State.SUCCESSFUL)) {
            collector.rememberIcon(minecraft, data);
        }
        if (!collector.isLive() && (changed || data != null)) {
            var request = data == null ? new ServerData(server.name(), server.address(), ServerData.Type.OTHER) : data;
            collector.pingServer(minecraft, request);
        }
        if (changed) {
            search.setValue("");
            recycleBin = false;
            stampFilter = StampFilter.ALL;
            SparkFixConfig.setCollectPlayersFilter(stampFilter.name());
            SettingsSaveFeedback.saveNow();
            stampFilterButton.setMessage(stampFilter.label());
        }
        if (minecraft.gui.screen() != this) minecraft.setScreenAndShow(this);
        rebuildRows();
        updateStatus();
    }

    private void cycleStampFilter(int delta) {
        StampFilter[] values = StampFilter.values();
        stampFilter = values[Math.floorMod(stampFilter.ordinal() + delta, values.length)];
        stampFilterButton.setMessage(stampFilter.label());
        SparkFixConfig.setCollectPlayersFilter(stampFilter.name());
        SettingsSaveFeedback.saveNow();
        list.setScrollAmount(0);
        rebuildRows();
        updateStatus();
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT
                && stampFilterButton != null && stampFilterButton.visible && stampFilterButton.active
                && stampFilterButton.isMouseOver(event.x(), event.y())) {
            cycleStampFilter(-1);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    private void refresh() {
        invalidServer = false;
        directoryFailed = false;
        if (textures != null) textures.clear();
        collector.refreshArchive(minecraft);
        if (collector.storageFailed()) collector.retryStorage(minecraft);
        else if (collector.target() != null) collector.pingServer(minecraft,
                new ServerData(collector.target().name(), collector.target().address(), ServerData.Type.OTHER));
        refreshWishlistBadge(true);
        updateStatus();
    }

    private void joinServer() {
        var target = collector.target();
        if (target == null || !minecraft.allowsMultiplayer()) return;
        if (minecraft.level != null) {
            minecraft.setScreenAndShow(new ConfirmScreen(accepted -> {
                minecraft.setScreenAndShow(this);
                if (accepted) connect(target);
            }, text("switch_title"), text("switch_message", serverName(target))));
        } else connect(target);
    }

    private void connect(CollectedPlayerStore.Server target) {
        ServerData entry = selection;
        if (entry == null || !collector.sameServer(CollectPlayers.server(entry), target)) {
            var serverList = new ServerList(minecraft);
            serverList.load();
            entry = serverList.get(target.address());
            if (entry == null) entry = new ServerData(target.name(), target.address(), ServerData.Type.OTHER);
        }
        ConnectScreen.startConnecting(minecraft.level == null ? this : new CollectPlayersScreen(new net.minecraft.client.gui.screens.TitleScreen()),
                minecraft, ServerAddress.parseString(entry.ip), entry, false, null);
    }

    private void openUndoScreen() {
        var target = collector.target();
        if (target == null) return;
        minecraft.setScreenAndShow(new CollectUndoScreen(this, target.key()));
    }

    private void openWishlist() {
        var target = collector.target();
        if (target == null) return;
        minecraft.setScreenAndShow(new CollectWishlistScreen(this, target.key(), null, null));
    }

    private void openHeadLocations() {
        var target = collector.target();
        if (target == null) return;
        minecraft.setScreenAndShow(new CollectHeadLocationsScreen(this, target.key(), null));
    }

    private void openIntegrity() {
        var target = collector.target();
        if (target == null) return;
        minecraft.setScreenAndShow(new CollectionIntegrityScreen(this, target.key()));
    }

    private void refreshWishlistBadge(boolean force) {
        var target = collector.target();
        String key = target == null ? null : target.key();
        if (key == null) {
            wishlistLoadedServer = null;
            wishlistNoticeCount = 0;
            return;
        }
        if (!force && Objects.equals(wishlistLoadedServer, key)) return;
        wishlistLoadedServer = key;
        wishlistRevision = collector.wishlistRevision();
        int generation = ++wishlistRequest;
        collector.wishlist(key).whenComplete((snap, error) -> minecraft.execute(() -> {
            if (generation != wishlistRequest || minecraft.gui.screen() != this) return;
            wishlistNoticeCount = error != null || snap == null ? 0 : snap.notices().size();
            if (wishlistButton != null) {
                wishlistButton.setMessage(wishlistNoticeCount > 0
                        ? text("wishlist_open_count", wishlistNoticeCount) : text("wishlist_open"));
            }
        }));
    }

    private void openFolder() {
        var directory = collector.directory();
        if (directory == null) return;
        try { Files.createDirectories(directory); }
        catch (IOException e) {
            SparkFixClient.LOGGER.warn("Could not open collected players folder {}", directory, e);
            directoryFailed = true;
            updateStatus();
            return;
        }
        Util.getPlatform().openPath(directory);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        boolean warning = collector.storageFailed() || collector.stampFailed() || collector.recycleFailed() || directoryFailed || invalidServer;
        line(graphics, status, 64, mouseX, mouseY,
                warning ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.SECONDARY);
        if (list.children().isEmpty() && height - listTop >= 48) {
            String empty = recycleBin ? (recycledCount == 0 ? "recycle_empty" : "no_matches")
                    : stampFilter == StampFilter.NOW && nowCount == 0 ? (collector.isLive() ? "now_empty" : "now_join")
                    : stampFilter == StampFilter.IGNORED && search.getValue().isBlank() ? "ignored_empty"
                    : activeCount == 0 ? "empty" : "no_matches";
            graphics.centeredText(font, text(empty), width / 2, listTop + 12, IntegrationSettingsStyle.SECONDARY);
        }
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.collectionSheet(graphics, left - 9, 4, panelWidth + 18, height - 8);
        int titleWidth = panelWidth;
        if (collector.target() != null) {
            var summary = recycleBin ? text("recycle_count", recycledCount)
                    : stampFilter == StampFilter.NOW ? text("now_count", nowCount) : text("stamped_count", stampedCount, activeCount);
            String progress = IntegrationSettingsStyle.fit(font, summary.getString(), panelWidth / 2);
            int progressWidth = font.width(progress);
            graphics.text(font, progress, left + panelWidth - progressWidth, 11, IntegrationSettingsStyle.SECONDARY, false);
            titleWidth -= progressWidth + 6;
        }
        IntegrationSettingsStyle.title(graphics, font, recycleBin ? text("recycle_open") : title, left, 11, titleWidth);
        graphics.fill(left, height - 32, left + panelWidth, height - 31, IntegrationSettingsStyle.DIVIDER);
    }

    private void line(GuiGraphicsExtractor graphics, Component text, int y, int mouseX, int mouseY, int color) {
        String label = text.getString();
        if (font.width(label) > panelWidth) {
            label = IntegrationSettingsStyle.fit(font, label, panelWidth);
            if (mouseX >= left && mouseX < left + panelWidth && mouseY >= y && mouseY < y + font.lineHeight) {
                graphics.setTooltipForNextFrame(font, text, mouseX, mouseY);
            }
        }
        graphics.text(font, label, left, y, color);
    }

    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void removed() { if (textures != null) textures.clear(); }

    private Component footerLabel(String full, String shortLabel, int width) {
        Component label = text(full);
        return font.width(label) <= width - 6 ? label : text(shortLabel);
    }

    private Button footerButton(String full, String shortLabel, int x, int y, int width, Runnable action) {
        Button button = new SettingsButton(x, y, width, 20, footerLabel(full, shortLabel, width), action);
        button.setTooltip(Tooltip.create(text(full)));
        return button;
    }

    static Component text(String key, Object... args) { return Component.translatable(PREFIX + key, args); }

    static Component serverName(CollectedPlayerStore.Server server) {
        Component name = CollectedDisplayText.label(server.name());
        return name.getString().isBlank() ? Component.literal(server.address()) : name;
    }

    private final class ServerButton extends AbstractButton {
        private CollectedPlayerStore.Server server;
        private CollectedPlayerStore.Preview icon;
        private CollectedDisplayText motd;
        private Component name = text("choose");
        private Component subtitle = text("add_first_server");
        private final Component switchLabel = text("server_switch_short");
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();

        ServerButton() { super(left, 25, panelWidth, 34, text("choose")); }

        void setServer(CollectedPlayerStore.Server selected, CollectedPlayerStore.ServerView saved) {
            icon = saved == null ? null : saved.icon();
            var nextMotd = saved == null ? null : saved.motd();
            if (Objects.equals(server, selected) && Objects.equals(motd, nextMotd)) return;
            server = selected;
            motd = nextMotd;
            name = selected == null ? text("choose") : serverName(selected);
            subtitle = selected == null ? text("add_first_server")
                    : motd == null ? Component.literal(selected.address()) : motd.component();
            setMessage(text("server_switch_narration", name));
            if (selected == null) { setTooltip(null); return; }
            var details = name.copy().append("\n").append(selected.address());
            if (motd != null) details.append("\n").append(subtitle);
            setTooltip(Tooltip.create(details));
        }

        @Override public void onPress(InputWithModifiers event) {
            minecraft.setScreenAndShow(new CollectPlayersServersScreen(CollectPlayersScreen.this));
        }

        @Override protected void updateWidgetNarration(NarrationElementOutput narration) { defaultButtonNarrationText(narration); }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int x = getX(), y = getY();
            float hover = hoverFade.sample(isHoveredOrFocused());
            IntegrationSettingsStyle.roundedRect(graphics, x, y, getWidth(), getHeight(), 8,
                    IntegrationSettingsStyle.blend(IntegrationSettingsStyle.LIST_ROW,
                            IntegrationSettingsStyle.LIST_ROW_SELECTED, hover));
            if (hover > 0.02f) {
                graphics.fill(x + 2, y + 8, x + 3, y + 26,
                        IntegrationSettingsStyle.withAlpha(IntegrationSettingsStyle.ACCENT, hover));
            }
            textures.drawIcon(graphics, icon, x + 6, y + 5, 24);
            int controlWidth = font.width(switchLabel);
            int available = getWidth() - 44 - controlWidth;
            graphics.text(font, CollectedDisplayText.fit(font, name, available), x + 36, y + 6, IntegrationSettingsStyle.TITLE);
            graphics.text(font, CollectedDisplayText.fit(font, subtitle, available), x + 36, y + 19, IntegrationSettingsStyle.SECONDARY);
            graphics.text(font, switchLabel, getRight() - controlWidth - 8, y + 13, IntegrationSettingsStyle.ACCENT);
        }
    }

    private final class PlayerList extends CollectionList<Row> {
        PlayerList(int height) { super(CollectPlayersScreen.this.minecraft, panelWidth, height, listTop, 44); }

    }

    private final class Row extends ObjectSelectionList.Entry<Row> {
        private final CollectedPlayerStore.View data;
        private final String ownerServer = serverKey;
        private final boolean hasCustomMain;
        private final boolean hasCustomNames;
        private final Component name;
        private final Component tabName;
        private final boolean awaitingHeadReview;
        private final CollectPlayers.ModulePortrait headPortrait;
        private final CollectPlayers.ModulePortrait skullPortrait;
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();
        private int cachedAvailable = -1;
        private boolean cachedOnline;
        private String cachedPortrait;
        private FormattedCharSequence cachedAccount;
        private FormattedCharSequence cachedDisplay;
        private String cachedDetail = "";
        private int cachedTooltipWidth = -1;
        private List<FormattedCharSequence> cachedTooltipLines = List.of();

        Row(CollectedPlayerStore.View data) {
            this.data = data;
            awaitingHeadReview = collector.needsHeadLinkReview(player());
            var names = data.names();
            hasCustomMain = names != null && !names.mainNames().isEmpty();
            hasCustomNames = hasCustomMain || (names != null && !names.aliases().isEmpty());
            var styled = player().tabStyle();
            if (hasCustomMain) {
                name = CollectedDisplayText.label(data.displayName());
                if (player().name().isEmpty()) {
                    tabName = player().tabName() == null ? null : text("tab_name", styled == null ? player().tabName() : styled.component());
                } else if (player().tabName() != null) {
                    tabName = Component.literal(player().name()).append("  \u00b7  ")
                            .append(text("tab_name", styled == null ? player().tabName() : styled.component()));
                } else {
                    tabName = Component.literal(player().name());
                }
            } else {
                name = player().name().isEmpty() ? text("unknown_head_owner")
                        : styled != null && player().tabName() == null ? styled.component() : Component.literal(player().name());
                tabName = player().tabName() == null ? null : text("tab_name", styled == null ? player().tabName() : styled.component());
            }
            headPortrait = (data.skin() != null || data.head() != null)
                    ? new CollectPlayers.ModulePortrait(data.skin(), data.head()) : null;
            skullPortrait = (data.skullSkin() != null || data.skullHead() != null)
                    ? new CollectPlayers.ModulePortrait(data.skullSkin(), data.skullHead()) : null;
        }

        private CollectedPlayerStore.Player player() { return data.player(); }
        private int actionX() { return getContentRight() - CHECK_SIZE - 2; }
        private int checkX() { return actionX() - CHECK_SIZE - 5; }
        private int historyX() { return (data.deleted() ? actionX() : checkX()) - CHECK_SIZE - 5; }
        private int aliasX() { return historyX() - CHECK_SIZE - 5; }
        private boolean hasAliasAction() { return !data.deleted(); }
        private int ignoreX() { return (hasAliasAction() ? aliasX() : historyX()) - CHECK_SIZE - 5; }
        private boolean hasIgnoreAction() { return !data.deleted() && (stampFilter == StampFilter.NOW || player().ignored()); }
        private int textRight() { return hasIgnoreAction() ? ignoreX() : hasAliasAction() ? aliasX() : historyX(); }
        private int checkY() { return getContentYMiddle() - CHECK_SIZE / 2; }

        private boolean overPortrait(double x, double y) {
            return x >= getContentX() + 4 && x < getContentX() + 36 && y >= getContentY() + 4 && y < getContentY() + 36;
        }

        private boolean overAction(double x, double y, int left) {
            return x >= left && x < left + CHECK_SIZE && y >= checkY() && y < checkY() + CHECK_SIZE;
        }

        private void openHistory() { minecraft.setScreenAndShow(new CollectSkinHistoryScreen(CollectPlayersScreen.this, ownerServer, player())); }
        private void openAliases() { minecraft.setScreenAndShow(new CollectPlayerAliasEditorScreen(CollectPlayersScreen.this, ownerServer, data)); }
        private void toggleStamp() { collector.setStamped(minecraft, ownerServer, player(), !player().stamped()); }
        private void toggleDeleted() { collector.setDeleted(minecraft, ownerServer, player(), !data.deleted()); }
        private void toggleIgnored() { collector.setIgnored(minecraft, ownerServer, player(), !player().ignored()); }
        private void openDetails() { minecraft.setScreenAndShow(new CollectPlayerDetailsScreen(CollectPlayersScreen.this, ownerServer, data)); }
        private void copyName() { minecraft.keyboardHandler.setClipboard(player().name().isEmpty() ? player().uuid().toString() : player().name()); }

        @Override public Component getNarration() {
            var summary = name.copy();
            if (tabName != null) summary.append(". ").append(tabName);
            if (data.deleted()) return summary.append(". ").append(text("recycle_restore"));
            summary.append(". ").append(text(player().stamped() ? "filter_stamped" : "filter_todo"));
            if (player().ignored()) summary.append(". ").append(text("filter_ignored"));
            return summary.append(". ").append(text("details_key"));
        }

        @Override public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
            if (click.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                if (overAction(click.x(), click.y(), actionX())) toggleDeleted();
                else if (overAction(click.x(), click.y(), historyX())) { openHistory(); return true; }
                else if (hasAliasAction() && overAction(click.x(), click.y(), aliasX())) { openAliases(); return true; }
                else if (!data.deleted() && overAction(click.x(), click.y(), checkX())) toggleStamp();
                else if (hasIgnoreAction() && overAction(click.x(), click.y(), ignoreX())) toggleIgnored();
                else if (overPortrait(click.x(), click.y()) || (doubleClick && click.x() < textRight())) {
                    super.mouseClicked(click, doubleClick);
                    openDetails();
                    return true;
                }
            } else if (click.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && click.x() < textRight()) copyName();
            return super.mouseClicked(click, doubleClick);
        }

        @Override public boolean keyPressed(KeyEvent event) {
            if (event.key() == GLFW.GLFW_KEY_H) { openHistory(); return true; }
            if (event.key() == GLFW.GLFW_KEY_A && hasAliasAction()) { openAliases(); return true; }
            if (event.key() == GLFW.GLFW_KEY_I && hasIgnoreAction()) { toggleIgnored(); return true; }
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) { openDetails(); return true; }
            if (!data.deleted() && event.key() == GLFW.GLFW_KEY_DELETE) { toggleDeleted(); return true; }
            if (event.isSelection()) {
                if (data.deleted()) toggleDeleted(); else toggleStamp();
                return true;
            }
            if (event.isCopy()) { copyName(); return true; }
            return super.keyPressed(event);
        }

        @Override public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float partialTick) {
            int x = getContentX(), y = getContentY();
            boolean underMouse = hovered && graphics.containsPointInScissor(mouseX, mouseY);
            boolean focused = CollectPlayersScreen.this.getFocused() == list && list.getFocused() == this;
            int rowColor = focused ? IntegrationSettingsStyle.LIST_ROW_SELECTED
                    : IntegrationSettingsStyle.blend(IntegrationSettingsStyle.LIST_ROW,
                            IntegrationSettingsStyle.LIST_ROW_HOVER, hoverFade.sample(underMouse));
            IntegrationSettingsStyle.roundedRect(graphics, x, y, getContentWidth(), getContentHeight(), 6, rowColor);
            if (focused) graphics.fill(x + 1, y + 7, x + 3, getContentBottom() - 7, IntegrationSettingsStyle.ACCENT);
            boolean portraitHovered = underMouse && overPortrait(mouseX, mouseY);
            if (portraitHovered) IntegrationSettingsStyle.roundedRect(graphics, x + 3, y + 3, 34, 34, 5, IntegrationSettingsStyle.ACCENT_SOFT);
            String portrait = extractPortrait(graphics, x, y);
            int textX = x + 42;
            int available = Math.max(0, textRight() - textX - 8);
            int nameY = y + (tabName == null ? 7 : 4);
            boolean online = collector.isOnline(player().uuid());
            if (available != cachedAvailable || online != cachedOnline || !Objects.equals(portrait, cachedPortrait)) {
                cachedAvailable = available;
                cachedOnline = online;
                cachedPortrait = portrait;
                cachedAccount = CollectedDisplayText.fit(font, name, available);
                cachedDisplay = tabName == null ? null : CollectedDisplayText.fit(font, tabName, available);
                String source = player().ignored() ? "filter_ignored" : online ? "online" : switch (player().source()) {
                    case HEAD -> player().headLink() != null ? "head_linked"
                            : awaitingHeadReview ? "head_review"
                            : portrait == null ? "seen_head" : "awaiting_tab";
                    case TAB -> "seen_tab";
                    case STATUS -> "seen_status";
                };
                var detail = text(source).copy().append("  \u00b7  ");
                if (portrait != null) detail.append(text(portrait));
                else if (player().name().isEmpty()) detail.append(player().uuid().toString());
                else detail.append(text(source.equals("seen_head") ? "awaiting_tab" : "name_only"));
                if (data.deleted() && player().stamped()) detail.append("  \u00b7  ").append(text("filter_stamped"));
                cachedDetail = IntegrationSettingsStyle.fit(font, detail.getString(), available);
            }
            var account = cachedAccount;
            var display = cachedDisplay;
            graphics.text(font, account, textX, nameY, IntegrationSettingsStyle.TITLE);
            if (display != null) graphics.text(font, display, textX, y + 15, IntegrationSettingsStyle.SECONDARY);
            graphics.text(font, cachedDetail, textX,
                    y + (tabName == null ? 21 : 27), IntegrationSettingsStyle.MUTED);

            boolean ignoreHovered = hasIgnoreAction() && underMouse && overAction(mouseX, mouseY, ignoreX());
            boolean aliasHovered = hasAliasAction() && underMouse && overAction(mouseX, mouseY, aliasX());
            boolean checkHovered = !data.deleted() && underMouse && overAction(mouseX, mouseY, checkX());
            boolean actionHovered = underMouse && overAction(mouseX, mouseY, actionX());
            boolean pending = collector.stampPending(ownerServer, player().key());
            if (!data.deleted()) {
                boolean highlighted = checkHovered || focused;
                var sprite = player().stamped() ? (highlighted ? CHECKED_FOCUSED : CHECKED)
                        : (highlighted ? UNCHECKED_FOCUSED : UNCHECKED);
                int tint = pending ? 0xFFA3A7AD : player().stamped() ? 0xFFB8E2FF : 0xFFFFFFFF;
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, checkX(), checkY(), CHECK_SIZE, CHECK_SIZE, tint);
                if (!player().stamped() && !highlighted) graphics.outline(checkX(), checkY(), CHECK_SIZE, CHECK_SIZE,
                        IntegrationSettingsStyle.SECONDARY);
            }
            boolean historyHovered = underMouse && overAction(mouseX, mouseY, historyX());
            int hx = historyX() + 3, hy = checkY() + 3;
            int ink = historyHovered ? IntegrationSettingsStyle.ACCENT : IntegrationSettingsStyle.SECONDARY;
            graphics.outline(hx, hy + 2, 10, 10, ink);
            graphics.fill(hx + 3, hy, hx + 12, hy + 1, ink);
            graphics.fill(hx + 11, hy, hx + 12, hy + 9, ink);
            graphics.fill(hx + 4, hy + 4, hx + 5, hy + 8, ink);
            graphics.fill(hx + 4, hy + 7, hx + 7, hy + 8, ink);
            if (hasAliasAction()) aliasIcon(graphics, aliasHovered);
            recycleIcon(graphics, actionHovered || (data.deleted() && focused), pending);
            if (hasIgnoreAction()) ignoreIcon(graphics, ignoreHovered, pending);
            boolean nameHovered = mouseX >= textX && ((mouseY >= nameY && mouseY < nameY + font.lineHeight
                    && mouseX < textX + font.width(account)) || (tabName != null && mouseY >= y + 15
                    && mouseY < y + 15 + font.lineHeight && mouseX < textX + font.width(display)));
            if (historyHovered) {
                graphics.setTooltipForNextFrame(font, text("history_open"), mouseX, mouseY);
            } else if (aliasHovered) {
                graphics.setTooltipForNextFrame(font, text("alias_open_hint"), mouseX, mouseY);
            } else if (actionHovered) {
                graphics.setTooltipForNextFrame(font, text(pending ? "recycle_saving" : data.deleted() ? "recycle_restore" : "recycle_move"), mouseX, mouseY);
            } else if (checkHovered) {
                graphics.setTooltipForNextFrame(font, text(pending ? "stamp_saving" : player().stamped() ? "stamp_remove" : "stamp_add"), mouseX, mouseY);
            } else if (ignoreHovered) {
                graphics.setTooltipForNextFrame(font, text(pending ? "recycle_saving" : player().ignored() ? "unignore" : "ignore"), mouseX, mouseY);
            } else if (portraitHovered) {
                graphics.setTooltipForNextFrame(font, text("details_open"), mouseX, mouseY);
            } else if (underMouse && nameHovered) {
                int tipWidth = Math.min(280, panelWidth);
                if (cachedTooltipWidth != tipWidth) {
                    cachedTooltipWidth = tipWidth;
                    var info = name.copy();
                    if (hasCustomMain && !player().name().isEmpty()) {
                        info.append("\n").append(text("alias_account_line", player().name()));
                    }
                    if (player().tabName() != null) {
                        var styled = player().tabStyle();
                        info.append("\n").append(text("tab_name", styled == null ? player().tabName() : styled.component()));
                    }
                    if (data.names() != null && !data.names().aliases().isEmpty()) {
                        info.append("\n").append(text("alias_tooltip_aliases", String.join(", ", data.names().aliases())));
                    }
                    if (player().uuid() != null) info.append("\nUUID: ").append(player().uuid().toString());
                    info.append("\n").append(text(player().name().isEmpty() ? "copy_uuid" : "copy_hint"));
                    cachedTooltipLines = font.split(info, tipWidth);
                }
                graphics.setTooltipForNextFrame(font, cachedTooltipLines, mouseX, mouseY);
            }
        }

        private String extractPortrait(GuiGraphicsExtractor graphics, int x, int y) {
            int px = x + 4, py = y + 4;
            int faceSize = CollectedPlayerImages.FACE_SIZE;
            if (headPortrait != null && textures.drawLayeredHead(graphics, headPortrait, px, py, 32)) {
                return "has_head";
            }
            if (skullPortrait != null && textures.drawLayeredHead(graphics, skullPortrait, px, py, 32)) {
                return "has_skull_head";
            }
            if (drawPreview(graphics, data.skullFace(), x + 7, y + 7, 26, faceSize)) return "has_skull_face";
            if (drawPreview(graphics, data.tab(), x + 7, y + 7, 26, faceSize)) return "has_tab";
            Identifier avatar = collector.liveAvatar(player().uuid());
            if (avatar != null) {
                PlayerFaceExtractor.extractRenderState(graphics, avatar, x + 7, y + 7, 26,
                        collector.liveHat(player().uuid()), false, 0xFFFFFFFF);
                return "has_tab";
            }
            IntegrationSettingsStyle.roundedRect(graphics, x + 7, y + 7, 26, 26, 5, 0x553B5270);
            String initial = player().name().isEmpty() ? "?" : player().name().substring(0, player().name().offsetByCodePoints(0, 1));
            graphics.centeredText(font, initial, x + 20, y + 16, IntegrationSettingsStyle.MUTED);
            return null;
        }

        private boolean drawPreview(GuiGraphicsExtractor graphics, CollectedPlayerStore.Preview preview,
                                    int x, int y, int size, int sourceSize) {
            var picture = textures.get(preview, sourceSize);
            if (picture == null || picture.id == null) return false;
            graphics.blit(RenderPipelines.GUI_TEXTURED, picture.id, x, y, 0, 0, size, size,
                    sourceSize, sourceSize, sourceSize, sourceSize);
            return true;
        }

        private void aliasIcon(GuiGraphicsExtractor graphics, boolean highlighted) {
            int x = aliasX(), y = checkY();
            int color = highlighted || hasCustomNames ? IntegrationSettingsStyle.ACCENT : IntegrationSettingsStyle.SECONDARY;
            if (highlighted) IntegrationSettingsStyle.roundedRect(graphics, x, y, CHECK_SIZE, CHECK_SIZE, 5, IntegrationSettingsStyle.ACCENT_SOFT);
            // Crisp tag glyph: angled label silhouette with dot hole.
            graphics.fill(x + 3, y + 5, x + 10, y + 6, color);
            graphics.fill(x + 3, y + 11, x + 10, y + 12, color);
            graphics.fill(x + 3, y + 6, x + 4, y + 11, color);
            graphics.fill(x + 10, y + 6, x + 12, y + 7, color);
            graphics.fill(x + 12, y + 7, x + 14, y + 10, color);
            graphics.fill(x + 10, y + 10, x + 12, y + 11, color);
            graphics.fill(x + 6, y + 8, x + 8, y + 9, color);
        }

        private void ignoreIcon(GuiGraphicsExtractor graphics, boolean highlighted, boolean pending) {
            int x = ignoreX(), y = checkY();
            int color = pending ? 0xFF7C8996 : player().ignored() ? IntegrationSettingsStyle.ACCENT : 0xFFD9BF9B;
            if (highlighted) IntegrationSettingsStyle.roundedRect(graphics, x, y, CHECK_SIZE, CHECK_SIZE, 5, IntegrationSettingsStyle.ACCENT_SOFT);
            graphics.outline(x + 3, y + 3, 11, 11, color);
            graphics.fill(x + 5, y + 8, x + 12, y + 9, color);
            if (player().ignored()) graphics.fill(x + 8, y + 5, x + 9, y + 12, color);
        }

        private void recycleIcon(GuiGraphicsExtractor graphics, boolean highlighted, boolean pending) {
            int x = actionX(), y = checkY();
            int color = pending ? IntegrationSettingsStyle.DISABLED : data.deleted()
                    ? IntegrationSettingsStyle.SUCCESS : highlighted ? IntegrationSettingsStyle.CONTROL_ERROR
                    : IntegrationSettingsStyle.SECONDARY;
            if (highlighted) IntegrationSettingsStyle.roundedRect(graphics, x, y, CHECK_SIZE, CHECK_SIZE, 5, IntegrationSettingsStyle.ACCENT_SOFT);
            if (data.deleted()) {
                // Return arrow, aligned with the player's checkbox when in the main list.
                graphics.fill(x + 5, y + 6, x + 12, y + 7, color);
                graphics.fill(x + 11, y + 7, x + 12, y + 12, color);
                graphics.fill(x + 7, y + 11, x + 11, y + 12, color);
                graphics.fill(x + 5, y + 4, x + 6, y + 9, color);
                graphics.fill(x + 4, y + 5, x + 5, y + 8, color);
            } else {
                graphics.fill(x + 4, y + 5, x + 13, y + 6, color);
                graphics.fill(x + 7, y + 4, x + 10, y + 5, color);
                graphics.fill(x + 5, y + 7, x + 6, y + 12, color);
                graphics.fill(x + 11, y + 7, x + 12, y + 12, color);
                graphics.fill(x + 6, y + 12, x + 11, y + 13, color);
                graphics.fill(x + 8, y + 8, x + 9, y + 11, color);
            }
        }
    }
}
