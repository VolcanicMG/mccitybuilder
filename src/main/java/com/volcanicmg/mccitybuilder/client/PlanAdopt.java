package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.Adopt;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import com.volcanicmg.mccitybuilder.planner.PlanMove;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;

/**
 * This player's recorded road / wall pieces that the plan holds no built segment for (a plan lost or emptied, pieces
 * built by an older build) become built segments again ({@link Adopt}: only what the normal layout reproduces exactly),
 * so ends, T's and crosses join them like any built segment. Worked out once per change of the records, the built
 * segments or the set-up; never while a build or removal is on its way.
 */
final class PlanAdopt {
    private PlanAdopt() {
    }

    private static Object doneFor;
    private static long lastTry;
    // Something was still loading on the last pass, and how many passes in a row it was (the retry backs off).
    private static boolean waiting;
    private static int waits;
    // Groups of records that didn't reproduce (Adopt's signatures), per pack and that pack's set-up: not tried again
    // until that set-up changes (another pack's alignments don't count).
    private static final Map<String, java.util.Set<String>> failed = new HashMap<>();

    // "path|x|y|z" of the plan's built pieces when last looked at, and pieces that left them since (taken down, replaced,
    // removed) with when: they wait until the server's records stop listing them (a removal's records go piece by piece,
    // after its answer), at most LEFT_MS.
    private static java.util.Set<String> lastBuilt = java.util.Set.of();
    private static int lastBuiltVersion = Integer.MIN_VALUE;
    private static final Map<String, Long> left = new HashMap<>();
    static final long LEFT_MS = 120_000;

    /** A plan was (re)loaded or lost: its built pieces are where the plan starts, none of them were just taken down. */
    static void reset() {
        lastBuilt = java.util.Set.of();
        lastBuiltVersion = Integer.MIN_VALUE;
        left.clear();
    }

    /** Adopts what it can (called before each plan layout); cheap when nothing changed. */
    static void check() {
        Minecraft mc = Minecraft.getInstance();
        long now = System.currentTimeMillis();
        if (lastBuiltVersion != PlanView.builtVersion) {
            lastBuiltVersion = PlanView.builtVersion;
            java.util.Set<String> cur = new java.util.HashSet<>();
            for (List<Plan.BuiltPiece> ps : PlanView.builtPieces.values()) for (Plan.BuiltPiece b : ps) cur.add(b.path() + "|" + b.ax() + "|" + b.ay() + "|" + b.az());
            for (String k : lastBuilt) if (!cur.contains(k)) left.put(k, now);
            lastBuilt = cur;
        }
        if (Planner.colony == null || mc.level == null || PlanBatches.busy()) return;
        if (!left.isEmpty()) {
            java.util.Set<String> listed = new java.util.HashSet<>();
            for (Planner.Deco d : PlannerDecos.synced()) listed.add(d.path() + "|" + d.pos().getX() + "|" + d.pos().getY() + "|" + d.pos().getZ());
            left.entrySet().removeIf(e -> now - e.getValue() > LEFT_MS || !listed.contains(e.getKey()));
        }
        List<Object> key = List.of(PlannerDecos.decosVersion, Planner.colony.getID(), String.valueOf(mc.level.dimension()), PlanView.builtVersion,
                PieceCatalogSetup.setupVersion, PlanView.lines.size());
        // Blueprints still loading: again every 2 s, every 30 s after five tries; a change starts over.
        if (key.equals(doneFor) && !(waiting && now - lastTry > (waits > 5 ? 30_000 : 2000))) return;
        waits = key.equals(doneFor) ? waits + 1 : 0;
        doneFor = key;
        lastTry = now;
        waiting = false;
        // Own records the plan's built segments don't hold, per pack and family.
        Map<String, List<Adopt.Rec>> by = new java.util.LinkedHashMap<>();
        int seen = 0, notOwn = 0;
        List<Planner.Deco> outside = PlannerDecos.otherPieces();
        for (Planner.Deco d : outside) {
            if (!PlannerDecos.own(d)) {
                notOwn++;
                continue;
            }
            if (left.containsKey(d.path() + "|" + d.pos().getX() + "|" + d.pos().getY() + "|" + d.pos().getZ())) {
                waiting = true;
                continue;
            }
            int turns = PlannerDecos.turns(d.rot());
            Map<String, PieceSets.Family> fs = PieceCatalog.families(d.pack());
            PieceCatalog.Placed p = turns < 0 ? null : PlannerDecos.placed(d);
            // A blueprint that failed to load, or a pack the client doesn't have: it stays a decoration (no retry).
            if (turns < 0 || PieceCatalog.failed(d.pack(), d.path()) || com.ldtteam.structurize.storage.StructurePacks.getStructurePack(d.pack()) == null) continue;
            if (fs == null || p == null) {
                waiting = true;
                continue;
            }
            String base = PieceLayoutCrops.cropBase(d.path());
            boolean crop = !base.equals(d.path());
            found:
            for (var fe : fs.entrySet())
                for (PieceSets.Role r : PieceSets.Role.values()) {
                    PieceSets.Family f = fe.getValue();
                    if (r == PieceSets.Role.OTHER) continue;
                    for (PieceSets.Group g : PieceCatalogSetup.groups(d.pack(), f, r))
                        for (PieceSets.Piece pc : g.pieces()) {
                            if (!pc.path().equals(base) || crop && r != PieceSets.Role.STRAIGHT) continue;
                            int[] b = p.box();
                            by.computeIfAbsent(d.pack() + "|" + fe.getKey(), k -> new ArrayList<>()).add(new Adopt.Rec(d.path(), turns, d.pos().getX(), d.pos().getY(),
                                    d.pos().getZ(), new int[]{b[0], b[1], b[2], b[3]}, r, pc.nativeDir(), r == PieceSets.Role.STRAIGHT && !crop ? like(d.pack(), fe.getKey(), f, pc) : null));
                            seen++;
                            break found;
                        }
                }
        }
        if (!outside.isEmpty())
            CityBuilder.LOGGER.debug("CityBuilder: {} recorded pieces outside the plan: {} others', {} own in a set{}", outside.size(), notOwn, seen, waiting ? " (some loading)" : "");
        if (by.isEmpty()) return;
        boolean[] laid = {false};
        Adopt.Layout layout = (ls, types) -> {
            laid[0] = true;
            com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.jointFirst = false;
            PieceCatalog.Layout lay = PieceCatalog.layout(ls, types);
            if (!lay.complete()) return null;
            List<List<Adopt.Out>> out = new ArrayList<>();
            for (List<PieceCatalog.Placed> ps : lay.lines()) {
                List<Adopt.Out> o = new ArrayList<>();
                for (PieceCatalog.Placed q : ps) o.add(new Adopt.Out(q.path(), q.turns(), q.anchor().getX(), q.anchor().getZ(), q.box(), q.role()));
                out.add(o);
            }
            return out;
        };
        List<Plan.Line> add = new ArrayList<>();
        Map<String, List<Plan.BuiltPiece>> built = new HashMap<>();
        Map<Long, Integer> joints = new HashMap<>();
        for (var en : by.entrySet()) {
            String pack = en.getKey().substring(0, en.getKey().indexOf('|'));
            String set = pack + "|" + PieceCatalogSetup.setup(pack).hashCode();
            Adopt.Result r = Adopt.adopt(en.getValue(), layout, failed.computeIfAbsent(set, k -> new java.util.HashSet<>()));
            waiting |= r.loading();
            // Built before corners moved onto their lines' axes: the rest again with the corners centred on their cells.
            List<Adopt.Rec> rest = Adopt.uncovered(en.getValue(), r.built().values());
            if (!rest.isEmpty() && !r.loading()) {
                Adopt.Result old;
                boolean was = PieceCatalogJoints.noCornerMove;
                PieceCatalogJoints.noCornerMove = true;
                com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.clearCache();
                try {
                    old = Adopt.adopt(rest, layout, failed.computeIfAbsent(set + "|centred", k -> new java.util.HashSet<>()));
                } finally {
                    PieceCatalogJoints.noCornerMove = was;
                    com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.clearCache();
                }
                waiting |= old.loading();
                r = r.plus(old);
                for (String w : old.why()) CityBuilder.LOGGER.info("CityBuilder: recorded pieces kept as they are (no segment reproduces them): {}", w);
            }
            r = onFloors(r);
            // Never over a segment the plan has (its key, or two cells of it): that group stays as it is.
            boolean clash = false;
            for (Plan.Line l : r.lines())
                for (Plan.Line o : PlanView.lines) clash |= PlanBuilt.lineKey(l).equals(PlanBuilt.lineKey(o)) || PlanMove.sharedCells(l, o) >= 2;
            if (clash) continue;
            add.addAll(r.lines());
            built.putAll(r.built());
            joints.putAll(r.joints());
        }
        // The trial layouts left PieceCatalog's per-layout state behind: the plan is laid out again.
        if (laid[0]) PlanLines.relayout();
        if (add.isEmpty()) return;
        int pieces = 0;
        for (List<Plan.BuiltPiece> ps : built.values()) pieces += ps.size();
        CityBuilder.LOGGER.info("CityBuilder: adopted {} built segments ({} of {} recorded pieces outside the plan)", add.size(), pieces, seen);
        PlanBatches.adopt(add, built, joints);
        doneFor = List.of(PlannerDecos.decosVersion, Planner.colony.getID(), String.valueOf(mc.level.dimension()), PlanView.builtVersion,
                PieceCatalogSetup.setupVersion, PlanView.lines.size());
    }

    // Recorded pieces with the land going on over them were built in a cave: their segments get the level they lie at.
    private static Adopt.Result onFloors(Adopt.Result r) {
        List<Plan.Line> ls = new ArrayList<>();
        Map<String, List<Plan.BuiltPiece>> built = new HashMap<>();
        for (Plan.Line l : r.lines()) {
            List<Plan.BuiltPiece> ps = r.built().getOrDefault(PlanBuilt.lineKey(l), List.of());
            int best = Integer.MAX_VALUE, near = Plan.NO_BASE;
            for (Plan.BuiltPiece b : ps) {
                int x = (b.bx0() + b.bx1()) / 2, z = (b.bz0() + b.bz1()) / 2, d = Math.abs(x - l.x0()) + Math.abs(z - l.z0());
                PieceCatalog.Placed p = d < best ? PieceCatalog.frozen(l.pack(), b) : null;
                if (p == null) continue;
                Integer top = Planner.groundAt(x, z);
                best = d;
                near = top != null && top > p.y0() + p.h() + 1 ? p.level() : Plan.NO_BASE;
            }
            Plan.Line n = l.withNear(near);
            ls.add(n);
            built.put(PlanBuilt.lineKey(n), PlanBuilt.rekey(ps, n));
        }
        return new Adopt.Result(ls, built, r.joints(), r.loading(), r.why());
    }

    // The segment a straight belongs to: its family (by the key lines name it with), and its number as the level (levels) or variant (variants).
    private static Plan.Line like(String pack, String key, PieceSets.Family f, PieceSets.Piece pc) {
        List<PieceSets.Group> st = PieceCatalogSetup.groups(pack, f, PieceSets.Role.STRAIGHT);
        if (st.isEmpty()) return null;
        PieceSets.Group g0 = st.get(0);
        int level = 1, variant = 0;
        if (g0.levels()) level = Math.max(1, pc.number());
        else {
            variant = -1;
            for (int i = 0; i < g0.pieces().size(); i++) if (g0.pieces().get(i).number() == pc.number()) variant = i;
            if (variant < 0) return null;
        }
        return new Plan.Line(f.tool(), 0, 0, 0, 0, pack, key, level, variant, false, false, false, Plan.FOLLOW, 0, Plan.NO_BASE, false);
    }
}
