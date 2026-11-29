package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** On-demand view for item texture observation snapshots/diffs/exports and low-frequency runtime metrics. */
final class DiagnosticsScreen extends Screen {
    private static final DateTimeFormatter EXPORT_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
            .withZone(ZoneId.systemDefault());

    private enum Tab { TEXTURE, PERFORMANCE }

    private final Screen parent;
    private Tab activeTab = Tab.TEXTURE;
    private boolean issuesOnly = true;
    private ItemTextureDiagnostics.Snapshot textureSnapshot;
    private RuntimeMetrics.Snapshot metricsSnapshot;
    private final List<EntryRow> rows = new ArrayList<>();
    private Component statusBanner = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private Path lastExportPath;
    private int panelLeft, panelWidth, viewportTop, viewportBottom, maxScroll, metricTicks;
    private double scroll, targetScroll;
    private long lastFrame;
    private boolean draggingScroll;
    private Button textureTabBtn, perfTabBtn, exportBtn, refreshBtn;

    DiagnosticsScreen(Screen parent) {
        super(Component.translatable("config.spark_fix.diagnostics.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearWidgets();
        rows.clear();
        draggingScroll = false;
        panelWidth = Math.min(700, Math.max(240, width - 20));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);
        int right = left + contentWidth;

        int tabY = 38;
        int tabWidth = Math.min(140, (contentWidth - 10) / 2);
        textureTabBtn = addRenderableWidget(new SettingsButton(left, tabY, tabWidth, 20,
                Component.translatable("config.spark_fix.diagnostics.texture.tab"), () -> switchTab(Tab.TEXTURE)));
        perfTabBtn = addRenderableWidget(new SettingsButton(left + tabWidth + 6, tabY, tabWidth, 20,
                Component.translatable("config.spark_fix.diagnostics.performance.tab"), () -> switchTab(Tab.PERFORMANCE)));
        textureTabBtn.active = activeTab != Tab.TEXTURE;
        perfTabBtn.active = activeTab != Tab.PERFORMANCE;

        int subBarY = tabY + 26;
        if (activeTab == Tab.TEXTURE) {
            var filterLabel = Component.translatable("config.spark_fix.diagnostics.texture.issues_only");
            int filterWidth = Math.min(contentWidth, font.width(filterLabel) + Checkbox.getBoxSize(font) + 8);
            var filter = Checkbox.builder(filterLabel, font).pos(left, subBarY).maxWidth(filterWidth)
                    .selected(issuesOnly).onValueChange((box, value) -> {
                        issuesOnly = value;
                        targetScroll = scroll = 0;
                        rebuildRows();
                    }).build();
            filter.setTooltip(Tooltip.create(Component.translatable("config.spark_fix.diagnostics.texture.scope")));
            addRenderableWidget(filter);
            viewportTop = subBarY + 24 + font.lineHeight * 2 + 6;
        } else {
            viewportTop = subBarY + font.lineHeight * 2 + 6;
        }

        viewportBottom = Math.max(viewportTop + 20, height - 46);
        int footerY = height - 32;
        int btnCount = activeTab == Tab.TEXTURE ? 3 : 2;
        int btnWidth = Math.max(1, Math.min(126, (contentWidth - (btnCount - 1) * 6) / btnCount));
        refreshBtn = addRenderableWidget(new SettingsButton(left, footerY, btnWidth, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::refreshNow));
        if (activeTab == Tab.TEXTURE) {
            exportBtn = addRenderableWidget(new SettingsButton(left + btnWidth + 6, footerY, btnWidth, 20,
                    Component.translatable("config.spark_fix.diagnostics.texture.export"), this::exportSnapshot));
        } else {
            exportBtn = null;
        }
        addRenderableWidget(new SettingsButton(right - btnWidth, footerY, btnWidth, 20,
                Component.translatable("config.spark_fix.done"), this::onClose));

        refreshNow();
    }

    @Override
    protected void repositionElements() {
        rebuildWidgets();
    }

    private void switchTab(Tab tab) {
        if (activeTab == tab) return;
        activeTab = tab;
        targetScroll = scroll = 0;
        rebuildWidgets();
    }

    private void refreshNow() {
        if (activeTab == Tab.TEXTURE) {
            textureSnapshot = ItemTextureDiagnostics.snapshot();
        } else {
            metricsSnapshot = RuntimeMetrics.snapshot();
        }
        updateStatusFromOperation();
        rebuildRows();
    }

    private void exportSnapshot() {
        BackendOperations.State op = BackendOperations.state("diagnostic.export");
        if (op.loading()) return;
        Path dir = FabricLoader.getInstance().getConfigDir().resolve("spark_fix").resolve("diagnostics");
        String base = "texture-diagnostic-" + EXPORT_TIME.format(Instant.now());
        Path target = dir.resolve(base + ".json");
        int suffix = 1;
        while (Files.exists(target)) {
            target = dir.resolve(base + "-" + (suffix++) + ".json");
        }
        final Path chosen = target;
        lastExportPath = chosen;
        updateStatusFromOperation();
        ItemTextureDiagnostics.export(chosen).whenComplete((path, failure) -> {
            if (minecraft != null) {
                minecraft.execute(() -> {
                    if (path != null) lastExportPath = path;
                    updateStatusFromOperation();
                    if (exportBtn != null) exportBtn.active = !BackendOperations.state("diagnostic.export").loading();
                });
            }
        });
        updateStatusFromOperation();
        if (exportBtn != null) exportBtn.active = false;
    }

    private void updateStatusFromOperation() {
        if (activeTab != Tab.TEXTURE) {
            statusBanner = Component.translatable("config.spark_fix.diagnostics.performance.notice");
            statusColor = IntegrationSettingsStyle.SECONDARY;
            return;
        }
        BackendOperations.State state = BackendOperations.state("diagnostic.export");
        switch (state.phase()) {
            case RUNNING -> {
                statusBanner = Component.translatable("config.spark_fix.operation.running");
                statusColor = IntegrationSettingsStyle.ACCENT;
            }
            case SUCCEEDED -> {
                String fileName = lastExportPath != null && lastExportPath.getFileName() != null
                        ? lastExportPath.getFileName().toString() : "texture-diagnostic.json";
                statusBanner = Component.translatable("config.spark_fix.diagnostics.texture.export_ok", fileName);
                statusColor = IntegrationSettingsStyle.SUCCESS;
            }
            case FAILED -> {
                statusBanner = Component.translatable("config.spark_fix.diagnostics.texture.export_failed",
                        BackendOperationText.errorText(state.errorCode()));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            }
            case CANCELLED -> {
                statusBanner = Component.translatable("config.spark_fix.operation.cancelled");
                statusColor = IntegrationSettingsStyle.WARNING;
            }
            default -> {
                statusBanner = Component.translatable("config.spark_fix.diagnostics.texture.scope");
                statusColor = IntegrationSettingsStyle.SECONDARY;
            }
        }
        if (exportBtn != null) exportBtn.active = !state.loading();
    }

    @Override
    public void tick() {
        super.tick();
        if (activeTab == Tab.PERFORMANCE && ++metricTicks >= 20) {
            metricTicks = 0;
            metricsSnapshot = RuntimeMetrics.snapshot();
            rebuildRows();
        } else if (activeTab == Tab.TEXTURE) {
            BackendOperations.State state = BackendOperations.state("diagnostic.export");
            if (exportBtn != null && exportBtn.active == state.loading()) {
                updateStatusFromOperation();
            }
        }
    }

    private void rebuildRows() {
        for (EntryRow row : rows) removeWidget(row);
        rows.clear();
        int offset = 0;
        if (activeTab == Tab.TEXTURE && textureSnapshot != null) {
            var current = textureSnapshot.current();
            long missingCount = current.items().stream()
                    .filter(item -> item.empty() || item.quadSprites().stream().anyMatch(ItemTextureDiagnostics.Sprite::missing))
                    .count();
            long changedCount = textureSnapshot.differences().stream()
                    .filter(diff -> "RESOLUTION_CHANGED".equals(diff.kind())).count();
            long notReobservedCount = textureSnapshot.differences().stream()
                    .filter(diff -> "NOT_REOBSERVED".equals(diff.kind())).count();

            offset = addRow(
                    Component.translatable("config.spark_fix.diagnostics.texture.summary_title"),
                    Component.translatable("config.spark_fix.diagnostics.texture.summary_body",
                            current.generation(), current.items().size(), missingCount, changedCount,
                            notReobservedCount, textureSnapshot.observationFailures()),
                    IntegrationSettingsStyle.TITLE, offset);

            for (var diff : textureSnapshot.differences()) {
                boolean changed = "RESOLUTION_CHANGED".equals(diff.kind());
                offset = addRow(
                        Component.literal(diff.key()),
                        Component.translatable(changed
                                ? "config.spark_fix.diagnostics.texture.diff_changed"
                                : "config.spark_fix.diagnostics.texture.diff_not_reobserved"),
                        changed ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.SECONDARY, offset);
            }

            for (var item : current.items()) {
                boolean hasMissing = item.empty() || item.quadSprites().stream().anyMatch(ItemTextureDiagnostics.Sprite::missing);
                if (issuesOnly && !hasMissing) continue;
                StringBuilder detail = new StringBuilder();
                detail.append("context=").append(item.context())
                        .append(" · layers=").append(item.layers())
                        .append(" · sprites=").append(item.quadSprites().size());
                if (item.truncated()) detail.append(" [truncated]");
                if (item.definition() != null && item.definition().selectedPack() != null) {
                    detail.append("\npack: ").append(item.definition().selectedPack());
                }
                if (hasMissing) {
                    detail.append("\n").append(Component.translatable("config.spark_fix.diagnostics.texture.missing_hint").getString());
                }
                offset = addRow(
                        Component.literal(item.item() + (item.model() != null ? " [" + item.model() + "]" : "")),
                        Component.literal(detail.toString()),
                        hasMissing ? IntegrationSettingsStyle.CONTROL_ERROR : IntegrationSettingsStyle.MUTED, offset);
            }
        } else if (activeTab == Tab.PERFORMANCE && metricsSnapshot != null) {
            if (metricsSnapshot.gauges().isEmpty() && metricsSnapshot.timings().isEmpty()) {
                offset = addRow(
                        Component.translatable("config.spark_fix.diagnostics.performance.empty_title"),
                        Component.translatable("config.spark_fix.diagnostics.performance.empty_body"),
                        IntegrationSettingsStyle.SECONDARY, offset);
            } else {
                for (Map.Entry<String, Long> gauge : metricsSnapshot.gauges().entrySet()) {
                    offset = addRow(
                            BackendOperationText.metricLabel(gauge.getKey()),
                            Component.translatable("config.spark_fix.diagnostics.performance.gauge_value", gauge.getValue()),
                            IntegrationSettingsStyle.TITLE, offset);
                }
                for (Map.Entry<String, RuntimeMetrics.Timing> entry : metricsSnapshot.timings().entrySet()) {
                    RuntimeMetrics.Timing t = entry.getValue();
                    offset = addRow(
                            BackendOperationText.metricLabel(entry.getKey()),
                            Component.translatable("config.spark_fix.diagnostics.performance.timing_value",
                                    t.count(), t.failures(),
                                    String.format(Locale.ROOT, "%.2f", t.averageMillis()),
                                    String.format(Locale.ROOT, "%.2f", t.maximumMillis()),
                                    String.format(Locale.ROOT, "%.2f", t.lastMillis())),
                            t.failures() > 0 ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.MUTED, offset);
                }
            }
        }

        maxScroll = Math.max(0, offset - 6 - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        positionRows();
    }

    private int addRow(Component heading, Component body, int titleColor, int offset) {
        EntryRow row = new EntryRow(heading, body, titleColor, offset);
        rows.add(row);
        addWidget(row);
        return offset + row.getHeight() + 6;
    }

    private boolean inViewport(double x, double y) {
        return x >= panelLeft + 10 && x < panelLeft + panelWidth - 10 && y >= viewportTop && y < viewportBottom;
    }

    private void positionRows() {
        for (EntryRow row : rows) row.setY(viewportTop + row.offset - (int) Math.round(scroll));
    }

    private void animateScroll() {
        long now = System.nanoTime();
        double elapsed = lastFrame == 0 ? 1.0 / 60 : Math.min(0.1, (now - lastFrame) / 1_000_000_000.0);
        lastFrame = now;
        scroll += (targetScroll - scroll) * (1 - Math.exp(-elapsed * 18));
        if (Math.abs(targetScroll - scroll) < 0.1) scroll = targetScroll;
        positionRows();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!inViewport(x, y)) return super.mouseScrolled(x, y, horizontal, vertical);
        targetScroll = Math.clamp(targetScroll - vertical * 30 * SparkFixConfig.scrollSensitivity(), 0, maxScroll);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (maxScroll > 0 && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && event.x() >= panelLeft + panelWidth - 13 && event.x() < panelLeft + panelWidth - 5
                && event.y() >= viewportTop && event.y() < viewportBottom) {
            draggingScroll = true;
            moveScrollbar(event.y());
            return true;
        }
        return super.mouseClicked(event, doubled);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingScroll && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) { moveScrollbar(event.y()); return true; }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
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

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        animateScroll();
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 10, panelWidth, height - 20);
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 14, 20, panelWidth - 28);
        int statusY = activeTab == Tab.TEXTURE ? 90 : 66;
        graphics.textWithWordWrap(font, statusBanner, panelLeft + 14, statusY,
                Math.max(1, panelWidth - 28), statusColor);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.enableScissor(panelLeft + 10, viewportTop, panelLeft + panelWidth - 14, viewportBottom);
        for (EntryRow row : rows) {
            if (row.getBottom() > viewportTop && row.getY() < viewportBottom) {
                row.extractRenderState(graphics, mouseX, mouseY, partialTick);
            }
        }
        graphics.disableScissor();
        if (maxScroll > 0) {
            int x = panelLeft + panelWidth - 10, thumb = thumbHeight();
            int y = viewportTop + (int) Math.round(scroll / maxScroll * (viewportBottom - viewportTop - thumb));
            graphics.fill(x, viewportTop, x + 2, viewportBottom, 0x30FFFFFF);
            IntegrationSettingsStyle.roundedRect(graphics, x - 1, y, 4, thumb, 4, 0xBFFFFFFF);
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(parent);
    }

    private final class EntryRow extends Button {
        private final int offset;
        private final int titleColor;
        private final List<FormattedCharSequence> headingLines, bodyLines;

        EntryRow(Component heading, Component body, int titleColor, int offset) {
            super(panelLeft + 14, 0, Math.max(1, panelWidth - 38), 20, heading, ignored -> { }, DEFAULT_NARRATION);
            this.offset = offset;
            this.titleColor = titleColor;
            int textWidth = Math.max(1, getWidth() - 18);
            this.headingLines = font.split(heading, textWidth);
            this.bodyLines = font.split(body, textWidth);
            setHeight(16 + (headingLines.size() + bodyLines.size()) * font.lineHeight);
        }

        @Override
        public boolean isMouseOver(double x, double y) {
            return inViewport(x, y) && super.isMouseOver(x, y);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 8,
                    IntegrationSettingsStyle.PATCH_ROW);
            int y = getY() + 7;
            for (var line : headingLines) {
                graphics.text(font, line, getX() + 9, y, titleColor, false);
                y += font.lineHeight;
            }
            y += 2;
            for (var line : bodyLines) {
                graphics.text(font, line, getX() + 9, y, IntegrationSettingsStyle.SECONDARY, false);
                y += font.lineHeight;
            }
        }
    }
}
