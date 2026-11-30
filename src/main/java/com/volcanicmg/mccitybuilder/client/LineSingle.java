package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.storage.rendering.RenderingCache;
import com.ldtteam.structurize.storage.rendering.types.BlueprintPreviewData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.planner.LineSnap;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.BlockHitResult;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;
import static com.volcanicmg.mccitybuilder.client.LineEdit.*;

/**
 * Edit mode on a single planned piece: press, lift, drag, drop and step it by the wheel.
 */
final class LineSingle {
    private LineSingle() {
    }

    // Edit: the cell a press on a planned single started at (a drag lifts it), or null; the lifted entry while dragging.
    static int[] singlePress;
    static Plan.Entry lifted;
    // Where the lifted single stood in the entries, and whether the lift pushed an undo step (Esc pops it again).
    static int liftedIndex;
    static boolean liftPushed;
    // Edit: the planned single under the cursor this frame, or -1 (it wins the click and the wheel over a segment).
    static int hoverSingle = -1;

    /** @return true from a press on a planned single until its release (the press, then a drag that lifted it) */
    static boolean singleHeld() {
        return singlePress != null || lifted != null;
    }

    /**
     * A drag after a press on a single: once it leaves the pressed cell the single comes out of the plan (one undo
     * step) and follows the cursor as the Single piece ghost, snapping flush like placement (Alt: free).
     */
    static void singleDrag(BlockHitResult hit) {
        if (singlePress == null || lifted != null || hit == null || !PlanView.singleSelected()) return;
        if (hit.getBlockPos().getX() == singlePress[0] && hit.getBlockPos().getZ() == singlePress[1]) return;
        Plan.Entry e = PlanView.entries.get(PlanView.selected);
        if (PlanView.sending(e)) {
            flash = "mccitybuilder.edit.single_sending";
            flashUntil = System.currentTimeMillis() + 2000;
            singlePress = null;
            return;
        }
        int depth = undos.size();
        checkpoint(true);
        liftPushed = undos.size() > depth;
        lifted = e;
        liftedIndex = PlanView.selected;
        List<Plan.Entry> es = new ArrayList<>(PlanView.entries);
        es.remove(PlanView.selected);
        PlanView.selected = -1;
        PlanView.setEntries(es);
        PlannerPlacing.liftSingle(e);
    }

    /** The release after a single's press: a lifted one is planned where its ghost is (else back where it was) and stays selected. */
    static void singleRelease() {
        singlePress = null;
        if (lifted == null) return;
        Plan.Entry e = lifted;
        lifted = null;
        // Still loading or off the ground: it goes back where it was.
        if (!PlannerPlacing.placeSingle()) {
            putBack(e);
            return;
        }
        PlannerPlacing.stopPlacing();
        PlanView.selected = PlanView.entries.size() - 1;
        PlanView.saveEntries();
    }

    /** Esc while a single is lifted: it goes back where it was and the lift's undo step goes. @return false when none is */
    static boolean cancelSingleDrag() {
        if (lifted == null) return false;
        Plan.Entry e = lifted;
        lifted = null;
        if (liftPushed && !undos.isEmpty()) undos.pop();
        putBack(e);
        return true;
    }

    /** The planner closing or the plan unloading mid-drag: the lifted single goes back where it was (before the save). */
    static void restoreLifted() {
        if (lifted == null) return;
        Plan.Entry e = lifted;
        lifted = null;
        putBack(e);
    }

    /** A lifted single back at its index, selected, saved; the ghost put away. */
    static void putBack(Plan.Entry e) {
        singlePress = null;
        PlannerPlacing.stopPlacing();
        List<Plan.Entry> es = new ArrayList<>(PlanView.entries);
        int at = Math.max(0, Math.min(liftedIndex, es.size()));
        es.add(at, e);
        PlanView.setEntries(es);
        PlanView.selected = at;
        PlanView.saveEntries();
    }

    /**
     * Shift / Ctrl + wheel on a planned single (Edit): raised / lowered like a segment's hand step, a notch gathered
     * and rate-limited by the same wheel, one undo step per gesture.
     */
    static void singleWheel(int index, double delta) {
        PlanView.selected = index;
        long now = System.currentTimeMillis();
        String target = "single|" + index;
        if (!target.equals(stepTarget)) {
            wheel.reset();
            stepTarget = target;
        }
        boolean fresh = wheel.newGesture(now);
        int d = wheel.feed(delta, now);
        if (d == 0) return;
        if (fresh) checkpoint(true);
        PlanView.move(0, d, 0, false);
    }
}
