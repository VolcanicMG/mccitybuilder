package com.volcanicmg.mccitybuilder.server;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.storage.StructurePacks;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.util.MessageUtils;
import com.minecolonies.core.colony.workorders.WorkOrderDecoration;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.QueueOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Builder-mode replacement orders ({@link InstantBuild#DECO_REPLACE_ORDER}): a new T / cross / refill piece ordered over
 * a built road. Each order builds its whole box (its air clears the old piece's blocks there), so in any order the
 * builders take them the road stands; the one way to a hole is an order stopped partway (cancelled from the queue, or
 * dropped by the builder). Every 2 s each watched order is checked ({@link QueueOrder#replaceStep}): still open, wait;
 * gone with the new piece standing, or its box exactly as it was when ordered (cancelled before the builder touched
 * it: its own solid cells as they were, within {@link QueueOrder#untouched}'s tolerance), done; otherwise the same piece is ordered again (same builder pick, the same free
 * materials when it had them) and the colony's managers are told. Kept in the overworld's saved data, so pending
 * replacements survive a restart.
 */
public final class ReplaceOrders {
    private static final int EVERY_TICKS = 40;

    private ReplaceOrders() {
    }

    /** One watched replacement order: the piece as ordered, its box, what stood in the box then, and its re-orders. */
    private static final class Watch {
        final String dim, pack, path, name;
        final int colony, rot;
        final BlockPos pos, origin, far, builder;
        // The world's blocks at the blueprint's solid cells when it was ordered ({@link #solids}).
        final int[] before;
        final UUID owner;
        int order, reorders;
        boolean warned;

        Watch(String dim, int colony, int order, String pack, String path, BlockPos pos, int rot, BlockPos origin, BlockPos far, int[] before, UUID owner,
              BlockPos builder, String name, int reorders) {
            this.dim = dim;
            this.colony = colony;
            this.order = order;
            this.pack = pack;
            this.path = path;
            this.pos = pos;
            this.rot = rot;
            this.origin = origin;
            this.far = far;
            this.before = before;
            this.owner = owner;
            this.builder = builder;
            this.name = name;
            this.reorders = reorders;
        }
    }

    /** Starts watching a replacement order just added to the colony. */
    static void track(ServerLevel level, int colony, int order, String pack, String path, BlockPos pos, int rot, BlockPos origin, BlockPos far, int[] before,
                      UUID owner, BlockPos builder, String name) {
        Store s = Store.of(level.getServer());
        s.watches.add(new Watch(level.dimension().location().toString(), colony, order, pack, path, pos.immutable(), rot, origin.immutable(), far.immutable(),
                before, owner, builder.immutable(), name, 0));
        s.setDirty();
    }

    /**
     * @return the world's block ids at the blueprint's solid cells (not air, not placeholders), in blueprint order: what a
     * builder changes when it starts on the deck. Air cells are left out, so grass, snow, a torch or a neighbour's
     * construction tape there never count as the builder's work.
     */
    static int[] solids(ServerLevel level, Blueprint bp, BlockPos origin) {
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette();
        List<Integer> out = new ArrayList<>();
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockState want = palette[st[y][z][x]];
                    if (!want.isAir() && !InstantBuild.isPlaceholder(want)) out.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getId(level.getBlockState(origin.offset(x, y, z)).getBlock()));
                }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * @return true when at least 90 % of the blueprint's solid blocks stand in the world (by block, not state: fences
     * and walls change their connections once placed); cut short of that, a builder stopped partway
     */
    private static boolean stands(ServerLevel level, Blueprint bp, BlockPos origin) {
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette();
        int solid = 0, same = 0;
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockState want = palette[st[y][z][x]];
                    if (want.isAir() || InstantBuild.isPlaceholder(want)) continue;
                    solid++;
                    if (level.getBlockState(origin.offset(x, y, z)).getBlock() == want.getBlock()) same++;
                }
        // ponytail: by block, 90 %; a family table if MineColonies' substitutions (fluids, flowers) ever make builds miss it.
        return same * 10 >= solid * 9;
    }

    /** Every {@link #EVERY_TICKS} ticks: each watched order still open waits; a gone one is done or ordered again. */
    static void tick(MinecraftServer server) {
        if (server.getTickCount() % EVERY_TICKS != 0) return;
        Store s = Store.of(server);
        if (s.watches.isEmpty()) return;
        for (var it = s.watches.iterator(); it.hasNext(); ) {
            Watch w = it.next();
            // A MineColonies exception must not take the server tick down: logged once, retried next round.
            try {
                ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(w.dim)));
                IColony c = level == null ? null : IColonyManager.getInstance().getColonyByWorld(w.colony, level);
                if (c == null) {
                    it.remove();
                    s.setDirty();
                    continue;
                }
                boolean open = c.getWorkManager().getWorkOrder(w.order) != null;
                if (open) continue;
                // Gone: its box must be loaded to judge it (an unloaded one waits).
                if (!level.isLoaded(w.origin) || !level.isLoaded(w.far)) continue;
                Blueprint bp = StructurePacks.getBlueprint(w.pack, w.path, level.registryAccess());
                if (bp != null) {
                    bp = InstantBuildPaste.copy(bp, level);
                    bp.setRotationMirror(RotationMirror.values()[Math.floorMod(w.rot, RotationMirror.values().length)], level);
                }
                boolean recorded = BuiltRecords.of(level).has(w.colony, w.pack, w.path, w.pos, w.rot);
                QueueOrder.ReplaceStep step = QueueOrder.replaceStep(false, recorded && bp != null, bp != null && stands(level, bp, w.origin),
                        bp != null && QueueOrder.untouched(w.before, solids(level, bp, w.origin)), w.reorders);
                if (step == QueueOrder.ReplaceStep.REORDER && reorder(server, level, c, w, bp)) {
                    s.setDirty();
                    continue;
                }
                if (step != QueueOrder.ReplaceStep.DONE) {
                    CityBuilder.LOGGER.warn("CityBuilder: replacement order {} at {} stopped partway and could not be ordered again", w.name, w.pos.toShortString());
                    MessageUtils.format("mccitybuilder.replace.gave_up", w.name, w.pos.getX(), w.pos.getY(), w.pos.getZ()).sendTo(c).forManagers();
                }
                it.remove();
                s.setDirty();
            } catch (RuntimeException ex) {
                if (!w.warned) CityBuilder.LOGGER.warn("CityBuilder: watching the replacement order at {} failed", w.pos.toShortString(), ex);
                w.warned = true;
            }
        }
    }

    /** Orders the piece again where it was (nothing else may be ordered there meanwhile). @return true when it was */
    private static boolean reorder(MinecraftServer server, ServerLevel level, IColony c, Watch w, Blueprint bp) {
        for (var wo : c.getWorkManager().getWorkOrders().values()) if (wo.getLocation().equals(w.pos)) return false;
        UUID funder = FreeMaterials.fundedBy(server, w.dim, w.colony, w.order);
        var order = WorkOrderDecoration.create(com.minecolonies.api.colony.workorders.WorkOrderType.BUILD, w.pack, w.path, w.name, w.pos,
                RotationMirror.values()[Math.floorMod(w.rot, RotationMirror.values().length)], 0);
        order.setBlueprint(bp, level);
        if (InstantBuildBatch.builderOf(c, w.builder) != null) order.setClaimedBy(w.builder);
        c.getWorkManager().addWorkOrder(order, false);
        if (c.getWorkManager().getWorkOrder(order.getID()) == null) return false;
        w.order = order.getID();
        w.reorders++;
        if (funder != null) FreeMaterials.fundOrder(server, w.dim, w.colony, w.pos, funder, order.getID());
        CityBuilder.LOGGER.info("CityBuilder: replacement order {} at {} stopped partway: ordered again ({})", w.name, w.pos.toShortString(), w.reorders);
        MessageUtils.format("mccitybuilder.replace.reordered", w.name, w.pos.getX(), w.pos.getY(), w.pos.getZ()).sendTo(c).forManagers();
        return true;
    }

    /** Every dimension's watched replacement orders, in the overworld's saved data. */
    static final class Store extends SavedData {
        private static final String NAME = "mccitybuilder_replacing";
        final List<Watch> watches = new ArrayList<>();

        static Store of(MinecraftServer server) {
            return server.overworld().getDataStorage().computeIfAbsent(new Factory<>(Store::new, Store::load, null), NAME);
        }

        private static Store load(CompoundTag tag, HolderLookup.Provider regs) {
            Store s = new Store();
            for (Tag t : tag.getList("watches", Tag.TAG_COMPOUND)) {
                CompoundTag c = (CompoundTag) t;
                if (c.hasUUID("owner") && ResourceLocation.tryParse(c.getString("dim")) != null)
                    s.watches.add(new Watch(c.getString("dim"), c.getInt("colony"), c.getInt("order"), c.getString("pack"), c.getString("path"),
                            BlockPos.of(c.getLong("pos")), c.getInt("rot"), BlockPos.of(c.getLong("origin")), BlockPos.of(c.getLong("far")), c.getIntArray("before"),
                            c.getUUID("owner"), BlockPos.of(c.getLong("builder")), c.getString("name"), c.getInt("reorders")));
            }
            return s;
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider regs) {
            ListTag l = new ListTag();
            for (Watch w : watches) {
                CompoundTag c = new CompoundTag();
                c.putString("dim", w.dim);
                c.putInt("colony", w.colony);
                c.putInt("order", w.order);
                c.putString("pack", w.pack);
                c.putString("path", w.path);
                c.putLong("pos", w.pos.asLong());
                c.putInt("rot", w.rot);
                c.putLong("origin", w.origin.asLong());
                c.putLong("far", w.far.asLong());
                c.putIntArray("before", w.before);
                c.putUUID("owner", w.owner);
                c.putLong("builder", w.builder.asLong());
                c.putString("name", w.name);
                c.putInt("reorders", w.reorders);
                l.add(c);
            }
            tag.put("watches", l);
            return tag;
        }
    }
}
