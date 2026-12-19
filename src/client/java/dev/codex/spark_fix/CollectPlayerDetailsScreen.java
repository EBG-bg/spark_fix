// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Desktop;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** A player's saved portraits, identity and optional local collection details. */
final class CollectPlayerDetailsScreen extends Screen {
    private static final int DETAIL_CARD = 0xA538526A;
    private static final int DETAIL_CARD_HOVER = 0xC64D708C;
    private static final int DETAIL_CARD_SELECTED = 0xD25581A0;
    private static final DateTimeFormatter STAMP_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm");
    private final Screen parent;
    private final String serverKey;
    private final String playerKey;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectedPlayerStore.View view;
    private CollectedPlayerIdentity identity;
    private final Component photoTitle = text("detail_photo_preview_title");
    private final Component openPhotoLabel = text("detail_photo_preview_open");
    private final Component choosePhotoLabel = text("detail_photo_choose");
    private final Component noPhotoHint = text("detail_photo_preview_empty");
    private final Component unstampedHint = text("detail_unstamped_hint");
    private final Component rotateHint = text("detail_drag_rotate");
    private final IntegrationSettingsStyle.EmptyState photoHint = new IntegrationSettingsStyle.EmptyState();
    private final IntegrationSettingsStyle.Caption photoHeading = new IntegrationSettingsStyle.Caption();
    private final IntegrationSettingsStyle.Caption photoCaption = new IntegrationSettingsStyle.Caption();
    private Path photoPath;
    private Component attachedLabel;
    private CollectedPlayerTextures textures;
    private final CollectedModelLoader models = new CollectedModelLoader(this);
    private long lastRevision = Long.MIN_VALUE;
    private List<Portrait> portraits = List.of();
    private PortraitKind selectedPortrait;
    private CollectedPlayerStore.View skinView;
    private CollectedPlayerStore.Player linkRecord;
    private CollectedPlayerStore.Player linkTarget;
    private CollectedPlayerStore.LinkEvidence linkEvidence;
    private String linkEvidenceKey;
    private String linkEvidenceFailedKey;
    private int linkEvidenceRequest;
    private boolean linkEvidenceLoading;
    private boolean linkEvidenceFailed;
    private boolean linkEvidenceCancelled;
    private boolean linkEvidenceManualRetry;
    private String linkEvidenceErrorCode;
    private boolean present;
    private int left, panelWidth, footer, portraitColumn, portraitSize;
    private Button portraitButton, copyUuidButton, aliasButton, linkButton, wishlistButton, locationsButton;
    private Button skinStampButton, skinIgnoreButton, skinMergeButton, historyButton;
    private Button retryHistoryButton, retrySkinButton, retryLinkEvidenceButton;
    private Button photosButton, openPhotoButton, removePhotoButton, saveButton;
    private EditBox noteField;
    private String note;
    private String photo;
    private List<CollectedSkinHistory.Entry> skinEntries = List.of();
    private Component cachedSkinHeader = Component.empty();
    private long cachedSkinHeaderRevision = Long.MIN_VALUE;
    private int cachedHoverSkinIndex = -1;
    private CollectedPlayerStore.SkinMark cachedHoverSkinMark;
    private int cachedHoverSkinWidth = -1;
    private List<FormattedCharSequence> cachedHoverSkinLines = List.of();
    private boolean skinsLoading;
    private boolean skinsFailed;
    private String skinsErrorCode;
    private int skinsRequest;
    private String skinsLoadKey;
    private CollectedSkinHistory.Entry selectedSkin;
    private CollectPlayers.ModulePortrait selectedPortraitImages;
    private int skinLocationRequest;
    private int skinPageOffset;
    private boolean viewingHistorySkin;
    private boolean historyRawView;
    private static final long MAX_IMPORT_SOURCE_BYTES = 24L * 1024L * 1024L;
    private static final long MAX_IMPORT_PNG_BYTES = 16L * 1024L * 1024L;
    private static final int MAX_IMPORT_IMAGE_DIMENSION = 8192;
    private static final long MAX_IMPORT_IMAGE_PIXELS = 33_554_432L;
    private DetailsDraft submission;
    private boolean photoMissing;
    private boolean photoImporting;
    private Component dropStatus;
    private boolean dropStatusError;
    private Component cachedSkinDetailLine;
    private int cachedSkinDetailColor = IntegrationSettingsStyle.SECONDARY;
    private Component skinLocationNotice;
    private int skinLocationNoticeColor = IntegrationSettingsStyle.CONTROL_ERROR;
    private Component cachedLinkEvidenceLine;
    private int cachedLinkEvidenceColor = IntegrationSettingsStyle.SECONDARY;
    private int statusRefreshTicks;
    private int photoDropRequest;
    private boolean rotatingPortrait;

    CollectPlayerDetailsScreen(Screen parent, String serverKey, CollectedPlayerStore.View view) {
        super(text("detail_title"));
        this.parent = parent;
        this.serverKey = serverKey;
        this.playerKey = view.player().key();
        this.view = view;
        this.note = savedNote();
        this.photo = savedPhoto();
    }

    @Override protected void init() {
        clearDropStatus();
        if (textures == null) textures = new CollectedPlayerTextures(minecraft);
        panelWidth = Math.max(1, Math.min(460, width - 32));
        left = (width - panelWidth) / 2;
        footer = height - 27;
        portraitColumn = Math.max(1, Math.min(118, panelWidth / 3));
        portraitSize = Math.min(portraitColumn, Math.max(15, footer - 121));
        int identityX = left + portraitColumn + 10;
        int identityWidth = Math.max(1, panelWidth - portraitColumn - 10);
        int identityButtonWidth = Math.max(1, (identityWidth - 4) / 2);
        portraitButton = addRenderableWidget(new SettingsButton(left, 28, portraitColumn, 18,
                Component.empty(), this::cyclePortrait));
        copyUuidButton = addRenderableWidget(new SettingsButton(identityX, 76, identityButtonWidth, 18,
                text("detail_uuid_short"), () -> {
            var id = view.player().uuid();
            if (id != null) minecraft.keyboardHandler.setClipboard(id.toString());
        }));
        copyUuidButton.setTooltip(Tooltip.create(text("detail_copy_uuid")));
        aliasButton = addRenderableWidget(new SettingsButton(identityX, 76, 40, 18,
                text("alias_open_short"), this::openPlayerAliases));
        aliasButton.setTooltip(Tooltip.create(text("alias_open_hint")));
        linkButton = addRenderableWidget(new SettingsButton(identityX + identityButtonWidth + 4, 76,
                Math.max(1, identityWidth - identityButtonWidth - 4), 18, Component.empty(), this::toggleHeadLink));
        wishlistButton = addRenderableWidget(new SettingsButton(identityX, 76, 40, 18,
                text("wishlist_open"), this::openPlayerWishlist));
        wishlistButton.setTooltip(Tooltip.create(text("wishlist_open_hint")));
        locationsButton = addRenderableWidget(new SettingsButton(identityX, 76, 40, 18,
                text("location_open_short"), this::openPlayerLocations));
        locationsButton.setTooltip(Tooltip.create(text("location_open_hint")));
        int skinBtnY = skinActionY();
        int skinBtnGap = 4;
        int skinBtnW = Math.max(1, (identityWidth - skinBtnGap * 2) / 3);
        int skinMergeW = Math.max(1, identityWidth - (skinBtnW + skinBtnGap) * 2);
        skinStampButton = addRenderableWidget(new SettingsButton(identityX, skinBtnY, skinBtnW, 18,
                text("skin_mark_stamp_btn"), () -> toggleSkinMark(CollectedPlayerStore.SkinMark.STAMPED)));
        skinStampButton.setTooltip(Tooltip.create(text("skin_mark_stamp_hint")));
        skinIgnoreButton = addRenderableWidget(new SettingsButton(identityX + skinBtnW + skinBtnGap, skinBtnY,
                skinBtnW, 18, text("skin_mark_ignore_btn"), () -> toggleSkinMark(CollectedPlayerStore.SkinMark.IGNORED)));
        skinIgnoreButton.setTooltip(Tooltip.create(text("skin_mark_ignore_hint")));
        skinMergeButton = addRenderableWidget(new SettingsButton(identityX + (skinBtnW + skinBtnGap) * 2, skinBtnY,
                skinMergeW, 18, text("skin_merge_open"), this::openSkinMerge));
        skinMergeButton.setTooltip(Tooltip.create(text("skin_merge_open_hint")));
        Component openHistory = text("history_open");
        int historyWidth = Math.min(panelWidth / 2, font.width(openHistory) + 18);
        historyButton = addRenderableWidget(new SettingsButton(left + panelWidth - historyWidth, 8, historyWidth, 17,
                openHistory, this::openSkinHistory));
        historyButton.setTooltip(Tooltip.create(text("history_open")));
        retryHistoryButton = addRenderableWidget(new SettingsButton(identityX, skinStripY(),
                Math.min(110, identityWidth), 18,
                Component.translatable("config.spark_fix.operation.retry"), this::retrySkinHistory));
        Component retrySkin = Component.translatable("config.spark_fix.collect.skin_status.retry");
        int retryWidth = Math.min(110, font.width(retrySkin) + 12);
        retrySkinButton = addRenderableWidget(new SettingsButton(left + panelWidth - retryWidth, 8, retryWidth, 17,
                retrySkin, this::retrySkinDownload));
        Component retryEvidenceLabel = Component.translatable("config.spark_fix.collect.link_reason.retry");
        int retryEvidenceW = Math.min(96, Math.max(52, font.width(retryEvidenceLabel) + 16));
        retryLinkEvidenceButton = addRenderableWidget(new SettingsButton(left + panelWidth - retryEvidenceW,
                footer - 19, retryEvidenceW, 13, retryEvidenceLabel, this::retryLinkEvidence));
        retryLinkEvidenceButton.visible = false;

        noteField = addRenderableWidget(new SettingsSearchBox(font, left, footer - 60, panelWidth, 20,
                text("detail_note"), text("detail_note_hint")));
        noteField.setMaxLength(CollectedPlayerStore.MAX_STAMP_NOTE);
        noteField.setValue(note);
        noteField.setResponder(value -> {
            note = value;
            clearDropStatus();
            saveButton.active = noteField.visible && present && !view.deleted() && !pending() && dirty();
        });
        int photoColumn = Math.max(1, (panelWidth - 8) / 3);
        int removePhotoWidth = Math.max(1, panelWidth - 2 * (photoColumn + 4));
        photosButton = addRenderableWidget(new SettingsButton(left, footer - 26, photoColumn, 18,
                text("detail_photo_choose"), () -> minecraft.setScreenAndShow(new PhotoPicker())));
        photosButton.setTooltip(Tooltip.create(text("detail_photo_choose")));
        openPhotoButton = addRenderableWidget(new SettingsButton(left + photoColumn + 4, footer - 26,
                photoColumn, 18, text("detail_photo_open"), this::openPhoto));
        removePhotoButton = addRenderableWidget(new SettingsButton(left + 2 * (photoColumn + 4), footer - 26,
                removePhotoWidth, 18, CommonComponents.GUI_REMOVE, () -> choosePhoto("")));
        removePhotoButton.setTooltip(Tooltip.create(text("detail_photo_remove")));
        int closeWidth = Math.max(1, (panelWidth - 4) / 2);
        int backWidth = Math.max(1, panelWidth - closeWidth - 4);
        saveButton = addRenderableWidget(new SettingsButton(left, footer, closeWidth, 20,
                text("detail_save"), this::saveDetails));
        addRenderableWidget(new SettingsButton(left + closeWidth + 4, footer, backWidth, 20,
                CommonComponents.GUI_BACK, this::onClose).primary());
        reload();
    }

    @Override public void tick() {
        collector.refreshViews(minecraft);
        if (lastRevision != collector.revision()) reload();
        else if (++statusRefreshTicks >= 10) {
            statusRefreshTicks = 0;
            refreshSkinStatusCache();
        }
        if (models.model() != null) models.model().tick();
    }

    private void reload() {
        lastRevision = collector.revision();
        boolean editedNote = !note.equals(savedNote());
        boolean editedPhoto = !photo.equals(savedPhoto());
        var server = collector.target();
        var latest = server != null && serverKey.equals(server.key()) ? collector.findView(playerKey) : null;
        present = latest != null;
        if (present) view = latest;
        if (submission != null && (!present || collector.stampFailed(playerKey) || submission.equals(savedDetails()))) submission = null;
        if (!editedNote && !note.equals(savedNote())) noteField.setValue(savedNote());
        if (!editedPhoto) photo = savedPhoto();
        updatePhotoPath();
        identity = new CollectedPlayerIdentity(font, panelWidth - portraitColumn - 10, view);

        var linked = present ? collector.headLinkedView(view.player()) : null;
        var skin = linked == null || linked.deleted() ? view : linked;
        skinView = skin;
        boolean showOriginalSkin = SparkFixConfig.collectPlayersShowOriginalSkin();
        var available = new ArrayList<Portrait>(6);
        if (skin.head() != null) available.add(new Portrait(PortraitKind.LATEST, skin.head(), CollectedPlayerImages.HEAD_SIZE));
        else if (skin.tab() != null) available.add(new Portrait(PortraitKind.LATEST, skin.tab(), CollectedPlayerImages.FACE_SIZE));
        if (showOriginalSkin && skin.skin() != null) available.add(new Portrait(PortraitKind.RAW_SKIN, skin.skin(), 0));
        if (view.skullHead() != null) available.add(new Portrait(PortraitKind.SKULL, view.skullHead(), CollectedPlayerImages.HEAD_SIZE));
        else if (view.skullFace() != null) available.add(new Portrait(PortraitKind.SKULL, view.skullFace(), CollectedPlayerImages.FACE_SIZE));
        if (showOriginalSkin && view.skullSkin() != null) available.add(new Portrait(PortraitKind.RAW_SKULL, view.skullSkin(), 0));
        if (view.stampPortrait() != null) available.add(new Portrait(PortraitKind.STAMP, view.stampPortrait(), CollectedPlayerImages.HEAD_SIZE));
        portraits = List.copyOf(available);
        if (portraits.stream().noneMatch(portrait -> portrait.kind() == selectedPortrait)) {
            selectedPortrait = portraits.isEmpty() ? null : portraits.getFirst().kind();
        }
        if (!showOriginalSkin) historyRawView = false;
        linkRecord = view.player().uuid() == null && view.player().source() == CollectedPlayerStore.Source.HEAD
                ? view.player() : view.headOwner();
        linkTarget = present && linkRecord != null && linkRecord.headLink() == null && !view.deleted()
                ? collector.headLinkTarget(linkRecord) : null;
        requestSkinHistory();
        requestModelPreview();
        requestLinkEvidence();
        updateControls();
    }

    private void requestLinkEvidence() {
        if (!present) {
            linkEvidenceRequest++;
            linkEvidenceKey = null;
            linkEvidenceFailedKey = null;
            linkEvidence = null;
            linkEvidenceLoading = false;
            linkEvidenceFailed = false;
            linkEvidenceCancelled = false;
            linkEvidenceManualRetry = false;
            linkEvidenceErrorCode = null;
            refreshLinkEvidenceDisplay();
            return;
        }
        var player = view.player();
        String key = serverKey + ":" + player.key() + ":" + collector.archiveRevision()
                + ":" + Objects.toString(player.headLink(), "") + ":" + player.separate()
                + ":" + view.deleted()
                + ":" + (view.headOwner() == null ? "" : view.headOwner().key()
                        + ":" + Objects.toString(view.headOwner().headLink(), "")
                        + ":" + view.headOwner().separate());
        if (key.equals(linkEvidenceKey) || key.equals(linkEvidenceFailedKey)) {
            refreshLinkEvidenceDisplay();
            return;
        }
        loadLinkEvidence(key, false);
    }

    private void retryLinkEvidence() {
        if (!present || linkEvidenceLoading) return;
        linkEvidenceKey = null;
        linkEvidenceFailedKey = null;
        var player = view.player();
        String key = serverKey + ":" + player.key() + ":" + collector.archiveRevision()
                + ":" + Objects.toString(player.headLink(), "") + ":" + player.separate()
                + ":" + view.deleted()
                + ":" + (view.headOwner() == null ? "" : view.headOwner().key()
                        + ":" + Objects.toString(view.headOwner().headLink(), "")
                        + ":" + view.headOwner().separate());
        loadLinkEvidence(key, true);
    }

    private void loadLinkEvidence(String key, boolean manualRetry) {
        linkEvidenceKey = key;
        linkEvidenceFailedKey = null;
        int request = ++linkEvidenceRequest;
        String targetKey = view.player().key();
        String opKey = "collection.link_evidence:" + serverKey + "/" + targetKey;
        linkEvidenceLoading = true;
        linkEvidenceFailed = false;
        linkEvidenceCancelled = false;
        linkEvidenceManualRetry = manualRetry;
        linkEvidenceErrorCode = null;
        refreshLinkEvidenceDisplay();
        updateControls();
        collector.linkEvidence(serverKey, targetKey).whenComplete((evidence, error) -> minecraft.execute(() -> {
            if (request != linkEvidenceRequest || minecraft.gui.screen() != this) return;
            linkEvidenceLoading = false;
            linkEvidenceManualRetry = false;
            if (error != null) {
                linkEvidence = null;
                linkEvidenceKey = null;
                linkEvidenceFailedKey = key;
                Throwable cause = error;
                while ((cause instanceof CompletionException || cause instanceof ExecutionException)
                        && cause.getCause() != null) {
                    cause = cause.getCause();
                }
                var opState = BackendOperations.state(opKey);
                if (cause instanceof CancellationException
                        || opState.phase() == BackendOperations.Phase.CANCELLED) {
                    linkEvidenceCancelled = true;
                    linkEvidenceFailed = false;
                    linkEvidenceErrorCode = null;
                } else {
                    linkEvidenceFailed = true;
                    linkEvidenceCancelled = false;
                    String code = BackendOperations.errorCode(cause);
                    if ((code == null || code.isBlank()) && opState.errorCode() != null) {
                        code = opState.errorCode();
                    }
                    linkEvidenceErrorCode = code;
                }
                SparkFixClient.LOGGER.debug("Could not read link evidence for {}", targetKey, error);
            } else {
                linkEvidence = evidence;
                linkEvidenceFailed = false;
                linkEvidenceCancelled = false;
                linkEvidenceErrorCode = null;
                linkEvidenceFailedKey = null;
            }
            refreshLinkEvidenceDisplay();
            updateControls();
        }));
    }

    private void refreshLinkEvidenceDisplay() {
        if (linkEvidenceLoading) {
            boolean showLoading = linkEvidenceManualRetry || linkRecord != null
                    || view.player().uuid() == null || view.headOwner() != null;
            cachedLinkEvidenceLine = showLoading
                    ? Component.translatable("config.spark_fix.collect.link_reason.loading")
                    : null;
            cachedLinkEvidenceColor = IntegrationSettingsStyle.ACCENT;
        } else if (linkEvidenceFailed) {
            cachedLinkEvidenceLine = Component.translatable("config.spark_fix.collect.link_reason.failed",
                    BackendOperationText.errorText(linkEvidenceErrorCode));
            cachedLinkEvidenceColor = IntegrationSettingsStyle.CONTROL_ERROR;
        } else if (linkEvidenceCancelled) {
            cachedLinkEvidenceLine = Component.translatable("config.spark_fix.collect.link_reason.cancelled");
            cachedLinkEvidenceColor = IntegrationSettingsStyle.WARNING;
        } else if (linkEvidence != null
                && linkEvidence.reason() != CollectedPlayerStore.LinkReason.NOT_A_HEAD
                && linkEvidence.reason() != CollectedPlayerStore.LinkReason.UUID_IDENTITY) {
            cachedLinkEvidenceLine = Component.translatable("config.spark_fix.collect.link_reason.label",
                    BackendOperationText.linkReasonText(linkEvidence.reason()));
            cachedLinkEvidenceColor = IntegrationSettingsStyle.SECONDARY;
        } else {
            cachedLinkEvidenceLine = null;
            cachedLinkEvidenceColor = IntegrationSettingsStyle.SECONDARY;
        }
    }

    private void requestSkinHistory() {
        String loadKey = view.player().key() + ":" + (view.headOwner() == null ? "" : view.headOwner().key())
                + ":" + collector.archiveRevision()
                + ":" + (view.skin() == null ? 0 : view.skin().modifiedMillis())
                + ":" + (view.skullSkin() == null ? 0 : view.skullSkin().modifiedMillis());
        if (loadKey.equals(skinsLoadKey)) return;
        skinsLoadKey = loadKey;
        loadSkinHistory(false);
    }

    private void retrySkinHistory() {
        if (!present || skinsLoading) return;
        loadSkinHistory(true);
    }

    private void loadSkinHistory(boolean retry) {
        int generation = ++skinsRequest;
        skinsLoading = true;
        skinsFailed = false;
        skinsErrorCode = null;
        var targetPlayer = view.player();
        var future = retry ? collector.retryHistory(serverKey, targetPlayer) : collector.history(serverKey, targetPlayer);
        future.whenComplete((list, error) -> minecraft.execute(() -> {
            if (generation != skinsRequest || minecraft.gui.screen() != this) return;
            skinsLoading = false;
            if (error != null) {
                SparkFixClient.LOGGER.debug("Could not read individual skin history for {}", targetPlayer.key(), error);
                skinsFailed = true;
                skinsErrorCode = BackendOperations.errorCode(error);
            } else {
                skinsFailed = false;
                skinsErrorCode = null;
            }
            replaceSkinEntries(error == null ? list : null);
            updateControls();
            if (viewingHistorySkin) requestModelPreview();
        }));
    }

    private void retrySkinDownload() {
        if (!present) return;
        if (collector.retrySkin(minecraft, serverKey, view.player().key())) {
            updateControls();
        }
    }

    private void replaceSkinEntries(List<CollectedSkinHistory.Entry> entries) {
        skinEntries = entries == null ? List.of() : entries;
        cachedSkinHeaderRevision = Long.MIN_VALUE;
        cachedHoverSkinIndex = -1;
        var match = selectedSkin == null ? null : skinEntries.stream()
                .filter(entry -> entry.markKey().equals(selectedSkin.markKey())).findFirst().orElse(null);
        if (match == null) {
            viewingHistorySkin = false;
            historyRawView = false;
            match = skinEntries.isEmpty() ? null : skinEntries.getFirst();
        }
        setSelectedSkin(match);
        clampSkinPageOffset();
    }

    private void setSelectedSkin(CollectedSkinHistory.Entry entry) {
        selectedSkin = entry;
        selectedPortraitImages = entry == null ? null : new CollectPlayers.ModulePortrait(entry.original(), entry.preview());
    }

    private void openSkinLocation(CollectedSkinHistory.Entry entry) {
        if (entry == null || entry.preview() == null || entry.preview().path() == null) return;
        skinLocationNotice = null;
        Path image = (entry.skin() == null ? entry.preview().path() : entry.skin()).toAbsolutePath().normalize();
        Path directory = image.getParent();
        if (directory == null) return;
        int request = ++skinLocationRequest;
        CompletableFuture.supplyAsync(() -> Files.isRegularFile(image) && Files.isDirectory(directory),
                Util.nonCriticalIoPool()).whenComplete((available, failure) -> minecraft.execute(() -> {
            if (request != skinLocationRequest || minecraft.gui.screen() != this) return;
            if (failure != null || !Boolean.TRUE.equals(available)) {
                SparkFixClient.LOGGER.warn("Could not locate collected skin image {} in folder {}", image, directory, failure);
                skinLocationNotice = text("skin_location_missing");
                return;
            }
            try {
                if (Desktop.isDesktopSupported()) {
                    var desktop = Desktop.getDesktop();
                    if (desktop.isSupported(Desktop.Action.BROWSE_FILE_DIR)) {
                        try {
                            desktop.browseFileDirectory(image.toFile());
                            return;
                        } catch (UnsupportedOperationException ignored) {
                            // Some desktop providers report support but do not implement the action.
                        }
                    }
                }
                Util.getPlatform().openPath(directory);
            } catch (RuntimeException openFailure) {
                SparkFixClient.LOGGER.warn("Could not open collected skin folder {}", directory, openFailure);
                skinLocationNotice = text("skin_location_open_failed");
            }
        }));
    }

    private void updateControls() {
        if (saveButton == null) return;
        boolean pending = pending();
        boolean hasDetails = view.player().stamped() || !savedNote().isEmpty() || !savedPhoto().isEmpty();
        boolean editable = present && !view.deleted() && hasDetails;
        boolean canUnlink = linkRecord != null && linkRecord.headLink() != null;
        String portraitLabelKey = viewingHistorySkin
                ? (historyRawView ? "detail_skin_selected_raw" : "detail_skin_selected_3d")
                : (selectedPortrait == null ? "detail_no_image" : selectedPortrait.key);
        portraitButton.setMessage(fitButton(portraitButton, text(portraitLabelKey)));
        boolean canCyclePortrait = viewingHistorySkin || portraits.size() > 1;
        portraitButton.setTooltip(canCyclePortrait ? Tooltip.create(text("detail_switch_portrait")) : null);
        portraitButton.active = canCyclePortrait;
        copyUuidButton.visible = view.player().uuid() != null;
        aliasButton.visible = present && !view.deleted();
        aliasButton.active = aliasButton.visible;
        linkButton.visible = canUnlink || linkTarget != null;
        linkButton.active = present && !pending && (canUnlink || linkTarget != null);
        wishlistButton.visible = present && !view.deleted();
        wishlistButton.active = wishlistButton.visible;
        locationsButton.visible = present;
        locationsButton.active = present;
        layoutIdentityRow();
        if (copyUuidButton.visible) identityLabel(copyUuidButton, "detail_uuid_short");
        if (aliasButton.visible) identityLabel(aliasButton, "alias_open_short");
        if (linkButton.visible) {
            linkButton.setMessage(fitButton(linkButton, text(canUnlink ? "detail_unlink" : "detail_link")));
            Component linkHint = canUnlink ? text("detail_unlink_hint")
                    : text("detail_link_hint", linkTarget.name(), linkTarget.uuid().toString());
            Component evidenceLine = null;
            if (linkEvidenceLoading) {
                evidenceLine = Component.translatable("config.spark_fix.collect.link_reason.loading");
            } else if (linkEvidenceFailed) {
                evidenceLine = Component.translatable("config.spark_fix.collect.link_reason.failed",
                        BackendOperationText.errorText(linkEvidenceErrorCode));
            } else if (linkEvidenceCancelled) {
                evidenceLine = Component.translatable("config.spark_fix.collect.link_reason.cancelled");
            } else if (linkEvidence != null) {
                evidenceLine = Component.translatable("config.spark_fix.collect.link_reason.label",
                        BackendOperationText.linkReasonText(linkEvidence.reason()));
            }
            if (evidenceLine != null) linkHint = linkHint.copy().append("\n").append(evidenceLine);
            linkButton.setTooltip(Tooltip.create(linkHint));
        }
        if (wishlistButton.visible) identityLabel(wishlistButton, "wishlist_open");
        if (locationsButton.visible) identityLabel(locationsButton, "location_open_short");

        boolean showSkinPanel = hasSkinPanel();
        var currentSkin = selectedSkin;
        var skinMark = currentSkin == null ? null : view.player().skinMark(currentSkin.markKey());
        boolean canMarkSkin = showSkinPanel && present && !view.deleted() && !pending && currentSkin != null;
        skinStampButton.visible = skinIgnoreButton.visible = skinMergeButton.visible = showSkinPanel;
        skinStampButton.active = canMarkSkin;
        skinIgnoreButton.active = canMarkSkin;
        skinMergeButton.active = showSkinPanel && present && !view.deleted() && !pending && !skinEntries.isEmpty();
        skinStampButton.setMessage(fitButton(skinStampButton,
                text(skinMark == CollectedPlayerStore.SkinMark.STAMPED ? "skin_mark_stamped_btn" : "skin_mark_stamp_btn")));
        skinIgnoreButton.setMessage(fitButton(skinIgnoreButton,
                text(skinMark == CollectedPlayerStore.SkinMark.IGNORED ? "skin_mark_ignored_btn" : "skin_mark_ignore_btn")));
        skinMergeButton.setMessage(fitButton(skinMergeButton, text("skin_merge_open")));
        retryHistoryButton.visible = showSkinPanel && skinsFailed && !skinsLoading && skinEntries.isEmpty();
        retryHistoryButton.active = present && retryHistoryButton.visible;
        refreshSkinStatusCache();
        historyButton.visible = true;
        historyButton.active = present;
        if (showSkinPanel) {
            historyButton.setY(8);
            historyButton.setWidth(Math.min(panelWidth / 2, font.width(historyButton.getMessage()) + 18));
            historyButton.setX(left + panelWidth - historyButton.getWidth());
        } else {
            historyButton.setPosition(left + portraitColumn + 10, 98);
            historyButton.setWidth(panelWidth - portraitColumn - 10);
        }

        noteField.visible = hasDetails;
        noteField.setEditable(editable && !pending);
        if (retryLinkEvidenceButton != null) {
            boolean showEvidenceRetry = present && !linkEvidenceLoading
                    && (linkEvidenceFailed || linkEvidenceCancelled);
            retryLinkEvidenceButton.visible = showEvidenceRetry;
            retryLinkEvidenceButton.active = showEvidenceRetry;
            int detailY = noteField.visible ? footer - 71 : footer - 16;
            retryLinkEvidenceButton.setX(left + panelWidth - retryLinkEvidenceButton.getWidth());
            retryLinkEvidenceButton.setY(detailY - 3);
            retryLinkEvidenceButton.setTooltip(showEvidenceRetry && cachedLinkEvidenceLine != null
                    ? Tooltip.create(cachedLinkEvidenceLine) : null);
        }
        photosButton.visible = openPhotoButton.visible = removePhotoButton.visible = hasDetails;
        fitAction(photosButton, text("detail_photo_choose"));
        fitAction(openPhotoButton, text("detail_photo_open"));
        fitAction(removePhotoButton, CommonComponents.GUI_REMOVE);
        photosButton.active = editable && !pending;
        openPhotoButton.active = photoPath != null;
        openPhotoButton.setTooltip(photo.isEmpty() ? Tooltip.create(text("detail_photo_open"))
                : Tooltip.create(Component.literal(photo)));
        removePhotoButton.active = editable && !pending && !photo.isEmpty();
        saveButton.active = editable && !pending && dirty();
    }

    private void refreshSkinStatusCache() {
        var skinStatus = collector.skinStatus(view.player().key());
        if (skinStatus.phase() == CollectPlayers.SkinPhase.FAILED) {
            cachedSkinDetailLine = Component.translatable("config.spark_fix.collect.skin_status.failed",
                    BackendOperationText.errorText(skinStatus.errorCode()));
            cachedSkinDetailColor = IntegrationSettingsStyle.WARNING;
        } else if (skinStatus.phase() == CollectPlayers.SkinPhase.QUEUED
                || skinStatus.phase() == CollectPlayers.SkinPhase.DOWNLOADING) {
            cachedSkinDetailLine = BackendOperationText.skinPhaseText(skinStatus.phase());
            cachedSkinDetailColor = IntegrationSettingsStyle.ACCENT;
        } else {
            cachedSkinDetailLine = null;
            cachedSkinDetailColor = IntegrationSettingsStyle.SECONDARY;
        }
        long now = System.currentTimeMillis();
        boolean rateLimited = skinStatus.retryAtMillis() > now;
        retrySkinButton.visible = present && !view.deleted() && skinStatus.phase() == CollectPlayers.SkinPhase.FAILED;
        retrySkinButton.active = retrySkinButton.visible && !rateLimited;
        retrySkinButton.setX((hasSkinPanel() ? historyButton.getX() - 5 : left + panelWidth) - retrySkinButton.getWidth());
        if (retrySkinButton.visible) {
            Component skinTip = BackendOperationText.skinPhaseText(skinStatus.phase());
            if (skinStatus.errorCode() != null) {
                skinTip = skinTip.copy().append(" · ").append(BackendOperationText.errorText(skinStatus.errorCode()));
            }
            if (rateLimited) {
                long sec = Math.max(1L, (skinStatus.retryAtMillis() - now + 999L) / 1000L);
                skinTip = skinTip.copy().append("\n")
                        .append(Component.translatable("config.spark_fix.collect.skin_status.cooldown", sec));
            }
            retrySkinButton.setTooltip(Tooltip.create(skinTip));
        } else {
            retrySkinButton.setTooltip(null);
        }
    }

    private void identityLabel(Button button, String key) {
        Component label = text(key);
        button.setMessage(font.width(label) <= button.getWidth() - 8 ? label : text(key + "_compact"));
    }

    private Component fitButton(Button button, Component label) {
        return font.width(label) > button.getWidth() - 8
                ? Component.literal(IntegrationSettingsStyle.fit(font, label.getString(), button.getWidth() - 8)) : label;
    }

    private void fitAction(Button button, Component label) { button.setMessage(fitButton(button, label)); }

    private boolean pending() {
        return collector.stampPending(serverKey, playerKey) || (linkRecord != null
                && !playerKey.equals(linkRecord.key()) && collector.stampPending(serverKey, linkRecord.key()));
    }

    private void cyclePortrait() {
        if (viewingHistorySkin) {
            var entry = selectedSkin;
            if (entry != null && entry.skin() != null && SparkFixConfig.collectPlayersShowOriginalSkin() && !historyRawView) {
                historyRawView = true;
            } else {
                viewingHistorySkin = false;
                historyRawView = false;
            }
            updateControls();
            requestModelPreview();
            return;
        }
        for (int i = 0; i < portraits.size(); i++) {
            if (portraits.get(i).kind() == selectedPortrait) {
                selectedPortrait = portraits.get((i + 1) % portraits.size()).kind();
                break;
            }
        }
        updateControls();
        requestModelPreview();
    }

    private void selectSkinEntry(CollectedSkinHistory.Entry entry) {
        if (entry == null) return;
        skinLocationNotice = null;
        if (viewingHistorySkin && entry == selectedSkin) {
            if (entry.skin() != null && SparkFixConfig.collectPlayersShowOriginalSkin()) {
                historyRawView = !historyRawView;
            }
        } else {
            setSelectedSkin(entry);
            viewingHistorySkin = true;
            historyRawView = false;
        }
        updateControls();
        requestModelPreview();
    }

    private void toggleSkinMark(CollectedPlayerStore.SkinMark targetMark) {
        var entry = selectedSkin;
        if (entry == null || !present || view.deleted() || pending()) return;
        clearDropStatus();
        var current = view.player().skinMark(entry.markKey());
        var next = current == targetMark ? null : targetMark;
        collector.setSkinMark(minecraft, serverKey, view.player(), entry.markKey(), next);
        updateControls();
    }

    private void layoutIdentityRow() {
        int identityX = left + portraitColumn + 10;
        int identityWidth = Math.max(1, panelWidth - portraitColumn - 10);
        List<Button> visibleButtons = new ArrayList<>(5);
        if (copyUuidButton.visible) visibleButtons.add(copyUuidButton);
        if (aliasButton.visible) visibleButtons.add(aliasButton);
        if (linkButton.visible) visibleButtons.add(linkButton);
        if (wishlistButton.visible) visibleButtons.add(wishlistButton);
        if (locationsButton.visible) visibleButtons.add(locationsButton);
        if (visibleButtons.isEmpty()) return;
        int gap = 4;
        int count = visibleButtons.size();
        int each = Math.max(1, (identityWidth - gap * (count - 1)) / count);
        int x = identityX;
        for (int i = 0; i < count; i++) {
            Button b = visibleButtons.get(i);
            int w = i == count - 1 ? Math.max(1, identityX + identityWidth - x) : each;
            b.setX(x);
            b.setY(76);
            b.setWidth(w);
            x += w + gap;
        }
    }

    private void openPlayerAliases() {
        if (!present || view.deleted()) return;
        minecraft.setScreenAndShow(new CollectPlayerAliasEditorScreen(this, serverKey, view));
    }

    private void openPlayerWishlist() {
        if (!present || view.deleted()) return;
        var current = viewingHistorySkin ? selectedSkin : null;
        String skinKey = current == null ? null : current.markKey();
        minecraft.setScreenAndShow(new CollectWishlistScreen(this, serverKey, view.player(), skinKey));
    }

    private void openPlayerLocations() {
        if (!present) return;
        minecraft.setScreenAndShow(new CollectHeadLocationsScreen(this, serverKey, view.player().key()));
    }

    private void openSkinMerge() {
        if (!present || view.deleted()) return;
        minecraft.setScreenAndShow(new CollectSkinMergeScreen(this, serverKey, view.player(), skinEntries, updated -> {
            skinsLoadKey = null;
            replaceSkinEntries(updated);
        }));
    }

    private void openSkinHistory() {
        if (!present) return;
        minecraft.setScreenAndShow(new CollectSkinHistoryScreen(this, serverKey, view.player()));
    }

    private String savedNote() {
        return view.player().stamp() == null ? "" : Objects.toString(view.player().stamp().note(), "");
    }

    private String savedPhoto() {
        return view.player().stamp() == null ? "" : Objects.toString(view.player().stamp().photo(), "");
    }

    private DetailsDraft savedDetails() { return new DetailsDraft(savedNote(), savedPhoto()); }

    private boolean dirty() {
        // The completed write can be acknowledged before its refreshed view arrives.
        boolean acknowledged = submission != null && present && !collector.stampPending(serverKey, playerKey)
                && !collector.stampFailed(playerKey);
        return !new DetailsDraft(note.strip(), photo).equals(acknowledged ? submission : savedDetails());
    }

    private void clearDropStatus() {
        dropStatus = null;
        dropStatusError = false;
    }

    private void choosePhoto(String filename) {
        photo = filename;
        updatePhotoPath();
        photoMissing = false;
        clearDropStatus();
        if (textures != null) textures.invalidatePhoto(photoPath);
        updateControls();
    }

    @Override public void onFilesDrop(List<Path> files) {
        handleDroppedPhotos(files, false);
    }

    private void handleDroppedPhotos(List<Path> files, boolean closePickerOnSuccess) {
        if (files == null || files.isEmpty()) return;
        boolean canEditPhoto = photosButton != null && photosButton.visible && photosButton.active;
        if (!canEditPhoto) {
            dropStatus = text("detail_photo_drop_unstamped");
            dropStatusError = true;
            return;
        }
        Path candidate = pickDroppedImage(files);
        if (candidate == null) {
            dropStatus = text("detail_photo_drop_failed");
            dropStatusError = true;
            return;
        }
        Path screenshotsDir = screenshots();
        int generation = ++photoDropRequest;
        photoImporting = true;
        dropStatus = text("detail_photo_importing");
        dropStatusError = false;
        CompletableFuture.supplyAsync(() -> {
            try { return importDroppedPhoto(candidate, screenshotsDir); }
            catch (IOException failure) { throw new CompletionException(failure); }
        }, Util.nonCriticalIoPool()).whenComplete((imported, error) -> minecraft.execute(() -> {
            if (generation != photoDropRequest) return;
            photoImporting = false;
            if (minecraft.gui.screen() != CollectPlayerDetailsScreen.this
                    && !(minecraft.gui.screen() instanceof PhotoPicker)) return;
            if (error != null || !CollectedPlayerStore.screenshotName(imported)) {
                dropStatus = text("detail_photo_drop_failed");
                dropStatusError = true;
                SparkFixClient.LOGGER.debug("Could not import dropped photo {}", candidate, error);
                return;
            }
            choosePhoto(imported);
            if (closePickerOnSuccess && minecraft.gui.screen() instanceof PhotoPicker) {
                minecraft.setScreenAndShow(CollectPlayerDetailsScreen.this);
            }
        }));
    }

    private static Path pickDroppedImage(List<Path> files) {
        Path firstRegular = null;
        for (Path file : files) {
            if (file == null || !Files.isRegularFile(file)) continue;
            if (firstRegular == null) firstRegular = file;
            String name = file.getFileName() == null ? "" : file.getFileName().toString();
            int dot = name.lastIndexOf('.');
            if (dot < 0 || dot == name.length() - 1) continue;
            String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.equals("png") || ext.equals("jpg") || ext.equals("jpeg")
                    || ext.equals("bmp") || ext.equals("gif")
                    || ImageIO.getImageReadersBySuffix(ext).hasNext()) {
                return file;
            }
        }
        return firstRegular;
    }

    /**
     * Validates a dropped image file and ensures a readable PNG copy exists inside screenshotsDir.
     * Reuses the original filename directly when the file is already a valid PNG inside screenshotsDir.
     */
    static String importDroppedPhoto(Path source, Path screenshotsDir) throws IOException {
        if (source == null || screenshotsDir == null) throw new IOException("Missing path");
        Path normalizedSource = source.toAbsolutePath().normalize();
        Path normalizedDir = screenshotsDir.toAbsolutePath().normalize();
        if (!Files.isRegularFile(normalizedSource)) throw new IOException("Not a regular file");
        long size = Files.size(normalizedSource);
        if (size <= 0 || size > MAX_IMPORT_SOURCE_BYTES) throw new IOException("Image file size out of bounds");

        boolean isPngFile = isPngHeader(normalizedSource);
        String sourceName = normalizedSource.getFileName() == null ? "" : normalizedSource.getFileName().toString();
        BufferedImage decoded = readVerifiedImage(normalizedSource);
        if (isPngFile && size <= MAX_IMPORT_PNG_BYTES && normalizedDir.equals(normalizedSource.getParent())
                && CollectedPlayerStore.screenshotName(sourceName)) {
            return sourceName;
        }

        Files.createDirectories(normalizedDir);
        String stem = sanitizePhotoStem(sourceName);
        Path target = allocateUniquePngTarget(normalizedDir, stem);
        Path temp = Files.createTempFile(normalizedDir, "spark_fix_photo_", ".tmp");
        try {
            if (isPngFile && size <= MAX_IMPORT_PNG_BYTES) {
                Files.copy(normalizedSource, temp, StandardCopyOption.REPLACE_EXISTING);
            } else if (!ImageIO.write(decoded, "png", temp.toFile())) {
                throw new IOException("No PNG writer available");
            }
            long written = Files.size(temp);
            if (written <= 0 || written > MAX_IMPORT_PNG_BYTES) {
                throw new IOException("Converted PNG exceeds 16 MB limit");
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, target);
            }
            String filename = target.getFileName().toString();
            if (!CollectedPlayerStore.screenshotName(filename)) {
                throw new IOException("Generated screenshot filename is invalid");
            }
            return filename;
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static BufferedImage readVerifiedImage(Path source) throws IOException {
        try (ImageInputStream stream = ImageIO.createImageInputStream(source.toFile())) {
            if (stream == null) throw new IOException("Could not open image stream");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("Unsupported or corrupted image file");
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > MAX_IMPORT_IMAGE_DIMENSION
                        || height > MAX_IMPORT_IMAGE_DIMENSION
                        || (long) width * height > MAX_IMPORT_IMAGE_PIXELS) {
                    throw new IOException("Image dimensions exceed safety limit");
                }
                BufferedImage decoded = reader.read(0);
                if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) {
                    throw new IOException("Unsupported or corrupted image file");
                }
                return decoded;
            } finally {
                reader.dispose();
            }
        }
    }

    private static boolean isPngHeader(Path path) throws IOException {
        byte[] header = new byte[8];
        try (var input = Files.newInputStream(path)) {
            if (input.readNBytes(header, 0, 8) < 8) return false;
        }
        return (header[0] & 0xFF) == 0x89 && header[1] == 0x50 && header[2] == 0x4E && header[3] == 0x47
                && header[4] == 0x0D && header[5] == 0x0A && header[6] == 0x1A && header[7] == 0x0A;
    }

    private static String sanitizePhotoStem(String filename) {
        String base = filename == null ? "" : filename.strip();
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        var clean = new StringBuilder(base.length());
        for (int i = 0; i < base.length(); i++) {
            char c = base.charAt(i);
            if (Character.isISOControl(c) || c == '/' || c == '\\' || c == ':'
                    || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') {
                clean.append('_');
            } else {
                clean.append(c);
            }
        }
        String stem = clean.toString().strip();
        if (stem.isEmpty() || stem.equals(".") || stem.equals("..")) stem = "photo";
        if (stem.length() > 180) stem = stem.substring(0, 180);
        return stem;
    }

    private static Path allocateUniquePngTarget(Path directory, String stem) throws IOException {
        Path direct = directory.resolve(stem + ".png");
        if (!Files.exists(direct, LinkOption.NOFOLLOW_LINKS)) return direct;
        for (int index = 1; index <= 9999; index++) {
            Path candidate = directory.resolve(stem + "-" + index + ".png");
            if (!Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) return candidate;
        }
        throw new IOException("Too many screenshot files with the same name");
    }

    private void openPhoto() {
        Path path = photoPath;
        if (path == null) return;
        var requested = photo;
        Path directory = screenshots();
        CompletableFuture.supplyAsync(() -> Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                        && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS), Util.nonCriticalIoPool())
                .thenAccept(exists -> minecraft.execute(() -> {
                    if (minecraft.gui.screen() != this || !requested.equals(photo)) return;
                    photoMissing = !exists;
                    if (exists) Util.getPlatform().openPath(path);
                }));
    }

    private void saveDetails() {
        if (!saveButton.active || !dirty()) return;
        clearDropStatus();
        noteField.setValue(note.strip());
        submission = new DetailsDraft(note, photo);
        collector.setStampDetails(minecraft, serverKey, view.player(), note, photo);
        updateControls();
    }

    private void toggleHeadLink() {
        if (!linkButton.active) return;
        clearDropStatus();
        collector.setHeadLink(minecraft, serverKey, linkRecord, linkTarget == null ? null : linkTarget.key());
        updateControls();
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        IntegrationSettingsStyle.sheet(graphics, left - 8, 4, panelWidth + 16, height - 8);
        int headingRight = retrySkinButton.visible ? retrySkinButton.getX() : hasSkinPanel() ? historyButton.getX() : left + panelWidth;
        IntegrationSettingsStyle.heading(graphics, font, title, left, 12, headingRight - left - 6, IntegrationSettingsStyle.Glyph.TAG);
        IntegrationSettingsStyle.roundedRect(graphics, left, 49, portraitColumn, portraitSize + 4, 7, DETAIL_CARD);
        graphics.fill(left, footer - 5, left + panelWidth, footer - 4, IntegrationSettingsStyle.DIVIDER);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int identityX = left + portraitColumn + 10;
        int identityWidth = panelWidth - portraitColumn - 10;
        identity.draw(graphics, identityX, mouseX, mouseY);
        drawPortrait(graphics, mouseX, mouseY, delta);
        drawSkinGallery(graphics, identityX, identityWidth, mouseX, mouseY);
        boolean showedShowcase = drawPhotoShowcase(graphics, mouseX, mouseY);
        Component detailLine = null;
        int detailColor = IntegrationSettingsStyle.SECONDARY;
        if (pending()) detailLine = text("stamp_saving");
        else if (photoImporting) detailLine = text("detail_photo_importing");
        else if (collector.stampFailed(playerKey) || (linkRecord != null && collector.stampFailed(linkRecord.key()))) {
            detailLine = text("detail_save_failed");
            detailColor = IntegrationSettingsStyle.CONTROL_ERROR;
        } else if (dropStatus != null) {
            detailLine = dropStatus;
            detailColor = dropStatusError ? IntegrationSettingsStyle.CONTROL_ERROR : IntegrationSettingsStyle.SECONDARY;
        } else if (photoMissing) {
            detailLine = text("detail_photo_missing");
            detailColor = IntegrationSettingsStyle.CONTROL_ERROR;
        } else if (skinLocationNotice != null) {
            detailLine = skinLocationNotice;
            detailColor = skinLocationNoticeColor;
        } else if (cachedSkinDetailLine != null) {
            detailLine = cachedSkinDetailLine;
            detailColor = cachedSkinDetailColor;
        } else if (cachedLinkEvidenceLine != null) {
            detailLine = cachedLinkEvidenceLine;
            detailColor = cachedLinkEvidenceColor;
        } else if (!noteField.visible && !showedShowcase) {
            detailLine = unstampedHint;
        }
        if (noteField.visible && !photo.isEmpty() && !photoMissing) {
            line(graphics, attachedLabel, left, footer - 37, panelWidth, mouseX, mouseY,
                    IntegrationSettingsStyle.SECONDARY);
        }
        if (detailLine != null) {
            int detailY = noteField.visible ? footer - 71 : footer - 16;
            int detailWidth = retryLinkEvidenceButton != null && retryLinkEvidenceButton.visible
                    ? Math.max(1, panelWidth - retryLinkEvidenceButton.getWidth() - 6)
                    : panelWidth;
            line(graphics, detailLine, left, detailY, detailWidth, mouseX, mouseY, detailColor);
        }
    }

    private CollectedPlayerStore.Preview skinForKind(PortraitKind kind) {
        if (kind == PortraitKind.LATEST) return skinView != null ? skinView.skin() : view.skin();
        if (kind == PortraitKind.SKULL) return view.skullSkin();
        return null;
    }

    private int skinStripY() { return 110; }

    private int skinTileSize() {
        int portraitBottom = 53 + portraitSize;
        return Math.min(28, Math.max(20, portraitBottom - skinStripY() - 22));
    }

    private int skinActionY() {
        return skinStripY() + skinTileSize() + 4;
    }

    private boolean hasSkinPanel() {
        int identityWidth = panelWidth - portraitColumn - 10;
        return (53 + portraitSize) >= 152 && identityWidth >= 90;
    }

    private int skinVisibleCount(int identityWidth, int tileSize) {
        return Math.max(1, (identityWidth + 4) / (tileSize + 4));
    }

    private void clampSkinPageOffset() {
        int identityWidth = Math.max(1, panelWidth - portraitColumn - 10);
        int visible = skinVisibleCount(identityWidth, skinTileSize());
        int maxOffset = Math.max(0, skinEntries.size() - visible);
        skinPageOffset = Math.clamp(skinPageOffset, 0, maxOffset);
    }

    private int showcaseTop() { return 53 + portraitSize + 8; }

    private int showcaseBottom() {
        return noteField != null && noteField.visible ? footer - 76 : footer - 22;
    }

    private boolean hasPhotoShowcase() { return showcaseBottom() - showcaseTop() >= 48; }

    private void updatePhotoPath() {
        var path = safePhotoPath(photo);
        if (!Objects.equals(photoPath, path)) photoMissing = false;
        photoPath = path;
        attachedLabel = photo.isEmpty() ? Component.empty() : text("detail_photo_attached", photo);
    }

    private Path safePhotoPath(String filename) {
        if (!CollectedPlayerStore.screenshotName(filename)) return null;
        try { return screenshots().resolve(filename); }
        catch (java.nio.file.InvalidPathException e) { return null; }
    }

    private void drawSkinGallery(GuiGraphicsExtractor graphics, int identityX, int identityWidth, int mouseX, int mouseY) {
        if (!hasSkinPanel()) return;
        int labelY = 98;
        int stripY = skinStripY();
        int tileSize = skinTileSize();
        int visible = skinVisibleCount(identityWidth, tileSize);
        clampSkinPageOffset();
        if (cachedSkinHeaderRevision != lastRevision) {
            cachedSkinHeaderRevision = lastRevision;
            cachedHoverSkinIndex = -1;
            int stampedCount = 0;
            int ignoredCount = 0;
            for (var entry : skinEntries) {
                var mark = view.player().skinMark(entry.markKey());
                if (mark == CollectedPlayerStore.SkinMark.STAMPED) stampedCount++;
                else if (mark == CollectedPlayerStore.SkinMark.IGNORED) ignoredCount++;
            }
            cachedSkinHeader = (stampedCount > 0 || ignoredCount > 0)
                    ? text("detail_skins_counts", skinEntries.size(), stampedCount, ignoredCount)
                    : text("detail_skins_header", skinEntries.size());
        }
        boolean paged = skinEntries.size() > visible;
        int pagerWidth = paged ? 32 : 0;
        Component header = skinsLoading && skinEntries.isEmpty() ? text("detail_skins_loading") : cachedSkinHeader;
        line(graphics, header, identityX, labelY, Math.max(1, identityWidth - pagerWidth),
                mouseX, mouseY, IntegrationSettingsStyle.SECONDARY);
        if (paged) {
            int prevX = identityX + identityWidth - 28;
            int nextX = identityX + identityWidth - 13;
            boolean canPrev = skinPageOffset > 0;
            boolean canNext = skinPageOffset + visible < skinEntries.size();
            boolean prevHover = canPrev && mouseX >= prevX && mouseX < prevX + 12 && mouseY >= labelY - 1 && mouseY < labelY + 10;
            boolean nextHover = canNext && mouseX >= nextX && mouseX < nextX + 12 && mouseY >= labelY - 1 && mouseY < labelY + 10;
            graphics.centeredText(font, "‹", prevX + 6, labelY,
                    !canPrev ? IntegrationSettingsStyle.MUTED : prevHover ? IntegrationSettingsStyle.ACCENT : IntegrationSettingsStyle.TITLE);
            graphics.centeredText(font, "›", nextX + 6, labelY,
                    !canNext ? IntegrationSettingsStyle.MUTED : nextHover ? IntegrationSettingsStyle.ACCENT : IntegrationSettingsStyle.TITLE);
        }
        if (skinEntries.isEmpty()) {
            if (!skinsLoading && !skinsFailed) {
                line(graphics, text("detail_skins_empty"), identityX, stripY + Math.max(0, (tileSize - font.lineHeight) / 2),
                        identityWidth, mouseX, mouseY, IntegrationSettingsStyle.MUTED);
            } else if (skinsFailed && !skinsLoading) {
                line(graphics, Component.translatable("config.spark_fix.collect.skin_status.history_failed",
                                BackendOperationText.errorText(skinsErrorCode)),
                        identityX, stripY + 20, identityWidth, mouseX, mouseY, IntegrationSettingsStyle.CONTROL_ERROR);
            }
            return;
        }
        int shown = Math.min(visible, skinEntries.size() - skinPageOffset);
        var activeEntry = selectedSkin;
        for (int i = 0; i < shown; i++) {
            int index = skinPageOffset + i;
            var entry = skinEntries.get(index);
            int tx = identityX + i * (tileSize + 4);
            boolean hovered = mouseX >= tx && mouseX < tx + tileSize && mouseY >= stripY && mouseY < stripY + tileSize;
            var mark = view.player().skinMark(entry.markKey());
            CollectionSkinTile.draw(graphics, textures, entry, mark, tx, stripY, tileSize, entry == activeEntry, hovered);
            if (hovered) {
                int tipWidth = Math.min(panelWidth, 240);
                if (cachedHoverSkinIndex != index || cachedHoverSkinMark != mark || cachedHoverSkinWidth != tipWidth) {
                    cachedHoverSkinIndex = index;
                    cachedHoverSkinMark = mark;
                    cachedHoverSkinWidth = tipWidth;
                    String markKey = CollectionSkinTile.markLabel(mark);
                    var tip = text("history_" + entry.kind(), index + 1, skinEntries.size()).copy()
                            .append("\n").append(text("history_date", STAMP_TIME.format(
                                    Instant.ofEpochMilli(entry.firstSeen()).atZone(ZoneId.systemDefault()))))
                            .append("\n").append(text("skin_mark_status_line", text(markKey)))
                            .append("\n").append(text("skin_mark_note"))
                            .append("\n").append(text("skin_location_hint"));
                    cachedHoverSkinLines = font.split(tip, tipWidth);
                }
                graphics.setTooltipForNextFrame(font, cachedHoverSkinLines, mouseX, mouseY);
            }
        }
    }

    private boolean drawPhotoShowcase(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!hasPhotoShowcase()) return false;
        int top = showcaseTop();
        int height = showcaseBottom() - top;
        boolean hasPhoto = photoPath != null;
        boolean canPick = photosButton != null && photosButton.visible && photosButton.active;
        boolean clickable = hasPhoto || canPick;
        boolean hovered = clickable && mouseX >= left && mouseX < left + panelWidth
                && mouseY >= top && mouseY < top + height;
        IntegrationSettingsStyle.roundedRect(graphics, left, top, panelWidth, height, 7,
                hovered ? DETAIL_CARD_HOVER : DETAIL_CARD);
        Component action = hasPhoto ? openPhotoLabel : canPick ? choosePhotoLabel : null;
        int actionWidth = action == null ? 0 : font.width(action);
        IntegrationSettingsStyle.Glyph.FOLDER.draw(graphics, left + 5, top + 1, IntegrationSettingsStyle.ACCENT);
        photoHeading.draw(graphics, font, photoTitle, left + 26, top + 5, panelWidth - actionWidth - 38,
                IntegrationSettingsStyle.TITLE, false);
        if (action != null && actionWidth <= panelWidth - 24) {
            graphics.text(font, action, left + panelWidth - actionWidth - 8, top + 5, IntegrationSettingsStyle.ACCENT, false);
        }
        graphics.fill(left + 6, top + 17, left + panelWidth - 6, top + 18, IntegrationSettingsStyle.DIVIDER);
        int cx = left + 6;
        int cy = top + 21;
        int cw = Math.max(1, panelWidth - 12);
        int ch = Math.max(1, height - 26);
        int textY = cy + Math.max(0, (ch - font.lineHeight) / 2);
        if (!hasPhoto) {
            photoHint.draw(graphics, font, IntegrationSettingsStyle.Glyph.PLUS, noteField.visible ? noPhotoHint : unstampedHint,
                    cx + cw / 2, cy, cy + ch, cw - 10, IntegrationSettingsStyle.MUTED);
        } else if (photoMissing || textures.photoFailed(photoPath)) {
            photoCaption.draw(graphics, font, text("detail_photo_missing"), cx, textY, cw,
                    IntegrationSettingsStyle.CONTROL_ERROR, true);
        } else if (!textures.drawPhoto(graphics, photoPath, cx, cy, cw, ch)) {
            photoCaption.draw(graphics, font, text("detail_photo_preview_loading"), cx, textY, cw,
                    IntegrationSettingsStyle.SECONDARY, true);
        }
        return true;
    }

    private void drawPortrait(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int x = left + (portraitColumn - portraitSize) / 2;
        int y = 51;
        if (viewingHistorySkin) {
            var entry = selectedSkin;
            if (entry != null) {
                if (historyRawView && entry.skin() != null && SparkFixConfig.collectPlayersShowOriginalSkin()) {
                    int inset = portraitSize > 12 ? 3 : 0;
                    var raw = selectedPortraitImages.skin();
                    if (!textures.drawSkin(graphics, raw, x + inset, y + inset,
                            portraitSize - inset * 2, portraitSize - inset * 2)) {
                        String status = textures.skinFailed(raw) ? "detail_skin_missing" : "detail_skin_loading";
                        graphics.centeredText(font, text(status), x + portraitSize / 2,
                                y + Math.max(0, (portraitSize - font.lineHeight) / 2), IntegrationSettingsStyle.SECONDARY);
                    }
                    return;
                }
                if (models.model() != null && entry.skin() != null
                        && models.model().draw(graphics, x, y, portraitSize, mouseX, mouseY, delta)) {
                    if (!rotatingPortrait && mouseX >= x && mouseX < x + portraitSize && mouseY >= y && mouseY < y + portraitSize) {
                        graphics.setTooltipForNextFrame(font, rotateHint, mouseX, mouseY);
                    }
                    return;
                }
                if (textures.drawLayeredHead(graphics, selectedPortraitImages, x + 2, y + 2, Math.max(1, portraitSize - 4))) return;
            }
        }
        for (var portrait : portraits) {
            if (portrait.kind() != selectedPortrait) continue;
            if (portrait.kind() == PortraitKind.RAW_SKIN || portrait.kind() == PortraitKind.RAW_SKULL) {
                int inset = portraitSize > 12 ? 3 : 0;
                if (!textures.drawSkin(graphics, portrait.preview(), x + inset, y + inset,
                        portraitSize - inset * 2, portraitSize - inset * 2)) {
                    String status = textures.skinFailed(portrait.preview())
                            ? "detail_skin_missing" : "detail_skin_loading";
                    graphics.centeredText(font, text(status), x + portraitSize / 2,
                            y + Math.max(0, (portraitSize - font.lineHeight) / 2), IntegrationSettingsStyle.SECONDARY);
                }
                return;
            }
            if ((portrait.kind() == PortraitKind.LATEST || portrait.kind() == PortraitKind.SKULL)
                    && models.model() != null
                    && models.model().draw(graphics, x, y, portraitSize, mouseX, mouseY, delta)) {
                if (!rotatingPortrait && mouseX >= x && mouseX < x + portraitSize && mouseY >= y && mouseY < y + portraitSize) {
                    graphics.setTooltipForNextFrame(font, rotateHint, mouseX, mouseY);
                }
                return;
            }
            if ((portrait.kind() == PortraitKind.LATEST || portrait.kind() == PortraitKind.SKULL)
                    && textures.drawLayeredHead(graphics, new CollectPlayers.ModulePortrait(skinForKind(portrait.kind()), portrait.preview()),
                            x + 2, y + 2, Math.max(1, portraitSize - 4))) {
                return;
            }
            var picture = textures.get(portrait.preview(), portrait.size());
            if (picture != null && picture.id != null) {
                int size = portrait.size();
                graphics.blit(RenderPipelines.GUI_TEXTURED, picture.id, x, y, 0, 0, portraitSize, portraitSize,
                        size, size, size, size);
                return;
            }
        }
        graphics.centeredText(font, identity.initial(), x + portraitSize / 2, y + Math.max(0, (portraitSize - font.lineHeight) / 2),
                IntegrationSettingsStyle.SECONDARY);
    }

    private void requestModelPreview() {
        if (viewingHistorySkin) {
            if (historyRawView) models.clear();
            else models.history(view.player(), selectedSkin);
            return;
        }
        boolean skull = selectedPortrait == PortraitKind.SKULL || selectedPortrait == PortraitKind.RAW_SKULL;
        boolean hasSkin = selectedPortrait == PortraitKind.LATEST || selectedPortrait == PortraitKind.SKULL;
        if (!hasSkin || minecraft.level == null) {
            models.clear();
            return;
        }
        var previewPortrait = portraits.stream().filter(portrait -> portrait.kind() == selectedPortrait).findFirst().orElse(null);
        var previewPlayer = view.player();
        if (!skull) {
            var linked = collector.headLinkedView(view.player());
            if (linked != null && !linked.deleted()) previewPlayer = linked.player();
        } else if (view.headOwner() != null) {
            var skullSource = view.skullSkin() != null ? view.skullSkin() : view.skullHead();
            if (skullSource != null
                    && skullSource.path().getFileName().toString().startsWith(view.headOwner().key() + ".")) {
                previewPlayer = view.headOwner();
            }
        }
        String key = previewPlayer.key() + (skull ? ":skull:" : ":skin:")
                + (previewPortrait == null ? 0 : previewPortrait.preview().modifiedMillis());
        var player = previewPlayer;
        models.request(player, key, () -> collector.readPreviewSkin(serverKey, player, skull));
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && hasSkinPanel() && !skinEntries.isEmpty()) {
            int identityX = left + portraitColumn + 10;
            int identityWidth = Math.max(1, panelWidth - portraitColumn - 10);
            int stripY = skinStripY();
            int tileSize = skinTileSize();
            int visible = skinVisibleCount(identityWidth, tileSize);
            int shown = Math.min(visible, skinEntries.size() - skinPageOffset);
            if (event.y() >= stripY && event.y() < stripY + tileSize) {
                for (int i = 0; i < shown; i++) {
                    int tx = identityX + i * (tileSize + 4);
                    if (event.x() >= tx && event.x() < tx + tileSize) {
                        openSkinLocation(skinEntries.get(skinPageOffset + i));
                        return true;
                    }
                }
            }
        }
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            if (models.model() != null) {
                int x = left + (portraitColumn - portraitSize) / 2;
                if (event.x() >= x && event.x() < x + portraitSize && event.y() >= 51 && event.y() < 51 + portraitSize) {
                    rotatingPortrait = true;
                    return true;
                }
            }
            if (hasSkinPanel() && !skinEntries.isEmpty()) {
                int identityX = left + portraitColumn + 10;
                int identityWidth = Math.max(1, panelWidth - portraitColumn - 10);
                int labelY = 98;
                int stripY = skinStripY();
                int tileSize = skinTileSize();
                int visible = skinVisibleCount(identityWidth, tileSize);
                if (skinEntries.size() > visible && event.y() >= labelY - 2 && event.y() < labelY + 11) {
                    int prevX = identityX + identityWidth - 28;
                    int nextX = identityX + identityWidth - 13;
                    if (event.x() >= prevX && event.x() < prevX + 12 && skinPageOffset > 0) {
                        skinPageOffset = Math.max(0, skinPageOffset - visible);
                        return true;
                    }
                    if (event.x() >= nextX && event.x() < nextX + 12 && skinPageOffset + visible < skinEntries.size()) {
                        skinPageOffset = Math.min(Math.max(0, skinEntries.size() - visible), skinPageOffset + visible);
                        return true;
                    }
                }
                int shown = Math.min(visible, skinEntries.size() - skinPageOffset);
                if (event.y() >= stripY && event.y() < stripY + tileSize) {
                    for (int i = 0; i < shown; i++) {
                        int tx = identityX + i * (tileSize + 4);
                        if (event.x() >= tx && event.x() < tx + tileSize) {
                            selectSkinEntry(skinEntries.get(skinPageOffset + i));
                            return true;
                        }
                    }
                }
            }
            if (hasPhotoShowcase()) {
                int top = showcaseTop();
                int bottom = showcaseBottom();
                if (event.x() >= left && event.x() < left + panelWidth && event.y() >= top && event.y() < bottom) {
                    if (photoPath != null) {
                        openPhoto();
                        return true;
                    }
                    if (photosButton != null && photosButton.visible && photosButton.active) {
                        minecraft.setScreenAndShow(new PhotoPicker());
                        return true;
                    }
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (rotatingPortrait && models.model() != null) {
            models.model().rotate((int) Math.round(deltaX * 2));
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (rotatingPortrait) {
            rotatingPortrait = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_H && present && (noteField == null || !noteField.isFocused())) {
            openSkinHistory();
            return true;
        }
        return super.keyPressed(event);
    }

    private void line(GuiGraphicsExtractor graphics, Component label, int x, int y, int space, int mouseX, int mouseY, int color) {
        graphics.text(font, CollectedDisplayText.fit(font, label, space), x, y, color);
        if (mouseX >= x && mouseX < x + space && mouseY >= y && mouseY < y + font.lineHeight && font.width(label) > space) {
            graphics.setTooltipForNextFrame(font, font.split(label, Math.min(panelWidth, 260)), mouseX, mouseY);
        }
    }

    @Override public void onClose() {
        if (pending()) return;
        if (dirty()) {
            minecraft.setScreenAndShow(new ConfirmScreen(discard -> minecraft.setScreenAndShow(discard ? parent : this),
                    text("detail_discard_title"), text("detail_discard_message"), text("detail_discard"), CommonComponents.GUI_CANCEL));
        } else minecraft.setScreenAndShow(parent);
    }

    @Override public boolean isPauseScreen() { return false; }
    @Override protected void repositionElements() { rebuildWidgets(); }
    @Override public void removed() {
        photoDropRequest++;
        skinsRequest++;
        skinLocationRequest++;
        skinsLoadKey = null;
        linkEvidenceRequest++;
        linkEvidenceKey = null;
        linkEvidenceFailedKey = null;
        linkEvidenceLoading = false;
        linkEvidenceManualRetry = false;
        photoImporting = false;
        if (textures != null) textures.clear();
        models.clear();
    }

    private Path screenshots() { return minecraft.gameDirectory.toPath().resolve("screenshots"); }

    private enum PortraitKind {
        RAW_SKIN("detail_original_skin"), LATEST("detail_latest"), RAW_SKULL("detail_original_skull"),
        SKULL("detail_skull"), STAMP("detail_stamp_portrait");
        final String key;
        PortraitKind(String key) { this.key = key; }
    }

    private record Portrait(PortraitKind kind, CollectedPlayerStore.Preview preview, int size) { }
    private record DetailsDraft(String note, String photo) { }

    /** File names are the only saved reference; the picker never opens the selected file. */
    private final class PhotoPicker extends Screen {
        private static final int LIST_TOP = 44;
        private static final int THUMB_WIDTH = 320, THUMB_HEIGHT = 200;
        private int pickerLeft, pickerWidth, listWidth, previewLeft, previewWidth;
        private PhotoList list;
        private List<String> files = List.of();
        private String previewFile;
        private Identifier previewTexture;
        private int previewImageWidth, previewImageHeight;
        private long previewRequest;
        private boolean loading;
        private boolean failed;
        private boolean previewLoading, previewFailed;
        private long request;

        PhotoPicker() { super(text("detail_photo_title")); }

        private boolean sidePreview() { return pickerWidth - listWidth > 40 && height >= 320; }

        @Override protected void init() {
            pickerWidth = Math.max(1, Math.min(900, width - 32));
            pickerLeft = (width - pickerWidth) / 2;
            boolean split = pickerWidth >= 600 && height >= 320;
            listWidth = split ? (pickerWidth - 22) * 54 / 100 : pickerWidth - 8;
            previewLeft = pickerLeft + listWidth + 14;
            previewWidth = Math.max(1, pickerLeft + pickerWidth - 8 - previewLeft);
            int footer = height - 27;
            double oldScroll = list == null ? 0 : list.scrollAmount();
            list = addRenderableWidget(new PhotoList(listWidth, Math.max(1, footer - 5 - LIST_TOP)));
            list.setX(pickerLeft);
            int backWidth = Math.min(120, Math.max(1, pickerWidth - 24));
            addRenderableWidget(new SettingsButton(pickerLeft + (pickerWidth - backWidth) / 2,
                    footer, backWidth, 20, CommonComponents.GUI_BACK, this::onClose).primary());
            updateList();
            list.setScrollAmount(oldScroll);
            if (sidePreview() && !files.isEmpty()) showPreview(previewFile == null ? files.getFirst() : previewFile);
            else if (!sidePreview()) releasePreview();
            if (files.isEmpty() && !loading && !failed) scan();
        }

        private void scan() {
            loading = true;
            long scan = ++request;
            Path directory = screenshots();
            CompletableFuture.supplyAsync(() -> {
                if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return List.<String>of();
                try (var entries = Files.list(directory)) {
                    return entries.filter(path -> CollectedPlayerStore.screenshotName(path.getFileName().toString()))
                            .filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                            .map(path -> path.getFileName().toString()).sorted(Comparator.reverseOrder()).toList();
                } catch (NoSuchFileException e) { return List.<String>of(); }
                catch (IOException e) { throw new CompletionException(e); }
            }, Util.nonCriticalIoPool()).whenComplete((names, error) -> minecraft.execute(() -> {
                if (request != scan) return;
                loading = false;
                if (error != null) {
                    failed = true;
                    SparkFixClient.LOGGER.warn("Could not list screenshots for collection details", error);
                } else {
                    files = names;
                    updateList();
                    if (sidePreview() && !files.isEmpty()) showPreview(files.getFirst());
                }
            }));
        }

        private void updateList() {
            list.replaceEntries(files.stream().map(PhotoRow::new).toList());
        }

        @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractBackground(graphics, mouseX, mouseY, delta);
            IntegrationSettingsStyle.sheet(graphics, pickerLeft - 8, 4, pickerWidth + 16, height - 8);
            IntegrationSettingsStyle.heading(graphics, font, title, pickerLeft, 12, pickerWidth, IntegrationSettingsStyle.Glyph.TAG);
            if (sidePreview()) {
                int top = LIST_TOP + 5, bottom = height - 40;
                IntegrationSettingsStyle.roundedRect(graphics, previewLeft, top, previewWidth, bottom - top, 8,
                        DETAIL_CARD);
                int imageLeft = previewLeft + 8, imageTop = top + 8;
                int imageMaxWidth = Math.max(1, previewWidth - 16), imageMaxHeight = Math.max(1, bottom - top - 42);
                if (previewTexture != null && previewImageWidth > 0 && previewImageHeight > 0) {
                    float scale = Math.min(imageMaxWidth / (float) previewImageWidth, imageMaxHeight / (float) previewImageHeight);
                    int imageWidth = Math.max(1, Math.round(previewImageWidth * scale));
                    int imageHeight = Math.max(1, Math.round(previewImageHeight * scale));
                    graphics.blit(RenderPipelines.GUI_TEXTURED, previewTexture, imageLeft + (imageMaxWidth - imageWidth) / 2,
                            imageTop + (imageMaxHeight - imageHeight) / 2, 0, 0, imageWidth, imageHeight,
                            previewImageWidth, previewImageHeight, previewImageWidth, previewImageHeight);
                } else if (previewLoading) {
                    graphics.centeredText(font, text("detail_photo_preview_loading"), previewLeft + previewWidth / 2,
                            top + (bottom - top) / 2, IntegrationSettingsStyle.SECONDARY);
                } else if (previewFailed) {
                    graphics.centeredText(font, text("detail_photo_preview_missing"), previewLeft + previewWidth / 2,
                            top + (bottom - top) / 2, IntegrationSettingsStyle.WARNING);
                } else if (files.isEmpty()) {
                    graphics.centeredText(font, text(loading ? "detail_photo_loading" : "detail_photo_empty"),
                            previewLeft + previewWidth / 2, top + (bottom - top) / 2,
                            IntegrationSettingsStyle.SECONDARY);
                }
                if (previewFile != null) graphics.text(font,
                        CollectedDisplayText.fit(font, Component.literal(previewFile), previewWidth - 16),
                        previewLeft + 8, bottom - 20, IntegrationSettingsStyle.MUTED);
            }
        }

        private void showPreview(String filename) {
            if (!CollectedPlayerStore.screenshotName(filename)) return;
            if (Objects.equals(filename, previewFile) && (previewTexture != null || previewLoading || previewFailed)) return;
            previewFile = filename;
            previewFailed = false;
            previewLoading = true;
            previewImageWidth = previewImageHeight = 0;
            if (previewTexture != null) minecraft.getTextureManager().release(previewTexture);
            previewTexture = null;
            long generation = ++previewRequest;
            Path path = screenshots().resolve(filename);
            CompletableFuture.supplyAsync(() -> {
                try { return decodePhotoThumbnail(path, THUMB_WIDTH, THUMB_HEIGHT); }
                catch (IOException failure) { throw new CompletionException(failure); }
            }, Util.nonCriticalIoPool().forName("spark_fix/photo_thumbnail")).whenCompleteAsync((image, error) -> {
                if (generation != previewRequest || minecraft.gui.screen() != this) {
                    if (image != null) image.close();
                    return;
                }
                previewLoading = false;
                if (error != null) {
                    previewFailed = true;
                    SparkFixClient.LOGGER.debug("Could not preview screenshot {}", filename, error);
                    return;
                }
                previewImageWidth = image.getWidth();
                previewImageHeight = image.getHeight();
                try { previewTexture = CollectedPlayerTextures.register(minecraft, "photo_preview", image); }
                catch (RuntimeException | Error failure) {
                    previewFailed = true;
                    SparkFixClient.LOGGER.debug("Could not register screenshot preview {}", filename, failure);
                }
            }, minecraft);
        }

        @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractRenderState(graphics, mouseX, mouseY, delta);
            Component status;
            int statusColor = IntegrationSettingsStyle.SECONDARY;
            if (photoImporting) status = text("detail_photo_importing");
            else if (dropStatus != null && dropStatusError) {
                status = dropStatus;
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                String key = loading ? "detail_photo_loading" : failed ? "detail_photo_failed" : files.isEmpty()
                        ? "detail_photo_empty" : "detail_photo_hint";
                status = text(key);
            }
            line(graphics, status, pickerLeft, 29, pickerWidth, mouseX, mouseY, statusColor);
        }

        @Override public void onFilesDrop(List<Path> droppedFiles) {
            handleDroppedPhotos(droppedFiles, true);
        }

        @Override public void onClose() {
            releasePreview();
            clearDropStatus();
            minecraft.setScreenAndShow(CollectPlayerDetailsScreen.this);
        }
        @Override public boolean isPauseScreen() { return false; }
        @Override protected void repositionElements() { rebuildWidgets(); }
        private void releasePreview() {
            previewRequest++;
            previewLoading = false;
            previewFailed = false;
            previewImageWidth = previewImageHeight = 0;
            if (previewTexture != null) minecraft.getTextureManager().release(previewTexture);
            previewTexture = null;
        }

        @Override public void removed() { request++; loading = false; releasePreview(); }

        private final class PhotoList extends CollectionList<PhotoRow> {
            PhotoList(int width, int height) { super(PhotoPicker.this.minecraft, width, height, LIST_TOP, 35); }
            @Override public int getRowWidth() { return Math.max(1, listWidth - 12); }
            @Override public boolean keyPressed(KeyEvent event) {
                if (event.key() == GLFW.GLFW_KEY_DOWN || event.key() == GLFW.GLFW_KEY_UP) {
                    var rows = children();
                    if (!rows.isEmpty()) {
                        int direction = event.key() == GLFW.GLFW_KEY_DOWN ? 1 : -1;
                        int current = rows.indexOf(getSelected());
                        if (current < 0) current = direction > 0 ? -1 : rows.size();
                        var selected = rows.get(Math.clamp(current + direction, 0, rows.size() - 1));
                        setSelected(selected);
                        setFocused(selected);
                        scrollToEntry(selected);
                        showPreview(selected.filename);
                        return true;
                    }
                }
                return super.keyPressed(event);
            }
        }

        private final class PhotoRow extends ObjectSelectionList.Entry<PhotoRow> {
            private final String filename;
            private final Component label;

            PhotoRow(String filename) { this.filename = filename; this.label = Component.literal(filename); }
            @Override public Component getNarration() { return label; }

            private void choose() { choosePhoto(filename); PhotoPicker.this.onClose(); }

            @Override public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
                if (click.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return false;
                choose();
                return true;
            }

            @Override public boolean keyPressed(KeyEvent event) {
                if (!event.isSelection()) return super.keyPressed(event);
                choose();
                return true;
            }

            @Override public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float delta) {
                if (hovered && sidePreview()) showPreview(filename);
                int x = getContentX(), y = getContentY();
                boolean current = filename.equals(photo);
                boolean preview = filename.equals(previewFile);
                IntegrationSettingsStyle.roundedRect(graphics, x, y, getContentWidth(), getContentHeight(), 6,
                        current || preview ? DETAIL_CARD_SELECTED
                                : hovered ? DETAIL_CARD_HOVER : DETAIL_CARD);
                if (current || preview) graphics.fill(x + 2, y + 4, x + 4, getContentBottom() - 4, IntegrationSettingsStyle.ACCENT);
                int labelX = x + 8, labelWidth = getContentWidth() - 16;
                if (!sidePreview()) {
                    int imageX = x + 6, imageY = y + 4, imageWidth = 42, imageHeight = 27;
                    IntegrationSettingsStyle.roundedRect(graphics, imageX, imageY, imageWidth, imageHeight, 5,
                            IntegrationSettingsStyle.PANEL);
                    Path imagePath = screenshots().resolve(filename);
                    if (!textures.drawPhoto(graphics, imagePath, imageX + 1, imageY + 1, imageWidth - 2, imageHeight - 2)) {
                        graphics.fill(imageX + 3, imageY + 3, imageX + imageWidth - 3, imageY + imageHeight - 3,
                                IntegrationSettingsStyle.DIVIDER);
                        if (textures.photoFailed(imagePath)) {
                            graphics.centeredText(font, Component.literal("!"),
                                    imageX + imageWidth / 2, imageY + imageHeight / 2 - font.lineHeight / 2,
                                    IntegrationSettingsStyle.WARNING);
                        }
                    }
                    labelX = imageX + imageWidth + 7;
                    labelWidth = Math.max(1, x + getContentWidth() - 8 - labelX);
                }
                if (hovered && graphics.containsPointInScissor(mouseX, mouseY)) {
                    line(graphics, label, labelX, y + 11, labelWidth, mouseX, mouseY, IntegrationSettingsStyle.TITLE);
                } else {
                    graphics.text(font, CollectedDisplayText.fit(font, label, labelWidth), labelX, y + 11,
                            IntegrationSettingsStyle.TITLE);
                }
            }
        }
    }

    /** Decode a bounded, non-animated screenshot thumbnail on an IO worker. */
    static NativeImage decodePhotoThumbnail(Path path, int maxWidth, int maxHeight) throws IOException {
        if (path == null || maxWidth <= 0 || maxHeight <= 0
                || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Screenshot missing");
        long size = Files.size(path);
        if (size <= 0 || size > MAX_IMPORT_PNG_BYTES) throw new IOException("Screenshot too large");
        try (ImageInputStream stream = ImageIO.createImageInputStream(path.toFile())) {
            if (stream == null) throw new IOException("Could not open screenshot");
            Iterator<ImageReader> readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("Unsupported screenshot");
            ImageReader reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > MAX_IMPORT_IMAGE_DIMENSION || height > MAX_IMPORT_IMAGE_DIMENSION
                        || (long) width * height > MAX_IMPORT_IMAGE_PIXELS) throw new IOException("Screenshot dimensions exceed safety limit");
                int sample = Math.max(1, Math.max((width + maxWidth - 1) / maxWidth, (height + maxHeight - 1) / maxHeight));
                var params = reader.getDefaultReadParam();
                params.setSourceSubsampling(sample, sample, 0, 0);
                BufferedImage decoded = reader.read(0, params);
                if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) throw new IOException("Corrupt screenshot");
                var image = new NativeImage(decoded.getWidth(), decoded.getHeight(), false);
                try {
                    for (int y = 0; y < decoded.getHeight(); y++) for (int x = 0; x < decoded.getWidth(); x++)
                        image.setPixel(x, y, decoded.getRGB(x, y));
                    return image;
                } catch (RuntimeException | Error failure) {
                    image.close();
                    throw failure;
                }
            } finally { reader.dispose(); }
        }
    }
}
