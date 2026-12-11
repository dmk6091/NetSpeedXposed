package com.dmk.ostweaks;

import android.content.Context;
import android.provider.Settings;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Finding hidden options in OPlus apps (Battery, Notifications & status bar, Settings):
 * every OPlus / app feature the app asks about is logged once with its answer
 * ("OSTweaks: probe <pkg>: <feature> = false"), and features listed in Settings.System
 * ostweaks_settings_features (comma separated) are answered true. Nothing changes when that
 * setting is empty except the log lines.
 */
final class FeatureProbe {
    private static final Set<String> seen = Collections.synchronizedSet(new HashSet<>());

    static void install(ClassLoader cl, final String pkg) {
        final Set<String> on = new HashSet<>();
        try {
            Context c = Cfg.ctx();
            String v = c == null ? null : Settings.System.getString(c.getContentResolver(), "ostweaks_settings_features");
            if (v != null) for (String x : v.split(",")) if (!x.trim().isEmpty()) on.add(x.trim());
        } catch (Throwable t) {
            XposedBridge.log(Hook.TAG + "probe " + pkg + ": " + t);
        }
        XC_MethodHook h = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                String name = null;
                for (Object a : p.args) if (a instanceof String) { name = (String) a; break; }
                if (name == null || !(p.getResult() instanceof Boolean)) return;
                if (on.contains(name)) p.setResult(true);
                if (seen.add(name)) XposedBridge.log(Hook.TAG + "probe " + pkg + ": " + name + " = " + p.getResult());
            }
        };
        int n = 0;
        Class<?> m = XposedHelpers.findClassIfExists("com.oplus.content.OplusFeatureConfigManager", cl);
        if (m != null) n += XposedBridge.hookAllMethods(m, "hasFeature", h).size();
        Class<?> af = XposedHelpers.findClassIfExists("com.oplus.coreapp.appfeature.AppFeatureProviderUtils", cl);
        if (af != null) {
            for (String meth : new String[]{"isFeatureSupport", "getBoolean"}) n += XposedBridge.hookAllMethods(af, meth, h).size();
        }
        XposedBridge.log(Hook.TAG + "probe " + pkg + ": hooked (" + n + "), forced on " + on);
    }
}
