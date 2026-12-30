// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.network.chat.Component;

final class CollectPlayersIconButton extends Button {
    private static final float ROLL_DURATION_NANOS = 220_000_000f;
    private static CollectedPlayerTextures textures;
    private static CollectPlayers.ModulePortrait shown;
    private static CollectPlayers.ModulePortrait outgoing;
    private static long changedAt;

    static Button forPauseMenu(Minecraft client, PauseScreen pause, int x, int y) {
        return new CollectPlayersIconButton(x, y, () -> client.setScreenAndShow(new CollectPlayersScreen(pause)));
    }

    CollectPlayersIconButton(int x, int y, Runnable open) {
        super(x, y, 20, 20, Component.translatable("gui.spark_fix.collect_players.title"),
                ignored -> open.run(), DEFAULT_NARRATION);
        setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.collect_players.open")));
    }

    static void drawHead(GuiGraphicsExtractor graphics, int x, int y, int size) {
        long now = System.nanoTime();
        var preview = CollectPlayers.modulePortrait(now / 3_000_000_000L);
        if (textures == null) textures = new CollectedPlayerTextures(Minecraft.getInstance());
        if (preview == null) {
            shown = null;
            outgoing = null;
        } else if (!preview.equals(shown) && textures.layeredHeadReady(preview)) {
            outgoing = shown;
            shown = preview;
            changedAt = now;
        }
        float raw = Math.clamp((now - changedAt) / ROLL_DURATION_NANOS, 0f, 1f);
        float eased = IntegrationSettingsStyle.HoverFade.easeOutCubic(raw);
        if (outgoing != null && raw < 1f) {
            int offset = Math.round(size * eased);
            graphics.enableScissor(x, y, x + size, y + size);
            textures.drawLayeredHead(graphics, outgoing, x, y - offset, size);
            textures.drawLayeredHead(graphics, shown, x, y + size - offset, size);
            graphics.disableScissor();
            return;
        }
        outgoing = null;
        if (!textures.drawLayeredHead(graphics, shown, x, y, size)) {
            PlayerFaceExtractor.extractRenderState(graphics, CollectPlayers.MODULE_ICON, x, y, size, true, false, -1);
        }
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        extractDefaultSprite(graphics);
        drawHead(graphics, getX() + 2, getY() + 2, 16);
    }
}
