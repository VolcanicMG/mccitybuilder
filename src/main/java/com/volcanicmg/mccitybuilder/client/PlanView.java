package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.network.messages.BuildToolPlacementMessage;
import com.ldtteam.structurize.storage.StructurePacks;
import com.ldtteam.structurize.storage.rendering.RenderingCache;
import com.ldtteam.structurize.storage.rendering.types.BlueprintPreviewData;
import com.minecolonies.api.blocks.AbstractBlockHut;
import com.minecolonies.api.colony.IColonyView;
import com.minecolonies.api.colony.buildings.views.IBuildingView;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.server.InstantBuild;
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
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.network.PacketDistributor;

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
    private static int previews;
    private static boolean dirty = true;
    // Commit queue: creative requests go one at a time, each waiting for its building (or a short time).
    private static final Deque<Object> queue = new ArrayDeque<>();
    private static Object waitingFor;
    // Drawn road / wall segments, their computed blocks (client terrain) and whether each has a conflict.
    static List<Plan.Line> lines = new ArrayList<>();
    /** Joint type per joint cell ({@link Plan#cell}); missing = auto. */
    static Map<Long, Integer> jointTypes = new HashMap<>();
    /** Single planned pieces stepped by hand (cell of the piece's box corner to blocks); saved with the plan, never moves a built piece. */
    static Map<String, Integer> pieceDy = new HashMap<>();
    /** Built segments' pieces as built ({@link Plan#lineKey}); built segments without them (older plans) are laid out once and frozen. */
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
    private static boolean linesDirty = true;
    private static int linePreviews;
    static int selectedLine = -1;
    private static long waitUntil;
    private static final Map<String, CompletableFuture<Blueprint>> loads = new HashMap<>();
    private static final Map<String, Blueprint> rotated = new HashMap<>();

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
            entries = new ArrayList<>(Plan.read(text));
            lines = new ArrayList<>(Plan.readLines(text));
            jointTypes = new java.util.HashMap<>(Plan.readJoints(text));
            pieceDy = new java.util.HashMap<>(Plan.readPieceDy(text));
            builtPieces = new HashMap<>(Plan.readBuilt(text));
            targets = new HashMap<>();
            targetBuilders = new HashMap<>();
            for (int[] t : Plan.readTargets(text)) {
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

    private static void save() {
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
            Plan.pruneJoints(jointTypes, lines);
            Plan.prunePieceDy(pieceDy, lines);
            int had = builtPieces.size();
            Plan.pruneBuilt(builtPieces, lines);
            if (builtPieces.size() != had) builtVersion++;
            List<int[]> ts = new ArrayList<>();
            targets.forEach((p, lv) -> {
                BlockPos b = targetBuilders.getOrDefault(p, BlockPos.ZERO);
                ts.add(new int[]{p.getX(), p.getY(), p.getZ(), lv, b.getX(), b.getY(), b.getZ()});
            });
            Files.writeString(file, Plan.write(entries, lines, jointTypes, builtPieces, ts, pieceDy));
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
    private static boolean singlesShown;
    // Single pieces that clash with a planned, built or other player's piece (worked out with the line pieces' clashes).
    static java.util.Set<Plan.Entry> singleBad = java.util.Set.of();

    /** @return true when a single piece mustn't be sent: it clashes with a piece, overlaps an existing building or another planned entry */
    static boolean singleBlocked(int i) {
        Plan.Entry e = entries.get(i);
        return e.single() && (singleBad.contains(e) || i < conflicts.size() && (conflicts.get(i) == Plan.Conflict.OVERLAP_BUILDING || conflicts.get(i) == Plan.Conflict.OVERLAP_PLAN));
    }

    /** Adds a single piece (the Single piece tool) to the plan, one undo step; the tool stays picked. */
    static void addSingle(Blueprints.Hut bp, BlockPos at, RotationMirror rot) {
        addSingle(bp, at, rot, true);
    }

    /** @param undoStep false for a single moved by a drag (its lift was the undo step) */
    static void addSingle(Blueprints.Hut bp, BlockPos at, RotationMirror rot, boolean undoStep) {
        if (undoStep) LineUndo.checkpoint(true);
        int[] r = boundsOf(bp.blueprint());
        entries.add(new Plan.Entry(null, bp.pack(), bp.path(), 0, at.getX(), at.getY(), at.getZ(), rot.ordinal(),
                at.getX() + r[0], at.getY() + r[1], at.getZ() + r[2], at.getX() + r[3], at.getY() + r[4], at.getZ() + r[5], true));
        dirty = true;
        // Its clash with the pieces is worked out with theirs.
        linesDirty = true;
        save();
    }

    /** @return the single pieces' footprints {x0, z0, x1, z1, ground block y} (anchor minus its ground offset less one), for the ghost's snap */
    static List<int[]> singleBoxes() {
        List<int[]> out = new ArrayList<>();
        for (Plan.Entry e : entries)
            if (e.single()) {
                Integer o = PieceCatalogGrids.groundOffset(e.pack(), e.path());
                out.add(new int[]{e.minX(), e.minZ(), e.maxX(), e.maxZ(), e.y() - ((o != null ? o : 1) - 1)});
            }
        return out;
    }

    /** @return the blueprint's footprint offsets from its anchor, inclusive (the blueprint as currently rotated) */
    private static int[] boundsOf(Blueprint bp) {
        BlockPos o = bp.getPrimaryBlockOffset();
        return new int[]{-o.getX(), -o.getY(), -o.getZ(), bp.getSizeX() - 1 - o.getX(), bp.getSizeY() - 1 - o.getY(), bp.getSizeZ() - 1 - o.getZ()};
    }

    // ---- editing the selected entry ----

    static boolean hasSelection() {
        return selected >= 0 && selected < entries.size() && (on || singleSelected());
    }

    /** @return true when a planned single piece is selected with the road / wall tool's Edit on (it edits like a plan entry) */
    static boolean singleSelected() {
        return selected >= 0 && selected < entries.size() && entries.get(selected).single() && LineView.active() && LineEdit.edit;
    }

    /** @return the planned single piece whose footprint holds the block's column (the smallest), or -1 */
    static int singleAt(BlockPos pos) {
        int best = -1;
        long area = Long.MAX_VALUE;
        for (int i = 0; i < entries.size(); i++) {
            Plan.Entry e = entries.get(i);
            if (!e.single() || pos.getX() < e.minX() || pos.getX() > e.maxX() || pos.getZ() < e.minZ() || pos.getZ() > e.maxZ()) continue;
            long a = (long) (e.maxX() - e.minX() + 1) * (e.maxZ() - e.minZ() + 1);
            if (a < area) {
                area = a;
                best = i;
            }
        }
        return best;
    }

    /**
     * @return true (and says so) when the selected entry is a single piece on its way to the server: like a built
     * segment it can't change; otherwise a single's edit becomes one undo step first
     */
    private static boolean singleRefused() {
        Plan.Entry e = entries.get(selected);
        if (!e.single()) return false;
        if (entryQueue.pending(e)) {
            LineView.flash = "mccitybuilder.edit.single_sending";
            LineView.flashUntil = System.currentTimeMillis() + 2000;
            return true;
        }
        LineUndo.checkpoint(true);
        return false;
    }

    /** @return true (and says so) when the selected entry is a single on its way to the server; no undo step */
    private static boolean sendingRefused() {
        Plan.Entry e = entries.get(selected);
        if (!e.single() || !entryQueue.pending(e)) return false;
        LineView.flash = "mccitybuilder.edit.single_sending";
        LineView.flashUntil = System.currentTimeMillis() + 2000;
        return true;
    }

    /** @return true when the entry is on its way to the server (a single piece then can't be edited) */
    static boolean sending(Plan.Entry e) {
        return entryQueue.pending(e);
    }

    static void move(int dx, int dy, int dz) {
        move(dx, dy, dz, true);
    }

    /** @param undoStep false when the caller made the undo step (a wheel gesture) */
    static void move(int dx, int dy, int dz, boolean undoStep) {
        if (!hasSelection() || (undoStep ? singleRefused() : sendingRefused())) return;
        entries.set(selected, entries.get(selected).moved(dx, dy, dz));
        // A single's clash with the pieces is worked out again with theirs.
        linesDirty = true;
        save();
    }

    static void rotate(boolean mirror) {
        if (!hasSelection() || singleRefused()) return;
        Plan.Entry e = entries.get(selected);
        RotationMirror rm = RotationMirror.values()[e.rot()];
        rm = mirror ? rm.mirrorate() : rm.rotate(Rotation.CLOCKWISE_90);
        // The box follows once the newly rotated bounds are known (refresh); until then the old box stays.
        entries.set(selected, e.with(e.path(), e.level(), rm.ordinal(), e.box()));
        linesDirty = true;
        save();
    }

    /** Huts: level up / down within the style pack's files. */
    static void level(int d) {
        if (!hasSelection() || !entries.get(selected).isHut()) return;
        Plan.Entry e = entries.get(selected);
        // The entry's own design: an alternative can have a different number of levels.
        int max = Math.max(e.level(), Blueprints.maxLevel(e.pack(), e.path())), lv = Math.max(1, Math.min(max, e.level() + d));
        String path = HutCatalog.levelPath(e.path(), lv);
        if (path == null || lv == e.level()) return;
        entries.set(selected, e.with(path, lv, e.rot(), e.box()));
        save();
    }

    static void delete() {
        if (!hasSelection() || singleRefused()) return;
        entries.remove(selected);
        selected = -1;
        linesDirty = true;
        save();
    }

    static void clear() {
        LineUndo.checkpoint(true);
        entries.clear();
        selected = -1;
        // Built segments and ones on their way to the server stay: Clear only drops what is still a plan.
        lines.removeIf(l -> !locked(l));
        selectedLine = -1;
        LineView.endChain();
        linesDirty = true;
        save();
    }

    /** @return the index of the smallest planned box containing the block, or -1 */
    static int entryAt(BlockPos pos) {
        List<int[]> boxes = new ArrayList<>();
        for (Plan.Entry e : entries) boxes.add(e.box());
        return com.volcanicmg.mccitybuilder.planner.ColonyGeometry.smallestContaining(boxes, pos.getX(), pos.getY(), pos.getZ());
    }

    // ---- per frame: boxes, conflicts, previews ----

    /** @return the planned blueprint rotated for this entry, or null while it loads (starts the load) */
    private static Blueprint blueprint(Plan.Entry e) {
        return blueprint(e.pack(), e.path(), e.rot());
    }

    /**
     * @return the blueprint turned to the RotationMirror ordinal, or null while it loads (starts the load) or when
     * it can't be read; one per pack|path|rot for this connection (colony mates' previews share it)
     */
    static Blueprint blueprint(String pack, String path, int rot) {
        Minecraft mc = Minecraft.getInstance();
        String key = pack + "|" + path + "|" + rot;
        Blueprint done = rotated.get(key);
        if (done != null || mc.level == null || StructurePacks.getStructurePack(pack) == null) return done;
        CompletableFuture<Blueprint> f = loads.computeIfAbsent(key, k -> StructurePacks.getBlueprintFuture(pack, path, true, mc.level.registryAccess()));
        if (!f.isDone()) return null;
        Blueprint bp = f.isCompletedExceptionally() ? null : f.getNow(null);
        if (bp == null) return null;
        bp.setRotationMirror(RotationMirror.values()[Math.floorMod(rot, RotationMirror.values().length)], mc.level);
        rotated.put(key, bp);
        return bp;
    }

    /** Keeps boxes in step with rotations and levels, recomputes conflicts and the Structurize previews. */
    static void refresh() {
        IColonyView colony = Planner.colony();
        if (colony == null) return;
        for (int i = 0; i < entries.size(); i++) {
            Plan.Entry e = entries.get(i);
            Blueprint bp = blueprint(e);
            if (bp == null) continue;
            int[] r = boundsOf(bp), box = {e.x() + r[0], e.y() + r[1], e.z() + r[2], e.x() + r[3], e.y() + r[4], e.z() + r[5]};
            if (!java.util.Arrays.equals(box, e.box())) {
                entries.set(i, e.with(e.path(), e.level(), e.rot(), box));
                dirty = true;
                // A single's box changed: its clash record (keyed by the entry) is worked out again.
                if (e.single()) linesDirty = true;
            }
        }
        // Single pieces show with the road / wall tools too: a tool turned on or off queues the previews again.
        boolean singles = LineView.active();
        if (singles != singlesShown) dirty = true;
        singlesShown = singles;
        // Plan mode off with nothing shown: stay dirty, so turning it on queues the previews again.
        if (!dirty || !on && !singles && previews == 0) return;
        List<int[]> buildings = new ArrayList<>();
        for (IBuildingView b : colony.getClientBuildingManager().getBuildings().values()) buildings.add(Planner.box(b));
        conflicts = Plan.conflicts(entries, buildings, Planner.claimed());
        // Structurize previews, one key per entry; stale keys removed.
        for (int i = 0; i < Math.max(previews, entries.size()); i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_plan_" + i);
        previews = 0;
        boolean allLoaded = true;
        if (on || singles)
            for (int i = 0; i < entries.size(); i++) {
                Plan.Entry e = entries.get(i);
                if (!on && !e.single()) continue;
                Blueprint bp = blueprint(e);
                if (bp == null) {
                    allLoaded = false;
                    continue;
                }
                BlueprintPreviewData data = new BlueprintPreviewData(false);
                data.setRenderBlocksNice(true);
                // Turn first: setBlueprint applies the turn to the (shared) blueprint once, not NONE then back.
                data.setRotationMirror(RotationMirror.values()[e.rot()]);
                data.setBlueprint(bp);
                data.setPos(new BlockPos(e.x(), e.y(), e.z()));
                RenderingCache.queue(Planner.PREVIEW_KEY + "_plan_" + i, data);
                previews = i + 1;
            }
        dirty = !allLoaded;
    }

    /** Footprint outlines: white when selected, green when buildable, red with a conflict. */
    static void renderWorld(PoseStack pose, VertexConsumer lines) {
        // Lines whose set is gone: an amber box along the segment (open Set up pieces to give them one).
        if (on || LineView.active())
            for (Plan.Line l : PlanView.lines)
                if (PieceCatalog.familyMissing(l)) {
                    int[] box = {Math.min(l.x0(), l.x1()), Math.min(l.z0(), l.z1()), Math.max(l.x0(), l.x1()), Math.max(l.z0(), l.z1())};
                    Integer gy = Planner.groundAt((box[0] + box[2]) / 2, (box[1] + box[3]) / 2);
                    if (gy != null) gap(pose, lines, box, gy + 1);
                }
        if (on || LineView.active())
            for (int i = 0; i < linePieces.size() && i < PlanView.lines.size(); i++) {
                List<Boolean> bs = i < pieceBad.size() ? pieceBad.get(i) : List.of();
                boolean hover = LineEdit.edit ? LineEdit.hoverPreview(net.minecraft.client.gui.screens.Screen.hasAltDown()).contains(i) : i == LineView.hoverLine;
                if (LineEdit.selected(i)) {
                    outline(pose, lines, linePieces.get(i), List.of(), false, 0.25f, 0.9f, 1f, 1f);
                    continue;
                }
                if (PlanView.lines.get(i).built() && !hover && i != selectedLine) {
                    // Built records: faint grey, no ghost (the real wall is there).
                    outline(pose, lines, linePieces.get(i), List.of(), false, 0.55f, 0.55f, 0.55f, 0.5f);
                    continue;
                }
                if (hover) outline(pose, lines, linePieces.get(i), List.of(), false, 1f, 0.9f, 0.5f, 0.8f);
                else outline(pose, lines, linePieces.get(i), bs, i == selectedLine);
                if (i < lineGaps.size() && lineGaps.get(i) != null && !linePieces.get(i).isEmpty()) gap(pose, lines, lineGaps.get(i), gapY(linePieces.get(i), lineGaps.get(i)));
                if (i < lineSteep.size() && lineSteep.get(i) != null) gap(pose, lines, lineSteep.get(i), lineSteep.get(i)[4]);
                floating(pose, lines, linePieces.get(i));
            }
        // Other players' built pieces: faint grey like built records (select one to delete it).
        if (on || LineView.active()) drawOthers(pose);
        if (!on && !LineView.active()) return;
        for (int i = 0; i < entries.size(); i++) {
            Plan.Entry e = entries.get(i);
            if (!on && !e.single()) continue;
            boolean bad = i < conflicts.size() && conflicts.get(i) != Plan.Conflict.NONE || singleBad.contains(e);
            AABB box = new AABB(e.minX(), e.minY(), e.minZ(), e.maxX() + 1, e.maxY() + 1, e.maxZ() + 1).inflate(0.04);
            if (i == selected && (on || singleSelected())) LevelRenderer.renderLineBox(pose, lines, box, 1f, 1f, 1f, 1f);
            // Edit: the single under the cursor, as a hovered segment shows.
            else if (LineEdit.edit && i == LineSingle.hoverSingle) LevelRenderer.renderLineBox(pose, lines, box, 1f, 0.9f, 0.5f, 0.9f);
            else LevelRenderer.renderLineBox(pose, lines, box, bad ? 1f : 0.3f, bad ? 0.25f : 1f, bad ? 0.25f : 0.3f, 0.9f);
        }
    }

    // Others' outlines as one GPU buffer around a block origin, made again only for a new otherPlaced (thousands of
    // boxes written into the line batch every frame cost several ms).
    private static com.mojang.blaze3d.vertex.VertexBuffer otherVbo;
    private static List<PieceCatalog.Placed> otherVboFor;
    private static BlockPos otherVboAt = BlockPos.ZERO;

    /** Draws other players' pieces' grey outlines from the cached buffer (rebuilt when {@link #greyPlaced} changed). */
    private static void drawOthers(PoseStack pose) {
        List<PieceCatalog.Placed> ps = greyPlaced;
        if (ps != otherVboFor) {
            otherVboFor = ps;
            if (otherVbo != null) otherVbo.close();
            otherVbo = null;
            if (ps.isEmpty()) return;
            otherVboAt = ps.get(0).anchor();
            try (var bytes = new com.mojang.blaze3d.vertex.ByteBufferBuilder(ps.size() * 24 * 32)) {
                var bb = new com.mojang.blaze3d.vertex.BufferBuilder(bytes, com.mojang.blaze3d.vertex.VertexFormat.Mode.LINES,
                        com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_NORMAL);
                PoseStack at = new PoseStack();
                at.translate(-otherVboAt.getX(), -otherVboAt.getY(), -otherVboAt.getZ());
                outline(at, bb, ps, List.of(), false, 0.55f, 0.55f, 0.55f, 0.5f);
                var mesh = bb.build();
                if (mesh == null) return;
                otherVbo = new com.mojang.blaze3d.vertex.VertexBuffer(com.mojang.blaze3d.vertex.VertexBuffer.Usage.STATIC);
                otherVbo.bind();
                otherVbo.upload(mesh);
                com.mojang.blaze3d.vertex.VertexBuffer.unbind();
            }
        }
        if (otherVbo == null) return;
        // The batched lines' own transform: the level's model-view, then this pose (camera offset), then the buffer's origin.
        var mv = new org.joml.Matrix4f(com.mojang.blaze3d.systems.RenderSystem.getModelViewMatrix()).mul(pose.last().pose())
                .translate(otherVboAt.getX(), otherVboAt.getY(), otherVboAt.getZ());
        net.minecraft.client.renderer.RenderType.lines().setupRenderState();
        otherVbo.bind();
        otherVbo.drawWithShader(mv, com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix(), net.minecraft.client.renderer.GameRenderer.getRendertypeLinesShader());
        com.mojang.blaze3d.vertex.VertexBuffer.unbind();
        net.minecraft.client.renderer.RenderType.lines().clearRenderState();
    }

    static void hide() {
        PieceCatalogSetup.clearDrafts();
        LineJointMenu.closeJointMenu(false);
        RouteView.reset();
        LineView.clearLive();
        for (int i = 0; i < linePreviews; i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_piece_" + i);
        linePreviews = 0;
        linesDirty = true;
        for (int i = 0; i < previews; i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_plan_" + i);
        previews = 0;
        dirty = true;
    }

    // ---- committing ----

    /**
     * Builds the plan (or just the selected entry). Creative: queued, one request at a time. Survival: huts with an
     * item in the inventory are placed (build requests follow); the rest stay in the plan and are reported. Creative
     * in a builder mode: the survival way, every hut counted as in the inventory.
     *
     * @return a message for the player
     */
    static Component commit(boolean selectedOnly) {
        LineJointMenu.closeJointMenu(false);
        Minecraft mc = Minecraft.getInstance();
        // Creative builder modes go the survival way, without needing hut items.
        boolean instant = Planner.instant(), noItems = Planner.creative(), server = Planner.serverInstant();
        Map<Plan.Build, Integer> kept = new java.util.EnumMap<>(Plan.Build.class);
        int items = 0, segments = 0;
        Map<Block, Integer> left = new HashMap<>();
        List<Plan.Entry> keep = new ArrayList<>();
        List<BlockPos> funds = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Plan.Entry e = entries.get(i);
            if (selectedOnly && i != selected) {
                keep.add(e);
                continue;
            }
            if (entryQueue.pending(e)) {
                kept.merge(Plan.Build.IN_FLIGHT, 1, Integer::sum);
                keep.add(e);
                continue;
            }
            // A single piece over another piece or into a building stays (like one outside: "outside or into a building").
            boolean outside = i < conflicts.size() && conflicts.get(i) == Plan.Conflict.OUTSIDE || singleBlocked(i);
            Block hut = e.isHut() ? BuiltInRegistries.BLOCK.get(ResourceLocation.parse(e.hut())) : null;
            boolean have = noItems;
            if (hut != null && !noItems) {
                int n = left.computeIfAbsent(hut, h -> mc.player.getInventory().countItem(h.asItem()));
                boolean locked = hut instanceof AbstractBlockHut<?> h && !h.areRequirementsMet(mc.level, mc.player.blockPosition(), mc.player);
                have = n > 0 && !locked;
                if (have) left.put(hut, n - 1);
            }
            Plan.Build d = Plan.decide(outside, instant, server, e.isHut(), have);
            if (d != Plan.Build.SEND) {
                kept.merge(d, 1, Integer::sum);
                keep.add(e);
                continue;
            }
            items++;
            if (server && (instant || !e.isHut())) {
                // Through the server part: stays in the plan until the server says it was built (or why not).
                if (entryQueue.idle() && !entryRun) entryQueue.reset();
                entryQueue.add(e);
                entryRun = true;
                keep.add(e);
                continue;
            }
            if (instant) {
                queue.add(e);
                continue;
            }
            BlockPos at = new BlockPos(e.x(), e.y(), e.z());
            // Survival places level 1; the builder is then ordered up to the planned level one level at a time (BuildUp).
            String path = HutCatalog.levelPath(e.path(), 1);
            new BuildToolPlacementMessage(BuildToolPlacementMessage.HandlerType.Survival, "minecolonies", e.pack(), path == null ? e.path() : path, at,
                    RotationMirror.values()[e.rot()]).sendToServer();
            funds.add(at);
            Planner.expectBuilding(at);
            if (e.level() > 1) BuildUp.set(at, e.level(), PlannerBuilders.builder());
        }
        // One mark message per 16 huts (the server takes 20 a second); their build requests go in later ticks.
        Planner.fund(funds, false);
        entries = keep;
        selected = -1;
        // Roads and walls, in drawing order: real pieces through the server part (creative: placed; survival: work orders).
        for (int i = 0; i < lines.size(); i++) {
            Plan.Line l = lines.get(i);
            if (selectedOnly && i != selectedLine || l.built()) continue;
            List<PieceCatalog.Placed> ps = i < linePieces.size() ? linePieces.get(i) : List.of();
            Plan.Build d = Plan.decideLine(server, i < lineBad.size() && lineBad.get(i), ps.isEmpty(), sending.containsKey(l),
                    i < lineComplete.size() && lineComplete.get(i));
            if (d != Plan.Build.SEND) {
                kept.merge(d, 1, Integer::sum);
                continue;
            }
            // A joint replacing built pieces: its new pieces and the old ones in one batch (Instant: pasted, the old taken
            // down; builder modes: the new ones ordered over the old). An old piece's own unstarted order the server cancels.
            PieceCatalog.Swap sw = i < lineReplaced.size() ? lineReplaced.get(i) : null;
            boolean swaps = sw != null && !sw.old().isEmpty();
            d = Plan.decideReplace(swaps, swaps ? sw.old().size() + sw.fresh().size() : 0, InstantBuild.MAX_BATCH);
            if (d != Plan.Build.SEND) {
                kept.merge(d, 1, Integer::sum);
                continue;
            }
            // The segment stays in the plan until the server has accepted all its batches (see onBatchResult).
            // Joint pieces go first (the layout's overlap rule counts on it in creative), then the runs.
            List<PieceCatalog.Placed> ordered = new ArrayList<>();
            for (PieceCatalog.Placed p : ps) if (p.joint()) ordered.add(p);
            for (PieceCatalog.Placed p : ps) if (!p.joint()) ordered.add(p);
            int n = 0;
            if (swaps) {
                // Pasted first, then the old pieces taken down (the server keeps the cells the new ones cover).
                List<InstantBuild.Piece> rb = new ArrayList<>();
                for (PieceCatalog.Placed p : sw.fresh()) rb.add(new InstantBuild.Piece(p.path(), p.anchor(), PieceCatalog.rotation(p.turns()).ordinal()));
                for (PieceCatalog.Placed p : sw.old())
                    rb.add(new InstantBuild.Piece(p.path(), p.anchor(), PieceCatalog.rotation(p.turns()).ordinal() | InstantBuild.REMOVE_FLAG));
                int id = nextBatchId++;
                batchLine.put(id, l);
                // The joint is the branch's; each refill piece is recorded on the built segment it lies on.
                List<PieceCatalog.Placed> own = new ArrayList<>(sw.fresh());
                own.removeIf(sw.arms()::containsKey);
                batchSent.put(id, own);
                batchReplaced.put(id, new ArrayList<>(sw.old()));
                batchRefills.put(id, new java.util.IdentityHashMap<>(sw.arms()));
                queue.add(instant ? new InstantBuild.PieceBatch(id, l.pack(), InstantBuild.DECO_REPLACE, rb)
                        : new InstantBuild.PieceBatch(id, l.pack(), InstantBuild.DECO_REPLACE_ORDER, rb, PlannerBuilders.builder()));
                n++;
                java.util.Set<PieceCatalog.Placed> fresh = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                fresh.addAll(sw.fresh());
                ordered.removeIf(fresh::contains);
            }
            List<InstantBuild.Piece> batch = new ArrayList<>();
            List<PieceCatalog.Placed> sent = new ArrayList<>();
            for (PieceCatalog.Placed p : ordered) {
                batch.add(new InstantBuild.Piece(p.path(), p.anchor(), PieceCatalog.rotation(p.turns()).ordinal()));
                sent.add(p);
                if (batch.size() == InstantBuild.MAX_BATCH) {
                    queueBatch(l, batch, sent);
                    n++;
                    batch = new ArrayList<>();
                    sent = new ArrayList<>();
                }
            }
            if (!batch.isEmpty()) {
                queueBatch(l, batch, sent);
                n++;
            }
            sending.put(l, n);
            segments++;
        }
        selectedLine = -1;
        LineView.endChain();
        linesDirty = true;
        save();
        progressTotal = queue.size() + (waitingFor != null ? 1 : 0);
        progressDone = 0;
        MutableComponent msg = items + segments == 0 ? Component.translatable("mccitybuilder.plan.nothing")
                : Component.translatable("mccitybuilder.plan.building", items, segments);
        for (var en : kept.entrySet())
            msg.append(" · ").append(Component.translatable("mccitybuilder.plan.kept." + en.getKey().name().toLowerCase(java.util.Locale.ROOT), en.getValue()));
        // Chat too: the toast is short, the reasons must not be missed.
        if (mc.player != null) mc.player.displayClientMessage(msg, false);
        return msg;
    }

    // Build progress: requests sent so far out of those queued by the last Build.
    private static int progressTotal, progressDone;

    // Plan entries going through the server part, one at a time, kept until answered (see BuildQueue).
    private static final com.volcanicmg.mccitybuilder.planner.BuildQueue<Plan.Entry> entryQueue = new com.volcanicmg.mccitybuilder.planner.BuildQueue<>();
    private static boolean entryRun;

    /** @return "Building 3 / 7" while a build runs, else null */
    static Component progress() {
        if (!entryQueue.idle()) {
            int t = entryQueue.total();
            return Component.translatable("mccitybuilder.plan.progress", t - entryQueue.left() + 1, t);
        }
        int left = queued();
        if (left == 0 || progressTotal == 0) return null;
        return Component.translatable("mccitybuilder.plan.progress", Math.min(progressTotal, progressDone), progressTotal);
    }

    /** Sends the next plan entry once the previous one was answered; at the end, "Built n / m" and what stayed, why. */
    private static void tickEntries(long now) {
        int id = nextBatchId;
        Plan.Entry e = entryQueue.next(now, id);
        if (e != null) {
            nextBatchId++;
            BlockPos at = new BlockPos(e.x(), e.y(), e.z());
            int mode = e.isHut() ? InstantBuild.PLACE : Planner.instant() ? InstantBuild.DECO : InstantBuild.DECO_ORDER;
            if (mode == InstantBuild.DECO_ORDER) Planner.fund(at);
            PacketDistributor.sendToServer(new InstantBuild.Request(mode, at, e.isHut() ? e.level() : 0, e.pack(), e.path(), RotationMirror.values()[e.rot()], id,
                    BlockPos.ZERO, RotationMirror.NONE, null, Planner.instant() ? BlockPos.ZERO : PlannerBuilders.builder()));
            return;
        }
        if (!entryRun || !entryQueue.idle()) return;
        entryRun = false;
        MutableComponent msg = Component.translatable("mccitybuilder.plan.built", entryQueue.done().size(), entryQueue.total());
        for (var k : entryQueue.kept()) {
            Plan.Entry x = k.item();
            String name = x.path().substring(x.path().lastIndexOf('/') + 1).replace(".blueprint", "");
            msg.append(" · ").append(Component.translatable("mccitybuilder.plan.stayed." + k.reason(), name));
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(msg, false);
    }

    /** Creative commit queue: one request at a time, the next once the building appears (huts) or after a pause. */
    static void tick() {
        IColonyView colony = Planner.colony();
        long now = System.currentTimeMillis();
        if (savePending && now >= holdSaveUntil) save();
        tickEntries(now);
        if (waitingFor != null) {
            boolean there = waitingFor instanceof Plan.Entry w && w.isHut() && colony != null
                    && colony.getClientBuildingManager().getBuilding(new BlockPos(w.x(), w.y(), w.z())) != null;
            if (!there && now < waitUntil) return;
            // No answer to a batch in time: its segment stays in the plan, the rest of it isn't sent.
            if (waitingFor instanceof InstantBuild.PieceBatch b && now >= waitUntil) onBatchResult(new InstantBuild.BatchResult(b.id(), false, "timeout"));
            waitingFor = null;
        }
        Object next = queue.poll();
        if (next == null) return;
        progressDone++;
        if (next instanceof InstantBuild.PieceBatch b) {
            // Road / wall pieces: real style-pack decorations, up to 16 per batch, in drawing order; the next batch
            // goes once the server answered this one (accepted or refused), at least 1.1 s apart (its rate limit).
            if (b.mode() == InstantBuild.DECO_ORDER) Planner.fund(b.pieces().stream().map(InstantBuild.Piece::pos).toList(), false);
            // A replacing batch's new pieces get orders (Builders (free): funded); its old ones none.
            if (b.mode() == InstantBuild.DECO_REPLACE_ORDER)
                Planner.fund(b.pieces().stream().filter(q -> (q.rot() & InstantBuild.REMOVE_FLAG) == 0).map(InstantBuild.Piece::pos).toList(), false);
            PacketDistributor.sendToServer(b);
            waitUntil = now + 10_000;
            waitingFor = b;
            return;
        }
        Plan.Entry e = (Plan.Entry) next;
        BlockPos at = new BlockPos(e.x(), e.y(), e.z());
        RotationMirror rot = RotationMirror.values()[e.rot()];
        if (Planner.serverInstant()) {
            int mode = e.isHut() ? InstantBuild.PLACE : Planner.instant() ? InstantBuild.DECO : InstantBuild.DECO_ORDER;
            PacketDistributor.sendToServer(new InstantBuild.Request(mode, at, e.isHut() ? e.level() : 0,
                    e.pack(), e.path(), rot));
            waitUntil = now + (e.isHut() ? 15_000 : 3_000);
        } else {
            new BuildToolPlacementMessage(BuildToolPlacementMessage.HandlerType.Pretty, "", e.pack(), e.path(), at, rot).sendToServer();
            waitUntil = now + 1_500;
        }
        waitingFor = e;
    }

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
            String k = Plan.lineKey(l.x0(), l.z0(), l.x1(), l.z1());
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
                        if (!p.joint()) { live.add(Plan.pieceKey(lines.get(i), p.box()[0], p.box()[1])); any = true; }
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

    static void linesChanged() {
        linesDirty = true;
    }

    /** @return how many of the pack's lines would be left without a family with only these family keys */
    static int linesLosing(String pack, java.util.Set<String> keysNow, java.util.Set<String> keysAfter) {
        int n = 0;
        for (Plan.Line l : lines)
            if (l.pack().equals(pack) && com.volcanicmg.mccitybuilder.planner.PieceSets.resolveFamily(l.family(), keysNow) != null
                    && com.volcanicmg.mccitybuilder.planner.PieceSets.resolveFamily(l.family(), keysAfter) == null) n++;
        return n;
    }

    static void addLine(Plan.Line l) {
        lines.add(l);
        save();
        linesDirty = true;
    }

    /** Removes a line (Delete in plan mode). Any chain being drawn ends, so its undo can't reach other lines. */
    static void removeLine(int i) {
        if (i < 0 || i >= lines.size()) return;
        lines.remove(i);
        if (selectedLine == i) selectedLine = -1;
        else if (selectedLine > i) selectedLine--;
        LineView.endChain();
        save();
        linesDirty = true;
    }

    /** Removes the line equal to {@code l} (the chain's undo). */
    static void removeLineValue(Plan.Line l) {
        int i = lines.lastIndexOf(l);
        if (i < 0) return;
        lines.remove(i);
        if (selectedLine == i) selectedLine = -1;
        else if (selectedLine > i) selectedLine--;
        save();
        linesDirty = true;
    }

    /** Branching: a chain started in the middle of a planned segment splits it there, so the start is a joint. */
    static void splitAt(int[] c) {
        int i = Plan.split(lines, c, PlanView::locked);
        if (i < 0) return;
        if (selectedLine > i) selectedLine++;
        save();
        linesDirty = true;
    }

    /**
     * Intersections: the dropped segment {@code l} and every unlocked segment it passes through are split at their
     * crossings ({@link Plan#splitThrough}); the cross joints form there.
     *
     * @return the crossing cells split
     */
    static List<int[]> splitThrough(Plan.Line l) {
        List<int[]> cs = new ArrayList<>();
        for (int[] c : Plan.crossings(lines, l, PlanView::locked)) if (c[2] == 0) cs.add(c);
        if (cs.isEmpty()) return cs;
        Plan.splitThrough(lines, l, PlanView::locked);
        // Draw mode keeps no selection; indices moved.
        selectedLine = -1;
        save();
        linesDirty = true;
        return cs;
    }

    /** Lays the lines out again next frame (a joint type previewed, nothing saved). */
    static void relayout() {
        linesDirty = true;
    }

    /** Replaces the by-hand piece steps (a scroll step) and lays the plan out again. */
    static void setPieceDy(Map<String, Integer> m) {
        assignPieceDy(m);
        save();
    }

    /** Replaces them without saving (an undo: its setLines saves once, against the restored lines). */
    static void assignPieceDy(Map<String, Integer> m) {
        pieceDy = new HashMap<>(m);
        PieceCatalog.pieceDy = pieceDy;
        linesDirty = true;
    }

    // A scroll gesture steps ~8 times a second: the plan file is written once it pauses.
    private static long holdSaveUntil;
    private static boolean savePending;

    /** Writes a held plan now (the planner closes, another colony loads). */
    static void flushSave() {
        holdSaveUntil = 0;
        if (savePending) save();
    }

    /** Holds the file write for {@code ms} (the in-memory plan is current at once); {@link #tick} writes it afterwards. */
    static void holdSave(long ms) {
        holdSaveUntil = System.currentTimeMillis() + ms;
    }

    /** Sets (AUTO clears) the joint type at a cell and saves. */
    static void setJointType(int x, int z, int type) {
        if (type == Plan.J_AUTO) jointTypes.remove(Plan.cell(x, z));
        else jointTypes.put(Plan.cell(x, z), type);
        save();
        linesDirty = true;
    }

    /** Sets (-1 clears) the joint piece orientation chosen at a cell, keeping its type, and saves. */
    static void setJointOrient(int x, int z, int orient) {
        jointTypes = new HashMap<>(Plan.withOrient(jointTypes, Plan.cell(x, z), orient));
        save();
        linesDirty = true;
    }

    /** Replaces the whole set of lines (an edit-mode move) and saves. */
    /** Replaces the hut / decoration entries (an undo of a clear); the caller saves. */
    static void setEntries(List<Plan.Entry> es) {
        entries = new ArrayList<>(es);
        selected = -1;
        dirty = true;
        linesDirty = true;
    }

    /** Saves the entries after an edit that went through {@link #setEntries} (a single's drag), its clashes worked out again. */
    static void saveEntries() {
        linesDirty = true;
        save();
    }

    /** @return how many entries the server has built so far (a mark for {@link #builtSince}) */
    static int builtMark() {
        return builtEntries.size();
    }

    /** @return true for an entry the server built after the mark (never planned again by an undo) */
    static boolean builtSince(Plan.Entry e, int mark) {
        return builtEntries.subList(Math.min(mark, builtEntries.size()), builtEntries.size()).contains(e);
    }

    static void setLines(List<Plan.Line> ls) {
        lines = new ArrayList<>(ls);
        save();
        linesDirty = true;
    }

    /** Replaces a planned segment by value (a chain's shared level moving with it). */
    static void replaceLine(Plan.Line old, Plan.Line nu) {
        int i = lines.lastIndexOf(old);
        if (i < 0) return;
        lines.set(i, nu);
        save();
        linesDirty = true;
    }

    /**
     * Takes a built segment's pieces down through the server part: creative deletes the blocks that still match the
     * blueprints at once, survival orders a builder to remove them. @return false without the server part or pieces
     */
    static boolean sendRemoval(Plan.Line l) {
        List<Plan.BuiltPiece> ps = builtPieces.get(Plan.lineKey(l.x0(), l.z0(), l.x1(), l.z1()));
        if (!Planner.serverInstant() || ps == null || ps.isEmpty()) return false;
        ps = keepSharedJoints(l, ps);
        List<InstantBuild.Piece> batch = new ArrayList<>();
        // Newest first (the reverse of the order they were built): a newer piece over an older one goes before it.
        for (Plan.BuiltPiece b : ps.reversed()) {
            batch.add(new InstantBuild.Piece(b.path(), new BlockPos(b.ax(), b.ay(), b.az()), PieceCatalog.rotation(b.turns()).ordinal()));
            if (batch.size() == InstantBuild.MAX_BATCH) {
                removalLine.put(nextBatchId, l);
                queue.add(new InstantBuild.PieceBatch(nextBatchId++, l.pack(), Planner.creative() ? InstantBuild.DECO_DELETE : InstantBuild.DECO_REMOVE_ORDER, batch));
                batch = new ArrayList<>();
            }
        }
        if (!batch.isEmpty()) {
            removalLine.put(nextBatchId, l);
            queue.add(new InstantBuild.PieceBatch(nextBatchId++, l.pack(), Planner.creative() ? InstantBuild.DECO_DELETE : InstantBuild.DECO_REMOVE_ORDER, batch));
        }
        return true;
    }

    /**
     * Takes these pieces (matched by blueprint, anchor and turns) out of the built records; a built segment left with
     * none leaves the plan (its cells are the new pieces' now). @return the pieces taken, by record key
     */
    private static Map<String, List<Plan.BuiltPiece>> dropBuilt(List<PieceCatalog.Placed> gone, List<Plan.Line> dropped) {
        Map<String, List<Plan.BuiltPiece>> taken = new HashMap<>();
        // New lists: undo snapshots share the old ones.
        for (var en : builtPieces.entrySet()) {
            List<Plan.BuiltPiece> keep = new ArrayList<>();
            for (Plan.BuiltPiece b : en.getValue())
                if (gone.stream().anyMatch(p -> p.path().equals(b.path()) && p.turns() == b.turns() && p.anchor().getX() == b.ax()
                        && p.anchor().getY() == b.ay() && p.anchor().getZ() == b.az())) taken.computeIfAbsent(en.getKey(), k -> new ArrayList<>()).add(b);
                else keep.add(b);
            if (taken.containsKey(en.getKey())) en.setValue(keep);
        }
        for (var k : taken.keySet())
            if (builtPieces.get(k).isEmpty()) {
                builtPieces.remove(k);
                for (Plan.Line l : lines) if (l.built() && Plan.lineKey(l.x0(), l.z0(), l.x1(), l.z1()).equals(k)) dropped.add(l);
                lines.removeAll(dropped);
            }
        return taken;
    }

    /**
     * @param dropped the segments {@link #dropBuilt} took out of the plan with them: one whose piece was kept comes back
     * @return true when the piece anchored at the "kept x y z" position went back into its record
     */
    private static boolean restoreKept(Map<String, List<Plan.BuiltPiece>> taken, List<Plan.Line> dropped, String reason) {
        String[] f = reason.split(" ");
        if (f.length != 4) return false;
        int x, y, z;
        try {
            x = Integer.parseInt(f[1]);
            y = Integer.parseInt(f[2]);
            z = Integer.parseInt(f[3]);
        } catch (NumberFormatException e) {
            return false;
        }
        for (var en : taken.entrySet())
            for (Plan.BuiltPiece b : en.getValue())
                if (b.ax() == x && b.ay() == y && b.az() == z) {
                    if (!builtPieces.containsKey(en.getKey())) {
                        Plan.Line back = dropped.stream().filter(l -> Plan.lineKey(l.x0(), l.z0(), l.x1(), l.z1()).equals(en.getKey())).findFirst().orElse(null);
                        if (back == null) return false;
                        if (!lines.contains(back)) lines.add(back);
                        builtPieces.put(en.getKey(), List.of());
                    }
                    List<Plan.BuiltPiece> ps = new ArrayList<>(builtPieces.get(en.getKey()));
                    ps.add(b);
                    builtPieces.put(en.getKey(), ps);
                    return true;
                }
        return false;
    }

    /**
     * A T into a built segment's body at c (one of {@code tool}, not on its way to the server): split into two built
     * halves keeping their pieces ({@link Plan#splitBuilt}). @return true when one was split
     */
    static boolean splitBuiltAt(int[] c, String tool) {
        int i = Plan.splitBuilt(lines, builtPieces, c, l -> l.tool().equals(tool) && !removing(l));
        if (i < 0) return false;
        builtVersion++;
        if (selectedLine > i) selectedLine++;
        save();
        linesDirty = true;
        return true;
    }

    /**
     * A branch taken down off a built road: its joint piece where two or more other built segments of its tool end (a T
     * or cross in a through road) stays, handed to one of them, so the through road keeps no hole.
     *
     * @return the pieces of {@code l} still to take down
     */
    private static List<Plan.BuiltPiece> keepSharedJoints(Plan.Line l, List<Plan.BuiltPiece> ps) {
        List<Plan.BuiltPiece> out = new ArrayList<>(ps);
        for (var en : Plan.sharedJoints(lines, l, ps).entrySet()) {
            out.remove(en.getKey());
            Plan.Line to = en.getValue();
            String k = Plan.lineKey(to.x0(), to.z0(), to.x1(), to.z1());
            List<Plan.BuiltPiece> theirs = new ArrayList<>(builtPieces.getOrDefault(k, List.of()));
            for (Plan.BuiltPiece b : Plan.rekey(List.of(en.getKey()), to)) if (!theirs.contains(b)) theirs.add(b);
            builtPieces.put(k, theirs);
            // The through road's pieces changed: layouts and the others-list must see it.
            builtVersion++;
        }
        // The joints now belong to the through road only, so a refused removal can't leave one listed under both.
        if (out.size() != ps.size() && !out.isEmpty()) builtPieces.put(Plan.lineKey(l.x0(), l.z0(), l.x1(), l.z1()), out);
        return out;
    }

    /** @return true for a segment that must not change (built, or its batches on their way to the server) */
    static boolean locked(Plan.Line l) {
        return l.built() || sending.containsKey(l);
    }

    static Plan.Line selectedLine() {
        return selectedLine >= 0 && selectedLine < lines.size() ? lines.get(selectedLine) : null;
    }

    static void setLine(Plan.Line l) {
        if (selectedLine() == null || locked(selectedLine())) return;
        lines.set(selectedLine, l);
        save();
        linesDirty = true;
    }

    /** @return the piece of line {@code i} covering (x, z), or null */
    static PieceCatalog.Placed pieceAt(int i, BlockPos pos) {
        if (i < 0 || i >= linePieces.size()) return null;
        for (PieceCatalog.Placed p : linePieces.get(i)) {
            int[] b = p.box();
            if (pos.getX() >= b[0] && pos.getX() <= b[2] && pos.getZ() >= b[1] && pos.getZ() <= b[3]) return p;
        }
        return null;
    }

    /** @return the index of a line with a piece covering (x, z), or -1 */
    static int lineAt(BlockPos pos) {
        for (int i = linePieces.size() - 1; i >= 0; i--)
            for (PieceCatalog.Placed p : linePieces.get(i)) {
                int[] b = p.box();
                if (pos.getX() >= b[0] && pos.getX() <= b[2] && pos.getZ() >= b[1] && pos.getZ() <= b[3]) return i;
            }
        return -1;
    }

    /**
     * One outline per piece, the height of its blueprint box (inset, so neighbours stay apart): white when its segment
     * is selected, red when the piece is outside the colony or runs into a building, else green.
     */
    static void outline(PoseStack pose, VertexConsumer out, List<PieceCatalog.Placed> ps, List<Boolean> bad, boolean selected) {
        for (int k = 0; k < ps.size(); k++) {
            PieceCatalog.Placed p = ps.get(k);
            int[] bx = p.box();
            boolean b = k < bad.size() && bad.get(k);
            float r = selected ? 1f : b ? 1f : 0.3f, g = selected ? 1f : b ? 0.25f : 1f, bl = selected ? 1f : b ? 0.25f : 0.3f;
            LevelRenderer.renderLineBox(pose, out, bx[0] + 0.12, p.y0() + 0.05, bx[1] + 0.12, bx[2] + 0.88, p.y0() + Math.max(1, p.h()) - 0.05, bx[3] + 0.88, r, g, bl, 1f);
        }
    }

    /** Outlines in one colour. */
    static void outline(PoseStack pose, VertexConsumer out, List<PieceCatalog.Placed> ps, List<Boolean> bad, boolean selected, float r, float g, float b, float a) {
        for (PieceCatalog.Placed p : ps) {
            int[] bx = p.box();
            LevelRenderer.renderLineBox(pose, out, bx[0] + 0.12, p.y0() + 0.05, bx[1] + 0.12, bx[2] + 0.88, p.y0() + Math.max(1, p.h()) - 0.05, bx[3] + 0.88, r, g, b, a);
        }
    }

    /**
     * Air under pieces raised above the ground (flat or smoothed heights, slopes): an amber box from the lowest ground
     * under the piece up to where it stands. A builder doesn't fill it; the piece's blueprint stays as it is.
     */
    static void floating(PoseStack pose, VertexConsumer out, List<PieceCatalog.Placed> ps) {
        for (PieceCatalog.Placed p : ps) {
            if (p.level() - p.low() < 2) continue;
            int[] bx = p.box();
            LevelRenderer.renderLineBox(pose, out, bx[0] + 0.2, p.low(), bx[1] + 0.2, bx[2] + 0.8, p.level(), bx[3] + 0.8, 1f, 0.6f, 0.1f, 0.8f);
        }
    }

    /** @return a gap's height: the level its nearest piece stands at (an anchor can sit high in its piece) */
    static int gapY(List<PieceCatalog.Placed> ps, int[] box) {
        PieceCatalog.Placed near = ps.get(0);
        int best = Integer.MAX_VALUE;
        for (PieceCatalog.Placed p : ps) {
            int[] b = p.box();
            int d = Math.max(0, Math.max(b[0] - box[2], box[0] - b[2])) + Math.max(0, Math.max(b[1] - box[3], box[1] - b[3]));
            if (d < best) {
                best = d;
                near = p;
            }
        }
        return near.level();
    }

    /** An amber box over cells a segment leaves uncovered (no piece fits there). */
    static void gap(PoseStack pose, VertexConsumer out, int[] box, int y) {
        LevelRenderer.renderLineBox(pose, out, box[0] + 0.12, y, box[1] + 0.12, box[2] + 0.88, y + 1.5, box[3] + 0.88, 1f, 0.7f, 0.1f, 1f);
    }

    // Road / wall batches: which segment each belongs to, and how many of a segment's batches still wait for a yes.
    private static final Map<Integer, Plan.Line> batchLine = new HashMap<>();
    private static final Map<Plan.Line, Integer> sending = new HashMap<>();
    // The pieces each batch sent, and the accepted ones per segment: what a built record freezes (never a later layout).
    private static final Map<Integer, List<PieceCatalog.Placed>> batchSent = new HashMap<>();
    // A replacing batch's old built pieces: out of their built records once it is accepted.
    private static final Map<Integer, List<PieceCatalog.Placed>> batchReplaced = new HashMap<>();
    // A replacing batch's refill pieces and the built segment each lies on: added to that segment's record once accepted.
    private static final Map<Integer, Map<PieceCatalog.Placed, Plan.Line>> batchRefills = new HashMap<>();
    // Accepted replacing batches: the built pieces they took out of the records (by record key), until the server says it kept one.
    private static final Map<Integer, Map<String, List<Plan.BuiltPiece>>> keptStash = new java.util.LinkedHashMap<>();
    // The built segments those batches took out of the plan (all their pieces replaced): back if one of them was kept.
    private static final Map<Integer, List<Plan.Line>> keptLines = new HashMap<>();
    private static final Map<Plan.Line, List<PieceCatalog.Placed>> acceptedPieces = new HashMap<>();
    private static int nextBatchId = 1;
    // Removal batches of built segments, and plan entries the server built (undo never plans them again).
    private static final Map<Integer, Plan.Line> removalLine = new HashMap<>();
    private static final List<Plan.Entry> builtEntries = new ArrayList<>();
    private static final java.util.Set<Integer> decoIds = new java.util.HashSet<>();

    /** @return a request id for a selected decoration's action (its answer is told only when refused) */
    static int decoRequest() {
        decoIds.add(nextBatchId);
        return nextBatchId++;
    }

    private static void queueBatch(Plan.Line l, List<InstantBuild.Piece> pieces, List<PieceCatalog.Placed> sent) {
        int id = nextBatchId++;
        batchLine.put(id, l);
        batchSent.put(id, new ArrayList<>(sent));
        // Every piece order of the Build goes to the picked builder; Any leaves them unclaimed for whichever builder is free.
        queue.add(new InstantBuild.PieceBatch(id, l.pack(), Planner.instant() ? InstantBuild.DECO : InstantBuild.DECO_ORDER, pieces,
                Planner.instant() ? BlockPos.ZERO : PlannerBuilders.builder()));
    }

    /**
     * The server's answer to a batch. Accepted: once all of a segment's batches are, the segment leaves the plan.
     * Refused: the segment stays, its remaining batches are dropped, and the player is told why.
     */
    static void onBatchResult(InstantBuild.BatchResult r) {
        // A selected decoration's delete / move / remove: only a refusal is told (success has the server's own message).
        if (decoIds.remove(r.id())) {
            Minecraft mc = Minecraft.getInstance();
            if (!r.accepted() && mc.player != null) mc.player.displayClientMessage(Component.translatable(r.reason().equals("busy") ? "mccitybuilder.deco.busy" : "mccitybuilder.deco.refused"), false);
            return;
        }
        // A replacing batch's old piece the server kept (a new piece failed): back in its segment's record.
        if (!r.accepted() && r.reason().startsWith("kept ") && keptStash.containsKey(r.id())) {
            if (restoreKept(keptStash.get(r.id()), keptLines.getOrDefault(r.id(), List.of()), r.reason())) {
                builtVersion++;
                linesDirty = true;
                save();
            }
            return;
        }
        // A plan entry's answer: built (leaves the plan), busy (sent again shortly) or refused (stays).
        Plan.Entry done = entryQueue.answer(r.id(), r.accepted(), r.reason(), System.currentTimeMillis());
        if (done != null) {
            builtEntries.add(done);
            int i = entries.indexOf(done);
            if (i >= 0) {
                entries.remove(i);
                if (selected == i) selected = -1;
                else if (selected > i) selected--;
                dirty = true;
                save();
            }
            return;
        }
        Plan.Line l = batchLine.remove(r.id());
        List<PieceCatalog.Placed> sentNow = batchSent.remove(r.id()), gone = batchReplaced.remove(r.id());
        Map<PieceCatalog.Placed, Plan.Line> refills = batchRefills.remove(r.id());
        // Replaced built pieces leave their records, the refill joins the records of the segments it lies on.
        if (gone != null && r.accepted()) {
            if (refills != null)
                for (var en : refills.entrySet()) {
                    Plan.Line arm = en.getValue();
                    String k = Plan.lineKey(arm.x0(), arm.z0(), arm.x1(), arm.z1());
                    List<Plan.BuiltPiece> ps = new ArrayList<>(builtPieces.getOrDefault(k, List.of()));
                    ps.addAll(PieceCatalog.freeze(arm, List.of(en.getKey())));
                    builtPieces.put(k, ps);
                }
            List<Plan.Line> dropped = new ArrayList<>();
            keptStash.put(r.id(), dropBuilt(gone, dropped));
            keptLines.put(r.id(), dropped);
            while (keptStash.size() > 32) {
                Integer old = keptStash.keySet().iterator().next();
                keptStash.remove(old);
                keptLines.remove(old);
            }
            builtVersion++;
            linesDirty = true;
            save();
        }
        if (waitingFor instanceof InstantBuild.PieceBatch b && b.id() == r.id()) {
            waitingFor = null;
            waitUntil = System.currentTimeMillis() + 1_100;
            waitingFor = new Object();
        }
        // A built segment's removal: it leaves the plan once the server accepted any of its batches; refused (or no
        // answer) it stays built, its other batches are dropped and the player is told.
        Plan.Line rm = removalLine.remove(r.id());
        if (rm != null && r.accepted()) {
            removeLineValue(rm);
            LineUndo.tookDown(rm);
        } else if (rm != null) {
            queue.removeIf(o -> o instanceof InstantBuild.PieceBatch b && removalLine.get(b.id()) == rm && removalLine.remove(b.id()) != null);
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) mc.player.displayClientMessage(Component.translatable("mccitybuilder.line.remove_refused", r.reason()), false);
        }
        if (l == null) return;
        if (r.accepted()) {
            if (sentNow != null) acceptedPieces.computeIfAbsent(l, k -> new ArrayList<>()).addAll(sentNow);
            int left = sending.getOrDefault(l, 1) - 1;
            if (left > 0) sending.put(l, left);
            else {
                sending.remove(l);
                // Kept as a built record: new segments snap and join onto it; it is never built again.
                int at = lines.indexOf(l);
                List<PieceCatalog.Placed> sentAll = acceptedPieces.remove(l);
                if (at >= 0) {
                    // Its pieces as sent and accepted: fixed from now on (the world has them), whatever a later layout says.
                    if (sentAll != null && !sentAll.isEmpty()) {
                        builtPieces.put(Plan.lineKey(l.x0(), l.z0(), l.x1(), l.z1()), PieceCatalog.freeze(l, sentAll));
                        builtVersion++;
                    }
                    lines.set(at, l.asBuilt());
                    LineUndo.builtAgain(l.asBuilt());
                }
                if (selectedLine >= lines.size()) selectedLine = -1;
                save();
                linesDirty = true;
            }
            return;
        }
        sending.remove(l);
        acceptedPieces.remove(l);
        queue.removeIf(o -> o instanceof InstantBuild.PieceBatch b && batchLine.get(b.id()) == l && batchLine.remove(b.id()) != null && batchSent.remove(b.id()) != null
                | batchReplaced.remove(b.id()) != null | batchRefills.remove(b.id()) != null);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.translatable("mccitybuilder.pieces.refused." + r.reason()), false);
    }

    /** @return creative requests still waiting to be sent */
    static int queued() {
        return queue.size() + (waitingFor != null ? 1 : 0);
    }

    /** @return true while a removal of this built segment waits for the server's answer */
    static boolean removing(Plan.Line l) {
        // By identity: Line is a record, and an equal segment drawn again at the same cells is another segment.
        for (Plan.Line x : removalLine.values()) if (x == l) return true;
        return false;
    }

    /** @return true while a build or removal is on its way (records and built segments may disagree until it is answered) */
    static boolean busy() {
        return queued() > 0 || !sending.isEmpty() || !removalLine.isEmpty();
    }

    /** Adds built segments recovered from the server's records ({@link PlanAdopt}) with their pieces and joint types; saved. */
    static void adopt(List<Plan.Line> ls, Map<String, List<Plan.BuiltPiece>> built, Map<Long, Integer> joints) {
        builtPieces.putAll(built);
        jointTypes.putAll(joints);
        builtVersion++;
        List<Plan.Line> all = new ArrayList<>(lines);
        all.addAll(ls);
        setLines(all);
    }
}
