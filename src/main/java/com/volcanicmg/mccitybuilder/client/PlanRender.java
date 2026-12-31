package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.api.RotationMirror;
import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.ldtteam.structurize.storage.StructurePacks;
import com.ldtteam.structurize.storage.rendering.RenderingCache;
import com.ldtteam.structurize.storage.rendering.types.BlueprintPreviewData;
import com.minecolonies.api.colony.IColonyView;
import com.minecolonies.api.colony.buildings.views.IBuildingView;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.volcanicmg.mccitybuilder.planner.Plan;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import static com.volcanicmg.mccitybuilder.client.PlanView.*;
import static com.volcanicmg.mccitybuilder.client.PlanSingles.*;
import static com.volcanicmg.mccitybuilder.client.PlanCommit.*;
import static com.volcanicmg.mccitybuilder.client.PlanLines.*;
import static com.volcanicmg.mccitybuilder.client.PlanBatches.*;

/**
 * Plan mode's per-frame work: footprint boxes, conflicts and previews, the world outlines of entries, pieces and gaps.
 */
final class PlanRender {
    private PlanRender() {
    }

    // ---- per frame: boxes, conflicts, previews ----

    /** @return the planned blueprint rotated for this entry, or null while it loads (starts the load) */
    private static Blueprint blueprint(Plan.Entry e) {
        return blueprint(e.pack(), e.path(), e.rot());
    }

    /**
     * @return the blueprint turned to the RotationMirror ordinal, or null while it loads (starts the load) or when
     * it can't be read; one per pack|path|rot for this connection (colony mates' previews share it)
     */
    static Blueprint blueprint(String pack, String path, int rot) {
        Minecraft mc = Minecraft.getInstance();
        String key = pack + "|" + path + "|" + rot;
        Blueprint done = rotated.get(key);
        if (done != null || mc.level == null || StructurePacks.getStructurePack(pack) == null) return done;
        CompletableFuture<Blueprint> f = loads.computeIfAbsent(key, k -> StructurePacks.getBlueprintFuture(pack, path, true, mc.level.registryAccess()));
        if (!f.isDone()) return null;
        Blueprint bp = f.isCompletedExceptionally() ? null : f.getNow(null);
        if (bp == null) return null;
        bp.setRotationMirror(RotationMirror.values()[Math.floorMod(rot, RotationMirror.values().length)], mc.level);
        rotated.put(key, bp);
        return bp;
    }

    /** Keeps boxes in step with rotations and levels, recomputes conflicts and the Structurize previews. */
    static void refresh() {
        IColonyView colony = Planner.colony();
        if (colony == null) return;
        for (int i = 0; i < entries.size(); i++) {
            Plan.Entry e = entries.get(i);
            Blueprint bp = blueprint(e);
            if (bp == null) continue;
            int[] r = boundsOf(bp), box = {e.x() + r[0], e.y() + r[1], e.z() + r[2], e.x() + r[3], e.y() + r[4], e.z() + r[5]};
            if (!java.util.Arrays.equals(box, e.box())) {
                entries.set(i, e.with(e.path(), e.level(), e.rot(), box));
                dirty = true;
                // A single's box changed: its clash record (keyed by the entry) is worked out again.
                if (e.single()) linesDirty = true;
            }
        }
        // Single pieces show with the road / wall tools too: a tool turned on or off queues the previews again.
        boolean singles = LineView.active();
        if (singles != singlesShown) dirty = true;
        singlesShown = singles;
        // Plan mode off with nothing shown: stay dirty, so turning it on queues the previews again.
        if (!dirty || !on && !singles && previews == 0) return;
        List<int[]> buildings = new ArrayList<>();
        for (IBuildingView b : colony.getClientBuildingManager().getBuildings().values()) buildings.add(Planner.box(b));
        conflicts = Plan.conflicts(entries, buildings, Planner.claimed());
        // Structurize previews, one key per entry; stale keys removed.
        for (int i = 0; i < Math.max(previews, entries.size()); i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_plan_" + i);
        previews = 0;
        boolean allLoaded = true;
        if (on || singles)
            for (int i = 0; i < entries.size(); i++) {
                Plan.Entry e = entries.get(i);
                if (!on && !e.single()) continue;
                Blueprint bp = blueprint(e);
                if (bp == null) {
                    allLoaded = false;
                    continue;
                }
                BlueprintPreviewData data = new BlueprintPreviewData(false);
                data.setRenderBlocksNice(true);
                // Turn first: setBlueprint applies the turn to the (shared) blueprint once, not NONE then back.
                data.setRotationMirror(RotationMirror.values()[e.rot()]);
                data.setBlueprint(bp);
                data.setPos(new BlockPos(e.x(), e.y(), e.z()));
                RenderingCache.queue(Planner.PREVIEW_KEY + "_plan_" + i, data);
                previews = i + 1;
            }
        dirty = !allLoaded;
    }

    /** Footprint outlines: white when selected, green when buildable, red with a conflict. */
    static void renderWorld(PoseStack pose, VertexConsumer lines) {
        // Lines whose set is gone: an amber box along the segment (open Set up pieces to give them one).
        if (on || LineView.active())
            for (Plan.Line l : PlanView.lines)
                if (PieceCatalog.familyMissing(l)) {
                    int[] box = {Math.min(l.x0(), l.x1()), Math.min(l.z0(), l.z1()), Math.max(l.x0(), l.x1()), Math.max(l.z0(), l.z1())};
                    if (Planner.groundAt((box[0] + box[2]) / 2, (box[1] + box[3]) / 2) != null) gap(pose, lines, box, LineFloor.at(l, (box[0] + box[2]) / 2, (box[1] + box[3]) / 2) + 1);
                }
        if (on || LineView.active())
            for (int i = 0; i < linePieces.size() && i < PlanView.lines.size(); i++) {
                List<Boolean> bs = i < pieceBad.size() ? pieceBad.get(i) : List.of();
                boolean hover = LineEdit.edit ? LineEdit.hoverPreview(net.minecraft.client.gui.screens.Screen.hasAltDown()).contains(i) : i == LineView.hoverLine;
                if (LineEdit.selected(i)) {
                    outline(pose, lines, linePieces.get(i), List.of(), false, 0.25f, 0.9f, 1f, 1f);
                    continue;
                }
                if (PlanView.lines.get(i).built() && !hover && i != selectedLine) {
                    // Built records: faint grey, no ghost (the real wall is there).
                    outline(pose, lines, linePieces.get(i), List.of(), false, 0.55f, 0.55f, 0.55f, 0.5f);
                    continue;
                }
                if (hover) outline(pose, lines, linePieces.get(i), List.of(), false, 1f, 0.9f, 0.5f, 0.8f);
                else outline(pose, lines, linePieces.get(i), bs, i == selectedLine);
                if (i < lineGaps.size() && lineGaps.get(i) != null && !linePieces.get(i).isEmpty()) gap(pose, lines, lineGaps.get(i), gapY(linePieces.get(i), lineGaps.get(i)));
                if (i < lineSteep.size() && lineSteep.get(i) != null) gap(pose, lines, lineSteep.get(i), lineSteep.get(i)[4]);
                floating(pose, lines, linePieces.get(i));
            }
        // Other players' built pieces: faint grey like built records (select one to delete it).
        if (on || LineView.active()) drawOthers(pose);
        if (!on && !LineView.active()) return;
        for (int i = 0; i < entries.size(); i++) {
            Plan.Entry e = entries.get(i);
            if (!on && !e.single()) continue;
            boolean bad = i < conflicts.size() && conflicts.get(i) != Plan.Conflict.NONE || singleBad.contains(e);
            AABB box = new AABB(e.minX(), e.minY(), e.minZ(), e.maxX() + 1, e.maxY() + 1, e.maxZ() + 1).inflate(0.04);
            if (i == selected && (on || singleSelected())) LevelRenderer.renderLineBox(pose, lines, box, 1f, 1f, 1f, 1f);
            // Edit: the single under the cursor, as a hovered segment shows.
            else if (LineEdit.edit && i == LineSingle.hoverSingle) LevelRenderer.renderLineBox(pose, lines, box, 1f, 0.9f, 0.5f, 0.9f);
            else LevelRenderer.renderLineBox(pose, lines, box, bad ? 1f : 0.3f, bad ? 0.25f : 1f, bad ? 0.25f : 0.3f, 0.9f);
        }
    }

    // Others' outlines as one GPU buffer around a block origin, made again only for a new otherPlaced (thousands of
    // boxes written into the line batch every frame cost several ms).
    private static com.mojang.blaze3d.vertex.VertexBuffer otherVbo;
    private static List<PieceCatalog.Placed> otherVboFor;
    private static BlockPos otherVboAt = BlockPos.ZERO;

    /** Draws other players' pieces' grey outlines from the cached buffer (rebuilt when {@link #greyPlaced} changed). */
    private static void drawOthers(PoseStack pose) {
        List<PieceCatalog.Placed> ps = greyPlaced;
        if (ps != otherVboFor) {
            otherVboFor = ps;
            if (otherVbo != null) otherVbo.close();
            otherVbo = null;
            if (ps.isEmpty()) return;
            otherVboAt = ps.get(0).anchor();
            try (var bytes = new com.mojang.blaze3d.vertex.ByteBufferBuilder(ps.size() * 24 * 32)) {
                var bb = new com.mojang.blaze3d.vertex.BufferBuilder(bytes, com.mojang.blaze3d.vertex.VertexFormat.Mode.LINES,
                        com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_NORMAL);
                PoseStack at = new PoseStack();
                at.translate(-otherVboAt.getX(), -otherVboAt.getY(), -otherVboAt.getZ());
                outline(at, bb, ps, List.of(), false, 0.55f, 0.55f, 0.55f, 0.5f);
                var mesh = bb.build();
                if (mesh == null) return;
                otherVbo = new com.mojang.blaze3d.vertex.VertexBuffer(com.mojang.blaze3d.vertex.VertexBuffer.Usage.STATIC);
                otherVbo.bind();
                otherVbo.upload(mesh);
                com.mojang.blaze3d.vertex.VertexBuffer.unbind();
            }
        }
        if (otherVbo == null) return;
        // The batched lines' own transform: the level's model-view, then this pose (camera offset), then the buffer's origin.
        var mv = new org.joml.Matrix4f(com.mojang.blaze3d.systems.RenderSystem.getModelViewMatrix()).mul(pose.last().pose())
                .translate(otherVboAt.getX(), otherVboAt.getY(), otherVboAt.getZ());
        net.minecraft.client.renderer.RenderType.lines().setupRenderState();
        otherVbo.bind();
        otherVbo.drawWithShader(mv, com.mojang.blaze3d.systems.RenderSystem.getProjectionMatrix(), net.minecraft.client.renderer.GameRenderer.getRendertypeLinesShader());
        com.mojang.blaze3d.vertex.VertexBuffer.unbind();
        net.minecraft.client.renderer.RenderType.lines().clearRenderState();
    }

    static void hide() {
        PieceCatalogSetup.clearDrafts();
        LineJointMenu.closeJointMenu(false);
        RouteView.reset();
        LineView.clearLive();
        for (int i = 0; i < linePreviews; i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_piece_" + i);
        linePreviews = 0;
        linesDirty = true;
        for (int i = 0; i < previews; i++) RenderingCache.removeBlueprint(Planner.PREVIEW_KEY + "_plan_" + i);
        previews = 0;
        dirty = true;
    }

    /**
     * One outline per piece, the height of its blueprint box (inset, so neighbours stay apart): white when its segment
     * is selected, red when the piece is outside the colony or runs into a building, else green.
     */
    static void outline(PoseStack pose, VertexConsumer out, List<PieceCatalog.Placed> ps, List<Boolean> bad, boolean selected) {
        for (int k = 0; k < ps.size(); k++) {
            PieceCatalog.Placed p = ps.get(k);
            int[] bx = p.box();
            boolean b = k < bad.size() && bad.get(k);
            float r = selected ? 1f : b ? 1f : 0.3f, g = selected ? 1f : b ? 0.25f : 1f, bl = selected ? 1f : b ? 0.25f : 0.3f;
            LevelRenderer.renderLineBox(pose, out, bx[0] + 0.12, p.y0() + 0.05, bx[1] + 0.12, bx[2] + 0.88, p.y0() + Math.max(1, p.h()) - 0.05, bx[3] + 0.88, r, g, bl, 1f);
        }
    }

    /** Outlines in one colour. */
    static void outline(PoseStack pose, VertexConsumer out, List<PieceCatalog.Placed> ps, List<Boolean> bad, boolean selected, float r, float g, float b, float a) {
        for (PieceCatalog.Placed p : ps) {
            int[] bx = p.box();
            LevelRenderer.renderLineBox(pose, out, bx[0] + 0.12, p.y0() + 0.05, bx[1] + 0.12, bx[2] + 0.88, p.y0() + Math.max(1, p.h()) - 0.05, bx[3] + 0.88, r, g, b, a);
        }
    }

    /**
     * Air under pieces raised above the ground (flat or smoothed heights, slopes): an amber box from the lowest ground
     * under the piece up to where it stands. A builder doesn't fill it; the piece's blueprint stays as it is.
     */
    static void floating(PoseStack pose, VertexConsumer out, List<PieceCatalog.Placed> ps) {
        for (PieceCatalog.Placed p : ps) {
            if (p.level() - p.low() < 2) continue;
            int[] bx = p.box();
            LevelRenderer.renderLineBox(pose, out, bx[0] + 0.2, p.low(), bx[1] + 0.2, bx[2] + 0.8, p.level(), bx[3] + 0.8, 1f, 0.6f, 0.1f, 0.8f);
        }
    }

    /** @return a gap's height: the level its nearest piece stands at (an anchor can sit high in its piece) */
    static int gapY(List<PieceCatalog.Placed> ps, int[] box) {
        PieceCatalog.Placed near = ps.get(0);
        int best = Integer.MAX_VALUE;
        for (PieceCatalog.Placed p : ps) {
            int[] b = p.box();
            int d = Math.max(0, Math.max(b[0] - box[2], box[0] - b[2])) + Math.max(0, Math.max(b[1] - box[3], box[1] - b[3]));
            if (d < best) {
                best = d;
                near = p;
            }
        }
        return near.level();
    }

    /** An amber box over cells a segment leaves uncovered (no piece fits there). */
    static void gap(PoseStack pose, VertexConsumer out, int[] box, int y) {
        LevelRenderer.renderLineBox(pose, out, box[0] + 0.12, y, box[1] + 0.12, box[2] + 0.88, y + 1.5, box[3] + 0.88, 1f, 0.7f, 0.1f, 1f);
    }
}
