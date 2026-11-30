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
        if (!active() || start != null || dragging() || lifted != null || RouteView.on || hoverLine < 0 || hoverLine >= PlanView.lines.size()) return false;
        Plan.Line l = PlanView.lines.get(hoverLine);
        long now = System.currentTimeMillis();
        if (PlanView.locked(l)) {
            flash = "mccitybuilder.line.step_built";
            flashUntil = now + 1500;
            return true;
        }
        PieceCatalog.Placed p = hoverPiece;
        // Another segment or piece under the cursor: nothing gathered or merged carries over.
        String target = hoverLine + (whole ? "|whole" : "|" + (p == null ? "-" : Plan.pieceKey(l, p.box()[0], p.box()[1])));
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
        PlanView.holdSave(600);
        stepLine = hoverLine;
        stepWhole = whole;
        stepUntil = now + 1800;
        if (p != null) stepKey = Plan.pieceKey(l, p.box()[0], p.box()[1]);
        if (whole) PlanView.replaceLine(l, l.withHeight(l.height(), com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(l.dy(), d, 0), l.base()));
        else {
            java.util.Map<String, Integer> m = new java.util.HashMap<>(PlanView.pieceDy);
            int next = com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(m.getOrDefault(stepKey, 0), d, 0);
            if (next == 0) m.remove(stepKey);
            else m.put(stepKey, next);
            PlanView.setPieceDy(m);
        }
        return true;
    }

    /** @return "Y 72 (+3)" for the segment or piece just stepped (its level now, the step), or null once it fades */
    static String stepText() {
        if (System.currentTimeMillis() > stepUntil || stepLine < 0 || stepLine >= PlanView.lines.size() || stepLine >= PlanView.linePieces.size()) return null;
        int level = Integer.MIN_VALUE;
        // The piece stepped (Ctrl), else the segment's flat level or its first straight.
        for (PieceCatalog.Placed q : PlanView.linePieces.get(stepLine)) {
            if (q.joint()) continue;
            if (!stepWhole && Plan.pieceKey(PlanView.lines.get(stepLine), q.box()[0], q.box()[1]).equals(stepKey)) level = q.level();
            else if (stepWhole && level == Integer.MIN_VALUE) level = q.level();
        }
        if (stepWhole && stepLine < PlanView.lineHeights.size() && PlanView.lineHeights.get(stepLine)[0] != Integer.MIN_VALUE) level = PlanView.lineHeights.get(stepLine)[0];
        int by = stepWhole ? PlanView.lines.get(stepLine).dy() : PlanView.pieceDy.getOrDefault(stepKey, 0);
        if (level == Integer.MIN_VALUE) return null;
        return net.minecraft.network.chat.Component.translatable("mccitybuilder.line.height.y", level, (by >= 0 ? "+" : "") + by).getString();
    }
}
