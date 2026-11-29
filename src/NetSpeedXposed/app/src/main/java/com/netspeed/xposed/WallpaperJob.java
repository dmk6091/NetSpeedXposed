package com.netspeed.xposed;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Every 30 min (when the system allows): redraws the map wallpaper only if you have moved far enough. No GPS held on. */
public class WallpaperJob extends JobService {
    private static final int JOB_ID = 4713, SUN_ID = 4715;   // SUN_ID: a one-shot job timed for the next sunrise or sunset

    static void schedule(Context c, boolean on) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js == null) return;
            js.cancel(JOB_ID);
            if (!on) return;
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, WallpaperJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setRequiresBatteryNotLow(true)
                    .setPeriodic(30 * 60 * 1000L)
                    .setPersisted(true)
                    .build());
            scheduleSun(c);
        } catch (Throwable t) { android.util.Log.w("FieldAtlasWp", "schedule failed: " + t); }
    }

    /** Wakes the wallpaper at the next sunrise or sunset (found by stepping forward 5 minutes at a time), so day and night do not wait for the 30-minute job. */
    static void scheduleSun(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js == null) return;
            js.cancel(SUN_ID);
            double[] p = DayNight.loc(c);
            long now = System.currentTimeMillis();
            boolean day = DayNight.isDay(p[0], p[1]);
            long t = now;
            for (int i = 0; i < 24 * 12 + 12; i++) {
                t += 5 * 60_000L;
                boolean d2 = Astro.sun(t, p[0], p[1]).alt > -0.83;
                if (d2 != day) break;
            }
            long wait = Math.max(60_000L, t - now + 60_000L);
            try { setSunAlarm(c, now + wait); } catch (Throwable ignored) { }
            js.schedule(new JobInfo.Builder(SUN_ID, new ComponentName(c, WallpaperJob.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(wait).setOverrideDeadline(wait + 20 * 60_000L)
                    .setPersisted(true).build());
        } catch (Throwable ignored) { }
    }

    private static android.app.PendingIntent sunPi(Context c, int flags) {
        android.content.Intent in = new android.content.Intent(c, SunAlarm.class).setAction("com.netspeed.xposed.SUN");
        return android.app.PendingIntent.getBroadcast(c, 4716, in, flags | android.app.PendingIntent.FLAG_IMMUTABLE);
    }

    /** An alarm at the next sunrise or sunset: it wakes the phone out of Doze, which a job cannot do. */
    private static void setSunAlarm(Context c, long at) {
        android.app.AlarmManager am = c.getSystemService(android.app.AlarmManager.class);
        if (am == null) return;
        android.app.PendingIntent pi = sunPi(c, android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        if (android.os.Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi);
        else am.setExactAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, at, pi);
    }

    static boolean sunAlarmSet(Context c) {
        try { return sunPi(c, android.app.PendingIntent.FLAG_NO_CREATE) != null; } catch (Throwable t) { return false; }
    }

    /** Safe to call often: when the wallpaper is automatic, makes sure the 30-minute job and the sunrise / sunset alarm exist (they were only created when the switch was turned on, and are lost after a restart or force-stop). */
    static void ensure(Context c) {
        try {
            android.content.SharedPreferences wp = WallpaperMaker.sp(c);
            boolean auto = wp.getBoolean("auto", false), dn = wp.getBoolean("daynight", false);
            if (!auto && !dn) return;
            if (auto && !scheduled(c)) schedule(c, true);
            else if (dn && !DayNight.scheduled(c)) DayNight.schedule(c, true);
            if (!sunAlarmSet(c)) scheduleSun(c);
        } catch (Throwable ignored) { }
    }

    /** Fires at sunrise / sunset, and after a restart or app update. */
    public static class SunAlarm extends android.content.BroadcastReceiver {
        @Override
        public void onReceive(Context c0, android.content.Intent i) {
            final Context c = c0.getApplicationContext();
            final String act = i.getAction();
            final android.content.BroadcastReceiver.PendingResult pr = goAsync();
            new Thread(() -> {
                android.os.PowerManager.WakeLock wl = null;
                try {
                    android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
                    if (pm != null) { wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "FieldAtlas:sun"); wl.acquire(90_000L); }
                    android.content.SharedPreferences wp = WallpaperMaker.sp(c);
                    boolean auto = wp.getBoolean("auto", false), dn = wp.getBoolean("daynight", false);
                    if (!auto && !dn) return;
                    boolean sun = "com.netspeed.xposed.SUN".equals(act);
                    if (auto) {
                        if (sun) WallpaperMaker.run(c, false);
                        schedule(c, true);   // boot / update: everything again; sun alarm: the next one
                    } else {
                        if (sun) DayNight.apply(c, false);
                        DayNight.schedule(c, true);
                        scheduleSun(c);
                    }
                } catch (Throwable ignored) {
                } finally {
                    try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable ignored) { }
                    pr.finish();
                }
            }).start();
        }
    }

    static boolean scheduled(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js != null) for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == JOB_ID) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    @Override
    public boolean onStartJob(JobParameters p) {
        final Context c = getApplicationContext();
        new Thread(() -> {
            try {
                if (WallpaperMaker.sp(c).getBoolean("auto", false)) WallpaperMaker.run(c, false);
                else if (WallpaperMaker.sp(c).getBoolean("daynight", false)) DayNight.apply(c, false);
            }
            catch (Throwable ignored) { }
            finally {
                try { if (p.getJobId() == SUN_ID && (WallpaperMaker.sp(c).getBoolean("auto", false) || WallpaperMaker.sp(c).getBoolean("daynight", false))) scheduleSun(c); } catch (Throwable ignored) { }
                jobFinished(p, false);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { return true; }
}
