package com.volcanicmg.mccitybuilder.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Dev-only control port (runBridge; never in the release jar): drives the game from curl so placements can be checked
 * without a person. Loopback only, and every request needs an {@code X-Bridge} header so a web page can't post to it.
 * Mouse and keys go to the open screen in-process, never through the OS.
 */
@EventBusSubscriber(modid = "mccitybuilder", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class DevBridge {
    private DevBridge() {
    }

    // on|off (/clean): skips drawing the open screen (palette, panels, labels) so a screenshot shows only the world.
    private static volatile boolean clean;

    @SubscribeEvent
    static void setup(FMLClientSetupEvent e) throws IOException {
        String port = System.getProperty("mccitybuilder.bridge");
        if (port == null) return;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.client.event.ScreenEvent.Render.Pre.class, ev -> {
            if (clean) ev.setCanceled(true);
        });
        HttpServer http = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), Integer.parseInt(port)), 0);
        http.createContext("/", DevBridge::handle);
        http.start();
    }

    private static void handle(HttpExchange ex) throws IOException {
        int code = 200;
        String out;
        try {
            if (ex.getRequestHeaders().getFirst("X-Bridge") == null) throw new IllegalArgumentException("missing X-Bridge header");
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8).trim();
            out = route(ex.getRequestURI().getPath(), body);
        } catch (Exception t) {
            code = 400;
            out = t.toString();
        }
        byte[] b = (out + "\n").getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(code, b.length);
        try (var os = ex.getResponseBody()) {
            os.write(b);
        }
    }

    private static volatile boolean borderHidden;
    private static Thread borderThread;
    private static final java.util.concurrent.atomic.AtomicLong recvBytes = new java.util.concurrent.atomic.AtomicLong(), recvPages = new java.util.concurrent.atomic.AtomicLong();

    private static String route(String path, String body) throws Exception {
        String[] a = body.isEmpty() ? new String[0] : body.split("\\s+");
        return switch (path) {
            case "/state" -> client(DevBridge::state);
            case "/cmd" -> client(() -> {
                Minecraft.getInstance().player.connection.sendCommand(body.startsWith("/") ? body.substring(1) : body);
                return "ok";
            });
            case "/planner" -> client(() -> {
                if (a[0].equals("on") != Planner.active()) Planner.toggle();
                return Planner.active() ? "on" : "off (" + actionBar() + ")";
            });
            case "/clean" -> {
                clean = a.length > 0 && a[0].equals("on");
                // Also the in-game HUD (F1) and, with a second arg, the field of view.
                Minecraft.getInstance().execute(() -> {
                    Minecraft.getInstance().options.hideGui = clean;
                    if (a.length > 1) Minecraft.getInstance().options.fov().set(Integer.parseInt(a[1]));
                });
                yield "clean=" + clean;
            }
            case "/camera" -> client(() -> camera(a));
            // x y z dist yaw pitch: puts the drone so the world point is at screen centre from that distance / yaw / pitch, lifting the colony-box and loaded-circle clamps for the pose.
            // [right up ahead seconds [yaw pitch]]: flies the first-person camera with those keys held; answers where it is and whether it is underground. "toggle" switches cameras.
            case "/fly" -> client(() -> {
                if (a[0].equals("at")) FlyCamera.start(new net.minecraft.world.phys.Vec3(Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3])));
                // open y: the spot at that height within 48 of the player with the most air around (radius 9).
                if (a[0].equals("open")) {
                    var l = Minecraft.getInstance().level;
                    BlockPos me = Minecraft.getInstance().player.blockPosition(), best = me;
                    int most = 0, y = Integer.parseInt(a[1]);
                    for (int x = -48; x <= 48; x += 3) for (int z = -48; z <= 48; z += 3) {
                        BlockPos c = new BlockPos(me.getX() + x, y, me.getZ() + z);
                        int n = 0;
                        if (l.isEmptyBlock(c)) for (int i = -9; i <= 9; i += 3) for (int j = -3; j <= 3; j += 3) for (int k = -9; k <= 9; k += 3) if (l.isEmptyBlock(c.offset(i, j, k))) n++;
                        if (n > most) { most = n; best = c; }
                    }
                    return best.toShortString() + " " + most + "/147";
                }
                if (body.equals("toggle") && Minecraft.getInstance().screen instanceof PlannerScreen ps) FlyCamera.toggle(ps);
                else if (a.length >= 4 && FlyCamera.on) {
                    if (a.length > 5) {
                        PlannerCamera.drone.yaw = Float.parseFloat(a[4]);
                        PlannerCamera.drone.pitch = Float.parseFloat(a[5]);
                    }
                    for (double t = Double.parseDouble(a[3]); t > 0; t -= 0.05) FlyCamera.move(0.05, Double.parseDouble(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]), false);
                }
                return (FlyCamera.on ? "fly " + FlyCamera.at : "overhead") + " underground=" + FlyCamera.underground(FlyCamera.on ? FlyCamera.at : Minecraft.getInstance().player.getEyePosition());
            });
            case "/lookat" -> client(() -> {
                var d = PlannerCamera.drone;
                if (!Planner.active() || d == null) return "planner is off";
                double tx = Double.parseDouble(a[0]), ty = Double.parseDouble(a[1]), tz = Double.parseDouble(a[2]), dist = Double.parseDouble(a[3]);
                float yaw = Float.parseFloat(a[4]), pitch = Float.parseFloat(a[5]);
                double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
                d.box = null;
                d.circleR = Double.POSITIVE_INFINITY;
                d.yaw = yaw;
                d.pitch = pitch;
                d.x = tx + Math.sin(yr) * Math.cos(pr) * dist;
                d.z = tz - Math.cos(yr) * Math.cos(pr) * dist;
                d.altitude = d.altitudeTarget = ty + Math.sin(pr) * dist;
                d.holdDrawn(d.x, d.z);
                return "ok";
            });
            case "/mouse" -> client(() -> mouse(a));
            case "/key" -> client(() -> key(a));
            case "/type" -> client(() -> {
                var s = Minecraft.getInstance().screen;
                for (char c : body.toCharArray()) s.charTyped(c, 0);
                return "ok";
            });
            case "/project" -> client(() -> {
                double[] n = PlannerCamera.project(Double.parseDouble(a[0]), Double.parseDouble(a[1]), Double.parseDouble(a[2]));
                var w = Minecraft.getInstance().getWindow();
                return n == null ? "behind camera" : String.format("%.1f %.1f", (n[0] + 1) / 2 * w.getGuiScaledWidth(), (1 - n[1]) / 2 * w.getGuiScaledHeight());
            });
            case "/pick" -> client(() -> {
                var w = Minecraft.getInstance().getWindow();
                var hit = PlannerCamera.pick(Double.parseDouble(a[0]) / w.getGuiScaledWidth(), Double.parseDouble(a[1]) / w.getGuiScaledHeight());
                return hit == null ? "miss" : hit.getBlockPos().toShortString() + " " + hit.getDirection();
            });
            case "/pack" -> client(() -> {
                if (!body.isEmpty()) {
                    var m = PlannerScreen.class.getDeclaredMethod("pickPack", String.class);
                    m.setAccessible(true);
                    m.invoke(null, body);
                }
                return PlannerScreen.pack() + " of " + Blueprints.packs();
            });
            case "/window" -> client(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (a[0].equals("full")) {
                    if (!mc.getWindow().isFullscreen()) mc.getWindow().toggleFullScreen();
                    mc.options.fullscreen().set(true);
                    if (a.length > 1) {
                        mc.options.guiScale().set(Integer.parseInt(a[1]));
                        mc.resizeDisplay();
                    }
                    return "ok";
                }
                org.lwjgl.glfw.GLFW.glfwSetWindowSize(mc.getWindow().getWindow(), Integer.parseInt(a[0]), Integer.parseInt(a[1]));
                if (a.length > 2) {
                    mc.options.guiScale().set(Integer.parseInt(a[2]));
                    mc.resizeDisplay();
                }
                return "ok";
            });
            // huts|deco|other: the palette's tab as its tab buttons set it; answers the palette (see /palette).
            case "/tab" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof PlannerScreen)) return "not the planner";
                setPlanner("decoTab", !a[0].equals("huts"));
                setPlanner("otherTab", a[0].equals("other"));
                setPlanner("category", null);
                setPlanner("search", "");
                setPlanner("decoScroll", 0);
                if (PlannerPlacing.placing != null || PlannerPlacing.deco != null) PlannerPlacing.stopPlacing();
                return palette();
            });
            // text: the palette search field's text (empty clears it); answers the palette.
            case "/search" -> client(() -> {
                setPlanner("search", body);
                return palette();
            });
            // The Decor tab's decorations (after "tab deco", optional "search <text>"): "path WxHxD" per line, for /deco.
            case "/decolist" -> client(() -> {
                var m = PalettePanel.class.getDeclaredMethod("decos");
                m.setAccessible(true);
                StringBuilder sb = new StringBuilder();
                for (Object o : (java.util.List<?>) m.invoke(null)) {
                    var h = (Blueprints.Hut) o;
                    sb.append(h.path()).append(' ').append(h.blueprint().getSizeX()).append('x').append(h.blueprint().getSizeY()).append('x').append(h.blueprint().getSizeZ()).append('\n');
                }
                return sb.toString();
            });
            // The palette: tab, search, item count and the first names.
            case "/palette" -> client(DevBridge::palette);
            // road|wall|off: the line tool, as the toolbar buttons set it.
            case "/tool" -> client(() -> {
                if (!Planner.active()) return "planner is off";
                if (a[0].equals("off") ? LineView.active() : !a[0].equals(LineView.tool)) LineView.use(a[0].equals("off") ? LineView.tool : a[0]);
                PlanLines.linesChanged();
                PlanView.selectedLine = -1;
                return "tool=" + LineView.tool;
            });
            // on|off: corners stay centred on their cell (the planner's corner move off), the plan laid out again: the route check's negative control.
            case "/nomove" -> client(() -> {
                PieceCatalogJoints.noCornerMove = a.length > 0 && a[0].equals("on");
                com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.clearCache();
                PlanLines.linesChanged();
                return "nomove=" + PieceCatalogJoints.noCornerMove;
            });
            // <family key>|list: the current tool's family set (key as /inv info lists it, with or without its "road:" prefix), or the keys it has.
            case "/family" -> client(() -> {
                String pk = PlannerScreen.pack();
                var keys = PieceCatalog.familyKeys(pk, LineView.tool == null ? "road" : LineView.tool);
                if (keys == null) return "loading";
                if (a.length < 1 || a[0].equals("list")) return String.join(" | ", keys) + " (current " + LineView.family() + ")";
                String want = a[0].replaceFirst("^(road|wall):", "");
                for (String k : keys) if (k.equals(want) || k.endsWith(":" + want)) {
                    if (LineView.wall()) LineView.wallFamily = k;
                    else LineView.roadFamily = k;
                    PlanLines.linesChanged();
                    return "family=" + LineView.family();
                }
                return "no such family; have " + String.join(" | ", keys);
            });
            // on|off: the Pieces panel beside the line panel (needs a tool with a family).
            case "/rolepanel" -> client(() -> {
                setPlanner("editorOpen", a[0].equals("on"));
                return "rolepanel=" + a[0] + " family=" + LineView.family();
            });
            // <name>|list: a line / Pieces panel control's box as "x y w h cx cy" (GUI coords; mouse commands take cx cy), or "none".
            case "/anchor" -> client(() -> {
                if (a.length < 1) return "usage: anchor <name>|list";
                if (a[0].equals("list")) return String.join(" ", (Minecraft.getInstance().screen instanceof PieceSetScreen ps0 ? ps0.anchors() : PlannerScreen.anchors).keySet());
                var scr = Minecraft.getInstance().screen;
                int[] r = scr instanceof PieceSetScreen ps ? ps.anchors().get(a[0]) : PlannerScreen.anchors.get(a[0]);
                return r == null ? "none" : r[0] + " " + r[1] + " " + r[2] + " " + r[3] + " " + (r[0] + r[2] / 2) + " " + (r[1] + r[3] / 2);
            });
            // The joint count of the current family three ways: the check list's own verdicts ("ref"), a fresh probe stepped to the end ("probe", timed),
            // and what the line panel worked out (render path "panel"): "ref=bad/total probe=bad/total panel=bad/total failing=[..] <timing>".
            case "/jointcount" -> client(() -> {
                String pk = PlannerScreen.pack();
                var f = PieceCatalog.familyOf(pk, LineView.family());
                if (f == null) return "no family";
                String key = f.tool() + ":" + f.key();
                var ref = JointTuning.reference(pk, key, LineView.level);
                var pr = new JointTuning.Probe(pk, key, LineView.level);
                com.volcanicmg.mccitybuilder.planner.JointCount.Result r = null;
                for (int i = 0; i < 200 && !pr.finished(); i++) r = pr.step();
                if (r == null) r = pr.step();
                var pn = JointCheck.current();
                return "ref=" + ref.bad() + "/" + ref.total() + " minor=" + ref.minor() + (ref.done() ? "" : "+" + ref.pending()) + " probe=" + r.bad() + "/" + r.total() + (r.done() ? "" : "+" + r.pending())
                        + " panel=" + (pn == null ? "none" : pn.bad() + "/" + pn.total() + (pn.done() ? "" : "+" + pn.pending())) + " badge=[" + (pn == null ? "" : pn.badge()) + "] failing=" + r.failing()
                        + String.format(" steps=%d totalMs=%.2f maxStepMs=%.2f", pr.steps, pr.nanos / 1e6, pr.maxNanos / 1e6);
            });
            // info | open|<family>|<level>|<case label part> | count|<family>|<level> | tune|<family>|<level>[|<min match, default 0.6>] (split on |): the current pack's families with their roles and levels, a family's
            // joint count as the check list works it out, or Auto-fix + Save on its failing cases (JointEditorScreen.tune; clean results only).
            case "/inv" -> client(() -> {
                String pk = PlannerScreen.pack();
                String[] p = body.split("\\|");
                if (PieceCatalog.families(pk) == null) return "loading";
                if (p[0].equals("count")) {
                    // The strict count (real + minor problems; a deliberate overlap alone isn't one) first: the ratchet keeps tuning from regressing on either; then the split.
                    var r = JointTuning.reference(pk, p[1], Integer.parseInt(p[2]));
                    return (r.bad() + r.minor() - JointTuning.chosenOnly(pk, p[1], Integer.parseInt(p[2]))) + "/" + r.total() + (r.done() ? "" : "+" + r.pending()) + " real=" + r.bad() + " minor=" + r.minor() + " oldreal=" + JointTuning.legacyReal(pk, p[1], Integer.parseInt(p[2])) + " " + r.failing() + r.minorNames();
                }
                if (p[0].equals("issues")) return JointTuning.issuesDump(pk, p[1], Integer.parseInt(p[2]), p.length > 3);
                if (p[0].equals("open")) return JointTuning.openOn(pk, p[1], Integer.parseInt(p[2]), p[3]) ? "ok" : "no such case";
                if (p[0].equals("tune")) return String.join("\n", JointTuning.tune(pk, p[1], Integer.parseInt(p[2]), p.length > 3 ? Double.parseDouble(p[3]) : 0.6));
                StringBuilder sb = new StringBuilder();
                for (String t : new String[]{"road", "wall"})
                    for (String key : PieceCatalog.familyKeys(pk, t)) {
                        var f = PieceCatalog.familyOf(pk, key);
                        var main = PieceCatalogSetup.groups(pk, f, com.volcanicmg.mccitybuilder.planner.PieceSets.Role.STRAIGHT).get(0);
                        var lv = new java.util.TreeSet<Integer>();
                        if (main.levels()) for (var pc : main.pieces()) lv.add(Math.max(1, pc.number()));
                        else lv.add(1);
                        sb.append(key).append("\tlevels=").append(lv).append("\troles=");
                        for (var r : com.volcanicmg.mccitybuilder.planner.PieceSets.Role.values()) {
                            var all = f.of(r);
                            var chosen = PieceCatalogSetup.groups(pk, f, r);
                            if (all.isEmpty()) continue;
                            sb.append(r).append('=');
                            for (var g : chosen) sb.append(g.base()).append('(').append(g.pieces().size()).append(')').append('/');
                            sb.append("of").append(all.size()).append(' ');
                        }
                        sb.append('\n');
                    }
                return sb.toString();
            });
            // open <x> <z> | type | set <t>: the edit-mode joint menu on the segment end nearest (x, z) (placed over the line panel: it must win clicks there),
            // the selected joint's type, or a type set as the menu's pick does.
            case "/jointmenu" -> client(() -> {
                if (a.length < 1) return "usage: jointmenu open <x> <z>|type|set <t>";
                switch (a[0]) {
                    case "open": {
                        if (a.length < 3 || !LineEdit.edit) return "needs edit mode and <x> <z>";
                        int[] c = null;
                        int best = 5;
                        for (var l : PlanView.lines)
                            for (int[] e : l.ends()) {
                                int dd = Math.max(Math.abs(e[0] - Integer.parseInt(a[1])), Math.abs(e[1] - Integer.parseInt(a[2])));
                                if (dd < best) {
                                    best = dd;
                                    c = e.clone();
                                }
                            }
                        if (c == null) return "no joint near";
                        LineEdit.selectedJoint = c;
                        LineJointMenu.openJointMenu();
                        int[] ed = PlannerScreen.anchors.get("edit");
                        MarkerOverlay.menuAt = ed == null ? null : new int[]{ed[0] + 4, ed[1] + 24};
                        return "ok options=" + LineJointMenu.jointOptions.size();
                    }
                    case "type":
                        return LineEdit.selectedJoint == null ? "none" : String.valueOf(com.volcanicmg.mccitybuilder.planner.Plan.jointType(
                                PlanView.jointTypes.get(com.volcanicmg.mccitybuilder.planner.Plan.cell(LineEdit.selectedJoint[0], LineEdit.selectedJoint[1]))));
                    case "set":
                        if (a.length < 2) return "usage: jointmenu set <t>";
                        MarkerOverlay.menuAt = null;
                        LineJointMenu.pickJoint(Integer.parseInt(a[1]));
                        return "ok";
                    default:
                        return "unknown";
                }
            });
            // The 3D hover tooltip drawn last frame ("title | size"), "" when none.
            case "/tip" -> client(() -> PiecesPanel.tip3dText);
            // The set-up screen's last frame: "tool=.. tiles=ROLE:ok|missing,.. rows=index:ROLE,.." (rows in path order); setupstep <row> <+1|-1> steps a row's role picker.
            case "/setupstate" -> client(() -> Minecraft.getInstance().screen instanceof PieceSetScreen s ? s.dump() : "not the set-up screen");
            case "/setupstep" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof PieceSetScreen s)) return "not the set-up screen";
                if (a.length < 2) return "usage: setupstep <row> <+1|-1>";
                return s.stepRow(Integer.parseInt(a[0]), Integer.parseInt(a[1])) ? "ok" : "no such row";
            });
            // preview | role <ROLE> | picks: the role the preview shows, a role's pick in the current set, whether the Picks row is drawn.
            case "/panelstate" -> client(() -> panelState(a));
            // setup|joint: the Set up pieces screen / the joint editor for the pack's first road (else wall) family, as the role panel's buttons open them.
            case "/open" -> client(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (a.length > 0 && a[0].equals("config")) {
                    mc.setScreen(new net.neoforged.neoforge.client.gui.ConfigurationScreen(
                            net.neoforged.fml.ModList.get().getModContainerById("mccitybuilder").orElseThrow(), mc.screen));
                    return "ok";
                }
                String pk = PlannerScreen.pack(), fam = null;
                // open setup folder:<path>: the set-up screen on a folder that is no set yet.
                if (a[0].equals("setup") && a.length > 1 && a[1].startsWith("folder:")) {
                    mc.setScreen(new PieceSetScreen(pk, a[1].substring(7), null));
                    return "ok";
                }
                // open joint <family key>: that family (its key may hold spaces).
                if (a[0].equals("joint") && a.length > 1 && a[1].contains(":")) {
                    mc.setScreen(new JointEditorScreen(pk, body.substring(6), com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CORNER, -1));
                    return "ok";
                }
                // open setup|joint [road|wall]: the first family of that tool, else the first road (else wall) family.
                for (String t : a.length > 1 ? new String[]{a[1]} : new String[]{"road", "wall"}) {
                    var k = PieceCatalog.familyKeys(pk, t);
                    if (k == null) return "loading";
                    if (fam == null && !k.isEmpty()) fam = k.get(0);
                }
                if (fam == null) return "no families";
                switch (a[0]) {
                    case "setup" -> mc.setScreen(new PieceSetScreen(pk, fam.substring(fam.indexOf(':') + 1), fam));
                    case "joint" -> mc.setScreen(new JointEditorScreen(pk, fam, com.volcanicmg.mccitybuilder.planner.PieceSets.Role.CORNER, -1));
                    default -> throw new IllegalArgumentException("open setup|joint");
                }
                return "ok " + fam;
            });
            // [topic step [t]] | dump: the road / wall guide (PonderScreen) at a topic (index) and step (1-based), held at fraction t of the step (omitted: playing); dump: its layout.
            case "/ponder" -> client(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (a.length > 0 && a[0].equals("dump")) return mc.screen instanceof PonderScreen ps ? ps.dump() : "not the guide";
                if (!(mc.screen instanceof PonderScreen)) mc.setScreen(new PonderScreen());
                if (a.length >= 2) ((PonderScreen) mc.screen).show(Integer.parseInt(a[0]), Integer.parseInt(a[1]) - 1, a.length > 2 ? Float.parseFloat(a[2]) : -1);
                return "ok";
            });
            // The open screen's Cancel / Close (its onClose: back to the planner).
            case "/close" -> client(() -> {
                var s = Minecraft.getInstance().screen;
                if (s == null) return "no screen";
                s.onClose();
                return "ok";
            });
            // (empty) | discard | keep: the open screen's question box (Modal): its text and buttons, or press its first
            // button (Discard / Save anyway / the first pick) or its last (Keep editing / Cancel); "none" when none is open.
            case "/modal" -> client(() -> {
                var s = Minecraft.getInstance().screen;
                Modal m = null;
                if (s != null)
                    for (var f : s.getClass().getDeclaredFields())
                        if (f.getType() == Modal.class) {
                            f.setAccessible(true);
                            m = (Modal) f.get(s);
                        }
                if (m == null || m.describe() == null) return "none";
                if (a.length == 0 || a[0].isEmpty()) return "open: " + m.describe();
                return switch (a[0]) {
                    case "discard" -> m.press(0) ? "ok" : "none";
                    case "keep" -> m.press(-1) ? "ok" : "none";
                    default -> throw new IllegalArgumentException("modal [discard|keep]");
                };
            });
            // The Set up pieces screen's "Same as…" list for its first row; answers the box as /modal does.
            case "/variantpick" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof PieceSetScreen s)) return "not the set-up screen";
                if (!s.openVariantPicker()) return "loading";
                for (var f : PieceSetScreen.class.getDeclaredFields())
                    if (f.getType() == Modal.class) {
                        f.setAccessible(true);
                        return "open: " + ((Modal) f.get(s)).describe();
                    }
                return "none";
            });
            // The joint editor's Auto-fix button; answers the turn it chose ("loading" while the layout isn't ready).
            case "/autofix" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof JointEditorScreen s)) return "not the joint editor";
                var lm = JointEditorScreen.class.getDeclaredMethod("layout");
                lm.setAccessible(true);
                Object lay = lm.invoke(s);
                if (lay == null) return "loading";
                for (var m : JointEditorScreen.class.getDeclaredMethods())
                    if (m.getName().equals("autoFix") && m.getParameterCount() == 1) {
                        m.setAccessible(true);
                        m.invoke(s, lay);
                    }
                var tf = JointEditorScreen.class.getDeclaredField("turn");
                tf.setAccessible(true);
                return "ok turn=" + tf.get(s);
            });
            // The joint editor's chosen orientation ("turn=-1" auto, 4-7 mirrored) and whether its case lays out.
            case "/editorturn" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof JointEditorScreen s)) return "not the joint editor";
                var lm = JointEditorScreen.class.getDeclaredMethod("layout");
                lm.setAccessible(true);
                var tf = JointEditorScreen.class.getDeclaredField("turn");
                tf.setAccessible(true);
                int t = (int) tf.get(s);
                return "turn=" + (t < 0 ? -1 : com.volcanicmg.mccitybuilder.planner.PieceLayout.ordinal(t)) + " layout=" + (lm.invoke(s) != null);
            });
            // [simple|more]: the joint editor's mode, as its Advanced / Simple buttons set it; answers the mode.
            case "/jointmode" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof JointEditorScreen s)) return "not the joint editor";
                if (a.length > 0 && !a[0].isEmpty()) s.more = a[0].equals("more");
                return s.more ? "more" : "simple";
            });
            // The joint editor's case list as last drawn: "<mode>: label; *label (the shown case); ...".
            case "/jointcases" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof JointEditorScreen s)) return "not the joint editor";
                StringBuilder sb = new StringBuilder(s.more ? "more:" : "simple:");
                for (var c : s.jointEditorDraw.listed) sb.append(' ').append(c.role() == s.role && c.kase() == s.kase && c.faces() == s.faces ? "*" : "").append(s.caseLabel(c)).append(';');
                return sb.toString();
            });
            // <index> [yaw pitch zoom]: shows the joint editor's listed case <index>, seen from there; answers its label, piece and verdict.
            case "/jointcase" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof JointEditorScreen s)) return "not the joint editor";
                var cs = s.jointEditorDraw.listed;
                int i = Integer.parseInt(a[0]);
                if (i >= cs.size()) return "end";
                var c = cs.get(i);
                if (c.role() != s.role || c.kase() != s.kase || c.faces() != s.faces) s.select(c);
                if (a.length > 3) {
                    PieceView.yaw = Float.parseFloat(a[1]);
                    PieceView.pitch = Float.parseFloat(a[2]);
                    PieceView.zoom = Float.parseFloat(a[3]);
                }
                var lay = s.layout();
                return lay == null ? "loading" : s.caseLabel(c) + " | " + lay.jointPath() + " | " + s.verdicts(cs).get(c);
            });
            // <case 0 left | 1 right | 2 T>: the joint piece and rotation the open joint editor gives that case on auto: "path rotation".
            case "/jointturn" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof JointEditorScreen s)) return "not the joint editor";
                int k = Integer.parseInt(a[0]);
                for (var c : s.jointEditorDraw.listed) {
                    if (c.kase() != k) continue;
                    var lay = s.layout(c.role(), k, c.faces(), -1);
                    return lay == null ? "loading" : lay.jointPath().replace(' ', '_') + " " + PieceCatalog.rotation(lay.turn()).ordinal();
                }
                return "no such case";
            });
            // [<run> <shift> <depth> <dy> | reset <run>]: selects run <run> of the open joint editor and nudges it by the deltas (as its buttons / keys)
            // or presses Reset on it,
            // then answers every run: "out shift/depth dy=<dy> bad (unsaved overlap) chosen (saved overlap) *(overridden)".
            case "/jointnudge" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof JointEditorScreen s)) return "not the joint editor";
                var lay = s.layout();
                if (lay == null) return "loading";
                if (a.length == 2 && a[0].equals("reset")) {
                    s.reset(lay.runs().get(Math.min(Integer.parseInt(a[1]), lay.runs().size() - 1)));
                    lay = s.layout();
                    if (lay == null) return "loading";
                } else if (a.length >= 4) {
                    s.runSel = Math.min(Integer.parseInt(a[0]), lay.runs().size() - 1);
                    s.adjust(lay.runs().get(s.runSel), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                    lay = s.layout();
                }
                StringBuilder sb = new StringBuilder();
                for (var r : lay.runs())
                    sb.append(r.out()).append(' ').append(r.fit().shift()).append('/').append(r.fit().depth()).append(" dy=").append(r.fit().dy())
                            .append(r.bad() ? " bad" : "").append(r.chosen() ? " chosen" : "").append(r.overridden() ? " *" : "").append("; ");
                return sb.append("turn=").append(s.turn).append(s.turnPinned ? " pinned" : "").toString();
            });
            // The joint editor's Save button (Save closes the editor when everything saved).
            case "/jointsave" -> client(() -> {
                if (!(Minecraft.getInstance().screen instanceof JointEditorScreen s)) return "not the joint editor";
                var lay = s.layout();
                if (lay == null) return "loading";
                s.save(lay);
                return "ok";
            });
            // turn|mirror|show x z: the joint menu's Turn / Mirror on the planned joint at x z (show: nothing changed);
            // answers the stored per-joint orientation and the joint piece's orientation as laid out now.
            case "/jointorient" -> client(() -> {
                int[] c = {Integer.parseInt(a[1]), Integer.parseInt(a[2])};
                // The nearest segment end within 4 cells (a click snaps): the joint node the menu acts on.
                int best = 5;
                for (var l : PlanView.lines)
                    for (int[] e : l.ends()) {
                        int dd = Math.max(Math.abs(e[0] - Integer.parseInt(a[1])), Math.abs(e[1] - Integer.parseInt(a[2])));
                        if (dd < best) {
                            best = dd;
                            c = e.clone();
                        }
                    }
                LineEdit.selectedJoint = c;
                boolean ok = a[0].equals("show") || LineJointMenu.orientSelectedJoint(a[0].equals("mirror")) == null;
                var p = LineJointMenu.jointPieceAt(c);
                return (ok ? "ok" : "none") + " at=" + c[0] + "," + c[1] + " orient=" + ord(com.volcanicmg.mccitybuilder.planner.Plan.jointOrient(PlanView.jointTypes.get(com.volcanicmg.mccitybuilder.planner.Plan.cell(c[0], c[1]))))
                        + " piece=" + (p == null ? "none" : ord(p.turns()));
            });
            // Per planned segment: flip, direction and the RotationMirror ordinals its straights / gates are sent with.
            case "/lineturns" -> client(() -> {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++) {
                    var l = PlanView.lines.get(i);
                    sb.append(i).append(":flip=").append(l.flip()).append(",dir=")
                            .append(com.volcanicmg.mccitybuilder.planner.PieceLayout.dir(new int[]{l.x0(), l.z0()}, new int[]{l.x1(), l.z1()})).append(",rot=");
                    for (var p : PlanView.linePieces.get(i))
                        if (p.role() == com.volcanicmg.mccitybuilder.planner.PieceSets.Role.STRAIGHT || p.role() == com.volcanicmg.mccitybuilder.planner.PieceSets.Role.GATE)
                            sb.append(PieceCatalog.rotation(p.turns()).ordinal()).append('/');
                    sb.append(' ');
                }
                return sb.toString().trim();
            });
            // Route mode: (no args) its state; on | off; at x z (a click on that column's ground); accept | another | cancel | undo; lines (the planned roads).
            case "/route" -> client(() -> {
                if (a.length == 0) return RouteView.describe();
                switch (a[0]) {
                    case "on", "off" -> {
                        if (RouteView.on != a[0].equals("on")) RouteView.toggle();
                        PlannerScreen.routeTip = false;
                    }
                    case "at" -> {
                        int x = Integer.parseInt(a[1]), z = Integer.parseInt(a[2]), y = LineView.groundY(x, z);
                        var hit = new net.minecraft.world.phys.BlockHitResult(new net.minecraft.world.phys.Vec3(x + 0.5, y, z + 0.5), net.minecraft.core.Direction.UP,
                                new net.minecraft.core.BlockPos(x, y - 1, z), false);
                        if (!RouteView.click(hit)) return "ignored " + RouteView.describe();
                    }
                    case "accept" -> {
                        if (!RouteView.accept()) return "refused flash=" + LineView.flash + " " + RouteView.describe();
                    }
                    case "another" -> RouteView.another();
                    case "cancel" -> RouteView.back();
                    case "undo" -> LineUndo.undo();
                    case "height" -> LineView.heightMode = Integer.parseInt(a[1]);
                    // The preview's pieces (ys) or the planned roads' pieces (planys) as sorted "x,y,z" anchors.
                    case "ys", "planys" -> {
                        java.util.List<String> out = new java.util.ArrayList<>();
                        if (a[0].equals("ys")) for (var p : LineView.live) out.add(p.anchor().getX() + "," + p.anchor().getY() + "," + p.anchor().getZ());
                        else
                            for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++)
                                if (PlanView.lines.get(i).tool().equals("road") && !PlanView.lines.get(i).built())
                                    for (var p : PlanView.linePieces.get(i)) out.add(p.anchor().getX() + "," + p.anchor().getY() + "," + p.anchor().getZ());
                        java.util.Collections.sort(out);
                        return String.join(" ", out);
                    }
                    // walls: the planned (unbuilt) wall segments; flag <x> <z>: the search's flag at a cell
                    case "walls" -> {
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < PlanView.lines.size(); i++) {
                            var l = PlanView.lines.get(i);
                            if (!l.tool().equals("road") && !l.built()) sb.append(l.x0()).append(',').append(l.z0()).append('>').append(l.x1()).append(',').append(l.z1()).append(" pieces=")
                                    .append(i < PlanView.linePieces.size() ? PlanView.linePieces.get(i).size() : -1).append(' ');
                        }
                        return sb.toString().trim();
                    }
                    // huts: what route ends are pulled out of, one per line "x0 z0 x1 z1 front door" (front 0 east .. 3 north, -1 unknown)
                    case "huts" -> {
                        StringBuilder sb = new StringBuilder();
                        for (int[] b : RouteView.obstacles()) sb.append(b[0]).append(' ').append(b[1]).append(' ').append(b[2]).append(' ').append(b[3]).append(' ')
                                .append(b[4]).append(' ').append(b[5]).append('\n');
                        return sb.toString();
                    }
                    // claimed <x> <z>: whether that cell is inside the colony's claims
                    case "claimed" -> {
                        int x = Integer.parseInt(a[1]), z = Integer.parseInt(a[2]);
                        return String.valueOf(com.volcanicmg.mccitybuilder.planner.ColonyGeometry.footprintClaimed(x, z, x, z, Planner.claimed()));
                    }
                    // covered <x> <z>: whether a planned road piece covers that cell or one next to it
                    case "covered" -> {
                        int x = Integer.parseInt(a[1]), z = Integer.parseInt(a[2]);
                        for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size(); i++)
                            if (PlanView.lines.get(i).tool().equals("road"))
                                for (var p : PlanView.linePieces.get(i))
                                    if (x >= p.box()[0] - 1 && x <= p.box()[2] + 1 && z >= p.box()[1] - 1 && z <= p.box()[3] + 1) return "true";
                        return "false";
                    }
                    // half: the road's half width the shown route was searched with (what an end pulled out of a hut keeps clear of, plus 1)
                    case "half" -> {
                        var pf = RouteView.class.getDeclaredField("params");
                        pf.setAccessible(true);
                        Object pr = pf.get(null);
                        return pr == null ? "none" : String.valueOf(pr.getClass().getMethod("half").invoke(pr));
                    }
                    case "flag" -> {
                        return String.valueOf(RouteView.flagAt(Integer.parseInt(a[1]), Integer.parseInt(a[2])));
                    }
                    case "lines" -> {
                        StringBuilder sb = new StringBuilder();
                        for (var l : PlanView.lines) if (l.tool().equals("road")) sb.append(l.x0()).append(',').append(l.z0()).append('>').append(l.x1()).append(',').append(l.z1()).append(' ');
                        return sb.toString().trim();
                    }
                    default -> {
                        return "usage: route [on|off|at x z|accept|another|cancel|undo|lines|height n|ys|planys]";
                    }
                }
                return RouteView.describe();
            });
            // [from]: the planned road segments from index `from` (default 0), checked against the layout's own rules: "lines=n pieces=n offline=n stick=n uncovered=n reported=n" (reported: the layout's own uncovered-cell count) then one line per issue
            // (reported: the layout's own count of cells it left uncovered; offline: a straight's box not centred on its line; stick: a straight end wider than the joint box it meets; uncovered: line cells no road piece covers).
            case "/routecheck" -> client(() -> routeCheck(a.length > 0 ? Integer.parseInt(a[0]) : 0));
            // The piece sets read from disk again (after a file was put into / taken out of mccitybuilder/piecesets), the plan laid out again.
            case "/reloadsets" -> client(() -> {
                PieceCatalog.overrides.clear();
                PieceCatalogSetup.setups.clear();
                PieceCatalogSetup.drafts.clear();
                PieceCatalogSetup.setupVersion++;
                com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.clearCache();
                PlanLines.linesChanged();
                return "ok";
            });
            // The 3D view of the open set-up / joint editor screen: "rect x y w h" or none; "drag dx dy" presses in its middle and drags by that much, releases, then scrolls one notch (zoom).
            case "/viewdrag" -> client(() -> viewDrag(a));
            // road|wall [gate] x,z x,z ...: a chain dropped through those cells by LineView.dropRoute (the same code as Accept of a route / a drop); "gate" makes the first segment a gate.
            case "/drawline" -> client(() -> {
                if (!Planner.active()) return "planner is off";
                if (!a[0].equals(LineView.tool) || !LineView.active()) LineView.use(a[0]);
                boolean g = a.length > 1 && a[1].equals("gate");
                java.util.List<int[]> pts = new java.util.ArrayList<>();
                for (int i = g ? 2 : 1; i < a.length; i++) {
                    String[] c = a[i].split(",");
                    pts.add(new int[]{Integer.parseInt(c[0]), Integer.parseInt(c[1])});
                }
                LineView.gate = g;
                boolean ok = LineView.dropRoute(pts, com.volcanicmg.mccitybuilder.planner.Plan.NO_BASE);
                LineView.gate = false;
                return (ok ? "ok" : "refused flash=" + LineView.flash) + " lines=" + PlanView.lines.size();
            });
            // Per planned segment: its pieces and the red ones (box x0,z0..x1,z1); "none" = no red outline anywhere.
            case "/badpieces" -> client(() -> {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < PlanView.lines.size() && i < PlanView.linePieces.size() && i < PlanView.pieceBad.size(); i++) {
                    var l = PlanView.lines.get(i);
                    int bad = 0;
                    StringBuilder bs = new StringBuilder();
                    for (int k = 0; k < PlanView.linePieces.get(i).size() && k < PlanView.pieceBad.get(i).size(); k++)
                        if (PlanView.pieceBad.get(i).get(k)) {
                            bad++;
                            int[] bx = PlanView.linePieces.get(i).get(k).box();
                            bs.append(" [").append(bx[0]).append(',').append(bx[1]).append("..").append(bx[2]).append(',').append(bx[3]).append(']');
                        }
                    if (bad > 0) sb.append(l.tool()).append(' ').append(l.x0()).append(',').append(l.z0()).append('>').append(l.x1()).append(',').append(l.z1())
                            .append(" bad=").append(bad).append('/').append(PlanView.linePieces.get(i).size()).append(bs).append('\n');
                }
                return sb.length() == 0 ? "none" : sb.toString();
            });
            // i: the planned segment i's pieces as "path x y z rot" (rot = the /deco rotation index), to place a missed one again with /deco.
            case "/pieces" -> client(() -> {
                StringBuilder sb = new StringBuilder();
                for (var p : PlanView.linePieces.get(Integer.parseInt(a[0])))
                    sb.append(p.path().replace(' ', '_')).append(' ').append(p.anchor().getX()).append(' ').append(p.anchor().getY()).append(' ').append(p.anchor().getZ())
                            .append(' ').append(PieceCatalog.rotation(p.turns()).ordinal()).append(" box=").append(java.util.Arrays.toString(p.box()).replace(" ", "")).append('\n');
                return sb.toString();
            });
            // <line>: per piece of that segment "<index> <role> level=<ground level> y0=<blueprint bottom> box=x0,z0,x1,z1 <path>" (joint pieces' role CORNER / TEE / ...).
            case "/pieceinfo" -> client(() -> {
                StringBuilder sb = new StringBuilder();
                var ps = PlanView.linePieces.get(Integer.parseInt(a[0]));
                for (int i = 0; i < ps.size(); i++) {
                    var p = ps.get(i);
                    sb.append(i).append(' ').append(p.role()).append(" level=").append(p.level()).append(" y0=").append(p.y0()).append(" box=")
                            .append(p.box()[0]).append(',').append(p.box()[1]).append(',').append(p.box()[2]).append(',').append(p.box()[3]).append(' ').append(p.path().replace(' ', '_')).append('\n');
                }
                return sb.toString();
            });
            // <line> <index> [x0 z0 x1 z1]: the piece's blueprint against the world (the server's), only its real blocks (no air, no
            // substitution), optionally only those within the box: "cells=<n> match=<blocks the world has the same>".
            case "/piececheck" -> client(() -> {
                var p = PlanView.linePieces.get(Integer.parseInt(a[0])).get(Integer.parseInt(a[1]));
                var bp = PieceCatalog.rotated(PlanView.lines.get(Integer.parseInt(a[0])).pack(), p.path(), p.turns());
                if (bp == null) return "loading";
                int[] f = a.length >= 6 ? new int[]{Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]), Integer.parseInt(a[5])} : null;
                var server = Minecraft.getInstance().getSingleplayerServer();
                if (server == null) return "no server";
                return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    var level = server.getLevel(Minecraft.getInstance().player.level().dimension());
                    int n = 0, m = 0;
                    for (int y = 0; y < bp.getSizeY(); y++)
                        for (int z = 0; z < bp.getSizeZ(); z++)
                            for (int x = 0; x < bp.getSizeX(); x++) {
                                BlockState st = bp.getBlockState(new BlockPos(x, y, z));
                                if (st.isAir() || st.getBlock() == com.ldtteam.structurize.blocks.ModBlocks.blockSubstitution.get()) continue;
                                int wx = p.box()[0] + x, wz = p.box()[1] + z;
                                if (f != null && (wx < f[0] || wx > f[2] || wz < f[1] || wz > f[3])) continue;
                                n++;
                                if (level.getBlockState(new BlockPos(wx, p.y0() + y, wz)).getBlock() == st.getBlock()) m++;
                            }
                    return "cells=" + n + " match=" + m;
                }, server).get(20, java.util.concurrent.TimeUnit.SECONDS);
            });
            // x0 z0 x1 z1: removes that planned (unbuilt) segment from the plan; answers the segment count.
            case "/removeline" -> client(() -> {
                int[] v = {Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3])};
                var ls = new java.util.ArrayList<>(PlanView.lines);
                // "take": a built one is taken down on the server too (its blocks and records go); like Remove, it leaves the plan once the server accepts.
                if (a.length > 4 && a[4].equals("take"))
                    for (var l : ls) if (l.built() && l.x0() == v[0] && l.z0() == v[1] && l.x1() == v[2] && l.z1() == v[3] && !PlanBatches.removing(l)) PlanLines.sendRemoval(l);
                ls.removeIf(l -> !l.built() && l.x0() == v[0] && l.z0() == v[1] && l.x1() == v[2] && l.z1() == v[3]);
                PlanLines.setLines(ls);
                PlanLines.linesChanged();
                return "lines=" + PlanView.lines.size();
            });
            // x0 z0 x1 z1: a built road segment of a pack the server doesn't have, one piece (its removal is refused: not_piece); "clear" drops them again.
            case "/fakebuilt" -> client(() -> {
                var ls = new java.util.ArrayList<>(PlanView.lines);
                ls.removeIf(l -> l.pack().equals("no such pack"));
                if (!a[0].equals("clear")) {
                    int[] v = {Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3])};
                    var l = new com.volcanicmg.mccitybuilder.planner.Plan.Line("road", v[0], v[1], v[2], v[3], "no such pack", "road:x", 1, 0, false, false).asBuilt();
                    ls.add(l);
                    PlanView.builtPieces.put(com.volcanicmg.mccitybuilder.planner.PlanBuilt.lineKey(v[0], v[1], v[2], v[3]), java.util.List.of(new com.volcanicmg.mccitybuilder.planner.Plan.BuiltPiece(v[0], v[1], v[2], v[3],
                            "infrastructure/roads/x.blueprint", 0, v[0], 70, v[1], v[0], v[1], v[0] + 2, v[1] + 2, "STRAIGHT")));
                    PlanView.builtVersion++;
                }
                PlanLines.setLines(ls);
                return "lines=" + PlanView.lines.size();
            });
            // Drops every built segment and its pieces from the plan (a lost plan), leaving the world and the server's records; answers the segment count.
            case "/forgetbuilt" -> client(() -> {
                var ls = new java.util.ArrayList<>(PlanView.lines);
                ls.removeIf(com.volcanicmg.mccitybuilder.planner.Plan.Line::built);
                PlanView.builtPieces.clear();
                PlanView.builtVersion++;
                PlanAdopt.reset();
                PlanLines.setLines(ls);
                PlanLines.flushSave();
                return "lines=" + PlanView.lines.size();
            });
            // R: grades the land outside the flat pad (x/z -90..59, surface 69) into the natural terrain over R blocks (smoothstep), so the pad's border has no step.
            case "/blend" -> server(() -> Showcase.blend(Integer.parseInt(a[0])));
            // R seed: second, noisy grading pass over the same border (run after blend).
            case "/smooth" -> server(() -> Showcase.smooth(Integer.parseInt(a[0]), Long.parseLong(a[1])));
            // x0 z0 x1 z1: clears flowers / grass / ferns at walking level (y 70) in that box.
            case "/clearplants" -> server(() -> Showcase.clearPlants(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3])));
            // seed: low random mounds (+1) in open grass, then random clustered flowers, short / tall grass and ferns on the pad.
            case "/scatter" -> server(() -> Showcase.scatter(Long.parseLong(a[0])));
            // x y z level: the planner's Upgrade request for the building at x y z (creative Instant).
            case "/upgrade" -> client(() -> {
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(new com.volcanicmg.mccitybuilder.server.InstantBuild.Request(com.volcanicmg.mccitybuilder.server.InstantBuild.UPGRADE,
                        new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2])), Integer.parseInt(a[3]), "", "", com.ldtteam.structurize.api.RotationMirror.NONE));
                return "ok";
            });
            // The tool's Clear (armed, then confirmed); answers the planned segment count.
            // x0 z0 x1 z1: removes cut-off trees (orphan leaves, floating logs) in that box.
            case "/orphans" -> server(() -> Showcase.orphans(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3])));
            // off|on: hides the drawn colony border (the amber ribbon) for gallery shots: a daemon thread empties it between the planner's claim syncs.
            case "/border" -> client(() -> {
                borderHidden = a.length > 0 && a[0].equals("off");
                if (borderHidden && borderThread == null) {
                    borderThread = new Thread(() -> {
                        while (true) {
                            if (borderHidden) PlannerBorder.border = java.util.List.of();
                            try {
                                Thread.sleep(20);
                            } catch (InterruptedException e) {
                                return;
                            }
                        }
                    }, "border-hider");
                    borderThread.setDaemon(true);
                    borderThread.start();
                }
                return "hidden=" + borderHidden;
            });
            case "/clearlines" -> client(() -> {
                LineActions.clearTool();
                LineActions.clearTool();
                return "lines=" + PlanView.lines.size();
            });
            case "/screenshot" -> client(() -> shot(a.length > 0 ? a[0] : "shot"));
            case "/blocks" -> blocks(a);
            // x y z item count [item count ...]: items into the colony building at x y z (its own and its racks' inventories).
            case "/stock" -> server(() -> {
                BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByPosFromWorld(level, at);
                var b = c == null ? null : c.getServerBuildingManager().getBuilding(at);
                if (b == null) return "no building";
                var h = b.getItemHandlerCap();
                StringBuilder sb = new StringBuilder();
                for (int i = 3; i + 1 < a.length; i += 2) {
                    // An item with components, as /give takes it: minecraft:netherite_pickaxe[enchantments={levels:{efficiency:5}}].
                    var parsed = new net.minecraft.commands.arguments.item.ItemParser(level.registryAccess()).parse(new com.mojang.brigadier.StringReader(a[i]));
                    var stack = new net.minecraft.commands.arguments.item.ItemInput(parsed.item(), parsed.components()).createItemStack(Integer.parseInt(a[i + 1]), false);
                    var left = net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(h, stack, false);
                    sb.append(a[i]).append(" left ").append(left.getCount()).append('\n');
                }
                return sb.toString();
            });
            // x y z: hires the first unemployed citizen of the colony into the building at x y z (test colonies have idle citizens that never took a job).
            case "/hire" -> server(() -> {
                BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByPosFromWorld(level, at);
                var b = c == null ? null : c.getServerBuildingManager().getBuilding(at);
                if (b == null) return "no building";
                for (var cd : c.getCitizenManager().getCitizens())
                    if (cd.getWorkBuilding() == null) {
                        var m = b.getFirstModuleOccurance(com.minecolonies.api.colony.buildings.modules.IAssignsCitizen.class);
                        return m != null && m.assignCitizen(cd) ? "hired " + cd.getName() : "could not assign";
                    }
                return "no idle citizen";
            });
            // x y z item: each builder container (position, block entity, count of the item) and each builder's inventory, as WarehouseStock counts them.
            case "/buildercount" -> server(() -> {
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByPosFromWorld(level, new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2])));
                if (c == null) return "no colony";
                var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(a[3]));
                StringBuilder sb = new StringBuilder();
                java.util.function.ToIntFunction<net.neoforged.neoforge.items.IItemHandler> n = h -> {
                    int t = 0;
                    for (int i = 0; i < h.getSlots(); i++) if (h.getStackInSlot(i).is(item)) t += h.getStackInSlot(i).getCount();
                    return t;
                };
                for (var b : c.getServerBuildingManager().getBuildings().values()) {
                    if (b.getBuildingType() != com.minecolonies.api.colony.buildings.ModBuildings.builder.get()) continue;
                    sb.append("hut ").append(b.getID().toShortString()).append(" containers=").append(b.getContainers().size()).append('\n');
                    for (var pos : b.getContainers()) {
                        var h = com.volcanicmg.mccitybuilder.server.WarehouseStock.inventoryAt(level, pos);
                        sb.append("  ").append(pos.toShortString()).append(' ').append(level.getBlockState(pos).getBlock().getDescriptionId()).append(" slots=").append(h == null ? "-" : h.getSlots())
                                .append(" count=").append(h == null ? 0 : n.applyAsInt(h)).append('\n');
                    }
                    for (var cd : b.getAllAssignedCitizen()) sb.append("  citizen ").append(cd.getId()).append(" count=").append(n.applyAsInt(cd.getInventory())).append('\n');
                }
                return sb.toString() + "counted=" + com.volcanicmg.mccitybuilder.server.WarehouseStock.countBuildersFor(c, level).getOrDefault(a[3], 0);
            });
            // x y z item count: items into the inventory of the first citizen assigned to the colony building at x y z (a builder's own stock).
            case "/citizenstock" -> server(() -> {
                BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByPosFromWorld(level, at);
                var b = c == null ? null : c.getServerBuildingManager().getBuilding(at);
                if (b == null) return "no building";
                var it = b.getAllAssignedCitizen().iterator();
                if (!it.hasNext()) return "no citizen";
                var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(a[3]));
                var left = net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(it.next().getInventory(), new net.minecraft.world.item.ItemStack(item, Integer.parseInt(a[4])), false);
                return "left " + left.getCount();
            });
            // x y z item count: items into the block's own item handler (a rack, a chest); "count" reads it instead.
            case "/put" -> server(() -> {
                BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var h = level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK, at, null);
                if (h == null) return "no item handler";
                if (a.length > 4) {
                    var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.parse(a[3]));
                    var left = net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(h, new net.minecraft.world.item.ItemStack(item, Integer.parseInt(a[4])), false);
                    return "left " + left.getCount();
                }
                java.util.Map<String, Integer> n = new java.util.TreeMap<>();
                for (int i = 0; i < h.getSlots(); i++)
                    if (!h.getStackInSlot(i).isEmpty()) n.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(h.getStackInSlot(i).getItem()).toString(), h.getStackInSlot(i).getCount(), Integer::sum);
                return n.toString();
            });
            // x y z [fill]: the open requests of a building's workers; "fill" puts each requested stack (exact item and
            // components, full count) into the building's inventory.
            case "/requests" -> server(() -> {
                BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByPosFromWorld(level, at);
                var b = c == null ? null : c.getServerBuildingManager().getBuilding(at);
                if (b == null) return "no building";
                boolean fill = a.length > 3 && a[3].equals("fill");
                StringBuilder sb = new StringBuilder();
                java.util.List<Integer> ids = new java.util.ArrayList<>(java.util.List.of(-1));
                for (var cit : c.getCitizenManager().getCitizens()) if (cit.getWorkBuilding() == b) ids.add(cit.getId());
                for (int id : ids)
                    for (var rq : b.getOpenRequests(id)) {
                        var req = rq.getRequest();
                        sb.append(id).append(": ").append(req.getClass().getSimpleName()).append(' ').append(rq.getState()).append(' ');
                        if (req instanceof com.minecolonies.api.colony.requestsystem.requestable.Stack st) {
                            sb.append(st.getStack().getCount() > 0 ? st.getStack().getItem() : "?").append(" x").append(st.getCount());
                            if (fill) {
                                var give = st.getStack().copyWithCount(st.getCount());
                                var left = net.neoforged.neoforge.items.ItemHandlerHelper.insertItemStacked(b.getItemHandlerCap(), give, false);
                                sb.append(" filled, left ").append(left.getCount());
                            }
                        } else if (req instanceof com.minecolonies.api.colony.requestsystem.requestable.IDeliverable d) {
                            sb.append("count ").append(d.getCount());
                        }
                        sb.append(" | ").append(rq.getShortDisplayString().getString()).append('\n');
                    }
                return sb.toString();
            });
            // x y z: every worker of that building at the top of every skill (99) and full saturation.
            case "/maxworkers" -> server(() -> {
                BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByPosFromWorld(level, at);
                var b = c == null ? null : c.getServerBuildingManager().getBuilding(at);
                if (b == null) return "no building";
                StringBuilder sb = new StringBuilder();
                for (var cit : c.getCitizenManager().getCitizens()) {
                    if (cit.getWorkBuilding() != b) continue;
                    var sk = cit.getCitizenSkillHandler();
                    for (var skill : com.minecolonies.api.entity.citizen.Skill.values()) sk.incrementLevel(skill, Math.max(0, 99 - sk.getLevel(skill)));
                    cit.setSaturation(com.minecolonies.api.colony.ICitizenData.MAX_SATURATION);
                    cit.markDirty(0);
                    sb.append(cit.getName()).append(' ').append(sk.getLevel(com.minecolonies.api.entity.citizen.Skill.Adaptability)).append('/')
                            .append(sk.getLevel(com.minecolonies.api.entity.citizen.Skill.Athletics)).append('\n');
                }
                return sb.toString();
            });
            // The colonies' work orders: id, type, location, path, claimed by. "claim <id> <x y z>" hands one to a builder.
            case "/orders" -> server(() -> {
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                StringBuilder sb = new StringBuilder();
                for (var c : com.minecolonies.api.colony.IColonyManager.getInstance().getAllColonies())
                    for (var o : c.getWorkManager().getWorkOrders().values()) {
                        if (a.length >= 5 && a[0].equals("claim") && o.getID() == Integer.parseInt(a[1])) {
                            o.setClaimedBy(new BlockPos(Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4])));
                            c.getWorkManager().setDirty(true);
                        }
                        sb.append(o.getID()).append(' ').append(o.getWorkOrderType()).append(' ').append(o.getLocation().toShortString()).append(' ')
                                .append(o.getStructurePath()).append(" claimed=").append(o.isClaimed() ? o.getClaimedBy().toShortString() : "-")
                                .append(" name=").append(o.getDisplayName().getString().replace(' ', '_')).append('\n');
                    }
                return sb.toString();
            });
            // Fill gaps as the F key does it: the hint it leaves (key, argument) and, per line left open, why.
            case "/fillgaps" -> client(() -> {
                boolean any = LineActions.fillGaps();
                return "any=" + any + " flash=" + LineView.flash + " arg=" + LineView.flashArg + " why=" + PieceCatalog.fillWhy + " lineShort=" + PlanView.lineShort;
            });
            // <id> clear|full|cancel|start|unstart: stands in for a builder on a decoration BUILD order. clear = its CLEAR stage (every
            // non-air block that differs from the blueprint, placeholders left, taken out: a builder stopped there leaves
            // that); full = clear, then every blueprint block placed and the order finished (removed, as complete() does);
            // cancel = the order removed as the queue's cancel does. Answers the order's name, or "no order".
            case "/orderrun" -> server(() -> {
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                int id = Integer.parseInt(a[0]);
                for (var c : com.minecolonies.api.colony.IColonyManager.getInstance().getAllColonies()) {
                    var o = c.getWorkManager().getWorkOrder(id);
                    if (o == null) continue;
                    String name = o.getDisplayName().getString();
                    // start / unstart: marks the order cleared (what a builder's first stage does), so City Builder sees it begun.
                    if (a[1].equals("start") || a[1].equals("unstart")) {
                        ((com.minecolonies.core.colony.workorders.AbstractWorkOrder) o).setCleared(a[1].equals("start"));
                        return name + " " + a[1] + "ed";
                    }
                    if (!a[1].equals("cancel")) {
                        var raw = com.ldtteam.structurize.storage.StructurePacks.getBlueprint(o.getStructurePack(), o.getStructurePath(), level.registryAccess());
                        if (raw == null) return "no blueprint";
                        var bp = com.ldtteam.structurize.blueprints.v1.BlueprintUtil.readBlueprintFromNBT(
                                com.ldtteam.structurize.blueprints.v1.BlueprintUtil.writeBlueprintToNBT(raw).copy(), level.registryAccess());
                        bp.setRotationMirror(o.getRotationMirror(), level);
                        BlockPos origin = o.getLocation().subtract(bp.getPrimaryBlockOffset());
                        short[][][] st = bp.getStructure();
                        var pal = bp.getPalette();
                        int cleared = 0, placed = 0;
                        for (int pass = 0; pass < (a[1].equals("full") ? 2 : 1); pass++)
                            for (int y = pass == 0 ? bp.getSizeY() - 1 : 0; pass == 0 ? y >= 0 : y < bp.getSizeY(); y += pass == 0 ? -1 : 1)
                                for (int z = 0; z < bp.getSizeZ(); z++)
                                    for (int x = 0; x < bp.getSizeX(); x++) {
                                        var want = pal[st[y][z][x]];
                                        String n = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(want.getBlock()).getPath();
                                        if (n.contains("substitution") || n.contains("waypoint")) continue;
                                        BlockPos w = origin.offset(x, y, z);
                                        var have = level.getBlockState(w);
                                        if (pass == 0 && !have.isAir() && !have.equals(want)) {
                                            level.setBlock(w, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
                                            cleared++;
                                        } else if (pass == 1 && !have.equals(want)) {
                                            level.setBlock(w, want, 3);
                                            placed++;
                                        }
                                    }
                        if (a[1].equals("clear")) return name + " cleared " + cleared;
                        c.getWorkManager().removeWorkOrder(id);
                        return name + " built, cleared " + cleared + " placed " + placed;
                    }
                    c.getWorkManager().removeWorkOrder(id);
                    return name + " cancelled";
                }
                return "no order";
            });
            // x y z: a building's container contents (item:count, merged), for move checks.
            case "/contents" -> server(() -> {
                BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByPosFromWorld(level, at);
                var b = c == null ? null : c.getServerBuildingManager().getBuilding(at);
                if (b == null) return "no building";
                java.util.Map<String, Integer> n = new java.util.TreeMap<>();
                for (var h : b.getHandlers())
                    for (int i = 0; i < h.getSlots(); i++) {
                        var st = h.getStackInSlot(i);
                        if (!st.isEmpty()) n.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).toString(), st.getCount(), Integer::sum);
                    }
                return n.toString() + " containers=" + b.getContainers().size();
            });
            // The player's colony's buildings (server side): position, type, level, pack, path, rotation, corners.
            case "/buildings" -> {
                var server = Minecraft.getInstance().getSingleplayerServer();
                yield server.submit(() -> {
                    StringBuilder sb = new StringBuilder();
                    for (var c : com.minecolonies.api.colony.IColonyManager.getInstance().getAllColonies())
                        for (var b : c.getServerBuildingManager().getBuildings().values()) {
                            var te = b.getTileEntity();
                            sb.append(b.getID().toShortString()).append(' ').append(b.getBuildingType().getRegistryName()).append(" lv").append(b.getBuildingLevel())
                                    .append(" pack=").append(b.getStructurePack()).append(" path=").append(b.getBlueprintPath())
                                    .append(" rot=").append(te == null ? "?" : te.getRotationMirror()).append(" brot=").append(b.getRotationMirror())
                                    .append(" corners=").append(b.getCorners() == null ? "-" : b.getCorners().getA().toShortString() + ".." + b.getCorners().getB().toShortString()).append('\n');
                        }
                    return sb.toString();
                }).get();
            }
            // <mode> <pack (spaces as _)> <path> <x y z> <rot>: an InstantBuild request as the planner sends it.
            // ... [level] [from x y z] [fromRot]: also a hut's level, a move's source.
            case "/deco" -> client(() -> {
                BlockPos from = a.length > 10 ? new BlockPos(Integer.parseInt(a[8]), Integer.parseInt(a[9]), Integer.parseInt(a[10])) : BlockPos.ZERO;
                var rms = com.ldtteam.structurize.api.RotationMirror.values();
                net.neoforged.neoforge.network.PacketDistributor.sendToServer(new com.volcanicmg.mccitybuilder.server.InstantBuild.Request(Integer.parseInt(a[0]),
                        new BlockPos(Integer.parseInt(a[3]), Integer.parseInt(a[4]), Integer.parseInt(a[5])), a.length > 7 ? Integer.parseInt(a[7]) : 0, a[1].replace('_', ' '), a[2],
                        rms[Integer.parseInt(a[6])], 0, from, a.length > 11 ? rms[Integer.parseInt(a[11])] : com.ldtteam.structurize.api.RotationMirror.NONE));
                return "ok";
            });
            // yaw pitch zoom: the 3D views held still at that view (dragging stops the turning); "free" lets go.
            case "/view" -> client(() -> {
                if (a[0].equals("free")) PieceView.dragging = false;
                else {
                    PieceView.yaw = Float.parseFloat(a[0]);
                    PieceView.pitch = Float.parseFloat(a[1]);
                    PieceView.zoom = Float.parseFloat(a[2]);
                    PieceView.dragging = true;
                }
                return "ok";
            });
            // Multiplayer checks from the client's side: its colony view, its known decorations / others' pieces, its chat.
            case "/cview" -> client(() -> {
                var c = Planner.colony();
                if (c == null) return "no colony (planner closed?)";
                StringBuilder sb = new StringBuilder();
                for (var b : c.getClientBuildingManager().getBuildings().values())
                    sb.append("B ").append(b.getPosition().toShortString()).append(' ').append(b.getBuildingType().getRegistryName()).append(" lv").append(b.getBuildingLevel()).append('\n');
                for (var o : c.getWorkOrders())
                    sb.append("O ").append(o.getID()).append(' ').append(o.getWorkOrderType()).append(' ').append(o.getLocation().toShortString()).append(' ').append(o.getStructurePath()).append('\n');
                for (var d : PlannerDecos.decos()) sb.append(d.piece() ? "P " : "D ").append(d.pack()).append(' ').append(d.path()).append(' ').append(d.pos().toShortString()).append(" rot=").append(d.rot()).append('\n');
                sb.append("otherPlaced=").append(PlanView.otherPlaced.size()).append(" lines=").append(PlanView.lines.size()).append('\n');
                return sb.toString();
            });
            // Shared ghosts and plans: what this client knows of mates' (and what it last sent).
            case "/others" -> client(Others::dump);
            case "/far" -> client(FarBuildings::dump);
            // Leave the server the way the pause menu does (same JVM, so client caches carry over to the next join).
            case "/disconnect" -> client(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) mc.level.disconnect();
                mc.disconnect(new net.minecraft.client.gui.screens.TitleScreen());
                return "ok";
            });
            // x y z name: founds a colony at that block through MineColonies' own API (the town hall itself is then placed with the planner).
            case "/foundcolony" -> server(() -> {
                var server = Minecraft.getInstance().getSingleplayerServer();
                var sp = server.getPlayerList().getPlayers().get(0);
                var level = sp.serverLevel();
                var pos = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().createColony(level, pos, sp, a.length > 3 ? a[3] : "Showcase", "Colonial");
                return "colony=" + (c == null ? "none" : c.getID() + " " + c.getName());
            });
            // name seed: leaves the world and creates a fresh creative one (normal terrain, cheats on) in this game dir's saves, then opens it.
            case "/createworld" -> client(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) mc.level.disconnect();
                mc.disconnect(new net.minecraft.client.gui.screens.TitleScreen());
                var settings = new net.minecraft.world.level.LevelSettings(a[0], net.minecraft.world.level.GameType.CREATIVE, false, net.minecraft.world.Difficulty.NORMAL, true,
                        new net.minecraft.world.level.GameRules(), net.minecraft.world.level.WorldDataConfiguration.DEFAULT);
                mc.createWorldOpenFlows().createFreshLevel(a[0], settings, new net.minecraft.world.level.levelgen.WorldOptions(Long.parseLong(a[1]), true, false),
                        net.minecraft.world.level.levelgen.presets.WorldPresets::createNormalWorldDimensions, new net.minecraft.client.gui.screens.TitleScreen());
                return "creating " + a[0];
            });
            // name: opens an existing world of this game dir's saves.
            case "/openworld" -> client(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) mc.level.disconnect();
                mc.disconnect(new net.minecraft.client.gui.screens.TitleScreen());
                mc.createWorldOpenFlows().openWorld(a[0], () -> {
                });
                return "opening " + a[0];
            });
            // host:port: join a server as the multiplayer screen does.
            case "/connect" -> client(() -> {
                Minecraft mc = Minecraft.getInstance();
                net.minecraft.client.gui.screens.ConnectScreen.startConnecting(new net.minecraft.client.gui.screens.TitleScreen(), mc,
                        net.minecraft.client.multiplayer.resolver.ServerAddress.parseString(a[0]),
                        new net.minecraft.client.multiplayer.ServerData("test", a[0], net.minecraft.client.multiplayer.ServerData.Type.OTHER), false, null);
                return "ok";
            });
            // The plan as loaded on this client: entries and lines.
            // (nothing)|open|close|all|roads|huts|refresh|mode <BUILDERS|BUILDERS_FREE|INSTANT>: the Materials state (totals, rows, stock), or its panel / tab / a stock request / the creative build mode.
            case "/materials" -> client(() -> {
                if (a.length > 0) switch (a[0]) {
                    case "open" -> MaterialsView.open = true;
                    case "close" -> MaterialsView.open = false;
                    case "all", "roads", "huts" -> MaterialsView.tab = com.volcanicmg.mccitybuilder.planner.Materials.Tab.valueOf(a[0].toUpperCase());
                    case "refresh" -> MaterialsView.forceRefresh();
                    case "mode" -> com.volcanicmg.mccitybuilder.Config.BUILD_MODE.set(com.volcanicmg.mccitybuilder.Config.BuildMode.valueOf(a[1]));
                    default -> {
                        return "usage: materials [open|close|all|roads|huts|refresh|mode X]";
                    }
                }
                StringBuilder sb = new StringBuilder(MaterialsView.dump());
                for (var r : MaterialsView.view(MaterialsView.tab).rows()) {
                    var h = MaterialsView.have(r.item());
                    sb.append('\n').append(r.item()).append(" need=").append(r.need()).append(" have=").append(r.have()).append(" missing=").append(r.missing())
                            .append(" you=").append(h.you()).append(" wh=").append(h.warehouse()).append(" bu=").append(h.builders())
                            .append(" bd=[").append(com.volcanicmg.mccitybuilder.planner.Materials.breakdown(net.minecraft.network.chat.Component.translatable("mccitybuilder.materials.breakdown").getString(), h)).append(']');
                }
                return sb.toString();
            });
            // whole|piece delta: Shift / Ctrl + wheel on the hovered planned segment (move the mouse over it first), as the wheel does; the answer is the state after.
            case "/step" -> client(() -> {
                boolean used = LineWheel.scrollStep(Double.parseDouble(a[1]), a[0].equals("whole"));
                return "used=" + used + " " + stepState();
            });
            case "/stepstate" -> client(DevBridge::stepState);
            // x z: the first free y above the ground at a column (where a hut's block would sit), "none" when not loaded.
            case "/ground" -> client(() -> {
                Integer g = Planner.groundAt(Integer.parseInt(a[0]), Integer.parseInt(a[1]));
                return g == null ? "none" : String.valueOf(g);
            });
            // type: a joint type at the first cell two planned segments share, as the joint menu sets it (an Undo step of its own); the answer is the state after.
            case "/setjoint" -> client(() -> {
                for (var l1 : PlanView.lines)
                    for (var l2 : PlanView.lines)
                        if (l1 != l2)
                            for (int[] e : l1.ends())
                                for (int[] f : l2.ends())
                                    if (e[0] == f[0] && e[1] == f[1]) {
                                        LineUndo.checkpoint();
                                        PlanLines.setJointType(e[0], e[1], Integer.parseInt(a[0]));
                                        return stepState();
                                    }
                return "no joint";
            });
            // The plan read again from its file (what a restart sees): proves what a scroll step saved.
            case "/planreload" -> client(() -> {
                PlanView.load(Planner.colony());
                return "lines=" + PlanView.lines.size() + " pieceDy=" + PlanView.pieceDy;
            });
            // The road / wall tool's end markers: per open end its cell, direction, state (faint / near / snapped / blocked), joint, verdict and why it is blocked.
            case "/endmarks" -> client(EndMarkers::dump);
            // The cells the white cursor boxes are drawn on (hover / start, and the snapped end's) against the snap state they should match.
            case "/snapcell" -> client(() -> "box=" + (LineView.drawnBox == null ? "-" : LineView.drawnBox[0] + "," + LineView.drawnBox[1])
                    + " endbox=" + (LineView.drawnEndBox == null ? "-" : LineView.drawnEndBox[0] + "," + LineView.drawnEndBox[1])
                    + " hover=" + (LineView.hover == null ? "-" : LineView.hover[0] + "," + LineView.hover[1]) + " end=" + (LineView.end == null ? "-" : LineView.end[0] + "," + LineView.end[1])
                    + " snap=" + LineSnapView.snap + " probe=" + LineSnapView.probe + " why=" + LineSnapView.probeWhy + " live=" + LineView.live.size()
                    + " red=" + LineView.liveBad.contains(true) + " refused=" + LineSnapView.probeRefused.stream().map(p -> p.path().substring(p.path().lastIndexOf('/') + 1)
                    + "@" + java.util.Arrays.toString(p.box()) + "y" + p.y0()).toList().toString().replace(' ', '_') + " grow=" + LineSnapView.growNow());
            // The planned segments' state as Build sees it (decision SEND / OUTSIDE / ...), and the live preview's clash flags.
            // Pairs of laid-out pieces (any segments) whose boxes overlap: "0" for a road with no duplicated pieces.
            case "/overlaps" -> client(() -> {
                java.util.List<int[]> bs = new java.util.ArrayList<>();
                for (var ps : PlanView.linePieces) for (var p : ps) bs.add(p.box());
                int n = 0;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < bs.size(); i++)
                    for (int j = i + 1; j < bs.size(); j++) {
                        int[] x = bs.get(i), y = bs.get(j);
                        if (x[0] <= y[2] && y[0] <= x[2] && x[1] <= y[3] && y[1] <= x[3]) {
                            n++;
                            sb.append(" [").append(x[0]).append(',').append(x[1]).append("..").append(x[2]).append(',').append(x[3]).append(" x ")
                                    .append(y[0]).append(',').append(y[1]).append("..").append(y[2]).append(',').append(y[3]).append(']');
                        }
                    }
                return n + sb.toString();
            });
            case "/lineinfo" -> client(() -> {
                StringBuilder sb = new StringBuilder("liveClash=" + LineView.liveClash + " liveEndHit=" + LineView.liveEndHit + " replaceWhy=" + PieceCatalogFill.replaceWhy.replace(' ', '_') + "\n");
                for (int i = 0; i < PlanView.lines.size(); i++) {
                    var l = PlanView.lines.get(i);
                    boolean bad = i < PlanView.lineBad.size() && PlanView.lineBad.get(i), done = i < PlanView.lineComplete.size() && PlanView.lineComplete.get(i);
                    int n = i < PlanView.linePieces.size() ? PlanView.linePieces.get(i).size() : 0;
                    sb.append(i).append(' ').append(l.tool()).append(' ').append(l.x0()).append(',').append(l.z0()).append('>').append(l.x1()).append(',').append(l.z1())
                            .append(" built=").append(l.built()).append(" bad=").append(bad).append(" complete=").append(done).append(" pieces=").append(n)
                            .append(" decision=").append(com.volcanicmg.mccitybuilder.planner.Plan.decideLine(true, bad, n == 0, false, done));
                    // Joint pieces in its layout, and the built pieces its new joint replaces (a T into a built road).
                    StringBuilder js = new StringBuilder();
                    if (i < PlanView.linePieces.size()) for (var p : PlanView.linePieces.get(i)) if (p.joint()) js.append(js.length() > 0 ? "," : "").append(p.role());
                    sb.append(" joints=").append(js.length() == 0 ? "-" : js).append(" replaced=")
                            .append(i < PlanView.lineReplaced.size() ? PlanView.lineReplaced.get(i).old().size() : 0).append('\n');
                }
                return sb.toString();
            });
            // x0 z0 x1 z1: "open" when the box is inside the claims and clear of buildings, plan entries and planned pieces
            // (the smoke's test spots); else "blocked <what>".
            case "/openarea" -> client(() -> {
                int x0 = Integer.parseInt(a[0]), z0 = Integer.parseInt(a[1]), x1 = Integer.parseInt(a[2]), z1 = Integer.parseInt(a[3]);
                if (!com.volcanicmg.mccitybuilder.planner.ColonyGeometry.footprintClaimed(x0, z0, x1, z1, Planner.claimed())) return "blocked claims";
                for (int[] b : PlanView.buildingBoxes()) if (x0 <= b[3] && b[0] <= x1 && z0 <= b[5] && b[2] <= z1) return "blocked building " + b[0] + "," + b[2];
                for (var e : PlanView.entries) if (x0 <= e.maxX() && e.minX() <= x1 && z0 <= e.maxZ() && e.minZ() <= z1) return "blocked entry " + e.x() + "," + e.z();
                for (var ps : PlanView.linePieces)
                    for (var p : ps) {
                        int[] b = p.box();
                        if (x0 <= b[2] && b[0] <= x1 && z0 <= b[3] && b[1] <= z1) return "blocked piece " + b[0] + "," + b[1];
                    }
                // Built road / wall pieces outside the plan (other players', or the world's own records): a new segment clashes there.
                for (var d : PlannerDecos.otherPieces()) {
                    var p = PlannerDecos.placed(d);
                    int[] b = p == null ? null : p.box();
                    if (b != null && x0 <= b[2] && b[0] <= x1 && z0 <= b[3] && b[1] <= z1) return "blocked record " + b[0] + "," + b[1];
                }
                return "open";
            });
            case "/plan" -> client(() -> "entries=" + PlanView.entries.size() + " lines=" + PlanView.lines.size() + " on=" + PlanView.on
                    + " singles=" + PlanView.entries.stream().filter(com.volcanicmg.mccitybuilder.planner.Plan.Entry::single).count());
            // on|off: Follow ground (slopes) for the next segments (refused like the picker: "refused <why>");
            // info: why the set can't use slopes (or ok), then per line its slopes flag and its pieces "role@x,y,z/turns" in order.
            case "/slopes" -> client(() -> {
                // family <key>: the line tool's set, as the Set picker cycles to it (up to 20 steps).
                if (a[0].equals("family")) {
                    for (int i = 0; i < 20 && !a[1].equals(LineView.family()); i++) LineOptions.cycleFamily(1);
                    PlanLines.linesChanged();
                    return "family=" + LineView.family();
                }
                String why = PieceCatalogPick.slopesMissing(PlannerScreen.pack(), LineView.family());
                if (a[0].equals("on") || a[0].equals("off")) {
                    if (a[0].equals("on") && why != null) return "refused " + why;
                    LineView.heightMode = com.volcanicmg.mccitybuilder.planner.Plan.FOLLOW;
                    LineOptions.slopes = a[0].equals("on");
                    return "slopes=" + LineOptions.slopes;
                }
                StringBuilder sb = new StringBuilder("usable=" + (why == null ? "ok" : why) + " family=" + LineView.family() + "\n");
                var fam = LineView.family() == null ? null : PieceCatalog.familyOf(PlannerScreen.pack(), LineView.family());
                var st = fam == null ? java.util.List.<com.volcanicmg.mccitybuilder.planner.PieceSets.Group>of()
                        : PieceCatalogSetup.groups(PlannerScreen.pack(), fam, com.volcanicmg.mccitybuilder.planner.PieceSets.Role.STRAIGHT);
                if (!st.isEmpty()) {
                    var fits = PieceCatalogPick.slopeFits(PlannerScreen.pack(), fam, st.get(0).pick(st.get(0).levels() ? LineView.level : 0, 0));
                    sb.append("fits=").append(fits == null ? "loading" : fits.stream().map(f -> f.piece().path() + ":" + f.shape().rise() + "/" + f.shape().length() + (f.fit() == 1 ? "m" : "")).toList()).append('\n');
                    // Every slope's measurement against the straight (why one doesn't fit).
                    var sg = PieceCatalogGrids.gridFor(PlannerScreen.pack(), st.get(0).first().path(), 0);
                    for (var gr : PieceCatalogSetup.groups(PlannerScreen.pack(), fam, com.volcanicmg.mccitybuilder.planner.PieceSets.Role.SLOPE))
                        for (var p : gr.pieces()) {
                            var g = PieceCatalogGrids.gridFor(PlannerScreen.pack(), p.path(), 0);
                            if (g == null || sg == null) continue;
                            for (int ax = 0; ax < 2; ax++) {
                            var s = com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.analyse(g, ax);
                            var t = com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.analyse(sg, st.get(0).first().axis());
                            sb.append("  ").append(p.path()).append(" axis=").append(ax).append(" len=").append(s.length()).append(" across=").append(s.across()).append('/').append(t.across())
                                    .append(" w=").append(s.width()).append('/').append(t.width()).append(" rise=").append(s.rise()).append(" deck=").append(s.lowDeck()).append("..").append(s.highDeck())
                                    .append(" straight=").append(t.lowDeck()).append(" mono=").append(s.monotonic()).append(" fit=").append(com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.autoFit(s, t)).append('\n');
                            }
                        }
                }
                for (int i = 0; i < PlanView.lines.size(); i++) {
                    var l = PlanView.lines.get(i);
                    sb.append(i).append(" slopes=").append(l.slopes()).append(" built=").append(l.built());
                    // Too steep to walk: the flagged piece's x (the amber box and the panel hint).
                    if (i < PlanView.lineSteep.size() && PlanView.lineSteep.get(i) != null) sb.append(" steep=").append(PlanView.lineSteep.get(i)[0]);
                    if (i < PlanView.linePieces.size())
                        for (var p : PlanView.linePieces.get(i))
                            sb.append(' ').append(p.role()).append('@').append(p.anchor().getX()).append(',').append(p.anchor().getY()).append(',').append(p.anchor().getZ())
                                    .append('/').append(p.turns()).append(" L").append(p.level()).append(' ').append(p.path().substring(p.path().lastIndexOf('/') + 1));
                    sb.append('\n');
                }
                return sb.toString();
            });
            // open|close: the Single piece picker; list: its pieces per group (straights|joints|slopes|more, paths);
            // pick <path>: that piece's ghost; off: put it away; info: the picked piece, the ghost's anchor, flush or free, and the planned singles.
            case "/single" -> client(() -> switch (a[0]) {
                case "open", "close" -> {
                    SinglePicker.singleOpen = a[0].equals("open");
                    yield "single=" + SinglePicker.singleOpen;
                }
                case "list" -> {
                    var gs = SinglePicker.singlePieces(PlannerScreen.pack(), LineView.family());
                    StringBuilder sb = new StringBuilder();
                    String[] names = {"straights", "joints", "slopes", "more"};
                    for (int i = 0; i < gs.size(); i++) {
                        sb.append(names[i]).append('=');
                        for (var p : gs.get(i)) sb.append(p.path()).append(',');
                        sb.append('\n');
                    }
                    yield sb.toString();
                }
                case "pick" -> {
                    PlannerPlacing.startPlacingSingle(PlannerScreen.pack(), a[1]);
                    yield "picked " + a[1];
                }
                case "off" -> {
                    PlannerPlacing.stopPlacing();
                    yield "off";
                }
                default -> {
                    var at = PlannerPlacing.anchor();
                    StringBuilder sb = new StringBuilder("picked=" + (PlannerPlacing.single == null ? "-" : PlannerPlacing.single[1]) + " loaded=" + (PlannerPlacing.placingHut != null)
                            + " anchor=" + (at == null ? "-" : at.getX() + "," + at.getY() + "," + at.getZ()) + " flush=" + (PlannerPlacing.singleFace != null)
                            // chain: a chain still being drawn; hidden: planned segments whose ghosts the live preview took over.
                            + " chain=" + (LineView.start != null) + " hidden=" + PlanView.lines.stream().filter(LineView::liveTouches).count() + "\n");
                    for (int i = 0; i < PlanView.entries.size(); i++) {
                        var e = PlanView.entries.get(i);
                        // " sel": the single selected in Edit; " bad": drawn red (a clash).
                        if (e.single()) sb.append(e.path()).append(' ').append(e.x()).append(',').append(e.y()).append(',').append(e.z()).append(" rot=").append(e.rot())
                                .append(PlanSingles.singleSelected() && i == PlanView.selected ? " sel" : "").append(PlanView.singleBad.contains(e) ? " bad" : "").append('\n');
                    }
                    yield sb.toString();
                }
            });
            // hutId x y z: a hut ghost dropped at that anchor (as if placed and clicked once), shared with mates.
            case "/ghost" -> client(() -> {
                if (a[0].equals("off")) PlannerPlacing.stopPlacing();
                else {
                    PlannerPlacing.startPlacing(BuiltInRegistries.BLOCK.get(net.minecraft.resources.ResourceLocation.parse(a[0])));
                    PlannerPlacing.place.follow(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                    PlannerPlacing.place.drop();
                }
                return "ok";
            });
            // hutId|- pack (spaces as _) path level x y z: an entry added to this player's plan (box = the anchor block); "clear" clears it.
            case "/planentry" -> client(() -> {
                if (a[0].equals("clear")) PlanSingles.clear();
                else if (a[0].equals("pop")) {
                    // The last entry only (the plan's lines and the undo history untouched).
                    var es = new java.util.ArrayList<>(PlanView.entries);
                    if (!es.isEmpty()) es.remove(es.size() - 1);
                    PlanLines.setEntries(es);
                    PlanLines.setLines(PlanView.lines);
                } else {
                    int x = Integer.parseInt(a[4]), y = Integer.parseInt(a[5]), z = Integer.parseInt(a[6]);
                    var es = new java.util.ArrayList<>(PlanView.entries);
                    es.add(new com.volcanicmg.mccitybuilder.planner.Plan.Entry(a[0].equals("-") ? null : a[0], a[1].replace('_', ' '), a[2], Integer.parseInt(a[3]),
                            x, y, z, 0, x, y, z, x, y, z));
                    PlanLines.setEntries(es);
                    // Saves (and so shares) the plan.
                    PlanLines.setLines(PlanView.lines);
                }
                return "entries=" + PlanView.entries.size();
            });
            // n: the last n chat lines (command feedback included), newest last.
            case "/chat" -> client(() -> {
                var f = net.minecraft.client.gui.components.ChatComponent.class.getDeclaredField("allMessages");
                f.setAccessible(true);
                java.util.List<?> all = (java.util.List<?>) f.get(Minecraft.getInstance().gui.getChat());
                StringBuilder sb = new StringBuilder();
                for (int i = Math.min(all.size(), a.length > 0 ? Integer.parseInt(a[0]) : 10) - 1; i >= 0; i--)
                    sb.append(((net.minecraft.client.GuiMessage) all.get(i)).content().getString()).append('\n');
                return sb.toString();
            });
            // pack (spaces as _) path x y z rot: a survival hut placement as the planner sends it (the hut item must be in the inventory).
            case "/survivalplace" -> client(() -> {
                new com.ldtteam.structurize.network.messages.BuildToolPlacementMessage(com.ldtteam.structurize.network.messages.BuildToolPlacementMessage.HandlerType.Survival,
                        "minecolonies", a[0].replace('_', ' '), a[1], new BlockPos(Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4])),
                        com.ldtteam.structurize.api.RotationMirror.values()[Integer.parseInt(a[5])]).sendToServer();
                return "ok";
            });
            // x y z: the planner's survival Build request for the building there (MineColonies' BuildRequestMessage).
            case "/buildreq" -> client(() -> {
                var b = Planner.colony() == null ? null : Planner.colony().getClientBuildingManager().getBuilding(new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2])));
                if (b == null) return "no building";
                Planner.requestBuild(b, com.minecolonies.core.network.messages.server.colony.building.BuildRequestMessage.Mode.BUILD);
                return "ok";
            });
            // mode pack (spaces as _) path x y z rot: a selected decoration's / piece's action as the selection panel sends it.
            case "/senddeco" -> client(() -> Planner.sendDeco(Integer.parseInt(a[0]), new Planner.Deco(a[1].replace('_', ' '), a[2],
                    new BlockPos(Integer.parseInt(a[3]), Integer.parseInt(a[4]), Integer.parseInt(a[5])), Integer.parseInt(a[6]))) ? "sent" : "no server part");
            // n [crops%]: n synthetic road / wall records for colony 1 on a 2-block grid around its centre (perf checks; the world copy is throwaway).
            case "/synthrecs" -> server(() -> {
                var level = Minecraft.getInstance().getSingleplayerServer().overworld();
                var c = com.minecolonies.api.colony.IColonyManager.getInstance().getColonyByWorld(1, level);
                var recs = com.volcanicmg.mccitybuilder.server.BuiltRecords.of(level);
                int n = Integer.parseInt(a[0]), cropPct = a.length > 1 ? Integer.parseInt(a[1]) : 10;
                String ph = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest("Colonial".getBytes(StandardCharsets.UTF_8)), 0, 4);
                BlockPos ctr = c.getCenter();
                for (int i = 0; i < n; i++) {
                    BlockPos p = ctr.offset((i % 100) * 2 - 100, 0, (i / 100) * 2 - 100);
                    boolean crop = i % 100 < cropPct;
                    String pack = crop ? "City Builder Crops" : "Colonial", bp = crop ? "walls/long2_crop_" + ph + "_0badf00d_z9_1.blueprint" : "walls/short2.blueprint";
                    recs.add(1, pack, bp, p, i % 4, new int[]{p.getX(), p.getY(), p.getZ(), p.getX() + 1, p.getY() + 4, p.getZ() + 1}, new java.util.UUID(0, 1));
                }
                return "added " + n;
            });
            // Times one DecoSync flush of colony 1 (server ms), then reports what the planner received since the last call.
            case "/flushms" -> {
                var server = Minecraft.getInstance().getSingleplayerServer();
                double ms = server.submit(() -> {
                    try {
                        var level = server.overworld();
                        var ch = com.volcanicmg.mccitybuilder.server.DecoSync.class.getDeclaredMethod("changed", net.minecraft.server.level.ServerLevel.class, int.class);
                        var fl = com.volcanicmg.mccitybuilder.server.DecoSync.class.getDeclaredMethod("flush");
                        ch.setAccessible(true);
                        fl.setAccessible(true);
                        // What the planner receives, counted as encoded (an integrated server hands the objects over as they are).
                        com.volcanicmg.mccitybuilder.server.DecoSync.handler(d -> {
                            var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), level.registryAccess(),
                                    net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
                            com.volcanicmg.mccitybuilder.server.DecoSync.Decos.CODEC.encode(buf, d);
                            recvBytes.addAndGet(buf.readableBytes());
                            recvPages.incrementAndGet();
                            PlannerDecos.onDecos(d);
                        });
                        recvBytes.set(0);
                        recvPages.set(0);
                        ch.invoke(null, level, 1);
                        long t = System.nanoTime();
                        fl.invoke(null);
                        return (System.nanoTime() - t) / 1e6;
                    } catch (ReflectiveOperationException e) {
                        throw new RuntimeException(e);
                    }
                }).get();
                Thread.sleep(2100);
                yield String.format("flush %.2f ms, received %d pages %d bytes", ms, recvPages.get(), recvBytes.get());
            }
            // x y z: times the planner's hover pick there (client ms, 20 runs averaged), and the frame rate.
            case "/pickms" -> client(() -> {
                BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                long t = System.nanoTime();
                Object hit = null;
                for (int i = 0; i < 20; i++) hit = Planner.pickAt(at);
                return String.format("pickAt %.3f ms -> %s, fps %d", (System.nanoTime() - t) / 20e6, hit, Minecraft.getInstance().getFps());
            });
            // The plan / line outlines pass (others' grey pieces included): CPU ms per frame, 100 runs into a sink that drops the vertices.
            case "/renderms" -> client(() -> {
                var cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
                long[] verts = {0};
                com.mojang.blaze3d.vertex.VertexConsumer sink = new com.mojang.blaze3d.vertex.VertexConsumer() {
                    public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) {
                        verts[0]++;
                        return this;
                    }

                    public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) {
                        return this;
                    }

                    public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) {
                        return this;
                    }

                    public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) {
                        return this;
                    }

                    public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) {
                        return this;
                    }

                    public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) {
                        return this;
                    }
                };
                long t = System.nanoTime();
                for (int i = 0; i < 100; i++) {
                    var pose = new com.mojang.blaze3d.vertex.PoseStack();
                    pose.translate(-cam.x, -cam.y, -cam.z);
                    PlanRender.renderWorld(pose, sink);
                }
                double sinkMs = (System.nanoTime() - t) / 100e6;
                // The same into a real line buffer (what a frame writes before the draw), dropped unbuilt.
                long t2 = System.nanoTime();
                for (int i = 0; i < 20; i++)
                    try (var bytes = new com.mojang.blaze3d.vertex.ByteBufferBuilder(1 << 20)) {
                        var bb = new com.mojang.blaze3d.vertex.BufferBuilder(bytes, com.mojang.blaze3d.vertex.VertexFormat.Mode.LINES,
                                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_NORMAL);
                        var pose = new com.mojang.blaze3d.vertex.PoseStack();
                        pose.translate(-cam.x, -cam.y, -cam.z);
                        PlanRender.renderWorld(pose, bb);
                    }
                return String.format("plan outlines %.3f ms/frame (sink), %.3f ms/frame (line buffer), %d vertices/frame, otherPlaced=%d", sinkMs,
                        (System.nanoTime() - t2) / 20e6, verts[0] / 100, PlanView.otherPlaced.size());
            });
            // Times the planner's next line layout (client ms), forced now.
            case "/relayoutms" -> client(() -> {
                PlanLines.relayout();
                long t = System.nanoTime();
                PlanView.refreshLines();
                return String.format("relayout %.2f ms, otherPlaced=%d (grey %d), lines=%d", (System.nanoTime() - t) / 1e6, PlanView.otherPlaced.size(), PlanView.greyPlaced.size(), PlanView.lines.size());
            });
            // The colony's citizens as the overlay sees them: view entity id, what that id is now, the loaded citizen entity with that civilian id, distance, and marker.
            case "/citizens" -> client(() -> {
                var mc = Minecraft.getInstance();
                var c = Planner.colony();
                if (c == null) return "no colony (planner closed?)";
                java.util.Map<Integer, net.minecraft.world.entity.Entity> byCiv = new java.util.HashMap<>();
                StringBuilder sb = new StringBuilder(), other = new StringBuilder();
                for (var e : mc.level.entitiesForRendering())
                    if (e instanceof com.minecolonies.api.entity.citizen.AbstractEntityCitizen ce) {
                        if (ce.getCitizenColonyHandler().getColonyId() == c.getID() && !(ce instanceof com.minecolonies.core.entity.visitor.VisitorCitizen)) byCiv.put(ce.getCivilianID(), e);
                        else other.append("  other ").append(e.getClass().getSimpleName()).append(" civ=").append(ce.getCivilianID()).append(" colony=")
                                .append(ce.getCitizenColonyHandler().getColonyId()).append(" name=").append(e.getName().getString()).append(" at ").append(e.blockPosition().toShortString()).append('\n');
                    }
                java.util.Map<Integer, String> marked = new java.util.HashMap<>();
                for (var m : OverlayView.markers) if (m.citizen() != null) marked.put(m.citizen().getId(), m.far() ? "far" : "live");
                for (var cit : c.getCitizens().values()) {
                    var byId = mc.level.getEntity(cit.getEntityId());
                    var live = byCiv.get(cit.getId());
                    sb.append(cit.getId()).append(' ').append(cit.getName()).append(" viewEntity=").append(cit.getEntityId()).append(" -> ")
                            .append(byId == null ? "none" : byId.getClass().getSimpleName() + (byId instanceof com.minecolonies.api.entity.citizen.AbstractEntityCitizen ce ? " civ=" + ce.getCivilianID() : ""))
                            .append(" | live=").append(live == null ? "none" : live.getId() + " at " + live.blockPosition().toShortString() + " d=" + (int) live.distanceTo(mc.player))
                            .append(" marker=").append(marked.getOrDefault(cit.getId(), "none")).append(" home=").append(cit.getHomeBuilding()).append(" work=").append(cit.getWorkBuilding())
                            .append(" sat=").append(cit.getSaturation()).append(" happy=").append(cit.getHappiness())
                            .append(" asks=").append(cit.getOrderedInteractions().stream().map(h -> h.getPriority() + ":" + (h.getInquiry() == null ? "-" : h.getInquiry().getString())).toList()).append('\n');
                }
                return sb + other.toString();
            });
            // "hut x y z" / "citizen <civilian id>": MineColonies' own open-inventory message, as its windows send it (the
            // planner's gate bypassed), then what screen came up a moment later.
            case "/openinv" -> {
                String sent = client(() -> {
                    var c = Planner.colony();
                    if (c == null) return "no colony";
                    if (a[0].equals("hut")) {
                        var b = c.getClientBuildingManager().getBuilding(new BlockPos(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3])));
                        if (b == null) return "no building";
                        var msg = new com.minecolonies.core.network.messages.server.colony.OpenInventoryMessage(b);
                        // "hut x y z rx ry rz": the same message aimed at another block (a rack), as a modified client could send it.
                        if (a.length > 6) {
                            var f = msg.getClass().getDeclaredField("tePos");
                            f.setAccessible(true);
                            f.set(msg, new BlockPos(Integer.parseInt(a[4]), Integer.parseInt(a[5]), Integer.parseInt(a[6])));
                        }
                        msg.sendToServer();
                    } else {
                        var cit = c.getCitizen(Integer.parseInt(a[1]));
                        if (cit == null) return "no citizen";
                        new com.minecolonies.core.network.messages.server.colony.OpenInventoryMessage(c, cit.getName(), cit.getEntityId()).sendToServer();
                    }
                    return "sent";
                });
                Thread.sleep(1500);
                yield sent + "; screen now " + client(() -> Minecraft.getInstance().screen == null ? "none" : Minecraft.getInstance().screen.getClass().getSimpleName());
            }
            // x y z: the server opens the rack there for this (singleplayer) player as MineColonies' rack block does; then the screen.
            case "/openrack" -> {
                String r = server(() -> {
                    var sp = Minecraft.getInstance().getSingleplayerServer();
                    var p = sp.getPlayerList().getPlayers().get(0);
                    BlockPos at = new BlockPos(Integer.parseInt(a[0]), Integer.parseInt(a[1]), Integer.parseInt(a[2]));
                    if (!(p.level().getBlockEntity(at) instanceof com.minecolonies.api.tileentities.AbstractTileEntityRack rack)) return "no rack";
                    var other = rack.getOtherChest();
                    p.openMenu(rack, buf -> {
                        buf.writeBlockPos(at);
                        buf.writeBlockPos(other == null ? BlockPos.ZERO : other.getBlockPos());
                    });
                    return "opened";
                });
                Thread.sleep(1200);
                yield r + "; screen now " + client(() -> Minecraft.getInstance().screen == null ? "none" : Minecraft.getInstance().screen.getClass().getSimpleName());
            }
            // civilian id: moves the mouse onto that citizen's marker as last drawn (GUI coords), or says it isn't drawn.
            case "/hovercitizen" -> client(() -> {
                var s = Minecraft.getInstance().screen;
                for (var m : OverlayView.markers)
                    if (m.citizen() != null && m.citizen().getId() == Integer.parseInt(a[0])) {
                        double[] ndc = PlannerCamera.project(m.pos().x, m.pos().y, m.pos().z);
                        if (ndc == null) return "behind camera";
                        long sx = Math.round((ndc[0] + 1) / 2 * s.width), sy = Math.round((1 - ndc[1]) / 2 * s.height);
                        // Snap to the nearest marker as last drawn (the projection here can be off by a frame's movement).
                        java.util.List<int[]> drawn = ((PlannerScreen) s).markerOverlay.drawnMarkers;
                        long best = Long.MAX_VALUE, bx = sx, by = sy;
                        for (int[] d : drawn) {
                            long dd = (d[1] - sx) * (d[1] - sx) + (d[2] - sy) * (d[2] - sy);
                            if (dd < best) {
                                best = dd;
                                bx = d[1];
                                by = d[2];
                            }
                        }
                        sx = bx;
                        sy = by;
                        mouse(new String[]{"move", String.valueOf(sx), String.valueOf(sy)});
                        return sx + " " + sy;
                    }
                return "no marker";
            });
            // on|off: the citizen card as with Shift held.
            case "/cardfull" -> client(() -> {
                CitizenCard.showFull = a[0].equals("on");
                return "ok";
            });
            case "/states" -> client(() -> states(a[0].replace('_', ' '), a[1], Integer.parseInt(a[2])));
            case "/cropcheck" -> cropCheck(a[0].replace('_', ' '), a[1]);
            default -> throw new IllegalArgumentException("paths: /state /cmd /planner /camera /mouse /key /type /project /pick /pack /window /screenshot /blocks /cropcheck");
        };
    }

    private static String client(Callable<String> c) throws Exception {
        CompletableFuture<String> f = Minecraft.getInstance().submit(() -> {
            try {
                return c.call();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        return f.get(20, TimeUnit.SECONDS);
    }

    /** The line panel's state for {@code /panelstate}: {@code picks}, {@code preview}, {@code role <ROLE>}. */
    private static String panelState(String[] a) throws ReflectiveOperationException {
        if (a.length < 1) return "usage: panelstate picks|preview|layout|has <ROLE>|role <ROLE>|setrole <ROLE> <auto|value>";
        var pk = PlannerScreen.pack();
        var f = PieceCatalog.familyOf(pk, LineView.family());
        String key = f == null ? null : f.tool() + ":" + f.key();
        com.volcanicmg.mccitybuilder.planner.PieceSets.Role role = null;
        if (a.length > 1) {
            try {
                role = com.volcanicmg.mccitybuilder.planner.PieceSets.Role.valueOf(a[1]);
            } catch (IllegalArgumentException e) {
                return "unknown role " + a[1];
            }
        }
        switch (a[0]) {
            case "picks":
                return String.valueOf(PlannerScreen.anchors.containsKey("pick_segment"));
            case "view":
                return PieceView.yaw + " " + PieceView.pitch + " " + PieceView.zoom;
            case "dragging":
                return String.valueOf(PieceView.dragging);
            case "layout":
                // x y w h queueBottom previewHeight tier, and the GUI size
                var d = LinePanel.layoutDbg;
                var w = Minecraft.getInstance().getWindow();
                return d[0] + " " + d[1] + " " + d[2] + " " + d[3] + " " + d[4] + " " + d[5] + " " + d[6] + " gui=" + w.getGuiScaledWidth() + "x" + w.getGuiScaledHeight();
            case "preview": {
                var pf = PiecesPanel.class.getDeclaredField("previewRole");
                pf.setAccessible(true);
                return String.valueOf(pf.get(null));
            }
            case "has":
                if (role == null) return "usage: panelstate has <ROLE>";
                return String.valueOf(f != null && !PieceCatalogSetup.groups(pk, f, role).isEmpty());
            case "role": {
                if (role == null || key == null) return "no family or role";
                var o = PieceCatalogSetup.overrides(pk).get(key + "|" + role.name());
                return "role=" + a[1] + " pick=" + (o == null ? "auto" : o);
            }
            case "setrole":
                // a[2]: "auto" clears the pick, anything else is the group base name or "-"
                if (role == null || key == null || a.length < 3) return "usage: panelstate setrole <ROLE> <auto|value>";
                PieceCatalogSetup.override(pk, key, role, a[2].equals("auto") ? null : a[2]);
                PlanLines.linesChanged();
                return "ok";
            default:
                return "unknown";
        }
    }

    /** Sets a private static of the planner screen (its palette / panel state). */
    private static void setPlanner(String name, Object v) throws ReflectiveOperationException {
        java.lang.reflect.Field f = null;
        for (Class<?> c : new Class<?>[]{PlannerScreen.class, PalettePanel.class, MarkerOverlay.class, PiecesPanel.class}) {
            try {
                f = c.getDeclaredField(name);
                break;
            } catch (NoSuchFieldException ignored) {
            }
        }
        if (f == null) throw new NoSuchFieldException(name);
        f.setAccessible(true);
        f.set(null, v);
    }

    /** @return the palette's tab, search, item count and first names, read from the screen's own lists */
    private static String palette() throws ReflectiveOperationException {
        var df = PalettePanel.class.getDeclaredMethod("decoFolder");
        df.setAccessible(true);
        boolean deco = df.invoke(null) != null;
        var lm = PalettePanel.class.getDeclaredMethod(deco ? "decos" : "huts");
        lm.setAccessible(true);
        var sf = PalettePanel.class.getDeclaredField("search");
        sf.setAccessible(true);
        var of = PalettePanel.class.getDeclaredField("otherTab");
        of.setAccessible(true);
        java.util.List<String> names = new java.util.ArrayList<>();
        for (Object o : (java.util.List<?>) lm.invoke(null))
            names.add(o instanceof Blueprints.Hut h ? h.blueprint().getFileName() : ((net.minecraft.world.level.block.Block) o).getName().getString());
        return "tab=" + (!deco ? "huts" : (boolean) of.get(null) ? "other" : "deco") + " search=\"" + sf.get(null) + "\" count=" + names.size() + " first=" + names.subList(0, Math.min(5, names.size()));
    }

    private static String state() {
        Minecraft mc = Minecraft.getInstance();
        var w = mc.getWindow();
        var sb = new StringBuilder();
        sb.append("screen=").append(mc.screen == null ? "none" : mc.screen.getClass().getSimpleName());
        sb.append(" gui=").append(w.getGuiScaledWidth()).append('x').append(w.getGuiScaledHeight()).append('@').append(w.getGuiScale());
        if (mc.player != null) sb.append(" player=").append(mc.player.blockPosition().toShortString());
        sb.append(" planner=").append(Planner.active());
        if (Planner.active()) sb.append(" pack=").append(PlannerScreen.pack()).append(" family=").append(LineView.family());
        if (Planner.active() && PlannerCamera.drone != null) {
            var d = PlannerCamera.drone;
            sb.append(String.format(" camera=%.1f %.1f %.1f yaw=%.0f pitch=%.0f", d.x, d.altitude, d.z, d.yaw, d.pitch));
        }
        if (PlannerPlacing.isPlacing()) sb.append(" placing=").append(PlannerPlacing.placingName()).append(" anchor=").append(PlannerPlacing.anchor());
        sb.append(" bar=").append(actionBar());
        return sb.toString();
    }

    private static String actionBar() {
        try {
            var f = net.minecraft.client.gui.Gui.class.getDeclaredField("overlayMessageString");
            f.setAccessible(true);
            Object m = f.get(Minecraft.getInstance().gui);
            return m == null ? "" : "\"" + ((net.minecraft.network.chat.Component) m).getString() + "\"";
        } catch (ReflectiveOperationException e) {
            return "?";
        }
    }

    /** {@code x z altitude [yaw pitch]}: puts the planner camera there (world coords, altitude is the camera's y). */
    /** @return an orientation as its RotationMirror ordinal (4-7 mirrored), -1 stays */
    private static int ord(int o) {
        return o < 0 ? -1 : com.volcanicmg.mccitybuilder.planner.PieceLayout.ordinal(o);
    }

    private static String camera(String[] a) {
        var d = PlannerCamera.drone;
        if (!Planner.active() || d == null) return "planner is off";
        d.x = Double.parseDouble(a[0]);
        d.z = Double.parseDouble(a[1]);
        d.altitude = d.altitudeTarget = Double.parseDouble(a[2]);
        if (a.length > 3) d.yaw = Float.parseFloat(a[3]);
        if (a.length > 4) d.pitch = Float.parseFloat(a[4]);
        return "ok";
    }

    /**
     * GUI-scaled coords, like screenshots divided by the gui scale: {@code move x y}, {@code click x y [button]},
     * {@code press x y [button]}, {@code drag x y [button]}, {@code release x y [button]}, {@code scroll x y amount}.
     */
    private static String routeCheck(int from) {
        var lines = PlanView.lines;
        var lp = PlanView.linePieces;
        java.util.List<PieceCatalog.Placed> all = new java.util.ArrayList<>();
        for (int i = 0; i < lines.size() && i < lp.size(); i++) if (lines.get(i).tool().equals("road")) all.addAll(lp.get(i));
        int checked = 0, off = 0, stick = 0, reported = 0, incomplete = 0, uncOwn = 0, thin = 0;
        StringBuilder sb = new StringBuilder();
        java.util.Set<Long> unc = new java.util.TreeSet<>();
        for (int i = Math.max(0, from); i < lines.size() && i < lp.size(); i++) {
            var l = lines.get(i);
            if (!l.tool().equals("road") || l.built()) continue;
            checked++;
            if (i < PlanView.lineShort.size()) reported += PlanView.lineShort.get(i);
            if (i < PlanView.lineComplete.size() && !PlanView.lineComplete.get(i)) incomplete++;
            boolean h = l.z0() == l.z1();
            int ai = h ? 0 : 1, li = h ? 1 : 0, lat = h ? l.z0() : l.x0();
            int lo = h ? Math.min(l.x0(), l.x1()) : Math.min(l.z0(), l.z1()), hi = h ? Math.max(l.x0(), l.x1()) : Math.max(l.z0(), l.z1());
            for (var p : lp.get(i)) {
                if (p.role() != com.volcanicmg.mccitybuilder.planner.PieceSets.Role.STRAIGHT) continue;
                int[] b = p.box();
                int w = b[li + 2] - b[li] + 1, want = lat - (w - 1) / 2;
                // Centred = the box centre within half a cell of the line (an even width sits either side of it).
                if (Math.abs(2 * b[li] + w - 1 - 2 * lat) > 1) {
                    off++;
                    sb.append("\noffline seg=").append(i).append(' ').append(p.path()).append(" lateral=").append(b[li]).append("..").append(b[li + 2]).append(" want=").append(want).append("..").append(want + w - 1);
                }
                for (int side = 0; side < 2; side++) {
                    int n = (side == 0 ? b[ai] : b[ai + 2]) + (side == 0 ? -1 : 1);
                    for (var q : all) {
                        if (!q.joint()) continue;
                        int[] qb = q.box();
                        if (n < qb[ai] || n > qb[ai + 2] || lat < qb[li] || lat > qb[li + 2]) continue;
                        if (b[li] < qb[li] || b[li + 2] > qb[li + 2]) {
                            stick++;
                            sb.append("\nstick seg=").append(i).append(' ').append(p.path()).append(" lateral=").append(b[li]).append("..").append(b[li + 2])
                                    .append(" joint ").append(q.path()).append(" lateral=").append(qb[li]).append("..").append(qb[li + 2]);
                        }
                        break;
                    }
                }
            }
            int ownUnc = 0;
            boolean noPieces = lp.get(i).isEmpty();
            for (int c = lo; c <= hi; c++) {
                int x = h ? c : lat, z = h ? lat : c;
                boolean cov = false, own = false;
                for (var q : all) if (x >= q.box()[0] && x <= q.box()[2] && z >= q.box()[1] && z <= q.box()[3]) { cov = true; break; }
                // Covered by this segment's own pieces or a joint piece (a wide neighbour's box covering a gap doesn't count): what the planner's gap count means.
                for (var q : lp.get(i)) if (x >= q.box()[0] && x <= q.box()[2] && z >= q.box()[1] && z <= q.box()[3]) { own = true; break; }
                for (var q : all) if (!own && q.joint() && x >= q.box()[0] && x <= q.box()[2] && z >= q.box()[1] && z <= q.box()[3]) own = true;
                if (!cov) unc.add(((long) x << 32) | (z & 0xffffffffL));
                if (!own) ownUnc++;
            }
            uncOwn += ownUnc;
            sb.append("\nline seg=").append(i).append(' ').append(l.x0()).append(',').append(l.z0()).append('>').append(l.x1()).append(',').append(l.z1()).append(" cells=").append(hi - lo + 1)
                    .append(" short=").append(i < PlanView.lineShort.size() ? PlanView.lineShort.get(i) : -1).append(" uncown=").append(ownUnc).append(" pieces=").append(lp.get(i).size())
                    .append(" offs=").append(i < PlanView.lineOffs.size() ? PlanView.lineOffs.get(i)[0] + "/" + PlanView.lineOffs.get(i)[1] : "-").append(" bad=").append(i < PlanView.lineBad.size() && PlanView.lineBad.get(i));
            // A coverage floor: a segment the planner accepts (it has pieces) is mostly covered, else it must say it has none (NO_PIECES).
            if (!noPieces && ownUnc * 10 > (hi - lo + 1) * 6) {
                thin++;
                sb.append("\nthin seg=").append(i).append(" uncovered ").append(ownUnc).append(" of ").append(hi - lo + 1).append(" cells with ").append(lp.get(i).size()).append(" pieces");
            }
        }
        for (long c : unc) sb.append("\nuncovered ").append((int) (c >> 32)).append(',').append((int) c);
        return "lines=" + checked + " pieces=" + all.size() + " offline=" + off + " stick=" + stick + " uncovered=" + unc.size() + " uncown=" + uncOwn + " thin=" + thin + " reported=" + reported + " incomplete=" + incomplete + sb;
    }

    private static String viewDrag(String[] a) throws ReflectiveOperationException {
        var scr = Minecraft.getInstance().screen;
        if (scr == null) return "no screen";
        java.lang.reflect.Field f;
        try {
            f = scr.getClass().getDeclaredField("view");
        } catch (NoSuchFieldException e) {
            return "no 3D view on " + scr.getClass().getSimpleName();
        }
        f.setAccessible(true);
        int[] v = (int[]) f.get(scr);
        if (v == null) return "none";
        if (a.length == 0) return "rect " + v[0] + " " + v[1] + " " + v[2] + " " + v[3];
        // Beside the pieces: a drag on one moves it in the joint editor.
        int cx = v[0] + 6, cy = v[1] + 6, dx = Integer.parseInt(a[1]), dy = Integer.parseInt(a[2]);
        mouse(new String[]{"press", "" + cx, "" + cy});
        mouse(new String[]{"drag", "" + (cx + dx), "" + (cy + dy)});
        mouse(new String[]{"release", "" + (cx + dx), "" + (cy + dy)});
        mouse(new String[]{"scroll", "" + cx, "" + cy, "1"});
        return "ok";
    }

    private static String mouse(String[] a) throws ReflectiveOperationException {
        Minecraft mc = Minecraft.getInstance();
        var s = mc.screen;
        double x = Double.parseDouble(a[1]), y = Double.parseDouble(a[2]);
        int button = a.length > 3 && !a[0].equals("scroll") ? Integer.parseInt(a[3]) : 0;
        double scale = mc.getWindow().getGuiScale();
        double px = x * scale, py = y * scale;
        double lastX = field("xpos") / scale, lastY = field("ypos") / scale;
        setField("xpos", px);
        setField("ypos", py);
        if (s == null) return "no screen";
        switch (a[0]) {
            case "move" -> s.mouseMoved(x, y);
            case "click" -> {
                s.mouseMoved(x, y);
                s.mouseClicked(x, y, button);
                s.mouseReleased(x, y, button);
            }
            case "press" -> {
                s.mouseMoved(x, y);
                s.mouseClicked(x, y, button);
            }
            case "drag" -> s.mouseDragged(x, y, button, x - lastX, y - lastY);
            case "release" -> s.mouseReleased(x, y, button);
            case "scroll" -> s.mouseScrolled(x, y, 0, Double.parseDouble(a[3]));
            default -> throw new IllegalArgumentException("mouse move|click|press|drag|release|scroll");
        }
        return "ok";
    }

    private static double field(String name) throws ReflectiveOperationException {
        var f = net.minecraft.client.MouseHandler.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.getDouble(Minecraft.getInstance().mouseHandler);
    }

    private static void setField(String name, double v) throws ReflectiveOperationException {
        var f = net.minecraft.client.MouseHandler.class.getDeclaredField(name);
        f.setAccessible(true);
        f.setDouble(Minecraft.getInstance().mouseHandler, v);
    }

    /** {@code <glfw key name like key.keyboard.r | escape | ...> [mods]}: a press and release on the open screen. */
    private static String key(String[] a) {
        String name = a[0].contains(".") ? a[0] : "key.keyboard." + a[0];
        int k = InputConstants.getKey(name).getValue();
        int mods = a.length > 1 ? Integer.parseInt(a[1]) : 0;
        var s = Minecraft.getInstance().screen;
        if (s == null) return "no screen";
        s.keyPressed(k, 0, mods);
        s.keyReleased(k, 0, mods);
        return "ok " + k;
    }

    /** The hovered planned segment's height offset, the hovered piece's step and level, and the by-hand piece steps. */
    private static String stepState() {
        int i = LineView.hoverLine;
        var p = LineView.hoverPiece;
        return "hoverLine=" + i + " drawDy=" + LineView.dy + " dy=" + (i >= 0 && i < PlanView.lines.size() ? PlanView.lines.get(i).dy() : "-") + " lines=" + PlanView.lines.size()
                + " piece=" + (p == null ? "-" : p.box()[0] + "," + p.box()[1] + " level=" + p.level() + " y0=" + p.y0() + " joint=" + p.joint())
                + " pieceDy=" + PlanView.pieceDy + " joints=" + PlanView.jointTypes + " text=" + LineWheel.stepText();
    }

    private static String shot(String name) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        Path dir = mc.gameDirectory.toPath().resolve("screenshots").resolve("bridge");
        Files.createDirectories(dir);
        Path p = dir.resolve(name.replaceAll("[^A-Za-z0-9_-]", "_") + ".png");
        try (var img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            img.writeToFile(p);
        }
        return p.toAbsolutePath().toString();
    }

    /**
     * {@code x1 y1 z1 x2 y2 z2 [states]}: the server's blocks in that box, top layer first; rows run north to south,
     * columns west to east, {@code .} is air. With {@code states} the legend keeps each block's properties.
     */
    /**
     * {@code <pack (spaces as _)> <straight path>}: every window of the straight along its run, every turn: the crop
     * read back from its file has the primary offset it had in memory, also once Structurize's cached one is dropped
     * (an edit); the anchor in or outside the window. @return "ok N" or the first mismatch
     */
    private static String cropCheck(String pack, String path) throws Exception {
        var server = Minecraft.getInstance().getSingleplayerServer();
        if (server == null) return "no integrated server";
        return server.submit(() -> {
            var level = server.overworld();
            var src = com.ldtteam.structurize.storage.StructurePacks.getBlueprint(pack, path, level.registryAccess());
            if (src == null) return "no blueprint";
            int axis = src.getSizeX() >= src.getSizeZ() ? 0 : 1, run = axis == 0 ? src.getSizeX() : src.getSizeZ(), n = 0;
            for (int len = 1; len < run; len++)
                for (int from = 0; from + len <= run; from++)
                    for (int t = 0; t < 4; t++) {
                        int[] w = {axis, from, len};
                        var c = com.volcanicmg.mccitybuilder.server.Crops.crop(com.ldtteam.structurize.storage.StructurePacks.getBlueprint(pack, path, level.registryAccess()), w);
                        var tag = com.ldtteam.structurize.blueprints.v1.BlueprintUtil.writeBlueprintToNBT(c);
                        var back = com.ldtteam.structurize.blueprints.v1.BlueprintUtil.readBlueprintFromNBT(tag, level.registryAccess());
                        var edited = com.ldtteam.structurize.blueprints.v1.BlueprintUtil.readBlueprintFromNBT(tag, level.registryAccess());
                        BlockPos far = new BlockPos(0, edited.getSizeY() - 1, 0);
                        edited.addBlockState(far, edited.getBlockState(far));
                        var rm = PieceCatalog.rotation(t);
                        c.setRotationMirror(rm, level);
                        back.setRotationMirror(rm, level);
                        edited.setRotationMirror(rm, level);
                        if (!c.getPrimaryBlockOffset().equals(back.getPrimaryBlockOffset()) || !c.getPrimaryBlockOffset().equals(edited.getPrimaryBlockOffset()))
                            return "mismatch " + java.util.Arrays.toString(w) + " turn " + t + ": memory " + c.getPrimaryBlockOffset() + " file " + back.getPrimaryBlockOffset()
                                    + " edited " + edited.getPrimaryBlockOffset();
                        n++;
                    }
            return "ok " + n + " (anchor " + src.getPrimaryBlockOffset() + ", size " + src.getSizeX() + "x" + src.getSizeZ() + ")";
        }).get();
    }

    /**
     * {@code <pack (spaces as _)> <path> <turns>}: a piece's wall / fence / pane / stair blocks as stored in its turned
     * blueprint and as the help scenes bake them ({@link PieceView#connected}), one line each where they differ.
     */
    private static String states(String pack, String path, int turns) {
        var bp = PieceCatalog.rotated(pack, path, turns);
        if (bp == null) return "loading";
        var con = PieceView.connected(bp);
        StringBuilder sb = new StringBuilder();
        int sx = bp.getSizeX(), sz = bp.getSizeZ(), n = 0, diff = 0;
        for (int y = 0; y < bp.getSizeY(); y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++) {
                    var st = bp.getBlockState(new BlockPos(x, y, z));
                    var b = st.getBlock();
                    if (!(b instanceof net.minecraft.world.level.block.WallBlock || b instanceof net.minecraft.world.level.block.CrossCollisionBlock
                            || b instanceof net.minecraft.world.level.block.StairBlock)) continue;
                    n++;
                    var c = con[(y * sz + z) * sx + x];
                    if (c.equals(st)) continue;
                    diff++;
                    sb.append(x).append(',').append(y).append(',').append(z).append(' ').append(st).append("  ->  ").append(c).append('\n');
                }
        return n + " connecting blocks, " + diff + " changed\n" + sb;
    }

    /** Runs on the integrated server thread and waits for its answer. */
    private static String server(java.util.concurrent.Callable<String> c) throws Exception {
        return Minecraft.getInstance().getSingleplayerServer().submit(() -> {
            try {
                return c.call();
            } catch (Exception e) {
                return "error " + e;
            }
        }).get();
    }

    private static String blocks(String[] a) throws Exception {
        var server = Minecraft.getInstance().getSingleplayerServer();
        int[] v = new int[6];
        for (int i = 0; i < 6; i++) v[i] = Integer.parseInt(a[i]);
        boolean states = a.length > 6;
        BlockPos lo = new BlockPos(Math.min(v[0], v[3]), Math.min(v[1], v[4]), Math.min(v[2], v[5]));
        BlockPos hi = new BlockPos(Math.max(v[0], v[3]), Math.max(v[1], v[4]), Math.max(v[2], v[5]));
        long cells = (long) (hi.getX() - lo.getX() + 1) * (hi.getY() - lo.getY() + 1) * (hi.getZ() - lo.getZ() + 1);
        if (cells > 200_000) return "box too big: " + cells;
        // On a server: the blocks this client has loaded (unloaded chunks read as air).
        java.util.concurrent.Executor ex = server != null ? server : Minecraft.getInstance();
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            net.minecraft.world.level.Level level = server == null ? Minecraft.getInstance().level
                    : Minecraft.getInstance().player == null ? server.overworld() : server.getLevel(Minecraft.getInstance().player.level().dimension());
            Map<String, Character> legend = new LinkedHashMap<>();
            String sym = "#abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789@$%&*+=?";
            var layers = new StringBuilder();
            for (int y = hi.getY(); y >= lo.getY(); y--) {
                layers.append("y=").append(y).append('\n');
                for (int z = lo.getZ(); z <= hi.getZ(); z++) {
                    for (int x = lo.getX(); x <= hi.getX(); x++) {
                        BlockState st = level.getBlockState(new BlockPos(x, y, z));
                        if (st.isAir()) {
                            layers.append('.');
                            continue;
                        }
                        String id = states ? st.toString() : BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
                        layers.append(legend.computeIfAbsent(id, k -> legend.size() < sym.length() ? sym.charAt(legend.size()) : '~'));
                    }
                    layers.append('\n');
                }
            }
            var sb = new StringBuilder("origin=").append(lo.toShortString()).append('\n');
            legend.forEach((k, c) -> sb.append(c).append(' ').append(k).append('\n'));
            return sb.append(layers).toString();
        }, ex).get(20, TimeUnit.SECONDS);
    }
}
