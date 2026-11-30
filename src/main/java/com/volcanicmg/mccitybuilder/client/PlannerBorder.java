package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.BlueprintTagUtils;
import com.ldtteam.structurize.network.messages.BuildToolPlacementMessage;
import com.ldtteam.structurize.storage.rendering.RenderingCache;
import com.ldtteam.structurize.storage.rendering.types.BlueprintPreviewData;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.IColonyView;
import com.minecolonies.api.colony.buildings.views.IBuildingView;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.core.network.messages.server.colony.building.BuildRequestMessage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.Config;
import com.volcanicmg.mccitybuilder.planner.CameraMath;
import com.volcanicmg.mccitybuilder.planner.ColonyGeometry;
import com.volcanicmg.mccitybuilder.planner.DroneCamera;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes;
import com.volcanicmg.mccitybuilder.planner.PlacementState;
import com.volcanicmg.mccitybuilder.planner.CameraRig;
import com.volcanicmg.mccitybuilder.planner.Columns;
import com.volcanicmg.mccitybuilder.server.FreeMaterials;
import com.volcanicmg.mccitybuilder.server.InstantBuild;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import static com.volcanicmg.mccitybuilder.client.PlannerCamera.*;
import static com.volcanicmg.mccitybuilder.client.Planner.*;
import static com.volcanicmg.mccitybuilder.client.PlannerCamera.*;
import static com.volcanicmg.mccitybuilder.client.PlannerPlacing.*;
import static com.volcanicmg.mccitybuilder.client.PlannerDecos.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBuilders.*;

/**
 * The colony border drawn in the world (with its fog) and the planner's world rendering.
 */
final class PlannerBorder {
    private PlannerBorder() {
    }

    static java.util.List<int[]> border = java.util.List.of();
    // The border ribbon: a faint pass that shows through terrain, then a bright depth-tested one on top.
    static final RenderType BORDER_THROUGH = borderType("mccitybuilder_border_through", RenderStateShard.NO_DEPTH_TEST);
    static final RenderType BORDER = borderType("mccitybuilder_border", RenderStateShard.LEQUAL_DEPTH_TEST);

    static RenderType borderType(String name, RenderStateShard.DepthTestStateShard depth) {
        return RenderType.create(name, com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR, com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS,
                8192, false, true, RenderType.CompositeState.builder().setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY).setCullState(RenderStateShard.NO_CULL)
                        .setDepthTestState(depth).setWriteMaskState(RenderStateShard.COLOR_WRITE).createCompositeState(false));
    }

    /**
     * The colony border as an amber ribbon lying on the terrain, 0.2 above the highest block beside each 2-block step
     * (shared endpoints keep it unbroken), about 2.5 screen pixels wide at every distance (at most 0.75 blocks).
     */
    static void border(PoseStack pose, MultiBufferSource.BufferSource buffers) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
        // World size of one screen pixel per block of distance.
        double perPx = 2 * Math.tan(Math.toRadians(mc.options.fov().get()) / 2) / Math.max(1, mc.getWindow().getHeight());
        for (RenderType type : new RenderType[]{BORDER_THROUGH, BORDER}) {
            float a = type == BORDER ? 0.9f : 0.3f;
            VertexConsumer q = buffers.getBuffer(type);
            var m = pose.last();
            for (int[] e : border) {
                int len = Math.abs(e[2] - e[0]) + Math.abs(e[3] - e[1]), sx = Integer.signum(e[2] - e[0]), sz = Integer.signum(e[3] - e[1]);
                for (int i = 0; i < len; i += 2) {
                    int x0 = e[0] + sx * i, z0 = e[1] + sz * i, x1 = x0 + sx * 2, z1 = z0 + sz * 2;
                    float y0 = edgeHeight(mc, x0, z0), y1 = edgeHeight(mc, x1, z1);
                    // Half-width per endpoint, so neighbouring pieces share it.
                    float h0 = halfWidth(eye, x0, y0, z0, perPx), h1 = halfWidth(eye, x1, y1, z1, perPx);
                    float[] c0 = fogged(eye, x0, y0, z0, a), c1 = fogged(eye, x1, y1, z1, a);
                    q.addVertex(m, x0 + sz * h0, y0, z0 - sx * h0).setColor(c0[0], c0[1], c0[2], c0[3]);
                    q.addVertex(m, x1 + sz * h1, y1, z1 - sx * h1).setColor(c1[0], c1[1], c1[2], c1[3]);
                    q.addVertex(m, x1 - sz * h1, y1, z1 + sx * h1).setColor(c1[0], c1[1], c1[2], c1[3]);
                    q.addVertex(m, x0 - sz * h0, y0, z0 + sx * h0).setColor(c0[0], c0[1], c0[2], c0[3]);
                }
            }
            buffers.endBatch(type);
        }
    }

    /** Terrain fog as last set for the planner: {start, end, r, g, b, a}, or null. */
    static float[] fog;

    /**
     * @return the border's amber at a point, fogged like terrain (vanilla's cylindrical distance, max of horizontal and
     * vertical, and its linear mix toward the fog colour)
     */
    static float[] fogged(Vec3 eye, double x, double y, double z, float a) {
        float r = 1f, g = 0.7f, b = 0.15f;
        if (fog != null && fog[1] > fog[0]) {
            double d = Math.max(Math.hypot(x - eye.x, z - eye.z), Math.abs(y - eye.y));
            float f = (float) CameraMath.clamp((d - fog[0]) / (fog[1] - fog[0]), 0, 1) * fog[5];
            r += (fog[2] - r) * f;
            g += (fog[3] - g) * f;
            b += (fog[4] - b) * f;
        }
        return new float[]{r, g, b, a};
    }

    /** @return half the border width at a point: ~2.5 screen pixels at its distance, at most 0.375 blocks */
    static float halfWidth(Vec3 eye, double x, double y, double z, double perPx) {
        return (float) Math.min(0.375, 1.25 * perPx * eye.distanceTo(new Vec3(x, y, z)));
    }

    /** @return the surface at a block corner: the highest of the four columns touching it, plus 0.2 */
    static float edgeHeight(Minecraft mc, int x, int z) {
        int h = Integer.MIN_VALUE;
        for (int dx = -1; dx <= 0; dx++)
            for (int dz = -1; dz <= 0; dz++) h = Math.max(h, mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x + dx, z + dz));
        return h + 0.2f;
    }

    /** The colony border, drawn at the end of the level render (see PlannerClient). */
    static void renderBorder(PoseStack pose, Camera cam) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 c = cam.getPosition();
        pose.pushPose();
        try {
            pose.translate(-c.x, -c.y, -c.z);
            border(pose, mc.renderBuffers().bufferSource());
        } finally {
            pose.popPose();
        }
    }

    /** Outlines in the world: the selected hut and an invalid placement anchor (red). */
    static void renderWorld(PoseStack pose, Camera cam) {
        Minecraft mc = Minecraft.getInstance();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        Vec3 c = cam.getPosition();
        pose.pushPose();
        try {
            pose.translate(-c.x, -c.y, -c.z);
            // Lines only after the border: switching buffers ends the previous batch.
            VertexConsumer lines = buffers.getBuffer(RenderType.lines());
            // The whole building's box: subtle on hover, full white when selected.
            if (hovered != null && hovered != selected) LevelRenderer.renderLineBox(pose, lines, aabb(hovered), 0.8f, 0.8f, 0.8f, 0.8f);
            if (selected != null) LevelRenderer.renderLineBox(pose, lines, aabb(selected), 1, 1, 1, 1);
            int[] hd = hoveredDeco != null && !hoveredDeco.equals(selectedDeco) ? box(hoveredDeco) : null, sd = selectedDeco != null ? box(selectedDeco) : null;
            if (hd != null) LevelRenderer.renderLineBox(pose, lines, new AABB(hd[0], hd[1], hd[2], hd[3] + 1, hd[4] + 1, hd[5] + 1).inflate(0.02), 0.8f, 0.8f, 0.8f, 0.8f);
            if (sd != null) LevelRenderer.renderLineBox(pose, lines, new AABB(sd[0], sd[1], sd[2], sd[3] + 1, sd[4] + 1, sd[5] + 1).inflate(0.02), 1, 1, 1, 1);
            OverlayView.renderWorld(pose, lines);
            PlanView.renderWorld(pose, lines);
            // The face a single piece's ghost snapped flush to: cyan.
            double[] sf = singleFace;
            if (sf != null) LevelRenderer.renderLineBox(pose, lines, new AABB(sf[0], sf[1], sf[2], sf[3], sf[4], sf[5]).inflate(0.06), 0.3f, 0.95f, 1f, 1f);
            LineRender.renderWorld(pose, lines);
            Others.renderWorld(pose, lines);
            FarBuildings.renderWorld(pose, lines);
            BlockPos[] f = isPlacing() ? footprint() : null;
            if (f != null) {
                boolean ok = invalidReason == null;
                AABB box = new AABB(f[0].getX(), f[0].getY(), f[0].getZ(), f[1].getX() + 1, f[1].getY() + 1, f[1].getZ() + 1).inflate(0.03);
                LevelRenderer.renderLineBox(pose, lines, box, ok ? 0.3f : 1f, ok ? 1f : 0.2f, ok ? 0.3f : 0.2f, 1);
                buffers.endBatch(RenderType.lines());
                // Invalid: a translucent red box over the whole footprint.
                if (!ok) {
                    VertexConsumer fill = buffers.getBuffer(RenderType.debugFilledBox());
                    LevelRenderer.addChainedFilledBoxVertices(pose, fill, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, 1f, 0.1f, 0.1f, 0.25f);
                    buffers.endBatch(RenderType.debugFilledBox());
                }
            }
            if (sf != null) {
                buffers.endBatch(RenderType.lines());
                VertexConsumer fill = buffers.getBuffer(RenderType.debugFilledBox());
                AABB fb = new AABB(sf[0], sf[1], sf[2], sf[3], sf[4], sf[5]).inflate(0.05);
                LevelRenderer.addChainedFilledBoxVertices(pose, fill, fb.minX, fb.minY, fb.minZ, fb.maxX, fb.maxY, fb.maxZ, 0.3f, 0.95f, 1f, 0.35f);
                buffers.endBatch(RenderType.debugFilledBox());
            }
        } finally {
            pose.popPose();
        }
        buffers.endBatch(RenderType.lines());
        // The end markers' translucent faces and chevrons: their own pass, after the lines.
        pose.pushPose();
        try {
            pose.translate(-c.x, -c.y, -c.z);
            EndMarkers.renderQuads(pose, buffers);
        } finally {
            pose.popPose();
        }
    }
}
