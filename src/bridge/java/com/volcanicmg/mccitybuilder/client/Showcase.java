package com.volcanicmg.mccitybuilder.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Dev-only world dressing for the CurseForge showcase (runBridge only): terrain grading and random plant scatter on the flat pad. */
final class Showcase {
    private static final int X0 = -90, Z0 = -90, X1 = 59, Z1 = 59, TOP = 69;
    private static final Block[] FLOWERS = {Blocks.POPPY, Blocks.DANDELION, Blocks.CORNFLOWER, Blocks.OXEYE_DAISY, Blocks.AZURE_BLUET, Blocks.ALLIUM};

    private Showcase() {
    }

    private static ServerLevel level() {
        return Minecraft.getInstance().getSingleplayerServer().overworld();
    }

    private static int hash(long x, long z, long seed) {
        long h = x * 73856093L ^ z * 19349663L ^ seed * 83492791L;
        h ^= h >>> 13;
        h *= 0x5bd1e995L;
        h ^= h >>> 15;
        return (int) (h & 0x7fffffff);
    }

    /** @return true when the block is a plant that grows on grass (not a tree part or a building block) */
    private static boolean plant(BlockState s) {
        Block b = s.getBlock();
        for (Block f : FLOWERS) if (b == f) return true;
        return b == Blocks.SHORT_GRASS || b == Blocks.TALL_GRASS || b == Blocks.FERN || b == Blocks.PINK_TULIP || b == Blocks.RED_TULIP;
    }

    static String blend(int r) {
        ServerLevel lv = level();
        int n = 0;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = X0 - r; x <= X1 + r; x++)
            for (int z = Z0 - r; z <= Z1 + r; z++) {
                int dx = Math.max(Math.max(X0 - x, x - X1), 0), dz = Math.max(Math.max(Z0 - z, z - Z1), 0);
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d <= 0 || d > r) continue;
                // The natural top: the highest ground-like block (leaves, logs and plants skipped).
                int y = lv.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
                while (y > 40) {
                    BlockState s = lv.getBlockState(p.set(x, y, z));
                    if (s.isAir() || s.is(net.minecraft.tags.BlockTags.LEAVES) || s.is(net.minecraft.tags.BlockTags.LOGS) || plant(s) || s.canBeReplaced() && !s.is(Blocks.WATER)) y--;
                    else break;
                }
                BlockState top = lv.getBlockState(p.set(x, y, z));
                if (top.is(Blocks.WATER) || y < 50) continue;
                double t = d / r, s = t * t * (3 - 2 * t);
                int target = (int) Math.round(TOP + (y - TOP) * s);
                if (target == y) continue;
                int hi = Math.max(target, y);
                for (int yy = target + 1; yy <= hi + 24; yy++) {
                    BlockState b = lv.getBlockState(p.set(x, yy, z));
                    if (b.isAir()) continue;
                    if (yy <= y || plant(b) || b.canBeReplaced()) lv.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                }
                for (int yy = Math.min(target, y); yy < target; yy++) lv.setBlock(p.set(x, yy, z), Blocks.DIRT.defaultBlockState(), 2);
                lv.setBlock(p.set(x, target, z), (target <= 63 ? Blocks.SAND : Blocks.GRASS_BLOCK).defaultBlockState(), 2);
                n++;
            }
        return "graded " + n;
    }

    private static int surface(ServerLevel lv, BlockPos.MutableBlockPos p, int x, int z) {
        int y = lv.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE_WG, x, z) - 1;
        while (y > 40) {
            BlockState s = lv.getBlockState(p.set(x, y, z));
            if (s.isAir() || s.is(net.minecraft.tags.BlockTags.LEAVES) || s.is(net.minecraft.tags.BlockTags.LOGS) || plant(s) || s.canBeReplaced() && !s.is(Blocks.WATER)) y--;
            else break;
        }
        return lv.getBlockState(p.set(x, y, z)).is(Blocks.WATER) || y < 50 ? -1 : y;
    }

    private static double noise(double x, double z, long seed) {
        int x0 = (int) Math.floor(x), z0 = (int) Math.floor(z);
        double fx = x - x0, fz = z - z0, a = hash(x0, z0, seed) % 2001 / 1000.0 - 1, b = hash(x0 + 1, z0, seed) % 2001 / 1000.0 - 1,
                c = hash(x0, z0 + 1, seed) % 2001 / 1000.0 - 1, d = hash(x0 + 1, z0 + 1, seed) % 2001 / 1000.0 - 1;
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        return (a * (1 - fx) + b * fx) * (1 - fz) + (c * (1 - fx) + d * fx) * fz;
    }

    /** Second grading pass: each border column takes the 7x7 average of the heights around it plus slow noise, so contours wander instead of ringing the pad. */
    static String smooth(int r, long seed) {
        ServerLevel lv = level();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int x0 = X0 - r - 4, z0 = Z0 - r - 4, w = X1 - X0 + 2 * r + 9, h = Z1 - Z0 + 2 * r + 9;
        int[][] H = new int[w][h];
        for (int i = 0; i < w; i++)
            for (int k = 0; k < h; k++) {
                int x = x0 + i, z = z0 + k;
                boolean in = x >= X0 && x <= X1 && z >= Z0 && z <= Z1;
                H[i][k] = in ? TOP : surface(lv, p, x, z);
            }
        int n = 0;
        for (int i = 4; i < w - 4; i++)
            for (int k = 4; k < h - 4; k++) {
                int x = x0 + i, z = z0 + k;
                int dx = Math.max(Math.max(X0 - x, x - X1), 0), dz = Math.max(Math.max(Z0 - z, z - Z1), 0);
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d <= 0 || d > r) continue;
                if (H[i][k] < 0) {
                    // Water: a shore sloping from the pad down to the sea, noisy, so no cliff stands over the water.
                    int tw = (int) Math.round(TOP - d * 0.65 + noise(x / 5.0, z / 5.0, seed + 9) * 1.2);
                    if (tw < 63) continue;
                    int fl = lv.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
                    for (int yy = fl + 1; yy < tw; yy++) lv.setBlock(p.set(x, yy, z), Blocks.DIRT.defaultBlockState(), 2);
                    lv.setBlock(p.set(x, tw, z), (tw <= 64 ? Blocks.SAND : Blocks.GRASS_BLOCK).defaultBlockState(), 2);
                    n++;
                    continue;
                }
                double sum = 0;
                int c = 0;
                for (int a = -3; a <= 3; a++) for (int b = -3; b <= 3; b++) if (H[i + a][k + b] >= 0) { sum += H[i + a][k + b]; c++; }
                double t = Math.min(1, d / r);
                int target = (int) Math.round(sum / c + noise(x / 6.0, z / 6.0, seed) * 1.4 * Math.min(1, d / 3));
                int lim = (int) Math.ceil(1 + d * 1.1);
                target = Math.max(TOP - lim, Math.min(TOP + lim, target));
                int y = H[i][k];
                if (target == y) continue;
                for (int yy = target + 1; yy <= Math.max(target, y) + 24; yy++) {
                    BlockState b = lv.getBlockState(p.set(x, yy, z));
                    if (b.isAir()) continue;
                    if (yy <= y || plant(b) || b.canBeReplaced()) lv.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                }
                for (int yy = Math.min(target, y); yy < target; yy++) lv.setBlock(p.set(x, yy, z), Blocks.DIRT.defaultBlockState(), 2);
                lv.setBlock(p.set(x, target, z), (target <= 63 ? Blocks.SAND : Blocks.GRASS_BLOCK).defaultBlockState(), 2);
                n++;
            }
        return "smoothed " + n;
    }

    static String clearPlants(int x0, int z0, int x1, int z1) {
        ServerLevel lv = level();
        int n = 0;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++)
            for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++)
                for (int y = TOP + 1; y <= TOP + 2; y++)
                    if (plant(lv.getBlockState(p.set(x, y, z)))) {
                        lv.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                        n++;
                    }
        return "cleared " + n;
    }

    /** @return true when the cell is plain open grass at the pad level: grass below, air above. */
    private static boolean open(ServerLevel lv, BlockPos.MutableBlockPos p, int x, int z) {
        return lv.getBlockState(p.set(x, TOP, z)).is(Blocks.GRASS_BLOCK) && lv.getBlockState(p.set(x, TOP + 1, z)).isAir() && lv.getBlockState(p.set(x, TOP + 2, z)).isAir();
    }

    static String scatter(long seed) {
        ServerLevel lv = level();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        int mounds = 0, plants = 0;
        // Mounds: +1 over a rounded 5x5 patch where the 9x9 around is all open grass, on a loose 11-block grid (one in four cells).
        for (int cx = X0 + 3; cx < X1 - 3; cx += 11)
            for (int cz = Z0 + 3; cz < Z1 - 3; cz += 11) {
                int h = hash(cx, cz, seed);
                if (h % 4 != 0) continue;
                int mx = cx + h / 7 % 7 - 3, mz = cz + h / 53 % 7 - 3;
                boolean ok = true;
                for (int x = mx - 4; x <= mx + 4 && ok; x++) for (int z = mz - 4; z <= mz + 4 && ok; z++) ok = open(lv, p, x, z);
                if (!ok) continue;
                for (int x = mx - 2; x <= mx + 2; x++)
                    for (int z = mz - 2; z <= mz + 2; z++) {
                        if (Math.abs(x - mx) == 2 && Math.abs(z - mz) == 2) continue;
                        lv.setBlock(p.set(x, TOP, z), Blocks.DIRT.defaultBlockState(), 2);
                        lv.setBlock(p.set(x, TOP + 1, z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                    }
                mounds++;
            }
        // Plants on every open cell that has some room around it (so beds, hedges and stalls stay as built).
        for (int x = X0 + 2; x <= X1 - 2; x++)
            for (int z = Z0 + 2; z <= Z1 - 2; z++) {
                int y = lv.getBlockState(p.set(x, TOP + 1, z)).is(Blocks.GRASS_BLOCK) ? TOP + 1 : TOP;
                if (!lv.getBlockState(p.set(x, y, z)).is(Blocks.GRASS_BLOCK) || !lv.getBlockState(p.set(x, y + 1, z)).isAir()) continue;
                // Near a path or a built thing: sparse; right against buildings: none.
                int solid = 0, notGrass = 0;
                for (int i = -2; i <= 2; i++)
                    for (int k = -2; k <= 2; k++) {
                        if (!lv.getBlockState(p.set(x + i, TOP, z + k)).is(Blocks.GRASS_BLOCK) && !lv.getBlockState(p.set(x + i, TOP + 1, z + k)).is(Blocks.GRASS_BLOCK)) notGrass++;
                        BlockState a = lv.getBlockState(p.set(x + i, TOP + 1, z + k)), b = lv.getBlockState(p.set(x + i, TOP + 2, z + k));
                        if (!a.isAir() && !plant(a) && !a.is(Blocks.GRASS_BLOCK) || !b.isAir() && !plant(b) && !b.is(Blocks.GRASS_BLOCK)) solid++;
                    }
                if (solid > 0) continue;
                double near = notGrass > 0 ? 0.3 : 1;
                int cluster = hash(Math.floorDiv(x, 4), Math.floorDiv(z, 4), seed + 1), c = cluster % 100;
                int r = hash(x, z, seed + 2) % 1000;
                BlockPos at = new BlockPos(x, y + 1, z);
                BlockState put = null;
                if (c < 22 && r < 140 * near) put = FLOWERS[cluster / 100 % FLOWERS.length].defaultBlockState();
                else if (c < 30 && r < 60 * near) put = FLOWERS[(cluster / 100 + 1 + r % 2) % FLOWERS.length].defaultBlockState();
                else if (r > 960 && near == 1) put = Blocks.FERN.defaultBlockState();
                else if (r > 930) put = Blocks.TALL_GRASS.defaultBlockState();
                else if (r > 880 - (c < 50 ? 120 : 0) * near) put = Blocks.SHORT_GRASS.defaultBlockState();
                if (put == null) continue;
                if (put.is(Blocks.TALL_GRASS)) DoublePlantBlock.placeAt(lv, put, at, 2);
                else lv.setBlock(at, put, 2);
                plants++;
            }
        return "mounds=" + mounds + " plants=" + plants;
    }

    /** Removes cut-off trees in the box (y 70..90): leaves with no log within 4 blocks, and logs standing on air or leaves. Keep the box clear of wall pieces. */
    static String orphans(int x0, int z0, int x1, int z1) {
        ServerLevel lv = level();
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(), q = new BlockPos.MutableBlockPos();
        int n = 0;
        for (int pass = 0; pass < 3; pass++)
            for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++)
                for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++)
                    for (int y = 70; y <= 90; y++) {
                        BlockState s = lv.getBlockState(p.set(x, y, z));
                        if (s.is(net.minecraft.tags.BlockTags.LOGS)) {
                            BlockState b = lv.getBlockState(q.set(x, y - 1, z));
                            if (b.isAir() || b.is(net.minecraft.tags.BlockTags.LEAVES)) {
                                lv.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                                n++;
                            }
                        } else if (s.is(net.minecraft.tags.BlockTags.LEAVES)) {
                            boolean log = false;
                            for (int i = -4; i <= 4 && !log; i++) for (int j = -4; j <= 4 && !log; j++) for (int k = -4; k <= 4 && !log; k++) log = lv.getBlockState(q.set(x + i, y + j, z + k)).is(net.minecraft.tags.BlockTags.LOGS);
                            if (!log) {
                                lv.setBlock(p, Blocks.AIR.defaultBlockState(), 2);
                                n++;
                            }
                        }
                    }
        return "orphans " + n;
    }
}
