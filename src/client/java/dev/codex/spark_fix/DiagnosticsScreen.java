// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** On-demand view for item texture observation snapshots/diffs/exports and low-frequency runtime metrics. */
final class DiagnosticsScreen extends SettingsListScreen {
    private static final DateTimeFormatter EXPORT_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
            .withZone(ZoneId.systemDefault());

    private enum Tab { TEXTURE, FAULTS, PERFORMANCE }

    private final Screen parent;
    private Tab activeTab = Tab.TEXTURE;
    private boolean issuesOnly = true;
    private ItemTextureDiagnostics.Snapshot textureSnapshot;
    private List<TextureFaultJournal.Fault> faultEntries = List.of();
    private RuntimeMetrics.Snapshot metricsSnapshot;
    private PerformanceRecording.Report recording;
    private Button recordBtn, clearBtn;
    private EntryRow chartRow, peakRow;
    private final Map<String, EntryRow> gauges = new LinkedHashMap<>(), timings = new LinkedHashMap<>();
    private DiagnosticEntries entries;
    private int currentOffset, bannerY, titleY;
    private FormattedCharSequence titleLine;
    private FrameChart chart;
    private boolean recordingActive;
    private final List<EntryRow> rows = new ArrayList<>();
    private Component statusBanner = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private Path lastExportPath;
    private Path lastFaultExportPath;
    private int metricTicks, rowsHeight;
    private Button exportBtn, retrySaveBtn;
    private BackendOperations.State lastLoad, lastSave, lastExport;
    private final IntegrationSettingsStyle.Caption banner = new IntegrationSettingsStyle.Caption();

    DiagnosticsScreen(Screen parent) {
        super(Component.translatable("config.spark_fix.diagnostics.title"));
        this.parent = parent;
    }

    static DiagnosticsScreen performance(Screen parent) {
        var screen = new DiagnosticsScreen(parent);
        screen.activeTab = Tab.PERFORMANCE;
        return screen;
    }

    private static Component performanceText(String key, Object... values) {
        return Component.translatable("config.spark_fix.diagnostics.performance." + key, values);
    }

    private static String millis(double value) { return String.format(Locale.ROOT, "%.2f", value); }

    @Override
    protected void init() {
        rows.clear();
        entries = null;
        chartRow = peakRow = null;
        chart = null;
        gauges.clear();
        timings.clear();
        metricsSnapshot = null;
        textureSnapshot = null;
        faultEntries = List.of();
        rowsHeight = 0;
        panelWidth = Math.min(700, Math.max(240, width - 20));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);
        int right = left + contentWidth;

        int room = contentWidth - font.width(title) - 36;
        boolean inline = room >= 294;
        int tabY = inline ? 18 : 38;
        int tabWidth = Math.min(136, ((inline ? room : contentWidth) - 12) / 3);
        int tabX = inline ? right - 3 * tabWidth - 12 : left;
        titleY = inline ? 24 : 20;
        titleLine = IntegrationSettingsStyle.visual(IntegrationSettingsStyle.fit(font, title.getString(), contentWidth - 21));
        tab(Tab.TEXTURE, tabX, tabY, tabWidth, "config.spark_fix.diagnostics.texture.tab");
        tab(Tab.FAULTS, tabX + tabWidth + 6, tabY, tabWidth, "gui.spark_fix.diagnostics.fault_tab");
        tab(Tab.PERFORMANCE, tabX + 2 * (tabWidth + 6), tabY, tabWidth, "config.spark_fix.diagnostics.performance.tab");
        bannerY = tabY + (activeTab == Tab.TEXTURE ? 52 : 28);

        int subBarY = tabY + 26;
        if (activeTab == Tab.TEXTURE) {
            var filterLabel = Component.translatable("config.spark_fix.diagnostics.texture.issues_only");
            int filterWidth = Math.min(contentWidth, font.width(filterLabel) + 22);
            var filter = SettingsToggleButton.checkbox(left, subBarY, filterWidth, filterLabel, () -> issuesOnly, () -> {
                issuesOnly = !issuesOnly;
                resetScroll();
                rebuildObservations(false);
            });
            if (panelWidth < 480) filter.setTooltip(Tooltip.create(Component.translatable("config.spark_fix.diagnostics.texture.scope")));
            addRenderableWidget(filter);
        }

        viewportBottom = height - 46;
        int footerY = height - 32;
        int btnCount = activeTab == Tab.FAULTS ? 4 : activeTab == Tab.TEXTURE ? 3 : 5;
        int btnWidth = Math.max(1, Math.min(120, (contentWidth - (btnCount - 1) * 6) / btnCount));
        int refreshX = activeTab == Tab.PERFORMANCE ? left + (btnWidth + 6) * 3 : left;
        addRenderableWidget(new SettingsButton(refreshX, footerY, btnWidth, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::refreshNow));
        if (activeTab == Tab.TEXTURE) {
            exportBtn = addRenderableWidget(new SettingsButton(left + btnWidth + 6, footerY, btnWidth, 20,
                    Component.translatable("config.spark_fix.diagnostics.texture.export"), this::export));
            retrySaveBtn = null;
        } else if (activeTab == Tab.FAULTS) {
            exportBtn = addRenderableWidget(new SettingsButton(left + btnWidth + 6, footerY, btnWidth, 20,
                    btnWidth < 100 ? performanceText("export") : Component.translatable("gui.spark_fix.diagnostics.fault_export"), this::export));
            exportBtn.setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.diagnostics.fault_export")));
            retrySaveBtn = addRenderableWidget(new SettingsButton(left + (btnWidth + 6) * 2, footerY, btnWidth, 20,
                    Component.translatable("gui.spark_fix.diagnostics.fault_retry_save"), this::retryFaultSave));
        } else {
            recordBtn = addRenderableWidget(new SettingsButton(left, footerY, btnWidth, 20,
                    performanceText("record"), this::toggleRecording).primary());
            exportBtn = addRenderableWidget(new SettingsButton(left + btnWidth + 6, footerY, btnWidth, 20,
                    performanceText("export"), this::exportRecording));
            clearBtn = addRenderableWidget(new SettingsButton(left + (btnWidth + 6) * 2, footerY, btnWidth, 20,
                    performanceText("clear"), () -> {
                        RuntimeMetrics.clearRecording();
                        resetScroll();
                        refreshNow();
                    }));
            retrySaveBtn = null;
        }
        var done = new SettingsButton(right - btnWidth, footerY, btnWidth, 20,
                Component.translatable("config.spark_fix.done"), this::onClose);
        addRenderableWidget(activeTab == Tab.PERFORMANCE ? done : done.primary());

        refreshNow();
    }

    private void tab(Tab value, int x, int y, int width, String label) {
        var full = Component.translatable(label);
        var title = font.width(full) <= width - 10 ? full : Component.translatable(label + "_short");
        var button = addRenderableWidget(new SettingsButton(x, y, width, 20, title, () -> switchTab(value)));
        button.setSelectedTab(value == activeTab);
        button.setTooltip(Tooltip.create(full));
    }

    private void switchTab(Tab tab) {
        if (activeTab == tab) return;
        activeTab = tab;
        resetScroll();
        rebuildWidgets();
    }

    private void refreshNow() {
        if (activeTab == Tab.PERFORMANCE) {
            var report = RuntimeMetrics.report();
            var next = RuntimeMetrics.snapshot();
            boolean active = RuntimeMetrics.recording();
            boolean changed = metricsSnapshot == null || recording != report || recordingActive != active;
            recording = report;
            recordingActive = active;
            if (changed || lastExport != BackendOperations.state(RuntimeMetrics.EXPORT)) updateStatusFromOperation();
            if (changed || !next.equals(metricsSnapshot)) updateMetrics(next);
            return;
        }
        updateStatusFromOperation();
        if (activeTab == Tab.TEXTURE) {
            var next = ItemTextureDiagnostics.snapshot();
            if (textureSnapshot != null && next.current().generation() == textureSnapshot.current().generation()
                    && next.observationFailures() == textureSnapshot.observationFailures()
                    && next.current().items().equals(textureSnapshot.current().items())
                    && next.differences().equals(textureSnapshot.differences())) return;
            textureSnapshot = next;
        } else {
            var next = TextureFaultJournal.faults();
            if (!next.isEmpty() && next.equals(faultEntries)) return;
            faultEntries = next;
        }
        rebuildObservations(true);
    }

    private void toggleRecording() {
        if (RuntimeMetrics.recording()) RuntimeMetrics.stopRecording();
        else RuntimeMetrics.startRecording();
        metricTicks = 0;
        resetScroll();
        refreshNow();
    }

    private void exportRecording() {
        Path directory = FabricLoader.getInstance().getConfigDir().resolve("spark_fix/diagnostics");
        RuntimeMetrics.export(directory, "performance-" + EXPORT_TIME.format(Instant.now()));
        updateStatusFromOperation();
    }

    private void export() {
        boolean faults = activeTab == Tab.FAULTS;
        if (BackendOperations.state(faults ? "diagnostic.faults.export" : "diagnostic.export").loading()) return;
        Path dir = FabricLoader.getInstance().getConfigDir().resolve("spark_fix").resolve("diagnostics");
        String base = (faults ? "item-texture-faults-" : "texture-diagnostic-") + EXPORT_TIME.format(Instant.now());
        Path target = dir.resolve(base + ".json");
        int suffix = 1;
        while (Files.exists(target)) target = dir.resolve(base + "-" + suffix++ + ".json");
        if (faults) {
            lastFaultExportPath = target;
            TextureFaultJournal.export(target);
        } else {
            lastExportPath = target;
            ItemTextureDiagnostics.export(target);
        }
        updateStatusFromOperation();
    }

    private void retryFaultSave() {
        if (BackendOperations.state("diagnostic.faults.save").loading()) return;
        TextureFaultJournal.retrySave().whenCompleteAsync((path, failure) -> {
            if (minecraft.gui.screen() == this && activeTab == Tab.FAULTS) refreshNow();
        }, minecraft);
        updateStatusFromOperation();
    }

    private void updateStatusFromOperation() {
        updateBanner();
        int nextTop = bannerY + banner.wrap(font, statusBanner, panelWidth - 28).size() * font.lineHeight + 8;
        if (nextTop != viewportTop) {
            viewportTop = Math.min(viewportBottom - 20, nextTop);
            layoutRows(rowsHeight);
        }
    }

    private void updateRecordingStatus() {
        lastExport = BackendOperations.state(RuntimeMetrics.EXPORT);
        boolean busy = lastExport.loading();
        var action = performanceText(recordingActive ? "stop" : "record");
        if (!recordBtn.getMessage().equals(action)) recordBtn.setMessage(action);
        recordBtn.active = !busy;
        clearBtn.active = !busy && !recordingActive && recording != null;
        exportBtn.active = clearBtn.active && recording.frames() > 0;
        statusColor = IntegrationSettingsStyle.SECONDARY;
        if (busy) {
            statusBanner = Component.translatable("config.spark_fix.operation.running");
        } else if (RuntimeMetrics.hasExport() && lastExport.phase() == BackendOperations.Phase.SUCCEEDED) {
            String filename = RuntimeMetrics.exportedFile();
            var message = Component.translatable("config.spark_fix.diagnostics.texture.export_ok", filename);
            statusBanner = font.width(message) <= panelWidth - 28 ? message : performanceText("exported", filename);
            statusColor = IntegrationSettingsStyle.SUCCESS;
        } else if (RuntimeMetrics.hasExport() && lastExport.phase() == BackendOperations.Phase.FAILED) {
            statusBanner = Component.translatable("config.spark_fix.diagnostics.texture.export_failed",
                    BackendOperationText.errorText(lastExport.errorCode()));
            statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
        } else if (recording == null) {
            statusBanner = performanceText("ready");
        } else if (recordingActive) {
            statusBanner = performanceText("live", String.format(Locale.ROOT, "%.1f", recording.elapsedMillis() / 1_000.0),
                    recording.frames());
            statusColor = IntegrationSettingsStyle.ACCENT_INK;
        } else if (recording.frames() == 0) {
            statusBanner = performanceText("no_frames");
        } else {
            statusBanner = performanceText("stopped", String.format(Locale.ROOT, "%.1f", recording.elapsedMillis() / 1_000.0),
                    recording.frames());
        }
    }

    private void updateBanner() {
        if (activeTab == Tab.PERFORMANCE) {
            updateRecordingStatus();
            return;
        }
        if (activeTab == Tab.FAULTS) {
            BackendOperations.State loadState = BackendOperations.state("diagnostic.faults.load");
            BackendOperations.State saveState = BackendOperations.state("diagnostic.faults.save");
            BackendOperations.State exportState = BackendOperations.state("diagnostic.faults.export");
            lastLoad = loadState;
            lastSave = saveState;
            lastExport = exportState;
            if (exportState.loading()) {
                statusBanner = Component.translatable("config.spark_fix.operation.running");
                statusColor = IntegrationSettingsStyle.ACCENT_INK;
            } else if ((exportState.phase() == BackendOperations.Phase.SUCCEEDED || exportState.phase() == BackendOperations.Phase.EMPTY)
                    && lastFaultExportPath != null) {
                String fileName = lastFaultExportPath.getFileName().toString();
                statusBanner = Component.translatable("gui.spark_fix.diagnostics.fault_export_ok", fileName);
                statusColor = IntegrationSettingsStyle.SUCCESS;
            } else if (exportState.phase() == BackendOperations.Phase.FAILED) {
                statusBanner = Component.translatable("gui.spark_fix.diagnostics.fault_export_failed",
                        BackendOperationText.errorText(exportState.errorCode()));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else if (loadState.phase() == BackendOperations.Phase.FAILED) {
                statusBanner = Component.translatable("gui.spark_fix.diagnostics.fault_load_failed");
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else if (saveState.phase() == BackendOperations.Phase.FAILED) {
                statusBanner = Component.translatable("gui.spark_fix.diagnostics.fault_save_failed",
                        BackendOperationText.errorText(saveState.errorCode()));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                statusBanner = Component.translatable(panelWidth < 480
                        ? "config.spark_fix.diagnostics.texture.fault_scope_short" : "gui.spark_fix.diagnostics.fault_scope");
                statusColor = IntegrationSettingsStyle.SECONDARY;
            }
            exportBtn.active = !exportState.loading();
            retrySaveBtn.visible = saveState.phase() == BackendOperations.Phase.FAILED
                    && loadState.phase() != BackendOperations.Phase.FAILED;
            return;
        }
        BackendOperations.State state = BackendOperations.state("diagnostic.export");
        lastExport = state;
        switch (state.phase()) {
            case RUNNING -> {
                statusBanner = Component.translatable("config.spark_fix.operation.running");
                statusColor = IntegrationSettingsStyle.ACCENT_INK;
            }
            case SUCCEEDED -> {
                String fileName = lastExportPath != null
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
                statusBanner = Component.translatable("config.spark_fix.diagnostics.texture."
                        + (panelWidth < 480 ? "compact_scope" : "scope"));
                statusColor = IntegrationSettingsStyle.SECONDARY;
            }
        }
        exportBtn.active = !state.loading();
    }

    @Override
    public void tick() {
        super.tick();
        if (activeTab == Tab.PERFORMANCE && (++metricTicks >= 20 || recordingActive != RuntimeMetrics.recording()
                || lastExport != BackendOperations.state(RuntimeMetrics.EXPORT))) {
            metricTicks = 0;
            refreshNow();
        } else if (activeTab == Tab.TEXTURE && lastExport != BackendOperations.state("diagnostic.export")) {
            updateStatusFromOperation();
        } else if (activeTab == Tab.FAULTS && (lastLoad != BackendOperations.state("diagnostic.faults.load")
                || lastSave != BackendOperations.state("diagnostic.faults.save")
                || lastExport != BackendOperations.state("diagnostic.faults.export"))) {
            updateStatusFromOperation();
        }
    }

    private void rebuildObservations(boolean preserve) {
        var previous = preserve ? entries : null;
        if (entries != null) {
            removeWidget(entries);
            entries = null;
        }
        for (var row : rows) removeWidget(row);
        rows.clear();
        if (activeTab == Tab.TEXTURE) {
            var current = textureSnapshot.current();
            var issues = current.items().stream().filter(DiagnosticEntries::hasIssue).toList();
            long changed = textureSnapshot.differences().stream().filter(d -> "RESOLUTION_CHANGED".equals(d.kind())).count();
            var summary = Component.translatable("config.spark_fix.diagnostics.texture.summary_body",
                    current.generation(), current.items().size(), issues.size(), changed,
                    textureSnapshot.differences().size() - changed, textureSnapshot.observationFailures());
            var heading = Component.translatable("config.spark_fix.diagnostics.texture."
                    + (issuesOnly && issues.isEmpty() ? "clean" : "summary_title"));
            var row = addRow(heading, summary, IntegrationSettingsStyle.TITLE);
            var diffs = issuesOnly ? List.<ItemTextureDiagnostics.Difference>of() : textureSnapshot.differences();
            var items = issuesOnly ? issues : current.items();
            if (!items.isEmpty() || !diffs.isEmpty())
                entries = addWidget(new DiagnosticEntries(this, font, row.getHeight() + 6, diffs, items, List.of()));
        } else if (faultEntries.isEmpty()) {
            boolean failed = lastLoad.phase() == BackendOperations.Phase.FAILED;
            addRow(Component.translatable(failed ? "gui.spark_fix.diagnostics.fault_load_failed_title"
                            : "gui.spark_fix.diagnostics.fault_empty_title"),
                    Component.translatable(failed ? "gui.spark_fix.diagnostics.fault_load_failed"
                            : "gui.spark_fix.diagnostics.fault_empty_body"),
                    failed ? IntegrationSettingsStyle.CONTROL_ERROR : IntegrationSettingsStyle.SECONDARY);
        } else {
            var row = addRow(Component.translatable("gui.spark_fix.diagnostics.fault_summary_title"),
                    Component.translatable("gui.spark_fix.diagnostics.fault_summary_body", faultEntries.size()),
                    IntegrationSettingsStyle.TITLE);
            if (panelWidth < 480) row.setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.diagnostics.fault_scope")));
            entries = addWidget(new DiagnosticEntries(this, font, row.getHeight() + 6, List.of(), List.of(), faultEntries));
        }
        if (entries != null && previous != null) {
            resizeEntries(entries.restoreFrom(previous));
        } else {
            rowsHeight = entries == null ? rows.getFirst().getHeight() : entries.offset + entries.getHeight();
            layoutRows(rowsHeight);
        }
    }

    void resizeEntries(int delta) {
        int anchor = currentOffset + delta;
        rowsHeight = entries.offset + entries.getHeight();
        layoutRows(rowsHeight);
        restoreScroll(anchor);
    }

    private void updateMetrics(RuntimeMetrics.Snapshot next) {
        boolean showChart = recording != null && recording.frames() > 0;
        boolean rebuild = metricsSnapshot == null || !gauges.keySet().equals(next.gauges().keySet())
                || !timings.keySet().equals(next.timings().keySet());
        if (rebuild) {
            for (var row : rows) if (row != chartRow && row != peakRow) removeWidget(row);
            rows.removeIf(row -> row != chartRow && row != peakRow);
            gauges.clear();
            timings.clear();
            if (next.gauges().isEmpty() && next.timings().isEmpty()) {
                addRow(performanceText("empty_title"), performanceText("empty_body"), IntegrationSettingsStyle.SECONDARY);
            } else {
                addMetrics(next.gauges(), gauges, "counters");
                addMetrics(next.timings(), timings, "timings");
            }
        }
        if (showChart) {
            if (chart == null) {
                chart = new FrameChart();
                chartRow = addWidget(new EntryRow(Component.empty()));
                peakRow = addWidget(new EntryRow(Component.empty()));
                rows.addFirst(peakRow);
                rows.addFirst(chartRow);
            }
            if (chart.view != recording) chart.update(recording);
        } else if (chart != null) {
            removeWidget(chartRow);
            removeWidget(peakRow);
            rows.remove(chartRow);
            rows.remove(peakRow);
            chart = null;
            peakRow = chartRow = null;
        }
        gauges.forEach((key, row) -> {
            var value = next.gauges().get(key);
            if (rebuild || !value.equals(metricsSnapshot.gauges().get(key))) row.gauge(value);
        });
        timings.forEach((key, row) -> {
            var value = next.timings().get(key);
            if (rebuild || !value.equals(metricsSnapshot.timings().get(key))) {
                row.body(performanceText("timing_value", value.count(), value.failures(), millis(value.averageMillis()),
                        millis(value.maximumMillis()), millis(value.lastMillis())),
                        value.failures() > 0 ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.TITLE);
            }
        });
        metricsSnapshot = next;
        int offset = 0;
        for (var row : rows) {
            row.offset = offset;
            offset += row.getHeight() + 6;
        }
        rowsHeight = offset - 6;
        layoutRows(rowsHeight);
    }

    private void addMetrics(Map<String, ?> values, Map<String, EntryRow> index, String title) {
        if (values.isEmpty()) return;
        var section = addRow(performanceText(title), performanceText("hint"), IntegrationSettingsStyle.ACCENT_INK);
        section.setTooltip(Tooltip.create(performanceText("notice")));
        for (String key : values.keySet().stream().sorted().toList()) {
            var row = addWidget(new EntryRow(Component.translatableWithFallback(
                    "config.spark_fix.diagnostics.performance.metric." + key, key)));
            row.setTooltip(Tooltip.create(BackendOperationText.metricLabel(key)));
            rows.add(row);
            index.put(key, row);
        }
    }

    private EntryRow addRow(Component heading, Component body, int titleColor) {
        var row = addWidget(new EntryRow(heading));
        row.body(body, titleColor);
        rows.add(row);
        return row;
    }

    private static Component workText(PerformanceRecording.Second value) {
        return performanceText("work", millis(value.scanTickMs()), millis(value.completedScanWorkMs()),
                count(value.activeJobsBefore()), count(value.activeJobsAfter()), millis(value.completedDiskWorkMs()),
                count(value.diskQueueBefore()), count(value.diskQueueAfter()));
    }

    private static String count(Long value) { return value == null ? "—" : value.toString(); }

    @Override protected void positionRows(int offset) {
        currentOffset = offset;
        if (entries != null) entries.setY(viewportTop + entries.offset - offset);
        for (EntryRow row : rows) row.setY(viewportTop + row.offset - offset);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        boolean handled = super.keyPressed(event);
        if (handled && getFocused() instanceof EntryRow row) reveal(row.offset, row.getHeight());
        return handled;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 10, panelWidth, height - 20);
        IntegrationSettingsStyle.heading(graphics, font, titleLine, panelLeft + 14, titleY, IntegrationSettingsStyle.Glyph.PULSE);
        int statusY = bannerY;
        for (var line : banner.wrap(font, statusBanner, panelWidth - 28)) {
            graphics.text(font, line, panelLeft + 14, statusY, statusColor, false);
            statusY += font.lineHeight;
        }
    }

    @Override protected void extractRows(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (entries != null) entries.extractRenderState(graphics, mouseX, mouseY, partialTick);
        if (chart != null) chart.inline = false;
        for (EntryRow row : rows) {
            if (row.getBottom() > viewportTop && row.getY() < viewportBottom) {
                row.extractRenderState(graphics, mouseX, mouseY, partialTick);
            }
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(parent);
    }

    private final class EntryRow extends Button {
        private int offset, valueWidth, titleColor = IntegrationSettingsStyle.TITLE;
        private List<FormattedCharSequence> headingLines, bodyLines = List.of();
        private FormattedCharSequence valueText;

        EntryRow(Component heading) {
            super(panelLeft + 14, 0, Math.max(1, panelWidth - 38), 20, heading, ignored -> { }, DEFAULT_NARRATION);
            headingLines = font.split(heading, getWidth() - 18);
        }

        void body(Component body, int color) {
            titleColor = color;
            bodyLines = font.split(body, getWidth() - 18);
            setHeight(17 + (headingLines.size() + bodyLines.size()) * (font.lineHeight + 1));
        }

        void gauge(long value) {
            valueText = IntegrationSettingsStyle.visual(Long.toString(value));
            int width = font.width(valueText);
            if (valueWidth != width) {
                valueWidth = width;
                headingLines = font.split(getMessage(), Math.max(1, getWidth() - valueWidth - 32));
                setHeight(15 + headingLines.size() * (font.lineHeight + 1));
            }
        }

        @Override
        public boolean isMouseOver(double x, double y) {
            return inViewport(x, y) && super.isMouseOver(x, y);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 8,
                    isHoveredOrFocused() && this != chartRow && this != peakRow
                            ? IntegrationSettingsStyle.PATCH_ROW_HOVER : IntegrationSettingsStyle.PATCH_ROW);
            if (this == chartRow) {
                chart.draw(graphics, getX() + 9, getY() + 7, getWidth() - 18, mouseX, mouseY);
                return;
            }
            int y = getY() + 8;
            if (valueText != null) {
                graphics.text(font, valueText, getX() + getWidth() - valueWidth - 9, y, IntegrationSettingsStyle.ACCENT_INK, false);
            }
            boolean point = this == peakRow && chart.inline;
            for (var line : point ? chart.hoverHeading : headingLines) {
                graphics.text(font, line, getX() + 9, y, point ? IntegrationSettingsStyle.ACCENT_INK : titleColor, false);
                y += font.lineHeight + 1;
            }
            y += 3;
            for (var line : point ? chart.hoverBody : bodyLines) {
                graphics.text(font, line, getX() + 9, y, IntegrationSettingsStyle.SECONDARY, false);
                y += font.lineHeight + 1;
            }
        }
    }

    private final class FrameChart {
        private final Component meanLabel = performanceText("mean"), peakLabel = performanceText("peak");
        private final int keyWidth = font.width(meanLabel) + font.width(peakLabel) + 28;
        private final boolean wide = panelWidth >= 500;
        private final String[] labels = {meanLabel.getString(), performanceText(wide ? "slow_full" : "slow").getString(),
                "P95", "P99", wide ? performanceText("frames_over").getString() : "≥50 ms"};
        private final FormattedCharSequence[] captions = new FormattedCharSequence[5], numbers = new FormattedCharSequence[5];
        private final int[] labelWidths = new int[5], valueWidths = new int[5];
        private final int[] meanHeights = new int[PerformanceRecording.SECONDS], peakHeights = new int[PerformanceRecording.SECONDS];
        private final FormattedCharSequence startLabel = IntegrationSettingsStyle.visual("0 s");
        private PerformanceRecording.Report view;
        private int span, scaleWidth, timeWidth, hoverSecond;
        private String scaleLabel;
        private FormattedCharSequence scaleText, timeText;
        private PerformanceRecording.Second hoverPoint, shownPeak;
        private boolean truncated, inline;
        private List<FormattedCharSequence> tooltip, hoverHeading, hoverBody, statistics;

        FrameChart() {
            for (int i = 0; i < captions.length; i++) {
                captions[i] = IntegrationSettingsStyle.visual(IntegrationSettingsStyle.fit(font, labels[i], (panelWidth - 56) / 5 - 4));
                labelWidths[i] = font.width(captions[i]);
            }
        }

        void update(PerformanceRecording.Report report) {
            view = report;
            var points = report.seconds();
            var peak = points.stream().max(java.util.Comparator.comparingDouble(PerformanceRecording.Second::peakMs)).orElseThrow();
            span = Math.max(10, points.getLast().second());
            int scale = Math.max(10, (int) Math.ceil(peak.peakMs() / 5) * 5);
            scaleLabel = scale + " ms";
            scaleText = IntegrationSettingsStyle.visual(scaleLabel);
            scaleWidth = font.width(scaleText);
            timeText = IntegrationSettingsStyle.visual(span + " s");
            timeWidth = font.width(timeText);
            for (var point : points) {
                int index = point.second() - 1;
                meanHeights[index] = Math.max(1, (int) Math.round(point.meanMs() * 40 / scale));
                peakHeights[index] = Math.max(1, (int) Math.round(point.peakMs() * 40 / scale));
            }

            String[] values = {millis(report.meanMs()), millis(report.slowestOnePercentMeanMs()),
                    millis(report.p95Ms()), millis(report.p99Ms()), Long.toString(report.framesAtLeast50Ms())};
            for (int i = 0; i < values.length; i++) {
                String number = i == 4 ? "× " + values[i] : values[i] + " ms";
                int space = (chartRow.getWidth() - 18) / 5 - 4;
                if (font.width(number) > space) number = values[i];
                numbers[i] = IntegrationSettingsStyle.visual(IntegrationSettingsStyle.fit(font, number, space));
                valueWidths[i] = font.width(numbers[i]);
            }
            chartRow.setMessage(performanceText("headline", values[0], values[1]).copy().append("\n")
                    .append(performanceText("percentiles", values[2], values[3], values[4])));
            statistics = null;
            chartRow.setHeight(100);
            boolean limited = report.frames() > report.percentileSamples();
            if (!peak.equals(shownPeak) || limited != truncated) {
                shownPeak = peak;
                if (limited != truncated) hoverPoint = null;
                truncated = limited;
                var heading = performanceText("worst", peak.second(), millis(peak.peakMs()));
                peakRow.setMessage(heading);
                peakRow.headingLines = font.split(heading, peakRow.getWidth() - 18);
                peakRow.body(pointBody(peak), IntegrationSettingsStyle.WARNING);
            }
        }

        private Component pointBody(PerformanceRecording.Second point) {
            var body = workText(point).copy().append("\n").append(performanceText("scope"));
            if (truncated) body.append("\n").append(performanceText("truncated", view.percentileSamples()));
            return body;
        }

        void draw(GuiGraphicsExtractor graphics, int x, int y, int width, int mx, int my) {
            int text = IntegrationSettingsStyle.SECONDARY;
            for (int i = 0; i < captions.length; i++) {
                int center = x + (2 * i + 1) * width / 10;
                if (i > 0) {
                    int line = x + i * width / 5;
                    graphics.fill(line, y + 1, line + 1, y + 21, IntegrationSettingsStyle.DIVIDER);
                }
                graphics.text(font, captions[i], center - labelWidths[i] / 2, y, text, false);
                int color = i == 4 && view.framesAtLeast50Ms() > 0 ? IntegrationSettingsStyle.WARNING
                        : i == 0 ? IntegrationSettingsStyle.ACCENT_INK : IntegrationSettingsStyle.TITLE;
                graphics.text(font, numbers[i], center - valueWidths[i] / 2, y + 13, color, false);
            }
            if (my >= y && my < y + 23 && mx >= x && mx < x + width && inViewport(mx, my)) {
                if (statistics == null) statistics = font.split(chartRow.getMessage(), Math.min(width, 320));
                graphics.setTooltipForNextFrame(font, statistics, mx, Math.max(18,
                        chartRow.getY() - statistics.size() * font.lineHeight - 4));
            }
            y += 30;
            int left = x + scaleWidth + 6, right = x + width, bottom = y + 40;
            graphics.text(font, scaleText, x, y, text, false);
            graphics.text(font, startLabel, left, bottom + 5, text, false);
            graphics.text(font, timeText, right - timeWidth, bottom + 5, text, false);
            int keyX = (left + right - keyWidth) / 2;
            key(graphics, keyX, bottom + 5, meanLabel, IntegrationSettingsStyle.ACCENT_INK);
            key(graphics, keyX + 18 + font.width(meanLabel), bottom + 5, peakLabel, IntegrationSettingsStyle.WARNING);
            for (int line = y; line <= bottom; line += 20) {
                graphics.fill(left, line, right, line + 1, IntegrationSettingsStyle.DIVIDER);
            }
            for (var point : view.seconds()) {
                int index = point.second() - 1;
                int from = left + index * (right - left) / span;
                int to = left + point.second() * (right - left) / span;
                int barRight = Math.max(from + 1, to - 1);
                int high = bottom - peakHeights[index], mean = bottom - meanHeights[index];
                if (high < mean) graphics.fill(from, high, barRight, mean, IntegrationSettingsStyle.WARNING);
                graphics.fill(from, mean, barRight, bottom, IntegrationSettingsStyle.ACCENT_INK);
                if (mx >= from && mx < to && my >= y && my <= bottom && inViewport(mx, my)) {
                    graphics.fill(from, y, barRight, high, IntegrationSettingsStyle.ACCENT_SOFT);
                    if (!point.equals(hoverPoint)) {
                        hoverPoint = point;
                        hoverSecond = point.second();
                        var heading = performanceText("point", point.second(), point.frames(), millis(point.meanMs()), millis(point.peakMs()));
                        tooltip = font.split(heading.copy().append("\n").append(workText(point)), Math.min(width, 320));
                        hoverHeading = font.split(heading, width);
                        hoverBody = font.split(pointBody(point), width);
                    }
                    inline = wide && peakRow.getBottom() <= viewportBottom
                            && hoverHeading.size() + hoverBody.size() <= peakRow.headingLines.size() + peakRow.bodyLines.size();
                    if (!inline) {
                        int above = chartRow.getY() - tooltip.size() * font.lineHeight - 4;
                        graphics.setTooltipForNextFrame(font, tooltip, mx, above >= 18 ? above : my);
                    }
                }
            }
        }

        private void key(GuiGraphicsExtractor graphics, int x, int y, Component label, int color) {
            graphics.fill(x, y + 1, x + 6, y + 7, color);
            graphics.text(font, label, x + 9, y, IntegrationSettingsStyle.SECONDARY, false);
        }
    }
}
