package com.kaddington.wheelcalibration;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * A read-only link to the cabinet's system service for the wheel controller,
 * com.fjtech.ComAssistant/.E3HWService. That service runs as the system user and owns the
 * serial port (/dev/ttyS2), which our app isn't allowed to open for writing itself
 * (CABINET_NOTES.md section 2). Its AIDL (com.fjtech.ComAssistant.ISendCommand) is exported
 * with no permission, so any app can bind it and ask it to send bytes to the controller.
 *
 * This class is deliberately READ ONLY. The one command it can send is A602F211, the stock
 * calibration screen's request for the current readings. The calibration WRITE command
 * (A60FF5...) and the pre-write command (A602F6EE) are not here and must never be added
 * without the owner's explicit say-so: a bad write can mis-set the wheel for every game.
 *
 * Transaction codes and descriptors were read from the 1.0.23 service APK:
 *   ISendCommand                     "com.fjtech.ComAssistant.ISendCommand"
 *     code 1 int  sendCommand(String hex)
 *     code 2 void registerListener(IOnNewCommandArrivedListener)
 *     code 3 void unregisterListener(IOnNewCommandArrivedListener)
 *   IOnNewCommandArrivedListener     "com.fjtech.ComAssistant.IOnNewCommandArrivedListener"
 *     code 1 void onNewCommandArrived(String hex)   (two-way)
 */
final class WheelLink {
    static final String TAG = "WheelCalibration";
    static final String SVC_PACKAGE = "com.fjtech.ComAssistant";
    static final String SVC_ACTION = "com.fjtech.ComAssistant.E3HWService";
    static final String I_SEND = "com.fjtech.ComAssistant.ISendCommand";
    static final String I_LISTEN = "com.fjtech.ComAssistant.IOnNewCommandArrivedListener";
    static final int TX_SEND = 1, TX_REGISTER = 2, TX_UNREGISTER = 3, TX_ON_NEW = 1;

    // The only commands this app may send, both non-destructive. This mirrors the stock
    // calibration screen's idle loop, which sends A60100 (keep-alive) continuously and
    // A602F211 (read current readings) when it wants a value. The write command (A60FF5) and
    // the pre-write command (A602F6EE) are deliberately absent and must never be added here.
    static final String KEEPALIVE = "A60100", READ_COMMAND = "A602F211";
    static final java.util.Set<String> ALLOWED =
            new java.util.HashSet<>(java.util.Arrays.asList(KEEPALIVE, READ_COMMAND));
    static final long STEP_MS = 60;   // the stock loop's cadence is ~50 ms

    enum State { IDLE, BINDING, CONNECTED, NO_SERVICE, ERROR }

    private final Context ctx;
    volatile State state = State.IDLE;
    volatile String detail = "";
    volatile int sent, received;
    volatile boolean probed;
    final Deque<String> replies = new ArrayDeque<>();   // newest first, a few kept
    volatile String lastReply = "";
    volatile long lastReplyAt;

    private IBinder service;
    private boolean bound;
    private Thread poller;
    private volatile boolean running;

    interface OnReply { void reply(String hex); }
    volatile OnReply onReplyCb;

    WheelLink(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    /** The callback the service calls when bytes arrive from the controller. */
    private final Binder listener = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == TX_ON_NEW) {
                data.enforceInterface(I_LISTEN);
                String hex = data.readString();
                onReply(hex);
                if (reply != null) reply.writeNoException();
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = binder;
            try {
                register();
                state = State.CONNECTED;
                detail = "bound, listening";
                Log.i(TAG, "wheel link: connected to " + name.flattenToShortString());
                startPolling();
            } catch (Throwable t) {
                state = State.ERROR;
                detail = String.valueOf(t.getMessage());
                Log.e(TAG, "wheel link register", t);
            }
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            state = State.BINDING;
            detail = "service dropped, will rebind";
            Log.w(TAG, "wheel link: disconnected");
        }
    };

    void start() {
        if (bound) return;
        running = true;
        state = State.BINDING;
        detail = "binding " + SVC_PACKAGE;
        Intent i = new Intent(SVC_ACTION).setPackage(SVC_PACKAGE);
        try {
            bound = ctx.bindService(i, conn, Context.BIND_AUTO_CREATE);
            if (!bound) { state = State.NO_SERVICE; detail = "service not found or bind refused"; }
        } catch (Throwable t) {
            state = State.ERROR; detail = String.valueOf(t.getMessage());
            Log.e(TAG, "wheel link bind", t);
        }
    }

    void stop() {
        running = false;
        if (poller != null) poller.interrupt();
        if (bound) {
            try { unregister(); } catch (Throwable ignored) { }
            try { ctx.unbindService(conn); } catch (Throwable ignored) { }
            bound = false;
        }
        service = null;
        if (state == State.CONNECTED) state = State.IDLE;
    }

    private void register() throws RemoteException {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(I_SEND);
            data.writeStrongBinder(listener);
            service.transact(TX_REGISTER, data, reply, 0);
            reply.readException();
        } finally { data.recycle(); reply.recycle(); }
    }

    private void unregister() throws RemoteException {
        if (service == null) return;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(I_SEND);
            data.writeStrongBinder(listener);
            service.transact(TX_UNREGISTER, data, reply, 0);
            reply.readException();
        } finally { data.recycle(); reply.recycle(); }
    }

    /** Sends the read command only. Any other string is refused, so no write can slip through. */
    private int send(String hex) throws RemoteException {
        if (!ALLOWED.contains(hex)) throw new IllegalArgumentException("read-only link");
        IBinder s = service;
        if (s == null) throw new RemoteException("not connected");
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(I_SEND);
            data.writeString(hex);
            s.transact(TX_SEND, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } finally { data.recycle(); reply.recycle(); }
    }

    private void startPolling() {
        // Keep-alive, keep-alive, read — like the stock screen's idle loop, which the MCU
        // may need before it answers. Every byte sent here is one of the two read-only commands.
        final String[] seq = {KEEPALIVE, KEEPALIVE, READ_COMMAND};
        final int probes = 33;   // ~2 s; the service only broadcasts YM01 frames to listeners,
                                 // so a reply to A60100/A602F211 never comes. Don't inject forever.
        poller = new Thread(() -> {
            for (int i = 0; running && state == State.CONNECTED && i < probes; i++) {
                String cmd = seq[i % seq.length];
                try {
                    int r = send(cmd);
                    sent++;
                    if (sent <= 3) Log.i(TAG, "wheel link: sent " + cmd + " -> " + r);
                } catch (Throwable t) {
                    Log.w(TAG, "wheel link send", t);
                }
                try { Thread.sleep(STEP_MS); } catch (InterruptedException e) { return; }
            }
            probed = true;
            Log.i(TAG, "wheel link: probe done, " + sent + " sent, " + received + " replies");
        }, "wheel-link");
        poller.start();
    }

    private void onReply(String hex) {
        received++;
        lastReply = hex == null ? "" : hex;
        lastReplyAt = android.os.SystemClock.uptimeMillis();
        synchronized (replies) {
            replies.addFirst(lastReply);
            while (replies.size() > 4) replies.removeLast();
        }
        if (received <= 3) Log.i(TAG, "wheel link reply: " + lastReply);
        OnReply cb = onReplyCb;
        if (cb != null) try { cb.reply(lastReply); } catch (Throwable ignored) { }
    }

    /** One short line for the screen. */
    String status() {
        switch (state) {
            case CONNECTED:
                if (received > 0) return "CONNECTED \u00b7 " + received + " replies";
                return probed ? "CONNECTED \u00b7 write channel only (no read-back)"
                              : "CONNECTED \u00b7 " + sent + " sent\u2026";
            case BINDING: return "connecting\u2026";
            case NO_SERVICE: return "service not found";
            case ERROR: return "error: " + detail;
            default: return "idle";
        }
    }
}
