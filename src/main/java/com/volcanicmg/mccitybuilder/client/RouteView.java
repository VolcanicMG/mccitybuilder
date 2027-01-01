package com.volcanicmg.mccitybuilder.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.Config;
import com.volcanicmg.mccitybuilder.planner.ColonyGeometry;
import com.volcanicmg.mccitybuilder.planner.LineSnap;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanRoute;
import com.volcanicmg.mccitybuilder.planner.Roads;
import com.volcanicmg.mccitybuilder.planner.Route;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The road tool's Route mode: click a start (a road, a hut or any point), then an end; the planner samples the
 * terrain between them on the client thread (a bounded number of columns per frame), finds a road over it off the
 * thread ({@link Route}) and shows it as ghosts with Accept / Try another / Cancel. Accept drops its segments as one
 * undo step through the line tool ({@link LineView#dropRoute}); afterwards they are ordinary planned roads.
 */
final class RouteView {
    enum Phase { START, END, SAMPLING, ROUTING, PREVIEW, FAILED }

    /** Columns sampled per frame: the snapshot never stalls a frame. */
    static final int COLUMNS_PER_FRAME = 3000;
    // Margin around the ends' box the search may use at most (blocks).
    private static final int MARGIN_CAP = 48;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "CityBuilder route");
        t.setDaemon(true);
        return t;
    });

    static boolean on;
    static Phase phase = Phase.START;
    static int[] from, to, hover;
    // An end moved out of a building (pickCell) is kept: the road meets the door, its leftover goes elsewhere or is filled.
    private static boolean pulled, pulledFrom, pulledTo;
    /** The route shown (start .. end) and its numbers; why there is none (lang key suffix). */
    static List<int[]> points = List.of();
    static String fail;
    static int length, gaps;
    // Routes shown before (Try another avoids them).
    private static final List<List<int[]>> tried = new ArrayList<>();
    // The snapshot being sampled: its box, arrays, the next column, and what the search is asked.
    private static int[] box;
    private static int[] ground;
    private static byte[] flags;
    private static int next;
    private static Route.Params params;
    private static Future<Route.Result> job;
    private static AtomicBoolean cancel = new AtomicBoolean();
    private static long laidAt;
    private static boolean laidComplete, anyBad;
    // The route's shared level in Flat chain mode (Plan.NO_BASE otherwise); what the plan and the options were when the snapshot began.
    private static int base = Plan.NO_BASE, stamp, restarts;

    private RouteView() {
    }

    /** The panel's Route button: on (the chain ends, edit mode off) or off. */
    static void toggle() {
        boolean was = on;
        reset();
        on = !was;
        if (on) {
            LineView.endChain();
            if (LineEdit.edit) LineEdit.toggleEdit();
            if (!Config.ROUTE_TIP_SEEN.get()) PlannerScreen.routeTip = true;
        }
    }

    /** Off and forgotten: a running search is cancelled, the preview goes. */
    static void reset() {
        cancelJob();
        on = false;
        restart();
    }

    /** Back to picking a start (the mode stays on). */
    static void restart() {
        cancelJob();
        phase = Phase.START;
        from = to = hover = null;
        points = List.of();
        fail = null;
        tried.clear();
        box = null;
        ground = null;
        flags = null;
        LineView.clearLive();
    }

    private static void cancelJob() {
        cancel.set(true);
        if (job != null) job.cancel(true);
        job = null;
        cancel = new AtomicBoolean();
    }

    /** @return true while a snapshot is sampled or the search runs ("Routing...") */
    static boolean busy() {
        return phase == Phase.SAMPLING || phase == Phase.ROUTING;
    }

    /** Each frame: the hovered start / end cell, sampling, the search's answer, the preview laid out once its pieces load. */
    static void aim(BlockHitResult hit) {
        hover = hit == null || phase != Phase.START && phase != Phase.END && phase != Phase.FAILED ? null : pickCell(hit);
        if (phase == Phase.SAMPLING) sample();
        if (phase == Phase.ROUTING && job != null && job.isDone()) answer();
        if (phase == Phase.PREVIEW && !laidComplete && System.currentTimeMillis() - laidAt > 500) layPreview();
    }

    /** A click in the world: the start, then the end (the search starts). @return false when ignored */
    static boolean click(BlockHitResult hit) {
        if (hit == null || LineView.family() == null) return false;
        if (phase == Phase.START || phase == Phase.FAILED) {
            restart();
            from = pickCell(hit);
            pulledFrom = pulled;
            phase = Phase.END;
            return true;
        }
        if (phase == Phase.END) {
            int[] c = pickCell(hit);
            if (c[0] == from[0] && c[1] == from[1]) {
                LineView.flash = "mccitybuilder.route.same_end";
                LineView.flashUntil = System.currentTimeMillis() + 2500;
                return false;
            }
            to = c;
            pulledTo = pulled;
            restarts = 0;
            begin();
            return true;
        }
        return false;
    }

    /** Esc / right-click: a running search or a preview is cancelled (the plan unchanged), else back a step. @return false when the mode was already idle */
    static boolean back() {
        if (phase == Phase.START) return false;
        restart();
        return true;
    }

    /** Accept: the route's segments into the plan as one undo step; the mode stays on for the next route. */
    static boolean accept() {
        if (phase != Phase.PREVIEW || points.size() < 2) return false;
        List<int[]> pts = points;
        // A piece outside the claims or into a building (a corner wider than the road, say): refused, it would be built red.
        // The plan or the options changed since the search began: search again rather than drop a stale route.
        if (stamp != stamp()) {
            restarts = 0;
            tried.clear();
            begin();
            LineView.flash = "mccitybuilder.route.changed";
            LineView.flashUntil = System.currentTimeMillis() + 2500;
            return false;
        }
        if (anyBad) {
            LineView.flash = "mccitybuilder.route.bad";
            LineView.flashUntil = System.currentTimeMillis() + 2500;
            return false;
        }
        LineView.clearLive();
        if (!LineView.dropRoute(pts, base)) {
            layPreview();
            return false;
        }
        // A door end's segment fills its leftover, as previewed.
        List<Plan.Line> ls = new ArrayList<>(PlanView.lines);
        boolean changed = false;
        for (int k = 0; k + 1 < pts.size(); k++)
            if (fills(k, pts.size() - 1))
                for (int i = 0; i < ls.size(); i++) {
                    Plan.Line l = ls.get(i);
                    int[][] e = l.ends();
                    boolean same = java.util.Arrays.equals(e[0], pts.get(k)) && java.util.Arrays.equals(e[1], pts.get(k + 1))
                            || java.util.Arrays.equals(e[1], pts.get(k)) && java.util.Arrays.equals(e[0], pts.get(k + 1));
                    if (same && !l.fill() && l.near() == Plan.NO_BASE) {
                        ls.set(i, l.withFill(true));
                        changed = true;
                    }
                }
        if (changed) PlanLines.setLines(ls);
        restart();
        return true;
    }

    /** Try another: the same ends, the routes shown so far made dearer. */
    static void another() {
        if (phase != Phase.PREVIEW && !(phase == Phase.FAILED && "no_other".equals(fail))) return;
        if (!points.isEmpty()) tried.add(points);
        LineView.clearLive();
        search();
    }

    // ---- snapshot and search ----

    /**
     * @return a hash of what a search depends on besides the terrain: the planned lines' geometry and set (not their
     * built / sending state, which a Build changes), the entries, the joint types at the route's ends, the road options
     */
    private static int stamp() {
        int h = java.util.Objects.hash(PlanView.entries, PlannerScreen.pack(), LineView.family(), LineView.level, LineView.variant, LineJointMenu.jointDefault,
                LineView.heightMode, LineView.dy);
        for (Plan.Line l : PlanView.lines) h = 31 * h + java.util.Objects.hash(l.tool(), l.x0(), l.z0(), l.x1(), l.z1(), l.pack(), l.family(), l.level(), l.variant());
        for (int[] c : new int[][]{from, to}) if (c != null) h = 31 * h + java.util.Objects.hashCode(PlanView.jointTypes.get(Plan.cell(c[0], c[1])));
        return h;
    }

    private static void begin() {
        int max = Config.ROUTE_MAX_LENGTH.get();
        if (Math.abs(from[0] - to[0]) + Math.abs(from[1] - to[1]) > max) {
            failed("too_far");
            return;
        }
        box = Route.box(from, to, Route.margin(from, to, max, MARGIN_CAP));
        ground = new int[box[2] * box[3]];
        flags = new byte[box[2] * box[3]];
        next = 0;
        stamp = stamp();
        markObstacles();
        phase = Phase.SAMPLING;
    }

    /** Buildings, planned huts and decorations, other planned lines (walls block, roads are this tool's) into the flags. */
    private static void markObstacles() {
        for (int[] b : PlanView.buildingBoxes()) mark(b[0], b[2], b[3], b[5], Route.BLOCKED);
        for (Plan.Entry e : PlanView.entries) {
            int[] b = e.box();
            mark(b[0], b[2], b[3], b[5], Route.BLOCKED);
        }
        for (int i = 0; i < PlanView.lines.size(); i++) {
            byte f = PlanView.lines.get(i).tool().equals("road") ? Route.ROAD : Route.BLOCKED;
            // A segment whose pieces aren't laid out yet (just planned, or still loading) is not skipped: its centreline at least.
            List<PieceCatalog.Placed> placed = i < PlanView.linePieces.size() ? PlanView.linePieces.get(i) : List.of();
            for (PieceCatalog.Placed p : placed) if (!LineFloor.under(PlanView.lines.get(i), (p.box()[0] + p.box()[2]) / 2, (p.box()[1] + p.box()[3]) / 2)) mark(p.box()[0], p.box()[1], p.box()[2], p.box()[3], f);
            if (placed.isEmpty()) {
                Plan.Line l = PlanView.lines.get(i);
                for (int[] c : Roads.centreline(List.of(new int[]{l.x0(), l.z0()}, new int[]{l.x1(), l.z1()}))) if (!LineFloor.under(l, c[0], c[1])) mark(c[0], c[1], c[0], c[1], f);
            }
        }
    }

    /** @return the search's flag at a cell (the dev bridge): bit 1 blocked, bit 2 road..., -1 outside the sampled box or before a search */
    static int flagAt(int x, int z) {
        if (flags == null || box == null || x < box[0] || z < box[1] || x >= box[0] + box[2] || z >= box[1] + box[3]) return -1;
        return flags[(z - box[1]) * box[2] + (x - box[0])];
    }

    private static void mark(int x0, int z0, int x1, int z1, byte f) {
        for (int z = Math.max(z0, box[1]); z <= Math.min(z1, box[1] + box[3] - 1); z++)
            for (int x = Math.max(x0, box[0]); x <= Math.min(x1, box[0] + box[2] - 1); x++) flags[(z - box[1]) * box[2] + (x - box[0])] |= f;
    }

    /** Samples the next columns: ground, water / lava, unloaded or unclaimed (blocked). */
    private static void sample() {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        var claimed = Planner.claimed();
        int n = box[2] * box[3], stop = Math.min(n, next + COLUMNS_PER_FRAME);
        for (; next < stop; next++) {
            int x = box[0] + next % box[2], z = box[1] + next / box[2];
            Integer g = Planner.groundAt(x, z);
            if (g == null || !ColonyGeometry.footprintClaimed(x, z, x, z, claimed)) {
                ground[next] = g == null ? 64 : g;
                flags[next] |= Route.BLOCKED;
                continue;
            }
            ground[next] = g;
            var fluid = level.getFluidState(new BlockPos(x, g - 1, z));
            if (fluid.is(FluidTags.WATER)) flags[next] |= Route.WATER;
            else if (fluid.is(FluidTags.LAVA)) flags[next] |= Route.BLOCKED;
        }
        if (next >= n) {
            params = params();
            if (params == null) failed("no_pieces");
            else search();
        }
    }

    /** @return the search's parameters from the road family the tool draws with (null while its pieces load) */
    private static Route.Params params() {
        Plan.Line probe = LineView.next(from, to);
        PieceSets.Piece st = PieceCatalogPick.primary(probe, 0);
        int[] lens = PieceCatalogPick.runLengths(probe);
        if (st == null || lens.length == 0) return null;
        // The ends as the line tool would split them (a road's body: a T), for their arms and offsets.
        List<Plan.Line> split = new ArrayList<>(PlanView.lines);
        PlanRoute.split(split, from, PlanLines::locked);
        PlanRoute.split(split, to, PlanLines::locked);
        java.util.Set<Integer> armsFrom = PlanRoute.arms(split, from), armsTo = PlanRoute.arms(split, to), banEnd = new java.util.HashSet<>();
        for (int a : armsTo) banEnd.add((a + 2) % 4);
        int corner = PieceCatalogPick.expectedReach(probe, LineJointMenu.jointDefault), cap = PieceCatalogPick.reachOf(probe, PieceSets.Role.END);
        int offFrom = armsFrom.isEmpty() ? cap : PieceCatalogPick.expectedReach(probe, armsFrom.size() >= 2 ? Plan.J_TEE : LineJointMenu.jointDefault);
        int offTo = armsTo.isEmpty() ? cap : PieceCatalogPick.expectedReach(probe, armsTo.size() >= 2 ? Plan.J_TEE : LineJointMenu.jointDefault);
        // No piece for the joint: the road already there runs through its square, the route starts past it.
        if (!armsFrom.isEmpty() && offFrom == 0) offFrom = st.across() / 2 + 1;
        if (!armsTo.isEmpty() && offTo == 0) offTo = st.across() / 2 + 1;
        return new Route.Params(from, to, st.across() / 2, lens, offFrom, offTo, corner, Config.ROUTE_MAX_LENGTH.get(), Config.ROUTE_TURN_COST.get(),
                Route.SLOPE, Route.STEEP, false, 0, Route.BRIDGE, List.of(), Route.AVOID, armsFrom, banEnd, armsFrom.isEmpty(), armsTo.isEmpty(),
                pulledFrom, pulledTo);
    }

    private static void search() {
        cancelJob();
        Route.Grid g = new Route.Grid(box[0], box[1], box[2], box[3], ground, flags);
        Route.Params p = new Route.Params(params.start(), params.end(), params.half(), params.lens(), params.offStart(), params.offEnd(), params.corner(),
                params.maxLen(), params.turnCost(), params.slopeCost(), params.steepCost(), params.bridges(), params.bridgeMax(), params.bridgeCost(),
                List.copyOf(tried), params.avoidCost(), params.banStart(), params.banEnd(), params.freeStart(), params.freeEnd(), params.keepStart(), params.keepEnd());
        AtomicBoolean c = cancel;
        job = WORKER.submit(() -> Route.find(g, p, c::get));
        phase = Phase.ROUTING;
    }

    private static void answer() {
        Route.Result r;
        try {
            r = job.get();
        } catch (Exception e) {
            CityBuilder.LOGGER.warn("CityBuilder: route search failed", e);
            failed("no_route");
            return;
        }
        job = null;
        // The plan or the road options changed while it searched: the snapshot is stale, sample and search again, once
        // (then the result shows; Accept checks again).
        if (stamp != stamp() && restarts++ == 0) {
            tried.clear();
            begin();
            return;
        }
        if (r.fail() != null) {
            failed(r.fail());
            return;
        }
        for (List<int[]> t : tried)
            if (Route.same(t, r.points())) {
                failed("no_other");
                return;
            }
        points = fitEnds(new ArrayList<>(r.points()));
        length = 0;
        for (int k = 0; k + 1 < points.size(); k++) length += LineSnap.length(points.get(k), points.get(k + 1));
        fail = null;
        phase = Phase.PREVIEW;
        layPreview();
    }

    /**
     * The real layout's check of the search's estimate: a free end whose segment still leaves cells uncovered (its cap
     * or corner takes other than estimated) moves in by them, when the segment stays droppable. @return the points
     */
    private static List<int[]> fitEnds(List<int[]> pts) {
        for (int pass = 0; pass < 3; pass++) {
            Laid l = laid(pts);
            PieceCatalog.Layout lay = l.lay();
            int first = l.first(), n = pts.size() - 1;
            if (!lay.complete()) return pts;
            boolean moved = false;
            // The end first (a lone segment with both ends free keeps its start), then the start.
            for (int[] e : new int[][]{{n - 1, n, n - 1, Route.trimsEnd(params) ? 1 : 0}, {0, 0, 1, Route.trimsStart(params) && !(n == 1 && Route.trimsEnd(params)) ? 1 : 0}}) {
                int seg = e[0], k = e[1], toward = e[2], u = lay.shortened().get(first + seg);
                if (e[3] == 0 || u <= 0) continue;
                int cells = LineSnap.length(pts.get(seg), pts.get(seg + 1)) + 1;
                if (cells - u < lay.need().get(first + seg)) continue;
                int[] a = pts.get(k), b = pts.get(toward);
                pts.set(k, new int[]{a[0] + Integer.signum(b[0] - a[0]) * u, a[1] + Integer.signum(b[1] - a[1]) * u});
                moved = true;
                break;
            }
            if (!moved) return pts;
        }
        return pts;
    }

    private static void failed(String why) {
        fail = why;
        failCache = null;
        points = List.of();
        phase = Phase.FAILED;
        LineView.clearLive();
    }

    /** The route laid out with the plan (the ends split as the drop will): its pieces as the live ghosts. */
    private static void layPreview() {
        Laid l = laid(points);
        List<Plan.Line> all = l.all();
        PieceCatalog.Layout lay = l.lay();
        int first = l.first();
        List<PieceCatalog.Placed> ps = new ArrayList<>();
        gaps = 0;
        for (int k = first; k < all.size(); k++) {
            ps.addAll(lay.lines().get(k));
            gaps += lay.shortened().get(k);
        }
        int own = ps.size();
        int[] a = points.get(0), b = points.get(points.size() - 1);
        for (int k = 0; k < first; k++)
            if (onLine(all.get(k), a) || onLine(all.get(k), b)) for (PieceCatalog.Placed p : lay.lines().get(k)) if (!ps.contains(p)) ps.add(p);
        List<int[]> buildings = PlanView.buildingBoxes();
        List<Boolean> bad = new ArrayList<>();
        anyBad = false;
        for (int i = 0; i < ps.size(); i++) {
            PieceCatalog.Placed p = ps.get(i);
            boolean b0 = PlanView.bad(p, buildings);
            bad.add(b0);
            // Blocks Accept: the route's own pieces, and of the roads it joins only the pieces at its ends (the re-laid joint).
            if (b0 && (i < own || near(p.box(), a) || near(p.box(), b))) anyBad = true;
        }
        LineView.showPreview(ps, bad, a, b);
        laidAt = System.currentTimeMillis();
        laidComplete = lay.complete();
    }

    /** The plan with a route's segments added (its ends split as the drop will), laid out; {@code first}: the first route segment's index. */
    private record Laid(List<Plan.Line> all, int first, PieceCatalog.Layout lay) {
    }

    /**
     * Lays the route out with the plan. In Flat chain mode its segments share one level, the highest ground under any
     * of them ({@link #base}, what Accept drops them at), as a chain drawn by hand would end up.
     */
    private static Laid laid(List<int[]> pts) {
        List<Plan.Line> all = new ArrayList<>(PlanView.lines);
        PlanRoute.split(all, pts.get(0), PlanLines::locked);
        PlanRoute.split(all, pts.get(pts.size() - 1), PlanLines::locked);
        int first = all.size(), dy = LineView.heightFrom(pts.get(0));
        for (int k = 0; k + 1 < pts.size(); k++) {
            Plan.Line l = LineView.next(pts.get(k), pts.get(k + 1));
            l = l.withHeight(l.height(), dy, l.base());
            all.add(fills(k, pts.size() - 1) ? l.withFill(true) : l);
        }
        PieceCatalog.Layout lay = PieceCatalog.layout(all, PlanView.jointTypes);
        base = Plan.NO_BASE;
        if (LineView.heightMode != Plan.CHAIN) return new Laid(all, first, lay);
        for (int k = first; k < all.size(); k++) {
            int m = lay.heights().get(k)[1];
            if (m != Integer.MIN_VALUE) base = PieceLayoutHeights.chainBase(base, m);
        }
        if (base == Plan.NO_BASE) return new Laid(all, first, lay);
        for (int k = first; k < all.size(); k++) all.set(k, all.get(k).withHeight(Plan.CHAIN, all.get(k).dy(), base));
        return new Laid(all, first, PieceCatalog.layout(all, PlanView.jointTypes));
    }

    /** @return true when route segment {@code k} of {@code n} ends at a kept (door) end: its leftover is filled (Fill gaps) */
    private static boolean fills(int k, int n) {
        return params != null && (k == 0 && params.keepStart() || k == n - 1 && params.keepEnd());
    }

    /** @return true when piece box {x0, z0, x1, z1} holds cell c or a cell next to it */
    private static boolean near(int[] box, int[] c) {
        return c[0] >= box[0] - 1 && c[0] <= box[2] + 1 && c[1] >= box[1] - 1 && c[1] <= box[3] + 1;
    }

    private static boolean onLine(Plan.Line l, int[] c) {
        return c[0] >= Math.min(l.x0(), l.x1()) && c[0] <= Math.max(l.x0(), l.x1()) && c[1] >= Math.min(l.z0(), l.z1()) && c[1] <= Math.max(l.z0(), l.z1());
    }

    /**
     * @return the cell a click means: a planned road's end, else onto a road's body (a T), else the clicked cell; one on
     * or beside a building or plan entry (within the road's half width) moves just outside it, in front of a hut's door
     * when its blueprint has one, else to the nearest open side ({@link Route#pullOut}); the clicked cell when nothing
     * open is near (the search refuses it and says why)
     */
    static int[] pickCell(BlockHitResult hit) {
        pulled = false;
        double cx = hit.getLocation().x, cz = hit.getLocation().z, r = LineView.radius(hit);
        int[] c = {(int) Math.floor(cx), (int) Math.floor(cz)};
        var claimed = Planner.claimed();
        // Inside a building or plan entry: out to its door, before any road end the snap radius reaches (a street end
        // beside a hut took the click, and as the route's other end it was ignored).
        List<int[]> boxes = obstacles();
        List<int[][]> segs = new ArrayList<>();
        for (Plan.Line l : PlanView.lines) if (l.tool().equals("road") && !LineFloor.under(l, c[0], c[1])) segs.add(l.ends());
        int[] e = LineSnap.nearEndpoint(cx, cz, segs, r);
        for (int[] b : boxes)
            if (c[0] >= b[0] && c[0] <= b[2] && c[1] >= b[1] && c[1] <= b[3]) {
                // A road end in this same box (a hut's yard, under a single piece) is still snapped to.
                if (e != null && e[0] >= b[0] && e[0] <= b[2] && e[1] >= b[1] && e[1] <= b[3]) return e.clone();
                int[] out = Route.pullOut(c, boxes, half(c), (x, z) -> ColonyGeometry.footprintClaimed(x, z, x, z, claimed));
                pulled = out != null;
                return out == null ? c : out;
            }
        if (e != null) return e.clone();
        int[] best = null;
        double bd = r * r;
        for (int[][] s : segs)
            for (int[] q : Roads.centreline(List.of(s[0], s[1]))) {
                double d = (q[0] + 0.5 - cx) * (q[0] + 0.5 - cx) + (q[1] + 0.5 - cz) * (q[1] + 0.5 - cz);
                if (d <= bd) {
                    bd = d;
                    best = q;
                }
            }
        if (best != null) return best.clone();
        int[] out = Route.pullOut(c, boxes, half(c),(x, z) -> ColonyGeometry.footprintClaimed(x, z, x, z, claimed));
        pulled = out != null && out != c;
        return out == null ? c : out;
    }

    // The road's half width the tool would draw at c.
    private static int half(int[] c) {
        PieceSets.Piece st = PieceCatalogPick.primary(LineView.next(c, c), 0);
        return st == null ? 2 : st.across() / 2;
    }

    /** A building or plan entry an end can't lie on: its box {x0, z0, x1, z1, front, door} and its name. */
    private record Obstacle(int[] box, String name) {
    }

    /** @return the colony's buildings and the plan's entries as {@link Route#pullOut} boxes */
    static List<int[]> obstacles() {
        List<int[]> out = new ArrayList<>();
        for (Obstacle o : named()) out.add(o.box());
        return out;
    }

    private static List<Obstacle> named() {
        List<Obstacle> out = new ArrayList<>();
        var colony = Planner.colony();
        if (colony != null)
            for (var b : colony.getClientBuildingManager().getBuildings().values()) {
                String path = b.getStructurePath(), now = com.volcanicmg.mccitybuilder.planner.HutCatalog.levelPath(path, Math.max(1, b.getBuildingLevel()));
                out.add(new Obstacle(box(Planner.box(b), Blueprints.front(b.getStructurePack(), now != null ? now : path, b.getRotationMirror()), b.getPosition().getX(),
                        b.getPosition().getZ()), net.minecraft.network.chat.Component.translatable(b.getBuildingDisplayName()).getString()));
            }
        var rms = com.ldtteam.structurize.api.RotationMirror.values();
        for (Plan.Entry en : PlanView.entries) {
            String name = en.isHut() ? net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse(en.hut())).getName().getString()
                    : en.path().substring(en.path().lastIndexOf('/') + 1).replace(".blueprint", "");
            out.add(new Obstacle(box(en.box(), Blueprints.front(en.pack(), en.path(), rms[Math.floorMod(en.rot(), rms.length)]), en.x(), en.z()), name));
        }
        return out;
    }

    // A 6-int world box and a blueprint front {side, dx, dz} (null: unknown) as a pullOut box.
    private static int[] box(int[] b, int[] front, int x, int z) {
        int side = front == null ? -1 : front[0], at = front == null ? 0 : side % 2 == 0 ? z + front[2] : x + front[1];
        return new int[]{b[0], b[2], b[3], b[5], side, at};
    }

    /**
     * @return why an end the search refused as blocked can't be there: inside or beside a building / plan entry (named),
     * outside the colony's claims (or not loaded), on a planned wall; null when none of these is found
     */
    private static net.minecraft.network.chat.Component blockedWhy(int[] c, boolean start) {
        int h = params != null ? params.half() : half(c);
        for (Obstacle o : named()) {
            int[] b = o.box();
            if (c[0] >= b[0] - h && c[0] <= b[2] + h && c[1] >= b[1] - h && c[1] <= b[3] + h)
                return net.minecraft.network.chat.Component.translatable(start ? "mccitybuilder.route.fail.inside_start" : "mccitybuilder.route.fail.inside_end", o.name());
        }
        var claimed = Planner.claimed();
        for (int dz = -h; dz <= h; dz++)
            for (int dx = -h; dx <= h; dx++)
                if (!ColonyGeometry.footprintClaimed(c[0] + dx, c[1] + dz, c[0] + dx, c[1] + dz, claimed) || Planner.groundAt(c[0] + dx, c[1] + dz) == null)
                    return net.minecraft.network.chat.Component.translatable(start ? "mccitybuilder.route.fail.border_start" : "mccitybuilder.route.fail.border_end");
        if (flags != null && box != null)
            for (int dz = -h; dz <= h; dz++)
                for (int dx = -h; dx <= h; dx++)
                    if ((flagAt(c[0] + dx, c[1] + dz) & Route.BLOCKED) != 0) return net.minecraft.network.chat.Component.translatable(start ? "mccitybuilder.route.fail.planned_start" : "mccitybuilder.route.fail.planned_end");
        return null;
    }

    /** @return the number of turns in the shown route */
    static int turns() {
        return Math.max(0, points.size() - 2);
    }

    /** The route's centreline (cyan), its start and end cells, the hovered cell (white). */
    static void renderWorld(PoseStack pose, VertexConsumer lines) {
        for (int k = 0; k + 1 < points.size(); k++) {
            int[] a = points.get(k), b = points.get(k + 1);
            LineRender.segment(pose, lines, a[0] + 0.5f, a[1] + 0.5f, b[0] + 0.5f, b[1] + 0.5f, LineView.groundY(a[0], a[1]) + 1.2f, 0.9f);
        }
        for (int[] c : new int[][]{from, to, hover}) {
            if (c == null) continue;
            int y = LineView.groundY(c[0], c[1]);
            boolean white = c == hover;
            LevelRenderer.renderLineBox(pose, lines, c[0], y, c[1], c[0] + 1, y + (white ? 0.4 : 1.2), c[1] + 1, white ? 1f : 0.3f, white ? 1f : 0.9f, 1f, 1f);
        }
    }

    /** @return the line under the panel / at the cursor for the current phase */
    static net.minecraft.network.chat.Component status() {
        return switch (phase) {
            case START -> net.minecraft.network.chat.Component.translatable("mccitybuilder.route.pick_start");
            case END -> net.minecraft.network.chat.Component.translatable("mccitybuilder.route.pick_end");
            case SAMPLING, ROUTING -> net.minecraft.network.chat.Component.translatable("mccitybuilder.route.busy");
            case PREVIEW -> net.minecraft.network.chat.Component.translatable(gaps > 0 ? "mccitybuilder.route.found_gap" : "mccitybuilder.route.found", length,
                    net.minecraft.network.chat.Component.translatable(turns() == 1 ? "mccitybuilder.route.turns_one" : "mccitybuilder.route.turns", turns()),
                    net.minecraft.network.chat.Component.translatable(gaps == 1 ? "mccitybuilder.route.cells_one" : "mccitybuilder.route.cells", gaps));
            case FAILED -> failText();
        };
    }

    // The failure's text, worked out once per failure (failed() clears it).
    private static net.minecraft.network.chat.Component failCache;

    // A blocked end says which and why; other failures their own line.
    private static net.minecraft.network.chat.Component failText() {
        if (failCache == null) failCache = failWhy();
        return failCache;
    }

    private static net.minecraft.network.chat.Component failWhy() {
        if ("blocked".equals(fail))
            for (int k = 0; k < 2; k++) {
                int[] c = k == 0 ? from : to;
                var why = c == null ? null : blockedWhy(c, k == 0);
                if (why != null) return why;
            }
        return net.minecraft.network.chat.Component.translatable("mccitybuilder.route.fail." + fail, Config.ROUTE_MAX_LENGTH.get());
    }

    /** @return the cell the floating Accept / Try another / Cancel bar sits under: the route's end */
    static int[] barAnchor() {
        return phase == Phase.PREVIEW || phase == Phase.FAILED && to != null ? to : null;
    }

    /** @return the mode's state for the dev bridge: phase, why it failed, length, turns, gaps and points "x,z x,z ..." */
    static String describe() {
        StringBuilder sb = new StringBuilder(on ? phase.name().toLowerCase() : "off");
        if (fail != null) sb.append(" fail=").append(fail).append(" msg=").append(failText().getString().replace(' ', '_'));
        for (int[] c : new int[][]{from, to}) if (c != null) sb.append(c == from ? " from=" : " to=").append(c[0]).append(',').append(c[1]);
        // An end refused as blocked: the flags within the road's half width of each end, per cell "x,z:f".
        if ("blocked".equals(fail) && box != null && params != null)
            for (int[] c : new int[][]{from, to}) {
                sb.append(" near=");
                for (int dz = -params.half(); dz <= params.half(); dz++)
                    for (int dx = -params.half(); dx <= params.half(); dx++) {
                        int x = c[0] + dx - box[0], z = c[1] + dz - box[1];
                        if (x >= 0 && z >= 0 && x < box[2] && z < box[3] && flags[z * box[2] + x] != 0)
                            sb.append(c[0] + dx).append(',').append(c[1] + dz).append(':').append(flags[z * box[2] + x]).append(';');
                    }
            }
        if (!points.isEmpty()) {
            sb.append(" len=").append(length).append(" turns=").append(turns()).append(" gaps=").append(gaps).append(" pts=");
            for (int[] p : points) sb.append(p[0]).append(',').append(p[1]).append(' ');
        }
        return sb.toString().trim();
    }
}
