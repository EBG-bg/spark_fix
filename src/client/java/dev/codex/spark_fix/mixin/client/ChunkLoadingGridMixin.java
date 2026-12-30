// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.debug.DebugScreenEntries;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.server.level.progress.ChunkLoadStatusView;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelLoadingScreen.class)
abstract class ChunkLoadingGridMixin {
    @Shadow @Final private static Object2IntMap<ChunkStatus> COLORS;

    /** The ordinary loading map has contiguous opaque cells. Each column can use runs of one color. */
    @Inject(method = "extractChunksForRendering(Lnet/minecraft/client/gui/GuiGraphicsExtractor;IIIILnet/minecraft/server/level/progress/ChunkLoadStatusView;)V",
            at = @At("HEAD"), cancellable = true)
    private static void sparkFix$drawChunkRuns(GuiGraphicsExtractor graphics, int centerX, int centerY, int size,
                                               int gap, ChunkLoadStatusView view, CallbackInfo ci) {
        if (gap != 0 || size <= 0 || Minecraft.getInstance().debugEntries
                .isCurrentlyEnabled(DebugScreenEntries.VISUALIZE_CHUNKS_ON_SERVER)) return;

        int side = view.radius() * 2 + 1;
        int half = side * size / 2;
        int top = centerY - half;
        for (int column = 0, x = centerX - half; column < side; column++, x += size) {
            int start = top;
            int color = ARGB.opaque(COLORS.getInt(view.get(column, 0)));
            for (int row = 1; row < side; row++) {
                int next = ARGB.opaque(COLORS.getInt(view.get(column, row)));
                if (next == color) continue;
                int edge = top + row * size;
                graphics.fill(x, start, x + size, edge, color);
                start = edge;
                color = next;
            }
            graphics.fill(x, start, x + size, top + side * size, color);
        }
        ci.cancel();
    }
}
