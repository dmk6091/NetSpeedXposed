package com.netspeed.xposed;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

/** Once a day (when the system allows): saves the settings and the distance history to Downloads, one file per weekday so only the last 7 days are kept. */
public class BackupJob extends JobService {
    private static final int JOB_ID = 4720;

    static void ensure(Context c, boolean on) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js == null) return;
            boolean have = false;
            for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == JOB_ID) have = true;
            if (!on) { if (have) js.cancel(JOB_ID); return; }
            if (have) return;
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, BackupJob.class))
                    .setRequiresBatteryNotLow(true).setPeriodic(24 * 3600_000L).setPersisted(true).build());
        } catch (Throwable ignored) { }
    }

    @Override
    public boolean onStartJob(JobParameters p) {
        final Context c = getApplicationContext();
        new Thread(() -> {
            try {
                String day = new java.text.SimpleDateFormat("EEE", java.util.Locale.US).format(new java.util.Date());
                String r = SettingsActivity.backupNow(c, SettingsProvider.prefs(c), "FieldAtlas-backup-" + day + ".json");
                c.getSharedPreferences("wp", 0).edit().putString("backupAt", System.currentTimeMillis() + "|" + r).apply();
            } catch (Throwable ignored) { }
            finally { jobFinished(p, false); }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { return true; }
}
