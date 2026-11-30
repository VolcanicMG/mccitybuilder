package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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

    /** @return the by-hand piece steps in {@code text} (rows {@code O tool x z dy}); damaged rows, zero and out-of-range steps are skipped */
    public static java.util.Map<String, Integer> readPieceDy(String text) {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        if (text == null) return out;
        for (String row : text.split("\n")) {
            String[] f = row.split("\t");
            if (f.length != 5 || !f[0].equals("O")) continue;
            try {
                int d = Integer.parseInt(f[4].trim());
                if (d != 0 && d >= -MAX_PIECE_DY && d <= MAX_PIECE_DY) out.put(f[1] + "@" + Integer.parseInt(f[2]) + "," + Integer.parseInt(f[3]), d);
            } catch (NumberFormatException ignored) {
                // A damaged row: skip it.
            }
        }
        return out;
    }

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

    /** @return the joint types in {@code text} (rows {@code J x z type}); damaged rows and unknown types are skipped */
    public static java.util.Map<Long, Integer> readJoints(String text) {
        java.util.Map<Long, Integer> out = new java.util.HashMap<>();
        if (text == null) return out;
        for (String row : text.split("\n")) {
            String[] f = row.split("\t");
            if (f.length != 4 || !f[0].equals("J")) continue;
            try {
                int t = Integer.parseInt(f[3].trim());
                if (t > J_AUTO && (t & 15) < J_TYPES && t >> 4 <= 8) out.put(cell(Integer.parseInt(f[1]), Integer.parseInt(f[2])), t);
            } catch (NumberFormatException ignored) {
                // A damaged row: skip it.
            }
        }
        return out;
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
     * builds load plain Follow ground).
     */
    public record Line(String tool, int x0, int z0, int x1, int z1, String pack, String family, int level, int variant, boolean towers,
                       boolean gate, boolean flip, int height, int dy, int base, boolean built, boolean fill, boolean faced, boolean slopes) {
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

        /** @return this segment with other ends (a split keeps every option) */
        public Line between(int ax, int az, int bx, int bz) {
            return new Line(tool, ax, az, bx, bz, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, slopes);
        }

        /** @return this segment with side {@code f} chosen by the player (no longer the planner's to turn) */
        public Line withFlip(boolean f) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, f, height, dy, base, built, fill, false, slopes);
        }

        /** @return this segment faced by the planner: side {@code f}, still the planner's to turn */
        public Line faced(boolean f) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, f, height, dy, base, built, fill, true, slopes);
        }

        public Line withHeight(int mode, int d, int b) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, mode, d, b, built, fill, faced, slopes);
        }

        public Line asBuilt() {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, true, fill, faced, slopes);
        }

        /** @return this segment as a plain planned one (its built blocks were taken down) */
        public Line asPlanned() {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, false, fill, faced, slopes);
        }

        public int[][] ends() {
            return new int[][]{{x0, z0}, {x1, z1}};
        }

        public Line with(String family, int level, int variant, boolean towers, boolean gate) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, slopes);
        }

        public Line withFill(boolean f) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, f, faced, slopes);
        }

        public Line withSlopes(boolean s) {
            return new Line(tool, x0, z0, x1, z1, pack, family, level, variant, towers, gate, flip, height, dy, base, built, fill, faced, s);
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
    public enum Build { SEND, OUTSIDE, NO_ITEM, DECO_WINDOW, NEEDS_SERVER, NO_PIECES, LOADING, IN_FLIGHT, REPLACE_PENDING, REPLACE_TOO_BIG }

    /**
     * A segment whose new joint replaces built pieces ({@link #replacesBuilt}), in one server batch of at most
     * {@code max} pieces (Instant: pasted, then the old ones taken down; builder modes: the new pieces ordered over the
     * old ones). A replaced piece whose own builder order is still open stays: that order could run after the new
     * pieces and lay the old piece back over them.
     *
     * @param pending a replaced piece still has an open work order at its anchor
     * @param pieces  the new pieces plus the replaced ones
     * @return {@link Build#SEND}, or why it stays
     */
    public static Build decideReplace(boolean replaces, boolean pending, int pieces, int max) {
        if (!replaces) return Build.SEND;
        if (pending) return Build.REPLACE_PENDING;
        return pieces > max ? Build.REPLACE_TOO_BIG : Build.SEND;
    }

    /**
     * @param orderAt whether an open work order stands at an anchor {x, y, z}
     * @return true when a built piece whose box covers cell c still has an open work order at its anchor
     */
    public static boolean pendingUnder(java.util.Collection<List<BuiltPiece>> built, int[] c, java.util.function.Predicate<int[]> orderAt) {
        for (List<BuiltPiece> ps : built)
            for (BuiltPiece b : ps)
                if (c[0] >= Math.min(b.bx0(), b.bx1()) && c[0] <= Math.max(b.bx0(), b.bx1()) && c[1] >= Math.min(b.bz0(), b.bz1())
                        && c[1] <= Math.max(b.bz0(), b.bz1()) && orderAt.test(new int[]{b.ax(), b.ay(), b.az()})) return true;
        return false;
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

    /** @return the plan as text: a version line, then one line per entry, fields separated by tabs */
    public static String write(List<Entry> entries) {
        return write(entries, List.of());
    }

    /** @return entries, then lines (each prefixed {@code L}) */
    public static String write(List<Entry> entries, List<Line> lines) {
        return write(entries, lines, java.util.Map.of());
    }

    /**
     * A piece of a built segment as it was built: the segment's ends (its key), the blueprint, its turns, anchor and
     * footprint box, and its role. Built segments are never laid out again: these are fixed inputs for new segments.
     */
    public record BuiltPiece(int x0, int z0, int x1, int z1, String path, int turns, int ax, int ay, int az, int bx0, int bz0, int bx1, int bz1, String role) {
        public String key() {
            return lineKey(x0, z0, x1, z1);
        }
    }

    /**
     * @return true when a built (or frozen) joint piece stands on cell c: a new arm there would need another joint piece
     * in its place. A built segment's plain end has none (the new joint is placed at its level).
     */
    public static boolean builtJointAt(java.util.Collection<List<BuiltPiece>> built, int[] c) {
        for (List<BuiltPiece> ps : built)
            for (BuiltPiece b : ps)
                if (java.util.Set.of("CORNER", "INNER", "TEE", "CROSS", "TOWER").contains(b.role()) && c[0] >= Math.min(b.bx0(), b.bx1())
                        && c[0] <= Math.max(b.bx0(), b.bx1()) && c[1] >= Math.min(b.bz0(), b.bz1()) && c[1] <= Math.max(b.bz0(), b.bz1())) return true;
        return false;
    }

    /**
     * The designed overlap of a new joint with a built segment's plain end: a built segment's pieces are frozen, so the
     * joint placed on its free end cell overlaps the frozen end piece (an unbuilt partner would be laid out short of it).
     *
     * @param jointBox   the joint piece's box (x0, z0, x1, z1) of the unbuilt segment {@code unbuilt}
     * @param isJoint    false when the piece of {@code unbuilt} is not a joint piece (never exempt)
     * @param jointLevel the joint's level; it must equal {@code plainLevel}, else it sits above or below the built end's deck
     * @param plain      false when the frozen piece of {@code built} is itself a joint piece (never exempt)
     * @return true when a joint piece of an unbuilt segment overlapping a plain frozen piece of the built segment of the same
     * tool and level is that designed overlap: the joint's box covers an end cell of the built segment that is also an end of
     * the joint's own segment, and no built joint piece stands there
     */
    public static boolean builtEndExempt(Line unbuilt, boolean isJoint, int[] jointBox, int jointLevel, Line built, boolean plain, int plainLevel,
                                         java.util.Collection<List<BuiltPiece>> builtPieces) {
        if (!isJoint || !plain || unbuilt == null || built == null || unbuilt.built() || !built.built() || jointLevel != plainLevel
                || !unbuilt.tool().equals(built.tool())) return false;
        for (int[] e : built.ends()) {
            boolean own = false;
            for (int[] u : unbuilt.ends()) own |= u[0] == e[0] && u[1] == e[1];
            if (own && e[0] >= jointBox[0] && e[0] <= jointBox[2] && e[1] >= jointBox[1] && e[1] <= jointBox[3] && !builtJointAt(builtPieces, e)) return true;
        }
        return false;
    }

    /**
     * Whether a new joint replaces built pieces at its cell (a T into a built road's body, a built T made a cross): a T
     * with two built arms and one new, or a cross with three built arms (the built T) and one new, all of one tool, the
     * joint standing at the built pieces' level. Anything else over built pieces still clashes.
     *
     * @param role the new joint piece's role name; @param builtArms built segments ending at the cell; @param newArms unbuilt ones
     */
    public static boolean replacesBuilt(String role, int builtArms, int newArms, boolean sameTool, boolean sameLevel) {
        if (!sameTool || !sameLevel || newArms != 1) return false;
        return "TEE".equals(role) && builtArms == 2 || "CROSS".equals(role) && builtArms == 3;
    }

    /** @return the index of the built segment of {@code tool} passing through cell c (not at its ends), or -1 */
    public static int builtThrough(List<Line> lines, int[] c, String tool) {
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.built() && l.tool().equals(tool) && inside(l, c)) return i;
        }
        return -1;
    }

    private static boolean inside(Line l, int[] c) {
        return l.z0() == l.z1() && c[1] == l.z0() && c[0] > Math.min(l.x0(), l.x1()) && c[0] < Math.max(l.x0(), l.x1())
                || l.x0() == l.x1() && c[0] == l.x0() && c[1] > Math.min(l.z0(), l.z1()) && c[1] < Math.max(l.z0(), l.z1());
    }

    /**
     * A built T (its frozen piece at c) that a new arm on its open side makes a cross: one built T piece covers c and
     * exactly three built segments of {@code tool} end there.
     */
    public static boolean teeUpgrade(List<Line> lines, java.util.Collection<List<BuiltPiece>> built, int[] c, String tool) {
        int tees = 0, joints = 0;
        for (List<BuiltPiece> ps : built)
            for (BuiltPiece b : ps)
                if (java.util.Set.of("CORNER", "INNER", "TEE", "CROSS", "TOWER").contains(b.role()) && c[0] >= Math.min(b.bx0(), b.bx1())
                        && c[0] <= Math.max(b.bx0(), b.bx1()) && c[1] >= Math.min(b.bz0(), b.bz1()) && c[1] <= Math.max(b.bz0(), b.bz1())) {
                    joints++;
                    if ("TEE".equals(b.role())) tees++;
                }
        int arms = 0;
        for (Line l : lines)
            for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1]) arms += l.built() && l.tool().equals(tool) ? 1 : 100;
        return tees == 1 && joints == 1 && arms == 3;
    }

    /**
     * Splits the built segment passing through c (accepted by {@code ok}, no built joint piece there) into two built
     * halves meeting at c, each keeping the frozen pieces whose box centre lies on its side (re-keyed to it), so a T can
     * be laid into its body; nothing is un-built. @return the index of the first half, or -1
     */
    public static int splitBuilt(List<Line> lines, java.util.Map<String, List<BuiltPiece>> built, int[] c, java.util.function.Predicate<Line> ok) {
        if (builtJointAt(built.values(), c)) return -1;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (!l.built() || !ok.test(l) || !inside(l, c)) continue;
            List<BuiltPiece> ps = built.get(lineKey(l.x0(), l.z0(), l.x1(), l.z1()));
            if (ps == null) return -1;
            Line a = l.between(l.x0(), l.z0(), c[0], c[1]), b = l.between(c[0], c[1], l.x1(), l.z1());
            List<BuiltPiece> pa = new ArrayList<>(), pb = new ArrayList<>();
            boolean alongX = l.z0() == l.z1();
            int sign = Integer.signum(alongX ? l.x1() - l.x0() : l.z1() - l.z0()), at = alongX ? c[0] : c[1];
            for (BuiltPiece q : ps) {
                // Twice the centre, so a half cell counts: on the start's side of c (c itself included) or past it.
                int mid2 = alongX ? q.bx0() + q.bx1() : q.bz0() + q.bz1();
                (sign * (mid2 - 2 * at) <= 0 ? pa : pb).add(q);
            }
            // Never a half without pieces: the piece over c goes to an empty side (the T replaces it anyway); none: no T here.
            if (pa.isEmpty()) moveOver(pb, pa, c);
            if (pb.isEmpty()) moveOver(pa, pb, c);
            if (pa.isEmpty() || pb.isEmpty()) return -1;
            built.remove(lineKey(l.x0(), l.z0(), l.x1(), l.z1()));
            built.put(lineKey(a.x0(), a.z0(), a.x1(), a.z1()), rekey(pa, a));
            built.put(lineKey(b.x0(), b.z0(), b.x1(), b.z1()), rekey(pb, b));
            lines.set(i, a);
            lines.add(i + 1, b);
            return i;
        }
        return -1;
    }

    /**
     * Undoes {@link #splitBuilt}: when both built halves of {@code whole} are in {@code lines} with their pieces
     * unchanged (no piece replaced since), they become {@code whole} again with its pieces. @return the new list, or
     * {@code lines} itself when that isn't so
     */
    public static List<Line> rejoinBuilt(List<Line> lines, java.util.Map<String, List<BuiltPiece>> built, Line whole, List<BuiltPiece> pieces) {
        if (!whole.built() || pieces == null || lines.contains(whole)) return lines;
        for (int k = 0; k < lines.size(); k++) {
            Line a = lines.get(k);
            if (!a.built() || a.x0() != whole.x0() || a.z0() != whole.z0() || !inside(whole, new int[]{a.x1(), a.z1()})) continue;
            Line b = whole.between(a.x1(), a.z1(), whole.x1(), whole.z1());
            int j = lines.indexOf(b);
            if (j < 0 || !a.equals(whole.between(whole.x0(), whole.z0(), a.x1(), a.z1()))) continue;
            List<BuiltPiece> pa = built.get(lineKey(a.x0(), a.z0(), a.x1(), a.z1())), pb = built.get(lineKey(b.x0(), b.z0(), b.x1(), b.z1()));
            if (pa == null || pb == null) continue;
            List<BuiltPiece> both = new ArrayList<>(pa);
            both.addAll(pb);
            if (!new java.util.HashSet<>(rekey(both, whole)).equals(new java.util.HashSet<>(pieces)) || both.size() != pieces.size()) continue;
            List<Line> out = new ArrayList<>(lines);
            out.set(k, whole);
            out.remove(b);
            built.remove(lineKey(a.x0(), a.z0(), a.x1(), a.z1()));
            built.remove(lineKey(b.x0(), b.z0(), b.x1(), b.z1()));
            built.put(lineKey(whole.x0(), whole.z0(), whole.x1(), whole.z1()), pieces);
            return out;
        }
        return lines;
    }

    /**
     * A built branch {@code l} taken down: its joint pieces standing where two or more other built segments of its tool
     * end (a T or cross in a through road) stay, each handed to one of those segments.
     *
     * @return each such piece of {@code ps} and the segment that keeps it
     */
    public static java.util.Map<BuiltPiece, Line> sharedJoints(List<Line> lines, Line l, List<BuiltPiece> ps) {
        java.util.Map<BuiltPiece, Line> out = new java.util.LinkedHashMap<>();
        for (int[] c : l.ends()) {
            List<Line> others = new ArrayList<>();
            for (Line o : lines)
                if (!o.equals(l) && o.built() && o.tool().equals(l.tool()))
                    for (int[] e : o.ends()) if (e[0] == c[0] && e[1] == c[1]) others.add(o);
            if (others.size() < 2) continue;
            for (BuiltPiece b : ps)
                if (java.util.Set.of("CORNER", "INNER", "TEE", "CROSS", "TOWER").contains(b.role()) && c[0] >= Math.min(b.bx0(), b.bx1())
                        && c[0] <= Math.max(b.bx0(), b.bx1()) && c[1] >= Math.min(b.bz0(), b.bz1()) && c[1] <= Math.max(b.bz0(), b.bz1()))
                    out.putIfAbsent(b, others.get(0));
        }
        return out;
    }

    // The piece of {@code from} covering c moves to {@code to}, when {@code from} keeps another.
    private static void moveOver(List<BuiltPiece> from, List<BuiltPiece> to, int[] c) {
        for (BuiltPiece q : from)
            if (from.size() > 1 && c[0] >= Math.min(q.bx0(), q.bx1()) && c[0] <= Math.max(q.bx0(), q.bx1()) && c[1] >= Math.min(q.bz0(), q.bz1())
                    && c[1] <= Math.max(q.bz0(), q.bz1())) {
                from.remove(q);
                to.add(q);
                return;
            }
    }

    /** @return the pieces stored under segment {@code l}'s key */
    public static List<BuiltPiece> rekey(List<BuiltPiece> ps, Line l) {
        List<BuiltPiece> out = new ArrayList<>();
        for (BuiltPiece q : ps)
            out.add(new BuiltPiece(l.x0(), l.z0(), l.x1(), l.z1(), q.path(), q.turns(), q.ax(), q.ay(), q.az(), q.bx0(), q.bz0(), q.bx1(), q.bz1(), q.role()));
        return out;
    }

    /** @return the key built pieces are stored under: the segment's ends */
    public static String lineKey(int x0, int z0, int x1, int z1) {
        return x0 + "," + z0 + "," + x1 + "," + z1;
    }

    /** Drops the built pieces of segments that are no longer built records of the plan. */
    public static void pruneBuilt(java.util.Map<String, List<BuiltPiece>> built, List<Line> lines) {
        java.util.Set<String> keep = new java.util.HashSet<>();
        for (Line l : lines) if (l.built()) keep.add(lineKey(l.x0(), l.z0(), l.x1(), l.z1()));
        built.keySet().retainAll(keep);
    }

    /** @return entries, lines and the joint types chosen per joint cell (rows {@code J x z type}) */
    public static String write(List<Entry> entries, List<Line> lines, java.util.Map<Long, Integer> joints) {
        return write(entries, lines, joints, java.util.Map.of());
    }

    /** @return entries, lines, joint types and the built segments' pieces (rows {@code P}) */
    public static String write(List<Entry> entries, List<Line> lines, java.util.Map<Long, Integer> joints, java.util.Map<String, List<BuiltPiece>> built) {
        return write(entries, lines, joints, built, List.of());
    }

    /**
     * @return all of the above plus survival level targets {x, y, z, level} or {x, y, z, level, builder x, y, z} (rows
     * {@code T}; a builder other than 0,0,0 in its own row {@code TB x y z bx by bz}, so older builds keep the target
     * and only skip the builder)
     */
    public static String write(List<Entry> entries, List<Line> lines, java.util.Map<Long, Integer> joints, java.util.Map<String, List<BuiltPiece>> built,
                               List<int[]> targets) {
        return write(entries, lines, joints, built, targets, java.util.Map.of());
    }

    /**
     * @return the key of the piece of {@code l}'s tool whose box corner is (x, z): the tool and the corner (not the segment's own
     * key, which changes when a segment is split or joined again, so a step survives a branch start, a T and an Undo of either)
     */
    public static String pieceKey(Line l, int x, int z) {
        return l.tool() + "@" + x + "," + z;
    }

    /**
     * @param pieceDy single pieces stepped up or down by hand ({@link #pieceKey} to blocks; rows {@code O lineKey x z dy},
     *                a row type older builds skip, so they load such a plan with every piece at its layout height)
     */
    public static String write(List<Entry> entries, List<Line> lines, java.util.Map<Long, Integer> joints, java.util.Map<String, List<BuiltPiece>> built,
                               List<int[]> targets, java.util.Map<String, Integer> pieceDy) {
        StringBuilder sb = new StringBuilder("mccitybuilder-plan\t" + VERSION + "\n");
        for (int[] t : targets) {
            sb.append("T\t").append(t[0]).append('\t').append(t[1]).append('\t').append(t[2]).append('\t').append(t[3]).append('\n');
            if (t.length >= 7 && (t[4] != 0 || t[5] != 0 || t[6] != 0))
                sb.append(String.join("\t", "TB", "" + t[0], "" + t[1], "" + t[2], "" + t[4], "" + t[5], "" + t[6])).append('\n');
        }
        for (var en : new java.util.TreeMap<>(built).entrySet())
            for (BuiltPiece b : en.getValue())
                sb.append(String.join("\t", "P", "" + b.x0(), "" + b.z0(), "" + b.x1(), "" + b.z1(), b.path(), (b.turns() & 3) + (PieceLayout.mirrorOf(b.turns()) ? "m" : ""), "" + b.ax(), "" + b.ay(), "" + b.az(),
                        "" + b.bx0(), "" + b.bz0(), "" + b.bx1(), "" + b.bz1(), b.role())).append('\n');
        for (var en : new java.util.TreeMap<>(joints).entrySet())
            if (en.getValue() != J_AUTO) sb.append("J\t").append(cellX(en.getKey())).append('\t').append(cellZ(en.getKey())).append('\t').append(en.getValue()).append('\n');
        for (var en : new java.util.TreeMap<>(pieceDy).entrySet()) {
            int at = en.getKey().lastIndexOf('@');
            if (en.getValue() != 0 && at > 0) sb.append("O\t").append(en.getKey().substring(0, at)).append('\t').append(en.getKey().substring(at + 1).replace(',', '\t')).append('\t').append(en.getValue()).append('\n');
        }
        for (Line l : lines)
            sb.append(String.join("\t", "L3", l.tool(), "" + l.x0(), "" + l.z0(), "" + l.x1(), "" + l.z1(), l.pack(), l.family(), "" + l.level(),
                    "" + l.variant(), "" + l.towers(), "" + l.gate(), "" + l.flip(), "" + l.height(), "" + l.dy(), "" + l.base(), "" + l.built())).append('\n');
        // Fill gaps: its own row type (older builds skip rows they don't know; an extra L3 field would drop the line).
        for (Line l : lines)
            if (l.fill()) sb.append(String.join("\t", "F", "" + l.x0(), "" + l.z0(), "" + l.x1(), "" + l.z1())).append('\n');
        // Faced by the planner (its own row type too): without one a line's side is the player's.
        for (Line l : lines)
            if (l.faced()) sb.append(String.join("\t", "A", "" + l.x0(), "" + l.z0(), "" + l.x1(), "" + l.z1())).append('\n');
        // Follow ground with slopes: its own row (not a new height-mode number), so older builds load plain Follow.
        for (Line l : lines)
            if (l.slopes()) sb.append("S\t").append(lineKey(l.x0(), l.z0(), l.x1(), l.z1())).append('\n');
        for (Entry e : entries)
            sb.append(e.single() ? "SP\t" : "").append(String.join("\t", e.isHut() ? e.hut() : "-", e.pack(), e.path(), "" + e.level(), "" + e.x(), "" + e.y(), "" + e.z(), "" + e.rot(),
                    "" + e.minX(), "" + e.minY(), "" + e.minZ(), "" + e.maxX(), "" + e.maxY(), "" + e.maxZ())).append('\n');
        return sb.toString();
    }

    /**
     * @return the survival level targets in {@code text} ({x, y, z, level, builder x, y, z}; rows {@code T}, the builder
     * from a {@code TB} row at the same spot, else 0,0,0 = any); damaged rows and levels outside 1..64 are skipped
     */
    public static List<int[]> readTargets(String text) {
        List<int[]> out = new ArrayList<>();
        if (text == null) return out;
        String[] rows = text.split("\n");
        if (rows.length == 0 || !rows[0].startsWith("mccitybuilder-plan\t")) return out;
        for (String row : rows) {
            String[] f = row.split("\t");
            if (f.length != 5 || !f[0].equals("T")) continue;
            try {
                int[] t = {Integer.parseInt(f[1]), Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4].trim()), 0, 0, 0};
                if (t[3] >= 1 && t[3] <= 64) out.add(t);
            } catch (NumberFormatException ignored) {
                // A damaged row: skip it.
            }
        }
        for (String row : rows) {
            String[] f = row.trim().split("\t");
            if (f.length != 7 || !f[0].equals("TB")) continue;
            try {
                int[] v = new int[6];
                for (int i = 0; i < 6; i++) v[i] = Integer.parseInt(f[i + 1]);
                for (int[] t : out)
                    if (t[0] == v[0] && t[1] == v[1] && t[2] == v[2]) System.arraycopy(v, 3, t, 4, 3);
            } catch (NumberFormatException ignored) {
                // A damaged row: the target keeps any builder.
            }
        }
        return out;
    }

    /** @return the entries in {@code text}; unreadable lines (or a wrong header) are skipped, never thrown */
    public static List<Entry> read(String text) {
        List<Entry> out = new ArrayList<>();
        if (text == null) return out;
        String[] lines = text.split("\n");
        // Plans saved under the mod's old name (ColonyPlanner) read the same.
        if (lines.length == 0 || !lines[0].startsWith("mccitybuilder-plan\t") && !lines[0].startsWith("colonyplanner-plan\t")) return out;
        for (int i = 1; i < lines.length; i++) {
            String[] f = lines[i].split("\t");
            // Single pieces: "SP" then a decoration's fields (one field more: older builds skip the row).
            boolean single = f.length == 15 && f[0].equals("SP") && f[1].equals("-");
            if (single) f = java.util.Arrays.copyOfRange(f, 1, 15);
            else if (f.length != 14) continue;
            try {
                int[] n = new int[11];
                for (int k = 0; k < 11; k++) n[k] = Integer.parseInt(f[3 + k].trim());
                out.add(new Entry(f[0].equals("-") ? null : f[0], f[1], f[2], n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8], n[9], n[10], single));
            } catch (NumberFormatException ignored) {
                // A damaged line: skip it, keep the rest.
            }
        }
        return out;
    }

    /**
     * @return the drawn lines in {@code text} (rows prefixed {@code L3}, or the older {@code L2} without flip / height /
     * built); damaged rows, unknown tools, out-of-range heights and segments
     * longer than {@link #MAX_LINE} are skipped (old {@code L} rows of the vanilla-block tools too)
     */
    public static List<Line> readLines(String text) {
        List<Line> out = new ArrayList<>();
        if (text == null) return out;
        String[] rows = text.split("\n");
        if (rows.length == 0 || !rows[0].startsWith("mccitybuilder-plan\t") && !rows[0].startsWith("colonyplanner-plan\t")) return out;
        // Fill gaps rows ("F x0 z0 x1 z1"): the segments they name fill their gaps.
        java.util.Set<String> filled = new java.util.HashSet<>(), faced = new java.util.HashSet<>(), sloped = new java.util.HashSet<>();
        for (String r : rows) {
            String[] f = r.split("\t");
            if (f.length == 5 && f[0].equals("F")) filled.add(f[1].trim() + "," + f[2].trim() + "," + f[3].trim() + "," + f[4].trim());
            if (f.length == 5 && f[0].equals("A")) faced.add(f[1].trim() + "," + f[2].trim() + "," + f[3].trim() + "," + f[4].trim());
            // Follow ground with slopes ("S lineKey").
            if (f.length == 2 && f[0].equals("S")) sloped.add(f[1].trim());
        }
        for (int i = 1; i < rows.length; i++) {
            String[] f = rows[i].split("\t");
            boolean v3 = f.length == 17 && f[0].equals("L3");
            if (!v3 && (f.length != 12 || !f[0].equals("L2")) || !f[1].equals("road") && !f[1].equals("wall")) continue;
            try {
                int x0 = Integer.parseInt(f[2]), z0 = Integer.parseInt(f[3]), x1 = Integer.parseInt(f[4]), z1 = Integer.parseInt(f[5]);
                if (Math.abs(x1 - x0) + Math.abs(z1 - z0) > MAX_LINE) continue;
                Line l = new Line(f[1], x0, z0, x1, z1, f[6], f[7], Integer.parseInt(f[8]), Integer.parseInt(f[9]), Boolean.parseBoolean(f[10]),
                        Boolean.parseBoolean(f[11].trim()));
                if (v3) {
                    int mode = Integer.parseInt(f[13]), dy = Integer.parseInt(f[14]);
                    int base = Integer.parseInt(f[15]);
                    if (mode < FOLLOW || mode > SMOOTH || Math.abs(dy) > 64 || base != NO_BASE && Math.abs(base) > 4096) continue;
                    l = new Line(l.tool(), x0, z0, x1, z1, l.pack(), l.family(), l.level(), l.variant(), l.towers(), l.gate(), Boolean.parseBoolean(f[12]),
                            mode, dy, base, Boolean.parseBoolean(f[16].trim()), filled.contains(x0 + "," + z0 + "," + x1 + "," + z1),
                            faced.contains(x0 + "," + z0 + "," + x1 + "," + z1), sloped.contains(lineKey(x0, z0, x1, z1)));
                }
                out.add(l);
            } catch (NumberFormatException ignored) {
                // A damaged row: skip it.
            }
        }
        return out;
    }

    /** @return the built pieces in {@code text} (rows {@code P}) by segment key; damaged rows are skipped */
    public static java.util.Map<String, List<BuiltPiece>> readBuilt(String text) {
        java.util.Map<String, List<BuiltPiece>> out = new java.util.HashMap<>();
        if (text == null) return out;
        String[] rows = text.split("\n");
        if (rows.length == 0 || !rows[0].startsWith("mccitybuilder-plan\t")) return out;
        for (int i = 1; i < rows.length; i++) {
            String[] f = rows[i].split("\t");
            if (f.length != 15 || !f[0].equals("P")) continue;
            try {
                int[] n = new int[12];
                int[] at = {1, 2, 3, 4, 6, 7, 8, 9, 10, 11, 12, 13};
                // The turns: "2m" is mirrored; a plain number is quarter turns modulo 4 (0.3.1 wrote 4 / 5 for flipped straights).
                boolean mir = f[6].trim().endsWith("m");
                if (mir) f[6] = f[6].trim().substring(0, f[6].trim().length() - 1);
                for (int k = 0; k < 12; k++) n[k] = Integer.parseInt(f[at[k]].trim());
                int turns = Math.floorMod(n[4], 4) | (mir ? PieceLayout.MIRROR : 0);
                BuiltPiece b = new BuiltPiece(n[0], n[1], n[2], n[3], f[5], turns, n[5], n[6], n[7], n[8], n[9], n[10], n[11], f[14].trim());
                out.computeIfAbsent(b.key(), k -> new ArrayList<>()).add(b);
            } catch (NumberFormatException ignored) {
                // A damaged row: skip it.
            }
        }
        return out;
    }

    /** @return a copy of the joint types with one cell set ({@link #J_AUTO} clears it, a chosen orientation goes too); the given map is untouched */
    public static java.util.Map<Long, Integer> withJoint(java.util.Map<Long, Integer> types, long cell, int type) {
        java.util.Map<Long, Integer> out = new java.util.HashMap<>(types);
        if (type == J_AUTO) out.remove(cell);
        else out.put(cell, type);
        return out;
    }

    /** @return true when segments i and j run along the same axis (straight on through their shared end) */
    public static boolean collinearAt(List<Line> lines, int i, int j) {
        Line a = lines.get(i), b = lines.get(j);
        return (a.z0() == a.z1()) == (b.z0() == b.z1());
    }

    /**
     * Splits the segment that passes through cell {@code c} (not at its ends) into two meeting there, so a branch or a
     * segment ending on it gets a joint. The second half drops a gate. Locked segments (built, or on their way to the
     * server) are never split: their record must stay as it is.
     *
     * @return the index of the split segment (its second half follows it), or -1 when none passes through c
     */
    public static int split(List<Line> lines, int[] c, java.util.function.Predicate<Line> locked) {
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (locked.test(l)) continue;
            boolean onX = l.z0() == l.z1() && c[1] == l.z0() && c[0] > Math.min(l.x0(), l.x1()) && c[0] < Math.max(l.x0(), l.x1());
            boolean onZ = l.x0() == l.x1() && c[0] == l.x0() && c[1] > Math.min(l.z0(), l.z1()) && c[1] < Math.max(l.z0(), l.z1());
            if (!onX && !onZ) continue;
            Line[] h = halves(l, c);
            lines.set(i, h[0]);
            lines.add(i + 1, h[1]);
            return i;
        }
        return -1;
    }

    /**
     * Walls face out to the right of their drawing direction (the battlement side; {@code flip} swaps it). The flip a
     * chain of walls needs to face out, first rule that applies: closed on its own start (a loop), away from the area
     * it encloses; starting (else ending) on another wall, that wall's outside carried on through the joint (a T
     * branch continues the half arriving at it); else away from {@code centre} (the colony's town hall).
     *
     * @param chain  the chain's segments in drawing order
     * @param lines  every planned segment (the chain's own are skipped)
     * @param centre {x, z} of the town hall, or null
     * @return the flip for every segment of the chain, or null when it can't tell (not walls, segments flipped
     * differently, an open chain with no wall to follow and no centre, or the centre on its line)
     */
    public static Boolean outwardFlip(List<Line> chain, List<Line> lines, int[] centre) {
        if (chain.isEmpty()) return null;
        Line first = chain.get(0), last = chain.get(chain.size() - 1);
        for (Line l : chain) if (!l.isWall() || l.flip() != first.flip()) return null;
        if (chain.size() >= 3 && last.x1() == first.x0() && last.z1() == first.z0()) {
            long a = turning(chain, 0, 0);
            if (a != 0) return a > 0;
        }
        Boolean j = joinFlip(chain, lines, first.x0(), first.z0(), true);
        if (j == null) j = joinFlip(chain, lines, last.x1(), last.z1(), false);
        if (j != null || centre == null) return j;
        long a = turning(chain, centre[0], centre[1]);
        return a == 0 ? null : a > 0;
    }

    /**
     * {@link #outwardFlip} for a chain the planner faces out on its own: its segments' current flips don't count (a
     * decision that changed mid-chain turns the whole chain, never leaves it mixed).
     *
     * @param lines every planned segment, the chain's own included
     */
    public static Boolean autoFlip(List<Line> chain, List<Line> lines, int[] centre) {
        List<Line> c = new ArrayList<>(), others = new ArrayList<>(lines);
        for (Line l : chain) c.add(l.withFlip(false));
        others.removeAll(chain);
        return outwardFlip(c, others, centre);
    }

    /** The plan's lines and the chain being drawn, after {@link #faceChain}. */
    public record Faced(List<Line> lines, List<Line> chain) {
    }

    /**
     * After a drop: the chain's segments found again in the plan (a split, a moved end, a refit or a new height made new
     * records: each stale one is replaced by the plan's segments lying along it, in drawing order), then, when the
     * planner faces this chain ({@code auto}: every segment {@link Line#faced}), the chain turned as one
     * ({@link #autoFlip}), a loop through it ({@link #loopFlips}) winning and also turning the loop's other walls the
     * planner faced. Built, locked and player-set walls never turn; a chain holding a locked segment isn't turned.
     */
    public static Faced faceChain(List<Line> lines, List<Line> chain, int[] centre, java.util.function.Predicate<Line> locked, boolean auto) {
        List<Line> ls = new ArrayList<>(lines), ch = new ArrayList<>();
        for (Line r : chain) {
            if (ls.contains(r)) {
                if (!ch.contains(r)) ch.add(r);
                continue;
            }
            List<Line> parts = new ArrayList<>();
            for (Line o : ls) if (!ch.contains(o) && along(r, o)) parts.add(o);
            int d = dirOf(r.x0(), r.z0(), r.x1(), r.z1());
            parts.sort(java.util.Comparator.comparingInt(o -> d == 0 ? o.x0() + o.x1() : d == 2 ? -(o.x0() + o.x1()) : d == 1 ? o.z0() + o.z1() : -(o.z0() + o.z1())));
            ch.addAll(parts);
        }
        // A locked (built / sending) segment can't turn, so the chain isn't turned at all (it stays one side).
        if (!auto || ch.isEmpty() || !ch.stream().allMatch(l -> l.isWall() && l.faced() && !locked.test(l))) return new Faced(ls, ch);
        List<Integer> idx = new ArrayList<>();
        for (Line l : ch) idx.add(ls.indexOf(l));
        Boolean f = autoFlip(ch, ls, centre);
        java.util.Map<Integer, Boolean> loop = loopFlips(ls, idx.get(idx.size() - 1));
        if (loop != null)
            for (int i : idx)
                if (loop.containsKey(i)) {
                    f = loop.get(i);
                    break;
                }
        if (f == null) return new Faced(ls, ch);
        for (int i : idx) ls.set(i, ls.get(i).faced(f));
        if (loop != null)
            for (var e : loop.entrySet()) {
                Line o = ls.get(e.getKey());
                if (!idx.contains(e.getKey()) && o.faced() && !o.built() && !locked.test(o)) ls.set(e.getKey(), o.faced(e.getValue()));
            }
        ch.clear();
        for (int i : idx) ch.add(ls.get(i));
        return new Faced(ls, ch);
    }

    /** @return true when {@code o} lies along {@code r}: same tool, axis line and direction, sharing more than a point */
    private static boolean along(Line r, Line o) {
        if (!o.tool().equals(r.tool()) || dirOf(o.x0(), o.z0(), o.x1(), o.z1()) != dirOf(r.x0(), r.z0(), r.x1(), r.z1())) return false;
        boolean x = r.z0() == r.z1();
        if (x ? o.z0() != r.z0() || o.z1() != r.z0() : o.x0() != r.x0() || o.x1() != r.x0()) return false;
        int a0 = x ? Math.min(r.x0(), r.x1()) : Math.min(r.z0(), r.z1()), a1 = x ? Math.max(r.x0(), r.x1()) : Math.max(r.z0(), r.z1());
        int b0 = x ? Math.min(o.x0(), o.x1()) : Math.min(o.z0(), o.z1()), b1 = x ? Math.max(o.x0(), o.x1()) : Math.max(o.z0(), o.z1());
        return Math.min(a1, b1) > Math.max(a0, b0);
    }

    /**
     * The wall loop through segment {@code i}'s group of connected walls (several chains, or a chain closed onto its own
     * earlier segment): tails pruned, what is left must be one simple cycle.
     *
     * @return per segment index of that cycle, the flip facing out of what it encloses; null when there is no single loop
     */
    public static java.util.Map<Integer, Boolean> loopFlips(List<Line> lines, int i) {
        List<Integer> loop = new ArrayList<>();
        for (int j : connected(lines, i)) if (lines.get(j).isWall()) loop.add(j);
        // Prune tails: segments with an end no other segment of the group shares.
        for (boolean pruned = true; pruned; ) {
            pruned = false;
            for (int k = 0; k < loop.size(); k++)
                if (degree(lines, loop, lines.get(loop.get(k)).x0(), lines.get(loop.get(k)).z0()) < 2
                        || degree(lines, loop, lines.get(loop.get(k)).x1(), lines.get(loop.get(k)).z1()) < 2) {
                    loop.remove(k--);
                    pruned = true;
                }
        }
        if (loop.size() < 3) return null;
        for (int j : loop)
            for (int[] e : lines.get(j).ends()) if (degree(lines, loop, e[0], e[1]) != 2) return null;
        // Walk the cycle from its first segment: each segment forward (x0 -> x1) or back.
        java.util.Map<Integer, Boolean> forward = new java.util.LinkedHashMap<>();
        int cur = loop.get(0);
        int[] at = {lines.get(cur).x1(), lines.get(cur).z1()};
        forward.put(cur, true);
        long area = 0;
        for (int steps = 0; steps < loop.size(); steps++) {
            Line l = lines.get(cur);
            boolean fw = forward.get(cur);
            area += fw ? (long) l.x0() * l.z1() - (long) l.x1() * l.z0() : (long) l.x1() * l.z0() - (long) l.x0() * l.z1();
            int next = -1;
            for (int j : loop)
                if (j != cur && !forward.containsKey(j) && (lines.get(j).x0() == at[0] && lines.get(j).z0() == at[1] || lines.get(j).x1() == at[0] && lines.get(j).z1() == at[1])) next = j;
            if (next < 0) break;
            Line n = lines.get(next);
            boolean nfw = n.x0() == at[0] && n.z0() == at[1];
            forward.put(next, nfw);
            at = nfw ? new int[]{n.x1(), n.z1()} : new int[]{n.x0(), n.z0()};
            cur = next;
        }
        // Not one cycle (two loops sharing nothing but the pruning) or no area.
        if (forward.size() != loop.size() || area == 0) return null;
        java.util.Map<Integer, Boolean> out = new java.util.HashMap<>();
        for (var e : forward.entrySet()) out.put(e.getKey(), e.getValue() == area > 0);
        return out;
    }

    // Segments of the group ending at (x, z).
    private static int degree(List<Line> lines, List<Integer> group, int x, int z) {
        int n = 0;
        for (int j : group) for (int[] e : lines.get(j).ends()) if (e[0] == x && e[1] == z) n++;
        return n;
    }

    /** Shoelace sum around (ox, oz), z south: negative = counter-clockwise on screen = the origin on the walls' left. */
    private static long turning(List<Line> chain, int ox, int oz) {
        long a = 0;
        for (Line l : chain) a += (long) (l.x0() - ox) * (l.z1() - oz) - (long) (l.x1() - ox) * (l.z0() - oz);
        return a;
    }

    /**
     * @param start true: the chain leaves cell (x, z), false: it arrives there
     * @return the flip continuing another wall's outside through (x, z): a wall the chain flows on from (or into) keeps
     * its flip, one met head on the other; null when no other wall is there
     */
    private static Boolean joinFlip(List<Line> chain, List<Line> lines, int x, int z, boolean start) {
        Boolean other = null;
        for (Line o : lines) {
            if (!o.isWall() || chain.contains(o)) continue;
            boolean at0 = o.x0() == x && o.z0() == z, at1 = o.x1() == x && o.z1() == z;
            // Flowing on: from a wall ending here / into one starting here.
            if (start ? at1 : at0) return o.flip();
            if (other == null && (start ? at0 : at1)) other = !o.flip();
            // Onto a wall's body (not split yet): continues the half arriving at the joint.
            if (other == null && !at0 && !at1 && touches(o, new int[]{x, z})) other = o.flip();
        }
        return other;
    }

    /**
     * Auto-connect: the line tool reaches an end {@code target} off its start's axes with two segments, start -> elbow
     * -> target (an L at the elbow, the target end joined). An elbow is usable when neither segment lies along or
     * crosses a segment of the same tool, nothing of that tool is at the elbow, and neither leaves start / enters the
     * target along an arm already there.
     *
     * @param preferDir the first segment's preferred direction (0 east .. 3 north; -1 none): its elbow comes first
     * @return the usable elbows {x, z}, preferred first; empty when start and target share an axis (plain end snapping)
     */
    public static List<int[]> elbows(List<Line> lines, String tool, int[] start, int[] target, int preferDir) {
        List<int[]> out = new java.util.ArrayList<>();
        if (start[0] == target[0] || start[1] == target[1]) return out;
        List<Line> same = new java.util.ArrayList<>();
        for (Line l : lines) if (l.tool().equals(tool)) same.add(l);
        for (int[] e : new int[][]{{target[0], start[1]}, {start[0], target[1]}}) {
            boolean ok = !arms(same, start).contains(dirOf(start[0], start[1], e[0], e[1])) && !arms(same, target).contains(dirOf(target[0], target[1], e[0], e[1]));
            for (Line l : same) ok &= !touches(l, e);
            for (int[][] leg : new int[][][]{{start, e}, {e, target}}) {
                Line run = new Line(tool, leg[0][0], leg[0][1], leg[1][0], leg[1][1], "", "", 0, 0, false, false);
                ok &= crossings(same, run, l -> false).isEmpty();
                for (Line l : same) ok &= !overlaps(l, run) && !diagonalOn(l, run, start, target);
            }
            if (ok) out.add(e);
        }
        if (out.size() == 2 && dirOf(start[0], start[1], out.get(1)[0], out.get(1)[1]) == preferDir) java.util.Collections.reverse(out);
        return out;
    }

    /** @return true when cell c is on axis segment l (ends included) */
    private static boolean touches(Line l, int[] c) {
        return c[0] >= Math.min(l.x0(), l.x1()) && c[0] <= Math.max(l.x0(), l.x1()) && c[1] >= Math.min(l.z0(), l.z1()) && c[1] <= Math.max(l.z0(), l.z1())
                && (l.x0() == l.x1() || l.z0() == l.z1());
    }

    /** @return true when diagonal segment d passes a cell of axis run r other than the route's ends s and t */
    private static boolean diagonalOn(Line d, Line r, int[] s, int[] t) {
        if (d.x0() == d.x1() || d.z0() == d.z1()) return false;
        int n = Math.max(Math.abs(d.x1() - d.x0()), Math.abs(d.z1() - d.z0())), sx = Integer.signum(d.x1() - d.x0()), sz = Integer.signum(d.z1() - d.z0());
        for (int k = 0; k <= n; k++) {
            int[] c = {d.x0() + sx * k, d.z0() + sz * k};
            if (!(c[0] == s[0] && c[1] == s[1]) && !(c[0] == t[0] && c[1] == t[1]) && touches(r, c)) return true;
        }
        return false;
    }

    /** @return true when axis segments a and b lie along each other for two or more cells */
    private static boolean overlaps(Line a, Line b) {
        if (a.x0() != a.x1() && a.z0() != a.z1()) return false;
        boolean ax = a.z0() == a.z1(), bx = b.z0() == b.z1();
        if (ax != bx || (ax ? a.z0() != b.z0() : a.x0() != b.x0())) return false;
        int alo = ax ? Math.min(a.x0(), a.x1()) : Math.min(a.z0(), a.z1()), ahi = ax ? Math.max(a.x0(), a.x1()) : Math.max(a.z0(), a.z1());
        int blo = ax ? Math.min(b.x0(), b.x1()) : Math.min(b.z0(), b.z1()), bhi = ax ? Math.max(b.x0(), b.x1()) : Math.max(b.z0(), b.z1());
        return Math.min(ahi, bhi) > Math.max(alo, blo);
    }

    /**
     * Edit mode's node at cell c (a joint or a free end): draggable only when every segment ending there can move.
     * Dragging a node moves all of them, so a node shared with a built (or sending) segment doesn't drag.
     */
    public static boolean nodeMovable(List<Line> lines, int[] c, java.util.function.Predicate<Line> locked) {
        for (Line l : lines) for (int[] e : l.ends()) if (e[0] == c[0] && e[1] == c[1] && locked.test(l)) return false;
        return true;
    }

    /** @return the directions out of cell {@code c} along the segments ending there (a joint's arms) */
    public static java.util.Set<Integer> arms(List<Line> lines, int[] c) {
        java.util.Set<Integer> out = new java.util.TreeSet<>();
        for (Line l : lines) {
            if (l.x0() == c[0] && l.z0() == c[1] && (l.x1() != c[0] || l.z1() != c[1])) out.add(dirOf(l.x0(), l.z0(), l.x1(), l.z1()));
            if (l.x1() == c[0] && l.z1() == c[1] && (l.x0() != c[0] || l.z0() != c[1])) out.add(dirOf(l.x1(), l.z1(), l.x0(), l.z0()));
        }
        return out;
    }

    /** @return the axis direction from (x0, z0) toward (x1, z1): 0 east, 1 south, 2 west, 3 north */
    private static int dirOf(int x0, int z0, int x1, int z1) {
        return x1 > x0 ? 0 : x1 < x0 ? 2 : z1 > z0 ? 1 : 3;
    }

    /**
     * Intersections: the cells where {@code run} passes through a perpendicular segment of the same tool, inside both
     * (neither's end), in order along the run.
     *
     * Also where the run passes through an existing joint or a segment's end lying across it (the segments end there):
     * the run alone splits there and the joint gains its arms (an L becomes a T, a T a cross).
     *
     * @param locked segments that can't be split (built, sending): crossing one isn't an intersection
     * @return {x, z, state, 1 at segment ends} per crossing; state 0 ok, 1 the crossed segment is locked, 2 a segment
     * already lies along the run there (the run would overlap it)
     */
    public static List<int[]> crossings(List<Line> lines, Line run, java.util.function.Predicate<Line> locked) {
        List<int[]> out = new java.util.ArrayList<>();
        // A diagonal run crosses no axis segment at a cell both share.
        if (run.x0() != run.x1() && run.z0() != run.z1()) return out;
        boolean runX = run.z0() == run.z1();
        for (Line l : lines) {
            if (l == run || !l.tool().equals(run.tool()) || (l.z0() == l.z1()) == runX || l.x0() != l.x1() && l.z0() != l.z1()) continue;
            Line h = runX ? run : l, v = runX ? l : run;
            int x = v.x0(), z = h.z0();
            boolean inH = x > Math.min(h.x0(), h.x1()) && x < Math.max(h.x0(), h.x1()), inV = z > Math.min(v.z0(), v.z1()) && z < Math.max(v.z0(), v.z1());
            if (inH && inV) out.add(new int[]{x, z, locked.test(l) ? 1 : 0, 0});
        }
        // Through segment ends (a joint or a free end) inside the run.
        int d = dirOf(run.x0(), run.z0(), run.x1(), run.z1());
        List<Line> others = new java.util.ArrayList<>();
        // Diagonal segments have no axis end to cross.
        for (Line l : lines) if (l != run && l.tool().equals(run.tool()) && (l.x0() == l.x1() || l.z0() == l.z1())) others.add(l);
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (int[] c : out) seen.add(cell(c[0], c[1]));
        for (Line l : others)
            for (int[] e : l.ends()) {
                boolean inside = runX ? e[1] == run.z0() && e[0] > Math.min(run.x0(), run.x1()) && e[0] < Math.max(run.x0(), run.x1())
                        : e[0] == run.x0() && e[1] > Math.min(run.z0(), run.z1()) && e[1] < Math.max(run.z0(), run.z1());
                if (!inside || !seen.add(cell(e[0], e[1]))) continue;
                java.util.Set<Integer> a = arms(others, e);
                out.add(new int[]{e[0], e[1], a.contains(d) || a.contains((d + 2) % 4) ? 2 : 0, 1});
            }
        out.sort(java.util.Comparator.comparingInt(c -> Math.abs(c[0] - run.x0()) + Math.abs(c[1] - run.z0())));
        return out;
    }

    /**
     * Splits {@code run} (in {@code lines}) and every unlocked segment it passes through at their crossings
     * ({@link #crossings}), so each crossing is a four-way joint.
     *
     * @return the run's parts in order (the run itself when it crosses nothing)
     */
    public static List<Line> splitThrough(List<Line> lines, Line run, java.util.function.Predicate<Line> locked) {
        return splitThrough(lines, run, locked, c -> false);
    }

    /** @param fixedAt cells where nothing may change (a built joint piece stands there): no split there */
    public static List<Line> splitThrough(List<Line> lines, Line run, java.util.function.Predicate<Line> locked, java.util.function.Predicate<int[]> fixedAt) {
        List<Line> parts = new java.util.ArrayList<>(List.of(run));
        boolean runX = run.z0() == run.z1();
        for (int[] c : crossings(lines, run, locked)) {
            if (c[2] != 0 || fixedAt.test(c)) continue;
            Line last = parts.get(parts.size() - 1);
            int i = lines.indexOf(last);
            // A cell already split at (two segments cross there) or a run not in the list: a split would leave a zero-length half.
            if (i < 0 || c[0] == last.x0() && c[1] == last.z0() || c[0] == last.x1() && c[1] == last.z1()) continue;
            // Only the crossed segment: same tool, across the run (never the run itself or another line through the cell).
            split(lines, c, l -> locked.test(l) || parts.contains(l) || !l.tool().equals(run.tool()) || (l.z0() == l.z1()) == runX);
            i = lines.indexOf(last);
            Line[] h = halves(last, c);
            lines.set(i, h[0]);
            lines.add(i + 1, h[1]);
            parts.set(parts.size() - 1, h[0]);
            parts.add(h[1]);
        }
        return parts;
    }

    /**
     * Undoes a split at cell c: the two collinear segments of one kind meeting there (and nothing else) become one again.
     * A chain started on a segment's body splits it at once (the branch's T shows live); if no segment is dropped the
     * split must go, or the plan keeps short pieceless segments (Ethan's rows of joint markers off any wall).
     *
     * @return the lines with the two halves merged, or the same list when c isn't such a split
     */
    public static List<Line> unsplit(List<Line> lines, int[] c) {
        List<Integer> at = new java.util.ArrayList<>();
        for (int i = 0; i < lines.size(); i++) for (int[] e : lines.get(i).ends()) if (e[0] == c[0] && e[1] == c[1]) at.add(i);
        if (at.size() != 2) return lines;
        Line a = lines.get(at.get(0)), b = lines.get(at.get(1));
        boolean ax = a.z0() == a.z1(), bx = b.z0() == b.z1();
        if (ax != bx || a.built() || b.built() || !a.with(a.family(), a.level(), a.variant(), a.towers(), false).between(0, 0, 0, 0)
                .equals(b.with(b.family(), b.level(), b.variant(), b.towers(), false).between(0, 0, 0, 0))) return lines;
        int[] fa = a.x0() == c[0] && a.z0() == c[1] ? new int[]{a.x1(), a.z1()} : new int[]{a.x0(), a.z0()};
        int[] fb = b.x0() == c[0] && b.z0() == c[1] ? new int[]{b.x1(), b.z1()} : new int[]{b.x0(), b.z0()};
        Line m = a.between(fa[0], fa[1], fb[0], fb[1]);
        m = m.with(m.family(), m.level(), m.variant(), m.towers(), a.gate() || b.gate());
        List<Line> out = new java.util.ArrayList<>(lines);
        out.set(at.get(0), m);
        out.remove((int) at.get(1));
        return out;
    }

    /** @return the segment split at cell c (inside it): the gate stays with the half holding the segment's middle */
    private static Line[] halves(Line l, int[] c) {
        Line a = l.between(l.x0(), l.z0(), c[0], c[1]), b = l.between(c[0], c[1], l.x1(), l.z1());
        int mid = (Math.abs(l.x1() - l.x0()) + Math.abs(l.z1() - l.z0())) / 2, at = Math.abs(c[0] - l.x0()) + Math.abs(c[1] - l.z0());
        return mid > at ? new Line[]{a.with(a.family(), a.level(), a.variant(), a.towers(), false), b}
                : new Line[]{a, b.with(b.family(), b.level(), b.variant(), b.towers(), false)};
    }

    /**
     * Edit mode: moves the given points (segment ends, a joint) by (dx, dz). Every segment ending at a moved point
     * follows: along its own axis it just gets longer or shorter; across it, the whole segment shifts, which needs its
     * other end free (no other segment there), else that component of the move is dropped. Segments keep their
     * direction and a length of at least 1; locked ones (built, sending) never move.
     *
     * @return the moved segments (same order), or null when nothing can move
     */
    public static List<Line> move(List<Line> lines, List<int[]> points, int dx, int dz, java.util.function.Predicate<Line> locked) {
        java.util.Set<Long> m = new java.util.HashSet<>();
        for (int[] p : points) m.add(cell(p[0], p[1]));
        java.util.Map<Long, Integer> ends = new java.util.HashMap<>();
        for (Line l : lines) for (int[] e : l.ends()) ends.merge(cell(e[0], e[1]), 1, Integer::sum);
        boolean allowX = true, allowZ = true;
        for (Line l : lines) {
            boolean a = m.contains(cell(l.x0(), l.z0())), b = m.contains(cell(l.x1(), l.z1()));
            if (!a && !b) continue;
            if (locked.test(l)) return null;
            if (a && b) continue;
            int[] other = a ? new int[]{l.x1(), l.z1()} : new int[]{l.x0(), l.z0()};
            boolean otherFree = ends.getOrDefault(cell(other[0], other[1]), 0) == 1;
            if (l.z0() == l.z1() && !otherFree) allowZ = false;
            if (l.x0() == l.x1() && !otherFree) allowX = false;
        }
        int mx = allowX ? dx : 0, mz = allowZ ? dz : 0;
        if (mx == 0 && mz == 0) return null;
        List<Line> out = new ArrayList<>();
        for (Line l : lines) {
            boolean a = m.contains(cell(l.x0(), l.z0())), b = m.contains(cell(l.x1(), l.z1()));
            if (!a && !b) {
                out.add(l);
                continue;
            }
            // The moved end goes all the way; the other end only across the segment's axis (it shifts with it).
            int ox = l.x0() == l.x1() ? mx : 0, oz = l.z0() == l.z1() ? mz : 0;
            int x0 = l.x0() + (a ? mx : ox), z0 = l.z0() + (a ? mz : oz), x1 = l.x1() + (b ? mx : ox), z1 = l.z1() + (b ? mz : oz);
            boolean aligned = x0 == x1 || z0 == z1, same = Integer.signum(x1 - x0) == Integer.signum(l.x1() - l.x0()) && Integer.signum(z1 - z0) == Integer.signum(l.z1() - l.z0());
            if (!aligned || !same || x0 == x1 && z0 == z1) return null;
            out.add(l.between(x0, z0, x1, z1));
        }
        return out;
    }

    /** @return where each of the given points went: before and after are the same segments in the same order */
    public static java.util.Map<Long, int[]> moved(List<Line> before, List<Line> after, List<int[]> points) {
        java.util.Map<Long, int[]> to = new java.util.HashMap<>();
        for (int i = 0; i < before.size() && i < after.size(); i++)
            for (int k = 0; k < 2; k++) {
                int[] a = before.get(i).ends()[k], b = after.get(i).ends()[k];
                for (int[] p : points) if (p[0] == a[0] && p[1] == a[1]) to.put(cell(a[0], a[1]), b);
            }
        return to;
    }

    /** Drops joint types whose cell is no longer any segment's end. */
    public static void pruneJoints(java.util.Map<Long, Integer> joints, List<Line> lines) {
        java.util.Set<Long> ends = new java.util.HashSet<>();
        for (Line l : lines) for (int[] e : l.ends()) ends.add(cell(e[0], e[1]));
        joints.keySet().retainAll(ends);
    }

    /** @return how many segment ends there are at each cell */
    public static java.util.Map<Long, Integer> endCounts(List<Line> lines) {
        java.util.Map<Long, Integer> out = new java.util.HashMap<>();
        for (Line l : lines) for (int[] e : l.ends()) out.merge(cell(e[0], e[1]), 1, Integer::sum);
        return out;
    }

    /** @return the segments connected to segment {@code start} through shared ends (branches, T's and loops included), sorted */
    public static List<Integer> connected(List<Line> lines, int start) {
        List<Integer> out = new ArrayList<>();
        if (start < 0 || start >= lines.size()) return out;
        boolean[] seen = new boolean[lines.size()];
        java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>(List.of(start));
        seen[start] = true;
        while (!q.isEmpty()) {
            int i = q.poll();
            out.add(i);
            for (int[] e : lines.get(i).ends())
                for (int j = 0; j < lines.size(); j++)
                    if (!seen[j])
                        for (int[] f : lines.get(j).ends())
                            if (f[0] == e[0] && f[1] == e[1]) {
                                seen[j] = true;
                                q.add(j);
                                break;
                            }
        }
        java.util.Collections.sort(out);
        return out;
    }

    /**
     * Undo: the segments of a snapshot, without un-building or re-planning what is built or on its way now. Every
     * currently locked segment stays as it is; a snapshot segment sharing a run of cells with one is dropped. A built
     * snapshot segment that is gone now comes back as a plain planned one when its blocks were taken down, else as the
     * built record it was (its blocks still stand).
     *
     * @param takenDown built segments whose removal was sent to the server
     */
    public static List<Line> restore(List<Line> snap, List<Line> now, java.util.function.Predicate<Line> locked, java.util.function.Predicate<Line> takenDown) {
        List<Line> held = new ArrayList<>();
        for (Line l : now) if (locked.test(l)) held.add(l);
        List<Line> out = new ArrayList<>();
        for (Line s : snap) {
            if (held.contains(s)) {
                if (!out.contains(s)) out.add(s);
                continue;
            }
            Line r = s;
            if (s.built()) {
                if (takenDown.test(s)) r = s.asPlanned();
            } else if (locked.test(s)) continue;
            boolean clash = false;
            for (Line h : held) clash |= sharedCells(r, h) >= Math.min(2, cells(r));
            if (!clash) out.add(r);
        }
        for (Line h : held) if (!out.contains(h)) out.add(h);
        return out;
    }

    /** @return how many cells two straight (axis or 45°) segments share */
    public static int sharedCells(Line a, Line b) {
        java.util.Set<Long> on = new java.util.HashSet<>();
        int n = cells(a), dx = Integer.signum(a.x1() - a.x0()), dz = Integer.signum(a.z1() - a.z0());
        for (int i = 0; i < n; i++) on.add(cell(a.x0() + dx * i, a.z0() + dz * i));
        int m = cells(b), ex = Integer.signum(b.x1() - b.x0()), ez = Integer.signum(b.z1() - b.z0()), k = 0;
        for (int i = 0; i < m; i++) if (on.contains(cell(b.x0() + ex * i, b.z0() + ez * i))) k++;
        return k;
    }

    /** @return a segment's length in cells, both ends included */
    public static int cells(Line l) {
        return Math.max(Math.abs(l.x1() - l.x0()), Math.abs(l.z1() - l.z0())) + 1;
    }

    /**
     * A move that keeps every run whole: the delta nearest (dx, dz), within {@code max} of it, for which each segment
     * whose length changes and that has joints at both ends is still filled exactly by its straights (a segment with
     * a free end is re-fitted afterwards, {@link #refitFree}).
     *
     * @param offs per segment, the cells its joints / caps take at {start, end}; @param lens per segment, its straights
     * @return {dx, dz} to use, or null when no position within reach fits
     */
    public static int[] fitMove(List<Line> lines, List<int[]> points, int dx, int dz, java.util.function.Predicate<Line> locked, List<int[]> offs,
                                List<int[]> lens, int max) {
        List<int[]> cand = new ArrayList<>();
        for (int ex = dx - max; ex <= dx + max; ex++) for (int ez = dz - max; ez <= dz + max; ez++) cand.add(new int[]{ex, ez});
        cand.sort(java.util.Comparator.comparingInt(c -> Math.abs(c[0] - dx) + Math.abs(c[1] - dz)));
        for (int[] c : cand) {
            List<Line> m = move(lines, points, c[0], c[1], locked);
            if (m != null && allFit(lines, m, offs, lens)) return c;
        }
        return null;
    }

    /** @return true when every segment of {@code after} whose length changed and whose both ends are joints fits exactly */
    public static boolean allFit(List<Line> before, List<Line> after, List<int[]> offs, List<int[]> lens) {
        java.util.Map<Long, Integer> ends = endCounts(after);
        for (int i = 0; i < after.size() && i < before.size(); i++) {
            Line a = after.get(i);
            if (cells(a) == cells(before.get(i)) || i >= offs.size() || i >= lens.size()) continue;
            boolean fixed = ends.getOrDefault(cell(a.x0(), a.z0()), 0) > 1 && ends.getOrDefault(cell(a.x1(), a.z1()), 0) > 1;
            if (fixed && !LineSnap.exact(cells(a), offs.get(i)[0], offs.get(i)[1], lens.get(i))) return false;
        }
        return true;
    }

    /**
     * Re-fits segments with a free end so their straights fill them exactly: that end moves to the nearest length that
     * fits, growing by preference (up to {@code max}), else shrinking (never below one straight).
     *
     * @param which the segments to re-fit (indices)
     */
    public static List<Line> refitFree(List<Line> lines, java.util.Collection<Integer> which, List<int[]> offs, List<int[]> lens,
                                       java.util.function.Predicate<Line> locked, int max) {
        List<Line> out = new ArrayList<>(lines);
        java.util.Map<Long, Integer> ends = endCounts(lines);
        for (int i : which) {
            if (i < 0 || i >= out.size() || i >= offs.size() || i >= lens.size() || locked.test(out.get(i))) continue;
            Line l = out.get(i);
            boolean free1 = ends.getOrDefault(cell(l.x1(), l.z1()), 0) == 1, free0 = ends.getOrDefault(cell(l.x0(), l.z0()), 0) == 1;
            if (!free0 && !free1) continue;
            int n = cells(l), o0 = offs.get(i)[0], o1 = offs.get(i)[1];
            if (LineSnap.exact(n, o0, o1, lens.get(i))) continue;
            int grow = LineSnap.extension(n, o0, o1, lens.get(i), max), d = grow;
            if (grow < 0) {
                d = 0;
                for (int s = 1; s < n && d == 0; s++) if (LineSnap.exact(n - s, o0, o1, lens.get(i))) d = -s;
            }
            if (d == 0) continue;
            int dx = Integer.signum(l.x1() - l.x0()), dz = Integer.signum(l.z1() - l.z0());
            out.set(i, free1 ? l.between(l.x0(), l.z0(), l.x1() + dx * d, l.z1() + dz * d) : l.between(l.x0() - dx * d, l.z0() - dz * d, l.x1(), l.z1()));
        }
        return out;
    }

    /** @return the plan without one tool's segments that may still change (built and in-flight ones stay) */
    public static List<Line> clearTool(List<Line> lines, String tool, java.util.function.Predicate<Line> locked) {
        List<Line> out = new ArrayList<>();
        for (Line l : lines) if (!l.tool().equals(tool) || locked.test(l)) out.add(l);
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
        return l.height() >= FOLLOW && l.height() <= SMOOTH && Math.abs(l.dy()) <= 64 && (l.base() == NO_BASE || Math.abs(l.base()) <= 4096);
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
