package com.netspeed.xposed;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** All Discipline data in one private preferences file. It never leaves the phone unless you export it. */
public final class DiscStore {
    public static final long DAY = 86400000L;
    public static final int[] MILES = {1, 3, 7, 14, 21, 30, 60, 90, 180, 365};
    public static final String[] VOW = {"Pass my degree", "Respect my parents", "Be loyal to my fiancee",
            "Work hard and smart", "Never lie", "No junk food"};
    public static final String[] TRIGGERS = {"Late at night", "Bored", "Stress", "Phone or videos", "Alone", "Tired", "Other"};

    private final Context ctx;
    private final SharedPreferences sp;

    public DiscStore(Context c) {
        ctx = c.getApplicationContext();
        sp = ctx.getSharedPreferences("discipline", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ helpers

    public static String day(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ms));
    }

    public static String today() {
        return day(System.currentTimeMillis());
    }

    public static String weekKey(long ms) {
        Calendar c = Calendar.getInstance();
        c.setFirstDayOfWeek(Calendar.MONDAY);
        c.setMinimalDaysInFirstWeek(4);
        c.setTimeInMillis(ms);
        return c.getWeekYear() + "-W" + c.get(Calendar.WEEK_OF_YEAR);
    }

    public static int nextMilestone(int days) {
        for (int m : MILES) if (days < m) return m;
        return ((days / 365) + 1) * 365;
    }

    static JSONObject o(Object... kv) {
        JSONObject j = new JSONObject();
        try {
            for (int i = 0; i + 1 < kv.length; i += 2) j.put((String) kv[i], kv[i + 1]);
        } catch (JSONException ignored) {
        }
        return j;
    }

    static void put(JSONObject j, String k, Object v) {
        try {
            j.put(k, v);
        } catch (JSONException ignored) {
        }
    }

    JSONArray arr(String k) {
        try {
            return new JSONArray(sp.getString(k, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    void putArr(String k, JSONArray a) {
        sp.edit().putString(k, a.toString()).apply();
    }

    JSONObject obj(String k) {
        try {
            return new JSONObject(sp.getString(k, "{}"));
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    void putObj(String k, JSONObject j) {
        sp.edit().putString(k, j.toString()).apply();
    }

    public String str(String k, String d) {
        return sp.getString(k, d);
    }

    public void setStr(String k, String v) {
        sp.edit().putString(k, v).apply();
    }

    public long lng(String k, long d) {
        return sp.getLong(k, d);
    }

    public void setLng(String k, long v) {
        sp.edit().putLong(k, v).apply();
    }

    public boolean bool(String k, boolean d) {
        return sp.getBoolean(k, d);
    }

    public void setBool(String k, boolean v) {
        sp.edit().putBoolean(k, v).apply();
    }

    private static String newId() {
        return Long.toString(System.nanoTime(), 36);
    }

    // ------------------------------------------------------------ streak, slips, urges

    public long streakStart() {
        long t = sp.getLong("streak_start", 0);
        if (t == 0) {
            t = System.currentTimeMillis();
            sp.edit().putLong("streak_start", t).apply();
        }
        return t;
    }

    public void setStreakStart(long t) {
        sp.edit().putLong("streak_start", t).apply();
    }

    public long bestMs() {
        return Math.max(sp.getLong("best_ms", 0), System.currentTimeMillis() - streakStart());
    }

    public int streakDays() {
        return (int) ((System.currentTimeMillis() - streakStart()) / DAY);
    }

    public int bestDays() {
        return (int) (bestMs() / DAY);
    }

    public void slip(String trigger, String note) {
        long now = System.currentTimeMillis();
        long cur = now - streakStart();
        if (cur > sp.getLong("best_ms", 0)) sp.edit().putLong("best_ms", cur).apply();
        JSONArray a = arr("slips");
        a.put(o("t", now, "trig", trigger, "note", note, "len", cur));
        putArr("slips", a);
        sp.edit().putLong("streak_start", now).apply();
    }

    public JSONArray slips() {
        return arr("slips");
    }

    public boolean slippedWithin(long ms) {
        JSONArray a = slips();
        long now = System.currentTimeMillis();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && now - x.optLong("t") < ms) return true;
        }
        return false;
    }

    public boolean slippedOn(String d) {
        JSONArray a = slips();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && day(x.optLong("t")).equals(d)) return true;
        }
        return false;
    }

    public void logUrge(boolean resisted, String trigger) {
        JSONArray a = arr("urges");
        a.put(o("t", System.currentTimeMillis(), "res", resisted, "trig", trigger));
        putArr("urges", a);
    }

    /** Removes entry idx from a stored list. */
    public void removeAt(String key, int idx) {
        JSONArray a = arr(key);
        JSONArray b = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (i != idx) b.put(a.opt(i));
        putArr(key, b);
    }

    public JSONArray urges() {
        return arr("urges");
    }

    public int urgesResisted() {
        JSONArray a = urges();
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && x.optBoolean("res")) n++;
        }
        return n;
    }

    // ------------------------------------------------------------ daily tasks

    private static JSONObject task(String id, String title, int h, int m, int days, boolean core, String act) {
        return o("id", id, "title", title, "h", h, "m", m, "days", days, "core", core, "on", true, "act", act);
    }

    public JSONArray tasks() {
        if (sp.getString("tasks", null) == null) {
            JSONArray a = new JSONArray();
            a.put(task("pledge", "Morning pledge", 6, 0, 127, true, "pledge"));
            a.put(task("jog", "Jog in the park", 6, 15, 127, false, ""));
            a.put(task("study", "Study block", 20, 0, 127, false, ""));
            a.put(task("marathi", "Marathi practice (15 min)", 21, 0, 127, false, ""));
            a.put(task("parents", "Call or visit your parents", 10, 0, 1, false, "parents"));
            a.put(task("review", "Weekly review", 21, 30, 1, false, "review"));
            a.put(task("reflect", "Night reflection", 22, 0, 127, true, "reflect"));
            a.put(task("phone", "Phone away, lights off", 22, 30, 127, true, ""));
            putArr("tasks", a);
            return a;
        }
        return arr("tasks");
    }

    public void saveTasks(JSONArray a) {
        putArr("tasks", a);
    }

    public JSONObject taskById(String id) {
        JSONArray a = tasks();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && id.equals(x.optString("id"))) return x;
        }
        return null;
    }

    public void upsertTask(JSONObject t) {
        JSONArray a = tasks();
        String id = t.optString("id");
        boolean found = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && id.equals(x.optString("id"))) {
                try {
                    a.put(i, t);
                } catch (JSONException ignored) {
                }
                found = true;
            }
        }
        if (!found) a.put(t);
        saveTasks(a);
    }

    public void deleteTask(String id) {
        JSONArray a = tasks();
        JSONArray b = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && !id.equals(x.optString("id"))) b.put(x);
        }
        saveTasks(b);
    }

    public static JSONObject newTask(String title, int h, int m) {
        return task(newId(), title, h, m, 127, false, "");
    }

    public boolean requiredOn(JSONObject t, long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        int wd = c.get(Calendar.DAY_OF_WEEK) - 1;
        boolean dayOk = ((t.optInt("days", 127) >> wd) & 1) == 1;
        return t.optBoolean("on", true) && dayOk && (!delivery(day(ms)) || t.optBoolean("core"));
    }

    public Set<String> done(String d) {
        Set<String> s = new HashSet<>();
        JSONArray a = arr("done_" + d);
        for (int i = 0; i < a.length(); i++) s.add(a.optString(i));
        return s;
    }

    public boolean isDoneToday(String id) {
        return done(today()).contains(id);
    }

    public void setDone(String id, boolean v) {
        String d = today();
        Set<String> s = done(d);
        if (v) s.add(id);
        else s.remove(id);
        putArr("done_" + d, new JSONArray(s));
    }

    public void completeAction(String act) {
        JSONArray a = tasks();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && act.equals(x.optString("act"))) setDone(x.optString("id"), true);
        }
    }

    public boolean delivery(String d) {
        return sp.getBoolean("delivery_" + d, false);
    }

    public void setDelivery(boolean v) {
        sp.edit().putBoolean("delivery_" + today(), v).apply();
    }

    /** {done, required} for a day. */
    public int[] progress(long ms) {
        Set<String> dn = done(day(ms));
        JSONArray t = tasks();
        int r = 0, k = 0;
        for (int i = 0; i < t.length(); i++) {
            JSONObject x = t.optJSONObject(i);
            if (x == null || !requiredOn(x, ms)) continue;
            r++;
            if (dn.contains(x.optString("id"))) k++;
        }
        return new int[]{k, r};
    }

    public int score(long ms) {
        int[] p = progress(ms);
        int s = p[1] == 0 ? 100 : p[0] * 100 / p[1];
        if (slippedOn(day(ms))) s = Math.max(0, s - 25);
        return s;
    }

    public int pledgeStreak() {
        int n = 0;
        long t = System.currentTimeMillis();
        for (int i = 0; i < 400; i++) {
            JSONObject p = taskById("pledge");
            String id = p == null ? "pledge" : p.optString("id");
            if (done(day(t - i * DAY)).contains(id)) n++;
            else if (i > 0) break;
        }
        return n;
    }

    public int countDone(String id, int lastDays) {
        int n = 0;
        long t = System.currentTimeMillis();
        for (int i = 0; i < lastDays; i++) if (done(day(t - i * DAY)).contains(id)) n++;
        return n;
    }

    // ------------------------------------------------------------ reflections, body log, sleep

    public void addReflection(int mood, String win, String fix) {
        JSONArray a = arr("reflections");
        a.put(o("t", System.currentTimeMillis(), "mood", mood, "win", win, "fix", fix));
        putArr("reflections", a);
        completeAction("reflect");
    }

    public JSONArray reflections() {
        return arr("reflections");
    }

    public int water(String d) {
        return obj("log_" + d).optInt("water", 0);
    }

    public void setWater(int n) {
        JSONObject j = obj("log_" + today());
        put(j, "water", Math.max(0, n));
        putObj("log_" + today(), j);
    }

    public boolean junk(String d) {
        return obj("log_" + d).optBoolean("junk", false);
    }

    public void setJunk(boolean b) {
        JSONObject j = obj("log_" + today());
        put(j, "junk", b);
        putObj("log_" + today(), j);
    }

    public void bedNow() {
        sp.edit().putLong("bed_ts", System.currentTimeMillis()).apply();
        setDone("phone", true);
    }

    public long bedTs() {
        return sp.getLong("bed_ts", 0);
    }

    /** Hours slept, or -1 when no bedtime was logged. */
    public double wakeNow() {
        long bed = sp.getLong("bed_ts", 0);
        long now = System.currentTimeMillis();
        if (bed == 0 || now - bed > 20 * 3600000L || now < bed) {
            sp.edit().remove("bed_ts").apply();
            return -1;
        }
        double h = (now - bed) / 3600000.0;
        JSONArray a = arr("sleep");
        a.put(o("t", now, "h", h));
        putArr("sleep", a);
        sp.edit().remove("bed_ts").apply();
        return h;
    }

    public double avgSleep(int lastDays) {
        JSONArray a = arr("sleep");
        long cut = System.currentTimeMillis() - lastDays * DAY;
        double sum = 0;
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && x.optLong("t") > cut) {
                sum += x.optDouble("h");
                n++;
            }
        }
        return n == 0 ? -1 : sum / n;
    }

    // ------------------------------------------------------------ study and focus

    public void addStudy(String subject, int minutes) {
        JSONArray a = arr("study");
        a.put(o("t", System.currentTimeMillis(), "sub", subject, "min", minutes));
        putArr("study", a);
    }

    public int studyMin(String d) {
        JSONArray a = arr("study");
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && day(x.optLong("t")).equals(d)) n += x.optInt("min");
        }
        return n;
    }

    public int studyTotalMin() {
        JSONArray a = arr("study");
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null) n += x.optInt("min");
        }
        return n;
    }

    public int studyLastDays(int days) {
        JSONArray a = arr("study");
        long cut = System.currentTimeMillis() - days * DAY;
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && x.optLong("t") > cut) n += x.optInt("min");
        }
        return n;
    }

    public void startFocus(String sub, int min) {
        sp.edit().putLong("focus_end", System.currentTimeMillis() + min * 60000L).putString("focus_sub", sub)
                .putLong("focus_min", min).apply();
    }

    public long focusEnd() {
        return sp.getLong("focus_end", 0);
    }

    public String focusSub() {
        return sp.getString("focus_sub", "General");
    }

    public void cancelFocus() {
        sp.edit().remove("focus_end").apply();
    }

    /** Logs the block when its time is up. Returns true when one was logged. */
    public boolean finishFocus() {
        long end = sp.getLong("focus_end", 0);
        if (end == 0 || System.currentTimeMillis() < end) return false;
        addStudy(sp.getString("focus_sub", "General"), (int) sp.getLong("focus_min", 25));
        sp.edit().remove("focus_end").apply();
        return true;
    }

    // ------------------------------------------------------------ goals, timeline, exams, vow

    public JSONArray timeline() {
        if (sp.getString("timeline", null) == null) {
            JSONArray a = new JSONArray();
            a.put(o("id", "done", "name", "Done (Maval) viewpoint visit", "t", 0L));
            a.put(o("id", "wedding", "name", "Marriage", "t", 0L));
            a.put(o("id", "degree", "name", "Degree complete", "t", 0L));
            a.put(o("id", "vow", "name", "Ring vow complete", "t", 0L));
            putArr("timeline", a);
            return a;
        }
        return arr("timeline");
    }

    public long timeOf(String id) {
        JSONArray a = timeline();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && id.equals(x.optString("id"))) return x.optLong("t");
        }
        return 0;
    }

    public void setTimeOf(String id, long t) {
        JSONArray a = timeline();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && id.equals(x.optString("id"))) put(x, "t", t);
        }
        putArr("timeline", a);
    }

    public void addTimeline(String name) {
        JSONArray a = timeline();
        a.put(o("id", newId(), "name", name, "t", 0L));
        putArr("timeline", a);
    }

    public void removeTimeline(String id) {
        JSONArray a = timeline();
        JSONArray b = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && !id.equals(x.optString("id"))) b.put(x);
        }
        putArr("timeline", b);
    }

    public JSONArray exams() {
        return arr("exams");
    }

    public void addExam(String name, long t, double hours) {
        JSONArray a = exams();
        a.put(o("id", newId(), "name", name, "t", t, "hrs", hours));
        putArr("exams", a);
    }

    public void removeExam(String id) {
        JSONArray a = exams();
        JSONArray b = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && !id.equals(x.optString("id"))) b.put(x);
        }
        putArr("exams", b);
    }

    public Set<Integer> vowTicks(String week) {
        Set<Integer> s = new HashSet<>();
        JSONArray a = arr("vow_" + week);
        for (int i = 0; i < a.length(); i++) s.add(a.optInt(i));
        return s;
    }

    public void toggleVow(String week, int idx) {
        Set<Integer> s = vowTicks(week);
        if (!s.remove(idx)) s.add(idx);
        putArr("vow_" + week, new JSONArray(s));
    }

    // ------------------------------------------------------------ wishlist, fund, spending

    public JSONArray wishlist() {
        return arr("wishlist");
    }

    public void saveWishlist(JSONArray a) {
        putArr("wishlist", a);
    }

    public void addWish(String name, long price, int prio, String note) {
        JSONArray a = wishlist();
        a.put(o("id", newId(), "name", name, "price", price, "prio", prio, "note", note,
                "added", System.currentTimeMillis(), "bought", false));
        saveWishlist(a);
    }

    public long fundTarget() {
        return sp.getLong("fund_target", 0);
    }

    public long fundMonthly() {
        return sp.getLong("fund_monthly", 0);
    }

    public JSONArray fundEntries() {
        return arr("fund");
    }

    public long fundSaved() {
        JSONArray a = fundEntries();
        long n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null) n += x.optLong("amt");
        }
        return n;
    }

    public void addFund(long amt) {
        JSONArray a = fundEntries();
        a.put(o("t", System.currentTimeMillis(), "amt", amt));
        putArr("fund", a);
    }

    public JSONArray spending() {
        return arr("spend");
    }

    public void addSpend(long amt, String note) {
        JSONArray a = spending();
        a.put(o("t", System.currentTimeMillis(), "amt", amt, "note", note));
        putArr("spend", a);
    }

    public long monthSpent(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        int y = c.get(Calendar.YEAR), m = c.get(Calendar.MONTH);
        JSONArray a = spending();
        long n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x == null) continue;
            c.setTimeInMillis(x.optLong("t"));
            if (c.get(Calendar.YEAR) == y && c.get(Calendar.MONTH) == m) n += x.optLong("amt");
        }
        return n;
    }

    public long fundAddedLast(int days) {
        JSONArray a = fundEntries();
        long cut = System.currentTimeMillis() - days * DAY;
        long n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && x.optLong("t") > cut) n += x.optLong("amt");
        }
        return n;
    }

    // ------------------------------------------------------------ parents, letter, reviews

    public long parentsLast() {
        JSONArray a = arr("parents_log");
        long best = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null) best = Math.max(best, x.optLong("t"));
        }
        return best;
    }

    public int parentsCount() {
        return arr("parents_log").length();
    }

    public int parentsLastDays(int days) {
        JSONArray a = arr("parents_log");
        long cut = System.currentTimeMillis() - days * DAY;
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            if (x != null && x.optLong("t") > cut) n++;
        }
        return n;
    }

    public void logParents(String type) {
        JSONArray a = arr("parents_log");
        a.put(o("t", System.currentTimeMillis(), "type", type));
        putArr("parents_log", a);
        completeAction("parents");
    }

    public JSONArray reviews() {
        return arr("reviews");
    }

    public void addReview(String fix, String summary) {
        JSONArray a = reviews();
        a.put(o("t", System.currentTimeMillis(), "fix", fix, "sum", summary));
        putArr("reviews", a);
        completeAction("review");
    }

    // ------------------------------------------------------------ settings

    public boolean remindersOn() {
        return sp.getBoolean("remind_on", true);
    }

    public int strictMin() {
        return (int) sp.getLong("strict_min", 10);
    }

    public int maxReps() {
        return (int) sp.getLong("max_reps", 6);
    }

    // ------------------------------------------------------------ photos

    public JSONArray photos() {
        return arr("photos");
    }

    public void savePhotos(JSONArray a) {
        putArr("photos", a);
    }

    // ------------------------------------------------------------ backup

    public String exportJson() {
        JSONObject root = new JSONObject();
        try {
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                Object v = e.getValue();
                String t = v instanceof Boolean ? "b" : v instanceof Long ? "l" : v instanceof Integer ? "i" : "s";
                root.put(e.getKey(), new JSONArray().put(t).put(v));
            }
        } catch (JSONException ignored) {
        }
        return root.toString();
    }

    public boolean importJson(String s) {
        try {
            JSONObject root = new JSONObject(s);
            if (root.length() == 0 || !(root.has("streak_start") || root.has("tasks") || root.has("photos"))) return false;
            SharedPreferences.Editor ed = sp.edit();
            ed.clear();
            Iterator<String> it = root.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONArray p = root.getJSONArray(k);
                String t = p.getString(0);
                if (t.equals("b")) ed.putBoolean(k, p.getBoolean(1));
                else if (t.equals("l")) ed.putLong(k, p.getLong(1));
                else if (t.equals("i")) ed.putInt(k, p.getInt(1));
                else ed.putString(k, p.getString(1));
            }
            ed.apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
