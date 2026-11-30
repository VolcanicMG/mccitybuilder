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
import static com.volcanicmg.mccitybuilder.client.Planner.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBorder.*;
import static com.volcanicmg.mccitybuilder.client.PlannerPlacing.*;
import static com.volcanicmg.mccitybuilder.client.PlannerDecos.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBuilders.*;

/**
 * The overhead camera: the drone and its height rig, zoom / pitch / turn, terrain sampling, and picking the world under the cursor.
 */
final class PlannerCamera {
    private PlannerCamera() {
    }

    static Marker camera;
    static CameraType previousCameraType;
    // The drone camera (the user owns its altitude), the smoothed ground under the screen centre (only scales speeds
    // and zoom steps), the ground point a turn pivots around, and the frame clock.
    static DroneCamera drone;
    static double groundCentre = Double.NaN, groundRaw;
    // The height loop (baseline, follow, ceiling, floor) around the drone; pure, see CameraRig.
    static CameraRig rig;
    // Column heights from the client level. Never MOTION_BLOCKING_NO_LEAVES: clients don't receive it (see Columns).
    static final Columns WORLD = new Columns(new Columns.Source() {
        @Override
        public boolean loaded(int x, int z) {
            var l = Minecraft.getInstance().level;
            // The chunk itself, not hasChunk: on a client that answers true for chunks it has dropped (seen on a server).
            return l != null && l.getChunkSource().getChunk(x >> 4, z >> 4, false) != null;
        }

        @Override
        public int motionBlocking(int x, int z) {
            return Minecraft.getInstance().level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        }

        @Override
        public boolean notGround(int x, int y, int z) {
            var st = Minecraft.getInstance().level.getBlockState(new BlockPos(x, y, z));
            return st.getBlock() instanceof net.minecraft.world.level.block.LeavesBlock || !st.blocksMotion() && st.getFluidState().isEmpty();
        }

        @Override
        public int minY() {
            return Minecraft.getInstance().level.getMinBuildHeight();
        }
    });
    static double[] turnPivot;
    static boolean turning, dragTurning;
    static long lastFrameNanos, lastSampleMs;
    static final double GROUND_TAU = 0.3, SAMPLE_RADIUS = 12, SAMPLE_STEP = 4, ENTRY_HEIGHT = 30, SPEED_HEIGHT = 20;
    static final double PICK_REACH = 1024;
    // Height above the ground when the planner last closed (client session); NaN until then.
    static double savedAbove = Double.NaN;
    /**
     * Moves the drone for this frame: WASD / screen-edge input (polled each frame, so release stops at once), Q/E turn
     * around the ground point at the screen centre, clearance above nearby terrain, and the loaded-area bound.
     */
    static void updateCamera(float partial) {
        if (!active || camera == null || drone == null) return;
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        double dt = lastFrameNanos == 0 ? 0 : Math.min(0.1, (now - lastFrameNanos) / 1e9);
        lastFrameNanos = now;
        if (System.currentTimeMillis() - lastSampleMs > 250) {
            lastSampleMs = System.currentTimeMillis();
            groundRaw = centreGround();
        }
        groundCentre = Double.isNaN(groundCentre) ? groundRaw : CameraMath.ease(groundCentre, groundRaw, dt, GROUND_TAU);
        // Never higher above the ground than the world still renders below the camera (see maxAbove).
        drone.maxAbove = maxAbove();
        rig.followTerrain = Config.FOLLOW_TERRAIN.get();
        // Bounds live in the drone, so turns, pans and the pivot all respect them: the loaded area (wins) and the colony.
        drone.circleX = mc.player.getX();
        drone.circleZ = mc.player.getZ();
        drone.circleR = Math.max(16, (mc.options.getEffectiveRenderDistance() - 1) * 16.0);
        drone.box = bounds;
        // The colony out of the loaded area (a teleport): the clamps would fight over unloaded land, so close instead.
        if (drone.outOfBounds()) {
            exit(Component.translatable("mccitybuilder.exit.left_colony"));
            return;
        }
        double right = 0, ahead = 0, turn = 0;
        // Shift: faster panning; the velocity eases to the new speed, so no jump on press or release.
        boolean fast = mc.screen instanceof PlannerScreen && mc.isWindowActive() && !PalettePanel.typing() && Screen.hasShiftDown();
        if (mc.screen instanceof PlannerScreen && mc.isWindowActive() && !PalettePanel.typing()) {
            if (PlannerClient.down(mc.options.keyUp.getKey().getValue())) ahead++;
            if (PlannerClient.down(mc.options.keyDown.getKey().getValue())) ahead--;
            if (PlannerClient.down(mc.options.keyRight.getKey().getValue())) right++;
            if (PlannerClient.down(mc.options.keyLeft.getKey().getValue())) right--;
            if (Config.EDGE_PAN.get()) {
                double mx = mc.mouseHandler.xpos() / mc.getWindow().getWidth(), my = mc.mouseHandler.ypos() / mc.getWindow().getHeight();
                if (mx <= 0.003) right--;
                if (mx >= 0.997) right++;
                if (my <= 0.003) ahead++;
                if (my >= 0.997) ahead--;
            }
            if (PlannerClient.down(org.lwjgl.glfw.GLFW.GLFW_KEY_Q)) turn--;
            if (PlannerClient.down(org.lwjgl.glfw.GLFW.GLFW_KEY_E)) turn++;
        }
        // The pivot is found when a turn starts and then moves along with any panning, so WASD and Q/E combine.
        if (turn != 0 && !turning) turnPivot = centrePoint();
        turning = turn != 0;
        rig.frame(WORLD, dt, right, ahead, turn * Config.TURN_SPEED.get(), turning || dragTurning ? turnPivot : null,
                Config.PAN_SPEED.get() / SPEED_HEIGHT * (fast ? Config.FAST_PAN.get() : 1), groundCentre);
        double y = drone.y();
        camera.setPos(drone.camX(), y, drone.camZ());
        camera.xo = camera.xOld = drone.camX();
        camera.yo = camera.yOld = y;
        camera.zo = camera.zOld = drone.camZ();
        camera.setYRot(drone.yaw);
        camera.setXRot(drone.pitch);
        camera.yRotO = drone.yaw;
        camera.xRotO = drone.pitch;
        if (isPlacing()) updatePreview();
        PlanView.refresh();
        PlanView.refreshLines();
    }

    /**
     * The zoom ceiling above the ground: {@link DroneCamera#MAX_ABOVE}, but vanilla skips sections more than the
     * render distance (in blocks) above or below the camera, so one section less than that.
     */
    static double maxAbove() {
        double rd = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16 - 16;
        return Math.max(Config.MIN_HEIGHT.get(), Math.min(DroneCamera.MAX_ABOVE, rd));
    }

    /** @return the camera's height above the smoothed ground under the screen centre (0 when unknown) */
    static double heightAboveGround() {
        return drone == null || Double.isNaN(baseline()) ? 0 : Math.max(0, drone.y() - baseline());
    }

    /** @return the terrain baseline under the camera, the one height reference (NaN before the first sample) */
    static double baseline() {
        return rig == null ? Double.NaN : rig.baseline();
    }

    /** Scroll: altitude only; with {@code zoomToCursor} the point under the cursor stays under it. */
    static void zoom(double notches, double fx, double fy) {
        Minecraft mc = Minecraft.getInstance();
        if (drone == null || mc.level == null) return;
        double ground = Double.isNaN(baseline()) ? drone.y() - 20 : baseline();
        double above = Math.max(1, drone.altitudeTarget - ground);
        double dAlt = rig.scroll(notches);
        if (Config.ZOOM_TO_CURSOR.get() && dAlt != 0) {
            BlockHitResult cur = pick(fx, fy);
            double[] mid = centrePoint();
            if (cur != null && mid != null) {
                double[] s = CameraMath.zoomShift(cur.getLocation().x - mid[0], cur.getLocation().z - mid[2], CameraMath.clamp(-dAlt / above, -1, 1), dAlt);
                drone.x += s[0];
                drone.z += s[1];
                drone.clampXZ();
            }
        }
    }

    /** Middle-drag: yaw and pitch around the screen-centre ground point found when the drag began. */
    static void startDragTurn() {
        turnPivot = centrePoint();
        dragTurning = true;
    }

    static void endDragTurn() {
        dragTurning = false;
    }

    static void dragTurn(float dyaw, float dpitch) {
        if (drone != null) drone.turn(turnPivot, dyaw, dpitch);
    }

    /** Toggles straight down / the default tilt, around the screen-centre ground point. */
    static void togglePitch() {
        if (drone == null) return;
        float target = drone.pitch >= DroneCamera.MAX_PITCH - 0.5f ? DroneCamera.DEFAULT_PITCH : DroneCamera.MAX_PITCH;
        drone.turn(centrePoint(), 0, target - drone.pitch);
    }

    /** @return the ground point at the screen centre, or null if the centre ray hits nothing in range */
    static double[] centrePoint() {
        BlockHitResult hit = pick(0.5, 0.5);
        return hit == null ? null : new double[]{hit.getLocation().x, hit.getLocation().y, hit.getLocation().z};
    }

    /**
     * Ground height under the screen centre (hit point); on a miss the last value, else the terrain around the camera.
     * Never derived from the camera's own height, which would feed back into it.
     */
    static double centreGround() {
        double[] p = centrePoint();
        if (p != null) return p[1];
        return !Double.isNaN(groundCentre) ? groundRaw : sampleTerrain(drone.x, drone.z, Minecraft.getInstance().level.getSeaLevel());
    }

    /** Surface heights (leaves ignored) on a 4-block grid within 12 of (x, z): the 75% quantile, or {@code fallback}. */
    static double sampleTerrain(double x, double z, double fallback) {
        return CameraMath.sampleQuantile(x, z, SAMPLE_RADIUS, SAMPLE_STEP, 0.75, fallback, WORLD::ground);
    }

    /**
     * Casts the ray under the mouse from the planner camera.
     *
     * @param fx mouse x as a fraction of the window width; @param fy mouse y as a fraction of its height
     * @return the block hit, or null (also for a block beyond render distance, which the player doesn't see)
     */
    static BlockHitResult pick(double fx, double fy) {
        Vec3[] r = ray(fx, fy);
        if (r == null) return null;
        BlockHitResult hit = Minecraft.getInstance().level.clip(new ClipContext(r[0], r[1], ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, camera));
        // Blocks the client holds but doesn't draw (beyond render distance) are a miss: everything further along the
        // ray is further from the camera too, so no re-clip.
        if (hit.getType() == HitResult.Type.MISS || FarBuildings.undrawn(hit.getBlockPos().getX(), hit.getBlockPos().getZ(), false)) return null;
        return hit;
    }

    /** @return the mouse ray {from, to} from the planner camera, or null without one */
    static Vec3[] ray(double fx, double fy) {
        Minecraft mc = Minecraft.getInstance();
        if (camera == null || drone == null || mc.level == null) return null;
        double aspect = (double) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        double[] d = CameraMath.ray(drone.yaw, drone.pitch, mc.options.fov().get(), aspect, fx * 2 - 1, 1 - fy * 2);
        // Far enough for shallow rays from the zoom ceiling (160 up at 30° is 320 to the centre alone).
        Vec3 from = camera.position();
        return new Vec3[]{from, from.add(d[0] * PICK_REACH, d[1] * PICK_REACH, d[2] * PICK_REACH)};
    }

    /**
     * The building or decoration under the mouse: a far building ({@link FarBuildings}: no drawn blocks, maybe no
     * blocks at all to hit) whose box the ray enters before the block hit, else what contains the block hit, else a
     * far building whose box holds the camera (last: from inside one, every ray would otherwise pick it).
     *
     * @param hit {@link #pick} at the same point (may be null)
     * @return an {@link IBuildingView}, a {@link Deco}, or null
     */
    static Object pickUnder(double fx, double fy, BlockHitResult hit) {
        Vec3[] r = ray(fx, fy);
        IBuildingView far = null, around = null;
        if (r != null) {
            double best = hit == null ? Double.MAX_VALUE : hit.getLocation().distanceToSqr(r[0]);
            for (IBuildingView b : FarBuildings.far()) {
                AABB box = aabb(b);
                if (box.contains(r[0])) {
                    around = b;
                    continue;
                }
                var at = box.clip(r[0], r[1]);
                if (at.isPresent() && at.get().distanceToSqr(r[0]) < best) {
                    best = at.get().distanceToSqr(r[0]);
                    far = b;
                }
            }
        }
        return far != null ? far : hit != null ? pickAt(hit.getBlockPos()) : around;
    }

    /** @return where a world point appears on screen {ndcX, ndcY}, or null when behind the camera */
    static double[] project(double x, double y, double z) {
        Minecraft mc = Minecraft.getInstance();
        if (camera == null || drone == null) return null;
        double aspect = (double) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
        return CameraMath.project(new double[]{camera.getX(), camera.getY(), camera.getZ()}, drone.yaw, drone.pitch, mc.options.fov().get(), aspect,
                new double[]{x, y, z});
    }
}
