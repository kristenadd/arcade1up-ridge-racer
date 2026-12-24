package com.kaddington.wheelcalibration;

/** Run with test/run.sh. */
public class ScaleTest {
    static void eq(Object w, Object g) { if (!String.valueOf(w).equals(String.valueOf(g))) throw new AssertionError("want " + w + " got " + g); }
    static void near(float w, float g) { if (Math.abs(w - g) > 0.6f) throw new AssertionError("want " + w + " got " + g); }

    public static void main(String[] a) {
        // The drawn angle: 0 left, 128 centre, 255 right, and every value moves it (no dead-band)
        eq(-90f, Scale.angle(0)); eq(0f, Scale.angle(128)); eq(90f, Scale.angle(255));
        near(-45f, Scale.angle(64)); near(45f, Scale.angle(191));
        for (int i = 1; i < 256; i++) if (Scale.angle(i) <= Scale.angle(i - 1)) throw new AssertionError("not monotonic at " + i);
        // Pedal bars: 255 released = empty, 0 pressed = full
        eq(0f, Scale.pedal(255)); eq(100f, Scale.pedal(0)); near(50f, Scale.pedal(128));

        // Buttons: whatever is held at open is ignored; only START+LIVE held fires
        Buttons b = new Buttons(); int S = Buttons.START, L = Buttons.LIVE;
        eq(false, b.update(0, S | L)); eq(false, b.update(2000, S | L));   // held at open: never fires
        eq(false, b.update(2100, 0));
        eq(false, b.update(2200, S | L)); eq(false, b.update(3000, S | L)); eq(true, b.update(3200, S | L));
        // A single button never exits
        Buttons b2 = new Buttons(); eq(false, b2.update(0, 0)); eq(false, b2.update(100, S)); eq(false, b2.update(3000, S));
        System.out.println("all passed");
    }
}
