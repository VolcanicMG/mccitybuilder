package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import com.volcanicmg.mccitybuilder.planner.PlanRoute;
import com.volcanicmg.mccitybuilder.server.InstantBuild;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import static com.volcanicmg.mccitybuilder.client.PlanView.*;
import static com.volcanicmg.mccitybuilder.client.PlanSingles.*;
import static com.volcanicmg.mccitybuilder.client.PlanRender.*;
import static com.volcanicmg.mccitybuilder.client.PlanCommit.*;
import static com.volcanicmg.mccitybuilder.client.PlanBatches.*;

/**
 * Editing the drawn lines: adding, removing, splitting, joint settings, replacing, removing built segments, delayed saving, selection and picking.
 */
final class PlanLines {
    private PlanLines() {
    }

    static void linesChanged() {
        linesDirty = true;
    }

    /** @return how many of the pack's lines would be left without a family with only these family keys */
    static int linesLosing(String pack, java.util.Set<String> keysNow, java.util.Set<String> keysAfter) {
        int n = 0;
        for (Plan.Line l : lines)
            if (l.pack().equals(pack) && com.volcanicmg.mccitybuilder.planner.PieceSets.resolveFamily(l.family(), keysNow) != null
                    && com.volcanicmg.mccitybuilder.planner.PieceSets.resolveFamily(l.family(), keysAfter) == null) n++;
        return n;
    }

    static void addLine(Plan.Line l) {
        lines.add(l);
        save();
        linesDirty = true;
    }

    /** Removes a line (Delete in plan mode). Any chain being drawn ends, so its undo can't reach other lines. */
    static void removeLine(int i) {
        if (i < 0 || i >= lines.size()) return;
        lines.remove(i);
        if (selectedLine == i) selectedLine = -1;
        else if (selectedLine > i) selectedLine--;
        LineView.endChain();
        save();
        linesDirty = true;
    }

    /** Removes the line equal to {@code l} (the chain's undo). */
    static void removeLineValue(Plan.Line l) {
        int i = lines.lastIndexOf(l);
        if (i < 0) return;
        lines.remove(i);
        if (selectedLine == i) selectedLine = -1;
        else if (selectedLine > i) selectedLine--;
        save();
        linesDirty = true;
    }

    /** Branching: a chain started in the middle of a planned segment splits it there, so the start is a joint. */
    static void splitAt(int[] c) {
        int i = PlanRoute.split(lines, c, PlanLines::locked);
        if (i < 0) return;
        if (selectedLine > i) selectedLine++;
        save();
        linesDirty = true;
    }

    /**
     * Intersections: the dropped segment {@code l} and every unlocked segment it passes through are split at their
     * crossings ({@link PlanRoute#splitThrough}); the cross joints form there.
     *
     * @return the crossing cells split
     */
    static List<int[]> splitThrough(Plan.Line l) {
        List<int[]> cs = new ArrayList<>();
        for (int[] c : PlanRoute.crossings(lines, l, PlanLines::locked)) if (c[2] == 0) cs.add(c);
        if (cs.isEmpty()) return cs;
        PlanRoute.splitThrough(lines, l, PlanLines::locked);
        // Draw mode keeps no selection; indices moved.
        selectedLine = -1;
        save();
        linesDirty = true;
        return cs;
    }

    /** Lays the lines out again next frame (a joint type previewed, nothing saved). */
    static void relayout() {
        linesDirty = true;
    }

    /** Replaces the by-hand piece steps (a scroll step) and lays the plan out again. */
    static void setPieceDy(Map<String, Integer> m) {
        assignPieceDy(m);
        save();
    }

    /** Replaces them without saving (an undo: its setLines saves once, against the restored lines). */
    static void assignPieceDy(Map<String, Integer> m) {
        pieceDy = new HashMap<>(m);
        PieceCatalog.pieceDy = pieceDy;
        linesDirty = true;
    }


    /** Writes a held plan now (the planner closes, another colony loads). */
    static void flushSave() {
        holdSaveUntil = 0;
        if (savePending) save();
    }

    /** Holds the file write for {@code ms} (the in-memory plan is current at once); {@link #tick} writes it afterwards. */
    static void holdSave(long ms) {
        holdSaveUntil = System.currentTimeMillis() + ms;
    }

    /** Sets (AUTO clears) the joint type at a cell and saves. */
    static void setJointType(int x, int z, int type) {
        if (type == Plan.J_AUTO) jointTypes.remove(Plan.cell(x, z));
        else jointTypes.put(Plan.cell(x, z), type);
        save();
        linesDirty = true;
    }

    /** Sets (-1 clears) the joint piece orientation chosen at a cell, keeping its type, and saves. */
    static void setJointOrient(int x, int z, int orient) {
        jointTypes = new HashMap<>(Plan.withOrient(jointTypes, Plan.cell(x, z), orient));
        save();
        linesDirty = true;
    }

    /** Replaces the whole set of lines (an edit-mode move) and saves. */
    /** Replaces the hut / decoration entries (an undo of a clear); the caller saves. */
    static void setEntries(List<Plan.Entry> es) {
        entries = new ArrayList<>(es);
        selected = -1;
        dirty = true;
        linesDirty = true;
    }

    /** Saves the entries after an edit that went through {@link #setEntries} (a single's drag), its clashes worked out again. */
    static void saveEntries() {
        linesDirty = true;
        save();
    }

    /** @return how many entries the server has built so far (a mark for {@link #builtSince}) */
    static int builtMark() {
        return builtEntries.size();
    }

    /** @return true for an entry the server built after the mark (never planned again by an undo) */
    static boolean builtSince(Plan.Entry e, int mark) {
        return builtEntries.subList(Math.min(mark, builtEntries.size()), builtEntries.size()).contains(e);
    }

    static void setLines(List<Plan.Line> ls) {
        lines = new ArrayList<>(ls);
        save();
        linesDirty = true;
    }

    /** Replaces a planned segment by value (a chain's shared level moving with it). */
    static void replaceLine(Plan.Line old, Plan.Line nu) {
        int i = lines.lastIndexOf(old);
        if (i < 0) return;
        lines.set(i, nu);
        save();
        linesDirty = true;
    }

    /**
     * Takes a built segment's pieces down through the server part: creative deletes the blocks that still match the
     * blueprints at once, survival orders a builder to remove them. @return false without the server part or pieces
     */
    static boolean sendRemoval(Plan.Line l) {
        List<Plan.BuiltPiece> ps = builtPieces.get(PlanBuilt.lineKey(l.x0(), l.z0(), l.x1(), l.z1()));
        if (!Planner.serverInstant() || ps == null || ps.isEmpty()) return false;
        ps = keepSharedJoints(l, ps);
        List<InstantBuild.Piece> batch = new ArrayList<>();
        // Newest first (the reverse of the order they were built): a newer piece over an older one goes before it.
        for (Plan.BuiltPiece b : ps.reversed()) {
            batch.add(new InstantBuild.Piece(b.path(), new BlockPos(b.ax(), b.ay(), b.az()), PieceCatalog.rotation(b.turns()).ordinal()));
            if (batch.size() == InstantBuild.MAX_BATCH) {
                removalLine.put(nextBatchId, l);
                queue.add(new InstantBuild.PieceBatch(nextBatchId++, l.pack(), Planner.creative() ? InstantBuild.DECO_DELETE : InstantBuild.DECO_REMOVE_ORDER, batch));
                batch = new ArrayList<>();
            }
        }
        if (!batch.isEmpty()) {
            removalLine.put(nextBatchId, l);
            queue.add(new InstantBuild.PieceBatch(nextBatchId++, l.pack(), Planner.creative() ? InstantBuild.DECO_DELETE : InstantBuild.DECO_REMOVE_ORDER, batch));
        }
        return true;
    }

    /**
     * Takes these pieces (matched by blueprint, anchor and turns) out of the built records; a built segment left with
     * none leaves the plan (its cells are the new pieces' now). @return the pieces taken, by record key
     */
    static Map<String, List<Plan.BuiltPiece>> dropBuilt(List<PieceCatalog.Placed> gone, List<Plan.Line> dropped) {
        Map<String, List<Plan.BuiltPiece>> taken = new HashMap<>();
        // New lists: undo snapshots share the old ones.
        for (var en : builtPieces.entrySet()) {
            List<Plan.BuiltPiece> keep = new ArrayList<>();
            for (Plan.BuiltPiece b : en.getValue())
                if (gone.stream().anyMatch(p -> p.path().equals(b.path()) && p.turns() == b.turns() && p.anchor().getX() == b.ax()
                        && p.anchor().getY() == b.ay() && p.anchor().getZ() == b.az())) taken.computeIfAbsent(en.getKey(), k -> new ArrayList<>()).add(b);
                else keep.add(b);
            if (taken.containsKey(en.getKey())) en.setValue(keep);
        }
        for (var k : taken.keySet())
            if (builtPieces.get(k).isEmpty()) {
                builtPieces.remove(k);
                for (Plan.Line l : lines) if (l.built() && PlanBuilt.lineKey(l.x0(), l.z0(), l.x1(), l.z1()).equals(k)) dropped.add(l);
                lines.removeAll(dropped);
            }
        return taken;
    }

    /**
     * @param dropped the segments {@link #dropBuilt} took out of the plan with them: one whose piece was kept comes back
     * @return true when the piece anchored at the "kept x y z" position went back into its record
     */
    static boolean restoreKept(Map<String, List<Plan.BuiltPiece>> taken, List<Plan.Line> dropped, String reason) {
        String[] f = reason.split(" ");
        if (f.length != 4) return false;
        int x, y, z;
        try {
            x = Integer.parseInt(f[1]);
            y = Integer.parseInt(f[2]);
            z = Integer.parseInt(f[3]);
        } catch (NumberFormatException e) {
            return false;
        }
        for (var en : taken.entrySet())
            for (Plan.BuiltPiece b : en.getValue())
                if (b.ax() == x && b.ay() == y && b.az() == z) {
                    if (!builtPieces.containsKey(en.getKey())) {
                        Plan.Line back = dropped.stream().filter(l -> PlanBuilt.lineKey(l.x0(), l.z0(), l.x1(), l.z1()).equals(en.getKey())).findFirst().orElse(null);
                        if (back == null) return false;
                        if (!lines.contains(back)) lines.add(back);
                        builtPieces.put(en.getKey(), List.of());
                    }
                    List<Plan.BuiltPiece> ps = new ArrayList<>(builtPieces.get(en.getKey()));
                    ps.add(b);
                    builtPieces.put(en.getKey(), ps);
                    return true;
                }
        return false;
    }

    /**
     * A T into a built segment's body at c (one of {@code tool}, not on its way to the server): split into two built
     * halves keeping their pieces ({@link PlanBuilt#splitBuilt}). @return true when one was split
     */
    static boolean splitBuiltAt(int[] c, String tool) {
        int i = PlanBuilt.splitBuilt(lines, builtPieces, c, l -> l.tool().equals(tool) && !removing(l));
        if (i < 0) return false;
        builtVersion++;
        if (selectedLine > i) selectedLine++;
        save();
        linesDirty = true;
        return true;
    }

    /**
     * A branch taken down off a built road: its joint piece where two or more other built segments of its tool end (a T
     * or cross in a through road) stays, handed to one of them, so the through road keeps no hole.
     *
     * @return the pieces of {@code l} still to take down
     */
    private static List<Plan.BuiltPiece> keepSharedJoints(Plan.Line l, List<Plan.BuiltPiece> ps) {
        List<Plan.BuiltPiece> out = new ArrayList<>(ps);
        for (var en : PlanBuilt.sharedJoints(lines, l, ps).entrySet()) {
            out.remove(en.getKey());
            Plan.Line to = en.getValue();
            String k = PlanBuilt.lineKey(to.x0(), to.z0(), to.x1(), to.z1());
            List<Plan.BuiltPiece> theirs = new ArrayList<>(builtPieces.getOrDefault(k, List.of()));
            for (Plan.BuiltPiece b : PlanBuilt.rekey(List.of(en.getKey()), to)) if (!theirs.contains(b)) theirs.add(b);
            builtPieces.put(k, theirs);
            // The through road's pieces changed: layouts and the others-list must see it.
            builtVersion++;
        }
        // The joints now belong to the through road only, so a refused removal can't leave one listed under both.
        if (out.size() != ps.size() && !out.isEmpty()) builtPieces.put(PlanBuilt.lineKey(l.x0(), l.z0(), l.x1(), l.z1()), out);
        return out;
    }

    /** @return true for a segment that must not change (built, or its batches on their way to the server) */
    static boolean locked(Plan.Line l) {
        return l.built() || sending.containsKey(l);
    }

    static Plan.Line selectedLine() {
        return selectedLine >= 0 && selectedLine < lines.size() ? lines.get(selectedLine) : null;
    }

    static void setLine(Plan.Line l) {
        if (selectedLine() == null || locked(selectedLine())) return;
        lines.set(selectedLine, l);
        save();
        linesDirty = true;
    }

    /** @return the piece of line {@code i} covering (x, z), or null */
    static PieceCatalog.Placed pieceAt(int i, BlockPos pos) {
        if (i < 0 || i >= linePieces.size()) return null;
        for (PieceCatalog.Placed p : linePieces.get(i)) {
            int[] b = p.box();
            if (pos.getX() >= b[0] && pos.getX() <= b[2] && pos.getZ() >= b[1] && pos.getZ() <= b[3]) return p;
        }
        return null;
    }

    /** @return the index of a line with a piece covering (x, z), or -1 */
    static int lineAt(BlockPos pos) {
        for (int i = linePieces.size() - 1; i >= 0; i--)
            if (i >= lines.size() || !Plan.isAway(lines.get(i))) for (PieceCatalog.Placed p : linePieces.get(i)) {
                int[] b = p.box();
                if (pos.getX() >= b[0] && pos.getX() <= b[2] && pos.getZ() >= b[1] && pos.getZ() <= b[3]) return i;
            }
        return -1;
    }
}
