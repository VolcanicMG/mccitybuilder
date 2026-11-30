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
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;
import static com.volcanicmg.mccitybuilder.client.LineEdit.*;

/**
 * World rendering of the line tool: the live pieces' outlines, the snap target, edit-mode handles and the segment outline.
 */
final class LineRender {
    private LineRender() {
    }

    /** The live pieces' outlines (green, red where they conflict), the uncovered gap (amber), the chain start (white). */
    static void renderWorld(PoseStack pose, VertexConsumer lines) {
        if (!active()) return;
        if (edit) {
            renderEdit(pose, lines);
            return;
        }
        PlanView.outline(pose, lines, live, liveBad, false);
        if (RouteView.on) {
            RouteView.renderWorld(pose, lines);
            PlanView.floating(pose, lines, live);
            return;
        }
        if (liveGap != null) PlanView.gap(pose, lines, liveGap, live.isEmpty() ? groundY(liveGap[0], liveGap[1]) : PlanView.gapY(live, liveGap));
        if (liveSteep != null) PlanView.gap(pose, lines, liveSteep, liveSteep[4]);
        // The cursor's placement box: where a click starts (on the snapped cell when snapped).
        int[] c = start != null ? start : hover;
        drawnBox = c == null ? null : c.clone();
        if (c != null) {
            int y = groundY(c[0], c[1]);
            LevelRenderer.renderLineBox(pose, lines, c[0], y, c[1], c[0] + 1, y + 0.4, c[1] + 1, 1f, 1f, 1f, 1f);
        }
        // Drawing with a snap on: the same white box sits on the snapped cell (where the click will end the segment), not left to the live outline alone.
        // (A chain corner whose last segment grows: the click lands one growth further, as aim() and drop() move it.)
        drawnEndBox = start != null && end != null && snap != null && !(end[0] == start[0] && end[1] == start[1])
                ? grow != null && connect == null ? new int[]{end[0] + grow[0], end[1] + grow[1]} : end.clone() : null;
        if (drawnEndBox != null) {
            int y = groundY(drawnEndBox[0], drawnEndBox[1]);
            LevelRenderer.renderLineBox(pose, lines, drawnEndBox[0], y, drawnEndBox[1], drawnEndBox[0] + 1, y + 0.4, drawnEndBox[1] + 1, 1f, 1f, 1f, 1f);
        }
        // An open end the cursor is nearing: faint, so it's clear where to aim for a connect.
        if (connectHint != null && start != null) {
            int y = groundY(connectHint[0], connectHint[1]);
            LevelRenderer.renderLineBox(pose, lines, connectHint[0] + 0.1, y, connectHint[1] + 0.1, connectHint[0] + 0.9, y + 1, connectHint[1] + 0.9, 0.3f, 0.9f, 1f, 0.45f);
        }
        if (guide != null) segment(pose, lines, guide[0] + 0.5f, guide[1] + 0.5f, guide[2] + 0.5f, guide[3] + 0.5f, groundY(guide[0], guide[1]) + 1, 0.6f);
        renderSnap(pose, lines);
        EndMarkers.render(pose, lines);
        PlanView.floating(pose, lines, live);
    }

    /**
     * What the cursor snaps to (cyan): a marker on the snapped cell and a thin line from the cursor to it; the target
     * outlined: the joint piece there (joint / tower / a moved end), the segment a T splits, and seam ticks along the run
     * for a length snapped to whole pieces.
     */
    static void renderSnap(PoseStack pose, VertexConsumer lines) {
        // Intersections the drop will make: their cells.
        for (int[] x : liveCross) {
            int y = groundY(x[0], x[1]);
            LevelRenderer.renderLineBox(pose, lines, x[0] - 0.4, y, x[1] - 0.4, x[0] + 1.4, y + 1.2, x[1] + 1.4, 0.3f, 0.9f, 1f, 1f);
        }
        int[] c = start == null ? hover : end;
        if (snap == null || c == null) return;
        // A T's open side (a segment drawn out of it makes a cross): a short cyan line that way.
        java.util.Set<Integer> arms = Plan.arms(PlanView.lines, c);
        if (arms.size() == 3)
            for (int d = 0; d < 4; d++)
                if (!arms.contains(d)) {
                    int[] v = {d == 0 ? 1 : d == 2 ? -1 : 0, d == 1 ? 1 : d == 3 ? -1 : 0};
                    float gy = groundY(c[0], c[1]) + 1.2f, cx0 = c[0] + 0.5f, cz0 = c[1] + 0.5f;
                    segment(pose, lines, cx0, cz0, cx0 + v[0] * 4, cz0 + v[1] * 4, gy, 1f);
                    segment(pose, lines, cx0 + v[0] * 4, cz0 + v[1] * 4, cx0 + v[0] * 3 + v[1] * 0.6f, cz0 + v[1] * 3 + v[0] * 0.6f, gy, 1f);
                    segment(pose, lines, cx0 + v[0] * 4, cz0 + v[1] * 4, cx0 + v[0] * 3 - v[1] * 0.6f, cz0 + v[1] * 3 - v[0] * 0.6f, gy, 1f);
                }
        // The snap shows as its result (the live ghost snapped into place), not as a marker of its own.
        switch (snap) {
            case "joint", "end", "tower", "join_moved" -> {
                List<PieceCatalog.Placed> js = new ArrayList<>();
                for (List<PieceCatalog.Placed> ps : PlanView.linePieces) for (PieceCatalog.Placed p : ps) if (p.joint() && covers(p.box(), c)) js.add(p);
                for (PieceCatalog.Placed p : live) if (p.joint() && covers(p.box(), c) && !js.contains(p)) js.add(p);
                List<Boolean> no = new ArrayList<>(java.util.Collections.nCopies(js.size(), false));
                PlanView.outline(pose, lines, js, no, false, 0.3f, 0.9f, 1f, 1f);
            }
            case "tee", "tee_end", "piece" -> {
                for (Plan.Line l : PlanView.lines)
                    if (onLine(l, c) && !(l.x0() == l.x1() && l.z0() == l.z1()))
                        segment(pose, lines, l.x0() + 0.5f, l.z0() + 0.5f, l.x1() + 0.5f, l.z1() + 0.5f, groundY(l.x0(), l.z0()) + 1.5f, 1f);
            }
            case "pieces" -> {
                // A tick at every seam of the live run's pieces.
                for (PieceCatalog.Placed p : live) {
                    if (p.joint()) continue;
                    int[] b = p.box();
                    int ty = p.anchor().getY();
                    for (int[] k : new int[][]{{b[0], b[1]}, {b[2] + 1, b[3] + 1}})
                        LevelRenderer.renderLineBox(pose, lines, k[0] - 0.05, ty, k[1] - 0.05, k[0] + 0.05, ty + 2.5, k[1] + 0.05, 0.3f, 0.9f, 1f, 1f);
                }
            }
            default -> {
            }
        }
    }

    /** A thin cyan line on the ground from (x0, z0) to (x1, z1) at height y. */
    static void segment(PoseStack pose, VertexConsumer lines, float x0, float z0, float x1, float z1, float y, float alpha) {
        var m = pose.last();
        float dx = x1 - x0, dz = z1 - z0, n = (float) Math.max(1e-4, Math.sqrt(dx * dx + dz * dz));
        lines.addVertex(m, x0, y, z0).setColor(0.3f, 0.9f, 1f, alpha).setNormal(m, dx / n, 0, dz / n);
        lines.addVertex(m, x1, y, z1).setColor(0.3f, 0.9f, 1f, alpha).setNormal(m, dx / n, 0, dz / n);
    }

    /** Edit mode: the hovered / selected joint, the selected segment's end handles, and a drag's outcome (cyan). */
    static void renderEdit(PoseStack pose, VertexConsumer lines) {
        for (int[] j : new int[][]{hoverJoint, selectedJoint}) {
            if (j == null) continue;
            boolean sel = j == selectedJoint;
            int y = groundY(j[0], j[1]);
            LevelRenderer.renderLineBox(pose, lines, j[0] - 0.2, y, j[1] - 0.2, j[0] + 1.2, y + 2.5, j[1] + 1.2, sel ? 1f : 0.3f, sel ? 1f : 0.9f, 1f, 1f);
        }
        Plan.Line s = PlanView.selectedLine();
        if (s != null)
            for (int[] e : s.ends()) {
                int y = groundY(e[0], e[1]);
                LevelRenderer.renderLineBox(pose, lines, e[0] + 0.1, y, e[1] + 0.1, e[0] + 0.9, y + 1.5, e[1] + 0.9, 0.3f, 0.9f, 1f, 1f);
            }
        if (dragPreview != null)
            for (Plan.Line l : dragPreview) {
                int y = groundY(l.x0(), l.z0()) + 1;
                LevelRenderer.renderLineBox(pose, lines, Math.min(l.x0(), l.x1()), y, Math.min(l.z0(), l.z1()), Math.max(l.x0(), l.x1()) + 1, y + 0.3,
                        Math.max(l.z0(), l.z1()) + 1, 0.3f, 0.9f, 1f, 1f);
            }
    }
}
