// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import java.io.IOException;

/** Stable, path-free error code for collection actions. */
final class CollectionOperationException extends IOException {
    private final String code;
    CollectionOperationException(String code) { super(code); this.code = code; }
    String code() { return code; }
}
