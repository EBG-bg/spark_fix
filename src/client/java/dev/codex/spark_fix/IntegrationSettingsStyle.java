// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Shared colors, sprites and interaction states for SparkFix screens. */
final class IntegrationSettingsStyle {
    // Keep large surfaces light enough for the world behind the screen to show through.
    static final int PANEL = 0xC8465F73;
    static final int SETTINGS_PANEL = 0xAA3A5265;
    static final int MODULE_CARD = 0xB8547082;
    static final int MODULE_CARD_HOVER = 0xC866879B;
    static final int MUTED = 0xFFE1EBF4;
    static final int TITLE = 0xFFF7FBFF;
    static final int ACCENT = 0xFF70A1F6;
    static final int ACCENT_HOVER = 0xFF9BC0FF;
    static final int ACCENT_SOFT = 0x3C70A1F6;
    static final int SECONDARY = 0xFFB9CBD8;
    static final int DIVIDER = 0x6B658AA0;
    static final int SHEET = 0xC84E667A;
    static final int SHEET_BORDER = 0x8F85A7BA;
    static final int CONTROL_NORMAL = 0xAA4D6978;
    static final int CONTROL_HOVER = 0xC862899B;
    static final int CONTROL_DISABLED = 0x702D4257;
    static final int CONTROL_BORDER = ACCENT;
    static final int CONTROL_BORDER_REST = 0x6D82B2C4;
    static final int CONTROL_TRACK = 0xC0526E82;
    static final int CONTROL_TRACK_SELECTED = 0xFF2B998F;
    static final int CONTROL_THUMB = 0xFFF6FBFF;
    static final int SCROLL_TRACK = 0x3A6682A0;
    static final int SCROLL_THUMB = 0xC895BBD4;
    static final int SUCCESS = 0xFF7BE3BD;
    static final int DISABLED = 0xFF9FAFBE;
    static final int CONTROL_ERROR = 0xFFFF9EA8;
    static final int WARNING = 0xFFFFD486;
    static final int LIST_ROW = 0x8F445F6E;
    static final int LIST_ROW_SELECTED = 0xC8648BA3;
    static final int LIST_ROW_HOVER = 0xA85B7F91;
    static final int PATCH_ROW = 0x94516E7E;
    static final int PATCH_ROW_HOVER = 0xBC658AA0;
    private static final Identifier COMPASS = sprite("compass");
    private static final Identifier BLUEPRINT = sprite("blueprint");
    private static final Identifier PILL_20 = sprite("pill_20");
    private static final Identifier PILL_24 = sprite("pill_24");
    private static final Identifier PILL_40 = sprite("pill_40");
    private static final Identifier AVATAR_TILE = sprite("avatar_tile");
    private static final int[] AVATAR_COLORS = {0xFF264F69, 0xFF245058, 0xFF403E69, 0xFF2B4567, 0xFF54435C};
    private static final Identifier NIGHT_PANEL = sprite("night_panel");
    private static final Identifier NIGHT_RIDGE = sprite("night_ridge");
    private static final Identifier GLYPHS = sprite("glyphs");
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

    /** Stable across the archive, locations and wishlist even when a player's alias changes. */
    record Initial(String letter, int tint) {
        static Initial of(String key, String account) {
            String letter = account.isBlank() ? "?" : account.substring(0, account.offsetByCodePoints(0, 1));
            return new Initial(letter, AVATAR_COLORS[Math.floorMod(key.hashCode(), AVATAR_COLORS.length)]);
        }

        void draw(GuiGraphicsExtractor graphics, Font font, int x, int y) {
            roundedRect(graphics, x, y, 26, 26, 5, tint);
            graphics.text(font, letter, x + 13 - font.width(letter) / 2, y + 9, TITLE, false);
        }
    }

    /** 16px cells on the existing GUI atlas. Keep the order in sync with glyphs.png. */
    enum Glyph {
        SPARK, MODULES, PULSE, TAG, HISTORY, TRASH, RESTORE, MINUS,
        PLUS, BOX, CHECK, SEARCH, FOLDER, MAP, COMPASS, STAR,
        NEXT, LAYERS, SHIELD, SERVER, BACK, CUBE, REFRESH, BELL;

        void draw(GuiGraphicsExtractor graphics, int x, int y, int tint) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, GLYPHS, 128, 48,
                    ordinal() % 8 * 16, ordinal() / 8 * 16, x, y, 16, 16, tint);
        }
    }

    static void nightRidge(GuiGraphicsExtractor graphics, int right, int top) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, NIGHT_RIDGE, right - 176, top, 176, 38);
    }

    static void sheet(GuiGraphicsExtractor graphics, int left, int top, int width, int height) {
        if (width <= 0 || height <= 0) return;
        // A restrained accent underlay lifts the dark baked texture without making the surface opaque.
        roundedRect(graphics, left, top, width, height, 12, 0x5070A1F6);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, NIGHT_PANEL, left, top, width, height, 0xB8FFFFFF);
    }

    /** A square thumbnail keeps proportional corners with a single atlas quad. */
    static void tile(GuiGraphicsExtractor graphics, int x, int y, int size, int tint) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, AVATAR_TILE, x, y, size, size, tint);
    }

    /** Empty lists keep a wrapped message until the language, content or viewport changes. */
    static final class EmptyState {
        private final Caption caption = new Caption();
        private Component message;

        void draw(GuiGraphicsExtractor graphics, Font font, Glyph glyph, Component value,
                  int center, int top, int bottom, int width, int color) {
            if (!value.equals(message)) message = value;
            var lines = caption.wrap(font, message, width);
            int step = font.lineHeight + 2;
            int height = step * lines.size();
            boolean icon = bottom - top >= height + 32;
            int y = top + (bottom - top - height + (icon ? 24 : 0)) / 2;
            if (icon) glyph.draw(graphics, center - 8, y - 24, ACCENT);
            for (var line : lines) {
                graphics.text(font, line, center - font.width(line) / 2, y, color, false);
                y += step;
            }
        }
    }

    static void heading(GuiGraphicsExtractor graphics, Font font, Component title, int left, int y,
                        int width, Glyph glyph) {
        glyph.draw(graphics, left, y - 4, glyph == Glyph.SPARK ? 0xFFFFFFFF : ACCENT);
        title(graphics, font, title, left + 21, y, width - 21);
    }

    static void structureIcon(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, COMPASS, x, y, 32, 32);
    }

    static void blueprint(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, BLUEPRINT, x, y, 32, 32);
    }

    static void title(GuiGraphicsExtractor graphics, Font font, Component title, int left, int y, int width) {
        graphics.text(font, fit(font, title.getString(), width), left, y, TITLE, false);
    }

    static String fit(Font font, String text, int width) {
        if (width <= 0) return "";
        if (font.width(text) <= width) return text;
        int available = width - font.width("…");
        return available < 0 ? "" : font.plainSubstrByWidth(text, available) + "…";
    }

    static void underline(GuiGraphicsExtractor graphics, EditBox field, boolean hovered, boolean invalid) {
        underline(graphics, field, hovered, invalid, 2);
    }

    static void underline(GuiGraphicsExtractor graphics, EditBox field, boolean hovered, boolean invalid, int textOffset) {
        // Place the underline tightly below the actual text baseline (2px gap), never detached at the widget bottom.
        int x = field.getX();
        int width = field.getInnerWidth();
        int baselineBottom = field.getY() + Minecraft.getInstance().font.lineHeight + textOffset;
        int y = Math.min(field.getBottom() - 1, baselineBottom);
        HoverFade fade = UNDERLINE_FADES.computeIfAbsent(field, ignored -> new HoverFade(field.isFocused()));
        underlineAt(graphics, x, y, width, hovered, invalid, fade.sample(field.isFocused()));
    }

    static void underlineAt(GuiGraphicsExtractor graphics, int x, int y, int width,
                            boolean hovered, boolean invalid, float focus) {
        int baseColor = invalid ? CONTROL_ERROR : hovered ? SECONDARY : DIVIDER;
        graphics.fill(x, y, x + width, y + 1, baseColor);
        if (focus > 0.005f) {
            int highlightWidth = Math.max(2, Math.round(width * focus));
            int startX = x + (width - highlightWidth) / 2;
            int activeColor = invalid ? CONTROL_ERROR : ACCENT;
            graphics.fill(startX, y - 1, startX + highlightWidth, y + 1, activeColor);
        }
    }

    /** Real-time cubic ease-out transition, independent of frame rate and paused game ticks. */
    static final class HoverFade {
        private final float durationNanos;
        private long changedAt;
        private float start;
        private boolean target;
        private boolean initialized;

        HoverFade() {
            this(150_000_000f);
        }

        HoverFade(float durationNanos) {
            this.durationNanos = Math.max(1f, durationNanos);
        }

        HoverFade(boolean initial) {
            this(150_000_000f);
            this.target = initial;
            this.start = initial ? 1f : 0f;
            this.changedAt = System.nanoTime();
            this.initialized = true;
        }

        float sample(boolean hovered) {
            if (!initialized) {
                initialized = true;
                target = hovered;
                start = hovered ? 1f : 0f;
                return start;
            }
            float end = target ? 1f : 0f;
            if (target == hovered && start == end) return end;
            long now = System.nanoTime();
            float elapsed = (now - changedAt) / durationNanos;
            if (elapsed >= 1f) start = end;
            float value = start == end ? end : start + (end - start) * easeOutCubic(elapsed);
            if (hovered != target) {
                start = value;
                target = hovered;
                changedAt = now;
            }
            return value;
        }

        static float easeOutCubic(float t) {
            float clamped = Math.clamp(t, 0f, 1f);
            float inv = 1f - clamped;
            return 1f - inv * inv * inv;
        }
    }

    static int blend(int from, int to, float amount) {
        if (amount <= 0f || from == to) return from;
        if (amount >= 1f) return to;
        float t = amount;
        int color = 0;
        for (int shift = 0; shift <= 24; shift += 8) {
            int a = (from >>> shift) & 255;
            int b = (to >>> shift) & 255;
            color |= Math.round(a + (b - a) * t) << shift;
        }
        return color;
    }

    static int withAlpha(int color, float amount) {
        int alpha = Math.round(((color >>> 24) & 0xFF) * Math.clamp(amount, 0f, 1f));
        return (color & 0x00FFFFFF) | (alpha << 24);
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
        disclosure(graphics, x, y, width, height, expanded, hovered ? 1f : 0f);
    }

    static void disclosure(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                           boolean expanded, float hoverAmount) {
        int hoverColor = blend(0x00FFFFFF, 0x28FFFFFF, hoverAmount);
        if ((hoverColor >>> 24) != 0) roundedRect(graphics, x, y, width, height, 6, hoverColor);
        int iconColor = blend(MUTED, ACCENT, hoverAmount * 0.55f);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, expanded ? DISCLOSURE_DOWN : DISCLOSURE_RIGHT,
                x + (width - 10) / 2, y + (height - 10) / 2, 10, 10, iconColor);
    }

    /** Widget-local text layout. Never retain screens or language data in a global cache. */
    static final class Caption {
        private Font lastFont;
        private Language language;
        private Component lastMessage;
        private int width;
        private String text;
        private int textWidth;
        private List<FormattedCharSequence> lines;

        private void update(Font font, Component message, int available) {
            if (font == lastFont && message == lastMessage && width == available && language == Language.getInstance()) return;
            lastFont = font;
            language = Language.getInstance();
            lastMessage = message;
            width = available;
            text = null;
            lines = null;
        }

        void draw(GuiGraphicsExtractor graphics, Font font, Component message, int x, int y, int available,
                  int color, boolean centered) {
            String visible = fitText(font, message, available);
            graphics.text(font, visible, centered ? x + (available - textWidth) / 2 : x, y, color, false);
        }

        String fitText(Font font, Component message, int available) {
            update(font, message, available);
            if (text == null) {
                text = fit(font, message.getString(), available);
                textWidth = font.width(text);
            }
            return text;
        }

        List<FormattedCharSequence> wrap(Font font, Component message, int available) {
            update(font, message, available);
            if (lines == null) lines = font.split(message, Math.max(1, available));
            return lines;
        }
    }

    static void toggle(GuiGraphicsExtractor graphics, Font font, Component message, Caption caption,
                       int x, int y, int width, int height, float selectedAmount, float hoverAmount) {
        int hoverColor = blend(0x00FFFFFF, 0x28FFFFFF, hoverAmount);
        if ((hoverColor >>> 24) != 0) roundedRect(graphics, x, y, width, height, 7, hoverColor);
        var lines = caption.wrap(font, message, width - 48);
        int textY = y + (height - lines.size() * font.lineHeight) / 2;
        for (var line : lines) {
            graphics.text(font, line, x + 5, textY, TITLE, false);
            textY += font.lineHeight;
        }
        int trackX = x + width - 36;
        int trackY = y + (height - 18) / 2;
        int trackColor = blend(CONTROL_TRACK, CONTROL_TRACK_SELECTED, selectedAmount);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, TOGGLE_TRACK, trackX, trackY, 32, 18, trackColor);
        int thumbX = trackX + Math.round(3f + 14f * Math.clamp(selectedAmount, 0f, 1f));
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, TOGGLE_THUMB, thumbX, trackY + 3, 12, 12, CONTROL_THUMB);
    }

    static void button(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                       boolean primary, boolean active, float hover) {
        int background = !active ? CONTROL_DISABLED : primary ? blend(ACCENT, ACCENT_HOVER, hover)
                : blend(CONTROL_NORMAL, CONTROL_HOVER, hover);
        roundedRect(graphics, x, y, width, height, 6, background);
        if (hover > 0.01f) {
            int rim = withAlpha(primary ? TITLE : ACCENT, hover);
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MODULE_OUTLINE, x, y, width, height, rim);
        }
    }

    static void thumb(GuiGraphicsExtractor graphics, int cx, int cy, int size, int color) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, TOGGLE_THUMB,
                cx - size / 2, cy - size / 2, size, size, color);
    }

    static void moduleToggleOutline(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                                    float hoverAmount) {
        if (hoverAmount < 0.01f) return;
        int color = withAlpha(ACCENT, hoverAmount);
        // Four physical texels per GUI pixel; nine-slicing keeps corners round at either button width.
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, MODULE_OUTLINE, x, y, width, height, color);
    }

    /** Precomputed corners and non-overlapping nine-slicing preserve uniform translucent fills. */
    static void roundedRect(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                            int radius, int color) {
        if (width <= 0 || height <= 0 || color >>> 24 == 0) return;
        // A height matching the nine-slice metadata takes three quads instead of nine.
        if (radius <= 6 && radius >= 5 && height == 26 && width == 26) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, AVATAR_TILE, x, y, width, height, color);
            return;
        }
        Identifier texture = switch (radius) {
            // Small controls such as the alias '+' button do not need a
            // separate texture atlas entry. The 6px mask is the closest
            // precomputed nine-slice and remains valid at this size.
            case 5, 6 -> switch (height) {
                case 20 -> PILL_20;
                case 24 -> PILL_24;
                case 40 -> PILL_40;
                default -> ROUNDED_6;
            };
            case 7 -> ROUNDED_7;
            case 8 -> ROUNDED_8;
            case 12 -> ROUNDED_12;
            default -> radius < 7 ? ROUNDED_6 : radius < 9 ? ROUNDED_8 : ROUNDED_12;
        };
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, texture, x, y, width, height, color);
    }
}

