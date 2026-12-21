package com.kaddington.gridstart;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.FileInputStream;
import java.util.HashSet;
import java.util.Set;

/**
 * Brings Grid Start back from an app it can't change, such as the stock Ridge Racer
 * launcher. Started when Grid Start launches something whose launch spec has a
 * "return" block, and stopped when Grid Start is in front again.
 *
 * <pre>
 * "return": {
 *   "packages": ["com.arcade", "com.arcade1up.RidgeRacer_en"],   watched while one is in front
 *   "hold": ["START", "LIVE"], "hold_ms": 1000,                  held together anywhere in them
 *   "brake_on": ["com.arcade/.activity.RacerGameHomeActivity"],  brake pressed on these screens
 *   "close": true                       end the packages' processes once Grid Start is back
 * }
 * </pre>
 *
 * Seeing which app is in front needs usage access, and opening Grid Start from the
 * background needs "display over other apps" (Android 10's exemption):
 *   adb shell appops set com.kaddington.gridstart GET_USAGE_STATS allow
 *   adb shell appops set com.kaddington.gridstart SYSTEM_ALERT_WINDOW allow
 */
public class ReturnWatcher extends Service implements Runnable {
    static final String TAG = "GridStart";
    static final String EXTRA_SPEC = "spec";

    static final int NOTE_ID = 7;
    static final String CHANNEL = "return";

    private volatile boolean running;
    private Thread thread;

    // From the spec
    private final Set<String> packages = new HashSet<>();
    private final Set<String> brakeOn = new HashSet<>();
    private int holdMask;
    private long holdMs = 1000;

    // State (watcher thread only)
    private String fgPackage = "", fgClass = "";
    private long eventsFrom;
    private boolean seenWatched;
    private long holdSince;
    private boolean brakeArmed, brakeDown;
    private int brakeFloor = 120;
    private long returnedAt;

    static void start(Context ctx, JSONObject spec) {
        Intent i = new Intent(ctx, ReturnWatcher.class).putExtra(EXTRA_SPEC, spec.toString());
        try { ctx.startService(i); } catch (Exception e) { Log.w(TAG, "return watcher", e); }
    }

    static void stop(Context ctx) { ctx.stopService(new Intent(ctx, ReturnWatcher.class)); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        try {
            parse(new JSONObject(intent != null ? intent.getStringExtra(EXTRA_SPEC) : "{}"));
        } catch (Exception e) {
            Log.w(TAG, "return spec", e);
            stopSelf();
            return START_NOT_STICKY;
        }
        foreground();
        if (!running) {
            running = true;
            thread = new Thread(this, "ReturnWatcher");
            thread.start();
        }
        Log.i(TAG, "return watcher: packages " + packages + ", hold mask 0x" + Integer.toHexString(holdMask)
                + " for " + holdMs + " ms, brake on " + brakeOn);
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        if (thread != null) thread.interrupt();
        super.onDestroy();
    }

    private boolean close;

    private void parse(JSONObject r) {
        close = r.optBoolean("close", false);
        packages.clear();
        brakeOn.clear();
        JSONArray p = r.optJSONArray("packages");
        for (int i = 0; p != null && i < p.length(); i++) packages.add(p.optString(i));
        JSONArray b = r.optJSONArray("brake_on");
        for (int i = 0; b != null && i < b.length(); i++) {
            // "pkg/.Name" or "pkg/full.Name" -> the full class name UsageEvents reports
            String s = b.optString(i);
            int slash = s.indexOf('/');
            if (slash > 0) {
                String pkg = s.substring(0, slash), cls = s.substring(slash + 1);
                s = cls.startsWith(".") ? pkg + cls : cls;
                packages.add(pkg);
            }
            brakeOn.add(s);
        }
        holdMask = 0;
        JSONArray h = r.optJSONArray("hold");
        for (int i = 0; h != null && i < h.length(); i++) {
            switch (h.optString(i).toUpperCase()) {
                case "START": holdMask |= CabinetInput.RAW_START; break;
                case "LIVE": holdMask |= CabinetInput.RAW_LIVE; break;
                case "VIEW": holdMask |= CabinetInput.RAW_VIEW; break;
                case "SHIFT_UP": holdMask |= CabinetInput.RAW_SHIFT_UP; break;
                case "SHIFT_DOWN": holdMask |= CabinetInput.RAW_SHIFT_DOWN; break;
            }
        }
        holdMs = r.optLong("hold_ms", 1000);
    }

    /** A foreground service, so Android doesn't stop it while the other app runs. */
    private void foreground() {
        Notification.Builder nb;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Return to Grid Start",
                    NotificationManager.IMPORTANCE_MIN));
            nb = new Notification.Builder(this, CHANNEL);
        } else {
            nb = new Notification.Builder(this);
        }
        nb.setSmallIcon(android.R.drawable.ic_media_play)
          .setContentTitle("Grid Start")
          .setContentText("Hold START + LIVE to return");
        startForeground(NOTE_ID, nb.build());
    }

    // ------------------------------------------------------------------ watcher thread

    @Override public void run() {
        UsageStatsManager usm = (UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
        eventsFrom = System.currentTimeMillis() - 10 * 60 * 1000;
        FileInputStream analog = null, digital = null;
        byte[] a = new byte[8], d = new byte[8];
        long nextFg = 0, lastOpen = 0;
        while (running) {
            long now = SystemClock.uptimeMillis();
            if (now >= nextFg) { updateForeground(usm); nextFg = now + 250; }

            boolean watched = packages.contains(fgPackage);
            if (watched) seenWatched = true;
            else if (seenWatched && getPackageName().equals(fgPackage)) { stopSelf(); break; }

            if (!watched) {
                // Nothing to do; let go of the devices until a watched app is in front.
                close(analog); close(digital); analog = digital = null;
                holdSince = 0; brakeArmed = false;
                sleep(200);
                continue;
            }
            if ((analog == null || digital == null) && now - lastOpen > 2000) {
                lastOpen = now;
                try { if (analog == null) analog = new FileInputStream("/dev/umidokey3"); } catch (Exception e) { analog = null; }
                try { if (digital == null) digital = new FileInputStream("/dev/umidokey"); } catch (Exception e) { digital = null; }
            }
            int brake = 255, raw = 0;
            try { if (analog != null && analog.read(a) >= 1) brake = a[0] & 0xff; }
            catch (Exception e) { close(analog); analog = null; }
            try { if (digital != null && digital.read(d) >= 2) raw = (d[0] & 0xff) | (d[1] & 0xff) << 8; }
            catch (Exception e) { close(digital); digital = null; }
            step(now, brake, raw);
            sleep(20);
        }
        close(analog);
        close(digital);
    }

    private void step(long now, int brakeRaw, int raw) {
        if (now - returnedAt < 3000) return;   // already on the way back

        // Held buttons, anywhere in the watched apps
        if (holdMask != 0 && (raw & holdMask) == holdMask) {
            if (holdSince == 0) holdSince = now;
            else if (now - holdSince >= holdMs) { goBack("hold"); return; }
        } else {
            holdSince = 0;
        }

        // Brake, only on the listed screens, and only a press that starts there
        if (brakeRaw < brakeFloor) brakeFloor = brakeRaw;
        float brake = CabinetInput.pedal(brakeRaw, brakeFloor);
        boolean down = brakeDown ? brake > CabinetInput.PEDAL_OFF : brake > CabinetInput.PEDAL_ON;
        if (!brakeOn.contains(fgClass)) {
            brakeArmed = false;
        } else if (!down) {
            brakeArmed = true;
        } else if (!brakeDown && brakeArmed) {
            goBack("brake on " + fgClass);
        }
        brakeDown = down;
    }

    private void goBack(String why) {
        Log.i(TAG, "return to Grid Start: " + why);
        returnedAt = SystemClock.uptimeMillis();
        holdSince = 0;
        brakeArmed = false;
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        try { startActivity(i); } catch (Exception e) { Log.e(TAG, "return", e); }
        if (close) closeLater(new HashSet<>(packages), getApplicationContext());
    }

    /**
     * Ends the packages' processes once they're behind Grid Start. Grid Start can't
     * force-stop other apps, but killBackgroundProcesses (KILL_BACKGROUND_PROCESSES, a
     * normal permission) ends any that are in the background, system apps included.
     * Its own thread, since this service stops as soon as Grid Start is in front.
     */
    private static void closeLater(final Set<String> pkgs, final Context ctx) {
        new Thread(() -> {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            for (long wait : new long[] {1200, 2500}) {   // again, in case one was still on its way out
                sleep(wait);
                for (String p : pkgs) {
                    try { am.killBackgroundProcesses(p); } catch (Exception e) { Log.w(TAG, "close " + p, e); }
                }
            }
            Log.i(TAG, "closed " + pkgs);
        }, "gridstart-close").start();
    }

    /** Follows the resumed activity through usage events (needs usage access). */
    private void updateForeground(UsageStatsManager usm) {
        if (usm == null) return;
        long now = System.currentTimeMillis();
        UsageEvents ev;
        try { ev = usm.queryEvents(eventsFrom, now); } catch (Exception e) { return; }
        if (ev == null) return;
        UsageEvents.Event e = new UsageEvents.Event();
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                fgPackage = e.getPackageName() != null ? e.getPackageName() : "";
                fgClass = e.getClassName() != null ? e.getClassName() : "";
                Log.i(TAG, "in front: " + fgPackage + " " + fgClass);
            }
            eventsFrom = Math.max(eventsFrom, e.getTimeStamp() + 1);
        }
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private static void close(FileInputStream s) {
        try { if (s != null) s.close(); } catch (Exception ignored) { }
    }
}
