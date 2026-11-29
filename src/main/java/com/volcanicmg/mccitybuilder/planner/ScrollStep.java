package com.volcanicmg.mccitybuilder.planner;

/**
 * The pure part of stepping a planned segment or piece up and down with the scroll wheel: scroll deltas (a trackpad
 * sends fractions) add up and give one step once a whole notch has gathered, at most one step per {@link #MIN_GAP_MS};
 * a step is clamped to a range around where the thing was laid; steps close together share one undo step.
 */
public final class ScrollStep {
    /** At most one step per this long (ms). */
    public static final long MIN_GAP_MS = 120;
    /** A step this soon after the last belongs to the same scroll gesture (one undo step; the accumulator also forgets after it). */
    public static final long GESTURE_MS = 500;
    /** How far from where it was laid a step may take a segment or piece (blocks). */
    public static final int RANGE = 16;

    private double acc;
    private long lastStep = Long.MIN_VALUE / 2, lastFeed = Long.MIN_VALUE / 2;

    /**
     * Adds a scroll delta (notches; fractions allowed).
     *
     * @param now the time (ms)
     * @return -1, 0 or +1: one step down, none yet, one step up (the notch is used up only when a step is taken, so a held
     * wheel steps at the rate limit instead of losing notches)
     */
    public int feed(double delta, long now) {
        // A pause forgets what was gathered; a turn the other way starts over.
        if (now - lastFeed > GESTURE_MS || delta != 0 && acc != 0 && Math.signum(delta) != Math.signum(acc)) acc = 0;
        lastFeed = now;
        acc += delta;
        if (Math.abs(acc) < 1 || now - lastStep < MIN_GAP_MS) return 0;
        int step = acc > 0 ? 1 : -1;
        acc -= step;
        lastStep = now;
        return step;
    }

    /** @return true when a step at {@code now} starts a new scroll gesture (so one undo checkpoint is due); call before taking it */
    public boolean newGesture(long now) {
        return now - lastStep > GESTURE_MS;
    }

    /** Forgets everything gathered (the pointer moved to another thing). */
    public void reset() {
        acc = 0;
        lastStep = lastFeed = Long.MIN_VALUE / 2;
    }

    /**
     * @param current the offset now, {@code origin} where it was laid, {@code step} +1 / -1
     * @return the offset after the step, kept within {@link #RANGE} of the origin (one already outside may only move back toward it)
     */
    public static int clamp(int current, int step, int origin) {
        int lo = origin - RANGE, hi = origin + RANGE, next = current + step;
        if (next > hi && step > 0) return Math.max(current, hi);
        if (next < lo && step < 0) return Math.min(current, lo);
        return next;
    }
}
