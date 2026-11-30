package com.netspeed.xposed;

import android.app.AlertDialog;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The Goals tab: life timeline, ring vow, exams, wishlist, marriage fund, spending, parents, letter, weekly review. */
final class DiscGoalsPage {
    private final DisciplineActivity a;
    private final DiscStore st;
    private final DiscUi ui;

    DiscGoalsPage(DisciplineActivity act) {
        a = act;
        st = act.st;
        ui = act.ui;
    }

    private static long num(String s) {
        try {
            return Long.parseLong(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    void build(LinearLayout out) {
        out.addView(ui.bold("Goals", 28, ui.fg));
        ui.add(out, ui.text("What you are working towards. Set your own dates and amounts.", 13, ui.sub), 2);
        timeline(out);
        new DiscVisit(a).build(out);
        vow(out);
        exams(out);
        parents(out);
        fund(out);
        wishlist(out);
        spending(out);
        letter(out);
        review(out);
    }

    private LinearLayout section(LinearLayout out, String title) {
        LinearLayout c = ui.card();
        c.addView(ui.bold(title, 17, ui.fg));
        ui.add(out, c, 12);
        return c;
    }

    // ------------------------------------------------------------ timeline

    private void timeline(LinearLayout out) {
        LinearLayout c = section(out, "Life timeline");
        JSONArray t = st.timeline();
        List<JSONObject> l = new ArrayList<>();
        for (int i = 0; i < t.length(); i++) {
            JSONObject x = t.optJSONObject(i);
            if (x != null) l.add(x);
        }
        Collections.sort(l, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject p, JSONObject q) {
                long a1 = p.optLong("t") == 0 ? Long.MAX_VALUE : p.optLong("t");
                long b1 = q.optLong("t") == 0 ? Long.MAX_VALUE : q.optLong("t");
                return Long.compare(a1, b1);
            }
        });
        for (final JSONObject x : l) {
            final String id = x.optString("id");
            long tm = x.optLong("t");
            LinearLayout row = ui.col();
            row.setPadding(0, ui.dp(8), 0, ui.dp(8));
            row.addView(ui.text(x.optString("name"), 15, ui.fg));
            String s;
            int col = ui.sub;
            if (tm == 0) s = "Tap to set a date";
            else if (tm <= System.currentTimeMillis()) {
                s = UiDone(tm);
                col = ui.green;
            } else s = DiscUi.fmtDate(tm) + "  ·  " + DiscUi.daysLeft(tm) + " days";
            row.addView(ui.text(s, 13, col));
            row.setOnClickListener(v -> ui.pickDateTime(a, x.optLong("t"), tt -> {
                st.setTimeOf(id, tt);
                if (id.equals("done")) DiscReminders.scheduleVisit(a);
                a.refresh();
            }));
            row.setOnLongClickListener(v -> {
                boolean builtin = id.equals("done") || id.equals("wedding") || id.equals("degree") || id.equals("vow");
                if (builtin) {
                    ui.confirm(a, "Clear the date for " + x.optString("name") + "?", () -> {
                        st.setTimeOf(id, 0);
                        a.refresh();
                    });
                } else {
                    ui.confirm(a, "Remove " + x.optString("name") + "?", () -> {
                        st.removeTimeline(id);
                        a.refresh();
                    });
                }
                return true;
            });
            ui.add(c, row, 0);
        }
        ui.add(c, ui.text("Long-press a goal to clear or remove it.", 12, ui.sub), 4);
        ui.add(c, ui.button("Add a goal", false, ui.accent, v -> ui.prompt(a, "New goal", "For example M.Tech admission", "", false, false, s -> {
            if (!s.isEmpty()) {
                st.addTimeline(s);
                a.refresh();
            }
        })), 8);
    }

    private static String UiDone(long tm) {
        return "Reached on " + DiscUi.fmtDate(tm);
    }

    // ------------------------------------------------------------ ring vow

    private void vow(LinearLayout out) {
        LinearLayout c = section(out, "Ring vow, this week");
        ui.add(c, ui.text("Tick each one you kept this week.", 13, ui.sub), 2);
        final String wk = DiscStore.weekKey(System.currentTimeMillis());
        Set<Integer> ticks = st.vowTicks(wk);
        for (int i = 0; i < DiscStore.VOW.length; i++) {
            final int idx = i;
            boolean on = ticks.contains(i);
            LinearLayout row = ui.hrow();
            row.setPadding(ui.dp(2), ui.dp(8), ui.dp(2), ui.dp(8));
            TextView ic = ui.text(on ? "✓" : "○", 20, on ? ui.green : ui.sub);
            row.addView(ic, new LinearLayout.LayoutParams(ui.dp(32), -2));
            row.addView(ui.text(DiscStore.VOW[i], 15, ui.fg));
            row.setOnClickListener(v -> {
                st.toggleVow(wk, idx);
                a.refresh();
            });
            ui.add(c, row, 0);
        }
        ui.add(c, ui.text(ticks.size() + " of " + DiscStore.VOW.length + " kept this week", 12, ui.accent), 4);
    }

    // ------------------------------------------------------------ exams

    private void exams(LinearLayout out) {
        LinearLayout c = section(out, "Exams and study");
        JSONArray ex = st.exams();
        int w = st.studyLastDays(7);
        ui.add(c, ui.text("Studied " + w / 60 + " h " + w % 60 + " m in the last 7 days  ·  " + st.studyTotalMin() / 60 + " h in total", 13, ui.sub), 2);
        if (ex.length() == 0) ui.add(c, ui.text("No exams added. Add one to see a countdown and a daily target.", 14, ui.fg), 8);
        for (int i = 0; i < ex.length(); i++) {
            final JSONObject x = ex.optJSONObject(i);
            if (x == null) continue;
            long tm = x.optLong("t");
            LinearLayout row = ui.col();
            row.setPadding(0, ui.dp(8), 0, ui.dp(8));
            row.addView(ui.text(x.optString("name"), 15, ui.fg));
            String s = tm <= System.currentTimeMillis() ? "Date passed: " + DiscUi.fmtDate(tm)
                    : DiscUi.fmtDate(tm) + "  ·  " + DiscUi.daysLeft(tm) + " days  ·  " + String.format(Locale.US, "%.1f", x.optDouble("hrs")) + " h a day";
            row.addView(ui.text(s, 13, ui.sub));
            row.setOnLongClickListener(v -> {
                ui.confirm(a, "Remove " + x.optString("name") + "?", () -> {
                    st.removeExam(x.optString("id"));
                    a.refresh();
                });
                return true;
            });
            ui.add(c, row, 0);
        }
        ui.add(c, ui.button("Add an exam", false, ui.accent, v -> ui.prompt(a, "Exam name", "For example Python", "", false, false, name -> {
            if (name.isEmpty()) return;
            ui.pickDateTime(a, 0, tm -> ui.prompt(a, "Study hours a day", "For example 2", "2", true, false, hs -> {
                double hrs = num(hs);
                st.addExam(name, tm, hrs == 0 ? 2 : hrs);
                a.refresh();
            }));
        })), 8);
    }

    // ------------------------------------------------------------ parents

    private void parents(LinearLayout out) {
        LinearLayout c = section(out, "Parents");
        long last = st.parentsLast();
        String s = last == 0 ? "No call or visit logged yet." : "Last call or visit: " + ((System.currentTimeMillis() - last) / DiscStore.DAY) + " days ago";
        ui.add(c, ui.text(s, 14, ui.fg), 4);
        ui.add(c, ui.text(st.parentsLastDays(30) + " times in the last 30 days", 12, ui.sub), 2);
        LinearLayout b = ui.hrow();
        ui.addW(b, ui.button("I called", true, ui.accent, v -> {
            st.logParents("call");
            a.refresh();
        }), 0);
        ui.addW(b, ui.button("I visited", false, ui.accent, v -> {
            st.logParents("visit");
            a.refresh();
        }), 10);
        ui.add(c, b, 10);

        ui.add(c, ui.text("What I will tell them about my plan", 12, ui.sub), 14);
        String plan = st.str("parents_plan", "");
        c.addView(ui.text(plan.isEmpty() ? "Not written yet" : plan, 14, plan.isEmpty() ? ui.sub : ui.fg));
        ui.add(c, ui.button("Edit plan", false, ui.accent, v -> ui.prompt(a, "My plan for my parents",
                "Degree, job, debts, marriage timeline", st.str("parents_plan", ""), false, true, t -> {
                    st.setStr("parents_plan", t);
                    a.refresh();
                })), 6);
        ui.add(c, ui.text("What they expect from me", 12, ui.sub), 12);
        String notes = st.str("parents_notes", "");
        c.addView(ui.text(notes.isEmpty() ? "Not written yet" : notes, 14, notes.isEmpty() ? ui.sub : ui.fg));
        ui.add(c, ui.button("Edit notes", false, ui.accent, v -> ui.prompt(a, "What they expect", "Write it honestly",
                st.str("parents_notes", ""), false, true, t -> {
                    st.setStr("parents_notes", t);
                    a.refresh();
                })), 6);
    }

    void parentsDialog() {
        new AlertDialog.Builder(a).setTitle("Your parents")
                .setItems(new String[]{"I called them", "I visited them"}, (d, w) -> {
                    st.logParents(w == 0 ? "call" : "visit");
                    ui.toast("Good. They will be glad to hear from you.");
                    a.refresh();
                }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------ marriage fund

    private void fund(LinearLayout out) {
        LinearLayout c = section(out, "Marriage fund");
        long saved = st.fundSaved(), target = st.fundTarget(), monthly = st.fundMonthly();
        ui.add(c, ui.bold(DiscUi.money(saved) + (target > 0 ? " of " + DiscUi.money(target) : ""), 22, ui.fg), 4);
        if (target > 0) {
            ui.add(c, ui.bar((int) Math.min(100, saved * 100 / target), ui.accent), 8);
            long wed = st.timeOf("wedding");
            long left = Math.max(0, target - saved);
            if (wed > System.currentTimeMillis() && left > 0) {
                double months = Math.max(1, (wed - System.currentTimeMillis()) / (30.4 * DiscStore.DAY));
                ui.add(c, ui.text("To reach the target by the wedding, save about " + DiscUi.money(Math.round(left / months)) + " a month.", 13, ui.sub), 6);
            } else if (left == 0) ui.add(c, ui.text("Target reached.", 13, ui.green), 6);
            else ui.add(c, ui.text("Set the marriage date in the timeline to see a monthly need.", 12, ui.sub), 6);
        }
        if (monthly > 0) ui.add(c, ui.text("Your monthly goal: " + DiscUi.money(monthly) + "  ·  added in the last 30 days: " + DiscUi.money(st.fundAddedLast(30)), 13, ui.sub), 4);
        LinearLayout b = ui.hrow();
        ui.addW(b, ui.button("Add savings", true, ui.accent, v -> ui.prompt(a, "Amount saved", "In rupees", "", true, false, s -> {
            long n = num(s);
            if (n > 0) {
                st.addFund(n);
                a.refresh();
            }
        })), 0);
        ui.addW(b, ui.button("Set target", false, ui.accent, v -> ui.prompt(a, "Marriage fund target", "In rupees", target > 0 ? String.valueOf(target) : "", true, false, s -> {
            st.setLng("fund_target", num(s));
            ui.prompt(a, "Monthly saving goal", "In rupees", monthly > 0 ? String.valueOf(monthly) : "", true, false, m -> {
                st.setLng("fund_monthly", num(m));
                a.refresh();
            });
        })), 10);
        ui.add(c, b, 10);
    }

    // ------------------------------------------------------------ wishlist

    private void wishlist(LinearLayout out) {
        LinearLayout c = section(out, "Things to buy");
        JSONArray w = st.wishlist();
        List<JSONObject> l = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < w.length(); i++) {
            JSONObject x = w.optJSONObject(i);
            if (x != null && !x.optBoolean("bought")) {
                l.add(x);
                total += x.optLong("price");
            }
        }
        Collections.sort(l, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject p, JSONObject q) {
                return Integer.compare(p.optInt("prio", 2), q.optInt("prio", 2));
            }
        });
        if (l.isEmpty()) ui.add(c, ui.text("Nothing on the list. Add what you want to buy and wait 7 days before you do.", 14, ui.fg), 6);
        else ui.add(c, ui.text(l.size() + " items  ·  " + DiscUi.money(total) + " in total", 13, ui.sub), 2);
        for (final JSONObject x : l) {
            LinearLayout row = ui.col();
            row.setPadding(0, ui.dp(8), 0, ui.dp(8));
            LinearLayout top = ui.hrow();
            top.addView(ui.text(x.optString("name"), 15, ui.fg), new LinearLayout.LayoutParams(0, -2, 1f));
            top.addView(ui.bold(DiscUi.money(x.optLong("price")), 15, ui.fg));
            row.addView(top);
            long wait = x.optLong("added") + 7 * DiscStore.DAY - System.currentTimeMillis();
            String prio = x.optInt("prio", 2) == 1 ? "high priority" : x.optInt("prio", 2) == 3 ? "low priority" : "medium priority";
            String s = prio + (wait > 0 ? "  ·  wait " + (wait / DiscStore.DAY + 1) + " more days" : "  ·  wait is over")
                    + (x.optString("note").isEmpty() ? "" : "\n" + x.optString("note"));
            row.addView(ui.text(s, 12, wait > 0 ? ui.sub : ui.accent));
            row.setOnClickListener(v -> wishActions(x));
            ui.add(c, row, 0);
        }
        ui.add(c, ui.button("Add an item", false, ui.accent, v -> wishDialog(null)), 8);
    }

    private void wishActions(final JSONObject x) {
        new AlertDialog.Builder(a).setTitle(x.optString("name"))
                .setItems(new String[]{"Mark as bought", "Edit", "Delete"}, (d, which) -> {
                    if (which == 0) {
                        DiscStore.put(x, "bought", true);
                        saveWish(x);
                        st.addSpend(x.optLong("price"), x.optString("name"));
                        a.refresh();
                    } else if (which == 1) wishDialog(x);
                    else ui.confirm(a, "Delete this item?", () -> {
                        JSONArray w = st.wishlist();
                        JSONArray b = new JSONArray();
                        for (int i = 0; i < w.length(); i++) {
                            JSONObject y = w.optJSONObject(i);
                            if (y != null && !x.optString("id").equals(y.optString("id"))) b.put(y);
                        }
                        st.saveWishlist(b);
                        a.refresh();
                    });
                }).show();
    }

    private void saveWish(JSONObject x) {
        JSONArray w = st.wishlist();
        for (int i = 0; i < w.length(); i++) {
            JSONObject y = w.optJSONObject(i);
            if (y != null && x.optString("id").equals(y.optString("id"))) {
                try {
                    w.put(i, x);
                } catch (Exception ignored) {
                }
            }
        }
        st.saveWishlist(w);
    }

    private void wishDialog(final JSONObject old) {
        LinearLayout col = ui.col();
        col.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        final EditText name = ui.input("What do you want to buy?", old == null ? "" : old.optString("name"), false, false);
        final EditText price = ui.input("Price in rupees", old == null || old.optLong("price") == 0 ? "" : String.valueOf(old.optLong("price")), true, false);
        final EditText note = ui.input("Buy after (for example exams done)", old == null ? "" : old.optString("note"), false, false);
        col.addView(name);
        col.addView(price);
        col.addView(note);
        col.addView(ui.text("Priority", 12, ui.sub));
        final RadioGroup rg = new RadioGroup(a);
        rg.setOrientation(RadioGroup.HORIZONTAL);
        String[] pn = {"High", "Medium", "Low"};
        for (int i = 0; i < 3; i++) {
            RadioButton rb = new RadioButton(a);
            rb.setId(200 + i + 1);
            rb.setText(pn[i]);
            rb.setTextColor(ui.fg);
            rg.addView(rb);
        }
        rg.check(200 + (old == null ? 2 : old.optInt("prio", 2)));
        col.addView(rg);
        ScrollView sv = new ScrollView(a);
        sv.addView(col);
        new AlertDialog.Builder(a).setTitle(old == null ? "New item" : "Edit item").setView(sv)
                .setPositiveButton("Save", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty()) {
                        ui.toast("Enter a name");
                        return;
                    }
                    int pr = rg.getCheckedRadioButtonId() - 200;
                    if (old == null) st.addWish(n, num(price.getText().toString()), pr, note.getText().toString().trim());
                    else {
                        DiscStore.put(old, "name", n);
                        DiscStore.put(old, "price", num(price.getText().toString()));
                        DiscStore.put(old, "prio", pr);
                        DiscStore.put(old, "note", note.getText().toString().trim());
                        saveWish(old);
                    }
                    a.refresh();
                }).setNegativeButton("Cancel", null).show();
    }

    // ------------------------------------------------------------ spending

    private void spending(LinearLayout out) {
        LinearLayout c = section(out, "Spending this month");
        long spent = st.monthSpent(System.currentTimeMillis());
        long budget = st.lng("budget", 0);
        ui.add(c, ui.bold(DiscUi.money(spent) + (budget > 0 ? " of " + DiscUi.money(budget) : ""), 22, spent > budget && budget > 0 ? ui.red : ui.fg), 4);
        if (budget > 0) ui.add(c, ui.bar((int) Math.min(100, spent * 100 / budget), spent > budget ? ui.red : ui.accent), 8);
        JSONArray sp = st.spending();
        int shown = 0;
        for (int i = sp.length() - 1; i >= 0 && shown < 5; i--, shown++) {
            final int idx = i;
            JSONObject x = sp.optJSONObject(i);
            if (x == null) continue;
            LinearLayout row = ui.hrow();
            row.setPadding(0, ui.dp(6), 0, ui.dp(6));
            row.addView(ui.text(DiscUi.fmtDate(x.optLong("t")) + "  " + x.optString("note"), 13, ui.sub), new LinearLayout.LayoutParams(0, -2, 1f));
            row.addView(ui.text(DiscUi.money(x.optLong("amt")), 13, ui.fg));
            row.setOnLongClickListener(v -> {
                ui.confirm(a, "Delete this entry?", () -> {
                    st.removeAt("spend", idx);
                    a.refresh();
                });
                return true;
            });
            ui.add(c, row, 0);
        }
        LinearLayout b = ui.hrow();
        ui.addW(b, ui.button("Add spending", true, ui.accent, v -> ui.prompt(a, "Amount spent", "In rupees", "", true, false, s -> {
            final long n = num(s);
            if (n <= 0) return;
            ui.prompt(a, "What was it for?", "For example petrol", "", false, false, note -> {
                st.addSpend(n, note);
                a.refresh();
            });
        })), 0);
        ui.addW(b, ui.button("Set budget", false, ui.accent, v -> ui.prompt(a, "Monthly budget", "In rupees", budget > 0 ? String.valueOf(budget) : "", true, false, s -> {
            st.setLng("budget", num(s));
            a.refresh();
        })), 10);
        ui.add(c, b, 10);
    }

    // ------------------------------------------------------------ letter

    private void letter(LinearLayout out) {
        LinearLayout c = section(out, "Letter to my future self");
        ui.add(c, ui.text("Write it while you are strong. It is shown when you press the urge button or slip.", 12, ui.sub), 2);
        String l = st.str("letter", "");
        ui.add(c, ui.text(l.isEmpty() ? "Not written yet" : l, 14, l.isEmpty() ? ui.sub : ui.fg), 8);
        ui.add(c, ui.button(l.isEmpty() ? "Write the letter" : "Edit the letter", false, ui.accent, v -> ui.prompt(a, "Letter to myself",
                "Why I am doing this, and what I will become", st.str("letter", ""), false, true, t -> {
                    st.setStr("letter", t);
                    a.refresh();
                })), 8);
    }

    // ------------------------------------------------------------ weekly review

    private void review(LinearLayout out) {
        LinearLayout c = section(out, "Weekly review");
        JSONArray r = st.reviews();
        if (r.length() > 0) {
            JSONObject last = r.optJSONObject(r.length() - 1);
            if (last != null)
                ui.add(c, ui.text("Last review " + DiscUi.fmtDate(last.optLong("t")) + (last.optString("fix").isEmpty() ? "" : "\nTo fix: " + last.optString("fix")), 13, ui.sub), 4);
        } else ui.add(c, ui.text("Every Sunday night, look back at the week and pick one thing to fix.", 13, ui.sub), 4);
        ui.add(c, ui.button("Start this week's review", true, ui.accent, v -> reviewDialog()), 10);
    }

    void reviewDialog() {
        long now = System.currentTimeMillis();
        long since = now - 7 * DiscStore.DAY;
        int sc = 0;
        for (int i = 0; i < 7; i++) sc += st.score(now - i * DiscStore.DAY);
        int slips = 0, urges = 0, resisted = 0;
        JSONArray sl = st.slips();
        for (int i = 0; i < sl.length(); i++) {
            JSONObject x = sl.optJSONObject(i);
            if (x != null && x.optLong("t") > since) slips++;
        }
        JSONArray ur = st.urges();
        for (int i = 0; i < ur.length(); i++) {
            JSONObject x = ur.optJSONObject(i);
            if (x != null && x.optLong("t") > since) {
                urges++;
                if (x.optBoolean("res")) resisted++;
            }
        }
        int study = st.studyLastDays(7);
        String sum = "Average daily score: " + sc / 7 + " / 100\n"
                + "Slips: " + slips + "\n"
                + "Urges: " + urges + " (" + resisted + " resisted)\n"
                + "Study: " + study / 60 + " h " + study % 60 + " m\n"
                + "Saved for marriage: " + DiscUi.money(st.fundAddedLast(7)) + "\n"
                + "Calls or visits to parents: " + st.parentsLastDays(7) + "\n"
                + "Vow items kept: " + st.vowTicks(DiscStore.weekKey(now)).size() + " of " + DiscStore.VOW.length;
        final String summary = sum;
        LinearLayout col = ui.col();
        col.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        TextView tv = ui.text(summary, 14, ui.fg);
        tv.setGravity(Gravity.START);
        col.addView(tv);
        final EditText fix = ui.input("One thing to fix next week", "", false, false);
        ui.add(col, fix, 12);
        ScrollView sv = new ScrollView(a);
        sv.addView(col);
        new AlertDialog.Builder(a).setTitle("This week").setView(sv)
                .setPositiveButton("Save review", (d, w) -> {
                    st.addReview(fix.getText().toString().trim(), summary);
                    ui.toast("Review saved");
                    a.refresh();
                }).setNegativeButton("Close", null).show();
    }
}
