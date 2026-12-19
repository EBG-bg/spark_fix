// SPDX-License-Identifier: CC0-1.0

package dev.codex.spark_fix.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** REI first touches GenericUtils on its reload worker. Glyph baking requires the render thread. */
@Pseudo
@Mixin(targets = "com.yanny.ali.compatibility.common.GenericUtils", remap = false)
abstract class AliFontInitializationMixin {
    @Redirect(method = "<clinit>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/Font;width(Ljava/lang/String;)I"), require = 1)
    private static int sparkFix$deferEllipsisWidth(Font font, String dots) {
        // Every read of the private cached width is replaced below.
        return 0;
    }

    @Redirect(method = "ellipsis(Ljava/lang/String;Ljava/lang/String;I)Lnet/minecraft/network/chat/Component;",
            at = @At(value = "FIELD", opcode = Opcodes.GETSTATIC,
                    target = "Lcom/yanny/ali/compatibility/common/GenericUtils;DOTS_WIDTH:I"), require = 1)
    private static int sparkFix$currentEllipsisWidth() {
        return Minecraft.getInstance().font.width("...");
    }
}
