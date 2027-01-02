package com.volcanicmg.mccitybuilder;

import com.volcanicmg.mccitybuilder.planner.Adopt;
import com.volcanicmg.mccitybuilder.planner.CameraMath;
import com.volcanicmg.mccitybuilder.planner.ColonyGeometry;
import com.volcanicmg.mccitybuilder.planner.Costs;
import com.volcanicmg.mccitybuilder.planner.Materials;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutGround;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes;
import com.volcanicmg.mccitybuilder.planner.QueueIcons;
import com.volcanicmg.mccitybuilder.planner.DroneCamera;
import com.volcanicmg.mccitybuilder.planner.PlacementState;
import com.volcanicmg.mccitybuilder.planner.Hints;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.QueueOrder;
import com.volcanicmg.mccitybuilder.planner.TerrainFollow;
import com.volcanicmg.mccitybuilder.planner.CameraRig;
import com.volcanicmg.mccitybuilder.planner.LineSnap;
import com.volcanicmg.mccitybuilder.planner.JointCount;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanText;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import com.volcanicmg.mccitybuilder.planner.PlanRoute;
import com.volcanicmg.mccitybuilder.planner.PlanFacing;
import com.volcanicmg.mccitybuilder.planner.PlanMove;
import com.volcanicmg.mccitybuilder.planner.Route;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Assert-based checks of the pure logic ({@code ./gradlew selfCheck}, part of {@code check}). */
public final class SelfCheck {
    private SelfCheck() {
    }

    private static Map<Long, Integer> endCounts(List<Plan.Line> lines) {
        Map<Long, Integer> out = new java.util.HashMap<>();
        for (Plan.Line l : lines) for (int[] e : l.ends()) out.merge(Plan.cell(e[0], e[1]), 1, Integer::sum);
        return out;
    }

    /** Roads below the surface: following a cave floor, laying levels out apart, saving, and what the tool doesn't see. */
    private static void lineLevels(Plan.Line top) {
        // Floor at 10, a step up at x 5..9 (12), a pit at x 12..13 (deep), rock from x 16; a roof at 20.
        com.volcanicmg.mccitybuilder.planner.LineLevels.Solid cave = (x, y, z) -> y >= 20 || x >= 16 || y < (x >= 5 && x <= 9 ? 12 : x == 12 || x == 13 ? -20 : 10);
        var low = top.withNear(10);
        int[] p = com.volcanicmg.mccitybuilder.planner.LineLevels.profile(low, cave);
        check(p.length == 21 && p[4] == 10 && p[5] == 12 && p[9] == 12 && p[10] == 10 && p[12] == 10 && p[14] == 10 && p[20] == 10, "a cave road follows its floor, bridges a pit and goes on through rock: " + java.util.Arrays.toString(p));
        com.volcanicmg.mccitybuilder.planner.LineLevels.At at = (l, x, z) -> l.near() == Plan.NO_BASE ? 64 : l.near();
        var cross = new Plan.Line("road", 20, 0, 20, 9, "birch", "fancy", 1, -1, false, false);
        check(java.util.Arrays.equals(com.volcanicmg.mccitybuilder.planner.LineLevels.groups(List.of(top, cross, low, cross.withNear(11), cross.withNear(63)), at), new int[]{0, 0, 3, 3, 0}),
                "segments are laid out with those they meet at their level");
        check(PlanText.readLines(PlanText.write(List.of(), List.of(low, cross))).equals(List.of(low, cross)), "a segment's cave level is saved");
        check(!PlanText.write(List.of(), List.of(top, cross)).contains("\nU\t"), "a surface plan is saved as before");
        // Two segments with the same ends, one below: each keeps its own flags, level and built pieces.
        var under = low.withFill(true).asBuilt();
        var lp = new Plan.BuiltPiece(0, 0, 20, 0, "a.blueprint", 0, 0, 9, 0, 0, 0, 7, 4, "STRAIGHT", 10);
        var tp = new Plan.BuiltPiece(0, 0, 20, 0, "a.blueprint", 0, 0, 63, 0, 0, 0, 7, 4, "STRAIGHT");
        String both = PlanText.write(List.of(), List.of(top.asBuilt(), under), Map.of(), Map.of(PlanBuilt.lineKey(top), List.of(tp), PlanBuilt.lineKey(under), List.of(lp)));
        check(PlanText.readLines(both).equals(List.of(top.asBuilt(), under)), "stacked segments are saved apart: " + PlanText.readLines(both));
        var bs = PlanText.readBuilt(both);
        check(bs.size() == 2 && bs.get(PlanBuilt.lineKey(top)).equals(List.of(tp)) && bs.get(PlanBuilt.lineKey(under)).equals(List.of(lp)), "so are their built pieces");
        // A tunnel level with the foot of a hill: the road over the hill meets it at the foot, not at the top.
        com.volcanicmg.mccitybuilder.planner.LineLevels.At was = Plan.levels;
        try {
            Plan.levels = (l, x, z) -> l.near() == Plan.NO_BASE ? 64 + Math.min(x, 16) : l.near();
            var tunnel = new Plan.Line("road", 12, -8, 12, 8, "birch", "fancy", 1, -1, false, false);
            check(PlanRoute.crossings(List.of(tunnel.withNear(64)), top, Plan.Line::built).isEmpty(), "a road over a tunnel doesn't cross it");
            check(PlanRoute.crossings(List.of(tunnel), top, Plan.Line::built).size() == 1 && PlanRoute.crossings(List.of(tunnel.withNear(75)), top, Plan.Line::built).size() == 1, "one at its level does");
            var hill = new java.util.ArrayList<>(List.of(top, tunnel.withNear(64)));
            check(PlanRoute.splitThrough(hill, top, Plan.Line::built).size() == 1 && hill.size() == 2, "nor splits it");
        } finally {
            Plan.levels = was;
        }
        try {
            Plan.away = java.util.Set.of(top);
            var ls = new java.util.ArrayList<>(List.of(top, low));
            check(PlanRoute.split(ls, new int[]{8, 0}, Plan.Line::built) == 1 && ls.size() == 3 && ls.get(0).equals(top) && ls.get(1).near() == 10, "a split in a cave leaves the road above whole: " + ls);
        } finally {
            Plan.away = java.util.Set.of();
        }
    }

    public static void main(String[] args) throws Exception {
        camera();
        drone();
        placement();
        queue();
        colonyGeometry();
        costs();
        materials();
        catalog();
        overlays();
        plans();
        roads();
        lines();
        groundOffsets();
        snapshots();
        hintsAndLang();
        pieceSetDetection();
        slopes();
        singles();
        builtInSettings();
        routes();
        builtTees();
        adoption();
        System.out.println("CityBuilder self-check passed");
    }

    private static void materials() {
        Map<String, Integer> roads = Costs.newMap(), huts = Costs.newMap();
        Costs.add(roads, "minecraft:stone_bricks", 100);
        Costs.add(roads, "minecraft:stone_bricks", 40);
        Costs.add(roads, "minecraft:gravel", 10);
        Costs.add(huts, "minecraft:stone_bricks", 60);
        Costs.add(huts, "minecraft:oak_planks", 30);
        Costs.add(huts, "minecraft:dirt", 0);
        Map<String, Integer> have = Map.of("minecraft:stone_bricks", 150, "minecraft:oak_planks", 40);
        // Built pieces never reach the maps (the caller skips built lines), so "built excluded" is by construction.
        check(Materials.merge(roads, huts).get("minecraft:stone_bricks") == 200 && !Materials.merge(roads, huts).containsKey("minecraft:dirt"), "materials: merge sums items");
        Materials.View all = Materials.view(roads, huts, Materials.Tab.ALL, have);
        check(all.need() == 240 && all.missing() == 50 + 10, "materials: all tab totals and shortfall " + all.need() + "/" + all.missing());
        check(all.rows().get(0).item().equals("minecraft:stone_bricks") && all.rows().get(0).missing() == 50, "materials: most missing first");
        check(all.rows().get(all.rows().size() - 1).missing() == 0, "materials: extra stock is no negative shortfall");
        Materials.View r = Materials.view(roads, huts, Materials.Tab.ROADS, have), h = Materials.view(roads, huts, Materials.Tab.HUTS, have);
        check(r.need() == 150 && r.missing() == 10 && r.rows().size() == 2, "materials: roads tab has road pieces only");
        check(h.need() == 90 && h.missing() == 0 && h.rows().size() == 2, "materials: huts tab has huts only, covered by stock");
        check(Materials.view(Map.of(), Map.of(), Materials.Tab.ALL, have).rows().isEmpty(), "materials: nothing planned, no rows");
        check(HutCatalog.levelPaths("fundamentals/baker3.blueprint", 3, true).equals(List.of("fundamentals/baker1.blueprint", "fundamentals/baker2.blueprint", "fundamentals/baker3.blueprint")), "materials: a level-3 hut is built through levels 1-3");
        check(HutCatalog.levelPaths("fundamentals/baker1.blueprint", 1, true).size() == 1 && HutCatalog.levelPaths("decos/bench3.blueprint", 3, false).size() == 1, "materials: level 1 and decorations count their own blueprint");
        check(Materials.allowed(null, 0, 2000) && !Materials.allowed(1000L, 2500, 2000) && Materials.allowed(1000L, 3000, 2000), "materials: one request per 2 s");
    }

    private static void camera() {
        double[] f = CameraMath.forward(0, 0);
        check(near(f, 0, 0, 1), "yaw 0 looks south (+Z)");
        check(near(CameraMath.forward(90, 0), -1, 0, 0), "yaw 90 looks west (-X)");
        check(near(CameraMath.forward(0, 90), 0, -1, 0), "pitch 90 looks straight down");
        check(near(CameraMath.ray(30, 60, 70, 16 / 9.0, 0, 0), CameraMath.forward(30, 60)), "centre ray = forward");
        // Facing south, level: the right edge of the screen is west (-X), the top is up.
        double[] r = CameraMath.ray(0, 0, 90, 1, 1, 0), u = CameraMath.ray(0, 0, 90, 1, 0, 1);
        check(r[0] < 0 && Math.abs(r[1]) < 1e-9 && r[2] > 0 && Math.abs(Math.abs(r[0]) - r[2]) < 1e-9, "right edge at 45° west of south (fov 90)");
        check(u[1] > 0 && Math.abs(u[0]) < 1e-9 && Math.abs(u[1] - u[2]) < 1e-9, "top edge at 45° up");
        // Looking down at 60°, the bottom of the screen hits the ground closer than the centre.
        double[] c = CameraMath.ray(0, 60, 70, 1.5, 0, 0), b = CameraMath.ray(0, 60, 70, 1.5, 0, -1);
        check(b[1] / Math.hypot(b[0], b[2]) < c[1] / Math.hypot(c[0], c[2]), "lower rays are steeper");
        double[] p = CameraMath.pan(0, 0, 0, 0, 5);
        check(Math.abs(p[0]) < 1e-9 && Math.abs(p[1] - 5) < 1e-9, "pan ahead facing south moves +Z");
        p = CameraMath.pan(0, 0, 0, 3, 0);
        check(Math.abs(p[0] + 3) < 1e-9 && Math.abs(p[1]) < 1e-9, "pan right facing south moves -X");
        p = CameraMath.pan(0, 0, 90, 0, 2);
        check(Math.abs(p[0] + 2) < 1e-9 && Math.abs(p[1]) < 1e-9, "pan ahead facing west moves -X");
        double[] k = CameraMath.clampToCircle(30, 40, 0, 0, 10);
        check(Math.abs(Math.hypot(k[0], k[1]) - 10) < 1e-9 && Math.abs(k[0] / k[1] - 0.75) < 1e-9, "clamp keeps direction, radius 10");
        check(near2(CameraMath.clampToCircle(3, 4, 0, 0, 10), 3, 4), "inside stays put");
        check(CameraMath.clamp(5, 10, 20) == 10 && CameraMath.clamp(25, 10, 20) == 20, "clamp");
        // Easing is frame-rate independent: two half steps land where one full step does, and it settles.
        double one = CameraMath.ease(0, 10, 0.1, 0.15), two = CameraMath.ease(CameraMath.ease(0, 10, 0.05, 0.15), 10, 0.05, 0.15);
        check(Math.abs(one - two) < 1e-9 && one > 0 && one < 10, "ease frame-rate independent");
        check(Math.abs(CameraMath.ease(0, 10, 0.6, 0.15) - 10) < 0.2, "settles within ~0.6 s");
        check(CameraMath.ease(3, 10, 0, 0.15) == 3, "no time, no move");
        // Terrain height: a single spike (a tree trunk, a tower) does not lift the camera target; a plateau does.
        int[] flat = {64, 64, 65, 64, 64, 63, 64, 64, 90};
        check(CameraMath.quantile(flat, 0.75, 0) == 64, "spike ignored: " + CameraMath.quantile(flat, 0.75, 0));
        int[] hill = {64, 64, 70, 70, 70, 70, 70, 70, 70};
        check(CameraMath.quantile(hill, 0.75, 0) == 70, "plateau followed");
        check(CameraMath.quantile(new int[0], 0.75, 42) == 42, "no samples = fallback");
    }

    /**
     * The height settles and stays put over awkward terrain. The screen-centre ground is modelled the bad way (it
     * depends on the camera's own height: a cliff edge seen from above or below), the ceiling uses the terrain under
     * the camera, a tower gives clearance, and the render distance gives a low ceiling.
     */
    private static void settles() {
        record Case(String name, double under, double obstacle, double maxAbove, double start) {
        }
        for (Case k : List.of(new Case("cliff edge", 64, 64, 160, 230), new Case("deep valley", 20, 20, 160, 200),
                new Case("tall building", 64, 140, 160, 150), new Case("low render distance", 64, 64, 112, 230),
                new Case("ceiling under the clearance", 64, 190, 112, 230))) {
            DroneCamera d = new DroneCamera(0, k.start(), 0, 0);
            d.maxAbove = k.maxAbove();
            double last = Double.NaN;
            for (int i = 0; i < 1200; i++) {
                double centre = d.y() > 150 ? 20 : 90;
                d.limitCeiling(k.under());
                d.update(1 / 60.0, 0, 0, 1, centre, k.obstacle());
                if (i == 1199 - 60) last = d.y();
            }
            check(Math.abs(d.y() - last) < 1e-3, "height settles: " + k.name() + " " + last + " -> " + d.y());
            check(d.y() >= k.obstacle() + DroneCamera.CLEARANCE - 0.01, "clearance wins over the ceiling: " + k.name());
            if (k.maxAbove() < DroneCamera.MAX_ABOVE)
                check(d.altitudeTarget <= k.under() + k.maxAbove() + DroneCamera.CEILING_SLACK, "under the ceiling: " + k.name());
        }
        // Render distance 12 (no cap): terrain under the camera 30 below the centre ground must not cut the zoom-out.
        DroneCamera far = new DroneCamera(0, 100, 0, 0);
        for (int i = 0; i < 100; i++) far.scroll(-1, 64, 320);
        for (int i = 0; i < 300; i++) {
            far.limitCeiling(34);
            far.update(1 / 60.0, 0, 0, 1, 64, 34);
        }
        check(far.altitudeTarget == 64 + DroneCamera.MAX_ABOVE, "full zoom-out kept at rd 12: " + far.altitudeTarget);
    }

    /** Terrain follow: a 40-block plateau step is followed smoothly to the same height above ground; ±2 noise is ignored. */
    private static void follows() {
        TerrainFollow f = new TerrainFollow();
        DroneCamera d = new DroneCamera(0, 64 + 50, 0, 0);
        double peak = 0, prev = d.altitude;
        boolean monotonic = true;
        for (int i = 0; i < 1200; i++) {
            d.x = i * 0.2;
            // Broad median: low ground, then a plateau 40 higher once the camera is well over it, with ±2 noise.
            double raw = (d.x > 60 ? 104 : 64) + (i % 2 == 0 ? 2 : -2);
            d.shiftAltitude(f.step(raw, 1 / 60.0));
            d.update(1 / 60.0, 0, 0, 1, raw, 0);
            if (i > 0 && d.altitude < prev - 1e-9) monotonic = false;
            prev = d.altitude;
            peak = Math.max(peak, d.altitude);
        }
        check(Math.abs(d.altitude - 104 - 50) <= TerrainFollow.DEADBAND, "same height above the plateau: " + (d.altitude - 104));
        check(peak <= 104 + 50 + TerrainFollow.DEADBAND + 1e-6 && monotonic, "no overshoot or oscillation: peak " + peak);
        TerrainFollow n = new TerrainFollow();
        double moved = 0;
        for (int i = 0; i < 600; i++) moved += Math.abs(n.step(64 + (i % 3 - 1) * 2, 1 / 60.0));
        check(moved == 0, "±2 noise doesn't move the camera: " + moved);
    }

    /**
     * No jumps: panning over rough terrain (±30 hills, 12-block buildings) into an unloaded area, with the centre ray
     * missing every 10th frame, keeps the camera's per-frame height change and its second difference small; a far
     * turn pivot and a far zoom-to-cursor hit move the camera only a little; the zoom limit ignores the centre hit.
     */
    private static void noJumps() {
        CameraMath.Heights hm = (bx, bz) -> bz > 500 ? null
                : (int) Math.round(64 + 30 * Math.sin(bx / 23.0) * Math.cos(bz / 31.0) + (Math.floorMod(bx * 7 + bz * 13, 9) == 0 ? 12 : 0));
        DroneCamera d = new DroneCamera(0, 130, 0, 0);
        TerrainFollow f = new TerrainFollow();
        double broad = Double.NaN, prevY = d.y(), prevDy = 0, maxDy = 0, maxDdy = 0;
        for (int i = 0; i < 1800; i++) {
            if (i % 15 == 0) broad = CameraMath.sampleQuantile(d.x, d.z, 28, 4, 0.5, Double.isNaN(broad) ? 64 : broad, hm);
            d.shiftAltitude(f.step(broad, 1 / 60.0));
            d.limitCeiling(f.baseline());
            double obstacle = Double.NEGATIVE_INFINITY;
            for (int dx = -3; dx <= 3; dx += 3)
                for (int dz = -3; dz <= 3; dz += 3) {
                    Integer h = hm.at((int) Math.floor(d.x) + dx, (int) Math.floor(d.z) + dz);
                    if (h != null) obstacle = Math.max(obstacle, h);
                }
            Integer c = hm.at((int) d.x, (int) d.z + 40);
            double centre = i % 10 == 0 || c == null ? Double.NaN : c;
            d.update(1 / 60.0, 0, 1, 1.2, centre, Double.isInfinite(obstacle) ? 0 : obstacle);
            double dy = d.y() - prevY;
            if (i > 1) {
                maxDy = Math.max(maxDy, Math.abs(dy));
                maxDdy = Math.max(maxDdy, Math.abs(dy - prevDy));
            }
            prevY = d.y();
            prevDy = dy;
        }
        check(d.z > 520, "panned into the unloaded area: " + d.z);
        check(maxDy < 1.0 && maxDdy < 0.25, "smooth height over rough terrain: max dy " + maxDy + ", max d2y " + maxDdy);
        // A far pivot (the horizon) during a turn: the camera turns in place instead of swinging away.
        DroneCamera t = new DroneCamera(0, 100, 0, 0);
        double bx = t.camX(), bz = t.camZ();
        t.turn(new double[]{0, 64, 900}, 30, 0);
        t.update(1 / 60.0, 0, 0, 1, 64, 64);
        check(Math.hypot(t.x - bx, t.z - bz) < 1e-9 && Math.hypot(t.camX() - bx, t.camZ() - bz) < 1, "far pivot: turn in place");
        // A near pivot still orbits, but the drawn position glides (capped per frame).
        DroneCamera o = new DroneCamera(0, 100, 0, 0);
        double[] piv = o.centreOn(64);
        o.turn(piv, 90, 0);
        double ox = o.camX(), oz = o.camZ();
        o.update(1 / 60.0, 0, 0, 1, 64, 64);
        check(Math.hypot(o.camX() - ox, o.camZ() - oz) <= Math.max(DroneCamera.MIN_HSPEED, DroneCamera.HSPEED_PER_BLOCK * 36) / 60.0 + 1e-9, "orbit jump becomes a glide");
        // Zoom-to-cursor with a cursor hit 600 blocks away: the shift stays within twice the altitude change.
        double[] s = CameraMath.zoomShift(600, 0, 1, 6);
        check(Math.hypot(s[0], s[1]) <= 12 + 1e-9, "far cursor hit can't throw the camera");
        // One height reference: ocean vs mountain at the centre, same baseline → same zoom-out limit.
        DroneCamera ocean = new DroneCamera(0, 100, 0, 0), mountain = new DroneCamera(0, 100, 0, 0);
        for (int i = 0; i < 100; i++) {
            ocean.scroll(-1, 70, 320);
            mountain.scroll(-1, 70, 320);
            ocean.update(1 / 60.0, 0, 0, 1, 40, 70);
            mountain.update(1 / 60.0, 0, 0, 1, 140, 70);
        }
        check(ocean.altitudeTarget == mountain.altitudeTarget && ocean.altitudeTarget == 70 + DroneCamera.MAX_ABOVE, "max altitude ignores the centre hit");
    }

    /**
     * Never inside the ground: zooming fully in over a 40-high tower on flat land, panning low onto a cliff top, and
     * zoom-to-cursor carrying the camera onto a mountain keep the drawn height at or above surface + clearance on
     * every frame.
     */
    private static void neverUnderground() {
        // Tower: baseline 64 (flat land), local surface 104.
        DroneCamera t = new DroneCamera(0, 130, 0, 0);
        t.groundTop = 104;
        for (int i = 0; i < 300; i++) {
            t.scroll(1, 64, 320);
            t.update(1 / 60.0, 0, 0, 1, 64, 104);
            check(t.y() >= 104 + DroneCamera.CLEARANCE - 1e-9, "tower: above the roof on frame " + i + ": " + t.y());
        }
        check(t.altitudeTarget >= 104 + t.minAbove - 1e-9, "zoom minimum respects the tower: " + t.altitudeTarget);
        // Cliff: low over flat land, then the surface jumps 40 up under the camera.
        DroneCamera c = new DroneCamera(0, 76, 0, 0);
        for (int i = 0; i < 300; i++) {
            double surface = i < 100 ? 64 : 104;
            c.update(1 / 60.0, 0, 1, 1.2, 64, surface);
            check(c.y() >= surface + DroneCamera.CLEARANCE - 1e-9, "cliff: never under the top on frame " + i + ": " + c.y());
        }
        // Zoom-to-cursor toward a mountain: the camera moves over it while descending.
        DroneCamera m = new DroneCamera(0, 120, 0, 0);
        for (int i = 0; i < 300; i++) {
            m.scroll(1, 64, 320);
            double[] s = CameraMath.zoomShift(0, 200, 1, 3);
            m.z += s[1];
            double surface = m.z > 30 ? 64 + Math.min(80, (m.z - 30) * 2) : 64;
            m.update(1 / 60.0, 0, 0, 1, 64, surface);
            check(m.y() >= surface + DroneCamera.CLEARANCE - 1e-9, "mountain: never inside on frame " + i + ": " + m.y());
        }
    }

    /** A synthetic world for {@link CameraRig}: buildings count for both heights, trees only for the surface. */
    private record Terrain(java.util.function.IntBinaryOperator ground, java.util.function.IntBinaryOperator trees) implements com.volcanicmg.mccitybuilder.planner.CameraRig.World {
        public Integer ground(int x, int z) {
            return ground.applyAsInt(x, z);
        }

        public Integer surface(int x, int z) {
            return Math.max(ground.applyAsInt(x, z), trees.applyAsInt(x, z));
        }
    }

    /** Fails if the height moved more than the speed cap allowed this frame (no snaps). */
    private static double capped(com.volcanicmg.mccitybuilder.planner.CameraRig r, double prevY, String what) {
        double dy = r.drone.y() - prevY;
        check(Math.abs(dy) <= r.drone.vStep() + 1e-6, what + ": snapped " + dy + " (cap " + r.drone.vStep() + ")");
        return r.drone.y();
    }

    /** Fails if the drawn camera is inside, or closer than the floor gap above, the surface right around it. */
    private static void aboveSurface(com.volcanicmg.mccitybuilder.planner.CameraRig r, Terrain w, String what) {
        DroneCamera d = r.drone;
        int cx = (int) Math.floor(d.camX()), cz = (int) Math.floor(d.camZ());
        // The hard floor's gap right under it (the full clearance is eased in on top).
        check(d.y() >= w.surface(cx, cz) + CameraRig.FLOOR_GAP - 1e-6, what + ": below surface + floor gap at y " + d.y());
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) check(d.y() > w.surface(cx + dx, cz + dz), what + ": inside a block at y " + d.y());
    }

    /**
     * The real per-frame loop end to end (CameraRig: baseline sampling, follow, ceiling, step with the hard floor) over
     * synthetic terrain: open, scroll fully out (baseline + 160 within 3 s), scroll fully in (stops at max(baseline,
     * local surface) + minHeight), never inside the ground; on flat land, a hill, a tower; and panning at normal and
     * fast speed into a 60-block cliff wall while low.
     */
    /** Per-frame smoothness of one camera run: max |second difference| of drawn x / y / z, dy sign flips, holds, speeds. */
    private record Jerk(double x, double y, double z, int flips, double minSpeed, double maxSpeed, double lowY, double highY, double minR, double maxR) {
        @Override
        public String toString() {
            return String.format("jerk x %.4f y %.4f z %.4f, dy flips %d, h speed %.2f..%.2f, y %.1f..%.1f", x, y, z, flips, minSpeed, maxSpeed, lowY, highY)
                    + (Double.isNaN(minR) ? "" : String.format(", orbit radius %.2f..%.2f", minR, maxR));
        }
    }

    /**
     * Runs the rig for {@code frames} at 60 fps with fixed input (orbiting the screen-centre ground point when
     * {@code turn} is set, the centre ground read off the terrain like the client's ray), after a 2 s settle.
     */
    private static Jerk jerk(com.volcanicmg.mccitybuilder.planner.CameraRig r, Terrain w, int frames, double ahead, double turn, String what) {
        double dt = 1 / 60.0;
        java.util.function.Supplier<Double> centre = () -> {
            double[] c = r.drone.centreOn(64);
            return c == null ? Double.NaN : (double) w.ground((int) Math.floor(c[0]), (int) Math.floor(c[2]));
        };
        for (int i = 0; i < 120; i++) r.frame(w, dt, 0, 0, 0, null, 1.2, centre.get());
        double[] pivot = turn != 0 ? r.drone.centreOn(64) : null;
        List<double[]> p = new java.util.ArrayList<>();
        double minR = Double.NaN, maxR = Double.NaN;
        for (int i = 0; i < frames; i++) {
            r.frame(w, dt, 0, ahead, turn, pivot, 1.2, centre.get());
            if (pivot != null) {
                double rad = Math.hypot(pivot[0] - r.drone.x, pivot[2] - r.drone.z);
                minR = Double.isNaN(minR) ? rad : Math.min(minR, rad);
                maxR = Double.isNaN(maxR) ? rad : Math.max(maxR, rad);
            }
            aboveSurface(r, w, what);
            p.add(new double[]{r.drone.camX(), r.drone.y(), r.drone.camZ()});
        }
        double[] j = new double[3];
        int flips = 0;
        double lastDy = 0, minS = Double.MAX_VALUE, maxS = 0, lowY = Double.MAX_VALUE, highY = -Double.MAX_VALUE;
        for (double[] q : p) {
            lowY = Math.min(lowY, q[1]);
            highY = Math.max(highY, q[1]);
        }
        for (int i = 1; i < p.size() - 1; i++) {
            for (int k = 0; k < 3; k++) j[k] = Math.max(j[k], Math.abs(p.get(i + 1)[k] - 2 * p.get(i)[k] + p.get(i - 1)[k]));
            double dy = p.get(i)[1] - p.get(i - 1)[1];
            if (Math.abs(dy) > 1e-4) {
                if (lastDy != 0 && Math.signum(dy) != Math.signum(lastDy)) flips++;
                lastDy = dy;
            }
            // Speed after the first half second (acceleration).
            if (i > 30) {
                double s = Math.hypot(p.get(i)[0] - p.get(i - 1)[0], p.get(i)[2] - p.get(i - 1)[2]) / dt;
                minS = Math.min(minS, s);
                maxS = Math.max(maxS, s);
            }
        }
        Jerk out = new Jerk(j[0], j[1], j[2], flips, minS, maxS, lowY, highY, minR, maxR);
        System.out.println("CityBuilder self-check: camera " + what + ": " + out);
        return out;
    }

    /**
     * Jitter near terrain and the border: orbits (Q/E) low beside a step and over bumpy ground, an orbit pushing
     * against the colony box, a pan along a jagged ridge; and the pan speed over flat ground vs toward a hill.
     */
    private static void cameraJitter() {
        // At the default lowest zoom (10 above the baseline), beside things taller than the clearance allows. Limits:
        // drawn acceleration in blocks / frame² at 60 fps (0.08 ≈ 290 blocks/s²; a whole-block snap is >= 1), no
        // height wobble (at most 2 direction changes: up, down), no held / bursting horizontal speed.
        java.util.function.IntBinaryOperator trees = (x, z) -> Math.floorMod(x * 73856093 ^ z * 19349663, 11) == 0 ? 64 + 6 + Math.floorMod(x * 31 + z * 17, 4) : 64;
        List<Jerk> smooth = new java.util.ArrayList<>();
        for (int step : new int[]{8, 12}) {
            Terrain cliff = new Terrain((x, z) -> x >= 0 ? 64 + step : 64, (x, z) -> 64);
            smooth.add(jerk(new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(-5, 64 + 10, 0, 0)), cliff, 240, 0, 90, "orbit beside a " + step + "-block step"));
        }
        smooth.add(jerk(new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 10, 0, 0)), new Terrain((x, z) -> 64, trees), 240, 0, 90, "orbit over trees"));
        Terrain hall = new Terrain((x, z) -> x >= 8 && x <= 14 && z >= 3 && z <= 9 ? 64 + 24 : 64, (x, z) -> 64);
        smooth.add(jerk(new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 10, 0, 0)), hall, 300, 0, 90, "orbit beside a 24-block building"));
        // Wide and fast, low over a canopy (35 blocks out at 30°, ~55 blocks/s, a few blocks above the trees, where the
        // drawn speed cap is only 32): the cap doesn't hold the orbit back.
        var wide = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 20, 0, 0));
        wide.drone.pitch = 30;
        Jerk wj = jerk(wide, new Terrain((x, z) -> 64, (x, z) -> 80), 240, 0, 90, "wide fast orbit over a canopy");
        smooth.add(wj);
        check(wj.minSpeed() > 50, "the drawn camera lags a fast orbit: " + wj);
        Terrain ridge = new Terrain((x, z) -> 64, (x, z) -> x == 2 + Math.floorMod(z / 3, 2) ? 64 + (Math.floorMod(z, 5) < 2 ? 9 : 6) : 64);
        smooth.add(jerk(new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 10, 0, 0)), ridge, 300, 1, 0, "pan along a ridge"));
        smooth.add(jerk(new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 10, 0, 0)), new Terrain((x, z) -> 64, trees), 300, 1, 0, "pan over trees"));
        for (Jerk j : smooth) {
            // Pans start from rest: their first frames' acceleration (0.034) is the intended ease-in.
            check(j.x() <= 0.04 && j.y() <= 0.08 && j.z() <= 0.04, "camera jerks near terrain: " + j);
            check(j.flips() <= 2, "camera height wobbles near terrain: " + j);
            check(j.minSpeed() >= 0.95 * j.maxSpeed(), "camera held or burst sideways near terrain: " + j);
        }
        // Orbiting into the colony box: the camera slides along the edge at the same distance from the pivot.
        var edge = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(15, 64 + 20, 0, 0));
        edge.drone.box = new double[]{-20, -20, 20, 20};
        Jerk e = jerk(edge, new Terrain((x, z) -> 64, (x, z) -> 64), 240, 0, 90, "orbit against the box edge");
        check(e.maxR() - e.minR() < 0.01 && e.y() < 1e-9, "orbit at the box edge changes its radius or height: " + e);
        // Pan speed comes from the height above the terrain, not the screen-centre hit: looking at a hill doesn't slow it.
        Jerk flat = jerk(new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 12, 0, 0)), new Terrain((x, z) -> 64, (x, z) -> 64), 240, 1, 0, "pan over flat land");
        Terrain hill = new Terrain((x, z) -> (int) Math.round(64 + 14 * Math.exp(-(x * x + (z - 40) * (z - 40)) / 300.0)), (x, z) -> 64);
        Jerk h = jerk(new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(-14, 64 + 12, 0, 0)), hill, 240, 1, 0, "pan past a hill");
        check(h.minSpeed() >= 0.95 * flat.maxSpeed(), "panning toward a hill slows the camera: " + h + " vs flat " + flat);
        // Panning low toward a step at uneven frame times (with a 0.1 s hitch): the clearance never climbs past the most
        // it was asked for, and the height doesn't bob (at most one rise and one settle).
        for (int step : new int[]{8, 12}) {
            Terrain cliff = new Terrain((x, z) -> z >= 20 ? 64 + step : 64, (x, z) -> 64);
            var r = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 10, 0, 0));
            double[] dts = {1 / 60.0, 1 / 30.0, 1 / 144.0, 1 / 60.0, 1 / 45.0};
            double maxNeed = 0, maxClear = 0, py = r.drone.y(), lastDy = 0;
            int flips = 0;
            for (int i = 0; i < 400; i++) {
                double dt = i == 150 ? 0.1 : dts[i % dts.length];
                r.frame(cliff, dt, 0, i < 200 ? 1 : 0, 0, null, 1.2, 64);
                aboveSurface(r, cliff, "pan to a " + step + "-block step");
                maxNeed = Math.max(maxNeed, r.localSurface(cliff, dt) + 0.5 + DroneCamera.CLEARANCE - r.drone.altitude);
                maxClear = Math.max(maxClear, r.drone.clearance);
                double dy = r.drone.y() - py;
                py = r.drone.y();
                if (Math.abs(dy) > 1e-3) {
                    if (lastDy != 0 && Math.signum(dy) != Math.signum(lastDy)) flips++;
                    lastDy = dy;
                }
            }
            System.out.printf("CityBuilder self-check: camera pan to a %d-block step, uneven frames: clearance peak %.2f (most needed %.2f), dy flips %d%n", step, maxClear, maxNeed, flips);
            check(maxClear <= maxNeed + 0.05, "clearance overshoots at a " + step + "-block step: " + maxClear + " > " + maxNeed);
            check(flips <= 2, "height bobs at a " + step + "-block step: " + flips + " flips");
        }
        // Column reads per frame while panning fast (the windows overlap; each column is read once per frame).
        int[] reads = {0};
        Terrain counting = new Terrain((x, z) -> {
            reads[0]++;
            return 64;
        }, (x, z) -> 64);
        var cr = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 30, 0, 0));
        for (int i = 0; i < 60; i++) cr.frame(counting, 1 / 60.0, 0, 1, 0, null, 3.6, 64);
        reads[0] = 0;
        for (int i = 0; i < 60; i++) cr.frame(counting, 1 / 60.0, 0, 1, 0, null, 3.6, 64);
        System.out.println("CityBuilder self-check: camera column reads per frame, fast pan: " + reads[0] / 60);
        check(reads[0] / 60 < 1500, "camera reads too many columns per frame: " + reads[0] / 60);
        // The clearance alone, for a need that appears at once (a target jump next to something tall): no overshoot.
        for (double gap : new double[]{3, 6, 10, 20}) {
            DroneCamera d = new DroneCamera(0, 74, 0, 0);
            double peak = 0;
            for (int i = 0; i < 300; i++) {
                double dt = i == 20 ? 0.1 : i % 2 == 0 ? 1 / 60.0 : 1 / 30.0;
                d.update(dt, 0, 0, 1, 64, 74 - DroneCamera.CLEARANCE + gap, 64);
                peak = Math.max(peak, d.clearance);
            }
            // ...and the release back to open ground settles, no stop dead at zero.
            double prev = d.clearance, prevV = 0, kick = 0;
            for (int i = 0; i < 300; i++) {
                d.update(1 / 60.0, 0, 0, 1, 64, 64, 64);
                double v = d.clearance - prev;
                kick = Math.max(kick, Math.abs(v - prevV));
                prev = d.clearance;
                prevV = v;
            }
            System.out.printf("CityBuilder self-check: clearance step of %.0f: peak %.3f, release max accel %.4f blocks/frame², left %.3f%n", gap, peak, kick, d.clearance);
            check(peak <= gap + 0.05, "clearance overshoots a step of " + gap + ": " + peak);
            check(kick <= 0.08 && d.clearance < 0.01, "clearance release jerks or doesn't settle at a step of " + gap + ": " + kick);
        }
    }

    private static void rigIntegration() {
        double dt = 1 / 60.0;
        java.util.Map<String, Terrain> worlds = new java.util.LinkedHashMap<>();
        worlds.put("flat", new Terrain((x, z) -> 64, (x, z) -> 64));
        worlds.put("hill", new Terrain((x, z) -> (int) Math.round(64 + 40 * Math.exp(-(x * x + z * z) / 400.0)), (x, z) -> 64));
        worlds.put("tower", new Terrain((x, z) -> Math.abs(x) <= 2 && Math.abs(z) <= 2 ? 104 : 64, (x, z) -> 64));
        worlds.put("forest", new Terrain((x, z) -> 64, (x, z) -> Math.floorMod(x * 5 + z * 3, 7) == 0 ? 72 : 64));
        for (var en : worlds.entrySet()) {
            Terrain w = en.getValue();
            var r = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 30, 0, 0));
            for (int i = 0; i < 60; i++) {
                r.frame(w, dt, 0, 0, 0, null, 1.2, Double.NaN);
                aboveSurface(r, w, en.getKey() + " open");
            }
            for (int i = 0; i < 180; i++) {
                if (i % 3 == 0 && i < 90) r.scroll(-1);
                r.frame(w, dt, 0, 0, 0, null, 1.2, Double.NaN);
                aboveSurface(r, w, en.getKey() + " out");
            }
            check(Math.abs(r.drone.y() - (r.baseline() + DroneCamera.MAX_ABOVE)) <= 2, en.getKey() + ": full zoom-out = baseline + 160: y " + r.drone.y() + " baseline " + r.baseline());
            double py = r.drone.y();
            for (int i = 0; i < 300; i++) {
                if (i % 3 == 0 && i < 90) r.scroll(1);
                r.frame(w, dt, 0, 0, 0, null, 1.2, Double.NaN);
                aboveSurface(r, w, en.getKey() + " in");
                py = capped(r, py, en.getKey() + " in");
            }
            double local = r.localSurface(w, dt);
            check(Math.abs(r.drone.altitudeTarget - (Math.max(r.baseline(), local) + r.drone.minAbove)) < 1e-6,
                    en.getKey() + ": full zoom-in stops at max(baseline, local) + min: " + r.drone.altitudeTarget + " local " + local);
        }
        // Low and fast toward a 60-block cliff wall: the camera rises; never inside the wall.
        Terrain cliff = new Terrain((x, z) -> z > 100 ? 124 : 64, (x, z) -> 64);
        for (double speed : new double[]{1.2, 3.6}) {
            var r = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 10, 0, 0));
            double py = r.drone.y();
            for (int i = 0; i < 900; i++) {
                r.frame(cliff, dt, 0, 1, 0, null, speed, 64);
                aboveSurface(r, cliff, "cliff wall at " + speed);
                py = capped(r, py, "cliff wall at " + speed);
            }
            check(r.drone.camZ() > 110, "crossed the wall: " + r.drone.camZ());
        }
        // Turning in place beside a 30-block tower (outside the footprint): the view sweeps it, the height must not move.
        Terrain tower = new Terrain((x, z) -> Math.abs(x) <= 2 && Math.abs(z - 7) <= 2 ? 94 : 64, (x, z) -> 64);
        var tr = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 30, 0, 0));
        for (int i = 0; i < 120; i++) tr.frame(tower, dt, 0, 0, 0, null, 1.2, Double.NaN);
        double y0 = tr.drone.y(), maxMove = 0;
        for (int i = 0; i < 480; i++) {
            tr.frame(tower, dt, 0, 0, 90, null, 1.2, Double.NaN);
            maxMove = Math.max(maxMove, Math.abs(tr.drone.y() - y0));
        }
        check(maxMove < 1e-9, "turning in place beside a tower moves the height: " + maxMove);
        // Panning toward it still lifts smoothly and never clips.
        var pr = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 30, -30, 0));
        double ppy = pr.drone.y(), peak = 0;
        for (int i = 0; i < 300; i++) {
            pr.frame(tower, dt, 0, 1, 0, null, 1.2, 64);
            aboveSurface(pr, tower, "pan to tower");
            ppy = capped(pr, ppy, "pan to tower");
            peak = Math.max(peak, pr.drone.y());
        }
        check(peak >= 94 + DroneCamera.CLEARANCE - 1e-6, "panning over the tower lifted the camera: " + peak);
        // V (straight down) beside a tall building: the target jumps over it, the drawn camera glides up, never snaps.
        Terrain tall = new Terrain((x, z) -> Math.abs(x) <= 2 && z >= -26 && z <= -20 ? 104 : 64, (x, z) -> 64);
        var vr = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 30, -40, 0));
        for (int i = 0; i < 120; i++) vr.frame(tall, dt, 0, 0, 0, null, 1.2, Double.NaN);
        vr.drone.turn(vr.drone.centreOn(64), 0, DroneCamera.MAX_PITCH - vr.drone.pitch);
        double vy = vr.drone.y();
        for (int i = 0; i < 300; i++) {
            vr.frame(tall, dt, 0, 0, 0, null, 1.2, Double.NaN);
            aboveSurface(vr, tall, "V beside a tower");
            vy = capped(vr, vy, "V beside a tower");
        }
        // Colony box out of the loaded circle (a teleport): close is signalled; the clamps settle, never flip-flop.
        DroneCamera far = new DroneCamera(0, 100, 0, 0);
        far.circleX = 0;
        far.circleZ = 0;
        far.circleR = 160;
        far.box = new double[]{1000, 1000, 1100, 1100};
        check(far.outOfBounds(), "disjoint bounds signal a close");
        double fx = Double.NaN, fz = Double.NaN;
        for (int i = 0; i < 60; i++) {
            far.update(1 / 60.0, 1, 1, 1, 64, 64);
            if (i > 0) check(Math.abs(far.x - fx) < 1e-9 && Math.abs(far.z - fz) < 1e-9, "disjoint bounds: camera oscillates");
            fx = far.x;
            fz = far.z;
        }
        far.box = new double[]{-50, -50, 50, 50};
        check(!far.outOfBounds(), "overlapping bounds: stays open");
        far.box = new double[]{155, -10, 400, 10};
        check(far.outOfBounds(), "a sliver of overlap closes too");
        check("outside".equals(ColonyGeometry.openCheck(0, true, false, false, false)) && "outside".equals(ColonyGeometry.openCheck(-1, true, false, false, false))
                && "loading".equals(ColonyGeometry.openCheck(-1, false, false, false, false)) && "loading".equals(ColonyGeometry.openCheck(3, true, false, false, false))
                && "not_member".equals(ColonyGeometry.openCheck(3, true, true, false, true)) && "no_permission".equals(ColonyGeometry.openCheck(3, true, true, true, false))
                && ColonyGeometry.openCheck(3, true, true, true, true) == null, "planner opens only inside your colony");
        check(ColonyGeometry.leftColony(0, 3, false) && ColonyGeometry.leftColony(4, 3, false) && ColonyGeometry.leftColony(-1, 3, true)
                && !ColonyGeometry.leftColony(-1, 3, false) && !ColonyGeometry.leftColony(3, 3, true), "closes on leaving the colony, not on missing claim data");
    }

    /**
     * The client's column data: MOTION_BLOCKING only (the NO_LEAVES heightmap is never sent and reads minBuildHeight
     * there, which once made "ground" -64). A tree column must give the soil, not the canopy and not -64.
     */
    private static void clientColumns() {
        var src = new com.volcanicmg.mccitybuilder.planner.Columns.Source() {
            public boolean loaded(int x, int z) {
                return x < 1000;
            }

            public int motionBlocking(int x, int z) {
                return x % 5 == 0 ? 80 : 70;
            }

            public boolean notGround(int x, int y, int z) {
                return y >= 70;
            }

            public int minY() {
                return -64;
            }
        };
        var cols = new com.volcanicmg.mccitybuilder.planner.Columns(src);
        check(cols.ground(5, 0) == 70 && cols.surface(5, 0) == 80, "tree column: ground = soil, surface = canopy");
        check(cols.ground(1, 0) == 70 && cols.ground(2000, 0) == null, "open column and unloaded column");
        // A hut placed on tall grass: the pick stops on the plant (y 75), the ground is the soil under it.
        check(cols.settle(1, 75, 0) == 69 && cols.settle(1, 69, 0) == 69, "pick settles past plants onto the ground");
        // The whole loop on that data: zoom-out reaches the real land + 160, never anything near -64.
        var r = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 100, 0, 0));
        for (int i = 0; i < 240; i++) {
            if (i % 3 == 0 && i < 90) r.scroll(-1);
            r.frame(cols, 1 / 60.0, 0, 0, 0, null, 1.2, Double.NaN);
        }
        check(Math.abs(r.baseline() - 70) < 1e-6 && Math.abs(r.drone.y() - 230) <= 2, "client data: baseline " + r.baseline() + ", full zoom-out " + r.drone.y());
    }

    /** Review fixes: held follow during turns, entry clamp, no loaded columns, bounds inside the drone. */
    private static void rigEdges() {
        double dt = 1 / 60.0;
        // Holding Q around a pivot on a steep slope: the height doesn't run away (follow waits for the turn to end).
        Terrain slope = new Terrain((x, z) -> 64 + (int) Math.round(0.8 * x), (x, z) -> 64 + (int) Math.round(0.8 * x));
        var r = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 120, 0, 0));
        for (int i = 0; i < 60; i++) r.frame(slope, dt, 0, 0, 0, null, 1.2, 64);
        double[] pivot = r.drone.centreOn(64);
        double before = r.drone.altitudeTarget;
        for (int i = 0; i < 600; i++) r.frame(slope, dt, 0, 0, 90, pivot, 1.2, 64);
        check(Math.abs(r.drone.altitudeTarget - before) < 1e-9, "no altitude feedback while orbiting: " + before + " -> " + r.drone.altitudeTarget);
        // Turning low next to a tower sweeps it into the view look-ahead: the camera rises smoothly, no snap.
        Terrain tower = new Terrain((x, z) -> Math.abs(x - 7) <= 2 && Math.abs(z) <= 2 ? 100 : 64, (x, z) -> 64);
        var tr = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 12, -8, 0));
        for (int i = 0; i < 30; i++) tr.frame(tower, dt, 0, 0, 0, null, 1.2, 64);
        double ty = tr.drone.y();
        for (int i = 0; i < 480; i++) {
            tr.frame(tower, dt, 0, 0, 90, null, 1.2, 64);
            aboveSurface(tr, tower, "turn by a tower");
            ty = capped(tr, ty, "turn by a tower");
        }
        // Entry far too high: the first real baseline clamps it into range.
        var hi = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 64 + 400, 0, 0));
        hi.frame(new Terrain((x, z) -> 64, (x, z) -> 64), dt, 0, 0, 0, null, 1.2, Double.NaN);
        check(hi.drone.altitudeTarget <= 64 + DroneCamera.MAX_ABOVE + 1e-9, "entry clamped: " + hi.drone.altitudeTarget);
        // Nothing loaded yet (login, teleport): the height stays finite and the baseline unknown.
        var none = new com.volcanicmg.mccitybuilder.planner.CameraRig(new DroneCamera(0, 100, 0, 0));
        CameraRig.World empty = new CameraRig.World() {
            public Integer ground(int x, int z) {
                return null;
            }

            public Integer surface(int x, int z) {
                return null;
            }
        };
        none.frame(empty, 0, 0, 0, 0, null, 1.2, Double.NaN);
        for (int i = 0; i < 60; i++) none.frame(empty, dt, 0, 1, 0, null, 1.2, Double.NaN);
        check(Double.isFinite(none.drone.y()) && Double.isNaN(none.baseline()), "no loaded columns: finite height " + none.drone.y());
        // Bounds live in the drone: an orbit around a pivot outside the box stays in the box, and the pivot doesn't creep.
        DroneCamera b = new DroneCamera(0, 100, 0, 0);
        b.box = new double[]{-20, -20, 20, 20};
        double[] piv = {0, 64, 30};
        b.turn(piv, 180, 0);
        check(b.x >= -20 && b.x <= 20 && b.z >= -20 && b.z <= 20, "turn clamped to the box: " + b.x + "," + b.z);
        double[] p2 = {0, 64, 10};
        for (int i = 0; i < 120; i++) b.step(dt, 0, 1, 0, p2, 5, 64, 64);
        check(b.z <= 20 && Math.abs(p2[2] - 10 - (b.z - 0)) < 50, "panning into the bound: z " + b.z);
    }

    private static void drone() {
        // Scroll changes only the altitude: x, z, yaw and pitch stay.
        DroneCamera d = new DroneCamera(100, 120, -50, 30);
        d.scroll(1, 64, 320);
        check(d.x == 100 && d.z == -50 && d.yaw == 30 && d.pitch == DroneCamera.DEFAULT_PITCH && d.altitudeTarget < 120, "scroll = altitude only");
        for (int i = 0; i < 60; i++) d.update(1 / 60.0, 0, 0, 1, 64, 0);
        check(d.x == 100 && d.z == -50 && Math.abs(d.altitude - d.altitudeTarget) < 0.05, "altitude eases to the target in ~1 s, no drift");
        double step1 = 120 - d.altitudeTarget;
        check(Math.abs(step1 - 56 * DroneCamera.ZOOM_STEP) < 1e-9, "step = 11% of the height above ground: " + step1);
        // Zooming in stops at ground + minAbove; the eased altitude glides into it without overshooting.
        for (int i = 0; i < 100; i++) d.scroll(1, 64, 320);
        check(d.altitudeTarget == 64 + d.minAbove, "min height clamp: " + d.altitudeTarget);
        double prev = d.altitude;
        for (int i = 0; i < 120; i++) {
            d.update(1 / 60.0, 0, 0, 1, 64, 0);
            check(d.altitude <= prev + 1e-9 && d.altitude >= 64 + d.minAbove - 1e-9, "no bounce against the clamp");
            prev = d.altitude;
        }
        for (int i = 0; i < 100; i++) d.scroll(-1, 64, 320);
        check(d.altitudeTarget == 64 + DroneCamera.MAX_ABOVE, "max height clamp");
        d.maxAbove = 100;
        d.scroll(-1, 64, 320);
        check(d.altitudeTarget == 64 + 100, "short render distance lowers the ceiling");
        settles();
        follows();
        noJumps();
        neverUnderground();
        rigIntegration();
        cameraJitter();
        clientColumns();
        rigEdges();
        // Pan speed scales with the height above ground; release stops at once.
        DroneCamera low = new DroneCamera(0, 74, 0, 0), high = new DroneCamera(0, 104, 0, 0);
        for (int i = 0; i < 30; i++) {
            low.update(1 / 60.0, 0, 1, 1, 64, 0);
            high.update(1 / 60.0, 0, 1, 1, 64, 0);
        }
        check(Math.abs(high.z / low.z - 4) < 0.05 && low.x == 0, "speed ∝ height: " + high.z / low.z);
        double zStop = low.z;
        low.update(1 / 60.0, 0, 0, 1, 64, 0);
        check(low.z == zStop, "no drift after release");
        // Clearance: a tower under the camera pushes it up; the user's altitude never changes; it releases after.
        DroneCamera c = new DroneCamera(0, 80, 0, 0);
        for (int i = 0; i < 120; i++) c.update(1 / 60.0, 0, 0, 1, 64, 90);
        check(c.altitude == 80 && Math.abs(c.y() - 93) < 0.05, "pushed up to 90 + 3, altitude kept: " + c.y());
        for (int i = 0; i < 120; i++) c.update(1 / 60.0, 0, 0, 1, 64, 64);
        check(c.altitude == 80 && Math.abs(c.y() - 80) < 0.05, "released back to the user's altitude");
        // Frame-rate independence of the short eases: 60 fps and 240 fps land at the same place.
        DroneCamera a60 = new DroneCamera(0, 150, 0, 0), a240 = new DroneCamera(0, 150, 0, 0);
        a60.scroll(3, 64, 320);
        a240.scroll(3, 64, 320);
        for (int i = 0; i < 6; i++) a60.update(1 / 60.0, 0, 0, 1, 64, 0);
        for (int i = 0; i < 24; i++) a240.update(1 / 240.0, 0, 0, 1, 64, 0);
        check(Math.abs(a60.altitude - a240.altitude) < 1e-6, "zoom ease frame-rate independent");
        // Turning keeps the ground point at the screen centre fixed, altitude and pitch unchanged.
        DroneCamera t = new DroneCamera(10, 100, 20, 0);
        double[] pivot = t.centreOn(64);
        t.turn(pivot, 90, 0);
        double[] after = t.centreOn(64);
        check(Math.abs(after[0] - pivot[0]) < 1e-9 && Math.abs(after[2] - pivot[2]) < 1e-9 && t.altitude == 100
                && t.pitch == DroneCamera.DEFAULT_PITCH && t.yaw == 90, "90° turn keeps the centre point");
        t.turn(pivot, 0, 20);
        after = t.centreOn(64);
        check(Math.abs(after[0] - pivot[0]) < 1e-9 && Math.abs(after[2] - pivot[2]) < 1e-9 && t.altitude == 100, "tilt pivots too");
        DroneCamera inPlace = new DroneCamera(5, 90, 5, 0);
        inPlace.turn(null, 45, 0);
        check(inPlace.x == 5 && inPlace.z == 5 && inPlace.yaw == 45, "no pivot: turn in place");
    }

    private static void placement() {
        // Arrow-key steps follow the camera: facing south (+Z) forward is +Z and right is west (-X); facing east, +X / +Z.
        check(java.util.Arrays.equals(PlacementState.step(0, PlacementState.Dir.FORWARD, 1), new int[]{0, 1}), "south: forward +Z");
        check(java.util.Arrays.equals(PlacementState.step(0, PlacementState.Dir.RIGHT, 1), new int[]{-1, 0}), "south: right -X");
        check(java.util.Arrays.equals(PlacementState.step(-90, PlacementState.Dir.FORWARD, 5), new int[]{5, 0}), "east: forward +X x5");
        check(java.util.Arrays.equals(PlacementState.step(-90, PlacementState.Dir.LEFT, 1), new int[]{0, -1}), "east: left -Z");
        check(java.util.Arrays.equals(PlacementState.step(180, PlacementState.Dir.BACK, 1), new int[]{0, 1}), "north: back +Z");
        check(java.util.Arrays.equals(PlacementState.step(40, PlacementState.Dir.FORWARD, 1), new int[]{0, 1}), "mostly south snaps to +Z");
        // State machine: follow -> drop -> adjust (moves, height) -> back -> follow -> back ends.
        PlacementState p = new PlacementState();
        check(!p.drop(), "no anchor, no drop");
        p.follow(10, 64, 20);
        p.raise(2);
        check(p.y == 66 && "+2".equals(p.offsetLabel()), "height offset +2");
        p.follow(11, 70, 21);
        check(p.x == 11 && p.y == 72, "follow keeps the offset on new ground");
        check(p.drop() && p.mode == PlacementState.Mode.ADJUST, "click drops into adjust");
        p.follow(99, 99, 99);
        check(p.x == 11 && p.z == 21, "adjust ignores the cursor");
        p.move(1, -5);
        check(p.x == 12 && p.z == 16, "nudge");
        p.raise(-3);
        check(p.y == 69 && "-1".equals(p.offsetLabel()), "height -1");
        p.snap();
        check(p.y == 70 && "ground".equals(p.offsetLabel()), "snap to ground");
        check(p.back() && p.mode == PlacementState.Mode.FOLLOW, "Esc: back to follow");
        p.move(5, 5);
        check(p.x == 12, "follow ignores nudges");
        check(!p.back(), "second Esc ends placing");
        // W + Q together for 1 s: the camera moves and turns, altitude unchanged.
        DroneCamera d = new DroneCamera(0, 100, 0, 0);
        double[] pivot = d.centreOn(64);
        for (int i = 0; i < 60; i++) d.step(1 / 60.0, 0, 1, -90, pivot, 1, 64, 0);
        check(Math.abs(d.yaw + 90) < 1e-3 && d.altitude == 100 && Math.hypot(d.x, d.z) > 5, "W+Q: moved and turned: " + d.x + "," + d.z + " yaw " + d.yaw);
        double[] c = d.centreOn(64);
        check(Math.abs(c[0] - pivot[0]) < 1e-6 && Math.abs(c[2] - pivot[2]) < 1e-6, "pivot travels with the pan");
        // Projection is the inverse of the ray.
        double[] cam = {3, 90, -4}, ray = CameraMath.ray(30, 60, 70, 1.6, 0.4, -0.25);
        double[] pt = {cam[0] + ray[0] * 50, cam[1] + ray[1] * 50, cam[2] + ray[2] * 50};
        double[] ndc = CameraMath.project(cam, 30, 60, 70, 1.6, pt);
        check(Math.abs(ndc[0] - 0.4) < 1e-9 && Math.abs(ndc[1] + 0.25) < 1e-9, "project(ray) round trip");
    }

    private static void queue() {
        List<QueueOrder.Entry> in = List.of(new QueueOrder.Entry(1, 0), new QueueOrder.Entry(2, 5), new QueueOrder.Entry(3, 5), new QueueOrder.Entry(4, 1));
        List<QueueOrder.Entry> s = QueueOrder.sorted(in);
        check(s.get(0).id() == 2 && s.get(1).id() == 3 && s.get(2).id() == 4 && s.get(3).id() == 1, "sorted: priority desc, then id");
        // Drag the last (id 1) to the top: it must end up with the highest priority, the rest keep their order.
        Map<Integer, Integer> m = QueueOrder.move(s, 3, 0);
        int[] order = applied(s, m);
        check(order[0] == 1 && order[1] == 2 && order[2] == 3 && order[3] == 4, "moved to top: " + java.util.Arrays.toString(order));
        m = QueueOrder.move(s, 0, 2);
        order = applied(s, m);
        check(order[0] == 3 && order[1] == 4 && order[2] == 2 && order[3] == 1, "moved down: " + java.util.Arrays.toString(order));
        check(QueueOrder.move(s, 1, 1).size() <= 4 && QueueOrder.move(s, 9, 0).isEmpty(), "no-op / out of range");
        List<QueueOrder.Entry> already = List.of(new QueueOrder.Entry(7, 2), new QueueOrder.Entry(8, 1));
        check(QueueOrder.move(already, 0, 0).isEmpty(), "unchanged order sends nothing");
        // Free materials: only an order made after the mark, the first such, never one another mark holds.
        check(QueueOrder.fundedOrder(10, List.of(4, 10), java.util.Set.of()) == 0, "older orders at the site aren't funded");
        check(QueueOrder.fundedOrder(10, List.of(14, 12, 9), java.util.Set.of()) == 12, "first order after the mark");
        check(QueueOrder.fundedOrder(10, List.of(14, 12), java.util.Set.of(12)) == 14, "an order another mark funds is skipped");
        check(QueueOrder.fundedOrder(0, List.of(), java.util.Set.of()) == 0, "no order yet");
        // A mark from a sent request goes soon (a closed window's mark mustn't fund a later stranger's order for long).
        check(QueueOrder.fundExpired(false, 61_000) && !QueueOrder.fundExpired(false, 30_000), "a direct mark waits about a minute");
        check(!QueueOrder.fundExpired(true, 61_000) && QueueOrder.fundExpired(true, 301_000), "a window's mark waits five minutes");
    }

    /** @return ids in the order MineColonies would take them after applying the priority changes */
    private static int[] applied(List<QueueOrder.Entry> s, Map<Integer, Integer> changes) {
        List<QueueOrder.Entry> after = s.stream().map(e -> new QueueOrder.Entry(e.id(), changes.getOrDefault(e.id(), e.priority()))).toList();
        return QueueOrder.sorted(after).stream().mapToInt(QueueOrder.Entry::id).toArray();
    }

    private static void colonyGeometry() {
        // Chunks (0,0) and (1,0) claimed: a footprint inside both passes, one reaching chunk (2,0) or (0,-1) fails.
        java.util.Set<Long> claimed = java.util.Set.of(ColonyGeometry.chunk(0, 0), ColonyGeometry.chunk(1, 0));
        check(ColonyGeometry.footprintClaimed(2, 2, 30, 14, claimed), "footprint inside the claims");
        check(!ColonyGeometry.footprintClaimed(2, 2, 33, 14, claimed), "footprint into an unclaimed chunk");
        check(!ColonyGeometry.footprintClaimed(2, -1, 10, 5, claimed), "footprint across a negative chunk edge");
        check(ColonyGeometry.footprintChunks(15, 15, 16, 16).size() == 4, "a 2x2 corner box spans 4 chunks");
        long c = ColonyGeometry.chunk(-3, 7);
        check(ColonyGeometry.chunkX(c) == -3 && ColonyGeometry.chunkZ(c) == 7 && c == ((long) -3 & 0xFFFFFFFFL | 7L << 32), "ChunkPos.asLong packing");
        check(ColonyGeometry.borderEdges(claimed).size() == 6, "two chunks side by side: 6 border edges");
        double[] b = ColonyGeometry.bounds(claimed, 32);
        check(b[0] == -32 && b[1] == -32 && b[2] == 64 && b[3] == 48, "bounds + margin: " + java.util.Arrays.toString(b));
        check(ColonyGeometry.bounds(java.util.Set.of(), 32) == null, "no claims, no bounds");
        // A tower nested in a barracks: the click picks the smaller box; outside both, nothing.
        List<int[]> boxes = List.of(new int[]{0, 60, 0, 20, 80, 20}, new int[]{4, 60, 4, 8, 90, 8}, new int[]{30, 60, 30, 40, 70, 40});
        check(ColonyGeometry.smallestContaining(boxes, 5, 70, 5) == 1, "nested: smallest box wins");
        check(ColonyGeometry.smallestContaining(boxes, 15, 61, 15) == 0, "inside only the big box");
        check(ColonyGeometry.smallestContaining(boxes, 20, 80, 20) == 0, "max corner is inclusive");
        check(!ColonyGeometry.beyondRender(0, 0, 8, false) && !ColonyGeometry.beyondRender(7, 0, 8, false) && ColonyGeometry.beyondRender(8, 0, 8, false)
                && ColonyGeometry.beyondRender(5, 5, 8, false) && !ColonyGeometry.beyondRender(4, 5, 8, false) && ColonyGeometry.beyondRender(1, 0, 1, false),
                "beyond render: outside the circle of radius rd - 1 around the camera's chunk (the edge ring counts as not drawn)");
        check(ColonyGeometry.beyondRender(7, 0, 8, true) && !ColonyGeometry.beyondRender(6, 0, 8, true) && !ColonyGeometry.beyondRender(7, 0, 8, false),
                "beyond render hysteresis: once far, near again only inside rd - 2");
        check(ColonyGeometry.smallestContaining(boxes, 25, 65, 25) == -1, "between buildings");
        // A decoration's box at its anchor from blueprint offsets; a click inside it beats the building around it.
        int[] deco = ColonyGeometry.placed(new int[]{-1, 0, -2, 1, 3, 0}, 10, 64, 10);
        check(java.util.Arrays.equals(deco, new int[]{9, 64, 8, 11, 67, 10}), "decoration box placed: " + java.util.Arrays.toString(deco));
        List<int[]> withDeco = List.of(boxes.get(0), deco);
        check(ColonyGeometry.smallestContaining(withDeco, 10, 65, 9) == 1, "decoration inside a building wins");
        check(ColonyGeometry.smallestContaining(withDeco, 12, 65, 9) == 0, "beside the decoration: the building");
        // Built records: keys parse back; paths normalise one way.
        var rec = com.volcanicmg.mccitybuilder.planner.PasteRules.parseKey(com.volcanicmg.mccitybuilder.planner.PasteRules.recordKey(7, "Medieval", "decorations\\well.blueprint", -3, 70, 12, 5));
        check(rec != null && rec.colony() == 7 && rec.pack().equals("Medieval") && rec.path().equals("decorations/well.blueprint") && rec.x() == -3 && rec.y() == 70
                && rec.z() == 12 && rec.rot() == 5, "record key round trip");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.parseKey("1|p|a.blueprint|1,2|0") == null && com.volcanicmg.mccitybuilder.planner.PasteRules.parseKey("x|p|a|1,2,3|0") == null,
                "bad record keys");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.cleanPath("/decorations\\well.blueprint").equals("decorations/well.blueprint"), "path cleaned");
    }

    private static void costs() {
        Map<String, Integer> need = Costs.newMap();
        Costs.add(need, "minecraft:oak_planks", 40);
        Costs.add(need, "minecraft:cobblestone", 64);
        Costs.add(need, "minecraft:oak_planks", 30);
        Costs.add(need, "minecraft:glass", 0);
        Costs.add(need, "minecraft:torch", 4);
        Costs.Summary sum = Costs.summarize(need, Map.of("minecraft:oak_planks", 70, "minecraft:torch", 1), 2);
        check(sum.rows().size() == 2 && sum.more() == 1 && sum.totalItems() == 138, "cap and +more");
        check(sum.rows().get(0).item().equals("minecraft:oak_planks") && sum.rows().get(0).need() == 70
                && sum.rows().get(0).status() == Costs.Have.ENOUGH, "merged, biggest first, enough");
        check(sum.rows().get(1).status() == Costs.Have.NONE, "none carried");
        check(Costs.summarize(need, Map.of("minecraft:torch", 1), 9).rows().get(2).status() == Costs.Have.PARTIAL, "partly carried");
        check(QueueOrder.stageFraction("CLEAR") > 0 && QueueOrder.stageFraction("SPAWN") < 1
                && QueueOrder.stageFraction("DECORATE") > QueueOrder.stageFraction("BUILD_SOLID") && QueueOrder.stageFraction(null) < 0, "stage progress");
        for (var e : QueueIcons.ICONS.entrySet()) {
            check(e.getValue().length == QueueIcons.SIZE, "icon rows: " + e.getKey());
            for (String r : e.getValue()) check(r.length() == QueueIcons.SIZE && r.matches("[.#]+"), "icon row: " + e.getKey());
        }
        for (String k : List.of("build", "upgrade", "repair", "remove", "decoration")) check(QueueIcons.ICONS.containsKey(k), "icon for " + k);
        for (String k : List.of("place", "rotate", "mirror", "up", "down", "cancel")) {
            String[] g = com.volcanicmg.mccitybuilder.planner.ActionIcons.ICONS.get(k);
            check(g != null && g.length == 16, "action icon " + k);
            for (String r : g) check(r.length() == 16 && r.chars().allMatch(ch -> ch == '.' || com.volcanicmg.mccitybuilder.planner.ActionIcons.COLORS.containsKey((char) ch)), "action icon row " + k);
        }
    }

    private static void catalog() {
        check(HutCatalog.category("blockhuttownhall").equals("core") && HutCatalog.category("blockhutbaker").equals("food"), "categories");
        check(HutCatalog.category("blockhutsomethingnew").equals("other"), "unknown hut = other");
        check(HutCatalog.hidden("blockhutfield") && HutCatalog.hidden("blockhutbarrackstower") && !HutCatalog.hidden("blockhutbuilder"), "hidden huts");
        check(HutCatalog.CATEGORIES.contains("other") && HutCatalog.CATEGORIES.size() == 7, "category list");
        // Creative server paste: the hut and matching blocks are left alone, full storage is kept and reported.
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.decide(true, false, true) == com.volcanicmg.mccitybuilder.planner.PasteRules.Action.SKIP, "hut block skipped");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.decide(false, true, true) == com.volcanicmg.mccitybuilder.planner.PasteRules.Action.SKIP, "same block (a full rack) skipped");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.decide(false, false, true) == com.volcanicmg.mccitybuilder.planner.PasteRules.Action.KEEP, "different block holding items kept + reported");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.decide(false, false, false) == com.volcanicmg.mccitybuilder.planner.PasteRules.Action.PLACE, "plain block replaced");
        // Place requests: only level-N blueprints inside the pack.
        for (String bad : List.of("../../world/x1.blueprint", "/etc/x1.blueprint", "C:/x1.blueprint", "scans/x1.blueprint", "a/b/baker2.blueprint"))
            check(com.volcanicmg.mccitybuilder.planner.PasteRules.badPath(bad, 1) != null, "unsafe path rejected: " + bad);
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.badPath("craftsmanship/luxury/baker3.blueprint", 3) == null, "pack path accepted");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.badPath("decorations/misc/well.blueprint", 0) == null
                && com.volcanicmg.mccitybuilder.planner.PasteRules.badPath("decorations/misc/well.txt", 0) != null, "decoration paths (no level)");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.badPath("scans\\x1.blueprint", 1) != null && com.volcanicmg.mccitybuilder.planner.PasteRules.badPath("..\\x1.blueprint", 1) != null, "backslash paths normalised first");
        check("craftsmanship/luxury/baker3.blueprint".equals(HutCatalog.levelPath("craftsmanship/luxury/baker1.blueprint", 3)), "level path");
        check(HutCatalog.levelPath("decorations/well.blueprint", 2) == null && HutCatalog.levelPath(null, 2) == null, "no level digit");
    }

    /** Plans: text round trip (damaged lines skipped), moving, and conflicts. */
    private static void plans() {
        var a = new com.volcanicmg.mccitybuilder.planner.Plan.Entry("minecolonies:blockhutbaker", "birch", "craftsmanship/luxury/baker2.blueprint", 2,
                10, 64, 10, 1, 5, 64, 5, 14, 72, 15);
        var b = new com.volcanicmg.mccitybuilder.planner.Plan.Entry(null, "birch", "decorations/misc/well.blueprint", 0, 40, 64, 40, 0, 38, 64, 38, 42, 68, 42);
        String text = com.volcanicmg.mccitybuilder.planner.PlanText.write(List.of(a, b));
        var back = com.volcanicmg.mccitybuilder.planner.PlanText.read(text + "garbage\tline\n");
        check(back.equals(List.of(a, b)), "plan round trip: " + back);
        check(com.volcanicmg.mccitybuilder.planner.PlanText.read("not a plan\n" + text.substring(text.indexOf('\n') + 1)).isEmpty(), "wrong header = empty plan");
        check(a.moved(1, 0, -2).minX() == 6 && a.moved(1, 0, -2).z() == 8, "moving moves the box");
        // Level targets: their own rows, invisible to the entry / line readers.
        String withT = PlanText.write(List.of(a), List.of(), Map.of(), Map.of(), List.of(new int[]{10, 64, 10, 3}, new int[]{1, 2, 3, 99}));
        var ts = PlanText.readTargets(withT + "T\tx\t1\t2\t3\n");
        check(ts.size() == 1 && java.util.Arrays.equals(ts.get(0), new int[]{10, 64, 10, 3, 0, 0, 0}), "targets round trip, bad levels and rows skipped");
        // A target's builder: its own TB row (older builds keep the T row and skip it); older files read as any builder.
        String withB = PlanText.write(List.of(a), List.of(), Map.of(), Map.of(), List.of(new int[]{10, 64, 10, 3, 20, 65, -4}, new int[]{30, 64, 30, 2, 0, 0, 0}));
        var tb = PlanText.readTargets(withB + "TB\t30\t64\t30\tx\t1\t1\n");
        check(tb.size() == 2 && java.util.Arrays.equals(tb.get(0), new int[]{10, 64, 10, 3, 20, 65, -4}) && java.util.Arrays.equals(tb.get(1), new int[]{30, 64, 30, 2, 0, 0, 0})
                && withB.split("\nTB\t", -1).length == 2, "target builders round trip, any builder writes no TB row, a damaged TB row is skipped");
        check(withB.lines().filter(l -> l.startsWith("T\t")).allMatch(l -> l.split("\t").length == 5), "T rows keep 5 fields (older builds still read them)");
        check(PlanText.read(withT).equals(List.of(a)) && PlanText.readLines(withT).isEmpty(), "target rows don't disturb entries or lines");
        check(PlanText.readTargets("not a plan\nT\t1\t2\t3\t4\n").isEmpty(), "targets need the plan header");
        // Shared plans: what a server keeps from a client.
        check(Plan.shareable(a, 0, 0, 200, -64, 320) && Plan.shareable(b, 0, 0, 200, -64, 320), "plain entries are shareable");
        check(!Plan.shareable(a, 1000, 0, 200, -64, 320), "an entry far from the colony isn't");
        check(!Plan.shareable(a.with("../../x.blueprint", 2, 1, a.box()), 0, 0, 200, -64, 320), "a path out of the pack isn't");
        check(!Plan.shareable(a.with(a.path(), 2, 9, a.box()), 0, 0, 200, -64, 320), "a bad turn isn't");
        check(!Plan.shareable(a.with(a.path(), 2, 1, new int[]{5, 64, 5, 400, 72, 15}), 0, 0, 200, -64, 320), "a huge box isn't");
        check(!Plan.shareable(new Plan.Entry("Bad Id", "birch", a.path(), 2, 10, 64, 10, 1, 5, 64, 5, 14, 72, 15), 0, 0, 200, -64, 320), "a bad hut id isn't");
        var sl = new Plan.Line("road", 0, 0, 20, 0, "birch", "fancy", 1, -1, false, false);
        lineLevels(sl);
        check(Plan.shareable(sl, 0, 0, 200) && !Plan.shareable(sl.asBuilt(), 0, 0, 200), "planned segments are shareable, built ones not");
        check(!Plan.shareable(new Plan.Line("lava", 0, 0, 20, 0, "birch", "fancy", 1, -1, false, false), 0, 0, 200), "unknown tools aren't");
        check(!Plan.shareable(sl.between(0, 0, 300, 0), 0, 0, 1000), "too long a segment isn't");
        // Tabs and newlines would split a saved row into injected ones.
        check(!Plan.shareable(new Plan.Line("road", 0, 0, 20, 0, "birch", "fancy\nL3\troad", 1, -1, false, false), 0, 0, 200), "a newline in a family isn't");
        check(!Plan.shareable(new Plan.Line("road", 0, 0, 20, 0, "birch", "fan\tcy", 1, -1, false, false), 0, 0, 200), "a tab in a family isn't");
        check(!Plan.shareable(a.with("craftsmanship/x\n-\tbirch\ty.blueprint", 2, 1, a.box()), 0, 0, 200, -64, 320), "a newline in a path isn't");
        check(!Plan.shareable(a.with("craftsmanship/x\ty.blueprint", 2, 1, a.box()), 0, 0, 200, -64, 320), "a tab in a path isn't");
        check(!Plan.wellFormed(new Plan.Entry(null, "bir\nch", a.path(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)), "a newline in a pack isn't");
        check(!Plan.wellFormed(new Plan.Entry(null, "bir\rch", a.path(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)), "a carriage return in a pack isn't");
        check(Plan.wellFormed(new Plan.Entry(null, "Bob's Café & Co (v2)", "décor/l'été.blueprint", 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0))
                && Plan.shareable(new Plan.Line("wall", 0, 0, 20, 0, "Bob's Café", "fortés (old)", 1, -1, false, false), 0, 0, 200), "apostrophes, accents, & and brackets are");
        java.util.Set<Long> claims = new java.util.HashSet<>();
        for (int cx = 0; cx <= 2; cx++) for (int cz = 0; cz <= 2; cz++) claims.add(ColonyGeometry.chunk(cx, cz));
        var c = new com.volcanicmg.mccitybuilder.planner.Plan.Entry(null, "birch", "x.blueprint", 0, 12, 64, 12, 0, 12, 64, 12, 16, 66, 16);
        var out = new com.volcanicmg.mccitybuilder.planner.Plan.Entry(null, "birch", "x.blueprint", 0, 60, 64, 60, 0, 58, 64, 58, 62, 66, 62);
        var cs = com.volcanicmg.mccitybuilder.planner.Plan.conflicts(List.of(a, b, c, out), List.of(new int[]{38, 60, 38, 39, 70, 39}), claims);
        check(cs.equals(List.of(com.volcanicmg.mccitybuilder.planner.Plan.Conflict.OVERLAP_PLAN, com.volcanicmg.mccitybuilder.planner.Plan.Conflict.OVERLAP_BUILDING,
                com.volcanicmg.mccitybuilder.planner.Plan.Conflict.OVERLAP_PLAN, com.volcanicmg.mccitybuilder.planner.Plan.Conflict.OUTSIDE)), "plan conflicts: " + cs);
    }

    /** Roads: centreline continuity, smoothed steps of at most 1 never below the ground, width and the column cap. */
    private static void roads() {
        var line = com.volcanicmg.mccitybuilder.planner.Roads.centreline(List.of(new int[]{0, 0}, new int[]{10, 3}, new int[]{10, -5}));
        boolean connected = true;
        for (int i = 1; i < line.size(); i++)
            connected &= Math.max(Math.abs(line.get(i)[0] - line.get(i - 1)[0]), Math.abs(line.get(i)[1] - line.get(i - 1)[1])) == 1;
        check(connected && line.get(0)[0] == 0 && line.get(line.size() - 1)[1] == -5, "centreline is continuous end to end");
        int[] ground = {64, 64, 70, 64, 63, 63, 80, 80};
        int[] h = com.volcanicmg.mccitybuilder.planner.Roads.smooth(ground, 1);
        boolean ok = true;
        for (int i = 0; i < h.length; i++) ok &= h[i] >= ground[i] && (i == 0 || Math.abs(h[i] - h[i - 1]) <= 1);
        check(ok, "road steps <= 1 and never below the ground: " + java.util.Arrays.toString(h));
        var cols = com.volcanicmg.mccitybuilder.planner.Roads.columns(List.of(new int[]{0, 0}, new int[]{20, 0}), 3, (x, z) -> 64);
        check(cols.size() == 21 * 3 + 2 * 3 && cols.stream().allMatch(c -> c.y() == 64 && Math.abs(c.z()) <= 1), "3-wide straight road (round ends): " + cols.size());
        var big = com.volcanicmg.mccitybuilder.planner.Roads.columns(List.of(new int[]{0, 0}, new int[]{5000, 0}), 7, (x, z) -> 64);
        check(big.size() == com.volcanicmg.mccitybuilder.planner.Roads.MAX_COLUMNS, "column cap");
    }

    /** Road / wall tools: snapping, chaining and branching, wall joints, height, gates, battlements, segments. */
    /** Ethan's U: top wall open at its right end, left side, the bottom drawn from the bottom-left corner. */
    private static void autoConnect() {
        java.util.function.BiFunction<int[], int[], Plan.Line> w = (a, b) -> new Plan.Line("wall", a[0], a[1], b[0], b[1], "p", "f", 1, 0, false, false);
        List<Plan.Line> u = List.of(w.apply(new int[]{0, 0}, new int[]{20, 0}), w.apply(new int[]{0, 0}, new int[]{0, 15}));
        int[] start = {0, 15}, target = {20, 0};
        // Going north first would run back along the left side: only the bottom-right elbow.
        List<int[]> els = PlanRoute.elbows(u, "wall", start, target, -1);
        check(els.size() == 1 && els.get(0)[0] == 20 && els.get(0)[1] == 15, "U closes through the bottom-right elbow: " + els.stream().map(java.util.Arrays::toString).toList());
        check(PlanRoute.elbows(u, "road", start, target, -1).size() == 2, "another tool's lines don't block an elbow");
        // Collinear (or the same cell): no route, plain end snapping.
        check(PlanRoute.elbows(u, "wall", new int[]{0, 15}, new int[]{0, 0}, -1).isEmpty() && PlanRoute.elbows(u, "wall", new int[]{5, 15}, new int[]{20, 15}, -1).isEmpty(), "collinear target: no elbow");
        // Free field: both elbows, the preferred direction first.
        List<Plan.Line> one = List.of(w.apply(new int[]{20, 0}, new int[]{30, 0}));
        List<int[]> two = PlanRoute.elbows(one, "wall", new int[]{0, 10}, new int[]{20, 0}, 3);
        check(two.size() == 2 && two.get(0)[0] == 0 && two.get(0)[1] == 0, "preferred first segment north: elbow (0,0) first");
        two = PlanRoute.elbows(one, "wall", new int[]{0, 10}, new int[]{20, 0}, 0);
        check(two.size() == 2 && two.get(0)[0] == 20 && two.get(0)[1] == 10, "preferred first segment east: elbow (20,10) first");
        // The target's own arm: entering it along its line is refused (that elbow lies on it anyway).
        List<int[]> e3 = PlanRoute.elbows(List.of(w.apply(new int[]{10, 0}, new int[]{20, 0})), "wall", new int[]{0, 10}, new int[]{20, 0}, -1);
        check(e3.size() == 1 && e3.get(0)[0] == 20 && e3.get(0)[1] == 10, "never along the target's arm: " + e3.stream().map(java.util.Arrays::toString).toList());
        // A leg crossing a wall: rejected.
        List<Plan.Line> wall = List.of(w.apply(new int[]{10, -5}, new int[]{10, 20}), w.apply(new int[]{20, 0}, new int[]{25, 0}));
        check(PlanRoute.elbows(wall, "wall", new int[]{0, 10}, new int[]{20, 0}, -1).isEmpty(), "both routes cross the wall at x 10: none");
        // A leg lying along a wall: rejected.
        List<Plan.Line> along = List.of(w.apply(new int[]{20, 0}, new int[]{30, 0}), w.apply(new int[]{3, 10}, new int[]{12, 10}));
        List<int[]> e4 = PlanRoute.elbows(along, "wall", new int[]{0, 10}, new int[]{20, 0}, 0);
        check(e4.size() == 1 && e4.get(0)[0] == 0 && e4.get(0)[1] == 0, "the east-first route overlaps the wall on z 10: only (0,0)");
        // A diagonal wall through a route's cell blocks that route.
        List<Plan.Line> diag = List.of(w.apply(new int[]{20, 0}, new int[]{30, 0}), w.apply(new int[]{5, 5}, new int[]{15, 15}));
        List<int[]> e5 = PlanRoute.elbows(diag, "wall", new int[]{0, 10}, new int[]{20, 0}, 0);
        check(e5.size() == 1 && e5.get(0)[0] == 0 && e5.get(0)[1] == 0, "the diagonal crosses z 10 at x 10: only (0,0)");
        // Anywhere over an open end's piece (a 5-wide road's end tile, x 10..13, z 0..4) snaps to that end, its side edges too.
        List<int[]> endBoxes = List.of(new int[]{30, 30, 33, 34}, new int[]{10, 0, 13, 4});
        check(LineSnap.endUnder(12.5, 2.5, endBoxes) == 1 && LineSnap.endUnder(10.1, 0.2, endBoxes) == 1 && LineSnap.endUnder(13.9, 4.9, endBoxes) == 1,
                "end face: centre and both side edges of the end piece snap to its end");
        check(LineSnap.endUnder(12.5, 5.1, endBoxes) == -1 && LineSnap.endUnder(9.9, 2, endBoxes) == -1, "end face: just past its piece, no end snap");
        // The target, in screen space: the cursor within r GUI px of an end's marker; held out to 1.6 r; never on the
        // start's axes; ends off screen (null) never.
        List<int[]> free = List.of(new int[]{20, 0}, new int[]{0, 30}, new int[]{40, 40});
        List<double[]> px = java.util.Arrays.asList(new double[]{200, 100}, new double[]{50, 300}, null);
        int[] st = {0, 15};
        int[] t = LineSnap.connectTarget(st, new double[]{208, 104}, free, px, 11, null);
        check(t != null && t[0] == 20 && t[1] == 0, "cursor on the end's marker: connect");
        check(LineSnap.connectTarget(st, new double[]{214, 100}, free, px, 11, null) == null, "14 px off: no connect (axis / length snapping as before)");
        t = LineSnap.connectTarget(st, new double[]{214, 100}, free, px, 11, new int[]{20, 0});
        check(t != null && t[0] == 20, "connected: holds at 14 px (hysteresis)");
        check(LineSnap.connectTarget(st, new double[]{220, 100}, free, px, 11, new int[]{20, 0}) == null, "connected: lets go past 1.6 r");
        check(LineSnap.connectTarget(st, new double[]{50, 300}, free, px, 11, null) == null, "an end on the start's axis: plain end snapping");
        check(LineSnap.connectTarget(st, new double[]{208, 104}, List.of(), List.of(), 11, null) == null, "no free end (a joint, a built end): no connect");
        int[] near = LineSnap.nearestEnd(st, new double[]{218, 100}, free, px, 22);
        check(near != null && near[0] == 20, "approaching within 2 r: the end's marker is hinted");
    }

    /** Fill gaps: a straight cropped to the gap (path, window turns, window choice), the payload, the flag round-trips. */
    private static void fillGaps() {
        String cp = PieceLayoutCrops.cropPath("walls/colonial/straight.blueprint", 1, 2, 3);
        check(PieceLayoutCrops.cropBase(cp).equals("walls/colonial/straight.blueprint") && java.util.Arrays.equals(PieceLayoutCrops.cropOf(cp), new int[]{1, 2, 3}), "crop path round-trips");
        check(PieceLayoutCrops.cropOf("walls/a.blueprint") == null && PieceLayoutCrops.cropOf("walls/a.blueprint#crop:y:1:2") == null
                && PieceLayoutCrops.cropOf("walls/a.blueprint#crop:x:1") == null && PieceLayoutCrops.cropOf("walls/a.blueprint#crop:x:-1:2") == null, "whole or malformed: no crop");
        check(PieceSets.tool(cp) != null, "a crop still reads as a wall piece");
        // A window of the piece as placed (turned) is the same cells as its unturned window, cropped, then turned.
        int[] ids = new int[5 * 2 * 3];
        for (int k = 0; k < ids.length; k++) ids[k] = k + 1;
        PieceLayout.Grid g = new PieceLayout.Grid(5, 2, 3, ids, 0);
        for (int t = 0; t < 4; t++) {
            PieceLayout.Grid tg = g.turned(t);
            for (boolean alongX : new boolean[]{true, false}) {
                int len = alongX ? tg.sx() : tg.sz();
                for (int r = 1; r < len; r++)
                    for (int w = 0; w + r <= len; w++) {
                        int[] u = PieceLayoutCrops.unturnedWindow(t, alongX, w, r, 5, 3);
                        check(sameGrid(cropGrid(tg, alongX ? 0 : 1, w, r), cropGrid(g, u[0], u[1], r).turned(t)), "turned window " + t + " " + alongX + " " + w + "+" + r);
                    }
            }
        }
        // The window choice: its edges continue the neighbours (what follows lo = hi's first cell, what precedes hi = lo's last).
        int A = 2, B = 3, D = 4;
        PieceLayout.Grid s = columns(D, A, B, D, D, D), lo = columns(D, D, D, D, D, B), hi = columns(A, D, D, D, D, D);
        double[] w = PieceLayoutCrops.cropWindow(s, 2, true, lo, hi, null);
        check(w != null && w[0] == 1 && w[1] == 2, "the window whose edges continue both neighbours: " + java.util.Arrays.toString(w));
        PieceLayout.Grid flat = columns(D, D, D, D, D, D);
        check(PieceLayoutCrops.cropWindow(flat, 2, true, null, null, null)[0] == 2, "all alike: the piece's middle");
        check(PieceLayoutCrops.cropWindow(flat, 2, true, null, null, x -> x == 2 ? 1 : 0)[0] != 2, "ties: the window cutting no decoration");
        check(PieceLayoutCrops.cropWindow(flat, 6, true, null, null, null) == null && PieceLayoutCrops.cropWindow(flat, 0, true, null, null, null) == null, "no window as long as the piece");
        // The payload: a cropped piece keeps its window; a whole one has none.
        var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), net.minecraft.core.RegistryAccess.EMPTY,
                net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        var sent = new com.volcanicmg.mccitybuilder.server.InstantBuild.PieceBatch(7, "Colonial", com.volcanicmg.mccitybuilder.server.InstantBuild.DECO, List.of(
                new com.volcanicmg.mccitybuilder.server.InstantBuild.Piece(cp, new net.minecraft.core.BlockPos(1, 64, -3), 2),
                new com.volcanicmg.mccitybuilder.server.InstantBuild.Piece("walls/colonial/straight.blueprint", new net.minecraft.core.BlockPos(9, 65, -3), 1)));
        com.volcanicmg.mccitybuilder.server.InstantBuild.PieceBatch.CODEC.encode(buf, sent);
        var got = com.volcanicmg.mccitybuilder.server.InstantBuild.PieceBatch.CODEC.decode(buf);
        check(got.id() == 7 && got.pack().equals("Colonial") && got.pieces().size() == 2 && got.pieces().get(0).path().equals("walls/colonial/straight.blueprint")
                && java.util.Arrays.equals(got.pieces().get(0).crop(), new int[]{1, 2, 3}) && got.pieces().get(0).pos().equals(new net.minecraft.core.BlockPos(1, 64, -3))
                && got.pieces().get(0).rot() == 2 && got.pieces().get(1).crop() == null && got.pieces().get(1).rot() == 1 && buf.readableBytes() == 0, "piece batch round-trips its crop window");
        // A crop record goes to planners as its source pack and the path they send (Crops.packPath's file name).
        String[] src = PieceLayoutCrops.cropSource("walls/colonial/straight_crop_0a1b2c3d_deadbeef_z2_3.blueprint", h -> h.equals("0a1b2c3d") ? "Colonial" : null);
        check(src != null && src[0].equals("Colonial") && src[1].equals(PieceLayoutCrops.cropPath("walls/colonial/straight.blueprint", 1, 2, 3)), "crop record → source pack and crop path");
        check(PieceLayoutCrops.cropSource("walls/colonial/straight_crop_0a1b2c3d_deadbeef_z2_3.blueprint", h -> null) == null
                && PieceLayoutCrops.cropSource("walls/colonial/straight.blueprint", h -> "Colonial") == null, "unknown pack or not a crop: none");
        java.util.UUID ow = new java.util.UUID(1, 2);
        var decos = new com.volcanicmg.mccitybuilder.server.DecoSync.Decos(4, 2, List.of(new com.volcanicmg.mccitybuilder.planner.PasteRules.Rec(0, "Colonial", src[1], 5, 70, -9, 3),
                new com.volcanicmg.mccitybuilder.planner.PasteRules.Rec(0, "Colonial", "walls/short2.blueprint", 6, 70, -9, 0)), java.util.Arrays.asList(ow, null));
        com.volcanicmg.mccitybuilder.server.DecoSync.Decos.CODEC.encode(buf, decos);
        var dg = com.volcanicmg.mccitybuilder.server.DecoSync.Decos.CODEC.decode(buf);
        check(dg.colony() == 4 && dg.page() == 2 && dg.recs().size() == 2 && dg.recs().get(0).path().equals(src[1]) && dg.recs().get(0).rot() == 3 && buf.readableBytes() == 0
                        && ow.equals(dg.owners().get(0)) && dg.owners().get(1) == null,
                "record page round-trips");
        // Plan keys: an address as typed, normalised (case, default port, loopback names as one).
        check(Plan.addressKey("LocalHost").equals("localhost:25565") && Plan.addressKey("127.0.0.1:25565").equals("localhost:25565")
                && Plan.addressKey("[::1]").equals("localhost:25565") && Plan.addressKey("Play.Example.org:25570").equals("play.example.org:25570")
                && Plan.addressKey("2001:db8::1").equals("2001:db8::1:25565") && Plan.addressKey("host:bad").equals("host:25565"), "plan address keys");
        // The flag: written only when set (older builds read 17 fields), read back either way.
        Plan.Line l = new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 1, 0, false, false), lf = l.between(0, 5, 20, 5).withFill(true);
        String txt = PlanText.write(List.of(), List.of(l, lf));
        check(PlanText.readLines(txt).equals(List.of(l, lf)), "fill flag round-trips");
        // An older build reads only L3 rows of exactly 17 fields and skips unknown rows: it must keep every line.
        check(txt.lines().filter(x -> x.startsWith("L3") && x.split("\t").length == 17).count() == 2, "old parsers keep filled lines (the flag is an F row)");
        check(txt.lines().anyMatch(x -> x.equals("F\t0\t5\t20\t5")), "the fill flag is its own row");
        check(lf.between(0, 0, 10, 0).fill() && lf.withFlip(true).fill() && lf.asBuilt().fill(), "copies keep the flag");
    }

    /** @return a grid of one cell across, one high, along X: one block id per column */
    private static PieceLayout.Grid columns(int... col) {
        return new PieceLayout.Grid(col.length, 1, 1, col.clone(), 0);
    }

    /** @return the cells of a grid in a window along X (axis 0) or Z */
    private static PieceLayout.Grid cropGrid(PieceLayout.Grid g, int axis, int from, int len) {
        int nsx = axis == 0 ? len : g.sx(), nsz = axis == 1 ? len : g.sz();
        int[] o = new int[nsx * g.sy() * nsz];
        for (int y = 0; y < g.sy(); y++)
            for (int z = 0; z < nsz; z++)
                for (int x = 0; x < nsx; x++) o[(y * nsz + z) * nsx + x] = g.id(x + (axis == 0 ? from : 0), y, z + (axis == 1 ? from : 0));
        return new PieceLayout.Grid(nsx, g.sy(), nsz, o, g.ground());
    }

    private static boolean sameGrid(PieceLayout.Grid a, PieceLayout.Grid b) {
        return a.sx() == b.sx() && a.sy() == b.sy() && a.sz() == b.sz() && java.util.Arrays.equals(a.ids(), b.ids());
    }

    /**
     * Walls face out on their own ({@link PlanFacing#outwardFlip}): a loop out of what it encloses whichever way it was drawn,
     * an open chain away from the town hall (on both sides of it), a branch on from the wall it joins; a chain the
     * player flipped in part is left alone.
     */
    private static void faceOut() {
        java.util.function.Function<int[][], List<Plan.Line>> chain = pts -> {
            List<Plan.Line> out = new java.util.ArrayList<>();
            for (int k = 0; k + 1 < pts.length; k++) out.add(new Plan.Line("wall", pts[k][0], pts[k][1], pts[k + 1][0], pts[k + 1][1], "p", "f", 1, 0, false, false));
            return out;
        };
        int[][] ccw = {{20, 0}, {0, 0}, {0, 10}, {20, 10}, {20, 0}}, cw = {{0, 0}, {20, 0}, {20, 10}, {0, 10}, {0, 0}};
        List<Plan.Line> none = List.of();
        // A loop: the town hall doesn't matter (inside, outside or unknown).
        for (int[] th : new int[][]{null, {10, 5}, {100, 100}}) {
            check(Boolean.FALSE.equals(PlanFacing.outwardFlip(chain.apply(ccw), none, th)), "a loop drawn counter-clockwise already faces out");
            check(Boolean.TRUE.equals(PlanFacing.outwardFlip(chain.apply(cw), none, th)), "a loop drawn clockwise flips to face out");
        }
        // An L-shaped loop (a concave corner): still out of what it encloses.
        int[][] ell = {{0, 0}, {20, 0}, {20, 10}, {10, 10}, {10, 20}, {0, 20}, {0, 0}};
        check(Boolean.TRUE.equals(PlanFacing.outwardFlip(chain.apply(ell), none, null)), "an L-shaped loop drawn clockwise flips");
        // Open: away from the town hall, on either side; none known: the default stays.
        int[][] open = {{0, 0}, {20, 0}, {20, 10}};
        check(Boolean.TRUE.equals(PlanFacing.outwardFlip(chain.apply(open), none, new int[]{10, 5})), "an open chain around the town hall on its right flips");
        check(Boolean.FALSE.equals(PlanFacing.outwardFlip(chain.apply(open), none, new int[]{30, -10})), "an open chain with the town hall on its left already faces out");
        check(Boolean.FALSE.equals(PlanFacing.outwardFlip(chain.apply(new int[][]{{0, 0}, {20, 0}}), none, new int[]{10, -6})), "a straight wall south of the town hall faces south");
        check(Boolean.TRUE.equals(PlanFacing.outwardFlip(chain.apply(new int[][]{{0, 0}, {20, 0}}), none, new int[]{10, 6})), "a straight wall north of the town hall faces north");
        check(PlanFacing.outwardFlip(chain.apply(open), none, null) == null && PlanFacing.outwardFlip(chain.apply(new int[][]{{0, 0}, {20, 0}}), none, new int[]{30, 0}) == null,
                "no town hall, or the town hall on the wall's line: the default stays");
        // Joining another wall: its outside carries on through the joint, whatever the town hall says.
        Plan.Line wall = new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 1, 0, false, false);
        for (boolean f : new boolean[]{false, true}) {
            Plan.Line w = wall.withFlip(f);
            check(Boolean.valueOf(f).equals(PlanFacing.outwardFlip(chain.apply(new int[][]{{20, 0}, {20, 10}}), List.of(w), new int[]{25, 5})), "on from a wall's end: its flip");
            check(Boolean.valueOf(!f).equals(PlanFacing.outwardFlip(chain.apply(new int[][]{{0, 0}, {0, 10}}), List.of(w), new int[]{5, 5})), "off a wall's start: the other flip");
            check(Boolean.valueOf(f).equals(PlanFacing.outwardFlip(chain.apply(new int[][]{{0, 10}, {0, 0}}), List.of(w), new int[]{5, 5})), "into a wall's start: its flip");
            // A T branch (the wall split at the branch, or not yet): continues the half arriving at the joint.
            List<Plan.Line> split = List.of(w.between(0, 0, 10, 0), w.between(10, 0, 20, 0));
            for (List<Plan.Line> ls : List.of(split, List.of(w)))
                for (int[][] br : new int[][][]{{{10, 0}, {10, 10}}, {{10, 0}, {10, -10}}, {{10, 10}, {10, 0}}})
                    check(Boolean.valueOf(f).equals(PlanFacing.outwardFlip(chain.apply(br), ls, new int[]{3, 3})), "a T branch follows the wall it joins");
        }
        // The player's flip: a chain flipped in part is left alone.
        List<Plan.Line> mixed = new java.util.ArrayList<>(chain.apply(cw));
        mixed.set(1, mixed.get(1).withFlip(true));
        check(PlanFacing.outwardFlip(mixed, none, null) == null, "a loop the player flipped in part is left alone");
        check(PlanFacing.outwardFlip(List.of(new Plan.Line("road", 0, 0, 20, 0, "p", "f", 1, 0, false, false)), none, new int[]{10, 6}) == null, "roads have no outside");
    }

    /**
     * One click of the wall tool as LineView.drop makes it, with the plan's own calls: the segment's side
     * (LineView.flipFor: {@link PlanFacing#autoFlip} with it added), a free end joined from across moved (LineView.moveEnd =
     * {@link Plan.Line#between}), an end on a wall's body split there ({@link PlanRoute#split}, PlanLines.splitAt), the
     * segment added, the walls it passes split ({@link PlanRoute#splitThrough}), then {@link PlanFacing#faceChain} (LineView.faceOut).
     * Left out (they don't change which walls a chain holds or how they face): the drop's straight-on merge and corner
     * grow, the T-cell split of a passed free end, the crossing code's own swap of the new segment's parts (faceChain
     * finds them again anyway), refitAround's length refits; and the side is picked before the free-end move and end
     * split, which the drop does after building the segment (neither moves a wall of the chain).
     *
     * @param adjust {line index, end, x, z} of a free end joined from across, or null
     */
    private static PlanFacing.Faced click(List<Plan.Line> lines, List<Plan.Line> chain, int[] hall, int[] a, int[] b, int[] adjust) {
        List<Plan.Line> ls = new java.util.ArrayList<>(lines), ch = new java.util.ArrayList<>(chain);
        Plan.Line l = new Plan.Line("wall", a[0], a[1], b[0], b[1], "p", "f", 1, 0, false, false);
        List<Plan.Line> with = new java.util.ArrayList<>(ch);
        with.add(l);
        Boolean f = PlanFacing.autoFlip(with, ls, hall);
        l = l.faced(f != null ? f : !ch.isEmpty() && ch.get(0).flip());
        if (adjust != null) {
            Plan.Line o = ls.get(adjust[0]);
            ls.set(adjust[0], adjust[1] == 0 ? o.between(adjust[2], adjust[3], o.x1(), o.z1()) : o.between(o.x0(), o.z0(), adjust[2], adjust[3]));
        }
        PlanRoute.split(ls, b, x -> false);
        ls.add(l);
        ch.add(l);
        PlanRoute.splitThrough(ls, l, x -> false);
        return PlanFacing.faceChain(ls, ch, hall, x -> false, true);
    }

    /** @return the plan after drawing one chain through {@code pts} on {@code lines} */
    private static List<Plan.Line> drawChain(List<Plan.Line> lines, int[] hall, int[]... pts) {
        PlanFacing.Faced r = new PlanFacing.Faced(lines, List.of());
        for (int k = 0; k + 1 < pts.length; k++) r = click(r.lines(), r.chain(), hall, pts[k], pts[k + 1], null);
        return r.lines();
    }

    /** @return true when the single loop through segment i faces out of what it encloses (every wall as {@link PlanFacing#loopFlips} wants) */
    private static boolean loopOut(List<Plan.Line> lines, int i) {
        var m = PlanFacing.loopFlips(lines, i);
        return m != null && m.entrySet().stream().allMatch(e -> lines.get(e.getKey()).flip() == e.getValue());
    }

    /**
     * Walls drawn click by click (the line tool's real split / move / face calls) face out as one chain, never mixed;
     * loops (a lasso, a self-crossing chain, rings of two chains closed by a T or by joining a free end from across)
     * face out of what they enclose; a wall the player flipped stays; Undo then redrawing gives the same plan.
     */
    private static void autoChains() {
        java.util.function.Function<List<Plan.Line>, java.util.Set<Boolean>> sides = ls -> {
            java.util.Set<Boolean> s = new java.util.HashSet<>();
            for (Plan.Line l : ls) s.add(l.flip());
            return s;
        };
        int[][] cw = {{0, 0}, {20, 0}, {20, 10}, {0, 10}, {0, 0}}, ccw = {{0, 0}, {0, 10}, {20, 10}, {20, 0}, {0, 0}};
        // The town hall outside the ring: the open chain faced one way until the ring closed; the whole ring turns.
        for (int[] hall : new int[][]{{100, 5}, {-50, -50}, {10, 5}, null}) {
            check(sides.apply(drawChain(List.of(), hall, cw)).equals(java.util.Set.of(true)), "a ring drawn clockwise faces out as one");
            check(sides.apply(drawChain(List.of(), hall, ccw)).equals(java.util.Set.of(false)), "a ring drawn counter-clockwise faces out as one");
        }
        // An open chain whose side of the town hall changes as it grows: one side for all of it, the final chain's.
        List<Plan.Line> g = drawChain(List.of(), new int[]{5, 5}, new int[]{0, 0}, new int[]{10, 0}, new int[]{10, -20}, new int[]{40, -20}, new int[]{40, 30});
        check(sides.apply(g).size() == 1 && Boolean.valueOf(g.get(0).flip()).equals(PlanFacing.autoFlip(g, g, new int[]{5, 5})), "a growing open chain stays one side");
        // The town hall north-west: the open chains face the other way until their loop closes.
        int[] far = {-50, -50};
        // A lasso: the chain ends on its own first wall (split there); the ring and its tail face out of the ring.
        List<Plan.Line> lasso = drawChain(List.of(), far, new int[]{0, 0}, new int[]{20, 0}, new int[]{20, 10}, new int[]{10, 10}, new int[]{10, 0});
        check(lasso.size() == 5 && sides.apply(lasso).equals(java.util.Set.of(true)) && loopOut(lasso, lasso.size() - 1), "a lasso faces out of its ring");
        // A chain crossing its own first wall (both split): the same.
        List<Plan.Line> cross = drawChain(List.of(), far, new int[]{0, 0}, new int[]{20, 0}, new int[]{20, 10}, new int[]{10, 10}, new int[]{10, -10});
        check(cross.size() == 6 && sides.apply(cross).equals(java.util.Set.of(true)) && loopOut(cross, 1), "a self-crossing chain faces out of its loop: " + cross);
        // A ring of two chains closed by a T onto the first one's body.
        List<Plan.Line> a = drawChain(List.of(), far, new int[]{0, 0}, new int[]{20, 0}, new int[]{20, 10});
        List<Plan.Line> tee = drawChain(a, far, new int[]{20, 10}, new int[]{10, 10}, new int[]{10, 0});
        check(loopOut(tee, tee.size() - 1), "a ring closed by a T onto another chain faces out of it");
        // ... closed by joining the first chain's free end from across (that end moves onto the line).
        List<Plan.Line> b = drawChain(List.of(), far, new int[]{2, 0}, new int[]{20, 0}, new int[]{20, 10});
        PlanFacing.Faced j = click(b, List.of(), far, new int[]{20, 10}, new int[]{0, 10}, null);
        j = click(j.lines(), j.chain(), far, new int[]{0, 10}, new int[]{0, 0}, new int[]{0, 0, 0, 0});
        check(loopOut(j.lines(), j.lines().size() - 1), "a ring closed by joining a free end from across faces out of it");
        // ... but a wall the player flipped since stays as it is (withFlip: the player's side).
        List<Plan.Line> pf = new java.util.ArrayList<>(drawChain(List.of(), far, new int[]{0, 0}, new int[]{20, 0}, new int[]{20, 10}));
        pf.set(0, pf.get(0).withFlip(!pf.get(0).flip()));
        boolean kept = pf.get(0).flip();
        check(drawChain(pf, far, new int[]{20, 10}, new int[]{0, 10}, new int[]{0, 0}).get(0).flip() == kept && !pf.get(0).faced(),
                "a wall the player flipped stays when a loop closes");
        // Undo of a loop closure, then the same click again: the same plan (sides and faced marks travel in the lines).
        PlanFacing.Faced half = new PlanFacing.Faced(List.of(), List.of());
        for (int k = 0; k < 3; k++) half = click(half.lines(), half.chain(), far, cw[k], cw[k + 1], null);
        PlanFacing.Faced closed = click(half.lines(), half.chain(), far, cw[3], cw[4], null);
        PlanFacing.Faced again = click(half.lines(), half.chain(), far, cw[3], cw[4], null);
        check(closed.lines().equals(again.lines()) && closed.lines().stream().allMatch(Plan.Line::faced), "undo then redraw closes the loop the same way");
        // A chain holding a locked (sending) segment isn't turned: it stays one side.
        List<Plan.Line> open = drawChain(List.of(), new int[]{10, 5}, new int[]{0, 0}, new int[]{20, 0});
        Plan.Line sending = open.get(0);
        PlanFacing.Faced held = PlanFacing.faceChain(open, open, new int[]{10, -5}, l -> l.equals(sending), true);
        check(held.lines().equals(open), "a chain with a sending segment isn't turned");
        // A chord makes no single loop.
        List<Plan.Line> chord = new java.util.ArrayList<>(drawChain(List.of(), null, cw));
        chord.add(new Plan.Line("wall", 0, 0, 20, 10, "p", "f", 1, 0, false, false));
        check(PlanFacing.loopFlips(chord, 0) == null, "a chord: no single loop");
        // Saved and read back, the planner's sides stay the planner's; a line saved without the mark is the player's.
        String txt = PlanText.write(List.of(), closed.lines(), java.util.Map.of(), java.util.Map.of(), List.of());
        check(PlanText.readLines(txt).equals(closed.lines()) && !PlanText.readLines(txt.replaceAll("(?m)^A\t.*\n", "")).get(0).faced(), "faced marks are saved");
    }

    /**
     * Minecolonies Original's palisade (Ethan's "posts inward" corner): its straights run along their 6-long side, and a
     * ring's corners (counter-clockwise as drawn = L-left; clockwise, faced out by the flip = L-right-flipped) turn the
     * corner's log L onto both runs.
     */
    private static void palisadeRing() throws Exception {
        var fam = JointCases.classify("original").get("wall:walls/palisade");
        for (var g : fam.straights()) for (var p : g.pieces()) check(p.nativeDir() == 0, "palisade straights run along x: " + p.path());
        for (JointCases.Case cs : JointCases.cases("original", "wall:walls/palisade"))
            if (cs.name().equals("L-left") || cs.name().equals("L-right-flipped"))
                for (JointCases.Run r : cs.runs()) check(r.fit().match() >= 0.9, "palisade ring corner meets its run: " + cs.name() + " " + r.fit().match());
    }

    /** Edit-mode nodes: a node shared with a built segment can't be dragged (it would move the built end). */
    private static void builtNodes() {
        Plan.Line built = new Plan.Line("wall", 0, 0, 10, 0, "p", "f", 1, 0, false, false).asBuilt(), plan = new Plan.Line("wall", 10, 0, 10, 10, "p", "f", 1, 0, false, false);
        List<Plan.Line> ls = List.of(built, plan);
        check(!PlanRoute.nodeMovable(ls, new int[]{0, 0}, Plan.Line::built) && !PlanRoute.nodeMovable(ls, new int[]{10, 0}, Plan.Line::built), "built ends and shared joints don't drag");
        check(PlanRoute.nodeMovable(ls, new int[]{10, 10}, Plan.Line::built), "a planned segment's free end drags");
    }

    private static void lines() throws Exception {
        undoRestore();
        autoConnect();
        builtNodes();
        fillGaps();
        faceOut();
        autoChains();
        // Early on purpose: recorded layouts hash block names, so the order pieces are read in doesn't matter.
        palisadeRing();
        List<int[][]> segs = new java.util.ArrayList<>();
        segs.add(new int[][]{{0, 0}, {20, 0}});
        // Ends snap to an existing endpoint near the cursor; otherwise to 45° steps from the previous direction.
        int[] e = com.volcanicmg.mccitybuilder.planner.LineSnap.snapEnd(new int[]{5, 10}, 20.6, 1.2, null, false, segs);
        check(e[0] == 20 && e[1] == 0, "end snaps to an endpoint: " + e[0] + "," + e[1]);
        e = com.volcanicmg.mccitybuilder.planner.LineSnap.snapEnd(new int[]{0, 10}, 10.5, 13.2, null, false, List.of());
        check(e[1] == 10 && e[0] == 10, "near-horizontal snaps to 0°: " + e[0] + "," + e[1]);
        e = com.volcanicmg.mccitybuilder.planner.LineSnap.snapEnd(new int[]{0, 10}, 7.9, 18.6, null, false, List.of());
        check(e[0] - 0 == e[1] - 10 && e[0] > 0, "near-diagonal snaps to a true 45° cell: " + e[0] + "," + e[1]);
        e = com.volcanicmg.mccitybuilder.planner.LineSnap.snapEnd(new int[]{0, 10}, 7.9, 18.6, null, true, List.of());
        check(e[0] == 7 && e[1] == 18, "Shift = free angle");
        check(com.volcanicmg.mccitybuilder.planner.LineSnap.length(new int[]{0, 0}, new int[]{12, 5}) == 12, "length in blocks");
        // A chain starts at an endpoint, or branches from the middle of a segment.
        int[] st = com.volcanicmg.mccitybuilder.planner.LineSnap.snapStart(9.4, 1.6, segs);
        check(st[1] == 0 && st[0] == 9, "start snaps onto a segment (branch): " + st[0] + "," + st[1]);
        // Pieces snap to straight runs only (90°).
        e = com.volcanicmg.mccitybuilder.planner.LineSnap.snapEnd(new int[]{0, 10}, 7.9, 18.6, null, false, List.of(), 90);
        check(e[0] == 0 || e[1] == 10, "90° snap for pieces: " + e[0] + "," + e[1]);
        pieces();
        joints();
        buildAll();
        towerFaces();
        heightsAndRecords();
        snapping();
        buildQueue();
        joining();
        editing();
        continuity();
        jointGaps();
        runNumbers();
        jointVariants();
        intersections();
        jointChecks();
        cornerTurns();
        editRules();
        alignments();
        // Saved lines round trip; hostile rows (huge segments, old vanilla rows) are skipped.
        var line = new com.volcanicmg.mccitybuilder.planner.Plan.Line("wall", 1, 2, 30, 2, "medievaloak", "wall:walls/segment", 3, -1, true, true);
        String text = com.volcanicmg.mccitybuilder.planner.PlanText.write(List.of(), List.of(line));
        check(com.volcanicmg.mccitybuilder.planner.PlanText.readLines(text).equals(List.of(line)), "plan lines round trip");
        check(com.volcanicmg.mccitybuilder.planner.PlanText.readLines(text + "L2\twall\t0\t0\t99999\t0\tp\tf\t1\t-1\tfalse\tfalse\nL\troad\t0\t0\t5\t0\t3\t0\tfalse\tfalse\tfalse\tfalse\tminecraft:gravel\n")
                .size() == 1, "huge and old rows skipped");
    }

    /** Style-pack pieces: classification of real names, levels vs variants, families, tiling math and profile alignment. */
    private static void pieces() {
        String[][] names = {{"wallstraight", "STRAIGHT"}, {"segment", "STRAIGHT"}, {"wallstraightlong", "STRAIGHT"}, {"loooong", "STRAIGHT"},
                {"simplepatheven", "STRAIGHT"}, {"longpath", "STRAIGHT"}, {"wallcorner", "CORNER"}, {"walloutercornertower", "CORNER"},
                {"wallinnercornertower", "INNER"}, {"innercorner", "INNER"}, {"outer", "CORNER"}, {"tcorner", "TEE"}, {"simpletjunctionodd", "TEE"},
                {"intersection", "CROSS"}, {"wallgate", "GATE"}, {"gatelarge", "GATE"}, {"tower", "TOWER"}, {"wallstraighttower", "TOWER"},
                {"wallstairs", "SLOPE"}, {"climb_left", "SLOPE"}, {"quartercline_left", "SLOPE"}, {"quarterclinestraight", "SLOPE"}, {"endroad", "END"}, {"simplelamppost", "OTHER"}};
        for (String[] n : names)
            check(com.volcanicmg.mccitybuilder.planner.PieceSets.role(n[0]).name().equals(n[1]), "role of " + n[0] + ": " + com.volcanicmg.mccitybuilder.planner.PieceSets.role(n[0]));
        check(com.volcanicmg.mccitybuilder.planner.PieceSets.split("road1730000000123.blueprint")[1].equals("0")
                && com.volcanicmg.mccitybuilder.planner.PieceSets.split("segment3.blueprint")[1].equals("3"), "long digit runs are not numbers");
        check(com.volcanicmg.mccitybuilder.planner.PieceSets.tool("walls/segment/segment1.blueprint").equals("wall")
                && com.volcanicmg.mccitybuilder.planner.PieceSets.tool("infrastructure/roads/simple/simplepatheven.blueprint").equals("road")
                && com.volcanicmg.mccitybuilder.planner.PieceSets.tool("decorations/misc/well.blueprint") == null, "tool by folder");
        // medievaloak-like: segment1..5 differ in height = levels; fortress-like wall1..4 identical = variants;
        // original-like cobble_ / fancy_ in one folder = two families.
        List<com.volcanicmg.mccitybuilder.planner.PieceSets.Piece> ps = new java.util.ArrayList<>();
        for (int i = 1; i <= 5; i++) ps.add(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("walls/segment/segment" + i + ".blueprint", "segment", i, 6, 11 + i, 9));
        ps.add(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("walls/corner/corner1.blueprint", "corner", 1, 7, 13, 7));
        for (int i = 1; i <= 4; i++) ps.add(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("walls/stone/wall" + i + ".blueprint", "wall", i, 5, 14, 8));
        ps.add(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("walls/cobble_segment_large.blueprint", "cobble_segment_large", 0, 12, 8, 5));
        ps.add(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("walls/fancy_segment_large.blueprint", "fancy_segment_large", 0, 12, 9, 5));
        var fam = com.volcanicmg.mccitybuilder.planner.PieceSets.classify(ps);
        // walls/segment and walls/corner fold into one "walls" family (role-named sub-folders).
        var seg = fam.get("wall:walls");
        check(seg != null && seg.straights().get(0).levels() && seg.straights().get(0).pick(3, 0).number() == 3 && !seg.of(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CORNER).isEmpty(),
                "segment1..5 are levels, corner folded in: " + fam.keySet());
        var wall = fam.get("wall:walls/stone");
        check(wall != null && !wall.straights().get(0).levels() && wall.straights().get(0).pieces().size() == 4, "wall1..4 are variants");
        check(fam.containsKey("wall:walls/cobble") && fam.containsKey("wall:walls/fancy"), "prefix families in a shared folder: " + fam.keySet());
        check(!fam.containsKey("wall:walls/corner") && com.volcanicmg.mccitybuilder.planner.PieceSets.prefix("long_base").isEmpty()
                && com.volcanicmg.mccitybuilder.planner.PieceSets.prefix("cobble_gate").equals("cobble"), "role folders / role prefixes don't split families");
        // Tiling: least left over, then fewest pieces; boxes end to end, centred across the line.
        check(com.volcanicmg.mccitybuilder.planner.PieceLayout.fill(10, new int[]{8, 5}).equals(List.of(5, 5)), "10 = 5 + 5, not 8 + 2 left");
        check(com.volcanicmg.mccitybuilder.planner.PieceLayout.fill(19, new int[]{8, 5}).equals(List.of(8, 5, 5)), "19 = 8 + 5 + 5 + 1 left");
        check(com.volcanicmg.mccitybuilder.planner.PieceLayout.fill(3, new int[]{8, 5}).isEmpty(), "too short for any piece");
        var bx = com.volcanicmg.mccitybuilder.planner.PieceLayout.boxes(new int[]{0, 0}, 0, 2, List.of(6, 6), 5, 0);
        check(bx.get(0)[0] == 2 && bx.get(0)[2] == 7 && bx.get(1)[0] == 8 && bx.get(0)[1] == -2 && bx.get(0)[3] == 2, "boxes east, centred");
        var bw = com.volcanicmg.mccitybuilder.planner.PieceLayout.boxes(new int[]{0, 0}, 3, 0, List.of(4), 4, 0);
        check(bw.get(0)[1] == -3 && bw.get(0)[3] == 0 && bw.get(0)[0] == -1 && bw.get(0)[2] == 2, "boxes north, even width");
        check(com.volcanicmg.mccitybuilder.planner.PieceLayout.turns(12, 6, 1) == 1 && com.volcanicmg.mccitybuilder.planner.PieceLayout.turns(5, 8, 1) == 0
                && com.volcanicmg.mccitybuilder.planner.PieceLayout.turns(5, 8, 0) == 3, "quarter turns to the run direction");
        check(java.util.Arrays.equals(com.volcanicmg.mccitybuilder.planner.PieceLayout.centred(new int[]{10, 10}, 7, 7), new int[]{7, 7, 13, 13}), "joint centred");
        check(com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(new int[]{0, 0}, new int[]{0, -9}) == 3, "direction north");
    }

    /**
     * Joints: L-turns both ways, a T, a cross and a straight chain, with a joint piece (as wide as the road, and a
     * wall tower wider than the wall) and as butt joints. No two footprints overlap, the joint square and every
     * run's band are covered exactly once (no gap between a run and its joint), and leftover cells go to the free end.
     */
    private static void joints() {
        int[] c = {0, 0};
        int[][][][] shapes = {
                {{{-11, 0}, {0, 0}}, {{0, 0}, {0, 11}}},
                {{{-11, 0}, {0, 0}}, {{0, 0}, {0, -11}}},
                {{{0, 11}, {0, 0}}, {{0, 0}, {11, 0}}},
                {{{-11, 0}, {0, 0}}, {{0, 0}, {11, 0}}, {{0, 0}, {0, 11}}},
                {{{-11, 0}, {0, 0}}, {{0, 0}, {11, 0}}, {{0, 0}, {0, 11}}, {{0, -11}, {0, 0}}},
                {{{-11, 0}, {0, 0}}, {{0, 0}, {11, 0}}}};
        String[] names = {"L right", "L left", "L from the south", "T", "cross", "straight chain"};
        int[][] cases = {{4, 0}, {4, 4}, {3, 0}, {6, 0}, {6, 11}, {5, 5}};
        for (int s = 0; s < shapes.length; s++)
            for (int[] cs : cases) {
                int w = cs[0], jw = cs[1];
                if (jw > 0 && s == shapes.length - 1) continue;
                String what = names[s] + " width " + w + (jw > 0 ? " joint " + jw : " butt");
                int[][][] ls = shapes[s];
                int[] jb = jw > 0 ? PieceLayout.centred(c, jw, jw) : null;
                int[] dirs = new int[ls.length], widths = new int[ls.length];
                for (int k = 0; k < ls.length; k++) {
                    int dir = PieceLayout.dir(ls[k][0], ls[k][1]);
                    dirs[k] = java.util.Arrays.equals(ls[k][0], c) ? dir : (dir + 2) % 4;
                    widths[k] = w;
                }
                int[] sq = PieceLayout.square(c, dirs, widths);
                int owner = PieceLayout.owner(dirs);
                java.util.Map<Long, Integer> cover = new java.util.HashMap<>();
                java.util.Set<Long> want = new java.util.HashSet<>();
                if (jb != null) for (int x = jb[0]; x <= jb[2]; x++) for (int z = jb[1]; z <= jb[3]; z++) {
                    cover.merge((long) x << 32 ^ (z & 0xFFFFFFFFL), 1, Integer::sum);
                    want.add((long) x << 32 ^ (z & 0xFFFFFFFFL));
                }
                for (int k = 0; k < ls.length; k++) {
                    int[] a = ls[k][0], b = ls[k][1];
                    int dir = PieceLayout.dir(a, b), len = LineSnap.length(a, b) + 1;
                    boolean atStart = java.util.Arrays.equals(a, c);
                    int off = jb != null ? PieceLayout.reach(c, dirs[k], jb) : PieceLayout.offset(c, dirs[k], sq, k == owner);
                    int off0 = atStart ? off : 0, off1 = atStart ? 0 : off;
                    List<Integer> fill = PieceLayout.fill(len - off0 - off1, new int[]{1});
                    for (int[] bx : PieceLayout.boxes(a, dir, off0, fill, w, 0))
                        for (int x = bx[0]; x <= bx[2]; x++) for (int z = bx[1]; z <= bx[3]; z++) cover.merge((long) x << 32 ^ (z & 0xFFFFFFFFL), 1, Integer::sum);
                    // The band the line should cover: its full width, from the joint cell to its far end.
                    for (int[] bx : PieceLayout.boxes(a, dir, 0, List.of(len), w, 0))
                        for (int x = bx[0]; x <= bx[2]; x++) for (int z = bx[1]; z <= bx[3]; z++) want.add((long) x << 32 ^ (z & 0xFFFFFFFFL));
                }
                check(cover.values().stream().allMatch(v -> v == 1), what + ": footprints overlap");
                check(cover.keySet().containsAll(want), what + ": gap between a run and its joint");
                if (jb == null) for (int x = sq[0]; x <= sq[2]; x++) for (int z = sq[1]; z <= sq[3]; z++)
                    check(cover.getOrDefault((long) x << 32 ^ (z & 0xFFFFFFFFL), 0) == 1, what + ": joint square not covered once at " + x + "," + z);
            }
        // A T's bar runs through; the stem stops at it.
        check(PieceLayout.owner(new int[]{1, 2, 0}) == 1, "T: the bar owns the butt joint");
        // Leftover cells go to the free end: a run into a joint starts after them, a run out of one right at it.
        check(PieceLayout.runStart(0, 2, true, false) == 2 && PieceLayout.runStart(3, 2, false, true) == 3
                && PieceLayout.runStart(3, 2, false, false) == 3, "leftover at the free end");
        // Too short: the joint / cap offsets plus the shortest straight.
        check(PieceLayout.need(3, 2, new int[]{8, 5}) == 10 && !LineSnap.canDrop(9, 10) && LineSnap.canDrop(10, 10), "too short = below need");
        check(PieceLayout.need(0, 0, new int[]{}) == Integer.MAX_VALUE && !LineSnap.canDrop(500, Integer.MAX_VALUE), "nothing fits: never droppable");
        check(PieceLayout.need(-2, 0, new int[]{4}) == 2, "a butt owner reaching back needs less");
        // The live segment is laid out again only when its key changes.
        int[] k1 = {0, 0, 5, 0, 1, 7, 42};
        check(LineSnap.relayout(null, k1) && !LineSnap.relayout(k1, k1.clone()), "same key: no relayout");
        check(LineSnap.relayout(k1, new int[]{0, 0, 6, 0, 1, 7, 42}) && LineSnap.relayout(k1, new int[]{0, 0, 5, 0, 1, 8, 42})
                && LineSnap.relayout(k1, new int[]{0, 0, 5, 0, 1, 7, 43}), "end / plan / options change: relayout");
    }

    /** Build all: what is sent and what stays, with its reason, for every item kind, creative and survival. */
    private static void buildAll() {
        check(Plan.decide(false, true, false, true, false) == Plan.Build.SEND, "creative hut without the server part: Structurize paste");
        check(Plan.decide(false, true, true, false, false) == Plan.Build.SEND, "creative decoration");
        check(Plan.decide(true, true, true, true, true) == Plan.Build.OUTSIDE, "outside stays");
        check(Plan.decide(false, false, true, true, false) == Plan.Build.NO_ITEM, "survival hut without its item");
        check(Plan.decide(false, false, true, true, true) == Plan.Build.SEND, "survival hut with its item");
        check(Plan.decide(false, false, false, false, false) == Plan.Build.DECO_WINDOW, "survival decoration without the server part");
        check(Plan.decide(false, false, true, false, false) == Plan.Build.SEND, "survival decoration: work order");
        check(Plan.decideLine(true, false, false, false, true) == Plan.Build.SEND, "segment sent");
        check(Plan.decideLine(false, false, false, false, true) == Plan.Build.NEEDS_SERVER, "segment without the server part");
        check(Plan.decideLine(true, false, true, false, true) == Plan.Build.NO_PIECES && Plan.decideLine(true, true, false, false, true) == Plan.Build.OUTSIDE
                && Plan.decideLine(true, false, false, true, true) == Plan.Build.IN_FLIGHT, "segment kept reasons");
        // Blueprints still loading: pieces could be missing or a joint a butt joint, so it waits (even with pieces).
        check(Plan.decideLine(true, false, false, false, false) == Plan.Build.LOADING && Plan.decideLine(true, false, true, false, false) == Plan.Build.LOADING,
                "incomplete layout is never sent");
        check(Plan.Build.values().length == 9, "reasons");
    }

    /**
     * Real footprints (medievaloak level 5 wall segment 6 x 9 and its 7 x 7 tower, whose outer ring is only a parapet
     * overhang): for every face and turn of the tower and both ways round of the segment, the run starts exactly at
     * the tower body's face (its overhang skipped) and its centreline meets the face's centre.
     */
    private static void towerFaces() throws Exception {
        if (!new java.io.File(PackPieces.JAR).isFile()) {
            System.out.println("CityBuilder self-check: " + PackPieces.JAR + " missing, tower face check skipped");
            return;
        }
        PieceLayout.Grid tower = PackPieces.grid("medievaloak/walls/tower/tower5.blueprint"), seg = PackPieces.grid("medievaloak/walls/segment/segment5.blueprint");
        int[] c = {0, 0};
        java.util.Set<Integer> gaps = new java.util.TreeSet<>();
        for (int k = 0; k < 4; k++) {
            PieceLayout.Grid t = tower.turned(k);
            int[] jb = PieceLayout.centred(c, t.sx(), t.sz());
            for (int d = 0; d < 4; d++)
                for (int runDir : new int[]{d, (d + 2) % 4}) {
                    PieceLayout.Grid sg = seg.turned(PieceLayout.turns(seg.sx(), seg.sz(), runDir));
                    int width = Math.min(seg.sx(), seg.sz()), run = Math.max(seg.sx(), seg.sz());
                    int[] at = PieceLayoutJoints.attach(c, d, jb, t, sg, width, run, Math.max(3, width));
                    String what = "tower turn " + k + " face " + d + " run " + runDir;
                    int ti = t.inset(d), si = sg.inset((d + 2) % 4);
                    check(ti == 1 && si == 0, what + ": insets " + ti + "," + si + " (tower ring is overhang)");
                    // The run never clears or replaces a block of the tower (either build order), and stops at the
                    // body face when that is safe, else at the box edge.
                    int[] rb = PieceLayout.boxes(c, d, at[0], List.of(run), width, at[1]).get(0);
                    check(!PieceLayoutJoints.destructive(t, jb[0], -t.ground(), jb[1], sg, rb[0], -sg.ground(), rb[1]), what + ": destructive overlap");
                    int bodyFace = PieceLayout.reach(c, d, jb) - 1 - ti, runFirst = at[0] + si;
                    check(runFirst == bodyFace + 1 || at[0] == PieceLayout.reach(c, d, jb), what + ": run starts at " + runFirst + ", body face at " + bodyFace);
                    gaps.add(runFirst - bodyFace - 1);
                    // Centrelines: the run's solid face, shifted, centred on the tower's face.
                    int ref = d % 2 == 0 ? c[1] : c[0];
                    int[] sbox = PieceLayout.boxes(c, d, at[0], List.of(run), width, 0).get(0);
                    var a = t.profile(d, ti, (d % 2 == 0 ? jb[1] : jb[0]) - ref, false);
                    var b = sg.profile((d + 2) % 4, si, (d % 2 == 0 ? sbox[1] : sbox[0]) - ref, false);
                    double ca = a.stream().mapToLong(v -> v & 0xFFFF).average().orElse(0), cb = b.stream().mapToLong(v -> v & 0xFFFF).average().orElse(0) + at[1];
                    check(Math.abs(ca - cb) <= 0.75, what + ": run centre " + cb + " vs tower face centre " + ca + " (shift " + at[1] + ")");
                }
        }
        System.out.println("CityBuilder self-check: medievaloak tower5 / segment5 gaps at the tower body: " + gaps);
        bundledJoints();
        // Grid turns match Structurize's clockwise turn: four turns are the identity, one swaps the sides.
        check(java.util.Arrays.equals(seg.turned(4).ids(), seg.ids()) && seg.turned(1).sx() == seg.sz(), "grid turns");
    }

    /**
     * Every bundled pack's road / wall families: each joint piece the layout uses (corner, T, cross, tower), every turn
     * and face, the family's main straight both ways round. The run never clears or replaces a block of the joint in
     * either build order; prints which families meet the joint body exactly and which keep a gap.
     */
    private static void bundledJoints() throws Exception {
        java.util.Map<String, List<com.volcanicmg.mccitybuilder.planner.PieceSets.Piece>> byPack = new java.util.TreeMap<>();
        java.util.Map<String, PieceLayout.Grid> grids = new java.util.HashMap<>();
        for (String full : PackPieces.pieces()) {
            String pack = full.substring(0, full.indexOf('/')), path = full.substring(pack.length() + 1);
            PieceLayout.Grid g = PackPieces.grid(full);
            grids.put(full, g);
            String[] sn = com.volcanicmg.mccitybuilder.planner.PieceSets.split(path.substring(path.lastIndexOf('/') + 1));
            byPack.computeIfAbsent(pack, k -> new java.util.ArrayList<>()).add(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece(path, sn[0], Integer.parseInt(sn[1]), g.sx(), g.sy(), g.sz()));
        }
        List<String> exact = new java.util.ArrayList<>(), gapped = new java.util.ArrayList<>(), tees = new java.util.ArrayList<>();
        int checked = 0;
        for (var en : byPack.entrySet())
            for (var fam : com.volcanicmg.mccitybuilder.planner.PieceSets.classify(en.getValue()).values()) {
                if (fam.straights().isEmpty()) continue;
                var st = fam.straights().get(0).first();
                PieceLayout.Grid sgrid = grids.get(en.getKey() + "/" + st.path());
                int width = st.across(), run = st.run(), worst = 0;
                String worstOf = "";
                // The joint roles the layout uses (inner corners are browse-only).
                for (var role : List.of(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CORNER, com.volcanicmg.mccitybuilder.planner.PieceSets.Role.TEE, com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CROSS,
                        com.volcanicmg.mccitybuilder.planner.PieceSets.Role.TOWER))
                    for (var grp : fam.of(role)) {
                        PieceLayout.Grid jg = grids.get(en.getKey() + "/" + grp.first().path());
                        int[] c = {0, 0};
                        for (int d = 0; d < 4; d++)
                            for (int runDir : new int[]{d, (d + 2) % 4}) {
                                PieceLayout.Grid sg = sgrid.turned(PieceLayout.turns(sgrid.sx(), sgrid.sz(), runDir));
                                // Every turn is checked for safety; the gap counts for the turn the layout picks for this face.
                                int best = 0;
                                double bestScore = -1;
                                for (int k = 0; k < 4; k++) {
                                    PieceLayout.Grid t = jg.turned(k);
                                    int[] jb = PieceLayout.centred(c, t.sx(), t.sz());
                                    int[] at = PieceLayoutJoints.attach(c, d, jb, t, sg, width, run, Math.max(3, width));
                                    int[] rb = PieceLayout.boxes(c, d, at[0], List.of(run), width, at[1]).get(0);
                                    check(!PieceLayoutJoints.destructive(t, jb[0], -t.ground(), jb[1], sg, rb[0], -sg.ground(), rb[1]),
                                            en.getKey() + " " + fam.key() + " " + grp.base() + " turn " + k + " face " + d + ": destructive overlap");
                                    double sc = PieceLayoutJoints.faceScore(c, d, jb, t, sg, width, run);
                                    if (sc > bestScore + 1e-9) {
                                        bestScore = sc;
                                        best = k;
                                    }
                                    checked++;
                                }
                                PieceLayout.Grid t = jg.turned(best);
                                int[] jb = PieceLayout.centred(c, t.sx(), t.sz());
                                int[] at = PieceLayoutJoints.attach(c, d, jb, t, sg, width, run, Math.max(3, width));
                                int gap = at[0] + sg.inset((d + 2) % 4) - (PieceLayout.reach(c, d, jb) - t.inset(d));
                                if (gap > worst) {
                                    worst = gap;
                                    worstOf = grp.base();
                                }
                            }
                    }
                // T junction with walls sized for this family's corner: straights lost with the T piece (before) and
                // with auto's pick, tower allowed as a fallback, and every same-width straight as a filler (after).
                if (!fam.of(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CORNER).isEmpty() && !fam.of(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.TEE).isEmpty()) {
                    int[] lensAll = fam.straights().stream().flatMap(gq -> gq.pieces().stream()).filter(pq -> pq.across() == width).mapToInt(com.volcanicmg.mccitybuilder.planner.PieceSets.Piece::run).distinct().toArray();
                    int[] c0 = {0, 0}, outs = {2, 1, 0};
                    PieceLayout.Grid cg = grids.get(en.getKey() + "/" + fam.of(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CORNER).get(0).first().path());
                    int cells = cornerOff(cg, sgrid, new int[]{2, 1}, run, width) + 2 * run;
                    List<int[]> tf = new java.util.ArrayList<>();
                    List<String> names = new java.util.ArrayList<>();
                    for (var role : List.of(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.TEE, com.volcanicmg.mccitybuilder.planner.PieceSets.Role.TOWER))
                        for (var grp : fam.of(role)) {
                            PieceLayout.Grid bt = bestTurn(grids.get(en.getKey() + "/" + grp.first().path()), sgrid, outs, run, width);
                            int pcs = 0, lft = 0;
                            for (int o : outs) {
                                PieceLayout.Grid sg = sgrid.turned(PieceLayout.turns(sgrid.sx(), sgrid.sz(), o));
                                int off = PieceLayoutJoints.attach(c0, o, PieceLayout.centred(c0, bt.sx(), bt.sz()), bt, sg, width, run, Math.max(3, width))[0];
                                int[] f = PieceLayout.runFit(cells - off, lensAll);
                                pcs += f[0];
                                lft += f[1];
                            }
                            tf.add(new int[]{pcs, lft});
                            names.add(role.name().toLowerCase(java.util.Locale.ROOT));
                        }
                    int[] teeOnly = tf.get(0);
                    int[] lone = PieceLayout.runFit(cells - 0, new int[]{run});
                    int teeStraights = fam.of(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.TEE).size();
                    int pick = PieceLayout.pickJoint(tf, teeStraights);
                    tees.add(en.getKey() + " " + fam.key().substring(fam.key().indexOf(':') + 1) + ": gap " + teeOnly[1] + " -> " + tf.get(pick)[1] + " (" + names.get(pick) + ")");
                    check(tf.get(pick)[1] <= teeOnly[1] && lone[0] >= 0, "auto never worse than the T piece");
                }
                (worst == 0 ? exact : gapped).add(en.getKey() + " " + fam.key().substring(fam.key().indexOf(':') + 1) + (worst == 0 ? "" : " " + worst + " at " + worstOf));
            }
        check(checked > 100, "bundled joints checked: " + checked);
        System.out.println("CityBuilder self-check: runs meet the joint body exactly: " + exact);
        System.out.println("CityBuilder self-check: runs keep a gap (blocks) to the joint body: " + gapped);
        System.out.println("CityBuilder self-check: T junction of walls sized for the corner, uncovered cells T piece -> auto: " + tees);
    }

    /** Heights (flat = highest ground, chain = one level, joints = highest neighbour) and the plan file keeping them. */
    private static void heightsAndRecords() {
        int[] own = {64, 66, 63, 70}, high = {65, 67, 64, 71};
        int[] flat = PieceLayoutHeights.levels(Plan.FLAT, own, high, 2, Plan.NO_BASE);
        check(java.util.Arrays.stream(flat).allMatch(v -> v == 73), "flat segment = highest ground + dy: " + java.util.Arrays.toString(flat));
        check(java.util.Arrays.equals(PieceLayoutHeights.levels(Plan.FOLLOW, own, high, -1, Plan.NO_BASE), new int[]{63, 65, 62, 69}), "follow + dy");
        int[] sm = PieceLayoutHeights.levels(Plan.SMOOTH, own, high, 0, Plan.NO_BASE);
        boolean steps = true;
        for (int i = 0; i < sm.length; i++) steps &= sm[i] >= own[i] && (i == 0 || Math.abs(sm[i] - sm[i - 1]) <= 1);
        check(steps, "smooth: steps of 1, never buried: " + java.util.Arrays.toString(sm));
        // Chain: the first segment fixes the level, a higher one lifts it for all, a lower one keeps it.
        int base = PieceLayoutHeights.chainBase(Plan.NO_BASE, 70);
        base = PieceLayoutHeights.chainBase(base, 74);
        base = PieceLayoutHeights.chainBase(base, 66);
        int[] s1 = PieceLayoutHeights.levels(Plan.CHAIN, new int[]{60, 61}, new int[]{62, 63}, 1, base), s2 = PieceLayoutHeights.levels(Plan.CHAIN, new int[]{70}, new int[]{71}, 1, base);
        check(base == 74 && s1[0] == 75 && s1[1] == 75 && s2[0] == 75, "chain-flat shares one level: " + base);
        check(PieceLayoutHeights.jointLevel(64, new int[]{66, 70}) == 70 && PieceLayoutHeights.jointLevel(64, new int[]{}) == 64 && PieceLayoutHeights.jointLevel(72, new int[]{66, 70}) == 72,
                "joint = highest of its ground and its neighbours (one Y at the seam)");
        // A smoothed run whose first piece rose to its joint: the rest rises outward by at most 1 per piece, never down.
        check(java.util.Arrays.equals(PieceLayoutHeights.raiseSmooth(new int[]{64, 64, 65, 66}, 0, 68), new int[]{68, 67, 66, 66})
                && java.util.Arrays.equals(PieceLayoutHeights.raiseSmooth(new int[]{70, 64, 64}, 1, 66), new int[]{70, 66, 65}), "re-smoothed outward after a raise");
        // Deleting a decoration / a retired building: only the blueprint's own blocks, never a hut, storage with
        // contents or an entity's support; an emptied container (a moved building's) goes.
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.remove(true, false, true, false, false) && !com.volcanicmg.mccitybuilder.planner.PasteRules.remove(false, false, true, false, false)
                && !com.volcanicmg.mccitybuilder.planner.PasteRules.remove(true, true, false, false, false) && com.volcanicmg.mccitybuilder.planner.PasteRules.remove(true, true, true, false, false)
                && !com.volcanicmg.mccitybuilder.planner.PasteRules.remove(true, false, true, true, false) && !com.volcanicmg.mccitybuilder.planner.PasteRules.remove(true, false, true, false, true),
                "matching-only removal decisions");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.mode(List.of(64, 63, 64, 70, 64, 63)) == 64 && com.volcanicmg.mccitybuilder.planner.PasteRules.mode(List.of(5, 3)) == 3
                && com.volcanicmg.mccitybuilder.planner.PasteRules.mode(List.of()) == Integer.MIN_VALUE, "ground around = most common height");
        // A move's footprints may not share a block; records match exactly (pack, normalised path, anchor, turn).
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.overlap(new int[]{0, 60, 0, 9, 70, 9}, new int[]{9, 70, 9, 20, 80, 20})
                && !com.volcanicmg.mccitybuilder.planner.PasteRules.overlap(new int[]{0, 60, 0, 9, 70, 9}, new int[]{10, 60, 0, 20, 70, 9}), "footprint overlap");
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.recordKey(3, "p", "a\\b.blueprint", 1, 2, 3, 1).equals(com.volcanicmg.mccitybuilder.planner.PasteRules.recordKey(3, "p", "a/b.blueprint", 1, 2, 3, 1))
                && !com.volcanicmg.mccitybuilder.planner.PasteRules.recordKey(3, "p", "a/b.blueprint", 1, 2, 3, 1).equals(com.volcanicmg.mccitybuilder.planner.PasteRules.recordKey(3, "p", "a/b.blueprint", 1, 2, 3, 2)),
                "built record keys");
        // Built pieces round trip and stay as built (a new run meeting a built joint takes them as they are).
        var bp = new Plan.BuiltPiece(0, 0, 20, 0, "walls/corner/corner5.blueprint", 3, 23, 71, 2, 17, -3, 23, 3, "CORNER");
        var built = PlanText.readBuilt(PlanText.write(List.of(), List.of(new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 5, -1, false, false).asBuilt()), java.util.Map.of(), java.util.Map.of(bp.key(), List.of(bp))));
        check(built.get(PlanBuilt.lineKey(0, 0, 20, 0)).equals(List.of(bp)), "built pieces round trip");
        var pruned = new java.util.HashMap<>(built);
        PlanBuilt.pruneBuilt(pruned, List.of());
        check(pruned.isEmpty(), "built pieces go with their segment");
        // Sloped ground under a run with a cap at its start: the cap and the first straight meet at one level.
        check(java.util.Arrays.equals(PieceLayoutHeights.shareSeams(new int[]{64, 66, 67, 69}, new boolean[]{true, false, false, false}), new int[]{66, 66, 67, 69})
                && java.util.Arrays.equals(PieceLayoutHeights.shareSeams(new int[]{64, 66, 70, 67}, new boolean[]{false, false, true, false}), new int[]{64, 70, 70, 70}),
                "a cap / gate and its neighbours share a level");
        var l = new Plan.Line("wall", 0, 0, 20, 0, "medievaloak", "wall:walls/segment", 5, -1, true, false, true, Plan.CHAIN, -3, 74, true);
        String text = PlanText.write(List.of(), List.of(l, new Plan.Line("road", 0, 0, 0, 9, "birch", "road:x", 1, -1, false, false)));
        var back = PlanText.readLines(text);
        check(back.size() == 2 && back.get(0).equals(l) && back.get(0).built() && back.get(0).flip(), "height, flip and built records round trip: " + back);
        check(PlanText.readLines("mccitybuilder-plan\t1\nL2\twall\t0\t0\t9\t0\tp\tf\t1\t-1\tfalse\tfalse\n").get(0).height() == Plan.FOLLOW, "old L2 rows read");
        check(PlanText.readLines("mccitybuilder-plan\t1\nL3\twall\t0\t0\t9\t0\tp\tf\t1\t-1\tfalse\tfalse\tfalse\t9\t0\t0\tfalse\n").isEmpty(), "bad height mode skipped");
        var lines = new java.util.ArrayList<>(List.of(new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 1, -1, false, true).asBuilt(),
                new Plan.Line("wall", 0, 5, 20, 5, "p", "f", 1, -1, false, true)));
        check(PlanRoute.split(lines, new int[]{8, 0}, Plan.Line::built) == -1 && lines.size() == 2, "built records are never split");
        check(PlanRoute.split(lines, new int[]{8, 5}, Plan.Line::built) == 1 && lines.size() == 3 && lines.get(1).x1() == 8 && !lines.get(1).gate() && lines.get(2).gate(), "split at a cell: the gate stays with the middle");
        check(PlanText.readLines("mccitybuilder-plan\t1\nL3\twall\t0\t0\t9\t0\tp\tf\t1\t-1\tfalse\tfalse\tfalse\t2\t0\t99999\tfalse\n").isEmpty(), "hostile base skipped");
    }

    /** Snapping: exact lengths for real families, the T crossing, axes and seam grid, the zoom radius, browse order. */
    private static void snapping() {
        // Length snap gives zero gap: medievaloak segments (9), spacewars walls (12 / 6), birch simple path (10).
        int[][] fam = {{9}, {12, 6}, {10}};
        int[][] offs = {{4, 4}, {6, 0}, {0, 0}};
        for (int f = 0; f < fam.length; f++)
            for (int raw = 5; raw < 60; raw += 7) {
                int n = LineSnap.snapLength(raw, offs[f][0], offs[f][1], fam[f]);
                int rest = n - offs[f][0] - offs[f][1], sum = PieceLayout.fill(rest, fam[f]).stream().mapToInt(Integer::intValue).sum();
                check(sum == rest && rest > 0 && Math.abs(n - raw) <= 20, "length snap " + java.util.Arrays.toString(fam[f]) + " " + raw + " -> " + n + " leaves " + (rest - sum));
            }
        // T: a run east from (0, 5) crosses a north-south segment at x = 12.
        List<int[][]> segs = List.of(new int[][]{{12, 0}, {12, 20}}, new int[][]{{0, 30}, {20, 30}});
        check(LineSnap.crossing(new int[]{0, 5}, 0, 10.6, segs, 3) == 12 && LineSnap.crossing(new int[]{0, 5}, 0, 4, segs, 3) == -1, "T crossing snap");
        check(LineSnap.crossing(new int[]{0, 25}, 0, 12, segs, 3) == -1, "past the segment's end: no T");
        // Axes: a parallel wall's start lands on the other's line and seam grid; a perpendicular one on its axis.
        var ax = LineSnap.axes(List.<int[][]>of(new int[][]{{0, 30}, {20, 30}}), 9, 4);
        check(LineSnap.nearest(31.2, ax.get(1), 2.5) == 30 && LineSnap.nearest(17.4, ax.get(0), 2.5) == 18, "axis and seam grid snap");
        check(LineSnap.nearest(40, ax.get(1), 2.5) == Integer.MIN_VALUE, "far from any axis: free");
        var wall = List.<int[][]>of(new int[][]{{0, 30}, {20, 30}});
        check(LineSnap.near(wall, 10, 50, 32).size() == 1 && LineSnap.near(wall, 10, 80, 32).isEmpty() && LineSnap.near(wall, 60, 30, 32).isEmpty(), "axis snap only follows nearby walls");
        check(LineSnap.radius(20) == LineSnap.RADIUS && LineSnap.radius(80) == 8 && LineSnap.radius(400) == 10, "snap radius grows with height");
        // T on a straight: the branch lands on a piece's middle, not its seam (pieces 0..8 and 9..17).
        check(LineSnap.nearest(9.6, List.of(4, 13), Double.MAX_VALUE) == 13 && LineSnap.nearest(7.2, List.of(4, 13), Double.MAX_VALUE) == 4, "T at a piece's middle");
        // Browse order: straights, then corner .. tower, each blueprint once.
        var P = com.volcanicmg.mccitybuilder.planner.PieceSets.class;
        java.util.Map<com.volcanicmg.mccitybuilder.planner.PieceSets.Role, List<com.volcanicmg.mccitybuilder.planner.PieceSets.Piece>> per = new java.util.EnumMap<>(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.class);
        per.put(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.TOWER, List.of(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("t", "t", 1, 7, 22, 7)));
        per.put(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.STRAIGHT, List.of(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("s1", "s", 1, 6, 9, 9),
                new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("s2", "s", 2, 6, 9, 5)));
        per.put(com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CORNER, List.of(new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("c", "c", 1, 7, 13, 7),
                new com.volcanicmg.mccitybuilder.planner.PieceSets.Piece("s1", "s", 1, 6, 9, 9)));
        var order = com.volcanicmg.mccitybuilder.planner.PieceSets.browse(per).stream().map(com.volcanicmg.mccitybuilder.planner.PieceSets.Piece::path).toList();
        check(order.equals(List.of("s1", "s2", "c", "t")) && P != null, "browse order: " + order);
    }

    /** Build all's single requests: three entries, the server busy once, all built in order; a refusal stays. */
    private static void buildQueue() {
        var q = new com.volcanicmg.mccitybuilder.planner.BuildQueue<String>();
        for (String s : List.of("baker", "well", "house")) q.add(s);
        long now = 0;
        int id = 1;
        List<String> sent = new java.util.ArrayList<>();
        boolean busied = false;
        for (int step = 0; step < 100 && !q.idle(); step++) {
            now += 500;
            String it = q.next(now, id);
            if (it == null) continue;
            sent.add(it);
            // Nothing else goes out while one is in flight.
            check(q.next(now + 1, id + 1) == null, "one at a time");
            if (it.equals("well") && !busied) {
                busied = true;
                check(q.answer(id, false, "busy", now) == null, "busy: not done yet");
            } else check(it.equals(q.answer(id, true, "", now)), "accepted: done");
            id++;
        }
        check(q.done().equals(List.of("baker", "well", "house")) && q.kept().isEmpty() && sent.equals(List.of("baker", "well", "well", "house")),
                "all built after a busy reply: " + q.done() + " sent " + sent);
        check(q.answer(99, true, "", now) == null, "stray answer ignored");
        var r = new com.volcanicmg.mccitybuilder.planner.BuildQueue<String>();
        r.add("tower");
        r.add("gate");
        check(r.next(0, 7).equals("tower") && r.answer(7, false, "refused", 0) == null && r.kept().get(0).reason().equals("refused"), "refused stays with its reason");
        check(r.next(10, 8).equals("gate") && r.next(10 + com.volcanicmg.mccitybuilder.planner.BuildQueue.ANSWER_MS, 9) == null && r.kept().get(1).reason().equals("timeout"),
                "no answer: kept as timeout");
        check(r.pending("gate") == false && r.idle(), "nothing left");
        // The timed-out gate was built after all: a late yes moves it to done, so it isn't sent again.
        check("gate".equals(r.answer(8, true, "", 10 + com.volcanicmg.mccitybuilder.planner.BuildQueue.ANSWER_MS + 5)) && r.done().contains("gate")
                && r.kept().size() == 1, "late acceptance after a timeout counts");
    }

    /**
     * Joining: another segment's end from all four sides gives a joint exactly there; the screenshot case (a wall
     * coming down across another's free end, 1-2 blocks off) moves that free end onto its line; inner / outer corners
     * by turn and flip; the T that used to cost medievaloak walls their pieces; growing a run for a new joint.
     */
    private static void joining() throws Exception {
        int[][] a = {{0, 0}, {10, 0}};
        for (int[] st : new int[][]{{10, -12}, {10, 12}, {22, 0}, {-12, 0}}) {
            if (st[0] == -12) continue;
            int[] j = LineSnap.joinEnd(st, a, 1, true, 3);
            check(j != null && j[0] == 10 && j[1] == 0 && j[2] == 10 && j[3] == 0, "joint exactly on the end from " + st[0] + "," + st[1]);
        }
        // Coming back the other way along the same line: still that end (the segment runs onto it from beyond).
        int[] back = LineSnap.joinEnd(new int[]{25, 0}, a, 1, true, 3);
        check(back != null && back[0] == 10, "approach from the far side");
        for (int off : new int[]{1, 2}) {
            int[] j = LineSnap.joinEnd(new int[]{10 + off, -12}, a, 1, true, 3);
            check(j != null && j[0] == 10 + off && j[1] == 0 && j[2] == 10 + off, "perpendicular end " + off + " off: the free end moves onto the line, a corner forms");
            check(LineSnap.joinEnd(new int[]{10 - off - 12, -12}, a, 1, true, 3) == null, "too far off: no joint");
        }
        check(LineSnap.joinEnd(new int[]{11, -12}, a, 1, false, 3) == null, "a shared end doesn't move");
        check(LineSnap.joinEnd(new int[]{3, 5}, new int[][]{{0, 0}, {10, 0}}, 1, true, 3) == null, "parallel and off the line: no joint");
        // Corners: east then north (a left turn) with the outside on the right wraps around it: outer; east then south: inner.
        Plan.Line east = new Plan.Line("wall", 0, 0, 10, 0, "p", "f", 1, 0, false, false), north = new Plan.Line("wall", 10, 0, 10, -10, "p", "f", 1, 0, false, false),
                south = new Plan.Line("wall", 10, 0, 10, 10, "p", "f", 1, 0, false, false);
        check(PieceLayout.outside(0, false) == 1 && PieceLayout.outside(0, true) == 3 && PieceLayout.outside(3, false) == 0, "walls face out to the right, flipped to the left");
        check(!PieceLayout.concave(List.of(east, north), List.of(2, 3)) && PieceLayout.concave(List.of(east, south), List.of(2, 1))
                && PieceLayout.concave(List.of(east.withFlip(true), north.withFlip(true)), List.of(2, 3)), "inner / outer corner by turn and flip");
        check(!PieceLayout.concave(List.of(east, north.withFlip(true)), List.of(2, 3)) && !PieceLayout.concave(List.of(east, south.withFlip(true)), List.of(2, 1)),
                "walls facing different ways: the plain corner");
        Plan.Line re = new Plan.Line("road", 0, 0, 10, 0, "p", "f", 1, 0, false, false), rs = new Plan.Line("road", 10, 0, 10, 10, "p", "f", 1, 0, false, false);
        check(!PieceLayout.concave(List.of(re, rs), List.of(2, 1)), "roads have no outside");
        check(LineSnap.radiusPx(40, 70, 240, 24) > LineSnap.RADIUS && LineSnap.radiusPx(1, 70, 240, 24) == LineSnap.RADIUS, "snap radius in screen pixels");
        check(LineSnap.extension(18, 0, 4, new int[]{9}, 20) == 4 && LineSnap.extension(22, 0, 4, new int[]{9}, 20) == 0, "grow a run for a new joint");
        check(PieceLayout.pickJoint(List.of(new int[]{4, 2}, new int[]{6, 0}), 1) == 1 && PieceLayout.pickJoint(List.of(new int[]{6, 2}, new int[]{6, 0}), 1) == 0,
                "a fallback tower only when it keeps more straights");
        if (!new java.io.File(PackPieces.JAR).isFile()) return;
        // The bug: medievaloak walls sized for a corner, then a third wall joins. Each run must keep its straights.
        PieceLayout.Grid seg = PackPieces.grid("medievaloak/walls/segment/segment5.blueprint");
        java.util.Map<String, PieceLayout.Grid> joint = new java.util.LinkedHashMap<>();
        joint.put("corner", PackPieces.grid("medievaloak/walls/corner/corner5.blueprint"));
        joint.put("tee", PackPieces.grid("medievaloak/walls/corner/tcorner5.blueprint"));
        joint.put("tower", PackPieces.grid("medievaloak/walls/tower/tower5.blueprint"));
        int run = 9, width = 6;
        int[] c = {0, 0};
        int[] cornerOuts = {2, 1}, teeOuts = {2, 1, 0};
        int cells = cornerOff(joint.get("corner"), seg, cornerOuts, run, width) + 2 * run;
        List<int[]> fits = new java.util.ArrayList<>();
        for (String k : List.of("tee", "tower")) {
            PieceLayout.Grid best = bestTurn(joint.get(k), seg, teeOuts, run, width);
            int pieces = 0, left = 0;
            for (int o : teeOuts) {
                PieceLayout.Grid sg = seg.turned(PieceLayout.turns(seg.sx(), seg.sz(), o));
                int off = PieceLayoutJoints.attach(c, o, PieceLayout.centred(c, best.sx(), best.sz()), best, sg, width, run, Math.max(3, width))[0];
                int[] f = PieceLayout.runFit(cells - off, new int[]{run});
                pieces += f[0];
                left += f[1];
            }
            fits.add(new int[]{pieces, left});
        }
        int pick = PieceLayout.pickJoint(fits, 1);
        check(fits.get(pick)[0] == 6, "three walls sized for a corner keep both straights each at the T: " + fits.get(0)[0] + " with the T piece, "
                + fits.get(1)[0] + " with a tower, picked " + (pick == 0 ? "T" : "tower"));
        System.out.println("CityBuilder self-check: medievaloak T junction keeps straights: T piece " + fits.get(0)[0] + ", tower " + fits.get(1)[0]);
        // Plan side: adding the third / fourth wall and closing the ring never removes or shortens a wall.
        List<Plan.Line> ring = new java.util.ArrayList<>(List.of(new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 5, -1, false, false),
                new Plan.Line("wall", 20, 0, 20, 20, "p", "f", 5, -1, false, false)));
        List<Plan.Line> before = new java.util.ArrayList<>(ring);
        for (int[][] add : new int[][][]{{{20, 0}, {40, 0}}, {{20, 0}, {20, -20}}, {{20, 20}, {0, 20}}, {{0, 20}, {0, 0}}}) {
            check(PlanRoute.split(ring, add[0], Plan.Line::built) == -1 && PlanRoute.split(ring, add[1], Plan.Line::built) == -1, "ends at joints never split");
            ring.add(new Plan.Line("wall", add[0][0], add[0][1], add[1][0], add[1][1], "p", "f", 5, -1, false, false));
        }
        check(ring.containsAll(before) && ring.size() == 6, "no wall removed or shortened: " + ring.size());
    }

    private static int cornerOff(PieceLayout.Grid j, PieceLayout.Grid seg, int[] outs, int run, int width) {
        PieceLayout.Grid best = bestTurn(j, seg, outs, run, width);
        int[] c = {0, 0};
        PieceLayout.Grid sg = seg.turned(PieceLayout.turns(seg.sx(), seg.sz(), outs[0]));
        return PieceLayoutJoints.attach(c, outs[0], PieceLayout.centred(c, best.sx(), best.sz()), best, sg, width, run, Math.max(3, width))[0];
    }

    private static PieceLayout.Grid bestTurn(PieceLayout.Grid j, PieceLayout.Grid seg, int[] outs, int run, int width) {
        PieceLayout.Grid best = j;
        double bs = -1;
        int[] c = {0, 0};
        for (int k = 0; k < 4; k++) {
            PieceLayout.Grid t = j.turned(k);
            double sc = 0;
            for (int o : outs) sc += PieceLayoutJoints.faceScore(c, o, PieceLayout.centred(c, t.sx(), t.sz()), t, seg.turned(PieceLayout.turns(seg.sx(), seg.sz(), o)), width, run);
            if (sc > bs + 1e-9) {
                bs = sc;
                best = t;
            }
        }
        return best;
    }

    /** Edit mode moves: an end drag, a joint drag (one wall longer, the other shifted), a body drag; locked and reversing moves refused. */
    private static void editing() {
        Plan.Line h = new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 1, -1, false, false), v = new Plan.Line("wall", 20, 0, 20, 20, "p", "f", 1, -1, false, false);
        var m = PlanMove.move(List.of(h, v), List.of(new int[]{0, 0}), -5, 0, l -> false);
        check(m != null && m.get(0).x0() == -5 && m.get(1).equals(v), "end drag lengthens");
        // The corner moves east 3 and south 2: the horizontal wall grows, the vertical one shifts (its far end is free).
        m = PlanMove.move(List.of(h, v), List.of(new int[]{20, 0}), 3, 2, l -> false);
        check(m != null && m.get(0).x1() == 23 && m.get(0).z1() == 2 && m.get(0).z0() == 2 && m.get(1).x0() == 23 && m.get(1).x1() == 23 && m.get(1).z1() == 20,
                "joint drag: both ends follow " + m);
        // The horizontal wall's far end is shared with a third wall: it can't shift across, only along.
        Plan.Line w = new Plan.Line("wall", 0, 0, 0, -20, "p", "f", 1, -1, false, false);
        m = PlanMove.move(List.of(h, v, w), List.of(new int[]{20, 0}), 3, 2, l -> false);
        check(m != null && m.get(0).z1() == 0 && m.get(0).x1() == 23 && m.get(1).x0() == 23 && m.get(2).equals(w), "shared far end: only the free component moves " + m);
        m = PlanMove.move(List.of(h, v), List.of(h.ends()), 0, 4, l -> false);
        check(m != null && m.get(0).z0() == 4 && m.get(1).z0() == 4 && m.get(1).z1() == 20, "body drag: the neighbour stretches");
        check(PlanMove.move(List.of(h, v), List.of(new int[]{0, 0}), 25, 0, l -> false) == null, "an end can't pass the other");
        check(PlanMove.move(List.of(h.asBuilt(), v), List.of(new int[]{20, 0}), 1, 0, Plan.Line::built) == null, "built walls don't move");
        // A batch answer arriving mid-drag: the release moves from the plan as it is then, so the built wall stays
        // built and unmoved; a line added mid-drag doesn't break it either.
        List<int[]> pts = List.of(new int[]{20, 0});
        var preview = PlanMove.move(List.of(h, v), pts, 3, 0, l -> false);
        var now = List.of(h.asBuilt(), v, new Plan.Line("wall", 50, 50, 60, 50, "p", "f", 1, -1, false, false));
        check(preview != null && PlanMove.move(now, pts, 3, 0, Plan.Line::built) == null, "answer mid-drag: the built wall isn't moved back to unbuilt");
        var later = PlanMove.move(List.of(h, v, now.get(2)), pts, 3, 0, Plan.Line::built);
        check(later != null && later.size() == 3 && PlanMove.moved(List.of(h, v, now.get(2)), later, pts).get(Plan.cell(20, 0))[0] == 23, "count change mid-drag");
        // M2: moving another wall's free end onto the line must leave it a straight.
        check(LineSnap.joinKeeps(14, 0, 4, new int[]{9}) && !LineSnap.joinKeeps(12, 0, 4, new int[]{9}) && !LineSnap.joinKeeps(30, 0, 4, new int[]{}), "join keeps a straight");
        java.util.Map<Long, Integer> jt = new java.util.HashMap<>(java.util.Map.of(Plan.cell(20, 0), Plan.J_TEE, Plan.cell(99, 99), Plan.J_TOWER));
        PlanMove.pruneJoints(jt, List.of(h, v));
        check(jt.size() == 1 && jt.containsKey(Plan.cell(20, 0)), "joint types of vanished joints pruned");
        var t = PlanText.readJoints(PlanText.write(List.of(), List.of(h), java.util.Map.of(Plan.cell(20, 0), Plan.J_INNER, Plan.cell(-3, 7), Plan.J_TOWER)));
        check(t.get(Plan.cell(20, 0)) == Plan.J_INNER && t.get(Plan.cell(-3, 7)) == Plan.J_TOWER && t.size() == 2, "joint types round trip");
    }

    /**
     * Continuity on the real blueprints, measured on the placed blocks ({@link JointCases#report}): every bundled road /
     * wall family, every joint role it has (corner, inner corner, T, cross, tower, end cap), both turn directions,
     * flipped and unflipped. Each run's visible cross-section at its face must match the joint's next layer as well
     * as any turn / shift / depth could (the layout is optimal), and the fit's own metric must agree with the blocks.
     * Prints which joints are continuous and a table of those that can't be, with the rows that differ.
     */
    /**
     * Every road family at every level: an L turning left and one turning right take their corner turned differently
     * (a road's cross-section is symmetric, so one turn can't serve both). Corners whose runs never touch them (lamp
     * pieces whose air would clear each other) once fell back to one turn for both. Jungle levels 1-3 were exceptions
     * while the harness laid square straights along their x side; along the family's run axis (as the planner does) they turn too.
     */
    private static void cornerTurns() throws Exception {
        if (!new java.io.File(PackPieces.JAR).isFile()) return;
        Map<String, JointCases.Case> left = new java.util.HashMap<>(), right = new java.util.HashMap<>();
        for (var cs : JointCases.allLevels()) {
            if (!cs.family().contains("infrastructure")) continue;
            if (cs.name().equals("L-left")) left.put(cs.family(), cs);
            if (cs.name().equals("L-right")) right.put(cs.family(), cs);
        }
        List<String> same = new java.util.ArrayList<>();
        for (var en : left.entrySet()) {
            var r = right.get(en.getKey());
            if (r != null && java.util.Arrays.equals(en.getValue().joint().ids(), r.joint().ids()) && en.getValue().joint().sx() == r.joint().sx()) same.add(en.getKey());
        }
        same.sort(null);
        check(same.isEmpty(),
                "road corners turn both ways at every level: " + same);
    }

    /**
     * Joint geometry checks over every family, level and variant ({@link JointCases#allLevels}), each a ratchet
     * against {@code src/test/resources/joint-baseline.txt}: entries are keyed by geometry (family, case, joint piece
     * and turn, each run's straight and off / shift / depth), so a level that lays out the same is one entry. A new
     * failure fails, and so does a baselined case that now passes, so the list only shrinks
     * ({@code -DwriteBaseline=true} rewrites both baseline files).
     * <ul>
     * <li>wallCornerTurns: an asymmetric wall corner whose closed sides look more like the straight's end than its
     * arms do by over 0.15 ({@link PieceLayout#armClosed}) fails when no run touches it well (none, the best under
     * 0.3) or one barely does (under 0.5); with both runs meeting it well it is only listed for review;</li>
     * <li>noOverhang: a run that touches nothing stays within the joint's lateral span (plus its own side trim);</li>
     * <li>throughArmsAligned: a T's or cross's opposite arms of one line running through (straights laid the same
     * way) line up: their visible end profiles' world lateral centres within half a cell;</li>
     * <li>tShiftCentred: a tower T's third arm that touches nothing sits on the tower's centre line;</li>
     * <li>noContactDelta: runs that touch nothing, per family, never more than the checked-in baseline
     * ({@code src/test/resources/no-contact.tsv}).</li>
     * </ul>
     */
    /**
     * A shape drawn turned lays out the same, turned: the joint's piece and each run against the joint's box. The
     * search isn't symmetric (the boxes' centring, ties kept in order), so the drawing direction could change a corner
     * (Ethan's "moving to the left creates a weird offset"); a built-in setting pins one layout for every direction.
     * Prints the differing cases and, with {@code -DpinLines=true}, the base layouts as built-in lines.
     *
     * @return "family|case" of every case that lays out differently drawn another way
     */
    static java.util.Set<String> rotationCheck(List<JointCases.Case> base) throws Exception {
        Map<String, JointCases.Case> byId = new java.util.HashMap<>();
        for (var cs : base) byId.put(cs.family() + "|" + cs.name(), cs);
        java.util.Set<String> bad = new java.util.TreeSet<>();
        Map<String, String> pins = new java.util.TreeMap<>();
        try {
            for (int r = 1; r < 4; r++) {
                JointCases.rot = r;
                for (var cs : JointCases.allLevels()) {
                    var b = byId.get(cs.family() + "|" + cs.name());
                    if (b == null || cs.butt() || cs.name().startsWith("T-split") || cs.name().startsWith("end")) continue;
                    if (!sameTurned(b, cs, r)) {
                        bad.add(cs.family() + "|" + cs.name());
                        String pin = JointCases.PINS.get(b);
                        if (pin != null) pins.put(pin.substring(0, pin.lastIndexOf('\t')), pin);
                    }
                }
            }
        } finally {
            JointCases.rot = 0;
        }
        if (Boolean.getBoolean("pinLines")) for (String p : pins.values()) System.out.println("PIN " + p);
        return bad;
    }

    /** @return true when {@code c} is {@code b} turned {@code r} quarter turns (joint piece, run boxes against the joint box) */
    private static boolean sameTurned(JointCases.Case b, JointCases.Case c, int r) {
        PieceLayout.Grid t = b.joint().turned(r);
        if (t.sx() != c.joint().sx() || !java.util.Arrays.equals(t.ids(), c.joint().ids()) || b.runs().size() != c.runs().size()) return false;
        int[] jb = b.jointBox();
        for (var rb : b.runs()) {
            int[] x = rb.box().clone();
            int w = jb[2] - jb[0] + 1, h = jb[3] - jb[1] + 1;
            int x0 = x[0] - jb[0], z0 = x[1] - jb[1], x1 = x[2] - jb[0], z1 = x[3] - jb[1];
            for (int i = 0; i < r; i++) {
                int nx0 = h - 1 - z1, nx1 = h - 1 - z0;
                z0 = x0;
                z1 = x1;
                x0 = nx0;
                x1 = nx1;
                int tmp = w;
                w = h;
                h = tmp;
            }
            int out = (rb.out() + r) % 4;
            boolean found = false;
            for (var rc : c.runs())
                if (rc.out() == out) found = rc.box()[0] - c.jointBox()[0] == x0 && rc.box()[1] - c.jointBox()[1] == z0 && rc.box()[2] - c.jointBox()[0] == x1
                        && rc.box()[3] - c.jointBox()[1] == z1;
            if (!found) return false;
        }
        return true;
    }

    /** @return a grid's hash by block names, not the reader's ids (those depend on the order pieces were first read) */
    private static int gridHash(PieceLayout.Grid g) {
        int h = 1;
        for (int id : g.ids()) h = 31 * h + (id > 0 ? PackPieces.name(id).hashCode() : id);
        return h;
    }

    /** @return a joint's layout as the planner places it: piece, turn (its blocks), box and each run's out, offset, shift, depth */
    private static String layoutSig(JointCases.Case cs) {
        StringBuilder g = new StringBuilder(cs.jointPath() + "|" + Integer.toHexString(gridHash(cs.joint())) + "|" + java.util.Arrays.toString(cs.jointBox()));
        for (var r : cs.runs()) g.append("|").append(r.out()).append(":").append(r.fit().off()).append(",").append(r.fit().shift()).append(",").append(r.fit().depth());
        return g.toString();
    }

    /**
     * Saved plans laid out joint by joint ({@link JointCases#fromPlan}): a line meeting joints at both ends takes one
     * sideways shift, so both its ends must put the run on the same line, and a run touching its joint must start right
     * at the joint's box (Ethan's colonial road corners: arms 1-2 cells off their runs, 1-cell grass gaps).
     *
     * @return the defects, per "joint cell run direction"
     */
    static List<String> planJointDefects(String text) throws Exception {
        List<Plan.Line> lines = PlanText.readLines(text);
        Map<String, Integer> at = new java.util.HashMap<>();
        List<String> bad = new java.util.ArrayList<>();
        for (var cs : JointCases.fromPlan(text)) {
            String[] xz = cs.name().split(",");
            int[] c = {Integer.parseInt(xz[0]), Integer.parseInt(xz[1])}, jb = cs.jointBox();
            for (var r : cs.runs()) {
                int d = r.out(), lat = d % 2 == 0 ? 1 : 0;
                int[] b = r.box();
                int gap = switch (d) {
                    case 0 -> b[0] - jb[2] - 1;
                    case 2 -> jb[0] - b[2] - 1;
                    case 1 -> b[1] - jb[3] - 1;
                    default -> jb[1] - b[3] - 1;
                };
                if (r.fit().depth() >= 0 && gap > 0) bad.add(cs.name() + " " + "ESWN".charAt(d) + " gap " + gap);
                // The line leaving c in direction d: where its run lies across it, seen from this end.
                for (Plan.Line l : lines) {
                    int[][] e = l.ends();
                    for (int k = 0; k < 2; k++) {
                        if (e[k][0] != c[0] || e[k][1] != c[1] || PieceLayout.dir(e[k], e[1 - k]) != d) continue;
                        Integer seen = at.put(PlanBuilt.lineKey(l.x0(), l.z0(), l.x1(), l.z1()), c[lat] + b[lat]);
                        if (seen != null && seen != c[lat] + b[lat]) bad.add(cs.name() + " " + "ESWN".charAt(d) + " off its line by " + (c[lat] + b[lat] - seen));
                    }
                }
            }
            // A T's or cross's two opposite arms laid with the same straight (one road running through) sit on one line.
            for (var a : cs.runs())
                for (var b : cs.runs())
                    if (b.out() == (a.out() + 2) % 4 && a.out() < b.out() && java.util.Arrays.equals(a.straight().ids(), b.straight().ids())) {
                        int lat = a.out() % 2 == 0 ? 1 : 0;
                        if (a.box()[lat] != b.box()[lat]) bad.add(cs.name() + " through arms " + "ESWN".charAt(a.out()) + "/" + "ESWN".charAt(b.out()) + " off each other by " + (b.box()[lat] - a.box()[lat]));
                    }
        }
        return bad;
    }

    /**
     * Road corners (Ethan's colonial level-1 corner1: its closed dirt-border sides scored like the road's end, so every
     * corner came out a quarter turn off, off its runs, with gaps). Only corners turned off their contact pick may
     * change: every other road joint must keep the layout of the build before (road-layouts.tsv; -DnoRoadFix -DwriteRoadLayouts
     * writes it), since the line tool snaps lengths from these offsets (fortress / birch line ends moved live when an
     * earlier fix changed them).
     */
    private static void roadCornerChecks(List<JointCases.Case> all) throws Exception {
        Map<String, String> now = new java.util.TreeMap<>();
        java.util.Set<String> turned = new java.util.TreeSet<>(), closed = new java.util.TreeSet<>();
        java.util.function.BiConsumer<String, JointCases.Case> add = (key, cs) -> {
            now.put(key, layoutSig(cs));
            if (JointCases.TURNED.contains(cs)) turned.add(key);
            if (JointCases.CLOSED.contains(cs)) closed.add(key);
        };
        for (var cs : all) if (cs.family().contains("infrastructure")) add.accept(cs.family() + "|" + cs.name(), cs);
        List<String> plans = List.of("ab-roads.txt", "ethan-road-corners.txt", "ethan-colonial-roads.txt");
        for (String plan : plans) for (var cs : JointCases.fromPlan(Files.readString(Path.of("src/test/resources/" + plan)))) add.accept(plan + "|" + cs.family() + "|" + cs.name(), cs);
        Path ref = Path.of("src/test/resources/road-layouts.tsv");
        if (Boolean.getBoolean("writeRoadLayouts")) {
            StringBuilder sb = new StringBuilder();
            now.forEach((k, v) -> sb.append(k).append('\t').append(v).append('\n'));
            Files.writeString(ref, sb.toString());
            return;
        }
        List<String> changed = new java.util.ArrayList<>();
        int compared = 0;
        for (String line : Files.readAllLines(ref)) {
            String[] f = line.split("\t");
            if (f.length != 2 || turned.contains(f[0])) continue;
            compared++;
            if (!f[1].equals(now.get(f[0]))) changed.add(f[0] + ": " + f[1] + " -> " + now.get(f[0]));
        }
        System.out.println("CityBuilder self-check: road joints turned off their pick (" + turned.size() + "): " + turned);
        System.out.println("CityBuilder self-check: other road joints changed from road-layouts.tsv (" + changed.size() + " of " + compared + "): " + changed);
        check(compared > 1000 && changed.isEmpty(), "road joints not turned keep their layout (and line-end snapping): " + changed);
        System.out.println("CityBuilder self-check: road corners with a closed side toward a run (" + closed.size() + "): " + closed);
        // The rest are left by PieceLayout#pickRoadCorner (no other turn meets the runs as well, e.g. fortress, right live).
        check(closed.size() <= 161 && closed.stream().noneMatch(k -> k.contains("colonial")), "road corners face their runs with their open sides (ratchet 161 = fortress 15, jungle 48, sandstone 98, kept by design: the better-fitting corner wins over open sides (Ethan); was 141 before jungle left its diagonal walks, lostcity and nordic are done, colonial none): " + closed);
        // The A/B plan's fortress corners aren't turned (the snapshot above); its birch corners turn here only because the harness lays out the even group, live picks odd.
        for (String plan : List.of("ethan-road-corners.txt", "ethan-colonial-roads.txt", "ethan-colonial-t.txt")) {
            List<String> d = planJointDefects(Files.readString(Path.of("src/test/resources/" + plan)));
            System.out.println("CityBuilder self-check: " + plan + " joint defects (" + d.size() + "): " + d);
            check(d.isEmpty(), "plan joints line up with their runs, no gaps: " + plan + " " + d);
        }
    }

    /**
     * The joint audit ({@link JointAudit}) per pack and issue, a ratchet against {@code src/test/resources/joint-audit.tsv}: a count above
     * the recorded one fails, and so does one below it (lower the file: {@code -DwriteBaseline=true}), so the defects only go down.
     */
    private static void auditRatchet(List<JointCases.Case> all) throws Exception {
        Map<String, Integer> now = JointAudit.counts(JointAudit.rows(all));
        Path file = Path.of("src/test/resources/joint-audit.tsv");
        if (Boolean.getBoolean("writeBaseline")) {
            StringBuilder sb = new StringBuilder();
            now.forEach((k, v) -> sb.append(k).append('\t').append(v).append('\n'));
            Files.writeString(file, sb.toString());
            return;
        }
        Map<String, Integer> was = new java.util.TreeMap<>();
        for (String l : Files.readAllLines(file)) if (l.contains("\t")) was.put(l.substring(0, l.indexOf('\t')), Integer.parseInt(l.substring(l.indexOf('\t') + 1)));
        List<String> up = new java.util.ArrayList<>(), down = new java.util.ArrayList<>();
        for (String k : new java.util.TreeSet<>(java.util.stream.Stream.concat(now.keySet().stream(), was.keySet().stream()).toList())) {
            int n = now.getOrDefault(k, 0), w = was.getOrDefault(k, 0);
            if (n > w) up.add(k + " " + w + " -> " + n);
            else if (n < w) down.add(k + " " + w + " -> " + n);
        }
        System.out.println("CityBuilder self-check: joint audit (" + now.values().stream().mapToInt(Integer::intValue).sum() + " findings), above its record (" + up.size() + "): " + up + "; below (" + down.size() + "): " + down);
        check(up.isEmpty() && down.isEmpty(), "joint audit findings per pack match joint-audit.tsv (lower it with -DwriteBaseline=true when they go down): worse " + up + " better " + down);
    }

    private static void jointChecks() throws Exception {
        if (!new java.io.File(PackPieces.JAR).isFile()) return;
        if (System.getProperty("contactFloor") != null) {
            PieceLayoutJoints.contactFloor = Double.parseDouble(System.getProperty("contactFloor"));
            PieceLayoutJoints.clearCache();
        }
        List<JointCases.Case> all = JointCases.allLevels();
        roadCornerChecks(all);
        auditRatchet(all);
        var turnedDiffer = rotationCheck(all);
        System.out.println("CityBuilder self-check: cases laid out differently when drawn turned (" + turnedDiffer.size() + "):");
        for (String r : turnedDiffer) System.out.println("  turned " + r);
        Path allowFile = Path.of("src/test/resources/joint-baseline.txt");
        java.util.Set<String> allow = new java.util.HashSet<>();
        if (Files.exists(allowFile))
            for (String line : Files.readAllLines(allowFile)) if (!line.isBlank()) allow.add(line.split("\t")[0]);
        Map<String, String> failing = new java.util.TreeMap<>();
        java.util.Set<String> seen = new java.util.HashSet<>(), passingAllowed = new java.util.TreeSet<>();
        List<String> fails = new java.util.ArrayList<>(), notes = new java.util.ArrayList<>(), review = new java.util.ArrayList<>(), mirrored = new java.util.ArrayList<>();
        Map<String, Integer> noContact = new java.util.TreeMap<>();
        for (var cs : all) {
            for (var r : cs.runs()) if (r.fit().depth() < 0) noContact.merge(cs.family(), 1, Integer::sum);
            String fam = cs.family().replaceAll(" L\\d+$", "");
            StringBuilder g = new StringBuilder(fam + "|" + cs.name() + "|" + cs.jointPath() + "|" + Integer.toHexString(gridHash(cs.joint())) + "x" + cs.joint().sx());
            for (var r : cs.runs())
                g.append("|").append(r.out()).append(":").append(Integer.toHexString(gridHash(r.straight()))).append(":").append(r.fit().off())
                        .append(",").append(r.fit().shift()).append(",").append(r.fit().depth());
            String geo = g.toString(), id = cs.family() + "|" + cs.name();
            if (!seen.add(geo)) continue;
            java.util.function.BiConsumer<String, Boolean> verdict = (check, ok) -> {
                String k = check + " " + geo;
                if (!ok) failing.put(k, check + " " + id);
                if (allow.contains(k)) {
                    if (ok) passingAllowed.add(check + " " + id);
                } else if (!ok) fails.add(check + " " + id);
            };
            if (fam.contains("walls") && cs.runs().size() == 2 && cs.name().startsWith("L-") && !cs.name().contains("tower")) {
                PieceLayout.Grid j = cs.joint(), t1 = j.turned(1);
                if (!(t1.sx() == j.sx() && java.util.Arrays.equals(t1.ids(), j.ids()))) {
                    List<Integer> outs = new java.util.ArrayList<>();
                    for (var r : cs.runs()) outs.add(r.out());
                    double[] ac = PieceLayoutJoints.armClosed(j, outs, cs.runs().get(0).straight(), false);
                    double best = 0, worst = 1;
                    boolean contact = false;
                    for (var r : cs.runs()) {
                        contact |= r.fit().depth() >= 0;
                        best = Math.max(best, r.fit().match());
                        worst = Math.min(worst, r.fit().match());
                    }
                    boolean looksTurned = ac[1] - ac[0] > 0.15;
                    // Weak contact (none, or the best run under 0.3) or a run that barely meets it (under 0.5): gates.
                    // A corner both runs meet well but whose closed sides look like the straight: listed for review.
                    if (!contact || best < 0.3 || worst < 0.5) verdict.accept("wallCornerTurns", !looksTurned);
                    else if (looksTurned) review.add(String.format("%s (arm %.2f, closed %.2f, runs %.2f-%.2f)", id, ac[0], ac[1], worst, best));
                }
            }
            for (var r : cs.runs()) {
                if (r.fit().depth() >= 0 || cs.butt()) continue;
                int d = r.out(), lat0 = d % 2 == 0 ? 1 : 0, lat1 = lat0 + 2;
                int jl = cs.jointBox()[lat1] - cs.jointBox()[lat0] + 1, rl = r.box()[lat1] - r.box()[lat0] + 1;
                if (rl > jl) continue;
                int ia = r.straight().inset((d + 1) % 4), ib = r.straight().inset((d + 3) % 4), trim = Math.max(ia, ib);
                verdict.accept("noOverhang", r.box()[lat0] >= cs.jointBox()[lat0] - trim && r.box()[lat1] <= cs.jointBox()[lat1] + trim);
            }
            if ((cs.name().startsWith("T") || cs.name().startsWith("cross")) && !cs.butt()) {
                boolean ok = true;
                StringBuilder nums = new StringBuilder();
                for (var a : cs.runs())
                    for (var b : cs.runs()) {
                        if (b.out() != (a.out() + 2) % 4 || a.out() > b.out()) continue;
                        if (!java.util.Arrays.equals(a.straight().ids(), b.straight().ids())) {
                            // Two chains both leaving the joint lay mirrored straights, whose sides differ by design:
                            // their world extents are only listed when they differ.
                            double[] ea = endExtent(a), eb = endExtent(b);
                            if (Math.abs(ea[0] - eb[0]) > 0.5 || Math.abs(ea[1] - eb[1]) > 0.5)
                                mirrored.add(String.format("%s %d/%d: [%.0f, %.0f] vs [%.0f, %.0f]", id, a.out(), b.out(), ea[0], ea[1], eb[0], eb[1]));
                            continue;
                        }
                        // One line running through (both straights laid the same way).
                        double ca = endCentre(a), cb = endCentre(b);
                        ok &= Math.abs(ca - cb) <= 0.5;
                        nums.append(String.format(" %d/%d: %.2f vs %.2f", a.out(), b.out(), ca, cb));
                    }
                verdict.accept("throughArmsAligned", ok);
                if (cs.family().matches("(medievaloak walls|fortress walls) L\\d+") && cs.name().equals("cross"))
                    notes.add(id + (ok ? " aligned" : " NOT aligned") + nums);
                if (cs.name().startsWith("T") && cs.jointPath().toLowerCase(java.util.Locale.ROOT).contains("tower"))
                    for (var r : cs.runs()) {
                        boolean through = false;
                        for (var b : cs.runs()) through |= b.out() == (r.out() + 2) % 4;
                        if (through || r.fit().depth() >= 0) continue;
                        int lat0 = r.out() % 2 == 0 ? 1 : 0, lat1 = lat0 + 2;
                        double rc = (r.box()[lat0] + r.box()[lat1]) / 2.0, jc = (cs.jointBox()[lat0] + cs.jointBox()[lat1]) / 2.0;
                        verdict.accept("tShiftCentred", Math.abs(rc - jc) <= 0.5);
                    }
            }
        }
        // An L turning left and one turning right need the corner turned differently (its arms face other ways):
        // the same turn for both, of a piece that isn't the same a quarter turn on, has one of them backwards.
        Map<String, JointCases.Case> lefts = new java.util.HashMap<>();
        for (var cs : all) if (cs.name().startsWith("L-left") && !cs.butt()) lefts.put(cs.family() + "|" + cs.name().substring("L-left".length()), cs);
        java.util.Set<String> sameTurn = new java.util.TreeSet<>();
        for (var cs : all) {
            if (!cs.name().startsWith("L-right") || cs.butt()) continue;
            var l = lefts.get(cs.family() + "|" + cs.name().substring("L-right".length()));
            PieceLayout.Grid j = cs.joint(), t1 = j.turned(1);
            if (l == null || !l.jointPath().equals(cs.jointPath()) || (t1.sx() == j.sx() && java.util.Arrays.equals(t1.ids(), j.ids()))) continue;
            if (l.joint().sx() == j.sx() && java.util.Arrays.equals(l.joint().ids(), j.ids())) sameTurn.add(cs.family() + "|L-left/L-right" + cs.name().substring("L-right".length()));
        }
        System.out.println("CityBuilder self-check: L-left and L-right with one joint turn (not gating) (" + sameTurn.size() + "):");
        for (String r : sameTurn) System.out.println("  same turn " + r);
        for (String n : notes) System.out.println("CityBuilder self-check: through arms, " + n);
        System.out.println("CityBuilder self-check: wallCornerTurns review (both runs meet it well, closed sides look like the straight; not gating) (" + review.size() + "):");
        for (String r : review) System.out.println("  review " + r);
        System.out.println("CityBuilder self-check: mirrored through lines whose extents differ (not gating) (" + mirrored.size() + "):");
        for (String m : mirrored) System.out.println("  mirrored " + m);
        if (Boolean.getBoolean("jointReport")) {
            // By case (check + family + level + case), whatever the layout: baselined ones no longer failing are fixed,
            // failing ones not baselined are new.
            java.util.Set<String> was = new java.util.TreeSet<>(), now = new java.util.TreeSet<>(failing.values());
            if (Files.exists(allowFile))
                for (String line : Files.readAllLines(allowFile)) if (line.contains("\t")) was.add(line.split("\t")[1]);
            Map<String, Integer> fixed = new java.util.TreeMap<>(), added = new java.util.TreeMap<>();
            for (String k : was) if (!now.contains(k)) fixed.merge(k.substring(0, k.indexOf(' ')), 1, Integer::sum);
            for (String k : now) if (!was.contains(k)) added.merge(k.substring(0, k.indexOf(' ')), 1, Integer::sum);
            System.out.println("CityBuilder joint report: floor " + PieceLayoutJoints.contactFloor + " fixed " + fixed + " new " + added + " review " + review.size());
            for (String k : was) if (!now.contains(k)) System.out.println("  fixed " + k);
            for (String k : now) if (!was.contains(k)) System.out.println("  new " + k);
            return;
        }
        Path base = Path.of("src/test/resources/no-contact.tsv");
        if (Boolean.getBoolean("writeBaseline")) {
            StringBuilder sb = new StringBuilder();
            noContact.forEach((f, n) -> sb.append(f).append('\t').append(n).append('\n'));
            Files.createDirectories(base.getParent());
            Files.writeString(base, sb.toString());
            StringBuilder al = new StringBuilder();
            failing.forEach((k, readable) -> al.append(k).append('\t').append(readable).append('\n'));
            Files.writeString(allowFile, al.toString());
            return;
        }
        Map<String, Integer> per = new java.util.TreeMap<>();
        for (String r : failing.values()) per.merge(r.substring(0, r.indexOf(' ')), 1, Integer::sum);
        System.out.println("CityBuilder self-check: joint checks, distinct geometries " + seen.size() + " of " + all.size() + "; failing (baselined) per check " + per);
        for (String r : failing.values()) System.out.println("  " + r);
        Map<String, Integer> was = new java.util.HashMap<>();
        if (Files.exists(base))
            for (String line : Files.readAllLines(base)) {
                String[] f = line.split("\t");
                if (f.length == 2) was.put(f[0], Integer.parseInt(f[1]));
            }
        noContact.forEach((f, n) -> {
            if (n > was.getOrDefault(f, 0)) fails.add("noContactDelta " + f + " " + was.getOrDefault(f, 0) + " -> " + n);
        });
        System.out.println("CityBuilder self-check: joint checks failing beyond the baseline (" + fails.size() + "): " + fails);
        check(fails.isEmpty(), "joint checks: " + fails.size() + " failing (listed above)");
        check(passingAllowed.isEmpty(), "baselined joint cases now passing (drop them from joint-baseline.txt): " + passingAllowed);
    }

    /** @return a run's visible end profile's world lateral extent {lo, hi} (its box's lateral origin plus the profile's) */
    static double[] endExtent(JointCases.Run r) {
        int d = r.out(), lat0 = d % 2 == 0 ? 1 : 0;
        PieceLayout.Grid s = r.straight();
        java.util.Set<Long> p = PieceLayout.visible(s.profile((d + 2) % 4, s.inset((d + 2) % 4), 0, false), s);
        if (p.isEmpty()) return new double[]{r.box()[lat0], r.box()[lat0 + 2]};
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (long v : p) {
            int l = (int) (v & 0xFFFF) - 30000;
            lo = Math.min(lo, l);
            hi = Math.max(hi, l);
        }
        return new double[]{r.box()[lat0] + lo, r.box()[lat0] + hi};
    }

    /**
     * @return a run's visible end profile's lateral centre in world cells: its box's lateral origin plus the middle of
     * the profile's lateral extent (the extent's middle, not the mean, so a wall turned round for the other arm, its
     * walkway on the other side, still has the same centre)
     */
    static double endCentre(JointCases.Run r) {
        int d = r.out(), lat0 = d % 2 == 0 ? 1 : 0;
        PieceLayout.Grid s = r.straight();
        java.util.Set<Long> p = PieceLayout.visible(s.profile((d + 2) % 4, s.inset((d + 2) % 4), 0, false), s);
        if (p.isEmpty()) return r.box()[lat0] + (r.box()[lat0 + 2] - r.box()[lat0]) / 2.0;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (long v : p) {
            int l = (int) (v & 0xFFFF) - 30000;
            lo = Math.min(lo, l);
            hi = Math.max(hi, l);
        }
        return r.box()[lat0] + (lo + hi) / 2.0;
    }

    private static void continuity() throws Exception {
        if (!new java.io.File(PackPieces.JAR).isFile()) return;
        // Memoised fits equal fresh ones, and don't depend on where the joint is.
        PieceLayout.Grid tw = PackPieces.grid("medievaloak/walls/tower/tower5.blueprint").turned(1), sgm = PackPieces.grid("medievaloak/walls/segment/segment5.blueprint");
        for (int d = 0; d < 4; d++) {
            PieceLayout.Grid st = sgm.turned(PieceLayout.turns(sgm.sx(), sgm.sz(), d));
            int[] c0 = {0, 0}, c1 = {37, -12};
            int[] jb0 = PieceLayout.centred(c0, tw.sx(), tw.sz()), jb1 = PieceLayout.centred(c1, tw.sx(), tw.sz());
            var cached = PieceLayout.fit(c0, d, jb0, tw, st, 6, 9, 6);
            check(cached.equals(PieceLayoutJoints.fitNow(c0, d, jb0, tw, st, 6, 9, 6)) && cached.equals(PieceLayout.fit(c0, d, jb0, tw, st, 6, 9, 6))
                    && cached.equals(PieceLayoutJoints.fitNow(c1, d, jb1, tw, st, 6, 9, 6)) && cached.equals(PieceLayout.fit(c1, d, jb1, tw, st, 6, 9, 6)), "cached fit = fresh fit, anywhere");
            check(PieceLayoutJoints.faceScore(c1, d, jb1, tw, st, 6, 9) == PieceLayoutJoints.faceScoreNow(c0, d, jb0, tw, st, 6, 9), "cached face score = fresh");
        }
        List<String> ok = new java.util.ArrayList<>(), bad = new java.util.ArrayList<>();
        for (var cs : JointCases.all()) {
            String id = cs.family() + " " + cs.name() + " (" + cs.jointPath().substring(cs.jointPath().lastIndexOf('/') + 1) + ")";
            var rep = JointCases.report(cs);
            // A built-in setting is the hand-checked layout (flush outer edges before the best cross-section match).
            if (!cs.fixed()) check(rep.match() >= rep.best() - 1e-9, "layout as continuous as the pieces allow: " + id + String.format(" %.2f < %.2f", rep.match(), rep.best()));
            for (var r : cs.runs())
                check(Math.abs(JointCases.measure(cs, r) - r.fit().match()) < 1e-9, "fit metric agrees with the placed blocks: " + id + " run " + "ESWN".charAt(r.out()));
            if (rep.match() >= 1 - 1e-9) ok.add(id);
            else bad.add(String.format("%-62s %.2f  %s", id, rep.match(), rep.reason()));
        }
        // The family in Ethan's screenshots: at every corner and T (it has no cross piece) the wall's body (rows
        // 3..6: above the plinth, below the walkway, which its corner piece lacks) continues without a sideways step.
        for (var cs : JointCases.cases("medievaloak", "wall:walls"))
            for (var r : cs.runs())
                if (!cs.name().contains("tower") && (cs.name().startsWith("L-") || cs.name().startsWith("T")))
                    check(JointCases.measure(cs, r, 3, 6) >= 1 - 1e-9, "medievaloak " + cs.name() + " run " + "ESWN".charAt(r.out()) + " body continues: " + JointCases.report(cs).reason());
        // Towers with joints pasted first (creative): a run may fill the ring's air, so it reaches the body.
        List<String> closed = new java.util.ArrayList<>(), still = new java.util.ArrayList<>();
        PieceLayoutJoints.jointFirst = true;
        try {
            for (var cs : JointCases.all()) {
                if (!cs.name().contains("tower")) continue;
                var rep = JointCases.report(cs);
                if (!cs.fixed()) check(rep.match() >= rep.best() - 1e-9, "joint-first layout optimal: " + cs.family() + " " + cs.name());
                boolean gap = false;
                for (var r : cs.runs()) gap |= r.fit().depth() < 0;
                (gap ? still : closed).add(cs.family() + " " + cs.name() + String.format(" %.2f", rep.match()));
            }
        } finally {
            PieceLayoutJoints.jointFirst = false;
        }
        System.out.println("CityBuilder self-check: tower runs reaching the body with joints pasted first (" + closed.size() + "): " + closed);
        System.out.println("CityBuilder self-check: tower runs still stopping at the box (" + still.size() + "): " + still);
        System.out.println("CityBuilder self-check: continuous joints (" + ok.size() + "): " + ok);
        System.out.println("CityBuilder self-check: joints that can't be continuous (" + bad.size() + "):");
        for (String b : bad) System.out.println("  " + b);
    }

    /** Auto joints from the shape alone, edit handles, wall grouping, fitting moves and re-fits, the tools' Clear. */
    private static void editRules() {
        // Closing a ring on its own start: the end snap lands on the first wall's start (in line), the T snap never
        // takes the first wall's end cell, and every corner has exactly two ends, so each gets a joint (4 for a square,
        // 3 for a three-sided loop); Done never trims an end that two walls share.
        int[][] sq = {{0, 0}, {20, 0}, {20, 20}, {0, 20}};
        List<Plan.Line> ring = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) ring.add(new Plan.Line("wall", sq[i][0], sq[i][1], sq[(i + 1) % 4][0], sq[(i + 1) % 4][1], "p", "f", 1, -1, true, false));
        int[] closing = LineSnap.joinEnd(new int[]{0, 20}, ring.get(0).ends(), 0, true, 3);
        check(closing != null && closing[0] == 0 && closing[1] == 0, "chain closes on its own start");
        check(LineSnap.crossing(new int[]{0, 20}, 3, 20, List.<int[][]>of(ring.get(0).ends()), 3) == -1, "no T split at the first wall's end");
        for (int[] c : sq) {
            int ends = 0;
            for (Plan.Line l : ring) for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1]) ends++;
            check(ends == 2 && PlanRoute.split(new java.util.ArrayList<>(ring), c, l -> false) == -1, "ring corner " + c[0] + "," + c[1] + " is a joint of two walls");
            check(PieceLayout.jointRoles(Plan.J_AUTO, 2, false, true).get(0) == PieceSets.Role.TOWER, "a towered ring gets towers at its corners");
        }
        // A T into a long wall with an unrelated free end 8 cells away still T-snaps; the ring's own start closes.
        check(!LineSnap.closes(new int[]{10, 0}, new int[]{18, 0}, new int[]{0, 0}, 16) && LineSnap.closes(new int[]{1, 0}, new int[]{0, 0}, new int[]{0, 0}, 16)
                && LineSnap.closes(new int[]{10, 0}, new int[]{12, 0}, null, 16) && !LineSnap.closes(new int[]{10, 0}, new int[]{13, 0}, null, 16), "a free end hijacks a T only when it is the chain's start or right at the cell");
        // A hovered joint type is a drawing override: the plan's map (what a save writes) keeps the original.
        java.util.Map<Long, Integer> types = new java.util.HashMap<>(java.util.Map.of(Plan.cell(0, 0), Plan.J_TOWER));
        var shown = Plan.withJoint(types, Plan.cell(0, 0), Plan.J_INNER);
        check(shown.get(Plan.cell(0, 0)) == Plan.J_INNER && types.get(Plan.cell(0, 0)) == Plan.J_TOWER && !Plan.withJoint(types, Plan.cell(0, 0), Plan.J_AUTO).containsKey(Plan.cell(0, 0)),
                "joint preview never touches the saved types");
        // A live run passing a perpendicular wall's free end within the radius: the T cell on the run's line beside it,
        // both sides and both directions; an end behind the start, past the cursor or a parallel wall's end is ignored.
        List<int[]> ends = List.of(new int[]{10, 2, 1}, new int[]{30, -1, 1}, new int[]{5, 0, 0});
        int[] ps = LineSnap.passing(new int[]{0, 0}, 0, 20, ends, 3);
        check(ps != null && ps[0] == 10 && ps[1] == 0 && ps[2] == 0, "passing a free end: T cell on the line");
        check(LineSnap.passing(new int[]{0, 0}, 0, 8, ends, 3) == null && LineSnap.passing(new int[]{0, 0}, 2, 20, ends, 3) == null, "no T behind or past the run");
        int[] pw = LineSnap.passing(new int[]{0, 0}, 3, 20, List.of(new int[]{-2, -12, 1}), 3);
        check(pw != null && pw[0] == 0 && pw[1] == -12, "passing an end on the other side heading north");
        // One confirmed Clear leaves no planned segment of the tool; built and sending ones and the other tool stay.
        List<Plan.Line> clearMix = List.of(new Plan.Line("wall", 0, 0, 9, 0, "p", "f", 1, -1, false, false), new Plan.Line("wall", 9, 0, 9, 9, "p", "f", 1, -1, false, false).asBuilt(),
                new Plan.Line("road", 0, 5, 9, 5, "p", "r", 1, -1, false, false), new Plan.Line("wall", 20, 0, 29, 0, "p", "f", 1, -1, false, false));
        List<Plan.Line> left = PlanMove.clearTool(clearMix, "wall", Plan.Line::built);
        check(left.size() == 2 && left.stream().noneMatch(l -> l.tool().equals("wall") && !l.built()), "one Clear removes every planned wall");
        List<Plan.Line> tri = List.of(new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 1, -1, false, false), new Plan.Line("wall", 20, 0, 20, 20, "p", "f", 1, -1, false, false),
                new Plan.Line("wall", 20, 20, 0, 20, "p", "f", 1, -1, false, false), new Plan.Line("wall", 0, 20, 0, 0, "p", "f", 1, -1, false, false));
        check(PlanMove.connected(tri, 0).size() == 4, "a closed loop is one wall");
        // Auto: an L gets the outer corner, the inner one when the walls face out into its bend; T, cross and straight on by count.
        check(PieceLayout.autoRole(2, false, false) == PieceLayout.CORNER && PieceLayout.autoRole(2, false, true) == PieceLayout.INNER, "an L's corner follows the walls' outside");
        check(PieceLayout.jointRoles(Plan.J_AUTO, 2, false, false, true).equals(List.of(PieceSets.Role.INNER, PieceSets.Role.CORNER))
                && PieceLayout.jointRoles(Plan.J_CORNER, 2, false, false, true).get(0) == PieceSets.Role.CORNER
                && PieceLayout.jointRoles(Plan.J_AUTO, 2, false, true, true).get(0) == PieceSets.Role.TOWER, "a chosen type or towers win over the outside");
        check(PieceLayout.autoRole(3, false, true) == PieceLayout.TEE && PieceLayout.autoRole(4, false, false) == PieceLayout.CROSS
                && PieceLayout.autoRole(2, true, true) == PieceLayout.NONE, "T, cross, straight on");
        // A free end's menu: auto / end cap / tower / none, never an L's corners; a tower there is laid out like a joint
        // (its role first, the cap as the stand-in); its type survives pruning while the end exists.
        check(Plan.menuTypes(1, false).equals(List.of(Plan.J_AUTO, Plan.J_CAP, Plan.J_TOWER, Plan.J_NONE)) && !Plan.menuTypes(1, false).contains(Plan.J_CORNER)
                && Plan.menuTypes(2, false).contains(Plan.J_INNER) && !Plan.menuTypes(3, false).contains(Plan.J_CORNER), "menu types by degree");
        check(PieceLayout.jointRoles(Plan.J_TOWER, 1, false, false).equals(List.of(PieceSets.Role.TOWER, PieceSets.Role.END))
                && PieceLayout.jointRoles(Plan.J_AUTO, 1, false, true).equals(List.of(PieceSets.Role.END)) && PieceLayout.jointRoles(Plan.J_NONE, 1, false, false).isEmpty(),
                "free end roles: tower when chosen, else the cap, none removes it");
        java.util.Map<Long, Integer> endTypes = new java.util.HashMap<>(java.util.Map.of(Plan.cell(20, 0), Plan.J_TOWER, Plan.cell(50, 50), Plan.J_CAP));
        PlanMove.pruneJoints(endTypes, List.of(new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 1, -1, false, false)));
        check(endTypes.containsKey(Plan.cell(20, 0)) && !endTypes.containsKey(Plan.cell(50, 50)), "end types kept while the end exists, dropped with it");
        // Stand-ins: an inner corner pick falls back to the corner, a T or cross to a tower, none / straight on = butt.
        check(PieceLayout.jointRoles(Plan.J_INNER, 2, false, false).equals(List.of(PieceSets.Role.INNER, PieceSets.Role.CORNER))
                && PieceLayout.jointRoles(Plan.J_AUTO, 3, false, false).equals(List.of(PieceSets.Role.TEE, PieceSets.Role.TOWER))
                && PieceLayout.jointRoles(Plan.J_AUTO, 2, true, false).isEmpty() && PieceLayout.jointRoles(Plan.J_NONE, 3, false, true).isEmpty()
                && PieceLayout.jointRoles(Plan.J_AUTO, 2, false, true).get(0) == PieceSets.Role.TOWER, "joint role stand-ins");
        // Handles: a node beats a middle handle even when the middle one is nearer; beyond 12 px nothing.
        List<double[]> hs = List.of(new double[]{100, 100, 1}, new double[]{109, 100, 0}, new double[]{140, 100, 0});
        check(LineSnap.pickHandle(hs, 101, 100, 12) == 1 && LineSnap.pickHandle(hs, 70, 100, 12) == -1 && LineSnap.pickHandle(List.of(hs.get(0)), 101, 100, 12) == 0,
                "handle priority");
        // Whole walls: through joints, T's (a branch splits the bar there) and loops; a separate wall stays apart.
        List<Plan.Line> w = new java.util.ArrayList<>();
        int[][][] segs = {{{0, 0}, {10, 0}}, {{10, 0}, {10, 10}}, {{10, 10}, {0, 10}}, {{0, 10}, {0, 0}}, {{10, 0}, {20, 0}}, {{20, 0}, {20, -5}}, {{50, 50}, {60, 50}}};
        for (int[][] sg : segs) w.add(new Plan.Line("wall", sg[0][0], sg[0][1], sg[1][0], sg[1][1], "p", "f", 1, -1, false, false));
        check(PlanMove.connected(w, 2).equals(List.of(0, 1, 2, 3, 4, 5)) && PlanMove.connected(w, 6).equals(List.of(6)), "connected wall: " + PlanMove.connected(w, 2));
        // A run fixed at both ends (towers both sides, 9-long straights, joints taking 4 each): a drag of the far
        // joint snaps only to lengths that keep whole straights; the near wall's free end then re-fits.
        List<Plan.Line> two = List.of(new Plan.Line("wall", 0, 0, 25, 0, "p", "f", 1, -1, false, false), new Plan.Line("wall", 25, 0, 25, 30, "p", "f", 1, -1, false, false),
                new Plan.Line("wall", 0, 0, 0, 20, "p", "f", 1, -1, false, false));
        List<int[]> offs = List.of(new int[]{4, 4}, new int[]{4, 0}, new int[]{4, 0}), lens = List.of(new int[]{9}, new int[]{9}, new int[]{9});
        int[] f = PlanMove.fitMove(two, List.of(new int[]{25, 0}), 2, 0, l -> false, offs, lens, 9);
        check(f != null && LineSnap.exact(PlanMove.cells(PlanMove.move(two, List.of(new int[]{25, 0}), f[0], f[1], l -> false).get(0)), 4, 4, new int[]{9}), "drag snaps to a fitting length " + java.util.Arrays.toString(f));
        check(PlanMove.fitMove(two, List.of(new int[]{25, 0}), 2, 0, l -> false, offs, lens, 0) == null, "no fitting position within reach: none");
        // The screenshot: a tower (reach 5) replaces a corner (4) between fixed joints: no free end, so nothing re-fits
        // (the type change is refused); with a free end, the wall grows to fit.
        var fixed = PlanMove.refitFree(two, List.of(0), List.of(new int[]{5, 5}, new int[]{4, 0}, new int[]{4, 0}), lens, l -> false, 12);
        check(fixed.get(0).equals(two.get(0)), "a run fixed at both ends isn't moved (the change is refused instead)");
        var free = PlanMove.refitFree(List.of(new Plan.Line("wall", 0, 0, 16, 0, "p", "f", 1, -1, false, false)), List.of(0), List.of(new int[]{5, 0}), List.of(new int[]{9}), l -> false, 12);
        check(PlanMove.cells(free.get(0)) == 23 && free.get(0).x0() == 0, "a free end grows to fit: " + free.get(0));
        // The tools' Clear: walls only, not built or sending ones, not roads.
        var mixed = List.of(new Plan.Line("wall", 0, 0, 9, 0, "p", "f", 1, -1, false, false), new Plan.Line("road", 0, 5, 9, 5, "p", "f", 1, -1, false, false),
                new Plan.Line("wall", 0, 9, 9, 9, "p", "f", 1, -1, false, false).asBuilt());
        var kept = PlanMove.clearTool(mixed, "wall", Plan.Line::built);
        check(kept.size() == 2 && kept.get(0).tool().equals("road") && kept.get(1).built(), "clearing walls leaves roads and built walls");
    }

    /**
     * Ethan's "1 blocks left uncovered" at a colonial L: a run between two joints that the straights can't cover
     * exactly closes a 1-2 cell gap by reaching that far into a joint; a joint between lines of different levels takes
     * the widest line's level whichever line is laid out first.
     */
    private static void intersections() {
        // A chain started on a segment's body splits it; ending the chain with nothing drawn merges it back.
        Plan.Line whole = new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 1, -1, false, true);
        List<Plan.Line> sp = new java.util.ArrayList<>(List.of(whole));
        PlanRoute.split(sp, new int[]{8, 0}, l -> false);
        var back = PlanMove.unsplit(sp, new int[]{8, 0});
        check(back.size() == 1 && back.get(0).x0() == 0 && back.get(0).x1() == 20 && back.get(0).gate(), "an unused branch start merges the split back");
        List<Plan.Line> tj = new java.util.ArrayList<>(sp);
        tj.add(new Plan.Line("wall", 8, 0, 8, 9, "p", "f", 1, -1, false, false));
        check(PlanMove.unsplit(tj, new int[]{8, 0}) == tj, "a real joint stays");
        Plan.Line h = new Plan.Line("wall", -10, 0, 10, 0, "p", "f", 1, -1, false, false), run = new Plan.Line("wall", 0, -10, 0, 10, "p", "f", 1, -1, false, true);
        List<Plan.Line> ls = new java.util.ArrayList<>(List.of(h, run));
        var cs = PlanRoute.crossings(ls, run, l -> false);
        check(cs.size() == 1 && cs.get(0)[0] == 0 && cs.get(0)[1] == 0 && cs.get(0)[2] == 0, "a run through a segment crosses it once: " + cs.size());
        var parts = PlanRoute.splitThrough(ls, run, l -> false);
        int atCross = 0;
        for (Plan.Line l : ls) for (int[] e : l.ends()) if (e[0] == 0 && e[1] == 0) atCross++;
        check(ls.size() == 4 && parts.size() == 2 && atCross == 4 && parts.get(0).z0() == -10 && parts.get(1).z1() == 10 && !parts.get(1).gate(),
                "an intersection: both split, four ends at the cross, one gate kept");
        // A built segment stays whole (the crossing is reported, the drop refused as before); an end on it is a T, not a cross.
        List<Plan.Line> lk = new java.util.ArrayList<>(List.of(h, run));
        check(PlanRoute.crossings(lk, run, l -> l == h).get(0)[2] == 1 && PlanRoute.splitThrough(lk, run, l -> l == h).size() == 1 && lk.size() == 2, "a locked segment isn't split");
        Plan.Line toT = new Plan.Line("wall", 0, -10, 0, 0, "p", "f", 1, -1, false, false);
        check(PlanRoute.crossings(List.of(h, toT), toT, l -> false).isEmpty(), "ending on a segment isn't a crossing");
        Plan.Line road = new Plan.Line("road", 0, -10, 0, 10, "p", "f", 1, -1, false, false), par = new Plan.Line("wall", -10, 2, 10, 2, "p", "f", 1, -1, false, false);
        check(PlanRoute.crossings(List.of(h, road), road, l -> false).isEmpty() && PlanRoute.crossings(List.of(h, par), par, l -> false).isEmpty(), "other tools and parallel segments don't cross");
        Plan.Line h2 = new Plan.Line("wall", -10, 6, 10, 6, "p", "f", 1, -1, false, false);
        List<Plan.Line> two = new java.util.ArrayList<>(List.of(h2, h, run));
        var p2 = PlanRoute.splitThrough(two, run, l -> false);
        check(p2.size() == 3 && p2.get(0).z1() == 0 && p2.get(1).z1() == 6 && two.size() == 7, "two crossings in order along the run");
        // Through an existing joint (Ethan's road through the T at (-3502,-4583)): only the run splits; the joint gains arms.
        Plan.Line tw = new Plan.Line("road", -3510, -4583, -3502, -4583, "p", "f", 1, 0, false, false), te = new Plan.Line("road", -3502, -4583, -3463, -4583, "p", "f", 1, 0, false, false),
                ts = new Plan.Line("road", -3502, -4583, -3502, -4560, "p", "f", 1, 0, false, false), thru = new Plan.Line("road", -3502, -4600, -3502, -4570, "p", "f", 1, 0, false, false);
        // A T whose south arm lies along the run: refused (the run would overlap it).
        check(PlanRoute.crossings(List.of(tw, te, ts, thru), thru, l -> false).get(0)[2] == 2, "through a T along its arm: refused");
        // An L (west + east halves of a road meeting, plus nothing on the run's line): the run through it makes a cross.
        Plan.Line run2 = new Plan.Line("road", -3502, -4595, -3502, -4570, "p", "f", 1, 0, false, false);
        List<Plan.Line> t2 = new java.util.ArrayList<>(List.of(tw, te, run2));
        var c2 = PlanRoute.crossings(t2, run2, l -> false);
        var p3 = PlanRoute.splitThrough(t2, run2, l -> false);
        check(c2.size() == 1 && c2.get(0)[2] == 0 && c2.get(0)[3] == 1 && p3.size() == 2 && t2.size() == 4 && PlanRoute.arms(t2, new int[]{-3502, -4583}).size() == 4,
                "through a joint of two segments: the run splits there, four arms (a cross)");
        Plan.Line lw = new Plan.Line("wall", -10, 0, 0, 0, "p", "f", 1, -1, false, false), ln = new Plan.Line("wall", 0, 0, 0, -10, "p", "f", 1, -1, false, false),
                lrun = new Plan.Line("wall", -5, 0, 5, 0, "p", "f", 1, -1, false, false);
        List<Plan.Line> lcase = new java.util.ArrayList<>(List.of(lw, ln, lrun));
        check(PlanRoute.crossings(lcase, lrun, l -> false).get(0)[2] == 2, "through an L along its west arm: refused");
        Plan.Line lrun2 = new Plan.Line("wall", 0, -5, 0, 5, "p", "f", 1, -1, false, false), le = new Plan.Line("wall", 0, 0, 10, 0, "p", "f", 1, -1, false, false);
        List<Plan.Line> lcase2 = new java.util.ArrayList<>(List.of(lw, le, new Plan.Line("wall", 0, 3, 0, 9, "p", "f", 1, -1, false, false)));
        Plan.Line endRun = new Plan.Line("wall", 0, -6, 0, 2, "p", "f", 1, -1, false, false);
        lcase2.add(endRun);
        check(PlanRoute.crossings(lcase2, endRun, l -> false).get(0)[3] == 1, "through a straight joint of two segments (an end on the run): a crossing");
        // A plain end lying across the run (an L forms mid-run): the run splits there, a T.
        List<Plan.Line> pe = new java.util.ArrayList<>(List.of(lw, lrun2));
        PlanRoute.splitThrough(pe, lrun2, l -> false);
        check(pe.size() == 3 && PlanRoute.arms(pe, new int[]{0, 0}).size() == 3, "through a segment's free end: a T");
        // A diagonal segment's end on the run isn't a crossing; a cell where a built joint stands isn't split.
        Plan.Line dg = new Plan.Line("wall", -5, -5, 0, 0, "p", "f", 1, -1, false, false);
        check(PlanRoute.crossings(List.of(dg, lrun), lrun, l -> false).isEmpty(), "a diagonal segment's end isn't crossed");
        List<Plan.Line> fx = new java.util.ArrayList<>(List.of(lw, lrun2));
        check(PlanRoute.splitThrough(fx, lrun2, l -> false, cc -> cc[0] == 0 && cc[1] == 0).size() == 1 && fx.size() == 2, "no split where a built joint stands");
        // Two segments crossing at one cell: one split there, no zero-length half (issue #2).
        List<Plan.Line> dup = new java.util.ArrayList<>(List.of(h, new Plan.Line("wall", -10, 0, 10, 0, "p", "f", 1, -1, false, false), run));
        var pd = PlanRoute.splitThrough(dup, run, l -> false);
        check(pd.size() == 2 && dup.stream().noneMatch(l -> l.x0() == l.x1() && l.z0() == l.z1()), "a duplicate crossing makes no zero-length part");
        // A run not in the list: nothing split, no exception.
        List<Plan.Line> without = new java.util.ArrayList<>(List.of(h));
        check(PlanRoute.splitThrough(without, run, l -> false).size() == 1, "a run missing from the list isn't split");
        // Auto-connect: the grown elbow must leave the second leg pointing at the end.
        int[] el0 = {5, 0}, target = {5, 5};
        check(!LineSnap.connectPassed(el0, el0, target) && !LineSnap.connectPassed(el0, new int[]{5, 2}, target), "a connect leg toward the end is valid");
        check(LineSnap.connectPassed(el0, new int[]{5, 5}, target) && LineSnap.connectPassed(el0, new int[]{7, 0}, target)
                && LineSnap.connectPassed(el0, new int[]{5, 7}, target), "a zero-length or reversed connect leg is refused");
        // A built joint piece there: the drop refuses it (the crossing cell is under a built T piece).
        var builtTee = java.util.Map.of("k", List.of(new Plan.BuiltPiece(-3510, -4583, -3502, -4583, "roads/t.blueprint", 0, -3502, 64, -4583, -3506, -4587, -3498, -4579, "TEE")));
        check(PlanBuilt.builtJointAt(builtTee.values(), c2.get(0)), "through a built joint: refused");
        // A new joint on a built segment's plain end overlaps its frozen end piece by design (exempt); anything else clashes.
        Plan.Line bl = new Plan.Line("road", -20, 0, 0, 0, "p", "f", 1, -1, false, false, false, Plan.FOLLOW, 0, Plan.NO_BASE, true);
        Plan.Line nl = new Plan.Line("road", 0, 0, 0, 12, "p", "f", 1, -1, false, false);
        int[] jbox = {-2, -2, 2, 2}, farBox = {-12, -2, -8, 2};
        var noBuilt = java.util.Map.<String, List<Plan.BuiltPiece>>of();
        var jointAtEnd = java.util.Map.of("k", List.of(new Plan.BuiltPiece(-20, 0, 0, 0, "roads/c.blueprint", 0, 0, 64, 0, -2, -2, 2, 2, "CORNER")));
        var nb = noBuilt.values();
        check(PlanBuilt.builtEndExempt(nl, true, jbox, 5, bl, true, 5, nb), "joint over a built plain end: exempt");
        check(!PlanBuilt.builtEndExempt(nl, true, jbox, 5, bl, true, 5, jointAtEnd.values()), "joint over a built joint piece: clash");
        var caveJoint = java.util.Map.of("k", List.of(new Plan.BuiltPiece(-20, 0, 0, 0, "roads/c.blueprint", 0, 0, 54, 0, -2, -2, 2, 2, "CORNER", 54)));
        check(PlanBuilt.builtEndExempt(nl, true, jbox, 64, bl, true, 64, caveJoint.values()) && !PlanBuilt.builtEndExempt(nl, true, jbox, 54, bl, true, 54, caveJoint.values()),
                "a built joint in a cave below isn't in the way, one at its level is");
        check(!PlanBuilt.builtEndExempt(nl, true, jbox, 5, bl, false, 5, nb), "joint over a built joint piece (frozen piece is one): clash");
        check(!PlanBuilt.builtEndExempt(nl, false, jbox, 5, bl, true, 5, nb), "straight over a built piece: clash");
        check(!PlanBuilt.builtEndExempt(nl, true, farBox, 5, bl, true, 5, nb), "joint mid-segment, off the end cells: clash");
        check(!PlanBuilt.builtEndExempt(nl, true, jbox, 5, nl, true, 5, nb) && !PlanBuilt.builtEndExempt(bl, true, jbox, 5, bl, true, 5, nb),
                "an unbuilt partner is unaffected (no built segment, or the joint's own segment is built)");
        Plan.Line wallNew = new Plan.Line("wall", 0, 0, 0, 12, "p", "f", 1, -1, false, false);
        check(!PlanBuilt.builtEndExempt(wallNew, true, jbox, 5, bl, true, 5, nb), "joint of another tool over a built end: clash");
        Plan.Line elsewhere = new Plan.Line("road", 1, 5, 1, 17, "p", "f", 1, -1, false, false);
        check(!PlanBuilt.builtEndExempt(elsewhere, true, jbox, 5, bl, true, 5, nb), "joint whose segment doesn't end at the built end: clash");
        check(!PlanBuilt.builtEndExempt(nl, true, jbox, 6, bl, true, 5, nb), "joint raised above the built end's deck: clash");
        // A diagonal run crosses nothing (no shared cell on both axes); a road through the cell isn't split by a wall.
        Plan.Line diag = new Plan.Line("wall", -5, -5, 5, 5, "p", "f", 1, -1, false, false);
        check(PlanRoute.crossings(List.of(h, diag), diag, l -> false).isEmpty(), "a diagonal run makes no intersection");
        Plan.Line roadX = new Plan.Line("road", -10, 0, 10, 0, "p", "f", 1, -1, false, false);
        List<Plan.Line> mix = new java.util.ArrayList<>(List.of(roadX, h, run));
        PlanRoute.splitThrough(mix, run, l -> false);
        check(mix.contains(roadX) && mix.size() == 5, "only the crossed segment of the run's tool splits");
        // The gate stays with the half holding the segment's middle.
        Plan.Line gated = new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 1, -1, false, true);
        List<Plan.Line> g1 = new java.util.ArrayList<>(List.of(gated));
        PlanRoute.split(g1, new int[]{4, 0}, l -> false);
        check(!g1.get(0).gate() && g1.get(1).gate(), "a split keeps the gate on the half with the middle");
        // A T turns into a cross: a segment out of the joint's open side gives four arms (the cross piece's menu), along an
        // arm already there is refused; the T itself offers the cross piece as a type.
        Plan.Line w = new Plan.Line("wall", -10, 0, 0, 0, "p", "f", 1, -1, false, false), e = new Plan.Line("wall", 0, 0, 10, 0, "p", "f", 1, -1, false, false),
                s0 = new Plan.Line("wall", 0, 0, 0, 10, "p", "f", 1, -1, false, false);
        List<Plan.Line> tee = new java.util.ArrayList<>(List.of(w, e, s0));
        check(PlanRoute.arms(tee, new int[]{0, 0}).equals(java.util.Set.of(0, 1, 2)) && !PlanRoute.arms(tee, new int[]{0, 0}).contains(3)
                && Plan.menuTypes(3, false).contains(Plan.J_CROSS), "a T: three arms, the north side open, cross offered");
        tee.add(new Plan.Line("wall", 0, 0, 0, -10, "p", "f", 1, -1, false, false));
        check(PlanRoute.arms(tee, new int[]{0, 0}).size() == 4 && Plan.menuTypes(4, false).contains(Plan.J_CROSS)
                && PieceLayout.jointRoles(Plan.J_AUTO, 4, false, false).get(0) == com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CROSS, "drawn out of the open side: a cross, auto picks the cross piece");
        // A branch at a built segment's plain end (its pieces: straights only) is allowed; where a built joint piece
        // stands (a corner covering the cell) it is refused.
        var builtEnd = java.util.Map.of("k", List.of(new Plan.BuiltPiece(0, 0, 20, 0, "walls/long1.blueprint", 0, 5, 64, 1, 0, -1, 17, 1, "STRAIGHT")));
        var builtCorner = java.util.Map.of("k", List.of(new Plan.BuiltPiece(0, 0, 20, 0, "walls/outer_corner1.blueprint", 0, 20, 64, 0, 17, -3, 23, 3, "CORNER")));
        check(!PlanBuilt.builtJointAt(builtEnd.values(), new int[]{20, 0}) && PlanBuilt.builtJointAt(builtCorner.values(), new int[]{20, 0}),
                "branch at a built segment's end: allowed without a built joint piece, refused on one");
    }

    /**
     * Ethan's "variant wall" (colonial walls, variant 2 of 2): its straights are variants (one footprint) but its
     * corners differ in size, so they read as levels; a corner must share the straight's number, not the line's level.
     */
    private static void jointVariants() throws Exception {
        if (!new java.io.File(PackPieces.JAR).isFile()) return;
        var fam = PieceSets.classify(JointCases.packs().get("colonial")).get("wall:walls");
        var st = fam.straights().get(0);
        PieceSets.Piece v2 = st.pick(st.levels() ? 2 : 1, 0);
        PieceSets.Piece outer = fam.of(PieceSets.Role.CORNER).get(0).pickAs(v2, 1, 0), inner = fam.of(PieceSets.Role.INNER).get(0).pickAs(v2, 1, 0);
        check(!st.levels() && v2.number() == 2 && outer.path().equals("walls/outer_corner2.blueprint") && inner.path().equals("walls/inner_corner2.blueprint"),
                "a variant-2 colonial wall takes the variant-2 corners: " + outer.path() + " " + inner.path());
    }

    /**
     * Ethan's level-1 colonial road with wide cobble pieces in it: a straight group without the run's number used to
     * give another number's piece of the same width (its lowest), and fillers came from every number. A run's pieces
     * (main and fillers) and its joint now share the run's number, for every road and wall family at every number.
     */
    private static void runNumbers() throws Exception {
        if (!new java.io.File(PackPieces.JAR).isFile()) return;
        java.util.Set<String> leaked = new java.util.TreeSet<>();
        for (var pk : JointCases.packs().entrySet())
            for (var fam : PieceSets.classify(pk.getValue()).values()) {
                if (fam.straights().isEmpty()) continue;
                PieceSets.Group g0 = fam.straights().get(0);
                for (PieceSets.Piece main : g0.pieces()) {
                    int n = main.number();
                    for (PieceSets.Piece p : PieceSets.runPieces(fam.straights(), n, main.across())) {
                        // Another number only when unnumbered or when the numbers are sizes.
                        boolean sizes = fam.straights().stream().filter(g -> g.pieces().contains(p)).anyMatch(g -> g.pieces().stream().mapToInt(PieceSets.Piece::run).distinct().count() > 1);
                        check(p.number() == n || p.number() == 0 || sizes, "run piece of number " + n + ": " + pk.getKey() + " " + p.path());
                    }
                    // The old pick: each straight group at the line's level.
                    for (PieceSets.Group g : fam.straights())
                        if (g.levels() && g.pick(n, 0).number() != n && g.pick(n, 0).across() == main.across()) leaked.add(pk.getKey() + " " + fam.key() + " L" + n + " " + g.pick(n, 0).path());
                    for (PieceSets.Role r : List.of(PieceSets.Role.CORNER, PieceSets.Role.INNER, PieceSets.Role.TEE, PieceSets.Role.CROSS))
                        for (PieceSets.Group jg : fam.of(r))
                            if (jg.pieces().stream().anyMatch(q -> q.number() == n)) check(jg.pickAs(main, n, 0).number() == n, "joint shares the run's number: " + pk.getKey() + " " + jg.base() + " " + n);
                }
            }
        System.out.println("CityBuilder self-check: straights another number's piece used to fill (" + leaked.size() + "): " + leaked);
        // Colonial roads: the short straight (4x5) runs along x like the long one (8x5), so it is the road's width, not
        // 4 wide; it used to be dropped as "another width" and runs left 1-7 cells open ("Corner · gap 7").
        var road = PieceSets.classify(JointCases.packs().get("colonial")).get("road:infrastructure/roads");
        var lv1 = PieceSets.runPieces(road.straights(), 1, 5);
        check(lv1.stream().mapToInt(PieceSets.Piece::run).distinct().sorted().boxed().toList().equals(List.of(4, 8))
                && lv1.stream().allMatch(p -> p.nativeDir() == 0 && p.number() == 1), "colonial road level 1 tiles with 8 and 4 of its own number: " + lv1);
        // Unnumbered fillers and numbers that are sizes stay: fortress roads' footpath (6) and acacia's straight4 / 8.
        for (String[] t : new String[][]{{"fortress", "road:infrastructure/roads", "26", "longpath"}, {"acacia", "road:infrastructure/roads", "15", "roadsimplestraight"}}) {
            var fam = PieceSets.classify(JointCases.packs().get(t[0])).get(t[1]);
            PieceSets.Piece main = fam.straights().stream().filter(g -> g.base().equals(t[3])).findFirst().orElseThrow().pick(1, 0);
            int[] lens = PieceSets.runPieces(fam.straights(), main.number(), main.across()).stream().mapToInt(PieceSets.Piece::run).distinct().toArray();
            int n = Integer.parseInt(t[2]);
            check(PieceLayout.fill(n, lens).stream().mapToInt(Integer::intValue).sum() == n, t[0] + " roads tile " + n + " cells with " + java.util.Arrays.toString(lens));
        }
    }

    private static void jointGaps() throws Exception {
        check(PieceLayout.jointLevelLine(new int[]{5, 9}, new int[]{1, 3}) == 1 && PieceLayout.jointLevelLine(new int[]{9, 5}, new int[]{3, 1}) == 0
                && PieceLayout.jointLevelLine(new int[]{5, 5}, new int[]{1, 2}) == 1 && PieceLayout.jointLevelLine(new int[]{-1, 5}, new int[]{3, 1}) == -1, "joint level from the widest line, any order; waits while a width loads");
        int[] ov = PieceLayout.overlapFill(17, new int[]{18, 9, 6}, 2);
        check(ov != null && ov[0] == 1 && java.util.Arrays.stream(ov).skip(1).sum() == 18, "17 cells: one piece of 18 reaching 1 into a joint");
        check(PieceLayout.overlapFill(18, new int[]{18}, 2) == null || PieceLayout.overlapFill(18, new int[]{18}, 2)[0] > 0, "exact fills never need it");
        check(PieceLayout.overlapFill(15, new int[]{18}, 2) == null, "no closing beyond two cells");
        if (!new java.io.File(PackPieces.JAR).isFile()) return;
        // Colonial level 1 walls: every run length between two joints is covered exactly or within two cells of reach.
        java.util.Set<Integer> lens = new java.util.TreeSet<>();
        for (String n : List.of("long1", "medium1", "short1")) {
            PieceLayout.Grid g = PackPieces.grid("colonial/walls/" + n + ".blueprint");
            lens.add(Math.max(g.sx(), g.sz()));
        }
        int[] ls = lens.stream().mapToInt(Integer::intValue).toArray();
        List<Integer> open = new java.util.ArrayList<>();
        for (int n = 20; n <= 80; n++) {
            int cov = PieceLayout.fill(n, ls).stream().mapToInt(Integer::intValue).sum();
            if (cov != n && PieceLayout.overlapFill(n, ls, 2) == null) open.add(n);
        }
        check(open.isEmpty(), "colonial L1 walls " + lens + ": runs left open " + open);
    }

    /** Alignment values with an end-piece height (dy) and a deliberate overlap (o): parsed, honoured only from the player, dy in the fit and the levels. */
    private static void overlapAndDy() {
        int o = PieceLayoutAlign.OVERLAP;
        String[][] trips = {{"1,2", "[1, 2]"}, {"1,2,3", "[1, 2, 3, 0]"}, {"1,2,o", "[1, 2, 0, " + o + "]"}, {"-1,0,-3,o", "[-1, 0, -3, " + o + "]"}, {"1,2,w", "[1, 2, 1]"}};
        boolean trip = true;
        for (String[] t : trips) {
            int[] a = PieceLayoutAlign.parseAlign(t[0]);
            trip &= a != null && java.util.Arrays.toString(a).equals(t[1]);
            if (a != null && !PieceLayoutAlign.legacy(a)) trip &= PieceLayoutAlign.alignValue(a[0], a[1], PieceLayoutAlign.dy(a), PieceLayoutAlign.overlap(a)).equals(t[0]);
        }
        check(trip && PieceLayoutAlign.legacy(PieceLayoutAlign.parseAlign("1,2,w")) && !PieceLayoutAlign.legacy(PieceLayoutAlign.parseAlign("1,2,0"))
                && PieceLayoutAlign.parseAlign("1,2,9") == null && PieceLayoutAlign.parseAlign("1,2,o,3") == null && PieceLayoutAlign.parseAlign("1,2,x") == null
                && PieceLayoutAlign.parseAlign("1,2,1,o,o") == null && PieceLayoutAlign.alignValue(1, 2, 0, false).equals("1,2"), "alignment values with dy / overlap round trip (plain s,d without them)");
        check("1,2".equals(PieceSets.alignLookup(java.util.Map.of(), java.util.Map.of(), java.util.Map.of("k", "1,2,o"), "k"))
                && "1,2,o".equals(PieceSets.alignLookup(java.util.Map.of(), java.util.Map.of("k", "1,2,o"), java.util.Map.of(), "k")), "a built-in alignment never carries an overlap; the player's does");
        // A 5x5 joint two blocks high (id 1), a straight whose top layer is another block (id 2): one layer into the joint at its height, its top replaces the joint's.
        int[] jids = new int[5 * 2 * 5], sids = new int[9 * 2 * 3];
        java.util.Arrays.fill(jids, 1);
        for (int y = 0; y < 2; y++) for (int i = 0; i < 27; i++) sids[y * 27 + i] = y == 0 ? 1 : 2;
        PieceLayout.Grid jt = new PieceLayout.Grid(5, 2, 5, jids, 0), st = new PieceLayout.Grid(9, 2, 3, sids, 0);
        int[] c = {0, 0}, jb = PieceLayout.centred(c, 5, 5);
        int hurt = Integer.MIN_VALUE;
        double m0 = 0, m1 = 0;
        for (int sh = -2; sh <= 2; sh++) {
            if (hurt == Integer.MIN_VALUE && PieceLayoutAlign.destructiveAt(c, 0, jb, jt, st, 3, 9, sh, 1) && !PieceLayoutAlign.destructiveAt(c, 0, jb, jt, st, 3, 9, sh, 1, 1)) hurt = sh;
            m0 = Math.max(m0, PieceLayoutAlign.fitAt(c, 0, jb, jt, st, 3, 9, sh, 1).match());
            m1 = Math.max(m1, PieceLayoutAlign.fitAt(c, 0, jb, jt, st, 3, 9, sh, 1, 1).match());
        }
        check(hurt != Integer.MIN_VALUE && m0 > m1 + 1e-9 && PieceLayoutAlign.fitAt(c, 0, jb, jt, st, 3, 9, 0, 1, 1).dy() == 1,
                "dy moves the run's end piece: destructive at the joint's level, not a block up; the cross-sections match less (" + m0 + " vs " + m1 + ")");
        if (hurt != Integer.MIN_VALUE) {
            int rel = PieceLayoutAlign.alignShift(c, 0, jb, 3, hurt);
            var mine = PieceLayoutAlign.fitWith(c, 0, jb, jt, st, 3, 9, 3, new int[]{rel, 1, 0, o}, null);
            var plain = PieceLayoutAlign.fitWith(c, 0, jb, jt, st, 3, 9, 3, new int[]{rel, 1}, null);
            var shipped = PieceLayoutAlign.fitWith(c, 0, jb, jt, st, 3, 9, 3, null, new int[]{rel, 1, 0, o});
            var up = PieceLayoutAlign.fitWith(c, 0, jb, jt, st, 3, 9, 3, new int[]{rel, 1, 1, 0}, null);
            check(mine.overlap() && mine.shift() == hurt && mine.depth() == 1 && !plain.overlap() && !(plain.shift() == hurt && plain.depth() == 1)
                    && !shipped.overlap() && !(shipped.shift() == hurt && shipped.depth() == 1), "a player's overlap marked o is kept; unmarked or built-in it is refused");
            check(!up.overlap() && up.shift() == hurt && up.depth() == 1 && up.dy() == 1, "a raised end piece that breaks nothing is used as set: " + up);
        }
        // Levels: a run end chosen 2 over the joint sets the joint 2 under it, and once raised it doesn't lift it again.
        int[] kinds = {PieceLayoutHeights.FOLLOWS, PieceLayoutHeights.FOLLOWS};
        int jl = PieceLayoutHeights.jointLevel(64, new int[]{70, 66}, kinds, new int[]{2, 0});
        check(jl == 68 && PieceLayoutHeights.jointLevel(64, new int[]{jl + 2, jl}, kinds, new int[]{2, 0}) == jl
                && PieceLayoutHeights.jointLevel(64, new int[]{60, 66}, kinds, new int[]{-3, 0}) == 66, "joint level with a run end's dy: " + jl);
        // The clash exemption is for the exact pair recorded, by identity.
        Object j = new Object(), r = new Object(), other = new Object();
        java.util.List<Object[]> pairs = java.util.List.<Object[]>of(new Object[]{j, r});
        check(PieceLayoutJoints.chosenPair(pairs, j, r) && PieceLayoutJoints.chosenPair(pairs, r, j) && !PieceLayoutJoints.chosenPair(pairs, j, other)
                && !PieceLayoutJoints.chosenPair(pairs, other, r) && !PieceLayoutJoints.chosenPair(pairs, new String("x"), new String("x")), "only the recorded joint / run pair is exempt from the clash");
        // A segment between two joints has one shift: end 1's overlap saved at shift 1 while end 0 set shift 0 is not the one
        // confirmed (nor one a gap moved, nor at another level); only the exact place is exempt.
        int[] b = {20, 0};
        int[] at0 = PieceLayout.boxes(b, 2, 2, List.of(5), 3, 0).get(0), at1 = PieceLayout.boxes(b, 2, 2, List.of(5), 3, 1).get(0), gap = PieceLayout.boxes(b, 2, 3, List.of(5), 3, 1).get(0);
        check(PieceLayoutJoints.chosenHolds(b, 2, 2, 1, 3, at1, 66, 64, 2) && !PieceLayoutJoints.chosenHolds(b, 2, 2, 1, 3, at0, 66, 64, 2)
                && !PieceLayoutJoints.chosenHolds(b, 2, 2, 1, 3, gap, 66, 64, 2) && !PieceLayoutJoints.chosenHolds(b, 2, 2, 1, 3, at1, 65, 64, 2),
                "a chosen overlap holds only at its own shift, contact and level (two-joint segment, the other end's shift)");
    }

    /** Player joint alignments: file round trip, used exactly as set, destructive ones refused, reset back to auto. */
    private static void alignments() throws Exception {
        var m = new java.util.LinkedHashMap<String, String>();
        m.put("wall:walls|CORNER", "corner");
        String key = PieceLayoutAlign.alignKey("walls/tower/tower5.blueprint", 3, "walls/segment/segment5.blueprint", 1, 2);
        m.put(key, "1,2");
        var back = com.volcanicmg.mccitybuilder.planner.PieceSets.loadOverrides(com.volcanicmg.mccitybuilder.planner.PieceSets.writeOverrides(m) + "junk\n");
        check(com.volcanicmg.mccitybuilder.planner.PieceSets.writeOverrides(m).startsWith("#v2\n") && back.equals(m) && java.util.Arrays.equals(PieceLayoutAlign.parseAlign(back.get(key)), new int[]{1, 2}) && PieceLayoutAlign.parseAlign("x,1") == null
                && PieceLayoutAlign.parseAlign("99,1") == null, "alignment overrides round trip");
        check(key.equals(PieceLayoutAlign.alignKey("walls/tower/tower5.blueprint", 0, "walls/segment/segment5.blueprint", 2, 3)), "key relative to the run's direction");
        // Drafts: read before the saved value, never part of what is written; Save skips drafts that would break blocks.
        var saved = new java.util.LinkedHashMap<>(m);
        var drafts = java.util.Map.of(key, "3,1", "align|x|0|y|0", "0,0");
        var builtIn = java.util.Map.of(key, "0,0", "align|b|0|c|0", "2,0");
        check("3,1".equals(com.volcanicmg.mccitybuilder.planner.PieceSets.alignLookup(drafts, saved, builtIn, key))
                && "1,2".equals(com.volcanicmg.mccitybuilder.planner.PieceSets.alignLookup(java.util.Map.of(), saved, builtIn, key)), "a draft wins over the saved alignment");
        check("2,0".equals(com.volcanicmg.mccitybuilder.planner.PieceSets.alignLookup(drafts, saved, builtIn, "align|b|0|c|0")), "built-in alignment under the player's");
        // A joint configuration's setting holds however the shape is turned (the whole shape a quarter turn on: same
        // key, turn + 1, each run's setting following its line); a mirrored shape is another key.
        String[] sp = {"walls/s.blueprint", "walls/s.blueprint"};
        var jk = PieceLayoutAlign.jointKey("walls/c.blueprint", new int[]{2, 1}, sp, new int[]{0, 1}, null);
        java.util.function.Predicate<String> none = k -> false;
        java.util.function.Function<String, String> one = k -> k.equals(jk.key())
                ? Math.floorMod(3 - jk.rot(), 4) + " " + Math.floorMod(2 - jk.rot(), 4) + ":1,0 " + Math.floorMod(1 - jk.rot(), 4) + ":-2,1" : null;
        var f0 = PieceLayoutAlign.jointFix(one, none, "walls/c.blueprint", new int[]{2, 1}, sp, new int[]{0, 1}, null);
        var f1 = PieceLayoutAlign.jointFix(one, none, "walls/c.blueprint", new int[]{3, 2}, sp, new int[]{1, 2}, null);
        check(f0 != null && f0.turn() == 3 && java.util.Arrays.equals(f0.runs()[0], new int[]{1, 0}) && java.util.Arrays.equals(f0.runs()[1], new int[]{-2, 1})
                && f1 != null && f1.turn() == 0 && java.util.Arrays.equals(f1.runs()[0], new int[]{1, 0}) && java.util.Arrays.equals(f1.runs()[1], new int[]{-2, 1})
                && PieceLayoutAlign.jointFix(one, none, "walls/c.blueprint", new int[]{2, 3}, sp, new int[]{0, 1}, null) == null, "joint setting relative to the shape");
        // A player's run alignment under turn 1 keeps turn 1 and drops the setting's runs.
        String mine = PieceLayoutAlign.alignKey("walls/c.blueprint", 1, sp[1], 1, 1);
        var fp = PieceLayoutAlign.jointFix(one, mine::equals, "walls/c.blueprint", new int[]{2, 1}, sp, new int[]{0, 1}, null);
        check(fp != null && fp.turn() == 1 && fp.runs()[0] == null && fp.runs()[1] == null, "player alignments keep their turn over a built-in");
        // A straight that is the same turned 180°: both its turns give one key.
        check(PieceLayoutAlign.jointKey("walls/c.blueprint", new int[]{2, 1}, sp, new int[]{0, 1}, new boolean[]{true, true}).key()
                .equals(PieceLayoutAlign.jointKey("walls/c.blueprint", new int[]{2, 1}, sp, new int[]{2, 3}, new boolean[]{true, true}).key()), "symmetric straights share a key");
        mirrorChecks(jk, sp, none);
        // A file saved before the version line holds world shifts: marked and used as saved; re-saved, the mark stays until the editor writes it.
        var legacy = com.volcanicmg.mccitybuilder.planner.PieceSets.loadOverrides("wall:walls|CORNER\tcorner\n" + key + "\t1,2\n");
        check("1,2,w".equals(legacy.get(key)) && "corner".equals(legacy.get("wall:walls|CORNER")) && java.util.Arrays.equals(PieceLayoutAlign.parseAlign("1,2,w"), new int[]{1, 2, 1})
                && "1,2,w".equals(com.volcanicmg.mccitybuilder.planner.PieceSets.loadOverrides(com.volcanicmg.mccitybuilder.planner.PieceSets.writeOverrides(legacy)).get(key)) && "1,2".equals(back.get(key)), "legacy alignments load as world shifts");
        String file = com.volcanicmg.mccitybuilder.planner.PieceSets.writeOverrides(saved);
        check(!file.contains("3,1") && !file.contains("align|x|0|y|0"), "drafts are never written");
        var ok = com.volcanicmg.mccitybuilder.planner.PieceSets.saveable(java.util.Map.of("a", new int[]{1, 0}, "b", new int[]{0, 2}), java.util.Set.of("b"));
        check(ok.size() == 1 && ok.containsKey("a"), "save skips drafts that would break blocks");
        // Ranked candidates: the automatic pick first, then safe, distinct, best-first.
        {
            int[] ids = new int[5 * 3 * 5], sids = new int[9 * 3 * 3];
            java.util.Arrays.fill(ids, 1);
            java.util.Arrays.fill(sids, 1);
            PieceLayout.Grid jt = new PieceLayout.Grid(5, 3, 5, ids, 0), st = new PieceLayout.Grid(9, 3, 3, sids, 0);
            int[] c0 = {0, 0}, jb0 = PieceLayout.centred(c0, 5, 5);
            var rk = PieceLayoutJoints.ranked(c0, 0, jb0, jt, st, 3, 9, 3, 50);
            boolean sorted = true, safeAll = true, distinct = true;
            for (int i = 0; i < rk.size(); i++) {
                var f = rk.get(i);
                safeAll &= !PieceLayoutAlign.destructiveAt(c0, 0, jb0, jt, st, 3, 9, f.shift(), f.depth());
                for (int j = 0; j < i; j++) distinct &= !(rk.get(j).shift() == f.shift() && rk.get(j).depth() == f.depth());
                if (i > 1) sorted &= rk.get(i - 1).match() >= f.match() - 1e-9;
            }
            var au = PieceLayoutJoints.fitNow(c0, 0, jb0, jt, st, 3, 9, 3);
            boolean autoFirst = PieceLayoutAlign.destructiveAt(c0, 0, jb0, jt, st, 3, 9, au.shift(), au.depth()) || !rk.isEmpty() && rk.get(0).equals(au);
            check(autoFirst && sorted && safeAll && distinct, "ranked candidates: auto first when safe, all safe, distinct, best first (" + rk.size() + ")");
        }
        overlapAndDy();
        if (!new java.io.File(PackPieces.JAR).isFile()) return;
        PieceLayout.Grid tw = PackPieces.grid("medievaloak/walls/tower/tower5.blueprint"), sg0 = PackPieces.grid("medievaloak/walls/segment/segment5.blueprint");
        int d = 0;
        PieceLayout.Grid sg = sg0.turned(PieceLayout.turns(sg0.sx(), sg0.sz(), d));
        int[] c = {0, 0}, jb = PieceLayout.centred(c, tw.sx(), tw.sz());
        var auto = PieceLayoutJoints.fitNow(c, d, jb, tw, sg, 6, 9, 6);
        // A safe and a destructive hand setting.
        int[] safe = null, bad = null;
        for (int dp = 0; dp < 4; dp++)
            for (int sh = -3; sh <= 3; sh++) {
                boolean de = PieceLayoutAlign.destructiveAt(c, d, jb, tw, sg, 6, 9, sh, dp);
                if (!de && safe == null && (sh != auto.shift() || dp != auto.depth())) safe = new int[]{sh, dp};
                if (de && bad == null) bad = new int[]{sh, dp};
            }
        if (safe == null) safe = new int[]{2, -1};
        int[][] set = {{PieceLayoutAlign.alignShift(c, d, jb, 6, safe[0]), safe[1]}};
        PieceLayoutAlign.setAlign((j, s2, dd) -> j == tw && s2 == sg && dd == 0 ? set[0] : null);
        var f = PieceLayout.fit(c, d, jb, tw, sg, 6, 9, 6);
        int si = sg.inset(2), edge = PieceLayout.reach(c, d, jb);
        check(f.shift() == safe[0] && f.depth() == safe[1] && f.off() == (safe[1] < 0 ? edge : edge - safe[1] - si), "override used exactly as set: " + f);
        check(java.util.Arrays.equals(PieceLayoutJoints.attach(c, d, jb, tw, sg, 6, 9, 6), new int[]{f.off(), f.shift()}), "attach follows the override");
        // A legacy world shift lands where the player saw it on the world's joint, whatever frame the joint is laid out in.
        for (int w = 0; w < 4; w++) {
            PieceLayout.Grid twW = tw.turned(w), sgW = sg0.turned(PieceLayout.turns(sg0.sx(), sg0.sz(), w));
            int[] jbW = PieceLayout.centred(c, twW.sx(), twW.sz());
            var seen = PieceLayoutAlign.fitAt(c, w, jbW, twW, sgW, 6, 9, safe[0], safe[1]);
            for (int r = 0; r < 4; r++) {
                int dC = Math.floorMod(w - r, 4);
                var got = PieceLayout.fitBack(c, dC, PieceLayoutAlign.fitWith(c, dC, PieceLayout.rotBox(c, jbW, -r), twW.turned(-r), sgW.turned(-r), 6, 9, 6,
                        PieceLayoutAlign.relAlign(new int[]{safe[0], safe[1], 1}, c, w, jbW, 6), null), 6, 9, r);
                check(got.off() == seen.off() && got.shift() == seen.shift(), "legacy world shift as seen, run " + w + " frame " + r + ": " + got + " vs " + seen);
            }
        }
        set[0] = new int[]{safe[0], safe[1], 1};
        check(PieceLayout.fit(c, d, jb, tw, sg, 6, 9, 6).equals(auto), "a legacy value isn't applied without its world geometry");
        set[0] = new int[]{PieceLayoutAlign.alignShift(c, d, jb, 6, safe[0]), safe[1]};
        if (bad != null) {
            set[0] = new int[]{PieceLayoutAlign.alignShift(c, d, jb, 6, bad[0]), bad[1]};
            check(PieceLayout.fit(c, d, jb, tw, sg, 6, 9, 6).equals(auto), "a destructive override is refused (auto is used)");
        }
        PieceLayoutAlign.setAlign(null);
        check(PieceLayout.fit(c, d, jb, tw, sg, 6, 9, 6).equals(auto), "reset restores auto");
        // A stored shift places the run the same against the joint box however the shape is turned (an uneven box).
        int[] b0 = null, j0 = null;
        for (int dd = 0; dd < 4; dd++) {
            int[] jbd = PieceLayout.centred(c, dd % 2 == 0 ? 6 : 7, dd % 2 == 0 ? 7 : 6);
            int ws = PieceLayoutAlign.worldShift(c, dd, jbd, 4, 1);
            int[] bd = PieceLayout.boxes(c, dd, PieceLayout.reach(c, dd, jbd), List.of(9), 4, ws).get(0);
            check(PieceLayoutAlign.alignShift(c, dd, jbd, 4, ws) == 1, "stored shift round trip");
            if (dd == 0) {
                b0 = bd;
                j0 = jbd;
                continue;
            }
            // b0 turned dd quarter turns inside the joint box's frame ((x, z) -> (H-1-z, x) per turn).
            int x0 = b0[0] - j0[0], z0 = b0[1] - j0[1], x1 = b0[2] - j0[0], z1 = b0[3] - j0[1], w = 6, h = 7;
            for (int t = 0; t < dd; t++) {
                int nx0 = h - 1 - z1, nx1 = h - 1 - z0;
                z0 = x0;
                z1 = x1;
                x0 = nx0;
                x1 = nx1;
                int tmp = w;
                w = h;
                h = tmp;
            }
            check(x0 == bd[0] - jbd[0] && z0 == bd[1] - jbd[1] && x1 == bd[2] - jbd[0] && z1 == bd[3] - jbd[1], "stored shift turns with the shape: " + dd);
        }
    }

    private static void overlays() {
        check(com.volcanicmg.mccitybuilder.planner.Overlays.showCitizen(true, true) && !com.volcanicmg.mccitybuilder.planner.Overlays.showCitizen(false, false)
                && !com.volcanicmg.mccitybuilder.planner.Overlays.showCitizen(true, false), "citizen markers at live entities only (others fall back to a faded last-known spot)");
        check(com.volcanicmg.mccitybuilder.planner.Overlays.staffing(0, 0) == com.volcanicmg.mccitybuilder.planner.Overlays.Staff.NO_JOBS
                && com.volcanicmg.mccitybuilder.planner.Overlays.staffing(0, 2) == com.volcanicmg.mccitybuilder.planner.Overlays.Staff.NONE
                && com.volcanicmg.mccitybuilder.planner.Overlays.staffing(1, 2) == com.volcanicmg.mccitybuilder.planner.Overlays.Staff.UNDER
                && com.volcanicmg.mccitybuilder.planner.Overlays.staffing(2, 2) == com.volcanicmg.mccitybuilder.planner.Overlays.Staff.FULL, "staffing");
        check(com.volcanicmg.mccitybuilder.planner.Overlays.jobColor("com.minecolonies.job.builder") == com.volcanicmg.mccitybuilder.planner.Overlays.jobColor("com.minecolonies.job.builder")
                && com.volcanicmg.mccitybuilder.planner.Overlays.jobColor("") == 0xFFA0A0A0, "job colours stable");
        var w = com.volcanicmg.mccitybuilder.planner.Overlays.waiting(List.of(new com.volcanicmg.mccitybuilder.planner.Overlays.Need("Glass", 4),
                new com.volcanicmg.mccitybuilder.planner.Overlays.Need("Planks", 0), new com.volcanicmg.mccitybuilder.planner.Overlays.Need("Stone", 30),
                new com.volcanicmg.mccitybuilder.planner.Overlays.Need("Torch", 4)), 2);
        check(w.size() == 2 && w.get(0).name().equals("Stone") && w.get(1).name().equals("Glass"), "waiting list: missing only, most first, capped: " + w);
    }

    private static void undoRestore() {
        // Undo keeps what is built / on its way, drops snapshot runs over it, brings taken-down walls back as plans.
        Plan.Line a = new Plan.Line("wall", 0, 0, 10, 0, "p", "f", 1, 0, false, false), b = new Plan.Line("wall", 10, 0, 10, 8, "p", "f", 1, 0, false, false);
        Plan.Line builtB = b.asBuilt(), c = new Plan.Line("wall", 10, 2, 10, 6, "p", "f", 1, 0, false, false);
        Plan.Line gone = new Plan.Line("wall", 0, 5, 0, 9, "p", "f", 1, 0, false, false).asBuilt();
        java.util.Set<Plan.Line> sending = java.util.Set.of(a);
        java.util.function.Predicate<Plan.Line> locked = l -> l.built() || sending.contains(l);
        // Snapshot: a (now sending), c (its cells now under built b), gone (built, taken down since).
        List<Plan.Line> r = PlanMove.restore(List.of(a, c, gone), List.of(a, builtB), locked, l -> l.equals(gone));
        check(r.equals(List.of(a, gone.asPlanned(), builtB)), "undo restore: " + r);
        check(PlanMove.restore(List.of(gone), List.of(), locked, l -> false).equals(List.of(gone)), "built record dropped without a removal: back as built");
        // Touching a built wall at one joint cell is fine; a run along it is not.
        Plan.Line touch = new Plan.Line("wall", 10, 8, 20, 8, "p", "f", 1, 0, false, false);
        check(PlanMove.restore(List.of(touch), List.of(builtB), locked, l -> false).contains(touch), "joint cell shared: kept");
        check(PlanMove.sharedCells(c, builtB) == 5 && PlanMove.sharedCells(touch, builtB) == 1, "shared cells");
    }

    private static void snapshots() {
        // File names: a fixed-length hash, nothing a key could use to leave the folder.
        String n = com.volcanicmg.mccitybuilder.planner.PasteRules.snapshotName("minecraft:overworld|3|../../evil|..\\x|1,2,3|0");
        check(n.matches("[0-9a-f]{40}\\.nbt"), "snapshot file name: " + n);
        check(!n.equals(com.volcanicmg.mccitybuilder.planner.PasteRules.snapshotName("minecraft:overworld|3|p|a|1,2,3|0"))
                && n.equals(com.volcanicmg.mccitybuilder.planner.PasteRules.snapshotName("minecraft:overworld|3|../../evil|..\\x|1,2,3|0")), "snapshot names: stable, per key");
        // Restore: only cells the paste may have changed, never under another live placement, a hut or an entity's support.
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.restore(false, false, false, false), "an ordinary cell comes back");
        check(!com.volcanicmg.mccitybuilder.planner.PasteRules.restore(true, false, false, false) && !com.volcanicmg.mccitybuilder.planner.PasteRules.restore(false, true, false, false)
                && !com.volcanicmg.mccitybuilder.planner.PasteRules.restore(false, false, true, false) && !com.volcanicmg.mccitybuilder.planner.PasteRules.restore(false, false, false, true),
                "placeholder, kept, under another placement or kept now: left alone");
        // Three placements stacked on one cell (terrain T, then A, B, C pasted in turn), once with B pasting a
        // substitution there (it leaves the cell, so its snapshot holds nothing for it): deleted in any order, each step
        // shows the newest still standing that changed the cell (or T), as restore (only with nothing newer having
        // changed the cell) and hand-over (to the oldest newer one that did) do it.
        for (boolean bSubstitutes : new boolean[]{false, true})
            for (int[] order : new int[][]{{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}}) {
                boolean[] changes = {true, !bSubstitutes, true}, live = {true, true, true};
                String[] block = {"A", "B", "C"}, snap = new String[3];
                String world = "T";
                for (int x = 0; x < 3; x++)
                    if (changes[x]) {
                        snap[x] = world;
                        world = block[x];
                    }
                for (int x : order) {
                    if (snap[x] != null) {
                        boolean[] changed = new boolean[3 - x - 1];
                        boolean newerChanged = false;
                        for (int y = x + 1; y < 3; y++) {
                            changed[y - x - 1] = live[y] && snap[y] != null;
                            newerChanged |= changed[y - x - 1];
                        }
                        if (!newerChanged) world = snap[x];
                        else snap[x + 1 + com.volcanicmg.mccitybuilder.planner.PasteRules.handOverTarget(changed)] = snap[x];
                    }
                    live[x] = false;
                    String want = "T";
                    for (int y = 0; y < 3; y++) if (live[y] && changes[y]) want = block[y];
                    check(world.equals(want), "stacked placements" + (bSubstitutes ? " (B substitutes)" : "") + " deleted in order "
                            + java.util.Arrays.toString(order) + ": " + world + " should be " + want);
                }
            }
        List<int[]> live = List.of(new int[]{0, 60, 0, 4, 66, 2}, new int[]{10, 60, 10, 12, 61, 12});
        check(com.volcanicmg.mccitybuilder.planner.PasteRules.inAny(live, 4, 66, 2) && com.volcanicmg.mccitybuilder.planner.PasteRules.inAny(live, 11, 60, 10)
                && !com.volcanicmg.mccitybuilder.planner.PasteRules.inAny(live, 5, 63, 1) && !com.volcanicmg.mccitybuilder.planner.PasteRules.inAny(List.of(), 0, 0, 0),
                "live footprints, inclusive");
    }

    private static void groundOffsets() throws Exception {
        // A joint next to built segments takes their level (built one lower by an older rule), not the highest...
        int F = PieceLayoutHeights.FOLLOWS, FL = PieceLayoutHeights.FLAT, B = PieceLayoutHeights.BUILT;
        check(PieceLayoutHeights.jointLevel(65, new int[]{64, 65, 66}, new int[]{B, F, F}) == 64, "joint at the built neighbour's level");
        check(PieceLayoutHeights.jointLevel(65, new int[]{64, 66}, new int[]{F, F}) == 66, "no built neighbour: the highest");
        // ...unless a flat run (which doesn't move) is higher: then the joint meets it.
        check(PieceLayoutHeights.jointLevel(65, new int[]{64, 67}, new int[]{B, FL}) == 67 && PieceLayoutHeights.jointLevel(65, new int[]{64, 63}, new int[]{B, FL}) == 64,
                "a higher flat run wins over the built level");
        // A smoothed run set down to a built joint follows one block per piece both ways; a follow run isn't smoothed.
        check(java.util.Arrays.equals(PieceLayoutHeights.setSmooth(new int[]{70, 70, 69, 66}, 1, 66), new int[]{67, 66, 67, 66}), "smooth run set down: "
                + java.util.Arrays.toString(PieceLayoutHeights.setSmooth(new int[]{70, 70, 69, 66}, 1, 66)));
        // A built segment's run piece nearest each end feeds the joint there.
        List<int[]> rb = List.of(new int[]{0, 0, 3, 2}, new int[]{4, 0, 7, 2}, new int[]{8, 0, 11, 2});
        check(PieceLayoutHeights.nearest(rb, new int[]{13, 1}) == 2 && PieceLayoutHeights.nearest(rb, new int[]{-2, 1}) == 0 && PieceLayoutHeights.nearest(List.of(), new int[]{0, 0}) == -1,
                "nearest run piece to a segment end");
        int A = PieceLayout.Grid.AIR;
        // A road: substitution layer, then its surface, then a lamp cell: the surface replaces the terrain's top block.
        int[] road = {0, 0, 0, 5, 5, 5, A, 7, A};
        check(PieceLayoutGround.groundVote(3, 3, 1, road, 0, null, true) == 0, "road surface flush: anchor 1 below the default");
        check(PieceLayoutGround.groundVote(3, 3, 1, road, 2, null, true) == 2, "road anchored on its lamp: offset 2");
        check(PieceLayoutGround.groundVote(3, 3, 1, road, 0, 1, true) == 2, "a road's tagged layer is its surface");
        check(PieceLayoutGround.groundVote(3, 2, 1, new int[]{A, 5, A, A, A, A}, 0, null, true) == null, "no full layer: no vote");
        // A wall: four full foundation layers, anchored at its top (py 6): stands on them; anchored low, the default.
        int[] wall = new int[3 * 8];
        java.util.Arrays.fill(wall, A);
        for (int i = 0; i < 12; i++) wall[i] = i % 2;
        for (int y = 4; y < 8; y++) wall[y * 3 + 1] = 5;
        check(PieceLayoutGround.groundVote(3, 8, 1, wall, 6, null, false) == 3, "buried wall: foundation top just under the terrain");
        check(PieceLayoutGround.groundVote(3, 8, 1, wall, 5, null, false) == 1, "two layers deep: the pack's own foundation, default");
        // Groups: road pieces sit by their own vote; walls and slopes move by their group's shift, ties to the smaller.
        Map<String, Integer[]> votes = new java.util.HashMap<>(Map.of(
                "p/walls/long1.blueprint", new Integer[]{1, 5}, "p/walls/corner1.blueprint", new Integer[]{1, 5}, "p/walls/gate1.blueprint", new Integer[]{1, 1},
                "p/walls/slope1.blueprint", new Integer[]{1, null}, "p/walls/long2.blueprint", new Integer[]{1, 2},
                "p/infrastructure/roads/straight1.blueprint", new Integer[]{1, 3}, "p/infrastructure/roads/corner1.blueprint", new Integer[]{1, 2},
                "p/infrastructure/roads/stairs1.blueprint", new Integer[]{1, 9}));
        java.util.Set<String> own = new java.util.HashSet<>();
        for (String k : votes.keySet()) if (PieceLayoutGround.ownGround(k)) own.add(k);
        Map<String, Integer> o = PieceLayoutGround.groundOffsets(votes, own);
        check(o.get("p/walls/gate1.blueprint") == 5 && o.get("p/walls/slope1.blueprint") == 5 && o.get("p/walls/long2.blueprint") == 2, "walls move by their group: " + o);
        check(o.get("p/infrastructure/roads/straight1.blueprint") == 3 && o.get("p/infrastructure/roads/corner1.blueprint") == 2
                && o.get("p/infrastructure/roads/stairs1.blueprint") == 2, "roads by their own vote, stairs by the group (tie: smaller): " + o);
        // The real packs: every flat road piece the line tool lays has its surface just above ground (replacing the
        // terrain's top block); Medieval Oak walls (confirmed right in game) keep Structurize's default.
        int roads = 0;
        for (String full : PackPieces.pieces()) {
            String in = full.substring(full.indexOf('/') + 1);
            PieceLayout.Grid g = PackPieces.grid(full);
            if (full.startsWith("medievaloak/walls/")) check(g.ground() == 6, "medieval oak wall ground: " + full + " " + g.ground());
            if (!PieceLayoutGround.ownGround(in)) continue;
            int area = g.sx() * g.sz(), top = -1;
            for (int y = 0; y < g.sy(); y++) {
                int filled = 0, solid = 0;
                for (int i = y * area; i < (y + 1) * area; i++) {
                    if (g.ids()[i] != PieceLayout.Grid.AIR) filled++;
                    if (g.ids()[i] > 0) solid++;
                }
                if (filled * 20 >= area * 19 && solid * 4 >= area) top = y;
            }
            if (top < 0 || full.startsWith("darkoak/")) continue;
            check(top == g.ground() + 1, "road surface replaces the terrain's top block: " + full + " surface " + top + " ground " + g.ground());
            roads++;
        }
        check(roads > 300, "flat road pieces checked: " + roads);
        check(!PieceLayoutGround.ownGround("infrastructure/roads/nice/nice_bridge_segment.blueprint") && PieceLayoutGround.ownGround("infrastructure/roads/nice/nice_straight.blueprint"),
                "a bridge's deck isn't its road surface");
    }

    private static void hintsAndLang() throws Exception {
        String lang = Files.readString(Path.of("src/main/resources/assets/mccitybuilder/lang/en_us.json"));
        // Every state: 1 to 6 compact rows; no wall-only row for roads, no Fill gaps row without gaps.
        Hints.Ctx road = new Hints.Ctx(false, true), wall = new Hints.Ctx(true, true), noGaps = new Hints.Ctx(true, false);
        for (String id : Hints.SECTIONS.keySet()) {
            for (Hints.Ctx c : List.of(road, wall, noGaps))
                check(!Hints.rows(id, false, c).isEmpty() && Hints.rows(id, false, c).size() <= 6, "compact hints, 1-6 rows: " + id + " " + c);
            check(Hints.rows(id, true, road).stream().noneMatch(Hints.Row::wallOnly), "no wall-only row for roads: " + id);
            check(Hints.rows(id, true, noGaps).stream().noneMatch(Hints.Row::gapsOnly), "no Fill gaps row without gaps: " + id);
        }
        for (String k : Hints.langKeys()) check(lang.contains("\"" + k + "\":"), "lang key: " + k);
        for (String c : HutCatalog.CATEGORIES) check(lang.contains("\"mccitybuilder.category." + c + "\":"), "category lang: " + c);
        java.util.function.Function<String, String> tr = k -> {
            int a = lang.indexOf("\"" + k + "\":");
            if (a < 0) return "J";
            int b = lang.indexOf('"', lang.indexOf(':', a) + 1) + 1;
            return lang.substring(b, lang.indexOf('"', b));
        };
        // Every row, compact and full, inside the panel (6 px a character: wider than the vanilla font's average); the
        // tallest guide shown (state + camera, all rows) fits a 1147x480 GUI under the queue, or degrades to compact.
        for (String id : Hints.SECTIONS.keySet())
            for (boolean all : new boolean[]{false, true}) {
                if (id.equals("view")) continue;
                Hints.Laid l = Hints.layout(id.equals("browse") ? List.of(id, "view") : List.of(id), all, wall, tr, s -> s.length() * 6);
                for (Hints.Item it : l.items())
                    check(it.x() >= 0 && it.x() + it.w() <= Hints.WIDTH - 2 * Hints.PAD, "hint fits: " + id + (all ? " all" : "") + " '" + it.text() + "'");
                // Actions start at one x (the action column) within a section list.
                long cols = l.items().stream().filter(it -> !it.cap() && !it.title() && !Hints.SEPARATORS.contains(it.text())).mapToInt(Hints.Item::x).distinct().count();
                check(cols == 1, "hint actions share one column: " + id);
                int h = Hints.PAD + 20 + l.height() + Hints.PAD;
                // The queue panel takes the top ~110 px of a 480 px GUI.
                if (!all) check(h <= 480 - 8 - 110, "compact guide fits at 1147x480: " + id + " " + h);
            }
        for (String id : Hints.SECTIONS.keySet()) for (Hints.Row r : Hints.SECTIONS.get(id)) check(tr.apply(r.action()).length() <= 20, "short hint: " + r.action());
        lineHelp(lang, tr);
        // Every "mccitybuilder.*" literal in the client code has an English string.
        Pattern lit = Pattern.compile("\"(mccitybuilder\\.[a-z0-9_.]+)\"");
        int n = 0;
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                Matcher m = lit.matcher(Files.readString(f));
                while (m.find()) {
                    String k = m.group(1);
                    if (k.endsWith(".")) continue;
                    check(lang.contains("\"" + k + "\":"), "lang key used in " + f.getFileName() + ": " + k);
                    n++;
                }
            }
        }
        check(n > 20, "lang literals found: " + n);
    }

    /**
     * The snap-endpoint markers' pure parts: the joint a new segment makes at an open end, the verdict colours, the
     * "near" test, the scale with camera height and the badge text cut to its box.
     */
    private static void endMarks() {
        check(com.volcanicmg.mccitybuilder.planner.EndMark.joint(java.util.Set.of(0), 1, false).equals("corner") && com.volcanicmg.mccitybuilder.planner.EndMark.joint(java.util.Set.of(0), 2, false).equals("straight"), "end marker: an L and a straight continuation");
        check(com.volcanicmg.mccitybuilder.planner.EndMark.joint(java.util.Set.of(0, 2), 1, false).equals("tee") && com.volcanicmg.mccitybuilder.planner.EndMark.joint(java.util.Set.of(0, 1, 2), 3, false).equals("cross")
                && com.volcanicmg.mccitybuilder.planner.EndMark.joint(java.util.Set.of(0), 1, true).equals("tower"), "end marker: T, cross and tower");
        check(com.volcanicmg.mccitybuilder.planner.EndMark.verdict(1.0, false) == com.volcanicmg.mccitybuilder.planner.EndMark.Verdict.FITS
                && com.volcanicmg.mccitybuilder.planner.EndMark.verdict(0.75, false) == com.volcanicmg.mccitybuilder.planner.EndMark.Verdict.MINOR
                && com.volcanicmg.mccitybuilder.planner.EndMark.verdict(1.0, true) == com.volcanicmg.mccitybuilder.planner.EndMark.Verdict.PROBLEM
                && com.volcanicmg.mccitybuilder.planner.EndMark.verdict(0.3, false) == com.volcanicmg.mccitybuilder.planner.EndMark.Verdict.PROBLEM, "end marker: verdict colours");
        check(com.volcanicmg.mccitybuilder.planner.EndMark.near(10.5, 4.5, 10, 4, 2, 3) && com.volcanicmg.mccitybuilder.planner.EndMark.near(15.5, 4.5, 10, 4, 2, 3) && !com.volcanicmg.mccitybuilder.planner.EndMark.near(17, 4.5, 10, 4, 2, 3), "end marker: near within 3 capture radii");
        check(com.volcanicmg.mccitybuilder.planner.EndMark.scale(5) == 1 && com.volcanicmg.mccitybuilder.planner.EndMark.scale(100) > 2.5 && com.volcanicmg.mccitybuilder.planner.EndMark.scale(100) <= 3 + 1e-9
                && com.volcanicmg.mccitybuilder.planner.EndMark.scale(40) > com.volcanicmg.mccitybuilder.planner.EndMark.scale(20), "end marker: bigger from higher up, bounded");
        java.util.function.ToIntFunction<String> w6 = t -> t.length() * 6;
        String cut = com.volcanicmg.mccitybuilder.planner.EndMark.fit("No cross piece in this set, a very long reason indeed", 120, w6);
        check(w6.applyAsInt(cut) <= 120 && cut.endsWith("\u2026") && com.volcanicmg.mccitybuilder.planner.EndMark.fit("L \u00b7 fits", 120, w6).equals("L \u00b7 fits"), "end marker: badge text never past its box");
    }

    /**
     * The Materials panel's Have counts three sources, each once (your inventory, the warehouses, the builders), keeps
     * them apart for the hover breakdown, and shortens numbers that don't fit a column.
     */
    private static void materialsSources() {
        Map<String, Integer> you = Map.of("minecraft:oak_planks", 120, "minecraft:stick", 4), wh = Map.of("minecraft:oak_planks", 900, "minecraft:cobblestone", 50),
                bu = Map.of("minecraft:oak_planks", 340, "minecraft:stick", 6);
        var total = com.volcanicmg.mccitybuilder.planner.Materials.total(you, wh, bu);
        check(total.get("minecraft:oak_planks") == 1360 && total.get("minecraft:stick") == 10 && total.get("minecraft:cobblestone") == 50 && total.size() == 3, "materials: Have = inventory + warehouse + builders, each once");
        var h = com.volcanicmg.mccitybuilder.planner.Materials.have("minecraft:oak_planks", you, wh, bu);
        check(h.you() == 120 && h.warehouse() == 900 && h.builders() == 340 && h.total() == 1360, "materials: the three sources stay apart");
        check(com.volcanicmg.mccitybuilder.planner.Materials.breakdown("you %s \u00b7 warehouse %s \u00b7 builders %s", h).equals("you 120 \u00b7 warehouse 900 \u00b7 builders 340"), "materials: breakdown text");
        check(com.volcanicmg.mccitybuilder.planner.Materials.breakdown("you %s \u00b7 warehouse %s", new com.volcanicmg.mccitybuilder.planner.Materials.Have(1200, 3, 0)).equals("you 1,200 \u00b7 warehouse 3"), "materials: breakdown groups digits and takes a two-source format (older server)");
        var pair = com.volcanicmg.mccitybuilder.planner.Materials.pair(wh, bu);
        check(pair.get("minecraft:oak_planks")[0] == 900 && pair.get("minecraft:oak_planks")[1] == 340 && pair.get("minecraft:cobblestone")[1] == 0 && pair.get("minecraft:stick")[0] == 0, "materials: the reply keeps warehouse and builders separate per item");
        check(com.volcanicmg.mccitybuilder.planner.Materials.compact(12345, 0).equals("12k") && com.volcanicmg.mccitybuilder.planner.Materials.compact(1234567, 0).equals("1.2M")
                && com.volcanicmg.mccitybuilder.planner.Materials.compact(1234567, 20).equals("1,234,567") && com.volcanicmg.mccitybuilder.planner.Materials.compact(4321, 0).equals("4.3k"), "materials: long numbers shorten");
    }

    /**
     * Stepping planned segments / pieces with the wheel: a notch has to gather (trackpad fractions add up), one step per
     * 120 ms, a pause or a turn forgets what gathered, steps clamp to 16 blocks, steps within half a second are one undo
     * step; the by-hand piece steps save and load (old plans load unchanged, new rows don't disturb the old reader).
     */
    private static void scrollStep() {
        var w = new com.volcanicmg.mccitybuilder.planner.ScrollStep();
        check(w.feed(0.4, 1000) == 0 && w.feed(0.4, 1010) == 0, "scroll: fractions below a notch don't step");
        check(w.feed(0.4, 1020) == 1, "scroll: fractions add up to a notch (1.2 -> one step)");
        check(w.feed(1, 1050) == 0, "scroll: at most one step per 120 ms");
        check(w.feed(0, 1100) == 0 && w.feed(0, 1150) == 1, "scroll: the rate-limited notch is kept, not lost");
        check(w.feed(-0.6, 1300) == 0 && w.feed(-0.6, 1310) == -1, "scroll: down steps down");
        check(w.feed(0.9, 1500) == 0 && w.feed(0.9, 2500) == 0, "scroll: a pause forgets what gathered");
        check(w.feed(0.8, 3100) == 0 && w.feed(-0.8, 3110) == 0 && w.feed(-0.4, 3120) == -1, "scroll: a turn starts over");
        var g = new com.volcanicmg.mccitybuilder.planner.ScrollStep();
        check(g.newGesture(0), "scroll: the first step is a new gesture");
        g.feed(1, 1000);
        check(!g.newGesture(1300) && g.newGesture(1600), "scroll: steps within half a second are one undo step");
        check(com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(15, 1, 0) == 16 && com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(16, 1, 0) == 16
                && com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(-16, -1, 0) == -16, "scroll: clamped to 16 blocks");
        check(com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(40, 1, 0) == 40 && com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(40, -1, 0) == 39, "scroll: one already outside may only move back");
        // The plan keeps them.
        var l = new Plan.Line("wall", 0, 0, 20, 0, "p", "f", 5, -1, false, false);
        java.util.Map<String, Integer> dy = new java.util.HashMap<>(java.util.Map.of(PlanText.pieceKey(l, 3, 4), 2, "wall@-30,0", -5, "road@3,4", 1));
        String text = PlanText.write(List.of(), List.of(l), java.util.Map.of(), java.util.Map.of(), List.of(), dy);
        check(PlanText.readPieceDy(text).equals(dy), "piece steps round-trip through the plan text");
        check(PlanText.readLines(text).equals(List.of(l)) && PlanText.readPieceDy(PlanText.write(List.of(), List.of(l))).isEmpty(), "old plans load with no piece steps, lines unchanged");
        check(PlanText.readPieceDy("mccitybuilder-plan\t1\nO\tk\tx\t1\t2\nO\tk\t1\t2\t0\nO\tk\t1\t2\t99\nO\tk\t1\t2\t-2147483648\nO\t1\t2\t3\nO\tk\t5\t6\t3\n").equals(java.util.Map.of("k@5,6", 3)),
                "damaged, zero, out-of-range (MIN_VALUE too) and old line-less piece steps are skipped");
        Plan.prunePieceDy(dy, List.of(l));
        check(dy.size() == 1 && dy.containsKey(PlanText.pieceKey(l, 3, 4)), "piece steps whose corner lies in no segment of their tool are dropped (an end dragged away, a removed segment, another tool)");
        // After a complete layout, steps that match no unbuilt piece are stale (a deleted stepped wall's steps must not appear on a new wall there).
        java.util.Map<String, Integer> dy3 = new java.util.HashMap<>(java.util.Map.of("wall@3,4", 2, "wall@9,9", 1));
        check(Plan.retainPieceDy(dy3, java.util.Set.of("wall@3,4")) && dy3.equals(java.util.Map.of("wall@3,4", 2)) && !Plan.retainPieceDy(dy3, java.util.Set.of("wall@3,4")), "stale piece steps are dropped after a complete layout, live ones stay");
        // A split, a join again and a pass across keep them: the key is the tool and the corner, not the segment's own key.
        var left = l.between(0, 0, 10, 0);
        check(PlanText.pieceKey(left, 3, 4).equals(PlanText.pieceKey(l, 3, 4)), "a piece step survives its segment being split (branch start, T, drawing across it) and joined again");
        java.util.Map<String, Integer> dy2 = new java.util.HashMap<>(java.util.Map.of(PlanText.pieceKey(l, 3, 4), 2));
        Plan.prunePieceDy(dy2, List.of(left, l.between(10, 0, 20, 0)));
        check(dy2.size() == 1, "...and the pruning that follows a split keeps it");
        Plan.prunePieceDy(dy2, List.of(l.between(40, 0, 60, 0)));
        check(dy2.isEmpty(), "...but dragging the segment away drops it");
    }

    /**
     * The guide's cursor is one continuous motion: at the start of a step it is where the last step with a cursor left it
     * (no jump between steps), it never moves faster than a few cells per sample, it clicks only where told, and the loop
     * page ends with its click on the open end.
     */
    private static void ponderCursor() {
        for (var t : com.volcanicmg.mccitybuilder.planner.Ponder.TOPICS) {
            int longest = 9, w = 18, h = 11;
            double[] prev = null;
            for (int k = 0; k < t.steps().size(); k++) {
                var st = t.steps().get(k);
                if (st.path.isEmpty()) continue;
                var p0 = com.volcanicmg.mccitybuilder.planner.Ponder.cursorAt(t, k, 0f, longest, w, h);
                var p1 = com.volcanicmg.mccitybuilder.planner.Ponder.cursorAt(t, k, 1f, longest, w, h);
                var last = st.path.get(st.path.size() - 1);
                check(Math.abs(p1.x() - com.volcanicmg.mccitybuilder.planner.Ponder.coord(last.x(), longest, w, h)) < 1e-6
                        && Math.abs(p1.z() - com.volcanicmg.mccitybuilder.planner.Ponder.coord(last.z(), longest, w, h)) < 1e-6, "ponder cursor ends on its last waypoint: " + t.id() + " " + (k + 1));
                if (prev != null) check(Math.hypot(p0.x() - prev[0], p0.z() - prev[1]) < 1e-6, "ponder cursor starts where the last step left it: " + t.id() + " " + (k + 1));
                double lx = p0.x(), lz = p0.z();
                for (int i = 1; i <= 200; i++) {
                    var q = com.volcanicmg.mccitybuilder.planner.Ponder.cursorAt(t, k, i / 200f, longest, w, h);
                    check(Math.hypot(q.x() - lx, q.z() - lz) < 3, "ponder cursor moves smoothly: " + t.id() + " " + (k + 1) + " at " + i);
                    boolean moving = Math.hypot(q.x() - lx, q.z() - lz) > 1e-4, drags = st.path.stream().anyMatch(wp0 -> wp0.kind() == 'p' || wp0.kind() == 'd');
                    check(!moving || drags || !q.down() && q.ripple() < 0, "ponder cursor glides with the button up and no ripple (not a drag): " + t.id() + " " + (k + 1) + " at " + i);
                    lx = q.x();
                    lz = q.z();
                }
                prev = new double[]{p1.x(), p1.z()};
                check(com.volcanicmg.mccitybuilder.planner.Ponder.cursorAt(t, k, 0.97f, longest, w, h).ripple() < 0 || st.path.stream().anyMatch(q -> q.kind() == 'c'), "ponder ripples only on a click: " + t.id() + " " + (k + 1));
            }
        }
        // The loop page: the last step clicks on the open end (W, 0), the one before shows the snap with its label.
        // The Height page's wheel step: the segment steps up by its notches, then one piece by one (they really change height during the step).
        var ht = com.volcanicmg.mccitybuilder.planner.Ponder.TOPICS.stream().filter(q -> q.id().equals("height")).findFirst().orElseThrow();
        var st6 = ht.steps().get(5);
        check(!st6.ticks.isEmpty() && com.volcanicmg.mccitybuilder.planner.Ponder.lift(st6, true, 0f) == 0 && com.volcanicmg.mccitybuilder.planner.Ponder.lift(st6, true, 1f) == 2
                && com.volcanicmg.mccitybuilder.planner.Ponder.lift(st6, false, 0.5f) == 0 && com.volcanicmg.mccitybuilder.planner.Ponder.lift(st6, false, 1f) == 1
                && com.volcanicmg.mccitybuilder.planner.Ponder.lift(st6, true, 0.49f) > 1 && com.volcanicmg.mccitybuilder.planner.Ponder.lift(st6, true, 0.49f) < 2, "height page step 6: the segment steps up 2 notches, then one piece 1");
        check(com.volcanicmg.mccitybuilder.planner.Ponder.ticksDone(st6, true, 1f) == 2 && com.volcanicmg.mccitybuilder.planner.Ponder.ticksDone(st6, false, 0.5f) == 0, "height page step 6: tick counts for the label");
        var c = com.volcanicmg.mccitybuilder.planner.Ponder.TOPICS.stream().filter(q -> q.id().equals("connect")).findFirst().orElseThrow();
        var lastStep = c.steps().get(c.steps().size() - 1);
        check(lastStep.path.size() == 1 && lastStep.path.get(0).kind() == 'c' && lastStep.path.get(0).x().equals("W") && lastStep.path.get(0).z().equals("0"), "loop page ends with the click on the open end");
        check(c.steps().get(2).label != null && com.volcanicmg.mccitybuilder.planner.Ponder.clickAt(c.steps().get(2)) < 0, "loop page shows the snap label before the click");
        check(com.volcanicmg.mccitybuilder.planner.Ponder.clickAt(lastStep) == 0.5f, "a one-click step clicks at half its time");
    }

    /**
     * The road / wall help (Ponder scenes) and coach tips: every string exists; every scene step parses, references
     * real segments (colours, joints), keeps its callouts and cursor on cells, and its caption fits the caption area
     * (3 lines of the viewport, 6 px a character); every tip fits its box.
     */
    private static void lineHelp(String lang, java.util.function.Function<String, String> tr) {
        java.util.function.ToIntFunction<String> w6 = s -> s.length() * 6;
        for (String k : com.volcanicmg.mccitybuilder.planner.LineHelp.langKeys()) check(lang.contains("\"" + k + "\":"), "help lang key: " + k);
        for (String k : com.volcanicmg.mccitybuilder.planner.Ponder.langKeys()) check(lang.contains("\"" + k + "\":"), "ponder lang key: " + k);
        // The viewport at a 1147x480 GUI: the panel is 460 wide, the topics 100.
        int capW = 460 - 14 - 100 - 6 - 4;
        for (var t : com.volcanicmg.mccitybuilder.planner.Ponder.TOPICS) {
            check(!t.steps().isEmpty(), "ponder topic has steps: " + t.id());
            for (var st : t.steps()) {
                List<String> cap = com.volcanicmg.mccitybuilder.planner.LineHelp.wrap(tr.apply(st.caption), capW, w6);
                check(cap.size() <= 3, "ponder caption fits 3 lines: " + st.caption + " " + cap.size());
                List<com.volcanicmg.mccitybuilder.planner.Ponder.Seg> segs = new java.util.ArrayList<>();
                for (String spec : st.lines) segs.add(com.volcanicmg.mccitybuilder.planner.Ponder.seg(spec, 9));
                for (var sg : segs) check(sg.x0() == sg.x1() || sg.z0() == sg.z1(), "ponder segment on an axis: " + st.caption);
                for (int k : st.colours.keySet()) check(k >= 0 && k < segs.size(), "ponder colour names a segment: " + st.caption);
                for (String cell : st.joints.keySet()) {
                    String[] c = cell.split(" ");
                    int x = com.volcanicmg.mccitybuilder.planner.Ponder.coord(c[0], 9), z = com.volcanicmg.mccitybuilder.planner.Ponder.coord(c[1], 9);
                    check(segs.stream().anyMatch(sg -> sg.x0() == x && sg.z0() == z || sg.x1() == x && sg.z1() == z), "ponder joint at a segment end: " + st.caption);
                }
                for (var c : st.callouts) {
                    com.volcanicmg.mccitybuilder.planner.Ponder.coord(c.x(), 9);
                    com.volcanicmg.mccitybuilder.planner.Ponder.coord(c.z(), 9);
                    check(c.y() > 0 && tr.apply(c.text()).length() <= 40, "ponder callout anchored above the ground, short: " + c.text());
                }
                for (var wp : st.path) {
                    com.volcanicmg.mccitybuilder.planner.Ponder.coord(wp.x(), 9, 18, 11);
                    com.volcanicmg.mccitybuilder.planner.Ponder.coord(wp.z(), 9, 18, 11);
                }
                if (st.label != null) check(lang.contains("\"" + st.label + "\":"), "ponder cursor label key: " + st.label);
                // Walls face one way along a chain: at a cell two arms meet (or the two arms of a T / cross in line),
                // one arrives and one leaves with the same flip, or both arrive / leave with opposite flips.
                for (var x : segs)
                    for (var y : segs) {
                        if (x == y || x.ghost() != y.ghost()) continue;
                        for (int[] c : new int[][]{{x.x0(), x.z0()}, {x.x1(), x.z1()}}) {
                            boolean xEnds = c[0] == x.x1() && c[1] == x.z1(), yStarts = c[0] == y.x0() && c[1] == y.z0(), yEnds = c[0] == y.x1() && c[1] == y.z1();
                            if (!yStarts && !yEnds) continue;
                            long arms = segs.stream().filter(q -> q.ghost() == x.ghost() && (q.x0() == c[0] && q.z0() == c[1] || q.x1() == c[0] && q.z1() == c[1])).count();
                            boolean inLine = x.x0() == x.x1() && y.x0() == y.x1() || x.z0() == x.z1() && y.z0() == y.z1();
                            if (arms > 2 && !inLine) continue;
                            check((xEnds != yEnds) == (x.flip() == y.flip()), "ponder walls face one way: " + st.caption + " at " + c[0] + "," + c[1]);
                        }
                    }
            }
        }
        ponderCursor();
        scrollStep();
        materialsSources();
        endMarks();
        check(com.volcanicmg.mccitybuilder.planner.Ponder.coord("2L-1", 9) == 17 && com.volcanicmg.mccitybuilder.planner.Ponder.coord("-L", 9) == -9, "ponder L coordinates");
        for (String[] t : com.volcanicmg.mccitybuilder.planner.LineHelp.TIPS) {
            List<String> ls = com.volcanicmg.mccitybuilder.planner.LineHelp.wrap(tr.apply("mccitybuilder.tip." + t[0]), com.volcanicmg.mccitybuilder.planner.LineHelp.TIP_W - 2 * com.volcanicmg.mccitybuilder.planner.LineHelp.TIP_PAD, w6);
            check(ls.size() <= 6, "coach tip short enough: " + t[0] + " " + ls.size());
        }
    }

    private static boolean near(double[] v, double x, double y, double z) {
        return Math.abs(v[0] - x) < 1e-9 && Math.abs(v[1] - y) < 1e-9 && Math.abs(v[2] - z) < 1e-9;
    }

    private static boolean near(double[] a, double[] b) {
        return near(a, b[0], b[1], b[2]);
    }

    /**
     * The mod's built-in settings (src/main/resources/mccitybuilder/alignments/*.txt) are well-formed, and for a third-party pack with a fixture
     * (src/test/resources/packs) every piece they name exists in it and every role pick names a group of its family. The tuned-joint ratchet file
     * (src/test/resources/joint-tuned.txt, asserted in game by tools/smoke.sh: the third-party blueprints aren't in the test, so the check list
     * can't run here) is well-formed too.
     */
    private static void builtInSettings() throws Exception {
        Map<String, String> fixtureOf = Map.of("Byzantine_for_1.20.txt", "Byzantine_for_1.20.txt", "Nile.txt", "Nile.txt", "Shogun.txt", "Shogun.txt",
                "Sword_and_Kingdom.txt", "sword_and_kingdom.txt", "______-f96960dd.txt", "sword_and_kingdom_zh.txt");
        Pattern piece = Pattern.compile("(?:^|[|:,])([^|:,]*?\\.blueprint)");
        check(PieceSets.fileName("Sword and Kingdom").equals("Sword_and_Kingdom") && PieceSets.fileName("Colonial").equals("Colonial"), "an ASCII-only pack keeps its plain name");
        check(PieceSets.fileName("\u5251\u4e0e\u738b\u56fd\u98ce\u683c").equals("______-f96960dd"), "a non-Latin pack name gets its hash: " + PieceSets.fileName("\u5251\u4e0e\u738b\u56fd\u98ce\u683c"));
        check(!PieceSets.fileName("\u4e00\u4e8c\u4e09\u56db\u4e94\u516d").equals(PieceSets.fileName("\u5251\u4e0e\u738b\u56fd\u98ce\u683c")), "two six-character non-Latin names don't share a file");
        check(PieceSets.builtIn("\u4e00\u4e8c\u4e09\u56db\u4e94\u516d").isEmpty(), "a pack without built-ins has none");
        int files = 0, keys = 0, checked = 0;
        try (var dir = Files.list(Path.of("src/main/resources/mccitybuilder/alignments"))) {
            for (Path f : (Iterable<Path>) dir.sorted()::iterator) {
                String name = f.getFileName().toString();
                check(name.matches("[A-Za-z0-9._-]+\\.txt"), "built-in file name is a sanitised pack name: " + name);
                java.util.Set<String> paths = new java.util.HashSet<>(), groups = new java.util.HashSet<>();
                if (fixtureOf.containsKey(name))
                    for (String line : Files.readAllLines(Path.of("src/test/resources/packs", fixtureOf.get(name)))) {
                        String[] c = line.split("\t");
                        if (c[0].equals("P")) paths.add(c[1]);
                        else if (c[0].equals("C")) groups.add(c[2] + "|" + c[4]);
                    }
                files++;
                for (String line : Files.readAllLines(f)) {
                    String[] kv = line.split("\t");
                    check(kv.length == 2 && !kv[1].isBlank(), name + ": 'key TAB value' lines only: " + line);
                    check(kv[0].matches("(align|joint|tool|piece|back|ground)\\|.*|(road|wall):[^|]+\\|[A-Z]+"), name + ": unknown key kind: " + kv[0]);
                    keys++;
                    if (fixtureOf.containsKey(name)) {
                        if (kv[0].matches("(road|wall):[^|]+\\|[A-Z]+")) check(groups.contains(kv[0].substring(0, kv[0].lastIndexOf('|')) + "|" + kv[1]), name + ": role pick names no group of its family: " + line);
                        else {
                            Matcher m = piece.matcher(kv[0]);
                            while (m.find()) {
                                check(paths.contains(m.group(1)), name + ": names a piece the fixture lacks: " + m.group(1));
                                checked++;
                            }
                        }
                    }
                }
            }
        }
        int rows = 0;
        for (String line : Files.readAllLines(Path.of("src/test/resources/joint-tuned.txt"))) {
            if (line.startsWith("#") || line.isBlank()) continue;
            String[] f = line.split("\t");
            check(f.length == 4 && f[2].matches("\\d+") && f[3].matches("\\d+"), "joint-tuned.txt: pack TAB family TAB level TAB max bad: " + line);
            rows++;
        }
        check(rows > 0, "joint-tuned.txt has rows");
        System.out.println("CityBuilder self-check: built-in settings, " + files + " files, " + keys + " keys, " + checked + " piece paths checked against fixtures; " + rows + " tuned-joint ratchet rows");
    }

    /**
     * Sword and Kingdom's crescent corner (12x12, 3-wide tips west and north) with its 3- and 5-wide roads: it stands with
     * its tips toward the roads (its back, the longer edge, matched more blocks), each road on a tip with its outer edge
     * running on into the outside of the bend, not run into the bend.
     */
    private static void crescentCorner() {
        String[] top = {".........111", ".........111", ".........111", "........1111", "........1111", "........1111", ".......11111", "......11111.", "...11111111.", "1111111111..", "111111111...", "1111111....."};
        int[] ids = new int[2 * 144];
        for (int i = 0; i < 288; i++) ids[i] = top[i % 144 / 12].charAt(i % 12) == '1' ? 1 : 0;
        var corner = new com.volcanicmg.mccitybuilder.planner.PieceLayout.Grid(12, 2, 12, ids, 0);
        for (int wide : new int[]{3, 5}) {
            int[] r = new int[2 * 20 * wide];
            java.util.Arrays.fill(r, 1);
            var road = new com.volcanicmg.mccitybuilder.planner.PieceLayout.Grid(20, 2, wide, r, 0);
            for (int[] outs : new int[][]{{2, 3}, {2, 1}, {0, 1}, {0, 3}}) {
                int t = com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.shapeTurn(corner, List.of(outs[0], outs[1]));
                check(t >= 0 && com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.cornerSides(corner.turned(t)) == (1 << outs[0] | 1 << outs[1]), "crescent: turned with its tips toward the roads");
                var g = corner.turned(t);
                int[] c = {0, 0}, jb = com.volcanicmg.mccitybuilder.planner.PieceLayout.centred(c, 12, 12);
                for (int o : outs) {
                    var f = com.volcanicmg.mccitybuilder.planner.PieceLayout.fit(c, o, jb, g, road.turned(o), wide, 20, Math.max(3, wide));
                    int[] b = com.volcanicmg.mccitybuilder.planner.PieceLayout.boxes(c, o, f.off(), List.of(20), wide, f.shift()).get(0);
                    int lat = o % 2 == 0 ? 1 : 0, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
                    for (int i = 0; i < 12; i++) {
                        int x = o == 0 ? 11 : o == 2 ? 0 : i, z = o == 1 ? 11 : o == 3 ? 0 : i;
                        if (g.id(x, 0, z) <= 0) continue;
                        lo = Math.min(lo, jb[lat] + i);
                        hi = Math.max(hi, jb[lat] + i);
                    }
                    boolean beside = b[2] < jb[0] || b[0] > jb[2] || b[3] < jb[1] || b[1] > jb[3];
                    // Outside of the bend: away from the other arm.
                    int other = o == outs[0] ? outs[1] : outs[0];
                    check(f.depth() == 0 && beside && (other < 2 ? b[lat] == lo : b[lat + 2] == hi), "crescent: a " + wide + "-wide road flush with the outside of the tip toward " + o + " (" + java.util.Arrays.toString(b) + ", tip " + lo + ".." + hi + ")");
                    check(com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign.fitAt(c, o, jb, g, road.turned(o), wide, 20, f.shift(), 0).match() > 0.9, "crescent: placed there by hand it touches as well");
                    check(com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign.fitAt(c, o, com.volcanicmg.mccitybuilder.planner.PieceLayout.centred(c, 12, 12), corner.turned(t + 2), road.turned(o), wide, 20, f.shift(), 0).match() < 0.9, "crescent: its back is no tip");
                }
            }
        }
    }

    /** The joint editor's mouse: a dragged piece follows the ground cell under the cursor, the line of sight finds the block it meets. */
    private static void jointDrag() {
        int[] at = {2, 1, 0}, c = {0, 0};
        for (int o = 0; o < 4; o++) {
            // Its box really moves by the drag (depth 1 less = one block farther out).
            int[] to = com.volcanicmg.mccitybuilder.planner.JointHelp.slid(o, at, o == 0 ? 1 : o == 2 ? -1 : 3, o == 1 ? 1 : o == 3 ? -1 : 3);
            int[] a = com.volcanicmg.mccitybuilder.planner.PieceLayout.boxes(c, o, 9 - at[1], List.of(8), 5, at[0]).get(0), b = com.volcanicmg.mccitybuilder.planner.PieceLayout.boxes(c, o, 9 - to[1], List.of(8), 5, to[0]).get(0);
            check(b[0] - a[0] == (o == 0 ? 1 : o == 2 ? -1 : 3) && b[1] - a[1] == (o == 1 ? 1 : o == 3 ? -1 : 3), "joint drag: a run toward " + o + " follows the cursor (" + (b[0] - a[0]) + "," + (b[1] - a[1]) + ")");
        }
        int[] far = com.volcanicmg.mccitybuilder.planner.JointHelp.bounded(com.volcanicmg.mccitybuilder.planner.JointHelp.slid(0, at, 90, -90));
        check(far[0] == -16 && far[1] == -1, "joint drag: kept within what is stored");
        int[] ids = new int[27];
        ids[(0 * 3 + 1) * 3 + 2] = 5;
        ids[(2 * 3 + 0) * 3 + 0] = 5;
        var g = new com.volcanicmg.mccitybuilder.planner.PieceLayout.Grid(3, 3, 3, ids, 0);
        double t = com.volcanicmg.mccitybuilder.planner.JointHelp.hit(g, 2.5, 10, 1.5, 0, -20, 0);
        check(Math.abs(t - 0.45) < 1e-6, "joint pick: straight down onto a block's top (" + t + ")");
        check(com.volcanicmg.mccitybuilder.planner.JointHelp.hit(g, 1.5, 10, 1.5, 0, -20, 0) == -1 && com.volcanicmg.mccitybuilder.planner.JointHelp.hit(g, 9, 10, 9, 0, -20, 0) == -1, "joint pick: through the gaps and beside the piece");
        double sl = com.volcanicmg.mccitybuilder.planner.JointHelp.hit(g, -3, 5.5, 0.5, 6, -6, 0);
        check(sl > 0 && Math.abs(-3 + 6 * sl - 0) < 1e-6, "joint pick: aslant onto the nearest block (" + sl + ")");
    }

    /** @return an x-run box sx long, sz wide, 6 high: floor (optional), side walls, a 2-high way through, roof (optional) */
    private static com.volcanicmg.mccitybuilder.planner.PieceLayout.Grid bore(int sx, int sz, boolean floor, boolean roof) {
        int[] ids = new int[sx * 6 * sz];
        for (int y = 0; y < 6; y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++)
                    ids[(y * sz + z) * sx + x] = y == 0 ? floor ? 1 : 0 : y == 5 && roof || z == 0 || z == sz - 1 ? 1 : com.volcanicmg.mccitybuilder.planner.PieceLayout.Grid.AIR;
        return new com.volcanicmg.mccitybuilder.planner.PieceLayout.Grid(sx, 6, sz, ids, 0);
    }

    /**
     * Which way a set's straights run (issue #4): Byzantine's avenue tunnel (12x14 and 6x14, both along x) is read from
     * its way through, not its longer side; the arch under a bridge (no floor) and an open road aren't tunnels; the player's
     * direction beats everything and turns end pieces of the road's width along.
     */
    private static void runDirections() {
        // Pieces a pack drew the other way round: only those marked turn, their run and width stay; Byzantine's file reads.
        List<PieceSets.Piece> pal = List.of(new PieceSets.Piece("walls/palisades/long.blueprint", "long", 0, 25, 6, 5), new PieceSets.Piece("walls/palisades/other.blueprint", "other", 0, 8, 6, 5));
        Map<String, String> byz = PieceSets.builtIn("Byzantine_for_1.20");
        for (var g : PieceSets.classify(pal, Map.of(), byz).get("wall:walls/palisades").straights())
            for (var p : g.pieces()) check(p.nativeDir() == (p.base().equals("long") ? 2 : 0) && p.run() == p.sx() && p.across() == 5, "a piece drawn the other way round: " + p);
        check(PieceSets.builtIn("Shogun").containsKey(PieceSets.BACK + "walls/palisades/long.blueprint"), "Shogun's palisades are Byzantine's");
        // A run moved deeper than the joint is thick (dragged through it) is scored like any other, on every side.
        var cube = new PieceLayout.Grid(3, 2, 3, new int[]{1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1}, 0);
        PieceLayoutAlign.setAlign((j, st, d) -> new int[]{0, 32});
        try {
            for (int d = 0; d < 4; d++) check(PieceLayoutJoints.faceScoreNow(new int[]{0, 0}, d, PieceLayout.centred(new int[]{0, 0}, 3, 3), cube, cube, 3, 3) == 0, "a run past the joint meets nothing: " + d);
        } finally {
            PieceLayoutAlign.setAlign(null);
        }
        check(PieceLayoutHeights.builtLevel(59, 5, 64) == 64 && PieceLayoutHeights.builtLevel(64, 5, 64) == 64 && PieceLayoutHeights.builtLevel(67, -3, 64) == 64
                && PieceLayoutHeights.builtLevel(66, 5, 64) == 66, "a joint built before its height was corrected keeps its arm's level");
        check(byz.keySet().stream().filter(k -> k.startsWith(PieceSets.BACK)).count() == 5 && Integer.parseInt(byz.get(PieceSets.GROUND + "walls/palisades/tower.blueprint")) == -3, "Byzantine's built-in settings");
        int tx = PieceSets.TUNNEL_X, tz = PieceSets.TUNNEL_Z, both = tx | tz;
        var t = bore(12, 14, true, true);
        check((PieceSets.shape(t, true) & both) == tx && (PieceSets.shape(t.turned(1), true) & both) == tz, "a tunnel runs along its way through");
        check((Math.max(0, PieceSets.shape(bore(12, 14, false, true), true)) & both) == 0 && (Math.max(0, PieceSets.shape(bore(12, 14, true, false), true)) & both) == 0
                && (Math.max(0, PieceSets.shape(t, false)) & both) == 0, "a bridge's arch, an open road and a wall are no tunnels");
        String f = "infrastructure/tunnel/avenue/", fam = "road:infrastructure/tunnel/avenue";
        List<PieceSets.Piece> ps = List.of(new PieceSets.Piece(f + "straight.blueprint", "straight", 0, 12, 7, 14), new PieceSets.Piece(f + "short.blueprint", "short", 0, 6, 7, 14),
                new PieceSets.Piece(f + "end.blueprint", "end", 0, 4, 7, 14));
        Map<String, String> road = Map.of("tool|infrastructure/tunnel/avenue", "road"), toZ = new java.util.HashMap<>(road), toX = new java.util.HashMap<>(road);
        toZ.put(fam + PieceSets.RUN, "z");
        toX.put(fam + PieceSets.RUN, "x");
        Map<String, Integer> shapes = Map.of(f + "straight.blueprint", 10 | tx, f + "short.blueprint", 10 | tx);
        java.util.function.BiFunction<Map<String, Integer>, Map<String, String>, String> dirs = (sh, ov) -> {
            StringBuilder sb = new StringBuilder();
            var fm = PieceSets.classify(ps, sh, ov).get(fam);
            for (var r : List.of(PieceSets.Role.STRAIGHT, PieceSets.Role.END)) for (var g : fm.of(r)) for (var p : g.pieces()) sb.append(p.run()).append('x').append(p.across()).append(' ');
            return sb.toString();
        };
        check(dirs.apply(shapes, road).equals("6x14 12x14 4x14 ") || dirs.apply(shapes, road).equals("12x14 6x14 4x14 "), "tunnel straights and end run along x: " + dirs.apply(shapes, road));
        check(dirs.apply(Map.of(), road).contains("14x12") && dirs.apply(Map.of(), toX).equals(dirs.apply(shapes, road)), "without the shape: the longer side, unless the player turns it");
        check(dirs.apply(shapes, toZ).contains("14x12") && dirs.apply(shapes, toZ).contains("14x6"), "the player's direction beats detection: " + dirs.apply(shapes, toZ));
        check(PieceSets.readOverrides(PieceSets.writeOverrides(toX)).equals(toX), "the direction survives the piece set file");
        // Only square straights: the sizes say nothing, the way through and the player still decide.
        List<PieceSets.Piece> sq = List.of(new PieceSets.Piece(f + "straight.blueprint", "straight", 0, 7, 7, 7));
        java.util.function.BiFunction<Integer, Map<String, String>, Integer> dir = (sh, ov) -> PieceSets.classify(sq, Map.of(f + "straight.blueprint", sh), ov).get(fam).straights().get(0).first().nativeDir();
        check(dir.apply(10 | tz, road) == 1 && dir.apply(10 | tx, road) == 0 && dir.apply(10 | tx, toZ) == 1 && dir.apply(10, toZ) == 1, "square straights turn too");
        // One straight that is no tunnel: the set keeps the size rules.
        check(dirs.apply(Map.of(f + "straight.blueprint", 10 | tx, f + "short.blueprint", 10), road).equals(dirs.apply(Map.of(), road)), "a mixed set isn't turned");
        // The set's folder splits by style / merges back: its own settings follow the pieces to the new keys.
        String plain = f + "cobble_straight.blueprint", fancy = f + "fancy_straight.blueprint";
        List<PieceSets.Piece> two = List.of(new PieceSets.Piece(plain, "cobble_straight", 0, 12, 7, 14), new PieceSets.Piece(fancy, "fancy_straight", 0, 12, 7, 14));
        Map<String, String> one = new java.util.HashMap<>(road);
        one.put("piece|" + fancy, "excluded");
        one.put(fam + PieceSets.RUN, "x");
        one.put(fam + "|CORNER", "-");
        one.put(fam + "|STRAIGHT", "cobble_straight");
        var whole = PieceSets.classify(two, Map.of(), one);
        var split = PieceSets.classify(two, Map.of(), road);
        check(whole.keySet().equals(java.util.Set.of(fam)) && split.keySet().equals(java.util.Set.of(fam + "/cobble", fam + "/fancy")), "a folder of two styles splits: " + split.keySet());
        Map<String, String> moved = new java.util.HashMap<>();
        for (String k : List.of(PieceSets.RUN, "|CORNER", "|STRAIGHT")) moved.put(fam + k, null);
        moved.put(fam + "/cobble" + PieceSets.RUN, "x");
        moved.put(fam + "/cobble|CORNER", "-");
        moved.put(fam + "/cobble|STRAIGHT", "cobble_straight");
        check(PieceSets.carried(whole, split, one).equals(moved), "a renamed set keeps its direction and role picks: " + PieceSets.carried(whole, split, one));
        Map<String, String> back = Map.of(fam + "/cobble" + PieceSets.RUN, "x", fam + "/fancy" + PieceSets.RUN, "z");
        check("x".equals(PieceSets.carried(split, whole, back).get(fam + PieceSets.RUN)), "and back under the folder's name, from the style it is made of");
        Map<String, PieceSets.Family> wall = PieceSets.classify(two, Map.of(), Map.of("tool|infrastructure/tunnel/avenue", "wall", "piece|" + fancy, "excluded"));
        check("x".equals(PieceSets.carried(whole, wall, one).get("wall:infrastructure/tunnel/avenue" + PieceSets.RUN)), "another tool keeps the direction");
        // Only the fancy pieces left: they take over the folder's name, with their own direction instead of the plain set's.
        String plain2 = f + "straight.blueprint";
        List<PieceSets.Piece> mix = List.of(new PieceSets.Piece(plain2, "straight", 0, 12, 7, 14), new PieceSets.Piece(fancy, "fancy_straight", 0, 12, 7, 14));
        Map<String, String> sole = new java.util.HashMap<>(road), dirs2 = Map.of(fam + PieceSets.RUN, "x", fam + "|CORNER", "-", fam + "/fancy" + PieceSets.RUN, "z");
        sole.put("piece|" + plain2, "excluded");
        var both2 = PieceSets.classify(mix, Map.of(), road);
        var sole2 = PieceSets.classify(mix, Map.of(), sole);
        Map<String, String> want = new java.util.HashMap<>();
        want.put(fam + PieceSets.RUN, "z");
        want.put(fam + "|CORNER", null);
        want.put(fam + "/fancy" + PieceSets.RUN, null);
        check(both2.keySet().equals(java.util.Set.of(fam, fam + "/fancy")) && sole2.keySet().equals(java.util.Set.of(fam)), "the fancy set takes the folder's name");
        check(PieceSets.carried(both2, sole2, dirs2).equals(want), "and brings its own direction: " + PieceSets.carried(both2, sole2, dirs2));
        // The same there and back over two clicks: the plain set finds its own direction and picks again.
        Map<String, Map<String, String>> kept = new java.util.HashMap<>();
        Map<String, String> live = new java.util.HashMap<>(dirs2);
        java.util.function.Consumer<Map<String, String>> put = m -> m.forEach((k, v) -> {
            if (v == null) live.remove(k);
            else live.put(k, v);
        });
        put.accept(PieceSets.carried(both2, sole2, Map.copyOf(live), Map.copyOf(live), kept));
        check(live.equals(Map.of(fam + PieceSets.RUN, "z")), "taken over: " + live);
        put.accept(PieceSets.carried(sole2, both2, Map.copyOf(live), Map.copyOf(live), kept));
        check(live.equals(dirs2), "a set taken apart and put back has its settings: " + live);
        want.clear();
        want.put(fam + "/fancy" + PieceSets.RUN, "z");
        want.put(fam + PieceSets.RUN, null);
        check(PieceSets.carried(sole2, both2, Map.of(fam + PieceSets.RUN, "z")).equals(want), "and takes it along again when the plain pieces return");
        check(!PieceSets.carried(whole, split, Map.of(fam + PieceSets.RUN, "x", fam + "/cobble" + PieceSets.RUN, "z")).containsKey(fam + "/cobble" + PieceSets.RUN), "a set that comes back finds its own direction");
        // Roads by lane count: the 5-lane one takes the folder's name once the 7-lane straight is out, though both had the curve.
        List<PieceSets.Piece> lanes = List.of(new PieceSets.Piece(f + "7-lane road.blueprint", "7-lane road", 0, 14, 2, 7), new PieceSets.Piece(f + "5-lane road.blueprint", "5-lane road", 0, 10, 2, 5),
                new PieceSets.Piece(f + "3-lane road.blueprint", "3-lane road", 0, 8, 2, 3), new PieceSets.Piece(f + "5-lane curve.blueprint", "5-lane curve", 0, 9, 2, 9));
        Map<String, String> no7 = new java.util.HashMap<>(road);
        no7.put("piece|" + f + "7-lane road.blueprint", "excluded");
        var l7 = PieceSets.classify(lanes, Map.of(), road);
        var l5 = PieceSets.classify(lanes, Map.of(), no7);
        check(l7.containsKey(fam + "/5-lane") && l5.containsKey(fam) && !l5.containsKey(fam + "/5-lane"), "lane roads: " + l7.keySet() + " " + l5.keySet());
        check("z".equals(PieceSets.carried(l7, l5, Map.of(fam + PieceSets.RUN, "x", fam + "/5-lane" + PieceSets.RUN, "z")).get(fam + PieceSets.RUN)), "a shared curve doesn't make two roads one");
        check(PieceLayoutHeights.sunk(new int[]{-2, -3}) == -2 && PieceLayoutHeights.sunk(new int[]{-2, 1}) == 0 && PieceLayoutHeights.sunk(new int[]{2}) == 0 && PieceLayoutHeights.sunk(new int[0]) == 0,
                "a joint sinks with its roads");
        check(PieceSets.carried(whole, Map.of(), one).isEmpty() && PieceSets.carried(whole, whole, one).isEmpty(), "no new set: the settings stay");
        check(PieceSets.shapeRole(10 | tx) == PieceSets.Role.STRAIGHT && PieceSets.shapeRole(tx) == null && "SN".equals(PieceSets.sidesName(10 | tx)), "the mark never changes a role");
    }

    /** Piece sets of packs outside MineColonies' folder / name conventions: folders, keywords, shapes; bundled packs unchanged. */
    private static void pieceSetDetection() {
        // Folders: synonyms under infrastructure/, wall words anywhere; non-pieces out; MineColonies' folders as before.
        String[][] tools = {{"infrastructure/road/straight.blueprint", "road"}, {"infrastructure/avenue_early/turn.blueprint", "road"},
                {"infrastructure/avenueodd/short.blueprint", "road"}, {"infrastructure/boulevard/end.blueprint", "road"},
                {"infrastructure/道路/x.blueprint", "road"}, {"infrastructure/retainingwall/wall/long/x.blueprint", "wall"},
                {"fortifications/x.blueprint", "wall"}, {"decorations/wall/x.blueprint", "wall"}, {"infrastructure/hangarbay/wall/x.blueprint", null},
                {"infrastructure/bridge/road/x.blueprint", null}, {"infrastructure/road/Streetlight【1】.blueprint", null},
                {"infrastructure/road/Aqueduct【1】.blueprint", null}, {"decorations/harbor/paths/x.blueprint", null},
                {"infrastructure/roads/fancy/fancylamppost.blueprint", "road"}};
        for (String[] t : tools) check(java.util.Objects.equals(PieceSets.tool(t[0]), t[1]), "tool of " + t[0] + ": " + PieceSets.tool(t[0]));
        String[][] roles = {{"crossthree", "TEE"}, {"crossthreedio", "TEE"}, {"crossfour", "CROSS"}, {"turn", "CORNER"}, {"bend_short", "CORNER"},
                {"turnwide", "CORNER"}, {"diag_short", "OTHER"}, {"offset", "OTHER"}, {"shim", "OTHER"}, {"ess_rfour", "OTHER"}, {"straightoneup", "SLOPE"},
                {"halfincline", "SLOPE"}, {"upone", "SLOPE"}, {"endwalker", "END"}, {"cornerin", "INNER"}, {"insideturn", "INNER"}, {"outsideturn", "CORNER"},
                {"3-lane road【long】", "STRAIGHT"}, {"3-lane road【short】", "STRAIGHT"}, {"3-lane road【curve】", "CORNER"},
                {"3-lane road【↑↑】", "SLOPE"}, {"3 or 5-lane wide intersection【1】", "CROSS"}, {"5-lane road【grade separation】", "OTHER"},
                {"city wall[━]", "STRAIGHT"}, {"city wall[━━━]", "STRAIGHT"}, {"city wall[▲]", "SLOPE"}, {"城墙[▲▲]", "SLOPE"}, {"brickwallincrease", "SLOPE"}, {"walladapter", "OTHER"}, {"city wall[╲]", "OTHER"}, {"city wall[gate]", "GATE"},
                {"city wall[■]", "OTHER"}, {"Cliff spiral staircase【Bottom】", "SLOPE"}, {"guardtower3", "TOWER"}, {"rampart", "OTHER"}, {"quartercline", "SLOPE"}, {"decline_long", "SLOPE"},
                {"recline_bench", "OTHER"}, {"clinic", "OTHER"}};
        for (String[] r : roles) check(PieceSets.role(r[0]).name().equals(r[1]), "role of " + r[0] + ": " + PieceSets.role(r[0]));
        check(PieceSets.notInSet("diag2") && PieceSets.notInSet("city wall[━╲]") && !PieceSets.notInSet("straight"), "not-in-set names");
        // S-jogs by shape (Shogun's bend 12x8, bend_short 6x5, curve 10x7 as scanned): a "corner" running through and out
        // the far side is no corner; a curved L (turnwide 7x7) and a straight with an empty margin stay what they are.
        String[][] jogs = {
                {".......###..", ".....#######", "....########", "..##########", "#######...##", "#####.......", "####........", "##.........."},
                {".###..", "######", "######", "######", "#...##"},
                {"......##..", "....######", "..########", "##########", "######..##", "####......", "##........"}};
        for (String[] rows : jogs) {
            int sx = rows[0].length(), sz = rows.length;
            boolean[] b = new boolean[sx * sz];
            for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) b[z * sx + x] = rows[z].charAt(x) == '#';
            int got = PieceSets.openSides(b, sx, sz);
            check(got == PieceSets.THROUGH && PieceSets.decide("bend", got) == PieceSets.Role.OTHER && PieceSets.decide("curve", got) == PieceSets.Role.OTHER,
                    "an S-jog is no corner: " + PieceSets.sidesName(got));
        }
        String[] wide = {"....###", "...####", "..#####", ".######", "######.", "#####..", "####..."};
        boolean[] wb = new boolean[49];
        for (int z = 0; z < 7; z++) for (int x = 0; x < 7; x++) wb[z * 7 + x] = wide[z].charAt(x) == '#';
        check(PieceSets.openSides(wb, 7, 7) != PieceSets.THROUGH && PieceSets.decide("bend", 15) == PieceSets.Role.CORNER, "a curved L stays a corner, also named bend");
        // Shapes, top-down ('#' body): straight, corner (outer sides are face bands), T (the bar is a face), cross, end; a
        // full oblong is a straight along its long side, a full square is unclear; merlon rows are trimmed.
        String[][] shapes = {
                {"..........", "##########", "##########", "##########", ".........."},
                {"#####", "#####", "##...", "##...", "##..."},
                {"#######", "#######", "..###..", "..###..", "..###.."},
                {"..###..", "..###..", "#######", "#######", "#######", "..###..", "..###.."},
                {".......", "######.", "######.", "######.", "......."},
                {"########", "########", "########"},
                {"####", "####", "####", "####"},
                {".#..#..#.", "#########", "#########", "#########", ".#..#..#."}};
        int[] want = {1 | 4, 1 | 2, 1 | 2 | 4, 15, 4, 1 | 4, -1, 1 | 4};
        String[] roleOf = {"STRAIGHT", "CORNER", "TEE", "CROSS", "END", "STRAIGHT", null, "STRAIGHT"};
        for (int i = 0; i < shapes.length; i++) {
            String[] rows = shapes[i];
            int sx = rows[0].length(), sz = rows.length;
            boolean[] b = new boolean[sx * sz];
            for (int z = 0; z < sz; z++) for (int x = 0; x < sx; x++) b[z * sx + x] = rows[z].charAt(x) == '#';
            int got = PieceSets.openSides(b, sx, sz);
            check(got == want[i], "shape " + i + ": " + PieceSets.sidesName(got));
            var r = PieceSets.shapeRole(got);
            check(java.util.Objects.equals(r == null ? null : r.name(), roleOf[i]), "shape role " + i + ": " + r);
        }
        // Shape decides only names the keywords can't read; it never overrides a worded name (it would on bundled packs).
        check(PieceSets.decide("city wall[■]", 15) == PieceSets.Role.CROSS && PieceSets.decide("straight", 15) == PieceSets.Role.STRAIGHT
                && PieceSets.decide("fancylamppost", 5) == PieceSets.Role.OTHER && PieceSets.decide("diag", 5) == PieceSets.Role.OTHER
                && PieceSets.shapeHint("Coastal road【1】", 7) == PieceSets.Role.TEE, "shape only for unreadable names");
        // Sword and Kingdom walls: named straights lead over shape-only arches; a shape-only square crossing wider than the wall is a tower.
        var sk = PieceSets.classify(List.of(new PieceSets.Piece("walls/city wall[━].blueprint", "city wall[━]", 0, 9, 22, 6),
                new PieceSets.Piece("walls/city wall[∩∩∩].blueprint", "city wall[∩∩∩]", 0, 27, 22, 6),
                new PieceSets.Piece("walls/city wall[■].blueprint", "city wall[■]", 0, 9, 21, 9)),
                Map.of("walls/city wall[∩∩∩].blueprint", 5, "walls/city wall[■].blueprint", 15)).get("wall:walls");
        check(sk != null && sk.straights().get(0).base().equals("city wall[━]") && sk.of(PieceSets.Role.TOWER).size() == 1 && sk.of(PieceSets.Role.CROSS).isEmpty(),
                "S&K walls: plain straight first, [■] a tower: " + (sk == null ? null : sk.roles()));
        // Joint fixing mode: arm states, Left / Right per arm, auto-fix over turns and ranked fits.
        check(com.volcanicmg.mccitybuilder.planner.JointHelp.armState(true, 2, 0.9) == com.volcanicmg.mccitybuilder.planner.JointHelp.BREAKS
                && com.volcanicmg.mccitybuilder.planner.JointHelp.armState(false, -1, 0) == com.volcanicmg.mccitybuilder.planner.JointHelp.GAP
                && com.volcanicmg.mccitybuilder.planner.JointHelp.armState(false, 1, 0.2) == com.volcanicmg.mccitybuilder.planner.JointHelp.GAP
                && com.volcanicmg.mccitybuilder.planner.JointHelp.armState(false, 0, 0.8) == com.volcanicmg.mccitybuilder.planner.JointHelp.TOUCHING
                && com.volcanicmg.mccitybuilder.planner.JointHelp.jointState(new int[]{0, 1, 0}) == 1, "arm states");
        // Seen from an arm's far end looking at the joint: the west arm's right is south (+z), the north arm's is west (-x).
        check(com.volcanicmg.mccitybuilder.planner.JointHelp.rightShift(2) == 1 && com.volcanicmg.mccitybuilder.planner.JointHelp.rightShift(0) == -1
                && com.volcanicmg.mccitybuilder.planner.JointHelp.rightShift(3) == -1 && com.volcanicmg.mccitybuilder.planner.JointHelp.rightShift(1) == 1, "arm left / right");
        var gapF = new PieceLayout.Fit(0, 0, 0, -1);
        var okF = new PieceLayout.Fit(0, 1, 0.8, 0);
        var okG = new PieceLayout.Fit(0, -1, 0.95, 1);
        // Turn 0: one arm never touches; turn 1: both touch (second candidate for arm 0); turn 2: both, better match.
        List<List<List<PieceLayout.Fit>>> turns = new java.util.ArrayList<>(List.of(List.of(List.of(gapF), List.of(okF)), List.of(List.of(gapF, okF), List.of(okF)),
                List.of(List.of(okG), List.of(okG))));
        turns.add(null);
        int[] fx = com.volcanicmg.mccitybuilder.planner.JointHelp.autoFix(turns);
        check(fx != null && fx[0] == 2 && fx[1] == 0 && fx[2] == 0, "auto-fix: the turn where every arm touches best: " + java.util.Arrays.toString(fx));
        check(com.volcanicmg.mccitybuilder.planner.JointHelp.autoFix(List.of(List.of(List.of(gapF), List.of(okF)))) == null, "auto-fix: nothing joins, says so");
        // The palette's Other tab: road / wall folder pieces the tools don't place (slopes, unused, families without a straight).
        var other = PieceSets.classify(List.of(new PieceSets.Piece("walls/a/straight.blueprint", "straight", 0, 9, 6, 5),
                new PieceSets.Piece("walls/a/diag.blueprint", "diag", 0, 9, 6, 9), new PieceSets.Piece("walls/a/stair.blueprint", "stair", 0, 9, 6, 5),
                new PieceSets.Piece("walls/a/gate.blueprint", "gate", 0, 9, 6, 5), new PieceSets.Piece("walls/b/incline.blueprint", "incline", 0, 9, 6, 5),
                new PieceSets.Piece("walls/b/corner.blueprint", "corner", 0, 5, 6, 5)));
        check(PieceSets.toolPieces(other, PieceSets.Family::of).equals(java.util.Set.of("walls/a/straight.blueprint", "walls/a/gate.blueprint")),
                "tool pieces (the rest is Other): " + PieceSets.toolPieces(other, PieceSets.Family::of));
        check(!HutCatalog.hidden("simplequarry") && !HutCatalog.hidden("largequarry") && HutCatalog.category("mediumquarry").equals("production")
                && HutCatalog.hidden("blockpostbox") && HutCatalog.hidden("blockstash"), "quarries on the Huts tab; postbox / stash hidden");
        // A turn chosen in the joint editor is stored relative to the configuration key's rotation and read back as given.
        {
            int[] outs = {2, 1};
            String[] sps = {"walls/s.blueprint", "walls/s.blueprint"};
            int[] sts = {0, 1};
            var jk = PieceLayoutAlign.jointKey("walls/t.blueprint", outs, sps, sts, null);
            for (int t = 0; t < 4; t++) {
                String v = PieceLayoutAlign.jointValue(t, jk.rot());
                var fx2 = PieceLayoutAlign.jointFix(k -> k.equals(jk.key()) ? v : null, k -> false, "walls/t.blueprint", outs, sps, sts, null);
                check(fx2 != null && fx2.turn() == t, "joint turn round trip " + t + ": " + (fx2 == null ? null : fx2.turn()));
            }
            // A saved turn wins over alignments the player has under other turns (saved turn 2, alignments at 1 and 2).
            String v2 = PieceLayoutAlign.jointValue(2, jk.rot());
            java.util.Set<String> aligned = java.util.Set.of(PieceLayoutAlign.alignKey("walls/t.blueprint", 1, sps[0], sts[0], outs[0]),
                    PieceLayoutAlign.alignKey("walls/t.blueprint", 2, sps[0], sts[0], outs[0]));
            var fx3 = PieceLayoutAlign.jointFix(k -> k.equals(jk.key()) ? v2 : null, aligned::contains, "walls/t.blueprint", outs, sps, sts, null);
            check(fx3 != null && fx3.turn() == 2, "a saved joint turn beats alignments under other turns: " + (fx3 == null ? null : fx3.turn()));
            // L-left and L-right share the first arm's keys: clearing one case spares what the other uses at its turn.
            String shared = PieceLayoutAlign.alignKey("walls/t.blueprint", 1, sps[0], sts[0], 2), own = PieceLayoutAlign.alignKey("walls/t.blueprint", 3, sps[0], sts[0], 2);
            check(com.volcanicmg.mccitybuilder.planner.JointHelp.clearable(List.of(shared, own), java.util.Set.of(shared)).equals(List.of(own)), "mirrored case keys are spared");
        }
        // A line's family after a rename: itself, else the one family of its folder and tool (never the other tool), else none.
        check("wall:walls/walls".equals(PieceSets.resolveFamily("wall:walls/walls/tee", List.of("wall:walls/walls", "wall:walls", "road:infrastructure/roads")))
                && "road:infrastructure/road".equals(PieceSets.resolveFamily("road:infrastructure/road", List.of("road:infrastructure/road", "road:infrastructure/road/dio")))
                && PieceSets.resolveFamily("road:infrastructure/road", List.of("road:infrastructure/road/dio", "road:infrastructure/road/bevel")) == null
                && PieceSets.resolveFamily("road:infrastructure/forum", List.of("wall:infrastructure/forum")) == null
                && PieceSets.resolveFamily("road:elsewhere", List.of("road:infrastructure/road")) == null, "family keys resolve after a rename");
        // Variant chains: A of B, B of C: all in C.
        var chain = PieceSets.classify(List.of(new PieceSets.Piece("walls/a.blueprint", "a", 0, 9, 6, 5), new PieceSets.Piece("walls/b.blueprint", "b", 0, 9, 6, 5),
                new PieceSets.Piece("walls/wall.blueprint", "wall", 0, 9, 6, 5)), Map.of(), Map.of("piece|walls/a.blueprint", "variant:b", "piece|walls/b.blueprint", "variant:wall"));
        check(chain.get("wall:walls").straights().size() == 1 && chain.get("wall:walls").straights().get(0).pieces().size() == 3, "variant chains join the root group");
        // Style suffixes split a folder like prefixes do (Byzantine's ...dio).
        var dio = PieceSets.classify(List.of(new PieceSets.Piece("infrastructure/road/straight.blueprint", "straight", 0, 9, 3, 5),
                new PieceSets.Piece("infrastructure/road/straightdio.blueprint", "straightdio", 0, 9, 3, 5)));
        check(dio.containsKey("road:infrastructure/road") && dio.containsKey("road:infrastructure/road/dio"), "style suffix families: " + dio.keySet());
        // Set-up overrides: a folder / blueprint's tool (nearest key wins), a blueprint's role, variant or exclusion.
        Map<String, String> ov = new java.util.HashMap<>(Map.of("tool|infrastructure/forum", "road", "tool|infrastructure/forum/plaza_end/x.blueprint", "none",
                "tool|walls/moat", "none", "tool|walls/moat/deep", "wall", "tool|infrastructure/forum/odd", "bogus"));
        check("road".equals(PieceSets.toolOf("infrastructure/forum/plaza_mid/a.blueprint", ov)) && PieceSets.toolOf("infrastructure/forum/plaza_end/x.blueprint", ov) == null
                && PieceSets.toolOf("walls/moat/a.blueprint", ov) == null && "wall".equals(PieceSets.toolOf("walls/moat/deep/a.blueprint", ov))
                && "road".equals(PieceSets.toolOf("infrastructure/forum/odd/a.blueprint", ov)) && "wall".equals(PieceSets.toolOf("walls/a.blueprint", ov)), "tool overrides");
        List<PieceSets.Piece> set = List.of(new PieceSets.Piece("infrastructure/forum/a.blueprint", "a", 0, 9, 3, 5),
                new PieceSets.Piece("infrastructure/forum/b.blueprint", "b", 0, 9, 3, 5), new PieceSets.Piece("infrastructure/forum/c.blueprint", "c", 0, 5, 3, 5),
                new PieceSets.Piece("infrastructure/forum/lamp.blueprint", "lamp", 0, 1, 4, 1));
        var forum = PieceSets.classify(set, Map.of(), Map.of("tool|infrastructure/forum", "road", "piece|infrastructure/forum/a.blueprint", "STRAIGHT",
                "piece|infrastructure/forum/b.blueprint", "variant:a", "piece|infrastructure/forum/c.blueprint", "CORNER",
                "piece|infrastructure/forum/lamp.blueprint", "excluded")).get("road:infrastructure/forum");
        check(forum != null && forum.straights().size() == 1 && forum.straights().get(0).pieces().size() == 2 && forum.of(PieceSets.Role.CORNER).size() == 1
                && forum.roles().values().stream().flatMap(List::stream).noneMatch(g -> g.base().equals("lamp")), "role / variant / excluded overrides: " + forum);
        check(PieceSets.classify(set).isEmpty(), "an unknown folder is no set without its override");
        runDirections();
        crescentCorner();
        jointDrag();
        // Completeness: the slots a tool's set has, and which a family lacks.
        check(PieceSets.missing("road", r -> r == PieceSets.Role.STRAIGHT || r == PieceSets.Role.CORNER)
                .equals(List.of(PieceSets.Role.TEE, PieceSets.Role.CROSS, PieceSets.Role.END))
                && PieceSets.missing("wall", r -> r != PieceSets.Role.GATE).equals(List.of(PieceSets.Role.GATE)), "missing slots");
        try {
            String lang = Files.readString(Path.of("src/main/resources/assets/mccitybuilder/lang/en_us.json"));
            for (PieceSets.Role r : PieceSets.Role.values())
                for (String k : List.of("mccitybuilder.sets.missing.", "mccitybuilder.sets.role."))
                    if (k.endsWith("role.") || PieceSets.slots("wall").contains(r))
                        check(lang.contains("\"" + k + r.name().toLowerCase(java.util.Locale.ROOT) + "\":"), "lang key: " + k + r);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
        // Every bundled MineColonies pack classifies exactly as recorded (bundled-piecesets.txt; PieceScan rewrites it).
        try {
            List<String> golden = Files.readAllLines(Path.of("src/test/resources/bundled-piecesets.txt")), now = PieceScan.bundled();
            List<String> gone = new java.util.ArrayList<>(golden), added = new java.util.ArrayList<>(now);
            gone.removeAll(now);
            added.removeAll(golden);
            check(gone.isEmpty() && added.isEmpty(), "bundled packs classify as recorded; lost " + gone.stream().limit(5).toList() + " new " + added.stream().limit(5).toList());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        // Third-party packs: recorded detection inputs (packs/*.txt, no blueprint data) classify as their recorded result.
        try (var fs = Files.list(Path.of("src/test/resources/packs"))) {
            for (Path f : fs.filter(x -> x.toString().endsWith(".txt")).sorted().toList()) {
                List<String> all = Files.readAllLines(f), golden = all.stream().filter(l -> !l.startsWith("P\t")).toList(), now = PieceScan.classifyFixture(all);
                List<String> gone = new java.util.ArrayList<>(golden), added = new java.util.ArrayList<>(now);
                gone.removeAll(now);
                added.removeAll(golden);
                check(gone.isEmpty() && added.isEmpty(), f.getFileName() + " classifies as recorded; lost " + gone.stream().limit(5).toList() + " new " + added.stream().limit(5).toList());
            }
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private static boolean near2(double[] v, double x, double z) {
        return Math.abs(v[0] - x) < 1e-9 && Math.abs(v[1] - z) < 1e-9;
    }

    /**
     * Mirrored joint pieces: grids (Structurize's order, mirrored first then turned), orientation arithmetic, mirrored
     * joint settings ("1m") and alignment keys next to the old plain ones, and per-joint orientations in the plan's
     * joint rows (old rows load unchanged).
     */
    private static void mirrorChecks(PieceLayoutAlign.JointKey jk, String[] sp, java.util.function.Predicate<String> none) {
        // An asymmetric 3 x 2 x 2 piece: ids 1..12 by position.
        int[] ids = new int[12];
        for (int i = 0; i < 12; i++) ids[i] = i + 1;
        PieceLayout.Grid g = new PieceLayout.Grid(3, 2, 2, ids, 0);
        PieceLayout.Grid m = g.mirrored();
        boolean flips = true;
        for (int y = 0; y < 2; y++) for (int z = 0; z < 2; z++) for (int x = 0; x < 3; x++) flips &= m.id(x, y, z) == g.id(2 - x, y, z);
        check(flips && java.util.Arrays.equals(m.mirrored().ids(), ids) && !java.util.Arrays.equals(m.ids(), ids), "mirror flips x (Mirror.FRONT_BACK), twice is the piece");
        boolean comp = true;
        for (int o : PieceLayout.ORIENTS)
            for (int k = -4; k <= 4; k++) {
                PieceLayout.Grid a = g.oriented(PieceLayout.orient(o, k)), b = g.oriented(o).turned(k);
                comp &= a.sx() == b.sx() && java.util.Arrays.equals(a.ids(), b.ids());
            }
        check(comp && java.util.Arrays.equals(g.oriented(PieceLayout.MIRROR | 1).ids(), m.turned(1).ids()) && java.util.Arrays.equals(g.oriented(3).ids(), g.turned(3).ids()),
                "orientations: mirrored then turned, more turns keep the mirror");
        boolean ords = true;
        for (int r = 0; r < 8; r++) ords &= PieceLayout.ordinal(PieceLayout.fromOrdinal(r)) == r && PieceLayout.mirrorOf(PieceLayout.fromOrdinal(r)) == r >= 4;
        check(ords && PieceLayout.normOrient(5) == 1 && PieceLayout.normOrient(4) == 0 && PieceLayout.normOrient(-1) == 3 && PieceLayout.normOrient(PieceLayout.MIRROR | 1) == (PieceLayout.MIRROR | 1)
                && !PieceLayout.mirrorOf(PieceLayout.normOrient(-3)), "stored orientations: only the mirror flag mirrors, plain ints are turns mod 4");
        // The planner's straight / gate turns (sturn) never carry a mirror, nor any frame arithmetic on them (sturn - rot,
        // turns + rot): a flipped line heading the back way gave 4 / 5, which read as mirrored before.
        boolean plain = true;
        for (int nd = 0; nd < 2; nd++)
            for (int dir = 0; dir < 4; dir++)
                for (boolean flip : new boolean[]{false, true}) {
                    int st = PieceLayout.straightTurns(nd, dir, flip);
                    plain &= st >= 0 && st < 4 && st == Math.floorMod(dir - nd + (flip ? 2 : 0), 4);
                    for (int r = -7; r <= 7; r++)
                        plain &= !PieceLayout.mirrorOf(PieceLayout.normOrient(st - r)) && !PieceLayout.mirrorOf(PieceLayout.normOrient(st + r)) && PieceLayout.ordinal(st + r) < 4
                                && PieceLayout.ordinal(Math.floorMod(dir - nd, 4) + (flip ? 2 : 0) - r) < 4;
                }
        check(plain, "straights and gates are never mirrored, flipped or not, in any frame");
        // Joint settings: the plain value is as before, a mirrored one carries "m"; both hold however the shape is turned.
        boolean values = true;
        for (int o : PieceLayout.ORIENTS) {
            for (int r = 0; r < 4; r++) {
                String v = PieceLayoutAlign.jointValue(o, r);
                values &= v.endsWith("m") == PieceLayout.mirrorOf(o) && (PieceLayout.mirrorOf(o) || v.equals(String.valueOf(Math.floorMod(o - r, 4))));
            }
            String v = PieceLayoutAlign.jointValue(o, jk.rot());
            var fx = PieceLayoutAlign.jointFix(k -> k.equals(jk.key()) ? v : null, none, "walls/c.blueprint", new int[]{2, 1}, sp, new int[]{0, 1}, null);
            values &= fx != null && fx.turn() == o;
        }
        var fm = PieceLayoutAlign.jointFix(k -> k.equals(jk.key()) ? Math.floorMod(1 - jk.rot(), 4) + "m " + Math.floorMod(2 - jk.rot(), 4) + ":0,0" : null, none, "walls/c.blueprint", new int[]{2, 1}, sp, new int[]{0, 1}, null);
        check(values && fm != null && fm.turn() == (PieceLayout.MIRROR | 1) && fm.runs()[0] != null
                && PieceLayoutAlign.jointFix(k -> k.equals(jk.key()) ? "5" : null, none, "walls/c.blueprint", new int[]{2, 1}, sp, new int[]{0, 1}, null) == null, "mirrored joint settings");
        check(PieceLayoutAlign.alignKey("j", 1, "s", 0, 2).equals("align|j|3|s|2") && PieceLayoutAlign.alignKey("j", PieceLayout.MIRROR | 1, "s", 0, 2).equals("align|j|3m|s|2"),
                "a mirrored joint's alignments have their own keys, plain ones unchanged");
        // Per joint in the plan: the type and an orientation in one value; old rows load as they were.
        long c = Plan.cell(4, -7);
        Map<Long, Integer> js = Plan.withOrient(Plan.withJoint(Map.of(), c, Plan.J_CORNER), c, PieceLayout.MIRROR | 2);
        Map<Long, Integer> back = PlanText.readJoints(PlanText.write(List.of(), List.of(), js));
        check(Plan.jointType(back.get(c)) == Plan.J_CORNER && Plan.jointOrient(back.get(c)) == (PieceLayout.MIRROR | 2)
                        && Plan.jointOrient(PlanText.readJoints("J\t4\t-7\t3\n").get(c)) == -1 && Plan.jointType(PlanText.readJoints("J\t4\t-7\t3\n").get(c)) == Plan.J_INNER
                        && Plan.jointType(Plan.withOrient(Map.of(), c, 1).get(c)) == Plan.J_AUTO && Plan.withOrient(Plan.withOrient(Map.of(), c, 1), c, -1).isEmpty()
                        && Plan.jointOrient(Plan.withJoint(js, c, Plan.J_TOWER).get(c)) == -1 && PlanText.readJoints("J\t0\t0\t300\n").isEmpty(),
                "per-joint turn / mirror in the plan");
        // Built pieces: a mirrored one is written "2m"; a plain number is turns mod 4 (0.3.1 wrote 4 / 5 for flipped straights).
        var bp = new Plan.BuiltPiece(0, 0, 9, 0, "walls/c.blueprint", PieceLayout.MIRROR | 2, 1, 2, 3, 0, 0, 4, 4, "CORNER");
        var bs = new Plan.BuiltPiece(0, 0, 9, 0, "walls/s.blueprint", 1, 1, 2, 3, 0, 0, 4, 4, "STRAIGHT");
        String txt = PlanText.write(List.of(), List.of(), Map.of(), Map.of(bp.key(), List.of(bp, bs)));
        var rb = PlanText.readBuilt(txt).get(bp.key());
        var old = PlanText.readBuilt(txt.replace("\twalls/s.blueprint\t1\t", "\twalls/s.blueprint\t5\t")).get(bp.key());
        check(txt.contains("\t2m\t") && rb != null && rb.get(0).turns() == (PieceLayout.MIRROR | 2) && rb.get(1).turns() == 1 && old != null && old.get(1).turns() == 1,
                "built pieces keep a mirror explicitly; old turns 4 / 5 load plain");
        // Run axis: with a square straight and a square joint as wide, the shared side is the width (Byzantine avenues).
        java.util.function.Function<Boolean, Integer> shortAxis = withTurn -> {
            List<PieceSets.Piece> ps = new java.util.ArrayList<>(List.of(new PieceSets.Piece("infrastructure/roads/av/straight.blueprint", "straight", 1, 12, 5, 12),
                    new PieceSets.Piece("infrastructure/roads/av/short.blueprint", "short", 1, 6, 5, 12)));
            if (withTurn) ps.add(new PieceSets.Piece("infrastructure/roads/av/turn.blueprint", "turn", 1, 12, 5, 12));
            for (var gr : PieceSets.classify(ps).get("road:infrastructure/roads/av").roles().get(PieceSets.Role.STRAIGHT))
                for (var p : gr.pieces()) if (p.path().endsWith("short.blueprint")) return p.nativeDir();
            return -1;
        };
        check(shortAxis.apply(true) == 0 && shortAxis.apply(false) == 1, "a 6x12 short beside 12x12 straights and a 12x12 turn runs along its 6 side");
        // The joint count (Pieces panel "Fix joints (N)"): bad cases named in order, the first to open, nothing shown while verdicts are pending.
        var names = List.of("Corner (left)", "Corner (right)", "T", "Cross", "End");
        var jcNone = JointCount.tally(names, new int[]{0, 0, 0, 0, 0});
        var two = JointCount.tally(names, new int[]{0, 1, 0, 1, 0});
        var wait = JointCount.tally(names, new int[]{0, 1, 2, 0, 0});
        check(jcNone.bad() == 0 && jcNone.badge().isEmpty() && jcNone.first() == -1 && jcNone.done(), "joint count: all fit shows no number");
        check(two.bad() == 2 && two.badge().equals("2") && two.failing().equals(List.of("Corner (right)", "Cross")) && two.first() == 1 && two.total() == 5,
                "joint count: bad cases counted and named in order, first to open");
        check(!wait.done() && wait.pending() == 1 && wait.badge().isEmpty() && wait.bad() == 1, "joint count: no badge until every case has a verdict");
        check(JointCount.tally(List.of(), new int[0]).done() && JointCount.tally(List.of(), new int[0]).badge().isEmpty(), "joint count: a family without joints counts 0");
        var failed = JointCount.tally(names, new int[]{0, 3, 1, 0, 3});
        check(failed.done() && failed.pending() == 0 && failed.bad() == 1 && failed.badge().equals("1") && JointCount.tally(names, new int[]{0, 3, 0, 0, 3}).badge().isEmpty(),
                "joint count: a piece that failed to load for good settles its case (no waiting, not counted)");
        // Real vs minor: only real problems badge and count in amber; a click opens the first real one, else the first minor one.
        var mn = JointCount.tally(names, new int[]{0, 4, 0, 4, 0});
        var mixed = JointCount.tally(names, new int[]{4, 0, 1, 4, 1});
        check(mn.bad() == 0 && mn.minor() == 2 && mn.badge().isEmpty() && mn.minorNames().equals(List.of("Corner (right)", "Cross")) && mn.openIndex() == 1 && mn.done(),
                "joint count: minor-only joints show no badge, are listed, and open the first minor one");
        check(mixed.bad() == 2 && mixed.minor() == 2 && mixed.badge().equals("2") && mixed.failing().equals(List.of("T", "End")) && mixed.openIndex() == 2 && mixed.firstMinor() == 0,
                "joint count: real ones count and open first, minor ones are listed apart");
        check(JointCount.stateOf(List.of()) == JointCount.OK && JointCount.stateOf(List.of("offcentre")) == JointCount.MINOR && JointCount.stateOf(List.of("overlap")) == JointCount.BAD
                        && JointCount.stateOf(List.of("opening")) == JointCount.BAD && JointCount.stateOf(List.of("nofit", "offcentre")) == JointCount.MINOR
                        && JointCount.stateOf(List.of("towergap")) == JointCount.MINOR,
                "joint count: broken blocks and a hole through the wall are real, a bare gap, a tower gap and off-centre are minor");
        // Through-openings: a whole empty slice between the joint and the run is real; a gap that leaves blocks in every slice is minor.
        PieceLayout.Grid wJoint = block(4, 4, 2, 1, 1, 3, 0, 1), wRun = block(4, 4, 2, 1, 1, 3, 0, 1);
        check(PieceLayoutAlign.opening(wJoint, 0, 0, wRun, 5, 0, 0, false) && !PieceLayoutAlign.opening(wJoint, 0, 0, wRun, 4, 0, 0, false) && !PieceLayoutAlign.opening(wJoint, 0, 0, wRun, 3, 0, 0, false),
                "through-opening: a full-height wall hole (an empty slice) is real, touching or overlapping runs have none");
        // A berm (low earth) missing at the seam while the wall body continues: every slice still has blocks.
        PieceLayout.Grid bJoint = blocks(6, 4, 3, new int[][]{{0, 1, 0, 3, 3, 1}, {0, 1, 2, 3, 1, 2}}, 1), bRun = blocks(6, 4, 3, new int[][]{{0, 1, 0, 3, 3, 1}}, 1);
        check(!PieceLayoutAlign.opening(bJoint, 0, 0, bRun, 4, 0, 0, false), "through-opening: a gap in the berm only (the body is continuous) is minor");
        // A road: the surface (ground -1) missing across the whole width at the seam is a break; a missing kerb at the edges only is not.
        PieceLayout.Grid rJoint = blocks(6, 3, 5, new int[][]{{0, 0, 0, 3, 1, 4}}, 1), rRun = blocks(6, 3, 5, new int[][]{{0, 0, 0, 3, 1, 4}}, 1), rKerb = blocks(6, 3, 5, new int[][]{{0, 0, 1, 3, 1, 3}}, 1);
        check(PieceLayoutAlign.opening(rJoint, 0, 0, rRun, 5, 0, 0, true) && !PieceLayoutAlign.opening(rJoint, 0, 0, rRun, 4, 0, 0, true) && !PieceLayoutAlign.opening(rJoint, 0, 0, rKerb, 4, 0, 0, true),
                "through-opening: a break in the road's surface across its width is real, a missing kerb only is minor");
        check(PieceLayoutAlign.opening(wJoint, 5, 0, wRun, 0, 0, 2, false) && !PieceLayoutAlign.opening(wJoint, 5, 0, wRun, 3, 0, 2, false), "through-opening: runs going west work the same");
        // A raised walkway (a deck 5 blocks up on posts, the treehouse styles): the deck is the surface, not the posts; a deck break is real, continuous decks are not.
        PieceLayout.Grid deck = blocks(4, 7, 5, new int[][]{{0, 5, 0, 3, 5, 4}, {0, 1, 0, 0, 4, 0}}, 1);
        check(!PieceLayoutAlign.opening(deck, 0, 0, deck, 4, 0, 0, true) && PieceLayoutAlign.opening(deck, 0, 0, deck, 6, 0, 0, true), "through-opening: a raised road's deck, not its posts, is the surface");
        check(PieceSets.role("fancy_bridge_cross_pillars") == PieceSets.Role.OTHER && PieceSets.role("fancy_bridge_segment") == PieceSets.Role.OTHER && PieceSets.role("walldrawbridge") == PieceSets.Role.GATE
                && PieceSets.role("fancy_intersection") == PieceSets.Role.CROSS, "roles: a bridge's pieces are no set pieces, a drawbridge is still a gate");
        check(JointCount.stateOf(List.of("opening", "nofit")) == JointCount.BAD && JointCount.stateOf(List.of("nofit")) == JointCount.MINOR && JointCount.stateOf(List.of("nofit", "offcentre")) == JointCount.MINOR
                        && JointCount.stateOf(List.of("overlap")) == JointCount.BAD, "joint count: only overlap and opening are real; a bare gap (nofit) and off-centre are minor");
        int[] many = new int[120];
        java.util.Arrays.fill(many, JointCount.BAD);
        check(JointCount.tally(java.util.Collections.nCopies(120, "x"), many).badge().equals("99+"), "joint count: badge caps at 99+");
    }

    /** Single pieces: their own plan rows (older builds skip them) and the ghost's flush snap. */
    private static void singles() {
        Plan.Entry deco = new Plan.Entry(null, "p", "decos/well.blueprint", 0, 1, 64, 1, 0, 0, 64, 0, 2, 66, 2);
        Plan.Entry one = new Plan.Entry(null, "p", "infrastructure/roads/fancy/straight.blueprint", 0, 10, 65, 4, 1, 8, 64, 2, 12, 65, 6, true);
        String text = PlanText.write(List.of(deco, one));
        check(PlanText.read(text).equals(List.of(deco, one)) && text.contains("SP\t-\tp\tinfrastructure"), "singles: SP rows round trip " + PlanText.read(text));
        check(PlanText.read(text).get(1).moved(1, 0, 0).single() && PlanText.read(text).get(1).with("x", 0, 2, one.box()).single(), "singles: moving or turning keeps a single one");
        // An older build reads a row of 14 fields only: the SP row (15) is skipped, the decoration kept.
        long old = java.util.Arrays.stream(text.split("\n")).skip(1).filter(r -> r.split("\t").length == 14).count();
        check(old == 1, "singles: older builds skip SP rows");
        check(PlanText.readLines(text).isEmpty() && PlanText.readBuilt(text).isEmpty(), "singles: SP rows are no lines or built pieces");
        // Follow ground (slopes): an S row per line, kept by every copy; without the row (an older build) plain Follow.
        Plan.Line sl = new Plan.Line("road", 0, 0, 20, 0, "p", "road:r", 1, -1, false, false).withSlopes(true);
        String lt = PlanText.write(List.of(), List.of(sl, new Plan.Line("road", 0, 5, 20, 5, "p", "road:r", 1, -1, false, false)));
        check(lt.contains("S\t0,0,20,0\n") && PlanText.readLines(lt).get(0).slopes() && !PlanText.readLines(lt).get(1).slopes(), "slopes: S rows round trip");
        check(!PlanText.readLines(lt.replace("S\t0,0,20,0\n", "")).get(0).slopes() && sl.between(0, 0, 9, 0).slopes() && sl.faced(true).slopes() && sl.asBuilt().slopes()
                && sl.followSlopes() && !sl.withHeight(Plan.FLAT, 0, Plan.NO_BASE).followSlopes(), "slopes: copies keep it; only Follow ground uses it");
        // Flush snap: a ghost 1 off a straight's east face moves onto it and lines up with its sides.
        List<int[]> boxes = List.of(new int[]{0, 0, 4, 2});
        int[] s = PieceLayout.snapFlush(new int[]{6, 1, 8, 3}, boxes, 2);
        check(s != null && s[0] == -1 && s[1] == -1 && s[2] == 0 && s[3] == 0, "singles: snaps flush to the east face, edges lined up " + java.util.Arrays.toString(s));
        int[] n = PieceLayout.snapFlush(new int[]{1, -4, 3, -2}, boxes, 2);
        check(n != null && n[0] == -1 && n[1] == 1 && n[3] == 3, "singles: snaps flush to the north face " + java.util.Arrays.toString(n));
        check(PieceLayout.snapFlush(new int[]{12, 1, 14, 3}, boxes, 2) == null, "singles: nothing near, free");
        // A single met against a slope's high end stands at its deck there, not at the slope's (low) level.
        PieceLayout.Grid up = deck(3, 0, 0, 1, 1);
        check(PieceLayoutSlopes.faceRise(up, 0) == 1 && PieceLayoutSlopes.faceRise(up, 2) == 0 && PieceLayoutSlopes.faceRise(up.turned(1), 1) == 1 && PieceLayoutSlopes.faceRise(up.turned(1), 3) == 0
                && PieceLayoutSlopes.faceRise(deck(3, 0, 0, 0, 0), 0) == 0, "singles: a slope's high face is its rise above its level");
        check(PieceLayout.snapFlush(new int[]{1, 0, 3, 2}, boxes, 2) == null, "singles: deep inside a piece, no snap");
        int[] two = PieceLayout.snapFlush(new int[]{6, 1, 8, 3}, List.of(new int[]{0, 0, 4, 2}, new int[]{9, 1, 12, 3}), 2);
        check(two != null && two[2] == 1 && two[0] == 0, "singles: the nearer face wins (already touching)");
    }

    /** Smart slopes: a slope's shape from its blocks, which ones may be swapped in, and where the swaps go. */
    private static void slopes() {
        PieceLayout.Grid straight = deck(3, 0, 0, 0, 0);
        PieceLayoutSlopes.SlopeShape s = PieceLayoutSlopes.analyse(deck(3, 0, 0, 1, 1), 0);
        check(s.length() == 4 && s.width() == 3 && s.rise() == 1 && s.monotonic() && s.lowAtStart() && s.lowDeck() == 2 && s.highDeck() == 4, "slope: rise 1 over 4 " + s);
        check(PieceLayoutSlopes.autoEligible(s, straight, 0) && PieceLayoutSlopes.autoEligible(s, PieceLayoutSlopes.analyse(straight, 0)), "slope: rise 1 over 4 continues the straight at both ends");
        PieceLayoutSlopes.SlopeShape stairs = PieceLayoutSlopes.analyse(deck(3, 0, 1, 2, 3), 0);
        check(stairs.rise() == 3 && stairs.monotonic() && PieceLayoutSlopes.autoEligible(stairs, straight, 0), "slope: 1:1 stairs rise 3");
        PieceLayoutSlopes.SlopeShape down = PieceLayoutSlopes.analyse(deck(3, 1, 1, 0, 0), 0);
        check(!down.lowAtStart() && down.turns() == 2 && down.rise() == 1 && down.lowFace().equals(s.lowFace()) && down.highFace().equals(s.highFace()), "slope: low end at the far side is turned to the same shape");
        // Along z (turned once: x becomes z, the low end still at local 0).
        PieceLayoutSlopes.SlopeShape alongZ = PieceLayoutSlopes.analyse(deck(3, 0, 0, 1, 1).turned(1), 1);
        check(alongZ.lowAtStart() && alongZ.turns() == 3 && alongZ.rise() == 1 && alongZ.width() == 3 && PieceLayoutSlopes.autoEligible(alongZ, straight.turned(1), 1), "slope: a run along z measures the same");
        // A lamp on the deck's edge mid-run fools neither the deck nor the width.
        PieceLayout.Grid lamp = blocks(4, 8, 3, new int[][]{{0, 0, 0, 0, 0, 2}, {1, 0, 0, 1, 0, 2}, {2, 0, 0, 2, 1, 2}, {3, 0, 0, 3, 1, 2}, {1, 1, 0, 1, 5, 0}}, 0);
        PieceLayoutSlopes.SlopeShape lit = PieceLayoutSlopes.analyse(lamp, 0);
        check(lit.rise() == 1 && lit.width() == 3 && lit.monotonic() && PieceLayoutSlopes.autoEligible(lit, straight, 0), "slope: a lamp is ignored " + lit);
        // A 3-wide deck with rails one above it on both edges: the deck is the walkway between them.
        PieceLayout.Grid railed = blocks(4, 6, 3, new int[][]{{0, 0, 0, 1, 0, 2}, {2, 0, 0, 3, 1, 2}, {0, 1, 0, 1, 1, 0}, {0, 1, 2, 1, 1, 2}, {2, 2, 0, 3, 2, 0}, {2, 2, 2, 3, 2, 2}}, 0);
        check(PieceLayoutSlopes.analyse(railed, 0).rise() == 1 && PieceLayoutSlopes.analyse(railed, 0).width() == 3, "slope: rails don't raise the deck");
        PieceLayoutSlopes.SlopeShape bump = PieceLayoutSlopes.analyse(deck(3, 0, 1, 2, 1), 0);
        check(!bump.monotonic() && !PieceLayoutSlopes.autoEligible(bump, straight, 0), "slope: up then down is rejected");
        check(!PieceLayoutSlopes.autoEligible(PieceLayoutSlopes.analyse(deck(4, 0, 0, 1, 1), 0), straight, 0), "slope: wider than the straight is rejected");
        check(!PieceLayoutSlopes.autoEligible(PieceLayoutSlopes.analyse(deck(3, 0, 0, 0, 0), 0), straight, 0), "slope: no rise is rejected");
        // A cliff spiral staircase (SLOPE by name) winds up and down across the run: picker only.
        check(PieceSets.role("Cliff spiral staircase【Bottom】") == PieceSets.Role.SLOPE
                && !PieceLayoutSlopes.autoEligible(PieceLayoutSlopes.analyse(deck(5, 0, 3, 1, 4, 2), 0), deck(5, 0, 0, 0, 0, 0), 0), "slope: the cliff staircase fails the shape check");
        // Slab lips (Shogun / Nile halfinclinetwo): slab, block, slab, block reads as rise 1 by blocks, but its low end is
        // half a block below a full-block straight.
        PieceLayout.Grid lip = slabs(deck(3, 0, 0, 1, 1), new int[][]{{0, 0}, {2, 1}});
        PieceLayoutSlopes.SlopeShape lipped = PieceLayoutSlopes.analyse(lip, 0);
        check(lipped.lowDeck() == 1 && lipped.highDeck() == 4 && !PieceLayoutSlopes.autoEligible(lipped, straight, 0), "slope: a slab-ended slope is rejected " + lipped);
        // A slab road's straight with a slope that starts and ends on slabs: the surfaces truly meet.
        PieceLayout.Grid slabStraight = slabs(deck(3, 0, 0, 0, 0), new int[][]{{0, 0}, {1, 0}, {2, 0}, {3, 0}});
        PieceLayout.Grid slabSlope = slabs(deck(3, 0, 0, 1, 1), new int[][]{{0, 0}, {1, 0}, {2, 1}, {3, 1}});
        check(PieceLayoutSlopes.autoEligible(PieceLayoutSlopes.analyse(slabSlope, 0), slabStraight, 0), "slope: slab straight and slab slope meet");
        check(!PieceLayoutSlopes.autoEligible(PieceLayoutSlopes.analyse(slabs(deck(3, 0, 0, 0, 1), new int[][]{{3, 1}}), 0), straight, 0), "slope: half a block of rise is no whole step");
        // Asymmetric (a rail on one side only): the far-end-low copy is turned, not mirrored, so the rail stays on its side.
        PieceLayout.Grid asym = blocks(4, 6, 3, new int[][]{{0, 0, 0, 1, 0, 2}, {2, 0, 0, 3, 1, 2}, {0, 1, 0, 1, 1, 0}, {2, 2, 0, 3, 2, 0}}, 0);
        PieceLayoutSlopes.SlopeShape a0 = PieceLayoutSlopes.analyse(asym, 0), a2 = PieceLayoutSlopes.analyse(asym.turned(2), 0), am = PieceLayoutSlopes.analyse(asym.mirrored(), 0);
        check(a2.turns() == 2 && a2.lowFace().equals(a0.lowFace()) && a2.highFace().equals(a0.highFace()) && !am.lowFace().equals(a0.lowFace()), "slope: a reversed asymmetric slope is measured turned");
        PieceLayout.Grid asymStraight = blocks(4, 6, 3, new int[][]{{0, 0, 0, 3, 0, 2}, {0, 1, 0, 3, 1, 0}}, 0);
        // Going down turned half round its rail would cross over: it goes down mirrored instead.
        PieceLayoutSlopes.SlopeShape asymT = PieceLayoutSlopes.analyse(asymStraight, 0);
        check(PieceLayoutSlopes.autoFit(a0, asymT) == PieceLayoutSlopes.DOWN_MIRRORED && PieceLayoutSlopes.autoEligible(a0, asymStraight, 0), "slope: an asymmetric slope goes down mirrored");
        check(PieceLayoutSlopes.autoFit(s, PieceLayoutSlopes.analyse(straight, 0)) == PieceLayoutSlopes.DOWN_TURNED, "slope: a symmetric one goes down turned");
        int om = PieceLayoutSlopes.slopeOrient(a0, 0, false, 0, PieceLayoutSlopes.DOWN_MIRRORED);
        PieceLayout.Grid down0 = asym.oriented(om);
        check(om == PieceLayout.MIRROR && down0.id(3, 1, 0) > 0 && down0.id(3, 1, 2) <= 0 && !PieceLayoutSlopes.analyse(down0, 0).lowAtStart(),
                "slope: mirrored going down east, low end east, rail still on its side " + om);
        // Going up it is placed as measured; a flipped run's straights point the other way: going down in their frame.
        check(PieceLayoutSlopes.slopeOrient(a0, 0, true, 0, PieceLayoutSlopes.DOWN_MIRRORED) == 0 && PieceLayoutSlopes.slopeOrient(a0, 0, true, 2, PieceLayoutSlopes.DOWN_MIRRORED) == (PieceLayout.MIRROR | 2)
                && PieceLayoutSlopes.slopeOrient(s, 0, false, 0, PieceLayoutSlopes.DOWN_TURNED) == 2, "slope: slopeOrient up / down / flipped run");
        PieceLayout.Grid otherSide = blocks(4, 6, 3, new int[][]{{0, 0, 0, 3, 0, 2}, {0, 1, 2, 3, 1, 2}}, 0);
        check(PieceLayoutSlopes.autoFit(a0, PieceLayoutSlopes.analyse(otherSide, 0)) == PieceLayoutSlopes.NO_FIT, "slope: matching neither way stays rejected");
        // slopeOrient: the measured transform then the run's direction; placing with it climbs the right way.
        PieceLayout.Grid nativeZ = deck(3, 0, 0, 1, 1).turned(1);
        check(PieceLayoutSlopes.analyse(nativeZ.turned(PieceLayoutSlopes.slopeOrient(alongZ, 0, true)), 0).lowAtStart()
                && !PieceLayoutSlopes.analyse(nativeZ.turned(PieceLayoutSlopes.slopeOrient(alongZ, 0, false)), 0).lowAtStart()
                && PieceLayoutSlopes.analyse(nativeZ.turned(PieceLayoutSlopes.slopeOrient(alongZ, 1, true)), 1).lowAtStart()
                && !PieceLayoutSlopes.analyse(deck(3, 1, 1, 0, 0).turned(PieceLayoutSlopes.slopeOrient(down, 2, true)), 0).lowAtStart(), "slope: slopeOrient places the low end where asked");

        PieceLayoutSlopes.SlopeShape r1 = s, r2 = PieceLayoutSlopes.analyse(deck(3, 0, 1, 1, 2), 0);
        List<PieceLayoutSlopes.SlopeShape> set = List.of(r1, r2);
        int[] lens = {4, 4, 4, 4, 4, 4};
        boolean[] free = new boolean[6];
        // Δ == R: the low-side tile is swapped, low end toward the low neighbour; levels unchanged.
        var up = PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 0, 1, 1, 1}, lens, free, free, set);
        check(java.util.Arrays.equals(up.slope(), new int[]{-1, -1, 0, -1, -1, -1}) && up.lowFirst()[2] && java.util.Arrays.equals(up.lv(), new int[]{0, 0, 0, 1, 1, 1}), "swaps: a 1-step takes a rise-1 slope on its low side");
        var dn = PieceLayoutSlopes.slopeSwaps(new int[]{1, 1, 1, 0, 0, 0}, lens, free, free, set);
        check(java.util.Arrays.equals(dn.slope(), new int[]{-1, -1, -1, 0, -1, -1}) && !dn.lowFirst()[3], "swaps: going down, the slope's low end faces the far end");
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 0, 1, 1, 1}, new int[]{4, 4, 5, 4, 4, 4}, free, free, set).slope(), new int[]{-1, -1, -1, -1, -1, -1}), "swaps: a slope only replaces a tile of its length");
        // Δ = 2: two rise-1 slopes (gentler) beat one rise-2 slope; the stack climbs.
        var two = PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 0, 2, 2, 2}, lens, free, free, set);
        check(java.util.Arrays.equals(two.slope(), new int[]{-1, 0, 0, -1, -1, -1}) && java.util.Arrays.equals(two.lv(), new int[]{0, 0, 1, 2, 2, 2}), "swaps: Δ 2 stacks two gentle slopes " + java.util.Arrays.toString(two.slope()));
        // With room for one tile only, the single steeper slope.
        var one = PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 0, 2, 2, 2}, lens, new boolean[]{false, true, false, false, false, false}, free, set);
        check(java.util.Arrays.equals(one.slope(), new int[]{-1, -1, 1, -1, -1, -1}), "swaps: a locked tile caps the stack; the single steeper slope fills in");
        var three = PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 0, 0, 3, 3}, lens, free, free, List.of(r1));
        check(java.util.Arrays.equals(three.slope(), new int[]{-1, 0, 0, 0, -1, -1}) && java.util.Arrays.equals(three.lv(), new int[]{0, 0, 1, 2, 3, 3}), "swaps: a stack of 3");
        boolean[] free7 = new boolean[7];
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 0, 0, 0, 4, 4}, new int[]{4, 4, 4, 4, 4, 4, 4}, free7, free7, List.of(r1)).slope(), new int[]{-1, -1, -1, -1, -1, -1, -1}), "swaps: 4 slopes are never stacked");
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 0, 3, 3, 3}, lens, free, free, List.of(r2)).slope(), new int[]{-1, -1, -1, -1, -1, -1}), "swaps: Δ ≠ any sum of rises keeps the step");
        // Locked (a hand step, built, a cap): the step stays.
        boolean[] free3 = new boolean[3];
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 1, 1}, new int[]{4, 4, 4}, new boolean[]{true, false, false}, free3, set).slope(), new int[]{-1, -1, -1}), "swaps: a locked tile is never swapped");
        // A joint re-levels its neighbours afterwards: no slope may end against one (high tile or the tile past the low end).
        boolean[] free4 = new boolean[4];
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1}, new int[]{4, 4, 4}, free3, new boolean[]{false, false, true}, set).slope(), new int[]{-1, -1, -1}), "swaps: no slope up to a joint's seam tile");
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 1}, new int[]{4, 4, 4, 4}, free4, new boolean[]{true, false, false, false}, set).slope(), new int[]{-1, -1, -1, -1}), "swaps: no slope down onto a joint's seam tile");
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 1}, new int[]{4, 4, 4, 4}, free4, new boolean[]{false, false, false, true}, set).slope(), new int[]{-1, 0, -1, -1}), "swaps: a joint further on doesn't matter");
        // A one-tile bump keeps both steps; a two-tile plateau takes a slope each side.
        boolean[] free5 = new boolean[5];
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 0, 0}, new int[]{4, 4, 4, 4, 4}, free5, free5, set).slope(), new int[]{-1, -1, -1, -1, -1}), "swaps: an up-then-down bump keeps its steps");
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 1, 0, 0}, lens, free, free, set).slope(), new int[]{-1, 0, -1, -1, 0, -1}), "swaps: a plateau of two takes a slope each side");
        // A steady grade is one continuous climb, either way.
        int[] four = {4, 4, 4, 4, 4};
        var stair = PieceLayoutSlopes.slopeSwaps(new int[]{0, 1, 2, 3, 4}, four, free5, free5, List.of(r1));
        check(java.util.Arrays.equals(stair.slope(), new int[]{0, 0, 0, 0, -1}) && stair.lowFirst()[0] && stair.lowFirst()[3], "swaps: a steady grade climbs without a break " + java.util.Arrays.toString(stair.slope()));
        var stairDown = PieceLayoutSlopes.slopeSwaps(new int[]{4, 3, 2, 1, 0}, four, free5, free5, List.of(r1));
        check(java.util.Arrays.equals(stairDown.slope(), new int[]{-1, 0, 0, 0, 0}) && !stairDown.lowFirst()[1] && !stairDown.lowFirst()[4], "swaps: and descends the same way");
        // A valley: slopes going opposite ways need a plain tile between them, else neither (symmetric).
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{1, 0, 0, 1}, new int[]{4, 4, 4, 4}, free4, free4, set).slope(), new int[]{-1, -1, -1, -1}), "swaps: a two-tile valley keeps both steps");
        var valley = PieceLayoutSlopes.slopeSwaps(new int[]{1, 0, 0, 0, 1}, four, free5, free5, set);
        check(java.util.Arrays.equals(valley.slope(), new int[]{-1, 0, -1, 0, -1}) && !valley.lowFirst()[1] && valley.lowFirst()[3], "swaps: a three-tile valley takes a slope each side");
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 1}, new int[]{4, 4, 4, 4}, free4, free4, List.of()).slope(), new int[]{-1, -1, -1, -1}), "swaps: a set without slopes is unchanged");
        // Stage 2: a shorter slope plus a straight of the rest fills a longer tile (only with such a straight).
        int[] eights = {8, 8, 8, 8};
        var split = PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 1}, eights, free4, free4, List.of(r1), new int[]{4, 8});
        check(java.util.Arrays.equals(split.slope(), new int[]{-1, 0, -1, -1}) && split.filler()[1] == 4 && split.filler()[0] == 0, "swaps: a 4-long slope and a 4-long straight share an 8 tile");
        check(java.util.Arrays.equals(PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 1}, eights, free4, free4, List.of(r1), new int[]{8}).slope(), new int[]{-1, -1, -1, -1}), "swaps: no straight of the rest, no split");
        // The longer slope is gentler: a 6-long one (filler 2) beats a 4-long one (filler 4).
        PieceLayoutSlopes.SlopeShape r1long = PieceLayoutSlopes.analyse(deck(3, 0, 0, 0, 1, 1, 1), 0);
        var longer = PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 1}, eights, free4, free4, List.of(r1, r1long), new int[]{2, 4});
        check(longer.slope()[1] == 1 && longer.filler()[1] == 2, "swaps: the longest slope that fits wins " + java.util.Arrays.toString(longer.slope()));
        var again = PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 0, 2, 2, 2}, lens, free, free, set);
        check(java.util.Arrays.equals(again.slope(), two.slope()) && java.util.Arrays.equals(again.lv(), two.lv()), "swaps: deterministic");
        // A cap's seam tile (cap locked, its neighbour free) takes a slope whose low end meets the cap's deck.
        var capped = PieceLayoutSlopes.slopeSwaps(new int[]{0, 0, 1, 1}, new int[]{3, 4, 4, 4}, new boolean[]{true, false, false, false}, free4, set);
        check(java.util.Arrays.equals(capped.slope(), new int[]{-1, 0, -1, -1}) && capped.lowFirst()[1] && capped.lv()[1] == capped.lv()[0],
                "swaps: the tile next to a cap slopes from the cap's level " + java.util.Arrays.toString(capped.slope()));
        check(clampOk(clamp(capped.lv(), new int[]{0, 1, 0}, new boolean[]{true, false, false, false}).lv(), new int[]{0, 1, 0})
                && java.util.Arrays.equals(clamp(capped.lv(), new int[]{0, 1, 0}, new boolean[]{true, false, false, false}).lv(), capped.lv()),
                "climb: a cap and its slope stay as they are");
        climbChecks();
        coverChecks();
    }

    /** @return no seam of {@code lv} steps more than 1 past what its slope covers */
    private static boolean clampOk(int[] lv, int[] seam) {
        for (int i = 0; i + 1 < lv.length; i++) if (Math.abs(lv[i + 1] - lv[i] - seam[i]) > 1) return false;
        return true;
    }

    /** {@link PieceLayout#clampClimb}: no road seam steps over one block. */
    private static void climbChecks() {
        int[] two = clamp(new int[]{0, 2}, new int[1], new boolean[2]).lv();
        check(clampOk(two, new int[1]) && java.util.Arrays.equals(two, new int[]{1, 2}), "climb: 0,2 leaves no 2-block step (tie raised) " + java.util.Arrays.toString(two));
        int[] wall = clamp(new int[]{0, 3, 3, 3}, new int[3], new boolean[4]).lv();
        check(java.util.Arrays.equals(wall, new int[]{0, 1, 2, 3}), "climb: 0,3,3,3 spreads, its ends on their ground " + java.util.Arrays.toString(wall));
        int[] mid = clamp(new int[]{0, 0, 0, 3, 3, 3}, new int[5], new boolean[6]).lv();
        check(java.util.Arrays.equals(mid, new int[]{0, 1, 1, 2, 3, 3}), "climb: a terrace mid-run is half raised, half cut " + java.util.Arrays.toString(mid));
        var steep = clamp(new int[]{0, 3, 6}, new int[2], new boolean[3]);
        check(clampOk(steep.lv(), new int[2]) && steep.steep() == 0, "climb: too steep for its ends: seams still walkable, the lip flagged " + java.util.Arrays.toString(steep.lv()) + " at " + steep.steep());
        int[] flat = {4, 5, 5, 4, 3, 3};
        check(java.util.Arrays.equals(clamp(flat, new int[5], new boolean[6]).lv(), flat), "climb: steps of 1 are left as they are");
        // A joint pins its end tile: the climb spreads away from it (raising toward a high joint, cutting from a low one).
        int[] hiJoint = clamp(new int[]{5, 2, 2, 2}, new int[3], new boolean[]{true, false, false, false}).lv();
        check(java.util.Arrays.equals(hiJoint, new int[]{5, 4, 3, 2}), "climb: a joint raised above the run spreads down from it " + java.util.Arrays.toString(hiJoint));
        int[] loJoint = clamp(new int[]{0, 3, 3, 3}, new int[3], new boolean[]{true, false, false, false}).lv();
        check(java.util.Arrays.equals(loJoint, new int[]{0, 1, 2, 3}), "climb: a low joint keeps its level, the run cuts down to it " + java.util.Arrays.toString(loJoint));
        // Too short to spread between two pins: still no step over 1 in the run, the lower pin raised.
        int[] tight = clamp(new int[]{0, 0, 4}, new int[2], new boolean[]{true, false, true}).lv();
        check(clampOk(tight, new int[2]) && tight[2] == 4, "climb: two pins too close keep no step over 1 " + java.util.Arrays.toString(tight));
        // A slope already covers its seam: its rise isn't a step; the plain seam past it is.
        int[] covered = clamp(new int[]{0, 0, 2, 2}, new int[]{0, 2, 0}, new boolean[4]).lv();
        check(java.util.Arrays.equals(covered, new int[]{0, 0, 2, 2}), "climb: a slope-covered seam is allowed " + java.util.Arrays.toString(covered));
        int[] past = clamp(new int[]{0, 0, 2, 4}, new int[]{0, 2, 0}, new boolean[4]).lv();
        check(clampOk(past, new int[]{0, 2, 0}) && past[3] - past[2] <= 1, "climb: the plain step past a slope is clamped " + java.util.Arrays.toString(past));
        int[] rough = {3, 0, 4, 1, 1, 6, 2, 2, 0};
        boolean[] pins = {false, false, false, true, false, false, false, false, true};
        int[] r1 = clamp(rough, new int[8], pins).lv(), r2 = clamp(rough.clone(), new int[8], pins.clone()).lv();
        check(clampOk(r1, new int[8]) && java.util.Arrays.equals(r1, r2) && r1[3] == 1 && r1[8] == 0, "climb: rough ground, deterministic, pins kept " + java.util.Arrays.toString(r1));
        check(clamp(new int[]{0, 0, 4}, new int[2], new boolean[]{true, false, true}).steep() == 0, "climb: pins too close are flagged");
        // Free ends: within one block of their ground (no lip onto the road), shifted only as far as the climb needs.
        var lip = clamp(new int[]{4, 0, 0, 0}, new int[3], new boolean[4]);
        check(lip.steep() < 0 && Math.abs(lip.lv()[0] - 4) <= 1 && Math.abs(lip.lv()[3]) <= 1 && clampOk(lip.lv(), new int[3]), "climb: free ends stay within 1 of their ground " + java.util.Arrays.toString(lip.lv()));
        // Caledonia's terraces (6 up over 5 tiles): plain, walkable with its ends 1 off; with rise-2 slopes, shaped to 2-steps
        // first, swapped, then clamped: every seam a slope, both ends on their ground.
        int[] hill = {65, 68, 71, 71, 71};
        var plain = clamp(hill, new int[4], new boolean[5]);
        check(plain.steep() < 0 && java.util.Arrays.equals(plain.lv(), new int[]{66, 67, 68, 69, 70}), "climb: 6 over 5 walks plain, each end 1 off its ground " + java.util.Arrays.toString(plain.lv()));
        var over = clamp(new int[]{65, 68, 72, 72, 72}, new int[4], new boolean[5]);
        check(over.steep() == 0 && clampOk(over.lv(), new int[4]), "climb: 7 over 5 with no slopes is flagged at a free end, its seams still walkable " + java.util.Arrays.toString(over.lv()));
        boolean[] none = new boolean[5], ends = {true, false, false, false, true};
        PieceLayoutSlopes.SlopeShape rise2 = PieceLayoutSlopes.analyse(deck(3, 0, 1, 1, 2), 0);
        int[] shaped = PieceLayoutHeights.clampClimb(hill, new int[4], none, hill, ends, neg(any(5)), any(5), rise2.rise()).lv();
        var sw = PieceLayoutSlopes.slopeSwaps(shaped, new int[]{4, 4, 4, 4, 4}, none, none, List.of(rise2));
        int[] seam = new int[4];
        for (int q = 0; q < 5; q++)
            if (sw.slope()[q] >= 0 && sw.lowFirst()[q] && q < 4) seam[q] = rise2.rise();
            else if (sw.slope()[q] >= 0 && q > 0) seam[q - 1] = -rise2.rise();
        var fitted = PieceLayoutHeights.clampClimb(sw.lv(), seam, none, hill, ends, neg(any(5)), any(5), 1);
        check(fitted.steep() < 0 && fitted.lv()[0] == 65 && fitted.lv()[4] == 71 && clampOk(fitted.lv(), seam)
                        && java.util.Arrays.equals(sw.slope(), new int[]{0, 0, 0, -1, -1}),
                "climb: swap, clamp, swap fits 6 over 5 with rise-2 slopes " + java.util.Arrays.toString(shaped) + " " + java.util.Arrays.toString(sw.slope()) + " " + java.util.Arrays.toString(fitted.lv()));
        int[] cliff = {0, 9};
        int[] cliffShaped = PieceLayoutHeights.clampClimb(cliff, new int[1], new boolean[2], cliff, new boolean[]{true, true}, neg(any(2)), any(2), rise2.rise()).lv();
        check(PieceLayoutHeights.clampClimb(cliffShaped, new int[1], new boolean[2], cliff, new boolean[]{true, true}, neg(any(2)), any(2), 1).steep() >= 0, "climb: too steep even with slopes is flagged");
    }

    /** {@link PieceLayout#clampClimb} at a walking step, each end not pinned free on its own level as ground. */
    private static PieceLayoutHeights.Clamp clamp(int[] lv, int[] seam, boolean[] fixed) {
        boolean[] free = new boolean[lv.length];
        free[0] = !fixed[0];
        free[lv.length - 1] = !fixed[lv.length - 1];
        return PieceLayoutHeights.clampClimb(lv, seam, fixed, lv, free, neg(any(lv.length)), any(lv.length), 1);
    }

    /** @return n tiles with no cut / raise limit */
    private static int[] any(int n) {
        int[] a = new int[n];
        java.util.Arrays.fill(a, PieceLayoutHeights.ANY);
        return a;
    }

    private static int[] neg(int[] a) {
        int[] out = a.clone();
        for (int i = 0; i < a.length; i++) out[i] = -a[i];
        return out;
    }

    /** @return per tile {@code base[i] + d} */
    private static int[] plus(int[] base, int d) {
        int[] out = base.clone();
        for (int i = 0; i < base.length; i++) out[i] += d;
        return out;
    }

    /** {@link PieceLayout#cover}: a piece is never raised past its foundation nor cut past its air. */
    private static void coverChecks() {
        // One layer (the deck in the surface layer, ground + 1): rests on the land raised 1, can't cut (no air above it).
        int[] one = new int[4 * 3];
        java.util.Arrays.fill(one, 1);
        check(java.util.Arrays.equals(PieceLayoutHeights.cover(new PieceLayout.Grid(4, 1, 3, one, -1)), new int[]{0, 1}), "cover: a one-layer piece: cut 0, raise 1");
        // Solid layers 0-2, the deck in the surface layer 2, two layers of pasted air above: raise 3, cut 2.
        int[] deep = new int[4 * 5 * 3];
        for (int i = 0; i < deep.length; i++) deep[i] = i < 4 * 3 * 3 ? 1 : PieceLayout.Grid.AIR;
        check(java.util.Arrays.equals(PieceLayoutHeights.cover(new PieceLayout.Grid(4, 5, 3, deep, 1)), new int[]{2, 3}), "cover: a foundation and air above");
        // Air substituted (0) above: nothing clears the hill.
        int[] sub = deep.clone();
        for (int i = 4 * 3 * 3; i < sub.length; i++) sub[i] = 0;
        check(PieceLayoutHeights.cover(new PieceLayout.Grid(4, 5, 3, sub, 1))[0] == 0, "cover: substitution above never cuts");
        // A terrace of 3 under one-layer pieces: never beyond their cover; with no way within it, flagged.
        int[] hill = {0, 0, 0, 0, 3, 3, 3, 3};
        boolean[] none = new boolean[8], ends = {true, false, false, false, false, false, false, true};
        var thin = PieceLayoutHeights.clampClimb(hill, new int[7], none, hill, ends, hill, plus(hill, 1), 1);
        check(thin.steep() >= 0, "cover: one-layer pieces can't climb 3 walkably: flagged " + java.util.Arrays.toString(thin.lv()));
        var footed = PieceLayoutHeights.clampClimb(hill, new int[7], none, hill, ends, hill, plus(hill, 2), 1);
        boolean inside = footed.steep() < 0;
        for (int i = 0; i < 8; i++) inside &= footed.lv()[i] >= hill[i] && footed.lv()[i] <= hill[i] + 2;
        check(inside && clampOk(footed.lv(), new int[7]), "cover: a 1-layer foundation is raised at most 2, never cut " + java.util.Arrays.toString(footed.lv()));
        // The land a road piece clears: a ridge across it counts, a trunk at one side doesn't.
        java.util.function.IntBinaryOperator ridge = (x, z) -> x >= 3 && x <= 5 ? 74 : 73, trunk = (x, z) -> x == 4 && z <= 1 ? 80 : 73;
        int[] wide = {0, 0, 11, 4};
        check(PieceLayoutHeights.land(ridge, wide, true) == 74 && PieceLayoutHeights.land(trunk, wide, true) == 73, "land: a ridge counts, a trunk doesn't");
        check(PieceLayoutHeights.land((x, z) -> ridge.applyAsInt(z, x), new int[]{0, 0, 4, 11}, false) == 74, "land: along z too");
        // Cut 1: 72 under a ridge at 74 left a roof (the buried Shogun avenue); 73 clears it. Cut 0: up to the ridge.
        check(java.util.Arrays.equals(PieceLayoutHeights.bounds(73, 74, new int[]{1, 3}), new int[]{73, 76})
                && java.util.Arrays.equals(PieceLayoutHeights.bounds(70, 74, new int[]{0, 1}), new int[]{74, 74})
                && java.util.Arrays.equals(PieceLayoutHeights.bounds(70, 69, new int[]{1, 2}), new int[]{69, 72}), "bounds: never below land it can't clear");
        // The same in a run: the piece under the ridge and its neighbours stay walkable.
        int[] bg = {71, 71, 73, 72, 71}, bl = {71, 71, 74, 72, 71}, bmin = new int[5], bmax = new int[5];
        for (int i = 0; i < 5; i++) {
            bmin[i] = PieceLayoutHeights.bounds(bg[i], bl[i], new int[]{1, 3})[0];
            bmax[i] = PieceLayoutHeights.bounds(bg[i], bl[i], new int[]{1, 3})[1];
        }
        var under = PieceLayoutHeights.clampClimb(bg, new int[4], new boolean[5], bg, new boolean[]{true, false, false, false, true}, bmin, bmax, 1);
        check(under.steep() < 0 && under.lv()[2] >= 73 && clampOk(under.lv(), new int[4]), "bounds: no roof left over the deck " + java.util.Arrays.toString(under.lv()));
        // One spot too steep for thin pieces: flagged there, the rest of the road still never buried.
        int[] og = {0, 1, 2, 2, 2, 3}, ol = {0, 4, 2, 3, 2, 3};
        var one1 = PieceLayoutHeights.clampClimb(og, new int[5], new boolean[6], og, new boolean[]{true, false, false, false, false, true}, ol, plus(ol, 1), 1);
        check(one1.steep() >= 0 && one1.lv()[3] >= 3 && clampOk(one1.lv(), new int[5]), "cover: one steep spot doesn't bury the rest " + java.util.Arrays.toString(one1.lv()) + " " + one1.steep());
        // A gentle grade under one-layer pieces (bounds from each piece's own Follow level): left as it is, not flagged.
        int[] gentle = {0, 1, 1, 2, 3, 3, 4};
        boolean[] ends7 = {true, false, false, false, false, false, true};
        var easy = PieceLayoutHeights.clampClimb(gentle, new int[6], new boolean[7], gentle, ends7, gentle, plus(gentle, 1), 1);
        check(easy.steep() < 0 && java.util.Arrays.equals(easy.lv(), gentle), "cover: a gentle grade of thin pieces is left alone, unflagged " + java.util.Arrays.toString(easy.lv()));
    }

    /** {@code g} with the given cells' tops half a block down (bottom slabs): {x, y} pairs, across the whole width. */
    private static PieceLayout.Grid slabs(PieceLayout.Grid g, int[][] cells) {
        boolean[] half = new boolean[g.ids().length];
        for (int[] c : cells) for (int z = 0; z < g.sz(); z++) half[(c[1] * g.sz() + z) * g.sx() + c[0]] = true;
        return new PieceLayout.Grid(g.sx(), g.sy(), g.sz(), g.ids(), g.ground(), g.hidden(), half);
    }

    /** A road piece {@code deck.length} long and {@code width} wide along x: each slice solid from y 0 to its deck. */
    private static PieceLayout.Grid deck(int width, int... deck) {
        int[][] boxes = new int[deck.length][];
        int top = 0;
        for (int x = 0; x < deck.length; x++) {
            boxes[x] = new int[]{x, 0, 0, x, deck[x], width - 1};
            top = Math.max(top, deck[x]);
        }
        return blocks(deck.length, top + 3, width, boxes, 0);
    }

    /** A grid of {@code sx x sy x sz} with one solid box {x0, y0, z0, x1, y1, z1} (inclusive) of block 1; {@code ground} is its ground layer. */
    private static PieceLayout.Grid block(int sx, int sy, int sz, int x0, int y0, int y1, int z0, int ground) {
        return blocks(sx, sy, sz, new int[][]{{0, y0, z0, sx - 1, y1, sz - 1}}, ground);
    }

    private static PieceLayout.Grid blocks(int sx, int sy, int sz, int[][] boxes, int ground) {
        int[] ids = new int[sx * sy * sz];
        for (int[] b : boxes)
            for (int y = b[1]; y <= b[4]; y++)
                for (int z = b[2]; z <= b[5]; z++)
                    for (int x = b[0]; x <= b[3]; x++) ids[(y * sz + z) * sx + x] = 1;
        return new PieceLayout.Grid(sx, sy, sz, ids, ground);
    }

    /** A flat 60 x 30 grid (ground 64) for the route cases. */
    /** Route ends on or beside a hut: pulled out in front of its door for each facing, else to an open side, else refused. */
    private static void routeEnds() {
        java.util.function.BiPredicate<Integer, Integer> all = (x, z) -> true;
        // A 5 x 9 hut over x 10..14, z 20..28, its door mid-side; half width 2, so the end sits 3 cells out.
        int[][] doors = {{0, 24}, {1, 12}, {2, 23}, {3, 13}};
        int[][] want = {{17, 24}, {12, 31}, {7, 23}, {13, 17}};
        for (int f = 0; f < 4; f++) {
            List<int[]> hut = List.<int[]>of(new int[]{10, 20, 14, 28, doors[f][0], doors[f][1]});
            int[] e = Route.pullOut(new int[]{12, 24}, hut, 2, all);
            check(java.util.Arrays.equals(e, want[f]), "route end inside a hut facing " + f + ": in front of its door (" + java.util.Arrays.toString(e) + ")");
            // On its front step (beside the box, within the road's half width): the same cell.
            int[] step = Route.doorCell(hut.get(0), f, doors[f][1], 1);
            check(java.util.Arrays.equals(Route.pullOut(new int[]{step[0], step[1]}, hut, 2, all), want[f]), "route end on a hut's step facing " + f + ": in front of its door");
        }
        // No door known: the nearest side; a neighbour in front of the door: slides along the side.
        List<int[]> plain = List.<int[]>of(new int[]{10, 20, 14, 28, -1, 0});
        check(java.util.Arrays.equals(Route.pullOut(new int[]{11, 22}, plain, 2, all), new int[]{7, 22}), "route end in a doorless box: out of its nearest side");
        List<int[]> two = List.of(new int[]{10, 20, 14, 28, 1, 12}, new int[]{8, 30, 12, 34, -1, 0});
        int[] slid = Route.pullOut(new int[]{12, 24}, two, 2, all);
        check(slid != null && slid[1] == 31 && slid[0] - 2 > 12, "route end: a neighbour in front of the door slides it along (" + java.util.Arrays.toString(slid) + ")");
        // Away from any box: unchanged; outside the border it stays put (the search refuses it), boxed in by it: refused.
        check(java.util.Arrays.equals(Route.pullOut(new int[]{40, 40}, plain, 2, all), new int[]{40, 40}), "route end in the open: unchanged");
        java.util.function.BiPredicate<Integer, Integer> claim = (x, z) -> x >= 9 && x < 16 && z >= 17 && z < 32;
        check(Route.pullOut(new int[]{12, 24}, plain, 2, claim) == null, "route end in a hut against the border: refused");
        Route.Grid g = routeGrid();
        for (int z = 0; z < 30; z++) for (int x = 40; x < 60; x++) g.flags()[g.at(x, z)] |= Route.BLOCKED;
        check("blocked".equals(Route.find(g, routeParams(new int[]{4, 15}, new int[]{50, 15}, 256, false, List.of(), java.util.Set.of()), () -> false).fail()),
                "route end outside the border: refused (blocked)");
        // A kept (door) end never moves: a one-segment route trims the other end; straights of 4 with caps of 1: 32 cells leave 2 over.
        int[] door = {4, 15}, far = {35, 15};
        for (boolean keepS : new boolean[]{true, false})
            for (boolean keepE : new boolean[]{true, false}) {
                Route.Params kp = new Route.Params(door, far, 1, new int[]{4}, 1, 1, 2, 256, Route.TURN, Route.SLOPE, Route.STEEP, false, 0, Route.BRIDGE, List.of(),
                        Route.AVOID, java.util.Set.of(), java.util.Set.of(), true, true, keepS, keepE);
                Route.Result kr = Route.find(routeGrid(), kp, () -> false);
                List<int[]> kpts = kr.points();
                boolean ok = kr.fail() == null && (!keepS || java.util.Arrays.equals(kpts.get(0), door)) && (!keepE || java.util.Arrays.equals(kpts.get(kpts.size() - 1), far));
                check(ok, "route kept ends (start " + keepS + ", end " + keepE + "): a kept end stays put (" + (kr.fail() == null ? Route.cells(kpts).size() : kr.fail()) + ")");
            }
        Route.Params trimmed = new Route.Params(door, far, 1, new int[]{4}, 1, 1, 2, 256, Route.TURN, Route.SLOPE, Route.STEEP, false, 0, Route.BRIDGE, List.of(),
                Route.AVOID, java.util.Set.of(), java.util.Set.of(), true, true, true, false);
        List<int[]> tp = Route.find(routeGrid(), trimmed, () -> false).points();
        check(tp.size() == 2 && tp.get(1)[0] < far[0], "route kept start: the leftover is trimmed off the far end (" + tp.get(1)[0] + ")");
        routeHutToStreet();
        routeNoCorner();
    }

    /**
     * The showcase case: a Builder's Hut (x 10..16, z -76..-61, door east at z -64) and a street (40,-62)->(19,-62) ending
     * beside it; Colonial roads (5 wide, straights 8 / 4, corner reach 3). Its door cell is on the street's surface: refused
     * as touching (it used to loop ~60 blocks round the hut); a street further out is reached within twice the distance.
     */
    private static void routeHutToStreet() {
        int x0 = 0, z0 = -100, w = 60, h = 60;
        int[] gr = new int[w * h];
        java.util.Arrays.fill(gr, 70);
        Route.Grid g = new Route.Grid(x0, z0, w, h, gr, new byte[w * h]);
        for (int z = -76; z <= -61; z++) for (int x = 10; x <= 16; x++) g.flags()[g.at(x, z)] |= Route.BLOCKED;
        for (int z = -64; z <= -60; z++) for (int x = 19; x <= 42; x++) g.flags()[g.at(x, z)] |= Route.ROAD;
        int[] hut = {10, -76, 16, -61, 0, -64};
        int[] door = Route.pullOut(new int[]{17, -64}, List.of(hut), 2, (x, z) -> true);
        check(java.util.Arrays.equals(door, new int[]{19, -64}), "route hut->street: the step pulls to the door cell (" + java.util.Arrays.toString(door) + ")");
        Route.Params p = new Route.Params(door, new int[]{19, -62}, 2, new int[]{8, 4}, 0, 3, 3, 256, Route.TURN, Route.SLOPE, Route.STEEP, false, 0, Route.BRIDGE,
                List.of(), Route.AVOID, java.util.Set.of(), java.util.Set.of(2), true, false, true, false);
        Route.Result r = Route.find(g, p, () -> false);
        check("touching".equals(r.fail()), "route hut->street: a door cell on the street's surface is refused as touching (" + r.fail() + ", " + r.length() + " blocks)");
        // Within a road's width but in line and long enough for a straight: a spur, not "touching"; off line: touching.
        Route.Params spur = new Route.Params(new int[]{10, 15}, new int[]{13, 15}, 2, new int[]{4}, 0, 0, 2, 256, Route.TURN, Route.SLOPE, Route.STEEP, false, 0,
                Route.BRIDGE, List.of(), Route.AVOID, java.util.Set.of(), java.util.Set.of(), true, true);
        Route.Result sr = Route.find(routeGrid(), spur, () -> false);
        check(sr.fail() == null && sr.points().size() == 2, "route: an in-line 4-cell spur within a road's width is routed (" + sr.fail() + ")");
        Route.Params off = new Route.Params(new int[]{10, 15}, new int[]{12, 17}, 2, new int[]{4}, 0, 0, 2, 256, Route.TURN, Route.SLOPE, Route.STEEP, false, 0,
                Route.BRIDGE, List.of(), Route.AVOID, java.util.Set.of(), java.util.Set.of(), true, true);
        check("touching".equals(Route.find(routeGrid(), off, () -> false).fail()), "route: an offset pair within a road's width is refused as touching");
        // A street end 14 out and 12 aside (its arm east): a direct route, at most twice the Manhattan distance, clear of the hut.
        int[] end = {33, -52};
        Route.Grid g2 = new Route.Grid(x0, z0, w, h, gr, new byte[w * h]);
        for (int z = -76; z <= -61; z++) for (int x = 10; x <= 16; x++) g2.flags()[g2.at(x, z)] |= Route.BLOCKED;
        for (int z = -54; z <= -50; z++) for (int x = 33; x <= 55; x++) g2.flags()[g2.at(x, z)] |= Route.ROAD;
        Route.Params p2 = new Route.Params(door, end, 2, new int[]{8, 4}, 0, 3, 3, 256, Route.TURN, Route.SLOPE, Route.STEEP, false, 0, Route.BRIDGE,
                List.of(), Route.AVOID, java.util.Set.of(), java.util.Set.of(2), true, false, true, false);
        Route.Result r2 = Route.find(g2, p2, () -> false);
        int man = Math.abs(end[0] - door[0]) + Math.abs(end[1] - door[1]);
        check(r2.fail() == null && r2.length() <= 2 * man && !routeTouches(r2, g2, Route.BLOCKED, 2),
                "route hut->street: a nearby street is reached directly (" + r2.fail() + ", " + r2.length() + " blocks for " + man + ")");
    }

    /**
     * Sets without a corner piece (Sword and Kingdom's 7-lane road: one 33-long, 7-wide straight): the earlier segment fills
     * the corner square, so one between two corners is its pieces plus one cell. Ends too close for the pieces looped
     * back over the route's own start; a route never meets itself.
     */
    private static void routeNoCorner() {
        int found = 0;
        for (int[] c : new int[][]{{7, 33, 3}, {3, 4, 1}, {4, 6, 2}, {5, 15, 2}})
            for (int[] by : new int[][]{{36, 28}, {28, 36}, {20, 9}, {60, 40}, {13, 50}, {36, 0}}) {
                int m = 40, w = by[0] + 2 * m + 1, h = by[1] + 2 * m + 1;
                int[] gr = new int[w * h], s = {m, m}, t = {m + by[0], m + by[1]};
                java.util.Arrays.fill(gr, 64);
                Route.Params p = new Route.Params(s, t, c[2], new int[]{c[1]}, 0, 0, 0, 256, Route.TURN, Route.SLOPE, Route.STEEP, false, 0, Route.BRIDGE,
                        List.of(), Route.AVOID, java.util.Set.of(), java.util.Set.of(), true, true);
                Route.Result r = Route.find(new Route.Grid(0, 0, w, h, gr, new byte[w * h]), p, () -> false);
                if (r.fail() != null) continue;
                found++;
                List<int[]> pts = r.points();
                String what = "route without a corner piece (" + c[0] + " wide, " + c[1] + " long, " + by[0] + "x" + by[1] + "): ";
                for (int k = 0; k + 1 < pts.size(); k++) {
                    int cells = com.volcanicmg.mccitybuilder.planner.LineSnap.length(pts.get(k), pts.get(k + 1)) + 1;
                    int run = cells - (k == 0 ? 0 : c[2] + 1) - (k + 2 == pts.size() ? 0 : -c[2]);
                    check(run > 0 && run % c[1] == 0, what + "segment " + k + " tiles exactly (" + run + ")");
                    for (int j = 0; j + 1 < k; j++) {
                        int[] a = pts.get(j), b = pts.get(j + 1), e = pts.get(k), f = pts.get(k + 1);
                        int dx = Math.max(Math.min(a[0], b[0]) - Math.max(e[0], f[0]), Math.min(e[0], f[0]) - Math.max(a[0], b[0]));
                        int dz = Math.max(Math.min(a[1], b[1]) - Math.max(e[1], f[1]), Math.min(e[1], f[1]) - Math.max(a[1], b[1]));
                        check(j + 2 == k && Math.signum(b[0] - a[0]) == Math.signum(f[0] - e[0]) && Math.signum(b[1] - a[1]) == Math.signum(f[1] - e[1]) || Math.max(dx, dz) > 2 * c[2],
                                what + "segments " + j + " and " + k + " stay apart (" + dx + ", " + dz + ")");
                    }
                }
            }
        check(found >= 12, "routes without a corner piece are found (" + found + ")");
    }

    private static Route.Grid routeGrid() {
        int w = 60, h = 30;
        int[] g = new int[w * h];
        java.util.Arrays.fill(g, 64);
        return new Route.Grid(0, 0, w, h, g, new byte[w * h]);
    }

    private static Route.Params routeParams(int[] s, int[] t, int maxLen, boolean bridges, List<List<int[]>> avoid, java.util.Set<Integer> banStart) {
        return new Route.Params(s, t, 1, new int[]{4}, 0, 0, 2, maxLen, Route.TURN, Route.SLOPE, Route.STEEP, bridges, 8, Route.BRIDGE, avoid, Route.AVOID,
                banStart, java.util.Set.of());
    }

    private static Route.Result route(Route.Grid g, int[] s, int[] t) {
        return Route.find(g, routeParams(s, t, 256, false, List.of(), java.util.Set.of()), () -> false);
    }

    /** Every segment of a route is on an axis and droppable; between corners it tiles exactly (corner reach 2, straights 4). */
    private static void routeValid(Route.Result r, Route.Params p, String what) {
        check(r.fail() == null && r.points().size() >= 2, what + ": found (" + r.fail() + ")");
        List<int[]> pts = r.points();
        check(java.util.Arrays.equals(pts.get(0), p.start()) && java.util.Arrays.equals(pts.get(pts.size() - 1), p.end()), what + ": starts and ends where asked");
        int total = 0;
        for (int k = 0; k + 1 < pts.size(); k++) {
            int[] a = pts.get(k), b = pts.get(k + 1);
            check(a[0] == b[0] || a[1] == b[1], what + ": segment " + k + " on an axis");
            int cells = LineSnap.length(a, b) + 1, o0 = k == 0 ? p.offStart() : p.corner(), o1 = k + 2 == pts.size() ? p.offEnd() : p.corner();
            total += cells - 1;
            check(LineSnap.canDrop(cells, PieceLayout.need(o0, o1, p.lens())), what + ": segment " + k + " long enough to drop (" + cells + ")");
            if (k + 2 < pts.size()) check(LineSnap.exact(cells, o0, o1, p.lens()), what + ": segment " + k + " tiles exactly (" + cells + ")");
            if (k > 0) {
                int[] o = pts.get(k - 1);
                check((o[0] == a[0]) != (a[0] == b[0]), what + ": point " + k + " is a turn");
            }
        }
        check(total == r.length() && total <= p.maxLen(), what + ": length " + total + " = " + r.length());
    }

    private static boolean routeTouches(Route.Result r, Route.Grid g, byte flag, int half) {
        for (int[] c : Route.cells(r.points()))
            for (int dz = -half; dz <= half; dz++)
                for (int dx = -half; dx <= half; dx++)
                    if (g.in(c[0] + dx, c[1] + dz) && (g.flags()[g.at(c[0] + dx, c[1] + dz)] & flag) != 0) return true;
        return false;
    }

    /** Auto-route ({@link Route}): the pure pathfinder over terrain snapshots. */
    private static void routes() {
        routeEnds();
        int[] s = {4, 15}, t = {50, 15};
        Route.Grid flat = routeGrid();
        Route.Result straight = route(flat, s, t);
        routeValid(straight, routeParams(s, t, 256, false, List.of(), java.util.Set.of()), "route straight");
        check(straight.points().size() == 2 && straight.length() == 46, "route straight: one segment on open ground");
        // A wall across the way with a gap at the top: around it, never through it (the road's half width included).
        Route.Grid wall = routeGrid();
        for (int z = 6; z < 30; z++) wall.flags()[wall.at(27, z)] = Route.BLOCKED;
        Route.Result around = route(wall, s, t);
        routeValid(around, routeParams(s, t, 256, false, List.of(), java.util.Set.of()), "route around an obstacle");
        check(!routeTouches(around, wall, Route.BLOCKED, 1) && around.points().size() >= 4, "route around an obstacle: clear of it, with turns");
        // A steep ridge (6 blocks) across the straight line with low ground round its end: the detour wins over the climb.
        Route.Grid ridge = routeGrid();
        for (int z = 8; z < 30; z++) for (int x = 24; x <= 30; x++) ridge.ground()[ridge.at(x, z)] = 70;
        Route.Result low = route(ridge, s, t);
        routeValid(low, routeParams(s, t, 256, false, List.of(), java.util.Set.of()), "route slope avoidance");
        boolean climbs = false;
        for (int[] c : Route.cells(low.points())) climbs |= ridge.ground()[ridge.at(c[0], c[1])] > 64;
        check(!climbs, "route slope avoidance: goes round the ridge");
        // A gentle rise (1 block per 6) is simply climbed: no detour for small steps.
        Route.Grid rise = routeGrid();
        for (int x = 0; x < 60; x++) for (int z = 0; z < 30; z++) rise.ground()[rise.at(x, z)] = 64 + x / 6;
        check(route(rise, s, t).points().size() == 2, "route slope: a gentle rise is climbed straight");
        // A river with a ford at the top: without bridges the route keeps to land; with them it crosses straight.
        Route.Grid river = routeGrid();
        for (int z = 6; z < 30; z++) for (int x = 26; x <= 29; x++) river.flags()[river.at(x, z)] = Route.WATER;
        Route.Result dry = route(river, s, t);
        routeValid(dry, routeParams(s, t, 256, false, List.of(), java.util.Set.of()), "route water detour");
        check(!routeTouches(dry, river, Route.WATER, 1), "route water detour: no cell over the river");
        Route.Params bp = routeParams(s, t, 256, true, List.of(), java.util.Set.of());
        Route.Result bridge = Route.find(river, bp, () -> false);
        routeValid(bridge, bp, "route bridge crossing");
        check(bridge.points().size() == 2 && routeTouches(bridge, river, Route.WATER, 0), "route bridge crossing: straight over the river");
        for (int[] c : bridge.points()) check((river.flags()[river.at(c[0], c[1])] & Route.WATER) == 0, "route bridge: no corner on water");
        Route.Params tooWide = new Route.Params(s, t, 1, new int[]{4}, 0, 0, 2, 256, Route.TURN, Route.SLOPE, Route.STEEP, true, 3, Route.BRIDGE, List.of(), Route.AVOID,
                java.util.Set.of(), java.util.Set.of());
        check(!routeTouches(Route.find(river, tooWide, () -> false), river, Route.WATER, 1), "route bridge: a river wider than the longest bridge is gone round");
        // Joining an existing road with a T: the end lies on the road's body (its cells are free near the ends only).
        Route.Grid roads = routeGrid();
        for (int x = 0; x < 60; x++) for (int z = 21; z <= 23; z++) roads.flags()[roads.at(x, z)] = Route.ROAD;
        int[] onRoad = {30, 22}, below = {30, 4};
        Route.Result tee = route(roads, below, onRoad);
        routeValid(tee, routeParams(below, onRoad, 256, false, List.of(), java.util.Set.of()), "route T onto a road");
        check(tee.points().size() == 2, "route T onto a road: straight onto its body");
        // Never along an existing road: between two cells beside it the route keeps off it.
        Route.Result along = route(roads, new int[]{4, 18}, new int[]{50, 18});
        check(along.fail() == null && !routeTouches(along, roads, Route.ROAD, 1), "route never runs along an existing road");
        // Leaving a road's end: not back along its arm.
        Route.Params ban = routeParams(new int[]{20, 10}, new int[]{4, 10}, 256, false, List.of(), java.util.Set.of(2));
        Route.Result turned = Route.find(flat, ban, () -> false);
        check(turned.fail() == null && turned.points().size() >= 3 && PieceLayout.dir(turned.points().get(0), turned.points().get(1)) != 2,
                "route: the first segment never leaves along a banned arm");
        // The maximum length: refused when the ends are farther apart; a detour that would need more is not found.
        check("too_far".equals(Route.find(flat, routeParams(s, t, 40, false, List.of(), java.util.Set.of()), () -> false).fail()), "route over the max length is refused");
        check(around.length() > 46 && Route.find(wall, routeParams(s, t, 50, false, List.of(), java.util.Set.of()), () -> false).fail() != null,
                "route: a detour longer than the max length isn't found");
        // Near the length limit a dearer but shorter way into a corner wins: only row 5 (bumpy, dear) reaches (20, 5) short
        // enough; the cheap way in round row 0 is 10 longer and leaves no room for the last leg (the length-only retry finds it).
        int[] lg = new int[30 * 20];
        java.util.Arrays.fill(lg, 64);
        Route.Grid tight = new Route.Grid(0, 0, 30, 20, lg, new byte[30 * 20]);
        for (int x = 1; x <= 9; x++) lg[tight.at(x, 5)] = x % 2 == 0 ? 66 : 64;
        for (int x = 0; x <= 19; x++) for (int z = 6; z <= 15; z++) tight.flags()[tight.at(x, z)] = Route.BLOCKED;
        Route.Params tp = new Route.Params(new int[]{0, 5}, new int[]{20, 15}, 0, new int[]{1}, 0, 0, 0, 30, Route.TURN, Route.SLOPE, Route.STEEP, false, 0,
                Route.BRIDGE, List.of(), Route.AVOID, java.util.Set.of(), java.util.Set.of());
        Route.Result tr = Route.find(tight, tp, () -> false);
        check(tr.fail() == null && tr.length() == 30 && tr.points().size() == 3 && java.util.Arrays.equals(tr.points().get(1), new int[]{20, 5}),
                "route near the length limit: the shorter, dearer way is found (" + tr.fail() + " " + tr.length() + ")");
        // The same with room to turn south from x = 15 on: several routes fit the limit; the retry shows the one with the fewest turns.
        Route.Grid roomy = new Route.Grid(0, 0, 30, 20, lg.clone(), new byte[30 * 20]);
        for (int x = 0; x <= 14; x++) for (int z = 6; z <= 15; z++) roomy.flags()[roomy.at(x, z)] = Route.BLOCKED;
        Route.Result rr = Route.find(roomy, tp, () -> false);
        check(rr.fail() == null && rr.length() == 30 && rr.points().size() == 3, "route near the length limit: the fewest turns among the routes that fit ("
                + rr.fail() + " " + rr.points().size() + " points)");
        // No route: a wall all the way across; an end on an obstacle.
        Route.Grid shut = routeGrid();
        for (int z = 0; z < 30; z++) shut.flags()[shut.at(27, z)] = Route.BLOCKED;
        check("no_route".equals(route(shut, s, t).fail()), "route: no way through");
        check("blocked".equals(route(wall, s, new int[]{27, 20}).fail()), "route: an end on an obstacle");
        // Try another: the earlier route's cells cost more, so a different one comes back.
        Route.Grid open = routeGrid();
        int[] a = {6, 4}, b = {46, 24};
        Route.Result one = route(open, a, b);
        Route.Params again = routeParams(a, b, 256, false, List.of(one.points()), java.util.Set.of());
        Route.Result two = Route.find(open, again, () -> false);
        routeValid(one, routeParams(a, b, 256, false, List.of(), java.util.Set.of()), "route L");
        routeValid(two, again, "route try another");
        check(!Route.same(one.points(), two.points()), "route try another gives a different path");
        // Free ends (a click on open ground): the end segments needn't tile, the route's ends move in by what is left over,
        // so every segment tiles exactly and the ends stay within a straight of the clicks.
        Route.Params free = new Route.Params(a, new int[]{47, 25}, 1, new int[]{4}, 1, 1, 2, 256, Route.TURN, Route.SLOPE, Route.STEEP, false, 8, Route.BRIDGE,
                List.of(), Route.AVOID, java.util.Set.of(), java.util.Set.of(), true, true);
        Route.Result fr = Route.find(open, free, () -> false);
        check(fr.fail() == null && fr.points().size() <= 3, "route free ends: found, at most one turn (" + fr.points().size() + ")");
        List<int[]> fp = fr.points();
        for (int k = 0; k + 1 < fp.size(); k++)
            check(LineSnap.exact(LineSnap.length(fp.get(k), fp.get(k + 1)) + 1, k == 0 ? 1 : 2, k + 2 == fp.size() ? 1 : 2, new int[]{4}), "route free ends: segment " + k + " tiles exactly");
        check(LineSnap.length(fp.get(0), a) < 4 && LineSnap.length(fp.get(fp.size() - 1), new int[]{47, 25}) < 4, "route free ends: within a straight of the clicks");
        // Cancel: the search stops.
        int[] big = new int[400 * 400];
        java.util.Arrays.fill(big, 64);
        Route.Grid huge = new Route.Grid(0, 0, 400, 400, big, new byte[400 * 400]);
        for (int z = 0; z < 399; z++) huge.flags()[huge.at(200, z)] = Route.BLOCKED;
        check("cancelled".equals(Route.find(huge, routeParams(new int[]{10, 10}, new int[]{390, 10}, 1024, false, List.of(), java.util.Set.of()), () -> true).fail()),
                "route: a cancelled search stops");
        check(java.util.Arrays.equals(Route.box(new int[]{10, 5}, new int[]{0, 20}, 4), new int[]{-4, 1, 19, 24}), "route box");
        // Short hops: a wall between two ends 6 apart forces a long way round, refused.
        Route.Grid hop = routeGrid();
        for (int x = 10; x <= 40; x++) hop.flags()[hop.at(x, 13)] = Route.BLOCKED;
        check("too_close".equals(route(hop, new int[]{25, 10}, new int[]{25, 16}).fail()), "route: a short hop the long way round is refused");
        check(Route.tooClose(new int[]{0, 0}, new int[]{6, 0}, 25) && !Route.tooClose(new int[]{0, 0}, new int[]{6, 0}, 24) && !Route.tooClose(new int[]{0, 0}, new int[]{8, 2}, 30)
                && !Route.tooClose(new int[]{0, 0}, new int[]{10, 0}, 60), "route: too close = under 10 apart and over 4x the distance (a door 8 round a corner routes)");
        check(Route.margin(new int[]{0, 0}, new int[]{200, 0}, 256, 48) == 32 && Route.margin(new int[]{0, 0}, new int[]{10, 0}, 256, 48) == 48, "route margin");
    }

    /** A T into a built road's body and a built T made a cross: the split, the refill lengths, the clash exemption, undo. */
    private static void builtTees() {
        // A built road 0..19 along X: four 5-long straights.
        Plan.Line road = new Plan.Line("road", 0, 0, 19, 0, "p", "f", 1, -1, false, false, false, Plan.FOLLOW, 0, Plan.NO_BASE, true);
        List<Plan.BuiltPiece> ps = new java.util.ArrayList<>();
        for (int k = 0; k < 4; k++) ps.add(new Plan.BuiltPiece(0, 0, 19, 0, "roads/s.blueprint", 0, 5 * k + 2, 64, 0, 5 * k, -2, 5 * k + 4, 2, "STRAIGHT"));
        java.util.Map<String, List<Plan.BuiltPiece>> built = new java.util.HashMap<>(java.util.Map.of(PlanBuilt.lineKey(0, 0, 19, 0), ps));
        List<Plan.Line> lines = new java.util.ArrayList<>(List.of(road));
        check(PlanBuilt.builtThrough(lines, new int[]{12, 0}, "road") == 0 && PlanBuilt.builtThrough(lines, new int[]{12, 0}, "wall") < 0
                && PlanBuilt.builtThrough(lines, new int[]{19, 0}, "road") < 0, "built T: a built body is found (not its end, not another tool)");
        check(PlanBuilt.splitBuilt(new java.util.ArrayList<>(lines), new java.util.HashMap<>(built), new int[]{12, 0}, l -> !l.tool().equals("road")) < 0, "built T: a refused segment isn't split");
        // Split at 12 (inside the third piece): both halves stay built, the pieces go by their centre, re-keyed.
        check(PlanBuilt.splitBuilt(lines, built, new int[]{12, 0}, l -> true) == 0, "built T: the body splits");
        check(lines.size() == 2 && lines.get(0).built() && lines.get(1).built() && lines.get(0).x1() == 12 && lines.get(1).x0() == 12, "built T: two built halves meet at the T");
        List<Plan.BuiltPiece> a = built.get(PlanBuilt.lineKey(0, 0, 12, 0)), b = built.get(PlanBuilt.lineKey(12, 0, 19, 0));
        check(a != null && b != null && a.size() == 3 && b.size() == 1 && !built.containsKey(PlanBuilt.lineKey(0, 0, 19, 0))
                && a.stream().allMatch(q -> q.x1() == 12) && b.get(0).bx0() == 15, "built T: each half keeps its pieces (" + a + " / " + b + ")");
        // Written and read back.
        java.util.Map<String, List<Plan.BuiltPiece>> back = PlanText.readBuilt(PlanText.write(List.of(), lines, java.util.Map.of(), built));
        check(back.get(PlanBuilt.lineKey(0, 0, 12, 0)).size() == 3 && back.get(PlanBuilt.lineKey(12, 0, 19, 0)).size() == 1, "built T: halves saved");
        // Never a half without pieces: a T in the last piece takes that piece to its side; one piece only: no T.
        java.util.Map<String, List<Plan.BuiltPiece>> b3 = new java.util.HashMap<>(java.util.Map.of(PlanBuilt.lineKey(0, 0, 19, 0), ps));
        List<Plan.Line> l3 = new java.util.ArrayList<>(List.of(road));
        check(PlanBuilt.splitBuilt(l3, b3, new int[]{17, 0}, l -> true) == 0 && b3.get(PlanBuilt.lineKey(0, 0, 17, 0)).size() == 3
                && b3.get(PlanBuilt.lineKey(17, 0, 19, 0)).size() == 1, "built T: in the last piece, that piece goes to the short half");
        java.util.Map<String, List<Plan.BuiltPiece>> b4 = new java.util.HashMap<>(java.util.Map.of(PlanBuilt.lineKey(0, 0, 19, 0), ps.subList(0, 1)));
        check(PlanBuilt.splitBuilt(new java.util.ArrayList<>(List.of(road)), b4, new int[]{2, 0}, l -> true) < 0, "built T: a one-piece road isn't split");
        // A built joint piece at the cell: no split.
        java.util.Map<String, List<Plan.BuiltPiece>> withJoint = new java.util.HashMap<>(java.util.Map.of(PlanBuilt.lineKey(0, 0, 19, 0), List.of(new Plan.BuiltPiece(0, 0, 19, 0, "roads/t.blueprint", 0, 7, 64, 0, 5, -2, 9, 2, "TEE"))));
        check(PlanBuilt.splitBuilt(new java.util.ArrayList<>(List.of(road)), withJoint, new int[]{7, 0}, l -> true) < 0, "built T: never through a built joint piece");
        // Undo: the halves become the whole again while their pieces are unchanged; not once a piece was replaced.
        List<Plan.Line> undone = PlanBuilt.rejoinBuilt(lines, built, road, ps);
        check(undone.size() == 1 && undone.get(0).equals(road) && built.get(PlanBuilt.lineKey(0, 0, 19, 0)) == ps && built.size() == 1, "built T: undo rejoins the halves");
        List<Plan.Line> again = new java.util.ArrayList<>(List.of(road));
        java.util.Map<String, List<Plan.BuiltPiece>> b2 = new java.util.HashMap<>(java.util.Map.of(PlanBuilt.lineKey(0, 0, 19, 0), ps));
        PlanBuilt.splitBuilt(again, b2, new int[]{12, 0}, l -> true);
        b2.put(PlanBuilt.lineKey(0, 0, 12, 0), b2.get(PlanBuilt.lineKey(0, 0, 12, 0)).subList(0, 2));
        check(PlanBuilt.rejoinBuilt(again, b2, road, ps) == again, "built T: a half that lost a piece (built T) stays split");
        // The refill: whole straights, the rest one crop; nothing left over, never a crop as long as a straight.
        for (int[] lens : new int[][]{{5}, {5, 3}, {9, 5}, {4}})
            for (int g = 1; g <= 12; g++) {
                int[] r = PieceLayout.refill(g, lens);
                int sum = 0, min = Integer.MAX_VALUE;
                for (int k = 0; k < r.length; k++) sum += r[k];
                for (int l : lens) min = Math.min(min, l);
                check(sum == g && r[r.length - 1] < min, "built T: refill of " + g + " with " + java.util.Arrays.toString(lens) + " = " + java.util.Arrays.toString(r));
            }
        check(java.util.Arrays.equals(PieceLayout.refill(10, new int[]{5}), new int[]{5, 5, 0}) && java.util.Arrays.equals(PieceLayout.refill(2, new int[]{5}), new int[]{2}),
                "built T: refill 10 = two straights, 2 = a crop");
        // The exemption: a T (two built arms, one new) or a cross (a built T and one new), one tool, one level; nothing else.
        check(PlanBuilt.replacesBuilt("TEE", 2, 1, true, true) && PlanBuilt.replacesBuilt("CROSS", 3, 1, true, true), "built T: T into a body and T made a cross replace");
        check(!PlanBuilt.replacesBuilt("TEE", 2, 1, false, true), "built T: another tool clashes");
        check(!PlanBuilt.replacesBuilt("TEE", 2, 1, true, false), "built T: another level clashes");
        check(!PlanBuilt.replacesBuilt("CORNER", 1, 1, true, true) && !PlanBuilt.replacesBuilt("TEE", 1, 2, true, true), "built T: a built end's joint keeps the end rule");
        check(!PlanBuilt.replacesBuilt("CROSS", 2, 2, true, true) && !PlanBuilt.replacesBuilt("TOWER", 2, 1, true, true), "built T: a straight across, a tower: clash");
        // T made a cross: three built arms at a built T piece; any new or other arm there, or no T piece: not that.
        Plan.Line s1 = road.between(0, 0, 12, 0), s2 = road.between(12, 0, 19, 0), n = new Plan.Line("road", 12, 0, 12, 12, "p", "f", 1, -1, false, false, false, Plan.FOLLOW, 0, Plan.NO_BASE, true);
        var tee = List.of(List.of(new Plan.BuiltPiece(12, 0, 12, 12, "roads/t.blueprint", 0, 12, 64, 0, 10, -2, 14, 2, "TEE")));
        var cross = List.of(List.of(new Plan.BuiltPiece(12, 0, 12, 12, "roads/x.blueprint", 0, 12, 64, 0, 10, -2, 14, 2, "CROSS")));
        int[] c = {12, 0};
        check(PlanBuilt.teeUpgrade(List.of(s1, s2, n), tee, c, "road"), "built T: a built T takes a fourth arm");
        check(!PlanBuilt.teeUpgrade(List.of(s1, s2, n), cross, c, "road") && !PlanBuilt.teeUpgrade(List.of(s1, s2), tee, c, "road")
                && !PlanBuilt.teeUpgrade(List.of(s1, s2, n), tee, c, "wall")
                && !PlanBuilt.teeUpgrade(List.of(s1, s2, n, new Plan.Line("road", 12, 0, 12, -9, "p", "f", 1, -1, false, false)), tee, c, "road"),
                "built T: not a cross, not two arms, not another tool, not a fifth arm");
        // Removing the built branch: its T stays with the through road (two built halves end there); an L's corner goes.
        var nPieces = List.of(new Plan.BuiltPiece(12, 0, 12, 12, "roads/t.blueprint", 0, 12, 64, 0, 10, -2, 14, 2, "TEE"),
                new Plan.BuiltPiece(12, 0, 12, 12, "roads/s.blueprint", 0, 12, 64, 8, 10, 3, 14, 12, "STRAIGHT"));
        var kept = PlanBuilt.sharedJoints(List.of(s1, s2, n), n, nPieces);
        check(kept.size() == 1 && kept.containsKey(nPieces.get(0)) && (kept.get(nPieces.get(0)).equals(s1) || kept.get(nPieces.get(0)).equals(s2)),
                "built T: removing the branch keeps its T on the through road");
        check(PlanBuilt.sharedJoints(List.of(s1, n), n, nPieces).isEmpty(), "built T: an L's corner goes with its leg");
        // Any build mode; too many pieces for one batch: kept.
        check(Plan.decideReplace(true, 17, 16) == Plan.Build.REPLACE_TOO_BIG && Plan.decideReplace(true, 6, 16) == Plan.Build.SEND
                && Plan.decideReplace(false, 40, 16) == Plan.Build.SEND, "built T: any mode, one batch");
        // A replaced piece placed but not built: its own build order is cancelled unless a builder began it; other orders refuse.
        var Q = com.volcanicmg.mccitybuilder.planner.QueueOrder.OldOrder.class.getEnumConstants();
        check(com.volcanicmg.mccitybuilder.planner.QueueOrder.oldOrder(true, false).name().equals("CANCEL")
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.oldOrder(true, true).name().equals("REFUSE")
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.oldOrder(false, false).name().equals("REFUSE") && Q.length == 2,
                "built T: an unstarted order of the old piece is cancelled, a started one (or another kind) refuses");
        check(com.volcanicmg.mccitybuilder.planner.QueueOrder.oldOrder(false, false).name().equals("REFUSE"),
                "built T: a flagged piece over an order City Builder didn't record (a player's own) never cancels it");
        // A later new piece refused: the one at the old order's anchor (ordered last) doesn't go beside the kept old order.
        check(com.volcanicmg.mccitybuilder.planner.QueueOrder.mayTakeAnchor(true, 2, 2) && !com.volcanicmg.mccitybuilder.planner.QueueOrder.mayTakeAnchor(true, 1, 2)
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.mayTakeAnchor(false, 0, 2), "built T: no new order at a kept old order's anchor");
        // The cancel watch's "untouched": the piece's solid cells as ordered, at most 2 % (at least one) changed.
        int[] cells = new int[100];
        int[] stray = cells.clone(), begun = cells.clone();
        stray[3] = 7;
        stray[50] = 7;
        for (int i = 0; i < 10; i++) begun[i] = 9;
        check(com.volcanicmg.mccitybuilder.planner.QueueOrder.untouched(cells, cells) && com.volcanicmg.mccitybuilder.planner.QueueOrder.untouched(cells, stray)
                && !com.volcanicmg.mccitybuilder.planner.QueueOrder.untouched(cells, begun) && !com.volcanicmg.mccitybuilder.planner.QueueOrder.untouched(cells, new int[99])
                && !com.volcanicmg.mccitybuilder.planner.QueueOrder.untouched(null, cells), "built T: untouched within 2 %, a begun build is not");
        // Fill gaps' hint: plural / singular, and loading only when a piece really is still loading.
        var FM = (java.util.function.Function<Object[], String>) o -> String.join("|", com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops.fillMessage(
                (int) o[0], (int) o[1], (boolean) o[2], (String) o[3], (int) o[4]));
        check(FM.apply(new Object[]{1, 0, false, null, 0}).equals("mccitybuilder.line.filled_one|1") && FM.apply(new Object[]{4, 0, false, null, 0}).equals("mccitybuilder.line.filled|4")
                && FM.apply(new Object[]{4, 1, true, null, 1}).equals("mccitybuilder.line.fill_stuck_one|1") && FM.apply(new Object[]{4, 2, true, "walls/long2.blueprint", 1}).startsWith("mccitybuilder.line.fill_stuck|")
                && FM.apply(new Object[]{4, 1, false, "walls/long2.blueprint", 1}).equals("mccitybuilder.line.fill_failed|long2")
                && FM.apply(new Object[]{4, 1, false, null, 1}).equals("mccitybuilder.line.fill_none_one|1") && FM.apply(new Object[]{4, 2, false, null, 2}).equals("mccitybuilder.line.fill_none|2"),
                "fill gaps: the hint names the real reason, singular or plural");
        // Builder modes: a replacement order's watch.
        check(com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceStep(true, true, false, false, 0).name().equals("WAIT"), "built T: an open order waits");
        check(com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceStep(false, true, true, false, 0).name().equals("DONE")
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceStep(false, true, false, true, 0).name().equals("DONE")
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceStep(false, false, false, false, 0).name().equals("DONE"),
                "built T: built, cancelled untouched, or removed on purpose: done");
        check(com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceStep(false, true, false, false, 0).name().equals("REORDER")
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceStep(false, true, false, false, 2).name().equals("REORDER")
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceStep(false, true, false, false, 3).name().equals("GIVE_UP"),
                "built T: cancelled partway: ordered again, at most 3 times");
        check(com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceName("tjunction.blueprint", "road").equals("T junction (replaces road)")
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceName("crossroad1.blueprint", "road").equals("Crossroads (replaces road)")
                && com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceName("long2.blueprint", "wall").equals("Wall (replaces wall)"),
                "built T: replacement order names");
    }

    /**
     * A stand-in for the planner's layout: 3-wide straights 4 long ("s", native along X); a joint (degree 2+ by its
     * line count, or a tower by type) is a 4x4 piece off centre (c-2..c+1), placed by the first line there; runs start
     * past it, leftover cells go to a free end the way {@link PieceLayout#runStart} puts them.
     */
    private static List<List<Adopt.Out>> fakeLayout(List<Plan.Line> lines, Map<Long, Integer> types) {
        Map<Long, Integer> deg = endCounts(lines);
        java.util.Set<Long> placed = new java.util.HashSet<>();
        List<List<Adopt.Out>> out = new java.util.ArrayList<>();
        for (Plan.Line l : lines) {
            List<Adopt.Out> ps = new java.util.ArrayList<>();
            int[] a = {l.x0(), l.z0()}, b = {l.x1(), l.z1()};
            int dir = PieceLayout.dir(a, b), len = Math.max(Math.abs(b[0] - a[0]), Math.abs(b[1] - a[1])) + 1;
            int[] off = new int[2];
            boolean[] free = new boolean[2];
            for (int e = 0; e < 2; e++) {
                int[] c = e == 0 ? a : b;
                long k = Plan.cell(c[0], c[1]);
                int n = deg.get(k), t = Plan.jointType(types.get(k));
                free[e] = n < 2 && t != Plan.J_TOWER;
                if (free[e]) continue;
                int d = e == 0 ? dir : (dir + 2) % 4;
                off[e] = d < 2 ? 2 : 3;
                if (!placed.add(k)) continue;
                PieceSets.Role r = t == Plan.J_TOWER ? PieceSets.Role.TOWER : n == 2 ? PieceSets.Role.CORNER : n == 3 ? PieceSets.Role.TEE : PieceSets.Role.CROSS;
                ps.add(new Adopt.Out("j_" + r, 0, c[0], c[1], new int[]{c[0] - 2, c[1] - 2, c[0] + 1, c[1] + 1}, r));
            }
            int n = len - off[0] - off[1], tiles = Math.max(0, n / 4), left = Math.max(0, n - 4 * tiles);
            List<Integer> lens = java.util.Collections.nCopies(tiles, 4);
            for (int[] bx : PieceLayout.boxes(a, dir, PieceLayout.runStart(off[0], left, free[0], free[1]), lens, 3, 0))
                ps.add(new Adopt.Out("s", PieceLayout.straightTurns(0, dir, l.flip()), bx[0], bx[1], bx, PieceSets.Role.STRAIGHT));
            out.add(ps);
        }
        return out;
    }

    // The records a plan of these segments would leave (anchor = box corner, height 64).
    private static List<Adopt.Rec> fakeRecs(List<Plan.Line> lines, Map<Long, Integer> types, Plan.Line like) {
        List<Adopt.Rec> out = new java.util.ArrayList<>();
        for (List<Adopt.Out> ps : fakeLayout(lines, types))
            for (Adopt.Out p : ps) out.add(new Adopt.Rec(p.path(), p.turns(), p.x(), 64, p.z(), p.box(), p.role(), 0, p.role() == PieceSets.Role.STRAIGHT ? like : null));
        return out;
    }

    private static void adoption() {
        Plan.Line like = new Plan.Line("road", 0, 0, 0, 0, "p", "f", 1, 0, false, false, false, Plan.FOLLOW, 0, Plan.NO_BASE, false);
        java.util.Set<String> failed = new java.util.HashSet<>();
        // A straight run with free ends (two cells left over at its end): one built segment over exactly its pieces.
        List<Adopt.Rec> run = fakeRecs(List.of(like.between(0, 0, 13, 0)), Map.of(), like);
        Adopt.Result r = Adopt.adopt(run, SelfCheck::fakeLayout, failed);
        check(r.lines().size() == 1 && r.lines().get(0).built() && r.built().values().iterator().next().size() == 3 && !r.loading(),
                "adopt: a straight run is one built segment " + r.lines());
        check(r.lines().get(0).x0() == 0 && r.lines().get(0).x1() == 14, "adopt: its free end as far out as the same pieces allow (0..14) " + r.lines());
        check(fakeLayout(r.lines(), r.joints()).get(0).size() == 3 && r.built().get(PlanBuilt.lineKey(r.lines().get(0).x0(), 0, r.lines().get(0).x1(), 0)) != null,
                "adopt: its pieces under its key");
        // Drawn the other way (flipped straights): found too.
        List<Adopt.Rec> back = fakeRecs(List.of(like.between(13, 4, 0, 4).withFlip(true)), Map.of(), like);
        check(Adopt.adopt(back, SelfCheck::fakeLayout, failed).lines().size() == 1, "adopt: a run drawn back flipped");
        // A corner: two segments sharing the joint's cell (the joint's off-centre box moved onto it).
        List<Plan.Line> ell = List.of(like.between(0, 0, 14, 0), like.between(14, 0, 14, 14));
        Adopt.Result rl = Adopt.adopt(fakeRecs(ell, Map.of(), like), SelfCheck::fakeLayout, failed);
        long corners = rl.built().values().stream().flatMap(List::stream).filter(b -> b.role().equals("CORNER")).count();
        check(rl.lines().size() == 2 && corners == 1 && endCounts(rl.lines()).getOrDefault(Plan.cell(14, 0), 0) == 2, "adopt: a corner joins two segments at its cell " + rl.lines());
        // A T: three segments at one cell, its piece once.
        List<Plan.Line> tee = List.of(like.between(0, 0, 14, 0), like.between(14, 0, 30, 0), like.between(14, 0, 14, 14));
        Adopt.Result rt = Adopt.adopt(fakeRecs(tee, Map.of(), like), SelfCheck::fakeLayout, failed);
        check(rt.lines().size() == 3 && endCounts(rt.lines()).getOrDefault(Plan.cell(14, 0), 0) == 3
                && rt.built().values().stream().flatMap(List::stream).filter(b -> b.role().equals("TEE")).count() == 1, "adopt: a T is three segments " + rt.lines());
        // A T whose stem is gone (the layout can't make a T of two arms): the arms are adopted, the T stays as it is.
        List<Adopt.Rec> stemless = new java.util.ArrayList<>(fakeRecs(tee, Map.of(), like));
        stemless.removeIf(q -> q.role() == PieceSets.Role.STRAIGHT && q.box()[1] >= 2);
        Adopt.Result rs = Adopt.adopt(stemless, SelfCheck::fakeLayout, failed);
        check(rs.lines().size() == 2 && rs.built().values().stream().flatMap(List::stream).noneMatch(b -> b.role().equals("TEE"))
                && Adopt.uncovered(stemless, rs.built().values()).size() == 1, "adopt: a stemless T's arms are adopted, the T stays " + rs.lines() + " " + rs.why());
        // A tower on a free end: its joint type comes with it.
        Adopt.Result rw = Adopt.adopt(fakeRecs(List.of(like.between(0, 0, 14, 0)), Map.of(Plan.cell(14, 0), Plan.J_TOWER), like), SelfCheck::fakeLayout, failed);
        check(rw.lines().size() == 1 && rw.joints().getOrDefault(Plan.cell(14, 0), 0) == Plan.J_TOWER, "adopt: a tower end keeps its type " + rw.joints());
        // A set the layout can't make (a straight one cell off): stays as it is, and isn't tried again.
        List<Adopt.Rec> bent = new java.util.ArrayList<>(fakeRecs(ell, Map.of(), like));
        Adopt.Rec s = bent.stream().filter(q -> q.role() == PieceSets.Role.STRAIGHT).findFirst().get();
        bent.set(bent.indexOf(s), new Adopt.Rec(s.path(), s.turns(), s.x(), 64, s.z() + 1, new int[]{s.box()[0], s.box()[1] + 1, s.box()[2], s.box()[3] + 1}, s.role(), 0, like));
        int[] calls = {0};
        Adopt.Layout counted = (ls, t) -> {
            calls[0]++;
            return fakeLayout(ls, t);
        };
        Adopt.Result rb = Adopt.adopt(bent, counted, failed);
        int first = calls[0];
        check(rb.lines().isEmpty() && rb.built().isEmpty(), "adopt: a set that doesn't reproduce stays decorations");
        Adopt.adopt(bent, counted, failed);
        check(calls[0] == first, "adopt: a failed set isn't laid out again");
        // Loading: nothing adopted, asked again later.
        check(Adopt.adopt(run, (ls, t) -> null, new java.util.HashSet<>()).loading(), "adopt: loading blueprints wait");
        // Idempotent: the adopted pieces are covered, nothing is left to adopt.
        List<Adopt.Rec> tr = fakeRecs(tee, Map.of(), like);
        check(Adopt.uncovered(tr, rt.built().values()).isEmpty() && Adopt.uncovered(tr, List.of()).size() == tr.size(), "adopt: adopted pieces are covered");
        check(Adopt.adopt(Adopt.uncovered(tr, rt.built().values()), SelfCheck::fakeLayout, failed).lines().isEmpty(), "adopt: a second pass adds nothing");
        // Saved and read back: the same built segments and pieces.
        String text = PlanText.write(List.of(), rt.lines(), rt.joints(), rt.built());
        check(PlanText.readLines(text).equals(rt.lines()) && PlanText.readBuilt(text).equals(rt.built()), "adopt: survives save and load");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
