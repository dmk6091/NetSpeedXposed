package com.dmk.ostweaks;

import android.graphics.Rect;
import android.view.View;

import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Auto icon colour: status bar icons follow what is actually behind the status bar, not the app's
 * light/dark request (YouTube in light theme asks for dark icons over its black video area).
 * The area under the status bar is sampled with WM Shell's RegionSamplingHelper (the same composition
 * sampling the gesture bar uses); the main status bar's LightBarTransitionsController.setIconsDark
 * is then answered with "dark icons only on a light background".
 */
final class SbAutoTint {
    private static final String TAG = Hook.TAG + "auto tint: ";
    private static volatile Object dispatcher, controller;
    private static volatile Boolean regionDark;   // null until the first sample
    private static boolean installed;

    static void install(ClassLoader cl) {
        if (installed) return;
        installed = true;
        Class<?> did = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.phone.DarkIconDispatcherImpl", cl);
        Class<?> ltc = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.phone.LightBarTransitionsController", cl);
        Class<?> sbv = XposedHelpers.findClassIfExists("com.android.systemui.statusbar.phone.PhoneStatusBarView", cl);
        Class<?> rsh = XposedHelpers.findClassIfExists("com.android.wm.shell.shared.handles.RegionSamplingHelper", cl);
        Class<?> cb = XposedHelpers.findClassIfExists("com.android.wm.shell.shared.handles.RegionSamplingHelper$SamplingCallback", cl);
        if (did == null || ltc == null || sbv == null || rsh == null || cb == null) {
            XposedBridge.log(TAG + "classes missing: " + (did != null) + (ltc != null) + (sbv != null) + (rsh != null) + (cb != null));
            return;
        }
        // the main display's dispatcher (first one created, display 0) and its transitions controller
        XposedBridge.hookAllConstructors(did, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.args.length > 0 && p.args[0] instanceof Integer && (Integer) p.args[0] != 0) return;
                if (dispatcher != null) return;
                dispatcher = p.thisObject;
                controller = XposedHelpers.getObjectField(p.thisObject, "mTransitionsController");
            }
        });
        XposedBridge.hookAllMethods(ltc, "setIconsDark", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Boolean dark = regionDark;
                if (dark == null || p.thisObject != controller || p.args.length < 1) return;
                boolean darkIcons = !dark;
                p.args[0] = darkIcons;
                if (darkIcons) {
                    try { XposedHelpers.callMethod(dispatcher, "setIconsDarkArea", (Object) null); } catch (Throwable ignored) { }
                }
            }
        });
        XposedBridge.hookAllMethods(sbv, "onAttachedToWindow", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                try { startSampling((View) p.thisObject, rsh, cb); } catch (Throwable t) { XposedBridge.log(TAG + "start: " + t); }
            }
        });
        XposedBridge.log(TAG + "installed");
    }

    private static Object helper;

    private static void startSampling(View v, Class<?> rsh, Class<?> cb) throws Throwable {
        if (helper != null) return;
        Object callback = Proxy.newProxyInstance(rsh.getClassLoader(), new Class<?>[]{cb}, (proxy, m, args) -> {
            switch (m.getName()) {
                case "getSampledRegion": {
                    View sv = (View) args[0];
                    int[] loc = new int[2];
                    sv.getLocationOnScreen(loc);
                    return new Rect(loc[0], loc[1], loc[0] + sv.getWidth(), loc[1] + sv.getHeight());
                }
                case "isSamplingEnabled": return true;
                case "onRegionDarknessChanged": {
                    boolean dark = (Boolean) args[0];
                    if (regionDark == null || regionDark != dark) {
                        if (regionDark == null) XposedBridge.log(TAG + "first sample: " + (dark ? "dark" : "light"));
                        regionDark = dark;
                        v.post(SbAutoTint::reapply);
                    }
                    return null;
                }
                case "hashCode": return System.identityHashCode(proxy);
                case "equals": return proxy == args[0];
                case "toString": return "SbAutoTintCallback";
            }
            return null;
        });
        Executor main = v::post;
        Executor bg = Executors.newSingleThreadExecutor();
        Object h = null;
        for (Constructor<?> c : rsh.getConstructors()) {
            Class<?>[] t = c.getParameterTypes();
            if (t.length == 4 && t[0] == View.class) { h = c.newInstance(v, callback, main, bg); break; }
            if (t.length == 3 && t[0] == View.class) h = c.newInstance(v, callback, main);
        }
        if (h == null) { XposedBridge.log(TAG + "no RegionSamplingHelper constructor"); return; }
        helper = h;
        final Object hh = h;
        v.post(() -> {
            try {
                int[] loc = new int[2];
                v.getLocationOnScreen(loc);
                // the helper only samples once told its window is visible (mWindowVisible starts false)
                try { XposedHelpers.callMethod(hh, "setWindowVisible", true); }
                catch (Throwable t) { try { XposedHelpers.findField(hh.getClass(), "mWindowVisible").setBoolean(hh, true); } catch (Throwable ignored) { } }
                XposedHelpers.callMethod(hh, "start", new Rect(loc[0], loc[1], loc[0] + v.getWidth(), loc[1] + v.getHeight()));
                XposedBridge.log(TAG + "sampling the status bar area");
            } catch (Throwable t) {
                XposedBridge.log(TAG + "start: " + t);
            }
        });
    }

    /** push the sampled result now (the hook above decides the value) */
    private static void reapply() {
        Object c = controller;
        if (c == null) return;
        try { XposedHelpers.callMethod(c, "setIconsDark", !Boolean.TRUE.equals(regionDark), true); } catch (Throwable t) { XposedBridge.log(TAG + "apply: " + t); }
    }
}
