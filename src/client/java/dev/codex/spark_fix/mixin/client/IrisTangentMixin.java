// SPDX-License-Identifier: CC0-1.0
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vertices.NormalHelper", remap = false)
abstract class IrisTangentMixin {
    @Shadow private static float rsqrt(float squared) { throw new AssertionError(); }

    // Doubling the texture size moves squared tangent lengths by two exponent
    // steps. Cache 256 distinct floats around each of 4, 16, ..., 65536.
    // Each entry is computed by Iris using the exact input bits.
    @Unique private static final int sparkFix$first = Float.floatToRawIntBits(4.0f) - 128;
    @Unique private static final float[] sparkFix$lengths = sparkFix$buildTable();

    @Unique
    private static float[] sparkFix$buildTable() {
        float[] table = new float[8 * 256];
        for (int row = 0; row < 8; row++) {
            int first = sparkFix$first + (row << 24);
            for (int i = 0; i < 256; i++) {
                table[row * 256 + i] = rsqrt(Float.intBitsToFloat(first + i));
            }
        }
        return table;
    }

    @Redirect(method = "computeTangent(Lorg/joml/Vector4f;FFFFFFFFFFFFFFFFFF)I",
            at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/vertices/NormalHelper;rsqrt(F)F"),
            require = 2, allow = 2)
    private static float sparkFix$inverseLength(float squared) {
        // Adjacent rows differ by 1 << 24. A hit has just the three row
        // bits and eight column bits available, so these ranges never alias.
        int delta = Float.floatToRawIntBits(squared) - sparkFix$first;
        if ((delta & ~0x0700_00ff) != 0) return rsqrt(squared);
        return sparkFix$lengths[(delta >>> 16) | (delta & 255)];
    }
}
