package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.Plan.*;
import static com.volcanicmg.mccitybuilder.planner.PlanBuilt.*;
import static com.volcanicmg.mccitybuilder.planner.PlanRoute.*;
import static com.volcanicmg.mccitybuilder.planner.PlanFacing.*;
import static com.volcanicmg.mccitybuilder.planner.PlanMove.*;

/**
 * The plan's saved text: writing entries, lines, joints and built pieces, and reading each row kind back (damaged rows skipped, never thrown).
 */
public final class PlanText {
    private PlanText() {
    }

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

    /** @return the plan as text: a version line, then one line per entry, fields separated by tabs */
    public static String write(List<Entry> entries) {
        return write(entries, List.of());
    }

    /** @return entries, then lines (each prefixed {@code L}) */
    public static String write(List<Entry> entries, List<Line> lines) {
        return write(entries, lines, java.util.Map.of());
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
                        "" + b.bx0(), "" + b.bz0(), "" + b.bx1(), "" + b.bz1(), b.role())).append('\n')
                        // Below the surface: the level of the piece's segment in a row after it (older builds skip it).
                        .append(b.near() == NO_BASE ? "" : "PN\t" + b.near() + "\n");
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
            if (l.fill() && l.near() == NO_BASE) sb.append(String.join("\t", "F", "" + l.x0(), "" + l.z0(), "" + l.x1(), "" + l.z1())).append('\n');
        // Faced by the planner (its own row type too): without one a line's side is the player's.
        for (Line l : lines)
            if (l.faced() && l.near() == NO_BASE) sb.append(String.join("\t", "A", "" + l.x0(), "" + l.z0(), "" + l.x1(), "" + l.z1())).append('\n');
        // Follow ground with slopes: its own row (not a new height-mode number), so older builds load plain Follow.
        for (Line l : lines)
            if (l.slopes() && l.near() == NO_BASE) sb.append("S\t").append(lineKey(l.x0(), l.z0(), l.x1(), l.z1())).append('\n');
        // Below the surface, its own row too (older builds put it on the surface): the floor level at the segment's start, which
        // of the segments with these ends it is, and its fill / faced / slopes flags.
        java.util.Map<String, Integer> nth = new java.util.HashMap<>();
        for (Line l : lines) {
            String k = lineKey(l.x0(), l.z0(), l.x1(), l.z1());
            int n = nth.merge(k, 1, Integer::sum);
            if (l.near() != NO_BASE) sb.append(String.join("\t", "U", k, "" + l.near(), "" + n, "" + ((l.fill() ? 1 : 0) | (l.faced() ? 2 : 0) | (l.slopes() ? 4 : 0)))).append('\n');
        }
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
        java.util.Map<String, int[]> near = new java.util.HashMap<>();
        for (String r : rows) {
            String[] f = r.split("\t");
            if (f.length == 5 && f[0].equals("F")) filled.add(f[1].trim() + "," + f[2].trim() + "," + f[3].trim() + "," + f[4].trim());
            if (f.length == 5 && f[0].equals("A")) faced.add(f[1].trim() + "," + f[2].trim() + "," + f[3].trim() + "," + f[4].trim());
            // Follow ground with slopes ("S lineKey").
            if (f.length == 2 && f[0].equals("S")) sloped.add(f[1].trim());
            // Below the surface ("U lineKey level nth flags").
            if (f.length == 5 && f[0].equals("U") && f[2].matches("-?\\d{1,4}") && f[3].matches("\\d{1,4}") && f[4].trim().matches("[0-7]"))
                near.put(f[1] + "#" + f[3], new int[]{Integer.parseInt(f[2]), Integer.parseInt(f[4].trim())});
        }
        java.util.Map<String, Integer> nth = new java.util.HashMap<>();
        for (int i = 1; i < rows.length; i++) {
            String[] f = rows[i].split("\t");
            boolean v3 = f.length == 17 && f[0].equals("L3");
            if (!v3 && (f.length != 12 || !f[0].equals("L2")) || !f[1].equals("road") && !f[1].equals("wall")) continue;
            try {
                int x0 = Integer.parseInt(f[2]), z0 = Integer.parseInt(f[3]), x1 = Integer.parseInt(f[4]), z1 = Integer.parseInt(f[5]);
                String k = lineKey(x0, z0, x1, z1);
                int[] u = near.get(k + "#" + nth.merge(k, 1, Integer::sum));
                if (Math.abs(x1 - x0) + Math.abs(z1 - z0) > MAX_LINE) continue;
                Line l = new Line(f[1], x0, z0, x1, z1, f[6], f[7], Integer.parseInt(f[8]), Integer.parseInt(f[9]), Boolean.parseBoolean(f[10]),
                        Boolean.parseBoolean(f[11].trim()));
                if (v3) {
                    int mode = Integer.parseInt(f[13]), dy = Integer.parseInt(f[14]);
                    int base = Integer.parseInt(f[15]);
                    if (mode < FOLLOW || mode > SMOOTH || Math.abs(dy) > 64 || base != NO_BASE && Math.abs(base) > 4096) continue;
                    l = new Line(l.tool(), x0, z0, x1, z1, l.pack(), l.family(), l.level(), l.variant(), l.towers(), l.gate(), Boolean.parseBoolean(f[12]),
                            mode, dy, base, Boolean.parseBoolean(f[16].trim()), u == null ? filled.contains(k) : (u[1] & 1) != 0,
                            u == null ? faced.contains(k) : (u[1] & 2) != 0, u == null ? sloped.contains(k) : (u[1] & 4) != 0, u == null ? NO_BASE : u[0]);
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
                BuiltPiece b = new BuiltPiece(n[0], n[1], n[2], n[3], f[5], turns, n[5], n[6], n[7], n[8], n[9], n[10], n[11], f[14].trim(), i + 1 < rows.length && rows[i + 1].trim().matches("PN\t-?\\d{1,4}") ? Integer.parseInt(rows[i + 1].trim().substring(3)) : NO_BASE);
                out.computeIfAbsent(b.key(), k -> new ArrayList<>()).add(b);
            } catch (NumberFormatException ignored) {
                // A damaged row: skip it.
            }
        }
        return out;
    }
}
