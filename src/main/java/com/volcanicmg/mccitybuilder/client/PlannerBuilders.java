package com.volcanicmg.mccitybuilder.client;

import com.minecolonies.api.colony.buildings.views.IBuildingView;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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
        return name(colony.getClientBuildingManager().getBuilding(p));
    }

    /** @return the builder picker's choices, {@code any} first ({@link #cycleBuilder}'s order) */
    static ChooserScreen.Choices choices(String any) {
        java.util.List<String> out = new java.util.ArrayList<>(java.util.List.of(any));
        int at = 0;
        BlockPos cur = builder();
        for (IBuildingView b : builderHuts()) {
            if (b.getPosition().equals(cur)) at = out.size();
            out.add(name(b));
        }
        return new ChooserScreen.Choices(Component.translatable("mccitybuilder.choose.builder"), out, at, false);
    }

    private static String name(IBuildingView b) {
        BlockPos p = b.getPosition();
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
