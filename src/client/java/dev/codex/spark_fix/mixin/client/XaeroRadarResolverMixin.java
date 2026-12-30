// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.XaeroRadarRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import xaero.hud.category.FilterObjectCategory;

import java.util.List;

@Pseudo
@Mixin(targets = "xaero.hud.category.rule.resolver.ObjectCategoryRuleResolver", remap = false)
abstract class XaeroRadarResolverMixin {
    @Redirect(method = "followsRules", at = @At(value = "INVOKE",
            target = "Lxaero/hud/category/FilterObjectCategory;getIncludeLists()Ljava/util/List;"),
            require = 1, allow = 1)
    private List<?> sparkFix$activeIncludes(FilterObjectCategory<?, ?, ?, ?> category) {
        return category instanceof XaeroRadarRules rules ? rules.sparkFix$includes() : category.getIncludeLists();
    }

    @Redirect(method = "followsRules", at = @At(value = "INVOKE",
            target = "Lxaero/hud/category/FilterObjectCategory;getExcludeLists()Ljava/util/List;"),
            require = 1, allow = 1)
    private List<?> sparkFix$activeExcludes(FilterObjectCategory<?, ?, ?, ?> category) {
        return category instanceof XaeroRadarRules rules ? rules.sparkFix$excludes() : category.getExcludeLists();
    }
}
