package com.kaddington.wheelcalibration;

/** Detects a held START + LIVE (the exit combo). Whatever is down when the app opens is ignored. */
final class Buttons {
    static final int START = 0x0020, SHIFT_UP = 0x0040, VIEW = 0x0080, LIVE = 0x0200, SHIFT_DOWN = 0x4000;
    static final long HOLD_MS = 1000;

    private int combo;
    private long since;
    private boolean fired = true;   // ignore whatever is held when the app opens
    float exitHold;                 // 0..1, how far along the exit hold is

    /** @return true once START + LIVE have been held long enough. */
    boolean update(long now, int raw) {
        exitHold = 0;
        if (raw == 0) { combo = 0; fired = false; return false; }
        if (raw != combo) { combo = raw; since = now; }
        if (fired) return false;
        if (raw == (START | LIVE)) {
            exitHold = Math.min(1f, (now - since) / (float) HOLD_MS);
            if (exitHold >= 1) { fired = true; return true; }
        }
        return false;
    }
}
