package com.kaddington.wheelcalibration;

/**
 * Presses and holds from the cabinet's button bits. A tap counts when it's let go and only
 * if nothing else was down with it, so starting to hold START + LIVE never taps either one.
 */
final class Buttons {
    static final int START = 0x0020, SHIFT_UP = 0x0040, VIEW = 0x0080, LIVE = 0x0200, SHIFT_DOWN = 0x4000;
    static final int NONE = 0, TAP_START = 1, TAP_LIVE = 2, HOLD_START = 3, HOLD_EXIT = 4;
    static final long HOLD_MS = 1000, TAP_MS = 600;

    private int combo, all;
    private long since, first;
    private boolean fired = true;   // whatever is down when the app opens doesn't count

    /** How far along a hold is, 0 to 1, for START alone or for START + LIVE. */
    float startHold, exitHold;

    int update(long now, int raw) {
        startHold = exitHold = 0;
        if (raw == 0) {
            int was = all;
            boolean tap = !fired && now - first <= TAP_MS;
            all = combo = 0;
            fired = false;
            return tap && was == START ? TAP_START : tap && was == LIVE ? TAP_LIVE : NONE;
        }
        if (all == 0) first = now;
        all |= raw;
        if (raw != combo) { combo = raw; since = now; }
        if (fired) return NONE;
        float t = Math.min(1f, (now - since) / (float) HOLD_MS);
        if (raw == (START | LIVE)) {
            exitHold = t;
            if (t >= 1) { fired = true; return HOLD_EXIT; }
        } else if (raw == START && all == START) {
            startHold = t;
            if (t >= 1) { fired = true; return HOLD_START; }
        }
        return NONE;
    }
}
