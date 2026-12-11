package com.dmk.ostweaks;

import android.content.Context;
import android.os.IBinder;
import android.os.Parcel;

import java.lang.reflect.Proxy;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Display & brightness: "Show HDR/SDR ratio" switch right under Video Color Boost. Same switch as
 * Developer options (ShowHdrSdrRatioPreferenceController): SurfaceFlinger transaction 1043 with
 * 1 = on, 0 = off, 2 = read state. SurfaceFlinger forgets it on reboot.
 */
final class HdrRatioRow {
    private static final String KEY = "ost_hdr_sdr_ratio";
    private static final int CODE = 1043;

    static void install(ClassLoader cl) {
        Class<?> frag = XposedHelpers.findClassIfExists("com.oplus.settings.feature.display.DisplaySettingsFragment", cl);
        if (frag == null) { XposedBridge.log(Hook.TAG + "HDR/SDR ratio: no DisplaySettingsFragment"); return; }
        int n = XposedBridge.hookAllMethods(frag, "onResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                try { add(p.thisObject, cl); } catch (Throwable t) { XposedBridge.log(Hook.TAG + "HDR/SDR ratio: " + t); }
            }
        }).size();
        XposedBridge.log(Hook.TAG + "Settings: HDR/SDR ratio switch on Display & brightness (" + n + ")");
    }

    private static IBinder flinger() throws Exception {
        return (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "SurfaceFlinger");
    }

    static Boolean read() {
        try {
            IBinder f = flinger();
            if (f == null) return null;
            Parcel d = Parcel.obtain(), r = Parcel.obtain();
            try {
                d.writeInterfaceToken("android.ui.ISurfaceComposer");
                d.writeInt(2);
                f.transact(CODE, d, r, 0);
                return r.readBoolean();
            } finally { d.recycle(); r.recycle(); }
        } catch (Throwable t) {
            XposedBridge.log(Hook.TAG + "HDR/SDR ratio read: " + t);
            return null;
        }
    }

    static void write(boolean on) {
        try {
            IBinder f = flinger();
            if (f == null) return;
            Parcel d = Parcel.obtain();
            try {
                d.writeInterfaceToken("android.ui.ISurfaceComposer");
                d.writeInt(on ? 1 : 0);
                f.transact(CODE, d, null, 0);
            } finally { d.recycle(); }
        } catch (Throwable t) {
            XposedBridge.log(Hook.TAG + "HDR/SDR ratio write: " + t);
        }
    }

    private static final StringBuilder keys = new StringBuilder();

    /** the Video Color Boost row: by key (video / sdr / boost) or by its title */
    private static Object findAnchor(Object group, int depth) {
        int count;
        try { count = (Integer) XposedHelpers.callMethod(group, "getPreferenceCount"); } catch (Throwable t) { return null; }
        for (int i = 0; i < count; i++) {
            Object pr = XposedHelpers.callMethod(group, "getPreference", i);
            String k = String.valueOf(XposedHelpers.callMethod(pr, "getKey"));
            Object ti = XposedHelpers.callMethod(pr, "getTitle");
            String t = ti == null ? "" : ti.toString();
            if (keys.length() < 1500) keys.append(k).append(' ');
            String kl = k.toLowerCase(), tl = t.toLowerCase();
            if ((kl.contains("video") && (kl.contains("boost") || kl.contains("color") || kl.contains("colour"))) || kl.contains("sdr2hdr")
                    || kl.contains("sdr_to_hdr") || tl.contains("video color boost") || tl.contains("video colour boost")) return pr;
            if (depth < 3) {
                Object in = findAnchor(pr, depth + 1);
                if (in != null) return in;
            }
        }
        return null;
    }

    private static void add(Object frag, ClassLoader cl) throws Throwable {
        Context ctx = (Context) XposedHelpers.callMethod(frag, "getContext");
        if (ctx == null) return;
        // only when the screen can report the ratio (same check as Developer options)
        android.hardware.display.DisplayManager dm = ctx.getSystemService(android.hardware.display.DisplayManager.class);
        android.view.Display disp = dm == null ? null : dm.getDisplay(0);
        if (disp == null || !(Boolean) XposedHelpers.callMethod(disp, "isHdrSdrRatioAvailable")) return;
        Object row = XposedHelpers.callMethod(frag, "findPreference", (CharSequence) KEY);
        if (row == null) {
            Object screen = XposedHelpers.callMethod(frag, "getPreferenceScreen");
            Object anchor = screen == null ? null : findAnchor(screen, 0);
            if (anchor == null) { XposedBridge.log(Hook.TAG + "HDR/SDR ratio: Video Color Boost row not found, keys " + keys); return; }
            Object group = XposedHelpers.callMethod(anchor, "getParent");
            if (group == null) return;
            Class<?> sw = XposedHelpers.findClassIfExists("com.coui.appcompat.preference.COUISwitchPreference", cl);
            if (sw == null) sw = XposedHelpers.findClass("androidx.preference.SwitchPreferenceCompat", cl);
            row = sw.getConstructor(Context.class).newInstance(ctx);
            XposedHelpers.callMethod(row, "setKey", KEY);
            XposedHelpers.callMethod(row, "setTitle", (CharSequence) "Show HDR/SDR ratio");
            XposedHelpers.callMethod(row, "setSummary", (CharSequence)
                    "Shows how much brighter HDR content is than normal, in the corner of the screen. Turns off after a restart.");
            XposedHelpers.callMethod(row, "setPersistent", false);
            int o = (Integer) XposedHelpers.callMethod(anchor, "getOrder");
            int count = (Integer) XposedHelpers.callMethod(group, "getPreferenceCount");
            for (int i = 0; i < count; i++) {
                Object pr = XposedHelpers.callMethod(group, "getPreference", i);
                int po = (Integer) XposedHelpers.callMethod(pr, "getOrder");
                if (po > o) XposedHelpers.callMethod(pr, "setOrder", po + 1);
            }
            XposedHelpers.callMethod(row, "setOrder", o + 1);
            Class<?> lis = XposedHelpers.findClass("androidx.preference.Preference$OnPreferenceChangeListener", cl);
            Object listener = Proxy.newProxyInstance(cl, new Class<?>[]{lis}, (proxy, m, args) -> {
                if ("onPreferenceChange".equals(m.getName())) {
                    write(Boolean.TRUE.equals(args[1]));
                    return true;
                }
                if ("hashCode".equals(m.getName())) return System.identityHashCode(proxy);
                if ("equals".equals(m.getName())) return proxy == args[0];
                if ("toString".equals(m.getName())) return "HdrRatioListener";
                return null;
            });
            XposedHelpers.callMethod(row, "setOnPreferenceChangeListener", listener);
            XposedHelpers.callMethod(group, "addPreference", row);
        }
        Boolean on = read();
        if (on != null) XposedHelpers.callMethod(row, "setChecked", (boolean) on);
    }
}
