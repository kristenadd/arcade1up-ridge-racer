package com.kaddington.wheelcalibration;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** The whole test screen, drawn on a 1280x960 canvas in Grid Start's colours. */
final class Panel extends View {
    static final int BG = 0xFF070B18, BOX = 0xFF111A33, LINE = 0xFF24304F, ACCENT = 0xFF35D2FF, HILITE = 0xFFFFB627,
            TEXT = 0xFFF2F5FF, DIM = 0xFF8A93B5, WARN = 0xFFFF5A4E, GOOD = 0xFF4ADE80, RED = 0xFFFF6B5E;
    static final float CX = 370, CY = 372, LOCK = Scale.LOCK;
    // This cabinet's shifter gate is inverted: you push the lever DOWN to shift up and UP to
    // shift down. The raw bits are named by lever direction (SHIFT_UP = lever up), so to label
    // each box by the gear action, "SHIFT UP" reads the lever-down bit (SHIFT_DOWN) and
    // "SHIFT DOWN" reads the lever-up bit (SHIFT_UP).
    static final String[] BUTTON = {"START", "VIEW", "LIVE", "SHIFT DOWN", "SHIFT UP"};
    static final int[] BIT = {Buttons.START, Buttons.VIEW, Buttons.LIVE, Buttons.SHIFT_UP, Buttons.SHIFT_DOWN};

    private final MainActivity m;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Typeface heavy = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC);
    private final Typeface bold = Typeface.create("sans-serif-condensed", Typeface.BOLD);

    Panel(MainActivity m) { super(m); this.m = m; }

    private void text(Canvas c, String s, float x, float y, float sz, int col, Typeface f, Paint.Align a) {
        p.setStyle(Paint.Style.FILL); p.setTypeface(f); p.setTextSize(sz); p.setColor(col); p.setTextAlign(a);
        c.drawText(s, x, y, p);
    }
    private void box(Canvas c, float x0, float y0, float x1, float y1, float rd, int col) {
        p.setStyle(Paint.Style.FILL); p.setColor(col); r.set(x0, y0, x1, y1); c.drawRoundRect(r, rd, rd, p);
    }
    private void arc(Canvas c, float radius, float from, float sweep, float w, int col) {
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setColor(col);
        r.set(CX - radius, CY - radius, CX + radius, CY + radius); c.drawArc(r, from - 90, sweep, false, p);
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(BG);
        float s = Math.min(getWidth() / 1280f, getHeight() / 960f);
        c.translate((getWidth() - 1280 * s) / 2, (getHeight() - 960 * s) / 2); c.scale(s, s);
        text(c, "WHEEL & PEDAL TEST", 50, 72, 42, TEXT, heavy, Paint.Align.LEFT);
        wheel(c);
        pedal(c, "BRAKE", 750, RED, m.brake);
        pedal(c, "GAS", 1000, GOOD, m.gas);
        buttons(c);
        footer(c);
        postInvalidateOnAnimation();
    }

    private void wheel(Canvas c) {
        int raw = m.wheel;
        float deg = Scale.angle(raw);
        arc(c, 256, -LOCK, 2 * LOCK, 16, LINE);
        if (deg != 0) arc(c, 256, Math.min(0, deg), Math.abs(deg), 16, ACCENT);
        for (int d = -90; d <= 90; d += 45) {
            double a = Math.toRadians(d);
            float sin = (float) Math.sin(a), cos = (float) Math.cos(a);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4); p.setColor(DIM);
            c.drawLine(CX + sin * 268, CY - cos * 268, CX + sin * 282, CY - cos * 282, p);
            if (d != 0) text(c, (d > 0 ? "+" : "") + d + "\u00b0", CX + sin * 312, CY - cos * 304 + 9, 24, DIM, bold, Paint.Align.CENTER);
        }
        c.save(); c.rotate(deg, CX, CY);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(34); p.setColor(0xFFB9C2DA);
        c.drawLine(CX - 180, CY, CX + 180, CY, p); c.drawLine(CX, CY, CX, CY + 180, p);
        p.setStrokeWidth(42); p.setColor(0xFF4A5674); c.drawCircle(CX, CY, 195, p);
        p.setStyle(Paint.Style.FILL); p.setColor(0xFF4A5674); c.drawCircle(CX, CY, 58, p);
        box(c, CX - 11, CY - 216, CX + 11, CY - 174, 4, HILITE);
        c.restore();
        int n = Math.round(deg);
        text(c, (n > 0 ? "+" : "") + n + "\u00b0", CX, 668, 84, TEXT, bold, Paint.Align.CENTER);
        text(c, n < 0 ? "LEFT" : n > 0 ? "RIGHT" : "CENTER", CX, 700, 28, ACCENT, bold, Paint.Align.CENTER);
        text(c, "RAW " + raw, CX, 730, 24, DIM, bold, Paint.Align.CENTER);
    }

    /** A pedal seen from the side, hinged at the heel: it tilts down to the floor as it's pressed. */
    private void pedal(Canvas c, String name, float x, int col, int raw) {
        float pct = Scale.pedal(raw), hx = x + 24, hy = 440, UP = 58, DOWN = 12, slope = UP + (DOWN - UP) * pct / 100;
        int metal = 0xFFB9C2DA, dark = 0xFF4A5674;
        box(c, x, 170, x + 230, 500, 16, BOX);
        p.setStyle(Paint.Style.FILL); p.setColor(0xFF1A2646);
        r.set(hx - 194, hy - 194, hx + 194, hy + 194); c.drawArc(r, -UP, UP - DOWN, true, p);
        box(c, x + 12, hy + 16, x + 218, hy + 32, 6, dark);
        double a = Math.toRadians(slope);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(10); p.setColor(dark);
        c.drawLine(hx + 112 * (float) Math.cos(a), hy - 112 * (float) Math.sin(a), hx + 128, hy + 18, p);
        c.save(); c.rotate(-slope, hx, hy);
        for (int i = 0; i < 6; i++) box(c, hx + 34 + i * 26, hy - 18, hx + 48 + i * 26, hy - 4, 3, dark);
        box(c, hx, hy - 10, hx + 188, hy + 10, 8, metal);
        c.restore();
        p.setStyle(Paint.Style.FILL); p.setColor(dark); c.drawCircle(hx, hy, 17, p);
        p.setColor(metal); c.drawCircle(hx, hy, 7, p);
        box(c, x, 520, x + 230, 544, 12, LINE);
        if (pct > 0) box(c, x, 520, x + Math.max(24, 230 * pct / 100), 544, 12, col);
        text(c, name, x + 115, 594, 32, TEXT, heavy, Paint.Align.CENTER);
        text(c, Math.round(pct) + "%", x + 115, 668, 72, TEXT, bold, Paint.Align.CENTER);
        text(c, "RAW " + raw, x + 115, 704, 24, DIM, bold, Paint.Align.CENTER);
    }

    private void buttons(Canvas c) {
        for (int i = 0; i < BUTTON.length; i++) {
            boolean on = (m.pressed & BIT[i]) != 0; float x = 50 + i * 239;
            box(c, x, 746, x + 224, 826, 14, on ? HILITE : BOX);
            text(c, BUTTON[i], x + 112, 797, 32, on ? BG : DIM, bold, Paint.Align.CENTER);
        }
    }

    private void footer(Canvas c) {
        if (m.deviceError != null) {
            box(c, 50, 852, 1230, 932, 14, WARN);
            text(c, m.deviceError, 640, 903, 34, BG, bold, Paint.Align.CENTER);
            return;
        }
        float done = m.buttons.exitHold;
        box(c, 50, 852, 1230, 932, 14, BOX);
        if (done > 0) box(c, 50, 852, 50 + Math.max(28, 1180 * done), 932, 14, 0xFF1E6F8C);
        text(c, "HOLD START + LIVE", 76, 903, 34, ACCENT, bold, Paint.Align.LEFT);
        text(c, "Exit", 1204, 903, 34, TEXT, bold, Paint.Align.RIGHT);
    }
}
