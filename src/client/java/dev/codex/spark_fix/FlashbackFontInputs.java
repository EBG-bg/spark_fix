// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import imgui.moulberry90.ImFont;
import imgui.moulberry90.ImFontAtlas;
import imgui.moulberry90.ImFontConfig;
import imgui.moulberry90.ImGui;
import org.lwjgl.system.MemoryUtil;

import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;

/** Dear ImGui 1.90.9 copies unowned TTF data in AddFont but borrows the glyph ranges. */
public final class FlashbackFontInputs {
    private static final int GLYPH_RANGES = 56;
    private static final int THROUGH_GLYPH_ADVANCE = 72;
    private static final boolean SUPPORTED = checkLayout();

    private FlashbackFontInputs() {}

    private static boolean checkLayout() {
        if (ValueLayout.ADDRESS.byteSize() == Long.BYTES && "1.90.9".equals(ImGui.getVersion())) {
            ImFontConfig probe = new ImFontConfig();
            try {
                probe.setGlyphOffset(37.5F, -0.25F);
                probe.setGlyphMinAdvanceX(4.5F);
                probe.setGlyphMaxAdvanceX(11.25F);
                ByteBuffer view = MemoryUtil.memByteBuffer(probe.ptr, THROUGH_GLYPH_ADVANCE);
                if (view.getFloat(44) == 37.5F && view.getFloat(48) == -0.25F
                        && view.getLong(GLYPH_RANGES) == 0 && view.getFloat(64) == 4.5F
                        && view.getFloat(68) == 11.25F && !probe.getFontDataOwnedByAtlas()) return true;
            } finally {
                probe.destroy();
            }
        }
        PatchHooks.skip("flashback_font_inputs", "ImGui " + ImGui.getVersion());
        return false;
    }

    public static ImFont add(ImFontAtlas atlas, byte[] data, float size, ImFontConfig config, short[] ranges) {
        if (!SUPPORTED || config == null || config.getFontDataOwnedByAtlas()
                || ranges == null || ranges.length == 0 || ranges[ranges.length - 1] != 0) return null;
        ByteBuffer view = MemoryUtil.memByteBuffer(config.ptr, THROUGH_GLYPH_ADVANCE);
        if (view.getLong(GLYPH_RANGES) != 0) return null;

        var glyphs = FontAtlasBuffers.forAtlas(atlas.ptr).allocateFrom(ValueLayout.JAVA_SHORT, ranges);
        view.putLong(GLYPH_RANGES, glyphs.address());
        try {
            return atlas.addFontFromMemoryTTF(data, size, config);
        } finally {
            view.putLong(GLYPH_RANGES, 0);
        }
    }
}
