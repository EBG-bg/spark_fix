// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.fabricmc.fabric.api.client.screen.v1.Screens;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class PauseMenuTools {
    private PauseMenuTools() {}

    static void add(Minecraft client, PauseScreen pause) {
        boolean finder = SparkFixConfig.structureFinderEnabledAtStartup();
        boolean collect = SparkFixConfig.collectPlayersEnabled();
        if (!pause.showsPauseMenu() || !(finder || collect)) return;
        var widgets = Screens.getWidgets(pause);
        int span = finder && collect ? 44 : 20;
        var slot = findSlot(widgets, pause.width, pause.height, span);
        if (slot == null) return;
        int x = slot.x();
        if (finder) {
            widgets.add(new StructureFinderIconButton(x, slot.y(),
                    ignored -> client.setScreenAndShow(new StructureFinderScreen(pause))));
            x += 24;
        }
        if (collect) widgets.add(new CollectPlayersIconButton(x, slot.y(),
                () -> client.setScreenAndShow(new CollectPlayersScreen(pause))));
    }

    record Slot(int x, int y) {}

    static Slot findSlot(List<AbstractWidget> widgets, int width, int height, int span) {
        int menuLeft = width / 2 - 102;
        int menuRight = width / 2 + 102;
        int menuWidth = 0;
        for (AbstractWidget widget : widgets) {
            if (!widget.visible) continue;
            if (widget.getWidth() > menuWidth && widget.getWidth() >= 100
                    && widget.getX() <= width / 2 && widget.getRight() >= width / 2) {
                menuLeft = widget.getX();
                menuRight = widget.getRight();
                menuWidth = widget.getWidth();
            }
        }
        // Flashback's recording controls form a separate column of 20px buttons.
        // Only buttons inside the main menu belong to its horizontal tool row.
        Map<Integer, int[]> rows = new LinkedHashMap<>();
        for (AbstractWidget widget : widgets) {
            if (!widget.visible || widget.getWidth() != 20 || widget.getHeight() != 20) continue;
            if (widget.getX() < menuLeft || widget.getRight() > menuRight) continue;
            int[] row = rows.computeIfAbsent(widget.getY(), ignored -> new int[]{0, 0});
            row[0]++;
            row[1] = Math.max(row[1], widget.getRight());
        }
        int rowY = height / 2 - 38;
        int right = width / 2 + 100;
        int count = 0;
        for (Map.Entry<Integer, int[]> row : rows.entrySet()) {
            if (row.getValue()[0] <= count) continue;
            count = row.getValue()[0];
            rowY = row.getKey();
            right = row.getValue()[1];
        }
        int preferredX = Math.clamp(right + 4, 4, Math.max(4, width - span - 4));
        // Keep both actions together even when neighboring mods have filled the row.
        for (int dy = 0; dy < height; dy += 24) {
            for (int y : new int[]{rowY - dy, rowY + dy}) {
                if (y < 4 || y + 20 > height - 4) continue;
                for (int dx = 0; dx < width; dx += 4) {
                    for (int x : new int[]{preferredX + dx, preferredX - dx}) {
                        if (x >= 4 && x + span <= width - 4 && freeSlot(widgets, x, y, span)) return new Slot(x, y);
                    }
                }
            }
        }
        return null;
    }

    private static boolean freeSlot(List<AbstractWidget> widgets, int x, int y, int span) {
        for (AbstractWidget widget : widgets) {
            if (widget.visible && x < widget.getRight() && x + span > widget.getX()
                    && y < widget.getBottom() && y + 20 > widget.getY()) return false;
        }
        return true;
    }
}
