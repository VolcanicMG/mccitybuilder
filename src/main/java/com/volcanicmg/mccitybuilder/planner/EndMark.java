package com.volcanicmg.mccitybuilder.planner;

import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * The pure part of the snap-endpoint markers (the rings the road / wall tool draws on open ends): which state an end is in,
 * the joint a new segment would make there, how well it fits, how big the marker is for a camera height, and a badge's text
 * cut to its box.
 */
public final class EndMark {
    /** An open end's marker: faint (idle), near (the cursor is coming: bright, pulsing, capture radius and pull line), snapped, blocked (can't join). */
    public enum State { FAINT, NEAR, SNAPPED, BLOCKED }

    /** The joint's verdict as the joint check sorts it: fits (green), minor (grey), a real problem (amber). */
    public enum Verdict { FITS, MINOR, PROBLEM }

    /** The cursor counts as near an end within this many capture radii. */
    public static final double NEAR_RADII = 3;

    private EndMark() {
    }

    /** @return true when the cursor (cx, cz) is within {@code radii} capture radii {@code r} of the cell centre (ex + 0.5, ez + 0.5) */
    public static boolean near(double cx, double cz, int ex, int ez, double r, double radii) {
        double dx = cx - (ex + 0.5), dz = cz - (ez + 0.5);
        return dx * dx + dz * dz <= r * radii * r * radii;
    }

    /**
     * @param match the least match of the runs meeting the joint (1 = continuous); {@code gapAir} a run stops at the joint's box
     * @return a real problem for a gap (a slit nothing fills), minor below a clean match, else fits
     */
    public static Verdict verdict(double match, boolean gapAir) {
        return gapAir || match < 0.6 ? Verdict.PROBLEM : match < 0.9 ? Verdict.MINOR : Verdict.FITS;
    }

    /**
     * @param arms the directions (0 east, 1 south, 2 west, 3 north) segments already leave the end in; {@code incoming} the
     *             direction the new segment would leave in (toward where it comes from)
     * @return the joint the new segment makes there: "straight" (it just continues), "corner" (an L), "tee", "cross" or "tower"
     */
    public static String joint(Set<Integer> arms, int incoming, boolean tower) {
        java.util.Set<Integer> all = new java.util.TreeSet<>(arms);
        all.add(incoming);
        if (tower && all.size() >= 2) return "tower";
        return switch (all.size()) {
            case 1 -> "end";
            case 2 -> arms.contains((incoming + 2) % 4) ? "straight" : "corner";
            case 3 -> "tee";
            default -> "cross";
        };
    }

    /** @return the marker's scale for a camera {@code above} blocks over the ground: 1 close up, growing to 3 far out so it stays findable */
    public static double scale(double above) {
        return 1 + Math.max(0, Math.min(2, (above - 8) / 22));
    }

    /** @return {@code text} cut with an ellipsis to at most {@code maxPx} wide (the badge's box is sized to what it draws, never wider than its maximum) */
    public static String fit(String text, int maxPx, ToIntFunction<String> width) {
        if (width.applyAsInt(text) <= maxPx) return text;
        int n = text.length();
        while (n > 0 && width.applyAsInt(text.substring(0, n) + "…") > maxPx) n--;
        return text.substring(0, n) + "…";
    }
}
