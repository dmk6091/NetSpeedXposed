package com.dmk.ostweaks;

import java.lang.reflect.Method;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Network type icons: EDGE ("E") shows as 2G, HSDPA / HSUPA / HSPA ("H") and HSPA+ ("H+") show as 3G.
 * OxygenOS builds the type -> icon map in MobileIconSets.mapNetworkIconSets (and a carrier-specific
 * variant); the map is edited after it is built, using the ROM's own TWO_G and THREE_G icon groups.
 * Network types: 2 EDGE, 8 HSDPA, 9 HSUPA, 10 HSPA, 15 HSPA+.
 */
final class NetTypeIcons {
    private static final String TAG = Hook.TAG + "net icons: ";

    static void install(ClassLoader cl) {
        Class<?> sets = XposedHelpers.findClassIfExists("com.oplus.systemui.statusbar.policy.MobileIconSets", cl);
        Class<?> icons = XposedHelpers.findClassIfExists("com.oplus.systemui.statusbar.policy.TelephonyIcons", cl);
        if (sets == null || icons == null) { XposedBridge.log(TAG + "icon classes not found"); return; }
        XC_MethodHook edit = new XC_MethodHook() {
            @SuppressWarnings("unchecked")
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (!(p.getResult() instanceof Map)) return;
                try {
                    Map<String, Object> m = (Map<String, Object>) p.getResult();
                    Object twoG = XposedHelpers.findField(icons, "TWO_G").get(null);
                    Object threeG = XposedHelpers.findField(icons, "THREE_G").get(null);
                    put(m, sets, 2, twoG);
                    for (int t : new int[]{8, 9, 10, 15}) put(m, sets, t, threeG);
                } catch (Throwable t) {
                    XposedBridge.log(TAG + t);
                }
            }
        };
        int n = XposedBridge.hookAllMethods(sets, "mapNetworkIconSets", edit).size();
        Class<?> cust = XposedHelpers.findClassIfExists("com.oplus.systemui.statusbar.phone.signal.network.OplusCustMobileTypeSets", cl);
        if (cust != null) n += XposedBridge.hookAllMethods(cust, "getCustomizeNetworkIconSets", edit).size();
        XposedBridge.log(TAG + "E as 2G, H/H+ as 3G (" + n + ")");
    }

    private static void put(Map<String, Object> m, Class<?> sets, int type, Object group) throws Throwable {
        String key = key(sets, type);
        if (m.containsKey(key) || type == 2) m.put(key, group);
    }

    private static String key(Class<?> sets, int type) {
        try {
            Object comp = XposedHelpers.findField(sets, "Companion").get(null);
            Method k = comp.getClass().getMethod("toIconKey", int.class);
            return (String) k.invoke(comp, type);
        } catch (Throwable t) {
            return Integer.toString(type);
        }
    }
}
