package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Font;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.WeakHashMap;

/** Shared decoration without an optional UI dependency. */
final class IntegrationSettingsStyle {
    // Light backdrop veil for the shared translucent panel.
    static final int PANEL = 0x26000000;
    static final int SETTINGS_PANEL = 0x823B403B;
    static final int MODULE_CARD = 0x30434C45;
    static final int MODULE_CARD_HOVER = 0x4D53645A;
    static final int MUTED = 0xFFD9DED7;
    static final int TITLE = 0xFFF2F2EB;
    static final int ACCENT = 0xFF9BD5B5;
    static final int SECONDARY = 0xFFBBC9BF;
    static final int DIVIDER = 0x489BD5B5;
    static final int SHEET = 0xDF222723;
    static final int CONTROL_NORMAL = 0xB33E4841;
    static final int CONTROL_HOVER = 0xD15A7061;
    static final int CONTROL_DISABLED = 0x80444B46;
    static final int CONTROL_BORDER = 0xFF80C5A0;
    static final int CONTROL_TRACK = 0x703D4B42;
    static final int CONTROL_TRACK_SELECTED = 0xC358A67B;
    static final int CONTROL_THUMB = 0xFFF1F3EC;
    static final int SCROLL_TRACK = 0x387D9585;
    static final int SCROLL_THUMB = 0xB8A9DCC0;
    static final int SUCCESS = 0xFF9BDDB7;
    static final int DISABLED = 0xFF8D9890;
    static final int CONTROL_ERROR = 0xFFFF9B9B;
    static final int WARNING = 0xFFFFD782;
    static final int LIST_ROW = 0x40323834;
    static final int LIST_ROW_SELECTED = 0x72506B5A;
    static final int LIST_ROW_HOVER = 0x80546459;
    static final int PATCH_ROW = 0x82383F3A;
    static final int PATCH_ROW_HOVER = 0xAA4D5A50;
    static final Identifier STRUCTURE_ICON = Identifier.withDefaultNamespace("textures/block/cracked_stone_bricks.png");
    private static final Identifier MODULE_OUTLINE = Identifier.fromNamespaceAndPath("spark_fix", "module_outline");
    private static final Identifier ROUNDED_6 = sprite("rounded_6");
    private static final Identifier ROUNDED_7 = sprite("rounded_7");
    private static final Identifier ROUNDED_8 = sprite("rounded_8");
    private static final Identifier ROUNDED_12 = sprite("rounded_12");
    private static final Identifier TOGGLE_TRACK = sprite("toggle_track");
    private static final Identifier TOGGLE_THUMB = sprite("toggle_thumb");
    private static final Identifier DISCLOSURE_RIGHT = sprite("disclosure_right");
    private static final Identifier DISCLOSURE_DOWN = sprite("disclosure_down");
    private static final Map<EditBox, HoverFade> UNDERLINE_FADES = new WeakHashMap<>();

    private static Identifier sprite(String name) {
        return Identifier.fromNamespaceAndPath("spark_fix", name);
    }

    private IntegrationSettingsStyle() {}

    static void sheet(GuiGraphicsExtractor graphics, int left, int top, int width, int height) {
        roundedRect(graphics, left, top, width, height, 12, SHEET);
    }

    static void structureIcon(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, STRUCTURE_ICON, x + 3, y + 3,
                0, 0, 26, 26, 16, 16, 16, 16);
    }

    static void title(GuiGraphicsExtractor graphics, Font font, Component title, int left, int y, int width) {
        graphics.text(font, fit(font, title.getString(), width), left, y, TITLE, false);
    }

    static String fit(Font font, String text, int width) {
        if (width < font.width("…")) return "";
        return font.width(text) <= width ? text : font.plainSubstrByWidth(text, width - font.width("…")) + "…";
    }

    static void underline(GuiGraphicsExtractor graphics, EditBox field, boolean hovered, boolean invalid) {
        underline(graphics, field, hovered, invalid, 0);
    }

    static void underline(GuiGraphicsExtractor graphics, EditBox field, boolean hovered, boolean invalid, int textOffset) {
        // Native left-aligned, borderless EditBox text starts at its widget origin.
        int x = field.getX();
        int y = field.getY() + Minecraft.getInstance().font.lineHeight + textOffset;
        int width = field.getInnerWidth();
        HoverFade fade = UNDERLINE_FADES.computeIfAbsent(field, ignored -> new HoverFade());
        float focus = fade.sample(field.isFocused());
        graphics.fill(x, y, x + width, y + 1, invalid ? CONTROL_ERROR : hovered ? SECONDARY : DIVIDER);
        int highlightWidth = Math.round(width * focus);
        if (highlightWidth > 0) {
            graphics.fill(x, y, x + highlightWidth, y + 1, invalid ? CONTROL_ERROR : ACCENT);
        }
    }

    /** Real-time transition, independent of frame rate and paused game ticks. */
    static final class HoverFade {
        private long changedAt;
        private float start;
        private boolean target;

        float sample(boolean hovered) {
            long now = System.nanoTime();
            float elapsed = Math.clamp((now - changedAt) / 160_000_000f, 0f, 1f);
            float eased = elapsed * elapsed * (3f - 2f * elapsed);
            float value = start + ((target ? 1f : 0f) - start) * eased;
            if (hovered != target) {
                start = value;
                target = hovered;
                changedAt = now;
            }
            return value;
        }
    }

    static int blend(int from, int to, float amount) {
        int color = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int a = (from >>> shift) & 255;
            int b = (to >>> shift) & 255;
            color |= Math.round(a + (b - a) * amount) << shift;
        }
        return color;
    }

    static int scrollThumbHeight(int top, int bottom, int maxScroll) {
        int height = Math.max(1, bottom - top);
        return Math.min(height, Math.max(14, height * height / Math.max(height, height + maxScroll)));
    }

    static int scrollThumbY(int top, int bottom, int maxScroll, int thumbHeight, int scroll) {
        int travel = Math.max(0, bottom - top - thumbHeight);
        return top + (maxScroll == 0 ? 0 : (int) Math.round((double) scroll / maxScroll * travel));
    }

    static void scrollbar(GuiGraphicsExtractor graphics, int x, int top, int bottom,
                          int maxScroll, int scroll) {
        if (maxScroll <= 0 || bottom <= top) return;
        int thumbHeight = scrollThumbHeight(top, bottom, maxScroll);
        int thumbY = scrollThumbY(top, bottom, maxScroll, thumbHeight, scroll);
        graphics.fill(x, top, x + 2, bottom, SCROLL_TRACK);
        roundedRect(graphics, x - 1, thumbY, 4, thumbHeight, 2, SCROLL_THUMB);
    }

    /** Packaged alpha masks avoid both per-frame geometry and font emoji substitution. */
    static void disclosure(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                           boolean expanded, boolean hovered) {
        if (hovered) roundedRect(graphics, x, y, width, height, 6, 0x28D9F1E1);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, expanded ? DISCLOSURE_DOWN : DISCLOSURE_RIGHT,
                x + (width - 10) / 2, y + (height - 10) / 2, 10, 10, MUTED);
    }

    static void toggle(GuiGraphicsExtractor graphics, Font font, Component message,
                       int x, int y, int width, int height, boolean selected, boolean hovered) {
        toggle(graphics, font, message, x, y, width, height, selected, hovered ? 1f : 0f);
    }

    static void toggle(GuiGraphicsExtractor graphics, Font font, Component message,
                       int x, int y, int width, int height, boolean selected, float hoverAmount) {
        int hoverColor = blend(0x00FFFFFF, 0x28D9F1E1, hoverAmount);
        if ((hoverColor >>> 24) != 0) roundedRect(graphics, x, y, width, height, 7, hoverColor);
        var lines = font.split(message, Math.max(1, width - 48));
        int textY = y + (height - lines.size() * font.lineHeight) / 2;
        for (var line : lines) {
            graphics.text(font, line, x + 5, textY, TITLE);
            textY += font.lineHeight;
        }
        int trackX = x + width - 36;
        int trackY = y + (height - 18) / 2;
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, TOGGLE_TRACK, trackX, trackY, 32, 18,
                selected ? CONTROL_TRACK_SELECTED : CONTROL_TRACK);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, TOGGLE_THUMB,
                trackX + (selected ? 17 : 3), trackY + 3, 12, 12, CONTROL_THUMB);
    }

    static void moduleToggleOutline(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                                    float hoverAmount) {
        int color = blend(CONTROL_BORDER, 0xFF72B894, hoverAmount);
        // Four physical texels per GUI pixel; nine-slicing keeps corners round at either button width.
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MODULE_OUTLINE, x, y, width, height, color);
    }

    /** Precomputed corners and non-overlapping nine-slicing preserve uniform translucent fills. */
    static void roundedRect(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                            int radius, int color) {
        if (width <= 0 || height <= 0) return;
        Identifier texture = switch (radius) {
            // Small controls such as the alias '+' button do not need a
            // separate texture atlas entry. The 6px mask is the closest
            // precomputed nine-slice and remains valid at this size.
            case 4, 5, 6 -> ROUNDED_6;
            case 7 -> ROUNDED_7;
            case 8 -> ROUNDED_8;
            case 12 -> ROUNDED_12;
            default -> radius < 7 ? ROUNDED_6 : radius < 9 ? ROUNDED_8 : ROUNDED_12;
        };
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, texture, x, y, width, height, color);
    }
}
