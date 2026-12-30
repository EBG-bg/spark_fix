// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/** Edits a copy of a MaLiLib string list and writes it only when confirmed. */
final class LitematicaStringListEditorScreen extends ThemedScreen {
    private static final int ROW_HEIGHT = 26;
    private static final int ROW_STEP = 31;

    private final Screen parent;
    private final Object option;
    private final Component inputHint;
    private final Component inputGuide;
    private final List<Entry> entries = new ArrayList<>();
    private final List<Row> rows = new ArrayList<>();
    private final List<AbstractWidget> contentWidgets = new ArrayList<>();
    private List<FormattedCharSequence> guideLines = List.of();
    private int panelLeft;
    private int panelWidth;
    private int viewportTop;
    private int viewportBottom;
    private int scroll;
    private int maxScroll;
    private boolean draggingScroll;
    private Button addButton;
    private boolean dirty;

    LitematicaStringListEditorScreen(Screen parent, Object option, String group, String name) {
        super(Component.translatable("config.spark_fix.litematica_string_list_title", name));
        this.parent = parent;
        this.option = option;
        String format = "generic";
        if ("litematica-printer".equals(group)) {
            format = switch (LitematicaConfigDiscovery.stableName(option)) {
                case "挖掘白名单" -> "mining_whitelist";
                case "挖掘黑名单" -> "mining_blacklist";
                case "跳过放置名单", "基岩模式白名单", "可覆盖方块" -> "blocks";
                case "库存白名单" -> "containers";
                case "替换方块名单" -> "replacements";
                default -> "generic";
            };
        }
        inputHint = Component.translatable("config.spark_fix.litematica_string_list_hint_" + format)
                .withColor(IntegrationSettingsStyle.SECONDARY);
        inputGuide = Component.translatable("config.spark_fix.litematica_string_list_guide_" + format);
        for (String value : LitematicaConfigDiscovery.stringListValue(option)) entries.add(new Entry(value));
    }

    @Override
    protected void init() {
        layoutWidgets(null);
    }

    private void layoutWidgets(Entry focusEntry) {
        clearWidgets();
        rows.clear();
        contentWidgets.clear();
        panelWidth = Math.min(680, Math.max(1, width - 24));
        panelLeft = (width - panelWidth) / 2;
        guideLines = font.split(inputGuide, Math.max(1, panelWidth - 40));
        viewportTop = 51 + guideLines.size() * (font.lineHeight + 2) + 6;
        boolean compactFooter = panelWidth < 220;
        int footerY = height - (compactFooter ? 55 : 36);
        viewportBottom = Math.max(viewportTop + 1, footerY - (compactFooter ? 10 : 12));
        int rowX = panelLeft + 14;
        int rowWidth = Math.max(1, panelWidth - 28);
        int contentY = viewportTop + 3;

        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            int y = contentY + i * ROW_STEP;
            int numberWidth = Math.min(38, Math.max(12, rowWidth / 3));
            int actionSize = Math.min(18, Math.max(12, rowWidth / 5));
            int inputWidth = Math.max(1, rowWidth - numberWidth - actionSize - 10);
            EditBox input = new EditBox(font, rowX + numberWidth, y + 3, inputWidth, 20,
                    Component.translatable("config.spark_fix.litematica_string_list_item", i + 1)) {
                @Override public boolean isMouseOver(double x, double mouseY) {
                    return inViewport(x, mouseY) && super.isMouseOver(x, mouseY);
                }
            };
            input.setMaxLength(32767);
            IntegrationSettingsStyle.textField(input);
            input.setValue(entry.value);
            input.setHint(inputHint);
            input.setResponder(value -> {
                entry.value = value;
                dirty = true;
            });
            SettingsIconButton remove = new SettingsIconButton(rowX + rowWidth - actionSize, y + 4, actionSize,
                    SettingsIconButton.Icon.REMOVE,
                    Component.translatable("config.spark_fix.litematica_string_list_remove"),
                    () -> removeEntry(entry)) {
                @Override public boolean isMouseOver(double x, double mouseY) {
                    return inViewport(x, mouseY) && super.isMouseOver(x, mouseY);
                }

                @Override protected int enabledColor() { return IntegrationSettingsStyle.SECONDARY; }
            };
            rows.add(new Row(entry, input, remove, y));
            contentWidgets.add(input);
            contentWidgets.add(remove);
            addWidget(input);
            addWidget(remove);
        }

        int addY = contentY + Math.max(1, entries.size()) * ROW_STEP + 3;
        int addX = rowX + Math.min(38, Math.max(0, rowWidth - 20));
        addButton = new AddEntryButton(addX, addY, Math.max(1, Math.min(144, rowX + rowWidth - addX)));
        contentWidgets.add(addButton);
        addWidget(addButton);
        maxScroll = Math.max(0, addY + 26 - viewportBottom);
        scroll = Math.clamp(scroll, 0, maxScroll);
        if (focusEntry != null) {
            for (Row row : rows) {
                if (row.entry != focusEntry) continue;
                if (row.y - scroll < viewportTop + 3) scroll = row.y - viewportTop - 3;
                if (row.y + ROW_HEIGHT - scroll > viewportBottom - 3) {
                    scroll = row.y + ROW_HEIGHT - viewportBottom + 3;
                }
                scroll = Math.clamp(scroll, 0, maxScroll);
                break;
            }
        }
        for (AbstractWidget widget : contentWidgets) widget.setY(widget.getY() - scroll);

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
        if (focusEntry != null) {
            for (Row row : rows) {
                if (row.entry == focusEntry) {
                    setFocused(row.input);
                    row.input.moveCursorToEnd(false);
                    break;
                }
            }
        }
    }

    private void addEntry(int index) {
        Entry entry = new Entry("");
        entries.add(index, entry);
        dirty = true;
        layoutWidgets(entry);
    }

    private void removeEntry(Entry entry) {
        int index = entries.indexOf(entry);
        if (index < 0) return;
        entries.remove(index);
        dirty = true;
        layoutWidgets(entries.isEmpty() ? null : entries.get(Math.min(index, entries.size() - 1)));
    }

    private void commitAndClose() {
        if (dirty) {
            List<String> values = entries.stream().map(entry -> entry.value)
                    .filter(value -> !value.isBlank()).toList();
            if (!LitematicaConfigDiscovery.setStringListValue(option, values)) return;
        }
        onClose();
    }

    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    private boolean inViewport(double x, double y) {
        return x >= panelLeft + 8 && x < panelLeft + panelWidth - 8
                && y >= viewportTop && y < viewportBottom;
    }

    @Override
    public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent click, boolean doubled) {
        if (click.button() == org.lwjgl.glfw.GLFW.GLFW_MOUSE_BUTTON_LEFT && maxScroll > 0
                && click.y() >= viewportTop && click.y() < viewportBottom
                && click.x() >= panelLeft + panelWidth - 8 && click.x() < panelLeft + panelWidth) {
            draggingScroll = true;
            scrollTo(click.y());
            return true;
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseDragged(net.minecraft.client.input.MouseButtonEvent event, double deltaX, double deltaY) {
        if (!draggingScroll) return super.mouseDragged(event, deltaX, deltaY);
        scrollTo(event.y());
        return true;
    }

    @Override
    public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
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
        next = Math.clamp(next, 0, maxScroll);
        if (next == scroll) return;
        int delta = scroll - next;
        scroll = next;
        for (AbstractWidget widget : contentWidgets) widget.setY(widget.getY() + delta);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (!inViewport(mouseX, mouseY)) return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
        int next = Math.clamp(scroll - (int) Math.round(vertical * ROW_STEP * SparkFixConfig.scrollSensitivity()), 0, maxScroll);
        applyScroll(next);
        return true;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 10, panelWidth, height - 20);
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 14, 22, panelWidth - 28);
        int guideY = 51;
        for (FormattedCharSequence line : guideLines) {
            graphics.text(font, line, panelLeft + 20, guideY, IntegrationSettingsStyle.MUTED);
            guideY += font.lineHeight + 2;
        }
        graphics.fill(panelLeft + 14, viewportBottom + 5, panelLeft + panelWidth - 14,
                viewportBottom + 6, IntegrationSettingsStyle.DIVIDER);
        graphics.enableScissor(panelLeft + 8, viewportTop, panelLeft + panelWidth - 8, viewportBottom);
        int rowX = panelLeft + 14;
        int rowWidth = Math.max(1, panelWidth - 28);
        int numberWidth = Math.min(38, Math.max(12, rowWidth / 3));
        if (entries.isEmpty()) {
            graphics.text(font, Component.translatable("config.spark_fix.litematica_string_list_no_items"),
                    rowX + 8, viewportTop + 10 - scroll, IntegrationSettingsStyle.SECONDARY, false);
        }
        for (int i = 0; i < rows.size(); i++) {
            int y = rows.get(i).y - scroll;
            if (y + ROW_HEIGHT < viewportTop || y > viewportBottom) continue;
            var field = rows.get(i).input;
            IntegrationSettingsStyle.underline(graphics, field, field.isMouseOver(mouseX, mouseY), false);
            String index = Integer.toString(i + 1);
            graphics.text(font, index, rowX + Math.max(2, (numberWidth - font.width(index)) / 2),
                    y + 8, IntegrationSettingsStyle.SECONDARY, false);
        }
        graphics.disableScissor();
        IntegrationSettingsStyle.scrollbar(graphics, panelLeft + panelWidth - 5,
                viewportTop, viewportBottom, maxScroll, scroll);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        graphics.enableScissor(panelLeft + 8, viewportTop, panelLeft + panelWidth - 8, viewportBottom);
        for (AbstractWidget widget : contentWidgets) {
            if (widget.getBottom() > viewportTop && widget.getY() < viewportBottom) {
                widget.extractRenderState(graphics, mouseX, mouseY, partialTick);
            }
        }
        graphics.disableScissor();
    }

    private static final class Entry {
        private String value;
        private Entry(String value) { this.value = value; }
    }

    private final class AddEntryButton extends Button {
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();

        private AddEntryButton(int x, int y, int width) {
            super(x, y, width, 22, Component.translatable("config.spark_fix.litematica_string_list_add"),
                    ignored -> addEntry(entries.size()), DEFAULT_NARRATION);
        }

        @Override public boolean isMouseOver(double x, double mouseY) {
            return inViewport(x, mouseY) && super.isMouseOver(x, mouseY);
        }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            float hover = hoverFade.sample(isHoveredOrFocused() && active);
            IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6,
                    IntegrationSettingsStyle.blend(IntegrationSettingsStyle.CONTROL_NORMAL,
                            IntegrationSettingsStyle.CONTROL_HOVER, hover));
            var label = Component.literal(IntegrationSettingsStyle.fit(font, getMessage().getString(),
                    Math.max(1, getWidth() - 8)));
            graphics.centeredText(font, label, getX() + getWidth() / 2,
                    getY() + (getHeight() - font.lineHeight) / 2, IntegrationSettingsStyle.TITLE);
        }
    }

    private record Row(Entry entry, EditBox input, SettingsIconButton remove, int y) { }
}
