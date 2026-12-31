package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.blueprints.v1.BlueprintTagUtils;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import static com.volcanicmg.mccitybuilder.client.PieceCatalog.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogSetup.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogFill.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogClimb.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPick.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogJoints.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPlace.*;

/**
 * A piece's blocks as the layout sees them: profile grids, bodies seen from above, ground anchor offsets and block counts.
 */
final class PieceCatalogGrids {
    private PieceCatalogGrids() {
    }

    // "pack|path|road": a piece's shape (the set-up screen asks for every piece each frame).
    static final Map<String, Integer> shapes = new HashMap<>();

    /** @return the piece's shape ({@link PieceSets#shape}), or null while it loads */
    static Integer shape(String pack, String path, boolean road) {
        String k = pack + "|" + path + "|" + road;
        Integer s = shapes.get(k);
        if (s != null) return s;
        Blueprint bp = rotated(pack, path, 0);
        if (bp == null) return null;
        s = PieceSets.shape(new PieceLayout.Grid(bp.getSizeX(), bp.getSizeY(), bp.getSizeZ(), ids(bp), 0), road);
        shapes.put(k, s);
        return s;
    }

    private static boolean solid(BlockState st) {
        return !st.isAir() && st.getBlock() != com.ldtteam.structurize.blocks.ModBlocks.blockSubstitution.get();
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
        // A height set by the mod's own file corrects a misread ground: what's above that ground all counts.
        PieceLayout.Grid g = new PieceLayout.Grid(bp.getSizeX(), bp.getSizeY(), bp.getSizeZ(), ids, bp.getPrimaryBlockOffset().getY() - gao,
                gao - groundFix(pack, path) - BlueprintTagUtils.getGroundAnchorOffset(tagged, 1), halves(bp));
        grids.put(key, g);
        gridOf.put(g, new Object[]{pack, path, turns});
        return g;
    }

    /** @return a blueprint's blocks as {@link PieceLayout.Grid} ids (air clears the world when pasted; substitution, 0, leaves it) */
    static int[] ids(Blueprint bp) {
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

    /** @return the blocks the mod's own file adds to a piece's ground offset ({@link PieceSets#GROUND}; a crop has its straight's) */
    static int groundFix(String pack, String path) {
        return Integer.parseInt(PieceSets.builtIn(pack).getOrDefault(PieceSets.GROUND + PieceLayoutCrops.cropBase(path), "0"));
    }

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
}
