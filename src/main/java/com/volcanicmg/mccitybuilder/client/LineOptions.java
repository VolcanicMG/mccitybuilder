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
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineView.*;
import static com.volcanicmg.mccitybuilder.client.LineRender.*;
import static com.volcanicmg.mccitybuilder.client.LineWheel.*;
import static com.volcanicmg.mccitybuilder.client.LineActions.*;
import static com.volcanicmg.mccitybuilder.client.LineSnapView.*;
import static com.volcanicmg.mccitybuilder.client.LineUndo.*;
import static com.volcanicmg.mccitybuilder.client.LineSingle.*;
import static com.volcanicmg.mccitybuilder.client.LineJointMenu.*;
import static com.volcanicmg.mccitybuilder.client.LineEdit.*;

/**
 * The line tool's options (family, level, flip, height): applied to the selected planned segment if any, else to the next segments.
 */
final class LineOptions {
    private LineOptions() {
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
    static void setSelected(Plan.Line n) {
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
}
