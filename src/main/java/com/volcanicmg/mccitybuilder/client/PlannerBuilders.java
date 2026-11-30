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
import static com.volcanicmg.mccitybuilder.client.PlannerDecos.*;
import static com.volcanicmg.mccitybuilder.client.Planner.*;
import static com.volcanicmg.mccitybuilder.client.PlannerCamera.*;
import static com.volcanicmg.mccitybuilder.client.PlannerBorder.*;
import static com.volcanicmg.mccitybuilder.client.PlannerPlacing.*;
import static com.volcanicmg.mccitybuilder.client.PlannerDecos.*;

/**
 * The builder the next build request goes to: the builder huts, the picked one and cycling it.
 */
final class PlannerBuilders {
    private PlannerBuilders() {
    }

    // Huts we placed whose build requests go out once their building views exist (placement time).
    static final java.util.Map<BlockPos, Long> pendingBuilds = new java.util.HashMap<>();
    // ...and the builder hut each was placed for (absent: any builder).
    static final java.util.Map<BlockPos, BlockPos> pendingBuilders = new java.util.HashMap<>();
    // The builder hut picked for survival orders, per "dimension|colony" for the session (absent: any builder).
    static final java.util.Map<String, BlockPos> builders = new java.util.HashMap<>();

    /** @return the open colony's builder huts (MineColonies' builder, not the miner), by position */
    static java.util.List<IBuildingView> builderHuts() {
        java.util.List<IBuildingView> out = new java.util.ArrayList<>();
        if (colony == null) return out;
        for (IBuildingView b : colony.getClientBuildingManager().getBuildings().values())
            if (b instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingBuilder.View) out.add(b);
        out.sort(java.util.Comparator.comparing(IBuildingView::getPosition));
        return out;
    }

    static String builderKey() {
        var l = Minecraft.getInstance().level;
        return colony == null || l == null ? "" : l.dimension().location() + "|" + colony.getID();
    }

    /** @return the builder hut picked for the open colony's survival orders; ZERO = any (also once that hut is gone) */
    static BlockPos builder() {
        BlockPos p = builders.get(builderKey());
        if (p == null) return BlockPos.ZERO;
        if (liveBuilder(p).equals(BlockPos.ZERO)) builders.remove(builderKey());
        return liveBuilder(p);
    }

    /** @return {@code p} while it is a builder hut of the open colony, else ZERO (any builder) */
    static BlockPos liveBuilder(BlockPos p) {
        if (p == null || colony == null) return BlockPos.ZERO;
        return colony.getClientBuildingManager().getBuilding(p) instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingBuilder.View ? p : BlockPos.ZERO;
    }

    /** Steps the picked builder through Any and the colony's builder huts. */
    static void cycleBuilder(int d) {
        java.util.List<IBuildingView> huts = builderHuts();
        BlockPos cur = builder();
        int i = -1;
        for (int k = 0; k < huts.size(); k++) if (huts.get(k).getPosition().equals(cur)) i = k;
        // Index -1 is Any.
        int n = Math.floorMod(i + 1 + d, huts.size() + 1) - 1;
        if (n < 0) builders.remove(builderKey());
        else builders.put(builderKey(), huts.get(n).getPosition());
    }

    /** @return the picked builder's name: its builder citizen, else the hut's custom name, else its hut name and place; null for any */
    static String builderName() {
        BlockPos p = builder();
        if (p.equals(BlockPos.ZERO)) return null;
        IBuildingView b = colony.getClientBuildingManager().getBuilding(p);
        for (int id : b.getAllAssignedCitizens()) {
            var c = colony.getCitizen(id);
            if (c != null) return c.getName() + " (Lv " + b.getBuildingLevel() + ")";
        }
        String n = b.getCustomName() != null && !b.getCustomName().isEmpty() ? b.getCustomName()
                : Component.translatable(b.getBuildingDisplayName()).getString() + " " + p.getX() + "," + p.getZ();
        return n + " (Lv " + b.getBuildingLevel() + ")";
    }

    /** Logout: picks belong to that server's colonies. */
    static void clearBuilders() {
        builders.clear();
        pendingBuilders.clear();
    }
}
