package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.network.messages.BuildToolPlacementMessage;
import com.minecolonies.api.blocks.AbstractBlockHut;
import com.minecolonies.api.colony.IColonyView;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.server.InstantBuild;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.network.PacketDistributor;
import static com.volcanicmg.mccitybuilder.client.PlanView.*;
import static com.volcanicmg.mccitybuilder.client.PlanSingles.*;
import static com.volcanicmg.mccitybuilder.client.PlanRender.*;
import static com.volcanicmg.mccitybuilder.client.PlanLines.*;
import static com.volcanicmg.mccitybuilder.client.PlanBatches.*;

/**
 * Committing the plan: the survival build requests, the creative queue sent to the server part, and the build progress.
 */
final class PlanCommit {
    private PlanCommit() {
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
        // Every segment's joint pieces go first, then the runs (a run the player laid over a joint on purpose ends up on top).
        List<Object[]> runsLater = new ArrayList<>();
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
            List<PieceCatalog.Placed> ordered = new ArrayList<>(), runs = new ArrayList<>();
            for (PieceCatalog.Placed p : ps) if (p.joint()) ordered.add(p);
            for (PieceCatalog.Placed p : ps) if (!p.joint()) runs.add(p);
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
                runs.removeIf(fresh::contains);
            }
            n += queuePieces(l, ordered);
            runsLater.add(new Object[]{l, runs, n});
        }
        for (Object[] r : runsLater) {
            Plan.Line l = (Plan.Line) r[0];
            @SuppressWarnings("unchecked") List<PieceCatalog.Placed> runs = (List<PieceCatalog.Placed>) r[1];
            sending.put(l, (Integer) r[2] + queuePieces(l, runs));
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

    /** Queues a segment's pieces in batches of at most {@link InstantBuild#MAX_BATCH}. @return how many batches */
    private static int queuePieces(Plan.Line l, List<PieceCatalog.Placed> ps) {
        int n = 0;
        for (int from = 0; from < ps.size(); from += InstantBuild.MAX_BATCH) {
            List<PieceCatalog.Placed> sent = new ArrayList<>(ps.subList(from, Math.min(ps.size(), from + InstantBuild.MAX_BATCH)));
            List<InstantBuild.Piece> batch = new ArrayList<>();
            for (PieceCatalog.Placed p : sent) batch.add(new InstantBuild.Piece(p.path(), p.anchor(), PieceCatalog.rotation(p.turns()).ordinal()));
            queueBatch(l, batch, sent);
            n++;
        }
        return n;
    }

    // Build progress: requests sent so far out of those queued by the last Build.
    private static int progressTotal, progressDone;

    // Plan entries going through the server part, one at a time, kept until answered (see BuildQueue).
    static final com.volcanicmg.mccitybuilder.planner.BuildQueue<Plan.Entry> entryQueue = new com.volcanicmg.mccitybuilder.planner.BuildQueue<>();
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
}
