package com.netspeed.xposed;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

/** Rings and vibrates at the wake time until you have walked the set number of steps. */
public class DiscWakeService extends Service implements SensorEventListener {
    static final String CH = "disc_wake";
    static final int NID = 90;
    static volatile boolean running;
    static volatile int steps;
    static volatile int target = 30;
    static volatile long startedAt;
    static volatile boolean sensorOk;
    static volatile boolean louder;

    private final Handler h = new Handler(Looper.getMainLooper());
    private MediaPlayer mp;
    private Vibrator vib;
    private SensorManager sm;
    private boolean counter;
    private float base = -1;
    private float vol = 1f;
    private DiscStore st;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (louder && mp != null) {
                vol = Math.min(1f, vol + 0.25f);
                try {
                    mp.setVolume(vol, vol);
                } catch (Throwable ignored) {
                }
            }
            if (System.currentTimeMillis() - startedAt > 30 * 60000L) {
                finish(false);
                return;
            }
            h.postDelayed(this, 60000);
        }
    };

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        String act = i == null ? "start" : i.getAction();
        if ("stop".equals(act)) {
            finish(true);
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        st = new DiscStore(this);
        boolean test = i != null && i.getBooleanExtra("test", false);
        st.setBool("wake_test", test);
        st.setStr("wake_phase", "");
        channel();
        Intent open = new Intent(this, DiscWakeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 93, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Wake up")
                .setContentText("Walk " + DiscWake.steps(st) + " steps to stop the alarm.")
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true).build();
        try {
            startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } catch (Throwable t) {
            startForeground(NID, n);
        }
        running = true;
        steps = 0;
        base = -1;
        target = Math.max(5, DiscWake.steps(st));
        startedAt = System.currentTimeMillis();
        louder = DiscWake.loud(st) && !"vibrate".equals(DiscWake.mode(st));
        vol = louder ? 0.25f : 1f;

        String mode = DiscWake.mode(st);
        if (!"vibrate".equals(mode)) startSound();
        if (!"ring".equals(mode)) startVibration();
        startSteps();
        h.postDelayed(tick, 60000);
        try {
            startActivity(open);
        } catch (Throwable ignored) {
        }
        return START_NOT_STICKY;
    }

    private void channel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CH) == null) {
            NotificationChannel ch = new NotificationChannel(CH, "Wake-up alarm", NotificationManager.IMPORTANCE_HIGH);
            ch.setSound(null, null);
            ch.enableVibration(false);
            nm.createNotificationChannel(ch);
        }
    }

    private void startSound() {
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            Uri u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
            mp.setDataSource(this, u);
            mp.setLooping(true);
            mp.setVolume(vol, vol);
            mp.prepare();
            mp.start();
        } catch (Throwable t) {
            mp = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void startVibration() {
        try {
            vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            VibrationEffect e = VibrationEffect.createWaveform(new long[]{0, 800, 500}, 0);
            vib.vibrate(e, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
        } catch (Throwable ignored) {
        }
    }

    private void startSteps() {
        sensorOk = false;
        try {
            sm = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
            Sensor s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
            counter = s != null;
            if (s == null) s = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR);
            if (s != null) sensorOk = sm.registerListener(this, s, SensorManager.SENSOR_DELAY_UI);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        if (!running) return;
        if (counter) {
            if (base < 0) base = e.values[0];
            steps = Math.max(0, (int) (e.values[0] - base));
        } else {
            steps++;
        }
        if (steps >= target) finish(true);
    }

    @Override
    public void onAccuracyChanged(Sensor s, int a) {
    }

    private void silence() {
        h.removeCallbacks(tick);
        try {
            if (sm != null) sm.unregisterListener(this);
        } catch (Throwable ignored) {
        }
        try {
            if (mp != null) {
                mp.stop();
                mp.release();
            }
        } catch (Throwable ignored) {
        }
        mp = null;
        try {
            if (vib != null) vib.cancel();
        } catch (Throwable ignored) {
        }
    }

    /** ok = the steps were done (or stopped by hand), so the morning routine starts. */
    private void finish(boolean ok) {
        silence();
        running = false;
        if (st == null) st = new DiscStore(this);
        st.setStr("wake_phase", ok ? DiscStore.today() + ":routine" : "");
        stopForeground(true);
        Intent open = new Intent(this, DiscWakeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 94, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(ok ? "Good. Finish your morning routine" : "Alarm stopped")
                .setContentText(ok ? "Cold water, one minute of breathing, then the pledge." : "You did not finish the steps. Do it now.")
                .setContentIntent(pi).setAutoCancel(true).build();
        ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(95, n);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        silence();
        running = false;
        super.onDestroy();
    }
}
