package com.netspeed.xposed;

import android.content.Context;
import android.content.Intent;

/** Starts or stops the DNS filter to match the blocker settings. */
final class DiscDns {
    private DiscDns() {
    }

    static void sync(Context c) {
        DiscStore st = new DiscStore(c);
        Intent i = new Intent(c, DiscDnsService.class);
        try {
            if (DiscBlock.on(st) && st.bool("blk_dns", false)) c.startForegroundService(i);
            else c.stopService(i);
        } catch (Throwable ignored) {
        }
    }
}
