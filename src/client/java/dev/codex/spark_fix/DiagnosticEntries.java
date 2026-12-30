// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** One focusable list. Only visible summaries and the single open detail need text layout. */
final class DiagnosticEntries extends Button {
    private static final int GAP = 4;
    private final int step;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", Locale.ROOT)
            .withZone(ZoneId.systemDefault());

    private final DiagnosticsScreen screen;
    private final Font font;
    private final List<ItemTextureDiagnostics.Difference> differences;
    private final List<ItemTextureDiagnostics.Item> items;
    private final List<TextureFaultJournal.Fault> faults;
    private final Line[] lines;
    private final Map<String, Caption> badges = new HashMap<>();
    private final Map<String, FormattedCharSequence> descriptions = new HashMap<>();
    private int selected, expanded = -1, extra;
    private List<FormattedCharSequence> detail = List.of();
    final int offset;

    DiagnosticEntries(DiagnosticsScreen screen, Font font, int offset,
                      List<ItemTextureDiagnostics.Difference> differences,
                      List<ItemTextureDiagnostics.Item> items, List<TextureFaultJournal.Fault> faults) {
        super(screen.panelLeft + 14, 0, screen.panelWidth - 38, 20, label("details"),
                button -> ((DiagnosticEntries) button).toggle(), DEFAULT_NARRATION);
        this.screen = screen;
        this.font = font;
        this.offset = offset;
        int available = screen.viewportBottom - screen.viewportTop - offset + GAP;
        int slots = Math.max(1, available / 37);
        this.step = Math.clamp(available / slots, 37, 42);
        this.differences = differences;
        this.items = items;
        this.faults = faults;
        lines = new Line[differences.size() + items.size() + faults.size()];
        setHeight(Math.max(0, lines.length * step - GAP));
    }

    private static Component label(String key, Object... args) {
        return Component.translatable("config.spark_fix.diagnostics.texture." + key, args);
    }

    static boolean hasIssue(ItemTextureDiagnostics.Item item) {
        if (item.empty()) return true;
        for (var sprite : item.quadSprites()) if (sprite.missing()) return true;
        return false;
    }

    private record Caption(FormattedCharSequence text, int width) { }
    private record Line(FormattedCharSequence name, FormattedCharSequence info, Caption badge,
                        int color, String item, String status, String description) {
        Component narration() { return Component.literal(item + " · " + status + " · " + description); }
    }

    private Line line(int index) {
        if (lines[index] != null) return lines[index];
        String name;
        Component status, info;
        int color;
        if (!faults.isEmpty()) {
            var fault = faults.get(index);
            name = fault.current().item();
            status = BackendOperationText.textureFaultKindText(fault.kind());
            info = label("fault_row", fault.observations(), time(fault.lastSeen()));
            color = fault.kind() == TextureFaultJournal.Kind.MISSING_QUAD_SPRITE
                    ? IntegrationSettingsStyle.CONTROL_ERROR : IntegrationSettingsStyle.WARNING;
        } else if (index < differences.size()) {
            var diff = differences.get(index);
            int split = diff.key().indexOf('|');
            name = split < 0 ? diff.key() : diff.key().substring(0, split);
            boolean changed = diff.kind().equals("RESOLUTION_CHANGED");
            status = label(changed ? "changed" : "pending");
            info = label(changed ? "diff_changed" : "diff_not_reobserved");
            color = changed ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.SECONDARY;
        } else {
            var item = items.get(index - differences.size());
            name = item.item();
            boolean problem = hasIssue(item);
            status = label(item.empty() ? "empty" : problem ? "missing" : "observed");
            info = layers(item);
            color = problem ? IntegrationSettingsStyle.CONTROL_ERROR : IntegrationSettingsStyle.ACCENT_INK;
        }
        int width = getWidth() - 32;
        String tag = status.getString(), description = info.getString();
        var badge = badges.computeIfAbsent(tag, text -> new Caption(IntegrationSettingsStyle.visual(text), font.width(text)));
        var summary = descriptions.computeIfAbsent(description, text -> fit(text, width));
        return lines[index] = new Line(fit(name, width - badge.width() - 10), summary,
                badge, color, name, tag, description);
    }

    private FormattedCharSequence fit(String text, int width) {
        return IntegrationSettingsStyle.visual(IntegrationSettingsStyle.fit(font, text, width));
    }

    private static Component layers(ItemTextureDiagnostics.Item item) {
        return label("layers", item.context(), item.layers(), item.quadSprites().size());
    }

    private static String time(long millis) {
        return TIME.format(Instant.ofEpochMilli(millis));
    }

    private Component details(int index) {
        if (index < differences.size()) {
            var diff = differences.get(index);
            return Component.literal(diff.key()).append("\n")
                    .append(label(diff.kind().equals("RESOLUTION_CHANGED") ? "diff_changed" : "diff_not_reobserved"));
        }
        var fault = faults.isEmpty() ? null : faults.get(index);
        var item = fault == null ? items.get(index - differences.size()) : fault.current();
        var body = item.item().equals(item.model()) ? label("model", item.model()).copy() : Component.literal(item.item());
        if (item.model() != null && !item.model().equals(item.item())) body.append("\n").append(label("model", item.model()));
        body.append("\n").append(layers(item)).append(" · #" + item.variantHash());
        if (item.truncated()) body.append(" · ").append(label("truncated"));
        if (item.definition() != null && item.definition().selectedPack() != null)
            body.append("\n").append(label("pack", item.definition().selectedPack()));
        var missing = item.quadSprites().stream().filter(ItemTextureDiagnostics.Sprite::missing)
                .map(ItemTextureDiagnostics.Sprite::id).limit(4).toList();
        if (!missing.isEmpty()) body.append("\n").append(Component.translatable(
                "gui.spark_fix.diagnostics.fault_missing_sprites", String.join(", ", missing)));
        if (fault == null) {
            if (hasIssue(item)) body.append("\n").append(label("missing_hint"));
            return body;
        }
        body.append("\n").append(Component.translatable("gui.spark_fix.diagnostics.fault_meta",
                fault.generation(), fault.observations(), time(fault.firstSeen()), time(fault.lastSeen())));
        if (fault.kind() == TextureFaultJournal.Kind.EMPTY_AFTER_RELOAD && fault.previous() != null)
            body.append("\n").append(Component.translatable("gui.spark_fix.diagnostics.fault_reload_drop",
                    fault.previous().layers(), fault.previous().quadSprites().size(), item.layers()));
        var packs = fault.currentPacks();
        if (packs != null && !packs.isEmpty()) {
            int shown = Math.min(4, packs.size());
            String names = String.join(" → ", packs.subList(0, shown))
                    + (packs.size() > shown ? " … (+" + (packs.size() - shown) + ")" : "");
            body.append("\n").append(Component.translatable("gui.spark_fix.diagnostics.fault_packs", names));
        }
        if (fault.versions() != null && !fault.versions().isEmpty()) {
            var versions = fault.versions().entrySet().stream().limit(5)
                    .map(e -> e.getKey() + "=" + e.getValue()).toList();
            body.append("\n").append(Component.translatable("gui.spark_fix.diagnostics.fault_versions", String.join(", ", versions)));
        }
        return body;
    }

    private int top(int index) { return index * step + (index > expanded ? extra : 0); }

    private int indexAt(int y) {
        if (expanded < 0 || y < expanded * step) return Math.max(0, y / step);
        return Math.max(expanded, (y - extra) / step);
    }

    private void toggle() {
        int oldTop = top(selected);
        expanded = expanded == selected ? -1 : selected;
        prepareDetails();
        screen.resizeEntries(top(selected) - oldTop);
        screen.reveal(offset + top(selected), Math.min(step - GAP + extra, screen.viewportBottom - screen.viewportTop));
    }

    private void prepareDetails() {
        if (expanded < 0) {
            detail = List.of();
            setMessage(line(selected).narration());
        } else {
            var full = details(expanded);
            detail = font.split(full, getWidth() - 24);
            setMessage(full);
        }
        extra = detail.isEmpty() ? 0 : detail.size() * (font.lineHeight + 2) + 8;
        setHeight(lines.length * step - GAP + extra);
    }

    // A refreshed journal may prepend new observations. Preserve the visible record and the open detail by ID.
    int restoreFrom(DiagnosticEntries old) {
        if (old.expanded >= 0) {
            expanded = locate(old, old.expanded);
            if (expanded >= 0) prepareDetails();
        }
        selected = Math.max(0, locate(old, old.selected));
        if (old.getY() >= screen.viewportTop) return 0;
        int first = old.indexAt(screen.viewportTop - old.getY());
        int next = locate(old, first);
        return next < 0 ? 0 : offset + top(next) - old.offset - old.top(first);
    }

    private int locate(DiagnosticEntries old, int index) {
        if (!old.faults.isEmpty()) {
            String id = old.faults.get(index).id();
            for (int i = 0; i < faults.size(); i++) if (faults.get(i).id().equals(id)) return i;
        } else if (index < old.differences.size()) {
            String key = old.differences.get(index).key();
            for (int i = 0; i < differences.size(); i++) if (differences.get(i).key().equals(key)) return i;
        } else {
            String key = old.items.get(index - old.differences.size()).key();
            for (int i = 0; i < items.size(); i++) if (items.get(i).key().equals(key)) return differences.size() + i;
        }
        return -1;
    }

    @Override public void setFocused(boolean focus) {
        super.setFocused(focus);
        if (!focus) return;
        if (getY() + top(selected) >= screen.viewportBottom || getY() + top(selected + 1) <= screen.viewportTop) {
            selected = Math.min(lines.length - 1, indexAt(screen.viewportTop - getY() + step - 1));
        }
        setMessage(line(selected).narration());
    }

    @Override public boolean isMouseOver(double x, double y) {
        if (!screen.inViewport(x, y) || !super.isMouseOver(x, y)) return false;
        int local = (int) y - getY();
        int index = indexAt(local);
        return local < top(index + 1) - GAP;
    }

    @Override public void onClick(MouseButtonEvent event, boolean doubled) {
        selected = indexAt((int) event.y() - getY());
        super.onClick(event, doubled);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        int page = Math.max(1, (screen.viewportBottom - screen.viewportTop) / step);
        int next = switch (event.key()) {
            case GLFW.GLFW_KEY_UP -> selected - 1;
            case GLFW.GLFW_KEY_DOWN -> selected + 1;
            case GLFW.GLFW_KEY_PAGE_UP -> selected - page;
            case GLFW.GLFW_KEY_PAGE_DOWN -> selected + page;
            case GLFW.GLFW_KEY_HOME -> 0;
            case GLFW.GLFW_KEY_END -> lines.length - 1;
            default -> Integer.MIN_VALUE;
        };
        if (next == Integer.MIN_VALUE) return super.keyPressed(event);
        selected = Math.clamp(next, 0, lines.length - 1);
        setMessage(line(selected).narration());
        screen.reveal(offset + top(selected), step - GAP);
        return true;
    }

    @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float tick) {
        int first = indexAt(screen.viewportTop - getY());
        int hover = isMouseOver(mx, my) ? indexAt(my - getY()) : -1;
        int x = getX(), width = getWidth();
        for (int i = first; i < lines.length; i++) {
            int y = getY() + top(i);
            if (y >= screen.viewportBottom) break;
            boolean open = expanded == i;
            boolean hot = i == hover || (isFocused() && selected == i);
            var row = line(i);
            IntegrationSettingsStyle.roundedRect(g, x, y, width, step - GAP + (open ? extra : 0), 8,
                    hot ? IntegrationSettingsStyle.PATCH_ROW_HOVER : IntegrationSettingsStyle.PATCH_ROW);
            int center = y + (step - GAP) / 2;
            IntegrationSettingsStyle.disclosure(g, x + 4, center - 9, 16, 18, open, hot);
            g.text(font, row.name(), x + 22, center - 11, IntegrationSettingsStyle.TITLE, false);
            g.text(font, row.badge().text(), x + width - 10 - row.badge().width(), center - 11, row.color(), false);
            g.text(font, row.info(), x + 22, center + 3, IntegrationSettingsStyle.SECONDARY, false);
            if (open) {
                int divider = y + step - GAP - 2;
                g.fill(x + 12, divider, x + width - 12, divider + 1, IntegrationSettingsStyle.DIVIDER);
                int lineY = divider + 8;
                for (var text : detail) {
                    if (lineY >= screen.viewportBottom) break;
                    if (lineY + font.lineHeight > screen.viewportTop)
                        g.text(font, text, x + 12, lineY, IntegrationSettingsStyle.SECONDARY, false);
                    lineY += font.lineHeight + 2;
                }
            }
        }
    }
}
