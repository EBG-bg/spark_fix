package com.adofaigo.client;

import com.adofaigo.AdofoigoMod;
import dev.codex.spark_fix.AdofoigoLaunchDelayScreen;
import dev.codex.spark_fix.SettingsSaveFeedback;
import dev.codex.spark_fix.SparkFixConfig;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/** A vanilla-styled 20x20 button with the transparent ADOFAI icon over it. */
public final class AdofoigoIconButton extends Button {
    private static final Component LABEL = Component.translatable("config.spark_fix.adofai_tooltip");
    private static final net.minecraft.resources.Identifier ICON = AdofoigoMod.id("textures/gui/adofai_icon.png");
    private static final long LONG_PRESS_NANOS = 260_000_000L;
    private static final double DRAG_PIXELS_PER_SECOND = 3.5;
    // Restored 2.1.9 translucent cool-slate + sky-blue (#87B1F9) palette.
    private static final int BUBBLE_BG = 0xCC111824;
    private static final int BUBBLE_BORDER = 0x5587B1F9;
    private static final int BUBBLE_ACCENT = 0xFF87B1F9;
    private static final int BUBBLE_TEXT = 0xFFFFFFFF;
    private static final int BUBBLE_TRACK = 0x90525D6C;
    private static final int BUBBLE_THUMB = 0xFFF3F7FB;

    private long rightPressStarted;
    private boolean dragActive;
    private double dragAnchorX;
    private int dragStartDelay;
    private int previewDelay;
    private double smoothKnobFraction;
    private long lastOverlayNanos;
    private Bubble bubble;

    public AdofoigoIconButton(int x, int y, OnPress onPress) {
        super(x, y, 20, 20, LABEL, onPress, DEFAULT_NARRATION);
        refreshDelayTooltip();
    }

    /** Pure horizontal drag mapping: 1-second precision anchored at the moment long-press activates. */
    public static int computeDraggedDelay(int startDelay, double anchorX, double currentX) {
        int deltaSeconds = (int) Math.round((currentX - anchorX) / DRAG_PIXELS_PER_SECOND);
        return Math.clamp(startDelay + deltaSeconds, 0, SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS);
    }

    public void registerGestureOverlay(Screen screen) {
        ScreenMouseEvents.allowMouseDrag(screen).register((parent, event, dx, dy) -> {
            if (!tracking(event)) return true;
            updatePreview(event.x());
            return false;
        });
        ScreenMouseEvents.allowMouseRelease(screen).register((parent, event) -> {
            if (!tracking(event)) return true;
            boolean longPress = updatePreview(event.x());
            int chosenDelay = previewDelay;
            cancelRightPress();
            if (!Minecraft.getInstance().isWindowActive()) return false;
            if (!longPress) {
                Minecraft.getInstance().setScreenAndShow(new AdofoigoLaunchDelayScreen(parent));
            } else if (chosenDelay != SparkFixConfig.adofaigoLaunchDelaySeconds()) {
                SparkFixConfig.setAdofoigoLaunchDelaySeconds(chosenDelay);
                SettingsSaveFeedback.saveNow();
                refreshDelayTooltip();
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
            smoothKnobFraction = previewDelay / (double) SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS;
            lastOverlayNanos = 0L;
            setTooltip(null);
            setFocused(true);
            playDownSound(Minecraft.getInstance().getSoundManager());
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    private boolean updatePreview(double mouseX) {
        if (System.nanoTime() - rightPressStarted < LONG_PRESS_NANOS) return false;
        if (!dragActive) {
            dragActive = true;
            dragAnchorX = mouseX;
            dragStartDelay = previewDelay;
            smoothKnobFraction = previewDelay / (double) SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS;
        }
        previewDelay = computeDraggedDelay(dragStartDelay, dragAnchorX, mouseX);
        return true;
    }

    private void cancelRightPress() {
        rightPressStarted = 0;
        dragActive = false;
        bubble = null;
        lastOverlayNanos = 0L;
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
        if (heldNanos < LONG_PRESS_NANOS) return;
        if (!dragActive) updatePreview(mouseX);
        if (bubble == null) bubble = findBubble(screen);

        double dt = lastOverlayNanos == 0L ? 1.0 / 60.0
                : Math.clamp((now - lastOverlayNanos) / 1_000_000_000.0, 0.0, 0.1);
        lastOverlayNanos = now;

        float rawFade = Math.clamp((heldNanos - LONG_PRESS_NANOS) / 130_000_000f, 0f, 1f);
        float invFade = 1f - rawFade;
        float easedFade = 1f - invFade * invFade * invFade;
        int alpha = Math.round(255 * easedFade);
        int slideY = Math.round((1f - easedFade) * 3f);

        double targetFraction = previewDelay / (double) SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS;
        smoothKnobFraction += (targetFraction - smoothKnobFraction) * (1.0 - Math.exp(-24.0 * dt));
        if (Math.abs(targetFraction - smoothKnobFraction) < 0.002) smoothKnobFraction = targetFraction;

        int bx = bubble.x;
        int by = bubble.y + slideY;
        int bw = bubble.width;
        int bh = bubble.height;

        graphics.nextStratum();
        int trackLeft = bx + Math.min(38, bw / 2);
        int trackRight = Math.max(trackLeft + 1, bx + bw - 10);
        int trackY = by + bh / 2;
        int knobX = trackLeft + (int) Math.round((trackRight - trackLeft) * smoothKnobFraction);

        graphics.fill(bx - 1, by - 1, bx + bw + 1, by + bh + 1, withAlpha(BUBBLE_BORDER, alpha));
        graphics.fill(bx, by, bx + bw, by + bh, withAlpha(BUBBLE_BG, alpha));
        graphics.fill(bx, by, bx + bw, by + 2, withAlpha(BUBBLE_ACCENT, alpha));
        graphics.text(Minecraft.getInstance().font, Component.literal(previewDelay + " ")
                        .append(Component.translatable("config.spark_fix.adofaigo_delay_unit")),
                bx + 8, by + (bh - Minecraft.getInstance().font.lineHeight) / 2 + 1,
                withAlpha(BUBBLE_TEXT, alpha), false);
        graphics.fill(trackLeft, trackY, trackRight, trackY + 2, withAlpha(BUBBLE_TRACK, alpha));
        graphics.fill(trackLeft, trackY, knobX, trackY + 2, withAlpha(BUBBLE_ACCENT, alpha));
        graphics.fill(knobX - 2, trackY - 3, knobX + 3, trackY + 5, withAlpha(BUBBLE_THUMB, alpha));
    }

    private Bubble findBubble(Screen screen) {
        int bubbleWidth = Math.max(1, Math.min(126, screen.width - 8));
        int bubbleHeight = Math.max(1, Math.min(28, screen.height - 8));
        int centeredX = getX() + getWidth() / 2 - bubbleWidth / 2;
        int centeredY = getY() + getHeight() / 2 - bubbleHeight / 2;
        List<Bubble> candidates = new ArrayList<>(4);
        candidates.add(clampBubble(centeredX, getY() - bubbleHeight - 6, bubbleWidth, bubbleHeight, screen));
        candidates.add(clampBubble(centeredX, getBottom() + 6, bubbleWidth, bubbleHeight, screen));
        candidates.add(clampBubble(getX() - bubbleWidth - 6, centeredY, bubbleWidth, bubbleHeight, screen));
        candidates.add(clampBubble(getRight() + 6, centeredY, bubbleWidth, bubbleHeight, screen));

        for (Bubble candidate : candidates) {
            boolean overlaps = false;
            for (GuiEventListener child : screen.children()) {
                if (child == this || !(child instanceof AbstractWidget widget) || !widget.visible) continue;
                if (candidate.overlaps(widget.getX(), widget.getY(), widget.getWidth(), widget.getHeight())) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) return candidate;
        }
        return candidates.getFirst();
    }

    private static Bubble clampBubble(int x, int y, int width, int height, Screen screen) {
        return new Bubble(Math.clamp(x, 4, Math.max(4, screen.width - width - 4)),
                Math.clamp(y, 4, Math.max(4, screen.height - height - 4)), width, height);
    }

    private static int withAlpha(int color, int alpha) {
        int scaledAlpha = ((color >>> 24) & 0xFF) * alpha / 255;
        return color & 0x00FFFFFF | scaledAlpha << 24;
    }

    private record Bubble(int x, int y, int width, int height) {
        private boolean overlaps(int left, int top, int otherWidth, int otherHeight) {
            return x < left + otherWidth && x + width > left
                    && y < top + otherHeight && y + height > top;
        }
    }

    @Override
    protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        int size = Math.min(getWidth() - 4, getHeight() - 4);
        graphics.blit(RenderPipelines.GUI_TEXTURED, ICON, getX() + 2, getY() + 2,
                0.0F, 0.0F, size, size, size, size);
    }
}
