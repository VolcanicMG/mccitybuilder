package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.LineSnap;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanRoute;
import com.volcanicmg.mccitybuilder.planner.PlanMove;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.BlockHitResult;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;

/**
 * Edit mode of the line tool: selecting segments and joints, hover handles, dragging ends, bodies and joints, Esc to deselect.
 */
final class LineEdit {
    private LineEdit() {
    }

    // Edit mode: no drawing; hover / select a segment or a joint, drag ends, bodies and joints.
    static boolean edit;
    static int[] hoverJoint, selectedJoint;
    // A drag in edit mode: what is dragged (0 = an end of the selected segment, 1 = the segment, 2 = the joint), the
    // points it moves, the cell it started at, and the plan as it would be (null = can't move there).
    static int dragKind = -1;
    static List<int[]> dragPoints = List.of();
    static int[] dragFrom;
    static List<Plan.Line> dragPreview;
    static int[] dragDelta;
    // ---- edit mode ----

    /** X / the Edit button: edit mode on or off (on: the chain ends; off: the selection clears). */
    static void toggleEdit() {
        if (!edit && RouteView.on) RouteView.reset();
        edit = !edit;
        finishChain();
        select(List.of(), false);
        hoverJoint = null;
        hoverMid = -1;
        dragKind = -1;
        dragPreview = null;
    }

    // Edit selection: the selected segments (indices), whether they are a whole connected wall, the select mode.
    static final List<Integer> sel = new ArrayList<>();
    static boolean selWhole, wholeMode;
    // Hover from the screen-space handles: a joint node, a segment's middle handle, or a segment's body.
    static int hoverMid = -1;
    // The last drag's outcome for the flash, and a short status while dragging.
    static String dragStatus;
    static boolean dragFits = true;
    static long lastPress;
    static int lastPressLine = -1;

    /** @return true when segment i is selected (edit mode) */
    static boolean selected(int i) {
        return edit && sel.contains(i);
    }

    /** @return what a click would select now (lighter outline): the hovered segment, or its whole wall */
    static List<Integer> hoverPreview(boolean alt) {
        int i = hoverMid >= 0 ? hoverMid : hoverLine;
        if (!edit || hoverJoint != null || i < 0) return List.of();
        return wholeMode || alt ? PlanMove.connected(PlanView.lines, i) : List.of(i);
    }

    static void select(List<Integer> ls, boolean whole) {
        sel.clear();
        sel.addAll(ls);
        selWhole = whole;
        selectedJoint = null;
        PlanView.selectedLine = sel.size() == 1 ? sel.get(0) : -1;
    }

    /**
     * A press in edit mode: a joint node selects that joint and drags it; a segment's middle handle selects the
     * segment (or its whole wall: Whole wall mode, Alt or a double-click) and drags the selection; a click on a
     * selected segment's body drags the selection; elsewhere on a body selects; anywhere else clears the selection.
     */
    static void press(BlockHitResult hit, boolean alt) {
        long now = System.currentTimeMillis();
        int body = hoverLine, line = hoverMid >= 0 ? hoverMid : body;
        boolean dbl = line >= 0 && line == lastPressLine && now - lastPress < 350;
        lastPress = now;
        lastPressLine = line;
        int[] from = hit == null ? null : new int[]{hit.getBlockPos().getX(), hit.getBlockPos().getZ()};
        closeJointMenu(false);
        // A planned single piece under the cursor: selected (it edits like a plan entry); a drag lifts it.
        int single = hoverJoint == null && hit != null ? PlanSingles.singleAt(hit.getBlockPos()) : -1;
        singlePress = null;
        if (single >= 0) {
            select(List.of(), false);
            PlanView.selected = single;
            singlePress = from;
            return;
        }
        if (PlanSingles.singleSelected()) PlanView.selected = -1;
        if (hoverJoint != null) {
            select(List.of(), false);
            selectedJoint = hoverJoint.clone();
            openJointMenu();
            // A node a built segment ends at opens the menu but never drags (that end can't move).
            if (from != null && PlanRoute.nodeMovable(PlanView.lines, selectedJoint, PlanLines::locked)) startDrag(2, List.of(selectedJoint), from);
            return;
        }
        if (line < 0) {
            select(List.of(), false);
            return;
        }
        boolean whole = wholeMode || alt || dbl;
        if (!sel.contains(line) || whole && !selWhole || dbl) select(whole ? PlanMove.connected(PlanView.lines, line) : List.of(line), whole);
        else if (hoverMid < 0 && !sel.contains(body)) return;
        // A built segment is selected (Del / Remove), never dragged.
        if (from == null || sel.stream().anyMatch(i -> i < PlanView.lines.size() && PlanLines.locked(PlanView.lines.get(i)))) return;
        List<int[]> pts = new ArrayList<>();
        for (int i : sel) for (int[] e : PlanView.lines.get(i).ends()) if (pts.stream().noneMatch(p -> p[0] == e[0] && p[1] == e[1])) pts.add(e);
        startDrag(1, pts, from);
    }

    static void startDrag(int kind, List<int[]> points, int[] from) {
        // What moves is settled here: the cursor passing over another floor doesn't change it.
        List<Plan.Line> mine = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size(); i++) {
            Plan.Line l = PlanView.lines.get(i);
            if (kind == 1 ? sel.contains(i) : !Plan.isAway(l) && endsAt(l, points.get(0))) mine.add(l);
        }
        java.util.Set<Plan.Line> away = new java.util.HashSet<>(Plan.away);
        for (Plan.Line l : PlanView.lines)
            for (int[] p : points)
                if (endsAt(l, p)) {
                    boolean with = mine.contains(l);
                    for (Plan.Line m : mine) with |= endsAt(m, p) && !com.volcanicmg.mccitybuilder.planner.LineLevels.apart(l, m, p[0], p[1], Plan.levels);
                    if (with) away.remove(l);
                    else away.add(l);
                }
        Plan.away = away;
        dragKind = kind;
        dragPoints = points;
        dragFrom = from;
        dragPreview = null;
        dragDelta = null;
        dragStatus = null;
    }

    private static boolean endsAt(Plan.Line l, int[] c) {
        return l.x0() == c[0] && l.z0() == c[1] || l.x1() == c[0] && l.z1() == c[1];
    }

    static boolean dragging() {
        return dragKind >= 0;
    }

    /** Esc while dragging: nothing moves. */
    static void cancelDrag() {
        dragKind = -1;
        dragPreview = null;
        dragDelta = null;
        dragStatus = null;
        flash = "mccitybuilder.edit.cancelled";
        flashUntil = System.currentTimeMillis() + 1200;
    }

    /**
     * While dragging: the plan as the move would leave it. A single point snaps onto another segment's end; without
     * Shift the move snaps to the nearest position where every run with joints at both ends stays whole
     * ({@link PlanMove#fitMove}); with Shift it goes where the cursor is, and the status says if a piece is lost.
     */
    static void dragTo(BlockHitResult hit, boolean free) {
        if (dragKind < 0 || hit == null) return;
        int[] c = {hit.getBlockPos().getX(), hit.getBlockPos().getZ()};
        if (dragPoints.size() == 1) {
            List<int[][]> others = new ArrayList<>();
            for (Plan.Line l : PlanView.lines) {
                boolean mine = false;
                for (int[] e : l.ends()) mine |= e[0] == dragPoints.get(0)[0] && e[1] == dragPoints.get(0)[1];
                if (!mine && !Plan.isAway(l)) others.add(l.ends());
            }
            int[] e = LineSnap.nearEndpoint(hit.getLocation().x, hit.getLocation().z, others, radius(hit));
            if (e != null) c = new int[]{e[0] + dragFrom[0] - dragPoints.get(0)[0], e[1] + dragFrom[1] - dragPoints.get(0)[1]};
        }
        int dx = c[0] - dragFrom[0], dz = c[1] - dragFrom[1];
        List<int[]> lens = lensAll();
        if (!free) {
            int[] f = PlanMove.fitMove(PlanView.lines, dragPoints, dx, dz, PlanLines::locked, PlanView.lineOffs, lens, 9);
            if (f != null) {
                dx = f[0];
                dz = f[1];
            }
        }
        dragDelta = new int[]{dx, dz};
        // A real drag is a move, not a menu pick.
        if (dx != 0 || dz != 0) closeJointMenu(false);
        dragPreview = PlanMove.move(PlanView.lines, dragPoints, dx, dz, PlanLines::locked);
        dragFits = dragPreview != null && PlanMove.allFit(PlanView.lines, dragPreview, PlanView.lineOffs, lens);
        boolean out = dragPreview != null && movesOut(PlanView.lines, dragPreview);
        if (out) dragFits = false;
        dragStatus = net.minecraft.network.chat.Component.translatable(out ? "mccitybuilder.edit.cant_outside" : dragPreview == null ? "mccitybuilder.edit.cant_move"
                : dragFits ? "mccitybuilder.edit.moving" : "mccitybuilder.edit.moving_loses", kindName(), Math.abs(dx) + Math.abs(dz)).getString();
    }

    /** @return true when a segment's centreline leaves the colony's claims (unknown claims: never) */
    static boolean outside(Plan.Line l) {
        java.util.Set<Long> c = Planner.claimed();
        return !c.isEmpty() && !com.volcanicmg.mccitybuilder.planner.ColonyGeometry.footprintClaimed(l.x0(), l.z0(), l.x1(), l.z1(), c);
    }

    /** @return true when a segment the move changes would leave the claims */
    static boolean movesOut(List<Plan.Line> before, List<Plan.Line> after) {
        for (int i = 0; i < after.size(); i++) if ((i >= before.size() || !after.get(i).equals(before.get(i))) && outside(after.get(i))) return true;
        return false;
    }

    static String kindName() {
        return net.minecraft.network.chat.Component.translatable("mccitybuilder.edit.kind." + (dragKind == 2 ? "joint" : selWhole ? "wall" : "segment")).getString();
    }

    /** @return each segment's straight lengths (for fitting) */
    static List<int[]> lensAll() {
        List<int[]> out = new ArrayList<>();
        for (Plan.Line l : PlanView.lines) out.add(PieceCatalogPick.runLengths(l));
        return out;
    }

    /**
     * Release: the move is made again from the plan as it is now (a batch answer may have locked a segment, or a line
     * count changed); segments with a free end then re-fit to whole straights. Joint types and the selection follow.
     * A flash says whether it worked.
     */
    static void release() {
        if (dragKind < 0) return;
        int kind = dragKind;
        dragKind = -1;
        dragPreview = null;
        dragStatus = null;
        if (dragDelta == null || dragDelta[0] == 0 && dragDelta[1] == 0) return;
        List<Plan.Line> before = PlanView.lines, moved = PlanMove.move(before, dragPoints, dragDelta[0], dragDelta[1], PlanLines::locked);
        dragDelta = null;
        flashUntil = System.currentTimeMillis() + 1500;
        if (moved == null) {
            boolean lockedHit = false;
            for (Plan.Line l : before)
                for (int[] e : l.ends()) for (int[] p : dragPoints) lockedHit |= p[0] == e[0] && p[1] == e[1] && PlanLines.locked(l);
            flash = lockedHit ? "mccitybuilder.edit.cant_built" : "mccitybuilder.edit.cant_short";
            return;
        }
        java.util.Set<Integer> changed = new java.util.HashSet<>();
        for (int i = 0; i < moved.size(); i++) if (!moved.get(i).equals(before.get(i))) changed.add(i);
        moved = PlanMove.refitFree(moved, changed, PlanView.lineOffs, lensAll(), PlanLines::locked, 12);
        if (movesOut(before, moved)) {
            flash = "mccitybuilder.edit.cant_outside_flash";
            return;
        }
        checkpoint();
        java.util.Map<Long, int[]> to = PlanMove.moved(before, moved, dragPoints);
        java.util.Map<Long, Integer> types = new java.util.HashMap<>();
        for (var en : to.entrySet()) {
            Integer t = PlanView.jointTypes.remove(en.getKey());
            if (t != null) types.put(Plan.cell(en.getValue()[0], en.getValue()[1]), t);
        }
        PlanView.jointTypes.putAll(types);
        PlanLines.setLines(moved);
        flash = "mccitybuilder.edit.moved";
        if (kind == 2 && selectedJoint != null) {
            int[] n = to.get(Plan.cell(selectedJoint[0], selectedJoint[1]));
            if (n != null) selectedJoint = n.clone();
        }
    }

    /** Esc in edit mode: deselect; with nothing selected, @return false (edit mode then ends) */
    static boolean deselect() {
        if (jointMenu) {
            closeJointMenu(false);
            return true;
        }
        if (PlanSingles.singleSelected()) {
            PlanView.selected = -1;
            return true;
        }
        if (selectedJoint == null && sel.isEmpty() && PlanView.selectedLine < 0) return false;
        select(List.of(), false);
        return true;
    }
}
