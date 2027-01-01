package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.blueprints.v1.BlueprintTagUtils;
import com.ldtteam.structurize.storage.StructurePacks;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutGround;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanText;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import com.volcanicmg.mccitybuilder.server.Crops;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogSetup.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogGrids.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogFill.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogClimb.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPick.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogJoints.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPlace.*;

/**
 * A style pack's road and wall pieces on the client: the blueprints of its road / wall folders (loaded in the
 * background), sorted into {@link PieceSets} families with the user's per-pack overrides (saved under
 * {@code mccitybuilder/piecesets/}), rotated copies for ghosts and profiles, and the layout of drawn lines into
 * placed pieces: straights tiled along each segment, corners / T / cross / tower pieces at joints (turned and shifted
 * by matching the solid profile of their faces to the neighbouring straights), end caps, gates.
 */
final class PieceCatalog {
    /**
     * A piece to place: its blueprint path, quarter turns, anchor, footprint box {x0, z0, x1, z1}, role, block count,
     * the bottom and height of its blueprint box (for outlines), the ground level it stands on and the lowest ground
     * under its footprint (a gap between them is air under the piece: a builder doesn't fill it).
     */
    record Placed(String path, int turns, BlockPos anchor, int[] box, PieceSets.Role role, int blocks, int y0, int h, int level, int low) {
        boolean joint() {
            return role == PieceSets.Role.CORNER || role == PieceSets.Role.TEE || role == PieceSets.Role.CROSS || role == PieceSets.Role.TOWER
                    || role == PieceSets.Role.INNER;
        }
    }

    static final Map<String, Map<String, PieceSets.Family>> families = new HashMap<>();
    private static final Map<String, CompletableFuture<Blueprint>> loads = new HashMap<>();
    private static final Map<String, Blueprint> rotated = new HashMap<>();
    static final Map<String, Integer> blockCounts = new HashMap<>();
    /** Bumped whenever a piece finishes loading (or fails): an incomplete layout is worth redoing only then. */
    static int loadVersion;
    // Pieces whose blueprint failed to load ("pack|path"): skipped, so their pack doesn't wait for them forever.
    private static final Set<String> failed = new HashSet<>();
    // Overrides: pack -> "family|ROLE" -> group base name ("-" = role disabled).
    static final Map<String, Map<String, String>> overrides = new HashMap<>();

    private PieceCatalog() {
    }

    static void clear() {
        families.clear();
        loads.clear();
        rotated.clear();
        blockCounts.clear();
        grids.clear();
        covers.clear();
        gridOf.clear();
        groundOffsets.clear();
        PieceLayoutJoints.clearCache();
        failed.clear();
        PieceView.clear();
        overrides.clear();
        setups.clear();
        toolPieces.clear();
        shapes.clear();
    }

    /** @return a fresh copy of the blueprint turned {@code turns} quarter turns, or null while it loads */
    static Blueprint rotated(String pack, String path, int turns) {
        Minecraft mc = Minecraft.getInstance();
        turns = PieceLayout.normOrient(turns);
        String key = pack + "|" + path + "|" + turns;
        Blueprint done = rotated.get(key);
        if (done != null || mc.level == null) return done;
        // A cropped straight (Fill gaps): its straight, cropped the way the server crops it.
        int[] crop = PieceLayoutCrops.cropOf(path);
        CompletableFuture<Blueprint> f = loads.computeIfAbsent(key, k -> crop == null ? StructurePacks.getBlueprintFuture(pack, path, true, mc.level.registryAccess())
                : StructurePacks.getBlueprintFuture(pack, PieceLayoutCrops.cropBase(path), true, mc.level.registryAccess()).thenApply(b -> b == null ? null : Crops.crop(b, crop)));
        if (!f.isDone()) return null;
        Blueprint bp = f.isCompletedExceptionally() ? null : f.getNow(null);
        if (bp == null) {
            if (failed.add(pack + "|" + path)) {
                CityBuilder.LOGGER.warn("City Builder: can't load piece {} of {}; skipping it", path, pack);
                loadVersion++;
            }
            return null;
        }
        bp.setRotationMirror(rotation(turns), mc.level);
        rotated.put(key, bp);
        loadVersion++;
        return bp;
    }

    /** @return true when the piece's blueprint failed to load (it is skipped, not waited for) */
    static boolean failed(String pack, String path) {
        return failed.contains(pack + "|" + path);
    }

    /** @return a piece orientation's RotationMirror (mirrored first when it carries {@link PieceLayout#MIRROR}, then turned) */
    static RotationMirror rotation(int turns) {
        int o = PieceLayout.normOrient(turns);
        RotationMirror rm = PieceLayout.mirrorOf(o) ? RotationMirror.NONE.mirrorate() : RotationMirror.NONE;
        for (int i = 0; i < (o & 3); i++) rm = rm.rotate(Rotation.CLOCKWISE_90);
        return rm;
    }

    /** @return the pack's families (all tools), or null while its pieces load */
    static Map<String, PieceSets.Family> families(String pack) {
        Map<String, PieceSets.Family> done = families.get(pack);
        if (done != null) return done;
        Map<String, String> setup = setup(pack);
        List<String> folders = new ArrayList<>();
        for (String f : Blueprints.decoFolders(pack)) if (pieceFolder(f, setup)) folders.add(f);
        // A pack without blueprint folders has no pieces (not "still loading" forever).
        if (Blueprints.decoFolders(pack).isEmpty()) {
            // A pack the server hasn't synced yet isn't empty: it loads later.
            if (!Blueprints.decoFoldersLoaded(pack) || com.ldtteam.structurize.storage.StructurePacks.getStructurePack(pack) == null) return null;
            families.put(pack, Map.of());
            return Map.of();
        }
        List<PieceSets.Piece> pieces = new ArrayList<>();
        boolean loading = false;
        for (String f : folders) {
            List<Blueprints.Hut> ds = Blueprints.decorations(pack, f);
            if (ds == null) {
                loading = true;
                continue;
            }
            for (Blueprints.Hut d : ds) {
                Blueprint bp = rotated(pack, d.path(), 0);
                if (bp == null) {
                    loading |= !failed(pack, d.path());
                    continue;
                }
                String[] sn = PieceSets.split(d.path().substring(d.path().lastIndexOf('/') + 1));
                pieces.add(new PieceSets.Piece(d.path(), sn[0], Integer.parseInt(sn[1]), bp.getSizeX(), bp.getSizeY(), bp.getSizeZ()));
            }
        }
        if (loading) return null;
        Map<String, Integer[]> votes = new HashMap<>();
        java.util.Set<String> own = new java.util.HashSet<>();
        for (PieceSets.Piece p : pieces) {
            if (PieceLayoutGround.ownGround(p.path(), PieceSets.toolOf(p.path(), setup))) own.add(p.path());
            Blueprint bp = rotated(pack, p.path(), 0);
            int tag = BlueprintTagUtils.getGroundAnchorOffset(bp, Integer.MIN_VALUE);
            Integer t = tag == Integer.MIN_VALUE ? null : tag;
            votes.put(p.path(), new Integer[]{t == null ? 1 : t, PieceLayoutGround.groundVote(bp.getSizeX(), bp.getSizeY(), bp.getSizeZ(), ids(bp),
                    bp.getPrimaryBlockOffset().getY(), t, "road".equals(PieceSets.toolOf(p.path(), setup)))});
        }
        Map<String, Integer> offs = PieceLayoutGround.groundOffsets(votes, own);
        // Only the mod's own file sets these: a player's file never moves pieces up or down.
        PieceSets.builtIn(pack).forEach((k, v) -> {
            if (k.startsWith(PieceSets.GROUND)) offs.computeIfPresent(k.substring(PieceSets.GROUND.length()), (p, o) -> o + Integer.parseInt(v));
        });
        groundOffsets.put(pack, offs);
        Map<String, Integer> sides = new HashMap<>();
        for (PieceSets.Piece p : pieces) sides.put(p.path(), shape(pack, p.path(), "road".equals(PieceSets.toolOf(p.path(), setup))));
        Map<String, PieceSets.Family> out = PieceSets.classify(pieces, sides, setup);
        for (PieceSets.Piece p : pieces) {
            PieceSets.Role hint = PieceSets.shapeHint(p.base(), sides.get(p.path()));
            if (hint != null) CityBuilder.LOGGER.debug("City Builder: {} of {} reads as {} by name, its shape says {}", p.path(), pack, PieceSets.decide(p.base(), sides.get(p.path())), hint);
        }
        families.put(pack, out);
        return out;
    }

    /**
     * The family a line (or the line panel) names, looked up the way every user of a line's family does: its saved key
     * stays as it is in the plan, and a family renamed since (a set-up save, new name rules) is found by
     * {@link PieceSets#resolveFamily}.
     *
     * @return the family, or null while the pack loads or when no family fits (the set is missing)
     */
    static PieceSets.Family familyOf(String pack, String key) {
        Map<String, PieceSets.Family> fs = families(pack);
        if (fs == null || key == null) return null;
        PieceSets.Family f = fs.get(key);
        if (f != null) return f;
        String k = PieceSets.resolveFamily(key, fs.keySet());
        return k == null ? null : fs.get(k);
    }

    /** @return true when two lines name the same family (their keys, or what they resolve to) */
    static boolean sameFamily(Plan.Line a, Plan.Line b) {
        if (a.family().equals(b.family())) return true;
        PieceSets.Family fa = familyOf(a.pack(), a.family());
        return fa != null && fa == familyOf(b.pack(), b.family());
    }

    /** @return true when the pack's pieces have loaded and no family fits the line's key (its set is gone) */
    static boolean familyMissing(Plan.Line l) {
        return families(l.pack()) != null && familyOf(l.pack(), l.family()) == null;
    }

    /** @return the usable families of a tool in the pack (have a straight), in order; null while loading */
    static List<String> familyKeys(String pack, String tool) {
        Map<String, PieceSets.Family> fs = families(pack);
        if (fs == null) return null;
        List<String> out = new ArrayList<>();
        for (var en : fs.entrySet()) if (en.getValue().tool().equals(tool) && !groups(pack, en.getValue(), PieceSets.Role.STRAIGHT).isEmpty()) out.add(en.getKey());
        return out;
    }

    // ---- profiles ----

    static final Map<String, PieceLayout.Grid> grids = new HashMap<>();
    // Which piece each grid is ({pack, path, turns}), for the player alignments.
    static final Map<PieceLayout.Grid, Object[]> gridOf = new java.util.IdentityHashMap<>();

    static {
        // Player alignments from the joint alignment editor: looked up per joint / straight / direction.
        PieceLayoutAlign.setAlign((j, st, d) -> {
            Object[] a = gridOf.get(j), b = gridOf.get(st);
            if (a == null || b == null) return null;
            String k = PieceLayoutAlign.alignKey((String) a[1], (Integer) a[2], (String) b[1], (Integer) b[2], d);
            String v = PieceSets.alignLookup(PieceCatalogSetup.drafts.getOrDefault((String) a[0], Map.of()), overrides((String) a[0]), PieceSets.builtIn((String) a[0]), k);
            return v == null ? null : PieceLayoutAlign.parseAlign(v);
        });
    }

    // Per pack: each piece's ground anchor offset (PieceLayoutGround.groundOffsets), once all its pieces have loaded.
    static final Map<String, Map<String, Integer>> groundOffsets = new HashMap<>();

    // ---- layout ----

    /**
     * The result of laying out every planned line: placed pieces per line, cells left uncovered ("short"), where that
     * gap is (box or null), the length each line needs to fit a piece, and whether all blueprints were ready (per line,
     * and overall): an incomplete line may miss pieces or have a butt joint where a joint piece belongs, so it must
     * not be built yet. Offs per line: cells the joints / caps take at {start, end}. Heights per line: {flat level or MIN_VALUE when not flat, highest ground under its pieces}.
     */
    /**
     * @param steep    per line, the piece too steep to walk to (a lip or a step over 1 block), {x0, z0, x1, z1, level}, or null
     * @param replaced per line, the built pieces its new joint replaces and their replacement ({@link #replaceBuilt})
     * @param chosen   {joint piece, run end piece} pairs the player laid over each other on purpose (a saved overlap, {@link PieceLayout.Fit#overlap}): no clash
     */
    record Layout(List<List<Placed>> lines, List<Integer> shortened, List<int[]> gaps, List<Integer> need, List<Boolean> lineComplete,
                  List<int[]> heights, List<int[]> offs, List<int[]> steep, boolean complete, List<Swap> replaced, List<Placed[]> chosen) {
    }

    /** @return whether two pieces are one of {@code pairs} ({@link Layout#chosen}), either way round */
    static boolean chosen(List<Placed[]> pairs, Placed a, Placed b) {
        return PieceLayoutJoints.chosenPair(pairs, a, b);
    }

    /**
     * The built pieces a line's new joint replaces ({@code old}) and what it puts in their place: the joint and the
     * refill; {@code arms} maps each refill piece to the built segment it lies on (its record once built, so removing
     * the branch later never takes the through road's cells).
     */
    record Swap(List<Placed> old, List<Placed> fresh, Map<Placed, Plan.Line> arms) {
    }

    /**
     * Lays out every line. Joints (2+ lines of the same family at a cell) are reserved first, once each: a corner /
     * T / cross piece (or a tower when the line asks), turned and shifted by profile matching; with no such piece, a
     * butt joint where one line runs through the joint square and the others stop at its face. Every run then starts
     * exactly at the joint's face (no overlap, no gap); free ends get an end cap; a gate goes in the middle when
     * asked; straights fill the rest, and what can't be covered is left at a free end and reported.
     */
    /** The built segments' pieces as built (keyed by {@link PlanBuilt#lineKey}): fixed inputs, never laid out again. Set by PlanView. */
    static Map<String, List<Plan.BuiltPiece>> builtPieces = Map.of();

    /** Single planned pieces stepped up or down by hand (cell of the piece's box corner to blocks), added after the line's own heights. Set by PlanView. */
    static Map<String, Integer> pieceDy = Map.of();

    /** @return a built piece as placed when it was built, or null while its blueprint loads */
    static Placed frozen(String pack, Plan.BuiltPiece b) {
        Blueprint bp = rotated(pack, b.path(), b.turns());
        if (bp == null) return null;
        int[] box = {b.bx0(), b.bz0(), b.bx1(), b.bz1()};
        PieceLayout.Grid gr = grid(pack, b.path(), b.turns());
        if (gr == null) return null;
        int level = levelOf(b, bp, gr);
        PieceSets.Role role;
        try {
            role = PieceSets.Role.valueOf(b.role());
        } catch (IllegalArgumentException e) {
            role = PieceSets.Role.OTHER;
        }
        return new Placed(b.path(), b.turns(), new BlockPos(b.ax(), b.ay(), b.az()), box, role, blocks(pack, b.path()), b.ay() - bp.getPrimaryBlockOffset().getY(),
                bp.getSizeY(), level, under(box)[0]);
    }

    private static int levelOf(Plan.BuiltPiece b, Blueprint bp, PieceLayout.Grid gr) {
        return b.ay() - (bp.getPrimaryBlockOffset().getY() - gr.ground()) + 2;
    }

    /** @return the ground level a built piece was laid at, or null while its blueprint loads */
    static Integer builtAt(String pack, Plan.BuiltPiece b) {
        Blueprint bp = rotated(pack, b.path(), b.turns());
        PieceLayout.Grid gr = bp == null ? null : grid(pack, b.path(), b.turns());
        return gr == null ? null : levelOf(b, bp, gr);
    }

    /** @return a built joint piece at its segment's level, when it was built before its height was corrected ({@link PieceLayoutHeights#builtLevel}) */
    private static Placed builtLevel(String pack, Placed p, List<Placed> segment) {
        int fix = p.joint() ? PieceCatalogGrids.groundFix(pack, p.path()) : 0;
        if (fix == 0) return p;
        Placed arm = null;
        int best = Integer.MAX_VALUE;
        for (Placed s : segment) {
            int[] a = s.box(), b = p.box();
            int gap = Math.max(Math.max(a[0] - b[2], b[0] - a[2]), Math.max(a[1] - b[3], b[1] - a[3]));
            if (s.role() == PieceSets.Role.STRAIGHT && gap < best) {
                arm = s;
                best = gap;
            }
        }
        int level = arm == null ? p.level() : PieceLayoutHeights.builtLevel(p.level(), fix, arm.level());
        return level == p.level() ? p : new Placed(p.path(), p.turns(), p.anchor(), p.box(), p.role(), p.blocks(), p.y0(), p.h(), level, p.low());
    }

    /** @return a piece the server recorded (another player's) as it stands, or null while its blueprint loads */
    static Placed synced(String pack, String path, BlockPos anchor, int turns) {
        Blueprint bp = rotated(pack, path, turns);
        if (bp == null) return null;
        BlockPos o = anchor.subtract(bp.getPrimaryBlockOffset());
        return frozen(pack, new Plan.BuiltPiece(0, 0, 0, 0, path, turns, anchor.getX(), anchor.getY(), anchor.getZ(), o.getX(), o.getZ(),
                o.getX() + bp.getSizeX() - 1, o.getZ() + bp.getSizeZ() - 1, PieceSets.Role.OTHER.name()));
    }

    /** @return the pieces of a placed segment as built records */
    static List<Plan.BuiltPiece> freeze(Plan.Line l, List<Placed> ps) {
        List<Plan.BuiltPiece> out = new ArrayList<>();
        for (Placed p : ps)
            out.add(new Plan.BuiltPiece(l.x0(), l.z0(), l.x1(), l.z1(), p.path(), p.turns(), p.anchor().getX(), p.anchor().getY(), p.anchor().getZ(),
                    p.box()[0], p.box()[1], p.box()[2], p.box()[3], p.role().name(), l.near()));
        return out;
    }

    static boolean covers(int[] box, int[] c) {
        return c[0] >= box[0] && c[0] <= box[2] && c[1] >= box[1] && c[1] <= box[3];
    }

    static Layout layout(List<Plan.Line> lines, Map<Long, Integer> jointTypes) {
        try {
            int[] groups = LineFloor.groups(lines);
            return groups == null ? layout(lines, jointTypes, new java.util.HashSet<>()) : byLevel(lines, jointTypes, groups);
        } finally {
            PieceCatalogPlace.along = null;
        }
    }

    /**
     * Segments on several levels: each group laid out as if the others weren't there (cells and joints are x, z only), then
     * put together. The others keep their place in the list as blanks far away: piece choices go by a segment's index.
     */
    // ponytail: a joint type or a hand-set piece step at (x, z) counts on every level there; key them by level if that ever matters.
    private static Layout byLevel(List<Plan.Line> lines, Map<Long, Integer> jointTypes, int[] groups) {
        Layout[] of = new Layout[lines.size()];
        List<Layout> all = new ArrayList<>();
        Map<Long, int[]> notes = new HashMap<>(), outs = new HashMap<>();
        Map<Long, Double> match = new HashMap<>();
        Map<Long, Map<Integer, int[]>> fixes = new HashMap<>();
        Map<Long, Integer> rots = new HashMap<>();
        Map<Integer, String> why = new HashMap<>();
        java.util.Set<Long> air = new java.util.HashSet<>(), butt = new java.util.HashSet<>();
        for (int g : java.util.Arrays.stream(groups).distinct().sorted().toArray()) {
            List<Plan.Line> ls = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                Plan.Line l = lines.get(i);
                ls.add(groups[i] == g ? l : new Plan.Line(l.tool(), 29000000, 4 * i, 29000000, 4 * i, l.pack(), "", 0, 0, false, false));
            }
            Layout lay = layout(ls, jointTypes, new java.util.HashSet<>());
            for (int i = 0; i < lines.size(); i++) if (groups[i] == g) of[i] = lay;
            all.add(lay);
            notes.putAll(jointNotes);
            outs.putAll(jointOuts);
            match.putAll(jointMatch);
            fixes.putAll(jointFixes);
            rots.putAll(jointRots);
            why.putAll(fillWhy);
            air.addAll(jointGapAir);
            butt.addAll(jointButt);
        }
        jointNotes.putAll(notes);
        jointOuts.putAll(outs);
        jointMatch.putAll(match);
        jointFixes.putAll(fixes);
        jointRots.putAll(rots);
        fillWhy.putAll(why);
        jointGapAir.addAll(air);
        jointButt.addAll(butt);
        return new Layout(each(of, Layout::lines), each(of, Layout::shortened), each(of, Layout::gaps), each(of, Layout::need), each(of, Layout::lineComplete), each(of, Layout::heights),
                each(of, Layout::offs), each(of, Layout::steep), all.stream().allMatch(Layout::complete),
                all.stream().flatMap(l -> l.replaced().stream()).collect(java.util.stream.Collectors.toCollection(ArrayList::new)),
                all.stream().flatMap(l -> l.chosen().stream()).collect(java.util.stream.Collectors.toCollection(ArrayList::new)));
    }

    /** @return per segment its own entry of its group's layout */
    private static <T> List<T> each(Layout[] of, java.util.function.Function<Layout, List<T>> f) {
        List<T> out = new ArrayList<>();
        for (int i = 0; i < of.length; i++) out.add(f.apply(of[i]).get(i));
        return out;
    }

    /** @param noReach run ends ({@code line * 2 + end}) whose gap-closing reach into a joint clashed: they keep the gap */
    private static Layout layout(List<Plan.Line> lines, Map<Long, Integer> jointTypes, java.util.Set<Integer> noReach) {
        // Run ends reaching into a joint to close a gap: {line, end, index of that piece in the line's pieces}.
        List<int[]> reaches = new ArrayList<>();
        // Run ends laid over their joint by the player's choice: {line, end, dy, off, shift} (where that fit puts the end piece).
        List<int[]> chosenEnds = new ArrayList<>();
        jointNotes.clear();
        jointMatch.clear();
        jointGapAir.clear();
        jointButt.clear();
        jointFixes.clear();
        fillWhy.clear();
        jointRots.clear();
        jointOuts.clear();
        List<List<Placed>> out = new ArrayList<>();
        List<Integer> shortened = new ArrayList<>(), need = new ArrayList<>();
        List<int[]> gaps = new ArrayList<>();
        List<Boolean> lineComplete = new ArrayList<>();
        List<int[]> heights = new ArrayList<>(), offs = new ArrayList<>();
        // Joint pieces: where each sits (line, index) and the levels of the run pieces next to it.
        Map<Long, int[]> jointAt = new HashMap<>();
        Map<Long, List<int[]>> jointNext = new HashMap<>();
        boolean complete = true;
        // Endpoints: which lines meet at each cell.
        Map<Long, List<int[]>> at = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            Plan.Line l = lines.get(i);
            at.computeIfAbsent(key(l.x0(), l.z0()), k -> new ArrayList<>()).add(new int[]{i, 0});
            at.computeIfAbsent(key(l.x1(), l.z1()), k -> new ArrayList<>()).add(new int[]{i, 1});
        }
        Map<Long, Placed> joints = new HashMap<>();
        // Butt joints: {x0, z0, x1, z1, owner line, 1 = only because the joint piece is still loading}.
        Map<Long, int[]> butts = new HashMap<>();
        // Built segments with their pieces stored: those pieces as built, their joint pieces registered first so new
        // runs attach to them (fixed: never moved or re-levelled).
        Map<Integer, List<Placed>> frozenLines = new HashMap<>();
        java.util.Set<Long> fixed = new java.util.HashSet<>();
        // Built T pieces a new arm turns into a cross: cell -> {line, piece}.
        Map<Long, Object[]> upgraded = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            Plan.Line l = lines.get(i);
            List<Plan.BuiltPiece> stored = l.built() ? builtPieces.get(PlanBuilt.lineKey(l)) : null;
            if (stored == null || stored.isEmpty()) continue;
            PieceCatalogPlace.along = l;
            List<Placed> ps = new ArrayList<>();
            boolean loading = false;
            for (Plan.BuiltPiece b : stored) {
                Placed p = frozen(l.pack(), b);
                if (p == null) loading = true;
                else ps.add(p);
            }
            ps.replaceAll(p -> builtLevel(l.pack(), p, ps));
            frozenLines.put(i, ps);
            if (loading) complete = false;
            for (Placed p : new ArrayList<>(ps))
                if (p.joint())
                    for (int[] e : l.ends())
                        if (covers(p.box(), e) && !joints.containsKey(key(e[0], e[1]))) {
                            // A built T a new arm makes a cross: out of the layout, the new arm places the cross.
                            if (upgrade(lines, at.get(key(e[0], e[1])), l, p)) {
                                ps.remove(p);
                                upgraded.put(key(e[0], e[1]), new Object[]{i, p});
                                continue;
                            }
                            joints.put(key(e[0], e[1]), p);
                            fixed.add(key(e[0], e[1]));
                        }
        }
        // Per line, for the seam levelling after the joints: the run pieces in order and their levels.
        Map<Integer, List<Integer>> lineRun = new HashMap<>();
        Map<Integer, int[]> lineLv = new HashMap<>();
        // Roads following the ground, held to one block a seam once the joints have set their ends (below).
        Map<Integer, Climb> climbs = new HashMap<>();
        for (int i = 0; i < lines.size(); i++) {
            Plan.Line l = lines.get(i);
            PieceCatalogPlace.along = l;
            List<Placed> placed = new ArrayList<>();
            out.add(placed);
            if (frozenLines.containsKey(i)) {
                placed.addAll(frozenLines.get(i));
                // Its run pieces nearest each end, as built: a new joint there stands at their level.
                List<Integer> idx = new ArrayList<>();
                List<int[]> rb = new ArrayList<>();
                for (int q = 0; q < placed.size(); q++)
                    if (!placed.get(q).joint()) {
                        idx.add(q);
                        rb.add(placed.get(q).box());
                    }
                for (int[] e : l.ends()) {
                    int n = PieceLayoutHeights.nearest(rb, e);
                    if (n >= 0) jointNext.computeIfAbsent(key(e[0], e[1]), x -> new ArrayList<>()).add(new int[]{i, idx.get(n), 0, PieceLayoutHeights.BUILT, 0});
                }
                lineComplete.add(true);
                heights.add(new int[]{Integer.MIN_VALUE, Integer.MIN_VALUE});
                offs.add(new int[2]);
                shortened.add(0);
                gaps.add(null);
                need.add(Integer.MAX_VALUE);
                continue;
            }
            Map<String, PieceSets.Family> fs = families(l.pack());
            PieceSets.Family f = familyOf(l.pack(), l.family());
            List<PieceSets.Group> straights = f == null ? List.of() : groups(l.pack(), f, PieceSets.Role.STRAIGHT);
            if (straights.isEmpty()) {
                complete &= fs != null;
                lineComplete.add(fs != null);
                heights.add(new int[]{Integer.MIN_VALUE, Integer.MIN_VALUE});
                offs.add(new int[2]);
                shortened.add(0);
                gaps.add(null);
                need.add(Integer.MAX_VALUE);
                continue;
            }
            int[] a = {l.x0(), l.z0()}, b = {l.x1(), l.z1()};
            int dir = PieceLayout.dir(a, b), len = Math.max(Math.abs(b[0] - a[0]), Math.abs(b[1] - a[1])) + 1;
            PieceSets.Piece primary = primary(l, i);
            int width = primary.across();
            int[] off = new int[2];
            boolean[] free = new boolean[2];
            boolean aligned = false, ok = true;
            int shift = 0;
            // Per end, the end piece's height over its joint (the player's alignment).
            int[] endDy = new int[2];
            // End caps: {piece, quarter turns, the run's shift relative to a cap on the line}, placed once the shift is known.
            Object[][] caps = new Object[2][];
            for (int end = 0; end < 2; end++) {
                int[] c = end == 0 ? a : b;
                int d = end == 0 ? dir : (dir + 2) % 4;
                long k = key(c[0], c[1]);
                List<int[]> meet = new ArrayList<>();
                for (int[] m : at.get(k))
                    if (m[0] != i && lines.get(m[0]).pack().equals(l.pack()) && sameFamily(lines.get(m[0]), l)) meet.add(m);
                if (meet.isEmpty()) {
                    free[end] = true;
                    // A free end: its cap, a tower when chosen (laid out like a joint with one run), or nothing.
                    int endType = Plan.jointType(jointTypes.get(Plan.cell(c[0], c[1])));
                    List<PieceSets.Role> endRoles = PieceLayout.jointRoles(endType, 1, false, l.towers());
                    PieceSets.Role endRole = null;
                    for (PieceSets.Role r : endRoles) if (!groups(l.pack(), f, r).isEmpty()) {
                        endRole = r;
                        break;
                    }
                    if (endRole == PieceSets.Role.TOWER && !joints.containsKey(k)) {
                        jointLoading = false;
                        Placed tower = joint(l, f, c, d, meet, lines, i, primary, width, endType, Plan.jointOrient(jointTypes.get(Plan.cell(c[0], c[1]))));
                        if (tower != null) {
                            joints.put(k, tower);
                            jointAt.put(k, new int[]{i, placed.size()});
                            placed.add(tower);
                            free[end] = false;
                        } else if (jointLoading) ok = false;
                    }
                    Placed endTower = joints.get(k);
                    if (endTower != null) {
                        free[end] = false;
                        int[] jb = endTower.box();
                        off[end] = PieceLayout.reach(c, d, jb);
                        PieceLayout.Grid jg = grid(l.pack(), endTower.path(), endTower.turns()), sg = grid(l.pack(), primary.path(), sturn(primary, dir, l.flip()));
                        if (jg != null && sg != null) {
                            PieceLayout.Fit ft = PieceLayout.fit(c, d, jb, jg, sg, width, primary.run(), Math.max(3, width));
                            noteFit(Plan.cell(c[0], c[1]), ft);
                            endDy[end] = ft.dy();
                            if (ft.overlap()) chosenEnds.add(new int[]{i, end, ft.dy(), ft.off(), ft.shift()});
                            off[end] = ft.off();
                            if (end == 0 || !aligned) {
                                shift = ft.shift();
                                aligned = true;
                            }
                        }
                        continue;
                    }
                    List<PieceSets.Group> capGroups = endRole == PieceSets.Role.END ? groups(l.pack(), f, PieceSets.Role.END) : List.of();
                    if (!capGroups.isEmpty()) {
                        PieceSets.Piece cap = capGroups.get(0).pickAs(primary(l, 0), l.level(), i);
                        int[] cb = PieceLayout.boxes(c, d, 0, List.of(cap.run()), cap.across(), 0).get(0);
                        PieceLayout.Grid sg = grid(l.pack(), primary.path(), sturn(primary, dir, l.flip()));
                        int turns = Math.floorMod((d + 2) % 4 - cap.nativeDir(), 4), rel = 0;
                        double bestScore = -1;
                        for (int k2 = turns; k2 < turns + 4; k2 += 2) {
                            PieceLayout.Grid cg = grid(l.pack(), cap.path(), k2);
                            if (cg == null || sg == null) {
                                ok &= failed(l.pack(), cg == null ? cap.path() : primary.path());
                                continue;
                            }
                            double sc = PieceLayoutJoints.faceScore(c, d, cb, cg, sg, width, primary.run());
                            if (sc > bestScore + 1e-9) {
                                bestScore = sc;
                                turns = k2;
                                int[] att = PieceLayoutJoints.attach(c, d, cb, cg, sg, width, primary.run(), Math.max(3, width));
                                off[end] = att[0];
                                rel = att[1];
                            }
                        }
                        if (bestScore < 0) off[end] = cap.run();
                        caps[end] = new Object[]{cap, turns, rel};
                    }
                    continue;
                }
                Placed joint = joints.get(k);
                // A built segment never owns a new joint (it wouldn't be built): an unbuilt one meeting there places it.
                boolean defer = false;
                if (l.built()) for (int[] m : meet) defer |= !lines.get(m[0]).built();
                if (defer && joint == null && !butts.containsKey(k)) continue;
                if (joint == null && !butts.containsKey(k)) {
                    jointLoading = false;
                    Integer jv = jointTypes.get(Plan.cell(c[0], c[1]));
                    joint = joint(l, f, c, d, meet, lines, i, primary, width, Plan.jointType(jv), Plan.jointOrient(jv));
                    if (joint != null) {
                        joints.put(k, joint);
                        jointAt.put(k, new int[]{i, placed.size()});
                        placed.add(joint);
                    } else {
                        // No joint piece: one line runs through the joint square, the others stop at its face.
                        int[] who = new int[meet.size() + 1], dirs = new int[who.length], widths = new int[who.length];
                        List<int[]> all = new ArrayList<>(meet);
                        all.add(new int[]{i, end});
                        all.sort(java.util.Comparator.comparingInt(m -> m[0]));
                        for (int n = 0; n < all.size(); n++) {
                            Plan.Line o = lines.get(all.get(n)[0]);
                            int od = PieceLayout.dir(new int[]{o.x0(), o.z0()}, new int[]{o.x1(), o.z1()});
                            who[n] = all.get(n)[0];
                            dirs[n] = all.get(n)[1] == 0 ? od : (od + 2) % 4;
                            PieceSets.Piece op = primary(o, who[n]);
                            widths[n] = op == null ? width : op.across();
                        }
                        int[] sq = PieceLayout.square(c, dirs, widths);
                        butts.put(k, new int[]{sq[0], sq[1], sq[2], sq[3], who[PieceLayout.owner(dirs)], jointLoading ? 1 : 0});
                        if (!jointLoading) jointButt.add(Plan.cell(c[0], c[1]));
                    }
                }
                if (joint != null) {
                    int[] jb = joint.box();
                    off[end] = PieceLayout.reach(c, d, jb);
                    // The run meets the joint's body (trim skipped) and lines up with its face; the sideways shift from
                    // the start's joint, else the end's (lateral positions don't depend on where along the run).
                    PieceLayout.Grid jg = grid(l.pack(), joint.path(), joint.turns()), sg = grid(l.pack(), primary.path(), sturn(primary, dir, l.flip()));
                    if (sg == null && !failed(l.pack(), primary.path())) ok = false;
                    if (jg != null && sg != null) {
                        // In the joint's own frame (as it was chosen), turned back.
                        int rot = jointRots.getOrDefault(Plan.cell(c[0], c[1]), 0), dC = Math.floorMod(d - rot, 4);
                        PieceLayout.Grid jgC = grid(l.pack(), joint.path(), PieceLayout.orient(joint.turns(), -rot)), sgC = grid(l.pack(), primary.path(), sturn(primary, dir, l.flip()) - rot);
                        PieceLayout.Fit ft = jgC == null || sgC == null ? PieceLayout.fit(c, d, jb, jg, sg, width, primary.run(), Math.max(3, width), jointFixes.getOrDefault(Plan.cell(c[0], c[1]), Map.of()).get(d))
                                : PieceLayout.fitBack(c, dC, roadRun(c, d, dC, rot, PieceLayout.rotBox(c, jb, -rot), jgC, sgC, width, primary.run(),
                                PieceLayoutAlign.fitWith(c, dC, PieceLayout.rotBox(c, jb, -rot), jgC, sgC, width, primary.run(), Math.max(3, width),
                                // The player's alignment as seen on the world's joint (a legacy world shift converted there).
                                PieceLayoutAlign.relAlign(PieceLayoutAlign.alignAt(jg, sg, d), c, d, jb, width), jointFixes.getOrDefault(Plan.cell(c[0], c[1]), Map.of()).get(d))),
                                width, primary.run(), rot);
                        noteFit(Plan.cell(c[0], c[1]), ft);
                        endDy[end] = ft.dy();
                        if (ft.overlap()) chosenEnds.add(new int[]{i, end, ft.dy(), ft.off(), ft.shift()});
                        off[end] = ft.off();
                        if (end == 0 || !aligned) {
                            shift = ft.shift();
                            aligned = true;
                        }
                    }
                } else {
                    int[] bt = butts.get(k);
                    off[end] = PieceLayout.offset(c, d, bt, bt[4] == i);
                    if (bt[5] == 1) ok = false;
                    // A branch onto the owner's side meets its body like a joint piece (the box may hold a margin).
                    Plan.Line o = lines.get(bt[4]);
                    int od = PieceLayout.dir(new int[]{o.x0(), o.z0()}, new int[]{o.x1(), o.z1()});
                    PieceSets.Piece op = primary(o, bt[4]);
                    if (bt[4] != i && d % 2 != od % 2 && op != null) {
                        int oout = o.x0() == c[0] && o.z0() == c[1] ? od : (od + 2) % 4;
                        PieceLayout.Grid og = grid(o.pack(), op.path(), sturn(op, od, o.flip())), sg = grid(l.pack(), primary.path(), sturn(primary, dir, l.flip()));
                        if (og != null && sg != null) {
                            int[] ob = PieceLayout.boxes(c, oout, PieceLayout.offset(c, oout, bt, true), List.of(op.run()), op.across(), 0).get(0);
                            // The branch stays on its own line (shift 0): a search over shifts moved it up to 3 cells sideways to match the owner's side
                            // (Colonial streets, no corner piece: both legs of an L 2 cells off their lines, the gap count wrong).
                            int[] att = PieceLayoutJoints.attach(c, d, ob, og, sg, width, primary.run(), 0);
                            off[end] = att[0];
                            if (end == 0 || !aligned) {
                                shift = att[1];
                                aligned = true;
                            }
                        }
                    }
                }
            }
            // Caps sit across from the run: on the line when no joint set the run's shift, else moved with it.
            for (int end = 0; end < 2; end++) {
                if (caps[end] == null) continue;
                PieceSets.Piece cap = (PieceSets.Piece) caps[end][0];
                int rel = (Integer) caps[end][2];
                if (!aligned) {
                    shift = rel;
                    aligned = true;
                }
                int[] c = end == 0 ? a : b;
                int[] cb = PieceLayout.boxes(c, end == 0 ? dir : (dir + 2) % 4, 0, List.of(cap.run()), cap.across(), shift - rel).get(0);
                Placed p = place(l.pack(), cap.path(), (Integer) caps[end][1], cb, PieceSets.Role.END);
                if (p == null) ok &= failed(l.pack(), cap.path());
                else placed.add(p);
            }
            // The run between the joints / caps: a gate in the middle when asked, straights around it.
            int n = len - off[0] - off[1];
            List<PieceSets.Group> gates = l.gate() ? groups(l.pack(), f, PieceSets.Role.GATE) : List.of();
            // Lengths of the straights as picked for this line (levels can change a piece's size), same width only.
            int[] lens = runLengths(l);
            need.add(PieceLayout.need(off[0], off[1], lens));
            offs.add(off.clone());
            List<Integer> tiles = new ArrayList<>();
            List<PieceSets.Piece> tilePieces = new ArrayList<>();
            int used;
            if (!gates.isEmpty() && n >= gates.get(0).first().run()) {
                PieceSets.Piece gate = gates.get(0).pickAs(primary(l, 0), l.level(), i);
                int left = (n - gate.run()) / 2;
                List<Integer> l1 = PieceLayout.fill(left, lens), l2 = PieceLayout.fill(n - gate.run() - left, lens);
                for (int x : l1) tiles.add(x);
                tiles.add(-1);
                for (int x : l2) tiles.add(x);
                used = gate.run() + l1.stream().mapToInt(Integer::intValue).sum() + l2.stream().mapToInt(Integer::intValue).sum();
                for (int t : tiles) tilePieces.add(t < 0 ? gate : straightOf(straights, width, t, l, i * 1000 + tilePieces.size()));
            } else {
                for (int x : PieceLayout.fill(n, lens)) tiles.add(x);
                used = tiles.stream().mapToInt(Integer::intValue).sum();
                for (int t : tiles) tilePieces.add(straightOf(straights, width, t, l, i * 1000 + tilePieces.size()));
            }
            // A gap the main straights leave: filled with the family's shorter pieces of the same width (other levels /
            // variants, end pieces), longest first.
            if (n - used > 0) {
                List<PieceSets.Piece> fillers = new ArrayList<>();
                for (PieceSets.Role r : List.of(PieceSets.Role.STRAIGHT, PieceSets.Role.END))
                    fillers.addAll(PieceSets.runPieces(groups(l.pack(), f, r), runNumber(l), width));
                fillers.sort((x, y) -> y.run() - x.run());
                // Never next to a joint (their faces weren't matched against it): between two main pieces, or at a free
                // end; with neither, the gap stays.
                int main = tiles.size(), fat = main >= 2 ? main / 2 : free[1] ? main : free[0] ? 0 : -1;
                for (PieceSets.Piece p : fat < 0 ? List.<PieceSets.Piece>of() : fillers)
                    while (p.run() <= n - used) {
                        tiles.add(fat, p.run());
                        tilePieces.add(fat, p);
                        used += p.run();
                    }
            }
            int left = Math.max(0, n - used), start0 = Integer.MIN_VALUE;
            // Between two joints a 1-2 cell gap closes when straights one or two cells longer fit, reaching that much
            // into a joint without breaking it (tried at the start's joint, then the end's).
            Placed ja = joints.get(key(a[0], a[1])), jz = joints.get(key(b[0], b[1]));
            int[] ov = left > 0 && left <= 2 && gates.isEmpty() && ja != null && jz != null ? PieceLayout.overlapFill(n, lens, 2) : null;
            int reachEnd = -1;
            if (ov != null) {
                List<PieceSets.Piece> ps = new ArrayList<>();
                List<Integer> rl = new ArrayList<>();
                for (int k = 1; k < ov.length; k++) {
                    ps.add(straightOf(straights, width, ov[k], l, i * 1000 + k));
                    rl.add(ov[k]);
                }
                for (int s0 : new int[]{off[0] - ov[0], off[0]}) {
                    int e = s0 == off[0] ? ps.size() - 1 : 0, je = s0 == off[0] ? 1 : 0;
                    // Never into a built joint (it is re-levelled later and can't be re-checked): that end keeps its gap.
                    if (noReach.contains(i * 2 + je) || fixed.contains(je == 1 ? key(b[0], b[1]) : key(a[0], a[1]))) continue;
                    Placed probe = place(l.pack(), ps.get(e).path(), sturn(ps.get(e), dir, l.flip()), PieceLayout.boxes(a, dir, s0, rl, width, shift).get(e), PieceSets.Role.STRAIGHT);
                    if (probe == null || clashOrUnknown(jointPack(lines, je == 1 ? b : a, l.pack()), je == 1 ? jz : ja, l.pack(), probe)) continue;
                    reachEnd = je;
                    tiles.clear();
                    tiles.addAll(rl);
                    tilePieces.clear();
                    tilePieces.addAll(ps);
                    used = n + ov[0];
                    left = 0;
                    start0 = s0;
                    break;
                }
            }
            // Fill gaps (opt-in per segment): a straight of the run cropped to the uncovered cells, in its own cells
            // (nothing overlaps), its window picked so its edges continue the neighbours' pattern.
            int fillAt = -1;
            String fillPath = null;
            if (l.fill() && left > 0 && !gates.isEmpty()) fillWhy.put(i, "gate");
            if (l.fill() && left > 0 && gates.isEmpty() && start0 == Integer.MIN_VALUE) {
                // Why it stays open if nothing fits: a piece still loading (transient) beats one failed for good beats no source.
                String why = null;
                boolean alongX = dir % 2 == 0, up = dir < 2;
                int m = tiles.size();
                // Between two pieces of the run (their faces were made to meet); with fewer, at either end.
                List<Integer> ats = new ArrayList<>();
                for (int k = m < 2 ? 0 : 1; k <= (m < 2 ? m : m - 1); k++) ats.add(k);
                // Sources: the run's own straights, then one of each length of its kind; each path once.
                Map<String, PieceSets.Piece> srcs = new LinkedHashMap<>();
                for (int k = 0; k < m; k++) if (tiles.get(k) > left) srcs.putIfAbsent(tilePieces.get(k).path(), tilePieces.get(k));
                for (int len0 : lens) if (len0 > left) srcs.putIfAbsent(straightOf(straights, width, len0, l, i * 1000 + 999).path(), straightOf(straights, width, len0, l, i * 1000 + 999));
                double[] best = null;
                PieceSets.Piece fillSrc = null;
                for (PieceSets.Piece src : srcs.values()) {
                    int st = sturn(src, dir, l.flip());
                    PieceLayout.Grid gs = grid(l.pack(), src.path(), st);
                    Blueprint bp0 = rotated(l.pack(), src.path(), 0);
                    if (gs == null || bp0 == null) {
                        boolean gone = failed(l.pack(), src.path());
                        ok &= gone;
                        why = gone ? (why == null || why.startsWith("failed") ? "failed " + src.path() : why) : "loading";
                        continue;
                    }
                    for (int k0 : ats) {
                        PieceSets.Piece pv = k0 > 0 ? tilePieces.get(k0 - 1) : null, nx = k0 < m ? tilePieces.get(k0) : null;
                        PieceLayout.Grid gp = pv == null ? null : grid(l.pack(), pv.path(), sturn(pv, dir, l.flip())), gn = nx == null ? null : grid(l.pack(), nx.path(), sturn(nx, dir, l.flip()));
                        if (pv != null && gp == null || nx != null && gn == null) {
                            String bad = (pv != null && gp == null ? pv : nx).path();
                            boolean gone = failed(l.pack(), bad);
                            ok &= gone;
                            why = gone ? (why == null || why.startsWith("failed") ? "failed " + bad : why) : "loading";
                            continue;
                        }
                        int r = left;
                        double[] w = PieceLayoutCrops.cropWindow(gs, r, alongX, up ? gp : gn, up ? gn : gp, x -> {
                            int[] u = PieceLayoutCrops.unturnedWindow(st, alongX, x, r, bp0.getSizeX(), bp0.getSizeZ());
                            return Crops.cut(bp0, new int[]{u[0], u[1], r}).size();
                        });
                        if (w == null) continue;
                        // Ties: the run's middle.
                        double score = w[1] * 1000 - w[2] * 10 - Math.abs(2 * k0 - m) * 0.01;
                        if (best != null && score <= best[0]) continue;
                        int[] u = PieceLayoutCrops.unturnedWindow(st, alongX, (int) w[0], r, bp0.getSizeX(), bp0.getSizeZ());
                        best = new double[]{score};
                        fillAt = k0;
                        fillPath = PieceLayoutCrops.cropPath(src.path(), u[0], u[1], r);
                        fillSrc = src;
                    }
                }
                if (fillAt < 0) fillWhy.put(i, why != null ? why : srcs.isEmpty() ? "no_source" : "no_window");
                if (fillAt >= 0) {
                    tiles.add(fillAt, left);
                    tilePieces.add(fillAt, fillSrc);
                    used = n;
                    left = 0;
                }
            }
            shortened.add(left);
            // What can't be covered goes to a free end, so runs always meet their joints.
            int start = start0 != Integer.MIN_VALUE ? start0 : PieceLayout.runStart(off[0], left, free[0], free[1]);
            gaps.add(left == 0 ? null : PieceLayout.boxes(a, dir, start == off[0] ? off[0] + used : off[0], List.of(left), width, shift).get(0));
            List<Integer> runs = new ArrayList<>();
            for (int k = 0; k < tilePieces.size(); k++) runs.add(k == fillAt ? tiles.get(k) : tilePieces.get(k).run());
            List<int[]> boxes = PieceLayout.boxes(a, dir, start, runs, width, shift);
            if (reachEnd >= 0) reaches.add(new int[]{i, reachEnd, placed.size() + (reachEnd == 1 ? tilePieces.size() - 1 : 0)});
            for (int k = 0; k < tilePieces.size(); k++) {
                PieceSets.Piece p = tilePieces.get(k);
                String path = k == fillAt ? fillPath : p.path();
                Placed pl = place(l.pack(), path, sturn(p, dir, l.flip()), boxes.get(k), tiles.get(k) < 0 ? PieceSets.Role.GATE : PieceSets.Role.STRAIGHT);
                if (pl == null) ok &= failed(l.pack(), path);
                else placed.add(pl);
            }
            // Heights: the line's mode for its own pieces in order along the run; joints follow their neighbours below.
            List<Integer> run = new ArrayList<>();
            for (int q = 0; q < placed.size(); q++) if (!placed.get(q).joint()) run.add(q);
            int fdir = dir;
            run.sort(java.util.Comparator.comparingInt(q -> along(placed.get(q).box(), fdir)));
            int[] own = new int[run.size()], hi = new int[run.size()];
            for (int q = 0; q < run.size(); q++) {
                own[q] = placed.get(run.get(q)).level();
                hi[q] = under(placed.get(run.get(q)).box())[1];
            }
            int[] lv = PieceLayoutHeights.levels(l.height(), own, hi, l.dy(), l.base());
            if (l.height() == Plan.FOLLOW || l.height() == Plan.SMOOTH) {
                // A cap or gate and the pieces next to it meet at one level.
                boolean[] special = new boolean[run.size()];
                for (int q = 0; q < run.size(); q++) special[q] = placed.get(run.get(q)).role() != PieceSets.Role.STRAIGHT;
                lv = PieceLayoutHeights.shareSeams(lv, special);
                // A filler (Fill gaps) stands with the higher of its neighbours: one more cell of that piece, not a dent.
                for (int q = 0; q < run.size() && fillAt >= 0; q++)
                    if (PieceLayoutCrops.cropOf(placed.get(run.get(q)).path()) != null && run.size() > 1)
                        lv[q] = Math.max(q > 0 ? lv[q - 1] : Integer.MIN_VALUE, q + 1 < run.size() ? lv[q + 1] : Integer.MIN_VALUE);
            }
            int[] seam = new int[Math.max(0, run.size() - 1)], fill = new int[run.size()];
            java.util.Arrays.fill(fill, -1);
            // Roads following the ground: no seam steps over 1 block and free ends meet their ground (after the joints, below).
            boolean walk = "road".equals(l.tool()) && l.height() == Plan.FOLLOW && !l.built() && run.size() > 1;
            boolean[] pin = new boolean[run.size()], cap = new boolean[run.size()], freeEnd = new boolean[run.size()];
            int[] ground = new int[run.size()], land = new int[run.size()];
            boolean follows = "road".equals(l.tool()) && l.height() == Plan.FOLLOW && !l.built();
            for (int q = 0; q < run.size(); q++) {
                cap[q] = placed.get(run.get(q)).role() == PieceSets.Role.END;
                ground[q] = own[q] + l.dy();
                if (follows) land[q] = land(placed.get(run.get(q)).box(), dir) + l.dy();
            }
            // One piece alone: no climb to spread, but land under it never stays over its deck either.
            int[] c0 = follows && run.size() == 1 ? PieceCatalogClimb.cover(l.pack(), placed.get(run.get(0))) : null;
            if (c0 != null) lv[0] = Math.max(lv[0], PieceLayoutHeights.bounds(ground[0], land[0], c0)[0]);
            for (int end = 0; end < 2 && run.size() > 0; end++) {
                long k = end == 0 ? key(a[0], a[1]) : key(b[0], b[1]);
                // The end tiles a joint or another segment levels are pinned; the others meet the land.
                if (joints.containsKey(k) || at.getOrDefault(k, List.of()).size() > 1) pin[end == 0 ? 0 : run.size() - 1] = true;
                else freeEnd[end == 0 ? 0 : run.size() - 1] = true;
            }
            // A pinned end tile rises over the land under it before its joint takes a level from it.
            for (int q : new int[]{0, run.size() - 1}) {
                int[] c = follows && run.size() > 1 && pin[q] ? PieceCatalogClimb.cover(l.pack(), placed.get(run.get(q))) : null;
                if (c != null) lv[q] = Math.max(lv[q], PieceLayoutHeights.bounds(ground[q], land[q], c)[0]);
            }
            // Follow ground (slopes): slope pieces swapped in for steps, never re-tiled (before the steps by hand).
            if (l.followSlopes() && !l.built() && run.size() > 1) {
                int[] sw = swapSlopes(l, f, primary, placed, run, lv, dir, a, b, at, joints, walk ? ground : null, freeEnd, seam, fill);
                // A slope still loading: laid out again once it has (the steps show until then).
                if (sw == null) ok = false;
                else lv = sw;
            }
            // Pieces stepped by hand (a built segment's pieces never move).
            // (The help scenes lay out on their own plate: the player's steps are not theirs.)
            // The flat level and the Y label are the segment's own, before them.
            int[] lvOwn = lv.clone();
            if (!pieceDy.isEmpty() && !l.built() && groundOverride == null)
                for (int q = 0; q < run.size(); q++) {
                    int[] bx = placed.get(run.get(q)).box();
                    lv[q] += pieceDy.getOrDefault(PlanText.pieceKey(l, bx[0], bx[1]), 0);
                }
            for (int q = 0; q < run.size(); q++) placed.set(run.get(q), relevel(l.pack(), placed.get(run.get(q)), lv[q]));
            lineRun.put(i, run);
            lineLv.put(i, lv);
            if (walk) {
                int[] hand = new int[run.size()];
                for (int q = 0; q < run.size(); q++) hand[q] = lv[q] - lvOwn[q];
                climbs.put(i, new Climb(seam, fill, pin, cap, freeEnd, ground, land, hand));
            }
            int segMax = Integer.MIN_VALUE;
            for (int h : hi) segMax = Math.max(segMax, h);
            boolean flat = l.height() == Plan.FLAT || l.height() == Plan.CHAIN;
            heights.add(new int[]{flat && lvOwn.length > 0 ? lvOwn[0] : Integer.MIN_VALUE, segMax});
            // The run's first piece at each joint: {line, index in placed, follows the joint's level, kind, its height over the joint}.
            if (lv.length > 0)
                for (int end = 0; end < 2; end++) {
                    long k = end == 0 ? key(a[0], a[1]) : key(b[0], b[1]);
                    if (joints.containsKey(k)) jointNext.computeIfAbsent(k, x -> new ArrayList<>()).add(new int[]{i, run.get(end == 0 ? 0 : run.size() - 1), flat || l.built() ? 0 : 1,
                            flat || l.built() ? PieceLayoutHeights.FLAT : PieceLayoutHeights.FOLLOWS, endDy[end]});
                }
            lineComplete.add(ok);
            complete &= ok;
        }
        // One level at every joint: the joint stands as high as its own ground or the first piece of any run meeting
        // it, and those first pieces (follow / smooth runs) rise to it; a run steps only further away.
        // A built joint keeps its level (the world has its blocks); the new runs' first pieces take it, up or down.
        for (long k : fixed) {
            int level = joints.get(k).level();
            for (int[] n : jointNext.getOrDefault(k, List.of())) if (n[2] == 1) setTo(out, lines, lineRun, lineLv, n, level + n[4]);
        }
        for (var en : jointAt.entrySet()) {
            int[] where = en.getValue();
            List<Placed> ps = out.get(where[0]);
            Placed j = ps.get(where[1]);
            List<int[]> next = jointNext.getOrDefault(en.getKey(), List.of());
            int[] nb = new int[next.size()], kinds = new int[next.size()], dys = new int[next.size()];
            boolean anyBuilt = false;
            for (int q = 0; q < nb.length; q++) {
                nb[q] = out.get(next.get(q)[0]).get(next.get(q)[1]).level();
                dys[q] = next.get(q)[4];
                kinds[q] = next.get(q)[3];
                anyBuilt |= kinds[q] == PieceLayoutHeights.BUILT;
            }
            // Next to a built segment: its level, so the new joint and runs join it flush.
            // A road joint too: land under it never stays over its deck.
            Plan.Line jl = lines.get(where[0]);
            PieceCatalogPlace.along = jl;
            int[] jc = "road".equals(jl.tool()) && jl.height() == Plan.FOLLOW && !jl.built() ? PieceCatalogClimb.cover(jl.pack(), j) : null;
            int jown = jc == null ? j.level() : Math.max(j.level(), PieceLayoutHeights.bounds(j.level(), land(j.box(), -1), jc)[0]);
            // Roads / walls set lower than the ground take their joint down with them, as far as the highest of them.
            int[] set = new int[next.size()];
            for (int q = 0; q < set.length; q++) set[q] = lines.get(next.get(q)[0]).dy();
            int level = PieceLayoutHeights.jointLevel(jown + PieceLayoutHeights.sunk(set), nb, kinds, dys);
            ps.set(where[1], relevel(lines.get(where[0]).pack(), j, level));
            for (int[] n : next)
                if (n[2] == 1 && anyBuilt) setTo(out, lines, lineRun, lineLv, n, level + n[4]);
                else if (n[2] == 1) raiseTo(out, lines, lineRun, lineLv, n, level + n[4]);
        }
        Map<Integer, Integer> steepAt = climb(out, lines, lineRun, climbs, at, joints);
        // Too steep to walk: the piece where the step stays, {x0, z0, x1, z1, level} (an amber box and the hint there).
        List<int[]> steep = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Integer q = steepAt.get(i);
            Placed p = q == null ? null : out.get(i).get(q);
            steep.add(p == null ? null : new int[]{p.box()[0], p.box()[1], p.box()[2], p.box()[3], p.level()});
        }
        // A run end reaching into a joint is checked again at the final levels, against the joint and every piece in
        // its box: any clash lays the plan out again with that end keeping its gap.
        for (int[] r : reaches) {
            Plan.Line l = lines.get(r[0]);
            int[] c = r[1] == 0 ? new int[]{l.x0(), l.z0()} : new int[]{l.x1(), l.z1()};
            int[] where = jointAt.get(key(c[0], c[1]));
            if (where == null || r[2] >= out.get(r[0]).size()) continue;
            Placed p = out.get(r[0]).get(r[2]), j = out.get(where[0]).get(where[1]);
            boolean bad = false;
            for (int li = 0; li < out.size() && !bad; li++)
                for (Placed q : out.get(li))
                    if (q != p && (q == j || overlaps(q.box(), j.box())) && clashOrUnknown(lines.get(li).pack(), q, l.pack(), p)) {
                        bad = true;
                        break;
                    }
            if (bad && noReach.add(r[0] * 2 + r[1])) return layout(lines, jointTypes, noReach);
        }
        // The chosen overlaps as finally placed, only where the run end stands exactly where it was chosen: the segment's one
        // shift may come from its other end, a gap may move it, a level may differ (else it would break blocks nobody confirmed).
        List<Placed[]> chosen = new ArrayList<>();
        for (int[] ce : chosenEnds) {
            Plan.Line l = lines.get(ce[0]);
            long k = ce[1] == 0 ? key(l.x0(), l.z0()) : key(l.x1(), l.z1());
            int[] where = jointAt.get(k);
            Placed j = where != null ? out.get(where[0]).get(where[1]) : joints.get(k);
            List<Integer> run = lineRun.get(ce[0]);
            if (j == null || run == null || run.isEmpty()) continue;
            Placed p = out.get(ce[0]).get(run.get(ce[1] == 0 ? 0 : run.size() - 1));
            int[] c = ce[1] == 0 ? new int[]{l.x0(), l.z0()} : new int[]{l.x1(), l.z1()};
            int dir = PieceLayout.dir(new int[]{l.x0(), l.z0()}, new int[]{l.x1(), l.z1()}), d = ce[1] == 0 ? dir : (dir + 2) % 4, w = p.box()[d % 2 == 0 ? 3 : 2] - p.box()[d % 2 == 0 ? 1 : 0] + 1;
            if (PieceLayoutJoints.chosenHolds(c, d, ce[3], ce[4], w, p.box(), p.level(), j.level(), ce[2])) chosen.add(new Placed[]{j, p});
        }
        List<Swap> replaced = replaceBuilt(lines, out, at, jointAt, frozenLines, upgraded, lineComplete);
        complete &= !lineComplete.contains(false);
        // A gap cell a piece of the same tool (a wide corner box) already covers isn't open: count only the bare ones. A wall's
        // box over a road's gap doesn't count: the road is still open under it.
        for (int i = 0; i < gaps.size(); i++) {
            int[] g = gaps.get(i);
            if (g == null) continue;
            int bare = 0;
            boolean alongX = lines.get(i).x0() != lines.get(i).x1();
            // Slices across the run: open unless every cell of it is covered.
            for (int u = alongX ? g[0] : g[1]; u <= (alongX ? g[2] : g[3]); u++) {
                boolean open = false;
                for (int v = alongX ? g[1] : g[0]; v <= (alongX ? g[3] : g[2]) && !open; v++) {
                    int x = alongX ? u : v, z = alongX ? v : u;
                    boolean hit = false;
                    for (int j = 0; j < out.size() && !hit; j++) {
                        if (!lines.get(j).tool().equals(lines.get(i).tool())) continue;
                        for (Placed q : out.get(j)) hit |= q.box()[0] <= x && x <= q.box()[2] && q.box()[1] <= z && z <= q.box()[3];
                    }
                    open = !hit;
                }
                if (open) bare++;
            }
            if (bare < shortened.get(i)) shortened.set(i, bare);
            if (bare == 0) gaps.set(i, null);
        }
        return new Layout(out, shortened, gaps, need, lineComplete, heights, offs, steep, complete, replaced, chosen);
    }

    /**
     * Per line of the last layout whose Fill gaps left cells open, why: "loading" (a piece still loading: try again),
     * "failed &lt;path&gt;" (a piece that never loads), "no_source" (no straight longer than the gap), "no_window", "gate".
     */
    static final Map<Integer, String> fillWhy = new HashMap<>();

    // Per joint cell, from the last layout: {role ordinal, cells the meeting runs leave uncovered, the same with a
    // tower (-1: no tower)}, for the edit-mode labels and the "try Tower" hint.
    static final Map<Long, int[]> jointNotes = new HashMap<>();
    // Per joint cell from the last layout: its configuration's set run alignments by direction out ({@link PieceLayoutAlign.JointFix}).
    static final Map<Long, Map<Integer, int[]>> jointFixes = new HashMap<>();
    // Per joint cell from the last layout: the quarter turns from its configuration's frame to the world.
    static final Map<Long, Integer> jointRots = new HashMap<>();
    // Per road corner cell turned off its contact pick in the last layout: its two arms' directions out (its runs keep to its outer edge).
    static final Map<Long, int[]> jointOuts = new HashMap<>();
    /** Per joint cell from the last layout: the least match of the runs meeting it ({@link PieceLayout.Fit#match}, 1 = continuous). */
    static final Map<Long, Double> jointMatch = new HashMap<>();
    /** Per joint cell from the last layout: a run stops at the joint's box (its ring is air an overlap would clear). */
    static final java.util.Set<Long> jointGapAir = new java.util.HashSet<>();
    /** Joint cells laid as a butt joint (the family has no piece for them: no corner / T / cross), for the planner's hint. */
    static final java.util.Set<Long> jointButt = new java.util.HashSet<>();

    // Set by joint() when it returned null only because a blueprint is still loading.
    static boolean jointLoading;
}
