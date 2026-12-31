package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.Plan.*;
import static com.volcanicmg.mccitybuilder.planner.PlanText.*;
import static com.volcanicmg.mccitybuilder.planner.PlanBuilt.*;
import static com.volcanicmg.mccitybuilder.planner.PlanRoute.*;
import static com.volcanicmg.mccitybuilder.planner.PlanFacing.*;

/**
 * Editing the drawn lines: unsplitting, moving points, refitting lengths, restoring a snapshot, clearing a tool.
 */
public final class PlanMove {
    private PlanMove() {
    }

    /**
     * Undoes a split at cell c: the two collinear segments of one kind meeting there (and nothing else) become one again.
     * A chain started on a segment's body splits it at once (the branch's T shows live); if no segment is dropped the
     * split must go, or the plan keeps short pieceless segments (Ethan's rows of joint markers off any wall).
     *
     * @return the lines with the two halves merged, or the same list when c isn't such a split
     */
    public static List<Line> unsplit(List<Line> lines, int[] c) {
        List<Integer> at = new java.util.ArrayList<>();
        for (int i = 0; i < lines.size(); i++) for (int[] e : lines.get(i).ends()) if (e[0] == c[0] && e[1] == c[1] && !isAway(lines.get(i))) at.add(i);
        if (at.size() != 2) return lines;
        Line a = lines.get(at.get(0)), b = lines.get(at.get(1));
        boolean ax = a.z0() == a.z1(), bx = b.z0() == b.z1();
        if (ax != bx || a.built() || b.built() || !a.with(a.family(), a.level(), a.variant(), a.towers(), false).withNear(NO_BASE).between(0, 0, 0, 0)
                .equals(b.with(b.family(), b.level(), b.variant(), b.towers(), false).withNear(NO_BASE).between(0, 0, 0, 0))) return lines;
        int[] fa = a.x0() == c[0] && a.z0() == c[1] ? new int[]{a.x1(), a.z1()} : new int[]{a.x0(), a.z0()};
        int[] fb = b.x0() == c[0] && b.z0() == c[1] ? new int[]{b.x1(), b.z1()} : new int[]{b.x0(), b.z0()};
        Line m = a.between(fa[0], fa[1], fb[0], fb[1]);
        m = m.with(m.family(), m.level(), m.variant(), m.towers(), a.gate() || b.gate());
        List<Line> out = new java.util.ArrayList<>(lines);
        out.set(at.get(0), m);
        out.remove((int) at.get(1));
        return out;
    }

    /** @return the segment split at cell c (inside it): the gate stays with the half holding the segment's middle */
    static Line[] halves(Line l, int[] c) {
        Line a = l.between(l.x0(), l.z0(), c[0], c[1]), b = l.between(c[0], c[1], l.x1(), l.z1());
        int mid = (Math.abs(l.x1() - l.x0()) + Math.abs(l.z1() - l.z0())) / 2, at = Math.abs(c[0] - l.x0()) + Math.abs(c[1] - l.z0());
        return mid > at ? new Line[]{a.with(a.family(), a.level(), a.variant(), a.towers(), false), b}
                : new Line[]{a, b.with(b.family(), b.level(), b.variant(), b.towers(), false)};
    }

    /**
     * Edit mode: moves the given points (segment ends, a joint) by (dx, dz). Every segment ending at a moved point
     * follows: along its own axis it just gets longer or shorter; across it, the whole segment shifts, which needs its
     * other end free (no other segment there), else that component of the move is dropped. Segments keep their
     * direction and a length of at least 1; locked ones (built, sending) never move.
     *
     * @return the moved segments (same order), or null when nothing can move
     */
    public static List<Line> move(List<Line> lines, List<int[]> points, int dx, int dz, java.util.function.Predicate<Line> locked) {
        java.util.Set<Long> m = new java.util.HashSet<>();
        for (int[] p : points) m.add(cell(p[0], p[1]));
        java.util.Map<Long, Integer> ends = new java.util.HashMap<>();
        for (Line l : lines) if (!isAway(l)) for (int[] e : l.ends()) ends.merge(cell(e[0], e[1]), 1, Integer::sum);
        boolean allowX = true, allowZ = true;
        for (Line l : lines) {
            boolean a = m.contains(cell(l.x0(), l.z0())), b = m.contains(cell(l.x1(), l.z1()));
            if (!a && !b || isAway(l)) continue;
            if (locked.test(l)) return null;
            if (a && b) continue;
            int[] other = a ? new int[]{l.x1(), l.z1()} : new int[]{l.x0(), l.z0()};
            boolean otherFree = ends.getOrDefault(cell(other[0], other[1]), 0) == 1;
            if (l.z0() == l.z1() && !otherFree) allowZ = false;
            if (l.x0() == l.x1() && !otherFree) allowX = false;
        }
        int mx = allowX ? dx : 0, mz = allowZ ? dz : 0;
        if (mx == 0 && mz == 0) return null;
        List<Line> out = new ArrayList<>();
        for (Line l : lines) {
            boolean a = m.contains(cell(l.x0(), l.z0())), b = m.contains(cell(l.x1(), l.z1()));
            if (!a && !b || isAway(l)) {
                out.add(l);
                continue;
            }
            // The moved end goes all the way; the other end only across the segment's axis (it shifts with it).
            int ox = l.x0() == l.x1() ? mx : 0, oz = l.z0() == l.z1() ? mz : 0;
            int x0 = l.x0() + (a ? mx : ox), z0 = l.z0() + (a ? mz : oz), x1 = l.x1() + (b ? mx : ox), z1 = l.z1() + (b ? mz : oz);
            boolean aligned = x0 == x1 || z0 == z1, same = Integer.signum(x1 - x0) == Integer.signum(l.x1() - l.x0()) && Integer.signum(z1 - z0) == Integer.signum(l.z1() - l.z0());
            if (!aligned || !same || x0 == x1 && z0 == z1) return null;
            out.add(l.between(x0, z0, x1, z1));
        }
        return out;
    }

    /** @return where each of the given points went: before and after are the same segments in the same order */
    public static java.util.Map<Long, int[]> moved(List<Line> before, List<Line> after, List<int[]> points) {
        java.util.Map<Long, int[]> to = new java.util.HashMap<>();
        for (int i = 0; i < before.size() && i < after.size(); i++)
            for (int k = 0; k < 2; k++) {
                int[] a = before.get(i).ends()[k], b = after.get(i).ends()[k];
                for (int[] p : points) if (p[0] == a[0] && p[1] == a[1]) to.put(cell(a[0], a[1]), b);
            }
        return to;
    }

    /** Drops joint types whose cell is no longer any segment's end. */
    public static void pruneJoints(java.util.Map<Long, Integer> joints, List<Line> lines) {
        java.util.Set<Long> ends = new java.util.HashSet<>();
        for (Line l : lines) for (int[] e : l.ends()) ends.add(cell(e[0], e[1]));
        joints.keySet().retainAll(ends);
    }

    /** @return how many segment ends there are at each cell */
    public static java.util.Map<Long, Integer> endCounts(List<Line> lines) {
        java.util.Map<Long, Integer> out = new java.util.HashMap<>();
        for (Line l : lines) if (!isAway(l)) for (int[] e : l.ends()) out.merge(cell(e[0], e[1]), 1, Integer::sum);
        return out;
    }

    /** @return the segments connected to segment {@code start} through shared ends (branches, T's and loops included), sorted */
    public static List<Integer> connected(List<Line> lines, int start) {
        List<Integer> out = new ArrayList<>();
        if (start < 0 || start >= lines.size()) return out;
        boolean[] seen = new boolean[lines.size()];
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>(List.of(start));
        seen[start] = true;
        while (!q.isEmpty()) {
            int i = q.poll();
            out.add(i);
            for (int[] e : lines.get(i).ends())
                for (int j = 0; j < lines.size(); j++)
                    if (!seen[j])
                        for (int[] f : lines.get(j).ends())
                            if (f[0] == e[0] && f[1] == e[1] && !LineLevels.apart(lines.get(i), lines.get(j), e[0], e[1], levels)) {
                                seen[j] = true;
                                q.add(j);
                                break;
                            }
        }
        java.util.Collections.sort(out);
        return out;
    }

    /**
     * Undo: the segments of a snapshot, without un-building or re-planning what is built or on its way now. Every
     * currently locked segment stays as it is; a snapshot segment sharing a run of cells with one is dropped. A built
     * snapshot segment that is gone now comes back as a plain planned one when its blocks were taken down, else as the
     * built record it was (its blocks still stand).
     *
     * @param takenDown built segments whose removal was sent to the server
     */
    public static List<Line> restore(List<Line> snap, List<Line> now, java.util.function.Predicate<Line> locked, java.util.function.Predicate<Line> takenDown) {
        List<Line> held = new ArrayList<>();
        for (Line l : now) if (locked.test(l)) held.add(l);
        List<Line> out = new ArrayList<>();
        for (Line s : snap) {
            if (held.contains(s)) {
                if (!out.contains(s)) out.add(s);
                continue;
            }
            Line r = s;
            if (s.built()) {
                if (takenDown.test(s)) r = s.asPlanned();
            } else if (locked.test(s)) continue;
            boolean clash = false;
            for (Line h : held) clash |= !LineLevels.apart(r, h, LineLevels.cell(h, r.x0(), r.z0())[0], LineLevels.cell(h, r.x0(), r.z0())[1], levels) && sharedCells(r, h) >= Math.min(2, cells(r));
            if (!clash) out.add(r);
        }
        for (Line h : held) if (!out.contains(h)) out.add(h);
        return out;
    }

    /** @return how many cells two straight (axis or 45°) segments share */
    public static int sharedCells(Line a, Line b) {
        java.util.Set<Long> on = new java.util.HashSet<>();
        int n = cells(a), dx = Integer.signum(a.x1() - a.x0()), dz = Integer.signum(a.z1() - a.z0());
        for (int i = 0; i < n; i++) on.add(cell(a.x0() + dx * i, a.z0() + dz * i));
        int m = cells(b), ex = Integer.signum(b.x1() - b.x0()), ez = Integer.signum(b.z1() - b.z0()), k = 0;
        for (int i = 0; i < m; i++) if (on.contains(cell(b.x0() + ex * i, b.z0() + ez * i))) k++;
        return k;
    }

    /** @return a segment's length in cells, both ends included */
    public static int cells(Line l) {
        return Math.max(Math.abs(l.x1() - l.x0()), Math.abs(l.z1() - l.z0())) + 1;
    }

    /**
     * A move that keeps every run whole: the delta nearest (dx, dz), within {@code max} of it, for which each segment
     * whose length changes and that has joints at both ends is still filled exactly by its straights (a segment with
     * a free end is re-fitted afterwards, {@link #refitFree}).
     *
     * @param offs per segment, the cells its joints / caps take at {start, end}; @param lens per segment, its straights
     * @return {dx, dz} to use, or null when no position within reach fits
     */
    public static int[] fitMove(List<Line> lines, List<int[]> points, int dx, int dz, java.util.function.Predicate<Line> locked, List<int[]> offs,
                                List<int[]> lens, int max) {
        List<int[]> cand = new ArrayList<>();
        for (int ex = dx - max; ex <= dx + max; ex++) for (int ez = dz - max; ez <= dz + max; ez++) cand.add(new int[]{ex, ez});
        cand.sort(java.util.Comparator.comparingInt(c -> Math.abs(c[0] - dx) + Math.abs(c[1] - dz)));
        for (int[] c : cand) {
            List<Line> m = move(lines, points, c[0], c[1], locked);
            if (m != null && allFit(lines, m, offs, lens)) return c;
        }
        return null;
    }

    /** @return true when every segment of {@code after} whose length changed and whose both ends are joints fits exactly */
    public static boolean allFit(List<Line> before, List<Line> after, List<int[]> offs, List<int[]> lens) {
        java.util.Map<Long, Integer> ends = endCounts(after);
        for (int i = 0; i < after.size() && i < before.size(); i++) {
            Line a = after.get(i);
            if (cells(a) == cells(before.get(i)) || i >= offs.size() || i >= lens.size()) continue;
            boolean fixed = ends.getOrDefault(cell(a.x0(), a.z0()), 0) > 1 && ends.getOrDefault(cell(a.x1(), a.z1()), 0) > 1;
            if (fixed && !LineSnap.exact(cells(a), offs.get(i)[0], offs.get(i)[1], lens.get(i))) return false;
        }
        return true;
    }

    /**
     * Re-fits segments with a free end so their straights fill them exactly: that end moves to the nearest length that
     * fits, growing by preference (up to {@code max}), else shrinking (never below one straight).
     *
     * @param which the segments to re-fit (indices)
     */
    public static List<Line> refitFree(List<Line> lines, java.util.Collection<Integer> which, List<int[]> offs, List<int[]> lens,
                                       java.util.function.Predicate<Line> locked, int max) {
        List<Line> out = new ArrayList<>(lines);
        java.util.Map<Long, Integer> ends = endCounts(lines);
        for (int i : which) {
            if (i < 0 || i >= out.size() || i >= offs.size() || i >= lens.size() || locked.test(out.get(i))) continue;
            Line l = out.get(i);
            boolean free1 = ends.getOrDefault(cell(l.x1(), l.z1()), 0) == 1, free0 = ends.getOrDefault(cell(l.x0(), l.z0()), 0) == 1;
            if (!free0 && !free1) continue;
            int n = cells(l), o0 = offs.get(i)[0], o1 = offs.get(i)[1];
            if (LineSnap.exact(n, o0, o1, lens.get(i))) continue;
            int grow = LineSnap.extension(n, o0, o1, lens.get(i), max), d = grow;
            if (grow < 0) {
                d = 0;
                for (int s = 1; s < n && d == 0; s++) if (LineSnap.exact(n - s, o0, o1, lens.get(i))) d = -s;
            }
            if (d == 0) continue;
            int dx = Integer.signum(l.x1() - l.x0()), dz = Integer.signum(l.z1() - l.z0());
            out.set(i, free1 ? l.between(l.x0(), l.z0(), l.x1() + dx * d, l.z1() + dz * d) : l.between(l.x0() - dx * d, l.z0() - dz * d, l.x1(), l.z1()));
        }
        return out;
    }

    /** @return the plan without one tool's segments that may still change (built and in-flight ones stay) */
    public static List<Line> clearTool(List<Line> lines, String tool, java.util.function.Predicate<Line> locked) {
        List<Line> out = new ArrayList<>();
        for (Line l : lines) if (!l.tool().equals(tool) || locked.test(l)) out.add(l);
        return out;
    }
}
