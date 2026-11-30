package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.PieceLayout.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutGround.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops.*;

/**
 * Slope pieces of a run: measuring a slope from its blocks, matching it to the straights, and choosing which tiles swap for slopes where the ground rises. Pure.
 */
public final class PieceLayoutSlopes {
    private PieceLayoutSlopes() {
    }

    // ---- slopes ----

    /**
     * A piece measured from its blocks in a normalised frame: the run along x, the low end at x = 0 (the blueprint
     * turned by {@code turns}: a quarter turn back when it runs along z, half a turn when its far end was the low one).
     * Heights are in half blocks above the ground layer, so a bottom slab's top is one below a full block's.
     *
     * @param length    the run length; {@code across} the box's width across it
     * @param width     the deck's width across the run (the most common per-slice width)
     * @param rise      the deck's height difference end to end, in whole blocks (rounded down)
     * @param lowDeck   the deck's surface at the low end, {@code highDeck} at the high end (half blocks above ground)
     * @param turns     quarter turns (clockwise, as {@link Grid#turned}) from the blueprint to this frame
     * @param monotonic the deck never drops from the low end to the high end
     * @param lowFace   the face at the low end, {@code highFace} at the high one (cells: half-block height, lateral;
     *                  a straight's start and end faces)
     */
    public record SlopeShape(int length, int across, int width, int rise, int lowDeck, int highDeck, int turns, boolean monotonic,
                             Set<Long> lowFace, Set<Long> highFace) {
        /** @return the low end is at the blueprint's local 0 along its run */
        public boolean lowAtStart() {
            return turns == 0 || turns == 3;
        }
    }

    /**
     * Measures a piece's deck: per slice across the run, the walkable top surface is the lowest top height that the
     * most columns sit at or up to a block above (kerbs and rails count, a lamp or a foundation stub doesn't).
     *
     * @param axis the run's axis in the blueprint (0 along x, 1 along z, -1 the longer side), as {@link PieceSets.Piece#axis}
     */
    public static SlopeShape analyse(Grid g, int axis) {
        int turns = 0;
        if (axis == 1 || axis < 0 && g.sz() > g.sx()) {
            g = g.turned(3);
            turns = 3;
        }
        int[] deck = decks(g);
        int sx = g.sx(), sz = g.sz(), first = 0, last = sx - 1;
        while (first < sx && deck[first] == 0) first++;
        while (last >= 0 && deck[last] == 0) last--;
        if (first > last) return new SlopeShape(sx, sz, 0, 0, 0, 0, turns, false, Set.of(), Set.of());
        if (deck[first] > deck[last]) {
            // Turned, not mirrored: placing turns it the same way, so asymmetric kerbs stay on their side.
            g = g.turned(2);
            turns = (turns + 2) & 3;
            deck = decks(g);
            int t = first;
            first = sx - 1 - last;
            last = sx - 1 - t;
        }
        boolean mono = true;
        int[] width = new int[sx];
        for (int x = 0, prev = 0; x < sx; x++) {
            for (int z = 0; z < sz; z++) {
                int u = top(g, x, z);
                if (deck[x] > 0 && u > 0 && Math.abs(u - deck[x]) <= 2) width[x]++;
            }
            if (deck[x] > 0) {
                mono &= deck[x] >= prev;
                prev = deck[x];
            }
        }
        int[] counts = new int[sz + 1];
        for (int x = first; x <= last; x++) counts[width[x]]++;
        int w = sz;
        for (int k = sz; k > 0; k--) if (counts[k] > counts[w]) w = k;
        int lo = deck[first] - 2 * g.ground(), hi = deck[last] - 2 * g.ground();
        return new SlopeShape(sx, sz, w, (hi - lo) / 2, lo, hi, turns, mono, face(g, 2), face(g, 0));
    }

    /**
     * @param face 0 east (+x end), 1 south (+z), 2 west, 3 north, as {@link #snapFlush} names a piece's faces
     * @return how much higher (whole blocks, rounded down) the deck is at that face than at the opposite one, never
     * below 0: a slope's high end gives its rise, its low end and a straight 0
     */
    public static int faceRise(Grid g, int face) {
        // Faces 1 / 3 along x: turned so z becomes x (turned(3) keeps the start at 0).
        if (face % 2 == 1) g = g.turned(3);
        int[] deck = decks(g);
        int first = 0, last = deck.length - 1;
        while (first < deck.length && deck[first] == 0) first++;
        while (last >= 0 && deck[last] == 0) last--;
        if (first > last) return 0;
        int at = face == 0 || face == 1 ? deck[last] : deck[first], other = face == 0 || face == 1 ? deck[first] : deck[last];
        return Math.max(0, at - other) / 2;
    }

    // Per slice along x, the deck's surface in half blocks from the grid's bottom (0: an empty slice).
    static int[] decks(Grid g) {
        int[] deck = new int[g.sx()];
        for (int x = 0; x < g.sx(); x++) {
            int best = 0, bestN = 0;
            for (int z = 0; z < g.sz(); z++) {
                int t = top(g, x, z), c = 0;
                if (t == 0) continue;
                for (int z2 = 0; z2 < g.sz(); z2++) {
                    int u = top(g, x, z2);
                    if (u >= t && u <= t + 2) c++;
                }
                if (c > bestN || c == bestN && t < best) {
                    best = t;
                    bestN = c;
                }
            }
            deck[x] = best;
        }
        return deck;
    }

    // A column's top surface in half blocks from the grid's bottom (0: no block).
    static int top(Grid g, int x, int z) {
        for (int y = g.sy() - 1; y >= 0; y--) if (g.id(x, y, z) > 0) return 2 * y + (g.half(x, y, z) ? 1 : 2);
        return 0;
    }

    // A face's cells from the first layer inward holding a block: (half-block height + 1000) * 65536 + lateral + 30000.
    static Set<Long> face(Grid g, int face) {
        int layer = 0;
        while (layer < g.sx() - 1 && g.slice(face, layer) == 0) layer++;
        int x = face == 0 ? g.sx() - 1 - layer : layer;
        Set<Long> out = new java.util.HashSet<>();
        for (int y = 0; y < g.sy(); y++)
            for (int z = 0; z < g.sz(); z++)
                if (g.id(x, y, z) > 0) {
                    long v = (long) (2 * (y - g.ground()) + 1000) * 65536 + z + 30000;
                    out.add(v);
                    if (!g.half(x, y, z)) out.add(v + 65536);
                }
        return out;
    }

    /** {@link #autoEligible(SlopeShape, SlopeShape)} against the straight's grid (measured on every call). */
    public static boolean autoEligible(SlopeShape s, Grid straight, int axis) {
        return autoEligible(s, analyse(straight, axis));
    }

    /**
     * @param s        a SLOPE piece's shape ({@link #analyse})
     * @param straight the line's primary straight's shape ({@link #analyse}; cache it per set)
     * @return true when the planner may swap the slope in by itself: its deck only climbs, by whole blocks (at least
     * 1); it is as wide as the straight; its low end's surface is the straight's and its high end's the straight's
     * raised by the rise (no slab lip); and both end faces continue the straight's (Jaccard at least 0.8, the high end
     * against the straight raised by the rise, fill below the straight's face not counted), going up and going down
     * ({@link #autoFit})
     */
    public static boolean autoEligible(SlopeShape s, SlopeShape straight) {
        return autoFit(s, straight) != NO_FIT;
    }

    /** {@link #autoFit} results: not eligible; going down turned half round; going down mirrored. */
    public static final int NO_FIT = -1, DOWN_TURNED = 0, DOWN_MIRRORED = 1;

    /**
     * {@link #autoEligible}'s checks, and how the slope goes down a run: turned half round (as Structurize turns it,
     * asymmetric kerbs and rails swap sides) when its faces still match that way, else mirrored (they stay on their
     * side) when that matches. Going up it is placed as measured.
     *
     * @return {@link #NO_FIT}, {@link #DOWN_TURNED} or {@link #DOWN_MIRRORED}; {@link #slopeOrient} places it that way
     */
    public static int autoFit(SlopeShape s, SlopeShape straight) {
        SlopeShape t = straight;
        if (!s.monotonic() || s.rise() < 1 || s.width() != t.width() || t.lowDeck() != t.highDeck()) return NO_FIT;
        if (s.lowDeck() != t.lowDeck() || s.highDeck() != t.lowDeck() + 2 * s.rise()) return NO_FIT;
        int r = 2 * s.rise();
        if (faceMatch(t.highFace(), s.lowFace(), 0) < 0.8 || faceMatch(t.lowFace(), s.highFace(), r) < 0.8) return NO_FIT;
        // Turned half round its faces swap sides across the run; mirrored along the run they don't.
        Set<Long> lowT = flip(s.lowFace(), s.across()), highT = flip(s.highFace(), s.across());
        if (faceMatch(t.lowFace(), lowT, 0) >= 0.8 && faceMatch(t.highFace(), highT, r) >= 0.8) return DOWN_TURNED;
        if (faceMatch(t.lowFace(), s.lowFace(), 0) >= 0.8 && faceMatch(t.highFace(), s.highFace(), r) >= 0.8) return DOWN_MIRRORED;
        return NO_FIT;
    }

    // A face's cells with the lateral mirrored across a box this wide.
    static Set<Long> flip(Set<Long> face, int across) {
        Set<Long> out = new java.util.HashSet<>();
        for (long v : face) {
            long lat = (v & 0xFFFF) - 30000;
            out.add(v - lat + (across - 1 - lat));
        }
        return out;
    }

    // Jaccard of the straight's face raised by r half blocks against the slope's, the slope's cells below it dropped.
    static double faceMatch(Set<Long> straight, Set<Long> slope, int r) {
        Set<Long> a = new java.util.HashSet<>(), b = new java.util.HashSet<>();
        long min = Long.MAX_VALUE;
        for (long v : straight) {
            a.add(v + (long) r * 65536);
            min = Math.min(min, (v >> 16) + r);
        }
        for (long v : slope) if ((v >> 16) >= min) b.add(v);
        return jaccard(a, b, 0);
    }

    /**
     * @param dir      the run's direction (0 east, 1 south, 2 west, 3 north)
     * @param lowFirst the slope's low end faces the run's start ({@link SlopeSwaps#lowFirst})
     * @return the quarter turns (clockwise, never mirrored) to place the slope's blueprint with: the transform
     * {@link #analyse} measured it in, then turned to climb along the run (or against it)
     */
    public static int slopeOrient(SlopeShape s, int dir, boolean lowFirst) {
        return (s.turns() + (lowFirst ? dir : dir + 2)) & 3;
    }

    /**
     * @param straightDir the direction the run's straights point their own +x (the run's direction, or the opposite
     *                    for a flipped run: {@link #straightTurns} turns them half round)
     * @param lowFirst    the slope's low end faces the run's start; @param runDir the run's direction
     * @param fit         {@link #autoFit}'s answer
     * @return the orientation ({@link #ORIENTS}: turns, with {@link #MIRROR}) to place the slope with: as measured and
     * turned when it climbs the way the straights point, else turned half round ({@link #DOWN_TURNED}) or mirrored
     * along the run ({@link #DOWN_MIRRORED}), exactly the transforms {@link #autoFit} checked
     */
    public static int slopeOrient(SlopeShape s, int runDir, boolean lowFirst, int straightDir, int fit) {
        // Where low-to-high points in the world.
        int up = lowFirst ? runDir : (runDir + 2) & 3;
        if (fit != DOWN_MIRRORED || up == (straightDir & 3)) return (s.turns() + up) & 3;
        // Measured (low to high along +x), mirrored along x (now along -x), turned to point up:
        // turn(up - 2) . mirror . turn(turns) = turn(up - 2 - turns) . mirror.
        return MIRROR | ((up + 2 - s.turns()) & 3);
    }

    /**
     * Slopes swapped into a laid-out run.
     *
     * @param slope    per tile, the index into the eligible list, or -1: the tile stays as it was
     * @param lowFirst per slope tile, its low end faces the run's start (lower tile indices)
     * @param lv       the levels after the swap (a slope's level is its low end's; only stacks move)
     */
    public record SlopeSwaps(int[] slope, boolean[] lowFirst, int[] lv, int[] filler) {
    }

    /** {@link #slopeSwaps(int[], int[], boolean[], boolean[], List, int[])} with slopes only as long as their tiles. */
    public static SlopeSwaps slopeSwaps(int[] lv, int[] tileLens, boolean[] locked, boolean[] fixedByJoint, List<SlopeShape> eligible) {
        return slopeSwaps(lv, tileLens, locked, fixedByJoint, eligible, new int[0]);
    }

    /**
     * Swaps slopes in for steps, never re-tiling: at each step between neighbouring tiles (Δ = hi - lo), 1 to 3
     * tiles on the low side, all at lo, become slopes whose rises sum to Δ: a slope of the tile's length, or a shorter
     * one with a straight of the rest ({@code fillers}; the straight on the tile's low side, so the slope meets the high
     * side). The gentlest (longest slopes) group wins, then the fewest pieces, then the lowest indices into
     * {@code eligible}. A steady grade (steps the same
     * way, one after another) becomes one continuous climb, each slope starting where the last one ends. No zig-zag:
     * the tile past the high one is not lower than hi and the one past the low end not higher than lo (a one-tile
     * bump keeps its steps), and slopes going opposite ways keep a plain tile between them (else neither is swapped).
     *
     * @param lv           the run's levels (after levels, shareSeams and the filler; before pieces stepped by hand)
     * @param tileLens     each tile's length along the run
     * @param locked       tiles never swapped: gates, caps, crops, built, stepped by hand
     * @param fixedByJoint tiles a joint re-levels afterwards (next to a joint or its seam piece): never swapped, and
     *                     no slope may end against one
     * @param eligible     the set's slopes that pass {@link #autoEligible}, sorted by path (ties go to the lowest index)
     * @param fillers      the straights' lengths that may share a tile with a shorter slope
     * @return per tile the slope, its way round, the levels, and the filler straight's length (0: none)
     */
    public static SlopeSwaps slopeSwaps(int[] lv, int[] tileLens, boolean[] locked, boolean[] fixedByJoint, List<SlopeShape> eligible, int[] fillers) {
        int n = lv.length;
        // Candidates per step: {low-end tile, high-end tile of the group, +1 up / -1 down, slope indices from the low end...}.
        List<int[]> groups = new ArrayList<>();
        for (int p = 0; p + 1 < n; p++) {
            int d = lv[p + 1] - lv[p];
            if (d == 0) continue;
            // step: from the high tile toward the low side.
            int hiT = d > 0 ? p + 1 : p, step = d > 0 ? -1 : 1, past = hiT - step, lo = lv[hiT] - Math.abs(d);
            if (fixedByJoint[hiT] || past >= 0 && past < n && lv[past] < lv[hiT]) continue;
            int[] best = null;
            int bestLen = 0;
            for (int k = 1; k <= 3; k++) {
                int[] lens = new int[k];
                boolean ok = true;
                for (int i = 0; i < k && ok; i++) {
                    // lens[0] is the tile at the group's low end.
                    int t = hiT + step * (k - i);
                    ok = t >= 0 && t < n && !locked[t] && !fixedByJoint[t] && lv[t] == lo;
                    if (ok) lens[i] = tileLens[t];
                }
                int nb = hiT + step * (k + 1);
                if (!ok || nb >= 0 && nb < n && (lv[nb] > lo || fixedByJoint[nb])) continue;
                int[] score = {0};
                int[] c = combo(eligible, lens, fillers, Math.abs(d), new int[k], 0, 0, score);
                int len = score[0];
                if (c != null && len > bestLen) {
                    best = new int[k + 3];
                    best[0] = hiT + step * k;
                    best[1] = hiT + step;
                    best[2] = -step;
                    System.arraycopy(c, 0, best, 3, k);
                    bestLen = len;
                }
            }
            if (best != null) groups.add(best);
        }
        // Opposite ways with no plain tile between (a V, or overlapping): neither, so the result is symmetric.
        boolean[] drop = new boolean[groups.size()];
        for (int i = 0; i < groups.size(); i++)
            for (int j = i + 1; j < groups.size(); j++) {
                int[] a = groups.get(i), b = groups.get(j);
                int gap = Math.max(Math.min(a[0], a[1]), Math.min(b[0], b[1])) - Math.min(Math.max(a[0], a[1]), Math.max(b[0], b[1]));
                if (a[2] != b[2] && gap <= 1) drop[i] = drop[j] = true;
            }
        int[] slope = new int[n], out = lv.clone(), filler = new int[n];
        java.util.Arrays.fill(slope, -1);
        boolean[] lowFirst = new boolean[n];
        for (int i = 0; i < groups.size(); i++) {
            if (drop[i]) continue;
            int[] g = groups.get(i);
            int level = lv[g[0]];
            // From the low end toward the high tile: up runs toward higher indices (g[2] = 1), down toward lower.
            for (int q = 3; q < g.length; q++) {
                int t = g[0] + g[2] * (q - 3);
                slope[t] = g[q];
                lowFirst[t] = g[2] > 0;
                out[t] = level;
                filler[t] = tileLens[t] - eligible.get(g[q]).length();
                level += eligible.get(g[q]).rise();
            }
        }
        return new SlopeSwaps(slope, lowFirst, out, filler);
    }

    /**
     * The slopes (from tile i on) whose rises sum to {@code rise}, each its tile's length or shorter with a filler of
     * the rest: the longest in all (gentlest), the lexicographically first of those. @param score in: the sum so
     * far's best; out: the best's sum. @return the best, or null
     */
    static int[] combo(List<SlopeShape> eligible, int[] lens, int[] fillers, int rise, int[] cur, int i, int sum, int[] score) {
        if (i == lens.length) {
            if (rise != 0 || sum <= score[0]) return null;
            score[0] = sum;
            return cur.clone();
        }
        int[] best = null;
        for (int e = 0; e < eligible.size(); e++) {
            SlopeShape s = eligible.get(e);
            int rest = lens[i] - s.length();
            if (s.rise() > rise || rest < 0 || rest > 0 && java.util.Arrays.stream(fillers).noneMatch(f -> f == rest)) continue;
            cur[i] = e;
            int[] r = combo(eligible, lens, fillers, rise - s.rise(), cur, i + 1, sum + s.length(), score);
            if (r != null) best = r;
        }
        return best;
    }
}
