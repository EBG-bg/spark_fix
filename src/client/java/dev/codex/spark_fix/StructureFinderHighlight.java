// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.ColorTargetState;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.ints.IntArrays;
import it.unimi.dsi.fastutil.ints.IntComparator;
import it.unimi.dsi.fastutil.ints.IntHeaps;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelExtractionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.OutputTarget;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaternionf;

/** Renders only the finder results already extracted from received client chunks. */
final class StructureFinderHighlight {
    private static final double MAX_DISTANCE_SQUARED = 256.0 * 256.0;
    private static final int MAX_VISIBLE_PIECES = 512;
    private static final int MAX_VISIBLE_LABELS = 12;
    private static final double LABEL_DISTANCE_SQUARED = 96.0 * 96.0;
    private static final RenderType THROUGH_TERRAIN_LINES = RenderType.create(
            "spark_fix_structure_finder_known_structure_lines",
            RenderSetup.builder(RenderPipelines.register(RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
                            .withLocation(Identifier.fromNamespaceAndPath("spark_fix", "pipeline/structure_finder_lines"))
                            .withDepthStencilState(new DepthStencilState(CompareOp.ALWAYS_PASS, false))
                            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
                            .build()))
                    .setOutputTarget(OutputTarget.MAIN_TARGET)
                    .createRenderSetup());
    private static final VoxelShape MARKER = Shapes.box(-0.04, -0.04, -0.04, 1.04, 1.04, 1.04);
    private static final RenderStateDataKey<FrameHighlights> HIGHLIGHTS =
            RenderStateDataKey.create(() -> "spark_fix:structure_finder_highlights");
    private static List<StructureFinderResults.HighlightGroup> cachedGroups = List.of();
    private static List<Piece> cachedPieces = List.of();
    private static Map<Piece, Highlight> geometryCache = Map.of();
    private static final FrameHighlights EMPTY = new FrameHighlights(List.of(), List.of());
    private static final NearestPieces nearest = new NearestPieces();
    private static final LongOpenHashSet labelled = new LongOpenHashSet(MAX_VISIBLE_LABELS);
    private static FrameHighlights lastFrameHighlights;
    private static Vec3 lastCameraPos;
    private static final Quaternionf LAST_CAMERA_ORIENTATION = new Quaternionf();
    private static boolean lastHasFrustum;
    private static int cachedFrameAge;
    private static boolean registered;

    private StructureFinderHighlight() {}

    static void register() {
        if (registered) return;
        registered = true;
        LevelExtractionEvents.END_EXTRACTION.register(StructureFinderHighlight::extract);
        LevelRenderEvents.COLLECT_SUBMITS.register(StructureFinderHighlight::submit);
        ClientPlayConnectionEvents.DISCONNECT.register((connection, client) -> {
            cachedGroups = List.of();
            cachedPieces = List.of();
            geometryCache = Map.of();
            lastFrameHighlights = null;
            lastCameraPos = null;
            cachedFrameAge = 0;
        });
    }

    private static void extract(LevelExtractionContext context) {
        List<StructureFinderResults.HighlightGroup> groups = StructureFinder.highlightGroups();
        boolean groupsChanged = groups != cachedGroups;
        if (groupsChanged) {
            List<Piece> pieces = new ArrayList<>();
            for (var group : groups) {
                for (var detection : group.pieces()) pieces.add(new Piece(group.id(), detection));
            }
            cachedPieces = List.copyOf(pieces);
            cachedGroups = groups;
            lastFrameHighlights = null;
        }

        if (cachedPieces.isEmpty()) {
            geometryCache = Map.of();
            lastFrameHighlights = null;
            ((FabricRenderState) context.levelState()).setData(HIGHLIGHTS, EMPTY);
            return;
        }

        var camState = context.levelState().cameraRenderState;
        Vec3 camera = camState.pos;
        var frustum = camState.cullFrustum;
        boolean hasFrustum = frustum != null;
        var ori = camState.orientation;
        if (!groupsChanged && lastFrameHighlights != null && lastCameraPos != null
                && lastHasFrustum == hasFrustum
                && lastFrameHighlights.pieces().size() < MAX_VISIBLE_PIECES
                && ++cachedFrameAge < 20
                && camera.distanceToSqr(lastCameraPos) < 0.16) {
            float dot = LAST_CAMERA_ORIENTATION.x * ori.x()
                    + LAST_CAMERA_ORIENTATION.y * ori.y()
                    + LAST_CAMERA_ORIENTATION.z * ori.z()
                    + LAST_CAMERA_ORIENTATION.w * ori.w();
            if (dot * dot >= 0.99985f) {
                ((FabricRenderState) context.levelState()).setData(HIGHLIGHTS, lastFrameHighlights);
                return;
            }
        }
        cachedFrameAge = 0;
        lastCameraPos = camera;
        lastHasFrustum = hasFrustum;
        LAST_CAMERA_ORIENTATION.set(ori.x(), ori.y(), ori.z(), ori.w());

        nearest.clear();
        for (int i = 0; i < cachedPieces.size(); i++) {
            AABB bounds = cachedPieces.get(i).detection().bounds();
            double distanceSquared = bounds.distanceToSqr(camera);
            if (distanceSquared > MAX_DISTANCE_SQUARED || !nearest.canEnter(distanceSquared)) continue;
            if (frustum != null && !frustum.isVisible(bounds)) continue;
            nearest.add(i, distanceSquared);
        }
        nearest.sort();
        if (lastFrameHighlights != null && nearest.matchesPrevious()) {
            ((FabricRenderState) context.levelState()).setData(HIGHLIGHTS, lastFrameHighlights);
            return;
        }
        nearest.remember();
        List<Highlight> visible = new ArrayList<>(nearest.size);
        List<Highlight> labels = new ArrayList<>(MAX_VISIBLE_LABELS);
        labelled.clear();
        Map<Piece, Highlight> nextGeometry = HashMap.newHashMap(nearest.size);
        for (int i = 0; i < nearest.size; i++) {
            Piece piece = cachedPieces.get(nearest.index(i));
            Highlight highlight = geometryCache.get(piece);
            if (highlight == null) highlight = createHighlight(piece);
            visible.add(highlight);
            nextGeometry.put(piece, highlight);
            if (labels.size() < MAX_VISIBLE_LABELS && nearest.distance(i) <= LABEL_DISTANCE_SQUARED
                    && labelled.add(piece.groupId())) labels.add(highlight);
        }
        // Bound cached voxel geometry too: far-away remembered pieces cost no
        // shapes and cannot force a huge rebuild whenever another match arrives.
        geometryCache = nextGeometry;
        lastFrameHighlights = new FrameHighlights(List.copyOf(visible), List.copyOf(labels));
        ((FabricRenderState) context.levelState()).setData(HIGHLIGHTS, lastFrameHighlights);
    }

    private static Highlight createHighlight(Piece piece) {
        var detection = piece.detection();
        BlockPos pos = detection.pos();
        AABB bounds = detection.bounds();
        VoxelShape outline = Shapes.create(bounds.move(-pos.getX(), -pos.getY(), -pos.getZ()).inflate(0.02));
        Component label = Component.translatable("structure_finder.structure." + detection.type())
                .append(Component.literal(" #" + piece.groupId() + "  "
                        + pos.getX() + " " + pos.getY() + " " + pos.getZ()));
        int labelWidth = Minecraft.getInstance().font.width(label);
        return new Highlight(pos.getX(), pos.getY(), pos.getZ(), bounds, outline,
                typeColor(detection.type()), label, labelWidth);
    }

    static int typeColor(String type) {
        return switch (type) {
            case "buried_treasure" -> 0xFFD166;
            case "monster_room" -> 0xAC8CFF;
            case "trial_chambers" -> 0x62E3BF;
            case "mineshaft" -> 0xFFA96B;
            case "shipwreck" -> 0x74BFFF;
            case "ancient_city" -> 0x74E0E8;
            case "village" -> 0xA6E878;
            case "ruined_portal" -> 0xEE8AD9;
            default -> 0x87B1F9;
        };
    }

    private static void submit(LevelRenderContext context) {
        FrameHighlights frame = ((FabricRenderState) context.levelState())
                .getDataOrDefault(HIGHLIGHTS, new FrameHighlights(List.of(), List.of()));
        List<Highlight> highlights = frame.pieces();
        if (highlights.isEmpty()) return;
        Vec3 camera = context.levelState().cameraRenderState.pos;
        PoseStack poses = context.poseStack();
        if (poses == null) return;
        for (Highlight highlight : highlights) {
            poses.pushPose();
            try {
                poses.translate(highlight.x() - camera.x, highlight.y() - camera.y,
                        highlight.z() - camera.z);
                // Keep visible surfaces crisp; the faint pass also locates already matched buried pieces.
                context.submitNodeCollector().submitShapeOutline(poses, highlight.outline(),
                        RenderTypes.lines(), 0xD0000000 | highlight.color(), 1.5F, false);
                context.submitNodeCollector().submitShapeOutline(poses, MARKER,
                        RenderTypes.lines(), 0xF0000000 | highlight.color(), 2.0F, false);
                // The final boolean schedules this after translucent terrain; it is not a depth-test flag.
                context.submitNodeCollector().submitShapeOutline(poses, highlight.outline(),
                        THROUGH_TERRAIN_LINES, 0x68000000 | highlight.color(), 1.25F, true);
                context.submitNodeCollector().submitShapeOutline(poses, MARKER,
                        THROUGH_TERRAIN_LINES, 0xB0000000 | highlight.color(), 1.75F, true);
            } finally {
                poses.popPose();
            }
        }
        for (Highlight label : frame.labels()) {
            poses.pushPose();
            try {
                poses.translate(label.x() + 0.5 - camera.x, label.y() + 1.6 - camera.y,
                        label.z() + 0.5 - camera.z);
                poses.mulPose(context.levelState().cameraRenderState.orientation);
                poses.scale(0.025F, -0.025F, 0.025F);
                context.submitNodeCollector().submitText(poses,
                        -label.labelWidth() / 2.0F, 0,
                        label.label().getVisualOrderText(), false, Font.DisplayMode.SEE_THROUGH,
                        15728880, 0xFF000000 | label.color(), 0x60000000, 0);
            } finally {
                poses.popPose();
            }
        }
    }

    private record Piece(long groupId, StructureFinder.Detection detection) {}
    private record Highlight(int x, int y, int z, AABB bounds, VoxelShape outline, int color, Component label, int labelWidth) {}
    /** Extraction-thread scratch. Only indices survive a frame, never pieces or world references. */
    static final class NearestPieces {
        private final int[] indices = new int[MAX_VISIBLE_PIECES];
        private final double[] distances = new double[MAX_VISIBLE_PIECES];
        private final int[] order = new int[MAX_VISIBLE_PIECES];
        private final int[] previous = new int[MAX_VISIBLE_PIECES];
        private final IntComparator nearestFirst = (a, b) -> {
            int distance = Double.compare(distances[a], distances[b]);
            return distance != 0 ? distance : Integer.compare(indices[a], indices[b]);
        };
        private final IntComparator farthestFirst = (a, b) -> nearestFirst.compare(b, a);
        private int previousSize, size;

        void clear() { size = 0; }

        // Pieces arrive in source order. A later equal-distance piece never displaces an earlier one.
        boolean canEnter(double distance) {
            return size < MAX_VISIBLE_PIECES || distance < distances[order[0]];
        }

        void add(int index, double distance) {
            if (size < MAX_VISIBLE_PIECES) {
                indices[size] = index;
                distances[size] = distance;
                order[size] = size;
                if (++size == MAX_VISIBLE_PIECES) IntHeaps.makeHeap(order, size, farthestFirst);
            } else {
                int farthest = order[0];
                indices[farthest] = index;
                distances[farthest] = distance;
                IntHeaps.downHeap(order, size, 0, farthestFirst);
            }
        }

        void sort() { if (size > 1) IntArrays.quickSort(order, 0, size, nearestFirst); }
        int index(int rank) { return indices[order[rank]]; }
        double distance(int rank) { return distances[order[rank]]; }

        // Crossing the label radius changes the frame even when the piece ordering stays the same.
        private int frameKey(int rank) {
            return distance(rank) <= LABEL_DISTANCE_SQUARED ? index(rank) : ~index(rank);
        }

        boolean matchesPrevious() {
            if (previousSize != size) return false;
            for (int i = 0; i < size; i++) if (previous[i] != frameKey(i)) return false;
            return true;
        }

        void remember() {
            previousSize = size;
            for (int i = 0; i < size; i++) previous[i] = frameKey(i);
        }
    }

    private record FrameHighlights(List<Highlight> pieces, List<Highlight> labels) {}
}
