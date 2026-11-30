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
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.LinePanel.*;
import static com.volcanicmg.mccitybuilder.client.CursorLabels.*;
import static com.volcanicmg.mccitybuilder.client.PalettePanel.*;
import static com.volcanicmg.mccitybuilder.client.QueuePanel.*;
import static com.volcanicmg.mccitybuilder.client.SelectionPanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * The Pieces panel of the line tool: the role rows and tiles, the preview card and its 3D tooltip.
 */
final class PiecesPanel {
    private final PlannerScreen ui;

    PiecesPanel(PlannerScreen ui) {
        this.ui = ui;
    }

    // The Pieces panel's height without its role rows.
    static final int PIECES_FIXED = PAD * 2 + 20 + 2 + 12 + 6 + 12 + 20;
    static final PieceSets.Role[] EDIT_ROLES = {PieceSets.Role.STRAIGHT, PieceSets.Role.CORNER, PieceSets.Role.TEE,
            PieceSets.Role.CROSS, PieceSets.Role.END, PieceSets.Role.GATE, PieceSets.Role.TOWER};
    // The piece preview: the role it shows and the browse index among that role's pieces, its box this frame (drag / wheel act there), the large view.
    static PieceSets.Role previewRole = PieceSets.Role.STRAIGHT;
    static int browseIndex;
    int[] cardBox;
    boolean bigPreview, cardDrag;

    /** A hover tooltip with a 3D piece: {@code path} null = text only, {@code sub} null = the piece's size; {@code near} = {left edge of the panel hovered, hover y}. */
    record Tip3d(String title, String sub, String extra, String pk, String path, int[] near) {
    }

    Tip3d tip3d;
    /** The 3D tooltip's text this frame ("title | size"), "" when none (the dev bridge reads it). */
    static String tip3dText = "";
    static String roleName(PieceSets.Role r) {
        return Component.translatable("mccitybuilder.line.role." + r.name().toLowerCase(java.util.Locale.ROOT)).getString();
    }

    /** The piece-type roles the tool's tile row shows: the core ones always (dimmed when the set lacks them), the rest when the set has them. */
    static List<PieceSets.Role> tileRoles(String tool, PieceSets.Family f, String pk) {
        List<PieceSets.Role> out = new ArrayList<>();
        if (!"wall".equals(tool)) return List.of(PieceSets.Role.STRAIGHT, PieceSets.Role.CORNER, PieceSets.Role.TEE, PieceSets.Role.CROSS, PieceSets.Role.END);
        for (PieceSets.Role r : new PieceSets.Role[]{PieceSets.Role.STRAIGHT, PieceSets.Role.CORNER, PieceSets.Role.INNER, PieceSets.Role.TEE, PieceSets.Role.CROSS,
                PieceSets.Role.TOWER, PieceSets.Role.END, PieceSets.Role.GATE}) {
            boolean core = r == PieceSets.Role.STRAIGHT || r == PieceSets.Role.CORNER || r == PieceSets.Role.TOWER || r == PieceSets.Role.END || r == PieceSets.Role.GATE;
            if (core || f != null && !PieceCatalog.groups(pk, f, r).isEmpty()) out.add(r);
        }
        return out;
    }

    /**
     * The piece preview: a 3D view of one piece of the selected role (the hovered planned piece shows instead), its
     * name and "n/m . size" in the corners; arrows browse the role's pieces (hover one for the next / previous piece in
     * 3D), the corner button opens a large view.
     *
     * @param near the panel's left edge (tooltips go left of it)
     * @return the y below the card
     */
    int pieceCard(GuiGraphics g, int x, int y, int w, int ch, int gb, int mx, int my, String pk,
                          Map<PieceSets.Role, List<PieceSets.Piece>> per, int near) {
        VanillaUi.slot(g, x, y, w, ch);
        List<PieceSets.Piece> list = per.getOrDefault(previewRole, List.of());
        String path, role;
        int turns = 0;
        PieceCatalog.Placed hp = LineView.hoverPiece;
        if (hp != null) {
            path = hp.path();
            role = hp.role().name();
            turns = hp.turns();
        } else if (!list.isEmpty()) {
            browseIndex = Math.floorMod(browseIndex, list.size());
            path = list.get(browseIndex).path();
            role = previewRole.name();
        } else {
            g.drawString(ui.font(), Component.translatable("mccitybuilder.line.card.loading"), x + 6, y + 6, 0xFFFFFFFF, true);
            return y + ch + gb;
        }
        com.ldtteam.structurize.blueprints.v1.Blueprint bp = PieceCatalog.rotated(pk, path, turns);
        cardBox = new int[]{x + 1, y + 1, w - 2, ch - 2};
        if (bp != null) PieceView.render(g, pk + "|" + path + "|" + turns, bp, x + 1, y + 1, w - 2, ch - 2);
        anchor("card", x, y, w, ch);
        // Everything over the 3D view sits in front of it (the view draws at z 400).
        g.pose().pushPose();
        g.pose().translate(0, 0, 500);
        boolean browse = list.size() > 1 && hp == null;
        for (int k = 0; k < 2; k++) {
            int bx = k == 0 ? x + 3 : x + w - 17, by = y + ch / 2 - 8, d = k == 0 ? -1 : 1;
            boolean over = mx >= bx && mx < bx + 14 && my >= by && my < by + 16;
            VanillaUi.button(g, bx, by, 14, 16, false, !browse, over);
            g.drawString(ui.font(), k == 0 ? "<" : ">", bx + 4, by + 4, browse ? 0xFFFFFFFF : VanillaUi.INK_DISABLED, browse);
            anchor(k == 0 ? "card_prev" : "card_next", bx, by, 14, 16);
            ui.hits.add(new Hit(bx, by, 14, 16, () -> {
                click();
                browseIndex += d;
            }, browse ? null : Component.translatable("mccitybuilder.line.card.browse")));
            if (browse && over && !ui.linePanel.covered(mx, my, false)) {
                int n = Math.floorMod(browseIndex + d, list.size());
                tip3d = new Tip3d(Component.translatable(d > 0 ? "mccitybuilder.line.tip_next" : "mccitybuilder.line.tip_prev", roleName(previewRole).toLowerCase(java.util.Locale.ROOT), n + 1, list.size()).getString(),
                        null, Component.translatable("mccitybuilder.line.card.browse").getString(), pk, list.get(n).path(), new int[]{near, my});
            }
        }
        int ex = x + w - 17, ey = y + 3;
        boolean overE = mx >= ex && mx < ex + 14 && my >= ey && my < ey + 14;
        VanillaUi.button(g, ex, ey, 14, 14, bigPreview, false, overE);
        g.drawString(ui.font(), "⤢", ex + 3, ey + 3, 0xFFFFFFFF, true);
        anchor("expand", ex, ey, 14, 14);
        ui.hits.add(new Hit(ex, ey, 14, 14, () -> {
            click();
            bigPreview = !bigPreview;
        }, Component.translatable("mccitybuilder.line.card.expand")));
        String name = path.substring(path.lastIndexOf('/') + 1).replace(".blueprint", "");
        String size = sizeText(bp);
        String head = roleName(PieceSets.Role.valueOf(role)) + ": " + name;
        String right = (hp == null && list.size() > 1 ? (browseIndex + 1) + "/" + list.size() + " · " : "") + size;
        int rw = ui.font().width(right);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(head, w - rw - 14), x + 4, y + ch - 11, 0xFFFFFFFF, true);
        g.drawString(ui.font(), right, x + w - 4 - rw, y + ch - 11, 0xFFE0E0E0, true);
        g.pose().popPose();
        if (bigPreview && bp != null) {
            int[] r = ui.linePanel.bigRect();
            int bw = r[2], bh = r[3], bx = r[0], by = r[1];
            ui.panels.add(new int[]{bx, by, bw, bh});
            ui.linePanel.bigDrawn = r.clone();
            VanillaUi.panel(g, bx, by, bw, bh);
            g.drawString(ui.font(), ui.font().plainSubstrByWidth(head + " · " + size, bw - 30), bx + PAD + 1, by + PAD, VanillaUi.LABEL, false);
            int cx = bx + bw - PAD - 12;
            boolean overX = mx >= cx && mx < cx + 12 && my >= by + PAD - 2 && my < by + PAD + 10;
            VanillaUi.button(g, cx, by + PAD - 2, 12, 12, false, false, overX);
            g.drawString(ui.font(), "x", cx + 3, by + PAD, 0xFFFFFFFF, true);
            // The close button first, then a blocker so clicks and tooltips don't reach what is under the window.
            ui.linePanel.bigBlock = new Hit(bx, by, bw, bh, BLOCK, null);
            ui.hits.add(0, ui.linePanel.bigBlock);
            anchor("big_close", cx, by + PAD - 2, 12, 12);
            ui.hits.add(0, new Hit(cx, by + PAD - 2, 12, 12, () -> {
                click();
                bigPreview = false;
            }, null));
            cardBox = new int[]{bx + PAD, by + PAD + 12, bw - 2 * PAD, bh - 2 * PAD - 12};
            VanillaUi.slot(g, cardBox[0], cardBox[1], cardBox[2], cardBox[3]);
            anchor("big_card", cardBox[0], cardBox[1], cardBox[2], cardBox[3]);
            PieceView.render(g, pk + "|" + path + "|" + turns, bp, cardBox[0], cardBox[1], cardBox[2], cardBox[3]);
        }
        return y + ch + gb;
    }

    /**
     * The row of piece-type tiles under the preview: click selects the role the preview shows; roles the set lacks are
     * dimmed; hover shows that role's first piece in 3D.
     *
     * @return the y below the row
     */
    int pieceTiles(GuiGraphics g, int x, int y, int w, int gb, int mx, int my, String tool, String pk, String fam,
                           Map<PieceSets.Role, List<PieceSets.Piece>> per, int near) {
        var roles = tileRoles(tool, fam == null ? null : PieceCatalog.familyOf(pk, fam), pk);
        int n = roles.size(), tw = (w - (n - 1) * 2) / n;
        for (int i = 0; i < n; i++) {
            PieceSets.Role r = roles.get(i);
            PieceSets.Piece first = per.getOrDefault(r, List.of()).isEmpty() ? null : per.get(r).get(0);
            boolean has = first != null;
            int tx = x + i * (tw + 2);
            boolean over = mx >= tx && mx < tx + tw && my >= y && my < y + 22;
            VanillaUi.button(g, tx, y, tw, 22, r == previewRole, false, over);
            PanelIcons.draw(g, PanelIcons.forRole(tool, r), tx + (tw - 16) / 2, y + 3, 1, !has);
            anchor("tile_" + r.name(), tx, y, tw, 22);
            ui.hits.add(new Hit(tx, y, tw, 22, () -> {
                click();
                if (has) {
                    previewRole = r;
                    browseIndex = 0;
                }
            }, has ? null : Component.translatable("mccitybuilder.line.tile_missing", roleName(r))));
            if (has && over && !ui.linePanel.covered(mx, my, false)) {
                String nm = first.path().substring(first.path().lastIndexOf('/') + 1).replace(".blueprint", "");
                tip3d = new Tip3d(roleName(r) + ": " + nm, null, null, pk, first.path(), new int[]{near, my});
            }
        }
        return y + 22 + gb;
    }

    /**
     * The 3D hover tooltip, drawn last so it is above every panel: Minecraft's tooltip look, a title, the piece's size,
     * an optional grey note and its 3D view (at its own zoom); left of the panel hovered, kept on screen.
     */
    void drawTip3d(GuiGraphics g, int my) {
        Tip3d t = tip3d;
        var bp = t.path() == null ? null : PieceCatalog.rotated(t.pk(), t.path(), 0);
        String sub = t.sub() != null ? t.sub() : sizeText(bp);
        var note = t.extra() == null ? List.<net.minecraft.util.FormattedCharSequence>of() : ui.font().split(net.minecraft.network.chat.FormattedText.of(t.extra()), 190);
        int nw = 0;
        for (var s : note) nw = Math.max(nw, ui.font().width(s));
        int vh = t.path() == null ? 0 : 110, w = Math.max(150, Math.max(Math.max(ui.font().width(t.title()), ui.font().width(sub)), nw) + 12);
        int h = 5 + 11 + (sub.isEmpty() ? 0 : 11) + note.size() * 10 + (vh > 0 ? vh + 5 : 0) + 4;
        int x = Math.max(4, Math.min(t.near()[0] - w - 6, ui.width - 4 - w)), y = Math.max(4, Math.min(t.near()[1] - h / 2, ui.height - 4 - h));
        tip3dText = t.title() + " | " + sub;
        g.pose().pushPose();
        g.pose().translate(0, 0, 1000);
        g.fill(x + 1, y, x + w - 1, y + h, 0xF0100010);
        g.fill(x, y + 1, x + w, y + h - 1, 0xF0100010);
        g.fill(x + 1, y + 1, x + w - 1, y + 2, 0xFF3A0F8A);
        g.fill(x + 1, y + 1, x + 2, y + h - 1, 0xFF3A0F8A);
        g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0xFF22084E);
        g.fill(x + w - 2, y + 1, x + w - 1, y + h - 1, 0xFF22084E);
        int ty = y + 5;
        g.drawString(ui.font(), t.title(), x + 6, ty, 0xFFFFFFFF, true);
        ty += 11;
        if (!sub.isEmpty()) {
            g.drawString(ui.font(), sub, x + 6, ty, 0xFFA8A8A8, true);
            ty += 11;
        }
        for (var s : note) {
            g.drawString(ui.font(), s, x + 6, ty, 0xFF808080, true);
            ty += 10;
        }
        if (vh > 0 && bp != null) {
            float z = PieceView.zoom;
            PieceView.zoom = 1;
            PieceView.render(g, t.pk() + "|" + t.path() + "|0", bp, x + 5, ty + 1, w - 10, vh);
            PieceView.zoom = z;
        }
        g.pose().popPose();
    }

    /**
     * The Pieces panel (beside the line panel): which piece plays each part. One row per role with its icon (a green
     * check when the role resolves to a piece), the piece and arrows through auto, none and every group of the family;
     * hover an arrow for the piece it would switch to, in 3D. FIX THE SET opens Set up pieces and the joint alignment.
     * Its hits go to the front of {@code hits} (it is drawn over the line panel) behind a blocker over the whole panel.
     */
    void piecesPanel(GuiGraphics g, int x, int y, int w, int h, String pk, String famKey, String tool, int mx, int my, JointCount.Result jc) {
        var f = PieceCatalog.familyOf(pk, famKey);
        if (f == null) return;
        int before = ui.hits.size();
        // The family as it is now (a line may still carry a renamed key): role picks and the screens use this key.
        String fam = f.tool() + ":" + f.key();
        ui.panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - 2 * PAD, hy = y + PAD;
        PanelIcons.draw(g, "pieces", ix, hy + 2, 1, false);
        String pl = Component.translatable("mccitybuilder.line.pieces").getString();
        g.drawString(ui.font(), pl, ix + 20, hy + 6, VanillaUi.LABEL, false);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(f.key(), iw - 20 - ui.font().width(pl) - 26), ix + 24 + ui.font().width(pl), hy + 6, 0xFF707070, false);
        int cx = ix + iw - 20;
        VanillaUi.button(g, cx, hy, 20, 20, false, false, mx >= cx && mx < cx + 20 && my >= hy && my < hy + 20);
        g.drawString(ui.font(), "x", cx + 7, hy + 6, 0xFFFFFFFF, true);
        anchor("pieces_close", cx, hy, 20, 20);
        ui.hits.add(new Hit(cx, hy, 20, 20, () -> {
            click();
            editorOpen = false;
        }, null));
        int iy = hy + 22;
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable("mccitybuilder.line.editor_sub").getString(), iw), ix + 1, iy, 0xFF555555, false);
        iy += 12;
        java.util.List<PieceSets.Group> all = PieceCatalog.allGroups(f);
        int rs = (h - PIECES_FIXED) / EDIT_ROLES.length;
        for (var role : EDIT_ROLES) {
            String cur = PieceCatalog.overrides(pk).get(fam + "|" + role.name());
            var used = PieceCatalog.groups(pk, f, role);
            boolean has = !used.isEmpty();
            String piece = cur == null ? has ? used.get(0).base() + (used.size() > 1 ? " +" + (used.size() - 1) : "") : "-" : cur.equals("-") ? Component.translatable("mccitybuilder.line.role_none").getString() : cur;
            int sq = Math.min(20, rs);
            VanillaUi.slot(g, ix, iy, sq, sq);
            PanelIcons.draw(g, PanelIcons.forRole(tool, role), ix + (sq - 16) / 2, iy + (sq - 16) / 2, 1, !has);
            if (has) PanelIcons.draw(g, "okb", ix + 13, iy - 2, 1, false);
            int ink = has ? VanillaUi.LABEL : 0xFF8A8A8A;
            g.drawString(ui.font(), ui.fit(roleName(role), ix + 26, iy + 5, 48), ix + 26, iy + 6, ink, false);
            int ax = ix + iw - 34;
            // The row's icon and name open the picker of its choices (the arrows step through the same list).
            boolean rowOver = mx >= ix && mx < ax - 2 && my >= iy && my < iy + sq;
            if (rowOver || role == roleOpen) g.fill(ix + 24, iy + sq - 1, ax - 2, iy + sq, role == roleOpen ? 0xFFFFFFFF : 0xFF8A8A8A);
            anchor("role_pick_" + role.name(), ix, iy, ax - 2 - ix, sq);
            ui.hits.add(new Hit(ix, iy, ax - 2 - ix, sq, () -> {
                click();
                roleOpen = roleOpen == role ? null : role;
                roleFor = fam + "|" + tool;
                roleScroll = 0;
            }, ROLE_PICK_TIP));
            g.drawString(ui.font(), ui.font().plainSubstrByWidth(piece, ax - (ix + 26 + 50) - 2), ix + 26 + 50, iy + 6, has ? 0xFF555555 : 0xFF8A8A8A, false);
            // Choices: auto, none, then every piece group of the family.
            java.util.List<String> choices = new java.util.ArrayList<>(java.util.Arrays.asList(null, "-"));
            for (var gr : all) choices.add(gr.base());
            int k = choices.indexOf(cur);
            for (int s = 0; s < 2; s++) {
                int bx = ax + s * 18, by = iy + 2, d = s == 0 ? -1 : 1;
                boolean over = mx >= bx && mx < bx + 16 && my >= by && my < by + 16;
                VanillaUi.button(g, bx, by, 16, 16, false, false, over);
                g.drawString(ui.font(), s == 0 ? "<" : ">", bx + 5 + s, by + 4, 0xFFFFFFFF, true);
                anchor((s == 0 ? "role_prev_" : "role_next_") + role.name(), bx, by, 16, 16);
                String target = choices.get(Math.floorMod(k + d, choices.size()));
                ui.hits.add(new Hit(bx, by, 16, 16, () -> {
                    PieceCatalog.override(pk, fam, role, target);
                    PlanView.linesChanged();
                    click();
                }, null));
                if (over && !ui.linePanel.covered(mx, my, true)) {
                    // What the pick would resolve to: auto = the built-in set-up, none = nothing, else that group.
                    var gs = "-".equals(target) ? List.<PieceSets.Group>of()
                            : PieceCatalog.groups(pk, f, role, target == null ? PieceSets.builtIn(pk).get(fam + "|" + role.name()) : target);
                    String nm = target == null ? Component.translatable("mccitybuilder.line.role_auto").getString()
                            : target.equals("-") ? Component.translatable("mccitybuilder.line.role_none").getString() : target;
                    PieceSets.Piece pc = gs.isEmpty() ? null : gs.get(0).first();
                    tip3d = new Tip3d(Component.translatable(d > 0 ? "mccitybuilder.line.role_next" : "mccitybuilder.line.role_prev", roleName(role).toLowerCase(java.util.Locale.ROOT), nm,
                            Math.floorMod(k + d, choices.size()) + 1, choices.size()).getString(), pc == null ? "" : null,
                            Component.translatable("mccitybuilder.line.role.tip").getString(), pk, pc == null ? null : pc.path(), new int[]{x, my});
                }
            }
            iy += rs;
        }
        // FIX THE SET: the set-up screen for this family's folder and the joint alignment editor.
        int savedTier = ui.linePanel.tier;
        ui.linePanel.tier = 0;
        iy = ui.caption(g, ix, iy + 6, iw, Component.translatable("mccitybuilder.line.fix_set").getString());
        ui.linePanel.tier = savedTier;
        int hw = (iw - 2) / 2;
        String setFolder = all.isEmpty() ? fam.substring(fam.indexOf(':') + 1) : PieceSets.folder(all.get(0).first().path());
        ui.iconButton(g, ix, iy, hw, 20, "pieces", Component.translatable("mccitybuilder.sets.open").getString(), false, false, mx >= ix && mx < ix + hw && my >= iy && my < iy + 20, 0);
        anchor("set_up", ix, iy, hw, 20);
        ui.hits.add(new Hit(ix, iy, hw, 20, () -> {
            click();
            ui.minecraft().setScreen(new PieceSetScreen(pk, setFolder, fam));
        }, Component.translatable("mccitybuilder.sets.open.tip")));
        int jx = ix + hw + 2, jw = iw - hw - 2;
        // Fix joints (N): N = the joints that don't fit (hover lists them); a click opens the editor on the first, else on the corner.
        // Real problems (a gap, broken blocks) count in amber; minor ones (fit and touch, off-centre) only as a grey "(N minor)".
        boolean badJoints = jc != null && !jc.badge().isEmpty(), minorJoints = jc != null && jc.done() && jc.minor() > 0;
        String fixLabel = badJoints ? Component.translatable("mccitybuilder.align.fix_n", jc.badge()).getString()
                : minorJoints ? Component.translatable("mccitybuilder.align.fix_minor", jc.minor()).getString() : Component.translatable("mccitybuilder.align.fix").getString();
        ui.iconButton(g, jx, iy, jw, 20, "joint", fixLabel, false, false, mx >= jx && mx < jx + jw && my >= iy && my < iy + 20, badJoints ? 0xFFFFC040 : minorJoints ? 0xFFB8B8B8 : 0);
        Component fixTip = Component.translatable("mccitybuilder.align.open.tip");
        if (badJoints || minorJoints) {
            // Real ones first under an amber heading, the minor ones under a grey one.
            net.minecraft.network.chat.MutableComponent t = Component.empty();
            if (badJoints)
                t.append(Component.translatable("mccitybuilder.align.fix.real").withStyle(net.minecraft.ChatFormatting.GOLD)).append(Component.literal("\n" + String.join(", ", jc.failing())));
            if (minorJoints) {
                if (badJoints) t.append(Component.literal("\n"));
                t.append(Component.translatable("mccitybuilder.align.fix.minor").withStyle(net.minecraft.ChatFormatting.GRAY))
                        .append(Component.literal("\n" + String.join(", ", jc.minorNames())).withStyle(net.minecraft.ChatFormatting.GRAY));
            }
            fixTip = t.append(Component.literal("\n")).append(Component.translatable("mccitybuilder.align.fix.click").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
        }
        Component fixTipFinal = fixTip;
        anchor("fix_joints", jx, iy, jw, 20);
        ui.hits.add(new Hit(jx, iy, jw, 20, () -> {
            click();
            if (badJoints || minorJoints) JointCheck.openFirst();
            else ui.minecraft().setScreen(new JointEditorScreen(pk, fam, PieceSets.Role.CORNER, -1));
        }, fixTipFinal));
        // Drawn over the line panel and the palette: its hits (and a blocker over the panel) go first.
        List<Hit> mine = new ArrayList<>(ui.hits.subList(before, ui.hits.size()));
        ui.hits.subList(before, ui.hits.size()).clear();
        ui.hits.add(0, new Hit(x, y, w, h, BLOCK, null));
        ui.hits.addAll(0, mine);
    }
}
