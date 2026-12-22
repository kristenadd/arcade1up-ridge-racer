package com.kaddington.wheelcalibration;

import java.util.Arrays;

/**
 * Turns the cabinet's 0-255 readings into degrees and percent, from the end points measured
 * in the walk-through. No Android in it, so test/ can run it on a computer.
 */
final class Calibration {
    /** Steps of the walk-through, and the index of what each one measures. */
    static final int LEFT = 0, RIGHT = 1, CENTRE = 2, BRAKE_DOWN = 3, BRAKE_UP = 4, GAS_DOWN = 5, GAS_UP = 6, STEPS = 7;
    /** Byte of /dev/umidokey3 for each control. */
    static final int BRAKE = 0, GAS = 1, WHEEL = 2;
    static final int[] CONTROL = {WHEEL, WHEEL, WHEEL, BRAKE, BRAKE, GAS, GAS};

    /** The controller's own scale, used until the walk-through is done: pedals rest at 255. */
    static final int[] FACTORY = {0, 255, 128, 0, 255, 0, 255};
    static final float LOCK = 135f;
    /** Readings this close to centre or released count as exactly that. */
    static final int REST = 2;
    /** The least travel that can be right: wheel each way, and pedal. */
    static final int MIN_WHEEL = 40, MIN_PEDAL = 40;

    final int[] v;

    Calibration() { this(FACTORY); }
    Calibration(int[] values) { v = values.clone(); }

    /** -135 (full left) to +135 (full right). */
    float degrees(int raw) {
        int d = raw - v[CENTRE];
        if (Math.abs(d) <= REST) return 0;
        float travel = d < 0 ? v[CENTRE] - v[LEFT] - REST : v[RIGHT] - v[CENTRE] - REST;
        float t = Math.min(1, (Math.abs(d) - REST) / travel);
        return d < 0 ? -LOCK * t : LOCK * t;
    }

    float gas(int raw) { return pedal(raw, v[GAS_DOWN], v[GAS_UP]); }
    float brake(int raw) { return pedal(raw, v[BRAKE_DOWN], v[BRAKE_UP]); }

    /** 0 (released) to 100 (all the way down). Pressing lowers the reading. */
    private static float pedal(int raw, int down, int up) {
        float t = (up - REST - raw) / (float) (up - REST - down);
        return 100 * Math.max(0, Math.min(1, t));
    }

    /** Records a step. Returns null, or what to do differently (nothing is recorded then). */
    String record(int step, int raw) {
        String why = null;
        switch (step) {
            case RIGHT:
                if (raw - v[LEFT] < 2 * MIN_WHEEL) why = "That's too close to full left. Turn it all the way right.";
                break;
            case CENTRE:
                if (raw - v[LEFT] < MIN_WHEEL || v[RIGHT] - raw < MIN_WHEEL) why = "That isn't the middle. Let go of the wheel.";
                break;
            case BRAKE_UP: if (raw - v[BRAKE_DOWN] < MIN_PEDAL) why = "The brake didn't move enough. Go back and press it down again."; break;
            case GAS_UP: if (raw - v[GAS_DOWN] < MIN_PEDAL) why = "The gas didn't move enough. Go back and press it down again."; break;
            default: break;
        }
        if (why == null) v[step] = raw;
        return why;
    }

    boolean valid() {
        return v[CENTRE] - v[LEFT] >= MIN_WHEEL && v[RIGHT] - v[CENTRE] >= MIN_WHEEL
                && v[BRAKE_UP] - v[BRAKE_DOWN] >= MIN_PEDAL && v[GAS_UP] - v[GAS_DOWN] >= MIN_PEDAL;
    }

    String save() { return Arrays.toString(v).replaceAll("[\\[\\] ]", ""); }

    /** A saved calibration, or null if there isn't a usable one. */
    static Calibration load(String s) {
        try {
            String[] f = s.split(",");
            if (f.length != STEPS) return null;
            int[] n = new int[STEPS];
            for (int i = 0; i < STEPS; i++) n[i] = Integer.parseInt(f[i]);
            Calibration c = new Calibration(n);
            return c.valid() ? c : null;
        } catch (RuntimeException e) { return null; }
    }

    /** The last few readings of a control: the middle one, or -1 while it's moving. */
    static final class Recent {
        static final int N = 12, STEADY = 4;
        private final int[][] r = new int[N][];
        private int count;

        synchronized void add(int brake, int gas, int wheel) { r[count++ % N] = new int[] {brake, gas, wheel}; }

        synchronized int steady(int control) {
            if (count < N) return -1;
            int[] s = new int[N];
            for (int i = 0; i < N; i++) s[i] = r[i][control];
            Arrays.sort(s);
            return s[N - 1] - s[0] <= STEADY ? s[N / 2] : -1;
        }
    }
}
