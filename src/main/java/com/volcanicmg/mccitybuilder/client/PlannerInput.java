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
import static com.volcanicmg.mccitybuilder.client.SelectionPanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;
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
import static com.volcanicmg.mccitybuilder.client.SelectionPanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;

/**
 * The planner screen's input: clicks, drags, wheel and keys, routed to the panels, the tools and the world.
 */
final class PlannerInput {
    private final PlannerScreen ui;

    PlannerInput(PlannerScreen ui) {
        this.ui = ui;
    }

    boolean clickedImpl(double mx, double my, int button) {
        searchFocused = false;
        // A click outside the part picker closes it (a Pieces row's own click toggles or switches it).
        if (roleOpen != null && (ui.rolePicker.roleBox == null || mx < ui.rolePicker.roleBox[0] || mx >= ui.rolePicker.roleBox[0] + ui.rolePicker.roleBox[2] || my < ui.rolePicker.roleBox[1] || my >= ui.rolePicker.roleBox[1] + ui.rolePicker.roleBox[3])) {
            boolean onRow = false;
            for (Hit h : ui.hits) onRow |= h.in(mx, my) && h.tip() == ROLE_PICK_TIP;
            if (!onRow) roleOpen = null;
        }
        // Right-click on a decoration (or folder) in the palette: set its folder up as a road / wall set.
        if (button == 1 && !ui.blockedAt(mx, my))
            for (Hit h : ui.palettePanel.setupHits)
                if (h.in(mx, my)) {
                    click();
                    h.action().run();
                    return true;
                }
        Hit top = null;
        if (button == 0)
            for (Hit h : ui.hits)
                if (h.in(mx, my)) {
                    if (h.action() == BLOCK) {
                        top = h;
                        break;
                    }
                    h.action().run();
                    return true;
                }
        // Dragging in the piece preview turns it (unless a panel drawn above it covers that spot).
        if (button == 0 && ui.piecesPanel.cardBox != null && mx >= ui.piecesPanel.cardBox[0] && mx < ui.piecesPanel.cardBox[0] + ui.piecesPanel.cardBox[2] && my >= ui.piecesPanel.cardBox[1] && my < ui.piecesPanel.cardBox[1] + ui.piecesPanel.cardBox[3]
                && (top == null || top == ui.linePanel.bigBlock || top == ui.linePanel.lineBlock && !ui.piecesPanel.bigPreview)) {
            ui.piecesPanel.cardDrag = PieceView.dragging = true;
            return true;
        }
        // A blocking panel (the line, Pieces or large preview panel) takes the click: nothing under it gets it.
        if (top != null) return true;
        if (button == 0 && ui.queuePanel.queueRowAt(mx, my) >= 0) {
            ui.queuePanel.dragFrom = ui.queuePanel.dragOver = ui.queuePanel.queueRowAt(mx, my);
            return true;
        }
        if (ui.overPanel(mx, my)) return true;
        int[] mk = button == 0 ? ui.markerOverlay.markerAt(mx, my) : null;
        if (mk != null && mk[0] < OverlayView.markers.size()) {
            // Builder badge: select its hut. Worker marker: MineColonies' citizen window (client side).
            OverlayView.Marker m = OverlayView.markers.get(mk[0]);
            click();
            if (m.site() != null) Planner.select(m.site().builder());
            else if (m.citizen() != null && !Planner.remoteOpenOff()) new com.minecolonies.core.client.gui.citizen.MainWindowCitizen(m.citizen()).open();
            return true;
        }
        if (button == 1) {
            ui.rightDown = true;
            ui.rightDragged = false;
            ui.rightX = mx;
            ui.rightY = my;
            return true;
        }
        if (button != 0) return false;
        if (PlannerPlacing.single != null) {
            // Single piece: each click plans one where the ghost is; the piece stays picked.
            if (PlannerPlacing.placeSingle()) click();
            return true;
        }
        if (PlannerPlacing.isPlacing()) {
            // Follow: the first click drops the ghost for fine adjustment. Adjust: a press starts dragging it.
            if (PlannerPlacing.adjusting()) PlannerPlacing.startGhostDrag(PlannerCamera.pick(mx / ui.width, my / ui.height));
            else if (PlannerPlacing.drop()) click();
            return true;
        }
        BlockHitResult hit = PlannerCamera.pick(mx / ui.width, my / ui.height);
        // Road / wall tool: clicks start a chain or drop the live segment.
        if (LineView.active()) {
            if (RouteView.on) {
                if (RouteView.click(hit)) click();
                return true;
            }
            if (hit != null) {
                if (LineEdit.edit) LineEdit.press(hit, hasAltDown());
                else LineView.click(hit);
                click();
            }
            return true;
        }
        // Plan mode: a click on a planned segment or inside a planned footprint selects it first.
        int pl = PlanView.on && hit != null ? PlanView.lineAt(hit.getBlockPos()) : -1;
        PlanView.selectedLine = pl;
        int pe = PlanView.on && hit != null && pl < 0 ? PlanView.entryAt(hit.getBlockPos()) : -1;
        PlanView.selected = pe;
        if (pl >= 0) {
            Planner.select(null);
            return true;
        }
        Object picked = pe >= 0 ? null : PlannerCamera.pickUnder(mx / ui.width, my / ui.height, hit);
        if (picked instanceof Planner.Deco d) Planner.selectDeco(d);
        else Planner.select((IBuildingView) picked);
        return true;
    }

    boolean draggedImpl(double mx, double my, double dx, double dy) {
        if (LineSingle.singleHeld()) {
            LineSingle.singleDrag(PlannerCamera.pick(mx / ui.width, my / ui.height));
            return true;
        }
        if (LineEdit.dragging()) {
            LineEdit.dragTo(PlannerCamera.pick(mx / ui.width, my / ui.height), hasShiftDown());
            return true;
        }
        if (ui.piecesPanel.cardDrag) {
            PieceView.yaw += (float) dx * 1.5f;
            PieceView.pitch = Math.max(-10, Math.min(89, PieceView.pitch + (float) dy * 1.5f));
            return true;
        }
        if (PlannerPlacing.adjusting()) PlannerPlacing.ghostDrag(PlannerCamera.pick(mx / ui.width, my / ui.height));
        if (ui.rightDown) {
            if (!ui.rightDragged && Math.hypot(mx - ui.rightX, my - ui.rightY) >= DRAG_PX) {
                ui.rightDragged = true;
                PlannerCamera.startDragTurn();
            }
            if (ui.rightDragged) PlannerCamera.dragTurn((float) dx * 0.5f, (float) dy * 0.3f);
            return true;
        }
        if (ui.queuePanel.dragFrom >= 0) {
            int r = ui.queuePanel.queueRowAt(mx, my);
            if (r >= 0) ui.queuePanel.dragOver = r;
            return true;
        }
        return false;
    }

    boolean releasedImpl(double mx, double my, int button) {
        if (button == 0 && ui.piecesPanel.cardDrag) {
            ui.piecesPanel.cardDrag = PieceView.dragging = false;
            return true;
        }
        if (button == 0 && LineEdit.dragging()) {
            LineEdit.release();
            return true;
        }
        if (button == 0 && LineSingle.singleHeld()) {
            LineSingle.singleRelease();
            return true;
        }
        if (button == 1 && ui.rightDown) {
            ui.rightDown = false;
            if (ui.rightDragged) PlannerCamera.endDragTurn();
            else {
                // A plain right-click backs out one step: adjust -> follow -> not placing; ends a road / wall chain; deselect too.
                if (LineView.active()) {
                    if (RouteView.on) {
                        if (!RouteView.back()) RouteView.reset();
                    } else if (LineView.start != null) LineView.finishChain();
                    // On a planned segment: remove it (Undo brings it back); a built one only by Del / Remove; elsewhere: leave the tool.
                    else if (LineActions.hoverBuilt()) {
                        LineView.flash = "mccitybuilder.line.built_right_click";
                        LineView.flashUntil = System.currentTimeMillis() + 2500;
                    } else if (LineView.hoverLine >= 0 && LineActions.removeHovered()) ui.toast(Component.translatable("mccitybuilder.line.removed"));
                    else ui.useTool(LineView.tool);
                    ui.rightDown = false;
                    return true;
                }
                if (PlannerPlacing.isPlacing()) PlannerPlacing.back();
                Planner.select(null);
                PlanView.selected = -1;
            }
            return true;
        }
        if (button == 0) PlannerPlacing.endGhostDrag();
        if (button == 0 && ui.queuePanel.dragFrom >= 0) {
            if (ui.queuePanel.dragOver >= 0 && ui.queuePanel.dragOver != ui.queuePanel.dragFrom && Planner.colony() != null) ui.queuePanel.reorder(Planner.colony(), ui.queuePanel.dragFrom, ui.queuePanel.dragOver);
            // A click without a drag opens the assigned builder's hut.
            else if (ui.queuePanel.dragOver == ui.queuePanel.dragFrom && Planner.colony() != null && ui.queuePanel.dragFrom < ui.queuePanel.shownOrders.size() && ui.queuePanel.shownOrders.get(ui.queuePanel.dragFrom).isClaimed()) {
                IBuildingView b = Planner.colony().getClientBuildingManager().getBuilding(ui.queuePanel.shownOrders.get(ui.queuePanel.dragFrom).getClaimedBy());
                if (b != null && !Planner.remoteOpenOff()) {
                    click();
                    b.openGui(false);
                }
            }
            ui.queuePanel.dragFrom = ui.queuePanel.dragOver = -1;
            return true;
        }
        return false;
    }

    boolean scrolledImpl(double mx, double my, double sy) {
        // The part picker scrolls its rows.
        if (ui.rolePicker.roleBox != null && mx >= ui.rolePicker.roleBox[0] && mx < ui.rolePicker.roleBox[0] + ui.rolePicker.roleBox[2] && my >= ui.rolePicker.roleBox[1] && my < ui.rolePicker.roleBox[1] + ui.rolePicker.roleBox[3]) {
            roleScroll = Math.max(0, roleScroll - (int) Math.signum(sy));
            return true;
        }
        // The Single piece picker scrolls its rows.
        if (ui.singlePicker.singleBox != null && mx >= ui.singlePicker.singleBox[0] && mx < ui.singlePicker.singleBox[0] + ui.singlePicker.singleBox[2] && my >= ui.singlePicker.singleBox[1] && my < ui.singlePicker.singleBox[1] + ui.singlePicker.singleBox[3]) {
            singleScroll = Math.max(0, singleScroll - (int) Math.signum(sy));
            return true;
        }
        // A panel over the preview (the Pieces panel, the joint menu, a tip) takes the wheel.
        Hit blocker = ui.blockerAt(mx, my);
        if (blocker != null && blocker != ui.linePanel.lineBlock && blocker != ui.linePanel.bigBlock && blocker != ui.materialsPanel.matBlock) return true;
        if (ui.materialsPanel.matListBox != null && mx >= ui.materialsPanel.matListBox[0] && mx < ui.materialsPanel.matListBox[0] + ui.materialsPanel.matListBox[2] && my >= ui.materialsPanel.matListBox[1] && my < ui.materialsPanel.matListBox[1] + ui.materialsPanel.matListBox[3]) {
            MaterialsView.scroll = Math.max(0, MaterialsView.scroll - (int) Math.signum(sy));
            return true;
        }
        if (ui.piecesPanel.cardBox != null && mx >= ui.piecesPanel.cardBox[0] && mx < ui.piecesPanel.cardBox[0] + ui.piecesPanel.cardBox[2] && my >= ui.piecesPanel.cardBox[1] && my < ui.piecesPanel.cardBox[1] + ui.piecesPanel.cardBox[3]) {
            PieceView.zoom = (float) Math.max(0.5, Math.min(4, PieceView.zoom * (sy > 0 ? 1.15 : 1 / 1.15)));
            return true;
        }
        if (mx >= ui.width - 4 - QUEUE_W && my < ui.height / 2.0 && ui.overPanel(mx, my)) {
            queueScroll = Math.max(0, queueScroll - (int) Math.signum(sy));
            return true;
        }
        if (decoFolder() != null && mx >= ui.palettePanel.paletteRect[0] && mx < ui.palettePanel.paletteRect[0] + ui.palettePanel.paletteRect[2] && my >= ui.palettePanel.paletteRect[1] && my < ui.palettePanel.paletteRect[1] + ui.palettePanel.paletteRect[3]) {
            decoScroll = Math.max(0, decoScroll - (int) Math.signum(sy));
            return true;
        }
        if (ui.overPanel(mx, my)) return true;
        // Shift+wheel on a hovered planned segment raises / lowers it, Ctrl+wheel just the hovered piece (a hut ghost keeps Shift).
        // Edit: what is under the cursor wins: a planned single (Shift / Ctrl + wheel raise it), else a segment; a
        // selected single takes Shift + wheel with nothing under the cursor.
        if ((hasShiftDown() || hasControlDown()) && LineView.active() && LineEdit.edit && !PlannerPlacing.isPlacing()
                && (LineSingle.hoverSingle >= 0 || LineView.hoverLine < 0 && hasShiftDown() && PlanView.singleSelected())) {
            LineSingle.singleWheel(LineSingle.hoverSingle >= 0 ? LineSingle.hoverSingle : PlanView.selected, sy);
            return true;
        }
        if ((hasShiftDown() || hasControlDown()) && !PlannerPlacing.isPlacing() && LineWheel.scrollStep(sy, hasShiftDown())) return true;
        // Shift+scroll raises / lowers the ghost; plain scroll moves the camera.
        if (PlannerPlacing.isPlacing() && hasShiftDown()) PlannerPlacing.raise((int) Math.signum(sy));
        else PlannerCamera.zoom(sy, mx / ui.width, my / ui.height);
        return true;
    }

    boolean keyImpl(int key, int scancode) {
        if (PlannerClient.TOGGLE.matches(key, scancode)) {
            Planner.exit(null);
            return true;
        }
        if (searchFocused || !search.isEmpty() && key == GLFW.GLFW_KEY_ESCAPE) {
            // The search field first: Esc clears it, Backspace edits; nothing else while it has the keyboard.
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                search = "";
                searchFocused = false;
            } else if (key == GLFW.GLFW_KEY_BACKSPACE && !search.isEmpty()) search = search.substring(0, search.length() - 1);
            else if (key == GLFW.GLFW_KEY_ENTER) searchFocused = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && LineEdit.dragging()) {
            LineEdit.cancelDrag();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && LineJointMenu.jointMenu) {
            LineJointMenu.closeJointMenu(false);
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB && LineView.active() && LineEdit.edit) {
            LineEdit.wholeMode = !LineEdit.wholeMode;
            return true;
        }
        if (LineView.active() && RouteView.on) {
            // Route mode: Esc backs out (a search or preview is cancelled; at the start the mode ends), Enter accepts.
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                if (!RouteView.back()) RouteView.reset();
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (RouteView.accept()) ui.toast(Component.translatable("mccitybuilder.route.accepted"));
                return true;
            }
        }
        // A single held by the mouse (pressed or lifted): only Esc counts (an Undo or edit key now would duplicate or lose it).
        if (LineSingle.singleHeld() && key != GLFW.GLFW_KEY_ESCAPE) return true;
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (LineSingle.cancelSingleDrag()) return true;
            if (roleOpen != null) {
                roleOpen = null;
                return true;
            }
            if (PlannerPlacing.isPlacing()) PlannerPlacing.back();
            else if (LineView.active() && LineEdit.edit) {
                if (!LineEdit.deselect()) LineEdit.toggleEdit();
            } else if (LineView.active() && LineView.start != null) LineView.finishChain();
            else if (LineView.active()) ui.useTool(LineView.tool);
            else if (PlanView.selectedLine() != null) PlanView.selectedLine = -1;
            else if (PlanView.hasSelection()) PlanView.selected = -1;
            else if (Planner.selected != null || Planner.selectedDeco != null) Planner.select(null);
            else Planner.exit(null);
            return true;
        }
        if (key == GLFW.GLFW_KEY_V) {
            PlannerCamera.togglePitch();
            return true;
        }
        if (PlannerPlacing.isPlacing()) {
            switch (key) {
                case GLFW.GLFW_KEY_R -> PlannerPlacing.rotatePlacing();
                case GLFW.GLFW_KEY_M -> PlannerPlacing.mirrorPlacing();
                case GLFW.GLFW_KEY_PAGE_UP -> PlannerPlacing.raise(1);
                case GLFW.GLFW_KEY_PAGE_DOWN -> PlannerPlacing.raise(-1);
                case GLFW.GLFW_KEY_G -> PlannerPlacing.snapToGround();
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                    if (PlannerPlacing.adjusting()) ui.place();
                }
                case GLFW.GLFW_KEY_UP -> PlannerPlacing.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.FORWARD, hasShiftDown());
                case GLFW.GLFW_KEY_DOWN -> PlannerPlacing.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.BACK, hasShiftDown());
                case GLFW.GLFW_KEY_LEFT -> PlannerPlacing.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.LEFT, hasShiftDown());
                case GLFW.GLFW_KEY_RIGHT -> PlannerPlacing.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.RIGHT, hasShiftDown());
                default -> {
                }
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_K) {
            ui.togglePlan();
            return true;
        }
        if (key == GLFW.GLFW_KEY_N || key == GLFW.GLFW_KEY_B) {
            ui.useTool(key == GLFW.GLFW_KEY_N ? "road" : "wall");
            return true;
        }
        // Edit: a selected single piece takes the entry keys (move, raise / lower, turn, mirror, delete); the rest go on.
        if (PlanView.singleSelected() && !PlannerPlacing.isPlacing() && entryKeys(key)) return true;
        if ((LineView.active() || PlanView.selectedLine() != null) && !PlannerPlacing.isPlacing()) {
            switch (key) {
                case GLFW.GLFW_KEY_BACKSPACE -> LineUndo.undo();
                case GLFW.GLFW_KEY_DELETE -> {
                    if (LineActions.removeHovered()) ui.toast(Component.translatable("mccitybuilder.line.removed"));
                }
                case GLFW.GLFW_KEY_R -> {
                    if (!LineSnapView.flipElbow()) LineOptions.toggleFlip();
                }
                case GLFW.GLFW_KEY_H -> LineOptions.cycleHeight(1);
                case GLFW.GLFW_KEY_PAGE_UP -> LineActions.raise(1);
                case GLFW.GLFW_KEY_PAGE_DOWN -> LineActions.raise(-1);
                case GLFW.GLFW_KEY_LEFT_BRACKET -> {
                    int[] li = LineView.levelInfo();
                    LineOptions.cycleLevel(-1, li[0], li[1] == 1);
                }
                case GLFW.GLFW_KEY_RIGHT_BRACKET -> {
                    int[] li = LineView.levelInfo();
                    LineOptions.cycleLevel(1, li[0], li[1] == 1);
                }
                case GLFW.GLFW_KEY_MINUS -> LineOptions.cycleFamily(-1);
                case GLFW.GLFW_KEY_EQUAL -> LineOptions.cycleFamily(1);
                case GLFW.GLFW_KEY_T, GLFW.GLFW_KEY_C -> LineJointMenu.cycleJoint(1);
                case GLFW.GLFW_KEY_X -> {
                    if (LineView.active()) LineEdit.toggleEdit();
                }
                case GLFW.GLFW_KEY_G -> LineActions.toggleGate();
                case GLFW.GLFW_KEY_F -> LineActions.fillGaps();
                default -> {
                    return false;
                }
            }
            return true;
        }
        if (PlanView.hasSelection()) {
            entryKeys(key);
            return true;
        }
        IBuildingView b = Planner.selected;
        if (b != null) {
            switch (key) {
                case GLFW.GLFW_KEY_DELETE -> {
                    if (removeOff(b) == null) {
                        click();
                        ui.selectionPanel.remove(b);
                    }
                }
                case GLFW.GLFW_KEY_U -> {
                    if (!b.isBuildingMaxLevel() && (!b.hasWorkOrder() || Planner.instant() && Planner.serverInstant())) {
                        click();
                        ui.selectionPanel.upgrade(b);
                    }
                }
                case GLFW.GLFW_KEY_P -> {
                    if (b.getBuildingLevel() > 0 && (!b.hasWorkOrder() || Planner.instant() && Planner.serverInstant())) {
                        click();
                        ui.selectionPanel.repair(b);
                    }
                }
                case GLFW.GLFW_KEY_O -> {
                    if (!Planner.remoteOpenOff()) b.openGui(false);
                }
                default -> {
                }
            }
        }
        return true;
    }
}
