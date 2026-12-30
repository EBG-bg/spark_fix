// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** A single opt-in, client-side bearing. No waypoint service or server messages are involved. */
final class StructureDirectionHud {
    private static final IntegrationSettingsStyle.Caption NAME = new IntegrationSettingsStyle.Caption();
    private static String type;
    private static Component label;
    private static FormattedCharSequence range, altitude;
    private static Font lastFont;
    private static long distance = -1;
    private static int height, lastAvailable, width, rangeWidth, altitudeWidth;

    private StructureDirectionHud() {}

    // World yaw starts at +Z and increases towards -X. Positive GUI rotations turn clockwise.
    static float angle(double dx, double dz, float yaw) {
        return (float) (Math.atan2(-dx, dz) - Math.toRadians(yaw % 360));
    }

    static void draw(GuiGraphicsExtractor graphics, Minecraft client, StructureExploration.Target target) {
        var player = client.player;
        double dx = target.x() + 0.5 - player.getX();
        double dz = target.z() + 0.5 - player.getZ();
        long meters = Math.round(Math.hypot(dx, dz));
        if (!target.type().equals(type)) {
            type = target.type();
            label = Component.translatableWithFallback("structure_finder.structure." + type, type);
        }
        var font = client.font;
        // Keep clear of the 182px vanilla boss bar in the center and of status effects on the right.
        int available = Math.min(190, graphics.guiWidth() / 2 - 91 - 10);
        int x = 5, y = 6;
        boolean compact = available < 104;
        if (distance != meters || height != target.y() || lastAvailable != available || lastFont != font) {
            lastAvailable = available;
            lastFont = font;
            distance = meters;
            height = target.y();
            String value = distance < 10_000 ? distance + " m" : Math.round(distance / 1000.0) + " km";
            String level = "Y " + height;
            width = compact ? Math.min(available, 70) : Math.min(available, Math.max(116, 39 + font.width(value) + font.width(level)));
            if (compact && distance >= 1_000_000 && font.width(value) > width - 6) {
                value = Math.round(distance / 1_000_000.0) + " Mm";
            }
            range = IntegrationSettingsStyle.visual(value);
            rangeWidth = font.width(range);
            altitude = IntegrationSettingsStyle.visual(IntegrationSettingsStyle.fit(font, level,
                    compact ? width - 6 : width - 33 - rangeWidth));
            altitudeWidth = font.width(altitude);
        }
        int centerX, centerY;
        if (compact) {
            IntegrationSettingsStyle.roundedRect(graphics, x, y, width, 46, 6, 0xDE11263E);
            centerX = x + width / 2;
            centerY = y + 10;
            graphics.text(font, range, centerX - rangeWidth / 2, y + 20, 0xFFF4F8FF, false);
            graphics.text(font, altitude, centerX - altitudeWidth / 2, y + 33, 0xFFBCDCFF, false);
        } else {
            IntegrationSettingsStyle.roundedRect(graphics, x, y, width, 30, 6, 0xDE11263E);
            centerX = x + 12;
            centerY = y + 15;
            NAME.draw(graphics, font, label, x + 24, y + 5, width - 28, 0xFFF4F8FF, false);
            graphics.text(font, range, x + 24, y + 17, 0xFFBCDCFF, false);
            graphics.text(font, altitude, x + width - 5 - altitudeWidth, y + 17, 0xFFBCDCFF, false);
        }
        double dy = target.y() - player.getY();
        if (meters == 0 && Math.abs(dy) <= 2) {
            IntegrationSettingsStyle.Glyph.CHECK.draw(graphics, centerX - 8, centerY - 8, 0xFF99F5D6);
        } else {
            var pose = graphics.pose();
            pose.pushMatrix();
            pose.translate(centerX, centerY);
            pose.rotate(meters != 0 ? angle(dx, dz, client.gameRenderer.mainCamera().yRot())
                    : dy > 0 ? 0 : (float) Math.PI);
            graphics.fill(-1, -6, 1, 6, IntegrationSettingsStyle.ACCENT);
            for (int i = 1; i <= 4; i++) {
                graphics.fill(-i - 1, -6 + i, i + 1, -5 + i, 0xFFE5F2FF);
            }
            pose.popMatrix();
        }
    }
}
