// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.resources.language.ClientLanguage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.List;
import java.util.Map;

@Mixin(ClientLanguage.class)
abstract class ZoomifyKeyLabelsMixin {
    // Zoomify 2.17.2 includes English key names in zh_cn.json. Fill only those
    // defaults after resource packs have been merged, once per language reload.
    @ModifyArg(method = "loadFrom", at = @At(value = "INVOKE",
            target = "Ljava/util/Map;copyOf(Ljava/util/Map;)Ljava/util/Map;"), index = 0, require = 1)
    private static Map<String, String> sparkFix$translateZoomKeys(Map<String, String> labels,
                                                                @Local(argsOnly = true) List<String> languages) {
        if (languages.isEmpty() || !"zh_cn".equals(languages.getLast())) return labels;
        labels.replace("zoomify.key.zoom", "Zoom (Hold)", "缩放（按住）");
        labels.replace("zoomify.key.zoom_toggle", "Zoom (Toggle)", "缩放（切换）");
        labels.replace("zoomify.key.zoom.secondary", "Secondary Zoom", "辅助缩放");
        labels.replace("zoomify.key.zoom.in", "Scroll Zoom In", "滚轮放大");
        labels.replace("zoomify.key.zoom.out", "Scroll Zoom Out", "滚轮缩小");
        labels.replace("key.category.zoomify.category", "Zoomify", "Zoomify 缩放");
        return labels;
    }
}
