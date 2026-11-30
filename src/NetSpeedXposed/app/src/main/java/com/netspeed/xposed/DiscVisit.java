package com.netspeed.xposed;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.Locale;

/** The Done viewpoint visit card: steps to reach it, a sealed letter, then-and-now photos, yearly return, optional shared vow. */
final class DiscVisit {
    private static final String[] DEFAULT_STEPS = {"Clear my debt", "Finish my MCA degree", "Reach the marriage fund",
            "Buy the things on my list", "Get married", "Keep the ring vow"};
    private final DisciplineActivity a;
    private final DiscStore st;
    private final DiscUi ui;

    DiscVisit(DisciplineActivity act) {
        a = act;
        st = act.st;
        ui = act.ui;
    }

    private JSONArray steps() {
        if (st.str("visit_steps", "").isEmpty()) {
            JSONArray s = new JSONArray();
            for (int i = 0; i < DEFAULT_STEPS.length; i++) {
                s.put(DiscStore.o("id", "s" + i, "name", DEFAULT_STEPS[i], "done", false, "t", 0L));
            }
            st.setStr("visit_steps", s.toString());
            return s;
        }
        return st.arr("visit_steps");
    }

    private void saveSteps(JSONArray s) {
        st.setStr("visit_steps", s.toString());
    }

    void build(LinearLayout out) {
        LinearLayout c = ui.card();
        c.addView(ui.bold("Done viewpoint visit", 17, ui.fg));
        ui.add(out, c, 12);

        long when = st.timeOf("done");
        long now = System.currentTimeMillis();
        if (when == 0) {
            ui.add(c, ui.text("Set your visit date. It is your own date, you can change it any time.", 13, ui.sub), 6);
            ui.add(c, ui.button("Set the visit date", true, ui.accent, v -> ui.pickDateTime(a, now + 365L * 86400000L, t -> {
                st.setTimeOf("done", t);
                DiscReminders.scheduleVisit(a);
                a.refresh();
            })), 8);
        } else {
            boolean here = when <= now;
            ui.add(c, ui.bold(here ? "Visit day is here" : DiscUi.daysLeft(when) + " days to go", 26, ui.accent), 6);
            ui.add(c, ui.text("Your date: " + DiscUi.fmtDate(when), 13, ui.sub), 2);
        }

        steps(c);
        letter(c, when);
        thenNow(c);
        yearly(c);
        sharedVow(c);
    }

    // ------------------------------------------------------------ steps

    private void steps(LinearLayout c) {
        JSONArray s = steps();
        int done = 0;
        for (int i = 0; i < s.length(); i++) {
            JSONObject x = s.optJSONObject(i);
            if (x != null && x.optBoolean("done")) done++;
        }
        int total = Math.max(1, s.length());
        ui.add(c, ui.bold("Path to the viewpoint", 15, ui.fg), 16);
        ui.add(c, ui.bar(done * 100 / total, ui.accent), 6);
        ui.add(c, ui.text(done + " of " + s.length() + " steps done", 12, ui.sub), 4);
        for (int i = 0; i < s.length(); i++) {
            final int idx = i;
            final JSONObject x = s.optJSONObject(i);
            if (x == null) continue;
            boolean d = x.optBoolean("done");
            LinearLayout row = ui.hrow();
            row.setPadding(ui.dp(2), ui.dp(8), ui.dp(2), ui.dp(8));
            row.addView(ui.text(d ? "✓" : "○", 20, d ? ui.green : ui.sub), new LinearLayout.LayoutParams(ui.dp(32), -2));
            LinearLayout t = ui.col();
            t.addView(ui.text(x.optString("name"), 15, d ? ui.sub : ui.fg));
            if (d && x.optLong("t") > 0) t.addView(ui.text("Done on " + DiscUi.fmtDate(x.optLong("t")), 12, ui.green));
            row.addView(t);
            row.setOnClickListener(v -> {
                JSONArray cur = steps();
                JSONObject y = cur.optJSONObject(idx);
                if (y == null) return;
                boolean nd = !y.optBoolean("done");
                DiscStore.put(y, "done", nd);
                DiscStore.put(y, "t", nd ? System.currentTimeMillis() : 0L);
                saveSteps(cur);
                a.refresh();
            });
            row.setOnLongClickListener(v -> {
                ui.confirm(a, "Remove \"" + x.optString("name") + "\" from the path?", () -> {
                    JSONArray cur = steps();
                    JSONArray n = new JSONArray();
                    for (int k = 0; k < cur.length(); k++) if (k != idx) n.put(cur.opt(k));
                    saveSteps(n);
                    a.refresh();
                });
                return true;
            });
            ui.add(c, row, 0);
        }
        ui.add(c, ui.text("Tap a step when you finish it. Long-press to remove.", 11, ui.sub), 2);
        ui.add(c, ui.button("Add a step", false, ui.accent, v -> ui.prompt(a, "New step", "For example Buy a bike", "", false, false, t -> {
            if (t.isEmpty()) return;
            JSONArray cur = steps();
            cur.put(DiscStore.o("id", "s" + System.currentTimeMillis(), "name", t, "done", false, "t", 0L));
            saveSteps(cur);
            a.refresh();
        })), 6);
    }

    // ------------------------------------------------------------ sealed letter

    private void letter(LinearLayout c, long when) {
        ui.add(c, ui.bold("Letter to future me", 15, ui.fg), 18);
        String l = st.str("visit_letter", "");
        boolean opened = st.bool("visit_opened", false);
        if (l.isEmpty()) {
            ui.add(c, ui.text("Write it now. It stays sealed until your visit day.", 12, ui.sub), 4);
        } else if (opened) {
            ui.add(c, ui.text(l, 14, ui.fg), 6);
            ui.add(c, ui.text("Written " + DiscUi.fmtDate(st.lng("visit_letter_at", 0)), 12, ui.sub), 4);
        } else {
            ui.add(c, ui.text("Sealed. Written " + DiscUi.fmtDate(st.lng("visit_letter_at", 0)) + ".", 13, ui.sub), 4);
        }
        LinearLayout r = ui.hrow();
        if (!opened) {
            ui.addW(r, ui.button(l.isEmpty() ? "Write the letter" : "Edit letter", false, ui.accent, v ->
                    ui.prompt(a, "Letter to future me", "What I want to tell myself at the viewpoint", st.str("visit_letter", ""), false, true, t -> {
                        if (t.isEmpty()) return;
                        st.setStr("visit_letter", t);
                        st.setLng("visit_letter_at", System.currentTimeMillis());
                        a.refresh();
                    })), 0);
            if (!l.isEmpty()) {
                ui.addW(r, ui.button("Open on the day", false, ui.accent, v -> {
                    long w = st.timeOf("done");
                    if (w == 0 || System.currentTimeMillis() < w) {
                        ui.toast(w == 0 ? "Set your visit date first" : "Sealed until " + DiscUi.fmtDate(w));
                        return;
                    }
                    st.setBool("visit_opened", true);
                    a.refresh();
                }), 8);
            }
        } else {
            ui.addW(r, ui.button("Write a new letter", false, ui.accent, v -> ui.confirm(a,
                    "Seal a new letter? The old one will be removed.", () -> {
                        st.setStr("visit_letter", "");
                        st.setBool("visit_opened", false);
                        a.refresh();
                    })), 0);
        }
        ui.add(c, r, 8);
    }

    // ------------------------------------------------------------ then and now

    private void thenNow(LinearLayout c) {
        ui.add(c, ui.bold("Then and now", 15, ui.fg), 18);
        LinearLayout row = ui.hrow();
        ui.addW(row, photoBox("visit_then", "Then"), 0);
        ui.addW(row, photoBox("visit_now", "Now, same spot"), 8);
        ui.add(c, row, 6);
        final JSONObject then = new DiscMemories(a).find(st.str("visit_then", ""));
        if (then != null && then.optBoolean("loc")) {
            ui.add(c, ui.button("Find the same spot", false, ui.accent, v -> {
                String q = String.format(Locale.US, "%.5f,%.5f", then.optDouble("lat"), then.optDouble("lon"));
                try {
                    a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + q + "?q=" + q)));
                } catch (Throwable t) {
                    ui.toast("No maps app found");
                }
            }), 8);
        } else {
            ui.add(c, ui.text("Pick a photo with a saved place to find the same spot later.", 11, ui.sub), 6);
        }
    }

    private android.view.View photoBox(final String key, String label) {
        LinearLayout b = ui.col();
        String f = st.str(key, "");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, ui.dp(130));
        if (!f.isEmpty() && new File(DiscMemories.dir(a), f).exists()) {
            ImageView iv = new ImageView(a);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(ui.card);
            DiscMemories.loadInto(iv, new File(DiscMemories.dir(a), f), 400);
            b.addView(iv, lp);
        } else {
            TextView t = ui.text("No photo", 13, ui.sub);
            t.setGravity(android.view.Gravity.CENTER);
            t.setBackgroundColor(ui.card);
            b.addView(t, lp);
        }
        b.addView(ui.text(label, 12, ui.sub));
        b.setOnClickListener(v -> pickPhoto(key));
        return b;
    }

    private void pickPhoto(final String key) {
        final List<JSONObject> list = new DiscMemories(a).sorted();
        if (list.isEmpty()) {
            ui.toast("Add photos in Memories first");
            return;
        }
        String[] names = new String[list.size()];
        for (int i = 0; i < names.length; i++) {
            JSONObject r = list.get(i);
            long t = r.optBoolean("tk") ? r.optLong("taken") : r.optLong("added");
            String place = r.optString("place");
            names[i] = DiscUi.fmtDate(t) + (place.isEmpty() ? "" : "  ·  " + place);
        }
        new AlertDialog.Builder(a).setTitle("Choose a photo").setItems(names, (d, i) -> {
            st.setStr(key, list.get(i).optString("f"));
            a.refresh();
        }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------ yearly return and shared vow

    private void yearly(LinearLayout c) {
        ui.add(c, ui.bold("Yearly return", 15, ui.fg), 18);
        boolean on = st.bool("visit_yearly", false);
        ui.add(c, ui.text("A reminder on the same date every year after your first visit, with a note on what changed.", 12, ui.sub), 4);
        ui.add(c, ui.button(on ? "Yearly return: ON" : "Yearly return: OFF", on, ui.accent, v -> {
            st.setBool("visit_yearly", !st.bool("visit_yearly", false));
            DiscReminders.scheduleVisit(a);
            a.refresh();
        }), 6);
        if (on) {
            ui.add(c, ui.button("Add a 'what changed' note", false, ui.accent, v ->
                    ui.prompt(a, "What changed this year", "Things I achieved, things I learned", "", false, true, t -> {
                        if (t.isEmpty()) return;
                        JSONArray n = st.arr("visit_notes");
                        n.put(DiscStore.o("t", System.currentTimeMillis(), "text", t));
                        st.setStr("visit_notes", n.toString());
                        a.refresh();
                    })), 6);
            JSONArray n = st.arr("visit_notes");
            for (int i = n.length() - 1; i >= 0 && i >= n.length() - 3; i--) {
                JSONObject x = n.optJSONObject(i);
                if (x != null) ui.add(c, ui.text(DiscUi.fmtDate(x.optLong("t")) + ": " + x.optString("text"), 12, ui.fg), 6);
            }
        }
    }

    private void sharedVow(LinearLayout c) {
        ui.add(c, ui.bold("Shared vow with partner", 15, ui.fg), 18);
        boolean on = st.bool("visit_vow_on", false);
        ui.add(c, ui.text("Optional. Turn it on after you are married, so you can each write a promise for the place.", 12, ui.sub), 4);
        ui.add(c, ui.button(on ? "Shared vow: ON" : "Shared vow: OFF", on, ui.accent, v -> {
            st.setBool("visit_vow_on", !st.bool("visit_vow_on", false));
            a.refresh();
        }), 6);
        if (on) {
            String mine = st.str("visit_vow_mine", "");
            String hers = st.str("visit_vow_hers", "");
            ui.add(c, ui.text("My promise: " + (mine.isEmpty() ? "not written" : mine), 13, ui.fg), 8);
            ui.add(c, ui.button("Write my promise", false, ui.accent, v ->
                    ui.prompt(a, "My promise for the place", "What I promise", st.str("visit_vow_mine", ""), false, true, t -> {
                        st.setStr("visit_vow_mine", t);
                        a.refresh();
                    })), 4);
            ui.add(c, ui.text("Partner's promise: " + (hers.isEmpty() ? "not written" : hers), 13, ui.fg), 8);
            ui.add(c, ui.button("Let my partner write", false, ui.accent, v ->
                    ui.prompt(a, "Partner's promise or wish", "Their words", st.str("visit_vow_hers", ""), false, true, t -> {
                        st.setStr("visit_vow_hers", t);
                        a.refresh();
                    })), 4);
        }
    }
}
