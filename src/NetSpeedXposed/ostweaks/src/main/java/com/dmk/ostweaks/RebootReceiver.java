package com.dmk.ostweaks;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

/**
 * Runs the root part of the power menu's advanced reboot sliders (see PowerMenuReboot).
 * Only System UI may ask: the sender has to share its identity and be com.android.systemui.
 */
public class RebootReceiver extends BroadcastReceiver {
    static final String TAG = "OSTweaks";

    @Override public void onReceive(Context c, Intent i) {
        if (!"com.dmk.ostweaks.REBOOT".equals(i.getAction())) return;
        if (Build.VERSION.SDK_INT < 34) return;
        int uid = getSentFromUid();
        String[] pk = c.getPackageManager().getPackagesForUid(uid);
        boolean sysui = false;
        if (pk != null) for (String p : pk) if ("com.android.systemui".equals(p)) sysui = true;
        if (!sysui) { Log.w(TAG, "reboot request from uid " + uid + " refused"); return; }
        final String cmd;
        switch (String.valueOf(i.getStringExtra("mode"))) {
            case "soft": cmd = "setprop ctl.restart zygote"; break;
            case "recovery": cmd = "svc power reboot recovery || reboot recovery"; break;
            case "bootloader": cmd = "svc power reboot bootloader || reboot bootloader"; break;
            default: return;
        }
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
                p.waitFor();
                Log.i(TAG, "reboot: " + cmd + " -> " + p.exitValue());
            } catch (Throwable t) {
                Log.w(TAG, "reboot failed: " + t);
            } finally {
                pr.finish();
            }
        }).start();
    }
}
