// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import xaero.hud.category.setting.ObjectCategorySetting;

/** Implemented by each Xaero radar list, only used while filling the list. */
public interface XaeroRadarSettings {
    Object sparkFix$filterSetting(ObjectCategorySetting<?> setting);
}
