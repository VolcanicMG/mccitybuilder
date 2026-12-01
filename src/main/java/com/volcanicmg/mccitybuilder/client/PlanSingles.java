package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import static com.volcanicmg.mccitybuilder.client.PlanView.*;
import static com.volcanicmg.mccitybuilder.client.PlanRender.*;
import static com.volcanicmg.mccitybuilder.client.PlanCommit.*;
import static com.volcanicmg.mccitybuilder.client.PlanLines.*;
import static com.volcanicmg.mccitybuilder.client.PlanBatches.*;

/**
 * Plan mode's single pieces and the selected entry: adding, moving, rotating, levelling and deleting, and the sending guards.
 */
final class PlanSingles {
    private PlanSingles() {
    }

    /** @return true when a single piece mustn't be sent: it clashes with a piece, overlaps an existing building or another planned entry */
    static boolean singleBlocked(int i) {
        Plan.Entry e = entries.get(i);
        return e.single() && (singleBad.contains(e) || i < conflicts.size() && (conflicts.get(i) == Plan.Conflict.OVERLAP_BUILDING || conflicts.get(i) == Plan.Conflict.OVERLAP_PLAN));
    }

    /** Adds a single piece (the Single piece tool) to the plan, one undo step; the tool stays picked. */
    static void addSingle(Blueprints.Hut bp, BlockPos at, RotationMirror rot) {
        addSingle(bp, at, rot, true);
    }

    /** @param undoStep false for a single moved by a drag (its lift was the undo step) */
    static void addSingle(Blueprints.Hut bp, BlockPos at, RotationMirror rot, boolean undoStep) {
        if (undoStep) LineUndo.checkpoint(true);
        int[] r = boundsOf(bp.blueprint());
        entries.add(new Plan.Entry(null, bp.pack(), bp.path(), 0, at.getX(), at.getY(), at.getZ(), rot.ordinal(),
                at.getX() + r[0], at.getY() + r[1], at.getZ() + r[2], at.getX() + r[3], at.getY() + r[4], at.getZ() + r[5], true));
        dirty = true;
        // Its clash with the pieces is worked out with theirs.
        linesDirty = true;
        save();
    }

    /** @return the single pieces' footprints {x0, z0, x1, z1, ground block y} (anchor minus its ground offset less one), for the ghost's snap */
    static List<int[]> singleBoxes() {
        List<int[]> out = new ArrayList<>();
        for (Plan.Entry e : entries)
            if (e.single()) {
                Integer o = PieceCatalogGrids.groundOffset(e.pack(), e.path());
                out.add(new int[]{e.minX(), e.minZ(), e.maxX(), e.maxZ(), e.y() - ((o != null ? o : 1) - 1)});
            }
        return out;
    }

    /** @return the blueprint's footprint offsets from its anchor, inclusive (the blueprint as currently rotated) */
    static int[] boundsOf(Blueprint bp) {
        BlockPos o = bp.getPrimaryBlockOffset();
        return new int[]{-o.getX(), -o.getY(), -o.getZ(), bp.getSizeX() - 1 - o.getX(), bp.getSizeY() - 1 - o.getY(), bp.getSizeZ() - 1 - o.getZ()};
    }

    // ---- editing the selected entry ----

    static boolean hasSelection() {
        return selected >= 0 && selected < entries.size() && (on || singleSelected());
    }

    /** @return true when a planned single piece is selected with the road / wall tool's Edit on (it edits like a plan entry) */
    static boolean singleSelected() {
        return selected >= 0 && selected < entries.size() && entries.get(selected).single() && LineView.active() && LineEdit.edit;
    }

    /** @return the planned single piece whose footprint holds the block's column (the smallest), or -1 */
    static int singleAt(BlockPos pos) {
        int best = -1;
        long area = Long.MAX_VALUE;
        for (int i = 0; i < entries.size(); i++) {
            Plan.Entry e = entries.get(i);
            if (!e.single() || pos.getX() < e.minX() || pos.getX() > e.maxX() || pos.getZ() < e.minZ() || pos.getZ() > e.maxZ()) continue;
            long a = (long) (e.maxX() - e.minX() + 1) * (e.maxZ() - e.minZ() + 1);
            if (a < area) {
                area = a;
                best = i;
            }
        }
        return best;
    }

    /**
     * @return true (and says so) when the selected entry is a single piece on its way to the server: like a built
     * segment it can't change; otherwise a single's edit becomes one undo step first
     */
    private static boolean singleRefused() {
        Plan.Entry e = entries.get(selected);
        if (!e.single()) return false;
        if (entryQueue.pending(e)) {
            LineView.flash = "mccitybuilder.edit.single_sending";
            LineView.flashUntil = System.currentTimeMillis() + 2000;
            return true;
        }
        LineUndo.checkpoint(true);
        return false;
    }

    /** @return true (and says so) when the selected entry is a single on its way to the server; no undo step */
    private static boolean sendingRefused() {
        Plan.Entry e = entries.get(selected);
        if (!e.single() || !entryQueue.pending(e)) return false;
        LineView.flash = "mccitybuilder.edit.single_sending";
        LineView.flashUntil = System.currentTimeMillis() + 2000;
        return true;
    }

    /** @return true when the entry is on its way to the server (a single piece then can't be edited) */
    static boolean sending(Plan.Entry e) {
        return entryQueue.pending(e);
    }

    static void move(int dx, int dy, int dz) {
        move(dx, dy, dz, true);
    }

    /** @param undoStep false when the caller made the undo step (a wheel gesture) */
    static void move(int dx, int dy, int dz, boolean undoStep) {
        if (!hasSelection() || (undoStep ? singleRefused() : sendingRefused())) return;
        entries.set(selected, entries.get(selected).moved(dx, dy, dz));
        // A single's clash with the pieces is worked out again with theirs.
        linesDirty = true;
        save();
    }

    static void rotate(boolean mirror) {
        if (!hasSelection() || singleRefused()) return;
        Plan.Entry e = entries.get(selected);
        RotationMirror rm = RotationMirror.values()[e.rot()];
        rm = mirror ? rm.mirrorate() : rm.rotate(Rotation.CLOCKWISE_90);
        // The box follows once the newly rotated bounds are known (refresh); until then the old box stays.
        entries.set(selected, e.with(e.path(), e.level(), rm.ordinal(), e.box()));
        linesDirty = true;
        save();
    }

    /** Huts: level up / down within the style pack's files. */
    static void level(int d) {
        if (!hasSelection() || !entries.get(selected).isHut()) return;
        Plan.Entry e = entries.get(selected);
        // The entry's own design: an alternative can have a different number of levels.
        int max = Math.max(e.level(), Blueprints.maxLevel(e.pack(), e.path())), lv = Math.max(1, Math.min(max, e.level() + d));
        String path = HutCatalog.levelPath(e.path(), lv);
        if (path == null || lv == e.level()) return;
        entries.set(selected, e.with(path, lv, e.rot(), e.box()));
        save();
    }

    static void delete() {
        if (!hasSelection() || singleRefused()) return;
        entries.remove(selected);
        selected = -1;
        linesDirty = true;
        save();
    }

    static void clear() {
        LineUndo.checkpoint(true);
        entries.clear();
        selected = -1;
        // Built segments and ones on their way to the server stay: Clear only drops what is still a plan.
        lines.removeIf(l -> !locked(l));
        selectedLine = -1;
        LineView.endChain();
        linesDirty = true;
        save();
    }

    /** @return the index of the smallest planned box containing the block, or -1 */
    static int entryAt(BlockPos pos) {
        List<int[]> boxes = new ArrayList<>();
        for (Plan.Entry e : entries) boxes.add(e.box());
        return com.volcanicmg.mccitybuilder.planner.ColonyGeometry.smallestContaining(boxes, pos.getX(), pos.getY(), pos.getZ());
    }
}
