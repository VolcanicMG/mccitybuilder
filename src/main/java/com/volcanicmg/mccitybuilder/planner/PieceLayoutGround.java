package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayout.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutHeights.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutSlopes.*;
import static com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops.*;

/**
 * Where a road / wall piece sits relative to the terrain: each piece's own ground-anchor vote and the set offsets. Pure.
 */
public final class PieceLayoutGround {
    private PieceLayoutGround() {
    }

    /**
     * What one road / wall piece's geometry says its ground anchor offset should be (its anchor goes {@code offset - 1}
     * above the terrain's top block; the layer {@code py - offset} is the ground under it), or null when it has no say.
     * Packs disagree on where the anchor sits (Structurize's default of 1 buries pieces anchored high up). A road's
     * walking surface, its topmost full layer (nearly every cell a block or substitution) that is at least a quarter
     * blocks (not a layer of substitution with a few posts poking through), replaces the
     * terrain's top block. A wall's foundation, its bottom run of full layers, ends just under the terrain's top, but
     * only when the default buries it three layers or more (smaller depths are each pack's own foundation). A
     * {@code groundlevel} tag is a road's surface, or a wall's ground as Structurize uses it.
     *
     * @param ids {@link Grid} ids (AIR, 0 substitution, blocks above 0); @param py the primary offset's y
     * @param tag the {@code groundlevel} tag's offset ({@code -tagY}), or null without one
     */
    public static Integer groundVote(int sx, int sy, int sz, int[] ids, int py, Integer tag, boolean road) {
        if (tag != null) return road ? tag + 1 : tag;
        int area = sx * sz, run = -1, top = -1;
        boolean bottom = true;
        for (int y = 0; y < sy; y++) {
            int filled = 0, solid = 0;
            for (int i = y * area; i < (y + 1) * area; i++) {
                if (ids[i] != Grid.AIR) filled++;
                if (ids[i] > 0) solid++;
            }
            // Full: 95% of the footprint (a stray air cell at a corner doesn't count).
            boolean full = filled * 20 >= area * 19;
            if (bottom && full) run = y;
            else bottom = false;
            if (full && solid * 4 >= area) top = y;
        }
        if (road) return top < 0 ? null : py - top + 1;
        if (run < 0) return null;
        return py - run >= 3 ? py - run : 1;
    }

    /**
     * Each piece's ground anchor offset. A piece in {@code own} takes its own vote; any other piece (walls, road
     * slopes, pieces without a vote) moves with its group: its default (tag, else 1) plus the most common vote minus
     * default among the group's pieces (ties: the smaller shift). A group is a folder and a level / variant number
     * ({@link PieceSets#split}), so a set's authored heights relative to each other stay as they are.
     *
     * @param pieces path → {default offset, vote or null}
     */
    public static java.util.Map<String, Integer> groundOffsets(java.util.Map<String, Integer[]> pieces, java.util.Set<String> own) {
        java.util.Map<String, java.util.Map<Integer, Integer>> votes = new java.util.HashMap<>();
        java.util.function.Function<String, String> group = path -> path.substring(0, Math.max(0, path.lastIndexOf('/'))) + "#"
                + PieceSets.split(path.substring(path.lastIndexOf('/') + 1))[1];
        for (var e : pieces.entrySet())
            if (e.getValue()[1] != null) votes.computeIfAbsent(group.apply(e.getKey()), k -> new java.util.HashMap<>()).merge(e.getValue()[1] - e.getValue()[0], 1, Integer::sum);
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        for (var e : pieces.entrySet()) {
            if (own.contains(e.getKey()) && e.getValue()[1] != null) {
                out.put(e.getKey(), e.getValue()[1]);
                continue;
            }
            int shift = 0, best = 0;
            for (var v : votes.getOrDefault(group.apply(e.getKey()), java.util.Map.of()).entrySet())
                if (v.getValue() > best || v.getValue() == best && v.getKey() < shift) {
                    best = v.getValue();
                    shift = v.getKey();
                }
            out.put(e.getKey(), e.getValue()[0] + shift);
        }
        return out;
    }

    /**
     * @return true for a piece that sits by its own vote ({@link #groundOffsets}): a flat road piece. Slopes, lamps
     * and bridges (whose top full layer is a deck above the road) move with their set instead.
     */
    public static boolean ownGround(String path) {
        return ownGround(path, PieceSets.tool(path));
    }

    /** @param tool the piece's tool with its pack's set-up applied ({@link PieceSets#toolOf}) */
    public static boolean ownGround(String path, String tool) {
        String base = PieceSets.split(path.substring(path.lastIndexOf('/') + 1))[0];
        PieceSets.Role r = PieceSets.role(base);
        return "road".equals(tool) && r != PieceSets.Role.SLOPE && r != PieceSets.Role.OTHER && !base.toLowerCase(java.util.Locale.ROOT).contains("bridge");
    }
}
