package com.netspeed.xposed;

import android.app.WallpaperManager;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;

/** Day pictures from sunrise to sunset, night pictures the rest of the time. Pictures live in files/wp/{home,lock}_{day,night}.png. */
public class DayNight extends JobService {
    private static final int JOB_ID = 4714;

    static final double HOME_LAT = 18.648, HOME_LON = 73.742;
    static final float HOME_KM = 60f;      // inside this: the hand-made Sahyadri pictures; outside: the live terrain map
    static final float REDRAW_KM = 15f;

    /** Where the phone is: a fresh fix if there is one, else the last one, else Ravet. {lat, lon}. */
    static double[] loc(Context c) {
        try {
            Object[] w = DamJob.where(c);
            if ((Long) w[2] >= 0) return new double[]{(Double) w[0], (Double) w[1]};
        } catch (Throwable ignored) { }
        SharedPreferences s = c.getSharedPreferences(DamJob.PREFS, Context.MODE_PRIVATE);
        return new double[]{s.getFloat("lat", (float) HOME_LAT), s.getFloat("lon", (float) HOME_LON)};
    }

    static boolean isDay(double lat, double lon) {
        return Astro.sun(System.currentTimeMillis(), lat, lon).alt > -0.83;
    }

    static void schedule(Context c, boolean on) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js == null) return;
            js.cancel(JOB_ID);
            if (!on) return;
            js.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(c, DayNight.class))
                    .setPeriodic(15 * 60 * 1000L).setPersisted(true).build());
        } catch (Throwable t) { android.util.Log.w("FieldAtlasWp", "daynight schedule failed: " + t); }
    }


    /**
     * Sets a wallpaper with an exact crop box and makes sure Android really stored a good picture.
     * The picture is written to our own file first and handed over as a stream, so Android keeps exactly those bytes.
     * With root the stored copy is read back and compared with what we drew; a damaged copy (Android then shows the stock wallpaper) is set again, up to 3 times.
     */
    static void setHome(Context c, WallpaperManager wm, Bitmap b, int flags) throws Exception {
        android.graphics.Rect full = new android.graphics.Rect(0, 0, b.getWidth(), b.getHeight());
        boolean home = (flags & WallpaperManager.FLAG_SYSTEM) != 0;
        int w = b.getWidth(), h = b.getHeight();
        String crop = "ok", pic = "not checked";
        int tries = 0;
        for (; tries < 3; tries++) {
            File f = new File(c.getCacheDir(), "wp_set.png");
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(f)) {
                b.compress(Bitmap.CompressFormat.PNG, 100, fo);
                fo.getFD().sync();
            }
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { wm.setStream(in, full, true, flags); }
            try { Thread.sleep(600); } catch (InterruptedException ignored) { }
            pic = storedPicture(c, b, flags);
            crop = home ? cropNow(w, h) : "ok";
            if (!pic.startsWith("damaged") && !crop.startsWith("wrong")) break;
            try { Thread.sleep(1500); } catch (InterruptedException ignored) { }
        }
        if (!home) return;
        boolean bad = pic.startsWith("damaged") || crop.startsWith("wrong");
        String msg = (bad ? "NOT OK after 3 tries: " : tries > 0 ? "ok after " + (tries + 1) + " tries: " : "") + "crop " + crop + ", picture " + pic;
        try { WallpaperMaker.sp(c).edit().putString("cropMsg", bad ? msg : (tries > 0 ? msg : "ok (" + "crop " + crop + ", picture " + pic + ")")).putLong("cropAt", System.currentTimeMillis()).apply(); } catch (Throwable ignored) { }
    }

    /** Reads the picture Android stored (root) and compares sample points with what we drew. "ok", "damaged: ..." or "not checked". */
    static String storedPicture(Context c, Bitmap src, int flags) {
        try {
            String name = (flags & WallpaperManager.FLAG_SYSTEM) != 0 ? "wallpaper" : "wallpaper_lock";
            File out = new File(c.getCacheDir(), "wp_stored.png");
            out.delete();
            Process pr = Runtime.getRuntime().exec(new String[]{"su", "-c", "cp /data/system/users/0/" + name + " " + out.getPath() + " && chmod 644 " + out.getPath()});
            if (!pr.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) { pr.destroy(); return "not checked"; }
            if (!out.exists() || out.length() == 0) return "not checked";
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = 8;
            Bitmap st = BitmapFactory.decodeFile(out.getPath(), o);
            out.delete();
            if (st == null) return "damaged: cannot be read";
            int n = 0, bad = 0, gx = 8, gy = 12;
            for (int iy = 0; iy < gy; iy++) {
                for (int ix = 0; ix < gx; ix++) {
                    int x = (int) ((ix + 0.5) / gx * st.getWidth()), y = (int) ((iy + 0.5) / gy * st.getHeight());
                    int sx = (int) ((ix + 0.5) / gx * src.getWidth()), sy = (int) ((iy + 0.5) / gy * src.getHeight());
                    int p = st.getPixel(x, y), q = src.getPixel(sx, sy);
                    int d = Math.abs(((p >> 16) & 255) - ((q >> 16) & 255)) + Math.abs(((p >> 8) & 255) - ((q >> 8) & 255)) + Math.abs((p & 255) - (q & 255));
                    n++;
                    if (d > 90) bad++;   // sampled at 1/8 size, so allow for edges
                }
            }
            st.recycle();
            return bad * 6 > n ? "damaged: " + bad + " of " + n + " points differ" : "ok";
        } catch (Throwable t) { return "not checked"; }
    }

    /** "ok", "wrong: ..." or "not checked" for the home screen's stored crop box (needs root; never blocks long). */
    static String cropNow(int w, int h) {
        try {
            Process pr = Runtime.getRuntime().exec(new String[]{"su", "-c", "dumpsys wallpaper"});
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(pr.getInputStream()));
            boolean sys = false;
            String line, found = null;
            long end = System.currentTimeMillis() + 8000;
            while (found == null && System.currentTimeMillis() < end && (line = br.readLine()) != null) {
                if (line.startsWith("System wallpaper state")) sys = true;
                else if (line.startsWith("Lock wallpaper state") || line.startsWith("Fallback")) sys = false;
                else if (sys && line.trim().startsWith("mCropHint=Rect(")) found = line.trim();
            }
            pr.destroy();
            if (found == null) return "not checked";
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Rect\\((-?\\d+), (-?\\d+) - (-?\\d+), (-?\\d+)\\)").matcher(found);
            if (!m.find()) return "not checked";
            int cw = Integer.parseInt(m.group(3)) - Integer.parseInt(m.group(1)), ch = Integer.parseInt(m.group(4)) - Integer.parseInt(m.group(2));
            if (cw == 0 && ch == 0) return "ok";
            return cw == w && ch == h ? "ok" : "wrong: crop " + cw + "x" + ch + ", picture " + w + "x" + h;
        } catch (Throwable t) { return "not checked"; }
    }

    private static boolean set(Context c, WallpaperManager wm, String name, int flag) throws Exception {
        File f = new File(c.getFilesDir(), "wp/" + name + ".png");
        if (!f.exists()) return false;
        Bitmap b = BitmapFactory.decodeFile(f.getPath());
        if (b == null) return false;
        setHome(c, wm, b, flag);
        b.recycle();
        return true;
    }

    /** Sets the pictures for the current part of the day and place. Only when something changed, unless force. */
    static boolean scheduled(Context c) {
        try {
            JobScheduler js = c.getSystemService(JobScheduler.class);
            if (js != null) for (JobInfo j : js.getAllPendingJobs()) if (j.getId() == JOB_ID) return true;
        } catch (Throwable ignored) { }
        return false;
    }

    static String apply(Context c, boolean force) {
        SharedPreferences sp = WallpaperMaker.sp(c);
        try { sp.edit().putLong("dnTry", System.currentTimeMillis()).apply(); } catch (Throwable ignored) { }
        try {
            double[] p = loc(c);
            String mode = isDay(p[0], p[1]) ? "day" : "night";
            float[] d = new float[1];
            android.location.Location.distanceBetween(p[0], p[1], HOME_LAT, HOME_LON, d);
            boolean pic = d[0] < HOME_KM * 1000f;
            String kind = pic ? "pic" : "live";
            boolean sky = sp.getInt("lockSky", 0) == 0 || sp.getInt("panoLock", 0) == 1;
            boolean moved = false;
            if (!pic && sp.contains("dnLat")) {
                float[] m = new float[1];
                android.location.Location.distanceBetween(sp.getFloat("dnLat", 0), sp.getFloat("dnLon", 0), p[0], p[1], m);
                moved = m[0] > REDRAW_KM * 1000f;
            }
            if (!force && mode.equals(sp.getString("dnMode", "")) && kind.equals(sp.getString("dnKind", "")) && !moved
                    && (pic || sp.contains("dnLat"))) {
                if (sky && System.currentTimeMillis() - sp.getLong("skyAt", 0) > 10 * 60_000L) return SkyScene.applyLock(c, p[0], p[1]);
                return "already " + mode + " " + kind;
            }
            WallpaperManager wm = WallpaperManager.getInstance(c);
            String msg;
            if (pic) {
                boolean h = set(c, wm, "home_" + mode, WallpaperManager.FLAG_SYSTEM);
                boolean l = sky || set(c, wm, "lock_" + mode, WallpaperManager.FLAG_LOCK);
                msg = mode + " wallpapers set (Sahyadri pictures)";
                if (!h || !l) {   // a picture file is missing: draw the live terrain map for that screen instead of leaving the old look
                    boolean day = mode.equals("day");
                    if (!h) {
                        Bitmap home = TerrainMaker.draw(c, p[0], p[1], day, 10, WallpaperMaker.sp(c).getBoolean("card", false), null);
                        setHome(c, wm, home, WallpaperManager.FLAG_SYSTEM);
                        home.recycle();
                    }
                    if (!l) {
                        Bitmap lock = TerrainMaker.draw(c, p[0], p[1], day, 9, false, null);
                        setHome(c, wm, lock, WallpaperManager.FLAG_LOCK);
                        lock.recycle();
                    }
                    msg = mode + " wallpapers set (no " + (!h ? "home" : "lock") + " " + mode + " picture file: live terrain used)";
                }
            } else {
                boolean day = mode.equals("day");
                Bitmap home = TerrainMaker.draw(c, p[0], p[1], day, 10, WallpaperMaker.sp(c).getBoolean("card", false), null);
                setHome(c, wm, home, WallpaperManager.FLAG_SYSTEM);
                home.recycle();
                if (!sky) {
                    Bitmap lock = TerrainMaker.draw(c, p[0], p[1], day, 9, false, null);
                    setHome(c, wm, lock, WallpaperManager.FLAG_LOCK);
                    lock.recycle();
                }
                msg = mode + " live terrain wallpapers set";
            }
            if (sky) msg += "; " + SkyScene.applyLock(c, p[0], p[1]);
            sp.edit().putString("dnMode", mode).putString("dnKind", kind).putFloat("dnLat", (float) p[0]).putFloat("dnLon", (float) p[1])
                    .putLong("dnAt", System.currentTimeMillis()).putString("dnMsg", msg).remove("dnErr").apply();
            return msg;
        } catch (Throwable t) {
            String m = "Failed: " + t;
            sp.edit().putString("dnErr", m).apply();
            return m;
        }
    }

    /** Test hook: adb shell su -c "am broadcast -n com.netspeed.xposed/.DayNight\$Cmd --ef lat 12.97 --ef lon 77.59 --ez day true --ei z 10 --ez card true". Saves files/live_prev.png. */
    public static class Cmd extends android.content.BroadcastReceiver {
        @Override
        public void onReceive(Context c, android.content.Intent i) {
            final android.content.BroadcastReceiver.PendingResult pr = goAsync();
            final Context ctx = c.getApplicationContext();
            final double lat = i.getFloatExtra("lat", 18.648f), lon = i.getFloatExtra("lon", 73.742f);
            final boolean day = i.getBooleanExtra("day", true), card = i.getBooleanExtra("card", true), apply = i.getBooleanExtra("apply", false);
            final int z = i.getIntExtra("z", 10);
            new Thread(() -> {
                try {
                    long t0 = System.currentTimeMillis();
                    if (i.getBooleanExtra("applysky", false)) { android.util.Log.e("FieldAtlasWp", SkyScene.applyLock(ctx, lat, lon)); return; }
                    if (i.getBooleanExtra("sky", false)) {   // test: draw the night sky for a given time (--el ms), save files/sky_prev.jpg
                        long ms = i.getLongExtra("ms", System.currentTimeMillis());
                        Bitmap sb = (Bitmap) SkyScene.draw(1080, 2280, lat, lon, ms, 180f)[0];
                        try (java.io.FileOutputStream fo = new java.io.FileOutputStream(new File(ctx.getFilesDir(), "sky_prev.jpg"))) { sb.compress(Bitmap.CompressFormat.JPEG, 88, fo); }
                        sb.recycle();
                        android.util.Log.e("FieldAtlasWp", "sky preview ok");
                        return;
                    }
                    TerrainMaker.Info info = new TerrainMaker.Info();
                    Bitmap b = TerrainMaker.draw(ctx, lat, lon, day, z, card, info);
                    try (java.io.FileOutputStream fo = new java.io.FileOutputStream(new File(ctx.getFilesDir(), "live_prev.jpg"))) {
                        b.compress(Bitmap.CompressFormat.JPEG, 88, fo);
                    }
                    if (apply) {
                        WallpaperManager wm = WallpaperManager.getInstance(ctx);
                        wm.setBitmap(b, new android.graphics.Rect(0, 0, b.getWidth(), b.getHeight()), true, WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK);
                    }
                    android.util.Log.e("FieldAtlasWp", "live preview ok " + (System.currentTimeMillis() - t0) + " ms forest=" + info.forestKm + " wet=" + info.wetKm + " (" + info.wetCount + ") relief=" + info.reliefMin + ".." + info.reliefMax);
                    b.recycle();
                } catch (Throwable t) { android.util.Log.e("FieldAtlasWp", "live preview failed: " + t, t); }
                finally { pr.finish(); }
            }).start();
        }
    }

    @Override
    public boolean onStartJob(JobParameters p) {
        final Context c = getApplicationContext();
        new Thread(() -> {
            try { if (WallpaperMaker.sp(c).getBoolean("daynight", false)) apply(c, false); }
            catch (Throwable ignored) { }
            finally { jobFinished(p, false); }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { return true; }
}
