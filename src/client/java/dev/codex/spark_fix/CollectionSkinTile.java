// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;

import static dev.codex.spark_fix.CollectedPlayerStore.SkinMark;

/** Shared rendering for the history grid, detail strip and merge status. */
final class CollectionSkinTile {
    private CollectionSkinTile() { }

    static void draw(GuiGraphicsExtractor g, CollectedPlayerTextures textures, CollectedSkinHistory.Entry entry,
                     SkinMark mark, int x, int y, int size, boolean active, boolean hovered) {
        if (active) IntegrationSettingsStyle.tile(g, x - 1, y - 1, size + 2, IntegrationSettingsStyle.ACCENT);
        int fill = active ? IntegrationSettingsStyle.LIST_ROW_SELECTED
                : hovered ? IntegrationSettingsStyle.LIST_ROW_HOVER : IntegrationSettingsStyle.MODULE_CARD;
        IntegrationSettingsStyle.tile(g, x, y, size, fill);
        int inset = size > 32 ? 3 : 2;
        textures.drawThumbnail(g, entry, x + inset, y + inset, size - 2 * inset);
        if (mark != null) badge(g, x + size - 8, y + size - 8, mark);
    }

    static String markLabel(SkinMark mark) {
        if (mark == SkinMark.STAMPED) return "skin_mark_stamped";
        return mark == SkinMark.IGNORED ? "skin_mark_ignored" : "skin_mark_none";
    }

    static void badge(GuiGraphicsExtractor graphics, int x, int y, SkinMark mark) {
        int bg = mark == SkinMark.STAMPED ? 0xFF2EA868 : 0xFFC88A3B;
        graphics.fill(x, y, x + 7, y + 7, 0xA83A5268);
        graphics.fill(x + 1, y + 1, x + 6, y + 6, bg);
        if (mark == SkinMark.STAMPED) {
            graphics.fill(x + 2, y + 3, x + 3, y + 5, 0xFFFFFFFF);
            graphics.fill(x + 3, y + 4, x + 4, y + 5, 0xFFFFFFFF);
            graphics.fill(x + 4, y + 2, x + 5, y + 4, 0xFFFFFFFF);
        } else {
            graphics.fill(x + 2, y + 3, x + 5, y + 4, 0xFFFFFFFF);
        }
    }
}
