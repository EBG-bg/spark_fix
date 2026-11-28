package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.Map;
import java.util.WeakHashMap;

/** Shared decoration and real-time motion primitives matching the original 2.1.9 translucent cool-glass palette. */
final class IntegrationSettingsStyle {
    // Original 2.1.9 translucent CozyUI black glass + sky-blue (#87B1F9 / #6694DE) + teal (#47AD90) palette.
    static final int PANEL = 0x26000000;
    static final int SETTINGS_PANEL = 0x40000000;
    static final int MODULE_CARD = 0x14FFFFFF;
    static final int MODULE_CARD_HOVER = 0x28FFFFFF;
    static final int MUTED = 0xFFE0E5ED;
    static final int TITLE = 0xFFFFFFFF;
    static final int ACCENT = 0xFF87B1F9;
    static final int ACCENT_HOVER = 0xFF6694DE;
    static final int ACCENT_SOFT = 0x3387B1F9;
    static final int SECONDARY = 0xFFB8C7DC;
    static final int DIVIDER = 0x4887B1F9;
    static final int SHEET = 0x5E1B283A;
    static final int COLLECTION_SHEET = 0x4A1D2B3E;
    static final int SHEET_BORDER = 0x589CC2FA;
    static final int CONTROL_NORMAL = 0x523B506D;
    static final int CONTROL_HOVER = 0x7A5476A2;
    static final int CONTROL_DISABLED = 0x382C3748;
    static final int CONTROL_BORDER = 0xFF87B1F9;
    static final int CONTROL_BORDER_REST = 0x5887B1F9;
    static final int CONTROL_TRACK = 0x70525D6C;
    static final int CONTROL_TRACK_SELECTED = 0xB347AD90;
    static final int CONTROL_THUMB = 0xFFF3F7FB;
    static final int SCROLL_TRACK = 0x30FFFFFF;
    static final int SCROLL_THUMB = 0xC8DCEBFF;
    static final int SUCCESS = 0xFF6AD4AE;
    static final int DISABLED = 0xFF93A3B8;
    static final int CONTROL_ERROR = 0xFFFF8F9A;
    static final int WARNING = 0xFFFFD782;
    static final int LIST_ROW = 0x1CFFFFFF;
    static final int LIST_ROW_SELECTED = 0x4C87B1F9;
    static final int LIST_ROW_HOVER = 0x30D8E9FF;
    static final int PATCH_ROW = 0x30FFFFFF;
    static final int PATCH_ROW_HOVER = 0x48D8E9FF;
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
        roundedRect(graphics, left - 1, top - 1, width + 2, height + 2, 12, SHEET_BORDER);
        roundedRect(graphics, left, top, width, height, 12, SHEET);
    }

    static void collectionSheet(GuiGraphicsExtractor graphics, int left, int top, int width, int height) {
        roundedRect(graphics, left - 1, top - 1, width + 2, height + 2, 12, SHEET_BORDER);
        roundedRect(graphics, left, top, width, height, 12, COLLECTION_SHEET);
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
        underline(graphics, field, hovered, invalid, 2);
    }

    static void underline(GuiGraphicsExtractor graphics, EditBox field, boolean hovered, boolean invalid, int textOffset) {
        // Place the underline tightly below the actual text baseline (2px gap), never detached at the widget bottom.
        int x = field.getX();
        int width = field.getInnerWidth();
        int baselineBottom = field.getY() + Minecraft.getInstance().font.lineHeight + textOffset;
        int y = Math.min(field.getBottom() - 1, baselineBottom);
        drawUnderlineBar(graphics, field, x, y, width, hovered, invalid);
    }

    static void underlineAt(GuiGraphicsExtractor graphics, EditBox field, int x, int y, int width,
                            boolean hovered, boolean invalid) {
        drawUnderlineBar(graphics, field, x, y, width, hovered, invalid);
    }

    private static void drawUnderlineBar(GuiGraphicsExtractor graphics, EditBox field, int x, int y, int width,
                                         boolean hovered, boolean invalid) {
        HoverFade fade = UNDERLINE_FADES.computeIfAbsent(field, ignored -> new HoverFade(field.isFocused()));
        float focus = fade.sample(field.isFocused());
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
            long now = System.nanoTime();
            if (!initialized) {
                initialized = true;
                target = hovered;
                start = hovered ? 1f : 0f;
                changedAt = now;
                return start;
            }
            float elapsed = Math.clamp((now - changedAt) / durationNanos, 0f, 1f);
            float eased = easeOutCubic(elapsed);
            float value = start + ((target ? 1f : 0f) - start) * eased;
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

    /** Frame-rate independent exponential damper for smooth scrolling and sliding indicators. */
    static final class SmoothValue {
        private final float speed;
        private float current;
        private long lastNanos;
        private boolean initialized;

        SmoothValue(float speed) {
            this.speed = speed;
        }

        float step(float target) {
            long now = System.nanoTime();
            if (!initialized) {
                initialized = true;
                current = target;
                lastNanos = now;
                return current;
            }
            float dt = Math.clamp((now - lastNanos) / 1_000_000_000f, 0f, 0.1f);
            lastNanos = now;
            float factor = 1f - (float) Math.exp(-speed * dt);
            current += (target - current) * factor;
            if (Math.abs(target - current) < 0.05f) current = target;
            return current;
        }

        void snap(float value) {
            current = value;
            lastNanos = System.nanoTime();
            initialized = true;
        }
    }

    static int blend(int from, int to, float amount) {
        float t = Math.clamp(amount, 0f, 1f);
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

    static void toggle(GuiGraphicsExtractor graphics, Font font, Component message,
                       int x, int y, int width, int height, boolean selected, boolean hovered) {
        toggle(graphics, font, message, x, y, width, height, selected ? 1f : 0f, hovered ? 1f : 0f);
    }

    static void toggle(GuiGraphicsExtractor graphics, Font font, Component message,
                       int x, int y, int width, int height, boolean selected, float hoverAmount) {
        toggle(graphics, font, message, x, y, width, height, selected ? 1f : 0f, hoverAmount);
    }

    static void toggle(GuiGraphicsExtractor graphics, Font font, Component message,
                       int x, int y, int width, int height, float selectedAmount, float hoverAmount) {
        int hoverColor = blend(0x00FFFFFF, 0x28FFFFFF, hoverAmount);
        if ((hoverColor >>> 24) != 0) roundedRect(graphics, x, y, width, height, 7, hoverColor);
        var lines = font.split(message, Math.max(1, width - 48));
        int textY = y + (height - lines.size() * font.lineHeight) / 2;
        for (var line : lines) {
            graphics.text(font, line, x + 5, textY, TITLE);
            textY += font.lineHeight;
        }
        int trackX = x + width - 36;
        int trackY = y + (height - 18) / 2;
        int trackColor = blend(CONTROL_TRACK, CONTROL_TRACK_SELECTED, selectedAmount);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, TOGGLE_TRACK, trackX, trackY, 32, 18, trackColor);
        int thumbX = trackX + Math.round(3f + 14f * Math.clamp(selectedAmount, 0f, 1f));
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, TOGGLE_THUMB, thumbX, trackY + 3, 12, 12, CONTROL_THUMB);
    }

    static void moduleToggleOutline(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
                                    float hoverAmount) {
        int color = blend(ACCENT, ACCENT_HOVER, hoverAmount);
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

