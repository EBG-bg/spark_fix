// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.XaeroRadarRules;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

import java.util.Set;

@Pseudo
@Mixin(targets = "xaero.hud.category.rule.ObjectCategoryListRule", remap = false)
abstract class XaeroRadarRuleMixin implements XaeroRadarRules.Entry {
    @Shadow @Final private Set<?> set;

    @Override
    public boolean sparkFix$hasValues() {
        // The resolved set includes inherited values that aren't in the editable text.
        return !set.isEmpty();
    }
}
