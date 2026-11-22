package com.adofaigo.client;

import com.adofaigo.AdofoigoMod;
import dev.codex.spark_fix.AdofoigoLaunchDelayScreen;
import dev.codex.spark_fix.SparkFixConfig;
import dev.codex.spark_fix.SettingsSaveFeedback;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.gui.components.events.GuiEventListener;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

/** A vanilla-styled 20x20 button with the transparent ADOFAI icon over it. */
public final class AdofoigoIconButton extends Button {
    private static final Component LABEL = Component.translatable("config.spark_fix.adofai_tooltip");
    private static final net.minecraft.resources.Identifier ICON = AdofoigoMod.id("textures/gui/adofai_icon.png");
    private static final long LONG_PRESS_NANOS = 260_000_000L;
    private static final int SECONDS_PER_DRAG_STEP = 5;
    private static final int DRAG_PIXELS_PER_STEP = 12;
    private long rightPressStarted;
    private int previewDelay;
    private double dragRemainder;
    private double lastMouseX;
    private Bubble bubble;

    public AdofoigoIconButton(int x, int y, OnPress onPress) {
        super(x, y, 20, 20, LABEL, onPress, DEFAULT_NARRATION);
        refreshDelayTooltip();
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
            cancelRightPress();
            if (!Minecraft.getInstance().isWindowActive()) return false;
            if (!longPress) {
                Minecraft.getInstance().setScreenAndShow(new AdofoigoLaunchDelayScreen(parent));
            } else if (previewDelay != SparkFixConfig.adofaigoLaunchDelaySeconds()) {
                SparkFixConfig.setAdofoigoLaunchDelaySeconds(previewDelay);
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

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && isMouseOver(event.x(), event.y())) {
            rightPressStarted = System.nanoTime();
            bubble = null;
            previewDelay = SparkFixConfig.adofaigoLaunchDelaySeconds();
            dragRemainder = 0;
            lastMouseX = event.x();
            setTooltip(null);
            setFocused(true);
            playDownSound(Minecraft.getInstance().getSoundManager());
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    private boolean updatePreview(double mouseX) {
        if (System.nanoTime() - rightPressStarted < LONG_PRESS_NANOS) return false;
        dragRemainder += mouseX - lastMouseX;
        lastMouseX = mouseX;
        int steps = (int) (dragRemainder / DRAG_PIXELS_PER_STEP);
        if (steps != 0) {
            previewDelay = Math.clamp(previewDelay + steps * SECONDS_PER_DRAG_STEP,
                    0, SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS);
            dragRemainder -= steps * DRAG_PIXELS_PER_STEP;
        }
        return true;
    }

    private void cancelRightPress() {
        rightPressStarted = 0;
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
        long heldNanos = System.nanoTime() - rightPressStarted;
        if (heldNanos < LONG_PRESS_NANOS) return;
        if (bubble == null) bubble = findBubble(screen);
        graphics.nextStratum();
        float fade = Math.clamp((heldNanos - LONG_PRESS_NANOS) / 100_000_000f, 0f, 1f);
        int alpha = Math.round(255 * fade);
        int trackLeft = bubble.x + Math.min(36, bubble.width / 2);
        int trackRight = Math.max(trackLeft + 1, bubble.x + bubble.width - 9);
        int trackY = bubble.y + bubble.height / 2;
        int knobX = trackLeft + (int) Math.round((trackRight - trackLeft)
                * previewDelay / (double) SparkFixConfig.MAX_ADOFAIGO_LAUNCH_DELAY_SECONDS);

        graphics.fill(bubble.x, bubble.y, bubble.x + bubble.width, bubble.y + bubble.height,
                withAlpha(0xE0222723, alpha));
        graphics.fill(bubble.x, bubble.y, bubble.x + bubble.width, bubble.y + 1,
                withAlpha(0xFF9BD5B5, alpha));
        graphics.text(Minecraft.getInstance().font, Component.literal(previewDelay + " ")
                        .append(Component.translatable("config.spark_fix.adofaigo_delay_unit")),
                bubble.x + 8, bubble.y + (bubble.height - Minecraft.getInstance().font.lineHeight) / 2,
                withAlpha(0xFFF2F2EB, alpha), false);
        graphics.fill(trackLeft, trackY, trackRight, trackY + 2, withAlpha(0xFF78837A, alpha));
        graphics.fill(trackLeft, trackY, knobX, trackY + 2, withAlpha(0xFF9BD5B5, alpha));
        graphics.fill(knobX - 2, trackY - 4, knobX + 3, trackY + 6, withAlpha(0xFFF2F2EB, alpha));
    }

    private Bubble findBubble(Screen screen) {
        int bubbleWidth = Math.max(1, Math.min(116, screen.width - 8));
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
