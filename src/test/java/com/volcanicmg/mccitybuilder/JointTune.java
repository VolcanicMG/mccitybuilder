package com.volcanicmg.mccitybuilder;

import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutAlign;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutJoints;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Offline built-in joint tuning for the bundled packs (what the dev client's Auto-fix / deep search does, run over
 * {@link JointCases}): every joint configuration with an unclean case gets the orientation and per-run alignment with the
 * best total match that lays out clean (no overlap / opening, every touching run matching at least {@link #MIN}, through
 * arms on one line, a road corner's open sides toward its runs, no wall corner turned against its runs) for every case of
 * the configuration (rotations and mirrors of one configuration share a row, so each candidate is laid out again as each of
 * them), written as a {@code joint|} row into the pack's {@code alignments/<pack name>.txt} (a conflicting {@code align|} row
 * of one of its runs is dropped). A configuration with no clean alternative keeps the automatic layout and is listed.
 * {@code ./gradlew jointTune [-Ponly=<regex on pack folder>]}.
 */
public final class JointTune {
    static final double MIN = 0.3;
    private static final java.util.Set<String> IGNORED = java.util.Set.of("offAxis-ok", "offcentre-ok");
    private static final String DEBUG = System.getProperty("tuneDebug");

    private JointTune() {
    }

    /** One tuned arrangement: the world orientation, the frame orientation, the box, the runs and the total match. */
    record Pick(int orient, int frame, int[] jb, List<JointCases.Run> runs, double score) {
    }

    public static void main(String[] args) throws Exception {
        String only = args.length > 0 ? args[0] : ".*";
        Map<String, List<JointCases.Case>> groups = new LinkedHashMap<>();
        for (var cs : JointCases.allLevels()) {
            var cx = JointCases.CTX.get(cs);
            if (cx == null || cs.butt() || cx.role() == PieceSets.Role.END || !cx.pack().matches(only)) continue;
            groups.computeIfAbsent(PackPieces.packName(cx.pack()) + "\t" + JointCases.keyOf(cx), k -> new ArrayList<>()).add(cs);
        }
        Map<String, List<String>> failed = new TreeMap<>();
        Map<String, List<String>> accepted = new HashMap<>();
        int rows = 0, groupsDone = 0;
        for (var g : groups.entrySet()) {
            List<JointCases.Case> unclean = new ArrayList<>();
            for (var cs : g.getValue()) if (!bad(cs).isEmpty()) unclean.add(cs);
            if (unclean.isEmpty()) continue;
            groupsDone++;
            var cs0 = unclean.get(0);
            var cx0 = JointCases.CTX.get(cs0);
            // Only a style note (a closed side toward a run, an arm off its axis) isn't worth a weaker joint: the weakest run keeps its match.
            boolean real = false, severe = false;
            for (var cs : unclean)
                for (String b : bad(cs)) {
                    real |= !b.equals("cornerFacing") && !b.equals("offAxis");
                    severe |= b.equals("overlap") || b.equals("opening") || b.equals("wallCornerTurns") || b.equals("througharms");
                }
            double floor = 1;
            for (var cs : g.getValue()) for (var r : cs.runs()) floor = Math.min(floor, r.fit().depth() < 0 ? 0 : r.fit().match());
            final double minKeep = real ? 0 : floor - 0.05;
            String name = PackPieces.packName(cx0.pack());
            boolean ok = false;
            for (Pick p : candidates(cs0, cx0)) {
                double weakest = 1;
                for (var r : p.runs()) weakest = Math.min(weakest, r.fit().depth() < 0 ? 0 : r.fit().match());
                if (weakest < minKeep) continue;
                // An arm that meets the joint nearly perfectly stays that way (a fix for another arm doesn't buy a jog in a good one).
                boolean worse = false;
                for (int q = 0; q < p.runs().size(); q++) {
                    var old = cs0.runs().get(q).fit();
                    worse |= old.depth() >= 0 && old.match() >= 0.8 && (p.runs().get(q).fit().depth() < 0 || p.runs().get(q).fit().match() < old.match() - 0.1);
                }
                if (worse && !severe) continue;
                String[] f = JointCases.pin(cx0.pack(), cx0.jp().path(), cx0.jg().oriented(p.orient()), p.orient(), p.jb(), p.runs(), cx0.sg(), cx0.st(), cx0.dirs(), cx0.flip()).split("\t");
                List<String> drops = new ArrayList<>();
                for (int q = 0; q < cx0.outs().length; q++)
                    drops.add(PieceLayoutAlign.alignKey(cx0.jp().path(), p.frame(), cx0.st().path(),
                            PieceLayout.straightTurns(cx0.st().nativeDir(), Math.floorMod(cx0.dirs()[q] - cx0.rot(), 4), cx0.flip()), Math.floorMod(cx0.outs()[q] - cx0.rot(), 4)));
                JointCases.OVERLAY.computeIfAbsent(name, k -> new HashMap<>()).put(f[1], f[2]);
                JointCases.HIDDEN.computeIfAbsent(name, k -> new java.util.HashSet<>()).addAll(drops);
                boolean all = true;
                for (var cs : g.getValue()) {
                    var again = JointCases.CTX.get(cs).again().get();
                    var b = bad(again);
                    if (DEBUG != null && cs.family().endsWith(" L3") && (cs0.family() + "|" + cs0.name()).matches(DEBUG)) {
                        StringBuilder sb = new StringBuilder("    layout " + cs.name() + " " + b + " rot " + JointCases.CTX.get(again).rot() + " outs " + java.util.Arrays.toString(JointCases.CTX.get(again).outs()) + " dirs " + java.util.Arrays.toString(JointCases.CTX.get(again).dirs()) + " jb " + java.util.Arrays.toString(again.jointBox()) + " grid " + Integer.toHexString(java.util.Arrays.hashCode(again.joint().ids())));
                        for (var r : again.runs()) sb.append(" | run " + r.out() + " shift " + r.fit().shift() + " depth " + r.fit().depth() + " box " + java.util.Arrays.toString(r.box()));
                        System.out.println(sb);
                    }
                    if (DEBUG != null && !b.isEmpty() && (cs0.family() + "|" + cs0.name()).matches(DEBUG)) System.out.println("    " + cs.family() + "|" + cs.name() + " " + b + " rot " + JointCases.CTX.get(again).rot() + " jb " + java.util.Arrays.toString(again.jointBox()) + " joint " + again.joint().sx() + "x" + again.joint().sz());
                    all &= b.isEmpty();
                }
                if (DEBUG != null && (cs0.family() + "|" + cs0.name()).matches(DEBUG)) System.out.println("  try " + f[2] + " -> " + (all ? "clean for all " + g.getValue().size() : "not clean for all"));
                if (all) {
                    ok = true;
                    rows++;
                    accepted.computeIfAbsent(name, k -> new ArrayList<>()).addAll(drops);
                    break;
                }
                JointCases.OVERLAY.get(name).remove(f[1]);
                JointCases.HIDDEN.get(name).removeAll(drops);
                JointCases.HIDDEN.get(name).addAll(accepted.getOrDefault(name, List.of()));
            }
            if (!ok) for (var cs : unclean) failed.computeIfAbsent(cx0.pack(), k -> new ArrayList<>()).add(cs.family() + "|" + cs.name() + " " + bad(cs));
        }
        for (var e : JointCases.OVERLAY.entrySet()) merge(e.getKey(), e.getValue(), accepted.getOrDefault(e.getKey(), List.of()));
        System.out.println("joint tune: " + groupsDone + " unclean configurations, " + rows + " rows written");
        failed.forEach((pack, l) -> {
            System.out.println("no clean alternative, " + pack + " (" + l.size() + "):");
            new java.util.TreeSet<>(l).forEach(x -> System.out.println("  " + x));
        });
    }

    /** @return the case's unclean checks (the audit's, but offcentre / off-axis notes) and a closed side toward a road corner's run */
    static List<String> bad(JointCases.Case cs) {
        List<String> bad = new ArrayList<>();
        JointAudit.issues(cs, (i, n) -> {
            if (!IGNORED.contains(i)) bad.add(i);
        });
        if (JointCases.CLOSED.contains(cs)) bad.add("cornerFacing");
        return bad;
    }

    /** @return clean arrangements of the case's joint (laid out in the frame the planner uses, as {@link JointCases#add} does), best total match first */
    static List<Pick> candidates(JointCases.Case cs, JointCases.Ctx cx) {
        int[] c = {0, 0};
        int n = cx.outs().length, rot = cx.rot();
        int width = cx.st().across(), run = cx.st().run();
        int[] oc = new int[n];
        PieceLayout.Grid[] sF = new PieceLayout.Grid[n];
        for (int q = 0; q < n; q++) {
            oc[q] = Math.floorMod(cx.outs()[q] - rot, 4);
            sF[q] = JointCases.straight(cx.sg(), cx.st().nativeDir(), Math.floorMod(cx.dirs()[q] - rot, 4), cx.flip());
        }
        List<Integer> outList = new ArrayList<>();
        for (int o : cx.outs()) outList.add(o);
        boolean roadCorner = cs.family().contains("infrastructure") && n == 2 && cx.outs()[0] % 2 != cx.outs()[1] % 2
                && (cx.role() == PieceSets.Role.CORNER || cx.role() == PieceSets.Role.INNER) && cx.sg().sx() != cx.sg().sz();
        boolean anyOpen = false;
        if (roadCorner) for (int k = 0; k < 4; k++) anyOpen |= !PieceLayoutJoints.closedTowardRun(cx.jg().turned(k), outList, cx.sg(), cx.flip());
        boolean road = cs.family().contains("infrastructure");
        List<Pick> out = new ArrayList<>();
        for (int ob : PieceLayout.ORIENTS) {
            int ow = PieceLayout.orient(ob, rot);
            PieceLayout.Grid tF = cx.jg().oriented(ob), tW = cx.jg().oriented(ow);
            if (roadCorner && anyOpen && (PieceLayout.mirrorOf(ob) || PieceLayoutJoints.closedTowardRun(tW, outList, cx.sg(), cx.flip()))) {
                if (DEBUG != null && (cs.family() + "|" + cs.name()).matches(DEBUG)) System.out.println("  orient " + ob + " skipped (closed side toward a run)");
                continue;
            }
            int[] jbF = JointCases.box(c, oc[0], tF, cx.role(), cx.jp());
            List<List<PieceLayout.Fit>> cand = new ArrayList<>();
            for (int q = 0; q < n; q++) {
                List<PieceLayout.Fit> ok = new ArrayList<>();
                int rank = 0;
                // A run that touches nothing keeps the automatic pick (it continues the straight's end over the joint); a no-contact shift is never chosen for its axis.
                for (PieceLayout.Fit f : PieceLayoutJoints.ranked(c, oc[q], jbF, tF, sF[q], width, run, Math.max(3, width), 400)) {
                    if ((f.depth() >= 0 && f.match() >= MIN || f.depth() < 0 && rank == 0 && cs.runs().get(q).fit().depth() < 0)
                            && !PieceLayoutAlign.openingAt(c, oc[q], jbF, tF, sF[q], width, run, f.shift(), f.depth(), road)) ok.add(f);
                    rank++;
                    if (ok.size() >= (n > 3 ? 8 : 16)) break;
                }
                if (ok.isEmpty()) {
                    if (DEBUG != null && (cs.family() + "|" + cs.name()).matches(DEBUG)) {
                        var all = PieceLayoutJoints.ranked(c, oc[q], jbF, tF, sF[q], width, run, Math.max(3, width), 400);
                        System.out.println("  orient " + ob + " run " + q + ": no candidate of " + all.size() + (all.isEmpty() ? "" : String.format(", best match %.2f depth %d", all.get(0).match(), all.get(0).depth())));
                    }
                    break;
                }
                cand.add(ok);
            }
            if (cand.size() < n) continue;
            // Combinations by total match, the first few that lay out clean on their own.
            List<int[]> combos = new ArrayList<>();
            int[] idx = new int[n];
            while (true) {
                combos.add(idx.clone());
                int q = n - 1;
                while (q >= 0 && ++idx[q] == cand.get(q).size()) idx[q--] = 0;
                if (q < 0) break;
            }
            final int[] ocf = oc;
            final int[] jbFf = jbF;
            combos.sort(java.util.Comparator.comparingDouble((int[] i) -> -Math.round(total(cand, i) * 1000) / 1000.0).thenComparingDouble(i -> axis(cand, i, c, ocf, width, run)));
            int found = 0, tested = 0;
            int[] jbW = PieceLayout.rotBox(c, jbF, rot);
            for (int[] i : combos) {
                if (found >= 4 || tested++ >= 120) break;
                List<JointCases.Run> runs = new ArrayList<>();
                double sum = 0;
                PieceLayout.Fit[] fw = new PieceLayout.Fit[n];
                for (int q = 0; q < n; q++) {
                    fw[q] = PieceLayout.fitBack(c, oc[q], cand.get(q).get(i[q]), width, run, rot);
                    sum += fw[q].match();
                }
                // Corners move onto their lines' axes (as JointCases.add and the planner do).
                boolean corner = n == 2 && cx.outs()[0] % 2 != cx.outs()[1] % 2 && !JointCases.NO_MOVE;
                int[] mv = corner ? PieceLayoutJoints.jointMove(cx.outs(), fw) : new int[]{0, 0};
                int[] jbM = {jbW[0] + mv[0], jbW[1] + mv[1], jbW[2] + mv[0], jbW[3] + mv[1]};
                for (int q = 0; q < n; q++) {
                    var r = cs.runs().get(q);
                    PieceLayout.Fit f = corner ? PieceLayoutJoints.moved(c, r.out(), fw[q], width, run, mv) : fw[q];
                    runs.add(new JointCases.Run(r.out(), r.straight(), f, PieceLayout.boxes(c, r.out(), f.off(), List.of(run), width, f.shift()).get(0)));
                }
                if (bad(new JointCases.Case(cs.family(), cs.name(), cs.jointPath(), tW, jbM, runs, false, false)).isEmpty()) {
                    out.add(new Pick(ow, ob, jbM, runs, sum));
                    found++;
                }
            }
        }
        out.sort(java.util.Comparator.comparingDouble((Pick p) -> -p.score()));
        return out.size() > 40 ? out.subList(0, 40) : out;
    }

    /** @return how far the runs' centres are off their lines' axes (frame cells), summed */
    private static double axis(List<List<PieceLayout.Fit>> cand, int[] i, int[] c, int[] oc, int width, int run) {
        double s = 0;
        for (int q = 0; q < i.length; q++) {
            var f = cand.get(q).get(i[q]);
            int[] b = PieceLayout.boxes(c, oc[q], f.off(), List.of(run), width, f.shift()).get(0);
            int lat = oc[q] % 2 == 0 ? 1 : 0;
            s += Math.abs(b[lat] + b[lat + 2]) / 2.0;
        }
        return s;
    }

    private static double total(List<List<PieceLayout.Fit>> cand, int[] i) {
        double s = 0;
        for (int q = 0; q < i.length; q++) s += cand.get(q).get(i[q]).match();
        return s;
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
