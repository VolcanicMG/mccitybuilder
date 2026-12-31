package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import net.minecraft.core.BlockPos;
import static com.volcanicmg.mccitybuilder.client.PieceCatalog.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogSetup.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogGrids.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogFill.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogClimb.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPick.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogJoints.*;

/**
 * Placing a piece on the ground (anchor, level, footprint) and testing placed pieces against each other.
 */
final class PieceCatalogPlace {
    private PieceCatalogPlace() {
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
     * {@link PlanBuilt#builtEndExempt}); {@code la} / {@code lb} are the segments the pieces belong to (null: unknown, never exempt)
     */
    static boolean endExempt(Placed a, Plan.Line la, Placed b, Plan.Line lb) {
        return PlanBuilt.builtEndExempt(la, a.joint(), a.box(), a.level(), lb, !b.joint(), b.level(), builtPieces.values())
                || PlanBuilt.builtEndExempt(lb, b.joint(), b.box(), b.level(), la, !a.joint(), a.level(), builtPieces.values());
    }

    /** @return {@link #clash}, but true while either piece's blocks are unknown (a run never reaches into what it can't check) */
    static boolean clashOrUnknown(String packA, Placed a, String packB, Placed b) {
        int[] x = a.box(), y = b.box();
        if (x[0] > y[2] || y[0] > x[2] || x[1] > y[3] || y[1] > x[3] || a.y0() + a.h() <= b.y0() || b.y0() + b.h() <= a.y0()) return false;
        return grid(packA, a.path(), a.turns()) == null || grid(packB, b.path(), b.turns()) == null || clash(packA, a, packB, b);
    }

    static boolean overlaps(int[] x, int[] y) {
        return x[0] <= y[2] && y[0] <= x[2] && x[1] <= y[3] && y[1] <= x[3];
    }

    /** @return the piece with its anchor on the ground at the box's centre (stepped per piece), or null while it loads */
    static Placed place(String pack, String path, int turns, int[] box, PieceSets.Role role) {
        return placeAt(pack, path, turns, box, role, ground((box[0] + box[2]) / 2, (box[1] + box[3]) / 2));
    }

    /** @return the piece standing on ground level {@code level} (the first layer above the ground), or null while it loads */
    static Placed placeAt(String pack, String path, int turns, int[] box, PieceSets.Role role, int level) {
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

    /** The segment being laid out: below the surface its pieces stand on its own floor ({@link LineFloor}). */
    static Plan.Line along;

    private static int ground(int x, int z) {
        if (groundOverride != null) return groundOverride.applyAsInt(x, z);
        if (along != null && along.near() != Plan.NO_BASE) return LineFloor.at(along, x, z);
        Integer g = Planner.groundAt(x, z);
        return g == null ? 64 : g;
    }

    /** How far below a column's top its natural ground is looked for. */
    private static final int TERRAIN_DEPTH = 32;

    /**
     * @return the level of the natural ground in a column: walls, roofs, bridges and tree trunks on it don't count (a road
     * isn't lifted over them); far below everything when there is none or the column isn't loaded
     */
    private static int terrain(int x, int z) {
        if (groundOverride != null) return groundOverride.applyAsInt(x, z);
        Integer g = along != null && along.near() != Plan.NO_BASE ? Integer.valueOf(LineFloor.at(along, x, z)) : Planner.groundAt(x, z);
        var level = net.minecraft.client.Minecraft.getInstance().level;
        if (g == null || level == null) return -PieceLayoutHeights.ANY;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int y = g - 1; y >= Math.max(level.getMinBuildHeight(), g - TERRAIN_DEPTH); y--) {
            var s = level.getBlockState(p.set(x, y, z));
            // Water itself, never a waterlogged fence or slab.
            if (!s.getFluidState().isEmpty() && !s.blocksMotion() || s.is(net.minecraft.tags.BlockTags.ICE) || s.is(net.neoforged.neoforge.common.Tags.Blocks.ORES)
                    || s.is(net.minecraft.world.level.block.Blocks.DIRT_PATH) || s.is(net.minecraft.world.level.block.Blocks.FARMLAND)
                    || s.is(net.minecraft.world.level.block.Blocks.CLAY) || s.is(net.minecraft.tags.BlockTags.OVERWORLD_CARVER_REPLACEABLES)
                    || s.is(net.minecraft.tags.BlockTags.NETHER_CARVER_REPLACEABLES) || s.is(net.minecraft.world.level.block.Blocks.END_STONE)) return y + 1;
        }
        return -PieceLayoutHeights.ANY;
    }

    /** @return {lowest, highest} ground level under a footprint (corners and centre) */
    static int[] under(int[] b) {
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int[] p : new int[][]{{b[0], b[1]}, {b[2], b[1]}, {b[0], b[3]}, {b[2], b[3]}, {(b[0] + b[2]) / 2, (b[1] + b[3]) / 2}}) {
            int g = ground(p[0], p[1]);
            lo = Math.min(lo, g);
            hi = Math.max(hi, g);
        }
        return new int[]{lo, hi};
    }

    /** @return the land a road piece has to clear ({@link PieceLayoutHeights#land}); {@code dir} its run's direction, -1 a joint (both ways) */
    static int land(int[] b, int dir) {
        int x = dir % 2 == 0 || dir < 0 ? PieceLayoutHeights.land(PieceCatalogPlace::terrain, b, true) : Integer.MIN_VALUE;
        return dir % 2 == 0 ? x : Math.max(x, PieceLayoutHeights.land(PieceCatalogPlace::terrain, b, false));
    }

    static Placed relevel(String pack, Placed p, int level) {
        if (p.level() == level) return p;
        Placed q = placeAt(pack, p.path(), p.turns(), p.box(), p.role(), level);
        // The land under it stays as measured (its segment may not be the one being laid out any more).
        return q == null ? p : new Placed(q.path(), q.turns(), q.anchor(), q.box(), q.role(), q.blocks(), q.y0(), q.h(), q.level(), p.low());
    }

    /** @return a box's position along a run direction (for ordering pieces from the run's start) */
    static int along(int[] box, int dir) {
        return switch (dir) {
            case 0 -> box[0];
            case 2 -> -box[2];
            case 1 -> box[1];
            default -> -box[3];
        };
    }

    static long key(int x, int z) {
        return (long) x << 32 ^ (z & 0xFFFFFFFFL);
    }
}
