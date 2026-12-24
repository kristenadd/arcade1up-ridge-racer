package com.kaddington.wheelcalibration;

/**
 * Turns /dev/umidokey3's bytes into degrees and percent. The bytes are also shown, as RAW:
 * wheel 0 = full left, 128 = centre, 255 = full right; pedals 255 = released, 0 = fully pressed.
 * This is a fixed scale, not a calibration, and it has no dead zone.
 */
final class Scale {
    /** The wheel reads 0 and 255 at about 90 degrees each way. It turns further, but the sensor doesn't. */
    static final float LOCK = 90f;
    static final int CENTRE = 128, REST = 255;

    /** -90 (full left) to +90 (full right). */
    static float angle(int raw) {
        int d = raw - CENTRE;
        return d < 0 ? LOCK * d / CENTRE : LOCK * d / (255 - CENTRE);
    }

    /** 0 (released) to 100 (fully pressed). */
    static float pedal(int raw) { return (REST - raw) * 100f / REST; }
}
