package com.volcanicmg.mccitybuilder.planner;

import java.util.List;

/**
 * The joint editor's plain-words fixing mode, pure: how an arm (a run meeting a joint piece) stands, which way its
 * on-screen Left / Right moves it, and the auto-fix pick over the search's ranked fits per joint turn.
 */
public final class JointHelp {
    /** An arm's state: it touches the joint piece, leaves a gap (no contact or a poor match), or would break blocks. */
    public static final int TOUCHING = 0, GAP = 1, BREAKS = 2;

    private JointHelp() {
    }

    /** @return {@link #TOUCHING}, {@link #GAP} or {@link #BREAKS} for an arm's fit */
    public static int armState(boolean destructive, int depth, double match) {
        return destructive ? BREAKS : depth < 0 || match < 0.3 ? GAP : TOUCHING;
    }

    /** @return the worst of the arms' states (the joint's) */
    public static int jointState(int[] arms) {
        int s = TOUCHING;
        for (int a : arms) s = Math.max(s, a);
        return s;
    }

    /**
     * @param out the arm's direction out of the joint (0 east, 1 south, 2 west, 3 north)
     * @return the shift step that moves the arm to the right as seen from its far end looking at the joint
     * (shifts run along +z for east / west arms, +x for north / south ones)
     */
    public static int rightShift(int out) {
        return out == 1 || out == 2 ? 1 : -1;
    }

    /**
     * A run slid over the ground beside its joint piece.
     *
     * @param out the run's direction out of the joint; @param at its {shift, depth, dy}
     * @return the {shift, depth, dy} that put it {@code dx}, {@code dz} blocks from there, not yet {@link #bounded} (a run
     * can't leave the joint piece's side: a depth of -1 is the farthest out)
     */
    public static int[] slid(int out, int[] at, int dx, int dz) {
        int away = switch (out) {
            case 0 -> dx;
            case 1 -> dz;
            case 2 -> -dx;
            default -> -dz;
        };
        return new int[]{at[0] + (out % 2 == 0 ? dz : dx), at[1] - away, at[2]};
    }

    /** @return a run's {shift, depth, dy} within what is stored ({@link PieceLayoutAlign#parseAlign}) */
    public static int[] bounded(int[] at) {
        int shift = at[0], depth = at[1], dy = at[2];
        int m = PieceLayoutAlign.DY_MAX;
        return new int[]{Math.max(-16, Math.min(16, shift)), Math.max(-1, Math.min(32, depth)), Math.max(-m, Math.min(m, dy))};
    }

    /**
     * Where a line first meets a block of a piece: from (px, py, pz) along (vx, vy, vz), in the piece's own cells.
     *
     * @return how far along (0 to 1 of the vector), or -1 when it meets none
     */
    public static double hit(PieceLayout.Grid g, double px, double py, double pz, double vx, double vy, double vz) {
        double[] p = {px, py, pz}, v = {vx, vy, vz};
        int[] n = {g.sx(), g.sy(), g.sz()}, c = new int[3], step = new int[3];
        double t0 = 0, t1 = 1;
        for (int k = 0; k < 3; k++) {
            if (Math.abs(v[k]) < 1e-9) {
                if (p[k] < 0 || p[k] >= n[k]) return -1;
                continue;
            }
            double a = -p[k] / v[k], b = (n[k] - p[k]) / v[k];
            t0 = Math.max(t0, Math.min(a, b));
            t1 = Math.min(t1, Math.max(a, b));
        }
        if (t0 >= t1) return -1;
        // Cell by cell through the box.
        double t = t0;
        double[] next = new double[3];
        for (int k = 0; k < 3; k++) {
            c[k] = Math.max(0, Math.min(n[k] - 1, (int) Math.floor(p[k] + v[k] * (t0 + 1e-9))));
            step[k] = v[k] > 0 ? 1 : -1;
            next[k] = Math.abs(v[k]) < 1e-9 ? Double.MAX_VALUE : (c[k] + (v[k] > 0 ? 1 : 0) - p[k]) / v[k];
        }
        while (true) {
            if (g.id(c[0], c[1], c[2]) > 0) return t;
            int k = next[0] <= next[1] && next[0] <= next[2] ? 0 : next[1] <= next[2] ? 1 : 2;
            t = next[k];
            c[k] += step[k];
            if (t > t1 || c[k] < 0 || c[k] >= n[k]) return -1;
            next[k] += Math.abs(1 / v[k]);
        }
    }

    /**
     * Alignment keys carry no case (an L's left and right share their first arm's keys), so clearing one case's keys
     * must spare those another case of the same joint piece uses at its own turn.
     *
     * @param keys the keys one case would clear; @param usedElsewhere the keys the joint piece's other cases use now
     * @return the keys that may be cleared, in order
     */
    public static List<String> clearable(java.util.Collection<String> keys, java.util.Set<String> usedElsewhere) {
        List<String> out = new java.util.ArrayList<>();
        for (String k : keys) if (!usedElsewhere.contains(k)) out.add(k);
        return out;
    }

    /** @return the index of the first candidate (best first, all safe) that touches, or -1 */
    public static int firstTouching(List<PieceLayout.Fit> ranked) {
        for (int i = 0; i < ranked.size(); i++) if (armState(false, ranked.get(i).depth(), ranked.get(i).match()) == TOUCHING) return i;
        return -1;
    }

    /**
     * @param perTurn per joint turn (null: not laid out), per arm its ranked candidates ({@link PieceLayout#ranked})
     * @return {turn, then per arm the candidate index} for the turn where every arm touches with the most match in
     * all, or null when no turn has all arms touching (the pieces weren't made to join)
     */
    public static int[] autoFix(List<List<List<PieceLayout.Fit>>> perTurn) {
        int[] best = null;
        double bestScore = -1;
        for (int t = 0; t < perTurn.size(); t++) {
            List<List<PieceLayout.Fit>> arms = perTurn.get(t);
            if (arms == null) continue;
            int[] pick = new int[arms.size() + 1];
            pick[0] = t;
            double score = 0;
            boolean all = true;
            for (int a = 0; a < arms.size() && all; a++) {
                int i = firstTouching(arms.get(a));
                all = i >= 0;
                if (all) {
                    pick[a + 1] = i;
                    score += arms.get(a).get(i).match();
                }
            }
            if (all && score > bestScore + 1e-9) {
                best = pick;
                bestScore = score;
            }
        }
        return best;
    }
}
