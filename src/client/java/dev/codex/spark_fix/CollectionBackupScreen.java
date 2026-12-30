// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Full archive export, preview-before-import, and retention-based backup cleanup for Collect Players. */
final class CollectionBackupScreen extends ThemedScreen {
    private static final DateTimeFormatter BACKUP_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
            .withZone(ZoneId.systemDefault());
    private static final int[] KEEP_OPTIONS = {3, 5, 10};
    private static final Pattern BEFORE_DIR_PATTERN = Pattern.compile("before-[0-9a-f-]+");
    private static final Pattern BEFORE_ZIP_PATTERN = Pattern.compile("before-import-.+\\.zip", Pattern.CASE_INSENSITIVE);
    private static final Pattern MANUAL_ZIP_PATTERN = Pattern.compile("collection-backup-.+\\.zip", Pattern.CASE_INSENSITIVE);

    private final Screen parent;
    private final Runnable onImportedRefresh;
    private final CollectPlayers collector = CollectPlayers.get();
    private EditBox archivePathField;
    private Button exportBtn, keepBtn, pruneBtn, previewBtn, confirmImportBtn, discardBtn, integrityBtn;
    private int keepIndex;
    private boolean pruning;
    private CollectionArchiveTransfer.PreviewRequest previewRequest;
    private CollectionArchiveTransfer.ImportPreview currentPreview;
    private List<Path> discoveredArchives = List.of();
    private final List<Button> archivePickButtons = new ArrayList<>();
    private Component status = Component.empty();
    private String section;
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private int panelLeft, panelWidth;

    CollectionBackupScreen(Screen parent, Runnable onImportedRefresh) {
        super(Component.translatable("config.spark_fix.collect.backup.title"), parent);
        this.parent = parent;
        this.onImportedRefresh = onImportedRefresh;
    }

    @Override
    protected void init() {
        clearWidgets();
        archivePickButtons.clear();
        panelWidth = Math.min(520, Math.max(240, width - 28));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);

        String fullSection = Component.translatable("config.spark_fix.collect.import.section").getString();
        section = font.width(fullSection) <= contentWidth ? fullSection
                : IntegrationSettingsStyle.fit(font, Component.translatable("config.spark_fix.collect.import.section_short").getString(), contentWidth);
        int topBtnGap = 4;
        int exportWidth = Math.max(1, contentWidth / 2 - topBtnGap);
        int keepWidth = Math.max(1, (contentWidth - exportWidth - topBtnGap * 2) / 2);
        int pruneWidth = Math.max(1, contentWidth - exportWidth - keepWidth - topBtnGap * 2);
        exportBtn = addRenderableWidget(new SettingsButton(left, 38, exportWidth, 20,
                Component.translatable("config.spark_fix.collect.backup.export_short"), this::exportArchive));
        keepBtn = addRenderableWidget(new SettingsButton(left + exportWidth + topBtnGap, 38, keepWidth, 20,
                keepLabel(), this::cycleKeepCount));
        pruneBtn = addRenderableWidget(new SettingsButton(left + exportWidth + topBtnGap * 2 + keepWidth, 38, pruneWidth, 20,
                Component.translatable("config.spark_fix.collect.backup.prune"), this::preparePrune));

        String previousPath = archivePathField == null ? "" : archivePathField.getValue();
        archivePathField = addRenderableWidget(new SettingsSearchBox(font, left, 76, contentWidth, 20,
                Component.translatable("config.spark_fix.collect.import.path_label"),
                Component.translatable("config.spark_fix.collect.import.path_hint")));
        archivePathField.setMaxLength(32767);
        archivePathField.setValue(previousPath);

        int half = Math.max(1, (contentWidth - 6) / 2);
        previewBtn = addRenderableWidget(new SettingsButton(left, 102, half, 20,
                Component.translatable("config.spark_fix.collect.import.preview"), this::previewImport));
        confirmImportBtn = addRenderableWidget(new SettingsButton(left + half + 6, 102, contentWidth - half - 6, 20,
                Component.translatable("config.spark_fix.collect.import.confirm"), this::confirmImport));

        int footerY = height - 30;
        int fGap = 6;
        int fCol = Math.max(1, (contentWidth - fGap * 2) / 3);
        Component discard = Component.translatable("config.spark_fix.collect.import.discard");
        discardBtn = addRenderableWidget(new SettingsButton(left, footerY, fCol, 20,
                font.width(discard) <= fCol - 10 ? discard : Component.translatable("config.spark_fix.collect.import.discard_short"),
                this::discardAndRefresh));
        integrityBtn = addRenderableWidget(new SettingsButton(left + fCol + fGap, footerY, fCol, 20,
                CollectPlayersScreen.text("integrity_open"), () -> {
            var target = collector.target();
            if (target != null) minecraft.setScreenAndShow(new CollectionIntegrityScreen(this, target.key()));
        }));
        addRenderableWidget(new SettingsButton(left + (fCol + fGap) * 2, footerY, contentWidth - (fCol + fGap) * 2, 20,
                CommonComponents.GUI_BACK, this::onClose).primary());

        scanArchives();
        archivePathField.setResponder(value -> {
            if (previewRequest != null) {
                releasePreview();
                status = Component.empty();
            }
            updateActionStates();
        });
        updateActionStates();
    }

    private Path backupDir() {
        return FabricLoader.getInstance().getConfigDir().resolve("spark_fix").resolve("collection-backups");
    }

    private void scanArchives() {
        for (Button b : archivePickButtons) removeWidget(b);
        archivePickButtons.clear();
        Path dir = backupDir();
        if (Files.isDirectory(dir)) {
            try (Stream<Path> stream = Files.list(dir)) {
                discoveredArchives = stream
                        .filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip"))
                        .sorted(Comparator.comparing(Path::toString).reversed())
                        .limit(4)
                        .toList();
            } catch (IOException failure) {
                SparkFixClient.LOGGER.warn("Could not list collection backups in {}", dir, failure);
                discoveredArchives = List.of();
            }
        } else {
            discoveredArchives = List.of();
        }
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);
        int y = 134;
        for (Path archive : discoveredArchives) {
            if (y + 20 > height - 96) break;
            String name = archive.getFileName().toString();
            archivePickButtons.add(addRenderableWidget(new SettingsButton(left, y, contentWidth, 18,
                    Component.literal(name), () -> {
                        archivePathField.setValue(archive.toAbsolutePath().toString());
                        previewImport();
                    })));
            y += 20;
        }
        if (archivePathField.getValue().isBlank() && !discoveredArchives.isEmpty()) {
            archivePathField.setValue(discoveredArchives.getFirst().toAbsolutePath().toString());
        }
    }

    private void exportArchive() {
        if (BackendOperations.state("collection.export").loading()) return;
        Path dir = backupDir();
        String base = "collection-backup-" + BACKUP_TIME.format(Instant.now());
        Path target = dir.resolve(base + ".zip");
        int suffix = 1;
        while (Files.exists(target)) {
            target = dir.resolve(base + "-" + (suffix++) + ".zip");
        }
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        updateActionStates();
        collector.exportCollection(target).whenComplete((exported, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            if (error != null) {
                status = Component.translatable("config.spark_fix.collect.backup.export_failed",
                        BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                String fileName = exported.file().getFileName() != null
                        ? exported.file().getFileName().toString() : "backup.zip";
                status = Component.translatable("config.spark_fix.collect.backup.export_ok",
                        fileName, exported.files(), formatBytes(exported.bytes()), exported.missingPhotos().size());
                statusColor = IntegrationSettingsStyle.SUCCESS;
                scanArchives();
            }
            updateActionStates();
        }));
    }

    private void previewImport() {
        if (pruning || BackendOperations.state("collection.import").loading()) return;
        releasePreview();
        Path archive;
        try {
            archive = CollectionArchiveTransfer.PreviewRequest.parsePath(archivePathField.getValue());
        } catch (InvalidPathException invalid) {
            status = Component.translatable("config.spark_fix.collect.import.invalid_path");
            statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            updateActionStates();
            return;
        }
        var request = new CollectionArchiveTransfer.PreviewRequest(archive);
        previewRequest = request;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        updateActionStates();
        collector.previewImport(request).whenComplete((preview, error) -> minecraft.execute(() -> {
            if (request != previewRequest) return;
            if (minecraft.gui.screen() != this) { releasePreview(); return; }
            if (error != null) {
                previewRequest = null;
                status = Component.translatable("config.spark_fix.collect.import.preview_failed",
                        BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else if (!request.matches(preview, archivePathField.getValue())) {
                releasePreview();
                status = Component.empty();
            } else {
                currentPreview = preview;
                status = Component.translatable("config.spark_fix.collect.import.preview_ready",
                        preview.files(), formatBytes(preview.bytes()),
                        preview.conflicts().size(), preview.missingPhotos().size());
                statusColor = preview.conflicts().isEmpty()
                        ? IntegrationSettingsStyle.SUCCESS : IntegrationSettingsStyle.WARNING;
            }
            updateActionStates();
        }));
    }

    private void confirmImport() {
        if (previewRequest == null || !previewRequest.matches(currentPreview, archivePathField.getValue())
                || BackendOperations.state("collection.import").loading()) return;
        String token = currentPreview.token();
        // The disk queue owns this workspace from confirmation through commit or rollback.
        previewRequest = null;
        currentPreview = null;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        var operation = collector.importCollection(minecraft, token);
        updateActionStates();
        operation.whenComplete((imported, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            if (error != null) {
                String code = BackendOperations.errorCode(error);
                status = Component.translatable("config.spark_fix.collect.import.failed",
                        BackendOperationText.errorText(code));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                String backupName = imported.backup() != null && imported.backup().getFileName() != null
                        ? imported.backup().getFileName().toString() : "";
                status = Component.translatable("config.spark_fix.collect.import.success",
                        imported.files(), imported.conflicts().size(), backupName);
                statusColor = IntegrationSettingsStyle.SUCCESS;
                if (onImportedRefresh != null) onImportedRefresh.run();
                scanArchives();
            }
            updateActionStates();
        }));
    }

    private CompletableFuture<Void> releasePreview() {
        var request = previewRequest;
        previewRequest = null;
        currentPreview = null;
        if (request == null) return CompletableFuture.completedFuture(null);
        return collector.discardImportPreview(request).whenComplete((ignored, error) -> {
            if (error != null) SparkFixClient.LOGGER.warn("Could not release collection import preview", error);
        });
    }

    private void discardAndRefresh() {
        releasePreview().whenComplete((ignored, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this || previewRequest != null) return;
            status = error == null ? Component.translatable("config.spark_fix.collect.import.discarded")
                    : Component.translatable("config.spark_fix.collect.import.discard_failed");
            statusColor = error == null ? IntegrationSettingsStyle.SECONDARY : IntegrationSettingsStyle.CONTROL_ERROR;
            updateActionStates();
        }));
        updateActionStates();
    }

    @Override
    public void onFilesDrop(List<Path> paths) {
        if (paths == null || paths.isEmpty() || pruning || BackendOperations.state("collection.import").loading()) return;
        for (Path p : paths) {
            if (p.getFileName() != null && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                archivePathField.setValue(p.toAbsolutePath().toString());
                previewImport();
                return;
            }
        }
    }

    @Override public void tick() {
        super.tick();
        updateActionStates();
    }

    private void updateActionStates() {
        boolean importing = BackendOperations.state("collection.import").loading();
        boolean busy = pruning || BackendOperations.state("collection.export").loading()
                || previewRequest != null && currentPreview == null || importing;
        archivePathField.setEditable(!pruning && !importing);
        for (Button b : archivePickButtons) b.active = !pruning && !importing;
        exportBtn.active = !busy;
        if (keepBtn != null) keepBtn.active = !busy;
        if (pruneBtn != null) pruneBtn.active = !busy && currentPreview == null;
        previewBtn.active = !busy && !archivePathField.getValue().isBlank();
        confirmImportBtn.active = !busy && previewRequest != null && currentPreview != null;
        discardBtn.active = previewRequest != null;
        if (integrityBtn != null) integrityBtn.active = !busy && collector.target() != null;
    }

    private int keepLimit() {
        return KEEP_OPTIONS[keepIndex];
    }

    private Component keepLabel() {
        return Component.translatable("config.spark_fix.collect.backup.keep", keepLimit());
    }

    private void cycleKeepCount() {
        keepIndex = (keepIndex + 1) % KEEP_OPTIONS.length;
        if (keepBtn != null) keepBtn.setMessage(keepLabel());
    }

    private record PruneCandidate(Path path, boolean directory, long bytes, long modifiedMillis) { }

    private record PrunePlan(boolean recoveryProtected, List<PruneCandidate> targets, long totalBytes) { }

    private void preparePrune() {
        if (pruning || currentPreview != null) return;
        pruning = true;
        int limit = keepLimit();
        Path dir = backupDir();
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        updateActionStates();
        CompletableFuture.supplyAsync(() -> scanPrunePlan(dir, limit), Util.ioPool())
                .whenComplete((plan, error) -> minecraft.execute(() -> {
                    pruning = false;
                    if (minecraft.gui.screen() != this) return;
                    if (error != null) {
                        status = Component.translatable("config.spark_fix.collect.backup.prune_failed",
                                BackendOperationText.errorText(BackendOperations.errorCode(error)));
                        statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                        updateActionStates();
                        return;
                    }
                    if (plan.recoveryProtected()) {
                        status = Component.translatable("config.spark_fix.collect.backup.prune_blocked_recovery");
                        statusColor = IntegrationSettingsStyle.WARNING;
                        updateActionStates();
                        return;
                    }
                    if (plan.targets().isEmpty()) {
                        status = Component.translatable("config.spark_fix.collect.backup.prune_none", limit);
                        statusColor = IntegrationSettingsStyle.SECONDARY;
                        updateActionStates();
                        return;
                    }
                    minecraft.setScreenAndShow(new ConfirmScreen(confirmed -> {
                        minecraft.setScreenAndShow(this);
                        if (confirmed) executePrune(dir, limit, plan);
                        else updateActionStates();
                    }, Component.translatable("config.spark_fix.collect.backup.prune_confirm_title"),
                            Component.translatable("config.spark_fix.collect.backup.prune_confirm_body",
                                    limit, plan.targets().size(), formatBytes(plan.totalBytes()))));
                }));
    }

    private void executePrune(Path dir, int limit, PrunePlan plan) {
        if (pruning || currentPreview != null) return;
        pruning = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        updateActionStates();
        CompletableFuture.supplyAsync(() -> deletePruneTargets(dir, plan), Util.ioPool())
                .whenComplete((deletedCount, error) -> minecraft.execute(() -> {
                    pruning = false;
                    if (minecraft.gui.screen() != this) return;
                    if (error != null) {
                        status = Component.translatable("config.spark_fix.collect.backup.prune_failed",
                                BackendOperationText.errorText(BackendOperations.errorCode(error)));
                        statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                    } else if (deletedCount < 0) {
                        status = Component.translatable("config.spark_fix.collect.backup.prune_blocked_recovery");
                        statusColor = IntegrationSettingsStyle.WARNING;
                    } else {
                        status = Component.translatable("config.spark_fix.collect.backup.prune_done",
                                deletedCount, limit, formatBytes(plan.totalBytes()));
                        statusColor = IntegrationSettingsStyle.SUCCESS;
                        scanArchives();
                    }
                    updateActionStates();
                }));
    }

    private static boolean recoveryMarkerExists(Path backupDir) {
        return Files.exists(backupDir.resolveSibling("collection-import-recovery.json"), LinkOption.NOFOLLOW_LINKS);
    }

    private static PrunePlan scanPrunePlan(Path dir, int keepLimit) {
        if (recoveryMarkerExists(dir)) return new PrunePlan(true, List.of(), 0);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) return new PrunePlan(false, List.of(), 0);
        List<PruneCandidate> manualZips = new ArrayList<>();
        List<PruneCandidate> autoZips = new ArrayList<>();
        List<PruneCandidate> beforeDirs = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path entry : stream.toList()) {
                if (Files.isSymbolicLink(entry)) continue;
                String name = entry.getFileName().toString();
                if (name.startsWith("work-")) continue;
                if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    long modified = Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toMillis();
                    long size = Files.size(entry);
                    if (MANUAL_ZIP_PATTERN.matcher(name).matches()) {
                        manualZips.add(new PruneCandidate(entry, false, size, modified));
                    } else if (BEFORE_ZIP_PATTERN.matcher(name).matches()) {
                        autoZips.add(new PruneCandidate(entry, false, size, modified));
                    }
                } else if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)
                        && BEFORE_DIR_PATTERN.matcher(name).matches()) {
                    long modified = Files.getLastModifiedTime(entry, LinkOption.NOFOLLOW_LINKS).toMillis();
                    long size = directorySize(entry);
                    beforeDirs.add(new PruneCandidate(entry, true, size, modified));
                }
            }
        } catch (IOException failure) {
            throw new java.util.concurrent.CompletionException(failure);
        }
        List<PruneCandidate> targets = new ArrayList<>();
        collectOverflow(manualZips, keepLimit, targets);
        collectOverflow(autoZips, keepLimit, targets);
        collectOverflow(beforeDirs, keepLimit, targets);
        long bytes = targets.stream().mapToLong(PruneCandidate::bytes).sum();
        return new PrunePlan(false, List.copyOf(targets), bytes);
    }

    private static void collectOverflow(List<PruneCandidate> list, int keepLimit, List<PruneCandidate> out) {
        if (list.size() <= keepLimit) return;
        list.sort(Comparator.comparingLong(PruneCandidate::modifiedMillis).reversed());
        out.addAll(list.subList(keepLimit, list.size()));
    }

    private static long directorySize(Path root) throws IOException {
        final long[] total = {0L};
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return Files.isSymbolicLink(dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (!Files.isSymbolicLink(file)) total[0] += attrs.size();
                return FileVisitResult.CONTINUE;
            }
        });
        return total[0];
    }

    private static int deletePruneTargets(Path dir, PrunePlan plan) {
        if (recoveryMarkerExists(dir)) return -1;
        int deleted = 0;
        Path normalizedBase = dir.toAbsolutePath().normalize();
        for (PruneCandidate candidate : plan.targets()) {
            Path target = candidate.path().toAbsolutePath().normalize();
            if (!target.startsWith(normalizedBase) || target.equals(normalizedBase) || Files.isSymbolicLink(target)) {
                continue;
            }
            try {
                if (candidate.directory()) {
                    CollectionFiles.removeWorkspace(target, normalizedBase);
                    deleted++;
                } else if (Files.deleteIfExists(target)) {
                    deleted++;
                }
            } catch (IOException failure) {
                throw new java.util.concurrent.CompletionException(failure);
            }
        }
        return deleted;
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.2f MiB", bytes / (1024.0 * 1024.0));
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 8, panelWidth, height - 16);
        IntegrationSettingsStyle.heading(graphics, font, title, panelLeft + 14, 18, panelWidth - 28, IntegrationSettingsStyle.Glyph.FOLDER);
        graphics.text(font, section,
                panelLeft + 14, 64, IntegrationSettingsStyle.SECONDARY, false);
        int previewY = height - 88;
        if (!status.getString().isEmpty()) {
            graphics.textWithWordWrap(font, status, panelLeft + 14, previewY,
                    Math.max(1, panelWidth - 28), statusColor);
        }
        if (currentPreview != null && !currentPreview.conflicts().isEmpty()) {
            var first = currentPreview.conflicts().getFirst();
            Component conflictLine = Component.translatable("config.spark_fix.collect.import.conflict_sample",
                    BackendOperationText.conflictKindText(first.kind()), first.identity(), first.resolution());
            graphics.text(font, CollectedDisplayText.fit(font, conflictLine, panelWidth - 28),
                    panelLeft + 14, previewY + 24, IntegrationSettingsStyle.WARNING, false);
        }
    }

    @Override
    public void removed() {
        if (previewRequest != null) {
            releasePreview();
            status = Component.empty();
        }
        super.removed();
    }

    @Override
    public void onClose() {
        minecraft.setScreenAndShow(parent);
    }
}
