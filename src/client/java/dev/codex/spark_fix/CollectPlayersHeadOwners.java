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
import net.minecraft.world.item.component.ItemContainerContents;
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
    private static Place inventoryPlace;
    private static CachedSlot[] inventorySlots;
    private static CachedSlot[] menuSlots;

    // Component values are immutable. The ItemStack itself can be edited without changing identity.
    private record CachedSlot(ResolvableProfile profile, ItemContainerContents contents, int count,
                              int nestedCost, List<Found> found) { }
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
            if (player == client.player && level == client.level && SparkFixConfig.collectPlayersEnabled()) {
                var entity = level.getBlockEntity(hit.getBlockPos());
                attempt = entity instanceof net.minecraft.world.Container
                        || entity instanceof net.minecraft.world.level.block.entity.EnderChestBlockEntity
                        ? new Attempt(level, hit.getBlockPos().immutable(), System.nanoTime(), player.containerMenu) : null;
            }
            return InteractionResult.PASS;
        });
    }

    static void reset() {
        attempt = null;
        inventoryPlace = null;
        inventorySlots = null;
        clearMenu();
        observedBlocks.clear();
    }

    static void clearMenu() {
        boundMenu = null;
        menuPlace = null;
        menuSlots = null;
    }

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
        int size = inventory.getContainerSize();
        if (inventoryPlace == null || !inventoryPlace.scope().equals(ownScope)
                || !inventoryPlace.dimension().equals(dimension) || inventorySlots.length != size) {
            inventoryPlace = new Place(ownScope, Kind.INVENTORY, dimension, null, null, null, "", "", 1, false);
            inventorySlots = new CachedSlot[size];
        }
        for (int i = 0; i < size; i++) {
            inspectSlot(inventorySlots, i, inventory.getItem(i), inventoryPlace, budget, found);
        }
        if (client.gui.screen() instanceof AbstractContainerScreen<?> screen && screen.getMenu() == client.player.containerMenu
                && screen.getMenu() != client.player.inventoryMenu) {
            if (boundMenu != screen.getMenu()) {
                boundMenu = screen.getMenu();
                menuSlots = null;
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
            var slots = screen.getMenu().slots;
            if (menuSlots == null || menuSlots.length != slots.size()) menuSlots = new CachedSlot[slots.size()];
            for (var slot : slots) if (slot.container != inventory) {
                // Recipe/merchant output is only a preview, not a head in storage.
                boolean stored = !(slot instanceof net.minecraft.world.inventory.ResultSlot)
                        && !(slot instanceof net.minecraft.world.inventory.MerchantResultSlot)
                        && !(slot.container instanceof net.minecraft.world.inventory.ResultContainer);
                if (!stored || slot.isFake()) continue;
                inspectSlot(menuSlots, slot.index, slot.getItem(), menuPlace, budget, found);
            }
            var carried = screen.getMenu().getCarried();
            if (budget.inspectable(carried, ownScope)) inspect(carried, true, new Place(ownScope, Kind.INVENTORY, dimension,
                    null, null, null, "", "carried", carried.getCount(), false), 0, budget, found);
        } else clearMenu();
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

    private static void inspectSlot(CachedSlot[] slots, int index, ItemStack stack, Place parent,
                                    Budget budget, ArrayList<Found> found) {
        if (!budget.inspectable(stack, parent.scope())) {
            slots[index] = null;
            return;
        }
        var profile = stack.is(Items.PLAYER_HEAD) ? stack.get(DataComponents.PROFILE) : null;
        var contents = stack.get(DataComponents.CONTAINER);
        int count = stack.getCount();
        var cached = slots[index];
        if (cached != null && cached.profile() == profile && cached.contents() == contents
                && cached.count() == count && budget.remaining >= cached.nestedCost()) {
            budget.remaining -= cached.nestedCost();
            for (int i = 0; i < cached.found().size(); i++) found.add(cached.found().get(i));
            return;
        }
        int before = budget.remaining, start = found.size();
        Place place = parent.kind() == Kind.INVENTORY
                ? new Place(parent.scope(), Kind.INVENTORY, parent.dimension(), null, null, null, "",
                        Integer.toString(index), count, false)
                : parent.nested(index, count);
        inspect(stack, true, place, 0, budget, found);
        // A truncated scan must never suppress a subsequent complete one or mark old sightings missing.
        slots[index] = budget.incomplete.contains(parent.scope()) ? null
                : new CachedSlot(profile, contents, count, before - budget.remaining,
                        List.copyOf(found.subList(start, found.size())));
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
