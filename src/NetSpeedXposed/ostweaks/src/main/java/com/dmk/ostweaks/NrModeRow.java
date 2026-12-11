package com.dmk.ostweaks;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * ColorOS 17 SIM page: a "5G network mode" row right under the 5G switch that opens the
 * Automatic / NSA / NSA + SA page (NrModeActivity, normally only in Developer options).
 * That page sets the mode for the primary (data) SIM, so the row is shown on that SIM's page only,
 * and only while its 5G switch is on. The mode the page reports (NrModeActivity$a.s(slot, mode))
 * is kept in Settings.Global ostweaks_nr_mode for the row's summary.
 */
final class NrModeRow {
    private static final String TAG = Hook.TAG;
    static final String KEY = "ost_nr_mode";
    private static final String MODE = "ostweaks_nr_mode";
    private static final String PRIMARY = "oplus_customize_multi_sim_network_primary_slot";

    private static final java.util.Map<Object, Object> ROWS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final String[] AFTER = {"button_roaming", "key_national_roaming_only", "key_domestic_and_international",
            "key_volte_enable", "key_vonr_enable", "key_vo5g_enable", "key_vilte_enable", "key_vowifi",
            "key_preferred_networks", "export_preferred_network_mode_key", "key_apn_settings", "key_networks",
            "key_allow_2g_network", "key_4point5_enable", "key_satellite_messaging_setting", "category_satellite_settings"};

    static void install(ClassLoader cl) {
        Class<?> page = XposedHelpers.findClassIfExists("com.android.simsettings.activity.OplusSimInfoActivity$a", cl);
        if (page == null) return;
        XC_MethodHook refresh = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if ("onPreferenceChange".equals(p.method.getName())) {
                    Object pref = p.args[0];
                    String k = pref == null ? null : (String) XposedHelpers.callMethod(pref, "getKey");
                    if (!"key_5g_enable".equals(k)) return;
                    final Object frag = p.thisObject;
                    final boolean on = Boolean.TRUE.equals(p.args[1]);
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> update(frag, on));
                    return;
                }
                update(p.thisObject, null);
            }
        };
        int n = XposedBridge.hookAllMethods(page, "onResume", refresh).size();
        n += XposedBridge.hookAllMethods(page, "onPreferenceChange", refresh).size();
        n += XposedBridge.hookAllMethods(page, "onPreferenceTreeClick", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Object pref = p.args[0];
                    if (!KEY.equals(XposedHelpers.callMethod(pref, "getKey"))) return;
                    Context ctx = (Context) XposedHelpers.callMethod(p.thisObject, "getContext");
                    ctx.startActivity(new Intent().setClassName("com.android.phone",
                            "com.android.simsettings.activity.NrModeActivity"));
                    p.setResult(true);
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "5G mode row click: " + t);
                }
            }
        }).size();
        // remember the mode the 5G mode page reports, for the summary
        Class<?> nr = XposedHelpers.findClassIfExists("com.android.simsettings.activity.NrModeActivity$a", cl);
        if (nr != null) {
            n += XposedBridge.hookAllMethods(nr, "s", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.args.length != 2 || !(p.args[1] instanceof Integer)) return;
                    try {
                        Context ctx = (Context) XposedHelpers.callMethod(p.thisObject, "getContext");
                        int primary = Settings.Global.getInt(ctx.getContentResolver(), PRIMARY, 0);
                        if ((Integer) p.args[0] == primary) Settings.Global.putInt(ctx.getContentResolver(), MODE, (Integer) p.args[1]);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "5G mode store: " + t);
                    }
                }
            }).size();
        }
        XposedBridge.log(TAG + "Phone: 5G network mode row on the SIM page (" + n + ")");
    }

    private static String summary(Context ctx) {
        int m = Settings.Global.getInt(ctx.getContentResolver(), MODE, -1);
        switch (m) {
            case 2: return "Automatic (Default)";
            case 0: return "NSA Mode";
            case 3: return "NSA + SA Mode";
            default: return "Automatic, NSA or NSA + SA";
        }
    }

    /** add, refresh or remove the row; fiveGOn = new 5G switch state, or null to read it */
    static void update(Object frag, Boolean fiveGOn) {
        try {
            Context ctx = (Context) XposedHelpers.callMethod(frag, "getContext");
            if (ctx == null) return;
            Object c5g = XposedHelpers.getObjectField(frag, "C");
            Object cat = XposedHelpers.getObjectField(frag, "f");
            if (cat == null) return;
            int slot = (Integer) XposedHelpers.callMethod(XposedHelpers.getObjectField(frag, "A"), "r");
            int primary = Settings.Global.getInt(ctx.getContentResolver(), PRIMARY, 0);
            boolean shown5g = c5g != null && XposedHelpers.callMethod(c5g, "getParent") != null;
            boolean on = fiveGOn != null ? fiveGOn : (shown5g && (Boolean) XposedHelpers.callMethod(c5g, "isChecked"));
            boolean visible = shown5g && on && slot == primary;
            // the app's category uses obfuscated add / remove names: e(pref) adds, i(pref) removes
            Object row = ROWS.get(frag);
            boolean attached = row != null && XposedHelpers.callMethod(row, "getParent") != null;
            if (!visible) {
                if (attached) XposedHelpers.callMethod(cat, "i", row);
                return;
            }
            if (row == null) {
                Class<?> jump = XposedHelpers.findClass("com.coui.appcompat.preference.COUIJumpPreference", frag.getClass().getClassLoader());
                row = jump.getConstructor(Context.class).newInstance(ctx);
                XposedHelpers.callMethod(row, "setKey", KEY);
                XposedHelpers.callMethod(row, "setTitle", (CharSequence) "5G network mode");
                XposedHelpers.callMethod(row, "setPersistent", false);
                ROWS.put(frag, row);
            }
            if (!attached) {
                // place it right under the 5G switch: make room in the order after it
                int o5 = (Integer) XposedHelpers.callMethod(c5g, "getOrder");
                for (String k : AFTER) {
                    Object pr = XposedHelpers.callMethod(frag, "findPreference", (CharSequence) k);
                    if (pr == null || pr == row) continue;
                    int o = (Integer) XposedHelpers.callMethod(pr, "getOrder");
                    if (o > o5) XposedHelpers.callMethod(pr, "setOrder", o + 1);
                }
                XposedHelpers.callMethod(row, "setOrder", o5 + 1);
                XposedHelpers.callMethod(cat, "e", row);
            }
            XposedHelpers.callMethod(row, "setSummary", (CharSequence) summary(ctx));
        } catch (Throwable t) {
            XposedBridge.log(TAG + "5G mode row: " + t);
        }
    }
}
