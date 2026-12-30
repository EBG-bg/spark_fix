// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static dev.codex.spark_fix.IntegrationSettingsStyle.*;

/** Local command palette. The recent list holds only destination IDs, never search text or screens. */
public final class SparkFixQuickSearchScreen extends SettingsListScreen {
    private static final String PREFIX = "gui.spark_fix.quick_search.";
    private static final List<Page> RECENT = new ArrayList<>(3);
    private static final int MODIFIERS = GLFW.GLFW_MOD_CONTROL | GLFW.GLFW_MOD_ALT | GLFW.GLFW_MOD_SHIFT | GLFW.GLFW_MOD_SUPER;
    private boolean openingKeyDown;
    private final Screen parent;
    private final List<Result> results = new ArrayList<>();
    private final List<Result> visible = new ArrayList<>();
    private final EmptyState empty = new EmptyState();
    private EditBox search;
    private Button back;
    private String query = "";
    private int selected, top, maxViewportHeight;
    private FormattedCharSequence help, headingLine, shortcut;
    private int shortcutWidth;

    static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (!(screen instanceof SparkFixConfigScreen || screen instanceof PatchMonitorScreen
                    || screen instanceof DiagnosticsScreen)) return;
            ScreenKeyboardEvents.allowKeyPress(screen).register((owner, event) -> {
                if (owner != client.gui.screen() || owner.getFocused() instanceof EditBox
                        || !isShortcut(client, event)) return true;
                openFromKeyboard(client, owner);
                return false;
            });
        });
    }

    private static boolean isShortcut(Minecraft client, KeyEvent event) {
        if (event.key() != GLFW.GLFW_KEY_K || (event.modifiers() & MODIFIERS) != GLFW.GLFW_MOD_CONTROL
                || client.gui.overlay() != null || client.options.keyDebugModifier.isDown()) return false;
        for (var binding : client.options.keyMappings) if (binding.matches(event)) return false;
        return true;
    }

    /** Called only for a fresh key press after vanilla has routed its game bindings. */
    public static void onGameShortcut(KeyEvent event) {
        var client = Minecraft.getInstance();
        if (client.gui.screen() != null || client.level == null || client.player == null
                || !client.isWindowActive() || !isShortcut(client, event)) return;
        var player = client.player;
        // Let the original key and any character event finish before installing the text field.
        client.schedule(() -> {
            if (client.player == player && client.gui.screen() == null && client.gui.overlay() == null
                    && client.isWindowActive()) openFromKeyboard(client, null);
        });
    }

    private static void openFromKeyboard(Minecraft client, Screen parent) {
        var screen = new SparkFixQuickSearchScreen(parent);
        screen.openingKeyDown = InputConstants.isKeyDown(client.getWindow(), GLFW.GLFW_KEY_K);
        client.gui.setScreen(screen);
    }

    @Override public boolean keyReleased(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_K) openingKeyDown = false;
        return super.keyReleased(event);
    }

    @Override public boolean charTyped(CharacterEvent event) {
        if (openingKeyDown && (event.codepoint() == 'k' || event.codepoint() == 'K')) return true;
        return super.charTyped(event);
    }

    private enum Page {
        SETTINGS("settings", Glyph.SPARK, "基础 设置 配置 选项 settings config axiom rei clicks 翻译 点击"),
        MODULES("modules", Glyph.MODULES, "整合 模块 开关 integrations modules adofai"),
        THEME("theme", Glyph.LAYERS, "外观 主题 背景 透明度 模糊 明度 亮度 色彩 appearance theme color opacity blur brightness"),
        PATCHES("patches", Glyph.SHIELD, "补丁 监视 兼容 patch monitor compatibility"),
        PERFORMANCE("performance", Glyph.PULSE, "性能 诊断 扫描 线程 卡顿 performance metrics fps scan timing cpu"),
        TEXTURES("textures", Glyph.CUBE, "纹理 贴图 缺失 模型 错误 日志 texture model faults diagnostics log"),
        FINDER("finder", Glyph.COMPASS, "结构 查找 搜索 高亮 相似度 扫描 线程 structure finder structures scan similarity threads"),
        EXPLORATION("exploration", Glyph.MAP, "探索 清单 跟踪 导航 标记 路线 坐标 exploration checklist track navigate route"),
        PROJECTION("projection", Glyph.LAYERS, "投影 配置 蓝图 打印机 litematica printer schematic"),
        COLLECTION("collection", Glyph.STAR, "集邮 档案 皮肤 头颅 收藏 玩家 collect players heads skins archive");

        final String key;
        final Glyph glyph;
        final String aliases;

        Page(String key, Glyph glyph, String aliases) {
            this.key = key;
            this.glyph = glyph;
            this.aliases = aliases;
        }

        boolean available(Minecraft client) {
            return switch (this) {
                case FINDER -> SparkFixConfig.structureFinderEnabledAtStartup() && SparkFixConfig.structureFinderEnabled();
                case EXPLORATION -> FINDER.available(client) && client.level != null && StructureFinder.exploration() != null;
                case PROJECTION -> SparkFixConfig.litematicaEnabledAtStartup() && SparkFixConfig.litematicaEnabled()
                        && FabricLoader.getInstance().isModLoaded("litematica");
                case COLLECTION -> client.level != null && SettingsContract.collectionActive();
                default -> true;
            };
        }

        Screen create(Screen parent) {
            return switch (this) {
                case SETTINGS -> parent instanceof SparkFixConfigScreen ? parent : new SparkFixConfigScreen(parent);
                case MODULES -> IntegrationSettingsRouter.create(parent);
                case THEME -> new SettingsAppearanceScreen(parent);
                case PATCHES -> parent instanceof PatchMonitorScreen ? parent : new PatchMonitorScreen(parent);
                case PERFORMANCE -> DiagnosticsScreen.performance(parent);
                case TEXTURES -> new DiagnosticsScreen(parent);
                case FINDER -> new StructureFinderScreen(parent);
                case EXPLORATION -> new StructureExplorationScreen(parent);
                case PROJECTION -> IntegrationSettingsRouter.createLitematica(parent);
                case COLLECTION -> BuiltInCollection.open(parent);
            };
        }
    }

    // Keep the built-in collector out of the palette's class-loading path in standalone installations.
    private static final class BuiltInCollection {
        static Screen open(Screen parent) { return new CollectPlayersScreen(parent); }
    }

    SparkFixQuickSearchScreen(Screen parent) {
        super(text("open"));
        this.parent = parent;
    }

    private static Component text(String key) {
        return Component.translatable(PREFIX + key);
    }

    @Override protected void init() {
        panelWidth = Math.min(420, width - 24);
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int right = panelLeft + panelWidth - 14;
        int count = 0;
        for (Page page : Page.values()) if (page.available(minecraft)) count++;
        int available = Math.max(30, height - 110);
        int slots = Math.min(count, available / 30);
        wheelStep = Math.min(34, available / slots);
        maxViewportHeight = slots * wheelStep - 4;
        top = (height - 94 - maxViewportHeight) / 2;
        viewportTop = top + 58;
        search = addRenderableWidget(new SettingsSearchBox(font, left + 21, top + 29, right - left - 21, 21, text("search")));
        search.setMaxLength(80);
        search.setValue(query);
        search.setResponder(value -> {
            if (query.equals(value)) return;
            query = value;
            selected = 0;
            resetScroll();
            filter();
        });
        help = visual(fit(font, text("keys").getString(), right - left - 75));
        headingLine = visual(fit(font, title.getString(), right - left - 79));
        shortcut = visual("Ctrl + K");
        shortcutWidth = font.width(shortcut);
        back = addRenderableWidget(new SettingsButton(right - 68, 0, 68, 20, CommonComponents.GUI_BACK, this::onClose));
        results.clear();
        for (var page : RECENT) if (page.available(minecraft)) results.add(addWidget(new Result(page, true)));
        for (var page : Page.values()) {
            if (!RECENT.contains(page) && page.available(minecraft)) results.add(addWidget(new Result(page, false)));
        }
        filter();
    }

    @Override protected void setInitialFocus() { setInitialFocus(search); }

    private static String normalized(String text) {
        return text.toLowerCase(Locale.ROOT).replace(" ", "").replace("_", "").replace("-", "");
    }

    private void filter() {
        String[] terms = query.strip().split("\\s+");
        for (int i = 0; i < terms.length; i++) terms[i] = normalized(terms[i]);
        visible.clear();
        for (Result row : results) {
            row.visible = true;
            for (String term : terms) {
                if (!row.keywords.contains(term)) {
                    row.visible = false;
                    break;
                }
            }
            if (row.visible) {
                row.index = visible.size();
                visible.add(row);
            }
        }
        selected = Math.clamp(selected, 0, Math.max(0, visible.size() - 1));
        // Keep the search field still while fitting the sheet to the matching rows.
        int desired = (visible.isEmpty() ? 2 : visible.size()) * wheelStep - 4;
        viewportBottom = viewportTop + Math.min(maxViewportHeight, desired);
        back.setY(viewportBottom + 8);
        layoutRows(visible.size() * wheelStep - 4);
    }

    private void open(Page page) {
        if (!page.available(minecraft)) {
            rebuildWidgets();
            return;
        }
        RECENT.remove(page);
        RECENT.addFirst(page);
        if (RECENT.size() > 3) RECENT.removeLast();
        minecraft.setScreenAndShow(page.create(parent));
    }

    @Override protected void positionRows(int offset) {
        for (var row : visible) row.setY(viewportTop + row.index * wheelStep - offset);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_UP || event.key() == GLFW.GLFW_KEY_DOWN) {
            if (!visible.isEmpty()) {
                selected = Math.floorMod(selected + (event.key() == GLFW.GLFW_KEY_UP ? -1 : 1), visible.size());
                reveal(selected * wheelStep, wheelStep - 4);
            }
            setFocused(search);
            return true;
        }
        if ((event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)
                && getFocused() == search) {
            if (!visible.isEmpty()) open(visible.get(selected).page);
            return true;
        }
        boolean handled = super.keyPressed(event);
        if (getFocused() instanceof Result row) {
            selected = row.index;
            reveal(selected * wheelStep, wheelStep - 4);
        }
        return handled;
    }

    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractBackground(graphics, mouseX, mouseY, tick);
        int left = panelLeft + 14, right = panelLeft + panelWidth - 14;
        sheet(graphics, panelLeft, top, panelWidth, viewportBottom + 36 - top);
        heading(graphics, font, headingLine, left, top + 12, Glyph.SPARK);
        graphics.text(font, shortcut, right - shortcutWidth, top + 12, SECONDARY, false);
        Glyph.SEARCH.draw(graphics, left, top + 33, ACCENT_INK);
        if (visible.isEmpty()) empty.draw(graphics, font, Glyph.SEARCH, text("empty"),
                width / 2, viewportTop, viewportBottom, panelWidth - 32, MUTED);
        graphics.text(font, help, left, viewportBottom + 14, SECONDARY, false);
    }

    @Override protected void extractRows(GuiGraphicsExtractor graphics, int x, int y, float tick) {
        for (Result row : visible) {
            if (row.getBottom() > viewportTop && row.getY() < viewportBottom) row.extractRenderState(graphics, x, y, tick);
        }
    }

    private final class Result extends Button {
        final Page page;
        final boolean recent;
        final String keywords;
        final FormattedCharSequence name, details;
        int index;

        Result(Page page, boolean recent) {
            super(panelLeft + 14, viewportTop, panelWidth - 30, wheelStep - 4, text(page.key),
                    ignored -> open(page), DEFAULT_NARRATION);
            this.page = page;
            this.recent = recent;
            name = getMessage().getVisualOrderText();
            String detail = text(page.key + "_detail").getString();
            keywords = normalized(getMessage().getString() + "\n" + detail + "\n" + page.aliases);
            details = visual(fit(font, detail, getWidth() - 60));
        }

        @Override public boolean isMouseOver(double x, double y) {
            return inViewport(x, y) && super.isMouseOver(x, y);
        }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
            int x = getX(), y = getY(), middle = y + getHeight() / 2;
            boolean picked = selected == index;
            roundedRect(graphics, x, y, getWidth(), getHeight(), 6, picked ? FINDER_ROW_SELECTED
                    : isHoveredOrFocused() ? FINDER_ROW_HOVER : FINDER_ROW);
            if (picked) graphics.fill(x, y + 6, x + 2, getBottom() - 6, ACCENT);
            page.glyph.draw(graphics, x + 7, middle - 8, picked ? ACCENT_INK : SECONDARY);
            graphics.text(font, name, x + 30, middle - 10, TITLE, false);
            graphics.text(font, details, x + 30, middle + 2, SECONDARY, false);
            (recent ? Glyph.HISTORY : Glyph.NEXT).draw(graphics, getRight() - 22, middle - 8, SECONDARY);
        }
    }
}
