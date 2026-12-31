package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.JointCount;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import static com.volcanicmg.mccitybuilder.client.JointEditorScreen.*;
import static com.volcanicmg.mccitybuilder.client.JointEditorDraw.*;

/**
 * The joint check's engine: probing a joint case with the planner's own layout, tuning its alignment, and listing the issues a case has.
 */
final class JointTuning {
    private final JointEditorScreen ui;

    JointTuning(JointEditorScreen ui) {
        this.ui = ui;
    }

    /**
     * The joint check as a count, for the Pieces panel: headless, one case per {@link #step}, using this editor's own
     * layout and verdict code (so the count is the check list's, see {@link JointCount}).
     */
    static final class Probe {
        private final JointEditorScreen s;
        private List<Case> cs;
        private int[] states;
        private int next;
        /** Time spent in {@link #step} (total and the slowest call, ns) and the calls that did work. */
        long nanos, maxNanos;
        int steps;

        Probe(String pack, String fam, int level) {
            s = new JointEditorScreen(pack, fam, PieceSets.Role.CORNER, -1);
            s.lvl = level;
        }

        /** @return whether every case has been tried */
        boolean finished() {
            return cs != null && next >= cs.size();
        }

        /** Tries one more case (none once finished). @return the tally so far, or null while the family's pieces are still loading */
        JointCount.Result step() {
            if (cs == null) {
                if (PieceCatalog.families(s.pack) == null || PieceCatalog.familyOf(s.pack, s.fam) == null) return null;
                cs = s.cases();
                states = new int[cs.size()];
                java.util.Arrays.fill(states, JointCount.LOADING);
            }
            if (next < cs.size()) {
                long t0 = System.nanoTime();
                int i = next++;
                Layout l = s.layout(cs.get(i).role(), cs.get(i).kase(), cs.get(i).faces(), -1);
                states[i] = l == null ? (s.jointTuning.failedPiece(cs.get(i)) ? JointCount.SETTLED : JointCount.LOADING) : JointCount.stateOf(s.jointTuning.issues(l));
                long dt = System.nanoTime() - t0;
                nanos += dt;
                maxNanos = Math.max(maxNanos, dt);
                steps++;
            }
            List<String> names = new ArrayList<>();
            for (Case c : cs) names.add(s.caseLabel(c));
            return JointCount.tally(names, states);
        }

        /** Opens the joint editor on the first case with a problem. */
        void openFirstBad() {
            // The first real problem, else the first minor one.
            for (int want : new int[]{JointCount.BAD, JointCount.MINOR})
                for (int i = 0; cs != null && i < cs.size(); i++)
                    if (states[i] == want) {
                        JointEditorScreen e = new JointEditorScreen(s.pack, s.fam, ROLES[cs.get(i).role()], -1);
                        e.lvl = s.lvl;
                        e.select(cs.get(i));
                        Minecraft.getInstance().setScreen(e);
                        return;
                    }
        }
    }

    /** @return the count as the check list itself works it out (its {@code verdicts}, all cases at once); the reference the {@link Probe} must match */
    static JointCount.Result reference(String pack, String fam, int lvl) {
        JointEditorScreen s = new JointEditorScreen(pack, fam, PieceSets.Role.CORNER, -1);
        s.lvl = lvl;
        List<Case> cs = s.cases();
        Map<Case, Verdict> vs = s.verdicts(cs);
        int[] st = new int[cs.size()];
        List<String> names = new ArrayList<>();
        for (int i = 0; i < st.length; i++) {
            Verdict v = vs.get(cs.get(i));
            st[i] = v == null || v.loading() ? (s.jointTuning.failedPiece(cs.get(i)) ? JointCount.SETTLED : JointCount.LOADING) : v.ok() ? JointCount.OK : JointCount.stateOf(v.issues());
            names.add(s.caseLabel(cs.get(i)));
        }
        return JointCount.tally(names, st);
    }

    /**
     * Dev tool (DevBridge {@code /tune}): fixes every failing case of a family at a level and Saves it, keeping a result only when the case then
     * lays out clean (no overlap, no fit gap, centred). First the editor's Auto-fix; when that leaves a problem, the best clean alternative over all
     * eight joint orientations and every safe run alignment ({@link #deepFix}). A fix that still has a problem, or a run matching the joint worse than
     * {@code minMatch}, is dropped: nothing broken or sloppy is saved.
     *
     * @param minMatch the least cross-section match (0 to 1) every run of a fix must have
     * @return one line per failing case: "label: fixed (how, turn T, min match M)" / "label: kept auto (reason)", or "loading" while pieces load
     */
    static List<String> tune(String pack, String fam, int lvl, double minMatch) {
        JointEditorScreen s = new JointEditorScreen(pack, fam, PieceSets.Role.CORNER, -1);
        s.lvl = lvl;
        List<Case> cs = s.cases();
        Map<Case, Verdict> vs = s.verdicts(cs);
        List<String> out = new ArrayList<>();
        for (Case c : cs) {
            Verdict v = vs.get(c);
            if (v == null || v.loading()) {
                out.add(s.caseLabel(c) + ": loading");
                continue;
            }
            if (v.ok()) continue;
            s.select(c);
            s.autoFix(s.layout());
            Layout after = s.layout();
            String how = "auto-fix";
            if (s.turn < 0 || after == null || !s.jointTuning.issues(after).isEmpty() || minMatch(after) < minMatch) {
                s.dropDrafts();
                s.turn = -1;
                how = s.jointTuning.deepFix(minMatch) ? "deep search" : null;
                after = s.layout();
            }
            List<String> left = after == null ? List.of("loading") : s.jointTuning.issues(after);
            if (how != null && s.turn >= 0 && left.isEmpty()) {
                double min = minMatch(after);
                s.save(after);
                out.add(s.caseLabel(c) + String.format(": fixed (%s, turn %d%s, min match %.2f)", how, s.turn & 3, PieceLayout.mirrorOf(s.turn) ? "m" : "", min));
            } else {
                s.dropDrafts();
                s.turn = -1;
                out.add(s.caseLabel(c) + ": kept auto (was " + v.issues() + (how == null ? ", no clean alternative" : ", fix left " + left) + ")");
            }
        }
        return out;
    }

    /**
     * Dev tool (DevBridge {@code /inv open}): opens the editor on a family's case whose label (as in the check list) contains {@code label}.
     *
     * @return whether such a case exists
     */
    static boolean openOn(String pack, String fam, int lvl, String label) {
        JointEditorScreen e = new JointEditorScreen(pack, fam, PieceSets.Role.CORNER, -1);
        e.lvl = lvl;
        for (Case c : e.cases())
            if (e.caseLabel(c).contains(label)) {
                e.select(c);
                Minecraft.getInstance().setScreen(e);
                return true;
            }
        return false;
    }

    /**
     * @param runs also each run's numbers: "{out shift/depth match centre-offset}"
     * @return each case of a family with its issues ("label: [overlap, opening]"), one per line (the dev bridge)
     */
    static String issuesDump(String pack, String fam, int lvl, boolean runs) {
        JointEditorScreen e = new JointEditorScreen(pack, fam, PieceSets.Role.CORNER, -1);
        e.lvl = lvl;
        StringBuilder sb = new StringBuilder();
        Map<Case, Verdict> vs = e.verdicts(e.cases());
        for (var en : vs.entrySet()) {
            sb.append(e.caseLabel(en.getKey())).append(": ").append(en.getValue().loading() ? "loading" : en.getValue().issues());
            Layout l = runs ? e.layout(en.getKey().role(), en.getKey().kase(), en.getKey().faces(), -1) : null;
            if (l != null)
                for (Run r : l.runs()) {
                    int[] b = e.runBoxes(l, r).get(0);
                    int lat = r.out() % 2 == 0 ? 1 : 0;
                    sb.append(String.format(" {%d %d/%d %.2f %d line %.2f%s box %s jb %s}", r.out(), r.fit().shift(), r.fit().depth(), r.fit().match(), b[lat] + b[lat + 2] - l.jb()[lat] - l.jb()[lat + 2],
                            PieceLayoutAlign.lineUp(new int[]{0, 0}, r.out(), l.jb(), l.joint(), r.grid(), l.width(), l.run(), r.fit().shift(), r.fit().dy()),
                            PieceLayoutAlign.openingAt(new int[]{0, 0}, r.out(), l.jb(), l.joint(), r.grid(), l.width(), l.run(), r.fit().shift(), r.fit().depth(), r.fit().dy(), false) ? " OPEN" : "",
                            java.util.Arrays.toString(b), java.util.Arrays.toString(l.jb())));
                }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** @return the worst run's match in a laid-out case */
    static double minMatch(Layout lay) {
        double min = 1;
        for (Run r : lay.runs()) min = Math.min(min, r.fit().match());
        return min;
    }

    /**
     * Drafts the clean arrangement with the best total match over every joint orientation: per run, the best-ranked safe fit that touches (depth
     * found, match {@code minMatch} or more) and keeps the run centred on the joint (the check list's three tests).
     *
     * @return whether one was found (the turn and drafts are set)
     */
    boolean deepFix(double minMatch) {
        int bestTurn = -1;
        double best = -1;
        List<PieceLayout.Fit> bestFits = null;
        for (int t : PieceLayout.ORIENTS) {
            Layout l = ui.layout(ui.role, ui.kase, ui.faces, t);
            if (l == null) continue;
            List<PieceLayout.Fit> picks = new ArrayList<>();
            double sum = 0;
            for (Run r : l.runs()) {
                PieceLayout.Fit pick = null;
                int lat = r.out() % 2 == 0 ? 1 : 0;
                for (PieceLayout.Fit f : PieceLayoutJoints.ranked(new int[]{0, 0}, r.out(), l.jb(), l.joint(), r.grid(), l.width(), l.run(), Math.max(3, l.width()), 1000)) {
                    int[] b = PieceLayout.boxes(new int[]{0, 0}, r.out(), f.off(), List.of(l.run(), l.run()), l.width(), f.shift()).get(0);
                    if (f.depth() >= 0 && f.match() >= minMatch && Math.abs(b[lat] + b[lat + 2] - l.jb()[lat] - l.jb()[lat + 2]) <= 2) {
                        pick = f;
                        break;
                    }
                }
                if (pick == null) break;
                picks.add(pick);
                sum += pick.match();
            }
            if (picks.size() == l.runs().size() && sum > best + 1e-9) {
                best = sum;
                bestTurn = t;
                bestFits = picks;
            }
        }
        if (bestFits == null) return false;
        ui.turn = bestTurn;
        ui.turnPinned = false;
        Layout l = ui.layout();
        for (int a = 0; a < l.runs().size(); a++) ui.setDraft(l.runs().get(a), new int[]{bestFits.get(a).shift(), bestFits.get(a).depth()});
        return true;
    }

    /** @return whether a piece the case needs (its straight or joint group) failed to load for good */
    boolean failedPiece(Case c) {
        PieceSets.Family f = PieceCatalog.familyOf(ui.pack, ui.fam);
        if (f == null) return false;
        // The pieces layout() picks: the main straight and the joint piece of its level.
        var st = PieceCatalogSetup.groups(ui.pack, f, PieceSets.Role.STRAIGHT);
        var js = PieceCatalogSetup.groups(ui.pack, f, ROLES[c.role()]);
        if (st.isEmpty() || js.isEmpty()) return false;
        int level = Math.max(1, ui.lvl >= 0 ? ui.lvl : LineView.level);
        PieceSets.Piece sp = st.get(0).pick(st.get(0).levels() ? level : 0, 0), jp = js.get(0).pickAs(sp, level, 0);
        return PieceCatalog.failed(ui.pack, sp.path()) || PieceCatalog.failed(ui.pack, jp.path());
    }

    /** @return the problems a laid-out case has: overlap (a run would clear or replace joint blocks; chosenoverlap when the player saved it so), nofit (no contact or a poor match), offcentre (a run more than a cell off the joint's centre), througharms (a road's two opposite arms sit on different lines) */
    List<String> issues(Layout l) {
        boolean overlap = false, chosen = false, nofit = false, off = false, opening = false, through = false, road = ui.fam != null && ui.fam.startsWith("road:");
        for (Run r : l.runs()) {
            PieceLayout.Fit f = r.fit();
            boolean hurts = PieceLayoutAlign.destructiveAt(new int[]{0, 0}, r.out(), l.jb(), l.joint(), r.grid(), l.width(), l.run(), f.shift(), f.depth(), f.dy());
            // Only a saved overlap is the player's choice (Run.chosen); an unsaved one still breaks blocks.
            overlap |= hurts && !r.chosen();
            chosen |= hurts && r.chosen();
            opening |= PieceLayoutAlign.openingAt(new int[]{0, 0}, r.out(), l.jb(), l.joint(), r.grid(), l.width(), l.run(), f.shift(), f.depth(), f.dy(), road);
            nofit |= !ui.meets(l, r);
            int[] b = ui.runBoxes(l, r).get(0);
            int lat = r.out() % 2 == 0 ? 1 : 0;
            // A run continuing the joint's face (a piece whose arms sit off its middle by design) isn't off-centre.
            boolean continues = f.depth() >= 0 ? f.match() >= 0.9 : ui.meets(l, r);
            // Nor is one that joins a corner flush with the outside of its bend: a curve's arms never stand mid-box.
            if (!l.tower() && l.runs().size() == 2 && f.depth() >= 0) {
                Run o = l.runs().get(l.runs().get(0) == r ? 1 : 0);
                continues |= PieceLayout.outerFlush(new int[]{r.out(), o.out()}, l.jb(), List.of(b, ui.runBoxes(l, o).get(0))) == 2;
            }
            off |= !continues && Math.abs(b[lat] + b[lat + 2] - l.jb()[lat] - l.jb()[lat + 2]) > 2;
            // One road running through (opposite arms, the same straight) must sit on one line.
            for (Run o : l.runs())
                if (o.out() == (r.out() + 2) % 4 && r.out() < o.out() && java.util.Arrays.equals(r.grid().ids(), o.grid().ids()))
                    through |= ui.runBoxes(l, o).get(0)[lat] != b[lat];
        }
        List<String> out = new ArrayList<>();
        if (overlap) out.add("overlap");
        // The player's choice (Save with overlap): minor, so the count and the ratchet don't move for it.
        if (chosen) out.add("chosenoverlap");
        // A tower's narrow slit beside a wall end (its parapet ring is air at wall height) reads as the stakes' own rhythm: minor.
        if (opening) out.add(l.tower() ? "towergap" : "opening");
        if (nofit) out.add("nofit");
        if (off) out.add("offcentre");
        if (through) out.add("througharms");
        return out;
    }

    /** @return how many of a family's cases have no problem but an overlap the player saved on purpose (the dev bridge's strict count leaves them out) */
    static int chosenOnly(String pack, String fam, int lvl) {
        JointEditorScreen s = new JointEditorScreen(pack, fam, PieceSets.Role.CORNER, -1);
        s.lvl = lvl;
        int n = 0;
        for (Verdict v : s.verdicts(s.cases()).values()) if (!v.loading() && v.issues().equals(List.of("chosenoverlap"))) n++;
        return n;
    }

    /** @return how many of a family's cases the previous definition called real (a gap or an overlap: "overlap" or "nofit"), for comparing (the dev bridge) */
    static int legacyReal(String pack, String fam, int lvl) {
        JointEditorScreen s = new JointEditorScreen(pack, fam, PieceSets.Role.CORNER, -1);
        s.lvl = lvl;
        List<Case> cs = s.cases();
        int n = 0;
        for (Verdict v : s.verdicts(cs).values()) if (!v.loading() && (v.issues().contains("overlap") || v.issues().contains("nofit"))) n++;
        return n;
    }
}
