package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.mojang.blaze3d.platform.InputConstants;
import com.volcanicmg.mccitybuilder.planner.JointCount;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import static com.volcanicmg.mccitybuilder.client.JointTuning.*;
import static com.volcanicmg.mccitybuilder.client.JointEditorScreen.*;
import static com.volcanicmg.mccitybuilder.client.JointTuning.*;

/**
 * What the joint editor draws: the main (numbers) view, the plain fixing view, the 3D scene and the check list.
 */
final class JointEditorDraw {
    private final JointEditorScreen ui;

    JointEditorDraw(JointEditorScreen ui) {
        this.ui = ui;
    }

    void drawMain(GuiGraphics g, int mx, int my) {
        ui.hits.clear();
        ui.hoverTip = null;
        ui.renderBackground(g, mx, my, 0);
        if (ui.checking) {
            drawCheck(g, mx, my);
            return;
        }
        ui.ensureCase();
        if (ui.noJoints) {
            drawNoJoints(g, mx, my);
            return;
        }
        if (!ui.more) {
            drawSimple(g, mx, my);
            return;
        }
        int pw = 230, px = 6, py = 6, ph = ui.height - 12;
        VanillaUi.panel(g, px, py, pw, ph);
        int ix = px + 7, iw = pw - 14, iy = py + 7;
        g.drawString(ui.font(), ui.getTitle(), ix, iy, VanillaUi.LABEL, false);
        int lw = ui.font().width(Component.translatable("mccitybuilder.fix.less").getString()) + 8;
        VanillaUi.button(g, ix + iw - lw, iy - 3, lw, 14, false, false, in(mx, my, ix + iw - lw, iy - 3, lw, 14));
        VanillaUi.buttonLabel(g, ui.font(), Component.translatable("mccitybuilder.fix.less").getString(), ix + iw - lw, iy - 3, lw, 14, VanillaUi.INK);
        ui.hits.add(new Hit(ix + iw - lw, iy - 3, lw, 14, () -> ui.more = false));
        iy += 14;
        iy = ui.packFamily(g, ix, iy, iw, mx, my);
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.role", Component.translatable("mccitybuilder.line.role." + ROLES[ui.role].name().toLowerCase(java.util.Locale.ROOT))).getString(),
                mx, my, d -> ui.confirm(() -> {
                    // Only the joint roles the set has.
                    for (int i = 0; i < ROLES.length; i++) {
                        ui.role = Math.floorMod(ui.role + d, ROLES.length);
                        if (ui.hasRole(ui.role)) break;
                    }
                    int[] ks = kases(ROLES[ui.role]);
                    if (java.util.Arrays.stream(ks).noneMatch(k -> k == ui.kase)) ui.kase = ks[0];
                    ui.dropDrafts();
                }));
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.case", CASES[ui.kase] + (ui.flipped ? " (flipped)" : "")).getString(), mx, my, d -> ui.confirm(() -> {
            // The cases this role makes (corners turn left or right; a tower stands at any joint), each also flipped.
            int[] ks = kases(ROLES[ui.role]);
            int at = 0;
            for (int i = 0; i < ks.length; i++) if (ks[i] == ui.kase) at = i;
            int k = Math.floorMod(at * 2 + (ui.flipped ? 1 : 0) + d, ks.length * 2);
            ui.kase = ks[k / 2];
            ui.flipped = k % 2 == 1;
            ui.runSel = 0;
            ui.dropDrafts();
        }));
        Layout lay = ui.layout();
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.turn()", ui.turn < 0 ? "auto (" + (lay == null ? "-" : turnLabel(lay.turn())) + ")" : turnLabel(ui.turn)).getString(), mx, my,
                d -> ui.confirm(() -> {
                    int i = Math.floorMod((ui.turn < 0 ? -1 : PieceLayout.ordinal(ui.turn)) + 1 + d, 9) - 1;
                    ui.turn = i < 0 ? -1 : PieceLayout.fromOrdinal(i);
                    ui.dropDrafts();
                }));
        if (lay == null) {
            g.drawString(ui.font(), Component.translatable("mccitybuilder.align.missing"), ix, iy + 4, 0xFFA02020, false);
            return;
        }
        // Run tabs.
        ui.runSel = Math.min(ui.runSel, lay.runs().size() - 1);
        int tw = (iw - 2 * (lay.runs().size() - 1)) / lay.runs().size();
        for (int r = 0; r < lay.runs().size(); r++) {
            int bx = ix + r * (tw + 2), fr = r;
            Run run = lay.runs().get(r);
            VanillaUi.button(g, bx, iy, tw, 16, r == ui.runSel, false, in(mx, my, bx, iy, tw, 16));
            String l = "ESWN".charAt(run.out()) + (run.overridden() ? "*" : "");
            g.drawString(ui.font(), l, bx + (tw - ui.font().width(l)) / 2, iy + 4, run.bad() ? 0xFFFF4040 : VanillaUi.ink(r == ui.runSel, false), false);
            ui.hits.add(new Hit(bx, iy, tw, 16, () -> ui.runSel = fr));
        }
        iy += 20;
        Run sel = lay.runs().get(ui.runSel);
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.shift", sel.fit().shift()).getString(), mx, my, d -> ui.adjust(sel, d, 0));
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.depth", sel.fit().depth()).getString(), mx, my, d -> ui.adjust(sel, 0, d));
        g.drawString(ui.font(), Component.translatable("mccitybuilder.align.match", String.format("%.2f", sel.fit().match())), ix, iy, VanillaUi.LABEL, false);
        iy += 11;
        if (sel.bad()) g.drawString(ui.font(), Component.translatable("mccitybuilder.align.destructive"), ix, iy, 0xFFC02020, false);
        else g.drawString(ui.font(), Component.translatable(sel.overridden() ? "mccitybuilder.align.custom" : "mccitybuilder.align.auto"), ix, iy, 0xFF505050, false);
        iy += 14;
        String[] keys = {"save", "reset", "close"};
        int bw = (iw - 4) / 3;
        for (int k = 0; k < 3; k++) {
            int bx = ix + k * (bw + 2), fk = k;
            VanillaUi.button(g, bx, iy, bw, 20, false, false, in(mx, my, bx, iy, bw, 20));
            String l = Component.translatable("mccitybuilder.align." + keys[k]).getString();
            g.drawString(ui.font(), l, bx + (bw - ui.font().width(l)) / 2, iy + 6, VanillaUi.INK, false);
            ui.hits.add(new Hit(bx, iy, bw, 20, () -> {
                if (fk == 0) ui.save(lay);
                else if (fk == 1) ui.reset(sel);
                else ui.onClose();
            }));
        }
        iy += 24;
        boolean mirror = ui.mirrorKase() >= 0;
        String[] k2 = {"autoalign", "nextbest", "mirror"};
        int n2 = mirror ? 3 : 2, bw2 = (iw - 2 * (n2 - 1)) / n2;
        for (int k = 0; k < n2; k++) {
            int bx = ix + k * (bw2 + 2), fk = k;
            VanillaUi.button(g, bx, iy, bw2, 20, false, false, in(mx, my, bx, iy, bw2, 20));
            VanillaUi.buttonLabel(g, ui.font(), Component.translatable("mccitybuilder.align." + k2[k]).getString(), bx, iy, bw2, 20, VanillaUi.INK);
            ui.hits.add(new Hit(bx, iy, bw2, 20, () -> {
                if (fk == 0) ui.autoAlign(lay);
                else if (fk == 1) ui.nextBest(lay, sel);
                else ui.copyMirrored(lay);
            }));
        }
        iy += 24;
        String[] k3 = {"prevcase", "nextcase", "check"};
        for (int k = 0; k < 3; k++) {
            int bx = ix + k * (bw + 2), fk = k;
            VanillaUi.button(g, bx, iy, bw, 20, false, false, in(mx, my, bx, iy, bw, 20));
            VanillaUi.buttonLabel(g, ui.font(), Component.translatable("mccitybuilder.align." + k3[k]).getString(), bx, iy, bw, 20, VanillaUi.INK);
            ui.hits.add(new Hit(bx, iy, bw, 20, () -> {
                if (fk == 2) {
                    ui.status = null;
                    ui.checking = true;
                } else ui.step(fk == 0 ? -1 : 1);
            }));
        }
        iy += 24;
        if (ui.note != null && System.currentTimeMillis() < ui.noteUntil) g.drawString(ui.font(), ui.font().plainSubstrByWidth(ui.note, iw), ix, iy, 0xFFC02020, false);
        iy += 12;
        // The family's joint cases with their verdicts (as many as fit).
        List<Case> cs = ui.cases();
        Map<Case, Verdict> vs = ui.verdicts(cs);
        for (Case cz : cs) {
            if (iy + 11 > py + ph - 14) break;
            boolean cur = cz.role() == ui.role && cz.kase() == ui.kase && !ui.flipped;
            Verdict v = vs.get(cz);
            if (cur) g.fill(ix - 2, iy - 1, ix + iw + 2, iy + 10, 0x60FFFFFF);
            g.drawString(ui.font(), v == null || v.loading() ? "…" : v.ok() ? "✓" : "⚠", ix, iy, v == null || v.loading() ? 0xFF909090 : v.ok() ? 0xFF40C040 : 0xFFE0A020, false);
            g.drawString(ui.font(), ui.font().plainSubstrByWidth(ui.caseLabel(cz), iw - 14), ix + 12, iy, 0xFFFFFFFF, false);
            ui.hits.add(new Hit(ix, iy - 1, iw, 11, () -> ui.select(cz)));
            iy += 11;
        }
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable("mccitybuilder.align.keys").getString(), iw), ix, py + ph - 11, 0xFF707070, false);
        // The 3D view (drag turns it, the wheel zooms) and the top-down map with the boxes.
        int vx = px + pw + 6, vw = ui.width - vx - 6, mh = Math.min(160, ui.height / 3), vh = ui.height - 12 - mh - 6;
        ui.view = new int[]{vx, py, vw, vh};
        VanillaUi.slot(g, vx, py, vw, vh);
        List<PieceView.Part> parts = new ArrayList<>();
        parts.add(new PieceView.Part("align|" + ui.pack + "|" + lay.jointPath() + "|" + lay.turn(), lay.jointBp(), lay.jb()[0], -lay.joint().ground(), lay.jb()[1]));
        for (Run r : lay.runs()) {
            Blueprint bp = PieceCatalog.rotated(ui.pack, r.path(), r.turns());
            if (bp == null) continue;
            for (int[] b : ui.runBoxes(lay, r)) parts.add(new PieceView.Part("align|" + ui.pack + "|" + r.path() + "|" + Math.floorMod(r.turns(), 4), bp, b[0], -r.grid().ground(), b[1]));
        }
        PieceView.renderScene(g, parts, vx + 1, py + 1, vw - 2, vh - 2);
        ui.map(g, lay, vx, py + vh + 6, vw, mh);
    }

    /** A set without joint pieces: says so in plain words, with Close. */
    void drawNoJoints(GuiGraphics g, int mx, int my) {
        int pw = Math.min(ui.width - 12, 280), px = (ui.width - pw) / 2, ph = 90, py = (ui.height - ph) / 2;
        VanillaUi.panel(g, px, py, pw, ph);
        int ix = px + 7, iw = pw - 14, iy = py + 8;
        for (var line : ui.font().split(Component.translatable(ui.word("mccitybuilder.fix.nojoints"), ui.fam == null ? "-" : folderName(ui.fam)), iw)) {
            g.drawString(ui.font(), line, ix, iy, VanillaUi.LABEL, false);
            iy += 10;
        }
        ui.bigButton(g, ix, py + ph - 27, iw, Component.translatable("mccitybuilder.jointcheck.close").getString(), mx, my, ui::onClose);
    }

    /** @return each wall's state ({@link com.volcanicmg.mccitybuilder.planner.JointHelp}) as laid out now */
    int[] armStates(Layout lay) {
        int[] st = new int[lay.runs().size()];
        for (int i = 0; i < st.length; i++) {
            Run r = lay.runs().get(i);
            PieceLayout.Fit f = r.fit();
            boolean bad = r.bad() || PieceLayoutAlign.destructiveAt(new int[]{0, 0}, r.out(), lay.jb(), lay.joint(), r.grid(), lay.width(), lay.run(), f.shift(), f.depth());
            st[i] = com.volcanicmg.mccitybuilder.planner.JointHelp.armState(bad, f.depth(), f.match());
        }
        return st;
    }

    static final int[] STATE_COLOUR = {0xFF40C040, 0xFFE0A020, 0xFFFF4040};

    /**
     * The plain fixing mode: what joint this is and whether its walls touch, Auto-fix, the wall to adjust (also by
     * clicking it in 3D or on the map), Left / Right / Closer / Further, Turn joint piece, Save / Cancel, More; a big 3D
     * close-up with the selected wall outlined and a small top-down map in its corner.
     */
    void drawSimple(GuiGraphics g, int mx, int my) {
        int pw = Math.max(150, Math.min(200, ui.width / 3)), px = 6, py = 6, ph = ui.height - 12;
        VanillaUi.panel(g, px, py, pw, ph);
        int ix = px + 7, iw = pw - 14, iy = py + 7;
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(ui.caseLabel(new Case(ui.role, ui.kase)), iw), ix, iy, VanillaUi.LABEL, false);
        iy += 11;
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable("mccitybuilder.fix.family", ui.fam == null ? "-" : folderName(ui.fam)).getString(), iw), ix, iy, 0xFF606060, false);
        iy += 14;
        // Bottom: Save / Cancel, and More above them.
        int by = py + ph - 7 - 20, half = (iw - 2) / 2;
        Layout lay = ui.layout();
        if (lay != null) ui.bigButton(g, ix, by, half, Component.translatable("mccitybuilder.align.save").getString(), mx, my, () -> ui.save(lay));
        ui.bigButton(g, ix + half + 2, by, half, Component.translatable("mccitybuilder.fix.cancel").getString(), mx, my, ui::onClose);
        ui.bigButton(g, ix, by - 22, iw, Component.translatable("mccitybuilder.fix.more").getString(), mx, my, () -> ui.more = true);
        if (lay == null) {
            for (var line : ui.font().split(Component.translatable("mccitybuilder.align.missing"), iw)) {
                g.drawString(ui.font(), line, ix, iy, 0xFFA02020, false);
                iy += 10;
            }
            return;
        }
        ui.runSel = Math.min(ui.runSel, lay.runs().size() - 1);
        int[] st = armStates(lay);
        int js = com.volcanicmg.mccitybuilder.planner.JointHelp.jointState(st);
        // The whole joint's state, large.
        g.pose().pushPose();
        g.pose().translate(ix, iy, 0);
        g.pose().scale(1.5f, 1.5f, 1);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable("mccitybuilder.fix.state." + js).getString(), (int) (iw / 1.5f)), 0, 0, STATE_COLOUR[js], true);
        g.pose().popPose();
        iy += 18;
        ui.bigButton(g, ix, iy, iw, Component.translatable("mccitybuilder.fix.auto").getString(), mx, my, () -> ui.autoFix(lay));
        iy += 24;
        // The wall to adjust: one button per wall, coloured by its state.
        g.drawString(ui.font(), Component.translatable(ui.word("mccitybuilder.fix.wall")), ix, iy, VanillaUi.LABEL, false);
        iy += 10;
        int n = lay.runs().size(), tw = (iw - 2 * (n - 1)) / n;
        for (int r = 0; r < n; r++) {
            int bx = ix + r * (tw + 2), fr = r;
            VanillaUi.button(g, bx, iy, tw, 16, r == ui.runSel, false, in(mx, my, bx, iy, tw, 16));
            VanillaUi.buttonLabel(g, ui.font(), Component.translatable("mccitybuilder.fix.dir." + lay.runs().get(r).out()).getString(), bx, iy, tw, 16,
                    r == ui.runSel ? 0xFFFFFFFF : STATE_COLOUR[st[r]]);
            ui.hits.add(new Hit(bx, iy, tw, 16, () -> ui.runSel = fr));
        }
        iy += 20;
        Run sel = lay.runs().get(ui.runSel);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable(ui.word("mccitybuilder.fix.arm"), Component.translatable("mccitybuilder.fix.dir." + sel.out()),
                Component.translatable("mccitybuilder.fix.arm." + st[ui.runSel])).getString(), iw), ix, iy, STATE_COLOUR[st[ui.runSel]], false);
        iy += 14;
        int right = com.volcanicmg.mccitybuilder.planner.JointHelp.rightShift(sel.out());
        ui.bigButton(g, ix, iy, half, Component.translatable("mccitybuilder.fix.left").getString(), mx, my, () -> ui.adjust(sel, -right, 0));
        ui.bigButton(g, ix + half + 2, iy, half, Component.translatable("mccitybuilder.fix.right").getString(), mx, my, () -> ui.adjust(sel, right, 0));
        iy += 22;
        ui.bigButton(g, ix, iy, half, Component.translatable("mccitybuilder.fix.closer").getString(), mx, my, () -> ui.adjust(sel, 0, 1));
        ui.bigButton(g, ix + half + 2, iy, half, Component.translatable("mccitybuilder.fix.further").getString(), mx, my, () -> ui.adjust(sel, 0, -1));
        iy += 22;
        ui.bigButton(g, ix, iy, half, Component.translatable("mccitybuilder.fix.turn").getString(), mx, my, () -> ui.confirm(() -> ui.turnJoint(lay)));
        if (in(mx, my, ix, iy, half, 20)) ui.hoverTip = Component.translatable("mccitybuilder.fix.turn.tip").getString();
        ui.bigButton(g, ix + half + 2, iy, half, Component.translatable("mccitybuilder.fix.mirror").getString(), mx, my, () -> ui.confirm(() -> ui.mirrorJoint(lay)));
        if (in(mx, my, ix + half + 2, iy, half, 20)) ui.hoverTip = Component.translatable("mccitybuilder.fix.mirror.tip").getString();
        iy += 24;
        if (ui.note != null && System.currentTimeMillis() < ui.noteUntil)
            for (var line : ui.font().split(Component.literal(ui.note), iw)) {
                if (iy + 10 > by - 24) break;
                g.drawString(ui.font(), line, ix, iy, 0xFF804000, false);
                iy += 10;
            }
        // The close-up, with the selected wall outlined; the map in its corner.
        int vx = px + pw + 6, vw = ui.width - vx - 6, vh = ph;
        ui.view = new int[]{vx, py, vw, vh};
        VanillaUi.slot(g, vx, py, vw, vh);
        scene(g, lay, vx + 1, py + 1, vw - 2, vh - 2);
        int ms = Math.max(60, Math.min(130, Math.min(vw, vh) / 3));
        ui.map(g, lay, vx + 4, py + vh - ms - 4, ms, ms);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable(ui.word("mccitybuilder.fix.keys")).getString(), vw - ms - 16), vx + ms + 10, py + vh - 12, 0xFFB0B0B0, true);
    }

    /** The joint and its walls in 3D, the selected wall outlined; remembers where each wall is on screen (click to select). */
    void scene(GuiGraphics g, Layout lay, int x, int y, int w, int h) {
        List<PieceView.Part> parts = new ArrayList<>();
        parts.add(new PieceView.Part("align|" + ui.pack + "|" + lay.jointPath() + "|" + lay.turn(), lay.jointBp(), lay.jb()[0], -lay.joint().ground(), lay.jb()[1]));
        List<float[]> centres = new ArrayList<>();
        float[] sel = null;
        for (int i = 0; i < lay.runs().size(); i++) {
            Run r = lay.runs().get(i);
            Blueprint bp = PieceCatalog.rotated(ui.pack, r.path(), r.turns());
            int[] b0 = ui.runBoxes(lay, r).get(0);
            float[] box = {b0[0], -r.grid().ground(), b0[1], b0[2] + 1, -r.grid().ground() + r.grid().sy(), b0[3] + 1};
            centres.add(box);
            if (i == ui.runSel) sel = box;
            if (bp == null) continue;
            // One straight per wall: a close-up of the joint.
            parts.add(new PieceView.Part("align|" + ui.pack + "|" + r.path() + "|" + Math.floorMod(r.turns(), 4), bp, b0[0], -r.grid().ground(), b0[1]));
        }
        float[] bounds = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (PieceView.Part p : parts) {
            bounds[0] = Math.min(bounds[0], p.x());
            bounds[1] = Math.min(bounds[1], p.y());
            bounds[2] = Math.min(bounds[2], p.z());
            bounds[3] = Math.max(bounds[3], p.x() + p.bp().getSizeX());
            bounds[4] = Math.max(bounds[4], p.y() + p.bp().getSizeY());
            bounds[5] = Math.max(bounds[5], p.z() + p.bp().getSizeZ());
        }
        logScene(lay, parts);
        float[] hl = sel;
        // The joint piece outlined like on the map (yellow): a tower as tall as its walls and built of the same stone
        // otherwise reads as the walls running into each other.
        net.minecraft.world.phys.AABB jbox = new net.minecraft.world.phys.AABB(lay.jb()[0], -lay.joint().ground(), lay.jb()[1], lay.jb()[2] + 1,
                -lay.joint().ground() + lay.joint().sy(), lay.jb()[3] + 1).inflate(0.05);
        ui.toGui = PieceView.renderScene(g, parts, bounds, (pose, buffers) -> {
            var lines = buffers.getBuffer(net.minecraft.client.renderer.RenderType.lines());
            net.minecraft.client.renderer.LevelRenderer.renderLineBox(pose, lines, jbox, 1f, 0.88f, 0.25f, 1f);
            if (hl != null) net.minecraft.client.renderer.LevelRenderer.renderLineBox(pose, lines,
                    new net.minecraft.world.phys.AABB(hl[0], hl[1], hl[2], hl[3], hl[4], hl[5]).inflate(0.05), 0.25f, 0.9f, 1f, 1f);
        }, null, null, x, y, w, h);
        ui.armAt.clear();
        for (float[] c : centres) {
            org.joml.Vector3f v = ui.toGui.transformPosition(new org.joml.Vector3f((c[0] + c[3]) / 2, (c[1] + c[4]) / 2, (c[2] + c[5]) / 2));
            ui.armAt.add(new float[]{v.x(), v.y()});
        }
    }

    String sceneLogged;

    /** With {@link PieceView#DEBUG}: logs the 3D view's pieces (key, place, size) once per layout. */
    void logScene(Layout lay, List<PieceView.Part> parts) {
        StringBuilder sb = new StringBuilder();
        for (PieceView.Part p : parts) sb.append(" [").append(p.key()).append(" at ").append(p.x()).append(',').append(p.y()).append(',').append(p.z())
                .append(" size ").append(p.bp().getSizeX()).append('x').append(p.bp().getSizeY()).append('x').append(p.bp().getSizeZ()).append(']');
        String k = sb + " jb " + java.util.Arrays.toString(lay.jb()) + " ground " + lay.joint().ground();
        if (!PieceView.DEBUG || k.equals(sceneLogged)) return;
        sceneLogged = k;
        com.volcanicmg.mccitybuilder.CityBuilder.LOGGER.info("City Builder: joint view{}", k);
    }

    /** The joint check list: every case with its verdict and a Fix button (opens the editor on it). */
    void drawCheck(GuiGraphics g, int mx, int my) {
        int pw = Math.min(ui.width - 12, 460), px = (ui.width - pw) / 2, py = 6, ph = ui.height - 12;
        VanillaUi.panel(g, px, py, pw, ph);
        int ix = px + 7, iw = pw - 14, iy = py + 7;
        g.drawString(ui.font(), Component.translatable("mccitybuilder.jointcheck.title"), ix, iy, VanillaUi.LABEL, false);
        iy += 12;
        iy = ui.packFamily(g, ix, iy, iw, mx, my);
        List<Case> cs = ui.cases();
        Map<Case, Verdict> vs = ui.verdicts(cs);
        long bad = cs.stream().map(vs::get).filter(v -> v != null && !v.loading() && !v.ok()).count(),
                wait = cs.stream().map(vs::get).filter(v -> v == null || v.loading()).count();
        String sum = cs.isEmpty() ? Component.translatable("mccitybuilder.jointcheck.none").getString()
                : Component.translatable("mccitybuilder.jointcheck.summary", cs.size() - bad - wait, cs.size(), bad).getString() + (wait > 0 ? " " + Component.translatable("mccitybuilder.jointcheck.loading", wait).getString() : "");
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(sum, iw), ix, iy + 2, bad > 0 ? 0xFFE0A020 : 0xFFFFFFFF, false);
        iy += 16;
        int rowH = 18, bottom = py + ph - 30, fit = Math.max(1, (bottom - iy) / rowH);
        ui.scroll = Math.max(0, Math.min(ui.scroll, Math.max(0, cs.size() - fit)));
        for (int i = ui.scroll; i < cs.size() && i < ui.scroll + fit; i++) {
            Case c = cs.get(i);
            Verdict v = vs.get(c);
            boolean wait1 = v == null || v.loading();
            g.drawString(ui.font(), wait1 ? "…" : v.ok() ? "✓" : "⚠", ix, iy + 5, wait1 ? 0xFF909090 : v.ok() ? 0xFF40C040 : 0xFFE0A020, false);
            g.drawString(ui.font(), ui.font().plainSubstrByWidth(ui.caseLabel(c), 134), ix + 14, iy + 5, 0xFFFFFFFF, false);
            if (!wait1 && v.ok()) g.drawString(ui.font(), Component.translatable("mccitybuilder.fix.state.0"), ix + 150, iy + 5, 0xFF40C040, false);
            if (!wait1 && !v.ok()) {
                StringBuilder sb = new StringBuilder();
                for (String k : v.issues()) sb.append(sb.length() > 0 ? ", " : "").append(Component.translatable(ui.word("mccitybuilder.jointcheck." + k)).getString());
                g.drawString(ui.font(), ui.font().plainSubstrByWidth(sb.toString(), iw - 150 - 50), ix + 150, iy + 5, 0xFFE0A020, false);
            }
            if (wait1 || !v.ok()) {
                int bx = ix + iw - 44;
                VanillaUi.button(g, bx, iy, 44, 16, false, false, in(mx, my, bx, iy, 44, 16));
                String l = Component.translatable("mccitybuilder.jointcheck.fix").getString();
                g.drawString(ui.font(), l, bx + (44 - ui.font().width(l)) / 2, iy + 4, VanillaUi.INK, false);
                ui.hits.add(new Hit(bx, iy, 44, 16, () -> {
                    ui.checking = false;
                    ui.select(c);
                }));
            }
            iy += rowH;
        }
        int by = py + ph - 24, bw = (iw - 4) / 2;
        String[] ks = {"recheck", "close"};
        for (int k = 0; k < 2; k++) {
            int bx = ix + k * (bw + 2), fk = k;
            VanillaUi.button(g, bx, by, bw, 20, false, false, in(mx, my, bx, by, bw, 20));
            String l = Component.translatable("mccitybuilder.jointcheck." + ks[k]).getString();
            g.drawString(ui.font(), l, bx + (bw - ui.font().width(l)) / 2, by + 6, VanillaUi.INK, false);
            ui.hits.add(new Hit(bx, by, bw, 20, () -> {
                if (fk == 0) ui.status = null;
                else ui.onClose();
            }));
        }
    }
}
