package com.kaddington.wheelcalibration;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * A timestamped, append-only history of calibrations and controller replies, so there's
 * always a last-known-good set to go back to.
 *
 * It lives at getExternalFilesDir()/calibration-log.txt (pull it with
 *   adb pull /sdcard/Android/data/com.kaddington.wheelcalibration/files/calibration-log.txt).
 *
 * Nothing here writes to the wheel. When a write to the controller is ever added, it MUST
 * call backup() with the current values first, so this log holds the set to restore to.
 */
final class CalibrationLog {
    static final String TAG = "WheelCalibration";
    private final File file;
    private final SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    CalibrationLog(Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        if (dir == null) dir = ctx.getFilesDir();
        file = new File(dir, "calibration-log.txt");
    }

    String path() { return file.getAbsolutePath(); }

    /** A calibration this app saved for its own screen (the 7 end points). */
    void saved(int[] values) { append("saved   ", join(values)); }

    /** The current values, recorded before anything would change them. */
    void backup(String values) { append("backup  ", values); }

    /** A raw reply from the controller (logged on change, so the file doesn't fill with repeats). */
    private String lastReply;
    void reply(String hex) {
        if (hex == null || hex.equals(lastReply)) return;
        lastReply = hex;
        append("reply   ", hex);
    }

    private void append(String tag, String data) {
        try (FileWriter w = new FileWriter(file, true)) {
            w.write(stamp.format(new Date()) + "  " + tag + "  " + data + "\n");
        } catch (Exception e) {
            Log.w(TAG, "calibration log", e);
        }
    }

    private static String join(int[] v) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < v.length; i++) s.append(i == 0 ? "" : ",").append(v[i]);
        return s.toString();
    }
}
