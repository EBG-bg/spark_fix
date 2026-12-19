// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Compact configuration screen exposed by Mod Menu. */
final class SparkFixConfigScreen extends Screen {
    private final Screen parent;
    private EditBox maxClicksField;
    /**
     * The text currently being edited, kept separately from the persisted
     * value so a widget rebuild (for example after a resize) does not discard
     * an unsaved draft.
     */
    private String maxClicksDraft;
    private boolean scanAllTranslations;
    private int panelLeft;
    private int panelWidth;
    private int panelTop;
    private int panelHeight;
    private int contentWidth;
    private boolean invalidAttempt;
    private boolean validDraft;
    private boolean compact;
    private String rangeText;
    private String clicksLabel;

    SparkFixConfigScreen(Screen parent) {
        super(Component.translatable("config.spark_fix.title"));
        this.parent = parent;
        this.maxClicksDraft = Integer.toString(SparkFixConfig.maxReiClicks());
        this.scanAllTranslations = SparkFixConfig.scanAllTranslations();
    }

    @Override
    protected void init() {
        // Screen.init can run more than once. Capture the old widget before it
        // is replaced so the latest unsaved text survives the rebuild.
        if (this.maxClicksField != null) {
            this.maxClicksDraft = this.maxClicksField.getValue();
        }
        panelWidth = Math.min(388, Math.max(1, width - 24));
        panelLeft = (width - panelWidth) / 2;
        compact = height < 224;
        panelHeight = Math.max(1, Math.min(height - 8, compact ? 185 : 216));
        panelTop = (height - panelHeight) / 2;
        contentWidth = Math.max(1, panelWidth - 28);
        int left = panelLeft + 14;
        int top = panelTop + (compact ? 29 : 43);
        int navWidth = (contentWidth - 6) / 2;
        int navHeight = compact ? 22 : 28;
        Component modules = Component.translatable("config.spark_fix.integration_settings");
        Component shortLabel = font.width(modules) <= navWidth - 49 ? modules
                : Component.translatable("config.spark_fix.modules_short");
        var modulesButton = addRenderableWidget(new SettingsButton(left, top, navWidth, navHeight,
                shortLabel, () -> saveThen(() -> this.minecraft.setScreenAndShow(IntegrationSettingsRouter.create(this))))
                .navigation(IntegrationSettingsStyle.Glyph.MODULES));
        if (shortLabel != modules) modulesButton.setTooltip(Tooltip.create(modules));
        this.addRenderableWidget(new SettingsButton(left + navWidth + 6, top, contentWidth - navWidth - 6, navHeight,
                Component.translatable("gui.spark_fix.patch_monitor.open"),
                () -> saveThen(() -> this.minecraft.setScreenAndShow(new PatchMonitorScreen(this))))
                .navigation(IntegrationSettingsStyle.Glyph.PULSE));
        int fieldY = top + navHeight + (compact ? 10 : 15);
        var label = Component.translatable("config.spark_fix.rei_max_clicks");
        var range = Component.translatable("config.spark_fix.max_clicks_range",
                SparkFixConfig.MIN_MAX_REI_CLICKS, SparkFixConfig.MAX_MAX_REI_CLICKS);
        clicksLabel = IntegrationSettingsStyle.fit(font, label.getString(), contentWidth - 72);
        rangeText = IntegrationSettingsStyle.fit(font, range.getString(), contentWidth - 5);
        this.maxClicksField = this.addRenderableWidget(new EditBox(this.font, left + contentWidth - 59,
                fieldY, 51, font.lineHeight + 2, label));
        this.maxClicksField.setMaxLength(5);
        this.maxClicksField.setBordered(false);
        this.maxClicksField.setValue(this.maxClicksDraft);
        this.maxClicksField.setTooltip(Tooltip.create(range));
        this.maxClicksField.setTextShadow(false);
        updateDraft(this.maxClicksDraft);
        this.maxClicksField.setResponder(this::updateDraft);
        int toggleY = fieldY + (compact ? 30 : 33);
        this.addRenderableWidget(new SettingsToggleButton(left, toggleY, contentWidth, 22,
                Component.translatable("config.spark_fix.axiom_scan_all_translations"),
                () -> scanAllTranslations, () -> scanAllTranslations = !scanAllTranslations));
        var filterFavorites = this.addRenderableWidget(new SettingsToggleButton(left,
                toggleY + (compact ? 24 : 26), contentWidth, 22,
                Component.translatable("config.spark_fix.litematica_filter_favorites"),
                SparkFixConfig::litematicaFilterFavorites, () -> {
                    boolean previous = SparkFixConfig.litematicaFilterFavorites();
                    SparkFixConfig.setLitematicaFilterFavorites(!previous);
                    if (!SettingsSaveFeedback.saveNow()) {
                        SparkFixConfig.setLitematicaFilterFavorites(previous);
                    }
                }));
        filterFavorites.setTooltip(Tooltip.create(Component.translatable("config.spark_fix.litematica_filter_favorites_hint")));
        this.addRenderableWidget(new SettingsButton(left + contentWidth - 90, panelTop + panelHeight - 31, 90, 21,
                Component.translatable("config.spark_fix.done"), this::saveAndClose).primary());
    }

    @Override protected void repositionElements() { rebuildWidgets(); }

    /** Mouse wheels over controls should not change settings values. */
    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        return true;
    }

    @Override
    public void onClose() { this.saveAndClose(); }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, panelTop, panelWidth, panelHeight);
        int x = panelLeft + 14;
        if (!compact) IntegrationSettingsStyle.nightRidge(graphics, panelLeft + panelWidth - 4, panelTop + 3);
        IntegrationSettingsStyle.heading(graphics, font, title, x, panelTop + (compact ? 11 : 17),
                contentWidth, IntegrationSettingsStyle.Glyph.SPARK);
        int y = maxClicksField.getY();
        graphics.text(font, clicksLabel, x + 5, y, IntegrationSettingsStyle.TITLE, false);
        IntegrationSettingsStyle.roundedRect(graphics, maxClicksField.getX() - 6, y - 4,
                maxClicksField.getWidth() + 12, 18, 6, IntegrationSettingsStyle.SETTINGS_PANEL);
        IntegrationSettingsStyle.underline(graphics, maxClicksField, maxClicksField.isMouseOver(mouseX, mouseY), !validDraft);
        graphics.text(font, rangeText, x + 5, y + 15,
                invalidAttempt ? IntegrationSettingsStyle.CONTROL_ERROR : IntegrationSettingsStyle.SECONDARY, false);
        int footer = panelTop + panelHeight - 39;
        graphics.fill(x, footer, x + contentWidth, footer + 1, IntegrationSettingsStyle.DIVIDER);
    }

    private void saveAndClose() {
        saveThen(() -> this.minecraft.setScreenAndShow(this.parent));
    }

    private void updateDraft(String value) {
        maxClicksDraft = value;
        validDraft = validMaxClicks();
        if (validDraft) invalidAttempt = false;
        maxClicksField.setTextColor(validDraft ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.CONTROL_ERROR);
    }

    private boolean validMaxClicks() {
        try {
            int value = Integer.parseInt(maxClicksDraft.trim());
            return value >= SparkFixConfig.MIN_MAX_REI_CLICKS && value <= SparkFixConfig.MAX_MAX_REI_CLICKS;
        } catch (NumberFormatException exception) { return false; }
    }

    private void saveThen(Runnable next) {
        this.maxClicksDraft = this.maxClicksField.getValue();
        if (!validMaxClicks()) {
            invalidAttempt = true;
            maxClicksField.setTextColor(IntegrationSettingsStyle.CONTROL_ERROR);
            setFocused(maxClicksField);
            return;
        }
        int previousMaxClicks = SparkFixConfig.maxReiClicks();
        boolean previousScanAll = SparkFixConfig.scanAllTranslations();
        SparkFixConfig.setMaxReiClicks(Integer.parseInt(this.maxClicksDraft.trim()));
        SparkFixConfig.setScanAllTranslations(this.scanAllTranslations);
        if (SparkFixConfig.trySave()) next.run();
        else {
            SparkFixConfig.setMaxReiClicks(previousMaxClicks);
            SparkFixConfig.setScanAllTranslations(previousScanAll);
            SettingsSaveFeedback.showFailure(this, () -> saveThen(next));
        }
    }
}
