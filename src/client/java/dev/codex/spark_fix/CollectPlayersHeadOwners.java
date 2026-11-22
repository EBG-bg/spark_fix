package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Util;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SkullBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.UUID;


/** Read ownership metadata already received by the client; never infer an owner from item text or pixels. */
final class CollectPlayersHeadOwners {
    private CollectPlayersHeadOwners() { }

    record Owner(UUID uuid, String name) { }

    @FunctionalInterface interface Observer { void accept(Owner owner, ResolvableProfile profile, boolean inContainer); }

    static void scan(Minecraft client, Observer accept) {
        if (client.player == null || client.level == null) return;
        var inventory = client.player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) inspect(inventory.getItem(i), false, accept);
        if (client.gui.screen() instanceof AbstractContainerScreen<?> screen && screen.getMenu() == client.player.containerMenu
                && screen.getMenu() != client.player.inventoryMenu) {
            for (var slot : screen.getMenu().slots) if (slot.container != inventory) {
                // Recipe/merchant output is only a preview, not a head in storage.
                boolean stored = !(slot instanceof net.minecraft.world.inventory.ResultSlot)
                        && !(slot instanceof net.minecraft.world.inventory.MerchantResultSlot)
                        && !(slot.container instanceof net.minecraft.world.inventory.ResultContainer);
                inspect(slot.getItem(), stored, accept);
            }
            inspect(screen.getMenu().getCarried(), false, accept);
        }
        if (client.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                && client.level.getBlockEntity(hit.getBlockPos()) instanceof SkullBlockEntity skull) {
            var state = skull.getBlockState();
            if (state.is(Blocks.PLAYER_HEAD) || state.is(Blocks.PLAYER_WALL_HEAD)) inspect(skull.getOwnerProfile(), false, accept);
        }
    }

    private static void inspect(ItemStack stack, boolean stored, Observer accept) {
        if (stack.is(Items.PLAYER_HEAD)) inspect(stack.get(DataComponents.PROFILE), stored, accept);
        var contents = stack.get(DataComponents.CONTAINER);
        if (contents != null) for (var nested : contents.nonEmptyItems()) {
            if (nested.is(Items.PLAYER_HEAD)) inspect(nested.get(DataComponents.PROFILE), false, accept);
        }
    }

    private static void inspect(ResolvableProfile profile, boolean stored, Observer accept) {
        if (profile == null) return;
        var partial = profile.partialProfile();
        var owner = owner(profile, partial.id(), profile.name().orElse(""), partial.properties().isEmpty());
        if (owner != null) accept.accept(owner, profile, stored);
    }

    private static Owner owner(ResolvableProfile profile, UUID id, String name, boolean noProperties) {
        // Minecraft fills in this offline UUID for unresolved names. Require TAB to confirm it.
        if (Util.NIL_UUID.equals(id) || (!name.isBlank() && UUIDUtil.createOfflinePlayerUUID(name).equals(id))) id = null;
        if (name.length() > 128 || name.codePoints().anyMatch(Character::isISOControl)) return null;
        name = name.strip();
        // Shops often assign decorative textures a random UUID with no account name.
        if (name.isEmpty() && (id == null || !noProperties || !PlayerSkin.Patch.EMPTY.equals(profile.skinPatch()))) return null;
        return new Owner(id, name);
    }
}
