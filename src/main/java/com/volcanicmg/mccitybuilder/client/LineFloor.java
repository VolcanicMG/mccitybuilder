package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.LineLevels;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Which floor the road / wall tool works on. On the surface nothing here changes anything: segments follow the top of
 * the land. Under it (the first-person camera in a cave, under a roof), the floor under the cursor and at the chain's
 * start are kept, new segments remember theirs ({@link Plan.Line#near}), and segments on other levels are out of the
 * tool's sight ({@link Plan#away}).
 */
final class LineFloor {
    /** Segments further than this above or below the cursor's floor aren't the tool's to snap to. */
    private static final int SIGHT = 6;
    // The floor under the cursor and at the chain's start, and whether each lies under the surface.
    private static int cursor = 64, begin = 64;
    private static boolean cursorDeep, beginDeep;
    // Floor levels along the segments below the surface, read again when the plan is laid out.
    private static final Map<Plan.Line, int[]> profiles = new HashMap<>();
    private static long read;

    private LineFloor() {
    }

    static void init() {
        Plan.levels = LineFloor::at;
    }

    private static boolean solid(int x, int y, int z) {
        var level = Minecraft.getInstance().level;
        if (level == null) return false;
        var st = level.getBlockState(new BlockPos(x, y, z));
        // Dripstone stands on a floor or hangs over it; it isn't one.
        return !st.is(Blocks.POINTED_DRIPSTONE) && !st.is(net.minecraft.tags.BlockTags.LEAVES) && (st.blocksMotion() || !st.getFluidState().isEmpty());
    }

    private static int surface(int x, int z) {
        Integer g = Planner.groundAt(x, z);
        return g == null ? 64 : g;
    }

    /** @return the floor level of a segment at a cell (off its middle line: stepped from there) */
    static int at(Plan.Line l, int x, int z) {
        if (l.near() == Plan.NO_BASE) return surface(x, z);
        if (System.currentTimeMillis() - read > 1000 || profiles.size() > 512) {
            read = System.currentTimeMillis();
            profiles.clear();
        }
        int[] c = LineLevels.cell(l, x, z), p = profiles.computeIfAbsent(l, k -> LineLevels.profile(k, LineFloor::solid));
        int y = p[LineLevels.nearest(l, x, z)];
        return c[0] == x && c[1] == z ? y : LineLevels.step(LineFloor::solid, x, z, y);
    }

    /** In first person the cursor also meets walls and ceilings: the floor in front of or under them. @return the hit on that floor */
    static BlockHitResult onFloor(BlockHitResult hit) {
        if (!FlyCamera.on || hit == null || hit.getDirection() == Direction.UP) return hit;
        BlockPos p = hit.getBlockPos().relative(hit.getDirection());
        int y = down(p);
        Vec3 n = Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(0.01), at = hit.getLocation().add(n);
        return new BlockHitResult(new Vec3(at.x, y, at.z), Direction.UP, new BlockPos(p.getX(), y - 1, p.getZ()), false);
    }

    /** @return the floor level at or below a block */
    private static int down(BlockPos p) {
        int y = p.getY(), stop = Math.max(Minecraft.getInstance().level.getMinBuildHeight(), y - 40);
        while (y > stop && !solid(p.getX(), y, p.getZ())) y--;
        return y + 1;
    }

    /** Each frame, before the tool aims: the cursor's floor and what the tool can't see from there. */
    static void aim(BlockHitResult hit) {
        if (hit != null) {
            int x = (int) Math.floor(hit.getLocation().x), z = (int) Math.floor(hit.getLocation().z), top = surface(x, z);
            int y = FlyCamera.on ? down(hit.getBlockPos()) : top;
            // The camera from above always means the surface.
            cursorDeep = FlyCamera.on && y != top;
            cursor = cursorDeep ? y : top;
            see(x, z);
        }
    }

    private static void see(int x, int z) {
        if (!cursorDeep && !beginDeep && PlanView.lines.stream().noneMatch(l -> l.near() != Plan.NO_BASE)) {
            Plan.away = Set.of();
            return;
        }
        Set<Plan.Line> out = new HashSet<>();
        int[] s = LineView.start;
        for (Plan.Line l : PlanView.lines) {
            boolean top = l.near() == Plan.NO_BASE;
            if (top && !cursorDeep || near(l, x, z, cursor) || s != null && (top && !beginDeep || near(l, s[0], s[1], begin))) continue;
            out.add(l);
        }
        Plan.away = out;
    }

    private static boolean near(Plan.Line l, int x, int z, int y) {
        int[] c = LineLevels.cell(l, x, z);
        return Math.abs(at(l, c[0], c[1]) - y) <= SIGHT;
    }

    /** A chain starts at {@code c}: on the floor of the segment it starts on, else on the cursor's. */
    static void begin(int[] c) {
        for (Plan.Line l : PlanView.lines)
            if (LineView.onLine(l, c)) {
                on(c, at(l, c[0], c[1]));
                return;
            }
        on(c, cursorDeep ? LineLevels.step(LineFloor::solid, c[0], c[1], cursor) : surface(c[0], c[1]));
    }

    /** The chain goes on from {@code c}, the end of {@code l}. */
    static void goOn(int[] c, Plan.Line l) {
        on(c, at(l, c[0], c[1]));
    }

    private static void on(int[] c, int y) {
        begin = y;
        beginDeep = y != surface(c[0], c[1]);
    }

    /** No chain: the cursor alone counts. */
    static void clear() {
        beginDeep = false;
    }

    /** @return true while the tool works below the surface: at the cursor or at the chain's start */
    static boolean deep() {
        return cursorDeep || LineView.start != null && beginDeep;
    }

    /** @return a new segment set on its floor: from the chain's start, else the cursor (the surface: unchanged) */
    static Plan.Line on(Plan.Line l) {
        if (!deep()) return l;
        int[] s = LineView.start;
        if (s == null) return l.withNear(cursor);
        if (l.x0() == s[0] && l.z0() == s[1]) return l.withNear(begin);
        // Past the start (a grown corner, the second leg of a connect): the floor followed there from the start.
        int y = begin, x = s[0], z = s[1];
        while (x != l.x0() || z != l.z0()) {
            if (x != l.x0()) x += Integer.signum(l.x0() - x);
            else z += Integer.signum(l.z0() - z);
            y = LineLevels.step(LineFloor::solid, x, z, y);
        }
        return l.withNear(y);
    }

    /** @return {@code l}, going on from the surface to under it, on the floor at its start */
    static Plan.Line onward(Plan.Line l) {
        return l.near() != Plan.NO_BASE || !deep() ? l : l.withNear(surface(l.x0(), l.z0()));
    }

    /** @return the floor level the tool's marks stand on at a cell */
    static int shown(int x, int z) {
        if (!deep()) return surface(x, z);
        int[] s = LineView.start, c = {x, z};
        if (s != null && s[0] == x && s[1] == z) return begin;
        for (Plan.Line l : PlanView.lines) if (LineView.onLine(l, c)) return at(l, x, z);
        return LineLevels.step(LineFloor::solid, x, z, cursor);
    }

    /** @return the segments by the group they are laid out in, or null when all are on the surface (one layout, as ever) */
    static int[] groups(List<Plan.Line> lines) {
        return lines.stream().allMatch(l -> l.near() == Plan.NO_BASE) ? null : LineLevels.groups(lines, LineFloor::at);
    }
}
