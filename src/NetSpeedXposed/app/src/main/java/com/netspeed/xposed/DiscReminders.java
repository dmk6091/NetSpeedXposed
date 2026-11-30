package com.netspeed.xposed;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * Strict daily reminders. Each task has an alarm at its time; if the task is not ticked the reminder repeats
 * every few minutes (set in More) until you tick it or the repeats run out. Also ends focus blocks.
 */
public class DiscReminders extends BroadcastReceiver {
    static final String CH = "discipline_tasks";
    static final String A_ALARM = "com.netspeed.xposed.DISC_ALARM";
    static final String A_DONE = "com.netspeed.xposed.DISC_DONE";
    static final String A_TOGGLE = "com.netspeed.xposed.DISC_TOGGLE";
    static final String A_FOCUS = "com.netspeed.xposed.DISC_FOCUS";
    static final String A_VISIT = "com.netspeed.xposed.DISC_VISIT";
    static final String A_WAKE = "com.netspeed.xposed.DISC_WAKE";
    static final String A_BED = "com.netspeed.xposed.DISC_BED";

    /** Re-arms every alarm after a reboot or an update. */
    public static class Boot extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            try {
                scheduleAll(c);
                DiscWidgets.refreshAll(c);
            } catch (Throwable ignored) {
            }
            try {
                DiscDns.sync(c);
            } catch (Throwable ignored) {
            }
            try {
                final DiscStore s = new DiscStore(c);
                if (DiscBlock.on(s) && s.bool("blk_sites", true) && s.bool("blk_root", false)) {
                    final PendingResult pr = goAsync();
                    final Context ctx = c.getApplicationContext();
                    new Thread(() -> {
                        try {
                            DiscBlock.applyRoot(ctx, s);
                        } catch (Throwable ignored) {
                        } finally {
                            pr.finish();
                        }
                    }).start();
                }
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String act = i == null ? null : i.getAction();
        if (act == null) return;
        DiscStore st = new DiscStore(c);
        try {
            if (A_ALARM.equals(act)) {
                String id = i.getStringExtra("id");
                int rep = i.getIntExtra("rep", 0);
                JSONObject t = id == null ? null : st.taskById(id);
                if (t == null || !st.remindersOn() || !t.optBoolean("on", true)) return;
                if (st.isDoneToday(id) || !st.requiredOn(t, System.currentTimeMillis())) {
                    cancelNotification(c, id);
                    scheduleNext(c, t);
                    return;
                }
                post(c, st, t, rep);
                if (rep < st.maxReps()) setAlarm(c, id, System.currentTimeMillis() + st.strictMin() * 60000L, rep + 1);
                else scheduleNext(c, t);
            } else if (A_DONE.equals(act) || A_TOGGLE.equals(act)) {
                String id = i.getStringExtra("id");
                JSONObject t = id == null ? null : st.taskById(id);
                if (t == null) return;
                boolean now = A_TOGGLE.equals(act) ? !st.isDoneToday(id) : true;
                st.setDone(id, now);
                if (now) cancelNotification(c, id);
                scheduleNext(c, t);
                DiscWidgets.refreshAll(c);
            } else if (A_WAKE.equals(act)) {
                DiscWake.schedule(c);
                if (DiscWake.on(st)) c.startForegroundService(new Intent(c, DiscWakeService.class));
            } else if (A_BED.equals(act)) {
                DiscWake.schedule(c);
                if (DiscWake.on(st) && DiscWake.bedOn(st)) notifyBed(c);
            } else if (A_VISIT.equals(act)) {
                notifyVisit(c, st);
                scheduleVisit(c);
            } else if (A_FOCUS.equals(act)) {
                if (st.finishFocus()) notifyFocusDone(c);
                DiscWidgets.refreshAll(c);
            }
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------ scheduling

    static int req(String id) {
        return id.hashCode() & 0x3fffffff;
    }

    static void setAlarm(Context c, String id, long when, int rep) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent in = new Intent(c, DiscReminders.class).setAction(A_ALARM).putExtra("id", id).putExtra("rep", rep);
        PendingIntent pi = PendingIntent.getBroadcast(c, req(id), in,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        }
    }

    static void cancelAlarm(Context c, String id) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent in = new Intent(c, DiscReminders.class).setAction(A_ALARM);
        PendingIntent pi = PendingIntent.getBroadcast(c, req(id), in,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(pi);
    }

    /** Next time this task is due, from now: today if still ahead and not done, else the next matching day. */
    static void scheduleNext(Context c, JSONObject t) {
        String id = t.optString("id");
        DiscStore st = new DiscStore(c);
        if (!st.remindersOn() || !t.optBoolean("on", true)) {
            cancelAlarm(c, id);
            return;
        }
        long now = System.currentTimeMillis();
        for (int d = 0; d < 8; d++) {
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(now);
            cal.add(Calendar.DAY_OF_YEAR, d);
            cal.set(Calendar.HOUR_OF_DAY, t.optInt("h", 8));
            cal.set(Calendar.MINUTE, t.optInt("m", 0));
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            if (cal.getTimeInMillis() <= now + 1000) continue;
            int wd = cal.get(Calendar.DAY_OF_WEEK) - 1;
            if (((t.optInt("days", 127) >> wd) & 1) != 1) continue;
            setAlarm(c, id, cal.getTimeInMillis(), 0);
            return;
        }
    }

    /** Alarm for the Done visit date, and each year after it when the yearly return is on. */
    public static void scheduleVisit(Context c) {
        DiscStore st = new DiscStore(c);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 80, new Intent(c, DiscReminders.class).setAction(A_VISIT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long t = st.timeOf("done");
        long now = System.currentTimeMillis();
        if (t == 0) {
            am.cancel(pi);
            return;
        }
        if (t <= now) {
            if (!st.bool("visit_yearly", false)) {
                am.cancel(pi);
                return;
            }
            Calendar cal = Calendar.getInstance();
            cal.setTimeInMillis(t);
            while (cal.getTimeInMillis() <= now) cal.add(Calendar.YEAR, 1);
            t = cal.getTimeInMillis();
        }
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
        }
    }

    static void notifyBed(Context c) {
        channel(c);
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Bedtime")
                .setContentText("Put your phone across the room. Your alarm needs you out of bed.")
                .setAutoCancel(true).build();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(96, n);
    }

    static void notifyVisit(Context c, DiscStore st) {
        channel(c);
        Intent open = new Intent(c, DisciplineActivity.class).putExtra("tab", 2)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 81, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Today is your Done viewpoint day")
                .setContentText("Go to the spot. Open your letter and take the same photo.")
                .setContentIntent(pi).setAutoCancel(true).build();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(81, n);
    }

    public static void scheduleAll(Context c) {
        scheduleVisit(c);
        DiscWake.schedule(c);
        DiscStore st = new DiscStore(c);
        JSONArray a = st.tasks();
        for (int i = 0; i < a.length(); i++) {
            JSONObject t = a.optJSONObject(i);
            if (t != null) scheduleNext(c, t);
        }
    }

    public static void scheduleFocusEnd(Context c, long when) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent in = new Intent(c, DiscReminders.class).setAction(A_FOCUS);
        PendingIntent pi = PendingIntent.getBroadcast(c, 77, in, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, when, pi);
        }
    }

    public static void cancelFocusEnd(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(PendingIntent.getBroadcast(c, 77, new Intent(c, DiscReminders.class).setAction(A_FOCUS),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
    }

    // ------------------------------------------------------------ notifications

    private static void channel(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm.getNotificationChannel(CH) == null) {
            NotificationChannel ch = new NotificationChannel(CH, "Discipline reminders", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Daily tasks, urge help and focus blocks");
            nm.createNotificationChannel(ch);
        }
    }

    static void cancelNotification(Context c, String id) {
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(req(id));
    }

    static void post(Context c, DiscStore st, JSONObject t, int rep) {
        channel(c);
        String id = t.optString("id");
        String title = t.optString("title");
        String body = rep == 0
                ? "Time for: " + title + ". Do it now and tick it off."
                : "Reminder " + rep + ": " + title + " is still not done. You promised yourself. Do it now.";
        Intent open = new Intent(c, DisciplineActivity.class).putExtra("tab", 1).putExtra("act", t.optString("act"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, req(id), open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent done = new Intent(c, DiscReminders.class).setAction(A_DONE).putExtra("id", id);
        PendingIntent donePi = PendingIntent.getBroadcast(c, req(id) ^ 0x1234, done, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Action ok = new Notification.Action.Builder(
                Icon.createWithResource(c, android.R.drawable.checkbox_on_background), "Done", donePi).build();
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .addAction(ok)
                .build();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(req(id), n);
    }

    static void notifyFocusDone(Context c) {
        channel(c);
        Intent open = new Intent(c, DisciplineActivity.class).putExtra("tab", 1)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 78, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Focus block finished")
                .setContentText("Well done. Take a 5 minute break, then go again.")
                .setContentIntent(pi).setAutoCancel(true).build();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(78, n);
    }

    static void testNotification(Context c) {
        channel(c);
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Discipline reminders work")
                .setContentText("You will get a notification like this for each task.")
                .setAutoCancel(true).build();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).notify(79, n);
    }
}
