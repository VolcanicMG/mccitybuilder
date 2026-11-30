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
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.LinePanel.*;
import static com.volcanicmg.mccitybuilder.client.CursorLabels.*;
import static com.volcanicmg.mccitybuilder.client.PalettePanel.*;
import static com.volcanicmg.mccitybuilder.client.QueuePanel.*;
import static com.volcanicmg.mccitybuilder.client.SelectionPanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * The Single piece picker: the tile grid of whole pieces to place one by one.
 */
final class SinglePicker {
    private final PlannerScreen ui;

    SinglePicker(PlannerScreen ui) {
        this.ui = ui;
    }

    // Open beside the line panel (where the Pieces panel opens); the first row shown; its box this frame (the wheel scrolls it).
    static boolean singleOpen;
    static int singleScroll;
    int[] singleBox;
    static final int SINGLE_COLS = 4, SINGLE_GAP = 3;
    static final String[] SINGLE_GROUPS = {"straights", "joints", "slopes", "more"};

    /** Closes the picker and puts the picked piece away. */
    static void closeSingle() {
        singleOpen = false;
        if (PlannerPlacing.single != null) PlannerPlacing.stopPlacing();
    }

    /**
     * @return the family's pieces per picker group (straights, joints, slopes, ends and more): each group's piece at the
     * line's level / variant, and every slope piece (fitting or not)
     */
    static List<List<PieceSets.Piece>> singlePieces(String pk, String fam) {
        List<List<PieceSets.Piece>> out = new ArrayList<>();
        for (int i = 0; i < SINGLE_GROUPS.length; i++) out.add(new ArrayList<>());
        PieceSets.Family f = PieceCatalog.familyOf(pk, fam);
        if (f == null) return out;
        for (PieceSets.Group gr : PieceCatalog.allGroups(f)) {
            int k = switch (gr.role()) {
                case STRAIGHT -> 0;
                case CORNER, INNER, TEE, CROSS, TOWER -> 1;
                case SLOPE -> 2;
                default -> 3;
            };
            if (k == 2) out.get(k).addAll(gr.pieces());
            else out.get(k).add(gr.pick(gr.levels() ? LineView.level : Math.max(0, LineView.variant), 0));
        }
        return out;
    }

    static int singleTile(int w) {
        return (w - 2 * PAD - (SINGLE_COLS - 1) * SINGLE_GAP) / SINGLE_COLS;
    }

    /** @return the picker's full height: header, then per group with pieces its caption and rows, the no-slopes hint */
    int singleHeight(String pk, String fam, int w) {
        int t = singleTile(w), h = PAD + 22 + 4 + PAD;
        for (List<PieceSets.Piece> ps : singlePieces(pk, fam)) h += ps.isEmpty() ? 0 : 12 + (ps.size() + SINGLE_COLS - 1) / SINGLE_COLS * (t + SINGLE_GAP);
        return h + 14;
    }

    /**
     * The Single piece picker: the set's pieces as small 3D views in groups (Straights, Joints, Slopes, Ends & more), the
     * picked one framed white; a click picks one (its ghost follows the cursor, each click in the world plans one) or
     * puts it away. Long names end in "…", the hover shows the name, path, size and blocks. A set without slope pieces
     * shows no Slopes group but a hint to set them up. Rows that don't fit scroll with the wheel.
     */
    void singlePanel(GuiGraphics g, int x, int y, int w, int h, String pk, String fam, String tool, int mx, int my) {
        PieceSets.Family f = PieceCatalog.familyOf(pk, fam);
        if (f == null) return;
        int before = ui.hits.size();
        ui.panels.add(new int[]{x, y, w, h});
        singleBox = new int[]{x, y, w, h};
        VanillaUi.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - 2 * PAD, hy = y + PAD;
        PanelIcons.draw(g, "wall".equals(tool) ? "w_straight" : "r_straight", ix, hy + 2, 1, false);
        String title = Component.translatable("mccitybuilder.single.title").getString();
        g.drawString(ui.font(), title, ix + 20, hy + 6, VanillaUi.LABEL, false);
        int cx = ix + iw - 20;
        g.drawString(ui.font(), ui.fit(f.key(), ix + 26 + ui.font().width(title), hy + 5, cx - 4 - (ix + 26 + ui.font().width(title))), ix + 26 + ui.font().width(title), hy + 6, 0xFF707070, false);
        VanillaUi.button(g, cx, hy, 20, 20, false, false, mx >= cx && mx < cx + 20 && my >= hy && my < hy + 20);
        g.drawString(ui.font(), "x", cx + 7, hy + 6, 0xFFFFFFFF, true);
        anchor("single_close", cx, hy, 20, 20);
        ui.hits.add(new Hit(cx, hy, 20, 20, () -> {
            click();
            closeSingle();
        }, null));
        // Rows: a caption or a row of tiles each; the wheel moves the first one shown.
        List<List<PieceSets.Piece>> groups = singlePieces(pk, fam);
        List<Object> rows = new ArrayList<>();
        for (int k = 0; k < groups.size(); k++) {
            List<PieceSets.Piece> ps = groups.get(k);
            if (ps.isEmpty()) continue;
            rows.add(SINGLE_GROUPS[k]);
            for (int i = 0; i < ps.size(); i += SINGLE_COLS) rows.add(ps.subList(i, Math.min(ps.size(), i + SINGLE_COLS)));
        }
        int t = singleTile(w), top = hy + 24, bottom = y + h - PAD - 14;
        // The most rows that can be scrolled past while the last one still shows.
        int fit = 0, used = 0;
        for (int i = rows.size() - 1; i >= 0; i--) {
            used += rows.get(i) instanceof String ? 12 : t + SINGLE_GAP;
            if (used > bottom - top) break;
            fit++;
        }
        singleScroll = Math.max(0, Math.min(singleScroll, rows.size() - fit));
        int iy = top, last = singleScroll;
        for (int r = singleScroll; r < rows.size(); r++, last = r) {
            Object row = rows.get(r);
            int rh = row instanceof String ? 12 : t + SINGLE_GAP;
            if (iy + rh > bottom + SINGLE_GAP) break;
            if (row instanceof String key) {
                int savedTier = ui.linePanel.tier;
                ui.linePanel.tier = 0;
                ui.caption(g, ix, iy, iw, Component.translatable("mccitybuilder.single.group." + key).getString());
                ui.linePanel.tier = savedTier;
            } else {
                @SuppressWarnings("unchecked") List<PieceSets.Piece> ps = (List<PieceSets.Piece>) row;
                for (int c = 0; c < ps.size(); c++) singleTileAt(g, ix + c * (t + SINGLE_GAP), iy, t, pk, ps.get(c), mx, my);
            }
            iy += rh;
        }
        // More rows above / below: arrows by the close button's column (the wheel scrolls).
        g.pose().pushPose();
        g.pose().translate(0, 0, 600);
        if (singleScroll > 0) g.drawString(ui.font(), "▲", ix + iw - 8, top - 2, 0xFFFFFFFF, true);
        if (last < rows.size()) g.drawString(ui.font(), "▼", ix + iw - 8, bottom - 6, 0xFFFFFFFF, true);
        g.pose().popPose();
        // No slopes: no empty group, a hint (a click opens Set up pieces) instead.
        if (groups.get(2).isEmpty()) {
            String hint = Component.translatable("mccitybuilder.single.no_slopes").getString();
            int fy = y + h - PAD - 10;
            boolean over = mx >= ix && mx < ix + iw && my >= fy - 1 && my < fy + 10;
            g.drawString(ui.font(), ui.fit(hint, ix + 1, fy, iw - 2), ix + 1, fy, over ? 0xFF2050A0 : 0xFF555555, false);
            anchor("single_no_slopes", ix, fy - 1, iw, 11);
            String setFolder = PieceCatalog.allGroups(f).isEmpty() ? fam.substring(fam.indexOf(':') + 1) : PieceSets.folder(PieceCatalog.allGroups(f).get(0).first().path());
            ui.hits.add(new Hit(ix, fy - 1, iw, 11, () -> {
                click();
                ui.minecraft().setScreen(new PieceSetScreen(pk, setFolder, f.tool() + ":" + f.key()));
            }, Component.translatable("mccitybuilder.single.no_slopes.tip")));
        }
        ui.raise(before, x, y, w, h);
    }

    /** One picker tile: the piece in 3D, its name under it (cut with "…"), white when picked; hover tells more, a click picks it. */
    void singleTileAt(GuiGraphics g, int x, int y, int t, String pk, PieceSets.Piece p, int mx, int my) {
        boolean picked = PlannerPlacing.single != null && PlannerPlacing.single[1].equals(p.path());
        String name = p.path().substring(p.path().lastIndexOf('/') + 1).replace(".blueprint", "");
        tileAt(g, x, y, t, pk, p.path(), name, "single_" + name, picked, mx, my,
                Component.translatable(picked ? "mccitybuilder.single.tile.picked" : "mccitybuilder.single.tile.tip"), () -> {
                    if (picked) PlannerPlacing.stopPlacing();
                    else PlannerPlacing.startPlacingSingle(pk, p.path());
                });
    }

    /**
     * A picker tile (the Single piece and part pickers): the piece in 3D (none: just the label), its label under it (cut
     * with "…"), white when it is the current one; the hover shows the label in full, the path, size and blocks, then
     * {@code action}; a click runs {@code onClick}.
     */
    void tileAt(GuiGraphics g, int x, int y, int t, String pk, String path, String label, String anchorName, boolean current, int mx, int my,
                        Component action, Runnable onClick) {
        boolean over = mx >= x && mx < x + t && my >= y && my < y + t;
        g.fill(x, y, x + t, y + t, current ? 0xFFFFFFFF : over ? 0xFF6A6A6A : 0xFF373737);
        g.fill(x + 1, y + 1, x + t - 1, y + t - 1, 0xFF1C2230);
        com.ldtteam.structurize.blueprints.v1.Blueprint bp = path == null ? null : PieceCatalog.rotated(pk, path, 0);
        if (bp != null) PieceView.render(g, "single|" + pk + "|" + path, bp, x + 1, y + 1, t - 2, t - 11);
        g.pose().pushPose();
        g.pose().translate(0, 0, 500);
        g.fill(x + 1, y + t - 11, x + t - 1, y + t - 1, 0xC0101010);
        String shown = ui.font().width(label) <= t - 4 ? label : ui.font().plainSubstrByWidth(label, t - 4 - ui.font().width("…")) + "…";
        g.drawString(ui.font(), shown, x + 2, y + t - 10, 0xFFE0E0E0, false);
        g.pose().popPose();
        anchor(anchorName, x, y, t, t);
        String size = bp == null ? "" : sizeText(bp) + " · " + Component.translatable("mccitybuilder.single.blocks", PieceCatalog.blocks(pk, path)).getString();
        Component tip = Component.literal(label).append(Component.literal(path == null ? "" : "\n" + path).withStyle(net.minecraft.ChatFormatting.GRAY))
                .append(Component.literal(size.isEmpty() ? "" : "\n" + size).withStyle(net.minecraft.ChatFormatting.GRAY))
                .append(Component.literal("\n").append(action));
        ui.hits.add(new Hit(x, y, t, t, () -> {
            click();
            onClick.run();
        }, tip));
    }
}
