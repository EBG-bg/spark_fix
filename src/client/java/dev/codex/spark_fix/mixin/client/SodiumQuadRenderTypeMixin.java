// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import dev.codex.spark_fix.SodiumQuadRenderTypeHit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Map;

@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.model.MutableQuadViewImpl", remap = false)
abstract class SodiumQuadRenderTypeMixin {
    // Sodium 0.9.2 builds its default quad in <clinit> by calling this setter
    // with ItemRenderType.DEFAULT. Class initialization publishes the one hit.
    @Unique private static SodiumQuadRenderTypeHit sparkFix$blockSheet;

    @Redirect(method = "setItemRenderType(Lnet/minecraft/client/renderer/rendertype/RenderType;)"
            + "Lnet/caffeinemc/mods/sodium/client/render/model/MutableQuadViewImpl;",
            at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"),
            require = 1, allow = 1)
    private static Object sparkFix$itemRenderType(Map<?, ?> types, Object key) {
        var hit = sparkFix$blockSheet;
        if (hit != null) {
            return hit.source() == types && hit.key() == key ? hit.value() : types.get(key);
        }

        Object value = types.get(key);
        if (value != null) sparkFix$blockSheet = new SodiumQuadRenderTypeHit(types, key, value);
        return value;
    }
}
