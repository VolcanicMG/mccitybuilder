package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.LineLevels;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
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
    // The floor under the cursor and at the chain's start, and whether each lies under the surface.
    private static int cursor = 64, begin = 64;
    private static boolean cursorDeep, beginDeep;
    // The cell `begin` is the floor of, and whether every segment and the tool are on the surface (then nothing here counts).
    private static int[] beginAt = {0, 0};
    private static boolean flat = true;
    // Floor levels along the segments below the surface, read again when the plan is laid out.
    private static final Map<Plan.Line, int[]> profiles = new HashMap<>();
    private static long read;
    // The run's floor per cell asked for, for this frame and start.
    private static final Map<Long, Integer> runs = new HashMap<>();

    private LineFloor() {
    }

    static void init() {
        Plan.levels = LineFloor::meet;
        Plan.awayAt = LineFloor::away;
        Plan.pieceAwayAt = (b, c) -> {
            if (flat) return false;
            for (Plan.Line l : PlanView.lines) if (l.built() && PlanBuilt.lineKey(l).equals(b.key())) return Plan.isAway(l, c);
            return false;
        };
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
        int[] c = LineLevels.cell(l, x, z), p = profiles.get(l);
        if (p == null) profiles.put(l, p = l.built() ? built(l) : LineLevels.profile(l, LineFloor::solid));
        return LineLevels.walk(LineFloor::solid, c[0], c[1], p[LineLevels.nearest(l, x, z)], x, z);
    }

    /** A built segment lies where its pieces were laid (the blocks there now are its own); cells without one: the floor. */
    private static int[] built(Plan.Line l) {
        int[] out = LineLevels.profile(l, LineFloor::solid);
        for (Plan.BuiltPiece b : PlanView.builtPieces.getOrDefault(PlanBuilt.lineKey(l), List.of())) {
            Integer y = PieceCatalog.builtAt(l.pack(), b);
            if (y == null) continue;
            int dx = Integer.signum(l.x1() - l.x0()), dz = Integer.signum(l.z1() - l.z0());
            for (int k = 0; k < out.length; k++) {
                int x = l.x0() + dx * k, z = l.z0() + dz * k;
                if (x >= b.bx0() && x <= b.bx1() && z >= b.bz0() && z <= b.bz1()) out[k] = y;
            }
        }
        return out;
    }

    /** The level others meet a segment at: on the surface too, a built one's pieces count, not the top of its wall. */
    private static int meet(Plan.Line l, int x, int z) {
        if (l.near() == Plan.NO_BASE && l.built())
            for (Plan.BuiltPiece b : PlanView.builtPieces.getOrDefault(PlanBuilt.lineKey(l), List.of()))
                if (x >= b.bx0() && x <= b.bx1() && z >= b.bz0() && z <= b.bz1()) {
                    Integer y = PieceCatalog.builtAt(l.pack(), b);
                    if (y != null) return y;
                }
        return at(l, x, z);
    }

    /** @return true for a segment under the land at the cell of it nearest (x, z): out of the way of what goes over the top */
    static boolean under(Plan.Line l, int x, int z) {
        if (l.near() == Plan.NO_BASE) return false;
        int[] c = LineLevels.cell(l, x, z);
        return surface(c[0], c[1]) - at(l, c[0], c[1]) > LineLevels.APART;
    }

    // Whether the run being drawn passes c over or under segment l; without one, what the cursor sees.
    private static boolean away(Plan.Line l, int[] c) {
        if (flat) return false;
        // A route is searched over the top of the land, wherever the cursor is.
        if (LineView.start == null) return RouteView.on ? under(l, c[0], c[1]) : Plan.isAway(l);
        if (!deep() && l.near() == Plan.NO_BASE) return false;
        return Math.abs(meet(l, c[0], c[1]) - run(c[0], c[1])) > LineLevels.APART;
    }

    // The floor of the run being drawn at a cell.
    private static int run(int x, int z) {
        return deep() ? runs.computeIfAbsent(Plan.cell(x, z), k -> LineLevels.walk(LineFloor::solid, beginAt[0], beginAt[1], begin, x, z)) : surface(x, z);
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
        // A drag keeps what it started with (LineEdit.startDrag).
        runs.clear();
        if (hit == null || LineEdit.dragging()) return;
        int x = (int) Math.floor(hit.getLocation().x), z = (int) Math.floor(hit.getLocation().z), top = surface(x, z);
        // The camera from above always means the surface.
        int y = FlyCamera.on ? down(hit.getBlockPos()) : top;
        cursorDeep = y != top;
        cursor = y;
        // On a built piece in a cave (a wall's top): the floor of its segment.
        if (cursorDeep)
            for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++) {
                Plan.Line l = PlanView.lines.get(i);
                if (!l.built() || l.near() == Plan.NO_BASE) continue;
                for (PieceCatalog.Placed p : PlanView.linePieces.get(i))
                    if (PieceCatalog.covers(p.box(), new int[]{x, z}) && y >= p.y0() && y <= p.y0() + p.h()) cursor = at(l, x, z);
            }
        flat = !deep() && PlanView.lines.stream().allMatch(l -> l.near() == Plan.NO_BASE);
        if (flat) {
            Plan.away = Set.of();
            return;
        }
        Set<Plan.Line> out = new HashSet<>();
        for (Plan.Line l : PlanView.lines) {
            int[] c = LineLevels.cell(l, x, z);
            if ((l.near() != Plan.NO_BASE || cursorDeep) && Math.abs(meet(l, c[0], c[1]) - cursor) > LineLevels.APART) out.add(l);
        }
        Plan.away = out;
    }

    /** A chain starts at {@code c}: on the floor of the segment it starts on, nearest the cursor's, else on the cursor's. */
    static void begin(int[] c) {
        int y = cursorDeep ? LineLevels.step(LineFloor::solid, c[0], c[1], cursor) : surface(c[0], c[1]), best = Integer.MAX_VALUE;
        boolean deep = cursorDeep;
        for (Plan.Line l : PlanView.lines) {
            if (Plan.isAway(l) || !java.util.Arrays.equals(LineLevels.cell(l, c[0], c[1]), c)) continue;
            int d = Math.abs(meet(l, c[0], c[1]) - cursor);
            if (d >= best) continue;
            best = d;
            y = meet(l, c[0], c[1]);
            deep = l.near() != Plan.NO_BASE && y != surface(c[0], c[1]);
        }
        set(c, y, deep);
    }

    /** A chain over the top of the land. */
    static void surface(int[] c) {
        cursorDeep = false;
        set(c, surface(c[0], c[1]), false);
    }

    /** The chain goes on from {@code c}, the end of {@code l}. */
    static void goOn(int[] c, Plan.Line l) {
        int y = meet(l, c[0], c[1]);
        set(c, y, l.near() != Plan.NO_BASE && y != surface(c[0], c[1]));
    }

    /** The chain's start moved to {@code c}: the floor followed there. */
    static void moveTo(int[] c) {
        int y = run(c[0], c[1]);
        set(c, y, beginDeep && y != surface(c[0], c[1]));
    }

    private static void set(int[] c, int y, boolean deep) {
        runs.clear();
        begin = y;
        beginAt = c.clone();
        beginDeep = deep;
        if (deep) flat = false;
    }

    /** @return the chain start's floor for an undo step, null on the surface */
    static Integer kept() {
        return beginDeep ? begin : null;
    }

    /** Undo: the chain's start is back where it was. */
    static void restore(Integer y) {
        int[] s = LineView.start;
        if (s != null) set(s, y == null ? surface(s[0], s[1]) : y, y != null);
        else clear();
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
        // Past the start (a grown corner, the second leg of a connect) too: the floor followed there from the start.
        return l.withNear(run(l.x0(), l.z0()));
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
        for (Plan.Line l : PlanView.lines) if (LineView.onLine(l, c)) return meet(l, x, z);
        return LineLevels.step(LineFloor::solid, x, z, cursor);
    }

    /** @return the segments by the group they are laid out in, or null when all are on the surface (one layout, as ever) */
    static int[] groups(List<Plan.Line> lines) {
        return lines.stream().allMatch(l -> l.near() == Plan.NO_BASE) ? null : LineLevels.groups(lines, LineFloor::meet);
    }
}
