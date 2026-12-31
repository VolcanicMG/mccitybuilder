package com.volcanicmg.mccitybuilder.server;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.blocks.ModBlocks;
import com.minecolonies.api.blocks.AbstractBlockHut;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.volcanicmg.mccitybuilder.planner.PasteRules;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import static com.volcanicmg.mccitybuilder.server.InstantBuild.*;
import static com.volcanicmg.mccitybuilder.server.InstantBuildBatch.*;
import static com.volcanicmg.mccitybuilder.server.InstantBuildPaste.*;

/**
 * Taking blocks down: footprint safety checks, deleting or restoring a decoration's blocks, refilling the ground around them.
 */
final class InstantBuildClear {
    private InstantBuildClear() {
    }

    /**
     * @return true when a footprint reaches into a colony building (its corners), a hut block or storage with
     * contents: nothing City Builder removes may touch those
     */
    static boolean touchesOthers(ServerLevel level, IColony colony, BlockPos origin, BlockPos far) {
        int[] box = {origin.getX(), origin.getY(), origin.getZ(), far.getX(), far.getY(), far.getZ()};
        for (IBuilding b : colony.getServerBuildingManager().getBuildings().values()) {
            var c = b.getCorners();
            if (c == null) continue;
            BlockPos a = c.getA(), z = c.getB();
            if (PasteRules.overlap(box, new int[]{Math.min(a.getX(), z.getX()), Math.min(a.getY(), z.getY()), Math.min(a.getZ(), z.getZ()),
                    Math.max(a.getX(), z.getX()), Math.max(a.getY(), z.getY()), Math.max(a.getZ(), z.getZ())})) return true;
        }
        return holdsHutOrStorage(level, origin, far);
    }

    /** @return true when the box holds a hut block or storage with items in it */
    static boolean holdsHutOrStorage(ServerLevel level, BlockPos origin, BlockPos far) {
        for (BlockPos w : BlockPos.betweenClosed(origin, far)) {
            BlockState st = level.getBlockState(w);
            if (st.getBlock() instanceof AbstractBlockHut<?>) return true;
            IItemHandler h = handlerAt(level, w);
            if (h != null) for (int i = 0; i < h.getSlots(); i++) if (!h.getStackInSlot(i).isEmpty()) return true;
        }
        return false;
    }

    /** @return true when a MineColonies decoration controller at {@code at} names this pack, blueprint and rotation */
    static boolean liveController(ServerLevel level, BlockPos at, String pack, String path, int rot) {
        return level.getBlockEntity(at) instanceof com.minecolonies.core.tileentities.TileEntityDecorationController c && pack.equals(c.getPackName())
                && c.getBlueprintPath() != null && PasteRules.cleanPath(path).equals(PasteRules.cleanPath(c.getBlueprintPath()))
                && c.getRotationMirror() != null && c.getRotationMirror().ordinal() == rot;
    }

    /** @return true when at least half the blueprint's solid positions hold its block (the decoration stands there) */
    static boolean mostlyThere(ServerLevel level, Blueprint bp, BlockPos origin) {
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette();
        int solid = 0, same = 0;
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockState want = palette[st[y][z][x]];
                    if (want.isAir() || isPlaceholder(want)) continue;
                    solid++;
                    if (level.getBlockState(origin.offset(x, y, z)).equals(want)) same++;
                }
        return solid == 0 || same * 2 >= solid;
    }

    /**
     * Puts a stack in the player's inventory and the rest on the ground at them. Not {@code Inventory.add}: for a
     * creative player that voids what doesn't fit.
     *
     * @return true when some of it was dropped
     */
    static boolean give(ServerPlayer p, ItemStack st) {
        boolean fits = p.getInventory().getSlotWithRemainingSpace(st) >= 0 || p.getInventory().getFreeSlot() >= 0;
        p.getInventory().placeItemBackInInventory(st);
        return !fits;
    }

    /** @return the block's item handler (any side), or null */
    static IItemHandler handlerAt(ServerLevel level, BlockPos pos) {
        BlockState st = level.getBlockState(pos);
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return null;
        IItemHandler h = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, st, be, null);
        for (Direction d : Direction.values()) if (h == null) h = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, st, be, d);
        return h;
    }

    /**
     * Removes the blocks of a decoration (or a retired building) that still match its blueprint: only those, never
     * storage with contents, huts or entity supports; one break event per block, all or nothing. An empty container
     * matching the blueprint goes too (a moved building's chests were just emptied).
     *
     * @param report true to tell the player (a plain delete; a refusal then answers the request); @return blocks
     *               removed, -1 when a claim refused (after a move, only the clean-up is lost)
     */
    private static int delete(ServerPlayer p, Request r, ServerLevel level, Blueprint bp, BlockPos origin, BlockPos far, boolean report) {
        return delete(p, r, level, bp, origin, far, report, w -> false, w -> false);
    }

    /**
     * {@link #delete}, never touching the cells {@code keep} names (neither removing nor filling them), and leaving the
     * exposed dirt {@code keepTop} names as it is
     */
    private static int delete(ServerPlayer p, Request r, ServerLevel level, Blueprint bp, BlockPos origin, BlockPos far, boolean report,
                              java.util.function.Predicate<BlockPos> keep, java.util.function.Predicate<BlockPos> keepTop) {
        java.util.Set<BlockPos> entityKept = entityProtected(level, origin, far);
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette();
        List<BlockPos> gone = new ArrayList<>();
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockPos world = origin.offset(x, y, z);
                    BlockState have = level.getBlockState(world), want = palette[st[y][z][x]];
                    if (have.isAir() || isPlaceholder(want) || keep.test(world)) continue;
                    IItemHandler h = handlerAt(level, world);
                    boolean empty = true;
                    if (h != null) for (int i = 0; i < h.getSlots() && empty; i++) empty = h.getStackInSlot(i).isEmpty();
                    // Same block, any state: walls, bars and vines change shape with their neighbours.
                    if (!PasteRules.remove(have.getBlock() == want.getBlock(), isProtected(level, world, have), empty, have.getBlock() instanceof AbstractBlockHut<?>, entityKept.contains(world))) continue;
                    if (NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, world, have, p)).isCanceled()) {
                        if (report) reject(p, r, "a claim or protection refused breaking " + world.toShortString());
                        else reject(p, "a claim or protection refused breaking " + world.toShortString() + " after a move");
                        return -1;
                    }
                    gone.add(world);
                }
        // Top down, so nothing falls or pops before its support goes; up to the terrain around it comes back as ground.
        gone.sort((a, b) -> b.getY() - a.getY());
        int top = groundAround(level, origin, far);
        // Liquids first, without neighbour updates: the decoration's own water can't spill out while its walls go.
        for (BlockPos w : gone)
            if (!level.getFluidState(w).isEmpty()) level.setBlock(w, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
        // No drops and no shape updates mid-way (a door's or bed's other half would pop off as an item); neighbours after.
        BlockState surface = surfaceAround(level, origin, far, top);
        java.util.Set<BlockPos> filled = new java.util.HashSet<>();
        for (BlockPos w : gone) {
            BlockState g = ground(w.getY(), top, surface);
            level.setBlock(w, g, 2 | 16 | 32);
            if (!g.isAir()) filled.add(w);
        }
        settle(level, gone);
        // The blueprint's own hollows under the ground around it (a basin, a cellar) fill too; never a cell with an
        // entity in it, and only where placing is allowed (one place event per chunk, as the paste does).
        java.util.Set<BlockPos> occupied = new java.util.HashSet<>(entityKept);
        for (Entity e : level.getEntities((Entity) null, new net.minecraft.world.phys.AABB(origin.getX(), origin.getY(), origin.getZ(), far.getX() + 1, far.getY() + 1, far.getZ() + 1), e -> true))
            BlockPos.betweenClosedStream(e.getBoundingBox().deflate(0.01)).forEach(b -> occupied.add(b.immutable()));
        java.util.Map<Long, Boolean> placeOk = new HashMap<>();
        for (int y = 0; y < bp.getSizeY() && origin.getY() + y <= top; y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockPos w = origin.offset(x, y, z);
                    if (!palette[st[y][z][x]].isAir() || !level.getBlockState(w).isAir() || occupied.contains(w) || keep.test(w)) continue;
                    BlockState fill = ground(w.getY(), top, surface);
                    if (!placeOk.computeIfAbsent(net.minecraft.world.level.ChunkPos.asLong(w.getX() >> 4, w.getZ() >> 4), k -> !NeoForge.EVENT_BUS.post(
                            new BlockEvent.EntityPlaceEvent(BlockSnapshot.create(level.dimension(), level, w), level.getBlockState(w.below()), p)).isCanceled())) continue;
                    level.setBlock(w, fill, 3);
                    filled.add(w);
                }
        // Each column's exposed top under the footprint: dirt there (a refill, or grass the placement smothered) takes
        // the surface block around it; never under water or another block, never a kept cell.
        for (int x = origin.getX(); x <= far.getX(); x++)
                for (int z = origin.getZ(); z <= far.getZ(); z++)
                    // Down to the column's top, under the box too (ground lower than the floor, smothered under it).
                    for (int y = far.getY(); y >= origin.getY() - 16; y--) {
                        BlockPos w = new BlockPos(x, y, z);
                        BlockState have = level.getBlockState(w);
                        // Grass, flowers, snow and the placement's own water still running off don't make a column's top.
                        if (have.isAir() || have.canBeReplaced() && !have.getFluidState().isSource()) continue;
                        BlockPos up = w.above();
                        // Claims are asked per chunk like the fill; sand never goes over air (it would fall).
                        if (have.is(net.minecraft.world.level.block.Blocks.DIRT) && !keepTop.test(w) && !level.getFluidState(up).isSource()
                                && !(surface.getBlock() instanceof net.minecraft.world.level.block.FallingBlock && level.getBlockState(w.below()).isAir())
                                && placeOk.computeIfAbsent(net.minecraft.world.level.ChunkPos.asLong(x >> 4, z >> 4), k -> !NeoForge.EVENT_BUS.post(
                                        new BlockEvent.EntityPlaceEvent(BlockSnapshot.create(level.dimension(), level, w), level.getBlockState(w.below()), p)).isCanceled()))
                            level.setBlock(w, surface, 3);
                        break;
                    }
        if (report) {
            done(p);
            p.displayClientMessage(Component.translatable("mccitybuilder.deleted", gone.size()), false);
        }
        return gone.size();
    }

    /**
     * Takes a placement down: back to what stood there before it was pasted when a snapshot exists
     * ({@link #restore}), else {@link #delete}.
     *
     * @param snapKey the placement's snapshot key; @param recordKey its record (other records' footprints are kept)
     * @param retired a retired building's position (its old corners don't count as standing), or null
     */
    static int restoreOrDelete(ServerPlayer p, Request r, ServerLevel level, IColony colony, Blueprint bp, BlockPos origin, BlockPos far, String snapKey,
                                       String recordKey, BlockPos retired, boolean report) {
        return restoreOrDelete(p, r, level, colony, bp, origin, far, snapKey, recordKey, retired, report, null);
    }

    /**
     * @param keepBoxes the new pieces replacing this one ({x0, y0, z0, x1, y1, z1}), or null: every cell in their
     *                  columns up to their top is left as it stands (no void under a joint a block above the old deck)
     */
    static int restoreOrDelete(ServerPlayer p, Request r, ServerLevel level, IColony colony, Blueprint bp, BlockPos origin, BlockPos far, String snapKey,
                                       String recordKey, BlockPos retired, boolean report, List<int[]> keepBoxes) {
        java.util.function.Predicate<BlockPos> under = w -> {
            if (keepBoxes != null)
                for (int[] b : keepBoxes)
                    if (w.getX() >= b[0] && w.getX() <= b[3] && w.getZ() >= b[2] && w.getZ() <= b[5] && w.getY() <= b[4]) return true;
            return false;
        };
        Snapshots.Snap snap = Snapshots.load(level, snapKey);
        boolean known = snap != null && snap.origin().equals(origin) && snap.sx() == bp.getSizeX() && snap.sy() == bp.getSizeY() && snap.sz() == bp.getSizeZ();
        // What still stands over it: the cells newer placements changed (their snapshots say which; a newer record
        // without one, by its box) and the colony's buildings. An older placement under it comes back from this
        // snapshot, which holds its blocks. Newer placements take over what stood before this one.
        // Without its own snapshot (a builder's piece) its age isn't known: the snapshots that hold its blocks were taken after it.
        int[] mine = {origin.getX(), origin.getY(), origin.getZ(), far.getX(), far.getY(), far.getZ()};
        List<int[]> live = new ArrayList<>();
        List<String> newer = new ArrayList<>();
        List<Snapshots.Snap> newerSnaps = new ArrayList<>();
        for (var en : BuiltRecords.of(level).otherBoxes(recordKey).entrySet()) {
            if (!PasteRules.overlap(mine, en.getValue())) continue;
            String yk = Snapshots.recordSnapKey(level, en.getKey());
            Snapshots.Snap y = Snapshots.load(level, yk);
            if (y != null && known && y.time() < snap.time()) continue;
            if (y == null && known) live.add(en.getValue());
            if (y == null || !known && !holds(y, bp, origin)) continue;
            newer.add(yk);
            newerSnaps.add(y);
        }
        if (known && colony != null)
            for (IBuilding b : colony.getServerBuildingManager().getBuildings().values()) {
                var c = b.getCorners();
                if (c == null || b.getPosition().equals(retired)) continue;
                BlockPos a = c.getA(), z = c.getB();
                live.add(new int[]{Math.min(a.getX(), z.getX()), Math.min(a.getY(), z.getY()), Math.min(a.getZ(), z.getZ()),
                        Math.max(a.getX(), z.getX()), Math.max(a.getY(), z.getY()), Math.max(a.getZ(), z.getZ())});
            }
        java.util.function.Predicate<BlockPos> covered = w -> {
            if (PasteRules.inAny(live, w.getX(), w.getY(), w.getZ()) || under.test(w)) return true;
            for (Snapshots.Snap y : newerSnaps) {
                int i = y.at(w);
                if (i >= 0 && y.cells()[i] >= 0) return true;
            }
            return false;
        };
        if (!known) {
            // The newer ones' "before" in those cells is this piece's block: the ground it would have left instead.
            int top = groundAround(level, origin, far);
            Snapshots.Snap refill = newer.isEmpty() ? null : refill(bp, origin, top, surfaceAround(level, origin, far, top), newerSnaps);
            int m = delete(p, r, level, bp, origin, far, report, covered, covered);
            if (m >= 0 && refill != null) Snapshots.handOver(level, refill, newer);
            return m;
        }
        int n = restore(p, r, level, bp, origin, far, snap, covered, report);
        if (n >= 0) {
            Snapshots.handOver(level, snap, newer, under);
            Snapshots.delete(level, snapKey);
        }
        // A retired hut's upgrades built where its first level left the world as it was (the snapshot doesn't hold
        // those cells): what still matches any of its levels goes too, down to the ground around it.
        if (n >= 0 && retired != null) {
            int m = delete(p, r, level, bp, origin, far, report, w -> {
                int i = snap.at(w);
                return i >= 0 && snap.cells()[i] >= 0 || covered.test(w);
            }, w -> {
                // Smothered grass the snapshot held comes back as grass; dirt the snapshot says was dirt stays.
                int i = snap.at(w);
                return covered.test(w) || i >= 0 && snap.cells()[i] >= 0 && snap.palette()[snap.cells()[i]].is(net.minecraft.world.level.block.Blocks.DIRT);
            });
            return m < 0 ? m : n + m;
        }
        return n;
    }

    /**
     * @return whether the snapshot was taken over this blueprint's blocks (its placement is the newer one): most of the
     * cells they share hold its block. Air and soil say nothing (any ground has them); with nothing to tell by, newer
     */
    private static boolean holds(Snapshots.Snap y, Blueprint bp, BlockPos origin) {
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette();
        int same = 0, other = 0;
        for (int dy = 0; dy < bp.getSizeY(); dy++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockState want = palette[st[dy][z][x]];
                    if (want.isAir() || isPlaceholder(want) || want.is(net.minecraft.tags.BlockTags.DIRT)) continue;
                    int i = y.at(origin.offset(x, dy, z));
                    if (i < 0 || y.cells()[i] < 0) continue;
                    if (y.palette()[y.cells()[i]].getBlock() == want.getBlock()) same++;
                    else other++;
                }
        return same >= other;
    }

    /**
     * @return a stand-in "before" for a piece without a snapshot: the refill, in the cells where the oldest newer snapshot
     * (the one {@link Snapshots#handOver} gives it to) holds the piece's block; soil stays soil
     */
    private static Snapshots.Snap refill(Blueprint bp, BlockPos origin, int top, BlockState surface, List<Snapshots.Snap> newer) {
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette(), fill = {net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState(), surface};
        int sx = bp.getSizeX(), sy = bp.getSizeY(), sz = bp.getSizeZ();
        Snapshots.Snap out = new Snapshots.Snap(origin, sx, sy, sz, fill, new int[sx * sy * sz], Map.of(), 0);
        java.util.Arrays.fill(out.cells(), -1);
        for (int dy = 0; dy < sy; dy++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++) {
                    BlockState want = palette[st[dy][z][x]];
                    if (want.isAir() || isPlaceholder(want) || want.is(net.minecraft.tags.BlockTags.DIRT)) continue;
                    BlockPos w = origin.offset(x, dy, z);
                    Snapshots.Snap old = null;
                    for (Snapshots.Snap y : newer) {
                        int i = y.at(w);
                        if (i >= 0 && y.cells()[i] >= 0 && (old == null || y.time() < old.time())) old = y;
                    }
                    if (old != null && old.palette()[old.cells()[old.at(w)]].getBlock() == want.getBlock())
                        out.cells()[out.index(x, dy, z)] = w.getY() < top ? 1 : w.getY() == top ? 2 : 0;
                }
        return out;
    }

    /**
     * Puts each cell the paste may have changed back to its snapshot: never a placeholder cell (never touched), one the
     * paste kept, one inside another live footprint, a hut or an item-holding entity's support. A break event per
     * block it removes and a place event per chunk, all or nothing; liquids drain first; storage that holds items now
     * hands them to the player (or drops them at the player) before its block goes. Never voids items.
     *
     * @return cells changed, -1 when a claim refused
     */
    private static int restore(ServerPlayer p, Request r, ServerLevel level, Blueprint bp, BlockPos origin, BlockPos far, Snapshots.Snap snap,
                               java.util.function.Predicate<BlockPos> covered, boolean report) {
        java.util.Set<BlockPos> entityKept = entityProtected(level, origin, far);
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette();
        List<BlockPos> cells = new ArrayList<>();
        List<Integer> idx = new ArrayList<>();
        java.util.Set<Long> placeChecked = new java.util.HashSet<>();
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockPos w = origin.offset(x, y, z);
                    int i = snap.index(x, y, z);
                    BlockState have = level.getBlockState(w);
                    // Only "leave as is" cells skip (older snapshots still hold them); filled placeholders come back like any cell.
                    if (!PasteRules.restore(palette[st[y][z][x]].getBlock() == ModBlocks.blockSubstitution.get(), snap.cells()[i] < 0, covered.test(w),
                            have.getBlock() instanceof AbstractBlockHut<?> || entityKept.contains(w))) continue;
                    BlockState want = snap.palette()[snap.cells()[i]];
                    // The paste found this block already there: whatever the player made of it since stays.
                    if (want.equals(palette[st[y][z][x]])) continue;
                    if (have.equals(want) && !snap.bes().containsKey(i)) continue;
                    if (!have.isAir() && NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, w, have, p)).isCanceled()
                            || !want.isAir() && placeChecked.add(net.minecraft.world.level.ChunkPos.asLong(w.getX() >> 4, w.getZ() >> 4))
                            && NeoForge.EVENT_BUS.post(new BlockEvent.EntityPlaceEvent(BlockSnapshot.create(level.dimension(), level, w), have, p)).isCanceled()) {
                        if (report) reject(p, r, "a claim or protection refused restoring " + w.toShortString());
                        else reject(p, "a claim or protection refused restoring " + w.toShortString() + " after a move");
                        return -1;
                    }
                    cells.add(w);
                    idx.add(i);
                }
        // Storage holding items now: its contents go to the player first.
        for (BlockPos w : cells) {
            IItemHandler h = handlerAt(level, w);
            if (h == null) continue;
            for (int s = 0; s < h.getSlots(); s++) {
                ItemStack st2 = h.extractItem(s, Integer.MAX_VALUE, false);
                if (!st2.isEmpty()) give(p, st2);
            }
        }
        // Liquids first, without neighbour updates, then every cell bottom up (supports before what stands on them).
        for (BlockPos w : cells)
            if (!level.getFluidState(w).isEmpty()) level.setBlock(w, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
        List<Integer> order = new ArrayList<>();
        for (int k = 0; k < cells.size(); k++) order.add(k);
        order.sort((a, b) -> cells.get(a).getY() - cells.get(b).getY());
        for (int k : order) {
            BlockPos w = cells.get(k);
            int i = idx.get(k);
            // No drops and no shape updates mid-way (a door's or bed's other half would pop off); neighbours after.
            level.setBlock(w, snap.palette()[snap.cells()[i]], 2 | 16 | 32);
            CompoundTag tag = snap.bes().get(i);
            BlockEntity be = tag == null ? null : level.getBlockEntity(w);
            if (be != null) {
                be.loadWithComponents(tag, level.registryAccess());
                be.setChanged();
                level.sendBlockUpdated(w, snap.palette()[snap.cells()[i]], snap.palette()[snap.cells()[i]], 3);
            }
        }
        settle(level, cells);
        if (report) {
            done(p);
            p.displayClientMessage(Component.translatable("mccitybuilder.restored", cells.size()), false);
        }
        return cells.size();
    }

    /**
     * After cells were set without shape updates or drops: each takes the shape its neighbours give it, tells its
     * neighbours its own (fences, panes, walls, stairs, dust reconnect), then the usual neighbour updates.
     */
    private static void settle(ServerLevel level, List<BlockPos> cells) {
        for (BlockPos w : cells) {
            BlockState s = level.getBlockState(w), u = net.minecraft.world.level.block.Block.updateFromNeighbourShapes(s, level, w);
            if (u != s) level.setBlock(w, u, 2 | 32);
            u.updateNeighbourShapes(level, w, 2 | 32);
        }
        for (BlockPos w : cells) level.updateNeighborsAt(w, level.getBlockState(w).getBlock());
    }

    /** @return the refill for height y: dirt under the surrounding ground's top, grass at it, air above */
    private static BlockState ground(int y, int top, BlockState surface) {
        return y < top ? net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState() : y == top ? surface : net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
    }

    /**
     * @return the most common top block of the natural ground just outside the footprint at {@code top} (grass, sand,
     * podzol...), grass when there's none; the block a refill's exposed top takes
     */
    private static BlockState surfaceAround(ServerLevel level, BlockPos origin, BlockPos far, int top) {
        java.util.Map<BlockState, Integer> n = new HashMap<>();
        for (int x = origin.getX() - 1; x <= far.getX() + 1; x++)
            for (int z = origin.getZ() - 1; z <= far.getZ() + 1; z++) {
                if (x >= origin.getX() && x <= far.getX() && z >= origin.getZ() && z <= far.getZ()) continue;
                int h = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                BlockState t = level.getBlockState(new BlockPos(x, h, z));
                // Plain dirt doesn't count: it is mostly grass the placement shaded (and would be the patch itself).
                if (!t.is(net.minecraft.world.level.block.Blocks.DIRT) && (t.is(net.minecraft.tags.BlockTags.DIRT) || t.is(net.minecraft.tags.BlockTags.SAND)
                        || t.is(net.minecraft.world.level.block.Blocks.GRAVEL))) n.merge(t.getBlock().defaultBlockState(), 1, Integer::sum);
            }
        BlockState best = net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState();
        int most = 0;
        for (var en : n.entrySet())
            if (en.getValue() > most) {
                most = en.getValue();
                best = en.getKey();
            }
        return best;
    }

    // Something solid stands over most of the piece's columns.
    private static boolean covered(ServerLevel level, BlockPos origin, BlockPos far) {
        int n = 0, over = 0;
        for (int x = origin.getX(); x <= far.getX(); x++)
            for (int z = origin.getZ(); z <= far.getZ(); z++) {
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                n++;
                if (level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1 > far.getY()) over++;
            }
        return over * 2 > n;
    }

    /**
     * @return the top block y of the natural ground just outside the footprint (its most common height), or
     * Integer.MIN_VALUE (no refill) when the ring touches water or has no natural ground; buildings beside it don't count
     */
    private static int groundAround(ServerLevel level, BlockPos origin, BlockPos far) {
        List<int[]> ring = new ArrayList<>();
        for (int x = origin.getX() - 1; x <= far.getX() + 1; x++) {
            ring.add(new int[]{x, origin.getZ() - 1});
            ring.add(new int[]{x, far.getZ() + 1});
        }
        for (int z = origin.getZ(); z <= far.getZ(); z++) {
            ring.add(new int[]{origin.getX() - 1, z});
            ring.add(new int[]{far.getX() + 1, z});
        }
        List<Integer> hs = new ArrayList<>();
        for (int[] c : ring) {
            // Never load a chunk for this.
            if (!level.hasChunk(c[0] >> 4, c[1] >> 4)) continue;
            BlockPos surface = new BlockPos(c[0], level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, c[0], c[1]) - 1, c[1]);
            // By water the old site stays open so the water flows back.
            if (!level.getFluidState(surface).isEmpty()) return Integer.MIN_VALUE;
            BlockPos top = new BlockPos(c[0], level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c[0], c[1]) - 1, c[1]);
            BlockState t = level.getBlockState(top);
            if (t.is(net.minecraft.world.level.block.Blocks.SNOW)) t = level.getBlockState(top = top.below());
            // Terracotta stays out: it's a common roof and wall block.
            if (t.is(net.minecraft.tags.BlockTags.DIRT) || t.is(net.minecraft.tags.BlockTags.SAND) || t.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)
                    || t.is(net.minecraft.world.level.block.Blocks.GRAVEL) || t.is(net.minecraft.world.level.block.Blocks.DIRT_PATH))
                hs.add(top.getY());
        }
        int top = PasteRules.mode(hs);
        // The land goes on over the piece: it stood in a cave or a tunnel, which stays open.
        return top > far.getY() + 1 && covered(level, origin, far) ? Integer.MIN_VALUE : top;
    }
}
