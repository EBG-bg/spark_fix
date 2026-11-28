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
        panelWidth = Math.min(376, Math.max(1, width - 24));
        panelLeft = (width - panelWidth) / 2;
        panelHeight = Math.max(1, Math.min(height - 8, 182));
        panelTop = (height - panelHeight) / 2;
        int gap = height < 210 ? 22 : 25;
        contentWidth = Math.max(1, panelWidth - 28);
        int left = panelLeft + 14;
        int top = panelTop + 29;
        int navWidth = (contentWidth - 6) / 2;
        this.addRenderableWidget(new SettingsButton(left, top, navWidth, 20,
                Component.translatable("config.spark_fix.integration_settings"),
                () -> saveThen(() -> this.minecraft.setScreenAndShow(IntegrationSettingsRouter.create(this)))));
        this.addRenderableWidget(new SettingsButton(left + navWidth + 6, top, contentWidth - navWidth - 6, 20,
                Component.translatable("gui.spark_fix.patch_monitor.open"),
                () -> saveThen(() -> this.minecraft.setScreenAndShow(new PatchMonitorScreen(this)))));
        int labelWidth = Math.max(1, contentWidth - 63);
        this.maxClicksField = this.addRenderableWidget(new EditBox(this.font, left + labelWidth + 8,
                top + gap + 7, 55,
                font.lineHeight + 2,
                Component.translatable("config.spark_fix.rei_max_clicks")));
        this.maxClicksField.setMaxLength(5);
        this.maxClicksField.setBordered(false);
        this.maxClicksField.setValue(this.maxClicksDraft);
        this.maxClicksField.setTooltip(Tooltip.create(Component.translatable("config.spark_fix.max_clicks_range",
                SparkFixConfig.MIN_MAX_REI_CLICKS, SparkFixConfig.MAX_MAX_REI_CLICKS)));
        this.maxClicksField.setResponder(value -> {
            this.maxClicksDraft = value;
            if (validMaxClicks()) invalidAttempt = false;
            this.maxClicksField.setTextColor(validMaxClicks()
                    ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.CONTROL_ERROR);
        });
        this.addRenderableWidget(new SettingsToggleButton(left, top + gap + 40, contentWidth, 20,
                Component.translatable("config.spark_fix.axiom_scan_all_translations"),
                () -> scanAllTranslations, () -> scanAllTranslations = !scanAllTranslations));
        var filterFavorites = this.addRenderableWidget(new SettingsToggleButton(left,
                top + gap * 2 + 40, contentWidth, 20,
                Component.translatable("config.spark_fix.litematica_filter_favorites"),
                SparkFixConfig::litematicaFilterFavorites, () -> {
                    boolean previous = SparkFixConfig.litematicaFilterFavorites();
                    SparkFixConfig.setLitematicaFilterFavorites(!previous);
                    if (!SettingsSaveFeedback.saveNow()) {
                        SparkFixConfig.setLitematicaFilterFavorites(previous);
                    }
                }));
        filterFavorites.setTooltip(Tooltip.create(Component.translatable("config.spark_fix.litematica_filter_favorites_hint")));
        this.addRenderableWidget(new SettingsButton(left + contentWidth - 90, panelTop + panelHeight - 29, 90, 20,
                Component.translatable("config.spark_fix.done"), this::saveAndClose));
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
        IntegrationSettingsStyle.title(graphics, font, title, x, panelTop + 12, contentWidth);
        var label = Component.translatable("config.spark_fix.rei_max_clicks");
        graphics.text(font, IntegrationSettingsStyle.fit(font, label.getString(), maxClicksField.getX() - x - 8),
                x, maxClicksField.getY(), IntegrationSettingsStyle.TITLE, false);
        IntegrationSettingsStyle.underline(graphics, maxClicksField, maxClicksField.isMouseOver(mouseX, mouseY), !validMaxClicks());
        Component range = Component.translatable("config.spark_fix.max_clicks_range", SparkFixConfig.MIN_MAX_REI_CLICKS, SparkFixConfig.MAX_MAX_REI_CLICKS);
        graphics.text(font, IntegrationSettingsStyle.fit(font, range.getString(), contentWidth), x,
                maxClicksField.getBottom() + 8, invalidAttempt ? IntegrationSettingsStyle.CONTROL_ERROR : IntegrationSettingsStyle.SECONDARY, false);
    }

    private void saveAndClose() {
        saveThen(() -> this.minecraft.setScreenAndShow(this.parent));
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
