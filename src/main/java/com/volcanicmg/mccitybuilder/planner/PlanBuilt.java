package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.Plan.*;
import static com.volcanicmg.mccitybuilder.planner.PlanText.*;
import static com.volcanicmg.mccitybuilder.planner.PlanRoute.*;
import static com.volcanicmg.mccitybuilder.planner.PlanFacing.*;
import static com.volcanicmg.mccitybuilder.planner.PlanMove.*;

/**
 * Built road / wall segments in a plan: joints over built pieces, splitting and rejoining at built joints, the pieces stored per segment.
 */
public final class PlanBuilt {
    private PlanBuilt() {
    }

    /**
     * @return true when a built (or frozen) joint piece stands on cell c: a new arm there would need another joint piece
     * in its place. A built segment's plain end has none (the new joint is placed at its level).
     */
    public static boolean builtJointAt(java.util.Collection<List<BuiltPiece>> built, int[] c) {
        for (List<BuiltPiece> ps : built)
            for (BuiltPiece b : ps)
                if (java.util.Set.of("CORNER", "INNER", "TEE", "CROSS", "TOWER").contains(b.role()) && c[0] >= Math.min(b.bx0(), b.bx1())
                        && c[0] <= Math.max(b.bx0(), b.bx1()) && c[1] >= Math.min(b.bz0(), b.bz1()) && c[1] <= Math.max(b.bz0(), b.bz1()) && !pieceAwayAt.test(b, c)) return true;
        return false;
    }

    // A built joint piece on c that segment l meets at level y: one in a cave under a road isn't in its way.
    private static boolean builtJointNear(java.util.Collection<List<BuiltPiece>> built, int[] c, Line l, int y) {
        for (List<BuiltPiece> ps : built)
            if (builtJointAt(List.of(ps.stream().filter(b -> b.near() == NO_BASE && l.near() == NO_BASE || Math.abs(b.ay() - y) <= LineLevels.APART + 2).toList()), c)) return true;
        return false;
    }

    /**
     * The designed overlap of a new joint with a built segment's plain end: a built segment's pieces are frozen, so the
     * joint placed on its free end cell overlaps the frozen end piece (an unbuilt partner would be laid out short of it).
     *
     * @param jointBox   the joint piece's box (x0, z0, x1, z1) of the unbuilt segment {@code unbuilt}
     * @param isJoint    false when the piece of {@code unbuilt} is not a joint piece (never exempt)
     * @param jointLevel the joint's level; it must equal {@code plainLevel}, else it sits above or below the built end's deck
     * @param plain      false when the frozen piece of {@code built} is itself a joint piece (never exempt)
     * @return true when a joint piece of an unbuilt segment overlapping a plain frozen piece of the built segment of the same
     * tool and level is that designed overlap: the joint's box covers an end cell of the built segment that is also an end of
     * the joint's own segment, and no built joint piece stands there
     */
    public static boolean builtEndExempt(Line unbuilt, boolean isJoint, int[] jointBox, int jointLevel, Line built, boolean plain, int plainLevel,
                                         java.util.Collection<List<BuiltPiece>> builtPieces) {
        if (!isJoint || !plain || unbuilt == null || built == null || unbuilt.built() || !built.built() || jointLevel != plainLevel
                || !unbuilt.tool().equals(built.tool())) return false;
        for (int[] e : built.ends()) {
            boolean own = false;
            for (int[] u : unbuilt.ends()) own |= u[0] == e[0] && u[1] == e[1];
            if (own && e[0] >= jointBox[0] && e[0] <= jointBox[2] && e[1] >= jointBox[1] && e[1] <= jointBox[3] && !builtJointNear(builtPieces, e, built, plainLevel)) return true;
        }
        return false;
    }

    /**
     * Whether a new joint replaces built pieces at its cell (a T into a built road's body, a built T made a cross): a T
     * with two built arms and one new, or a cross with three built arms (the built T) and one new, all of one tool, the
     * joint standing at the built pieces' level. Anything else over built pieces still clashes.
     *
     * @param role the new joint piece's role name; @param builtArms built segments ending at the cell; @param newArms unbuilt ones
     */
    public static boolean replacesBuilt(String role, int builtArms, int newArms, boolean sameTool, boolean sameLevel) {
        if (!sameTool || !sameLevel || newArms != 1) return false;
        return "TEE".equals(role) && builtArms == 2 || "CROSS".equals(role) && builtArms == 3;
    }

    /** @return the index of the built segment of {@code tool} passing through cell c (not at its ends), or -1 */
    public static int builtThrough(List<Line> lines, int[] c, String tool) {
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.built() && l.tool().equals(tool) && inside(l, c) && !isAway(l, c)) return i;
        }
        return -1;
    }

    private static boolean inside(Line l, int[] c) {
        return l.z0() == l.z1() && c[1] == l.z0() && c[0] > Math.min(l.x0(), l.x1()) && c[0] < Math.max(l.x0(), l.x1())
                || l.x0() == l.x1() && c[0] == l.x0() && c[1] > Math.min(l.z0(), l.z1()) && c[1] < Math.max(l.z0(), l.z1());
    }

    /**
     * A built T (its frozen piece at c) that a new arm on its open side makes a cross: one built T piece covers c and
     * exactly three built segments of {@code tool} end there.
     */
    public static boolean teeUpgrade(List<Line> lines, java.util.Collection<List<BuiltPiece>> built, int[] c, String tool) {
        int tees = 0, joints = 0;
        for (List<BuiltPiece> ps : built)
            for (BuiltPiece b : ps)
                if (java.util.Set.of("CORNER", "INNER", "TEE", "CROSS", "TOWER").contains(b.role()) && c[0] >= Math.min(b.bx0(), b.bx1())
                        && c[0] <= Math.max(b.bx0(), b.bx1()) && c[1] >= Math.min(b.bz0(), b.bz1()) && c[1] <= Math.max(b.bz0(), b.bz1()) && !pieceAwayAt.test(b, c)) {
                    joints++;
                    if ("TEE".equals(b.role())) tees++;
                }
        int arms = 0;
        for (Line l : lines)
            for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1] && !isAway(l, c)) arms += l.built() && l.tool().equals(tool) ? 1 : 100;
        return tees == 1 && joints == 1 && arms == 3;
    }

    /**
     * Splits the built segment passing through c (accepted by {@code ok}, no built joint piece there) into two built
     * halves meeting at c, each keeping the frozen pieces whose box centre lies on its side (re-keyed to it), so a T can
     * be laid into its body; nothing is un-built. @return the index of the first half, or -1
     */
    public static int splitBuilt(List<Line> lines, java.util.Map<String, List<BuiltPiece>> built, int[] c, java.util.function.Predicate<Line> ok) {
        if (builtJointAt(built.values(), c)) return -1;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (!l.built() || !ok.test(l) || !inside(l, c) || isAway(l, c)) continue;
            List<BuiltPiece> ps = built.get(lineKey(l));
            if (ps == null) return -1;
            Line a = l.between(l.x0(), l.z0(), c[0], c[1]), b = l.between(c[0], c[1], l.x1(), l.z1());
            List<BuiltPiece> pa = new ArrayList<>(), pb = new ArrayList<>();
            boolean alongX = l.z0() == l.z1();
            int sign = Integer.signum(alongX ? l.x1() - l.x0() : l.z1() - l.z0()), at = alongX ? c[0] : c[1];
            for (BuiltPiece q : ps) {
                // Twice the centre, so a half cell counts: on the start's side of c (c itself included) or past it.
                int mid2 = alongX ? q.bx0() + q.bx1() : q.bz0() + q.bz1();
                (sign * (mid2 - 2 * at) <= 0 ? pa : pb).add(q);
            }
            // Never a half without pieces: the piece over c goes to an empty side (the T replaces it anyway); none: no T here.
            if (pa.isEmpty()) moveOver(pb, pa, c);
            if (pb.isEmpty()) moveOver(pa, pb, c);
            if (pa.isEmpty() || pb.isEmpty()) return -1;
            built.remove(lineKey(l));
            built.put(lineKey(a), rekey(pa, a));
            built.put(lineKey(b), rekey(pb, b));
            lines.set(i, a);
            lines.add(i + 1, b);
            return i;
        }
        return -1;
    }

    /**
     * Undoes {@link #splitBuilt}: when both built halves of {@code whole} are in {@code lines} with their pieces
     * unchanged (no piece replaced since), they become {@code whole} again with its pieces. @return the new list, or
     * {@code lines} itself when that isn't so
     */
    public static List<Line> rejoinBuilt(List<Line> lines, java.util.Map<String, List<BuiltPiece>> built, Line whole, List<BuiltPiece> pieces) {
        if (!whole.built() || pieces == null || lines.contains(whole)) return lines;
        for (int k = 0; k < lines.size(); k++) {
            Line a = lines.get(k);
            if (!a.built() || a.x0() != whole.x0() || a.z0() != whole.z0() || !inside(whole, new int[]{a.x1(), a.z1()})) continue;
            // The far half's own level (below the surface) is whatever the split gave it.
            Line top = whole.withNear(NO_BASE), far = top.between(a.x1(), a.z1(), whole.x1(), whole.z1());
            Line b = lines.stream().filter(l -> l.withNear(NO_BASE).equals(far) && !LineLevels.apart(a, l, a.x1(), a.z1(), levels)).findFirst().orElse(null);
            if (b == null || !a.equals(whole.between(whole.x0(), whole.z0(), a.x1(), a.z1()))) continue;
            List<BuiltPiece> pa = built.get(lineKey(a)), pb = built.get(lineKey(b));
            if (pa == null || pb == null) continue;
            List<BuiltPiece> both = new ArrayList<>(pa);
            both.addAll(pb);
            if (!new java.util.HashSet<>(rekey(both, whole)).equals(new java.util.HashSet<>(pieces)) || both.size() != pieces.size()) continue;
            List<Line> out = new ArrayList<>(lines);
            out.set(k, whole);
            out.remove(b);
            built.remove(lineKey(a));
            built.remove(lineKey(b));
            built.put(lineKey(whole), pieces);
            return out;
        }
        return lines;
    }

    /**
     * A built branch {@code l} taken down: its joint pieces standing where two or more other built segments of its tool
     * end (a T or cross in a through road) stay, each handed to one of those segments.
     *
     * @return each such piece of {@code ps} and the segment that keeps it
     */
    public static java.util.Map<BuiltPiece, Line> sharedJoints(List<Line> lines, Line l, List<BuiltPiece> ps) {
        java.util.Map<BuiltPiece, Line> out = new java.util.LinkedHashMap<>();
        for (int[] c : l.ends()) {
            List<Line> others = new ArrayList<>();
            for (Line o : lines)
                if (!o.equals(l) && o.built() && o.tool().equals(l.tool()) && !LineLevels.apart(l, o, c[0], c[1], levels))
                    for (int[] e : o.ends()) if (e[0] == c[0] && e[1] == c[1]) others.add(o);
            if (others.size() < 2) continue;
            for (BuiltPiece b : ps)
                if (java.util.Set.of("CORNER", "INNER", "TEE", "CROSS", "TOWER").contains(b.role()) && c[0] >= Math.min(b.bx0(), b.bx1())
                        && c[0] <= Math.max(b.bx0(), b.bx1()) && c[1] >= Math.min(b.bz0(), b.bz1()) && c[1] <= Math.max(b.bz0(), b.bz1()))
                    out.putIfAbsent(b, others.get(0));
        }
        return out;
    }

    // The piece of {@code from} covering c moves to {@code to}, when {@code from} keeps another.
    private static void moveOver(List<BuiltPiece> from, List<BuiltPiece> to, int[] c) {
        for (BuiltPiece q : from)
            if (from.size() > 1 && c[0] >= Math.min(q.bx0(), q.bx1()) && c[0] <= Math.max(q.bx0(), q.bx1()) && c[1] >= Math.min(q.bz0(), q.bz1())
                    && c[1] <= Math.max(q.bz0(), q.bz1())) {
                from.remove(q);
                to.add(q);
                return;
            }
    }

    /** @return the pieces stored under segment {@code l}'s key */
    public static List<BuiltPiece> rekey(List<BuiltPiece> ps, Line l) {
        List<BuiltPiece> out = new ArrayList<>();
        for (BuiltPiece q : ps)
            out.add(new BuiltPiece(l.x0(), l.z0(), l.x1(), l.z1(), q.path(), q.turns(), q.ax(), q.ay(), q.az(), q.bx0(), q.bz0(), q.bx1(), q.bz1(), q.role(), l.near()));
        return out;
    }

    /** @return the key built pieces are stored under: the segment's ends */
    public static String lineKey(int x0, int z0, int x1, int z1) {
        return x0 + "," + z0 + "," + x1 + "," + z1;
    }

    /** @return the key of a segment: its ends, and its level below the surface (two may lie over each other) */
    public static String lineKey(Line l) {
        return lineKey(l.x0(), l.z0(), l.x1(), l.z1(), l.near());
    }

    static String lineKey(int x0, int z0, int x1, int z1, int near) {
        return lineKey(x0, z0, x1, z1) + (near == NO_BASE ? "" : "," + near);
    }

    /** Drops the built pieces of segments that are no longer built records of the plan. */
    public static void pruneBuilt(java.util.Map<String, List<BuiltPiece>> built, List<Line> lines) {
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (Line l : lines) if (l.built()) keep.add(lineKey(l));
        built.keySet().retainAll(keep);
    }
}
