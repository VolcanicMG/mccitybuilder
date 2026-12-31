package com.volcanicmg.mccitybuilder.client;

import com.volcanicmg.mccitybuilder.client.JointEditorScreen.Layout;
import com.volcanicmg.mccitybuilder.client.JointEditorScreen.Run;
import com.volcanicmg.mccitybuilder.planner.JointHelp;
import com.volcanicmg.mccitybuilder.planner.PieceLayout;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * The joint editor's 3D view under the mouse: left-drag on a piece slides it over the ground block by block (a road or
 * wall, or the joint piece itself), left-drag beside the pieces turns the view, right- or middle-drag moves it, the wheel
 * zooms at the cursor. The joint piece has no place of its own in what is saved (every run is stored against it), so
 * dragging it moves the runs the other way and the view along, and the runs stay where they are on screen. The top-down
 * map works the same: a piece is dragged over its cells, anything else (or the other buttons) moves the map, the wheel zooms it.
 */
final class JointEditorMouse {
    /** Pieces by index: a run's, or the joint piece's, or none. */
    static final int JOINT = -1, NONE = -2;

    private final JointEditorScreen ui;
    private enum Drag { NO, TURN, PAN, PIECE }

    private Drag drag = Drag.NO;
    // The view moved off its middle (GUI pixels), and the world blocks everything is drawn off by (the joint piece dragged).
    float panX, panY;
    int offX, offZ;
    // The bounds the view is framed on, kept while the same joint is shown (a dragged piece must not move the view).
    float[] frame;
    private String frameKey;
    // The piece held: its index, the ground cell it was taken at and its height, the runs' {shift, depth, dy} and the offsets then.
    private int held = NONE;
    private float grabX, grabZ, grabY;
    private List<Run> runs0 = List.of();
    private final List<int[]> at0 = new ArrayList<>();
    private int off0X, off0Z, lastX, lastZ;
    // The map's box and cell size this frame, its middle moved (pixels) and its zoom; the drag began on it, where.
    private int[] map;
    private int cell = 1;
    private float mapX, mapY, mapZoom = 1;
    private boolean onMap;
    private double pressX, pressY;

    JointEditorMouse(JointEditorScreen ui) {
        this.ui = ui;
    }

    /** The joint shown from now on, before anything is drawn. @return true when the view has to be framed on it ({@link #frame}) */
    boolean show(String key) {
        if (key.equals(frameKey) && frame != null) return false;
        // The same joint with its piece turned keeps the view where the player put it.
        if (frameKey == null || !key.substring(0, key.lastIndexOf('|')).equals(frameKey.substring(0, frameKey.lastIndexOf('|')))) centre();
        frameKey = key;
        return true;
    }

    /** The view back in the middle, at its first angle and size. */
    void centre() {
        PieceView.yaw = 30;
        PieceView.pitch = 35;
        panX = panY = mapX = mapY = 0;
        mapZoom = 1;
        offX = offZ = 0;
        frame = null;
        PieceView.zoom = 1;
    }

    /** @return true while a piece is dragged */
    boolean dragging() {
        return drag == Drag.PIECE;
    }

    /** @return the piece under the cursor (the one held while dragging), {@link #JOINT} or {@link #NONE} */
    int over(Layout lay, double mx, double my) {
        if (drag == Drag.PIECE) return held;
        return drag != Drag.NO ? NONE : inMap(mx, my) ? pickMap(lay, mx, my) : pick(lay, mx, my, null);
    }

    /** {@link #over} for the map: only while the cursor is on it, or drags from it. */
    int overMap(Layout lay, double mx, double my) {
        return inMap(mx, my) || drag == Drag.PIECE ? over(lay, mx, my) : NONE;
    }

    /** Where the map is drawn this frame. @return its cell size in GUI pixels */
    int map(int x, int y, int w, int h) {
        map = new int[]{x, y, w, h};
        // 33 cells across at its normal size.
        return cell = Math.max(1, Math.round(Math.max(2, Math.min((w - 4) / 33, (h - 4) / 33)) * mapZoom));
    }

    /** @return the GUI x of the map's cell 0 (z: {@link #mapOz}) */
    int mapOx() {
        return map[0] + map[2] / 2 + Math.round(mapX) + offX * cell;
    }

    int mapOz() {
        return map[1] + map[3] / 2 + Math.round(mapY) + offZ * cell;
    }

    private boolean inMap(double mx, double my) {
        return map != null && JointEditorScreen.in(mx, my, map[0], map[1], map[2], map[3]);
    }

    /** @return the piece with a block under a point of the map, the joint piece before its runs, or {@link #NONE} */
    private int pickMap(Layout lay, double mx, double my) {
        if (lay == null) return NONE;
        int x = (int) Math.floor((mx - mapOx()) / cell), z = (int) Math.floor((my - mapOz()) / cell);
        for (int i = JOINT; i < lay.runs().size(); i++) {
            PieceLayout.Grid g = i == JOINT ? lay.joint() : lay.runs().get(i).grid();
            int[] b = i == JOINT ? lay.jb() : ui.runBoxes(lay, lay.runs().get(i)).get(0);
            if (x < b[0] || z < b[1] || x > b[2] || z > b[3]) continue;
            for (int y = 0; y < g.sy(); y++) if (g.id(x - b[0], y, z - b[1]) > 0) return i;
        }
        return NONE;
    }

    private boolean inView(double mx, double my) {
        int[] v = ui.view;
        return v != null && JointEditorScreen.in(mx, my, v[0], v[1], v[2], v[3]);
    }

    /** @return {point, direction} of the line of sight under a GUI point, in layout space, or null before the first frame */
    private Vector3f[] ray(double mx, double my) {
        if (ui.toGui == null) return null;
        Matrix4f inv = new Matrix4f(ui.toGui).invert();
        // Larger GUI depth is nearer to the eye.
        Vector3f a = inv.transformPosition(new Vector3f((float) mx, (float) my, 10000)), b = inv.transformPosition(new Vector3f((float) mx, (float) my, -10000));
        return new Vector3f[]{a.sub(offX, 0, offZ), b.sub(offX, 0, offZ).sub(a)};
    }

    /**
     * @param hit set to where the line of sight meets the piece, or null
     * @return the piece whose block is nearest to the eye under a GUI point, or {@link #NONE}
     */
    private int pick(Layout lay, double mx, double my, Vector3f hit) {
        Vector3f[] ray = lay == null || !inView(mx, my) ? null : ray(mx, my);
        if (ray == null) return NONE;
        int best = NONE;
        double bt = Double.MAX_VALUE;
        for (int i = JOINT; i < lay.runs().size(); i++) {
            PieceLayout.Grid g = i == JOINT ? lay.joint() : lay.runs().get(i).grid();
            int[] b = i == JOINT ? lay.jb() : ui.runBoxes(lay, lay.runs().get(i)).get(0);
            double t = JointHelp.hit(g, ray[0].x - b[0], ray[0].y + g.ground() - (i == JOINT ? 0 : lay.runs().get(i).fit().dy()), ray[0].z - b[1], ray[1].x, ray[1].y, ray[1].z);
            if (t >= 0 && t < bt) {
                bt = t;
                best = i;
            }
        }
        if (best != NONE && hit != null) hit.set(ray[1]).mul((float) bt).add(ray[0]);
        return best;
    }

    /** @return true when the press was in the view */
    boolean press(Layout lay, double mx, double my, int button) {
        onMap = drag == Drag.NO ? inMap(mx, my) : onMap;
        if (!onMap && !inView(mx, my) || drag != Drag.NO) return drag != Drag.NO;
        pressX = mx;
        pressY = my;
        if (button == 1 || button == 2) {
            drag = Drag.PAN;
            return true;
        }
        if (button != 0) return false;
        Vector3f p = new Vector3f();
        held = onMap ? pickMap(lay, mx, my) : pick(lay, mx, my, p);
        if (held == NONE) {
            drag = onMap ? Drag.PAN : Drag.TURN;
            return true;
        }
        ui.pieceSel(held);
        drag = Drag.PIECE;
        grabX = p.x + offX;
        grabY = p.y;
        grabZ = p.z + offZ;
        off0X = offX;
        off0Z = offZ;
        lastX = lastZ = 0;
        runs0 = lay.runs();
        at0.clear();
        if (held == JOINT) at0.addAll(ui.forJoint(runs0));
        else for (Run r : runs0) at0.add(ui.at(r));
        return true;
    }

    /** @return true while the view or a piece is dragged */
    boolean move(double mx, double my, double dx, double dy) {
        switch (drag) {
            case NO -> {
                return false;
            }
            case TURN -> {
                PieceView.yaw += (float) dx * 0.8f;
                PieceView.pitch = Math.max(-10, Math.min(89, PieceView.pitch + (float) dy * 0.8f));
            }
            case PAN -> {
                if (onMap) {
                    mapX += (float) dx;
                    mapY += (float) dy;
                } else {
                    panX += (float) dx;
                    panY += (float) dy;
                }
            }
            case PIECE -> {
                if (onMap) {
                    slide((int) Math.round((mx - pressX) / cell), (int) Math.round((my - pressY) / cell));
                    return true;
                }
                Vector3f[] ray = ray(mx, my);
                // Seen edge-on the ground under the cursor runs away to the horizon: the piece stays.
                if (ray == null || Math.abs(ray[1].y) < 0.12f * ray[1].length()) return true;
                float t = (grabY - ray[0].y) / ray[1].y;
                slide(Math.round(ray[0].x + ray[1].x * t + offX - grabX), Math.round(ray[0].z + ray[1].z * t + offZ - grabZ));
            }
        }
        return true;
    }

    /** The held piece {@code dx}, {@code dz} blocks from where it was taken. */
    private void slide(int dx, int dz) {
        if (dx == lastX && dz == lastZ) return;
        lastX = dx;
        lastZ = dz;
        if (held == JOINT) {
            ui.moveJoint(runs0, at0, dx, dz, 0);
            offX = off0X + dx;
            offZ = off0Z + dz;
        } else {
            Run r = runs0.get(held);
            ui.setDraft(r, JointHelp.bounded(JointHelp.slid(r.out(), at0.get(held), dx, dz)));
        }
    }

    void release() {
        drag = Drag.NO;
        held = NONE;
    }

    /** Zooms so what is under the cursor stays there. @return false outside the view */
    boolean scroll(double mx, double my, double by) {
        if (inMap(mx, my)) {
            int c = cell;
            mapZoom = (float) Math.max(0.5, Math.min(6, mapZoom * (by > 0 ? 1.25 : 1 / 1.25)));
            // The cell under the cursor stays there.
            float k = map(map[0], map[1], map[2], map[3]) / (float) c;
            float mcx = (float) (mx - map[0] - map[2] / 2.0), mcy = (float) (my - map[1] - map[3] / 2.0);
            mapX = mcx - (mcx - mapX) * k;
            mapY = mcy - (mcy - mapY) * k;
            return true;
        }
        if (!inView(mx, my)) return false;
        float was = PieceView.zoom;
        PieceView.zoom = (float) Math.max(0.3, Math.min(12, was * (by > 0 ? 1.15 : 1 / 1.15)));
        float k = PieceView.zoom / was, cx = (float) (mx - ui.view[0] - ui.view[2] / 2.0), cy = (float) (my - ui.view[1] - ui.view[3] / 2.0);
        panX = cx - (cx - panX) * k;
        panY = cy - (cy - panY) * k;
        return true;
    }

    /** @return the one-block step {dx, dz} that goes most nearly (sx, sy) on screen (y down) */
    int[] step(int sx, int sy) {
        int[][] ds = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
        int[] best = ds[0];
        float bd = -Float.MAX_VALUE;
        if (ui.toGui == null) return best;
        for (int[] d : ds) {
            Vector3f v = ui.toGui.transformDirection(new Vector3f(d[0], 0, d[1]));
            float f = v.x * sx + v.y * sy;
            if (f > bd) {
                bd = f;
                best = d;
            }
        }
        return best;
    }
}
