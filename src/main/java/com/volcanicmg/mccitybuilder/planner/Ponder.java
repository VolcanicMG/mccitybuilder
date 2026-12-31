package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;

/**
 * The road / wall help's scenes, Create-Ponder style: per topic a short script of steps, each a small plan (segments in
 * scene cells, laid out by the planner itself with the player's pieces) plus what to show over it: outline colours, a
 * cursor and its click, key caps and callouts anchored to scene points. Captions are lang keys
 * ({@code mccitybuilder.ponder.<topic>.<n>}). Pure data, so SelfCheck can check every script.
 * <p>
 * Coordinates are cells; a coordinate may use {@code L}, the family's longest straight ({@code 2L-1}, {@code L+3}).
 * A segment spec is {@code "x0 z0 x1 z1"} plus options: {@code ~} its far end moves out until its pieces fit exactly,
 * {@code gap} its far end moves out until some cells stay uncovered (shown without Fill gaps), {@code fill} (Fill gaps), {@code ghost} (the planner's preview: outlines only, not built), {@code flip} (the wall's other side out), {@code gate} (a gate in its middle), a height mode {@code follow|flat|chain|smooth}, {@code dy=N}.
 * Cursor waypoints, marks and callouts on a segment end follow that end when {@code ~} / {@code gap} moved it.
 * {@code W} / {@code H}: the connect topic's loop, fitted so its pieces leave no gap.
 */
public final class Ponder {
    /** How long a step plays by default (ms). */
    public static final int STEP_MS = 4500;

    /** A callout: a scene point (cells; y in blocks above the ground there) and its text (lang key). */
    public record Callout(String x, String z, int y, String text) {
    }

    /**
     * A cursor waypoint: a cell (terms of L / W / H) and what the player does there: {@code m} nothing, {@code c} a click,
     * {@code p} presses and holds the button down, {@code d} a point the held cursor is dragged to, {@code r} lets go there
     * (an edit drag: the step's pieces drop then).
     */
    public record Wp(String x, String z, char kind) {
    }

    /** One step: what the scene holds and shows while its caption is read. */
    public static final class Step {
        public final String caption;
        public final List<String> lines = new ArrayList<>();
        /** Per segment index: its outline colour (green when not listed): red, cyan, white, grey (built). */
        public final java.util.Map<Integer, String> colours = new java.util.HashMap<>();
        /** Joint types by cell ("x z" → {@link Plan#J_AUTO}..). */
        public final java.util.Map<String, Integer> joints = new java.util.LinkedHashMap<>();
        public final List<Callout> callouts = new ArrayList<>();
        public final List<String> keys = new ArrayList<>();
        /** The cursor's waypoints in order (empty: none): it glides from where the last step left it, clicking where told ({@link #cursorAt}). */
        public final List<Wp> path = new ArrayList<>();
        /** The label at the cursor once it has arrived (lang key, as the planner's cursor label), or null. */
        public String label;
        public boolean nodes;
        /** The plate: "flat" or "slope" (rising one block every three cells east). */
        public String ground = "flat";
        /** End markers, LineView's looks: {x, z, kind}, kind {@code end} (the live end), {@code open} (an open end), {@code target} (the connect target), {@code sel} (a selected joint). */
        public final List<String[]> marks = new ArrayList<>();
        /** The tool this step's pieces come from (null: the topic's). */
        public String tool;
        /** Huts standing in the scene: {x, z, side}: the cell outside its front door, the side the door faces (0 east, 1 south, 2 west, 3 north). */
        public final List<String[]> huts = new ArrayList<>();

        Step(String caption) {
            this.caption = caption;
        }

        Step line(String... specs) {
            lines.addAll(List.of(specs));
            return this;
        }

        Step colour(int line, String c) {
            colours.put(line, c);
            return this;
        }

        Step joint(String cell, int type) {
            joints.put(cell, type);
            return this;
        }

        Step call(String x, String z, int y, String text) {
            callouts.add(new Callout(x, z, y, text));
            return this;
        }

        Step keys(String... k) {
            keys.addAll(List.of(k));
            return this;
        }

        /** The cursor goes to a cell (and clicks there); several calls make a path. */
        Step cursor(String x, String z, boolean click) {
            path.add(new Wp(x, z, click ? 'c' : 'm'));
            return this;
        }

        /** The cursor presses on (x0, z0) and drags to (x1, z1), holding. */
        Step drag(String x0, String z0, String x1, String z1) {
            path.add(new Wp(x0, z0, 'p'));
            path.add(new Wp(x1, z1, 'd'));
            return this;
        }

        Step label(String key) {
            label = key;
            return this;
        }

        Step mark(String x, String z, String kind) {
            marks.add(new String[]{x, z, kind});
            return this;
        }

        /** Wheel ticks: at fraction {@code t} of the step the whole segment (or just the piece under the cursor) steps up a block. */
        public final List<float[]> ticks = new ArrayList<>();

        Step tick(float t, boolean whole) {
            ticks.add(new float[]{t, whole ? 1 : 0});
            return this;
        }

        Step nodes() {
            nodes = true;
            return this;
        }

        Step slope() {
            ground = "slope";
            return this;
        }

        Step tool(String t) {
            tool = t;
            return this;
        }

        Step hut(String x, String z, int side) {
            huts.add(new String[]{x, z, "" + side});
            return this;
        }

        /** The cursor presses on (x0, z0), drags to (x1, z1) and lets go there (an edit move: what it moved drops then). */
        Step move(String x0, String z0, String x1, String z1) {
            drag(x0, z0, x1, z1);
            path.add(new Wp(x1, z1, 'r'));
            return this;
        }
    }

    /** A topic: its id (lang {@code mccitybuilder.ponder.<id>.title}), the tool its scenes use (a step may name another) and its steps. */
    public record Topic(String id, String tool, List<Step> steps) {
    }

    public static final List<Topic> TOPICS = new ArrayList<>();

    static {
        String c = "2L", d = "L+2";
        topic("draw", "wall",
                s("draw", 1).cursor("0", "0", true),
                s("draw", 2).line("0 0 2L-1 0").cursor("2L-1", "0", true).call("2L-1", "0", 5, "mccitybuilder.ponder.call.snap"),
                s("draw", 3).line("0 0 2L-1 0", "0 " + d + " 2L+2 " + d).keys("#shift").cursor("0", d, true).cursor("2L+2", d, true),
                s("draw", 4).line("0 0 2L 0 ~", "2L 0 2L L ~").cursor("0", "0", true).cursor("2L", "0", true).cursor("2L", "L", true).call("2L", "0", 6, "mccitybuilder.ponder.call.corner"));
        topic("joints", "wall",
                s("joints", 1).line("0 0 2L 0", "2L 0 2L L ~").call(c, "0", 6, "mccitybuilder.ponder.call.corner"),
                s("joints", 2).line("0 0 2L 0", "2L 0 2L L ~", "2L 0 3L 0 ~").call(c, "0", 6, "mccitybuilder.ponder.call.tee"),
                s("joints", 3).line("0 0 2L 0", "2L 0 2L L ~", "2L 0 3L 0 ~", "2L 0 2L -L ~ flip").call(c, "0", 6, "mccitybuilder.ponder.call.cross"),
                s("joints", 4).line("0 0 2L 0", "2L 0 2L L ~").joint("2L 0", Plan.J_NONE).keys("C").call(c, "0", 7, "mccitybuilder.ponder.call.type"));
        // A loop of W x H cells (the screen fits the closed loop to whole pieces; while open, Fill gaps closes what its
        // end caps leave). Once the connect snaps, the planner lays the chain out closed (corners for end caps), as here.
        String c1 = "W 0 0 0 fill", c2 = "0 0 0 H fill";
        topic("connect", "wall",
                s("connect", 1).line(c1, c2).mark("0", "H", "end").mark("W", "0", "open").cursor("0", "H", false)
                        .call("0", "H", 4, "mccitybuilder.ponder.call.live_end").call("W", "0", 4, "mccitybuilder.ponder.call.open_end"),
                s("connect", 2).line(c1, c2, "0 H W H ghost").mark("0", "H", "end").mark("W", "0", "open").cursor("W", "H", false),
                s("connect", 3).line(c1, c2, "0 H W H ghost", "W H W 0 ghost").colour(2, "cyan").colour(3, "cyan").mark("W", "0", "target")
                        .cursor("W", "0", false).label("mccitybuilder.line.snap.connect").call("W", "H", 5, "mccitybuilder.ponder.call.connect"),
                s("connect", 4).line(c1, c2, "0 H W H", "W H W 0").cursor("W", "0", true));
        topic("height", "wall",
                s("height", 1).slope().line("0 0 3L 0 follow").keys("H"),
                s("height", 2).slope().line("0 0 3L 0 flat").keys("H").call("0", "0", 3, "mccitybuilder.ponder.call.air"),
                s("height", 3).slope().line("0 0 3L 0 smooth").keys("H"),
                s("height", 4).slope().line("0 0 3L 0 chain", "3L 0 3L L chain ~").keys("H"),
                s("height", 5).slope().line("0 0 3L 0 flat dy=2").keys("#pgup", "/", "#pgdn"),
                // The cursor hovers the segment (two notches step all of it up), then one piece (Ctrl: just that piece steps).
                s("height", 6).slope().line("0 0 3L 0 flat dy=2").keys("#shift", "/", "Ctrl", "+", "#wheel").cursor("L", "0", false).cursor("2L-3", "0", false)
                        .tick(0.34f, true).tick(0.46f, true).tick(0.66f, false));
        topic("gaps", "road",
                s("gaps", 1).line("0 0 2L+4 0 gap", "0 0 0 L ~ flip", "2L+4 0 2L+4 L ~").call("L", "0", 6, "mccitybuilder.ponder.call.gap"),
                s("gaps", 2).line("0 0 2L+4 0 gap fill", "0 0 0 L ~ flip", "2L+4 0 2L+4 L ~").keys("F").call("L", "0", 6, "mccitybuilder.ponder.call.filled"),
                s("gaps", 3).line("0 0 2L+4 0 gap", "0 0 0 L ~ flip", "2L+4 0 2L+4 L ~", "L -4 L 4").colour(3, "red"),
                s("gaps", 4).line("0 0 2L+4 0 gap fill", "0 0 0 L ~ flip", "2L+4 0 2L+4 L ~").nodes().keys("X"));
        // Edit mode on an L: the cursor drags an end, then a middle handle (cyan strips follow it, the pieces drop on
        // release), selects a joint and types it, picks the whole wall, removes a segment.
        String ea = "0 0 2L 0", eb = "2L 0 2L L ~", eb2 = "2L 0 2L 2L ~", ea3 = "0 -4 2L -4", eb3 = "2L -4 2L 2L ~";
        topic("edit", "wall",
                s("edit", 1).line(ea, eb).nodes().keys("X").call("0", "0", 2, "mccitybuilder.ponder.call.end_node").call("2L", "0", 2, "mccitybuilder.ponder.call.joint_node")
                        .call("L", "0", 2, "mccitybuilder.ponder.call.handle"),
                s("edit", 2).line(ea, eb2).nodes().move("2L", "L", "2L", "2L").call("2L", "2L", 2, "mccitybuilder.ponder.call.end_node"),
                s("edit", 3).line(ea3, eb3).nodes().move("L", "0", "L", "-4").call("L", "-4", 2, "mccitybuilder.ponder.call.handle"),
                s("edit", 4).line(ea3, eb3).nodes().mark("2L", "-4", "sel").cursor("2L", "-4", true).label("mccitybuilder.edit.hint_joint"),
                s("edit", 5).line(ea3, eb3).nodes().mark("2L", "-4", "sel").joint("2L -4", Plan.J_NONE).keys("C").cursor("2L", "-4", false)
                        .call("2L", "-4", 4, "mccitybuilder.ponder.call.none"),
                s("edit", 6).line(ea3, eb3).nodes().joint("2L -4", Plan.J_NONE).colour(0, "cyan").colour(1, "cyan").keys("#alt", "+", "#click", "/", "#tab")
                        .cursor("L", "-4", true).call("2L", "L", 6, "mccitybuilder.ponder.call.whole"),
                s("edit", 7).line(ea3).nodes().keys("#delete").cursor("2L", "L", true));
        topic("building", "road",
                s("building", 1).line("0 0 2L 0", "2L 0 2L L ~"),
                s("building", 2).line("0 0 2L 0", "2L 0 2L L ~").colour(0, "grey").colour(1, "grey"),
                s("building", 3).line("0 0 2L 0", "2L 0 2L L ~").colour(0, "grey").colour(1, "grey").keys("#rmb").call("L", "0", 6, "mccitybuilder.ponder.call.locked"),
                s("building", 4).line("2L 0 2L L ~").colour(0, "grey").keys("#delete"));
        // Walls and roads: a road drawn alike, walls facing out of a loop on their own, a gate, R.
        topic("roads", "wall",
                s("roads", 1).tool("road").line("0 0 2L 0", "2L 0 2L L ~"),
                s("roads", 2).line("W 0 0 0", "0 0 0 H", "0 H W H", "W H W 0").call("L", "-3", 1, "mccitybuilder.ponder.call.outside"),
                s("roads", 3).line("0 0 2L 0 gate fill").keys("G").call("L", "0", 6, "mccitybuilder.ponder.call.gate"),
                s("roads", 4).line("0 0 2L 0 gate flip fill").colour(0, "white").keys("R").call("L", "0", 6, "mccitybuilder.ponder.call.flipped"));
        // Auto-route: two huts, Route on, a click on each (the road starts at a door), the found route drawn out along
        // the way (cyan ghosts), accepted.
        String r1 = "0 0 2L 0 fill", r2 = "2L 0 2L 2L fill";
        topic("route", "road",
                huts(1).call("L", "0", 2, "mccitybuilder.ponder.call.route_btn"),
                huts(2).mark("0", "0", "end").cursor("-3", "0", true).call("0", "0", 3, "mccitybuilder.ponder.call.route_start"),
                huts(3).mark("0", "0", "end").mark("2L", "2L", "target").cursor("2L", "2L+3", true).call("2L", "2L", 3, "mccitybuilder.ponder.call.route_end"),
                huts(4).line(r1 + " ghost", r2 + " ghost").colour(0, "cyan").colour(1, "cyan").cursor("2L", "2L+3", false).call("2L", "0", 4, "mccitybuilder.ponder.call.route_found"),
                huts(5).line(r1, r2).keys("#enter").call("2L", "0", 4, "mccitybuilder.ponder.call.route_accept"));
    }

    /** Pixel icons: 16x16 per topic, 12x12 for the player's buttons; {@link #iconColor} palette, '.' clear. */
    public static final java.util.Map<String, String[]> ICONS = new java.util.HashMap<>();
    /** The stage's mouse pointer, 10x16 (its tip the top left pixel): arrow, pressed. */
    public static final java.util.Map<String, String[]> CURSORS = new java.util.HashMap<>();
    /** Badges, 9x9, drawn at the pointer's lower right: move (a drag). */
    public static final java.util.Map<String, String[]> BADGES = new java.util.HashMap<>();

    static {
        // Topic icons and stage cursors: generated pixel art (see the repo's tools/ponder_icons.py), light from the top left.
        ICONS.put("draw", new String[]{"................", "................", "oooo..oooo..oooo", "olso..olso..olso", "olsSooolsSooolsS", "olllllllllllllso", "olsssssssssssSSo", "olsSSssssSSssssS", "olssssssssssssSo", "olsssSSssssSSsSo", "olssssssssssssSo", "olSsssssSsssssss", "oSSSSSSSSSSSSSSo", "oooooooooooooooo", "GgggggGgggggGggg", "................"});
        ICONS.put("joints", new String[]{"................", "oooooooooooooooo", "ollllobbbbollllo", "olsssobyybossSSo", "olsssobybBossSSo", "oSSSSobbBBoSSSSo", "oooooobBBBoooooo", ".....olssSo.....", ".....olssSo.....", ".....olssSo.....", ".....olsSSo.....", ".....olssSo.....", ".....olssSo.....", ".....oSSSSo.....", ".....oooooo.....", "................"});
        ICONS.put("connect", new String[]{"................", "oooooooooooooo..", "ollllllllllllo..", "olsssssssssSSo..", "olsooooooooooo..", "olso........cc..", "olso............", "olso........cc..", "olso............", "olso........cc..", "olso............", "olso........cc..", "oSSo............", "oooo.cc.cc.cc...", "................", "................"});
        ICONS.put("height", new String[]{"......oo........", ".....owwo.......", "....owwwwo......", "...owwwwwwo.....", "...ooowwooo.....", ".....owwo.......", ".....owwo.......", ".....oooo.......", "...........ooooo", "...........oggGo", "......oooooodddo", "......oggggGdddo", ".oooooodddddddDo", ".oggggGddddddDDo", ".oddddddddDDDDDo", ".ooooooooooooooo"});
        ICONS.put("gaps", new String[]{"................", "................", "................", "oooooo....oooooo", "ollllo....ollllo", "olsSSo....osssSo", "olsSSooooooosSSo", "olssSoyyyAosssSo", "olsSSoyaaAossSSo", "olssSoyaaAosssSo", "olsSSoAAAAossSSo", "oSSSSooooooSSSSo", "oooooo....oooooo", "................", "................", "................"});
        ICONS.put("edit", new String[]{"....o...........", "...oyo..........", "..oyyao.........", ".oyyaaao........", "oyyaaaAAo.......", ".oaaawAo........", "..oaAwwo........", "...oAwwwo..o....", "....owwwwoowo...", "....owwooowwwo..", ".....oo.owowowo.", ".......owwwwwwwo", "........owowowo.", ".........owwwo..", "..........owo...", "...........o...."});
        ICONS.put("building", new String[]{"................", ".oooooooooooooo.", ".owwwwwwwwwwwlo.", ".owlllllllllllS.", ".olllllllllllSo.", ".oSSSSSSSSSSSSo.", ".ooooobbBBooooo.", "......obbBo.....", "......obbBo.....", "......obbBo.....", "......obbBo.....", "oooooooooooooooo", "olllllllllllllSo", "olssSssssssSsssS", "oSSSSSSSSSSSSSSo", "oooooooooooooooo"});
        ICONS.put("roads", new String[]{"................", "ooooooo..ooo.ooo", "olswsSo..olo.olo", "olswsSo..olooolo", "olsssSo..ollllSo", "olsssSo..olssSSo", "olswsSo..olsSsso", "olswsSo..olssSSo", "olsssSo..olSssso", "olsssSo..olssSSo", "olswsSo..olsSsso", "olswsSo..olssSSo", "olsssSo..olsssso", "oSsssSo..oSSSSSo", "ooooooo..ooooooo", "................"});
        ICONS.put("route", new String[]{"................", ".oooo...........", ".oggo...........", ".oggo...........", ".oooo...........", "..oso...........",
                "..oyo...........", "..osoooooooo....", "..ossyssysso....", "..oooooooooso....", ".........oso....", ".........oyo....", "........oaaao...",
                "........oaaao...", "........ooooo...", "................"});
        // Toolbar icons (not topics): Plan's blueprint sheet, Road in the wall icon's framing.
        ICONS.put("tb_depth", new String[]{"................", "gggggg....gggggg", "dGdGdd....dddGdd", "dddddo....oddddd", "dDdddo....odddDd", "ssssso....osssss", "sSssso....ossSss", "ssssso....osssss", "sssSso....osssss", "oooooo....oooooo", "..ayyyyyyyyyya..", "..ayyyyyyyyyya..", "SSaaaaaaaaaaaaSS", "SsSSSSSSSSSSSSsS", "SSSSSsSSSSSsSSSS", "................"});
        ICONS.put("tb_plan", new String[]{".ooooooooooo....", "oCCcCCCCcCClo...", "oCCcCCCCcCCllo..", "occcccccccccllo.", "oCCcCCCwcCCCCllo", "oCCcCCwCwCCCCcCo", "oCCcCwCCcwCCCcCo", "oCCcwwwwwwwCCcCo", "occcwcccccwcccco", "oCCcwCCCcCwCCcCo", "oCCcwCCwcCwCCcCo", "oCCcwCCwcCwCCcCo", "oCCcwwwwwwwCCcCo", "occcccccccccccco", "oCCcCCCCcCCCCcCo", ".oooooooooooooo."});
        ICONS.put("tb_road", new String[]{"................", "................", "................", "oooooooooooooooo", "ollllllllllllllo", "oSSSSSSSSSSSSSSo", "osssssssssssssso", "osssssssssssssso", "osswwwsssswwwsso", "osssssssssssssso", "osssssssssssssso", "ollllllllllllllo", "oSSSSSSSSSSSSSSo", "oooooooooooooooo", "GgggggGgggggGggg", "................"});
        CURSORS.put("arrow", new String[]{"o.........", "oo........", "owo.......", "owwo......", "owwwo.....", "owwwwo....", "owwwwwo...", "owwwwwwo..", "owwwwwwwo.", "owwwwwoooo", "owwowwo...", "owo.owwo..", "oo..owwo..", "o....owwo.", ".....owwo.", "......oo.."});
        CURSORS.put("pressed", new String[]{"..........", "o.........", "oo........", "olo.......", "ollo......", "olllo.....", "ollllo....", "olllllo...", "ollllllo..", "olllllllo.", "ollllloooo", "ollolllo..", "olo.ollo..", "oo..ollo..", "o....ollo.", ".....oo..."});
        BADGES.put("move", new String[]{"....o....", "...owo...", "..owwwo..", ".owowowo.", "owwwwwwwo", ".owowowo.", "..owwwo..", "...owo...", "....o...."});
        ICONS.put("play", new String[]{
                "............", "...oo.......", "...owo......", "...owwo.....", "...owwwo....", "...owwwwo...",
                "...owwwwo...", "...owwwo....", "...owwo.....", "...owo......", "...oo.......", "............"});
        ICONS.put("pause", new String[]{
                "............", "..ooo..ooo..", "..owo..owo..", "..owo..owo..", "..owo..owo..", "..owo..owo..",
                "..owo..owo..", "..owo..owo..", "..owo..owo..", "..owo..owo..", "..ooo..ooo..", "............"});
        ICONS.put("back", new String[]{
                "............", ".......oo...", "......owo...", ".....owwo...", "....owwwo...", "...owwwwo...",
                "...owwwwo...", "....owwwo...", ".....owwo...", "......owo...", ".......oo...", "............"});
        ICONS.put("next", new String[]{
                "............", "...oo.......", "...owo......", "...owwo.....", "...owwwo....", "...owwwwo...",
                "...owwwwo...", "...owwwo....", "...owwo.....", "...owo......", "...oo.......", "............"});
        ICONS.put("again", new String[]{
                "............", "....oooo....", "...owwwwo.o.", "..owoooowowo", "..owo...owwo", "..owo..owwwo",
                "..owo..ooooo", "..owo.......", "..owoooowo..", "...owwwwo...", "....oooo....", "............"});
    }

    /** @return an icon pixel's colour (0 = clear): o outline, w white, l light, s / S stone, b / B wood, y / a / A amber, c / C cyan, g / G grass, d / D dirt */
    public static int iconColor(char c) {
        return switch (c) {
            case 'o' -> 0xFF202020;
            case 'w' -> 0xFFFFFFFF;
            case 'l' -> 0xFFC8C8C8;
            case 's' -> 0xFF8E8E8E;
            case 'S' -> 0xFF5C5C5C;
            case 'b' -> 0xFFB58A55;
            case 'B' -> 0xFF7A5530;
            case 'y' -> 0xFFFFE680;
            case 'a' -> 0xFFFFB31A;
            case 'A' -> 0xFFB07010;
            case 'c' -> 0xFF40E6FF;
            case 'C' -> 0xFF1E8FA8;
            case 'g' -> 0xFF6CB44A;
            case 'G' -> 0xFF3F7F2E;
            case 'd' -> 0xFF8B5E3C;
            case 'D' -> 0xFF5E3F27;
            default -> 0;
        };
    }

    /** @return a callout's accent colour from what it points at: amber gaps / air / edit nodes, cyan connect / selection / preview, grey built, else green */
    public static int calloutColor(String text) {
        if (text.endsWith(".gap") || text.endsWith(".air") || text.endsWith(".filled") || text.endsWith("_node") || text.endsWith(".handle")) return 0xFFFFB31A;
        if (text.endsWith(".connect") || text.endsWith(".open_end") || text.endsWith(".whole") || text.endsWith(".route_found")) return 0xFF40E6FF;
        if (text.endsWith(".locked")) return 0xFF8C8C8C;
        return 0xFF4DFF4D;
    }

    private Ponder() {
    }

    private static Step s(String topic, int n) {
        return new Step("mccitybuilder.ponder." + topic + "." + n);
    }

    /** A route step: hut A's door faces east onto (0, 0), hut B's north onto (2L, 2L). */
    private static Step huts(int n) {
        return s("route", n).hut("0", "0", 0).hut("2L", "2L", 3);
    }

    private static void topic(String id, String tool, Step... steps) {
        TOPICS.add(new Topic(id, tool, List.of(steps)));
    }


    /** How long a wheel tick's step takes to show (fraction of the step). */
    private static final float TICK_EASE = 0.06f;

    /** @return how far the segment ({@code whole}) or the hovered piece has stepped up by fraction {@code t} of the step, in blocks (eased) */
    public static float lift(Step st, boolean whole, float t) {
        float sum = 0;
        for (float[] k : st.ticks) if ((k[1] == 1) == whole) sum += ease((t - k[0]) / TICK_EASE);
        return sum;
    }

    /** @return how many ticks of that kind have happened by fraction {@code t} */
    public static int ticksDone(Step st, boolean whole, float t) {
        int n = 0;
        for (float[] k : st.ticks) if ((k[1] == 1) == whole && t >= k[0]) n++;
        return n;
    }

    /** Where the cursor is, in cells: {@code down} the button is held, {@code ripple} a click's progress (0..1, -1 none), {@code glide} how far the last leg of its path is done (0..1). */
    public record Pos(double x, double z, boolean down, float ripple, float glide) {
    }

    private static double[] cell(Wp w, int longest, int cw, int ch) {
        return new double[]{coord(w.x(), longest, cw, ch), coord(w.z(), longest, cw, ch)};
    }

    private static float ease(float t) {
        t = Math.max(0, Math.min(1, t));
        return t < 0.5f ? 4 * t * t * t : 1 - (float) Math.pow(-2 * t + 2, 3) / 2;
    }

    /** @return the click time of waypoint {@code i} of {@code n} in a step (fraction of it): the last at 0.5 for one, a little later for each more */
    private static float clickTime(int i, int n) {
        return (0.5f + 0.1f * (n - 1)) * (i + 1) / n;
    }

    /** @return when the step's last click (or a drag's release) lands, as a fraction of the step; -1 when its cursor clicks nowhere */
    public static float clickAt(Step st) {
        for (int i = st.path.size() - 1; i >= 0; i--) if (st.path.get(i).kind() == 'c' || st.path.get(i).kind() == 'r') return clickTime(i, st.path.size());
        return -1;
    }

    /**
     * The cursor's whole motion as a pure function of the step and time, so one step hands over to the next with no jump:
     * it starts from where the nearest earlier step with a cursor left it (the first one: a few cells off its first
     * waypoint), glides (eased) to each waypoint in turn, clicks where told (a ripple, the button down a moment) and
     * stays there. A drag ({@code p} then {@code d}) holds the button down to the end of the step.
     *
     * @param t the fraction of the step played (0..1)
     * @return null when this step has no cursor
     */
    public static Pos cursorAt(Topic tp, int step, float t, int longest, int cw, int ch) {
        return cursorAt(tp, step, t, (k, w) -> cell(w, longest, cw, ch));
    }

    /** {@link #cursorAt}, a waypoint of step k at the cell {@code cellAt} gives (the scene's: a fitted end moved) */
    public static Pos cursorAt(Topic tp, int step, float t, java.util.function.BiFunction<Integer, Wp, double[]> cellAt) {
        List<Wp> path = tp.steps().get(step).path;
        if (path.isEmpty()) return null;
        double[] from = null;
        for (int k = step - 1; k >= 0 && from == null; k--) {
            List<Wp> pp = tp.steps().get(k).path;
            if (!pp.isEmpty()) from = cellAt.apply(k, pp.get(pp.size() - 1));
        }
        double[] first = cellAt.apply(step, path.get(0));
        if (from == null) from = new double[]{first[0] + 5, first[1] + 5};
        int n = path.size();
        double[] at = from;
        boolean down = false;
        float ripple = -1;
        boolean holding = false;
        for (int i = 0; i < n; i++) {
            Wp w = path.get(i);
            double[] to = cellAt.apply(step, w);
            float c = clickTime(i, n), arrive = c - 0.05f, begin = i == 0 ? 0 : clickTime(i - 1, n) + 0.06f;
            boolean last = i == n - 1;
            if (t < arrive) {
                float u = t < begin ? 0 : ease((t - begin) / (arrive - begin));
                // Gliding: the button is down only while a press holds it (a drag), never left over from a click; no ripple once the leg began.
                boolean gliding = t >= begin;
                return new Pos(at[0] + (to[0] - at[0]) * u, at[1] + (to[1] - at[1]) * u, holding, gliding ? -1 : ripple, last ? u : 0);
            }
            at = to;
            ripple = -1;
            holding = w.kind() == 'p' || w.kind() == 'd' || w.kind() == 'r';
            if (w.kind() == 'c') {
                down = t >= c && t < c + 0.2f;
                if (t >= c && t < c + 0.4f) ripple = (t - c) / 0.4f;
            } else if (w.kind() == 'p' || w.kind() == 'd') down = t >= c;
            else if (w.kind() == 'r') {
                holding = false;
                down = t < c;
            }
            // Waiting at this waypoint for its click (or the next leg): stay.
            if (t < (last ? 2 : clickTime(i, n) + 0.06f)) break;
        }
        return new Pos(at[0], at[1], down, ripple, 1);
    }

    /** @return a coordinate's cells: a number, or terms of {@code L} (the longest straight) and numbers ({@code 2L-1}) */
    public static int coord(String s, int longest) {
        return coord(s, longest, 2 * longest, longest + 2);
    }

    /** {@link #coord}, with the connect topic's loop (fitted by the screen): {@code W} its width, {@code H} its depth */
    public static int coord(String s, int longest, int w, int h) {
        int sum = 0;
        for (String t : s.replace("-", "+-").split("\\+")) {
            if (t.isEmpty()) continue;
            if (t.endsWith("L") || t.endsWith("W") || t.endsWith("H")) {
                String k = t.substring(0, t.length() - 1);
                int unit = t.endsWith("L") ? longest : t.endsWith("W") ? w : h;
                sum += (k.isEmpty() ? 1 : k.equals("-") ? -1 : Integer.parseInt(k)) * unit;
            } else sum += Integer.parseInt(t);
        }
        return sum;
    }

    /** A segment spec read: ends in cells, its options. */
    public record Seg(int x0, int z0, int x1, int z1, boolean fit, boolean fill, int height, int dy, boolean gap, boolean ghost, boolean flip, boolean gate) {
        public Seg(int x0, int z0, int x1, int z1, boolean fit, boolean fill, int height, int dy, boolean gap) {
            this(x0, z0, x1, z1, fit, fill, height, dy, gap, false, false, false);
        }

        /** @return this with its ends at (x0, z0) and (x1, z1) */
        public Seg at(int x0, int z0, int x1, int z1) {
            return new Seg(x0, z0, x1, z1, fit, fill, height, dy, gap, ghost, flip, gate);
        }
    }

    /** @return the spec ({@link Ponder} class doc) with {@code longest} for L */
    public static Seg seg(String spec, int longest) {
        return seg(spec, longest, 2 * longest, longest + 2);
    }

    /** {@link #seg} with the loop's W / H ({@link #coord(String, int, int, int)}) */
    public static Seg seg(String spec, int longest, int w, int h) {
        String[] t = spec.trim().split(" +");
        boolean fit = false, fill = false, gap = false, ghost = false, flip = false, gate = false;
        int height = Plan.FOLLOW, dy = 0;
        for (int i = 4; i < t.length; i++)
            switch (t[i]) {
                case "~" -> fit = true;
                case "fill" -> fill = true;
                case "gap" -> gap = true;
                case "ghost" -> ghost = true;
                case "flip" -> flip = true;
                case "gate" -> gate = true;
                case "follow" -> height = Plan.FOLLOW;
                case "flat" -> height = Plan.FLAT;
                case "chain" -> height = Plan.CHAIN;
                case "smooth" -> height = Plan.SMOOTH;
                default -> {
                    if (!t[i].startsWith("dy=")) throw new IllegalArgumentException("ponder spec: " + spec);
                    dy = Integer.parseInt(t[i].substring(3));
                }
            }
        return new Seg(coord(t[0], longest, w, h), coord(t[1], longest, w, h), coord(t[2], longest, w, h), coord(t[3], longest, w, h), fit, fill, height, dy, gap, ghost, flip, gate);
    }

    /** @return the plate's ground level at a cell: 0, or one block up every three cells east on a slope */
    public static int ground(String kind, int x, int z) {
        return kind.equals("slope") ? Math.max(0, Math.floorDiv(x, 3)) : 0;
    }

    /** @return every lang key the scenes use: topic titles, captions, callouts, key caps */
    public static List<String> langKeys() {
        List<String> out = new ArrayList<>();
        for (Topic t : TOPICS) {
            out.add("mccitybuilder.ponder." + t.id() + ".title");
            out.add("mccitybuilder.ponder." + t.id() + ".summary");
            for (Step s : t.steps()) {
                out.add(s.caption);
                for (Callout c : s.callouts) out.add(c.text());
                for (String k : s.keys) if (k.startsWith("#")) out.add("mccitybuilder.hint.key." + k.substring(1));
            }
        }
        return out.stream().distinct().toList();
    }
}
