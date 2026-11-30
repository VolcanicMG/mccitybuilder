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
import static com.volcanicmg.mccitybuilder.client.PonderScreen.*;
import static com.volcanicmg.mccitybuilder.client.PonderOverlays.*;
import static com.volcanicmg.mccitybuilder.client.PonderStage.*;

/**
 * Drawing helpers of the ponder screen: solid colours and easing, and the small icons, rings and pointers.
 */
final class PonderDraw {
    private PonderDraw() {
    }

    static final Map<String, int[]> SOLID = new HashMap<>();

    /** @return the box of a piece's blocks (air and substitution left out) in its blueprint: {x0, y0, z0, x1, y1, z1} */
    static int[] solid(String key, com.ldtteam.structurize.blueprints.v1.Blueprint bp) {
        return SOLID.computeIfAbsent(key, k -> {
            int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            for (int y = 0; y < bp.getSizeY(); y++)
                for (int z = 0; z < bp.getSizeZ(); z++)
                    for (int x = 0; x < bp.getSizeX(); x++) {
                        BlockState st = bp.getBlockState(new net.minecraft.core.BlockPos(x, y, z));
                        if (st.isAir() || st.getBlock() == com.ldtteam.structurize.blocks.ModBlocks.blockSubstitution.get()) continue;
                        b[0] = Math.min(b[0], x);
                        b[1] = Math.min(b[1], y);
                        b[2] = Math.min(b[2], z);
                        b[3] = Math.max(b[3], x);
                        b[4] = Math.max(b[4], y);
                        b[5] = Math.max(b[5], z);
                    }
            return b[0] == Integer.MAX_VALUE ? new int[]{0, 0, 0, bp.getSizeX() - 1, bp.getSizeY() - 1, bp.getSizeZ() - 1} : b;
        });
    }

    static int[][] cellsOf(Ponder.Seg s) {
        int n = Math.max(Math.abs(s.x1() - s.x0()), Math.abs(s.z1() - s.z0())), dx = Integer.signum(s.x1() - s.x0()), dz = Integer.signum(s.z1() - s.z0());
        int[][] out = new int[n + 1][];
        for (int k = 0; k <= n; k++) out[k] = new int[]{s.x0() + dx * k, s.z0() + dz * k};
        return out;
    }

    static Ponder.Seg moveEnd(Ponder.Seg s, int x, int z, int dx, int dz) {
        if (s.x1() == x && s.z1() == z) return new Ponder.Seg(s.x0(), s.z0(), x + dx, z + dz, s.fit(), s.fill(), s.height(), s.dy(), s.gap(), s.ghost(), s.flip());
        if (s.x0() == x && s.z0() == z) return new Ponder.Seg(x + dx, z + dz, s.x1(), s.z1(), s.fit(), s.fill(), s.height(), s.dy(), s.gap(), s.ghost(), s.flip());
        return s;
    }

    static int colour(String c) {
        return switch (c) {
            case "red" -> 0xFFFF4040;
            case "cyan" -> 0xFF40E6FF;
            case "white" -> 0xFFFFFFFF;
            case "grey" -> 0x808C8C8C;
            default -> 0xFF4DFF4D;
        };
    }

    static float clamp01(float t) {
        return Math.max(0, Math.min(1, t));
    }

    static float easeOut(float t) {
        t = clamp01(t);
        return 1 - (1 - t) * (1 - t) * (1 - t);
    }

    /** Ease out with a slight overshoot (Create's pieces settle like this). */
    static float easeOutBack(float t) {
        t = clamp01(t);
        float c1 = 1.4f, c3 = c1 + 1;
        return 1 + c3 * (t - 1) * (t - 1) * (t - 1) + c1 * (t - 1) * (t - 1);
    }

    static float easeInOut(float t) {
        t = clamp01(t);
        return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2;
    }

    static int alpha(int argb, float a) {
        return (Math.round((argb >>> 24) * clamp01(a)) << 24) | argb & 0xFFFFFF;
    }

    static String id(PieceView.Part q) {
        return q.key() + "@" + q.x() + "," + q.y() + "," + q.z();
    }

    /** @return a scene point on screen (GUI px) */
    static float[] project(Matrix4f m, float x, float y, float z) {
        Vector3f v = m.transformPosition(x, y, z, new Vector3f());
        return new float[]{v.x, v.y};
    }

    /** A {@link Ponder#ICONS} icon, {@code px} GUI pixels per icon pixel. */
    static void icon(GuiGraphics g, String id, int x, int y, int px) {
        String[] rows = Ponder.ICONS.get(id);
        if (rows == null) return;
        for (int r = 0; r < rows.length; r++)
            for (int c = 0; c < rows[r].length(); c++) {
                int col = Ponder.iconColor(rows[r].charAt(c));
                if (col != 0) g.fill(x + c * px, y + r * px, x + c * px + px, y + r * px + px, col);
            }
    }

    static void diamond(GuiGraphics g, int x, int y, int r, float a) {
        for (int d = -r; d <= r; d++) {
            int half = r - Math.abs(d);
            g.fill(x - half - 1, y + d, x + half + 2, y + d + 1, alpha(0xFF202020, a));
            if (half > 0) g.fill(x - half, y + d, x + half + 1, y + d + 1, alpha(0xFFF0A020, a));
        }
    }

    static void ring(GuiGraphics g, int cx, int cy, int r, int c) {
        for (int i = 0; i < 32; i++) {
            double an = i * Math.PI / 16;
            int px = cx + (int) Math.round(Math.cos(an) * r), py = cy + (int) Math.round(Math.sin(an) * r);
            g.fill(px, py, px + 1, py + 1, c);
        }
    }

    /** A {@link Ponder#CURSORS} pointer, 1 GUI pixel per pixel, its top left (the tip) at (x, y). */
    static void pointer(GuiGraphics g, String kind, int x, int y) {
        icon(g, Ponder.CURSORS.get(kind), x, y);
    }

    /** Pixel art rows ({@link Ponder#iconColor}), 1 GUI pixel per pixel, top left at (x, y). */
    static void icon(GuiGraphics g, String[] rows, int x, int y) {
        for (int r = 0; r < rows.length; r++)
            for (int c = 0; c < rows[r].length(); c++) {
                int col = Ponder.iconColor(rows[r].charAt(c));
                if (col != 0) g.fill(x + c, y + r, x + c + 1, y + r + 1, col);
            }
    }

    static void line(GuiGraphics g, int x0, int y0, int x1, int y1, int c) {
        int n = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
        for (int i = 0; i <= n; i++) {
            int px = x0 + (x1 - x0) * i / Math.max(1, n), py = y0 + (y1 - y0) * i / Math.max(1, n);
            g.fill(px, py, px + 1, py + 1, c);
        }
    }
}
