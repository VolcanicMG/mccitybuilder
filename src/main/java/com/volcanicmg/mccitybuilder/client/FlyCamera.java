package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.client.BlueprintHandler;
import com.volcanicmg.mccitybuilder.Config;
import com.volcanicmg.mccitybuilder.planner.CameraMath;
import com.volcanicmg.mccitybuilder.planner.DroneCamera;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * The planner's first-person camera: flies like spectator, but blocks stop it, so it only ever sees what a player there
 * could see. Usable anywhere, and the only camera in caves, where the overhead one would look at the land on top. It
 * shares the drone's yaw and pitch (rays, projection and key directions read those).
 */
public final class FlyCamera {
    private FlyCamera() {
    }

    static boolean on;
    // The player's own choice, kept for this game session (being forced into it in a cave doesn't count).
    private static boolean chosen;
    static Vec3 at = Vec3.ZERO;
    private static Vec3 v = Vec3.ZERO;
    private static double speed = 8;
    // Shift + wheel raises what is being placed: that press of Shift doesn't also sink the camera.
    static boolean shiftTaken;
    // The cave light, easing in and out, and when the place was last checked.
    private static double lamp;
    private static boolean inCave;
    private static long lastCave;
    private static final double LAMP = 0.6;
    /** Half the camera's width: more than the near plane, so it never looks into a block it touches. */
    private static final double HALF = 0.25;
    private static final double ACCEL_TAU = 0.06, MIN_SPEED = 2, MAX_SPEED = 40;
    private static final float MAX_PITCH = 89;

    private static AABB box(Vec3 p) {
        return new AABB(p.x - HALF, p.y - HALF, p.z - HALF, p.x + HALF, p.y + HALF, p.z + HALF);
    }

    // A touch smaller than the box, so resting against a wall (rounding) isn't being inside it.
    private static boolean free(Vec3 p) {
        return Minecraft.getInstance().level.noCollision(null, box(p).deflate(0.01));
    }

    /** For a planner that just opened. @return true when it starts in first person */
    static boolean startsOn(LocalPlayer p) {
        return chosen || underground(p.getEyePosition());
    }

    /**
     * @return true with land over {@code p}: a dimension with a roof, or most columns around have their natural top (or
     * water) well above it, so a house, a tree or a building on top of the cave doesn't change the answer
     */
    static boolean underground(Vec3 p) {
        var level = Minecraft.getInstance().level;
        if (level.dimensionType().hasCeiling()) return true;
        int over = 0, known = 0;
        for (int dx = -6; dx <= 6; dx += 6)
            for (int dz = -6; dz <= 6; dz += 6) {
                int x = (int) Math.floor(p.x) + dx, z = (int) Math.floor(p.z) + dz;
                Integer top = PlannerCamera.WORLD.ground(x, z);
                if (top == null) continue;
                known++;
                var st = level.getBlockState(new BlockPos(x, top - 1, z));
                if (top - p.y >= 3 && (PreviewGround.natural(st) || !st.getFluidState().isEmpty() || rock(level, x, (int) p.y + 3, top, z))) over++;
            }
        return over * 2 > known;
    }

    // Three natural blocks on each other between two heights: the land under a building, not the building.
    private static boolean rock(net.minecraft.world.level.Level level, int x, int from, int to, int z) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int n = 0;
        for (int y = from; y < to && n < 3; y++) n = PreviewGround.natural(level.getBlockState(p.set(x, y, z))) ? n + 1 : 0;
        return n == 3;
    }

    /** @return how strongly the view is lit (0 to 1, like night vision fading in): caves only, and only what is in sight */
    public static float lamp() {
        return Planner.active() && on ? (float) lamp : 0;
    }

    /** @return true while planning in a cave */
    static boolean cave() {
        return on && inCave && Planner.active();
    }

    /** @return true while the camera is so close to the player's own body that it would fill the view */
    static boolean hidesPlayer(Entity e) {
        return on && Planner.active() && e == Minecraft.getInstance().player && e.getBoundingBox().inflate(0.6).contains(at);
    }

    /** Starts at {@code from}, or at the player's eyes when that is inside a block. */
    static void start(Vec3 from) {
        Minecraft mc = Minecraft.getInstance();
        at = free(from) ? from : mc.player.getEyePosition();
        v = Vec3.ZERO;
        on = true;
        GuideCoach.flyHelp = false;
        inCave = underground(at);
        lastCave = 0;
        BlueprintHandler.getInstance().clearCache();
    }

    /** Between the two cameras. In a cave it stays in first person and says why. */
    static void toggle(PlannerScreen ui) {
        if (PlannerCamera.drone == null) return;
        if (!on) {
            chosen = true;
            start(PlannerCamera.camera.position());
            // Once the how-to card was read: the one thing that isn't obvious, each time.
            if (Config.FLY_TIP_SEEN.get()) ui.toast(Component.translatable("mccitybuilder.fly.on", Minecraft.getInstance().options.keyTogglePerspective.getTranslatedKeyMessage()));
        } else if (underground(at)) ui.toast(Component.translatable("mccitybuilder.fly.cave"));
        else {
            on = chosen = false;
            BlueprintHandler.getInstance().clearCache();
            Planner.startDrone(at.x, at.z, PlannerCamera.drone.yaw);
        }
    }

    /** Mouse look: up and down as far as straight. */
    static void look(float dyaw, float dpitch) {
        DroneCamera d = PlannerCamera.drone;
        d.yaw += dyaw;
        d.pitch = (float) CameraMath.clamp(d.pitch + dpitch, -MAX_PITCH, MAX_PITCH);
    }

    /** The wheel: flying speed, as in spectator. */
    static void scroll(double notches, PlannerScreen ui) {
        speed = CameraMath.clamp(speed * Math.pow(1.2, notches), MIN_SPEED, MAX_SPEED);
        ui.toast(Component.translatable("mccitybuilder.fly.speed", Math.round(speed)));
    }

    /** One frame: the game's own movement keys (jump up, sneak down, sprint faster) and Q / E to turn. */
    static void frame(double dt) {
        Minecraft mc = Minecraft.getInstance();
        long now = System.currentTimeMillis();
        if (now - lastCave > 250) {
            lastCave = now;
            boolean was = inCave;
            inCave = underground(at);
            // Previews leave their filler rock out in caves only (see PreviewGround).
            if (was != inCave) BlueprintHandler.getInstance().clearCache();
        }
        lamp = CameraMath.ease(lamp, inCave ? LAMP : 0, dt, 0.4);
        double right = 0, up = 0, ahead = 0;
        boolean fast = false;
        if (!Screen.hasShiftDown()) shiftTaken = false;
        if (mc.screen instanceof PlannerScreen && mc.isWindowActive() && !PalettePanel.typing()) {
            var o = mc.options;
            if (PlannerClient.down(o.keyUp.getKey().getValue())) ahead++;
            if (PlannerClient.down(o.keyDown.getKey().getValue())) ahead--;
            if (PlannerClient.down(o.keyRight.getKey().getValue())) right++;
            if (PlannerClient.down(o.keyLeft.getKey().getValue())) right--;
            if (PlannerClient.down(o.keyJump.getKey().getValue())) up++;
            if (!shiftTaken && PlannerClient.down(o.keyShift.getKey().getValue())) up--;
            fast = PlannerClient.down(o.keySprint.getKey().getValue());
            float turn = (float) (Config.TURN_SPEED.get() * dt);
            if (PlannerClient.down(org.lwjgl.glfw.GLFW.GLFW_KEY_Q)) look(-turn, 0);
            if (PlannerClient.down(org.lwjgl.glfw.GLFW.GLFW_KEY_E)) look(turn, 0);
        }
        move(dt, right, up, ahead, fast);
    }

    /** Eases to the wanted velocity and moves until a block, the loaded area or the colony's bounds stop it. */
    static void move(double dt, double right, double up, double ahead, boolean fast) {
        Minecraft mc = Minecraft.getInstance();
        DroneCamera d = PlannerCamera.drone;
        // A block appeared around the camera (something was built here): never look out from inside it.
        if (!free(at)) {
            at = nearestFree(at);
            v = Vec3.ZERO;
        }
        double[] h = CameraMath.pan(0, 0, d.yaw, right, ahead);
        double len = Math.sqrt(h[0] * h[0] + h[1] * h[1] + up * up), s = len < 1e-6 ? 0 : speed * (fast ? Config.FAST_PAN.get() : 1) / len;
        double k = 1 - Math.exp(-dt / ACCEL_TAU);
        v = v.add(new Vec3(h[0] * s, up * s, h[1] * s).subtract(v).scale(k));
        // The drone holds the bounds: clamp there first, so a wall still stops what is left of the step.
        d.x = at.x + v.x * dt;
        d.z = at.z + v.z * dt;
        d.clampXZ();
        double y = CameraMath.clamp(at.y + v.y * dt, mc.level.getMinBuildHeight(), mc.level.getMaxBuildHeight() + 64);
        at = at.add(Entity.collideBoundingBox(null, new Vec3(d.x - at.x, y - at.y, d.z - at.z), box(at), mc.level, List.of()));
        d.x = at.x;
        d.z = at.z;
        d.altitude = d.altitudeTarget = at.y;
    }

    private static Vec3 nearestFree(Vec3 p) {
        Vec3 best = null;
        for (BlockPos b : BlockPos.withinManhattan(BlockPos.containing(p), 6, 6, 6)) {
            Vec3 c = Vec3.atCenterOf(b);
            if ((best == null || c.distanceToSqr(p) < best.distanceToSqr(p)) && free(c)) best = c;
        }
        return best != null ? best : Minecraft.getInstance().player.getEyePosition();
    }
}
