package com.kaddington.wheelbridge;

/**
 * The steering responses LIVE + VIEW steps through in games whose layout has "wheel_modes".
 * Every mode reaches full lock; they differ in how gentle the centre is, and in whether
 * the wheel's movement is evened out over time (which adds a little lag). Quadratic and cubic
 * are the same curves as PCSX ReARMed's own neGcon response setting, which must be linear
 * for these to be right.
 */
final class WheelMode {
    final String name, detail;
    final double curve;      // output = turn ^ curve
    final int smoothMs;      // time constant of the low-pass filter, 0 = none

    WheelMode(String name, String detail, double curve, int smoothMs) {
        this.name = name; this.detail = detail; this.curve = curve; this.smoothMs = smoothMs;
    }

    static final WheelMode[] ALL = {
        new WheelMode("Linear", "follows the wheel exactly", 1, 0),
        new WheelMode("Gentle", "a little softer near the centre", 1.5, 0),
        new WheelMode("Quadratic", "softer near the centre", 2, 0),
        new WheelMode("Cubic", "softest near the centre", 3, 0),
        new WheelMode("Linear, smoothed", "evens out quick movements", 1, 60),
        new WheelMode("Gentle, smoothed", "softer centre, evens out quick movements", 1.5, 60),
    };

    /** The response curve on an int16 axis value. */
    int shape(int axis) {
        if (curve == 1) return axis;
        int out = (int) Math.round(Math.pow(Math.abs(axis) / 32767.0, curve) * 32767);
        return axis < 0 ? -out : out;
    }

    /** One step of the filter from the last value towards the target, dtMs later. */
    double smooth(double last, int target, double dtMs) {
        if (smoothMs == 0) return target;
        double v = last + (target - last) * (1 - Math.exp(-dtMs / smoothMs));
        return Math.abs(target - v) < 64 ? target : v;   // settle, under a neGcon step (256)
    }
}
