package com.volcanicmg.mccitybuilder.client;

import com.ldtteam.structurize.blueprints.v1.Blueprint;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import com.volcanicmg.mccitybuilder.planner.PieceLayoutCrops;
import com.volcanicmg.mccitybuilder.planner.PieceSets;
import com.volcanicmg.mccitybuilder.planner.Plan;
import com.volcanicmg.mccitybuilder.planner.PlanBuilt;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static com.volcanicmg.mccitybuilder.client.PieceCatalog.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogSetup.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogGrids.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogClimb.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPick.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogJoints.*;
import static com.volcanicmg.mccitybuilder.client.PieceCatalogPlace.*;

/**
 * Built pieces a new joint replaces: a T laid into a built road or a built T made a cross, and the refill around it.
 */
final class PieceCatalogFill {
    private PieceCatalogFill() {
    }

    /** @return true when built T piece {@code p} of {@code l} becomes a cross: three built arms and one new, of one kind */
    static boolean upgrade(List<Plan.Line> lines, List<int[]> meet, Plan.Line l, Placed p) {
        if (p.role() != PieceSets.Role.TEE || meet == null) return false;
        int built = 0, fresh = 0;
        for (int[] m : meet) {
            Plan.Line o = lines.get(m[0]);
            if (!o.tool().equals(l.tool()) || !o.pack().equals(l.pack()) || !sameFamily(o, l)) return false;
            if (o.built()) built++;
            else fresh++;
        }
        return built == 3 && fresh == 1;
    }

    /**
     * A new T laid into a built road's body, or a built T made a cross ({@link PlanBuilt#replacesBuilt}): the built pieces
     * under the new joint leave the built segments' layouts, and the cells between the joint and their remaining pieces
     * are refilled with straights and a Fill gaps crop ({@link PieceLayout#refill}) at the level of the pieces they replace, owned by the new
     * arm (sent and frozen with it). Anything that doesn't qualify keeps its overlap (red).
     *
     * @return per line, the built pieces its joint replaces (the server takes them down after placing the new ones) and those new ones
     */
    /** The last joint over built pieces the layout weighed: its role, arms, levels (the dev bridge's lineinfo). */
    static String replaceWhy = "-";

    static List<Swap> replaceBuilt(List<Plan.Line> lines, List<List<Placed>> out, Map<Long, List<int[]>> at, Map<Long, int[]> jointAt,
                                                   Map<Integer, List<Placed>> frozenLines, Map<Long, Object[]> upgraded, List<Boolean> lineComplete) {
        List<Swap> replaced = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) replaced.add(new Swap(new ArrayList<>(), new ArrayList<>(), new java.util.IdentityHashMap<>()));
        Map<Integer, java.util.Set<Placed>> drop = new HashMap<>();
        Map<Integer, List<Placed>> add = new HashMap<>();
        java.util.Set<Long> usedUpgrade = new java.util.HashSet<>();
        for (var en : jointAt.entrySet()) {
            int u = en.getValue()[0];
            Plan.Line ul = lines.get(u);
            List<int[]> meet = at.get(en.getKey());
            if (ul.built() || meet == null) continue;
            Placed j = out.get(u).get(en.getValue()[1]);
            int nb = 0, nn = 0;
            boolean same = true, level = true;
            int[] c = null;
            List<int[]> sup = new ArrayList<>();
            for (int[] m : meet) {
                Plan.Line o = lines.get(m[0]);
                same &= o.tool().equals(ul.tool()) && o.pack().equals(ul.pack()) && sameFamily(o, ul);
                if (m[0] == u) c = m[1] == 0 ? new int[]{o.x0(), o.z0()} : new int[]{o.x1(), o.z1()};
                if (!frozenLines.containsKey(m[0])) {
                    nn++;
                    continue;
                }
                nb++;
                List<Placed> ps = out.get(m[0]);
                for (int q = 0; q < ps.size(); q++)
                    if (!ps.get(q).joint() && overlaps(ps.get(q).box(), j.box())) {
                        sup.add(new int[]{m[0], q});
                        // Within a block (a road following the ground): the joint takes the higher, its refill each arm's own.
                        level &= Math.abs(ps.get(q).level() - j.level()) <= 1;
                    }
            }
            if (nb > 0) {
                StringBuilder w = new StringBuilder(j.role() + " built=" + nb + " new=" + nn + " same=" + same + " joint@" + j.level() + " under:");
                for (int[] x : sup) w.append(' ').append(out.get(x[0]).get(x[1]).level());
                replaceWhy = w.toString();
            }
            if (c == null || !PlanBuilt.replacesBuilt(j.role().name(), nb, nn, same, level)) continue;
            Object[] up = upgraded.get(en.getKey());
            if (up != null) {
                usedUpgrade.add(en.getKey());
                replaced.get(u).old().add((Placed) up[1]);
            }
            java.util.Set<Placed> gone = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (int[] x : sup) {
                Placed p = out.get(x[0]).get(x[1]);
                gone.add(p);
                drop.computeIfAbsent(x[0], k -> java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>())).add(p);
                replaced.get(u).old().add(p);
            }
            replaced.get(u).fresh().add(j);
            // Per built arm: the cells from the joint's face to its remaining pieces (or as far as the replaced ones reached).
            for (int[] m : meet) {
                if (!frozenLines.containsKey(m[0])) continue;
                Plan.Line b = lines.get(m[0]);
                int ld = PieceLayout.dir(new int[]{b.x0(), b.z0()}, new int[]{b.x1(), b.z1()}), d = m[1] == 0 ? ld : (ld + 2) % 4;
                int ca = near(new int[]{c[0], c[1], c[0], c[1]}, d), lat = d % 2 == 0 ? c[1] : c[0], jf = far(j.box(), d);
                Placed kept = null, sample = null;
                int supFar = Integer.MIN_VALUE;
                // Any built arm's pieces count (a built T's refills belong to its branch, along the through road).
                for (int[] mm : meet) {
                    if (!frozenLines.containsKey(mm[0])) continue;
                    for (Placed p : out.get(mm[0])) {
                        int[] bx = p.box();
                        boolean onRay = !p.joint() && (d % 2 == 0 ? bx[1] <= lat && lat <= bx[3] : bx[0] <= lat && lat <= bx[2]) && far(bx, d) > ca;
                        if (!onRay) continue;
                        if (gone.contains(p)) {
                            if (far(bx, d) > jf) supFar = Math.max(supFar, far(bx, d));
                            sample = p;
                        } else if (near(bx, d) > jf && (kept == null || near(bx, d) < near(kept.box(), d))) kept = p;
                    }
                }
                int end = kept != null ? near(kept.box(), d) - 1 : supFar;
                if (sample == null) sample = kept;
                if (sample == null || end <= jf) continue;
                PieceSets.Family f = familyOf(b.pack(), b.family());
                PieceSets.Piece primary = primary(b, m[0]);
                List<PieceSets.Group> straights = f == null ? List.of() : groups(b.pack(), f, PieceSets.Role.STRAIGHT);
                int[] lens = runLengths(b);
                if (primary == null || straights.isEmpty() || lens.length == 0) {
                    lineComplete.set(u, false);
                    continue;
                }
                int[] r = PieceLayout.refill(end - jf, lens), sb = sample.box();
                int l0 = d % 2 == 0 ? sb[1] : sb[0], l1 = d % 2 == 0 ? sb[3] : sb[2], pos = jf + 1;
                boolean ok = true;
                for (int k = 0; k < r.length; k++) {
                    int len = r[k];
                    if (len <= 0) continue;
                    String path;
                    int turns;
                    if (k < r.length - 1) {
                        PieceSets.Piece piece = straightOf(straights, primary.across(), len, b, m[0] * 1000 + 900 + k);
                        path = piece.path();
                        turns = sturn(piece, ld, b.flip());
                    } else {
                        // The last cells: a straight cropped to them, as Fill gaps does.
                        PieceSets.Piece src = null;
                        for (int len0 : lens) if (len0 > len && src == null) src = straightOf(straights, primary.across(), len0, b, m[0] * 1000 + 999);
                        turns = src == null ? 0 : sturn(src, ld, b.flip());
                        PieceLayout.Grid gs = src == null ? null : grid(b.pack(), src.path(), turns);
                        Blueprint bp0 = src == null ? null : rotated(b.pack(), src.path(), 0);
                        double[] w = gs == null ? null : PieceLayoutCrops.cropWindow(gs, len, d % 2 == 0, null, null, null);
                        if (w == null || bp0 == null) {
                            ok = false;
                            break;
                        }
                        int[] uw = PieceLayoutCrops.unturnedWindow(turns, d % 2 == 0, (int) w[0], len, bp0.getSizeX(), bp0.getSizeZ());
                        path = PieceLayoutCrops.cropPath(src.path(), uw[0], uw[1], len);
                    }
                    int a0 = pos, a1 = pos + len - 1;
                    pos += len;
                    int[] box = switch (d) {
                        case 0 -> new int[]{a0, l0, a1, l1};
                        case 2 -> new int[]{-a1, l0, -a0, l1};
                        case 1 -> new int[]{l0, a0, l1, a1};
                        default -> new int[]{l0, -a1, l1, -a0};
                    };
                    Placed p = placeAt(b.pack(), path, turns, box, PieceSets.Role.STRAIGHT, sample.level());
                    if (p == null) ok = false;
                    else {
                        add.computeIfAbsent(u, x -> new ArrayList<>()).add(p);
                        replaced.get(u).fresh().add(p);
                        replaced.get(u).arms().put(p, b);
                    }
                }
                if (!ok) lineComplete.set(u, false);
            }
        }
        for (var en : drop.entrySet()) out.get(en.getKey()).removeIf(en.getValue()::contains);
        for (var en : add.entrySet()) out.get(en.getKey()).addAll(en.getValue());
        // A built T whose cell got no cross (it doesn't qualify) stays where it is.
        for (var en : upgraded.entrySet())
            if (!usedUpgrade.contains(en.getKey())) out.get((Integer) en.getValue()[0]).add((Placed) en.getValue()[1]);
        return replaced;
    }
}
