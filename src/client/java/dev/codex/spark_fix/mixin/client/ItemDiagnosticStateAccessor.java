// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.class)
public interface ItemDiagnosticStateAccessor {
    @Accessor("activeLayerCount") int sparkFix$layerCount();
    @Accessor("layers") ItemStackRenderState.LayerRenderState[] sparkFix$layers();
}
