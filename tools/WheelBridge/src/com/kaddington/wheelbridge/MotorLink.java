package com.kaddington.wheelbridge;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;

/**
 * Wheel feedback for RetroArch games: an emulator core can't reach the wheel's motor, so it sends
 * how hard the wheel should shake to 127.0.0.1:55410, and this passes it on. 4 bytes: 'W', 'M',
 * 1 (the version), force 0 to 255; once a frame while it isn't 0. The core's side is
 * wheel_motor.c in downloads/mame2003-plus-android/wheel-games.patch.
 *
 * It holds the motor only while a game with a "rumble" setting runs, as the other apps use it too.
 */
final class MotorLink {
    static final int PORT = 55410;
    private static final int TICK_MS = 16;

    private final WheelMotor motor;
    private WheelShake shake;
    private DatagramSocket socket;
    private Thread thread;

    MotorLink(Context context) {
        motor = new WheelMotor(context);
        motor.minIntervalMs = 100;      // at 300 the short jolts never reach their level
    }

    /** @param strength off, weak, normal or strong; null or anything else is off */
    synchronized void set(String strength) {
        stop();
        shake = WheelShake.named(strength);
        if (shake == null) return;
        try {
            socket = new DatagramSocket(PORT, InetAddress.getByName("127.0.0.1"));
        } catch (Exception e) {
            Log.w(BridgeService.TAG, "wheel feedback: no socket", e);
            return;
        }
        if (!motor.open()) {
            Log.i(BridgeService.TAG, "wheel feedback: " + motor.error);
            socket.close();
            return;
        }
        final DatagramSocket s = socket;
        final WheelShake w = shake;
        thread = new Thread(() -> loop(s, w), "wheel feedback");
        thread.start();
        Log.i(BridgeService.TAG, "wheel feedback: " + w.name);
    }

    /** Turns the motor off and lets go of it. */
    synchronized void stop() {
        if (thread == null) return;
        socket.close();                 // ends the thread's receive
        try { thread.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        thread = null;
        motor.close();
        Log.i(BridgeService.TAG, "wheel feedback: off");
    }

    private void loop(DatagramSocket s, WheelShake w) {
        byte[] buf = new byte[16];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        long next = 0;
        while (!s.isClosed()) {
            try {
                long left = w.still() ? 0 : Math.max(1, next - SystemClock.uptimeMillis());
                s.setSoTimeout((int) left);         // 0: until the next packet
                p.setLength(buf.length);
                boolean wasStill = w.still();
                s.receive(p);
                if (p.getLength() == 4 && buf[0] == 'W' && buf[1] == 'M' && buf[2] == 1) w.force(buf[3] & 0xff);
                if (wasStill) next = SystemClock.uptimeMillis();
            } catch (SocketTimeoutException ignored) {
            } catch (Exception e) {
                if (s.isClosed()) return;
                Log.w(BridgeService.TAG, "wheel feedback", e);
                SystemClock.sleep(100);
            }
            long now = SystemClock.uptimeMillis();
            if (now < next) continue;
            next = Math.max(next + TICK_MS, now - TICK_MS);
            motor.setForce(w.tick());
        }
    }
}
