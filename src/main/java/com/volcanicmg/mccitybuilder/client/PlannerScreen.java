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
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.LinePanel.*;

/**
 * The planner's screen: no background (the world shows through from the overhead camera), the hut palette on the
 * left, the builder queue on the right, the selected building's actions at the bottom and the controls guide. Clicks
 * that miss the panels go to the world: place the hut being placed, or select a building.
 */
final class PlannerScreen extends Screen {
    static final int PAD = 7, SLOT = 18, COLS = 9, PALETTE_W = PAD * 2 + COLS * SLOT, QUEUE_W = 210, ROW_H = 24;
    static String pack, category;
    // The pack the player picked this client session, per colony id: it wins over the colony's own style.
    static final java.util.Map<Integer, String> pickedPack = new java.util.HashMap<>();
    // Colonies already told their style isn't installed (once per session).
    static final java.util.Set<Integer> missingTold = new java.util.HashSet<>();
    static int queueScroll;

    /** A clickable area this frame. */
    record Hit(int x, int y, int w, int h, Runnable action, net.minecraft.network.chat.FormattedText tip) {
        boolean in(double mx, double my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    final List<Hit> hits = new ArrayList<>();
    // The side panels' extra z over the (already lifted) line / plan panel: 200 + 40 + icons' 150 stays under the tooltips' 400.
    static final int SIDE_LIFT = 40;
    // Cut-off texts' boxes this frame: tooltip only, never a click (a Hit here would swallow clicks meant for what is under it).
    final List<Hit> fitTips = new ArrayList<>();

    /**
     * Text that must fit a width: cut with an ellipsis when it doesn't, the whole text as the tooltip over its box.
     *
     * @param x the box's left, y its top (the text line is 10 high), w the room
     * @return the text to draw
     */
    String fit(String text, int x, int y, int w) {
        if (font.width(text) <= w) return text;
        fitTips.add(new Hit(x, y, w, 11, null, Component.literal(text)));
        return font.plainSubstrByWidth(text, Math.max(0, w - font.width("…"))) + "…";
    }
    final List<int[]> panels = new ArrayList<>();
    // Labels by the cursor this frame {x, y, w, h} (the length readout first): each new one stacks clear of them.
    final List<int[]> labelBoxes = new ArrayList<>();

    // Labels moved aside last frame (by key): they stay moved until clear by a margin, so a label doesn't hop back and forth.
    static final java.util.Set<String> movedLabels = new java.util.HashSet<>();

    /**
     * Places a cursor-side label so it covers none placed this frame: moved below (else above) each one it would
     * overlap, 2 px apart, kept on screen; the box is recorded. A label moved last frame keeps moving until it is 8 px
     * clear (hysteresis), so one just touching another doesn't flicker between the two places.
     *
     * @param key the label's name (its hysteresis state)
     * @return the label's y
     */
    int stackLabel(String key, int x, int y, int w, int h) {
        int gap = movedLabels.contains(key) ? 8 : 2;
        boolean moved = false;
        for (int pass = 0; pass <= labelBoxes.size(); pass++) {
            int[] hit = null;
            for (int[] b : labelBoxes)
                if (x < b[0] + b[2] && b[0] < x + w && y < b[1] + b[3] + gap && b[1] < y + h + gap) hit = b;
            if (hit == null) break;
            moved = true;
            int below = hit[1] + hit[3] + 2;
            y = below + h <= height - 4 ? below : hit[1] - 2 - h;
            gap = 2;
        }
        if (moved) movedLabels.add(key);
        else movedLabels.remove(key);
        y = Math.max(4, Math.min(y, height - 4 - h));
        labelBoxes.add(new int[]{x, y, w, h});
        return y;
    }

    /** @return true when the box overlaps a panel drawn this frame (a world label there is left out, not drawn over it) */
    boolean onPanel(int x, int y, int w, int h) {
        for (int[] r : panels) if (x < r[0] + r[2] && r[0] < x + w && y < r[1] + r[3] && r[1] < y + h) return true;
        return false;
    }
    // Queue drag: the row index pressed and the row it is over now.
    int dragFrom = -1, dragOver = -1;
    List<IWorkOrderView> shownOrders = List.of();
    int queueTop, queueBottom;
    // Right button: a drag turns the camera, a press without one (under DRAG_PX) backs out on release.
    static final double DRAG_PX = 4;
    boolean rightDown, rightDragged;
    /** The road / wall tool's coach tip shown ({@link LineHelp#TIPS} index), or -1. */
    static int tipStep = -1;
    // The Route tip is due (set when Route is first turned on).
    static boolean routeTip;
    // The line panel's box this frame (coach tips anchor next to it), or null.
    int[] linePanelBox;
    // Frames a hover survives pick misses (a ray that finds nothing for a frame while the camera moves).
    static final int HOVER_HOLD = 6;
    int hoverMisses;
    double rightX, rightY;
    Component toast;
    long toastUntil;

    /** @return the screen's font (the panels drawn by the helper classes use it) */
    Font font() {
        return font;
    }

    /** @return the client (the helper classes use it) */
    Minecraft minecraft() {
        return minecraft;
    }

    final MarkerOverlay markerOverlay = new MarkerOverlay(this);

    final MaterialsPanel materialsPanel = new MaterialsPanel(this);

    final SinglePicker singlePicker = new SinglePicker(this);

    final RolePicker rolePicker = new RolePicker(this);

    final PiecesPanel piecesPanel = new PiecesPanel(this);

    final LinePanel linePanel = new LinePanel(this);

    PlannerScreen() {
        super(Component.translatable("mccitybuilder.title"));
    }

    /**
     * @return the style pack the palette and the road / wall tools use: the one the player picked for this colony this
     * session, else the colony's own style (town hall setting), else the first installed pack (with a one-time hint)
     */
    static String pack() {
        List<String> all = Blueprints.packs();
        IColonyView c = Planner.colony();
        String picked = c == null ? null : pickedPack.get(c.getID());
        String want = picked != null && all.contains(picked) ? picked : c != null ? c.getStructurePack() : pack;
        if (want != null && all.contains(want)) pack = want;
        else if (pack == null || !all.contains(pack)) {
            pack = all.isEmpty() ? "" : all.get(0);
            if (c != null && !all.isEmpty() && want != null && !want.isEmpty() && missingTold.add(c.getID()) && Minecraft.getInstance().player != null)
                Minecraft.getInstance().player.displayClientMessage(Component.translatable("mccitybuilder.pack.missing", want, pack), false);
        }
        return pack;
    }

    /** The player picks a pack: it stays for this colony until the game closes. */
    static void pickPack(String p) {
        pack = p;
        IColonyView c = Planner.colony();
        if (c != null) pickedPack.put(c.getID(), p);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partial) {
        // The world from the planner camera is the background.
    }

    @Override
    public void onClose() {
        // A planner screen left over after the planner ended (it can't exit again): just close.
        if (Planner.active()) Planner.exit(null);
        else minecraft.setScreen(null);
    }

    // Every entry point is guarded: an exception leaves planner view cleanly instead of crashing the client.

    @Override
    public void tick() {
        Planner.guard(this::tickImpl);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        Planner.guard(() -> renderImpl(g, mouseX, mouseY));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        return Planner.guard(() -> clickedImpl(mx, my, button));
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        return Planner.guard(() -> draggedImpl(mx, my, dx, dy));
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        return Planner.guard(() -> releasedImpl(mx, my, button));
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        return Planner.guard(() -> scrolledImpl(mx, my, sy));
    }

    @Override
    public boolean keyPressed(int key, int scancode, int mods) {
        return Planner.guard(() -> keyImpl(key, scancode));
    }

    // ---- per-frame ----

    void tickImpl() {
        // Camera movement is polled every frame in Planner.updateCamera.
    }

    void renderImpl(GuiGraphics g, int mouseX, int mouseY) {
        hits.clear();
        fitTips.clear();
        setupHits.clear();
        panels.clear();
        anchors.clear();
        labelBoxes.clear();
        IColonyView colony = Planner.colony();
        if (colony == null) return;
        // Aim the ghost and find the building under the cursor (every frame, so both follow smoothly).
        BlockHitResult hit = Planner.pick(mouseX / (double) width, mouseY / (double) height);
        Planner.aim(hit);
        // The Single piece tool's ghost has the cursor: no road / wall cursor or live segment under it.
        if (Planner.single == null) LineView.aim(hit);
        banner(g, colony);
        markerOverlay.overlayMarkers(g);
        citizenRangeHint(g);
        overlayPicker(g, mouseX, mouseY);
        palette(g, mouseX, mouseY);
        queue(g, colony, mouseX, mouseY);
        selection(g, mouseX, mouseY);
        // The line panel first: it sits lowest and the plan panel stacks above it (never under it, where its
        // hit boxes would take the line panel's clicks).
        linePanel.linePanel(g, mouseX, mouseY);
        g.pose().pushPose();
        g.pose().translate(0, 0, 200);
        planPanel(g, mouseX, mouseY);
        g.pose().popPose();
        lineLabels(g, mouseX, mouseY);
        // After the length readout: the cursor labels stack clear of it.
        singleHints(g, mouseX, mouseY);
        Others.labels(g, font, width, height);
        editOverlay(g, mouseX, mouseY);
        actionBar(g, mouseX, mouseY);
        routeBar(g, mouseX, mouseY);
        // Over the lifted panels (z 200): a tip or the controls guide clamped onto a narrow screen is never behind one.
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        // The guide draws over the line panel: its hits (and a blocker over it) go before the panel's.
        int gh = hits.size(), gp = panels.size();
        guide(g, mouseX, mouseY);
        List<Hit> gmine = new ArrayList<>(hits.subList(gh, hits.size()));
        hits.subList(gh, hits.size()).clear();
        if (panels.size() > gp) {
            int[] r = panels.get(panels.size() - 1);
            hits.add(0, new Hit(r[0], r[1], r[2], r[3], BLOCK, null));
        }
        hits.addAll(0, gmine);
        coachTip(g, mouseX, mouseY);
        g.pose().popPose();
        status(g);
        boolean overUi = overPanel(mouseX, mouseY);
        // The planned segment under the cursor (not while drawing): highlighted, Del / right-click remove it.
        if (!overUi) {
            LineView.hoverLine = LineView.active() && LineView.start == null && hit != null ? PlanView.lineAt(hit.getBlockPos()) : -1;
            LineView.hoverPiece = LineView.hoverLine >= 0 ? PlanView.pieceAt(LineView.hoverLine, hit.getBlockPos()) : null;
            LineSingle.hoverSingle = LineView.active() && LineEdit.edit && hit != null && !Planner.isPlacing() ? PlanView.singleAt(hit.getBlockPos()) : -1;
        }
        // Re-picked every frame from the current camera; a miss only clears it after a few frames, so it holds steady.
        Object now = !overUi && !Planner.isPlacing() ? Planner.pickUnder(mouseX / (double) width, mouseY / (double) height, hit) : null;
        if (now != null || overUi || Planner.isPlacing() || ++hoverMisses > HOVER_HOLD) {
            Planner.hovered = now instanceof IBuildingView b ? b : null;
            Planner.hoveredDeco = now instanceof Planner.Deco d ? d : null;
            hoverMisses = 0;
        }
        decoPreview(g);
        if (piecesPanel.tip3d != null) {
            piecesPanel.drawTip3d(g, mouseY);
            return;
        }
        for (Hit h : fitTips)
            if (h.in(mouseX, mouseY)) {
                g.renderTooltip(font, font.split(h.tip(), 220), mouseX, mouseY);
                return;
            }
        for (Hit h : hits) {
            if (!h.in(mouseX, mouseY)) continue;
            if (h.tip() != null) {
                g.renderTooltip(font, font.split(h.tip(), 220), mouseX, mouseY);
                return;
            }
            if (h.action() == BLOCK) break;
        }
        if (overUi) return;
        int[] mk = markerOverlay.markerAt(mouseX, mouseY);
        if (mk != null) {
            OverlayView.Marker m = OverlayView.markers.get(mk[0]);
            try {
                CitizenCard.draw(g, font, m, mouseX, mouseY, width, height, MAX_JOB_ICONS - markerOverlay.iconsUsed);
            } catch (RuntimeException e) {
                // A MineColonies change must not close the planner: the name alone, logged once.
                if (!cardFailed) com.volcanicmg.mccitybuilder.CityBuilder.LOGGER.warn("CityBuilder: citizen card failed", e);
                cardFailed = true;
                if (m.citizen() != null) g.renderTooltip(font, Component.literal(m.citizen().getName()), mouseX, mouseY);
            }
            return;
        }
        if (Planner.hovered != null)
            g.renderTooltip(font, Component.literal(name(Planner.hovered) + " " + levelText(Planner.hovered)), mouseX, mouseY);
        else if (Planner.hoveredDeco != null) g.renderTooltip(font, Component.literal(Planner.hoveredDeco.name()), mouseX, mouseY);
        else if (Planner.isPlacing() && Planner.single == null && Planner.invalidReason != null && !Planner.invalidReason.equals("loading")) {
            // Why it cannot go here, right at the cursor.
            Component r = Component.translatable("mccitybuilder.invalid." + Planner.invalidReason);
            int w = font.width(r);
            g.fill(mouseX + 10, mouseY + 10, mouseX + 16 + w, mouseY + 23, 0xC0300000);
            g.drawString(font, r, mouseX + 13, mouseY + 13, 0xFFFF8080, false);
        }
    }

    // ---- overlays ----


    // Top of the bottom-right panel stack this frame (the line panel sits lowest, the plan panel above it).
    int stackTop;

    /** Named boxes {x, y, w, h} of the line / pieces panel's controls this frame (the dev bridge clicks and hovers them). */
    static final java.util.Map<String, int[]> anchors = new java.util.HashMap<>();

    static void anchor(String name, int x, int y, int w, int h) {
        anchors.put(name, new int[]{x, y, w, h});
    }

    /** A section caption (small grey capitals) with a rule to its right. @return the y below it */
    int caption(GuiGraphics g, int x, int y, int w, String text) {
        if (linePanel.tier > 0) {
            // Tight layouts: a rule in a 4-unit gap, no text.
            g.fill(x, y + 1, x + w, y + 2, 0xFF8B8B8B);
            return y + 4;
        }
        String t = fit(text.toUpperCase(java.util.Locale.ROOT), x + 1, y - 1, w - 8);
        g.drawString(font, t, x + 1, y, 0xFF6A6A6A, false);
        g.fill(x + font.width(t) + 5, y + 4, x + w, y + 5, 0xFF8B8B8B);
        return y + 12;
    }

    /**
     * A button with a pixel icon beside a centred label (6 units of side padding, 4 between icon and label); {@code on}
     * draws it green (a toggle that is on).
     *
     * @param icon  a {@link PanelIcons} name, or null
     * @param ink   label colour, 0 = by state
     */
    void iconButton(GuiGraphics g, int x, int y, int w, int h, String icon, String label, boolean on, boolean off, boolean over, int ink) {
        VanillaUi.button(g, x, y, w, h, false, off, over);
        if (on) {
            g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xFF3C8A3C);
            g.fill(x + 1, y + 1, x + w - 1, y + 2, 0xFF7CCB7C);
            g.fill(x + 1, y + 1, x + 2, y + h - 1, 0xFF7CCB7C);
            g.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0xFF245C2A);
            g.fill(x + w - 2, y + 2, x + w - 1, y + h - 1, 0xFF245C2A);
        }
        int is = icon == null ? 0 : PanelIcons.size(icon), gap = is > 0 && !label.isEmpty() ? 4 : 0, room = w - (w < 50 ? 8 : 12) - is - gap;
        String t = label.isEmpty() || font.width(label) <= room ? label : font.plainSubstrByWidth(label, Math.max(0, room - font.width("…"))) + "…";
        int cx = x + (w - is - gap - font.width(t)) / 2;
        if (is > 0) {
            PanelIcons.draw(g, icon, cx, y + (h - is) / 2, 1, off);
            cx += is + gap;
        }
        if (!t.isEmpty()) g.drawString(font, t, cx, y + (h - 8) / 2, ink != 0 ? ink : off ? VanillaUi.INK_DISABLED : 0xFFFFFFFF, !off);
    }

    /** A picker with its label to the left. @return the y below it */
    int labeledPicker(GuiGraphics g, int x, int y, int w, String lead, String value, int mx, int my, java.util.function.IntConsumer step, Component tip) {
        g.drawString(font, fit(lead, x + 1, y + 3, 40), x + 1, y + 4, 0xFF555555, false);
        return picker(g, x + 42, y, w - 42, value, mx, my, step, tip);
    }

    // ---- the Single piece picker ----

    // ---- the part picker (a row of the Pieces panel) ----

    /**
     * In the world while drawing: the live segment's length and piece count at its midpoint, and at the cursor the
     * short-gap hint, "too short", or a refused click's hint.
     */
    void lineLabels(GuiGraphics g, int mx, int my) {
        if (!LineView.active()) return;
        endBadges(g);
        String warn = null;
        int warnColour = 0xFFFFC040;
        if (LineView.start != null && LineView.end != null && LineView.liveLen > 1) {
            boolean fits = com.volcanicmg.mccitybuilder.planner.LineSnap.canDrop(LineView.liveLen, LineView.liveNeed);
            Component t = fits ? Component.translatable("mccitybuilder.line.label", LineView.liveLen, LineView.live.size())
                    : LineView.liveNeed == Integer.MAX_VALUE ? Component.translatable("mccitybuilder.line.no_fit")
                    : Component.translatable("mccitybuilder.line.too_short", LineView.liveNeed);
            double wx = (LineView.start[0] + LineView.end[0]) / 2.0 + 0.5, wz = (LineView.start[1] + LineView.end[1]) / 2.0 + 0.5;
            Integer gy = Planner.groundAt((int) Math.floor(wx), (int) Math.floor(wz));
            int top = 0;
            for (PieceCatalog.Placed p : LineView.live) top = Math.max(top, p.y0() + p.h());
            double[] ndc = Planner.project(wx, Math.max(top, (gy == null ? 64 : gy) + 2) + 1, wz);
            if (ndc != null && Math.abs(ndc[0]) <= 1 && Math.abs(ndc[1]) <= 1) {
                int tw = Math.min(font.width(t), width - 14), sx = Math.max(7 + tw / 2, Math.min((int) Math.round((ndc[0] + 1) / 2 * width), width - 7 - tw / 2)),
                        sy = (int) Math.round((1 - ndc[1]) / 2 * height);
                // Clear of the line panel (it would cover the readout's end).
                if (linePanelBox != null && sy + 6 > linePanelBox[1] && sx + tw / 2 + 5 > linePanelBox[0]) sx = Math.max(7 + tw / 2, linePanelBox[0] - 5 - tw / 2);
                String ts = fit(t.getString(), sx - tw / 2, sy - 5, tw);
                tw = font.width(ts);
                // Over the panels like the cursor labels, stacked clear of the end badges.
                int ty = onPanel(sx - tw / 2 - 3, sy - 6, tw + 6, 12) ? Integer.MIN_VALUE : stackLabel("readout", sx - tw / 2 - 3, sy - 6, tw + 6, 12);
                if (ty != Integer.MIN_VALUE && !onPanel(sx - tw / 2 - 3, ty, tw + 6, 12)) {
                g.pose().pushPose();
                g.pose().translate(0, 0, 300);
                g.fill(sx - tw / 2 - 3, ty, sx + tw / 2 + 3, ty + 12, 0xC0202020);
                g.drawString(font, ts, sx - tw / 2, ty + 2, fits ? 0xFFFFFFFF : 0xFFFF8080, false);
                g.pose().popPose();
                }
            }
            if (!fits) {
                warn = t.getString();
                warnColour = 0xFFFF8080;
            } else if (LineView.liveClash) {
                warn = Component.translatable(LineView.liveEndHit ? "mccitybuilder.line.overlaps_built" : "mccitybuilder.line.crossing").getString();
                warnColour = 0xFFFF8080;
            } else if (LineView.liveShort > 0) warn = Component.translatable(LineView.liveShort == 1 ? "mccitybuilder.line.short_one" : "mccitybuilder.line.short", LineView.liveShort).getString();
        }
        // What snapped, under the hint: a badge with the joint's piece icon, in the state's colour (cyan snapped, green
        // its result shown or fitting, red when it can't be built there, saying why).
        String icon = null;
        if (LineSnapView.snap != null && warn == null) {
            icon = LineSnapView.snapIcon();
            warn = Component.translatable("mccitybuilder.line.snap." + LineSnapView.snap, LineSnapView.snapPieces).getString();
            warnColour = LineSnapView.probe || LineView.start != null ? 0xFF80FF80 : 0xFF80E0FF;
            if (LineSnapView.probeWhy != null) {
                warn = Component.translatable("mccitybuilder.line." + LineSnapView.probeWhy).getString();
                warnColour = 0xFFFF8080;
            }
        }
        // A connect says so even over a warning (it shares the line).
        // A connect says so even over a warning, kept short (the panel's status line says why and how to fix it).
        else if ("connect".equals(LineSnapView.snap))
            warn = LineView.liveShort > 0 ? Component.translatable(LineView.liveShort == 1 ? "mccitybuilder.line.connect_gap_one" : "mccitybuilder.line.connect_gap", LineView.liveShort).getString()
                    : Component.translatable("mccitybuilder.line.snap.connect").getString() + " · " + warn;
        // Snapped with a problem (a gap, a clash): the same badge, amber / red, saying what's wrong.
        if (icon == null && LineSnapView.snap != null && warn != null && !"connect".equals(LineSnapView.snap)) icon = LineSnapView.snapIcon();
        if (LineWheel.stepText() != null && LineView.start == null) {
            icon = null;
            warn = LineWheel.stepText();
            warnColour = 0xFFFFC040;
        }
        if (RouteView.on) {
            icon = null;
            warn = RouteView.status().getString();
            warnColour = RouteView.phase == RouteView.Phase.FAILED ? 0xFFFF8080 : 0xFF80E0FF;
        }
        if (LineView.flash != null && System.currentTimeMillis() < LineView.flashUntil) {
            icon = null;
            warn = Component.translatable(LineView.flash, LineView.flashArg).getString();
            warnColour = 0xFFFF8080;
        }
        if (warn == null || overPanel(mx, my)) return;
        // Over the panels' item icons (z 150 + 200), like the single piece's label.
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        if (icon != null) snapBadge(g, mx, my, icon, warn, warnColour);
        else cursorWarn(g, mx, my, warn, warnColour);
        g.pose().popPose();
    }

    // The cursor's warning / hint box: at most two lines (the last cut with an ellipsis), on screen, stacked clear.
    void cursorWarn(GuiGraphics g, int mx, int my, String warn, int warnColour) {
        // At most two lines (the last cut with an ellipsis), the box grows with them and stays on screen.
        int room = Math.min(240, width - 14);
        List<String> rows = LineHelp.wrap(warn, room, font::width);
        if (rows.size() > 2) rows = List.of(rows.get(0), com.volcanicmg.mccitybuilder.planner.EndMark.fit(String.join(" ", rows.subList(1, rows.size())), room, font::width));
        int w = 0;
        for (String r : rows) w = Math.max(w, font.width(r));
        int bh = 3 + 10 * rows.size();
        // Left of the cursor when it would run into the line panel or off the screen.
        int lx = mx + 10, limit = linePanelBox != null && my + 10 + bh > linePanelBox[1] ? linePanelBox[0] : width - 4;
        if (lx + w + 6 > limit) lx = mx - 16 - w;
        // Always fully on screen.
        lx = Math.max(4, Math.min(lx, width - 4 - w - 6));
        int ly = stackLabel("warn", lx, my + 10 + bh > height - 4 ? my - 10 - bh : my + 10, w + 6, bh);
        g.fill(lx, ly, lx + w + 6, ly + bh, 0xC0202020);
        int ink = LineSnapView.snap != null && warnColour == 0xFFFFC040 && LineView.liveShort == 0 ? 0xFF80E0FF : warnColour;
        for (int k = 0; k < rows.size(); k++) g.drawString(font, rows.get(k), lx + 3, ly + 3 + 10 * k, ink, false);
    }

    // The snap badge's text when it last changed, and since when (its border pulses briefly on a new target).
    static String badgeText;
    static long badgeSince;

    /**
     * The snap label beside the cursor: a raised dark badge with a thin border and text in the state's colour and the
     * Pieces panel's icon of the joint it makes; at most two lines (cut with an ellipsis), kept on screen and clear of
     * the line panel. Its border pulses for a moment when the target changes.
     */
    void snapBadge(GuiGraphics g, int mx, int my, String icon, String text, int colour) {
        if (!text.equals(badgeText)) {
            badgeText = text;
            badgeSince = System.currentTimeMillis();
        }
        int room = Math.max(40, Math.min(220, width - 14 - 24));
        List<String> rows = LineHelp.wrap(text, room, font::width);
        if (rows.size() > 2) rows = List.of(rows.get(0), String.join(" ", rows.subList(1, rows.size())));
        // Each row fits (a single word wider than the room is cut too).
        rows = rows.stream().map(r -> com.volcanicmg.mccitybuilder.planner.EndMark.fit(r, room, font::width)).toList();
        int tw = 0;
        for (String r : rows) tw = Math.max(tw, font.width(r));
        int bw = 4 + 16 + 4 + tw + 5, bh = Math.max(20, 6 + 10 * rows.size());
        int lx = mx + 12, limit = linePanelBox != null && my + 12 + bh > linePanelBox[1] ? linePanelBox[0] : width - 4;
        if (lx + bw > limit) lx = mx - 14 - bw;
        lx = Math.max(4, Math.min(lx, width - 4 - bw));
        int ly = stackLabel("badge", lx, my + 12 + bh > height - 4 ? my - 12 - bh : my + 12, bw, bh);
        long age = System.currentTimeMillis() - badgeSince;
        // A new target: the border glows brighter, easing back over 400 ms.
        float glow = age < 400 ? 1f - age / 400f : 0f;
        int edge = colour & 0xFFFFFF | (int) (0x90 + 0x6F * glow) << 24;
        g.fill(lx + 2, ly + 2, lx + bw + 2, ly + bh + 2, 0x70000000);
        g.fill(lx, ly, lx + bw, ly + bh, 0xE0141414);
        g.fill(lx, ly, lx + bw, ly + 1, edge);
        g.fill(lx, ly + bh - 1, lx + bw, ly + bh, edge);
        g.fill(lx, ly, lx + 1, ly + bh, edge);
        g.fill(lx + bw - 1, ly, lx + bw, ly + bh, edge);
        // A faint inner highlight along the top: raised, not flat.
        g.fill(lx + 1, ly + 1, lx + bw - 1, ly + 2, 0x30FFFFFF);
        PanelIcons.draw(g, icon, lx + 4, ly + (bh - 16) / 2, 1, false);
        int ty = ly + (bh - 10 * rows.size()) / 2 + 1;
        for (int k = 0; k < rows.size(); k++) g.drawString(font, rows.get(k), lx + 24, ty + 10 * k, colour, true);
    }

    /**
     * Over a snapped end (and an end that can't take the segment): a small badge above it, billboarded, naming the joint
     * the new segment makes and the joint check's verdict ("L \u00b7 fits": green fits, grey minor, amber a real problem), or
     * why it can't join. The box is sized to its text, wrapped onto at most two rows.
     */
    void endBadges(GuiGraphics g) {
        if (LineEdit.edit || RouteView.on || LineView.start == null) return;
        for (EndMarkers.Marker m : EndMarkers.all()) {
            var st = EndMarkers.state(m);
            if (st != com.volcanicmg.mccitybuilder.planner.EndMark.State.SNAPPED && st != com.volcanicmg.mccitybuilder.planner.EndMark.State.BLOCKED) continue;
            String text;
            int ink;
            boolean ok = st == com.volcanicmg.mccitybuilder.planner.EndMark.State.SNAPPED;
            if (!ok) {
                text = EndMarkers.blocked(m);
                ink = 0xFFFFB347;
            } else {
                String joint = EndMarkers.joint(m);
                if (joint == null || joint.equals("straight") || joint.equals("end")) continue;
                var v = EndMarkers.verdict(m);
                String word = "connect".equals(LineSnapView.snap) ? Component.translatable("mccitybuilder.line.snap.connect").getString() : Component.translatable("mccitybuilder.endpoint.word." + joint).getString();
                text = v == null ? word : Component.translatable("mccitybuilder.endpoint.badge", word, Component.translatable("mccitybuilder.endpoint.verdict." + v.name().toLowerCase(java.util.Locale.ROOT)).getString()).getString();
                ink = v == com.volcanicmg.mccitybuilder.planner.EndMark.Verdict.PROBLEM ? 0xFFFFB347 : v == com.volcanicmg.mccitybuilder.planner.EndMark.Verdict.MINOR ? 0xFF9AA3AD : 0xFF5FE36A;
            }
            if (text == null) continue;
            double[] p = Planner.project(m.x() + 0.5, LineView.groundY(m.x(), m.z()) + 3, m.z() + 0.5);
            if (p == null || Math.abs(p[0]) > 1 || Math.abs(p[1]) > 1) continue;
            int sx = (int) Math.round((p[0] + 1) / 2 * width), sy = (int) Math.round((1 - p[1]) / 2 * height);
            // Up to two rows of 180 px (the longest reason fits), the box growing with them.
            List<String> rows = twoRows(text, Math.min(180, width - 26));
            int tw = 0;
            for (String r : rows) tw = Math.max(tw, font.width(r));
            int bh = 4 + 10 * rows.size(), bw = tw + 22, bx = sx - 9, by = Math.max(2, sy - 2 - bh);
            // Would run off the right edge: it flips to the other side of the end.
            if (bx + bw > width - 2) bx = sx + 9 - bw;
            bx = Math.max(2, Math.min(bx, width - 2 - bw));
            if (onPanel(bx - 1, by - 1, bw + 2, bh + 2)) continue;
            by = stackLabel("end" + m.x() + "," + m.z(), bx - 1, by - 1, bw + 2, bh + 2) + 1;
            if (onPanel(bx - 1, by - 1, bw + 2, bh + 2)) continue;
            g.pose().pushPose();
            g.pose().translate(0, 0, 300);
            g.fill(bx - 1, by - 1, bx + bw + 1, by + bh + 1, ink);
            g.fill(bx, by, bx + bw, by + bh, 0xFF100010);
            PanelIcons.draw(g, ok ? "okb" : "warnb", bx + 3, by + (bh - 8) / 2, 1, false);
            for (int k = 0; k < rows.size(); k++) g.drawString(font, rows.get(k), bx + 16, by + 3 + 10 * k, ink, false);
            g.pose().popPose();
        }
    }

    /**
     * Edit mode on screen: a node at every segment end / joint and a handle in every segment's middle (constant size,
     * picked within 12 GUI pixels, nodes before handles; white idle, yellow hovered, cyan selected, green / red while
     * a drag fits / doesn't), the joint types over the joints, a label for the selection, a status line while dragging,
     * a banner, and a hint at the cursor for what a click or drag does.
     */
    void editOverlay(GuiGraphics g, int mx, int my) {
        if (!LineView.active() || !LineEdit.edit) {
            LineEdit.hoverJoint = null;
            LineEdit.hoverMid = -1;
            return;
        }
        List<double[]> hs = new ArrayList<>();
        List<Object> what = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        List<com.volcanicmg.mccitybuilder.planner.Plan.Line> ls = PlanView.lines;
        // No node where a built joint piece stands, no handle on a built segment (a click on its body still selects it);
        // other nodes at built segments open the joint menu but don't drag.
        for (var l : ls)
            for (int[] e : l.ends())
                if (seen.add(com.volcanicmg.mccitybuilder.planner.Plan.cell(e[0], e[1])) && !com.volcanicmg.mccitybuilder.planner.Plan.builtJointAt(PlanView.builtPieces.values(), e)) {
                    double[] p = screen(e[0], e[1], 1.5);
                    if (p != null) {
                        hs.add(new double[]{p[0], p[1], 0});
                        what.add(e);
                    }
                }
        for (int i = 0; i < ls.size(); i++) {
            var l = ls.get(i);
            if (PlanView.locked(l)) continue;
            double[] p = screen((l.x0() + l.x1()) / 2, (l.z0() + l.z1()) / 2, 1.5);
            if (p != null) {
                hs.add(new double[]{p[0], p[1], 1});
                what.add(i);
            }
        }
        int hv = overPanel(mx, my) || LineEdit.dragging() ? -1 : com.volcanicmg.mccitybuilder.planner.LineSnap.pickHandle(hs, mx, my, 12);
        if (!LineEdit.dragging()) {
            LineEdit.hoverJoint = hv >= 0 && hs.get(hv)[2] == 0 ? (int[]) what.get(hv) : null;
            LineEdit.hoverMid = hv >= 0 && hs.get(hv)[2] == 1 ? (Integer) what.get(hv) : -1;
        }
        // Joint types over the joints (from the last layout): "corner", "T · gap 4 (tower: 0)".
        for (var en : PlanView.jointNotes.entrySet()) {
            int jx = com.volcanicmg.mccitybuilder.planner.Plan.cellX(en.getKey()), jz = com.volcanicmg.mccitybuilder.planner.Plan.cellZ(en.getKey());
            double[] p = screen(jx, jz, 5);
            if (p == null) continue;
            int[] n = en.getValue();
            String t = Component.translatable("mccitybuilder.line.role." + com.volcanicmg.mccitybuilder.planner.PieceSets.Role.values()[n[0]].name().toLowerCase(java.util.Locale.ROOT)).getString()
                    + (n[1] > 0 ? " · " + Component.translatable("mccitybuilder.edit.gap", n[1]).getString() + (n[2] >= 0 && n[2] < n[1] ? " " + Component.translatable("mccitybuilder.edit.try_tower", n[2]).getString() : "") : "")
                    + (PlanView.jointGapAir.contains(en.getKey()) ? " · " + Component.translatable("mccitybuilder.edit.gap_air").getString() : "");
            int tw = font.width(t);
            g.fill((int) p[0] - tw / 2 - 2, (int) p[1] - 5, (int) p[0] + tw / 2 + 2, (int) p[1] + 5, 0xA0202020);
            g.drawString(font, t, (int) p[0] - tw / 2, (int) p[1] - 4, n[1] > 0 ? 0xFFFFC040 : 0xFFE0E0E0, false);
        }
        boolean dragging = LineEdit.dragging();
        for (int k = 0; k < hs.size(); k++) {
            double[] h = hs.get(k);
            boolean joint = h[2] == 0, hover = k == hv;
            boolean selected = joint ? LineEdit.selectedJoint != null && ((int[]) what.get(k))[0] == LineEdit.selectedJoint[0] && ((int[]) what.get(k))[1] == LineEdit.selectedJoint[1]
                    : LineEdit.sel.contains((Integer) what.get(k));
            // Amber, so the nodes never read as citizen markers: a diamond ring for a joint, a small diamond for a
            // middle handle; paler when hovered, white-hot when selected, green / orange / red while a drag fits / doesn't.
            int c = dragging && selected ? (LineEdit.dragPreview == null ? 0xFFFF3020 : LineEdit.dragFits ? 0xFFC0FF40 : 0xFFFF8020)
                    : selected ? 0xFFFFF0B0 : hover ? 0xFFFFD060 : 0xFFF0A020;
            int x = (int) h[0], y = (int) h[1], r = joint ? 6 : 4;
            for (int d = -r; d <= r; d++) {
                int half = r - Math.abs(d);
                g.fill(x - half - 1, y + d, x + half + 2, y + d + 1, 0xFF202020);
                if (half > 0) g.fill(x - half, y + d, x + half + 1, y + d + 1, c);
            }
            // The ring's hole.
            if (joint) for (int d = -2; d <= 2; d++) {
                int half = 2 - Math.abs(d);
                g.fill(x - half, y + d, x + half + 1, y + d + 1, 0xFF202020);
            }
        }
        markerOverlay.jointMenu(g, mx, my);
        // The selection's label.
        if (!LineEdit.sel.isEmpty() && LineEdit.sel.get(0) < ls.size()) {
            var first = ls.get(LineEdit.sel.get(0));
            var wall = com.volcanicmg.mccitybuilder.planner.Plan.connected(ls, LineEdit.sel.get(0));
            int blocks = 0;
            for (int i : LineEdit.sel) if (i < ls.size()) blocks += com.volcanicmg.mccitybuilder.planner.Plan.cells(ls.get(i));
            String t = LineEdit.selWhole ? Component.translatable("mccitybuilder.edit.whole", LineEdit.sel.size(), blocks).getString()
                    : Component.translatable("mccitybuilder.edit.segment", wall.indexOf(LineEdit.sel.get(0)) + 1, wall.size(), blocks).getString();
            double[] p = screen((first.x0() + first.x1()) / 2, (first.z0() + first.z1()) / 2, 8);
            if (p != null) {
                int tw = font.width(t);
                g.fill((int) p[0] - tw / 2 - 3, (int) p[1] - 6, (int) p[0] + tw / 2 + 3, (int) p[1] + 6, 0xC0103040);
                g.drawString(font, t, (int) p[0] - tw / 2, (int) p[1] - 4, 0xFF80F0FF, false);
            }
        }
        // Banner and drag status, top centre.
        String top = LineEdit.dragStatus != null ? LineEdit.dragStatus
                : Component.translatable("mccitybuilder.edit.banner", Component.translatable(LineEdit.wholeMode ? "mccitybuilder.line.select_wall" : "mccitybuilder.line.select_segment")).getString();
        top = fit(top, width / 2 - (width - 40) / 2, 48, width - 40);
        int tw = font.width(top);
        g.fill(width / 2 - tw / 2 - 4, 46, width / 2 + tw / 2 + 4, 60, LineEdit.dragStatus != null && !LineEdit.dragFits ? 0xE0503010 : 0xE0103040);
        g.drawString(font, top, width / 2 - tw / 2, 49, 0xFFFFFFFF, false);
        // What a click / drag does here.
        if (!dragging && !overPanel(mx, my)) {
            String hint = LineEdit.hoverJoint != null ? "mccitybuilder.edit.hint_joint" : LineEdit.hoverMid >= 0 ? "mccitybuilder.edit.hint_mid"
                    : LineView.hoverLine >= 0 ? (LineEdit.wholeMode ? "mccitybuilder.edit.hint_body_wall" : "mccitybuilder.edit.hint_body") : null;
            if (hint != null) {
                String t = Component.translatable(hint).getString();
                int w2 = font.width(t);
                g.fill(mx + 10, my - 14, mx + 16 + w2, my - 1, 0xC0202020);
                g.drawString(font, t, mx + 13, my - 11, 0xFFFFE080, false);
            }
        }
    }

    /** @return where cell (x, z) at {@code up} blocks over its ground appears on screen (GUI pixels), or null */
    double[] screen(int x, int z, double up) {
        Integer gy = Planner.groundAt(x, z);
        double[] ndc = Planner.project(x + 0.5, (gy == null ? 64 : gy) + up, z + 0.5);
        if (ndc == null || Math.abs(ndc[0]) > 1.2 || Math.abs(ndc[1]) > 1.2) return null;
        return new double[]{(ndc[0] + 1) / 2 * width, (1 - ndc[1]) / 2 * height};
    }

    /** Road / wall tool on or off (they replace each other; neither changes hut placement). */
    void useTool(String t) {
        LineView.use(t);
        // The first time a line tool opens: its coach tips.
        if (LineView.active() && !Config.LINE_TIPS_SEEN.get() && tipStep < 0) tipStep = 0;
        PlanView.linesChanged();
        PlanView.selectedLine = -1;
        click();
        toast(Component.translatable(LineView.active() ? "mccitybuilder.line.on." + LineView.tool : "mccitybuilder.line.off"));
    }

    void togglePlan() {
        PlanView.on = !PlanView.on;
        PlanView.linesChanged();
        if (!PlanView.on) {
            PlanView.hide();
            PlanView.selected = -1;
        }
        click();
        toast(Component.translatable(PlanView.on ? "mccitybuilder.plan.on" : "mccitybuilder.plan.off"));
    }

    /** Plan mode: the plan's state and its Build all / Build selected / Clear buttons. */
    /** @return whether the plan panel carries its Materials button: not while the line panel is up (its Needs row opens the panel, and the plan panel stays as tall as before) */
    static boolean planMaterials() {
        return MaterialsView.shown() && !LineView.active() && PlanView.selectedLine() == null;
    }

    /** @return the plan panel's height: title, buttons, and the Build mode / Builder pickers and Materials button when shown (the line panel reserves room for it) */
    static int planPanelH() {
        return 58 + (!Planner.instant() ? 20 : 0) + (Planner.creative() ? 20 : 0) + (planMaterials() ? 22 : 0);
    }

    void planPanel(GuiGraphics g, int mx, int my) {
        if (!PlanView.on) return;
        boolean pickBuilder = !Planner.instant(), pickMode = Planner.creative();
        boolean mats = planMaterials();
        int w = 200, h = planPanelH(), x = Math.max(4, Math.min(Math.max(4 + PALETTE_W + 4, width - 4 - guideRoom() - 4 - w), width - 4 - w)), y = stackTop - h;
        if (Planner.selected != null || Planner.selectedDeco != null) y -= selectionH() + 4;
        panels.add(new int[]{x, y, w, h});
        anchor("plan_panel", x, y, w, h);
        VanillaUi.panel(g, x, y, w, h);
        long bad = PlanView.conflicts.stream().filter(c -> c != com.volcanicmg.mccitybuilder.planner.Plan.Conflict.NONE).count();
        // The full line when it fits, else the short one, never past the panel.
        String head = Component.translatable("mccitybuilder.plan.title", PlanView.entries.size(), PlanView.lines.size(), bad).getString();
        if (font.width(head) > w - 2 * PAD) head = Component.translatable("mccitybuilder.plan.title_short", PlanView.entries.size(), PlanView.lines.size(), bad).getString();
        g.drawString(font, font.plainSubstrByWidth(head, w - 2 * PAD), x + PAD + 1, y + PAD, VanillaUi.LABEL, false);
        String sub = PlanView.progress() != null ? PlanView.progress().getString()
                : PlanView.hasSelection() ? selectedPlanText() : Component.translatable("mccitybuilder.plan.hint").getString();
        g.drawString(font, font.plainSubstrByWidth(sub, w - 2 * PAD), x + PAD + 1, y + PAD + 11, 0xFF555555, false);
        String[] keys = {"build_all", "build_sel", "clear"};
        boolean empty = PlanView.entries.isEmpty() && PlanView.lines.isEmpty();
        boolean[] off = {empty, !PlanView.hasSelection() && PlanView.selectedLine() == null, empty};
        Runnable[] run = {() -> toast(PlanView.commit(false)), () -> toast(PlanView.commit(true)), PlanView::clear};
        int bw = (w - 2 * PAD - 4) / 3, by = y + PAD + 24;
        if (pickMode) by = buildModePicker(g, x + PAD, by, w - 2 * PAD, mx, my);
        if (pickBuilder) by = builderPicker(g, x + PAD, by, w - 2 * PAD, mx, my, false);
        for (int i = 0; i < 3; i++) {
            int bx = x + PAD + i * (bw + 2);
            boolean over = mx >= bx && mx < bx + bw && my >= by && my < by + 20;
            VanillaUi.button(g, bx, by, bw, 20, false, off[i], over);
            VanillaUi.buttonLabel(g, font, Component.translatable("mccitybuilder.plan." + keys[i]).getString(), bx, by, bw, 20, off[i] ? VanillaUi.INK_DISABLED : VanillaUi.INK);
            int fi = i;
            hits.add(new Hit(bx, by, bw, 20, () -> {
                if (off[fi]) return;
                click();
                run[fi].run();
            }, Component.translatable("mccitybuilder.plan." + keys[i] + ".tip")));
        }
        if (mats) {
            // Materials: opens the panel beside this one on the Huts tab; amber label while short.
            int my2 = by + 22, miss = MaterialsView.view(Materials.Tab.ALL).missing(), mw = w - 2 * PAD;
            String ml = Component.translatable("mccitybuilder.materials.title").getString() + (miss > 0 ? " \u00b7 " + Component.translatable("mccitybuilder.materials.col.short").getString().toLowerCase(java.util.Locale.ROOT) + " " + num(miss) : "");
            iconButton(g, x + PAD, my2, mw, 20, "hammer", ml, MaterialsView.open, false, mx >= x + PAD && mx < x + PAD + mw && my >= my2 && my < my2 + 20, miss > 0 ? 0xFFFFB030 : 0);
            anchor("plan_materials", x + PAD, my2, mw, 20);
            hits.add(new Hit(x + PAD, my2, mw, 20, () -> {
                click();
                MaterialsView.open = !MaterialsView.open;
                if (MaterialsView.open) {
                    MaterialsView.tab = Materials.Tab.HUTS;
                    MaterialsView.scroll = 0;
                    editorOpen = false;
                }
            }, Component.translatable("mccitybuilder.materials.row.tip")));
            // No line panel showing a side panel: it goes left of this one, with the same blocker and bottom edge.
            if (MaterialsView.open && linePanel.piecesBox == null) {
                int mh = materialsPanel.matHeight();
                linePanel.piecesBox = new int[]{Math.max(4, x - 4 - w), Math.max(4, Math.min(y + h - mh, height - 4 - mh)), w, mh};
                g.pose().pushPose();
                g.pose().translate(0, 0, SIDE_LIFT);
                materialsPanel.materialsPanel(g, linePanel.piecesBox[0], linePanel.piecesBox[1], w, mh, mx, my);
                g.pose().popPose();
            }
        }
    }

    String selectedPlanText() {
        var e = PlanView.entries.get(PlanView.selected);
        String name = e.isHut() ? net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse(e.hut())).getName().getString()
                : e.path().substring(e.path().lastIndexOf('/') + 1).replace(".blueprint", "");
        int i = PlanView.selected;
        var c = i < PlanView.conflicts.size() ? PlanView.conflicts.get(i) : com.volcanicmg.mccitybuilder.planner.Plan.Conflict.NONE;
        return name + (e.isHut() ? " Lv " + e.level() : "") + (c == com.volcanicmg.mccitybuilder.planner.Plan.Conflict.NONE ? ""
                : "  " + Component.translatable("mccitybuilder.plan.conflict." + c.name().toLowerCase(java.util.Locale.ROOT)).getString());
    }

    /** The toolbar under the banner: the Plan toggle and the Road / Wall tools. */
    void overlayPicker(GuiGraphics g, int mx, int my) {
        // Plan, Road and Wall under the banner, each with the help's pixel icon (the overlay is always on).
        // A narrow screen (a large GUI scale): icons only, so the side panels keep clear of it (the tooltips still name them).
        boolean compact = width < 800;
        int y = 20, bh = 22, pw = compact ? bh : 82, tw = compact ? bh : 74, gap = 4, px = (width - pw - 2 * (tw + gap)) / 2;
        toolbarButton(g, mx, my, px, y, pw, bh, "toolbar_plan", "tb_plan", compact ? "" : Component.translatable(PlanView.on ? "mccitybuilder.plan.on_short" : "mccitybuilder.plan.off_short").getString(),
                PlanView.on, this::togglePlan, Component.translatable("mccitybuilder.plan.tip"));
        String[] tools = {"road", "wall"}, icons = {"tb_road", "draw"};
        for (int i = 0; i < 2; i++) {
            String t = tools[i];
            toolbarButton(g, mx, my, px + pw + gap + i * (tw + gap), y, tw, bh, "toolbar_" + t, icons[i], compact ? "" : Component.translatable("mccitybuilder.line.tool." + t).getString(),
                    t.equals(LineView.tool), () -> useTool(t), Component.translatable("mccitybuilder.line.tool." + t + ".tip"));
        }
    }

    /** A toolbar toggle: icon at the left, label centred in the rest (no label: the icon centred). */
    void toolbarButton(GuiGraphics g, int mx, int my, int x, int y, int w, int h, String id, String icon, String label, boolean on, Runnable run, Component tip) {
        panels.add(new int[]{x, y, w, h});
        VanillaUi.button(g, x, y, w, h, on, false, mx >= x && mx < x + w && my >= y && my < y + h);
        PonderScreen.icon(g, icon, label.isEmpty() ? x + (w - 16) / 2 : x + 4, y + (h - 16) / 2, 1);
        if (!label.isEmpty()) VanillaUi.buttonLabel(g, font, label, x + 20, y, w - 22, h, VanillaUi.INK);
        anchor(id, x, y, w, h);
        hits.add(new Hit(x, y, w, h, run, tip));
    }

    /** "Planner · colony name" at the top, so planner mode is obvious. */
    void banner(GuiGraphics g, IColonyView colony) {
        String t = Component.translatable("mccitybuilder.banner", colony.getName()).getString();
        t = fit(t, (width - (width - 160)) / 2, 5, Math.max(40, width - 160));
        int w = font.width(t) + 16, x = (width - w) / 2;
        panels.add(new int[]{x, 2, w, 16});
        VanillaUi.panel(g, x, 2, w, 16);
        g.drawString(font, t, x + 8, 6, VanillaUi.LABEL, false);
    }

    /**
     * Single piece tool: at the cursor the piece's name, "flush" or "free", its turn and Y (the height offset); along
     * the bottom the keys. Both shrink to the screen: the key bar drops to its first parts, then ends in "…".
     */
    // The planned segment hovered (line tool, not drawing) and since when: its wheel-step hint shows after a short hover.
    static int stepHover = -1;
    static long stepHoverSince;

    /**
     * Edit: a selected single piece's keys in the bar under the toolbar; a planned segment hovered for a moment (line tool
     * or Edit): its wheel steps by the cursor. Both wrap to two rows (no hover needed).
     */
    void editBars(GuiGraphics g, int mx, int my) {
        // Between the palette and the line panel (its last box: it is drawn after this).
        int left = 4 + PALETTE_W + 4, right = Math.min(width - 4 - QUEUE_W - 4, linePanelBox == null ? width : linePanelBox[0] - 4), room = right - left;
        // Too narrow a gap between the panels: no bar (the controls guide still lists the keys).
        if (PlanView.singleSelected() && room >= 60) {
            com.volcanicmg.mccitybuilder.planner.Plan.Entry e = PlanView.entries.get(PlanView.selected);
            String name = e.path().substring(e.path().lastIndexOf('/') + 1).replace(".blueprint", "");
            List<String> rows = twoRows(name + " · " + Component.translatable("mccitybuilder.single.edit_keys").getString(), room - 8);
            int w = 0;
            for (String r : rows) w = Math.max(w, font.width(r));
            w += 8;
            // Under Edit's own bar (the mode and Tab line) when it shows.
            int cx = left + (room - w) / 2, y = LineEdit.edit ? 64 : 48;
            g.fill(cx, y, cx + w, y + 2 + 10 * rows.size(), 0xC0000000);
            for (int k = 0; k < rows.size(); k++) g.drawString(font, rows.get(k), cx + 4, y + 2 + 10 * k, 0xFFFFD040, false);
        }
        int h = LineView.active() && LineView.start == null && LineSingle.hoverSingle < 0 && !LineEdit.dragging() && !RouteView.on ? LineView.hoverLine : -1;
        if (h >= PlanView.lines.size() || h >= 0 && PlanView.locked(PlanView.lines.get(h))) h = -1;
        long now = System.currentTimeMillis();
        if (h != stepHover) {
            stepHover = h;
            stepHoverSince = now;
        }
        if (h < 0 || LineSnapView.snap != null || now - stepHoverSince < 700 || overPanel(mx, my)) return;
        List<String> rows = twoRows(Component.translatable("mccitybuilder.line.step_keys").getString(), Math.min(200, width - 16));
        int w = 0;
        for (String r : rows) w = Math.max(w, font.width(r));
        w += 8;
        int bh = 4 + 10 * rows.size(), x = Math.max(4, Math.min(mx + 14, width - 4 - w)), y = stackLabel("step", x, my + 22 + bh > height - 4 ? Math.max(4, my - 10 - bh) : my + 22, w, bh);
        g.pose().pushPose();
        g.pose().translate(0, 0, 300);
        g.fill(x, y, x + w, y + bh, 0xC0101020);
        for (int k = 0; k < rows.size(); k++) g.drawString(font, rows.get(k), x + 4, y + 3 + 10 * k, 0xFFC0C0C0, false);
        g.pose().popPose();
    }

    void singleHints(GuiGraphics g, int mx, int my) {
        if (Planner.single == null) {
            editBars(g, mx, my);
            return;
        }
        BlockPos at = Planner.anchor();
        String name = Planner.placingName();
        if (at != null) {
            String why = Planner.invalidReason == null || Planner.invalidReason.equals("loading") ? "" : " · " + Component.translatable("mccitybuilder.invalid." + Planner.invalidReason).getString();
            String l1 = name + " · " + Component.translatable(Planner.singleFace != null ? "mccitybuilder.single.flush" : "mccitybuilder.single.free").getString() + why;
            String l2 = Component.translatable("mccitybuilder.single.where", Planner.rotation.ordinal() % 4 * 90, at.getY(), Planner.place.offsetLabel()).getString();
            // Each line wraps to at most two rows (the last cut with an ellipsis), like the line tools' cursor warning: no hover needed.
            int room = Math.min(220, width - 16);
            List<String> rows = new ArrayList<>(), r1 = twoRows(l1, room), r2 = twoRows(l2, room);
            rows.addAll(r1);
            rows.addAll(r2);
            int w = 0;
            for (String r : rows) w = Math.max(w, font.width(r));
            w += 8;
            int bh = 4 + 10 * rows.size(), x = Math.max(4, Math.min(mx + 14, width - 4 - w)), y = stackLabel("single", x, my + 10 + bh > height - 4 ? Math.max(4, my - 10 - bh) : my + 10, w, bh);
            g.pose().pushPose();
            g.pose().translate(0, 0, 300);
            g.fill(x, y, x + w, y + bh, 0xE0101020);
            g.fill(x, y, x + w, y + 1, 0xFF4FD8F0);
            for (int k = 0; k < rows.size(); k++)
                g.drawString(font, rows.get(k), x + 4, y + 3 + 10 * k, k < r1.size() ? why.isEmpty() ? 0xFF4FD8F0 : 0xFFFF7070 : 0xFFC0C0C0, false);
            g.pose().popPose();
        }
        // The keys under the top toolbar, between the palette and the queue panel: two rows, like Edit's bar (still cut: whole on hover).
        String keys = name + " · " + Component.translatable("mccitybuilder.single.keys").getString();
        int left = 4 + PALETTE_W + 4, right = Math.min(width - 4 - QUEUE_W - 4, linePanelBox == null ? width : linePanelBox[0] - 4), room = right - left;
        if (room < 60) return;
        List<String> rows = twoRows(keys, room - 8);
        int w = 0;
        for (String r : rows) w = Math.max(w, font.width(r));
        w += 8;
        int cx = left + (room - w) / 2, y = 48, bh = 2 + 10 * rows.size();
        g.fill(cx, y, cx + w, y + bh, 0xC0000000);
        for (int k = 0; k < rows.size(); k++) g.drawString(font, rows.get(k), cx + 4, y + 2 + 10 * k, 0xFFFFD040, false);
        if (!String.join(" ", rows).equals(keys)) fitTips.add(new Hit(cx, y, w, bh, null, Component.literal(keys)));
    }

    /** @return the text wrapped to {@code w}, at most two rows (the second cut with an ellipsis) */
    List<String> twoRows(String text, int w) {
        List<String> rows = LineHelp.wrap(text, w, font::width);
        if (rows.size() > 2) rows = List.of(rows.get(0), String.join(" ", rows.subList(1, rows.size())));
        // A single word longer than a row is cut too.
        return rows.stream().map(r -> com.volcanicmg.mccitybuilder.planner.EndMark.fit(r, w, font::width)).toList();
    }

    /** @return true when the palette shows what is being placed (a hut or decoration; the Single piece tool has its own picker) */
    static boolean placingInPalette() {
        return Planner.isPlacing() && Planner.single == null;
    }

    /** Where the view centre is beyond the player's entity tracking range: citizens there aren't sent, so say so (no stale dots). */
    void citizenRangeHint(GuiGraphics g) {
        if (!com.volcanicmg.mccitybuilder.Config.SHOW_CITIZENS.get() || minecraft.player == null || Planner.drone == null) return;
        var hit = Planner.pick(0.5, 0.5);
        double x = hit != null ? hit.getLocation().x : Planner.drone.x, z = hit != null ? hit.getLocation().z : Planner.drone.z;
        int range = OverlayView.citizenRange();
        if (Math.hypot(x - minecraft.player.getX(), z - minecraft.player.getZ()) <= range) return;
        String t = Component.translatable("mccitybuilder.citizens.out_of_range", range).getString();
        t = fit(t, 8, height - 16, width - 16);
        int w = font.width(t) + 8, cx = (width - w) / 2, y = height - 16;
        g.fill(cx, y, cx + w, y + 12, 0x90000000);
        g.drawString(font, t, cx + 4, y + 2, 0xFFE0E0E0, false);
    }

    /** Moves the hits added since {@code from} to the front of {@code hits}, behind a blocker over the box (a panel drawn over the others takes its clicks and tooltips). */
    void raise(int from, int x, int y, int w, int h) {
        List<Hit> mine = new ArrayList<>(hits.subList(from, hits.size()));
        hits.subList(from, hits.size()).clear();
        hits.add(0, new Hit(x, y, w, h, BLOCK, null));
        hits.addAll(0, mine);
    }

    /** @return the first blocker hit covering the point, or null */
    Hit blockerAt(double mx, double my) {
        for (Hit h : hits) if (h.action() == BLOCK && h.in(mx, my)) return h;
        return null;
    }

    /** @return whether a blocker hit (a panel drawn over others) covers the point */
    boolean blockedAt(double mx, double my) {
        for (Hit h : hits) if (h.action() == BLOCK && h.in(mx, my)) return true;
        return false;
    }

    boolean overPanel(double mx, double my) {
        for (int[] p : panels) if (mx >= p[0] && mx < p[0] + p[2] && my >= p[1] && my < p[1] + p[3]) return true;
        return false;
    }

    // ---- palette ----

    // The palette's tab: huts, or the pack's decorations (kept for the client session).
    static boolean decoTab;
    // The Other tab (a decoration-like tab: road / wall folder blueprints the line tools don't place).
    static boolean otherTab;

    /**
     * @return the category picker's ids: on the Huts tab creative starts with "all" (every hut in one grid), survival
     * as before; on the Decorations tab "all" then the style pack's decoration folders, each once its blueprints have
     * loaded and it has any that aren't road / wall pieces
     */
    static List<String> categories() {
        List<String> out = new ArrayList<>();
        if (decoTab) {
            out.add("all");
            for (String f : Blueprints.decoFolders(pack())) if (!decorations(f).isEmpty()) out.add("deco:" + f);
            return out;
        }
        if (Planner.creative()) out.add("all");
        // Survival: the huts in the inventory come first, when there are any.
        else if (!PlanView.on && !ownedHuts().isEmpty()) out.add("owned");
        out.addAll(HutCatalog.CATEGORIES);
        return out;
    }

    /**
     * @return a folder's decorations without the road / wall pieces (the line tools' business), unless that would
     * hide every one of them; empty while they load
     */
    static List<Blueprints.Hut> decorations(String folder) {
        // Worked out once per pack, tab, set-up and piece loads (the palette asks every frame, per folder).
        List<Object> stamp = List.of(pack(), otherTab, PieceCatalog.setupVersion, PieceCatalog.loadVersion, Blueprints.generation);
        if (!stamp.equals(decoStamp)) {
            decoCache.clear();
            decoStamp = stamp;
        }
        List<Blueprints.Hut> done = decoCache.get(folder);
        if (done != null) return done;
        List<Blueprints.Hut> out = decorationsNow(folder);
        // Not cached while the folder or the pack's pieces load (it changes without a stamp change).
        if (Blueprints.decorations(pack(), folder) != null && (!otherTab || PieceCatalog.families(pack()) != null)) decoCache.put(folder, out);
        return out;
    }

    static final Map<String, List<Blueprints.Hut>> decoCache = new java.util.HashMap<>();
    static List<Object> decoStamp;

    static List<Blueprints.Hut> decorationsNow(String folder) {
        List<Blueprints.Hut> all = Blueprints.decorations(pack(), folder);
        if (all == null) return List.of();
        List<Blueprints.Hut> out = new ArrayList<>();
        if (otherTab) {
            for (Blueprints.Hut h : all) if (PieceCatalog.other(pack(), h.path())) out.add(h);
            return out;
        }
        for (Blueprints.Hut h : all) if (PieceCatalog.toolOf(pack(), h.path()) == null) out.add(h);
        return out.isEmpty() ? all : out;
    }

    /** @return the chosen decoration folder on the Decorations tab ("" for all of them), or null on the Huts tab */
    static String decoFolder() {
        return !decoTab ? null : category().startsWith("deco:") ? category().substring(5) : "";
    }

    /** @return the chosen decoration folder's decorations (every folder's for "all") matching the search */
    static List<Blueprints.Hut> decos() {
        String folder = decoFolder();
        if (folder == null) return List.of();
        List<Blueprints.Hut> all = new ArrayList<>();
        if (folder.isEmpty()) for (String f : Blueprints.decoFolders(pack())) all.addAll(decorations(f));
        else all.addAll(decorations(folder));
        String q = search.trim().toLowerCase(java.util.Locale.ROOT);
        return q.isEmpty() ? all : all.stream().filter(h -> h.blueprint().getFileName().toLowerCase(java.util.Locale.ROOT).contains(q)).toList();
    }

    /** @return the list's rows: on "all", each folder's name (a String header) then its matching decorations */
    static List<Object> decoRows() {
        String folder = decoFolder();
        if (folder == null) return List.of();
        String q = search.trim().toLowerCase(java.util.Locale.ROOT);
        List<Object> out = new ArrayList<>();
        for (String f : folder.isEmpty() ? Blueprints.decoFolders(pack()) : List.of(folder)) {
            List<Blueprints.Hut> in = decorations(f).stream().filter(h -> q.isEmpty() || h.blueprint().getFileName().toLowerCase(java.util.Locale.ROOT).contains(q)).toList();
            if (in.isEmpty()) continue;
            if (folder.isEmpty()) out.add(f);
            out.addAll(in);
        }
        return out;
    }

    static final int DECO_ROWS = 12, DECO_ROW_H = 11;
    // Right-click targets this frame: palette decoration rows and folder headers (the set-up screen for their folder).
    final List<Hit> setupHits = new ArrayList<>();
    static int decoScroll;
    int[] paletteRect = new int[4];

    /** @return the chosen category, or the first one when none is chosen yet (or it is creative-only in survival) */
    static String category() {
        List<String> cats = categories();
        // Survival with huts in the inventory opens on them until another category is picked.
        if (category == null || !cats.contains(category) || "owned".equals(cats.get(0)) && !ownedPicked) category = cats.get(0);
        return category;
    }

    // Set once the player picks a category on the Huts tab this session (then "owned" no longer takes over).
    static boolean ownedPicked;

    /** @return the placeable huts in the survival player's inventory (empty in creative) */
    static java.util.Set<Block> ownedHuts() {
        Minecraft mc = Minecraft.getInstance();
        java.util.Set<Block> out = new java.util.HashSet<>();
        if (mc.player == null || mc.player.isCreative()) return out;
        var inv = mc.player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++)
            if (inv.getItem(i).getItem() instanceof net.minecraft.world.item.BlockItem bi && bi.getBlock() instanceof AbstractBlockHut<?>
                    && !HutCatalog.hidden(BuiltInRegistries.BLOCK.getKey(bi.getBlock()).getPath())) out.add(bi.getBlock());
        return out;
    }

    /** @return palette huts: the category's, or with a search every hut whose name contains it */
    static List<Block> huts() {
        List<Block> out = new ArrayList<>();
        String q = search.trim().toLowerCase(java.util.Locale.ROOT);
        java.util.Set<Block> owned = ownedHuts();
        for (AbstractColonyBlock<?> b : ModBlocks.getHuts()) {
            if (!(b instanceof AbstractBlockHut<?>)) continue;
            String path = BuiltInRegistries.BLOCK.getKey(b).getPath();
            if (HutCatalog.hidden(path)) continue;
            String cat = category();
            boolean inCat = cat.equals("all") || (cat.equals("owned") ? owned.contains(b) : HutCatalog.category(path).equals(cat));
            if (q.isEmpty() ? inCat : b.getName().getString().toLowerCase(java.util.Locale.ROOT).contains(q)) out.add(b);
        }
        out.sort(Comparator.comparing(b -> b.getName().getString()));
        return out;
    }

    // Palette search text and whether the field has the keyboard.
    static String search = "";
    static boolean searchFocused;

    /** @return true while the palette search has the keyboard (camera keys then do nothing) */
    static boolean typing() {
        return searchFocused;
    }
    static final int COST_ROWS = 12;

    void palette(GuiGraphics g, int mx, int my) {
        Minecraft mc = Minecraft.getInstance();
        boolean decoMode = decoFolder() != null;
        List<Block> huts = decoMode ? List.of() : huts();
        List<Blueprints.Hut> decos = decoMode ? decos() : List.of();
        List<Block> recent = Planner.recent;
        int rows = Math.max(1, (huts.size() + COLS - 1) / COLS);
        List<Object> drows = decoMode ? decoRows() : List.of();
        decoScroll = Math.max(0, Math.min(decoScroll, drows.size() - DECO_ROWS));
        int gridH = decoMode ? Math.max(1, Math.min(drows.size(), DECO_ROWS)) * DECO_ROW_H : rows * SLOT;
        Map<String, Integer> need = Planner.placingHut != null ? Blueprints.cost(Planner.placingHut) : null;
        // The placing block; a hut adds a level picker row.
        int placingH = !placingInPalette() ? 12 : 62 + (levelPicker() ? 20 : 0) + (designPicker() ? 20 : 0) + (modePickerShown() ? 20 : 0) + (builderPickerShown() ? 20 : 0);
        int fixedH = PAD + 20 + 16 + 4 + 20 + 20 + (recent.isEmpty() ? 0 : 10 + SLOT + 4) + gridH + 6 + placingH + 12 + 10 + PAD;
        // As many material rows as fit on screen (at least 3, at most 12).
        int costRows = Math.max(3, Math.min(COST_ROWS, (height - 8 - fixedH) / 10));
        com.volcanicmg.mccitybuilder.planner.Costs.Summary cost = need == null ? null
                : com.volcanicmg.mccitybuilder.planner.Costs.summarize(need, inventory(), costRows);
        int costH = !placingInPalette() ? 0 : 12 + (cost == null ? 10 : cost.rows().size() * 10 + (cost.more() > 0 ? 10 : 0));
        int x = 4, y = 4, w = PALETTE_W;
        int h = PAD + 20 + 16 + 4 + 20 + 20 + (recent.isEmpty() ? 0 : 10 + SLOT + 4) + gridH + 6 + placingH + costH + PAD;
        panels.add(new int[]{x, y, w, h});
        paletteRect = new int[]{x, y, w, h};
        VanillaUi.panel(g, x, y, w, h);
        int ix = x + PAD, yy = y + PAD, iw = w - 2 * PAD;
        // Tabs: Huts | Decorations | Other (the chosen one drawn as an inset).
        int tw2 = (iw - 4) / 3;
        for (int i = 0; i < 3; i++) {
            int bx = ix + i * (tw2 + 2), tab = i;
            boolean on = (decoTab ? otherTab ? 2 : 1 : 0) == i, over = mx >= bx && mx < bx + tw2 && my >= yy && my < yy + 16;
            VanillaUi.button(g, bx, yy, tw2, 16, on, false, over);
            VanillaUi.buttonLabel(g, font, Component.translatable(i == 0 ? "mccitybuilder.huts" : i == 1 ? "mccitybuilder.decorations.tab" : "mccitybuilder.other").getString(), bx, yy, tw2, 16,
                    VanillaUi.ink(on, false));
            boolean deco = i >= 1;
            hits.add(new Hit(bx, yy, tw2, 16, () -> {
                if (on) return;
                click();
                boolean wasDeco = decoTab;
                decoTab = deco;
                otherTab = tab == 2;
                // Another decoration-like tab: its own folders.
                if (deco && wasDeco) category = null;
                search = "";
                decoScroll = 0;
                if (deco ? Planner.placing != null : Planner.deco != null) Planner.stopPlacing();
            }, Component.translatable(i == 2 ? "mccitybuilder.other.tip" : deco ? "mccitybuilder.decorations.tip" : "mccitybuilder.huts.tip")));
        }
        yy += 20;
        // Search field (click to type; Esc clears it).
        VanillaUi.textField(g, ix, yy, iw, 16);
        String caret = searchFocused && System.currentTimeMillis() / 400 % 2 == 0 ? "_" : "";
        boolean empty = search.isEmpty();
        g.drawString(font, empty && !searchFocused ? Component.translatable(decoTab ? otherTab ? "mccitybuilder.search_other" : "mccitybuilder.search_deco" : "mccitybuilder.search").getString() : search + caret, ix + 4, yy + 4,
                empty && !searchFocused ? 0xFF707070 : 0xFFE0E0E0, true);
        int fy = yy;
        hits.add(new Hit(ix, fy, iw, 16, () -> searchFocused = true, null));
        yy += 20;
        List<String> packs = Blueprints.packs();
        String cur = pack();
        yy = picker(g, ix, yy, iw, cur.isEmpty() ? "-" : cur, mx, my, d -> {
            if (packs.isEmpty()) return;
            int i = Math.max(0, packs.indexOf(pack()));
            pickPack(packs.get(Math.floorMod(i + d, packs.size())));
            // A building move keeps going; the pack only changes what a new hut would be.
            if (Planner.placing != null && Planner.moving == null) Planner.startPlacing(Planner.placing);
            else if (Planner.deco != null) Planner.stopPlacing();
            click();
        }, Component.translatable("mccitybuilder.pack"));
        String catLabel = !search.isEmpty() ? Component.translatable("mccitybuilder.search_results", decoMode ? decos.size() : huts.size()).getString()
                : decoMode && !decoFolder().isEmpty() ? Component.translatable("mccitybuilder.category.deco", decoFolder()).getString()
                : Component.translatable("mccitybuilder.category." + (decoMode ? otherTab ? "all_other" : "all_deco" : category())).getString();
        yy = picker(g, ix, yy, iw, catLabel, mx, my, d -> {
            List<String> cats = categories();
            category = cats.get(Math.floorMod(cats.indexOf(category()) + d, cats.size()));
            if (!decoMode) ownedPicked = true;
            search = "";
            decoScroll = 0;
            click();
        }, Component.translatable("mccitybuilder.category"));
        if (!recent.isEmpty()) {
            g.drawString(font, Component.translatable("mccitybuilder.recent"), ix + 1, yy, VanillaUi.LABEL, false);
            yy += 10;
            for (int i = 0; i < recent.size(); i++) hutSlot(g, recent.get(i), ix + i * SLOT, yy, mx, my);
            yy += SLOT + 4;
        }
        if (decoMode) {
            // Decorations: a scrollable list of names under folder headers (wheel over the palette).
            for (int i = 0; i < Math.min(DECO_ROWS, drows.size() - decoScroll); i++) {
                int ry = yy + i * DECO_ROW_H;
                if (drows.get(decoScroll + i) instanceof String header) {
                    g.drawString(font, font.plainSubstrByWidth(header, iw - 4), ix + 1, ry + 2, 0xFF404040, false);
                    g.fill(ix, ry + DECO_ROW_H - 1, ix + iw, ry + DECO_ROW_H, VanillaUi.SLOT);
                    // A folder header opens that folder (its own category).
                    hits.add(new Hit(ix, ry, iw, DECO_ROW_H, () -> {
                        click();
                        category = "deco:" + header;
                        decoScroll = 0;
                    }, Component.translatable("mccitybuilder.palette.folder.tip")));
                    setupHits.add(new Hit(ix, ry, iw, DECO_ROW_H, () -> minecraft.setScreen(new PieceSetScreen(pack(), com.volcanicmg.mccitybuilder.planner.PieceSets.folder(header + "/x.blueprint"), null)), null));
                    continue;
                }
                Blueprints.Hut d = (Blueprints.Hut) drows.get(decoScroll + i);
                String dFolder = com.volcanicmg.mccitybuilder.planner.PieceSets.folder(d.path());
                setupHits.add(new Hit(ix, ry, iw, DECO_ROW_H, () -> minecraft.setScreen(new PieceSetScreen(pack(), dFolder, null)), null));
                boolean sel = Planner.deco != null && Planner.deco.path().equals(d.path()), over = mx >= ix && mx < ix + iw && my >= ry && my < ry + DECO_ROW_H;
                if (over) {
                    previewDeco = d;
                    previewY = ry;
                }
                if (sel || over) g.fill(ix, ry, ix + iw, ry + DECO_ROW_H, sel ? 0x60FFFFFF : 0x30FFFFFF);
                g.drawString(font, font.plainSubstrByWidth(d.blueprint().getFileName(), iw - 4), ix + 2, ry + 2, VanillaUi.LABEL, false);
                hits.add(new Hit(ix, ry, iw, DECO_ROW_H, () -> {
                    click();
                    if (sel) Planner.stopPlacing();
                    else Planner.startPlacingDeco(d);
                }, Component.translatable("mccitybuilder.sets.deco.tip")));
            }
        } else for (int i = 0; i < huts.size(); i++) hutSlot(g, huts.get(i), ix + i % COLS * SLOT, yy + i / COLS * SLOT, mx, my);
        if (decoMode ? decos.isEmpty() : huts.isEmpty()) {
            // Other: still loading only while the pack's pieces load; then nothing here, or nothing matching.
            String none = !decoMode ? "mccitybuilder.no_match" : !otherTab ? "mccitybuilder.no_match_deco" : PieceCatalog.families(pack()) == null ? "mccitybuilder.invalid.loading"
                    : search.isEmpty() ? "mccitybuilder.other.none" : "mccitybuilder.no_match_other";
            g.drawString(font, Component.translatable(none), ix + 1, yy + 2, 0xFF606060, false);
        }
        yy += gridH + 6;
        String counter = decoMode && drows.size() > DECO_ROWS ? (decoScroll + 1) + "-" + Math.min(drows.size(), decoScroll + DECO_ROWS) + "/" + drows.size() : "";
        int cw = counter.isEmpty() ? 0 : font.width(counter) + 4;
        if (cw > 0) g.drawString(font, counter, ix + iw - cw + 4, yy, 0xFF606060, false);
        if (!placingInPalette()) {
            g.drawString(font, font.plainSubstrByWidth(Component.translatable(decoMode ? otherTab ? "mccitybuilder.pick_other" : "mccitybuilder.pick_deco" : "mccitybuilder.pick_hut").getString(), iw - cw), ix + 1, yy, VanillaUi.LABEL, false);
            return;
        }
        // What is being placed, its state, and its materials.
        g.drawString(font, font.plainSubstrByWidth(Planner.placingName(), iw - cw), ix + 1, yy, VanillaUi.LABEL, false);
        String reason = Planner.invalidReason;
        Component line = reason != null ? Component.translatable("mccitybuilder.invalid." + reason)
                : Component.translatable(Planner.adjusting() ? "mccitybuilder.adjust_then_place" : "mccitybuilder.click_to_drop");
        if (Planner.placing != null && Blueprints.loading(pack(), Planner.placing)) line = Component.translatable("mccitybuilder.invalid.loading");
        else if (Planner.placing != null && Blueprints.missing(pack(), Planner.placing)) line = Component.translatable("mccitybuilder.no_blueprint");
        g.drawString(font, font.plainSubstrByWidth(line.getString(), iw), ix + 1, yy + 11, reason == null ? 0xFF206020 : 0xFFA02020, false);
        g.drawString(font, fit(Component.translatable(Planner.rotation.isMirrored() ? "mccitybuilder.rotation_mirrored" : "mccitybuilder.rotation",
                degrees(Planner.rotation.rotation())).getString(), ix + 1, yy + 21, iw - 2), ix + 1, yy + 22, VanillaUi.LABEL, false);
        // Height relative to the ground, with ▲ ▼ buttons.
        String off = Planner.place.offset == 0 ? Component.translatable("mccitybuilder.height_ground").getString() : Planner.place.offsetLabel();
        g.drawString(font, fit(Component.translatable("mccitybuilder.height", off).getString(), ix + 1, yy + 36, iw - 46), ix + 1, yy + 37, VanillaUi.LABEL, false);
        iconButton(g, "up", ix + iw - 40, yy + 32, mx, my, () -> Planner.raise(1), Component.translatable("mccitybuilder.raise"));
        iconButton(g, "down", ix + iw - 20, yy + 32, mx, my, () -> Planner.raise(-1), Component.translatable("mccitybuilder.lower"));
        if (Planner.instant() || Planner.moving != null || Planner.movingDeco != null)
            g.drawString(font, fit(Component.translatable("mccitybuilder.creative_instant").getString(), ix + 1, yy + 49, iw - 2), ix + 1, yy + 50, 0xFF2050A0, false);
        else if (Planner.deco != null) g.drawString(font, fit(Component.translatable("mccitybuilder.deco_survival").getString(), ix + 1, yy + 49, iw - 2), ix + 1, yy + 50, 0xFF2050A0, false);
        if (levelPicker()) {
            // Level picker: 1 .. the highest level the style pack has a blueprint for (survival: placed at 1, then built up to it).
            Blueprints.Hut one = Blueprints.alt(pack(), Planner.placing, Planner.placingAlt);
            int max = one == null ? 1 : Blueprints.maxLevel(one);
            boolean c = Planner.instant() || Planner.moving != null;
            picker(g, ix, yy + 62, iw, Component.translatable(c ? "mccitybuilder.paste_level" : "mccitybuilder.build_level", Planner.placingLevel, max).getString(), mx, my, d -> {
                Planner.setPlacingLevel(Math.floorMod(Planner.placingLevel - 1 + d, max) + 1);
                click();
            }, Component.translatable(c ? "mccitybuilder.paste_level.tip" : "mccitybuilder.build_level.tip"));
        }
        yy += levelPicker() ? 82 : 62;
        // Design picker for huts the style pack has alternatives for (a move keeps the building's own).
        List<Blueprints.Hut> alts = designPicker() ? Blueprints.alts(pack(), Planner.placing) : null;
        if (alts != null) {
            int n = Math.floorMod(Planner.placingAlt, alts.size());
            yy = picker(g, ix, yy - 2, iw, Component.translatable("mccitybuilder.design", Blueprints.altName(alts, n), n + 1, alts.size()).getString(), mx, my, d -> {
                Planner.setPlacingAlt(Math.floorMod(n + d, alts.size()));
                click();
            }, Component.translatable("mccitybuilder.design.tip"));
        }
        if (modePickerShown()) yy = buildModePicker(g, ix, yy - 2, iw, mx, my);
        // Survival huts: which builder takes the build order (decorations go through MineColonies' own window, which asks).
        if (builderPickerShown()) yy = builderPicker(g, ix, yy - 2, iw, mx, my, false);
        // The list is the shown blueprint's: the picked level's for a hut (that level alone, not the levels below).
        g.drawString(font, fit((Planner.placing != null ? Component.translatable("mccitybuilder.materials", Planner.placingLevel)
                : Component.translatable("mccitybuilder.materials_deco")).getString(), ix + 1, yy - 1, iw - 2), ix + 1, yy, VanillaUi.LABEL, false);
        yy += 12;
        if (cost == null) {
            g.drawString(font, Component.translatable("mccitybuilder.invalid.loading"), ix + 1, yy, 0xFF606060, false);
            return;
        }
        for (com.volcanicmg.mccitybuilder.planner.Costs.Row r : cost.rows()) {
            var item = BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(r.item()));
            int c = switch (r.status()) {
                case ENOUGH -> 0xFF206020;
                case PARTIAL -> 0xFF806000;
                case NONE -> 0xFFA02020;
            };
            String count = Math.min(r.have(), r.need()) + "/" + r.need();
            g.drawString(font, count, ix + 1, yy, c, false);
            g.drawString(font, font.plainSubstrByWidth(new ItemStack(item).getHoverName().getString(), iw - 46), ix + 46, yy, VanillaUi.LABEL, false);
            yy += 10;
        }
        if (cost.more() > 0) g.drawString(font, fit(Component.translatable("mccitybuilder.more_items", cost.more()).getString(), ix + 1, yy - 1, iw - 2), ix + 1, yy, 0xFF606060, false);
    }

    // The decoration name under the cursor in the palette this frame, and its row.
    Blueprints.Hut previewDeco;
    int previewY;
    // The one decoration preview kept baked; freed when the hover moves on.
    String previewKey;

    /** A turning 3D preview of the hovered palette decoration beside the palette, with its name and size. */
    void decoPreview(GuiGraphics g) {
        Blueprints.Hut d = previewDeco;
        previewDeco = null;
        String key = d == null ? null : "deco|" + d.pack() + "|" + d.path();
        if (previewKey != null && !previewKey.equals(key)) PieceView.forget(previewKey);
        previewKey = key;
        if (d == null) return;
        var bp = d.blueprint();
        int w = 128, h = 128 + 24, x = 4 + PALETTE_W + 4, y = Math.max(4, Math.min(previewY - 20, height - h - 4));
        VanillaUi.panel(g, x, y, w, h);
        PieceView.render(g, key, bp, x + PAD, y + PAD, w - 2 * PAD, w - 2 * PAD);
        g.drawString(font, font.plainSubstrByWidth(bp.getFileName(), w - 2 * PAD), x + PAD + 1, y + w - PAD + 3, VanillaUi.LABEL, false);
        g.drawString(font, bp.getSizeX() + " \u00d7 " + bp.getSizeY() + " \u00d7 " + bp.getSizeZ(), x + PAD + 1, y + w - PAD + 13, 0xFF555555, false);
    }

    /** @return item id → count in the player's inventory */
    static Map<String, Integer> inventory() {
        Map<String, Integer> out = new java.util.HashMap<>();
        var inv = Minecraft.getInstance().player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty()) out.merge(BuiltInRegistries.ITEM.getKey(st.getItem()).toString(), st.getCount(), Integer::sum);
        }
        return out;
    }

    /**
     * One hut in an inventory slot. Survival: greyed with none in the inventory or while research still locks it.
     * Creative: no restrictions; greyed only once the style pack turns out to have no blueprint for it.
     */
    void hutSlot(GuiGraphics g, Block hut, int sx, int sy, int mx, int my) {
        Minecraft mc = Minecraft.getInstance();
        boolean creative = mc.player.isCreative();
        VanillaUi.slot(g, sx, sy, SLOT, SLOT);
        int count = mc.player.getInventory().countItem(hut.asItem());
        boolean locked = !creative && hut instanceof AbstractBlockHut<?> h && !h.areRequirementsMet(mc.level, mc.player.blockPosition(), mc.player);
        // Plan mode plans anything: research and the inventory only matter when the plan is built (Build all checks both).
        boolean blocked = locked && !PlanView.on;
        boolean missing = creative && Blueprints.missing(pack(), hut);
        g.renderItem(new ItemStack(hut), sx + 1, sy + 1);
        if (count > 0) g.renderItemDecorations(font, new ItemStack(hut, count), sx + 1, sy + 1);
        if (blocked || missing || count <= 0 && !creative && !PlanView.on) g.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, blocked ? 0xB0555555 : 0x908B8B8B);
        if (hut == Planner.placing) outline(g, sx + 1, sy + 1, SLOT - 2, SLOT - 2, 0xFFFFFFFF);
        // Survival: huts in the inventory get a green frame.
        else if (!creative && count > 0) outline(g, sx + 1, sy + 1, SLOT - 2, SLOT - 2, 0xFF55DD55);
        if (mx >= sx && mx < sx + SLOT && my >= sy && my < sy + SLOT) g.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, 0x80FFFFFF);
        net.minecraft.network.chat.MutableComponent tip = Component.empty().append(hut.getName());
        if (locked) {
            tip.append(Component.literal("\n")).append(Component.translatable("mccitybuilder.requires_research").withStyle(net.minecraft.ChatFormatting.RED));
            for (var req : ((AbstractBlockHut<?>) hut).getRequirements(mc.level, mc.player.blockPosition(), mc.player))
                tip.append(Component.literal("\n")).append(req);
        } else if (creative) tip.append(Component.literal("\n")).append(Component.translatable(missing ? "mccitybuilder.no_blueprint" : "mccitybuilder.creative"));
        else tip.append(Component.literal("\n")).append(count > 0 ? Component.translatable("mccitybuilder.in_inventory", count)
                : Component.translatable("mccitybuilder.none_in_inventory"));
        hits.add(new Hit(sx, sy, SLOT, SLOT, () -> {
            if (blocked) return;
            click();
            if (Planner.placing == hut) Planner.stopPlacing();
            else Planner.startPlacing(hut);
        }, tip));
    }

    static int degrees(net.minecraft.world.level.block.Rotation r) {
        return switch (r) {
            case NONE -> 0;
            case CLOCKWISE_90 -> 90;
            case CLOCKWISE_180 -> 180;
            case COUNTERCLOCKWISE_90 -> 270;
        };
    }

    /** A 20x20 vanilla button with a 16x16 {@link ActionIcons} icon, 1 texel = 1 GUI pixel. */
    void iconButton(GuiGraphics g, String icon, int x, int y, int mx, int my, Runnable run, Component tip) {
        boolean over = mx >= x && mx < x + 20 && my >= y && my < y + 20;
        VanillaUi.button(g, x, y, 20, 20, false, false, over);
        for (int r = 0; r < ActionIcons.SIZE; r++)
            for (int c = 0; c < ActionIcons.SIZE; c++) {
                int col = ActionIcons.color(icon, c, r);
                if (col != 0) g.fill(x + 2 + c, y + 2 + r, x + 3 + c, y + 3 + r, col);
            }
        hits.add(new Hit(x, y, 20, 20, () -> {
            click();
            run.run();
        }, tip));
    }

    /** ADJUST: a floating bar of vanilla buttons under the dropped ghost: place, rotate, mirror, move (camera-relative), raise, lower, cancel. */
    /** Route mode: Accept / Try another / Cancel under the route's end once it is shown (Try another and Cancel when none was found). */
    void routeBar(GuiGraphics g, int mx, int my) {
        int[] at = LineView.active() ? RouteView.barAnchor() : null;
        if (at == null) return;
        boolean found = RouteView.phase == RouteView.Phase.PREVIEW, other = found || "no_other".equals(RouteView.fail);
        String[] keys = {"accept", "another", "cancel"};
        int bw = 0, n = 3, h = 28;
        for (String k : keys) bw = Math.max(bw, font.width(Component.translatable("mccitybuilder.route." + k).getString()) + 16);
        int w = n * (bw + 2) + 6;
        double[] ndc = Planner.project(at[0] + 0.5, LineView.groundY(at[0], at[1]) + 1, at[1] + 0.5);
        int x = ndc == null ? (width - w) / 2 : (int) Math.round((ndc[0] + 1) / 2 * width) - w / 2;
        int y = ndc == null ? height - 80 : (int) Math.round((1 - ndc[1]) / 2 * height) + 16;
        x = Math.max(4, Math.min(width - w - 4, x));
        y = Math.max(24, Math.min(height - h - 4, y));
        panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        Runnable[] run = {() -> {
            if (RouteView.accept()) toast(Component.translatable("mccitybuilder.route.accepted"));
        }, RouteView::another, RouteView::restart};
        for (int i = 0; i < n; i++) {
            int bx = x + 4 + i * (bw + 2), by = y + 4;
            boolean off = i == 0 && !found || i == 1 && !other, over = mx >= bx && mx < bx + bw && my >= by && my < by + 20;
            // The panel's button look: white label with shadow (grey when off); Accept green, the primary action like Build.
            iconButton(g, bx, by, bw, 20, null, Component.translatable("mccitybuilder.route." + keys[i]).getString(), i == 0 && found, off, over, 0);
            anchor("route_" + keys[i], bx, by, bw, 20);
            Runnable r = run[i];
            hits.add(new Hit(bx, by, bw, 20, () -> {
                if (off) return;
                click();
                r.run();
            }, Component.translatable("mccitybuilder.route." + keys[i] + ".tip")));
        }
    }

    void actionBar(GuiGraphics g, int mx, int my) {
        BlockPos at = Planner.anchor();
        if (!Planner.adjusting() || at == null) return;
        double[] ndc = Planner.project(at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5);
        int n = 10, w = n * 22 + 6, h = 28;
        int x = ndc == null ? (width - w) / 2 : (int) Math.round((ndc[0] + 1) / 2 * width) - w / 2;
        int y = ndc == null ? height - 80 : (int) Math.round((1 - ndc[1]) / 2 * height) + 16;
        x = Math.max(4, Math.min(width - w - 4, x));
        y = Math.max(24, Math.min(height - h - 4, y));
        panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        String[] icons = {"place", "rotate", "mirror", "left", "forward", "back", "right", "up", "down", "cancel"};
        String[] tips = {"mccitybuilder.action.place", "mccitybuilder.action.rotate", "mccitybuilder.action.mirror", "mccitybuilder.action.left",
                "mccitybuilder.action.forward", "mccitybuilder.action.back", "mccitybuilder.action.right", "mccitybuilder.raise", "mccitybuilder.lower",
                "mccitybuilder.action.cancel"};
        Runnable[] run = {this::place, Planner::rotatePlacing, Planner::mirrorPlacing, () -> Planner.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.LEFT, hasShiftDown()),
                () -> Planner.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.FORWARD, hasShiftDown()), () -> Planner.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.BACK, hasShiftDown()),
                () -> Planner.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.RIGHT, hasShiftDown()), () -> Planner.raise(1), () -> Planner.raise(-1), Planner::back};
        for (int i = 0; i < n; i++) iconButton(g, icons[i], x + 4 + i * 22, y + 4, mx, my, run[i], Component.translatable(tips[i]));
    }

    /** Place / Enter: sends the placement with feedback. */
    void place() {
        if (Planner.confirm()) {
            toast(Component.translatable(Planner.instant() ? "mccitybuilder.placed_creative" : "mccitybuilder.placed"));
            Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                    net.minecraft.sounds.SoundEvents.ANVIL_PLACE, 1.2f, 0.35f));
        } else if (Planner.invalidReason != null) toast(Component.translatable("mccitybuilder.invalid." + Planner.invalidReason));
    }

    static void click() {
        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1f));
    }

    /** A "[<] label [>]" row; {@code step} gets -1 or +1. @return the y below it */
    int picker(GuiGraphics g, int x, int y, int w, String label, int mx, int my, java.util.function.IntConsumer step, Component tip) {
        int bw = 16;
        boolean overL = mx >= x && mx < x + bw && my >= y && my < y + 16, overR = mx >= x + w - bw && mx < x + w && my >= y && my < y + 16;
        VanillaUi.button(g, x, y, bw, 16, false, false, overL);
        VanillaUi.button(g, x + w - bw, y, bw, 16, false, false, overR);
        VanillaUi.slot(g, x + bw + 2, y, w - 2 * bw - 4, 16);
        g.drawString(font, "<", x + 5, y + 4, linePanel.lit ? 0xFFFFFFFF : VanillaUi.INK, linePanel.lit);
        g.drawString(font, ">", x + w - bw + 6, y + 4, linePanel.lit ? 0xFFFFFFFF : VanillaUi.INK, linePanel.lit);
        String l = fit(label, x + bw + 2, y + 3, w - 2 * bw - 10);
        g.drawString(font, l, x + (w - font.width(l)) / 2, y + 4, 0xFFFFFFFF, true);
        hits.add(new Hit(x, y, bw, 16, () -> step.accept(-1), tip));
        hits.add(new Hit(x + w - bw, y, bw, 16, () -> step.accept(1), tip));
        return y + 16 + linePanel.pickGap;
    }

    /**
     * Creative only: the build mode (Instant / Builders (free) / Builders), saved in the client config. Builders (free)
     * on a server without City Builder reads "Builders (not free)" (it runs as Builders).
     *
     * @return the y below it
     */
    int buildModePicker(GuiGraphics g, int x, int y, int w, int mx, int my) {
        return buildModePicker(g, x, y, w, mx, my, null);
    }

    /** @param lead a label to the left (the value then drops its own "Build: " prefix), or null */
    int buildModePicker(GuiGraphics g, int x, int y, int w, int mx, int my, String lead) {
        var m = com.volcanicmg.mccitybuilder.Config.BUILD_MODE.get();
        String k = "mccitybuilder.build_mode." + m.name().toLowerCase(java.util.Locale.ROOT)
                + (m == com.volcanicmg.mccitybuilder.Config.BuildMode.BUILDERS_FREE && !Planner.funded() ? "_no_server" : "");
        java.util.function.IntConsumer step = d -> {
            Planner.cycleBuildMode(d);
            click();
        };
        String text = Component.translatable(k).getString();
        return lead == null ? picker(g, x, y, w, text, mx, my, step, Component.translatable(k + ".tip"))
                : lead.isEmpty() ? picker(g, x, y, w, afterColon(text), mx, my, step, Component.translatable(k + ".tip"))
                : labeledPicker(g, x, y, w, lead, afterColon(text), mx, my, step, Component.translatable(k + ".tip"));
    }

    /** @return the text after its first ": " (a picker value without its label), else the text */
    static String afterColon(String s) {
        int i = s.indexOf(": ");
        return i < 0 ? s : s.substring(i + 2);
    }

    /**
     * The survival builder picker: Any, then each of the colony's builder huts (its builder's name, else the hut's).
     *
     * @param shared a road / wall Build (many orders): Any reads "Any (shared)", as free builders split them
     * @return the y below it
     */
    int builderPicker(GuiGraphics g, int x, int y, int w, int mx, int my, boolean shared) {
        return builderPicker(g, x, y, w, mx, my, shared, null);
    }

    /** @param lead a label to the left (the value then drops its own "Builder: " prefix), or null */
    int builderPicker(GuiGraphics g, int x, int y, int w, int mx, int my, boolean shared, String lead) {
        String n = Planner.builderName();
        String label = n != null ? Component.translatable("mccitybuilder.builder.named", n).getString()
                : Component.translatable(shared ? "mccitybuilder.builder.any_shared" : "mccitybuilder.builder.any").getString();
        java.util.function.IntConsumer step = d -> {
            Planner.cycleBuilder(d);
            click();
        };
        Component tip = Component.translatable(shared ? "mccitybuilder.builder.line_tip" : "mccitybuilder.builder.tip");
        return lead == null ? picker(g, x, y, w, label, mx, my, step, tip) : lead.isEmpty() ? picker(g, x, y, w, afterColon(label), mx, my, step, tip) : labeledPicker(g, x, y, w, lead, afterColon(label), mx, my, step, tip);
    }

    // ---- queue ----

    void queue(GuiGraphics g, IColonyView colony, int mx, int my) {
        List<IWorkOrderView> orders = new ArrayList<>(colony.getWorkOrders());
        List<QueueOrder.Entry> entries = new ArrayList<>();
        for (IWorkOrderView o : orders) entries.add(new QueueOrder.Entry(o.getID(), o.getPriority()));
        List<IWorkOrderView> sorted = new ArrayList<>();
        for (QueueOrder.Entry e : QueueOrder.sorted(entries)) sorted.add(colony.getWorkOrder(e.id()));
        sorted.removeIf(java.util.Objects::isNull);
        shownOrders = sorted;
        int x = width - 4 - QUEUE_W, y = 4, maxRows = Math.max(1, (height / 2 - 30) / ROW_H);
        queueScroll = Math.max(0, Math.min(queueScroll, Math.max(0, sorted.size() - maxRows)));
        int rows = Math.min(maxRows, Math.max(1, sorted.size()));
        int h = PAD + 12 + rows * ROW_H + PAD;
        queueBottom = y + h;
        panels.add(new int[]{x, y, QUEUE_W, h});
        VanillaUi.panel(g, x, y, QUEUE_W, h);
        g.drawString(font, fit(Component.translatable("mccitybuilder.queue", sorted.size()).getString(), x + PAD + 1, y + PAD - 1, QUEUE_W - 2 * PAD - 2), x + PAD + 1, y + PAD, VanillaUi.LABEL, false);
        queueTop = y + PAD + 12;
        if (sorted.isEmpty()) {
            g.drawString(font, fit(Component.translatable("mccitybuilder.queue_empty").getString(), x + PAD + 1, queueTop + 5, QUEUE_W - 2 * PAD - 2), x + PAD + 1, queueTop + 6, 0xFF606060, false);
            return;
        }
        List<IBuildingView> builders = builders(colony);
        for (int r = 0; r < rows && queueScroll + r < sorted.size(); r++) {
            int idx = queueScroll + r;
            IWorkOrderView o = sorted.get(idx);
            int ry = queueTop + r * ROW_H, rx = x + PAD, rw = QUEUE_W - 2 * PAD;
            VanillaUi.slot(g, rx, ry, rw, ROW_H - 2);
            if (dragFrom >= 0 && idx == dragOver) g.fill(rx + 1, ry + 1, rx + rw - 1, ry + 2, 0xFFFFFFFF);
            if (idx == dragFrom) g.fill(rx + 1, ry + 1, rx + rw - 1, ry + ROW_H - 3, 0x40FFFFFF);
            // Clickable: opens the assigned builder's hut.
            else if (dragFrom < 0 && o.isClaimed() && mx >= rx && mx < rx + rw - 42 && my >= ry && my < ry + ROW_H - 2) g.fill(rx + 1, ry + 1, rx + rw - 1, ry + ROW_H - 3, 0x20FFFFFF);
            String kind = o instanceof com.minecolonies.core.colony.workorders.view.WorkOrderDecorationView ? "decoration"
                    : o.getWorkOrderType().name().toLowerCase();
            icon(g, kind, rx + 3, ry + 3, 0xFFFFFFFF);
            String type = Component.translatable("mccitybuilder.wo." + kind).getString();
            String title = type + ": " + o.getDisplayName().getString();
            g.drawString(font, font.plainSubstrByWidth(title, rw - 58), rx + 15, ry + 3, 0xFFFFFFFF, true);
            String builder = builderName(colony, o);
            String detail = Component.translatable("mccitybuilder.wo.levels", o.getCurrentLevel(), o.getTargetLevel()).getString() + "  " + builder;
            g.drawString(font, font.plainSubstrByWidth(detail, rw - 46), rx + 3, ry + 12, 0xFFE0E0E0, false);
            // Progress: the builder's "used" share of this order's materials, at least the stage estimate (clearing uses none).
            double frac = o.isClaimed() && o.getStage() != null ? QueueOrder.stageFraction(o.getStage().name()) : -1;
            IBuildingView claimer = o.isClaimed() ? colony.getClientBuildingManager().getBuilding(o.getClaimedBy()) : null;
            var res = claimer == null ? null : claimer.getModuleViewByType(com.minecolonies.core.colony.buildings.moduleviews.BuildingResourcesModuleView.class);
            if (res != null && res.getWorkOrderId() == o.getID()) frac = Math.max(frac, Math.min(1, res.getProgress() / 100.0));
            if (frac >= 0) {
                g.fill(rx + 1, ry + ROW_H - 4, rx + rw - 1, ry + ROW_H - 3, 0xFF373737);
                g.fill(rx + 1, ry + ROW_H - 4, rx + 1 + (int) ((rw - 2) * frac), ry + ROW_H - 3, 0xFF55FF55);
            }
            // Assign builder (cycles through the colony's builders) and cancel.
            int bx = rx + rw - 40;
            boolean overB = mx >= bx && mx < bx + 18 && my >= ry + 2 && my < ry + 20, overX = mx >= bx + 20 && mx < bx + 38 && my >= ry + 2 && my < ry + 20;
            VanillaUi.button(g, bx, ry + 2, 18, 18, false, builders.isEmpty(), overB);
            VanillaUi.button(g, bx + 20, ry + 2, 18, 18, false, false, overX);
            g.drawString(font, "B", bx + 6, ry + 7, builders.isEmpty() ? VanillaUi.INK_DISABLED : VanillaUi.INK, false);
            g.drawString(font, "x", bx + 26, ry + 6, VanillaUi.INK, false);
            hits.add(new Hit(bx, ry + 2, 18, 18, () -> {
                click();
                assignNext(colony, o, builders);
            }, Component.translatable("mccitybuilder.assign")));
            hits.add(new Hit(bx + 20, ry + 2, 18, 18, () -> {
                click();
                cancel(colony, o);
            }, Component.translatable("mccitybuilder.cancel_order")));
        }
    }

    /** A {@link QueueIcons} 9x9 pixel icon, 1 texel = 1 GUI pixel. */
    static void icon(GuiGraphics g, String name, int x, int y, int color) {
        for (int r = 0; r < QueueIcons.SIZE; r++)
            for (int c = 0; c < QueueIcons.SIZE; c++) if (QueueIcons.ink(name, c, r)) g.fill(x + c, y + r, x + c + 1, y + r + 1, color);
    }

    static List<IBuildingView> builders(IColonyView colony) {
        List<IBuildingView> out = new ArrayList<>();
        for (IBuildingView b : colony.getClientBuildingManager().getBuildings().values())
            if (b instanceof BuildingBuilder.View) out.add(b);
        out.sort(Comparator.comparing(b -> b.getID().asLong()));
        return out;
    }

    static String builderName(IColonyView colony, IWorkOrderView o) {
        if (!o.isClaimed()) return Component.translatable("mccitybuilder.unassigned").getString();
        IBuildingView b = colony.getClientBuildingManager().getBuilding(o.getClaimedBy());
        String stage = o.getStage() == null ? "" : " · " + o.getStage().name().toLowerCase();
        if (b instanceof AbstractBuildingBuilderView bv) {
            String n = bv.getWorkerName();
            return (n == null || n.isEmpty() ? Component.translatable("mccitybuilder.builder").getString() : n) + stage;
        }
        return Component.translatable("mccitybuilder.builder").getString() + stage;
    }

    static IBuildingView townHall(IColonyView colony) {
        return colony.getClientBuildingManager().getTownHall();
    }

    void assignNext(IColonyView colony, IWorkOrderView o, List<IBuildingView> builders) {
        if (builders.isEmpty()) return;
        int i = -1;
        for (int k = 0; k < builders.size(); k++) if (o.isClaimed() && builders.get(k).getID().equals(o.getClaimedBy())) i = k;
        IBuildingView next = builders.get((i + 1) % builders.size());
        new BuilderSelectWorkOrderMessage(next, o.getID()).sendToServer();
        toast(Component.translatable("mccitybuilder.assigned", next.getID().toShortString()));
    }

    void cancel(IColonyView colony, IWorkOrderView o) {
        IBuildingView th = townHall(colony);
        if (th == null) return;
        new WorkOrderChangeMessage(th, o.getID(), true, 0).sendToServer();
    }

    /** Sends the priorities that put the dragged work order at its new place. */
    void reorder(IColonyView colony, int from, int to) {
        IBuildingView th = townHall(colony);
        if (th == null || from == to) return;
        List<QueueOrder.Entry> displayed = new ArrayList<>();
        for (IWorkOrderView o : shownOrders) displayed.add(new QueueOrder.Entry(o.getID(), o.getPriority()));
        for (Map.Entry<Integer, Integer> c : QueueOrder.move(displayed, from, to).entrySet())
            new WorkOrderChangeMessage(th, c.getKey(), false, c.getValue()).sendToServer();
    }

    int queueRowAt(double mx, double my) {
        int x = width - 4 - QUEUE_W + PAD;
        if (mx < x || mx >= x + QUEUE_W - 2 * PAD - 42 || my < queueTop) return -1;
        int idx = queueScroll + (int) ((my - queueTop) / ROW_H);
        return idx < shownOrders.size() ? idx : -1;
    }

    // ---- selection ----

    /** @return true when the placing panel offers a level: a hut (survival: not while moving, which is creative anyway) */
    static boolean levelPicker() {
        return Planner.placing != null && (Planner.creative() || Planner.moving == null);
    }

    // The placing panel's optional rows: one condition each for its height and its drawing.
    static boolean designPicker() {
        if (Planner.placing == null || Planner.moving != null) return false;
        List<Blueprints.Hut> alts = Blueprints.alts(pack(), Planner.placing);
        return alts != null && alts.size() > 1;
    }

    static boolean builderPickerShown() {
        return Planner.placing != null && Planner.moving == null && !Planner.instant();
    }

    // Creative build mode: not while moving (always instant).
    static boolean modePickerShown() {
        return Planner.creative() && Planner.moving == null && Planner.movingDeco == null;
    }

    /** @return the selected building's or decoration's panel height (a creative building's adds the build mode row) */
    static int selectionH() {
        return Planner.selectedDeco == null && Planner.selected != null && Planner.creative() ? 78 : 58;
    }

    void selection(GuiGraphics g, int mx, int my) {
        if (Planner.selectedDeco != null) {
            decoSelection(g, mx, my, Planner.selectedDeco);
            return;
        }
        IBuildingView b = Planner.selected;
        if (b == null) return;
        // Bottom, right of the palette (which can run tall).
        // Creative with the server part adds an instant Clean (placeholders) button; it pastes over pending work orders too.
        boolean instant = Planner.creative() && Planner.serverInstant(), open = !Planner.remoteOpenOff();
        int n = instant ? 6 : open ? 4 : 3, w = instant ? PALETTE_W + 136 : PALETTE_W + 44, h = selectionH(), x = 4 + PALETTE_W + 4, y = height - h - 4;
        panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        // Creative: the build mode for Build / Upgrade / Repair, under the buttons.
        if (Planner.creative()) buildModePicker(g, x + PAD, y + PAD + 46, w - 2 * PAD, mx, my);
        g.drawString(font, font.plainSubstrByWidth(name(b) + "  " + levelText(b), w - 2 * PAD), x + PAD + 1, y + PAD, VanillaUi.LABEL, false);
        String info = Component.translatable("mccitybuilder.workers", b.getAllAssignedCitizens().size()).getString()
                + (b.hasWorkOrder() ? "  " + Component.translatable("mccitybuilder.has_work_order").getString() : "");
        // Survival build-up target: shown with an x that cancels it (the current order stays).
        int upTo = BuildUp.target(b.getPosition());
        if (upTo > 0) {
            String t = Component.translatable("mccitybuilder.build_up", upTo).getString();
            int tx = x + w - PAD - font.width(t) - 10, ty = y + PAD + 11;
            info = font.plainSubstrByWidth(info, tx - x - PAD - 4);
            g.drawString(font, t, tx, ty, 0xFF2050A0, false);
            boolean over = mx >= x + w - PAD - 8 && mx < x + w - PAD && my >= ty - 1 && my < ty + 9;
            g.drawString(font, "x", x + w - PAD - 6, ty, over ? 0xFFFF4040 : 0xFFA02020, false);
            hits.add(new Hit(x + w - PAD - 8, ty - 1, 8, 10, () -> {
                click();
                BuildUp.cancel(b.getPosition());
            }, Component.translatable("mccitybuilder.build_up.cancel")));
        }
        g.drawString(font, font.plainSubstrByWidth(info, w - 2 * PAD), x + PAD + 1, y + PAD + 11, 0xFF555555, false);
        // An unbuilt hut (placed by hand, or its order cancelled): the same action reads Build.
        // Survival, unbuilt: Pick up (the hut back to the inventory) stands in for Remove.
        boolean pickUp = pickUpCase(b);
        String[] keys = {b.getBuildingLevel() == 0 ? "build" : "upgrade", "repair", "open", "clean", "move", pickUp ? "pickup" : "remove"};
        // Open uses the client-side building view, so it works however buried or far the hut block is.
        Runnable[] run = {() -> upgrade(b), () -> repair(b), () -> b.openGui(false), () -> {
            if (Planner.creativeClean(b)) toast(Component.translatable("mccitybuilder.clean_sent"));
        }, () -> {
            if (Planner.startMove(b)) toast(Component.translatable("mccitybuilder.move_started"));
        }, () -> remove(b)};
        // Why a button is off, or null when it is on.
        // Builder modes: a second BUILD request would cancel the order (MineColonies toggles it).
        boolean pending = b.hasWorkOrder() && !(instant && Planner.instant());
        boolean townHall = b instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingTownHall.View, family = b.getParent() != null && !b.getParent().equals(BlockPos.ZERO);
        String[] why = {b.isBuildingMaxLevel() ? "mccitybuilder.upgrade.max" : pending ? "mccitybuilder.upgrade.pending" : null,
                b.getBuildingLevel() == 0 ? "mccitybuilder.repair.unbuilt" : pending ? "mccitybuilder.upgrade.pending" : null, null,
                b.getBuildingLevel() == 0 ? "mccitybuilder.repair.unbuilt" : null,
                b.getBuildingLevel() == 0 ? "mccitybuilder.repair.unbuilt" : townHall ? "mccitybuilder.move.townhall" : family ? "mccitybuilder.move.family" : null,
                pickUp ? pickUpOff(b) : removeOff(b)};
        // Survival: no Clean / Move (instant only), and no Open without remote windows (the row closes up).
        int[] keep = instant ? new int[]{0, 1, 2, 3, 4, 5} : open ? new int[]{0, 1, 2, 5} : new int[]{0, 1, 5};
        String[] k2 = new String[keep.length], w2 = new String[keep.length];
        Runnable[] r2 = new Runnable[keep.length];
        for (int i = 0; i < keep.length; i++) {
            k2[i] = keys[keep[i]];
            r2[i] = run[keep[i]];
            w2[i] = why[keep[i]];
        }
        keys = k2;
        run = r2;
        why = w2;
        buttonRow(g, x, y, w, n, keys, run, why, mx, my);
    }

    /** A placed decoration: Move, Repair and Delete in creative (the server part); Repair (MineColonies' order) and Remove (a builder order) in survival. */
    void decoSelection(GuiGraphics g, int mx, int my, Planner.Deco d) {
        boolean creative = Planner.creative(), server = Planner.serverInstant();
        int w = PALETTE_W, h = 58, x = 4 + PALETTE_W + 4, y = height - h - 4;
        panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        g.drawString(font, font.plainSubstrByWidth(d.name(), w - 2 * PAD), x + PAD + 1, y + PAD, VanillaUi.LABEL, false);
        g.drawString(font, font.plainSubstrByWidth(Component.translatable("mccitybuilder.deco.info", d.pack()).getString(), w - 2 * PAD), x + PAD + 1, y + PAD + 11, 0xFF555555, false);
        String off = server ? null : "mccitybuilder.deco.no_server";
        // Survival Repair is MineColonies' own decoration order: it needs the decoration's controller, and an order already
        // there would be cancelled by the same request.
        boolean controller = minecraft.level != null && minecraft.level.getBlockState(d.pos()).getBlock() instanceof com.minecolonies.core.blocks.BlockDecorationController;
        boolean ordered = Planner.colony() != null && Planner.colony().getWorkOrders().stream().anyMatch(o -> d.pos().equals(o.getLocation()));
        String repairOff = creative ? off : !controller ? "mccitybuilder.deco_repair.no_controller" : ordered ? "mccitybuilder.deco_repair.ordered" : null;
        String[] keys = creative ? new String[]{"deco_move", "deco_repair", "deco_delete"} : new String[]{"deco_repair", "deco_remove"};
        Runnable repair = () -> {
            if (creative ? Planner.sendDeco(com.volcanicmg.mccitybuilder.server.InstantBuild.DECO_REPAIR, d) : Planner.requestDecoRepair(d))
                toast(Component.translatable(creative ? "mccitybuilder.deco_repair_sent" : "mccitybuilder.requested"));
        };
        Runnable[] run = creative ? new Runnable[]{() -> {
            if (Planner.startMoveDeco(d)) toast(Component.translatable("mccitybuilder.deco_move_started"));
            else toast(Component.translatable("mccitybuilder.invalid.loading"));
        }, repair, () -> {
            if (Planner.sendDeco(com.volcanicmg.mccitybuilder.server.InstantBuild.DECO_DELETE, d)) toast(Component.translatable("mccitybuilder.deco_delete_sent"));
            Planner.select(null);
        }} : new Runnable[]{repair, () -> {
            if (Planner.sendDeco(com.volcanicmg.mccitybuilder.server.InstantBuild.DECO_REMOVE_ORDER, d)) toast(Component.translatable("mccitybuilder.deco_remove_sent"));
            Planner.select(null);
        }};
        // Another player's road / wall piece: only taken down (a move or repair of one piece would break its run).
        String pieceOff = off != null ? off : d.piece() ? "mccitybuilder.deco.piece" : null;
        buttonRow(g, x, y, w, keys.length, keys, run, creative ? new String[]{pieceOff, d.piece() ? pieceOff : repairOff, off} : new String[]{d.piece() ? pieceOff : repairOff, off}, mx, my);
    }

    /** The selection panel's buttons: label {@code mccitybuilder.<key>}, tip {@code .tip}, or {@code why[i]} when off. */
    void buttonRow(GuiGraphics g, int x, int y, int w, int n, String[] keys, Runnable[] run, String[] why, int mx, int my) {
        int bw = (w - 2 * PAD - 2 * (n - 1)) / n;
        for (int i = 0; i < n; i++) {
            int bx = x + PAD + i * (bw + 2), by = y + PAD + 24;
            boolean off = why[i] != null, over = mx >= bx && mx < bx + bw && my >= by && my < by + 20;
            VanillaUi.button(g, bx, by, bw, 20, false, off, over);
            // Remove waiting for its second click: red "Sure?" and the time left draining along the bottom, like Clear.
            float arm = !off && keys[i].equals("remove") ? removeArm() : 0;
            VanillaUi.buttonLabel(g, font, Component.translatable(arm > 0 ? "mccitybuilder.line.clear_sure" : "mccitybuilder." + keys[i]).getString(), bx, by, bw, 20,
                    off ? VanillaUi.INK_DISABLED : arm > 0 ? 0xFFFF5555 : VanillaUi.INK);
            if (arm > 0) g.fill(bx + 2, by + 16, bx + 2 + Math.round((bw - 4) * arm), by + 18, 0xFFFF5555);
            int fi = i;
            hits.add(new Hit(bx, by, bw, 20, () -> {
                if (off) return;
                click();
                run[fi].run();
            }, Component.translatable(off ? why[i] : "mccitybuilder." + keys[i] + ".tip")));
        }
    }

    /**
     * Upgrade: creative pastes at once (any level with CityBuilder on the server, else only level 0 → 1); survival
     * opens the hut's own build window (MineColonies' WindowBuildBuilding: needed materials, the builder to assign,
     * its own request on confirm), which isn't an inventory, so it opens from here whatever the server allows.
     * Creative builder modes: the survival window, the order it makes funded in Builders (free).
     */
    void upgrade(IBuildingView b) {
        if (!Planner.instant() && Planner.colony() != null) {
            Planner.fundWindow(b.getPosition());
            new com.minecolonies.core.client.gui.WindowBuildBuilding(Planner.colony(), b).open();
            return;
        }
        boolean pasted = Planner.instant() && Planner.creativeUpgrade(b);
        if (!pasted) Planner.requestBuild(b, BuildRequestMessage.Mode.BUILD);
        toast(Component.translatable(pasted ? "mccitybuilder.upgraded_creative" : "mccitybuilder.requested"));
    }

    // Remove's confirm: armed until this time, for this building.
    static long removeArmed;
    static BlockPos removeArmedFor;

    /** @return how much of Remove's confirm window is left (1 just armed, 0 not armed) */
    static float removeArm() {
        long left = removeArmed - System.currentTimeMillis();
        return left <= 0 || Planner.selected == null || !Planner.selected.getPosition().equals(removeArmedFor) ? 0 : left / 3000f;
    }

    /** @return why Remove is off for this building (a lang key), or null */
    static String removeOff(IBuildingView b) {
        if (b instanceof com.minecolonies.core.colony.buildings.workerbuildings.BuildingTownHall.View) return "mccitybuilder.remove.townhall";
        boolean parent = Planner.colony() != null && Planner.colony().getClientBuildingManager().getBuildings().values().stream().anyMatch(o -> b.getID().equals(o.getParent()));
        if (b.getParent() != null && !b.getParent().equals(BlockPos.ZERO) || parent) return "mccitybuilder.remove.family";
        if (Planner.creative()) return Planner.serverInstant() ? null : "mccitybuilder.remove.no_server";
        return b.hasWorkOrder() ? "mccitybuilder.remove.ordered" : null;
    }

    /**
     * Remove (button or Delete): the first press arms it for 3 s, the second removes. Creative: City Builder's
     * instant remove (contents to the player, site cleared); survival: MineColonies' own deconstruct order for a builder.
     */
    void remove(IBuildingView b) {
        if (pickUpCase(b)) {
            // No confirm: the hut comes back to the inventory.
            if (pickUpOff(b) == null && Planner.creativeRemove(b)) toast(Component.translatable("mccitybuilder.pickup_sent"));
            Planner.select(null);
            return;
        }
        if (removeOff(b) != null) return;
        if (removeArm() <= 0) {
            removeArmed = System.currentTimeMillis() + 3000;
            removeArmedFor = b.getPosition();
            return;
        }
        removeArmed = 0;
        if (Planner.creative()) {
            if (Planner.creativeRemove(b)) toast(Component.translatable("mccitybuilder.remove_sent"));
        } else {
            Planner.requestBuild(b, BuildRequestMessage.Mode.REMOVE);
            toast(Component.translatable("mccitybuilder.requested"));
        }
        Planner.select(null);
    }

    /** @return true for a survival player's unbuilt (level 0) hut: Remove becomes Pick up */
    static boolean pickUpCase(IBuildingView b) {
        return !Planner.creative() && b.getBuildingLevel() == 0;
    }

    /** @return why Pick up is off, or null; an open order is no reason (picking up cancels it) */
    static String pickUpOff(IBuildingView b) {
        String off = removeOff(b);
        if (off != null && !off.equals("mccitybuilder.remove.ordered")) return off;
        return Planner.serverInstant() ? null : "mccitybuilder.pickup.no_server";
    }

    /** Repair: creative Instant with CityBuilder on the server repairs at once; otherwise a builder work order. */
    void repair(IBuildingView b) {
        boolean pasted = Planner.instant() && Planner.creativeRepair(b);
        if (!pasted) {
            Planner.fund(b.getPosition());
            Planner.requestBuild(b, BuildRequestMessage.Mode.REPAIR);
        }
        toast(Component.translatable(pasted ? "mccitybuilder.repaired_creative" : "mccitybuilder.requested"));
    }

    static String name(IBuildingView b) {
        String custom = b.getCustomName();
        return custom != null && !custom.isEmpty() ? custom : Component.translatable(b.getBuildingDisplayName()).getString();
    }

    static String levelText(IBuildingView b) {
        return Component.translatable("mccitybuilder.level", b.getBuildingLevel(), b.getBuildingMaxLevel()).getString();
    }

    // ---- coach tips ----

    /**
     * The line tool's first-use tips, one at a time ({@link LineHelp#TIPS}): a small panel above the screen centre, or
     * left of the line panel for the edit-mode tip, with Skip and Next (Got it on the last); done or skipped, they
     * don't come back (the help screen's Replay tips does).
     */
    void coachTip(GuiGraphics g, int mx, int my) {
        // The Route tip (once, the first time Route is turned on) waits for the line tips to finish.
        boolean route = tipStep < 0 && routeTip && RouteView.on;
        if (!route && tipStep < 0 || !LineView.active()) {
            if (!LineView.active()) linePanelBox = null;
            return;
        }
        String[] tip = route ? new String[]{"route", "panel"} : LineHelp.TIPS.get(tipStep);
        int tp = LineHelp.TIP_PAD, w = LineHelp.TIP_W;
        List<String> lines = LineHelp.wrap(Component.translatable("mccitybuilder.tip." + tip[0]).getString(), w - 2 * tp, font::width);
        int h = tp + 11 + lines.size() * 10 + 4 + 16 + tp;
        // Under the top bar, out of the drawing's way.
        int x = (width - w) / 2, y = 40;
        if (tip[1].equals("panel") && linePanelBox != null && linePanelBox[0] - w - 6 >= 0) {
            x = linePanelBox[0] - w - 6;
            y = Math.min(height - h - 4, linePanelBox[1] + 4);
        }
        // Always fully on screen.
        x = Math.max(4, Math.min(x, width - 4 - w));
        y = Math.max(4, Math.min(y, height - 4 - h));
        panels.add(new int[]{x, y, w, h});
        VanillaUi.panel(g, x, y, w, h);
        g.drawString(font, fit((route ? Component.translatable("mccitybuilder.tip.route_title") : Component.translatable("mccitybuilder.tip.step", tipStep + 1, LineHelp.TIPS.size())).getString(),
                x + tp, y + tp - 1, w - 2 * tp), x + tp, y + tp, 0xFF206080, false);
        for (int i = 0; i < lines.size(); i++) g.drawString(font, lines.get(i), x + tp, y + tp + 11 + i * 10, VanillaUi.LABEL, false);
        boolean last = route || tipStep == LineHelp.TIPS.size() - 1;
        String[] keys = last ? new String[]{"done"} : new String[]{"skip", "next"};
        int bw = 50, by = y + h - tp - 16;
        for (int i = 0; i < keys.length; i++) {
            int bx = x + w - tp - (keys.length - i) * (bw + 2) + 2;
            boolean over = mx >= bx && mx < bx + bw && my >= by && my < by + 16;
            VanillaUi.button(g, bx, by, bw, 16, false, false, over);
            VanillaUi.buttonLabel(g, font, Component.translatable("mccitybuilder.tip." + keys[i]).getString(), bx, by, bw, 16, VanillaUi.INK);
            boolean next = keys[i].equals("next");
            // Before every other hit: the tip lies on top.
            hits.add(0, new Hit(bx, by, bw, 16, () -> {
                if (next) tipStep++;
                else if (route) {
                    routeTip = false;
                    Config.ROUTE_TIP_SEEN.set(true);
                    Config.ROUTE_TIP_SEEN.save();
                } else {
                    tipStep = -1;
                    Config.LINE_TIPS_SEEN.set(true);
                    Config.LINE_TIPS_SEEN.save();
                }
            }, null));
        }
        // After its buttons: the tip's body takes clicks and tooltips too.
        hits.add(keys.length, new Hit(x, y, w, h, BLOCK, null));
    }

    // ---- controls guide ----

    /** @return the width the controls guide takes at the right edge (just its "?" button while closed) */
    int guideRoom() {
        return guideFits() ? Hints.WIDTH : 20;
    }

    /** @return true when the guide is on and there is room for it beside the palette and the line panel (else just "?") */
    boolean guideFits() {
        return Config.SHOW_HINTS.get() && width >= 4 + PALETTE_W + 4 + 220 + 4 + Hints.WIDTH + 4;
    }

    void guide(GuiGraphics g, int mx, int my) {
        int w = Hints.WIDTH, x = width - 4 - w;
        boolean open = guideFits();
        String state = guideState();
        com.volcanicmg.mccitybuilder.planner.Plan.Line sl = PlanView.selectedLine();
        Hints.Ctx ctx = new Hints.Ctx(sl != null ? sl.isWall() : LineView.wall(), LineView.active() && !LineActions.fillTargets().isEmpty());
        // The camera keys only while nothing else is going on; the guide must stay below the queue panel.
        List<String> ids = state.equals("browse") ? List.of(state, "view") : List.of(state);
        boolean all = Config.ALL_HINTS.get();
        Hints.Laid laid = open ? Hints.layout(ids, all, ctx, PlannerScreen::hintText, font::width) : null;
        int room = height - 8 - queueBottom;
        // Too tall: the main controls only, then without the camera, then just the "?" button.
        if (open && all && Hints.PAD + 20 + laid.height() + Hints.PAD > room) laid = Hints.layout(ids, false, ctx, PlannerScreen::hintText, font::width);
        if (open && Hints.PAD + 20 + laid.height() + Hints.PAD > room) laid = Hints.layout(List.of(state), false, ctx, PlannerScreen::hintText, font::width);
        if (open && Hints.PAD + 20 + laid.height() + Hints.PAD > room) open = false;
        int h = open ? Hints.PAD + 20 + laid.height() + Hints.PAD : 20;
        int y = height - 4 - h;
        int bx = open ? x + w - 4 - 18 : width - 4 - 20, by = open ? y + 4 : y, bs = open ? 18 : 20;
        if (open) {
            panels.add(new int[]{x, y, w, h});
            VanillaUi.panel(g, x, y, w, h);
            g.drawString(font, Component.translatable("mccitybuilder.hint.title"), x + Hints.PAD + 1, y + Hints.PAD + 2, VanillaUi.LABEL, false);
            // All / Less, left of the "?" button.
            String al = Component.translatable(all ? "mccitybuilder.hint.less" : "mccitybuilder.hint.all").getString();
            int aw = font.width(al) + 10, ax = x + w - 4 - 18 - 2 - aw, ay = y + 4;
            boolean overA = mx >= ax && mx < ax + aw && my >= ay && my < ay + 18;
            VanillaUi.button(g, ax, ay, aw, 18, false, false, overA);
            g.drawString(font, al, ax + 5, ay + 5, VanillaUi.INK, false);
            hits.add(new Hit(ax, ay, aw, 18, () -> {
                Config.ALL_HINTS.set(!Config.ALL_HINTS.get());
                Config.ALL_HINTS.save();
            }, Component.translatable("mccitybuilder.hint.all.tip")));
            // The road / wall help, left of All while a line tool is on.
            if (LineView.active()) {
                String hl = Component.translatable("mccitybuilder.hint.help").getString();
                int hw = font.width(hl) + 10, hx = ax - 2 - hw;
                boolean overH = mx >= hx && mx < hx + hw && my >= ay && my < ay + 18;
                VanillaUi.button(g, hx, ay, hw, 18, false, false, overH);
                g.drawString(font, hl, hx + 5, ay + 5, VanillaUi.INK, false);
                hits.add(new Hit(hx, ay, hw, 18, () -> minecraft.setScreen(new PonderScreen()), Component.translatable("mccitybuilder.help.button")));
            }
            int cx = x + Hints.PAD, cy = y + Hints.PAD + 20;
            for (Hints.Item it : laid.items()) {
                if (it.cap()) keyCap(g, cx + it.x(), cy + it.y(), it.w(), it.text());
                else if (it.title()) {
                    g.drawString(font, it.text(), cx + it.x() + 1, cy + it.y(), VanillaUi.LABEL, false);
                    g.fill(cx, cy + it.y() + 9, cx + it.w(), cy + it.y() + 10, VanillaUi.SLOT);
                } else g.drawString(font, it.text(), cx + it.x(), cy + it.y(), 0xFF555555, false);
            }
        } else panels.add(new int[]{bx, by, bs, bs});
        boolean over = mx >= bx && mx < bx + bs && my >= by && my < by + bs;
        VanillaUi.button(g, bx, by, bs, bs, false, false, over);
        g.drawString(font, "?", bx + (bs - font.width("?")) / 2 + 1, by + (bs - 8) / 2, VanillaUi.INK, false);
        hits.add(new Hit(bx, by, bs, bs, () -> {
            Config.SHOW_HINTS.set(!Config.SHOW_HINTS.get());
            Config.SHOW_HINTS.save();
        }, Component.translatable("mccitybuilder.hint.toggle")));
    }

    /**
     * A selected plan entry's keys: move (camera-relative), raise / lower, rotate, mirror, level, delete.
     *
     * @return false for a key it doesn't take
     */
    static boolean entryKeys(int key) {
        int far = hasShiftDown() ? 5 : 1;
        float yaw = Planner.drone == null ? 0 : Planner.drone.yaw;
        com.volcanicmg.mccitybuilder.planner.PlacementState.Dir dir = switch (key) {
            case GLFW.GLFW_KEY_UP -> com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.FORWARD;
            case GLFW.GLFW_KEY_DOWN -> com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.BACK;
            case GLFW.GLFW_KEY_LEFT -> com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.LEFT;
            case GLFW.GLFW_KEY_RIGHT -> com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.RIGHT;
            default -> null;
        };
        if (dir != null) {
            int[] d = com.volcanicmg.mccitybuilder.planner.PlacementState.step(yaw, dir, far);
            PlanView.move(d[0], 0, d[1]);
        }
        switch (key) {
            case GLFW.GLFW_KEY_PAGE_UP -> PlanView.move(0, 1, 0);
            case GLFW.GLFW_KEY_PAGE_DOWN -> PlanView.move(0, -1, 0);
            case GLFW.GLFW_KEY_R -> PlanView.rotate(false);
            case GLFW.GLFW_KEY_M -> PlanView.rotate(true);
            case GLFW.GLFW_KEY_LEFT_BRACKET, GLFW.GLFW_KEY_RIGHT_BRACKET -> {
                // Huts only: with a single selected, the line tool's level keys.
                if (PlanView.singleSelected()) return false;
                PlanView.level(key == GLFW.GLFW_KEY_LEFT_BRACKET ? -1 : 1);
            }
            case GLFW.GLFW_KEY_DELETE -> PlanView.delete();
            case GLFW.GLFW_KEY_BACKSPACE -> {
                // A single's Backspace is the line tool's Undo; a hut's or decoration's removes it.
                if (PlanView.singleSelected()) return false;
                PlanView.delete();
            }
            default -> {
                return dir != null;
            }
        }
        return true;
    }

    /** @return the controls guide's state ({@link Hints#SECTIONS}): what the player is doing right now */
    static String guideState() {
        if (Planner.adjusting()) return "adjusting";
        if (Planner.isPlacing()) return Planner.deco != null ? "placing_deco" : "placing";
        if (LineView.active()) {
            if (LineEdit.edit) {
                if (LineEdit.selectedJoint != null) return "line_edit_joint";
                if (PlanView.singleSelected()) return "line_edit_single";
                com.volcanicmg.mccitybuilder.planner.Plan.Line sl = PlanView.selectedLine();
                if (sl != null) return PlanView.locked(sl) ? "line_edit_built" : "line_edit_segment";
                return "line_edit";
            }
            if (LineView.start != null) return "connect".equals(LineSnapView.snap) ? "line_connect" : "line_draw";
            return "line_idle";
        }
        if (PlanView.hasSelection()) return PlanView.entries.get(PlanView.selected).isHut() ? "planned" : "planned_deco";
        if (Planner.selected != null) return "selected";
        if (Planner.selectedDeco != null) return "selected_deco";
        return "browse";
    }

    static String hintText(String key) {
        return key.equals("@toggle") ? PlannerClient.TOGGLE.getTranslatedKeyMessage().getString() : Component.translatable(key).getString();
    }

    void keyCap(GuiGraphics g, int x, int y, int w, String label) {
        g.fill(x, y, x + w, y + Hints.CAP_H, VanillaUi.SLOT_DARK);
        g.fill(x + 1, y + 1, x + w - 1, y + Hints.CAP_H - 1, VanillaUi.PANEL);
        g.fill(x + 1, y + 1, x + w - 2, y + 2, VanillaUi.HIGHLIGHT);
        g.fill(x + 1, y + 1, x + 2, y + Hints.CAP_H - 2, VanillaUi.HIGHLIGHT);
        g.fill(x + 2, y + Hints.CAP_H - 2, x + w - 1, y + Hints.CAP_H - 1, VanillaUi.SLOT);
        g.fill(x + w - 2, y + 2, x + w - 1, y + Hints.CAP_H - 1, VanillaUi.SLOT);
        g.drawString(font, label, x + 3, y + 2, VanillaUi.LABEL, false);
    }

    void status(GuiGraphics g) {
        if (toast == null || System.currentTimeMillis() > toastUntil) return;
        var rows = font.split(toast, Math.min(400, width - 40));
        int w = 0;
        for (var r : rows) w = Math.max(w, font.width(r));
        g.fill(width / 2 - w / 2 - 4, 6, width / 2 + w / 2 + 4, 10 + rows.size() * 10, 0xE0202020);
        for (int i = 0; i < rows.size(); i++) g.drawString(font, rows.get(i), width / 2 - w / 2, 9 + i * 10, 0xFFFFFFFF, false);
    }

    void toast(Component c) {
        toast = c;
        toastUntil = System.currentTimeMillis() + Math.min(8000, 2500 + 30L * c.getString().length());
    }

    static void outline(GuiGraphics g, int x, int y, int w, int h, int c) {
        g.fill(x, y, x + w, y + 1, c);
        g.fill(x, y + h - 1, x + w, y + h, c);
        g.fill(x, y, x + 1, y + h, c);
        g.fill(x + w - 1, y, x + w, y + h, c);
    }

    // ---- input ----

    boolean clickedImpl(double mx, double my, int button) {
        searchFocused = false;
        // A click outside the part picker closes it (a Pieces row's own click toggles or switches it).
        if (roleOpen != null && (rolePicker.roleBox == null || mx < rolePicker.roleBox[0] || mx >= rolePicker.roleBox[0] + rolePicker.roleBox[2] || my < rolePicker.roleBox[1] || my >= rolePicker.roleBox[1] + rolePicker.roleBox[3])) {
            boolean onRow = false;
            for (Hit h : hits) onRow |= h.in(mx, my) && h.tip() == ROLE_PICK_TIP;
            if (!onRow) roleOpen = null;
        }
        // Right-click on a decoration (or folder) in the palette: set its folder up as a road / wall set.
        if (button == 1 && !blockedAt(mx, my))
            for (Hit h : setupHits)
                if (h.in(mx, my)) {
                    click();
                    h.action().run();
                    return true;
                }
        Hit top = null;
        if (button == 0)
            for (Hit h : hits)
                if (h.in(mx, my)) {
                    if (h.action() == BLOCK) {
                        top = h;
                        break;
                    }
                    h.action().run();
                    return true;
                }
        // Dragging in the piece preview turns it (unless a panel drawn above it covers that spot).
        if (button == 0 && piecesPanel.cardBox != null && mx >= piecesPanel.cardBox[0] && mx < piecesPanel.cardBox[0] + piecesPanel.cardBox[2] && my >= piecesPanel.cardBox[1] && my < piecesPanel.cardBox[1] + piecesPanel.cardBox[3]
                && (top == null || top == linePanel.bigBlock || top == linePanel.lineBlock && !piecesPanel.bigPreview)) {
            piecesPanel.cardDrag = PieceView.dragging = true;
            return true;
        }
        // A blocking panel (the line, Pieces or large preview panel) takes the click: nothing under it gets it.
        if (top != null) return true;
        if (button == 0 && queueRowAt(mx, my) >= 0) {
            dragFrom = dragOver = queueRowAt(mx, my);
            return true;
        }
        if (overPanel(mx, my)) return true;
        int[] mk = button == 0 ? markerOverlay.markerAt(mx, my) : null;
        if (mk != null && mk[0] < OverlayView.markers.size()) {
            // Builder badge: select its hut. Worker marker: MineColonies' citizen window (client side).
            OverlayView.Marker m = OverlayView.markers.get(mk[0]);
            click();
            if (m.site() != null) Planner.select(m.site().builder());
            else if (m.citizen() != null && !Planner.remoteOpenOff()) new com.minecolonies.core.client.gui.citizen.MainWindowCitizen(m.citizen()).open();
            return true;
        }
        if (button == 1) {
            rightDown = true;
            rightDragged = false;
            rightX = mx;
            rightY = my;
            return true;
        }
        if (button != 0) return false;
        if (Planner.single != null) {
            // Single piece: each click plans one where the ghost is; the piece stays picked.
            if (Planner.placeSingle()) click();
            return true;
        }
        if (Planner.isPlacing()) {
            // Follow: the first click drops the ghost for fine adjustment. Adjust: a press starts dragging it.
            if (Planner.adjusting()) Planner.startGhostDrag(Planner.pick(mx / width, my / height));
            else if (Planner.drop()) click();
            return true;
        }
        BlockHitResult hit = Planner.pick(mx / width, my / height);
        // Road / wall tool: clicks start a chain or drop the live segment.
        if (LineView.active()) {
            if (RouteView.on) {
                if (RouteView.click(hit)) click();
                return true;
            }
            if (hit != null) {
                if (LineEdit.edit) LineEdit.press(hit, hasAltDown());
                else LineView.click(hit);
                click();
            }
            return true;
        }
        // Plan mode: a click on a planned segment or inside a planned footprint selects it first.
        int pl = PlanView.on && hit != null ? PlanView.lineAt(hit.getBlockPos()) : -1;
        PlanView.selectedLine = pl;
        int pe = PlanView.on && hit != null && pl < 0 ? PlanView.entryAt(hit.getBlockPos()) : -1;
        PlanView.selected = pe;
        if (pl >= 0) {
            Planner.select(null);
            return true;
        }
        Object picked = pe >= 0 ? null : Planner.pickUnder(mx / width, my / height, hit);
        if (picked instanceof Planner.Deco d) Planner.selectDeco(d);
        else Planner.select((IBuildingView) picked);
        return true;
    }

    boolean draggedImpl(double mx, double my, double dx, double dy) {
        if (LineSingle.singleHeld()) {
            LineSingle.singleDrag(Planner.pick(mx / width, my / height));
            return true;
        }
        if (LineEdit.dragging()) {
            LineEdit.dragTo(Planner.pick(mx / width, my / height), hasShiftDown());
            return true;
        }
        if (piecesPanel.cardDrag) {
            PieceView.yaw += (float) dx * 1.5f;
            PieceView.pitch = Math.max(-10, Math.min(89, PieceView.pitch + (float) dy * 1.5f));
            return true;
        }
        if (Planner.adjusting()) Planner.ghostDrag(Planner.pick(mx / width, my / height));
        if (rightDown) {
            if (!rightDragged && Math.hypot(mx - rightX, my - rightY) >= DRAG_PX) {
                rightDragged = true;
                Planner.startDragTurn();
            }
            if (rightDragged) Planner.dragTurn((float) dx * 0.5f, (float) dy * 0.3f);
            return true;
        }
        if (dragFrom >= 0) {
            int r = queueRowAt(mx, my);
            if (r >= 0) dragOver = r;
            return true;
        }
        return false;
    }

    boolean releasedImpl(double mx, double my, int button) {
        if (button == 0 && piecesPanel.cardDrag) {
            piecesPanel.cardDrag = PieceView.dragging = false;
            return true;
        }
        if (button == 0 && LineEdit.dragging()) {
            LineEdit.release();
            return true;
        }
        if (button == 0 && LineSingle.singleHeld()) {
            LineSingle.singleRelease();
            return true;
        }
        if (button == 1 && rightDown) {
            rightDown = false;
            if (rightDragged) Planner.endDragTurn();
            else {
                // A plain right-click backs out one step: adjust -> follow -> not placing; ends a road / wall chain; deselect too.
                if (LineView.active()) {
                    if (RouteView.on) {
                        if (!RouteView.back()) RouteView.reset();
                    } else if (LineView.start != null) LineView.finishChain();
                    // On a planned segment: remove it (Undo brings it back); a built one only by Del / Remove; elsewhere: leave the tool.
                    else if (LineActions.hoverBuilt()) {
                        LineView.flash = "mccitybuilder.line.built_right_click";
                        LineView.flashUntil = System.currentTimeMillis() + 2500;
                    } else if (LineView.hoverLine >= 0 && LineActions.removeHovered()) toast(Component.translatable("mccitybuilder.line.removed"));
                    else useTool(LineView.tool);
                    rightDown = false;
                    return true;
                }
                if (Planner.isPlacing()) Planner.back();
                Planner.select(null);
                PlanView.selected = -1;
            }
            return true;
        }
        if (button == 0) Planner.endGhostDrag();
        if (button == 0 && dragFrom >= 0) {
            if (dragOver >= 0 && dragOver != dragFrom && Planner.colony() != null) reorder(Planner.colony(), dragFrom, dragOver);
            // A click without a drag opens the assigned builder's hut.
            else if (dragOver == dragFrom && Planner.colony() != null && dragFrom < shownOrders.size() && shownOrders.get(dragFrom).isClaimed()) {
                IBuildingView b = Planner.colony().getClientBuildingManager().getBuilding(shownOrders.get(dragFrom).getClaimedBy());
                if (b != null && !Planner.remoteOpenOff()) {
                    click();
                    b.openGui(false);
                }
            }
            dragFrom = dragOver = -1;
            return true;
        }
        return false;
    }

    boolean scrolledImpl(double mx, double my, double sy) {
        // The part picker scrolls its rows.
        if (rolePicker.roleBox != null && mx >= rolePicker.roleBox[0] && mx < rolePicker.roleBox[0] + rolePicker.roleBox[2] && my >= rolePicker.roleBox[1] && my < rolePicker.roleBox[1] + rolePicker.roleBox[3]) {
            roleScroll = Math.max(0, roleScroll - (int) Math.signum(sy));
            return true;
        }
        // The Single piece picker scrolls its rows.
        if (singlePicker.singleBox != null && mx >= singlePicker.singleBox[0] && mx < singlePicker.singleBox[0] + singlePicker.singleBox[2] && my >= singlePicker.singleBox[1] && my < singlePicker.singleBox[1] + singlePicker.singleBox[3]) {
            singleScroll = Math.max(0, singleScroll - (int) Math.signum(sy));
            return true;
        }
        // A panel over the preview (the Pieces panel, the joint menu, a tip) takes the wheel.
        Hit blocker = blockerAt(mx, my);
        if (blocker != null && blocker != linePanel.lineBlock && blocker != linePanel.bigBlock && blocker != materialsPanel.matBlock) return true;
        if (materialsPanel.matListBox != null && mx >= materialsPanel.matListBox[0] && mx < materialsPanel.matListBox[0] + materialsPanel.matListBox[2] && my >= materialsPanel.matListBox[1] && my < materialsPanel.matListBox[1] + materialsPanel.matListBox[3]) {
            MaterialsView.scroll = Math.max(0, MaterialsView.scroll - (int) Math.signum(sy));
            return true;
        }
        if (piecesPanel.cardBox != null && mx >= piecesPanel.cardBox[0] && mx < piecesPanel.cardBox[0] + piecesPanel.cardBox[2] && my >= piecesPanel.cardBox[1] && my < piecesPanel.cardBox[1] + piecesPanel.cardBox[3]) {
            PieceView.zoom = (float) Math.max(0.5, Math.min(4, PieceView.zoom * (sy > 0 ? 1.15 : 1 / 1.15)));
            return true;
        }
        if (mx >= width - 4 - QUEUE_W && my < height / 2.0 && overPanel(mx, my)) {
            queueScroll = Math.max(0, queueScroll - (int) Math.signum(sy));
            return true;
        }
        if (decoFolder() != null && mx >= paletteRect[0] && mx < paletteRect[0] + paletteRect[2] && my >= paletteRect[1] && my < paletteRect[1] + paletteRect[3]) {
            decoScroll = Math.max(0, decoScroll - (int) Math.signum(sy));
            return true;
        }
        if (overPanel(mx, my)) return true;
        // Shift+wheel on a hovered planned segment raises / lowers it, Ctrl+wheel just the hovered piece (a hut ghost keeps Shift).
        // Edit: what is under the cursor wins: a planned single (Shift / Ctrl + wheel raise it), else a segment; a
        // selected single takes Shift + wheel with nothing under the cursor.
        if ((hasShiftDown() || hasControlDown()) && LineView.active() && LineEdit.edit && !Planner.isPlacing()
                && (LineSingle.hoverSingle >= 0 || LineView.hoverLine < 0 && hasShiftDown() && PlanView.singleSelected())) {
            LineSingle.singleWheel(LineSingle.hoverSingle >= 0 ? LineSingle.hoverSingle : PlanView.selected, sy);
            return true;
        }
        if ((hasShiftDown() || hasControlDown()) && !Planner.isPlacing() && LineWheel.scrollStep(sy, hasShiftDown())) return true;
        // Shift+scroll raises / lowers the ghost; plain scroll moves the camera.
        if (Planner.isPlacing() && hasShiftDown()) Planner.raise((int) Math.signum(sy));
        else Planner.zoom(sy, mx / width, my / height);
        return true;
    }

    @Override
    public boolean charTyped(char c, int mods) {
        return Planner.guard(() -> {
            if (!searchFocused) return false;
            if (c >= ' ' && search.length() < 32) search += c;
            return true;
        });
    }

    boolean keyImpl(int key, int scancode) {
        if (PlannerClient.TOGGLE.matches(key, scancode)) {
            Planner.exit(null);
            return true;
        }
        if (searchFocused || !search.isEmpty() && key == GLFW.GLFW_KEY_ESCAPE) {
            // The search field first: Esc clears it, Backspace edits; nothing else while it has the keyboard.
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                search = "";
                searchFocused = false;
            } else if (key == GLFW.GLFW_KEY_BACKSPACE && !search.isEmpty()) search = search.substring(0, search.length() - 1);
            else if (key == GLFW.GLFW_KEY_ENTER) searchFocused = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && LineEdit.dragging()) {
            LineEdit.cancelDrag();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE && LineJointMenu.jointMenu) {
            LineJointMenu.closeJointMenu(false);
            return true;
        }
        if (key == GLFW.GLFW_KEY_TAB && LineView.active() && LineEdit.edit) {
            LineEdit.wholeMode = !LineEdit.wholeMode;
            return true;
        }
        if (LineView.active() && RouteView.on) {
            // Route mode: Esc backs out (a search or preview is cancelled; at the start the mode ends), Enter accepts.
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                if (!RouteView.back()) RouteView.reset();
                return true;
            }
            if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
                if (RouteView.accept()) toast(Component.translatable("mccitybuilder.route.accepted"));
                return true;
            }
        }
        // A single held by the mouse (pressed or lifted): only Esc counts (an Undo or edit key now would duplicate or lose it).
        if (LineSingle.singleHeld() && key != GLFW.GLFW_KEY_ESCAPE) return true;
        if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (LineSingle.cancelSingleDrag()) return true;
            if (roleOpen != null) {
                roleOpen = null;
                return true;
            }
            if (Planner.isPlacing()) Planner.back();
            else if (LineView.active() && LineEdit.edit) {
                if (!LineEdit.deselect()) LineEdit.toggleEdit();
            } else if (LineView.active() && LineView.start != null) LineView.finishChain();
            else if (LineView.active()) useTool(LineView.tool);
            else if (PlanView.selectedLine() != null) PlanView.selectedLine = -1;
            else if (PlanView.hasSelection()) PlanView.selected = -1;
            else if (Planner.selected != null || Planner.selectedDeco != null) Planner.select(null);
            else Planner.exit(null);
            return true;
        }
        if (key == GLFW.GLFW_KEY_V) {
            Planner.togglePitch();
            return true;
        }
        if (Planner.isPlacing()) {
            switch (key) {
                case GLFW.GLFW_KEY_R -> Planner.rotatePlacing();
                case GLFW.GLFW_KEY_M -> Planner.mirrorPlacing();
                case GLFW.GLFW_KEY_PAGE_UP -> Planner.raise(1);
                case GLFW.GLFW_KEY_PAGE_DOWN -> Planner.raise(-1);
                case GLFW.GLFW_KEY_G -> Planner.snapToGround();
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                    if (Planner.adjusting()) place();
                }
                case GLFW.GLFW_KEY_UP -> Planner.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.FORWARD, hasShiftDown());
                case GLFW.GLFW_KEY_DOWN -> Planner.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.BACK, hasShiftDown());
                case GLFW.GLFW_KEY_LEFT -> Planner.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.LEFT, hasShiftDown());
                case GLFW.GLFW_KEY_RIGHT -> Planner.nudge(com.volcanicmg.mccitybuilder.planner.PlacementState.Dir.RIGHT, hasShiftDown());
                default -> {
                }
            }
            return true;
        }
        if (key == GLFW.GLFW_KEY_K) {
            togglePlan();
            return true;
        }
        if (key == GLFW.GLFW_KEY_N || key == GLFW.GLFW_KEY_B) {
            useTool(key == GLFW.GLFW_KEY_N ? "road" : "wall");
            return true;
        }
        // Edit: a selected single piece takes the entry keys (move, raise / lower, turn, mirror, delete); the rest go on.
        if (PlanView.singleSelected() && !Planner.isPlacing() && entryKeys(key)) return true;
        if ((LineView.active() || PlanView.selectedLine() != null) && !Planner.isPlacing()) {
            switch (key) {
                case GLFW.GLFW_KEY_BACKSPACE -> LineUndo.undo();
                case GLFW.GLFW_KEY_DELETE -> {
                    if (LineActions.removeHovered()) toast(Component.translatable("mccitybuilder.line.removed"));
                }
                case GLFW.GLFW_KEY_R -> {
                    if (!LineSnapView.flipElbow()) LineOptions.toggleFlip();
                }
                case GLFW.GLFW_KEY_H -> LineOptions.cycleHeight(1);
                case GLFW.GLFW_KEY_PAGE_UP -> LineActions.raise(1);
                case GLFW.GLFW_KEY_PAGE_DOWN -> LineActions.raise(-1);
                case GLFW.GLFW_KEY_LEFT_BRACKET -> {
                    int[] li = LineView.levelInfo();
                    LineOptions.cycleLevel(-1, li[0], li[1] == 1);
                }
                case GLFW.GLFW_KEY_RIGHT_BRACKET -> {
                    int[] li = LineView.levelInfo();
                    LineOptions.cycleLevel(1, li[0], li[1] == 1);
                }
                case GLFW.GLFW_KEY_MINUS -> LineOptions.cycleFamily(-1);
                case GLFW.GLFW_KEY_EQUAL -> LineOptions.cycleFamily(1);
                case GLFW.GLFW_KEY_T, GLFW.GLFW_KEY_C -> LineJointMenu.cycleJoint(1);
                case GLFW.GLFW_KEY_X -> {
                    if (LineView.active()) LineEdit.toggleEdit();
                }
                case GLFW.GLFW_KEY_G -> LineActions.toggleGate();
                case GLFW.GLFW_KEY_F -> LineActions.fillGaps();
                default -> {
                    return false;
                }
            }
            return true;
        }
        if (PlanView.hasSelection()) {
            entryKeys(key);
            return true;
        }
        IBuildingView b = Planner.selected;
        if (b != null) {
            switch (key) {
                case GLFW.GLFW_KEY_DELETE -> {
                    if (removeOff(b) == null) {
                        click();
                        remove(b);
                    }
                }
                case GLFW.GLFW_KEY_U -> {
                    if (!b.isBuildingMaxLevel() && (!b.hasWorkOrder() || Planner.instant() && Planner.serverInstant())) {
                        click();
                        upgrade(b);
                    }
                }
                case GLFW.GLFW_KEY_P -> {
                    if (b.getBuildingLevel() > 0 && (!b.hasWorkOrder() || Planner.instant() && Planner.serverInstant())) {
                        click();
                        repair(b);
                    }
                }
                case GLFW.GLFW_KEY_O -> {
                    if (!Planner.remoteOpenOff()) b.openGui(false);
                }
                default -> {
                }
            }
        }
        return true;
    }
}
