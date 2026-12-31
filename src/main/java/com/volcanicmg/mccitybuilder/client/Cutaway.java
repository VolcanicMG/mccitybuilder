package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.blueprints.v1.BlueprintTagUtils;
import com.ldtteam.structurize.client.BlueprintHandler;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The underground view: every block at or above a floor level is left out where the renderer reads blocks (the mixins on
 * vanilla's and Sodium's chunk regions), so caves are open from above and rock shows a flat cut face. The colony's
 * buildings keep their first {@link #WALL} blocks above the floor, like a doll's house. The world itself is untouched;
 * the planner's rays and ground heights leave out the same blocks, so the cursor hits what is drawn.
 */
public final class Cutaway {
    /** No cut. */
    public static final int OFF = Integer.MAX_VALUE;
    /** How much of a building stands above the floor. */
    static final int WALL = 4;
    // Read by the chunk builder threads.
    private static volatile int depth = OFF;
    private static volatile int[][] kept = {};
    // The floor last used (this game session), and when the kept boxes were last read.
    private static int last = OFF;
    private static long lastKept;
    // The least light below the cut, and the light on cut rock.
    private static final int MIN_LIGHT = 6, ROCK_LIGHT = 11;

    private Cutaway() {
    }

    /** @return the first hidden y, or {@link #OFF} */
    public static int depth() {
        return depth;
    }

    public static boolean on() {
        return depth != OFF;
    }

    /** @return true when the block there is cut away: above the floor, and not the low part of a colony building */
    public static boolean hides(int x, int y, int z) {
        int d = depth;
        if (y < d) return false;
        if (y >= d + WALL) return true;
        for (int[] b : kept) if (x >= b[0] && x <= b[3] && y >= b[1] && y <= b[4] && z >= b[2] && z <= b[5]) return false;
        return true;
    }

    /** @return true when a thing standing at {@code y} is above everything drawn (a citizen on the floor isn't) */
    public static boolean above(double y) {
        return depth != OFF && y >= depth + WALL;
    }

    /**
     * @return the sky light to draw there: full in the open at the cut, dimmer on cut rock (so a cave's floor at this
     * level stands out from the rock around it), one less per block below; never less than the real light
     */
    public static int skyLight(int real, BlockGetter level, BlockPos pos) {
        int d = depth, y = pos.getY();
        if (d == OFF) return real;
        int l = y >= d ? y == d && hides(pos.getX(), y, pos.getZ()) && level.getBlockState(pos).canOcclude() ? ROCK_LIGHT : 15 : Math.max(MIN_LIGHT, 15 - (d - y));
        return Math.max(real, l);
    }

    // The last blueprint asked about and its answer: a preview asks once per block.
    private static Blueprint topOf;
    private static int top;

    /** @return the highest layer (blueprint y) a preview shows: {@link #WALL} blocks above its ground level */
    public static int top(Blueprint b) {
        if (b != topOf) {
            topOf = b;
            top = b.getPrimaryBlockOffset().getY() - BlueprintTagUtils.getGroundAnchorOffset(b, 1) + WALL;
        }
        return top;
    }

    /** On at the last floor used, else the player's own when they are underground, else a little under the land in view; or off. */
    static void toggle() {
        if (on()) {
            set(OFF);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;
        BlockPos p = mc.player.blockPosition();
        Integer land = Planner.groundAt(p.getX(), p.getZ());
        double under = PlannerCamera.baseline();
        set(last != OFF ? last : land != null && land - p.getY() >= 4 ? p.getY() : (int) Math.floor(Double.isNaN(under) ? p.getY() : under) - 12);
    }

    /** Moves the floor up or down. @return false when the view is off */
    static boolean step(int by) {
        if (!on()) return false;
        set(depth + by);
        return true;
    }

    /** Keeps the buildings' boxes current (a new, moved or upgraded one), once a second while on. */
    static void tick() {
        if (!on() || System.currentTimeMillis() - lastKept < 1000) return;
        int[][] now = boxes();
        if (Arrays.deepEquals(now, kept)) return;
        kept = now;
        redraw(depth - 1, depth + WALL);
    }

    private static int[][] boxes() {
        lastKept = System.currentTimeMillis();
        var c = Planner.colony();
        if (c == null) return new int[0][];
        return c.getClientBuildingManager().getBuildings().values().stream().filter(b -> b.getBuildingLevel() > 0).map(Planner::box).toArray(int[][]::new);
    }

    /** Moves the cut to {@code y} ({@link #OFF}: the normal view) and redraws the sections that look different. */
    static void set(int y) {
        Minecraft mc = Minecraft.getInstance();
        int was = depth;
        if (mc.level != null && y != OFF) y = Math.max(mc.level.getMinBuildHeight() + 1, Math.min(mc.level.getMaxBuildHeight(), y));
        if (y == was) return;
        depth = y;
        if (mc.level == null) return;
        if (y != OFF) {
            last = y;
            if (was == OFF) kept = boxes();
        }
        // On / off changes the light of everything below; a move only what is within the light's fall-off.
        boolean toggled = was == OFF || y == OFF;
        redraw(toggled ? mc.level.getMinBuildHeight() : Math.min(was, y) - 16, toggled ? mc.level.getMaxBuildHeight() - 1 : Math.max(was, y) + WALL);
        // Previews leave out their filler rock only while the view is on.
        if (toggled) BlueprintHandler.getInstance().clearCache();
    }

    /** Has the renderer build the sections between two heights again, over the whole view. */
    private static void redraw(int low, int high) {
        Minecraft mc = Minecraft.getInstance();
        int r = mc.options.getEffectiveRenderDistance() + 1;
        BlockPos c = mc.gameRenderer.getMainCamera().getBlockPosition();
        int cx = SectionPos.blockToSectionCoord(c.getX()), cz = SectionPos.blockToSectionCoord(c.getZ());
        int s0 = Math.max(mc.level.getMinSection(), SectionPos.blockToSectionCoord(low)), s1 = Math.min(mc.level.getMaxSection() - 1, SectionPos.blockToSectionCoord(high));
        for (int x = cx - r; x <= cx + r; x++)
            for (int z = cz - r; z <= cz + r; z++)
                for (int s = s0; s <= s1; s++) mc.levelRenderer.setSectionDirty(x, s, z);
    }

    /** A planner ray that passes through what is cut away. */
    static final class Ray extends ClipContext {
        Ray(Vec3 from, Vec3 to, Entity by) {
            super(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, by);
        }

        @Override
        public VoxelShape getBlockShape(BlockState state, BlockGetter level, BlockPos pos) {
            return hides(pos.getX(), pos.getY(), pos.getZ()) ? Shapes.empty() : super.getBlockShape(state, level, pos);
        }

        @Override
        public VoxelShape getFluidShape(FluidState state, BlockGetter level, BlockPos pos) {
            return hides(pos.getX(), pos.getY(), pos.getZ()) ? Shapes.empty() : super.getFluidShape(state, level, pos);
        }
    }
}
