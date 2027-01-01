package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import com.volcanicmg.mccitybuilder.planner.PlanMove;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;
import static com.volcanicmg.mccitybuilder.client.LineEdit.*;

/**
 * Undo of line-tool changes: plan snapshots before each user change, and the built segments taken down.
 */
final class LineUndo {
    private LineUndo() {
    }

    // Undo: the plan's lines, joint types, built pieces, chain and selection before each user change (newest first);
    // entries only from a plan clear (null otherwise: hut / decoration edits aren't undone).
    record Snap(List<Plan.Line> lines, java.util.Map<Long, Integer> joints, java.util.Map<String, List<Plan.BuiltPiece>> built, List<Plan.Line> chain,
                        int[] start, int[] prevDir, int chainBase, Plan.Line selected, int[] selectedJoint, List<Plan.Entry> entries, int builtMark,
                        Boolean chainFlip, java.util.Map<String, Integer> pieceDy, int dy, Integer floor) {
    }

    static final java.util.ArrayDeque<Snap> undos = new java.util.ArrayDeque<>();
    // Built segments whose removal went to the server: an undo brings them back as plans.
    static final java.util.Set<Plan.Line> takenDown = new java.util.HashSet<>();
    static Snap snap(boolean entries) {
        return new Snap(new ArrayList<>(PlanView.lines), new java.util.HashMap<>(PlanView.jointTypes), new java.util.HashMap<>(PlanView.builtPieces), new ArrayList<>(chain),
                start == null ? null : start.clone(), prevDir == null ? null : prevDir.clone(), chainBase, PlanLines.selectedLine(),
                selectedJoint == null ? null : selectedJoint.clone(), entries ? new ArrayList<>(PlanView.entries) : null, PlanLines.builtMark(), chainFlip,
                new java.util.HashMap<>(PlanView.pieceDy), dy, LineFloor.kept());
    }

    static boolean same(Snap a, Snap b) {
        return a.lines().equals(b.lines()) && a.joints().equals(b.joints()) && a.chain().equals(b.chain()) && java.util.Arrays.equals(a.start(), b.start())
                && java.util.Arrays.equals(a.prevDir(), b.prevDir()) && a.chainBase() == b.chainBase() && java.util.Objects.equals(a.entries(), b.entries())
                && java.util.Objects.equals(a.chainFlip(), b.chainFlip()) && a.pieceDy().equals(b.pieceDy());
    }

    /** Remembers the plan's lines before a user change, for Undo (a state equal to the last one isn't kept twice). */
    static void checkpoint() {
        checkpoint(false);
    }

    /** @param entries also the hut / decoration entries (a plan clear) */
    static void checkpoint(boolean entries) {
        Snap s = snap(entries);
        if (!undos.isEmpty() && same(undos.peek(), s)) return;
        undos.push(s);
        while (undos.size() > 64) undos.removeLast();
    }

    /** Forgets the undo history (another plan was loaded). */
    static void resetUndo() {
        undos.clear();
        takenDown.clear();
    }

    /** The server accepted (part of) a built segment's removal: an undo brings it back as a plan (one already undone becomes one now). */
    static void tookDown(Plan.Line l) {
        takenDown.add(l);
        if (PlanView.lines.contains(l)) PlanLines.replaceLine(l, l.asPlanned());
    }

    /** The segment is built again: its blocks stand. */
    static void builtAgain(Plan.Line l) {
        takenDown.remove(l);
    }

    static boolean canUndo() {
        return !undos.isEmpty();
    }

    /**
     * Backspace / Undo: back to the last checkpoint (one that changes nothing is skipped). Built and in-flight segments
     * stay as they are now ({@link PlanMove#restore}); right after a click the chain goes on from the previous end.
     */
    static void undo() {
        while (!undos.isEmpty()) {
            Snap s = undos.pop();
            Snap now = snap(s.entries() != null);
            List<Plan.Line> cur = PlanView.lines;
            for (Plan.Line w : s.lines())
                if (w.built() && !cur.contains(w)) {
                    List<Plan.Line> m = PlanBuilt.rejoinBuilt(cur, PlanView.builtPieces, w, s.built().get(PlanBuilt.lineKey(w)));
                    if (m != cur) PlanView.builtVersion++;
                    cur = m;
                }
            List<Plan.Line> ls = PlanMove.restore(s.lines(), cur, PlanLines::locked, takenDown::contains);
            List<Plan.Line> ch = new ArrayList<>(s.chain());
            ch.retainAll(ls);
            // Entries back from a clear, but none built since (their answer came after the clear).
            List<Plan.Entry> es = null;
            if (s.entries() != null) {
                es = new ArrayList<>(s.entries());
                es.removeIf(e -> PlanLines.builtSince(e, s.builtMark()));
                // Huts and decorations planned since stay (their edits aren't undone); a single piece placed since goes.
                for (Plan.Entry e : PlanView.entries) if (!es.contains(e) && !e.single()) es.add(e);
            }
            Snap to = new Snap(ls, s.joints(), s.built(), ch, s.start(), s.prevDir(), s.chainBase(), s.selected(), s.selectedJoint(), es, s.builtMark(), s.chainFlip(), s.pieceDy(), s.dy(), s.floor());
            if (same(to, now)) continue;
            closeJointMenu(false);
            PlanView.jointTypes.clear();
            PlanView.jointTypes.putAll(s.joints());
            // Assigned without a save: setLines below saves once, against the restored lines (a save here would prune the restored joints and steps).
            PlanLines.assignPieceDy(s.pieceDy());
            // Restored built records keep the pieces they were frozen with (save prunes the rest).
            for (Plan.Line l : ls) {
                String k = PlanBuilt.lineKey(l);
                if (l.built() && !PlanView.builtPieces.containsKey(k) && s.built().containsKey(k)) PlanView.builtPieces.put(k, s.built().get(k));
            }
            // Assigned without a save: setLines below saves once, against the restored lines.
            if (es != null) PlanLines.setEntries(es);
            chain.clear();
            chain.addAll(ch);
            startSplit = null;
            start = s.start();
            LineFloor.restore(s.floor());
            prevDir = s.prevDir();
            chainBase = s.chainBase();
            chainFlip = s.chainFlip();
            // No chain: the next one starts at the tool's own height.
            if (s.start() == null) dropDy();
            else dy = s.dy();
            end = null;
            int at = s.selected() == null ? -1 : ls.indexOf(s.selected());
            select(at >= 0 ? List.of(at) : List.of(), false);
            selectedJoint = s.selectedJoint();
            PlanLines.setLines(ls);
            clearLive();
            return;
        }
        endChain();
    }
}
