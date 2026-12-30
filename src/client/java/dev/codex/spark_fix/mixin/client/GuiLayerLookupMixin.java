// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.codex.spark_fix.GuiLayerIndex;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.ScreenArea;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

@Mixin(GuiRenderState.class)
abstract class GuiLayerLookupMixin {
    @Unique private GuiLayerIndex sparkFix$layers;
    @Unique private Object sparkFix$top;

    // A stratum's chain only grows upwards. Start from the last layer reached,
    // then follow any new links before vanilla searches back down the chain.
    @ModifyExpressionValue(method = "navigateToAboveHighestElementWithIntersectingBounds(Lnet/minecraft/client/gui/navigation/ScreenRectangle;)V",
            at = @At(value = "INVOKE", target = "Ljava/util/List;getLast()Ljava/lang/Object;"))
    private Object sparkFix$startLayer(Object root) {
        return sparkFix$top == null ? root : sparkFix$top;
    }

    // 26.2 reads Node.up once for the null test and again to advance.
    @Coerce
    @ModifyExpressionValue(method = "navigateToAboveHighestElementWithIntersectingBounds(Lnet/minecraft/client/gui/navigation/ScreenRectangle;)V",
            at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/state/gui/GuiRenderState$Node;up:Lnet/minecraft/client/renderer/state/gui/GuiRenderState$Node;", ordinal = 1))
    private Object sparkFix$rememberLayer(@Coerce Object next) {
        sparkFix$top = next;
        return next;
    }

    @Shadow protected abstract boolean hasIntersection(ScreenRectangle bounds, List<? extends ScreenArea> items);

    @Redirect(method = "navigateToAboveHighestElementWithIntersectingBounds(Lnet/minecraft/client/gui/navigation/ScreenRectangle;)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/state/gui/GuiRenderState;hasIntersection(Lnet/minecraft/client/gui/navigation/ScreenRectangle;Ljava/util/List;)Z"),
            require = 4, allow = 4)
    private boolean sparkFix$checkLayer(GuiRenderState state, ScreenRectangle bounds, List<? extends ScreenArea> items) {
        if (items == null) return false;
        if (items.getClass() != ArrayList.class) return hasIntersection(bounds, items);
        int size = items.size();
        if (size < GuiLayerIndex.MIN_SIZE || !GuiLayerIndex.fits(bounds)) {
            for (int i = 0; i < size; i++) {
                ScreenRectangle other = items.get(i).bounds();
                if (other != null && other.intersects(bounds)) return true;
            }
            return false;
        }
        if (sparkFix$layers == null) sparkFix$layers = new GuiLayerIndex();
        return sparkFix$layers.intersects(bounds, items);
    }

    @Inject(method = {"nextStratum()V", "sortElements(Ljava/util/Comparator;)V"}, at = @At("HEAD"), require = 2, allow = 2)
    private void sparkFix$clearLayers(CallbackInfo ci) {
        sparkFix$top = null;
        if (sparkFix$layers != null) sparkFix$layers.clear();
    }
}
