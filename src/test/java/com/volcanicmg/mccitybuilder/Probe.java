package com.volcanicmg.mccitybuilder;

import java.util.*;

/** Dev probe: prints a laid-out case's joint / run cross-sections. {@code ./gradlew probe -Pargs="family L<n>,case"} */
final class Probe {
    public static void main(String[] a) throws Exception {
        for (var cs : JointCases.allLevels()) {
            if (!cs.family().equals(a[0]) || !cs.name().equals(a[1])) continue;
            System.out.println(cs.family() + " " + cs.name() + " joint " + cs.jointPath() + " jb " + Arrays.toString(cs.jointBox()) + " joint dims " + cs.joint().sx() + "x" + cs.joint().sy() + "x" + cs.joint().sz() + " ground " + cs.joint().ground());
            for (var r : cs.runs()) {
                var s = r.straight();
                System.out.println(" run " + r.out() + " box " + Arrays.toString(r.box()) + " dims " + s.sx() + "x" + s.sy() + "x" + s.sz() + " ground " + s.ground() + " inset " + s.inset((r.out() + 2) % 4) + " fit off " + r.fit().off() + " shift " + r.fit().shift() + " depth " + r.fit().depth() + " match " + r.fit().match());
                int d = r.out();
                for (int along = -8; along <= 8; along++) {
                    var sec = JointCases.section(cs.joint(), cs.jointBox()[0], cs.jointBox()[1], d, along);
                    if (!sec.isEmpty()) System.out.println("  joint at " + along + ": " + fmt(sec));
                }
                for (int along = -14; along <= 14; along++) { if (Math.abs(along - (d == 2 ? r.box()[2] : d == 0 ? r.box()[0] : d == 1 ? r.box()[1] : r.box()[3])) > 2) continue;
                    var sec = JointCases.section(s, r.box()[0], r.box()[1], d, along);
                    if (!sec.isEmpty()) {
                        System.out.println("  run at " + along + ": " + fmt(sec));

                    }
                }
            }
        }
    }

    static String fmt(Set<Integer> s) {
        TreeMap<Integer, List<Integer>> m = new TreeMap<>();
        for (int v : s) m.computeIfAbsent(v >> 16, k -> new ArrayList<>()).add((v & 0xFFFF) - 1000);
        StringBuilder b = new StringBuilder();
        m.forEach((h, l) -> {
            Collections.sort(l);
            b.append(" h").append(h).append(l);
        });
        return b.toString();
    }
}
