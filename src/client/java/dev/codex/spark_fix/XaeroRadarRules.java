// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import xaero.hud.category.rule.ExcludeListMode;
import xaero.hud.category.rule.ObjectCategoryExcludeList;
import xaero.hud.category.rule.ObjectCategoryListRule;

import java.util.List;

/** The resolver's view of one radar category. Editors and serializers still see every list. */
public interface XaeroRadarRules {
    interface Entry {
        boolean sparkFix$hasValues();
    }

    List<?> sparkFix$includes();
    List<?> sparkFix$excludes();

    static List<?> active(List<? extends ObjectCategoryListRule<?, ?, ?>> rules, ExcludeListMode mode) {
        // Build both empty and populated views the same way so the resolver's
        // iteration stays monomorphic. A mismatched exclusion mode isn't neutral.
        return rules.stream().filter(rule -> !(rule instanceof Entry entry)
                || entry.sparkFix$hasValues()
                || rule instanceof ObjectCategoryExcludeList<?, ?, ?> excluded && excluded.getExcludeMode() != mode
        ).toList();
    }
}
