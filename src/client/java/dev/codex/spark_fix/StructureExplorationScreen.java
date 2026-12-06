package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Persistent per-world/dimension exploration checklist for Structure Finder detections. */
final class StructureExplorationScreen extends Screen {
    private static final String PREFIX = "gui.spark_fix.structure_finder.exploration_";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private enum Filter {
        ALL("filter_all"),
        UNEXPLORED("filter_unexplored"),
        EXPLORED("filter_explored"),
        FAVORITE("filter_favorite"),
        DELETED("filter_deleted");

        final String key;
        Filter(String key) { this.key = key; }
        Component label() { return text(key); }
    }

    private final Screen parent;
    private Filter filter = Filter.ALL;
    private String query = "";
    private String loadedIdentity;
    private List<StructureExploration.Entry> allEntries = List.of();
    private final List<EntryCard> cards = new ArrayList<>();
    private EditBox searchBox;
    private Button filterBtn, refreshBtn, retrySaveBtn;
    private Component status = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private boolean loading;
    private boolean mutating;
    private boolean showingUnsavedBanner;
    private int loadRequest;
    private int mutationRequest;
    private int panelLeft, panelWidth, viewportTop, viewportBottom, maxScroll;
    private double scroll, targetScroll;
    private long lastFrame;
    private boolean draggingScroll;

    StructureExplorationScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    private static Component text(String suffix, Object... args) {
        return Component.translatable(PREFIX + suffix, args);
    }

    @Override
    protected void init() {
        clearWidgets();
        cards.clear();
        draggingScroll = false;
        panelWidth = Math.min(640, Math.max(240, width - 24));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);

        int filterWidth = Math.min(contentWidth / 2, Math.max(88, font.width(Filter.DELETED.label()) + 18));
        int searchWidth = Math.max(1, contentWidth - filterWidth - 6);
        searchBox = addRenderableWidget(new SettingsSearchBox(font, left, 38, searchWidth, 20,
                text("search"), text("search")));
        searchBox.setMaxLength(128);
        searchBox.setValue(query);
        searchBox.setResponder(value -> {
            query = value;
            targetScroll = scroll = 0;
            rebuildCards();
        });
        filterBtn = addRenderableWidget(new SettingsButton(left + searchWidth + 6, 38, filterWidth, 20,
                filter.label(), () -> cycleFilter(1)));
        filterBtn.setTooltip(Tooltip.create(text("filter_hint")));

        viewportTop = 80;
        viewportBottom = Math.max(viewportTop + 24, height - 42);
        int footerY = height - 30;
        int btnGap = 6;
        int btnWidth = Math.max(1, Math.min(116, (contentWidth - btnGap * 2) / 3));
        refreshBtn = addRenderableWidget(new SettingsButton(left, footerY, btnWidth, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::loadEntries));
        retrySaveBtn = addRenderableWidget(new SettingsButton(left + btnWidth + btnGap, footerY, btnWidth, 20,
                text("retry_save"), this::retrySave));
        addRenderableWidget(new SettingsButton(left + contentWidth - btnWidth, footerY, btnWidth, 20,
                CommonComponents.GUI_BACK, this::onClose));

        loadedIdentity = StructureFinder.explorationIdentity();
        loadEntries();
    }

    @Override
    protected void repositionElements() {
        rebuildWidgets();
    }

    @Override
    public void tick() {
        super.tick();
        String currentId = StructureFinder.explorationIdentity();
        if (!Objects.equals(loadedIdentity, currentId)) {
            loadedIdentity = currentId;
            loadEntries();
        }
        updateRetryButton();
    }

    private void updateRetryButton() {
        var saveState = BackendOperations.state("structure.exploration_save");
        var exploration = StructureFinder.exploration();
        boolean canRetry = exploration != null && exploration.canRetrySave();
        boolean failedOrCancelled = saveState.phase() == BackendOperations.Phase.FAILED
                || saveState.phase() == BackendOperations.Phase.CANCELLED;
        if (retrySaveBtn != null) {
            retrySaveBtn.visible = canRetry;
            retrySaveBtn.active = canRetry && !saveState.loading() && !mutating;
            if (canRetry) {
                retrySaveBtn.setMessage(text(failedOrCancelled ? "retry_save" : "save_now"));
                retrySaveBtn.setTooltip(Tooltip.create(text(failedOrCancelled ? "retry_save_hint" : "save_now_hint")));
            } else {
                retrySaveBtn.setTooltip(null);
            }
        }
        if (!loading && !mutating) {
            if (canRetry && failedOrCancelled) {
                if (!showingUnsavedBanner) {
                    status = text("unsaved_failed_banner", BackendOperationText.errorText(saveState.errorCode()));
                    statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                    showingUnsavedBanner = true;
                }
            } else if (showingUnsavedBanner) {
                showingUnsavedBanner = false;
                updateSummaryStatus();
            }
        }
    }

    private void cycleFilter(int delta) {
        Filter[] values = Filter.values();
        Filter previous = filter;
        filter = values[Math.floorMod(filter.ordinal() + delta, values.length)];
        filterBtn.setMessage(filter.label());
        targetScroll = scroll = 0;
        boolean needReload = (previous == Filter.DELETED) != (filter == Filter.DELETED);
        if (needReload) loadEntries();
        else rebuildCards();
    }

    private void loadEntries() {
        StructureExploration exploration = StructureFinder.exploration();
        loadedIdentity = StructureFinder.explorationIdentity();
        if (exploration == null) {
            allEntries = List.of();
            loading = false;
            status = text("no_world");
            statusColor = IntegrationSettingsStyle.SECONDARY;
            rebuildCards();
            updateRetryButton();
            return;
        }
        int generation = ++loadRequest;
        loading = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        boolean includeDeleted = filter == Filter.DELETED;
        exploration.entries(includeDeleted).whenComplete((list, error) -> minecraft.execute(() -> {
            if (generation != loadRequest || minecraft.gui.screen() != this) return;
            loading = false;
            if (error != null) {
                allEntries = List.of();
                if (!mutating) {
                    showingUnsavedBanner = false;
                    status = text("load_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                    statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                }
            } else {
                allEntries = list == null ? List.of() : list;
                if (!mutating) updateSummaryStatus();
            }
            rebuildCards();
            updateRetryButton();
        }));
    }

    private void updateSummaryStatus() {
        var exploration = StructureFinder.exploration();
        var saveState = BackendOperations.state("structure.exploration_save");
        if (exploration != null && exploration.canRetrySave()
                && (saveState.phase() == BackendOperations.Phase.FAILED
                    || saveState.phase() == BackendOperations.Phase.CANCELLED)) {
            status = text("unsaved_failed_banner", BackendOperationText.errorText(saveState.errorCode()));
            statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            showingUnsavedBanner = true;
            return;
        }
        showingUnsavedBanner = false;
        if (allEntries.isEmpty()) {
            status = text(filter == Filter.DELETED ? "empty_deleted" : "empty");
            statusColor = IntegrationSettingsStyle.SECONDARY;
            return;
        }
        long active = allEntries.stream().filter(e -> !e.deleted() && e.mergedInto() == null).count();
        long explored = allEntries.stream().filter(e -> !e.deleted() && e.mergedInto() == null
                && e.status() == StructureExploration.Status.EXPLORED).count();
        long favorites = allEntries.stream().filter(e -> !e.deleted() && e.mergedInto() == null && e.favorite()).count();
        status = text("summary", active, explored, favorites);
        statusColor = IntegrationSettingsStyle.SECONDARY;
    }

    private void retrySave() {
        StructureExploration exploration = StructureFinder.exploration();
        if (exploration == null || mutating) return;
        int mutationGen = ++mutationRequest;
        mutating = true;
        showingUnsavedBanner = false;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateRetryButton();
        exploration.retrySave().whenComplete((ignored, error) -> minecraft.execute(() -> {
            if (mutationGen == mutationRequest) mutating = false;
            if (minecraft.gui.screen() != this) return;
            if (StructureFinder.exploration() != exploration) { loadEntries(); return; }
            if (error != null) {
                showingUnsavedBanner = false;
                status = text("save_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                showingUnsavedBanner = false;
                status = text("save_ok");
                statusColor = IntegrationSettingsStyle.SUCCESS;
                loadEntries();
            }
            updateRetryButton();
        }));
    }

    private void mutateEntry(StructureExploration.Entry entry,
                             java.util.function.Function<StructureExploration, java.util.concurrent.CompletableFuture<StructureExploration.Entry>> op) {
        StructureExploration exploration = StructureFinder.exploration();
        if (exploration == null || mutating) return;
        int mutationGen = ++mutationRequest;
        mutating = true;
        showingUnsavedBanner = false;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        rebuildCards();
        updateRetryButton();
        op.apply(exploration).whenComplete((updated, error) -> minecraft.execute(() -> {
            if (mutationGen == mutationRequest) mutating = false;
            if (minecraft.gui.screen() != this) return;
            if (StructureFinder.exploration() != exploration) { loadEntries(); return; }
            if (error != null) {
                showingUnsavedBanner = false;
                status = text("save_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                rebuildCards();
                updateRetryButton();
            } else {
                loadEntries();
            }
        }));
    }

    private boolean matchesFilter(StructureExploration.Entry entry) {
        if (filter == Filter.DELETED) {
            if (!entry.deleted() && entry.mergedInto() == null) return false;
        } else {
            if (entry.deleted() || entry.mergedInto() != null) return false;
            if (filter == Filter.UNEXPLORED && entry.status() != StructureExploration.Status.UNEXPLORED) return false;
            if (filter == Filter.EXPLORED && entry.status() != StructureExploration.Status.EXPLORED) return false;
            if (filter == Filter.FAVORITE && !entry.favorite()) return false;
        }
        String q = query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return true;
        String name = structureDisplayName(entry.type()).getString().toLowerCase(Locale.ROOT);
        String coords = entry.x() + " " + entry.y() + " " + entry.z();
        return name.contains(q)
                || entry.type().toLowerCase(Locale.ROOT).contains(q)
                || entry.note().toLowerCase(Locale.ROOT).contains(q)
                || coords.contains(q);
    }

    private static Component structureDisplayName(String type) {
        for (var entry : StructureFinderCatalog.entries()) {
            if (entry.id().equals(type)) return entry.name();
        }
        return Component.translatableWithFallback("structure_finder.structure." + type, type);
    }

    private void rebuildCards() {
        for (EntryCard card : cards) card.removeWidgets();
        cards.clear();
        int offset = 0;
        int left = panelLeft + 14;
        int cardWidth = Math.max(1, panelWidth - 38);
        for (StructureExploration.Entry entry : allEntries) {
            if (!matchesFilter(entry)) continue;
            EntryCard card = new EntryCard(entry, left, cardWidth, offset);
            cards.add(card);
            offset += card.height + 6;
        }
        maxScroll = Math.max(0, offset - 6 - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        positionCards();
    }

    private void positionCards() {
        for (EntryCard card : cards) {
            card.setTop(viewportTop + card.offset - (int) Math.round(scroll));
        }
    }

    private void animateScroll() {
        long now = System.nanoTime();
        double elapsed = lastFrame == 0 ? 1.0 / 60 : Math.min(0.1, (now - lastFrame) / 1_000_000_000.0);
        lastFrame = now;
        scroll += (targetScroll - scroll) * (1 - Math.exp(-elapsed * 18));
        if (Math.abs(targetScroll - scroll) < 0.1) scroll = targetScroll;
        positionCards();
    }

    private boolean inViewport(double x, double y) {
        return x >= panelLeft + 10 && x < panelLeft + panelWidth - 10 && y >= viewportTop && y < viewportBottom;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!inViewport(x, y)) return super.mouseScrolled(x, y, horizontal, vertical);
        targetScroll = Math.clamp(targetScroll - vertical * 30 * SparkFixConfig.scrollSensitivity(), 0, maxScroll);
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT
                && filterBtn != null && filterBtn.isMouseOver(event.x(), event.y())) {
            cycleFilter(-1);
            return true;
        }
        if (maxScroll > 0 && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT
                && event.x() >= panelLeft + panelWidth - 13 && event.x() < panelLeft + panelWidth - 5
                && event.y() >= viewportTop && event.y() < viewportBottom) {
            draggingScroll = true;
            moveScrollbar(event.y());
            return true;
        }
        if (!inViewport(event.x(), event.y())) {
            for (EntryCard c : cards) {
                if (c.containsWidget(event.x(), event.y())) return false;
            }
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
        positionCards();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        animateScroll();
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 10, panelWidth, height - 20);
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 14, 18, panelWidth - 28);
        graphics.text(font, IntegrationSettingsStyle.fit(font, status.getString(), panelWidth - 28),
                panelLeft + 14, 64, statusColor, false);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        graphics.enableScissor(panelLeft + 10, viewportTop, panelLeft + panelWidth - 14, viewportBottom);
        if (cards.isEmpty() && !loading) {
            graphics.centeredText(font,
                    IntegrationSettingsStyle.fit(font, text(filter == Filter.DELETED ? "empty_deleted" : "empty").getString(), panelWidth - 36),
                    width / 2, (viewportTop + viewportBottom) / 2 - font.lineHeight / 2, IntegrationSettingsStyle.SECONDARY);
        } else {
            for (EntryCard card : cards) {
                if (card.top + card.height > viewportTop && card.top < viewportBottom) {
                    card.render(graphics, mouseX, mouseY, delta);
                }
            }
        }
        graphics.disableScissor();
        if (maxScroll > 0) {
            int x = panelLeft + panelWidth - 10, thumb = thumbHeight();
            int y = viewportTop + (int) Math.round(scroll / maxScroll * (viewportBottom - viewportTop - thumb));
            graphics.fill(x, viewportTop, x + 2, viewportBottom, 0x30FFFFFF);
            IntegrationSettingsStyle.roundedRect(graphics, x - 1, y, 4, thumb, 4, 0xBFFFFFFF);
        }
        int statusWidth = Math.max(1, panelWidth - 28);
        if (font.width(status) > statusWidth
                && mouseX >= panelLeft + 14 && mouseX < panelLeft + 14 + statusWidth
                && mouseY >= 64 && mouseY < 64 + font.lineHeight) {
            graphics.setTooltipForNextFrame(font, font.split(status, Math.min(panelWidth, 280)), mouseX, mouseY);
        }
    }

    @Override
    public void removed() {
        loadRequest++;
        loading = false;
    }

    @Override
    public void onClose() {
        StructureExploration exploration = StructureFinder.exploration();
        var saveState = BackendOperations.state("structure.exploration_save");
        if (exploration != null && (exploration.canRetrySave() || saveState.loading() || mutating)) {
            minecraft.setScreenAndShow(new UnsavedLeaveScreen());
            return;
        }
        minecraft.setScreenAndShow(parent);
    }

    private final class EntryCard {
        private final StructureExploration.Entry entry;
        private final int x, width, offset, height;
        private int top;
        private final List<Button> buttons = new ArrayList<>();

        EntryCard(StructureExploration.Entry entry, int x, int width, int offset) {
            this.entry = entry;
            this.x = x;
            this.width = width;
            this.offset = offset;
            boolean hasNote = !entry.note().isBlank();
            boolean merged = entry.mergedInto() != null;
            this.height = (hasNote ? 56 : 44) + (merged ? 0 : 24);
            if (!merged) {
                if (entry.deleted()) {
                    var restoreBtn = new SettingsButton(x + 8, 0, Math.min(96, width - 16), 18,
                            text("restore"), () -> mutateEntry(entry, exp -> exp.restore(entry.id())));
                    restoreBtn.active = !mutating;
                    buttons.add(restoreBtn);
                } else {
                    int gap = 4;
                    int avail = Math.max(1, width - 16);
                    int btnW = Math.max(1, (avail - gap * 3) / 4);
                    boolean explored = entry.status() == StructureExploration.Status.EXPLORED;
                    var statusBtn = new SettingsButton(x + 8, 0, btnW, 18,
                            text(explored ? "mark_unexplored" : "mark_explored"),
                            () -> mutateEntry(entry, exp -> exp.update(entry.id(),
                                    explored ? StructureExploration.Status.UNEXPLORED : StructureExploration.Status.EXPLORED,
                                    entry.favorite(), entry.note())));
                    statusBtn.active = !mutating;
                    var favBtn = new SettingsButton(x + 8 + (btnW + gap), 0, btnW, 18,
                            text(entry.favorite() ? "unfavorite" : "favorite"),
                            () -> mutateEntry(entry, exp -> exp.update(entry.id(), entry.status(),
                                    !entry.favorite(), entry.note())));
                    favBtn.active = !mutating;
                    var noteBtn = new SettingsButton(x + 8 + (btnW + gap) * 2, 0, btnW, 18,
                            text("edit_note"),
                            () -> minecraft.setScreenAndShow(new NoteEditorScreen(entry)));
                    noteBtn.active = !mutating;
                    var delBtn = new SettingsButton(x + 8 + (btnW + gap) * 3, 0, Math.max(1, avail - (btnW + gap) * 3), 18,
                            text("delete"),
                            () -> mutateEntry(entry, exp -> exp.deleteExplored(entry.id())));
                    delBtn.active = !mutating && explored;
                    delBtn.setTooltip(Tooltip.create(text(explored ? "delete_hint" : "delete_requires_explored")));
                    buttons.add(statusBtn);
                    buttons.add(favBtn);
                    buttons.add(noteBtn);
                    buttons.add(delBtn);
                }
                for (Button b : buttons) addWidget(b);
            }
        }

        void removeWidgets() {
            for (Button b : buttons) removeWidget(b);
        }

        boolean containsWidget(double mx, double my) {
            for (Button b : buttons) {
                if (b.visible && b.isMouseOver(mx, my)) return true;
            }
            return false;
        }

        void setTop(int y) {
            this.top = y;
            int btnY = y + height - 24;
            for (Button b : buttons) {
                b.setY(btnY);
                b.visible = y + height > viewportTop && y < viewportBottom;
            }
        }

        void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            boolean merged = entry.mergedInto() != null;
            boolean explored = entry.status() == StructureExploration.Status.EXPLORED;
            int bg = entry.favorite() && !entry.deleted()
                    ? IntegrationSettingsStyle.LIST_ROW_SELECTED
                    : IntegrationSettingsStyle.PATCH_ROW;
            IntegrationSettingsStyle.roundedRect(graphics, x, top, width, height, 7, bg);
            int accent = merged ? IntegrationSettingsStyle.DISABLED
                    : entry.deleted() ? IntegrationSettingsStyle.CONTROL_ERROR
                    : explored ? IntegrationSettingsStyle.SUCCESS
                    : StructureFinderHighlight.typeColor(entry.type()) | 0xFF000000;
            graphics.fill(x + 2, top + 6, x + 4, top + height - 6, accent);

            StringBuilder titleLine = new StringBuilder();
            if (entry.favorite()) titleLine.append("★ ");
            titleLine.append(structureDisplayName(entry.type()).getString());
            if (merged) titleLine.append("  [").append(text("badge_merged").getString()).append("]");
            else if (entry.deleted()) titleLine.append("  [").append(text("badge_deleted").getString()).append("]");
            else titleLine.append("  [").append(text(explored ? "status_explored" : "status_unexplored").getString()).append("]");
            graphics.text(font, IntegrationSettingsStyle.fit(font, titleLine.toString(), width - 18),
                    x + 10, top + 7, merged ? IntegrationSettingsStyle.SECONDARY : IntegrationSettingsStyle.TITLE, false);

            String dist = "";
            if (minecraft != null && minecraft.player != null) {
                double dx = entry.x() + 0.5 - minecraft.player.getX();
                double dz = entry.z() + 0.5 - minecraft.player.getZ();
                dist = " · " + Math.round(Math.hypot(dx, dz)) + "m";
            }
            String meta = entry.x() + ", " + entry.y() + ", " + entry.z() + dist
                    + "  ·  " + text("meta_pieces", entry.pieces().size()).getString()
                    + "  ·  " + TIME_FMT.format(Instant.ofEpochMilli(entry.firstSeen()));
            graphics.text(font, IntegrationSettingsStyle.fit(font, meta, width - 18),
                    x + 10, top + 19, IntegrationSettingsStyle.SECONDARY, false);

            if (!entry.note().isBlank()) {
                graphics.text(font, IntegrationSettingsStyle.fit(font,
                                text("note_prefix", entry.note()).getString(), width - 18),
                        x + 10, top + 31, IntegrationSettingsStyle.MUTED, false);
            } else if (merged) {
                graphics.text(font, IntegrationSettingsStyle.fit(font, text("merged_readonly").getString(), width - 18),
                        x + 10, top + 31, IntegrationSettingsStyle.DISABLED, false);
            }

            for (Button b : buttons) {
                b.extractRenderState(graphics, mouseX, mouseY, delta);
            }
        }
    }

    private final class NoteEditorScreen extends Screen {
        private final StructureExploration.Entry entry;
        private EditBox noteInput;
        private int boxLeft, boxTop, boxWidth, boxHeight;

        NoteEditorScreen(StructureExploration.Entry entry) {
            super(text("note_title"));
            this.entry = entry;
        }

        @Override
        protected void init() {
            boxWidth = Math.min(400, Math.max(200, width - 32));
            boxHeight = 114;
            boxLeft = (width - boxWidth) / 2;
            boxTop = (height - boxHeight) / 2;
            int left = boxLeft + 14;
            int innerW = boxWidth - 28;
            noteInput = addRenderableWidget(new SettingsSearchBox(font, left, boxTop + 44, innerW, 20,
                    text("note_hint"), text("note_hint")));
            noteInput.setMaxLength(320);
            noteInput.setValue(entry.note());
            setInitialFocus(noteInput);
            int half = (innerW - 6) / 2;
            addRenderableWidget(new SettingsButton(left, boxTop + boxHeight - 30, half, 20,
                    Component.translatable("gui.spark_fix.collect_players.detail_save"), this::saveNote));
            addRenderableWidget(new SettingsButton(left + half + 6, boxTop + boxHeight - 30, innerW - half - 6, 20,
                    CommonComponents.GUI_CANCEL, this::onClose));
        }

        private void saveNote() {
            String raw = noteInput.getValue();
            StringBuilder clean = new StringBuilder(raw.length());
            raw.codePoints().filter(cp -> !Character.isISOControl(cp)).forEach(clean::appendCodePoint);
            String finalNote = clean.toString().strip();
            if (finalNote.length() > 320) finalNote = finalNote.substring(0, 320);
            minecraft.setScreenAndShow(StructureExplorationScreen.this);
            String noteToSave = finalNote;
            mutateEntry(entry, exp -> exp.update(entry.id(), entry.status(), entry.favorite(), noteToSave));
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                saveNote();
                return true;
            }
            return super.keyPressed(event);
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractBackground(graphics, mouseX, mouseY, delta);
            IntegrationSettingsStyle.sheet(graphics, boxLeft, boxTop, boxWidth, boxHeight);
            IntegrationSettingsStyle.title(graphics, font, title, boxLeft + 14, boxTop + 12, boxWidth - 28);
            String subtitle = structureDisplayName(entry.type()).getString() + " (" + entry.x() + ", " + entry.y() + ", " + entry.z() + ")";
            graphics.text(font, IntegrationSettingsStyle.fit(font, subtitle, boxWidth - 28),
                    boxLeft + 14, boxTop + 28, IntegrationSettingsStyle.SECONDARY, false);
        }

        @Override
        public void onClose() {
            minecraft.setScreenAndShow(StructureExplorationScreen.this);
        }
    }

    private final class UnsavedLeaveScreen extends Screen {
        private int boxLeft, boxTop, boxWidth, boxHeight;
        private Button saveActionBtn;
        private List<FormattedCharSequence> bodyLines = List.of();
        private int bodyColor = IntegrationSettingsStyle.WARNING;

        UnsavedLeaveScreen() {
            super(text("unsaved_leave_title"));
        }

        @Override
        protected void init() {
            clearWidgets();
            boxWidth = Math.min(430, Math.max(240, width - 32));
            int innerW = Math.max(1, boxWidth - 28);
            refreshState(innerW);
            int bodyHeight = Math.max((font.lineHeight + 2) * 5, bodyLines.size() * (font.lineHeight + 2));
            boxHeight = Math.min(height - 24, 34 + bodyHeight + 44);
            boxLeft = (width - boxWidth) / 2;
            boxTop = (height - boxHeight) / 2;

            int left = boxLeft + 14;
            int btnY = boxTop + boxHeight - 30;
            int gap = 6;
            int btnW = Math.max(1, (innerW - gap * 2) / 3);
            int lastW = Math.max(1, innerW - (btnW + gap) * 2);
            saveActionBtn = addRenderableWidget(new SettingsButton(left, btnY, btnW, 20,
                    text("retry_save"), this::retryFromModal));
            addRenderableWidget(new SettingsButton(left + btnW + gap, btnY, btnW, 20,
                    text("unsaved_leave_confirm"), () -> minecraft.setScreenAndShow(parent)));
            addRenderableWidget(new SettingsButton(left + (btnW + gap) * 2, btnY, lastW, 20,
                    CommonComponents.GUI_CANCEL, this::onClose));
            refreshState(innerW);
        }

        @Override
        protected void repositionElements() {
            rebuildWidgets();
        }

        @Override
        public void tick() {
            super.tick();
            refreshState(Math.max(1, boxWidth - 28));
        }

        private void refreshState(int innerW) {
            StructureExploration exploration = StructureFinder.exploration();
            var saveState = BackendOperations.state("structure.exploration_save");
            boolean canRetry = exploration != null && exploration.canRetrySave();
            boolean running = saveState.loading() || mutating;
            boolean failedOrCancelled = saveState.phase() == BackendOperations.Phase.FAILED
                    || saveState.phase() == BackendOperations.Phase.CANCELLED;
            Component body;
            if (running) {
                body = text("unsaved_leave_saving_body");
                bodyColor = IntegrationSettingsStyle.ACCENT;
            } else if (canRetry && failedOrCancelled) {
                body = text("unsaved_leave_failed_body", BackendOperationText.errorText(saveState.errorCode()));
                bodyColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else if (canRetry) {
                body = text("unsaved_leave_pending_body");
                bodyColor = IntegrationSettingsStyle.WARNING;
            } else {
                body = text("save_ok");
                bodyColor = IntegrationSettingsStyle.SUCCESS;
            }
            bodyLines = font.split(body, innerW);
            if (saveActionBtn != null) {
                saveActionBtn.setMessage(text(failedOrCancelled ? "retry_save" : "save_now"));
                saveActionBtn.active = canRetry && !running;
            }
        }

        private void retryFromModal() {
            StructureExploration exploration = StructureFinder.exploration();
            var saveState = BackendOperations.state("structure.exploration_save");
            if (exploration == null || !exploration.canRetrySave() || saveState.loading() || mutating) return;
            minecraft.setScreenAndShow(StructureExplorationScreen.this);
            retrySave();
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractBackground(graphics, mouseX, mouseY, delta);
            IntegrationSettingsStyle.sheet(graphics, boxLeft, boxTop, boxWidth, boxHeight);
            IntegrationSettingsStyle.title(graphics, font, title, boxLeft + 14, boxTop + 12, boxWidth - 28);
            int y = boxTop + 30;
            int maxY = boxTop + boxHeight - 36;
            for (FormattedCharSequence line : bodyLines) {
                if (y + font.lineHeight > maxY) break;
                graphics.text(font, line, boxLeft + 14, y, bodyColor, false);
                y += font.lineHeight + 2;
            }
        }

        @Override
        public void onClose() {
            minecraft.setScreenAndShow(StructureExplorationScreen.this);
        }
    }
}
