// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import dev.codex.spark_fix.SettingsAppearance.Theme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

/** Live appearance preview. Leaving the screen discards its palette unless explicitly saved. */
final class SettingsAppearanceScreen extends ThemedScreen {
    private final Screen parent;
    private SettingsAppearance draft = SparkFixConfig.appearance();
    private int left, top, panelWidth, panelHeight;
    private FormattedCharSequence heading, preview;

    SettingsAppearanceScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("config.spark_fix.appearance." + key, args);
    }

    @Override protected void init() {
        IntegrationSettingsStyle.apply(draft);
        panelWidth = Math.min(388, Math.max(1, width - 24));
        panelHeight = Math.min(246, Math.max(1, height - 12));
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        int x = left + 14;
        int inner = panelWidth - 28;
        boolean compact = panelHeight < 220;
        int cardsY = top + (compact ? 28 : 43);
        int cardHeight = compact ? 40 : Math.min(56, panelHeight - 169);
        int cardWidth = (inner - 12) / 3;
        heading = IntegrationSettingsStyle.visual(IntegrationSettingsStyle.fit(font, title.getString(), inner - 21));
        preview = compact ? null : IntegrationSettingsStyle.visual(IntegrationSettingsStyle.fit(font, text("preview").getString(), inner));
        for (Theme theme : Theme.values()) {
            int offset = theme.ordinal() * (cardWidth + 6);
            addRenderableWidget(new ThemeCard(x + offset, cardsY,
                    theme == Theme.NIGHT ? inner - offset : cardWidth, cardHeight, theme));
        }
        int slidersY = cardsY + cardHeight + (compact ? 3 : 7);
        int bottom = top + panelHeight - 31;
        int step = (bottom - slidersY - 6) / 3;
        for (Adjustment setting : Adjustment.values()) {
            addRenderableWidget(new AdjustmentSlider(x + 3, slidersY + setting.ordinal() * step,
                    inner - 6, Math.min(25, step), setting));
        }
        int buttonWidth = Math.min(92, (inner - 12) / 3);
        addRenderableWidget(new SettingsButton(x, bottom, buttonWidth, 20, text("reset"), () -> {
            draft = SettingsAppearance.DEFAULT;
            rebuildWidgets();
        }));
        addRenderableWidget(new SettingsButton(x + inner - 2 * buttonWidth - 6, bottom, buttonWidth, 20,
                Component.translatable("config.spark_fix.cancel"), this::onClose));
        addRenderableWidget(new SettingsButton(x + inner - buttonWidth, bottom, buttonWidth, 20,
                text("save"), this::saveAndClose).primary());
    }

    @Override protected void repositionElements() { rebuildWidgets(); }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
        super.extractBackground(graphics, mouseX, mouseY, tick);
        IntegrationSettingsStyle.sheet(graphics, left, top, panelWidth, panelHeight);
        IntegrationSettingsStyle.heading(graphics, font, heading, left + 14, top + (preview == null ? 11 : 14),
                IntegrationSettingsStyle.Glyph.LAYERS);
        if (preview != null) graphics.text(font, preview, left + 14, top + 28, IntegrationSettingsStyle.SECONDARY, false);
        int divider = top + panelHeight - 38;
        graphics.fill(left + 14, divider, left + panelWidth - 14, divider + 1, IntegrationSettingsStyle.DIVIDER);
    }

    private void preview(SettingsAppearance next) {
        draft = next;
        IntegrationSettingsStyle.apply(next);
    }

    private void saveAndClose() {
        SettingsAppearance previous = SparkFixConfig.appearance();
        if (!draft.equals(previous)) {
            SparkFixConfig.setAppearance(draft);
            if (!SparkFixConfig.trySave()) {
                SparkFixConfig.setAppearance(previous);
                SettingsSaveFeedback.showFailure(this, this::saveAndClose);
                return;
            }
        }
        onClose();
    }

    @Override public void onClose() { minecraft.setScreenAndShow(parent); }

    @Override public void removed() {
        IntegrationSettingsStyle.apply(SparkFixConfig.appearance());
        super.removed();
    }

    private final class ThemeCard extends Button {
        private final Theme theme;
        private final int labelX, artWidth, artTop;
        private final IntegrationSettingsStyle.HoverFade hover = new IntegrationSettingsStyle.HoverFade();

        ThemeCard(int x, int y, int width, int height, Theme theme) {
            super(x, y, width, height, text(theme.key()), ignored ->
                    preview(new SettingsAppearance(theme, draft.brightness(), draft.transparency(), draft.blur())),
                    DEFAULT_NARRATION);
            this.theme = theme;
            this.labelX = x + Math.max(21, (width - font.width(getMessage())) / 2);
            this.artWidth = Math.min(width - 6, (height - 19) * 176 / 38);
            this.artTop = y + (height - 16 - Math.round(artWidth * 38f / 176)) / 2;
            setTooltip(Tooltip.create(text(theme.key() + "_hint")));
        }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            boolean current = draft.theme() == theme;
            float amount = hover.sample(isHoveredOrFocused());
            int fill = switch (theme) {
                case SKY -> 0xFFE4F4FF;
                case DUSK -> 0xFF365986;
                case NIGHT -> 0xFF172B45;
            };
            IntegrationSettingsStyle.roundedRect(graphics, x, y, w, h, 6, fill);
            IntegrationSettingsStyle.ridge(graphics, theme, x + (w + artWidth) / 2, artTop, artWidth);
            int ink = theme == Theme.SKY ? IntegrationSettingsStyle.PRIMARY_INK : 0xFFF7FBFF;
            graphics.text(font, getMessage(), labelX, y + h - 15, ink, false);
            if (current) IntegrationSettingsStyle.Glyph.CHECK.draw(graphics, x + 4, y + h - 19, IntegrationSettingsStyle.ACCENT);
            IntegrationSettingsStyle.moduleToggleOutline(graphics, x, y, w, h, current ? 1f : amount * 0.7f);
        }
    }

    private enum Adjustment {
        BRIGHTNESS("brightness", 0, 100),
        TRANSPARENCY("transparency", 0, SettingsAppearance.MAX_TRANSPARENCY),
        BLUR("blur", SettingsAppearance.GAME_BLUR, SettingsAppearance.MAX_BLUR);

        final String key;
        final int min, max;

        Adjustment(String key, int min, int max) {
            this.key = key;
            this.min = min;
            this.max = max;
        }

        double normalize(int value) { return (double) (value - min) / (max - min); }
    }

    private int valueOf(Adjustment setting) {
        return switch (setting) {
            case BRIGHTNESS -> draft.brightness();
            case TRANSPARENCY -> draft.transparency();
            case BLUR -> draft.blur();
        };
    }

    private final class AdjustmentSlider extends SettingsSlider {
        private final Adjustment setting;

        AdjustmentSlider(int x, int y, int width, int height, Adjustment setting) {
            super(x, y, width, height, setting.normalize(valueOf(setting)));
            this.setting = setting;
            setTooltip(Tooltip.create(text(setting.key + "_hint")));
            updateMessage();
        }

        @Override protected void applyValue() {
            int current = setting.min + (int) Math.round(value * (setting.max - setting.min));
            value = setting.normalize(current);
            if (current == valueOf(setting)) return;
            preview(switch (setting) {
                case BRIGHTNESS -> new SettingsAppearance(draft.theme(), current, draft.transparency(), draft.blur());
                case TRANSPARENCY -> new SettingsAppearance(draft.theme(), draft.brightness(), current, draft.blur());
                case BLUR -> new SettingsAppearance(draft.theme(), draft.brightness(), draft.transparency(), current);
            });
        }

        @Override protected void updateMessage() {
            int current = valueOf(setting);
            Object label = setting != Adjustment.BLUR ? current : switch (current) {
                case SettingsAppearance.GAME_BLUR -> text("blur_game", minecraft.options.getMenuBackgroundBlurriness());
                case 0 -> text("blur_off");
                default -> current;
            };
            setMessage(text(setting.key, label));
        }

        @Override public boolean keyPressed(KeyEvent input) {
            if (input.key() == GLFW.GLFW_KEY_LEFT || input.key() == GLFW.GLFW_KEY_RIGHT) {
                setValue(setting.normalize(valueOf(setting) + (input.key() == GLFW.GLFW_KEY_RIGHT ? 1 : -1)));
                return true;
            }
            return super.keyPressed(input);
        }
    }
}
