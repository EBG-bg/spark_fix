package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Search and continuous selection controls, usable with or without owo-lib. */
public final class StructureFinderScreen extends Screen {
    private static final int ROW_STEP = 30;
    private final Screen parent;
    private final List<TypeButton> rows = new ArrayList<>();
    private EditBox search;
    private String query = "";
    private int panelLeft;
    private int panelWidth;
    private int viewportTop;
    private int viewportBottom;
    private int maxScroll;
    private double targetScroll;
    private double scroll;
    private long lastFrame;
    private boolean draggingScroll;
    private Button pauseButton;
    private Button rescanButton;
    private Button explorationButton;
    private Component controlNotice;
    private long noticeUntil;
    private Button logButton;
    private String lastFailure;

    public StructureFinderScreen(Screen parent) {
        super(Component.translatable("gui.spark_fix.structure_finder.title"));
        this.parent = parent;
    }

    @Override protected void repositionElements() { rebuildWidgets(); }

    @Override
    protected void init() {
        clearWidgets();
        panelWidth = Math.min(640, Math.max(1, width - 24));
        panelLeft = (width - panelWidth) / 2;
        int actionGap = 5;
        int contentLeft = panelLeft + 16;
        int contentRight = panelLeft + panelWidth - 16;
        int contentWidth = Math.max(1, contentRight - contentLeft);
        String[] actionKeys = {"select_all", "deselect_all", "dismiss_all_highlights", "exploration_open"};
        int[] actionWidths = new int[actionKeys.length];
        for (int i = 0; i < actionKeys.length; i++) {
            actionWidths[i] = Math.min(contentWidth, Math.max(58,
                    font.width(Component.translatable("gui.spark_fix.structure_finder." + actionKeys[i])) + 16));
        }
        int actionX = contentLeft;
        int actionY = 43;
        for (int i = 0; i < actionKeys.length; i++) {
            if (actionX > contentLeft && actionX + actionWidths[i] > contentRight) {
                actionX = contentLeft;
                actionY += 24;
            }
            final int action = i;
            SettingsButton button = new SettingsButton(actionX, actionY, actionWidths[i], 20,
                    Component.translatable("gui.spark_fix.structure_finder." + actionKeys[i]), () -> {
                        switch (action) {
                            case 0 -> selectAllTypes();
                            case 1 -> clearAllTypes();
                            case 2 -> StructureFinder.dismissAllHighlights();
                            case 3 -> minecraft.setScreenAndShow(new StructureExplorationScreen(this));
                        }
                    });
            if (i == 2) button.setTooltip(Tooltip.create(Component.translatable(
                    "gui.spark_fix.structure_finder.dismiss_all_highlights_hint")));
            if (i == 3) {
                explorationButton = button;
                button.setTooltip(Tooltip.create(Component.translatable(
                        "gui.spark_fix.structure_finder.exploration_open_hint")));
            }
            addRenderableWidget(button);
            actionX += actionWidths[i] + actionGap;
        }
        int workerWidth = Math.min(contentWidth, Math.max(112,
                font.width(Component.translatable("gui.spark_fix.structure_finder.scan_threads",
                        SparkFixConfig.structureFinderMaxScanThreads())) + 24));
        int workerX = contentRight - workerWidth;
        int workerY = actionX + 3 <= workerX ? actionY : actionY + 25;
        addRenderableWidget(new ScanWorkersSlider(workerX, workerY, workerWidth));
        int searchY = Math.max(actionY + 25, workerY + 25);
        Component searchLabel = Component.translatable("gui.spark_fix.structure_finder.search");
        search = addRenderableWidget(new SettingsSearchBox(font, contentLeft, searchY, contentWidth, 20,
                searchLabel, searchLabel));
        search.setMaxLength(128);
        search.setValue(query);
        search.setResponder(value -> {
            query = value;
            targetScroll = scroll = 0;
            rebuildRows();
        });
        int similarityY = searchY + 26;
        addRenderableWidget(new SimilaritySlider(contentLeft, similarityY, contentWidth));
        viewportTop = similarityY + 27;
        viewportBottom = Math.max(viewportTop + 1, height - 66);
        int footerGap = 5;
        int doneWidth = Math.max(1, Math.min(90, (contentWidth - footerGap * 2) / 3));
        int controlWidth = Math.max(1, (contentWidth - doneWidth - footerGap * 2) / 2);
        pauseButton = addRenderableWidget(new SettingsButton(contentLeft, height - 36, controlWidth, 22, Component.empty(), () -> {
                    StructureFinder.setPaused(!StructureFinder.paused());
                    refreshScanControls();
                }));
        pauseButton.setTooltip(Tooltip.create(Component.translatable(
                "gui.spark_fix.structure_finder.pause_hint")));
        rescanButton = addRenderableWidget(new SettingsButton(contentLeft + controlWidth + footerGap, height - 36, controlWidth, 22,
                Component.translatable("gui.spark_fix.structure_finder.rescan_nearby"), () -> {
                    int queued = StructureFinder.rescanNearby();
                    controlNotice = Component.translatable("gui.spark_fix.structure_finder.rescan_queued", queued);
                    noticeUntil = System.nanoTime() + 3_000_000_000L;
                }));
        rescanButton.setTooltip(Tooltip.create(Component.translatable(
                "gui.spark_fix.structure_finder.rescan_nearby_hint")));
        logButton = addRenderableWidget(new SettingsButton(contentRight - 90, height - 60, 90, 18,
                Component.translatable("gui.spark_fix.structure_finder.open_log"), () -> Util.getPlatform().openPath(
                FabricLoader.getInstance().getGameDir().resolve("logs").resolve("latest.log"))));
        addRenderableWidget(new SettingsButton(contentLeft + 2 * (controlWidth + footerGap), height - 36, doneWidth, 22,
                Component.translatable("config.spark_fix.done"), this::onClose));
        rebuildRows();
        refreshScanControls();
    }

    private void refreshScanControls() {
        if (pauseButton != null) {
            pauseButton.setMessage(Component.translatable("gui.spark_fix.structure_finder."
                    + (StructureFinder.paused() ? "resume" : "pause")));
            pauseButton.active = StructureFinder.paused() || !StructureFinder.selectedTypes().isEmpty();
        }
        if (rescanButton != null) rescanButton.active = StructureFinder.canRescanNearby();
        if (explorationButton != null) explorationButton.active = StructureFinder.exploration() != null;
        if (logButton != null) {
            String failure = StructureFinder.latestFailure();
            logButton.visible = failure != null;
            if (failure != null && !failure.equals(lastFailure)) {
                logButton.setTooltip(Tooltip.create(Component.translatable(
                        "gui.spark_fix.structure_finder.failure_details", failure)));
            }
            lastFailure = failure;
        }
    }

    @Override
    public void tick() {
        super.tick();
        refreshScanControls();
    }

    private void selectAllTypes() {
        Set<String> all = new LinkedHashSet<>();
        for (StructureFinderCatalog.Entry entry : StructureFinderCatalog.entries()) {
            if (entry.detectable()) all.add(entry.id());
        }
        StructureFinder.setSelectedTypes(all);
        SettingsSaveFeedback.saveNow();
    }

    private void clearAllTypes() {
        StructureFinder.setSelectedTypes(Set.of());
        SettingsSaveFeedback.saveNow();
    }

    private void rebuildRows() {
        if (getFocused() instanceof TypeButton) setFocused(search);
        for (TypeButton row : rows) removeWidget(row);
        rows.clear();
        int index = 0;
        for (StructureFinderCatalog.Entry entry : StructureFinderCatalog.entries()) {
            if (!entry.matches(query)) continue;
            TypeButton row = new TypeButton(entry, index++);
            rows.add(row);
            addWidget(row);
        }
        maxScroll = Math.max(0, rows.size() * ROW_STEP - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        positionRows();
    }

    private boolean inViewport(double x, double y) {
        return x >= panelLeft + 10 && x < panelLeft + panelWidth - 10
                && y >= viewportTop && y < viewportBottom;
    }

    private void positionRows() {
        for (TypeButton row : rows) row.setY(viewportTop + row.index * ROW_STEP - (int) Math.round(scroll));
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
    public boolean keyPressed(KeyEvent event) {
        boolean handled = super.keyPressed(event);
        if (handled && getFocused() instanceof TypeButton row) {
            int top = row.index * ROW_STEP;
            int viewportHeight = viewportBottom - viewportTop;
            if (top < targetScroll) targetScroll = top;
            else if (top + row.getHeight() > targetScroll + viewportHeight) {
                targetScroll = top + row.getHeight() - viewportHeight;
            }
            targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        }
        return handled;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!inViewport(x, y)) return super.mouseScrolled(x, y, horizontal, vertical);
        targetScroll = Math.clamp(targetScroll - vertical * ROW_STEP * SparkFixConfig.scrollSensitivity(), 0, maxScroll);
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (maxScroll > 0 && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && event.x() >= panelLeft + panelWidth - 13 && event.x() < panelLeft + panelWidth - 6
                && event.y() >= viewportTop && event.y() < viewportBottom) {
            draggingScroll = true;
            moveScrollbar(event.y());
            return true;
        }
        return super.mouseClicked(event, doubled);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingScroll && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            moveScrollbar(event.y());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingScroll && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            draggingScroll = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    private int scrollThumbHeight() {
        int h = viewportBottom - viewportTop;
        return Math.min(h, Math.max(18, (int) Math.round(h * h / (double) (h + maxScroll))));
    }

    private void moveScrollbar(double y) {
        int h = scrollThumbHeight();
        targetScroll = Math.clamp((y - viewportTop - h / 2.0)
                / Math.max(1, viewportBottom - viewportTop - h) * maxScroll, 0, maxScroll);
        scroll = targetScroll;
        positionRows();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        animateScroll();
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 8, panelWidth, height - 16);
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 16, 14, panelWidth - 32);
        var guide = Component.translatable("gui.spark_fix.structure_finder.subtitle");
        graphics.text(font, IntegrationSettingsStyle.fit(font, guide.getString(), panelWidth - 32),
                panelLeft + 16, 28, IntegrationSettingsStyle.SECONDARY, false);
        if (rows.isEmpty()) graphics.centeredText(font,
                Component.translatable("gui.spark_fix.structure_finder.no_results"), width / 2, viewportTop + 14, 0xFFE0E5ED);
        Component status;
        int statusColor = 0xFFE0E5ED;
        if (StructureFinder.templateError() != null && !StructureFinder.templateError().isBlank()) {
            status = Component.translatable(StructureFinder.retryingTemplates()
                    ? "gui.spark_fix.structure_finder.templates_retrying"
                    : "gui.spark_fix.structure_finder.load_failed");
            statusColor = StructureFinder.retryingTemplates() ? 0xFFFFD782 : 0xFFFF9292;
        } else if (StructureFinder.templatesLoading()) {
            status = Component.translatable("gui.spark_fix.structure_finder.loading");
        } else if (StructureFinder.selectedTypes().isEmpty()) {
            status = Component.translatable("gui.spark_fix.structure_finder.none_selected");
        } else if (controlNotice != null && System.nanoTime() < noticeUntil) {
            status = controlNotice;
        } else if (StructureFinder.paused()) {
            status = Component.translatable("gui.spark_fix.structure_finder.paused_status");
        } else if (StructureFinder.failedChunks() > 0) {
            status = Component.translatable("gui.spark_fix.structure_finder.scan_issues",
                    StructureFinder.scannedChunks(), StructureFinder.scanTotalChunks(),
                    StructureFinder.failedChunks(), StructureFinder.retryingChunks());
            statusColor = 0xFFFFD782;
        } else {
            status = Component.translatable("gui.spark_fix.structure_finder.status",
                    StructureFinder.selectedTypes().size(), StructureFinder.detections().size(),
                    StructureFinder.scannedChunks(), StructureFinder.scanTotalChunks());
        }
        int statusWidth = Math.max(1, panelWidth - 32 - (logButton.visible ? 96 : 0));
        graphics.fill(panelLeft + 16, height - 65, panelLeft + panelWidth - 16, height - 64, IntegrationSettingsStyle.DIVIDER);
        graphics.text(font, IntegrationSettingsStyle.fit(font, status.getString(), statusWidth), panelLeft + 16, height - 55,
                statusColor, false);
        if (font.width(status) > statusWidth && mouseX >= panelLeft + 16 && mouseX < panelLeft + 16 + statusWidth
                && mouseY >= height - 57 && mouseY < height - 40) {
            graphics.setTooltipForNextFrame(font, status, mouseX, mouseY);
        }
        if (maxScroll > 0) {
            int x = panelLeft + panelWidth - 11;
            int h = scrollThumbHeight();
            int y = viewportTop + (int) Math.round(scroll / maxScroll * (viewportBottom - viewportTop - h));
            graphics.fill(x, viewportTop, x + 3, viewportBottom, 0x30FFFFFF);
            IntegrationSettingsStyle.roundedRect(graphics, x - 1, y, 5, h, 2, 0xAFFFFFFF);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.enableScissor(panelLeft + 10, viewportTop, panelLeft + panelWidth - 14, viewportBottom);
        for (TypeButton row : rows) {
            if (row.getBottom() > viewportTop && row.getY() < viewportBottom) {
                row.extractRenderState(graphics, mouseX, mouseY, partialTick);
            }
        }
        graphics.disableScissor();
    }

    @Override
    public void onClose() {
        if (SparkFixConfig.trySave()) minecraft.setScreenAndShow(parent);
        else SettingsSaveFeedback.showFailure(this, this::onClose);
    }

    private final class TypeButton extends Button {
        private final StructureFinderCatalog.Entry entry;
        private final int index;
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();

        private TypeButton(StructureFinderCatalog.Entry entry, int index) {
            super(panelLeft + 16, viewportTop + index * ROW_STEP, Math.max(1, panelWidth - 40), 26,
                    entry.name(), ignored -> {}, DEFAULT_NARRATION);
            this.entry = entry;
            this.index = index;
            Component tooltip = entry.id().equals("buried_treasure")
                    ? Component.translatable("gui.spark_fix.structure_finder.treasure_hint")
                    : Component.literal(entry.enName() + " · " + entry.id());
            setTooltip(Tooltip.create(tooltip));
            active = entry.detectable();
        }

        @Override
        public void onPress(net.minecraft.client.input.InputWithModifiers input) {
            Set<String> selected = new LinkedHashSet<>(StructureFinder.selectedTypes());
            if (!entry.detectable()) return;
            if (!selected.remove(entry.id())) selected.add(entry.id());
            StructureFinder.setSelectedTypes(selected);
            SettingsSaveFeedback.saveNow();
        }

        @Override
        public boolean isMouseOver(double x, double y) { return inViewport(x, y) && super.isMouseOver(x, y); }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            boolean selected = StructureFinder.selectedTypes().contains(entry.id());
            float hover = hoverFade.sample(isHoveredOrFocused());
            int idleColor = selected ? IntegrationSettingsStyle.LIST_ROW_SELECTED : IntegrationSettingsStyle.LIST_ROW;
            IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6,
                    IntegrationSettingsStyle.blend(idleColor, IntegrationSettingsStyle.LIST_ROW_HOVER, hover));
            int bx = getX() + 8;
            int by = getY() + 5;
            IntegrationSettingsStyle.roundedRect(graphics, bx, by, 16, 16, 3,
                    selected ? IntegrationSettingsStyle.ACCENT : IntegrationSettingsStyle.CONTROL_NORMAL);
            if (selected) {
                graphics.fill(bx + 4, by + 7, bx + 6, by + 10, 0xFF0E1D30);
                graphics.fill(bx + 6, by + 9, bx + 8, by + 12, 0xFF0E1D30);
                graphics.fill(bx + 8, by + 7, bx + 10, by + 10, 0xFF0E1D30);
                graphics.fill(bx + 10, by + 4, bx + 12, by + 8, 0xFF0E1D30);
            }
            int textColor = entry.detectable() ? 0xFFFFFFFF : 0xFF9AA3AD;
            graphics.text(font, font.plainSubstrByWidth(entry.name().getString(), Math.max(1, getWidth() - 38)),
                    getX() + 32, getY() + 9, textColor);
        }
    }

    private static final class SimilaritySlider extends AbstractSliderButton {
        private boolean dirty;
        private SimilaritySlider(int x, int y, int width) {
            super(x, y, Math.max(1, width), 22, Component.empty(), (SparkFixConfig.structureFinderSimilarity() - 50) / 50.0);
            setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.structure_finder.similarity_hint")));
            updateMessage();
        }

        private int percentage() { return Math.clamp(50 + (int) Math.round(value * 50), 50, 100); }

        @Override protected void updateMessage() {
            setMessage(Component.translatable("gui.spark_fix.structure_finder.similarity", percentage()));
        }

        @Override protected void applyValue() {
            if (SparkFixConfig.structureFinderSimilarity() == percentage()) return;
            SparkFixConfig.setStructureFinderSimilarity(percentage());
            dirty = true;
        }

        @Override public boolean mouseReleased(MouseButtonEvent event) {
            boolean handled = super.mouseReleased(event);
            if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && dirty) saveValue();
            return handled;
        }

        @Override public boolean keyPressed(KeyEvent event) {
            if (active && isFocused() && (event.isLeft() || event.isRight())) {
                setValue(value + (event.isRight() ? 0.02 : -0.02));
                if (dirty) saveValue();
                return true;
            }
            return super.keyPressed(event);
        }

        @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) { return false; }

        private void saveValue() {
            SettingsSaveFeedback.saveNow();
            dirty = false;
        }
    }

    private static final class ScanWorkersSlider extends AbstractSliderButton {
        private boolean dirty;

        private ScanWorkersSlider(int x, int y, int width) {
            super(x, y, Math.max(1, width), 22, Component.empty(), initialValue());
            setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.structure_finder.scan_threads_hint")));
            updateMessage();
        }

        private static double initialValue() {
            int max = SparkFixConfig.structureFinderMaxScanThreads();
            return max <= 1 ? 0 : (SparkFixConfig.structureFinderScanThreads() - 1) / (double) (max - 1);
        }

        private int workers() {
            int max = SparkFixConfig.structureFinderMaxScanThreads();
            return max <= 1 ? 1 : Math.clamp(1 + (int) Math.round(value * (max - 1)), 1, max);
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable("gui.spark_fix.structure_finder.scan_threads", workers()));
        }

        @Override
        protected void applyValue() {
            int workers = workers();
            int max = SparkFixConfig.structureFinderMaxScanThreads();
            value = max <= 1 ? 0 : (workers - 1) / (double) (max - 1);
            if (SparkFixConfig.structureFinderScanThreads() == workers) return;
            SparkFixConfig.setStructureFinderScanThreads(workers);
            dirty = true;
        }

        @Override
        public boolean mouseReleased(MouseButtonEvent event) {
            boolean handled = super.mouseReleased(event);
            if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && dirty) {
                SettingsSaveFeedback.saveNow();
                dirty = false;
            }
            return handled;
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (active && isFocused() && (event.isLeft() || event.isRight())) {
                int max = SparkFixConfig.structureFinderMaxScanThreads();
                setValue(max <= 1 ? 0 : Math.clamp(Math.round(value * (max - 1)
                        + (event.isRight() ? 1 : -1)), 0, max - 1) / (double) (max - 1));
                if (dirty) {
                    SettingsSaveFeedback.saveNow();
                    dirty = false;
                }
                return true;
            }
            return super.keyPressed(event);
        }

        @Override
        public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
            return false;
        }
    }
}
