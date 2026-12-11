package com.dmk.ostweaks;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;

import java.io.BufferedReader;
import java.io.InputStreamReader;

import de.robv.android.xposed.XposedBridge;

/**
 * Edge mistouch prevention for the Poco F7 touch chip, run from System UI.
 *
 * ColorOS's slider (Settings, "Haptic optimizations") only writes Settings.System
 * edge_mistouch_prevention (0 off, 1 weak, 2 default, 3 strong); on OPPO phones the OPPO touch
 * driver reads it, but this port has the Xiaomi touch chip. Here the level is turned into Xiaomi
 * edge-filter zones and sent to the Xiaomi touch HAL (vendor.xiaomi.hw.touchfeature,
 * setModeLongValue, mode 15), the same way HyperOS does it.
 *
 * Zone format: 8 ints per rect: type, position, startX, startY, endX, endY, 0, 0
 * (type 0 = corner, 1 = always ignored edge, 2 = grip-only edge; position 0 top, 1 bottom, 2 left,
 * 3 right), in panel pixels. Sent again on level change, rotation and screen on.
 */
final class EdgeMistouch {
    private EdgeMistouch() {}

    static final String TAG = "OSTweaks: ";
    static final String KEY = "edge_mistouch_prevention";
    static final String SVC = "vendor.xiaomi.hw.touchfeature.ITouchFeature/default";

    //                     edge, grip-only edge, corner width, corner height   (panel pixels)
    static final int[][] LEVELS = {
            {0, 0, 0, 0},       // off
            {18, 0, 80, 250},   // weak
            {35, 0, 110, 300},  // default
            {55, 130, 150, 400} // strong
    };

    static Handler h;
    static int lastLevel = -1, lastRot = -1;

    static void install() {
        Cfg.whenReady(new Runnable() { @Override public void run() { start(); } });
    }

    static void start() {
        final Context c = Cfg.ctx();
        if (c == null) { XposedBridge.log(TAG + "edge mistouch: no context"); return; }
        HandlerThread t = new HandlerThread("ost-edge");
        t.start();
        h = new Handler(t.getLooper());
        try {
            c.getContentResolver().registerContentObserver(Settings.System.getUriFor(KEY), false,
                    new ContentObserver(h) {
                        @Override public void onChange(boolean self) { apply(c, false); }
                    });
            DisplayManager dm = c.getSystemService(DisplayManager.class);
            dm.registerDisplayListener(new DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) {}
                @Override public void onDisplayRemoved(int id) {}
                @Override public void onDisplayChanged(int id) {
                    if (id == Display.DEFAULT_DISPLAY) apply(c, false);
                }
            }, h);
            c.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context x, Intent i) { apply(c, true); }
            }, new IntentFilter(Intent.ACTION_SCREEN_ON), null, h);
        } catch (Throwable e) {
            XposedBridge.log(TAG + "edge mistouch listeners: " + e);
        }
        // the touch HAL may still be starting right after boot: send now and again a bit later
        h.post(new Runnable() { @Override public void run() { apply(c, true); } });
        h.postDelayed(new Runnable() { @Override public void run() { apply(c, true); } }, 20000);
        XposedBridge.log(TAG + "edge mistouch: watching " + KEY);
    }

    static void apply(Context c, boolean force) {
        try {
            int level = Settings.System.getInt(c.getContentResolver(), KEY, 2);
            if (level < 0 || level > 3) level = 2;
            DisplayManager dm = c.getSystemService(DisplayManager.class);
            Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
            int rot = d == null ? 0 : d.getRotation();
            if (!force && level == lastLevel && rot == lastRot) return;
            DisplayMetrics m = new DisplayMetrics();
            d.getRealMetrics(m);
            // panel (portrait) size
            int pw = Math.min(m.widthPixels, m.heightPixels), ph = Math.max(m.widthPixels, m.heightPixels);
            int[] v = zones(level, rot, pw, ph);
            String out = binder(v);
            boolean ok = out == null;
            if (!ok) { // fall back to a root shell
                StringBuilder cmd = new StringBuilder("service call " + SVC + " 8 i32 0 i32 15 i32 " + v.length
                        + " i32 " + v.length);
                for (int x : v) cmd.append(" i32 ").append(x);
                String sh = su(cmd.toString());
                ok = sh != null && sh.contains("00000000 00000000");
                if (!ok) out = out + "; su: " + sh;
            }
            lastLevel = ok ? level : -1;
            lastRot = rot;
            XposedBridge.log(TAG + "edge mistouch: level " + level + ", rotation " + rot
                    + (ok ? " applied" : " failed: " + out));
        } catch (Throwable e) {
            XposedBridge.log(TAG + "edge mistouch: " + e);
        }
    }

    /** 12 rects: grip-only (type 2), edge (type 1), corner (type 0); positions top, bottom, left, right. */
    static int[] zones(int level, int rot, int pw, int ph) {
        int[] L = LEVELS[level];
        int e = L[0], g = L[1], cw = L[2], ch = L[3];
        boolean land = rot == 1 || rot == 3;
        int[][] r = new int[12][];
        for (int i = 0; i < 12; i++) r[i] = new int[]{i < 4 ? 2 : i < 8 ? 1 : 0, i % 4, 0, 0, 0, 0, 0, 0};
        if (!land) {
            // long sides (panel left / right) hold the grip
            set(r[2], 0, 0, g, ph);            set(r[3], pw - g, 0, pw, ph);
            set(r[6], 0, 0, e, ph);            set(r[7], pw - e, 0, pw, ph);
            if (rot == 0) { // corners at the bottom of the screen
                set(r[10], 0, ph - ch, cw, ph);   set(r[11], pw - cw, ph - ch, pw, ph);
            } else {         // upside down: bottom of the screen is the panel top
                set(r[10], 0, 0, cw, ch);         set(r[11], pw - cw, 0, pw, ch);
            }
        } else {
            // landscape: hands hold the short sides (panel top / bottom)
            set(r[0], 0, 0, pw, g);            set(r[1], 0, ph - g, pw, ph);
            set(r[4], 0, 0, pw, e);            set(r[5], 0, ph - e, pw, ph);
        }
        int[] v = new int[96];
        for (int i = 0; i < 12; i++) System.arraycopy(r[i], 0, v, i * 8, 8);
        return v;
    }

    static void set(int[] rect, int sx, int sy, int ex, int ey) {
        if (ex <= sx || ey <= sy) return; // zero-size: leave empty
        rect[2] = sx; rect[3] = sy; rect[4] = ex; rect[5] = ey;
    }

    /** setModeLongValue(touchId 0, mode 15, length, int[]) on the touch HAL; null = success, else the error. */
    static String binder(int[] v) {
        android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            android.os.IBinder b = (android.os.IBinder) sm.getMethod("checkService", String.class).invoke(null, SVC);
            if (b == null) return "no service";
            data.writeInterfaceToken("vendor.xiaomi.hw.touchfeature.ITouchFeature");
            data.writeInt(0);
            data.writeInt(15);
            data.writeInt(v.length);
            data.writeIntArray(v);
            if (!b.transact(8, data, reply, 0)) return "transact false";
            reply.readException();
            return null;
        } catch (Throwable t) {
            return String.valueOf(t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static String su(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String l;
                while ((l = r.readLine()) != null) sb.append(l).append('\n');
            }
            p.waitFor();
            return sb.toString().trim();
        } catch (Throwable t) {
            return null;
        }
    }
}
