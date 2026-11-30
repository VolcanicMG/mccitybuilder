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
import static com.volcanicmg.mccitybuilder.client.PonderOverlays.*;

/**
 * "How roads and walls work", Create-Ponder style: topic cards, a stage with the player's own pieces on a block plate
 * (each step's little plan laid out by the planner itself, {@link Ponder}) that animate in, outlines in the planner's
 * colours, a gliding cursor, key caps and callouts, a captioned step and a segmented timeline. It plays by itself
 * (Space pauses, arrows step, up / down change topic); drag turns, scroll zooms, a double-click gives the camera back.
 * Esc / Close goes back to the planner.
 */
final class PonderScreen extends Screen {
    record Hit(int x, int y, int w, int h, Runnable run, Component tip) {
        Hit(int x, int y, int w, int h, Runnable run) {
            this(x, y, w, h, run, null);
        }
    }

    /**
     * One laid-out step: its pieces as scene parts; boxes {x0, y0, z0, x1, y1, z1, colour, part index or -1} (outlines,
     * gaps, air); the segments; the ground kind.
     */
    record Scene(List<PieceView.Part> parts, List<float[]> boxes, List<Plan.Line> lines, String ground, boolean ok) {
    }

    // The topic last looked at, for the next time the help opens.
    static int lastTopic;
    static final float ZOOM = 1.0f;
    static final int DROP_MS = 450, STAGGER_MS = 70;

    final List<Hit> hits = new ArrayList<>();
    // Cut-off texts' boxes this frame: hovering one shows the whole text (they never take a click).
    final List<Hit> tips = new ArrayList<>();
    final String pack;
    int topic, step;
    long stepStart = System.currentTimeMillis(), lastFrame;
    boolean paused, sounded;
    /** Dev bridge: a step's time fraction to hold (-1: play). */
    float freeze = -1;
    List<Scene> scenes;
    float[] bounds, cam;
    int[] view;
    double dragX, dragY;
    boolean viewDrag, userView;
    long lastClick;
    final float[] cardView = {PieceView.yaw, PieceView.pitch, PieceView.zoom};

    /** @return the screen's font (the helper classes use it) */
    net.minecraft.client.gui.Font font() {
        return font;
    }

    /** @return the client (the helper classes use it) */
    net.minecraft.client.Minecraft minecraft() {
        return minecraft;
    }

    final PonderOverlays ponderOverlays = new PonderOverlays(this);

    PonderScreen() {
        super(Component.translatable("mccitybuilder.help.title"));
        String p = PlannerScreen.pack();
        // The player's style when it has road / wall pieces, else Colonial.
        pack = PieceCatalog.familyKeys(p, "wall") != null && !PieceCatalog.familyKeys(p, "wall").isEmpty() ? p : "Colonial";
        topic = Math.min(lastTopic, Ponder.TOPICS.size() - 1);
        PieceView.yaw = 35;
        PieceView.pitch = 32;
        PieceView.zoom = ZOOM;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        minecraft.setScreen(Planner.active() ? new PlannerScreen() : null);
    }

    @Override
    public void removed() {
        PieceView.yaw = cardView[0];
        PieceView.pitch = cardView[1];
        PieceView.zoom = cardView[2];
        // The plates and scene pieces are baked once per visit; the scenes' layouts left PieceCatalog's per-layout
        // state behind, so the plan is laid out again.
        PieceView.clear();
        PlanView.relayout();
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        g.fill(0, 0, width, height, 0xB0101010);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        Planner.guard(() -> draw(g, mx, my));
    }

    /** Dev bridge: shows a topic / step, held at fraction {@code t} of the step (negative: playing). */
    void show(int t, int s, float at) {
        go(Math.max(0, Math.min(Ponder.TOPICS.size() - 1, t)), s);
        freeze = at;
    }

    /** Dev bridge: the current step's layout, one piece per line ("path @ x,y,z level low") and its outline boxes. */
    String dump() {
        List<Scene> sc = scenes();
        if (sc == null) return "loading";
        Scene s = sc.get(step);
        StringBuilder b = new StringBuilder("topic=" + topic().id() + " step=" + (step + 1) + " ground=" + s.ground() + "\n");
        for (PieceView.Part q : s.parts()) b.append("part ").append(q.key().split("\\|")[2]).append(" @ ").append(q.x()).append(',').append(q.y()).append(',').append(q.z()).append('\n');
        if (!s.parts().isEmpty()) {
            PieceView.Part q = s.parts().get(0);
            for (int y = 0; y < q.bp().getSizeY(); y++) {
                int n = 0;
                String sample = "";
                for (int z = 0; z < q.bp().getSizeZ(); z++)
                    for (int x = 0; x < q.bp().getSizeX(); x++) {
                        BlockState st = q.bp().getBlockState(new net.minecraft.core.BlockPos(x, y, z));
                        if (st.isAir() || st.getBlock() == com.ldtteam.structurize.blocks.ModBlocks.blockSubstitution.get()) continue;
                        n++;
                        sample = st.getBlock().getDescriptionId();
                    }
                b.append("row world y=").append(q.y() + y).append(" blocks=").append(n).append(' ').append(sample).append('\n');
            }
        }
        for (float[] bx : s.boxes()) b.append("box ").append(java.util.Arrays.toString(bx)).append('\n');
        return b.toString();
    }

    /** Text that must fit a width: cut with an ellipsis, the whole text as the tooltip over its box (which is {@code h} high at (x, y)). */
    String fit(String text, int x, int y, int w, int h) {
        if (font.width(text) <= w) return text;
        tips.add(new Hit(x, y, w, h, null, Component.literal(text)));
        return font.plainSubstrByWidth(text, Math.max(0, w - font.width("…"))) + "…";
    }

    Ponder.Topic topic() {
        return Ponder.TOPICS.get(topic);
    }

    void go(int t, int s) {
        if (t != topic) {
            scenes = null;
            cam = null;
            topic = lastTopic = t;
        }
        step = Math.max(0, Math.min(topic().steps().size() - 1, s));
        stepStart = System.currentTimeMillis();
        sounded = false;
    }

    // ---- the scenes: each step's plan laid out with the player's pieces ----

    String family(String tool) {
        List<String> keys = PieceCatalog.familyKeys(pack, tool);
        String cur = tool.equals("wall") ? LineView.wallFamily : LineView.roadFamily;
        return keys == null || keys.isEmpty() ? null : cur != null && keys.contains(cur) ? cur : keys.get(0);
    }

    /** @return the topic's scenes, laid out (null while pieces load) */
    List<Scene> scenes() {
        if (scenes != null) return scenes;
        String tool = topic().tool() != null ? topic().tool() : LineView.tool != null ? LineView.tool : "wall";
        String fam = family(tool);
        if (fam == null) return null;
        Plan.Line probe = new Plan.Line(tool, 0, 0, 30, 0, pack, fam, LineView.level, LineView.variant, false, false);
        int[] lens = PieceCatalog.runLengths(probe);
        if (lens.length == 0) return null;
        int longest = 0;
        for (int l : lens) longest = Math.max(longest, l);
        if (!fitLoop(tool, fam, longest)) return null;
        List<Scene> out = new ArrayList<>();
        for (Ponder.Step st : topic().steps()) {
            Scene sc = scene(st, tool, fam, lens, longest);
            if (!sc.ok()) return null;
            out.add(sc);
        }
        // One frame for the whole topic, with a margin of plate.
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (Scene sc : out)
            for (float[] bx : sc.boxes()) {
                for (int k = 0; k < 3; k++) b[k] = Math.min(b[k], bx[k]);
                for (int k = 3; k < 6; k++) b[k] = Math.max(b[k], bx[k]);
            }
        if (b[0] == Float.MAX_VALUE) b = new float[]{-4, 0, -4, 4, 4, 4};
        bounds = new float[]{b[0] - 3, b[1], b[2] - 3, b[3] + 3, b[4], b[5] + 3};
        scenes = out;
        return out;
    }

    // The connect topic's loop (W x H cells) for the current topic's family.
    int loopW, loopH;

    /**
     * Sizes the connect topic's loop: the smallest W, then H, for which the closed loop leaves no cell uncovered, so the
     * topic shows no gap (gaps have their own topic).
     *
     * @return false while pieces load
     */
    boolean fitLoop(String tool, String fam, int longest) {
        loopW = 2 * longest;
        loopH = longest + 2;
        boolean uses = false;
        for (Ponder.Step st : topic().steps()) for (String l : st.lines) uses |= l.contains("W") || l.contains("H");
        if (!uses) return true;
        PieceCatalog.groundOverride = (x, z) -> 0;
        try {
            // The closed loop's sides: W first, then H (the open chain's end caps are closed by Fill gaps).
            for (int w = 2 * longest; w <= 4 * longest; w++) {
                PieceCatalog.Layout closed = PieceCatalog.layout(loopLines(tool, fam, w, loopH), new HashMap<>());
                if (!closed.complete()) return false;
                if (closed.shortened().get(0) == 0 && closed.shortened().get(2) == 0) {
                    loopW = w;
                    break;
                }
            }
            for (int h = longest + 2; h <= 3 * longest + 2; h++) {
                PieceCatalog.Layout closed = PieceCatalog.layout(loopLines(tool, fam, loopW, h), new HashMap<>());
                if (!closed.complete()) return false;
                if (closed.shortened().get(1) == 0 && closed.shortened().get(3) == 0) {
                    loopH = h;
                    break;
                }
            }
        } finally {
            PieceCatalog.groundOverride = null;
        }
        return true;
    }

    List<Plan.Line> loopLines(String tool, String fam, int w, int h) {
        List<Ponder.Seg> segs = new ArrayList<>(List.of(new Ponder.Seg(w, 0, 0, 0, false, false, Plan.FOLLOW, 0, false), new Ponder.Seg(0, 0, 0, h, false, false, Plan.FOLLOW, 0, false),
                new Ponder.Seg(0, h, w, h, false, false, Plan.FOLLOW, 0, false), new Ponder.Seg(w, h, w, 0, false, false, Plan.FOLLOW, 0, false)));
        return lines(segs, tool, fam, "flat");
    }

    Scene scene(Ponder.Step st, String tool, String fam, int[] lens, int longest) {
        List<Ponder.Seg> segs = new ArrayList<>();
        for (String spec : st.lines) segs.add(Ponder.seg(spec, longest, loopW, loopH));
        Map<Long, Integer> types = new HashMap<>();
        for (var en : st.joints.entrySet()) {
            String[] c = en.getKey().split(" ");
            types.put(Plan.cell(Ponder.coord(c[0], longest, loopW, loopH), Ponder.coord(c[1], longest, loopW, loopH)), en.getValue());
        }
        String ground = st.ground;
        PieceCatalog.groundOverride = (x, z) -> Ponder.ground(ground, x, z);
        try {
            // "gap": the far end moves out a cell at a time until some cells stay uncovered (laid out without Fill gaps).
            for (int i = 0; i < segs.size(); i++) {
                Ponder.Seg s = segs.get(i);
                for (int k = 0; s.gap() && k < 2 * longest; k++) {
                    List<Ponder.Seg> plain = new ArrayList<>(segs);
                    plain.set(i, new Ponder.Seg(s.x0(), s.z0(), s.x1(), s.z1(), s.fit(), false, s.height(), s.dy(), true, s.ghost(), s.flip()));
                    if (PieceCatalog.layout(lines(plain, tool, fam, ground), types).shortened().get(i) >= 1) break;
                    int dx = Integer.signum(s.x1() - s.x0()), dz = Integer.signum(s.z1() - s.z0());
                    for (int q = 0; q < segs.size(); q++) segs.set(q, moveEnd(segs.get(q), s.x1(), s.z1(), dx, dz));
                    s = segs.get(i);
                }
            }
            List<Plan.Line> lines = lines(segs, tool, fam, ground);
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
                lines = lines(segs, tool, fam, ground);
                lay = PieceCatalog.layout(lines, types);
            }
            List<PieceView.Part> parts = new ArrayList<>();
            List<float[]> boxes = new ArrayList<>();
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
                        var bp = PieceCatalog.rotated(pack, p.path(), p.turns());
                        if (bp == null) return new Scene(List.of(), List.of(), List.of(), ground, false);
                        int[] b = p.box(), sb = solid("ponder|" + pack + "|" + p.path() + "|" + com.volcanicmg.mccitybuilder.planner.PieceLayout.normOrient(p.turns()), bp);
                        boxes.add(new float[]{b[0] + sb[0], Math.max(p.y0() + sb[1], p.level()), b[1] + sb[2], b[0] + sb[3] + 1, p.y0() + sb[4] + 1, b[1] + sb[5] + 1, col, -2,
                                ++gk / (float) ghosts});
                    }
                    continue;
                }
                for (PieceCatalog.Placed p : lay.lines().get(i)) {
                    var bp = PieceCatalog.rotated(pack, p.path(), p.turns());
                    if (bp == null) return new Scene(List.of(), List.of(), List.of(), ground, false);
                    parts.add(new PieceView.Part("ponder|" + pack + "|" + p.path() + "|" + com.volcanicmg.mccitybuilder.planner.PieceLayout.normOrient(p.turns()), bp, p.box()[0], p.y0(), p.box()[1]));
                    int[] b = p.box();
                    // The outline round the blocks the piece really has, from the ground up (its buried rows are under the plate).
                    int[] sb = solid(parts.get(parts.size() - 1).key(), bp);
                    boxes.add(new float[]{b[0] + sb[0], Math.max(p.y0() + sb[1], p.level()), b[1] + sb[2], b[0] + sb[3] + 1, p.y0() + sb[4] + 1, b[1] + sb[5] + 1, col, parts.size() - 1});
                    // Air under a raised piece: amber from the lowest ground up to where it stands.
                    if (p.level() - p.low() >= 2) boxes.add(new float[]{b[0] + 0.1f, p.low(), b[1] + 0.1f, b[2] + 0.9f, p.level(), b[3] + 0.9f, 0xFFFFB31A, parts.size() - 1});
                }
                int[] gp = lay.gaps().get(i);
                // A step with a preview (ghosts) shows the live layout: its gaps aren't what it teaches.
                if (gp != null && !lay.lines().get(i).isEmpty() && ghosts == 0) {
                    int gy = lay.lines().get(i).get(0).level();
                    boxes.add(new float[]{gp[0], gy, gp[1], gp[2] + 1, gy + 1.5f, gp[3] + 1, 0xFFFFB31A, -1});
                }
            }
            return new Scene(parts, boxes, lines, ground, lay.complete());
        } finally {
            PieceCatalog.groundOverride = null;
        }
    }

    List<Plan.Line> lines(List<Ponder.Seg> segs, String tool, String fam, String ground) {
        // A flat chain's level: the highest plate under its segments.
        int base = Plan.NO_BASE;
        for (Ponder.Seg s : segs)
            if (s.height() == Plan.CHAIN)
                for (int[] c : cellsOf(s)) base = Math.max(base == Plan.NO_BASE ? Integer.MIN_VALUE : base, Ponder.ground(ground, c[0], c[1]));
        List<Plan.Line> out = new ArrayList<>();
        for (Ponder.Seg s : segs)
            out.add(new Plan.Line(tool, s.x0(), s.z0(), s.x1(), s.z1(), pack, fam, LineView.level, LineView.variant, false, false, s.flip(), s.height(), s.dy(),
                    s.height() == Plan.CHAIN ? base : Plan.NO_BASE, false, s.fill()));
        return out;
    }

    // ---- easing ----

    // ---- drawing ----

    void draw(GuiGraphics g, int mx, int my) {
        hits.clear();
        tips.clear();
        renderBackground(g, mx, my, 0);
        long now = System.currentTimeMillis();
        float dt = lastFrame == 0 ? 0 : Math.min(100, now - lastFrame);
        lastFrame = now;
        int w = Math.min(width - 8, Math.max(420, (int) (width * 0.9f))), h = Math.min(height - 8, Math.max(280, (int) (height * 0.92f)));
        int x = (width - w) / 2, y = (height - h) / 2, p = 6;
        VanillaUi.panel(g, x, y, w, h);
        Ponder.Topic tp = topic();
        int n = tp.steps().size();
        // Title bar: the topic's item, "Help · Topic · step n/N".
        // Its own slot, clear of the text.
        VanillaUi.slot(g, x + p, y + p - 3, 18, 18);
        icon(g, tp.id(), x + p + 1, y + p - 2, 1);
        String head = title.getString() + "  ·  " + Component.translatable("mccitybuilder.ponder." + tp.id() + ".title").getString() + "  ·  "
                + Component.translatable("mccitybuilder.ponder.step", step + 1, n).getString();
        g.drawString(font, fit(head, x + p + 23, y + p, w - 2 * p - 23 - 4, 12), x + p + 23, y + p + 2, VanillaUi.LABEL, false);
        // Topic cards, left: the topic's item in a slot, its title and a one-line summary, never cut.
        int need = 0;
        for (Ponder.Topic tt : Ponder.TOPICS)
            for (String k : new String[]{".title", ".summary"}) need = Math.max(need, font.width(Component.translatable("mccitybuilder.ponder." + tt.id() + k).getString()));
        int cw = Math.min(need + 34, w / 4), cy = y + p + 16, ch = Math.min(36, (h - 22 - p) / Ponder.TOPICS.size() - 2);
        for (int i = 0; i < Ponder.TOPICS.size(); i++) {
            int by = cy + i * (ch + 2), fi = i;
            boolean on = i == topic, over = mx >= x + p && mx < x + p + cw && my >= by && my < by + ch;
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
            g.drawString(font, fit(t, tx, two ? by + ch / 2 - 11 : by + (ch - 10) / 2, room, 10), tx, two ? by + ch / 2 - 10 : by + (ch - 8) / 2, on ? 0xFFFFFFA0 : VanillaUi.INK, on);
            if (two) g.drawString(font, fit(sm, tx, by + ch / 2, room, 10), tx, by + ch / 2 + 1, on ? 0xFFE0E0E0 : 0xFF505050, false);
            hits.add(new Hit(x + p, by, cw, ch, () -> go(fi, 0)));
        }
        // The stage, caption, timeline and controls, right.
        int sx = x + p + cw + 6, sw = x + w - p - sx, sy = y + p + 16, ctrlY = y + h - p - 20, tlY = ctrlY - 12, capH = 34, capY = tlY - 4 - capH;
        int sh = capY - 4 - sy;
        view = new int[]{sx, sy, sw, sh};
        stage(g, sx, sy, sw, sh);
        List<Scene> sc = scenes();
        Ponder.Step st = tp.steps().get(step);
        long el = freeze >= 0 ? (long) (freeze * Ponder.STEP_MS) : paused ? Long.MAX_VALUE / 4 : now - stepStart;
        float t = clamp01(el / (float) Ponder.STEP_MS);
        if (sc == null) g.drawString(font, Component.translatable("mccitybuilder.ponder.loading"), sx + 8, sy + 8, 0xFFE0E0E0, false);
        else scene(g, mx, my, sc, st, el, t, dt, sx, sy, sw, sh);
        ponderOverlays.caption(g, st, el, sx, capY, sw, capH);
        ponderOverlays.timeline(g, mx, my, t, sx, tlY, sw, n);
        ponderOverlays.controls(g, mx, my, sx, ctrlY, sw);
        for (Hit th : tips)
            if (mx >= th.x() && mx < th.x() + th.w() && my >= th.y() && my < th.y() + th.h()) {
                g.pose().pushPose();
                g.pose().translate(0, 0, 1000);
                g.renderTooltip(font, font.split(th.tip(), 220), mx, my);
                g.pose().popPose();
                break;
            }
        // Auto-play: the next step when this one is done; the last one stays.
        if (!paused && freeze < 0 && el > Ponder.STEP_MS + 700 && step < n - 1) go(topic, step + 1);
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
        Scene s = sc.get(step), prev = step > 0 ? sc.get(step - 1) : null;
        Set<String> before = new HashSet<>(), now = new HashSet<>();
        if (prev != null) for (PieceView.Part q : prev.parts()) before.add(id(q));
        for (PieceView.Part q : s.parts()) now.add(id(q));
        // The plate under this step (holes where its pieces stand), baked once; before a click step's click, only
        // under the pieces already standing (no trench where the new ones will drop).
        float clickAt = st.nodes ? -1 : Ponder.clickAt(st);
        long wait = clickAt >= 0 ? (long) (clickAt * Ponder.STEP_MS) : 0;
        boolean held = clickAt >= 0 && el < wait;
        // The pieces going: sunk at the click when some of the step's pieces stay (an end cap stays until its corner drops), at once when the whole scene is replaced.
        List<PieceView.Part> leaving = new ArrayList<>();
        boolean survives = false;
        if (prev != null) {
            for (PieceView.Part q : prev.parts()) if (!now.contains(id(q))) leaving.add(q);
            survives = leaving.size() < prev.parts().size();
        }
        long gone = survives ? el - wait : el;
        // They stand in holes of the plate until they have sunk (else they would be buried in grass, showing as dashes).
        boolean sinking = !leaving.isEmpty() && gone < 450;
        List<PieceView.Part> standing = new ArrayList<>();
        for (PieceView.Part q : s.parts()) if (!held || before.contains(id(q))) standing.add(q);
        if (sinking) standing.addAll(leaving);
        String plateKey = "ponderplate|" + pack + "|" + topic + "|" + step + (held ? "|held" : "") + (sinking ? "|sink" : "");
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
        Ponder.Pos cur = Ponder.cursorAt(topic(), step, t, ponderOverlays.longest(), loopW, loopH);
        float glide = cur == null ? easeInOut(t * 2.2f) : cur.glide();
        // The piece a Ctrl tick steps: the one under the cursor's last waypoint.
        int pieceIdx = -1;
        if (!st.ticks.isEmpty() && !st.path.isEmpty()) {
            var lw = st.path.get(st.path.size() - 1);
            int pcx = Ponder.coord(lw.x(), ponderOverlays.longest(), loopW, loopH), pcz = Ponder.coord(lw.z(), ponderOverlays.longest(), loopW, loopH);
            for (int i = 0; i < s.parts().size(); i++) {
                var q = s.parts().get(i);
                if (pcx >= q.x() && pcx < q.x() + q.bp().getSizeX() && pcz >= q.z() && pcz < q.z() + q.bp().getSizeZ()) pieceIdx = i;
            }
        }
        int k = 0;
        List<float[]> landed = new ArrayList<>();
        for (int i = 0; i < s.parts().size(); i++) {
            PieceView.Part q = s.parts().get(i);
            boolean fresh = !before.contains(id(q));
            long at = el - wait - k * STAGGER_MS;
            float u = fresh ? clamp01(at / (float) DROP_MS) : 1;
            if (fresh && at <= 0) ghost[i] = glide >= (k + 1) / (float) fresh0 - 0.02f ? 1 : 0;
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
        if (k > 0 && !sounded && el > wait + DROP_MS * 0.8f) {
            sounded = true;
            minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.STONE_PLACE, 1.0f, 0.25f));
        }
        // The camera eases to this step's subject (the new pieces, else all of them); the player's drag / zoom wins.
        float[] target = userView ? bounds : focus(s, before);
        if (cam == null) cam = target.clone();
        float ease = 1 - (float) Math.exp(-dt / 280f);
        for (int i = 0; i < 6; i++) cam[i] += (target[i] - cam[i]) * ease;
        float[] lf = new float[lifts.size()], gr = new float[grows.size()];
        for (int i = 0; i < lf.length; i++) {
            lf[i] = lifts.get(i);
            gr[i] = grows.get(i);
        }
        float pulse = 0.7f + 0.3f * (float) Math.sin(System.currentTimeMillis() / 260.0);
        Matrix4f m = PieceView.renderScene(g, parts, cam, (pose, buf) -> boxes(pose, buf, s, st, pb, land, ghost, glide, el, pulse), lf, gr, sx + 1, sy + 1, sw - 2, sh - 2);
        // Overlays in front of the scene (it was drawn deep in z).
        g.pose().pushPose();
        g.pose().translate(0, 0, 900);
        g.enableScissor(sx, sy, sx + sw, sy + sh);
        for (float[] l : landed) poof(g, m, s.parts().get((int) l[0]), l[1]);
        ponderOverlays.overlays(g, m, s, st, el, t, sx, sy, sw, sh);
        ponderOverlays.keys(g, st, el, sx, sy);
        ponderOverlays.hover(g, m, s, mx, my, sx, sy, sw, sh);
        g.disableScissor();
        g.pose().popPose();
    }

    /** @return the box the camera frames for a step: its new pieces (or all of them) with some plate around */
    float[] focus(Scene s, Set<String> before) {
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        boolean any = false;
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
        if (!any) return bounds.clone();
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
        int x0 = (int) Math.floor(bounds[0]), z0 = (int) Math.floor(bounds[2]), x1 = (int) Math.ceil(bounds[3]), z1 = (int) Math.ceil(bounds[5]);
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

    /** The plate's soft shadow, then the boxes that teach something: gap and air (amber), red, cyan, white, grey (fading in as their piece lands, pulsing). */
    void boxes(PoseStack pose, net.minecraft.client.renderer.MultiBufferSource buf, Scene s, Ponder.Step st, int[] pb, float[] land, float[] ghost, float glide,
                       long el, float pulse) {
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
        // End markers as the line tool draws them: the live end green, an open end faint cyan, the connect target cyan.
        int longest = ponderOverlays.longest();
        for (String[] mk : st.marks) {
            int x = Ponder.coord(mk[0], longest, loopW, loopH), z = Ponder.coord(mk[1], longest, loopW, loopH), y = Ponder.ground(s.ground(), x, z);
            float a = clamp01(el / 300f) * (mk[2].equals("open") ? 0.5f : 1f);
            float[] rgb = mk[2].equals("end") ? new float[]{0.3f, 1f, 0.3f} : new float[]{0.3f, 0.9f, 1f};
            double e = mk[2].equals("target") ? 0.1 + 0.06 * pulse : 0.1;
            LevelRenderer.renderLineBox(pose, l, x + e, y, z + e, x + 1 - e, y + 1.2, z + 1 - e, rgb[0], rgb[1], rgb[2], a);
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
                LevelRenderer.renderLineBox(pose, l, b[0] + 0.05, b[1] + 0.02, b[2] + 0.05, b[3] - 0.05, b[4] - 0.02, b[5] - 0.05,
                        (c >> 16 & 255) / 255f, (c >> 8 & 255) / 255f, (c & 255) / 255f, pulse);
                continue;
            }
            if (pi >= 0 && pi < land.length && land[pi] <= 0) continue;
            float a = clamp01((el - 250) / 300f);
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

    // ---- input ----

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0)
            for (Hit h : hits)
                if (mx >= h.x() && mx < h.x() + h.w() && my >= h.y() && my < h.y() + h.h()) {
                    h.run().run();
                    return true;
                }
        if (button == 0 && view != null && mx >= view[0] && mx < view[0] + view[2] && my >= view[1] && my < view[1] + view[3]) {
            long now = System.currentTimeMillis();
            if (now - lastClick < 350) {
                // A double-click gives the camera back to the scenes.
                userView = false;
                PieceView.yaw = 35;
                PieceView.pitch = 32;
                PieceView.zoom = ZOOM;
            }
            lastClick = now;
            viewDrag = PieceView.dragging = true;
            dragX = mx;
            dragY = my;
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (!viewDrag) return super.mouseDragged(mx, my, button, dx, dy);
        if (Math.abs(mx - dragX) + Math.abs(my - dragY) > 0) userView = true;
        PieceView.yaw += (float) (mx - dragX);
        PieceView.pitch = (float) Math.max(5, Math.min(85, PieceView.pitch + (my - dragY)));
        dragX = mx;
        dragY = my;
        return true;
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        viewDrag = PieceView.dragging = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        userView = true;
        PieceView.zoom = (float) Math.max(0.4, Math.min(5, PieceView.zoom * (sy > 0 ? 1.15 : 1 / 1.15)));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        switch (key) {
            case GLFW.GLFW_KEY_SPACE -> ponderOverlays.button(1);
            case GLFW.GLFW_KEY_RIGHT -> go(topic, step + 1);
            case GLFW.GLFW_KEY_LEFT -> go(topic, step - 1);
            case GLFW.GLFW_KEY_DOWN -> go(Math.min(Ponder.TOPICS.size() - 1, topic + 1), 0);
            case GLFW.GLFW_KEY_UP -> go(Math.max(0, topic - 1), 0);
            default -> {
                return super.keyPressed(key, scan, mods);
            }
        }
        return true;
    }
}
