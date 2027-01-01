package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanText;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static com.volcanicmg.mccitybuilder.client.PieceCatalog.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogSetup.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogGrids.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogFill.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogClimb.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogJoints.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPlace.*;

/**
 * Choosing the pieces of a run: reaches, run lengths, the primary straight, browsing, slope fits and the cursor preview.
 */
final class PieceCatalogPick {
    private PieceCatalogPick() {
    }

    /**
     * @param type the joint type the next joint will most likely get ({@link Plan#J_AUTO}: a corner)
     * @return the cells such a joint takes from a run meeting it (0 while loading or with no such piece)
     */
    static int expectedReach(Plan.Line l, int type) {
        return expectedReach(l, type, false);
    }

    /** @param concave the walls meeting there face out into the bend ({@link PieceLayout#concave}): auto takes the inner corner */
    static int expectedReach(Plan.Line l, int type, boolean concave) {
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        if (f == null) return 0;
        for (PieceSets.Role r : PieceLayout.jointRoles(type, 2, false, l.towers(), concave)) if (!groups(l.pack(), f, r).isEmpty()) return reachOf(l, r);
        return 0;
    }

    /** @return the cells a joint piece of role {@code r} takes from a run meeting it (0 for none or while loading) */
    static int reachOf(Plan.Line l, PieceSets.Role r) {
        if (r == null) return 0;
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        PieceSets.Piece st = primary(l, 0);
        if (f == null || st == null) return 0;
        List<PieceSets.Group> gs = groups(l.pack(), f, r);
        if (gs.isEmpty()) return 0;
        PieceLayout.Grid jg = grid(l.pack(), gs.get(0).pickAs(st, l.level(), 0).path(), 0), sg = grid(l.pack(), st.path(), sturn(st, 0, l.flip()));
        if (jg == null || sg == null) return 0;
        int[] c = {0, 0};
        return PieceLayoutJoints.attach(c, 0, PieceLayout.centred(c, jg.sx(), jg.sz()), jg, sg, st.across(), st.run(), Math.max(3, st.across()))[0];
    }

    /** @return the run lengths of the line's straights of its main width (what length snapping tiles with) */
    static int[] runLengths(Plan.Line l) {
        PieceSets.Piece p = primary(l, 0);
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        if (p == null || f == null) return new int[0];
        return PieceSets.runPieces(groups(l.pack(), f, PieceSets.Role.STRAIGHT), runNumber(l), p.across()).stream().mapToInt(PieceSets.Piece::run).distinct().toArray();
    }

    /** @return the number every piece of the line's runs shares: its straight's (level or variant), or -1 for mixed variants */
    static int runNumber(Plan.Line l) {
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        List<PieceSets.Group> st = f == null ? List.of() : groups(l.pack(), f, PieceSets.Role.STRAIGHT);
        if (st.isEmpty() || !st.get(0).levels() && l.variant() < 0) return -1;
        PieceSets.Piece p = primary(l, 0);
        return p == null ? -1 : p.number();
    }

    /**
     * @return every piece the line's family uses at its level / variant, with its role, in browse order (straights,
     * corner, inner corner, T, cross, end, gate, tower); empty while loading
     */
    static List<Map.Entry<PieceSets.Role, PieceSets.Piece>> browse(Plan.Line l) {
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        if (f == null) return List.of();
        Map<PieceSets.Role, List<PieceSets.Piece>> per = new java.util.EnumMap<>(PieceSets.Role.class);
        Map<String, PieceSets.Role> roleOf = new HashMap<>();
        for (PieceSets.Role r : PieceSets.BROWSE) {
            List<PieceSets.Piece> ps = new ArrayList<>();
            for (PieceSets.Group g : groups(l.pack(), f, r)) {
                ps.add(g.pick(g.levels() ? l.level() : Math.max(0, l.variant()), 0));
                if (r != PieceSets.Role.STRAIGHT) break;
            }
            per.put(r, ps);
            for (PieceSets.Piece p : ps) roleOf.putIfAbsent(p.path(), r);
        }
        List<Map.Entry<PieceSets.Role, PieceSets.Piece>> out = new ArrayList<>();
        for (PieceSets.Piece p : PieceSets.browse(per)) out.add(Map.entry(roleOf.get(p.path()), p));
        return out;
    }

    /** @return the line's main straight at its level / variant (sets its width), or null without one */
    static PieceSets.Piece primary(Plan.Line l, int seed) {
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        List<PieceSets.Group> st = f == null ? List.of() : groups(l.pack(), f, PieceSets.Role.STRAIGHT);
        return st.isEmpty() ? null : st.get(0).pick(st.get(0).levels() ? l.level() : l.variant(), seed * 1000);
    }

    /**
     * Swaps slopes into a laid-out run ({@link PieceLayout#slopeSwaps}): each swapped tile's straight becomes the slope
     * of its length, placed with {@link PieceLayout#slopeOrient} as Role.SLOPE in the same box. Never swapped: gates,
     * caps and the tiles sharing their seam, Fill-gap crops, pieces stepped by hand; the end tiles at a joint (or any
     * other segment's end) are fixed by it (a joint re-levels them afterwards).
     *
     * @param run the run pieces' indices in {@code placed}, in order; @param lv their levels
     * @param ground per tile its own ground level, or null: else the levels are first shaped so no seam steps more
     *               than the tallest slope and the free ends ({@code free}) meet their ground, so the swap can cover
     *               what a walkable climb needs ({@link PieceLayout#clampClimb}; the final clamp to 1 comes after)
     * @param seam out: per seam a placed slope covers, its rise ({@link PieceLayout#clampClimb}); @param fill out: per
     *             tile, the index in {@code placed} of the straight sharing it with a shorter slope (-1: none)
     * @return the levels after the swap (stacks climb tile by tile)
     */
    static int[] swapSlopes(Plan.Line l, PieceSets.Family f, PieceSets.Piece primary, List<Placed> placed, List<Integer> run, int[] lv, int dir,
                                    int[] a, int[] b, Map<Long, List<int[]>> at, Map<Long, Placed> joints, int[] ground, boolean[] free, int[] seam, int[] fill) {
        if (f == null || primary == null) return lv;
        List<SlopeFit> fits = slopeFits(l.pack(), f, primary);
        if (fits == null) return null;
        if (fits.isEmpty()) return lv;
        int n = run.size();
        int[] lens = new int[n];
        boolean[] locked = new boolean[n], fixed = new boolean[n];
        for (int q = 0; q < n; q++) {
            Placed p = placed.get(run.get(q));
            int[] bx = p.box();
            lens[q] = dir % 2 == 0 ? bx[2] - bx[0] + 1 : bx[3] - bx[1] + 1;
            boolean special = p.role() != PieceSets.Role.STRAIGHT;
            locked[q] |= special || PieceLayoutCrops.cropOf(p.path()) != null || pieceDy.getOrDefault(PlanText.pieceKey(l, bx[0], bx[1]), 0) != 0;
            // A gate's seam neighbours share its level; a cap's may slope away from it (shareSeams left them level with it).
            if (p.role() == PieceSets.Role.GATE) {
                if (q > 0) locked[q - 1] = true;
                if (q + 1 < n) locked[q + 1] = true;
            }
        }
        for (int end = 0; end < 2; end++) {
            long k = end == 0 ? key(a[0], a[1]) : key(b[0], b[1]);
            if (joints.containsKey(k) || at.getOrDefault(k, List.of()).size() > 1) fixed[end == 0 ? 0 : n - 1] = true;
        }
        List<PieceLayoutSlopes.SlopeShape> shapes = new ArrayList<>();
        for (SlopeFit sf : fits) shapes.add(sf.shape());
        // Straights that may share a tile with a shorter slope: the run's own (its number, its width).
        List<PieceSets.Piece> straights = PieceSets.runPieces(groups(l.pack(), f, PieceSets.Role.STRAIGHT), primary.number(), primary.across());
        int[] fillers = straights.stream().mapToInt(PieceSets.Piece::run).distinct().toArray();
        if (ground != null) {
            int tallest = 1;
            for (PieceLayoutSlopes.SlopeShape sh : shapes) tallest = Math.max(tallest, sh.rise());
            // (Not held to the land under a tile here: a slope may take it, with its own shape; the final clamp is.)
            int[][] cv = covers(l.pack(), placed, run, ground, ground);
            lv = PieceLayoutHeights.clampClimb(lv, new int[n - 1], fixed, ground, free, cv[0], cv[1], tallest).lv();
        }
        PieceLayoutSlopes.SlopeSwaps sw = PieceLayoutSlopes.slopeSwaps(lv, lens, locked, fixed, shapes, fillers);
        int straightDir = (dir + (l.flip() ? 2 : 0)) & 3;
        int[] out = lv.clone();
        // Every swap placed first: one still loading leaves the run as it is this pass (null: lay out again).
        Placed[] slopes = new Placed[n], fillersPlaced = new Placed[n];
        for (int q = 0; q < n; q++) {
            if (sw.slope()[q] < 0) continue;
            SlopeFit sf = fits.get(sw.slope()[q]);
            int[] box = placed.get(run.get(q)).box(), sBox = box, fBox = null;
            PieceSets.Piece fp = null;
            int fl = sw.filler()[q];
            if (fl > 0) {
                fp = straights.stream().filter(p -> p.run() == fl).findFirst().orElse(null);
                if (fp == null) continue;
                // The straight on the tile's low side, the slope against its high side.
                int[][] two = splitBox(box, dir, sw.lowFirst()[q] ? fl : lens[q] - fl);
                fBox = sw.lowFirst()[q] ? two[0] : two[1];
                sBox = sw.lowFirst()[q] ? two[1] : two[0];
            }
            Placed s = place(l.pack(), sf.piece().path(), PieceLayoutSlopes.slopeOrient(sf.shape(), dir, sw.lowFirst()[q], straightDir, sf.fit()), sBox, PieceSets.Role.SLOPE);
            Placed fs = fp == null ? null : placeAt(l.pack(), fp.path(), sturn(fp, dir, l.flip()), fBox, PieceSets.Role.STRAIGHT, sw.lv()[q]);
            // A blueprint that failed to load: that tile keeps its straight.
            if (s == null && failed(l.pack(), sf.piece().path()) || fp != null && fs == null && failed(l.pack(), fp.path())) continue;
            if (s == null || fp != null && fs == null) return null;
            slopes[q] = s;
            fillersPlaced[q] = fs;
        }
        for (int q = 0; q < n; q++) {
            if (slopes[q] == null) continue;
            placed.set(run.get(q), slopes[q]);
            // The filler isn't a run piece: it stands at the slope's low level as placed (never at a joint, never stepped).
            if (fillersPlaced[q] != null) {
                fill[q] = placed.size();
                placed.add(fillersPlaced[q]);
            }
            out[q] = sw.lv()[q];
            int rise = fits.get(sw.slope()[q]).shape().rise();
            if (sw.lowFirst()[q] && q + 1 < n) seam[q] = rise;
            else if (!sw.lowFirst()[q] && q > 0) seam[q - 1] = -rise;
        }
        return out;
    }

    /** @return a run box cut across the run after its first {@code first} cells along {@code dir}: {first part, the rest} */
    private static int[][] splitBox(int[] b, int dir, int first) {
        return switch (dir) {
            case 0 -> new int[][]{{b[0], b[1], b[0] + first - 1, b[3]}, {b[0] + first, b[1], b[2], b[3]}};
            case 2 -> new int[][]{{b[2] - first + 1, b[1], b[2], b[3]}, {b[0], b[1], b[2] - first, b[3]}};
            case 1 -> new int[][]{{b[0], b[1], b[2], b[1] + first - 1}, {b[0], b[1] + first, b[2], b[3]}};
            default -> new int[][]{{b[0], b[3] - first + 1, b[2], b[3]}, {b[0], b[1], b[2], b[3] - first}};
        };
    }

    /** A slope piece that fits a straight: its measured shape and how it goes down a run ({@link PieceLayout#autoFit}). */
    record SlopeFit(PieceSets.Piece piece, PieceLayoutSlopes.SlopeShape shape, int fit) {
    }

    // Per pack | family | straight | set-up version: the family's slopes that fit that straight, sorted by path.
    private static final Map<String, List<SlopeFit>> slopeFits = new HashMap<>();

    /**
     * The family's SLOPE pieces (as set up) the planner may swap in for steps between this straight's tiles: each
     * measured unturned ({@link PieceLayout#analyse} along its own axis) against the straight, kept when
     * {@link PieceLayout#autoFit} passes and its box is as wide; sorted by path (slopeSwaps' tie order).
     *
     * @return the fits, or null while a piece's blocks load
     */
    static List<SlopeFit> slopeFits(String pack, PieceSets.Family f, PieceSets.Piece straight) {
        String key = pack + "|" + f.tool() + ":" + f.key() + "|" + straight.path() + "|" + setupVersion;
        List<SlopeFit> done = slopeFits.get(key);
        if (done != null) return done;
        PieceLayout.Grid sg = grid(pack, straight.path(), 0);
        // A straight that failed to load for good: no slopes (never "still loading").
        if (sg == null) return failed(pack, straight.path()) ? List.of() : null;
        PieceLayoutSlopes.SlopeShape t = PieceLayoutSlopes.analyse(sg, straight.axis());
        List<SlopeFit> out = new ArrayList<>();
        for (PieceSets.Group gr : groups(pack, f, PieceSets.Role.SLOPE))
            for (PieceSets.Piece p : gr.pieces()) {
                PieceLayout.Grid g = grid(pack, p.path(), 0);
                if (g == null && failed(pack, p.path())) continue;
                if (g == null) return null;
                // No axis set: the longer side first, then the other (a short, wide slope like Shogun's upone climbs across its longer side).
                int along = g.sx() >= g.sz() ? 0 : 1;
                for (int ax : p.axis() >= 0 ? new int[]{p.axis()} : new int[]{along, 1 - along}) {
                    PieceLayoutSlopes.SlopeShape s = PieceLayoutSlopes.analyse(g, ax);
                    int fit = PieceLayoutSlopes.autoFit(s, t);
                    if (fit != PieceLayoutSlopes.NO_FIT && s.across() == t.across()) {
                        out.add(new SlopeFit(p, s, fit));
                        break;
                    }
                }
            }
        out.sort(java.util.Comparator.comparing(sf -> sf.piece().path()));
        slopeFits.put(key, out);
        return out;
    }

    /**
     * @return why Follow ground (slopes) can't be used with this set: a lang key ("no slope pieces", "they don't fit
     * its straights"), or null when it can (or while its pieces load: the layout simply finds none yet)
     */
    static String slopesMissing(String pack, String famKey) {
        PieceSets.Family f = familyOf(pack, famKey);
        if (f == null) return null;
        if (groups(pack, f, PieceSets.Role.SLOPE).isEmpty()) return "mccitybuilder.line.slopes.none";
        List<PieceSets.Group> st = groups(pack, f, PieceSets.Role.STRAIGHT);
        if (st.isEmpty()) return "mccitybuilder.line.slopes.none";
        List<SlopeFit> fits = slopeFits(pack, f, st.get(0).pick(st.get(0).levels() ? LineView.level : 0, 0));
        return fits != null && fits.isEmpty() ? "mccitybuilder.line.slopes.no_fit" : null;
    }

    /**
     * A straight piece of the line's family at the line's start (the preview under the cursor before a chain starts).
     *
     * @return the piece, or null while it loads
     */
    static Placed preview(Plan.Line l) {
        PieceSets.Piece p = primary(l, 0);
        if (p == null) return null;
        int[] a = {l.x0(), l.z0()};
        int dir = PieceLayout.dir(a, new int[]{l.x1(), l.z1()});
        PieceCatalogPlace.along = l;
        try {
            Placed at = place(l.pack(), p.path(), sturn(p, dir, l.flip()), PieceLayout.boxes(a, dir, 0, List.of(p.run()), p.across(), 0).get(0), PieceSets.Role.STRAIGHT);
            return at == null ? null : PieceCatalogPlace.relevel(l.pack(), at, at.level() + l.dy());
        } finally {
            PieceCatalogPlace.along = null;
        }
    }

    /** @return a straight of run length {@code run} and the line's width, of the run's number ({@link #runNumber}) */
    static PieceSets.Piece straightOf(List<PieceSets.Group> straights, int width, int run, Plan.Line l, int seed) {
        // Only the run's number (mixed variants: any of this length, picked by the seed).
        List<PieceSets.Piece> ps = PieceSets.runPieces(straights, runNumber(l), width);
        ps.removeIf(p -> p.run() != run);
        if (!ps.isEmpty()) return ps.get(Math.floorMod(seed * 31 + 7, ps.size()));
        return straights.get(0).pick(straights.get(0).levels() ? l.level() : l.variant(), seed);
    }

    static boolean collinear(Plan.Line l, int d, List<int[]> meet, List<Plan.Line> lines) {
        if (meet.size() != 1) return false;
        Plan.Line o = lines.get(meet.get(0)[0]);
        int od = meet.get(0)[1] == 0 ? PieceLayout.dir(new int[]{o.x0(), o.z0()}, new int[]{o.x1(), o.z1()})
                : (PieceLayout.dir(new int[]{o.x0(), o.z0()}, new int[]{o.x1(), o.z1()}) + 2) % 4;
        return od == (d + 2) % 4;
    }
}
