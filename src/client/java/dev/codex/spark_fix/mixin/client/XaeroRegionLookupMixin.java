// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import xaero.map.region.LeveledRegion;
import xaero.map.region.LeveledRegionManager;
import xaero.map.region.MapRegion;

@Pseudo
@Mixin(targets = "xaero.map.region.LeveledRegionManager", remap = false)
abstract class XaeroRegionLookupMixin {
    // Each manager belongs to one layer in one dimension. Only the render thread
    // uses the slots. Writers detach the array so an in-flight miss cannot republish it.
    @Unique private volatile MapRegion[] sparkFix$nearbyRegions;

    @Redirect(method = "getLeaf(II)Lxaero/map/region/MapRegion;", at = @At(value = "INVOKE",
            target = "Lxaero/map/region/LeveledRegionManager;get(III)Lxaero/map/region/LeveledRegion;"),
            require = 1, allow = 1)
    private LeveledRegion<?> sparkFix$findNearbyRegion(LeveledRegionManager manager, int x, int z, int level) {
        if (!RenderSystem.isOnRenderThread()) return manager.get(x, z, level);
        MapRegion[] nearby = sparkFix$nearbyRegions;
        if (nearby == null) sparkFix$nearbyRegions = nearby = new MapRegion[16];
        int slot = (x & 3) | ((z & 3) << 2);
        MapRegion region = nearby[slot];
        if (region != null && region.getRegionX() == x && region.getRegionZ() == z) return region;
        region = (MapRegion) manager.get(x, z, level);
        if (region != null) nearby[slot] = region;
        return region;
    }

    @Inject(method = "putLeaf(IILxaero/map/region/MapRegion;)V", at = @At("RETURN"), require = 1)
    private void sparkFix$regionStored(CallbackInfo ci) {
        sparkFix$nearbyRegions = null;
    }

    @Inject(method = "remove(III)Z", at = @At("RETURN"), require = 1)
    private void sparkFix$regionRemoved(CallbackInfoReturnable<Boolean> cir) {
        sparkFix$nearbyRegions = null;
    }
}
