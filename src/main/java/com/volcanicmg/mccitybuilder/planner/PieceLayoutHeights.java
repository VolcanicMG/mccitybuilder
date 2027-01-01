package com.volcanicmg.mccitybuilder.planner;

import java.util.List;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayout.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutGround.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops.*;

/**
 * Ground levels of a segment's pieces and joints: follow / smooth / flat / chain modes, smoothing, and the climb clamp. Pure.
 */
public final class PieceLayoutHeights {
    private PieceLayoutHeights() {
    }

    // ---- heights ----

    /**
     * Ground levels for a segment's pieces, in order along the run.
     *
     * @param mode  {@link Plan#FOLLOW} (each on its own ground), {@link Plan#SMOOTH} (raised so neighbours differ by
     *              at most 1), {@link Plan#FLAT} (all at the highest ground under them) or {@link Plan#CHAIN} (all at
     *              the chain's level, {@link #chainBase})
     * @param own   each piece's ground (at its centre); @param high the highest ground under each piece
     * @param dy    blocks added; @param base the chain's level, or {@link Plan#NO_BASE}
     */
    public static int[] levels(int mode, int[] own, int[] high, int dy, int base) {
        int[] out;
        int max = Integer.MIN_VALUE;
        for (int h : high) max = Math.max(max, h);
        switch (mode) {
            case Plan.SMOOTH -> out = Roads.smooth(own, 1);
            case Plan.FLAT -> {
                out = new int[own.length];
                java.util.Arrays.fill(out, max);
            }
            case Plan.CHAIN -> {
                out = new int[own.length];
                java.util.Arrays.fill(out, chainBase(base, max));
            }
            default -> out = own.clone();
        }
        for (int i = 0; i < out.length; i++) out[i] += dy;
        return out;
    }

    /** @return the chain's level after a segment with this highest ground joins it: never below any of its ground */
    public static int chainBase(int base, int segMax) {
        return base == Plan.NO_BASE ? segMax : Math.max(base, segMax);
    }

    /**
     * A built joint's level is read from its anchor and today's ground offset, so one built before that offset was
     * corrected by {@code fix} blocks reads that much off. It stood at its arm's level then.
     *
     * @return the level it was built for
     */
    public static int builtLevel(int level, int fix, int arm) {
        return level + fix == arm ? arm : level;
    }

    /**
     * @return a joint piece's level: the highest of its own ground and the first pieces of the runs meeting it (those
     * pieces then take the same level, {@link #shareSeams}: one Y at every seam, runs step only further away)
     */
    public static int jointLevel(int own, int[] neighbours) {
        int best = own;
        for (int n : neighbours) best = Math.max(best, n);
        return best;
    }

    /** @return how far a joint's own ground counts lower: the highest of the heights set on the segments meeting there, if all are below 0 */
    public static int sunk(int[] raises) {
        return raises.length == 0 ? 0 : Math.min(0, java.util.Arrays.stream(raises).max().getAsInt());
    }

    /** Neighbour kinds for {@link #jointLevel(int, int[], int[])}: a run that follows the joint, a flat / chain run, a built run. */
    public static final int FOLLOWS = 0, FLAT = 1, BUILT = 2;

    /**
     * A joint touching built segments stands at their level (the world has their blocks, maybe from an older height
     * rule): the highest built neighbour, unless a flat / chain run is higher still (it doesn't move, so the joint
     * meets it instead, as {@link #jointLevel(int, int[])} does); with no built neighbour, that rule.
     *
     * @param kinds per neighbour, {@link #FOLLOWS}, {@link #FLAT} or {@link #BUILT}
     */
    public static int jointLevel(int own, int[] neighbours, int[] kinds) {
        int built = Integer.MIN_VALUE, flat = Integer.MIN_VALUE;
        for (int q = 0; q < neighbours.length; q++) {
            if (kinds[q] == BUILT) built = Math.max(built, neighbours[q]);
            if (kinds[q] == FLAT) flat = Math.max(flat, neighbours[q]);
        }
        return built != Integer.MIN_VALUE && flat <= built ? built : jointLevel(own, neighbours);
    }

    /**
     * {@link #jointLevel(int, int[], int[])} with each neighbour's chosen height over the joint (the player's alignment,
     * {@link PieceLayoutAlign#dy}): it asks for the joint that much under it, so joint and run don't keep lifting each other.
     */
    public static int jointLevel(int own, int[] neighbours, int[] kinds, int[] dy) {
        int[] nb = neighbours.clone();
        for (int q = 0; q < nb.length; q++) nb[q] -= dy[q];
        return jointLevel(own, nb, kinds);
    }

    /**
     * @return the levels with piece {@code idx} set to {@code level} (up or down) and the rest following outward, each
     * within one block of the piece before it and otherwise as it was: a smoothed run meeting a built joint
     */
    public static int[] setSmooth(int[] lv, int idx, int level) {
        int[] out = lv.clone();
        out[idx] = level;
        for (int k = idx + 1; k < out.length; k++) out[k] = Math.max(out[k - 1] - 1, Math.min(out[k - 1] + 1, lv[k]));
        for (int k = idx - 1; k >= 0; k--) out[k] = Math.max(out[k + 1] - 1, Math.min(out[k + 1] + 1, lv[k]));
        return out;
    }

    /** @return the index of the box {x0, z0, x1, z1} nearest the cell (Chebyshev distance, 0 inside), or -1 with none */
    public static int nearest(List<int[]> boxes, int[] c) {
        int best = -1, bestD = Integer.MAX_VALUE;
        for (int i = 0; i < boxes.size(); i++) {
            int[] b = boxes.get(i);
            int d = Math.max(Math.max(b[0] - c[0], c[0] - b[2]), Math.max(b[1] - c[1], c[1] - b[3]));
            d = Math.max(0, d);
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        return best;
    }

    /**
     * @return the levels with piece {@code idx} raised to at least {@code level} and the rest raised outward from it
     * so neighbours differ by at most 1 (never lowered): a smoothed run whose first piece rose to its joint
     */
    public static int[] raiseSmooth(int[] lv, int idx, int level) {
        int[] out = lv.clone();
        out[idx] = Math.max(out[idx], level);
        for (int k = idx + 1; k < out.length; k++) out[k] = Math.max(out[k], out[k - 1] - 1);
        for (int k = idx - 1; k >= 0; k--) out[k] = Math.max(out[k], out[k + 1] - 1);
        return out;
    }

    /**
     * Levels along a run with every seam at a cap or gate levelled: such a piece and the run pieces next to it take
     * the highest of their levels, so the pieces meet with no step (follow / smooth modes; flat runs are flat already).
     *
     * @param special which pieces are caps or gates
     */
    public static int[] shareSeams(int[] lv, boolean[] special) {
        int[] out = lv.clone();
        for (int i = 0; i < out.length; i++) {
            if (!special[i]) continue;
            int lo = Math.max(0, i - 1), hi = Math.min(out.length - 1, i + 1), m = Integer.MIN_VALUE;
            for (int k = lo; k <= hi; k++) m = Math.max(m, out[k]);
            for (int k = lo; k <= hi; k++) out[k] = m;
        }
        return out;
    }

    /**
     * Clamped road levels and where the climb couldn't be made walkable.
     *
     * @param lv    the levels
     * @param steep the tile left out of reach (a free end's lip onto its ground, a piece raised past its foundation
     *              or cut past its air, or a pinned tile two pins pull apart), or -1: all within reach
     */
    public record Clamp(int[] lv, int steep) {
    }

    /** No limit for {@link #clampClimb}'s cut / raise (a slope's own shape decides). */
    public static final int ANY = Integer.MAX_VALUE / 8;

    /**
     * How far a road piece may stand off its ground and stay whole: {max cut, max raise} in blocks. Raised, the lowest
     * block of every deck column (one with a block at or below the surface layer, {@code ground + 1}: it replaces the
     * ground's top block) must still rest on the land; cut, the layers above it must paste in every deck column (air or blocks replace the hill; substitution
     * leaves it on top of the deck). A one-layer piece: cut 0, raise 1 (it rests on the top ground block).
     */
    public static int[] cover(Grid g) {
        int cut = ANY, raise = ANY, deck = g.ground() + 1;
        for (int z = 0; z < g.sz(); z++)
            for (int x = 0; x < g.sx(); x++) {
                int b = -1;
                for (int y = 0; y < g.sy() && b < 0; y++) if (g.id(x, y, z) > 0) b = y;
                if (b < 0 || b > deck) continue;
                raise = Math.min(raise, deck + 1 - b);
                int c = 0;
                for (int y = deck + 1; y < g.sy() && g.id(x, y, z) != 0; y++) c++;
                cut = Math.min(cut, c);
            }
        return new int[]{cut == ANY ? 0 : cut, raise == ANY ? 1 : raise};
    }

    /**
     * The land a road piece has to clear: the middle height of each slice across the run (a trunk or a block at one
     * side doesn't count, a ridge across the road does), the highest of those.
     *
     * @param g      the ground at box cell x, z; @param box {x0, z0, x1, z1}; @param alongX the run goes along x
     */
    public static int land(java.util.function.IntBinaryOperator g, int[] box, boolean alongX) {
        int best = Integer.MIN_VALUE, n = alongX ? box[2] - box[0] : box[3] - box[1], across = alongX ? box[3] - box[1] : box[2] - box[0];
        for (int i = 0; i <= n; i++) {
            int[] s = new int[across + 1];
            for (int k = 0; k <= across; k++) s[k] = alongX ? g.applyAsInt(box[0] + i, box[1] + k) : g.applyAsInt(box[0] + k, box[1] + i);
            java.util.Arrays.sort(s);
            best = Math.max(best, s[across / 2]);
        }
        return best;
    }

    /**
     * @param own   the piece's ground level; @param land {@link #land} under it; @param cover its {@link #cover}
     * @return {lowest, highest} level it may stand at: cut no deeper than its air (from its own ground, and never so
     * that land elsewhere under it stays as a roof over the deck), raised no higher than its foundation unless that
     * land asks for it (uneven ground under a rigid piece otherwise isn't held against it)
     */
    public static int[] bounds(int own, int land, int[] cover) {
        int min = Math.max(own, land) - cover[0];
        return new int[]{min, Math.max(own + cover[1], min)};
    }

    /**
     * Road levels with no hard step over {@code step} blocks at any seam (1 for walking: a player jumps one, two is a
     * wall), the run's free ends within one block of their ground (no lip onto the road), and each piece within its
     * {@link #cover} (never floating over air or buried under the hill). A climb too steep is spread half by raising
     * the low side and half by cutting into the high side, ties raised, each only as far as the piece allows (the
     * rest goes the other way); tiles already within reach are left as they are. Pinned tiles keep their level and the
     * climb spreads away from them. Tried in order: free ends exactly on their ground, then within one; then (too steep
     * for the run or its pieces) with the cover only where it can hold (the least out of reach first), then without the
     * free ends too, then the pins alone: every seam stays within reach and the tile furthest out of reach is reported as {@link Clamp#steep}. Two pins too close for their
     * difference: the lower one is raised and reported.
     *
     * @param lv     the run's levels (without the player's hand steps)
     * @param seam   per seam (tile i to i + 1) the rise a slope there covers, signed as {@code lv[i + 1] - lv[i]}; 0 plain
     * @param fixed  tiles that keep their level: a joint's end tiles, a cap against a slope
     * @param ground per tile the level it would stand at on its own ground
     * @param free   the run's free ends (no joint or other segment there): kept within one of their ground
     * @param min    per tile the lowest level its piece stays whole at (its {@link #cover} cut below the highest ground
     *               under it; -{@link #ANY}: no limit)
     * @param max    per tile the highest, likewise (its raise over the lowest ground under it; {@link #ANY}: no limit)
     * @param step   the most a plain seam may step: 1, or a set's tallest slope when steps are shaped for slopes to cover
     */
    public static Clamp clampClimb(int[] lv, int[] seam, boolean[] fixed, int[] ground, boolean[] free, int[] min, int[] max, int step) {
        int n = lv.length;
        if (n == 0) return new Clamp(lv.clone(), -1);
        // Each seam's covered rise taken out: every seam then wants its two sides level.
        int[] off = new int[n], g = new int[n];
        for (int i = 1; i < n; i++) off[i] = off[i - 1] + seam[i - 1];
        for (int i = 0; i < n; i++) g[i] = lv[i] - off[i];
        // {free-end slack (-1: not held), cover held}
        int[][] tries = {{0, 1}, {1, 1}, {1, 0}, {-1, 1}, {-1, 0}};
        int[] out = null;
        boolean relaxed = false;
        for (int t = 0; t < tries.length && out == null; t++) {
            int[] lo = new int[n], hi = new int[n];
            for (int i = 0; i < n; i++) {
                lo[i] = fixed[i] ? g[i] : Integer.MIN_VALUE / 2;
                hi[i] = fixed[i] ? g[i] : Integer.MAX_VALUE / 2;
                if (free[i] && tries[t][0] >= 0) {
                    lo[i] = Math.max(lo[i], ground[i] - off[i] - tries[t][0]);
                    hi[i] = Math.min(hi[i], ground[i] - off[i] + tries[t][0]);
                }
                if (tries[t][1] == 1 && !fixed[i]) {
                    lo[i] = Math.max(lo[i], min[i] - off[i]);
                    hi[i] = Math.min(hi[i], max[i] - off[i]);
                }
            }
            out = within(g, lo, hi, step);
            relaxed = t >= 2;
            if (out != null && tries[t][1] == 0) out = keep(g, out, lo, hi, fixed, shift(min, negate(off)), shift(max, negate(off)), step);
        }
        // Pins too close for their difference: each tile at least every pin's level less the distance (lower pins raised).
        boolean pinsHold = out != null;
        if (!pinsHold) {
            int[] lo = new int[n];
            for (int i = 0; i < n; i++) lo[i] = fixed[i] ? g[i] : Integer.MIN_VALUE / 2;
            int[] low = Roads.smooth(lo, step), mid = mid(g, step);
            out = new int[n];
            for (int i = 0; i < n; i++) out[i] = Math.max(low[i], mid[i]);
        }
        out = shift(out, off);
        int steep = -1, worst = 0;
        for (int i = 0; i < n && (relaxed || !pinsHold); i++) {
            int d = out[i] - ground[i];
            int over = Math.max(free[i] ? Math.abs(d) - 1 : 0, Math.max(out[i] - max[i], min[i] - out[i]));
            if (over > worst) {
                worst = over;
                steep = i;
            }
        }
        for (int i = 0; i < n && steep < 0 && !pinsHold; i++) if (fixed[i] && out[i] != lv[i]) steep = i;
        return new Clamp(out, steep);
    }

    /**
     * A climb not every piece's cover can hold: the covers that still can are kept, buried before floating, the least
     * out of reach first, so one spot too steep doesn't bury the rest of the road.
     *
     * @param out the levels within {@code lo} / {@code hi} alone (both narrowed here); @param min, max per tile its cover
     */
    private static int[] keep(int[] g, int[] out, int[] lo, int[] hi, boolean[] fixed, int[] min, int[] max, int step) {
        int[] first = out;
        for (int side = 0; side < 2; side++) {
            boolean low = side == 0;
            List<Integer> order = new java.util.ArrayList<>();
            for (int i = 0; i < g.length; i++) if (!fixed[i]) order.add(i);
            order.sort(java.util.Comparator.comparingInt(i -> low ? min[i] - first[i] : first[i] - max[i]));
            for (int i : order) {
                int[] b = low ? lo : hi;
                int was = b[i];
                b[i] = low ? Math.max(was, min[i]) : Math.min(was, max[i]);
                int[] r = within(g, lo, hi, step);
                if (r == null) b[i] = was;
                else out = r;
            }
        }
        return out;
    }

    /**
     * @return {@code g} moved as little as the bounds and the step allow (its {@link #mid} clamped into the bounds
     * spread {@code step} a tile), or null when the bounds can't all hold
     */
    static int[] within(int[] g, int[] lo, int[] hi, int step) {
        int[] low = Roads.smooth(lo, step), high = negate(Roads.smooth(negate(hi), step)), mid = mid(g, step), out = new int[g.length];
        for (int i = 0; i < g.length; i++) {
            if (low[i] > high[i]) return null;
            out[i] = Math.max(low[i], Math.min(high[i], mid[i]));
        }
        return out;
    }

    /** @return the midpoint of {@code g}'s raised envelope and its cut one (raising the negated levels), ties raised */
    static int[] mid(int[] g, int step) {
        int[] up = Roads.smooth(g, step), down = Roads.smooth(negate(g), step), out = new int[g.length];
        for (int i = 0; i < g.length; i++) out[i] = Math.floorDiv(up[i] - down[i] + 1, 2);
        return out;
    }

    static int[] shift(int[] a, int[] off) {
        int[] out = a.clone();
        for (int i = 0; i < a.length; i++) out[i] += off[i];
        return out;
    }

    static int[] negate(int[] a) {
        int[] out = new int[a.length];
        for (int i = 0; i < a.length; i++) out[i] = -a[i];
        return out;
    }
}
