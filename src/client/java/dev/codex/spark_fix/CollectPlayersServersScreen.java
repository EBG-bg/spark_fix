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
import org.lwjgl.glfw.GLFW;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** Switch between local server collections, or use the vanilla selector to add one. */
final class CollectPlayersServersScreen extends Screen {
    private static final int LINK_STATUS_Y = 62;
    private static final int LIST_TOP = 76;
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
    private String connectedKey;
    private CollectedPlayerStore.Server linking;
    private Component linkMessage = Component.empty();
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
        int footer = height - 27;
        int column = Math.max(1, (panelWidth - 16) / 5);
        ServerData connected = minecraft.getCurrentServer();
        boolean canUseCurrent = connected != null && !minecraft.hasSingleplayerServer();
        connectedKey = canUseCurrent ? CollectPlayers.server(connected).key() : null;

        Component searchLabel = text("server_search");
        search = addRenderableWidget(new SettingsSearchBox(font, left, 40, panelWidth, 19, searchLabel, searchLabel));
        search.setMaxLength(CollectedDisplayText.LIMIT);
        search.setValue(query);
        search.setResponder(ignored -> { list.setScrollAmount(0); rebuildRows(); });
        list = addRenderableWidget(new ServerList(Math.max(1, footer - LIST_TOP - 9)));
        list.setX(left);
        addRenderableWidget(new SettingsButton(left, footer, column, 20, text("add_server"),
                () -> minecraft.setScreenAndShow(new CollectPlayersServerPicker(this))));
        SettingsButton currentButton = addRenderableWidget(new SettingsButton(left + column + 4, footer,
                column, 20, text("current"), () -> choose(connected, true, false)));
        currentButton.active = canUseCurrent;
        addRenderableWidget(new SettingsButton(left + 2 * (column + 4), footer, column, 20,
                Component.translatable("config.spark_fix.collect.backup.button"),
                () -> minecraft.setScreenAndShow(new CollectionBackupScreen(this, this::loadServers))));
        undoLinkButton = addRenderableWidget(new SettingsButton(left + 3 * (column + 4), footer, column, 20,
                Component.translatable("config.spark_fix.collect.undo.server_button"), this::undoServerLink));
        undoLinkButton.active = serverUndo != null && serverUndo.available();
        int doneX = left + 4 * (column + 4);
        int doneWidth = Math.max(1, left + panelWidth - doneX);
        addRenderableWidget(new SettingsButton(doneX, footer, doneWidth, 20,
                CommonComponents.GUI_DONE, this::onClose));
        rebuildRows();
        list.setScrollAmount(scroll);
        loadServers();
    }

    private void loadServers() {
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
            servers = entries;
            rebuildRows();
            refreshServerUndo();
        }));
    }

    private void refreshServerUndo() {
        collector.serverLinkUndo().whenComplete((action, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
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

    void cancelLink() { linking = null; linkMessage = Component.empty(); }

    private void rebuildRows() {
        String query = search.getValue().strip().toLowerCase(Locale.ROOT);
        double scroll = list.scrollAmount();
        List<Row> rows = servers.stream().map(entry -> new Row(entry, collector.sameServer(entry.server(), collector.target())))
                .filter(row -> row.matches(query))
                .sorted(Comparator.comparing((Row row) -> !row.active).thenComparing(row -> row.name.getString(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(row -> row.data.server().address(), String.CASE_INSENSITIVE_ORDER))
                .toList();
        list.setFocused(null);
        list.replaceEntries(rows);
        list.setScrollAmount(scroll);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        IntegrationSettingsStyle.collectionSheet(graphics, left - 9, 4, panelWidth + 18, height - 8);
        IntegrationSettingsStyle.title(graphics, font, title, left, 11, panelWidth);
        graphics.text(font, CollectedDisplayText.fit(font, text("server_switch_hint"), panelWidth),
                left, 24, IntegrationSettingsStyle.SECONDARY);
        graphics.fill(left, height - 32, left + panelWidth, height - 31, IntegrationSettingsStyle.DIVIDER);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (list.children().isEmpty()) {
            String message = loading ? "servers_loading" : failed ? "servers_failed"
                    : servers.isEmpty() ? "servers_empty" : "servers_no_matches";
            graphics.centeredText(font, CollectedDisplayText.fit(font, text(message), panelWidth - 16),
                    width / 2, LIST_TOP + 16, failed ? 0xFFFFD782 : IntegrationSettingsStyle.SECONDARY);
        }
        if (!linkMessage.getString().isEmpty()) graphics.centeredText(font,
                CollectedDisplayText.fit(font, linkMessage, panelWidth), width / 2, LINK_STATUS_Y, IntegrationSettingsStyle.WARNING);
    }

    @Override protected void repositionElements() { rebuildWidgets(); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
    @Override public void removed() { generation++; if (textures != null) textures.clear(); }

    private final class ServerList extends CollectionList<Row> {
        ServerList(int height) { super(CollectPlayersServersScreen.this.minecraft, panelWidth, height, LIST_TOP, 43); }

    }

    private final class Row extends ObjectSelectionList.Entry<Row> {
        private final CollectedPlayerStore.ServerView data;
        private final boolean active;
        private final Component name;
        private final Component motd;
        private final Component progress;
        private final Component marker;
        private final String address;

        Row(CollectedPlayerStore.ServerView data, boolean active) {
            this.data = data;
            this.active = active;
            name = CollectPlayersScreen.serverName(data.server());
            motd = data.motd() == null ? null : data.motd().component();
            progress = text("stamped_count", data.stamped(), data.total());
        marker = active ? text("active_collection") : minecraft.getCurrentServer() != null
                    && collector.sameServer(data.server(), CollectPlayers.server(minecraft.getCurrentServer()))
                    ? text("connected_server") : null;
            address = data.server().address();
        }

        boolean matches(String query) {
            return query.isEmpty() || name.getString().toLowerCase(Locale.ROOT).contains(query)
                    || address.toLowerCase(Locale.ROOT).contains(query)
                    || (motd != null && motd.getString().toLowerCase(Locale.ROOT).contains(query));
        }

        @Override public Component getNarration() {
            var text = name.copy().append(". ").append(address);
            if (marker != null) text.append(". ").append(marker);
            return text.append(". ").append(progress);
        }

        private void choose() { parent.choose(data.server(), data, null); }

        @Override public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
            if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
            if (click.x() >= getContentRight() - 19 && click.x() < getContentRight() - 3
                    && click.y() >= getContentY() && click.y() < getContentBottom()) {
                beginLink(data.server());
                return true;
            }
            choose();
            return true;
        }

        @Override public boolean keyPressed(KeyEvent event) {
            if (!event.isSelection()) return super.keyPressed(event);
            choose();
            return true;
        }

        @Override public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float delta) {
            int x = getContentX(), y = getContentY();
            int rowWidth = getContentWidth(), right = getContentRight() - 25;
            boolean highlight = hovered || (list.getFocused() == this && CollectPlayersServersScreen.this.getFocused() == list);
            IntegrationSettingsStyle.roundedRect(graphics, x, y, rowWidth, getContentHeight(), 7,
                    active ? IntegrationSettingsStyle.LIST_ROW_SELECTED
                            : highlight ? IntegrationSettingsStyle.LIST_ROW_HOVER : IntegrationSettingsStyle.LIST_ROW);
            if (active) graphics.fill(x + 1, y + 8, x + 3, getContentBottom() - 8, IntegrationSettingsStyle.ACCENT);
            textures.drawIcon(graphics, data.icon(), x + 6, y + 5, 28);
            int labelX = x + 40;
            int progressWidth = font.width(progress);
            int secondaryWidth = right - labelX - progressWidth - 12;
            int nameWidth = right - labelX - (marker == null ? 0 : font.width(marker) + 10);
            int nameY = y + (motd == null ? 9 : 4);
            graphics.text(font, CollectedDisplayText.fit(font, name, nameWidth), labelX, nameY, IntegrationSettingsStyle.TITLE);
            if (marker != null) graphics.text(font, marker, right - font.width(marker), nameY, IntegrationSettingsStyle.ACCENT);
            if (motd != null) {
                graphics.text(font, CollectedDisplayText.fit(font, motd, right - labelX), labelX, y + 15, IntegrationSettingsStyle.SECONDARY);
            }
            int addressY = y + (motd == null ? 23 : 27);
            graphics.text(font, IntegrationSettingsStyle.fit(font, address, secondaryWidth), labelX, addressY, IntegrationSettingsStyle.SECONDARY);
            graphics.text(font, progress, right - progressWidth, addressY,
                    data.stamped() == 0 ? IntegrationSettingsStyle.SECONDARY : IntegrationSettingsStyle.SUCCESS);
            int linkX = getContentRight() - 19, linkY = getContentYMiddle() - 7;
            int linkColor = hovered && mouseX >= linkX && mouseX < linkX + 16
                    ? IntegrationSettingsStyle.ACCENT : IntegrationSettingsStyle.SECONDARY;
            graphics.outline(linkX + 1, linkY + 4, 6, 5, linkColor);
            graphics.outline(linkX + 9, linkY + 4, 6, 5, linkColor);
            graphics.fill(linkX + 6, linkY + 5, linkX + 10, linkY + 6, linkColor);
            if (hovered && mouseX >= linkX && mouseX < linkX + 16 && mouseY >= linkY && mouseY < linkY + 15) {
                graphics.setTooltipForNextFrame(font, text("server_link_tooltip"), mouseX, mouseY);
            }
            if (hovered && graphics.containsPointInScissor(mouseX, mouseY)
                    && (font.width(name) > nameWidth || (motd != null && font.width(motd) > right - labelX) || font.width(address) > secondaryWidth)) {
                var tooltip = name.copy().append("\n").append(address);
                if (motd != null) tooltip.append("\n").append(motd);
                graphics.setTooltipForNextFrame(font, font.split(tooltip, Math.min(260, rowWidth)), mouseX, mouseY);
            }
        }
    }
}
