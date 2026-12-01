package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import com.volcanicmg.mccitybuilder.server.InstantBuild;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import static com.volcanicmg.mccitybuilder.client.PlanView.*;
import static com.volcanicmg.mccitybuilder.client.PlanSingles.*;
import static com.volcanicmg.mccitybuilder.client.PlanRender.*;
import static com.volcanicmg.mccitybuilder.client.PlanCommit.*;
import static com.volcanicmg.mccitybuilder.client.PlanLines.*;

/**
 * Road / wall batches in flight: which segment each belongs to, the server's answers, deco request ids, and adopting recovered built segments.
 */
final class PlanBatches {
    private PlanBatches() {
    }

    // Road / wall batches: which segment each belongs to, and how many of a segment's batches still wait for a yes.
    static final Map<Integer, Plan.Line> batchLine = new HashMap<>();
    static final Map<Plan.Line, Integer> sending = new HashMap<>();
    // The pieces each batch sent, and the accepted ones per segment: what a built record freezes (never a later layout).
    static final Map<Integer, List<PieceCatalog.Placed>> batchSent = new HashMap<>();
    // A replacing batch's old built pieces: out of their built records once it is accepted.
    static final Map<Integer, List<PieceCatalog.Placed>> batchReplaced = new HashMap<>();
    // A replacing batch's refill pieces and the built segment each lies on: added to that segment's record once accepted.
    static final Map<Integer, Map<PieceCatalog.Placed, Plan.Line>> batchRefills = new HashMap<>();
    // Accepted replacing batches: the built pieces they took out of the records (by record key), until the server says it kept one.
    private static final Map<Integer, Map<String, List<Plan.BuiltPiece>>> keptStash = new java.util.LinkedHashMap<>();
    // The built segments those batches took out of the plan (all their pieces replaced): back if one of them was kept.
    private static final Map<Integer, List<Plan.Line>> keptLines = new HashMap<>();
    private static final Map<Plan.Line, List<PieceCatalog.Placed>> acceptedPieces = new HashMap<>();
    static int nextBatchId = 1;
    // Removal batches of built segments, and plan entries the server built (undo never plans them again).
    static final Map<Integer, Plan.Line> removalLine = new HashMap<>();
    static final List<Plan.Entry> builtEntries = new ArrayList<>();
    private static final java.util.Set<Integer> decoIds = new java.util.HashSet<>();

    /** @return a request id for a selected decoration's action (its answer is told only when refused) */
    static int decoRequest() {
        decoIds.add(nextBatchId);
        return nextBatchId++;
    }

    static void queueBatch(Plan.Line l, List<InstantBuild.Piece> pieces, List<PieceCatalog.Placed> sent) {
        int id = nextBatchId++;
        batchLine.put(id, l);
        batchSent.put(id, new ArrayList<>(sent));
        // Every piece order of the Build goes to the picked builder; Any leaves them unclaimed for whichever builder is free.
        queue.add(new InstantBuild.PieceBatch(id, l.pack(), Planner.instant() ? InstantBuild.DECO : InstantBuild.DECO_ORDER, pieces,
                Planner.instant() ? BlockPos.ZERO : PlannerBuilders.builder()));
    }

    /**
     * The server's answer to a batch. Accepted: once all of a segment's batches are, the segment leaves the plan.
     * Refused: the segment stays, its remaining batches are dropped, and the player is told why.
     */
    static void onBatchResult(InstantBuild.BatchResult r) {
        // A selected decoration's delete / move / remove: only a refusal is told (success has the server's own message).
        if (decoIds.remove(r.id())) {
            Minecraft mc = Minecraft.getInstance();
            if (!r.accepted() && mc.player != null) mc.player.displayClientMessage(Component.translatable(r.reason().equals("busy") ? "mccitybuilder.deco.busy" : "mccitybuilder.deco.refused"), false);
            return;
        }
        // A replacing batch's old piece the server kept (a new piece failed): back in its segment's record.
        if (!r.accepted() && r.reason().startsWith("kept ") && keptStash.containsKey(r.id())) {
            if (restoreKept(keptStash.get(r.id()), keptLines.getOrDefault(r.id(), List.of()), r.reason())) {
                builtVersion++;
                linesDirty = true;
                save();
            }
            return;
        }
        // A plan entry's answer: built (leaves the plan), busy (sent again shortly) or refused (stays).
        Plan.Entry done = entryQueue.answer(r.id(), r.accepted(), r.reason(), System.currentTimeMillis());
        if (done != null) {
            builtEntries.add(done);
            int i = entries.indexOf(done);
            if (i >= 0) {
                entries.remove(i);
                if (selected == i) selected = -1;
                else if (selected > i) selected--;
                dirty = true;
                save();
            }
            return;
        }
        Plan.Line l = batchLine.remove(r.id());
        List<PieceCatalog.Placed> sentNow = batchSent.remove(r.id()), gone = batchReplaced.remove(r.id());
        Map<PieceCatalog.Placed, Plan.Line> refills = batchRefills.remove(r.id());
        // Replaced built pieces leave their records, the refill joins the records of the segments it lies on.
        if (gone != null && r.accepted()) {
            if (refills != null)
                for (var en : refills.entrySet()) {
                    Plan.Line arm = en.getValue();
                    String k = PlanBuilt.lineKey(arm.x0(), arm.z0(), arm.x1(), arm.z1());
                    List<Plan.BuiltPiece> ps = new ArrayList<>(builtPieces.getOrDefault(k, List.of()));
                    ps.addAll(PieceCatalog.freeze(arm, List.of(en.getKey())));
                    builtPieces.put(k, ps);
                }
            List<Plan.Line> dropped = new ArrayList<>();
            keptStash.put(r.id(), dropBuilt(gone, dropped));
            keptLines.put(r.id(), dropped);
            while (keptStash.size() > 32) {
                Integer old = keptStash.keySet().iterator().next();
                keptStash.remove(old);
                keptLines.remove(old);
            }
            builtVersion++;
            linesDirty = true;
            save();
        }
        if (waitingFor instanceof InstantBuild.PieceBatch b && b.id() == r.id()) {
            waitingFor = null;
            waitUntil = System.currentTimeMillis() + 1_100;
            waitingFor = new Object();
        }
        // A built segment's removal: it leaves the plan once the server accepted any of its batches; refused (or no
        // answer) it stays built, its other batches are dropped and the player is told.
        Plan.Line rm = removalLine.remove(r.id());
        if (rm != null && r.accepted()) {
            removeLineValue(rm);
            LineUndo.tookDown(rm);
        } else if (rm != null) {
            queue.removeIf(o -> o instanceof InstantBuild.PieceBatch b && removalLine.get(b.id()) == rm && removalLine.remove(b.id()) != null);
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) mc.player.displayClientMessage(Component.translatable("mccitybuilder.line.remove_refused", r.reason()), false);
        }
        if (l == null) return;
        if (r.accepted()) {
            if (sentNow != null) acceptedPieces.computeIfAbsent(l, k -> new ArrayList<>()).addAll(sentNow);
            int left = sending.getOrDefault(l, 1) - 1;
            if (left > 0) sending.put(l, left);
            else {
                sending.remove(l);
                // Kept as a built record: new segments snap and join onto it; it is never built again.
                int at = lines.indexOf(l);
                List<PieceCatalog.Placed> sentAll = acceptedPieces.remove(l);
                if (at >= 0) {
                    // Its pieces as sent and accepted: fixed from now on (the world has them), whatever a later layout says.
                    if (sentAll != null && !sentAll.isEmpty()) {
                        builtPieces.put(PlanBuilt.lineKey(l.x0(), l.z0(), l.x1(), l.z1()), PieceCatalog.freeze(l, sentAll));
                        builtVersion++;
                    }
                    lines.set(at, l.asBuilt());
                    LineUndo.builtAgain(l.asBuilt());
                }
                if (selectedLine >= lines.size()) selectedLine = -1;
                save();
                linesDirty = true;
            }
            return;
        }
        sending.remove(l);
        acceptedPieces.remove(l);
        queue.removeIf(o -> o instanceof InstantBuild.PieceBatch b && batchLine.get(b.id()) == l && batchLine.remove(b.id()) != null && batchSent.remove(b.id()) != null
                | batchReplaced.remove(b.id()) != null | batchRefills.remove(b.id()) != null);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.translatable("mccitybuilder.pieces.refused." + r.reason()), false);
    }

    /** @return creative requests still waiting to be sent */
    static int queued() {
        return queue.size() + (waitingFor != null ? 1 : 0);
    }

    /** @return true while a removal of this built segment waits for the server's answer */
    static boolean removing(Plan.Line l) {
        // By identity: Line is a record, and an equal segment drawn again at the same cells is another segment.
        for (Plan.Line x : removalLine.values()) if (x == l) return true;
        return false;
    }

    /** @return true while a build or removal is on its way (records and built segments may disagree until it is answered) */
    static boolean busy() {
        return queued() > 0 || !sending.isEmpty() || !removalLine.isEmpty();
    }

    /** Adds built segments recovered from the server's records ({@link PlanAdopt}) with their pieces and joint types; saved. */
    static void adopt(List<Plan.Line> ls, Map<String, List<Plan.BuiltPiece>> built, Map<Long, Integer> joints) {
        builtPieces.putAll(built);
        jointTypes.putAll(joints);
        builtVersion++;
        List<Plan.Line> all = new ArrayList<>(lines);
        all.addAll(ls);
        setLines(all);
    }
}
