package com.volcanicmg.mccitybuilder.planner;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Recorded road / wall pieces that no built segment of the plan holds (a lost plan, an older build) back into built
 * segments: the pieces are grouped into runs and joints, segments are guessed between them, and a guess is kept only
 * when laying it out the normal way puts down exactly the recorded pieces (blueprint, turns, anchor x / z; the height
 * is the record's, the ground has changed since). Anything that doesn't reproduce stays as it was. Pure: the layout is
 * passed in.
 */
public final class Adopt {
    private Adopt() {
    }

    /**
     * A recorded piece: blueprint path, orientation ({@link PieceLayout#ORIENTS}), anchor, footprint box {x0, z0, x1,
     * z1}, its role in its family, the piece's native run direction, and for a straight the segment it would belong to
     * (pack, family, level / variant set; ends unset), else null.
     */
    public record Rec(String path, int turns, int x, int y, int z, int[] box, PieceSets.Role role, int nativeDir, Plan.Line like) {
        String key() {
            return path + "|" + PieceLayout.ordinal(turns) + "|" + x + "|" + z;
        }

        boolean joint() {
            return isJoint(role);
        }
    }

    /** A piece the layout placed: path, orientation, anchor x / z, box {x0, z0, x1, z1} and role. */
    public record Out(String path, int turns, int x, int z, int[] box, PieceSets.Role role) {
        String key() {
            return path + "|" + PieceLayout.ordinal(turns) + "|" + x + "|" + z;
        }
    }

    /** The normal layout of some segments with joint types: per segment its pieces, or null while blueprints load. */
    public interface Layout {
        List<List<Out>> lay(List<Plan.Line> lines, Map<Long, Integer> joints);
    }

    /**
     * @param lines   the adopted segments, built
     * @param built   their pieces as {@link Plan.BuiltPiece}s by {@link PlanBuilt#lineKey} (the record's height)
     * @param joints  joint types the layout needed to reproduce them (only where auto doesn't)
     * @param loading true when some group couldn't be checked yet (blueprints loading): try again later
     * @param why     per group that didn't reproduce: its size and why (for the log)
     */
    public record Result(List<Plan.Line> lines, Map<String, List<Plan.BuiltPiece>> built, Map<Long, Integer> joints, boolean loading, List<String> why) {
        /** @return this and the other's segments (of other pieces), with the other's reasons: what neither pass could adopt */
        public Result plus(Result o) {
            List<Plan.Line> ls = new ArrayList<>(lines);
            ls.addAll(o.lines);
            Map<String, List<Plan.BuiltPiece>> bs = new HashMap<>(built);
            bs.putAll(o.built);
            Map<Long, Integer> js = new HashMap<>(joints);
            js.putAll(o.joints);
            return new Result(ls, bs, js, loading || o.loading, o.why);
        }
    }

    static boolean isJoint(PieceSets.Role r) {
        return r == PieceSets.Role.CORNER || r == PieceSets.Role.INNER || r == PieceSets.Role.TEE || r == PieceSets.Role.CROSS || r == PieceSets.Role.TOWER;
    }

    /** @return the records no built segment holds (matched by path, anchor and turns) */
    public static List<Rec> uncovered(List<Rec> recs, java.util.Collection<List<Plan.BuiltPiece>> built) {
        java.util.Set<String> have = new java.util.HashSet<>();
        for (List<Plan.BuiltPiece> ps : built) for (Plan.BuiltPiece b : ps) have.add(b.path() + "|" + PieceLayout.ordinal(b.turns()) + "|" + b.ax() + "|" + b.ay() + "|" + b.az());
        List<Rec> out = new ArrayList<>();
        for (Rec r : recs) if (!have.contains(r.path() + "|" + PieceLayout.ordinal(r.turns()) + "|" + r.x() + "|" + r.y() + "|" + r.z())) out.add(r);
        return out;
    }

    /**
     * Pieces of one family: each group of touching pieces is adopted whole or not at all.
     *
     * @param failed signatures of groups that didn't reproduce: skipped; a group that doesn't now is added
     */
    public static Result adopt(List<Rec> recs, Layout layout, java.util.Set<String> failed) {
        List<Plan.Line> lines = new ArrayList<>();
        Map<String, List<Plan.BuiltPiece>> built = new HashMap<>();
        Map<Long, Integer> joints = new HashMap<>();
        boolean loading = false;
        List<String> why = new ArrayList<>();
        for (List<Rec> comp : components(recs)) {
            List<String> keys = new ArrayList<>();
            for (Rec r : comp) keys.add(r.key() + "|" + r.y());
            java.util.Collections.sort(keys);
            String sig = String.join(";", keys);
            if (failed.contains(sig)) continue;
            Group g = new Group(comp);
            Boolean ok = g.solve(layout);
            // A joint that doesn't come out as recorded (a T missing its stem, a joint turned by hand): the rest without
            // it, its runs ending free there; the joint stays as it is.
            for (List<Rec> rest = comp; Boolean.FALSE.equals(ok) && g.badJoint != null && rest.size() > 1; ) {
                rest = new ArrayList<>(rest);
                rest.remove(g.badJoint);
                String first = g.why;
                g = new Group(rest);
                ok = g.solve(layout);
                if (!Boolean.TRUE.equals(ok)) g.why = first + "; without it: " + g.why;
            }
            if (ok == null) loading = true;
            else if (!ok) {
                failed.add(sig);
                why.add(comp.size() + " pieces at " + comp.get(0).x() + "," + comp.get(0).z() + ": " + g.why);
            } else {
                lines.addAll(g.lines);
                built.putAll(g.built);
                joints.putAll(g.types());
            }
        }
        return new Result(lines, built, joints, loading, why);
    }

    // Pieces whose boxes are within 3 cells of each other, by union-find.
    static List<List<Rec>> components(List<Rec> recs) {
        int[] up = new int[recs.size()];
        for (int i = 0; i < up.length; i++) up[i] = i;
        for (int i = 0; i < up.length; i++)
            for (int j = i + 1; j < up.length; j++)
                if (gap(recs.get(i).box(), recs.get(j).box()) <= 3) up[find(up, i)] = find(up, j);
        Map<Integer, List<Rec>> by = new java.util.LinkedHashMap<>();
        for (int i = 0; i < up.length; i++) by.computeIfAbsent(find(up, i), k -> new ArrayList<>()).add(recs.get(i));
        return new ArrayList<>(by.values());
    }

    private static int find(int[] up, int i) {
        while (up[i] != i) i = up[i] = up[up[i]];
        return i;
    }

    // Cells between two boxes (0 = touching or overlapping), the larger of the two axes.
    private static int gap(int[] a, int[] b) {
        int dx = Math.max(0, Math.max(a[0], b[0]) - Math.min(a[2], b[2]) - 1), dz = Math.max(0, Math.max(a[1], b[1]) - Math.min(a[3], b[3]) - 1);
        return Math.max(dx, dz);
    }

    // A box's range along axis ax (0 = x, 1 = z) and across it.
    private static int lo(int[] b, int ax) {
        return b[ax];
    }

    private static int hi(int[] b, int ax) {
        return b[ax + 2];
    }

    /** One group of touching pieces and its guess: joints, runs between them, unknowns solved by laying out. */
    private static final class Group {
        final List<Rec> recs;
        final List<Rec> joints = new ArrayList<>();
        final List<Chain> chains = new ArrayList<>();
        // Shared coordinates (union-find): each joint's x and z, each free-standing run's across position.
        final List<Integer> val = new ArrayList<>(), up = new ArrayList<>();
        int[] jx, jz, jType;
        List<Plan.Line> lines;
        Map<String, List<Plan.BuiltPiece>> built;
        Plan.Line like;
        int gmax = 1;

        Group(List<Rec> recs) {
            this.recs = recs;
        }

        int var(int v) {
            val.add(v);
            up.add(up.size());
            return up.size() - 1;
        }

        int root(int i) {
            while (up.get(i) != i) i = up.get(i);
            return i;
        }

        Map<Long, Integer> types() {
            Map<Long, Integer> t = new HashMap<>();
            for (int j = 0; j < joints.size(); j++) if (jType[j] != Plan.J_AUTO) t.put(Plan.cell(val.get(root(jx[j])), val.get(root(jz[j]))), jType[j]);
            for (Chain c : chains)
                for (int e = 0; e < 2; e++) if (c.none[e]) t.put(Plan.cell(c.endX(e), c.endZ(e)), Plan.J_NONE);
            return t;
        }

        /** @return true when adopted, false when it doesn't reproduce, null while loading */
        Boolean solve(Layout layout) {
            for (Rec r : recs) {
                if (r.joint()) joints.add(r);
                if (like == null && r.like() != null) like = r.like();
                gmax = Math.max(gmax, Math.max(r.box()[2] - r.box()[0], r.box()[3] - r.box()[1]) + 1);
            }
            if (like == null) return fail("no straight");
            if (!chain()) return fail(why == null ? "no runs" : why);
            jType = new int[joints.size()];
            // Each run's start, end, side and leftover: unknowns moved until the layout reproduces the records.
            List<List<Out>> out = null;
            for (int it = 0; it < 4 * gmax + 40; it++) {
                lines = new ArrayList<>();
                for (Chain c : chains) {
                    Plan.Line l = c.line();
                    if (l == null) return fail("ends not in line");
                    lines.add(l);
                }
                out = layout.lay(lines, types());
                if (out == null) return null;
                if (out.size() != lines.size()) return fail("layout size");
                int step = fixJoints(out);
                if (step < 0) return fail("joint " + why);
                if (step > 0) continue;
                boolean changed = false;
                for (int i = 0; i < chains.size(); i++) {
                    Boolean s = chains.get(i).step(out.get(i));
                    if (s == null) return fail("run " + i + " of " + chains.size() + " " + lines.get(i) + " got " + keys(out.get(i)) + " want " + chains.get(i).rs.stream().map(Rec::key).toList());
                    changed |= s;
                }
                if (changed) continue;
                return finish(out) ? true : fail("extra pieces " + why);
            }
            return fail("no convergence");
        }

        String why;

        Boolean fail(String w) {
            why = w;
            return false;
        }

        static List<String> keys(List<Out> ps) {
            List<String> k = new ArrayList<>();
            for (Out p : ps) k.add(p.key() + ":" + p.role());
            return k;
        }

        // Moves every joint whose piece came out elsewhere (or another piece): 1 changed, 0 all right, -1 can't.
        int fixJoints(List<List<Out>> out) {
            int changed = 0;
            java.util.Set<Integer> moved = new java.util.HashSet<>();
            for (int j = 0; j < joints.size(); j++) {
                Rec r = joints.get(j);
                int cx = val.get(root(jx[j])), cz = val.get(root(jz[j]));
                // The joint piece laid at the cell: the nearest within 3 cells, one of the record's blueprint first.
                Out got = null;
                int gotGap = Integer.MAX_VALUE;
                for (List<Out> ps : out)
                    for (Out p : ps) {
                        int raw = gap(p.box(), new int[]{cx, cz, cx, cz}), g = raw - (p.path().equals(r.path()) ? 10 : 0);
                        if (isJoint(p.role()) && raw <= 3 && g < gotGap) {
                            got = p;
                            gotGap = g;
                        }
                    }
                if (got == null || !got.path().equals(r.path()) || PieceLayout.ordinal(got.turns()) != PieceLayout.ordinal(r.turns())) {
                    // Another piece there: the joint type the record's piece is (the player may have picked it), then also
                    // its orientation (turned by hand, or a cross on a T).
                    int t = typeOf(r.role()), turned = t | (PieceLayout.ordinal(r.turns()) + 1) << 4;
                    if (jType[j] == turned) {
                        badJoint = r;
                        why = r.key() + " at " + cx + "," + cz + " got " + (got == null ? "none" : got.key()) + " joints laid " + laidJoints(out);
                        return -1;
                    }
                    jType[j] = jType[j] == t ? turned : t;
                    changed = 1;
                    continue;
                }
                int dx = r.box()[0] - got.box()[0], dz = r.box()[1] - got.box()[1];
                if (dx != 0 && moved.add(root(jx[j]))) {
                    val.set(root(jx[j]), cx + dx);
                    changed = 1;
                }
                if (dz != 0 && moved.add(root(jz[j]))) {
                    val.set(root(jz[j]), cz + dz);
                    changed = 1;
                }
            }
            if (changed > 0 && ++jointMoves > 12) {
                why = "moves";
                return -1;
            }
            return changed;
        }

        int jointMoves;
        // The joint piece no guess lays as recorded, when that is why the group failed.
        Rec badJoint;

        static List<String> laidJoints(List<List<Out>> out) {
            List<String> k = new ArrayList<>();
            for (List<Out> ps : out) for (Out p : ps) if (isJoint(p.role())) k.add(p.key() + "@" + p.box()[0] + "," + p.box()[1]);
            return k;
        }

        static int typeOf(PieceSets.Role r) {
            return switch (r) {
                case CORNER -> Plan.J_CORNER;
                case INNER -> Plan.J_INNER;
                case TEE -> Plan.J_TEE;
                case CROSS -> Plan.J_CROSS;
                default -> Plan.J_TOWER;
            };
        }

        // Every piece the layout put down is a record and every record was put down: the segments, built, with their pieces.
        boolean finish(List<List<Out>> out) {
            Map<String, Integer> want = new HashMap<>();
            Map<String, Rec> byKey = new HashMap<>();
            for (Rec r : recs) {
                want.merge(r.key(), 1, Integer::sum);
                byKey.put(r.key(), r);
            }
            for (List<Out> ps : out)
                for (Out p : ps)
                    if (want.merge(p.key(), -1, Integer::sum) < 0) {
                        why = "not recorded: " + p.key();
                        return false;
                    }
            for (var en : want.entrySet())
                if (en.getValue() != 0) {
                    why = "not laid: " + en.getKey();
                    return false;
                }
            built = new HashMap<>();
            List<Plan.Line> done = new ArrayList<>();
            for (int i = 0; i < lines.size(); i++) {
                Plan.Line l = lines.get(i).asBuilt();
                if (Math.abs(l.x1() - l.x0()) + Math.abs(l.z1() - l.z0()) > Plan.MAX_LINE) return false;
                List<Plan.BuiltPiece> ps = new ArrayList<>();
                for (Out p : out.get(i)) {
                    Rec r = byKey.get(p.key());
                    ps.add(new Plan.BuiltPiece(l.x0(), l.z0(), l.x1(), l.z1(), p.path(), p.turns(), r.x(), r.y(), r.z(), p.box()[0], p.box()[1], p.box()[2], p.box()[3], p.role().name()));
                }
                String k = PlanBuilt.lineKey(l.x0(), l.z0(), l.x1(), l.z1());
                if (built.containsKey(k)) return false;
                built.put(k, ps);
                done.add(l);
            }
            lines = done;
            return true;
        }

        // Runs: pieces along one axis, side by side within 2 cells, overlapping across; their ends at a joint or free.
        boolean chain() {
            List<Rec> runs = new ArrayList<>();
            for (Rec r : recs) if (!r.joint()) runs.add(r);
            int[] upR = new int[runs.size()];
            for (int i = 0; i < upR.length; i++) upR[i] = i;
            for (int i = 0; i < runs.size(); i++)
                for (int j = i + 1; j < runs.size(); j++) {
                    Rec a = runs.get(i), b = runs.get(j);
                    int ax = axis(a);
                    if (axis(b) != ax) continue;
                    int ac = 1 - ax;
                    boolean across = lo(a.box(), ac) <= hi(b.box(), ac) && lo(b.box(), ac) <= hi(a.box(), ac);
                    int along = Math.max(lo(a.box(), ax), lo(b.box(), ax)) - Math.min(hi(a.box(), ax), hi(b.box(), ax)) - 1;
                    if (across && along <= 2) upR[find(upR, i)] = find(upR, j);
                }
            Map<Integer, List<Rec>> by = new java.util.LinkedHashMap<>();
            for (int i = 0; i < upR.length; i++) by.computeIfAbsent(find(upR, i), k -> new ArrayList<>()).add(runs.get(i));
            jx = new int[joints.size()];
            jz = new int[joints.size()];
            for (int j = 0; j < joints.size(); j++) {
                int[] b = joints.get(j).box();
                jx[j] = var((b[0] + b[2]) / 2);
                jz[j] = var((b[1] + b[3]) / 2);
            }
            int[] arms = new int[joints.size()];
            for (List<Rec> rs : by.values()) {
                Chain c = new Chain(rs);
                for (int e = 0; e < 2; e++) {
                    c.joint[e] = nearJoint(c, e);
                    if (c.joint[e] >= 0) arms[c.joint[e]]++;
                }
                if (c.joint[0] >= 0 && c.joint[0] == c.joint[1]) {
                    why = "run with one joint at both ends";
                    return false;
                }
                chains.add(c);
            }
            // Two joints with no run between them (a segment their pieces cover whole): joined when both lack arms.
            for (int a = 0; a < joints.size(); a++)
                for (int b = a + 1; b < joints.size(); b++) {
                    if (arms[a] >= needArms(joints.get(a)) || arms[b] >= needArms(joints.get(b))) continue;
                    int[] ba = joints.get(a).box(), bb = joints.get(b).box();
                    for (int ax = 0; ax < 2; ax++) {
                        int ac = 1 - ax;
                        boolean across = lo(ba, ac) <= hi(bb, ac) && lo(bb, ac) <= hi(ba, ac);
                        int along = Math.max(lo(ba, ax), lo(bb, ax)) - Math.min(hi(ba, ax), hi(bb, ax)) - 1;
                        if (!across || along < 0 || along > 3) continue;
                        Chain c = new Chain(List.of());
                        c.ax = ax;
                        c.dir = ax;
                        boolean aFirst = lo(ba, ax) < lo(bb, ax);
                        c.joint[0] = aFirst ? a : b;
                        c.joint[1] = aFirst ? b : a;
                        arms[a]++;
                        arms[b]++;
                        chains.add(c);
                        break;
                    }
                }
            for (int j = 0; j < joints.size(); j++)
                if (arms[j] == 0) {
                    why = "joint without runs " + joints.get(j).key();
                    return false;
                }
            // Runs between two joints share the joints' across coordinate.
            for (Chain c : chains) {
                if (c.joint[0] < 0 || c.joint[1] < 0) continue;
                int[] v = c.ax == 0 ? jz : jx;
                int r0 = root(v[c.joint[0]]), r1 = root(v[c.joint[1]]);
                if (r0 != r1) up.set(r0, r1);
            }
            return !chains.isEmpty();
        }

        static int needArms(Rec j) {
            return switch (j.role()) {
                case TEE -> 3;
                case CROSS -> 4;
                case TOWER -> 1;
                default -> 2;
            };
        }

        // The joint just past a run's end e (0 = its low end, 1 = its high end), across from it: index, or -1.
        int nearJoint(Chain c, int e) {
            int best = -1, bestGap = Integer.MAX_VALUE, ax = c.ax, ac = 1 - ax;
            for (int j = 0; j < joints.size(); j++) {
                int[] b = joints.get(j).box();
                if (lo(b, ac) > c.acrHi || hi(b, ac) < c.acrLo) continue;
                int g = e == 0 ? c.lo - hi(b, ax) - 1 : lo(b, ax) - c.hi - 1;
                boolean past = e == 0 ? lo(b, ax) < c.lo : hi(b, ax) > c.hi;
                if (!past || g > 3 || g < -2) continue;
                if (Math.abs(g) < bestGap) {
                    bestGap = Math.abs(g);
                    best = j;
                }
            }
            return best;
        }

        static int axis(Rec r) {
            if (r.role() == PieceSets.Role.STRAIGHT || r.role() == PieceSets.Role.GATE || r.role() == PieceSets.Role.END)
                return ((r.turns() & 3) + r.nativeDir()) % 2;
            return r.box()[2] - r.box()[0] >= r.box()[3] - r.box()[1] ? 0 : 1;
        }

        /** A run of pieces and the segment it is guessed to be. */
        final class Chain {
            final List<Rec> rs;
            int ax, dir, lo, hi, acrLo, acrHi, acr = -1, g, acrMoves;
            final int[] joint = {-1, -1};
            final boolean[] cap = new boolean[2], none = new boolean[2];
            boolean rev, gate, fill, probing, settled;
            int best;

            // A free end without a cap that takes the leftover cells (as end() moves it by g).
            boolean leftoverEnd() {
                for (int e = 0; e < 2; e++) {
                    boolean start = (e == 0) == (d() < 2);
                    if (joint[e] < 0 && !cap[e] && (!start || joint[1 - e] >= 0)) return true;
                }
                return false;
            }

            Chain(List<Rec> rs) {
                this.rs = new ArrayList<>(rs);
                if (rs.isEmpty()) return;
                ax = axis(rs.get(0));
                int ac = 1 - ax;
                lo = acrLo = Integer.MAX_VALUE;
                hi = acrHi = Integer.MIN_VALUE;
                for (Rec r : rs) {
                    lo = Math.min(lo, lo(r.box(), ax));
                    hi = Math.max(hi, hi(r.box(), ax));
                    acrLo = Math.min(acrLo, lo(r.box(), ac));
                    acrHi = Math.max(acrHi, hi(r.box(), ac));
                    gate |= r.role() == PieceSets.Role.GATE;
                    fill |= PieceLayoutCrops.cropOf(r.path()) != null;
                }
                this.rs.sort(java.util.Comparator.comparingInt(r -> lo(r.box(), ax)));
                // Drawn the way its straights point unflipped (the other way, flipped, is tried after).
                Rec s = rs.stream().filter(r -> r.role() == PieceSets.Role.STRAIGHT).findFirst().orElse(rs.get(0));
                dir = Math.floorMod((s.turns() & 3) + s.nativeDir(), 4);
                if (dir % 2 != ax) dir = ax;
                for (Rec r : this.rs)
                    if (r.role() == PieceSets.Role.END) cap[lo(r.box(), ax) == lo ? 0 : 1] = true;
                // A free run's line across: the middle of a cap (caps stand on the line), else of its first straight.
                Rec m = this.rs.stream().filter(r -> r.role() == PieceSets.Role.END).findFirst().orElse(s);
                int w = hi(m.box(), ac) - lo(m.box(), ac) + 1;
                acr = var(lo(m.box(), ac) + (w - 1) / 2);
            }

            int d() {
                return rev ? (dir + 2) % 4 : dir;
            }

            // End e (0 = low, 1 = high along the axis) of the segment.
            int[] end(int e) {
                int j = joint[e];
                if (j >= 0) return new int[]{val.get(root(jx[j])), val.get(root(jz[j]))};
                // The segment's start is the low end when it runs up the axis; the leftover cells go to a free end without a
                // cap: the start's when only it is free, else the end's.
                boolean start = (e == 0) == (d() < 2);
                boolean otherFree = joint[1 - e] < 0;
                boolean left = !cap[e] && (start ? !otherFree : true);
                int along = e == 0 ? lo - (left ? g : 0) : hi + (left ? g : 0);
                int across = acrOf();
                return ax == 0 ? new int[]{along, across} : new int[]{across, along};
            }

            int acrOf() {
                for (int e = 0; e < 2; e++) if (joint[e] >= 0) return ax == 0 ? val.get(root(jz[joint[e]])) : val.get(root(jx[joint[e]]));
                return val.get(root(acr));
            }

            int endX(int e) {
                return end(e)[0];
            }

            int endZ(int e) {
                return end(e)[1];
            }

            Plan.Line line() {
                int[] a = end(d() < 2 ? 0 : 1), b = end(d() < 2 ? 1 : 0);
                if (a[0] != b[0] && a[1] != b[1]) return null;
                return like.between(a[0], a[1], b[0], b[1]).with(like.family(), like.level(), like.variant(), false, gate).withFill(fill).withFlip(rev);
            }

            /** @return true when a guess changed, false when the run came out as recorded, null when nothing is left to try */
            Boolean step(List<Out> got) {
                List<Out> runs = new ArrayList<>();
                for (Out p : got) if (!isJoint(p.role())) runs.add(p);
                java.util.Set<String> want = new java.util.HashSet<>(), have = new java.util.HashSet<>();
                for (Rec r : rs) want.add(r.key());
                for (Out p : runs) have.add(p.key());
                if (want.equals(have) && runs.size() == rs.size()) {
                    // Reproduced: the free end taken as far out as the same pieces allow (a segment drawn past its last piece
                    // keeps the leftover cells there, and a joint later put on that end lands where the drawn one would).
                    if (settled || !leftoverEnd() || g >= gmax) {
                        settled = true;
                        return false;
                    }
                    best = g++;
                    probing = true;
                    return true;
                }
                if (probing) {
                    g = best;
                    probing = false;
                    settled = true;
                    return true;
                }
                if (rs.isEmpty()) return null;
                // Free on both ends: first line the run up across (a joint's run follows its joint).
                if (joint[0] < 0 && joint[1] < 0 && !runs.isEmpty() && acrMoves < 4) {
                    int ac = 1 - ax;
                    Out f = runs.stream().min(java.util.Comparator.comparingInt(p -> lo(p.box(), ax))).get();
                    int d = lo(rs.get(0).box(), ac) - lo(f.box(), ac);
                    if (d != 0) {
                        acrMoves++;
                        val.set(root(acr), val.get(root(acr)) + d);
                        return true;
                    }
                }
                // A cap the record has none of: the player turned it off there.
                boolean capOut = false;
                for (Out p : runs) capOut |= p.role() == PieceSets.Role.END && !want.contains(p.key());
                if (capOut && !none[0] && !none[1]) {
                    for (int e = 0; e < 2; e++) none[e] = joint[e] < 0 && !cap[e];
                    if (none[0] || none[1]) return true;
                }
                if (g < gmax) {
                    g++;
                    return true;
                }
                if (!rev) {
                    rev = true;
                    g = 0;
                    acrMoves = 0;
                    return true;
                }
                return null;
            }
        }
    }
}
