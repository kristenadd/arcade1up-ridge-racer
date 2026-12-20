package com.kaddington.gridstart;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.json.JSONObject;

/**
 * Tells the Wheel Bridge which RetroPad buttons the cabinet's controls send for the
 * game being launched (a launch spec's "controls" block), or resets it to its default.
 * RetroArch 1.22.2 doesn't apply remaps to Network RetroPad input, so this is where a
 * game's pedal and gear buttons are set. See the Wheel Bridge's BridgeService.Layout.
 */
final class BridgeLayout {
    static final ComponentName BRIDGE = new ComponentName(
            "com.kaddington.wheelbridge", "com.kaddington.wheelbridge.BridgeService");
    static final String ACTION = "com.kaddington.wheelbridge.LAYOUT";

    /** @param controls the layout, or null for the bridge's default */
    static void send(Context ctx, JSONObject controls) {
        Intent i = new Intent(ACTION).setComponent(BRIDGE);
        if (controls != null) i.putExtra("layout", controls.toString());
        try {
            ctx.startService(i);
        } catch (Exception e) {
            Log.w("GridStart", "can't reach the Wheel Bridge: " + e);
        }
    }
}
