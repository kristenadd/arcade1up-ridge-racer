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
    /** A RetroArch launch that loads a game (a "ROM" extra), not one that opens its menu. */
    static boolean isRetroArchGame(JSONObject spec) {
        JSONObject x = spec.optJSONObject("extras");
        return spec.optString("package").startsWith("com.retroarch") && x != null && x.has("ROM");
    }

    static final ComponentName BRIDGE = new ComponentName(
            "com.kaddington.wheelbridge", "com.kaddington.wheelbridge.BridgeService");
    static final String ACTION = "com.kaddington.wheelbridge.LAYOUT";

    /** @param controls the layout, or null for the bridge's default */
    static void send(Context ctx, JSONObject controls) { send(ctx, controls, false); }

    /**
     * @param quit true when Grid Start is starting a game in RetroArch: START + VIEW then
     *             quits RetroArch (back to Grid Start) instead of closing the game to its menu
     */
    static void send(Context ctx, JSONObject controls, boolean quit) {
        Intent i = new Intent(ACTION).setComponent(BRIDGE);
        if (controls != null) i.putExtra("layout", controls.toString());
        i.putExtra("quit_on_exit", quit);
        try {
            ctx.startService(i);
        } catch (Exception e) {
            Log.w("GridStart", "can't reach the Wheel Bridge: " + e);
        }
    }
}
