package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.storage.StructurePacks;
import com.minecolonies.api.blocks.AbstractBlockHut;
import com.minecolonies.api.blocks.AbstractColonyBlock;
import com.minecolonies.api.blocks.ModBlocks;
import com.minecolonies.api.colony.ICitizenDataView;
import com.minecolonies.api.colony.IColonyView;
import com.minecolonies.api.colony.buildings.views.IBuildingView;
import com.minecolonies.api.colony.workorders.IWorkOrderView;
import com.minecolonies.core.colony.buildings.views.AbstractBuildingBuilderView;
import com.minecolonies.core.colony.buildings.workerbuildings.BuildingBuilder;
import com.minecolonies.core.network.messages.server.colony.WorkOrderChangeMessage;
import com.minecolonies.core.network.messages.server.colony.building.BuildRequestMessage;
import com.minecolonies.core.network.messages.server.colony.building.builder.BuilderSelectWorkOrderMessage;
import com.volcanicmg.mccitybuilder.Config;
import com.volcanicmg.mccitybuilder.planner.ActionIcons;
import com.volcanicmg.mccitybuilder.planner.Hints;
import com.volcanicmg.mccitybuilder.planner.JointCount;
import com.volcanicmg.mccitybuilder.planner.LineHelp;
import com.volcanicmg.mccitybuilder.planner.Materials;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.HutCatalog;
import com.volcanicmg.mccitybuilder.planner.QueueIcons;
import com.volcanicmg.mccitybuilder.planner.QueueOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import org.lwjgl.glfw.GLFW;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.LinePanel.*;
import static com.volcanicmg.mccitybuilder.client.CursorLabels.*;
import static com.volcanicmg.mccitybuilder.client.PalettePanel.*;
import static com.volcanicmg.mccitybuilder.client.QueuePanel.*;
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.LinePanel.*;
import static com.volcanicmg.mccitybuilder.client.CursorLabels.*;
import static com.volcanicmg.mccitybuilder.client.PalettePanel.*;
import static com.volcanicmg.mccitybuilder.client.QueuePanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * The selected building's panel: upgrade / repair / remove (armed) / pick up, and the selected decoration's actions.
 */
final class SelectionPanel {
    private final PlannerScreen ui;

    SelectionPanel(PlannerScreen ui) {
        this.ui = ui;
    }

    /** @return the selected building's or decoration's panel height (a creative building's adds the build mode row) */
    static int selectionH() {
        return Planner.selectedDeco == null && Planner.selected != null && Planner.creative() ? 78 : 58;
    }

    void selection(GuiGraphics g, int mx, int my) {
        if (Planner.selectedDeco != null) {
            decoSelection(g, mx, my, Planner.selectedDeco);
            return;
        }
        IBuildingView b = Planner.selected;
        if (b == null) return;
        // Bottom, right of the palette (which can run tall).
        // Creative with the server part adds an instant Clean (placeholders) button; it pastes over pending work orders too.
        boolean instant = Planner.creative() && Planner.serverInstant(), open = !Planner.remoteOpenOff();
        int n = instant ? 6 : open ? 4 : 3, w = instant ? PALETTE_W + 136 : PALETTE_W + 44, h = selectionH(), x = 4 + PALETTE_W + 4, y = ui.height - h - 4;
        ui.panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        // Creative: the build mode for Build / Upgrade / Repair, under the buttons.
        if (Planner.creative()) ui.buildModePicker(g, x + PAD, y + PAD + 46, w - 2 * PAD, mx, my);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(name(b) + "  " + levelText(b), w - 2 * PAD), x + PAD + 1, y + PAD, VanillaUi.LABEL, false);
        String info = Component.translatable("mccitybuilder.workers", b.getAllAssignedCitizens().size()).getString()
                + (b.hasWorkOrder() ? "  " + Component.translatable("mccitybuilder.has_work_order").getString() : "");
        // Survival build-up target: shown with an x that cancels it (the current order stays).
        int upTo = BuildUp.target(b.getPosition());
        if (upTo > 0) {
            String t = Component.translatable("mccitybuilder.build_up", upTo).getString();
            int tx = x + w - PAD - ui.font().width(t) - 10, ty = y + PAD + 11;
            info = ui.font().plainSubstrByWidth(info, tx - x - PAD - 4);
            g.drawString(ui.font(), t, tx, ty, 0xFF2050A0, false);
            boolean over = mx >= x + w - PAD - 8 && mx < x + w - PAD && my >= ty - 1 && my < ty + 9;
            g.drawString(ui.font(), "x", x + w - PAD - 6, ty, over ? 0xFFFF4040 : 0xFFA02020, false);
            ui.hits.add(new Hit(x + w - PAD - 8, ty - 1, 8, 10, () -> {
                click();
                BuildUp.cancel(b.getPosition());
            }, Component.translatable("mccitybuilder.build_up.cancel")));
        }
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(info, w - 2 * PAD), x + PAD + 1, y + PAD + 11, 0xFF555555, false);
        // An unbuilt hut (placed by hand, or its order cancelled): the same action reads Build.
        // Survival, unbuilt: Pick up (the hut back to the inventory) stands in for Remove.
        boolean pickUp = pickUpCase(b);
        String[] keys = {b.getBuildingLevel() == 0 ? "build" : "upgrade", "repair", "open", "clean", "move", pickUp ? "pickup" : "remove"};
        // Open uses the client-side building view, so it works however buried or far the hut block is.
        Runnable[] run = {() -> upgrade(b), () -> repair(b), () -> b.openGui(false), () -> {
            if (Planner.creativeClean(b)) ui.toast(Component.translatable("mccitybuilder.clean_sent"));
        }, () -> {
            if (Planner.startMove(b)) ui.toast(Component.translatable("mccitybuilder.move_started"));
        }, () -> remove(b)};
        // Why a button is off, or null when it is on.
        // Builder modes: a second BUILD request would cancel the order (MineColonies toggles it).
        boolean pending = b.hasWorkOrder() && !(instant && Planner.instant());
        boolean townHall = b instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingTownHall.View, family = b.getParent() != null && !b.getParent().equals(BlockPos.ZERO);
        String[] why = {b.isBuildingMaxLevel() ? "mccitybuilder.upgrade.max" : pending ? "mccitybuilder.upgrade.pending" : null,
                b.getBuildingLevel() == 0 ? "mccitybuilder.repair.unbuilt" : pending ? "mccitybuilder.upgrade.pending" : null, null,
                b.getBuildingLevel() == 0 ? "mccitybuilder.repair.unbuilt" : null,
                b.getBuildingLevel() == 0 ? "mccitybuilder.repair.unbuilt" : townHall ? "mccitybuilder.move.townhall" : family ? "mccitybuilder.move.family" : null,
                pickUp ? pickUpOff(b) : removeOff(b)};
        // Survival: no Clean / Move (instant only), and no Open without remote windows (the row closes up).
        int[] keep = instant ? new int[]{0, 1, 2, 3, 4, 5} : open ? new int[]{0, 1, 2, 5} : new int[]{0, 1, 5};
        String[] k2 = new String[keep.length], w2 = new String[keep.length];
        Runnable[] r2 = new Runnable[keep.length];
        for (int i = 0; i < keep.length; i++) {
            k2[i] = keys[keep[i]];
            r2[i] = run[keep[i]];
            w2[i] = why[keep[i]];
        }
        keys = k2;
        run = r2;
        why = w2;
        ui.buttonRow(g, x, y, w, n, keys, run, why, mx, my);
    }

    /** A placed decoration: Move, Repair and Delete in creative (the server part); Repair (MineColonies' order) and Remove (a builder order) in survival. */
    void decoSelection(GuiGraphics g, int mx, int my, Planner.Deco d) {
        boolean creative = Planner.creative(), server = Planner.serverInstant();
        int w = PALETTE_W, h = 58, x = 4 + PALETTE_W + 4, y = ui.height - h - 4;
        ui.panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(d.name(), w - 2 * PAD), x + PAD + 1, y + PAD, VanillaUi.LABEL, false);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable("mccitybuilder.deco.info", d.pack()).getString(), w - 2 * PAD), x + PAD + 1, y + PAD + 11, 0xFF555555, false);
        String off = server ? null : "mccitybuilder.deco.no_server";
        // Survival Repair is MineColonies' own decoration order: it needs the decoration's controller, and an order already
        // there would be cancelled by the same request.
        boolean controller = ui.minecraft().level != null && ui.minecraft().level.getBlockState(d.pos()).getBlock() instanceof com.minecolonies.core.blocks.BlockDecorationController;
        boolean ordered = Planner.colony() != null && Planner.colony().getWorkOrders().stream().anyMatch(o -> d.pos().equals(o.getLocation()));
        String repairOff = creative ? off : !controller ? "mccitybuilder.deco_repair.no_controller" : ordered ? "mccitybuilder.deco_repair.ordered" : null;
        String[] keys = creative ? new String[]{"deco_move", "deco_repair", "deco_delete"} : new String[]{"deco_repair", "deco_remove"};
        Runnable repair = () -> {
            if (creative ? Planner.sendDeco(com.volcanicmg.mccitybuilder.server.InstantBuild.DECO_REPAIR, d) : Planner.requestDecoRepair(d))
                ui.toast(Component.translatable(creative ? "mccitybuilder.deco_repair_sent" : "mccitybuilder.requested"));
        };
        Runnable[] run = creative ? new Runnable[]{() -> {
            if (Planner.startMoveDeco(d)) ui.toast(Component.translatable("mccitybuilder.deco_move_started"));
            else ui.toast(Component.translatable("mccitybuilder.invalid.loading"));
        }, repair, () -> {
            if (Planner.sendDeco(com.volcanicmg.mccitybuilder.server.InstantBuild.DECO_DELETE, d)) ui.toast(Component.translatable("mccitybuilder.deco_delete_sent"));
            Planner.select(null);
        }} : new Runnable[]{repair, () -> {
            if (Planner.sendDeco(com.volcanicmg.mccitybuilder.server.InstantBuild.DECO_REMOVE_ORDER, d)) ui.toast(Component.translatable("mccitybuilder.deco_remove_sent"));
            Planner.select(null);
        }};
        // Another player's road / wall piece: only taken down (a move or repair of one piece would break its run).
        String pieceOff = off != null ? off : d.piece() ? "mccitybuilder.deco.piece" : null;
        ui.buttonRow(g, x, y, w, keys.length, keys, run, creative ? new String[]{pieceOff, d.piece() ? pieceOff : repairOff, off} : new String[]{d.piece() ? pieceOff : repairOff, off}, mx, my);
    }

    /**
     * Upgrade: creative pastes at once (any level with CityBuilder on the server, else only level 0 → 1); survival
     * opens the hut's own build window (MineColonies' WindowBuildBuilding: needed materials, the builder to assign,
     * its own request on confirm), which isn't an inventory, so it opens from here whatever the server allows.
     * Creative builder modes: the survival window, the order it makes funded in Builders (free).
     */
    void upgrade(IBuildingView b) {
        if (!Planner.instant() && Planner.colony() != null) {
            Planner.fundWindow(b.getPosition());
            new com.minecolonies.core.client.gui.WindowBuildBuilding(Planner.colony(), b).open();
            return;
        }
        boolean pasted = Planner.instant() && Planner.creativeUpgrade(b);
        if (!pasted) Planner.requestBuild(b, BuildRequestMessage.Mode.BUILD);
        ui.toast(Component.translatable(pasted ? "mccitybuilder.upgraded_creative" : "mccitybuilder.requested"));
    }

    // Remove's confirm: armed until this time, for this building.
    static long removeArmed;
    static BlockPos removeArmedFor;

    /** @return how much of Remove's confirm window is left (1 just armed, 0 not armed) */
    static float removeArm() {
        long left = removeArmed - System.currentTimeMillis();
        return left <= 0 || Planner.selected == null || !Planner.selected.getPosition().equals(removeArmedFor) ? 0 : left / 3000f;
    }

    /** @return why Remove is off for this building (a lang key), or null */
    static String removeOff(IBuildingView b) {
        if (b instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingTownHall.View) return "mccitybuilder.remove.townhall";
        boolean parent = Planner.colony() != null && Planner.colony().getClientBuildingManager().getBuildings().values().stream().anyMatch(o -> b.getID().equals(o.getParent()));
        if (b.getParent() != null && !b.getParent().equals(BlockPos.ZERO) || parent) return "mccitybuilder.remove.family";
        if (Planner.creative()) return Planner.serverInstant() ? null : "mccitybuilder.remove.no_server";
        return b.hasWorkOrder() ? "mccitybuilder.remove.ordered" : null;
    }

    /**
     * Remove (button or Delete): the first press arms it for 3 s, the second removes. Creative: City Builder's
     * instant remove (contents to the player, site cleared); survival: MineColonies' own deconstruct order for a builder.
     */
    void remove(IBuildingView b) {
        if (pickUpCase(b)) {
            // No confirm: the hut comes back to the inventory.
            if (pickUpOff(b) == null && Planner.creativeRemove(b)) ui.toast(Component.translatable("mccitybuilder.pickup_sent"));
            Planner.select(null);
            return;
        }
        if (removeOff(b) != null) return;
        if (removeArm() <= 0) {
            removeArmed = System.currentTimeMillis() + 3000;
            removeArmedFor = b.getPosition();
            return;
        }
        removeArmed = 0;
        if (Planner.creative()) {
            if (Planner.creativeRemove(b)) ui.toast(Component.translatable("mccitybuilder.remove_sent"));
        } else {
            Planner.requestBuild(b, BuildRequestMessage.Mode.REMOVE);
            ui.toast(Component.translatable("mccitybuilder.requested"));
        }
        Planner.select(null);
    }

    /** @return true for a survival player's unbuilt (level 0) hut: Remove becomes Pick up */
    static boolean pickUpCase(IBuildingView b) {
        return !Planner.creative() && b.getBuildingLevel() == 0;
    }

    /** @return why Pick up is off, or null; an open order is no reason (picking up cancels it) */
    static String pickUpOff(IBuildingView b) {
        String off = removeOff(b);
        if (off != null && !off.equals("mccitybuilder.remove.ordered")) return off;
        return Planner.serverInstant() ? null : "mccitybuilder.pickup.no_server";
    }

    /** Repair: creative Instant with CityBuilder on the server repairs at once; otherwise a builder work order. */
    void repair(IBuildingView b) {
        boolean pasted = Planner.instant() && Planner.creativeRepair(b);
        if (!pasted) {
            Planner.fund(b.getPosition());
            Planner.requestBuild(b, BuildRequestMessage.Mode.REPAIR);
        }
        ui.toast(Component.translatable(pasted ? "mccitybuilder.repaired_creative" : "mccitybuilder.requested"));
    }

    static String name(IBuildingView b) {
        String custom = b.getCustomName();
        return custom != null && !custom.isEmpty() ? custom : Component.translatable(b.getBuildingDisplayName()).getString();
    }

    static String levelText(IBuildingView b) {
        return Component.translatable("mccitybuilder.level", b.getBuildingLevel(), b.getBuildingMaxLevel()).getString();
    }
}
