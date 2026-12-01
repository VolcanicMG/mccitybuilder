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
import com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.server.Crops;
import java.nio.file.Files;
import java.nio.file.Path;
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
import net.minecraft.world.level.block.state.BlockState;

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

    private static final Map<String, Map<String, PieceSets.Family>> families = new HashMap<>();
    private static final Map<String, CompletableFuture<Blueprint>> loads = new HashMap<>();
    private static final Map<String, Blueprint> rotated = new HashMap<>();
    private static final Map<String, Integer> blockCounts = new HashMap<>();
    /** Bumped whenever a piece finishes loading (or fails): an incomplete layout is worth redoing only then. */
    static int loadVersion;
    // Pieces whose blueprint failed to load ("pack|path"): skipped, so their pack doesn't wait for them forever.
    private static final Set<String> failed = new HashSet<>();
    // Overrides: pack -> "family|ROLE" -> group base name ("-" = role disabled).
    private static final Map<String, Map<String, String>> overrides = new HashMap<>();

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
        bodies.clear();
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
        groundOffsets.put(pack, PieceLayoutGround.groundOffsets(votes, own));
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

    // "pack|path|road": a piece's body seen from above (PieceSets.body).
    private static final Map<String, boolean[]> bodies = new HashMap<>();

    /** @return the piece's body seen from above as a road (walkable surface) or wall (mass), or null while it loads */
    static boolean[] body(String pack, String path, boolean road) {
        String k = pack + "|" + path + "|" + road;
        boolean[] b = bodies.get(k);
        if (b != null) return b;
        Blueprint bp = rotated(pack, path, 0);
        if (bp == null) return null;
        b = PieceSets.body(new PieceLayout.Grid(bp.getSizeX(), bp.getSizeY(), bp.getSizeZ(), ids(bp), 0), road);
        bodies.put(k, b);
        return b;
    }

    /** @return the piece's open sides ({@link PieceSets#openSides}), or null while it loads */
    static Integer shape(String pack, String path, boolean road) {
        boolean[] b = body(pack, path, road);
        Blueprint bp = rotated(pack, path, 0);
        return b == null ? null : PieceSets.openSides(b, bp.getSizeX(), bp.getSizeZ());
    }

    /** @return true when a folder (or a blueprint the set-up named in it) holds road / wall pieces */
    private static boolean pieceFolder(String f, Map<String, String> setup) {
        if (PieceSets.toolOf(f + "/x.blueprint", setup) != null) return true;
        for (var en : setup.entrySet())
            if (en.getKey().startsWith(PieceSets.TOOL + f + "/") && !en.getKey().substring(PieceSets.TOOL.length() + f.length() + 1).contains("/")
                    && !PieceSets.NONE.equals(en.getValue())) return true;
        return false;
    }

    // Per pack: {families, set-up, the paths the tools place} (worked out again when either changes).
    private static final Map<String, Object[]> toolPieces = new HashMap<>();

    /**
     * @return true for a blueprint of a road / wall folder that the road / wall tools don't place (a slope, an unused
     * or excluded piece, a family without a straight): the palette's Other tab; false while the pack's pieces load
     */
    static boolean other(String pack, String path) {
        if (toolOf(pack, path) == null) return false;
        Map<String, PieceSets.Family> fs = families(pack);
        if (fs == null) return false;
        Map<String, String> su = setup(pack);
        Object[] c = toolPieces.get(pack);
        if (c == null || c[0] != fs || c[1] != su) {
            c = new Object[]{fs, su, PieceSets.toolPieces(fs, (f, r) -> groups(pack, f, r))};
            toolPieces.put(pack, c);
        }
        return !((java.util.Set<?>) c[2]).contains(path);
    }

    /** @return a blueprint's tool ("road", "wall" or null) with the pack's set-up applied (built-in, then the player's) */
    static String toolOf(String pack, String path) {
        return PieceSets.toolOf(path, setup(pack));
    }

    // Per pack: the merged set-up (read per decoration and per joint each frame); dropped whenever the overrides change.
    private static final Map<String, Map<String, String>> setups = new HashMap<>();

    /** @return the pack's set-up and role keys (read-only): the mod's built-in file overlaid by the player's own */
    static Map<String, String> setup(String pack) {
        return setups.computeIfAbsent(pack, k -> {
            Map<String, String> m = new LinkedHashMap<>(PieceSets.builtIn(pack));
            m.putAll(overrides(pack));
            return java.util.Collections.unmodifiableMap(m);
        });
    }

    /**
     * Applies set-up changes (key to value; null removes the player's key) to the pack's overrides, saves them and
     * sorts the pack's pieces again.
     */
    static void setSetup(String pack, Map<String, String> changes) {
        Map<String, String> m = overrides(pack);
        changes.forEach((k, v) -> {
            if (v == null) m.remove(k);
            else m.put(k, v);
        });
        saveOverrides(pack);
        families.remove(pack);
        PieceLayoutJoints.clearCache();
        PlanView.linesChanged();
    }

    /** @return whether the line's family has a piece for any of the roles (true while the family loads: nothing is known to be missing) */
    static boolean hasPiece(Plan.Line l, List<PieceSets.Role> roles) {
        PieceSets.Family f = familyOf(l.pack(), l.family());
        if (f == null) return true;
        for (PieceSets.Role r : roles) if (!groups(l.pack(), f, r).isEmpty()) return true;
        return false;
    }

    /** @return the groups used for a role: the user's override if any (else the built-in one), else every group the classifier found */
    static List<PieceSets.Group> groups(String pack, PieceSets.Family f, PieceSets.Role r) {
        return groups(pack, f, r, setup(pack).get(f.tool() + ":" + f.key() + "|" + r.name()));
    }

    /** @return the groups a role would use were its set-up value {@code o} (null = none set, "-" = none, else a group's base name) */
    static List<PieceSets.Group> groups(String pack, PieceSets.Family f, PieceSets.Role r, String o) {
        List<PieceSets.Group> all = new ArrayList<>(r == PieceSets.Role.STRAIGHT ? f.straights() : f.of(r));
        if (o == null) return all;
        if (o.equals("-")) return List.of();
        for (PieceSets.Family any : families(pack).values())
            if (any.tool().equals(f.tool()) && any.key().equals(f.key()))
                for (List<PieceSets.Group> gs : any.roles().values())
                    for (PieceSets.Group g : gs) if (g.base().equals(o)) return List.of(new PieceSets.Group(g.base(), r, g.pieces(), g.levels()));
        return all;
    }

    /** @return every group of the family (for the editor's choices) */
    static List<PieceSets.Group> allGroups(PieceSets.Family f) {
        List<PieceSets.Group> out = new ArrayList<>();
        for (List<PieceSets.Group> gs : f.roles().values()) out.addAll(gs);
        out.sort(java.util.Comparator.comparing(PieceSets.Group::base));
        return out;
    }

    // ---- overrides (the piece-set editor) ----

    private static Path overridesFile(String pack) {
        return Minecraft.getInstance().gameDirectory.toPath().resolve(CityBuilder.MODID).resolve("piecesets").resolve(PieceSets.fileName(pack) + ".txt");
    }

    static Map<String, String> overrides(String pack) {
        return overrides.computeIfAbsent(pack, k -> {
            Map<String, String> m = new LinkedHashMap<>();
            try {
                Path f = overridesFile(pack);
                // A file saved under the old (unhashed) name is still read until the next save writes the new one.
                Path old = f.resolveSibling(PieceSets.legacyFileName(pack) + ".txt");
                // (only when no other installed pack sanitises to that name, so a second non-Latin pack never adopts the first's file)
                if (!Files.exists(f) && Files.exists(old) && !old.equals(f)
                        && Blueprints.packs().stream().filter(o -> PieceSets.legacyFileName(o).equals(PieceSets.legacyFileName(pack))).count() <= 1) f = old;
                if (Files.exists(f)) m.putAll(PieceSets.loadOverrides(Files.readString(f)));
            } catch (Exception e) {
                CityBuilder.LOGGER.warn("City Builder: can't read piece set overrides for {}", pack, e);
            }
            return m;
        });
    }

    /** Sets (or with null, clears) the group used for a role in a family, and saves the pack's overrides. */
    static void override(String pack, String familyKey, PieceSets.Role role, String base) {
        Map<String, String> m = overrides(pack);
        if (base == null) m.remove(familyKey + "|" + role.name());
        else m.put(familyKey + "|" + role.name(), base);
        saveOverrides(pack);
    }

    /** Bumped whenever a pack's overrides change (what is derived from the set-up is worked out again). */
    static int setupVersion;

    private static void saveOverrides(String pack) {
        setups.remove(pack);
        setupVersion++;
        try {
            Path f = overridesFile(pack);
            Files.createDirectories(f.getParent());
            Files.writeString(f, PieceSets.writeOverrides(overrides(pack)));
        } catch (Exception e) {
            CityBuilder.LOGGER.warn("City Builder: can't save piece set overrides for {}", pack, e);
        }
    }

    // ---- profiles ----

    private static boolean solid(BlockState st) {
        return !st.isAir() && st.getBlock() != com.ldtteam.structurize.blocks.ModBlocks.blockSubstitution.get();
    }

    private static final Map<String, PieceLayout.Grid> grids = new HashMap<>();
    // Which piece each grid is ({pack, path, turns}), for the player alignments.
    private static final Map<PieceLayout.Grid, Object[]> gridOf = new java.util.IdentityHashMap<>();

    static {
        // Player alignments from the joint alignment editor: looked up per joint / straight / direction.
        PieceLayoutAlign.setAlign((j, st, d) -> {
            Object[] a = gridOf.get(j), b = gridOf.get(st);
            if (a == null || b == null) return null;
            String k = PieceLayoutAlign.alignKey((String) a[1], (Integer) a[2], (String) b[1], (Integer) b[2], d);
            String v = PieceSets.alignLookup(PieceCatalog.drafts.getOrDefault((String) a[0], Map.of()), overrides((String) a[0]), PieceSets.builtIn((String) a[0]), k);
            return v == null ? null : PieceLayoutAlign.parseAlign(v);
        });
    }

    /**
     * Sets (or with null, resets to auto) a player alignment, saves it with the pack's overrides, and lays the plan out
     * again so it shows at once.
     */
    static void setAlignment(String pack, String key, int[] shiftDepth) {
        Map<String, String> m = overrides(pack);
        Map<String, String> dr = drafts.get(pack);
        if (dr != null) dr.remove(key);
        if (shiftDepth == null) m.remove(key);
        else m.put(key, shiftDepth[0] + "," + shiftDepth[1]);
        saveOverrides(pack);
        PieceLayoutJoints.clearCache();
        PlanView.linesChanged();
    }

    /** Sets (or with null, removes) one raw override (a joint setting) and saves the pack's overrides. */
    static void setOverride(String pack, String key, String value) {
        Map<String, String> m = overrides(pack);
        if (value == null) m.remove(key);
        else m.put(key, value);
        saveOverrides(pack);
        PieceLayoutJoints.clearCache();
        PlanView.linesChanged();
    }

    /** Drops saved alignments / joint settings and their drafts, saving the overrides once. */
    static void clearAlignments(String pack, java.util.Collection<String> keys) {
        overrides(pack).keySet().removeAll(keys);
        Map<String, String> dr = drafts.get(pack);
        if (dr != null) dr.keySet().removeAll(keys);
        saveOverrides(pack);
        PieceLayoutJoints.clearCache();
        PlanView.linesChanged();
    }

    // Unsaved alignments while the editor adjusts them (pack -> key -> "shift,depth"): read before the saved ones,
    // never written to the file.
    private static final Map<String, Map<String, String>> drafts = new HashMap<>();

    /** A live (unsaved) alignment while the editor adjusts it; null = no draft (the saved one or auto shows). */
    static void draftAlignment(String pack, String key, int[] shiftDepth) {
        Map<String, String> m = drafts.computeIfAbsent(pack, k -> new HashMap<>());
        if (shiftDepth == null) m.remove(key);
        else m.put(key, shiftDepth[0] + "," + shiftDepth[1]);
        PieceLayoutJoints.clearCache();
        PlanView.linesChanged();
    }

    /** Drops every unsaved alignment (the editor closed, the planner ended) and lays the plan out again. */
    static void clearDrafts() {
        if (drafts.isEmpty()) return;
        drafts.clear();
        PieceLayoutJoints.clearCache();
        PlanView.linesChanged();
    }

    /** @return the grid of a piece's blueprint as placed (turned), or null while it loads */
    static PieceLayout.Grid gridFor(String pack, String path, int turns) {
        return grid(pack, path, turns);
    }

    /** @return the piece's blocks as placed (turned), for face matching; null while it loads */
    static PieceLayout.Grid grid(String pack, String path, int turns) {
        turns = PieceLayout.normOrient(turns);
        String key = pack + "|" + path + "|" + turns;
        PieceLayout.Grid done = grids.get(key);
        if (done != null) return done;
        Blueprint bp = rotated(pack, path, turns);
        Integer gao = bp == null ? null : groundOffset(pack, path);
        if (gao == null) return null;
        int[] ids = ids(bp);
        // Ground: the local y at ground level, as the anchor math in place() puts it.
        // A crop may have lost its anchor's tags: its straight's.
        Blueprint tagged = PieceLayoutCrops.cropOf(path) == null ? bp : rotated(pack, PieceLayoutCrops.cropBase(path), turns);
        if (tagged == null) return null;
        PieceLayout.Grid g = new PieceLayout.Grid(bp.getSizeX(), bp.getSizeY(), bp.getSizeZ(), ids, bp.getPrimaryBlockOffset().getY() - gao,
                gao - BlueprintTagUtils.getGroundAnchorOffset(tagged, 1), halves(bp));
        grids.put(key, g);
        gridOf.put(g, new Object[]{pack, path, turns});
        return g;
    }

    /** @return a blueprint's blocks as {@link PieceLayout.Grid} ids (air clears the world when pasted; substitution, 0, leaves it) */
    private static int[] ids(Blueprint bp) {
        int sx = bp.getSizeX(), sy = bp.getSizeY(), sz = bp.getSizeZ();
        int[] ids = new int[sx * sy * sz];
        for (int y = 0; y < sy; y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++) {
                    BlockState st = bp.getBlockState(new BlockPos(x, y, z));
                    ids[(y * sz + z) * sx + x] = st.isAir() ? PieceLayout.Grid.AIR : solid(st) ? 1 + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getId(st.getBlock()) : 0;
                }
        return ids;
    }

    /** @return per cell like {@link #ids}, its top is half a block down: a bottom slab (slope decks measure in half blocks) */
    private static boolean[] halves(Blueprint bp) {
        int sx = bp.getSizeX(), sy = bp.getSizeY(), sz = bp.getSizeZ();
        boolean[] half = new boolean[sx * sy * sz];
        for (int y = 0; y < sy; y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++) {
                    BlockState st = bp.getBlockState(new BlockPos(x, y, z));
                    half[(y * sz + z) * sx + x] = st.hasProperty(net.minecraft.world.level.block.SlabBlock.TYPE)
                            && st.getValue(net.minecraft.world.level.block.SlabBlock.TYPE) == net.minecraft.world.level.block.state.properties.SlabType.BOTTOM;
                }
        return half;
    }

    // Per pack: each piece's ground anchor offset (PieceLayoutGround.groundOffsets), once all its pieces have loaded.
    private static final Map<String, Map<String, Integer>> groundOffsets = new HashMap<>();

    /** @return the piece's ground anchor offset, or null while the pack's pieces load */
    static Integer groundOffset(String pack, String path) {
        // A crop keeps its straight's primary offset height, so its ground offset too.
        path = PieceLayoutCrops.cropBase(path);
        Map<String, Integer> m = groundOffsets.get(pack);
        if (m == null && families(pack) != null) m = groundOffsets.get(pack);
        if (m == null) return null;
        Integer o = m.get(path);
        if (o != null) return o;
        // Not one of the pack's road / wall pieces (a built record of a removed file): its tag, else 1.
        Blueprint bp = rotated(pack, path, 0);
        return bp == null ? null : BlueprintTagUtils.getGroundAnchorOffset(bp, 1);
    }

    static int blocks(String pack, String path) {
        return blockCounts.computeIfAbsent(pack + "|" + path, k -> {
            Blueprint bp = rotated(pack, path, 0);
            if (bp == null) return 0;
            int n = 0;
            for (var info : bp.getBlockInfoAsList()) if (solid(info.getState())) n++;
            return n;
        });
    }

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
     */
    record Layout(List<List<Placed>> lines, List<Integer> shortened, List<int[]> gaps, List<Integer> need, List<Boolean> lineComplete,
                  List<int[]> heights, List<int[]> offs, List<int[]> steep, boolean complete, List<Swap> replaced) {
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
    /** The built segments' pieces as built (keyed by {@link Plan#lineKey}): fixed inputs, never laid out again. Set by PlanView. */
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
        int level = b.ay() - (bp.getPrimaryBlockOffset().getY() - gr.ground()) + 2;
        PieceSets.Role role;
        try {
            role = PieceSets.Role.valueOf(b.role());
        } catch (IllegalArgumentException e) {
            role = PieceSets.Role.OTHER;
        }
        return new Placed(b.path(), b.turns(), new BlockPos(b.ax(), b.ay(), b.az()), box, role, blocks(pack, b.path()), b.ay() - bp.getPrimaryBlockOffset().getY(),
                bp.getSizeY(), level, under(box)[0]);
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
                    p.box()[0], p.box()[1], p.box()[2], p.box()[3], p.role().name()));
        return out;
    }

    private static boolean covers(int[] box, int[] c) {
        return c[0] >= box[0] && c[0] <= box[2] && c[1] >= box[1] && c[1] <= box[3];
    }

    static Layout layout(List<Plan.Line> lines, Map<Long, Integer> jointTypes) {
        return layout(lines, jointTypes, new java.util.HashSet<>());
    }

    /** @param noReach run ends ({@code line * 2 + end}) whose gap-closing reach into a joint clashed: they keep the gap */
    private static Layout layout(List<Plan.Line> lines, Map<Long, Integer> jointTypes, java.util.Set<Integer> noReach) {
        // Run ends reaching into a joint to close a gap: {line, end, index of that piece in the line's pieces}.
        List<int[]> reaches = new ArrayList<>();
        jointNotes.clear();
        jointMatch.clear();
        jointGapAir.clear();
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
            List<Plan.BuiltPiece> stored = l.built() ? builtPieces.get(Plan.lineKey(l.x0(), l.z0(), l.x1(), l.z1())) : null;
            if (stored == null || stored.isEmpty()) continue;
            List<Placed> ps = new ArrayList<>();
            boolean loading = false;
            for (Plan.BuiltPiece b : stored) {
                Placed p = frozen(l.pack(), b);
                if (p == null) loading = true;
                else ps.add(p);
            }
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
                    if (n >= 0) jointNext.computeIfAbsent(key(e[0], e[1]), x -> new ArrayList<>()).add(new int[]{i, idx.get(n), 0, PieceLayoutHeights.BUILT});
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
                            int[] att = PieceLayoutJoints.attach(c, d, ob, og, sg, width, primary.run(), Math.max(3, width));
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
            int[] ground = new int[run.size()];
            for (int q = 0; q < run.size(); q++) {
                cap[q] = placed.get(run.get(q)).role() == PieceSets.Role.END;
                ground[q] = own[q] + l.dy();
            }
            for (int end = 0; end < 2 && run.size() > 0; end++) {
                long k = end == 0 ? key(a[0], a[1]) : key(b[0], b[1]);
                // The end tiles a joint or another segment levels are pinned; the others meet the land.
                if (joints.containsKey(k) || at.getOrDefault(k, List.of()).size() > 1) pin[end == 0 ? 0 : run.size() - 1] = true;
                else freeEnd[end == 0 ? 0 : run.size() - 1] = true;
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
                    lv[q] += pieceDy.getOrDefault(Plan.pieceKey(l, bx[0], bx[1]), 0);
                }
            for (int q = 0; q < run.size(); q++) placed.set(run.get(q), relevel(l.pack(), placed.get(run.get(q)), lv[q]));
            lineRun.put(i, run);
            lineLv.put(i, lv);
            if (walk) {
                int[] hand = new int[run.size()];
                for (int q = 0; q < run.size(); q++) hand[q] = lv[q] - lvOwn[q];
                climbs.put(i, new Climb(seam, fill, pin, cap, freeEnd, ground, hand));
            }
            int segMax = Integer.MIN_VALUE;
            for (int h : hi) segMax = Math.max(segMax, h);
            boolean flat = l.height() == Plan.FLAT || l.height() == Plan.CHAIN;
            heights.add(new int[]{flat && lvOwn.length > 0 ? lvOwn[0] : Integer.MIN_VALUE, segMax});
            // The run's first piece at each joint: {line, index in placed, follows the joint's level}.
            if (lv.length > 0)
                for (int end = 0; end < 2; end++) {
                    long k = end == 0 ? key(a[0], a[1]) : key(b[0], b[1]);
                    if (joints.containsKey(k)) jointNext.computeIfAbsent(k, x -> new ArrayList<>()).add(new int[]{i, run.get(end == 0 ? 0 : run.size() - 1), flat || l.built() ? 0 : 1,
                            flat || l.built() ? PieceLayoutHeights.FLAT : PieceLayoutHeights.FOLLOWS});
                }
            lineComplete.add(ok);
            complete &= ok;
        }
        // One level at every joint: the joint stands as high as its own ground or the first piece of any run meeting
        // it, and those first pieces (follow / smooth runs) rise to it; a run steps only further away.
        // A built joint keeps its level (the world has its blocks); the new runs' first pieces take it, up or down.
        for (long k : fixed) {
            int level = joints.get(k).level();
            for (int[] n : jointNext.getOrDefault(k, List.of())) if (n[2] == 1) setTo(out, lines, lineRun, lineLv, n, level);
        }
        for (var en : jointAt.entrySet()) {
            int[] where = en.getValue();
            List<Placed> ps = out.get(where[0]);
            Placed j = ps.get(where[1]);
            List<int[]> next = jointNext.getOrDefault(en.getKey(), List.of());
            int[] nb = new int[next.size()], kinds = new int[next.size()];
            boolean anyBuilt = false;
            for (int q = 0; q < nb.length; q++) {
                nb[q] = out.get(next.get(q)[0]).get(next.get(q)[1]).level();
                kinds[q] = next.get(q)[3];
                anyBuilt |= kinds[q] == PieceLayoutHeights.BUILT;
            }
            // Next to a built segment: its level, so the new joint and runs join it flush.
            int level = PieceLayoutHeights.jointLevel(j.level(), nb, kinds);
            ps.set(where[1], relevel(lines.get(where[0]).pack(), j, level));
            for (int[] n : next)
                if (n[2] == 1 && anyBuilt) setTo(out, lines, lineRun, lineLv, n, level);
                else if (n[2] == 1) raiseTo(out, lines, lineRun, lineLv, n, level);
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
        List<Swap> replaced = replaceBuilt(lines, out, at, jointAt, frozenLines, upgraded, lineComplete);
        complete &= !lineComplete.contains(false);
        return new Layout(out, shortened, gaps, need, lineComplete, heights, offs, steep, complete, replaced);
    }

    /** @return true when built T piece {@code p} of {@code l} becomes a cross: three built arms and one new, of one kind */
    private static boolean upgrade(List<Plan.Line> lines, List<int[]> meet, Plan.Line l, Placed p) {
        if (p.role() != PieceSets.Role.TEE || meet == null) return false;
        int built = 0, fresh = 0;
        for (int[] m : meet) {
            Plan.Line o = lines.get(m[0]);
            if (!o.tool().equals(l.tool()) || !o.pack().equals(l.pack()) || !sameFamily(o, l)) return false;
            if (o.built()) built++;
            else fresh++;
        }
        return built == 3 && fresh == 1;
    }

    /**
     * A new T laid into a built road's body, or a built T made a cross ({@link Plan#replacesBuilt}): the built pieces
     * under the new joint leave the built segments' layouts, and the cells between the joint and their remaining pieces
     * are refilled with straights and a Fill gaps crop ({@link PieceLayout#refill}) at the level of the pieces they replace, owned by the new
     * arm (sent and frozen with it). Anything that doesn't qualify keeps its overlap (red).
     *
     * @return per line, the built pieces its joint replaces (the server takes them down after placing the new ones) and those new ones
     */
    /** The last joint over built pieces the layout weighed: its role, arms, levels (the dev bridge's lineinfo). */
    static String replaceWhy = "-";
    /**
     * Per line of the last layout whose Fill gaps left cells open, why: "loading" (a piece still loading: try again),
     * "failed &lt;path&gt;" (a piece that never loads), "no_source" (no straight longer than the gap), "no_window", "gate".
     */
    static final Map<Integer, String> fillWhy = new HashMap<>();

    private static List<Swap> replaceBuilt(List<Plan.Line> lines, List<List<Placed>> out, Map<Long, List<int[]>> at, Map<Long, int[]> jointAt,
                                                   Map<Integer, List<Placed>> frozenLines, Map<Long, Object[]> upgraded, List<Boolean> lineComplete) {
        List<Swap> replaced = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) replaced.add(new Swap(new ArrayList<>(), new ArrayList<>(), new java.util.IdentityHashMap<>()));
        Map<Integer, java.util.Set<Placed>> drop = new HashMap<>();
        Map<Integer, List<Placed>> add = new HashMap<>();
        java.util.Set<Long> usedUpgrade = new java.util.HashSet<>();
        for (var en : jointAt.entrySet()) {
            int u = en.getValue()[0];
            Plan.Line ul = lines.get(u);
            List<int[]> meet = at.get(en.getKey());
            if (ul.built() || meet == null) continue;
            Placed j = out.get(u).get(en.getValue()[1]);
            int nb = 0, nn = 0;
            boolean same = true, level = true;
            int[] c = null;
            List<int[]> sup = new ArrayList<>();
            for (int[] m : meet) {
                Plan.Line o = lines.get(m[0]);
                same &= o.tool().equals(ul.tool()) && o.pack().equals(ul.pack()) && sameFamily(o, ul);
                if (m[0] == u) c = m[1] == 0 ? new int[]{o.x0(), o.z0()} : new int[]{o.x1(), o.z1()};
                if (!frozenLines.containsKey(m[0])) {
                    nn++;
                    continue;
                }
                nb++;
                List<Placed> ps = out.get(m[0]);
                for (int q = 0; q < ps.size(); q++)
                    if (!ps.get(q).joint() && overlaps(ps.get(q).box(), j.box())) {
                        sup.add(new int[]{m[0], q});
                        // Within a block (a road following the ground): the joint takes the higher, its refill each arm's own.
                        level &= Math.abs(ps.get(q).level() - j.level()) <= 1;
                    }
            }
            if (nb > 0) {
                StringBuilder w = new StringBuilder(j.role() + " built=" + nb + " new=" + nn + " same=" + same + " joint@" + j.level() + " under:");
                for (int[] x : sup) w.append(' ').append(out.get(x[0]).get(x[1]).level());
                replaceWhy = w.toString();
            }
            if (c == null || !Plan.replacesBuilt(j.role().name(), nb, nn, same, level)) continue;
            Object[] up = upgraded.get(en.getKey());
            if (up != null) {
                usedUpgrade.add(en.getKey());
                replaced.get(u).old().add((Placed) up[1]);
            }
            java.util.Set<Placed> gone = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (int[] x : sup) {
                Placed p = out.get(x[0]).get(x[1]);
                gone.add(p);
                drop.computeIfAbsent(x[0], k -> java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>())).add(p);
                replaced.get(u).old().add(p);
            }
            replaced.get(u).fresh().add(j);
            // Per built arm: the cells from the joint's face to its remaining pieces (or as far as the replaced ones reached).
            for (int[] m : meet) {
                if (!frozenLines.containsKey(m[0])) continue;
                Plan.Line b = lines.get(m[0]);
                int ld = PieceLayout.dir(new int[]{b.x0(), b.z0()}, new int[]{b.x1(), b.z1()}), d = m[1] == 0 ? ld : (ld + 2) % 4;
                int ca = near(new int[]{c[0], c[1], c[0], c[1]}, d), lat = d % 2 == 0 ? c[1] : c[0], jf = far(j.box(), d);
                Placed kept = null, sample = null;
                int supFar = Integer.MIN_VALUE;
                // Any built arm's pieces count (a built T's refills belong to its branch, along the through road).
                for (int[] mm : meet) {
                    if (!frozenLines.containsKey(mm[0])) continue;
                    for (Placed p : out.get(mm[0])) {
                        int[] bx = p.box();
                        boolean onRay = !p.joint() && (d % 2 == 0 ? bx[1] <= lat && lat <= bx[3] : bx[0] <= lat && lat <= bx[2]) && far(bx, d) > ca;
                        if (!onRay) continue;
                        if (gone.contains(p)) {
                            if (far(bx, d) > jf) supFar = Math.max(supFar, far(bx, d));
                            sample = p;
                        } else if (near(bx, d) > jf && (kept == null || near(bx, d) < near(kept.box(), d))) kept = p;
                    }
                }
                int end = kept != null ? near(kept.box(), d) - 1 : supFar;
                if (sample == null) sample = kept;
                if (sample == null || end <= jf) continue;
                PieceSets.Family f = familyOf(b.pack(), b.family());
                PieceSets.Piece primary = primary(b, m[0]);
                List<PieceSets.Group> straights = f == null ? List.of() : groups(b.pack(), f, PieceSets.Role.STRAIGHT);
                int[] lens = runLengths(b);
                if (primary == null || straights.isEmpty() || lens.length == 0) {
                    lineComplete.set(u, false);
                    continue;
                }
                int[] r = PieceLayout.refill(end - jf, lens), sb = sample.box();
                int l0 = d % 2 == 0 ? sb[1] : sb[0], l1 = d % 2 == 0 ? sb[3] : sb[2], pos = jf + 1;
                boolean ok = true;
                for (int k = 0; k < r.length; k++) {
                    int len = r[k];
                    if (len <= 0) continue;
                    String path;
                    int turns;
                    if (k < r.length - 1) {
                        PieceSets.Piece piece = straightOf(straights, primary.across(), len, b, m[0] * 1000 + 900 + k);
                        path = piece.path();
                        turns = sturn(piece, ld, b.flip());
                    } else {
                        // The last cells: a straight cropped to them, as Fill gaps does.
                        PieceSets.Piece src = null;
                        for (int len0 : lens) if (len0 > len && src == null) src = straightOf(straights, primary.across(), len0, b, m[0] * 1000 + 999);
                        turns = src == null ? 0 : sturn(src, ld, b.flip());
                        PieceLayout.Grid gs = src == null ? null : grid(b.pack(), src.path(), turns);
                        Blueprint bp0 = src == null ? null : rotated(b.pack(), src.path(), 0);
                        double[] w = gs == null ? null : PieceLayoutCrops.cropWindow(gs, len, d % 2 == 0, null, null, null);
                        if (w == null || bp0 == null) {
                            ok = false;
                            break;
                        }
                        int[] uw = PieceLayoutCrops.unturnedWindow(turns, d % 2 == 0, (int) w[0], len, bp0.getSizeX(), bp0.getSizeZ());
                        path = PieceLayoutCrops.cropPath(src.path(), uw[0], uw[1], len);
                    }
                    int a0 = pos, a1 = pos + len - 1;
                    pos += len;
                    int[] box = switch (d) {
                        case 0 -> new int[]{a0, l0, a1, l1};
                        case 2 -> new int[]{-a1, l0, -a0, l1};
                        case 1 -> new int[]{l0, a0, l1, a1};
                        default -> new int[]{l0, -a1, l1, -a0};
                    };
                    Placed p = placeAt(b.pack(), path, turns, box, PieceSets.Role.STRAIGHT, sample.level());
                    if (p == null) ok = false;
                    else {
                        add.computeIfAbsent(u, x -> new ArrayList<>()).add(p);
                        replaced.get(u).fresh().add(p);
                        replaced.get(u).arms().put(p, b);
                    }
                }
                if (!ok) lineComplete.set(u, false);
            }
        }
        for (var en : drop.entrySet()) out.get(en.getKey()).removeIf(en.getValue()::contains);
        for (var en : add.entrySet()) out.get(en.getKey()).addAll(en.getValue());
        // A built T whose cell got no cross (it doesn't qualify) stays where it is.
        for (var en : upgraded.entrySet())
            if (!usedUpgrade.contains(en.getKey())) out.get((Integer) en.getValue()[0]).add((Placed) en.getValue()[1]);
        return replaced;
    }

    // A box's nearest / farthest cell along direction d (0 east .. 3 north), as a coordinate growing that way.
    private static int near(int[] b, int d) {
        return d == 0 ? b[0] : d == 2 ? -b[2] : d == 1 ? b[1] : -b[3];
    }

    private static int far(int[] b, int d) {
        return d == 0 ? b[2] : d == 2 ? -b[0] : d == 1 ? b[3] : -b[1];
    }

    // Per pack | path | turns: how far the piece may be cut / raised and stay whole (PieceLayoutHeights.cover).
    private static final Map<String, int[]> covers = new HashMap<>();

    /**
     * @return per run tile {lowest, highest} level its piece may stand at ({@link PieceLayout#cover}): cut no deeper than
     * its air, raised no higher than its foundation, both from where plain Follow ground puts it ({@code ground}: its
     * own ground and the segment's dy). Uneven ground under a rigid piece isn't held against it: it always sat that way.
     * Slopes and pieces still loading have no limit.
     */
    private static int[][] covers(String pack, List<Placed> placed, List<Integer> run, int[] ground) {
        int[][] out = new int[2][run.size()];
        for (int q = 0; q < run.size(); q++) {
            Placed p = placed.get(run.get(q));
            int[] c = null;
            if (p.role() != PieceSets.Role.SLOPE) {
                String k = pack + "|" + p.path() + "|" + PieceLayout.normOrient(p.turns());
                c = covers.get(k);
                PieceLayout.Grid g = c == null ? grid(pack, p.path(), p.turns()) : null;
                if (g != null) covers.put(k, c = PieceLayoutHeights.cover(g));
            }
            out[0][q] = c == null ? -PieceLayoutHeights.ANY : ground[q] - c[0];
            out[1][q] = c == null ? PieceLayoutHeights.ANY : ground[q] + c[1];
        }
        return out;
    }

    /**
     * A road run's climb inputs: slope seams and filler indices ({@link #swapSlopes}), end tiles pinned by a joint or
     * another segment, caps, free ends and every tile's own ground, the hand steps per tile.
     */
    private record Climb(int[] seam, int[] fill, boolean[] pin, boolean[] cap, boolean[] free, int[] ground, int[] hand) {
    }

    /**
     * No hard step over one block between road pieces ({@link PieceLayout#clampClimb}), after the joints levelled the
     * runs' ends: two segments meeting with no joint piece first have the lower end raised to within one of the other
     * (else the higher lowered, when only it may move); each run then spreads its climbs away from its pinned tiles.
     * Hand steps ride on top (the player's own); a slope's filler straight moves with it.
     *
     * @return per line too steep to walk ({@link PieceLayoutHeights.Clamp#steep}), the index in its pieces where the step stays
     */
    private static Map<Integer, Integer> climb(List<List<Placed>> out, List<Plan.Line> lines, Map<Integer, List<Integer>> lineRun, Map<Integer, Climb> climbs,
                                               Map<Long, List<int[]>> at, Map<Long, Placed> joints) {
        Map<Integer, Integer> steep = new HashMap<>();
        for (var en : at.entrySet()) {
            List<int[]> m = en.getValue();
            if (joints.containsKey(en.getKey()) || m.size() != 2 || lineRun.getOrDefault(m.get(0)[0], List.of()).isEmpty()
                    || lineRun.getOrDefault(m.get(1)[0], List.of()).isEmpty()) continue;
            int[] lvl = new int[2], idx = new int[2];
            for (int s = 0; s < 2; s++) {
                List<Integer> run = lineRun.get(m.get(s)[0]);
                Climb c = climbs.get(m.get(s)[0]);
                int q = m.get(s)[1] == 0 ? 0 : run.size() - 1;
                idx[s] = q;
                lvl[s] = out.get(m.get(s)[0]).get(run.get(q)).level() - (c == null ? 0 : c.hand()[q]);
            }
            if (Math.abs(lvl[0] - lvl[1]) <= 1) continue;
            int low = lvl[0] < lvl[1] ? 0 : 1, s = climbs.containsKey(m.get(low)[0]) ? low : 1 - low;
            Climb c = climbs.get(m.get(s)[0]);
            if (c == null) continue;
            int li = m.get(s)[0], q = idx[s], to = s == low ? lvl[1 - s] - 1 : lvl[1 - s] + 1;
            int at0 = lineRun.get(li).get(q);
            out.get(li).set(at0, relevel(lines.get(li).pack(), out.get(li).get(at0), to + c.hand()[q]));
        }
        for (var en : climbs.entrySet()) {
            int li = en.getKey();
            Climb c = en.getValue();
            List<Integer> run = lineRun.get(li);
            List<Placed> ps = out.get(li);
            String pack = lines.get(li).pack();
            int[] base = new int[run.size()];
            for (int q = 0; q < base.length; q++) base[q] = ps.get(run.get(q)).level() - c.hand()[q];
            // A cap against a slope keeps its level (the slope's end meets its deck).
            boolean[] fixed = c.pin().clone();
            for (int q = 0; q < base.length; q++)
                fixed[q] |= c.cap()[q] && (q > 0 && c.seam()[q - 1] != 0 || q + 1 < base.length && c.seam()[q] != 0);
            int[][] cv = covers(pack, ps, run, c.ground());
            PieceLayoutHeights.Clamp cl = PieceLayoutHeights.clampClimb(base, c.seam(), fixed, c.ground(), c.free(), cv[0], cv[1], 1);
            int[] lv = cl.lv();
            if (cl.steep() >= 0) steep.put(li, run.get(cl.steep()));
            // A hand step stays as the player set it; one that leaves a seam over 1 block is still pointed out.
            for (int q = 0; q + 1 < base.length && !steep.containsKey(li); q++)
                if (Math.abs(lv[q + 1] + c.hand()[q + 1] - lv[q] - c.hand()[q] - c.seam()[q]) > 1) steep.put(li, run.get(c.hand()[q + 1] != 0 ? q + 1 : q));
            for (int q = 0; q < base.length; q++) {
                if (lv[q] == base[q]) continue;
                ps.set(run.get(q), relevel(pack, ps.get(run.get(q)), lv[q] + c.hand()[q]));
                int fq = c.fill()[q];
                if (fq >= 0) ps.set(fq, relevel(pack, ps.get(fq), ps.get(fq).level() + lv[q] - base[q]));
            }
        }
        return steep;
    }

    /**
     * Sets a run's first piece {@code n} = {line, index} to a built joint's level, up or down: a follow run's other
     * pieces keep their own (it steps back to the terrain), a smoothed run follows outward one block per piece.
     */
    private static void setTo(List<List<Placed>> out, List<Plan.Line> lines, Map<Integer, List<Integer>> lineRun, Map<Integer, int[]> lineLv, int[] n, int level) {
        Plan.Line l = lines.get(n[0]);
        List<Integer> run = lineRun.get(n[0]);
        int[] lv = lineLv.get(n[0]);
        if (run == null || lv == null || l.height() != Plan.SMOOTH) {
            out.get(n[0]).set(n[1], relevel(l.pack(), out.get(n[0]).get(n[1]), level));
            return;
        }
        int[] set = PieceLayoutHeights.setSmooth(lv, run.indexOf(n[1]), level);
        for (int q = 0; q < run.size(); q++) if (set[q] != lv[q]) out.get(n[0]).set(run.get(q), relevel(l.pack(), out.get(n[0]).get(run.get(q)), set[q]));
        lineLv.put(n[0], set);
    }

    /**
     * Raises a run's first piece {@code n} = {line, index} to a joint's level; a smoothed run is smoothed outward from
     * it again (raised only), so no piece sits more than one block below the one before.
     */
    private static void raiseTo(List<List<Placed>> out, List<Plan.Line> lines, Map<Integer, List<Integer>> lineRun, Map<Integer, int[]> lineLv, int[] n, int level) {
        Plan.Line l = lines.get(n[0]);
        List<Integer> run = lineRun.get(n[0]);
        int[] lv = lineLv.get(n[0]);
        if (run == null || lv == null || l.height() != Plan.SMOOTH) {
            out.get(n[0]).set(n[1], relevel(l.pack(), out.get(n[0]).get(n[1]), Math.max(level, out.get(n[0]).get(n[1]).level())));
            return;
        }
        int[] raised = PieceLayoutHeights.raiseSmooth(lv, run.indexOf(n[1]), level);
        for (int q = 0; q < run.size(); q++) if (raised[q] != lv[q]) out.get(n[0]).set(run.get(q), relevel(l.pack(), out.get(n[0]).get(run.get(q)), raised[q]));
        lineLv.put(n[0], raised);
    }

    /**
     * @param type the joint type the next joint will most likely get ({@link Plan#J_AUTO}: a corner)
     * @return the cells such a joint takes from a run meeting it (0 while loading or with no such piece)
     */
    static int expectedReach(Plan.Line l, int type) {
        return expectedReach(l, type, false);
    }

    /** @param concave the walls meeting there face out into the bend ({@link PieceLayout#concave}): auto takes the inner corner */
    static int expectedReach(Plan.Line l, int type, boolean concave) {
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        if (f == null) return 0;
        for (PieceSets.Role r : PieceLayout.jointRoles(type, 2, false, l.towers(), concave)) if (!groups(l.pack(), f, r).isEmpty()) return reachOf(l, r);
        return 0;
    }

    /** @return the cells a joint piece of role {@code r} takes from a run meeting it (0 for none or while loading) */
    static int reachOf(Plan.Line l, PieceSets.Role r) {
        if (r == null) return 0;
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        PieceSets.Piece st = primary(l, 0);
        if (f == null || st == null) return 0;
        List<PieceSets.Group> gs = groups(l.pack(), f, r);
        if (gs.isEmpty()) return 0;
        PieceLayout.Grid jg = grid(l.pack(), gs.get(0).pickAs(st, l.level(), 0).path(), 0), sg = grid(l.pack(), st.path(), sturn(st, 0, l.flip()));
        if (jg == null || sg == null) return 0;
        int[] c = {0, 0};
        return PieceLayoutJoints.attach(c, 0, PieceLayout.centred(c, jg.sx(), jg.sz()), jg, sg, st.across(), st.run(), Math.max(3, st.across()))[0];
    }

    /** @return the run lengths of the line's straights of its main width (what length snapping tiles with) */
    static int[] runLengths(Plan.Line l) {
        PieceSets.Piece p = primary(l, 0);
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        if (p == null || f == null) return new int[0];
        return PieceSets.runPieces(groups(l.pack(), f, PieceSets.Role.STRAIGHT), runNumber(l), p.across()).stream().mapToInt(PieceSets.Piece::run).distinct().toArray();
    }

    /** @return the number every piece of the line's runs shares: its straight's (level or variant), or -1 for mixed variants */
    static int runNumber(Plan.Line l) {
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        List<PieceSets.Group> st = f == null ? List.of() : groups(l.pack(), f, PieceSets.Role.STRAIGHT);
        if (st.isEmpty() || !st.get(0).levels() && l.variant() < 0) return -1;
        PieceSets.Piece p = primary(l, 0);
        return p == null ? -1 : p.number();
    }

    /**
     * @return every piece the line's family uses at its level / variant, with its role, in browse order (straights,
     * corner, inner corner, T, cross, end, gate, tower); empty while loading
     */
    static List<Map.Entry<PieceSets.Role, PieceSets.Piece>> browse(Plan.Line l) {
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        if (f == null) return List.of();
        Map<PieceSets.Role, List<PieceSets.Piece>> per = new java.util.EnumMap<>(PieceSets.Role.class);
        Map<String, PieceSets.Role> roleOf = new HashMap<>();
        for (PieceSets.Role r : PieceSets.BROWSE) {
            List<PieceSets.Piece> ps = new ArrayList<>();
            for (PieceSets.Group g : groups(l.pack(), f, r)) {
                ps.add(g.pick(g.levels() ? l.level() : Math.max(0, l.variant()), 0));
                if (r != PieceSets.Role.STRAIGHT) break;
            }
            per.put(r, ps);
            for (PieceSets.Piece p : ps) roleOf.putIfAbsent(p.path(), r);
        }
        List<Map.Entry<PieceSets.Role, PieceSets.Piece>> out = new ArrayList<>();
        for (PieceSets.Piece p : PieceSets.browse(per)) out.add(Map.entry(roleOf.get(p.path()), p));
        return out;
    }

    /** @return the line's main straight at its level / variant (sets its width), or null without one */
    static PieceSets.Piece primary(Plan.Line l, int seed) {
        Map<String, PieceSets.Family> fs = families(l.pack());
        PieceSets.Family f = familyOf(l.pack(), l.family());
        List<PieceSets.Group> st = f == null ? List.of() : groups(l.pack(), f, PieceSets.Role.STRAIGHT);
        return st.isEmpty() ? null : st.get(0).pick(st.get(0).levels() ? l.level() : l.variant(), seed * 1000);
    }

    /**
     * Swaps slopes into a laid-out run ({@link PieceLayout#slopeSwaps}): each swapped tile's straight becomes the slope
     * of its length, placed with {@link PieceLayout#slopeOrient} as Role.SLOPE in the same box. Never swapped: gates,
     * caps and the tiles sharing their seam, Fill-gap crops, pieces stepped by hand; the end tiles at a joint (or any
     * other segment's end) are fixed by it (a joint re-levels them afterwards).
     *
     * @param run the run pieces' indices in {@code placed}, in order; @param lv their levels
     * @param ground per tile its own ground level, or null: else the levels are first shaped so no seam steps more
     *               than the tallest slope and the free ends ({@code free}) meet their ground, so the swap can cover
     *               what a walkable climb needs ({@link PieceLayout#clampClimb}; the final clamp to 1 comes after)
     * @param seam out: per seam a placed slope covers, its rise ({@link PieceLayout#clampClimb}); @param fill out: per
     *             tile, the index in {@code placed} of the straight sharing it with a shorter slope (-1: none)
     * @return the levels after the swap (stacks climb tile by tile)
     */
    private static int[] swapSlopes(Plan.Line l, PieceSets.Family f, PieceSets.Piece primary, List<Placed> placed, List<Integer> run, int[] lv, int dir,
                                    int[] a, int[] b, Map<Long, List<int[]>> at, Map<Long, Placed> joints, int[] ground, boolean[] free, int[] seam, int[] fill) {
        if (f == null || primary == null) return lv;
        List<SlopeFit> fits = slopeFits(l.pack(), f, primary);
        if (fits == null) return null;
        if (fits.isEmpty()) return lv;
        int n = run.size();
        int[] lens = new int[n];
        boolean[] locked = new boolean[n], fixed = new boolean[n];
        for (int q = 0; q < n; q++) {
            Placed p = placed.get(run.get(q));
            int[] bx = p.box();
            lens[q] = dir % 2 == 0 ? bx[2] - bx[0] + 1 : bx[3] - bx[1] + 1;
            boolean special = p.role() != PieceSets.Role.STRAIGHT;
            locked[q] |= special || PieceLayoutCrops.cropOf(p.path()) != null || pieceDy.getOrDefault(Plan.pieceKey(l, bx[0], bx[1]), 0) != 0;
            // A gate's seam neighbours share its level; a cap's may slope away from it (shareSeams left them level with it).
            if (p.role() == PieceSets.Role.GATE) {
                if (q > 0) locked[q - 1] = true;
                if (q + 1 < n) locked[q + 1] = true;
            }
        }
        for (int end = 0; end < 2; end++) {
            long k = end == 0 ? key(a[0], a[1]) : key(b[0], b[1]);
            if (joints.containsKey(k) || at.getOrDefault(k, List.of()).size() > 1) fixed[end == 0 ? 0 : n - 1] = true;
        }
        List<PieceLayoutSlopes.SlopeShape> shapes = new ArrayList<>();
        for (SlopeFit sf : fits) shapes.add(sf.shape());
        // Straights that may share a tile with a shorter slope: the run's own (its number, its width).
        List<PieceSets.Piece> straights = PieceSets.runPieces(groups(l.pack(), f, PieceSets.Role.STRAIGHT), primary.number(), primary.across());
        int[] fillers = straights.stream().mapToInt(PieceSets.Piece::run).distinct().toArray();
        if (ground != null) {
            int tallest = 1;
            for (PieceLayoutSlopes.SlopeShape sh : shapes) tallest = Math.max(tallest, sh.rise());
            int[][] cv = covers(l.pack(), placed, run, ground);
            lv = PieceLayoutHeights.clampClimb(lv, new int[n - 1], fixed, ground, free, cv[0], cv[1], tallest).lv();
        }
        PieceLayoutSlopes.SlopeSwaps sw = PieceLayoutSlopes.slopeSwaps(lv, lens, locked, fixed, shapes, fillers);
        int straightDir = (dir + (l.flip() ? 2 : 0)) & 3;
        int[] out = lv.clone();
        // Every swap placed first: one still loading leaves the run as it is this pass (null: lay out again).
        Placed[] slopes = new Placed[n], fillersPlaced = new Placed[n];
        for (int q = 0; q < n; q++) {
            if (sw.slope()[q] < 0) continue;
            SlopeFit sf = fits.get(sw.slope()[q]);
            int[] box = placed.get(run.get(q)).box(), sBox = box, fBox = null;
            PieceSets.Piece fp = null;
            int fl = sw.filler()[q];
            if (fl > 0) {
                fp = straights.stream().filter(p -> p.run() == fl).findFirst().orElse(null);
                if (fp == null) continue;
                // The straight on the tile's low side, the slope against its high side.
                int[][] two = splitBox(box, dir, sw.lowFirst()[q] ? fl : lens[q] - fl);
                fBox = sw.lowFirst()[q] ? two[0] : two[1];
                sBox = sw.lowFirst()[q] ? two[1] : two[0];
            }
            Placed s = place(l.pack(), sf.piece().path(), PieceLayoutSlopes.slopeOrient(sf.shape(), dir, sw.lowFirst()[q], straightDir, sf.fit()), sBox, PieceSets.Role.SLOPE);
            Placed fs = fp == null ? null : placeAt(l.pack(), fp.path(), sturn(fp, dir, l.flip()), fBox, PieceSets.Role.STRAIGHT, sw.lv()[q]);
            // A blueprint that failed to load: that tile keeps its straight.
            if (s == null && failed(l.pack(), sf.piece().path()) || fp != null && fs == null && failed(l.pack(), fp.path())) continue;
            if (s == null || fp != null && fs == null) return null;
            slopes[q] = s;
            fillersPlaced[q] = fs;
        }
        for (int q = 0; q < n; q++) {
            if (slopes[q] == null) continue;
            placed.set(run.get(q), slopes[q]);
            // The filler isn't a run piece: it stands at the slope's low level as placed (never at a joint, never stepped).
            if (fillersPlaced[q] != null) {
                fill[q] = placed.size();
                placed.add(fillersPlaced[q]);
            }
            out[q] = sw.lv()[q];
            int rise = fits.get(sw.slope()[q]).shape().rise();
            if (sw.lowFirst()[q] && q + 1 < n) seam[q] = rise;
            else if (!sw.lowFirst()[q] && q > 0) seam[q - 1] = -rise;
        }
        return out;
    }

    /** @return a run box cut across the run after its first {@code first} cells along {@code dir}: {first part, the rest} */
    private static int[][] splitBox(int[] b, int dir, int first) {
        return switch (dir) {
            case 0 -> new int[][]{{b[0], b[1], b[0] + first - 1, b[3]}, {b[0] + first, b[1], b[2], b[3]}};
            case 2 -> new int[][]{{b[2] - first + 1, b[1], b[2], b[3]}, {b[0], b[1], b[2] - first, b[3]}};
            case 1 -> new int[][]{{b[0], b[1], b[2], b[1] + first - 1}, {b[0], b[1] + first, b[2], b[3]}};
            default -> new int[][]{{b[0], b[3] - first + 1, b[2], b[3]}, {b[0], b[1], b[2], b[3] - first}};
        };
    }

    /** A slope piece that fits a straight: its measured shape and how it goes down a run ({@link PieceLayout#autoFit}). */
    record SlopeFit(PieceSets.Piece piece, PieceLayoutSlopes.SlopeShape shape, int fit) {
    }

    // Per pack | family | straight | set-up version: the family's slopes that fit that straight, sorted by path.
    private static final Map<String, List<SlopeFit>> slopeFits = new HashMap<>();

    /**
     * The family's SLOPE pieces (as set up) the planner may swap in for steps between this straight's tiles: each
     * measured unturned ({@link PieceLayout#analyse} along its own axis) against the straight, kept when
     * {@link PieceLayout#autoFit} passes and its box is as wide; sorted by path (slopeSwaps' tie order).
     *
     * @return the fits, or null while a piece's blocks load
     */
    static List<SlopeFit> slopeFits(String pack, PieceSets.Family f, PieceSets.Piece straight) {
        String key = pack + "|" + f.tool() + ":" + f.key() + "|" + straight.path() + "|" + setupVersion;
        List<SlopeFit> done = slopeFits.get(key);
        if (done != null) return done;
        PieceLayout.Grid sg = grid(pack, straight.path(), 0);
        // A straight that failed to load for good: no slopes (never "still loading").
        if (sg == null) return failed(pack, straight.path()) ? List.of() : null;
        PieceLayoutSlopes.SlopeShape t = PieceLayoutSlopes.analyse(sg, straight.axis());
        List<SlopeFit> out = new ArrayList<>();
        for (PieceSets.Group gr : groups(pack, f, PieceSets.Role.SLOPE))
            for (PieceSets.Piece p : gr.pieces()) {
                PieceLayout.Grid g = grid(pack, p.path(), 0);
                if (g == null && failed(pack, p.path())) continue;
                if (g == null) return null;
                // No axis set: the longer side first, then the other (a short, wide slope like Shogun's upone climbs across its longer side).
                int along = g.sx() >= g.sz() ? 0 : 1;
                for (int ax : p.axis() >= 0 ? new int[]{p.axis()} : new int[]{along, 1 - along}) {
                    PieceLayoutSlopes.SlopeShape s = PieceLayoutSlopes.analyse(g, ax);
                    int fit = PieceLayoutSlopes.autoFit(s, t);
                    if (fit != PieceLayoutSlopes.NO_FIT && s.across() == t.across()) {
                        out.add(new SlopeFit(p, s, fit));
                        break;
                    }
                }
            }
        out.sort(java.util.Comparator.comparing(sf -> sf.piece().path()));
        slopeFits.put(key, out);
        return out;
    }

    /**
     * @return why Follow ground (slopes) can't be used with this set: a lang key ("no slope pieces", "they don't fit
     * its straights"), or null when it can (or while its pieces load: the layout simply finds none yet)
     */
    static String slopesMissing(String pack, String famKey) {
        PieceSets.Family f = familyOf(pack, famKey);
        if (f == null) return null;
        if (groups(pack, f, PieceSets.Role.SLOPE).isEmpty()) return "mccitybuilder.line.slopes.none";
        List<PieceSets.Group> st = groups(pack, f, PieceSets.Role.STRAIGHT);
        if (st.isEmpty()) return "mccitybuilder.line.slopes.none";
        List<SlopeFit> fits = slopeFits(pack, f, st.get(0).pick(st.get(0).levels() ? LineView.level : 0, 0));
        return fits != null && fits.isEmpty() ? "mccitybuilder.line.slopes.no_fit" : null;
    }

    /**
     * A straight piece of the line's family at the line's start (the preview under the cursor before a chain starts).
     *
     * @return the piece, or null while it loads
     */
    static Placed preview(Plan.Line l) {
        PieceSets.Piece p = primary(l, 0);
        if (p == null) return null;
        int[] a = {l.x0(), l.z0()};
        int dir = PieceLayout.dir(a, new int[]{l.x1(), l.z1()});
        return place(l.pack(), p.path(), sturn(p, dir, l.flip()), PieceLayout.boxes(a, dir, 0, List.of(p.run()), p.across(), 0).get(0), PieceSets.Role.STRAIGHT);
    }

    /** @return a straight of run length {@code run} and the line's width, of the run's number ({@link #runNumber}) */
    private static PieceSets.Piece straightOf(List<PieceSets.Group> straights, int width, int run, Plan.Line l, int seed) {
        // Only the run's number (mixed variants: any of this length, picked by the seed).
        List<PieceSets.Piece> ps = PieceSets.runPieces(straights, runNumber(l), width);
        ps.removeIf(p -> p.run() != run);
        if (!ps.isEmpty()) return ps.get(Math.floorMod(seed * 31 + 7, ps.size()));
        return straights.get(0).pick(straights.get(0).levels() ? l.level() : l.variant(), seed);
    }

    private static boolean collinear(Plan.Line l, int d, List<int[]> meet, List<Plan.Line> lines) {
        if (meet.size() != 1) return false;
        Plan.Line o = lines.get(meet.get(0)[0]);
        int od = meet.get(0)[1] == 0 ? PieceLayout.dir(new int[]{o.x0(), o.z0()}, new int[]{o.x1(), o.z1()})
                : (PieceLayout.dir(new int[]{o.x0(), o.z0()}, new int[]{o.x1(), o.z1()}) + 2) % 4;
        return od == (d + 2) % 4;
    }

    // Per joint cell, from the last layout: {role ordinal, cells the meeting runs leave uncovered, the same with a
    // tower (-1: no tower)}, for the edit-mode labels and the "try Tower" hint.
    static final Map<Long, int[]> jointNotes = new HashMap<>();
    // Per joint cell from the last layout: its configuration's set run alignments by direction out ({@link PieceLayoutAlign.JointFix}).
    private static final Map<Long, Map<Integer, int[]>> jointFixes = new HashMap<>();
    // Per joint cell from the last layout: the quarter turns from its configuration's frame to the world.
    private static final Map<Long, Integer> jointRots = new HashMap<>();
    // Per road corner cell turned off its contact pick in the last layout: its two arms' directions out (its runs keep to its outer edge).
    private static final Map<Long, int[]> jointOuts = new HashMap<>();
    /** Per joint cell from the last layout: the least match of the runs meeting it ({@link PieceLayout.Fit#match}, 1 = continuous). */
    static final Map<Long, Double> jointMatch = new HashMap<>();
    /** Per joint cell from the last layout: a run stops at the joint's box (its ring is air an overlap would clear). */
    static final java.util.Set<Long> jointGapAir = new java.util.HashSet<>();

    private static void noteFit(long cell, PieceLayout.Fit f) {
        jointMatch.merge(cell, f.match(), Math::min);
        if (f.depth() < 0) jointGapAir.add(cell);
    }

    // Set by joint() when it returned null only because a blueprint is still loading.
    private static boolean jointLoading;

    /**
     * The joint piece at cell {@code c}, by the joint's type ({@link Plan#J_AUTO} unless the player chose one):
     * auto = an outer or inner corner for an L (inner when the walls face out into its bend, {@link PieceLayout#concave}), T or cross by how many lines meet, nothing for two lines in a
     * straight line; a tower only when chosen (or for old segments drawn with towers), or when auto's pick would cost
     * the runs whole straights a tower keeps. Among the role's variants and turns: the turn whose faces best match a
     * straight's end; the variant leaving the runs the least uncovered cells ({@link PieceLayout#pickJoint}).
     *
     * @param orient the piece orientation chosen for this joint in edit mode (RotationMirror ordinal), or -1 = automatic
     * @return the piece, or null for a butt joint (none / no piece) or while pieces load ({@link #jointLoading})
     */
    private static Placed joint(Plan.Line l, PieceSets.Family f, int[] c, int d, List<int[]> meet, List<Plan.Line> lines, int i, PieceSets.Piece straight,
                                int width, int type, int orient) {
        boolean collinear = collinear(l, d, meet, lines);
        int degree = meet.size() + 1;
        // Directions out of the joint along each line, and the lines.
        List<Integer> outs = new ArrayList<>(List.of(d));
        List<Plan.Line> at = new ArrayList<>(List.of(l));
        for (int[] m : meet) {
            Plan.Line o = lines.get(m[0]);
            int od = PieceLayout.dir(new int[]{o.x0(), o.z0()}, new int[]{o.x1(), o.z1()});
            outs.add(m[1] == 0 ? od : (od + 2) % 4);
            at.add(o);
        }
        // The first role the family has, in the type's order of stand-ins; none = a butt joint.
        List<PieceSets.Role> primary = new ArrayList<>(), fallback = new ArrayList<>();
        // The inner corner by the walls' outside, but never where a built wall meets (it may have been laid out before
        // that rule, and no record of it may be kept) nor at an auto joint turned by hand before it (oriented as a corner).
        boolean concave = orient < 0 && at.stream().noneMatch(Plan.Line::built) && PieceLayout.concave(at, outs);
        for (PieceSets.Role r : PieceLayout.jointRoles(type, degree, collinear, l.towers(), concave))
            if (!groups(l.pack(), f, r).isEmpty()) {
                primary.add(r);
                break;
            }
        if (primary.isEmpty()) return null;
        // A tower, for the hint only ("try Tower: 0 gap"), never picked here.
        if (!primary.contains(PieceSets.Role.TOWER)) fallback.add(PieceSets.Role.TOWER);
        // The joint's level from the widest line meeting it, whichever line reaches the cell first.
        int[] ws = new int[at.size()], lvs = new int[at.size()];
        for (int o = 0; o < at.size(); o++) {
            PieceSets.Piece st = primary(at.get(o), 0);
            // Unknown while the pack loads; a family without straights has no say.
            ws[o] = st != null ? st.across() : families(at.get(o).pack()) == null ? -1 : 0;
            lvs[o] = at.get(o).level();
        }
        int li = PieceLayout.jointLevelLine(ws, lvs);
        if (li < 0) {
            jointLoading = true;
            return null;
        }
        int level = lvs[li];
        // The joint's piece shares the number of that line's straight (its level, or its variant).
        PieceSets.Piece like = primary(at.get(li), 0);
        // Laid out in the configuration's own frame (turned back after), so the drawing direction never changes it.
        int[] frames = jointFrames(outs, at);
        List<PieceSets.Piece> cands = new ArrayList<>();
        List<PieceSets.Role> roles = new ArrayList<>();
        int primaries = 0;
        for (List<PieceSets.Role> rs : List.of(primary, fallback)) {
            for (PieceSets.Role r : rs)
                for (PieceSets.Group g : groups(l.pack(), f, r)) {
                    cands.add(g.pickAs(like, level, i));
                    roles.add(r);
                }
            if (rs == primary) primaries = cands.size();
        }
        if (cands.isEmpty()) return null;
        List<int[]> fits = new ArrayList<>();
        int[] turns = new int[cands.size()];
        PieceLayoutAlign.JointFix[] fixes = new PieceLayoutAlign.JointFix[cands.size()];
        int[] rots = new int[cands.size()];
        boolean[] turned = new boolean[cands.size()];
        // A square straight (jungle's diagonal walks) has no run axis to compare a corner's arms with.
        PieceSets.Piece rs = primary(l, 0);
        boolean roadL = !l.isWall() && outs.size() == 2 && outs.get(0) % 2 != outs.get(1) % 2 && rs != null && rs.sx() != rs.sz();
        for (int q = 0; q < cands.size(); q++) {
            PieceSets.Piece p = cands.get(q);
            // Each frame the joint may be laid out in (an L has two): the one whose weakest run meets it best.
            int rot = frames[0], best = 0;
            List<Integer> oc = new ArrayList<>();
            double bestScore = -1;
            int bestFlush = -1;
            for (int fr : frames) {
                List<Integer> ocf = new ArrayList<>();
                for (int o : outs) ocf.add(Math.floorMod(o - fr, 4));
                double[] contact = new double[4], shape = new double[4], bestMatch = new double[4], weakest = new double[4];
                boolean[] closedRun = new boolean[4];
                java.util.Arrays.fill(bestMatch, 1);
                java.util.Arrays.fill(weakest, 1);
                boolean roadCorner = roadL && (roles.get(q) == PieceSets.Role.CORNER || roles.get(q) == PieceSets.Role.INNER);
                for (int k = 0; k < 4; k++) {
                    PieceLayout.Grid jg = grid(l.pack(), p.path(), k);
                    // Every turn must be scored, or the pick could change once the rest loads.
                    if (jg == null) {
                        jointLoading = !failed(l.pack(), p.path());
                        return null;
                    }
                    int[] jb = PieceLayout.centred(c, jg.sx(), jg.sz());
                    double score = 0;
                    for (int o = 0; o < ocf.size(); o++) {
                        // Each line's straight as it is really placed: turned for that line's own direction and flip (a line
                        // arriving at the joint runs the other way from one leaving it).
                        Plan.Line ln = at.get(o);
                        PieceSets.Piece st = primary(ln, 0);
                        if (st == null) continue;
                        int ldir = PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()});
                        PieceLayout.Grid sg = grid(ln.pack(), st.path(), sturn(st, ldir, ln.flip()) - fr);
                        if (sg == null) {
                            jointLoading = !failed(ln.pack(), st.path());
                            return null;
                        }
                        // By shape and material: a road corner's faces can share a shape, its open sides share the road's blocks.
                        score += PieceLayoutJoints.faceScore(c, ocf.get(o), jb, jg, sg, st.across(), st.run());
                        // The floor judges wall corners only, by their weakest run (towers, T's, crosses and roads keep their contact order).
                        if (outs.size() == 2 && l.isWall() && (roles.get(q) == PieceSets.Role.CORNER || roles.get(q) == PieceSets.Role.INNER)) bestMatch[k] = Math.min(bestMatch[k], PieceLayout.fit(c, ocf.get(o), jb, jg, sg, st.across(), st.run(), Math.max(3, st.across())).match());
                        if (roadCorner) weakest[k] = Math.min(weakest[k], PieceLayout.fit(c, ocf.get(o), jb, jg, sg, st.across(), st.run(), Math.max(3, st.across())).match());
                    }
                    contact[k] = score;
                    // Ties (no run touches, or symmetric faces): the turn whose arms look like the line's straight.
                    PieceSets.Piece st0 = primary(l, 0);
                    PieceLayout.Grid sg0 = st0 == null ? null : grid(l.pack(), st0.path(), 0);
                    if (sg0 != null) {
                        double[] ac = PieceLayoutJoints.armClosed(jg, ocf, sg0, l.flip());
                        shape[k] = ac[0] - ac[1];
                        closedRun[k] = roadCorner && PieceLayoutJoints.closedTowardRun(jg, ocf, sg0, l.flip());
                    }
                }
                int pick = PieceLayoutJoints.pickTurn(contact, bestMatch, shape);
                // Only a road corner whose pick turns a closed side toward a run changes (corners already right never do).
                int alt = roadCorner && closedRun[pick] ? PieceLayoutJoints.pickRoadCorner(contact, bestMatch, shape, closedRun, weakest) : pick;
                boolean fixTurn = alt != pick;
                pick = alt;
                PieceLayout.Grid jp = grid(l.pack(), p.path(), pick);
                int[] jpb = jp == null ? null : PieceLayout.centred(c, jp.sx(), jp.sz());
                double worst = 1;
                List<int[]> bxs = new ArrayList<>();
                List<PieceLayout.Fit> fs = new ArrayList<>();
                int[] ocArr = new int[ocf.size()];
                for (int o = 0; o < at.size() && jp != null; o++) {
                    ocArr[o] = ocf.get(o);
                    Plan.Line ln = at.get(o);
                    PieceSets.Piece st = primary(ln, 0);
                    PieceLayout.Grid sg = st == null ? null : grid(ln.pack(), st.path(), sturn(st, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip()) - fr);
                    PieceLayout.Fit rf = sg == null ? new PieceLayout.Fit(0, 0, 1, 0) : PieceLayout.fit(c, ocf.get(o), jpb, jp, sg, st.across(), st.run(), Math.max(3, st.across()));
                    worst = Math.min(worst, rf.match());
                    fs.add(rf);
                    bxs.add(sg == null ? new int[4] : PieceLayout.boxes(c, ocf.get(o), rf.off(), List.of(st.run()), st.across(), rf.shift()).get(0));
                }
                double score = PieceLayout.frameScore(worst, contact[pick]);
                // A tie: the frame whose runs sit flush with the L's outer edge.
                int flush = jp == null || fs.size() < ocArr.length ? 0 : PieceLayout.outerFlush(ocArr, jpb, bxs);
                if (score > bestScore + 1e-9 || score > bestScore - 1e-9 && flush > bestFlush) {
                    bestScore = score;
                    bestFlush = flush;
                    best = pick;
                    rot = fr;
                    oc = ocf;
                    turned[q] = fixTurn;
                }
            }
            rots[q] = rot;
            fixes[q] = jointFix(l.pack(), p.path(), outs, at);
            // A turn / mirror chosen for this joint wins over the style's setting (whose run alignments hold for its own turn only).
            if (orient >= 0 && fixes[q] != null && fixes[q].turn() != orient) fixes[q] = null;
            if (fixes[q] != null) best = PieceLayout.orient(fixes[q].turn(), -rot);
            if (orient >= 0) {
                best = PieceLayout.orient(orient, -rot);
                turned[q] = false;
            }
            turns[q] = best;
            // What the meeting runs keep with this piece: whole straights and uncovered cells (other ends taken as free).
            PieceLayout.Grid jg = grid(l.pack(), p.path(), best);
            // A chosen mirror wasn't among the turns searched: it may still be loading.
            if (jg == null) {
                jointLoading = !failed(l.pack(), p.path());
                return null;
            }
            int[] jb = PieceLayout.centred(c, jg.sx(), jg.sz());
            int pieces = 0, left = 0;
            for (int o = 0; o < at.size(); o++) {
                Plan.Line ln = at.get(o);
                PieceSets.Piece st = primary(ln, 0);
                if (st == null) continue;
                int ldir = PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()});
                PieceLayout.Grid sg = grid(ln.pack(), st.path(), sturn(st, ldir, ln.flip()) - rot);
                if (sg == null) continue;
                int off = PieceLayout.fit(c, oc.get(o), jb, jg, sg, st.across(), st.run(), Math.max(3, st.across()), fixes[q] == null ? null : fixes[q].runs()[o]).off();
                int cells = Math.max(Math.abs(ln.x1() - ln.x0()), Math.abs(ln.z1() - ln.z0())) + 1 - off;
                int[] fit = PieceLayout.runFit(cells, runLengths(ln));
                pieces += fit[0];
                left += fit[1];
            }
            fits.add(new int[]{pieces, left});
        }
        int q = PieceLayout.pickJoint(fits.subList(0, primaries), primaries);
        int towerGap = -1;
        for (int k = primaries; k < fits.size(); k++) towerGap = towerGap < 0 ? fits.get(k)[1] : Math.min(towerGap, fits.get(k)[1]);
        jointNotes.put(Plan.cell(c[0], c[1]), new int[]{roles.get(q).ordinal(), fits.get(q)[1], towerGap});
        if (fixes[q] != null) {
            Map<Integer, int[]> byOut = new HashMap<>();
            for (int o = 0; o < outs.size(); o++) if (fixes[q].runs()[o] != null) byOut.put(outs.get(o), fixes[q].runs()[o]);
            jointFixes.put(Plan.cell(c[0], c[1]), byOut);
        }
        int rot = rots[q];
        jointRots.put(Plan.cell(c[0], c[1]), rot);
        PieceLayout.Grid jc = grid(l.pack(), cands.get(q).path(), turns[q]);
        Blueprint jbp = rotated(l.pack(), cands.get(q).path(), PieceLayout.orient(turns[q], rot));
        if (jbp == null || jc == null) {
            jointLoading = !failed(l.pack(), cands.get(q).path());
            return null;
        }
        int[] box = PieceLayout.rotBox(c, PieceLayout.centred(c, jc.sx(), jc.sz()), rot);
        // A road corner turned off its pick also moves so both its runs sit on their lines, flush with its outer edge.
        int[] mv = turned[q] && fixes[q] == null ? roadMove(c, outs, at, l.pack(), cands.get(q).path(), turns[q], rot) : null;
        // Never place a turned corner unmoved: a Build in that frame would freeze it there.
        if (mv == MOVE_LOADING) return null;
        if (mv != null) {
            box = new int[]{box[0] + mv[0], box[1] + mv[1], box[2] + mv[0], box[3] + mv[1]};
            jointOuts.put(Plan.cell(c[0], c[1]), new int[]{outs.get(0), outs.get(1)});
        }
        return place(l.pack(), cands.get(q).path(), PieceLayout.orient(turns[q], rot), box, roles.get(q));
    }

    private static final int[] MOVE_LOADING = new int[0];

    /** @return a road corner's move ({@link PieceLayout#jointMove}) with its runs kept to its outer edge ({@link PieceLayout#outerFit}), or {@link #MOVE_LOADING} while a piece loads */
    private static int[] roadMove(int[] c, List<Integer> outs, List<Plan.Line> at, String pack, String path, int turnC, int rot) {
        PieceLayout.Grid jc = grid(pack, path, turnC);
        if (jc == null) {
            jointLoading = true;
            return MOVE_LOADING;
        }
        int[] jbc = PieceLayout.centred(c, jc.sx(), jc.sz()), o2 = {outs.get(0), outs.get(1)};
        PieceLayout.Fit[] fw = new PieceLayout.Fit[2];
        for (int o = 0; o < 2; o++) {
            Plan.Line ln = at.get(o);
            PieceSets.Piece st = primary(ln, 0);
            PieceLayout.Grid sg = st == null ? null : grid(ln.pack(), st.path(), sturn(st, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip()) - rot);
            if (sg == null) {
                jointLoading = true;
                return MOVE_LOADING;
            }
            int dC = Math.floorMod(o2[o] - rot, 4);
            PieceLayout.Fit fc = PieceLayout.fit(c, dC, jbc, jc, sg, st.across(), st.run(), Math.max(3, st.across()));
            fc = PieceLayoutJoints.outerFit(c, dC, Math.floorMod(o2[1 - o] - rot, 4), jbc, jc, sg, st.across(), st.run(), Math.max(3, st.across()), fc);
            fw[o] = PieceLayout.fitBack(c, dC, fc, st.across(), st.run(), rot);
        }
        return PieceLayoutJoints.jointMove(o2, fw);
    }

    /** @return a moved road corner's run kept to the corner's outer edge ({@link PieceLayout#outerFit}), as its move assumed; else {@code f} */
    private static PieceLayout.Fit roadRun(int[] c, int d, int dC, int rot, int[] jbC, PieceLayout.Grid jgC, PieceLayout.Grid sgC, int width, int run, PieceLayout.Fit f) {
        int[] o = jointOuts.get(Plan.cell(c[0], c[1]));
        if (o == null) return f;
        int other = o[0] == d ? o[1] : o[0];
        return PieceLayoutJoints.outerFit(c, dC, Math.floorMod(other - rot, 4), jbC, jgC, sgC, width, run, Math.max(3, width), f);
    }

    /** @return the quarter turns from a joint configuration's candidate frames to the world ({@link PieceLayout#frameRots}) */
    private static int[] jointFrames(List<Integer> outs, List<Plan.Line> at) {
        int[] o = new int[outs.size()], st = new int[outs.size()];
        String[] sp = new String[outs.size()];
        boolean[] sym = new boolean[outs.size()];
        for (int q = 0; q < o.length; q++) {
            Plan.Line ln = at.get(q);
            PieceSets.Piece p = primary(ln, 0);
            o[q] = outs.get(q);
            sp[q] = p == null ? "" : p.path();
            st[q] = p == null ? 0 : Math.floorMod(sturn(p, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip()), 4);
            sym[q] = p != null && symmetric(ln.pack(), p.path());
        }
        int[] kinds = new int[o.length];
        for (int q = 0; q < o.length; q++) kinds[q] = Math.floorMod(st[q] - o[q], 4);
        return PieceLayout.frameRots(o, kinds, PieceLayoutAlign.jointKey("", o, sp, st, sym).rot());
    }


    /**
     * @return true when the two placed pieces overlap destructively: pasting either after the other would clear or
     * replace a block of the first (see {@link PieceLayout#destructive}); false while either loads
     */
    static boolean clash(String packA, Placed a, String packB, Placed b) {
        int[] x = a.box(), y = b.box();
        if (x[0] > y[2] || y[0] > x[2] || x[1] > y[3] || y[1] > x[3] || a.y0() + a.h() <= b.y0() || b.y0() + b.h() <= a.y0()) return false;
        PieceLayout.Grid ga = grid(packA, a.path(), a.turns()), gb = grid(packB, b.path(), b.turns());
        return ga != null && gb != null && PieceLayoutJoints.destructive(ga, x[0], a.y0(), x[1], gb, y[0], b.y0(), y[1]);
    }

    /**
     * @return true for the designed overlap of a new joint with a built segment's plain end piece (see
     * {@link Plan#builtEndExempt}); {@code la} / {@code lb} are the segments the pieces belong to (null: unknown, never exempt)
     */
    static boolean endExempt(Placed a, Plan.Line la, Placed b, Plan.Line lb) {
        return Plan.builtEndExempt(la, a.joint(), a.box(), a.level(), lb, !b.joint(), b.level(), builtPieces.values())
                || Plan.builtEndExempt(lb, b.joint(), b.box(), b.level(), la, !a.joint(), a.level(), builtPieces.values());
    }

    /** @return {@link #clash}, but true while either piece's blocks are unknown (a run never reaches into what it can't check) */
    private static boolean clashOrUnknown(String packA, Placed a, String packB, Placed b) {
        int[] x = a.box(), y = b.box();
        if (x[0] > y[2] || y[0] > x[2] || x[1] > y[3] || y[1] > x[3] || a.y0() + a.h() <= b.y0() || b.y0() + b.h() <= a.y0()) return false;
        return grid(packA, a.path(), a.turns()) == null || grid(packB, b.path(), b.turns()) == null || clash(packA, a, packB, b);
    }

    private static boolean overlaps(int[] x, int[] y) {
        return x[0] <= y[2] && y[0] <= x[2] && x[1] <= y[3] && y[1] <= x[3];
    }

    /** @return the pack of the joint piece at cell c: that of the first line ending there (the one laying it out), else {@code dflt} */
    private static String jointPack(List<Plan.Line> lines, int[] c, String dflt) {
        for (Plan.Line l : lines) for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1]) return l.pack();
        return dflt;
    }

    /** @return the joint's setting from the player's or the built-in overrides for these lines meeting it, or null */
    static PieceLayoutAlign.JointFix jointFix(String pack, String jointPath, List<Integer> outs, List<Plan.Line> at) {
        int[] o = new int[outs.size()], st = new int[outs.size()];
        String[] sp = new String[outs.size()];
        boolean[] sym = new boolean[outs.size()];
        for (int q = 0; q < o.length; q++) {
            Plan.Line ln = at.get(q);
            PieceSets.Piece p = primary(ln, 0);
            if (p == null) return null;
            o[q] = outs.get(q);
            sp[q] = p.path();
            st[q] = Math.floorMod(sturn(p, PieceLayout.dir(new int[]{ln.x0(), ln.z0()}, new int[]{ln.x1(), ln.z1()}), ln.flip()), 4);
            sym[q] = symmetric(ln.pack(), p.path());
        }
        return PieceLayoutAlign.jointFix(jointLookup(pack), playerAligned(pack), jointPath, o, sp, st, sym);
    }

    /** @return whether the player has an alignment saved or drafted under a key of the pack */
    static java.util.function.Predicate<String> playerAligned(String pack) {
        return k -> overrides(pack).containsKey(k) || drafts.getOrDefault(pack, Map.of()).containsKey(k);
    }

    /** @return true when the piece is the same turned 180° (false while it loads) */
    static boolean symmetric(String pack, String path) {
        PieceLayout.Grid a = grid(pack, path, 0), b = grid(pack, path, 2);
        return a != null && b != null && a.sx() == b.sx() && java.util.Arrays.equals(a.ids(), b.ids());
    }

    /** @return a pack's joint configuration overrides: the player's, else the built-in ones */
    static java.util.function.Function<String, String> jointLookup(String pack) {
        return k -> PieceSets.alignLookup(Map.of(), overrides(pack), PieceSets.builtIn(pack), k);
    }

    /** @return the quarter turns of a straight or gate running along {@code dir} (+2 when the segment is flipped) */
    static int sturn(PieceSets.Piece p, int dir, boolean flip) {
        return PieceLayout.straightTurns(p.nativeDir(), dir, flip);
    }

    /** @return the piece with its anchor on the ground at the box's centre (stepped per piece), or null while it loads */
    private static Placed place(String pack, String path, int turns, int[] box, PieceSets.Role role) {
        return placeAt(pack, path, turns, box, role, ground((box[0] + box[2]) / 2, (box[1] + box[3]) / 2));
    }

    /** @return the piece standing on ground level {@code level} (the first layer above the ground), or null while it loads */
    private static Placed placeAt(String pack, String path, int turns, int[] box, PieceSets.Role role, int level) {
        Blueprint bp = rotated(pack, path, turns);
        if (bp == null) return null;
        BlockPos o = bp.getPrimaryBlockOffset();
        PieceLayout.Grid gr = grid(pack, path, turns);
        if (gr == null) return null;
        int y = level - 1 + (o.getY() - gr.ground()) - 1;
        int[] g = under(box);
        return new Placed(path, turns, new BlockPos(box[0] + o.getX(), y, box[1] + o.getZ()), box, role, blocks(pack, path), y - o.getY(), bp.getSizeY(), level, g[0]);
    }

    /** The help scenes' plate instead of the world's ground while they lay out (null: the world). */
    static java.util.function.IntBinaryOperator groundOverride;

    private static int ground(int x, int z) {
        if (groundOverride != null) return groundOverride.applyAsInt(x, z);
        Integer g = Planner.groundAt(x, z);
        return g == null ? 64 : g;
    }

    /** @return {lowest, highest} ground level under a footprint (corners and centre) */
    private static int[] under(int[] b) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int[] p : new int[][]{{b[0], b[1]}, {b[2], b[1]}, {b[0], b[3]}, {b[2], b[3]}, {(b[0] + b[2]) / 2, (b[1] + b[3]) / 2}}) {
            int g = ground(p[0], p[1]);
            lo = Math.min(lo, g);
            hi = Math.max(hi, g);
        }
        return new int[]{lo, hi};
    }

    private static Placed relevel(String pack, Placed p, int level) {
        if (p.level() == level) return p;
        Placed q = placeAt(pack, p.path(), p.turns(), p.box(), p.role(), level);
        return q == null ? p : q;
    }

    /** @return a box's position along a run direction (for ordering pieces from the run's start) */
    private static int along(int[] box, int dir) {
        return switch (dir) {
            case 0 -> box[0];
            case 2 -> -box[2];
            case 1 -> box[1];
            default -> -box[3];
        };
    }

    private static long key(int x, int z) {
        return (long) x << 32 ^ (z & 0xFFFFFFFFL);
    }
}
