package com.volcanicmg.mccitybuilder.server;

import com.minecolonies.api.colony.ICitizenData;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.buildings.workerbuildings.IWareHouse;
import com.minecolonies.api.colony.buildings.registry.BuildingEntry;
import com.minecolonies.api.colony.buildings.ModBuildings;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.api.tileentities.AbstractTileEntityRack;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.Materials;
import io.netty.handler.codec.DecoderException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * What the colony holds, for the planner's Materials panel: a player with hut access to the colony asks ({@link Query2},
 * at most one per {@link #MIN_GAP_MS}), the server sums the racks of every warehouse and, separately, what the builders
 * hold (every builder hut's own containers and every builder citizen's inventory; loaded racks only, each source once,
 * what a builder already placed is not stock) and answers item to {warehouse, builders} ({@link Stock2}). An older client
 * asks with {@link Query} and gets the warehouse counts alone ({@link Stock}); a new client on an older server falls back to
 * that pair, so neither side fails (the new payload types are optional channels under protocol 11).
 */
public final class WarehouseStock {
    /** Per player: a request at most this often (an earlier one is dropped, the client asks again). */
    static final long MIN_GAP_MS = 2000;
    /** Items in one reply (a decoder refuses more). */
    static final int MAX_ITEMS = 4096;
    private static final Map<UUID, Long> lastAt = new HashMap<>();
    /** What a player was last answered: the colony, its dimension and item -> {warehouse, builders}. */
    private record Answer(int colony, String dim, Map<String, int[]> items) {
    }

    private static final Map<UUID, Answer> last = new HashMap<>();
    private static Consumer<Stock> handler = s -> {
    };
    private static Consumer<Stock2> handler2 = s -> {
    };

    private WarehouseStock() {
    }

    /** Client to server: the stock of this colony's warehouses, please. */
    public record Query(int colony) implements CustomPacketPayload {
        public static final Type<Query> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CityBuilder.MODID, "stock_query_" + InstantBuild.PROTOCOL));
        public static final StreamCodec<RegistryFriendlyByteBuf, Query> CODEC = StreamCodec.of((buf, q) -> buf.writeVarInt(q.colony), buf -> new Query(buf.readVarInt()));

        @Override
        public Type<Query> type() {
            return TYPE;
        }
    }

    /** Server to client: item id to count over the colony's warehouse racks. */
    public record Stock(int colony, String dim, Map<String, Integer> items) implements CustomPacketPayload {
        public static final Type<Stock> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CityBuilder.MODID, "stock_" + InstantBuild.PROTOCOL));
        public static final StreamCodec<RegistryFriendlyByteBuf, Stock> CODEC = StreamCodec.of((buf, s) -> {
            buf.writeVarInt(s.colony);
            buf.writeUtf(s.dim, 128);
            int n = Math.min(s.items.size(), MAX_ITEMS);
            buf.writeVarInt(n);
            int i = 0;
            for (Map.Entry<String, Integer> e : s.items.entrySet()) {
                if (i++ >= n) break;
                buf.writeUtf(e.getKey(), 32767);
                buf.writeVarInt(e.getValue());
            }
        }, buf -> {
            int colony = buf.readVarInt();
            String dim = buf.readUtf(128);
            int n = buf.readVarInt();
            if (n < 0 || n > MAX_ITEMS) throw new DecoderException("too many stock items: " + n);
            Map<String, Integer> items = new LinkedHashMap<>();
            for (int i = 0; i < n; i++) items.put(buf.readUtf(32767), buf.readVarInt());
            return new Stock(colony, dim, items);
        });

        @Override
        public Type<Stock> type() {
            return TYPE;
        }
    }

    /** Client to server: the stock of this colony's warehouses and its builders, please (an older server has no such channel). */
    public record Query2(int colony) implements CustomPacketPayload {
        public static final Type<Query2> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CityBuilder.MODID, "stock_query_b_" + InstantBuild.PROTOCOL));
        public static final StreamCodec<RegistryFriendlyByteBuf, Query2> CODEC = StreamCodec.of((buf, q) -> buf.writeVarInt(q.colony), buf -> new Query2(buf.readVarInt()));

        @Override
        public Type<Query2> type() {
            return TYPE;
        }
    }

    /** Server to client: item id to {count over the warehouse racks, count over the builders' containers and inventories}. */
    public record Stock2(int colony, String dim, Map<String, int[]> items) implements CustomPacketPayload {
        public static final Type<Stock2> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CityBuilder.MODID, "stock_b_" + InstantBuild.PROTOCOL));
        public static final StreamCodec<RegistryFriendlyByteBuf, Stock2> CODEC = StreamCodec.of((buf, s) -> {
            buf.writeVarInt(s.colony);
            buf.writeUtf(s.dim, 128);
            int n = Math.min(s.items.size(), MAX_ITEMS);
            buf.writeVarInt(n);
            int i = 0;
            for (Map.Entry<String, int[]> e : s.items.entrySet()) {
                if (i++ >= n) break;
                buf.writeUtf(e.getKey(), 32767);
                buf.writeVarInt(e.getValue()[0]);
                buf.writeVarInt(e.getValue()[1]);
            }
        }, buf -> {
            int colony = buf.readVarInt();
            String dim = buf.readUtf(128);
            int n = buf.readVarInt();
            if (n < 0 || n > MAX_ITEMS) throw new DecoderException("too many stock items: " + n);
            Map<String, int[]> items = new LinkedHashMap<>();
            for (int i = 0; i < n; i++) items.put(buf.readUtf(32767), new int[]{buf.readVarInt(), buf.readVarInt()});
            return new Stock2(colony, dim, items);
        });

        @Override
        public Type<Stock2> type() {
            return TYPE;
        }
    }

    /** The client's receivers (set at client start-up; this class stays free of client imports). */
    public static void handler(Consumer<Stock> h, Consumer<Stock2> h2) {
        handler = h;
        handler2 = h2;
    }

    static void accept(Stock s) {
        handler.accept(s);
    }

    static void accept(Stock2 s) {
        handler2.accept(s);
    }

    static void forget(UUID id) {
        lastAt.remove(id);
        last.remove(id);
    }

    static void clear() {
        lastAt.clear();
        last.clear();
    }

    /** An older client's request: answered with the warehouse counts alone. */
    static void handle(Query q, IPayloadContext ctx) {
        answer(q.colony, false, ctx);
    }

    static void handle(Query2 q, IPayloadContext ctx) {
        answer(q.colony, true, ctx);
    }

    /** Checks access and the rate limit, then sends the answer the client's channel takes ({@code both}: with the builders' counts). */
    private static void answer(int id, boolean both, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer p)) return;
        long now = System.currentTimeMillis();
        IColony colony = IColonyManager.getInstance().getColonyByWorld(id, p.serverLevel());
        if (colony == null || !colony.getPermissions().hasPermission(p, Action.ACCESS_HUTS) || !p.connection.hasChannel(both ? Stock2.TYPE : Stock.TYPE)) return;
        // Too soon: the last answer again (never nothing), so a jittery refresh isn't lost.
        if (!Materials.allowed(lastAt.get(p.getUUID()), now, MIN_GAP_MS)) {
            Answer again = last.get(p.getUUID());
            if (again != null && again.colony() == id) send(p, again, both);
            return;
        }
        lastAt.put(p.getUUID(), now);
        var level = p.serverLevel();
        Answer a = new Answer(id, level.dimension().location().toString(), Materials.pair(count(colony, level), countBuilders(colony, level)));
        last.put(p.getUUID(), a);
        send(p, a, both);
    }

    private static void send(ServerPlayer p, Answer a, boolean both) {
        if (both) PacketDistributor.sendToPlayer(p, new Stock2(a.colony(), a.dim(), a.items()));
        else {
            Map<String, Integer> wh = new LinkedHashMap<>();
            a.items().forEach((k, v) -> {
                if (v[0] > 0) wh.put(k, v[0]);
            });
            PacketDistributor.sendToPlayer(p, new Stock(a.colony(), a.dim(), wh));
        }
    }

    /** @return item id to count over the rack inventories of the colony's warehouses (racks in unloaded chunks are skipped) */
    static Map<String, Integer> count(IColony colony, net.minecraft.server.level.ServerLevel level) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (IWareHouse w : colony.getServerBuildingManager().getWareHouses())
            for (BlockPos pos : w.getContainers()) {
                if (!level.isLoaded(pos) || !(level.getBlockEntity(pos) instanceof AbstractTileEntityRack rack)) continue;
                add(out, rack.getInventory());
            }
        return out;
    }

    /**
     * @return item id to count over what the colony's builders hold: every builder hut's own containers (its racks and
     * chests, loaded ones; a position already counted for a warehouse or another hut is skipped) and the inventory of every
     * builder citizen (once each). What a builder has already placed is not stock: only inventories are read.
     */
    static Map<String, Integer> countBuilders(IColony colony, net.minecraft.server.level.ServerLevel level) {
        Map<String, Integer> out = new LinkedHashMap<>();
        Set<BlockPos> seen = new HashSet<>();
        for (IWareHouse w : colony.getServerBuildingManager().getWareHouses()) seen.addAll(w.getContainers());
        Set<Integer> citizens = new HashSet<>();
        BuildingEntry builder = ModBuildings.builder.get();
        for (IBuilding b : colony.getServerBuildingManager().getBuildings().values()) {
            if (b.getBuildingType() != builder) continue;
            for (BlockPos pos : b.getContainers()) {
                if (!level.isLoaded(pos) || !seen.add(pos)) continue;
                IItemHandler inv = inventoryAt(level, pos);
                if (inv != null) add(out, inv);
            }
            for (ICitizenData c : b.getAllAssignedCitizen())
                if (citizens.add(c.getId())) add(out, c.getInventory());
        }
        return out;
    }

    /**
     * @return the block's own inventory, read once: a rack's {@code getInventory()} (the hut block is a rack too: its own
     * raw inventory, not the combined handler its capability gives, which is every rack of the building again), a plain
     * container through its own {@code Container} (a double chest's halves are two positions, each its own), else the capability
     */
    public static IItemHandler inventoryAt(net.minecraft.server.level.ServerLevel level, BlockPos pos) {
        var be = level.getBlockEntity(pos);
        if (be instanceof AbstractTileEntityRack rack) return rack.getInventory();
        if (be instanceof net.minecraft.world.Container c) return new net.neoforged.neoforge.items.wrapper.InvWrapper(c);
        return level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK, pos, null);
    }

    /** Dev bridge: what the builders' count comes to for a colony. */
    public static Map<String, Integer> countBuildersFor(IColony colony, net.minecraft.server.level.ServerLevel level) {
        return countBuilders(colony, level);
    }

    private static void add(Map<String, Integer> out, IItemHandler inv) {
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack st = inv.getStackInSlot(i);
            if (!st.isEmpty()) out.merge(BuiltInRegistries.ITEM.getKey(st.getItem()).toString(), st.getCount(), Integer::sum);
        }
    }
}
