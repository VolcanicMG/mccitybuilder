package com.volcanicmg.mccitybuilder.planner;

import com.volcanicmg.mccitybuilder.planner.Plan.Line;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Roads and walls below the surface: a segment with a {@link Line#near} level follows the floor it was drawn on from
 * cell to cell instead of the top of the land, and only meets segments at about its own level. Pure; a level is the
 * first free y over the floor, as everywhere in the layout.
 */
public final class LineLevels {
    /** Whether a block counts as floor. */
    public interface Solid {
        boolean at(int x, int y, int z);
    }

    /** The level of a segment at a cell (the client: {@code near} segments by their profile, others the land's top). */
    public interface At {
        int level(Line l, int x, int z);
    }

    /** Highest step up and deepest drop followed from one cell to the next: more is rock to go through or a gap to bridge. */
    public static final int UP = 3, DROP = 4;
    /** Segments whose levels at a cell differ by more than this don't meet there. */
    public static final int APART = 4;

    private LineLevels() {
    }

    /** @return the floor level at (x, z) coming from level {@code from} beside it; {@code from} itself through rock or over a gap */
    public static int step(Solid s, int x, int z, int from) {
        if (s.at(x, from, z)) {
            for (int u = 1; u <= UP; u++) if (!s.at(x, from + u, z)) return from + u;
            return from;
        }
        for (int d = 0; d <= DROP; d++) if (s.at(x, from - d - 1, z)) return from - d;
        return from;
    }

    /** @return the floor level at (x, z) followed cell by cell from level {@code y} at (x0, z0), along x first */
    public static int walk(Solid s, int x0, int z0, int y, int x, int z) {
        while (x0 != x || z0 != z) {
            if (x0 != x) x0 += Integer.signum(x - x0);
            else z0 += Integer.signum(z - z0);
            y = step(s, x0, z0, y);
        }
        return y;
    }

    /** @return the floor level per cell from the segment's start to its end */
    public static int[] profile(Line l, Solid s) {
        int n = Math.max(Math.abs(l.x1() - l.x0()), Math.abs(l.z1() - l.z0())), dx = Integer.signum(l.x1() - l.x0()), dz = Integer.signum(l.z1() - l.z0());
        int[] out = new int[n + 1];
        int y = l.near();
        for (int k = 0; k <= n; k++) out[k] = y = step(s, l.x0() + dx * k, l.z0() + dz * k, y);
        return out;
    }

    /** @return the index on the segment (0 its start) of the cell nearest (x, z) */
    public static int nearest(Line l, int x, int z) {
        int n = Math.max(Math.abs(l.x1() - l.x0()), Math.abs(l.z1() - l.z0())), dx = Integer.signum(l.x1() - l.x0()), dz = Integer.signum(l.z1() - l.z0());
        int k = dx != 0 && dz != 0 ? ((x - l.x0()) * dx + (z - l.z0()) * dz) / 2 : (x - l.x0()) * dx + (z - l.z0()) * dz;
        return Math.max(0, Math.min(n, k));
    }

    /** @return the segment's cell nearest (x, z) */
    public static int[] cell(Line l, int x, int z) {
        int k = nearest(l, x, z);
        return new int[]{l.x0() + Integer.signum(l.x1() - l.x0()) * k, l.z0() + Integer.signum(l.z1() - l.z0()) * k};
    }

    /** @return true when two segments pass (x, z) at different levels; never for two on the surface */
    public static boolean apart(Line a, Line b, int x, int z, At at) {
        return (a.near() != Plan.NO_BASE || b.near() != Plan.NO_BASE) && Math.abs(at.level(a, x, z) - at.level(b, x, z)) > APART;
    }

    /**
     * @return per segment the group it is laid out with: 0 every surface segment and what meets one at its own level,
     * then one per set of others meeting each other
     */
    public static int[] groups(List<Line> lines, At at) {
        int n = lines.size();
        int[] g = new int[n];
        for (int i = 0; i < n; i++) g[i] = lines.get(i).near() == Plan.NO_BASE ? 0 : i + 1;
        Map<Long, java.util.List<Integer>> ends = new HashMap<>();
        for (int i = 0; i < n; i++) for (int[] e : lines.get(i).ends()) ends.computeIfAbsent(Plan.cell(e[0], e[1]), k -> new java.util.ArrayList<>()).add(i);
        for (var en : ends.entrySet())
            for (int i : en.getValue())
                for (int j : en.getValue()) {
                    if (g[i] == g[j] || apart(lines.get(i), lines.get(j), Plan.cellX(en.getKey()), Plan.cellZ(en.getKey()), at)) continue;
                    int from = Math.max(g[i], g[j]), to = Math.min(g[i], g[j]);
                    for (int k = 0; k < n; k++) if (g[k] == from) g[k] = to;
                }
        return g;
    }
}
