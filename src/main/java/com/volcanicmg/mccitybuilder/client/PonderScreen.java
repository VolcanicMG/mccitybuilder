package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.Ponder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.BlockState;
import org.lwjgl.glfw.GLFW;
import static com.volcanicmg.mccitybuilder.client.PonderDraw.*;
import static com.volcanicmg.mccitybuilder.client.PonderOverlays.*;
import static com.volcanicmg.mccitybuilder.client.PonderStage.*;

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
     * One laid-out step: its pieces as scene parts (huts too); boxes {x0, y0, z0, x1, y1, z1, colour, part index or -1}
     * (outlines, gaps, air); the segments; the ground kind; its tool's longest straight; the spec ends fitting moved
     * (cell -> {x, z}).
     */
    record Scene(List<PieceView.Part> parts, List<float[]> boxes, List<Plan.Line> lines, String ground, boolean ok, int longest, Map<Long, int[]> moved) {
        static Scene loading(String ground) {
            return new Scene(List.of(), List.of(), List.of(), ground, false, 1, Map.of());
        }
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

    final PonderStage ponderStage = new PonderStage(this);

    PonderScreen() {
        super(Component.translatable("mccitybuilder.help.title"));
        String p = PlannerScreen.pack();
        // The player's style when it has both road and wall pieces (pages mix them), else Colonial.
        pack = has(p, "wall") && has(p, "road") ? p : "Colonial";
        topic = Math.min(lastTopic, Ponder.TOPICS.size() - 1);
        PieceView.yaw = 35;
        PieceView.pitch = 32;
        PieceView.zoom = ZOOM;
    }

    private static boolean has(String pack, String tool) {
        List<String> k = PieceCatalog.familyKeys(pack, tool);
        return k != null && !k.isEmpty();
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
    protected void init() {
        UiScale.apply(this);
    }

    @Override
    public void removed() {
        UiScale.restore();
        PieceView.yaw = cardView[0];
        PieceView.pitch = cardView[1];
        PieceView.zoom = cardView[2];
        // The plates and scene pieces are baked once per visit; the scenes' layouts left PieceCatalog's per-layout
        // state behind, so the plan is laid out again.
        PieceView.clear();
        PlanLines.relayout();
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        g.fill(0, 0, width, height, 0xB0101010);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        Planner.guard(() -> ponderStage.draw(g, mx, my));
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
        if (keys == null || keys.isEmpty()) return null;
        String pick = cur != null && keys.contains(cur) ? cur : keys.get(0);
        // A page that types a tower takes a wall family with tower pieces (the stone wall), so the tower shows.
        if (tool.equals("wall") && topic().steps().stream().anyMatch(s -> s.joints.containsValue(Plan.J_TOWER)) && !towers(pick))
            for (String k : keys) if (towers(k)) return k;
        return pick;
    }

    private boolean towers(String key) {
        PieceSets.Family f = PieceCatalog.familyOf(pack, key);
        return f != null && !PieceCatalogSetup.groups(pack, f, PieceSets.Role.TOWER).isEmpty();
    }

    /** @return the tool a step's pieces come from: its own, else its topic's */
    String tool(Ponder.Step st) {
        return st.tool != null ? st.tool : topic().tool();
    }

    /** @return the topic's scenes, laid out (null while pieces load) */
    List<Scene> scenes() {
        if (scenes != null) return scenes;
        // Each tool's straight lengths (the topic's and any a step names).
        Map<String, int[]> lensOf = new HashMap<>();
        List<String> tools = new ArrayList<>(List.of(topic().tool()));
        for (Ponder.Step st : topic().steps()) tools.add(tool(st));
        for (String tool : tools) {
            if (lensOf.containsKey(tool)) continue;
            String fam = family(tool);
            if (fam == null) return null;
            int[] lens = PieceCatalogPick.runLengths(new Plan.Line(tool, 0, 0, 30, 0, pack, fam, LineView.level, LineView.variant, false, false));
            if (lens.length == 0) return null;
            lensOf.put(tool, lens);
        }
        if (!fitLoop(topic().tool(), family(topic().tool()), longest(lensOf.get(topic().tool())))) return null;
        List<Scene> out = new ArrayList<>();
        for (Ponder.Step st : topic().steps()) {
            String tool = tool(st);
            Scene sc = ponderStage.scene(st, tool, family(tool), lensOf.get(tool), longest(lensOf.get(tool)));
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

    static int longest(int[] lens) {
        int lg = 1;
        for (int l : lens) lg = Math.max(lg, l);
        return lg;
    }

    /**
     * @return a cell of step k's scene: a segment end that fitting moved is where it went (in that step's layout, else the
     * step before's: a drag presses where the last step left an end)
     */
    double[] at(int k, String x, String z) {
        Scene s = scenes.get(k);
        int cx = Ponder.coord(x, s.longest(), loopW, loopH), cz = Ponder.coord(z, s.longest(), loopW, loopH);
        for (int j = k; j >= Math.max(0, k - 1); j--) {
            int[] m = scenes.get(j).moved().get(Plan.cell(cx, cz));
            if (m != null) return new double[]{m[0], m[1]};
        }
        return new double[]{cx, cz};
    }

    /** @return where the cursor is at fraction t of the current step (null: none) */
    Ponder.Pos cursor(float t) {
        return Ponder.cursorAt(topic(), step, t, (k, w) -> at(k, w.x(), w.z()));
    }

    // The route page's hut: MineColonies' residence, else its builder's hut, from the style.
    static final String[] HUTS = {"blockhutcitizen", "blockhutbuilder"};
    boolean hutless;
    // When the route page first waited on its huts; a hut that never loads (broken blueprint) gives up after a while.
    long hutWait;

    /** @return the route page's hut (the style's, else any enabled pack's), null while it loads or when none has one of {@link #HUTS} ({@link #hutless}) */
    Blueprints.Hut hut() {
        List<String> packs = new ArrayList<>(List.of(pack));
        for (String p : Blueprints.packs()) if (!p.equals(pack)) packs.add(p);
        for (String p : packs)
            for (String id : HUTS) {
                var b = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("minecolonies", id));
                List<Blueprints.Hut> alts = Blueprints.alts(p, b);
                if (alts == null) return null;
                if (!alts.isEmpty()) return Blueprints.get(p, b);
            }
        hutless = true;
        return null;
    }

    /** @return false while the huts may still load; after 10 s without them the page goes on without huts */
    boolean hutsLoading() {
        long now = System.currentTimeMillis();
        if (hutWait == 0) hutWait = now;
        if (now - hutWait < 10_000) return false;
        hutless = true;
        return true;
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
        PieceCatalogPlace.groundOverride = (x, z) -> 0;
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
            PieceCatalogPlace.groundOverride = null;
        }
        return true;
    }

    List<Plan.Line> loopLines(String tool, String fam, int w, int h) {
        List<Ponder.Seg> segs = new ArrayList<>(List.of(new Ponder.Seg(w, 0, 0, 0, false, false, Plan.FOLLOW, 0, false), new Ponder.Seg(0, 0, 0, h, false, false, Plan.FOLLOW, 0, false),
                new Ponder.Seg(0, h, w, h, false, false, Plan.FOLLOW, 0, false), new Ponder.Seg(w, h, w, 0, false, false, Plan.FOLLOW, 0, false)));
        return lines(segs, tool, fam, "flat");
    }

    List<Plan.Line> lines(List<Ponder.Seg> segs, String tool, String fam, String ground) {
        // A flat chain's level: the highest plate under its segments.
        int base = Plan.NO_BASE;
        for (Ponder.Seg s : segs)
            if (s.height() == Plan.CHAIN)
                for (int[] c : cellsOf(s)) base = Math.max(base == Plan.NO_BASE ? Integer.MIN_VALUE : base, Ponder.ground(ground, c[0], c[1]));
        List<Plan.Line> out = new ArrayList<>();
        for (Ponder.Seg s : segs)
            out.add(new Plan.Line(tool, s.x0(), s.z0(), s.x1(), s.z1(), pack, fam, LineView.level, LineView.variant, false, s.gate(), s.flip(), s.height(), s.dy(),
                    s.height() == Plan.CHAIN ? base : Plan.NO_BASE, false, s.fill()));
        return out;
    }

    // ---- easing ----

    // ---- drawing ----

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
