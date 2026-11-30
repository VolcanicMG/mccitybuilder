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
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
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
 * The Materials panel: the plan's material list with what is missing, and the panel's sizing.
 */
final class MaterialsPanel {
    private final PlannerScreen ui;

    MaterialsPanel(PlannerScreen ui) {
        this.ui = ui;
    }

    // The line panel's "Needs" row (height with its gap), and the Materials panel's height without its item rows.
    static final int MAT_ROW = 16, MAT_FIXED = PAD * 2 + 22 + 12 + 18 + 12 + 4 + 22, MAT_RH = 18;
    /** @return the Materials panel's height: its rows (3 to 9) as the screen allows */
    int matHeight() {
        int mrows = Math.max(2, Math.min(9, (ui.height - 8 - MAT_FIXED) / MAT_RH));
        return MAT_FIXED + MAT_RH * Math.max(3, Math.min(mrows, MaterialsView.view(MaterialsView.tab).rows().size()));
    }

    static String num(int n) {
        return String.format(java.util.Locale.ROOT, "%,d", n);
    }

    /** The amber / green ink of a shortfall line: bright on the dark row slot, dark on the panel grey. */
    static int shortInk(int missing, boolean dark) {
        return missing > 0 ? dark ? 0xFFFFB030 : 0xFFB36B00 : dark ? 0xFF55DD55 : 0xFF2E7D32;
    }

    /** The line panel's "Needs 2,140 items · short 340" row above the footer: amber when short, green when covered; a click opens the Materials panel. @return the y below it */
    int materialsRow(GuiGraphics g, int x, int y, int w, int mx, int my) {
        Materials.View v = MaterialsView.view(Materials.Tab.ALL);
        String t = v.need() == 0 ? Component.translatable(MaterialsView.loading() ? "mccitybuilder.materials.loading" : "mccitybuilder.materials.row_none").getString()
                : Component.translatable(v.missing() > 0 ? "mccitybuilder.materials.row_short" : "mccitybuilder.materials.row_ok", num(v.need()), num(v.missing())).getString()
                + (MaterialsView.loading() ? " …" : "");
        boolean over = mx >= x && mx < x + w && my >= y && my < y + 14;
        VanillaUi.slot(g, x, y, w, 14);
        if (over || MaterialsView.open) g.fill(x + 1, y + 1, x + w - 1, y + 13, over ? 0x40FFFFFF : 0x20FFFFFF);
        g.drawString(ui.font(), ui.fit(t, x + 4, y + 2, w - 16), x + 4, y + 3, v.need() == 0 ? 0xFFB0B0B0 : shortInk(v.missing(), true), false);
        g.drawString(ui.font(), MaterialsView.open ? "<" : ">", x + w - 10, y + 3, 0xFF555555, false);
        anchor("materials", x, y, w, 14);
        ui.hits.add(new Hit(x, y, w, 14, () -> {
            click();
            MaterialsView.open = !MaterialsView.open;
            if (MaterialsView.open) {
                editorOpen = false;
                closeSingle();
            }
        }, Component.translatable("mccitybuilder.materials.row.tip")));
        return y + MAT_ROW;
    }

    /**
     * The Materials panel (beside the line panel, where the Pieces panel opens): tabs All / Roads and walls / Huts, a
     * row per item with its icon, need, have and short (red), scrolling with the wheel, and a refresh button. Its hits go
     * to the front of {@code hits} (it is drawn over the line panel) behind a blocker over the whole panel.
     */
    void materialsPanel(GuiGraphics g, int x, int y, int w, int h, int mx, int my) {
        int before = ui.hits.size();
        ui.panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - 2 * PAD, hy = y + PAD;
        PanelIcons.draw(g, "hammer", ix, hy + 2, 1, false);
        g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.materials.title").getString(), ix + 20, hy + 5, iw - 20 - 44 - 2), ix + 20, hy + 6, VanillaUi.LABEL, false);
        int cx = ix + iw - 20, rx = cx - 22;
        VanillaUi.button(g, cx, hy, 20, 20, false, false, mx >= cx && mx < cx + 20 && my >= hy && my < hy + 20);
        g.drawString(ui.font(), "x", cx + 7, hy + 6, 0xFFFFFFFF, true);
        anchor("materials_close", cx, hy, 20, 20);
        ui.hits.add(new Hit(cx, hy, 20, 20, () -> {
            click();
            MaterialsView.open = false;
        }, Component.translatable("mccitybuilder.materials.close.tip")));
        boolean canAsk = MaterialsView.serverKnows();
        VanillaUi.button(g, rx, hy, 20, 20, false, !canAsk, canAsk && mx >= rx && mx < rx + 20 && my >= hy && my < hy + 20);
        PanelIcons.draw(g, "refresh", rx + 2, hy + 2, 1, !canAsk);
        anchor("materials_refresh", rx, hy, 20, 20);
        ui.hits.add(new Hit(rx, hy, 20, 20, () -> {
            if (!canAsk) return;
            click();
            MaterialsView.forceRefresh();
        }, Component.translatable("mccitybuilder.materials.refresh.tip")));
        Materials.View v = MaterialsView.view(MaterialsView.tab);
        int iy = hy + 22;
        String sum = v.need() == 0 ? Component.translatable(MaterialsView.loading() ? "mccitybuilder.materials.loading" : "mccitybuilder.materials.row_none").getString()
                : Component.translatable(v.missing() > 0 ? "mccitybuilder.materials.row_short" : "mccitybuilder.materials.row_ok", num(v.need()), num(v.missing())).getString();
        g.drawString(ui.font(), ui.fit(sum, ix + 1, iy, iw - 2), ix + 1, iy + 1, v.need() == 0 ? 0xFF6A6A6A : shortInk(v.missing(), false), false);
        iy += 12;
        // Tabs: All, Roads & walls, Huts (the chosen one an inset).
        Materials.Tab[] tabs = Materials.Tab.values();
        int[] tw = {44, iw - 44 - 52 - 4, 52};
        int tx = ix;
        for (int i = 0; i < tabs.length; i++) {
            Materials.Tab t = tabs[i];
            boolean on = MaterialsView.tab == t;
            VanillaUi.button(g, tx, iy, tw[i], 16, on, false, mx >= tx && mx < tx + tw[i] && my >= iy && my < iy + 16);
            String tl = Component.translatable("mccitybuilder.materials.tab." + t.name().toLowerCase(java.util.Locale.ROOT)).getString();
            VanillaUi.buttonLabel(g, ui.font(), tl, tx, iy, tw[i], 16, VanillaUi.ink(on, false));
            anchor("materials_tab_" + t.name().toLowerCase(java.util.Locale.ROOT), tx, iy, tw[i], 16);
            ui.hits.add(new Hit(tx, iy, tw[i], 16, () -> {
                click();
                MaterialsView.tab = t;
                MaterialsView.scroll = 0;
            }, ui.font().width(tl) > tw[i] - 4 ? Component.literal(tl) : null));
            tx += tw[i] + 2;
        }
        iy += 18;
        // Columns: right edges of Short, Have, Need (a scroll bar takes the last 6 units).
        int colW = 38, shortR = ix + iw - 8, haveR = shortR - colW, needR = haveR - colW, nameX = ix + 22;
        String[] heads = {"item", "need", "have", "short"};
        int[] hr = {nameX + ui.font().width(Component.translatable("mccitybuilder.materials.col.item")), needR, haveR, shortR};
        for (int i = 0; i < heads.length; i++) {
            String t = Component.translatable("mccitybuilder.materials.col." + heads[i]).getString();
            g.drawString(ui.font(), t, hr[i] - ui.font().width(t), iy, 0xFF6A6A6A, false);
        }
        g.fill(ix, iy + 10, ix + iw, iy + 11, 0xFF8B8B8B);
        iy += 12;
        int vis = (y + h - 4 - 22 - iy) / MAT_RH;
        List<Materials.Row> rows = v.rows();
        MaterialsView.scroll = Math.max(0, Math.min(MaterialsView.scroll, rows.size() - vis));
        matListBox = new int[]{ix, iy, iw, vis * MAT_RH};
        if (rows.isEmpty()) g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.materials.empty").getString(), ix + 1, iy + 3, iw - 2), ix + 1, iy + 4, 0xFF6A6A6A, false);
        for (int i = 0; i < vis && i + MaterialsView.scroll < rows.size(); i++) {
            Materials.Row r = rows.get(i + MaterialsView.scroll);
            int ry = iy + i * MAT_RH;
            ItemStack st = new ItemStack(BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(r.item())));
            g.renderItem(st, ix + 1, ry + 1);
            if (my >= ry && my < ry + MAT_RH && mx >= ix && mx < ix + iw) g.fill(ix, ry, ix + iw - 7, ry + MAT_RH, 0x30FFFFFF);
            g.drawString(ui.font(), ui.fit(st.getHoverName().getString(), nameX, ry + 4, needR - ui.font().width(num(r.need())) - nameX - 4), nameX, ry + 5, VanillaUi.LABEL, false);
            int[] vals = {r.need(), r.have(), r.missing()}, rights = {needR, haveR, shortR};
            // Hovering Have: where it comes from (you · warehouse · builders), each source once.
            String breakdown = com.volcanicmg.mccitybuilder.planner.Materials.breakdown(Component.translatable("mccitybuilder.materials.breakdown").getString(), MaterialsView.have(r.item()));
            if (i == 0) anchor("materials_have_0", haveR - colW + 2, ry, colW - 2, MAT_RH);
            ui.hits.add(new Hit(haveR - colW + 2, ry, colW - 2, MAT_RH, () -> {
            }, Component.literal(breakdown + (MaterialsView.buildersCounted() || !MaterialsView.serverKnows() ? "" : "  (" + Component.translatable("mccitybuilder.materials.no_builders").getString() + ")"))));
            for (int k = 0; k < 3; k++) {
                String t = k == 2 && vals[k] == 0 ? "-" : num(vals[k]);
                // Too wide for the column: "1.2M", the whole number on hover (the Have cell's tooltip also lists the sources).
                if (ui.font().width(t) > colW - 4) t = com.volcanicmg.mccitybuilder.planner.Materials.compact(vals[k], 0);
                g.drawString(ui.font(), t, rights[k] - ui.font().width(t), ry + 5, k == 2 ? vals[k] > 0 ? 0xFFB02020 : 0xFF6A6A6A : k == 1 && vals[k] < r.need() ? 0xFF555555 : 0xFF404040, false);
            }
        }
        if (rows.size() > vis && vis > 0) {
            int th = Math.max(8, vis * MAT_RH * vis / rows.size()), ty = iy + (vis * MAT_RH - th) * MaterialsView.scroll / (rows.size() - vis);
            VanillaUi.scroller(g, ix + iw - 6, iy, vis * MAT_RH, ty, th);
        }
        // Hint: what "have" counts (and what it doesn't), wrapped on up to two lines; a third is cut, whole on hover.
        int hint = y + h - PAD - 20;
        String hintKey = !MaterialsView.serverKnows() ? "hint_nostock" : MaterialsView.serverCountsBuilders() ? "hint" : "hint_wh";
        anchor("materials_hint", ix, hint, iw, 20);
        List<String> hl = LineHelp.wrap(Component.translatable("mccitybuilder.materials." + hintKey).getString(), iw - 2, ui.font()::width);
        for (int i = 0; i < Math.min(2, hl.size()); i++) {
            int ly = hl.size() == 1 ? hint + 5 : hint + 1 + 10 * i;
            String line = i == 1 ? String.join(" ", hl.subList(1, hl.size())) : hl.get(0);
            g.drawString(ui.font(), ui.fit(line, ix + 1, ly - 1, iw - 2), ix + 1, ly, 0xFF555555, false);
        }
        List<Hit> mine = new ArrayList<>(ui.hits.subList(before, ui.hits.size()));
        ui.hits.subList(before, ui.hits.size()).clear();
        matBlock = new Hit(x, y, w, h, BLOCK, null);
        ui.hits.add(0, matBlock);
        ui.hits.addAll(0, mine);
    }

    // The Materials panel's item list box this frame (the wheel scrolls there), or null.
    int[] matListBox;
    Hit matBlock;

    /** @return the selected segment's flat level from the layout, or MIN_VALUE */
    static int selectedFlatY() {
        int i = PlanView.selectedLine;
        return i >= 0 && i < PlanView.lineHeights.size() ? PlanView.lineHeights.get(i)[0] : Integer.MIN_VALUE;
    }

    /** @return the piece's blocks as "12 x 6 x 5" (longest side first), "" while it loads */
    static String sizeText(com.ldtteam.structurize.blueprints.v1.Blueprint bp) {
        return bp == null ? "" : Component.translatable("mccitybuilder.line.card.size", Math.max(bp.getSizeX(), bp.getSizeZ()), Math.min(bp.getSizeX(), bp.getSizeZ()),
                bp.getSizeY()).getString();
    }
}
