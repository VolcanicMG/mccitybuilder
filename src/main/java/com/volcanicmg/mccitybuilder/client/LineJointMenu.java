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
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineOptions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineEdit.*;

/**
 * Joint types in edit mode: cycling and setting the selected joint's type, the joint menu with its previewed options.
 */
final class LineJointMenu {
    private LineJointMenu() {
    }

    // The joint default for new joints (Plan.J_*), set in the panel.
    static int jointDefault = Plan.J_AUTO;
    /** C / the joint picker: the selected joint's type, or the default for new joints. */
    static void cycleJoint(int d) {
        if (selectedJoint == null) {
            if (!edit) jointDefault = Math.floorMod(jointDefault + d, Plan.J_TYPES);
            return;
        }
        long k = Plan.cell(selectedJoint[0], selectedJoint[1]);
        setJointType(Math.floorMod(Plan.jointType(PlanView.jointTypes.get(k)) + d, Plan.J_TYPES));
    }

    /** A trial of a joint type at the selected joint: the types, the lines re-fitted (flipped where that aligns better), the blocks a fixed run would lack (0 = fits), the least run match there, and how many walls flip. */
    record Trial(java.util.Map<Long, Integer> types, List<Plan.Line> lines, int lacks, double match, int flips) {
    }

    /**
     * Tries the type with every flip combination of the unlocked walls at the joint (a corner piece's ledge sits on
     * one side: a wall facing the other way meets it stepped): the one that fits, then matches best, then flips fewest.
     */
    static Trial trial(int t) {
        List<Integer> at = linesAt(selectedJoint);
        List<Integer> flippable = new ArrayList<>();
        for (int i : at) if (!PlanView.locked(PlanView.lines.get(i))) flippable.add(i);
        Trial best = null;
        for (int mask = 0; mask < 1 << Math.min(3, flippable.size()); mask++) {
            List<Plan.Line> ls = new ArrayList<>(PlanView.lines);
            for (int b = 0; b < flippable.size() && b < 3; b++)
                if ((mask >> b & 1) == 1) ls.set(flippable.get(b), ls.get(flippable.get(b)).withFlip(!ls.get(flippable.get(b)).flip()));
            Trial tr = trial(t, ls, at, Integer.bitCount(mask));
            if (best == null || tr.lacks() == 0 && best.lacks() > 0 || (tr.lacks() == 0) == (best.lacks() == 0)
                    && (tr.match() > best.match() + 1e-9 || Math.abs(tr.match() - best.match()) < 1e-9 && tr.flips() < best.flips())) best = tr;
        }
        PieceCatalog.layout(PlanView.lines, PlanView.jointTypes);
        return best;
    }

    static Trial trial(int t, List<Plan.Line> base, List<Integer> at, int flips) {
        long k = Plan.cell(selectedJoint[0], selectedJoint[1]);
        java.util.Map<Long, Integer> trial = Plan.withJoint(PlanView.jointTypes, k, t);
        // A type that costs a run a straight: runs with a free end grow to fit; a run fixed at both ends refuses it.
        PieceCatalog.Layout lay = PieceCatalog.layout(base, trial);
        List<Plan.Line> ls = Plan.refitFree(base, at, lay.offs(), lensAll(), PlanView::locked, 12);
        PieceCatalog.Layout lay2 = PieceCatalog.layout(ls, trial);
        double match = PieceCatalog.jointMatch.getOrDefault(k, t == Plan.J_NONE ? 1.0 : 0.0);
        int short2 = 0;
        for (int i : at) {
            int before = straights(PlanView.linePieces, i), after = straights(lay2.lines(), i);
            int avail = Plan.cells(ls.get(i)) - lay2.offs().get(i)[0] - lay2.offs().get(i)[1];
            if (after < before) short2 = Math.max(short2, Math.max(1, before * minRun(i) - avail));
        }
        return new Trial(trial, ls, short2, match, flips);
    }

    /** @return true when the selected joint took type {@code t}; refused (a flash) when a run fixed at both ends would lose a straight */
    static boolean setJointType(int t) {
        if (selectedJoint == null) return false;
        Trial tr = trial(t);
        if (tr.lacks() > 0) {
            flash = "mccitybuilder.edit.joint_no_fit." + t;
            flashArg = tr.lacks();
            flashUntil = System.currentTimeMillis() + 2500;
            return false;
        }
        checkpoint();
        PlanView.jointTypes.clear();
        PlanView.jointTypes.putAll(tr.types());
        // The walls at the joint keep the sides this fit was chosen with: the player's now, so a loop closed later can't turn them.
        List<Plan.Line> ls = new ArrayList<>(tr.lines());
        for (int i : linesAt(selectedJoint)) if (i < ls.size() && !PlanView.locked(ls.get(i))) ls.set(i, ls.get(i).withFlip(ls.get(i).flip()));
        PlanView.setLines(ls);
        return true;
    }

    static List<Integer> linesAt(int[] c) {
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size(); i++)
            for (int[] e : PlanView.lines.get(i).ends()) if (e[0] == c[0] && e[1] == c[1]) at.add(i);
        return at;
    }

    // ---- the joint menu (a click on a joint node) ----

    /** @return the planned joint piece standing on cell c (its orientation is the one to turn or mirror), or null */
    static PieceCatalog.Placed jointPieceAt(int[] c) {
        for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++)
            for (PieceCatalog.Placed p : PlanView.linePieces.get(i)) {
                int[] b = p.box();
                if (p.joint() && c[0] >= b[0] && c[0] <= b[2] && c[1] >= b[1] && c[1] <= b[3]) return p;
            }
        return null;
    }

    /**
     * The joint menu's Turn / Mirror: the selected joint's piece a quarter turn on, or mirrored, from how it stands now;
     * kept for this joint only (saved with the plan; choosing a type in the menu goes back to automatic).
     *
     * @return null when done, else the message key saying why not: no joint piece stands there (a butt joint, or still
     * loading), or a segment there is built or on its way (its joint stays as it was sent)
     */
    static String orientSelectedJoint(boolean mirror) {
        if (selectedJoint == null) return "mccitybuilder.edit.joint_orient_none";
        for (int i : linesAt(selectedJoint)) if (PlanView.locked(PlanView.lines.get(i))) return "mccitybuilder.edit.joint_orient_built";
        PieceCatalog.Placed p = jointPieceAt(selectedJoint);
        if (p == null) return "mccitybuilder.edit.joint_orient_none";
        int o = com.volcanicmg.mccitybuilder.planner.PieceLayout.normOrient(p.turns());
        checkpoint();
        // An auto L keeps the piece it shows now (the turn belongs to that blueprint; auto would read it as the outer corner).
        long cell = Plan.cell(selectedJoint[0], selectedJoint[1]);
        if (Plan.jointType(PlanView.jointTypes.get(cell)) == Plan.J_AUTO && (p.role() == PieceSets.Role.CORNER || p.role() == PieceSets.Role.INNER))
            PlanView.jointTypes.put(cell, p.role() == PieceSets.Role.INNER ? Plan.J_INNER : Plan.J_CORNER);
        PlanView.setJointOrient(selectedJoint[0], selectedJoint[1], mirror ? o ^ com.volcanicmg.mccitybuilder.planner.PieceLayout.MIRROR : com.volcanicmg.mccitybuilder.planner.PieceLayout.orient(o, 1));
        return null;
    }

    /** One option of the joint menu: the type, the piece it would use (null for none), the blocks a fixed run would lack (0 fits), the run match (1 = continuous) and the walls that flip for it. */
    record JointOption(int type, PieceSets.Piece piece, int lacks, double match, int flips) {
    }

    static boolean jointMenu;
    static List<JointOption> jointOptions = List.of();
    // The type previewed in the world while an option is hovered (-1: none): a rendering override, never written to the plan.
    static int menuPreview = -1;

    /** @return the joint types to lay out with for drawing: the plan's, with the menu's hovered type at the selected joint */
    static java.util.Map<Long, Integer> previewTypes() {
        if (!jointMenu || selectedJoint == null || menuPreview < 0) return PlanView.jointTypes;
        return Plan.withJoint(PlanView.jointTypes, Plan.cell(selectedJoint[0], selectedJoint[1]), menuPreview);
    }

    /**
     * Opens the menu for the selected joint: the types that mean something for its shape ({@link Plan#menuTypes}: a
     * free end: auto, end cap, tower, none; an L: auto, corner, inner corner, tower, none; a T: auto, T, tower, none; a
     * cross: auto, cross, tower, none; straight on: auto, tower, none), only those the family has a piece for, each
     * with its piece and whether it fits.
     */
    static void openJointMenu() {
        if (selectedJoint == null) return;
        List<Integer> at = linesAt(selectedJoint);
        if (at.isEmpty()) return;
        Plan.Line l = PlanView.lines.get(at.get(0));
        var f = PieceCatalog.familyOf(l.pack(), l.family());
        int degree = at.size();
        boolean collinear = degree == 2 && Plan.collinearAt(PlanView.lines, at.get(0), at.get(1));
        List<Integer> types = Plan.menuTypes(degree, collinear);
        // Auto's piece for an L follows the walls' outside (inner corner when they face out into the bend).
        List<Plan.Line> ls = new ArrayList<>();
        List<Integer> outs = new ArrayList<>();
        for (int i : at) {
            Plan.Line a = PlanView.lines.get(i);
            int d = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(new int[]{a.x0(), a.z0()}, new int[]{a.x1(), a.z1()});
            ls.add(a);
            outs.add(a.x0() == selectedJoint[0] && a.z0() == selectedJoint[1] ? d : (d + 2) % 4);
        }
        boolean concave = ls.stream().noneMatch(Plan.Line::built) && Plan.jointOrient(PlanView.jointTypes.get(Plan.cell(selectedJoint[0], selectedJoint[1]))) < 0
                && com.volcanicmg.mccitybuilder.planner.PieceLayout.concave(ls, outs);
        List<JointOption> out = new ArrayList<>();
        for (int t : types) {
            PieceSets.Piece piece = null;
            for (PieceSets.Role r : com.volcanicmg.mccitybuilder.planner.PieceLayout.jointRoles(t, degree, collinear, l.towers(), concave)) {
                var gs = f == null ? List.<PieceSets.Group>of() : PieceCatalog.groups(l.pack(), f, r);
                if (!gs.isEmpty()) {
                    piece = gs.get(0).pickAs(PieceCatalog.primary(l, 0), l.level(), 0);
                    break;
                }
            }
            // A T offers the cross only when the family has a cross piece (not the tower standing in for it).
            if (t == Plan.J_CROSS && degree == 3 && (f == null || PieceCatalog.groups(l.pack(), f, PieceSets.Role.CROSS).isEmpty())) continue;
            // A chosen role the family lacks is a stand-in for another option: skip it (auto and none always count).
            if (piece == null && t != Plan.J_AUTO && t != Plan.J_NONE) continue;
            final PieceSets.Piece pc = piece;
            if (t != Plan.J_AUTO && t != Plan.J_NONE && pc != null && out.stream().anyMatch(o -> o.piece() != null && o.piece().path().equals(pc.path()) && o.type() != Plan.J_AUTO)) continue;
            Trial tr = trial(t);
            out.add(new JointOption(t, piece, tr.lacks(), tr.match(), tr.flips()));
        }
        jointOptions = out;
        jointMenu = true;
        menuPreview = -1;
    }

    /** @return true when the selected node is a wall's free end (one segment end there), not a joint */
    static boolean selectedIsEnd() {
        return selectedJoint != null && linesAt(selectedJoint).size() == 1;
    }

    /** Shows the joint with type {@code t} in the world while an option is hovered (-1: its own type); drawing only. */
    static void previewJoint(int t) {
        if (!jointMenu || selectedJoint == null || t == menuPreview) return;
        menuPreview = t;
        PlanView.relayout();
    }

    /** Closes the menu (the world shows the plan's own types again). Safe to call any time: entry, exit, a commit. */
    static void closeJointMenu(boolean applied) {
        if (jointMenu && menuPreview >= 0) PlanView.relayout();
        jointMenu = false;
        menuPreview = -1;
        jointOptions = List.of();
        PlannerScreen.menuAt = null;
    }

    /** An option clicked: the joint takes the type (refused with a flash when a run can't fit); the menu closes. */
    static void pickJoint(int t) {
        closeJointMenu(false);
        setJointType(t);
    }

    static int straights(List<List<PieceCatalog.Placed>> ps, int i) {
        int n = 0;
        if (i < ps.size()) for (PieceCatalog.Placed p : ps.get(i)) if (p.role() == PieceSets.Role.STRAIGHT || p.role() == PieceSets.Role.GATE) n++;
        return n;
    }

    static int minRun(int i) {
        int m = Integer.MAX_VALUE;
        for (int l : PieceCatalog.runLengths(PlanView.lines.get(i))) m = Math.min(m, l);
        return m == Integer.MAX_VALUE ? 1 : m;
    }
}
