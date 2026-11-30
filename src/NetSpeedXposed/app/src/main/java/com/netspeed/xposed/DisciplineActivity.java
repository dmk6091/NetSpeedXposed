package com.netspeed.xposed;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Discipline: streak, urge help, daily tasks with strict reminders, goals, photo memories.
 * Opens from the "Discipline" tile in Field Atlas, from the widgets and from reminder notifications.
 */
public class DisciplineActivity extends Activity {
    DiscStore st;
    DiscUi ui;
    private DiscMemories mem;
    private DiscGoalsPage goals;
    private DiscMore more;

    private LinearLayout content;
    private ScrollView scroll;
    private TextView[] tabViews;
    private int tab = 0;
    private String focusSub = "General";
    private TextView focusTv;
    private final Handler h = new Handler(Looper.getMainLooper());

    private static final String[][] TABS = {{"🏠", "Home"}, {"✅", "Today"}, {"🎯", "Goals"},
            {"📷", "Memories"}, {"⚙️", "More"}};

    private final Runnable minuteTick = new Runnable() {
        @Override
        public void run() {
            if (tab == 0) refresh();
            h.postDelayed(this, 60000);
        }
    };

    private final Runnable focusTick = new Runnable() {
        @Override
        public void run() {
            long end = st.focusEnd();
            if (end == 0) {
                refresh();
                return;
            }
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                st.finishFocus();
                DiscReminders.cancelFocusEnd(DisciplineActivity.this);
                ui.toast("Focus block done. Take a short break.");
                refresh();
                return;
            }
            if (focusTv != null)
                focusTv.setText(String.format(Locale.US, "%02d:%02d", left / 60000, (left / 1000) % 60));
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        st = new DiscStore(this);
        ui = new DiscUi(this);
        mem = new DiscMemories(this);
        goals = new DiscGoalsPage(this);
        more = new DiscMore(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(ui.bg);
        scroll = new ScrollView(this);
        content = ui.col();
        content.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(96));
        scroll.addView(content);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        final LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(ui.card);
        bar.setElevation(ui.dp(8));
        tabViews = new TextView[TABS.length];
        for (int i = 0; i < TABS.length; i++) {
            final int idx = i;
            TextView t = ui.text(TABS[i][0] + "\n" + TABS[i][1], 11, ui.sub);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, ui.dp(8), 0, ui.dp(8));
            t.setOnClickListener(v -> show(idx));
            tabViews[i] = t;
            bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars());
            scroll.setPadding(0, s.top, 0, 0);
            bar.setPadding(0, 0, 0, s.bottom);
            return in;
        });
        setContentView(root);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        tab = Math.max(0, Math.min(TABS.length - 1, i.getIntExtra("tab", 0)));
        final String act = i.getStringExtra("act");
        refresh();
        if (act != null && !act.isEmpty()) {
            getWindow().getDecorView().post(() -> {
                if (act.equals("pledge")) pledgeDialog();
                else if (act.equals("reflect")) reflectDialog();
                else if (act.equals("parents")) goals.parentsDialog();
                else if (act.equals("review")) goals.reviewDialog();
            });
            i.removeExtra("act");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            DiscReminders.scheduleAll(this);
        } catch (Throwable ignored) {
        }
        st.finishFocus();
        if (Build.VERSION.SDK_INT >= 33 && !st.bool("asked_notif", false)
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            st.setBool("asked_notif", true);
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 42);
        }
        refresh();
        h.postDelayed(minuteTick, 60000);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(minuteTick);
        h.removeCallbacks(focusTick);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        mem.onResult(req, res, data);
        more.onResult(req, res, data);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        mem.onPermission(req);
    }

    void show(int t) {
        tab = t;
        scroll.scrollTo(0, 0);
        refresh();
    }

    void refresh() {
        final int y = scroll.getScrollY();
        h.removeCallbacks(focusTick);
        focusTv = null;
        content.removeAllViews();
        switch (tab) {
            case 0:
                home();
                break;
            case 1:
                today();
                break;
            case 2:
                goals.build(content);
                break;
            case 3:
                mem.build(content);
                break;
            default:
                more.build(content);
        }
        for (int i = 0; i < tabViews.length; i++) tabViews[i].setTextColor(i == tab ? ui.accent : ui.sub);
        scroll.post(() -> scroll.scrollTo(0, y));
        if (st.focusEnd() > 0 && focusTv != null) h.post(focusTick);
        DiscWidgets.refreshAll(this);
    }

    // ------------------------------------------------------------ home

    private void home() {
        long now = System.currentTimeMillis();
        content.addView(ui.bold("Discipline", 28, ui.fg));
        ui.add(content, ui.text("Focus. Respect. Self-control.", 13, ui.sub), 2);

        // streak
        LinearLayout c = ui.card();
        c.addView(ui.text("Clean streak", 12, ui.sub));
        int days = st.streakDays();
        long hrs = ((now - st.streakStart()) % DiscStore.DAY) / 3600000L;
        c.addView(ui.bold(days + (days == 1 ? " day" : " days"), 40, ui.fg));
        c.addView(ui.text(hrs + " h more  ·  best " + st.bestDays() + " days", 13, ui.sub));
        int next = DiscStore.nextMilestone(days);
        ui.add(c, ui.bar(days * 100 / next, ui.accent), 10);
        ui.add(c, ui.text((next - days) + " days to the " + next + "-day mark. Long-press this card to change the start date.", 12, ui.sub), 4);
        LinearLayout btns = ui.hrow();
        ui.addW(btns, ui.button("I have an urge", true, ui.red, v -> startActivity(new Intent(this, DiscUrgeActivity.class))), 0);
        ui.addW(btns, ui.button("Panic mode", false, ui.red, v -> startActivity(new Intent(this, DiscUrgeActivity.class).putExtra("panic", true))), 10);
        ui.add(c, btns, 12);
        c.setOnLongClickListener(v -> {
            ui.pickDateTime(this, st.streakStart(), t -> {
                st.setStreakStart(Math.min(t, System.currentTimeMillis()));
                refresh();
            });
            return true;
        });
        ui.add(content, c, 14);

        // visit countdown
        LinearLayout v = ui.card();
        v.addView(ui.text("Done (Maval) viewpoint, above Pavana Dam", 12, ui.sub));
        long t = st.timeOf("done");
        if (t == 0) {
            v.addView(ui.bold("Set your visit date", 20, ui.fg));
            ui.add(v, ui.text("Choose the day you will go back with your goals done.", 13, ui.sub), 2);
        } else if (t <= now) {
            v.addView(ui.bold("The day has come", 24, ui.accent));
            ui.add(v, ui.text("Go to Done, and take a photo in Memories.", 13, ui.sub), 2);
        } else {
            v.addView(ui.bold(DiscUi.daysLeft(t) + " days to go", 28, ui.fg));
            ui.add(v, ui.text(DiscUi.left(t) + "  ·  " + DiscUi.fmtDateTime(t), 13, ui.sub), 2);
        }
        ui.add(v, ui.text("Tap to " + (t == 0 ? "set" : "change") + " the date", 12, ui.accent), 6);
        v.setOnClickListener(x -> ui.pickDateTime(this, st.timeOf("done"), tt -> {
            st.setTimeOf("done", tt);
            refresh();
        }));
        ui.add(content, v, 12);

        // pledge
        LinearLayout p = ui.card();
        boolean pledged = st.done(DiscStore.today()).contains("pledge");
        p.addView(ui.bold(pledged ? "Pledge made today" : "Today's pledge", 16, pledged ? ui.green : ui.fg));
        ui.add(p, ui.text(DiscText.PLEDGE, 14, ui.fg), 4);
        if (!pledged) ui.add(p, ui.button("I pledge", true, ui.accent, x -> {
            st.completeAction("pledge");
            ui.toast("Pledged. Stay strong today.");
            refresh();
        }), 10);
        else ui.add(p, ui.text("Pledge streak: " + st.pledgeStreak() + " days", 12, ui.sub), 6);
        ui.add(content, p, 12);

        // thought
        LinearLayout q = ui.card();
        q.addView(ui.text("Thought for today", 12, ui.sub));
        ui.add(q, ui.bold(DiscText.thought(st.slippedWithin(DiscStore.DAY)), 17, ui.fg), 4);
        ui.add(content, q, 12);

        // score
        LinearLayout s = ui.card();
        int[] pr = st.progress(now);
        LinearLayout sr = ui.hrow();
        sr.addView(ui.bold("Today's score", 16, ui.fg), new LinearLayout.LayoutParams(0, -2, 1f));
        sr.addView(ui.bold(st.score(now) + " / 100", 18, ui.accent));
        s.addView(sr);
        ui.add(s, ui.bar(st.score(now), ui.accent), 8);
        ui.add(s, ui.text(pr[0] + " of " + pr[1] + " tasks done" + (st.delivery(DiscStore.today()) ? "  ·  delivery day" : ""), 13, ui.sub), 6);
        JSONObject nx = nextTask(now);
        if (nx != null)
            ui.add(s, ui.text("Next: " + nx.optString("title") + " at " + DiscUi.fmtTime(nx.optInt("h"), nx.optInt("m")), 13, ui.fg), 4);
        ui.add(s, ui.button("Open today's tasks", false, ui.accent, x -> show(1)), 10);
        ui.add(content, s, 12);

        // Marathi
        String[] mr = DiscText.marathi();
        LinearLayout m = ui.card();
        m.addView(ui.text("Marathi word of the day", 12, ui.sub));
        ui.add(m, ui.bold(mr[0], 26, ui.fg), 2);
        m.addView(ui.text(mr[1] + "  ·  " + mr[2], 14, ui.accent));
        ui.add(content, m, 12);
    }

    private JSONObject nextTask(long now) {
        JSONArray all = st.tasks();
        Set<String> done = st.done(DiscStore.today());
        List<JSONObject> l = new ArrayList<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject x = all.optJSONObject(i);
            if (x != null && st.requiredOn(x, now) && !done.contains(x.optString("id"))) l.add(x);
        }
        if (l.isEmpty()) return null;
        sortByTime(l);
        Calendar c = Calendar.getInstance();
        int cur = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        for (JSONObject x : l) if (x.optInt("h") * 60 + x.optInt("m") >= cur) return x;
        return l.get(0);
    }

    static void sortByTime(List<JSONObject> l) {
        Collections.sort(l, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject a, JSONObject b) {
                return (a.optInt("h") * 60 + a.optInt("m")) - (b.optInt("h") * 60 + b.optInt("m"));
            }
        });
    }

    // ------------------------------------------------------------ today

    private void today() {
        long now = System.currentTimeMillis();
        content.addView(ui.bold("Today", 28, ui.fg));
        ui.add(content, ui.text(new SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(new Date(now)), 13, ui.sub), 2);

        LinearLayout dv = ui.card();
        LinearLayout dr = ui.hrow();
        LinearLayout dt = ui.col();
        dt.addView(ui.bold("Delivery day", 15, ui.fg));
        dt.addView(ui.text("Only the core tasks are required today", 12, ui.sub));
        dr.addView(dt, new LinearLayout.LayoutParams(0, -2, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(st.delivery(DiscStore.today()));
        sw.setOnCheckedChangeListener((bv, on) -> {
            st.setDelivery(on);
            refresh();
        });
        dr.addView(sw);
        dv.addView(dr);
        ui.add(content, dv, 12);

        // checklist
        LinearLayout c = ui.card();
        int[] pr = st.progress(now);
        c.addView(ui.bold("Tasks  ·  " + pr[0] + " of " + pr[1] + " done", 16, ui.fg));
        ui.add(c, ui.bar(pr[1] == 0 ? 100 : pr[0] * 100 / pr[1], ui.accent), 8);
        JSONArray all = st.tasks();
        List<JSONObject> l = new ArrayList<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject x = all.optJSONObject(i);
            if (x != null) l.add(x);
        }
        sortByTime(l);
        Set<String> done = st.done(DiscStore.today());
        for (JSONObject t : l) ui.add(c, taskRow(t, done, st.requiredOn(t, now)), 6);
        ui.add(c, ui.text("Tap to tick. Long-press to edit. Reminders repeat until a task is ticked.", 12, ui.sub), 10);
        ui.add(c, ui.button("Add task", false, ui.accent, v -> editTask(null)), 8);
        ui.add(content, c, 12);

        // reflection
        LinearLayout r = ui.card();
        r.addView(ui.bold("Night reflection", 16, ui.fg));
        JSONArray rf = st.reflections();
        if (rf.length() > 0) {
            JSONObject last = rf.optJSONObject(rf.length() - 1);
            if (last != null)
                ui.add(r, ui.text("Last: " + DiscUi.fmtDate(last.optLong("t")) + ", mood " + last.optInt("mood") + "/5"
                        + (last.optString("fix").isEmpty() ? "" : "\nTo fix: " + last.optString("fix")), 13, ui.sub), 4);
        }
        ui.add(r, ui.button(st.done(DiscStore.today()).contains("reflect") ? "Write another" : "Write tonight's reflection", true, ui.accent, v -> reflectDialog()), 10);
        ui.add(content, r, 12);

        bodyCard();
        focusCard();
    }

    private View taskRow(final JSONObject t, Set<String> done, boolean required) {
        final String id = t.optString("id");
        boolean d = done.contains(id);
        LinearLayout row = ui.hrow();
        row.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8));
        TextView ic = ui.text(d ? "✓" : "○", 22, d ? ui.green : (required ? ui.fg : ui.sub));
        ic.setGravity(Gravity.CENTER);
        row.addView(ic, new LinearLayout.LayoutParams(ui.dp(34), -2));
        LinearLayout mid = ui.col();
        TextView ti = ui.text(t.optString("title"), 15, required ? ui.fg : ui.sub);
        if (d) ti.setPaintFlags(ti.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        mid.addView(ti);
        String sub = DiscUi.fmtTime(t.optInt("h"), t.optInt("m")) + (t.optBoolean("core") ? "  ·  core" : "")
                + (!t.optBoolean("on", true) ? "  ·  reminders off" : !required ? "  ·  not today" : "");
        mid.addView(ui.text(sub, 12, ui.sub));
        row.addView(mid, new LinearLayout.LayoutParams(0, -2, 1f));
        row.setOnClickListener(v -> tapTask(t));
        row.setOnLongClickListener(v -> {
            editTask(t);
            return true;
        });
        return row;
    }

    private void tapTask(JSONObject t) {
        String id = t.optString("id");
        String act = t.optString("act");
        boolean d = st.isDoneToday(id);
        if (!d && act.equals("pledge")) pledgeDialog();
        else if (!d && act.equals("reflect")) reflectDialog();
        else if (!d && act.equals("parents")) goals.parentsDialog();
        else if (!d && act.equals("review")) goals.reviewDialog();
        else {
            st.setDone(id, !d);
            if (!d) DiscReminders.cancelNotification(this, id);
            DiscReminders.scheduleNext(this, t);
            refresh();
        }
    }

    void pledgeDialog() {
        new AlertDialog.Builder(this).setTitle("Today's pledge").setMessage(DiscText.PLEDGE)
                .setPositiveButton("I pledge", (d, w) -> {
                    st.completeAction("pledge");
                    ui.toast("Pledged. Stay strong today.");
                    refresh();
                }).setNegativeButton("Not now", null).show();
    }

    void reflectDialog() {
        LinearLayout col = ui.col();
        col.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        col.addView(ui.text("How was today? 1 = hard, 5 = great", 13, ui.sub));
        final RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        for (int i = 1; i <= 5; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(100 + i);
            rb.setText(String.valueOf(i));
            rb.setTextColor(ui.fg);
            rg.addView(rb);
        }
        rg.check(103);
        col.addView(rg);
        final EditText win = ui.input("What went well?", "", false, false);
        final EditText fix = ui.input("What will you fix tomorrow?", "", false, false);
        col.addView(win);
        col.addView(fix);
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        new AlertDialog.Builder(this).setTitle("Night reflection").setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    st.addReflection(rg.getCheckedRadioButtonId() - 100, win.getText().toString().trim(), fix.getText().toString().trim());
                    ui.toast("Saved. Rest well.");
                    refresh();
                }).setNegativeButton("Cancel", null).show();
    }

    private static JSONObject copy(JSONObject j) {
        try {
            return new JSONObject(j.toString());
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private void editTask(JSONObject t0) {
        final boolean isNew = t0 == null;
        final JSONObject t = isNew ? DiscStore.newTask("", 8, 0) : copy(t0);
        LinearLayout col = ui.col();
        col.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        final EditText title = ui.input("Task name", t.optString("title"), false, false);
        col.addView(title);
        final TextView time = ui.button("Time  " + DiscUi.fmtTime(t.optInt("h"), t.optInt("m")), false, ui.accent, null);
        time.setOnClickListener(v -> ui.pickTime(this, t.optInt("h"), t.optInt("m"), (hh, mm) -> {
            DiscStore.put(t, "h", hh);
            DiscStore.put(t, "m", mm);
            time.setText("Time  " + DiscUi.fmtTime(hh, mm));
        }));
        ui.add(col, time, 10);
        String[] dn = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
        LinearLayout days = ui.hrow();
        for (int i = 0; i < 7; i++) {
            final int bit = i;
            final TextView dv = ui.text(dn[i], 12, ui.fg);
            dv.setGravity(Gravity.CENTER);
            dv.setPadding(0, ui.dp(8), 0, ui.dp(8));
            final Runnable paint = () -> dv.setTextColor(((t.optInt("days", 127) >> bit) & 1) == 1 ? ui.accent : ui.sub);
            paint.run();
            dv.setOnClickListener(v -> {
                DiscStore.put(t, "days", t.optInt("days", 127) ^ (1 << bit));
                paint.run();
            });
            days.addView(dv, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        ui.add(col, days, 8);
        final CheckBox core = new CheckBox(this);
        core.setText("Core task (also required on delivery days)");
        core.setTextColor(ui.fg);
        core.setChecked(t.optBoolean("core"));
        col.addView(core);
        final CheckBox on = new CheckBox(this);
        on.setText("Reminders on");
        on.setTextColor(ui.fg);
        on.setChecked(t.optBoolean("on", true));
        col.addView(on);
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(isNew ? "New task" : "Edit task").setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    String name = title.getText().toString().trim();
                    if (name.isEmpty()) {
                        ui.toast("Give the task a name");
                        return;
                    }
                    DiscStore.put(t, "title", name);
                    DiscStore.put(t, "core", core.isChecked());
                    DiscStore.put(t, "on", on.isChecked());
                    st.upsertTask(t);
                    DiscReminders.scheduleAll(this);
                    refresh();
                }).setNegativeButton("Cancel", null);
        if (!isNew) b.setNeutralButton("Delete", (d, w) -> ui.confirm(this, "Delete this task?", () -> {
            DiscReminders.cancelAlarm(this, t.optString("id"));
            st.deleteTask(t.optString("id"));
            refresh();
        }));
        b.show();
    }

    // ------------------------------------------------------------ body and study

    private void bodyCard() {
        LinearLayout c = ui.card();
        c.addView(ui.bold("Body", 16, ui.fg));
        String d = DiscStore.today();
        LinearLayout w = ui.hrow();
        w.addView(ui.text("Water  " + st.water(d) + " / 8 glasses", 14, ui.fg), new LinearLayout.LayoutParams(0, -2, 1f));
        w.addView(ui.button("−", false, ui.accent, v -> {
            st.setWater(st.water(DiscStore.today()) - 1);
            refresh();
        }));
        TextView plus = ui.button("+", true, ui.accent, v -> {
            st.setWater(st.water(DiscStore.today()) + 1);
            refresh();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = ui.dp(8);
        w.addView(plus, lp);
        ui.add(c, w, 10);

        LinearLayout j = ui.hrow();
        j.addView(ui.text("Junk food today", 14, ui.fg), new LinearLayout.LayoutParams(0, -2, 1f));
        Switch js = new Switch(this);
        js.setChecked(st.junk(d));
        js.setOnCheckedChangeListener((bv, on) -> st.setJunk(on));
        j.addView(js);
        ui.add(c, j, 10);

        long bed = st.bedTs();
        double avg = st.avgSleep(7);
        ui.add(c, ui.text(bed > 0 ? "In bed since " + new SimpleDateFormat("h:mm a", Locale.getDefault()).format(new Date(bed))
                : "Sleep" + (avg > 0 ? "  ·  average " + String.format(Locale.US, "%.1f", avg) + " h this week" : ""), 14, ui.fg), 12);
        LinearLayout sb = ui.hrow();
        ui.addW(sb, ui.button("Going to bed", false, ui.accent, v -> {
            st.bedNow();
            ui.toast("Sleep well. Phone away.");
            refresh();
        }), 0);
        ui.addW(sb, ui.button("I woke up", false, ui.accent, v -> {
            double hh = st.wakeNow();
            ui.toast(hh < 0 ? "No bedtime logged" : String.format(Locale.US, "You slept %.1f hours", hh));
            refresh();
        }), 10);
        ui.add(c, sb, 8);
        ui.add(content, c, 12);
    }

    private void focusCard() {
        LinearLayout c = ui.card();
        c.addView(ui.bold("Focus and study", 16, ui.fg));
        String today = DiscStore.today();
        int tm = st.studyMin(today);
        ui.add(c, ui.text("Today " + tm / 60 + " h " + tm % 60 + " m  ·  last 7 days " + st.studyLastDays(7) / 60 + " h", 13, ui.sub), 2);
        long end = st.focusEnd();
        if (end > System.currentTimeMillis()) {
            ui.add(c, ui.text("Focusing on " + st.focusSub() + ". Phone down.", 14, ui.fg), 10);
            focusTv = ui.bold("", 44, ui.accent);
            focusTv.setGravity(Gravity.CENTER);
            ui.add(c, focusTv, 4);
            long left = end - System.currentTimeMillis();
            focusTv.setText(String.format(Locale.US, "%02d:%02d", left / 60000, (left / 1000) % 60));
            ui.add(c, ui.button("Stop (this block won't count)", false, ui.red, v -> {
                st.cancelFocus();
                DiscReminders.cancelFocusEnd(this);
                refresh();
            }), 8);
        } else {
            ui.add(c, ui.button("Subject: " + focusSub, false, ui.accent, v -> pickSubject()), 10);
            LinearLayout r = ui.hrow();
            int[] mins = {25, 45, 60};
            for (int i = 0; i < mins.length; i++) {
                final int m = mins[i];
                ui.addW(r, ui.button(m + " min", true, ui.accent, v -> {
                    st.startFocus(focusSub, m);
                    DiscReminders.scheduleFocusEnd(this, st.focusEnd());
                    refresh();
                }), i == 0 ? 0 : 8);
            }
            ui.add(c, r, 8);
        }
        ui.add(content, c, 12);
    }

    private void pickSubject() {
        final List<String> subs = new ArrayList<>();
        subs.add("General");
        JSONArray ex = st.exams();
        for (int i = 0; i < ex.length(); i++) {
            JSONObject x = ex.optJSONObject(i);
            if (x != null && !subs.contains(x.optString("name"))) subs.add(x.optString("name"));
        }
        subs.add("New subject…");
        new AlertDialog.Builder(this).setTitle("What are you studying?")
                .setItems(subs.toArray(new String[0]), (d, which) -> {
                    if (which == subs.size() - 1) ui.prompt(this, "Subject", "For example Python", "", false, false, s -> {
                        if (!s.isEmpty()) focusSub = s;
                        refresh();
                    });
                    else {
                        focusSub = subs.get(which);
                        refresh();
                    }
                }).show();
    }
}
