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
            case "archive_preview_stale", "archive_preview_expired", "undo_conflict",
                    "diagnostic_export_running" -> "config.spark_fix.operation.error." + normalized;
            default -> "config.spark_fix.operation.error.generic";
        };
        return key.endsWith(".generic")
                ? Component.translatable(key)
                : Component.translatable(key);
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

    static Component metricLabel(String key) {
        if (key == null || key.isBlank()) return Component.empty();
        String langKey = "config.spark_fix.diagnostics.performance.metric." + key;
        if (Language.getInstance().has(langKey)) {
            return Component.translatable(langKey).append(Component.literal(" (" + key + ")"));
        }
        return Component.literal(key);
    }
}
