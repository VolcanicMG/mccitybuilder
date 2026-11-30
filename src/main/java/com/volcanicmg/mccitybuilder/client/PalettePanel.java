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
import static com.volcanicmg.mccitybuilder.client.CursorLabels.*;
import static com.volcanicmg.mccitybuilder.client.PlannerScreen.*;
import static com.volcanicmg.mccitybuilder.client.MarkerOverlay.*;
import static com.volcanicmg.mccitybuilder.client.MaterialsPanel.*;
import static com.volcanicmg.mccitybuilder.client.SinglePicker.*;
import static com.volcanicmg.mccitybuilder.client.RolePicker.*;
import static com.volcanicmg.mccitybuilder.client.PiecesPanel.*;
import static com.volcanicmg.mccitybuilder.client.LinePanel.*;
import static com.volcanicmg.mccitybuilder.client.CursorLabels.*;
import static com.volcanicmg.mccitybuilder.client.QueuePanel.*;
import static com.volcanicmg.mccitybuilder.client.SelectionPanel.*;
import static com.volcanicmg.mccitybuilder.client.GuideCoach.*;
import static com.volcanicmg.mccitybuilder.client.PlannerInput.*;

/**
 * The left palette: hut / decoration / Other tabs, the category and search, the hut slots and the decoration preview.
 */
final class PalettePanel {
    private final PlannerScreen ui;

    PalettePanel(PlannerScreen ui) {
        this.ui = ui;
    }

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
        Map<String, Integer> need = PlannerPlacing.placingHut != null ? Blueprints.cost(PlannerPlacing.placingHut) : null;
        // The placing block; a hut adds a level picker row.
        int placingH = !placingInPalette() ? 12 : 62 + (levelPicker() ? 20 : 0) + (designPicker() ? 20 : 0) + (modePickerShown() ? 20 : 0) + (builderPickerShown() ? 20 : 0);
        int fixedH = PAD + 20 + 16 + 4 + 20 + 20 + (recent.isEmpty() ? 0 : 10 + SLOT + 4) + gridH + 6 + placingH + 12 + 10 + PAD;
        // As many material rows as fit on screen (at least 3, at most 12).
        int costRows = Math.max(3, Math.min(COST_ROWS, (ui.height - 8 - fixedH) / 10));
        com.volcanicmg.mccitybuilder.planner.Costs.Summary cost = need == null ? null
                : com.volcanicmg.mccitybuilder.planner.Costs.summarize(need, inventory(), costRows);
        int costH = !placingInPalette() ? 0 : 12 + (cost == null ? 10 : cost.rows().size() * 10 + (cost.more() > 0 ? 10 : 0));
        int x = 4, y = 4, w = PALETTE_W;
        int h = PAD + 20 + 16 + 4 + 20 + 20 + (recent.isEmpty() ? 0 : 10 + SLOT + 4) + gridH + 6 + placingH + costH + PAD;
        ui.panels.add(new int[]{x, y, w, h});
        paletteRect = new int[]{x, y, w, h};
        VanillaUi.panel(g, x, y, w, h);
        int ix = x + PAD, yy = y + PAD, iw = w - 2 * PAD;
        // Tabs: Huts | Decorations | Other (the chosen one drawn as an inset).
        int tw2 = (iw - 4) / 3;
        for (int i = 0; i < 3; i++) {
            int bx = ix + i * (tw2 + 2), tab = i;
            boolean on = (decoTab ? otherTab ? 2 : 1 : 0) == i, over = mx >= bx && mx < bx + tw2 && my >= yy && my < yy + 16;
            VanillaUi.button(g, bx, yy, tw2, 16, on, false, over);
            VanillaUi.buttonLabel(g, ui.font(), Component.translatable(i == 0 ? "mccitybuilder.huts" : i == 1 ? "mccitybuilder.decorations.tab" : "mccitybuilder.other").getString(), bx, yy, tw2, 16,
                    VanillaUi.ink(on, false));
            boolean deco = i >= 1;
            ui.hits.add(new Hit(bx, yy, tw2, 16, () -> {
                if (on) return;
                click();
                boolean wasDeco = decoTab;
                decoTab = deco;
                otherTab = tab == 2;
                // Another decoration-like tab: its own folders.
                if (deco && wasDeco) category = null;
                search = "";
                decoScroll = 0;
                if (deco ? PlannerPlacing.placing != null : PlannerPlacing.deco != null) PlannerPlacing.stopPlacing();
            }, Component.translatable(i == 2 ? "mccitybuilder.other.tip" : deco ? "mccitybuilder.decorations.tip" : "mccitybuilder.huts.tip")));
        }
        yy += 20;
        // Search field (click to type; Esc clears it).
        VanillaUi.textField(g, ix, yy, iw, 16);
        String caret = searchFocused && System.currentTimeMillis() / 400 % 2 == 0 ? "_" : "";
        boolean empty = search.isEmpty();
        g.drawString(ui.font(), empty && !searchFocused ? Component.translatable(decoTab ? otherTab ? "mccitybuilder.search_other" : "mccitybuilder.search_deco" : "mccitybuilder.search").getString() : search + caret, ix + 4, yy + 4,
                empty && !searchFocused ? 0xFF707070 : 0xFFE0E0E0, true);
        int fy = yy;
        ui.hits.add(new Hit(ix, fy, iw, 16, () -> searchFocused = true, null));
        yy += 20;
        List<String> packs = Blueprints.packs();
        String cur = pack();
        yy = ui.picker(g, ix, yy, iw, cur.isEmpty() ? "-" : cur, mx, my, d -> {
            if (packs.isEmpty()) return;
            int i = Math.max(0, packs.indexOf(pack()));
            pickPack(packs.get(Math.floorMod(i + d, packs.size())));
            // A building move keeps going; the pack only changes what a new hut would be.
            if (PlannerPlacing.placing != null && Planner.moving == null) PlannerPlacing.startPlacing(PlannerPlacing.placing);
            else if (PlannerPlacing.deco != null) PlannerPlacing.stopPlacing();
            click();
        }, Component.translatable("mccitybuilder.pack"));
        String catLabel = !search.isEmpty() ? Component.translatable("mccitybuilder.search_results", decoMode ? decos.size() : huts.size()).getString()
                : decoMode && !decoFolder().isEmpty() ? Component.translatable("mccitybuilder.category.deco", decoFolder()).getString()
                : Component.translatable("mccitybuilder.category." + (decoMode ? otherTab ? "all_other" : "all_deco" : category())).getString();
        yy = ui.picker(g, ix, yy, iw, catLabel, mx, my, d -> {
            List<String> cats = categories();
            category = cats.get(Math.floorMod(cats.indexOf(category()) + d, cats.size()));
            if (!decoMode) ownedPicked = true;
            search = "";
            decoScroll = 0;
            click();
        }, Component.translatable("mccitybuilder.category"));
        if (!recent.isEmpty()) {
            g.drawString(ui.font(), Component.translatable("mccitybuilder.recent"), ix + 1, yy, VanillaUi.LABEL, false);
            yy += 10;
            for (int i = 0; i < recent.size(); i++) hutSlot(g, recent.get(i), ix + i * SLOT, yy, mx, my);
            yy += SLOT + 4;
        }
        if (decoMode) {
            // Decorations: a scrollable list of names under folder headers (wheel over the palette).
            for (int i = 0; i < Math.min(DECO_ROWS, drows.size() - decoScroll); i++) {
                int ry = yy + i * DECO_ROW_H;
                if (drows.get(decoScroll + i) instanceof String header) {
                    g.drawString(ui.font(), ui.font().plainSubstrByWidth(header, iw - 4), ix + 1, ry + 2, 0xFF404040, false);
                    g.fill(ix, ry + DECO_ROW_H - 1, ix + iw, ry + DECO_ROW_H, VanillaUi.SLOT);
                    // A folder header opens that folder (its own category).
                    ui.hits.add(new Hit(ix, ry, iw, DECO_ROW_H, () -> {
                        click();
                        category = "deco:" + header;
                        decoScroll = 0;
                    }, Component.translatable("mccitybuilder.palette.folder.tip")));
                    setupHits.add(new Hit(ix, ry, iw, DECO_ROW_H, () -> ui.minecraft().setScreen(new PieceSetScreen(pack(), com.volcanicmg.mccitybuilder.planner.PieceSets.folder(header + "/x.blueprint"), null)), null));
                    continue;
                }
                Blueprints.Hut d = (Blueprints.Hut) drows.get(decoScroll + i);
                String dFolder = com.volcanicmg.mccitybuilder.planner.PieceSets.folder(d.path());
                setupHits.add(new Hit(ix, ry, iw, DECO_ROW_H, () -> ui.minecraft().setScreen(new PieceSetScreen(pack(), dFolder, null)), null));
                boolean sel = PlannerPlacing.deco != null && PlannerPlacing.deco.path().equals(d.path()), over = mx >= ix && mx < ix + iw && my >= ry && my < ry + DECO_ROW_H;
                if (over) {
                    previewDeco = d;
                    previewY = ry;
                }
                if (sel || over) g.fill(ix, ry, ix + iw, ry + DECO_ROW_H, sel ? 0x60FFFFFF : 0x30FFFFFF);
                g.drawString(ui.font(), ui.font().plainSubstrByWidth(d.blueprint().getFileName(), iw - 4), ix + 2, ry + 2, VanillaUi.LABEL, false);
                ui.hits.add(new Hit(ix, ry, iw, DECO_ROW_H, () -> {
                    click();
                    if (sel) PlannerPlacing.stopPlacing();
                    else PlannerPlacing.startPlacingDeco(d);
                }, Component.translatable("mccitybuilder.sets.deco.tip")));
            }
        } else for (int i = 0; i < huts.size(); i++) hutSlot(g, huts.get(i), ix + i % COLS * SLOT, yy + i / COLS * SLOT, mx, my);
        if (decoMode ? decos.isEmpty() : huts.isEmpty()) {
            // Other: still loading only while the pack's pieces load; then nothing here, or nothing matching.
            String none = !decoMode ? "mccitybuilder.no_match" : !otherTab ? "mccitybuilder.no_match_deco" : PieceCatalog.families(pack()) == null ? "mccitybuilder.invalid.loading"
                    : search.isEmpty() ? "mccitybuilder.other.none" : "mccitybuilder.no_match_other";
            g.drawString(ui.font(), Component.translatable(none), ix + 1, yy + 2, 0xFF606060, false);
        }
        yy += gridH + 6;
        String counter = decoMode && drows.size() > DECO_ROWS ? (decoScroll + 1) + "-" + Math.min(drows.size(), decoScroll + DECO_ROWS) + "/" + drows.size() : "";
        int cw = counter.isEmpty() ? 0 : ui.font().width(counter) + 4;
        if (cw > 0) g.drawString(ui.font(), counter, ix + iw - cw + 4, yy, 0xFF606060, false);
        if (!placingInPalette()) {
            g.drawString(ui.font(), ui.font().plainSubstrByWidth(Component.translatable(decoMode ? otherTab ? "mccitybuilder.pick_other" : "mccitybuilder.pick_deco" : "mccitybuilder.pick_hut").getString(), iw - cw), ix + 1, yy, VanillaUi.LABEL, false);
            return;
        }
        // What is being placed, its state, and its materials.
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(PlannerPlacing.placingName(), iw - cw), ix + 1, yy, VanillaUi.LABEL, false);
        String reason = PlannerPlacing.invalidReason;
        Component line = reason != null ? Component.translatable("mccitybuilder.invalid." + reason)
                : Component.translatable(PlannerPlacing.adjusting() ? "mccitybuilder.adjust_then_place" : "mccitybuilder.click_to_drop");
        if (PlannerPlacing.placing != null && Blueprints.loading(pack(), PlannerPlacing.placing)) line = Component.translatable("mccitybuilder.invalid.loading");
        else if (PlannerPlacing.placing != null && Blueprints.missing(pack(), PlannerPlacing.placing)) line = Component.translatable("mccitybuilder.no_blueprint");
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(line.getString(), iw), ix + 1, yy + 11, reason == null ? 0xFF206020 : 0xFFA02020, false);
        g.drawString(ui.font(), ui.fit(Component.translatable(PlannerPlacing.rotation.isMirrored() ? "mccitybuilder.rotation_mirrored" : "mccitybuilder.rotation",
                degrees(PlannerPlacing.rotation.rotation())).getString(), ix + 1, yy + 21, iw - 2), ix + 1, yy + 22, VanillaUi.LABEL, false);
        // Height relative to the ground, with ▲ ▼ buttons.
        String off = PlannerPlacing.place.offset == 0 ? Component.translatable("mccitybuilder.height_ground").getString() : PlannerPlacing.place.offsetLabel();
        g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.height", off).getString(), ix + 1, yy + 36, iw - 46), ix + 1, yy + 37, VanillaUi.LABEL, false);
        ui.iconButton(g, "up", ix + iw - 40, yy + 32, mx, my, () -> PlannerPlacing.raise(1), Component.translatable("mccitybuilder.raise"));
        ui.iconButton(g, "down", ix + iw - 20, yy + 32, mx, my, () -> PlannerPlacing.raise(-1), Component.translatable("mccitybuilder.lower"));
        if (Planner.instant() || Planner.moving != null || Planner.movingDeco != null)
            g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.creative_instant").getString(), ix + 1, yy + 49, iw - 2), ix + 1, yy + 50, 0xFF2050A0, false);
        else if (PlannerPlacing.deco != null) g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.deco_survival").getString(), ix + 1, yy + 49, iw - 2), ix + 1, yy + 50, 0xFF2050A0, false);
        if (levelPicker()) {
            // Level picker: 1 .. the highest level the style pack has a blueprint for (survival: placed at 1, then built up to it).
            Blueprints.Hut one = Blueprints.alt(pack(), PlannerPlacing.placing, PlannerPlacing.placingAlt);
            int max = one == null ? 1 : Blueprints.maxLevel(one);
            boolean c = Planner.instant() || Planner.moving != null;
            ui.picker(g, ix, yy + 62, iw, Component.translatable(c ? "mccitybuilder.paste_level" : "mccitybuilder.build_level", PlannerPlacing.placingLevel, max).getString(), mx, my, d -> {
                PlannerPlacing.setPlacingLevel(Math.floorMod(PlannerPlacing.placingLevel - 1 + d, max) + 1);
                click();
            }, Component.translatable(c ? "mccitybuilder.paste_level.tip" : "mccitybuilder.build_level.tip"));
        }
        yy += levelPicker() ? 82 : 62;
        // Design picker for huts the style pack has alternatives for (a move keeps the building's own).
        List<Blueprints.Hut> alts = designPicker() ? Blueprints.alts(pack(), PlannerPlacing.placing) : null;
        if (alts != null) {
            int n = Math.floorMod(PlannerPlacing.placingAlt, alts.size());
            yy = ui.picker(g, ix, yy - 2, iw, Component.translatable("mccitybuilder.design", Blueprints.altName(alts, n), n + 1, alts.size()).getString(), mx, my, d -> {
                PlannerPlacing.setPlacingAlt(Math.floorMod(n + d, alts.size()));
                click();
            }, Component.translatable("mccitybuilder.design.tip"));
        }
        if (modePickerShown()) yy = ui.buildModePicker(g, ix, yy - 2, iw, mx, my);
        // Survival huts: which builder takes the build order (decorations go through MineColonies' own window, which asks).
        if (builderPickerShown()) yy = ui.builderPicker(g, ix, yy - 2, iw, mx, my, false);
        // The list is the shown blueprint's: the picked level's for a hut (that level alone, not the levels below).
        g.drawString(ui.font(), ui.fit((PlannerPlacing.placing != null ? Component.translatable("mccitybuilder.materials", PlannerPlacing.placingLevel)
                : Component.translatable("mccitybuilder.materials_deco")).getString(), ix + 1, yy - 1, iw - 2), ix + 1, yy, VanillaUi.LABEL, false);
        yy += 12;
        if (cost == null) {
            g.drawString(ui.font(), Component.translatable("mccitybuilder.invalid.loading"), ix + 1, yy, 0xFF606060, false);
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
            g.drawString(ui.font(), count, ix + 1, yy, c, false);
            g.drawString(ui.font(), ui.font().plainSubstrByWidth(new ItemStack(item).getHoverName().getString(), iw - 46), ix + 46, yy, VanillaUi.LABEL, false);
            yy += 10;
        }
        if (cost.more() > 0) g.drawString(ui.font(), ui.fit(Component.translatable("mccitybuilder.more_items", cost.more()).getString(), ix + 1, yy - 1, iw - 2), ix + 1, yy, 0xFF606060, false);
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
        int w = 128, h = 128 + 24, x = 4 + PALETTE_W + 4, y = Math.max(4, Math.min(previewY - 20, ui.height - h - 4));
        VanillaUi.panel(g, x, y, w, h);
        PieceView.render(g, key, bp, x + PAD, y + PAD, w - 2 * PAD, w - 2 * PAD);
        g.drawString(ui.font(), ui.font().plainSubstrByWidth(bp.getFileName(), w - 2 * PAD), x + PAD + 1, y + w - PAD + 3, VanillaUi.LABEL, false);
        g.drawString(ui.font(), bp.getSizeX() + " \u00d7 " + bp.getSizeY() + " \u00d7 " + bp.getSizeZ(), x + PAD + 1, y + w - PAD + 13, 0xFF555555, false);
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
        if (count > 0) g.renderItemDecorations(ui.font(), new ItemStack(hut, count), sx + 1, sy + 1);
        if (blocked || missing || count <= 0 && !creative && !PlanView.on) g.fill(sx + 1, sy + 1, sx + SLOT - 1, sy + SLOT - 1, blocked ? 0xB0555555 : 0x908B8B8B);
        if (hut == PlannerPlacing.placing) outline(g, sx + 1, sy + 1, SLOT - 2, SLOT - 2, 0xFFFFFFFF);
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
        ui.hits.add(new Hit(sx, sy, SLOT, SLOT, () -> {
            if (blocked) return;
            click();
            if (PlannerPlacing.placing == hut) PlannerPlacing.stopPlacing();
            else PlannerPlacing.startPlacing(hut);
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
}
