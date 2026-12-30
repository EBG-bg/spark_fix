// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.XaeroRadarRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xaero.hud.minimap.radar.category.EntityRadarCategory;

import java.util.List;

@Pseudo
@Mixin(targets = "xaero.hud.minimap.radar.category.EntityRadarCategory", remap = false)
abstract class XaeroRadarCategoryMixin implements XaeroRadarRules {
    @Unique private List<?> sparkFix$includes;
    @Unique private List<?> sparkFix$excludes;

    // Xaero builds new categories when rules change. Never cache an entity or a match.
    @Inject(method = "<init>", at = @At("RETURN"), require = 1, allow = 1)
    private void sparkFix$prepareRules(CallbackInfo ci) {
        var category = (EntityRadarCategory) (Object) this;
        sparkFix$includes = XaeroRadarRules.active(category.getIncludeLists(), category.getExcludeMode());
        sparkFix$excludes = XaeroRadarRules.active(category.getExcludeLists(), category.getExcludeMode());
    }

    @Override public List<?> sparkFix$includes() { return sparkFix$includes; }
    @Override public List<?> sparkFix$excludes() { return sparkFix$excludes; }
}
