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
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.LinePanel.*;
import static com.volcanicmg.mccitybuilder.client.CursorLabels.*;
import static com.volcanicmg.mccitybuilder.client.PalettePanel.*;
import static com.volcanicmg.mccitybuilder.client.QueuePanel.*;
import static com.volcanicmg.mccitybuilder.client.SelectionPanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * The part picker opened from a row of the Pieces panel: which piece fills that role.
 */
final class RolePicker {
    private final PlannerScreen ui;

    RolePicker(PlannerScreen ui) {
        this.ui = ui;
    }

    // The part whose choices show as tiles (null: closed), the first row shown, its box this frame (the wheel scrolls it).
    static PieceSets.Role roleOpen;
    // The family | tool the picker opened for: another one (the set or tool changed) closes it.
    static String roleFor;
    static int roleScroll;
    int[] roleBox;
    // The Pieces rows' tip, also how a click knows it landed on a row (that click toggles the picker itself).
    static final Component ROLE_PICK_TIP = Component.translatable("mccitybuilder.line.role_pick.tip");

    /**
     * The part picker: the choices the row's arrows step through (auto, none, every piece group of the family) as
     * small 3D views, the current one framed white; a click sets the part the way the arrows do. Beside the Pieces
     * panel (left of it, else over it); rows that don't fit scroll with the wheel.
     */
    void rolePicker(GuiGraphics g, int[] pieces, int w, String pk, String famKey, String tool, int mx, int my) {
        PieceSets.Family f = PieceCatalog.familyOf(pk, famKey);
        if (f == null) return;
        String fam = f.tool() + ":" + f.key();
        if (!(fam + "|" + tool).equals(roleFor) || !java.util.Arrays.asList(EDIT_ROLES).contains(roleOpen)) {
            roleOpen = null;
            return;
        }
        PieceSets.Role role = roleOpen;
        String cur = PieceCatalog.overrides(pk).get(fam + "|" + role.name());
        List<String> choices = new ArrayList<>(java.util.Arrays.asList(null, "-"));
        for (var gr : PieceCatalog.allGroups(f)) choices.add(gr.base());
        int t = singleTile(w), rowsN = (choices.size() + SINGLE_COLS - 1) / SINGLE_COLS;
        int h = Math.min(ui.height - 8, PAD + 24 + rowsN * (t + SINGLE_GAP) + PAD);
        // Left of the Pieces panel; with no room there, over it (never over the line panel, whose 3D preview would show through).
        int x = pieces[0] - 4 - w >= 4 ? pieces[0] - 4 - w : pieces[0], y = Math.max(4, Math.min(pieces[1], ui.height - 4 - h));
        int before = ui.hits.size();
        ui.panels.add(new int[]{x, y, w, h});
        roleBox = new int[]{x, y, w, h};
        VanillaUi.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - 2 * PAD, hy = y + PAD;
        PanelIcons.draw(g, PanelIcons.forRole(tool, role), ix, hy + 2, 1, false);
        int cx = ix + iw - 20;
        g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.line.role_pick", roleName(role)).getString(), ix + 20, hy + 5, cx - 4 - ix - 20), ix + 20, hy + 6, VanillaUi.LABEL, false);
        VanillaUi.button(g, cx, hy, 20, 20, false, false, mx >= cx && mx < cx + 20 && my >= hy && my < hy + 20);
        g.drawString(ui.font(), "x", cx + 7, hy + 6, 0xFFFFFFFF, true);
        anchor("role_pick_close", cx, hy, 20, 20);
        ui.hits.add(new Hit(cx, hy, 20, 20, () -> {
            click();
            roleOpen = null;
        }, null));
        int top = hy + 24, bottom = y + h - PAD, fit = Math.max(1, (bottom - top + SINGLE_GAP) / (t + SINGLE_GAP));
        roleScroll = Math.max(0, Math.min(roleScroll, rowsN - fit));
        for (int r = roleScroll; r < rowsN && r < roleScroll + fit; r++)
            for (int c = 0; c < SINGLE_COLS; c++) {
                int k = r * SINGLE_COLS + c;
                if (k >= choices.size()) break;
                String target = choices.get(k);
                // What the choice resolves to (auto: the built-in set-up; none: nothing), as the arrows' preview shows.
                var gs = "-".equals(target) ? List.<PieceSets.Group>of()
                        : PieceCatalog.groups(pk, f, role, target == null ? PieceSets.builtIn(pk).get(fam + "|" + role.name()) : target);
                PieceSets.Piece pc = gs.isEmpty() ? null : gs.get(0).first();
                String label = target == null ? Component.translatable("mccitybuilder.line.role_auto").getString()
                        : target.equals("-") ? Component.translatable("mccitybuilder.line.role_none").getString() : target;
                ui.singlePicker.tileAt(g, ix + c * (t + SINGLE_GAP), top + (r - roleScroll) * (t + SINGLE_GAP), t, pk, pc == null ? null : pc.path(), label,
                        "role_choice_" + k, java.util.Objects.equals(cur, target), mx, my, Component.translatable("mccitybuilder.line.role_pick.set"), () -> {
                            PieceCatalog.override(pk, fam, role, target);
                            PlanView.linesChanged();
                        });
            }
        g.pose().pushPose();
        g.pose().translate(0, 0, 600);
        if (roleScroll > 0) g.drawString(ui.font(), "▲", ix + iw - 8, top - 2, 0xFFFFFFFF, true);
        if (roleScroll + fit < rowsN) g.drawString(ui.font(), "▼", ix + iw - 8, bottom - 6, 0xFFFFFFFF, true);
        g.pose().popPose();
        ui.raise(before, x, y, w, h);
    }
}
