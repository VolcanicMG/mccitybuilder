package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.storage.rendering.RenderingCache;
import com.ldtteam.structurize.storage.rendering.types.BlueprintPreviewData;
import com.minecolonies.api.colony.IColonyView;
import com.minecolonies.api.colony.buildings.views.IBuildingView;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanText;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import com.volcanicmg.mccitybuilder.planner.PlanMove;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import static com.volcanicmg.mccitybuilder.client.PlanSingles.*;
import static com.volcanicmg.mccitybuilder.client.PlanRender.*;
import static com.volcanicmg.mccitybuilder.client.PlanCommit.*;
import static com.volcanicmg.mccitybuilder.client.PlanLines.*;
import static com.volcanicmg.mccitybuilder.client.PlanBatches.*;

/**
 * Plan mode: ghosts dropped into a plan instead of being built, shown as Structurize previews with their footprints
 * (green, or red with a conflict), edited one at a time (select by clicking its box; arrows, PgUp/PgDn, R, M, [ ],
 * Delete), saved per world and colony under {@code mccitybuilder/plans/}, and committed together: survival places
 * the huts it has items for (then build requests), creative pastes everything through the server part one at a time
 * (or Structurize's pretty paste without it).
 */
final class PlanView {
    static boolean on;
    static List<Plan.Entry> entries = new ArrayList<>();
    static List<Plan.Conflict> conflicts = List.of();
    static int selected = -1;
    private static Path file;
    static int previews;
    static boolean dirty = true;
    // Commit queue: creative requests go one at a time, each waiting for its building (or a short time).
    static final Deque<Object> queue = new ArrayDeque<>();
    static Object waitingFor;
    // Drawn road / wall segments, their computed blocks (client terrain) and whether each has a conflict.
    static List<Plan.Line> lines = new ArrayList<>();
    /** Joint type per joint cell ({@link Plan#cell}); missing = auto. */
    static Map<Long, Integer> jointTypes = new HashMap<>();
    /** Single planned pieces stepped by hand (cell of the piece's box corner to blocks); saved with the plan, never moves a built piece. */
    static Map<String, Integer> pieceDy = new HashMap<>();
    /** Built segments' pieces as built ({@link PlanBuilt#lineKey}); built segments without them (older plans) are laid out once and frozen. */
    static Map<String, List<Plan.BuiltPiece>> builtPieces = new HashMap<>();
    /** Bumped whenever {@link #builtPieces} changes (what is derived from it is worked out again only then). */
    static int builtVersion;
    static List<int[]> lineOffs = new ArrayList<>();
    static List<Integer> lineNeed = new ArrayList<>();
    /** Per joint cell from the last plan layout: {role, uncovered cells, the same with a tower} (edit-mode labels). */
    static Map<Long, int[]> jointNotes = new HashMap<>();
    static Map<Long, Double> jointMatch = new HashMap<>();
    static java.util.Set<Long> jointGapAir = new java.util.HashSet<>();
    static List<List<PieceCatalog.Placed>> linePieces = new ArrayList<>();
    static List<Boolean> lineBad = new ArrayList<>();
    static List<Integer> lineShort = new ArrayList<>();
    static List<int[]> lineGaps = new ArrayList<>();
    // Per segment, the piece too steep to walk to ({@link PieceCatalog.Layout#steep}) or null.
    static List<int[]> lineSteep = new ArrayList<>();
    static List<Boolean> lineComplete = new ArrayList<>();
    // Per segment, the built pieces its new joint replaces (PieceCatalog.Layout#replaced).
    static List<PieceCatalog.Swap> lineReplaced = new ArrayList<>();
    /** The joint / run end pairs the player overlapped on purpose ({@link PieceCatalog.Layout#chosen}): no clash. */
    static List<PieceCatalog.Placed[]> lineChosen = new ArrayList<>();
    static List<int[]> lineHeights = new ArrayList<>();
    static List<List<Boolean>> pieceBad = new ArrayList<>();
    /** Other players' built pieces ({@link Planner#otherPieces}) as they stand, and their packs: fixed, planned pieces mustn't clash. */
    static List<PieceCatalog.Placed> otherPlaced = new ArrayList<>();
    static List<String> otherPacks = new ArrayList<>();
    /** The part of {@link #otherPlaced} drawn grey: other players' (this player's own outside the plan stand as they are). */
    static List<PieceCatalog.Placed> greyPlaced = new ArrayList<>();
    // otherPlaced by the chunks its boxes cover (indexes), and the list of others' pieces it was made for.
    private static Map<Long, List<Integer>> otherByChunk = new HashMap<>();
    private static Object otherFor;
    /** Bumped whenever the planned lines are laid out again (the live segment re-lays out against them). */
    static int layoutVersion;
    static boolean linesDirty = true;
    static int linePreviews;
    static int selectedLine = -1;
    static long waitUntil;
    static final Map<String, CompletableFuture<Blueprint>> loads = new HashMap<>();
    static final Map<String, Blueprint> rotated = new HashMap<>();

    private PlanView() {
    }

    /** Loads the plan for this world and colony (on planner entry). */
    static void load(IColonyView colony) {
        // What a held write still owes goes to the file of the plan being left, before `file` changes (never the stale file over memory).
        flushSave();
        Others.flushFor(colony.getID());
        Minecraft mc = Minecraft.getInstance();
        // Older builds keyed a server's plans by its address as typed, then by its seed alone.
        boolean sp = mc.getSingleplayerServer() != null;
        String typed = "mp_" + (mc.getCurrentServer() != null ? mc.getCurrentServer().ip : "unknown"), seed = sp ? null : serverSeed(mc);
        String world = sp ? "sp_" + mc.getSingleplayerServer().getWorldData().getLevelName() : seed == null ? typed : seed + "_" + serverAddress(mc);
        String dim = colony.getDimension().location().toString(), name = safe(dim) + "_" + colony.getID() + ".txt";
        Path plans = mc.gameDirectory.toPath().resolve("mccitybuilder").resolve("plans");
        file = plans.resolve(safe(world)).resolve(name);
        // Plans saved under an older key or name (ColonyPlanner) are read from there until this one is saved.
        Path typedFile = plans.resolve(safe(typed)).resolve(name), seedFile = seed == null ? typedFile : plans.resolve(safe(seed)).resolve(name);
        // The same world under another address (moved host, other name): its newest plan for this colony.
        Path sibling = sp || seed == null || Files.exists(file) ? null : newestSibling(plans, safe(seed) + "_", name);
        Path old = mc.gameDirectory.toPath().resolve("colonyplanner").resolve(mc.gameDirectory.toPath().resolve("mccitybuilder").relativize(file));
        try {
            Path from = Files.exists(file) ? file : sibling != null ? sibling : !sp && Files.exists(seedFile) ? seedFile : !sp && Files.exists(typedFile) ? typedFile : Files.exists(old) ? old : null;
            String text = from != null ? Files.readString(from) : null;
            entries = new ArrayList<>(PlanText.read(text));
            lines = new ArrayList<>(PlanText.readLines(text));
            jointTypes = new java.util.HashMap<>(PlanText.readJoints(text));
            pieceDy = new java.util.HashMap<>(PlanText.readPieceDy(text));
            builtPieces = new HashMap<>(PlanText.readBuilt(text));
            targets = new HashMap<>();
            targetBuilders = new HashMap<>();
            for (int[] t : PlanText.readTargets(text)) {
                BlockPos at = new BlockPos(t[0], t[1], t[2]);
                targets.put(at, t[3]);
                if (t[4] != 0 || t[5] != 0 || t[6] != 0) targetBuilders.put(at, new BlockPos(t[4], t[5], t[6]));
            }
        } catch (Exception e) {
            CityBuilder.LOGGER.warn("CityBuilder: can't read plan {}", file, e);
            entries = new ArrayList<>();
            lines = new ArrayList<>();
            jointTypes = new HashMap<>();
            pieceDy = new HashMap<>();
            builtPieces = new HashMap<>();
            targets = new HashMap<>();
            targetBuilders = new HashMap<>();
        }
        colonyId = colony.getID();
        colonyDim = colony.getDimension();
        BuildUp.loaded();
        PieceCatalog.builtPieces = builtPieces;
        PieceCatalog.pieceDy = pieceDy;
        builtVersion++;
        PlanAdopt.reset();
        LineUndo.resetUndo();
        builtEntries.clear();
        removalLine.clear();
        selected = -1;
        selectedLine = -1;
        linesDirty = true;
        queue.clear();
        waitingFor = null;
        dirty = true;
        Others.planLoaded(colony.getID());
    }

    /**
     * @return the first part of a server world's plan key: the hashed seed the server gives every client (the same
     * whatever address was typed), or null when it can't be read
     */
    private static String serverSeed(Minecraft mc) {
        try {
            // ponytail: the client keeps it private; read by reflection (vanilla's own obfuscated seed, nothing new leaves the server).
            var f = net.minecraft.world.level.biome.BiomeManager.class.getDeclaredField("biomeZoomSeed");
            f.setAccessible(true);
            return "mp_" + Long.toHexString(f.getLong(mc.level.getBiomeManager()));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /**
     * @return the second part: a hash of the server's address as typed (lower case, default port added, loopback
     * names as one), telling servers apart that share a seed while staying the same when a host's IP changes
     */
    static String serverAddress(Minecraft mc) {
        return Integer.toHexString(Plan.addressKey(mc.getCurrentServer() == null ? "" : mc.getCurrentServer().ip).hashCode());
    }

    /** @return the newest {@code name} in a folder of {@code plans} whose name starts with {@code prefix}, or null */
    private static Path newestSibling(Path plans, String prefix, String name) {
        try (var dirs = Files.list(plans)) {
            return dirs.filter(d -> d.getFileName().toString().startsWith(prefix)).map(d -> d.resolve(name)).filter(Files::exists)
                    .max(java.util.Comparator.comparingLong(f -> f.toFile().lastModified())).orElse(null);
        } catch (java.io.IOException e) {
            return null;
        }
    }

    private static String safe(String s) {
        return s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** Survival: hut position → the level its builder orders go up to ({@link BuildUp}); saved with the plan. */
    static Map<BlockPos, Integer> targets = new HashMap<>();
    /** The builder hut a target's orders go to (absent: any builder); saved with the plan. */
    static Map<BlockPos, BlockPos> targetBuilders = new HashMap<>();
    /** The colony (and its dimension) the plan and targets were loaded for; -1 until a planner opens (and after logout). */
    static int colonyId = -1;
    static net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> colonyDim;

    /** The targets changed: saved with the plan. */
    static void targetsChanged() {
        save();
    }

    /** Logout: nothing of this server's plan stays loaded. */
    static void unload() {
        LineSingle.restoreLifted();
        flushSave();
        file = null;
        colonyId = -1;
        targets = new HashMap<>();
        targetBuilders = new HashMap<>();
        // Blueprints loaded on this connection throw "World mismatch" on the next one.
        loads.clear();
        rotated.clear();
    }

    static void save() {
        dirty = true;
        Others.planChanged();
        if (file == null) return;
        if (System.currentTimeMillis() < holdSaveUntil) {
            savePending = true;
            return;
        }
        savePending = false;
        try {
            Files.createDirectories(file.getParent());
            // Joint types of joints that no longer exist (removed, moved, replaced segments) go.
            PlanMove.pruneJoints(jointTypes, lines);
            Plan.prunePieceDy(pieceDy, lines);
            int had = builtPieces.size();
            PlanBuilt.pruneBuilt(builtPieces, lines);
            if (builtPieces.size() != had) builtVersion++;
            List<int[]> ts = new ArrayList<>();
            targets.forEach((p, lv) -> {
                BlockPos b = targetBuilders.getOrDefault(p, BlockPos.ZERO);
                ts.add(new int[]{p.getX(), p.getY(), p.getZ(), lv, b.getX(), b.getY(), b.getZ()});
            });
            Files.writeString(file, PlanText.write(entries, lines, jointTypes, builtPieces, ts, pieceDy));
        } catch (Exception e) {
            CityBuilder.LOGGER.warn("CityBuilder: can't save plan {}", file, e);
        }
    }

    /** Adds the ghost being placed to the plan. @param hut the hut block, or null for a decoration */
    static void add(Block hut, Blueprints.Hut bp, int level, BlockPos at, RotationMirror rot) {
        int[] r = boundsOf(bp.blueprint());
        String id = hut == null ? null : BuiltInRegistries.BLOCK.getKey(hut).toString();
        entries.add(new Plan.Entry(id, bp.pack(), bp.path(), level, at.getX(), at.getY(), at.getZ(), rot.ordinal(),
                at.getX() + r[0], at.getY() + r[1], at.getZ() + r[2], at.getX() + r[3], at.getY() + r[4], at.getZ() + r[5]));
        selected = entries.size() - 1;
        save();
    }

    // The road / wall tools were on at the last refresh (single pieces shown).
    static boolean singlesShown;
    // Single pieces that clash with a planned, built or other player's piece (worked out with the line pieces' clashes).
    static java.util.Set<Plan.Entry> singleBad = java.util.Set.of();

    // ---- drawn lines ----

    /** Lays out the lines into pieces (when they or the loaded pieces changed), their conflicts and ghosts. */
    static void refreshLines() {
        // An incomplete layout (pieces still loading) is redone when a piece finished loading, or twice a second for
        // what that doesn't count (style folder lists), not every frame.
        PlanAdopt.check();
        long now = System.currentTimeMillis();
        if (!linesDirty && !(waitingForPieces && (PieceCatalog.loadVersion != seenLoads || now - lastTry > 500))) return;
        seenLoads = PieceCatalog.loadVersion;
        lastTry = now;
        PieceCatalog.builtPieces = builtPieces;
        PieceCatalog.pieceDy = pieceDy;
        // Off: the paste order can't be guaranteed end to end (a dropped batch, Build selected, a joint next to a
        // built run), and a joint pasted after a run would clear the run's blocks where its ring is air. See DESIGN.
        com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.jointFirst = false;
        PieceCatalog.Layout lay = PieceCatalog.layout(lines, LineJointMenu.previewTypes());
        layoutVersion++;
        linePieces = lay.lines();
        // Older plans: a built segment without stored pieces is laid out this once and frozen.
        boolean froze = false;
        for (int i = 0; i < lines.size() && i < linePieces.size(); i++) {
            Plan.Line l = lines.get(i);
            String k = PlanBuilt.lineKey(l.x0(), l.z0(), l.x1(), l.z1());
            if (l.built() && !builtPieces.containsKey(k) && lay.lineComplete().get(i) && !linePieces.get(i).isEmpty()) {
                builtPieces.put(k, PieceCatalog.freeze(l, linePieces.get(i)));
                builtVersion++;
                froze = true;
            }
        }
        if (froze) save();
        lineShort = lay.shortened();
        lineGaps = lay.gaps();
        lineSteep = lay.steep();
        lineComplete = lay.lineComplete();
        lineReplaced = lay.replaced();
        lineChosen = lay.chosen();
        lineHeights = lay.heights();
        lineOffs = lay.offs();
        lineNeed = lay.need();
        jointNotes = new HashMap<>(PieceCatalog.jointNotes);
        jointMatch = new HashMap<>(PieceCatalog.jointMatch);
        jointGapAir = new java.util.HashSet<>(PieceCatalog.jointGapAir);
        lineBad = new ArrayList<>();
        pieceBad = new ArrayList<>();
        List<int[]> boxes = buildingBoxes();
        for (List<PieceCatalog.Placed> ps : linePieces) {
            List<Boolean> bs = new ArrayList<>();
            for (PieceCatalog.Placed p : ps) bs.add(bad(p, boxes));
            pieceBad.add(bs);
        }
        // Pieces that would clear or replace each other's blocks (crossing segments, a road through a wall): red too.
        // ponytail: all pairs, O(pieces^2); a grid index when plans grow past a few hundred pieces.
        for (int i = 0; i < linePieces.size() && i < lines.size(); i++)
            for (int k = 0; k < linePieces.get(i).size(); k++)
                for (int j = i; j < linePieces.size() && j < lines.size(); j++) {
                    // Built records never change: a pair of them isn't a problem to fix.
                    if (lines.get(i).built() && lines.get(j).built()) continue;
                    for (int m = j == i ? k + 1 : 0; m < linePieces.get(j).size(); m++)
                        if (!PieceCatalogPlace.endExempt(linePieces.get(i).get(k), lines.get(i), linePieces.get(j).get(m), lines.get(j))
                                && !PieceCatalog.chosen(lineChosen, linePieces.get(i).get(k), linePieces.get(j).get(m))
                                && PieceCatalogPlace.clash(lines.get(i).pack(), linePieces.get(i).get(k), lines.get(j).pack(), linePieces.get(j).get(m))) {
                            pieceBad.get(i).set(k, true);
                            pieceBad.get(j).set(m, true);
                        }
                }
        // Other players' built pieces: fixed like built records, so a planned piece (a Fill gaps crop too) breaking into one is red.
        // Made again only for a new list of them, or while some still load.
        List<Planner.Deco> os = PlannerDecos.otherPieces();
        boolean othersLoading = otherFor != os;
        if (othersLoading) {
            otherPlaced = new ArrayList<>();
            otherPacks = new ArrayList<>();
            greyPlaced = new ArrayList<>();
            otherByChunk = new HashMap<>();
            othersLoading = false;
            for (Planner.Deco d : os) {
                PieceCatalog.Placed p = PlannerDecos.placed(d);
                if (p == null) othersLoading |= PlannerDecos.turns(d.rot()) >= 0;
                else {
                    int[] b = p.box();
                    for (int cx = b[0] >> 4; cx <= b[2] >> 4; cx++)
                        for (int cz = b[1] >> 4; cz <= b[3] >> 4; cz++)
                            otherByChunk.computeIfAbsent(net.minecraft.world.level.ChunkPos.asLong(cx, cz), c -> new ArrayList<>()).add(otherPlaced.size());
                    otherPlaced.add(p);
                    otherPacks.add(d.pack());
                    if (!PlannerDecos.own(d)) greyPlaced.add(p);
                }
            }
            otherFor = othersLoading ? null : os;
        }
        // Only the others' pieces in the chunks a planned piece covers.
        for (int i = 0; i < linePieces.size() && i < lines.size(); i++)
            if (!lines.get(i).built())
                for (int k = 0; k < linePieces.get(i).size(); k++) {
                    int[] b = linePieces.get(i).get(k).box();
                    for (int cx = b[0] >> 4; cx <= b[2] >> 4 && !pieceBad.get(i).get(k); cx++)
                        for (int cz = b[1] >> 4; cz <= b[3] >> 4; cz++)
                            for (int o : otherByChunk.getOrDefault(net.minecraft.world.level.ChunkPos.asLong(cx, cz), List.of()))
                                if (PieceCatalogPlace.clash(lines.get(i).pack(), linePieces.get(i).get(k), otherPacks.get(o), otherPlaced.get(o))) pieceBad.get(i).set(k, true);
                }
        for (List<Boolean> bs : pieceBad) lineBad.add(bs.contains(true));
        // Single pieces over a planned, built or other player's piece (they'd clear or replace its blocks): red, not sent.
        java.util.Set<Plan.Entry> sb = new java.util.HashSet<>();
        for (Plan.Entry e : entries) {
            if (!e.single()) continue;
            PieceCatalog.Placed sp = PlannerDecos.placed(new Planner.Deco(e.pack(), e.path(), new BlockPos(e.x(), e.y(), e.z()), e.rot()));
            if (sp == null) continue;
            boolean bad = false;
            for (int i = 0; i < linePieces.size() && i < lines.size() && !bad; i++)
                for (PieceCatalog.Placed q : linePieces.get(i))
                    if (PieceCatalogPlace.clash(e.pack(), sp, lines.get(i).pack(), q)) {
                        bad = true;
                        break;
                    }
            for (int o = 0; o < otherPlaced.size() && !bad; o++) bad = PieceCatalogPlace.clash(e.pack(), sp, otherPacks.get(o), otherPlaced.get(o));
            if (bad) sb.add(e);
        }
        singleBad = sb;
        // Structurize ghosts of every planned piece.
        for (int i = 0; i < linePreviews; i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_piece_" + i);
        linePreviews = 0;
        if (on || LineView.active())
            for (int i = 0; i < linePieces.size() && i < lines.size(); i++)
                for (PieceCatalog.Placed p : lines.get(i).built() || LineView.liveTouches(lines.get(i)) ? List.<PieceCatalog.Placed>of() : linePieces.get(i)) {
                    Blueprint bp = PieceCatalog.rotated(lines.get(i).pack(), p.path(), p.turns());
                    if (bp == null) continue;
                    BlueprintPreviewData data = new BlueprintPreviewData(false);
                    data.setRenderBlocksNice(true);
                    // Turn first: setBlueprint applies the turn to the (shared) blueprint once, not NONE then back.
                    data.setRotationMirror(PieceCatalog.rotation(p.turns()));
                    data.setBlueprint(bp);
                    data.setPos(p.anchor());
                    RenderingCache.queue(Planner.PREVIEW_KEY + "_piece_" + linePreviews++, data);
                }
        linesDirty = false;
        waitingForPieces = !lay.complete() || othersLoading;
        // A complete layout: steps that match no unbuilt piece of their tool are stale (a deleted stepped wall's must not reappear on a new wall there).
        // (Not while a chain is drawn or a branch start has split a segment: the pieces re-tile and come back when it ends.)
        if (!waitingForPieces && !pieceDy.isEmpty() && LineView.start == null) {
            java.util.Set<String> live = new java.util.HashSet<>();
            boolean every = true;
            for (int i = 0; i < lines.size(); i++) {
                if (lines.get(i).built()) continue;
                boolean any = false;
                if (i < linePieces.size())
                    for (PieceCatalog.Placed p : linePieces.get(i))
                        if (!p.joint()) { live.add(PlanText.pieceKey(lines.get(i), p.box()[0], p.box()[1])); any = true; }
                // A segment that laid no pieces (its set lost its straight, a blueprint failed): keep every step, its pieces may come back.
                if (!any || i >= lineComplete.size() || !lineComplete.get(i)) every = false;
            }
            if (every && Plan.retainPieceDy(pieceDy, live)) save();
        }
    }

    /** @return the colony's building boxes {x0, y0, z0, x1, y1, z1} */
    static List<int[]> buildingBoxes() {
        IColonyView colony = Planner.colony();
        List<int[]> boxes = new ArrayList<>();
        if (colony != null) for (IBuildingView b : colony.getClientBuildingManager().getBuildings().values()) boxes.add(Planner.box(b));
        return boxes;
    }

    /** @return true when a piece is outside the colony's claims or runs into a building */
    static boolean bad(PieceCatalog.Placed p, List<int[]> buildings) {
        int[] bx = p.box();
        if (!com.volcanicmg.mccitybuilder.planner.ColonyGeometry.footprintClaimed(bx[0], bx[1], bx[2], bx[3], Planner.claimed())) return true;
        for (int[] x : buildings) if (bx[0] <= x[3] && x[0] <= bx[2] && bx[1] <= x[5] && x[2] <= bx[3] && p.anchor().getY() <= x[4] && x[1] <= p.anchor().getY() + 4) return true;
        return false;
    }

    private static boolean waitingForPieces;
    private static int seenLoads;
    private static long lastTry;

    // A scroll gesture steps ~8 times a second: the plan file is written once it pauses.
    static long holdSaveUntil;
    static boolean savePending;
}
