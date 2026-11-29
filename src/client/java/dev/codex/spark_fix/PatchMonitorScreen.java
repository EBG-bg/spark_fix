package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A small live view of patch loading, rather than a switchboard for the repairs. */
final class PatchMonitorScreen extends Screen {
    private final Screen parent;
    private final List<PatchRow> rows = new ArrayList<>();
    private List<PatchMonitor.Report> reports = List.of();
    private String query = "";
    private boolean attentionOnly;
    private Component count = Component.empty();
    private Component emptyMessage = Component.empty();
    private int panelLeft, panelWidth, viewportTop, viewportBottom, maxScroll, refreshTicks, copiedTicks;
    private double scroll, targetScroll;
    private long lastFrame;
    private boolean draggingScroll;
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
        clearWidgets();
        rows.clear();
        draggingScroll = false;
        panelWidth = Math.min(680, Math.max(1, width - 20));
        panelLeft = (width - panelWidth) / 2;
        int contentWidth = Math.max(1, panelWidth - 28);
        int left = panelLeft + 14;
        int right = left + contentWidth;
        int searchY = Math.max(59, 36 + font.split(text("subtitle"), contentWidth).size() * font.lineHeight + 7);
        var filterLabel = text("filter_attention");
        int filterWidth = Math.min(contentWidth / 2, font.width(filterLabel) + Checkbox.getBoxSize(font) + 4);
        int searchWidth = Math.max(1, contentWidth - filterWidth - 8);
        search = addRenderableWidget(new SettingsSearchBox(font, left, searchY, searchWidth, 20,
                text("search"), text("search_hint")));
        search.setMaxLength(128);
        search.setTooltip(Tooltip.create(text("search")));
        search.setValue(query);
        search.setResponder(value -> { query = value; resetRows(); });
        var filter = Checkbox.builder(filterLabel, font).pos(right - filterWidth, searchY + 1).maxWidth(filterWidth)
                .selected(attentionOnly).onValueChange((box, value) -> {
                    boolean previous = attentionOnly;
                    attentionOnly = value;
                    SparkFixConfig.setPatchMonitorAttentionOnly(value);
                    if (!SettingsSaveFeedback.saveNow()) {
                        SparkFixConfig.setPatchMonitorAttentionOnly(previous);
                        attentionOnly = previous;
                        resetRows();
                        if (minecraft != null) minecraft.execute(this::rebuildWidgets);
                        else rebuildWidgets();
                        return;
                    }
                    resetRows();
                }).build();
        filter.setTooltip(Tooltip.create(text("filter_help")));
        addRenderableWidget(filter);
        viewportTop = searchY + 28 + font.lineHeight + 5;
        viewportBottom = Math.max(viewportTop + 1, height - 44);
        int footerY = height - 32;
        int footerWidth = Math.max(1, Math.min(120, (contentWidth - 18) / 4));
        addRenderableWidget(new SettingsButton(left, footerY, footerWidth, 20, text("refresh"), this::refresh));
        copy = addRenderableWidget(new SettingsButton(left + footerWidth + 6, footerY, footerWidth, 20,
                text(copiedTicks > 0 ? "copied" : "copy"), this::copyDiagnostic));
        copy.setTooltip(Tooltip.create(text("copy_help")));
        addRenderableWidget(new SettingsButton(left + (footerWidth + 6) * 2, footerY, footerWidth, 20,
                Component.translatable("config.spark_fix.diagnostics.open"),
                () -> minecraft.setScreenAndShow(new DiagnosticsScreen(this))));
        addRenderableWidget(new SettingsButton(right - footerWidth, footerY, footerWidth, 20,
                Component.translatable("config.spark_fix.done"), this::onClose));
        refresh();
    }

    @Override protected void repositionElements() { rebuildWidgets(); }

    private void refresh() { reports = PatchMonitor.snapshot(); rebuildRows(); }

    private void resetRows() {
        targetScroll = scroll = 0;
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
        if (copiedTicks > 0 && --copiedTicks == 0) copy.setMessage(text("copy"));
        if (++refreshTicks >= 20) {
            refreshTicks = 0;
            List<PatchMonitor.Report> latest = PatchMonitor.snapshot();
            if (!latest.equals(reports)) { reports = latest; rebuildRows(); }
        }
    }

    private void rebuildRows() {
        String focusedId = getFocused() instanceof PatchRow row ? row.report.patch().id() : null;
        for (PatchRow row : rows) removeWidget(row);
        rows.clear();
        String[] terms = query.strip().toLowerCase(Locale.ROOT).split("\\s+");
        int offset = 0;
        int attention = 0;
        for (PatchMonitor.Report report : reports) {
            if (report.state().needsAttention()) attention++;
            else if (attentionOnly) continue;
            String text = (Component.translatable(report.patch().titleKey()).getString() + " "
                    + Component.translatable(report.patch().descriptionKey()).getString() + " "
                    + Component.translatable(report.state().key()).getString() + " " + report.target()).toLowerCase(Locale.ROOT);
            boolean matches = true;
            for (String term : terms) if (!text.contains(term)) { matches = false; break; }
            if (!matches) continue;
            PatchRow row = new PatchRow(report, offset);
            rows.add(row);
            addWidget(row);
            if (report.patch().id().equals(focusedId)) setFocused(row);
            offset += row.getHeight() + 6;
        }
        if (focusedId != null && rows.stream().noneMatch(row -> row.report.patch().id().equals(focusedId))) setFocused(search);
        count = text("count", rows.size(), reports.size(), attention);
        emptyMessage = text(attentionOnly && attention == 0 ? "empty_attention" : "empty");
        maxScroll = Math.max(0, offset - 6 - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        positionRows();
    }

    private boolean inViewport(double x, double y) {
        return x >= panelLeft + 10 && x < panelLeft + panelWidth - 10 && y >= viewportTop && y < viewportBottom;
    }
    private void positionRows() {
        for (PatchRow row : rows) row.setY(viewportTop + row.offset - (int) Math.round(scroll));
    }
    private void animateScroll() {
        long now = System.nanoTime();
        double elapsed = lastFrame == 0 ? 1.0 / 60 : Math.min(0.1, (now - lastFrame) / 1_000_000_000.0);
        lastFrame = now;
        scroll += (targetScroll - scroll) * (1 - Math.exp(-elapsed * 18));
        if (Math.abs(targetScroll - scroll) < 0.1) scroll = targetScroll;
        positionRows();
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!inViewport(x, y)) return super.mouseScrolled(x, y, horizontal, vertical);
        targetScroll = Math.clamp(targetScroll - vertical * 30 * SparkFixConfig.scrollSensitivity(), 0, maxScroll);
        return true;
    }
    @Override public boolean keyPressed(KeyEvent event) {
        boolean handled = super.keyPressed(event);
        if (handled && getFocused() instanceof PatchRow row) {
            int viewport = viewportBottom - viewportTop;
            if (row.offset < targetScroll) targetScroll = row.offset;
            else if (row.offset + row.getHeight() > targetScroll + viewport) targetScroll = row.offset + row.getHeight() - viewport;
            targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        }
        return handled;
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (maxScroll > 0 && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && event.x() >= panelLeft + panelWidth - 13 && event.x() < panelLeft + panelWidth - 5
                && event.y() >= viewportTop && event.y() < viewportBottom) {
            draggingScroll = true;
            moveScrollbar(event.y());
            return true;
        }
        return super.mouseClicked(event, doubled);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingScroll && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) { moveScrollbar(event.y()); return true; }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingScroll && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) { draggingScroll = false; return true; }
        return super.mouseReleased(event);
    }
    private int thumbHeight() {
        int viewport = viewportBottom - viewportTop;
        return Math.min(viewport, Math.max(18, (int) Math.round(viewport * (double) viewport / (viewport + maxScroll))));
    }
    private void moveScrollbar(double y) {
        int thumb = thumbHeight();
        targetScroll = Math.clamp((y - viewportTop - thumb / 2.0) / Math.max(1, viewportBottom - viewportTop - thumb) * maxScroll, 0, maxScroll);
        scroll = targetScroll;
        positionRows();
    }
    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        animateScroll();
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 10, panelWidth, height - 20);
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 14, 20, panelWidth - 28);
        graphics.textWithWordWrap(font, text("subtitle"), panelLeft + 14, 36,
                Math.max(1, panelWidth - 28), IntegrationSettingsStyle.SECONDARY);
        graphics.text(font, IntegrationSettingsStyle.fit(font, count.getString(), panelWidth - 28),
                panelLeft + 14, viewportTop - font.lineHeight - 5, IntegrationSettingsStyle.SECONDARY, false);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.enableScissor(panelLeft + 10, viewportTop, panelLeft + panelWidth - 14, viewportBottom);
        if (rows.isEmpty()) graphics.centeredText(font, IntegrationSettingsStyle.fit(font, emptyMessage.getString(), panelWidth - 28),
                width / 2, viewportTop + 16, IntegrationSettingsStyle.MUTED);
        for (PatchRow row : rows) if (row.getBottom() > viewportTop && row.getY() < viewportBottom) row.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.disableScissor();
        if (maxScroll > 0) {
            int x = panelLeft + panelWidth - 10, thumb = thumbHeight();
            int y = viewportTop + (int) Math.round(scroll / maxScroll * (viewportBottom - viewportTop - thumb));
            graphics.fill(x, viewportTop, x + 2, viewportBottom, 0x30FFFFFF);
            IntegrationSettingsStyle.roundedRect(graphics, x - 1, y, 4, thumb, 4, 0xBFFFFFFF);
        }
    }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    private final class PatchRow extends Button {
        private final PatchMonitor.Report report;
        private final int offset;
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();
        private final List<net.minecraft.util.FormattedCharSequence> heading, description, detail;
        private final Component state;
        private final int badgeWidth;
        private final boolean badgeBelow;

        PatchRow(PatchMonitor.Report report, int offset) {
            super(panelLeft + 14, 0, Math.max(1, panelWidth - 38), 20,
                    Component.translatable(report.patch().titleKey()).append(" · ").append(Component.translatable(report.state().key())), ignored -> { }, DEFAULT_NARRATION);
            this.report = report;
            this.offset = offset;
            int textWidth = Math.max(1, getWidth() - 18);
            state = Component.translatable(report.state().key());
            badgeWidth = Math.min(textWidth, font.width(state) + 8);
            int headingWidth = textWidth - badgeWidth - 10;
            badgeBelow = headingWidth < 96;
            heading = font.split(Component.translatable(report.patch().titleKey()), badgeBelow ? textWidth : headingWidth);
            description = font.split(Component.translatable(report.patch().descriptionKey()), textWidth);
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
            for (var line : description) { graphics.text(font, line, getX() + 9, y, IntegrationSettingsStyle.MUTED); y += font.lineHeight; }
            y += 2;
            for (var line : detail) { graphics.text(font, line, getX() + 9, y, IntegrationSettingsStyle.SECONDARY); y += font.lineHeight; }
        }

        private void drawBadge(GuiGraphicsExtractor graphics, int x, int y) {
            int color = report.state().color;
            IntegrationSettingsStyle.roundedRect(graphics, x, y - 2, badgeWidth, font.lineHeight + 4,
                    4, (color & 0xFFFFFF) | 0x24000000);
            graphics.text(font, IntegrationSettingsStyle.fit(font, state.getString(), badgeWidth - 8), x + 4, y, color, false);
        }
    }
}
