// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Lists recent batch-stamp and manual head-link operations for the active server and lets the player undo them. */
final class CollectUndoScreen extends ThemedScreen {
    private final IntegrationSettingsStyle.EmptyState emptyState = new IntegrationSettingsStyle.EmptyState();
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private final Screen parent;
    private final String serverKey;
    private final CollectPlayers collector = CollectPlayers.get();
    private List<CollectedPlayerStore.UndoAction> actions = List.of();
    private final List<Button> actionButtons = new ArrayList<>();
    private boolean loading;
    private boolean applying;
    private Component status = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private int panelLeft, panelWidth, listTop, listBottom;
    private int scrollOffset;

    CollectUndoScreen(Screen parent, String serverKey) {
        super(Component.translatable("config.spark_fix.collect.undo.title"), parent);
        this.parent = parent;
        this.serverKey = serverKey;
    }

    @Override
    protected void init() {
        clearWidgets();
        actionButtons.clear();
        panelWidth = Math.min(480, Math.max(220, width - 32));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);
        listTop = 58;
        listBottom = Math.max(listTop + 24, height - 44);
        int footerY = height - 30;
        int btnW = Math.max(1, (contentWidth - 8) / 2);
        addRenderableWidget(new SettingsButton(left, footerY, btnW, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::loadActions));
        addRenderableWidget(new SettingsButton(left + btnW + 8, footerY, contentWidth - btnW - 8, 20,
                CommonComponents.GUI_BACK, this::onClose).primary());
        loadActions();
    }

    private void loadActions() {
        if (loading || serverKey == null) return;
        loading = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        collector.undoActions(serverKey).whenComplete((list, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            loading = false;
            if (error != null) {
                actions = List.of();
                status = BackendOperationText.errorText(BackendOperations.errorCode(error));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                actions = list == null ? List.of() : list;
                status = actions.isEmpty()
                        ? Component.translatable("config.spark_fix.collect.undo.empty")
                        : Component.translatable("config.spark_fix.collect.undo.hint");
                statusColor = IntegrationSettingsStyle.SECONDARY;
            }
            rebuildActionButtons();
        }));
    }

    private void rebuildActionButtons() {
        for (Button b : actionButtons) removeWidget(b);
        actionButtons.clear();
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);
        int y = listTop - scrollOffset;
        for (CollectedPlayerStore.UndoAction action : actions) {
            if (y + 22 > listTop && y < listBottom) {
                String time = action.atMillis() > 0
                        ? TIME_FORMAT.format(Instant.ofEpochMilli(action.atMillis())) : "";
                Component label = Component.translatable("config.spark_fix.collect.undo.item",
                        BackendOperationText.undoKindText(action.kind()), action.players(), time);
                var btn = new SettingsButton(left, y, contentWidth, 20, label, () -> performUndo(action));
                btn.active = !applying && action.available();
                if (!action.available() && action.errorCode() != null) {
                    btn.setTooltip(Tooltip.create(BackendOperationText.errorText(action.errorCode())));
                }
                actionButtons.add(addRenderableWidget(btn));
            }
            y += 24;
        }
    }

    private void performUndo(CollectedPlayerStore.UndoAction action) {
        if (applying || !action.available()) return;
        applying = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        rebuildActionButtons();
        collector.undoAction(minecraft, serverKey, action.token()).whenComplete((ignored, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            applying = false;
            if (error != null) {
                status = BackendOperationText.errorText(BackendOperations.errorCode(error));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                status = Component.translatable("config.spark_fix.collect.undo.success");
                statusColor = IntegrationSettingsStyle.SUCCESS;
            }
            loadActions();
        }));
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        int maxScroll = Math.max(0, actions.size() * 24 - (listBottom - listTop));
        scrollOffset = Math.clamp(scrollOffset - (int) Math.round(vertical * 24), 0, maxScroll);
        rebuildActionButtons();
        return true;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 8, panelWidth, height - 16);
        IntegrationSettingsStyle.heading(graphics, font, title, panelLeft + 14, 18, panelWidth - 28, IntegrationSettingsStyle.Glyph.HISTORY);
        if (actions.isEmpty()) {
            emptyState.draw(graphics, font, IntegrationSettingsStyle.Glyph.HISTORY, status,
                    width / 2, 38, height - 40, panelWidth - 28, statusColor);
        } else {
            graphics.text(font, CollectedDisplayText.fit(font, status, panelWidth - 28),
                    panelLeft + 14, 38, statusColor, false);
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(parent);
    }
}
