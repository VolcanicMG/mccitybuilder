package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What the plan still needs against what is at hand: totals per tab (road / wall pieces of planned, unbuilt lines;
 * huts and decorations), shortfall math and the rows of the Materials panel. Pure; the requirement lists themselves come
 * from {@link Costs} (the palette's logic), so the numbers agree.
 */
public final class Materials {
    public enum Tab { ALL, ROADS, HUTS }

    /** One item: how many are needed, at hand, and missing (never negative). */
    public record Row(String item, int need, int have, int missing) {
    }

    /** A tab's rows (most missing first), its item total and its shortfall total. */
    public record View(List<Row> rows, int need, int missing) {
    }

    private Materials() {
    }

    /** @return {@code a} and {@code b} summed per item into a new map */
    public static Map<String, Integer> merge(Map<String, Integer> a, Map<String, Integer> b) {
        Map<String, Integer> out = Costs.newMap();
        a.forEach((k, v) -> Costs.add(out, k, v));
        b.forEach((k, v) -> Costs.add(out, k, v));
        return out;
    }

    /** One item's stock by source: the player's inventory, the colony's warehouses, the builders' own huts and citizens. */
    public record Have(int you, int warehouse, int builders) {
        public int total() {
            return you + warehouse + builders;
        }
    }

    /** @return the three sources of one item (each map counted once, a missing item is 0) */
    public static Have have(String item, Map<String, Integer> you, Map<String, Integer> warehouse, Map<String, Integer> builders) {
        return new Have(you.getOrDefault(item, 0), warehouse.getOrDefault(item, 0), builders.getOrDefault(item, 0));
    }

    /** @return every item's total over the three sources, each source counted once (the Have column) */
    public static Map<String, Integer> total(Map<String, Integer> you, Map<String, Integer> warehouse, Map<String, Integer> builders) {
        return merge(merge(you, warehouse), builders);
    }

    /** @return the per-item {warehouse, builders} counts (the server's reply) from the two source maps */
    public static Map<String, int[]> pair(Map<String, Integer> warehouse, Map<String, Integer> builders) {
        Map<String, int[]> out = new java.util.LinkedHashMap<>();
        warehouse.forEach((k, v) -> out.computeIfAbsent(k, x -> new int[2])[0] += v);
        builders.forEach((k, v) -> out.computeIfAbsent(k, x -> new int[2])[1] += v);
        return out;
    }

    /**
     * @param format the lang string with three %s: "you %s · warehouse %s · builders %s"
     * @return the breakdown shown when hovering a row's Have, numbers grouped ("1,200")
     */
    public static String breakdown(String format, Have h) {
        return String.format(java.util.Locale.ROOT, format, String.format(java.util.Locale.ROOT, "%,d", h.you()), String.format(java.util.Locale.ROOT, "%,d", h.warehouse()),
                String.format(java.util.Locale.ROOT, "%,d", h.builders()));
    }

    /**
     * @param maxChars the room (characters of the column) for the number
     * @return {@code n} grouped ("1,234,567"), or shortened ("1.2M", "12k") when that doesn't fit
     */
    public static String compact(int n, int maxChars) {
        String full = String.format(java.util.Locale.ROOT, "%,d", n);
        if (full.length() <= maxChars) return full;
        int a = Math.abs(n);
        String s = a >= 1_000_000 ? (a >= 10_000_000 ? (a / 1_000_000) + "M" : String.format(java.util.Locale.ROOT, "%.1fM", a / 1_000_000.0))
                : a >= 10_000 ? (a / 1000) + "k" : String.format(java.util.Locale.ROOT, "%.1fk", a / 1000.0);
        return (n < 0 ? "-" : "") + s;
    }

    /** @return the tab's rows against {@code have}: missing first, then the larger need, then by name */
    public static View view(Map<String, Integer> roads, Map<String, Integer> huts, Tab tab, Map<String, Integer> have) {
        Map<String, Integer> need = tab == Tab.ROADS ? roads : tab == Tab.HUTS ? huts : merge(roads, huts);
        List<Row> rows = new ArrayList<>();
        int total = 0, missing = 0;
        for (Map.Entry<String, Integer> e : need.entrySet()) {
            int h = have.getOrDefault(e.getKey(), 0), m = Math.max(0, e.getValue() - h);
            rows.add(new Row(e.getKey(), e.getValue(), h, m));
            total += e.getValue();
            missing += m;
        }
        rows.sort((a, b) -> a.missing != b.missing ? Integer.compare(b.missing, a.missing) : a.need != b.need ? Integer.compare(b.need, a.need) : a.item.compareTo(b.item));
        return new View(rows, total, missing);
    }

    /** @param last when this player last asked (null = never) @return whether a request now is allowed, {@code gapMs} after the last one */
    public static boolean allowed(Long last, long now, long gapMs) {
        return last == null || now - last >= gapMs;
    }
}
