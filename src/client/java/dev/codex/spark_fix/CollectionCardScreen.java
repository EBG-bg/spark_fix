// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** The inbox and storage browser share a viewport. Only visible cards own controls or textures. */
abstract class CollectionCardScreen extends SettingsListScreen {
    /** Local collection surfaces keep the atlas sheet visible behind each card. */
    private static final int CARD_IDLE = 0xA5365068;
    private static final int CARD_HOVER = 0xC64B6E88;
    private static final int CARD_SELECTED = 0xD25581A0;
    protected final String serverKey;
    protected final CollectPlayers collector = CollectPlayers.get();
    protected final CollectionCardLayout layout = new CollectionCardLayout();
    protected final List<Card> cards = new ArrayList<>();
    protected Component status = Component.empty();
    protected int statusColor = IntegrationSettingsStyle.SECONDARY;
    protected boolean loading, mutating;
    protected boolean needsRefresh = true;
    protected volatile int loadRequest;

    private final Screen parent;
    private final IntegrationSettingsStyle.Glyph glyph;
    private final IntegrationSettingsStyle.EmptyState emptyState = new IntegrationSettingsStyle.EmptyState();
    private final IntegrationSettingsStyle.Caption statusLine = new IntegrationSettingsStyle.Caption();
    private final IntegrationSettingsStyle.Caption heading = new IntegrationSettingsStyle.Caption();
    private CollectedPlayerTextures textures;

    CollectionCardScreen(Screen parent, String serverKey, String titleKey, IntegrationSettingsStyle.Glyph glyph) {
        super(text(titleKey));
        this.parent = parent;
        this.serverKey = serverKey;
        this.glyph = glyph;
        wheelStep = 26;
    }

    @Override protected void init() {
        cards.clear();
        layout.uniform(0, 0);
        if (textures == null) textures = new CollectedPlayerTextures(minecraft);
        panelWidth = Math.min(620, width - 24);
        panelLeft = (width - panelWidth) / 2;
        viewportBottom = height - 42;
    }

    @Override protected double scrollSpeed() { return SparkFixConfig.collectionScroll(); }

    protected abstract Card createCard(int index);
    protected abstract Component emptyMessage();

    protected final void replaceCards() {
        for (Card card : cards) card.detach();
        cards.clear();
        layoutRows(layout.contentHeight());
    }

    @Override protected final void positionRows(int offset) {
        int first = layout.firstVisible(offset);
        int end = first;
        while (end < layout.size() && layout.top(end) < offset + viewportBottom - viewportTop) end++;

        // Preserve hover, keyboard focus and text layout on rows that remain in view.
        while (!cards.isEmpty() && cards.getFirst().index < first) cards.removeFirst().detach();
        while (!cards.isEmpty() && cards.getLast().index >= end) cards.removeLast().detach();
        for (int i = first; i < end; i++) {
            int slot = i - first;
            if (slot == cards.size() || cards.get(slot).index != i) {
                Card card = createCard(i);
                for (Button button : card.actionButtons) addWidget(button);
                card.updateActivity();
                cards.add(slot, card);
            }
            Card card = cards.get(slot);
            card.top = viewportTop + layout.top(i) - offset;
            card.positionButtons();
        }
    }

    @Override public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractBackground(g, mx, my, delta);
        IntegrationSettingsStyle.sheet(g, panelLeft, 8, panelWidth, height - 16);
        int left = panelLeft + 14, right = panelLeft + panelWidth - 14;
        glyph.draw(g, left, 14, IntegrationSettingsStyle.ACCENT);
        heading.draw(g, font, title, left + 21, 18, right - left - 21, IntegrationSettingsStyle.TITLE, false);
        statusLine.draw(g, font, status, left, viewportTop - 16, right - left, statusColor, false);
        g.fill(left, viewportTop - 4, right, viewportTop - 3, IntegrationSettingsStyle.DIVIDER);
        g.fill(left, height - 36, right, height - 35, IntegrationSettingsStyle.DIVIDER);
    }

    @Override protected final void extractRows(GuiGraphicsExtractor g, int mx, int my, float tick) {
        if (cards.isEmpty() && !loading) {
            emptyState.draw(g, font, glyph, emptyMessage(), width / 2, viewportTop, viewportBottom,
                    panelWidth - 36, IntegrationSettingsStyle.SECONDARY);
            return;
        }
        for (Card card : cards) {
            card.draw(g, mx, my);
            for (Button button : card.actionButtons) {
                if (button.visible) button.extractRenderState(g, mx, my, tick);
            }
        }
    }

    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
    @Override public boolean isPauseScreen() { return false; }

    @Override public void removed() {
        needsRefresh = true;
        // Writes survive navigation. Their completion callbacks release the mutation lock.
        if (loading) {
            loadRequest++;
            loading = false;
        }
        if (textures != null) textures.clear();
    }

    protected abstract class Card {
        final int index, height;
        final int left = panelLeft + 14, width = panelWidth - 36;
        final int textX = left + 41;
        int top;
        Button[] actionButtons;
        private final CollectPlayers.ModulePortrait portrait;
        private final CollectedPlayerStore.Preview alternateFace;
        private final IntegrationSettingsStyle.Initial initial;
        private List<FormattedCharSequence> tooltip;

        Card(int index, CollectedPlayerStore.View view, String fallback, boolean preferSkull) {
            this.index = index;
            height = layout.height(index);
            if (view == null) {
                initial = IntegrationSettingsStyle.Initial.of(fallback, fallback);
                portrait = null;
                alternateFace = null;
            } else {
                initial = IntegrationSettingsStyle.Initial.of(view.player().key(), view.player().name());
                var head = preferSkull && view.skullHead() != null ? view.skullHead() : view.head();
                var skin = preferSkull && view.skullSkin() != null ? view.skullSkin() : view.skin();
                if (skin == null) skin = view.skullSkin();
                if (head == null) head = view.skullHead();
                if (head == null) head = view.tab();
                if (head == null) head = view.skullFace();
                alternateFace = head == view.tab() ? view.skullFace() : null;
                portrait = new CollectPlayers.ModulePortrait(skin, head);
            }
        }

        void detach() {
            for (Button button : actionButtons) removeWidget(button);
        }

        abstract void updateActivity();
        abstract void positionButtons();
        abstract void draw(GuiGraphicsExtractor graphics, int mx, int my);

        void background(GuiGraphicsExtractor g, int mx, int my, int avatarY, boolean selected) {
            boolean hovered = inViewport(mx, my) && mx >= left && mx < left + width && my >= top && my < top + height;
            int color = selected ? CARD_SELECTED : hovered ? CARD_HOVER : CARD_IDLE;
            IntegrationSettingsStyle.roundedRect(g, left, top, width, height, 6, color);
            if (!textures.drawLayeredHead(g, portrait, left + 8, top + avatarY, 26)
                    && !textures.drawPortrait(g, alternateFace, left + 8, top + avatarY, 26)) {
                initial.draw(g, font, left + 8, top + avatarY);
            }
        }

        void showOverflow(GuiGraphicsExtractor g, Component message, int mx, int my) {
            if (tooltip == null) tooltip = font.split(message, Math.min(260, width));
            g.setTooltipForNextFrame(font, tooltip, mx, my);
        }

        void position(Button button, int x, int y) {
            button.visible = y >= viewportTop && y + button.getHeight() <= viewportBottom;
            button.setPosition(x, y);
        }
    }

    /** Location and notice rows both have a primary action and an optional profile link. */
    protected abstract class PlayerCard extends Card {
        final int textWidth;
        private final boolean stacked;

        PlayerCard(int index, CollectedPlayerStore.View view, String fallback, boolean preferSkull, Button action) {
            super(index, view, fallback, preferSkull);
            stacked = compact();
            int detailWidth = 0;
            if (view == null) {
                actionButtons = new Button[]{action};
            } else {
                Component label = text("location_open_detail");
                detailWidth = Math.clamp(font.width(label) + 12, 40, 68) + 4;
                Button detail = new SettingsButton(0, 0, detailWidth - 4, 18, label,
                        () -> minecraft.setScreenAndShow(new CollectPlayerDetailsScreen(CollectionCardScreen.this,
                                serverKey, view)));
                actionButtons = new Button[]{action, detail};
            }
            textWidth = width - 49 - (stacked ? 0 : action.getWidth() + detailWidth + 6);
        }

        @Override void positionButtons() {
            int y = top + (stacked ? height - 24 : (height - 18) / 2);
            int right = left + width - 8;
            for (int i = actionButtons.length - 1; i >= 0; i--) {
                var button = actionButtons[i];
                right -= button.getWidth();
                position(button, right, y);
                right -= 4;
            }
        }
    }

    protected final boolean compact() { return panelWidth < 380; }
}
