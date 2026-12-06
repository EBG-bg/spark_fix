package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** Tag-chip editor for a collected player's personal display names and search aliases. */
final class CollectPlayerAliasEditorScreen extends Screen {
    private static final int ROW_HEIGHT = 24;
    private static final Object MAIN_ENTRY = new Object();
    private static final Object ALIAS_ENTRY = new Object();

    private final Screen parent;
    private final String serverKey;
    private final CollectedPlayerStore.Player player;
    private final CollectPlayers collector = CollectPlayers.get();
    private final List<Tag> mainTags = new ArrayList<>();
    private final List<Tag> aliasTags = new ArrayList<>();
    private final List<AbstractWidget> formWidgets = new ArrayList<>();
    private final List<Chip> chips = new ArrayList<>();
    private final Map<EditBox, Object> inputTags = new IdentityHashMap<>();
    private final Map<Tag, SettingsIconButton> downButtons = new IdentityHashMap<>();
    private EditBox mainEntry;
    private EditBox aliasEntry;
    private SettingsIconButton mainAddButton;
    private SettingsIconButton aliasAddButton;
    private Button clearButton;
    private Button cancelButton;
    private Button saveButton;
    private String pendingMainText = "";
    private String pendingAliasText = "";
    private Object pendingFocus;
    private boolean layoutDirty;
    private boolean loading = true;
    private boolean loadFailed;
    private boolean selectionExpired;
    private boolean saving;
    private int loadRequest;
    private Component status = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private int panelLeft;
    private int panelWidth;
    private int viewportTop;
    private int viewportBottom;
    private int scroll;
    private int maxScroll;
    private boolean draggingScroll;
    private Box mainBox;
    private Box aliasBox;
    private int mainLabelY;
    private int mainHintY;
    private int aliasLabelY;
    private int aliasHintY;
    private long openedAt;

    CollectPlayerAliasEditorScreen(Screen parent, String serverKey, CollectedPlayerStore.View view) {
        super(text("alias_editor_title"));
        this.parent = parent;
        this.serverKey = serverKey;
        this.player = view.player();
        seedTags(view.names());
    }

    private void seedTags(CollectionAliases.Names names) {
        mainTags.clear();
        aliasTags.clear();
        if (names != null) {
            for (String value : names.mainNames()) mainTags.add(new Tag(value));
            for (String value : names.aliases()) aliasTags.add(new Tag(value));
        }
        pendingMainText = "";
        pendingAliasText = "";
    }

    @Override
    protected void init() {
        if (openedAt == 0) {
            openedAt = System.nanoTime();
            loadPersistedNames();
        }
        layoutWidgets();
    }

    @Override
    protected void repositionElements() {
        layoutWidgets();
    }

    private void loadPersistedNames() {
        int generation = ++loadRequest;
        loading = true;
        loadFailed = false;
        selectionExpired = false;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateActionButtons();
        collector.playerNames(serverKey, player).whenComplete((names, error) -> minecraft.execute(() -> {
            if (generation != loadRequest || minecraft.gui.screen() != this) return;
            loading = false;
            if (error != null) {
                Throwable cause = unwrap(error);
                if (cause instanceof CancellationException) {
                    selectionExpired = true;
                    loadFailed = true;
                    status = text("alias_selection_changed");
                    statusColor = IntegrationSettingsStyle.WARNING;
                } else {
                    loadFailed = true;
                    status = text("alias_load_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                    statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                }
            } else {
                loadFailed = false;
                selectionExpired = false;
                seedTags(names == null ? CollectionAliases.EMPTY : names);
                status = Component.empty();
                statusColor = IntegrationSettingsStyle.SECONDARY;
            }
            layoutDirty = true;
            updateActionButtons();
        }));
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private void layoutWidgets() {
        Object focusTarget = pendingFocus != null ? pendingFocus : inputTags.get(getFocused());
        Map<Object, EditBox> previousInputs = new IdentityHashMap<>();
        inputTags.forEach((input, tag) -> previousInputs.put(tag, input));
        pendingFocus = null;
        clearWidgets();
        formWidgets.clear();
        inputTags.clear();
        downButtons.clear();
        chips.clear();
        layoutDirty = false;

        panelWidth = Math.min(700, Math.max(240, width - 24));
        panelLeft = (width - panelWidth) / 2;
        viewportTop = 66;
        boolean compactFooter = panelWidth < 260;
        int footerY = height - (compactFooter ? 56 : 36);
        viewportBottom = Math.max(viewportTop + 24, footerY - 22);
        int boxX = panelLeft + 14;
        int boxWidth = Math.max(1, panelWidth - 52);

        mainLabelY = viewportTop;
        mainHintY = mainLabelY + 12;
        mainBox = layoutTags(true, boxX, mainHintY + 13, boxWidth, previousInputs);
        aliasLabelY = mainBox.y + mainBox.height + 14;
        aliasHintY = aliasLabelY + 12;
        aliasBox = layoutTags(false, boxX, aliasHintY + 13, boxWidth, previousInputs);
        maxScroll = Math.max(0, aliasBox.y + aliasBox.height + 10 - viewportBottom);
        scroll = Math.clamp(scroll, 0, maxScroll);

        EditBox focus = null;
        for (var entry : inputTags.entrySet()) {
            if (entry.getValue() == focusTarget) {
                focus = entry.getKey();
                break;
            }
        }
        if (focus != null) {
            if (focus.getY() - scroll < viewportTop + 4) scroll = focus.getY() - viewportTop - 4;
            if (focus.getBottom() - scroll > viewportBottom - 4) scroll = focus.getBottom() - viewportBottom + 4;
            scroll = Math.clamp(scroll, 0, maxScroll);
        }
        for (AbstractWidget widget : formWidgets) widget.setY(widget.getY() - scroll);

        if (compactFooter) {
            int half = Math.max(1, (panelWidth - 32) / 2);
            clearButton = addRenderableWidget(new SettingsButton(panelLeft + 14, footerY, half, 18,
                    text("alias_clear"), this::clearAll));
            cancelButton = addRenderableWidget(new SettingsButton(panelLeft + 14 + half + 4, footerY,
                    Math.max(1, panelWidth - 28 - half - 4), 18,
                    Component.translatable("config.spark_fix.cancel"), this::onClose));
            saveButton = addRenderableWidget(new SettingsButton(panelLeft + 14, footerY + 22,
                    Math.max(1, panelWidth - 28), 20, saveButtonLabel(), this::onPrimaryAction));
        } else {
            int gap = 6;
            int contentWidth = Math.max(1, panelWidth - 28);
            int btnWidth = Math.min(104, Math.max(1, (contentWidth - gap * 2) / 3));
            clearButton = addRenderableWidget(new SettingsButton(panelLeft + 14, footerY, btnWidth, 20,
                    text("alias_clear"), this::clearAll));
            int rightStart = panelLeft + panelWidth - 14 - btnWidth * 2 - gap;
            cancelButton = addRenderableWidget(new SettingsButton(rightStart, footerY, btnWidth, 20,
                    Component.translatable("config.spark_fix.cancel"), this::onClose));
            saveButton = addRenderableWidget(new SettingsButton(rightStart + btnWidth + gap, footerY, btnWidth, 20,
                    saveButtonLabel(), this::onPrimaryAction));
        }
        clearButton.setTooltip(Tooltip.create(text("alias_clear_hint")));

        updateActionButtons();
        if (focus != null) {
            if (getFocused() != focus) setFocused(focus);
        } else if (!children().contains(getFocused())) {
            setFocused(null);
        }
    }

    private Component saveButtonLabel() {
        if (loadFailed && !selectionExpired) return Component.translatable("config.spark_fix.operation.retry");
        return text("detail_save");
    }

    private Box layoutTags(boolean main, int x, int y, int boxWidth, Map<Object, EditBox> previousInputs) {
        int cursorX = x;
        int cursorY = y;
        int right = x + boxWidth;
        List<Tag> tags = main ? mainTags : aliasTags;
        int buttonReserve = main ? 40 : 22;
        for (Tag tag : tags) {
            int chipWidth = Math.min(boxWidth, Math.min(280, Math.max(92, font.width(tag.text) + buttonReserve + 12)));
            if (cursorX > x && cursorX + chipWidth > right) {
                cursorX = x;
                cursorY += ROW_HEIGHT + 6;
            }
            addTagInput(tag, main, cursorX, cursorY, chipWidth, previousInputs.get(tag));
            cursorX += chipWidth + 6;
        }
        if (cursorX > x && cursorX + Math.min(boxWidth, 120) > right) {
            cursorX = x;
            cursorY += ROW_HEIGHT + 6;
        }
        Object entryKey = main ? MAIN_ENTRY : ALIAS_ENTRY;
        String entryText = main ? pendingMainText : pendingAliasText;
        Component hint = text(main ? "alias_main_input" : "alias_search_input");
        EditBox entry = input(cursorX, cursorY + 6, Math.max(1, right - cursorX - 2), entryText, hint, previousInputs.get(entryKey));
        entry.setHint(hint.copy().withColor(0xB8C7DC));
        entry.setResponder(value -> {
            if (main) pendingMainText = value;
            else pendingAliasText = value;
            clearErrorStatus();
        });
        inputTags.put(entry, entryKey);
        if (main) mainEntry = entry;
        else aliasEntry = entry;

        int addX = x + boxWidth + 6;
        int addY = cursorY + 3;
        SettingsIconButton addBtn = icon(addX, addY, SettingsIconButton.Icon.ADD,
                text(main ? "alias_main_add" : "alias_search_add"), () -> {
                    if (main) {
                        if (!pendingMainText.isBlank()) commitEntry(true);
                        else addBlankTag(true);
                    } else {
                        if (!pendingAliasText.isBlank()) commitEntry(false);
                        else addBlankTag(false);
                    }
                });
        if (main) mainAddButton = addBtn;
        else aliasAddButton = addBtn;

        int boxHeight = Math.max(34, cursorY + ROW_HEIGHT + 6 - y);
        return new Box(x, y, boxWidth, boxHeight);
    }

    private void addTagInput(Tag tag, boolean main, int x, int y, int tagWidth, EditBox previous) {
        chips.add(new Chip(tag, main, x, y, tagWidth));
        int buttonReserve = main ? 40 : 22;
        EditBox input = input(x + 4, y + 7, Math.max(1, tagWidth - buttonReserve - 4), tag.text,
                text(main ? "alias_main_label" : "alias_search_label"), previous);
        input.setTextColor(main ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.SECONDARY);
        input.setHint(Component.translatable("config.spark_fix.litematica_tag_empty").withColor(0xB8C7DC));
        input.setResponder(value -> {
            tag.text = value;
            clearErrorStatus();
            layoutDirty = true;
        });
        inputTags.put(input, tag);
        if (main) {
            SettingsIconButton down = icon(x + tagWidth - 38, y + 3, SettingsIconButton.Icon.DOWN,
                    text("alias_move_to_search"), () -> moveMainToAlias(tag));
            downButtons.put(tag, down);
        }
        icon(x + tagWidth - 20, y + 3, SettingsIconButton.Icon.REMOVE,
                text(main ? "alias_main_remove" : "alias_search_remove"), () -> removeTag(main, tag));
    }

    private EditBox input(int x, int y, int inputWidth, String value, Component label, EditBox previous) {
        EditBox input = previous;
        if (input == null) {
            input = new EditBox(font, x, y, inputWidth, Math.max(10, font.lineHeight + 1), label) {
                @Override
                public boolean isMouseOver(double mouseX, double mouseY) {
                    return inViewport(mouseX, mouseY) && super.isMouseOver(mouseX, mouseY);
                }

                @Override
                public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
                    super.extractWidgetRenderState(graphics, mouseX, mouseY, tick);
                    IntegrationSettingsStyle.underline(graphics, this, isMouseOver(mouseX, mouseY), false);
                }
            };
            input.setMaxLength(CollectionAliases.MAX_LENGTH);
            input.setBordered(false);
            input.setTextShadow(false);
            input.setValue(value);
        } else {
            input.setPosition(x, y);
            input.setWidth(inputWidth);
            input.setMessage(label);
            if (!input.getValue().equals(value)) input.setValue(value);
            input.setCursorPosition(input.getCursorPosition());
        }
        formWidgets.add(input);
        addWidget(input);
        return input;
    }

    private SettingsIconButton icon(int x, int y, SettingsIconButton.Icon icon, Component label, Runnable action) {
        SettingsIconButton button = new SettingsIconButton(x, y, 18, icon, label, action) {
            @Override
            public boolean isMouseOver(double mouseX, double mouseY) {
                return inViewport(mouseX, mouseY) && super.isMouseOver(mouseX, mouseY);
            }

            @Override
            protected int enabledColor() {
                return icon == Icon.ADD ? IntegrationSettingsStyle.ACCENT : IntegrationSettingsStyle.SECONDARY;
            }
        };
        formWidgets.add(button);
        addWidget(button);
        return button;
    }

    private void clearErrorStatus() {
        if (!loading && !saving && !loadFailed && !selectionExpired) {
            status = Component.empty();
            statusColor = IntegrationSettingsStyle.SECONDARY;
        }
    }

    private boolean canEdit() {
        return !loading && !saving && !loadFailed && !selectionExpired;
    }

    private void addBlankTag(boolean main) {
        if (!canEdit()) return;
        List<Tag> list = main ? mainTags : aliasTags;
        if (list.size() >= CollectionAliases.MAX_NAMES) {
            showError(BackendOperationText.errorText("ALIAS_LIMIT"));
            return;
        }
        Tag created = new Tag("");
        list.add(created);
        pendingFocus = created;
        clearErrorStatus();
        layoutDirty = true;
    }

    private void commitEntry(boolean main) {
        if (!canEdit()) return;
        String raw = (main ? pendingMainText : pendingAliasText).strip();
        if (raw.isEmpty()) return;
        if (raw.length() > CollectionAliases.MAX_LENGTH || raw.codePoints().anyMatch(Character::isISOControl)) {
            showError(BackendOperationText.errorText("ALIAS_INVALID"));
            return;
        }
        List<Tag> list = main ? mainTags : aliasTags;
        if (list.size() >= CollectionAliases.MAX_NAMES) {
            showError(BackendOperationText.errorText("ALIAS_LIMIT"));
            return;
        }
        list.add(new Tag(raw));
        if (main) pendingMainText = "";
        else pendingAliasText = "";
        pendingFocus = main ? MAIN_ENTRY : ALIAS_ENTRY;
        clearErrorStatus();
        layoutDirty = true;
    }

    private void moveMainToAlias(Tag tag) {
        if (!canEdit()) return;
        if (aliasTags.size() >= CollectionAliases.MAX_NAMES) {
            showError(BackendOperationText.errorText("ALIAS_LIMIT"));
            return;
        }
        if (mainTags.remove(tag)) {
            aliasTags.add(tag);
            pendingFocus = tag;
            clearErrorStatus();
            layoutDirty = true;
        }
    }

    private void removeTag(boolean main, Tag tag) {
        if (!canEdit()) return;
        if ((main ? mainTags : aliasTags).remove(tag)) {
            clearErrorStatus();
            layoutDirty = true;
        }
    }

    private void clearAll() {
        if (!canEdit()) return;
        mainTags.clear();
        aliasTags.clear();
        pendingMainText = "";
        pendingAliasText = "";
        clearErrorStatus();
        layoutDirty = true;
    }

    private void showError(Component message) {
        status = message;
        statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
    }

    private void updateActionButtons() {
        boolean editable = canEdit();
        if (mainEntry != null) mainEntry.setEditable(editable);
        if (aliasEntry != null) aliasEntry.setEditable(editable);
        for (var entry : inputTags.entrySet()) {
            entry.getKey().setEditable(editable);
        }
        if (mainAddButton != null) mainAddButton.active = editable && mainTags.size() < CollectionAliases.MAX_NAMES;
        if (aliasAddButton != null) aliasAddButton.active = editable && aliasTags.size() < CollectionAliases.MAX_NAMES;
        boolean canMove = editable && aliasTags.size() < CollectionAliases.MAX_NAMES;
        for (SettingsIconButton btn : downButtons.values()) {
            btn.active = canMove;
        }
        if (clearButton != null) {
            clearButton.active = editable && (!mainTags.isEmpty() || !aliasTags.isEmpty()
                    || !pendingMainText.isBlank() || !pendingAliasText.isBlank());
        }
        if (cancelButton != null) cancelButton.active = !saving;
        if (saveButton != null) {
            saveButton.setMessage(saveButtonLabel());
            saveButton.active = (loadFailed && !selectionExpired && !loading) || editable;
        }
    }

    private void onPrimaryAction() {
        if (loadFailed && !selectionExpired) {
            loadPersistedNames();
            return;
        }
        commitAndSave();
    }

    private void commitAndSave() {
        if (!canEdit()) return;
        List<String> mains = collectGroup(mainTags, pendingMainText);
        if (mains == null) return;
        List<String> aliases = collectGroup(aliasTags, pendingAliasText);
        if (aliases == null) return;
        if (!pendingMainText.isBlank() && mainTags.size() < CollectionAliases.MAX_NAMES) {
            mainTags.add(new Tag(pendingMainText.strip()));
            pendingMainText = "";
            layoutDirty = true;
        }
        if (!pendingAliasText.isBlank() && aliasTags.size() < CollectionAliases.MAX_NAMES) {
            aliasTags.add(new Tag(pendingAliasText.strip()));
            pendingAliasText = "";
            layoutDirty = true;
        }

        saving = true;
        status = text("stamp_saving");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateActionButtons();
        collector.setPlayerNames(serverKey, player, mains, aliases).whenComplete((saved, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            saving = false;
            if (error != null) {
                Throwable cause = unwrap(error);
                if (cause instanceof CancellationException) {
                    selectionExpired = true;
                    status = text("alias_selection_changed");
                    statusColor = IntegrationSettingsStyle.WARNING;
                } else {
                    String code = BackendOperations.errorCode(error);
                    status = text("alias_save_failed", BackendOperationText.errorText(code));
                    statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                }
                updateActionButtons();
            } else {
                minecraft.setScreenAndShow(parent);
            }
        }));
    }

    private List<String> collectGroup(List<Tag> tags, String pending) {
        List<String> result = new ArrayList<>(tags.size() + 1);
        for (Tag tag : tags) {
            String trimmed = tag.text.strip();
            if (trimmed.isEmpty()) continue;
            if (trimmed.length() > CollectionAliases.MAX_LENGTH || trimmed.codePoints().anyMatch(Character::isISOControl)) {
                showError(BackendOperationText.errorText("ALIAS_INVALID"));
                return null;
            }
            result.add(trimmed);
        }
        String extra = pending.strip();
        if (!extra.isEmpty()) {
            if (extra.length() > CollectionAliases.MAX_LENGTH || extra.codePoints().anyMatch(Character::isISOControl)) {
                showError(BackendOperationText.errorText("ALIAS_INVALID"));
                return null;
            }
            result.add(extra);
        }
        if (result.size() > CollectionAliases.MAX_NAMES) {
            showError(BackendOperationText.errorText("ALIAS_LIMIT"));
            return null;
        }
        return result;
    }

    private Component previewDisplayName() {
        List<String> previewMains = new ArrayList<>();
        for (Tag tag : mainTags) {
            String trimmed = tag.text.strip();
            if (!trimmed.isEmpty()) previewMains.add(trimmed);
        }
        String extra = pendingMainText.strip();
        if (!extra.isEmpty()) previewMains.add(extra);
        if (!previewMains.isEmpty()) {
            return CollectedDisplayText.label(String.join(" / ", previewMains));
        }
        return player.name().isEmpty() ? text("unknown_head_owner") : Component.literal(player.name());
    }

    @Override
    public void onClose() {
        if (!saving) minecraft.setScreenAndShow(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (layoutDirty) layoutWidgets();
        else updateActionButtons();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (layoutDirty) layoutWidgets();
        if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
            if (getFocused() == mainEntry) {
                commitEntry(true);
                return true;
            }
            if (getFocused() == aliasEntry) {
                commitEntry(false);
                return true;
            }
            if (getFocused() instanceof EditBox input && inputTags.containsKey(input)) {
                pendingFocus = inputTags.get(input);
                layoutDirty = true;
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (layoutDirty) layoutWidgets();
        return super.charTyped(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (layoutDirty) layoutWidgets();
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && maxScroll > 0
                && click.y() >= viewportTop && click.y() < viewportBottom
                && click.x() >= panelLeft + panelWidth - 8 && click.x() < panelLeft + panelWidth) {
            draggingScroll = true;
            scrollTo(click.y());
            return true;
        }
        if (super.mouseClicked(click, doubled)) return true;
        if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT || !inViewport(click.x(), click.y())) return false;
        for (Chip chip : chips) {
            if (click.x() < chip.x || click.x() >= chip.x + chip.width
                    || click.y() < chip.y - scroll || click.y() >= chip.y - scroll + ROW_HEIGHT) continue;
            for (var entry : inputTags.entrySet()) {
                if (entry.getValue() != chip.tag) continue;
                setFocused(entry.getKey());
                entry.getKey().onClick(click, doubled);
                setDragging(true);
                return true;
            }
        }
        if (mainBox != null && click.x() >= mainBox.x && click.x() < mainBox.x + mainBox.width
                && click.y() >= mainBox.y - scroll && click.y() < mainBox.y - scroll + mainBox.height) {
            setFocused(mainEntry);
            mainEntry.moveCursorToEnd(false);
            return true;
        }
        if (aliasBox != null && click.x() >= aliasBox.x && click.x() < aliasBox.x + aliasBox.width
                && click.y() >= aliasBox.y - scroll && click.y() < aliasBox.y - scroll + aliasBox.height) {
            setFocused(aliasEntry);
            aliasEntry.moveCursorToEnd(false);
            return true;
        }
        return false;
    }

    private boolean inViewport(double x, double y) {
        return x >= panelLeft + 8 && x < panelLeft + panelWidth - 8
                && y >= viewportTop && y < viewportBottom;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (!inViewport(mouseX, mouseY)) return false;
        int next = Math.clamp(scroll - (int) Math.round(vertical * 24 * SparkFixConfig.collectionScroll()), 0, maxScroll);
        applyScroll(next);
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (!draggingScroll) return super.mouseDragged(event, deltaX, deltaY);
        scrollTo(event.y());
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (!draggingScroll) return super.mouseReleased(event);
        draggingScroll = false;
        return true;
    }

    private void scrollTo(double mouseY) {
        int thumb = IntegrationSettingsStyle.scrollThumbHeight(viewportTop, viewportBottom, maxScroll);
        double travel = Math.max(1, viewportBottom - viewportTop - thumb);
        double fraction = Math.clamp((mouseY - viewportTop - thumb / 2.0) / travel, 0, 1);
        applyScroll((int) Math.round(maxScroll * fraction));
    }

    private void applyScroll(int next) {
        if (next == scroll) return;
        int delta = scroll - next;
        scroll = next;
        for (AbstractWidget widget : formWidgets) widget.setY(widget.getY() + delta);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        if (layoutDirty) layoutWidgets();
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        float progress = Math.clamp((System.nanoTime() - openedAt) / 140_000_000f, 0, 1);
        int color = IntegrationSettingsStyle.blend(IntegrationSettingsStyle.PANEL, IntegrationSettingsStyle.SHEET,
                progress * progress * (3 - 2 * progress));
        IntegrationSettingsStyle.roundedRect(graphics, panelLeft, 10, panelWidth, height - 20, 12, color);
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 14, 20, panelWidth - 28);

        Component account = player.name().isEmpty() ? text("unknown_head_owner") : Component.literal(player.name());
        Component subtitle = text("alias_account_subtitle", account);
        graphics.text(font, IntegrationSettingsStyle.fit(font, subtitle.getString(), panelWidth - 28),
                panelLeft + 14, 34, IntegrationSettingsStyle.SECONDARY, false);

        Component preview = text("alias_preview_line", previewDisplayName());
        graphics.text(font, CollectedDisplayText.fit(font, preview, panelWidth - 28),
                panelLeft + 14, 47, IntegrationSettingsStyle.TITLE, false);
        graphics.fill(panelLeft + 14, viewportTop - 4, panelLeft + panelWidth - 14, viewportTop - 3,
                IntegrationSettingsStyle.DIVIDER);

        graphics.enableScissor(panelLeft + 8, viewportTop, panelLeft + panelWidth - 8, viewportBottom);
        for (Chip chip : chips) {
            int chipY = chip.y - scroll;
            if (chipY + ROW_HEIGHT < viewportTop || chipY > viewportBottom) continue;
            IntegrationSettingsStyle.roundedRect(graphics, chip.x, chipY, chip.width, ROW_HEIGHT, 6,
                    chip.main ? IntegrationSettingsStyle.LIST_ROW_SELECTED : IntegrationSettingsStyle.LIST_ROW);
        }
        Component mainHeading = text("alias_section_count", text("alias_main_label"), mainTags.size(), CollectionAliases.MAX_NAMES);
        graphics.text(font, IntegrationSettingsStyle.fit(font, mainHeading.getString(), mainBox.width),
                mainBox.x, mainLabelY - scroll + 1, IntegrationSettingsStyle.ACCENT, false);
        graphics.text(font, IntegrationSettingsStyle.fit(font, text("alias_main_hint").getString(), mainBox.width),
                mainBox.x, mainHintY - scroll + 1, IntegrationSettingsStyle.MUTED, false);

        Component aliasHeading = text("alias_section_count", text("alias_search_label"), aliasTags.size(), CollectionAliases.MAX_NAMES);
        graphics.text(font, IntegrationSettingsStyle.fit(font, aliasHeading.getString(), aliasBox.width),
                aliasBox.x, aliasLabelY - scroll + 1, IntegrationSettingsStyle.ACCENT, false);
        graphics.text(font, IntegrationSettingsStyle.fit(font, text("alias_search_hint").getString(), aliasBox.width),
                aliasBox.x, aliasHintY - scroll + 1, IntegrationSettingsStyle.MUTED, false);
        graphics.disableScissor();

        IntegrationSettingsStyle.scrollbar(graphics, panelLeft + panelWidth - 5,
                viewportTop, viewportBottom, maxScroll, scroll);
        graphics.fill(panelLeft + 14, viewportBottom + 3, panelLeft + panelWidth - 14, viewportBottom + 4,
                IntegrationSettingsStyle.DIVIDER);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.enableScissor(panelLeft + 8, viewportTop, panelLeft + panelWidth - 8, viewportBottom);
        for (AbstractWidget widget : formWidgets) {
            if (widget.getBottom() > viewportTop && widget.getY() < viewportBottom) {
                widget.extractRenderState(graphics, mouseX, mouseY, partialTick);
            }
        }
        graphics.disableScissor();

        if (!status.getString().isEmpty()) {
            graphics.text(font, IntegrationSettingsStyle.fit(font, status.getString(), panelWidth - 28),
                    panelLeft + 14, viewportBottom + 8, statusColor, false);
        }
    }

    private static final class Tag {
        String text;
        Tag(String text) { this.text = text; }
    }

    private record Box(int x, int y, int width, int height) { }
    private record Chip(Tag tag, boolean main, int x, int y, int width) { }
}
