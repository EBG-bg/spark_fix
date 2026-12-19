// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

final class SkinFetchException extends IOException {
    private final String code;
    private final long retryAtMillis;
    SkinFetchException(String code, long retryAtMillis) {
        super(code); this.code = code; this.retryAtMillis = retryAtMillis;
    }
    String code() { return code; }
    long retryAtMillis() { return retryAtMillis; }
    static SkinFetchException http(int status, String retryAfter) {
        String code = status == 429 ? "SKIN_RATE_LIMITED" : status == 404 ? "SKIN_NOT_FOUND"
                : status == 401 || status == 403 ? "SKIN_ACCESS_DENIED" : status >= 500 ? "SKIN_HOST_UNAVAILABLE" : "SKIN_HTTP_REJECTED";
        long now = System.currentTimeMillis(), retry = now + 120_000;
        if (retryAfter != null) {
            try { retry = now + Math.min(86400, Math.max(0, Long.parseLong(retryAfter.strip()))) * 1000; }
            catch (NumberFormatException ignored) {
                try { retry = ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli(); }
                catch (DateTimeParseException invalid) { /* Keep the normal retry interval. */ }
            }
        }
        return new SkinFetchException(code, Math.min(now + 86_400_000, Math.max(now + 120_000, retry)));
    }
}
