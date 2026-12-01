package com.volcanicmg.mccitybuilder;

import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The joint audit: every bundled pack x road / wall family x level x joint case, run through every joint check (the
 * editor's overlap / nofit / offcentre / opening / towergap / througharms, the self-check's wallCornerTurns / noOverhang /
 * tShiftCentred, road corners facing their runs, off-axis arms, zigzag chains) and written as a markdown table.
 * {@code ./gradlew jointAudit [-Pout=docs/joint-audit-tables.md]}.
 */
public final class JointAudit {
    /** One finding: the pack, the family without its level, the case, the issue and its numbers. */
    record Row(String pack, String family, String level, String name, String issue, String numbers) {
    }

    private JointAudit() {
    }

    public static void main(String[] args) throws Exception {
        List<JointCases.Case> all = JointCases.allLevels();
        Map<String, Integer> casesPer = new TreeMap<>();
        for (var cs : all) casesPer.merge(pack(cs), 1, Integer::sum);
        write(args.length > 0 ? Path.of(args[0]) : Path.of("build/joint-audit.md"), rows(all), casesPer);
    }

    /** @return every finding of every case in {@code all} ({@link JointCases#allLevels}) and the zigzag chains */
    static List<Row> rows(List<JointCases.Case> all) throws Exception {
        List<Row> rows = new ArrayList<>();
        for (var cs : all) issues(cs, (issue, nums) -> add(rows, cs, issue, nums));
        zigzag(rows);
        return rows;
    }

    /** @return the findings that are defects (not the informational {@code -ok} ones) counted per "pack issue" */
    static Map<String, Integer> counts(List<Row> rows) {
        Map<String, Integer> m = new TreeMap<>();
        for (Row r : rows) if (!r.issue().endsWith("-ok")) m.merge(r.pack() + " " + r.issue(), 1, Integer::sum);
        return m;
    }

    private static String pack(JointCases.Case cs) {
        return cs.family().substring(0, cs.family().indexOf(' '));
    }

    private static String fam(JointCases.Case cs) {
        String f = cs.family().substring(cs.family().indexOf(' ') + 1);
        return f.replaceAll(" L\\d+$", "");
    }

    private static String lvl(JointCases.Case cs) {
        var m = java.util.regex.Pattern.compile(" L(\\d+)$").matcher(cs.family());
        return m.find() ? m.group(1) : "?";
    }

    private static void add(List<Row> rows, JointCases.Case cs, String issue, String numbers) {
        rows.add(new Row(pack(cs), fam(cs), lvl(cs), cs.name(), issue, numbers));
    }

    static void issues(JointCases.Case cs, java.util.function.BiConsumer<String, String> emit) {
        boolean road = fam(cs).startsWith("infrastructure") || fam(cs).contains("road");
        int[] jb = cs.jointBox();
        boolean tower = cs.jointPath().toLowerCase(java.util.Locale.ROOT).contains("tower");
        if (!cs.butt()) {
            boolean overlap = false, opening = false, nofit = false, off = false;
            StringBuilder nums = new StringBuilder();
            for (var r : cs.runs()) {
                PieceLayout.Grid s = r.straight();
                int run = r.out() % 2 == 0 ? s.sx() : s.sz(), width = r.out() % 2 == 0 ? s.sz() : s.sx();
                var f = r.fit();
                boolean o = PieceLayoutAlign.destructiveAt(new int[]{0, 0}, r.out(), jb, cs.joint(), s, width, run, f.shift(), f.depth());
                boolean op = PieceLayoutAlign.openingAt(new int[]{0, 0}, r.out(), jb, cs.joint(), s, width, run, f.shift(), f.depth(), road);
                boolean nf = f.depth() >= 0 ? f.match() < 0.3 : op;
                int lat = r.out() % 2 == 0 ? 1 : 0;
                int offc = Math.abs(r.box()[lat] + r.box()[lat + 2] - jb[lat] - jb[lat + 2]);
                overlap |= o;
                opening |= op;
                nofit |= nf;
                off |= offc > 2;
                if (o || op || nf || offc > 2)
                    nums.append(String.format("%c:%s%s%s%s match %.2f depth %d shift %d; ", "ESWN".charAt(r.out()), o ? "overlap " : "", op ? "opening " : "", nf ? "nofit " : "", offc > 2 ? "off " + offc / 2.0 + " " : "",
                            f.match(), f.depth(), f.shift()));
            }
            String n = nums.toString();
            if (overlap) emit.accept("overlap", n);
            if (opening) emit.accept(tower ? "towergap" : "opening", n);
            if (nofit) emit.accept("nofit", n);
            // An arm off its joint's centre that still meets the joint's arm well is the piece's own design (a corner flush with its outer edge).
            if (off) emit.accept(nofit ? "offcentre" : "offcentre-ok", n);
        }
        // Through arms (a T / cross's opposite arms of one straight on one line).
        if ((cs.name().startsWith("T") || cs.name().startsWith("cross")) && !cs.butt())
            for (var a : cs.runs())
                for (var b : cs.runs())
                    if (b.out() == (a.out() + 2) % 4 && a.out() < b.out() && java.util.Arrays.equals(a.straight().ids(), b.straight().ids())) {
                        double ca = SelfCheck.endCentre(a), cb = SelfCheck.endCentre(b);
                        if (Math.abs(ca - cb) > 0.5) emit.accept("througharms", String.format("%c/%c centres %.1f vs %.1f", "ESWN".charAt(a.out()), "ESWN".charAt(b.out()), ca, cb));
                    }
        // Wall corner turns, noOverhang (as the self-check).
        if (fam(cs).contains("walls") && cs.runs().size() == 2 && cs.name().startsWith("L-") && !cs.name().contains("tower")) {
            PieceLayout.Grid j = cs.joint(), t1 = j.turned(1);
            if (!(t1.sx() == j.sx() && java.util.Arrays.equals(t1.ids(), j.ids()))) {
                List<Integer> outs = new ArrayList<>();
                for (var r : cs.runs()) outs.add(r.out());
                double[] ac = com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints.armClosed(j, outs, cs.runs().get(0).straight(), false);
                double best = 0, worst = 1;
                boolean contact = false;
                for (var r : cs.runs()) {
                    contact |= r.fit().depth() >= 0;
                    best = Math.max(best, r.fit().match());
                    worst = Math.min(worst, r.fit().match());
                }
                if ((!contact || best < 0.3 || worst < 0.5) && ac[1] - ac[0] > 0.15)
                    emit.accept("wallCornerTurns", String.format("arm %.2f closed %.2f runs %.2f-%.2f", ac[0], ac[1], worst, best));
            }
        }
        for (var r : cs.runs()) {
            if (r.fit().depth() >= 0 || cs.butt()) continue;
            int d = r.out(), lat0 = d % 2 == 0 ? 1 : 0, lat1 = lat0 + 2;
            if (r.box()[lat1] - r.box()[lat0] > jb[lat1] - jb[lat0]) continue;
            int trim = Math.max(r.straight().inset((d + 1) % 4), r.straight().inset((d + 3) % 4));
            if (!(r.box()[lat0] >= jb[lat0] - trim && r.box()[lat1] <= jb[lat1] + trim)) emit.accept("noOverhang", "run " + "ESWN".charAt(d) + " touches nothing, sticks out of the joint's span");
        }
        if (JointCases.CLOSED.contains(cs)) emit.accept("cornerFacing", "a closed side faces a run, another turn has none");
        // Off-axis arms: the visible end profile's centre vs the drawn line's axis (the joint cell).
        for (var r : cs.runs()) {
            double c = SelfCheck.endCentre(r);
            // A run touching nothing has no match to trade against its axis: it continues the straight's end over the joint.
            if (cs.butt() || Math.abs(c) <= 0.5 || r.fit().depth() < 0) continue;
            int lat = r.out() % 2 == 0 ? 1 : 0;
            double boxC = (r.box()[lat] + r.box()[lat + 2]) / 2.0;
            String kind;
            if (Math.abs(boxC) <= 0.5) kind = "piece-asym";
            else {
                // Would the arm sit on the axis just as well? Same run, box moved onto the axis.
                int[] b = r.box().clone();
                int sh = (int) Math.round(-boxC);
                b[lat] += sh;
                b[lat + 2] += sh;
                double on = JointCases.measure(cs, new JointCases.Run(r.out(), r.straight(), r.fit(), b));
                kind = on >= r.fit().match() - 0.05 ? "avoidable" : "follows-joint";
                if (kind.equals("avoidable")) emit.accept("offAxis", String.format("%c arm centre %.1f (box %.1f), on axis match %.2f vs %.2f", "ESWN".charAt(r.out()), c, boxC, on, r.fit().match()));
                else emit.accept("offAxis-ok", String.format("%c arm centre %.1f (box %.1f), on axis match %.2f vs %.2f", "ESWN".charAt(r.out()), c, boxC, on, r.fit().match()));
                continue;
            }
            emit.accept("offAxis-ok", String.format("%c arm centre %.1f (piece's own profile off its box), box %.1f", "ESWN".charAt(r.out()), c, boxC));
        }
    }

    /** Corner, straight, corner of the opposite turn: the shared straight must sit on one line inside both corners' boxes. */
    private static void zigzag(List<Row> rows) throws Exception {
        try {
            for (int n : new TreeSet<>(levels())) {
                JointCases.level = n;
                for (var en : JointCases.packs().entrySet())
                    for (String famKey : JointCases.classify(en.getKey()).keySet())
                        for (boolean flip : new boolean[]{false, true})
                            for (int e : new int[]{1, 3}) {
                                int f = 4 - e;
                                var a = JointCases.lay(en.getKey(), famKey, new int[]{e, 0}, new int[]{(e + 2) % 4, 0}, flip);
                                var b = JointCases.lay(en.getKey(), famKey, new int[]{2, f}, new int[]{0, f}, flip);
                                if (a.isEmpty() || b.isEmpty()) continue;
                                var ca = a.get(0);
                                var cb = b.get(0);
                                var ra = ca.runs().stream().filter(r -> r.out() == 0).findFirst().orElseThrow();
                                var rb = cb.runs().stream().filter(r -> r.out() == 2).findFirst().orElseThrow();
                                int[] ja = ca.jointBox(), jbx = cb.jointBox();
                                String nums = String.format("A run z %d..%d in box %d..%d; B run z %d..%d in box %d..%d", ra.box()[1], ra.box()[3], ja[1], ja[3], rb.box()[1], rb.box()[3], jbx[1], jbx[3]);
                                String name = (e == 1 ? "right-left" : "left-right") + (flip ? "-flipped" : "");
                                String famName = famKey.substring(famKey.indexOf(':') + 1);
                                Row base = new Row(en.getKey(), famName, "" + n, "zigzag " + name, "", "");
                                boolean same = ra.box()[1] == rb.box()[1] && ra.box()[3] == rb.box()[3];
                                // Hard: a corner's arm band leaves the other corner's box (the straight can't sit inside both).
                                boolean inside = ra.box()[1] >= jbx[1] && ra.box()[3] <= jbx[3] && rb.box()[1] >= ja[1] && rb.box()[3] <= ja[3];
                                if (!same || !inside) rows.add(new Row(base.pack(), base.family(), base.level(), base.name(), inside ? "zigzagOffset" : "zigzagOutside", nums));
                            }
            }
        } finally {
            JointCases.level = 0;
        }
    }

    private static java.util.Set<Integer> levels() throws Exception {
        java.util.TreeSet<Integer> numbers = new java.util.TreeSet<>();
        for (var ps : JointCases.packs().values()) for (var p : ps) numbers.add(p.number());
        return numbers;
    }

    private static void write(Path out, List<Row> rows, Map<String, Integer> casesPer) throws Exception {
        // Collapse levels: same pack / family / case / issue / numbers listed once with its levels.
        Map<String, List<String>> lv = new java.util.LinkedHashMap<>();
        Map<String, Row> first = new java.util.LinkedHashMap<>();
        rows.sort(java.util.Comparator.comparing(Row::pack).thenComparing(Row::family).thenComparing(Row::issue).thenComparing(Row::name).thenComparing(r -> Integer.parseInt(r.level().equals("?") ? "0" : r.level())));
        for (Row r : rows) {
            String k = r.pack() + "|" + r.family() + "|" + r.name() + "|" + r.issue() + "|" + r.numbers();
            lv.computeIfAbsent(k, x -> new ArrayList<>()).add(r.level());
            first.putIfAbsent(k, r);
        }
        Map<String, Map<String, Integer>> count = new TreeMap<>();
        for (Row r : rows) count.computeIfAbsent(r.pack(), k -> new TreeMap<>()).merge(r.issue(), 1, Integer::sum);
        StringBuilder sb = new StringBuilder("## Counts per pack (case x level findings; offAxis-ok is informational)\n\n");
        TreeSet<String> issues = new TreeSet<>();
        count.values().forEach(m -> issues.addAll(m.keySet()));
        sb.append("| pack | cases |");
        for (String i : issues) sb.append(' ').append(i).append(" |");
        sb.append("\n|---|---|").append("---|".repeat(issues.size())).append('\n');
        for (var e : casesPer.entrySet()) {
            sb.append("| ").append(e.getKey()).append(" | ").append(e.getValue()).append(" |");
            for (String i : issues) sb.append(' ').append(count.getOrDefault(e.getKey(), Map.of()).getOrDefault(i, 0)).append(" |");
            sb.append('\n');
        }
        // One row per pack / family / issue: the cases (levels they occur at) and the numbers of the first one.
        Map<String, List<Row>> groups = new java.util.LinkedHashMap<>();
        for (Row r : rows) if (!r.issue().endsWith("-ok")) groups.computeIfAbsent(r.pack() + "|" + r.family() + "|" + r.issue(), k -> new ArrayList<>()).add(r);
        sb.append("\n## Findings (one row per pack / family / issue; cases deduplicated over levels)\n\n| pack | family | issue | cases | levels | example |\n|---|---|---|---|---|---|\n");
        for (var g : groups.values()) {
            Row r = g.get(0);
            TreeSet<String> names = new TreeSet<>();
            TreeSet<Integer> lvls = new TreeSet<>();
            for (Row x : g) {
                names.add(x.name());
                if (!x.level().equals("?")) lvls.add(Integer.parseInt(x.level()));
            }
            String nm = names.size() > 6 ? String.join(", ", new ArrayList<>(names).subList(0, 6)) + " +" + (names.size() - 6) : String.join(", ", names);
            sb.append("| ").append(r.pack()).append(" | ").append(r.family()).append(" | ").append(r.issue()).append(" | ").append(names.size()).append(": ").append(nm).append(" | ")
                    .append(lvls.toString().replaceAll("[\\[\\]]", "")).append(" | ").append(r.name()).append(": ").append(r.numbers().replace("|", "/")).append(" |\n");
        }
        Files.createDirectories(out.toAbsolutePath().getParent());
        Files.writeString(out, sb.toString());
        System.out.println("joint audit: " + rows.size() + " findings, " + first.size() + " distinct rows -> " + out);
        System.out.println(sb.substring(0, sb.indexOf("## Findings")));
    }
}
