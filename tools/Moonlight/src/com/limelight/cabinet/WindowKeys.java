package com.limelight.cabinet;

import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Sits in front of a window's own key handling and drops everything from umidokey2,
 * which repeats the wheel and pedals as key presses. Moonlight's dialogs are windows of
 * their own; they're found when the window under them loses the focus.
 */
final class WindowKeys implements InvocationHandler {
    private final Window.Callback inner;

    private WindowKeys(Window.Callback inner) { this.inner = inner; }

    static void wrap(Window w) {
        Window.Callback cb = w == null ? null : w.getCallback();
        if (cb == null) return;
        if (Proxy.isProxyClass(cb.getClass()) && Proxy.getInvocationHandler(cb) instanceof WindowKeys) return;
        w.setCallback((Window.Callback) Proxy.newProxyInstance(WindowKeys.class.getClassLoader(),
                new Class<?>[] {Window.Callback.class}, new WindowKeys(cb)));
    }

    @Override public Object invoke(Object proxy, Method m, Object[] args) throws Throwable {
        String name = m.getName();
        if (("dispatchKeyEvent".equals(name) || "dispatchKeyShortcutEvent".equals(name))
                && CabinetControls.isIgnored((KeyEvent) args[0])) {
            return true;   // handled, or Android would turn its B into Back
        }
        try {
            return m.invoke(inner, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        } finally {
            if ("onWindowFocusChanged".equals(name) && !(Boolean) args[0]) {
                CabinetControls.get().focusLost();
                wrapOpenWindows();
            }
        }
    }

    /** Every window of this app. Android has no public way to list them. */
    private static void wrapOpenWindows() {
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object global = wmg.getMethod("getInstance").invoke(null);
            Field views = wmg.getDeclaredField("mViews");
            views.setAccessible(true);
            for (Object v : new ArrayList<>((List<?>) views.get(global))) {
                if (!((View) v).getClass().getName().endsWith(".DecorView")) continue;
                Field window = v.getClass().getDeclaredField("mWindow");
                window.setAccessible(true);
                wrap((Window) window.get(v));
            }
        } catch (Exception e) {
            Log.w(CabinetControls.TAG, "dialog windows", e);
        }
    }
}
