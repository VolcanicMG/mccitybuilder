package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Auto-route for the road tool: the cheapest chain of axis-aligned segments from a start cell to an end cell over a
 * snapshot of the terrain. A route is a list of points (start, corners, end); every segment between two corners tiles
 * exactly with the family's straights between the corner pieces ({@link LineSnap#exact}), the first one between the
 * start's joint / cap and a corner, the last one is long enough to drop ({@link LineSnap#canDrop}), its uncovered cells
 * costing extra. Cost: length, a penalty per turn, slope (height steps along the run, steeper than one block much
 * more), water (blocked, or a bridge cell when bridges are allowed: straight across, never a corner on water), cells of
 * earlier routes (Try another). Obstacles and water are widened by the road's half width; a route never runs into itself.
 * A* over (cell, axis the last segment ran along), moves = whole segments. Pure, so it runs off the client thread on a snapshot and SelfCheck drives it.
 */
public final class Route {
    /** {@link Grid} cell flags: nothing may be built there; water; an existing road of this tool (cleared near the ends). */
    public static final byte BLOCKED = 1, WATER = 2, ROAD = 4;

    /**
     * The terrain snapshot: a {@code w} x {@code h} box of cells from (x0, z0); per cell the ground height and flags,
     * index {@code (z - z0) * w + (x - x0)}.
     */
    public record Grid(int x0, int z0, int w, int h, int[] ground, byte[] flags) {
        public boolean in(int x, int z) {
            return x >= x0 && z >= z0 && x < x0 + w && z < z0 + h;
        }

        public int at(int x, int z) {
            return (z - z0) * w + (x - x0);
        }
    }

    /**
     * What to route and how.
     *
     * @param half      the road's half width (cells beside the centreline it covers): obstacles and water are widened by it
     * @param lens      the family's straight lengths (what segments tile with)
     * @param offStart  cells the joint / cap at the start takes; @param offEnd the same at the end; @param corner a corner's
     *                  (0: the set has no corner piece, see {@link #cornerEnd})
     * @param maxLen    longest route (sum of segment lengths, blocks)
     * @param bridges   water may be crossed straight, at most {@code bridgeMax} cells in a row
     * @param avoid     earlier routes (Try another): each of their cells costs {@code avoidCost} more per route through it
     * @param banStart  directions (0 east .. 3 north) the first segment may not leave in; @param banEnd directions the last may not arrive in
     * @param freeStart the start joins nothing (a free end): the first segment needn't tile exactly, the route's start moves
     *                  in by the cells its pieces leave over (as Done trims a chain's free end); @param freeEnd the same at the end
     * @param keepStart a free start that stays put (a hut's door): its leftover goes to the other end on a one-segment
     *                  route, else stays for Fill gaps to close; @param keepEnd the same at the end
     */
    public record Params(int[] start, int[] end, int half, int[] lens, int offStart, int offEnd, int corner, int maxLen, double turnCost,
                         double slopeCost, double steepCost, boolean bridges, int bridgeMax, double bridgeCost, List<List<int[]>> avoid, double avoidCost,
                         Set<Integer> banStart, Set<Integer> banEnd, boolean freeStart, boolean freeEnd, boolean keepStart, boolean keepEnd) {
        public Params(int[] start, int[] end, int half, int[] lens, int offStart, int offEnd, int corner, int maxLen, double turnCost,
                      double slopeCost, double steepCost, boolean bridges, int bridgeMax, double bridgeCost, List<List<int[]>> avoid, double avoidCost,
                      Set<Integer> banStart, Set<Integer> banEnd, boolean freeStart, boolean freeEnd) {
            this(start, end, half, lens, offStart, offEnd, corner, maxLen, turnCost, slopeCost, steepCost, bridges, bridgeMax, bridgeCost, avoid, avoidCost,
                    banStart, banEnd, freeStart, freeEnd, false, false);
        }

        public Params(int[] start, int[] end, int half, int[] lens, int offStart, int offEnd, int corner, int maxLen, double turnCost,
                      double slopeCost, double steepCost, boolean bridges, int bridgeMax, double bridgeCost, List<List<int[]>> avoid, double avoidCost,
                      Set<Integer> banStart, Set<Integer> banEnd) {
            this(start, end, half, lens, offStart, offEnd, corner, maxLen, turnCost, slopeCost, steepCost, bridges, bridgeMax, bridgeCost, avoid, avoidCost,
                    banStart, banEnd, false, false);
        }
    }

    /** Default weights: a turn costs as much as this many blocks of road; a 1-block step; each block of a steeper one. */
    public static final double TURN = 12, SLOPE = 1.5, STEEP = 12, BRIDGE = 2, AVOID = 3, GAP = 4;

    /** A route: its points (start .. end), total length, and why there is none ({@code null} when found). */
    public record Result(List<int[]> points, int length, String fail) {
        public static Result failed(String why) {
            return new Result(List.of(), 0, why);
        }
    }

    private static final int[][] D = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    private Route() {
    }

    /** @return the bounding box {x0, z0, w, h} a route between a and b may use: their box widened by {@code margin} */
    public static int[] box(int[] a, int[] b, int margin) {
        int x0 = Math.min(a[0], b[0]) - margin, z0 = Math.min(a[1], b[1]) - margin;
        return new int[]{x0, z0, Math.abs(a[0] - b[0]) + 2 * margin + 1, Math.abs(a[1] - b[1]) + 2 * margin + 1};
    }

    /** @return the margin around start / end a route of at most {@code maxLen} could use, at most {@code cap} */
    public static int margin(int[] a, int[] b, int maxLen, int cap) {
        int manhattan = Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]);
        return Math.max(8, Math.min(cap, (maxLen - manhattan) / 2 + 4));
    }

    /**
     * @param cancelled polled now and then: true stops the search ("cancelled")
     * @return the cheapest route, or a failure: {@code too_far} (straight-line distance over the maximum), {@code blocked}
     * (an end on an obstacle), {@code touching} (the ends' road squares overlap), {@code too_close} (a short hop whose
     * only route is a long way round, {@link #tooClose}), {@code no_route}, {@code cancelled}
     */
    public static Result find(Grid g, Params p, BooleanSupplier cancelled) {
        Result r = find(g, p, cancelled, 0);
        if (r.fail() == null && tooClose(p.start(), p.end(), r.length())) return Result.failed("too_close");
        return r;
    }

    /** Ends closer than {@code SHORT_HOP} (Manhattan) whose route is over {@code DETOUR} times that are refused: draw it by hand. */
    public static final int DETOUR = 4, SHORT_HOP = 10;

    /** @return true when a and b are a short hop apart and the route of {@code length} blocks between them is a long way round */
    public static boolean tooClose(int[] a, int[] b, int length) {
        int d = Math.abs(a[0] - b[0]) + Math.abs(a[1] - b[1]);
        return d < SHORT_HOP && length > DETOUR * d;
    }

    // The retry's weight per block: far above any route's real cost, so length decides first and the real cost breaks ties.
    private static final double LENGTH_FIRST = 1e6;

    /** @param lengthWeight added per block of road (0: the real costs only; {@link #LENGTH_FIRST}: length first) */
    private static Result find(Grid g, Params p, BooleanSupplier cancelled, double lengthWeight) {
        int[] s = p.start(), t = p.end();
        if (Math.abs(s[0] - t[0]) + Math.abs(s[1] - t[1]) > p.maxLen()) return Result.failed("too_far");
        if (!g.in(s[0], s[1]) || !g.in(t[0], t[1]) || s[0] == t[0] && s[1] == t[1]) return Result.failed("no_route");
        if (touching(s, t, p)) return Result.failed("touching");
        int w = g.w(), h = g.h(), n = w * h;
        boolean[] bad = new boolean[n], wet = new boolean[n];
        byte[] f = g.flags();
        int c0 = cornerStart(p), c1 = cornerEnd(p), ex = p.half() + c0 + 1;
        for (int z = 0; z < h; z++)
            for (int x = 0; x < w; x++) {
                int i = z * w + x;
                boolean road = (f[i] & ROAD) != 0 && !near(g.x0() + x, g.z0() + z, s, ex) && !near(g.x0() + x, g.z0() + z, t, ex);
                if ((f[i] & BLOCKED) != 0 || road) widen(bad, w, h, x, z, p.half());
                if ((f[i] & WATER) != 0) widen(wet, w, h, x, z, p.half());
            }
        if (bad[g.at(s[0], s[1])] || bad[g.at(t[0], t[1])]) return Result.failed("blocked");
        int[] avoid = new int[n];
        for (List<int[]> r : p.avoid()) for (int[] c : cells(r)) if (g.in(c[0], c[1])) avoid[g.at(c[0], c[1])]++;
        int maxM = p.maxLen();
        boolean[] interior = new boolean[maxM + 1], first = new boolean[maxM + 1];
        for (int m = 1; m <= maxM; m++) {
            interior[m] = LineSnap.exact(m + 1, c0, c1, p.lens());
            first[m] = p.freeStart() ? m + 1 >= PieceLayout.need(p.offStart(), c1, p.lens()) : LineSnap.exact(m + 1, p.offStart(), c1, p.lens());
        }
        int needLast = PieceLayout.need(c0, p.offEnd(), p.lens()), needOne = PieceLayout.need(p.offStart(), p.offEnd(), p.lens());
        if (needOne == Integer.MAX_VALUE) return Result.failed("no_route");
        // States: cell * 2 + the axis the last segment ran along (0 = x, 1 = z); n * 2 is the start, n * 2 + 1 the end.
        int states = 2 * n + 2, startS = 2 * n, goal = 2 * n + 1;
        double[] cost = new double[states];
        java.util.Arrays.fill(cost, Double.MAX_VALUE);
        int[] len = new int[states], from = new int[states];
        java.util.Arrays.fill(from, -1);
        boolean[] done = new boolean[states];
        Heap q = new Heap();
        cost[startS] = 0;
        q.push(0, startS);
        int polls = 0;
        boolean pruned = false;
        while (!q.empty()) {
            int st = q.pop();
            if (done[st]) continue;
            done[st] = true;
            if (st == goal) break;
            if ((++polls & 1023) == 0 && cancelled.getAsBoolean()) return Result.failed("cancelled");
            int cx, cz;
            boolean isStart = st == startS;
            if (isStart) {
                cx = s[0];
                cz = s[1];
            } else {
                cx = g.x0() + (st >> 1) % w;
                cz = g.z0() + (st >> 1) / w;
            }
            for (int d = 0; d < 4; d++) {
                int axis = d % 2;
                if (!isStart && axis == (st & 1)) continue;
                if (isStart && p.banStart().contains(d)) continue;
                double c = cost[st] + (isStart ? 0 : p.turnCost());
                int run = 0, x = cx, z = cz, prevH = g.ground()[g.at(cx, cz)], free = isStart ? Integer.MAX_VALUE : ahead(g, p, from, st, cx, cz, d);
                for (int m = 1; m <= free; m++) {
                    if (len[st] + m > p.maxLen()) {
                        pruned = true;
                        break;
                    }
                    x += D[d][0];
                    z += D[d][1];
                    if (!g.in(x, z)) break;
                    int i = g.at(x, z);
                    if (bad[i]) break;
                    if (wet[i]) {
                        if (!p.bridges() || ++run > p.bridgeMax()) break;
                        c += p.bridgeCost();
                    } else run = 0;
                    int hh = g.ground()[i], dh = Math.abs(hh - prevH);
                    // Over water the bridge stays level: the banks' step doesn't count.
                    if (!wet[i]) {
                        c += p.slopeCost() * dh + p.steepCost() * Math.max(0, dh - 1);
                        prevH = hh;
                    }
                    c += 1 + lengthWeight + p.avoidCost() * avoid[i];
                    if (x == t[0] && z == t[1]) {
                        if (!p.banEnd().contains(d) && m + 1 >= (isStart ? needOne : needLast)) {
                            // A free end is trimmed afterwards: its leftover cells cost nothing.
                            boolean trims = p.freeEnd() || isStart && p.freeStart();
                            int gap = trims ? 0 : uncovered(m + 1, isStart ? p.offStart() : c0, p.offEnd(), p.lens());
                            relax(q, cost, len, from, done, goal, st, c + GAP * gap, len[st] + m, 0);
                        }
                        break;
                    }
                    // A corner here: on land, and the segment so far tiles exactly.
                    if (wet[i] || !(isStart ? first[m] : interior[m])) continue;
                    int ns = 2 * i + axis;
                    relax(q, cost, len, from, done, ns, st, c, len[st] + m, (1 + lengthWeight) * (Math.abs(x - t[0]) + Math.abs(z - t[1])));
                }
            }
        }
        if (!done[goal]) {
            // Each state keeps only its cheapest way in, so a dearer but shorter one could be lost to the length limit:
            // when the limit cut moves, search again ranked by (length, then the real cost): exact about whether any
            // route fits, and among the shortest the one with the fewest turns, gentlest slopes, avoiding earlier routes.
            if (pruned && lengthWeight == 0) return find(g, p, cancelled, LENGTH_FIRST);
            return Result.failed("no_route");
        }
        List<int[]> pts = new ArrayList<>();
        pts.add(t.clone());
        for (int st = from[goal]; st != -1 && st != startS; st = from[st]) pts.add(0, new int[]{g.x0() + (st >> 1) % w, g.z0() + (st >> 1) / w});
        pts.add(0, s.clone());
        int length = len[goal];
        // Free ends move in by what their pieces leave over: the first segment's at the start, the last's at the end.
        // A kept end (a door) never moves: a one-segment route trims its other end, else that segment's leftover is filled.
        int last = pts.size() - 1;
        boolean ts = trimsStart(p), te = trimsEnd(p);
        int o1 = last == 1 ? p.offEnd() : c1, u0 = ts && !(last == 1 && te) ? uncovered(LineSnap.length(pts.get(0), pts.get(1)) + 1, p.offStart(), o1, p.lens()) : 0;
        length -= trim(pts, 0, 1, u0);
        int o0 = last == 1 ? p.offStart() : c0, u1 = te ? uncovered(LineSnap.length(pts.get(last - 1), pts.get(last)) + 1, o0, p.offEnd(), p.lens()) : 0;
        length -= trim(pts, last, last - 1, u1);
        return new Result(pts, length, null);
    }

    /** @return the cells a corner takes from the segment that starts at it ({@link #cornerEnd}) */
    static int cornerStart(Params p) {
        return p.corner() > 0 ? p.corner() : p.half() + 1;
    }

    /**
     * @return the cells a corner takes from the segment that ends at it: its piece's reach; without a corner piece the
     * earlier segment runs on through the corner square (negative) and the next starts past it ({@link PieceLayout#offset}),
     * so a segment between two such corners is one cell longer than its pieces
     */
    static int cornerEnd(Params p) {
        return p.corner() > 0 ? p.corner() : -p.half();
    }

    /**
     * How far a segment from (cx, cz) along d may run before the road touches an earlier segment of its own route.
     * ponytail: each state keeps one way in, so a dearer way round that never meets itself can be missed (no route is shown then).
     */
    private static int ahead(Grid g, Params p, int[] from, int st, int cx, int cz, int d) {
        int w = g.w(), n = 2 * w * g.h(), r = 2 * p.half(), free = Integer.MAX_VALUE, bx = cx, bz = cz;
        for (int s = st, k = 1; s != n; s = from[s], k++) {
            int a = from[s], ax = a == n ? p.start()[0] : g.x0() + (a >> 1) % w, az = a == n ? p.start()[1] : g.z0() + (a >> 1) / w;
            // The segment before joins this one at its corner; the one before that, running the same way (a zigzag), stays behind.
            boolean behind = k == 2 && Integer.signum(bx - ax) == D[d][0] && Integer.signum(bz - az) == D[d][1];
            if (k > 1 && !behind) {
                int x0 = Math.min(ax, bx) - r, x1 = Math.max(ax, bx) + r, z0 = Math.min(az, bz) - r, z1 = Math.max(az, bz) + r;
                boolean onX = d % 2 == 0;
                if (onX ? cz >= z0 && cz <= z1 : cx >= x0 && cx <= x1) {
                    int near = switch (d) {
                        case 0 -> x1 < cx ? Integer.MAX_VALUE : x0 - cx;
                        case 1 -> z1 < cz ? Integer.MAX_VALUE : z0 - cz;
                        case 2 -> x0 > cx ? Integer.MAX_VALUE : cx - x1;
                        default -> z0 > cz ? Integer.MAX_VALUE : cz - z1;
                    };
                    if (near != Integer.MAX_VALUE) free = Math.min(free, Math.max(0, near - 1));
                }
            }
            bx = ax;
            bz = az;
        }
        return free;
    }

    /**
     * @return true when the ends' road squares overlap and no straight spur fits between them (off line, or in line
     * but shorter than the ends' offsets plus the shortest straight): the only route would loop round (a door cell on
     * the street it is beside)
     */
    static boolean touching(int[] s, int[] t, Params p) {
        int dx = Math.abs(s[0] - t[0]), dz = Math.abs(s[1] - t[1]);
        if (dx > 2 * p.half() || dz > 2 * p.half()) return false;
        if (dx != 0 && dz != 0) return true;
        int min = Integer.MAX_VALUE;
        for (int l : p.lens()) if (l > 0) min = Math.min(min, l);
        return dx + dz + 1 - p.offStart() - p.offEnd() < min;
    }

    /** @return true when the route's start moves in by its first segment's leftover (free, not kept) */
    public static boolean trimsStart(Params p) {
        return p.freeStart() && !p.keepStart();
    }

    /** @return true when the route's end moves in by its last segment's leftover (free, not kept) */
    public static boolean trimsEnd(Params p) {
        return p.freeEnd() && !p.keepEnd();
    }

    /** Moves point {@code k} toward point {@code toward} by {@code u} cells. @return u */
    private static int trim(List<int[]> pts, int k, int toward, int u) {
        int[] a = pts.get(k), b = pts.get(toward);
        pts.set(k, new int[]{a[0] + Integer.signum(b[0] - a[0]) * u, a[1] + Integer.signum(b[1] - a[1]) * u});
        return u;
    }

    /** A* relax: {@code c} is the cost so far, {@code h} the distance left (every block costs at least 1, so it never overestimates). */
    private static void relax(Heap q, double[] cost, int[] len, int[] from, boolean[] done, int ns, int st, double c, int l, double h) {
        if (done[ns] || c >= cost[ns]) return;
        cost[ns] = c;
        len[ns] = l;
        from[ns] = st;
        q.push(c + h, ns);
    }

    /** @return the cells a segment of {@code cells} leaves uncovered between its offsets (0 = exact) */
    static int uncovered(int cells, int off0, int off1, int[] lens) {
        int k = cells - off0 - off1, sum = 0;
        if (k <= 0) return 0;
        for (int l : PieceLayout.fill(k, lens)) sum += l;
        return k - sum;
    }

    private static boolean near(int x, int z, int[] c, int r) {
        return Math.abs(x - c[0]) <= r && Math.abs(z - c[1]) <= r;
    }

    private static void widen(boolean[] out, int w, int h, int x, int z, int r) {
        for (int dz = -r; dz <= r; dz++)
            for (int dx = -r; dx <= r; dx++) {
                int xx = x + dx, zz = z + dz;
                if (xx >= 0 && zz >= 0 && xx < w && zz < h) out[zz * w + xx] = true;
            }
    }

    /** How far along a box's side (each way) a pulled-out end may slide to find an open cell. */
    public static final int SLIDE = 3;

    /**
     * Where a clicked end goes when it lands on, or within the road's half width of, a box (a building, a plan entry):
     * the nearest open cell just outside it, clear of the road's half width. A box with a known front (a hut's door)
     * offers the cell in front of the door first, then each side nearest the click; each candidate may slide up to
     * {@link #SLIDE} cells along its side.
     *
     * @param boxes {x0, z0, x1, z1, front, door} per box: front 0 east, 1 south, 2 west, 3 north (-1 unknown), door the
     *              column (front north / south) or row (east / west) the door is in
     * @param open  true where a road may lie (claimed, loaded)
     * @return the end cell ({@code c} itself when no box is that close), or null when nothing open is near
     */
    public static int[] pullOut(int[] c, List<int[]> boxes, int half, java.util.function.BiPredicate<Integer, Integer> open) {
        // Every box the click is on or beside, the one it is inside first (between two huts, the other's sides too).
        List<int[]> near = new ArrayList<>();
        for (int[] x : boxes) if (c[0] >= x[0] - half && c[0] <= x[2] + half && c[1] >= x[1] - half && c[1] <= x[3] + half) near.add(x);
        if (near.isEmpty()) return c;
        near.sort((p, q) -> Boolean.compare(inside(c, q), inside(c, p)));
        List<int[]> tries = new ArrayList<>();
        for (int[] b : near) {
            if (b[4] >= 0) tries.add(doorCell(b, b[4], b[5], half + 1));
            // The sides, nearest the click first.
            Integer[] sides = {0, 1, 2, 3};
            int[] d = {b[2] - c[0], b[3] - c[1], c[0] - b[0], c[1] - b[1]};
            java.util.Arrays.sort(sides, (p, q) -> Integer.compare(d[p], d[q]));
            for (int s : sides) tries.add(doorCell(b, s, s % 2 == 0 ? c[1] : c[0], half + 1));
        }
        for (int[] t : tries)
            for (int k = 0; k <= 2 * SLIDE; k++) {
                // 0, +1, -1, +2, -2 ... along the side
                int o = (k + 1) / 2 * (k % 2 == 0 ? -1 : 1), along = t[2] % 2 == 0 ? 1 : 0;
                int[] e = {t[0] + (along == 0 ? o : 0), t[1] + (along == 1 ? o : 0)};
                if (clear(e, boxes, half, open)) return e;
            }
        return null;
    }

    /** @return {x, z, side}: the cell {@code out} cells off box b's side (0 east .. 3 north) at column / row {@code at} */
    public static int[] doorCell(int[] b, int side, int at, int out) {
        return switch (side) {
            case 0 -> new int[]{b[2] + out, at, side};
            case 1 -> new int[]{at, b[3] + out, side};
            case 2 -> new int[]{b[0] - out, at, side};
            default -> new int[]{at, b[1] - out, side};
        };
    }

    private static boolean inside(int[] c, int[] b) {
        return c[0] >= b[0] && c[0] <= b[2] && c[1] >= b[1] && c[1] <= b[3];
    }

    // The road's square round e touches no box and lies on open ground.
    private static boolean clear(int[] e, List<int[]> boxes, int half, java.util.function.BiPredicate<Integer, Integer> open) {
        for (int[] b : boxes) if (e[0] + half >= b[0] && e[0] - half <= b[2] && e[1] + half >= b[1] && e[1] - half <= b[3]) return false;
        for (int dz = -half; dz <= half; dz++) for (int dx = -half; dx <= half; dx++) if (!open.test(e[0] + dx, e[1] + dz)) return false;
        return true;
    }

    /** @return every cell along a route's points (corners once) */
    public static List<int[]> cells(List<int[]> pts) {
        List<int[]> out = new ArrayList<>();
        for (int k = 0; k + 1 < pts.size(); k++) {
            int[] a = pts.get(k), b = pts.get(k + 1);
            int dx = Integer.signum(b[0] - a[0]), dz = Integer.signum(b[1] - a[1]), m = LineSnap.length(a, b);
            for (int j = k == 0 ? 0 : 1; j <= m; j++) out.add(new int[]{a[0] + dx * j, a[1] + dz * j});
        }
        return out;
    }

    /** @return true when the two routes' points are the same */
    public static boolean same(List<int[]> a, List<int[]> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!java.util.Arrays.equals(a.get(i), b.get(i))) return false;
        return true;
    }

    /** A binary min-heap of (cost, state); stale entries are skipped by the caller. */
    private static final class Heap {
        private double[] k = new double[1024];
        private int[] v = new int[1024];
        private int size;

        boolean empty() {
            return size == 0;
        }

        void push(double key, int val) {
            if (size == k.length) {
                k = java.util.Arrays.copyOf(k, size * 2);
                v = java.util.Arrays.copyOf(v, size * 2);
            }
            int i = size++;
            while (i > 0) {
                int up = (i - 1) / 2;
                if (k[up] <= key) break;
                k[i] = k[up];
                v[i] = v[up];
                i = up;
            }
            k[i] = key;
            v[i] = val;
        }

        int pop() {
            int top = v[0];
            double key = k[--size];
            int val = v[size], i = 0;
            while (true) {
                int c = 2 * i + 1;
                if (c >= size) break;
                if (c + 1 < size && k[c + 1] < k[c]) c++;
                if (k[c] >= key) break;
                k[i] = k[c];
                v[i] = v[c];
                i = c;
            }
            k[i] = key;
            v[i] = val;
            return top;
        }
    }
}
