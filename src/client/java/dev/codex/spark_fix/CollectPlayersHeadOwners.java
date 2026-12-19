// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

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

import java.util.*;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.inventory.AbstractContainerMenu;
import static dev.codex.spark_fix.CollectedHeadLocations.*;


/** Read ownership metadata already received by the client; never infer an owner from item text or pixels. */
final class CollectPlayersHeadOwners {
    private CollectPlayersHeadOwners() { }

    record Owner(UUID uuid, String name) { }

    @FunctionalInterface interface Observer { void accept(Owner owner, ResolvableProfile profile, boolean inContainer); }

    record Found(Owner owner, ResolvableProfile profile, boolean owned, Place place) { }
    record Scan(List<Found> heads, Set<String> scopes) { }
    private record Attempt(Object level, BlockPos pos, long at, AbstractContainerMenu previous) { }
    private static Attempt attempt;
    private static AbstractContainerMenu boundMenu;
    private static Place menuPlace;
    private static final LinkedHashSet<String> observedBlocks = new LinkedHashSet<>();
    private static final class Budget {
        int remaining = 4096;
        final Set<String> incomplete = new HashSet<>();

        // Even an irrelevant slot consumes its original scan budget. Avoid building
        // a Place and a formatted path unless this stack can contribute a sighting.
        boolean inspectable(ItemStack stack, String scope) {
            if (--remaining < 0) {
                incomplete.add(scope);
                return false;
            }
            return !stack.isEmpty() && (stack.is(Items.PLAYER_HEAD) || stack.has(DataComponents.CONTAINER));
        }
    }

    static void register() {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
            var client = Minecraft.getInstance();
            if (player == client.player && level == client.level) {
                var entity = level.getBlockEntity(hit.getBlockPos());
                attempt = entity instanceof net.minecraft.world.Container
                        || entity instanceof net.minecraft.world.level.block.entity.EnderChestBlockEntity
                        ? new Attempt(level, hit.getBlockPos().immutable(), System.nanoTime(), player.containerMenu) : null;
            }
            return InteractionResult.PASS;
        });
    }

    static void reset() { attempt = null; boundMenu = null; menuPlace = null; observedBlocks.clear(); }

    static void scan(Minecraft client, Observer accept) {
        for (var head : scanDetailed(client).heads()) accept.accept(head.owner(), head.profile(), head.owned()
                && (head.place().kind() == Kind.CONTAINER || head.place().kind() == Kind.UNKNOWN_CONTAINER));
    }

    static Scan scanDetailed(Minecraft client) {
        if (client.player == null || client.level == null) return new Scan(List.of(), Set.of());
        var found = new ArrayList<Found>(); var scopes = new LinkedHashSet<String>();
        var budget = new Budget();
        String dimension = client.level.dimension().identifier().toString();
        String ownScope = "inventory:" + client.player.getUUID();
        scopes.add(ownScope);
        var inventory = client.player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (budget.inspectable(stack, ownScope)) inspect(stack, true,
                    new Place(ownScope, Kind.INVENTORY, dimension, null, null, null, "", Integer.toString(i),
                            stack.getCount(), false), 0, budget, found);
        }
        if (client.gui.screen() instanceof AbstractContainerScreen<?> screen && screen.getMenu() == client.player.containerMenu
                && screen.getMenu() != client.player.inventoryMenu) {
            if (boundMenu != screen.getMenu()) {
                boundMenu = screen.getMenu();
                boolean hint = attempt != null && attempt.level() == client.level && attempt.previous() != boundMenu
                        && System.nanoTime() - attempt.at() < 3_000_000_000L
                        && (boundMenu instanceof net.minecraft.world.inventory.ChestMenu
                        || boundMenu instanceof net.minecraft.world.inventory.ShulkerBoxMenu
                        || boundMenu instanceof net.minecraft.world.inventory.HopperMenu
                        || boundMenu instanceof net.minecraft.world.inventory.DispenserMenu);
                BlockPos pos = hint ? attempt.pos() : null;
                String scope = pos == null ? "unknown:" + UUID.randomUUID() : "container:" + dimension + ":" + pos.asLong();
                menuPlace = new Place(scope, hint ? Kind.CONTAINER : Kind.UNKNOWN_CONTAINER, dimension,
                        pos == null ? null : pos.getX(), pos == null ? null : pos.getY(), pos == null ? null : pos.getZ(),
                        screen.getTitle().getString(), "", 1, hint);
                attempt = null;
            }
            scopes.add(menuPlace.scope());
            for (var slot : screen.getMenu().slots) if (slot.container != inventory) {
                // Recipe/merchant output is only a preview, not a head in storage.
                boolean stored = !(slot instanceof net.minecraft.world.inventory.ResultSlot)
                        && !(slot instanceof net.minecraft.world.inventory.MerchantResultSlot)
                        && !(slot.container instanceof net.minecraft.world.inventory.ResultContainer);
                if (!stored || slot.isFake()) continue;
                var stack = slot.getItem();
                if (budget.inspectable(stack, menuPlace.scope())) {
                    inspect(stack, true, menuPlace.nested(slot.index, stack.getCount()), 0, budget, found);
                }
            }
            var carried = screen.getMenu().getCarried();
            if (budget.inspectable(carried, ownScope)) inspect(carried, true, new Place(ownScope, Kind.INVENTORY, dimension,
                    null, null, null, "", "carried", carried.getCount(), false), 0, budget, found);
        } else { boundMenu = null; menuPlace = null; }
        if (client.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = hit.getBlockPos();
            String scope = "block:" + dimension + ":" + pos.asLong();
            if (client.level.getBlockEntity(pos) instanceof SkullBlockEntity skull
                    && (skull.getBlockState().is(Blocks.PLAYER_HEAD) || skull.getBlockState().is(Blocks.PLAYER_WALL_HEAD))) {
                scopes.add(scope); observedBlocks.remove(scope); observedBlocks.add(scope);
                while (observedBlocks.size() > 256) observedBlocks.removeFirst();
                inspect(skull.getOwnerProfile(), false, new Place(scope, Kind.BLOCK, dimension, pos.getX(), pos.getY(), pos.getZ(), "", "0", 1, false), found);
            } else if (observedBlocks.remove(scope)) scopes.add(scope);
        }
        scopes.removeAll(budget.incomplete);
        return new Scan(List.copyOf(found), Set.copyOf(scopes));
    }

    private static void inspect(ItemStack stack, boolean stored, Place place, int depth, Budget budget, List<Found> found) {
        if (stack.is(Items.PLAYER_HEAD)) inspect(stack.get(DataComponents.PROFILE), stored, place, found);
        var contents = stack.get(DataComponents.CONTAINER);
        if (contents != null) {
            if (depth >= 4) { budget.incomplete.add(place.scope()); return; }
            var items = contents.allItemsCopyStream().iterator();
            for (int i = 0; i < 256 && items.hasNext(); i++) {
                var nested = items.next();
                if (nested.isEmpty()) continue;
                if (budget.inspectable(nested, place.scope())) {
                    inspect(nested, stored, place.nested(i, nested.getCount()), depth + 1, budget, found);
                }
                if (budget.remaining < 0) break;
            }
        }
    }

    private static void inspect(ResolvableProfile profile, boolean stored, Place place, List<Found> found) {
        if (profile == null) return;
        var partial = profile.partialProfile();
        var owner = owner(profile, partial.id(), profile.name().orElse(""), partial.properties().isEmpty());
        if (owner != null) found.add(new Found(owner, profile, stored, place));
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
