// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Live view of installed patches and their load diagnostics. */
final class PatchMonitorScreen extends SettingsListScreen {
    private final Screen parent;
    private final List<PatchRow> rows = new ArrayList<>();
    private List<PatchMonitor.Report> reports = List.of();
    private String query = "";
    private boolean attentionOnly;
    private String count;
    private Component copyLabel;
    private List<net.minecraft.util.FormattedCharSequence> subtitle;
    private final List<PatchRow> catalog = new ArrayList<>();
    private Component emptyMessage = Component.empty();
    private int hookRevision, copiedTicks;
    private EditBox search;
    private Button copy;

    private static Component text(String key, Object... args) {
        return Component.translatable("gui.spark_fix.patch_monitor." + key, args);
    }

    PatchMonitorScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
        this.attentionOnly = SparkFixConfig.patchMonitorAttentionOnly();
    }

    @Override protected void init() {
        rows.clear();
        panelWidth = Math.min(680, Math.max(1, width - 20));
        panelLeft = (width - panelWidth) / 2;
        int contentWidth = Math.max(1, panelWidth - 28);
        int left = panelLeft + 14;
        int right = left + contentWidth;
        subtitle = font.split(text("subtitle"), contentWidth);
        int searchY = 36 + subtitle.size() * font.lineHeight + 7;
        var filterLabel = text("filter_attention");
        int filterWidth = Math.min(contentWidth / 2, font.width(filterLabel) + 22);
        int searchWidth = Math.max(1, contentWidth - filterWidth - 8);
        search = addRenderableWidget(new SettingsSearchBox(font, left, searchY, searchWidth, 20,
                text("search"), text("search_hint")));
        search.setMaxLength(128);
        search.setTooltip(Tooltip.create(text("search")));
        search.setValue(query);
        search.setResponder(value -> { query = value; resetRows(); });
        var filter = SettingsToggleButton.checkbox(right - filterWidth, searchY, filterWidth, filterLabel,
                () -> attentionOnly, this::toggleAttention);
        filter.setTooltip(Tooltip.create(text("filter_help")));
        addRenderableWidget(filter);
        viewportTop = searchY + 26 + font.lineHeight + 6;
        viewportBottom = Math.max(viewportTop + 1, height - 44);
        int footerY = height - 32;
        int footerWidth = Math.max(1, Math.min(120, (contentWidth - 18) / 4));
        addRenderableWidget(new SettingsButton(left, footerY, footerWidth, 20, text("refresh"), this::refresh));
        copyLabel = text(font.width(text("copy")) <= footerWidth - 10 ? "copy" : "copy_short");
        copy = addRenderableWidget(new SettingsButton(left + footerWidth + 6, footerY, footerWidth, 20,
                copiedTicks > 0 ? text("copied") : copyLabel, this::copyDiagnostic));
        copy.setTooltip(Tooltip.create(text("copy_help")));
        var diagnostic = Component.translatable("config.spark_fix.diagnostics.open");
        var metrics = addRenderableWidget(new SettingsButton(left + (footerWidth + 6) * 2, footerY, footerWidth, 20,
                font.width(diagnostic) <= footerWidth - 10 ? diagnostic : text("diagnostics_short"),
                () -> minecraft.setScreenAndShow(new DiagnosticsScreen(this))));
        metrics.setTooltip(Tooltip.create(diagnostic));
        addRenderableWidget(new SettingsButton(right - footerWidth, footerY, footerWidth, 20,
                Component.translatable("config.spark_fix.done"), this::onClose).primary());
        refresh();
    }

    private void toggleAttention() {
        SparkFixConfig.setPatchMonitorAttentionOnly(!attentionOnly);
        if (SettingsSaveFeedback.saveNow()) {
            attentionOnly = !attentionOnly;
            resetRows();
        } else {
            SparkFixConfig.setPatchMonitorAttentionOnly(attentionOnly);
        }
    }

    private void refresh() {
        // Capture the version first so a class loaded during snapshot() is picked up next tick.
        hookRevision = PatchHooks.revision();
        reports = PatchMonitor.snapshot();
        catalog.clear();
        for (var report : reports) catalog.add(new PatchRow(report));
        rebuildRows();
    }

    private void resetRows() {
        resetScroll();
        rebuildRows();
    }

    private void copyDiagnostic() {
        refresh();
        minecraft.keyboardHandler.setClipboard(PatchMonitor.diagnostic(reports));
        copy.setMessage(text("copied"));
        copiedTicks = 40;
    }

    @Override public void tick() {
        super.tick();
        if (copiedTicks > 0 && --copiedTicks == 0) copy.setMessage(copyLabel);
        if (hookRevision != PatchHooks.revision()) refresh();
    }

    private void rebuildRows() {
        String focusedId = getFocused() instanceof PatchRow row ? row.report.patch().id() : null;
        for (PatchRow row : rows) removeWidget(row);
        rows.clear();
        String[] terms = query.isBlank() ? new String[0] : query.strip().toLowerCase(Locale.ROOT).split("\\s+");
        int offset = 0;
        int attention = 0;
        for (PatchRow row : catalog) {
            var report = row.report;
            boolean flagged = report.state().needsAttention();
            if (attentionOnly && !flagged) continue;
            String text = row.searchText;
            boolean matches = true;
            for (String term : terms) if (!text.contains(term)) { matches = false; break; }
            if (!matches) continue;
            if (flagged) attention++;
            row.offset = offset;
            rows.add(row);
            addWidget(row);
            if (report.patch().id().equals(focusedId)) setFocused(row);
            offset += row.getHeight() + 6;
        }
        if (focusedId != null && getFocused() == null) setFocused(search);
        count = IntegrationSettingsStyle.fit(font, text("count", rows.size(), reports.size(), attention).getString(), panelWidth - 28);
        emptyMessage = text(attentionOnly && terms.length == 0 ? "empty_attention" : "empty");
        layoutRows(offset - 6);
    }

    @Override protected void positionRows(int offset) {
        for (PatchRow row : rows) row.setY(viewportTop + row.offset - offset);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        boolean handled = super.keyPressed(event);
        if (handled && getFocused() instanceof PatchRow row) reveal(row.offset, row.getHeight());
        return handled;
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 10, panelWidth, height - 20);
        IntegrationSettingsStyle.heading(graphics, font, title, panelLeft + 14, 20,
                panelWidth - 28, IntegrationSettingsStyle.Glyph.PULSE);
        int y = 36;
        for (var line : subtitle) {
            graphics.text(font, line, panelLeft + 14, y, IntegrationSettingsStyle.SECONDARY, false);
            y += font.lineHeight;
        }
        graphics.fill(panelLeft + 14, height - 39, panelLeft + panelWidth - 14, height - 38, IntegrationSettingsStyle.DIVIDER);
        graphics.text(font, count,
                panelLeft + 14, viewportTop - font.lineHeight - 5, IntegrationSettingsStyle.SECONDARY, false);
    }
    @Override protected void extractRows(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (rows.isEmpty()) graphics.centeredText(font, IntegrationSettingsStyle.fit(font, emptyMessage.getString(), panelWidth - 28),
                width / 2, viewportTop + 16, IntegrationSettingsStyle.MUTED);
        for (PatchRow row : rows) if (row.getBottom() > viewportTop && row.getY() < viewportBottom) row.extractRenderState(graphics, mouseX, mouseY, partialTick);
    }

    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    private final class PatchRow extends Button {
        private final PatchMonitor.Report report;
        private int offset;
        private final String searchText;
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();
        private final List<net.minecraft.util.FormattedCharSequence> heading, description, detail;
        private final String stateLabel;
        private final int badgeWidth;
        private final boolean badgeBelow;

        PatchRow(PatchMonitor.Report report) {
            super(panelLeft + 14, 0, Math.max(1, panelWidth - 38), 20,
                    Component.translatable(report.patch().titleKey()).append(" · ").append(Component.translatable(report.state().key())), ignored -> { }, DEFAULT_NARRATION);
            this.report = report;
            var title = Component.translatable(report.patch().titleKey());
            var body = Component.translatable(report.patch().descriptionKey());
            int textWidth = Math.max(1, getWidth() - 18);
            var state = Component.translatable(report.state().key());
            searchText = (title.getString() + " " + body.getString() + " " + state.getString() + " "
                    + report.target()).toLowerCase(Locale.ROOT);
            badgeWidth = Math.min(textWidth, font.width(state) + 8);
            stateLabel = IntegrationSettingsStyle.fit(font, state.getString(), badgeWidth - 8);
            int headingWidth = textWidth - badgeWidth - 10;
            badgeBelow = headingWidth < 96;
            heading = font.split(title, badgeBelow ? textWidth : headingWidth);
            description = font.split(body, textWidth);
            var details = Component.literal(report.target());
            if (report.expected() > 0) details.append(" · ").append(Component.translatable("gui.spark_fix.patch_monitor.hooks", report.found(), report.expected()));
            detail = font.split(details, textWidth);
            setHeight(21 + (heading.size() + description.size() + detail.size()) * font.lineHeight
                    + (badgeBelow ? font.lineHeight + 5 : 0));
            setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.patch_monitor.detail." + report.state().name().toLowerCase(Locale.ROOT))));
        }
        @Override public boolean isMouseOver(double x, double y) { return inViewport(x, y) && super.isMouseOver(x, y); }
        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            float hover = hoverFade.sample(isHoveredOrFocused());
            IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 8,
                    IntegrationSettingsStyle.blend(IntegrationSettingsStyle.PATCH_ROW,
                            IntegrationSettingsStyle.PATCH_ROW_HOVER, hover));
            int y = getY() + 8;
            if (!badgeBelow) drawBadge(graphics, getRight() - badgeWidth - 9, y);
            for (var line : heading) { graphics.text(font, line, getX() + 9, y, IntegrationSettingsStyle.TITLE, false); y += font.lineHeight; }
            y += 3;
            if (badgeBelow) {
                drawBadge(graphics, getX() + 9, y);
                y += font.lineHeight + 5;
            }
            for (var line : description) { graphics.text(font, line, getX() + 9, y, IntegrationSettingsStyle.MUTED, false); y += font.lineHeight; }
            y += 2;
            for (var line : detail) { graphics.text(font, line, getX() + 9, y, IntegrationSettingsStyle.SECONDARY, false); y += font.lineHeight; }
        }

        private void drawBadge(GuiGraphicsExtractor graphics, int x, int y) {
            int color = switch (report.state()) {
                case LOADED, READY -> IntegrationSettingsStyle.SUCCESS;
                case WAITING -> IntegrationSettingsStyle.ACCENT_INK;
                case PARTIAL, UNSUPPORTED -> IntegrationSettingsStyle.WARNING;
                case UNMATCHED -> IntegrationSettingsStyle.CONTROL_ERROR;
                case ABSENT, DISABLED, SKIPPED -> IntegrationSettingsStyle.SECONDARY;
            };
            IntegrationSettingsStyle.roundedRect(graphics, x, y - 2, badgeWidth, font.lineHeight + 4,
                    4, IntegrationSettingsStyle.light() ? (color & 0xFFFFFF) | 0x19000000 : 0x52121F38);
            graphics.text(font, stateLabel, x + 4, y, color, false);
        }
    }
}
