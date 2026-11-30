package com.netspeed.xposed;

import android.app.Activity;
import android.app.AlarmManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** The More tab: reminders, badges, trigger map, slip log, accountability friend, backup, widgets help. */
final class DiscMore {
    static final int REQ_IMPORT = 81;
    private final DisciplineActivity a;
    private final DiscStore st;
    private final DiscUi ui;

    DiscMore(DisciplineActivity act) {
        a = act;
        st = act.st;
        ui = act.ui;
    }

    private LinearLayout section(LinearLayout out, String title) {
        LinearLayout c = ui.card();
        c.addView(ui.bold(title, 17, ui.fg));
        ui.add(out, c, 12);
        return c;
    }

    void build(LinearLayout out) {
        out.addView(ui.bold("More", 28, ui.fg));
        ui.add(out, ui.text("Reminders, badges, patterns and backup.", 13, ui.sub), 2);
        reminders(out);
        new DiscWakePage(a).build(out);
        new DiscBlockPage(a).build(out);
        badges(out);
        triggers(out);
        slipLog(out);
        friend(out);
        backup(out);
        widgets(out);
    }

    // ------------------------------------------------------------ reminders

    private void reminders(LinearLayout out) {
        LinearLayout c = section(out, "Strict reminders");
        LinearLayout r = ui.hrow();
        LinearLayout t = ui.col();
        t.addView(ui.text("Remind me about every task", 15, ui.fg));
        t.addView(ui.text("Repeats until you tick the task", 12, ui.sub));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch sw = new Switch(a);
        sw.setChecked(st.remindersOn());
        sw.setOnCheckedChangeListener((bv, on) -> {
            st.setBool("remind_on", on);
            if (on) DiscReminders.scheduleAll(a);
            else {
                JSONArray ts = st.tasks();
                for (int i = 0; i < ts.length(); i++) {
                    JSONObject x = ts.optJSONObject(i);
                    if (x != null) DiscReminders.cancelAlarm(a, x.optString("id"));
                }
            }
        });
        r.addView(sw);
        ui.add(c, r, 8);

        ui.add(c, ui.text("Repeat every", 12, ui.sub), 12);
        LinearLayout iv = ui.hrow();
        int[] mins = {5, 10, 15};
        for (int i = 0; i < mins.length; i++) {
            final int m = mins[i];
            ui.addW(iv, ui.button(m + " min", st.strictMin() == m, ui.accent, v -> {
                st.setLng("strict_min", m);
                a.refresh();
            }), i == 0 ? 0 : 8);
        }
        ui.add(c, iv, 6);
        ui.add(c, ui.text("Repeats per task", 12, ui.sub), 10);
        LinearLayout rp = ui.hrow();
        int[] reps = {3, 6, 12};
        for (int i = 0; i < reps.length; i++) {
            final int n = reps[i];
            ui.addW(rp, ui.button(String.valueOf(n), st.maxReps() == n, ui.accent, v -> {
                st.setLng("max_reps", n);
                a.refresh();
            }), i == 0 ? 0 : 8);
        }
        ui.add(c, rp, 6);

        AlarmManager am = (AlarmManager) a.getSystemService(Context.ALARM_SERVICE);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            ui.add(c, ui.text("Exact alarms are off, so reminders can arrive a few minutes late.", 12, ui.red), 12);
            ui.add(c, ui.button("Allow exact alarms", false, ui.accent, v -> {
                try {
                    a.startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + a.getPackageName())));
                } catch (Throwable e) {
                    ui.toast("Open Settings, Apps, Field Atlas, Alarms");
                }
            }), 6);
        }
        if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            ui.add(c, ui.text("Notifications are off for Field Atlas.", 12, ui.red), 12);
            ui.add(c, ui.button("Allow notifications", false, ui.accent, v ->
                    a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 42)), 6);
        }
        ui.add(c, ui.button("Send a test notification", false, ui.accent, v -> DiscReminders.testNotification(a)), 12);
        ui.add(c, ui.text("If reminders still arrive late, set Field Atlas to unrestricted battery use in the phone's app settings.", 12, ui.sub), 8);
    }

    // ------------------------------------------------------------ badges

    private void badge(LinearLayout c, String name, long have, long need) {
        boolean ok = have >= need;
        LinearLayout row = ui.hrow();
        row.setPadding(0, ui.dp(5), 0, ui.dp(5));
        TextView ic = ui.text(ok ? "★" : "☆", 18, ok ? ui.green : ui.sub);
        row.addView(ic, new LinearLayout.LayoutParams(ui.dp(30), -2));
        row.addView(ui.text(name, 14, ok ? ui.fg : ui.sub), new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(ui.text(ok ? "earned" : Math.min(have, need) + " / " + need, 12, ok ? ui.green : ui.sub));
        c.addView(row);
    }

    private void badges(LinearLayout out) {
        LinearLayout c = section(out, "Badges");
        int best = st.bestDays();
        badge(c, "7 clean days", best, 7);
        badge(c, "30 clean days", best, 30);
        badge(c, "90 clean days", best, 90);
        badge(c, "180 clean days", best, 180);
        badge(c, "One clean year", best, 365);
        badge(c, "7 pledge days in a row", st.pledgeStreak(), 7);
        badge(c, "30 pledge days in a row", st.pledgeStreak(), 30);
        badge(c, "10 urges resisted", st.urgesResisted(), 10);
        badge(c, "50 urges resisted", st.urgesResisted(), 50);
        badge(c, "50 hours of study", st.studyTotalMin() / 60, 50);
        badge(c, "100 hours of study", st.studyTotalMin() / 60, 100);
        badge(c, "10 jogs in the last 30 days", st.countDone("jog", 30), 10);
        badge(c, "4 calls or visits to parents", st.parentsCount(), 4);
        badge(c, "12 calls or visits to parents", st.parentsCount(), 12);
        badge(c, "4 weekly reviews", st.reviews().length(), 4);
        badge(c, "5 photo memories", st.photos().length(), 5);
    }

    // ------------------------------------------------------------ trigger map

    private void triggers(LinearLayout out) {
        LinearLayout c = section(out, "When urges and slips happen");
        int[] blocks = new int[6];
        int[] byTrig = new int[DiscStore.TRIGGERS.length];
        int total = 0;
        JSONArray u = st.urges();
        for (int i = 0; i < u.length(); i++) {
            JSONObject x = u.optJSONObject(i);
            if (x == null) continue;
            blocks[hourOf(x.optLong("t")) / 4]++;
            total++;
        }
        JSONArray s = st.slips();
        for (int i = 0; i < s.length(); i++) {
            JSONObject x = s.optJSONObject(i);
            if (x == null) continue;
            blocks[hourOf(x.optLong("t")) / 4]++;
            total++;
            String tr = x.optString("trig");
            for (int k = 0; k < DiscStore.TRIGGERS.length; k++) if (DiscStore.TRIGGERS[k].equals(tr)) byTrig[k]++;
        }
        if (total == 0) {
            ui.add(c, ui.text("Nothing logged yet. Each urge and slip you log helps show your risky hours.", 13, ui.sub), 6);
            return;
        }
        String[] names = {"00-04", "04-08", "08-12", "12-16", "16-20", "20-24"};
        int max = 1, maxI = 0;
        for (int i = 0; i < blocks.length; i++) if (blocks[i] > max) {
            max = blocks[i];
            maxI = i;
        }
        ui.add(c, ui.text("Riskiest time: " + names[maxI] + " h. Plan something else for that window.", 13, ui.fg), 4);
        for (int i = 0; i < blocks.length; i++) addBar(c, names[i], blocks[i], max);
        int tmax = 1;
        for (int v : byTrig) tmax = Math.max(tmax, v);
        ui.add(c, ui.text("Triggers behind slips", 12, ui.sub), 12);
        for (int k = 0; k < byTrig.length; k++) if (byTrig[k] > 0) addBar(c, DiscStore.TRIGGERS[k], byTrig[k], tmax);
    }

    private int hourOf(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        return c.get(Calendar.HOUR_OF_DAY);
    }

    private void addBar(LinearLayout c, String label, int n, int max) {
        LinearLayout row = ui.hrow();
        row.addView(ui.text(label, 12, ui.sub), new LinearLayout.LayoutParams(ui.dp(104), -2));
        row.addView(ui.bar(n * 100 / max, ui.accent), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView cnt = ui.text(String.valueOf(n), 12, ui.fg);
        cnt.setPadding(ui.dp(8), 0, 0, 0);
        row.addView(cnt);
        ui.add(c, row, 5);
    }

    // ------------------------------------------------------------ slip log

    private void slipLog(LinearLayout out) {
        LinearLayout c = section(out, "Slip log");
        JSONArray s = st.slips();
        if (s.length() == 0) {
            ui.add(c, ui.text("No slips logged.", 13, ui.sub), 4);
            return;
        }
        int shown = 0;
        for (int i = s.length() - 1; i >= 0 && shown < 10; i--, shown++) {
            JSONObject x = s.optJSONObject(i);
            if (x == null) continue;
            long len = x.optLong("len") / DiscStore.DAY;
            ui.add(c, ui.text(DiscUi.fmtDateTime(x.optLong("t")) + "\n" + x.optString("trig") + "  ·  streak was " + len + " days", 13, ui.fg), 6);
        }
    }

    // ------------------------------------------------------------ friend

    private void friend(LinearLayout out) {
        LinearLayout c = section(out, "Accountability friend");
        String n = st.str("friend_name", ""), p = st.str("friend_phone", "");
        ui.add(c, ui.text(p.isEmpty() ? "Optional: someone you trust. After a slip you can send them a pre-written text."
                : n + "  " + p, 13, p.isEmpty() ? ui.sub : ui.fg), 4);
        ui.add(c, ui.button(p.isEmpty() ? "Add a friend" : "Change friend", false, ui.accent, v -> ui.prompt(a, "Friend's name", "Name", st.str("friend_name", ""), false, false, nm -> {
            st.setStr("friend_name", nm);
            ui.prompt(a, "Friend's phone number", "Number", st.str("friend_phone", ""), false, false, ph -> {
                st.setStr("friend_phone", ph);
                a.refresh();
            });
        })), 8);
    }

    // ------------------------------------------------------------ backup

    private void backup(LinearLayout out) {
        LinearLayout c = section(out, "Backup");
        ui.add(c, ui.text("Everything stays on this phone. Save a backup file before switching ROMs. Photos are not inside it: use Save a copy in Memories.", 12, ui.sub), 4);
        LinearLayout b = ui.hrow();
        ui.addW(b, ui.button("Save backup", true, ui.accent, v -> exportData()), 0);
        ui.addW(b, ui.button("Restore", false, ui.accent, v -> ui.confirm(a, "Restoring replaces all current Discipline data. Continue?", () -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.setType("*/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            a.startActivityForResult(i, REQ_IMPORT);
        })), 10);
        ui.add(c, b, 10);
    }

    private void exportData() {
        try {
            String name = "FieldAtlas_discipline_" + new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date()) + ".json";
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            Uri u = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new RuntimeException("no uri");
            try (OutputStream os = a.getContentResolver().openOutputStream(u)) {
                os.write(st.exportJson().getBytes(StandardCharsets.UTF_8));
            }
            ui.toast("Saved to Downloads: " + name);
        } catch (Throwable e) {
            ui.toast("Couldn't save the backup");
        }
    }

    void onResult(int req, int res, Intent data) {
        if (req != REQ_IMPORT || res != Activity.RESULT_OK || data == null || data.getData() == null) return;
        try (InputStream in = a.getContentResolver().openInputStream(data.getData())) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            boolean ok = st.importJson(new String(bo.toByteArray(), StandardCharsets.UTF_8));
            if (ok) DiscReminders.scheduleAll(a);
            ui.toast(ok ? "Backup restored" : "That file isn't a Discipline backup");
            a.refresh();
        } catch (Throwable e) {
            ui.toast("Couldn't read that file");
        }
    }

    // ------------------------------------------------------------ widgets help

    private void widgets(LinearLayout out) {
        LinearLayout c = section(out, "Home screen widgets");
        ui.add(c, ui.text("Long-press an empty spot on the home screen, choose Widgets, then Field Atlas. You can add the streak, urge button, today's tasks and the Done countdown.", 13, ui.sub), 4);
    }
}
