package com.dmk.ostweaks;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * Quick settings tile "Data SIM": a SIM card icon with 1 or 2 showing which SIM carries mobile data.
 * Tap switches data to the other SIM (root, via DataSimTool) and shows a toast with the SIM and carrier.
 */
public class DataSimTile extends TileService {
    private static final String TAG = "OSTweaksDataSim";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean busy;

    @Override
    public void onStartListening() {
        draw(currentSlot());
    }

    @Override
    public void onClick() {
        if (busy) return;
        int cur = currentSlot();
        int other = cur == 1 ? 0 : 1;
        int sub = subFor(other);
        if (sub < 0) { toast("Only one SIM is active"); return; }
        busy = true;
        new Thread(() -> {
            // ColorOS keeps its own "primary data slot" (shown in Settings and the Mobile data window);
            // update it too when the ROM has it, so everything shows the same SIM.
            String out = su("CLASSPATH=" + getPackageCodePath() + " app_process / " + DataSimTool.class.getName() + " " + sub
                    + "; K=oplus_customize_multi_sim_network_primary_slot; [ \"$(settings get global $K)\" != null ] && settings put global $K " + other);
            Log.i(TAG, "data -> slot " + other + " sub " + sub + ": " + out);
            int now = cur;
            for (int i = 0; i < 20; i++) {          // wait up to 4 s for the switch to show
                now = currentSlot();
                if (now == other) break;
                try { Thread.sleep(200); } catch (InterruptedException ignored) {}
            }
            final int slot = now;
            busy = false;
            ui.post(() -> {
                draw(slot);
                if (slot == other) toast("Mobile data now on SIM " + (slot + 1) + " · " + name(subFor(slot)));
                else toast(out == null ? "Root not available" : "Couldn't switch data SIM");
            });
        }).start();
    }

    /** 0 or 1 for the SIM slot carrying data, -1 if unknown */
    private int currentSlot() {
        try {
            int sub = SubscriptionManager.getDefaultDataSubscriptionId();
            return SubscriptionManager.getSlotIndex(sub);
        } catch (Throwable t) {
            return -1;
        }
    }

    private int subFor(int slot) {
        try {
            SubscriptionManager sm = getSystemService(SubscriptionManager.class);
            int[] ids = sm.getSubscriptionIds(slot);
            if (ids != null && ids.length > 0 && ids[0] >= 0) return ids[0];
        } catch (Throwable ignored) {}
        return -1;
    }

    private String name(int sub) {
        try {
            TelephonyManager tm = getSystemService(TelephonyManager.class).createForSubscriptionId(sub);
            String n = tm.getSimOperatorName();
            if (n == null || n.trim().isEmpty()) n = tm.getNetworkOperatorName();
            return n == null || n.trim().isEmpty() ? "SIM" : n.trim();
        } catch (Throwable t) {
            return "SIM";
        }
    }

    private void toast(String s) {
        ui.post(() -> Toast.makeText(getApplicationContext(), s, Toast.LENGTH_SHORT).show());
    }

    private void draw(int slot) {
        Tile t = getQsTile();
        if (t == null) return;
        t.setLabel("Data SIM");
        if (slot < 0) {
            t.setSubtitle("No data SIM");
            t.setState(Tile.STATE_INACTIVE);
            t.setIcon(simIcon("?"));
        } else {
            t.setSubtitle("SIM " + (slot + 1) + " · " + name(subFor(slot)));
            t.setState(Tile.STATE_ACTIVE);
            t.setIcon(simIcon(String.valueOf(slot + 1)));
        }
        t.updateTile();
    }

    /** SIM card outline (cut top-right corner) with the number inside; white, the tile tints it */
    private Icon simIcon(String n) {
        int size = Math.round(48 * getResources().getDisplayMetrics().density);
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        float u = size / 48f;
        float l = 10 * u, r = 38 * u, top = 5 * u, bot = 43 * u, cut = 9 * u, rad = 3 * u;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(3.2f * u);
        p.setStrokeJoin(Paint.Join.ROUND);
        Path path = new Path();
        path.moveTo(l + rad, top);
        path.lineTo(r - cut, top);
        path.lineTo(r, top + cut);
        path.lineTo(r, bot - rad);
        path.quadTo(r, bot, r - rad, bot);
        path.lineTo(l + rad, bot);
        path.quadTo(l, bot, l, bot - rad);
        path.lineTo(l, top + rad);
        path.quadTo(l, top, l + rad, top);
        path.close();
        c.drawPath(path, p);
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFFFFFFFF);
        tp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTextSize(21 * u);
        Rect rb = new Rect();
        tp.getTextBounds(n, 0, n.length(), rb);
        c.drawText(n, (l + r) / 2f, (top + bot) / 2f + 2 * u - rb.exactCenterY(), tp);
        return Icon.createWithBitmap(b);
    }

    private static String su(String cmd) {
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
            Log.w(TAG, "su failed: " + t);
            return null;
        }
    }
}
