package com.kaddington.forcefeedback;

/** What the test screen asks of the motor: a level 0-4 for a time in milliseconds. */
enum Pattern {
    HOLD("Hold", "The chosen level, all the time") {
        @Override int level(long t, int chosen, float gas) { return chosen; }
    },
    GAS("Gas pedal", "The further the pedal, the stronger") {
        @Override int level(long t, int chosen, float gas) { return WheelMotor.levelOf(gas); }
    },
    PULSE("Pulse", "On and off as fast as the interval allows") {
        @Override int level(long t, int chosen, float gas) { return t / Math.max(1, interval) % 2 == 0 ? chosen : 0; }
    },
    BUMP("Bump", "A 0.15 second knock every 1.5 seconds") {
        @Override int level(long t, int chosen, float gas) { return t % 1500 < 150 ? chosen : 0; }
    },
    SWEEP("Sweep", "Every level for a second, off in between") {
        @Override int level(long t, int chosen, float gas) { long s = t / 1000 % 8; return s % 2 == 0 ? (int) s / 2 + 1 : 0; }
    };

    static volatile int interval = 300;
    final String title, help;
    Pattern(String title, String help) { this.title = title; this.help = help; }
    abstract int level(long t, int chosen, float gas);
}
