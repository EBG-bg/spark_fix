// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/** Maps backend operation phases, error codes, skin statuses, and link reasons to localized text. */
final class BackendOperationText {
    private BackendOperationText() { }

    static Component errorText(String errorCode) {
        if (errorCode == null || errorCode.isBlank()) {
            return Component.translatable("config.spark_fix.operation.error.unknown");
        }
        String normalized = errorCode.toLowerCase(Locale.ROOT);
        String key = switch (normalized) {
            case "skin_not_found", "skin_access_denied", "skin_rate_limited", "skin_host_unavailable",
                    "skin_http_rejected", "skin_dns_failed", "skin_timeout", "skin_source_unavailable",
                    "skin_save_failed" -> "config.spark_fix.collect.skin_status.error." + normalized;
            case "archive_preview_stale", "archive_preview_expired", "archive_import_running", "undo_conflict",
                    "archive_too_large", "archive_too_deep", "archive_invalid_path",
                    "diagnostic_export_running", "diagnostic_not_ready", "diagnostic_journal_unreadable",
                    "skin_merge_stale", "player_deleted", "player_missing", "player_stale", "location_stale",
                    "structure_not_explored", "structure_stale", "structure_nothing_to_retry",
                    "structure_retry_conflict", "structure_edit_pending",
                    "wishlist_rule_limit", "wishlist_rule_stale", "collection_metadata_limit", "collection_invalid_catalog",
                    "alias_limit", "alias_invalid",
                    "integrity_report_expired", "integrity_report_stale", "integrity_source_changed",
                    "integrity_not_repairable", "integrity_batch_limit", "integrity_unsafe_file",
                    "integrity_too_large", "integrity_rollback_failed", "integrity_partial",
                    "integrity_repair_running", "network_disabled" -> "config.spark_fix.operation.error." + normalized;
            default -> "config.spark_fix.operation.error.generic";
        };
        return Component.translatable(key);
    }

    static Component skinPhaseText(CollectPlayers.SkinPhase phase) {
        return Component.translatable("config.spark_fix.collect.skin_status.phase."
                + phase.name().toLowerCase(Locale.ROOT));
    }

    static Component linkReasonText(CollectedPlayerStore.LinkReason reason) {
        return Component.translatable("config.spark_fix.collect.link_reason."
                + reason.name().toLowerCase(Locale.ROOT));
    }

    static Component undoKindText(String kind) {
        String normalized = kind == null ? "unknown" : kind.toLowerCase(Locale.ROOT);
        return Component.translatable("config.spark_fix.collect.undo.kind." + normalized);
    }

    static Component conflictKindText(String kind) {
        String normalized = kind == null ? "unknown" : kind.toLowerCase(Locale.ROOT);
        return Component.translatable("config.spark_fix.collect.import.conflict." + normalized);
    }

    static Component wishlistReasonText(CollectionWishlist.Reason reason) {
        return Component.translatable("gui.spark_fix.collect_players.wishlist_reason_"
                + reason.name().toLowerCase(Locale.ROOT));
    }

    static Component headLocationKindText(CollectedHeadLocations.Kind kind) {
        return Component.translatable("gui.spark_fix.collect_players.location_kind_"
                + kind.name().toLowerCase(Locale.ROOT));
    }

    static Component integrityKindText(CollectionIntegrity.Kind kind) {
        return Component.translatable("gui.spark_fix.collect_players.integrity_kind_"
                + kind.name().toLowerCase(Locale.ROOT));
    }

    static Component textureFaultKindText(TextureFaultJournal.Kind kind) {
        return Component.translatable("gui.spark_fix.diagnostics.fault_kind_"
                + kind.name().toLowerCase(Locale.ROOT));
    }

    static Component metricLabel(String key) {
        if (key == null || key.isBlank()) return Component.empty();
        String langKey = "config.spark_fix.diagnostics.performance.metric." + key;
        if (Language.getInstance().has(langKey)) {
            return Component.translatable(langKey).append(Component.literal(" (" + key + ")"));
        }
        return Component.literal(key);
    }
}
