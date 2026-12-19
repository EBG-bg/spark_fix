// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package com.adofaigo.client;

import com.adofaigo.AdofoigoMod;
import dev.codex.spark_fix.AdofoigoLaunchDelayScreen;
import dev.codex.spark_fix.SettingsSaveFeedback;
import dev.codex.spark_fix.SparkFixConfig;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

/** A vanilla-styled 20x20 button with the transparent ADOFAI icon over it. */
public final class AdofoigoIconButton extends Button {
    private static final Component LABEL = Component.translatable("config.spark_fix.adofai_tooltip");
    private static final net.minecraft.resources.Identifier ICON = AdofoigoMod.id("textures/gui/adofai_icon.png");
    private static final long LONG_PRESS_NANOS = 260_000_000L;
    private static final int BUBBLE_MAX_WIDTH = 180;
    private static final int BUBBLE_MIN_WIDTH = 84;
    private static final int BUBBLE_HEIGHT = 28;
    private static final int TRACK_LEFT_OFFSET = 42;
    private static final int TRACK_RIGHT_INSET = 10;
    private static final double DRAG_PIXELS_PER_SECOND =
            (BUBBLE_MAX_WIDTH - TRACK_LEFT_OFFSET - TRACK_RIGHT_INSET)
                    / (double) SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS;
    // Translucent cool-glass + SparkFix accent (#70A1F6) palette.
    private static final int BUBBLE_BG = 0xB81E2D42;
    private static final int BUBBLE_BORDER = 0x8070A1F6;
    private static final int BUBBLE_ACCENT = 0xFF70A1F6;
    private static final int BUBBLE_TEXT = 0xFFFFFFFF;
    private static final int BUBBLE_TRACK = 0x90525D6C;
    private static final int BUBBLE_THUMB = 0xFFF3F7FB;

    private long rightPressStarted;
    private boolean dragActive;
    private double dragAnchorX;
    private double currentMouseX;
    private int dragStartDelay;
    private int previewDelay;
    private Bubble bubble;

    public AdofoigoIconButton(int x, int y, OnPress onPress) {
        super(x, y, 20, 20, LABEL, onPress, DEFAULT_NARRATION);
        refreshDelayTooltip();
    }

    /** Track start X inside a delay bubble of the given width. */
    public static int trackLeft(int bubbleX, int bubbleWidth) {
        return bubbleX + Math.min(TRACK_LEFT_OFFSET, Math.max(12, bubbleWidth / 2));
    }

    /** Track end X inside a delay bubble of the given width. */
    public static int trackRight(int bubbleX, int bubbleWidth) {
        int left = trackLeft(bubbleX, bubbleWidth);
        return Math.max(left + 1, bubbleX + bubbleWidth - TRACK_RIGHT_INSET);
    }

    /**
     * Positions the delay bubble horizontally so the starting delay position on the track
     * aligns directly under {@code anchorX}, clamped cleanly inside the screen bounds.
     */
    public static int alignBubbleX(double anchorX, int startDelay, int bubbleWidth, int screenWidth) {
        int leftOffset = Math.min(TRACK_LEFT_OFFSET, Math.max(12, bubbleWidth / 2));
        int trackSpan = Math.max(1, bubbleWidth - leftOffset - TRACK_RIGHT_INSET);
        double startFraction = Math.clamp(startDelay, 0, SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS)
                / (double) SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS;
        int desiredX = (int) Math.round(anchorX - leftOffset - startFraction * trackSpan);
        return Math.clamp(desiredX, 4, Math.max(4, screenWidth - bubbleWidth - 4));
    }

    /** Maps the current cursor X directly 1:1 onto the slider track range [0, MAX_DELAY]. */
    public static int delayForTrackX(int trackLeft, int trackRight, double mouseX) {
        int span = Math.max(1, trackRight - trackLeft);
        double fraction = Math.clamp((mouseX - trackLeft) / (double) span, 0.0, 1.0);
        return Math.clamp((int) Math.round(fraction * SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS),
                0, SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS);
    }

    /** Locks the visible pointer/knob X pixel-synchronously to the cursor X within the track. */
    public static int knobXForMouse(int trackLeft, int trackRight, double mouseX) {
        return Math.clamp((int) Math.round(mouseX), trackLeft, Math.max(trackLeft, trackRight));
    }

    /** Pure horizontal drag mapping kept consistent with the 1:1 slider track scale. */
    public static int computeDraggedDelay(int startDelay, double anchorX, double currentX) {
        int deltaSeconds = (int) Math.round((currentX - anchorX) / DRAG_PIXELS_PER_SECOND);
        return Math.clamp(startDelay + deltaSeconds, 0, SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS);
    }

    public void registerGestureOverlay(Screen screen) {
        ScreenMouseEvents.allowMouseDrag(screen).register((parent, event, dx, dy) -> {
            if (!tracking(event)) return true;
            currentMouseX = event.x();
            updatePreview(parent, event.x());
            return false;
        });
        ScreenMouseEvents.allowMouseRelease(screen).register((parent, event) -> {
            if (!tracking(event)) return true;
            currentMouseX = event.x();
            boolean longPress = updatePreview(parent, event.x());
            int chosenDelay = previewDelay;
            cancelRightPress();
            if (!Minecraft.getInstance().isWindowActive()) return false;
            if (!longPress) {
                Minecraft.getInstance().setScreenAndShow(new AdofoigoLaunchDelayScreen(parent));
            } else if (chosenDelay != SparkFixConfig.adofaigoLaunchDelaySeconds()) {
                int previous = SparkFixConfig.adofaigoLaunchDelaySeconds();
                SparkFixConfig.setAdofoigoLaunchDelaySeconds(chosenDelay);
                if (SettingsSaveFeedback.saveNow()) {
                    refreshDelayTooltip();
                } else {
                    SparkFixConfig.setAdofoigoLaunchDelaySeconds(previous);
                }
            }
            return false;
        });
        ScreenEvents.afterExtract(screen).register(this::renderActiveOverlay);
        ScreenEvents.remove(screen).register(parent -> cancelRightPress());
    }

    private boolean tracking(MouseButtonEvent event) {
        return rightPressStarted != 0 && event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && isMouseOver(event.x(), event.y())) {
            rightPressStarted = System.nanoTime();
            dragActive = false;
            bubble = null;
            previewDelay = SparkFixConfig.adofaigoLaunchDelaySeconds();
            dragStartDelay = previewDelay;
            dragAnchorX = event.x();
            currentMouseX = event.x();
            setTooltip(null);
            setFocused(true);
            playDownSound(Minecraft.getInstance().getSoundManager());
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    private boolean updatePreview(Screen screen, double mouseX) {
        currentMouseX = mouseX;
        if (System.nanoTime() - rightPressStarted < LONG_PRESS_NANOS) return false;
        if (!dragActive) {
            dragActive = true;
            bubble = createAlignedBubble(screen, dragAnchorX, dragStartDelay);
        } else if (bubble == null && screen != null) {
            bubble = createAlignedBubble(screen, dragAnchorX, dragStartDelay);
        }
        if (bubble != null) {
            int left = trackLeft(bubble.x, bubble.width);
            int right = trackRight(bubble.x, bubble.width);
            previewDelay = delayForTrackX(left, right, currentMouseX);
        } else {
            previewDelay = computeDraggedDelay(dragStartDelay, dragAnchorX, currentMouseX);
        }
        return true;
    }

    private void cancelRightPress() {
        rightPressStarted = 0;
        dragActive = false;
        bubble = null;
        refreshDelayTooltip();
    }

    public void refreshDelayTooltip() {
        setTooltip(Tooltip.create(LABEL.copy().append("\n").append(Component.translatable(
                "config.spark_fix.adofaigo_delay_right_click", SparkFixConfig.adofaigoLaunchDelaySeconds()))));
    }

    private void renderActiveOverlay(Screen screen, GuiGraphicsExtractor graphics,
                                     int mouseX, int mouseY, float partialTick) {
        if (rightPressStarted == 0) return;
        if (!Minecraft.getInstance().isWindowActive()) {
            cancelRightPress();
            return;
        }
        long now = System.nanoTime();
        long heldNanos = now - rightPressStarted;
        if (heldNanos < LONG_PRESS_NANOS) {
            currentMouseX = mouseX;
            return;
        }
        updatePreview(screen, mouseX);
        if (bubble == null) return;

        float rawFade = Math.clamp((heldNanos - LONG_PRESS_NANOS) / 110_000_000f, 0f, 1f);
        float invFade = 1f - rawFade;
        float easedFade = 1f - invFade * invFade * invFade;
        int alpha = Math.round(255 * easedFade);
        int slideY = Math.round((1f - easedFade) * 3f);

        int bx = bubble.x;
        int by = bubble.y + slideY;
        int bw = bubble.width;
        int bh = bubble.height;

        graphics.nextStratum();
        int tLeft = trackLeft(bx, bw);
        int tRight = trackRight(bx, bw);
        int trackY = by + bh / 2;
        int knobX = knobXForMouse(tLeft, tRight, currentMouseX);

        graphics.fill(bx - 1, by - 1, bx + bw + 1, by + bh + 1, withAlpha(BUBBLE_BORDER, alpha));
        graphics.fill(bx, by, bx + bw, by + bh, withAlpha(BUBBLE_BG, alpha));
        graphics.fill(bx, by, bx + bw, by + 2, withAlpha(BUBBLE_ACCENT, alpha));
        graphics.text(Minecraft.getInstance().font, Component.literal(previewDelay + " ")
                        .append(Component.translatable("config.spark_fix.adofaigo_delay_unit")),
                bx + 8, by + (bh - Minecraft.getInstance().font.lineHeight) / 2 + 1,
                withAlpha(BUBBLE_TEXT, alpha), false);
        graphics.fill(tLeft, trackY, tRight, trackY + 2, withAlpha(BUBBLE_TRACK, alpha));
        graphics.fill(tLeft, trackY, knobX, trackY + 2, withAlpha(BUBBLE_ACCENT, alpha));
        // Center the slider pointer directly on knobX (exact 1:1 sync with cursor X).
        graphics.fill(knobX, by + 4, knobX + 1, by + bh - 4, withAlpha(BUBBLE_ACCENT, alpha));
        graphics.fill(knobX - 2, trackY - 3, knobX + 3, trackY + 5, withAlpha(BUBBLE_THUMB, alpha));
    }

    private Bubble createAlignedBubble(Screen screen, double anchorX, int startDelay) {
        int screenWidth = screen == null ? 320 : screen.width;
        int screenHeight = screen == null ? 240 : screen.height;
        int bubbleWidth = Math.max(1, Math.min(BUBBLE_MAX_WIDTH, Math.max(BUBBLE_MIN_WIDTH, screenWidth - 8)));
        bubbleWidth = Math.min(bubbleWidth, Math.max(1, screenWidth - 8));
        int bubbleHeight = Math.max(1, Math.min(BUBBLE_HEIGHT, screenHeight - 8));
        int alignedX = alignBubbleX(anchorX, startDelay, bubbleWidth, screenWidth);

        int aboveY = getY() - bubbleHeight - 6;
        int belowY = getBottom() + 6;
        int chosenY;
        if (aboveY >= 4) {
            chosenY = aboveY;
        } else if (belowY + bubbleHeight <= screenHeight - 4) {
            chosenY = belowY;
        } else {
            chosenY = Math.clamp(aboveY, 4, Math.max(4, screenHeight - bubbleHeight - 4));
        }
        return new Bubble(alignedX, chosenY, bubbleWidth, bubbleHeight);
    }

    private static int withAlpha(int color, int alpha) {
        int scaledAlpha = ((color >>> 24) & 0xFF) * alpha / 255;
        return color & 0x00FFFFFF | scaledAlpha << 24;
    }

    private record Bubble(int x, int y, int width, int height) { }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int size = Math.min(getWidth() - 4, getHeight() - 4);
        graphics.blit(RenderPipelines.GUI_TEXTURED, ICON, getX() + 2, getY() + 2,
                0.0F, 0.0F, size, size, size, size);
    }
}
