package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayout.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutGround.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops.*;

/**
 * Where a run meets a joint piece's real face: the memoised joint fit and face scores, which turn a joint takes and how its runs move. Pure.
 */
public final class PieceLayoutJoints {
    private PieceLayoutJoints() {
    }

    /** {@link #fit} without the cache (the self-check compares the two). */
    public static Fit fitNow(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int maxShift) {
        int si = straight.inset((d + 2) % 4), edge = reach(c, d, jb), ref = d % 2 == 0 ? c[1] : c[0];
        int[] sbox0 = boxes(c, d, edge, List.of(run), width, 0).get(0);
        int ja = (d % 2 == 0 ? jb[1] : jb[0]) - ref, sa = (d % 2 == 0 ? sbox0[1] : sbox0[0]) - ref;
        Set<Long> S = visible(straight.profile((d + 2) % 4, si, sa, false), straight);
        int layers = d % 2 == 0 ? joint.sx() : joint.sz();
        List<Set<Long>> J = new ArrayList<>();
        Set<Long> fullest = Set.of();
        for (int i = 0; i < layers; i++) {
            J.add(visible(joint.profile(d, i, ja, false), joint));
            if (J.get(i).size() > fullest.size()) fullest = J.get(i);
        }
        double cj = centre(fullest), cs = S.isEmpty() ? cj : centre(S);
        Fit best = null;
        double bestOff = 0;
        for (int s = -maxShift; s <= maxShift; s++) {
            double off = Math.abs(cj - cs - s);
            Fit f = new Fit(edge, s, 0, -1);
            for (int i = 0; i < layers && !S.isEmpty(); i++) {
                int hit = 0;
                for (long v : S) if (J.get(i).contains(v + s)) hit++;
                if (hit * 2 < S.size()) continue;
                int[] bx = boxes(c, d, edge - i - si, List.of(run), width, s).get(0);
                if (i + si == 0 || !(jointFirst ? destructiveAfter(joint, jb[0], -joint.ground(), jb[1], straight, bx[0], -straight.ground(), bx[1])
                        : destructive(joint, jb[0], -joint.ground(), jb[1], straight, bx[0], -straight.ground(), bx[1])))
                    f = new Fit(edge - i - si, s, jaccard(J.get(i), S, s), i);
                break;
            }
            if (better(f, off, best, bestOff)) {
                best = f;
                bestOff = off;
            }
        }
        if (best != null && best.depth() < 0) best = new Fit(edge, noContactShift(d, ja, sa, joint, straight, width, best.shift()), 0, -1);
        Fit tip = best == null || best.match() >= TIP_BELOW ? null : tipFit(c, d, jb, joint, straight, width, run);
        return tip == null ? best : tip;
    }

    // A run meeting a flat corner worse than this is tried on the corner's tip.
    private static final double TIP_BELOW = 0.75;

    /** @return whether the piece is only a deck (a road corner's surface, no railing or wall): it is met at its tips or not at all */
    static boolean flat(Grid g) {
        return g.sy() <= 3;
    }

    /**
     * A flat road corner's arm narrower than the road (Sword and Kingdom's crescent: 3-wide tips on a 5-wide road) never
     * holds half the run's cells at its tip, so the search ran the road on to where the bend is wide enough. The road
     * belongs at the tip, its outer edge running on into the outside of the bend (Ethan's pick over centred: one long line
     * unbroken instead of a step on both sides); a road no wider than the tip is centred on it.
     *
     * @return the run butting on the corner's first layer so; null when the joint isn't a flat
     * corner open toward {@code d}, or the run can't stand there
     */
    static Fit tipFit(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run) {
        if (!flat(joint) || (cornerSides(joint) & 1 << d) == 0) return null;
        int si = straight.inset((d + 2) % 4), edge = reach(c, d, jb), ref = d % 2 == 0 ? c[1] : c[0];
        int[] sbox0 = boxes(c, d, edge, List.of(run), width, 0).get(0);
        int ja = (d % 2 == 0 ? jb[1] : jb[0]) - ref, sa = (d % 2 == 0 ? sbox0[1] : sbox0[0]) - ref;
        Set<Long> S = visible(straight.profile((d + 2) % 4, si, sa, false), straight), J = visible(joint.profile(d, 0, ja, false), joint);
        if (S.isEmpty() || J.isEmpty()) return null;
        int[] j = span(J), r = span(S);
        // The bend's outside is the side away from the corner's other arm.
        int other = cornerSides(joint) & ~(1 << d);
        int s = r[1] - r[0] <= j[1] - j[0] ? Math.floorDiv(j[0] + j[1] - r[0] - r[1], 2) : (other & 3) != 0 ? j[0] - r[0] : j[1] - r[1];
        double m = contact(J, S, s, true);
        if (m == 0 || destructiveAt(c, d, jb, joint, straight, width, run, s, 0)) return null;
        return new Fit(edge - si, s, m, 0);
    }

    // The least and the greatest lateral coordinate of a profile.
    private static int[] span(Set<Long> p) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (long v : p) {
            lo = Math.min(lo, (int) (v & 0xFFFF));
            hi = Math.max(hi, (int) (v & 0xFFFF));
        }
        return new int[]{lo, hi};
    }

    /**
     * How well a run's end {@code S} (moved by {@code shift}) meets the joint's layer {@code J}: their Jaccard match, 0 when under half
     * the run's cells meet a block. On a flat corner the narrower of the two decides, by the share of it that is met.
     */
    static double contact(Set<Long> J, Set<Long> S, int shift, boolean flat) {
        int hit = 0;
        for (long v : S) if (J.contains(v + shift)) hit++;
        int least = flat ? Math.min(S.size(), J.size()) : S.size();
        if (least == 0 || hit * 2 < least) return 0;
        return flat ? (double) hit / least : jaccard(J, S, shift);
    }

    // Per joint grid, the open sides of a corner (0: no corner, or unclear).
    private static final java.util.Map<Grid, Integer> CORNERS = new java.util.HashMap<>();

    /** @return a corner's two open sides as seen from above (bits 1 east, 2 south, 4 west, 8 north), or 0 when its shape reads as anything else */
    public static int cornerSides(Grid joint) {
        Integer v = CORNERS.get(joint);
        if (v == null) {
            if (CORNERS.size() > 5_000) CORNERS.clear();
            int s = PieceSets.shape(joint, true);
            v = PieceSets.shapeRole(s) == PieceSets.Role.CORNER ? s & 15 : 0;
            CORNERS.put(joint, v);
        }
        return v;
    }

    /**
     * A flat road corner whose shape is plain from above stands with its open sides toward the runs. Contact alone took
     * Sword and Kingdom's crescent the wrong way round: the back of its bend is a longer edge than its tips.
     *
     * @param unturned the corner piece at turn 0
     * @return the turn, or -1 when the shape doesn't say
     */
    public static int shapeTurn(Grid unturned, List<Integer> outs) {
        int s = flat(unturned) ? cornerSides(unturned) : 0, want = 0;
        for (int o : outs) want |= 1 << o;
        for (int k = 0; s != 0 && k < 4; k++) if (((s << k | s >> 4 - k) & 15) == want) return k;
        return -1;
    }

    /**
     * The search's candidates for one run, best first: the automatic pick ({@link #fitNow}, when safe), then every other safe
     * (non-destructive) {shift within ±maxShift, contact layer} that meets the joint, by match, then the shallowest
     * contact, then the smallest shift. The joint editor's "try next best" steps through it.
     *
     * @param limit the most candidates to return
     */
    public static List<Fit> ranked(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int maxShift, int limit) {
        List<Fit> all = new ArrayList<>();
        Fit auto = fitNow(c, d, jb, joint, straight, width, run, maxShift);
        int layers = d % 2 == 0 ? joint.sx() : joint.sz();
        for (int s = -maxShift; s <= maxShift; s++)
            for (int i = 0; i < layers; i++) {
                Fit f = fitAt(c, d, jb, joint, straight, width, run, s, i);
                if (f.match() > 0 && !destructiveAt(c, d, jb, joint, straight, width, run, s, i)) all.add(f);
            }
        all.sort(java.util.Comparator.comparingDouble((Fit f) -> -f.match()).thenComparingInt(Fit::depth).thenComparingInt(f -> Math.abs(f.shift())).thenComparingInt(Fit::shift));
        List<Fit> out = new ArrayList<>();
        // The automatic pick leads unless it would break blocks (fitNow doesn't check every no-contact shift).
        if (!destructiveAt(c, d, jb, joint, straight, width, run, auto.shift(), auto.depth())) out.add(auto);
        for (Fit f : all) if (out.size() < limit && !(f.shift() == auto.shift() && f.depth() == auto.depth())) out.add(f);
        return out;
    }

    /**
     * A run that touches the joint nowhere (lamps or posts whose air would clear each other): its lateral span stays
     * within the joint's (its arms never overhang the joint's outer edges); centred, unless the joint's outer face
     * continues the straight's very end clearly better at another shift (half its blocks or more). A joint more than
     * two cells wider than the run (a tower) keeps the run on its centre line.
     *
     * @param ja the joint's lateral start and {@code sa} the run's at shift 0 (relative to the joint cell)
     * @param centred the shift that centres the run on the joint's fullest layer
     */
    static int noContactShift(int d, int ja, int sa, Grid joint, Grid straight, int width, int centred) {
        int jl = d % 2 == 0 ? joint.sz() : joint.sx();
        int lo = width <= jl ? ja - sa : ja + jl - width - sa, hi = width <= jl ? ja + jl - width - sa : ja - sa;
        int base = Math.max(lo, Math.min(hi, centred));
        if (jl - width > 2) return base;
        // The straight's very end (its trim inset may stand on a lamp post, not the road's cross-section).
        Set<Long> J = visible(joint.profile(d, 0, ja, true), joint), S = visible(straight.profile((d + 2) % 4, 0, sa, true), straight);
        double bj = jaccard(J, S, base);
        int at = base;
        for (int s = lo; s <= hi; s++) {
            double j = jaccard(J, S, s);
            if (j > bj + 0.1 && j >= 0.8) {
                bj = j;
                at = s;
            }
        }
        return at;
    }

    /**
     * How much the joint's outer face toward {@code f} looks like a straight's very end facing it (blocks and all,
     * {@link #visible} cut, the best lateral shift): an open arm of a corner shows the road's or wall's
     * cross-section, a closed side its border.
     *
     * @param straight the straight as laid along x or z (any turn): it is turned to run out in {@code f}
     */
    public static double faceLike(Grid joint, int f, Grid straight, boolean flip) {
        Grid st = straight.turned(turns(straight.sx(), straight.sz(), f) + (flip ? 2 : 0));
        Set<Long> J = visible(joint.profile(f, 0, 0, true), joint), S = visible(st.profile((f + 2) % 4, 0, 0, true), st);
        int span = Math.max(Math.max(joint.sx(), joint.sz()), Math.max(st.sx(), st.sz()));
        double best = 0;
        for (int s = -span; s <= span; s++) best = Math.max(best, jaccard(J, S, s));
        return best;
    }

    /** @return {arm, closed}: the mean {@link #faceLike} of the joint's faces toward {@code outs} and of its other faces (0 with none) */
    public static double[] armClosed(Grid joint, List<Integer> outs, Grid straight, boolean flip) {
        double arm = 0, closed = 0;
        int na = 0, nc = 0;
        for (int f = 0; f < 4; f++) {
            double v = faceLike(joint, f, straight, flip);
            if (outs.contains(f)) {
                arm += v;
                na++;
            } else {
                closed += v;
                nc++;
            }
        }
        return new double[]{na == 0 ? 0 : arm / na, nc == 0 ? 0 : closed / nc};
    }

    /**
     * When every turn of an L corner has a run matching below this (its weakest run), no turn is trusted to touch well
     * and the corner's shape decides ({@link #pickTurn}). Off (0) until its picture review is done: at 0.4 it turns 11
     * flagged wall corners the right way but 2 visibly wrong, and changes ~250 other cases still unreviewed.
     */
    public static double contactFloor = 0;

    /**
     * @param contact per turn, the summed {@link #faceScore} (runs that touch); @param bestMatch per turn, the match its
     *                weakest run reaches (1 for joints the floor doesn't judge); @param shape per turn, arm minus closed ({@link #armClosed})
     * @return the turn to use: the most contact, the first on a tie; but when no turn has a run matching at least
     * {@link #contactFloor} (or none touches at all), the one whose arms look most like the straight's end against its
     * closed sides
     */
    public static int pickTurn(double[] contact, double[] bestMatch, double[] shape) {
        int best = 0;
        boolean weak = true;
        for (int k = 0; k < contact.length; k++) {
            weak &= contact[k] < 1e-9 || bestMatch[k] < contactFloor;
            if (contact[k] > contact[best] + 1e-9) best = k;
        }
        if (!weak) return best;
        best = 0;
        for (int k = 1; k < shape.length; k++) if (shape[k] > shape[best] + 1e-9) best = k;
        return best;
    }

    /**
     * A road corner centred on its cell lands its arms a cell or two off a run's centre line whenever its box is even
     * or turned (the centring isn't symmetric), and a line's runs take one sideways shift for both ends: the second
     * corner then meets its run off-line (Ethan's colonial road corners, 1-2 cells off). Moving the corner instead,
     * so its runs sit on their lines: the move, per axis the opposite of the shift of the runs across it.
     *
     * @return {dx, dz} for the joint (0 on an axis whose runs disagree)
     */
    public static int[] jointMove(int[] outs, Fit[] fits) {
        Integer sx = null, sz = null;
        boolean bx = false, bz = false;
        for (int q = 0; q < outs.length; q++) {
            int s = fits[q].shift();
            if (outs[q] % 2 == 0) {
                bz |= sz != null && sz != s;
                sz = s;
            } else {
                bx |= sx != null && sx != s;
                sx = s;
            }
        }
        return new int[]{sx == null || bx ? 0 : -sx, sz == null || bz ? 0 : -sz};
    }

    /** @return a run's fit with everything moved by {@code mv} ({@link #jointMove}): its box at the same place against the joint */
    public static Fit moved(int[] c, int d, Fit f, int width, int run, int[] mv) {
        int[] b = boxes(c, d, f.off(), List.of(run), width, f.shift()).get(0);
        b = new int[]{b[0] + mv[0], b[1] + mv[1], b[2] + mv[0], b[3] + mv[1]};
        int lat = d % 2 == 0 ? 1 : 0;
        int off = switch (d) {
            case 0 -> b[0] - c[0];
            case 2 -> c[0] - b[2];
            case 1 -> b[1] - c[1];
            default -> c[1] - b[3];
        };
        return new Fit(off, b[lat] - c[lat] + (width - 1) / 2, f.match(), f.depth(), f.dy(), f.overlap());
    }

    /**
     * @return true when a face toward a run looks less like the straight's end than one of the joint's closed faces
     * ({@link #faceLike}): the joint turns a closed side toward a run
     */
    public static boolean closedTowardRun(Grid joint, List<Integer> outs, Grid straight, boolean flip) {
        double arm = Double.MAX_VALUE, closed = 0;
        for (int f = 0; f < 4; f++) {
            double v = faceLike(joint, f, straight, flip);
            if (outs.contains(f)) arm = Math.min(arm, v);
            else closed = Math.max(closed, v);
        }
        return arm < closed - 1e-9;
    }

    /**
     * A road corner's turn: the contact pick ({@link #pickTurn}), unless it turns a closed side toward a run (its full
     * border row scores like the road's end: Ethan's colonial level-1 corners, one quarter turn off) and another turn
     * doesn't, while its weakest run meets the corner as well, its arms look clearly (0.2) more like the road's end and
     * its contact is near (3/4);
     * then of those, the arms most like the road's end, then the most contact.
     *
     * @param closed per turn, {@link #closedTowardRun}; @param weakest per turn, its weakest run's match
     */
    public static int pickRoadCorner(double[] contact, double[] bestMatch, double[] shape, boolean[] closed, double[] weakest) {
        int byContact = pickTurn(contact, bestMatch, shape);
        if (!closed[byContact]) return byContact;
        int best = -1;
        for (int k = 0; k < closed.length; k++)
            if (!closed[k] && weakest[k] >= weakest[byContact] - 1e-9 && shape[k] >= shape[byContact] + 0.2 && contact[k] >= 0.75 * contact[byContact]
                    && (best < 0 || shape[k] > shape[best] + 1e-9 || shape[k] > shape[best] - 1e-9 && contact[k] > contact[best] + 1e-9)) best = k;
        return best < 0 ? byContact : best;
    }

    /**
     * A road corner's run: of the shifts meeting the corner as well as the search's (same depth), one whose outer edge
     * (away from the other arm) is flush with the corner's box; else the search's.
     *
     * @param other the other arm's direction out of the joint
     */
    public static Fit outerFit(int[] c, int d, int other, int[] jb, Grid joint, Grid straight, int width, int run, int maxShift, Fit f) {
        // The player's overlap stays as chosen.
        if (f.depth() < 0 || f.overlap()) return f;
        boolean high = other == 2 || other == 3;
        int lat = d % 2 == 0 ? 1 : 0;
        Fit best = null;
        for (int s = -maxShift; s <= maxShift; s++) {
            if (destructiveAt(c, d, jb, joint, straight, width, run, s, f.depth(), f.dy())) continue;
            Fit g = fitAt(c, d, jb, joint, straight, width, run, s, f.depth(), f.dy());
            if (g.match() < f.match() - 1e-9) continue;
            int[] b = boxes(c, d, g.off(), List.of(run), width, s).get(0);
            if ((high ? b[lat + 2] == jb[lat + 2] : b[lat] == jb[lat]) && (best == null || Math.abs(s - f.shift()) < Math.abs(best.shift() - f.shift()))) best = g;
        }
        return best == null ? f : best;
    }

    /** @return true when f beats best: more match, then shallower, then more centred ({@code off}), then a smaller shift */
    static boolean better(Fit f, double off, Fit best, double bestOff) {
        if (best == null || f.match() > best.match() + 1e-9) return true;
        if (f.match() < best.match() - 1e-9 || f.depth() > best.depth()) return false;
        if (f.depth() < best.depth() || off < bestOff - 1e-9) return true;
        return off < bestOff + 1e-9 && Math.abs(f.shift()) < Math.abs(best.shift());
    }

    /** @return the mean lateral coordinate of a profile (its low 16 bits) */
    static double centre(Set<Long> p) {
        if (p.isEmpty()) return 0;
        double sum = 0;
        for (long v : p) sum += v & 0xFFFF;
        return sum / p.size();
    }

    /** @return whether {@code a} and {@code b} (by identity, either way round) are one of the pairs laid over each other on purpose */
    public static <T> boolean chosenPair(java.util.List<T[]> pairs, T a, T b) {
        for (T[] p : pairs) if (p[0] == a && p[1] == b || p[0] == b && p[1] == a) return true;
        return false;
    }

    /**
     * @param off   @param shift where the chosen fit put the run's end piece ({@link Fit#off}, {@link Fit#shift}), {@code width} its width
     * @param box   @param level where the layout finally placed it
     * @return whether a run end chosen to overlap its joint stands exactly there, at the joint's level + {@code dy}: only
     * then is its overlap the one the player confirmed
     */
    public static boolean chosenHolds(int[] c, int d, int off, int shift, int width, int[] box, int level, int jointLevel, int dy) {
        int[] e = boxes(c, d, off, List.of(1), width, shift).get(0);
        int lat = d % 2 == 0 ? 1 : 0, near = d == 0 ? 0 : d == 1 ? 1 : d == 2 ? 2 : 3;
        return e[near] == box[near] && e[lat] == box[lat] && e[lat + 2] == box[lat + 2] && level == jointLevel + dy;
    }

    /** @return {cells from the joint cell to the run's first cell, lateral shift} ({@link #fit}) */
    public static int[] attach(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run, int maxShift) {
        Fit f = fit(c, d, jb, joint, straight, width, run, maxShift);
        return new int[]{f.off(), f.shift()};
    }

    /**
     * @param ax the world x of a's local 0 (and so on; y relative to a common ground)
     * @return true when pasting one piece after the other, in either order, would clear or replace a block the first
     * placed: the second has air or a different block in a cell where the first has a block (substitution in the
     * second leaves it)
     */
    public static boolean destructive(Grid a, int ax, int ay, int az, Grid b, int bx, int by, int bz) {
        int x0 = Math.max(ax, bx), x1 = Math.min(ax + a.sx(), bx + b.sx()), y0 = Math.max(ay, by), y1 = Math.min(ay + a.sy(), by + b.sy());
        int z0 = Math.max(az, bz), z1 = Math.min(az + a.sz(), bz + b.sz());
        for (int x = x0; x < x1; x++)
            for (int y = y0; y < y1; y++)
                for (int z = z0; z < z1; z++) {
                    int ia = a.id(x - ax, y - ay, z - az), ib = b.id(x - bx, y - by, z - bz);
                    if (hurts(ia, ib) || hurts(ib, ia)) return true;
                }
        return false;
    }

    // Memoised fits and face scores: keyed by the pieces (grids are cached per piece and turn, so the same objects
    // come back; a record compares their block arrays by identity) and the joint box relative to the joint cell.
    record FitKey(Grid joint, Grid straight, int d, int width, int run, int maxShift, int x0, int z0, int x1, int z1) {
    }

    static final java.util.Map<FitKey, Fit> FITS = new java.util.HashMap<>();
    static final java.util.Map<FitKey, Double> SCORES = new java.util.HashMap<>();

    /** Forgets the memoised fits (pieces reloaded). */
    public static void clearCache() {
        FITS.clear();
        SCORES.clear();
        CORNERS.clear();
    }

    /**
     * Joints are always pasted before the runs meeting them (creative batches send them first): a run then only hurts a
     * joint where its air would clear a joint block; its blocks may fill the joint's air (a tower's parapet ring), so
     * runs reach the tower body. Off for survival, where builders take orders in any order.
     */
    public static boolean jointFirst;

    /** @return true when {@code b}, pasted after {@code a}, would clear or replace a block of {@code a} */
    public static boolean destructiveAfter(Grid a, int ax, int ay, int az, Grid b, int bx, int by, int bz) {
        int x0 = Math.max(ax, bx), x1 = Math.min(ax + a.sx(), bx + b.sx()), y0 = Math.max(ay, by), y1 = Math.min(ay + a.sy(), by + b.sy());
        int z0 = Math.max(az, bz), z1 = Math.min(az + a.sz(), bz + b.sz());
        for (int x = x0; x < x1; x++)
            for (int y = y0; y < y1; y++)
                for (int z = z0; z < z1; z++) if (hurts(a.id(x - ax, y - ay, z - az), b.id(x - bx, y - by, z - bz))) return true;
        return false;
    }

    static boolean hurts(int first, int second) {
        return first > 0 && second != 0 && second != first;
    }

    /**
     * @return how well a turned joint piece's face toward {@code d} continues a straight leaving it there ({@link #fit}'s
     * match), plus how well the visible blocks match at the contact (a road corner's open and closed sides can share
     * a shape)
     */
    public static double faceScore(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run) {
        FitKey k = new FitKey(joint, straight, d, width, run, -1, jb[0] - c[0], jb[1] - c[1], jb[2] - c[0], jb[3] - c[1]);
        Double v = SCORES.get(k);
        if (v == null) {
            if (SCORES.size() > 50_000) SCORES.clear();
            v = faceScoreNow(c, d, jb, joint, straight, width, run);
            SCORES.put(k, v);
        }
        return v;
    }

    /** {@link #faceScore} without the cache. */
    public static double faceScoreNow(int[] c, int d, int[] jb, Grid joint, Grid straight, int width, int run) {
        Fit f = fit(c, d, jb, joint, straight, width, run, Math.max(3, width));
        int si = straight.inset((d + 2) % 4), ref = d % 2 == 0 ? c[1] : c[0];
        if (f.depth() < 0) return 0;
        int[] sbox = boxes(c, d, f.off(), List.of(run), width, 0).get(0);
        int ja = (d % 2 == 0 ? jb[1] : jb[0]) - ref, sa = (d % 2 == 0 ? sbox[1] : sbox[0]) - ref;
        return f.match() + jaccard(visible(joint.profile(d, f.depth(), ja, true), joint), visible(straight.profile((d + 2) % 4, si, sa, true), straight), f.shift());
    }
}
