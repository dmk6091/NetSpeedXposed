package com.netspeed.xposed;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.Calendar;

/** Settings and alarm scheduling for the wake-up alarm and the bedtime reminder. */
final class DiscWake {
    private DiscWake() {
    }

    static boolean on(DiscStore st) {
        return st.bool("wake_on", false);
    }

    static int wakeMin(DiscStore st) {
        return (int) st.lng("wake_min", 5 * 60 + 30);
    }

    static int bedMin(DiscStore st) {
        return (int) st.lng("bed_min", 22 * 60 + 30);
    }

    static int steps(DiscStore st) {
        return (int) st.lng("wake_steps", 30);
    }

    /** "both", "ring" or "vibrate". */
    static String mode(DiscStore st) {
        return st.str("wake_mode", "both");
    }

    static boolean loud(DiscStore st) {
        return st.bool("wake_loud", true);
    }

    static boolean block(DiscStore st) {
        return st.bool("wake_block", true);
    }

    static boolean bedOn(DiscStore st) {
        return st.bool("wake_bed", true);
    }

    static boolean isUp(DiscStore st) {
        return DiscStore.today().equals(st.str("wake_up_day", ""));
    }

    /** True from the wake time for three hours, until you finish the morning routine. */
    static boolean blockWindow(DiscStore st) {
        if (!on(st) || !block(st) || isUp(st)) return false;
        Calendar c = Calendar.getInstance();
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        int w = wakeMin(st);
        return m >= w && m < w + 180;
    }

    static long nextAt(int minOfDay) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, minOfDay / 60);
        c.set(Calendar.MINUTE, minOfDay % 60);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= System.currentTimeMillis() + 1000) c.add(Calendar.DAY_OF_YEAR, 1);
        return c.getTimeInMillis();
    }

    static void schedule(Context c) {
        DiscStore st = new DiscStore(c);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent wake = PendingIntent.getBroadcast(c, 90, new Intent(c, DiscReminders.class).setAction(DiscReminders.A_WAKE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent bed = PendingIntent.getBroadcast(c, 91, new Intent(c, DiscReminders.class).setAction(DiscReminders.A_BED),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (on(st)) {
            PendingIntent show = PendingIntent.getActivity(c, 92, new Intent(c, DisciplineActivity.class).putExtra("tab", 4),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(nextAt(wakeMin(st)), show), wake);
        } else {
            am.cancel(wake);
        }
        if (on(st) && bedOn(st)) {
            long t = nextAt(bedMin(st));
            try {
                if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms())
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, bed);
                else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, bed);
            } catch (SecurityException e) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, bed);
            }
        } else {
            am.cancel(bed);
        }
    }
}
