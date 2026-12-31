package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.Plan.*;
import static com.volcanicmg.mccitybuilder.planner.PlanText.*;
import static com.volcanicmg.mccitybuilder.planner.PlanBuilt.*;
import static com.volcanicmg.mccitybuilder.planner.PlanFacing.*;
import static com.volcanicmg.mccitybuilder.planner.PlanMove.*;

/**
 * Where drawn lines meet: splitting at a cell, elbows between two points, crossings and the arms of a joint.
 */
public final class PlanRoute {
    private PlanRoute() {
    }

    /** @return true when segments i and j run along the same axis (straight on through their shared end) */
    public static boolean collinearAt(List<Line> lines, int i, int j) {
        Line a = lines.get(i), b = lines.get(j);
        return (a.z0() == a.z1()) == (b.z0() == b.z1());
    }

    /**
     * Splits the segment that passes through cell {@code c} (not at its ends) into two meeting there, so a branch or a
     * segment ending on it gets a joint. The second half drops a gate. Locked segments (built, or on their way to the
     * server) are never split: their record must stay as it is.
     *
     * @return the index of the split segment (its second half follows it), or -1 when none passes through c
     */
    public static int split(List<Line> lines, int[] c, java.util.function.Predicate<Line> locked) {
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (locked.test(l)) continue;
            boolean onX = l.z0() == l.z1() && c[1] == l.z0() && c[0] > Math.min(l.x0(), l.x1()) && c[0] < Math.max(l.x0(), l.x1());
            boolean onZ = l.x0() == l.x1() && c[0] == l.x0() && c[1] > Math.min(l.z0(), l.z1()) && c[1] < Math.max(l.z0(), l.z1());
            if (!onX && !onZ || isAway(l, c)) continue;
            Line[] h = halves(l, c);
            lines.set(i, h[0]);
            lines.add(i + 1, h[1]);
            return i;
        }
        return -1;
    }

    /**
     * Auto-connect: the line tool reaches an end {@code target} off its start's axes with two segments, start -> elbow
     * -> target (an L at the elbow, the target end joined). An elbow is usable when neither segment lies along or
     * crosses a segment of the same tool, nothing of that tool is at the elbow, and neither leaves start / enters the
     * target along an arm already there.
     *
     * @param preferDir the first segment's preferred direction (0 east .. 3 north; -1 none): its elbow comes first
     * @return the usable elbows {x, z}, preferred first; empty when start and target share an axis (plain end snapping)
     */
    public static List<int[]> elbows(List<Line> lines, String tool, int[] start, int[] target, int preferDir) {
        List<int[]> out = new java.util.ArrayList<>();
        if (start[0] == target[0] || start[1] == target[1]) return out;
        List<Line> same = new java.util.ArrayList<>();
        for (Line l : lines) if (l.tool().equals(tool)) same.add(l);
        for (int[] e : new int[][]{{target[0], start[1]}, {start[0], target[1]}}) {
            boolean ok = !arms(same, start).contains(dirOf(start[0], start[1], e[0], e[1])) && !arms(same, target).contains(dirOf(target[0], target[1], e[0], e[1]));
            for (Line l : same) ok &= !touches(l, e) || isAway(l, e);
            for (int[][] leg : new int[][][]{{start, e}, {e, target}}) {
                Line run = new Line(tool, leg[0][0], leg[0][1], leg[1][0], leg[1][1], "", "", 0, 0, false, false);
                ok &= crossings(same, run, l -> false, Plan::isAway).isEmpty();
                for (Line l : same) ok &= !overlaps(l, run) && !diagonalOn(l, run, start, target) || isAway(l, LineLevels.cell(l, e[0], e[1]));
            }
            if (ok) out.add(e);
        }
        if (out.size() == 2 && dirOf(start[0], start[1], out.get(1)[0], out.get(1)[1]) == preferDir) java.util.Collections.reverse(out);
        return out;
    }

    /** @return true when cell c is on axis segment l (ends included) */
    static boolean touches(Line l, int[] c) {
        return c[0] >= Math.min(l.x0(), l.x1()) && c[0] <= Math.max(l.x0(), l.x1()) && c[1] >= Math.min(l.z0(), l.z1()) && c[1] <= Math.max(l.z0(), l.z1())
                && (l.x0() == l.x1() || l.z0() == l.z1());
    }

    /** @return true when diagonal segment d passes a cell of axis run r other than the route's ends s and t */
    private static boolean diagonalOn(Line d, Line r, int[] s, int[] t) {
        if (d.x0() == d.x1() || d.z0() == d.z1()) return false;
        int n = Math.max(Math.abs(d.x1() - d.x0()), Math.abs(d.z1() - d.z0())), sx = Integer.signum(d.x1() - d.x0()), sz = Integer.signum(d.z1() - d.z0());
        for (int k = 0; k <= n; k++) {
            int[] c = {d.x0() + sx * k, d.z0() + sz * k};
            if (!(c[0] == s[0] && c[1] == s[1]) && !(c[0] == t[0] && c[1] == t[1]) && touches(r, c)) return true;
        }
        return false;
    }

    /** @return true when axis segments a and b lie along each other for two or more cells */
    private static boolean overlaps(Line a, Line b) {
        if (a.x0() != a.x1() && a.z0() != a.z1()) return false;
        boolean ax = a.z0() == a.z1(), bx = b.z0() == b.z1();
        if (ax != bx || (ax ? a.z0() != b.z0() : a.x0() != b.x0())) return false;
        int alo = ax ? Math.min(a.x0(), a.x1()) : Math.min(a.z0(), a.z1()), ahi = ax ? Math.max(a.x0(), a.x1()) : Math.max(a.z0(), a.z1());
        int blo = ax ? Math.min(b.x0(), b.x1()) : Math.min(b.z0(), b.z1()), bhi = ax ? Math.max(b.x0(), b.x1()) : Math.max(b.z0(), b.z1());
        return Math.min(ahi, bhi) > Math.max(alo, blo);
    }

    /**
     * Edit mode's node at cell c (a joint or a free end): draggable only when every segment ending there can move.
     * Dragging a node moves all of them, so a node shared with a built (or sending) segment doesn't drag.
     */
    public static boolean nodeMovable(List<Line> lines, int[] c, java.util.function.Predicate<Line> locked) {
        for (Line l : lines) for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1] && locked.test(l) && !isAway(l)) return false;
        return true;
    }

    /** @return the directions out of cell {@code c} along the segments ending there (a joint's arms) */
    public static java.util.Set<Integer> arms(List<Line> lines, int[] c) {
        return armsOf(lines.stream().filter(l -> (l.x0() == c[0] && l.z0() == c[1] || l.x1() == c[0] && l.z1() == c[1]) && !isAway(l, c)).toList(), c);
    }

    private static java.util.Set<Integer> armsOf(List<Line> lines, int[] c) {
        java.util.Set<Integer> out = new java.util.TreeSet<>();
        for (Line l : lines) {
            if (l.x0() == c[0] && l.z0() == c[1] && (l.x1() != c[0] || l.z1() != c[1])) out.add(dirOf(l.x0(), l.z0(), l.x1(), l.z1()));
            if (l.x1() == c[0] && l.z1() == c[1] && (l.x0() != c[0] || l.z0() != c[1])) out.add(dirOf(l.x1(), l.z1(), l.x0(), l.z0()));
        }
        return out;
    }

    /** @return the axis direction from (x0, z0) toward (x1, z1): 0 east, 1 south, 2 west, 3 north */
    static int dirOf(int x0, int z0, int x1, int z1) {
        return x1 > x0 ? 0 : x1 < x0 ? 2 : z1 > z0 ? 1 : 3;
    }

    /**
     * Intersections: the cells where {@code run} passes through a perpendicular segment of the same tool, inside both
     * (neither's end), in order along the run.
     *
     * Also where the run passes through an existing joint or a segment's end lying across it (the segments end there):
     * the run alone splits there and the joint gains its arms (an L becomes a T, a T a cross).
     *
     * @param locked segments that can't be split (built, sending): crossing one isn't an intersection
     * @return {x, z, state, 1 at segment ends} per crossing; state 0 ok, 1 the crossed segment is locked, 2 a segment
     * already lies along the run there (the run would overlap it)
     */
    public static List<int[]> crossings(List<Line> lines, Line run, java.util.function.Predicate<Line> locked) {
        return crossings(lines, run, locked, (l, c) -> LineLevels.apart(l, run, c[0], c[1], levels));
    }

    /** @param over whether a segment passes a cell over or under the run: no meeting there */
    private static List<int[]> crossings(List<Line> lines, Line run, java.util.function.Predicate<Line> locked, java.util.function.BiPredicate<Line, int[]> over) {
        List<int[]> out = new java.util.ArrayList<>();
        // A diagonal run crosses no axis segment at a cell both share.
        if (run.x0() != run.x1() && run.z0() != run.z1()) return out;
        boolean runX = run.z0() == run.z1();
        for (Line l : lines) {
            if (l == run || !l.tool().equals(run.tool()) || (l.z0() == l.z1()) == runX || l.x0() != l.x1() && l.z0() != l.z1()) continue;
            Line h = runX ? run : l, v = runX ? l : run;
            int x = v.x0(), z = h.z0();
            boolean inH = x > Math.min(h.x0(), h.x1()) && x < Math.max(h.x0(), h.x1()), inV = z > Math.min(v.z0(), v.z1()) && z < Math.max(v.z0(), v.z1());
            if (inH && inV && !over.test(l, new int[]{x, z})) out.add(new int[]{x, z, locked.test(l) ? 1 : 0, 0});
        }
        // Through segment ends (a joint or a free end) inside the run.
        int d = dirOf(run.x0(), run.z0(), run.x1(), run.z1());
        List<Line> others = new java.util.ArrayList<>();
        // Diagonal segments have no axis end to cross.
        for (Line l : lines) if (l != run && l.tool().equals(run.tool()) && (l.x0() == l.x1() || l.z0() == l.z1())) others.add(l);
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (int[] c : out) seen.add(cell(c[0], c[1]));
        for (Line l : others)
            for (int[] e : l.ends()) {
                boolean inside = runX ? e[1] == run.z0() && e[0] > Math.min(run.x0(), run.x1()) && e[0] < Math.max(run.x0(), run.x1())
                        : e[0] == run.x0() && e[1] > Math.min(run.z0(), run.z1()) && e[1] < Math.max(run.z0(), run.z1());
                if (!inside || over.test(l, e) || !seen.add(cell(e[0], e[1]))) continue;
                java.util.Set<Integer> a = armsOf(others.stream().filter(o -> !over.test(o, e)).toList(), e);
                out.add(new int[]{e[0], e[1], a.contains(d) || a.contains((d + 2) % 4) ? 2 : 0, 1});
            }
        out.sort(java.util.Comparator.comparingInt(c -> Math.abs(c[0] - run.x0()) + Math.abs(c[1] - run.z0())));
        return out;
    }

    /**
     * Splits {@code run} (in {@code lines}) and every unlocked segment it passes through at their crossings
     * ({@link #crossings}), so each crossing is a four-way joint.
     *
     * @return the run's parts in order (the run itself when it crosses nothing)
     */
    public static List<Line> splitThrough(List<Line> lines, Line run, java.util.function.Predicate<Line> locked) {
        return splitThrough(lines, run, locked, c -> false);
    }

    /** @param fixedAt cells where nothing may change (a built joint piece stands there): no split there */
    public static List<Line> splitThrough(List<Line> lines, Line run, java.util.function.Predicate<Line> locked, java.util.function.Predicate<int[]> fixedAt) {
        List<Line> parts = new java.util.ArrayList<>(List.of(run));
        boolean runX = run.z0() == run.z1();
        for (int[] c : crossings(lines, run, locked)) {
            if (c[2] != 0 || fixedAt.test(c)) continue;
            Line last = parts.get(parts.size() - 1);
            int i = lines.indexOf(last);
            // A cell already split at (two segments cross there) or a run not in the list: a split would leave a zero-length half.
            if (i < 0 || c[0] == last.x0() && c[1] == last.z0() || c[0] == last.x1() && c[1] == last.z1()) continue;
            // Only the crossed segment: same tool, across the run (never the run itself or another line through the cell).
            split(lines, c, l -> locked.test(l) || parts.contains(l) || !l.tool().equals(run.tool()) || (l.z0() == l.z1()) == runX || LineLevels.apart(l, run, c[0], c[1], levels));
            i = lines.indexOf(last);
            Line[] h = halves(last, c);
            lines.set(i, h[0]);
            lines.add(i + 1, h[1]);
            parts.set(parts.size() - 1, h[0]);
            parts.add(h[1]);
        }
        return parts;
    }
}
