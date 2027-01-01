package com.volcanicmg.mccitybuilder;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Client settings, and the server's (synced to clients when they join). */
public final class Config {
    public static final ModConfigSpec CLIENT_SPEC;
    public static final ModConfigSpec.BooleanValue SHOW_HINTS;
    public static final ModConfigSpec.BooleanValue ALL_HINTS;
    public static final ModConfigSpec.BooleanValue LINE_TIPS_SEEN;
    public static final ModConfigSpec.IntValue ROAD_RAISE;
    public static final ModConfigSpec.IntValue WALL_RAISE;
    public static final ModConfigSpec.BooleanValue FLY_TIP_SEEN;
    public static final ModConfigSpec.BooleanValue ROUTE_TIP_SEEN;
    public static final ModConfigSpec.IntValue ROUTE_MAX_LENGTH;
    public static final ModConfigSpec.DoubleValue ROUTE_TURN_COST;
    public static final ModConfigSpec.DoubleValue PAN_SPEED;
    public static final ModConfigSpec.DoubleValue FAST_PAN;
    public static final ModConfigSpec.BooleanValue EDGE_PAN;
    public static final ModConfigSpec.BooleanValue FOLLOW_TERRAIN;
    public static final ModConfigSpec.DoubleValue TURN_SPEED;
    public static final ModConfigSpec.DoubleValue MIN_HEIGHT;
    public static final ModConfigSpec.BooleanValue ZOOM_TO_CURSOR;
    public static final ModConfigSpec.BooleanValue SHOW_CITIZENS;
    public static final ModConfigSpec.BooleanValue SHOW_STAFFING;
    public static final ModConfigSpec.BooleanValue SHOW_UNLOADED_BUILDINGS;
    public static final ModConfigSpec.EnumValue<BuildMode> BUILD_MODE;
    public static final ModConfigSpec.IntValue PLANNER_GUI_SCALE;
    public static final ModConfigSpec.BooleanValue HIDE_PANELS_WHILE_PLACING;
    public static final ModConfigSpec SERVER_SPEC;
    public static final ModConfigSpec.BooleanValue PLANNER_REMOTE_INVENTORIES;
    public static final ModConfigSpec.BooleanValue STRICT_INVENTORY_REACH;

    static {
        ModConfigSpec.Builder c = new ModConfigSpec.Builder();
        SHOW_HINTS = c.comment("Show the controls guide in planner view (toggled with its ? button).").define("showHints", true);
        FLY_TIP_SEEN = c.comment("The first-person camera's how-to card was shown (set false to see it again).").define("flyTipSeen", false);
        ROAD_RAISE = c.comment("Road tool: how many blocks above (or below, negative) the ground new roads start (the panel's Raise row; Shift + wheel before the first click).").defineInRange("roadStartHeight", 1, -16, 16);
        WALL_RAISE = c.comment("Wall tool: the same for new walls.").defineInRange("wallStartHeight", 0, -16, 16);
        LINE_TIPS_SEEN = c.comment("The road / wall tool's first-use tips were shown (set false to see them again).").define("lineTipsSeen", false);
        ROUTE_TIP_SEEN = c.comment("The road tool's Route tip was shown (set false to see it again).").define("routeTipSeen", false);
        ROUTE_MAX_LENGTH = c.comment("Route (road tool): the longest road it plans between two clicks, blocks.").defineInRange("routeMaxLength", 256, 32, 1024);
        ROUTE_TURN_COST = c.comment("Route (road tool): how much it avoids turns, as blocks of extra road one turn is worth (0: turns are free).")
                .defineInRange("routeTurnCost", 12.0, 0.0, 64.0);
        ALL_HINTS = c.comment("The controls guide lists every control, not only the main ones (its All / Less button).").define("allHints", false);
        PAN_SPEED = c.comment("Camera pan speed in blocks per second at 20 blocks above the ground (it scales with height).")
                .defineInRange("panSpeed", 24.0, 4.0, 200.0);
        FAST_PAN = c.comment("Pan speed multiplier while Shift is held (WASD and edge pan).").defineInRange("fastPanMultiplier", 3.0, 1.0, 10.0);
        MIN_HEIGHT = c.comment("Lowest camera height above the ground at the screen centre that zooming reaches, blocks.")
                .defineInRange("minHeight", 10.0, 2.0, 64.0);
        TURN_SPEED = c.comment("Q/E turn speed, degrees per second.").defineInRange("turnSpeed", 90.0, 15.0, 360.0);
        ZOOM_TO_CURSOR = c.comment("Scrolling also moves toward / away from the point under the mouse.").define("zoomToCursor", false);
        EDGE_PAN = c.comment("Pan when the mouse touches the screen edge.").define("edgePan", true);
        FOLLOW_TERRAIN = c.comment("Keep the camera's height above the land: it glides up over hills and plateaus and down into valleys (a broad, slow terrain baseline under the camera; trees, buildings and small bumps don't move it). Off: you set an absolute altitude; terrain only pushes the camera up when it would get too close.")
                .define("followTerrain", true);
        SHOW_CITIZENS = c.comment("Planner overlay: show citizens as job-coloured markers (builders always show as hammer badges).").define("showCitizens", true);
        SHOW_STAFFING = c.comment("Planner overlay: show 'assigned/slots' over huts and outline under-staffed ones.").define("showStaffing", true);
        SHOW_UNLOADED_BUILDINGS = c.comment("Planner overlay: buildings beyond your render distance (chunks your client hasn't loaded) show their outline, and the nearest 16 their blocks as a preview.")
                .define("showUnloadedBuildings", true);
        BUILD_MODE = c.comment("Creative only: what City Builder's build actions do. INSTANT pastes at once; BUILDERS_FREE makes builder work orders whose material requests the server fills for free (needs City Builder on the server, else like BUILDERS); BUILDERS makes the survival work orders, materials from the colony.")
                .defineEnum("creativeBuildMode", BuildMode.INSTANT);
        PLANNER_GUI_SCALE = c.comment("GUI scale for City Builder's screens (planner, Fix joints, piece sets, guide), so a large game GUI scale can leave more map in view: its own scale, independent of the game's (as large as the window allows, like the game's own setting); 0 = the same as the game's. Takes effect the next time one of them opens.")
                .defineInRange("plannerGuiScale", 0, 0, 8);
        HIDE_PANELS_WHILE_PLACING = c.comment("The side panels hide so the map shows while a road or wall is being drawn (first click until right-click / Esc) and while a hut or decoration follows the cursor (they come back once it is dropped); the toolbar and controls guide stay, and Show Menu brings them back sooner.")
                .define("hidePanelsWhilePlacing", true);
        CLIENT_SPEC = c.build();
        ModConfigSpec.Builder s = new ModConfigSpec.Builder();
        PLANNER_REMOTE_INVENTORIES = s.comment("Survival players may open huts' and citizens' windows (and so their inventories) from City Builder's planner, however far away. Off: the planner's Open, O key, queue rows and citizen markers don't open them in survival (creative always may). Only City Builder's own UI: MineColonies' windows are untouched (see strictInventoryReach).")
                .define("plannerRemoteInventories", false);
        STRICT_INVENTORY_REACH = s.comment("Closes every citizen, hut, rack and grave inventory a survival player opens from beyond reach, server-wide: also MineColonies' own remote windows (a citizen's inventory from the town hall list, a warehouse rack). Off: MineColonies' remote windows work as usual.")
                .define("strictInventoryReach", false);
        SERVER_SPEC = s.build();
    }

    /** @return the server's {@link #PLANNER_REMOTE_INVENTORIES}, false when it isn't known (a server without City Builder) */
    public static boolean plannerRemoteInventories() {
        try {
            return PLANNER_REMOTE_INVENTORIES.get();
        } catch (IllegalStateException e) {
            return false;
        }
    }

    /** How creative build actions run (survival always uses builders). */
    public enum BuildMode {
        INSTANT, BUILDERS_FREE, BUILDERS
    }

    private Config() {
    }
}
