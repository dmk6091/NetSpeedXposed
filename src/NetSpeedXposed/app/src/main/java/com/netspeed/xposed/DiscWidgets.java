package com.netspeed.xposed;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Home screen widgets: streak, urge button, today's tasks and the Done countdown. */
public final class DiscWidgets {
    private DiscWidgets() {
    }

    public static class Streak extends AppWidgetProvider {
        @Override
        public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
            m.updateAppWidget(ids, streak(c));
        }
    }

    public static class Urge extends AppWidgetProvider {
        @Override
        public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
            m.updateAppWidget(ids, urge(c));
        }
    }

    public static class Tasks extends AppWidgetProvider {
        @Override
        public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
            m.updateAppWidget(ids, tasks(c));
        }
    }

    public static class Countdown extends AppWidgetProvider {
        @Override
        public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
            m.updateAppWidget(ids, countdown(c));
        }
    }

    /** Redraws every Discipline widget on the home screen. */
    public static void refreshAll(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] a = m.getAppWidgetIds(new ComponentName(c, Streak.class));
            if (a != null && a.length > 0) m.updateAppWidget(a, streak(c));
            a = m.getAppWidgetIds(new ComponentName(c, Urge.class));
            if (a != null && a.length > 0) m.updateAppWidget(a, urge(c));
            a = m.getAppWidgetIds(new ComponentName(c, Tasks.class));
            if (a != null && a.length > 0) m.updateAppWidget(a, tasks(c));
            a = m.getAppWidgetIds(new ComponentName(c, Countdown.class));
            if (a != null && a.length > 0) m.updateAppWidget(a, countdown(c));
        } catch (Throwable ignored) {
        }
    }

    private static PendingIntent open(Context c, int req, int tab) {
        Intent i = new Intent(c, DisciplineActivity.class).putExtra("tab", tab)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static RemoteViews streak(Context c) {
        DiscStore st = new DiscStore(c);
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.disc_widget_streak);
        int d = st.streakDays();
        rv.setTextViewText(R.id.w_big, d + (d == 1 ? " day" : " days"));
        rv.setTextViewText(R.id.w_sub, "Best " + st.bestDays() + " · next goal " + DiscStore.nextMilestone(d));
        rv.setOnClickPendingIntent(R.id.w_root, open(c, 11, 0));
        return rv;
    }

    static RemoteViews urge(Context c) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.disc_widget_urge);
        Intent i = new Intent(c, DiscUrgeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        rv.setOnClickPendingIntent(R.id.w_root,
                PendingIntent.getActivity(c, 12, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return rv;
    }

    static RemoteViews countdown(Context c) {
        DiscStore st = new DiscStore(c);
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.disc_widget_countdown);
        long t = st.timeOf("done");
        if (t == 0) {
            rv.setTextViewText(R.id.w_big, "Set date");
            rv.setTextViewText(R.id.w_sub, "Tap to choose your visit day");
        } else if (t <= System.currentTimeMillis()) {
            rv.setTextViewText(R.id.w_big, "Today");
            rv.setTextViewText(R.id.w_sub, "Time to visit Done");
        } else {
            int d = DiscUi.daysLeft(t);
            rv.setTextViewText(R.id.w_big, d + (d == 1 ? " day" : " days"));
            rv.setTextViewText(R.id.w_sub, DiscUi.fmtDate(t));
        }
        rv.setOnClickPendingIntent(R.id.w_root, open(c, 13, 2));
        return rv;
    }

    static RemoteViews tasks(Context c) {
        DiscStore st = new DiscStore(c);
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.disc_widget_tasks);
        int[] rows = {R.id.w_t1, R.id.w_t2, R.id.w_t3, R.id.w_t4, R.id.w_t5, R.id.w_t6};
        long now = System.currentTimeMillis();
        JSONArray all = st.tasks();
        List<JSONObject> req = new ArrayList<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject t = all.optJSONObject(i);
            if (t != null && st.requiredOn(t, now)) req.add(t);
        }
        Collections.sort(req, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return (a.optInt("h") * 60 + a.optInt("m")) - (b.optInt("h") * 60 + b.optInt("m"));
            }
        });
        Set<String> done = st.done(DiscStore.today());
        int k = 0;
        for (JSONObject t : req) if (done.contains(t.optString("id"))) k++;
        rv.setTextViewText(R.id.w_head, st.delivery(DiscStore.today()) ? "Today (delivery day)" : "Today");
        rv.setTextViewText(R.id.w_count, k + " of " + req.size() + " done");
        for (int r = 0; r < rows.length; r++) {
            if (r >= req.size()) {
                if (r == 0) {
                    rv.setViewVisibility(rows[r], View.VISIBLE);
                    rv.setTextViewText(rows[r], "No tasks today");
                    rv.setTextColor(rows[r], 0xFF7F93AB);
                } else rv.setViewVisibility(rows[r], View.GONE);
                continue;
            }
            JSONObject t = req.get(r);
            String id = t.optString("id");
            boolean d = done.contains(id);
            String label = (d ? "✓  " : "○  ") + String.format(Locale.US, "%02d:%02d  ", t.optInt("h"), t.optInt("m")) + t.optString("title");
            rv.setViewVisibility(rows[r], View.VISIBLE);
            rv.setTextViewText(rows[r], label);
            rv.setTextColor(rows[r], d ? 0xFF8CE99A : 0xFFDFE8F2);
            Intent in = new Intent(c, DiscReminders.class).setAction(DiscReminders.A_TOGGLE).putExtra("id", id);
            rv.setOnClickPendingIntent(rows[r], PendingIntent.getBroadcast(c, 500 + r, in,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        rv.setOnClickPendingIntent(R.id.w_head, open(c, 14, 1));
        return rv;
    }
}
