package dev.codex.spark_fix;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.OutputTarget;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Renders the user-selected Collect Players head location target in the world. */
final class CollectHeadHighlight {
    private static final double MAX_DISTANCE_SQUARED = 256.0 * 256.0;
    private static final int COLOR_EXACT = 0x5CE1E6;
    private static final int COLOR_INFERRED = 0xFFD166;
    private static final RenderType THROUGH_TERRAIN_LINES = RenderType.create(
            "spark_fix_collect_head_location_lines",
            RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
                            .withLocation(Identifier.fromNamespaceAndPath("spark_fix", "pipeline/collect_head_lines"))
                            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
                            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                            .build()))
                    .setOutputTarget(OutputTarget.MAIN_TARGET)
                    .createRenderSetup());
    private static final VoxelShape BOX = Shapes.box(-0.03, -0.03, -0.03, 1.03, 1.03, 1.03);
    private static final RenderStateDataKey<TargetHighlight> TARGET =
            RenderStateDataKey.create(() -> "spark_fix:collect_head_highlight");
    private static boolean registered;

    private CollectHeadHighlight() { }

    static void register() {
        if (registered) return;
        registered = true;
        LevelExtractionEvents.END_EXTRACTION.register(CollectHeadHighlight::extract);
        LevelRenderEvents.COLLECT_SUBMITS.register(CollectHeadHighlight::submit);
    }

    private static void extract(LevelExtractionContext context) {
        if (!SparkFixConfig.collectPlayersEnabled()) {
            ((FabricRenderState) context.levelState()).setData(TARGET, null);
            return;
        }
        var collector = CollectPlayers.get();
        CollectedHeadLocations.Sighting target = collector.headHighlightTarget();
        if (target == null || target.place().x() == null) {
            ((FabricRenderState) context.levelState()).setData(TARGET, null);
            return;
        }
        int x = target.place().x();
        int y = target.place().y();
        int z = target.place().z();
        Vec3 camera = context.levelState().cameraRenderState.pos;
        double dx = (x + 0.5) - camera.x;
        double dy = (y + 0.5) - camera.y;
        double dz = (z + 0.5) - camera.z;
        double distSq = dx * dx + dy * dy + dz * dz;
        if (distSq > MAX_DISTANCE_SQUARED) {
            ((FabricRenderState) context.levelState()).setData(TARGET, null);
            return;
        }
        String name = resolvePlayerName(collector, target.playerKey());
        int dist = (int) Math.round(Math.sqrt(distSq));
        Component label = target.place().inferredPosition()
                ? Component.translatable("gui.spark_fix.collect_players.location_highlight_inferred", name, dist)
                : Component.translatable("gui.spark_fix.collect_players.location_highlight_exact", name, dist);
        int width = Minecraft.getInstance().font.width(label);
        int color = target.place().inferredPosition() ? COLOR_INFERRED : COLOR_EXACT;
        ((FabricRenderState) context.levelState()).setData(TARGET, new TargetHighlight(x, y, z, color, label, width));
    }

    private static String resolvePlayerName(CollectPlayers collector, String playerKey) {
        for (var view : collector.views()) {
            if (view.player().key().equals(playerKey)) {
                return view.player().name().isEmpty() ? playerKey : view.player().name();
            }
            if (view.headOwner() != null && view.headOwner().key().equals(playerKey)) {
                return view.headOwner().name().isEmpty() ? playerKey : view.headOwner().name();
            }
        }
        return playerKey;
    }

    private static void submit(LevelRenderContext context) {
        TargetHighlight highlight = ((FabricRenderState) context.levelState()).getDataOrDefault(TARGET, null);
        if (highlight == null) return;
        Vec3 camera = context.levelState().cameraRenderState.pos;
        PoseStack poses = context.poseStack();
        if (poses == null) return;

        poses.pushPose();
        try {
            poses.translate(highlight.x() - camera.x, highlight.y() - camera.y, highlight.z() - camera.z);
            context.submitNodeCollector().submitShapeOutline(poses, BOX,
                    RenderTypes.lines(), 0xF0000000 | highlight.color(), 2.2F, false);
            context.submitNodeCollector().submitShapeOutline(poses, BOX,
                    THROUGH_TERRAIN_LINES, 0xB8000000 | highlight.color(), 1.8F, true);
        } finally {
            poses.popPose();
        }

        poses.pushPose();
        try {
            poses.translate(highlight.x() + 0.5 - camera.x, highlight.y() + 1.45 - camera.y,
                    highlight.z() + 0.5 - camera.z);
            poses.mulPose(context.levelState().cameraRenderState.orientation);
            poses.scale(0.024F, -0.024F, 0.024F);
            context.submitNodeCollector().submitText(poses,
                    -highlight.labelWidth() / 2.0F, 0,
                    highlight.label().getVisualOrderText(), false, Font.DisplayMode.SEE_THROUGH,
                    15728880, 0xFF000000 | highlight.color(), 0x70000000, 0);
        } finally {
            poses.popPose();
        }
    }

    private record TargetHighlight(int x, int y, int z, int color, Component label, int labelWidth) { }
}
