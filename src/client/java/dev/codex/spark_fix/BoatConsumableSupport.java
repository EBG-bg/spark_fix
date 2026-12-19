// SPDX-License-Identifier: CC0-1.0

package dev.codex.spark_fix;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;

public final class BoatConsumableSupport {
    private BoatConsumableSupport() {
    }

    public static boolean canStartUsingItem(LocalPlayer player) {
        return player.getVehicle() instanceof AbstractBoat;
    }

    /**
     * Lets the held item handle the click after a failed block interaction
     * while the normal use path is unblocked for a boat rider.
     */
    public static boolean shouldPassFailedBlockUse(
            LocalPlayer player,
            InteractionResult result
    ) {
        return result instanceof InteractionResult.Fail
                && player.getVehicle() instanceof AbstractBoat;
    }

    public static boolean shouldShowUseAnimation(LocalPlayer player) {
        return player.getVehicle() instanceof AbstractBoat
                && (player.isUsingItem() || player.swinging);
    }
}
