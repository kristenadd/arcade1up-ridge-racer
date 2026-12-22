package com.kaddington.wheelcalibration;

/**
 * Converts the cabinet's control readings to degrees and percent. /dev/umidokey3 is the wheel
 * controller's already-calibrated 0-255 output: wheel 0 = full left, 128 = centre,
 * 255 = full right; pedals 255 = released, 0 = fully pressed. So a fixed scale is all we need.
 */
final class Scale {
    static final float LOCK = 120f;   // the wheel turns about 120 degrees each way
    static final int CENTRE = 128, REST = 255, DEAD = 2;

    /** -120 (full left) to +120 (full right). */
    static float degrees(int raw) {
        int d = raw - CENTRE;
        if (Math.abs(d) <= DEAD) return 0;
        return d < 0 ? -LOCK * (-d) / CENTRE : LOCK * d / (255 - CENTRE);
    }

    /** 0 (released) to 100 (fully pressed). */
    static float pedal(int raw) {
        float v = (REST - raw) * 100f / REST;
        return v < 0 ? 0 : v > 100 ? 100 : v;
    }
}
