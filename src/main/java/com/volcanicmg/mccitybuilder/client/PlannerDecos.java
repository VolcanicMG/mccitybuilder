package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.BlueprintTagUtils;
import com.ldtteam.structurize.network.messages.BuildToolPlacementMessage;
import com.ldtteam.structurize.storage.rendering.RenderingCache;
import com.ldtteam.structurize.storage.rendering.types.BlueprintPreviewData;
import com.minecolonies.api.colony.IColonyManager;
import com.minecolonies.api.colony.IColonyView;
import com.minecolonies.api.colony.buildings.views.IBuildingView;
import com.minecolonies.api.colony.permissions.Action;
import com.minecolonies.core.network.messages.server.colony.building.BuildRequestMessage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.Config;
import com.volcanicmg.mccitybuilder.planner.CameraMath;
import com.volcanicmg.mccitybuilder.planner.ColonyGeometry;
import com.volcanicmg.mccitybuilder.planner.DroneCamera;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes;
import com.volcanicmg.mccitybuilder.planner.PlacementState;
import com.volcanicmg.mccitybuilder.planner.CameraRig;
import com.volcanicmg.mccitybuilder.planner.Columns;
import com.volcanicmg.mccitybuilder.server.FreeMaterials;
import com.volcanicmg.mccitybuilder.server.InstantBuild;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import static com.volcanicmg.mccitybuilder.client.PlannerCamera.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBorder.*;
import static com.volcanicmg.mccitybuilder.client.PlannerPlacing.*;
import static com.volcanicmg.mccitybuilder.client.Planner.*;
import static com.volcanicmg.mccitybuilder.client.PlannerCamera.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBorder.*;
import static com.volcanicmg.mccitybuilder.client.PlannerPlacing.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBuilders.*;

/**
 * The client's copy of the colony's decorations and other players' pieces: sync, the placed-pieces cache and what each segment owns.
 */
final class PlannerDecos {
    private PlannerDecos() {
    }

    // "path|x|y|z" of this player's built line pieces, for builtVersion.
    static java.util.Set<String> linePieces = java.util.Set.of();
    static int linePiecesFor = -1;

    /**
     * @return true for a road / wall piece: one in MineColonies' road / wall folders (as before 0.3), or a piece of
     * this player's built lines in a folder detection or the set-up made a set. A decoration standing on its own in
     * such a folder stays a decoration (removed, moved and lifted as one).
     */
    static boolean linePiece(String pack, String path, BlockPos pos) {
        String base = com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops.cropBase(path);
        if (com.volcanicmg.mccitybuilder.planner.PieceSets.mineColoniesTool(base) != null) return true;
        if (PieceCatalog.toolOf(pack, base) == null) return false;
        if (linePiecesFor != PlanView.builtVersion * 31 + PieceCatalog.setupVersion) {
            java.util.Set<String> s = new java.util.HashSet<>();
            for (var ps : PlanView.builtPieces.values()) for (var b : ps) s.add(b.path() + "|" + b.ax() + "|" + b.ay() + "|" + b.az());
            linePieces = s;
            linePiecesFor = PlanView.builtVersion * 31 + PieceCatalog.setupVersion;
        }
        return linePieces.contains(path + "|" + pos.getX() + "|" + pos.getY() + "|" + pos.getZ());
    }
    // The server's records per "dimension|colony id" (kept across planner sessions; a reopen's query may be rate limited).
    static final java.util.Map<String, java.util.List<Deco>> syncedDecos = new java.util.HashMap<>();
    // Bumped per received page: what is derived from the records below is worked out again only then.
    static int decosVersion;
    // Derived, with the inputs they were worked out for: others' pieces, all decorations, and pieces as placed.
    static java.util.List<Deco> others = java.util.List.of(), allDecos = java.util.List.of();
    static Object othersFor, decosFor;
    static final java.util.Map<Deco, PieceCatalog.Placed> placedCache = new java.util.HashMap<>();
    // Who placed each synced record (missing: unknown, recorded before owners were kept).
    static final java.util.Map<Deco, java.util.UUID> owners = new java.util.HashMap<>();

    /** Logout: colony ids repeat across worlds and servers. */
    static void clearDecos() {
        syncedDecos.clear();
        placedCache.clear();
        owners.clear();
        decosVersion++;
    }

    static java.util.List<Deco> synced() {
        Minecraft mc = Minecraft.getInstance();
        return colony == null || mc.level == null ? java.util.List.of() : syncedDecos.getOrDefault(mc.level.dimension().location() + "|" + colony.getID(), java.util.List.of());
    }
    static java.util.List<Deco> controllerDecos = java.util.List.of();
    /** A page of the server's records for a colony (stored even while the planner is closed); page 0 starts over. */
    static void onDecos(com.volcanicmg.mccitybuilder.server.DecoSync.Decos d) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        String key = mc.level.dimension().location() + "|" + d.colony();
        // Page 0 replaces the colony's list, and its old records' owners go with it.
        if (d.page() == 0 && syncedDecos.get(key) != null) syncedDecos.get(key).forEach(owners::remove);
        java.util.List<Deco> out = d.page() == 0 ? new java.util.ArrayList<>() : syncedDecos.computeIfAbsent(key, k -> new java.util.ArrayList<>());
        for (int i = 0; i < d.recs().size(); i++) {
            var r = d.recs().get(i);
            Deco dc = new Deco(r.pack(), r.path(), new BlockPos(r.x(), r.y(), r.z()), r.rot());
            out.add(dc);
            java.util.UUID o = i < d.owners().size() ? d.owners().get(i) : null;
            if (o != null) owners.put(dc, o);
            else owners.remove(dc);
        }
        syncedDecos.put(key, out);
        decosVersion++;
        if (active && colony != null && d.colony() == colony.getID()) {
            refreshDecos();
            PlanView.relayout();
        }
    }

    /**
     * @return the colony's recorded road / wall pieces that aren't in this player's plan's built segments: other
     * players' ({@link #own} false, drawn grey) and this player's own the plan lost (adopted: fixed, removable, not
     * drawn); both are clash-checked and selectable
     */
    static java.util.List<Deco> otherPieces() {
        if (colony == null) return java.util.List.of();
        // Worked out again only for new pages, another colony, or a change in this player's built segments.
        var built = PlanView.builtPieces;
        Minecraft mc = Minecraft.getInstance();
        java.util.List<Object> now = java.util.List.of(decosVersion, colony.getID(), String.valueOf(mc.level == null ? null : mc.level.dimension()), PlanView.builtVersion,
                PieceCatalog.setupVersion);
        if (now.equals(othersFor)) return others;
        java.util.Set<String> mine = new java.util.HashSet<>();
        for (var ps : built.values()) for (var b : ps) mine.add(b.path() + "|" + b.ax() + "|" + b.ay() + "|" + b.az());
        java.util.List<Deco> out = new java.util.ArrayList<>();
        for (Deco d : synced())
            if (d.piece() && !mine.contains(d.path() + "|" + d.pos().getX() + "|" + d.pos().getY() + "|" + d.pos().getZ())) out.add(d);
        placedCache.keySet().retainAll(new java.util.HashSet<>(out));
        others = out;
        othersFor = now;
        return out;
    }

    /** @return another player's piece as it stands (kept until its record goes), or null while its blueprint loads */
    static PieceCatalog.Placed placed(Deco d) {
        PieceCatalog.Placed p = placedCache.get(d);
        if (p == null && turns(d.rot()) >= 0) {
            p = PieceCatalog.synced(d.pack(), d.path(), d.pos(), turns(d.rot()));
            if (p != null) placedCache.put(d, p);
        }
        return p;
    }

    /**
     * @return true for a record this player placed (theirs even when their plan lost it: never drawn as someone
     * else's), or an unknown one in singleplayer; an unknown one on a server counts as someone else's
     */
    static boolean own(Deco d) {
        Minecraft mc = Minecraft.getInstance();
        java.util.UUID o = owners.get(d);
        return o == null ? mc.hasSingleplayerServer() : mc.player != null && o.equals(mc.player.getUUID());
    }

    /** @return a piece's orientation for its RotationMirror ordinal (4-7 mirrored, as {@link PieceCatalog#rotation} makes them), or -1 */
    static int turns(int rot) {
        for (int t : com.volcanicmg.mccitybuilder.planner.PieceLayout.ORIENTS) if (PieceCatalog.rotation(t).ordinal() == rot) return t;
        return -1;
    }

    /** Re-reads the decoration controllers in the colony's loaded chunks; a selection that is gone is dropped. */
    static void refreshDecos() {
        Minecraft mc = Minecraft.getInstance();
        java.util.List<Deco> out = new java.util.ArrayList<>();
        for (long c : claimed) {
            var chunk = mc.level.getChunkSource().getChunk(ColonyGeometry.chunkX(c), ColonyGeometry.chunkZ(c), false);
            if (chunk == null) continue;
            for (var be : chunk.getBlockEntities().values())
                if (be instanceof com.minecolonies.core.tileentities.TileEntityDecorationController d && d.getPackName() != null && !d.getPackName().isEmpty()
                        && d.getBlueprintPath() != null && d.getRotationMirror() != null) {
                    String path = com.volcanicmg.mccitybuilder.planner.PasteRules.cleanPath(d.getBlueprintPath());
                    if (path.endsWith(".blueprint") && !linePiece(d.getPackName(), path, be.getBlockPos()))
                        out.add(new Deco(d.getPackName(), path, be.getBlockPos().immutable(), d.getRotationMirror().ordinal()));
                }
        }
        controllerDecos = out;
        if (selectedDeco != null && !decos().contains(selectedDeco)) selectedDeco = null;
    }

    /** @return the colony's known decorations, one per anchor (a server record wins over a controller) */
    static java.util.Collection<Deco> decos() {
        java.util.List<Deco> os = otherPieces();
        java.util.List<Object> now = java.util.Arrays.asList(System.identityHashCode(os), System.identityHashCode(controllerDecos), decosVersion, PieceCatalog.setupVersion);
        if (now.equals(decosFor)) return allDecos;
        java.util.Map<BlockPos, Deco> by = new java.util.LinkedHashMap<>();
        for (Deco d : controllerDecos) by.put(d.pos(), d);
        for (Deco d : synced()) if (!d.piece()) by.put(d.pos(), d);
        for (Deco d : os) by.put(d.pos(), d);
        allDecos = java.util.List.copyOf(by.values());
        decosFor = now;
        return allDecos;
    }
}
