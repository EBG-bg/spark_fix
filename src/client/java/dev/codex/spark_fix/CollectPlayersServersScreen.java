// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** Switch between local server collections, or use the vanilla selector to add one. */
final class CollectPlayersServersScreen extends Screen {
    private final IntegrationSettingsStyle.EmptyState emptyState = new IntegrationSettingsStyle.EmptyState();
    private static final int LIST_TOP = 62;
    private static final int LINK_WIDTH = 39;
    private final IntegrationSettingsStyle.Caption statusLine = new IntegrationSettingsStyle.Caption();
    private final IntegrationSettingsStyle.Caption linkCaption = new IntegrationSettingsStyle.Caption();
    private final IntegrationSettingsStyle.Caption linkHelp = new IntegrationSettingsStyle.Caption();
    private final Component hint = text("server_switch_hint"), loadFailed = text("servers_failed");
    private final Component linkLabel = text("server_link_short"), linkHint = text("server_link_tooltip");
    private List<Row> rows = List.of();
    private String count = "";
    private int countWidth, footer;
    private boolean reload = true;
    private final CollectPlayersScreen parent;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectedPlayerTextures textures;
    private EditBox search;
    private ServerList list;
    private List<CollectedPlayerStore.ServerView> servers = List.of();
    private long generation;
    private int left;
    private int panelWidth;
    private boolean loading;
    private boolean failed;
    private CollectedPlayerStore.Server connectedServer;
    private CollectedPlayerStore.Server linking;
    private Component linkMessage;
    private CollectedServerIndex.LinkUndoAction serverUndo;
    private Button undoLinkButton;

    CollectPlayersServersScreen(CollectPlayersScreen parent) {
        super(text("servers_title"));
        this.parent = parent;
    }

    @Override protected void init() {
        if (textures == null) textures = new CollectedPlayerTextures(minecraft);
        double scroll = list == null ? 0 : list.scrollAmount();
        String query = search == null ? "" : search.getValue();
        panelWidth = Math.min(500, Math.max(1, width - 42));
        left = (width - panelWidth) / 2;
        boolean stacked = panelWidth < 370;
        footer = height - (stacked ? 48 : 27);
        ServerData connected = minecraft.getCurrentServer();
        boolean canUseCurrent = connected != null && !minecraft.hasSingleplayerServer();
        connectedServer = canUseCurrent ? CollectPlayers.server(connected) : null;

        Component searchLabel = text("server_search");
        search = addRenderableWidget(new SettingsSearchBox(font, left + 21, 39, panelWidth - 21, 19, searchLabel, searchLabel));
        search.setMaxLength(CollectedDisplayText.LIMIT);
        search.setValue(query);
        search.setResponder(ignored -> filterRows(0));
        list = addRenderableWidget(new ServerList(Math.max(1, footer - LIST_TOP - 8)));
        list.setX(left);

        int columns = stacked ? 3 : 5;
        int firstHeight = stacked ? 18 : 20;
        action(0, columns, footer, firstHeight, text("add_server"),
                () -> minecraft.setScreenAndShow(new CollectPlayersServerPicker(this)));
        action(1, columns, footer, firstHeight, text("current"),
                () -> choose(connected, true, false)).active = canUseCurrent;
        action(2, columns, footer, firstHeight, Component.translatable("config.spark_fix.collect.backup.button"),
                () -> minecraft.setScreenAndShow(new CollectionBackupScreen(this, this::loadServers)));
        int bottom = height - 27;
        undoLinkButton = action(stacked ? 0 : 3, stacked ? 2 : 5, bottom, 20,
                Component.translatable("config.spark_fix.collect.undo.server_button"), this::undoServerLink);
        undoLinkButton.active = serverUndo != null && serverUndo.available();
        action(stacked ? 1 : 4, stacked ? 2 : 5, bottom, 20, CommonComponents.GUI_DONE, this::onClose).primary();
        if (!servers.isEmpty()) setServers(servers);
        list.setScrollAmount(scroll);
        if (reload) loadServers();
    }

    private SettingsButton action(int column, int columns, int y, int h, Component label, Runnable press) {
        int start = (panelWidth + 4) * column / columns;
        int end = (panelWidth + 4) * (column + 1) / columns - 4;
        return addRenderableWidget(new SettingsButton(left + start, y, end - start, h, label, press));
    }

    private void loadServers() {
        reload = false;
        long request = ++generation;
        loading = true;
        failed = false;
        collector.listServers().whenComplete((entries, error) -> minecraft.execute(() -> {
            if (request != generation) return;
            loading = false;
            if (error != null) {
                failed = true;
                SparkFixClient.LOGGER.warn("Could not read the collection server list", error);
                return;
            }
            setServers(entries);
            refreshServerUndo(request);
        }));
    }

    private void refreshServerUndo(long request) {
        collector.serverLinkUndo().whenComplete((action, error) -> minecraft.execute(() -> {
            if (request != generation) return;
            serverUndo = error == null ? action : null;
            if (undoLinkButton != null) {
                undoLinkButton.active = serverUndo != null && serverUndo.available();
                if (serverUndo != null && !serverUndo.available() && serverUndo.errorCode() != null) {
                    undoLinkButton.setTooltip(Tooltip.create(BackendOperationText.errorText(serverUndo.errorCode())));
                } else {
                    undoLinkButton.setTooltip(null);
                }
            }
        }));
    }

    private void undoServerLink() {
        if (serverUndo == null || !serverUndo.available()) return;
        undoLinkButton.active = false;
        linkMessage = Component.translatable("config.spark_fix.operation.running");
        collector.undoServerLink(minecraft, serverUndo.token()).whenComplete((ignored, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            if (error != null) {
                linkMessage = BackendOperationText.errorText(BackendOperations.errorCode(error));
            } else {
                linkMessage = Component.translatable("config.spark_fix.collect.undo.success");
            }
            loadServers();
        }));
    }

    void choose(ServerData data, boolean keepSavedName, boolean useAddressAsName) {
        // Vanilla guards these entries, but also validate direct input before normalizing it.
        if (!ServerAddress.isValidAddress(data.ip)) { parent.showInvalidServer(); return; }
        var incoming = CollectPlayers.server(data);
        var known = servers.stream().filter(entry -> entry.server().key().equals(incoming.key())).findFirst().orElse(null);
        if (linking != null) {
            var source = linking;
            linkMessage = text("server_link_saving");
            collector.linkServer(source, incoming).whenComplete((ignored, error) -> minecraft.execute(() -> {
                if (error != null) {
                    linkMessage = text("server_link_failed");
                    SparkFixClient.LOGGER.warn("Could not link a collection to {}", incoming.address(), error);
                    minecraft.setScreenAndShow(this);
                    return;
                }
                linking = null;
                parent.choose(incoming, sourceView(source), data);
            }));
            return;
        }
        var target = keepSavedName && known != null ? known.server() : useAddressAsName
                ? new CollectedPlayerStore.Server(incoming.key(), incoming.address(), incoming.address()) : incoming;
        parent.choose(target, known, data);
    }

    private CollectedPlayerStore.ServerView sourceView(CollectedPlayerStore.Server server) {
        return servers.stream().filter(view -> collector.sameServer(view.server(), server)).findFirst().orElse(null);
    }

    void beginLink(CollectedPlayerStore.Server server) {
        linking = server;
        linkMessage = text("server_link_choose");
        minecraft.setScreenAndShow(new CollectPlayersServerPicker(this));
    }

    void cancelLink() { linking = null; linkMessage = null; }

    private void setServers(List<CollectedPlayerStore.ServerView> entries) {
        servers = entries;
        var target = collector.target();
        var sorted = new ArrayList<Row>(entries.size());
        for (var entry : entries) sorted.add(new Row(entry, collector.sameServer(entry.server(), target)));
        sorted.sort(Comparator.comparing((Row row) -> !row.active)
                .thenComparing(row -> row.plain, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(row -> row.address, String.CASE_INSENSITIVE_ORDER));
        rows = sorted;
        filterRows(list.scrollAmount());
    }

    private void filterRows(double scroll) {
        String query = search.getValue().strip().toLowerCase(Locale.ROOT);
        var visible = query.isEmpty() ? rows : rows.stream().filter(row -> row.matches(query)).toList();
        list.setFocused(null);
        list.replaceEntries(visible);
        list.setScrollAmount(scroll);
        count = rows.isEmpty() ? "" : visible.size() + " / " + rows.size();
        countWidth = font.width(count);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        IntegrationSettingsStyle.sheet(graphics, left - 9, 4, panelWidth + 18, height - 8);
        IntegrationSettingsStyle.heading(graphics, font, title, left, 12, panelWidth - countWidth - 6,
                IntegrationSettingsStyle.Glyph.SERVER);
        if (!count.isEmpty()) graphics.text(font, count, left + panelWidth - countWidth, 12,
                IntegrationSettingsStyle.ACCENT, false);
        boolean status = linkMessage != null || failed && !rows.isEmpty();
        Component message = linkMessage != null ? linkMessage : status ? loadFailed : hint;
        statusLine.draw(graphics, font, message, left, 25, panelWidth,
                status ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.SECONDARY, false);
        IntegrationSettingsStyle.Glyph.SEARCH.draw(graphics, left, 40, IntegrationSettingsStyle.SECONDARY);
        graphics.fill(left, footer - 5, left + panelWidth, footer - 4, IntegrationSettingsStyle.DIVIDER);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (list.children().isEmpty()) {
            String message = loading ? "servers_loading" : failed ? "servers_failed"
                    : servers.isEmpty() ? "servers_empty" : "servers_no_matches";
            emptyState.draw(graphics, font, IntegrationSettingsStyle.Glyph.SERVER, text(message),
                    width / 2, LIST_TOP, list.getBottom(), panelWidth - 16,
                    failed ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.SECONDARY);
        }
    }

    @Override protected void repositionElements() { rebuildWidgets(); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
    @Override public void removed() {
        generation++;
        reload = true;
        if (textures != null) textures.clear();
    }

    private final class ServerList extends CollectionList<Row> {
        ServerList(int height) { super(CollectPlayersServersScreen.this.minecraft, panelWidth, height, LIST_TOP, 44); }
    }

    private final class Row extends ObjectSelectionList.Entry<Row> {
        private final CollectedPlayerStore.ServerView data;
        private final boolean active;
        private final Component name, marker;
        private final String plain, address, searchText;
        private Labels labels;

        Row(CollectedPlayerStore.ServerView data, boolean active) {
            this.data = data;
            this.active = active;
            name = CollectPlayersScreen.serverName(data.server());
            plain = name.getString();
            address = data.server().address();
            String motd = data.motd() == null ? "" : data.motd().plain();
            searchText = (plain + "\n" + address + "\n" + motd).toLowerCase(Locale.ROOT);
            marker = active ? text("active_collection")
                    : connectedServer != null && collector.sameServer(data.server(), connectedServer) ? text("connected_server") : null;
        }

        boolean matches(String query) { return searchText.contains(query); }

        @Override public Component getNarration() {
            var narration = name.copy().append(". ").append(address);
            if (marker != null) narration.append(". ").append(marker);
            return narration.append(". ").append(text("stamped_count", data.stamped(), data.total()))
                    .append(". ").append(linkHint);
        }

        private void choose() { parent.choose(data.server(), data, null); }

        private int linkX() { return getContentRight() - LINK_WIDTH - 7; }
        private int linkY() { return getContentY() + (compact() ? 22 : 10); }
        private int linkHeight() { return compact() ? 14 : 20; }
        private boolean compact() { return getContentWidth() < 350; }
        private boolean overLink(double x, double y) {
            return x >= linkX() && x < linkX() + LINK_WIDTH && y >= linkY() && y < linkY() + linkHeight();
        }

        @Override public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
            if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
            if (overLink(click.x(), click.y())) beginLink(data.server());
            else choose();
            return true;
        }

        @Override public boolean keyPressed(KeyEvent event) {
            if (!event.isSelection()) return super.keyPressed(event);
            if (event.hasShiftDown()) beginLink(data.server());
            else choose();
            return true;
        }

        /** Layout uses the content width supplied by the list. Hidden entries need no font or tooltip work. */
        private final class Labels {
            final int width = getContentWidth();
            final boolean narrow = compact();
            final int trackRight = width - (narrow ? 8 : LINK_WIDTH + 20);
            final int trackWidth = narrow ? 60 : 88;
            final int labelWidth = trackRight - trackWidth - 52;
            final Component progress = text("stamped_count", data.stamped(), data.total());
            final String amount = narrow || font.width(progress) > trackWidth
                    ? data.stamped() + " / " + data.total() : progress.getString();
            final int amountWidth = font.width(amount);
            final int filled = data.total() <= 0 ? 0 : Math.clamp(Math.round((double) data.stamped() * trackWidth / data.total()), 0, trackWidth);
            final int markerWidth = marker == null ? 0 : font.width(marker) + 10;
            final int titleWidth = labelWidth - (markerWidth == 0 ? 0 : markerWidth + 5);
            final FormattedCharSequence title = CollectedDisplayText.fit(font, name, titleWidth);
            final int markerX = Math.min(font.width(title), titleWidth) + 5;
            final Component motd = data.motd() == null ? null : data.motd().component();
            final FormattedCharSequence description = motd == null ? null : CollectedDisplayText.fit(font, motd, labelWidth);
            final String host = IntegrationSettingsStyle.fit(font, address, labelWidth);
            final boolean clipped = !host.equals(address) || font.width(name) > titleWidth
                    || motd != null && font.width(motd) > labelWidth;
            final IntegrationSettingsStyle.Initial initial = IntegrationSettingsStyle.Initial.of(data.server().key(), plain);
            List<FormattedCharSequence> tooltip;

            List<FormattedCharSequence> tooltip() {
                if (tooltip == null) {
                    var info = name.copy().append("\n").append(address);
                    if (motd != null) info.append("\n").append(motd);
                    tooltip = font.split(info.append("\n").append(progress), Math.min(260, width - 8));
                }
                return tooltip;
            }
        }

        @Override public void extractContent(GuiGraphicsExtractor g, int mouseX, int mouseY, boolean hovered, float delta) {
            int x = getContentX(), y = getContentY();
            if (labels == null || labels.width != getContentWidth()) labels = new Labels();
            var line = labels;
            boolean focus = list.getFocused() == this && CollectPlayersServersScreen.this.getFocused() == list;
            boolean link = hovered && overLink(mouseX, mouseY);
            int color = active ? IntegrationSettingsStyle.LIST_ROW_SELECTED
                    : hovered || focus ? IntegrationSettingsStyle.LIST_ROW_HOVER : IntegrationSettingsStyle.LIST_ROW;
            IntegrationSettingsStyle.roundedRect(g, x, y, line.width, getContentHeight(), 6, color);
            if (active || focus) g.fill(x + 1, y + 9, x + 3, getContentBottom() - 9, IntegrationSettingsStyle.ACCENT);
            if (data.icon() == null) line.initial.draw(g, font, x + 8, y + 7);
            else textures.drawIcon(g, data.icon(), x + 7, y + 6, 28);

            int labelX = x + 42, nameY = y + (line.description == null ? 9 : 4);
            g.text(font, line.title, labelX, nameY, IntegrationSettingsStyle.TITLE, false);
            if (marker != null) {
                int start = labelX + line.markerX;
                IntegrationSettingsStyle.roundedRect(g, start, nameY - 2, line.markerWidth, 14, 6,
                        IntegrationSettingsStyle.ACCENT_SOFT);
                g.text(font, marker, start + 5, nameY, IntegrationSettingsStyle.ACCENT_HOVER, false);
            }
            if (line.description != null) g.text(font, line.description, labelX, y + 15, IntegrationSettingsStyle.MUTED, false);
            g.text(font, line.host, labelX, y + (line.description == null ? 23 : 27), IntegrationSettingsStyle.SECONDARY, false);

            int end = x + line.trackRight, amountY = y + (line.narrow ? 4 : 10);
            int ink = data.stamped() == 0 ? IntegrationSettingsStyle.SECONDARY : IntegrationSettingsStyle.SUCCESS;
            g.text(font, line.amount, end - line.amountWidth, amountY, ink, false);
            int track = amountY + 12;
            g.fill(end - line.trackWidth, track, end, track + 2, IntegrationSettingsStyle.CONTROL_TRACK);
            if (line.filled > 0) g.fill(end - line.trackWidth, track, end - line.trackWidth + line.filled,
                    track + 2, IntegrationSettingsStyle.SUCCESS);
            IntegrationSettingsStyle.roundedRect(g, linkX(), linkY(), LINK_WIDTH, linkHeight(), 6,
                    link ? IntegrationSettingsStyle.CONTROL_HOVER : IntegrationSettingsStyle.CONTROL_NORMAL);
            linkCaption.draw(g, font, linkLabel, linkX(), linkY() + (linkHeight() - font.lineHeight + 1) / 2, LINK_WIDTH,
                    link ? IntegrationSettingsStyle.ACCENT_HOVER : IntegrationSettingsStyle.TITLE, true);
            if (!hovered || !g.containsPointInScissor(mouseX, mouseY)) return;
            if (link) g.setTooltipForNextFrame(font, linkHelp.wrap(font, linkHint, Math.min(230, line.width)), mouseX, mouseY);
            else if (line.clipped || line.narrow) g.setTooltipForNextFrame(font, line.tooltip(), mouseX, mouseY);
        }
    }
}
