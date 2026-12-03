package com.volcanicmg.mccitybuilder.server;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.blocks.ModBlocks;
import com.ldtteam.structurize.management.Manager;
import com.ldtteam.structurize.placement.structure.CreativeStructureHandler;
import com.ldtteam.structurize.storage.StructurePacks;
import com.minecolonies.api.blocks.AbstractBlockHut;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.permissions.Action;
import com.ldtteam.structurize.storage.StructurePackMeta;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.PasteRules;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.Container;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import static com.volcanicmg.mccitybuilder.server.InstantBuildBatch.*;
import static com.volcanicmg.mccitybuilder.server.InstantBuildPaste.*;
import static com.volcanicmg.mccitybuilder.server.InstantBuildClear.*;

/**
 * Instant creative builds, the one server-side part of CityBuilder: place a hut at a chosen level, upgrade a hut to
 * the next level, or repair it at its level. The server pastes the blueprint with Structurize's fancy placement
 * (placeholders resolved, waypoints registered) but leaves the hut block, blocks that already match and blocks holding
 * items alone, then hands the blueprint's schematic data to the hut's block entity the way a finished builder work
 * order does ({@code AbstractWorkOrder.onCompleted}), which sets the building's corners and level.
 * <p>
 * The payload is optional: a server without CityBuilder just doesn't offer the channel and the client falls back.
 * Every request is re-checked here and again when its blueprint has loaded: creative, MANAGE_HUTS (and PLACE_HUTS for
 * placing) in the colony at the position, the level step, every footprint chunk owned by the colony, a NeoForge break
 * event per replaced block (claims and protection mods can refuse), one paste per player and position, a rate limit.
 */
public final class InstantBuild {
    /**
     * PLACE a hut, UPGRADE / REPAIR / CLEAN (placeholders) a building, DECO = place a decoration (no hut anchor),
     * DECO_ORDER = a survival decoration work order; MOVE = rebuild a building at {@code pos} and retire the one at
     * {@code from} (inventories copied, citizens moved); DECO_DELETE = remove a decoration's blocks that still match
     * its blueprint; DECO_MOVE = paste a decoration at {@code pos}, copy its containers from {@code from}, delete the
     * old; DECO_REMOVE_ORDER = a survival REMOVE work order for a decoration; DECO_REPAIR = paste a decoration City
     * Builder knows (a record or its live controller) again where it stands, at its turn: like DECO, only differing
     * blocks are replaced and storage holding items stays (creative); REMOVE = retire a building (not the town hall)
     * and clear its blocks as a move clears its old site, its containers emptied into the player's inventory.
     */
    public static final int PLACE = 0, UPGRADE = 1, REPAIR = 2, DECO = 3, CLEAN = 4, DECO_ORDER = 5, MOVE = 6, DECO_DELETE = 7, DECO_MOVE = 8, DECO_REMOVE_ORDER = 9,
            DECO_REPAIR = 10, REMOVE = 11;
    /**
     * A {@link PieceBatch} mode only (creative): a new joint and its refill replacing built road / wall pieces. Its
     * pieces are pasted (as {@link #DECO}) in order; those whose rotation carries {@link #REMOVE_FLAG} are the old
     * pieces, taken down (as {@link #DECO_DELETE}, recorded pieces only) once every new piece of the batch is in place,
     * keeping the cells the new ones changed. A server without this mode refuses the batch ("refused").
     * {@link #DECO_REPLACE_ORDER} is its builder-mode twin (survival too): the new pieces become ordinary decoration
     * work orders ({@link #DECO_ORDER}) whose blueprints build over the old pieces (their air clears what it must, the
     * old cells outside them stay), no removal order is ever made, and the old pieces only leave City Builder's records
     * once every new piece was ordered. {@link ReplaceOrders} watches the new orders: one cancelled partway is ordered again.
     */
    public static final int DECO_REPLACE = 12, REMOVE_FLAG = 16, DECO_REPLACE_ORDER = 13;
    static final long MIN_INTERVAL_MS = 1000;
    static final Map<UUID, Long> lastRequest = new HashMap<>();

    /**
     * @param mode  {@link #PLACE}, {@link #UPGRADE} or {@link #REPAIR}
     * @param level the level to paste (place: chosen; upgrade: current + 1; repair: current)
     * @param pack  place only: style pack; @param path place only: blueprint path; @param rot place only: rotation
     * @param id    above 0: the client wants a {@link BatchResult} with this id once the request finished (accepted)
     *              or was refused (reason "busy" = try again shortly)
     * @param crop  a road / wall piece only: null, or the window {axis, from, len} of the blueprint to paste / order /
     *              remove instead of the whole piece (Fill gaps, {@link Crops}); never sent on its own
     * @param builder a survival order only: the builder hut to claim it ({@link BlockPos#ZERO}: any builder); the server
     *                uses it only when it is a builder hut of that colony
     */
    public record Request(int mode, BlockPos pos, int level, String pack, String path, RotationMirror rot, int id, BlockPos from, RotationMirror fromRot, int[] crop,
                          BlockPos builder) implements CustomPacketPayload {
        public Request(int mode, BlockPos pos, int level, String pack, String path, RotationMirror rot) {
            this(mode, pos, level, pack, path, rot, 0, BlockPos.ZERO, RotationMirror.NONE);
        }

        public Request(int mode, BlockPos pos, int level, String pack, String path, RotationMirror rot, int id) {
            this(mode, pos, level, pack, path, rot, id, BlockPos.ZERO, RotationMirror.NONE);
        }

        public Request(int mode, BlockPos pos, int level, String pack, String path, RotationMirror rot, int id, BlockPos from, RotationMirror fromRot) {
            this(mode, pos, level, pack, path, rot, id, from, fromRot, null, BlockPos.ZERO);
        }

        public Request(int mode, BlockPos pos, int level, String pack, String path, RotationMirror rot, int id, BlockPos from, RotationMirror fromRot, int[] crop) {
            this(mode, pos, level, pack, path, rot, id, from, fromRot, crop, BlockPos.ZERO);
        }

        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CityBuilder.MODID, "instant_build_" + PROTOCOL));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((buf, r) -> {
            buf.writeByte(r.mode);
            buf.writeBlockPos(r.pos);
            buf.writeVarInt(r.level);
            buf.writeUtf(r.pack, 256);
            buf.writeUtf(r.path, 512);
            buf.writeByte(r.rot.ordinal());
            buf.writeVarInt(r.id);
            buf.writeBlockPos(r.from);
            buf.writeByte(r.fromRot.ordinal());
            buf.writeBlockPos(r.builder);
        }, buf -> new Request(buf.readByte(), buf.readBlockPos(), buf.readVarInt(), buf.readUtf(256), buf.readUtf(512),
                RotationMirror.values()[Math.floorMod(buf.readByte(), RotationMirror.values().length)], buf.readVarInt(), buf.readBlockPos(),
                RotationMirror.values()[Math.floorMod(buf.readByte(), RotationMirror.values().length)], null, buf.readBlockPos()));

        @Override
        public Type<Request> type() {
            return TYPE;
        }
    }

    private InstantBuild() {
    }

    /**
     * The payload protocol, part of every payload's id: a client and server of different protocols just don't share
     * the channels (optional, so the planner falls back to MineColonies' own messages) instead of failing NeoForge's
     * version check, which disconnects. 7: record pages carry road / wall pieces; 8: and their owners; 9: shared
     * ghosts and plans ({@link PlanShare}); 10: survival orders carry the chosen builder hut; 11: creative free-material
     * marks ({@link FreeMaterials}) and the planner-open state ({@link PlannerRange}); the Materials panel's stock request ({@link WarehouseStock}) joined 11 as new payload types, and so did its builders' variant (a new type pair beside the old one, so protocol 11 kept its meaning: an older peer just lacks the channel and the other side falls back).
     */
    public static final String PROTOCOL = "11";

    /** Registers the payload as optional, so clients and servers without the mod (or another protocol) still connect. */
    public static void register(RegisterPayloadHandlersEvent e) {
        e.registrar(PROTOCOL).optional().playToServer(Request.TYPE, Request.CODEC, InstantBuild::handle)
                .playToServer(PieceBatch.TYPE, PieceBatch.CODEC, InstantBuildBatch::handleBatch)
                .playToClient(BatchResult.TYPE, BatchResult.CODEC, (r, ctx) -> BatchResults.accept(r))
                .playToServer(DecoSync.Query.TYPE, DecoSync.Query.CODEC, DecoSync::handleQuery)
                .playToClient(DecoSync.Decos.TYPE, DecoSync.Decos.CODEC, (d, ctx) -> DecoSync.accept(d))
                .playBidirectional(PlanShare.Ghost.TYPE, PlanShare.Ghost.CODEC, PlanShare::handleGhost)
                .playBidirectional(PlanShare.Shared.TYPE, PlanShare.Shared.CODEC, PlanShare::handleShared)
                .playToServer(FreeMaterials.Fund.TYPE, FreeMaterials.Fund.CODEC, FreeMaterials::handle)
                .playToServer(PlannerRange.Open.TYPE, PlannerRange.Open.CODEC, PlannerRange::handle)
                .playToServer(WarehouseStock.Query.TYPE, WarehouseStock.Query.CODEC, WarehouseStock::handle)
                .playToClient(WarehouseStock.Stock.TYPE, WarehouseStock.Stock.CODEC, (s, ctx) -> WarehouseStock.accept(s))
                .playToServer(WarehouseStock.Query2.TYPE, WarehouseStock.Query2.CODEC, WarehouseStock::handle)
                .playToClient(WarehouseStock.Stock2.TYPE, WarehouseStock.Stock2.CODEC, (s, ctx) -> WarehouseStock.accept(s));
    }

    /** Prunes per-player state on logout. */
    public static void init() {
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.tick.ServerTickEvent.Post.class, e -> {
            DecoSync.flush();
            PlanShare.tick(e.getServer());
            // Before FreeMaterials: a gone order's funding mark is still there to carry over to its re-order.
            ReplaceOrders.tick(e.getServer());
            FreeMaterials.tick(e.getServer());
        });
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.server.ServerStoppedEvent.class, e -> {
            DecoSync.clear();
            PlanShare.clear();
            FreeMaterials.clear();
            PlannerRange.clear();
            WarehouseStock.clear();
        });
        // Another dimension: its colonies are other ones; the planner asks again when it opens there.
        NeoForge.EVENT_BUS.addListener(PlayerEvent.PlayerChangedDimensionEvent.class, e -> {
            DecoSync.forget(e.getEntity().getUUID());
            PlannerRange.forget(e.getEntity().getUUID());
            WarehouseStock.forget(e.getEntity().getUUID());
            if (e.getEntity() instanceof ServerPlayer p) PlanShare.forget(p, false);
        });
        NeoForge.EVENT_BUS.addListener(PlayerEvent.PlayerLoggedOutEvent.class, e -> {
            // The batch goes first: what the paste below frees must not start its next piece for a player who left.
            batches.remove(e.getEntity().getUUID());
            // A paste that left Structurize's queue without finishing frees its positions and chunks now, not in BUSY_MS.
            Runnable gone = pastes.remove(e.getEntity().getUUID());
            if (gone != null) gone.run();
            lastRequest.remove(e.getEntity().getUUID());
            busyPlayers.remove(e.getEntity().getUUID());
            settleGroups(e.getEntity().getUUID());
            batchStats.remove(e.getEntity().getUUID());
            refused.remove(e.getEntity().getUUID());
            FreeMaterials.forget(e.getEntity().getUUID());
            PlannerRange.forget(e.getEntity().getUUID());
            WarehouseStock.forget(e.getEntity().getUUID());
            DecoSync.forget(e.getEntity().getUUID());
            if (e.getEntity() instanceof ServerPlayer p) PlanShare.forget(p, true);
        });
    }

    // One paste per player and per position at a time (start time; stale after BUSY_MS in case a paste never ends).
    private static final long BUSY_MS = 300_000;
    static final Map<UUID, Long> busyPlayers = new HashMap<>();
    private static final Map<String, Long> busyPositions = new HashMap<>();

    // Where Structurize stores packs synced from clients (BlueprintPlacementHandling: ./blueprints/clients/<uuid>/...).
    private static final java.nio.file.Path CLIENT_PACKS = java.nio.file.Path.of("blueprints", "clients").toAbsolutePath().normalize();
    // Footprint chunks of running pastes, so overlapping pastes from different anchors can't interleave.
    static final Map<String, Long> busyChunks = new HashMap<>();
    // Per player with a paste queued: what frees its locks at logout if that paste is no longer queued.
    static final Map<UUID, Runnable> pastes = new HashMap<>();
    // Chunks a running request keeps loaded, per "player|stamp" (a dedicated server may have nothing loaded where the
    // planner looks); each request's tickets carry their own id, so releasing one never drops another's.
    // Expires on its own after 5 min (BUSY_MS), so a paste that never finishes never pins its chunks.
    private static final net.minecraft.server.level.TicketType<Long> HOLD = net.minecraft.server.level.TicketType.create("mccitybuilder_paste", Long::compare, 20 * 300);
    private record Hold(long id, List<net.minecraft.world.level.ChunkPos> chunks) {
    }

    private static final Map<String, Hold> held = new HashMap<>();
    private static long nextHold;

    /** @return how far (blocks, per axis) from a colony's centre counts as near it */
    static int reach() {
        // ponytail: twice the claim size around the centre (buildings claim beyond it); the colony's real claim map needs the chunk loaded.
        return 2 * (com.minecolonies.api.IMinecoloniesAPI.getInstance().getConfig().getServer().maxColonySize.get() + 1) * 16;
    }

    /**
     * Loads the chunks under the block box {@code a}..{@code b} and keeps them loaded for request {@code hk} until
     * {@link #unhold}; only near a colony the player may change this way (no loading anywhere else).
     */
    static void hold(ServerLevel level, ServerPlayer p, int mode, String hk, BlockPos a, BlockPos b) {
        int reach = reach();
        boolean near = false;
        for (IColony c : IColonyManager.getInstance().getColonies(level))
            if (Math.abs(c.getCenter().getX() - a.getX()) <= reach && Math.abs(c.getCenter().getZ() - a.getZ()) <= reach && allowed(c, p, mode)) near = true;
        if (!near) return;
        Hold h = held.computeIfAbsent(hk, k -> new Hold(nextHold++, new ArrayList<>()));
        for (int cx = Math.min(a.getX(), b.getX()) >> 4; cx <= Math.max(a.getX(), b.getX()) >> 4; cx++)
            for (int cz = Math.min(a.getZ(), b.getZ()) >> 4; cz <= Math.max(a.getZ(), b.getZ()) >> 4; cz++) {
                var c = new net.minecraft.world.level.ChunkPos(cx, cz);
                if (h.chunks.contains(c)) continue;
                level.getChunkSource().addRegionTicket(HOLD, c, 0, h.id);
                h.chunks.add(c);
                level.getChunk(cx, cz);
            }
    }

    private static void unhold(ServerLevel level, String hk) {
        Hold h = held.remove(hk);
        if (h != null) for (var c : h.chunks) level.getChunkSource().removeRegionTicket(HOLD, c, 0, h.id);
    }

    /** @return true while Structurize's queue still holds the operation (true when its queue can't be read: locks then wait out BUSY_MS) */
    static boolean queued(Object op) {
        try {
            // ponytail: Structurize keeps its queue private; read by reflection.
            var f = Manager.class.getDeclaredField("scanToolOperationPool");
            f.setAccessible(true);
            return ((java.util.Collection<?>) f.get(null)).contains(op);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }

    static <K> boolean busy(Map<K, Long> m, K k, long now) {
        Long t = m.get(k);
        return t != null && now - t < BUSY_MS;
    }

    private static String key(ServerLevel level, BlockPos pos) {
        return level.dimension().location() + "|" + pos.asLong();
    }

    // Per player: single requests already answered as refused (their release must not answer them again as accepted).
    // Clients number their own ids, so they are only unique per player; the oldest go past REFUSED_KEPT.
    private static final Map<UUID, java.util.LinkedHashSet<Integer>> refused = new HashMap<>();
    private static final int REFUSED_KEPT = 64;

    /**
     * Clears the marks this request set (only if they are still its own, by time stamp); a single request (id above
     * 0) that wasn't refused finished, so it is answered as accepted, however late; then the batch goes on.
     */
    static void release(ServerPlayer p, ServerLevel level, Request r, long stamp) {
        busyPlayers.remove(p.getUUID(), stamp);
        busyPositions.remove(key(level, r.pos), stamp);
        busyPositions.remove(key(level, r.from), stamp);
        unhold(level, p.getUUID() + "|" + stamp);
        java.util.Set<Integer> mine = refused.get(p.getUUID());
        if (r.id > 0 && (mine == null || !mine.remove(r.id))) answer(p, r.id, true, "");
        continueBatch(p);
    }

    static void reject(ServerPlayer p, String why) {
        CityBuilder.LOGGER.info("CityBuilder: rejected instant build from {}: {}", p.getGameProfile().getName(), why);
    }

    /** Logs a refusal and answers a single request ("busy" when it may work a moment later, else "refused"). */
    static void reject(ServerPlayer p, Request r, String why) {
        reject(p, why);
        if (r.id <= 0) return;
        // Early refusals (before any busy mark) are never released: the oldest drop out once the player has many.
        java.util.LinkedHashSet<Integer> mine = refused.computeIfAbsent(p.getUUID(), k -> new java.util.LinkedHashSet<>());
        mine.add(r.id);
        while (mine.size() > REFUSED_KEPT) mine.remove(mine.iterator().next());
        answer(p, r.id, false, PasteRules.refusal(why));
    }

    // ---- road / wall pieces: a batch of real style-pack decorations, processed one after another ----

    /** Pieces per batch, and City Builder's open decoration work orders per colony. */
    public static final int MAX_BATCH = 16, MAX_OPEN_ORDERS = 64, MAX_QUEUED = 96;

    /**
     * One road / wall piece: its blueprint path in the pack, anchor position, RotationMirror ordinal and, for a
     * cropped straight (Fill gaps), its window {axis (0 = X, 1 = Z), from, len} of the unturned blueprint (else null).
     */
    public record Piece(String path, BlockPos pos, int rot, int[] crop) {
        /**
         * @param path a piece path, a cropped straight's with its window ({@link PieceLayout#cropPath}); one whose
         *             window doesn't parse is sent as it is, and the server refuses it (not a blueprint path)
         */
        public Piece(String path, BlockPos pos, int rot) {
            this(PieceLayoutCrops.cropOf(path) == null ? path : PieceLayoutCrops.cropBase(path), pos, rot, PieceLayoutCrops.cropOf(path));
        }
    }

    /**
     * Up to {@link #MAX_BATCH} road or wall pieces of one style pack, handled one at a time through the same checks as
     * single decorations, in the order given: {@code mode} = {@link #DECO} (placed, creative), {@link #DECO_ORDER}
     * (ordered, survival), {@link #DECO_DELETE} (matching blocks removed, creative) or {@link #DECO_REMOVE_ORDER}
     * (a builder removes them, survival); {@code builder}: the builder hut to claim survival orders ({@link BlockPos#ZERO}:
     * any, checked like {@link Request#builder}).
     */
    public record PieceBatch(int id, String pack, int mode, List<Piece> pieces, BlockPos builder) implements CustomPacketPayload {
        public PieceBatch(int id, String pack, int mode, List<Piece> pieces) {
            this(id, pack, mode, pieces, BlockPos.ZERO);
        }

        public boolean survival() {
            return mode == DECO_ORDER || mode == DECO_REMOVE_ORDER || mode == DECO_REPLACE_ORDER;
        }

        public static final Type<PieceBatch> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CityBuilder.MODID, "piece_batch_" + PROTOCOL));
        public static final StreamCodec<RegistryFriendlyByteBuf, PieceBatch> CODEC = StreamCodec.of((buf, b) -> {
            buf.writeVarInt(b.id);
            buf.writeUtf(b.pack, 256);
            buf.writeByte(b.mode);
            buf.writeVarInt(b.pieces.size());
            for (Piece q : b.pieces) {
                buf.writeUtf(q.path, 512);
                buf.writeBlockPos(q.pos);
                buf.writeByte(q.rot);
                buf.writeByte(q.crop == null ? -1 : q.crop[0]);
                if (q.crop != null) {
                    buf.writeVarInt(q.crop[1]);
                    buf.writeVarInt(q.crop[2]);
                }
            }
            buf.writeBlockPos(b.builder);
        }, buf -> {
            int id = buf.readVarInt();
            String pack = buf.readUtf(256);
            int mode = buf.readByte();
            int n = Math.min(buf.readVarInt(), MAX_BATCH);
            List<Piece> ps = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String path = buf.readUtf(512);
                BlockPos pos = buf.readBlockPos();
                int rot = buf.readByte(), axis = buf.readByte();
                // Bounds are checked against the blueprint when it has loaded (Crops.crop).
                ps.add(new Piece(path, pos, rot, axis < 0 ? null : new int[]{axis == 0 ? 0 : 1, buf.readVarInt(), buf.readVarInt()}));
            }
            return new PieceBatch(id, pack, mode, ps, buf.readBlockPos());
        });

        @Override
        public Type<PieceBatch> type() {
            return TYPE;
        }
    }

    /**
     * The server's answer to a {@link PieceBatch}: accepted (queued) or not, with a lang key for why. The client keeps
     * a planned segment until all its batches are accepted.
     */
    public record BatchResult(int id, boolean accepted, String reason) implements CustomPacketPayload {
        public static final Type<BatchResult> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(CityBuilder.MODID, "batch_result_" + PROTOCOL));
        public static final StreamCodec<RegistryFriendlyByteBuf, BatchResult> CODEC = StreamCodec.of((buf, r) -> {
            buf.writeVarInt(r.id);
            buf.writeBoolean(r.accepted);
            buf.writeUtf(r.reason, 128);
        }, buf -> new BatchResult(buf.readVarInt(), buf.readBoolean(), buf.readUtf(128)));

        @Override
        public Type<BatchResult> type() {
            return TYPE;
        }
    }

    /** @return the colony's permission check for this request (PLACE needs PLACE_HUTS as well, like MineColonies) */
    static boolean allowed(IColony colony, ServerPlayer p, int mode) {
        boolean places = mode == PLACE || mode == DECO || mode == DECO_REPAIR || mode == MOVE || mode == DECO_MOVE;
        // Removing a hut is what breaking it is: MineColonies' BREAK_HUTS too.
        return colony.getPermissions().hasPermission(p, Action.MANAGE_HUTS) && (!places || colony.getPermissions().hasPermission(p, Action.PLACE_HUTS))
                && (mode != REMOVE || colony.getPermissions().hasPermission(p, Action.BREAK_HUTS));
    }

    /** @return true for the survival-allowed modes: builder work orders */
    static boolean survivalMode(int mode) {
        return mode == DECO_ORDER || mode == DECO_REMOVE_ORDER;
    }

    /** @return true for requests survival players may send: the order modes, and REMOVE of an unbuilt hut (pick-up; levelOk pins level 0) */
    static boolean survivalOk(Request r) {
        Replace g = r.mode == DECO_DELETE ? replaceOf.get(r) : null;
        // An old piece of a builder-mode replacing batch: only its record goes (the server made that request itself).
        return survivalMode(r.mode) || r.mode == REMOVE && r.level == 0 || g != null && g.ordered;
    }

    /** @return true for the modes that take a pack / path / rotation from the client */
    static boolean pathMode(int mode) {
        return mode == PLACE || mode == DECO || mode == DECO_REPAIR || mode == DECO_ORDER || mode == DECO_DELETE || mode == DECO_MOVE || mode == DECO_REMOVE_ORDER;
    }

    private static void handle(Request r, IPayloadContext ctx) {
        if (ctx.player() instanceof ServerPlayer p) submit(p, r, false);
    }

    /**
     * Checks a request and starts its blueprint load. @param batch true for a piece of a batch (no rate limit of its
     * own) @return true when the load started (the batch then continues when it is released)
     */
    static boolean submit(ServerPlayer p, Request r, boolean batch) {
        if (!batch) resumeIfStale(p);
        if (!batch && batches.containsKey(p.getUUID())) {
            reject(p, r, "a piece batch is running");
            return false;
        }
        return submitChecked(p, r, batch);
    }

    private static boolean submitChecked(ServerPlayer p, Request r, boolean batch) {
        // DECO_ORDER (a decoration builder work order, as MineColonies' decoration window makes) is for survival too.
        if (!p.isCreative() && !survivalOk(r)) {
            reject(p, r, "not in creative");
            return false;
        }
        long now = System.currentTimeMillis();
        Long last = lastRequest.get(p.getUUID());
        if (!batch && last != null && now - last < MIN_INTERVAL_MS) {
            reject(p, r, "rate limit");
            return false;
        }
        if (!batch) lastRequest.put(p.getUUID(), now);
        ServerLevel level = p.serverLevel();
        String hk = p.getUUID() + "|" + now;
        if (r.mode >= PLACE && r.mode <= REMOVE) {
            hold(level, p, r.mode, hk, r.pos, r.pos);
            if (r.mode == MOVE || r.mode == DECO_MOVE) hold(level, p, r.mode, hk, r.from, r.from);
        }
        if (load(p, r, level, now)) return true;
        unhold(level, hk);
        return false;
    }

    /** @return why a (normalised, {@link PasteRules#badPath}-checked) blueprint path of this pack isn't trusted, or null */
    static String badPack(String pack, String path) {
        StructurePackMeta meta = StructurePacks.getStructurePack(pack);
        if (meta == null || !StructurePacks.hasPack(pack)) return "unknown pack";
        // Client-synced packs live under blueprints/clients/<uuid>/: never trusted.
        if (meta.getPath().toAbsolutePath().normalize().startsWith(CLIENT_PACKS)) return "client pack";
        // Crops are only ever made from the real straight (a crop of a crop would let windows multiply).
        if (Crops.PACK.equals(pack)) return "crop pack";
        return meta.getPath().resolve(path).normalize().startsWith(meta.getPath().normalize()) ? null : "path leaves the pack";
    }

    /** The rest of {@link #submitChecked}, its chunks held. @return true when the blueprint load started (release() then frees them) */
    private static boolean load(ServerPlayer p, Request r, ServerLevel level, long now) {
        boolean move = r.mode == MOVE || r.mode == DECO_MOVE;
        if (r.mode < PLACE || r.mode > REMOVE || !level.isLoaded(r.pos) || move && (!level.isLoaded(r.from) || r.from.equals(r.pos))) {
            reject(p, r, "bad mode or unloaded position");
            return false;
        }
        if (busy(busyPlayers, p.getUUID(), now) || busy(busyPositions, key(level, r.pos), now) || move && busy(busyPositions, key(level, r.from), now)) {
            reject(p, r, "a paste is still running");
            return false;
        }
        IColony colony = IColonyManager.getInstance().getColonyByPosFromWorld(level, r.pos);
        if (colony == null || !allowed(colony, p, r.mode) || move && IColonyManager.getInstance().getColonyByPosFromWorld(level, r.from) != colony) {
            reject(p, r, "no colony or missing permission at " + r.pos.toShortString());
            return false;
        }
        String pack, path;
        RotationMirror rot;
        if (r.mode == MOVE) {
            // The building to move: its own pack and blueprint at its level; the town hall and parent / child buildings stay.
            IBuilding src = colony.getServerBuildingManager().getBuilding(r.from);
            String why = src == null ? "no building to move" : src instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingTownHall ? "the town hall can't move"
                    : src.hasParent() || !src.getChildren().isEmpty() ? "a parent or child building can't move" : src.getBuildingLevel() < 1 ? "not built yet"
                    : colony.getServerBuildingManager().getBuilding(r.pos) != null ? "a building is already at the target" : null;
            String bp = why != null || src.getBlueprintPath() == null ? null : src.getBlueprintPath().endsWith(".blueprint") ? src.getBlueprintPath() : src.getBlueprintPath() + ".blueprint";
            path = why == null ? HutCatalog.levelPath(bp, src.getBuildingLevel()) : null;
            pack = why == null ? src.getStructurePack() : null;
            if (why == null && (path == null || pack == null || !StructurePacks.hasPack(pack) || r.level != src.getBuildingLevel())) why = "no blueprint path or wrong level";
            if (why != null) {
                reject(p, r, why + " at " + r.from.toShortString());
                return false;
            }
            rot = r.rot;
        } else if (pathMode(r.mode)) {
            // Checked and used in one normalised form (Structurize turns \ into / itself).
            String reqPath = r.path.replace('\\', '/');
            String bad = PasteRules.badPath(reqPath, r.mode != PLACE ? 0 : r.level);
            if (bad == null) bad = badPack(r.pack, reqPath);
            if (bad == null && r.mode == PLACE && (r.level < 1 || colony.getServerBuildingManager().getBuilding(r.pos) != null)) bad = "level < 1 or a building is already there";
            if (bad != null) {
                reject(p, r, bad + ": " + r.pack + " " + r.path);
                return false;
            }
            pack = r.pack;
            path = reqPath;
            rot = r.rot;
        } else {
            IBuilding b = colony.getServerBuildingManager().getBuilding(r.pos);
            if (b == null) {
                reject(p, r, "no building at " + r.pos.toShortString());
                return false;
            }
            if (r.mode == REMOVE && (b instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingTownHall || b.hasParent() || !b.getChildren().isEmpty())) {
                reject(p, r, "the town hall and parent / child buildings can't be removed: " + r.pos.toShortString());
                return false;
            }
            String bp = b.getBlueprintPath() == null ? null : b.getBlueprintPath().endsWith(".blueprint") ? b.getBlueprintPath() : b.getBlueprintPath() + ".blueprint";
            // A level 0 hut (only its block) is cleared against nothing; level 1 just to have a blueprint to load.
            path = HutCatalog.levelPath(bp, r.mode == REMOVE ? Math.max(1, r.level) : r.level);
            pack = b.getStructurePack();
            if (!levelOk(r, b) || path == null || pack == null || !StructurePacks.hasPack(pack)) {
                reject(p, r, "bad level step " + b.getBuildingLevel() + " -> " + r.level + " or no blueprint path");
                return false;
            }
            rot = b.getTileEntity() != null ? b.getTileEntity().getRotationMirror() : b.getRotationMirror();
        }
        busyPlayers.put(p.getUUID(), now);
        busyPositions.put(key(level, r.pos), now);
        if (move) busyPositions.put(key(level, r.from), now);
        int colonyId = colony.getID();
        // A crop's source must be one of its folder's straights as City Builder sorts them (read off the server thread).
        java.util.concurrent.CompletableFuture<java.util.Set<String>> straights = r.crop == null ? java.util.concurrent.CompletableFuture.completedFuture(null)
                : java.util.concurrent.CompletableFuture.supplyAsync(() -> Crops.straightsOf(pack, path, level.registryAccess()));
        StructurePacks.getBlueprintFuture(pack, path, level.registryAccess()).thenCombine(straights, (bp, ss) -> new Object[]{bp, ss}).whenComplete((res, t) -> level.getServer().execute(() -> {
            boolean started = false;
            Blueprint bp = res == null ? null : (Blueprint) res[0];
            try {
                if (bp == null) reject(p, r, "blueprint not found " + pack + " " + path);
                else if (r.crop == null) started = start(p, level, colonyId, r, pack, path, rot, bp, now, null);
                else {
                    // A cropped straight: from here on a piece of the crop pack like any other (records, snapshots, orders).
                    // Only a straight, along the side it runs on (its longer one), shorter than it.
                    @SuppressWarnings("unchecked") java.util.Set<String> ss = (java.util.Set<String>) res[1];
                    boolean runAxis = r.crop[0] == (bp.getSizeX() >= bp.getSizeZ() ? 0 : 1);
                    Blueprint c = ss.contains(path) && runAxis ? Crops.crop(bp, r.crop) : null;
                    if (c == null) reject(p, r, "bad crop window for " + pack + " " + path);
                    else {
                        java.nio.file.Path src = StructurePacks.getStructurePack(pack).getPath().resolve(path);
                        String cropPath = Crops.packPath(pack, path, r.crop, Crops.hash(java.nio.file.Files.readAllBytes(src)));
                        Crops.ensurePack();
                        // Removing: the crop as it was built (its straight may have changed since), from its own file.
                        String[] pp = Crops.packPathParts(pack, path, r.crop);
                        String built = r.mode == DECO_DELETE || r.mode == DECO_REMOVE_ORDER
                                ? BuiltRecords.of(level).recordedPath(colonyId, Crops.PACK, pp[0], pp[1], r.pos, rot.ordinal()) : null;
                        if (built != null && !built.equals(cropPath)) {
                            // ponytail: a few KB read on the server thread; queue it like the source if removals get heavy.
                            Blueprint old = StructurePacks.getBlueprint(Crops.PACK, built, true, level.registryAccess());
                            if (old == null) reject(p, r, "the crop as built is gone: " + built);
                            else started = start(p, level, colonyId, r, Crops.PACK, built, rot, old, now, null);
                        } else {
                            // Its own name in the crop pack (a pasted anchor block records where it came from).
                            c.setPackName(Crops.PACK);
                            c.setFilePath(Crops.fileOf(cropPath).getParent());
                            c.setFileName(Crops.fileOf(cropPath).getFileName().toString().replace(".blueprint", ""));
                            // Written only by start(), after every check.
                            // A deep copy: the NBT shares the blueprint's block entity tags, which turning it for the paste rewrites.
                            started = start(p, level, colonyId, r, Crops.PACK, cropPath, rot, c, now, com.ldtteam.structurize.blueprints.v1.BlueprintUtil.writeBlueprintToNBT(c).copy());
                        }
                    }
                }
            } catch (java.io.IOException ex) {
                reject(p, r, "can't read " + pack + " " + path + ": " + ex);
            } catch (RuntimeException ex) {
                CityBuilder.LOGGER.error("CityBuilder: instant build failed", ex);
                reject(p, r, "failed: " + ex);
            } finally {
                if (!started) release(p, level, r, now);
            }
        }));
        return true;
    }

    /** Counts a placed / ordered piece for the running batch's summary. */
    static void done(ServerPlayer p) {
        int[] st = batchStats.get(p.getUUID());
        if (st != null) st[0]++;
    }

    /** UPGRADE: current + 1 within the max; REPAIR: the current level, built; REMOVE: the current level. */
    static boolean levelOk(Request r, IBuilding b) {
        int cur = b.getBuildingLevel();
        if (r.mode == REMOVE) return r.level == cur;
        return r.mode == UPGRADE ? r.level == cur + 1 && r.level <= b.getMaxBuildingLevel() : r.level == cur && cur >= 1;
    }

    /**
     * @return true for blocks the paste never replaces: storage (a Container block entity or an item handler on any
     * side, empty or not) and huts. Other block entities (beds, signs, banners...) are replaced like any block.
     */
    static boolean isProtected(Level level, BlockPos pos, BlockState state) {
        if (state.getBlock() instanceof AbstractBlockHut<?>) return true;
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return false;
        if (be instanceof Container || be instanceof net.minecraft.world.Clearable) return true;
        if (level.getCapability(Capabilities.ItemHandler.BLOCK, pos, state, be, null) != null) return true;
        for (Direction d : Direction.values())
            if (level.getCapability(Capabilities.ItemHandler.BLOCK, pos, state, be, d) != null) return true;
        return false;
    }

    /**
     * Positions around entities that hold items inside the footprint: the blocks they occupy, the block under them and,
     * for hanging entities (item frames), the block they hang on. Structurize's placer never removes entities itself;
     * this keeps them from losing their support or being built into.
     */
    static java.util.Set<BlockPos> entityProtected(ServerLevel level, BlockPos origin, BlockPos far) {
        java.util.Set<BlockPos> out = new java.util.HashSet<>();
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(origin.getX(), origin.getY(), origin.getZ(), far.getX() + 1, far.getY() + 1, far.getZ() + 1);
        for (Entity e : level.getEntities((Entity) null, box, InstantBuild::holdsItems)) {
            BlockPos.betweenClosedStream(e.getBoundingBox().inflate(0.01)).forEach(bp -> out.add(bp.immutable()));
            out.add(e.blockPosition().below());
            if (e instanceof net.minecraft.world.entity.decoration.HangingEntity h) out.add(h.getPos().relative(h.getDirection().getOpposite()));
        }
        return out;
    }

    /** @return true for entities with items: a filled item frame, an armour stand with gear, or any entity inventory */
    private static boolean holdsItems(Entity e) {
        // Citizens, villagers and mobs carry their things with them (and walk off): only things that stay put count.
        if (e instanceof net.minecraft.world.entity.LivingEntity && !(e instanceof net.minecraft.world.entity.decoration.ArmorStand)) return false;
        if (e instanceof net.minecraft.world.entity.decoration.ItemFrame f) return !f.getItem().isEmpty();
        if (e instanceof net.minecraft.world.entity.decoration.ArmorStand a) {
            for (var st : a.getAllSlots()) if (!st.isEmpty()) return true;
            return false;
        }
        if (e instanceof Container c) return !c.isEmpty();
        var h = e.getCapability(Capabilities.ItemHandler.ENTITY, null);
        if (h != null) for (int i = 0; i < h.getSlots(); i++) if (!h.getStackInSlot(i).isEmpty()) return true;
        return false;
    }

    /**
     * CLEAN: Structurize placeholder blocks (substitution, solid / fluid / tag substitution) and MineColonies waypoint
     * blocks left in the building's footprint become what the blueprint has there, or the fill / fluid / air the
     * fancy placement would have used; waypoints are registered with the colony like a fancy paste does. Nothing else
     * is touched (storage and huts are never placeholders). @return false (nothing is queued)
     */
    /**
     * REMOVE, on the server thread after every check: the building's own containers and its hut block are emptied
     * into the player's inventory (what doesn't fit is dropped at the player, never voided), its work orders are
     * cancelled, it is retired the way breaking its hut retires it ({@code destroy}: citizens unassigned), its hut block
     * goes (no item: MineColonies drops none for a creative break), then the site is cleared as a move clears its old
     * one (all levels merged, back to the snapshot when there is one, storage with contents and other buildings kept).
     *
     * @return false (nothing is pasted; the caller releases the busy marks)
     */
    static boolean removeHut(ServerPlayer p, Request r, ServerLevel level, IColony colony, String pack, String path, RotationMirror rot, Blueprint bp,
                                     BlockPos origin, BlockPos far) {
        IBuilding b = colony.getServerBuildingManager().getBuilding(r.pos);
        if (b == null || b instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingTownHall) {
            reject(p, r, "no building to remove at " + r.pos.toShortString());
            return false;
        }
        java.util.Set<BlockPos> own = new java.util.LinkedHashSet<>(b.getContainers());
        own.add(r.pos);
        int stacks = 0, dropped = 0;
        for (BlockPos w : own) {
            // A registered container in an unloaded chunk keeps its items (never load chunks for this).
            if (!level.isLoaded(w)) continue;
            IItemHandler from = handlerAt(level, w);
            if (from == null) continue;
            for (int i = 0; i < from.getSlots(); i++) {
                ItemStack st = from.extractItem(i, Integer.MAX_VALUE, false);
                if (st.isEmpty()) continue;
                stacks++;
                if (give(p, st)) dropped++;
            }
        }
        for (var wo : new ArrayList<>(colony.getWorkManager().getWorkOrders().values()))
            if (wo.getLocation().equals(r.pos)) colony.getWorkManager().removeWorkOrder(wo.getID());
        b.destroy();
        net.minecraft.world.level.block.Block hut = level.getBlockState(r.pos).getBlock();
        if (hut instanceof AbstractBlockHut<?>) level.removeBlock(r.pos, false);
        // Survival pick-up of an unbuilt hut: the hut itself goes back to the player.
        boolean pickUp = !p.isCreative() && r.level == 0 && hut instanceof AbstractBlockHut<?>;
        if (pickUp && give(p, new ItemStack(hut))) dropped++;
        int removed = 0;
        if (r.level >= 1) {
            Blueprint all = levels(level, pack, path, r.level, rot, bp);
            BlockPos o = origin, f = far;
            if (all != bp) {
                o = r.pos.subtract(all.getPrimaryBlockOffset());
                f = o.offset(all.getSizeX() - 1, all.getSizeY() - 1, all.getSizeZ() - 1);
            }
            removed = restoreOrDelete(p, r, level, colony, all, o, f, Snapshots.hutKey(level, colony.getID(), r.pos), "", r.pos, false);
        }
        done(p);
        p.displayClientMessage(pickUp ? Component.translatable("mccitybuilder.picked_up", dropped)
                : Component.translatable("mccitybuilder.removed", stacks, dropped, Math.max(0, removed)), false);
        // A claim refusing part of the clean-up: the building is gone, part of its site stays.
        if (removed < 0) p.displayClientMessage(Component.translatable("mccitybuilder.moved_kept"), false);
        return false;
    }

    static boolean clean(ServerPlayer p, Request r, ServerLevel level, IColony colony, Blueprint bp, BlockPos origin, BlockPos offset) {
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette();
        java.util.Map<BlockPos, BlockState> changes = new java.util.LinkedHashMap<>();
        java.util.List<BlockPos> waypoints = new ArrayList<>();
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockPos world = origin.offset(x, y, z);
                    BlockState have = level.getBlockState(world), want = palette[st[y][z][x]];
                    if (!isPlaceholder(have)) continue;
                    if (have.getBlock() == com.minecolonies.api.blocks.ModBlocks.blockWayPoint) waypoints.add(world);
                    BlockState to = isPlaceholder(want) ? fillFor(level, world, want) : want;
                    if (NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, world, have, p)).isCanceled()) {
                        reject(p, r, "a claim or protection refused breaking " + world.toShortString());
                        return false;
                    }
                    changes.put(world, to);
                }
        changes.forEach((pos, to) -> level.setBlock(pos, to, 3));
        for (BlockPos w : waypoints) colony.addWayPoint(w, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
        p.displayClientMessage(Component.translatable("mccitybuilder.cleaned", changes.size()), false);
        return false;
    }

    static boolean isPlaceholder(BlockState s) {
        var b = s.getBlock();
        return b == ModBlocks.blockSubstitution.get() || b == ModBlocks.blockSolidSubstitution.get() || b == ModBlocks.blockFluidSubstitution.get()
                || b == ModBlocks.blockTagSubstitution.get() || b == com.minecolonies.api.blocks.ModBlocks.blockWayPoint;
    }

    /** @return what fancy placement puts for a placeholder in the blueprint: ground fill, the dimension's fluid, or air */
    private static BlockState fillFor(ServerLevel level, BlockPos pos, BlockState placeholder) {
        if (placeholder.getBlock() == ModBlocks.blockSolidSubstitution.get()) return com.ldtteam.structurize.util.BlockUtils.getSubstitutionBlockAtWorld(level, pos, null);
        if (placeholder.getBlock() == ModBlocks.blockFluidSubstitution.get()) return com.ldtteam.structurize.util.BlockUtils.getFluidForDimension(level);
        return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
    }

    /** @return true when the block entity data is of a type only operators may set (signs, spawners, command blocks...) */
    static boolean opOnly(BlockPos pos, BlockState state) {
        BlockEntity be = state.getBlock() instanceof net.minecraft.world.level.block.EntityBlock eb ? eb.newBlockEntity(pos, state) : null;
        return be != null && be.onlyOpCanSetNbt();
    }

    /** Structurize's creative fancy handler with a completion callback. */
    static final class Handler extends CreativeStructureHandler {
        private final Runnable done;

        Handler(Level level, BlockPos pos, Blueprint bp, RotationMirror rot, Runnable done) {
            super(level, pos, bp, rot, true);
            this.done = done;
        }

        @Override
        public void onCompletion() {
            super.onCompletion();
            try {
                done.run();
            } catch (RuntimeException e) {
                CityBuilder.LOGGER.error("CityBuilder: finishing instant build failed", e);
            }
        }
    }
}
