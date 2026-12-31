package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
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
        ui.panelBox = null;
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
        Layout lay = ui.layout();
        if (lay != null) ui.runSel = Math.min(ui.runSel, lay.runs().size() - 1);
        Run sel = lay == null ? null : lay.runs().get(ui.runSel);
        int pw = Math.min(230, ui.width / 2);
        String less = tr("mccitybuilder.fix.less");
        framed(g, 1, pw, 15, 34, mx, my, (x, y, w) -> {
            int lw = Math.min(w / 2, ui.font().width(less) + 12);
            g.drawString(ui.font(), ui.fit(ui.getTitle().getString(), w - lw - 4, in(mx, my, x, y, w - lw, 10)), x, y, VanillaUi.LABEL, false);
            ui.button(g, x + w - lw, y - 3, lw, 14, less, false, false, 0, mx, my, () -> ui.more = false);
            return y;
        }, (x, y, w) -> advancedBody(g, lay, sel, x, y, w, mx, my), (x, y, w) -> {
            // Save (the primary action, green), Reset, Close; the keys under them.
            int bw = (w - 4) / 3;
            ui.button(g, x, y, bw, 20, tr("mccitybuilder.align.save"), true, lay == null, 0, mx, my, () -> ui.save(lay));
            ui.button(g, x + bw + 2, y, bw, 20, tr("mccitybuilder.align.reset"), false, sel == null, 0, mx, my, () -> ui.reset(sel));
            ui.button(g, x + 2 * (bw + 2), y, w - 2 * (bw + 2), 20, tr("mccitybuilder.align.close"), false, false, 0, mx, my, ui::onClose);
            String keys = tr("mccitybuilder.align.keys");
            g.drawString(ui.font(), ui.fit(keys, w, in(mx, my, x, y + 23, w, 10)), x, y + 24, 0xFF606060, false);
            return y;
        });
        if (lay == null) return;
        // The 3D view and the top-down map with the boxes.
        int px = 6, py = 6, vx = px + pw + 6, vw = ui.width - vx - 6, mh = Math.min(160, ui.height / 3), vh = ui.height - 12 - mh - 6;
        ui.view = new int[]{vx, py, vw, vh};
        VanillaUi.slot(g, vx, py, vw, vh);
        scene(g, lay, vx + 1, py + 1, vw - 2, vh - 2, mx, my);
        ui.map(g, lay, vx, py + vh + 6, vw, mh, mx, my);
    }

    /** The advanced panel's body: CASE (style, set, the case list, joint, case, turn), ALIGNMENT (the run and its numbers), ALL JOINTS. @return the y below it */
    int advancedBody(GuiGraphics g, Layout lay, Run sel, int ix, int iy, int iw, int mx, int my) {
        iy = ui.caption(g, ix, iy, iw, tr("mccitybuilder.align.sec.case"), mx, my);
        iy = ui.packFamily(g, ix, iy, iw, mx, my);
        iy = caseList(g, ix, iy, iw, mx, my);
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.role", Component.translatable("mccitybuilder.line.role." + ROLES[ui.role].name().toLowerCase(java.util.Locale.ROOT))).getString(),
                mx, my, d -> ui.confirm(() -> {
                    // Only the joint roles the set has.
                    for (int i = 0; i < ROLES.length; i++) {
                        ui.role = Math.floorMod(ui.role + d, ROLES.length);
                        if (ui.hasRole(ui.role)) break;
                    }
                    int[] ks = ui.kasesFor(ui.role);
                    if (java.util.Arrays.stream(ks).noneMatch(k -> k == ui.kase)) ui.kase = ks[0];
                    ui.faces = 0;
                    ui.dropDrafts();
                }));
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.case", CASES[ui.kase] + (ui.faces != 0 ? " (" + Integer.bitCount(ui.faces) + " flipped)" : "")).getString(), mx, my, d -> ui.confirm(() -> {
            // The cases this role makes (corners turn left or right; a tower stands at any joint); Flip turns single walls.
            int[] ks = ui.kasesFor(ui.role);
            int at = 0;
            for (int i = 0; i < ks.length; i++) if (ks[i] == ui.kase) at = i;
            ui.kase = ks[Math.floorMod(at + d, ks.length)];
            ui.faces = 0;
            ui.runSel = 0;
            ui.dropDrafts();
        }));
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.turn", ui.turn < 0 ? "auto (" + (lay == null ? "-" : turnLabel(lay.turn())) + ")" : turnLabel(ui.turn)).getString(), mx, my,
                d -> ui.confirm(() -> {
                    int i = Math.floorMod((ui.turn < 0 ? -1 : PieceLayout.ordinal(ui.turn)) + 1 + d, 9) - 1;
                    ui.dropDrafts();
                    ui.turn = i < 0 ? -1 : PieceLayout.fromOrdinal(i);
                }));
        if (lay == null) return wrapped(g, tr("mccitybuilder.align.missing"), ix, iy + 2, iw, 0xFFA02020) + 4;
        iy = ui.caption(g, ix, iy + 2, iw, tr("mccitybuilder.align.sec.align"), mx, my);
        // One tab per run (its direction; * = your alignment, red = would break blocks), the selected one green.
        int n = lay.runs().size(), tw = (iw - 2 * (n - 1)) / n;
        for (int r = 0; r < n; r++) {
            Run run = lay.runs().get(r);
            int fr = r;
            ui.button(g, ix + r * (tw + 2), iy, r == n - 1 ? iw - r * (tw + 2) : tw, 16, tr("mccitybuilder.fix.dir." + run.out()) + (run.overridden() ? "*" : ""),
                    !ui.jointSel && r == ui.runSel, false, run.bad() ? 0xFFFF6060 : run.chosen() ? TAB_CHOSEN : 0, mx, my, () -> ui.pieceSel(fr));
        }
        iy += 20;
        // The selected wall facing the other way (the planner flips walls to suit a joint): its own alignments.
        ui.button(g, ix, iy, iw, 20, tr("mccitybuilder.align.flipwall"), (ui.faces >> ui.runSel & 1) == 1, false, 0, mx, my, () -> ui.confirm(() -> {
            ui.faces ^= 1 << ui.runSel;
            ui.dropDrafts();
        }));
        iy += 22;
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.shift", sel.fit().shift()).getString(), mx, my, d -> ui.adjust(sel, d, 0));
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.depth", sel.fit().depth()).getString(), mx, my, d -> ui.adjust(sel, 0, d));
        iy = ui.picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.dy", sel.fit().dy()).getString(), mx, my, d -> ui.adjust(sel, 0, 0, d));
        String match = Component.translatable("mccitybuilder.align.match", String.format("%.2f", sel.fit().match())).getString();
        g.drawString(ui.font(), ui.fit(match, iw, in(mx, my, ix, iy, iw, 10)), ix, iy, VanillaUi.LABEL, false);
        iy += 11;
        String how = tr(sel.bad() ? "mccitybuilder.align.destructive" : sel.chosen() ? "mccitybuilder.align.chosen" : sel.overridden() ? "mccitybuilder.align.custom" : "mccitybuilder.align.auto");
        iy = wrapped(g, how, ix, iy, iw, sel.bad() ? 0xFFC02020 : sel.chosen() ? TEXT_CHOSEN : 0xFF505050) + 3;
        int hw = (iw - 2) / 2;
        ui.button(g, ix, iy, hw, 20, tr("mccitybuilder.align.autoalign"), false, false, 0, mx, my, () -> ui.autoAlign(lay));
        ui.button(g, ix + hw + 2, iy, iw - hw - 2, 20, tr("mccitybuilder.align.nextbest"), false, false, 0, mx, my, () -> ui.nextBest(lay, sel));
        iy += 22;
        if (ui.mirrorKase() >= 0) {
            ui.button(g, ix, iy, iw, 20, Component.translatable("mccitybuilder.align.mirror", ui.caseLabel(new Case(ui.role, ui.mirrorKase(), ui.faces))).getString(), false, false, 0, mx, my,
                    () -> ui.copyMirrored(lay));
            iy += 22;
        }
        iy = ui.caption(g, ix, iy + 2, iw, tr("mccitybuilder.align.sec.joints"), mx, my);
        int bw = (iw - 4) / 3;
        ui.button(g, ix, iy, bw, 20, tr("mccitybuilder.align.prevcase"), false, false, 0, mx, my, () -> ui.step(-1));
        ui.button(g, ix + bw + 2, iy, bw, 20, tr("mccitybuilder.align.nextcase"), false, false, 0, mx, my, () -> ui.step(1));
        ui.button(g, ix + 2 * (bw + 2), iy, iw - 2 * (bw + 2), 20, tr("mccitybuilder.align.check"), false, false, 0, mx, my, () -> {
            ui.status = null;
            ui.checking = true;
        });
        iy += 24;
        if (ui.note != null && System.currentTimeMillis() < ui.noteUntil) iy = wrapped(g, ui.note, ix, iy, iw, 0xFFC02020);
        return iy;
    }

    /** @return a lang key's text */
    static String tr(String key) {
        return Component.translatable(key).getString();
    }

    /** Text wrapped to {@code w} (never cut off). @return the y below it */
    int wrapped(GuiGraphics g, String text, int x, int y, int w, int colour) {
        for (var line : ui.font().split(Component.literal(text), w)) {
            g.drawString(ui.font(), line, x, y, colour, false);
            y += 10;
        }
        return y;
    }

    // What the case list drew last (the dev bridge reads it).
    List<Case> listed = List.of();

    /** The family's joint cases as list rows: verdict mark, name, the shown case highlighted; a click opens one. @return the y below */
    int caseList(GuiGraphics g, int x, int y, int w, int mx, int my) {
        List<Case> cs = ui.cases();
        listed = cs;
        if (cs.isEmpty()) return y;
        Map<Case, Verdict> vs = ui.verdicts(cs);
        int rh = 12, ry = y + 1;
        VanillaUi.slot(g, x, y, w, cs.size() * rh + 2);
        for (Case cz : cs) {
            boolean cur = cz.role() == ui.role && cz.kase() == ui.kase && cz.faces() == ui.faces, over = in(mx, my, x + 1, ry, w - 2, rh);
            // As vanilla's lists: the selected row black inside a white frame.
            if (cur) {
                g.fill(x + 1, ry, x + w - 1, ry + rh, 0xFFFFFFFF);
                g.fill(x + 2, ry + 1, x + w - 2, ry + rh - 1, 0xFF000000);
            } else if (over) g.fill(x + 1, ry, x + w - 1, ry + rh, 0x40FFFFFF);
            Verdict v = vs.get(cz);
            boolean wait = v == null || v.loading();
            g.drawString(ui.font(), wait ? "…" : v.ok() ? "✓" : "⚠", x + 4, ry + 2, wait ? 0xFFD0D0D0 : v.ok() ? 0xFF55FF55 : 0xFFFFAA00, true);
            g.drawString(ui.font(), ui.fit(ui.caseLabel(cz), w - 20, over), x + 15, ry + 2, 0xFFFFFFFF, true);
            if (!cur) ui.hits.add(new Hit(x + 1, ry, w - 2, rh, () -> {
                PlannerScreen.click();
                ui.confirm(() -> ui.select(cz));
            }));
            ry += rh;
        }
        return ry + 5;
    }

    /** One part of the side panel: draws at (x, y), {@code w} wide. @return the y below it */
    interface Part {
        int draw(int x, int y, int w);
    }

    // The panel body's height last frame per mode (0 simple, 1 advanced): the panel fits it (one frame behind).
    final int[] bodyH = {1000, 1000};

    /**
     * The side panel: a header, the body, and a footer pinned to the bottom. The panel is as tall as its content; when the
     * window is shorter the body scrolls (wheel, scrollbar) and what it hides takes no clicks.
     *
     * @param m 0 simple, 1 advanced (each keeps its own height and scroll)
     */
    void framed(GuiGraphics g, int m, int pw, int headH, int footH, int mx, int my, Part head, Part body, Part foot) {
        int px = 6, py = 6, ix = px + 7, iw = pw - 14;
        int ph = Math.min(ui.height - 12, 7 + headH + bodyH[m] + 4 + footH + 7);
        VanillaUi.panel(g, px, py, pw, ph);
        ui.panelBox = new int[]{px, py, pw, ph};
        head.draw(ix, py + 7, iw);
        int top = py + 7 + headH, bottom = py + ph - 7 - footH - 4, room = Math.max(0, bottom - top);
        boolean scrolls = bodyH[m] > room;
        ui.bodyScroll[m] = Math.max(0, Math.min(ui.bodyScroll[m], bodyH[m] - room));
        int from = ui.hits.size();
        String tip = ui.hoverTip;
        g.enableScissor(px + 3, top, px + pw - 3, bottom);
        int end = body.draw(ix, top - ui.bodyScroll[m], scrolls ? iw - 8 : iw);
        g.disableScissor();
        bodyH[m] = end + ui.bodyScroll[m] - top;
        if (!in(mx, my, px, top, pw, room)) ui.hoverTip = tip;
        for (int i = ui.hits.size() - 1; i >= from; i--) {
            Hit h = ui.hits.get(i);
            int y0 = Math.max(h.y(), top), y1 = Math.min(h.y() + h.h(), bottom);
            if (y1 <= y0) ui.hits.remove(i);
            else ui.hits.set(i, new Hit(h.x(), y0, h.w(), y1 - y0, h.run()));
        }
        if (scrolls && room > 0) {
            int th = Math.max(10, room * room / Math.max(1, bodyH[m]));
            VanillaUi.scroller(g, ix + iw - 6, top, room, top + (room - th) * ui.bodyScroll[m] / Math.max(1, bodyH[m] - room), th);
        }
        foot.draw(ix, bottom + 4, iw);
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
            boolean bad = r.bad() || !r.chosen() && PieceLayoutAlign.destructiveAt(new int[]{0, 0}, r.out(), lay.jb(), lay.joint(), r.grid(), lay.width(), lay.run(), f.shift(), f.depth(), f.dy());
            // A run that lines up without contact (stakes) counts as touching; a deliberate overlap is worth a look (amber).
            st[i] = r.chosen() ? com.volcanicmg.mccitybuilder.planner.JointHelp.GAP : com.volcanicmg.mccitybuilder.planner.JointHelp.armState(bad, JointEditorScreen.meets(lay, r) ? 0 : -1, 1);
        }
        return st;
    }

    static final int[] STATE_COLOUR = {0xFF40C040, 0xFFE0A020, 0xFFFF4040};
    // The same states as a tab's label (bright, over a grey button) and as text on the panel (dark).
    static final int[] TAB_STATE = {0xFF7CFF7C, 0xFFFFCC40, 0xFFFF6060}, TEXT_STATE = {0xFF1F7A1F, 0xFFA05A00, 0xFFC02020};
    // A deliberate overlap (orange): on the map, a tab's label, text on the panel.
    static final int MAP_CHOSEN = 0xFFFF9020, TAB_CHOSEN = 0xFFFFA850, TEXT_CHOSEN = 0xFFB04800;

    /**
     * The plain fixing mode: the family's joint cases (click one), whether this one's walls touch, Auto-fix, the wall to
     * adjust (also by clicking it in 3D or on the map), Left / Right / Closer / Further, Turn / Mirror; Save / Cancel
     * pinned at the bottom, Advanced at the top; a big 3D close-up with the selected wall outlined and a small top-down map.
     */
    void drawSimple(GuiGraphics g, int mx, int my) {
        int pw = Math.max(150, Math.min(200, ui.width / 3));
        Layout lay = ui.layout();
        if (lay != null) ui.runSel = Math.min(ui.runSel, lay.runs().size() - 1);
        String adv = tr("mccitybuilder.fix.more");
        framed(g, 0, pw, 15, 20, mx, my, (x, y, w) -> {
            // The set's name, and Advanced (the numbers).
            int lw = Math.min(w / 2, ui.font().width(adv) + 12);
            String set = Component.translatable("mccitybuilder.fix.family", ui.fam == null ? "-" : folderName(ui.fam)).getString();
            g.drawString(ui.font(), ui.fit(set, w - lw - 4, in(mx, my, x, y, w - lw, 10)), x, y, VanillaUi.LABEL, false);
            ui.button(g, x + w - lw, y - 3, lw, 14, adv, false, false, 0, mx, my, () -> ui.more = true);
            return y;
        }, (x, y, w) -> simpleBody(g, lay, x, y, w, mx, my), (x, y, w) -> {
            int half = (w - 2) / 2;
            ui.button(g, x, y, half, 20, tr("mccitybuilder.align.save"), true, lay == null, 0, mx, my, () -> ui.save(lay));
            ui.button(g, x + half + 2, y, w - half - 2, 20, tr("mccitybuilder.fix.cancel"), false, false, 0, mx, my, ui::onClose);
            return y;
        });
        if (lay == null) return;
        // The close-up, with the selected wall outlined; the map in its corner.
        int px = 6, py = 6, vx = px + pw + 6, vw = ui.width - vx - 6, vh = ui.height - 12;
        ui.view = new int[]{vx, py, vw, vh};
        VanillaUi.slot(g, vx, py, vw, vh);
        scene(g, lay, vx + 1, py + 1, vw - 2, vh - 2, mx, my);
        int ms = Math.max(60, Math.min(130, Math.min(vw, vh) / 3));
        ui.map(g, lay, vx + 4, py + vh - ms - 4, ms, ms, mx, my);
        // The keys, on up to three lines; in a small window one, cut (whole on hover), so the pieces stay in sight.
        String help = tr(ui.word("mccitybuilder.fix.keys"));
        int kx = vx + ms + 10, kw = Math.max(40, vw - ms - 16);
        var keys = ui.font().split(Component.literal(help), kw);
        if (keys.size() > 3) keys = ui.font().split(Component.literal(ui.fit(help, kw, in(mx, my, kx, py + vh - 15, kw, 13))), kw + 20);
        g.fill(kx - 4, py + vh - 7 - 10 * keys.size(), vx + vw - 1, py + vh - 1, 0x90000000);
        for (int k = 0; k < keys.size(); k++) g.drawString(ui.font(), keys.get(k), kx, py + vh - 3 - 10 * (keys.size() - k), 0xFFE0E0E0, true);
        // The view back to where it started.
        String fit = tr("mccitybuilder.fix.fitview");
        int fw = Math.min(vw - 8, ui.font().width(fit) + 12);
        ui.button(g, vx + vw - fw - 4, py + 4, fw, 16, fit, false, false, 0, mx, my, ui.mouse::centre);
    }

    /** The simple panel's body. @return the y below it */
    int simpleBody(GuiGraphics g, Layout lay, int ix, int iy, int iw, int mx, int my) {
        iy = ui.caption(g, ix, iy, iw, tr("mccitybuilder.fix.sec.joint"), mx, my);
        iy = caseList(g, ix, iy, iw, mx, my);
        if (lay == null) return wrapped(g, tr("mccitybuilder.align.missing"), ix, iy, iw, 0xFFA02020);
        int[] st = armStates(lay);
        int js = com.volcanicmg.mccitybuilder.planner.JointHelp.jointState(st), half = (iw - 2) / 2;
        // The whole joint's state, large.
        g.pose().pushPose();
        g.pose().translate(ix, iy, 0);
        g.pose().scale(1.5f, 1.5f, 1);
        // Amber only from deliberate overlaps: says so.
        boolean onlyChosen = js == com.volcanicmg.mccitybuilder.planner.JointHelp.GAP;
        for (int i = 0; i < st.length; i++) onlyChosen &= st[i] != com.volcanicmg.mccitybuilder.planner.JointHelp.GAP || lay.runs().get(i).chosen();
        String state = tr(onlyChosen ? "mccitybuilder.fix.state.chosen" : "mccitybuilder.fix.state." + js);
        g.drawString(ui.font(), ui.fit(state, (int) (iw / 1.5f), in(mx, my, ix, iy, iw, 13)), 0, 0, onlyChosen ? MAP_CHOSEN : STATE_COLOUR[js], true);
        g.pose().popPose();
        iy += 16;
        ui.button(g, ix, iy, iw, 20, tr("mccitybuilder.fix.auto"), false, false, 0, mx, my, () -> ui.autoFix(lay));
        iy += 24;
        // The wall to adjust: one tab per wall, its label coloured by its state, the selected one green.
        iy = ui.caption(g, ix, iy, iw, tr(ui.word("mccitybuilder.fix.sec.wall")), mx, my);
        int n = lay.runs().size(), tw = (iw - 2 * (n - 1)) / n;
        // The joint piece first, on a row of its own (four roads fill theirs), then its runs.
        ui.button(g, ix, iy, iw, 16, tr("mccitybuilder.fix.centre"), ui.jointSel, false, 0, mx, my, () -> ui.pieceSel(JointEditorMouse.JOINT));
        iy += 18;
        for (int r = 0; r < n; r++) {
            int bx = ix + r * (tw + 2), bw = r == n - 1 ? iw - r * (tw + 2) : tw, fr = r;
            boolean on = r == ui.runSel && !ui.jointSel;
            ui.button(g, bx, iy, bw, 16, tr("mccitybuilder.fix.dir." + lay.runs().get(r).out()), on, false, on ? 0 : lay.runs().get(r).chosen() ? TAB_CHOSEN : TAB_STATE[st[r]], mx, my,
                    () -> ui.pieceSel(fr));
            if (in(mx, my, bx, iy, bw, 16) && ui.hoverTip == null) ui.hoverTip = tr(ui.word("mccitybuilder.fix.wall"));
        }
        iy += 19;
        Run sel = lay.runs().get(ui.runSel);
        if (ui.jointSel) iy = jointButtons(g, lay, ix, iy, iw, mx, my);
        else iy = runButtons(g, sel, st[ui.runSel], ix, iy, iw, mx, my);
        ui.button(g, ix, iy, half, 20, tr("mccitybuilder.fix.turn"), false, false, 0, mx, my, () -> ui.confirm(() -> ui.turnJoint(lay)));
        if (in(mx, my, ix, iy, half, 20)) ui.hoverTip = tr("mccitybuilder.fix.turn.tip");
        ui.button(g, ix + half + 2, iy, iw - half - 2, 20, tr("mccitybuilder.fix.mirror"), false, false, 0, mx, my, () -> ui.confirm(() -> ui.mirrorJoint(lay)));
        if (in(mx, my, ix + half + 2, iy, iw - half - 2, 20)) ui.hoverTip = tr("mccitybuilder.fix.mirror.tip");
        iy += 24;
        // Back to the automatic layout: drops this case's saved nudges and turn (the same as Advanced's Auto-align).
        ui.button(g, ix, iy, iw, 20, tr("mccitybuilder.fix.reset"), false, false, 0, mx, my, () -> ui.autoAlign(lay));
        if (in(mx, my, ix, iy, iw, 20)) ui.hoverTip = tr("mccitybuilder.fix.reset.tip");
        iy += 24;
        if (ui.note != null && System.currentTimeMillis() < ui.noteUntil) iy = wrapped(g, ui.note, ix, iy, iw, 0xFF804000);
        return iy;
    }
    /** The selected wall or road: how it stands, and the buttons that move it. @return the y below */
    private int runButtons(GuiGraphics g, Run sel, int state, int ix, int iy, int iw, int mx, int my) {
        int half = (iw - 2) / 2;
        String arm = Component.translatable(ui.word("mccitybuilder.fix.arm"), Component.translatable("mccitybuilder.fix.dir." + sel.out()),
                Component.translatable(sel.chosen() ? "mccitybuilder.fix.arm.chosen" : "mccitybuilder.fix.arm." + state)).getString();
        g.drawString(ui.font(), ui.fit(arm, iw, in(mx, my, ix, iy, iw, 10)), ix, iy, sel.chosen() ? TEXT_CHOSEN : TEXT_STATE[state], false);
        if (sel.chosen() && in(mx, my, ix, iy, iw, 10)) ui.hoverTip = tr(ui.word("mccitybuilder.fix.arm.chosen.tip"));
        iy += 12;
        int right = com.volcanicmg.mccitybuilder.planner.JointHelp.rightShift(sel.out());
        ui.button(g, ix, iy, half, 20, tr("mccitybuilder.fix.left"), false, false, 0, mx, my, () -> ui.adjust(sel, -right, 0));
        ui.button(g, ix + half + 2, iy, iw - half - 2, 20, tr("mccitybuilder.fix.right"), false, false, 0, mx, my, () -> ui.adjust(sel, right, 0));
        iy += 22;
        ui.button(g, ix, iy, half, 20, tr("mccitybuilder.fix.closer"), false, false, 0, mx, my, () -> ui.adjust(sel, 0, 1));
        ui.button(g, ix + half + 2, iy, iw - half - 2, 20, tr("mccitybuilder.fix.further"), false, false, 0, mx, my, () -> ui.adjust(sel, 0, -1));
        iy += 22;
        // The end piece up / down from the joint's level (shown on the button while moved).
        String up = tr("mccitybuilder.fix.up"), down = tr("mccitybuilder.fix.down");
        ui.button(g, ix, iy, half, 20, sel.fit().dy() > 0 ? up + " (+" + sel.fit().dy() + ")" : up, false, false, 0, mx, my, () -> ui.adjust(sel, 0, 0, 1));
        ui.button(g, ix + half + 2, iy, iw - half - 2, 20, sel.fit().dy() < 0 ? down + " (" + sel.fit().dy() + ")" : down, false, false, 0, mx, my, () -> ui.adjust(sel, 0, 0, -1));
        iy += 22;
        return iy;
    }

    /** The joint piece selected: the buttons move it as seen in the 3D view. @return the y below */
    private int jointButtons(GuiGraphics g, Layout lay, int ix, int iy, int iw, int mx, int my) {
        int half = (iw - 2) / 2;
        g.drawString(ui.font(), ui.fit(tr("mccitybuilder.fix.centre.hint"), iw, in(mx, my, ix, iy, iw, 10)), ix, iy, VanillaUi.LABEL, false);
        iy += 12;
        String[] keys = {"left", "right", "back", "front"};
        int[][] ways = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
        for (int k = 0; k < 4; k++) {
            int[] way = ways[k];
            ui.button(g, k % 2 == 0 ? ix : ix + half + 2, iy, k % 2 == 0 ? half : iw - half - 2, 20, tr("mccitybuilder.fix." + keys[k]), false, false, 0, mx, my, () -> ui.nudgeJoint(lay, way[0], way[1]));
            if (k % 2 == 1) iy += 22;
        }
        ui.button(g, ix, iy, half, 20, tr("mccitybuilder.fix.up"), false, false, 0, mx, my, () -> ui.liftJoint(lay, 1));
        ui.button(g, ix + half + 2, iy, iw - half - 2, 20, tr("mccitybuilder.fix.down"), false, false, 0, mx, my, () -> ui.liftJoint(lay, -1));
        return iy + 22;
    }

    // How far past the joint piece the first view reaches: a 60-long road would leave the joint tiny.
    private static final int CLOSE_UP = 14;

    /**
     * The joint and its runs in 3D, each outlined by how it stands (green touching, amber a gap, red breaking blocks), the
     * selected one cyan, the one under the cursor white; {@link JointEditorMouse} moves them and the view.
     */
    void scene(GuiGraphics g, Layout lay, int x, int y, int w, int h, int mx, int my) {
        boolean fresh = ui.mouse.show(ui.pack + "|" + ui.fam + "|" + ui.role + "," + ui.kase + "," + ui.faces + "|" + lay.turn());
        int ox = ui.mouse.offX, oz = ui.mouse.offZ, n = lay.runs().size();
        List<PieceView.Part> parts = new ArrayList<>();
        // Per piece (the joint last) its outline.
        net.minecraft.world.phys.AABB[] boxes = new net.minecraft.world.phys.AABB[n + 1];
        parts.add(new PieceView.Part("align|" + ui.pack + "|" + lay.jointPath() + "|" + lay.turn(), lay.jointBp(), lay.jb()[0] + ox, -lay.joint().ground(), lay.jb()[1] + oz));
        boxes[n] = outline(lay.jb(), -lay.joint().ground(), lay.joint().sy(), ox, oz);
        for (int i = 0; i < n; i++) {
            Run r = lay.runs().get(i);
            Blueprint bp = PieceCatalog.rotated(ui.pack, r.path(), r.turns());
            // One straight per wall for a close-up; the numbers view shows the next one too, which stands on the ground.
            List<int[]> bs = ui.runBoxes(lay, r);
            boxes[i] = outline(bs.get(0), -r.grid().ground() + r.fit().dy(), r.grid().sy(), ox, oz);
            for (int k = 0; bp != null && k < (ui.more ? bs.size() : 1); k++)
                parts.add(new PieceView.Part("align|" + ui.pack + "|" + r.path() + "|" + Math.floorMod(r.turns(), 4), bp, bs.get(k)[0] + ox, -r.grid().ground() + (k == 0 ? r.fit().dy() : 0), bs.get(k)[1] + oz));
        }
        logScene(lay, parts);
        if (fresh) {
            net.minecraft.world.phys.AABB all = boxes[n], near = boxes[n].inflate(CLOSE_UP);
            for (net.minecraft.world.phys.AABB b : boxes) all = all.minmax(b);
            all = all.intersect(near);
            ui.mouse.frame = new float[]{(float) all.minX, (float) all.minY, (float) all.minZ, (float) all.maxX, (float) all.maxY, (float) all.maxZ};
        }
        int[] st = armStates(lay);
        int over = ui.modal.open() ? JointEditorMouse.NONE : ui.mouse.over(lay, mx, my), sel = ui.jointSel ? JointEditorMouse.JOINT : ui.runSel;
        PieceView.still = true;
        PieceView.panX = ui.mouse.panX;
        PieceView.panY = ui.mouse.panY;
        try {
            ui.toGui = PieceView.renderScene(g, parts, ui.mouse.frame, (pose, buffers) -> {
                var lines = buffers.getBuffer(net.minecraft.client.renderer.RenderType.lines());
                for (int i = 0; i <= n; i++) {
                    int at = i == n ? JointEditorMouse.JOINT : i;
                    // The joint piece yellow, as on the map: a tower as tall as its walls and built of the same stone
                    // otherwise reads as the walls running into each other.
                    int c = at == over ? 0xFFFFFF : at == sel ? 0x40E6FF : i == n ? 0xFFE040 : lay.runs().get(i).chosen() ? MAP_CHOSEN : STATE_COLOUR[st[i]];
                    net.minecraft.client.renderer.LevelRenderer.renderLineBox(pose, lines, boxes[i], (c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f, 1f);
                }
            }, null, null, x, y, w, h);
        } finally {
            PieceView.still = false;
        }
        // The map, the texts and tooltips lie over the pieces, however near these stand.
        g.flush();
        com.mojang.blaze3d.systems.RenderSystem.clear(org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
    }

    private static net.minecraft.world.phys.AABB outline(int[] b, int y, int sy, int ox, int oz) {
        return new net.minecraft.world.phys.AABB(b[0] + ox, y, b[1] + oz, b[2] + 1 + ox, y + sy, b[3] + 1 + oz).inflate(0.05);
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
    // The check list's verdict colours, dark enough to read on the panel's grey.
    static final int CHECK_GREEN = 0xFF1F7A1F, CHECK_AMBER = 0xFFA05A00;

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
        g.drawString(ui.font(), ui.fit(sum, iw, in(mx, my, ix, iy + 1, iw, 10)), ix, iy + 2, bad > 0 ? CHECK_AMBER : VanillaUi.LABEL, false);
        iy += 16;
        int rowH = 18, bottom = py + ph - 30, fit = Math.max(1, (bottom - iy) / rowH);
        ui.scroll = Math.max(0, Math.min(ui.scroll, Math.max(0, cs.size() - fit)));
        for (int i = ui.scroll; i < cs.size() && i < ui.scroll + fit; i++) {
            Case c = cs.get(i);
            Verdict v = vs.get(c);
            boolean wait1 = v == null || v.loading();
            g.drawString(ui.font(), wait1 ? "…" : v.ok() ? "✓" : "⚠", ix, iy + 5, wait1 ? 0xFF707070 : v.ok() ? CHECK_GREEN : CHECK_AMBER, false);
            g.drawString(ui.font(), ui.fit(ui.caseLabel(c), 134, in(mx, my, ix + 14, iy + 4, 134, 10)), ix + 14, iy + 5, VanillaUi.LABEL, false);
            if (!wait1 && v.ok()) g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.fix.state.0").getString(), iw - 150, in(mx, my, ix + 150, iy + 4, iw - 150, 10)), ix + 150, iy + 5, CHECK_GREEN, false);
            if (!wait1 && !v.ok()) {
                StringBuilder sb = new StringBuilder();
                for (String k : v.issues()) sb.append(sb.length() > 0 ? ", " : "").append(Component.translatable(ui.word("mccitybuilder.jointcheck." + k)).getString());
                g.drawString(ui.font(), ui.fit(sb.toString(), iw - 150 - 50, in(mx, my, ix + 150, iy + 4, iw - 200, 10)), ix + 150, iy + 5, CHECK_AMBER, false);
            }
            if (wait1 || !v.ok()) {
                ui.button(g, ix + iw - 44, iy, 44, 16, tr("mccitybuilder.jointcheck.fix"), false, false, 0, mx, my, () -> {
                    ui.checking = false;
                    ui.select(c);
                });
            }
            iy += rowH;
        }
        int by = py + ph - 24, bw = (iw - 4) / 2;
        String[] ks = {"recheck", "close"};
        for (int k = 0; k < 2; k++) {
            int fk = k;
            ui.button(g, ix + k * (bw + 2), by, bw, 20, tr("mccitybuilder.jointcheck." + ks[k]), false, false, 0, mx, my, () -> {
                if (fk == 0) ui.status = null;
                else ui.onClose();
            });
        }
    }
}
