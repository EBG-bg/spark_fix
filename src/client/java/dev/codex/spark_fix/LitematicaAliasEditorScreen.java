// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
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
import java.util.function.Consumer;

/** A primary-name field and free-standing alias tags sharing an unsaved draft. */
final class LitematicaAliasEditorScreen extends ThemedScreen {
    private static final int ROW_HEIGHT = 24;
    private static final Object MAIN_ENTRY = new Object();

    private final Screen parent;
    private final Consumer<Names> committed;
    private final Component optionName;
    private final LitematicaNameDraft draft;
    private final List<AbstractWidget> formWidgets = new ArrayList<>();
    private final List<Chip> chips = new ArrayList<>();
    private final Map<EditBox, Object> inputTags = new IdentityHashMap<>();
    private final Map<LitematicaNameDraft.Tag, SettingsIconButton> downButtons = new IdentityHashMap<>();
    private EditBox mainEntry;
    private String pendingMainText = "";
    private Object pendingFocus;
    private boolean layoutDirty;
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
    private int aliasLabelY;
    private long openedAt;

    LitematicaAliasEditorScreen(Screen parent, VanillaLitematicaSettingsScreen.Option option,
                               List<String> names, List<String> aliases, Consumer<Names> committed) {
        super(Component.translatable("config.spark_fix.litematica_alias_title"));
        this.parent = parent;
        this.committed = committed;
        this.optionName = Component.literal(option.name());
        this.draft = new LitematicaNameDraft(option.name(), names, aliases);
    }

    @Override
    protected void init() {
        if (openedAt == 0) openedAt = System.nanoTime();
        layoutWidgets();
    }

    @Override protected void repositionElements() { layoutWidgets(); }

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

        panelWidth = Math.min(900, Math.max(1, width - 24));
        panelLeft = (width - panelWidth) / 2;
        viewportTop = 56;
        boolean compactFooter = panelWidth < 220;
        int footerY = height - (compactFooter ? 55 : 36);
        viewportBottom = Math.max(viewportTop + 1, footerY - (compactFooter ? 10 : 12));
        int boxX = panelLeft + 12;
        int boxWidth = Math.max(1, panelWidth - 50);

        mainLabelY = viewportTop;
        mainBox = layoutTags(true, boxX, mainLabelY + 17, boxWidth, previousInputs);
        aliasLabelY = mainBox.y + mainBox.height + 14;
        aliasBox = layoutTags(false, boxX, aliasLabelY + 17, Math.max(1, panelWidth - 36), previousInputs);
        maxScroll = Math.max(0, aliasBox.y + aliasBox.height + 8 - viewportBottom);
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
        updateMoveButtons();

        if (compactFooter) {
            int buttonWidth = Math.max(1, panelWidth - 24);
            int buttonX = panelLeft + (panelWidth - buttonWidth) / 2;
            addRenderableWidget(new SettingsButton(buttonX, footerY, buttonWidth, 20,
                    Component.translatable("config.spark_fix.cancel"), this::onClose));
            addRenderableWidget(new SettingsButton(buttonX, footerY + 24, buttonWidth, 20,
                    Component.translatable("config.spark_fix.done"), this::commitAndClose));
        } else {
            int buttonWidth = Math.min(96, (panelWidth - 30) / 2);
            int buttonX = panelLeft + (panelWidth - buttonWidth * 2 - 6) / 2;
            addRenderableWidget(new SettingsButton(buttonX, footerY, buttonWidth, 20,
                    Component.translatable("config.spark_fix.cancel"), this::onClose));
            addRenderableWidget(new SettingsButton(buttonX + buttonWidth + 6, footerY, buttonWidth, 20,
                    Component.translatable("config.spark_fix.done"), this::commitAndClose));
        }
        if (focus != null) {
            if (getFocused() != focus) setFocused(focus);
        } else if (!children().contains(getFocused())) setFocused(null);
    }

    private Box layoutTags(boolean main, int x, int y, int boxWidth, Map<Object, EditBox> previousInputs) {
        int cursorX = x;
        int cursorY = y;
        int right = x + boxWidth;
        List<LitematicaNameDraft.Tag> tags = main ? draft.main : draft.aliases;
        for (int i = 0; i < tags.size(); i++) {
            LitematicaNameDraft.Tag tag = tags.get(i);
            int chipWidth = Math.min(boxWidth, Math.min(280, Math.max(78, font.width(tag.text) + 30)));
            int addSpace = !main && i == tags.size() - 1 ? 24 : 0;
            if (addSpace != 0) {
                chipWidth = Math.min(chipWidth, Math.max(1, boxWidth - addSpace));
                int remaining = right - cursorX - addSpace;
                if (remaining >= Math.min(chipWidth, font.width(tag.text) + 24)) chipWidth = Math.min(chipWidth, remaining);
            }
            if (cursorX > x && cursorX + chipWidth + addSpace > right) {
                cursorX = x;
                cursorY += ROW_HEIGHT + 6;
            }
            addTagInput(tag, main, cursorX, cursorY, chipWidth, previousInputs.get(tag));
            cursorX += chipWidth + 6;
        }
        if (main) {
            if (cursorX > x && cursorX + Math.min(boxWidth, 100) > right) {
                cursorX = x;
                cursorY += ROW_HEIGHT + 6;
            }
            mainEntry = input(cursorX, cursorY + 6, Math.max(1, right - cursorX - 2),
                    pendingMainText, Component.translatable("config.spark_fix.litematica_name_new"),
                    previousInputs.get(MAIN_ENTRY));
            mainEntry.setHint(Component.translatable("config.spark_fix.litematica_name_new").withColor(IntegrationSettingsStyle.SECONDARY));
            mainEntry.setResponder(value -> pendingMainText = value);
            inputTags.put(mainEntry, MAIN_ENTRY);
        }
        int addX = x + boxWidth + 6;
        int addY = cursorY + 2;
        if (!main) {
            // Keep the alias action beside the tags, including when the list is empty.
            if (cursorX + 18 > right) {
                cursorX = x;
                cursorY += ROW_HEIGHT + 6;
            }
            addX = cursorX;
            addY = cursorY + 3;
        }
        int boxHeight = Math.max(main ? 42 : ROW_HEIGHT, cursorY + ROW_HEIGHT + (main ? 8 : 0) - y);
        icon(addX, addY, SettingsIconButton.Icon.ADD,
                Component.translatable(main ? "config.spark_fix.litematica_name_add"
                        : "config.spark_fix.litematica_alias_add"),
                () -> {
                    if (main && !pendingMainText.isBlank()) commitMainEntry();
                    else addTag(main);
                });
        return new Box(x, y, boxWidth, boxHeight);
    }

    private void addTagInput(LitematicaNameDraft.Tag tag, boolean main, int x, int y, int tagWidth, EditBox previous) {
        chips.add(new Chip(tag, main, x, y, tagWidth));
        EditBox input = input(x, y + 7, Math.max(1, tagWidth - 22), tag.text,
                Component.translatable(main ? "config.spark_fix.litematica_alias_main"
                        : "config.spark_fix.litematica_alias_aliases"), previous);
        input.setTextColor(main ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.SECONDARY);
        input.setHint(Component.translatable("config.spark_fix.litematica_tag_empty").withColor(IntegrationSettingsStyle.SECONDARY));
        input.setResponder(value -> {
            tag.text = value;
            layoutDirty = true;
        });
        inputTags.put(input, tag);
        SettingsIconButton button = icon(x + tagWidth - 20, y + 3,
                main ? SettingsIconButton.Icon.DOWN : SettingsIconButton.Icon.REMOVE,
                Component.translatable(main ? "config.spark_fix.litematica_name_move"
                        : "config.spark_fix.litematica_alias_remove"),
                () -> {
                    if (main) moveMainToAlias(tag);
                    else removeAlias(tag);
                });
        if (main) downButtons.put(tag, button);
    }

    private EditBox input(int x, int y, int inputWidth, String value, Component label, EditBox previous) {
        EditBox input = previous;
        if (input == null) {
            input = new EditBox(font, x, y, inputWidth, Math.max(10, font.lineHeight + 1), label) {
                @Override public boolean isMouseOver(double mouseX, double mouseY) {
                    return inViewport(mouseX, mouseY) && super.isMouseOver(mouseX, mouseY);
                }

                @Override public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
                    super.extractWidgetRenderState(graphics, mouseX, mouseY, tick);
                    IntegrationSettingsStyle.underline(graphics, this, isMouseOver(mouseX, mouseY), false);
                }
            };
            input.setMaxLength(128);
            IntegrationSettingsStyle.textField(input);
            input.setValue(value);
        } else {
            // Retain the native selection, clipboard handling and IME state while tags reflow.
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
            @Override public boolean isMouseOver(double mouseX, double mouseY) {
                return inViewport(mouseX, mouseY) && super.isMouseOver(mouseX, mouseY);
            }

            @Override protected int enabledColor() {
                return icon == Icon.ADD ? IntegrationSettingsStyle.ACCENT_INK : IntegrationSettingsStyle.SECONDARY;
            }
        };
        formWidgets.add(button);
        addWidget(button);
        return button;
    }

    private void addTag(boolean main) {
        pendingFocus = draft.add(main);
        layoutDirty = true;
    }

    private void moveMainToAlias(LitematicaNameDraft.Tag tag) {
        if (draft.moveToAliases(tag)) {
            pendingFocus = tag;
            layoutDirty = true;
        }
    }

    private void removeAlias(LitematicaNameDraft.Tag tag) {
        if (draft.aliases.remove(tag)) layoutDirty = true;
    }

    private void commitMainEntry() {
        String value = pendingMainText.trim();
        if (value.isEmpty()) return;
        draft.add(true).text = value;
        pendingMainText = "";
        pendingFocus = MAIN_ENTRY;
        layoutDirty = true;
    }

    private void updateMoveButtons() {
        downButtons.forEach((tag, button) -> {
            button.active = draft.canMove(tag);
            button.visible = button.active;
        });
    }

    private void commitAndClose() {
        if (!pendingMainText.isBlank()) commitMainEntry();
        committed.accept(new Names(draft.mainNames(), draft.searchAliases()));
        minecraft.setScreenAndShow(parent);
    }

    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    @Override
    public void tick() {
        super.tick();
        if (layoutDirty) layoutWidgets();
        updateMoveButtons();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (layoutDirty) layoutWidgets();
        if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
            if (getFocused() == mainEntry) {
                commitMainEntry();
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
                // The entire tag is clickable, not only its short text baseline.
                setFocused(entry.getKey());
                entry.getKey().onClick(click, doubled);
                setDragging(true);
                return true;
            }
        }
        if (click.x() >= mainBox.x && click.x() < mainBox.x + mainBox.width
                && click.y() >= mainBox.y - scroll && click.y() < mainBox.y - scroll + mainBox.height) {
            setFocused(mainEntry);
            mainEntry.moveCursorToEnd(false);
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
        int next = Math.clamp(scroll - (int) Math.round(vertical * 24 * SparkFixConfig.scrollSensitivity()), 0, maxScroll);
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
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 12, 21, panelWidth - 24);
        graphics.text(font, IntegrationSettingsStyle.fit(font, optionName.getString(), panelWidth - 24),
                panelLeft + 12, 36, IntegrationSettingsStyle.SECONDARY, false);
        graphics.enableScissor(panelLeft + 8, viewportTop, panelLeft + panelWidth - 8, viewportBottom);
        label(graphics, mainBox.x, mainLabelY - scroll, mainBox.width,
                Component.translatable("config.spark_fix.litematica_alias_main"));
        label(graphics, aliasBox.x, aliasLabelY - scroll, aliasBox.width,
                Component.translatable("config.spark_fix.litematica_alias_aliases"));
        graphics.disableScissor();
        IntegrationSettingsStyle.scrollbar(graphics, panelLeft + panelWidth - 5,
                viewportTop, viewportBottom, maxScroll, scroll);
    }

    private void label(GuiGraphicsExtractor graphics, int x, int y, int availableWidth, Component text) {
        graphics.text(font, IntegrationSettingsStyle.fit(font, text.getString(), availableWidth),
                x, y + 2, IntegrationSettingsStyle.ACCENT_INK, false);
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
    }

    record Names(List<String> mainNames, List<String> aliases) { }
    private record Box(int x, int y, int width, int height) { }
    private record Chip(LitematicaNameDraft.Tag tag, boolean main, int x, int y, int width) { }
}
