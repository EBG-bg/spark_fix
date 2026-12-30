// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Set;

/** Filters only the catalogue view. The scanner owns dimension eligibility and the user's selection. */
enum StructureFinderFilter {
    ALL("filter_all", IntegrationSettingsStyle.Glyph.LAYERS),
    OVERWORLD("overworld", IntegrationSettingsStyle.Glyph.CUBE),
    NETHER("nether", IntegrationSettingsStyle.Glyph.PULSE),
    END("end", IntegrationSettingsStyle.Glyph.STAR),
    SELECTED("filter_selected", IntegrationSettingsStyle.Glyph.CHECK),
    STARTER("preset_starter", IntegrationSettingsStyle.Glyph.COMPASS,
            "village", "ruined_portal", "desert_pyramid", "shipwreck", "buried_treasure"),
    UNDERGROUND("preset_underground", IntegrationSettingsStyle.Glyph.SEARCH,
            "ancient_city", "mineshaft", "monster_room", "stronghold", "trial_chambers"),
    OCEAN("preset_ocean", IntegrationSettingsStyle.Glyph.MAP,
            "buried_treasure", "shipwreck", "underwater_ruin", "monument");

    static final List<StructureFinderFilter> SCOPES = List.of(ALL, OVERWORLD, NETHER, END, SELECTED);
    static final List<StructureFinderFilter> PRESETS = List.of(STARTER, UNDERGROUND, OCEAN);
    final String key;
    final IntegrationSettingsStyle.Glyph glyph;
    private final Set<String> members;

    StructureFinderFilter(String key, IntegrationSettingsStyle.Glyph glyph, String... members) {
        this.key = key;
        this.glyph = glyph;
        this.members = Set.of(members);
    }

    boolean preset() {
        return !members.isEmpty();
    }

    boolean includes(StructureFinderCatalog.Entry entry, Set<String> selected) {
        return switch (this) {
            case ALL -> true;
            case SELECTED -> selected.contains(entry.id());
            case OVERWORLD, NETHER, END -> entry.dimension().equals(key) || entry.dimension().equals("any");
            case STARTER, UNDERGROUND, OCEAN -> members.contains(entry.id());
        };
    }

    static IntegrationSettingsStyle.Glyph symbol(String id) {
        return switch (id) {
            case "buried_treasure", "shipwreck", "monument", "underwater_ruin" -> IntegrationSettingsStyle.Glyph.MAP;
            case "mineshaft", "stronghold", "monster_room", "ancient_city" -> IntegrationSettingsStyle.Glyph.LAYERS;
            case "village", "igloo", "mansion", "swamp_hut" -> IntegrationSettingsStyle.Glyph.BELL;
            case "fortress", "bastion_remnant", "pillager_outpost", "trial_chambers" -> IntegrationSettingsStyle.Glyph.SHIELD;
            case "end_city", "ruined_portal" -> IntegrationSettingsStyle.Glyph.STAR;
            default -> IntegrationSettingsStyle.Glyph.CUBE;
        };
    }

    /** A familiar, static item from each structure, rendered through the active resource pack. */
    static Item icon(String id) {
        return switch (id) {
            case "ancient_city" -> Items.ECHO_SHARD;
            case "bastion_remnant" -> Items.GOLD_INGOT;
            case "buried_treasure" -> Items.HEART_OF_THE_SEA;
            case "desert_pyramid" -> Items.TNT;
            case "end_city" -> Items.ELYTRA;
            case "fortress" -> Items.BLAZE_ROD;
            case "fossil" -> Items.BONE;
            case "igloo" -> Items.SNOWBALL;
            case "jungle_pyramid" -> Items.TRIPWIRE_HOOK;
            case "mineshaft" -> Items.MINECART;
            case "monument" -> Items.PRISMARINE_CRYSTALS;
            case "mansion" -> Items.TOTEM_OF_UNDYING;
            case "monster_room" -> Items.SPIDER_EYE;
            case "nether_fossil" -> Items.BONE_BLOCK;
            case "pillager_outpost" -> Items.CROSSBOW;
            case "ruined_portal" -> Items.FLINT_AND_STEEL;
            case "shipwreck" -> Items.OAK_BOAT;
            case "stronghold" -> Items.ENDER_EYE;
            case "sulfur_spring" -> Items.SULFUR;
            case "swamp_hut" -> Items.CAULDRON;
            case "trail_ruins" -> Items.BRUSH;
            case "trial_chambers" -> Items.TRIAL_KEY;
            case "underwater_ruin" -> Items.NAUTILUS_SHELL;
            case "village" -> Items.EMERALD;
            default -> Items.MAP;
        };
    }
}
