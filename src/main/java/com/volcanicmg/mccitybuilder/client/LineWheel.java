package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanText;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;
import static com.volcanicmg.mccitybuilder.client.LineEdit.*;

/**
 * Shift / Ctrl + wheel stepping of a hovered planned segment or piece, and the "Y 72 (+3)" label it reads.
 */
final class LineWheel {
    private LineWheel() {
    }

    // Shift / Ctrl + wheel on a hovered planned segment: the pure accumulator, and what the "Y 72 (+3)" label under the cursor reads.
    static final com.volcanicmg.mccitybuilder.planner.ScrollStep wheel = new com.volcanicmg.mccitybuilder.planner.ScrollStep();
    static long stepUntil;
    static String stepKey = "", stepTarget = "";
    static boolean stepWhole;
    static int stepLine = -1;

    /**
     * Shift + wheel raises / lowers the hovered planned segment (its height offset, like PgUp / PgDn); Ctrl + wheel just
     * the hovered piece, one block per step (a notch has to gather, at most one step per 120 ms; at most 16 blocks from
     * its layout height). Steps within half a second are one undo step. Joints are not stepped: they stand level with
     * the pieces next to them (and rise to the highest), so raise those. Built segments never move.
     *
     * @param whole true for the whole segment (Shift), false for the hovered piece (Ctrl)
     * @return true when the wheel was used here (a segment is hovered, even if nothing moved yet), false to leave it to the camera
     */
    static boolean scrollStep(double delta, boolean whole) {
        if (!active() || dragging() || lifted != null || RouteView.on) return false;
        if (start != null) return draftStep(delta);
        if (hoverLine < 0 || hoverLine >= PlanView.lines.size()) return !edit && whole && PlanLines.selectedLine() == null && draftStep(delta);
        Plan.Line l = PlanView.lines.get(hoverLine);
        // A built segment can't move: over one too the wheel sets where the next one starts.
        if (!edit && whole && PlanLines.locked(l) && PlanLines.selectedLine() == null) return draftStep(delta);
        long now = System.currentTimeMillis();
        if (PlanLines.locked(l)) {
            flash = "mccitybuilder.line.step_built";
            flashUntil = now + 1500;
            return true;
        }
        PieceCatalog.Placed p = hoverPiece;
        // Another segment or piece under the cursor: nothing gathered or merged carries over.
        String target = hoverLine + (whole ? "|whole" : "|" + (p == null ? "-" : PlanText.pieceKey(l, p.box()[0], p.box()[1])));
        if (!target.equals(stepTarget)) {
            wheel.reset();
            stepTarget = target;
        }
        // A piece still loading: nothing to step yet, nothing to say.
        if (!whole && p == null) return true;
        boolean fresh = wheel.newGesture(now);
        int d = wheel.feed(delta, now);
        if (d == 0) return true;
        if (!whole && p.joint()) {
            flash = "mccitybuilder.line.step_joint";
            flashUntil = now + 2000;
            return true;
        }
        // A slope bridges the straights' levels: stepping it would open a step at one end.
        if (!whole && p.role() == com.volcanicmg.mccitybuilder.planner.PieceSets.Role.SLOPE) {
            flash = "mccitybuilder.line.step_slope";
            flashUntil = now + 2000;
            return true;
        }
        if (fresh) checkpoint();
        PlanLines.holdSave(600);
        draft = false;
        stepLine = hoverLine;
        stepWhole = whole;
        stepUntil = now + 1800;
        if (p != null) stepKey = PlanText.pieceKey(l, p.box()[0], p.box()[1]);
        if (whole) PlanLines.replaceLine(l, l.withHeight(l.height(), com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(l.dy(), d, 0), l.base()));
        else {
            java.util.Map<String, Integer> m = new java.util.HashMap<>(PlanView.pieceDy);
            int next = com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(m.getOrDefault(stepKey, 0), d, 0);
            if (next == 0) m.remove(stepKey);
            else m.put(stepKey, next);
            PlanLines.setPieceDy(m);
        }
        return true;
    }

    // The last step was the road / wall being drawn ({@link LineView#dy}), not a planned one.
    static boolean draft;

    /**
     * Shift / Ctrl + wheel while drawing, like a hut's ghost: the segment being drawn and the rest of its chain go up or down
     * (PgUp / PgDn's offset). Shift alone before the first click, with no planned segment hovered: where new chains start.
     */
    private static boolean draftStep(double delta) {
        long now = System.currentTimeMillis();
        if (!"draft".equals(stepTarget)) {
            wheel.reset();
            stepTarget = "draft";
        }
        int d = wheel.feed(delta, now);
        if (d == 0) return true;
        raiseTo(com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(dy, d, 0));
        draft = true;
        stepUntil = now + 1800;
        return true;
    }

    /** @return the label of a draft step: the drawn segment's level and the offset */
    private static String draftText() {
        int level = Integer.MIN_VALUE;
        for (PieceCatalog.Placed p : live) if (!p.joint() && level == Integer.MIN_VALUE) level = p.level();
        String by = (dy >= 0 ? "+" : "") + dy;
        return level == Integer.MIN_VALUE ? by : net.minecraft.network.chat.Component.translatable("mccitybuilder.line.height.y", level, by).getString();
    }

    /** @return "Y 72 (+3)" for the segment or piece just stepped (its level now, the step), or null once it fades */
    static String stepText() {
        // A raised start shows its level all the time: the ghost alone doesn't say how high it is.
        if (System.currentTimeMillis() > stepUntil) return active() && start == null && !edit && !RouteView.on && !probe && dy != 0 && hoverLine < 0 && !live.isEmpty() ? draftText() : null;
        if (draft) return draftText();
        if (start != null || stepLine < 0 || stepLine >= PlanView.lines.size() || stepLine >= PlanView.linePieces.size()) return null;
        int level = Integer.MIN_VALUE;
        // The piece stepped (Ctrl), else the segment's flat level or its first straight.
        for (PieceCatalog.Placed q : PlanView.linePieces.get(stepLine)) {
            if (q.joint()) continue;
            if (!stepWhole && PlanText.pieceKey(PlanView.lines.get(stepLine), q.box()[0], q.box()[1]).equals(stepKey)) level = q.level();
            else if (stepWhole && level == Integer.MIN_VALUE) level = q.level();
        }
        if (stepWhole && stepLine < PlanView.lineHeights.size() && PlanView.lineHeights.get(stepLine)[0] != Integer.MIN_VALUE) level = PlanView.lineHeights.get(stepLine)[0];
        int by = stepWhole ? PlanView.lines.get(stepLine).dy() : PlanView.pieceDy.getOrDefault(stepKey, 0);
        if (level == Integer.MIN_VALUE) return null;
        return net.minecraft.network.chat.Component.translatable("mccitybuilder.line.height.y", level, (by >= 0 ? "+" : "") + by).getString();
    }
}
