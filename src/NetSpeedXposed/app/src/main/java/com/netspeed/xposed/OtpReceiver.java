package com.netspeed.xposed;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.PersistableBundle;
import android.provider.Telephony;
import android.telephony.SmsMessage;

/**
 * "Copy OTP" notification. Reads a new SMS as it arrives, shows the code, and forgets it.
 * The message and the code are never saved, logged, backed up or sent anywhere.
 */
public class OtpReceiver extends BroadcastReceiver {
    private static final String CHANNEL = "otp_code", CHANNEL_LOCK = "otp_locked";
    private static final int ID_CODE = 5301, ID_LOCK = 5302;
    static final long[] CLEAR_MS = {30_000L, 60_000L, 120_000L, 0L};
    static final String[] CLEAR_NAMES = {"30 seconds", "1 minute", "2 minutes", "Never"};
    static final long[] REMOVE_MS = {120_000L, 300_000L, 600_000L};
    static final String[] REMOVE_NAMES = {"2 minutes", "5 minutes", "10 minutes"};

    @Override
    public void onReceive(Context c, Intent in) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(in.getAction())) return;
        SharedPreferences sp = SettingsProvider.prefs(c);
        if (!sp.getBoolean(Cfg.OTP_COPY, Cfg.D_OTP_COPY)) return;
        try {
            SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(in);
            if (parts == null || parts.length == 0 || parts[0] == null) return;
            StringBuilder b = new StringBuilder();                 // long messages arrive in parts
            for (SmsMessage p : parts) if (p != null && p.getMessageBody() != null) b.append(p.getMessageBody());
            if (b.length() > 2000) b.setLength(2000);
            String code = OtpParser.find(b.toString());
            if (code != null) show(c, sp, code, OtpParser.amount(b.toString()), parts[0].getDisplayOriginatingAddress());
        } catch (Throwable ignored) { }                            // nothing about the message is logged
    }

    private static String spaced(String code) {
        return code.length() == 6 || code.length() == 8
                ? code.substring(0, code.length() / 2) + " " + code.substring(code.length() / 2) : code;
    }

    private void show(Context c, SharedPreferences sp, String code, String amount, String from) {
        final NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "OTP codes", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("The code from a new SMS, with a Copy button");
        ch.setSound(null, null);                                   // the SMS app already makes the sound
        nm.createNotificationChannel(ch);
        long keep = REMOVE_MS[Math.max(0, Math.min(REMOVE_MS.length - 1, sp.getInt(Cfg.OTP_REMOVE, Cfg.D_OTP_REMOVE)))];
        boolean hide = sp.getBoolean(Cfg.OTP_HIDE, Cfg.D_OTP_HIDE);

        PendingIntent copy = PendingIntent.getBroadcast(c, 5301, new Intent(c, Act.class).setAction(Act.COPY).putExtra("code", code),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent no = PendingIntent.getBroadcast(c, 5302, new Intent(c, Act.class).setAction(Act.DISMISS),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String warn = "Only enter it if you started this";
        String who = from == null || from.isEmpty() ? warn : "From " + from + " \u00b7 " + warn;
        String text = amount == null ? who : "Payment of \u20b9" + amount + "\n" + who;
        Notification.Builder n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle(spaced(code))
                .setContentText(amount == null ? who : "Payment of \u20b9" + amount)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .addAction(new Notification.Action.Builder(null, "Copy", copy).setAuthenticationRequired(true).build())
                .addAction(new Notification.Action.Builder(null, "Dismiss", no).build())
                .setTimeoutAfter(keep)
                .setLocalOnly(true)                                // stays off the watch
                // SECRET keeps it off a locked screen even when Android shows other notifications there in full
                .setVisibility(hide ? Notification.VISIBILITY_SECRET : Notification.VISIBILITY_PUBLIC)
                .setAutoCancel(true);
        nm.notify(ID_CODE, n.build());

        KeyguardManager kg = c.getSystemService(KeyguardManager.class);
        if (hide && kg != null && kg.isKeyguardLocked()) stub(c, nm, keep);
        else nm.cancel(ID_LOCK);
    }

    /** Lock screen: says a code came, without the code. Goes away on unlock. */
    private static void stub(Context c, final NotificationManager nm, long keep) {
        NotificationChannel ch = new NotificationChannel(CHANNEL_LOCK, "OTP on the lock screen", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("Says that a code came, without showing it");
        ch.setSound(null, null);
        nm.createNotificationChannel(ch);
        nm.notify(ID_LOCK, new Notification.Builder(c, CHANNEL_LOCK)
                .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
                .setContentTitle("Code received")
                .setContentText("Unlock to see it")
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setTimeoutAfter(keep).setLocalOnly(true).build());
        final Context app = c.getApplicationContext();
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                nm.cancel(ID_LOCK);
                try { app.unregisterReceiver(this); } catch (Throwable ignored) { }
            }
        }, new IntentFilter(Intent.ACTION_USER_PRESENT));
    }

    /** The notification's buttons, and the later clean-up of the clipboard. */
    public static class Act extends BroadcastReceiver {
        static final String COPY = "otp.copy", DISMISS = "otp.dismiss", CLEAR = "otp.clear";

        @Override
        public void onReceive(Context c, Intent in) {
            String a = in.getAction();
            ClipboardManager cb = c.getSystemService(ClipboardManager.class);
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            if (CLEAR.equals(a)) {
                try { if (cb != null) cb.clearPrimaryClip(); } catch (Throwable ignored) { }
                return;
            }
            if (nm != null) { nm.cancel(ID_CODE); nm.cancel(ID_LOCK); }
            String code = in.getStringExtra("code");
            if (!COPY.equals(a) || code == null || cb == null) return;
            ClipData d = ClipData.newPlainText("code", code);
            PersistableBundle x = new PersistableBundle();
            x.putBoolean("android.content.extra.IS_SENSITIVE", true);  // the copy preview shows dots
            ClipDescription cd = d.getDescription();
            cd.setExtras(x);
            cb.setPrimaryClip(d);
            clearLater(c);
        }

        private static void clearLater(Context c) {
            long ms = CLEAR_MS[Math.max(0, Math.min(CLEAR_MS.length - 1,
                    SettingsProvider.prefs(c).getInt(Cfg.OTP_CLEAR, Cfg.D_OTP_CLEAR)))];
            AlarmManager am = c.getSystemService(AlarmManager.class);
            if (am == null) return;
            PendingIntent pi = PendingIntent.getBroadcast(c, 5303, new Intent(c, Act.class).setAction(CLEAR),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            am.cancel(pi);
            if (ms <= 0) return;
            long at = android.os.SystemClock.elapsedRealtime() + ms;
            try {
                if (android.os.Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
                else am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            } catch (SecurityException e) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            }
        }
    }
}
