// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.ColoredRectangleRenderState;
import net.minecraft.client.renderer.state.gui.GuiItemRenderState;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.client.renderer.state.gui.ScreenArea;
import net.minecraft.client.renderer.state.gui.TiledBlitRenderState;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Per GuiRenderState, used only while its layers are append-only during extraction. */
public final class GuiLayerIndex {
    public static final int MIN_SIZE = 64;
    private static final int SHIFT = 4; // 16 GUI pixels, the size of an ordinary item.
    private static final int CELLS = 512;
    private final ArrayList<Layer> layers = new ArrayList<>();
    private int active;

    public void clear() {
        while (active > 0) layers.get(--active).items = null;
    }

    public boolean intersects(ScreenRectangle query, List<? extends ScreenArea> items) {
        for (int i = 0; i < active; i++) {
            Layer layer = layers.get(i);
            if (layer.items == items) return layer.intersects(query);
        }
        if (active == layers.size()) layers.add(new Layer());
        Layer layer = layers.get(active++);
        layer.begin(items);
        return layer.intersects(query);
    }

    // Half-open edges match ScreenRectangle.intersects, including negative screen coordinates.
    // Use the full test for degenerate or wide rectangles, without expanding a huge tile range.
    public static boolean fits(ScreenRectangle r) {
        return r.right() > r.left() && r.bottom() > r.top()
                && ((r.right() - 1) >> SHIFT) - (r.left() >> SHIFT) < 4
                && ((r.bottom() - 1) >> SHIFT) - (r.top() >> SHIFT) < 4;
    }

    private static int cell(int x, int y) {
        return (x + 37 * y) & (CELLS - 1);
    }

    private static final class Layer {
        private List<? extends ScreenArea> items;
        private final int[] heads = new int[CELLS + 1];
        // Each pair stores the element index and the previous link. Zero ends the chain.
        private int[] links = new int[512];
        private int used, indexed;

        void begin(List<? extends ScreenArea> items) {
            this.items = items;
            Arrays.fill(heads, 0);
            used = 2;
            indexed = 0;
        }

        boolean intersects(ScreenRectangle query) {
            int size = items.size();
            while (indexed < size) {
                add(items.get(indexed));
                indexed++;
            }
            if (check(CELLS, query)) return true;
            int lastX = (query.right() - 1) >> SHIFT;
            int lastY = (query.bottom() - 1) >> SHIFT;
            for (int y = query.top() >> SHIFT; y <= lastY; y++) {
                for (int x = query.left() >> SHIFT; x <= lastX; x++) {
                    if (check(cell(x, y), query)) return true;
                }
            }
            return false;
        }

        private void add(ScreenArea area) {
            // Custom elements can move. Re-read their bounds for every query.
            if (!(area instanceof ColoredRectangleRenderState || area instanceof BlitRenderState
                    || area instanceof TiledBlitRenderState || area instanceof GuiItemRenderState
                    || area instanceof GuiTextRenderState)) {
                link(CELLS);
                return;
            }
            ScreenRectangle rect = area.bounds();
            if (rect == null) return;
            if (!fits(rect)) {
                link(CELLS);
                return;
            }
            int lastX = (rect.right() - 1) >> SHIFT;
            int lastY = (rect.bottom() - 1) >> SHIFT;
            for (int y = rect.top() >> SHIFT; y <= lastY; y++) {
                for (int x = rect.left() >> SHIFT; x <= lastX; x++) link(cell(x, y));
            }
        }

        private void link(int cell) {
            if (used == links.length) links = Arrays.copyOf(links, links.length * 2);
            links[used] = indexed;
            links[used + 1] = heads[cell];
            heads[cell] = used;
            used += 2;
        }

        private boolean check(int cell, ScreenRectangle query) {
            for (int at = heads[cell]; at != 0; at = links[at + 1]) {
                ScreenRectangle bounds = items.get(links[at]).bounds();
                if (bounds != null && bounds.intersects(query)) return true;
            }
            return false;
        }
    }
}
