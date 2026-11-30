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
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * The controls guide, coach tips and the edit-mode / single-piece key bars.
 */
final class GuideCoach {
    private final PlannerScreen ui;

    GuideCoach(PlannerScreen ui) {
        this.ui = ui;
    }

    /**
     * Single piece tool: at the cursor the piece's name, "flush" or "free", its turn and Y (the height offset); along
     * the bottom the keys. Both shrink to the screen: the key bar drops to its first parts, then ends in "…".
     */
    // The planned segment hovered (line tool, not drawing) and since when: its wheel-step hint shows after a short hover.
    static int stepHover = -1;
    static long stepHoverSince;

    /**
     * Edit: a selected single piece's keys in the bar under the toolbar; a planned segment hovered for a moment (line tool
     * or Edit): its wheel steps by the cursor. Both wrap to two rows (no hover needed).
     */
    void editBars(GuiGraphics g, int mx, int my) {
        // Between the palette and the line panel (its last box: it is drawn after this).
        int left = 4 + PALETTE_W + 4, right = Math.min(ui.width - 4 - QUEUE_W - 4, ui.linePanelBox == null ? ui.width : ui.linePanelBox[0] - 4), room = right - left;
        // Too narrow a gap between the panels: no bar (the controls guide still lists the keys).
        if (PlanView.singleSelected() && room >= 60) {
            com.volcanicmg.mccitybuilder.planner.Plan.Entry e = PlanView.entries.get(PlanView.selected);
            String name = e.path().substring(e.path().lastIndexOf('/') + 1).replace(".blueprint", "");
            List<String> rows = twoRows(name + " · " + Component.translatable("mccitybuilder.single.edit_keys").getString(), room - 8);
            int w = 0;
            for (String r : rows) w = Math.max(w, ui.font().width(r));
            w += 8;
            // Under Edit's own bar (the mode and Tab line) when it shows.
            int cx = left + (room - w) / 2, y = LineEdit.edit ? 64 : 48;
            g.fill(cx, y, cx + w, y + 2 + 10 * rows.size(), 0xC0000000);
            for (int k = 0; k < rows.size(); k++) g.drawString(ui.font(), rows.get(k), cx + 4, y + 2 + 10 * k, 0xFFFFD040, false);
        }
        int h = LineView.active() && LineView.start == null && LineSingle.hoverSingle < 0 && !LineEdit.dragging() && !RouteView.on ? LineView.hoverLine : -1;
        if (h >= PlanView.lines.size() || h >= 0 && PlanView.locked(PlanView.lines.get(h))) h = -1;
        long now = System.currentTimeMillis();
        if (h != stepHover) {
            stepHover = h;
            stepHoverSince = now;
        }
        if (h < 0 || LineSnapView.snap != null || now - stepHoverSince < 700 || ui.overPanel(mx, my)) return;
        List<String> rows = twoRows(Component.translatable("mccitybuilder.line.step_keys").getString(), Math.min(200, ui.width - 16));
        int w = 0;
        for (String r : rows) w = Math.max(w, ui.font().width(r));
        w += 8;
        int bh = 4 + 10 * rows.size(), x = Math.max(4, Math.min(mx + 14, ui.width - 4 - w)), y = ui.stackLabel("step", x, my + 22 + bh > ui.height - 4 ? Math.max(4, my - 10 - bh) : my + 22, w, bh);
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        g.fill(x, y, x + w, y + bh, 0xC0101020);
        for (int k = 0; k < rows.size(); k++) g.drawString(ui.font(), rows.get(k), x + 4, y + 3 + 10 * k, 0xFFC0C0C0, false);
        g.pose().popPose();
    }

    void singleHints(GuiGraphics g, int mx, int my) {
        if (PlannerPlacing.single == null) {
            editBars(g, mx, my);
            return;
        }
        BlockPos at = PlannerPlacing.anchor();
        String name = PlannerPlacing.placingName();
        if (at != null) {
            String why = PlannerPlacing.invalidReason == null || PlannerPlacing.invalidReason.equals("loading") ? "" : " · " + Component.translatable("mccitybuilder.invalid." + PlannerPlacing.invalidReason).getString();
            String l1 = name + " · " + Component.translatable(PlannerPlacing.singleFace != null ? "mccitybuilder.single.flush" : "mccitybuilder.single.free").getString() + why;
            String l2 = Component.translatable("mccitybuilder.single.where", PlannerPlacing.rotation.ordinal() % 4 * 90, at.getY(), PlannerPlacing.place.offsetLabel()).getString();
            // Each line wraps to at most two rows (the last cut with an ellipsis), like the line tools' cursor warning: no hover needed.
            int room = Math.min(220, ui.width - 16);
            List<String> rows = new ArrayList<>(), r1 = twoRows(l1, room), r2 = twoRows(l2, room);
            rows.addAll(r1);
            rows.addAll(r2);
            int w = 0;
            for (String r : rows) w = Math.max(w, ui.font().width(r));
            w += 8;
            int bh = 4 + 10 * rows.size(), x = Math.max(4, Math.min(mx + 14, ui.width - 4 - w)), y = ui.stackLabel("single", x, my + 10 + bh > ui.height - 4 ? Math.max(4, my - 10 - bh) : my + 10, w, bh);
            g.pose().pushPose();
            g.pose().translate(0, 0, 300);
            g.fill(x, y, x + w, y + bh, 0xE0101020);
            g.fill(x, y, x + w, y + 1, 0xFF4FD8F0);
            for (int k = 0; k < rows.size(); k++)
                g.drawString(ui.font(), rows.get(k), x + 4, y + 3 + 10 * k, k < r1.size() ? why.isEmpty() ? 0xFF4FD8F0 : 0xFFFF7070 : 0xFFC0C0C0, false);
            g.pose().popPose();
        }
        // The keys under the top toolbar, between the palette and the queue panel: two rows, like Edit's bar (still cut: whole on hover).
        String keys = name + " · " + Component.translatable("mccitybuilder.single.keys").getString();
        int left = 4 + PALETTE_W + 4, right = Math.min(ui.width - 4 - QUEUE_W - 4, ui.linePanelBox == null ? ui.width : ui.linePanelBox[0] - 4), room = right - left;
        if (room < 60) return;
        List<String> rows = twoRows(keys, room - 8);
        int w = 0;
        for (String r : rows) w = Math.max(w, ui.font().width(r));
        w += 8;
        int cx = left + (room - w) / 2, y = 48, bh = 2 + 10 * rows.size();
        g.fill(cx, y, cx + w, y + bh, 0xC0000000);
        for (int k = 0; k < rows.size(); k++) g.drawString(ui.font(), rows.get(k), cx + 4, y + 2 + 10 * k, 0xFFFFD040, false);
        if (!String.join(" ", rows).equals(keys)) ui.fitTips.add(new Hit(cx, y, w, bh, null, Component.literal(keys)));
    }

    /** @return the text wrapped to {@code w}, at most two rows (the second cut with an ellipsis) */
    List<String> twoRows(String text, int w) {
        List<String> rows = LineHelp.wrap(text, w, ui.font()::width);
        if (rows.size() > 2) rows = List.of(rows.get(0), String.join(" ", rows.subList(1, rows.size())));
        // A single word longer than a row is cut too.
        return rows.stream().map(r -> com.volcanicmg.mccitybuilder.planner.EndMark.fit(r, w, ui.font()::width)).toList();
    }

    /** Where the view centre is beyond the player's entity tracking range: citizens there aren't sent, so say so (no stale dots). */
    void citizenRangeHint(GuiGraphics g) {
        if (!com.volcanicmg.mccitybuilder.Config.SHOW_CITIZENS.get() || ui.minecraft().player == null || PlannerCamera.drone == null) return;
        var hit = PlannerCamera.pick(0.5, 0.5);
        double x = hit != null ? hit.getLocation().x : PlannerCamera.drone.x, z = hit != null ? hit.getLocation().z : PlannerCamera.drone.z;
        int range = OverlayView.citizenRange();
        if (Math.hypot(x - ui.minecraft().player.getX(), z - ui.minecraft().player.getZ()) <= range) return;
        String t = Component.translatable("mccitybuilder.citizens.out_of_range", range).getString();
        t = ui.fit(t, 8, ui.height - 16, ui.width - 16);
        int w = ui.font().width(t) + 8, cx = (ui.width - w) / 2, y = ui.height - 16;
        g.fill(cx, y, cx + w, y + 12, 0x90000000);
        g.drawString(ui.font(), t, cx + 4, y + 2, 0xFFE0E0E0, false);
    }

    /**
     * The line tool's first-use tips, one at a time ({@link LineHelp#TIPS}): a small panel above the screen centre, or
     * left of the line panel for the edit-mode tip, with Skip and Next (Got it on the last); done or skipped, they
     * don't come back (the help screen's Replay tips does).
     */
    void coachTip(GuiGraphics g, int mx, int my) {
        // The Route tip (once, the first time Route is turned on) waits for the line tips to finish.
        boolean route = tipStep < 0 && routeTip && RouteView.on;
        if (!route && tipStep < 0 || !LineView.active()) {
            if (!LineView.active()) ui.linePanelBox = null;
            return;
        }
        String[] tip = route ? new String[]{"route", "panel"} : LineHelp.TIPS.get(tipStep);
        int tp = LineHelp.TIP_PAD, w = LineHelp.TIP_W;
        List<String> lines = LineHelp.wrap(Component.translatable("mccitybuilder.tip." + tip[0]).getString(), w - 2 * tp, ui.font()::width);
        int h = tp + 11 + lines.size() * 10 + 4 + 16 + tp;
        // Under the top bar, out of the drawing's way.
        int x = (ui.width - w) / 2, y = 40;
        if (tip[1].equals("panel") && ui.linePanelBox != null && ui.linePanelBox[0] - w - 6 >= 0) {
            x = ui.linePanelBox[0] - w - 6;
            y = Math.min(ui.height - h - 4, ui.linePanelBox[1] + 4);
        }
        // Always fully on screen.
        x = Math.max(4, Math.min(x, ui.width - 4 - w));
        y = Math.max(4, Math.min(y, ui.height - 4 - h));
        ui.panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        g.drawString(ui.font(), ui.fit((route ? Component.translatable("mccitybuilder.tip.route_title") : Component.translatable("mccitybuilder.tip.step", tipStep + 1, LineHelp.TIPS.size())).getString(),
                x + tp, y + tp - 1, w - 2 * tp), x + tp, y + tp, 0xFF206080, false);
        for (int i = 0; i < lines.size(); i++) g.drawString(ui.font(), lines.get(i), x + tp, y + tp + 11 + i * 10, VanillaUi.LABEL, false);
        boolean last = route || tipStep == LineHelp.TIPS.size() - 1;
        String[] keys = last ? new String[]{"done"} : new String[]{"skip", "next"};
        int bw = 50, by = y + h - tp - 16;
        for (int i = 0; i < keys.length; i++) {
            int bx = x + w - tp - (keys.length - i) * (bw + 2) + 2;
            boolean over = mx >= bx && mx < bx + bw && my >= by && my < by + 16;
            VanillaUi.button(g, bx, by, bw, 16, false, false, over);
            VanillaUi.buttonLabel(g, ui.font(), Component.translatable("mccitybuilder.tip." + keys[i]).getString(), bx, by, bw, 16, VanillaUi.INK);
            boolean next = keys[i].equals("next");
            // Before every other hit: the tip lies on top.
            ui.hits.add(0, new Hit(bx, by, bw, 16, () -> {
                if (next) tipStep++;
                else if (route) {
                    routeTip = false;
                    Config.ROUTE_TIP_SEEN.set(true);
                    Config.ROUTE_TIP_SEEN.save();
                } else {
                    tipStep = -1;
                    Config.LINE_TIPS_SEEN.set(true);
                    Config.LINE_TIPS_SEEN.save();
                }
            }, null));
        }
        // After its buttons: the tip's body takes clicks and tooltips too.
        ui.hits.add(keys.length, new Hit(x, y, w, h, BLOCK, null));
    }

    /** @return the width the controls guide takes at the right edge (just its "?" button while closed) */
    int guideRoom() {
        return guideFits() ? Hints.WIDTH : 20;
    }

    /** @return true when the guide is on and there is room for it beside the palette and the line panel (else just "?") */
    boolean guideFits() {
        return Config.SHOW_HINTS.get() && ui.width >= 4 + PALETTE_W + 4 + 220 + 4 + Hints.WIDTH + 4;
    }

    void guide(GuiGraphics g, int mx, int my) {
        int w = Hints.WIDTH, x = ui.width - 4 - w;
        boolean open = guideFits();
        String state = guideState();
        com.volcanicmg.mccitybuilder.planner.Plan.Line sl = PlanView.selectedLine();
        Hints.Ctx ctx = new Hints.Ctx(sl != null ? sl.isWall() : LineView.wall(), LineView.active() && !LineActions.fillTargets().isEmpty());
        // The camera keys only while nothing else is going on; the guide must stay below the queue panel.
        List<String> ids = state.equals("browse") ? List.of(state, "view") : List.of(state);
        boolean all = Config.ALL_HINTS.get();
        Hints.Laid laid = open ? Hints.layout(ids, all, ctx, GuideCoach::hintText, ui.font()::width) : null;
        int room = ui.height - 8 - ui.queuePanel.queueBottom;
        // Too tall: the main controls only, then without the camera, then just the "?" button.
        if (open && all && Hints.PAD + 20 + laid.height() + Hints.PAD > room) laid = Hints.layout(ids, false, ctx, GuideCoach::hintText, ui.font()::width);
        if (open && Hints.PAD + 20 + laid.height() + Hints.PAD > room) laid = Hints.layout(List.of(state), false, ctx, GuideCoach::hintText, ui.font()::width);
        if (open && Hints.PAD + 20 + laid.height() + Hints.PAD > room) open = false;
        int h = open ? Hints.PAD + 20 + laid.height() + Hints.PAD : 20;
        int y = ui.height - 4 - h;
        int bx = open ? x + w - 4 - 18 : ui.width - 4 - 20, by = open ? y + 4 : y, bs = open ? 18 : 20;
        if (open) {
            ui.panels.add(new int[]{x, y, w, h});
            VanillaUi.panel(g, x, y, w, h);
            g.drawString(ui.font(), Component.translatable("mccitybuilder.hint.title"), x + Hints.PAD + 1, y + Hints.PAD + 2, VanillaUi.LABEL, false);
            // All / Less, left of the "?" button.
            String al = Component.translatable(all ? "mccitybuilder.hint.less" : "mccitybuilder.hint.all").getString();
            int aw = ui.font().width(al) + 10, ax = x + w - 4 - 18 - 2 - aw, ay = y + 4;
            boolean overA = mx >= ax && mx < ax + aw && my >= ay && my < ay + 18;
            VanillaUi.button(g, ax, ay, aw, 18, false, false, overA);
            g.drawString(ui.font(), al, ax + 5, ay + 5, VanillaUi.INK, false);
            ui.hits.add(new Hit(ax, ay, aw, 18, () -> {
                Config.ALL_HINTS.set(!Config.ALL_HINTS.get());
                Config.ALL_HINTS.save();
            }, Component.translatable("mccitybuilder.hint.all.tip")));
            // The road / wall help, left of All while a line tool is on.
            if (LineView.active()) {
                String hl = Component.translatable("mccitybuilder.hint.help").getString();
                int hw = ui.font().width(hl) + 10, hx = ax - 2 - hw;
                boolean overH = mx >= hx && mx < hx + hw && my >= ay && my < ay + 18;
                VanillaUi.button(g, hx, ay, hw, 18, false, false, overH);
                g.drawString(ui.font(), hl, hx + 5, ay + 5, VanillaUi.INK, false);
                ui.hits.add(new Hit(hx, ay, hw, 18, () -> ui.minecraft().setScreen(new PonderScreen()), Component.translatable("mccitybuilder.help.button")));
            }
            int cx = x + Hints.PAD, cy = y + Hints.PAD + 20;
            for (Hints.Item it : laid.items()) {
                if (it.cap()) ui.keyCap(g, cx + it.x(), cy + it.y(), it.w(), it.text());
                else if (it.title()) {
                    g.drawString(ui.font(), it.text(), cx + it.x() + 1, cy + it.y(), VanillaUi.LABEL, false);
                    g.fill(cx, cy + it.y() + 9, cx + it.w(), cy + it.y() + 10, VanillaUi.SLOT);
                } else g.drawString(ui.font(), it.text(), cx + it.x(), cy + it.y(), 0xFF555555, false);
            }
        } else ui.panels.add(new int[]{bx, by, bs, bs});
        boolean over = mx >= bx && mx < bx + bs && my >= by && my < by + bs;
        VanillaUi.button(g, bx, by, bs, bs, false, false, over);
        g.drawString(ui.font(), "?", bx + (bs - ui.font().width("?")) / 2 + 1, by + (bs - 8) / 2, VanillaUi.INK, false);
        ui.hits.add(new Hit(bx, by, bs, bs, () -> {
            Config.SHOW_HINTS.set(!Config.SHOW_HINTS.get());
            Config.SHOW_HINTS.save();
        }, Component.translatable("mccitybuilder.hint.toggle")));
    }

    /**
     * A selected plan entry's keys: move (camera-relative), raise / lower, rotate, mirror, level, delete.
     *
     * @return false for a key it doesn't take
     */
    static boolean entryKeys(int key) {
        int far = hasShiftDown() ? 5 : 1;
        float yaw = PlannerCamera.drone == null ? 0 : PlannerCamera.drone.yaw;
        com.volcanicmg.mccitybuilder.planner.PlacementState.Dir dir = switch (key) {
            case GLFW.GLFW_KEY_UP -> com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.FORWARD;
            case GLFW.GLFW_KEY_DOWN -> com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.BACK;
            case GLFW.GLFW_KEY_LEFT -> com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.LEFT;
            case GLFW.GLFW_KEY_RIGHT -> com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.RIGHT;
            default -> null;
        };
        if (dir != null) {
            int[] d = com.volcanicmg.mccitybuilder.planner.PlacementState.step(yaw, dir, far);
            PlanView.move(d[0], 0, d[1]);
        }
        switch (key) {
            case GLFW.GLFW_KEY_PAGE_UP -> PlanView.move(0, 1, 0);
            case GLFW.GLFW_KEY_PAGE_DOWN -> PlanView.move(0, -1, 0);
            case GLFW.GLFW_KEY_R -> PlanView.rotate(false);
            case GLFW.GLFW_KEY_M -> PlanView.rotate(true);
            case GLFW.GLFW_KEY_LEFT_BRACKET, GLFW.GLFW_KEY_RIGHT_BRACKET -> {
                // Huts only: with a single selected, the line tool's level keys.
                if (PlanView.singleSelected()) return false;
                PlanView.level(key == GLFW.GLFW_KEY_LEFT_BRACKET ? -1 : 1);
            }
            case GLFW.GLFW_KEY_DELETE -> PlanView.delete();
            case GLFW.GLFW_KEY_BACKSPACE -> {
                // A single's Backspace is the line tool's Undo; a hut's or decoration's removes it.
                if (PlanView.singleSelected()) return false;
                PlanView.delete();
            }
            default -> {
                return dir != null;
            }
        }
        return true;
    }

    /** @return the controls guide's state ({@link Hints#SECTIONS}): what the player is doing right now */
    static String guideState() {
        if (PlannerPlacing.adjusting()) return "adjusting";
        if (PlannerPlacing.isPlacing()) return PlannerPlacing.deco != null ? "placing_deco" : "placing";
        if (LineView.active()) {
            if (LineEdit.edit) {
                if (LineEdit.selectedJoint != null) return "line_edit_joint";
                if (PlanView.singleSelected()) return "line_edit_single";
                com.volcanicmg.mccitybuilder.planner.Plan.Line sl = PlanView.selectedLine();
                if (sl != null) return PlanView.locked(sl) ? "line_edit_built" : "line_edit_segment";
                return "line_edit";
            }
            if (LineView.start != null) return "connect".equals(LineSnapView.snap) ? "line_connect" : "line_draw";
            return "line_idle";
        }
        if (PlanView.hasSelection()) return PlanView.entries.get(PlanView.selected).isHut() ? "planned" : "planned_deco";
        if (Planner.selected != null) return "selected";
        if (Planner.selectedDeco != null) return "selected_deco";
        return "browse";
    }

    static String hintText(String key) {
        return key.equals("@toggle") ? PlannerClient.TOGGLE.getTranslatedKeyMessage().getString() : Component.translatable(key).getString();
    }
}
