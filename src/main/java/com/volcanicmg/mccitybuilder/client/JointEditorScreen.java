package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.mojang.blaze3d.platform.InputConstants;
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
import static com.volcanicmg.mccitybuilder.client.JointEditorDraw.*;

/**
 * The joint alignment editor: one joint of a style's walls or roads (pack, family, joint role, case) laid out with
 * its meeting runs the way the planner lays them out, in a 3D view and a top-down map. Per run: the sideways shift and
 * the depth it butts on the joint, with the cross-section match and a red mark when the overlap is destructive; the
 * joint piece's turn. Save stores the per-pack override (used before the automatic search); Reset returns a run to
 * auto. Adjustments show in the planned walls at once; Close drops what wasn't saved. A case list (with the joint
 * check's verdicts) steps through the family's joints; Auto-align drops the saved settings and reruns the search,
 * Try next best steps through the search's ranked candidates, the arrow keys nudge the run (left / right sideways, up /
 * down depth), PgUp / PgDn move its end piece up / down, R turns the joint piece, every piece can be dragged with the
 * mouse in the 3D view ({@link JointEditorMouse}), Copy to mirrored case carries an L
 * corner's settings to the other hand. An overlap that breaks blocks is saved only after the player confirms it. The
 * same screen in check mode ({@link #openCheck}) lists every joint case of a family with its verdict and a Fix button.
 * By default the editor is the plain fixing mode ({@link JointEditorDraw#drawSimple}): the case list, a big 3D close-up,
 * the selected wall highlighted, Auto-fix, Left / Right / Closer / Further / Up / Down and Turn buttons, and whether each wall
 * touches; the numbers, case and turn pickers and the rest sit behind Advanced.
 */
final class JointEditorScreen extends Screen {
    static final PieceSets.Role[] ROLES = {PieceSets.Role.CORNER, PieceSets.Role.INNER, PieceSets.Role.TEE, PieceSets.Role.CROSS, PieceSets.Role.TOWER,
            PieceSets.Role.END};
    static final String[] CASES = {"L-left", "L-right", "T", "cross", "end"};
    // Directions out of the joint per case (0 east, 1 south, 2 west, 3 north); the first line arrives at the joint.
    static final int[][] OUTS = {{2, 3}, {2, 1}, {2, 0, 1}, {2, 0, 1, 3}, {2}};

    String pack, fam;
    // The level the layout takes (the line panel's, for the joint count), or -1 = the line tool's.
    int lvl = -1;
    // The card view on entry, put back on leaving (dragging the 3D view turns PieceView's shared angle).
    private final float[] cardView = {PieceView.yaw, PieceView.pitch, PieceView.zoom};
    // turn: the joint piece's orientation chosen here (PieceLayout orientation, mirrored with PieceLayout.MIRROR), -1 = auto
    int role, kase, turn = -1, runSel;
    // The hovered button's tooltip this frame, or null.
    String hoverTip;
    // Per wall (bit q = line q), facing the other way from the case's own layout.
    int faces;
    // Unsaved adjustments: override key -> {shift, depth, dy}.
    final Map<String, int[]> drafts = new HashMap<>();
    record Hit(int x, int y, int w, int h, Runnable run) {
    }

    final List<Hit> hits = new ArrayList<>();
    String note;
    long noteUntil;
    int[] view;
    final JointEditorMouse mouse = new JointEditorMouse(this);
    // The joint piece is the one to adjust, not run runSel.
    boolean jointSel;
    // Check mode (the joint check list) and the verdicts per case (null = recompute).
    boolean checking;
    int scroll;
    Map<Case, Verdict> status, checked;
    long statusAt;
    // The expert controls (More) instead of the fixing mode; the 3D view's projection.
    boolean more;
    // The side panel this frame (the wheel scrolls its body there), and its body's scroll per mode (0 simple, 1 advanced).
    int[] panelBox;
    final int[] bodyScroll = new int[2];
    org.joml.Matrix4f toGui;

    /** One joint case of the family: a joint role laid out in one of {@link #CASES}, its walls facing as {@link #faces}. */
    record Case(int role, int kase, int faces) {
        Case(int role, int kase) {
            this(role, kase, 0);
        }
    }

    /** What the joint check found for a case: still loading, or the problems (translation key suffixes: overlap, nofit, offcentre). */
    record Verdict(boolean loading, List<String> issues) {
        boolean ok() {
            return !loading && issues.isEmpty();
        }
    }

    /**
     * One laid-out run: direction, straight (path, turns, grid), fit, destructive (an unsaved draft), override key, and
     * {@code chosen}: a saved overlap the player confirmed ({@link PieceLayout.Fit#overlap}).
     */
    record Run(int out, String path, int turns, PieceLayout.Grid grid, PieceLayout.Fit fit, boolean bad, String key, boolean overridden, boolean chosen) {
    }

    /**
     * Opens the joint check for a style pack's road or wall family: every joint case (corner, inner corner, T, cross,
     * tower, end cap) the family has, laid out against its main straight as the planner does, listed as OK or with its
     * problems (destructive overlap, no fit, off-centre), each with a Fix button that opens the joint editor on it.
     *
     * @param pack   the style pack; @param family the family key (as {@code PieceCatalog.familyKeys}), or null for the first
     */
    static void openCheck(String pack, String family) {
        JointEditorScreen s = new JointEditorScreen(pack, family, PieceSets.Role.CORNER, -1);
        s.checking = true;
        Minecraft.getInstance().setScreen(s);
    }

    /** @return the screen's font (the helper classes use it) */
    net.minecraft.client.gui.Font font() {
        return font;
    }

    /** @return the client (the helper classes use it) */
    net.minecraft.client.Minecraft minecraft() {
        return minecraft;
    }

    final JointTuning jointTuning = new JointTuning(this);

    final JointEditorDraw jointEditorDraw = new JointEditorDraw(this);

    JointEditorScreen(String pack, String family, PieceSets.Role role, int turn) {
        super(Component.translatable("mccitybuilder.align.title"));
        this.pack = pack;
        this.fam = family;
        for (int i = 0; i < ROLES.length; i++) if (ROLES[i] == role) this.role = i;
        // A corner starts on its first case (turning left), as the case list orders them.
        this.kase = role == PieceSets.Role.TEE ? 2 : role == PieceSets.Role.CROSS ? 3 : role == PieceSets.Role.END ? 4 : 0;
        this.turn = turn;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (modal.open()) {
            modal.close();
            return;
        }
        // Back to the planner if it still runs (unsaved adjustments go in removed()), after asking about them.
        confirm(() -> minecraft.setScreen(Planner.active() ? new PlannerScreen() : null));
    }

    final Modal modal = new Modal();

    /** Runs a change that drops the unsaved adjustments: at once without any, else after "Discard N unsaved changes?". */
    void confirm(Runnable change) {
        mouse.release();
        if (drafts.isEmpty()) {
            change.run();
            return;
        }
        modal.ask(Component.translatable("mccitybuilder.discard", drafts.size()).getString(), List.of(
                new Modal.Choice(Component.translatable("mccitybuilder.discard.yes").getString(), () -> {
                    dropDrafts();
                    change.run();
                }),
                new Modal.Choice(Component.translatable("mccitybuilder.discard.no").getString(), () -> {
                })));
    }

    @Override
    protected void init() {
        UiScale.apply(this);
    }

    @Override
    public void removed() {
        UiScale.restore();
        // However the screen goes (Esc, the planner ending, death, another screen), unsaved drafts don't stay.
        PieceCatalogSetup.clearDrafts();
        // Turning this view must not leave every piece card and decoration tile at its angle.
        PieceView.yaw = cardView[0];
        PieceView.pitch = cardView[1];
        PieceView.zoom = cardView[2];
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        g.fill(0, 0, width, height, 0xC0101010);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        Planner.guard(() -> jointEditorDraw.drawMain(g, mx, my));
        if (hoverTip != null && !modal.open()) g.renderTooltip(font, font.split(Component.literal(hoverTip), 200), mx, my);
        // Its own guard: a failing draw above can't leave an invisible box that swallows every click.
        Planner.guard(() -> modal.draw(g, font, width, height, mx, my));
    }

    /** Turn joint piece (R): a quarter turn on from what shows (a mirror stays). */
    void turnJoint(Layout lay) {
        int t = PieceLayout.orient(turn < 0 ? lay.turn : turn, 1);
        dropDrafts();
        turn = t;
    }

    /** Mirror joint piece (M): the piece as shown, mirrored (or back). */
    void mirrorJoint(Layout lay) {
        int t = (turn < 0 ? lay.turn : turn) ^ PieceLayout.MIRROR;
        dropDrafts();
        turn = t;
    }

    /** @return a joint orientation for the turn picker: "2", or "2, mirrored" */
    static String turnLabel(int o) {
        return PieceLayout.mirrorOf(o) ? Component.translatable("mccitybuilder.align.turn.mirrored", o & 3).getString() : String.valueOf(o & 3);
    }

    void bigButton(GuiGraphics g, int x, int y, int w, String label, int mx, int my, Runnable run) {
        button(g, x, y, w, 20, label, false, false, 0, mx, my, run);
    }

    /**
     * A button in the planner panels' look: the vanilla sprite with a white shadowed label (grey when off), green when
     * {@code primary} (Save, the selected tab); a label too wide is cut with "…" and shows whole on hover.
     *
     * @param ink the label colour, 0 = white
     */
    void button(GuiGraphics g, int x, int y, int w, int h, String label, boolean primary, boolean off, int ink, int mx, int my, Runnable run) {
        boolean over = in(mx, my, x, y, w, h);
        VanillaUi.button(g, x, y, w, h, false, off, over);
        if (primary && !off) VanillaUi.green(g, x, y, w, h);
        String t = fit(label, w - 6, over);
        g.drawString(font, t, x + (w - font.width(t)) / 2, y + (h - 8) / 2, off ? VanillaUi.INK_DISABLED : ink != 0 ? ink : 0xFFFFFFFF, !off);
        hits.add(new Hit(x, y, w, h, () -> {
            if (off) return;
            PlannerScreen.click();
            run.run();
        }));
    }

    /** @return the text cut with "…" to {@code w} pixels; when cut and {@code over}, the whole text is the hover tip */
    String fit(String text, int w, boolean over) {
        if (font.width(text) <= w) return text;
        if (over) hoverTip = text;
        return font.plainSubstrByWidth(text, Math.max(0, w - font.width("…"))) + "…";
    }

    /** A section caption (small grey capitals with a rule to its right), as in the planner's panels. @return the y below it */
    int caption(GuiGraphics g, int x, int y, int w, String text, int mx, int my) {
        String t = fit(text.toUpperCase(java.util.Locale.ROOT), w - 8, in(mx, my, x, y - 1, w, 10));
        g.drawString(font, t, x + 1, y, 0xFF6A6A6A, false);
        g.fill(x + font.width(t) + 5, y + 4, x + w, y + 5, 0xFF8B8B8B);
        return y + 12;
    }

    /**
     * Auto-fix: every joint turn, per wall the search's ranked fits; the turn where every wall touches best is drafted
     * (Save keeps it). When no turn makes them all touch, the pieces weren't made to join: it says so and goes back to
     * the safe automatic layout (walls stop beside the joint piece, nothing is broken).
     */
    void autoFix(Layout lay) {
        dropDrafts();
        List<List<List<PieceLayout.Fit>>> perTurn = new ArrayList<>();
        List<Layout> lays = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            Layout l = layout(role, kase, faces, t);
            lays.add(l);
            if (l == null) {
                perTurn.add(null);
                continue;
            }
            List<List<PieceLayout.Fit>> arms = new ArrayList<>();
            for (Run r : l.runs) arms.add(PieceLayoutJoints.ranked(new int[]{0, 0}, r.out(), l.jb, l.joint, r.grid(), l.width, l.run, Math.max(3, l.width), 40));
            perTurn.add(arms);
        }
        int[] fix = com.volcanicmg.mccitybuilder.planner.JointHelp.autoFix(perTurn);
        if (fix == null) {
            // Nothing saved is deleted here (Auto-align / Reset under More do that): the automatic layout is shown.
            turn = -1;
            say(Component.translatable(word("mccitybuilder.fix.nojoin")).getString());
            return;
        }
        turn = fix[0];
        Layout l = lays.get(fix[0]);
        for (int a = 0; a < l.runs.size(); a++) {
            PieceLayout.Fit f = perTurn.get(fix[0]).get(a).get(fix[a + 1]);
            setDraft(l.runs.get(a), new int[]{f.shift(), f.depth()});
        }
        status = null;
        say(Component.translatable(word("mccitybuilder.fix.fixed")).getString());
    }

    /** The pack and family pickers (the family resolves to one the pack has). */
    int packFamily(GuiGraphics g, int ix, int iy, int iw, int mx, int my) {
        List<String> packs = Blueprints.packs();
        iy = picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.pack", pack).getString(), mx, my, d -> confirm(() -> {
            pack = packs.get(Math.floorMod(packs.indexOf(pack) + d, packs.size()));
            fam = null;
            dropDrafts();
        }), () -> new ChooserScreen.Choices(Component.translatable("mccitybuilder.choose.pack"), packs, Math.max(0, packs.indexOf(pack)), true));
        List<String> fams = new ArrayList<>();
        boolean keysLoading = false;
        for (String t : new String[]{"wall", "road"}) {
            List<String> k = PieceCatalog.familyKeys(pack, t);
            if (k != null) fams.addAll(k);
            else keysLoading = true;
        }
        // While the pack's families load, the family asked for stays (it may not be listed yet).
        if (!keysLoading && (fam == null || !fams.contains(fam))) {
            // A renamed family (an old line's key): the one it became, else the first.
            String to = fam == null ? null : PieceSets.resolveFamily(fam, fams);
            fam = to != null ? to : fams.isEmpty() ? null : fams.get(0);
        }
        iy = picker(g, ix, iy, iw, Component.translatable("mccitybuilder.align.family", fam == null ? "-" : folderName(fam)).getString(), mx, my, d -> confirm(() -> {
            if (!fams.isEmpty()) fam = fams.get(Math.floorMod(fams.indexOf(fam) + d, fams.size()));
            dropDrafts();
        }), () -> ChooserScreen.sets(fams, fam));
        return iy;
    }

    /**
     * The top-down map: columns by their top block's map colour, the joint's box (yellow), runs (green, cyan selected, red destructive, orange a
     * deliberate overlap: hover says so), the piece under the cursor white. {@link JointEditorMouse} drags its pieces and the map.
     */
    void map(GuiGraphics g, Layout lay, int x, int y, int w, int h, int mx, int my) {
        VanillaUi.slot(g, x, y, w, h);
        // Long runs reach past the map: clipped to it.
        g.enableScissor(x + 1, y + 1, x + w - 1, y + h - 1);
        int cell = mouse.map(x, y, w, h), ox = mouse.mapOx(), oz = mouse.mapOz();
        int[] clip = {x, y, x + w, y + h};
        column(g, lay.joint, lay.jb[0], lay.jb[1], ox, oz, cell, clip);
        for (Run rn : lay.runs) for (int[] b : runBoxes(lay, rn)) column(g, rn.grid(), b[0], b[1], ox, oz, cell, clip);
        int over = modal.open() ? JointEditorMouse.NONE : mouse.overMap(lay, mx, my);
        box(g, lay.jb, ox, oz, cell, over == JointEditorMouse.JOINT ? 0xFFFFFFFF : jointSel ? 0xFF40E0FF : 0xFFFFE040);
        for (int i = 0; i < lay.runs.size(); i++) {
            Run rn = lay.runs.get(i);
            box(g, runBoxes(lay, rn).get(0), ox, oz, cell, over == i ? 0xFFFFFFFF : rn.bad() ? 0xFFFF4040 : rn.chosen() ? JointEditorDraw.MAP_CHOSEN : i == runSel && !jointSel ? 0xFF40E0FF : 0xFF40E040);
            if (rn.chosen() && over == i) hoverTip = Component.translatable(word("mccitybuilder.fix.arm.chosen.tip")).getString();
        }
        g.disableScissor();
    }

    private static void column(GuiGraphics g, PieceLayout.Grid p, int px, int pz, int ox, int oz, int cell, int[] clip) {
        for (int x = 0; x < p.sx(); x++)
            for (int z = 0; z < p.sz(); z++) {
                int sx = ox + (px + x) * cell, sy = oz + (pz + z) * cell;
                if (sx + cell <= clip[0] || sy + cell <= clip[1] || sx >= clip[2] || sy >= clip[3]) continue;
                for (int y = p.sy() - 1; y >= 0; y--) {
                    int id = p.id(x, y, z);
                    if (id <= 0) continue;
                    g.fill(sx, sy, sx + cell, sy + cell, 0xFF000000 | BuiltInRegistries.BLOCK.byId(id - 1).defaultMapColor().col);
                    break;
                }
            }
    }

    static void box(GuiGraphics g, int[] b, int ox, int oz, int cell, int c) {
        int x0 = ox + b[0] * cell, z0 = oz + b[1] * cell, x1 = ox + (b[2] + 1) * cell, z1 = oz + (b[3] + 1) * cell;
        g.fill(x0, z0, x1, z0 + 1, c);
        g.fill(x0, z1 - 1, x1, z1, c);
        g.fill(x0, z0, x0 + 1, z1, c);
        g.fill(x1 - 1, z0, x1, z1, c);
    }

    record Layout(String jointPath, int turn, Blueprint jointBp, PieceLayout.Grid joint, int[] jb, int width, int run, List<Run> runs, String jkey, int jrot, boolean tower) {
    }

    /**
     * @return whether a run meets its joint: it touches with a fair match, or the search found no contact but it lines
     * up with the joint all the same ({@link PieceLayoutAlign#lineUp}: stakes and posts with air between them)
     */
    static boolean meets(Layout lay, Run r) {
        PieceLayout.Fit f = r.fit();
        if (f.depth() >= 0) return f.match() >= 0.3;
        return PieceLayoutAlign.lineUp(new int[]{0, 0}, r.out(), lay.jb, lay.joint, r.grid(), lay.width, lay.run, f.shift(), f.dy()) >= 0.5;
    }

    List<int[]> runBoxes(Layout lay, Run r) {
        return PieceLayout.boxes(new int[]{0, 0}, r.out(), r.fit().off(), List.of(lay.run, lay.run), lay.width, r.fit().shift());
    }

    /** @return the selected case laid out ({@link #layout(int, int, int, int)}) */
    Layout layout() {
        return layout(role, kase, faces, turn);
    }

    /**
     * @return a case's joint laid out as the planner would (overrides and drafts applied), or null while pieces load;
     * a wall's L in the frame the planner picks for it ({@link #frame})
     */
    Layout layout(int role, int kase, int faces, int turn) {
        // While the shown case has drafts, its frame stays the one they were made in (see setDraft).
        if (kase < 2 && lFrames(role)) kase = pinnedFrame >= 0 && !drafts.isEmpty() && role == this.role && faces == this.faces ? pinnedFrame : frame(role, faces);
        return layoutIn(role, kase, faces, turn);
    }

    /** @return whether the family is a wall set */
    boolean wall() {
        return fam != null && fam.startsWith("wall:");
    }

    /**
     * @return whether a role's L cases are one joint seen in two frames: walls face by their outside, so an L turning
     * left and one turning right are the same corner turned (roads have no outside: their hands differ)
     */
    boolean lFrames(int role) {
        PieceSets.Role r = ROLES[role];
        return wall() && (r == PieceSets.Role.CORNER || r == PieceSets.Role.INNER || r == PieceSets.Role.TOWER);
    }

    // The frame the drafts were made in (a wall's L), -1 = none yet; it holds while there are drafts.
    int pinnedFrame = -1;
    // The turn is only the one the first draft pinned (not chosen by the player): released with the last draft.
    boolean turnPinned;

    /** Releases what the first draft pinned (the drafts are gone): the auto turn and frame again. */
    void unpin() {
        if (turnPinned) turn = -1;
        turnPinned = false;
        pinnedFrame = -1;
    }
    // The frame picked per L case and tuning state ({@link #frame}).
    private final Map<String, Integer> frames = new HashMap<>();

    /**
     * The frame a wall's L is laid out in, as the planner picks it (PieceCatalogJoints.joint over PieceLayout.frameRots):
     * arms west and north (case 0) unless west and south (case 1) meets its runs strictly better, or ties with more
     * runs flush with the L's outer edge. Its runs' alignments are the ones the world reads.
     *
     * @return 0 or 1, the {@link #CASES} index
     */
    int frame(int role, int faces) {
        StringBuilder key = new StringBuilder(pack + "|" + fam + "|" + role + "," + faces + "," + lvl + "," + PieceCatalogSetup.overrides(pack).hashCode());
        for (var e : new java.util.TreeMap<>(drafts).entrySet()) key.append('|').append(e.getKey()).append(java.util.Arrays.toString(e.getValue()));
        Integer hit = frames.get(key.toString());
        if (hit != null) return hit;
        Layout a = layoutIn(role, 0, faces, -1), b = layoutIn(role, 1, faces, -1);
        if (a == null || b == null) return 0;
        double sa = frameScore(a), sb = frameScore(b);
        int fr = sb > sa + 1e-9 || sb > sa - 1e-9 && flush(b) > flush(a) ? 1 : 0;
        if (frames.size() > 64) frames.clear();
        frames.put(key.toString(), fr);
        return fr;
    }

    /** @return {@link PieceLayout#frameScore} of a laid-out L: its weakest run's match, then the summed contact */
    double frameScore(Layout l) {
        double worst = 1, contact = 0;
        for (Run r : l.runs) {
            worst = Math.min(worst, r.fit().match());
            contact += PieceLayoutJoints.faceScore(new int[]{0, 0}, r.out(), l.jb, l.joint, r.grid(), l.width, l.run);
        }
        return PieceLayout.frameScore(worst, contact);
    }

    /** @return how many of a laid-out L's runs sit flush with its outer edge ({@link PieceLayout#outerFlush}) */
    int flush(Layout l) {
        int[] outs = new int[l.runs.size()];
        List<int[]> boxes = new ArrayList<>();
        for (int q = 0; q < outs.length; q++) {
            outs[q] = l.runs.get(q).out();
            boxes.add(runBoxes(l, l.runs.get(q)).get(0));
        }
        return PieceLayout.outerFlush(outs, l.jb, boxes);
    }

    /** @return a case's joint laid out in exactly its {@link #CASES} frame */
    Layout layoutIn(int role, int kase, int faces, int turn) {
        if (facing(role, kase)) faces = ~faces;
        PieceSets.Family f = PieceCatalog.familyOf(pack, fam);
        if (f == null) return null;
        List<PieceSets.Group> st = PieceCatalogSetup.groups(pack, f, PieceSets.Role.STRAIGHT), js = PieceCatalogSetup.groups(pack, f, ROLES[role]);
        if (st.isEmpty() || js.isEmpty()) return null;
        int level = Math.max(1, lvl >= 0 ? lvl : LineView.level);
        PieceSets.Piece sp = st.get(0).pick(st.get(0).levels() ? level : 0, 0), jp = js.get(0).pickAs(sp, level, 0);
        int[] outs = OUTS[kase], c = {0, 0};
        int width = sp.across(), run = sp.run();
        // The joint's turn: chosen, or the planner's pick (best face score over the runs).
        int t = turn;
        int[] sts = new int[outs.length];
        String[] sps = new String[outs.length];
        for (int q = 0; q < outs.length; q++) {
            sts[q] = sturn(sp, outs, q, (faces >> q & 1) == 1);
            sps[q] = sp.path();
        }
        // The configuration's built-in setting holds for its own turn only.
        boolean[] sym = new boolean[outs.length];
        java.util.Arrays.fill(sym, PieceCatalogJoints.symmetric(pack, sp.path()));
        PieceLayoutAlign.JointFix fix = PieceLayoutAlign.jointFix(PieceCatalogJoints.jointLookup(pack), PieceCatalogJoints.playerAligned(pack), jp.path(), outs, sps, sts, sym);
        if (t < 0 && fix != null) t = fix.turn();
        if (fix != null && fix.turn() != t) fix = null;
        boolean fixTurn = false;
        if (t < 0) {
            // As the planner picks it (PieceCatalogJoints): the contact, the wall corners' floor, the arms' look on ties, and a road
            // corner that would turn a closed side toward a run taken to one that doesn't.
            boolean wallTool = fam.startsWith("wall:"), cornerRole = ROLES[role] == PieceSets.Role.CORNER || ROLES[role] == PieceSets.Role.INNER;
            boolean roadCorner = !wallTool && cornerRole && outs.length == 2 && outs[0] % 2 != outs[1] % 2 && sp.sx() != sp.sz();
            List<Integer> outList = new ArrayList<>();
            for (int o : outs) outList.add(o);
            PieceLayout.Grid sg0 = PieceCatalogGrids.gridFor(pack, sp.path(), 0);
            if (sg0 == null) return null;
            double[] contact = new double[4], shape = new double[4], floor = {1, 1, 1, 1}, weakest = {1, 1, 1, 1};
            boolean[] closedRun = new boolean[4];
            for (int k = 0; k < 4; k++) {
                PieceLayout.Grid jg = PieceCatalogGrids.gridFor(pack, jp.path(), k);
                if (jg == null) return null;
                int[] jb = PieceLayout.centred(c, jg.sx(), jg.sz());
                for (int q = 0; q < outs.length; q++) {
                    PieceLayout.Grid sg = PieceCatalogGrids.gridFor(pack, sp.path(), sts[q]);
                    if (sg == null) return null;
                    contact[k] += PieceLayoutJoints.faceScore(c, outs[q], jb, jg, sg, width, run);
                    if (!cornerRole || outs.length != 2) continue;
                    double m = PieceLayout.fit(c, outs[q], jb, jg, sg, width, run, Math.max(3, width)).match();
                    if (wallTool) floor[k] = Math.min(floor[k], m);
                    if (roadCorner) weakest[k] = Math.min(weakest[k], m);
                }
                double[] ac = PieceLayoutJoints.armClosed(jg, outList, sg0, (faces & 1) == 1);
                shape[k] = ac[0] - ac[1];
                closedRun[k] = roadCorner && PieceLayoutJoints.closedTowardRun(jg, outList, sg0, (faces & 1) == 1);
            }
            int pick = PieceLayoutJoints.pickTurn(contact, floor, shape);
            t = closedRun[pick] ? PieceLayoutJoints.pickRoadCorner(contact, floor, shape, closedRun, weakest) : pick;
            fixTurn = t != pick;
            int shaped = roadCorner ? PieceLayoutJoints.shapeTurn(PieceCatalogGrids.gridFor(pack, jp.path(), 0), outList) : -1;
            if (shaped >= 0 && shaped != t) {
                t = shaped;
                fixTurn = false;
            }
        }
        PieceLayout.Grid jg = PieceCatalogGrids.gridFor(pack, jp.path(), t);
        Blueprint jbp = PieceCatalog.rotated(pack, jp.path(), t);
        if (jg == null || jbp == null) return null;
        int[] jb = PieceLayout.centred(c, jg.sx(), jg.sz());
        List<Run> runs = new ArrayList<>();
        for (int q = 0; q < outs.length; q++) {
            int o = outs[q], stt = sturn(sp, outs, q, (faces >> q & 1) == 1);
            PieceLayout.Grid sg = PieceCatalogGrids.gridFor(pack, sp.path(), stt);
            if (sg == null) return null;
            String key = PieceLayoutAlign.alignKey(jp.path(), t, sp.path(), stt, o);
            int[] dr = drafts.get(key);
            PieceLayout.Fit fit = dr != null ? PieceLayoutAlign.fitAt(c, o, jb, jg, sg, width, run, dr[0], dr[1], dr[2]) : PieceLayoutAlign.fitWith(c, o, jb, jg, sg, width, run, Math.max(3, width),
                    // As the planner places it: a legacy world shift converted on this joint.
                    PieceLayoutAlign.relAlign(PieceLayoutAlign.alignAt(jg, sg, o), c, o, jb, width), fix == null ? null : fix.runs()[q]);
            // A corner turned off its contact pick keeps its runs to its outer edge, as the planner's roadRun.
            if (fixTurn && dr == null && PieceLayoutAlign.alignAt(jg, sg, o) == null)
                fit = PieceLayoutJoints.outerFit(c, o, outs[1 - q], jb, jg, sg, width, run, Math.max(3, width), fit);
            boolean bad = dr != null && PieceLayoutAlign.destructiveAt(c, o, jb, jg, sg, width, run, dr[0], dr[1], dr[2]);
            // Chosen only when saved so: an unsaved overlap drafted elsewhere (another case sharing the key) still reads as one that breaks blocks.
            runs.add(new Run(o, sp.path(), stt, sg, fit, bad, key, dr != null || PieceCatalogSetup.overrides(pack).containsKey(key),
                    dr == null && fit.overlap() && PieceLayoutAlign.overlap(PieceLayoutAlign.parseAlign(PieceCatalogSetup.overrides(pack).getOrDefault(key, "")))));
        }
        PieceLayoutAlign.JointKey jk = PieceLayoutAlign.jointKey(jp.path(), outs, sps, sts, sym);
        return new Layout(jp.path(), t, jbp, jg, jb, width, run, runs, jk.key(), jk.rot(), ROLES[role] == PieceSets.Role.TOWER);
    }

    /**
     * @return whether a wall's L case faces its walls the other way to be the joint its role is: the planner puts an
     * inner corner where the walls' outside wraps the bend ({@link PieceLayout#concave}), an outer corner (or a tower)
     * elsewhere; roads have no outside
     */
    boolean facing(int role, int kase) {
        PieceSets.Role r = ROLES[role];
        if (!wall() || r != PieceSets.Role.CORNER && r != PieceSets.Role.INNER && r != PieceSets.Role.TOWER || kase > 1) return false;
        int[] o = OUTS[kase];
        boolean concave = PieceLayout.concave(o[0], PieceLayout.outside((o[0] + 2) % 4, false), o[1], PieceLayout.outside(o[1], false));
        return concave != (r == PieceSets.Role.INNER);
    }

    /** @return the straight's turns on line q (the first arrives at the joint, the rest leave; +2 when flipped) */
    static int sturn(PieceSets.Piece sp, int[] outs, int q, boolean flipped) {
        int dir = q == 0 ? (outs[0] + 2) % 4 : outs[q];
        return PieceLayout.straightTurns(sp.nativeDir(), dir, flipped);
    }

    /** Shift / depth of the selected run, starting from what it has now; drafts show in the world too. */
    void adjust(Run r, int dShift, int dDepth) {
        adjust(r, dShift, dDepth, 0);
    }

    /** {@link #adjust} with its end piece moved {@code dDy} blocks up (down when negative) from the joint's level. */
    void adjust(Run r, int dShift, int dDepth, int dDy) {
        int[] cur = at(r);
        setDraft(r, com.volcanicmg.mccitybuilder.planner.JointHelp.bounded(new int[]{cur[0] + dShift, cur[1] + dDepth, cur[2] + dDy}));
    }

    /** @return a run's {shift, depth, dy} now, unsaved changes counted */
    int[] at(Run r) {
        return drafts.getOrDefault(r.key(), new int[]{r.fit().shift(), r.fit().depth(), r.fit().dy()}).clone();
    }

    /** The piece to adjust: a run's index, or {@link JointEditorMouse#JOINT}. */
    void pieceSel(int i) {
        jointSel = i == JointEditorMouse.JOINT;
        if (!jointSel) runSel = i;
    }

    // Per run (its key) where the joint piece's moves would put it had it no limits: moved back, the joint finds a run it pulled along where it was.
    private final Map<String, int[]> wanted = new HashMap<>();

    /** @return where each run stands for a move of the joint piece ({@link #wanted}, else {@link #at}) */
    List<int[]> forJoint(List<Run> runs) {
        List<int[]> out = new ArrayList<>();
        for (Run r : runs) out.add(wanted.getOrDefault(r.key(), at(r)).clone());
        return out;
    }

    /** Moves the joint piece {@code dx}, {@code dz} blocks and {@code up}: each run the other way against it, from where they stood ({@link #forJoint}). */
    void moveJoint(List<Run> runs, List<int[]> at, int dx, int dz, int up) {
        for (int i = 0; i < runs.size(); i++) {
            int[] to = com.volcanicmg.mccitybuilder.planner.JointHelp.slid(runs.get(i).out(), at.get(i), -dx, -dz);
            to[2] -= up;
            setDraft(runs.get(i), com.volcanicmg.mccitybuilder.planner.JointHelp.bounded(to));
            wanted.put(runs.get(i).key(), to);
        }
    }

    /** One block of {@link #moveJoint}, the way (sx, sy) points on screen; the runs stay put in the view. */
    void nudgeJoint(Layout lay, int sx, int sy) {
        int[] d = mouse.step(sx, sy);
        moveJoint(lay.runs(), forJoint(lay.runs()), d[0], d[1], 0);
        mouse.offX += d[0];
        mouse.offZ += d[1];
    }

    /** The joint piece {@code up} blocks higher against its runs (they are stored against it: each goes the other way). */
    void liftJoint(Layout lay, int up) {
        moveJoint(lay.runs(), forJoint(lay.runs()), 0, 0, up);
    }

    /**
     * Draft {world shift, depth[, dy]} for a run (no dy: 0); it shows in the world too, one that breaks blocks as an
     * overlap (so the player sees it; Save asks before keeping it).
     */
    void setDraft(Run r, int[] n) {
        wanted.remove(r.key());
        // The joint's auto turn and a wall L's frame are scored with the drafts applied: a nudge that lowers the match (a
        // raised end piece always does) would pick another turn / frame whose runs have other keys, and the draft would
        // vanish. The first draft pins both as shown (Save then keeps the turn, as Auto-fix does).
        if (drafts.isEmpty() && lFrames(role) && kase < 2) pinnedFrame = frame(role, faces);
        Layout shown = layout();
        if (turn < 0 && shown != null) {
            turn = shown.turn;
            turnPinned = true;
        }
        drafts.put(r.key(), new int[]{n[0], n[1], n.length > 2 ? n[2] : 0});
        status = null;
        Layout lay = layout();
        boolean bad = lay != null && lay.runs.stream().anyMatch(x -> x.key().equals(r.key()) && x.bad());
        PieceCatalogSetup.draftAlignment(pack, r.key(), lay == null ? null : stored(lay, r, drafts.get(r.key()), bad));
    }

    /**
     * @param overlap stored as a deliberate overlap ({@link PieceLayoutAlign#OVERLAP})
     * @return a run's {world shift, depth, dy} as stored ({@link PieceLayoutAlign#parseAlign}; the shift relative to the joint box, {@link PieceLayout#alignShift})
     */
    static int[] stored(Layout lay, Run r, int[] n, boolean overlap) {
        return new int[]{PieceLayoutAlign.alignShift(new int[]{0, 0}, r.out(), lay.jb, lay.width, n[0]), n[1], n.length > 2 ? n[2] : 0, overlap ? PieceLayoutAlign.OVERLAP : 0};
    }

    /**
     * A different role, case or turn shows other runs: the drafts made for the old ones go (they couldn't be checked
     * or saved from here).
     */
    void dropDrafts() {
        status = null;
        drafts.clear();
        wanted.clear();
        mouse.offX = mouse.offZ = 0;
        unpin();
        PieceCatalogSetup.clearDrafts();
    }

    /**
     * Save: every adjusted run. Runs that would clear or replace the joint's blocks are an active choice: a question says
     * so, and "Save with overlap" keeps them as deliberate overlaps; "Save the others" leaves them unsaved drafts (the
     * rest is saved, the note says how many weren't); Esc closes the question and saves nothing.
     */
    void save(Layout lay) {
        long n = lay.runs.stream().filter(Run::bad).count();
        if (n == 0) {
            saveNow(lay, false);
            return;
        }
        modal.ask(Component.translatable(word("mccitybuilder.align.overlapask"), n).getString(), List.of(
                new Modal.Choice(Component.translatable("mccitybuilder.align.overlapyes").getString(), () -> saveNow(lay, true)),
                new Modal.Choice(Component.translatable("mccitybuilder.align.overlapno").getString(), () -> saveNow(lay, false))));
    }

    /** @param overlap the runs that break blocks are saved as deliberate overlaps (else they stay drafts) */
    void saveNow(Layout lay, boolean overlap) {
        java.util.Set<String> bad = new java.util.HashSet<>();
        for (Run r : lay.runs) if (r.bad() && !overlap) bad.add(r.key());
        Map<String, int[]> ok = PieceSets.saveable(drafts, bad);
        for (Run r : lay.runs) if (ok.containsKey(r.key())) PieceCatalogSetup.setAlignment(pack, r.key(), stored(lay, r, ok.get(r.key()), r.bad()));
        // A turn chosen here (Auto-fix, Turn joint piece), or pinned by drafts saved now, is the joint's setting: the
        // planner keeps it, and the other turns' alignments go. Auto leaves a saved turn alone (Auto-align / Reset remove it).
        // Only this case's own saved runs count (drafts left on the case Copy to mirrored came from don't).
        if (turn >= 0 && (!turnPinned || lay.runs.stream().anyMatch(r -> ok.containsKey(r.key())))) {
            List<String> others = new ArrayList<>();
            for (Run r : lay.runs)
                for (int t : PieceLayout.ORIENTS) if (t != turn) others.add(PieceLayoutAlign.alignKey(lay.jointPath(), t, r.path(), r.turns(), r.out()));
            PieceCatalogSetup.clearAlignments(pack, com.volcanicmg.mccitybuilder.planner.JointHelp.clearable(others, usedByOtherCases(lay.jointPath())));
            PieceCatalogSetup.setOverride(pack, lay.jkey(), PieceLayoutAlign.jointValue(turn, lay.jrot()));
        }
        int skipped = drafts.size() - ok.size();
        drafts.keySet().retainAll(bad);
        status = null;
        if (skipped > 0) {
            // Some runs stay unsaved drafts: keep the editor open and say why.
            note = Component.translatable("mccitybuilder.align.skipped", skipped).getString();
            noteUntil = System.currentTimeMillis() + 6000;
            return;
        }
        // Everything saved: confirm with a toast and go back to the planner.
        net.minecraft.client.gui.components.toasts.SystemToast.add(minecraft.getToasts(),
                net.minecraft.client.gui.components.toasts.SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.translatable("mccitybuilder.align.saved_title"), Component.translatable("mccitybuilder.align.saved"));
        onClose();
    }

    void reset(Run r) {
        status = null;
        drafts.remove(r.key());
        wanted.remove(r.key());
        if (drafts.isEmpty()) unpin();
        PieceCatalogSetup.draftAlignment(pack, r.key(), null);
        PieceCatalogSetup.setAlignment(pack, r.key(), null);
    }

    // ---- auto-align, next best, mirrored copy ----

    /** Drops the saved alignments of this case's runs (and its joint setting) and reruns the automatic search. */
    void autoAlign(Layout lay) {
        // Every joint turn's keys (and drafts): a setting saved while the joint stood another way would come back.
        List<String> runKeys = new ArrayList<>();
        for (Run r : lay.runs) for (int t : PieceLayout.ORIENTS) runKeys.add(PieceLayoutAlign.alignKey(lay.jointPath(), t, r.path(), r.turns(), r.out()));
        List<String> keys = new ArrayList<>(List.of(lay.jkey()));
        keys.addAll(com.volcanicmg.mccitybuilder.planner.JointHelp.clearable(runKeys, usedByOtherCases(lay.jointPath())));
        dropDrafts();
        PieceCatalogSetup.clearAlignments(pack, keys);
        status = null;
        turn = -1;
        boolean builtIn = PieceCatalogJoints.jointLookup(pack).apply(lay.jkey()) != null;
        say(Component.translatable(builtIn ? "mccitybuilder.align.autodone.builtin" : "mccitybuilder.align.autodone").getString());
    }

    /**
     * @return the alignment keys the joint piece's other cases use at their turns now: every role laid out with the same
     * piece (a corner and an inner corner may share one), each case, its walls facing any way
     */
    java.util.Set<String> usedByOtherCases(String jointPath) {
        java.util.Set<String> out = new java.util.HashSet<>();
        for (int ro = 0; ro < ROLES.length; ro++) {
            if (!hasRole(ro)) continue;
            for (int k : kases(ROLES[ro]))
                for (int fl = 0; fl < 1 << OUTS[k].length; fl++) {
                    if (ro == role && k == kase && fl == faces) continue;
                    Layout l = layoutIn(ro, k, fl, -1);
                    if (l != null && l.jointPath().equals(jointPath)) for (Run r : l.runs) out.add(r.key());
                }
        }
        return out;
    }

    /** Steps the selected run to the next candidate of the search's ranking (the automatic pick, then the next best, ...), wrapping. */
    void nextBest(Layout lay, Run r) {
        List<PieceLayout.Fit> rk = PieceLayoutJoints.ranked(new int[]{0, 0}, r.out(), lay.jb, lay.joint, r.grid(), lay.width, lay.run, Math.max(3, lay.width), 40);
        int at = -1;
        for (int i = 0; i < rk.size(); i++) if (rk.get(i).shift() == r.fit().shift() && rk.get(i).depth() == r.fit().depth()) at = i;
        if (rk.isEmpty()) {
            say(Component.translatable("mccitybuilder.align.noother").getString());
            return;
        }
        int n = (at + 1) % rk.size();
        PieceLayout.Fit f = rk.get(n);
        setDraft(r, new int[]{f.shift(), f.depth()});
        say(Component.translatable("mccitybuilder.align.candidate", n + 1, rk.size()).getString());
    }

    /** @return the L corner case on the other hand (the same role), or -1 when this case has no mirror */
    int mirrorKase() {
        return !lFrames(role) && (ROLES[role] == PieceSets.Role.CORNER || ROLES[role] == PieceSets.Role.INNER) && kase < 2 && (faces == 0 || faces == 3) ? 1 - kase : -1;
    }

    /**
     * Drafts this L case's alignments on the mirrored case (and shows it; Save keeps them): per run, the gaps to the joint box swap sides (a reflection
     * swaps left and right) and the contact depth carries over; runs whose copy would break blocks are skipped.
     */
    void copyMirrored(Layout lay) {
        int mk = mirrorKase();
        Layout m = mk < 0 ? null : layout(role, mk, faces, -1);
        if (m == null || m.runs.size() != lay.runs.size()) return;
        int[] c = {0, 0};
        int done = 0;
        Map<String, int[]> copies = new HashMap<>(), asStored = new HashMap<>();
        for (int q = 0; q < lay.runs.size(); q++) {
            Run a = lay.runs.get(q), b = m.runs.get(q);
            int[] ba = runBoxes(lay, a).get(0);
            int lat = a.out() % 2 == 0 ? 1 : 0, gLo = ba[lat] - lay.jb[lat], gHi = lay.jb[lat + 2] - ba[lat + 2];
            int depth = a.fit().depth();
            PieceLayout.Fit f0 = PieceLayoutAlign.fitAt(c, b.out(), m.jb, m.joint, b.grid(), m.width, m.run, 0, depth);
            int[] b0 = PieceLayout.boxes(c, b.out(), f0.off(), List.of(m.run), m.width, 0).get(0);
            int shift = m.jb[lat] + (a.out() % 2 == 0 ? gHi : gLo) - b0[lat];
            int dy = a.fit().dy();
            if (Math.abs(shift) > 16 || PieceLayoutAlign.destructiveAt(c, b.out(), m.jb, m.joint, b.grid(), m.width, m.run, shift, depth, dy)) continue;
            copies.put(b.key(), new int[]{shift, depth, dy});
            asStored.put(b.key(), stored(m, b, new int[]{shift, depth, dy}, false));
            done++;
        }
        // Drafts like any adjustment, shown on the mirrored case: Save keeps them, Close drops them (the source
        // case's unsaved drafts stay too).
        // The copies are keyed for the turn shown on the mirrored case: pinned, as a draft does (they lower its score).
        kase = mk;
        turn = m.turn;
        turnPinned = true;
        pinnedFrame = -1;
        runSel = 0;
        drafts.putAll(copies);
        asStored.forEach((k, v) -> PieceCatalogSetup.draftAlignment(pack, k, v));
        status = null;
        say(Component.translatable("mccitybuilder.align.mirrored", done, lay.runs.size(), caseLabel(new Case(role, mk, faces))).getString());
    }

    void say(String text) {
        note = text;
        noteUntil = System.currentTimeMillis() + 3500;
    }

    // ---- cases and the joint check ----

    /**
     * @return the joint cases this family has, by role order: corner and inner corner in both hands, T, cross, tower,
     * end cap, and where the set's straight has a front and a back, the ways the planner also lays them out with the
     * walls facing otherwise: a corner on the other bend when the set has no piece for that one, a T's branch on the
     * main wall's inside, a wall's other end, a tower at each joint
     */
    List<Case> cases() {
        PieceSets.Family f = PieceCatalog.familyOf(pack, fam);
        List<Case> out = new ArrayList<>();
        if (f == null || PieceCatalogSetup.groups(pack, f, PieceSets.Role.STRAIGHT).isEmpty()) return out;
        List<PieceSets.Group> st = PieceCatalogSetup.groups(pack, f, PieceSets.Role.STRAIGHT);
        // Facing matters only for a straight unlike itself turned round (while it loads: alike, so no rows come and go).
        PieceSets.Piece sp = st.get(0).pick(st.get(0).levels() ? Math.max(1, lvl >= 0 ? lvl : LineView.level) : 0, 0);
        boolean sided = PieceCatalogGrids.gridFor(pack, sp.path(), 2) != null && !PieceCatalogJoints.symmetric(pack, sp.path()), wall = fam.startsWith("wall:");
        for (int r = 0; r < ROLES.length; r++) {
            if (PieceCatalogSetup.groups(pack, f, ROLES[r]).isEmpty()) continue;
            switch (ROLES[r]) {
                case CORNER, INNER -> {
                    // A wall's L is one corner per bend (the planner picks its frame); a road's turns left or right.
                    out.add(new Case(r, 0));
                    if (!wall) out.add(new Case(r, 1));
                    // The stand-in on the other bend (an inner corner without its piece takes the corner, and the other way round).
                    if (sided && wall && !hasRole(ROLES[r] == PieceSets.Role.CORNER ? 1 : 0)) out.add(new Case(r, 0, 3));
                }
                case TEE -> {
                    // The main wall (lines 0 and 1) and the branch (line 2) each facing either way.
                    out.add(new Case(r, 2));
                    if (sided) for (int fc : new int[]{3, 4, 7}) out.add(new Case(r, 2, fc));
                }
                case END -> {
                    out.add(new Case(r, 4));
                    if (sided) out.add(new Case(r, 4, 1));
                }
                case TOWER -> {
                    if (wall) {
                        out.add(new Case(r, 0));
                        if (sided) out.add(new Case(r, 0, 3));
                        out.add(new Case(r, 2));
                        if (sided) out.add(new Case(r, 2, 3));
                    }
                    out.add(new Case(r, 3));
                    if (wall) {
                        out.add(new Case(r, 4));
                        if (sided) out.add(new Case(r, 4, 1));
                    }
                }
                default -> out.add(new Case(r, 3));
            }
        }
        return out;
    }

    /** @return the joint in plain words ("Corner", "Corner (turning left)" on a road, "Tower at a T-junction") */
    String caseLabel(Case c) {
        PieceSets.Role r = ROLES[c.role()];
        String k = r.name().toLowerCase(java.util.Locale.ROOT), v = c.faces() != 0 ? ".other" : "", road = wall() ? "" : ".road";
        k += switch (r) {
            case CORNER, INNER -> wall() ? v : v + "." + c.kase();
            case TEE -> c.faces() == 0 ? "" : "." + c.faces() + road;
            case END -> v.isEmpty() ? "" : v + road;
            case TOWER -> c.kase() == 0 && c.faces() != 0 ? ".inner" : "." + c.kase() + v;
            default -> "";
        };
        return Component.translatable("mccitybuilder.fix.joint." + k).getString();
    }

    /** @return a family as the player knows it: its last folder ("avenue"), not "road:infrastructure/avenue" */
    static String folderName(String family) {
        String f = family.substring(family.indexOf(':') + 1);
        return f.substring(f.lastIndexOf('/') + 1);
    }

    /** @return the lang key for a road set's wording ("road" for "wall") when the family is a road one */
    String word(String key) {
        return fam != null && fam.startsWith("road:") ? key + ".road" : key;
    }

    /** @return the {@link #CASES} a role is shown in here: a wall's L in one frame ({@link #lFrames}) */
    int[] kasesFor(int role) {
        int[] ks = kases(ROLES[role]);
        return lFrames(role) ? java.util.Arrays.stream(ks).filter(k -> k != 1).toArray() : ks;
    }

    /** @return the {@link #CASES} a joint role is laid out in */
    static int[] kases(PieceSets.Role r) {
        return switch (r) {
            case CORNER, INNER -> new int[]{0, 1};
            case TEE -> new int[]{2};
            case CROSS -> new int[]{3};
            case END -> new int[]{4};
            default -> new int[]{0, 1, 2, 3, 4};
        };
    }

    /** @return true when the set has a piece for the joint role */
    boolean hasRole(int r) {
        PieceSets.Family f = PieceCatalog.familyOf(pack, fam);
        return f != null && !PieceCatalogSetup.groups(pack, f, ROLES[r]).isEmpty();
    }

    // Set when the loaded set has no joint pieces at all (walls just meet end to end).
    boolean noJoints;

    /** Once the set has loaded: a role it has no piece for moves to its first joint case (no dead end). */
    void ensureCase() {
        if (PieceCatalog.families(pack) == null) return;
        List<Case> cs = cases();
        noJoints = cs.isEmpty();
        if (noJoints || hasRole(role) && java.util.Arrays.stream(kases(ROLES[role])).anyMatch(k -> k == kase)) return;
        select(cs.get(0));
    }

    /** @return the verdict per case, recomputed after a change (and every second while pieces still load) */
    Map<Case, Verdict> verdicts(List<Case> cs) {
        // Checking every case again per dragged block would stutter: the marks follow when the piece is let go.
        if (status == null && mouse.dragging() && checked != null && checked.keySet().equals(new java.util.HashSet<>(cs))) return checked;
        boolean loading = status != null && status.values().stream().anyMatch(Verdict::loading);
        // Another set of cases (the family's pieces finished loading, a role pick changed): all of them again.
        if (status == null || !status.keySet().equals(new java.util.HashSet<>(cs)) || loading && System.currentTimeMillis() - statusAt > 1000) {
            Map<Case, Verdict> m = new java.util.LinkedHashMap<>();
            for (Case c : cs) {
                Layout l = layout(c.role(), c.kase(), c.faces(), -1);
                m.put(c, l == null ? new Verdict(true, List.of()) : new Verdict(false, jointTuning.issues(l)));
            }
            status = checked = m;
            statusAt = System.currentTimeMillis();
        }
        return status;
    }

    /** Jumps the editor to a case (auto turn, flat, the first run that has a problem selected). */
    void select(Case c) {
        role = c.role();
        kase = c.kase();
        faces = c.faces();
        turn = -1;
        runSel = 0;
        jointSel = false;
        dropDrafts();
        Layout l = layout();
        if (l == null) return;
        for (int i = 0; i < l.runs.size(); i++) {
            if (!meets(l, l.runs.get(i))) {
                runSel = i;
                break;
            }
        }
    }

    /** Previous / next case of the list. */
    void step(int d) {
        List<Case> cs = cases();
        if (cs.isEmpty()) return;
        int at = cs.indexOf(new Case(role, kase, faces));
        // From a layout off the list (Flip this wall): next is the first row, previous the last.
        if (at < 0) at = d > 0 ? -1 : cs.size();
        select(cs.get(Math.floorMod(at + d, cs.size())));
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (modal.open() && key != InputConstants.KEY_ESCAPE) return true;
        // A piece held by the mouse is moved by it alone.
        if (mouse.dragging() && key != InputConstants.KEY_ESCAPE) return true;
        if (!checking) {
            Layout lay = layout();
            if (lay != null) {
                Run sel = lay.runs.get(Math.min(runSel, lay.runs.size() - 1));
                boolean arrow = key == InputConstants.KEY_LEFT || key == InputConstants.KEY_RIGHT || key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN;
                if (jointSel && arrow) {
                    nudgeJoint(lay, key == InputConstants.KEY_LEFT ? -1 : key == InputConstants.KEY_RIGHT ? 1 : 0, key == InputConstants.KEY_UP ? -1 : key == InputConstants.KEY_DOWN ? 1 : 0);
                    return true;
                }
                if (jointSel && (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN)) {
                    liftJoint(lay, key == InputConstants.KEY_PAGEUP ? 1 : -1);
                    return true;
                }
                // As the buttons: left / right as seen from the wall's far end, up = closer (deeper into the joint).
                if (key == InputConstants.KEY_LEFT || key == InputConstants.KEY_RIGHT) {
                    adjust(sel, (key == InputConstants.KEY_LEFT ? -1 : 1) * com.volcanicmg.mccitybuilder.planner.JointHelp.rightShift(sel.out()), 0);
                    return true;
                }
                if (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN) {
                    adjust(sel, 0, key == InputConstants.KEY_UP ? 1 : -1);
                    return true;
                }
                if (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN) {
                    adjust(sel, 0, 0, key == InputConstants.KEY_PAGEUP ? 1 : -1);
                    return true;
                }
                if (key == InputConstants.KEY_R) {
                    confirm(() -> turnJoint(lay));
                    return true;
                }
                if (key == InputConstants.KEY_M) {
                    confirm(() -> mirrorJoint(lay));
                    return true;
                }
            }
        }
        return super.keyPressed(key, scan, mods);
    }

    int picker(GuiGraphics g, int x, int y, int w, String label, int mx, int my, java.util.function.IntConsumer step) {
        return picker(g, x, y, w, label, mx, my, step, null);
    }

    /** @param all what a click on the name lists ({@link ChooserScreen}), or null when only the arrows change it */
    int picker(GuiGraphics g, int x, int y, int w, String label, int mx, int my, java.util.function.IntConsumer step, java.util.function.Supplier<ChooserScreen.Choices> all) {
        VanillaUi.button(g, x, y, 16, 16, false, false, in(mx, my, x, y, 16, 16));
        VanillaUi.button(g, x + w - 16, y, 16, 16, false, false, in(mx, my, x + w - 16, y, 16, 16));
        boolean cut = ChooserScreen.label(g, font, x + 18, y, w - 36, label, all != null, in(mx, my, x + 18, y, w - 36, 16));
        g.drawString(font, "<", x + 5, y + 4, VanillaUi.INK, false);
        g.drawString(font, ">", x + w - 10, y + 4, VanillaUi.INK, false);
        if (cut && in(mx, my, x + 18, y, w - 36, 16)) hoverTip = label;
        hits.add(new Hit(x, y, 16, 16, () -> step.accept(-1)));
        hits.add(new Hit(x + w - 16, y, 16, 16, () -> step.accept(1)));
        if (all != null) hits.add(new Hit(x + 18, y, w - 36, 16, () -> ChooserScreen.open(all.get(), step)));
        return y + 20;
    }

    static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        return Planner.guard(() -> {
            if (modal.click(mx, my)) return true;
            if (button == 0) for (Hit h : List.copyOf(hits))
                if (in(mx, my, h.x(), h.y(), h.w(), h.h())) {
                    h.run().run();
                    return true;
                }
            return !checking && !noJoints && mouse.press(layout(), mx, my, button);
        });
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        return Planner.guard(() -> mouse.move(mx, my, dx, dy));
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        mouse.release();
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (modal.scroll(sy)) return true;
        if (checking) {
            scroll = Math.max(0, scroll - (int) Math.signum(sy));
            return true;
        }
        if (panelBox != null && in(mx, my, panelBox[0], panelBox[1], panelBox[2], panelBox[3])) {
            int m = more ? 1 : 0;
            bodyScroll[m] = Math.max(0, bodyScroll[m] - (int) Math.signum(sy) * 24);
            return true;
        }
        return mouse.scroll(mx, my, sy);
    }
}
