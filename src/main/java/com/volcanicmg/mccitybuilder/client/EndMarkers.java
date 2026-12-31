package com.volcanicmg.mccitybuilder.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.planner.EndMark;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanRoute;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.client.gui.screens.Screen;

/**
 * The road / wall tool's snap-endpoint markers: at every open end the tool can join, the end FACE of the segment's last piece
 * glows faint cyan, corner brackets frame it and two solid chevrons lie past it pointing the way a new segment continues; near the
 * cursor the face pulses, the brackets are opaque, the chevrons march and a dashed pull line runs to the face; snapped, the face
 * and brackets are green (the chevrons hide) and a badge names the joint with the joint check's verdict; an end that can't take the
 * segment turns amber with an X on the face and says why. Only what is drawn: the snapping itself is {@link LineView}'s, unchanged.
 */
final class EndMarkers {
    /** An open end: its cell, the direction a new segment continues in (out of the end), and its segment. */
    record Marker(int x, int z, int dx, int dz, Plan.Line line, Face face) {
    }

    private static List<Marker> cache = List.of();
    private static List<Object> cacheKey = List.of();

    private EndMarkers() {
    }

    /** @return the tool's open ends, worked out again only when the plan, its layout or the tool changed */
    static List<Marker> all() {
        List<Object> key = List.of(PlanView.layoutVersion, PlanView.lines.size(), String.valueOf(LineView.tool), PlanView.builtVersion, Plan.away);
        if (key.equals(cacheKey)) return cache;
        cacheKey = key;
        List<Marker> out = new ArrayList<>();
        if (LineView.tool != null)
            for (Plan.Line l : PlanView.lines) {
                if (!l.tool().equals(LineView.tool) || Plan.isAway(l)) continue;
                for (int k = 0; k < 2; k++) {
                    int[] e = l.ends()[k], o = l.ends()[1 - k];
                    int dx = Integer.signum(e[0] - o[0]), dz = Integer.signum(e[1] - o[1]);
                    if (dx == 0 && dz == 0 || endCount(e) != 1) continue;
                    out.add(new Marker(e[0], e[1], dx, dz, l, face(l, e[0], e[1], dx, dz)));
                }
            }
        cache = out;
        return out;
    }

    private static int endCount(int[] c) {
        int n = 0;
        for (Plan.Line l : PlanView.lines) if (!Plan.isAway(l)) for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1]) n++;
        return n;
    }

    /** @return the direction the new segment would leave the end in (toward the chain's start), or -1 when not drawing */
    private static int incoming(Marker m) {
        int[] c = cellOf(m);
        // The chain's own start is no target (nothing joins an end to itself).
        return LineView.start == null || LineView.start[0] == c[0] && LineView.start[1] == c[1] ? -1 : PieceLayout.dir(c, LineView.start);
    }

    /** @return where the joint forms: the end's cell, or the cell the end moves to when the cursor snapped onto a moving free end */
    private static int[] cellOf(Marker m) {
        return LineView.end != null && LineSnapView.snappedTo(m.x(), m.z()) ? LineView.end : new int[]{m.x(), m.z()};
    }

    /** @return the roles the joint there would use, for the arms it would have (empty for a plain continuation) */
    private static List<PieceSets.Role> roles(Marker m, int in) {
        Set<Integer> arms = PlanRoute.arms(PlanView.lines, new int[]{m.x(), m.z()});
        String joint = EndMark.joint(arms, in, m.line().towers());
        if (joint.equals("straight") || joint.equals("end")) return List.of();
        return PieceLayout.jointRoles(Plan.J_AUTO, arms.size() + 1, false, m.line().towers());
    }

    /** @return the joint word the new segment makes at the end (see {@link EndMark#joint}), or null when not drawing */
    static String joint(Marker m) {
        int in = incoming(m);
        return in < 0 ? null : EndMark.joint(PlanRoute.arms(PlanView.lines, new int[]{m.x(), m.z()}), in, m.line().towers());
    }

    /** @return the reason the end can't take the segment (lang text), or null when it can (or nothing is being drawn) */
    static String blocked(Marker m) {
        int in = incoming(m);
        if (in < 0) return null;
        Set<Integer> arms = PlanRoute.arms(PlanView.lines, new int[]{m.x(), m.z()});
        if (arms.contains(in)) return net.minecraft.network.chat.Component.translatable("mccitybuilder.line.on_arm").getString();
        List<PieceSets.Role> rs = roles(m, in);
        if (!rs.isEmpty() && !PieceCatalogSetup.hasPiece(m.line(), rs)) {
            String w = net.minecraft.network.chat.Component.translatable("mccitybuilder.endpoint.word." + joint(m)).getString();
            return net.minecraft.network.chat.Component.translatable("mccitybuilder.endpoint.no_piece", w.length() > 1 ? w.toLowerCase(java.util.Locale.ROOT) : w).getString();
        }
        return null;
    }

    private static boolean snappedHere(Marker m) {
        if (!LineSnapView.snappedTo(m.x(), m.z())) return false;
        String s = LineSnapView.snap;
        return "joint".equals(s) || "end".equals(s) || "join_moved".equals(s) || "tower".equals(s) || "connect".equals(s) && LineSnapView.connectingTo(m.x(), m.z());
    }

    /** @return the marker's state this frame */
    static EndMark.State state(Marker m) {
        if (LineView.start == null) return EndMark.State.FAINT;
        boolean near = LineSnapView.cursor != null && EndMark.near(LineSnapView.cursor[0], LineSnapView.cursor[1], m.x(), m.z(), LineView.captureR, EndMark.NEAR_RADII);
        if (snappedHere(m)) return blocked(m) != null ? EndMark.State.BLOCKED : EndMark.State.SNAPPED;
        if (!near) return EndMark.State.FAINT;
        // Shift: any length, no magnet: the ends stay marked but nothing pulls.
        if (Screen.hasShiftDown()) return EndMark.State.FAINT;
        return blocked(m) != null ? EndMark.State.BLOCKED : EndMark.State.NEAR;
    }

    /** @return the joint check's verdict for the joint drawn at the end (from the live layout), or null when none is known yet */
    static EndMark.Verdict verdict(Marker m) {
        int[] cc = cellOf(m);
        long c = Plan.cell(cc[0], cc[1]);
        Double match = LineView.liveMatch.get(c);
        return match == null ? null : EndMark.verdict(match, LineView.liveGapAir.contains(c));
    }

    // ---- drawing: the open end face of the segment's last piece, corner brackets round it, chevrons past it ----

    private static final net.minecraft.client.renderer.RenderType QUADS = net.minecraft.client.renderer.RenderType.create("mccitybuilder_endmark",
            com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR, com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS, 4096, false, true,
            net.minecraft.client.renderer.RenderType.CompositeState.builder().setShaderState(net.minecraft.client.renderer.RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(net.minecraft.client.renderer.RenderStateShard.TRANSLUCENT_TRANSPARENCY).setCullState(net.minecraft.client.renderer.RenderStateShard.NO_CULL)
                    .setDepthTestState(net.minecraft.client.renderer.RenderStateShard.LEQUAL_DEPTH_TEST).setWriteMaskState(net.minecraft.client.renderer.RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));

    /** An open end's face: the plane's two horizontal ends (x0, z0)-(x1, z1), its bottom and top y, and the outward direction. */
    record Face(double x0, double z0, double x1, double z1, double yLo, double yHi, int dx, int dz) {
    }

    /** @return the end face of the marker's last piece (its real width and height on the open side), a 3-wide stub on the cell when the layout has none yet */
    private static Face face(Plan.Line l, int mx, int mz, int mdx, int mdz) {
        // (Worked out once per layout in all(): the line is found by identity, not by a record equals against every line.)
        int li = -1;
        for (int i = 0; i < PlanView.lines.size(); i++) if (PlanView.lines.get(i) == l) li = i;
        int[] bx = null;
        // A road is flat: its face is the surface edge (the blueprint box above it is air), a wall's is its real height.
        boolean road = l.tool().equals("road");
        int y0 = LineFloor.at(l, mx, mz), h = road ? 1 : 3;
        if (li >= 0 && li < PlanView.linePieces.size())
            for (PieceCatalog.Placed p : PlanView.linePieces.get(li)) {
                int[] b = p.box();
                if (mx >= b[0] && mx <= b[2] && mz >= b[1] && mz <= b[3] && (bx == null || !p.joint())) {
                    bx = b;
                    y0 = Math.max(p.y0(), p.level() - 1);
                    h = road ? 1 : Math.max(2, Math.min(7, p.y0() + p.h() - y0));
                }
            }
        if (bx == null) bx = mdx != 0 ? new int[]{mx, mz - 1, mx, mz + 1} : new int[]{mx - 1, mz, mx + 1, mz};
        double yLo = y0, yHi = y0 + h;
        if (mdx != 0) {
            double x = mdx > 0 ? bx[2] + 1 : bx[0];
            return new Face(x, bx[1], x, bx[3] + 1, yLo, yHi, mdx, 0);
        }
        double z = mdz > 0 ? bx[3] + 1 : bx[1];
        return new Face(bx[0], z, bx[2] + 1, z, yLo, yHi, 0, mdz);
    }

    private static void seg(PoseStack pose, VertexConsumer out, double x0, double y0, double z0, double x1, double y1, double z1, float[] c, float a) {
        var m = pose.last();
        float dx = (float) (x1 - x0), dy = (float) (y1 - y0), dz = (float) (z1 - z0), n = Math.max(1e-4f, (float) Math.sqrt(dx * dx + dy * dy + dz * dz));
        out.addVertex(m, (float) x0, (float) y0, (float) z0).setColor(c[0], c[1], c[2], a).setNormal(m, dx / n, dy / n, dz / n);
        out.addVertex(m, (float) x1, (float) y1, (float) z1).setColor(c[0], c[1], c[2], a).setNormal(m, dx / n, dy / n, dz / n);
    }

    private static final float[] CYAN = {0.3f, 0.9f, 1f}, GREEN = {0.37f, 0.89f, 0.42f}, AMBER = {1f, 0.7f, 0.28f};

    private static float[] colour(EndMark.State st) {
        return st == EndMark.State.SNAPPED ? GREEN : st == EndMark.State.BLOCKED ? AMBER : CYAN;
    }

    /** One arrowhead triangle as a degenerate quad (no allocation). */
    private static void tri(VertexConsumer q, org.joml.Matrix4f mat, float y, float[] c, float a, double x0, double z0, double x1, double z1, double x2, double z2) {
        q.addVertex(mat, (float) x0, y, (float) z0).setColor(c[0], c[1], c[2], a);
        q.addVertex(mat, (float) x1, y, (float) z1).setColor(c[0], c[1], c[2], a);
        q.addVertex(mat, (float) x2, y, (float) z2).setColor(c[0], c[1], c[2], a);
        q.addVertex(mat, (float) x2, y, (float) z2).setColor(c[0], c[1], c[2], a);
    }

    private static double scale() {
        double above = PlannerCamera.drone == null || FlyCamera.on ? 10 : PlannerCamera.drone.altitude - LineView.groundY((int) Math.floor(PlannerCamera.drone.x), (int) Math.floor(PlannerCamera.drone.z));
        return EndMark.scale(above);
    }

    /** The brackets (L-shaped line pairs at the face's four corners), the X of a blocked end and the dashed pull line, in the lines buffer. */
    static void render(PoseStack pose, VertexConsumer out) {
        if (!LineView.active() || LineEdit.edit || RouteView.on) return;
        double sc = scale(), leg = 0.45 * sc;
        float pulse = 0.65f + 0.35f * (float) Math.sin(System.currentTimeMillis() / 220.0);
        for (Marker m : all()) {
            EndMark.State st = state(m);
            Face f = m.face();
            float[] c = colour(st);
            float a = st == EndMark.State.FAINT ? 0.6f : 1f;
            double o = 0.05, ox = f.dx() * o, oz = f.dz() * o, len = Math.hypot(f.x1() - f.x0(), f.z1() - f.z0());
            double ux = len == 0 ? 0 : (f.x1() - f.x0()) / len, uz = len == 0 ? 0 : (f.z1() - f.z0()) / len;
            double lg = Math.min(leg, Math.min(len, f.yHi() - f.yLo()) / 2.5);
            for (int cu = 0; cu < 2; cu++)
                for (int cy = 0; cy < 2; cy++) {
                    double px = (cu == 0 ? f.x0() : f.x1()) + ox, pz = (cu == 0 ? f.z0() : f.z1()) + oz, py = cy == 0 ? f.yLo() : f.yHi();
                    double su = cu == 0 ? 1 : -1, sy = cy == 0 ? 1 : -1;
                    seg(pose, out, px, py, pz, px + ux * lg * su, py, pz + uz * lg * su, c, a);
                    seg(pose, out, px, py, pz, px, py + lg * sy, pz, c, a);
                }
            if (st == EndMark.State.BLOCKED) {
                double mx = (f.x0() + f.x1()) / 2 + ox, mz = (f.z0() + f.z1()) / 2 + oz, k = Math.min(len, f.yHi() - f.yLo()) * 0.3, my = (f.yLo() + f.yHi()) / 2;
                seg(pose, out, mx - ux * k, my - k, mz - uz * k, mx + ux * k, my + k, mz + uz * k, c, 1f);
                seg(pose, out, mx - ux * k, my + k, mz - uz * k, mx + ux * k, my - k, mz + uz * k, c, 1f);
            }
            if (st == EndMark.State.NEAR && LineSnapView.cursor != null) {
                // A thin dashed pull line from the cursor to the face centre.
                double cx = (f.x0() + f.x1()) / 2, cz = (f.z0() + f.z1()) / 2, cy = f.yLo() + 0.6;
                double gx = LineSnapView.cursor[0], gz = LineSnapView.cursor[1], gy = LineView.groundY((int) Math.floor(gx), (int) Math.floor(gz)) + 0.6;
                int dashes = 14;
                for (int i = 0; i < dashes; i += 2) {
                    double t0 = i / (double) dashes, t1 = (i + 1) / (double) dashes;
                    seg(pose, out, gx + (cx - gx) * t0, gy + (cy - gy) * t0, gz + (cz - gz) * t0, gx + (cx - gx) * t1, gy + (cy - gy) * t1, gz + (cz - gz) * t1, c, 0.5f + 0.4f * pulse);
                }
            }
        }
    }

    /** The glowing face and the solid chevrons (quads; a translucent pass of their own, called after the lines batch is flushed). */
    static void renderQuads(PoseStack pose, net.minecraft.client.renderer.MultiBufferSource.BufferSource buffers) {
        if (!LineView.active() || LineEdit.edit || RouteView.on) return;
        List<Marker> ms = all();
        if (ms.isEmpty()) return;
        VertexConsumer q = buffers.getBuffer(QUADS);
        var mat = pose.last().pose();
        double sc = scale();
        long now = System.currentTimeMillis();
        float pulse = 0.65f + 0.35f * (float) Math.sin(now / 220.0);
        for (Marker m : ms) {
            EndMark.State st = state(m);
            Face f = m.face();
            float[] c = colour(st);
            float fa = switch (st) {
                case FAINT -> 0.24f;
                case NEAR -> 0.32f + 0.18f * pulse;
                case SNAPPED -> 0.6f;
                case BLOCKED -> 0.45f;
            };
            // Just outside the open face (never inside the piece, where the blocks would hide it).
            double o = 0.04, ox = f.dx() * o, oz = f.dz() * o;
            q.addVertex(mat, (float) (f.x0() + ox), (float) f.yLo(), (float) (f.z0() + oz)).setColor(c[0], c[1], c[2], fa);
            q.addVertex(mat, (float) (f.x1() + ox), (float) f.yLo(), (float) (f.z1() + oz)).setColor(c[0], c[1], c[2], fa);
            q.addVertex(mat, (float) (f.x1() + ox), (float) f.yHi(), (float) (f.z1() + oz)).setColor(c[0], c[1], c[2], fa);
            q.addVertex(mat, (float) (f.x0() + ox), (float) f.yHi(), (float) (f.z0() + oz)).setColor(c[0], c[1], c[2], fa);
            if (st == EndMark.State.SNAPPED) continue;
            // Two chevrons lie flat just past the end; near, they march outward one after the other.
            double cx = (f.x0() + f.x1()) / 2, cz = (f.z0() + f.z1()) / 2, y = LineFloor.at(m.line(), m.x(), m.z()) + 0.07, px = -f.dz(), pz = f.dx();
            // Sized to the face (never wider than a third of it each side), however far the camera is: a hint, not a banner.
            double fw = Math.hypot(f.x1() - f.x0(), f.z1() - f.z0()), wing = Math.max(0.3, Math.min(0.7 * sc, fw * 0.3)), depth = Math.max(0.35, Math.min(0.75 * sc, fw * 0.3));
            for (int k = 0; k < 2; k++) {
                double at = 0.35 + k * (depth * 1.5);
                float ca = st == EndMark.State.NEAR ? (float) Math.max(0.15, 1 - Math.abs(((now / 500.0 - k * 0.45) % 1 + 1) % 1 - 0.5) * 2) : st == EndMark.State.BLOCKED ? 0.3f : 0.55f - k * 0.15f;
                double tx = cx + f.dx() * (at + depth), tz = cz + f.dz() * (at + depth);
                double ax = cx + f.dx() * at + px * wing, az = cz + f.dz() * at + pz * wing, bx2 = cx + f.dx() * at - px * wing, bz2 = cz + f.dz() * at - pz * wing;
                double nx = cx + f.dx() * (at + depth * 0.35), nz = cz + f.dz() * (at + depth * 0.35);
                // The arrowhead (tip, wing, notch, wing) as two triangles.
                tri(q, mat, (float) y, c, ca, tx, tz, ax, az, nx, nz);
                tri(q, mat, (float) y, c, ca, tx, tz, nx, nz, bx2, bz2);
            }
        }
        buffers.endBatch(QUADS);
    }

    /** @return one line per marker for the dev bridge: cell, outward direction, state, the joint, the verdict, why it is blocked */
    static String dump() {
        StringBuilder sb = new StringBuilder();
        for (Marker m : all()) {
            EndMark.State st = state(m);
            sb.append(m.x()).append(',').append(m.z()).append(" dir=").append(m.dx()).append(',').append(m.dz()).append(' ').append(st.name().toLowerCase(java.util.Locale.ROOT));
            String j = joint(m);
            if (j != null) sb.append(" joint=").append(j);
            EndMark.Verdict v = verdict(m);
            if (v != null) sb.append(" verdict=").append(v.name().toLowerCase(java.util.Locale.ROOT));
            String why = blocked(m);
            if (why != null) sb.append(" why=").append(why);
            sb.append('\n');
        }
        sb.append("snap=").append(LineSnapView.snap).append(" end=").append(java.util.Arrays.toString(LineView.end)).append(" start=").append(java.util.Arrays.toString(LineView.start))
                .append(" cursor=").append(java.util.Arrays.toString(LineSnapView.cursor)).append(" r=").append(LineView.captureR);
        return sb.toString();
    }
}
