package com.kaddington.gridstart;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;

/**
 * Turns a resolved launch spec into an Intent.
 *
 * <pre>
 * {
 *   "package":  "com.retroarch.ra32",                  required
 *   "activity": "com.retroarch...RetroActivityFuture",  optional; ".Name" is relative to package.
 *                                                       Without it, the package's launch intent.
 *   "action": "...", "data": "...", "type": "...", "categories": ["..."],
 *   "extras": { "ROM": "${rom}", "speed": 2, "attract": false, "car": "int:${car}" },
 *                                                       strings that come out empty are left out;
 *                                                       "int:<n>" is sent as an int (left out if empty)
 *   "flags": ["clear_task", "clear_top", "no_history", "exclude_from_recents", "no_animation"],
 *   "requires": ["${rom}"]                              files that must exist first
 * }
 * </pre>
 */
final class Launch {
    static Intent build(Context ctx, JSONObject spec) throws Exception {
        String pkg = spec.optString("package", "");
        if (pkg.isEmpty()) throw new Exception("launch has no \"package\"");
        String act = spec.optString("activity", "");
        Intent i;
        if (!act.isEmpty()) {
            i = new Intent();
            i.setComponent(new ComponentName(pkg, act.startsWith(".") ? pkg + act : act));
            String action = spec.optString("action", Intent.ACTION_MAIN);
            i.setAction(action);
        } else {
            PackageManager pm = ctx.getPackageManager();
            i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) i = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) throw new Exception(pkg + " is not installed");
            if (spec.has("action")) i.setAction(spec.optString("action"));
        }
        String data = spec.optString("data", ""), type = spec.optString("type", "");
        if (!data.isEmpty() && !type.isEmpty()) i.setDataAndType(Uri.parse(data), type);
        else if (!data.isEmpty()) i.setData(Uri.parse(data));
        else if (!type.isEmpty()) i.setType(type);

        JSONArray cats = spec.optJSONArray("categories");
        if (cats != null) for (int k = 0; k < cats.length(); k++) i.addCategory(cats.optString(k));

        JSONObject extras = spec.optJSONObject("extras");
        if (extras != null) {
            Iterator<String> it = extras.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = extras.get(k);
                if (v instanceof Boolean) i.putExtra(k, (Boolean) v);
                else if (v instanceof Integer) i.putExtra(k, (Integer) v);
                else if (v instanceof Long) i.putExtra(k, (Long) v);
                else if (v instanceof Double) i.putExtra(k, ((Double) v).floatValue());
                else {
                    String s = String.valueOf(v);
                    if (s.startsWith("int:")) {
                        // A number filled in from a ${var}: an int extra, or none if it's empty.
                        try { i.putExtra(k, Integer.parseInt(s.substring(4).trim())); }
                        catch (NumberFormatException e) { /* empty or not a number: left out */ }
                    } else if (!s.isEmpty()) i.putExtra(k, s);
                }
            }
        }

        int flags = Intent.FLAG_ACTIVITY_NEW_TASK;
        JSONArray fl = spec.optJSONArray("flags");
        if (fl != null)
            for (int k = 0; k < fl.length(); k++) {
                String f = fl.optString(k);
                if ("clear_task".equals(f)) flags |= Intent.FLAG_ACTIVITY_CLEAR_TASK;
                else if ("clear_top".equals(f)) flags |= Intent.FLAG_ACTIVITY_CLEAR_TOP;
                else if ("single_top".equals(f)) flags |= Intent.FLAG_ACTIVITY_SINGLE_TOP;
                else if ("no_history".equals(f)) flags |= Intent.FLAG_ACTIVITY_NO_HISTORY;
                else if ("exclude_from_recents".equals(f)) flags |= Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS;
                else if ("no_animation".equals(f)) flags |= Intent.FLAG_ACTIVITY_NO_ANIMATION;
                else if ("reset_task".equals(f)) flags |= Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED;
            }
        i.addFlags(flags);
        return i;
    }

    /** One line for the log: what would be run, as an `am start` command. */
    static String describe(Intent i) {
        StringBuilder sb = new StringBuilder("am start");
        if (i.getComponent() != null) sb.append(" -n ").append(i.getComponent().flattenToShortString());
        else if (i.getPackage() != null) sb.append(" -p ").append(i.getPackage());
        if (i.getAction() != null) sb.append(" -a ").append(i.getAction());
        if (i.getData() != null) sb.append(" -d '").append(i.getData()).append('\'');
        if (i.getExtras() != null)
            for (String k : i.getExtras().keySet()) {
                Object v = i.getExtras().get(k);
                String flag = v instanceof Boolean ? "--ez" : v instanceof Integer ? "--ei" : v instanceof Long ? "--el"
                        : v instanceof Float ? "--ef" : "--es";
                sb.append(' ').append(flag).append(' ').append(k).append(" '").append(v).append('\'');
            }
        return sb.toString();
    }
}
