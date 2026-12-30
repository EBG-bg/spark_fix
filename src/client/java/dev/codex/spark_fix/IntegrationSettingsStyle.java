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
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Shared colors, sprites and interaction states for SparkFix screens. */
final class IntegrationSettingsStyle {
    static final int ACCENT = 0xFF70A1F6;
    static final int ACCENT_HOVER = 0xFF9BC0FF;
    static final int PRIMARY_INK = 0xFF0B2034;
    static final int CONTROL_BORDER = ACCENT;
    static final int CONTROL_THUMB = 0xFFF6FBFF;

    // Resolved once per change on the client thread. Screens read the same roles at draw time.
    static int TITLE, MUTED, SECONDARY, DISABLED, ACCENT_INK, ACCENT_SOFT;
    static int SUCCESS, CONTROL_ERROR, WARNING;
    static int PANEL, SETTINGS_PANEL, SHEET, SHEET_BORDER, DIVIDER;
    static int CONTROL_NORMAL, CONTROL_HOVER, CONTROL_DISABLED, CONTROL_BORDER_REST;
    static int CONTROL_TRACK, CONTROL_TRACK_SELECTED, SCROLL_TRACK, SCROLL_THUMB;
    static int MODULE_CARD, MODULE_CARD_HOVER, DETAIL_CARD;
    static int LIST_ROW, LIST_ROW_HOVER, LIST_ROW_SELECTED, PATCH_ROW, PATCH_ROW_HOVER;
    static int FINDER_ROW, FINDER_ROW_HOVER, FINDER_ROW_SELECTED;
    private static SettingsAppearance appearance;
    private static int backdropTop, backdropBottom, panelTint;
    private static final Identifier COMPASS = sprite("compass");
    private static final Identifier BLUEPRINT = sprite("blueprint");
    private static final Identifier PILL_20 = sprite("pill_20");
    private static final Identifier PILL_24 = sprite("pill_24");
    private static final Identifier PILL_28 = sprite("pill_28");
    private static final Identifier PILL_40 = sprite("pill_40");
    private static final Identifier AVATAR_TILE = sprite("avatar_tile");
    private static final int[] AVATAR_COLORS = {0xFF264F69, 0xFF245058, 0xFF403E69, 0xFF2B4567, 0xFF54435C};
    private static final Identifier NIGHT_PANEL = sprite("night_panel");
    private static final Identifier MIST_PANEL = sprite("mist_panel");
    private static final Identifier DUSK_PANEL = sprite("dusk_panel");
    private static final Identifier NIGHT_RIDGE = sprite("night_ridge");
    private static final Identifier DUSK_RIDGE = sprite("dusk_ridge");
    private static final Identifier SKY_RIDGE = sprite("sky_ridge");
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

    static {
        apply(SparkFixConfig.appearance());
    }

    static boolean light() { return appearance.theme() == SettingsAppearance.Theme.SKY; }

    static void apply(SettingsAppearance next) {
        if (next.equals(appearance)) return;
        appearance = next;
        boolean sky = light();
        boolean night = next.theme() == SettingsAppearance.Theme.NIGHT;
        TITLE = sky ? 0xFF102842 : 0xFFF7FBFF;
        MUTED = sky ? 0xFF1A3956 : night ? 0xFFE1EBF4 : 0xFFEBF4FF;
        SECONDARY = sky ? 0xFF2B4764 : night ? 0xFFB9CBD8 : 0xFFD3E7FF;
        DISABLED = sky ? 0xFF52677E : night ? 0xFF9FAFBE : 0xFFB2C6E1;
        ACCENT_INK = sky ? 0xFF144C94 : night ? 0xFF9BC0FF : 0xFFBBDFFF;
        ACCENT_SOFT = sky ? 0x4070A1F6 : 0x3C70A1F6;
        SUCCESS = sky ? 0xFF005C52 : night ? 0xFF7BE3BD : 0xFF99F5D6;
        CONTROL_ERROR = sky ? 0xFF922238 : night ? 0xFFFF9EA8 : 0xFFFFB7C3;
        WARNING = sky ? 0xFF774115 : night ? 0xFFFFD486 : 0xFFFFE1A6;
        PANEL = sky ? 0xC5F2FAFF : night ? 0xC8465F73 : 0xC13B608E;
        SETTINGS_PANEL = sky ? 0xAEFFFFFF : night ? 0xAA3A5265 : 0x9F213F6C;
        SHEET = sky ? 0xF6EFF8FF : night ? 0xF0324A60 : 0xF034527C;
        SHEET_BORDER = sky ? 0x864477AA : night ? 0x8F85A7BA : 0x99AACDF9;
        DIVIDER = sky ? 0x554574A4 : night ? 0x6B658AA0 : 0x68A4C8F6;
        CONTROL_NORMAL = sky ? 0xA8F8FCFF : night ? 0xAA4D6978 : 0xAB628ABF;
        CONTROL_HOVER = sky ? 0xD0C7E5FF : night ? 0xC862899B : 0xD16A94D0;
        CONTROL_DISABLED = sky ? 0x648CA8C2 : night ? 0x702D4257 : 0x681D3455;
        CONTROL_BORDER_REST = sky ? 0x704B7FAB : night ? 0x6D82B2C4 : 0x6094BDF9;
        CONTROL_TRACK = sky ? 0xB2708CAA : night ? 0xC0526E82 : 0xAC223E67;
        CONTROL_TRACK_SELECTED = sky ? 0xFF287AD0 : night ? 0xFF2B998F : 0xFF427FD7;
        SCROLL_TRACK = sky ? 0x34476E98 : night ? 0x3A6682A0 : 0x4895BBF0;
        SCROLL_THUMB = sky ? 0xCB345F95 : night ? 0xC895BBD4 : 0xD0A8CEFF;
        MODULE_CARD = sky ? 0x99F9FDFF : night ? 0xA538526A : 0x7F1F3D68;
        MODULE_CARD_HOVER = sky ? 0xC1DCF0FF : night ? 0xC64D708C : 0xB55A80B6;
        DETAIL_CARD = sky ? 0x85D4E9FF : night ? 0x96364F66 : 0x63182F54;
        LIST_ROW = sky ? 0x90F3FAFF : night ? 0x8F445F6E : 0x7E3E638E;
        LIST_ROW_HOVER = sky ? 0xBCDAEDFF : night ? 0xA85B7F91 : 0xA35279A7;
        LIST_ROW_SELECTED = sky ? 0xC5B9DBFF : night ? 0xC8648BA3 : 0xB24D76AC;
        PATCH_ROW = night ? 0x94516E7E : MODULE_CARD;
        PATCH_ROW_HOVER = night ? 0xBC658AA0 : MODULE_CARD_HOVER;
        FINDER_ROW = night ? 0xA5365068 : MODULE_CARD;
        FINDER_ROW_HOVER = night ? 0xC64B6E88 : MODULE_CARD_HOVER;
        FINDER_ROW_SELECTED = night ? 0xD25581A0 : LIST_ROW_SELECTED;
        float brightness = next.brightness() / 100f;
        backdropTop = sky ? blend(0xB3264360, 0x5685B8FF, brightness)
                : night ? blend(0xEB050B17, 0x600B192D, brightness)
                : blend(0xD811213B, 0x465C93EA, brightness);
        backdropBottom = sky ? blend(0xB117304D, 0x5296D8FF, brightness)
                : night ? backdropTop : blend(0xE7091224, 0x47244071, brightness);
        int opacity = Math.round((100 - next.transparency()) * 2.55f);
        panelTint = opacity << 24 | 0xFFFFFF;
    }

    static void background(GuiGraphicsExtractor graphics, int width, int height) {
        graphics.fillGradient(0, 0, width, height, backdropTop, backdropBottom);
    }

    static void blur(GuiGraphicsExtractor graphics) {
        // 26.2 extracts fresh options before the GUI every frame. Change only this frame's
        // vanilla post-process radius. Do not touch Options or request a second blur pass.
        var options = Minecraft.getInstance().gameRenderer.gameRenderState().optionsRenderState;
        int radius = appearance.blur() == SettingsAppearance.GAME_BLUR
                ? options.menuBackgroundBlurriness : appearance.blur();
        if (radius <= 0) return;
        options.menuBackgroundBlurriness = radius;
        graphics.blurBeforeThisStratum();
    }

    /** Stable across the archive, locations and wishlist even when a player's alias changes. */
    record Initial(String letter, int tint) {
        static Initial of(String key, String account) {
            String letter = account.isBlank() ? "?" : account.substring(0, account.offsetByCodePoints(0, 1));
            return new Initial(letter, AVATAR_COLORS[Math.floorMod(key.hashCode(), AVATAR_COLORS.length)]);
        }

        void draw(GuiGraphicsExtractor graphics, Font font, int x, int y) {
            roundedRect(graphics, x, y, 26, 26, 5, tint);
            graphics.text(font, letter, x + 13 - font.width(letter) / 2, y + 9, 0xFFF7FBFF, false);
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

    static void ridge(GuiGraphicsExtractor graphics, SettingsAppearance.Theme theme, int right, int top, int width) {
        if (width < 64) return;
        Identifier sprite = switch (theme) {
            case SKY -> SKY_RIDGE;
            case DUSK -> DUSK_RIDGE;
            case NIGHT -> NIGHT_RIDGE;
        };
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, right - width, top, width, Math.round(width * 38f / 176));
    }

    static void sheet(GuiGraphicsExtractor graphics, int left, int top, int width, int height) {
        if (width <= 0 || height <= 0) return;
        Identifier texture = switch (appearance.theme()) {
            case SKY -> MIST_PANEL;
            case DUSK -> DUSK_PANEL;
            case NIGHT -> NIGHT_PANEL;
        };
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, texture, left, top, width, height, panelTint);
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
            if (icon) glyph.draw(graphics, center - 8, y - 24, ACCENT_INK);
            for (var line : lines) {
                graphics.text(font, line, center - font.width(line) / 2, y, color, false);
                y += step;
            }
        }
    }

    static void heading(GuiGraphicsExtractor graphics, Font font, Component title, int left, int y,
                        int width, Glyph glyph) {
        heading(graphics, font, visual(fit(font, title.getString(), width - 21)), left, y, glyph);
    }

    static void heading(GuiGraphicsExtractor graphics, Font font, FormattedCharSequence line,
                        int left, int y, Glyph glyph) {
        glyph.draw(graphics, left, y - 4, glyph == Glyph.SPARK ? 0xFFFFFFFF : ACCENT_INK);
        graphics.text(font, line, left + 21, y, TITLE, false);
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

    /** The same bidirectional layout as GuiGraphicsExtractor.text(String), reusable while the text is unchanged. */
    static FormattedCharSequence visual(String text) {
        return Language.getInstance().getVisualOrder(FormattedText.of(text));
    }

    static void textField(EditBox field) {
        field.setBordered(false);
        field.setTextShadow(false);
        field.setTextColor(TITLE);
        field.setTextColorUneditable(DISABLED);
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
        HoverFade fade = UNDERLINE_FADES.computeIfAbsent(field, input -> new HoverFade(input.isFocused()));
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
        int hoverColor = withAlpha(light() ? ACCENT_SOFT : 0x28FFFFFF, hoverAmount);
        if ((hoverColor >>> 24) != 0) roundedRect(graphics, x, y, width, height, 6, hoverColor);
        int iconColor = blend(MUTED, ACCENT_INK, hoverAmount * 0.55f);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, expanded ? DISCLOSURE_DOWN : DISCLOSURE_RIGHT,
                x + (width - 10) / 2, y + (height - 10) / 2, 10, 10, iconColor);
    }

    /** Widget-local text layout. Never retain screens or language data in a global cache. */
    static final class Caption {
        private Font lastFont;
        private Language language;
        private Component lastMessage;
        private int width;
        private FormattedCharSequence line;
        private int textWidth;
        private List<FormattedCharSequence> lines;

        private void update(Font font, Component message, int available) {
            if (font == lastFont && message == lastMessage && width == available && language == Language.getInstance()) return;
            lastFont = font;
            language = Language.getInstance();
            lastMessage = message;
            width = available;
            line = null;
            lines = null;
        }

        void draw(GuiGraphicsExtractor graphics, Font font, Component message, int x, int y, int available,
                  int color, boolean centered) {
            update(font, message, available);
            if (line == null) {
                String text = fit(font, message.getString(), available);
                textWidth = font.width(text);
                line = visual(text);
            }
            if (textWidth > 0) graphics.text(font, line, centered ? x + (available - textWidth) / 2 : x, y, color, false);
        }

        List<FormattedCharSequence> wrap(Font font, Component message, int available) {
            update(font, message, available);
            if (lines == null) lines = font.split(message, Math.max(1, available));
            return lines;
        }
    }

    static void toggle(GuiGraphicsExtractor graphics, Font font, Component message, Caption caption,
                       int x, int y, int width, int height, float selectedAmount, float hoverAmount) {
        int hoverColor = withAlpha(light() ? ACCENT_SOFT : 0x28FFFFFF, hoverAmount);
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
                case 28 -> PILL_28;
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

