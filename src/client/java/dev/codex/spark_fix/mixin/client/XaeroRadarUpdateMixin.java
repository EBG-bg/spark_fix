// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.XaeroRadarSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import xaero.hud.category.setting.ObjectCategorySetting;
import xaero.hud.minimap.radar.state.RadarList;

@Pseudo
@Mixin(targets = "xaero.hud.minimap.radar.state.RadarStateUpdater", remap = false)
abstract class XaeroRadarUpdateMixin {
    // Only category settings are shared. Every visibility test, category rule,
    // height comparison and live list size check still runs in Xaero.
    @Redirect(method = "update", at = @At(value = "INVOKE",
            target = "Lxaero/hud/minimap/radar/state/RadarList;getEffective(Lxaero/hud/category/setting/ObjectCategorySetting;)Ljava/lang/Object;"),
            require = 3, allow = 3)
    private Object sparkFix$readRadarSetting(RadarList list, ObjectCategorySetting<?> setting) {
        return (Object) list instanceof XaeroRadarSettings settings
                ? settings.sparkFix$filterSetting(setting) : list.getEffective(setting);
    }
}
