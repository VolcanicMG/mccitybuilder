package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builder-queue ordering. MineColonies hands out work orders by priority, highest first ({@code WorkManager} sorts
 * by priority reversed), so a list shown top to bottom maps to descending priorities. Pure.
 */
public final class QueueOrder {
    private QueueOrder() {
    }

    /** A work order as the queue panel sees it. */
    public record Entry(int id, int priority) {
    }

    /** @return entries in the order MineColonies would take them: priority descending, then id ascending */
    public static List<Entry> sorted(List<Entry> in) {
        List<Entry> out = new ArrayList<>(in);
        out.sort((a, b) -> a.priority != b.priority ? Integer.compare(b.priority, a.priority) : Integer.compare(a.id, b.id));
        return out;
    }

    /**
     * Moves the entry at {@code from} to {@code to} in the displayed (sorted) order and gives every entry a priority
     * that reproduces the new order (n for the top ... 1 for the bottom).
     *
     * @return work order id → new priority, only for entries whose priority changes (what must be sent)
     */
    public static Map<Integer, Integer> move(List<Entry> displayed, int from, int to) {
        List<Entry> list = new ArrayList<>(displayed);
        if (from < 0 || from >= list.size() || to < 0 || to >= list.size()) return Map.of();
        list.add(to, list.remove(from));
        Map<Integer, Integer> changes = new LinkedHashMap<>();
        for (int i = 0; i < list.size(); i++) {
            int p = list.size() - i;
            if (list.get(i).priority != p) changes.put(list.get(i).id, p);
        }
        return changes;
    }

    /** Builder stages in the order a build goes through them (MineColonies' {@code BuildingProgressStage}). */
    public static final java.util.List<String> STAGES = java.util.List.of("CLEAR", "BUILD_SOLID", "WEAK_SOLID", "CLEAR_WATER",
            "CLEAR_NON_SOLIDS", "DECORATE", "SPAWN");

    /** @return a rough 0..1 progress for a builder stage name (middle of the stage), or -1 when unknown / none */
    public static double stageFraction(String stage) {
        int i = stage == null ? -1 : STAGES.indexOf(stage);
        return i < 0 ? -1 : (i + 0.5) / STAGES.size();
    }

    /**
     * Free materials: the work order a mark funds. Order ids only grow ({@code WorkManager.topWorkOrderId}), so an
     * order older than the mark (someone else's at the same spot) is never taken.
     *
     * @param after the colony's highest work order id when the mark came
     * @param ids   the ids of the orders at the marked site
     * @param taken order ids other marks already fund
     * @return the first order made at the site after the mark (the lowest such id), or 0 while there is none
     */
    public static int fundedOrder(int after, Iterable<Integer> ids, java.util.Set<Integer> taken) {
        int best = 0;
        for (int id : ids) if (id > after && !taken.contains(id) && (best == 0 || id < best)) best = id;
        return best;
    }

    /**
     * How long a free-materials mark waits for its order: a MineColonies window (Upgrade, decoration) may stay open a
     * while; a request already sent makes its order within a hut's building-view wait (15 s) or a queued piece batch.
     */
    public static final long FUND_WINDOW_MS = 300_000, FUND_DIRECT_MS = 60_000;

    /** @return true when a mark that still has no order should go: older than its kind's wait */
    public static boolean fundExpired(boolean window, long ageMs) {
        return ageMs > (window ? FUND_WINDOW_MS : FUND_DIRECT_MS);
    }

    /** What happens to a replaced piece's own open work order when a T / cross replaces it. */
    public enum OldOrder { CANCEL, REFUSE }

    /**
     * A road piece placed but not built yet (its build order still open): the new joint replaces it, so its order is
     * cancelled and the new pieces ordered in its place, but only while no builder has begun it. A started order (or
     * any other kind of order there) is never fought: the replacement is refused until it is done.
     *
     * @param build   the order is the piece's own City Builder build order (recorded there with the same blueprint and
     *                turn); anything else (a player's own decoration order, a removal) is never cancelled
     * @param started a builder has begun it (cleared, or has progress on it)
     */
    public static OldOrder oldOrder(boolean build, boolean started) {
        return build && !started ? OldOrder.CANCEL : OldOrder.REFUSE;
    }

    /**
     * @param before the blocks at a piece's solid cells when it was ordered; @param now the same cells now
     * @return true when at most 2 % of them (at least 1) changed: nothing a builder's start would leave (its clear or
     * first blocks change far more), only stray changes (a block mined, a sapling grown)
     */
    public static boolean untouched(int[] before, int[] now) {
        if (before == null || now == null || before.length != now.length) return false;
        int diff = 0;
        for (int i = 0; i < now.length; i++) if (before[i] != now[i]) diff++;
        return diff <= Math.max(1, now.length / 50);
    }

    /**
     * A replacing batch's new piece at the anchor of an old order it replaces goes after the batch's other new pieces,
     * and only when every one before it was placed: else the old order stays there and a new one beside it could have
     * the old piece laid back over the joint.
     *
     * @param atOldOrder the piece's anchor holds an old order the batch replaces; @param placed new pieces placed so far
     * @param seq the piece's place among the batch's new pieces (0 first)
     */
    public static boolean mayTakeAnchor(boolean atOldOrder, int placed, int seq) {
        return !atOldOrder || placed == seq;
    }

    /** What a watched replacement order (a new piece built over a built road) needs next. */
    public enum ReplaceStep { WAIT, DONE, REORDER, GIVE_UP }

    /** Re-orders of one replacement piece before City Builder stops (a builder that can never finish it). */
    public static final int MAX_REORDERS = 3;

    /**
     * A replacement order's watch (builders take orders in any order and players may cancel them): while its order is
     * open, wait; once it is gone (built or cancelled), done when the new piece stands, or when its box is exactly as it
     * was when ordered (cancelled before the builder touched it: the old road still stands); otherwise the builder
     * stopped partway and the road may have a hole, so the same piece is ordered again, at most {@link #MAX_REORDERS} times.
     *
     * @param open     its work order is still in the colony
     * @param recorded City Builder still records the piece (removed on purpose: never ordered again)
     * @param stands   the new piece's solid blocks stand
     * @param untouched the box's blocks are as they were when it was ordered
     */
    public static ReplaceStep replaceStep(boolean open, boolean recorded, boolean stands, boolean untouched, int reorders) {
        if (open) return ReplaceStep.WAIT;
        if (!recorded || stands || untouched) return ReplaceStep.DONE;
        return reorders < MAX_REORDERS ? ReplaceStep.REORDER : ReplaceStep.GIVE_UP;
    }

    /**
     * @param file the blueprint's file name (a cropped straight's source name); @param tool "road" / "wall" / null
     * @return a replacement order's name in the builder queue, e.g. "T junction (replaces road)"
     */
    public static String replaceName(String file, String tool) {
        String base = file.replace(".blueprint", "");
        String what = switch (PieceSets.role(base)) {
            case TEE -> "T junction";
            case CROSS -> "Crossroads";
            case STRAIGHT -> "wall".equals(tool) ? "Wall" : "Road";
            default -> base.isEmpty() ? "Piece" : Character.toUpperCase(base.charAt(0)) + base.substring(1).replace('_', ' ');
        };
        return what + " (replaces " + ("wall".equals(tool) ? "wall" : "road") + ")";
    }
}
