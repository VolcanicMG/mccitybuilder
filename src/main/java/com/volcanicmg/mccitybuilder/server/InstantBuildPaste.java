package com.volcanicmg.mccitybuilder.server;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blockentities.interfaces.IBlueprintDataProviderBE;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.blocks.ModBlocks;
import com.ldtteam.structurize.management.Manager;
import com.ldtteam.structurize.operations.PlaceStructureOperation;
import com.ldtteam.structurize.placement.StructurePlacer;
import com.ldtteam.structurize.storage.StructurePacks;
import com.minecolonies.api.blocks.AbstractBlockHut;
import com.minecolonies.api.colony.IColony;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.buildings.IBuilding;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.api.util.ColonyUtils;
import com.minecolonies.api.util.Utils;
import com.volcanicmg.mccitybuilder.CityBuilder;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.PasteRules;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.GameMasterBlock;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import static com.volcanicmg.mccitybuilder.server.InstantBuild.*;
import static com.volcanicmg.mccitybuilder.server.InstantBuildBatch.*;
import static com.volcanicmg.mccitybuilder.server.InstantBuildClear.*;

/**
 * Pasting a request's blueprint: the paste itself, finishing a hut (schematic data, registration), the move step and the level-by-level blueprint.
 */
final class InstantBuildPaste {
    private InstantBuildPaste() {
    }

    /**
     * On the server thread with the blueprint loaded: re-checks everything (the player, permission, the building and
     * its level may have changed while it loaded), checks the footprint, places the hut for PLACE, then pastes.
     *
     * @return true when the paste was queued (its completion releases the busy marks)
     */
    static boolean start(ServerPlayer p, ServerLevel level, int colonyId, Request r, String pack, String path, RotationMirror rot, Blueprint bp, long stamp,
                                 CompoundTag cropFile) {
        IColony colony = IColonyManager.getInstance().getColonyByWorld(colonyId, level);
        if (colony == null || !p.isCreative() && !survivalOk(r) || p.isRemoved() || !allowed(colony, p, r.mode())) {
            reject(p, r, "player or colony changed");
            return false;
        }
        boolean placesHut = r.mode() == PLACE || r.mode() == MOVE, decoLike = r.mode() == DECO || r.mode() == DECO_REPAIR || r.mode() == DECO_ORDER || r.mode() == DECO_DELETE || r.mode() == DECO_MOVE || r.mode() == DECO_REMOVE_ORDER;
        IBuilding existing = colony.getServerBuildingManager().getBuilding(r.pos());
        if (placesHut ? existing != null : !decoLike && (existing == null || !levelOk(r, existing))) {
            reject(p, r, "building changed while loading");
            return false;
        }
        IBuilding source = r.mode() == MOVE ? colony.getServerBuildingManager().getBuilding(r.from()) : null;
        if (r.mode() == MOVE && (source == null || source.getBuildingLevel() != r.level() || source.hasParent() || !source.getChildren().isEmpty())) {
            reject(p, r, "the building to move changed while loading");
            return false;
        }
        // Removing / moving: only what City Builder itself placed or ordered here, as recorded (exact pack, path, anchor,
        // turn), or a decoration whose live controller at the anchor says exactly that (builders, the build tool).
        BuiltRecords records = BuiltRecords.of(level);
        boolean removes = r.mode() == DECO_DELETE || r.mode() == DECO_MOVE || r.mode() == DECO_REMOVE_ORDER;
        BlockPos recAt = r.mode() == DECO_MOVE ? r.from() : r.pos();
        int recRot = r.mode() == DECO_MOVE ? r.fromRot().ordinal() : rot.ordinal();
        Replace ng = r.mode() != DECO_DELETE ? replaceOf.get(r) : null;
        if (ng != null && !com.volcanicmg.mccitybuilder.planner.QueueOrder.mayTakeAnchor(ng.oldOrders.containsKey(r.pos()), ng.placed, ng.seq.getOrDefault(r, -1))) {
            // An earlier new piece was refused: the old order there stays, so nothing new goes on its anchor beside it.
            reject(p, r, "an earlier replacing piece was refused: the old order at " + r.pos().toShortString() + " stays");
            return false;
        }
        Replace og = r.mode() == DECO_DELETE ? replaceOf.get(r) : null;
        if (og != null && og.ordered) {
            // Builder modes: the new pieces' orders build over it; its record goes once every one of them was ordered.
            if (og.placed < og.pastes || !records.has(colonyId, pack, path, r.pos(), rot.ordinal())) {
                reject(p, r, "the replacing pieces were not all ordered (or no record): old piece kept " + path + " at " + r.pos().toShortString());
                keptOld(p, og, r.pos());
                og.oldOrders.remove(r.pos());
            } else {
                records.remove(colonyId, pack, path, r.pos(), rot.ordinal());
                settleOld(og, r.pos());
                // Builders build over what stands: what stood before the old piece can't come back on top of that.
                Snapshots.delete(level, Snapshots.decoKey(level, colonyId, pack, path, r.pos(), rot.ordinal()));
            }
            return false;
        }
        // A repair, too: only what City Builder or a builder put there.
        if ((removes || r.mode() == DECO_REPAIR) && !records.has(colonyId, pack, path, recAt, recRot) && !liveController(level, recAt, pack, path, recRot)) {
            reject(p, r, "not something City Builder built: " + pack + " " + path + " at " + recAt.toShortString());
            return false;
        }
        // A move's source footprint: the same blueprint as it stands there (rotated there first), locked and checked like the target's.
        // A move's old site is cleared against the blueprint as it is, not as the new paste marks what it keeps.
        Blueprint pristine = r.mode() == MOVE || r.mode() == DECO_MOVE ? copy(bp, level) : null;
        RotationMirror srcRot = null;
        BlockPos srcOrigin = null, srcFar = null;
        if (r.mode() == MOVE || r.mode() == DECO_MOVE) {
            srcRot = r.mode() == MOVE ? (source.getTileEntity() != null ? source.getTileEntity().getRotationMirror() : source.getRotationMirror()) : r.fromRot();
            bp.setRotationMirror(srcRot, level);
            srcOrigin = r.from().subtract(bp.getPrimaryBlockOffset());
            srcFar = srcOrigin.offset(bp.getSizeX() - 1, bp.getSizeY() - 1, bp.getSizeZ() - 1);
        }
        bp.setRotationMirror(rot, level);
        BlockPos offset = bp.getPrimaryBlockOffset(), origin = r.pos().subtract(offset);
        BlockPos far = origin.offset(bp.getSizeX() - 1, bp.getSizeY() - 1, bp.getSizeZ() - 1);
        if (srcOrigin != null && PasteRules.overlap(new int[]{srcOrigin.getX(), srcOrigin.getY(), srcOrigin.getZ(), srcFar.getX(), srcFar.getY(), srcFar.getZ()},
                new int[]{origin.getX(), origin.getY(), origin.getZ(), far.getX(), far.getY(), far.getZ()})) {
            reject(p, r, "the new footprint overlaps the old one");
            return false;
        }
        if (removes && touchesOthers(level, colony, srcOrigin != null ? srcOrigin : origin, srcOrigin != null ? srcFar : far)) {
            reject(p, r, "the footprint reaches a building, hut or storage");
            return false;
        }
        String hk = p.getUUID() + "|" + stamp;
        hold(level, p, r.mode(), hk, origin, far);
        if (srcOrigin != null) hold(level, p, r.mode(), hk, srcOrigin, srcFar);
        // Every chunk under the footprint must be loaded and owned by this colony (MineColonies' own rule); a survival
        // pick-up of an unbuilt hut only touches its hut block (inside the colony, checked above).
        if (!(r.mode() == REMOVE && r.level() == 0)) for (int cx = origin.getX() >> 4; cx <= far.getX() >> 4; cx++)
            for (int cz = origin.getZ() >> 4; cz <= far.getZ() >> 4; cz++)
                if (!level.hasChunk(cx, cz) || ColonyUtils.getOwningColony(level.getChunk(cx, cz)) != colonyId) {
                    reject(p, r, "footprint leaves the colony or isn't loaded at chunk " + cx + "," + cz);
                    return false;
                }
        List<String> chunks = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (int cx = origin.getX() >> 4; cx <= far.getX() >> 4; cx++)
            for (int cz = origin.getZ() >> 4; cz <= far.getZ() >> 4; cz++) chunks.add(level.dimension().location() + "|" + cx + "," + cz);
        if (srcOrigin != null)
            for (int cx = srcOrigin.getX() >> 4; cx <= srcFar.getX() >> 4; cx++)
                for (int cz = srcOrigin.getZ() >> 4; cz <= srcFar.getZ() >> 4; cz++) {
                    if (!level.hasChunk(cx, cz) || ColonyUtils.getOwningColony(level.getChunk(cx, cz)) != colonyId) {
                        reject(p, r, "the source leaves the colony or isn't loaded at chunk " + cx + "," + cz);
                        return false;
                    }
                    String c = level.dimension().location() + "|" + cx + "," + cz;
                    if (!chunks.contains(c)) chunks.add(c);
                }
        for (String c : chunks)
            if (busy(busyChunks, c, now)) {
                reject(p, r, "another paste is running over chunk " + c);
                return false;
            }
        BlockState anchor = bp.getBlockState(offset);
        if (r.mode() == DECO_DELETE) {
            // Replaced by a new joint: only a piece City Builder recorded, and only once the new pieces all stand.
            Replace g = replaceOf.get(r);
            if (g != null && (g.placed < g.pastes || !records.has(colonyId, pack, path, r.pos(), rot.ordinal()))) {
                reject(p, r, "the replacing pieces were not all placed (or no record): old piece kept " + path + " at " + r.pos().toShortString());
                keptOld(p, g, r.pos());
                g.oldOrders.remove(r.pos());
                return false;
            }
            String rk = PasteRules.recordKey(colonyId, pack, path, r.pos().getX(), r.pos().getY(), r.pos().getZ(), rot.ordinal());
            if (restoreOrDelete(p, r, level, colony, bp, origin, far, Snapshots.decoKey(level, colonyId, pack, path, r.pos(), rot.ordinal()), rk, null, true,
                    g == null ? null : g.boxes) >= 0) {
                records.remove(colonyId, pack, path, r.pos(), rot.ordinal());
                if (g != null) settleOld(g, r.pos());
            } else if (g != null) {
                keptOld(p, g, r.pos());
                g.oldOrders.remove(r.pos());
            }
            return false;
        }
        if (placesHut) {
            if (!(anchor.getBlock() instanceof AbstractBlockHut<?> hut) || !level.getBlockState(r.pos()).canBeReplaced()
                    || !colony.getServerBuildingManager().canPlaceAt(anchor.getBlock(), r.pos(), p)
                    || r.level() > hut.getBuildingEntry().produceBuilding(r.pos(), colony).getMaxBuildingLevel()) {
                reject(p, r, "cannot place " + path + " at " + r.pos().toShortString());
                return false;
            }
        }
        // Decorations go through here only without a hut anchor (huts use PLACE, which registers the building).
        if (decoLike && anchor.getBlock() instanceof AbstractBlockHut<?>) {
            reject(p, r, "decoration request with a hut anchor: " + path);
            return false;
        }
        if (r.mode() == CLEAN) return clean(p, r, level, colony, bp, origin, offset);
        if (r.mode() == REMOVE) return removeHut(p, r, level, colony, pack, path, rot, bp, origin, far);
        if (r.mode() == DECO_ORDER || r.mode() == DECO_REMOVE_ORDER) {
            // What MineColonies' DecorationBuildRequestMessage does (MANAGE_HUTS, one order per location), after our
            // footprint checks: the builder then gathers the materials and builds it.
            Replace rg = replaceOf.get(r);
            for (var wo : colony.getWorkManager().getWorkOrders().values())
                // An old piece's own order this batch replaces (cancelled once all new pieces are in) doesn't block its spot.
                if (wo.getLocation().equals(r.pos()) && (rg == null || !rg.oldOrders.containsValue(wo))) {
                    reject(p, r, "a work order is already at " + r.pos().toShortString());
                    return false;
                }
            // Road / wall pieces and removals count against the colony's cap, checked again here (queued batches may overshoot).
            if ((fromBatch.contains(r) || com.volcanicmg.mccitybuilder.planner.PieceSets.tool(path) != null || r.mode() == DECO_REMOVE_ORDER) && openPieceOrders(colony) >= MAX_OPEN_ORDERS) {
                reject(p, r, "too many open road / wall work orders in colony " + colony.getID());
                return false;
            }
            // A replacing piece: a builder can't keep storage or huts the way a paste does, so it never orders over them.
            if (rg != null && holdsHutOrStorage(level, origin, far)) {
                reject(p, r, "a replacing piece's footprint holds a hut or storage at " + r.pos().toShortString());
                return false;
            }
            // A removal only of what still stands there (an order that was cancelled left nothing to remove).
            if (r.mode() == DECO_REMOVE_ORDER && !mostlyThere(level, bp, origin)) {
                reject(p, r, "the decoration isn't standing at " + r.pos().toShortString());
                return false;
            }
            // A cropped straight: its file, for the builder to load (a creative paste only needed it in memory).
            if (cropFile != null)
                try {
                    Crops.store(cropFile, path);
                } catch (java.io.IOException ex) {
                    reject(p, r, "can't write crop " + path + ": " + ex.getMessage());
                    return false;
                }
            String[] split = path.split("/"), srcPath = r.path().replace('\\', '/').split("/");
            // The builder queue says what a replacing piece does ("T junction (replaces road)").
            String name = rg != null ? com.volcanicmg.mccitybuilder.planner.QueueOrder.replaceName(srcPath[srcPath.length - 1],
                    com.volcanicmg.mccitybuilder.planner.PieceSets.tool(r.path().replace('\\', '/')))
                    : org.apache.commons.lang3.text.WordUtils.capitalizeFully(split[split.length - 1].replace(".blueprint", ""));
            // What stands in the box now: a replacing order cancelled before the builder touched it left the old road.
            int[] before = rg != null ? ReplaceOrders.solids(level, bp, origin) : null;
            var order = com.minecolonies.core.colony.workorders.WorkOrderDecoration.create(
                    r.mode() == DECO_REMOVE_ORDER ? com.minecolonies.api.colony.workorders.WorkOrderType.REMOVE : com.minecolonies.api.colony.workorders.WorkOrderType.BUILD, pack, path,
                    name, r.pos(), rot, 0);
            order.setBlueprint(bp, level);
            // The chosen builder, as MineColonies' DecorationBuildRequestMessage does it: only a builder hut of this colony.
            if (builderOf(colony, r.builder()) != null) order.setClaimedBy(r.builder());
            colony.getWorkManager().addWorkOrder(order, false);
            if (r.mode() == DECO_REMOVE_ORDER) {
                records.remove(colonyId, pack, path, r.pos(), rot.ordinal());
                // A builder takes it down its own way: what stood before can't come back on top of that.
                Snapshots.delete(level, Snapshots.decoKey(level, colonyId, pack, path, r.pos(), rot.ordinal()));
            } else {
                records.add(colonyId, pack, path, r.pos(), rot.ordinal(), new int[]{origin.getX(), origin.getY(), origin.getZ(), far.getX(), far.getY(), far.getZ()}, p.getUUID());
                if (fromBatch.contains(r)) records.markPiece(colonyId, pack, path, r.pos(), rot.ordinal());
                // A builder builds it over whatever stands then: an older snapshot of this spot no longer holds.
                Snapshots.delete(level, Snapshots.decoKey(level, colonyId, pack, path, r.pos(), rot.ordinal()));
                // A replacing piece counts only once its order is really in the colony (MineColonies may drop it).
                if (rg != null && colony.getWorkManager().getWorkOrder(order.getID()) != null) {
                    rg.placed++;
                    ReplaceOrders.track(level, colonyId, order.getID(), pack, path, r.pos(), rot.ordinal(), origin, far, before, p.getUUID(),
                            builderOf(colony, r.builder()) != null ? r.builder() : BlockPos.ZERO, name);
                }
            }
            done(p);
            return false;
        }
        // Entities holding items (item frames, armour stands, chest carts...): their blocks and supports stay.
        java.util.Set<BlockPos> entityKept = entityProtected(level, origin, far);
        // Decide every position first; nothing in the world changes until all of it is allowed.
        List<BlockPos> dataPos = new ArrayList<>();
        List<CompoundTag> data = new ArrayList<>();
        CompoundTag[][][] tes = bp.getTileEntities();
        short[][][] st = bp.getStructure();
        BlockState[] palette = bp.getPalette();
        List<BlockPos> skip = new ArrayList<>();
        java.util.Set<Long> placeChecked = new java.util.HashSet<>();
        java.util.Set<BlockPos> keptCells = new java.util.HashSet<>();
        int kept = 0;
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockPos local = new BlockPos(x, y, z), world = origin.offset(local);
                    if (tes[y][z][x] != null && tes[y][z][x].contains("blueprintDataProvider")) {
                        dataPos.add(local);
                        data.add(tes[y][z][x].copy());
                    }
                    BlockState want = palette[st[y][z][x]], have = level.getBlockState(world);
                    PasteRules.Action a = PasteRules.decide(placesHut && local.equals(offset), have.equals(want), isProtected(level, world, have));
                    if (a == PasteRules.Action.PLACE && entityKept.contains(world)) a = PasteRules.Action.KEEP;
                    // Command, structure and jigsaw blocks are never pasted from a blueprint.
                    if (a == PasteRules.Action.PLACE && want.getBlock() instanceof GameMasterBlock) a = PasteRules.Action.SKIP;
                    // Block entity data only ops may set (signs, spawners...): the block is placed without it.
                    if (a == PasteRules.Action.PLACE && tes[y][z][x] != null && !p.canUseGameMasterBlocks() && opOnly(world, want)) tes[y][z][x] = null;
                    if (a == PasteRules.Action.PLACE && !have.isAir() && NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, world, have, p)).isCanceled()) {
                        reject(p, r, "a claim or protection refused breaking " + world.toShortString());
                        return false;
                    }
                    // Placing into air: one place event per chunk (claims are per chunk or area; not one per block).
                    if (a == PasteRules.Action.PLACE && have.isAir() && !want.isAir() && placeChecked.add(net.minecraft.world.level.ChunkPos.asLong(world.getX() >> 4, world.getZ() >> 4))
                            && NeoForge.EVENT_BUS.post(new BlockEvent.EntityPlaceEvent(BlockSnapshot.create(level.dimension(), level, world), have, p)).isCanceled()) {
                        reject(p, r, "a claim or protection refused placing at " + world.toShortString());
                        return false;
                    }
                    // Cells the paste leaves as they are aren't the snapshot's to put back: a substitution, a kept one
                    // (the hut block itself it does place). A decoration's block that already stood there is part of it.
                    if (want.getBlock() == ModBlocks.blockSubstitution.get() || a != PasteRules.Action.PLACE && !(placesHut && local.equals(offset))
                            && (placesHut || !have.equals(want)))
                        keptCells.add(world);
                    if (a == PasteRules.Action.PLACE) continue;
                    if (a == PasteRules.Action.KEEP) kept++;
                    skip.add(local);
                    tes[y][z][x] = null;
                }
        // A pasted crop's file: its removal must find the crop as built even after its straight changes.
        if (cropFile != null && (r.mode() == DECO || r.mode() == DECO_REPAIR))
            try {
                Crops.store(cropFile, path);
            } catch (java.io.IOException ex) {
                reject(p, r, "can't write crop " + path + ": " + ex.getMessage());
                return false;
            }
        // What stands there now, for a later delete or move to put back (huts by building position).
        // A repair keeps whatever snapshot there is (what stood there now is the damaged decoration itself).
        String snapKey = placesHut ? Snapshots.hutKey(level, colonyId, r.pos()) : r.mode() == DECO || r.mode() == DECO_MOVE
                ? Snapshots.decoKey(level, colonyId, pack, path, r.pos(), rot.ordinal()) : null;
        // The same decoration pasted again where it stands keeps the snapshot of what stood before it the first time.
        if (snapKey != null && !(Snapshots.exists(level, snapKey) && (placesHut ? existing != null : records.has(colonyId, pack, path, r.pos(), rot.ordinal()))))
            Snapshots.take(level, snapKey, origin, far, keptCells);
        if (placesHut) {
            BlockState previous = level.getBlockState(r.pos());
            level.setBlockAndUpdate(r.pos(), anchor);
            ((AbstractBlockHut<?>) anchor.getBlock()).onBlockPlacedByBuildTool(level, r.pos(), anchor, p, null, rot, pack, path);
            if (colony.getServerBuildingManager().getBuilding(r.pos()) == null) {
                // No stray hut: put back what was there.
                level.setBlockAndUpdate(r.pos(), previous);
                Snapshots.delete(level, snapKey);
                reject(p, r, "no building after placing at " + r.pos().toShortString());
                return false;
            }
        }
        for (String c : chunks) busyChunks.put(c, now);
        // Structurize's substitution block = "leave the world block" under fancy placement.
        BlockState leave = ModBlocks.blockSubstitution.get().defaultBlockState();
        for (BlockPos local : skip) bp.addBlockState(local, leave);
        bp.setCachePrimaryOffset(offset);
        if (r.mode() == UPGRADE || r.mode() == REPAIR) {
            // The paste does the job: any queued work order for this building is cancelled the way MineColonies does.
            for (var wo : new ArrayList<>(colony.getWorkManager().getWorkOrders().values()))
                if (wo.getLocation().equals(r.pos())) colony.getWorkManager().removeWorkOrder(wo.getID());
        }
        final RotationMirror fSrcRot = srcRot;
        final BlockPos fSrcOrigin = srcOrigin, fSrcFar = srcFar;
        final String fPack = pack, fPath = path;
        Handler handler = new Handler(level, r.pos(), bp, rot, () -> {
            try {
                if (r.mode() != DECO && r.mode() != DECO_REPAIR && r.mode() != DECO_MOVE) finish(level, colonyId, r, bp, origin, offset, dataPos, data);
                if (r.mode() == DECO || r.mode() == DECO_REPAIR || r.mode() == DECO_MOVE) {
                    // A moved record stays its placer's.
                    java.util.UUID owner = r.mode() == DECO_MOVE ? records.owner(colonyId, fPack, fPath, r.from(), r.fromRot().ordinal()) : null;
                    records.add(colonyId, fPack, fPath, r.pos(), rot.ordinal(), new int[]{origin.getX(), origin.getY(), origin.getZ(), far.getX(), far.getY(), far.getZ()},
                            owner != null ? owner : p.getUUID());
                    Replace g = replaceOf.get(r);
                    if (g != null) {
                        g.placed++;
                        g.boxes.add(new int[]{origin.getX(), origin.getY(), origin.getZ(), far.getX(), far.getY(), far.getZ()});
                    }
                }
                if (r.mode() == MOVE || r.mode() == DECO_MOVE) {
                    moveFinish(p, level, colonyId, r, fSrcRot, fSrcOrigin, fSrcFar, pristine, fPack, fPath);
                    if (r.mode() == DECO_MOVE) records.remove(colonyId, fPack, fPath, r.from(), r.fromRot().ordinal());
                }
            } finally {
                pastes.remove(p.getUUID());
                // Before the release: it starts the batch's next piece, at once when its blueprint is loaded already.
                chunks.forEach(c -> busyChunks.remove(c, now));
                release(p, level, r, stamp);
            }
        });
        PlaceStructureOperation op = new PlaceStructureOperation(new StructurePlacer(handler), p);
        pastes.put(p.getUUID(), () -> {
            if (queued(op)) return;
            chunks.forEach(c -> busyChunks.remove(c, now));
            release(p, level, r, stamp);
        });
        Manager.addToQueue(op);
        done(p);
        if (kept > 0) p.displayClientMessage(Component.translatable("mccitybuilder.kept_storage", kept), false);
        return true;
    }

    // MineColonies before the blueprint argument (1.1.1285...): onUpgradeComplete(int); null on newer ones.
    private static final java.lang.invoke.MethodHandle UPGRADE_OLD = oldUpgrade();

    private static java.lang.invoke.MethodHandle oldUpgrade() {
        try {
            IBuilding.class.getMethod("onUpgradeComplete", Blueprint.class, int.class);
            return null;
        } catch (NoSuchMethodException e) {
            try {
                return java.lang.invoke.MethodHandles.publicLookup().findVirtual(IBuilding.class, "onUpgradeComplete",
                        java.lang.invoke.MethodType.methodType(void.class, int.class));
            } catch (ReflectiveOperationException x) {
                throw new IllegalStateException("CityBuilder: this MineColonies has no IBuilding.onUpgradeComplete", x);
            }
        }
    }

    /** {@code onUpgradeComplete} on any supported MineColonies (the direct call only links where it exists). */
    private static void upgradeComplete(IBuilding b, Blueprint bp, int level) {
        if (UPGRADE_OLD == null) {
            b.onUpgradeComplete(bp, level);
            return;
        }
        try {
            UPGRADE_OLD.invoke(b, level);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    /**
     * After the paste, what a builder's finished work order does: the blueprint's schematic data goes to the hut's
     * block entity ({@code readSchematicDataFromNBT} → {@code upgradeBuildingLevelToSchematicData}: corners, level,
     * {@code onUpgradeComplete}), then every block in the footprint is registered with the building (racks, beds...).
     */
    private static void finish(ServerLevel level, int colonyId, Request r, Blueprint bp, BlockPos origin, BlockPos offset, List<BlockPos> dataPos, List<CompoundTag> data) {
        IColony colony = IColonyManager.getInstance().getColonyByWorld(colonyId, level);
        IBuilding b = colony == null ? null : colony.getServerBuildingManager().getBuilding(r.pos());
        if (b == null) return;
        for (int i = 0; i < dataPos.size(); i++) {
            BlockPos tePos = origin.offset(dataPos.get(i));
            if (!(level.getBlockEntity(tePos) instanceof IBlueprintDataProviderBE be)) continue;
            CompoundTag tag = data.get(i).getCompound("blueprintDataProvider");
            tag.putString("pack", bp.getPackName());
            if (dataPos.get(i).equals(offset))
                tag.putString("path", StructurePacks.getStructurePack(bp.getPackName()).getSubPath(Utils.resolvePath(bp.getFilePath(), tag.getString("schematicName"))) + ".blueprint");
            be.readSchematicDataFromNBT(data.get(i));
            level.getChunkSource().blockChanged(tePos);
            ((BlockEntity) be).setChanged();
        }
        // No schematic data on the hut (custom packs): the builder's own fallback.
        if (r.mode() != REPAIR && b.getBuildingLevel() < r.level()) {
            upgradeComplete(b, bp, r.level());
            b.setBuildingLevel(r.level());
        }
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < bp.getSizeZ(); z++)
                for (int x = 0; x < bp.getSizeX(); x++) {
                    BlockPos w = origin.offset(x, y, z);
                    BlockState s = level.getBlockState(w);
                    if (!s.isAir()) b.registerBlockPosition(s, w, level);
                }
        b.markDirty();
    }

    /**
     * After the new building (or decoration) stands: every container of the old footprint is emptied into the
     * container at the same blueprint-relative position of the new one (the hut's inventory into the new hut's),
     * what has no place goes to the new hut, then the player, then is dropped at the player (never voided); the
     * building's citizens move to the same modules of the new building and its custom name comes along; then the
     * old building is retired ({@code destroy}) and the old blocks that still match the old blueprint are removed
     * (containers now empty included; storage with contents, huts and entity supports stay).
     */
    private static void moveFinish(ServerPlayer p, ServerLevel level, int colonyId, Request r, RotationMirror srcRot, BlockPos srcOrigin, BlockPos srcFar, Blueprint bp,
                                   String pack, String path) {
        IColony colony = IColonyManager.getInstance().getColonyByWorld(colonyId, level);
        IBuilding old = colony == null || r.mode() != MOVE ? null : colony.getServerBuildingManager().getBuilding(r.from());
        IBuilding nu = colony == null || r.mode() != MOVE ? null : colony.getServerBuildingManager().getBuilding(r.pos());
        if (r.mode() == MOVE && (colony == null || old == null || nu == null)) {
            CityBuilder.LOGGER.warn("CityBuilder: move from {} to {}: building missing after the paste; nothing retired", r.from(), r.pos());
            return;
        }
        RotationMirror oldRot = r.mode() == MOVE ? (old.getTileEntity() != null ? old.getTileEntity().getRotationMirror() : old.getRotationMirror()) : r.fromRot();
        RotationMirror diff = oldRot.calcDifferenceTowards(r.rot());
        if (!oldRot.add(diff).equals(r.rot())) diff = r.rot().calcDifferenceTowards(oldRot);
        // Containers first (the hut's own inventory is a container block entity too, mapped to the new hut). A hut
        // takes only its own: the hut block and the containers registered with it (others' storage in the box stays).
        java.util.Set<BlockPos> own = r.mode() == MOVE ? new java.util.HashSet<>(old.getContainers()) : null;
        if (own != null) own.add(r.from());
        int containers = 0, toPlayer = 0;
        List<ItemStack> spare = new ArrayList<>();
        for (int y = srcOrigin.getY(); y <= srcFar.getY(); y++)
            for (int z = srcOrigin.getZ(); z <= srcFar.getZ(); z++)
                for (int x = srcOrigin.getX(); x <= srcFar.getX(); x++) {
                    BlockPos w = new BlockPos(x, y, z);
                    if (own != null && !own.contains(w)) continue;
                    IItemHandler from = handlerAt(level, w);
                    if (from == null || from.getSlots() == 0) continue;
                    BlockPos target = r.pos().offset(diff.applyToPos(w.subtract(r.from())));
                    IItemHandler to = handlerAt(level, target);
                    boolean any = false;
                    for (int i = 0; i < from.getSlots(); i++) {
                        ItemStack st = from.extractItem(i, Integer.MAX_VALUE, false);
                        if (st.isEmpty()) continue;
                        any = true;
                        ItemStack left;
                        try {
                            left = to == null ? st : ItemHandlerHelper.insertItem(to, st, false);
                        } catch (RuntimeException ex) {
                            // A modded handler that throws never swallows the stack in hand.
                            CityBuilder.LOGGER.warn("CityBuilder: container at {} refused a stack: {}", target, ex.toString());
                            left = st;
                        }
                        if (!left.isEmpty()) spare.add(left);
                    }
                    if (any) containers++;
                }
        // What found no container: the new hut's inventory, the player's, the ground at the player.
        IItemHandler hut = r.mode() == MOVE ? handlerAt(level, r.pos()) : null;
        for (ItemStack st : spare) {
            ItemStack left;
            try {
                left = hut == null ? st : ItemHandlerHelper.insertItem(hut, st, false);
            } catch (RuntimeException ex) {
                left = st;
            }
            if (left.isEmpty()) continue;
            toPlayer++;
            give(p, left);
        }
        if (r.mode() == MOVE) {
            // Citizens: each assigning module of the old building hands its citizens to the same module of the new one.
            List<com.minecolonies.api.colony.buildings.modules.IAssignsCitizen> oldModules = old.getModulesByType(com.minecolonies.api.colony.buildings.modules.IAssignsCitizen.class),
                    newModules = nu.getModulesByType(com.minecolonies.api.colony.buildings.modules.IAssignsCitizen.class);
            for (int m = 0; m < oldModules.size(); m++) {
                var om = oldModules.get(m);
                com.minecolonies.api.colony.buildings.modules.IAssignsCitizen nm = null;
                for (var cand : newModules) if (cand.getClass() == om.getClass() && newModules.indexOf(cand) >= m) {
                    nm = cand;
                    break;
                }
                for (var c : new ArrayList<>(om.getAssignedCitizen())) {
                    om.removeCitizen(c);
                    if (nm != null) nm.assignCitizen(c);
                }
            }
            String name = old.getCustomName();
            if (name != null && !name.isEmpty()) nu.setCustomBuildingName(name);
            old.destroy();
            if (level.getBlockState(r.from()).getBlock() instanceof AbstractBlockHut<?>) level.removeBlock(r.from(), false);
        }
        // The old site: the blueprint turned as it stood there (the paste is done with it); back as it was before it
        // stood there when a snapshot exists.
        bp.setRotationMirror(srcRot, level);
        // A hut built up level by level stands as all of its levels: what a higher level leaves as it was (its
        // placeholders) is still the lower levels' blocks, so the old site is cleared against all of them.
        if (r.mode() == MOVE) {
            Blueprint all = levels(level, pack, path, r.level(), srcRot, bp);
            if (all != bp) {
                bp = all;
                srcOrigin = r.from().subtract(bp.getPrimaryBlockOffset());
                srcFar = srcOrigin.offset(bp.getSizeX() - 1, bp.getSizeY() - 1, bp.getSizeZ() - 1);
            }
        }
        String rk = r.mode() == DECO_MOVE ? PasteRules.recordKey(colonyId, pack, path, r.from().getX(), r.from().getY(), r.from().getZ(), r.fromRot().ordinal()) : "";
        String sk = r.mode() == MOVE ? Snapshots.hutKey(level, colonyId, r.from()) : Snapshots.decoKey(level, colonyId, pack, path, r.from(), r.fromRot().ordinal());
        int removed = restoreOrDelete(p, r, level, colony, bp, srcOrigin, srcFar, sk, rk, r.mode() == MOVE ? r.from() : null, false);
        p.displayClientMessage(Component.translatable(r.mode() == MOVE ? "mccitybuilder.moved" : "mccitybuilder.deco_moved", containers, toPlayer, Math.max(0, removed)), false);
        // A claim refusing the clean-up after the move is done: the move stands, the old site is partly kept.
        if (removed < 0) p.displayClientMessage(Component.translatable("mccitybuilder.moved_kept"), false);
        if (r.mode() == MOVE) nu.markDirty();
    }

    /**
     * @param top the hut's blueprint at {@code upTo}, turned {@code rot}
     * @return levels 1 to {@code upTo} of a hut's blueprint as one, turned {@code rot}, in the top level's box (what
     * the move checked and locked): per cell the highest level's block or air, a lower level's where a higher one
     * leaves the world as it is (a placeholder); anchored at the hut block. {@code top} itself for a level 1 hut or
     * when a level's file is missing.
     */
    static Blueprint levels(ServerLevel level, String pack, String path, int upTo, RotationMirror rot, Blueprint top) {
        if (upTo <= 1) return top;
        List<Blueprint> bps = new ArrayList<>();
        for (int l = 1; l < upTo; l++) {
            String lp = HutCatalog.levelPath(path, l);
            // ponytail: loaded on the server thread at the end of a move (a few small files); load ahead if moves get big.
            Blueprint b = lp == null ? null : StructurePacks.getBlueprint(pack, lp, true, level.registryAccess());
            if (b == null) return top;
            b.setRotationMirror(rot, level);
            bps.add(b);
        }
        bps.add(top);
        // The top level's box around the hut block: what the move checked and locked (lower levels outside it stay).
        BlockPos to = top.getPrimaryBlockOffset();
        int[] lo = {-to.getX(), -to.getY(), -to.getZ()};
        Blueprint out = new Blueprint((short) top.getSizeX(), top.getSizeY(), (short) top.getSizeZ(), level.registryAccess());
        for (Blueprint b : bps) {
            BlockPos o = b.getPrimaryBlockOffset();
            short[][][] st = b.getStructure();
            BlockState[] pal = b.getPalette();
            for (int y = 0; y < b.getSizeY(); y++)
                for (int z = 0; z < b.getSizeZ(); z++)
                    for (int x = 0; x < b.getSizeX(); x++) {
                        BlockState want = pal[st[y][z][x]];
                        // Only "leave as is" lets a lower level show through; a ground or fluid fill is what this level put there.
                        if (want.getBlock() == ModBlocks.blockSubstitution.get() || want.getBlock() == com.minecolonies.api.blocks.ModBlocks.blockWayPoint) continue;
                        BlockPos at = new BlockPos(x - o.getX() - lo[0], y - o.getY() - lo[1], z - o.getZ() - lo[2]);
                        if (at.getX() < 0 || at.getY() < 0 || at.getZ() < 0 || at.getX() >= out.getSizeX() || at.getY() >= out.getSizeY() || at.getZ() >= out.getSizeZ()) continue;
                        // A higher level's air cleared it: whatever stands there now isn't the hut's.
                        out.addBlockState(at, want);
                    }
        }
        out.setCachePrimaryOffset(new BlockPos(-lo[0], -lo[1], -lo[2]));
        return out;
    }

    /** @return an unturned copy of an unturned blueprint (its own block and entity arrays) */
    static Blueprint copy(Blueprint bp, ServerLevel level) {
        Blueprint c = com.ldtteam.structurize.blueprints.v1.BlueprintUtil.readBlueprintFromNBT(com.ldtteam.structurize.blueprints.v1.BlueprintUtil.writeBlueprintToNBT(bp).copy(), level.registryAccess());
        c.setPackName(bp.getPackName());
        if (bp.getFilePath() != null) c.setFilePath(bp.getFilePath());
        if (bp.getFileName() != null) c.setFileName(bp.getFileName());
        return c;
    }
}
