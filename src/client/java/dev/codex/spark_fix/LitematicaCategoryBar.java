// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Keeps tabs when they fit; the same choices open as a scrollable menu in narrow layouts. */
final class LitematicaCategoryBar extends AbstractWidget {
    private static final int TAB_GAP = 3;
    private static final int MENU_PADDING = 4;
    private static final int ROW_HEIGHT = 20;
    private static final int SCROLL_GUTTER = 11;
    private static final int ROW_TEXT_LEFT = 7;
    private static final int ROW_TEXT_RIGHT = 5;
    record Choice(String id, Component label) { }

    private final List<Choice> choices;
    private final List<Button> tabs = new ArrayList<>();
    private final Font font;
    private final Supplier<ScreenRectangle> viewport;
    private final Consumer<String> select;
    private final int selectedIndex;
    private final int menuWidth;
    private int focusIndex;
    private int firstRow;
    private boolean open;
    private final IntegrationSettingsStyle.HoverFade compactHoverFade = new IntegrationSettingsStyle.HoverFade();

    LitematicaCategoryBar(int x, int y, int width, List<Choice> choices, String selected, boolean compact,
                          Font font, Supplier<ScreenRectangle> viewport, Consumer<String> select) {
        super(x, y, width, 20, Component.translatable("config.spark_fix.litematica_categories"));
        this.choices = List.copyOf(choices);
        this.font = font;
        this.viewport = viewport;
        this.select = select;
        int current = 0;
        for (int i = 0; i < choices.size(); i++) {
            Choice choice = choices.get(i);
            if (choice.id().equals(selected)) current = i;
            if (compact) continue;
            Button tab = new SettingsButton(0, y, tabWidth(font, choice), 20, choice.label(),
                    () -> select.accept(choice.id()));
            tab.setTooltip(Tooltip.create(choice.label()));
            tab.active = !choice.id().equals(selected);
            tabs.add(tab);
        }
        selectedIndex = focusIndex = current;
        int textPadding = MENU_PADDING + SCROLL_GUTTER + ROW_TEXT_LEFT + ROW_TEXT_RIGHT;
        menuWidth = Math.max(width, choices.stream().mapToInt(choice -> font.width(choice.label()) + textPadding).max().orElse(width));
        if (compact) setTooltip(Tooltip.create(getMessage().copy().append(": ").append(choices.get(selectedIndex).label())));
        positionTabs();
    }

    static int requiredWidth(Font font, List<Choice> choices) {
        return choices.stream().mapToInt(choice -> tabWidth(font, choice) + TAB_GAP).sum() - TAB_GAP;
    }

    private static int tabWidth(Font font, Choice choice) { return Math.max(30, font.width(choice.label()) + 12); }

    private void positionTabs() {
        int x = getX();
        for (Button tab : tabs) {
            tab.setPosition(x, getY());
            x += tab.getWidth() + TAB_GAP;
        }
    }

    @Override public void setY(int y) { super.setY(y); positionTabs(); }

    @Override public boolean isMouseOver(double x, double y) {
        ScreenRectangle area = viewport.get();
        return y >= area.top() && y < area.bottom() && super.isMouseOver(x, y);
    }

    @Override protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int x, int y, float tick) {
        if (!tabs.isEmpty()) {
            boolean hovered = isMouseOver(x, y);
            for (int i = 0; i < tabs.size(); i++) {
                Button tab = tabs.get(i);
                tab.extractRenderState(graphics, hovered ? x : -10000, hovered ? y : -10000, tick);
                if (i == selectedIndex) {
                    graphics.fill(tab.getX() + 4, getBottom() - 2, tab.getRight() - 4, getBottom(),
                            IntegrationSettingsStyle.ACCENT);
                }
                if (i == focusIndex && isFocused()) graphics.outline(tab.getX(), getY(), tab.getWidth(), getHeight(), IntegrationSettingsStyle.ACCENT);
            }
            return;
        }
        float hover = compactHoverFade.sample(isHoveredOrFocused() || open);
        IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 5,
                IntegrationSettingsStyle.blend(IntegrationSettingsStyle.CONTROL_NORMAL,
                        IntegrationSettingsStyle.CONTROL_HOVER, hover));
        if (isFocused() || open) graphics.fill(getX() + 3, getBottom() - 2, getRight() - 3, getBottom() - 1, IntegrationSettingsStyle.ACCENT);
        Component label = selectedIndex == 0 ? getMessage() : choices.get(selectedIndex).label();
        IntegrationSettingsStyle.title(graphics, font, label, getX() + 6,
                getY() + (getHeight() - font.lineHeight) / 2 + 1, getWidth() - 23);
        IntegrationSettingsStyle.disclosure(graphics, getRight() - 17, getY(), 14, getHeight(), open, hover);
    }

    @Override protected void extractTooltipForNextRenderPass(GuiGraphicsExtractor graphics, int x, int y) {
        if (!open) super.extractTooltipForNextRenderPass(graphics, x, y);
    }

    @Override public boolean mouseClicked(MouseButtonEvent click, boolean doubled) {
        if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT || !isMouseOver(click.x(), click.y())) return false;
        if (!tabs.isEmpty()) {
            for (int i = 0; i < tabs.size(); i++) {
                if (tabs.get(i).mouseClicked(click, doubled)) {
                    focusIndex = i;
                    return true;
                }
            }
        } else {
            playDownSound(Minecraft.getInstance().getSoundManager());
            if (open) closeMenu();
            else openMenu();
        }
        return true;
    }

    boolean menuOpen() { return open && visible; }
    void closeMenu() { open = false; }

    private void openMenu() {
        open = true;
        focusIndex = selectedIndex;
        firstRow = 0;
        showFocusedRow(menuBounds());
    }

    @Override public void setFocused(boolean focused) {
        super.setFocused(focused);
        if (!focused) closeMenu();
    }

    /** Keep the whole menu inside the scroll viewport, opening upwards when needed. */
    private ScreenRectangle menuBounds() {
        var area = viewport.get();
        // At least one row must fit. In a short viewport the popup can overlap the toolbar.
        int top = Math.min(area.top(), Math.max(0, area.bottom() - ROW_HEIGHT - 2 * MENU_PADDING));
        int below = Math.max(0, area.bottom() - getBottom() - 2);
        int above = Math.max(0, getY() - top - 2);
        int wanted = choices.size() * ROW_HEIGHT + 2 * MENU_PADDING;
        boolean upward = below < wanted && above > below;
        int available = upward ? above : below;
        int rows = Math.min(choices.size(), Math.max(1, (available - 2 * MENU_PADDING) / ROW_HEIGHT));
        int height = rows * ROW_HEIGHT + 2 * MENU_PADDING;
        int y = Math.clamp(upward ? getY() - height - 2 : getBottom() + 2, top, area.bottom() - height);
        int width = Math.min(menuWidth, area.width());
        int x = Math.clamp(getRight() - width, area.left(), area.right() - width);
        return new ScreenRectangle(x, y, width, height);
    }

    private static int rows(ScreenRectangle menu) { return (menu.height() - 2 * MENU_PADDING) / ROW_HEIGHT; }

    private void showFocusedRow(ScreenRectangle menu) {
        if (focusIndex < firstRow) firstRow = focusIndex;
        if (focusIndex >= firstRow + rows(menu)) firstRow = focusIndex - rows(menu) + 1;
    }

    void extractMenu(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        ScreenRectangle menu = menuBounds();
        int rows = rows(menu);
        int limit = Math.max(0, choices.size() - rows);
        firstRow = Math.min(firstRow, limit);
        IntegrationSettingsStyle.roundedRect(graphics, menu.left(), menu.top(), menu.width(), menu.height(), 6,
                IntegrationSettingsStyle.SHEET);
        int startY = menu.top() + MENU_PADDING;
        int marginRight = limit > 0 ? SCROLL_GUTTER : MENU_PADDING;
        for (int row = 0; row < rows; row++) {
            int index = firstRow + row;
            int y = startY + row * ROW_HEIGHT;
            int left = menu.left() + MENU_PADDING;
            int rowWidth = menu.width() - MENU_PADDING - marginRight;
            boolean underPointer = mouseX >= left && mouseX < left + rowWidth && mouseY >= y && mouseY < y + ROW_HEIGHT;
            if (underPointer || (index == focusIndex && isFocused())) {
                IntegrationSettingsStyle.roundedRect(graphics, left, y, rowWidth, ROW_HEIGHT, 4,
                        IntegrationSettingsStyle.LIST_ROW_HOVER);
            }
            if (index == selectedIndex) graphics.fill(left + 1, y + 5, left + 3, y + ROW_HEIGHT - 5, IntegrationSettingsStyle.ACCENT);
            Component label = choices.get(index).label();
            int textWidth = rowWidth - ROW_TEXT_LEFT - ROW_TEXT_RIGHT;
            IntegrationSettingsStyle.title(graphics, font, label, left + ROW_TEXT_LEFT, y + (ROW_HEIGHT - font.lineHeight) / 2 + 1, textWidth);
            if (underPointer && font.width(label) > textWidth) graphics.setTooltipForNextFrame(font, label, mouseX, mouseY);
        }
        if (limit > 0) {
            int trackHeight = rows * ROW_HEIGHT;
            int thumbHeight = Math.max(6, trackHeight * rows / choices.size());
            int thumbY = startY + (trackHeight - thumbHeight) * firstRow / limit;
            graphics.fill(menu.right() - 7, startY, menu.right() - 4, startY + trackHeight,
                    IntegrationSettingsStyle.SCROLL_TRACK);
            graphics.fill(menu.right() - 7, thumbY, menu.right() - 4, thumbY + thumbHeight,
                    IntegrationSettingsStyle.SCROLL_THUMB);
        }
    }

    boolean clickMenu(MouseButtonEvent click) {
        ScreenRectangle menu = menuBounds();
        if (click.x() < menu.left() || click.x() >= menu.right() || click.y() < menu.top() || click.y() >= menu.bottom()) return false;
        int offset = (int) click.y() - menu.top() - MENU_PADDING;
        int limit = Math.max(0, choices.size() - rows(menu));
        if (click.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && offset >= 0 && offset < rows(menu) * ROW_HEIGHT) {
            if (limit > 0 && click.x() >= menu.right() - SCROLL_GUTTER) {
                firstRow = Math.clamp(Math.round(offset * limit / (float) (rows(menu) * ROW_HEIGHT - 1)), 0, limit);
            } else {
                focusIndex = Math.min(firstRow, limit) + offset / ROW_HEIGHT;
                applySelection();
            }
        }
        return true;
    }

    void scrollMenu(double horizontal, double vertical) {
        ScreenRectangle menu = menuBounds();
        int amount = (int) Math.signum(vertical == 0 ? horizontal : vertical);
        firstRow = Math.clamp(firstRow - amount, 0, Math.max(0, choices.size() - rows(menu)));
    }

    private void applySelection() {
        closeMenu();
        playDownSound(Minecraft.getInstance().getSoundManager());
        if (focusIndex != selectedIndex) select.accept(choices.get(focusIndex).id());
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (!visible || !isFocused()) return false;
        if (open && (event.key() == GLFW.GLFW_KEY_UP || event.key() == GLFW.GLFW_KEY_DOWN)) {
            focusIndex = Math.clamp(focusIndex + (event.key() == GLFW.GLFW_KEY_DOWN ? 1 : -1), 0, choices.size() - 1);
            showFocusedRow(menuBounds());
            return true;
        }
        if (!tabs.isEmpty() && (event.key() == GLFW.GLFW_KEY_LEFT || event.key() == GLFW.GLFW_KEY_RIGHT)) {
            focusIndex = Math.floorMod(focusIndex + (event.key() == GLFW.GLFW_KEY_RIGHT ? 1 : -1), choices.size());
            return true;
        }
        if (!event.isSelection()) return false;
        if (open || !tabs.isEmpty()) applySelection();
        else openMenu();
        return true;
    }

    @Override protected void updateWidgetNarration(NarrationElementOutput output) {
        int narrated = open || !tabs.isEmpty() ? focusIndex : selectedIndex;
        output.add(NarratedElementType.TITLE, getMessage().copy().append(": ").append(choices.get(narrated).label()));
        if (isFocused()) output.add(NarratedElementType.USAGE, Component.translatable("narration.button.usage.focused"));
    }
}
