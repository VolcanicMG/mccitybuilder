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
import static com.volcanicmg.mccitybuilder.client.Planner.*;
import static com.volcanicmg.mccitybuilder.client.PlannerCamera.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBorder.*;
import static com.volcanicmg.mccitybuilder.client.PlannerDecos.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBuilders.*;

/**
 * Placing a hut, decoration or single piece: the ghost and its Structurize preview, rotation / mirror, the ground snap and the validity check.
 */
final class PlannerPlacing {
    private PlannerPlacing() {
    }

    // Placing: the hut, its blueprint, rotation/mirror, the ghost (follow / adjust state), why it is invalid.
    static Block placing;
    static Blueprints.Hut placingHut;
    // A decoration being placed instead of a hut (placing is then null).
    static Blueprints.Hut deco;
    // Creative: the level the paste builds (survival always starts at 1).
    static int placingLevel = 1;
    // Which of the hut's alternative designs the ghost uses (Blueprints.alts index).
    static int placingAlt;
    static RotationMirror rotation = RotationMirror.NONE;
    static PlacementState place = new PlacementState();
    static String invalidReason;
    static void startPlacing(Block hut) {
        // A move in progress ends with any new placement (startMove / startMoveDeco set theirs again after).
        moving = null;
        movingDeco = null;
        placing = hut;
        deco = null;
        placingHut = null;
        placingLevel = 1;
        placingAlt = 0;
        rotation = RotationMirror.NONE;
        place = new PlacementState();
        selected = null;
        selectedDeco = null;
    }

    /** Creative: switches the ghost to another level of the same hut, keeping its spot. */
    static void setPlacingLevel(int level) {
        if (placing == null || level == placingLevel) return;
        placingLevel = level;
        placingHut = null;
        RenderingCache.removeBlueprint(PREVIEW_KEY);
    }

    /** Switches the ghost to another design of the same hut, keeping its spot (the level clamps to the design's). */
    static void setPlacingAlt(int alt) {
        if (placing == null || alt == placingAlt) return;
        placingAlt = alt;
        Blueprints.Hut one = Blueprints.alt(PlannerScreen.pack(), placing, alt);
        if (one != null) placingLevel = Math.min(placingLevel, Blueprints.maxLevel(one));
        placingHut = null;
        RenderingCache.removeBlueprint(PREVIEW_KEY);
    }

    /** Starts placing a decoration (any non-hut blueprint of the style pack). */
    static void startPlacingDeco(Blueprints.Hut d) {
        startPlacing(null);
        deco = d;
        placingHut = d;
    }

    // The Single piece tool: the picked piece {pack, path} (its ghost follows the cursor, each click plans one), and
    // the face its ghost snapped flush to this frame {x0, y0, z0, x1, y1, z1}, or null (free: Alt, or nothing near).
    static String[] single;
    static double[] singleFace;

    /** Starts the Single piece tool with a set's piece: decoration placement that plans one per click and stays picked. */
    static void startPlacingSingle(String pack, String path) {
        startPlacing(null);
        single = new String[]{pack, path};
    }

    /** @return true while a hut or a decoration ghost is out */
    static boolean isPlacing() {
        return placing != null || deco != null || single != null;
    }

    /** @return the name of what is being placed (hut block name or decoration file name) */
    static String placingName() {
        if (single != null) return single[1].substring(single[1].lastIndexOf('/') + 1).replace(".blueprint", "");
        return deco != null ? deco.blueprint().getFileName() : placing != null ? placing.getName().getString() : "";
    }

    /** Single piece tool: plans the ghost where it is (one undo step); the piece stays picked. @return false while it loads */
    static boolean placeSingle() {
        BlockPos at = anchor();
        if (single == null || placingHut == null || at == null) return false;
        PlanView.addSingle(placingHut, at, rotation, !singleLift);
        return true;
    }

    // A planned single lifted by an Edit drag (out of the plan, its ghost on the cursor until the release).
    static boolean singleLift;

    /** Edit drag: the planned single (already out of the plan) becomes the ghost, turned as it was; the release plans it again. */
    static void liftSingle(com.volcanicmg.mccitybuilder.planner.Plan.Entry e) {
        startPlacingSingle(e.pack(), e.path());
        rotation = RotationMirror.values()[Math.floorMod(e.rot(), RotationMirror.values().length)];
        singleLift = true;
        applyPreviewTransform();
    }

    static void stopPlacing() {
        moving = null;
        movingDeco = null;
        placing = null;
        single = null;
        singleLift = false;
        singleFace = null;
        deco = null;
        placingHut = null;
        place = new PlacementState();
        invalidReason = null;
        RenderingCache.removeBlueprint(PREVIEW_KEY);
    }

    /** @return the ghost's anchor (hut block) position, or null */
    static BlockPos anchor() {
        return isPlacing() && place.hasAnchor ? new BlockPos(place.x, place.y, place.z) : null;
    }

    static boolean adjusting() {
        return isPlacing() && place.mode == PlacementState.Mode.ADJUST;
    }

    static void rotatePlacing() {
        rotation = rotation.rotate(Rotation.CLOCKWISE_90);
        applyPreviewTransform();
    }

    static void mirrorPlacing() {
        rotation = rotation.mirrorate();
        applyPreviewTransform();
    }

    /**
     * FOLLOW mode, each frame: the anchor goes on the ground under the cursor, like the build tool's default ground
     * style (the block above the looked-at ground, raised by the blueprint's ground anchor offset minus one), plus the
     * height offset.
     */
    static void aim(BlockHitResult hit) {
        if (!isPlacing() || place.mode != PlacementState.Mode.FOLLOW) return;
        if (hit == null) {
            place.lose();
            return;
        }
        BlockPos ground = hit.getBlockPos();
        // The ray stops on grass and flowers: the ground is the first real block under the hit.
        int gy = WORLD.settle(ground.getX(), ground.getY(), ground.getZ()), rise = placingHut != null ? anchorRise(placingHut) : 0;
        place.follow(ground.getX(), gy + rise, ground.getZ());
        singleFace = null;
        if (single == null || placingHut == null || net.minecraft.client.gui.screens.Screen.hasAltDown()) return;
        // Flush against the nearest planned or built piece's face, at its ground level (Alt: free).
        BlockPos[] f = footprint();
        java.util.List<int[]> boxes = new java.util.ArrayList<>();
        java.util.List<Integer> grounds = new java.util.ArrayList<>();
        // The slopes among them, by box index, with their pack (a slope's level is its low end's).
        java.util.Map<Integer, PieceCatalog.Placed> slopes = new java.util.HashMap<>();
        java.util.Map<Integer, String> slopePacks = new java.util.HashMap<>();
        for (int li = 0; li < PlanView.linePieces.size(); li++)
            for (PieceCatalog.Placed p : PlanView.linePieces.get(li)) {
                if (p.role() == com.volcanicmg.mccitybuilder.planner.PieceSets.Role.SLOPE && li < PlanView.lines.size()) {
                    slopes.put(boxes.size(), p);
                    slopePacks.put(boxes.size(), PlanView.lines.get(li).pack());
                }
                boxes.add(p.box());
                grounds.add(p.level() - 1);
            }
        for (int[] s : PlanView.singleBoxes()) {
            boxes.add(new int[]{s[0], s[1], s[2], s[3]});
            grounds.add(s[4]);
        }
        int[] snap = f == null ? null : com.volcanicmg.mccitybuilder.planner.PieceLayout.snapFlush(new int[]{f[0].getX(), f[0].getZ(), f[1].getX(), f[1].getZ()}, boxes, 2);
        if (snap == null) return;
        int[] o = boxes.get(snap[2]);
        int g = grounds.get(snap[2]);
        // Against a slope's high end: its deck there (the rise above its level).
        PieceCatalog.Placed sp = slopes.get(snap[2]);
        com.volcanicmg.mccitybuilder.planner.PieceLayout.Grid sg = sp == null ? null : PieceCatalog.gridFor(slopePacks.get(snap[2]), sp.path(), sp.turns());
        if (sg != null) g += com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.faceRise(sg, snap[3]);
        place.follow(ground.getX() + snap[0], g + rise, ground.getZ() + snap[1]);
        // The face met: the piece's side the ghost now touches, over the part they share.
        int fx = snap[3] == 0 ? o[2] + 1 : snap[3] == 2 ? o[0] : 0, fz = snap[3] == 1 ? o[3] + 1 : snap[3] == 3 ? o[1] : 0;
        f = footprint();
        int y0 = g + 1, y1 = y0 + 2;
        singleFace = snap[3] % 2 == 0 ? new double[]{fx, y0, Math.max(o[1], f[0].getZ()), fx, y1, Math.min(o[3], f[1].getZ()) + 1}
                : new double[]{Math.max(o[0], f[0].getX()), y0, fz, Math.min(o[2], f[1].getX()) + 1, y1, fz};
    }

    /**
     * @return how far the anchor sits above the ground block: a road / wall piece's ground offset minus one, as the line
     * tools place it (while it loads, its tag); a hut or decoration's tag, as Structurize's build tool places it (the
     * clicked face's neighbour, then offset minus one), so a ground-level anchor sits on the ground and MineColonies
     * accepts the hut
     */
    static int anchorRise(Blueprints.Hut h) {
        int tag = BlueprintTagUtils.getGroundAnchorOffset(h.blueprint(), 1);
        // A decoration placed on its own keeps the 0.2 rule: only MineColonies' road / wall folders sit like pieces.
        // A single piece always sits like the line tools' pieces.
        if (single == null && (deco == null || com.volcanicmg.mccitybuilder.planner.PieceSets.mineColoniesTool(h.path()) == null)) return tag;
        Integer o = PieceCatalog.groundOffset(h.pack(), h.path());
        return (o != null ? o : tag) - 1;
    }

    /** First click: drop the ghost where it is and switch to ADJUST. @return true if dropped */
    static boolean drop() {
        return isPlacing() && placingHut != null && place.drop();
    }

    /** ADJUST: arrow-key nudge relative to the camera. */
    static void nudge(PlacementState.Dir dir, boolean far) {
        if (drone == null) return;
        int[] d = PlacementState.step(drone.yaw, dir, far ? 5 : 1);
        place.move(d[0], d[1]);
    }

    static void raise(int d) {
        if (isPlacing()) place.raise(d);
    }

    static void snapToGround() {
        if (isPlacing()) place.snap();
    }

    /** Esc / right-click: ADJUST back to FOLLOW, else stop placing. */
    static void back() {
        if (!isPlacing()) return;
        if (!place.back()) stopPlacing();
    }

    // Left-drag on the ghost in ADJUST: the ground point it started from.
    static BlockPos dragFrom;

    static void startGhostDrag(BlockHitResult hit) {
        dragFrom = adjusting() && hit != null ? hit.getBlockPos() : null;
    }

    static void ghostDrag(BlockHitResult hit) {
        if (dragFrom == null || hit == null || !adjusting()) return;
        BlockPos to = hit.getBlockPos();
        place.move(to.getX() - dragFrom.getX(), to.getZ() - dragFrom.getZ());
        dragFrom = to;
    }

    static void endGhostDrag() {
        dragFrom = null;
    }

    /**
     * Keeps our Structurize preview in step: nothing is queued until the blueprint is loaded and there is an anchor.
     * {@code setGroundOffset} is never used: it shifts an existing pos (and dereferences it), while our anchor already
     * includes the ground offset.
     */
    static void updatePreview() {
        if (placingHut == null) placingHut = single != null ? Blueprints.deco(single[0], single[1]) : deco != null ? deco : Blueprints.get(PlannerScreen.pack(), placing, placingAlt, placingLevel);
        invalidReason = validate();
        BlockPos at = anchor();
        if (placingHut == null || at == null) {
            RenderingCache.removeBlueprint(PREVIEW_KEY);
            return;
        }
        BlueprintPreviewData data = RenderingCache.getBlueprintPreviewData(PREVIEW_KEY);
        if (data == null) applyPreviewTransform();
        else if (!at.equals(data.getPos())) data.setPos(at);
    }

    /** (Re)queues the preview: blueprint, then rotation, then position (each setter's precondition is the previous). */
    static void applyPreviewTransform() {
        BlockPos at = anchor();
        if (placingHut == null || at == null) {
            RenderingCache.removeBlueprint(PREVIEW_KEY);
            return;
        }
        BlueprintPreviewData data = new BlueprintPreviewData(false);
        data.setRenderBlocksNice(true);
        // Turn first: setBlueprint applies the turn to the (shared) blueprint once, not NONE then back.
        data.setRotationMirror(rotation);
        data.setBlueprint(placingHut.blueprint());
        data.setPos(at);
        RenderingCache.queue(PREVIEW_KEY, data);
    }

    /** @return the blueprint's block bounds at the anchor {min, max}, or null */
    static BlockPos[] footprint() {
        BlockPos at = anchor();
        if (placingHut == null || at == null) return null;
        var bp = placingHut.blueprint();
        BlockPos min = at.subtract(bp.getPrimaryBlockOffset());
        return new BlockPos[]{min, min.offset(bp.getSizeX() - 1, bp.getSizeY() - 1, bp.getSizeZ() - 1)};
    }

    /** Client-side check (the server checks again): blueprint loaded, footprint in the colony, hut in inventory. */
    static String validate() {
        Minecraft mc = Minecraft.getInstance();
        if (placingHut == null) return "loading";
        if (anchor() == null) return "no_target";
        // MineColonies' server rule: every chunk under the blueprint belongs to the colony.
        BlockPos[] f = footprint();
        if (!ColonyGeometry.footprintClaimed(f[0].getX(), f[0].getZ(), f[1].getX(), f[1].getZ(), claimed)) return "outside";
        // Plan mode only plans: the hut is needed when the plan is built (Build all skips entries without one).
        if (placing != null && !PlanView.on && !mc.player.isCreative() && mc.player.getInventory().countItem(placing.asItem()) <= 0) return "no_item";
        if (!colony.getPermissions().hasPermission(mc.player, Action.MANAGE_HUTS)) return "no_permission";
        return null;
    }
}
