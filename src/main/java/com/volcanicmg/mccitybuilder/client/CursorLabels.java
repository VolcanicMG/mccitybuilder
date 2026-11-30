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
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.LinePanel.*;
import static com.volcanicmg.mccitybuilder.client.PalettePanel.*;
import static com.volcanicmg.mccitybuilder.client.QueuePanel.*;
import static com.volcanicmg.mccitybuilder.client.SelectionPanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * Labels and badges by the cursor and over segment ends: the length readout, warnings, the snap badge, end badges and the edit-mode overlay.
 */
final class CursorLabels {
    private final PlannerScreen ui;

    CursorLabels(PlannerScreen ui) {
        this.ui = ui;
    }

    /**
     * In the world while drawing: the live segment's length and piece count at its midpoint, and at the cursor the
     * short-gap hint, "too short", or a refused click's hint.
     */
    void lineLabels(GuiGraphics g, int mx, int my) {
        if (!LineView.active()) return;
        endBadges(g);
        String warn = null;
        int warnColour = 0xFFFFC040;
        if (LineView.start != null && LineView.end != null && LineView.liveLen > 1) {
            boolean fits = com.volcanicmg.mccitybuilder.planner.LineSnap.canDrop(LineView.liveLen, LineView.liveNeed);
            Component t = fits ? Component.translatable("mccitybuilder.line.label", LineView.liveLen, LineView.live.size())
                    : LineView.liveNeed == Integer.MAX_VALUE ? Component.translatable("mccitybuilder.line.no_fit")
                    : Component.translatable("mccitybuilder.line.too_short", LineView.liveNeed);
            double wx = (LineView.start[0] + LineView.end[0]) / 2.0 + 0.5, wz = (LineView.start[1] + LineView.end[1]) / 2.0 + 0.5;
            Integer gy = Planner.groundAt((int) Math.floor(wx), (int) Math.floor(wz));
            int top = 0;
            for (PieceCatalog.Placed p : LineView.live) top = Math.max(top, p.y0() + p.h());
            double[] ndc = PlannerCamera.project(wx, Math.max(top, (gy == null ? 64 : gy) + 2) + 1, wz);
            if (ndc != null && Math.abs(ndc[0]) <= 1 && Math.abs(ndc[1]) <= 1) {
                int tw = Math.min(ui.font().width(t), ui.width - 14), sx = Math.max(7 + tw / 2, Math.min((int) Math.round((ndc[0] + 1) / 2 * ui.width), ui.width - 7 - tw / 2)),
                        sy = (int) Math.round((1 - ndc[1]) / 2 * ui.height);
                // Clear of the line panel (it would cover the readout's end).
                if (ui.linePanelBox != null && sy + 6 > ui.linePanelBox[1] && sx + tw / 2 + 5 > ui.linePanelBox[0]) sx = Math.max(7 + tw / 2, ui.linePanelBox[0] - 5 - tw / 2);
                String ts = ui.fit(t.getString(), sx - tw / 2, sy - 5, tw);
                tw = ui.font().width(ts);
                // Over the panels like the cursor labels, stacked clear of the end badges.
                int ty = ui.onPanel(sx - tw / 2 - 3, sy - 6, tw + 6, 12) ? Integer.MIN_VALUE : ui.stackLabel("readout", sx - tw / 2 - 3, sy - 6, tw + 6, 12);
                if (ty != Integer.MIN_VALUE && !ui.onPanel(sx - tw / 2 - 3, ty, tw + 6, 12)) {
                g.pose().pushPose();
                g.pose().translate(0, 0, 300);
                g.fill(sx - tw / 2 - 3, ty, sx + tw / 2 + 3, ty + 12, 0xC0202020);
                g.drawString(ui.font(), ts, sx - tw / 2, ty + 2, fits ? 0xFFFFFFFF : 0xFFFF8080, false);
                g.pose().popPose();
                }
            }
            if (!fits) {
                warn = t.getString();
                warnColour = 0xFFFF8080;
            } else if (LineView.liveClash) {
                warn = Component.translatable(LineView.liveEndHit ? "mccitybuilder.line.overlaps_built" : "mccitybuilder.line.crossing").getString();
                warnColour = 0xFFFF8080;
            } else if (LineView.liveShort > 0) warn = Component.translatable(LineView.liveShort == 1 ? "mccitybuilder.line.short_one" : "mccitybuilder.line.short", LineView.liveShort).getString();
        }
        // What snapped, under the hint: a badge with the joint's piece icon, in the state's colour (cyan snapped, green
        // its result shown or fitting, red when it can't be built there, saying why).
        String icon = null;
        if (LineSnapView.snap != null && warn == null) {
            icon = LineSnapView.snapIcon();
            warn = Component.translatable("mccitybuilder.line.snap." + LineSnapView.snap, LineSnapView.snapPieces).getString();
            warnColour = LineSnapView.probe || LineView.start != null ? 0xFF80FF80 : 0xFF80E0FF;
            if (LineSnapView.probeWhy != null) {
                warn = Component.translatable("mccitybuilder.line." + LineSnapView.probeWhy).getString();
                warnColour = 0xFFFF8080;
            }
        }
        // A connect says so even over a warning (it shares the line).
        // A connect says so even over a warning, kept short (the panel's status line says why and how to fix it).
        else if ("connect".equals(LineSnapView.snap))
            warn = LineView.liveShort > 0 ? Component.translatable(LineView.liveShort == 1 ? "mccitybuilder.line.connect_gap_one" : "mccitybuilder.line.connect_gap", LineView.liveShort).getString()
                    : Component.translatable("mccitybuilder.line.snap.connect").getString() + " · " + warn;
        // Snapped with a problem (a gap, a clash): the same badge, amber / red, saying what's wrong.
        if (icon == null && LineSnapView.snap != null && warn != null && !"connect".equals(LineSnapView.snap)) icon = LineSnapView.snapIcon();
        if (LineWheel.stepText() != null && LineView.start == null) {
            icon = null;
            warn = LineWheel.stepText();
            warnColour = 0xFFFFC040;
        }
        if (RouteView.on) {
            icon = null;
            warn = RouteView.status().getString();
            warnColour = RouteView.phase == RouteView.Phase.FAILED ? 0xFFFF8080 : 0xFF80E0FF;
        }
        if (LineView.flash != null && System.currentTimeMillis() < LineView.flashUntil) {
            icon = null;
            warn = Component.translatable(LineView.flash, LineView.flashArg).getString();
            warnColour = 0xFFFF8080;
        }
        if (warn == null || ui.overPanel(mx, my)) return;
        // Over the panels' item icons (z 150 + 200), like the single piece's label.
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        if (icon != null) snapBadge(g, mx, my, icon, warn, warnColour);
        else cursorWarn(g, mx, my, warn, warnColour);
        g.pose().popPose();
    }

    // The cursor's warning / hint box: at most two lines (the last cut with an ellipsis), on screen, stacked clear.
    void cursorWarn(GuiGraphics g, int mx, int my, String warn, int warnColour) {
        // At most two lines (the last cut with an ellipsis), the box grows with them and stays on screen.
        int room = Math.min(240, ui.width - 14);
        List<String> rows = LineHelp.wrap(warn, room, ui.font()::width);
        if (rows.size() > 2) rows = List.of(rows.get(0), com.volcanicmg.mccitybuilder.planner.EndMark.fit(String.join(" ", rows.subList(1, rows.size())), room, ui.font()::width));
        int w = 0;
        for (String r : rows) w = Math.max(w, ui.font().width(r));
        int bh = 3 + 10 * rows.size();
        // Left of the cursor when it would run into the line panel or off the screen.
        int lx = mx + 10, limit = ui.linePanelBox != null && my + 10 + bh > ui.linePanelBox[1] ? ui.linePanelBox[0] : ui.width - 4;
        if (lx + w + 6 > limit) lx = mx - 16 - w;
        // Always fully on screen.
        lx = Math.max(4, Math.min(lx, ui.width - 4 - w - 6));
        int ly = ui.stackLabel("warn", lx, my + 10 + bh > ui.height - 4 ? my - 10 - bh : my + 10, w + 6, bh);
        g.fill(lx, ly, lx + w + 6, ly + bh, 0xC0202020);
        int ink = LineSnapView.snap != null && warnColour == 0xFFFFC040 && LineView.liveShort == 0 ? 0xFF80E0FF : warnColour;
        for (int k = 0; k < rows.size(); k++) g.drawString(ui.font(), rows.get(k), lx + 3, ly + 3 + 10 * k, ink, false);
    }

    // The snap badge's text when it last changed, and since when (its border pulses briefly on a new target).
    static String badgeText;
    static long badgeSince;

    /**
     * The snap label beside the cursor: a raised dark badge with a thin border and text in the state's colour and the
     * Pieces panel's icon of the joint it makes; at most two lines (cut with an ellipsis), kept on screen and clear of
     * the line panel. Its border pulses for a moment when the target changes.
     */
    void snapBadge(GuiGraphics g, int mx, int my, String icon, String text, int colour) {
        if (!text.equals(badgeText)) {
            badgeText = text;
            badgeSince = System.currentTimeMillis();
        }
        int room = Math.max(40, Math.min(220, ui.width - 14 - 24));
        List<String> rows = LineHelp.wrap(text, room, ui.font()::width);
        if (rows.size() > 2) rows = List.of(rows.get(0), String.join(" ", rows.subList(1, rows.size())));
        // Each row fits (a single word wider than the room is cut too).
        rows = rows.stream().map(r -> com.volcanicmg.mccitybuilder.planner.EndMark.fit(r, room, ui.font()::width)).toList();
        int tw = 0;
        for (String r : rows) tw = Math.max(tw, ui.font().width(r));
        int bw = 4 + 16 + 4 + tw + 5, bh = Math.max(20, 6 + 10 * rows.size());
        int lx = mx + 12, limit = ui.linePanelBox != null && my + 12 + bh > ui.linePanelBox[1] ? ui.linePanelBox[0] : ui.width - 4;
        if (lx + bw > limit) lx = mx - 14 - bw;
        lx = Math.max(4, Math.min(lx, ui.width - 4 - bw));
        int ly = ui.stackLabel("badge", lx, my + 12 + bh > ui.height - 4 ? my - 12 - bh : my + 12, bw, bh);
        long age = System.currentTimeMillis() - badgeSince;
        // A new target: the border glows brighter, easing back over 400 ms.
        float glow = age < 400 ? 1f - age / 400f : 0f;
        int edge = colour & 0xFFFFFF | (int) (0x90 + 0x6F * glow) << 24;
        g.fill(lx + 2, ly + 2, lx + bw + 2, ly + bh + 2, 0x70000000);
        g.fill(lx, ly, lx + bw, ly + bh, 0xE0141414);
        g.fill(lx, ly, lx + bw, ly + 1, edge);
        g.fill(lx, ly + bh - 1, lx + bw, ly + bh, edge);
        g.fill(lx, ly, lx + 1, ly + bh, edge);
        g.fill(lx + bw - 1, ly, lx + bw, ly + bh, edge);
        // A faint inner highlight along the top: raised, not flat.
        g.fill(lx + 1, ly + 1, lx + bw - 1, ly + 2, 0x30FFFFFF);
        PanelIcons.draw(g, icon, lx + 4, ly + (bh - 16) / 2, 1, false);
        int ty = ly + (bh - 10 * rows.size()) / 2 + 1;
        for (int k = 0; k < rows.size(); k++) g.drawString(ui.font(), rows.get(k), lx + 24, ty + 10 * k, colour, true);
    }

    /**
     * Over a snapped end (and an end that can't take the segment): a small badge above it, billboarded, naming the joint
     * the new segment makes and the joint check's verdict ("L \u00b7 fits": green fits, grey minor, amber a real problem), or
     * why it can't join. The box is sized to its text, wrapped onto at most two rows.
     */
    void endBadges(GuiGraphics g) {
        if (LineEdit.edit || RouteView.on || LineView.start == null) return;
        for (EndMarkers.Marker m : EndMarkers.all()) {
            var st = EndMarkers.state(m);
            if (st != com.volcanicmg.mccitybuilder.planner.EndMark.State.SNAPPED && st != com.volcanicmg.mccitybuilder.planner.EndMark.State.BLOCKED) continue;
            String text;
            int ink;
            boolean ok = st == com.volcanicmg.mccitybuilder.planner.EndMark.State.SNAPPED;
            if (!ok) {
                text = EndMarkers.blocked(m);
                ink = 0xFFFFB347;
            } else {
                String joint = EndMarkers.joint(m);
                if (joint == null || joint.equals("straight") || joint.equals("end")) continue;
                var v = EndMarkers.verdict(m);
                String word = "connect".equals(LineSnapView.snap) ? Component.translatable("mccitybuilder.line.snap.connect").getString() : Component.translatable("mccitybuilder.endpoint.word." + joint).getString();
                text = v == null ? word : Component.translatable("mccitybuilder.endpoint.badge", word, Component.translatable("mccitybuilder.endpoint.verdict." + v.name().toLowerCase(java.util.Locale.ROOT)).getString()).getString();
                ink = v == com.volcanicmg.mccitybuilder.planner.EndMark.Verdict.PROBLEM ? 0xFFFFB347 : v == com.volcanicmg.mccitybuilder.planner.EndMark.Verdict.MINOR ? 0xFF9AA3AD : 0xFF5FE36A;
            }
            if (text == null) continue;
            double[] p = PlannerCamera.project(m.x() + 0.5, LineView.groundY(m.x(), m.z()) + 3, m.z() + 0.5);
            if (p == null || Math.abs(p[0]) > 1 || Math.abs(p[1]) > 1) continue;
            int sx = (int) Math.round((p[0] + 1) / 2 * ui.width), sy = (int) Math.round((1 - p[1]) / 2 * ui.height);
            // Up to two rows of 180 px (the longest reason fits), the box growing with them.
            List<String> rows = ui.guideCoach.twoRows(text, Math.min(180, ui.width - 26));
            int tw = 0;
            for (String r : rows) tw = Math.max(tw, ui.font().width(r));
            int bh = 4 + 10 * rows.size(), bw = tw + 22, bx = sx - 9, by = Math.max(2, sy - 2 - bh);
            // Would run off the right edge: it flips to the other side of the end.
            if (bx + bw > ui.width - 2) bx = sx + 9 - bw;
            bx = Math.max(2, Math.min(bx, ui.width - 2 - bw));
            if (ui.onPanel(bx - 1, by - 1, bw + 2, bh + 2)) continue;
            by = ui.stackLabel("end" + m.x() + "," + m.z(), bx - 1, by - 1, bw + 2, bh + 2) + 1;
            if (ui.onPanel(bx - 1, by - 1, bw + 2, bh + 2)) continue;
            g.pose().pushPose();
            g.pose().translate(0, 0, 300);
            g.fill(bx - 1, by - 1, bx + bw + 1, by + bh + 1, ink);
            g.fill(bx, by, bx + bw, by + bh, 0xFF100010);
            PanelIcons.draw(g, ok ? "okb" : "warnb", bx + 3, by + (bh - 8) / 2, 1, false);
            for (int k = 0; k < rows.size(); k++) g.drawString(ui.font(), rows.get(k), bx + 16, by + 3 + 10 * k, ink, false);
            g.pose().popPose();
        }
    }

    /**
     * Edit mode on screen: a node at every segment end / joint and a handle in every segment's middle (constant size,
     * picked within 12 GUI pixels, nodes before handles; white idle, yellow hovered, cyan selected, green / red while
     * a drag fits / doesn't), the joint types over the joints, a label for the selection, a status line while dragging,
     * a banner, and a hint at the cursor for what a click or drag does.
     */
    void editOverlay(GuiGraphics g, int mx, int my) {
        if (!LineView.active() || !LineEdit.edit) {
            LineEdit.hoverJoint = null;
            LineEdit.hoverMid = -1;
            return;
        }
        List<double[]> hs = new ArrayList<>();
        List<Object> what = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        List<com.volcanicmg.mccitybuilder.planner.Plan.Line> ls = PlanView.lines;
        // No node where a built joint piece stands, no handle on a built segment (a click on its body still selects it);
        // other nodes at built segments open the joint menu but don't drag.
        for (var l : ls)
            for (int[] e : l.ends())
                if (seen.add(com.volcanicmg.mccitybuilder.planner.Plan.cell(e[0], e[1])) && !com.volcanicmg.mccitybuilder.planner.Plan.builtJointAt(PlanView.builtPieces.values(), e)) {
                    double[] p = ui.screen(e[0], e[1], 1.5);
                    if (p != null) {
                        hs.add(new double[]{p[0], p[1], 0});
                        what.add(e);
                    }
                }
        for (int i = 0; i < ls.size(); i++) {
            var l = ls.get(i);
            if (PlanView.locked(l)) continue;
            double[] p = ui.screen((l.x0() + l.x1()) / 2, (l.z0() + l.z1()) / 2, 1.5);
            if (p != null) {
                hs.add(new double[]{p[0], p[1], 1});
                what.add(i);
            }
        }
        int hv = ui.overPanel(mx, my) || LineEdit.dragging() ? -1 : com.volcanicmg.mccitybuilder.planner.LineSnap.pickHandle(hs, mx, my, 12);
        if (!LineEdit.dragging()) {
            LineEdit.hoverJoint = hv >= 0 && hs.get(hv)[2] == 0 ? (int[]) what.get(hv) : null;
            LineEdit.hoverMid = hv >= 0 && hs.get(hv)[2] == 1 ? (Integer) what.get(hv) : -1;
        }
        // Joint types over the joints (from the last layout): "corner", "T · gap 4 (tower: 0)".
        for (var en : PlanView.jointNotes.entrySet()) {
            int jx = com.volcanicmg.mccitybuilder.planner.Plan.cellX(en.getKey()), jz = com.volcanicmg.mccitybuilder.planner.Plan.cellZ(en.getKey());
            double[] p = ui.screen(jx, jz, 5);
            if (p == null) continue;
            int[] n = en.getValue();
            String t = Component.translatable("mccitybuilder.line.role." + com.volcanicmg.mccitybuilder.planner.PieceSets.Role.values()[n[0]].name().toLowerCase(java.util.Locale.ROOT)).getString()
                    + (n[1] > 0 ? " · " + Component.translatable("mccitybuilder.edit.gap", n[1]).getString() + (n[2] >= 0 && n[2] < n[1] ? " " + Component.translatable("mccitybuilder.edit.try_tower", n[2]).getString() : "") : "")
                    + (PlanView.jointGapAir.contains(en.getKey()) ? " · " + Component.translatable("mccitybuilder.edit.gap_air").getString() : "");
            int tw = ui.font().width(t);
            g.fill((int) p[0] - tw / 2 - 2, (int) p[1] - 5, (int) p[0] + tw / 2 + 2, (int) p[1] + 5, 0xA0202020);
            g.drawString(ui.font(), t, (int) p[0] - tw / 2, (int) p[1] - 4, n[1] > 0 ? 0xFFFFC040 : 0xFFE0E0E0, false);
        }
        boolean dragging = LineEdit.dragging();
        for (int k = 0; k < hs.size(); k++) {
            double[] h = hs.get(k);
            boolean joint = h[2] == 0, hover = k == hv;
            boolean selected = joint ? LineEdit.selectedJoint != null && ((int[]) what.get(k))[0] == LineEdit.selectedJoint[0] && ((int[]) what.get(k))[1] == LineEdit.selectedJoint[1]
                    : LineEdit.sel.contains((Integer) what.get(k));
            // Amber, so the nodes never read as citizen markers: a diamond ring for a joint, a small diamond for a
            // middle handle; paler when hovered, white-hot when selected, green / orange / red while a drag fits / doesn't.
            int c = dragging && selected ? (LineEdit.dragPreview == null ? 0xFFFF3020 : LineEdit.dragFits ? 0xFFC0FF40 : 0xFFFF8020)
                    : selected ? 0xFFFFF0B0 : hover ? 0xFFFFD060 : 0xFFF0A020;
            int x = (int) h[0], y = (int) h[1], r = joint ? 6 : 4;
            for (int d = -r; d <= r; d++) {
                int half = r - Math.abs(d);
                g.fill(x - half - 1, y + d, x + half + 2, y + d + 1, 0xFF202020);
                if (half > 0) g.fill(x - half, y + d, x + half + 1, y + d + 1, c);
            }
            // The ring's hole.
            if (joint) for (int d = -2; d <= 2; d++) {
                int half = 2 - Math.abs(d);
                g.fill(x - half, y + d, x + half + 1, y + d + 1, 0xFF202020);
            }
        }
        ui.markerOverlay.jointMenu(g, mx, my);
        // The selection's label.
        if (!LineEdit.sel.isEmpty() && LineEdit.sel.get(0) < ls.size()) {
            var first = ls.get(LineEdit.sel.get(0));
            var wall = com.volcanicmg.mccitybuilder.planner.Plan.connected(ls, LineEdit.sel.get(0));
            int blocks = 0;
            for (int i : LineEdit.sel) if (i < ls.size()) blocks += com.volcanicmg.mccitybuilder.planner.Plan.cells(ls.get(i));
            String t = LineEdit.selWhole ? Component.translatable("mccitybuilder.edit.whole", LineEdit.sel.size(), blocks).getString()
                    : Component.translatable("mccitybuilder.edit.segment", wall.indexOf(LineEdit.sel.get(0)) + 1, wall.size(), blocks).getString();
            double[] p = ui.screen((first.x0() + first.x1()) / 2, (first.z0() + first.z1()) / 2, 8);
            if (p != null) {
                int tw = ui.font().width(t);
                g.fill((int) p[0] - tw / 2 - 3, (int) p[1] - 6, (int) p[0] + tw / 2 + 3, (int) p[1] + 6, 0xC0103040);
                g.drawString(ui.font(), t, (int) p[0] - tw / 2, (int) p[1] - 4, 0xFF80F0FF, false);
            }
        }
        // Banner and drag status, top centre.
        String top = LineEdit.dragStatus != null ? LineEdit.dragStatus
                : Component.translatable("mccitybuilder.edit.banner", Component.translatable(LineEdit.wholeMode ? "mccitybuilder.line.select_wall" : "mccitybuilder.line.select_segment")).getString();
        top = ui.fit(top, ui.width / 2 - (ui.width - 40) / 2, 48, ui.width - 40);
        int tw = ui.font().width(top);
        g.fill(ui.width / 2 - tw / 2 - 4, 46, ui.width / 2 + tw / 2 + 4, 60, LineEdit.dragStatus != null && !LineEdit.dragFits ? 0xE0503010 : 0xE0103040);
        g.drawString(ui.font(), top, ui.width / 2 - tw / 2, 49, 0xFFFFFFFF, false);
        // What a click / drag does here.
        if (!dragging && !ui.overPanel(mx, my)) {
            String hint = LineEdit.hoverJoint != null ? "mccitybuilder.edit.hint_joint" : LineEdit.hoverMid >= 0 ? "mccitybuilder.edit.hint_mid"
                    : LineView.hoverLine >= 0 ? (LineEdit.wholeMode ? "mccitybuilder.edit.hint_body_wall" : "mccitybuilder.edit.hint_body") : null;
            if (hint != null) {
                String t = Component.translatable(hint).getString();
                int w2 = ui.font().width(t);
                g.fill(mx + 10, my - 14, mx + 16 + w2, my - 1, 0xC0202020);
                g.drawString(ui.font(), t, mx + 13, my - 11, 0xFFFFE080, false);
            }
        }
    }
}
