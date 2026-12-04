package com.volcanicmg.mccitybuilder.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;
import static com.volcanicmg.mccitybuilder.client.PonderDraw.*;
import static com.volcanicmg.mccitybuilder.client.PonderOverlays.*;
import static com.volcanicmg.mccitybuilder.client.PonderScreen.*;
import static com.volcanicmg.mccitybuilder.client.PonderDraw.*;
import static com.volcanicmg.mccitybuilder.client.PonderOverlays.*;

/**
 * The ponder screen's 3D stage: the scene's blocks drawn step by step, the plate, boxes and the drop-in poof.
 */
final class PonderStage {
    private final PonderScreen ui;

    PonderStage(PonderScreen ui) {
        this.ui = ui;
    }

    Scene scene(Ponder.Step st, String tool, String fam, int[] lens, int longest) {
        List<Ponder.Seg> segs = new ArrayList<>();
        for (String spec : st.lines) segs.add(Ponder.seg(spec, longest, ui.loopW, ui.loopH));
        List<Ponder.Seg> spec = List.copyOf(segs);
        Map<Long, Integer> types = new HashMap<>();
        for (var en : st.joints.entrySet()) {
            String[] c = en.getKey().split(" ");
            types.put(Plan.cell(Ponder.coord(c[0], longest, ui.loopW, ui.loopH), Ponder.coord(c[1], longest, ui.loopW, ui.loopH)), en.getValue());
        }
        String ground = st.ground;
        PieceCatalogPlace.groundOverride = (x, z) -> Ponder.ground(ground, x, z);
        try {
            // "gap": the far end moves out a cell at a time until some cells stay uncovered (laid out without Fill gaps).
            for (int i = 0; i < segs.size(); i++) {
                Ponder.Seg s = segs.get(i);
                for (int k = 0; s.gap() && k < 2 * longest; k++) {
                    List<Ponder.Seg> plain = new ArrayList<>(segs);
                    plain.set(i, new Ponder.Seg(s.x0(), s.z0(), s.x1(), s.z1(), s.fit(), false, s.height(), s.dy(), true, s.ghost(), s.flip(), s.gate()));
                    if (PieceCatalog.layout(ui.lines(plain, tool, fam, ground), types).shortened().get(i) >= 1) break;
                    int dx = Integer.signum(s.x1() - s.x0()), dz = Integer.signum(s.z1() - s.z0());
                    for (int q = 0; q < segs.size(); q++) segs.set(q, moveEnd(segs.get(q), s.x1(), s.z1(), dx, dz));
                    s = segs.get(i);
                }
            }
            List<Plan.Line> lines = ui.lines(segs, tool, fam, ground);
            PieceCatalog.Layout lay = PieceCatalog.layout(lines, types);
            // "~": a far end moves out until the pieces fit exactly (and every end there with it).
            for (int pass = 0; pass < 2; pass++) {
                boolean moved = false;
                for (int i = 0; i < segs.size(); i++) {
                    Ponder.Seg s = segs.get(i);
                    if (!s.fit() || lay.shortened().get(i) == 0) continue;
                    int cells = LineSnap.length(new int[]{s.x0(), s.z0()}, new int[]{s.x1(), s.z1()}) + 1, max = 2 * longest;
                    int d = LineSnap.extension(cells, lay.offs().get(i)[0], lay.offs().get(i)[1], lens, max);
                    if (d <= 0) continue;
                    int dx = Integer.signum(s.x1() - s.x0()) * d, dz = Integer.signum(s.z1() - s.z0()) * d;
                    for (int k = 0; k < segs.size(); k++) segs.set(k, moveEnd(segs.get(k), s.x1(), s.z1(), dx, dz));
                    moved = true;
                }
                if (!moved) break;
                lines = ui.lines(segs, tool, fam, ground);
                lay = PieceCatalog.layout(lines, types);
            }
            List<PieceView.Part> parts = new ArrayList<>();
            List<float[]> boxes = new ArrayList<>();
            if (!huts(st, longest, parts, boxes)) return Scene.loading(ground);
            Map<Long, int[]> moved = new HashMap<>();
            for (int i = 0; i < segs.size(); i++) {
                Ponder.Seg a = spec.get(i), b = segs.get(i);
                if (a.x0() != b.x0() || a.z0() != b.z0()) moved.put(Plan.cell(a.x0(), a.z0()), new int[]{b.x0(), b.z0()});
                if (a.x1() != b.x1() || a.z1() != b.z1()) moved.put(Plan.cell(a.x1(), a.z1()), new int[]{b.x1(), b.z1()});
            }
            // Ghost segments (the planner's preview): only their outlines, appearing in order along them.
            int ghosts = 0, gk = 0;
            for (int i = 0; i < lines.size(); i++) if (segs.get(i).ghost()) ghosts += lay.lines().get(i).size();
            for (int i = 0; i < lines.size(); i++) {
                int col = colour(st.colours.getOrDefault(i, "green"));
                if (segs.get(i).ghost()) {
                    List<PieceCatalog.Placed> ps = new ArrayList<>(lay.lines().get(i));
                    int[] a = {lines.get(i).x0(), lines.get(i).z0()};
                    // From the segment's start out (the cursor draws it that way).
                    ps.sort(java.util.Comparator.comparingInt(p -> Math.abs((p.box()[0] + p.box()[2]) / 2 - a[0]) + Math.abs((p.box()[1] + p.box()[3]) / 2 - a[1])));
                    for (PieceCatalog.Placed p : ps) {
                        var bp = PieceCatalog.rotated(ui.pack, p.path(), p.turns());
                        if (bp == null) return Scene.loading(ground);
                        int[] b = p.box(), sb = solid("ponder|" + ui.pack + "|" + p.path() + "|" + com.volcanicmg.mccitybuilder.planner.PieceLayout.normOrient(p.turns()), bp);
                        boxes.add(new float[]{b[0] + sb[0], Math.max(p.y0() + sb[1], p.level()), b[1] + sb[2], b[0] + sb[3] + 1, p.y0() + sb[4] + 1, b[1] + sb[5] + 1, col, -2,
                                ++gk / (float) ghosts});
                    }
                    continue;
                }
                for (PieceCatalog.Placed p : lay.lines().get(i)) {
                    var bp = PieceCatalog.rotated(ui.pack, p.path(), p.turns());
                    if (bp == null) return Scene.loading(ground);
                    parts.add(new PieceView.Part("ponder|" + ui.pack + "|" + p.path() + "|" + com.volcanicmg.mccitybuilder.planner.PieceLayout.normOrient(p.turns()), bp, p.box()[0], p.y0(), p.box()[1]));
                    int[] b = p.box();
                    // The outline round the blocks the piece really has, from the ground up (its buried rows are under the plate).
                    int[] sb = solid(parts.get(parts.size() - 1).key(), bp);
                    boxes.add(new float[]{b[0] + sb[0], Math.max(p.y0() + sb[1], p.level()), b[1] + sb[2], b[0] + sb[3] + 1, p.y0() + sb[4] + 1, b[1] + sb[5] + 1, col, parts.size() - 1});
                    // Air under a raised piece: amber from the lowest ground up to where it stands.
                    if (p.level() - p.low() >= 2) boxes.add(new float[]{b[0] + 0.1f, p.low(), b[1] + 0.1f, b[2] + 0.9f, p.level(), b[3] + 0.9f, 0xFFFFB31A, parts.size() - 1});
                }
                int[] gp = lay.gaps().get(i);
                // A step with a preview (ghosts) or a gate shows something else: its gaps aren't what it teaches.
                if (gp != null && !lay.lines().get(i).isEmpty() && ghosts == 0 && !lines.get(i).gate()) {
                    int gy = lay.lines().get(i).get(0).level();
                    boxes.add(new float[]{gp[0], gy, gp[1], gp[2] + 1, gy + 1.5f, gp[3] + 1, 0xFFFFB31A, -1});
                }
            }
            return new Scene(parts, boxes, lines, ground, lay.complete(), longest, moved);
        } finally {
            PieceCatalogPlace.groundOverride = null;
        }
    }

    /**
     * Stands the step's huts ({@link Ponder.Step#huts}), each turned so its front door faces the way asked (the box's
     * middle on that side when no turn has such a door) with the cell outside the door on the given cell, its hut block
     * on the ground.
     *
     * @return false while a hut's blueprint loads
     */
    boolean huts(Ponder.Step st, int longest, List<PieceView.Part> parts, List<float[]> boxes) {
        for (String[] h : st.huts) {
            Blueprints.Hut hut = ui.hut();
            if (hut == null) return ui.hutless || ui.hutsLoading();
            int side = Integer.parseInt(h[2]), ax = Ponder.coord(h[0], longest, ui.loopW, ui.loopH), az = Ponder.coord(h[1], longest, ui.loopW, ui.loopH);
            int turns = -1;
            int[] box = null, fr = null;
            for (int r = 0; r < 4; r++) {
                int[] bx = Blueprints.bounds(hut.pack(), hut.path(), PieceCatalog.rotation(r));
                if (bx == null) return ui.hutsLoading();
                int[] f = Blueprints.front(hut.pack(), hut.path(), PieceCatalog.rotation(r));
                if (turns < 0 || f != null && f[0] == side && (fr == null || fr[0] != side)) {
                    turns = r;
                    box = bx;
                    fr = f;
                }
            }
            boolean door = fr != null && fr[0] == side;
            int fx = door ? fr[1] : (box[0] + box[3]) / 2, fz = door ? fr[2] : (box[2] + box[5]) / 2;
            // The hut block, from the door's outside cell.
            int hx = side == 0 ? ax - box[3] - 1 : side == 2 ? ax - box[0] + 1 : ax - fx, hz = side == 1 ? az - box[5] - 1 : side == 3 ? az - box[2] + 1 : az - fz;
            var bp = PieceCatalog.rotated(hut.pack(), hut.path(), turns);
            if (bp == null) return ui.hutsLoading();
            parts.add(new PieceView.Part("ponderhut|" + hut.pack() + "|" + hut.path() + "|" + turns, bp, hx + box[0], box[1], hz + box[2]));
            boxes.add(new float[]{hx + box[0], 0, hz + box[2], hx + box[3] + 1, box[4] + 1, hz + box[5] + 1, 0xFF4DFF4D, parts.size() - 1});
        }
        return true;
    }

    /** @return true for a hut standing in the scene (never dropped in or sunk) */
    static boolean hut(PieceView.Part q) {
        return q.key().startsWith("ponderhut|");
    }

    void draw(GuiGraphics g, int mx, int my) {
        ui.hits.clear();
        ui.tips.clear();
        ui.renderBackground(g, mx, my, 0);
        long now = System.currentTimeMillis();
        float dt = ui.lastFrame == 0 ? 0 : Math.min(100, now - ui.lastFrame);
        ui.lastFrame = now;
        int w = Math.min(ui.width - 8, Math.max(420, (int) (ui.width * 0.9f))), h = Math.min(ui.height - 8, Math.max(280, (int) (ui.height * 0.92f)));
        int x = (ui.width - w) / 2, y = (ui.height - h) / 2, p = 6;
        VanillaUi.panel(g, x, y, w, h);
        Ponder.Topic tp = ui.topic();
        int n = tp.steps().size();
        // Title bar: the topic's item, "Help · Topic · step n/N".
        // Its own slot, clear of the text.
        VanillaUi.slot(g, x + p, y + p - 3, 18, 18);
        icon(g, tp.id(), x + p + 1, y + p - 2, 1);
        String head = ui.getTitle().getString() + "  ·  " + Component.translatable("mccitybuilder.ponder." + tp.id() + ".title").getString() + "  ·  "
                + Component.translatable("mccitybuilder.ponder.step", ui.step + 1, n).getString();
        g.drawString(ui.font(), ui.fit(head, x + p + 23, y + p, w - 2 * p - 23 - 4, 12), x + p + 23, y + p + 2, VanillaUi.LABEL, false);
        // Topic cards, left: the topic's item in a slot, its title and a one-line summary, never cut.
        int need = 0;
        for (Ponder.Topic tt : Ponder.TOPICS)
            for (String k : new String[]{".title", ".summary"}) need = Math.max(need, ui.font().width(Component.translatable("mccitybuilder.ponder." + tt.id() + k).getString()));
        int cw = Math.min(need + 34, w / 4), cy = y + p + 16, ch = Math.min(36, (h - 22 - p) / Ponder.TOPICS.size() - 2);
        for (int i = 0; i < Ponder.TOPICS.size(); i++) {
            int by = cy + i * (ch + 2), fi = i;
            boolean on = i == ui.topic, over = mx >= x + p && mx < x + p + cw && my >= by && my < by + ch;
            if (on) VanillaUi.slot(g, x + p, by, cw, ch);
            else VanillaUi.button(g, x + p, by, cw, ch, false, false, over);
            int slotY = by + (ch - 18) / 2;
            VanillaUi.slot(g, x + p + 5, slotY, 18, 18);
            if (on) {
                // The active topic: a white frame round its slot.
                g.fill(x + p + 4, slotY - 1, x + p + 24, slotY, 0xFFFFFFFF);
                g.fill(x + p + 4, slotY + 18, x + p + 24, slotY + 19, 0xFFFFFFFF);
                g.fill(x + p + 4, slotY, x + p + 5, slotY + 18, 0xFFFFFFFF);
                g.fill(x + p + 23, slotY, x + p + 24, slotY + 18, 0xFFFFFFFF);
            }
            icon(g, Ponder.TOPICS.get(i).id(), x + p + 6, slotY + 1, 1);
            String t = Component.translatable("mccitybuilder.ponder." + Ponder.TOPICS.get(i).id() + ".title").getString();
            String sm = Component.translatable("mccitybuilder.ponder." + Ponder.TOPICS.get(i).id() + ".summary").getString();
            int tx = x + p + 29;
            boolean two = ch > 26;
            int room = x + p + cw - tx - 4;
            g.drawString(ui.font(), ui.fit(t, tx, two ? by + ch / 2 - 11 : by + (ch - 10) / 2, room, 10), tx, two ? by + ch / 2 - 10 : by + (ch - 8) / 2, on ? 0xFFFFFFA0 : VanillaUi.INK, on);
            if (two) g.drawString(ui.font(), ui.fit(sm, tx, by + ch / 2, room, 10), tx, by + ch / 2 + 1, on ? 0xFFE0E0E0 : 0xFF505050, false);
            ui.hits.add(new Hit(x + p, by, cw, ch, () -> ui.go(fi, 0)));
        }
        // The stage, caption, timeline and controls, right.
        int sx = x + p + cw + 6, sw = x + w - p - sx, sy = y + p + 16, ctrlY = y + h - p - 20, tlY = ctrlY - 12, capH = 34, capY = tlY - 4 - capH;
        int sh = capY - 4 - sy;
        ui.view = new int[]{sx, sy, sw, sh};
        stage(g, sx, sy, sw, sh);
        List<Scene> sc = ui.scenes();
        Ponder.Step st = tp.steps().get(ui.step);
        long el = ui.freeze >= 0 ? (long) (ui.freeze * Ponder.STEP_MS) : ui.paused ? Long.MAX_VALUE / 4 : now - ui.stepStart;
        float t = clamp01(el / (float) Ponder.STEP_MS);
        if (sc == null) g.drawString(ui.font(), Component.translatable("mccitybuilder.ponder.loading"), sx + 8, sy + 8, 0xFFE0E0E0, false);
        else scene(g, mx, my, sc, st, el, t, dt, sx, sy, sw, sh);
        ui.ponderOverlays.caption(g, st, el, sx, capY, sw, capH);
        ui.ponderOverlays.timeline(g, mx, my, t, sx, tlY, sw, n);
        ui.ponderOverlays.controls(g, mx, my, sx, ctrlY, sw);
        for (Hit th : ui.tips)
            if (mx >= th.x() && mx < th.x() + th.w() && my >= th.y() && my < th.y() + th.h()) {
                g.pose().pushPose();
                g.pose().translate(0, 0, 1000);
                g.renderTooltip(ui.font(), ui.font().split(th.tip(), 220), mx, my);
                g.pose().popPose();
                break;
            }
        // Auto-play: the next step when this one is done; the last one stays.
        if (!ui.paused && ui.freeze < 0 && el > Ponder.STEP_MS + 700 && ui.step < n - 1) ui.go(ui.topic, ui.step + 1);
    }

    /** A dark stage: a vertical gradient and a soft vignette. */
    void stage(GuiGraphics g, int x, int y, int w, int h) {
        VanillaUi.slot(g, x - 1, y - 1, w + 2, h + 2);
        g.fillGradient(x, y, x + w, y + h, 0xFF2E3946, 0xFF101419);
        int v = Math.min(36, Math.min(w, h) / 6);
        g.fillGradient(x, y, x + w, y + v, 0x90000000, 0x00000000);
        g.fillGradient(x, y + h - v, x + w, y + h, 0x00000000, 0x90000000);
        for (int i = 0; i < v; i++) {
            int a = (int) (0x90 * (1 - i / (float) v) * (1 - i / (float) v));
            g.fill(x + i, y, x + i + 1, y + h, a << 24);
            g.fill(x + w - 1 - i, y, x + w - i, y + h, a << 24);
        }
    }

    void scene(GuiGraphics g, int mx, int my, List<Scene> sc, Ponder.Step st, long el, float t, float dt, int sx, int sy, int sw, int sh) {
        Scene s = sc.get(ui.step), prev = ui.step > 0 ? sc.get(ui.step - 1) : null;
        Set<String> before = new HashSet<>(), now = new HashSet<>();
        if (prev != null) for (PieceView.Part q : prev.parts()) before.add(id(q));
        // Huts stand from the first step.
        for (PieceView.Part q : s.parts()) {
            now.add(id(q));
            if (hut(q)) before.add(id(q));
        }
        // The plate under this step (holes where its pieces stand), baked once; before a click step's click (an edit
        // drag's release), only under the pieces already standing (no trench where the new ones will drop).
        float clickAt = Ponder.clickAt(st);
        boolean drags = st.path.stream().anyMatch(w -> w.kind() == 'r');
        long wait = clickAt >= 0 ? (long) (clickAt * Ponder.STEP_MS) : 0;
        boolean held = clickAt >= 0 && el < wait;
        // The pieces going: sunk at the click when some of the step's pieces stay (an end cap stays until its corner drops), at once when the whole scene is replaced.
        List<PieceView.Part> leaving = new ArrayList<>();
        boolean survives = false;
        if (prev != null) {
            for (PieceView.Part q : prev.parts()) if (!now.contains(id(q))) leaving.add(q);
            survives = leaving.size() < prev.parts().size();
        }
        // A drag moves them at its release, even when every piece changes.
        long gone = survives || drags ? el - wait : el;
        // They stand in holes of the plate until they have sunk (else they would be buried in grass, showing as dashes).
        boolean sinking = !leaving.isEmpty() && gone < 450;
        List<PieceView.Part> standing = new ArrayList<>();
        for (PieceView.Part q : s.parts()) if (!held || before.contains(id(q))) standing.add(q);
        if (sinking) standing.addAll(leaving);
        String plateKey = "ponderplate|" + ui.pack + "|" + ui.topic + "|" + ui.step + (held ? "|held" : "") + (sinking ? "|sink" : "");
        int[] pb = plate(s, standing, plateKey);
        List<PieceView.Part> parts = new ArrayList<>();
        List<Float> lifts = new ArrayList<>(), grows = new ArrayList<>();
        parts.add(new PieceView.Part(plateKey, null, pb[0], pb[1], pb[2]));
        lifts.add(0f);
        grows.add(1f);
        // New pieces drop in one after another with a little overshoot; the ones going sink out.
        float[] land = new float[s.parts().size()], ghost = new float[s.parts().size()];
        // A click step: until the click its new pieces are the planner's outline, growing behind the cursor; then they drop.
        int fresh0 = 0;
        for (PieceView.Part q : s.parts()) if (!before.contains(id(q))) fresh0++;
        Ponder.Pos cur = ui.cursor(t);
        float glide = cur == null ? easeInOut(t * 2.2f) : cur.glide();
        // The piece a Ctrl tick steps: the one under the cursor's last waypoint.
        int pieceIdx = -1;
        if (!st.ticks.isEmpty() && !st.path.isEmpty()) {
            var lw = st.path.get(st.path.size() - 1);
            double[] pc = ui.at(ui.step, lw.x(), lw.z());
            int pcx = (int) pc[0], pcz = (int) pc[1];
            for (int i = 0; i < s.parts().size(); i++) {
                var q = s.parts().get(i);
                if (pcx >= q.x() && pcx < q.x() + q.bp().getSizeX() && pcz >= q.z() && pcz < q.z() + q.bp().getSizeZ()) pieceIdx = i;
            }
        }
        int k = 0;
        boolean previewed = prev != null && prev.boxes().stream().anyMatch(b -> (int) b[7] == -2 && (int) b[6] == colour("cyan"));
        List<float[]> landed = new ArrayList<>();
        for (int i = 0; i < s.parts().size(); i++) {
            PieceView.Part q = s.parts().get(i);
            boolean fresh = !before.contains(id(q));
            long at = el - wait - k * STAGGER_MS;
            float u = fresh ? clamp01(at / (float) DROP_MS) : 1;
            // (A drag shows the planner's strips instead.)
            // After a step that showed the preview (a snap's cyan L), all of it stays cyan until the click (2).
            if (fresh && at <= 0 && !drags) ghost[i] = previewed ? 2 : glide >= (k + 1) / (float) fresh0 - 0.02f ? 1 : 0;
            if (fresh) k++;
            land[i] = u;
            if (fresh && at <= 0) continue;
            parts.add(q);
            float stepUp = st.ticks.isEmpty() ? 0 : Ponder.lift(st, true, t) + (i == pieceIdx ? Ponder.lift(st, false, t) : 0);
            lifts.add((fresh ? 5 * (1 - easeOutBack(u)) : 0f) + stepUp);
            grows.add(fresh ? 0.85f + 0.15f * easeOut(u) : 1f);
            if (fresh && u >= 1 && at - DROP_MS < 350) landed.add(new float[]{i, (at - DROP_MS) / 350f});
        }
        // The pieces going sink out (in a click step at the click: an end cap stays until its corner drops).
        if (prev != null && gone < 450)
            for (PieceView.Part q : leaving) {
                parts.add(q);
                lifts.add(gone <= 0 ? 0f : -6 * easeOut(gone / 450f));
                grows.add(1f);
            }
        if (k > 0 && !ui.sounded && el > wait + DROP_MS * 0.8f) {
            ui.sounded = true;
            ui.minecraft().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.STONE_PLACE, 1.0f, 0.25f));
        }
        // The camera eases to this step's subject (the new pieces, else all of them); the player's drag / zoom wins.
        float[] target = ui.userView ? ui.bounds : focus(s, before);
        if (ui.cam == null) ui.cam = target.clone();
        float ease = 1 - (float) Math.exp(-dt / 280f);
        for (int i = 0; i < 6; i++) ui.cam[i] += (target[i] - ui.cam[i]) * ease;
        float[] lf = new float[lifts.size()], gr = new float[grows.size()];
        for (int i = 0; i < lf.length; i++) {
            lf[i] = lifts.get(i);
            gr[i] = grows.get(i);
        }
        float pulse = 0.7f + 0.3f * (float) Math.sin(System.currentTimeMillis() / 260.0);
        List<int[]> strips = prev != null && cur != null && cur.down() && drags ? strips(prev, st, cur) : List.of();
        Matrix4f m = PieceView.renderScene(g, parts, ui.cam, (pose, buf) -> boxes(pose, buf, s, st, pb, land, ghost, glide, el, wait, pulse, strips), lf, gr, sx + 1, sy + 1, sw - 2, sh - 2);
        // Overlays in front of the scene (it was drawn deep in z).
        g.pose().pushPose();
        g.pose().translate(0, 0, 900);
        g.enableScissor(sx, sy, sx + sw, sy + sh);
        for (float[] l : landed) poof(g, m, s.parts().get((int) l[0]), l[1]);
        // Until the click (a drag's release) the nodes stay where the last step left them.
        ui.ponderOverlays.overlays(g, m, s, held && prev != null ? prev.lines() : s.lines(), st, el, t, sx, sy, sw, sh);
        ui.ponderOverlays.keys(g, st, el, sx, sy);
        ui.ponderOverlays.hover(g, m, s, mx, my, sx, sy, sw, sh);
        g.disableScissor();
        g.pose().popPose();
    }

    /**
     * An edit drag as the planner previews it: every segment of the plan before the drag as {x0, z0, x1, z1}, what the
     * press holds moved by the cursor's whole cells since. The press holds the end (node) under it, else the segment
     * whose middle handle it is (both its ends, and so the joints on them).
     */
    List<int[]> strips(Scene prev, Ponder.Step st, Ponder.Pos cur) {
        Ponder.Wp pw = st.path.stream().filter(w -> w.kind() == 'p').findFirst().orElseThrow();
        double[] pc = ui.at(ui.step, pw.x(), pw.z());
        int px = (int) pc[0], pz = (int) pc[1], dx = (int) Math.round(cur.x() - pc[0]), dz = (int) Math.round(cur.z() - pc[1]);
        List<int[]> held = new ArrayList<>();
        for (Plan.Line l : prev.lines()) for (int[] e : l.ends()) if (e[0] == px && e[1] == pz) held.add(e);
        if (held.isEmpty())
            for (Plan.Line l : prev.lines()) if ((l.x0() + l.x1()) / 2 == px && (l.z0() + l.z1()) / 2 == pz) held.addAll(List.of(l.ends()));
        List<int[]> out = new ArrayList<>();
        for (Plan.Line l : prev.lines()) {
            int[] r = {l.x0(), l.z0(), l.x1(), l.z1()};
            for (int[] e : held) {
                if (e[0] == l.x0() && e[1] == l.z0()) {
                    r[0] = l.x0() + dx;
                    r[1] = l.z0() + dz;
                }
                if (e[0] == l.x1() && e[1] == l.z1()) {
                    r[2] = l.x1() + dx;
                    r[3] = l.z1() + dz;
                }
            }
            out.add(r);
        }
        return out;
    }

    /** @return the box the camera frames for a step: its new pieces (or all of them) with some plate around */
    float[] focus(Scene s, Set<String> before) {
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        boolean any = false;
        // Huts and the way between them: the whole stage.
        if (s.parts().stream().anyMatch(PonderStage::hut)) return ui.bounds.clone();
        for (boolean fresh : new boolean[]{true, false}) {
            for (float[] bx : s.boxes()) {
                int pi = (int) bx[7];
                // A preview's outlines (pi -2) are new in their step too.
                if (fresh && pi != -2 && (pi < 0 || before.contains(id(s.parts().get(pi))))) continue;
                any = true;
                for (int i = 0; i < 3; i++) b[i] = Math.min(b[i], bx[i]);
                for (int i = 3; i < 6; i++) b[i] = Math.max(b[i], bx[i]);
            }
            // Mostly new pieces: frame them with the rest a little in view; none new: everything.
            if (any) break;
        }
        if (!any) return ui.bounds.clone();
        float m = 4;
        return new float[]{b[0] - m, b[1] - 1, b[2] - m, b[3] + m, b[4] + 1, b[5] + m};
    }

    /**
     * Bakes (once) the step's plate: grass on top of dirt and stone, a few blocks deep under the topic's frame, open
     * only where the standing pieces have blocks, from each column's lowest one up (no pit beside a piece).
     *
     * @param standing the step's pieces that stand now (a click step's new ones only after the click)
     * @return {x, y, z} of its corner
     */
    int[] plate(Scene s, List<PieceView.Part> standing, String key) {
        int x0 = (int) Math.floor(ui.bounds[0]), z0 = (int) Math.floor(ui.bounds[2]), x1 = (int) Math.ceil(ui.bounds[3]), z1 = (int) Math.ceil(ui.bounds[5]);
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int x = x0; x < x1; x++)
            for (int z = z0; z < z1; z++) {
                lo = Math.min(lo, Ponder.ground(s.ground(), x, z));
                hi = Math.max(hi, Ponder.ground(s.ground(), x, z));
            }
        int y0 = lo - 4, sy = hi - y0;
        // Per column: the lowest block a piece really has there (air and substitution leave the ground as it is).
        Map<Long, Integer> under = new HashMap<>();
        for (PieceView.Part q : standing)
            for (int x = 0; x < q.bp().getSizeX(); x++)
                for (int z = 0; z < q.bp().getSizeZ(); z++)
                    for (int y = 0; y < q.bp().getSizeY(); y++) {
                        BlockState st = q.bp().getBlockState(new net.minecraft.core.BlockPos(x, y, z));
                        if (st.isAir() || st.getBlock() == com.ldtteam.structurize.blocks.ModBlocks.blockSubstitution.get()) continue;
                        under.merge(Plan.cell(q.x() + x, q.z() + z), q.y() + y, Math::min);
                        break;
                    }
        BlockState grass = Blocks.GRASS_BLOCK.defaultBlockState(), dirt = Blocks.DIRT.defaultBlockState(), stone = Blocks.STONE.defaultBlockState();
        PieceView.bakeBlocks(key, x1 - x0, sy, z1 - z0, (lx, ly, lz) -> {
            int wx = x0 + lx, wy = y0 + ly, wz = z0 + lz, top = Ponder.ground(s.ground(), wx, wz) - 1;
            Integer piece = under.get(Plan.cell(wx, wz));
            if (wy > top || piece != null && wy >= piece) return null;
            return wy == top ? grass : wy >= top - 2 ? dirt : stone;
        });
        return new int[]{x0, y0, z0, x1, y0 + sy, z1};
    }

    /**
     * The plate's soft shadow, then the boxes that teach something: gap and air (amber), red, cyan, white, grey (fading in
     * as their piece lands, or from the step's click: a selection; pulsing); an edit drag's strips.
     */
    void boxes(PoseStack pose, net.minecraft.client.renderer.MultiBufferSource buf, Scene s, Ponder.Step st, int[] pb, float[] land, float[] ghost, float glide,
                       long el, long wait, float pulse, List<int[]> strips) {
        VertexConsumer q = buf.getBuffer(RenderType.gui());
        Matrix4f m = pose.last().pose();
        for (int r = 3; r >= 1; r--) {
            float e = r * 0.6f, yy = pb[1] - 0.02f * r;
            int c = 0x30000000;
            // Both windings: the quad shows from above and below.
            q.addVertex(m, pb[0] - e, yy, pb[2] - e).setColor(c);
            q.addVertex(m, pb[0] - e, yy, pb[5] + e).setColor(c);
            q.addVertex(m, pb[3] + e, yy, pb[5] + e).setColor(c);
            q.addVertex(m, pb[3] + e, yy, pb[2] - e).setColor(c);
            q.addVertex(m, pb[3] + e, yy, pb[2] - e).setColor(c);
            q.addVertex(m, pb[3] + e, yy, pb[5] + e).setColor(c);
            q.addVertex(m, pb[0] - e, yy, pb[5] + e).setColor(c);
            q.addVertex(m, pb[0] - e, yy, pb[2] - e).setColor(c);
        }
        VertexConsumer l = buf.getBuffer(RenderType.lines());
        // End markers as the line tool draws them: the live end green, an open end faint cyan, the connect target cyan;
        // a selected joint as edit mode draws it (white, tall).
        for (String[] mk : st.marks) {
            double[] c = ui.at(ui.step, mk[0], mk[1]);
            int x = (int) c[0], z = (int) c[1], y = Ponder.ground(s.ground(), x, z);
            boolean sel = mk[2].equals("sel");
            float a = clamp01((sel ? el - wait : el) / 300f) * (mk[2].equals("open") ? 0.5f : 1f);
            float[] rgb = mk[2].equals("end") ? new float[]{0.3f, 1f, 0.3f} : sel ? new float[]{1f, 1f, 1f} : new float[]{0.3f, 0.9f, 1f};
            double e = mk[2].equals("target") ? 0.1 + 0.06 * pulse : sel ? -0.2 : 0.1;
            LevelRenderer.renderLineBox(pose, l, x + e, y, z + e, x + 1 - e, y + (sel ? 2.5 : 1.2), z + 1 - e, rgb[0], rgb[1], rgb[2], a);
        }
        // An edit drag: the plan as it would be, a flat cyan strip along each segment (LineRender's drag preview).
        for (int[] r : strips) {
            int y = Ponder.ground(s.ground(), r[0], r[1]) + 1;
            LevelRenderer.renderLineBox(pose, l, Math.min(r[0], r[2]), y, Math.min(r[1], r[3]), Math.max(r[0], r[2]) + 1, y + 0.3, Math.max(r[1], r[3]) + 1, 0.3f, 0.9f, 1f, 1f);
        }
        for (float[] b : s.boxes()) {
            int c = (int) b[6], pi = (int) b[7];
            if (pi == -2) {
                // A ghost segment's piece: once the cursor has drawn that far.
                if (glide >= b[8] - 0.02f)
                    LevelRenderer.renderLineBox(pose, l, b[0] + 0.05, b[1] + 0.02, b[2] + 0.05, b[3] - 0.05, b[4] - 0.02, b[5] - 0.05,
                            (c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f, pulse);
                continue;
            }
            if (pi >= 0 && pi < ghost.length && ghost[pi] > 0) {
                int gc = ghost[pi] == 2 ? colour("cyan") : c;
                LevelRenderer.renderLineBox(pose, l, b[0] + 0.05, b[1] + 0.02, b[2] + 0.05, b[3] - 0.05, b[4] - 0.02, b[5] - 0.05,
                        (gc >> 16 & 255) / 255f, (gc >> 8 & 255) / 255f, (gc & 255) / 255f, pulse);
                continue;
            }
            if (pi >= 0 && pi < land.length && land[pi] <= 0) continue;
            float a = clamp01((el - wait - 250) / 300f);
            if (pi >= 0 && pi < land.length) a = Math.min(a, clamp01((land[pi] - 0.6f) / 0.4f));
            // Only outlines that teach something: plain green pieces (and the plate) have none.
            if (c == 0xFF4DFF4D) continue;
            a *= pulse;
            if (a <= 0.02f) continue;
            LevelRenderer.renderLineBox(pose, l, b[0] + 0.05, b[1] + 0.02, b[2] + 0.05, b[3] - 0.05, b[4] - 0.02, b[5] - 0.05,
                    (c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f, (c >>> 24) / 255f * a);
        }
    }

    /** A little dust where a piece landed: specks flying out and fading. */
    void poof(GuiGraphics g, Matrix4f m, PieceView.Part q, float u) {
        float[] c = project(m, q.x() + q.bp().getSizeX() / 2f, q.y() + 1, q.z() + q.bp().getSizeZ() / 2f);
        for (int i = 0; i < 8; i++) {
            double ang = i * Math.PI / 4 + 0.3;
            float r = 4 + 14 * easeOut(u);
            int px = Math.round(c[0] + (float) Math.cos(ang) * r), py = Math.round(c[1] + (float) Math.sin(ang) * r * 0.5f - 4 * u);
            g.fill(px, py, px + 2, py + 2, alpha(i % 2 == 0 ? 0xFFD8D0C0 : 0xFFA89880, 1 - u));
        }
    }
}
