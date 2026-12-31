package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.storage.rendering.RenderingCache;
import com.ldtteam.structurize.storage.rendering.types.BlueprintPreviewData;
import com.volcanicmg.mccitybuilder.planner.LineSnap;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanRoute;
import com.volcanicmg.mccitybuilder.planner.PlanMove;
import java.util.ArrayList;
import java.util.List;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;
import static com.volcanicmg.mccitybuilder.client.LineEdit.*;

/**
 * Snapping of the line tool: where a chain starts and ends (joints, pieces, axes, auto-connect elbows), the held-snap probe and its feedback state.
 */
final class LineSnapView {
    private LineSnapView() {
    }

    // Snapping feedback: what snapped ("joint", "piece", "axis", "tee", "pieces"), how many pieces, the guide line
    // {x0, z0, x1, z1} along the snapped axis, and a joint's snap points (centre and one per face).
    static String snap;
    static int snapPieces;
    static int[] guide;
    // The cursor's ground position this frame (the snap feedback draws a line from it to the snapped cell).
    static double[] cursor;
    static List<int[]> snapPoints = List.of();
    /** Before a start, snapped and held still {@link #PROBE_MS}: the click's result laid out as the live ghost (its joint replacing the piece there). */
    static boolean probe;
    /** Why the snapped start can't be built there (a lang key suffix of mccitybuilder.line.*), or null. */
    static String probeWhy;
    static final long PROBE_MS = 300;
    /** The refused held-snap result's red pieces (the dev bridge). */
    static List<PieceCatalog.Placed> probeRefused = List.of();
    // The snap target held since (hover cell and snap kind).
    static String probeTarget;
    static long probeSince;
    // Auto-connect: the hovered end off the start's axes is reached through this elbow (null: none); the other usable
    // elbow is shown instead (R), the live segment's last direction (the elbow continuing it comes first), and whether
    // both segments are long enough for a piece (the first segment's need checked in aim).
    static int[] connect, connectTo;
    static boolean elbowAlt, connectFits;
    static int lastDir = -1;
    // How close (GUI px from the end's marker, so it scales with zoom) the cursor must be for a connect.
    static final double CONNECT_PX = 11;
    // An end the cursor is approaching (within twice that): its marker shows faintly, so it's clear where to aim.
    static int[] connectHint;
    // The chain's last segment grows by this vector at the corner the live segment makes (null: no growth).
    static int[] grow;
    static boolean covers(int[] box, int[] c) {
        return c[0] >= box[0] && c[0] <= box[2] && c[1] >= box[1] && c[1] <= box[3];
    }

    /**
     * Where a chain starts: a segment's end (its joint), else the middle of the nearest piece of a segment (a branch
     * there makes a T that doesn't cut a piece's seam), else the cursor's cell, snapped onto the segments' axes and
     * seam grid.
     */
    static int[] snapStart(double cx, double cz, List<int[][]> segs, double r) {
        // Shift: no snapping, the clicked cell (a road started beside another on purpose).
        if (net.minecraft.client.gui.screens.Screen.hasShiftDown()) return new int[]{(int) Math.floor(cx), (int) Math.floor(cz)};
        int[] e = LineSnap.nearEndpoint(cx, cz, segs, r);
        int[] under = e == null ? endUnder(cx, cz) : null;
        if (under != null) e = PlanView.lines.get(under[0]).ends()[under[1]];
        if (e != null) {
            snap = endCount(e) == 1 ? "end" : "joint";
            jointPoints(e);
            return e.clone();
        }
        // On a segment: the nearest piece centre along it.
        for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++) {
            Plan.Line l = PlanView.lines.get(i);
            if (Plan.isAway(l)) continue;
            boolean alongX = l.z0() == l.z1();
            int across = alongX ? l.z0() : l.x0();
            // Anywhere across the road's width (a T off its side), not only near its centreline.
            PieceSets.Piece st = PieceCatalogPick.primary(l, 0);
            if (Math.abs((alongX ? cz : cx) - (across + 0.5)) > Math.max(r, st == null ? 0 : st.across() / 2 + 0.5)) continue;
            int lo = alongX ? Math.min(l.x0(), l.x1()) : Math.min(l.z0(), l.z1()), hi = alongX ? Math.max(l.x0(), l.x1()) : Math.max(l.z0(), l.z1());
            double v = alongX ? cx : cz;
            if (v < lo || v > hi + 1) continue;
            List<Integer> mids = new ArrayList<>();
            for (PieceCatalog.Placed p : PlanView.linePieces.get(i))
                if (!p.joint()) {
                    int m = alongX ? (p.box()[0] + p.box()[2]) / 2 : (p.box()[1] + p.box()[3]) / 2;
                    if (m > lo && m < hi) mids.add(m);
                }
            int m = LineSnap.nearest(v, mids, Double.MAX_VALUE);
            if (m == Integer.MIN_VALUE) m = (int) Math.floor(v);
            snap = "piece";
            return alongX ? new int[]{m, across} : new int[]{across, m};
        }
        // Free: onto nearby segments' axes and their seam grid, with a small fixed radius (a nudge, not a magnet).
        PieceSets.Piece p = PieceCatalogPick.primary(next(new int[]{0, 0}, new int[]{0, 0}), 0);
        List<List<Integer>> ax = LineSnap.axes(LineSnap.near(segs, cx, cz, 32), p == null ? 0 : p.run(), 3);
        double ar = Math.min(r, LineSnap.RADIUS);
        int x = LineSnap.nearest(cx, ax.get(0), ar), z = LineSnap.nearest(cz, ax.get(1), ar);
        int[] c = {x == Integer.MIN_VALUE ? (int) Math.floor(cx) : x, z == Integer.MIN_VALUE ? (int) Math.floor(cz) : z};
        if (x != Integer.MIN_VALUE || z != Integer.MIN_VALUE) {
            snap = "axis";
            guide = x != Integer.MIN_VALUE ? new int[]{c[0], c[1] - 24, c[0], c[1] + 24} : new int[]{c[0] - 24, c[1], c[0] + 24, c[1]};
        }
        return c;
    }

    /**
     * The live end: a segment's end in line with the start (a joint), else a perpendicular segment the run crosses
     * (a T, split on the click), else a length the family's pieces cover exactly (whole straights between the joints /
     * caps; Shift: any length).
     */
    static int[] snapEnd(double cx, double cz, List<int[][]> segs, double r) {
        adjust = null;
        merge = false;
        connect = connectHint = null;
        // Another segment's end, from any side: a joint exactly there (its free end may move onto this line).
        int bestI = -1, bestK = -1;
        double bd = r * r;
        for (int i = 0; i < PlanView.lines.size(); i++) {
            Plan.Line l = PlanView.lines.get(i);
            if (Plan.isAway(l)) continue;
            int[][] ends = l.ends();
            for (int k = 0; k < 2; k++) {
                double d = (ends[k][0] + 0.5 - cx) * (ends[k][0] + 0.5 - cx) + (ends[k][1] + 0.5 - cz) * (ends[k][1] + 0.5 - cz);
                if (d <= bd && !(ends[k][0] == start[0] && ends[k][1] == start[1])) {
                    bd = d;
                    bestI = i;
                    bestK = k;
                }
            }
        }
        // Anywhere over an open end's piece, across its whole width: that end, but only for a join that leaves it in
        // place (a T aimed into a road's last piece must not move its end to the cursor and shorten it).
        int[] under = bestI < 0 ? endUnder(cx, cz) : null;
        boolean viaUnder = under != null && !java.util.Arrays.equals(PlanView.lines.get(under[0]).ends()[under[1]], start);
        if (viaUnder) {
            bestI = under[0];
            bestK = under[1];
        }
        if (bestI >= 0) {
            Plan.Line a = PlanView.lines.get(bestI);
            int[] e = a.ends()[bestK];
            boolean free = endCount(e) == 1 && !PlanLines.locked(a);
            int[] j = LineSnap.joinEnd(start, a.ends(), bestK, free, r);
            if (j != null && (j[2] != e[0] || j[3] != e[1])) {
                // The other segment's end moves: refused when that would leave it without a straight.
                int[] o = a.ends()[1 - bestK];
                int cells = Math.max(Math.abs(j[2] - o[0]), Math.abs(j[3] - o[1])) + 1, other = bestI < PlanView.lineOffs.size() ? PlanView.lineOffs.get(bestI)[1 - bestK] : 0;
                // The live segment arrives at the moved end with the chain's side: inner or outer corner there.
                Plan.Line live = next(start, new int[]{j[0], j[1]});
                int ad = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(new int[]{a.x0(), a.z0()}, new int[]{a.x1(), a.z1()}),
                        ld = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(start, new int[]{j[0], j[1]});
                boolean concave = !a.built() && com.volcanicmg.mccitybuilder.planner.PieceLayout.concave(List.of(a, live), List.of(bestK == 0 ? ad : (ad + 2) % 4, (ld + 2) % 4));
                if (!LineSnap.joinKeeps(cells, other, PieceCatalogPick.expectedReach(a, jointDefault, concave), PieceCatalogPick.runLengths(a))) j = null;
            }
            if (viaUnder && j != null && (j[2] != e[0] || j[3] != e[1])) j = null;
            if (j != null) {
                if (j[2] != e[0] || j[3] != e[1]) adjust = new int[]{bestI, bestK, j[2], j[3]};
                snap = adjust != null ? "join_moved" : "joint";
                jointPoints(new int[]{j[0], j[1]});
                return new int[]{j[0], j[1]};
            }
        }
        int[] raw = LineSnap.snapEnd(start, cx, cz, prevDir, false, List.of(), 90);
        if (raw[0] == start[0] && raw[1] == start[1]) return raw;
        int dir = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(start, raw), sx = dir == 0 ? 1 : dir == 2 ? -1 : 0, sz = dir == 1 ? 1 : dir == 3 ? -1 : 0;
        double along = dir % 2 == 0 ? (cx - start[0] - 0.5) * sx : (cz - start[1] - 0.5) * sz;
        // Onto another segment's body: a T at the middle of its nearest piece (split on the click).
        int t = LineSnap.crossing(start, dir, along, segs, r);
        if (t > 0) {
            int[] c = {start[0] + sx * t, start[1] + sz * t};
            // The chain's own start within reach of the T cell, or an end right at it, is the joint instead: a ring
            // must close on a corner, never split its first wall a cell from its start (other ends never hijack a T).
            int[] chainStart = chain.isEmpty() ? null : new int[]{chain.get(0).x0(), chain.get(0).z0()};
            for (int i = 0; i < PlanView.lines.size(); i++) {
                Plan.Line a = PlanView.lines.get(i);
                if (Plan.isAway(a)) continue;
                for (int k = 0; k < 2; k++) {
                    int[] e = a.ends()[k];
                    if (e[0] == start[0] && e[1] == start[1] || !LineSnap.closes(c, e, chainStart, r)) continue;
                    int[] j = LineSnap.joinEnd(start, a.ends(), k, endCount(e) == 1 && !PlanLines.locked(a), r);
                    if (j == null) continue;
                    if (j[2] != e[0] || j[3] != e[1]) adjust = new int[]{i, k, j[2], j[3]};
                    snap = adjust != null ? "join_moved" : "joint";
                    jointPoints(new int[]{j[0], j[1]});
                    return new int[]{j[0], j[1]};
                }
            }
            snap = "tee";
            snapPoints = List.of(c);
            return c;
        }
        int cells = LineSnap.length(start, raw) + 1;
        // A perpendicular wall's free end the run passes: the end moves onto the line (along its own axis) and the
        // run is split there on the click, a T, like dragging that end onto the line by hand.
        teeCell = null;
        List<int[]> ends = new ArrayList<>();
        List<int[]> endRef = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size(); i++) {
            Plan.Line a = PlanView.lines.get(i);
            if (Plan.isAway(a)) continue;
            boolean across = (a.z0() == a.z1()) != (dir % 2 == 0);
            for (int k = 0; k < 2; k++) {
                int[] e = a.ends()[k];
                boolean free = endCount(e) == 1 && !PlanLines.locked(a) && !(e[0] == start[0] && e[1] == start[1]);
                ends.add(new int[]{e[0], e[1], across && free ? 1 : 0});
                endRef.add(new int[]{i, k});
            }
        }
        int[] pass = LineSnap.passing(start, dir, cells, ends, r);
        if (pass != null) {
            int[] ref = endRef.get(pass[2]), e = ends.get(pass[2]);
            if (e[0] != pass[0] || e[1] != pass[1]) adjust = new int[]{ref[0], ref[1], pass[0], pass[1]};
            teeCell = new int[]{pass[0], pass[1]};
            snap = "tee_end";
            snapPoints = List.of(teeCell);
        }
        // Right on a free end off the start's axes, and no T: two segments reach it through an elbow (an L there).
        List<int[]> fe = freeEnds();
        List<double[]> fpx = new ArrayList<>();
        for (int[] e : fe) fpx.add(screen(e[0] + 0.5, groundY(e[0], e[1]) + 0.5, e[1] + 0.5));
        double[] cur = screen(cx, groundY((int) Math.floor(cx), (int) Math.floor(cz)) + 0.5, cz);
        int[] ct = pass != null || cur == null ? null : LineSnap.connectTarget(start, cur, fe, fpx, CONNECT_PX, connectTo);
        connectHint = ct != null || pass != null || cur == null ? null : LineSnap.nearestEnd(start, cur, fe, fpx, 2 * CONNECT_PX);
        if (!java.util.Arrays.equals(ct, connectTo)) {
            connectTo = ct;
            elbowAlt = false;
            connectFits = false;
        }
        int[] el = ct == null ? null : elbow(ct);
        if (el != null) {
            connect = el;
            jointPoints(ct);
            snap = "connect";
            snapPoints = List.of(ct, el);
            return ct.clone();
        }
        lastDir = dir;
        Plan.Line nl = next(start, raw);
        int[] lens = PieceCatalogPick.runLengths(nl);
        if (liveOffs != null && lens.length > 0 && !net.minecraft.client.gui.screens.Screen.hasShiftDown()) {
            // The free end tiles exactly (its cap if any); the joint a next segment brings grows this one then.
            int off1 = liveOffs[1];
            Plan.Line prev = chain.isEmpty() ? null : chain.get(chain.size() - 1);
            boolean straightOn = prev != null && !PlanLines.locked(prev) && prevDir != null && Integer.signum(prevDir[0]) == sx && Integer.signum(prevDir[1]) == sz;
            int base = 0, off0 = liveOffs[0];
            if (straightOn) {
                // Straight on: one longer segment (dropped as an extension of the last), tiled as a whole.
                int idx = PlanView.lines.indexOf(prev);
                base = LineSnap.length(new int[]{prev.x0(), prev.z0()}, start);
                off0 = idx >= 0 && idx < PlanView.lineOffs.size() ? PlanView.lineOffs.get(idx)[0] : 0;
                merge = true;
            }
            int n = LineSnap.snapLength(base + cells, off0, off1, lens);
            if (n - base >= 2 && LineSnap.exact(n, off0, off1, lens)) {
                snap = "pieces";
                snapPieces = com.volcanicmg.mccitybuilder.planner.PieceLayout.fill(n - off0 - off1, lens).size();
                cells = n - base;
            }
        }
        int[] c = {start[0] + sx * (cells - 1), start[1] + sz * (cells - 1)};
        guide = new int[]{start[0], start[1], c[0], c[1]};
        return c;
    }

    /**
     * @return the elbow reaching end {@code e} from the start ({@link PlanRoute#elbows}), inside the claims: the one continuing
     * the live segment's last direction (else turning off the previous segment) first, the other with R; null for none
     */
    static int[] elbow(int[] e) {
        int pref = lastDir;
        if (pref < 0 && prevDir != null) pref = prevDir[0] == 0 ? (e[0] > start[0] ? 0 : 2) : (e[1] > start[1] ? 1 : 3);
        List<int[]> els = new ArrayList<>();
        for (int[] el : PlanRoute.elbows(PlanView.lines, tool, start, e, pref)) if (!outside(next(start, el)) && !outside(next(el, e))) els.add(el);
        if (els.isEmpty()) return null;
        return els.get(elbowAlt && els.size() > 1 ? 1 : 0);
    }

    /** @return where a world point appears on screen in GUI px, or null when behind the camera */
    static double[] screen(double x, double y, double z) {
        double[] ndc = PlannerCamera.project(x, y, z);
        if (ndc == null) return null;
        var w = net.minecraft.client.Minecraft.getInstance().getWindow();
        return new double[]{(ndc[0] + 1) / 2 * w.getGuiScaledWidth(), (1 - ndc[1]) / 2 * w.getGuiScaledHeight()};
    }

    /** @return the free ends (one segment, not built or sending) of the tool's segments: what a connect may join */
    static List<int[]> freeEnds() {
        List<int[]> out = new ArrayList<>();
        for (Plan.Line l : PlanView.lines)
            if (l.tool().equals(tool) && !PlanLines.locked(l) && !Plan.isAway(l)) for (int[] e : l.ends()) if (endCount(e) == 1) out.add(e);
        return out;
    }

    /** @return true when a segment from the start to {@code e} goes straight on from the chain's last one (it extends it) */
    static boolean straightOn(int[] e) {
        if (chain.isEmpty() || prevDir == null || PlanLines.locked(chain.get(chain.size() - 1))) return false;
        return Integer.signum(prevDir[0]) == Integer.signum(e[0] - start[0]) && Integer.signum(prevDir[1]) == Integer.signum(e[1] - start[1]);
    }

    /** R while connecting: the other elbow. @return false when not connecting (R flips the segments then) */
    static boolean flipElbow() {
        if (connect == null) return false;
        elbowAlt = !elbowAlt;
        connectFits = false;
        liveKey = null;
        return true;
    }

    /**
     * @return how far (as a vector) the chain's last segment grows at its end so its straights stay whole once the
     * corner the live segment makes takes its cells, or null (no corner, a snapped end, locked, already fitting)
     */
    static int[] chainGrowth(int[] e) {
        if (chain.isEmpty() || merge || adjust != null || e == null || e[0] == start[0] && e[1] == start[1] || snap != null && !snap.equals("pieces") && !snap.equals("connect")) return null;
        Plan.Line prev = chain.get(chain.size() - 1);
        int idx = PlanView.lines.indexOf(prev);
        if (idx < 0 || PlanLines.locked(prev) || prev.x1() != start[0] || prev.z1() != start[1] || endCount(start) != 1 || idx >= PlanView.lineOffs.size()) return null;
        int pdir = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(new int[]{prev.x0(), prev.z0()}, start), ldir = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(start, e);
        if (ldir == pdir || ldir == (pdir + 2) % 4) return null;
        Integer jv = PlanView.jointTypes.get(Plan.cell(start[0], start[1]));
        int type = jv == null ? jointDefault : Plan.jointType(jv);
        // The next segment carries the chain's flip: it bends into the walls' outside when it turns toward it.
        boolean concave = prev.isWall() && com.volcanicmg.mccitybuilder.planner.PieceLayout.outside(pdir, prev.flip()) == ldir;
        List<PieceSets.Role> roles = com.volcanicmg.mccitybuilder.planner.PieceLayout.jointRoles(type, 2, false, prev.towers(), concave);
        PieceSets.Role role = roles.isEmpty() ? null : roles.get(0);
        int[] lens = PieceCatalogPick.runLengths(prev);
        int reach = PieceCatalogPick.reachOf(prev, role), max = reach;
        for (int l : lens) max = Math.max(max, l + reach);
        int d = LineSnap.extension(PlanMove.cells(prev), PlanView.lineOffs.get(idx)[0], reach, lens, max);
        if (d <= 0) return null;
        int sx = Integer.signum(start[0] - prev.x0()), sz = Integer.signum(start[1] - prev.z0());
        return new int[]{sx * d, sz * d};
    }

    static Plan.Line grown(Plan.Line l, int[] g) {
        return l.between(l.x0(), l.z0(), l.x1() + g[0], l.z1() + g[1]);
    }

    /**
     * After a drop: walls meeting it at {@code cells} whose joint changed (a corner becoming a T) and lost a straight
     * grow at their free end to keep it; a wall fixed at both ends that lost one is reported.
     */
    static void refitAround(int[][] cells, Plan.Line added) {
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size(); i++) {
            Plan.Line o = PlanView.lines.get(i);
            if (o.equals(added) || Plan.isAway(o)) continue;
            for (int[] e : o.ends()) for (int[] c : cells) if (e[0] == c[0] && e[1] == c[1] && !at.contains(i)) at.add(i);
        }
        if (at.isEmpty()) return;
        List<List<PieceCatalog.Placed>> before = PlanView.linePieces;
        PieceCatalog.Layout lay = PieceCatalog.layout(PlanView.lines, PlanView.jointTypes);
        List<Integer> lost = new ArrayList<>();
        for (int i : at) if (i < before.size() && straights(lay.lines(), i) < straights(before, i)) lost.add(i);
        if (lost.isEmpty()) return;
        List<Plan.Line> ls = PlanMove.refitFree(PlanView.lines, lost, lay.offs(), lensAll(), PlanLines::locked, 12);
        PieceCatalog.Layout lay2 = PieceCatalog.layout(ls, PlanView.jointTypes);
        for (int i : lost)
            if (straights(lay2.lines(), i) < straights(before, i)) {
                flash = "mccitybuilder.line.lost_piece";
                flashUntil = System.currentTimeMillis() + 2500;
            }
        for (int k = 0; k < chain.size(); k++) {
            int ci = PlanView.lines.indexOf(chain.get(k));
            if (ci >= 0) chain.set(k, ls.get(ci));
        }
        PlanLines.setLines(ls);
    }

    /** @return the chain growth the live corner applies ("dx,dz"), or "-" (the dev bridge) */
    static String growNow() {
        return grow == null || connect != null ? "-" : grow[0] + "," + grow[1];
    }

    /** @return whether the live segment snapped onto the end at (x, z): exactly there, or onto the cell it moves that free end to ("join_moved") */
    static boolean snappedTo(int x, int z) {
        if (end == null) return false;
        if (end[0] == x && end[1] == z) return true;
        if (adjust == null || adjust[0] >= PlanView.lines.size()) return false;
        int[] e = PlanView.lines.get(adjust[0]).ends()[adjust[1]];
        return e[0] == x && e[1] == z;
    }

    /** @return whether the live connect (an L through an elbow) is aimed at the end at (x, z) */
    static boolean connectingTo(int x, int z) {
        return connectTo != null && connectTo[0] == x && connectTo[1] == z;
    }

    /** @return how many planned segments end at cell c */
    /**
     * @return the way a segment started at snapped cell {@code c} would first leave, for the held-snap ghost: out of an
     * open end in line with its segment; off a segment's body, or out of a joint, the free side nearest the cursor;
     * null when every side is taken
     */
    static int[] probeDir(int[] c, double cx, double cz) {
        java.util.Set<Integer> arms = new java.util.HashSet<>(PlanRoute.arms(PlanView.lines, c));
        boolean body = false;
        for (Plan.Line l : PlanView.lines)
            if (onLine(l, c) && !(l.x0() == c[0] && l.z0() == c[1]) && !(l.x1() == c[0] && l.z1() == c[1])) {
                body = true;
                arms.addAll(l.z0() == l.z1() ? List.of(0, 2) : List.of(1, 3));
            }
        if (arms.size() == 1 && !body) {
            int d = (arms.iterator().next() + 2) % 4;
            return new int[]{d == 0 ? 1 : d == 2 ? -1 : 0, d == 1 ? 1 : d == 3 ? -1 : 0};
        }
        int best = -1;
        double bv = -Double.MAX_VALUE, ox = cx - c[0] - 0.5, oz = cz - c[1] - 0.5;
        for (int d = 0; d < 4; d++) {
            if (arms.contains(d)) continue;
            double v = (d == 0 ? ox : d == 2 ? -ox : 0) + (d == 1 ? oz : d == 3 ? -oz : 0);
            if (v > bv) {
                bv = v;
                best = d;
            }
        }
        return best < 0 ? null : new int[]{best == 0 ? 1 : best == 2 ? -1 : 0, best == 1 ? 1 : best == 3 ? -1 : 0};
    }

    /**
     * @return the Pieces panel icon of the joint the current snap makes: an open end's, a T's (a piece's middle, a T on
     * a segment), a straight's (in line, a length in whole pieces), a corner's (a connect); at a joint, by the arms it
     * will have (two: a corner, three: a T, four: a cross)
     */
    static String snapIcon() {
        PieceSets.Role r = switch (snap) {
            case "end" -> PieceSets.Role.END;
            case "piece", "tee", "tee_end" -> PieceSets.Role.TEE;
            case "axis", "pieces" -> PieceSets.Role.STRAIGHT;
            case "connect" -> PieceSets.Role.CORNER;
            default -> {
                int[] c = start == null ? hover : end;
                int n = c == null ? 2 : PlanRoute.arms(PlanView.lines, c).size() + 1;
                yield n >= 4 ? PieceSets.Role.CROSS : n == 3 ? PieceSets.Role.TEE : PieceSets.Role.CORNER;
            }
        };
        return PanelIcons.forRole(tool, r);
    }

    /** @return {line, end} of the open end whose piece (its cap, or the run's last piece, and a cell round it) holds the cursor's cell, or null */
    static int[] endUnder(double cx, double cz) {
        List<int[]> boxes = new ArrayList<>(), refs = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++)
            for (int k = 0; k < 2; k++) {
                int[] e = PlanView.lines.get(i).ends()[k];
                if (endCount(e) != 1 || Plan.isAway(PlanView.lines.get(i))) continue;
                for (PieceCatalog.Placed p : PlanView.linePieces.get(i))
                    if (covers(p.box(), e)) {
                        // A cell of slack round it: the cursor on its edge still means that end, never a start beside it.
                        int[] b = p.box();
                        boxes.add(new int[]{b[0] - 1, b[1] - 1, b[2] + 1, b[3] + 1});
                        refs.add(new int[]{i, k});
                        break;
                    }
            }
        int u = LineSnap.endUnder(cx, cz, boxes);
        return u < 0 ? null : refs.get(u);
    }

    static int endCount(int[] c) {
        int n = 0;
        for (Plan.Line l : PlanView.lines) if (!Plan.isAway(l)) for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1]) n++;
        return n;
    }

    /** A joint's snap points: the cell itself and the middle of each face of its piece. */
    static void jointPoints(int[] c) {
        for (List<PieceCatalog.Placed> ps : PlanView.linePieces)
            for (PieceCatalog.Placed p : ps)
                if (p.joint() && covers(p.box(), c)) {
                    int[] b = p.box();
                    int mx = (b[0] + b[2]) / 2, mz = (b[1] + b[3]) / 2;
                    snapPoints = List.of(c, new int[]{b[0], mz}, new int[]{b[2], mz}, new int[]{mx, b[1]}, new int[]{mx, b[3]});
                    if (!"end".equals(snap)) snap = "tower";
                    return;
                }
        snapPoints = List.of(c);
    }

    /** Structurize ghosts of the live pieces, one cache key each; stale keys removed. */
    static void showGhosts() {
        int n = 0;
        for (PieceCatalog.Placed p : live) {
            Blueprint bp = PieceCatalog.rotated(PlannerScreen.pack(), p.path(), p.turns());
            if (bp == null) continue;
            BlueprintPreviewData data = new BlueprintPreviewData(false);
            data.setRenderBlocksNice(true);
            // Turn first: setBlueprint applies the turn to the (shared) blueprint once, not NONE then back.
            data.setRotationMirror(PieceCatalog.rotation(p.turns()));
            data.setBlueprint(bp);
            data.setPos(p.anchor());
            RenderingCache.queue(Planner.PREVIEW_KEY + "_live_" + n++, data);
        }
        for (int i = n; i < ghosts; i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_live_" + i);
        ghosts = n;
    }
}
