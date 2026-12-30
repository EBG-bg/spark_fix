// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.XaeroRadarSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xaero.hud.category.setting.ObjectCategorySetting;
import xaero.hud.minimap.radar.category.setting.EntityRadarCategorySettings;

@Pseudo
@Mixin(targets = "xaero.hud.minimap.radar.state.RadarList", remap = false)
abstract class XaeroRadarListMixin implements XaeroRadarSettings {
    @Shadow public abstract <T> T getEffective(ObjectCategorySetting<T> setting);

    @Unique private Boolean sparkFix$displayed;
    @Unique private Double sparkFix$heightLimit;
    @Unique private Double sparkFix$entityLimit;

    // Xaero clears each list before scanning entities, including after a profile
    // or server-category change. Keep the renderer's normal getEffective intact.
    @Inject(method = "clearEntities()V", at = @At("HEAD"), require = 1, allow = 1)
    private void sparkFix$resetRadarSettings(CallbackInfo ci) {
        sparkFix$displayed = null;
        sparkFix$heightLimit = null;
        sparkFix$entityLimit = null;
    }

    @Override
    public Object sparkFix$filterSetting(ObjectCategorySetting<?> setting) {
        if (setting == EntityRadarCategorySettings.DISPLAYED) {
            if (sparkFix$displayed == null) sparkFix$displayed = getEffective(EntityRadarCategorySettings.DISPLAYED);
            return sparkFix$displayed;
        }
        if (setting == EntityRadarCategorySettings.HEIGHT_LIMIT) {
            if (sparkFix$heightLimit == null) sparkFix$heightLimit = getEffective(EntityRadarCategorySettings.HEIGHT_LIMIT);
            return sparkFix$heightLimit;
        }
        if (setting == EntityRadarCategorySettings.ENTITY_NUMBER) {
            if (sparkFix$entityLimit == null) sparkFix$entityLimit = getEffective(EntityRadarCategorySettings.ENTITY_NUMBER);
            return sparkFix$entityLimit;
        }
        return getEffective(setting);
    }
}
