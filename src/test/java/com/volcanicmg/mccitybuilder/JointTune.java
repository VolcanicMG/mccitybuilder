package com.volcanicmg.mccitybuilder;

import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Offline built-in joint tuning for the bundled packs (what the dev client's Auto-fix / deep search does, run over
 * {@link JointCases}): every case the audit flags gets the orientation and per-run alignment with the best total match
 * that lays out clean (no overlap / opening, every run touching with at least {@link #MIN} match and centred, through
 * arms on one line, a road corner's open sides toward its runs), written as a {@code joint|} row into the pack's
 * {@code alignments/<pack name>.txt} (a conflicting {@code align|} row of one of its runs is dropped). A case with no
 * clean alternative is left to the automatic layout and listed. {@code ./gradlew jointTune [-Ponly=<regex on pack>]}.
 */
public final class JointTune {
    static final double MIN = 0.3;
    private static final java.util.Set<String> IGNORED = java.util.Set.of("offAxis-ok", "offAxis", "offcentre-ok");

    private JointTune() {
    }

    /** One tuned arrangement: the orientation, per run fit, and the box. */
    record Pick(int orient, int[] jb, List<JointCases.Run> runs, double score) {
    }

    public static void main(String[] args) throws Exception {
        String only = args.length > 0 ? args[0] : ".*";
        Map<String, Map<String, String>> writes = new TreeMap<>();
        Map<String, List<String>> drops = new TreeMap<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        Map<String, List<String>> failed = new TreeMap<>();
        int tuned = 0;
        for (var cs : JointCases.allLevels()) {
            var cx = JointCases.CTX.get(cs);
            if (cx == null || cs.butt() || cx.role() == PieceSets.Role.END || !cx.pack().matches(only)) continue;
            List<String> bad = new ArrayList<>();
            JointAudit.issues(cs, (i, n) -> {
                if (!IGNORED.contains(i)) bad.add(i);
            });
            if (JointCases.CLOSED.contains(cs)) bad.add("cornerFacing");
            if (bad.isEmpty()) continue;
            Pick p = tune(cs, cx);
            String id = cs.family() + "|" + cs.name();
            if (p == null) {
                failed.computeIfAbsent(cx.pack(), k -> new ArrayList<>()).add(id + " " + bad);
                continue;
            }
            String line = JointCases.pin(cx.pack(), cx.jp().path(), cx.jg().oriented(p.orient()), p.orient(), p.jb(), p.runs(), cx.sg(), cx.st(), cx.dirs(), cx.flip());
            String[] f = line.split("\t");
            if (!seen.add(f[0] + f[1])) continue;
            writes.computeIfAbsent(f[0], k -> new TreeMap<>()).put(f[1], f[2]);
            for (int q = 0; q < cx.outs().length; q++)
                drops.computeIfAbsent(f[0], k -> new ArrayList<>()).add(PieceLayoutAlign.alignKey(cx.jp().path(), p.orient(), cx.st().path(), PieceLayout.straightTurns(cx.st().nativeDir(), cx.dirs()[q], cx.flip()), cx.outs()[q]));
            tuned++;
        }
        for (var e : writes.entrySet()) merge(e.getKey(), e.getValue(), drops.getOrDefault(e.getKey(), List.of()));
        System.out.println("joint tune: " + tuned + " rows written");
        failed.forEach((pack, l) -> {
            System.out.println("no clean alternative, " + pack + " (" + l.size() + "):");
            new java.util.TreeSet<>(l).forEach(x -> System.out.println("  " + x));
        });
    }

    /** @return the best clean arrangement of the case's joint, or null when none exists */
    static Pick tune(JointCases.Case cs, JointCases.Ctx cx) {
        int[] c = {0, 0};
        int n = cx.outs().length;
        List<Integer> outList = new ArrayList<>();
        for (int o : cx.outs()) outList.add(o);
        boolean roadCorner = cs.family().contains("infrastructure") && n == 2 && cx.outs()[0] % 2 != cx.outs()[1] % 2
                && (cx.role() == PieceSets.Role.CORNER || cx.role() == PieceSets.Role.INNER) && cx.sg().sx() != cx.sg().sz();
        boolean anyOpen = false;
        if (roadCorner) for (int k = 0; k < 4; k++) anyOpen |= !PieceLayoutJoints.closedTowardRun(cx.jg().turned(k), outList, cx.sg(), cx.flip());
        Pick best = null;
        for (int o : PieceLayout.ORIENTS) {
            PieceLayout.Grid t = cx.jg().oriented(o);
            if (roadCorner && anyOpen && PieceLayout.mirrorOf(o)) continue;
            if (roadCorner && anyOpen && PieceLayoutJoints.closedTowardRun(t, outList, cx.sg(), cx.flip())) continue;
            int[] jb = JointCases.box(c, cx.outs()[0], t, cx.role(), cx.jp());
            List<List<PieceLayout.Fit>> cand = new ArrayList<>();
            for (int q = 0; q < n; q++) {
                var r = cs.runs().get(q);
                int width = cx.st().across(), run = cx.st().run();
                List<PieceLayout.Fit> ok = new ArrayList<>();
                for (PieceLayout.Fit f : PieceLayoutJoints.ranked(c, r.out(), jb, t, r.straight(), width, run, Math.max(3, width), 400)) {
                    int[] b = PieceLayout.boxes(c, r.out(), f.off(), List.of(run), width, f.shift()).get(0);
                    int lat = r.out() % 2 == 0 ? 1 : 0;
                    if (f.depth() >= 0 && f.match() >= MIN
                            && !PieceLayoutAlign.openingAt(c, r.out(), jb, t, r.straight(), width, run, f.shift(), f.depth(), cs.family().contains("infrastructure"))) ok.add(f);
                    if (ok.size() >= (n > 3 ? 10 : 24)) break;
                }
                if (ok.isEmpty()) {
                    if (System.getProperty("tuneDebug") != null && (cs.family() + "|" + cs.name()).matches(System.getProperty("tuneDebug"))) {
                        var all = PieceLayoutJoints.ranked(c, r.out(), jb, t, r.straight(), width, run, Math.max(3, width), 400);
                        System.out.println("  orient " + o + " run " + q + " (" + r.out() + ") no candidate of " + all.size() + "; best " + (all.isEmpty() ? "-" : String.format("match %.2f depth %d shift %d", all.get(0).match(), all.get(0).depth(), all.get(0).shift())));
                    }
                    break;
                }
                cand.add(ok);
            }
            if (cand.size() < n) continue;
            Pick p = search(cs, cx, t, o, jb, cand, c);
            if (p != null && (best == null || p.score() > best.score() + 1e-9)) best = p;
        }
        return best;
    }

    private static Pick search(JointCases.Case cs, JointCases.Ctx cx, PieceLayout.Grid t, int o, int[] jb, List<List<PieceLayout.Fit>> cand, int[] c) {
        int n = cand.size();
        int[] idx = new int[n];
        Pick best = null;
        int width = cx.st().across(), run = cx.st().run();
        while (true) {
            List<JointCases.Run> runs = new ArrayList<>();
            double sum = 0;
            for (int q = 0; q < n; q++) {
                var r = cs.runs().get(q);
                PieceLayout.Fit f = cand.get(q).get(idx[q]);
                runs.add(new JointCases.Run(r.out(), r.straight(), f, PieceLayout.boxes(c, r.out(), f.off(), List.of(run), width, f.shift()).get(0)));
                sum += f.match();
            }
            if (best == null || sum > best.score() + 1e-9) {
                var test = new JointCases.Case(cs.family(), cs.name(), cs.jointPath(), t, jb, runs, false, false);
                boolean[] clean = {true};
                JointAudit.issues(test, (i, nm) -> {
                    if (!IGNORED.contains(i)) clean[0] = false;
                });
                if (clean[0]) best = new Pick(o, jb, runs, sum);
            }
            int q = n - 1;
            while (q >= 0 && ++idx[q] == cand.get(q).size()) idx[q--] = 0;
            if (q < 0) break;
        }
        return best;
    }

    /** Writes the rows into the pack's built-in file, replacing a key already there and dropping the named {@code align|} rows. */
    private static void merge(String packName, Map<String, String> rows, List<String> drop) throws Exception {
        Path file = Path.of("src/main/resources/mccitybuilder/alignments/" + PieceSets.fileName(packName) + ".txt");
        List<String> out = new ArrayList<>();
        java.util.Set<String> done = new java.util.HashSet<>();
        if (Files.exists(file))
            for (String l : Files.readAllLines(file)) {
                String key = l.contains("\t") ? l.substring(0, l.indexOf('\t')) : l;
                if (drop.contains(key)) continue;
                if (rows.containsKey(key)) {
                    out.add(key + "\t" + rows.get(key));
                    done.add(key);
                } else out.add(l);
            }
        for (var e : rows.entrySet()) if (!done.contains(e.getKey())) out.add(e.getKey() + "\t" + e.getValue());
        Files.writeString(file, String.join("\n", out) + "\n");
    }
}
