package com.kaddington.wheelbridge;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;

/** Status screen: starts the bridge service and shows what it is sending. */
public class MainActivity extends Activity {
    Panel panel;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent s = new Intent(this, BridgeService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(s); else startService(s);
        panel = new Panel(this);
        setContentView(panel);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        // umidokey2 repeats the wheel and pedals as keys; unhandled, Android turns its B into Back.
        if (e.getDevice() != null && "umidokey2".equals(e.getDevice().getName())) return true;
        int kc = e.getKeyCode();
        if ((kc == KeyEvent.KEYCODE_BACK || kc == KeyEvent.KEYCODE_ESCAPE) && e.getAction() == KeyEvent.ACTION_UP) {
            finish(); // the service keeps running
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    class Panel extends View {
        final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG), s = new Paint(Paint.ANTI_ALIAS_FLAG),
                bar = new Paint(), frame = new Paint();

        Panel(Context c) {
            super(c);
            setBackgroundColor(Color.BLACK);
            t.setColor(Color.WHITE); t.setTextSize(40);
            s.setColor(Color.LTGRAY); s.setTextSize(28);
            frame.setColor(Color.GRAY); frame.setStyle(Paint.Style.STROKE); frame.setStrokeWidth(3);
        }

        /** Draws a centred bar for an int16 axis value. */
        void axis(Canvas c, String label, int v, float y, int color) {
            float x0 = 40, x1 = getWidth() * 0.65f, mid = (x0 + x1) / 2;
            c.drawText(label, x0, y - 12, t);
            c.drawRect(x0, y, x1, y + 50, frame);
            bar.setColor(color);
            float end = mid + (x1 - x0) / 2 * v / 32767f;
            c.drawRect(Math.min(mid, end), y, Math.max(mid, end), y + 50, bar);
            c.drawLine(mid, y - 6, mid, y + 56, t);
            c.drawText(String.valueOf(v), x1 + 20, y + 40, t);
        }

        @Override protected void onDraw(Canvas c) {
            float y = 60;
            c.drawText("Wheel Bridge -> RetroArch Network RetroPad (player 1, UDP 127.0.0.1:55400)", 40, y, t);
            y += 50;
            c.drawText("Status: " + (BridgeService.running ? "RUNNING" : "stopped")
                    + (BridgeService.lastError != null ? "   ERROR: " + BridgeService.lastError : "")
                    + "     (Esc/Back closes this screen; the bridge keeps running)", 40, y, s);
            y += 40;
            BridgeService.Layout g = BridgeService.gameLayout;
            c.drawText("Layout: " + (g == null ? "default (gas=A+R2, brake=B+L2, wheel=menu Up/Down, shifter=R/L)"
                    : BridgeService.describe(g) + (BridgeService.menuOpen ? "   [RetroArch menu open: default]" : "")), 40, y, s);
            y += 70;
            axis(c, "Left stick X  <-  wheel", BridgeService.outWheel, y, Color.rgb(80, 160, 255));
            y += 120;
            axis(c, "Right stick Y  <-  gas (up) / brake (down)", BridgeService.outPedals, y, Color.rgb(240, 180, 60));
            y += 100;
            c.drawText("raw  brake=" + BridgeService.rawBrake + "  gas=" + BridgeService.rawGas
                    + "  wheel=" + BridgeService.rawWheel + "  byte3=" + BridgeService.rawExtra, 40, y, s);
            y += 40;
            c.drawText("pedal full-press learned:  gas=" + BridgeService.gasFloor + "  brake=" + BridgeService.brakeFloor
                    + "   (press each pedal to the floor once)", 40, y, s);
            y += 40;
            c.drawText(String.format("cabinet keys=0x%04x   RetroPad buttons=0x%04x   (Select=coin, Start, A/R2=gas, B/L2=brake, wheel=menu Up/Down, shifter=R/L gears)",
                    Math.max(BridgeService.rawButtons, 0), BridgeService.outButtons), 40, y, s);
            y += 40;
            c.drawText("reads=" + BridgeService.reads + "   packets sent=" + BridgeService.packetsSent, 40, y, s);
            y += 60;
            c.drawText("RetroArch setup: Settings > Network > Network Gamepad (Remote RetroPad) = ON,", 40, y, s);
            y += 36;
            c.drawText("  User 1 Remote Enable = ON, Base port 55400.  Menu: LIVE + START.  Coin: LIVE.", 40, y, s);
            postInvalidateDelayed(50);
        }
    }
}
