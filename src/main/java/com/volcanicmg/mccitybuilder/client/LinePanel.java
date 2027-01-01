package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.planner.JointCount;
import com.volcanicmg.mccitybuilder.planner.LineHelp;
import com.volcanicmg.mccitybuilder.planner.Materials;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.CursorLabels.*;
import static com.volcanicmg.mccitybuilder.client.PalettePanel.*;
import static com.volcanicmg.mccitybuilder.client.QueuePanel.*;
import static com.volcanicmg.mccitybuilder.client.SelectionPanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * The road / wall tool panel: its size tiers, header, option rows and the blocks it lays out.
 */
final class LinePanel {
    private final PlannerScreen ui;

    LinePanel(PlannerScreen ui) {
        this.ui = ui;
    }

    /**
     * The road / wall panel, in three sections: PIECES (set, level or variant, a 3D preview of the selected piece type
     * with piece-type tiles under it, and a Gate toggle for walls), SHAPE (height, joints, Flip, Fill gaps and the
     * segment's numbers) and BUILD (mode, builder, Undo / Remove / Clear / Done / Build). A Pieces button beside the
     * help one opens the {@link #piecesPanel}. Edit mode adds the Picks row.
     */
    void linePanel(GuiGraphics g, int mx, int my) {
        lit = true;
        // This panel is drawn over the queue panel when they overlap: its hits (and a blocker over it) go first.
        List<Hit> earlier = new ArrayList<>(ui.hits);
        ui.hits.clear();
        // Over the palette on a narrow screen (its item icons draw at z 150); the panel stays wholly on screen.
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        try {
            linePanelBody(g, mx, my);
        } finally {
            g.pose().popPose();
            lit = false;
            pickGap = 4;
            if (lineBlock != null) ui.hits.add(lineBlock);
            ui.hits.addAll(earlier);
        }
    }

    // Set while the line / Pieces panels draw: their pickers use white shadowed arrows like vanilla buttons, a row gap of pickGap.
    boolean lit;
    int pickGap = 4;
    // The layout tier of this frame (see layout()): 0 full ... 3 tightest.
    int tier;
    /** The last line panel layout {x, y, w, h, queue bottom, preview height, tier} (the dev bridge reads it). */
    static int[] layoutDbg = new int[7];

    // Extra height of the info line this frame: a second line when it carries a hint (steepHint).
    static int infoExtra;

    /**
     * @return the too-steep hint the info line shows (the selected segment's, else the live one's while drawing), or
     * null; route status and build progress take the line over
     */
    static String steepHint(Plan.Line sel) {
        // A refused route says why on two lines, like a too-steep segment.
        if (RouteView.on && RouteView.phase == RouteView.Phase.FAILED && PlanCommit.progress() == null) return RouteView.status().getString();
        if (RouteView.on || PlanCommit.progress() != null) return null;
        boolean steep;
        if (sel != null) steep = PlanView.selectedLine < PlanView.lineSteep.size() && PlanView.lineSteep.get(PlanView.selectedLine) != null;
        else steep = !LineEdit.edit && LineView.hoverLine < 0 && LineView.start != null && LineView.liveSteep != null;
        if (!steep) return null;
        return Component.translatable((sel != null ? sel.followSlopes() : LineOptions.slopes) ? "mccitybuilder.line.too_steep_slopes" : "mccitybuilder.line.too_steep").getString();
    }

    /** The line panel's layout, decided once per frame: its tier of chrome, preview height (0 = none) and panel height. */
    record Lay(int tier, int ph, int h) {
    }

    /**
     * @return the panel's height without the preview at a tier: 0 full, 1 captions shrink to a gap, 2 tighter rows, 3 no
     * info line with Height / Joints and Mode / Builder sharing rows and Raise beside the buttons, 4 the Picks row joins the Edit row, the wall's Gate
     * is a toggle at the end of the tiles and the level picker shares the set's row
     */
    static int baseH(int t, boolean picks, boolean lvl, boolean wall, boolean pickMode, boolean pickBuilder) {
        int gb = t < 2 ? 4 : 2, row = 16 + gb, bt = 20 + gb, cap = t == 0 ? 12 : 4, info = t == 0 ? 16 + infoExtra : t < 3 ? 12 + infoExtra : 0;
        return 2 * PAD + 2 * bt + (picks && t < 4 ? bt : 0) + cap + row + (lvl && t < 4 ? row : 0) + 22 + gb + (wall && t < 4 ? bt : 0) + cap + (t < 3 ? 3 * row : row) + bt + info + cap
                + (t >= 3 && pickMode && pickBuilder ? row : (pickMode ? row : 0) + (pickBuilder ? row : 0)) + (MaterialsView.shown() ? MAT_ROW : 0) + 20;
    }

    /**
     * Picks the tier and preview height for {@code avail} units: the info line (tiers 0-2) is kept before anything
     * else goes, so tiers 0-2 take a preview of 60 and then 48, then tiers 3-4 likewise; with no room for a preview
     * the lightest tier of 3-4 that fits without one (else tier 4).
     */
    static Lay layout(int avail, boolean picks, boolean lvl, boolean wall, boolean pickMode, boolean pickBuilder) {
        int[][] passes = {{0, 2, 60}, {0, 2, 48}, {3, 4, 60}, {3, 4, 48}};
        for (int[] p : passes)
            for (int t = p[0]; t <= p[1]; t++) {
                int gb = t < 2 ? 4 : 2, base = baseH(t, picks, lvl, wall, pickMode, pickBuilder), ph = Math.min(100, avail - base - gb);
                if (ph >= p[2]) return new Lay(t, ph, base + ph + gb);
            }
        for (int t = 3; t <= 4; t++) {
            int base = baseH(t, picks, lvl, wall, pickMode, pickBuilder);
            if (base <= avail || t == 4) return new Lay(t, 0, base);
        }
        return null;
    }

    private void raiseAnchors(int x, int y, int w) {
        anchor("raise_down", x, y, 16, 16);
        anchor("raise_up", x + w - 16, y, 16, 16);
    }

    /** @return the large preview window's box */
    int[] bigRect() {
        int bw = Math.min(ui.width - 40, 320), bh = Math.min(ui.height - 60, 260);
        return new int[]{(ui.width - bw) / 2, (ui.height - bh) / 2, bw, bh};
    }

    /** @return whether a tooltip for a control at the mouse is hidden by a panel drawn above it (the large preview; the Pieces panel for line-panel controls) */
    boolean covered(int mx, int my, boolean fromPieces) {
        if (bigDrawnPrev != null) {
            int[] b = bigDrawnPrev;
            if (mx >= b[0] && mx < b[0] + b[2] && my >= b[1] && my < b[1] + b[3]) return true;
        }
        return !fromPieces && piecesBox != null && mx >= piecesBox[0] && mx < piecesBox[0] + piecesBox[2] && my >= piecesBox[1] && my < piecesBox[1] + piecesBox[3];
    }

    // The Pieces panel's box this frame (drawn after the line panel), or null; the large preview window as drawn this / last frame, or null.
    int[] piecesBox, bigDrawn, bigDrawnPrev;
    // The line panel's and the large preview's blocker hits this frame (the card they own may be dragged).
    Hit lineBlock, bigBlock;

    /** A hit that takes the click and stops hover tooltips reaching what is under it. */
    static final Runnable BLOCK = () -> {
    };

    /**
     * The pieces a line's set uses per role at its level / variant: one per group (a single group except for
     * straights). A role's list is empty exactly when its group list is, so tiles and the Pieces panel agree.
     */
    static Map<PieceSets.Role, List<PieceSets.Piece>> rolePieces(String pk, PieceSets.Family f, Plan.Line l) {
        Map<PieceSets.Role, List<PieceSets.Piece>> per = new java.util.EnumMap<>(PieceSets.Role.class);
        if (f == null) return per;
        for (PieceSets.Role r : PieceSets.BROWSE) {
            List<PieceSets.Piece> ps = new ArrayList<>();
            for (PieceSets.Group g : PieceCatalogSetup.groups(pk, f, r)) {
                ps.add(g.pick(g.levels() ? l.level() : Math.max(0, l.variant()), 0));
                if (r != PieceSets.Role.STRAIGHT) break;
            }
            per.put(r, ps);
        }
        return per;
    }

    void linePanelBody(GuiGraphics g, int mx, int my) {
        ui.stackTop = ui.height - 4;
        ui.piecesPanel.cardBox = null;
        ui.piecesPanel.tip3d = null;
        tip3dText = "";
        piecesBox = null;
        ui.singlePicker.singleBox = null;
        ui.rolePicker.roleBox = null;
        ui.materialsPanel.matListBox = null;
        ui.materialsPanel.matBlock = null;
        bigDrawnPrev = bigDrawn;
        bigDrawn = null;
        lineBlock = bigBlock = null;
        if (PlannerScreen.panelsHidden()) {
            ui.linePanelBox = null;
            return;
        }
        // The Single piece tool lives with the road / wall tool (and not while a segment is selected or edited).
        if (singleOpen && (!LineView.active() || LineEdit.edit || PlanLines.selectedLine() != null)) closeSingle();
        if (!LineView.active() && PlanLines.selectedLine() == null) {
            editorOpen = false;
            // Open from the plan panel's button: that panel shows it.
            if (!PlanView.on) MaterialsView.open = false;
            ui.piecesPanel.bigPreview = false;
            return;
        }
        MaterialsView.poll();
        Plan.Line sel = PlanLines.selectedLine();
        String tool = sel != null ? sel.tool() : LineView.tool, pk = sel != null ? sel.pack() : pack();
        String status = sel != null ? null : LineView.status();
        String fam = sel != null ? sel.family() : status == null ? LineView.family() : null;
        boolean wall = "wall".equals(tool), pickBuilder = !Planner.instant(), pickMode = Planner.creative(), picks = LineEdit.edit;
        int[] li = LineView.levelInfo();
        boolean lvl = li[0] > 1;
        // How many of the family's joints don't fit (worked out a case per frame, cached): the badge and Fix joints (N).
        PieceSets.Family jf = status == null && fam != null ? PieceCatalog.familyOf(pk, fam) : null;
        JointCount.Result jc = jf == null ? null : JointCheck.of(pk, jf.tool() + ":" + jf.key(), sel != null ? sel.level() : LineView.level);
        // Layout, once: the room under the queue panel (and above the plan panel when it shows).
        int reserve = PlanView.on ? planPanelH() + 4 : 0;
        String hint = steepHint(sel);
        infoExtra = hint != null ? 10 : 0;
        Lay lay = layout(ui.height - 4 - (ui.queuePanel.queueBottom + 4) - reserve, picks, lvl, wall, pickMode, pickBuilder);
        tier = lay.tier();
        int gb = tier < 2 ? 4 : 2, ph = lay.ph();
        pickGap = gb;
        int w = 230, h = status != null ? 40 : lay.h(), x = Math.max(4, Math.min(Math.max(4 + PALETTE_W + 4, ui.width - 4 - ui.guideCoach.guideRoom() - 4 - w), ui.width - 4 - w));
        // Under the queue panel when it fits; else bottom-anchored over it (its hits come first below), never off the screen.
        int y = ui.height - h - 4 >= ui.queuePanel.queueBottom + 4 ? ui.height - h - 4 : Math.max(4, ui.height - h - 4);
        if (ph == 0) ui.piecesPanel.bigPreview = false;
        if (status == null) layoutDbg = new int[]{x, y, w, h, ui.queuePanel.queueBottom, ph, tier};
        ui.stackTop = y - 4;
        ui.panels.add(new int[]{x, y, w, h});
        ui.linePanelBox = new int[]{x, y, w, h};
        lineBlock = new Hit(x, y, w, h, BLOCK, null);
        int rs = Math.max(18, Math.min(22, (ui.height - 8 - PIECES_FIXED) / EDIT_ROLES.length)), eh = PIECES_FIXED + EDIT_ROLES.length * rs;
        // One side panel at a time: Materials, else Pieces.
        boolean matOn = MaterialsView.open && MaterialsView.shown() && status == null;
        int mh = ui.materialsPanel.matHeight();
        if (matOn) piecesBox = new int[]{Math.max(4, x - 4 - w), Math.max(4, Math.min(y + h - mh, ui.height - 4 - mh)), w, mh};
        else if (editorOpen && fam != null && status == null) piecesBox = new int[]{Math.max(4, x - 4 - w), Math.max(4, Math.min(y + h - eh, ui.height - 4 - eh)), w, eh};
        else if (singleOpen && fam != null && status == null && sel == null) {
            int sh = Math.min(ui.height - 8, ui.singlePicker.singleHeight(pk, fam, w));
            piecesBox = new int[]{Math.max(4, x - 4 - w), Math.max(4, Math.min(y + h - sh, ui.height - 4 - sh)), w, sh};
        }
        VanillaUi.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - 2 * PAD, hy = y + PAD;
        PanelIcons.draw(g, "tool_" + tool, ix, hy + 2, 1, false);
        String title = Component.translatable(sel != null ? "mccitybuilder.line.selected." + tool : LineEdit.edit ? "mccitybuilder.line.edit_title." + tool : "mccitybuilder.line.hdr." + tool).getString();
        if (status != null) {
            g.drawString(ui.font(), ui.fit(title, ix + 20, hy + 5, iw - 22), ix + 20, hy + 6, VanillaUi.LABEL, false);
            g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.line.status." + status + "." + tool, pk).getString(), ix + 1, hy + 21, iw - 2), ix + 1, hy + 22, 0xFFA02020, false);
            return;
        }
        // Header: [?] the help screen, [Pieces] the pieces panel (right to left).
        String pl = Component.translatable("mccitybuilder.line.pieces").getString();
        int pw = 12 + 16 + 4 + ui.font().width(pl), px = ix + iw - pw, qx = px - 22;
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(title, qx - ix - 24), ix + 20, hy + 6, VanillaUi.LABEL, false);
        boolean overQ = mx >= qx && mx < qx + 20 && my >= hy && my < hy + 20;
        VanillaUi.button(g, qx, hy, 20, 20, false, false, overQ);
        g.drawString(ui.font(), "?", qx + 7, hy + 6, 0xFFFFFFFF, true);
        anchor("help", qx, hy, 20, 20);
        ui.hits.add(new Hit(qx, hy, 20, 20, () -> {
            click();
            ui.minecraft().setScreen(new PonderScreen());
        }, Component.translatable("mccitybuilder.help.button")));
        ui.iconButton(g, px, hy, pw, 20, "pieces", pl, editorOpen, false, mx >= px && mx < px + pw && my >= hy && my < hy + 20, 0);
        anchor("pieces", px, hy, pw, 20);
        if (jc != null && !jc.badge().isEmpty()) {
            // A small amber badge on the button's corner: the joints that don't fit.
            String bt = jc.badge();
            int bwid = ui.font().width(bt) + 6, bx0 = px + pw - bwid + 3, by0 = hy - 4;
            g.fill(bx0 - 1, by0 - 1, bx0 + bwid + 1, by0 + 11, 0xFF1C1C1C);
            g.fill(bx0, by0, bx0 + bwid, by0 + 10, 0xFFE0A020);
            g.drawString(ui.font(), bt, bx0 + 3, by0 + 1, 0xFF1C1C1C, false);
            anchor("joints_badge", bx0, by0, bwid, 10);
        }
        ui.hits.add(new Hit(px, hy, pw, 20, () -> {
            click();
            editorOpen = !editorOpen;
            roleOpen = null;
            if (editorOpen) {
                MaterialsView.open = false;
                closeSingle();
            }
        }, Component.translatable("mccitybuilder.line.pieces.tip")));
        // Edit mode: a full-width button, green while on.
        int iy = hy + 20 + gb;
        // Drawing (not editing): Edit shares its row with the Single piece tool, which opens its picker beside the panel.
        int ew = picks && tier >= 4 ? iw - 48 : picks || sel != null ? iw : (iw - 2) / 2;
        if (!picks && sel == null) {
            int sx0 = ix + ew + 2, sw0 = iw - ew - 2;
            ui.iconButton(g, sx0, iy, sw0, 20, wall ? "w_straight" : "r_straight", Component.translatable("mccitybuilder.single.btn").getString(), singleOpen, false,
                    mx >= sx0 && mx < sx0 + sw0 && my >= iy && my < iy + 20, 0);
            anchor("single", sx0, iy, sw0, 20);
            ui.hits.add(new Hit(sx0, iy, sw0, 20, () -> {
                click();
                singleOpen = !singleOpen;
                if (singleOpen) {
                    editorOpen = false;
                    MaterialsView.open = false;
                } else PlannerPlacing.stopPlacing();
            }, Component.translatable("mccitybuilder.single.btn.tip")));
        }
        ui.iconButton(g, ix, iy, ew, 20, "pencil", Component.translatable((LineEdit.edit ? "mccitybuilder.line.editing_btn." : "mccitybuilder.line.edit_btn.") + tool).getString(),
                LineEdit.edit, false, mx >= ix && mx < ix + ew && my >= iy && my < iy + 20, 0);
        anchor("edit", ix, iy, ew, 20);
        ui.hits.add(new Hit(ix, iy, ew, 20, () -> {
            click();
            LineEdit.toggleEdit();
        }, Component.translatable("mccitybuilder.line.edit.tip")));
        if (picks && tier >= 4)
            for (int i = 0; i < 2; i++) {
                // Tightest: the Picks as two small icon toggles at the end of the Edit row.
                int px2 = ix + iw - 46 + i * 24;
                boolean whole = i == 1;
                ui.iconButton(g, px2, iy, 22, 20, whole ? "tool_" + tool : "segment", "", LineEdit.wholeMode == whole, false, mx >= px2 && mx < px2 + 22 && my >= iy && my < iy + 20, 0);
                anchor(whole ? "pick_whole" : "pick_segment", px2, iy, 22, 20);
                ui.hits.add(new Hit(px2, iy, 22, 20, () -> {
                    click();
                    LineEdit.wholeMode = whole;
                }, Component.translatable(whole ? "mccitybuilder.line.pick_whole." + tool : "mccitybuilder.line.pick_segment")));
            }
        iy += 20 + gb;
        // Picks (edit mode only): what a click selects.
        if (picks && tier < 4) {
            g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.line.picks").getString(), ix + 1, iy + 5, 40), ix + 1, iy + 6, 0xFF555555, false);
            int bx = ix + 42, bw = (ix + iw - bx - 2) / 2;
            for (int i = 0; i < 2; i++) {
                int px2 = bx + i * (bw + 2);
                boolean whole = i == 1;
                ui.iconButton(g, px2, iy, bw, 20, whole ? "tool_" + tool : "segment", Component.translatable(whole ? "mccitybuilder.line.pick_whole." + tool : "mccitybuilder.line.pick_segment").getString(),
                        LineEdit.wholeMode == whole, false, mx >= px2 && mx < px2 + bw && my >= iy && my < iy + 20, 0);
                anchor(whole ? "pick_whole" : "pick_segment", px2, iy, bw, 20);
                ui.hits.add(new Hit(px2, iy, bw, 20, () -> {
                    click();
                    LineEdit.wholeMode = whole;
                }, Component.translatable("mccitybuilder.line.select.tip")));
            }
            iy += 20 + gb;
        }
        // PIECES: set, level / variant, the preview and its piece-type tiles, the wall's Gate.
        iy = ui.caption(g, ix, iy, iw, pl);
        boolean famMissing = sel != null && PieceCatalog.familyMissing(sel);
        int rowY = iy, sw = lvl && tier >= 4 ? iw * 11 / 20 : iw;
        iy = ui.picker(g, ix, iy, sw, Component.translatable(famMissing ? "mccitybuilder.line.family.missing" : "mccitybuilder.line.family",
                        fam == null ? "-" : fam.substring(fam.indexOf(':') + 1)).getString(),
                mx, my, d -> {
                    LineOptions.cycleFamily(d);
                    click();
                }, Component.translatable("mccitybuilder.line.family.tip"), () -> {
                    List<String> keys = PieceCatalog.familyKeys(pk, tool);
                    return ChooserScreen.sets(keys == null ? List.of() : keys, fam);
                });
        if (lvl) {
            int lv = sel != null ? sel.level() : LineView.level, va = sel != null ? sel.variant() : LineView.variant;
            String lvText = li[1] == 1 ? Component.translatable("mccitybuilder.line.level", Math.min(lv, li[0]), li[0]).getString()
                    : va < 0 ? Component.translatable("mccitybuilder.line.variant_random", li[0]).getString() : Component.translatable("mccitybuilder.line.variant", va + 1, li[0]).getString();
            iy = ui.picker(g, tier >= 4 ? ix + sw + 2 : ix, tier >= 4 ? rowY : iy, tier >= 4 ? iw - sw - 2 : iw, lvText, mx, my, d -> {
                LineOptions.cycleLevel(d, li[0], li[1] == 1);
                click();
            }, Component.translatable("mccitybuilder.line.level.tip"));
        }
        var line = sel != null ? sel : LineView.next(new int[]{0, 0}, new int[]{0, 0});
        var per = rolePieces(pk, fam == null ? null : PieceCatalog.familyOf(pk, fam), line);
        // The selected role must have pieces, else the first one that has.
        if (per.getOrDefault(previewRole, List.of()).isEmpty())
            for (PieceSets.Role r : tileRoles(tool, fam == null ? null : PieceCatalog.familyOf(pk, fam), pk))
                if (!per.getOrDefault(r, List.of()).isEmpty()) {
                    previewRole = r;
                    browseIndex = 0;
                    break;
                }
        // Tooltips go left of the panels: of the Pieces panel when it is open.
        int near = piecesBox != null ? piecesBox[0] : x;
        if (ph > 0) iy = ui.piecesPanel.pieceCard(g, ix, iy, iw, ph, gb, mx, my, pk, per, near);
        int tilesY = iy;
        iy = ui.piecesPanel.pieceTiles(g, ix, iy, wall && tier >= 4 ? iw - 24 : iw, gb, mx, my, tool, pk, fam, per, near);
        if (wall && tier >= 4) {
            // Tightest: the Gate toggle at the end of the tile row.
            int gx = ix + iw - 22;
            ui.iconButton(g, gx, tilesY, 22, 22, "gate", "", sel != null ? sel.gate() : LineView.gate, false, mx >= gx && mx < gx + 22 && my >= tilesY && my < tilesY + 22, 0);
            anchor("gate", gx, tilesY, 22, 22);
            ui.hits.add(new Hit(gx, tilesY, 22, 22, () -> {
                click();
                LineActions.toggleGate();
            }, Component.translatable("mccitybuilder.line.gate.tip")));
        } else if (wall) {
            boolean gateOn = sel != null ? sel.gate() : LineView.gate;
            ui.iconButton(g, ix, iy, iw, 20, "gate", Component.translatable("mccitybuilder.line.gate").getString(), gateOn, false, mx >= ix && mx < ix + iw && my >= iy && my < iy + 20, 0);
            anchor("gate", ix, iy, iw, 20);
            ui.hits.add(new Hit(ix, iy, iw, 20, () -> {
                click();
                LineActions.toggleGate();
            }, Component.translatable("mccitybuilder.line.gate.tip")));
            iy += 20 + gb;
        }
        // SHAPE: height and joints, Flip and Fill gaps side by side, then the segment's numbers.
        iy = ui.caption(g, ix, iy, iw, Component.translatable("mccitybuilder.line.sec.shape").getString());
        int mode = sel != null ? sel.height() : LineView.heightMode, hdy = sel != null ? sel.dy() : LineView.dy;
        int flatY = sel != null ? selectedFlatY() : LineView.liveY;
        // Follow ground (slopes): greyed, its tooltip saying why, when the set's slopes can't be used.
        boolean slopesOn = (sel != null ? sel.slopes() : LineOptions.slopes) && mode == Plan.FOLLOW;
        String slopesWhy = slopesOn ? PieceCatalogPick.slopesMissing(pk, fam) : null;
        Component hTip = Component.translatable(slopesWhy != null ? slopesWhy : slopesOn ? "mccitybuilder.line.height.slopes.tip" : "mccitybuilder.line.height.tip");
        String hText = (slopesWhy != null ? "§7" : "") + Component.translatable(slopesOn ? "mccitybuilder.line.height_s.slopes" : "mccitybuilder.line.height_s." + mode).getString()
                + (flatY != Integer.MIN_VALUE ? "  " + Component.translatable("mccitybuilder.line.height.y", flatY, (hdy >= 0 ? "+" : "") + hdy).getString() : "");
        java.util.function.IntConsumer stepH = d -> {
            LineOptions.cycleHeight(d);
            click();
        }, stepR = d -> {
            LineActions.raise(d);
            click();
        }, stepJ = d -> {
            LineJointMenu.cycleJoint(d);
            click();
        };
        // Raise: blocks above or below the ground, of the selected segment, the chain being drawn or the next ones.
        String rText = tier >= 3 ? Component.translatable("mccitybuilder.line.raise.short", (hdy > 0 ? "+" : "") + hdy).getString() : hdy == 0 ? Component.translatable("mccitybuilder.line.raise.0").getString()
                : Component.translatable(Math.abs(hdy) == 1 ? "mccitybuilder.line.raise.one" : "mccitybuilder.line.raise.n", (hdy > 0 ? "+" : "") + hdy).getString();
        Component rTip = Component.translatable(sel != null ? "mccitybuilder.line.raise.tip_selected" : "mccitybuilder.line.raise.tip." + tool);
        // Joints: the selected joint's type (edit mode), else the default for new joints.
        int jt = LineEdit.selectedJoint != null ? Plan.jointType(PlanView.jointTypes.get(Plan.cell(LineEdit.selectedJoint[0], LineEdit.selectedJoint[1])))
                : LineJointMenu.jointDefault;
        String jText = Component.translatable("mccitybuilder.line.joint." + jt).getString();
        if (tier < 3) {
            iy = ui.labeledPicker(g, ix, iy, iw, Component.translatable("mccitybuilder.line.height_label").getString(), hText, mx, my, stepH, hTip);
            raiseAnchors(ix + 42, iy, iw - 42);
            iy = ui.labeledPicker(g, ix, iy, iw, Component.translatable("mccitybuilder.line.raise.label").getString(), rText, mx, my, stepR, rTip);
            iy = ui.labeledPicker(g, ix, iy, iw, Component.translatable(LineEdit.selectedJoint != null ? LineJointMenu.selectedIsEnd() ? "mccitybuilder.line.joint_label_end" : "mccitybuilder.line.joint_label_this"
                    : "mccitybuilder.line.joints_label").getString(), jText, mx, my, stepJ, Component.translatable("mccitybuilder.line.joint.tip"));
        } else {
            int hh = iw * 3 / 5;
            ui.picker(g, ix, iy, hh, hText, mx, my, stepH, hTip);
            iy = ui.picker(g, ix + hh + 2, iy, iw - hh - 2, Component.translatable(LineEdit.selectedJoint != null ? LineJointMenu.selectedIsEnd() ? "mccitybuilder.line.joint.this_end" : "mccitybuilder.line.joint.this"
                    : "mccitybuilder.line.joint.new", jText).getString(), mx, my, stepJ, Component.translatable("mccitybuilder.line.joint.tip"));
        }
        boolean canFill = !LineActions.fillTargets().isEmpty(), flipOn = LineView.flipShown();
        // Roads add Route (auto-route between two clicks) to the row: three buttons, icons only when narrow.
        int rw = tier < 3 ? 0 : 104, nb = "road".equals(tool) ? 3 : 2, bsw = iw - rw, hw = (bsw - 2 * (nb - 1)) / nb;
        if (rw > 0) {
            // Tight: Raise shares the buttons' row.
            raiseAnchors(ix + bsw + 2, iy + 2, rw - 2);
            ui.picker(g, ix + bsw + 2, iy + 2, rw - 2, rText, mx, my, stepR, rTip);
        }
        String[] bIcon = {"flip", "fill", "route"}, bKey = {"mccitybuilder.line.flip", "mccitybuilder.line.fill.btn", "mccitybuilder.route.btn"},
                bTip = {"mccitybuilder.line.flip.tip", "mccitybuilder.line.fill.tip", "mccitybuilder.route.tip"};
        // Labels on all of them, or (too narrow for any one) icons only on all of them.
        boolean labels = true;
        for (int i = 0; i < nb; i++) labels &= ui.font().width(Component.translatable(bKey[i]).getString()) + 16 + 4 + 12 <= hw;
        for (int i = 0; i < nb; i++) {
            int bx = ix + i * (hw + 2), bwid = i == nb - 1 ? bsw - (nb - 1) * (hw + 2) : hw;
            boolean off = i == 1 && !canFill;
            String label = labels ? Component.translatable(bKey[i]).getString() : "";
            ui.iconButton(g, bx, iy, bwid, 20, bIcon[i], label, i == 0 && flipOn || i == 2 && RouteView.on, off, mx >= bx && mx < bx + bwid && my >= iy && my < iy + 20, 0);
            anchor(bIcon[i], bx, iy, bwid, 20);
            int fi = i;
            ui.hits.add(new Hit(bx, iy, bwid, 20, () -> {
                if (off) return;
                click();
                if (fi == 0) LineOptions.toggleFlip();
                else if (fi == 1) LineActions.fillGaps();
                // It searches over the top of the land.
                else if (!RouteView.on && FlyCamera.cave()) ui.toast(Component.translatable("mccitybuilder.route.cave"));
                else RouteView.toggle();
            }, Component.translatable(bTip[i])));
        }
        iy += 20 + gb;
        if (tier < 3) {
            // The segment's numbers: the live one and the chain, or the selected segment.
            String info;
            if (sel != null) {
                int idx = PlanView.selectedLine;
                var ps = idx < PlanView.linePieces.size() ? PlanView.linePieces.get(idx) : java.util.List.<PieceCatalog.Placed>of();
                int sh = idx < PlanView.lineShort.size() ? PlanView.lineShort.get(idx) : 0;
                info = Component.translatable("mccitybuilder.line.cost_selected", com.volcanicmg.mccitybuilder.planner.LineSnap.length(new int[]{sel.x0(), sel.z0()},
                        new int[]{sel.x1(), sel.z1()}) + 1, ps.size(), LineActions.cost(ps), sh).getString();
            } else if (LineEdit.edit) info = Component.translatable(LineEdit.selectedJoint != null ? "mccitybuilder.line.edit_joint" : "mccitybuilder.line.edit_picks_hint." + tool).getString();
            else if (LineView.hoverLine >= 0) info = Component.translatable(LineActions.hoverBuilt() ? "mccitybuilder.line.hover_built" : "mccitybuilder.line.hover_remove").getString();
            else if (LineView.start == null) info = Component.translatable("mccitybuilder.line.click_start").getString();
            else {
                int chainPieces = 0;
                for (var l : LineView.chain) {
                    int idx = PlanView.lines.indexOf(l);
                    if (idx >= 0 && idx < PlanView.linePieces.size()) chainPieces += PlanView.linePieces.get(idx).size();
                }
                info = Component.translatable("mccitybuilder.line.chain", LineView.chain.size(), chainPieces).getString();
                // The live segment's gap: why and how to fix it (the cursor label stays short).
                if (LineView.liveShort > 0) info = Component.translatable("mccitybuilder.line.short_fix", LineView.liveShort).getString();
            }
            if (RouteView.on) info = RouteView.status().getString();
            Component prog = PlanCommit.progress();
            if (prog != null) info = prog.getString();
            // Too steep to walk: why and how to fix it, over the numbers, on two lines (the panel made room).
            if (hint != null) {
                List<String> rows = LineHelp.wrap(hint, iw - 2, ui.font()::width);
                if (rows.size() > 2) {
                    ui.hits.add(new Hit(ix, iy - 2, iw, 22, () -> {
                    }, Component.literal(hint)));
                    rows = List.of(rows.get(0), ui.font().plainSubstrByWidth(rows.get(1), iw - 2 - ui.font().width("…")) + "…");
                }
                g.drawString(ui.font(), rows.get(0), ix + 1, iy, 0xFFB06000, false);
                if (rows.size() > 1) g.drawString(ui.font(), rows.get(1), ix + 1, iy + 10, 0xFFB06000, false);
                info = "";
                iy += infoExtra;
            }
            // Too long for one line: cut with an ellipsis, the whole text on hover.
            if (ui.font().width(info) > iw - 2) {
                Component full = Component.literal(info);
                ui.hits.add(new Hit(ix, iy - 2, iw, 12, () -> {
                }, full));
                info = ui.font().plainSubstrByWidth(info, iw - 2 - ui.font().width("…")) + "…";
            }
            g.drawString(ui.font(), info, ix + 1, iy, 0xFF555555, false);
            iy += tier == 0 ? 16 : 12;
        }
        // BUILD: mode, builder, then the footer.
        iy = ui.caption(g, ix, iy, iw, Component.translatable("mccitybuilder.line.sec.build").getString());
        if (tier >= 3 && pickMode && pickBuilder) {
            // Tightest: Mode and Builder side by side, without their labels.
            int mw = iw * 11 / 20;
            ui.buildModePicker(g, ix, iy, mw, mx, my, "");
            iy = ui.builderPicker(g, ix + mw + 2, iy, iw - mw - 2, mx, my, true, "");
        } else {
            if (pickMode) iy = ui.buildModePicker(g, ix, iy, iw, mx, my, Component.translatable("mccitybuilder.line.mode_label").getString());
            if (pickBuilder) iy = ui.builderPicker(g, ix, iy, iw, mx, my, true, Component.translatable("mccitybuilder.line.builder_label").getString());
        }
        if (MaterialsView.shown()) iy = ui.materialsPanel.materialsRow(g, ix, iy, iw, mx, my);
        boolean server = Planner.serverInstant();
        String[] bkeys = {"undo", "remove", "clear", "done", "build"};
        boolean canRemove = LineView.hoverLine >= 0 || sel != null || !LineEdit.sel.isEmpty();
        boolean[] off = {!LineUndo.canUndo(), !canRemove, PlanView.lines.stream().noneMatch(l -> l.tool().equals(tool) && !PlanLines.locked(l)),
                LineView.start == null, PlanView.lines.isEmpty() && PlanView.entries.isEmpty()};
        Runnable[] run = {LineUndo::undo, () -> {
            if (LineActions.removeHovered()) ui.toast(Component.translatable("mccitybuilder.line.removed"));
        }, LineActions::clearTool, LineView::finishChain, () -> ui.toast(PlanCommit.commit(false))};
        int[] fw = {22, 46, 42, 36, iw - 22 - 46 - 42 - 36 - 8};
        int bx = ix;
        for (int i = 0; i < 5; i++) {
            int bw = fw[i];
            boolean over = mx >= bx && mx < bx + bw && my >= iy && my < iy + 20;
            // Clear waiting for its second click: red "Sure?" and the time left draining along the bottom.
            float arm = i == 2 && !off[i] ? LineActions.clearArm() : 0;
            String bl = i == 0 ? "" : Component.translatable(arm > 0 ? "mccitybuilder.line.clear_sure" : "mccitybuilder.line." + bkeys[i]).getString();
            ui.iconButton(g, bx, iy, bw, 20, i == 0 ? "undo" : i == 4 ? "hammer" : null, bl, i == 4 && !off[i], off[i], over, arm > 0 ? 0xFFFF5555 : 0);
            if (arm > 0) g.fill(bx + 2, iy + 16, bx + 2 + Math.round((bw - 4) * arm), iy + 18, 0xFFFF5555);
            anchor(bkeys[i], bx, iy, bw, 20);
            int fi = i;
            ui.hits.add(new Hit(bx, iy, bw, 20, () -> {
                if (off[fi]) return;
                click();
                run[fi].run();
            }, Component.translatable(i == 4 && !server ? "mccitybuilder.line.needs_server" : i == 2 ? "mccitybuilder.line.clear.tip." + tool : "mccitybuilder.line." + bkeys[i] + ".tip")));
            bx += bw + 2;
        }
        // A little over the line panel (it draws after this and would show through), but under the tooltips (z 400): the panel's item icons (+150) stay below them.
        g.pose().pushPose();
        g.pose().translate(0, 0, SIDE_LIFT);
        if (piecesBox != null && matOn) ui.materialsPanel.materialsPanel(g, piecesBox[0], piecesBox[1], w, mh, mx, my);
        else if (piecesBox != null && editorOpen) {
            ui.piecesPanel.piecesPanel(g, piecesBox[0], piecesBox[1], w, eh, pk, fam, tool, mx, my, jc);
            if (roleOpen != null) {
                // Over the Pieces panel's text when it has to sit on it (a small window).
                g.pose().pushPose();
                g.pose().translate(0, 0, 150);
                ui.rolePicker.rolePicker(g, piecesBox, w, pk, fam, tool, mx, my);
                g.pose().popPose();
            }
        }
        else if (piecesBox != null) ui.singlePicker.singlePanel(g, piecesBox[0], piecesBox[1], w, piecesBox[3], pk, fam, tool, mx, my);
        g.pose().popPose();
    }
}
