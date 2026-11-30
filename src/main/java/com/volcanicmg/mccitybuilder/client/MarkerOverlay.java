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
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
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
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * Markers over the world: the build / builder / citizen markers with their job icons, the joint menu at a clicked joint, and the sticky citizen pick.
 */
final class MarkerOverlay {
    private final PlannerScreen ui;

    MarkerOverlay(PlannerScreen ui) {
        this.ui = ui;
    }

    // Where each overlay marker was drawn this frame: {index, x, y}.
    final List<int[]> drawnMarkers = new ArrayList<>();

    /** Citizen markers projected to the screen: a hammer badge for builders, a job-coloured square for workers, hollow when out of range. */
    void overlayMarkers(GuiGraphics g) {
        drawnMarkers.clear();
        List<OverlayView.Marker> ms = OverlayView.markers;
        // The selected (else hovered) hut's people: a line from the hut to each one outside, and a ring on them (lines
        // first, so the staffing label and the markers stay on top).
        IBuildingView hut = Planner.selected != null ? Planner.selected : Planner.hovered;
        java.util.Set<Integer> linked = new java.util.HashSet<>();
        double[] hutNdc = null;
        if (hut != null) {
            linked.addAll(hut.getAllAssignedCitizens());
            BlockPos hp = hut.getPosition();
            hutNdc = PlannerCamera.project(hp.getX() + 0.5, hp.getY() + 1.5, hp.getZ() + 0.5);
        }
        int hx = hutNdc == null ? 0 : (int) Math.round((hutNdc[0] + 1) / 2 * ui.width), hy = hutNdc == null ? 0 : (int) Math.round((1 - hutNdc[1]) / 2 * ui.height);
        // Both ends on screen only: a point near or past the camera plane projects anywhere (stray, very long lines).
        if (hutNdc != null && Math.abs(hutNdc[0]) <= 1.05 && Math.abs(hutNdc[1]) <= 1.05)
            for (OverlayView.Marker m : ms) {
                if (m.citizen() == null || !linked.contains(m.citizen().getId())) continue;
                double[] ndc = PlannerCamera.project(m.pos().x, m.pos().y, m.pos().z);
                if (ndc != null && Math.abs(ndc[0]) <= 1.05 && Math.abs(ndc[1]) <= 1.05)
                    link(g, hx, hy, (int) Math.round((ndc[0] + 1) / 2 * ui.width), (int) Math.round((1 - ndc[1]) / 2 * ui.height));
            }
        // Staffing "assigned/slots" over each hut with jobs (red none, amber under, green full); a label that would
        // overlap one already drawn is skipped, and they fade when the camera is high.
        List<int[]> labels = new ArrayList<>();
        int alpha = PlannerCamera.heightAboveGround() > 90 ? 0x80 : 0xC0;
        if (com.volcanicmg.mccitybuilder.Config.SHOW_STAFFING.get()) for (var en : OverlayView.counts.entrySet()) {
            BlockPos p = en.getKey();
            double[] ndc = PlannerCamera.project(p.getX() + 0.5, p.getY() + 2.5, p.getZ() + 0.5);
            if (ndc == null || Math.abs(ndc[0]) > 1 || Math.abs(ndc[1]) > 1) continue;
            int[] c = en.getValue();
            String t = c[0] + "/" + c[1];
            // The hut's name on a line above its count.
            IBuildingView b = Planner.colony() == null ? null : Planner.colony().getClientBuildingManager().getBuilding(p);
            String n = b == null ? "" : ui.font().plainSubstrByWidth(name(b), 120);
            int sx = (int) Math.round((ndc[0] + 1) / 2 * ui.width), sy = (int) Math.round((1 - ndc[1]) / 2 * ui.height), tw = ui.font().width(t);
            int half = Math.max(tw, ui.font().width(n)) / 2, top = n.isEmpty() ? sy - 6 : sy - 16;
            int[] r = {sx - half - 2, top, sx + half + 2, sy + 5};
            boolean overlap = false;
            for (int[] o : labels) overlap |= r[0] < o[2] && o[0] < r[2] && r[1] < o[3] && o[1] < r[3];
            if (overlap) continue;
            labels.add(r);
            int col = c[0] == 0 ? 0xFF6060 : c[0] < c[1] ? 0xFFC040 : 0x70E070;
            g.fill(r[0], r[1], r[2], r[3], alpha << 24);
            if (!n.isEmpty()) g.drawString(ui.font(), n, sx - ui.font().width(n) / 2, sy - 14, (alpha + 0x3F) << 24 | 0xFFFFFF, false);
            g.drawString(ui.font(), t, sx - tw / 2, sy - 4, (alpha + 0x3F) << 24 | col, false);
        }
        int icons = 0;
        for (int i = 0; i < ms.size(); i++) {
            OverlayView.Marker m = ms.get(i);
            double[] ndc = PlannerCamera.project(m.pos().x, m.pos().y, m.pos().z);
            if (ndc == null || Math.abs(ndc[0]) > 1.05 || Math.abs(ndc[1]) > 1.05) continue;
            int sx = (int) Math.round((ndc[0] + 1) / 2 * ui.width), sy = (int) Math.round((1 - ndc[1]) / 2 * ui.height);
            if (m.citizen() != null && linked.contains(m.citizen().getId())) {
                g.fill(sx - 10, sy - 10, sx + 10, sy + 10, 0xFFFFFFFF);
                g.fill(sx - 9, sy - 9, sx + 9, sy + 9, 0xFF202020);
            }
            if (m.far()) {
                // Out of range (no loaded entity): a hollow, faded square at the last known spot.
                int r = m.site() != null ? 6 : 4, c = 0x90000000 | m.color() & 0xFFFFFF;
                g.fill(sx - r, sy - r, sx + r, sy + r, 0x60000000);
                g.renderOutline(sx - r + 1, sy - r + 1, 2 * r - 2, 2 * r - 2, c);
            } else if (m.site() != null) {
                // A builder: what it needs next on red, else the tool it holds, else its hammer badge.
                boolean needs = m.icon() != null && icons < MAX_JOB_ICONS;
                g.fill(sx - 7, sy - 7, sx + 7, sy + 7, 0xFF000000);
                g.fill(sx - 6, sy - 6, sx + 6, sy + 6, needs ? 0xFFD02020 : m.color());
                if (needs) {
                    icons++;
                    miniItem(g, m.icon(), sx - 5, sy - 5, 0.625f);
                } else if (!m.held().isEmpty() && icons < MAX_JOB_ICONS) {
                    icons++;
                    miniItem(g, m.held(), sx - 5, sy - 5, 0.625f);
                } else icon(g, "build", sx - 4, sy - 4, 0xFF202020);
                icons += armourBadge(g, m, sx, sy, icons);
            } else if (m.mainIcon() != null && icons < MAX_JOB_ICONS) {
                // A worker: what it holds (else its hut's item) on a dark rounded backing with a job-coloured ring, ~10 px.
                icons++;
                g.fill(sx - 7, sy - 6, sx + 7, sy + 6, m.color());
                g.fill(sx - 6, sy - 7, sx + 6, sy + 7, m.color());
                g.fill(sx - 6, sy - 5, sx + 6, sy + 5, 0xFF202020);
                g.fill(sx - 5, sy - 6, sx + 5, sy + 6, 0xFF202020);
                miniItem(g, m.mainIcon(), sx - 5, sy - 5, 0.625f);
                icons += armourBadge(g, m, sx, sy, icons);
            } else {
                g.fill(sx - 4, sy - 4, sx + 4, sy + 4, 0xFF000000);
                g.fill(sx - 3, sy - 3, sx + 3, sy + 3, m.color());
            }
            drawnMarkers.add(new int[]{i, sx, sy});
        }
        iconsUsed = icons;
    }

    /** A hut-to-citizen link: a 2 px dashed white line on a dark edge, the dashes marching from the hut outwards. */
    static void link(GuiGraphics g, int x0, int y0, int x1, int y1) {
        // Steps as the pixel version took them (the longer axis), so dashes keep their length on diagonals.
        int n = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        if (n == 0) return;
        float sx = (x1 - x0) / (float) n, sy = (y1 - y0) / (float) n, len = (float) Math.hypot(x1 - x0, y1 - y0);
        // Unit normal across the line; everything sits 1 px right / down, like the 2 px fills did.
        float nx = -(y1 - y0) / len, ny = (x1 - x0) / len, cx = x0 + 1, cy = y0 + 1;
        int phase = (int) (System.currentTimeMillis() / 60 % 8);
        var m = g.pose().last().pose();
        var vc = g.bufferSource().getBuffer(net.minecraft.client.renderer.RenderType.gui());
        // The dark edge first, so it never covers a dash; then one quad per dash.
        dash(vc, m, cx, cy, sx, sy, nx, ny, 0, n, 2f, 0x70000000);
        for (int s = phase - 8; s < n; s += 8) dash(vc, m, cx, cy, sx, sy, nx, ny, Math.max(0, s), Math.min(n, s + 5), 1f, 0xE0FFFFFF);
        g.flush();
    }

    /** One quad of a link: steps {@code from}..{@code to} along it, {@code w} px each side, wound like {@link GuiGraphics#fill}. */
    static void dash(com.mojang.blaze3d.vertex.VertexConsumer vc, org.joml.Matrix4f m, float cx, float cy, float sx, float sy, float nx, float ny,
                             float from, float to, float w, int argb) {
        if (to <= from) return;
        float ax = cx + sx * from, ay = cy + sy * from, bx = cx + sx * to, by = cy + sy * to;
        float[] q = {ax + nx * w, ay + ny * w, ax - nx * w, ay - ny * w, bx - nx * w, by - ny * w, bx + nx * w, by + ny * w};
        float area = 0;
        for (int i = 0; i < 4; i++) area += q[i * 2] * q[(i * 2 + 3) % 8] - q[(i * 2 + 2) % 8] * q[i * 2 + 1];
        // fill() winds its corners with a negative signed area in screen space; the other way round would be culled.
        for (int i = 0; i < 4; i++) {
            int k = area < 0 ? i : 3 - i;
            vc.addVertex(m, q[k * 2], q[k * 2 + 1], 0).setColor(argb);
        }
    }

    static boolean cardFailed;

    // Item icons drawn per frame at most (each is a model render); armour badges count too.
    static final int MAX_JOB_ICONS = 96;
    // Item icons the markers drew this frame (the hover card draws within what is left).
    int iconsUsed;

    /** An item drawn at {@code scale} of its 16 px size with its top-left at (x, y). */
    void miniItem(GuiGraphics g, net.minecraft.world.item.ItemStack st, int x, int y, float scale) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.renderItem(st, 0, 0);
        g.pose().popPose();
    }

    /** The armour badge at a marker's bottom-right corner: the best piece worn as a ~7 px item. @return icons used (0 or 1) */
    int armourBadge(GuiGraphics g, OverlayView.Marker m, int sx, int sy, int icons) {
        if (m.armour().isEmpty() || icons >= MAX_JOB_ICONS) return 0;
        g.fill(sx + 2, sy + 2, sx + 10, sy + 10, 0xFF202020);
        miniItem(g, m.armour(), sx + 2, sy + 2, 0.45f);
        return 1;
    }

    static String jointHint(LineJointMenu.JointOption o) {
        int pct = (int) Math.round(o.match() * 100);
        return o.type() == com.volcanicmg.mccitybuilder.planner.Plan.J_NONE ? "" : o.lacks() > 0 ? Component.translatable("mccitybuilder.edit.menu_no_fit", o.lacks()).getString()
                : Component.translatable(o.flips() > 0 ? "mccitybuilder.edit.menu_fits_flip" : "mccitybuilder.edit.menu_fits_pct", pct, o.flips()).getString();
    }

    /**
     * The joint menu beside the selected joint: one row per type that fits its shape (a 3D thumbnail of the piece,
     * the name, "fits" / "gap N" / "won't fit"); hovering a row shows it in the world, a click applies it, Esc or a
     * click elsewhere closes it (C still cycles).
     */
    /** Dev bridge only: where the joint menu opens instead of beside its joint ({x, y}), or null. */
    static int[] menuAt;

    void jointMenu(GuiGraphics g, int mx, int my) {
        if (!LineJointMenu.jointMenu || LineEdit.selectedJoint == null || LineJointMenu.jointOptions.isEmpty()) return;
        double[] p = ui.screen(LineEdit.selectedJoint[0], LineEdit.selectedJoint[1], 1.5);
        if (p == null) {
            LineJointMenu.closeJointMenu(false);
            return;
        }
        // Wide enough for the longest row text.
        int rowH = 28, w = 160, h = LineJointMenu.jointOptions.size() * rowH + 2 * PAD;
        for (LineJointMenu.JointOption o : LineJointMenu.jointOptions) w = Math.max(w, ui.font().width(jointHint(o)) + 30 + 2 * PAD + 4);
        int x = Math.min(ui.width - w - 2, (int) p[0] + 14), y = Math.max(2, Math.min(ui.height - h - 2, (int) p[1] - h / 2));
        if (menuAt != null) {
            x = menuAt[0];
            y = menuAt[1];
        }
        int hitsFrom = ui.hits.size();
        ui.panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        int hovered = -1;
        for (int i = 0; i < LineJointMenu.jointOptions.size(); i++) {
            LineJointMenu.JointOption o = LineJointMenu.jointOptions.get(i);
            int ry = y + PAD + i * rowH, rx = x + PAD, rw = w - 2 * PAD;
            boolean over = mx >= rx && mx < rx + rw && my >= ry && my < ry + rowH - 2;
            if (over) hovered = o.type();
            int current = com.volcanicmg.mccitybuilder.planner.Plan.jointType(PlanView.jointTypes.get(com.volcanicmg.mccitybuilder.planner.Plan.cell(LineEdit.selectedJoint[0], LineEdit.selectedJoint[1])));
            VanillaUi.button(g, rx, ry, rw, rowH - 2, o.type() == current, o.lacks() > 0, over);
            if (o.piece() != null) {
                var bp = PieceCatalog.rotated(pack(), o.piece().path(), 0);
                if (bp != null) PieceView.render(g, "menu|" + pack() + "|" + o.piece().path(), bp, rx + 2, ry + 1, 24, 24);
            }
            int ink = VanillaUi.ink(o.type() == current, o.lacks() > 0);
            g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable("mccitybuilder.line.joint." + o.type()).getString(), rw - 32), rx + 30, ry + 4, ink, false);
            // "fits · 92%" green from 90% match, amber below; "flips 1 wall" when the walls turn to meet the piece.
            g.drawString(ui.font(), ui.fit(jointHint(o), rx + 30, ry + 14, rw - 32), rx + 30, ry + 15, o.lacks() > 0 ? 0xFFA02020 : o.match() >= 0.9 ? 0xFF206020 : 0xFFA06010, false);
            int t = o.type();
            anchor("menu_row_" + t, rx, ry, rw, rowH - 2);
            ui.hits.add(new Hit(rx, ry, rw, rowH - 2, () -> {
                click();
                LineJointMenu.pickJoint(t);
            }, Component.translatable("mccitybuilder.edit.menu.tip")));
        }
        LineJointMenu.previewJoint(hovered);
        // Below the menu: this joint's piece turned or mirrored (kept for this joint only).
        int oy = y + h + 2, ow = (w - 2) / 2;
        ui.panels.add(new int[]{x, oy, w, 18});
        String[] ol = {Component.translatable("mccitybuilder.edit.joint_turn").getString(), Component.translatable("mccitybuilder.edit.joint_mirror").getString()};
        for (int b = 0; b < 2; b++) {
            int bx = x + b * (ow + 2);
            boolean mirror = b == 1;
            VanillaUi.button(g, bx, oy, ow, 18, false, false, mx >= bx && mx < bx + ow && my >= oy && my < oy + 18);
            VanillaUi.buttonLabel(g, ui.font(), ol[b], bx, oy, ow, 18, VanillaUi.INK);
            ui.hits.add(new Hit(bx, oy, ow, 18, () -> {
                click();
                String why = LineJointMenu.orientSelectedJoint(mirror);
                if (why != null) ui.toast(Component.translatable(why));
            }, Component.translatable(mirror ? "mccitybuilder.edit.joint_mirror.tip" : "mccitybuilder.edit.joint_turn.tip")));
        }
        // Below that: the alignment editor for this joint (its style, family, piece role and turn pre-selected).
        int ay = oy + 20;
        boolean overA = mx >= x && mx < x + w && my >= ay && my < ay + 18;
        ui.panels.add(new int[]{x, ay, w, 18});
        VanillaUi.button(g, x, ay, w, 18, false, false, overA);
        String al = Component.translatable("mccitybuilder.align.adjust").getString();
        VanillaUi.buttonLabel(g, ui.font(), al, x, ay, w, 18, VanillaUi.INK);
        ui.hits.add(new Hit(x, ay, w, 18, () -> {
            click();
            openAlignmentFor(LineEdit.selectedJoint);
        }, Component.translatable("mccitybuilder.align.open.tip")));
        // Drawn over the line panel when they overlap: its hits go first, behind a blocker over the whole menu.
        ui.raise(hitsFrom, x, y, w, ay + 18 - y);
    }

    /** Opens the joint alignment editor on the planned joint at cell c: its pack, family, piece role and turn. */
    void openAlignmentFor(int[] c) {
        for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++) {
            var l = PlanView.lines.get(i);
            for (var p : PlanView.linePieces.get(i)) {
                int[] b = p.box();
                if (!p.joint() || c[0] < b[0] || c[0] > b[2] || c[1] < b[1] || c[1] > b[3]) continue;
                ui.minecraft().setScreen(new JointEditorScreen(l.pack(), l.family(), p.role(), com.volcanicmg.mccitybuilder.planner.PieceLayout.normOrient(p.turns())));
                return;
            }
        }
        var line = PlanView.lines.stream().filter(l -> l.x0() == c[0] && l.z0() == c[1] || l.x1() == c[0] && l.z1() == c[1]).findFirst().orElse(null);
        if (line != null) ui.minecraft().setScreen(new JointEditorScreen(line.pack(), line.family(), com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CORNER, -1));
    }

    /** @return {index, x, y} of the overlay marker under the mouse, or null */
    int[] markerAt(double mx, double my) {
        for (int k = drawnMarkers.size() - 1; k >= 0; k--) {
            int[] d = drawnMarkers.get(k);
            int r = OverlayView.markers.size() > d[0] && OverlayView.markers.get(d[0]).site() != null ? 7 : 5;
            if (Math.abs(mx - d[1]) <= r && Math.abs(my - d[2]) <= r) {
                stickyId = citizenId(d[0]);
                return d;
            }
        }
        // A walking citizen slips out from under the cursor: keep it only while its marker stays near the cursor.
        if (stickyId == null) return null;
        for (int[] d : drawnMarkers) {
            if (!stickyId.equals(citizenId(d[0]))) continue;
            if (Math.abs(mx - d[1]) <= STICKY_PX && Math.abs(my - d[2]) <= STICKY_PX) return d;
        }
        stickyId = null;
        return null;
    }

    // The citizen last under the cursor, held while its marker stays within STICKY_PX (moving the cursor away drops it).
    static Integer stickyId;
    static final int STICKY_PX = 20;

    static Integer citizenId(int marker) {
        return marker < OverlayView.markers.size() && OverlayView.markers.get(marker).citizen() != null ? OverlayView.markers.get(marker).citizen().getId() : null;
    }

    static boolean editorOpen;
}
