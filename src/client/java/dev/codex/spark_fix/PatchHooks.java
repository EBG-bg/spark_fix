// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.Extensions;
import org.spongepowered.asm.mixin.transformer.ext.IExtension;
import org.spongepowered.asm.mixin.transformer.ext.ITargetClassContext;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Loaded during Mixin application: deliberately has no Minecraft or optional-mod types. */
public final class PatchHooks {
    public static final String MULTI_KEY_BINDINGS_VERSION = "1.4.1+26.2";
    public static final String PATPAT_VERSION = "1.3.2+26.2+fabric";
    public static final String ZOOMIFY_VERSION = "2.17.2+mc26.2";

    private static final Map<String, String> SKIPPED = new ConcurrentHashMap<>();
    private static final Map<String, Set<String>> APPLIED = new ConcurrentHashMap<>();
    private static final Set<String> RUNTIME_READY = ConcurrentHashMap.newKeySet();
    private static final Map<String, Set<String>> TARGETS = new ConcurrentHashMap<>();
    private static final String[] PREFIXES = {"sparkFix$", "reiRecipeBridge$", "adofaigo$"};
    private static final AtomicInteger REVISION = new AtomicInteger();
    private static boolean observerInstalled;

    private PatchHooks() { }

    public static synchronized void installObserver() {
        if (observerInstalled) return;
        var transformer = (IMixinTransformer) MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
        ((Extensions) transformer.getExtensions()).add(new IExtension() {
            @Override public boolean checkActive(MixinEnvironment environment) { return true; }
            @Override public void preApply(ITargetClassContext context) { }
            @Override public void postApply(ITargetClassContext context) { }
            @Override public void export(MixinEnvironment environment, String name, boolean force, ClassNode target) {
                Set<String> mixins = TARGETS.remove(target.name);
                if (mixins != null) applied(mixins, target);
            }
        });
        observerInstalled = true;
    }

    public static void watch(String mixin, ClassNode target) {
        // MixinExtras finishes operation wrappers after IMixinConfigPlugin.postApply.
        // Observe only the final class, after every extension's postApply has completed.
        TARGETS.computeIfAbsent(target.name, unused -> ConcurrentHashMap.newKeySet()).add(mixin);
    }

    public static void applied(String mixin, ClassNode target) {
        applied(Set.of(mixin), target);
    }

    private static void applied(Set<String> mixins, ClassNode target) {
        // Mixin supplies the final class after all of its transformations.
        // Every observer of this target sees the same call sites.
        Set<String> calls = new LinkedHashSet<>();
        for (var method : target.methods) {
            for (var instruction : method.instructions) {
                if (!(instruction instanceof MethodInsnNode call) || !call.owner.equals(target.name)) continue;
                for (String prefix : PREFIXES) {
                    int start = call.name.indexOf(prefix);
                    if (start >= 0) calls.add(call.name.substring(start));
                }
            }
        }
        Set<String> observed = Set.copyOf(calls);
        boolean changed = false;
        for (String mixin : mixins) changed |= !observed.equals(APPLIED.put(mixin, observed));
        if (changed) REVISION.incrementAndGet();
    }

    static int revision() { return REVISION.get(); }

    static Map<String, Set<String>> snapshot() { return Map.copyOf(APPLIED); }

    public static void skip(String patch, String target) {
        if (!target.equals(SKIPPED.put(patch, target))) REVISION.incrementAndGet();
    }

    static String skippedTarget(String patch) { return SKIPPED.get(patch); }

    public static void runtimeReady(String patch) {
        if (RUNTIME_READY.add(patch)) REVISION.incrementAndGet();
    }

    static boolean isRuntimeReady(String patch) { return RUNTIME_READY.contains(patch); }
}
