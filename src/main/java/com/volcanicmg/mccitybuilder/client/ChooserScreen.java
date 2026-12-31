package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.storage.StructurePackMeta;
import com.ldtteam.structurize.storage.StructurePacks;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import com.volcanicmg.mccitybuilder.CityBuilder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

/**
 * Every choice of a "&lt; name &gt;" picker at once, over the whole screen: style packs as cards with their picture, anything
 * else as a list; typing searches. A layer over the screen it opens from, which stays as it was (its drafts too).
 */
final class ChooserScreen extends Screen {
    /** What a picker offers, in the order its arrows step through. @param packs the labels are style packs: cards with pictures @param again picking the current one counts too */
    record Choices(Component title, List<String> labels, int current, boolean packs, boolean again) {
        Choices(Component title, List<String> labels, int current, boolean packs) {
            this(title, labels, current, packs, false);
        }
    }

    /** A pack's picture (null while it loads or when it has none) with its size. */
    private record Picture(ResourceLocation id, int w, int h) {
    }

    private static final int GAP = 4;
    // A pack's picture file larger than this isn't read.
    private static final int MAX_BYTES = 8 << 20;

    private final Choices c;
    private final IntConsumer step;
    private final Map<String, StructurePackMeta> metas = new HashMap<>();
    private final Map<String, CompletableFuture<NativeImage>> loading = new HashMap<>();
    private final Map<String, Picture> pictures = new HashMap<>();
    // The choices the search leaves, by index; the pixels scrolled; the area they show in and one card's size this frame.
    private List<Integer> shown = new ArrayList<>();
    private int scroll, ax, ay, aw, ah, cols = 1, cw, ch;
    private boolean placed, barDrag;
    private String search = "";

    private ChooserScreen(Choices c, IntConsumer step) {
        super(c.title());
        this.c = c;
        this.step = step;
        if (c.packs()) for (StructurePackMeta m : StructurePacks.getPackMetas()) metas.put(m.getName(), m);
    }

    /** @return a style's road or wall sets by their family keys, without the tool */
    static Choices sets(List<String> keys, String current) {
        return new Choices(Component.translatable("mccitybuilder.choose.set"), keys.stream().map(k -> k.substring(k.indexOf(':') + 1)).toList(), Math.max(0, keys.indexOf(current)), false);
    }

    /** Opens the choices; the picked one is reached with {@code step}, the picker's own arrow action, by its distance. */
    static void open(Choices c, IntConsumer step) {
        if (c.labels().isEmpty()) return;
        PlannerScreen.click();
        Minecraft.getInstance().pushGuiLayer(new ChooserScreen(c, step));
    }

    /**
     * A picker's middle: the name (cut to fit), an arrow showing that it opens a list, and a light frame under the cursor.
     *
     * @return whether the name is cut (its tooltip shows it whole)
     */
    static boolean label(GuiGraphics g, Font font, int x, int y, int w, String label, boolean opens, boolean over) {
        VanillaUi.slot(g, x, y, w, 16);
        int room = w - 6 - (opens ? 8 : 0);
        String l = cut(font, label, room);
        g.drawString(font, l, x + 3 + (room - font.width(l)) / 2, y + 4, 0xFFFFFFFF, true);
        if (opens) {
            for (int k = 0; k < 3; k++) g.fill(x + w - 9 + k, y + 7 + k, x + w - 4 - k, y + 8 + k, 0xFFFFFFFF);
            if (over) g.renderOutline(x, y, w, 16, 0xFFFFFFFF);
        }
        return !l.equals(label);
    }

    private static String cut(Font font, String s, int w) {
        return font.width(s) <= w ? s : font.plainSubstrByWidth(s, Math.max(0, w - font.width("…"))) + "…";
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        UiScale.apply(this);
        int m = margin();
        EditBox box = new EditBox(font, m + 8, m + 26, width - 2 * m - 16, 16, Component.translatable("mccitybuilder.choose.search"));
        box.setMaxLength(64);
        box.setValue(search);
        box.setResponder(s -> {
            search = s;
            scroll = 0;
            filter();
        });
        addRenderableWidget(box);
        setInitialFocus(box);
        filter();
        layout();
        // Opens with the current choice in sight.
        if (!placed) scroll = Math.max(0, shown.indexOf(c.current())) / cols * (ch + GAP) - (ah - ch) / 2;
        placed = true;
    }

    private int margin() {
        return width < 480 ? 4 : 16;
    }

    private void filter() {
        String q = search.strip().toLowerCase(Locale.ROOT);
        shown = new ArrayList<>();
        for (int i = 0; i < c.labels().size(); i++) {
            StructurePackMeta p = metas.get(c.labels().get(i));
            String in = c.labels().get(i) + (p == null ? "" : " " + String.join(" ", p.getAuthors()));
            if (in.toLowerCase(Locale.ROOT).contains(q)) shown.add(i);
        }
    }

    private void layout() {
        int m = margin();
        ax = m + 8;
        ay = m + 46;
        aw = width - 2 * m - 16 - 10;
        ah = height - m - 8 - ay;
        cols = Math.max(1, Math.min((aw + GAP) / ((c.packs() ? 130 : 170) + GAP), c.packs() ? 8 : 4));
        cw = (aw + GAP) / cols - GAP;
        ch = c.packs() ? Math.min(cw * 9 / 16, Math.max(40, ah - 34)) + 30 : 18;
        scroll = Math.max(0, Math.min(scroll, most()));
    }

    /** @return how far the choices scroll */
    private int most() {
        return Math.max(0, (shown.size() + cols - 1) / cols * (ch + GAP) - GAP - ah);
    }

    /** @return the choice under a point, an index into {@link #shown}, or -1 */
    private int at(double mx, double my) {
        if (mx < ax || mx >= ax + aw || my < ay || my >= ay + ah) return -1;
        int col = (int) (mx - ax) / (cw + GAP), y = (int) (my - ay) + scroll, i = y / (ch + GAP) * cols + col;
        return col < cols && (mx - ax) % (cw + GAP) < cw && y % (ch + GAP) < ch && i < shown.size() ? i : -1;
    }

    @Override
    public void tick() {
        if (Planner.active()) return;
        // The planner went (death, another dimension): this goes, and what it closes itself; Set up pieces stays with its changes.
        minecraft.popGuiLayer();
        if (minecraft.screen instanceof PlannerScreen || minecraft.screen instanceof JointEditorScreen) minecraft.setScreen(null);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float partial) {
        int m = margin();
        g.fill(0, 0, width, height, 0xC0101010);
        VanillaUi.panel(g, m, m, width - 2 * m, height - 2 * m);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        super.render(g, mx, my, partial);
        Planner.guard(() -> draw(g, mx, my));
    }

    private void draw(GuiGraphics g, int mx, int my) {
        layout();
        int m = margin(), bx = width - m - 24;
        g.drawString(font, cut(font, title.getString(), bx - 6 - ax), ax, m + 12, VanillaUi.LABEL, false);
        VanillaUi.button(g, bx, m + 6, 16, 16, false, false, overClose(mx, my));
        g.drawString(font, "x", bx + 5, m + 10, 0xFFFFFFFF, true);
        // The field's own hint hides while it has the focus, which is always.
        if (search.isEmpty()) g.drawString(font, cut(font, Component.translatable("mccitybuilder.choose.search").getString(), aw - 16), ax + 12, m + 30, 0xFF808080, true);
        if (shown.isEmpty()) g.drawString(font, cut(font, Component.translatable("mccitybuilder.choose.none").getString(), aw), ax, ay + 4, VanillaUi.LABEL, false);
        int over = at(mx, my);
        g.enableScissor(ax, ay, ax + aw, ay + ah);
        for (int i = scroll / (ch + GAP) * cols; i < shown.size(); i++) {
            int x = ax + i % cols * (cw + GAP), y = ay + i / cols * (ch + GAP) - scroll;
            if (y >= ay + ah) break;
            choice(g, shown.get(i), x, y, i == over);
        }
        g.disableScissor();
        if (most() > 0) {
            int th = Math.max(16, ah * ah / (ah + most()));
            VanillaUi.scroller(g, ax + aw + 4, ay, ah, ay + scroll * (ah - th) / most(), th);
        }
        if (over >= 0) tooltip(g, shown.get(over), mx, my);
    }

    private void choice(GuiGraphics g, int i, int x, int y, boolean over) {
        String name = c.labels().get(i);
        boolean cur = i == c.current();
        VanillaUi.slot(g, x, y, cw, ch);
        if (cur) g.fill(x + 1, y + 1, x + cw - 1, y + ch - 1, 0xFF3C8A3C);
        int ty = y + 5;
        if (c.packs()) {
            int ih = ch - 30, iw = cw - 8;
            g.fill(x + 4, y + 4, x + 4 + iw, y + 4 + ih, 0xFF2B2B2B);
            Picture p = picture(name);
            if (p != null) {
                float s = Math.min(iw / (float) p.w(), ih / (float) p.h());
                int w = Math.max(1, Math.round(p.w() * s)), h = Math.max(1, Math.round(p.h() * s));
                g.blit(p.id(), x + 4 + (iw - w) / 2, y + 4 + (ih - h) / 2, w, h, 0, 0, p.w(), p.h(), p.w(), p.h());
            }
            ty = y + 4 + ih + 4;
            g.drawString(font, cut(font, authors(name), cw - 8), x + 4, ty + 10, 0xFFD8D8D8, true);
        }
        g.drawString(font, cut(font, name, cw - 8), x + 4, ty, 0xFFFFFFFF, true);
        if (over) g.renderOutline(x, y, cw, ch, 0xFFFFFFFF);
    }

    private String authors(String pack) {
        StructurePackMeta p = metas.get(pack);
        return p == null || p.getAuthors().isEmpty() ? "" : Component.translatable("mccitybuilder.choose.by", String.join(", ", p.getAuthors())).getString();
    }

    /** The whole name, its authors and description: all a card may cut. A list's row only when it is cut. */
    private void tooltip(GuiGraphics g, int i, int mx, int my) {
        String name = c.labels().get(i);
        if (!c.packs() && font.width(name) <= cw - 8) return;
        int w = Math.min(220, width - 24);
        List<FormattedCharSequence> t = new ArrayList<>(font.split(Component.literal(name), w));
        StructurePackMeta p = metas.get(name);
        if (p != null) {
            t.addAll(font.split(Component.literal(authors(name)).withStyle(net.minecraft.ChatFormatting.GRAY), w));
            if (p.getDesc() != null) t.addAll(font.split(Component.literal(p.getDesc()).withStyle(net.minecraft.ChatFormatting.GRAY), w));
        }
        g.renderTooltip(font, t, mx, my);
    }

    /** @return the pack's picture once it is read (off the render thread; asked for when its card first shows) */
    private Picture picture(String pack) {
        Picture done = pictures.get(pack);
        StructurePackMeta p = metas.get(pack);
        if (done != null || p == null || p.getIconPath() == null || p.getIconPath().isEmpty()) return done;
        CompletableFuture<NativeImage> f = loading.computeIfAbsent(pack, k -> CompletableFuture.supplyAsync(() -> {
            try (var in = Files.newInputStream(p.getPath().resolve(p.getIconPath()))) {
                // From a stream: the byte array form decodes in LWJGL's small stack.
                return NativeImage.read(new java.io.ByteArrayInputStream(in.readNBytes(MAX_BYTES)));
            } catch (Exception | OutOfMemoryError e) {
                CityBuilder.LOGGER.debug("City Builder: no picture for style pack {}", pack, e);
                return null;
            }
        }, Util.ioPool()));
        NativeImage img = f.getNow(null);
        if (img == null) return null;
        DynamicTexture tex = new DynamicTexture(img);
        tex.setFilter(true, false);
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CityBuilder.MODID, "pack_picture/" + pictures.size());
        minecraft.getTextureManager().register(id, tex);
        Picture out = new Picture(id, img.getWidth(), img.getHeight());
        pictures.put(pack, out);
        return out;
    }

    @Override
    public void removed() {
        pictures.values().forEach(p -> minecraft.getTextureManager().release(p.id()));
        // Read but never shown (or still being read).
        loading.forEach((k, f) -> {
            if (!pictures.containsKey(k)) f.thenAccept(img -> {
                if (img != null) img.close();
            });
        });
        pictures.clear();
        loading.clear();
    }

    private boolean overClose(double mx, double my) {
        int m = margin();
        return JointEditorScreen.in(mx, my, width - m - 24, m + 6, 16, 16);
    }

    private void pick(int i) {
        onClose();
        // The picker's own step says what a change means (an unsaved draft still asks first).
        if (i != c.current() || c.again()) step.accept(i - c.current());
    }

    private void scrollTo(double my) {
        int th = Math.max(16, ah * ah / (ah + most()));
        scroll = (int) Math.round((my - ay - th / 2.0) * most() / Math.max(1, ah - th));
        layout();
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (super.mouseClicked(mx, my, button)) return true;
        if (button != 0) return false;
        if (overClose(mx, my)) {
            PlannerScreen.click();
            onClose();
            return true;
        }
        if (most() > 0 && JointEditorScreen.in(mx, my, ax + aw + 2, ay, 10, ah)) {
            barDrag = true;
            scrollTo(my);
            return true;
        }
        int i = at(mx, my);
        if (i < 0) return false;
        pick(shown.get(i));
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (barDrag) scrollTo(my);
        return barDrag || super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        barDrag = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        scroll -= (int) Math.round(sy * (c.packs() ? ch / 2 + 2 : 3 * (ch + GAP)));
        layout();
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        // Enter takes the search's first result.
        if ((key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) && !search.isBlank() && !shown.isEmpty()) {
            pick(shown.get(0));
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }
}
