package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.storage.rendering.RenderingCache;
import com.ldtteam.structurize.storage.rendering.types.BlueprintPreviewData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.planner.LineSnap;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The road and wall tools, city-builder style, building from the style pack's own road / wall pieces. Before the
 * first click a ghost of the current straight piece follows the cursor; click a start (snapped to a planned
 * segment's end, or onto a segment to branch: that segment is split there), then the live segment follows the cursor
 * along 0 / 90° as the real ghost pieces it will lay (laid out again only when its snapped end, the plan or an option
 * changes); each click drops it into the plan and starts the next at its end, unless it is too short for any piece.
 * Right-click / Esc ends the chain, Backspace takes back the last segment. Family, level / variant, towers and gate
 * apply to the next segments, or to the selected planned segment.
 */
final class LineView {
    /** "road", "wall", or null when no line tool is active. */
    static String tool;
    // Options for the next segments: family per tool, level (level groups) or variant (-1 = varied), towers, gate.
    static String roadFamily, wallFamily;
    // One variant by default; mixed (-1) is an option in the selector.
    static int level = 1, variant = 0;
    static boolean towers, gate, flip;
    // The side the player picked for this chain (R while drawing, or Flip on when it started; null: it faces out on its own).
    private static Boolean chainFlip;
    // Height for the next segments: mode (Plan.FOLLOW..SMOOTH), blocks added, and the chain's shared level (CHAIN).
    static int heightMode = Plan.FOLLOW, dy, chainBase = Plan.NO_BASE;
    // The planned segment under the cursor (Del / right-click remove it).
    static int hoverLine = -1;
    // The planned piece under the cursor (the preview card shows it).
    static PieceCatalog.Placed hoverPiece;
    // Undo: the plan's lines, joint types, built pieces, chain and selection before each user change (newest first);
    // entries only from a plan clear (null otherwise: hut / decoration edits aren't undone).
    private record Snap(List<Plan.Line> lines, java.util.Map<Long, Integer> joints, java.util.Map<String, List<Plan.BuiltPiece>> built, List<Plan.Line> chain,
                        int[] start, int[] prevDir, int chainBase, Plan.Line selected, int[] selectedJoint, List<Plan.Entry> entries, int builtMark,
                        Boolean chainFlip, java.util.Map<String, Integer> pieceDy) {
    }

    private static final java.util.ArrayDeque<Snap> undos = new java.util.ArrayDeque<>();
    // Built segments whose removal went to the server: an undo brings them back as plans.
    private static final java.util.Set<Plan.Line> takenDown = new java.util.HashSet<>();
    // Snapping feedback: what snapped ("joint", "piece", "axis", "tee", "pieces"), how many pieces, the guide line
    // {x0, z0, x1, z1} along the snapped axis, and a joint's snap points (centre and one per face).
    static String snap;
    static int snapPieces;
    static int[] guide;
    // The cursor's ground position this frame (the snap feedback draws a line from it to the snapped cell).
    static double[] cursor;
    static List<int[]> snapPoints = List.of();
    /** Before a start, snapped and held still {@link #PROBE_MS}: the click's result laid out as the live ghost (its joint replacing the piece there). */
    static boolean probe;
    /** Why the snapped start can't be built there (a lang key suffix of mccitybuilder.line.*), or null. */
    static String probeWhy;
    static final long PROBE_MS = 300;
    /** The refused held-snap result's red pieces (the dev bridge). */
    static List<PieceCatalog.Placed> probeRefused = List.of();
    // The snap target held since (hover cell and snap kind).
    private static String probeTarget;
    private static long probeSince;
    // Edit mode: no drawing; hover / select a segment or a joint, drag ends, bodies and joints.
    static boolean edit;
    static int[] hoverJoint, selectedJoint;
    // A drag in edit mode: what is dragged (0 = an end of the selected segment, 1 = the segment, 2 = the joint), the
    // points it moves, the cell it started at, and the plan as it would be (null = can't move there).
    private static int dragKind = -1;
    private static List<int[]> dragPoints = List.of();
    private static int[] dragFrom;
    static List<Plan.Line> dragPreview;
    private static int[] dragDelta;
    // The joint default for new joints (Plan.J_*), set in the panel.
    static int jointDefault = Plan.J_AUTO;
    // The live end joins another segment's free end that moves onto this line: {line, end, x, z}; or the live
    // segment goes straight on from the chain's last one (dropped as its extension).
    private static int[] adjust;
    private static boolean merge;
    // Auto-connect: the hovered end off the start's axes is reached through this elbow (null: none); the other usable
    // elbow is shown instead (R), the live segment's last direction (the elbow continuing it comes first), and whether
    // both segments are long enough for a piece (the first segment's need checked in aim).
    private static int[] connect, connectTo;
    private static boolean elbowAlt, connectFits;
    private static int lastDir = -1;
    // How close (GUI px from the end's marker, so it scales with zoom) the cursor must be for a connect.
    private static final double CONNECT_PX = 11;
    // An end the cursor is approaching (within twice that): its marker shows faintly, so it's clear where to aim.
    static int[] connectHint;
    // The chain's last segment grows by this vector at the corner the live segment makes (null: no growth).
    private static int[] grow;
    // The live layout's joint / cap offsets at {start, end} (length snapping tiles between them), its flat level.
    private static int[] liveOffs;
    static int liveY = Integer.MIN_VALUE, liveSegMax = Integer.MIN_VALUE;
    // The chain being drawn: its current start, the previous segment's direction, the live end, the cell under the cursor.
    static int[] start, prevDir, end, hover;
    // The cells the white cursor boxes were drawn on last frame (the start / hover one, and the snapped end's): the dev bridge reads them.
    static int[] drawnBox, drawnEndBox;
    // The live layout's per-joint match / gap-air as laid out for the drop (the end markers' verdict).
    static java.util.Map<Long, Double> liveMatch = java.util.Map.of();
    static java.util.Set<Long> liveGapAir = java.util.Set.of();
    // The snap capture radius (cells) of the last aim: the end markers draw it.
    static double captureR = 2;
    static final List<Plan.Line> chain = new ArrayList<>();
    // The live segment (or the piece under the cursor before a chain starts): pieces, conflicts, gap, length and need.
    static List<PieceCatalog.Placed> live = List.of();
    static List<Boolean> liveBad = List.of();
    static int[] liveGap;
    // The live segment's piece too steep to walk to ({@link PieceCatalog.Layout#steep}), or null.
    static int[] liveSteep;
    static int liveShort, liveLen, liveNeed = Integer.MAX_VALUE;
    // A live piece would clear or replace a planned one (crossing without a joint).
    static boolean liveClash;
    /** The live preview clashes with a piece of a built segment (a joint on its end is exempt, see {@link PieceCatalog#endExempt}). */
    static boolean liveEndHit;
    // The segment each live piece belongs to (in the layout of the plan with the live segment).
    private static java.util.IdentityHashMap<PieceCatalog.Placed, Plan.Line> liveOwner = new java.util.IdentityHashMap<>();
    private static int[] liveKey;
    private static boolean liveIncomplete;
    private static int ghosts;
    // A short hint at the cursor (a refused click).
    static String flash;
    static int flashArg;
    static long flashUntil;

    private LineView() {
    }

    static boolean active() {
        return tool != null;
    }

    static boolean wall() {
        return "wall".equals(tool);
    }

    static void use(String t) {
        tool = t.equals(tool) ? null : t;
        RouteView.reset();
        endChain();
    }

    // Where the chain's start split a segment (a branch), until its first segment is dropped.
    private static int[] startSplit;
    // A built segment the chain's start split (its pieces as they were), until its first segment is dropped.
    private static Plan.Line startWhole;
    private static List<Plan.BuiltPiece> startWholePieces;

    /** A built segment split by a branch that wasn't drawn (or was undone): whole again with its pieces, when they are unchanged. */
    private static void rejoin(Plan.Line whole, List<Plan.BuiltPiece> pieces) {
        List<Plan.Line> m = Plan.rejoinBuilt(PlanView.lines, PlanView.builtPieces, whole, pieces);
        if (m == PlanView.lines) return;
        PlanView.builtVersion++;
        PlanView.setLines(m);
    }

    /** The preview's split of a built body at c (a segment of this tool, across {@code dir} unless -1), in a copy of the built pieces. */
    private static java.util.Map<String, List<Plan.BuiltPiece>> splitBuiltPreview(List<Plan.Line> all, int[] c, java.util.Map<String, List<Plan.BuiltPiece>> pv, int dir) {
        java.util.Map<String, List<Plan.BuiltPiece>> m = pv != null ? pv : new java.util.HashMap<>(PlanView.builtPieces);
        return Plan.splitBuilt(all, m, c, l -> l.tool().equals(tool) && (dir < 0 || (l.z0() == l.z1()) != (dir % 2 == 0))) >= 0 ? m : pv;
    }

    private static int dirOf(int[] a, int[] b) {
        return a[0] == b[0] && a[1] == b[1] ? -1 : com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(a, b);
    }

    static void endChain() {
        // Nothing drawn from a branch start: the segment it split is whole again.
        if (chain.isEmpty() && startSplit != null) {
            List<Plan.Line> m = Plan.unsplit(PlanView.lines, startSplit);
            if (m != PlanView.lines) PlanView.setLines(m);
        }
        if (chain.isEmpty() && startWhole != null) rejoin(startWhole, startWholePieces);
        startSplit = null;
        startWhole = null;
        startWholePieces = null;
        faceOut();
        chainFlip = null;
        start = prevDir = end = connect = connectTo = connectHint = null;
        lastDir = -1;
        elbowAlt = false;
        chainBase = Plan.NO_BASE;
        liveOffs = null;
        chain.clear();
        clearLive();
    }

    /**
     * After every drop and when the chain ends (in that drop's undo step): the chain found again in the plan after
     * splits and moves, and its walls faced out as one ({@link Plan#faceChain}: out of a closed loop, also one closed
     * through other walls or onto the chain's own earlier wall, on from a wall they join, else away from the town hall).
     * Not when the player chose the side (Flip on, or R while drawing).
     */
    private static void faceOut() {
        if (chain.isEmpty()) return;
        Plan.Faced r = Plan.faceChain(PlanView.lines, chain, centre(), PlanView::locked, autoSide());
        chain.clear();
        chain.addAll(r.chain());
        if (!r.lines().equals(PlanView.lines)) PlanView.setLines(r.lines());
    }

    /** @return true while the planner faces the chain being drawn: walls, Flip off, no side picked with R */
    private static boolean autoSide() {
        return wall() && !flip && chainFlip == null;
    }

    /** @return the flip a new segment a -> b of the chain gets: the player's, else the chain's side with it added */
    private static boolean flipFor(int[] a, int[] b) {
        if (chainFlip != null) return chainFlip;
        if (flip || !wall()) return flip;
        boolean now = !chain.isEmpty() && chain.get(0).flip();
        List<Plan.Line> c = new ArrayList<>(chain);
        c.add(new Plan.Line(tool, a[0], a[1], b[0], b[1], "", "", 0, 0, false, false));
        Boolean f = Plan.autoFlip(c, PlanView.lines, centre());
        return f != null ? f : now;
    }

    /** @return whether the Flip option shows on: the selected segment's, else the side the player set for this chain, else the next segments' */
    static boolean flipShown() {
        Plan.Line s = PlanView.selectedLine();
        return s != null ? s.flip() : chainFlip != null ? chainFlip : flip;
    }

    /** @return {x, z} of the colony's town hall (else its centre), or null: what open walls face away from */
    private static int[] centre() {
        com.minecolonies.api.colony.IColonyView c = Planner.colony();
        if (c == null) return null;
        com.minecolonies.api.colony.buildings.views.IBuildingView th = c.getClientBuildingManager().getTownHall();
        net.minecraft.core.BlockPos p = th != null ? th.getPosition() : c.getCenter();
        return p == null || th == null && p.equals(net.minecraft.core.BlockPos.ZERO) ? null : new int[]{p.getX(), p.getZ()};
    }

    /** Drops the live pieces and their ghosts (they come back on the next aim while the tool is on). */
    static void clearLive() {
        if (liveA != null) PlanView.relayout();
        liveA = liveB = null;
        liveTouched = List.of();
        live = List.of();
        liveCross = List.of();
        cursor = null;
        liveBad = List.of();
        liveGap = null;
        liveSteep = null;
        liveShort = liveLen = 0;
        liveNeed = Integer.MAX_VALUE;
        liveKey = null;
        liveOffs = null;
        for (int i = 0; i < ghosts; i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_live_" + i);
        ghosts = 0;
    }

    /** @return the family used for the next segments of the active tool (the first usable one by default), or null */
    static String family() {
        List<String> keys = PieceCatalog.familyKeys(PlannerScreen.pack(), tool == null ? "road" : tool);
        if (keys == null || keys.isEmpty()) return null;
        String cur = wall() ? wallFamily : roadFamily;
        if (cur == null || !keys.contains(cur)) cur = keys.get(0);
        if (wall()) wallFamily = cur;
        else roadFamily = cur;
        return cur;
    }

    /** @return "loading", "none" (this style has no pieces for the tool) or null when pieces are ready */
    static String status() {
        List<String> keys = PieceCatalog.familyKeys(PlannerScreen.pack(), tool == null ? "road" : tool);
        return keys == null ? "loading" : keys.isEmpty() ? "none" : null;
    }

    private static List<int[][]> segments() {
        List<int[][]> out = new ArrayList<>();
        for (Plan.Line l : PlanView.lines) out.add(l.ends());
        return out;
    }

    /**
     * Each frame: the live segment's end under the cursor (0 / 90° only), snapped (see {@link #snapEnd}), or before a
     * chain the snapped start under it; laid out again (pieces, conflicts, ghosts) only when the key - ends, plan
     * layout, options - changed. The live pieces include the joint with the segments it meets (that piece belongs to
     * the planned segment in the layout, so it would otherwise only appear after the click).
     */
    static void aim(BlockHitResult hit) {
        String fam = active() ? family() : null;
        snap = null;
        guide = null;
        cursor = null;
        snapPoints = List.of();
        if (RouteView.on) {
            // Route mode draws its own preview (showPreview), not the chain's live segment.
            end = hover = null;
            if (fam != null) RouteView.aim(hit);
            return;
        }
        if (edit) {
            // Edit mode draws nothing: the cursor finds a joint (a segment end) or a segment.
            if (liveKey != null || ghosts > 0 || !live.isEmpty()) clearLive();
            end = hover = null;
            // Hover comes from the screen-space handles (PlannerScreen.editHandles).
            return;
        }
        if (hit == null || fam == null) {
            end = hover = null;
            if (liveKey != null || ghosts > 0 || !live.isEmpty()) clearLive();
            return;
        }
        double cx = hit.getLocation().x, cz = hit.getLocation().z, r = radius(hit);
        cursor = new double[]{cx, cz};
        captureR = r;
        List<int[][]> segs = segments();
        int[] a, b;
        boolean tee = false;
        int[] pd = null;
        if (start == null) {
            hover = snapStart(cx, cz, segs, r);
            end = null;
            // Snapped onto a road or wall: once held still, the result of a click there (its joint and a first piece).
            boolean onto = "end".equals(snap) || "joint".equals(snap) || "tower".equals(snap) || "piece".equals(snap);
            String target = onto ? snap + hover[0] + "," + hover[1] : null;
            if (!java.util.Objects.equals(target, probeTarget)) {
                probeTarget = target;
                probeSince = System.currentTimeMillis();
            }
            pd = target == null ? null : probeDir(hover, cx, cz);
        }
        boolean held = pd != null && System.currentTimeMillis() - probeSince >= PROBE_MS;
        if (pd != null && !held) {
            // Snapped, not yet held: nothing over the plan (the plain piece would sit on the snapped one).
            if (liveKey != null || ghosts > 0 || !live.isEmpty()) clearLive();
            probe = false;
            probeWhy = null;
            return;
        }
        if (held) {
            PieceSets.Piece p = PieceCatalog.primary(next(hover, hover), 0);
            // Out to one straight past the joint: the joint and the first piece, no further.
            int n = p == null ? 6 : p.run() + p.across() / 2 + 1;
            a = hover;
            b = new int[]{hover[0] + pd[0] * n, hover[1] + pd[1] * n};
        } else if (start == null) {
            // One straight, lying across the screen, centred on the cursor.
            PieceSets.Piece p = PieceCatalog.primary(next(hover, hover), 0);
            int run = p == null ? 1 : p.run();
            float yaw = Planner.drone == null ? 0 : Planner.drone.yaw;
            boolean alongX = Math.abs(Math.cos(Math.toRadians(yaw))) >= Math.abs(Math.sin(Math.toRadians(yaw)));
            int[] d = alongX ? new int[]{1, 0} : new int[]{0, 1};
            a = new int[]{hover[0] - d[0] * (run / 2), hover[1] - d[1] * (run / 2)};
            b = new int[]{a[0] + d[0] * (run - 1), a[1] + d[1] * (run - 1)};
        } else {
            hover = null;
            end = snapEnd(cx, cz, segs, r);
            tee = "tee".equals(snap);
            a = start;
            b = end;
            // Turning off the chain's last segment: the corner takes cells from it, so it grows to keep its straights
            // whole and this segment moves out with the corner (shown live, applied on the click).
            // Connecting: the first segment turns off the chain's last one (that one grows, the elbow moves with it
            // along the second segment); the hovered end stays.
            grow = connect == null ? chainGrowth(end) : straightOn(connect) ? null : chainGrowth(connect);
            if (grow != null) {
                a = new int[]{start[0] + grow[0], start[1] + grow[1]};
                if (connect == null) b = new int[]{end[0] + grow[0], end[1] + grow[1]};
            }
        }
        int[] key = {a[0], a[1], b[0], b[1], start == null ? held ? 2 : 0 : 1, PlanView.layoutVersion,
                Objects.hash(tool, fam, PlannerScreen.pack(), level, variant, towers, gate, flip, chainFlip, heightMode, dy, chainBase, java.util.Arrays.hashCode(connect)),
                liveIncomplete ? PieceCatalog.loadVersion * 31 + (int) (System.currentTimeMillis() / 500) : 0};
        if (!LineSnap.relayout(liveKey, key)) return;
        liveKey = key;
        probe = held;
        probeWhy = null;
        probeRefused = List.of();
        liveOwner = new java.util.IdentityHashMap<>();
        Plan.Line nl = next(a, b);
        boolean complete;
        liveY = Integer.MIN_VALUE;
        if (start == null && !probe) {
            // A held snap just left: the segments it drew from its layout go back to the plan's own ghosts.
            liveA = liveB = null;
            liveCross = List.of();
            relayoutIfTouchedChanged();
            PieceCatalog.Placed p = PieceCatalog.preview(nl);
            live = p == null ? List.of() : List.of(p);
            liveGap = null;
            liveSteep = null;
            liveShort = 0;
            liveLen = 0;
            liveNeed = Integer.MAX_VALUE;
            complete = p != null;
        } else if (a[0] == b[0] && a[1] == b[1]) {
            live = List.of();
            liveGap = null;
            liveSteep = null;
            liveShort = 0;
            liveLen = 1;
            complete = true;
            relayoutIfTouchedChanged();
        } else if (connect != null && LineSnap.connectPassed(connect, elbowNow(), b)) {
            // The grown elbow reached or passed the end: no valid second leg to lay out (the click refuses it too).
            live = List.of();
            liveCross = List.of();
            liveOffs = null;
            liveGap = null;
            liveSteep = null;
            liveShort = 0;
            liveLen = 1;
            connectFits = false;
            complete = true;
            relayoutIfTouchedChanged();
        } else {
            List<Plan.Line> all = new ArrayList<>(PlanView.lines);
            // The chain's last segment grown for the corner.
            if (grow != null && !chain.isEmpty()) {
                int gi = all.indexOf(chain.get(chain.size() - 1));
                if (gi >= 0) all.set(gi, grown(all.get(gi), grow));
            }
            // Joining a free end that moves onto this line: preview it moved.
            if (adjust != null && adjust[0] < all.size()) all.set(adjust[0], moveEnd(all.get(adjust[0]), adjust[1], adjust[2], adjust[3]));
            // Ending on a segment: preview it split there (the click splits it for real), so the T shows.
            // A built segment's body splits too (in a copy of the built pieces): the T replacing its pieces shows.
            java.util.Map<String, List<Plan.BuiltPiece>> pv = null;
            if (tee && Plan.split(all, b, PlanView::locked) < 0) pv = splitBuiltPreview(all, b, pv, dirOf(a, b));
            // Starting on a segment's body: split there too (a T).
            if (probe && Plan.split(all, a, PlanView::locked) < 0) pv = splitBuiltPreview(all, a, pv, -1);
            // Passing a wall's free end: the live run itself is split there.
            if (teeCell != null && !merge) {
                List<Plan.Line> one = new ArrayList<>(List.of(nl));
                if (Plan.split(one, teeCell, l -> false) == 0) {
                    all.add(one.get(0));
                    nl = one.get(1);
                }
            }
            if (merge && !chain.isEmpty() && all.remove(chain.get(chain.size() - 1))) {
                // Straight on: the chain's last segment, extended, is what is laid out live.
                Plan.Line prev = chain.get(chain.size() - 1);
                nl = prev.between(prev.x0(), prev.z0(), b[0], b[1]);
            }
            // Connecting: the first segment to the elbow, the live one from there to the hovered end.
            Plan.Line leg = connect == null ? null : next(a, elbowNow());
            if (leg != null) {
                // Straight on from the chain's last segment: that one extends to the elbow, as the click does.
                Plan.Line prev = chain.isEmpty() ? null : chain.get(chain.size() - 1);
                if (straightOn(connect) && all.remove(prev)) leg = prev.between(prev.x0(), prev.z0(), connect[0], connect[1]);
                all.add(leg);
                nl = next(elbowNow(), b);
            }
            all.add(nl);
            // Passing through a segment: both split there (an intersection), as the click will.
            List<int[]> cs = new ArrayList<>();
            for (int[] c : Plan.crossings(all, nl, PlanView::locked)) if (c[2] == 0 && !Plan.builtJointAt(PlanView.builtPieces.values(), c)) cs.add(c);
            liveCross = cs;
            List<Plan.Line> parts = Plan.splitThrough(all, nl, PlanView::locked, c -> Plan.builtJointAt(PlanView.builtPieces.values(), c));
            all.remove(parts.get(parts.size() - 1));
            all.add(parts.get(parts.size() - 1));
            java.util.Map<String, List<Plan.BuiltPiece>> real = PieceCatalog.builtPieces;
            PieceCatalog.Layout lay;
            if (pv != null) PieceCatalog.builtPieces = pv;
            try {
                lay = PieceCatalog.layout(all, previewTypes());
            } finally {
                PieceCatalog.builtPieces = real;
            }
            // The joint check's numbers of this very layout (every later layout, trials included, clears them).
            liveMatch = new java.util.HashMap<>(PieceCatalog.jointMatch);
            liveGapAir = new java.util.HashSet<>(PieceCatalog.jointGapAir);
            int last = all.size() - 1;
            List<PieceCatalog.Placed> ps = new ArrayList<>(lay.lines().get(last));
            for (Plan.Line part : parts) if (part != parts.get(parts.size() - 1)) ps.addAll(lay.lines().get(all.indexOf(part)));
            if (leg != null) {
                int li = all.indexOf(leg);
                ps.addAll(lay.lines().get(li));
                connectFits = LineSnap.canDrop(LineSnap.length(new int[]{leg.x0(), leg.z0()}, elbowNow()) + 1, lay.need().get(li));
            }
            // The segments the live one attaches to are laid out with it (their joint, cap, shift, heights change):
            // their pieces come from this layout, and the plan stops drawing its own for them (PlanView.liveTouched).
            for (int k = 0; k < last; k++)
                if (onLine(all.get(k), a) || onLine(all.get(k), b) || crossed(all.get(k)) || connect != null && onLine(all.get(k), elbowNow()))
                    for (PieceCatalog.Placed p : lay.lines().get(k)) if (!ps.contains(p)) ps.add(p);
            live = ps;
            for (int k = 0; k < all.size(); k++) for (PieceCatalog.Placed p : lay.lines().get(k)) liveOwner.put(p, all.get(k));
            liveA = a.clone();
            liveB = b.clone();
            relayoutIfTouchedChanged();
            liveShort = lay.shortened().get(last);
            liveGap = lay.gaps().get(last);
            liveSteep = lay.steep().get(last);
            liveNeed = lay.need().get(last);
            liveOffs = lay.offs().get(last);
            liveY = lay.heights().get(last)[0];
            liveSegMax = lay.heights().get(last)[1];
            if (leg != null) liveSegMax = Math.max(liveSegMax, lay.heights().get(all.indexOf(leg))[1]);
            liveLen = LineSnap.length(connect != null ? elbowNow() : a, b) + 1;
            complete = lay.complete();
        }
        List<int[]> buildings = PlanView.buildingBoxes();
        List<Boolean> bad = new ArrayList<>();
        String pk = PlannerScreen.pack();
        liveClash = false;
        liveEndHit = false;
        for (PieceCatalog.Placed p : live) {
            boolean red = PlanView.bad(p, buildings), out = red, hitBuilt = false;
            // Clearing or replacing blocks of another planned or live piece.
            for (int k = 0; !red && k < PlanView.linePieces.size() && k < PlanView.lines.size(); k++) {
                // Segments the live one attaches to are laid out again once it is dropped (their caps, joints and end
                // pieces move): their current pieces don't count.
                if ((start != null || probe) && (onLine(PlanView.lines.get(k), a) || onLine(PlanView.lines.get(k), b) || crossed(PlanView.lines.get(k)))) continue;
                for (PieceCatalog.Placed q : PlanView.linePieces.get(k))
                    if (PieceCatalog.clash(pk, p, PlanView.lines.get(k).pack(), q)) {
                        red = true;
                        hitBuilt |= PlanView.lines.get(k).built();
                    }
            }
            for (PieceCatalog.Placed q : live) {
                // A joint on a built segment's plain end replaces that end by design: not a clash.
                if (q == p || PieceCatalog.endExempt(p, liveOwner.get(p), q, liveOwner.get(q)) || !PieceCatalog.clash(pk, p, pk, q)) continue;
                red = true;
                hitBuilt |= built(liveOwner.get(p)) || built(liveOwner.get(q));
            }
            bad.add(red);
            liveClash |= red && !out;
            liveEndHit |= red && !out && hitBuilt;
        }
        liveBad = bad;
        if (probe && bad.contains(true)) {
            // Can't be built here: the label says why, and no ghost.
            boolean out = false;
            for (PieceCatalog.Placed p : live) out |= PlanView.bad(p, buildings) && !liveClash;
            probeWhy = liveEndHit ? "overlaps_built" : liveClash ? "crossing" : out ? "probe_outside" : "crossing";
            probeRefused = new ArrayList<>();
            for (int i = 0; i < live.size(); i++) if (bad.get(i)) probeRefused.add(live.get(i));
            live = List.of();
            liveBad = List.of();
            relayoutIfTouchedChanged();
        }
        showGhosts();
        // Pieces still loading: lay out again next frame.
        // Pieces still loading: laid out again when one finishes (or twice a second), not every frame.
        liveIncomplete = !complete;
    }

    // The live segment's ends as last laid out; the plan skips its ghosts for segments touching them (the live layout draws them).
    private static int[] liveA, liveB;
    // The planned segments the live layout drew last (the plan skips their own pieces).
    private static List<Plan.Line> liveTouched = List.of();

    /** Re-lays the plan only when the set of segments the live layout draws changed, not every time the live end moves. */
    private static void relayoutIfTouchedChanged() {
        List<Plan.Line> t = new ArrayList<>();
        for (Plan.Line l : PlanView.lines) if (liveTouches(l)) t.add(l);
        if (!t.equals(liveTouched)) PlanView.relayout();
        liveTouched = t;
    }

    /**
     * Route mode's preview as the live pieces: their ghosts and outlines, the segments touching its ends {@code a} /
     * {@code b} drawn from it instead of the plan (as for a live segment).
     */
    static void showPreview(List<PieceCatalog.Placed> ps, List<Boolean> bad, int[] a, int[] b) {
        live = ps;
        liveBad = bad;
        liveGap = null;
        liveSteep = null;
        liveCross = List.of();
        liveA = a.clone();
        liveB = b.clone();
        relayoutIfTouchedChanged();
        showGhosts();
    }

    /**
     * Accept of a route: its segments dropped like a chain drawn through its points (the start and the end split a
     * road's body there: a T), in one undo step, then the chain ends.
     *
     * @param base the route's shared level in Flat chain mode (its highest ground, as previewed; {@link Plan#NO_BASE} otherwise)
     * @return false (a hint flashes) when a segment may not be dropped (outside, through built, along an arm)
     */
    static boolean dropRoute(List<int[]> pts, int base) {
        for (int k = 0; k + 1 < pts.size(); k++) if (refused(pts.get(k), pts.get(k + 1))) return false;
        endChain();
        checkpoint();
        start = pts.get(0).clone();
        PlanView.splitAt(start);
        PlanView.splitBuiltAt(start, tool);
        // Chain mode: drop() lifts the chain to liveSegMax, which only the live segment's layout sets: the route's level instead.
        chainBase = base;
        for (int k = 1; k < pts.size(); k++) {
            liveSegMax = base;
            end = pts.get(k).clone();
            merge = false;
            grow = null;
            adjust = null;
            teeCell = null;
            connect = connectTo = null;
            snap = null;
            drop();
        }
        endChain();
        return true;
    }

    /** @return true when the live layout draws this planned segment's pieces instead of the plan */
    static boolean liveTouches(Plan.Line l) {
        return !live.isEmpty() && liveA != null && (onLine(l, liveA) || onLine(l, liveB) || crossed(l));
    }

    // Unlocked segments the live one passes through (they split into an intersection), as their crossing cells.
    static List<int[]> liveCross = List.of();

    /** @return true when the live segment passes through {@code l} (an intersection forms there) */
    private static boolean crossed(Plan.Line l) {
        for (int[] c : liveCross) if (onLine(l, c)) return true;
        return false;
    }

    private static boolean built(Plan.Line l) {
        return l != null && l.built();
    }

    /** @return true when cell c is on the segment (ends included) */
    private static boolean onLine(Plan.Line l, int[] c) {
        return c[0] >= Math.min(l.x0(), l.x1()) && c[0] <= Math.max(l.x0(), l.x1()) && c[1] >= Math.min(l.z0(), l.z1()) && c[1] <= Math.max(l.z0(), l.z1());
    }

    /** @return the snap radius: about 24 GUI pixels at the cursor's distance, in blocks */
    static double radius(BlockHitResult hit) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        double dist = mc.gameRenderer.getMainCamera().getPosition().distanceTo(hit.getLocation());
        return LineSnap.radiusPx(dist, mc.options.fov().get(), mc.getWindow().getGuiScaledHeight(), 24);
    }

    // ---- edit mode ----

    /** X / the Edit button: edit mode on or off (on: the chain ends; off: the selection clears). */
    static void toggleEdit() {
        if (!edit && RouteView.on) RouteView.reset();
        edit = !edit;
        finishChain();
        select(List.of(), false);
        hoverJoint = null;
        hoverMid = -1;
        dragKind = -1;
        dragPreview = null;
    }

    // Edit selection: the selected segments (indices), whether they are a whole connected wall, the select mode.
    static final List<Integer> sel = new ArrayList<>();
    static boolean selWhole, wholeMode;
    // Hover from the screen-space handles: a joint node, a segment's middle handle, or a segment's body.
    static int hoverMid = -1;
    // The last drag's outcome for the flash, and a short status while dragging.
    static String dragStatus;
    static boolean dragFits = true;
    private static long lastPress;
    private static int lastPressLine = -1;

    /** @return true when segment i is selected (edit mode) */
    static boolean selected(int i) {
        return edit && sel.contains(i);
    }

    /** @return what a click would select now (lighter outline): the hovered segment, or its whole wall */
    static List<Integer> hoverPreview(boolean alt) {
        int i = hoverMid >= 0 ? hoverMid : hoverLine;
        if (!edit || hoverJoint != null || i < 0) return List.of();
        return wholeMode || alt ? Plan.connected(PlanView.lines, i) : List.of(i);
    }

    private static void select(List<Integer> ls, boolean whole) {
        sel.clear();
        sel.addAll(ls);
        selWhole = whole;
        selectedJoint = null;
        PlanView.selectedLine = sel.size() == 1 ? sel.get(0) : -1;
    }

    /**
     * A press in edit mode: a joint node selects that joint and drags it; a segment's middle handle selects the
     * segment (or its whole wall: Whole wall mode, Alt or a double-click) and drags the selection; a click on a
     * selected segment's body drags the selection; elsewhere on a body selects; anywhere else clears the selection.
     */
    static void press(BlockHitResult hit, boolean alt) {
        long now = System.currentTimeMillis();
        int body = hoverLine, line = hoverMid >= 0 ? hoverMid : body;
        boolean dbl = line >= 0 && line == lastPressLine && now - lastPress < 350;
        lastPress = now;
        lastPressLine = line;
        int[] from = hit == null ? null : new int[]{hit.getBlockPos().getX(), hit.getBlockPos().getZ()};
        closeJointMenu(false);
        // A planned single piece under the cursor: selected (it edits like a plan entry); a drag lifts it.
        int single = hoverJoint == null && hit != null ? PlanView.singleAt(hit.getBlockPos()) : -1;
        singlePress = null;
        if (single >= 0) {
            select(List.of(), false);
            PlanView.selected = single;
            singlePress = from;
            return;
        }
        if (PlanView.singleSelected()) PlanView.selected = -1;
        if (hoverJoint != null) {
            select(List.of(), false);
            selectedJoint = hoverJoint.clone();
            openJointMenu();
            // A node a built segment ends at opens the menu but never drags (that end can't move).
            if (from != null && Plan.nodeMovable(PlanView.lines, selectedJoint, PlanView::locked)) startDrag(2, List.of(selectedJoint), from);
            return;
        }
        if (line < 0) {
            select(List.of(), false);
            return;
        }
        boolean whole = wholeMode || alt || dbl;
        if (!sel.contains(line) || whole && !selWhole || dbl) select(whole ? Plan.connected(PlanView.lines, line) : List.of(line), whole);
        else if (hoverMid < 0 && !sel.contains(body)) return;
        // A built segment is selected (Del / Remove), never dragged.
        if (from == null || sel.stream().anyMatch(i -> i < PlanView.lines.size() && PlanView.locked(PlanView.lines.get(i)))) return;
        List<int[]> pts = new ArrayList<>();
        for (int i : sel) for (int[] e : PlanView.lines.get(i).ends()) if (pts.stream().noneMatch(p -> p[0] == e[0] && p[1] == e[1])) pts.add(e);
        startDrag(1, pts, from);
    }

    // Edit: the cell a press on a planned single started at (a drag lifts it), or null; the lifted entry while dragging.
    static int[] singlePress;
    private static Plan.Entry lifted;
    // Where the lifted single stood in the entries, and whether the lift pushed an undo step (Esc pops it again).
    private static int liftedIndex;
    private static boolean liftPushed;
    // Edit: the planned single under the cursor this frame, or -1 (it wins the click and the wheel over a segment).
    static int hoverSingle = -1;

    /** @return true from a press on a planned single until its release (the press, then a drag that lifted it) */
    static boolean singleHeld() {
        return singlePress != null || lifted != null;
    }

    /**
     * A drag after a press on a single: once it leaves the pressed cell the single comes out of the plan (one undo
     * step) and follows the cursor as the Single piece ghost, snapping flush like placement (Alt: free).
     */
    static void singleDrag(BlockHitResult hit) {
        if (singlePress == null || lifted != null || hit == null || !PlanView.singleSelected()) return;
        if (hit.getBlockPos().getX() == singlePress[0] && hit.getBlockPos().getZ() == singlePress[1]) return;
        Plan.Entry e = PlanView.entries.get(PlanView.selected);
        if (PlanView.sending(e)) {
            flash = "mccitybuilder.edit.single_sending";
            flashUntil = System.currentTimeMillis() + 2000;
            singlePress = null;
            return;
        }
        int depth = undos.size();
        checkpoint(true);
        liftPushed = undos.size() > depth;
        lifted = e;
        liftedIndex = PlanView.selected;
        List<Plan.Entry> es = new ArrayList<>(PlanView.entries);
        es.remove(PlanView.selected);
        PlanView.selected = -1;
        PlanView.setEntries(es);
        Planner.liftSingle(e);
    }

    /** The release after a single's press: a lifted one is planned where its ghost is (else back where it was) and stays selected. */
    static void singleRelease() {
        singlePress = null;
        if (lifted == null) return;
        Plan.Entry e = lifted;
        lifted = null;
        // Still loading or off the ground: it goes back where it was.
        if (!Planner.placeSingle()) {
            putBack(e);
            return;
        }
        Planner.stopPlacing();
        PlanView.selected = PlanView.entries.size() - 1;
        PlanView.saveEntries();
    }

    /** Esc while a single is lifted: it goes back where it was and the lift's undo step goes. @return false when none is */
    static boolean cancelSingleDrag() {
        if (lifted == null) return false;
        Plan.Entry e = lifted;
        lifted = null;
        if (liftPushed && !undos.isEmpty()) undos.pop();
        putBack(e);
        return true;
    }

    /** The planner closing or the plan unloading mid-drag: the lifted single goes back where it was (before the save). */
    static void restoreLifted() {
        if (lifted == null) return;
        Plan.Entry e = lifted;
        lifted = null;
        putBack(e);
    }

    /** A lifted single back at its index, selected, saved; the ghost put away. */
    private static void putBack(Plan.Entry e) {
        singlePress = null;
        Planner.stopPlacing();
        List<Plan.Entry> es = new ArrayList<>(PlanView.entries);
        int at = Math.max(0, Math.min(liftedIndex, es.size()));
        es.add(at, e);
        PlanView.setEntries(es);
        PlanView.selected = at;
        PlanView.saveEntries();
    }

    /**
     * Shift / Ctrl + wheel on a planned single (Edit): raised / lowered like a segment's hand step, a notch gathered
     * and rate-limited by the same wheel, one undo step per gesture.
     */
    static void singleWheel(int index, double delta) {
        PlanView.selected = index;
        long now = System.currentTimeMillis();
        String target = "single|" + index;
        if (!target.equals(stepTarget)) {
            wheel.reset();
            stepTarget = target;
        }
        boolean fresh = wheel.newGesture(now);
        int d = wheel.feed(delta, now);
        if (d == 0) return;
        if (fresh) checkpoint(true);
        PlanView.move(0, d, 0, false);
    }

    private static void startDrag(int kind, List<int[]> points, int[] from) {
        dragKind = kind;
        dragPoints = points;
        dragFrom = from;
        dragPreview = null;
        dragDelta = null;
        dragStatus = null;
    }

    static boolean dragging() {
        return dragKind >= 0;
    }

    /** Esc while dragging: nothing moves. */
    static void cancelDrag() {
        dragKind = -1;
        dragPreview = null;
        dragDelta = null;
        dragStatus = null;
        flash = "mccitybuilder.edit.cancelled";
        flashUntil = System.currentTimeMillis() + 1200;
    }

    /**
     * While dragging: the plan as the move would leave it. A single point snaps onto another segment's end; without
     * Shift the move snaps to the nearest position where every run with joints at both ends stays whole
     * ({@link Plan#fitMove}); with Shift it goes where the cursor is, and the status says if a piece is lost.
     */
    static void dragTo(BlockHitResult hit, boolean free) {
        if (dragKind < 0 || hit == null) return;
        int[] c = {hit.getBlockPos().getX(), hit.getBlockPos().getZ()};
        if (dragPoints.size() == 1) {
            List<int[][]> others = new ArrayList<>();
            for (Plan.Line l : PlanView.lines) {
                boolean mine = false;
                for (int[] e : l.ends()) mine |= e[0] == dragPoints.get(0)[0] && e[1] == dragPoints.get(0)[1];
                if (!mine) others.add(l.ends());
            }
            int[] e = LineSnap.nearEndpoint(hit.getLocation().x, hit.getLocation().z, others, radius(hit));
            if (e != null) c = new int[]{e[0] + dragFrom[0] - dragPoints.get(0)[0], e[1] + dragFrom[1] - dragPoints.get(0)[1]};
        }
        int dx = c[0] - dragFrom[0], dz = c[1] - dragFrom[1];
        List<int[]> lens = lensAll();
        if (!free) {
            int[] f = Plan.fitMove(PlanView.lines, dragPoints, dx, dz, PlanView::locked, PlanView.lineOffs, lens, 9);
            if (f != null) {
                dx = f[0];
                dz = f[1];
            }
        }
        dragDelta = new int[]{dx, dz};
        // A real drag is a move, not a menu pick.
        if (dx != 0 || dz != 0) closeJointMenu(false);
        dragPreview = Plan.move(PlanView.lines, dragPoints, dx, dz, PlanView::locked);
        dragFits = dragPreview != null && Plan.allFit(PlanView.lines, dragPreview, PlanView.lineOffs, lens);
        boolean out = dragPreview != null && movesOut(PlanView.lines, dragPreview);
        if (out) dragFits = false;
        dragStatus = net.minecraft.network.chat.Component.translatable(out ? "mccitybuilder.edit.cant_outside" : dragPreview == null ? "mccitybuilder.edit.cant_move"
                : dragFits ? "mccitybuilder.edit.moving" : "mccitybuilder.edit.moving_loses", kindName(), Math.abs(dx) + Math.abs(dz)).getString();
    }

    /** @return true when a segment's centreline leaves the colony's claims (unknown claims: never) */
    static boolean outside(Plan.Line l) {
        java.util.Set<Long> c = Planner.claimed();
        return !c.isEmpty() && !com.volcanicmg.mccitybuilder.planner.ColonyGeometry.footprintClaimed(l.x0(), l.z0(), l.x1(), l.z1(), c);
    }

    /** @return true when a segment the move changes would leave the claims */
    private static boolean movesOut(List<Plan.Line> before, List<Plan.Line> after) {
        for (int i = 0; i < after.size(); i++) if ((i >= before.size() || !after.get(i).equals(before.get(i))) && outside(after.get(i))) return true;
        return false;
    }

    private static String kindName() {
        return net.minecraft.network.chat.Component.translatable("mccitybuilder.edit.kind." + (dragKind == 2 ? "joint" : selWhole ? "wall" : "segment")).getString();
    }

    /** @return each segment's straight lengths (for fitting) */
    static List<int[]> lensAll() {
        List<int[]> out = new ArrayList<>();
        for (Plan.Line l : PlanView.lines) out.add(PieceCatalog.runLengths(l));
        return out;
    }

    /**
     * Release: the move is made again from the plan as it is now (a batch answer may have locked a segment, or a line
     * count changed); segments with a free end then re-fit to whole straights. Joint types and the selection follow.
     * A flash says whether it worked.
     */
    static void release() {
        if (dragKind < 0) return;
        int kind = dragKind;
        dragKind = -1;
        dragPreview = null;
        dragStatus = null;
        if (dragDelta == null || dragDelta[0] == 0 && dragDelta[1] == 0) return;
        List<Plan.Line> before = PlanView.lines, moved = Plan.move(before, dragPoints, dragDelta[0], dragDelta[1], PlanView::locked);
        dragDelta = null;
        flashUntil = System.currentTimeMillis() + 1500;
        if (moved == null) {
            boolean lockedHit = false;
            for (Plan.Line l : before)
                for (int[] e : l.ends()) for (int[] p : dragPoints) lockedHit |= p[0] == e[0] && p[1] == e[1] && PlanView.locked(l);
            flash = lockedHit ? "mccitybuilder.edit.cant_built" : "mccitybuilder.edit.cant_short";
            return;
        }
        java.util.Set<Integer> changed = new java.util.HashSet<>();
        for (int i = 0; i < moved.size(); i++) if (!moved.get(i).equals(before.get(i))) changed.add(i);
        moved = Plan.refitFree(moved, changed, PlanView.lineOffs, lensAll(), PlanView::locked, 12);
        if (movesOut(before, moved)) {
            flash = "mccitybuilder.edit.cant_outside_flash";
            return;
        }
        checkpoint();
        java.util.Map<Long, int[]> to = Plan.moved(before, moved, dragPoints);
        java.util.Map<Long, Integer> types = new java.util.HashMap<>();
        for (var en : to.entrySet()) {
            Integer t = PlanView.jointTypes.remove(en.getKey());
            if (t != null) types.put(Plan.cell(en.getValue()[0], en.getValue()[1]), t);
        }
        PlanView.jointTypes.putAll(types);
        PlanView.setLines(moved);
        flash = "mccitybuilder.edit.moved";
        if (kind == 2 && selectedJoint != null) {
            int[] n = to.get(Plan.cell(selectedJoint[0], selectedJoint[1]));
            if (n != null) selectedJoint = n.clone();
        }
    }

    /** C / the joint picker: the selected joint's type, or the default for new joints. */
    static void cycleJoint(int d) {
        if (selectedJoint == null) {
            if (!edit) jointDefault = Math.floorMod(jointDefault + d, Plan.J_TYPES);
            return;
        }
        long k = Plan.cell(selectedJoint[0], selectedJoint[1]);
        setJointType(Math.floorMod(Plan.jointType(PlanView.jointTypes.get(k)) + d, Plan.J_TYPES));
    }

    /** A trial of a joint type at the selected joint: the types, the lines re-fitted (flipped where that aligns better), the blocks a fixed run would lack (0 = fits), the least run match there, and how many walls flip. */
    private record Trial(java.util.Map<Long, Integer> types, List<Plan.Line> lines, int lacks, double match, int flips) {
    }

    /**
     * Tries the type with every flip combination of the unlocked walls at the joint (a corner piece's ledge sits on
     * one side: a wall facing the other way meets it stepped): the one that fits, then matches best, then flips fewest.
     */
    private static Trial trial(int t) {
        List<Integer> at = linesAt(selectedJoint);
        List<Integer> flippable = new ArrayList<>();
        for (int i : at) if (!PlanView.locked(PlanView.lines.get(i))) flippable.add(i);
        Trial best = null;
        for (int mask = 0; mask < 1 << Math.min(3, flippable.size()); mask++) {
            List<Plan.Line> ls = new ArrayList<>(PlanView.lines);
            for (int b = 0; b < flippable.size() && b < 3; b++)
                if ((mask >> b & 1) == 1) ls.set(flippable.get(b), ls.get(flippable.get(b)).withFlip(!ls.get(flippable.get(b)).flip()));
            Trial tr = trial(t, ls, at, Integer.bitCount(mask));
            if (best == null || tr.lacks() == 0 && best.lacks() > 0 || (tr.lacks() == 0) == (best.lacks() == 0)
                    && (tr.match() > best.match() + 1e-9 || Math.abs(tr.match() - best.match()) < 1e-9 && tr.flips() < best.flips())) best = tr;
        }
        PieceCatalog.layout(PlanView.lines, PlanView.jointTypes);
        return best;
    }

    private static Trial trial(int t, List<Plan.Line> base, List<Integer> at, int flips) {
        long k = Plan.cell(selectedJoint[0], selectedJoint[1]);
        java.util.Map<Long, Integer> trial = Plan.withJoint(PlanView.jointTypes, k, t);
        // A type that costs a run a straight: runs with a free end grow to fit; a run fixed at both ends refuses it.
        PieceCatalog.Layout lay = PieceCatalog.layout(base, trial);
        List<Plan.Line> ls = Plan.refitFree(base, at, lay.offs(), lensAll(), PlanView::locked, 12);
        PieceCatalog.Layout lay2 = PieceCatalog.layout(ls, trial);
        double match = PieceCatalog.jointMatch.getOrDefault(k, t == Plan.J_NONE ? 1.0 : 0.0);
        int short2 = 0;
        for (int i : at) {
            int before = straights(PlanView.linePieces, i), after = straights(lay2.lines(), i);
            int avail = Plan.cells(ls.get(i)) - lay2.offs().get(i)[0] - lay2.offs().get(i)[1];
            if (after < before) short2 = Math.max(short2, Math.max(1, before * minRun(i) - avail));
        }
        return new Trial(trial, ls, short2, match, flips);
    }

    /** @return true when the selected joint took type {@code t}; refused (a flash) when a run fixed at both ends would lose a straight */
    static boolean setJointType(int t) {
        if (selectedJoint == null) return false;
        Trial tr = trial(t);
        if (tr.lacks() > 0) {
            flash = "mccitybuilder.edit.joint_no_fit." + t;
            flashArg = tr.lacks();
            flashUntil = System.currentTimeMillis() + 2500;
            return false;
        }
        checkpoint();
        PlanView.jointTypes.clear();
        PlanView.jointTypes.putAll(tr.types());
        // The walls at the joint keep the sides this fit was chosen with: the player's now, so a loop closed later can't turn them.
        List<Plan.Line> ls = new ArrayList<>(tr.lines());
        for (int i : linesAt(selectedJoint)) if (i < ls.size() && !PlanView.locked(ls.get(i))) ls.set(i, ls.get(i).withFlip(ls.get(i).flip()));
        PlanView.setLines(ls);
        return true;
    }

    private static List<Integer> linesAt(int[] c) {
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size(); i++)
            for (int[] e : PlanView.lines.get(i).ends()) if (e[0] == c[0] && e[1] == c[1]) at.add(i);
        return at;
    }

    // ---- the joint menu (a click on a joint node) ----

    /** @return the planned joint piece standing on cell c (its orientation is the one to turn or mirror), or null */
    static PieceCatalog.Placed jointPieceAt(int[] c) {
        for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++)
            for (PieceCatalog.Placed p : PlanView.linePieces.get(i)) {
                int[] b = p.box();
                if (p.joint() && c[0] >= b[0] && c[0] <= b[2] && c[1] >= b[1] && c[1] <= b[3]) return p;
            }
        return null;
    }

    /**
     * The joint menu's Turn / Mirror: the selected joint's piece a quarter turn on, or mirrored, from how it stands now;
     * kept for this joint only (saved with the plan; choosing a type in the menu goes back to automatic).
     *
     * @return null when done, else the message key saying why not: no joint piece stands there (a butt joint, or still
     * loading), or a segment there is built or on its way (its joint stays as it was sent)
     */
    static String orientSelectedJoint(boolean mirror) {
        if (selectedJoint == null) return "mccitybuilder.edit.joint_orient_none";
        for (int i : linesAt(selectedJoint)) if (PlanView.locked(PlanView.lines.get(i))) return "mccitybuilder.edit.joint_orient_built";
        PieceCatalog.Placed p = jointPieceAt(selectedJoint);
        if (p == null) return "mccitybuilder.edit.joint_orient_none";
        int o = com.volcanicmg.mccitybuilder.planner.PieceLayout.normOrient(p.turns());
        checkpoint();
        // An auto L keeps the piece it shows now (the turn belongs to that blueprint; auto would read it as the outer corner).
        long cell = Plan.cell(selectedJoint[0], selectedJoint[1]);
        if (Plan.jointType(PlanView.jointTypes.get(cell)) == Plan.J_AUTO && (p.role() == PieceSets.Role.CORNER || p.role() == PieceSets.Role.INNER))
            PlanView.jointTypes.put(cell, p.role() == PieceSets.Role.INNER ? Plan.J_INNER : Plan.J_CORNER);
        PlanView.setJointOrient(selectedJoint[0], selectedJoint[1], mirror ? o ^ com.volcanicmg.mccitybuilder.planner.PieceLayout.MIRROR : com.volcanicmg.mccitybuilder.planner.PieceLayout.orient(o, 1));
        return null;
    }

    /** One option of the joint menu: the type, the piece it would use (null for none), the blocks a fixed run would lack (0 fits), the run match (1 = continuous) and the walls that flip for it. */
    record JointOption(int type, PieceSets.Piece piece, int lacks, double match, int flips) {
    }

    static boolean jointMenu;
    static List<JointOption> jointOptions = List.of();
    // The type previewed in the world while an option is hovered (-1: none): a rendering override, never written to the plan.
    private static int menuPreview = -1;

    /** @return the joint types to lay out with for drawing: the plan's, with the menu's hovered type at the selected joint */
    static java.util.Map<Long, Integer> previewTypes() {
        if (!jointMenu || selectedJoint == null || menuPreview < 0) return PlanView.jointTypes;
        return Plan.withJoint(PlanView.jointTypes, Plan.cell(selectedJoint[0], selectedJoint[1]), menuPreview);
    }

    /**
     * Opens the menu for the selected joint: the types that mean something for its shape ({@link Plan#menuTypes}: a
     * free end: auto, end cap, tower, none; an L: auto, corner, inner corner, tower, none; a T: auto, T, tower, none; a
     * cross: auto, cross, tower, none; straight on: auto, tower, none), only those the family has a piece for, each
     * with its piece and whether it fits.
     */
    static void openJointMenu() {
        if (selectedJoint == null) return;
        List<Integer> at = linesAt(selectedJoint);
        if (at.isEmpty()) return;
        Plan.Line l = PlanView.lines.get(at.get(0));
        var f = PieceCatalog.familyOf(l.pack(), l.family());
        int degree = at.size();
        boolean collinear = degree == 2 && Plan.collinearAt(PlanView.lines, at.get(0), at.get(1));
        List<Integer> types = Plan.menuTypes(degree, collinear);
        // Auto's piece for an L follows the walls' outside (inner corner when they face out into the bend).
        List<Plan.Line> ls = new ArrayList<>();
        List<Integer> outs = new ArrayList<>();
        for (int i : at) {
            Plan.Line a = PlanView.lines.get(i);
            int d = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(new int[]{a.x0(), a.z0()}, new int[]{a.x1(), a.z1()});
            ls.add(a);
            outs.add(a.x0() == selectedJoint[0] && a.z0() == selectedJoint[1] ? d : (d + 2) % 4);
        }
        boolean concave = ls.stream().noneMatch(Plan.Line::built) && Plan.jointOrient(PlanView.jointTypes.get(Plan.cell(selectedJoint[0], selectedJoint[1]))) < 0
                && com.volcanicmg.mccitybuilder.planner.PieceLayout.concave(ls, outs);
        List<JointOption> out = new ArrayList<>();
        for (int t : types) {
            PieceSets.Piece piece = null;
            for (PieceSets.Role r : com.volcanicmg.mccitybuilder.planner.PieceLayout.jointRoles(t, degree, collinear, l.towers(), concave)) {
                var gs = f == null ? List.<PieceSets.Group>of() : PieceCatalog.groups(l.pack(), f, r);
                if (!gs.isEmpty()) {
                    piece = gs.get(0).pickAs(PieceCatalog.primary(l, 0), l.level(), 0);
                    break;
                }
            }
            // A T offers the cross only when the family has a cross piece (not the tower standing in for it).
            if (t == Plan.J_CROSS && degree == 3 && (f == null || PieceCatalog.groups(l.pack(), f, PieceSets.Role.CROSS).isEmpty())) continue;
            // A chosen role the family lacks is a stand-in for another option: skip it (auto and none always count).
            if (piece == null && t != Plan.J_AUTO && t != Plan.J_NONE) continue;
            final PieceSets.Piece pc = piece;
            if (t != Plan.J_AUTO && t != Plan.J_NONE && pc != null && out.stream().anyMatch(o -> o.piece() != null && o.piece().path().equals(pc.path()) && o.type() != Plan.J_AUTO)) continue;
            Trial tr = trial(t);
            out.add(new JointOption(t, piece, tr.lacks(), tr.match(), tr.flips()));
        }
        jointOptions = out;
        jointMenu = true;
        menuPreview = -1;
    }

    /** @return true when the selected node is a wall's free end (one segment end there), not a joint */
    static boolean selectedIsEnd() {
        return selectedJoint != null && linesAt(selectedJoint).size() == 1;
    }

    /** Shows the joint with type {@code t} in the world while an option is hovered (-1: its own type); drawing only. */
    static void previewJoint(int t) {
        if (!jointMenu || selectedJoint == null || t == menuPreview) return;
        menuPreview = t;
        PlanView.relayout();
    }

    /** Closes the menu (the world shows the plan's own types again). Safe to call any time: entry, exit, a commit. */
    static void closeJointMenu(boolean applied) {
        if (jointMenu && menuPreview >= 0) PlanView.relayout();
        jointMenu = false;
        menuPreview = -1;
        jointOptions = List.of();
        PlannerScreen.menuAt = null;
    }

    /** An option clicked: the joint takes the type (refused with a flash when a run can't fit); the menu closes. */
    static void pickJoint(int t) {
        closeJointMenu(false);
        setJointType(t);
    }

    private static int straights(List<List<PieceCatalog.Placed>> ps, int i) {
        int n = 0;
        if (i < ps.size()) for (PieceCatalog.Placed p : ps.get(i)) if (p.role() == PieceSets.Role.STRAIGHT || p.role() == PieceSets.Role.GATE) n++;
        return n;
    }

    private static int minRun(int i) {
        int m = Integer.MAX_VALUE;
        for (int l : PieceCatalog.runLengths(PlanView.lines.get(i))) m = Math.min(m, l);
        return m == Integer.MAX_VALUE ? 1 : m;
    }

    /** Esc in edit mode: deselect; with nothing selected, @return false (edit mode then ends) */
    static boolean deselect() {
        if (jointMenu) {
            closeJointMenu(false);
            return true;
        }
        if (PlanView.singleSelected()) {
            PlanView.selected = -1;
            return true;
        }
        if (selectedJoint == null && sel.isEmpty() && PlanView.selectedLine < 0) return false;
        select(List.of(), false);
        return true;
    }

    private static boolean covers(int[] box, int[] c) {
        return c[0] >= box[0] && c[0] <= box[2] && c[1] >= box[1] && c[1] <= box[3];
    }

    /**
     * Where a chain starts: a segment's end (its joint), else the middle of the nearest piece of a segment (a branch
     * there makes a T that doesn't cut a piece's seam), else the cursor's cell, snapped onto the segments' axes and
     * seam grid.
     */
    private static int[] snapStart(double cx, double cz, List<int[][]> segs, double r) {
        // Shift: no snapping, the clicked cell (a road started beside another on purpose).
        if (net.minecraft.client.gui.screens.Screen.hasShiftDown()) return new int[]{(int) Math.floor(cx), (int) Math.floor(cz)};
        int[] e = LineSnap.nearEndpoint(cx, cz, segs, r);
        int[] under = e == null ? endUnder(cx, cz) : null;
        if (under != null) e = PlanView.lines.get(under[0]).ends()[under[1]];
        if (e != null) {
            snap = endCount(e) == 1 ? "end" : "joint";
            jointPoints(e);
            return e.clone();
        }
        // On a segment: the nearest piece centre along it.
        for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++) {
            Plan.Line l = PlanView.lines.get(i);
            boolean alongX = l.z0() == l.z1();
            int across = alongX ? l.z0() : l.x0();
            // Anywhere across the road's width (a T off its side), not only near its centreline.
            PieceSets.Piece st = PieceCatalog.primary(l, 0);
            if (Math.abs((alongX ? cz : cx) - (across + 0.5)) > Math.max(r, st == null ? 0 : st.across() / 2 + 0.5)) continue;
            int lo = alongX ? Math.min(l.x0(), l.x1()) : Math.min(l.z0(), l.z1()), hi = alongX ? Math.max(l.x0(), l.x1()) : Math.max(l.z0(), l.z1());
            double v = alongX ? cx : cz;
            if (v < lo || v > hi + 1) continue;
            List<Integer> mids = new ArrayList<>();
            for (PieceCatalog.Placed p : PlanView.linePieces.get(i))
                if (!p.joint()) {
                    int m = alongX ? (p.box()[0] + p.box()[2]) / 2 : (p.box()[1] + p.box()[3]) / 2;
                    if (m > lo && m < hi) mids.add(m);
                }
            int m = LineSnap.nearest(v, mids, Double.MAX_VALUE);
            if (m == Integer.MIN_VALUE) m = (int) Math.floor(v);
            snap = "piece";
            return alongX ? new int[]{m, across} : new int[]{across, m};
        }
        // Free: onto nearby segments' axes and their seam grid, with a small fixed radius (a nudge, not a magnet).
        PieceSets.Piece p = PieceCatalog.primary(next(new int[]{0, 0}, new int[]{0, 0}), 0);
        List<List<Integer>> ax = LineSnap.axes(LineSnap.near(segs, cx, cz, 32), p == null ? 0 : p.run(), 3);
        double ar = Math.min(r, LineSnap.RADIUS);
        int x = LineSnap.nearest(cx, ax.get(0), ar), z = LineSnap.nearest(cz, ax.get(1), ar);
        int[] c = {x == Integer.MIN_VALUE ? (int) Math.floor(cx) : x, z == Integer.MIN_VALUE ? (int) Math.floor(cz) : z};
        if (x != Integer.MIN_VALUE || z != Integer.MIN_VALUE) {
            snap = "axis";
            guide = x != Integer.MIN_VALUE ? new int[]{c[0], c[1] - 24, c[0], c[1] + 24} : new int[]{c[0] - 24, c[1], c[0] + 24, c[1]};
        }
        return c;
    }

    /**
     * The live end: a segment's end in line with the start (a joint), else a perpendicular segment the run crosses
     * (a T, split on the click), else a length the family's pieces cover exactly (whole straights between the joints /
     * caps; Shift: any length).
     */
    private static int[] snapEnd(double cx, double cz, List<int[][]> segs, double r) {
        adjust = null;
        merge = false;
        connect = connectHint = null;
        // Another segment's end, from any side: a joint exactly there (its free end may move onto this line).
        int bestI = -1, bestK = -1;
        double bd = r * r;
        for (int i = 0; i < PlanView.lines.size(); i++) {
            Plan.Line l = PlanView.lines.get(i);
            int[][] ends = l.ends();
            for (int k = 0; k < 2; k++) {
                double d = (ends[k][0] + 0.5 - cx) * (ends[k][0] + 0.5 - cx) + (ends[k][1] + 0.5 - cz) * (ends[k][1] + 0.5 - cz);
                if (d <= bd && !(ends[k][0] == start[0] && ends[k][1] == start[1])) {
                    bd = d;
                    bestI = i;
                    bestK = k;
                }
            }
        }
        // Anywhere over an open end's piece, across its whole width: that end, but only for a join that leaves it in
        // place (a T aimed into a road's last piece must not move its end to the cursor and shorten it).
        int[] under = bestI < 0 ? endUnder(cx, cz) : null;
        boolean viaUnder = under != null && !java.util.Arrays.equals(PlanView.lines.get(under[0]).ends()[under[1]], start);
        if (viaUnder) {
            bestI = under[0];
            bestK = under[1];
        }
        if (bestI >= 0) {
            Plan.Line a = PlanView.lines.get(bestI);
            int[] e = a.ends()[bestK];
            boolean free = endCount(e) == 1 && !PlanView.locked(a);
            int[] j = LineSnap.joinEnd(start, a.ends(), bestK, free, r);
            if (j != null && (j[2] != e[0] || j[3] != e[1])) {
                // The other segment's end moves: refused when that would leave it without a straight.
                int[] o = a.ends()[1 - bestK];
                int cells = Math.max(Math.abs(j[2] - o[0]), Math.abs(j[3] - o[1])) + 1, other = bestI < PlanView.lineOffs.size() ? PlanView.lineOffs.get(bestI)[1 - bestK] : 0;
                // The live segment arrives at the moved end with the chain's side: inner or outer corner there.
                Plan.Line live = next(start, new int[]{j[0], j[1]});
                int ad = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(new int[]{a.x0(), a.z0()}, new int[]{a.x1(), a.z1()}),
                        ld = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(start, new int[]{j[0], j[1]});
                boolean concave = !a.built() && com.volcanicmg.mccitybuilder.planner.PieceLayout.concave(List.of(a, live), List.of(bestK == 0 ? ad : (ad + 2) % 4, (ld + 2) % 4));
                if (!LineSnap.joinKeeps(cells, other, PieceCatalog.expectedReach(a, jointDefault, concave), PieceCatalog.runLengths(a))) j = null;
            }
            if (viaUnder && j != null && (j[2] != e[0] || j[3] != e[1])) j = null;
            if (j != null) {
                if (j[2] != e[0] || j[3] != e[1]) adjust = new int[]{bestI, bestK, j[2], j[3]};
                snap = adjust != null ? "join_moved" : "joint";
                jointPoints(new int[]{j[0], j[1]});
                return new int[]{j[0], j[1]};
            }
        }
        int[] raw = LineSnap.snapEnd(start, cx, cz, prevDir, false, List.of(), 90);
        if (raw[0] == start[0] && raw[1] == start[1]) return raw;
        int dir = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(start, raw), sx = dir == 0 ? 1 : dir == 2 ? -1 : 0, sz = dir == 1 ? 1 : dir == 3 ? -1 : 0;
        double along = dir % 2 == 0 ? (cx - start[0] - 0.5) * sx : (cz - start[1] - 0.5) * sz;
        // Onto another segment's body: a T at the middle of its nearest piece (split on the click).
        int t = LineSnap.crossing(start, dir, along, segs, r);
        if (t > 0) {
            int[] c = {start[0] + sx * t, start[1] + sz * t};
            // The chain's own start within reach of the T cell, or an end right at it, is the joint instead: a ring
            // must close on a corner, never split its first wall a cell from its start (other ends never hijack a T).
            int[] chainStart = chain.isEmpty() ? null : new int[]{chain.get(0).x0(), chain.get(0).z0()};
            for (int i = 0; i < PlanView.lines.size(); i++) {
                Plan.Line a = PlanView.lines.get(i);
                for (int k = 0; k < 2; k++) {
                    int[] e = a.ends()[k];
                    if (e[0] == start[0] && e[1] == start[1] || !LineSnap.closes(c, e, chainStart, r)) continue;
                    int[] j = LineSnap.joinEnd(start, a.ends(), k, endCount(e) == 1 && !PlanView.locked(a), r);
                    if (j == null) continue;
                    if (j[2] != e[0] || j[3] != e[1]) adjust = new int[]{i, k, j[2], j[3]};
                    snap = adjust != null ? "join_moved" : "joint";
                    jointPoints(new int[]{j[0], j[1]});
                    return new int[]{j[0], j[1]};
                }
            }
            snap = "tee";
            snapPoints = List.of(c);
            return c;
        }
        int cells = LineSnap.length(start, raw) + 1;
        // A perpendicular wall's free end the run passes: the end moves onto the line (along its own axis) and the
        // run is split there on the click, a T, like dragging that end onto the line by hand.
        teeCell = null;
        List<int[]> ends = new ArrayList<>();
        List<int[]> endRef = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size(); i++) {
            Plan.Line a = PlanView.lines.get(i);
            boolean across = (a.z0() == a.z1()) != (dir % 2 == 0);
            for (int k = 0; k < 2; k++) {
                int[] e = a.ends()[k];
                boolean free = endCount(e) == 1 && !PlanView.locked(a) && !(e[0] == start[0] && e[1] == start[1]);
                ends.add(new int[]{e[0], e[1], across && free ? 1 : 0});
                endRef.add(new int[]{i, k});
            }
        }
        int[] pass = LineSnap.passing(start, dir, cells, ends, r);
        if (pass != null) {
            int[] ref = endRef.get(pass[2]), e = ends.get(pass[2]);
            if (e[0] != pass[0] || e[1] != pass[1]) adjust = new int[]{ref[0], ref[1], pass[0], pass[1]};
            teeCell = new int[]{pass[0], pass[1]};
            snap = "tee_end";
            snapPoints = List.of(teeCell);
        }
        // Right on a free end off the start's axes, and no T: two segments reach it through an elbow (an L there).
        List<int[]> fe = freeEnds();
        List<double[]> fpx = new ArrayList<>();
        for (int[] e : fe) fpx.add(screen(e[0] + 0.5, groundY(e[0], e[1]) + 0.5, e[1] + 0.5));
        double[] cur = screen(cx, groundY((int) Math.floor(cx), (int) Math.floor(cz)) + 0.5, cz);
        int[] ct = pass != null || cur == null ? null : LineSnap.connectTarget(start, cur, fe, fpx, CONNECT_PX, connectTo);
        connectHint = ct != null || pass != null || cur == null ? null : LineSnap.nearestEnd(start, cur, fe, fpx, 2 * CONNECT_PX);
        if (!java.util.Arrays.equals(ct, connectTo)) {
            connectTo = ct;
            elbowAlt = false;
            connectFits = false;
        }
        int[] el = ct == null ? null : elbow(ct);
        if (el != null) {
            connect = el;
            jointPoints(ct);
            snap = "connect";
            snapPoints = List.of(ct, el);
            return ct.clone();
        }
        lastDir = dir;
        Plan.Line nl = next(start, raw);
        int[] lens = PieceCatalog.runLengths(nl);
        if (liveOffs != null && lens.length > 0 && !net.minecraft.client.gui.screens.Screen.hasShiftDown()) {
            // The free end tiles exactly (its cap if any); the joint a next segment brings grows this one then.
            int off1 = liveOffs[1];
            Plan.Line prev = chain.isEmpty() ? null : chain.get(chain.size() - 1);
            boolean straightOn = prev != null && !PlanView.locked(prev) && prevDir != null && Integer.signum(prevDir[0]) == sx && Integer.signum(prevDir[1]) == sz;
            int base = 0, off0 = liveOffs[0];
            if (straightOn) {
                // Straight on: one longer segment (dropped as an extension of the last), tiled as a whole.
                int idx = PlanView.lines.indexOf(prev);
                base = LineSnap.length(new int[]{prev.x0(), prev.z0()}, start);
                off0 = idx >= 0 && idx < PlanView.lineOffs.size() ? PlanView.lineOffs.get(idx)[0] : 0;
                merge = true;
            }
            int n = LineSnap.snapLength(base + cells, off0, off1, lens);
            if (n - base >= 2 && LineSnap.exact(n, off0, off1, lens)) {
                snap = "pieces";
                snapPieces = com.volcanicmg.mccitybuilder.planner.PieceLayout.fill(n - off0 - off1, lens).size();
                cells = n - base;
            }
        }
        int[] c = {start[0] + sx * (cells - 1), start[1] + sz * (cells - 1)};
        guide = new int[]{start[0], start[1], c[0], c[1]};
        return c;
    }

    /**
     * @return the elbow reaching end {@code e} from the start ({@link Plan#elbows}), inside the claims: the one continuing
     * the live segment's last direction (else turning off the previous segment) first, the other with R; null for none
     */
    private static int[] elbow(int[] e) {
        int pref = lastDir;
        if (pref < 0 && prevDir != null) pref = prevDir[0] == 0 ? (e[0] > start[0] ? 0 : 2) : (e[1] > start[1] ? 1 : 3);
        List<int[]> els = new ArrayList<>();
        for (int[] el : Plan.elbows(PlanView.lines, tool, start, e, pref)) if (!outside(next(start, el)) && !outside(next(el, e))) els.add(el);
        if (els.isEmpty()) return null;
        return els.get(elbowAlt && els.size() > 1 ? 1 : 0);
    }

    /** @return where a world point appears on screen in GUI px, or null when behind the camera */
    private static double[] screen(double x, double y, double z) {
        double[] ndc = Planner.project(x, y, z);
        if (ndc == null) return null;
        var w = net.minecraft.client.Minecraft.getInstance().getWindow();
        return new double[]{(ndc[0] + 1) / 2 * w.getGuiScaledWidth(), (1 - ndc[1]) / 2 * w.getGuiScaledHeight()};
    }

    /** @return the free ends (one segment, not built or sending) of the tool's segments: what a connect may join */
    private static List<int[]> freeEnds() {
        List<int[]> out = new ArrayList<>();
        for (Plan.Line l : PlanView.lines)
            if (l.tool().equals(tool) && !PlanView.locked(l)) for (int[] e : l.ends()) if (endCount(e) == 1) out.add(e);
        return out;
    }

    /** @return true when a segment from the start to {@code e} goes straight on from the chain's last one (it extends it) */
    private static boolean straightOn(int[] e) {
        if (chain.isEmpty() || prevDir == null || PlanView.locked(chain.get(chain.size() - 1))) return false;
        return Integer.signum(prevDir[0]) == Integer.signum(e[0] - start[0]) && Integer.signum(prevDir[1]) == Integer.signum(e[1] - start[1]);
    }

    /** R while connecting: the other elbow. @return false when not connecting (R flips the segments then) */
    static boolean flipElbow() {
        if (connect == null) return false;
        elbowAlt = !elbowAlt;
        connectFits = false;
        liveKey = null;
        return true;
    }

    /**
     * @return how far (as a vector) the chain's last segment grows at its end so its straights stay whole once the
     * corner the live segment makes takes its cells, or null (no corner, a snapped end, locked, already fitting)
     */
    private static int[] chainGrowth(int[] e) {
        if (chain.isEmpty() || merge || adjust != null || e == null || e[0] == start[0] && e[1] == start[1] || snap != null && !snap.equals("pieces") && !snap.equals("connect")) return null;
        Plan.Line prev = chain.get(chain.size() - 1);
        int idx = PlanView.lines.indexOf(prev);
        if (idx < 0 || PlanView.locked(prev) || prev.x1() != start[0] || prev.z1() != start[1] || endCount(start) != 1 || idx >= PlanView.lineOffs.size()) return null;
        int pdir = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(new int[]{prev.x0(), prev.z0()}, start), ldir = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(start, e);
        if (ldir == pdir || ldir == (pdir + 2) % 4) return null;
        Integer jv = PlanView.jointTypes.get(Plan.cell(start[0], start[1]));
        int type = jv == null ? jointDefault : Plan.jointType(jv);
        // The next segment carries the chain's flip: it bends into the walls' outside when it turns toward it.
        boolean concave = prev.isWall() && com.volcanicmg.mccitybuilder.planner.PieceLayout.outside(pdir, prev.flip()) == ldir;
        List<PieceSets.Role> roles = com.volcanicmg.mccitybuilder.planner.PieceLayout.jointRoles(type, 2, false, prev.towers(), concave);
        PieceSets.Role role = roles.isEmpty() ? null : roles.get(0);
        int[] lens = PieceCatalog.runLengths(prev);
        int reach = PieceCatalog.reachOf(prev, role), max = reach;
        for (int l : lens) max = Math.max(max, l + reach);
        int d = LineSnap.extension(Plan.cells(prev), PlanView.lineOffs.get(idx)[0], reach, lens, max);
        if (d <= 0) return null;
        int sx = Integer.signum(start[0] - prev.x0()), sz = Integer.signum(start[1] - prev.z0());
        return new int[]{sx * d, sz * d};
    }

    private static Plan.Line grown(Plan.Line l, int[] g) {
        return l.between(l.x0(), l.z0(), l.x1() + g[0], l.z1() + g[1]);
    }

    /**
     * After a drop: walls meeting it at {@code cells} whose joint changed (a corner becoming a T) and lost a straight
     * grow at their free end to keep it; a wall fixed at both ends that lost one is reported.
     */
    private static void refitAround(int[][] cells, Plan.Line added) {
        List<Integer> at = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size(); i++) {
            Plan.Line o = PlanView.lines.get(i);
            if (o.equals(added)) continue;
            for (int[] e : o.ends()) for (int[] c : cells) if (e[0] == c[0] && e[1] == c[1] && !at.contains(i)) at.add(i);
        }
        if (at.isEmpty()) return;
        List<List<PieceCatalog.Placed>> before = PlanView.linePieces;
        PieceCatalog.Layout lay = PieceCatalog.layout(PlanView.lines, PlanView.jointTypes);
        List<Integer> lost = new ArrayList<>();
        for (int i : at) if (i < before.size() && straights(lay.lines(), i) < straights(before, i)) lost.add(i);
        if (lost.isEmpty()) return;
        List<Plan.Line> ls = Plan.refitFree(PlanView.lines, lost, lay.offs(), lensAll(), PlanView::locked, 12);
        PieceCatalog.Layout lay2 = PieceCatalog.layout(ls, PlanView.jointTypes);
        for (int i : lost)
            if (straights(lay2.lines(), i) < straights(before, i)) {
                flash = "mccitybuilder.line.lost_piece";
                flashUntil = System.currentTimeMillis() + 2500;
            }
        for (int k = 0; k < chain.size(); k++) {
            int ci = PlanView.lines.indexOf(chain.get(k));
            if (ci >= 0) chain.set(k, ls.get(ci));
        }
        PlanView.setLines(ls);
    }

    /** @return the chain growth the live corner applies ("dx,dz"), or "-" (the dev bridge) */
    static String growNow() {
        return grow == null || connect != null ? "-" : grow[0] + "," + grow[1];
    }

    /** @return whether the live segment snapped onto the end at (x, z): exactly there, or onto the cell it moves that free end to ("join_moved") */
    static boolean snappedTo(int x, int z) {
        if (end == null) return false;
        if (end[0] == x && end[1] == z) return true;
        if (adjust == null || adjust[0] >= PlanView.lines.size()) return false;
        int[] e = PlanView.lines.get(adjust[0]).ends()[adjust[1]];
        return e[0] == x && e[1] == z;
    }

    /** @return whether the live connect (an L through an elbow) is aimed at the end at (x, z) */
    static boolean connectingTo(int x, int z) {
        return connectTo != null && connectTo[0] == x && connectTo[1] == z;
    }

    /** @return how many planned segments end at cell c */
    /**
     * @return the way a segment started at snapped cell {@code c} would first leave, for the held-snap ghost: out of an
     * open end in line with its segment; off a segment's body, or out of a joint, the free side nearest the cursor;
     * null when every side is taken
     */
    private static int[] probeDir(int[] c, double cx, double cz) {
        java.util.Set<Integer> arms = new java.util.HashSet<>(Plan.arms(PlanView.lines, c));
        boolean body = false;
        for (Plan.Line l : PlanView.lines)
            if (onLine(l, c) && !(l.x0() == c[0] && l.z0() == c[1]) && !(l.x1() == c[0] && l.z1() == c[1])) {
                body = true;
                arms.addAll(l.z0() == l.z1() ? List.of(0, 2) : List.of(1, 3));
            }
        if (arms.size() == 1 && !body) {
            int d = (arms.iterator().next() + 2) % 4;
            return new int[]{d == 0 ? 1 : d == 2 ? -1 : 0, d == 1 ? 1 : d == 3 ? -1 : 0};
        }
        int best = -1;
        double bv = -Double.MAX_VALUE, ox = cx - c[0] - 0.5, oz = cz - c[1] - 0.5;
        for (int d = 0; d < 4; d++) {
            if (arms.contains(d)) continue;
            double v = (d == 0 ? ox : d == 2 ? -ox : 0) + (d == 1 ? oz : d == 3 ? -oz : 0);
            if (v > bv) {
                bv = v;
                best = d;
            }
        }
        return best < 0 ? null : new int[]{best == 0 ? 1 : best == 2 ? -1 : 0, best == 1 ? 1 : best == 3 ? -1 : 0};
    }

    /**
     * @return the Pieces panel icon of the joint the current snap makes: an open end's, a T's (a piece's middle, a T on
     * a segment), a straight's (in line, a length in whole pieces), a corner's (a connect); at a joint, by the arms it
     * will have (two: a corner, three: a T, four: a cross)
     */
    static String snapIcon() {
        PieceSets.Role r = switch (snap) {
            case "end" -> PieceSets.Role.END;
            case "piece", "tee", "tee_end" -> PieceSets.Role.TEE;
            case "axis", "pieces" -> PieceSets.Role.STRAIGHT;
            case "connect" -> PieceSets.Role.CORNER;
            default -> {
                int[] c = start == null ? hover : end;
                int n = c == null ? 2 : Plan.arms(PlanView.lines, c).size() + 1;
                yield n >= 4 ? PieceSets.Role.CROSS : n == 3 ? PieceSets.Role.TEE : PieceSets.Role.CORNER;
            }
        };
        return PanelIcons.forRole(tool, r);
    }

    /** @return {line, end} of the open end whose piece (its cap, or the run's last piece, and a cell round it) holds the cursor's cell, or null */
    private static int[] endUnder(double cx, double cz) {
        List<int[]> boxes = new ArrayList<>(), refs = new ArrayList<>();
        for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++)
            for (int k = 0; k < 2; k++) {
                int[] e = PlanView.lines.get(i).ends()[k];
                if (endCount(e) != 1) continue;
                for (PieceCatalog.Placed p : PlanView.linePieces.get(i))
                    if (covers(p.box(), e)) {
                        // A cell of slack round it: the cursor on its edge still means that end, never a start beside it.
                        int[] b = p.box();
                        boxes.add(new int[]{b[0] - 1, b[1] - 1, b[2] + 1, b[3] + 1});
                        refs.add(new int[]{i, k});
                        break;
                    }
            }
        int u = LineSnap.endUnder(cx, cz, boxes);
        return u < 0 ? null : refs.get(u);
    }

    private static int endCount(int[] c) {
        int n = 0;
        for (Plan.Line l : PlanView.lines) for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1]) n++;
        return n;
    }

    /** A joint's snap points: the cell itself and the middle of each face of its piece. */
    private static void jointPoints(int[] c) {
        for (List<PieceCatalog.Placed> ps : PlanView.linePieces)
            for (PieceCatalog.Placed p : ps)
                if (p.joint() && covers(p.box(), c)) {
                    int[] b = p.box();
                    int mx = (b[0] + b[2]) / 2, mz = (b[1] + b[3]) / 2;
                    snapPoints = List.of(c, new int[]{b[0], mz}, new int[]{b[2], mz}, new int[]{mx, b[1]}, new int[]{mx, b[3]});
                    if (!"end".equals(snap)) snap = "tower";
                    return;
                }
        snapPoints = List.of(c);
    }

    /** Structurize ghosts of the live pieces, one cache key each; stale keys removed. */
    static void showGhosts() {
        int n = 0;
        for (PieceCatalog.Placed p : live) {
            Blueprint bp = PieceCatalog.rotated(PlannerScreen.pack(), p.path(), p.turns());
            if (bp == null) continue;
            BlueprintPreviewData data = new BlueprintPreviewData(false);
            data.setRenderBlocksNice(true);
            // Turn first: setBlueprint applies the turn to the (shared) blueprint once, not NONE then back.
            data.setRotationMirror(PieceCatalog.rotation(p.turns()));
            data.setBlueprint(bp);
            data.setPos(p.anchor());
            RenderingCache.queue(Planner.PREVIEW_KEY + "_live_" + n++, data);
        }
        for (int i = n; i < ghosts; i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_live_" + i);
        ghosts = n;
    }

    /**
     * Click: start a chain (an endpoint, or a branch that splits a segment), or drop the live segment and go on.
     *
     * @return false when the click was refused (the segment is too short for any piece); a hint flashes then
     */
    static boolean click(BlockHitResult hit) {
        if (!active() || hit == null || family() == null) return true;
        if (start == null) {
            checkpoint();
            start = hover != null ? hover : LineSnap.snapStart(hit.getLocation().x, hit.getLocation().z, segments());
            int before = PlanView.lines.size();
            PlanView.splitAt(start);
            startSplit = PlanView.lines.size() > before ? start.clone() : null;
            int bi = startSplit == null ? Plan.builtThrough(PlanView.lines, start, tool) : -1;
            Plan.Line whole = bi < 0 ? null : PlanView.lines.get(bi);
            List<Plan.BuiltPiece> wholePieces = whole == null ? null : PlanView.builtPieces.get(Plan.lineKey(whole.x0(), whole.z0(), whole.x1(), whole.z1()));
            if (whole != null && PlanView.splitBuiltAt(start, tool)) {
                startWhole = whole;
                startWholePieces = wholePieces;
            }
            start = extendForJoint(start);
            liveKey = null;
            return true;
        }
        if (end == null || end[0] == start[0] && end[1] == start[1]) return true;
        if (connect != null) return clickConnect();
        if (refused(start, end)) return false;
        if (!LineSnap.canDrop(liveLen, liveNeed)) {
            flash = liveNeed == Integer.MAX_VALUE ? "mccitybuilder.line.no_fit" : "mccitybuilder.line.too_short";
            flashArg = liveNeed;
            flashUntil = System.currentTimeMillis() + 1500;
            return false;
        }
        checkpoint();
        drop();
        return true;
    }

    /** Drops the live segment start -> end (with the chain's grow / merge / moved end / T split), the chain going on from its end. */
    private static void drop() {
        // A segment is dropped: the branch's split stays.
        startSplit = null;
        startWhole = null;
        startWholePieces = null;
        // The chain's last segment grows for the corner; this segment starts at the grown end.
        if (grow != null && !chain.isEmpty()) {
            Plan.Line prev = chain.get(chain.size() - 1), g2 = grown(prev, grow);
            PlanView.replaceLine(prev, g2);
            chain.set(chain.size() - 1, g2);
            start = new int[]{start[0] + grow[0], start[1] + grow[1]};
            end = new int[]{end[0] + grow[0], end[1] + grow[1]};
            grow = null;
        }
        // A free end joined from across moves onto this line; ending on a segment splits it there (a T).
        if (adjust != null && adjust[0] < PlanView.lines.size()) {
            Plan.Line a = PlanView.lines.get(adjust[0]);
            PlanView.replaceLine(a, moveEnd(a, adjust[1], adjust[2], adjust[3]));
        }
        PlanView.splitAt(end);
        // Ending across a built segment's body: a T laid into it (its pieces under the T replaced on Build).
        int bt = Plan.builtThrough(PlanView.lines, end, tool);
        if (bt >= 0 && dirOf(start, end) >= 0 && (PlanView.lines.get(bt).z0() == PlanView.lines.get(bt).z1()) != (dirOf(start, end) % 2 == 0))
            PlanView.splitBuiltAt(end, tool);
        if (heightMode == Plan.CHAIN) {
            // The chain shares one level: high enough for this segment's ground too; earlier segments follow it.
            int nb = com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights.chainBase(chainBase, liveSegMax);
            if (nb != chainBase)
                for (int k = 0; k < chain.size(); k++) {
                    if (PlanView.locked(chain.get(k))) continue;
                    Plan.Line o = chain.get(k), n = o.withHeight(o.height(), o.dy(), nb);
                    PlanView.replaceLine(o, n);
                    chain.set(k, n);
                }
            chainBase = nb;
        }
        Plan.Line l = next(start, end);
        int[] splitAt = teeCell == null ? null : teeCell.clone();
        if (merge && !chain.isEmpty() && !PlanView.locked(chain.get(chain.size() - 1))) {
            // Straight on: the last segment grows instead of a second one butting against it.
            Plan.Line prev = chain.get(chain.size() - 1);
            l = prev.between(prev.x0(), prev.z0(), end[0], end[1]);
            PlanView.replaceLine(prev, l);
            chain.set(chain.size() - 1, l);
        } else {
            // Drawn with Flip on: the player chose this chain's side.
            if (chain.isEmpty() && flip && wall()) chainFlip = true;
            PlanView.addLine(l);
            chain.add(l);
        }
        if (splitAt != null) PlanView.splitAt(splitAt);
        // Passing through segments: intersections (both split; the chain goes on from the last part).
        List<int[]> crosses = PlanView.splitThrough(l);
        if (!crosses.isEmpty()) {
            // The segment's parts, in order, take its place in the chain.
            chain.remove(chain.size() - 1);
            int[] from = {l.x0(), l.z0()};
            for (int k = 0; k <= crosses.size(); k++) {
                int[] to = k < crosses.size() ? crosses.get(k) : end;
                for (Plan.Line x : PlanView.lines)
                    if (x.x0() == from[0] && x.z0() == from[1] && x.x1() == to[0] && x.z1() == to[1] && x.tool().equals(l.tool())) chain.add(x);
                from = to;
            }
        }
        List<int[]> made = new ArrayList<>(List.of(start, end));
        if (splitAt != null) made.add(splitAt);
        made.addAll(crosses);
        // The joint default for the joints this segment makes.
        for (int[] c : made)
            if (jointDefault != Plan.J_AUTO && !PlanView.jointTypes.containsKey(Plan.cell(c[0], c[1]))) PlanView.setJointType(c[0], c[1], jointDefault);
        refitAround(new int[][]{start, end}, l);
        // The chain faces out as drawn so far (a closed loop: out of it), in this drop's undo step.
        faceOut();
        prevDir = new int[]{end[0] - start[0], end[1] - start[1]};
        start = end;
        end = null;
        // A gate is for one segment.
        gate = false;
        clearLive();
    }

    /** @return how many built segments of this tool end at cell c */
    private static int builtEnds(int[] c) {
        int n = 0;
        for (Plan.Line l : PlanView.lines)
            for (int[] x : l.ends()) if (x[0] == c[0] && x[1] == c[1] && l.built() && l.tool().equals(tool)) n++;
        return n;
    }

    /** @return true (with a hint) when segment s -> e may not be dropped: outside, through built, onto a built joint or along an arm */
    private static boolean refused(int[] s, int[] e) {
        if (outside(next(s, e))) {
            flash = "mccitybuilder.line.outside";
            flashUntil = System.currentTimeMillis() + 1500;
            return true;
        }
        // Through a built or sending segment, or a built joint piece: no intersection there (it can't change); along a
        // segment already there: it would overlap.
        for (int[] c : Plan.crossings(PlanView.lines, next(s, e), PlanView::locked))
            if (c[2] != 0 || Plan.builtJointAt(PlanView.builtPieces.values(), c)) {
                flash = c[2] == 2 ? "mccitybuilder.line.on_arm" : "mccitybuilder.line.cross_built." + (wall() ? "wall" : "road");
                flashUntil = System.currentTimeMillis() + 2500;
                return true;
            }
        // A T into a built body, or a built T made a cross, replaces built pieces: Instant only for now.
        for (int[] c : new int[][]{s, e})
            if (!Planner.instant() && (Plan.builtThrough(PlanView.lines, c, tool) >= 0 || builtEnds(c) >= 2)) {
                flash = "mccitybuilder.line.replace_instant";
                flashUntil = System.currentTimeMillis() + 2500;
                return true;
            }
        // A new arm where a built joint piece already stands would need another piece there: refused (a built T on its
        // open side becomes a cross). A built segment's plain end has none: the new joint is placed at its level.
        for (int[] c : new int[][]{s, e}) {
            if (Plan.builtJointAt(PlanView.builtPieces.values(), c) && !Plan.teeUpgrade(PlanView.lines, PlanView.builtPieces.values(), c, tool)) {
                flash = "mccitybuilder.line.joint_built";
                flashUntil = System.currentTimeMillis() + 2500;
                return true;
            }
        }
        // Out of (or into) a joint: only on an open side, never along an arm already there.
        int sd = com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(s, e);
        if (Plan.arms(PlanView.lines, s).contains(sd) || Plan.arms(PlanView.lines, e).contains((sd + 2) % 4)) {
            flash = "mccitybuilder.line.on_arm";
            flashUntil = System.currentTimeMillis() + 2000;
            return true;
        }
        return false;
    }

    /**
     * Drops an auto-connect: both segments (start -> elbow -> the hovered end) in one undo step; the hovered end becomes
     * their joint and the chain ends there, as when a ring closes.
     */
    private static boolean clickConnect() {
        int[] el0 = connect, el = elbowNow(), target = end, s1 = grow == null ? start : new int[]{start[0] + grow[0], start[1] + grow[1]};
        // The grown elbow must still leave the second segment pointing at the end, long enough for its pieces.
        if (LineSnap.connectPassed(el0, el, target) ||!connectFits || !LineSnap.canDrop(liveLen, liveNeed)) {
            flash = "mccitybuilder.line.connect_short";
            flashUntil = System.currentTimeMillis() + 2000;
            return false;
        }
        if (refused(s1, el) || refused(el, target)) return false;
        checkpoint();
        // The first segment drops as a normal one: it extends the chain's last segment, or that one grows for the
        // corner (grow, as previewed: the drop moves the elbow with it).
        connect = connectTo = null;
        adjust = null;
        teeCell = null;
        snap = null;
        end = el0;
        merge = straightOn(el0);
        drop();
        // The second, from the elbow to the end: the L closes there.
        merge = false;
        grow = null;
        end = target;
        drop();
        endChain();
        return true;
    }

    /** @return the connect's elbow as dropped: moved with the chain's last segment when that one grows for the corner */
    private static int[] elbowNow() {
        return grow == null ? connect : new int[]{connect[0] + grow[0], connect[1] + grow[1]};
    }

    /** @return the segment with end {@code k} (0 = start) moved to (x, z) */
    static Plan.Line moveEnd(Plan.Line l, int k, int x, int z) {
        return k == 0 ? l.between(x, z, l.x1(), l.z1()) : l.between(l.x0(), l.z0(), x, z);
    }

    /**
     * Starting on a segment's free end: the joint the new segment brings takes cells from that segment, so it grows by
     * the fewest cells that keep its straights whole (none when it already fits).
     *
     * @return where the chain starts (the moved end)
     */
    private static int[] extendForJoint(int[] c) {
        if (endCount(c) != 1) return c;
        for (int i = 0; i < PlanView.lines.size(); i++) {
            Plan.Line a = PlanView.lines.get(i);
            int k = a.x0() == c[0] && a.z0() == c[1] ? 0 : a.x1() == c[0] && a.z1() == c[1] ? 1 : -1;
            if (k < 0 || PlanView.locked(a)) continue;
            int[] lens = PieceCatalog.runLengths(a);
            int reach = PieceCatalog.expectedReach(a, jointDefault), other = i < PlanView.lineOffs.size() ? PlanView.lineOffs.get(i)[1 - k] : 0;
            int cells = LineSnap.length(new int[]{a.x0(), a.z0()}, new int[]{a.x1(), a.z1()}) + 1, max = reach;
            for (int l : lens) max = Math.max(max, l + reach);
            int d = LineSnap.extension(cells, other, reach, lens, max);
            if (d <= 0) return c;
            int[] o = a.ends()[1 - k];
            int dx = Integer.signum(c[0] - o[0]), dz = Integer.signum(c[1] - o[1]);
            int[] moved = {c[0] + dx * d, c[1] + dz * d};
            PlanView.replaceLine(a, moveEnd(a, k, moved[0], moved[1]));
            flash = "mccitybuilder.line.extended";
            flashArg = d;
            flashUntil = System.currentTimeMillis() + 1500;
            return moved;
        }
        return c;
    }

    /**
     * Done / right-click / Esc: the chain's last segment keeps no gap at its free end (the room it kept for a joint
     * that didn't come) - it is trimmed to its straights - then the chain ends.
     */
    static void finishChain() {
        if (!chain.isEmpty()) {
            Plan.Line l = chain.get(chain.size() - 1);
            int i = PlanView.lines.indexOf(l);
            int left = i >= 0 && i < PlanView.lineShort.size() ? PlanView.lineShort.get(i) : 0;
            int cells = LineSnap.length(new int[]{l.x0(), l.z0()}, new int[]{l.x1(), l.z1()}) + 1;
            int need = i >= 0 && i < PlanView.lineNeed.size() ? PlanView.lineNeed.get(i) : Integer.MAX_VALUE;
            if (left > 0 && endCount(new int[]{l.x1(), l.z1()}) == 1 && cells - left >= need && !PlanView.locked(l)) {
                int dx = Integer.signum(l.x1() - l.x0()), dz = Integer.signum(l.z1() - l.z0());
                checkpoint();
                PlanView.replaceLine(l, l.between(l.x0(), l.z0(), l.x1() - dx * left, l.z1() - dz * left));
            }
        }
        endChain();
    }

    private static Snap snap(boolean entries) {
        return new Snap(new ArrayList<>(PlanView.lines), new java.util.HashMap<>(PlanView.jointTypes), new java.util.HashMap<>(PlanView.builtPieces), new ArrayList<>(chain),
                start == null ? null : start.clone(), prevDir == null ? null : prevDir.clone(), chainBase, PlanView.selectedLine(),
                selectedJoint == null ? null : selectedJoint.clone(), entries ? new ArrayList<>(PlanView.entries) : null, PlanView.builtMark(), chainFlip,
                new java.util.HashMap<>(PlanView.pieceDy));
    }

    private static boolean same(Snap a, Snap b) {
        return a.lines().equals(b.lines()) && a.joints().equals(b.joints()) && a.chain().equals(b.chain()) && java.util.Arrays.equals(a.start(), b.start())
                && java.util.Arrays.equals(a.prevDir(), b.prevDir()) && a.chainBase() == b.chainBase() && java.util.Objects.equals(a.entries(), b.entries())
                && java.util.Objects.equals(a.chainFlip(), b.chainFlip()) && a.pieceDy().equals(b.pieceDy());
    }

    /** Remembers the plan's lines before a user change, for Undo (a state equal to the last one isn't kept twice). */
    static void checkpoint() {
        checkpoint(false);
    }

    /** @param entries also the hut / decoration entries (a plan clear) */
    static void checkpoint(boolean entries) {
        Snap s = snap(entries);
        if (!undos.isEmpty() && same(undos.peek(), s)) return;
        undos.push(s);
        while (undos.size() > 64) undos.removeLast();
    }

    /** Forgets the undo history (another plan was loaded). */
    static void resetUndo() {
        undos.clear();
        takenDown.clear();
    }

    /** The server accepted (part of) a built segment's removal: an undo brings it back as a plan (one already undone becomes one now). */
    static void tookDown(Plan.Line l) {
        takenDown.add(l);
        if (PlanView.lines.contains(l)) PlanView.replaceLine(l, l.asPlanned());
    }

    /** The segment is built again: its blocks stand. */
    static void builtAgain(Plan.Line l) {
        takenDown.remove(l);
    }

    static boolean canUndo() {
        return !undos.isEmpty();
    }

    /**
     * Backspace / Undo: back to the last checkpoint (one that changes nothing is skipped). Built and in-flight segments
     * stay as they are now ({@link Plan#restore}); right after a click the chain goes on from the previous end.
     */
    static void undo() {
        while (!undos.isEmpty()) {
            Snap s = undos.pop();
            Snap now = snap(s.entries() != null);
            List<Plan.Line> cur = PlanView.lines;
            for (Plan.Line w : s.lines())
                if (w.built() && !cur.contains(w)) {
                    List<Plan.Line> m = Plan.rejoinBuilt(cur, PlanView.builtPieces, w, s.built().get(Plan.lineKey(w.x0(), w.z0(), w.x1(), w.z1())));
                    if (m != cur) PlanView.builtVersion++;
                    cur = m;
                }
            List<Plan.Line> ls = Plan.restore(s.lines(), cur, PlanView::locked, takenDown::contains);
            List<Plan.Line> ch = new ArrayList<>(s.chain());
            ch.retainAll(ls);
            // Entries back from a clear, but none built since (their answer came after the clear).
            List<Plan.Entry> es = null;
            if (s.entries() != null) {
                es = new ArrayList<>(s.entries());
                es.removeIf(e -> PlanView.builtSince(e, s.builtMark()));
                // Huts and decorations planned since stay (their edits aren't undone); a single piece placed since goes.
                for (Plan.Entry e : PlanView.entries) if (!es.contains(e) && !e.single()) es.add(e);
            }
            Snap to = new Snap(ls, s.joints(), s.built(), ch, s.start(), s.prevDir(), s.chainBase(), s.selected(), s.selectedJoint(), es, s.builtMark(), s.chainFlip(), s.pieceDy());
            if (same(to, now)) continue;
            closeJointMenu(false);
            PlanView.jointTypes.clear();
            PlanView.jointTypes.putAll(s.joints());
            // Assigned without a save: setLines below saves once, against the restored lines (a save here would prune the restored joints and steps).
            PlanView.assignPieceDy(s.pieceDy());
            // Restored built records keep the pieces they were frozen with (save prunes the rest).
            for (Plan.Line l : ls) {
                String k = Plan.lineKey(l.x0(), l.z0(), l.x1(), l.z1());
                if (l.built() && !PlanView.builtPieces.containsKey(k) && s.built().containsKey(k)) PlanView.builtPieces.put(k, s.built().get(k));
            }
            // Assigned without a save: setLines below saves once, against the restored lines.
            if (es != null) PlanView.setEntries(es);
            chain.clear();
            chain.addAll(ch);
            startSplit = null;
            start = s.start();
            prevDir = s.prevDir();
            chainBase = s.chainBase();
            chainFlip = s.chainFlip();
            end = null;
            int at = s.selected() == null ? -1 : ls.indexOf(s.selected());
            select(at >= 0 ? List.of(at) : List.of(), false);
            selectedJoint = s.selectedJoint();
            PlanView.setLines(ls);
            clearLive();
            return;
        }
        endChain();
    }

    static Plan.Line next(int[] a, int[] b) {
        Plan.Line l = new Plan.Line(tool, a[0], a[1], b[0], b[1], PlannerScreen.pack(), family(), level, variant, towers, wall() && gate, flipFor(a, b), heightMode, dy,
                heightMode == Plan.CHAIN ? chainBase : Plan.NO_BASE, false).withSlopes(slopes && heightMode == Plan.FOLLOW);
        // The planner's side: a loop closed later may still turn it.
        return autoSide() ? l.faced(l.flip()) : l;
    }

    // ---- options: the selected planned segment if any, else the next segments ----

    static void cycleFamily(int d) {
        Plan.Line s = PlanView.selectedLine();
        String t = s != null ? s.tool() : tool;
        List<String> keys = PieceCatalog.familyKeys(s != null ? s.pack() : PlannerScreen.pack(), t);
        if (keys == null || keys.isEmpty()) return;
        String cur = s != null ? s.family() : family();
        String nx = keys.get(Math.floorMod(Math.max(0, keys.indexOf(cur)) + d, keys.size()));
        if (s != null) setSelected(s.with(nx, s.level(), s.variant(), s.towers(), s.gate()));
        else if ("wall".equals(t)) wallFamily = nx;
        else roadFamily = nx;
    }

    /** Level (when the family's straights are levels) or variant (-1 = varied, then 0..n-1). */
    static void cycleLevel(int d, int max, boolean levels) {
        Plan.Line s = PlanView.selectedLine();
        int lv = s != null ? s.level() : level, va = s != null ? s.variant() : variant;
        if (levels) lv = Math.floorMod(lv - 1 + d, Math.max(1, max)) + 1;
        else va = Math.floorMod(va + 1 + d, max + 1) - 1;
        if (s != null) setSelected(s.with(s.family(), lv, va, s.towers(), s.gate()));
        else {
            level = lv;
            variant = va;
        }
    }

    /** R: the other side out (straights and gates turned 180°), for the selected segment or the next ones. */
    static void toggleFlip() {
        if (edit && sel.size() > 1) {
            List<Plan.Line> ls = new ArrayList<>(PlanView.lines);
            for (int i : sel) if (i < ls.size() && !PlanView.locked(ls.get(i))) ls.set(i, ls.get(i).withFlip(!ls.get(i).flip()));
            if (!ls.equals(PlanView.lines)) checkpoint();
            PlanView.setLines(ls);
            return;
        }
        Plan.Line s = PlanView.selectedLine();
        if (s != null) setSelected(s.withFlip(!s.flip()));
        else if (!chain.isEmpty() && wall()) {
            // Drawing: the chain so far and its next segments turn to the other side, and stay as the player set them.
            boolean f = !chain.get(chain.size() - 1).flip();
            List<Plan.Line> ls = new ArrayList<>(PlanView.lines);
            for (int k = 0; k < chain.size(); k++) {
                int i = ls.indexOf(chain.get(k));
                if (i < 0 || PlanView.locked(ls.get(i))) continue;
                ls.set(i, ls.get(i).withFlip(f));
                chain.set(k, ls.get(i));
            }
            checkpoint();
            PlanView.setLines(ls);
            chainFlip = f;
        } else flip = !flip;
    }

    /** An option change on the selected segment (undoable; none when it changes nothing). */
    private static void setSelected(Plan.Line n) {
        Plan.Line s = PlanView.selectedLine();
        if (s == null || n.equals(s) || PlanView.locked(s)) return;
        checkpoint();
        PlanView.setLine(n);
    }

    /** Height mode: follow the ground, flat per segment, flat per chain, smooth. */
    // Follow ground with slopes for the next segments (the height picker's option after Follow ground).
    static boolean slopes;

    /**
     * Steps the height picker: Follow ground, Follow ground (slopes), Flat, Flat chain, Smooth. The slopes option is
     * refused with a flash (and skipped) when the set has no slope piece that fits its straights.
     */
    static void cycleHeight(int d) {
        Plan.Line s = PlanView.selectedLine();
        int mode = s != null ? s.height() : heightMode;
        boolean sl = (s != null ? s.slopes() : slopes) && mode == Plan.FOLLOW;
        // Picker positions: 0 Follow, 1 Follow (slopes), 2 Flat, 3 Chain, 4 Smooth.
        int pos = mode == Plan.FOLLOW ? sl ? 1 : 0 : mode == Plan.FLAT ? 2 : mode == Plan.CHAIN ? 3 : 4;
        pos = Math.floorMod(pos + d, 5);
        if (pos == 1) {
            String why = PieceCatalog.slopesMissing(s != null ? s.pack() : PlannerScreen.pack(), s != null ? s.family() : family());
            if (why != null) {
                flash = why;
                flashUntil = System.currentTimeMillis() + 2500;
                pos = Math.floorMod(pos + d, 5);
            }
        }
        int m = pos <= 1 ? Plan.FOLLOW : pos == 2 ? Plan.FLAT : pos == 3 ? Plan.CHAIN : Plan.SMOOTH;
        if (s != null) setSelected(s.withHeight(m, s.dy(), m == Plan.CHAIN ? s.base() : Plan.NO_BASE).withSlopes(pos == 1));
        else {
            heightMode = m;
            slopes = pos == 1;
            chainBase = Plan.NO_BASE;
        }
    }

    // Shift / Ctrl + wheel on a hovered planned segment: the pure accumulator, and what the "Y 72 (+3)" label under the cursor reads.
    private static final com.volcanicmg.mccitybuilder.planner.ScrollStep wheel = new com.volcanicmg.mccitybuilder.planner.ScrollStep();
    private static long stepUntil;
    private static String stepKey = "", stepTarget = "";
    private static boolean stepWhole;
    private static int stepLine = -1;

    /**
     * Shift + wheel raises / lowers the hovered planned segment (its height offset, like PgUp / PgDn); Ctrl + wheel just
     * the hovered piece, one block per step (a notch has to gather, at most one step per 120 ms; at most 16 blocks from
     * its layout height). Steps within half a second are one undo step. Joints are not stepped: they stand level with
     * the pieces next to them (and rise to the highest), so raise those. Built segments never move.
     *
     * @param whole true for the whole segment (Shift), false for the hovered piece (Ctrl)
     * @return true when the wheel was used here (a segment is hovered, even if nothing moved yet), false to leave it to the camera
     */
    static boolean scrollStep(double delta, boolean whole) {
        if (!active() || start != null || dragging() || lifted != null || RouteView.on || hoverLine < 0 || hoverLine >= PlanView.lines.size()) return false;
        Plan.Line l = PlanView.lines.get(hoverLine);
        long now = System.currentTimeMillis();
        if (PlanView.locked(l)) {
            flash = "mccitybuilder.line.step_built";
            flashUntil = now + 1500;
            return true;
        }
        PieceCatalog.Placed p = hoverPiece;
        // Another segment or piece under the cursor: nothing gathered or merged carries over.
        String target = hoverLine + (whole ? "|whole" : "|" + (p == null ? "-" : Plan.pieceKey(l, p.box()[0], p.box()[1])));
        if (!target.equals(stepTarget)) {
            wheel.reset();
            stepTarget = target;
        }
        // A piece still loading: nothing to step yet, nothing to say.
        if (!whole && p == null) return true;
        boolean fresh = wheel.newGesture(now);
        int d = wheel.feed(delta, now);
        if (d == 0) return true;
        if (!whole && p.joint()) {
            flash = "mccitybuilder.line.step_joint";
            flashUntil = now + 2000;
            return true;
        }
        // A slope bridges the straights' levels: stepping it would open a step at one end.
        if (!whole && p.role() == com.volcanicmg.mccitybuilder.planner.PieceSets.Role.SLOPE) {
            flash = "mccitybuilder.line.step_slope";
            flashUntil = now + 2000;
            return true;
        }
        if (fresh) checkpoint();
        PlanView.holdSave(600);
        stepLine = hoverLine;
        stepWhole = whole;
        stepUntil = now + 1800;
        if (p != null) stepKey = Plan.pieceKey(l, p.box()[0], p.box()[1]);
        if (whole) PlanView.replaceLine(l, l.withHeight(l.height(), com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(l.dy(), d, 0), l.base()));
        else {
            java.util.Map<String, Integer> m = new java.util.HashMap<>(PlanView.pieceDy);
            int next = com.volcanicmg.mccitybuilder.planner.ScrollStep.clamp(m.getOrDefault(stepKey, 0), d, 0);
            if (next == 0) m.remove(stepKey);
            else m.put(stepKey, next);
            PlanView.setPieceDy(m);
        }
        return true;
    }

    /** @return "Y 72 (+3)" for the segment or piece just stepped (its level now, the step), or null once it fades */
    static String stepText() {
        if (System.currentTimeMillis() > stepUntil || stepLine < 0 || stepLine >= PlanView.lines.size() || stepLine >= PlanView.linePieces.size()) return null;
        int level = Integer.MIN_VALUE;
        // The piece stepped (Ctrl), else the segment's flat level or its first straight.
        for (PieceCatalog.Placed q : PlanView.linePieces.get(stepLine)) {
            if (q.joint()) continue;
            if (!stepWhole && Plan.pieceKey(PlanView.lines.get(stepLine), q.box()[0], q.box()[1]).equals(stepKey)) level = q.level();
            else if (stepWhole && level == Integer.MIN_VALUE) level = q.level();
        }
        if (stepWhole && stepLine < PlanView.lineHeights.size() && PlanView.lineHeights.get(stepLine)[0] != Integer.MIN_VALUE) level = PlanView.lineHeights.get(stepLine)[0];
        int by = stepWhole ? PlanView.lines.get(stepLine).dy() : PlanView.pieceDy.getOrDefault(stepKey, 0);
        if (level == Integer.MIN_VALUE) return null;
        return net.minecraft.network.chat.Component.translatable("mccitybuilder.line.height.y", level, (by >= 0 ? "+" : "") + by).getString();
    }

    /** PgUp / PgDn: raise or lower (blocks added to the mode's height). */
    static void raise(int d) {
        Plan.Line s = PlanView.selectedLine();
        if (s != null) setSelected(s.withHeight(s.height(), Math.max(-64, Math.min(64, s.dy() + d)), s.base()));
        else dy = Math.max(-64, Math.min(64, dy + d));
    }

    /**
     * @return the planned segments Fill gaps acts on: the selection (edit mode), else the selected segment, else every
     * one of the tool's segments; of those, the unbuilt ones leaving cells uncovered and not filling yet
     */
    static List<Integer> fillTargets() {
        List<Integer> from = new ArrayList<>(edit && !sel.isEmpty() ? sel : PlanView.selectedLine >= 0 ? List.of(PlanView.selectedLine) : List.of());
        if (from.isEmpty()) for (int i = 0; i < PlanView.lines.size(); i++) if (PlanView.lines.get(i).tool().equals(tool)) from.add(i);
        List<Integer> out = new ArrayList<>();
        for (int i : from)
            if (i < PlanView.lines.size() && i < PlanView.lineShort.size() && PlanView.lineShort.get(i) > 0 && !PlanView.locked(PlanView.lines.get(i))
                    && !PlanView.lines.get(i).fill()) out.add(i);
        return out;
    }

    /**
     * Fill gaps: the targets ({@link #fillTargets}) close their uncovered cells with a straight cropped to exactly
     * those cells (the line's fill flag; one undo step). A run whose gap can't close that way (its pieces failed to
     * load) stays as it was, and the hint says how many.
     *
     * @return false when there was nothing to fill
     */
    static boolean fillGaps() {
        List<Integer> at = fillTargets();
        if (at.isEmpty()) return false;
        List<Plan.Line> ls = new ArrayList<>(PlanView.lines);
        for (int i : at) ls.set(i, ls.get(i).withFill(true));
        PieceCatalog.Layout lay = PieceCatalog.layout(ls, PlanView.jointTypes);
        int stuck = 0;
        for (int i : at)
            if (lay.shortened().get(i) > 0) {
                ls.set(i, ls.get(i).withFill(false));
                stuck++;
            }
        flash = stuck == 0 ? "mccitybuilder.line.filled" : "mccitybuilder.line.fill_stuck";
        flashArg = stuck == 0 ? at.size() : stuck;
        flashUntil = System.currentTimeMillis() + 3000;
        if (stuck == at.size()) {
            // The trial layout left PieceCatalog's per-layout state behind: lay the plan out again.
            PlanView.relayout();
            return true;
        }
        checkpoint();
        for (int k = 0; k < chain.size(); k++) {
            int ci = PlanView.lines.indexOf(chain.get(k));
            if (ci >= 0) chain.set(k, ls.get(ci));
        }
        PlanView.setLines(ls);
        return true;
    }

    /** @return true when the segment under the cursor is built (or on its way): right-click never removes it */
    static boolean hoverBuilt() {
        return hoverLine >= 0 && hoverLine < PlanView.lines.size() && PlanView.locked(PlanView.lines.get(hoverLine));
    }

    /**
     * Del / right-click (planned segments only) / Remove: deletes the hovered planned segment (or the selected one); Undo brings it back.
     *
     * @return false when there was none
     */
    static boolean removeHovered() {
        List<Integer> which = edit && !sel.isEmpty() ? new ArrayList<>(sel)
                : List.of(hoverLine >= 0 && hoverLine < PlanView.lines.size() ? hoverLine : PlanView.selectedLine);
        List<Plan.Line> gone = new ArrayList<>();
        for (int i : which) if (i >= 0 && i < PlanView.lines.size()) gone.add(PlanView.lines.get(i));
        if (gone.isEmpty()) return false;
        // Built records: with the server part their pieces are taken down too (creative: matching blocks removed at
        // once; survival: a builder's REMOVE order per piece, which clears whatever stands where its blocks are).
        checkpoint();
        int sent = 0;
        for (Plan.Line l : gone) if (l.built() && PlanView.sendRemoval(l)) sent++;
        if (sent > 0) {
            flash = Planner.creative() ? "mccitybuilder.line.built_deleted" : "mccitybuilder.line.built_remove_ordered";
            flashArg = sent;
            flashUntil = System.currentTimeMillis() + 4000;
        }
        List<Plan.Line> keep = new ArrayList<>(PlanView.lines);
        keep.removeAll(gone);
        PlanView.setLines(keep);
        select(List.of(), false);
        PlanView.selectedLine = -1;
        hoverLine = -1;
        endChain();
        return true;
    }

    // A perpendicular wall's free end the live run passes: the run is split there on the click (a T).
    static int[] teeCell;

    private static long clearArmed;

    /** @return how much of Clear's confirm window is left (1 just armed, 0 not armed) */
    static float clearArm() {
        long left = clearArmed - System.currentTimeMillis();
        return left <= 0 ? 0 : left / 3000f;
    }

    /**
     * The tool's Clear: removes its planned segments (built and in-flight ones stay; huts, decorations and the other
     * tool's segments are untouched). The first click arms it for 3 s; Undo brings them all back.
     */
    static void clearTool() {
        List<Plan.Line> keep = Plan.clearTool(PlanView.lines, tool, PlanView::locked);
        int n = PlanView.lines.size() - keep.size();
        if (n == 0) return;
        long now = System.currentTimeMillis();
        if (now > clearArmed) {
            clearArmed = now + 3000;
            flash = "mccitybuilder.line.clear_confirm." + tool;
            flashArg = n;
            flashUntil = clearArmed;
            return;
        }
        clearArmed = 0;
        checkpoint();
        endChain();
        select(List.of(), false);
        PlanView.setLines(keep);
        // What stays and why: built records (Remove deletes them) and segments on their way to the server.
        int kept = 0;
        for (Plan.Line l : keep) if (l.tool().equals(tool)) kept++;
        flash = kept > 0 ? "mccitybuilder.line.cleared_kept." + tool : "mccitybuilder.line.cleared";
        flashArg = kept > 0 ? kept : n;
        flashUntil = now + 1500;
    }

    /** Gate in the selected wall segment, or in the next one drawn. */
    static void toggleGate() {
        Plan.Line s = PlanView.selectedLine();
        if (s != null && s.isWall()) setSelected(s.with(s.family(), s.level(), s.variant(), s.towers(), !s.gate()));
        else if (s == null && wall()) gate = !gate;
    }

    /** @return the summed block count of placed pieces (their material cost in blocks) */
    static int cost(List<PieceCatalog.Placed> ps) {
        int n = 0;
        for (PieceCatalog.Placed p : ps) n += p.blocks();
        return n;
    }

    /** The live pieces' outlines (green, red where they conflict), the uncovered gap (amber), the chain start (white). */
    static void renderWorld(PoseStack pose, VertexConsumer lines) {
        if (!active()) return;
        if (edit) {
            renderEdit(pose, lines);
            return;
        }
        PlanView.outline(pose, lines, live, liveBad, false);
        if (RouteView.on) {
            RouteView.renderWorld(pose, lines);
            PlanView.floating(pose, lines, live);
            return;
        }
        if (liveGap != null) PlanView.gap(pose, lines, liveGap, live.isEmpty() ? groundY(liveGap[0], liveGap[1]) : PlanView.gapY(live, liveGap));
        if (liveSteep != null) PlanView.gap(pose, lines, liveSteep, liveSteep[4]);
        // The cursor's placement box: where a click starts (on the snapped cell when snapped).
        int[] c = start != null ? start : hover;
        drawnBox = c == null ? null : c.clone();
        if (c != null) {
            int y = groundY(c[0], c[1]);
            LevelRenderer.renderLineBox(pose, lines, c[0], y, c[1], c[0] + 1, y + 0.4, c[1] + 1, 1f, 1f, 1f, 1f);
        }
        // Drawing with a snap on: the same white box sits on the snapped cell (where the click will end the segment), not left to the live outline alone.
        // (A chain corner whose last segment grows: the click lands one growth further, as aim() and drop() move it.)
        drawnEndBox = start != null && end != null && snap != null && !(end[0] == start[0] && end[1] == start[1])
                ? grow != null && connect == null ? new int[]{end[0] + grow[0], end[1] + grow[1]} : end.clone() : null;
        if (drawnEndBox != null) {
            int y = groundY(drawnEndBox[0], drawnEndBox[1]);
            LevelRenderer.renderLineBox(pose, lines, drawnEndBox[0], y, drawnEndBox[1], drawnEndBox[0] + 1, y + 0.4, drawnEndBox[1] + 1, 1f, 1f, 1f, 1f);
        }
        // An open end the cursor is nearing: faint, so it's clear where to aim for a connect.
        if (connectHint != null && start != null) {
            int y = groundY(connectHint[0], connectHint[1]);
            LevelRenderer.renderLineBox(pose, lines, connectHint[0] + 0.1, y, connectHint[1] + 0.1, connectHint[0] + 0.9, y + 1, connectHint[1] + 0.9, 0.3f, 0.9f, 1f, 0.45f);
        }
        if (guide != null) segment(pose, lines, guide[0] + 0.5f, guide[1] + 0.5f, guide[2] + 0.5f, guide[3] + 0.5f, groundY(guide[0], guide[1]) + 1, 0.6f);
        renderSnap(pose, lines);
        EndMarkers.render(pose, lines);
        PlanView.floating(pose, lines, live);
    }

    /**
     * What the cursor snaps to (cyan): a marker on the snapped cell and a thin line from the cursor to it; the target
     * outlined: the joint piece there (joint / tower / a moved end), the segment a T splits, and seam ticks along the run
     * for a length snapped to whole pieces.
     */
    private static void renderSnap(PoseStack pose, VertexConsumer lines) {
        // Intersections the drop will make: their cells.
        for (int[] x : liveCross) {
            int y = groundY(x[0], x[1]);
            LevelRenderer.renderLineBox(pose, lines, x[0] - 0.4, y, x[1] - 0.4, x[0] + 1.4, y + 1.2, x[1] + 1.4, 0.3f, 0.9f, 1f, 1f);
        }
        int[] c = start == null ? hover : end;
        if (snap == null || c == null) return;
        // A T's open side (a segment drawn out of it makes a cross): a short cyan line that way.
        java.util.Set<Integer> arms = Plan.arms(PlanView.lines, c);
        if (arms.size() == 3)
            for (int d = 0; d < 4; d++)
                if (!arms.contains(d)) {
                    int[] v = {d == 0 ? 1 : d == 2 ? -1 : 0, d == 1 ? 1 : d == 3 ? -1 : 0};
                    float gy = groundY(c[0], c[1]) + 1.2f, cx0 = c[0] + 0.5f, cz0 = c[1] + 0.5f;
                    segment(pose, lines, cx0, cz0, cx0 + v[0] * 4, cz0 + v[1] * 4, gy, 1f);
                    segment(pose, lines, cx0 + v[0] * 4, cz0 + v[1] * 4, cx0 + v[0] * 3 + v[1] * 0.6f, cz0 + v[1] * 3 + v[0] * 0.6f, gy, 1f);
                    segment(pose, lines, cx0 + v[0] * 4, cz0 + v[1] * 4, cx0 + v[0] * 3 - v[1] * 0.6f, cz0 + v[1] * 3 - v[0] * 0.6f, gy, 1f);
                }
        // The snap shows as its result (the live ghost snapped into place), not as a marker of its own.
        switch (snap) {
            case "joint", "end", "tower", "join_moved" -> {
                List<PieceCatalog.Placed> js = new ArrayList<>();
                for (List<PieceCatalog.Placed> ps : PlanView.linePieces) for (PieceCatalog.Placed p : ps) if (p.joint() && covers(p.box(), c)) js.add(p);
                for (PieceCatalog.Placed p : live) if (p.joint() && covers(p.box(), c) && !js.contains(p)) js.add(p);
                List<Boolean> no = new ArrayList<>(java.util.Collections.nCopies(js.size(), false));
                PlanView.outline(pose, lines, js, no, false, 0.3f, 0.9f, 1f, 1f);
            }
            case "tee", "tee_end", "piece" -> {
                for (Plan.Line l : PlanView.lines)
                    if (onLine(l, c) && !(l.x0() == l.x1() && l.z0() == l.z1()))
                        segment(pose, lines, l.x0() + 0.5f, l.z0() + 0.5f, l.x1() + 0.5f, l.z1() + 0.5f, groundY(l.x0(), l.z0()) + 1.5f, 1f);
            }
            case "pieces" -> {
                // A tick at every seam of the live run's pieces.
                for (PieceCatalog.Placed p : live) {
                    if (p.joint()) continue;
                    int[] b = p.box();
                    int ty = p.anchor().getY();
                    for (int[] k : new int[][]{{b[0], b[1]}, {b[2] + 1, b[3] + 1}})
                        LevelRenderer.renderLineBox(pose, lines, k[0] - 0.05, ty, k[1] - 0.05, k[0] + 0.05, ty + 2.5, k[1] + 0.05, 0.3f, 0.9f, 1f, 1f);
                }
            }
            default -> {
            }
        }
    }

    /** A thin cyan line on the ground from (x0, z0) to (x1, z1) at height y. */
    static void segment(PoseStack pose, VertexConsumer lines, float x0, float z0, float x1, float z1, float y, float alpha) {
        var m = pose.last();
        float dx = x1 - x0, dz = z1 - z0, n = (float) Math.max(1e-4, Math.sqrt(dx * dx + dz * dz));
        lines.addVertex(m, x0, y, z0).setColor(0.3f, 0.9f, 1f, alpha).setNormal(m, dx / n, 0, dz / n);
        lines.addVertex(m, x1, y, z1).setColor(0.3f, 0.9f, 1f, alpha).setNormal(m, dx / n, 0, dz / n);
    }

    /** Edit mode: the hovered / selected joint, the selected segment's end handles, and a drag's outcome (cyan). */
    private static void renderEdit(PoseStack pose, VertexConsumer lines) {
        for (int[] j : new int[][]{hoverJoint, selectedJoint}) {
            if (j == null) continue;
            boolean sel = j == selectedJoint;
            int y = groundY(j[0], j[1]);
            LevelRenderer.renderLineBox(pose, lines, j[0] - 0.2, y, j[1] - 0.2, j[0] + 1.2, y + 2.5, j[1] + 1.2, sel ? 1f : 0.3f, sel ? 1f : 0.9f, 1f, 1f);
        }
        Plan.Line s = PlanView.selectedLine();
        if (s != null)
            for (int[] e : s.ends()) {
                int y = groundY(e[0], e[1]);
                LevelRenderer.renderLineBox(pose, lines, e[0] + 0.1, y, e[1] + 0.1, e[0] + 0.9, y + 1.5, e[1] + 0.9, 0.3f, 0.9f, 1f, 1f);
            }
        if (dragPreview != null)
            for (Plan.Line l : dragPreview) {
                int y = groundY(l.x0(), l.z0()) + 1;
                LevelRenderer.renderLineBox(pose, lines, Math.min(l.x0(), l.x1()), y, Math.min(l.z0(), l.z1()), Math.max(l.x0(), l.x1()) + 1, y + 0.3,
                        Math.max(l.z0(), l.z1()) + 1, 0.3f, 0.9f, 1f, 1f);
            }
    }

    static int groundY(int x, int z) {
        Integer g = Planner.groundAt(x, z);
        return g == null ? 64 : g;
    }

    /** @return the piece the next segments are built from (or the selected segment's): its main straight, or null */
    static PieceSets.Piece current() {
        Plan.Line s = PlanView.selectedLine();
        if (s != null) return PieceCatalog.primary(s, 0);
        if (!active() || family() == null) return null;
        return PieceCatalog.primary(next(new int[]{0, 0}, new int[]{0, 0}), 0);
    }

    /** @return the role groups of the family used by the panel's level / variant picker: {max, levels?1:0} */
    static int[] levelInfo() {
        Plan.Line s = PlanView.selectedLine();
        String pack = s != null ? s.pack() : PlannerScreen.pack(), fam = s != null ? s.family() : family();
        PieceSets.Family f = PieceCatalog.familyOf(pack, fam);
        if (f == null) return new int[]{1, 1};
        List<PieceSets.Group> st = PieceCatalog.groups(pack, f, PieceSets.Role.STRAIGHT);
        if (st.isEmpty()) return new int[]{1, 1};
        PieceSets.Group g = st.get(0);
        return g.levels() ? new int[]{g.pieces().get(g.pieces().size() - 1).number(), 1} : new int[]{g.pieces().size(), 0};
    }
}
