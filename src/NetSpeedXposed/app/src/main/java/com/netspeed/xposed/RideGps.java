package com.netspeed.xposed;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;

/**
 * Learn while riding: when the phone is on the move (position changed 250 m+ within ~3 min, or speed
 * over 7 km/h), ask for one GPS fix a minute so tower learning gets accurate readings even when no
 * navigation app is running. Standing still = no GPS requests. Switch: Cfg.RIDE_GPS.
 */
final class RideGps {
    private RideGps() {}

    private static final double[][] TRAIL = new double[12][];   // {lat, lon, elapsed ms}, every 20 s
    private static int trailN;
    private static long trailAt, askedAt;
    static volatile boolean moving;
    static volatile int fixes;

    // Distance travelled today. Two sources: (1) while riding, our own GPS updates every ~3 s (best accuracy, switched off when
    // standing still); (2) otherwise the phone's latest known location. Bad fixes, jitter and standing-still drift are ignored.
    // Every day's total is kept in Settings.Global "netspeed_odo_hist" ("yyyyMMdd=km;...", newest last, 400 days) so the app can show it.
    static volatile float dayKm = -1f;
    static final String HIST_KEY = "netspeed_odo_hist";
    private static double[] odoP;
    private static long odoT, odoFixNs, histAt;
    private static String odoDay;
    private static boolean histDirty;
    private static final java.util.TreeMap<String, Float> HIST = new java.util.TreeMap<>();
    private static boolean histLoaded;
    private static android.content.SharedPreferences odoSp;
    private static Context odoCtx;
    private static LocationManager gpsLm;
    private static android.location.LocationListener gpsL;
    private static long gpsStillSince;
    static volatile boolean gpsOn;

    // TR check: counters for one ride, so the app can compare the counted distance with your trip meter and show where kilometres were lost.
    // Started from the app (Settings.Global "netspeed_trchk_cmd" = "start:<ms>"), published as "netspeed_trchk" = "on|start|countM|gapM|gapN|jumpM|jumpN|accRej|gpsFx|passFx|lastFixMs".
    private static boolean chkOn;
    private static long chkStart, chkLastFix, chkPubAt;
    private static double chkCountM, chkGapM, chkJumpM;
    private static int chkGapN, chkJumpN, chkAccRej, chkGpsFx, chkPassFx;
    private static String chkCmdSeen = "", chkLoaded;

    private static String chkString() {
        return (chkOn ? "1" : "0") + "|" + chkStart + "|" + Math.round(chkCountM) + "|" + Math.round(chkGapM) + "|" + chkGapN + "|" + Math.round(chkJumpM) + "|" + chkJumpN
                + "|" + chkAccRej + "|" + chkGpsFx + "|" + chkPassFx + "|" + chkLastFix;
    }

    private static void chkLoad(String v) {
        try {
            String[] a = v.split("\\|");
            if (a.length < 11) return;
            chkOn = "1".equals(a[0]); chkStart = Long.parseLong(a[1]); chkCountM = Double.parseDouble(a[2]); chkGapM = Double.parseDouble(a[3]);
            chkGapN = Integer.parseInt(a[4]); chkJumpM = Double.parseDouble(a[5]); chkJumpN = Integer.parseInt(a[6]); chkAccRej = Integer.parseInt(a[7]);
            chkGpsFx = Integer.parseInt(a[8]); chkPassFx = Integer.parseInt(a[9]); chkLastFix = Long.parseLong(a[10]);
        } catch (Throwable ignored) { }
    }

    private static void chkTick(Context ctx, boolean force) {
        try {
            if (odoSp == null) return;
            if (chkLoaded == null) { chkLoaded = "x"; chkLoad(odoSp.getString("chk", "")); }
            String cmd = android.provider.Settings.Global.getString(ctx.getContentResolver(), "netspeed_trchk_cmd");
            if (cmd != null && !cmd.equals(chkCmdSeen)) {
                chkCmdSeen = cmd;
                if (cmd.startsWith("start:")) {
                    chkOn = true; chkStart = System.currentTimeMillis(); chkCountM = chkGapM = chkJumpM = 0; chkGapN = chkJumpN = chkAccRej = chkGpsFx = chkPassFx = 0; chkLastFix = 0;
                    force = true;
                } else if (cmd.equals("stop")) { chkOn = false; force = true; }
            }
            long now = SystemClock.elapsedRealtime();
            if (!force && (!chkOn || now - chkPubAt < 15_000)) return;
            chkPubAt = now;
            String v = chkString();
            odoSp.edit().putString("chk", v).apply();
            android.provider.Settings.Global.putString(ctx.getContentResolver(), "netspeed_trchk", v);
        } catch (Throwable ignored) { }
    }

    private static void loadHist(Context ctx) {
        if (histLoaded) return;
        histLoaded = true;
        try {
            String g = android.provider.Settings.Global.getString(ctx.getContentResolver(), HIST_KEY);
            if (g != null) for (String e : g.split(";")) {
                int q = e.indexOf('=');
                if (q > 0) try { HIST.put(e.substring(0, q), Float.parseFloat(e.substring(q + 1))); } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
    }

    private static void flushHist(boolean force) {
        try {
            if (odoCtx == null || (!histDirty && !force)) return;
            long now = SystemClock.elapsedRealtime();
            if (!force && now - histAt < 60_000) return;
            histAt = now;
            while (HIST.size() > 400) HIST.pollFirstEntry();
            StringBuilder b = new StringBuilder();
            for (java.util.Map.Entry<String, Float> e : HIST.entrySet()) {
                if (b.length() > 0) b.append(';');
                b.append(e.getKey()).append('=').append(String.format(java.util.Locale.US, "%.2f", e.getValue()));
            }
            android.provider.Settings.Global.putString(odoCtx.getContentResolver(), HIST_KEY, b.toString());
            histDirty = false;
        } catch (Throwable ignored) { }
    }

    /** Sets up the day (midnight rollover keeps yesterday in the history). */
    private static boolean odoDay(Context ctx) {
        odoCtx = ctx;
        loadHist(ctx);
        if (odoSp == null) odoSp = ctx.getSharedPreferences("odo", 0);
        String key = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date());
        if (odoDay == null) {
            odoDay = odoSp.getString("day", "");
            dayKm = odoDay.equals(key) ? odoSp.getFloat("km", 0f) : 0f;
            if (!odoDay.isEmpty() && !odoDay.equals(key)) { HIST.put(odoDay, odoSp.getFloat("km", 0f)); histDirty = true; }
        }
        if (!key.equals(odoDay)) {
            if (!odoDay.isEmpty()) HIST.put(odoDay, Math.max(0f, dayKm));
            odoDay = key; dayKm = 0f; odoP = null; histDirty = true;
            flushHist(true);
        }
        return true;
    }

    /** One position fix into the day's total. Returns nothing; safe to call from any thread. */
    private static synchronized void odoFix(Location l, boolean gps) {
        try {
            if (l == null || odoSp == null) return;
            if (l.hasAccuracy() && l.getAccuracy() > (gps ? 30f : 100f)) { if (chkOn) chkAccRej++; return; }
            long fixNs = l.getElapsedRealtimeNanos();
            if (odoP != null && fixNs <= odoFixNs) return;
            if (chkOn) { chkLastFix = System.currentTimeMillis(); if (gps) chkGpsFx++; else chkPassFx++; }   // the same fix again, or an older one
            if (odoP == null) { odoP = new double[]{l.getLatitude(), l.getLongitude()}; odoFixNs = fixNs; return; }
            float[] d = new float[1];
            Location.distanceBetween(odoP[0], odoP[1], l.getLatitude(), l.getLongitude(), d);
            double dt = (fixNs - odoFixNs) / 1e9;   // seconds between the two FIXES (can be minutes apart)
            if (gps && l.hasSpeed() && l.getSpeed() < 1.0f) return;   // standing still: GPS drift is not distance
            float jitter = gps ? Math.max(6f, (l.hasAccuracy() ? l.getAccuracy() : 0f) * 0.5f) : Math.max(40f, l.hasAccuracy() ? l.getAccuracy() : 0f);
            if (dt > 0 && dt <= 1200 && d[0] / dt <= 45.0) {   // up to 160 km/h: believable
                if (d[0] >= jitter) {
                    dayKm += d[0] / 1000f;
                    if (chkOn) chkCountM += d[0];
                    odoP = new double[]{l.getLatitude(), l.getLongitude()}; odoFixNs = fixNs;
                    odoSp.edit().putString("day", odoDay).putFloat("km", dayKm).apply();
                    HIST.put(odoDay, dayKm); histDirty = true;
                    flushHist(false);
                }
            } else {   // a jump or a long gap: restart here
                if (chkOn) { if (dt > 1200) { chkGapM += d[0]; chkGapN++; } else { chkJumpM += d[0]; chkJumpN++; } }
                odoP = new double[]{l.getLatitude(), l.getLongitude()}; odoFixNs = fixNs;
            }
        } catch (Throwable ignored) { }
    }

    private static long sharedAt;
    private static float sharedKm = -1f;

    /** Publishes today's distance as "km,yyyyMMdd,epochMs" (Settings.Global netspeed_daykm) so the Astro watch app shows the very same number. */
    private static void share(Context ctx) {
        try {
            if (dayKm < 0f || odoDay == null || odoDay.isEmpty()) return;
            long nowMs = System.currentTimeMillis();
            if (Math.abs(dayKm - sharedKm) < 0.02f && nowMs - sharedAt < 120_000L) return;
            sharedKm = dayKm; sharedAt = nowMs;
            android.provider.Settings.Global.putString(ctx.getContentResolver(), "netspeed_daykm",
                    String.format(java.util.Locale.US, "%.3f,%s,%d", dayKm, odoDay, nowMs));
        } catch (Throwable ignored) { }
    }

    private static void odo(Context ctx) {
        try {
            if (!Cfg.b(Cfg.SH_TRIP, Cfg.D_SH_TRIP)) return;
            odoDay(ctx);
            flushHist(false);
            chkTick(ctx, false);
            share(ctx);
            if (gpsOn) return;   // our own GPS updates are doing the counting
            long now = SystemClock.elapsedRealtime();
            if (now - odoT < 20_000 && odoT != 0) return;
            odoT = now;
            odoFix(TowerDb.myLocation(ctx), false);
            if (dayKm < 0f) dayKm = 0f;
        } catch (Throwable ignored) { }
    }

    /** Switches our own GPS updates on while riding (when the setting is on) and off again after ~2 minutes of standing still. */
    private static void gpsControl(Context ctx, boolean mv) {
        try {
            boolean want = Cfg.b(Cfg.RIDE_ACC, Cfg.D_RIDE_ACC) && Cfg.b(Cfg.SH_TRIP, Cfg.D_SH_TRIP);
            long now = SystemClock.elapsedRealtime();
            if (mv) gpsStillSince = 0; else if (gpsStillSince == 0) gpsStillSince = now;
            if (want && mv && !gpsOn) {
                LocationManager lm = ctx.getSystemService(LocationManager.class);
                if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) return;
                gpsL = loc -> odoFix(loc, true);
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 0f, ctx.getMainExecutor(), gpsL);
                gpsLm = lm; gpsOn = true;
            } else if (gpsOn && (!want || (gpsStillSince != 0 && now - gpsStillSince > 120_000))) {
                try { gpsLm.removeUpdates(gpsL); } catch (Throwable ignored) { }
                gpsOn = false; gpsL = null; odoT = 0;
            }
        } catch (Throwable t) {
            de.robv.android.xposed.XposedBridge.log("NetSpeedXposed: [ridegps] own GPS not allowed: " + t);
        }
    }

    // Riding time and own-GPS time today, published as "netspeed_day_ride" = "yyyyMMdd|movingSeconds|gpsSeconds".
    private static long tkLast, rideSaveAt, mvMs, gpsMs;
    private static boolean lastMv;
    private static String rideDay;

    private static void rideTime(Context ctx) {
        try {
            long nowM = SystemClock.elapsedRealtime();
            if (tkLast != 0 && nowM - tkLast < 60_000L) { if (lastMv) mvMs += nowM - tkLast; if (gpsOn) gpsMs += nowM - tkLast; }
            tkLast = nowM;
            if (odoSp == null) return;
            String key = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date());
            if (rideDay == null) {
                rideDay = odoSp.getString("rday", "");
                if (rideDay.equals(key)) { mvMs = odoSp.getLong("mvS", 0) * 1000L; gpsMs = odoSp.getLong("gpsS", 0) * 1000L; }
            }
            if (!key.equals(rideDay)) { rideDay = key; mvMs = 0; gpsMs = 0; rideSaveAt = 0; }
            if (nowM - rideSaveAt < 60_000L && rideSaveAt != 0) return;
            rideSaveAt = nowM;
            odoSp.edit().putString("rday", rideDay).putLong("mvS", mvMs / 1000).putLong("gpsS", gpsMs / 1000).apply();
            android.provider.Settings.Global.putString(ctx.getContentResolver(), "netspeed_day_ride", rideDay + "|" + (mvMs / 1000) + "|" + (gpsMs / 1000));
        } catch (Throwable ignored) { }
    }

    /** Worker thread, every few seconds. */
    static void tick(Context ctx) {
        odo(ctx);
        rideTime(ctx);
        boolean learnOn = Cfg.b(Cfg.RIDE_GPS, Cfg.D_RIDE_GPS) && Cfg.b(Cfg.LEARN, Cfg.D_LEARN);
        long now = SystemClock.elapsedRealtime();
        if (now - trailAt < 20_000) return;
        trailAt = now;
        Location l = TowerDb.myLocation(ctx);
        if (l == null) return;
        System.arraycopy(TRAIL, 0, TRAIL, 1, TRAIL.length - 1);
        TRAIL[0] = new double[]{l.getLatitude(), l.getLongitude(), now};
        trailN = Math.min(TRAIL.length, trailN + 1);
        boolean mv = l.hasSpeed() && l.getSpeed() > 2f;
        for (int i = 1; i < trailN && !mv; i++) {
            if (now - TRAIL[i][2] > 200_000) break;
            float[] d = new float[1];
            Location.distanceBetween(TRAIL[i][0], TRAIL[i][1], l.getLatitude(), l.getLongitude(), d);
            if (d[0] > 250) mv = true;
        }
        lastMv = mv;
        moving = learnOn && mv;
        gpsControl(ctx, mv);
        if (!learnOn) return;
        if (!mv || now - askedAt < 60_000) return;
        askedAt = now;
        try {
            LocationManager lm = ctx.getSystemService(LocationManager.class);
            if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) return;
            lm.getCurrentLocation(LocationManager.GPS_PROVIDER, null, ctx.getMainExecutor(), loc -> {
                if (loc != null) fixes++;
            });
        } catch (Throwable t) {
            de.robv.android.xposed.XposedBridge.log("NetSpeedXposed: [ridegps] GPS fix not allowed: " + t);
        }
    }
}
