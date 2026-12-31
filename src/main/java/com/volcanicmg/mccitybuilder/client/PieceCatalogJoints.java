package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static com.volcanicmg.mccitybuilder.client.PieceCatalog.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogSetup.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogGrids.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogFill.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogClimb.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPick.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPlace.*;

/**
 * Choosing and fitting a joint piece (corner / T / cross / tower), its configuration lookup and the player's joint overrides.
 */
final class PieceCatalogJoints {
    private PieceCatalogJoints() {
    }

    static void noteFit(long cell, PieceLayout.Fit f) {
        jointMatch.merge(cell, f.match(), Math::min);
        if (f.depth() < 0) jointGapAir.add(cell);
    }

    /**
     * The joint piece at cell {@code c}, by the joint's type ({@link Plan#J_AUTO} unless the player chose one):
     * auto = an outer or inner corner for an L (inner when the walls face out into its bend, {@link PieceLayout#concave}), T or cross by how many lines meet, nothing for two lines in a
     * straight line; a tower only when chosen (or for old segments drawn with towers), or when auto's pick would cost
     * the runs whole straights a tower keeps. Among the role's variants and turns: the turn whose faces best match a
     * straight's end; the variant leaving the runs the least uncovered cells ({@link PieceLayout#pickJoint}).
     *
     * @param orient the piece orientation chosen for this joint in edit mode (RotationMirror ordinal), or -1 = automatic
     * @return the piece, or null for a butt joint (none / no piece) or while pieces load ({@link #jointLoading})
     */
    static Placed joint(Plan.Line l, PieceSets.Family f, int[] c, int d, List<int[]> meet, List<Plan.Line> lines, int i, PieceSets.Piece straight,
                                int width, int type, int orient) {
        boolean collinear = collinear(l, d, meet, lines);
        int degree = meet.size() + 1;
        // Directions out of the joint along each line, and the lines.
        List<Integer> outs = new ArrayList<>(List.of(d));
        List<Plan.Line> at = new ArrayList<>(List.of(l));
        for (int[] m : meet) {
            Plan.Line o = lines.get(m[0]);
            int od = PieceLayout.dir(new int[]{o.x0(), o.z0()}, new int[]{o.x1(), o.z1()});
            outs.add(m[1] == 0 ? od : (od + 2) % 4);
            at.add(o);
        }
        // The first role the family has, in the type's order of stand-ins; none = a butt joint.
        List<PieceSets.Role> primary = new ArrayList<>(), fallback = new ArrayList<>();
        // The inner corner by the walls' outside, but never where a built wall meets (it may have been laid out before
        // that rule, and no record of it may be kept) nor at an auto joint turned by hand before it (oriented as a corner).
        boolean concave = orient < 0 && at.stream().noneMatch(Plan.Line::built) && PieceLayout.concave(at, outs);
        for (PieceSets.Role r : PieceLayout.jointRoles(type, degree, collinear, l.towers(), concave))
            if (!groups(l.pack(), f, r).isEmpty()) {
                primary.add(r);
                break;
            }
        if (primary.isEmpty()) return null;
        // A tower, for the hint only ("try Tower: 0 gap"), never picked here.
        if (!primary.contains(PieceSets.Role.TOWER)) fallback.add(PieceSets.Role.TOWER);
        // The joint's level from the widest line meeting it, whichever line reaches the cell first.
        int[] ws = new int[at.size()], lvs = new int[at.size()];
        for (int o = 0; o < at.size(); o++) {
            PieceSets.Piece st = primary(at.get(o), 0);
            // Unknown while the pack loads; a family without straights has no say.
            ws[o] = st != null ? st.across() : families(at.get(o).pack()) == null ? -1 : 0;
            lvs[o] = at.get(o).level();
        }
        int li = PieceLayout.jointLevelLine(ws, lvs);
        if (li < 0) {
            jointLoading = true;
            return null;
        }
        int level = lvs[li];
        // The joint's piece shares the number of that line's straight (its level, or its variant).
        PieceSets.Piece like = primary(at.get(li), 0);
        // Laid out in the configuration's own frame (turned back after), so the drawing direction never changes it.
        int[] frames = jointFrames(outs, at);
        List<PieceSets.Piece> cands = new ArrayList<>();
        List<PieceSets.Role> roles = new ArrayList<>();
        int primaries = 0;
        for (List<PieceSets.Role> rs : List.of(primary, fallback)) {
            for (PieceSets.Role r : rs)
                for (PieceSets.Group g : groups(l.pack(), f, r)) {
                    cands.add(g.pickAs(like, level, i));
                    roles.add(r);
                }
            if (rs == primary) primaries = cands.size();
        }
        if (cands.isEmpty()) return null;
        List<int[]> fits = new ArrayList<>();
        int[] turns = new int[cands.size()];
        PieceLayoutAlign.JointFix[] fixes = new PieceLayoutAlign.JointFix[cands.size()];
        int[] rots = new int[cands.size()];
        boolean[] turned = new boolean[cands.size()];
        // A square straight (jungle's diagonal walks) has no run axis to compare a corner's arms with.
        PieceSets.Piece rs = primary(l, 0);
        boolean roadL = !l.isWall() && outs.size() == 2 && outs.get(0) % 2 != outs.get(1) % 2 && rs != null && rs.sx() != rs.sz();
        for (int q = 0; q < cands.size(); q++) {
            PieceSets.Piece p = cands.get(q);
            // Each frame the joint may be laid out in (an L has two): the one whose weakest run meets it best.
            int rot = frames[0], best = 0;
            List<Integer> oc = new ArrayList<>();
            double bestScore = -1;
            int bestFlush = -1;
            for (int fr : frames) {
                List<Integer> ocf = new ArrayList<>();
                for (int o : outs) ocf.add(Math.floorMod(o - fr, 4));
                double[] contact = new double[4], shape = new double[4], bestMatch = new double[4], weakest = new double[4];
                boolean[] closedRun = new boolean[4];
                java.util.Arrays.fill(bestMatch, 1);
                java.util.Arrays.fill(weakest, 1);
                boolean roadCorner = roadL && (roles.get(q) == PieceSets.Role.CORNER || roles.get(q) == PieceSets.Role.INNER);
                for (int k = 0; k < 4; k++) {
                    PieceLayout.Grid jg = grid(l.pack(), p.path(), k);
                    // Every turn must be scored, or the pick could change once the rest loads.
                    if (jg == null) {
                        jointLoading = !failed(l.pack(), p.path());
                        return null;
                    }
                    int[] jb = PieceLayout.centred(c, jg.sx(), jg.sz());
                    double score = 0;
                    for (int o = 0; o < ocf.size(); o++) {
                        // Each line's straight as it is really placed: turned for that line's own direction and flip (a line
                        // arriving at the joint runs the other way from one leaving it).
                        Plan.Line ln = at.get(o);
                        PieceSets.Piece st = primary(ln, 0);
                        if (st == null) continue;
                        int ldir = PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()});
                        PieceLayout.Grid sg = grid(ln.pack(), st.path(), sturn(st, ldir, ln.flip()) - fr);
                        if (sg == null) {
                            jointLoading = !failed(ln.pack(), st.path());
                            return null;
                        }
                        // By shape and material: a road corner's faces can share a shape, its open sides share the road's blocks.
                        score += PieceLayoutJoints.faceScore(c, ocf.get(o), jb, jg, sg, st.across(), st.run());
                        // The floor judges wall corners only, by their weakest run (towers, T's, crosses and roads keep their contact order).
                        if (outs.size() == 2 && l.isWall() && (roles.get(q) == PieceSets.Role.CORNER || roles.get(q) == PieceSets.Role.INNER)) bestMatch[k] = Math.min(bestMatch[k], PieceLayout.fit(c, ocf.get(o), jb, jg, sg, st.across(), st.run(), Math.max(3, st.across())).match());
                        if (roadCorner) weakest[k] = Math.min(weakest[k], PieceLayout.fit(c, ocf.get(o), jb, jg, sg, st.across(), st.run(), Math.max(3, st.across())).match());
                    }
                    contact[k] = score;
                    // Ties (no run touches, or symmetric faces): the turn whose arms look like the line's straight.
                    PieceSets.Piece st0 = primary(l, 0);
                    PieceLayout.Grid sg0 = st0 == null ? null : grid(l.pack(), st0.path(), 0);
                    if (sg0 != null) {
                        double[] ac = PieceLayoutJoints.armClosed(jg, ocf, sg0, l.flip());
                        shape[k] = ac[0] - ac[1];
                        closedRun[k] = roadCorner && PieceLayoutJoints.closedTowardRun(jg, ocf, sg0, l.flip());
                    }
                }
                int pick = PieceLayoutJoints.pickTurn(contact, bestMatch, shape);
                // Only a road corner whose pick turns a closed side toward a run changes (corners already right never do).
                int alt = roadCorner && closedRun[pick] ? PieceLayoutJoints.pickRoadCorner(contact, bestMatch, shape, closedRun, weakest) : pick;
                boolean fixTurn = alt != pick;
                pick = alt;
                int shaped = roadCorner ? PieceLayoutJoints.shapeTurn(grid(l.pack(), p.path(), 0), ocf) : -1;
                if (shaped >= 0 && shaped != pick) {
                    pick = shaped;
                    fixTurn = false;
                }
                PieceLayout.Grid jp = grid(l.pack(), p.path(), pick);
                int[] jpb = jp == null ? null : PieceLayout.centred(c, jp.sx(), jp.sz());
                double worst = 1;
                List<int[]> bxs = new ArrayList<>();
                List<PieceLayout.Fit> fs = new ArrayList<>();
                int[] ocArr = new int[ocf.size()];
                for (int o = 0; o < at.size() && jp != null; o++) {
                    ocArr[o] = ocf.get(o);
                    Plan.Line ln = at.get(o);
                    PieceSets.Piece st = primary(ln, 0);
                    PieceLayout.Grid sg = st == null ? null : grid(ln.pack(), st.path(), sturn(st, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip()) - fr);
                    PieceLayout.Fit rf = sg == null ? new PieceLayout.Fit(0, 0, 1, 0) : PieceLayout.fit(c, ocf.get(o), jpb, jp, sg, st.across(), st.run(), Math.max(3, st.across()));
                    worst = Math.min(worst, rf.match());
                    fs.add(rf);
                    bxs.add(sg == null ? new int[4] : PieceLayout.boxes(c, ocf.get(o), rf.off(), List.of(st.run()), st.across(), rf.shift()).get(0));
                }
                double score = PieceLayout.frameScore(worst, contact[pick]);
                // A tie: the frame whose runs sit flush with the L's outer edge.
                int flush = jp == null || fs.size() < ocArr.length ? 0 : PieceLayout.outerFlush(ocArr, jpb, bxs);
                if (score > bestScore + 1e-9 || score > bestScore - 1e-9 && flush > bestFlush) {
                    bestScore = score;
                    bestFlush = flush;
                    best = pick;
                    rot = fr;
                    oc = ocf;
                    turned[q] = fixTurn;
                }
            }
            rots[q] = rot;
            fixes[q] = jointFix(l.pack(), p.path(), outs, at);
            // A turn / mirror chosen for this joint wins over the style's setting (whose run alignments hold for its own turn only).
            if (orient >= 0 && fixes[q] != null && fixes[q].turn() != orient) fixes[q] = null;
            if (fixes[q] != null) best = PieceLayout.orient(fixes[q].turn(), -rot);
            if (orient >= 0) {
                best = PieceLayout.orient(orient, -rot);
                turned[q] = false;
            }
            turns[q] = best;
            // What the meeting runs keep with this piece: whole straights and uncovered cells (other ends taken as free).
            PieceLayout.Grid jg = grid(l.pack(), p.path(), best);
            // A chosen mirror wasn't among the turns searched: it may still be loading.
            if (jg == null) {
                jointLoading = !failed(l.pack(), p.path());
                return null;
            }
            int[] jb = PieceLayout.centred(c, jg.sx(), jg.sz());
            int pieces = 0, left = 0;
            for (int o = 0; o < at.size(); o++) {
                Plan.Line ln = at.get(o);
                PieceSets.Piece st = primary(ln, 0);
                if (st == null) continue;
                int ldir = PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()});
                PieceLayout.Grid sg = grid(ln.pack(), st.path(), sturn(st, ldir, ln.flip()) - rot);
                if (sg == null) continue;
                int off = PieceLayout.fit(c, oc.get(o), jb, jg, sg, st.across(), st.run(), Math.max(3, st.across()), fixes[q] == null ? null : fixes[q].runs()[o]).off();
                int cells = Math.max(Math.abs(ln.x1() - ln.x0()), Math.abs(ln.z1() - ln.z0())) + 1 - off;
                int[] fit = PieceLayout.runFit(cells, runLengths(ln));
                pieces += fit[0];
                left += fit[1];
            }
            fits.add(new int[]{pieces, left});
        }
        int q = PieceLayout.pickJoint(fits.subList(0, primaries), primaries);
        int towerGap = -1;
        for (int k = primaries; k < fits.size(); k++) towerGap = towerGap < 0 ? fits.get(k)[1] : Math.min(towerGap, fits.get(k)[1]);
        jointNotes.put(Plan.cell(c[0], c[1]), new int[]{roles.get(q).ordinal(), fits.get(q)[1], towerGap});
        if (fixes[q] != null) {
            Map<Integer, int[]> byOut = new HashMap<>();
            for (int o = 0; o < outs.size(); o++) if (fixes[q].runs()[o] != null) byOut.put(outs.get(o), fixes[q].runs()[o]);
            jointFixes.put(Plan.cell(c[0], c[1]), byOut);
        }
        int rot = rots[q];
        jointRots.put(Plan.cell(c[0], c[1]), rot);
        PieceLayout.Grid jc = grid(l.pack(), cands.get(q).path(), turns[q]);
        Blueprint jbp = rotated(l.pack(), cands.get(q).path(), PieceLayout.orient(turns[q], rot));
        if (jbp == null || jc == null) {
            jointLoading = !failed(l.pack(), cands.get(q).path());
            return null;
        }
        int[] box = PieceLayout.rotBox(c, PieceLayout.centred(c, jc.sx(), jc.sz()), rot);
        // A road corner turned off its pick also moves so both its runs sit on their lines, flush with its outer edge.
        boolean turnedMove = turned[q] && fixes[q] == null;
        // Every other unbuilt corner moves too, so its arms sit on their lines' axes: a chain corner, straight, opposite corner then lines up.
        boolean corner = outs.size() == 2 && outs.get(0) % 2 != outs.get(1) % 2 && roles.get(q) != PieceSets.Role.END && at.stream().noneMatch(Plan.Line::built);
        int[] mv = turnedMove ? roadMove(c, outs, at, l.pack(), cands.get(q).path(), turns[q], rot)
                : corner ? cornerMove(c, outs, at, l.pack(), cands.get(q).path(), turns[q], rot, fixes[q]) : null;
        // Never place a turned corner unmoved: a Build in that frame would freeze it there.
        if (mv == MOVE_LOADING) return null;
        if (mv != null) {
            box = new int[]{box[0] + mv[0], box[1] + mv[1], box[2] + mv[0], box[3] + mv[1]};
            if (turnedMove) jointOuts.put(Plan.cell(c[0], c[1]), new int[]{outs.get(0), outs.get(1)});
        }
        return place(l.pack(), cands.get(q).path(), PieceLayout.orient(turns[q], rot), box, roles.get(q));
    }

    private static final int[] MOVE_LOADING = new int[0];

    /** @return a road corner's move ({@link PieceLayout#jointMove}) with its runs kept to its outer edge ({@link PieceLayout#outerFit}), or {@link #MOVE_LOADING} while a piece loads */
    private static int[] roadMove(int[] c, List<Integer> outs, List<Plan.Line> at, String pack, String path, int turnC, int rot) {
        PieceLayout.Grid jc = grid(pack, path, turnC);
        if (jc == null) {
            jointLoading = true;
            return MOVE_LOADING;
        }
        int[] jbc = PieceLayout.centred(c, jc.sx(), jc.sz()), o2 = {outs.get(0), outs.get(1)};
        PieceLayout.Fit[] fw = new PieceLayout.Fit[2];
        for (int o = 0; o < 2; o++) {
            Plan.Line ln = at.get(o);
            PieceSets.Piece st = primary(ln, 0);
            PieceLayout.Grid sg = st == null ? null : grid(ln.pack(), st.path(), sturn(st, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip()) - rot);
            if (sg == null) {
                jointLoading = true;
                return MOVE_LOADING;
            }
            int dC = Math.floorMod(o2[o] - rot, 4);
            PieceLayout.Fit fc = PieceLayout.fit(c, dC, jbc, jc, sg, st.across(), st.run(), Math.max(3, st.across()));
            fc = PieceLayoutJoints.outerFit(c, dC, Math.floorMod(o2[1 - o] - rot, 4), jbc, jc, sg, st.across(), st.run(), Math.max(3, st.across()), fc);
            fw[o] = PieceLayout.fitBack(c, dC, fc, st.across(), st.run(), rot);
        }
        return PieceLayoutJoints.jointMove(o2, fw);
    }

    /** Corners stay centred on their cell: adoption of roads built before they moved ({@link PlanAdopt}), and the dev bridge's {@code nomove on}. */
    static boolean noCornerMove;

    /**
     * @return a corner's move ({@link PieceLayoutJoints#jointMove}) putting both runs on their lines' axes (they then meet it at the shift a chain's straights share),
     * {@link #MOVE_LOADING} while a piece loads, the runs' saved / built-in alignments counted as the layout counts them
     */
    private static int[] cornerMove(int[] c, List<Integer> outs, List<Plan.Line> at, String pack, String path, int turnC, int rot, PieceLayoutAlign.JointFix fix) {
        if (noCornerMove) return null;
        PieceLayout.Grid jc = grid(pack, path, turnC), jw = grid(pack, path, PieceLayout.orient(turnC, rot));
        if (jc == null || jw == null) {
            jointLoading = true;
            return MOVE_LOADING;
        }
        int[] jbc = PieceLayout.centred(c, jc.sx(), jc.sz()), o2 = {outs.get(0), outs.get(1)};
        PieceLayout.Fit[] fw = new PieceLayout.Fit[2];
        for (int o = 0; o < 2; o++) {
            Plan.Line ln = at.get(o);
            PieceSets.Piece st = primary(ln, 0);
            int sw = st == null ? 0 : sturn(st, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip());
            PieceLayout.Grid sg = st == null ? null : grid(ln.pack(), st.path(), sw - rot), sgw = st == null ? null : grid(ln.pack(), st.path(), sw);
            if (sg == null || sgw == null) {
                jointLoading = true;
                return MOVE_LOADING;
            }
            int dC = Math.floorMod(o2[o] - rot, 4);
            // The run as the layout will fit it: the saved / built-in alignment of this pair first, else the setting's, else the search.
            int[] al = PieceLayoutAlign.relAlign(PieceLayoutAlign.alignAt(jw, sgw, o2[o]), c, o2[o], PieceLayout.rotBox(c, jbc, rot), st.across());
            fw[o] = PieceLayout.fitBack(c, dC, PieceLayoutAlign.fitWith(c, dC, jbc, jc, sg, st.across(), st.run(), 2 * Math.max(3, st.across()), al, fix == null ? null : fix.runs()[o]),
                    st.across(), st.run(), rot);
        }
        int[] mv = PieceLayoutJoints.jointMove(o2, fw);
        return mv[0] == 0 && mv[1] == 0 ? null : mv;
    }

    /** @return a moved road corner's run kept to the corner's outer edge ({@link PieceLayout#outerFit}), as its move assumed; else {@code f} */
    static PieceLayout.Fit roadRun(int[] c, int d, int dC, int rot, int[] jbC, PieceLayout.Grid jgC, PieceLayout.Grid sgC, int width, int run, PieceLayout.Fit f) {
        int[] o = jointOuts.get(Plan.cell(c[0], c[1]));
        if (o == null) return f;
        int other = o[0] == d ? o[1] : o[0];
        return PieceLayoutJoints.outerFit(c, dC, Math.floorMod(other - rot, 4), jbC, jgC, sgC, width, run, Math.max(3, width), f);
    }

    /** @return the quarter turns from a joint configuration's candidate frames to the world ({@link PieceLayout#frameRots}) */
    private static int[] jointFrames(List<Integer> outs, List<Plan.Line> at) {
        int[] o = new int[outs.size()], st = new int[outs.size()];
        String[] sp = new String[outs.size()];
        boolean[] sym = new boolean[outs.size()];
        for (int q = 0; q < o.length; q++) {
            Plan.Line ln = at.get(q);
            PieceSets.Piece p = primary(ln, 0);
            o[q] = outs.get(q);
            sp[q] = p == null ? "" : p.path();
            st[q] = p == null ? 0 : Math.floorMod(sturn(p, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip()), 4);
            sym[q] = p != null && symmetric(ln.pack(), p.path());
        }
        int[] kinds = new int[o.length];
        for (int q = 0; q < o.length; q++) kinds[q] = Math.floorMod(st[q] - o[q], 4);
        return PieceLayout.frameRots(o, kinds, PieceLayoutAlign.jointKey("", o, sp, st, sym).rot());
    }

    /** @return the pack of the joint piece at cell c: that of the first line ending there (the one laying it out), else {@code dflt} */
    static String jointPack(List<Plan.Line> lines, int[] c, String dflt) {
        for (Plan.Line l : lines) for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1]) return l.pack();
        return dflt;
    }

    /** @return the joint's setting from the player's or the built-in overrides for these lines meeting it, or null */
    static PieceLayoutAlign.JointFix jointFix(String pack, String jointPath, List<Integer> outs, List<Plan.Line> at) {
        int[] o = new int[outs.size()], st = new int[outs.size()];
        String[] sp = new String[outs.size()];
        boolean[] sym = new boolean[outs.size()];
        for (int q = 0; q < o.length; q++) {
            Plan.Line ln = at.get(q);
            PieceSets.Piece p = primary(ln, 0);
            if (p == null) return null;
            o[q] = outs.get(q);
            sp[q] = p.path();
            st[q] = Math.floorMod(sturn(p, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip()), 4);
            sym[q] = symmetric(ln.pack(), p.path());
        }
        return PieceLayoutAlign.jointFix(jointLookup(pack), playerAligned(pack), jointPath, o, sp, st, sym);
    }

    /** @return whether the player has an alignment saved or drafted under a key of the pack */
    static java.util.function.Predicate<String> playerAligned(String pack) {
        return k -> overrides(pack).containsKey(k) || drafts.getOrDefault(pack, Map.of()).containsKey(k);
    }

    /** @return true when the piece is the same turned 180° (false while it loads) */
    static boolean symmetric(String pack, String path) {
        PieceLayout.Grid a = grid(pack, path, 0), b = grid(pack, path, 2);
        return a != null && b != null && a.sx() == b.sx() && java.util.Arrays.equals(a.ids(), b.ids());
    }

    /** @return a pack's joint configuration overrides: the player's, else the built-in ones */
    static java.util.function.Function<String, String> jointLookup(String pack) {
        return k -> PieceSets.alignLookup(Map.of(), overrides(pack), PieceSets.builtIn(pack), k);
    }

    /** @return the quarter turns of a straight or gate running along {@code dir} (+2 when the segment is flipped) */
    static int sturn(PieceSets.Piece p, int dir, boolean flip) {
        return PieceLayout.straightTurns(p.nativeDir(), dir, flip);
    }
}
