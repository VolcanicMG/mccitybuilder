package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayout.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutGround.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops.*;

/**
 * Player and built-in joint alignments: the alignment source, hand-placed runs, override keys and the joint settings parsed from them. Pure.
 */
public final class PieceLayoutAlign {
    private PieceLayoutAlign() {
    }

    /** @return the player's alignment for a joint and a straight as placed in the world (a legacy one marked), or null */
    public static int[] alignAt(Grid joint, Grid straight, int d) {
        return align.get(joint, straight, d);
    }

    /**
     * @param jb the joint's box in the world (where a legacy world shift was seen)
     * @return the alignment with a legacy world shift turned into a shift against the joint box ({@link #alignShift}),
     * so it lands where the player saw it in whatever frame the joint is laid out
     */
    public static int[] relAlign(int[] o, int[] c, int d, int[] jb, int width) {
        return !legacy(o) ? o : new int[]{alignShift(c, d, jb, width, o[0]), o[1]};
    }

    /**
     * {@link #fit} with the player's alignment given ({@link #parseAlign}'s array against the joint box, or null) instead
     * of looked up. A destructive one is skipped, unless it is the player's and marked {@link #OVERLAP} (chosen in the
     * editor): that one is kept, its fit marked {@link Fit#overlap}. A built-in never breaks blocks.
     */
    public static Fit fitWith(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int maxShift, int[] player, int[] builtIn) {
        for (int k = 0; k < 2; k++) {
            int[] o = k == 0 ? player : builtIn;
            if (o == null) continue;
            int os = worldShift(c, d, jb, width, o[0]), dy = dy(o);
            boolean hurts = destructiveAt(c, d, jb, joint, straight, width, run, os, o[1], dy);
            if (hurts && (k == 1 || !overlap(o))) continue;
            Fit f = fitAt(c, d, jb, joint, straight, width, run, os, o[1], dy);
            return hurts ? new Fit(f.off(), f.shift(), f.match(), f.depth(), f.dy(), true) : f;
        }
        // The result depends only on the pieces and the joint box relative to the joint cell, never on where it is.
        FitKey k = new FitKey(joint, straight, d, width, run, maxShift, jb[0] - c[0], jb[1] - c[1], jb[2] - c[0], jb[3] - c[1]);
        Fit f = FITS.get(k);
        if (f == null) {
            if (FITS.size() > 50_000) FITS.clear();
            f = fitNow(c, d, jb, joint, straight, width, run, maxShift);
            FITS.put(k, f);
        }
        return f;
    }

    /**
     * @return a run's world shift from an alignment's: the run box's right-hand edge (looking along {@code d}) less the
     * joint box's, so a setting holds however the shape is turned (the boxes' centring isn't symmetric)
     */
    public static int worldShift(int[] c, int d, int[] jb, int width, int rel) {
        int lat = d % 2 == 0 ? 1 : 0, cl = c[lat];
        return d == 0 || d == 3 ? rel - cl - width / 2 + jb[lat + 2] : jb[lat] - cl + (width - 1) / 2 - rel;
    }

    /** @return an alignment's shift for a run's world shift (the inverse of {@link #worldShift}) */
    public static int alignShift(int[] c, int d, int[] jb, int width, int shift) {
        int lat = d % 2 == 0 ? 1 : 0, cl = c[lat];
        return d == 0 || d == 3 ? shift + cl + width / 2 - jb[lat + 2] : jb[lat] - cl + (width - 1) / 2 - shift;
    }

    /** Player-set alignments (the joint alignment editor): for a joint and a straight as placed and the run's direction. */
    public interface AlignSource {
        /** @return {@link #parseAlign}'s array (the shift a {@link #worldShift}), or null */
        int[] get(Grid joint, Grid straight, int d);
    }

    static AlignSource align = (j, s, d) -> null;

    /** Sets where player alignments come from (the client's per-pack overrides). */
    public static void setAlign(AlignSource a) {
        align = a == null ? (j, s, d) -> null : a;
    }

    /**
     * A run placed by hand: sideways by {@code shift}, butting on the joint's layer {@code depth} from its face
     * inward (-1 = at the joint's box), with the match of the two visible cross-sections there (0 when under half the
     * run's cells meet a block).
     */
    public static Fit fitAt(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int shift, int depth) {
        return fitAt(c, d, jb, joint, straight, width, run, shift, depth, 0);
    }

    /** {@link #fitAt} with the run's end piece {@code dy} blocks over the joint's level (its cross-section matched that much higher). */
    public static Fit fitAt(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int shift, int depth, int dy) {
        int si = straight.inset((d + 2) % 4), edge = reach(c, d, jb), ref = d % 2 == 0 ? c[1] : c[0];
        if (depth < 0) return new Fit(edge, shift, 0, -1, dy, false);
        int[] sbox0 = boxes(c, d, edge, List.of(run), width, 0).get(0);
        int ja = (d % 2 == 0 ? jb[1] : jb[0]) - ref, sa = (d % 2 == 0 ? sbox0[1] : sbox0[0]) - ref;
        Set<Long> S = visible(straight.profile((d + 2) % 4, si, sa, false), straight);
        int layers = d % 2 == 0 ? joint.sx() : joint.sz();
        Set<Long> J = depth < layers ? visible(joint.profile(d, depth, ja, false), joint) : Set.of();
        // A profile cell's y is its bits from 16 up ({@link PieceLayout#profile}).
        int sh = shift + dy * 65536, hit = 0;
        for (long v : S) if (J.contains(v + sh)) hit++;
        // Under half the run's cells meeting a block isn't a joint (as in the search).
        double m = hit * 2 < S.size() ? 0 : jaccard(J, S, sh);
        return new Fit(edge - depth - si, shift, m, depth, dy, false);
    }

    /**
     * How well a run the contact search missed still lines up with the joint, seen along the run: the joint's near
     * layers and the run's first ones (each as deep as the run is wide) laid over each other. Sparse pieces (stakes,
     * posts) never fill half of one layer, so the search finds no contact even where they continue the joint's line.
     *
     * @return the smaller of the share of the run's end the joint covers and the share of the joint's face within the
     * run's span the run covers (0 to 1; 0.5 or more: it lines up); 0 when two or more layers of air lie between them
     */
    public static double lineUp(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int shift) {
        return lineUp(c, d, jb, joint, straight, width, run, shift, 0);
    }

    /** {@link #lineUp} with the run's end piece {@code dy} blocks over the joint's level. */
    public static double lineUp(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int shift, int dy) {
        int si = straight.inset((d + 2) % 4), edge = reach(c, d, jb), ref = d % 2 == 0 ? c[1] : c[0];
        int[] sbox0 = boxes(c, d, edge, List.of(run), width, 0).get(0);
        int ja = (d % 2 == 0 ? jb[1] : jb[0]) - ref, sa = (d % 2 == 0 ? sbox0[1] : sbox0[0]) - ref;
        int jl = d % 2 == 0 ? joint.sx() : joint.sz(), sl = d % 2 == 0 ? straight.sx() : straight.sz();
        Set<Long> S = new java.util.HashSet<>(), J = new java.util.HashSet<>();
        for (int i = si; i < Math.min(sl, si + Math.max(1, width)); i++)
            for (long v : visible(straight.profile((d + 2) % 4, i, sa, false), straight)) S.add(v + shift + dy * 65536L);
        if (S.isEmpty()) return 0;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (long v : S) {
            lo = Math.min(lo, (int) (v & 0xFFFF));
            hi = Math.max(hi, (int) (v & 0xFFFF));
        }
        // The air along the run: the joint's empty layers (within the run's span) and the run's before their first blocks.
        int jFirst = -1, sFirst = -1;
        for (int i = 0; i < jl && jFirst < 0; i++)
            for (long v : visible(joint.profile(d, i, ja, false), joint)) if ((v & 0xFFFF) >= lo && (v & 0xFFFF) <= hi) jFirst = i;
        for (int i = 0; i < sl && sFirst < 0; i++) if (!visible(straight.profile((d + 2) % 4, i, sa, false), straight).isEmpty()) sFirst = i;
        if (jFirst < 0 || sFirst < 0 || jFirst + sFirst > 1) return 0;
        for (int i = jFirst; i < Math.min(jl, jFirst + Math.max(1, width)); i++)
            for (long v : visible(joint.profile(d, i, ja, false), joint)) if ((v & 0xFFFF) >= lo && (v & 0xFFFF) <= hi) J.add(v);
        if (J.isEmpty()) return 0;
        int hit = 0;
        for (long v : S) if (J.contains(v)) hit++;
        return Math.min((double) hit / S.size(), (double) hit / J.size());
    }

    /**
     * Whether a run placed by hand ({@link #fitAt}) leaves a through-opening between itself and the joint piece: a whole
     * slice across the run's axis with no block at all, between where the joint ends and the run begins. For a wall
     * that is air from the base to the top across its whole thickness (a hole you could see or walk through); for a
     * road a break in the walkable surface across its whole width. A gap in trim, a berm, a kerb or a parapet only
     * leaves blocks in every slice, so it is no opening.
     */
    public static boolean openingAt(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int shift, int depth, boolean road) {
        return openingAt(c, d, jb, joint, straight, width, run, shift, depth, 0, road);
    }

    /** {@link #openingAt} with the run's end piece {@code dy} blocks over the joint's level. */
    public static boolean openingAt(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int shift, int depth, int dy, boolean road) {
        Fit f = fitAt(c, d, jb, joint, straight, width, run, shift, depth, dy);
        int[] bx = boxes(c, d, f.off(), List.of(run), width, shift).get(0);
        return opening(joint, jb[0], jb[1], straight, bx[0], bx[1], d, road, dy);
    }

    /**
     * @param jx the joint grid's world x, @param jz its z (its ground layer at world y 0); @param sx @param sz the same for the straight
     * @param d  the run's direction from the joint (0 east, 1 south, 2 west, 3 north)
     * @param road the band that counts is the road surface (y -2..1 around the ground) instead of everything above the ground
     * @return whether at least one whole slice across the axis lies between the joint's last block toward the run and the run's first, empty
     */
    public static boolean opening(Grid joint, int jx, int jz, Grid straight, int sx, int sz, int d, boolean road) {
        return opening(joint, jx, jz, straight, sx, sz, d, road, 0);
    }

    /** {@link #opening} with the straight {@code dy} blocks over the joint's level. */
    public static boolean opening(Grid joint, int jx, int jz, Grid straight, int sx, int sz, int d, boolean road, int dy) {
        boolean alongX = d % 2 == 0, plus = d == 0 || d == 1;
        int lift = road ? surfaceLift(straight) : 0;
        int[] j = bandExtent(joint, alongX ? jx : jz, alongX, road, lift, 0), s = bandExtent(straight, alongX ? sx : sz, alongX, road, lift, dy);
        if (j == null || s == null) return false;
        return plus ? s[0] - j[1] > 1 : j[0] - s[1] > 1;
    }

    /**
     * @return how far a road's walking surface stands above the usual band's top (y -2..1 around the ground): 0 for a road on the ground, more
     * for a raised walkway (the treehouse styles' decks on stilts), whose posts alone would otherwise be counted as the road
     */
    static int surfaceLift(Grid g) {
        int best = 0, surface = 0;
        for (int y = 0; y < g.sy(); y++) {
            int n = 0;
            for (int z = 0; z < g.sz(); z++)
                for (int x = 0; x < g.sx(); x++) if (g.id(x, y, z) > 0) n++;
            int wy = y - g.ground();
            if (wy >= -2 && n >= best && n > 0) {
                best = n;
                surface = wy;
            }
        }
        return surface > 1 ? surface + 1 : 0;
    }

    /**
     * @param dy the piece's height over the band's ground
     * @return {min, max} along the axis of the blocks in the counted band (world y from the ground: all above it, or the road surface's, {@code lift} higher), or null for none
     */
    static int[] bandExtent(Grid g, int origin, boolean alongX, boolean road, int lift, int dy) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int y = 0; y < g.sy(); y++) {
            int wy = y - g.ground() + dy;
            if (road ? wy < -2 + lift || wy > 1 + lift : wy < 0) continue;
            for (int z = 0; z < g.sz(); z++)
                for (int x = 0; x < g.sx(); x++)
                    if (g.id(x, y, z) > 0) {
                        int p = origin + (alongX ? x : z);
                        lo = Math.min(lo, p);
                        hi = Math.max(hi, p);
                    }
        }
        return lo > hi ? null : new int[]{lo, hi};
    }

    /** @return true when a run placed by hand ({@link #fitAt}) would clear or replace a block of the joint in either build order */
    public static boolean destructiveAt(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int shift, int depth) {
        return destructiveAt(c, d, jb, joint, straight, width, run, shift, depth, 0);
    }

    /** {@link #destructiveAt} with the run's end piece {@code dy} blocks over the joint's level. */
    public static boolean destructiveAt(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int shift, int depth, int dy) {
        Fit f = fitAt(c, d, jb, joint, straight, width, run, shift, depth, dy);
        int[] bx = boxes(c, d, f.off(), List.of(run), width, shift).get(0);
        return destructive(joint, jb[0], -joint.ground(), jb[1], straight, bx[0], -straight.ground() + dy, bx[1]);
    }

    /**
     * @return the override key of an alignment: the joint piece and its turn relative to the run's direction, the
     * straight and its turn relative to it (which side faces out), so the same setting holds wherever and however the
     * shape is turned
     */
    public static String alignKey(String jointPath, int jointTurns, String straightPath, int straightTurns, int d) {
        int o = normOrient(jointTurns);
        return "align|" + jointPath + "|" + Math.floorMod((o & 3) - d, 4) + (mirrorOf(o) ? "m" : "") + "|" + straightPath + "|" + Math.floorMod(straightTurns - d, 4);
    }

    /** A joint configuration's override key and the quarter turns taking the shape to the key's (least) rotation. */
    public record JointKey(String key, int rot) {
    }

    /**
     * @param outs each line's direction out of the joint; @param straightTurns each line's straight as placed
     * @param symmetric per line, its straight is the same turned 180° (its turns then count modulo 2), or null
     * @return the override key of a joint configuration: the joint piece and every line's out and straight (path,
     * turns), relative to the rotation whose key sorts first, so it holds however the shape is turned
     */
    public static JointKey jointKey(String jointPath, int[] outs, String[] straightPaths, int[] straightTurns, boolean[] symmetric) {
        String best = null;
        int rot = 0;
        for (int r = 0; r < 4; r++) {
            List<String> e = new java.util.ArrayList<>();
            for (int q = 0; q < outs.length; q++)
                e.add(Math.floorMod(outs[q] - r, 4) + ":" + straightPaths[q] + ":" + Math.floorMod(straightTurns[q] - r, 4) % (symmetric != null && symmetric[q] ? 2 : 4));
            e.sort(null);
            String k = "joint|" + jointPath + "|" + String.join(",", e);
            if (best == null || k.compareTo(best) < 0) {
                best = k;
                rot = r;
            }
        }
        return new JointKey(best, rot);
    }

    /** A joint set by hand for one configuration: its orientation (turn, {@link #MIRROR} when mirrored), and per line (as given) {shift, depth} ({@link #fit}) or null. */
    public record JointFix(int turn, int[][] runs) {
    }

    /**
     * Only the exact configuration is affected (the per-run settings never reach other joints or the turn search).
     * Value: the turn in the key's rotation, then per run "out:shift,depth" with the out in that rotation. A player's
     * run alignment ({@link #alignKey}) for this configuration under some turn keeps that turn (it was set for it) and
     * the setting's runs step aside.
     *
     * @param playerAligned whether the player has an alignment saved (or drafted) under a key
     * @return the joint's setting ({@code lookup} by {@link #jointKey}), or null
     */
    public static JointFix jointFix(java.util.function.Function<String, String> lookup, java.util.function.Predicate<String> playerAligned, String jointPath,
                                    int[] outs, String[] straightPaths, int[] straightTurns, boolean[] symmetric) {
        JointKey k = jointKey(jointPath, outs, straightPaths, straightTurns, symmetric);
        String v = lookup.apply(k.key());
        if (v == null) return null;
        // A turn alone (what the joint editor saves): that turn, the player's alignments for it apply.
        String[] only = v.trim().split("\\s+");
        if (only.length == 1)
            try {
                return new JointFix(orient(parseTurn(only[0]), k.rot()), new int[outs.length][]);
            } catch (NumberFormatException e) {
                return null;
            }
        for (int t : ORIENTS)
            for (int q = 0; q < outs.length; q++)
                if (playerAligned.test(alignKey(jointPath, t, straightPaths[q], straightTurns[q], outs[q]))) return new JointFix(t, new int[outs.length][]);
        try {
            String[] f = v.trim().split("\\s+");
            int[][] runs = new int[outs.length][];
            for (int i = 1; i < f.length; i++) {
                int o = Math.floorMod(Integer.parseInt(f[i].substring(0, f[i].indexOf(':'))) + k.rot(), 4);
                for (int q = 0; q < outs.length; q++) if (outs[q] == o) runs[q] = parseAlign(f[i].substring(f[i].indexOf(':') + 1));
            }
            return new JointFix(orient(parseTurn(f[0]), k.rot()), runs);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * @param turn an orientation chosen by hand (quarter turns, {@link #MIRROR} when mirrored)
     * @return a joint setting's value for it: the turn in the key's rotation, "m" after it when mirrored ({@link #jointFix} reads it back)
     */
    public static String jointValue(int turn, int keyRot) {
        int o = orient(normOrient(turn), -keyRot);
        return (o & 3) + (mirrorOf(o) ? "m" : "");
    }

    /** @return a joint setting's turn ("2", or "2m" mirrored) as an orientation; NumberFormatException when damaged */
    static int parseTurn(String v) {
        boolean m = v.endsWith("m");
        int t = Integer.parseInt(m ? v.substring(0, v.length() - 1) : v);
        if (t < 0 || t > 3) throw new NumberFormatException(v);
        return t | (m ? MIRROR : 0);
    }

    /** An alignment's flag ({@link #parseAlign}): the player saved it knowing it breaks the joint's blocks. */
    public static final int OVERLAP = 1;
    /** How far the editor moves a run's end piece up or down from the joint's level. */
    public static final int DY_MAX = 8;

    /**
     * Values: "shift,depth" (what every version reads), "shift,depth[,dy][,o]" (the end piece {@code dy} blocks over
     * the joint's level; o = a deliberate overlap), "shift,depth,w" (a world shift saved before shifts were stored
     * relative to the joint box, {@link PieceSets#loadOverrides}).
     *
     * @return {shift, depth}, {shift, depth, dy, flags ({@link #OVERLAP})}, {shift, depth, 1} for "w" ({@link #legacy}), or null when damaged
     */
    public static int[] parseAlign(String v) {
        try {
            String[] f = v.split(",");
            int s = Integer.parseInt(f[0].trim()), dp = Integer.parseInt(f[1].trim());
            if (Math.abs(s) > 16 || dp < -1 || dp > 32) return null;
            if (f.length == 3 && f[2].trim().equals("w")) return new int[]{s, dp, 1};
            if (f.length == 2) return new int[]{s, dp};
            int i = 2, dy = 0, flags = 0;
            if (!f[i].trim().equals("o")) dy = Integer.parseInt(f[i++].trim());
            if (i < f.length && f[i].trim().equals("o")) {
                flags |= OVERLAP;
                i++;
            }
            return i != f.length || Math.abs(dy) > DY_MAX ? null : new int[]{s, dp, dy, flags};
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** @return an alignment's value ({@link #parseAlign}'s inverse): plain "shift,depth" when it has no dy and no overlap, so older versions read it */
    public static String alignValue(int shift, int depth, int dy, boolean overlap) {
        return shift + "," + depth + (dy != 0 ? "," + dy : "") + (overlap ? ",o" : "");
    }

    /** @return whether a {@link #parseAlign} result is a legacy world shift */
    public static boolean legacy(int[] o) {
        return o != null && o.length == 3;
    }

    /** @return a {@link #parseAlign} result's end-piece height over the joint (0 when it has none) */
    public static int dy(int[] o) {
        return o != null && o.length > 3 ? o[2] : 0;
    }

    /** @return whether a {@link #parseAlign} result is a deliberate overlap */
    public static boolean overlap(int[] o) {
        return o != null && o.length > 3 && (o[3] & OVERLAP) != 0;
    }
}
