package com.volcanicmg.mccitybuilder.server;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.storage.StructurePacks;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.PasteRules;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import static com.volcanicmg.mccitybuilder.server.InstantBuild.*;
import static com.volcanicmg.mccitybuilder.server.InstantBuildPaste.*;
import static com.volcanicmg.mccitybuilder.server.InstantBuildClear.*;

/**
 * Road / wall piece batches on the server: the queue per player, replacing groups and their old orders, and running the next piece.
 */
final class InstantBuildBatch {
    private InstantBuildBatch() {
    }

    static final Map<UUID, java.util.ArrayDeque<Request>> batches = new HashMap<>();
    // Per player while batches run: {done, total, the batch's mode}.
    static final Map<UUID, int[]> batchStats = new HashMap<>();

    /**
     * @return the colony's open road / wall decoration work orders (any decoration order whose blueprint is a road /
     * wall piece): rebuilt from the colony's orders each time, so it survives restarts
     */
    static int openPieceOrders(IColony colony) {
        int n = 0;
        BuiltRecords records = colony.getWorld() instanceof ServerLevel sl ? BuiltRecords.of(sl) : null;
        for (var wo : colony.getWorkManager().getWorkOrders().values())
            if (wo instanceof com.minecolonies.core.colony.workorders.WorkOrderDecoration && (wo.getWorkOrderType() == com.minecolonies.api.colony.workorders.WorkOrderType.REMOVE
                    || wo.getStructurePath() != null && (com.volcanicmg.mccitybuilder.planner.PieceSets.tool(wo.getStructurePath()) != null
                    // What a piece batch ordered, in any folder (a player's own set-up is client-side).
                    || records != null && wo.getStructurePack() != null && records.isPiece(colony.getID(), wo.getStructurePack(), wo.getStructurePath(), wo.getLocation())))) n++;
        return n;
    }

    /** A replacing batch's progress: its new pieces, and how many of them were pasted and recorded so far. */
    static final class Replace {
        int pastes, placed, batch;
        // Builder modes: the new pieces are ordered, the old ones only leave the records.
        boolean ordered;
        IColony colony;
        // Old pieces' own unstarted City Builder build orders, by anchor: cancelled only once every new piece is in.
        final Map<BlockPos, com.minecolonies.api.colony.workorders.IServerWorkOrder> oldOrders = new HashMap<>();
        // Each new piece's place in the group's order: one at an old order's anchor goes last and only after every new
        // piece before it was placed, so a later refusal can never leave it beside a kept old order there.
        final Map<Request, Integer> seq = new java.util.IdentityHashMap<>();
        // The new pieces' boxes {x0, y0, z0, x1, y1, z1} as pasted: the old pieces' take-down never touches their columns.
        final List<int[]> boxes = new ArrayList<>();
    }

    /**
     * @return true when a builder may have begun this order: it is cleared, or it is its claiming builder hut's current
     * order (from the moment the builder takes it, CLEAR stage included); a claimed order still waiting its turn is not
     */
    static boolean started(IColony colony, com.minecolonies.api.colony.workorders.IServerWorkOrder wo) {
        if (wo instanceof com.minecolonies.core.colony.workorders.AbstractWorkOrder a && a.isCleared()) return true;
        if (!wo.isClaimed()) return false;
        return colony.getServerBuildingManager().getBuilding(wo.getClaimedBy()) instanceof com.minecolonies.core.colony.buildings.AbstractBuildingStructureBuilder sb
                && sb.hasWorkOrder() && sb.getWorkOrder().getID() == wo.getID();
    }

    /**
     * @return true when this order is the old piece's own City Builder build order: a decoration BUILD at that anchor, that
     * turn, whose own pack / path City Builder recorded there (a crop's from the crop pack), the same blueprint as the piece
     */
    private static boolean ownOrder(IColony colony, BuiltRecords records, com.minecolonies.api.colony.workorders.IServerWorkOrder wo, Piece pc) {
        int rot = Math.floorMod(pc.rot() & ~REMOVE_FLAG, RotationMirror.values().length);
        return wo instanceof com.minecolonies.core.colony.workorders.WorkOrderDecoration && wo.getWorkOrderType() == com.minecolonies.api.colony.workorders.WorkOrderType.BUILD
                && wo.getLocation().equals(pc.pos()) && wo.getRotationMirror() != null && wo.getRotationMirror().ordinal() == rot
                && wo.getStructurePack() != null && wo.getStructurePath() != null && records.has(colony.getID(), wo.getStructurePack(), wo.getStructurePath(), pc.pos(), rot)
                && (Crops.PACK.equals(wo.getStructurePack()) || PasteRules.cleanPath(wo.getStructurePath()).equals(PasteRules.cleanPath(pc.path())));
    }

    /**
     * The old piece at {@code at} is done with: its own pending order is cancelled when every new piece of the batch is in
     * and no builder has begun it (else it stays: the old piece still gets built, a joint never waits on a hole).
     */
    static void settleOld(Replace g, BlockPos at) {
        var wo = g.oldOrders.remove(at);
        if (wo == null || g.placed < g.pastes) return;
        if (g.colony.getWorkManager().getWorkOrder(wo.getID()) == wo && !started(g.colony, wo)) {
            g.colony.getWorkManager().removeWorkOrder(wo.getID());
            // Never built: its record goes with its order (already gone when its own step ran).
            if (g.colony.getWorld() instanceof ServerLevel sl)
                BuiltRecords.of(sl).remove(g.colony.getID(), wo.getStructurePack(), wo.getStructurePath(), at, wo.getRotationMirror().ordinal());
        } else CityBuilder.LOGGER.info("CityBuilder: the old piece's order at {} was begun meanwhile; it stays", at.toShortString());
    }

    // Per player: replacing groups whose old pieces' orders may still wait to be settled (batch end or logout settles them).
    private static final Map<UUID, List<Replace>> openGroups = new HashMap<>();

    /** Settles every old order the player's replacing batches left (an old piece's step refused or never reached). */
    static void settleGroups(UUID player) {
        List<Replace> gs = openGroups.remove(player);
        if (gs != null) for (Replace g : gs) for (BlockPos at : new ArrayList<>(g.oldOrders.keySet())) settleOld(g, at);
    }

    /** An old piece a replacing batch kept (a new piece failed, or a claim refused): the client puts it back in its plan. */
    static void keptOld(ServerPlayer p, Replace g, BlockPos at) {
        answer(p, g.batch, false, "kept " + at.getX() + " " + at.getY() + " " + at.getZ());
    }

    // The requests of replacing batches (weak, like fromBatch): their old pieces go only once all new ones are placed.
    static final Map<Request, Replace> replaceOf = new java.util.WeakHashMap<>();

    // The requests a piece batch queued (weak: a dropped request doesn't stay), for its piece bookkeeping.
    static final java.util.Set<Request> fromBatch = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    static void answer(ServerPlayer p, int id, boolean ok, String reason) {
        if (p.hasDisconnected() || !p.connection.hasChannel(BatchResult.TYPE)) return;
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(p, new BatchResult(id, ok, reason));
    }

    /** @return the colony's builder hut at {@code at}, or null (ZERO, null, another building or none: any builder) */
    static com.minecolonies.core.colony.buildings.workerbuildings.BuildingBuilder builderOf(IColony colony, BlockPos at) {
        if (at == null || at.equals(BlockPos.ZERO)) return null;
        return colony.getServerBuildingManager().getBuilding(at) instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingBuilder b ? b : null;
    }

    static void handleBatch(PieceBatch b, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer p)) return;
        long now = System.currentTimeMillis();
        Long last = lastRequest.get(p.getUUID());
        resumeIfStale(p);
        java.util.ArrayDeque<Request> running = batches.get(p.getUUID());
        int[] st = batchStats.get(p.getUUID());
        boolean survival = b.survival();
        // A replacing batch runs with plain DECO / DECO_ORDER batches (one summary).
        boolean replacing = b.mode() == DECO_REPLACE || b.mode() == DECO_REPLACE_ORDER;
        int kind = b.mode() == DECO_REPLACE ? DECO : b.mode() == DECO_REPLACE_ORDER ? DECO_ORDER : b.mode();
        String why = b.pieces().isEmpty() ? "empty" : b.mode() != DECO && b.mode() != DECO_ORDER && b.mode() != DECO_DELETE && b.mode() != DECO_REMOVE_ORDER && !replacing ? "refused"
                : last != null && now - last < MIN_INTERVAL_MS ? "busy" : !survival && !p.isCreative() ? "creative"
                : running != null && running.size() + b.pieces().size() > MAX_QUEUED ? "busy"
                // One kind at a time, so the summary at the end is about one thing.
                : st != null && st[2] != kind ? "busy" : null;
        // Any blueprint inside the pack (a player's own set-up decides what is a piece, client-side); hut anchors are
        // refused when each piece loads, permissions and caps apply as for any request.
        if (why == null && !StructurePacks.hasPack(b.pack())) why = "not_piece";
        if (why == null)
            for (Piece q : b.pieces())
                if (PasteRules.badPath(q.path().replace('\\', '/'), 0) != null || badPack(b.pack(), q.path().replace('\\', '/')) != null) why = "not_piece";
        ServerLevel level = p.serverLevel();
        IColony colony = null;
        if (why == null) {
            BlockPos first = b.pieces().get(0).pos();
            colony = level.isLoaded(first) ? IColonyManager.getInstance().getColonyByPosFromWorld(level, first) : null;
            if (colony == null || !allowed(colony, p, kind)) why = "permission";
        }
        // Survival: open road / wall orders plus what is already queued must stay under the colony's cap.
        if (why == null && survival && openPieceOrders(colony) + (running == null ? 0 : running.size()) + b.pieces().size() > MAX_OPEN_ORDERS) why = "too_many";
        // A replaced piece still waiting for its own City Builder build order (placed, not built): that order is cancelled
        // once every new piece is in (settleOld), so the new ones take its place; one a builder began, or any other order
        // there, refuses the batch (it would lay the old piece back over them).
        Map<BlockPos, com.minecolonies.api.colony.workorders.IServerWorkOrder> oldOrders = new HashMap<>();
        if (why == null && replacing) {
            BuiltRecords records = BuiltRecords.of(level);
            for (Piece pc : b.pieces())
                if ((pc.rot() & REMOVE_FLAG) != 0)
                    for (var wo : colony.getWorkManager().getWorkOrders().values())
                        if (wo.getLocation().equals(pc.pos())) {
                            if (com.volcanicmg.mccitybuilder.planner.QueueOrder.oldOrder(ownOrder(colony, records, wo, pc), started(colony, wo))
                                    == com.volcanicmg.mccitybuilder.planner.QueueOrder.OldOrder.REFUSE) why = "replace_building";
                            else oldOrders.put(pc.pos().immutable(), wo);
                        }
        }
        if (why != null) {
            // Logged only: a single request still waiting keeps its own answer.
            CityBuilder.LOGGER.info("CityBuilder: rejected piece batch {} from {}: {}", b.id(), p.getGameProfile().getName(), why);
            answer(p, b.id(), false, why);
            return;
        }
        lastRequest.put(p.getUUID(), now);
        java.util.ArrayDeque<Request> q = new java.util.ArrayDeque<>();
        Replace group = replacing ? new Replace() : null;
        if (group != null) {
            group.batch = b.id();
            group.ordered = b.mode() == DECO_REPLACE_ORDER;
            group.colony = colony;
            group.oldOrders.putAll(oldOrders);
            if (!oldOrders.isEmpty()) openGroups.computeIfAbsent(p.getUUID(), k -> new ArrayList<>()).add(group);
        }
        // A replacing batch: new pieces first, those at an old order's anchor last of them, then the old pieces.
        List<Piece> inOrder = new ArrayList<>(b.pieces());
        if (group != null)
            inOrder.sort(java.util.Comparator.comparingInt(pc -> (pc.rot() & REMOVE_FLAG) != 0 ? 2 : oldOrders.containsKey(pc.pos()) ? 1 : 0));
        for (Piece pc : inOrder) {
            boolean old = group != null && (pc.rot() & REMOVE_FLAG) != 0;
            Request rq = new Request(old ? DECO_DELETE : kind, pc.pos(), 0, b.pack(), pc.path(), RotationMirror.values()[Math.floorMod(pc.rot() & ~REMOVE_FLAG, RotationMirror.values().length)],
                    0, BlockPos.ZERO, RotationMirror.NONE, pc.crop(), b.builder());
            if (group != null) {
                replaceOf.put(rq, group);
                if (!old) group.seq.put(rq, group.pastes++);
            }
            q.add(rq);
        }
        fromBatch.addAll(q);
        // A batch arriving while one runs joins its queue (one summary at the end).
        if (running != null) {
            running.addAll(q);
            batchStats.get(p.getUUID())[1] += q.size();
        } else {
            batches.put(p.getUUID(), q);
            batchStats.put(p.getUUID(), new int[]{0, q.size(), kind});
        }
        answer(p, b.id(), true, "");
        continueBatch(p);
    }

    /** A batch whose current piece never released (a paste that didn't finish): carry on with the rest. */
    static void resumeIfStale(ServerPlayer p) {
        if (batches.containsKey(p.getUUID()) && !busy(busyPlayers, p.getUUID(), System.currentTimeMillis())) {
            busyPlayers.remove(p.getUUID());
            continueBatch(p);
        }
    }

    /** Runs the player's next batch piece once nothing of theirs is running; at the end, one summary message. */
    static void continueBatch(ServerPlayer p) {
        java.util.ArrayDeque<Request> q = batches.get(p.getUUID());
        if (q == null || busy(busyPlayers, p.getUUID(), System.currentTimeMillis())) return;
        while (!q.isEmpty()) {
            if (submit(p, q.poll(), true)) return;
        }
        batches.remove(p.getUUID());
        settleGroups(p.getUUID());
        int[] st = batchStats.remove(p.getUUID());
        if (st != null)
            p.displayClientMessage(Component.translatable(st[2] == DECO_ORDER ? "mccitybuilder.pieces.ordered" : st[2] == DECO_DELETE ? "mccitybuilder.pieces.deleted"
                    : st[2] == DECO_REMOVE_ORDER ? "mccitybuilder.pieces.remove_ordered" : "mccitybuilder.pieces.placed", st[0], Math.max(0, st[1] - st[0])), false);
    }
}
