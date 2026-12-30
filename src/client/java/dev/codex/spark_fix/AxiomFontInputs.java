// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import imgui.moulberry92.ImFont;
import imgui.moulberry92.ImFontAtlas;
import imgui.moulberry92.ImFontConfig;
import imgui.moulberry92.ImGui;
import org.lwjgl.system.MemoryUtil;

import java.lang.foreign.Arena;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;

/** Keeps Axiom's font bytes and glyph ranges valid until ImGui clears their atlas. */
public final class AxiomFontInputs {
    // ImFontConfig in Dear ImGui 1.92.7, 64-bit ABI. The Java binding exposes
    // the struct but its two array setters only lend pointers during the JNI call.
    private static final int FONT_DATA = 40;
    private static final int GLYPH_RANGES = 64;
    private static final int THROUGH_GLYPH_OFFSET = 88;
    private static final boolean SUPPORTED = checkLayout();

    private AxiomFontInputs() {}

    private static boolean checkLayout() {
        if (ValueLayout.ADDRESS.byteSize() == Long.BYTES && "1.92.7".equals(ImGui.getVersion())) {
            ImFontConfig probe = new ImFontConfig();
            try {
                // Verify the public fields on either side of both pointers before writing.
                probe.setFontDataSize(12345);
                probe.setSizePixels(14.25F);
                probe.setGlyphOffset(37.5F, -0.25F);
                ByteBuffer view = MemoryUtil.memByteBuffer(probe.ptr, THROUGH_GLYPH_OFFSET);
                if (view.getLong(FONT_DATA) == 0 && view.getInt(48) == 12345
                        && view.getFloat(60) == 14.25F && view.getLong(GLYPH_RANGES) == 0
                        && view.getFloat(80) == 37.5F && view.getFloat(84) == -0.25F
                        && !probe.getFontDataOwnedByAtlas()) return true;
            } finally {
                probe.destroy();
            }
        }
        PatchHooks.skip("axiom_font_inputs", "ImGui " + ImGui.getVersion());
        return false;
    }

    public static ImFont add(ImFontAtlas atlas, byte[] data, float size, ImFontConfig config, short[] ranges) {
        if (!SUPPORTED || config == null || config.getFontDataOwnedByAtlas()
                || data == null || data.length <= 100 || size <= 0 || ranges == null
                || ranges.length == 0 || ranges[ranges.length - 1] != 0) return null;
        ByteBuffer view = MemoryUtil.memByteBuffer(config.ptr, THROUGH_GLYPH_OFFSET);
        if (view.getLong(FONT_DATA) != 0 || view.getLong(GLYPH_RANGES) != 0) return null;

        Arena arena = FontAtlasBuffers.forAtlas(atlas.ptr);
        var fontData = arena.allocateFrom(ValueLayout.JAVA_BYTE, data);
        var glyphRanges = arena.allocateFrom(ValueLayout.JAVA_SHORT, ranges);
        int previousBytes = config.getFontDataSize();
        float previousSize = config.getSizePixels();
        try {
            view.putLong(FONT_DATA, fontData.address());
            view.putLong(GLYPH_RANGES, glyphRanges.address());
            config.setFontDataSize(data.length);
            config.setSizePixels(size);
            return atlas.addFont(config);
        } finally {
            // AddFont copies the config. Axiom reuses the original for the next font.
            view.putLong(FONT_DATA, 0);
            view.putLong(GLYPH_RANGES, 0);
            config.setFontDataSize(previousBytes);
            config.setSizePixels(previousSize);
        }
    }
}
