// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import net.minecraft.client.gui.components.AbstractSelectionList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/** Allows SparkFix's own fixed-height lists to remove entries from the tail. */
@Mixin(AbstractSelectionList.class)
public interface CollectionListAccessor {
    @Accessor("children") List<?> sparkFix$entries();
}
