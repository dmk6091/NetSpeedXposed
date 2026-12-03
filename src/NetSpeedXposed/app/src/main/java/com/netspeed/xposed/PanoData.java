package com.netspeed.xposed;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Everything the 360 degree view needs for one place: the real skyline all round (from elevation tiles, three
 * distance bands so far ridges can be pale and hazy), the named peaks that are really visible with their direction
 * and height angle, and the glow of the towns. Built once per place (about 15 s the first time) and saved.
 */
final class PanoData {
    static final int N = 720;                       // 0.5 degree steps all round
    static final int BANDS = 3;                     // near 0-6 km, middle 6-20 km, far 20-60 km
    static final int VER = 11;
    static final int RN = 192;                      // the ground picture: RN x RN cells
    static final float REL_KM = 24f;                // ... covering this far in each direction

    static final class Pk {
        String name;
        double lat, lon, km, az, ang;               // ang = real height angle above the viewer's horizon, degrees
        int ele;
        boolean behind;                             // hidden behind nearer ground (kept so its name can still be shown on the ridge in front)
    }

    double lat, lon;
    float obsEle = 560f;
    final float[][] hz = new float[BANDS][N];
    final List<Pk> peaks = new ArrayList<>();
    final List<Pk> behindPeaks = new ArrayList<>();   // tall named peaks you cannot see because nearer hills are in the way
    final List<double[]> glow = new ArrayList<>();  // {azimuth, strength, km}
    byte[] relShade;
    int[] relCol;                                    // soil / rock colour of every ground cell (rgb)                           // shaded relief of the land around you (north up), for the lock screen ground
    final List<Object[]> feats = new ArrayList<>();   // {name, lat, lon, kind} wetlands 'w', lakes 'l', rivers 'r', waterfalls 'f', passes 's'
    boolean osmOk;                                   // false when the named-peak download failed; the data is rebuilt later

    /** The place the data was built for, kept in memory while the process lives. */
    static volatile PanoData cur;

    private float[] el;
    private int tx0, ty0, mw, mh, zz;

    /** Angle (deg) of the ridge in band b at azimuth (deg), interpolated. */
    float hzAt(int b, double az) {
        double p = (((az % 360) + 360) % 360) * 2.0;
        int i = (int) p;
        double f = p - i;
        float a = hz[b][i % N], c = hz[b][(i + 1) % N];
        return (float) (a + (c - a) * f);
    }

    // ------------------------------------------------------------------ build / cache

    /** Loads from the saved copy when it is for this place (within 1.5 km, under 30 days), else builds it. Worker thread only. */
    static PanoData load(Context c, double lat, double lon) throws Exception {
        PanoData m = cur;
        if (m != null && dist(m.lat, m.lon, lat, lon) < 1.5 && m.osmOk) return m;
        TerrainMaker.cacheDir = c.getCacheDir();
        File f = new File(c.getFilesDir(), "pano.bin");
        PanoData d = read(f);
        if (d != null && dist(d.lat, d.lon, lat, lon) < 1.5 && System.currentTimeMillis() - f.lastModified() < 30L * 86400000L
                && (d.osmOk || System.currentTimeMillis() - f.lastModified() < 5 * 60_000L)) {
            cur = d;
            return d;
        }
        d = build(c, lat, lon);
        write(f, d);
        cur = d;
        return d;
    }

    private static double dist(double la1, double lo1, double la2, double lo2) {
        double dy = (la2 - la1) * 111.2, dx = (lo2 - lo1) * 111.2 * Math.cos(Math.toRadians((la1 + la2) / 2));
        return Math.hypot(dx, dy);
    }

    private static double merc(double lat) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2;
    }

    /** Ground height (m) from the downloaded tiles, NaN outside them. */
    private float elev(double la, double lo) {
        int n = 1 << zz;
        double px = ((lo + 180) / 360 * n - tx0) * 256, py = (merc(la) * n - ty0) * 256;
        if (px < 0 || py < 0 || px >= mw - 1 || py >= mh - 1) return Float.NaN;
        int x = (int) px, y = (int) py;
        double fx = px - x, fy = py - y;
        float a = el[y * mw + x], b = el[y * mw + x + 1], c = el[(y + 1) * mw + x], d = el[(y + 1) * mw + x + 1];
        if (Float.isNaN(a) || Float.isNaN(b) || Float.isNaN(c) || Float.isNaN(d)) return Float.NaN;
        return (float) ((a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy);
    }

    private static PanoData build(Context c, double lat, double lon) throws Exception {
        final PanoData d = new PanoData();
        d.lat = lat; d.lon = lon;
        final int z = 10;
        d.zz = z;
        int n = 1 << z;
        double tileKm = 40075.017 * Math.cos(Math.toRadians(lat)) / n;
        double r = 66.0 / tileKm;
        double cx = (lon + 180) / 360 * n, cy = merc(lat) * n;
        d.tx0 = (int) Math.floor(cx - r);
        d.ty0 = (int) Math.floor(cy - r);
        int tx1 = (int) Math.floor(cx + r), ty1 = (int) Math.floor(cy + r);
        int tw = tx1 - d.tx0 + 1, th = ty1 - d.ty0 + 1;
        d.mw = tw * 256; d.mh = th * 256;
        d.el = new float[d.mw * d.mh];
        java.util.Arrays.fill(d.el, Float.NaN);
        final List<int[]> need = new ArrayList<>();
        for (int ty = d.ty0; ty <= ty1; ty++) for (int tx = d.tx0; tx <= tx1; tx++) need.add(new int[]{tx, ty});
        final AtomicInteger next = new AtomicInteger(), ok = new AtomicInteger();
        Thread[] ths = new Thread[4];
        for (int t = 0; t < ths.length; t++) {
            ths[t] = new Thread(() -> {
                int i;
                int[] pix = new int[65536];
                while ((i = next.getAndIncrement()) < need.size()) {
                    int[] q = need.get(i);
                    int xx = ((q[0] % n) + n) % n;
                    byte[] a = TerrainMaker.get("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/" + z + "/" + xx + "/" + q[1] + ".png", 3);
                    Bitmap bm = a == null ? null : BitmapFactory.decodeByteArray(a, 0, a.length);
                    if (bm == null || bm.getWidth() != 256 || bm.getHeight() != 256) continue;
                    ok.incrementAndGet();
                    bm.getPixels(pix, 0, 256, 0, 0, 256, 256);
                    bm.recycle();
                    int ox = (q[0] - d.tx0) * 256, oy = (q[1] - d.ty0) * 256;
                    for (int v = 0; v < 256; v++) for (int u = 0; u < 256; u++) {
                        int p = pix[v * 256 + u];
                        d.el[(oy + v) * d.mw + ox + u] = ((p >> 16) & 255) * 256f + ((p >> 8) & 255) + (p & 255) / 256f - 32768f;
                    }
                }
            });
            ths[t].start();
        }
        for (Thread t : ths) t.join();
        if (ok.get() < need.size() * 0.75) throw new java.io.IOException("elevation tiles busy (" + ok.get() + " of " + need.size() + ")");

        float h0 = d.elev(lat, lon);
        if (Float.isNaN(h0)) h0 = 560f;
        d.obsEle = h0;
        final double eye = h0 + 1.6, REFF = 7323000.0;
        double cl = Math.cos(Math.toRadians(lat));
        for (int i = 0; i < N; i++) {
            double az = Math.toRadians(i * 0.5), sa = Math.sin(az), ca = Math.cos(az);
            for (int b = 0; b < BANDS; b++) d.hz[b][i] = -4f;
            double km = 0.25;
            while (km <= 60.0) {
                float h = d.elev(lat + km * ca / 111.2, lon + km * sa / (111.2 * cl));
                if (!Float.isNaN(h)) {
                    double dm = km * 1000, ang = Math.toDegrees(Math.atan2(h - eye - dm * dm / (2 * REFF), dm));
                    int b = km < 6 ? 0 : km < 20 ? 1 : 2;
                    if (ang > d.hz[b][i]) d.hz[b][i] = (float) ang;
                }
                km += km < 6 ? 0.1 : km < 20 ? 0.2 : 0.4;
            }
        }
        d.buildRelief(c, lat, lon);
        d.loadPeaks(c, lat, lon, eye, REFF);
        d.loadFeats(lat, lon);
        // glow of the towns: big ones strong, small ones faint
        String[] big = {"Pune", "Pimpri-Chinchwad", "Mumbai", "Thane", "Panvel", "Nashik", "Hadapsar", "Kolhapur", "Satara"};
        for (Object[] ct : RegionNames.CITIES) {
            double la = (Double) ct[1], lo = (Double) ct[2];
            double km = dist(lat, lon, la, lo);
            if (km < 3.5 || km > 80) continue;
            double az = Math.toDegrees(Math.atan2((lo - lon) * cl, la - lat));
            if (az < 0) az += 360;
            boolean b = false;
            for (String s : big) if (s.equals(ct[0])) b = true;
            d.glow.add(new double[]{az, (b ? 1.0 : 0.3) / (1 + km / 18.0), km});
        }
        return d;
    }

    /** Moonlit-style shaded relief of the ground within REL_KM, light from the north-west. */
    private void buildRelief(Context ctx, double lat, double lon) {
        int n = RN;
        double cell = 2.0 * REL_KM / n, cl = Math.cos(Math.toRadians(lat));
        float[] h = new float[n * n];
        float last = obsEle, mn = Float.MAX_VALUE, mx = -Float.MAX_VALUE;
        for (int gy = 0; gy < n; gy++) for (int gx = 0; gx < n; gx++) {
            double e = (gx + 0.5 - n / 2.0) * cell, nn = (n / 2.0 - gy - 0.5) * cell;
            float v = elev(lat + nn / 111.2, lon + e / (111.2 * cl));
            if (Float.isNaN(v)) v = last;
            last = v; h[gy * n + gx] = v;
            mn = Math.min(mn, v); mx = Math.max(mx, v);
        }
        relShade = new byte[n * n]; relCol = new int[n * n];
        int[] soilC = soilColour(ctx, lat, lon);
        int[][] rk = rockGrid(lat, lon, soilC[0]);
        double cm = cell * 1000.0;
        for (int gy = 0; gy < n; gy++) for (int gx = 0; gx < n; gx++) {
            int i = gy * n + gx;
            double sh = 0.5;
            if (gy > 0 && gx > 0 && gy < n - 1 && gx < n - 1) {
                double sx = (h[i + 1] - h[i - 1]) / (2 * cm) * 3.0, sy = (h[i - n] - h[i + n]) / (2 * cm) * 3.0;
                double nm = Math.sqrt(sx * sx + sy * sy + 1);
                double dot = (0.485 * sx - 0.485 * sy + 0.728) / nm;
                sh = Math.max(0, Math.min(1, 0.5 + (dot - 0.728) * 3.6));
            }
            relShade[i] = (byte) Math.round(sh * 255);
            // colour: the soil you live on, mixed with the rock of the area, then the lie of the land
            double gxf = (gx + 0.5) / n * (RK - 1), gyf = (gy + 0.5) / n * (RK - 1);
            int ix = Math.min(RK - 2, (int) gxf), iy = Math.min(RK - 2, (int) gyf);
            double fx = gxf - ix, fy = gyf - iy;
            double[] c = new double[3];
            for (int ch = 0; ch < 3; ch++) {
                int sh0 = 16 - 8 * ch;
                double a0 = (rk[iy * RK + ix][0] >> sh0) & 255, b0 = (rk[iy * RK + ix + 1][0] >> sh0) & 255;
                double c0 = (rk[(iy + 1) * RK + ix][0] >> sh0) & 255, d0 = (rk[(iy + 1) * RK + ix + 1][0] >> sh0) & 255;
                double rock = (a0 * (1 - fx) + b0 * fx) * (1 - fy) + (c0 * (1 - fx) + d0 * fx) * fy;
                double soil = (soilC[0] >> sh0) & 255;
                c[ch] = soil * 0.5 + rock * 0.5;
            }
            double t = (h[i] - mn) / Math.max(1f, mx - mn);                       // 0 low .. 1 high
            double slope = 0;
            if (gy > 0 && gx > 0 && gy < n - 1 && gx < n - 1) slope = Math.hypot((h[i + 1] - h[i - 1]) / (2 * cm), (h[i - n] - h[i + n]) / (2 * cm));
            double low = Math.max(0, Math.min(1, (0.28 - t) * 4)) * 0.55;         // valleys: river-laid soil
            double[] valley = {156, 134, 88};
            double steep = Math.max(0, Math.min(1, (slope - 0.06) * 6)) * 0.55;   // steep ground: bare rock
            double[] bare = {122, 114, 104};
            double hi = Math.max(0, Math.min(1, (t - 0.55) * 2)) * 0.35;          // high ground: drier, paler
            double nz = 0.92 + 0.16 * (((gx * 73856093) ^ (gy * 19349663)) & 255) / 255.0;
            int rgb = 0;
            for (int ch = 0; ch < 3; ch++) {
                double v = c[ch] * (1 - low) + valley[ch] * low;
                v = v * (1 - steep) + bare[ch] * steep;
                v = v * (1 - hi) + Math.min(255, v * 1.25 + 12) * hi;
                v *= nz;
                rgb = (rgb << 8) | (int) Math.max(0, Math.min(255, Math.round(v)));
            }
            relCol[i] = rgb;
        }
    }

    private static final int RK = 4;                                     // rock samples across the area: RK x RK

    /** {colour, soil text} of the soil here, from the same guide the info card uses. */
    private static int[] soilColour(Context ctx, double lat, double lon) {
        String st = "";
        try { st = WallpaperMaker.sp(ctx).getString("plState", ""); } catch (Throwable ignored) { }
        if (st.isEmpty() && lat > 15.6 && lat < 22.1 && lon > 72.6 && lon < 80.9) st = "Maharashtra";
        String t = "";
        try { t = PlaceInfo.guide(st, lat, lon)[0].toLowerCase(Locale.ROOT); } catch (Throwable ignored) { }
        int c;
        if (t.contains("laterite")) c = rgb(150, 84, 54);
        else if (t.contains("black") || t.contains("regur")) c = rgb(72, 62, 54);
        else if (t.contains("red")) c = rgb(146, 88, 62);
        else if (t.contains("desert") || t.contains("sand") || t.contains("kutch")) c = rgb(196, 174, 126);
        else if (t.contains("alluvi") || t.contains("delta") || t.contains("terai") || t.contains("gangetic") || t.contains("karewa")) c = rgb(150, 130, 92);
        else if (t.contains("mountain") || t.contains("gravel") || t.contains("acidic")) c = rgb(96, 100, 80);
        else c = rgb(112, 100, 82);
        return new int[]{c};
    }

    private static int rgb(int r, int g, int b) { return (r << 16) | (g << 8) | b; }

    private static int rockColour(String text, int fallback) {
        String l = text.toLowerCase(Locale.ROOT);
        if (l.isEmpty()) return fallback;
        if (l.contains("laterite")) return rgb(154, 86, 56);
        if (l.contains("basalt") || l.contains("volcanic") || l.contains("trap") || l.contains("dolerite") || l.contains("gabbro")) return rgb(92, 84, 76);
        if (l.contains("granit") || l.contains("gneiss") || l.contains("migmatite")) return rgb(148, 118, 108);
        if (l.contains("sandstone") || l.contains("quartzite") || l.contains("conglomerate")) return rgb(178, 142, 98);
        if (l.contains("limestone") || l.contains("dolomite") || l.contains("carbonate") || l.contains("marl")) return rgb(190, 184, 168);
        if (l.contains("shale") || l.contains("mud") || l.contains("clay") || l.contains("silt")) return rgb(122, 106, 90);
        if (l.contains("alluv") || l.contains("sediment") || l.contains("gravel") || l.contains("sand") || l.contains("unconsolidated")) return rgb(166, 142, 96);
        if (l.contains("schist") || l.contains("slate") || l.contains("phyllite") || l.contains("metamorph")) return rgb(112, 108, 102);
        return fallback;
    }

    /** The bedrock colour on an RK x RK grid over the ground area (Macrostrat), the soil colour where a sample fails. */
    private static int[][] rockGrid(double lat, double lon, int soil) {
        final int[][] out = new int[RK * RK][1];
        for (int[] o : out) o[0] = soil;
        try {
            final double cl = Math.cos(Math.toRadians(lat));
            java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(8);
            for (int j = 0; j < RK; j++) for (int i = 0; i < RK; i++) {
                final int jj = j, ii = i;
                ex.execute(() -> {
                    try {
                        double e = (ii / (RK - 1.0) - 0.5) * 2 * REL_KM * 0.9, nn = (0.5 - jj / (RK - 1.0)) * 2 * REL_KM * 0.9;
                        String tx = Geo.rockText(lat + nn / 111.2, lon + e / (111.2 * cl));
                        out[jj * RK + ii][0] = rockColour(tx, soil);
                    } catch (Throwable ignored) { }
                });
            }
            ex.shutdown();
            ex.awaitTermination(25, java.util.concurrent.TimeUnit.SECONDS);
            ex.shutdownNow();
        } catch (Throwable ignored) { }
        return out;
    }

    private void parsePeaks(String js, List<Pk> all) throws Exception {
        org.json.JSONArray els = new org.json.JSONObject(js).getJSONArray("elements");
        for (int i = 0; i < els.length(); i++) {
            org.json.JSONObject e = els.getJSONObject(i), tg = e.optJSONObject("tags");
            if (tg == null || !e.has("lat")) continue;
            String nm = tg.optString("name:en", tg.optString("name", ""));
            if (nm.isEmpty() || !nm.matches("[\\p{IsLatin}\\p{IsDevanagari}\\p{N}\\p{P}\\p{Zs}]+")) continue;
            Pk p = new Pk();
            p.name = nm; p.lat = e.getDouble("lat"); p.lon = e.getDouble("lon");
            String ev = tg.optString("ele", "").replaceAll("[^0-9.]", "");
            try { p.ele = ev.isEmpty() ? 0 : (int) Math.round(Double.parseDouble(ev)); } catch (Throwable t) { p.ele = 0; }
            boolean dup = false;
            for (Pk o : all) if (o.name.equalsIgnoreCase(p.name) && dist(o.lat, o.lon, p.lat, p.lon) < 1.0) { dup = true; break; }
            if (!dup) all.add(p);
        }
    }

    /** Named wetlands, lakes, rivers, waterfalls and passes within about 40 km, for the lock screen ground. */
    private void loadFeats(double lat, double lon) {
        try {
            double dLat = 40 / 110.57, dLon = 40 / (111.32 * Math.cos(Math.toRadians(lat)));
            String bb = String.format(Locale.US, "(%.4f,%.4f,%.4f,%.4f)", lat - dLat, lon - dLon, lat + dLat, lon + dLon);
            String q = "[out:json][timeout:40];(nwr[\"natural\"=\"wetland\"][\"name\"]" + bb + ";nwr[\"natural\"=\"water\"][\"name\"]" + bb
                    + ";way[\"waterway\"=\"river\"][\"name\"]" + bb + ";node[\"waterway\"=\"waterfall\"][\"name\"]" + bb
                    + ";node[\"mountain_pass\"=\"yes\"][\"name\"]" + bb + ";node[\"natural\"=\"saddle\"][\"name\"]" + bb + ";);out tags center 300;";
            String js = TerrainMaker.overpass(q);
            if (js == null) return;
            org.json.JSONArray a = new org.json.JSONObject(js).getJSONArray("elements");
            double cl = Math.cos(Math.toRadians(lat));
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject e = a.getJSONObject(i), tg = e.optJSONObject("tags");
                if (tg == null) continue;
                String nm = tg.optString("name:en", tg.optString("name", "")).trim();
                if (nm.isEmpty()) continue;
                double la, lo;
                if (e.has("lat")) { la = e.getDouble("lat"); lo = e.getDouble("lon"); }
                else if (e.has("center")) { la = e.getJSONObject("center").getDouble("lat"); lo = e.getJSONObject("center").getDouble("lon"); }
                else continue;
                char k;
                if ("wetland".equals(tg.optString("natural"))) k = 'w';
                else if ("river".equals(tg.optString("waterway"))) k = 'r';
                else if ("waterfall".equals(tg.optString("waterway"))) k = 'f';
                else if ("water".equals(tg.optString("natural"))) k = 'l';
                else k = 's';
                String lnm = nm.toLowerCase(Locale.ROOT);
                if (k == 'l' && (lnm.contains("dam") || lnm.contains("pool") || lnm.contains("swim") || lnm.contains("club") || lnm.contains("resort") || lnm.contains("fountain") || lnm.contains("gym") || lnm.contains("jym"))) continue;   // dams come from the dam list; skip private pools   // dams come from the dam list
                boolean dup = false;
                for (Object[] o : feats) if (((String) o[0]).equalsIgnoreCase(nm) && (Character) o[3] == k) { dup = true; break; }
                if (!dup) feats.add(new Object[]{nm, la, lo, k});
            }
        } catch (Throwable ignored) { }
    }

    /** Clear summits in the ground itself that no map names (the map data misses many hills): the highest points around, shown as "Unnamed summit". */
    private void addSummits(List<Pk> all, double lat, double lon) {
        try {
            double cl = Math.cos(Math.toRadians(lat));
            final double step = 0.12, R = 9.0;
            int n = (int) (2 * R / step);
            float[] g = new float[n * n];
            for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
                float v = elev(lat + (R - j * step) / 111.2, lon + (i * step - R) / (111.2 * cl));
                g[j * n + i] = Float.isNaN(v) ? -9999f : v;
            }
            int rr = 10;                                       // about 1.2 km
            List<Pk> cand = new ArrayList<>();
            for (int j = rr; j < n - rr; j += 2) for (int i = rr; i < n - rr; i += 2) {
                float h = g[j * n + i];
                if (h < -9000) continue;
                boolean top = true;
                float ringMax = -9999f, ringMin = 9999f;
                for (int a = 0; a < 16 && top; a++) {
                    double th = a * Math.PI / 8;
                    float v = g[(j + (int) Math.round(rr * Math.sin(th))) * n + i + (int) Math.round(rr * Math.cos(th))];
                    if (v < -9000) continue;
                    if (v >= h) top = false;
                    ringMax = Math.max(ringMax, v); ringMin = Math.min(ringMin, v);
                }
                if (!top || h - ringMax < 15) continue;     // must stand above everything 1.2 km round
                if (h - ringMin < 70) continue;             // and rise at least 70 m on some side
                // true local top: highest cell within 5 cells
                boolean best = true;
                for (int dj = -5; dj <= 5 && best; dj++) for (int di = -5; di <= 5; di++) if (g[(j + dj) * n + i + di] > h) { best = false; break; }
                if (!best) continue;
                Pk p = new Pk();
                p.name = "Unnamed summit";
                p.lat = lat + (R - j * step) / 111.2; p.lon = lon + (i * step - R) / (111.2 * cl); p.ele = Math.round(h);
                boolean near = false;
                for (Pk o : all) if (dist(o.lat, o.lon, p.lat, p.lon) < 1.0) { near = true; break; }
                if (!near) cand.add(p);
            }
            cand.sort((a, b) -> Integer.compare(b.ele, a.ele));
            for (int i = 0; i < Math.min(8, cand.size()); i++) all.add(cand.get(i));
        } catch (Throwable ignored) { }
    }

    private void loadPeaks(Context c, double lat, double lon, double eye, double REFF) {
        List<Pk> all = new ArrayList<>();
        try {
            double dLat = 66 / 110.57, dLon = 66 / (111.32 * Math.cos(Math.toRadians(lat)));
            String bb = String.format(Locale.US, "(%.4f,%.4f,%.4f,%.4f)", lat - dLat, lon - dLon, lat + dLat, lon + dLon);
            String js = TerrainMaker.overpass("[out:json][timeout:40];node[\"natural\"~\"^(peak|hill|volcano)$\"][\"name\"]" + bb + ";out tags center 600;");
            if (js != null) { parsePeaks(js, all); osmOk = !all.isEmpty(); }
        } catch (Throwable ignored) { }
        if (all.isEmpty()) {   // servers busy: use the peak names the map wallpaper already saved, if any
            try {
                File[] fs = c.getCacheDir().listFiles();
                if (fs != null) for (File f : fs) if (f.getName().startsWith("peaknames_") && f.getName().endsWith(".json")) {
                    try { parsePeaks(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"), all); } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
            if (!all.isEmpty()) osmOk = true;
        }
        for (Object[] k : RegionNames.PEAKS) {
            Pk p = new Pk();
            p.name = (String) k[0]; p.lat = (Double) k[1]; p.lon = (Double) k[2]; p.ele = (Integer) k[3];
            boolean dup = false;
            for (Pk o : all) if (dist(o.lat, o.lon, p.lat, p.lon) < 2.0 || o.name.equalsIgnoreCase(p.name)) { dup = true; break; }
            if (!dup) all.add(p);
        }
        addSummits(all, lat, lon);
        double cl = Math.cos(Math.toRadians(lat));
        for (Pk p : all) {
            p.km = dist(lat, lon, p.lat, p.lon);
            if (p.km < 0.4 || p.km > 62) continue;
            float de = elev(p.lat, p.lon);
            if (p.ele <= 0) { if (Float.isNaN(de)) continue; p.ele = Math.round(de); }
            double az = Math.toDegrees(Math.atan2((p.lon - lon) * cl, p.lat - lat));
            p.az = az < 0 ? az + 360 : az;
            double dm = p.km * 1000;
            p.ang = Math.toDegrees(Math.atan2(p.ele - eye - dm * dm / (2 * REFF), dm));
            // hidden behind nearer ground? march along the same line, stopping a little short of the peak
            double sa = Math.sin(Math.toRadians(p.az)), ca = Math.cos(Math.toRadians(p.az));
            boolean hidden = false;
            for (double km = 0.3; km < p.km - 0.7; km += 0.15) {
                float h = elev(lat + km * ca / 111.2, lon + km * sa / (111.2 * cl));
                if (Float.isNaN(h)) continue;
                double dd = km * 1000, a = Math.toDegrees(Math.atan2(h - eye - dd * dd / (2 * REFF), dd));
                if (a > p.ang + 0.1) { hidden = true; break; }
            }
            if (!hidden && p.ang > -0.5) peaks.add(p);
            else if (hidden && p.ele > eye + 120 && p.km < 45) { p.behind = true; behindPeaks.add(p); }
        }
        peaks.sort((a, b) -> Double.compare(b.ang + b.ele / 4000.0, a.ang + a.ele / 4000.0));
        while (peaks.size() > 70) peaks.remove(peaks.size() - 1);
        behindPeaks.sort((a, b) -> Integer.compare(b.ele, a.ele));
        while (behindPeaks.size() > 12) behindPeaks.remove(behindPeaks.size() - 1);
    }

    /** Ground heights (m) at n points along a bearing, 0..km from the viewer (NaN where a tile is missing). Worker thread only. */
    static float[] profile(double lat, double lon, double az, double km, int n) {
        float[] out = new float[n];
        java.util.HashMap<Long, float[]> tiles = new java.util.HashMap<>();
        int z = 10, nn = 1 << z;
        double sa = Math.sin(Math.toRadians(az)), ca = Math.cos(Math.toRadians(az)), cl = Math.cos(Math.toRadians(lat));
        for (int i = 0; i < n; i++) {
            double dk = km * i / (n - 1.0);
            double la = lat + dk * ca / 111.2, lo = lon + dk * sa / (111.2 * cl);
            double tx = (lo + 180) / 360 * nn, ty = merc(la) * nn;
            int ix = (int) Math.floor(tx), iy = (int) Math.floor(ty);
            long key = (long) ix * 1000000L + iy;
            float[] t = tiles.get(key);
            if (t == null && !tiles.containsKey(key)) {
                try {
                    byte[] a = TerrainMaker.get("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/" + z + "/" + (((ix % nn) + nn) % nn) + "/" + iy + ".png", 3);
                    Bitmap bm = a == null ? null : BitmapFactory.decodeByteArray(a, 0, a.length);
                    if (bm != null && bm.getWidth() == 256 && bm.getHeight() == 256) {
                        int[] pix = new int[65536];
                        bm.getPixels(pix, 0, 256, 0, 0, 256, 256);
                        bm.recycle();
                        t = new float[65536];
                        for (int q = 0; q < 65536; q++) { int p = pix[q]; t[q] = ((p >> 16) & 255) * 256f + ((p >> 8) & 255) + (p & 255) / 256f - 32768f; }
                    }
                } catch (Throwable ignored) { }
                tiles.put(key, t);
            }
            if (t == null) { out[i] = Float.NaN; continue; }
            int px = Math.max(0, Math.min(255, (int) ((tx - ix) * 256))), py = Math.max(0, Math.min(255, (int) ((ty - iy) * 256)));
            out[i] = t[py * 256 + px];
        }
        return out;
    }

    // ------------------------------------------------------------------ save / read

    private static void write(File f, PanoData d) {
        try (DataOutputStream o = new DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(f)))) {
            o.writeInt(VER); o.writeBoolean(d.osmOk); o.writeDouble(d.lat); o.writeDouble(d.lon); o.writeFloat(d.obsEle);
            for (int b = 0; b < BANDS; b++) for (int i = 0; i < N; i++) o.writeFloat(d.hz[b][i]);
            o.writeInt(d.peaks.size());
            for (Pk p : d.peaks) { o.writeUTF(p.name); o.writeDouble(p.lat); o.writeDouble(p.lon); o.writeDouble(p.km); o.writeDouble(p.az); o.writeDouble(p.ang); o.writeInt(p.ele); }
            o.writeInt(d.glow.size());
            for (double[] g : d.glow) { o.writeDouble(g[0]); o.writeDouble(g[1]); o.writeDouble(g[2]); }
            o.writeInt(d.relShade == null ? 0 : d.relShade.length);
            if (d.relShade != null) { o.write(d.relShade); for (int v : d.relCol) o.writeInt(v); }
            o.writeInt(d.behindPeaks.size());
            for (Pk p : d.behindPeaks) { o.writeUTF(p.name); o.writeDouble(p.lat); o.writeDouble(p.lon); o.writeDouble(p.km); o.writeDouble(p.az); o.writeDouble(p.ang); o.writeInt(p.ele); }
            o.writeInt(d.feats.size());
            for (Object[] f2 : d.feats) { o.writeUTF((String) f2[0]); o.writeDouble((Double) f2[1]); o.writeDouble((Double) f2[2]); o.writeChar((Character) f2[3]); }
        } catch (Throwable ignored) { }
    }

    private static PanoData read(File f) {
        if (!f.exists()) return null;
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(f)))) {
            if (in.readInt() != VER) return null;
            PanoData d = new PanoData();
            d.osmOk = in.readBoolean();
            d.lat = in.readDouble(); d.lon = in.readDouble(); d.obsEle = in.readFloat();
            for (int b = 0; b < BANDS; b++) for (int i = 0; i < N; i++) d.hz[b][i] = in.readFloat();
            int np = in.readInt();
            for (int i = 0; i < np; i++) {
                Pk p = new Pk();
                p.name = in.readUTF(); p.lat = in.readDouble(); p.lon = in.readDouble(); p.km = in.readDouble(); p.az = in.readDouble(); p.ang = in.readDouble(); p.ele = in.readInt();
                d.peaks.add(p);
            }
            int ng = in.readInt();
            for (int i = 0; i < ng; i++) d.glow.add(new double[]{in.readDouble(), in.readDouble(), in.readDouble()});
            int nr = in.readInt();
            if (nr == RN * RN) { d.relShade = new byte[nr]; d.relCol = new int[nr]; in.readFully(d.relShade); for (int i = 0; i < nr; i++) d.relCol[i] = in.readInt(); }
            int nb = in.readInt();
            for (int i = 0; i < nb; i++) {
                Pk p = new Pk();
                p.name = in.readUTF(); p.lat = in.readDouble(); p.lon = in.readDouble(); p.km = in.readDouble(); p.az = in.readDouble(); p.ang = in.readDouble(); p.ele = in.readInt(); p.behind = true;
                d.behindPeaks.add(p);
            }
            int nf = in.readInt();
            for (int i = 0; i < nf; i++) d.feats.add(new Object[]{in.readUTF(), in.readDouble(), in.readDouble(), in.readChar()});
            return d;
        } catch (Throwable t) { return null; }
    }
}
