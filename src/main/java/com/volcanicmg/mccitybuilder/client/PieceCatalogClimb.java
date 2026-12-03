package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static com.volcanicmg.mccitybuilder.client.PieceCatalog.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogSetup.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogGrids.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogFill.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPick.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogJoints.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPlace.*;

/**
 * How far a run's pieces may be cut or raised, and the slope-climb bookkeeping (levels set / raised per run).
 */
final class PieceCatalogClimb {
    private PieceCatalogClimb() {
    }

    // A box's nearest / farthest cell along direction d (0 east .. 3 north), as a coordinate growing that way.
    static int near(int[] b, int d) {
        return d == 0 ? b[0] : d == 2 ? -b[2] : d == 1 ? b[1] : -b[3];
    }

    static int far(int[] b, int d) {
        return d == 0 ? b[2] : d == 2 ? -b[0] : d == 1 ? b[3] : -b[1];
    }

    // Per pack | path | turns: how far the piece may be cut / raised and stay whole (PieceLayoutHeights.cover).
    static final Map<String, int[]> covers = new HashMap<>();

    /** @return how far the piece may be cut / raised ({@link PieceLayoutHeights#cover}), null for a slope (no limit) or while it loads */
    static int[] cover(String pack, Placed p) {
        if (p.role() == PieceSets.Role.SLOPE) return null;
        String k = pack + "|" + p.path() + "|" + PieceLayout.normOrient(p.turns());
        int[] c = covers.get(k);
        PieceLayout.Grid g = c == null ? grid(pack, p.path(), p.turns()) : null;
        if (g != null) covers.put(k, c = PieceLayoutHeights.cover(g));
        return c;
    }

    /**
     * @param ground per tile its own ground and the segment's dy; @param land the land under it and the dy ({@link PieceCatalogPlace#land})
     * @return {lowest, highest} level per run tile ({@link PieceLayoutHeights#bounds}); slopes and pieces still loading have no limit
     */
    static int[][] covers(String pack, List<Placed> placed, List<Integer> run, int[] ground, int[] land) {
        int[][] out = new int[2][run.size()];
        for (int q = 0; q < run.size(); q++) {
            int[] c = cover(pack, placed.get(run.get(q)));
            int[] b = c == null ? new int[]{-PieceLayoutHeights.ANY, PieceLayoutHeights.ANY} : PieceLayoutHeights.bounds(ground[q], land[q], c);
            out[0][q] = b[0];
            out[1][q] = b[1];
        }
        return out;
    }

    /**
     * A road run's climb inputs: slope seams and filler indices ({@link #swapSlopes}), end tiles pinned by a joint or
     * another segment, caps, free ends, every tile's own ground and the land under it, the hand steps per tile.
     */
    record Climb(int[] seam, int[] fill, boolean[] pin, boolean[] cap, boolean[] free, int[] ground, int[] land, int[] hand) {
    }

    /**
     * No hard step over one block between road pieces ({@link PieceLayout#clampClimb}), after the joints levelled the
     * runs' ends: two segments meeting with no joint piece first have the lower end raised to within one of the other
     * (else the higher lowered, when only it may move); each run then spreads its climbs away from its pinned tiles.
     * Hand steps ride on top (the player's own); a slope's filler straight moves with it.
     *
     * @return per line too steep to walk ({@link PieceLayoutHeights.Clamp#steep}), the index in its pieces where the step stays
     */
    static Map<Integer, Integer> climb(List<List<Placed>> out, List<Plan.Line> lines, Map<Integer, List<Integer>> lineRun, Map<Integer, Climb> climbs,
                                               Map<Long, List<int[]>> at, Map<Long, Placed> joints) {
        Map<Integer, Integer> steep = new HashMap<>();
        for (var en : at.entrySet()) {
            List<int[]> m = en.getValue();
            if (joints.containsKey(en.getKey()) || m.size() != 2 || lineRun.getOrDefault(m.get(0)[0], List.of()).isEmpty()
                    || lineRun.getOrDefault(m.get(1)[0], List.of()).isEmpty()) continue;
            int[] lvl = new int[2], idx = new int[2];
            for (int s = 0; s < 2; s++) {
                List<Integer> run = lineRun.get(m.get(s)[0]);
                Climb c = climbs.get(m.get(s)[0]);
                int q = m.get(s)[1] == 0 ? 0 : run.size() - 1;
                idx[s] = q;
                lvl[s] = out.get(m.get(s)[0]).get(run.get(q)).level() - (c == null ? 0 : c.hand()[q]);
            }
            if (Math.abs(lvl[0] - lvl[1]) <= 1) continue;
            int low = lvl[0] < lvl[1] ? 0 : 1, s = climbs.containsKey(m.get(low)[0]) ? low : 1 - low;
            Climb c = climbs.get(m.get(s)[0]);
            if (c == null) continue;
            int li = m.get(s)[0], q = idx[s], to = s == low ? lvl[1 - s] - 1 : lvl[1 - s] + 1;
            int at0 = lineRun.get(li).get(q);
            out.get(li).set(at0, relevel(lines.get(li).pack(), out.get(li).get(at0), to + c.hand()[q]));
        }
        for (var en : climbs.entrySet()) {
            int li = en.getKey();
            Climb c = en.getValue();
            List<Integer> run = lineRun.get(li);
            List<Placed> ps = out.get(li);
            String pack = lines.get(li).pack();
            int[] base = new int[run.size()];
            for (int q = 0; q < base.length; q++) base[q] = ps.get(run.get(q)).level() - c.hand()[q];
            // A cap against a slope keeps its level (the slope's end meets its deck).
            boolean[] fixed = c.pin().clone();
            for (int q = 0; q < base.length; q++)
                fixed[q] |= c.cap()[q] && (q > 0 && c.seam()[q - 1] != 0 || q + 1 < base.length && c.seam()[q] != 0);
            int[][] cv = covers(pack, ps, run, c.ground(), c.land());
            PieceLayoutHeights.Clamp cl = PieceLayoutHeights.clampClimb(base, c.seam(), fixed, c.ground(), c.free(), cv[0], cv[1], 1);
            int[] lv = cl.lv();
            if (cl.steep() >= 0) steep.put(li, run.get(cl.steep()));
            // A hand step stays as the player set it; one that leaves a seam over 1 block is still pointed out.
            for (int q = 0; q + 1 < base.length && !steep.containsKey(li); q++)
                if (Math.abs(lv[q + 1] + c.hand()[q + 1] - lv[q] - c.hand()[q] - c.seam()[q]) > 1) steep.put(li, run.get(c.hand()[q + 1] != 0 ? q + 1 : q));
            for (int q = 0; q < base.length; q++) {
                if (lv[q] == base[q]) continue;
                ps.set(run.get(q), relevel(pack, ps.get(run.get(q)), lv[q] + c.hand()[q]));
                int fq = c.fill()[q];
                if (fq >= 0) ps.set(fq, relevel(pack, ps.get(fq), ps.get(fq).level() + lv[q] - base[q]));
            }
        }
        return steep;
    }

    /**
     * Sets a run's first piece {@code n} = {line, index} to a built joint's level, up or down: a follow run's other
     * pieces keep their own (it steps back to the terrain), a smoothed run follows outward one block per piece.
     */
    static void setTo(List<List<Placed>> out, List<Plan.Line> lines, Map<Integer, List<Integer>> lineRun, Map<Integer, int[]> lineLv, int[] n, int level) {
        Plan.Line l = lines.get(n[0]);
        List<Integer> run = lineRun.get(n[0]);
        int[] lv = lineLv.get(n[0]);
        if (run == null || lv == null || l.height() != Plan.SMOOTH) {
            out.get(n[0]).set(n[1], relevel(l.pack(), out.get(n[0]).get(n[1]), level));
            return;
        }
        int[] set = PieceLayoutHeights.setSmooth(lv, run.indexOf(n[1]), level);
        for (int q = 0; q < run.size(); q++) if (set[q] != lv[q]) out.get(n[0]).set(run.get(q), relevel(l.pack(), out.get(n[0]).get(run.get(q)), set[q]));
        lineLv.put(n[0], set);
    }

    /**
     * Raises a run's first piece {@code n} = {line, index} to a joint's level; a smoothed run is smoothed outward from
     * it again (raised only), so no piece sits more than one block below the one before.
     */
    static void raiseTo(List<List<Placed>> out, List<Plan.Line> lines, Map<Integer, List<Integer>> lineRun, Map<Integer, int[]> lineLv, int[] n, int level) {
        Plan.Line l = lines.get(n[0]);
        List<Integer> run = lineRun.get(n[0]);
        int[] lv = lineLv.get(n[0]);
        if (run == null || lv == null || l.height() != Plan.SMOOTH) {
            out.get(n[0]).set(n[1], relevel(l.pack(), out.get(n[0]).get(n[1]), Math.max(level, out.get(n[0]).get(n[1]).level())));
            return;
        }
        int[] raised = PieceLayoutHeights.raiseSmooth(lv, run.indexOf(n[1]), level);
        for (int q = 0; q < run.size(); q++) if (raised[q] != lv[q]) out.get(n[0]).set(run.get(q), relevel(l.pack(), out.get(n[0]).get(run.get(q)), raised[q]));
        lineLv.put(n[0], raised);
    }
}
