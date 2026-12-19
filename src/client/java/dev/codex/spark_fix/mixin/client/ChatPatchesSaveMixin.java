// SPDX-License-Identifier: CC0-1.0

package dev.codex.spark_fix.mixin.client;

import com.google.gson.JsonElement;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.Minecraft;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "obro1961.chatpatches.ChatLog", remap = false)
abstract class ChatPatchesSaveMixin {
    @Unique private static final ScopedValue<RegistryAccess> sparkFix$saveRegistries = ScopedValue.newInstance();
    @Unique private static volatile RegistryAccess sparkFix$sessionRegistries;

    // An empty log skips decoding, so VersionUtil has no fallback on the first disconnect.
    // Keep just the latest registry view, never the client level or its chunks.
    @Inject(method = "load(Z)V", at = @At("HEAD"), require = 1)
    private static void sparkFix$rememberRegistries(boolean reload, CallbackInfo ci) {
        var level = Minecraft.getInstance().level;
        if (level != null) sparkFix$sessionRegistries = level.registryAccess();
    }

    @ModifyArg(method = "serialize()V", at = @At(value = "INVOKE",
            target = "Lobro1961/chatpatches/ChatPatches;executeIoTask(Ljava/lang/Runnable;)Ljava/util/concurrent/CompletableFuture;"),
            index = 0, require = 1)
    private static Runnable sparkFix$bindSaveRegistries(Runnable save) {
        var level = Minecraft.getInstance().level;
        var registries = level == null ? sparkFix$sessionRegistries : level.registryAccess();
        // A queued save can outlive the connection, even across a subsequent join.
        return registries == null ? save : () -> ScopedValue.where(sparkFix$saveRegistries, registries).run(save);
    }

    @WrapOperation(method = "lambda$serialize$0()V", at = @At(value = "INVOKE",
            target = "Lobro1961/chatpatches/util/VersionUtil;backedJsonOps()Lnet/minecraft/resources/RegistryOps;"),
            require = 1)
    private static RegistryOps<JsonElement> sparkFix$saveJsonOps(Operation<RegistryOps<JsonElement>> original) {
        return sparkFix$saveRegistries.isBound()
                ? sparkFix$saveRegistries.get().createSerializationContext(JsonOps.INSTANCE)
                : original.call();
    }
}
