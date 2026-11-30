package com.volcanicmg.mccitybuilder.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.planner.LineHelp;
import com.volcanicmg.mccitybuilder.planner.LineSnap;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.Ponder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;
import static com.volcanicmg.mccitybuilder.client.PonderDraw.*;
import static com.volcanicmg.mccitybuilder.client.PonderScreen.*;
import static com.volcanicmg.mccitybuilder.client.PonderDraw.*;
import static com.volcanicmg.mccitybuilder.client.PonderStage.*;

/**
 * The ponder screen's 2D layer: captions, the key hints, the timeline and its controls, hover tips.
 */
final class PonderOverlays {
    private final PonderScreen ui;

    PonderOverlays(PonderScreen ui) {
        this.ui = ui;
    }

    /** Edit nodes, the gliding cursor and its click ripple, callouts with leader lines (stacked, kept on the stage). */
    void overlays(GuiGraphics g, Matrix4f m, Scene s, Ponder.Step st, long el, float t, int vx, int vy, int vw, int vh) {
        int longest = longest();
        if (st.nodes) {
            float a = clamp01(el / 300f);
            for (Plan.Line l : s.lines()) {
                int[][] pts = {{l.x0(), l.z0()}, {l.x1(), l.z1()}, {(l.x0() + l.x1()) / 2, (l.z0() + l.z1()) / 2}};
                for (int k = 0; k < 3; k++) {
                    float[] sp = project(m, pts[k][0] + 0.5f, Ponder.ground(s.ground(), pts[k][0], pts[k][1]) + 2, pts[k][1] + 0.5f);
                    diamond(g, (int) sp[0], (int) sp[1], k < 2 ? 5 : 3, a);
                }
            }
        }
        List<int[]> placed = new ArrayList<>();
        for (Ponder.Callout c : st.callouts) {
            int cx = Ponder.coord(c.x(), longest, ui.loopW, ui.loopH), cz = Ponder.coord(c.z(), longest, ui.loopW, ui.loopH);
            float[] an = project(m, cx + 0.5f, Ponder.ground(s.ground(), cx, cz) + c.y(), cz + 0.5f);
            // A gap callout points at the gap's own box (where the layout left it).
            if (c.text().endsWith(".gap"))
                for (float[] bx : s.boxes())
                    if ((int) bx[7] < 0) an = project(m, (bx[0] + bx[3]) / 2, bx[4], (bx[2] + bx[5]) / 2);
            float a = easeOut((el - 350) / 300f);
            if (a <= 0) continue;
            String text = Component.translatable(c.text()).getString();
            List<String> ls = LineHelp.wrap(text, 130, ui.font()::width);
            int tw = 0;
            for (String ln : ls) tw = Math.max(tw, ui.font().width(ln));
            int bw = tw + 10, bh = ls.size() * 10 + 6;
            int bx = Math.max(vx + 4, Math.min((int) an[0] + 16, vx + vw - bw - 4)), by = Math.max(vy + 22, Math.min((int) an[1] - 34 + Math.round(6 * (1 - a)), vy + vh - bh - 4));
            // Stacked: never over another callout.
            for (boolean moved = true; moved; ) {
                moved = false;
                for (int[] r : placed)
                    if (bx < r[0] + r[2] && bx + bw > r[0] && by < r[1] + r[3] && by + bh > r[1]) {
                        by = r[1] + r[3] + 3;
                        moved = true;
                    }
            }
            placed.add(new int[]{bx, by, bw, bh});
            int acc = Ponder.calloutColor(c.text());
            line(g, (int) an[0], (int) an[1], bx + (an[0] < bx ? 0 : bw), by + bh / 2, alpha(0xFFFFFFFF, a));
            g.fill((int) an[0] - 2, (int) an[1] - 2, (int) an[0] + 2, (int) an[1] + 2, alpha(acc, a));
            g.fill(bx, by, bx + bw, by + bh, alpha(0xE8181C22, a));
            g.fill(bx, by, bx + bw, by + 1, alpha(acc, a));
            g.fill(bx, by + bh - 1, bx + bw, by + bh, alpha(acc, a));
            g.fill(bx, by, bx + 1, by + bh, alpha(acc, a));
            g.fill(bx + bw - 1, by, bx + bw, by + bh, alpha(acc, a));
            int ly = by + 4;
            for (String ln : ls) {
                g.drawString(ui.font(), ln, bx + 5, ly, alpha(0xFFFFFFFF, a), false);
                ly += 10;
            }
        }
        Ponder.Pos cur = Ponder.cursorAt(ui.topic(), ui.step, t, longest, ui.loopW, ui.loopH);
        if (cur != null) {
            int cx = (int) Math.floor(cur.x()), cz = (int) Math.floor(cur.z());
            // The pointer's tip on the cell's ground, in the world (so a moving camera carries it, never a jump).
            float[] to = project(m, (float) cur.x() + 0.5f, Ponder.ground(s.ground(), cx, cz) + 1, (float) cur.z() + 0.5f);
            int px = Math.round(to[0]), py = Math.round(to[1]);
            // The wheel's "Y nn (+n)" label, as the planner shows it under the cursor: the segment's steps, then the piece's.
            if (!st.ticks.isEmpty()) {
                int wn = Ponder.ticksDone(st, true, t), pn = Ponder.ticksDone(st, false, t);
                if (wn + pn > 0) {
                    String lb = Component.translatable("mccitybuilder.line.height.y", 70 + 2 + wn + pn, "+" + (pn > 0 ? pn : wn + 2)).getString();
                    int lw = ui.font().width(lb), lx = Math.min(px + 10, vx + vw - lw - 10), ly = Math.min(py + 12, vy + vh - 16);
                    g.fill(lx, ly, lx + lw + 6, ly + 13, 0xC0202020);
                    g.drawString(ui.font(), lb, lx + 3, ly + 3, 0xFFFFC040, false);
                }
            }
            if (cur.ripple() >= 0 && cur.ripple() < 1) {
                float u = cur.ripple();
                ring(g, px, py, (int) (3 + 12 * easeOut(u)), alpha(0xFFFFFFFF, 1 - u));
                ring(g, px, py, (int) (2 + 6 * easeOut(u)), alpha(0xFF40E6FF, 1 - u));
            }
            // The pointer's tip pixel sits on the target; pressed while it clicks or drags; a drag has the move badge.
            pointer(g, cur.down() ? "pressed" : "arrow", px, py);
            if (st.nodes && cur.down()) icon(g, Ponder.BADGES.get("move"), px + 8, py + 9);
            // The planner's cursor label (what the cursor snaps to), where the real one is drawn: below right of the pointer.
            if (st.label != null && cur.glide() >= 1) {
                String lb = Component.translatable(st.label).getString();
                int lw = ui.font().width(lb), lx = Math.min(px + 10, vx + vw - lw - 10), ly = Math.min(py + 12, vy + vh - 16);
                g.fill(lx, ly, lx + lw + 6, ly + 13, 0xC0202020);
                g.drawString(ui.font(), lb, lx + 3, ly + 3, 0xFF80E0FF, false);
            }
        }
    }

    /** The step's key caps, top left of the stage, popping in. */
    void keys(GuiGraphics g, Ponder.Step st, long el, int vx, int vy) {
        int kx = vx + 6, ky = vy + 6;
        for (int i = 0; i < st.keys.size(); i++) {
            String k = st.keys.get(i);
            float u = easeOutBack((el - 120 - i * 60) / 220f);
            if (u <= 0) continue;
            String l = k.startsWith("#") ? Component.translatable("mccitybuilder.hint.key." + k.substring(1)).getString() : k;
            if (k.equals("/")) {
                g.drawString(ui.font(), l, kx + 1, ky + 4, 0xFFFFFFFF, false);
                kx += ui.font().width(l) + 3;
                continue;
            }
            int cw = ui.font().width(l) + 8;
            g.pose().pushPose();
            g.pose().translate(kx + cw / 2f, ky + 8, 0);
            g.pose().scale(u, u, 1);
            g.pose().translate(-(kx + cw / 2f), -(ky + 8), 0);
            cap(g, kx, ky, cw, 16, l);
            g.pose().popPose();
            kx += cw + 3;
        }
    }

    /** A key cap: the planner guide's style, a little larger. */
    void cap(GuiGraphics g, int x, int y, int w, int h, String label) {
        g.fill(x, y, x + w, y + h, VanillaUi.SLOT_DARK);
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, VanillaUi.PANEL);
        g.fill(x + 1, y + 1, x + w - 2, y + 2, VanillaUi.HIGHLIGHT);
        g.fill(x + 1, y + 1, x + 2, y + h - 2, VanillaUi.HIGHLIGHT);
        g.fill(x + 2, y + h - 2, x + w - 1, y + h - 1, VanillaUi.SLOT);
        g.fill(x + w - 2, y + 2, x + w - 1, y + h - 1, VanillaUi.SLOT);
        g.drawString(ui.font(), label, x + (w - ui.font().width(label)) / 2, y + (h - 8) / 2, VanillaUi.LABEL, false);
    }

    /** Hovering a piece: its name and size, like the piece card. */
    void hover(GuiGraphics g, Matrix4f m, Scene s, int mx, int my, int vx, int vy, int vw, int vh) {
        if (ui.viewDrag || mx < vx || my < vy || mx >= vx + vw || my >= vy + vh) return;
        PieceView.Part best = null;
        double bd = 14;
        for (PieceView.Part q : s.parts()) {
            float[] c = project(m, q.x() + q.bp().getSizeX() / 2f, q.y() + q.bp().getSizeY() / 2f, q.z() + q.bp().getSizeZ() / 2f);
            double d = Math.hypot(c[0] - mx, c[1] - my);
            if (d < bd) {
                bd = d;
                best = q;
            }
        }
        if (best == null) return;
        String path = best.key().split("\\|")[2];
        String name = path.substring(path.lastIndexOf('/') + 1).replace(".blueprint", "");
        String t = name + "  " + best.bp().getSizeX() + " x " + best.bp().getSizeY() + " x " + best.bp().getSizeZ();
        int tw = ui.font().width(t), tx = Math.min(mx + 10, vx + vw - tw - 8), ty = Math.max(vy + 4, my - 16);
        g.fill(tx, ty, tx + tw + 6, ty + 12, 0xE8181C22);
        g.drawString(ui.font(), t, tx + 3, ty + 2, 0xFFFFFFFF, false);
    }

    /** The caption under the stage, fading in, with key names drawn as key caps. */
    void caption(GuiGraphics g, Ponder.Step st, long el, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0xFF1C2128);
        g.fill(x, y, x + 2, y + h, 0xFF40A0E0);
        float a = clamp01(el / 250f);
        int tx = x + 8, ty = y + 5, lineH = 12;
        String full = Component.translatable(st.caption).getString();
        if (LineHelp.wrap(full, w - 14, ui.font()::width).size() * lineH + 5 > h) ui.tips.add(new Hit(x, y, w, h, null, Component.literal(full)));
        for (String word : full.split(" ")) {
            String bare = word.replaceAll("^[(]|[).,:;]+$", "");
            boolean key = CAPTION_KEYS.contains(bare);
            int ww = key ? ui.font().width(bare) + 6 + ui.font().width(word.substring(word.indexOf(bare) + bare.length())) : ui.font().width(word);
            if (tx + ww > x + w - 6) {
                tx = x + 8;
                ty += lineH;
                if (ty + 9 > y + h) break;
            }
            if (key) {
                String pre = word.substring(0, word.indexOf(bare)), post = word.substring(word.indexOf(bare) + bare.length());
                g.drawString(ui.font(), pre, tx, ty, alpha(0xFFFFFFFF, a), false);
                tx += ui.font().width(pre);
                int cw = ui.font().width(bare) + 6;
                g.fill(tx, ty - 2, tx + cw, ty + 9, alpha(0xFF373737, a));
                g.fill(tx + 1, ty - 1, tx + cw - 1, ty + 8, alpha(0xFFC6C6C6, a));
                g.drawString(ui.font(), bare, tx + 3, ty, alpha(0xFF404040, a), false);
                tx += cw;
                g.drawString(ui.font(), post, tx, ty, alpha(0xFFFFFFFF, a), false);
                tx += ui.font().width(post);
            } else {
                g.drawString(ui.font(), word, tx, ty, alpha(0xFFFFFFFF, a), false);
                tx += ui.font().width(word);
            }
            tx += ui.font().width(" ");
        }
    }

    // Words in captions drawn as key caps.
    static final Set<String> CAPTION_KEYS = Set.of("Shift", "C", "R", "X", "H", "F", "G", "Tab", "Del", "Backspace", "Esc", "PgUp", "PgDn", "Alt-click");

    /** One segment per step: done ones full, the current one filling, all clickable. */
    void timeline(GuiGraphics g, int mx, int my, float t, int x, int y, int w, int n) {
        int gap = 3, segW = (w - (n - 1) * gap) / n;
        for (int i = 0; i < n; i++) {
            int sx = x + i * (segW + gap), fi = i;
            boolean over = mx >= sx && mx < sx + segW && my >= y - 2 && my < y + 10;
            g.fill(sx, y, sx + segW, y + 8, VanillaUi.SLOT_DARK);
            g.fill(sx + 1, y + 1, sx + segW - 1, y + 7, over ? 0xFF4A5560 : 0xFF2A3038);
            int fw = i < ui.step ? segW - 2 : i == ui.step ? (int) ((segW - 2) * t) : 0;
            g.fill(sx + 1, y + 1, sx + 1 + fw, y + 7, i == ui.step ? 0xFF56B4F0 : 0xFF3A7FB0);
            ui.hits.add(new Hit(sx, y - 2, segW, 12, () -> ui.go(ui.topic, fi)));
        }
    }

    /** Back, play / pause, next, replay as icon buttons; Tips and Close as text buttons, right. */
    void controls(GuiGraphics g, int mx, int my, int x, int y, int w) {
        String[] icons = {"back", ui.paused ? "play" : "pause", "next", "again"};
        for (int i = 0; i < icons.length; i++) {
            int bx = x + i * 22, fi = i;
            boolean over = mx >= bx && mx < bx + 20 && my >= y && my < y + 20;
            VanillaUi.button(g, bx, y, 20, 20, false, false, over);
            icon(g, icons[i], bx + 4, y + 4, 1);
            ui.hits.add(new Hit(bx, y, 20, 20, () -> button(fi)));
        }
        String[] keys = {"replay", "close"};
        for (int i = 0; i < keys.length; i++) {
            String l = Component.translatable("mccitybuilder.ponder.btn." + keys[i]).getString();
            int bw = Math.max(50, ui.font().width(l) + 12), bx = x + w - (keys.length - i) * (bw + 2) + 2, fi = i + 4;
            boolean over = mx >= bx && mx < bx + bw && my >= y && my < y + 20;
            VanillaUi.button(g, bx, y, bw, 20, false, false, over);
            VanillaUi.buttonLabel(g, ui.font(), l, bx, y, bw, 20, VanillaUi.INK);
            ui.hits.add(new Hit(bx, y, bw, 20, () -> button(fi)));
        }
    }

    void button(int i) {
        switch (i) {
            case 0 -> ui.go(ui.topic, ui.step - 1);
            case 1 -> {
                ui.paused = !ui.paused;
                ui.stepStart = System.currentTimeMillis();
            }
            case 2 -> ui.go(ui.topic, ui.step + 1);
            case 3 -> {
                ui.paused = false;
                ui.go(ui.topic, 0);
            }
            case 4 -> {
                PlannerScreen.tipStep = 0;
                ui.onClose();
            }
            default -> ui.onClose();
        }
    }

    int longest() {
        String tool = ui.topic().tool() != null ? ui.topic().tool() : LineView.tool != null ? LineView.tool : "wall";
        String fam = ui.family(tool);
        if (fam == null) return 5;
        int lg = 0;
        for (int l : PieceCatalog.runLengths(new Plan.Line(tool, 0, 0, 30, 0, ui.pack, fam, LineView.level, LineView.variant, false, false))) lg = Math.max(lg, l);
        return Math.max(1, lg);
    }
}
