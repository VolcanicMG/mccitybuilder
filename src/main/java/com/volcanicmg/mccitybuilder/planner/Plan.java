package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.PlanText.*;
import static com.volcanicmg.mccitybuilder.planner.PlanBuilt.*;
import static com.volcanicmg.mccitybuilder.planner.PlanRoute.*;
import static com.volcanicmg.mccitybuilder.planner.PlanFacing.*;
import static com.volcanicmg.mccitybuilder.planner.PlanMove.*;

/**
 * A layout plan: ghosts of huts and decorations dropped without building them. Pure: entries, a line-based text
 * format for saving per world and colony, and conflict detection (overlaps with each other or existing buildings,
 * footprint outside the colony's claims).
 */
public final class Plan {
    /**
     * One planned structure. {@code hut} = a hut block id (null for a decoration); {@code path} = the blueprint path at
     * {@code level}; {@code rot} = Structurize RotationMirror ordinal; the box is the footprint in world blocks,
     * inclusive, for the current position and rotation. {@code single}: a road / wall set's piece placed on its own
     * (the Single piece tool; rows {@code SP}, which older builds skip).
     */
    public record Entry(String hut, String pack, String path, int level, int x, int y, int z, int rot,
                        int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean single) {
        public Entry(String hut, String pack, String path, int level, int x, int y, int z, int rot, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            this(hut, pack, path, level, x, y, z, rot, minX, minY, minZ, maxX, maxY, maxZ, false);
        }

        public boolean isHut() {
            return hut != null && !hut.isEmpty();
        }

        /** @return the entry moved by (dx, dy, dz), box included */
        public Entry moved(int dx, int dy, int dz) {
            return new Entry(hut, pack, path, level, x + dx, y + dy, z + dz, rot, minX + dx, minY + dy, minZ + dz, maxX + dx, maxY + dy, maxZ + dz, single);
        }

        /** @return the same entry with a new blueprint path / level / rotation and footprint box */
        public Entry with(String path, int level, int rot, int[] box) {
            return new Entry(hut, pack, path, level, x, y, z, rot, box[0], box[1], box[2], box[3], box[4], box[5], single);
        }

        public int[] box() {
            return new int[]{minX, minY, minZ, maxX, maxY, maxZ};
        }
    }

    /**
     * A drawn road or wall segment from (x0, z0) to (x1, z1), built from a style pack's pieces: the pack, the piece
     * family, the level (level groups) or variant (-1 = varied), towers at its joints, a gate in its middle.
     */
    /**
     * Joint types a joint can be set to: picked automatically, or a tower / outer corner / inner corner / T / cross, or
     * none (butt joint); a free end takes auto (its cap), a tower, an end cap or none.
     */
    public static final int J_AUTO = 0, J_TOWER = 1, J_CORNER = 2, J_INNER = 3, J_TEE = 4, J_CROSS = 5, J_NONE = 6, J_CAP = 7, J_TYPES = 8;

    /**
     * @return the types the joint menu offers for a cell where {@code degree} segment ends meet: a free end gets auto,
     * end cap, tower, none; an L the corners and a tower; a T or cross its piece and a tower; straight on a tower only
     */
    public static List<Integer> menuTypes(int degree, boolean collinear) {
        if (degree <= 1) return List.of(J_AUTO, J_CAP, J_TOWER, J_NONE);
        if (degree >= 4) return List.of(J_AUTO, J_CROSS, J_TOWER, J_NONE);
        // A T may take the cross piece too (three of its arms meet the runs, the fourth stays open).
        if (degree == 3) return List.of(J_AUTO, J_TEE, J_CROSS, J_TOWER, J_NONE);
        return collinear ? List.of(J_AUTO, J_TOWER, J_NONE) : List.of(J_AUTO, J_CORNER, J_INNER, J_TOWER, J_NONE);
    }

    /** @return the key of a joint cell */
    public static long cell(int x, int z) {
        return (long) x << 32 ^ (z & 0xFFFFFFFFL);
    }

    public static int cellX(long k) {
        return (int) (k >> 32);
    }

    public static int cellZ(long k) {
        return (int) k;
    }

    /**
     * @param v a joint cell's value in the joint map (or null): its type ({@link #J_AUTO} ..), plus, from bit 4 up, a
     *          piece orientation chosen for this joint, as its RotationMirror ordinal + 1 ({@link #withOrient}; old builds
     *          read only types under 8, so such a row is new-only: opened in 0.3.1 the joint goes back to auto)
     * @return its type
     */
    public static int jointType(Integer v) {
        return v == null ? J_AUTO : v & 15;
    }

    /** @return a joint cell's chosen piece orientation in the world ({@link PieceLayout#ORIENTS}), or -1 = automatic */
    public static int jointOrient(Integer v) {
        return v == null || v >> 4 == 0 ? -1 : PieceLayout.fromOrdinal((v >> 4) - 1);
    }

    /**
     * @param orient a piece orientation ({@link PieceLayout#ORIENTS}), or -1 = automatic
     * @return a copy of the joint map with the cell's orientation set and its type kept; the given map is untouched
     */
    public static java.util.Map<Long, Integer> withOrient(java.util.Map<Long, Integer> joints, long cell, int orient) {
        java.util.Map<Long, Integer> out = new java.util.HashMap<>(joints);
        int v = jointType(joints.get(cell)) | (orient < 0 ? 0 : (PieceLayout.ordinal(orient) + 1) << 4);
        if (v == J_AUTO) out.remove(cell);
        else out.put(cell, v);
        return out;
    }

    /** Largest step a piece may be moved by hand (blocks, either way): rows beyond it are damaged. */
    public static final int MAX_PIECE_DY = 64;

    /** Drops the by-hand piece steps whose key is not in {@code live} (the unbuilt pieces of a complete layout). @return whether any went */
    public static boolean retainPieceDy(java.util.Map<String, Integer> pieceDy, java.util.Set<String> live) {
        return pieceDy.keySet().removeIf(k -> !live.contains(k));
    }

    /** How far outside a segment's cells a piece's box corner may lie and still be that segment's piece (a piece is at most this wide). */
    private static final int PIECE_REACH = 6;

    /** Drops the by-hand piece steps whose corner lies inside no segment of their tool any more (removed, or an end dragged away). */
    public static void prunePieceDy(java.util.Map<String, Integer> pieceDy, List<Line> lines) {
        pieceDy.keySet().removeIf(k -> {
            int at = k.lastIndexOf('@'), comma = k.lastIndexOf(',');
            if (at <= 0 || comma < at) return true;
            String tool = k.substring(0, at);
            int x, z;
            try {
                x = Integer.parseInt(k.substring(at + 1, comma));
                z = Integer.parseInt(k.substring(comma + 1));
            } catch (NumberFormatException e) {
                return true;
            }
            for (Line l : lines)
                if (l.tool().equals(tool) && x >= Math.min(l.x0(), l.x1()) - PIECE_REACH && x <= Math.max(l.x0(), l.x1()) + PIECE_REACH
                        && z >= Math.min(l.z0(), l.z1()) - PIECE_REACH && z <= Math.max(l.z0(), l.z1()) + PIECE_REACH) return false;
            return true;
        });
    }

    /** A segment's level at a cell; the client sets it (it knows the blocks). */
    public static LineLevels.At levels = (l, x, z) -> l.near();
    /**
     * The segments the line tool doesn't see now: on another level than its cursor ({@link LineLevels}). Everything that
     * matches segments by cell skips them. Empty while the plan and the cursor are on the surface.
     */
    public static java.util.Set<Line> away = java.util.Set.of();

    public static boolean isAway(Line l) {
        return !away.isEmpty() && away.contains(l);
    }

    /** Whether a segment passes cell {x, z} on another level than the run being drawn; the client sets it. */
    public static java.util.function.BiPredicate<Line, int[]> awayAt = (l, c) -> isAway(l);
    /** The same for a built piece. */
    public static java.util.function.BiPredicate<BuiltPiece, int[]> pieceAwayAt = (b, c) -> false;

    /** @return true when the line tool can't meet {@code l} at cell c: ask only for segments that are there */
    public static boolean isAway(Line l, int[] c) {
        return awayAt.test(l, c);
    }

    /** Height modes of a line: each piece on its ground, flat per segment, flat per chain, smoothed (steps of 1). */
    public static final int FOLLOW = 0, FLAT = 1, CHAIN = 2, SMOOTH = 3;
    /** {@link Line#base} when no chain height is fixed yet. */
    public static final int NO_BASE = Integer.MIN_VALUE;

    /**
     * A drawn road / wall segment and its options. {@code flip}: straights and gates turned 180° (a wall's other side
     * out); {@code height}: one of {@link #FOLLOW} .. {@link #SMOOTH}; {@code dy}: blocks added to that height;
     * {@code base}: the chain's shared ground level ({@link #CHAIN}); {@code built}: already built (kept so new
     * segments can snap and join onto it; never built again); {@code fill}: its uncovered cells are closed by a straight
     * cropped to exactly those cells (Fill gaps, opt-in); {@code faced}: the planner set its side (walls face out on
     * their own, {@link #autoFlip}) and the player hasn't changed it, so a loop closed later may turn it (saved as
     * {@code A} rows; lines saved without one, shared or older, count as the player's); {@code slopes}: Follow ground
     * swaps slope pieces in for steps where they fit ({@link PieceLayout#slopeSwaps}; saved as {@code S} rows, older
     * builds load plain Follow ground); {@code near}: drawn below the surface (a cave, under a roof), the floor level at its
     * start, followed from there ({@link LineLevels}); {@link #NO_BASE} on the surface (saved as {@code U} rows).
     */
    public record Line(String tool, int x0, int z0, int x1, int z1, String pack, String family, int level, int variant, boolean towers,
                       boolean gate, boolean flip, int height, int dy, int base, boolean built, boolean fill, boolean faced, boolean slopes, int near) {
        public Line(String tool, int x0, int z0, int x1, int z1, String pack, String family, int level, int variant, boolean towers,
                    boolean gate, boolean flip, int height, int dy, int base, boolean built, boolean fill, boolean faced, boolean slopes) {
            this(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, slopes, NO_BASE);
        }

        public Line(String tool, int x0, int z0, int x1, int z1, String pack, String family, int level, int variant, boolean towers,
                    boolean gate, boolean flip, int height, int dy, int base, boolean built, boolean fill, boolean faced) {
            this(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, false);
        }

        public Line(String tool, int x0, int z0, int x1, int z1, String pack, String family, int level, int variant, boolean towers,
                    boolean gate, boolean flip, int height, int dy, int base, boolean built, boolean fill) {
            this(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, false);
        }

        public Line(String tool, int x0, int z0, int x1, int z1, String pack, String family, int level, int variant, boolean towers,
                    boolean gate, boolean flip, int height, int dy, int base, boolean built) {
            this(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, false);
        }

        public Line(String tool, int x0, int z0, int x1, int z1, String pack, String family, int level, int variant, boolean towers, boolean gate) {
            this(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, false, FOLLOW, 0, NO_BASE, false);
        }

        public boolean isWall() {
            return "wall".equals(tool);
        }

        /** @return this segment with other ends (a split keeps every option; below the surface it goes on at its level there) */
        public Line between(int ax, int az, int bx, int bz) {
            int n = near == NO_BASE || ax == x0 && az == z0 ? near : levels.level(this, ax, az);
            return new Line(tool, ax, az, bx, bz, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, slopes, n);
        }

        /** @return this segment with side {@code f} chosen by the player (no longer the planner's to turn) */
        public Line withFlip(boolean f) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, f, height, dy, base, built, fill, false, slopes, near);
        }

        /** @return this segment faced by the planner: side {@code f}, still the planner's to turn */
        public Line faced(boolean f) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, f, height, dy, base, built, fill, true, slopes, near);
        }

        public Line withHeight(int mode, int d, int b) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, mode, d, b, built, fill, faced, slopes, near);
        }

        public Line asBuilt() {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, true, fill, faced, slopes, near);
        }

        /** @return this segment as a plain planned one (its built blocks were taken down) */
        public Line asPlanned() {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, false, fill, faced, slopes, near);
        }

        public int[][] ends() {
            return new int[][]{{x0, z0}, {x1, z1}};
        }

        public Line with(String family, int level, int variant, boolean towers, boolean gate) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, slopes, near);
        }

        public Line withFill(boolean f) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, f, faced, slopes, near);
        }

        public Line withSlopes(boolean s) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, s, near);
        }

        /** @return this segment on the floor at level {@code n} at its start ({@link #NO_BASE}: on the surface) */
        public Line withNear(int n) {
            return n == near ? this : new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, slopes, n);
        }

        /** @return true when slope pieces may replace its steps: Follow ground with slopes */
        public boolean followSlopes() {
            return slopes && height == FOLLOW;
        }
    }

    /** Longest segment kept when reading a plan (longer ones are damaged or hostile files). */
    public static final int MAX_LINE = 256;

    /** Why an entry can't be built as planned. */
    public enum Conflict { NONE, OVERLAP_PLAN, OVERLAP_BUILDING, OUTSIDE }

    /** What Build all does with one planned item: send it, or keep it in the plan for a reason the player is told. */
    public enum Build { SEND, OUTSIDE, NO_ITEM, DECO_WINDOW, NEEDS_SERVER, NO_PIECES, LOADING, IN_FLIGHT, REPLACE_TOO_BIG }

    /**
     * A segment whose new joint replaces built pieces ({@link #replacesBuilt}), in any build mode, in one server batch
     * of at most {@code max} pieces (Instant: pasted, then the old ones taken down; builder modes: the new pieces
     * ordered over the old ones). A replaced piece's own open build order is the server's to judge
     * ({@link QueueOrder#oldOrder}).
     *
     * @param pieces the new pieces plus the replaced ones
     * @return {@link Build#SEND}, or why it stays
     */
    public static Build decideReplace(boolean replaces, int pieces, int max) {
        return replaces && pieces > max ? Build.REPLACE_TOO_BIG : Build.SEND;
    }

    /**
     * @param outside  the entry is outside the colony's claims
     * @param haveItem survival: the hut item is in the inventory and its research is done
     * @return Build all's decision for a hut or decoration entry
     */
    public static Build decide(boolean outside, boolean creative, boolean server, boolean hut, boolean haveItem) {
        if (outside) return Build.OUTSIDE;
        if (creative) return Build.SEND;
        if (!hut) return server ? Build.SEND : Build.DECO_WINDOW;
        return haveItem ? Build.SEND : Build.NO_ITEM;
    }

    /**
     * @param bad     a piece is outside the claims or runs into a building
     * @param empty   no pieces laid out (still loading, or too short)
     * @param sending  its batches are already on their way
     * @param complete every blueprint of its layout was loaded (else pieces could be missing or a joint wrong)
     * @return Build all's decision for a road / wall segment (pieces always go through the server part)
     */
    public static Build decideLine(boolean server, boolean bad, boolean empty, boolean sending, boolean complete) {
        if (sending) return Build.IN_FLIGHT;
        if (!server) return Build.NEEDS_SERVER;
        if (!complete) return Build.LOADING;
        if (empty) return Build.NO_PIECES;
        return bad ? Build.OUTSIDE : Build.SEND;
    }

    public static final int VERSION = 1;

    private Plan() {
    }

    /**
     * A piece of a built segment as it was built: the segment's ends (its key), the blueprint, its turns, anchor and
     * footprint box, and its role. Built segments are never laid out again: these are fixed inputs for new segments.
     */
    public record BuiltPiece(int x0, int z0, int x1, int z1, String path, int turns, int ax, int ay, int az, int bx0, int bz0, int bx1, int bz1, String role, int near) {
        public BuiltPiece(int x0, int z0, int x1, int z1, String path, int turns, int ax, int ay, int az, int bx0, int bz0, int bx1, int bz1, String role) {
            this(x0, z0, x1, z1, path, turns, ax, ay, az, bx0, bz0, bx1, bz1, role, NO_BASE);
        }

        public String key() {
            return lineKey(x0, z0, x1, z1, near);
        }
    }

    /** @return a copy of the joint types with one cell set ({@link #J_AUTO} clears it, a chosen orientation goes too); the given map is untouched */
    public static java.util.Map<Long, Integer> withJoint(java.util.Map<Long, Integer> types, long cell, int type) {
        java.util.Map<Long, Integer> out = new java.util.HashMap<>(types);
        if (type == J_AUTO) out.remove(cell);
        else out.put(cell, type);
        return out;
    }

    /** @return true when two inclusive boxes share a block */
    public static boolean overlaps(int[] a, int[] b) {
        return a[0] <= b[3] && b[0] <= a[3] && a[1] <= b[4] && b[1] <= a[4] && a[2] <= b[5] && b[2] <= a[5];
    }

    /**
     * @param buildings existing buildings' boxes (inclusive)
     * @param claimed   the colony's claimed chunks ({@link ColonyGeometry#chunk})
     * @return one conflict per entry, in order: outside the claims first, then overlapping a building, then another entry
     */
    public static List<Conflict> conflicts(List<Entry> entries, List<int[]> buildings, Set<Long> claimed) {
        List<Conflict> out = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            Conflict c = Conflict.NONE;
            if (!ColonyGeometry.footprintClaimed(e.minX(), e.minZ(), e.maxX(), e.maxZ(), claimed)) c = Conflict.OUTSIDE;
            else {
                for (int[] b : buildings) if (overlaps(e.box(), b)) c = Conflict.OVERLAP_BUILDING;
                if (c == Conflict.NONE)
                    for (int j = 0; j < entries.size(); j++) if (j != i && overlaps(e.box(), entries.get(j).box())) c = Conflict.OVERLAP_PLAN;
            }
            out.add(c);
        }
        return out;
    }

    /** @return {@code host:port} as typed, normalised: lower case, port 25565 when none, any loopback name as "localhost" */
    public static String addressKey(String typed) {
        String a = typed.trim().toLowerCase(java.util.Locale.ROOT), host = a;
        int port = 25565, c = a.lastIndexOf(':');
        // host:port, [v6]:port; a bare v6 address (several colons) has no port.
        if (a.startsWith("[")) {
            int e = a.indexOf(']');
            host = e < 0 ? a.substring(1) : a.substring(1, e);
            if (e >= 0 && a.length() > e + 2 && a.charAt(e + 1) == ':') port = parsePort(a.substring(e + 2), port);
        } else if (c > 0 && a.indexOf(':') == c) {
            host = a.substring(0, c);
            port = parsePort(a.substring(c + 1), port);
        }
        if (host.equals("localhost") || host.equals("::1") || host.equals("0.0.0.0") || host.startsWith("127.")) host = "localhost";
        return host + ":" + port;
    }

    private static int parsePort(String s, int dflt) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    // ---- shared with colony mates: what a server accepts from a client's plan (the pack itself is checked there) ----

    /** Longest strings, and the biggest box per axis, a shared plan may hold. */
    public static final int MAX_NAME = 256, MAX_PATH = 512, MAX_BOX = 256;

    /** @return true when (x, z) is within {@code reach} blocks of the colony centre (cx, cz) on both axes */
    public static boolean near(int x, int z, int cx, int cz, int reach) {
        return Math.abs((long) x - cx) <= reach && Math.abs((long) z - cz) <= reach;
    }

    /** @return true for a name or path without control characters (no tab or newline can split a saved row), at most {@code max} long */
    public static boolean plain(String s, int max) {
        return s != null && s.length() <= max && !s.matches("(?s).*\\p{Cntrl}.*");
    }

    /**
     * @return true for an entry of a sane shape, wherever it is: plain short names (no tab or newline can split a saved
     * row), a safe blueprint path, a sane level and turn, a box of at most {@link #MAX_BOX} per axis
     */
    public static boolean wellFormed(Entry e) {
        if (e.hut() != null && (e.hut().length() > MAX_NAME || !e.hut().matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))) return false;
        if (e.pack() == null || e.pack().isEmpty() || !plain(e.pack(), MAX_NAME) || !plain(e.path(), MAX_PATH) || PasteRules.badPath(e.path(), 0) != null) return false;
        if (e.level() < 0 || e.level() > 64 || e.rot() < 0 || e.rot() > 7) return false;
        return e.minX() <= e.maxX() && e.minY() <= e.maxY() && e.minZ() <= e.maxZ() && e.maxX() - e.minX() < MAX_BOX && e.maxY() - e.minY() < MAX_BOX
                && e.maxZ() - e.minZ() < MAX_BOX;
    }

    /** @return true for a planned (not built) road / wall segment of a sane shape: plain short names, at most {@link #MAX_LINE} long */
    public static boolean wellFormed(Line l) {
        if (l.built() || !"road".equals(l.tool()) && !"wall".equals(l.tool())) return false;
        if (l.pack() == null || l.pack().isEmpty() || !plain(l.pack(), MAX_NAME) || !plain(l.family(), MAX_NAME)) return false;
        if (Math.abs((long) l.x1() - l.x0()) + Math.abs((long) l.z1() - l.z0()) > MAX_LINE) return false;
        return l.height() >= FOLLOW && l.height() <= SMOOTH && Math.abs(l.dy()) <= 64 && (l.base() == NO_BASE || Math.abs(l.base()) <= 4096)
                && (l.near() == NO_BASE || Math.abs(l.near()) <= 4096);
    }

    /**
     * @return true for a planned entry a server may keep and pass on: {@link #wellFormed}, anchor and box near the
     * colony centre and within the build height
     */
    public static boolean shareable(Entry e, int cx, int cz, int reach, int minY, int maxY) {
        return wellFormed(e) && near(e.x(), e.z(), cx, cz, reach) && near(e.minX(), e.minZ(), cx, cz, reach) && near(e.maxX(), e.maxZ(), cx, cz, reach)
                && e.y() >= minY && e.y() <= maxY && e.minY() >= minY - MAX_BOX && e.maxY() <= maxY + MAX_BOX;
    }

    /** @return true for a planned segment a server may keep and pass on: {@link #wellFormed}, both ends near the centre */
    public static boolean shareable(Line l, int cx, int cz, int reach) {
        return wellFormed(l) && near(l.x0(), l.z0(), cx, cz, reach) && near(l.x1(), l.z1(), cx, cz, reach);
    }
}
