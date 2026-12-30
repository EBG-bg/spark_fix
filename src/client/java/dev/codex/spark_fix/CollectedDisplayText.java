// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** A local snapshot of display text. Keep visible styling without retaining server events or fonts. */
record CollectedDisplayText(List<Span> runs) {
    static final int LIMIT = 512;
    private static final int BOLD = 1, ITALIC = 2, UNDERLINE = 4, STRIKE = 8, OBFUSCATE = 16;
    private static final String ELLIPSIS = "\u2026";

    CollectedDisplayText {
        runs = List.copyOf(runs);
        int length = 0;
        for (Span run : runs) {
            length += run.text().length();
            if (length > LIMIT) throw new IllegalArgumentException("Collected name is too long");
        }
    }

    record Span(String text, Integer color, int flags) {
        Span {
            if (text.isEmpty() || flags < 0 || flags > 31 || (color != null && (color < 0 || color > 0xFFFFFF))) {
                throw new IllegalArgumentException("Invalid collected name style");
            }
        }

        static Span of(String text, Style style) {
            return new Span(text, style.getColor() == null ? null : style.getColor().getValue(),
                    (style.isBold() ? BOLD : 0) | (style.isItalic() ? ITALIC : 0)
                            | (style.isUnderlined() ? UNDERLINE : 0) | (style.isStrikethrough() ? STRIKE : 0)
                            | (style.isObfuscated() ? OBFUSCATE : 0));
        }

        Style style() {
            Style style = color == null ? Style.EMPTY : Style.EMPTY.withColor(color);
            return style.withBold((flags & BOLD) != 0).withItalic((flags & ITALIC) != 0)
                    .withUnderlined((flags & UNDERLINE) != 0).withStrikethrough((flags & STRIKE) != 0)
                    .withObfuscated((flags & OBFUSCATE) != 0);
        }
    }

    static CollectedDisplayText readTab(Component text, String account) {
        // Plain account labels carry no nickname or styling. Styled and legacy-formatted names still need parsing.
        if (text != null && account.equals(text.tryCollapseToString()) && account.length() <= 128
                && Capture.isPlain(account) && account.equals(account.strip())) return null;
        return read(text);
    }

    static CollectedDisplayText read(Component text) {
        if (text == null) return null;
        String literal = text.tryCollapseToString();
        if (literal != null && literal.length() <= LIMIT && Capture.isPlain(literal)) {
            return literal.isBlank() ? null : new CollectedDisplayText(List.of(new Span(literal, null, 0)));
        }
        var builder = new Capture();
        text.visit((style, value) -> {
            builder.append(value, style);
            return builder.remaining == 0 ? Optional.of(Boolean.TRUE) : Optional.empty();
        }, Style.EMPTY);
        var snapshot = new CollectedDisplayText(builder.runs);
        return snapshot.plain().isBlank() ? null : snapshot;
    }

    static Component label(String legacy) {
        var snapshot = read(Component.literal(legacy));
        return snapshot == null ? Component.empty() : snapshot.component();
    }

    /** Plain label for collection indexes. Parse styled names without building a component tree. */
    static String playerLabel(CollectedPlayerStore.View view, String fallback) {
        if (view == null) return fallback;
        String name = view.displayName();
        if (name.length() > LIMIT || !Capture.isPlain(name)) {
            var capture = new Capture();
            capture.append(name, Style.EMPTY);
            name = new CollectedDisplayText(capture.runs).plain();
        }
        if (name.isBlank()) return fallback;
        String account = view.player().name();
        return view.names().mainNames().isEmpty() || account.isBlank() ? name : name + " (" + account + ")";
    }

    String plain() {
        if (runs.size() == 1) return runs.getFirst().text();
        var text = new StringBuilder();
        for (Span run : runs) text.append(run.text());
        return text.toString();
    }

    boolean styled() {
        for (Span run : runs) if (run.color() != null || run.flags() != 0) return true;
        return false;
    }

    Component component() {
        var text = Component.empty();
        for (Span run : runs) text.append(Component.literal(run.text()).setStyle(run.style()));
        return text;
    }

    static FormattedCharSequence fit(Font font, Component text, int maxWidth) {
        int ellipsisWidth = font.width(ELLIPSIS);
        if (maxWidth < ellipsisWidth) return FormattedCharSequence.EMPTY;
        if (font.width(text) <= maxWidth) return text.getVisualOrderText();
        return Language.getInstance().getVisualOrder(FormattedText.composite(
                font.substrByWidth(text, maxWidth - ellipsisWidth), FormattedText.of(ELLIPSIS)));
    }

    private static final class Capture {
        private final List<Span> runs = new ArrayList<>();
        private int remaining = LIMIT;

        void append(String value, Style base) {
            if (value.isEmpty()) return;
            if (value.length() <= remaining && isPlain(value)) {
                runs.add(Span.of(value, base));
                remaining -= value.length();
                return;
            }
            Style style = base;
            var text = new StringBuilder();
            // Styles in the component and literal legacy markers can both occur in one display name.
            for (int i = 0; i < value.length() && remaining > 0;) {
                char marker = value.charAt(i);
                if ((marker == '\u00A7' || marker == '&') && i + 1 < value.length()) {
                    char code = Character.toLowerCase(value.charAt(i + 1));
                    if (code == '#' || code == 'x') {
                        int step = code == '#' ? 1 : 2;
                        int rgb = hex(value, i + 2, marker, step);
                        if (rgb >= 0) {
                            emit(text, style);
                            style = Style.EMPTY.withColor(rgb);
                            i += 2 + 6 * step;
                            continue;
                        }
                    }
                    ChatFormatting format = ChatFormatting.getByCode(code);
                    if (format != null) {
                        emit(text, style);
                        style = format == ChatFormatting.RESET ? base : style.applyLegacyFormat(format);
                        i += 2;
                        continue;
                    }
                }
                int cp = value.codePointAt(i);
                int chars = Character.charCount(cp);
                i += chars;
                if (cp == '\n' || cp == '\r' || cp == '\t') cp = ' ';
                if (Character.isISOControl(cp) || (cp >= 0xD800 && cp <= 0xDFFF)) continue;
                if (chars > remaining) { remaining = 0; break; }
                text.appendCodePoint(cp == '\u00A7' ? '\uFFFD' : cp);
                remaining -= chars;
            }
            emit(text, style);
        }

        private static boolean isPlain(String value) {
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == '§' || c == '&' || Character.isISOControl(c) || Character.isSurrogate(c)) return false;
            }
            return true;
        }

        private void emit(StringBuilder text, Style style) {
            if (text.isEmpty()) return;
            runs.add(Span.of(text.toString(), style));
            text.setLength(0);
        }

        private static int hex(String value, int i, char marker, int step) {
            if (i + 6 * step > value.length()) return -1;
            int rgb = 0;
            for (int j = 0; j < 6; j++, i += step) {
                if (step == 2 && value.charAt(i) != marker) return -1;
                int digit = Character.digit(value.charAt(i + step - 1), 16);
                if (digit < 0) return -1;
                rgb = (rgb << 4) | digit;
            }
            return rgb;
        }
    }
}
