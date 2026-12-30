// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.lang.foreign.Arena;
import java.util.HashMap;
import java.util.Map;

/** Render-thread storage for font sources retained by an ImGui atlas. */
public final class FontAtlasBuffers {
    // ImGuiIO reuses a Java wrapper across contexts. Native atlases have distinct lifetimes.
    private static final Map<Long, Arena> LIVE = new HashMap<>();

    private FontAtlasBuffers() {}

    static Arena forAtlas(long atlas) {
        return LIVE.computeIfAbsent(atlas, ignored -> Arena.ofShared());
    }

    public static void cleared(long atlas) {
        Arena inputs = LIVE.remove(atlas);
        if (inputs != null) inputs.close();
    }
}
