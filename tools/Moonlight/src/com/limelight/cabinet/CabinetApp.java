package com.limelight.cabinet;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;

/** Starts the cabinet's controls with the app, and gives them every window it opens. */
public class CabinetApp extends Application implements Application.ActivityLifecycleCallbacks {
    @Override public void onCreate() {
        super.onCreate();
        CabinetControls.init(this);
        registerActivityLifecycleCallbacks(this);
    }

    @Override public void onActivityCreated(Activity a, Bundle b) { }
    @Override public void onActivityStarted(Activity a) { WindowKeys.wrap(a.getWindow()); }
    @Override public void onActivityResumed(Activity a) { CabinetControls.get().resume(); }
    @Override public void onActivityPaused(Activity a) { CabinetControls.get().pause(); }
    @Override public void onActivityStopped(Activity a) { }
    @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
    @Override public void onActivityDestroyed(Activity a) { }
}
