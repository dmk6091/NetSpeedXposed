package com.netspeed.xposed;

import android.content.Context;

/**
 * Tower log and the day's signal summary, kept in the status bar process and published for the app in Settings.Global:
 * "netspeed_towerlog" = "place~band~visits~best~worst~dist~lastMs;..." (60 newest) and
 * "netspeed_daysum" = "yyyyMMdd|towerChanges|best|worst|worstPlace|24 hourly averages SIM 1|24 hourly averages SIM 2" (x = no data).
 */
final class TowerLog {
    private TowerLog() {}

    static final String KEY = "netspeed_towerlog", DAY_KEY = "netspeed_daysum";
    private static final class E { String area, band, dist = ""; int visits, best = -999, worst = 999; long last; }
    private static final java.util.LinkedHashMap<String, E> M = new java.util.LinkedHashMap<>();
    private static boolean loaded, dirty;
    private static long pubAt;
    private static final String[] lastKey = new String[4];
    private static String day = "";
    private static int changes, dBest = -999, dWorst = 999;
    private static String dWorstPlace = "";
    private static final int[][] HS = new int[4][24], HC = new int[4][24];

    private static String clean(String s) { return s == null ? "" : s.replaceAll("[;~|,]", " ").trim(); }

    private static void load(Context ctx) {
        if (loaded) return;
        loaded = true;
        try {
            String g = android.provider.Settings.Global.getString(ctx.getContentResolver(), KEY);
            if (g != null && !g.isEmpty()) for (String r : g.split(";")) {
                String[] a = r.split("~", -1);
                if (a.length < 7) continue;
                E e = new E();
                e.area = a[0]; e.band = a[1]; e.visits = Integer.parseInt(a[2]); e.best = Integer.parseInt(a[3]); e.worst = Integer.parseInt(a[4]); e.dist = a[5]; e.last = Long.parseLong(a[6]);
                M.put(e.area + "~" + e.band, e);
            }
        } catch (Throwable ignored) { }
        try {
            String d = android.provider.Settings.Global.getString(ctx.getContentResolver(), DAY_KEY);
            String today = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date());
            if (d != null) {
                String[] a = d.split("\\|", -1);
                if (a.length >= 7 && a[0].equals(today)) {
                    day = a[0]; changes = Integer.parseInt(a[1]); dBest = Integer.parseInt(a[2]); dWorst = Integer.parseInt(a[3]); dWorstPlace = a[4];
                    for (int s = 0; s < 2; s++) {
                        String[] h = a[5 + s].split(",", -1);
                        for (int i = 0; i < 24 && i < h.length; i++) if (!h[i].equals("x") && !h[i].isEmpty()) { HS[s][i] = Integer.parseInt(h[i]); HC[s][i] = 1; }
                    }
                }
            }
        } catch (Throwable ignored) { }
    }

    static synchronized void tick(Context ctx, int slot, String area, String band, int dbm, String dist, boolean inService) {
        try {
            if (!inService || band == null || dbm == Bands.NO_DBM || dbm > -30 || dbm < -160) return;
            load(ctx);
            int s = slot & 3;
            long now = System.currentTimeMillis();
            String today = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(new java.util.Date(now));
            if (!today.equals(day)) {
                day = today; changes = 0; dBest = -999; dWorst = 999; dWorstPlace = "";
                for (int i = 0; i < 4; i++) { java.util.Arrays.fill(HS[i], 0); java.util.Arrays.fill(HC[i], 0); }
                dirty = true;
            }
            String a = clean(area == null || area.isEmpty() ? "?" : area), b = clean(band), k = a + "~" + b;
            E e = M.get(k);
            boolean fresh = e == null;
            if (fresh) { e = new E(); e.area = a; e.band = b; M.put(k, e); }
            if (!k.equals(lastKey[s])) {
                boolean restart = lastKey[s] == null && !fresh && now - e.last < 10 * 60_000L;   // the bar restarted on the same tower: not a new visit
                lastKey[s] = k;
                if (!restart) { e.visits++; changes++; dirty = true; }
            }
            if (dbm > e.best) { e.best = dbm; dirty = true; }
            if (dbm < e.worst) { e.worst = dbm; dirty = true; }
            e.last = now;
            if (dist != null && !dist.isEmpty()) e.dist = clean(dist);
            int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
            HS[s][h] += dbm; HC[s][h]++;
            if (dbm > dBest) dBest = dbm;
            if (dbm < dWorst) { dWorst = dbm; dWorstPlace = a; }
            dirty = true;
            publish(ctx, false);
        } catch (Throwable ignored) { }
    }

    private static void publish(Context ctx, boolean force) {
        try {
            long now = System.currentTimeMillis();
            if (!force && (!dirty || now - pubAt < 60_000L)) return;
            pubAt = now; dirty = false;
            java.util.ArrayList<E> l = new java.util.ArrayList<>(M.values());
            java.util.Collections.sort(l, (x, y) -> Long.compare(y.last, x.last));
            while (l.size() > 60) { E o = l.remove(l.size() - 1); M.remove(o.area + "~" + o.band); }
            StringBuilder b = new StringBuilder();
            for (E e : l) {
                if (b.length() > 0) b.append(';');
                b.append(e.area).append('~').append(e.band).append('~').append(e.visits).append('~').append(e.best).append('~').append(e.worst).append('~').append(e.dist).append('~').append(e.last);
            }
            android.provider.Settings.Global.putString(ctx.getContentResolver(), KEY, b.toString());
            StringBuilder d = new StringBuilder();
            d.append(day).append('|').append(changes).append('|').append(dBest).append('|').append(dWorst).append('|').append(dWorstPlace);
            for (int s = 0; s < 2; s++) {
                d.append('|');
                for (int i = 0; i < 24; i++) { if (i > 0) d.append(','); d.append(HC[s][i] > 0 ? String.valueOf(Math.round(HS[s][i] / (float) HC[s][i])) : "x"); }
            }
            android.provider.Settings.Global.putString(ctx.getContentResolver(), DAY_KEY, d.toString());
        } catch (Throwable ignored) { }
    }
}
