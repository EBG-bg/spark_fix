// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static dev.codex.spark_fix.CollectPlayersScreen.text;
import static dev.codex.spark_fix.IntegrationSettingsStyle.*;

/** A player detail header lasts until the view, font or viewport changes. */
final class CollectedPlayerIdentity {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private final Font font;
    private final int width;
    private final Line name, account, uuid, date;
    private final String initial;

    CollectedPlayerIdentity(Font font, int width, CollectedPlayerStore.View view) {
        this.font = font;
        this.width = width;
        var player = view.player();
        var names = view.names();
        boolean custom = !names.mainNames().isEmpty();
        var real = player.name().isEmpty() ? text("unknown_head_owner") : Component.literal(player.name());
        var label = custom ? CollectedDisplayText.label(view.displayName()) : real;
        initial = Initial.of(player.key(), player.name()).letter();
        name = new Line(label, TITLE);
        if (custom || !names.aliases().isEmpty()) {
            var tip = label.copy();
            if (custom) tip.append("\n").append(text("alias_account_line", real));
            if (!names.aliases().isEmpty()) {
                tip.append("\n").append(text("alias_tooltip_aliases", String.join(", ", names.aliases())));
            }
            name.tooltip = tip;
        }
        Component accountLine = custom ? text("alias_account_line", real) : null;
        if (player.tabName() != null) {
            var tab = player.tabStyle() == null ? Component.literal(player.tabName()) : player.tabStyle().component();
            var tabName = text("tab_name", tab);
            accountLine = custom ? accountLine.copy().append("  ·  ").append(tabName) : tabName;
        }
        account = accountLine == null ? null : new Line(accountLine, SECONDARY);
        uuid = new Line(player.uuid() == null ? text("awaiting_tab") : Component.literal("UUID: " + player.uuid()), SECONDARY);
        Component time;
        if (!player.stamped()) time = text("filter_todo");
        else if (player.stamp() == null || player.stamp().atMillis() <= 0) time = text("detail_stamp_date_unknown");
        else time = text("detail_stamp_date", DATE.format(Instant.ofEpochMilli(player.stamp().atMillis())));
        date = new Line(time, player.stamped() ? SUCCESS : ACCENT_INK);
    }

    String initial() { return initial; }

    void draw(GuiGraphicsExtractor g, int x, int mx, int my) {
        name.draw(g, x, 29, mx, my);
        if (account != null) account.draw(g, x, 41, mx, my);
        uuid.draw(g, x, account == null ? 45 : 53, mx, my);
        date.draw(g, x, account == null ? 61 : 65, mx, my);
    }

    private final class Line {
        private final FormattedCharSequence visible;
        private final int ink;
        private Component tooltip;
        private List<FormattedCharSequence> lines;

        Line(Component label, int ink) {
            visible = CollectedDisplayText.fit(font, label, width);
            if (font.width(label) > width) tooltip = label;
            this.ink = ink;
        }

        void draw(GuiGraphicsExtractor g, int x, int y, int mx, int my) {
            g.text(font, visible, x, y, ink, false);
            if (tooltip == null || mx < x || mx >= x + width || my < y || my >= y + font.lineHeight) return;
            if (lines == null) lines = font.split(tooltip, 260);
            g.setTooltipForNextFrame(font, lines, mx, my);
        }
    }
}
