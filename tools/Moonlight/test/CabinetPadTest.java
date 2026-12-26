package com.limelight.cabinet;

public class CabinetPadTest {
    static int checks;

    static void eq(String what, long want, long got) {
        checks++;
        if (want != got) throw new AssertionError(what + ": wanted " + want + ", got " + got);
    }

    public static void main(String[] a) {
        eq("full left", -32767, CabinetPad.stick(0));
        eq("centre", 0, CabinetPad.stick(128));
        eq("near centre", 0, CabinetPad.stick(130));
        eq("full right", 32767, CabinetPad.stick(255));

        eq("START", 0x0010, CabinetPad.buttons(0x0020));
        eq("LIVE = Select", 0x0020, CabinetPad.buttons(0x0200));
        eq("VIEW = Y", 0x8000, CabinetPad.buttons(0x0080));
        eq("lever up = shift down = L", 0x0100, CabinetPad.buttons(0x0040));
        eq("lever down = shift up = R", 0x0200, CabinetPad.buttons(0x4000));
        eq("two at once", 0x0030, CabinetPad.buttons(0x0220));
        eq("unknown bits", 0, CabinetPad.buttons(0x9d1f));

        eq("up", 1, CabinetPad.buttonForKey(19));
        eq("down", 2, CabinetPad.buttonForKey(20));
        eq("left", 4, CabinetPad.buttonForKey(21));
        eq("right", 8, CabinetPad.buttonForKey(22));
        eq("Enter = A", 0x1000, CabinetPad.buttonForKey(66));
        eq("Backspace = B", 0x2000, CabinetPad.buttonForKey(67));
        eq("Esc = B", 0x2000, CabinetPad.buttonForKey(111));
        eq("space stays a key", 0, CabinetPad.buttonForKey(62));
        // umidokey2's gas and brake (BUTTON_A, BUTTON_B) mean nothing here
        eq("BUTTON_A", 0, CabinetPad.buttonForKey(96));
        eq("BUTTON_B", 0, CabinetPad.buttonForKey(97));

        CabinetPad.Pedal p = new CabinetPad.Pedal(255);
        eq("released", 0, CabinetPad.trigger(p.read(255)));
        eq("resting wobble", 0, CabinetPad.trigger(p.read(250)));
        eq("normal full press", 255, CabinetPad.trigger(p.read(155)) & 0xff);
        p.read(0);
        eq("one stray reading isn't learned", 155, p.floor);
        eq("still full", 255, CabinetPad.trigger(p.read(155)) & 0xff);
        for (int i = 0; i < 10; i++) p.read(111);
        eq("a deeper press is learned", 111, p.floor);
        eq("half", 128, CabinetPad.trigger(p.read(180)) & 0xff);
        for (int i = 0; i < 50; i++) p.read(0);
        eq("never below the limit", 90, p.floor);
        System.out.println("CabinetPadTest: " + checks + " checks passed");
    }
}
