// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/** Dependency-free layout; ordinary buttons retain the active resource pack's style. */
class VanillaIntegrationSettingsScreen extends ThemedScreen {
    private static final Identifier ADOFAIGO_ICON = Identifier.fromNamespaceAndPath("adofaigo", "icon.png");
    private static final Identifier REI_BRIDGE_ICON = Identifier.fromNamespaceAndPath("rei_recipe_bridge", "icon.png");
    private static final Identifier LITEMATICA_ICON = Identifier.fromNamespaceAndPath("litematica", "icon.png");
    private final Screen parent;
    private final IntegrationSettingsState state = new IntegrationSettingsState();
    private final List<Card> cards = new ArrayList<>();
    private final List<TextLine> labels = new ArrayList<>();
    private final List<AbstractWidget> contentWidgets = new ArrayList<>();
    private boolean adofaigoExpanded;
    private boolean reiExpanded;
    private boolean litematicaExpanded;
    private boolean structureFinderExpanded;
    private boolean collectPlayersExpanded;
    private boolean rebuildRequested;
    private double scrollOffset;
    private int scrollPixels;
    private int contentTop;
    private int contentBottom;
    private int contentHeight;
    private int panelWidth;
    private int left;
    private int titleWidth;
    private int subtitleY;
    private boolean draggingScroll;
    private final IntegrationSettingsStyle.HoverFade adofaigoCardFade = new IntegrationSettingsStyle.HoverFade();
    private final IntegrationSettingsStyle.HoverFade reiCardFade = new IntegrationSettingsStyle.HoverFade();
    private final IntegrationSettingsStyle.HoverFade litematicaCardFade = new IntegrationSettingsStyle.HoverFade();
    private final IntegrationSettingsStyle.HoverFade structureFinderCardFade = new IntegrationSettingsStyle.HoverFade();
    private final IntegrationSettingsStyle.HoverFade collectPlayersCardFade = new IntegrationSettingsStyle.HoverFade();

    VanillaIntegrationSettingsScreen(Screen parent) {
        super(Component.translatable("config.spark_fix.integration_title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearWidgets();
        cards.clear();
        labels.clear();
        contentWidgets.clear();
        panelWidth = Math.max(1, Math.min(580, width - 32));
        left = (width - panelWidth) / 2;
        boolean wideHeader = panelWidth >= 350;
        int sensitivityWidth = wideHeader ? 145 : Math.min(180, panelWidth - 28);
        titleWidth = panelWidth - (wideHeader ? sensitivityWidth + 78 : 70);
        subtitleY = wideHeader ? 53 : 77;
        int sliderY = wideHeader ? 21 : 45;
        addRenderableWidget(new ScrollSensitivitySlider(left + panelWidth - sensitivityWidth - 14, sliderY, sensitivityWidth));
        contentTop = subtitleY;
        if (state.pendingRestart()) {
            contentTop += font.wordWrapHeight(Component.translatable(
                    "config.spark_fix.integration_subtitle"), panelWidth - 28) + 12;
        }
        contentBottom = height - 47;
        addRenderableWidget(new SettingsButton(left + 14, 21, 26, 24,
                Component.literal("‹"), this::saveAndClose));
        addRenderableWidget(new SettingsButton(left + panelWidth - 104, height - 39, 90, 20,
                Component.translatable("config.spark_fix.done"), this::saveAndClose).primary());

        int y = contentTop;
        y = module("adofaigo", "config.spark_fix.adofaigo_summary", state.adofaigo(),
                state.adofaigoPendingRestart(), adofaigoExpanded, y, () -> {
                    adofaigoExpanded = !adofaigoExpanded;
                    rebuildRequested = true;
                }, () -> {
                    state.adofaigo(!state.adofaigo());
                    rebuildRequested = true;
                });
        if (state.adofaigo() && adofaigoExpanded) y = details(true, y);
        y = module("REI Recipe Bridge", "config.spark_fix.rei_summary", state.reiRecipeBridge(),
                state.reiRecipeBridgePendingRestart(), reiExpanded, y, () -> {
                    reiExpanded = !reiExpanded;
                    rebuildRequested = true;
                }, () -> {
                    state.reiRecipeBridge(!state.reiRecipeBridge());
                    rebuildRequested = true;
                });
        if (state.reiRecipeBridge() && reiExpanded) y = details(false, y);
        y = module("Litematica", "config.spark_fix.litematica_summary", state.litematica(),
                state.litematicaPendingRestart(), litematicaExpanded, y, () -> {
                    litematicaExpanded = !litematicaExpanded;
                    rebuildRequested = true;
                }, () -> {
                    state.litematica(!state.litematica());
                    rebuildRequested = true;
                });
        if (state.litematica() && litematicaExpanded) y = litematicaDetails(y);
        y = module("Structure Finder", "config.spark_fix.structure_finder_summary", state.structureFinder(),
                state.structureFinderPendingRestart(), structureFinderExpanded, y, () -> {
                    structureFinderExpanded = !structureFinderExpanded;
                    rebuildRequested = true;
                }, () -> {
                    state.structureFinder(!state.structureFinder());
                    rebuildRequested = true;
                });
        if (state.structureFinder() && structureFinderExpanded) y = structureFinderDetails(y);
        if (SettingsContract.collectionReplaced()) {
            int lines = text(Component.translatable("config.spark_fix.collect_players_replaced"),
                    left + 30, y + 14, panelWidth - 60, IntegrationSettingsStyle.TITLE);
            int h = lines + 28;
            cards.add(new Card(y, h, IntegrationSettingsStyle.MODULE_CARD, null, null, null, null, null));
            y += h + 6;
        } else {
            y = module(CollectPlayers.NAME, "config.spark_fix.collect_players_summary", state.collectPlayers(),
                    false, collectPlayersExpanded, y, () -> {
                        collectPlayersExpanded = !collectPlayersExpanded;
                        rebuildRequested = true;
                    }, () -> {
                        state.collectPlayers(!state.collectPlayers());
                        collectPlayersExpanded = state.collectPlayers();
                        rebuildRequested = true;
                    });
            if (state.collectPlayers() && collectPlayersExpanded) y = collectPlayersDetails(y);
        }
        if (!state.anyEnabled()) {
            y += text(Component.translatable("config.spark_fix.disabled_until_enabled"),
                    left + 24, y, panelWidth - 48, IntegrationSettingsStyle.MUTED) + 8;
        }
        contentHeight = y - contentTop;
        scrollPixels = 0;
        positionContent();
    }

    /** Labels and cards keep their layout coordinates. Only move registered controls when scrolling. */
    private void positionContent() {
        clampScroll();
        int next = (int) Math.round(scrollOffset);
        for (AbstractWidget widget : contentWidgets) {
            widget.setY(widget.getY() + scrollPixels - next);
            widget.visible = widget.getY() >= contentTop && widget.getBottom() <= contentBottom;
            if (!widget.visible && widget == getFocused()) setFocused(null);
        }
        scrollPixels = next;
    }

    private int module(String name, String summary, boolean selected, boolean pending,
                       boolean expanded, int y, Runnable fold, Runnable toggle) {
        boolean compact = panelWidth < 420;
        int textLeft = left + 62;
        int textWidth = Math.max(1, panelWidth - (compact ? 90 : 242));
        Component title = Component.literal(name.equals("adofaigo") ? "adofai" : name);
        int nameHeight = text(title, textLeft, y + 9, textWidth, IntegrationSettingsStyle.TITLE);
        int summaryHeight = text(Component.translatable(summary), textLeft, y + 14 + nameHeight,
                textWidth, IntegrationSettingsStyle.SECONDARY);
        int bodyHeight = Math.max(24, nameHeight + summaryHeight + 5);
        int toggleY = compact ? y + 15 + bodyHeight : y + 9;
        int toggleX = compact ? left + 24 : left + panelWidth - 168;
        Button enable = new ToggleButton(toggleX, toggleY, 114, 24,
                Component.translatable("config.spark_fix.enable_mod"), selected, true, toggle);
        contentWidgets.add(enable);
        addRenderableWidget(enable);
        if (selected) {
            Button disclosure = new DisclosureButton(toggleX + 120, toggleY,
                    Component.translatable(name.equals("adofaigo") ? "config.spark_fix.adofaigo_section"
                            : name.equals("Litematica") ? "config.spark_fix.litematica_section"
                            : name.equals("Structure Finder") ? "config.spark_fix.structure_finder_section"
                            : name.equals(CollectPlayers.NAME) ? "gui.spark_fix.collect_players.title"
                            : "config.spark_fix.rei_bridge_section"),
                    expanded, fold);
            contentWidgets.add(disclosure);
            addRenderableWidget(disclosure);
        }
        int h = bodyHeight + (compact ? 48 : 18);
        if (pending) {
            h += text(Component.translatable("config.spark_fix.restart_required"), left + 24,
                    y + h - 2, panelWidth - 48, IntegrationSettingsStyle.WARNING) + 6;
        }
        cards.add(new Card(y, h, IntegrationSettingsStyle.MODULE_CARD, selected ? fold : null, enable,
                name.equals("adofaigo") ? adofaigoCardFade : name.equals("Litematica") ? litematicaCardFade
                        : name.equals("Structure Finder") ? structureFinderCardFade
                        : name.equals(CollectPlayers.NAME) ? collectPlayersCardFade : reiCardFade,
                name.equals("adofaigo") ? ADOFAIGO_ICON : name.equals("Litematica")
                        ? state.litematicaInstalled() ? LITEMATICA_ICON : null
                        : name.equals("Structure Finder") || name.equals(CollectPlayers.NAME) ? null : REI_BRIDGE_ICON,
                name));
        return y + h + 6;
    }

    @Override protected void repositionElements() { init(); }

    private int collectPlayersDetails(int y) {
        int h = 10;
        h += detailToggle("config.spark_fix.collect_players_show_original_skin",
                "config.spark_fix.collect_players_show_original_skin_hint",
                state.collectPlayersShowOriginalSkin(), y + h, () -> {
                    state.collectPlayersShowOriginalSkin(!state.collectPlayersShowOriginalSkin());
                    rebuildRequested = true;
                });
        h += text(Component.translatable("config.spark_fix.collect_players_help"), left + 24, y + h,
                panelWidth - 48, IntegrationSettingsStyle.MUTED) + 8;
        cards.add(new Card(y, h, IntegrationSettingsStyle.DETAIL_CARD, null, null, null, null, null));
        return y + h + 9;
    }

    private int details(boolean adofaigo, int y) {
        int h = 10;
        if (adofaigo || !state.reiInstalled()) {
            h += text(Component.translatable(adofaigo ? "config.spark_fix.adofaigo_description"
                            : "config.spark_fix.rei_missing"), left + 24, y + h,
                    panelWidth - 48, IntegrationSettingsStyle.MUTED) + 10;
        } else {
            h += addReiSettings(y + h);
        }
        cards.add(new Card(y, h, IntegrationSettingsStyle.DETAIL_CARD, null, null, null, null, null));
        return y + h + 9;
    }

    private int litematicaDetails(int y) {
        int h = 10;
        if (!state.litematicaInstalled()) {
            h += text(Component.translatable("config.spark_fix.litematica_missing"), left + 24, y + h,
                    panelWidth - 48, IntegrationSettingsStyle.MUTED) + 10;
        } else if (!SparkFixConfig.litematicaEnabledAtStartup()) {
            h += text(Component.translatable("config.spark_fix.restart_required"), left + 24, y + h,
                    panelWidth - 48, IntegrationSettingsStyle.WARNING) + 10;
        } else {
            AbstractWidget open = projectionButton(left + 24, y + h, panelWidth - 48,
                    () -> saveThen(() -> minecraft.setScreenAndShow(IntegrationSettingsRouter.createLitematica(this))));
            h += open.getHeight() + 10;
        }
        cards.add(new Card(y, h, IntegrationSettingsStyle.DETAIL_CARD, null, null, null, null, null));
        return y + h + 9;
    }

    private int structureFinderDetails(int y) {
        int h = 10;
        if (!SparkFixConfig.structureFinderEnabledAtStartup()) {
            h += text(Component.translatable("config.spark_fix.restart_required"), left + 24, y + h,
                    panelWidth - 48, IntegrationSettingsStyle.WARNING) + 10;
        } else {
            Button open = button(Component.translatable("gui.spark_fix.structure_finder.open"),
                    left + 24, y + h, panelWidth - 48,
                    () -> saveThen(() -> minecraft.setScreenAndShow(new StructureFinderScreen(this))));
            h += open.getHeight() + 10;
        }
        cards.add(new Card(y, h, IntegrationSettingsStyle.DETAIL_CARD, null, null, null, null, null));
        return y + h + 9;
    }

    private int text(Component message, int x, int y, int width, int color) {
        int start = y;
        for (var line : font.split(message, Math.max(1, width))) {
            labels.add(new TextLine(line, x, y, color));
            y += font.lineHeight;
        }
        return y - start;
    }

    private Button button(Component message, int x, int y, int width, Runnable action) {
        Button button = new SettingsButton(x, y, width, 24, message, action);
        contentWidgets.add(button);
        addRenderableWidget(button);
        return button;
    }

    private AbstractWidget projectionButton(int x, int y, int width, Runnable action) {
        AbstractWidget button = new ProjectionButton(x, y, width, action);
        contentWidgets.add(button);
        addRenderableWidget(button);
        return button;
    }

    @Override
    public void tick() {
        super.tick();
        if (reiExpanded && state.reiRecipeBridge() && state.reiInstalled()) {
            ReiInlineSettings settings = state.reiSettings();
            if (settings != null && settings.pollInformation()) rebuildRequested = true;
        }
        if (!rebuildRequested) return;
        rebuildRequested = false;
        init();
    }

    private void clampScroll() {
        scrollOffset = Math.max(0, Math.min(Math.max(0, contentHeight - (contentBottom - contentTop)), scrollOffset));
    }

    private int addReiSettings(int y) {
        ReiInlineSettings settings = state.reiSettings();
        if (settings == null) {
            return text(Component.translatable("config.spark_fix.rei_settings_failed"),
                    left + 24, y, panelWidth - 48, IntegrationSettingsStyle.WARNING) + 10;
        }
        int start = y;
        y += reiToggle("rei_recipe_bridge.vanilla_toggle", settings.provideVanilla(), y, () -> {
            settings.toggleVanilla();
            rebuildRequested = true;
        });
        y += reiToggle("rei_recipe_bridge.capture_toggle", settings.captureUnlocked(), y, () -> {
            settings.toggleCapture();
            rebuildRequested = true;
        });
        for (ReiInlineSettings.Line line : settings.information()) {
            y += text(line.text(), left + 24, y, panelWidth - 48, line.color()) + 8;
        }
        if (settings.saveFailed()) {
            button(Component.translatable("config.spark_fix.litematica_save_retry"), left + 24, y, panelWidth - 48, () -> {
                settings.trySave();
                rebuildRequested = true;
            });
            y += 34;
        }
        Button refresh = button(Component.translatable("rei_recipe_bridge.refresh"), left + 24, y, panelWidth - 48, () -> {
            settings.refresh();
            rebuildRequested = true;
        });
        refresh.active = settings.canRefresh();
        refresh.setTooltip(Tooltip.create(Component.translatable(settings.canRefresh()
                ? "config.spark_fix.rei_refresh_help" : "config.spark_fix.rei_refresh_no_world")));
        y += 34;
        button(Component.translatable("rei_recipe_bridge.cache_maintenance.open"), left + 24, y, panelWidth - 48,
                () -> saveThen(() -> minecraft.setScreenAndShow(settings.cacheScreen(this))));
        return y + 34 - start;
    }

    private int reiToggle(String key, boolean selected, int y, Runnable action) {
        return detailToggle(key, null, selected, y, action);
    }

    private int detailToggle(String key, String tooltipKey, boolean selected, int y, Runnable action) {
        Component message = Component.translatable(key);
        int height = Math.max(28, font.wordWrapHeight(message, panelWidth - 96) + 12);
        Button toggle = new ToggleButton(left + 24, y, panelWidth - 48, height, message, selected, action);
        if (tooltipKey != null) toggle.setTooltip(Tooltip.create(Component.translatable(tooltipKey)));
        contentWidgets.add(toggle);
        addRenderableWidget(toggle);
        return height + 8;
    }

    private void saveAndClose() {
        saveThen(() -> minecraft.setScreenAndShow(parent));
    }

    private void saveThen(Runnable next) {
        if (state.trySave()) next.run();
        else SettingsSaveFeedback.showFailure(this, state.saveFailures(), () -> saveThen(next));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && maxScroll() > 0 && click.y() >= contentTop
                && click.y() < contentBottom && click.x() >= left + panelWidth - 13 && click.x() < left + panelWidth - 4) {
            draggingScroll = true;
            scrollTo(click.y());
            return true;
        }
        // Controls consume their own clicks before the rest of the module card can fold.
        if (super.mouseClicked(click, doubled)) return true;
        if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT
                || click.y() < contentTop || click.y() >= contentBottom
                || click.x() < left + 14 || click.x() >= left + panelWidth - 14) return false;
        // Partially clipped controls are hidden; their bounds must not become folding targets.
        for (AbstractWidget widget : contentWidgets) {
            if (click.x() >= widget.getX() && click.x() < widget.getRight()
                    && click.y() >= widget.getY() && click.y() < widget.getBottom()) return false;
        }
        for (Card card : cards) {
            double contentY = click.y() + scrollPixels;
            if (card.fold() != null && contentY >= card.y() && contentY < card.y() + card.height()) {
                card.fold().run();
                return true;
            }
        }
        return false;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!draggingScroll) return super.mouseDragged(event, dx, dy);
        scrollTo(event.y());
        return true;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (!draggingScroll) return super.mouseReleased(event);
        draggingScroll = false;
        return true;
    }

    private int maxScroll() { return Math.max(0, contentHeight - (contentBottom - contentTop)); }

    private int thumbHeight() {
        int usable = Math.max(1, contentBottom - contentTop);
        return Math.min(usable, Math.max(14, usable * usable / Math.max(usable, contentHeight)));
    }

    private void scrollTo(double mouseY) {
        int thumb = thumbHeight();
        scrollOffset = maxScroll() * Math.clamp((mouseY - contentTop - thumb / 2.0)
                / Math.max(1, contentBottom - contentTop - thumb), 0, 1);
        positionContent();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        if (mouseY < contentTop || mouseY > contentBottom || mouseX < left || mouseX > left + panelWidth) return false;
        scrollOffset -= verticalAmount * 18 * SparkFixConfig.scrollSensitivity();
        positionContent();
        return true;
    }

    @Override
    public void onClose() { saveAndClose(); }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.sheet(graphics, left, 16, panelWidth, height - 32);
        graphics.fill(left + 14, contentBottom + 4, left + panelWidth - 14, contentBottom + 5,
                IntegrationSettingsStyle.DIVIDER);
        IntegrationSettingsStyle.title(graphics, font, title, left + 50, 28, titleWidth);
        if (state.pendingRestart()) {
            graphics.textWithWordWrap(font, Component.translatable("config.spark_fix.integration_subtitle"),
                    left + 14, subtitleY,
                    panelWidth - 28, IntegrationSettingsStyle.WARNING);
        }
        graphics.enableScissor(left + 14, contentTop, left + panelWidth - 14, contentBottom);
        for (Card card : cards) {
            int y = card.y() - scrollPixels;
            if (y >= contentBottom || y + card.height() <= contentTop) continue;
            boolean overEnable = card.enable() != null && card.enable().isMouseOver(mouseX, mouseY);
            boolean hovered = card.fold() != null && !overEnable
                    && mouseX >= left + 14 && mouseX < left + panelWidth - 14
                    && mouseY >= contentTop && mouseY < contentBottom
                    && mouseY >= y && mouseY < y + card.height();
            IntegrationSettingsStyle.roundedRect(graphics, left + 14, y, panelWidth - 28,
                    card.height(), 8, card.fade() == null ? card.color() : IntegrationSettingsStyle.blend(
                            card.color(), IntegrationSettingsStyle.MODULE_CARD_HOVER, card.fade().sample(hovered)));
            if (card.enable() == null) continue;
            if (card.fold() != null) graphics.fill(left + 15, y + 9, left + 17, y + card.height() - 9, IntegrationSettingsStyle.SUCCESS);
            if (CollectPlayers.NAME.equals(card.module())) {
                CollectPlayersIconButton.drawHead(graphics, left + 26, y + 7, 28);
            } else if (card.icon() != null) {
                graphics.blit(RenderPipelines.GUI_TEXTURED, card.icon(), left + 24, y + 5,
                        0.0F, 0.0F, 32, 32, 32, 32, 32, 32);
            } else if ("Structure Finder".equals(card.module())) {
                IntegrationSettingsStyle.structureIcon(graphics, left + 24, y + 5);
            } else {
                IntegrationSettingsStyle.blueprint(graphics, left + 24, y + 5);
            }
        }
        for (TextLine label : labels) {
            int y = label.y() - scrollPixels;
            if (y >= contentTop && y + font.lineHeight <= contentBottom) {
                graphics.text(font, label.line(), label.x(), y, label.color(), false);
            }
        }
        graphics.disableScissor();
        if (maxScroll() > 0 && contentBottom > contentTop) {
            int x = left + panelWidth - 10;
            int thumb = thumbHeight();
            int y = contentTop + (int) Math.round(scrollOffset / maxScroll() * (contentBottom - contentTop - thumb));
            graphics.fill(x, contentTop, x + 2, contentBottom, IntegrationSettingsStyle.DIVIDER);
            IntegrationSettingsStyle.roundedRect(graphics, x - 1, y, 4, thumb, 2,
                    IntegrationSettingsStyle.SCROLL_THUMB);
        }
    }

    private static final class ToggleButton extends Button {
        private final IntegrationSettingsStyle.Caption caption = new IntegrationSettingsStyle.Caption();
        private final boolean selected;
        private final boolean outlined;
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();

        private ToggleButton(int x, int y, int width, int height, Component message, boolean selected, Runnable action) {
            this(x, y, width, height, message, selected, false, action);
        }

        private ToggleButton(int x, int y, int width, int height, Component message, boolean selected,
                             boolean outlined, Runnable action) {
            super(x, y, width, height, message, ignored -> action.run(), Button.DEFAULT_NARRATION);
            this.selected = selected;
            this.outlined = outlined;
            setTooltip(Tooltip.create(message.copy().append(": ").append(Component.translatable(
                    selected ? "config.spark_fix.on" : "config.spark_fix.off"))));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            float hoverAmount = hoverFade.sample(isHoveredOrFocused());
            IntegrationSettingsStyle.toggle(graphics, Minecraft.getInstance().font, getMessage(), caption,
                    getX(), getY(), getWidth(), getHeight(), selected ? 1f : 0f, hoverAmount);
            if (outlined) IntegrationSettingsStyle.moduleToggleOutline(graphics,
                    getX(), getY(), getWidth(), getHeight(), hoverAmount);
        }
    }

    private static final class DisclosureButton extends Button {
        private final boolean expanded;
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();

        private DisclosureButton(int x, int y, Component message, boolean expanded, Runnable fold) {
            super(x, y, 24, 24, message, ignored -> fold.run(), Button.DEFAULT_NARRATION);
            this.expanded = expanded;
            setTooltip(Tooltip.create(message));
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            IntegrationSettingsStyle.disclosure(graphics, getX(), getY(), getWidth(), getHeight(),
                    expanded, hoverFade.sample(isHoveredOrFocused()));
        }
    }

    private record Card(int y, int height, int color, Runnable fold, Button enable,
                        IntegrationSettingsStyle.HoverFade fade, Identifier icon, String module) {}
    private record TextLine(FormattedCharSequence line, int x, int y, int color) {}
}
