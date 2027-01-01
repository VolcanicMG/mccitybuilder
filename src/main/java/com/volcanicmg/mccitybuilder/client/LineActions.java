package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanMove;
import java.util.ArrayList;
import java.util.List;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;
import static com.volcanicmg.mccitybuilder.client.LineEdit.*;

/**
 * One-shot edits of the plan from keys and buttons: raise / lower, fill gaps, remove the hovered segment, Clear, gate.
 */
final class LineActions {
    private LineActions() {
    }

    /** PgUp / PgDn: raise or lower (blocks added to the mode's height) every selected segment, else what is drawn next. */
    static void raise(int d) {
        if (edit && sel.size() > 1) {
            List<Plan.Line> ls = new ArrayList<>(PlanView.lines);
            for (int i : sel)
                if (i < ls.size() && !PlanLines.locked(ls.get(i)))
                    ls.set(i, ls.get(i).withHeight(ls.get(i).height(), Math.max(-64, Math.min(64, ls.get(i).dy() + d)), ls.get(i).base()));
            if (ls.equals(PlanView.lines)) return;
            checkpoint();
            PlanLines.setLines(ls);
            return;
        }
        Plan.Line s = PlanLines.selectedLine();
        if (s != null) setSelected(s.withHeight(s.height(), Math.max(-64, Math.min(64, s.dy() + d)), s.base()));
        else if (!edit) raiseTo(dy + d);
    }

    /**
     * @return the planned segments Fill gaps acts on: the selection (edit mode), else the selected segment, else every
     * one of the tool's segments; of those, the unbuilt ones leaving cells uncovered and not filling yet
     */
    static List<Integer> fillTargets() {
        List<Integer> from = new ArrayList<>(edit && !sel.isEmpty() ? sel : PlanView.selectedLine >= 0 ? List.of(PlanView.selectedLine) : List.of());
        if (from.isEmpty()) for (int i = 0; i < PlanView.lines.size(); i++) if (PlanView.lines.get(i).tool().equals(tool)) from.add(i);
        List<Integer> out = new ArrayList<>();
        for (int i : from)
            if (i < PlanView.lines.size() && i < PlanView.lineShort.size() && PlanView.lineShort.get(i) > 0 && !PlanLines.locked(PlanView.lines.get(i))
                    && !PlanView.lines.get(i).fill()) out.add(i);
        return out;
    }

    /**
     * Fill gaps: the targets ({@link #fillTargets}) close their uncovered cells with a straight cropped to exactly
     * those cells (the line's fill flag; one undo step). A run whose gap can't close that way (its pieces failed to
     * load) stays as it was, and the hint says how many.
     *
     * @return false when there was nothing to fill
     */
    // When Fill gaps first found pieces still loading (0: it didn't).
    private static long fillLoadingSince;

    static boolean fillGaps() {
        List<Integer> at = fillTargets();
        if (at.isEmpty()) return false;
        List<Plan.Line> ls = new ArrayList<>(PlanView.lines);
        for (int i : at) ls.set(i, ls.get(i).withFill(true));
        PieceCatalog.Layout lay = PieceCatalog.layout(ls, PlanView.jointTypes);
        int stuck = 0, gap = 0;
        boolean loading = false;
        String failed = null;
        for (int i : at)
            if (lay.shortened().get(i) > 0) {
                ls.set(i, ls.get(i).withFill(false));
                stuck++;
                gap = Math.max(gap, lay.shortened().get(i));
                // Still loading only says so (it clears in seconds); a piece that never loads, or no piece that fits, says what.
                String why = PieceCatalog.fillWhy.getOrDefault(i, "no_source");
                if (why.equals("loading")) loading = true;
                else if (why.startsWith("failed ")) failed = why.substring(7);
            }
        // "Still loading" that outlasts 10 s isn't loading: said so, not "try again" for ever.
        long now = System.currentTimeMillis();
        if (!loading) fillLoadingSince = 0;
        else if (fillLoadingSince == 0) fillLoadingSince = now;
        String[] msg = loading && now - fillLoadingSince > 10_000 ? new String[]{stuck == 1 ? "mccitybuilder.line.fill_hung_one" : "mccitybuilder.line.fill_hung", "" + stuck}
                : com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops.fillMessage(at.size(), stuck, loading, failed, gap);
        flash = msg[0];
        flashArg = msg[1];
        flashUntil = System.currentTimeMillis() + 3000;
        if (stuck == at.size()) {
            // The trial layout left PieceCatalog's per-layout state behind: lay the plan out again.
            PlanLines.relayout();
            return true;
        }
        checkpoint();
        for (int k = 0; k < chain.size(); k++) {
            int ci = PlanView.lines.indexOf(chain.get(k));
            if (ci >= 0) chain.set(k, ls.get(ci));
        }
        PlanLines.setLines(ls);
        return true;
    }

    /** @return true when the segment under the cursor is built (or on its way): right-click never removes it */
    static boolean hoverBuilt() {
        return hoverLine >= 0 && hoverLine < PlanView.lines.size() && PlanLines.locked(PlanView.lines.get(hoverLine));
    }

    /**
     * Del / right-click (planned segments only) / Remove: deletes the hovered planned segment (or the selected one); Undo brings it back.
     *
     * @return false when there was none
     */
    static boolean removeHovered() {
        List<Integer> which = edit && !sel.isEmpty() ? new ArrayList<>(sel)
                : List.of(hoverLine >= 0 && hoverLine < PlanView.lines.size() ? hoverLine : PlanView.selectedLine);
        List<Plan.Line> gone = new ArrayList<>();
        for (int i : which) if (i >= 0 && i < PlanView.lines.size()) gone.add(PlanView.lines.get(i));
        if (gone.isEmpty()) return false;
        // Built records: with the server part their pieces are taken down too (creative: matching blocks removed at
        // once; survival: a builder's REMOVE order per piece, which clears whatever stands where its blocks are).
        checkpoint();
        // A built segment stays in the plan until the server has taken it down (PlanBatches.onBatchResult): refused, no
        // answer or nothing sent, it is still there, built.
        int sent = 0, kept = 0;
        List<Plan.Line> drop = new ArrayList<>();
        for (Plan.Line l : gone)
            if (!l.built()) drop.add(l);
            else if (PlanBatches.removing(l) || PlanLines.sendRemoval(l)) sent++;
            else kept++;
        if (sent > 0 || kept > 0) {
            flash = kept > 0 ? "mccitybuilder.line.built_kept" : Planner.creative() ? "mccitybuilder.line.built_deleted" : "mccitybuilder.line.built_remove_ordered";
            flashArg = kept > 0 ? kept : sent;
            flashUntil = System.currentTimeMillis() + 4000;
        }
        List<Plan.Line> keep = new ArrayList<>(PlanView.lines);
        keep.removeAll(drop);
        PlanLines.setLines(keep);
        select(List.of(), false);
        PlanView.selectedLine = -1;
        hoverLine = -1;
        endChain();
        return true;
    }

    // A perpendicular wall's free end the live run passes: the run is split there on the click (a T).
    static int[] teeCell;

    static long clearArmed;

    /** @return how much of Clear's confirm window is left (1 just armed, 0 not armed) */
    static float clearArm() {
        long left = clearArmed - System.currentTimeMillis();
        return left <= 0 ? 0 : left / 3000f;
    }

    /**
     * The tool's Clear: removes its planned segments (built and in-flight ones stay; huts, decorations and the other
     * tool's segments are untouched). The first click arms it for 3 s; Undo brings them all back.
     */
    static void clearTool() {
        List<Plan.Line> keep = PlanMove.clearTool(PlanView.lines, tool, PlanLines::locked);
        int n = PlanView.lines.size() - keep.size();
        if (n == 0) return;
        long now = System.currentTimeMillis();
        if (now > clearArmed) {
            clearArmed = now + 3000;
            flash = "mccitybuilder.line.clear_confirm." + tool;
            flashArg = n;
            flashUntil = clearArmed;
            return;
        }
        clearArmed = 0;
        checkpoint();
        endChain();
        select(List.of(), false);
        PlanLines.setLines(keep);
        // What stays and why: built records (Remove deletes them) and segments on their way to the server.
        int kept = 0;
        for (Plan.Line l : keep) if (l.tool().equals(tool)) kept++;
        flash = kept > 0 ? "mccitybuilder.line.cleared_kept." + tool : "mccitybuilder.line.cleared";
        flashArg = kept > 0 ? kept : n;
        flashUntil = now + 1500;
    }

    /** Gate in the selected wall segment, or in the next one drawn. */
    static void toggleGate() {
        Plan.Line s = PlanLines.selectedLine();
        if (s != null && s.isWall()) setSelected(s.with(s.family(), s.level(), s.variant(), s.towers(), !s.gate()));
        else if (s == null && wall()) gate = !gate;
    }

    /** @return the summed block count of placed pieces (their material cost in blocks) */
    static int cost(List<PieceCatalog.Placed> ps) {
        int n = 0;
        for (PieceCatalog.Placed p : ps) n += p.blocks();
        return n;
    }
}
