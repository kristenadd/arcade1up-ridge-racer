package com.kaddington.wheelbridge;

/**
 * What the wheel's motor is asked for, 0 to 1, from the force a game sends (MotorLink). The
 * strengths are San Francisco Rush's, which were set by hand on the wheel. One tick is 1/60 s.
 */
final class WheelShake {
    /** Without a new force for this many ticks the game has stopped or paused: only the fade is left. */
    static final int HOLD_TICKS = 6;

    final String name;
    private final float gain, fade;
    private float force, shake;
    private int age;

    private WheelShake(String name, float gain, float fade) { this.name = name; this.gain = gain; this.fade = fade; }

    /** @return null for "off", for anything unknown and for none: the motor is left alone */
    static WheelShake named(String strength) {
        if ("weak".equals(strength)) return new WheelShake("weak", 0.6f, 0.9f);
        if ("normal".equals(strength)) return new WheelShake("normal", 0.8f, 0.92f);
        if ("strong".equals(strength)) return new WheelShake("strong", 1f, 0.94f);
        return null;
    }

    /** A force from the game, 0 to 255. */
    void force(int f) { force = Math.max(0, Math.min(255, f)) / 255f; age = 0; }

    float tick() {
        if (age >= HOLD_TICKS) force = 0; else age++;
        shake = Math.max(shake * fade, force * gain);
        if (shake < 0.01f) shake = 0;
        return shake;
    }

    /** Nothing to do until the next force. */
    boolean still() { return shake == 0 && force == 0; }
}
