package com.netspeed.xposed;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.hardware.SensorManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The 360 degree view: sky, sun, moon, stars, planets, Milky Way, the real ridges all round in three hazy layers, named
 * peaks at their true direction, and a compass tape. One drawing used by the live wallpaper and by the viewer page.
 * Terrain heights are stretched 6x so that a ridge 1 degree above the horizon can be seen; the sky is not.
 */
final class PanoDraw {
    static final float VEX = 6f;
    private float vexMax = 12f;       // the most a hill can rise on screen (degrees), so near hills still leave room for their names

    /** Real elevation angle to the shown one: stretched VEX times, but soft-capped so a close hill cannot fill the sky. */
    private double vx(double a) {
        if (a <= 0) return a * VEX;
        final double A0 = 0.8, S = 1.5;                       // straight 6x up to 0.8 degrees, then it eases off (log) so close hills keep their shape
        if (a <= A0) return a * VEX;
        return A0 * VEX + VEX * S * Math.log(1 + (a - A0) / S);
    }
    private static final double LAT_FALLBACK = 18.65;

    final PanoData d;
    static volatile float visKm = 0f;          // how far you can see today (from the air quality), 0 = unknown
    static volatile String towerRaw = "";      // SIM towers: slot#lat#lon#label;... shared by the status bar
    float cloud = 0f;                         // 0 clear .. 1 overcast
    PanoData.Pk selected;
    /** Labels drawn in the last frame, for taps: {RectF, PanoData.Pk}. */
    final List<Object[]> hit = new ArrayList<>();

    /** Switches: full = the app viewer (everything), otherwise the lock-screen wallpaper (sky and sun/moon below the horizon only). */
    boolean full = false, cons = true, towns = true;
    boolean ground3d = false;                 // the tilted 3D ground with places and hanging labels (lock screen)
    private Bitmap reliefBmp;
    float ghostLimit = -1f;                   // things below the horizon are drawn only above this y; negative = not at all
    float pillY = -1f;                        // y of the "tilt down" pill in the viewer, negative = none
    String selBody;                           // key of the tapped star or planet ("P2", "S5")
    /** Stars and planets drawn in the last frame, for taps: {RectF, key}. */
    final List<Object[]> hitBody = new ArrayList<>();

    private final double[][] plG = new double[7][];
    private final double[][] plA = new double[7][];
    private final float[] sAlt = new float[SkyObjects.STARS.length], sAz = new float[SkyObjects.STARS.length];
    private final float[] dra = new float[170], ddec = new float[170];
    private Bitmap dotDark;
    private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<Object[]> townL;
    private long msNow;
    private double latNow, lonNow;
    private double sunAltNow;
    private float tapeYNow;

    // set each frame
    private int W, H;
    private float ppd, s, hf, heading, pitch;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint add = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint spr = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap dotMw, dotCity;
    private final float[] fra = new float[1600], fdec = new float[1600], fmag = new float[1600];
    private final float[] mra = new float[2600], mdec = new float[2600], mbr = new float[2600];

    PanoDraw(PanoData data) {
        d = data;
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        add.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
        Random r = new Random(11);
        for (int i = 0; i < fra.length; i++) {
            fra[i] = r.nextFloat() * 360f;
            fdec[i] = (float) Math.toDegrees(Math.asin(r.nextDouble() * 2 - 1));
            fmag[i] = 3.6f + r.nextFloat() * 2f;
        }
        for (int i = 0; i < mra.length; i++) {
            double l = r.nextDouble() * 360, b = r.nextGaussian() * 6.0;
            double[] eq = galToEq(l, b);
            mra[i] = (float) eq[0]; mdec[i] = (float) eq[1];
            double near = Math.cos(Math.toRadians(l)) * 0.5 + 0.5;          // brighter towards the galactic centre
            mbr[i] = (float) ((0.35 + 0.65 * near) * Math.exp(-b * b / 90.0));
        }
        Random r2 = new Random(5);
        for (int i = 0; i < dra.length; i++) {      // the dark dust lanes (Great Rift) along the galactic plane
            double l = 8 + r2.nextDouble() * 64, b = r2.nextGaussian() * 1.3 + 0.8 * Math.sin(l / 7.0);
            double[] eq = galToEq(l, b);
            dra[i] = (float) eq[0]; ddec[i] = (float) eq[1];
        }
        dotDark = soft(64, Color.BLACK);
        dash.setStyle(Paint.Style.STROKE);
        dotMw = soft(64, Color.rgb(170, 180, 215));
        dotCity = soft(64, Color.rgb(255, 150, 70));
    }

    private static Bitmap soft(int n, int col) {
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint q = new Paint(Paint.ANTI_ALIAS_FLAG);
        q.setShader(new RadialGradient(n / 2f, n / 2f, n / 2f, Color.argb(255, Color.red(col), Color.green(col), Color.blue(col)), Color.argb(0, Color.red(col), Color.green(col), Color.blue(col)), Shader.TileMode.CLAMP));
        c.drawCircle(n / 2f, n / 2f, n / 2f, q);
        return b;
    }

    private static double[] galToEq(double l, double b) {
        double aG = Math.toRadians(192.85948), dG = Math.toRadians(27.12825), lN = Math.toRadians(122.93192);
        double lr = Math.toRadians(l), br = Math.toRadians(b);
        double sd = Math.sin(dG) * Math.sin(br) + Math.cos(dG) * Math.cos(br) * Math.cos(lN - lr);
        double dec = Math.asin(sd);
        double y = Math.cos(br) * Math.sin(lN - lr);
        double x = Math.sin(br) * Math.cos(dG) - Math.cos(br) * Math.sin(dG) * Math.cos(lN - lr);
        double ra = Math.toDegrees(aG + Math.atan2(y, x));
        ra %= 360; if (ra < 0) ra += 360;
        return new double[]{ra, Math.toDegrees(dec)};
    }

    // ------------------------------------------------------------------ sensors

    /** {heading of the back camera (deg, true north), its height angle (deg)} from a rotation-vector sample. */
    static float[] orient(float[] rotVec, float declination) {
        float[] R = new float[9];
        SensorManager.getRotationMatrixFromVector(R, rotVec);
        return orientR(R, declination);
    }

    /** Same, from a plain accelerometer + compass reading (no gyro fusion), which can disagree with the fused sensor. */
    static float[] orientAm(float[] acc, float[] mag, float declination) {
        float[] R = new float[9];
        if (!SensorManager.getRotationMatrix(R, null, acc, mag)) return null;
        return orientR(R, declination);
    }

    static float[] orientR(float[] R, float declination) {
        double e = -R[2], n = -R[5], u = -R[8];
        double pitch = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, u))));
        double hx = e, hy = n;
        if (Math.abs(pitch) > 70) { hx = pitch < 0 ? R[1] : -R[1]; hy = pitch < 0 ? R[4] : -R[4]; }   // lying flat: the top of the phone is "ahead"
        double hd = Math.toDegrees(Math.atan2(hx, hy)) + declination;
        hd = ((hd % 360) + 360) % 360;
        return new float[]{(float) hd, (float) pitch};
    }

    static double wrap(double a) { return ((a + 540) % 360 + 360) % 360 - 180; }

    static String compass(double az) {
        String[] n = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        return n[(int) (Math.round((((az % 360) + 360) % 360) / 45.0) % 8)];
    }

    // ------------------------------------------------------------------ colours

    private static int lerp(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        return Color.rgb((int) (Color.red(a) * (1 - t) + Color.red(b) * t), (int) (Color.green(a) * (1 - t) + Color.green(b) * t), (int) (Color.blue(a) * (1 - t) + Color.blue(b) * t));
    }

    private static final double[] SA = {-18, -12, -6, -1, 6, 20};
    private static final int[] ZEN = {Color.rgb(6, 9, 26), Color.rgb(10, 16, 44), Color.rgb(24, 38, 90), Color.rgb(60, 90, 150), Color.rgb(60, 120, 200), Color.rgb(52, 112, 198)};
    private static final int[] HOR = {Color.rgb(24, 30, 60), Color.rgb(40, 48, 86), Color.rgb(176, 110, 96), Color.rgb(255, 160, 90), Color.rgb(200, 205, 220), Color.rgb(208, 226, 236)};

    private static int[] sky(double alt) {
        if (alt <= SA[0]) return new int[]{ZEN[0], HOR[0]};
        for (int i = 1; i < SA.length; i++) if (alt <= SA[i]) {
            float t = (float) ((alt - SA[i - 1]) / (SA[i] - SA[i - 1]));
            return new int[]{lerp(ZEN[i - 1], ZEN[i], t), lerp(HOR[i - 1], HOR[i], t)};
        }
        return new int[]{ZEN[SA.length - 1], HOR[SA.length - 1]};
    }

    // ------------------------------------------------------------------ projection

    private float px(double az, double elev) {
        return (float) (W / 2.0 + wrap(az - heading) * Math.cos(Math.toRadians(Math.max(-80, Math.min(80, elev)))) * ppd);
    }

    private float py(double elev) { return H * hf - (float) ((elev - pitch) * ppd); }

    // ------------------------------------------------------------------ the picture

    /**
     * @param hfrac    where the horizon sits when the phone looks level (0.56 = a bit below the middle)
     * @param topLimit labels stay below this y
     * @param tapeY    y of the compass tape, or a negative number for none
     * @param maxLabels how many peak names at most
     * @param hint     small line under the tape ("" for none)
     */
    void render(Canvas cv, int w, int h, long ms, double lat, double lon, float head, float pit, float hfrac, float topLimit, float tapeY, int maxLabels, String hint) {
        W = w; H = h; s = w / 1080f; ppd = w / 68f; hf = hfrac; heading = head; pitch = pit;
        Astro.Pos sun = Astro.sun(ms, lat, lon);
        Astro.Moon moon = Astro.moon(ms, lat, lon);
        double lst = SkyObjects.lst(ms, lon);
        float dark = (float) Math.max(0, Math.min(1, (-sun.alt - 3) / 12.0));
        float lt = (float) Math.max(0, Math.min(1, (sun.alt + 10) / 16.0));
        float lit = (float) Math.max(0, Math.min(1, (sun.alt + 8) / 14.0));
        float yh = py(0);

        // sky
        int[] sc = sky(sun.alt);
        float grey = Math.min(0.6f, cloud * 0.65f) * lit;
        int zen = lerp(sc[0], grayOf(sc[0]), grey), hor = lerp(sc[1], grayOf(sc[1]), grey);
        p.setShader(new LinearGradient(0, yh, 0, yh - 50 * ppd, hor, zen, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, W, H, p);
        p.setShader(null);

        msNow = ms; latNow = lat; lonNow = lon; sunAltNow = sun.alt;
        for (int i = 0; i < sAlt.length; i++) {
            Object[] st = SkyObjects.STARS[i];
            double[] aa = SkyObjects.altAz((Double) st[1] * 15.0, (Double) st[2], lst, lat);
            sAlt[i] = (float) aa[0]; sAz[i] = (float) aa[1];
        }
        for (int i = 0; i < 7; i++) {
            plG[i] = PanoSky.geo(i, ms);
            plA[i] = SkyObjects.altAz(plG[i][0], plG[i][1], lst, lat);
        }
        if (dark > 0.1f) {   // faint green airglow along the horizon
            int ac = Color.argb((int) (46 * dark), 30, 120, 88);
            p.setShader(new LinearGradient(0, yh, 0, yh - 9 * ppd, ac, Color.argb(0, 30, 120, 88), Shader.TileMode.CLAMP));
            cv.drawRect(0, yh - 9 * ppd, W, yh, p);
            p.setShader(null);
        }

        // glow around the Sun
        if (sun.alt > -14) {
            float low = (float) Math.max(0, Math.min(1, 1 - sun.alt / 25.0));
            float gx = px(sun.az, sun.alt), gy = py(sun.alt), gr = ppd * (26 + 34 * low);
            int gc = lerp(Color.rgb(255, 245, 215), Color.rgb(255, 150, 70), low);
            int ga = (int) (150 * Math.max(0, Math.min(1, (sun.alt + 14) / 14.0)) * (1 - 0.6f * cloud));
            p.setShader(new RadialGradient(gx, gy, gr, Color.argb(ga, Color.red(gc), Color.green(gc), Color.blue(gc)), Color.argb(0, Color.red(gc), Color.green(gc), Color.blue(gc)), Shader.TileMode.CLAMP));
            cv.drawRect(0, 0, W, H, p);
            p.setShader(null);
        }

        twilight(cv, sun, yh);

        // night sky
        hitBody.clear();
        if (dark > 0.02f) nightSky(cv, ms, lat, lst, dark, sun);

        // moon
        if (moon.alt > -4) {
            float mr = 27 * s;
            moonDraw(cv, px(moon.az, moon.alt), py(moon.alt), mr, moon, sun, Math.max(dark, 0.45f) * (1 - 0.5f * cloud));
        }
        // sun disc
        if (sun.alt > -2) {
            float low = (float) Math.max(0, Math.min(1, 1 - sun.alt / 20.0));
            p.setColor(lerp(Color.rgb(255, 250, 225), Color.rgb(255, 190, 110), low));
            p.setAlpha((int) (255 * (1 - 0.5f * cloud)));
            cv.drawCircle(px(sun.az, sun.alt), py(sun.alt), (34 + 8 * low) * s, p);
            p.setAlpha(255);
        }
        clouds(cv, sun, yh, lit);

        if (ground3d && d.relShade != null && d.relCol != null) {
            cv.save();
            cv.clipRect(0, 0, W, yh + 2 * s);          // hills above the horizon stay; the land below it becomes the 3D ground
            ridges(cv, lt, sun.alt);
            cv.restore();
            ground(cv, yh, lt);
        } else ridges(cv, lt, sun.alt);
        below(cv, ms, lat, lon, sun, moon, yh);

        // peak names
        labels(cv, lt, topLimit, maxLabels);
        if (tapeY >= 0 && !full) visibilityChip(cv, tapeY + 14 * s, lt);   // in the sky just above the compass tape, clear of the peak names

        // compass tape and hints
        if (tapeY >= 0) {
            tapeYNow = tapeY;
            tape(cv, tapeY, lt);
            float yy = tapeY + 62 * s;
            tapeMarks(cv, ms, lat, lon, sun, yy, lt);
            if (selected != null) {
                double da = wrap(selected.az - heading);
                String t = selected.name + (Math.abs(da) < 2 ? " · straight ahead" : String.format(java.util.Locale.US, " · %.0f° %s", Math.abs(da), da > 0 ? "right" : "left"));
                text(cv, t, W / 2f, yy + 38 * s, 27 * s, true, Color.rgb(255, 205, 130), Paint.Align.CENTER, lt);
                float ax = W / 2f + (da > 0 ? 1 : -1) * (p.measureText(t) / 2f + 26 * s);
                if (Math.abs(da) >= 2) {
                    Path tri = new Path();
                    float sg = da > 0 ? 1 : -1;
                    tri.moveTo(ax - sg * 9 * s, yy + 14 * s); tri.lineTo(ax + sg * 9 * s, yy + 26 * s); tri.lineTo(ax - sg * 9 * s, yy + 38 * s); tri.close();
                    p.setColor(Color.rgb(255, 170, 90)); cv.drawPath(tri, p);
                }
            } else if (!hint.isEmpty()) {
                text(cv, hint, W / 2f, yy + 36 * s, 22 * s, false, lt > 0.5f ? Color.WHITE : Color.rgb(190, 198, 225), Paint.Align.CENTER, lt);
            }
        }
    }

    /** Warm glow on the side of the sky where the Sun rises or sets, and a faint pink band opposite. */
    private void twilight(Canvas cv, Astro.Pos sun, float yh) {
        double a = sun.alt;
        float k = a < -8 ? 0f : a < -1 ? (float) ((a + 8) / 7.0) : (float) Math.max(0, (12 - a) / 13.0);
        if (k <= 0.01f) return;
        k *= 1f - 0.55f * cloud;
        cv.save();
        cv.clipRect(0, 0, W, yh);
        float gx = px(sun.az, 0);
        int warm = lerp(Color.rgb(255, 110, 70), Color.rgb(255, 196, 130), (float) Math.max(0, Math.min(1, a / 10.0)));
        float r = 24 * ppd;
        cv.save(); cv.scale(3.2f, 1f, gx, yh);
        p.setShader(new RadialGradient(gx, yh, r, Color.argb((int) (135 * k), Color.red(warm), Color.green(warm), Color.blue(warm)), Color.argb(0, Color.red(warm), Color.green(warm), Color.blue(warm)), Shader.TileMode.CLAMP));
        cv.drawCircle(gx, yh, r, p);
        p.setShader(null); cv.restore();
        if (a < 4 && a > -7) {   // the pink "belt of Venus" opposite the Sun
            float ox = px(sun.az + 180, 0), r2 = 9 * ppd, k2 = k * (float) Math.max(0, Math.min(1, (a + 7) / 5.0));
            cv.save(); cv.scale(4f, 1f, ox, yh);
            p.setShader(new RadialGradient(ox, yh, r2, Color.argb((int) (70 * k2), 255, 160, 190), Color.argb(0, 255, 160, 190), Shader.TileMode.CLAMP));
            cv.drawCircle(ox, yh, r2, p);
            p.setShader(null); cv.restore();
        }
        cv.restore();
    }

    /** Soft clouds placed by the real cloud cover; white by day, orange near a low Sun, dim grey-blue at night. */
    private void clouds(Canvas cv, Astro.Pos sun, float yh, float lit) {
        if (cloud < 0.06f) return;
        int n = 3 + Math.round(cloud * 15);
        double drift = (msNow / 60000.0) * 0.05;
        cv.save();
        cv.clipRect(0, 0, W, yh);
        for (int i = 0; i < n; i++) {
            double az = (i * 137.508 + drift) % 360;
            double alt = 6 + (i * 37) % 41;
            float size = (0.6f + ((i * 53) % 10) / 10f) * ppd * (5 + 6 * cloud);
            float x = px(az, alt), y = py(alt);
            if (x < -size * 2 || x > W + size * 2 || y < -size || y > yh + size) continue;
            int day = Color.rgb(255, 255, 255), night = Color.rgb(62, 72, 108);
            int col = lerp(night, day, lit);
            if (sun.alt < 10 && sun.alt > -8 && Math.abs(wrap(az - sun.az)) < 80) col = lerp(col, Color.rgb(255, 178, 130), (float) Math.max(0, Math.min(1, (10 - sun.alt) / 14.0)) * lit);
            int a = (int) ((46 + 50 * cloud) * (0.45f + 0.55f * lit));
            for (int j = 0; j < 5; j++) {
                float cx = x + (j - 2) * size * 0.5f, cy = y + (((i * 31 + j * 17) % 7) - 3) * size * 0.06f;
                float rr = size * (0.45f + 0.1f * ((i + j) % 4));
                cv.save(); cv.scale(1f, 0.42f, cx, cy);
                p.setShader(new RadialGradient(cx, cy, rr, Color.argb(a, Color.red(col), Color.green(col), Color.blue(col)), Color.argb(0, Color.red(col), Color.green(col), Color.blue(col)), Shader.TileMode.CLAMP));
                cv.drawCircle(cx, cy, rr, p);
                p.setShader(null); cv.restore();
            }
        }
        cv.restore();
    }

    /** One line: how far you can see today, and which named peaks in view are beyond that. */
    private void visibilityChip(Canvas cv, float yh, float lt) {
        float vis = visKm;
        if (vis <= 0) return;
        StringBuilder far = new StringBuilder();
        int cnt = 0;
        for (PanoData.Pk k : d.peaks) {
            if (k.km > vis * 1.15 && Math.abs(wrap(k.az - heading)) < 34 && cnt < 2) { if (cnt > 0) far.append(", "); far.append(k.name); cnt++; }
        }
        String t = "Visibility today ~" + Math.round(vis) + " km" + (cnt > 0 ? " \u00b7 " + far + " faint" : "");
        p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD)); p.setTextSize(24 * s);
        while (t.length() > 12 && p.measureText(t) > W - 120 * s) t = t.substring(0, t.length() - 2) + "\u2026";
        float w = p.measureText(t) + 40 * s;
        RectF r = new RectF(W / 2f - w / 2f, yh - 66 * s, W / 2f + w / 2f, yh - 14 * s);
        p.setColor(Color.argb(lt > 0.5f ? 130 : 160, 8, 14, 30)); cv.drawRoundRect(r, 26 * s, 26 * s, p);
        text(cv, t, W / 2f, yh - 33 * s, 24 * s, true, Color.rgb(232, 238, 250), Paint.Align.CENTER, 0);
    }

    private static String kmTxt(double km, double az) {
        return String.format(java.util.Locale.US, km < 10 ? "%.1f km \u00b7 %s" : "%.0f km \u00b7 %s", km, PanoSky.dir(az));
    }

    private static int grayOf(int c0) {
        int g = (int) (Color.red(c0) * 0.3f + Color.green(c0) * 0.59f + Color.blue(c0) * 0.11f);
        return Color.rgb(g, g, Math.min(255, g + 6));
    }

    private void text(Canvas cv, String t, float x, float y, float size, boolean bold, int col, Paint.Align al, float lt) {
        p.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        p.setTextSize(size); p.setTextAlign(al);
        p.setShadowLayer(4 * s, 0, 0, lt > 0.55f ? Color.argb(120, 20, 30, 60) : Color.argb(200, 0, 0, 0));
        p.setColor(col);
        cv.drawText(t, x, y, p);
        p.setShadowLayer(0, 0, 0, 0);
        p.setTextAlign(Paint.Align.LEFT);
    }

    // ------------------------------------------------------------------ night sky

    private boolean off(float x, float y, float m) { return x < -m || x > W + m || y < -m || y > H + m; }

    private void nightSky(Canvas cv, long ms, double lat, double lst, float dark, Astro.Pos sun) {
        float cl = 1f - 0.65f * cloud;
        // Milky Way: soft dots along the galactic plane
        for (int i = 0; i < mra.length; i++) {
            double[] aa = SkyObjects.altAz(mra[i], mdec[i], lst, lat);
            if (aa[0] < 1) continue;
            float x = px(aa[1], aa[0]), y = py(aa[0]);
            if (x < -40 || x > W + 40 || y < -40 || y > H) continue;
            float a = 17f * mbr[i] * dark * cl * (float) Math.min(1, aa[0] / 12.0);
            if (a < 1) continue;
            spr.setAlpha((int) Math.min(255, a));
            float r = 34 * s;
            cv.drawBitmap(dotMw, null, new RectF(x - r, y - r, x + r, y + r), spr);
        }
        // dark dust lanes across the bright band
        for (int i = 0; i < dra.length; i++) {
            double[] aa = SkyObjects.altAz(dra[i], ddec[i], lst, lat);
            if (aa[0] < 1) continue;
            float x = px(aa[1], aa[0]), y = py(aa[0]);
            if (x < -40 || x > W + 40 || y < -40 || y > H) continue;
            spr.setAlpha((int) Math.min(255, 30f * dark * cl * (float) Math.min(1, aa[0] / 12.0)));
            float r = 24 * s;
            cv.drawBitmap(dotDark, null, new RectF(x - r, y - r, x + r, y + r), spr);
        }
        spr.setAlpha(255);
        // faint stars
        for (int i = 0; i < fra.length; i++) {
            double[] aa = SkyObjects.altAz(fra[i], fdec[i], lst, lat);
            if (aa[0] < 1) continue;
            float x = px(aa[1], aa[0]), y = py(aa[0]);
            if (x < 0 || x > W || y < 0 || y > H) continue;
            p.setColor(Color.argb((int) (150 * dark * cl * (1.0 - (fmag[i] - 3.6) / 3.5)), 225, 230, 255));
            cv.drawCircle(x, y, 1.3f * s, p);
        }
        // constellation lines and names
        if (cons) {
            p.setStrokeWidth(Math.max(1.2f, 1.6f * s));
            for (PanoSky.Con c : PanoSky.CONS) {
                float cx = 0, cy = 0; int n = 0;
                for (int[] sg : c.seg) {
                    if (sAlt[sg[0]] < -1 || sAlt[sg[1]] < -1) continue;
                    float x1 = px(sAz[sg[0]], sAlt[sg[0]]), y1 = py(sAlt[sg[0]]), x2 = px(sAz[sg[1]], sAlt[sg[1]]), y2 = py(sAlt[sg[1]]);
                    if ((x1 < -20 && x2 < -20) || (x1 > W + 20 && x2 > W + 20)) continue;
                    p.setColor(Color.argb((int) (105 * dark * cl), 150, 175, 255));
                    cv.drawLine(x1, y1, x2, y2, p);
                }
                for (int si : c.stars) {
                    if (sAlt[si] < 3) continue;
                    float x = px(sAz[si], sAlt[si]), y = py(sAlt[si]);
                    if (x < 0 || x > W || y < 0 || y > H) continue;
                    cx += x; cy += y; n++;
                }
                if (n > 0 && n * 2 >= c.stars.length) text(cv, c.name, cx / n, cy / n + 52 * s, 22 * s, false, Color.argb((int) (170 * dark * cl), 150, 175, 255), Paint.Align.CENTER, 0);
            }
        }
        // planets
        float cla = (float) Math.cos(Math.toRadians(latNow));
        for (int i = 0; i < 7; i++) {
            double[] aa = plA[i];
            if (aa[0] < 0.5) continue;
            float x = px(aa[1], aa[0]), y = py(aa[0]);
            if (off(x, y, 60 * s)) continue;
            float vis = dark * cl * (float) Math.min(1, aa[0] / 5.0);
            if (i == 5) vis *= 0.7f; if (i == 6) vis *= 0.45f;
            int col = PanoSky.PCOL[i];
            int cr = Color.red(col), cg = Color.green(col), cb = Color.blue(col);
            float r = PanoSky.PRAD[i] * s;
            p.setShader(new RadialGradient(x, y, r * 4.5f, Color.argb((int) (120 * vis), cr, cg, cb), Color.argb(0, cr, cg, cb), Shader.TileMode.CLAMP));
            cv.drawCircle(x, y, r * 4.5f, p);
            p.setShader(null);
            double ang = Double.NaN;
            if (i == 2 || i == 3) ang = eclAng(plG[i], lst);
            if (i == 3) {   // Saturn's rings: back half, planet, front half
                double ro = Math.max(0.14, PanoSky.ringOpen(msNow));
                float R1 = 15 * s, R2 = 21 * s;
                cv.save(); cv.translate(x, y); cv.rotate((float) ang);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.6f * s); p.setColor(Color.argb((int) (230 * vis), cr, cg, cb));
                RectF o1 = new RectF(-R1, (float) (-R1 * ro), R1, (float) (R1 * ro)), o2 = new RectF(-R2, (float) (-R2 * ro), R2, (float) (R2 * ro));
                cv.drawArc(o1, 180, 180, false, p); cv.drawArc(o2, 180, 180, false, p);
                p.setStyle(Paint.Style.FILL); p.setColor(Color.argb((int) (255 * vis), cr, cg, cb)); cv.drawCircle(0, 0, r, p);
                p.setStyle(Paint.Style.STROKE); p.setColor(Color.argb((int) (230 * vis), cr, cg, cb));
                cv.drawArc(o1, 0, 180, false, p); cv.drawArc(o2, 0, 180, false, p);
                p.setStyle(Paint.Style.FILL);
                cv.restore();
            } else if ((i == 0 || i == 4) && plG[i][2] < 0.97) {
                Astro.Pos sn = Astro.sun(msNow, latNow, lonNow);
                phaseDisc(cv, x, y, r, plG[i][2], px(sn.az, sn.alt), py(sn.alt), col, vis);
            } else {
                p.setColor(Color.argb((int) (255 * vis), cr, cg, cb));
                cv.drawCircle(x, y, r, p);
            }
            if (i == 2) {   // Jupiter's four moons, spread out so they can be seen
                double[][] mo = PanoSky.jup(msNow);
                float ca = (float) Math.cos(Math.toRadians(ang)), sa = (float) Math.sin(Math.toRadians(ang));
                p.setColor(Color.argb((int) (255 * vis), 255, 250, 235));
                for (int q = 0; q < 4; q++) {
                    float off = (float) (-mo[q][0] * 2.1 * s);
                    cv.drawCircle(x + ca * off, y + sa * off, 2.2f * s, p);
                }
            }
            if (PanoSky.PMAG[i] < 6.5f) text(cv, PanoSky.PL[i], x + r + 12 * s + (i == 3 ? 18 * s : 0), y + 8 * s, 21 * s, false, Color.argb((int) (225 * vis), 255, 232, 190), Paint.Align.LEFT, 0);
            String key = "P" + i;
            if (key.equals(selBody)) ring(cv, x, y);
            hitBody.add(new Object[]{new RectF(x - 36 * s, y - 36 * s, x + 36 * s, y + 36 * s), key});
        }
        // named stars
        for (int si = 0; si < SkyObjects.STARS.length; si++) {
            Object[] st = SkyObjects.STARS[si];
            if (sAlt[si] < 0.5) continue;
            float x = px(sAz[si], sAlt[si]), y = py(sAlt[si]);
            if (x < 0 || x > W || y < 0 || y > H) continue;
            double mag = (Double) st[3];
            float vis = dark * cl * (float) Math.min(1, sAlt[si] / 6.0);
            int col = SkyObjects.color((Character) st[4]);
            float r = (float) Math.max(1.7, (4.1 - mag) * 1.1) * s;
            p.setShader(new RadialGradient(x, y, r * 4f, Color.argb((int) (110 * vis), Color.red(col), Color.green(col), Color.blue(col)), Color.argb(0, Color.red(col), Color.green(col), Color.blue(col)), Shader.TileMode.CLAMP));
            cv.drawCircle(x, y, r * 4f, p);
            p.setShader(null);
            p.setColor(Color.argb((int) (255 * vis), Color.red(col), Color.green(col), Color.blue(col)));
            cv.drawCircle(x, y, r, p);
            if (mag < 1.2 && vis > 0.4f && sAlt[si] > 12) text(cv, (String) st[0], x + r + 10 * s, y + 8 * s, 20 * s, false, Color.argb((int) (190 * vis), 188, 208, 255), Paint.Align.LEFT, 0);
            String key = "S" + si;
            if (key.equals(selBody)) ring(cv, x, y);
            hitBody.add(new Object[]{new RectF(x - 26 * s, y - 26 * s, x + 26 * s, y + 26 * s), key});
        }
        // an occasional shooting star (real time, so it also moves while you slide the clock)
        long rt = System.currentTimeMillis();
        double ph = (rt % 40000L) / 900.0;
        if (ph < 1 && dark > 0.5f && cloud < 0.6f) {
            Random q = new Random(rt / 40000L);
            float x0 = W * (0.25f + 0.6f * q.nextFloat()), y0 = H * (0.10f + 0.18f * q.nextFloat());
            double an = Math.toRadians(20 + q.nextInt(30));
            float len = 190 * s;
            float hx = x0 + (float) (Math.cos(an) * len * ph), hy = y0 + (float) (Math.sin(an) * len * ph);
            for (int k = 0; k < 14; k++) {
                float f0 = k / 14f;
                float tx = hx - (float) (Math.cos(an) * 70 * s * f0), ty = hy - (float) (Math.sin(an) * 70 * s * f0);
                p.setColor(Color.argb((int) (255 * (1 - f0) * (1 - ph * 0.6) * dark), 255, 255, 240));
                cv.drawCircle(tx, ty, (2.6f - 1.6f * f0) * s, p);
            }
        }
    }

    private void ring(Canvas cv, float x, float y) {
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f * s); p.setColor(Color.rgb(255, 170, 90));
        cv.drawCircle(x, y, 26 * s, p);
        p.setStyle(Paint.Style.FILL);
    }

    /** Screen angle (degrees) of the ecliptic at a planet, which is also the line its moons and rings lie along. */
    private double eclAng(double[] g, double lst) {
        double[] q = PanoSky.eclToEq(g[4] + 1.0, g[5]);
        double[] a1 = SkyObjects.altAz(g[0], g[1], lst, latNow), a2 = SkyObjects.altAz(q[0], q[1], lst, latNow);
        return Math.toDegrees(Math.atan2(py(a2[0]) - py(a1[0]), px(a2[1], a2[0]) - px(a1[1], a1[0])));
    }

    /** A disc with a lit part (Venus, Mercury): bright limb towards (sx, sy). */
    private void phaseDisc(Canvas cv, float x, float y, float r, double illum, float sx, float sy, int col, float vis) {
        p.setColor(Color.argb((int) (190 * vis), 36, 40, 58));
        cv.drawCircle(x, y, r, p);
        float ang = (float) Math.toDegrees(Math.atan2(sy - y, sx - x));
        cv.save();
        cv.translate(x, y);
        cv.rotate(ang);
        RectF box = new RectF(-r - 3, -r - 3, r + 3, r + 3);
        int sv = cv.saveLayer(box, null);
        p.setColor(Color.argb((int) (255 * vis), Color.red(col), Color.green(col), Color.blue(col)));
        cv.drawCircle(0, 0, r, p);
        cv.drawRect(-r - 3, -r - 3, 0, r + 3, clear);
        float a = (float) (r * Math.abs(1 - 2 * illum));
        RectF el = new RectF(-a, -r, a, r);
        if (illum < 0.5) cv.drawOval(el, clear); else cv.drawOval(el, p);
        cv.restoreToCount(sv);
        cv.restore();
    }

    private void moonDraw(Canvas cv, float x, float y, float r, Astro.Moon m, Astro.Pos sun, float vis) {
        p.setShader(new RadialGradient(x, y, r * 4, Color.argb((int) (70 * vis), 200, 210, 235), Color.argb(0, 200, 210, 235), Shader.TileMode.CLAMP));
        cv.drawCircle(x, y, r * 4, p);
        p.setShader(null);
        p.setColor(Color.rgb(34, 38, 56));
        cv.drawCircle(x, y, r, p);
        double dx = wrap(sun.az - m.az) * Math.cos(Math.toRadians(m.alt)), dy = -(sun.alt - m.alt);
        float ang = (float) Math.toDegrees(Math.atan2(dy, dx));
        cv.save();
        cv.translate(x, y);
        cv.rotate(ang);
        RectF box = new RectF(-r - 3, -r - 3, r + 3, r + 3);
        int sv = cv.saveLayer(box, null);
        p.setColor(Color.rgb(238, 232, 214));
        cv.drawCircle(0, 0, r, p);
        cv.drawRect(-r - 3, -r - 3, 0, r + 3, clear);
        float a = (float) (r * Math.abs(1 - 2 * m.illum));
        RectF el = new RectF(-a, -r, a, r);
        if (m.illum < 0.5) cv.drawOval(el, clear);
        else cv.drawOval(el, p);
        cv.restoreToCount(sv);
        cv.restore();
    }

    // ------------------------------------------------------------------ the 3D ground (tilted map in the direction you face)

    private static final double GC = 6.0;                       // km added to the depth so the ground fills the screen
    private float gFF, gKK;

    /** Ground position (km east, km north of you) to the screen. */
    private float[] gp(double e, double n) {
        double h = Math.toRadians(heading);
        double Z = n * Math.cos(h) + e * Math.sin(h), X = e * Math.cos(h) - n * Math.sin(h);
        double Zp = Math.max(2.2, Z + GC);
        return new float[]{(float) (W / 2.0 + gFF * X / Zp), (float) (py(0) + gKK / Zp), (float) (Z)};
    }

    private float[] gpAz(double az, double km) {
        return gp(km * Math.sin(Math.toRadians(az)), km * Math.cos(Math.toRadians(az)));
    }

    private void makeRelief() {
        int n = PanoData.RN;
        int[] px = new int[n * n];
        for (int gy = 0; gy < n; gy++) for (int gx = 0; gx < n; gx++) {
            int i = gy * n + gx;
            int cc = d.relCol[i];
            float lit = 0.62f + 0.75f * ((d.relShade[i] & 255) / 255f);
            int cr = Math.min(255, (int) (((cc >> 16) & 255) * lit)), cg = Math.min(255, (int) (((cc >> 8) & 255) * lit)), cb2 = Math.min(255, (int) ((cc & 255) * lit));
            double ex = ((gx + 0.5) / n - 0.5) * 2, ny = (0.5 - (gy + 0.5) / n) * 2, rr = Math.hypot(ex, ny);
            double t = Math.max(0, Math.min(1, (rr - 0.55) / 0.45));
            int a = (int) (255 * (1 - t * t * (3 - 2 * t)));
            px[i] = (a << 24) | (cr << 16) | (cg << 8) | cb2;
        }
        reliefBmp = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888);
    }

    private void ground(Canvas cv, float yh, float lt) {
        gFF = 0.898f * W; gKK = 2.662f * H;
        int[] nb = {Color.rgb(11, 13, 24), Color.rgb(22, 30, 54), Color.rgb(24, 34, 60)};
        int[] db = {Color.rgb(92, 82, 66), Color.rgb(104, 92, 72), Color.rgb(60, 50, 36)};
        int base = lerp(nb[0], db[0], lt), mid = lerp(nb[1], db[1], lt), tint = lerp(nb[2], db[2], lt);
        // base colour under the picture, a little lighter towards you
        p.setShader(new LinearGradient(0, yh, 0, H, base, lerp(base, mid, 0.7f), Shader.TileMode.CLAMP));
        cv.drawRect(0, yh, W, H, p);
        p.setShader(null);
        if (reliefBmp == null) makeRelief();
        // the relief picture, laid on the ground and turned to the direction you face
        final int GM = 32;
        float[] v = new float[(GM + 1) * (GM + 1) * 2];
        int k = 0;
        for (int j = 0; j <= GM; j++) for (int i = 0; i <= GM; i++) {
            double e = (i / (double) GM - 0.5) * 2 * PanoData.REL_KM, nn = (0.5 - j / (double) GM) * 2 * PanoData.REL_KM;
            float[] q = gp(e, nn);
            v[k++] = q[0]; v[k++] = q[1];
        }
        float night = 1 - lt;
        float dr = 0.34f + 0.64f * lt, dg = 0.38f + 0.60f * lt, db2 = 0.58f + 0.38f * lt;       // night: dim and blue
        float[] cmv = {
                dr, 0, 0, 0, 0,
                0, dg, 0, 0, 0,
                0, 0, db2, 0, 6f * night,
                0, 0, 0, 0.94f, 0};
        Paint mp = new Paint(Paint.FILTER_BITMAP_FLAG);
        mp.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(cmv)));
        cv.save();
        cv.clipRect(0, yh, W, H);
        cv.drawBitmapMesh(reliefBmp, GM, GM, v, 0, null, 0, mp);
        cv.restore();
        // mist where the ground meets the horizon
        int mc = lerp(Color.rgb(24, 30, 52), Color.rgb(150, 168, 170), lt);
        p.setShader(new LinearGradient(0, yh, 0, yh + 190 * s, Color.argb(235, Color.red(mc), Color.green(mc), Color.blue(mc)), Color.argb(0, Color.red(mc), Color.green(mc), Color.blue(mc)), Shader.TileMode.CLAMP));
        cv.drawRect(0, yh, W, yh + 190 * s, p);
        p.setShader(null);
        // grid: distance arcs and bearing lines
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(1.2f, 1.8f * s));
        for (int km : new int[]{10, 20}) {
            Path pa = new Path();
            boolean first = true;
            for (double az = heading - 48; az <= heading + 48; az += 2) {
                float[] q = gpAz(az, km);
                if (first) { pa.moveTo(q[0], q[1]); first = false; } else pa.lineTo(q[0], q[1]);
            }
            p.setColor(Color.argb(lt > 0.5f ? 56 : 44, 255, 255, 255));
            cv.drawPath(pa, p);
        }
        p.setStyle(Paint.Style.FILL);
        groundPlaces(cv, yh, lt);
    }

    /** The pins and the lines from them to their name cards; the wallpaper calls this after laying the info cards, so they stay visible. */
    void drawPins(Canvas cv) {
        for (float[] q : pinL) {
            int col = (int) q[4];
            char kind = (char) q[5];
            float x = q[0], y = q[1], lx = q[2], ly2 = q[3];
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(3.6f * s); p.setColor(Color.argb(70, 4, 8, 18)); cv.drawLine(x, y + 6 * s, lx, ly2 - 4 * s, p);
            p.setStrokeWidth(1.5f * s); p.setColor(Color.argb(150, Color.red(col), Color.green(col), Color.blue(col))); cv.drawLine(x, y + 6 * s, lx, ly2 - 4 * s, p);
            p.setStrokeWidth(2.4f * s); p.setColor(Color.argb(230, Color.red(col), Color.green(col), Color.blue(col)));
            cv.drawOval(new RectF(x - 18 * s, y - 7 * s, x + 18 * s, y + 7 * s), p);
            p.setStrokeCap(Paint.Cap.BUTT);
            p.setStyle(Paint.Style.FILL);
            for (int pass = 0; pass < 2; pass++) {
                float g = pass == 0 ? 3f * s : 0f;
                p.setColor(pass == 0 ? Color.argb(190, 4, 8, 18) : col);
                if (kind == 's') { Path tri = new Path(); tri.moveTo(x, y + g); tri.lineTo(x - 12 * s - g, y - 24 * s - g); tri.lineTo(x + 12 * s + g, y - 24 * s - g); tri.close(); cv.drawPath(tri, p); }
                else if (kind == 'T') { Path tri = new Path(); tri.moveTo(x, y - 32 * s - g); tri.lineTo(x - 10 * s - g, y + g); tri.lineTo(x + 10 * s + g, y + g); tri.close(); cv.drawPath(tri, p); if (pass == 1) cv.drawCircle(x, y - 34 * s, 5 * s, p); }
                else if (kind == 'w' || kind == 'l' || kind == 'r' || kind == 'f') cv.drawOval(new RectF(x - 16 * s - g, y - 14 * s - g, x + 16 * s + g, y + g), p);
                else if (kind == 'd') cv.drawRect(x - 9 * s - g, y - 9 * s - g, x + 9 * s + g, y + 9 * s + g, p);
                else cv.drawCircle(x, y - 8 * s, 8 * s + g, p);
            }
        }
    }

    /** Pins on the ground at their true place and hanging name cards under the info cards. */
    private final List<float[]> pinL = new ArrayList<>();   // {x, y, label x, label y, colour, kind} of the pins, drawn later on top of the info cards

    private void groundPlaces(Canvas cv, float yh, float lt) {
        pinL.clear();
        List<Object[]> all = new ArrayList<>();                  // {name, az, km, kind}
        for (Object[] t : townList()) all.add(new Object[]{t[0], t[1], t[2], ((String) t[0]).toLowerCase(java.util.Locale.ROOT).contains("dam") ? 'd' : 't'});
        double la0 = d.lat, lo0 = d.lon, cl0 = Math.cos(Math.toRadians(la0));
        for (Object[] f : d.feats) {
            double dy = ((Double) f[1] - la0) * 111.2, dx = ((Double) f[2] - lo0) * 111.2 * cl0, km = Math.hypot(dx, dy);
            if (km < 1.5 || km > 38) continue;
            double az = Math.toDegrees(Math.atan2(dx, dy));
            all.add(new Object[]{f[0], az < 0 ? az + 360 : az, km, f[3]});
        }
        all.sort((a, b) -> Double.compare((Double) a[2], (Double) b[2]));
        List<Object[]> vis = new ArrayList<>();                  // {name, az, km, kind, x, y}
        try {   // the SIM towers you are on, at their true place
            double clT = Math.cos(Math.toRadians(latNow));
            for (String e : towerRaw.split(";")) {
                String[] f = e.split("#");
                if (f.length < 4 || vis.size() >= 2) continue;
                double tdy = (Double.parseDouble(f[1]) - latNow) * 111.2, tdx = (Double.parseDouble(f[2]) - lonNow) * 111.2 * clT, tkm = Math.hypot(tdx, tdy);
                if (tkm < 0.05 || tkm > 30) continue;
                double taz = Math.toDegrees(Math.atan2(tdx, tdy)); if (taz < 0) taz += 360;
                float[] q = gpAz(taz, tkm);
                if (q[2] < -1 || q[0] < 60 * s || q[0] > W - 60 * s) continue;
                vis.add(new Object[]{f[3], taz, tkm, 'T', q[0], Math.min(q[1], H * 0.80f)});
            }
        } catch (Throwable ignored) { }
        final int lim = vis.isEmpty() ? 4 : 3 + vis.size();
        for (int cap = 1; cap <= 2 && vis.size() < lim; cap++) for (Object[] o : all) {   // first one of each kind (wetland, river, dam, town ...), then a second
            if (vis.size() >= lim) break;
            boolean have = false;
            for (Object[] v2 : vis) if (v2[0].equals(o[0])) have = true;
            if (have) continue;
            float[] q = gpAz((Double) o[1], (Double) o[2]);
            if (q[2] < -1 || q[0] < 60 * s || q[0] > W - 60 * s || q[1] < yh + 10 * s || q[1] > H * 0.80f) continue;
            int same = 0;
            for (Object[] v2 : vis) if (v2[3].equals(o[3])) same++;
            if (same >= cap) continue;
            boolean near = false;
            for (Object[] v2 : vis) if (Math.abs((Float) v2[4] - q[0]) < 90 * s) near = true;
            if (near) continue;
            vis.add(new Object[]{o[0], o[1], o[2], o[3], q[0], q[1]});
        }
        if (vis.isEmpty()) return;
        vis.sort((a, b) -> Float.compare((Float) a[4], (Float) b[4]));
        int n = vis.size();
        float ly = H * 0.8475f;
        float gap = 8 * s, avail = W - 40 * s - (n - 1) * gap, cap = avail / n;
        float[] cws = new float[n];
        String[] nms = new String[n];
        float tot = 0;
        for (int i = 0; i < n; i++) {
            Object[] o = vis.get(i);
            String nm = (String) o[0];
            p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD)); p.setTextSize(24 * s);
            while (nm.length() > 4 && p.measureText(nm) > cap - 24 * s) nm = nm.substring(0, nm.length() - 1).trim();
            if (!nm.equals(o[0])) nm += "…";
            nms[i] = nm;
            float w1 = p.measureText(nm);
            p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL)); p.setTextSize(18 * s);
            w1 = Math.max(w1, p.measureText(kmTxt((Double) o[2], (Double) o[1])));
            cws[i] = Math.min(cap, w1 + 24 * s);
            tot += cws[i];
        }
        float cx = (W - (tot + (n - 1) * gap)) / 2f;
        for (int i = 0; i < n; i++) {
            Object[] o = vis.get(i);
            char kind = (Character) o[3];
            int col = kind == 'T' ? Color.rgb(255, 214, 120) : kind == 'd' ? Color.rgb(120, 170, 255) : kind == 'w' ? Color.rgb(120, 220, 140) : kind == 'l' ? Color.rgb(110, 220, 235)
                    : kind == 'r' ? Color.rgb(90, 160, 255) : kind == 'f' ? Color.rgb(170, 235, 255) : kind == 's' ? Color.rgb(255, 170, 90) : Color.rgb(255, 214, 150);
            float x = (Float) o[4], y = (Float) o[5];
            float cw = cws[i], lx = cx + cw / 2;
            cx += cw + gap;
            pinL.add(new float[]{x, y, lx, ly, col, kind});
            // hanging card
            RectF r = new RectF(lx - cw / 2, ly, lx + cw / 2, ly + 60 * s);
            p.setColor(Color.argb(lt > 0.5f ? 150 : 175, 8, 14, 30)); cv.drawRoundRect(r, 18 * s, 18 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2f * s); p.setColor(Color.argb(150, Color.red(col), Color.green(col), Color.blue(col))); cv.drawRoundRect(r, 18 * s, 18 * s, p);
            p.setStyle(Paint.Style.FILL);
            text(cv, nms[i], lx, ly + 27 * s, 24 * s, true, Color.WHITE, Paint.Align.CENTER, 0);
            text(cv, kmTxt((Double) o[2], (Double) o[1]), lx, ly + 51 * s, 18 * s, false, Color.rgb(215, 224, 245), Paint.Align.CENTER, 0);
        }
    }

    // ------------------------------------------------------------------ below the horizon

    /** A dashed, dim disc where a body is behind the Earth. Returns true when it is on screen. */
    private boolean ghost(Canvas cv, float x, float y, float R, int col, String l1, String l2, float lim, List<RectF> placed) {
        if (!full) R *= 0.6f;                      // on the lock screen only a small marker fits above the cards
        if (x < -R * 2 || x > W + R * 2 || y - R > lim || y + R < 0) return false;
        int cr = Color.red(col), cg = Color.green(col), cb = Color.blue(col);
        p.setShader(new RadialGradient(x, y, R * 3f, Color.argb(60, cr, cg, cb), Color.argb(0, cr, cg, cb), Shader.TileMode.CLAMP));
        cv.drawCircle(x, y, R * 3f, p);
        p.setShader(null);
        p.setColor(Color.argb(34, cr, cg, cb));
        cv.drawCircle(x, y, R, p);
        dash.setColor(Color.argb(235, cr, cg, cb)); dash.setStrokeWidth(3f * s);
        dash.setPathEffect(new DashPathEffect(new float[]{9 * s, 7 * s}, 0));
        cv.drawCircle(x, y, R + 4 * s, dash);
        if (!full) {
            if (y + R < lim && x > 40 * s && x < W - 40 * s) {
                RectF r = new RectF(x + R + 8 * s, y - 20 * s, x + R + 8 * s + 330 * s, y + 12 * s);
                if (!hits(placed, r)) { placed.add(r); text(cv, l1, x + R + 12 * s, y + 8 * s, 21 * s, true, Color.rgb(255, 226, 170), Paint.Align.LEFT, 0); }
            }
        } else if (y + R + 66 * s <= lim) {
            RectF r = new RectF(x - 230 * s, y + R + 8 * s, x + 230 * s, y + R + 66 * s);
            if (!hits(placed, r)) {
                placed.add(r);
                text(cv, l1, x, y + R + 32 * s, 25 * s, true, Color.rgb(255, 226, 170), Paint.Align.CENTER, 0);
                if (!l2.isEmpty()) text(cv, l2, x, y + R + 60 * s, 20 * s, false, Color.rgb(215, 200, 170), Paint.Align.CENTER, 0);
            }
        }
        return true;
    }

    private void below(Canvas cv, long ms, double lat, double lon, Astro.Pos sun, Astro.Moon moon, float yh) {
        if (ghostLimit < 0) return;
        float lim = ghostLimit;
        List<RectF> placed = new ArrayList<>();
        List<Object[]> missed = new ArrayList<>();           // {name, alt, az}
        if (sun.alt < -0.8) {
            double[] ev = PanoSky.events("Sun", ms, lat, lon);
            String l2 = ev[0] > 0 ? "rises " + PanoSky.hm((long) ev[0], ms) + " at " + PanoSky.dir(ev[1]) : "";
            if (!ghost(cv, px(sun.az, sun.alt), py(sun.alt), 40 * s, Color.rgb(255, 200, 110), String.format(java.util.Locale.US, "Sun · %.0f° below", -sun.alt), l2, lim, placed))
                missed.add(new Object[]{"Sun", sun.alt, sun.az});
        }
        if (moon.alt < -0.8) {
            double[] ev = PanoSky.events("Moon", ms, lat, lon);
            String l2 = ev[0] > 0 ? "rises " + PanoSky.hm((long) ev[0], ms) + " · " + Math.round(moon.illum * 100) + "% lit" : "";
            if (!ghost(cv, px(moon.az, moon.alt), py(moon.alt), 30 * s, Color.rgb(225, 225, 215), String.format(java.util.Locale.US, "Moon · %.0f° below", -moon.alt), l2, lim, placed))
                missed.add(new Object[]{"Moon", moon.alt, moon.az});
        }
        if (!full) return;
        // planets and bright stars still behind the Earth
        List<Object[]> cand = new ArrayList<>();              // {key, name, alt, az}
        for (int i = 0; i < 7; i++) if (plA[i][0] < -0.8 && plA[i][0] > -45 && PanoSky.PMAG[i] < 6f) cand.add(new Object[]{"P" + i, PanoSky.PL[i], plA[i][0], plA[i][1]});
        for (int si = 0; si < SkyObjects.STARS.length; si++) if ((Double) SkyObjects.STARS[si][3] <= 1.0 && sAlt[si] < -0.8 && sAlt[si] > -45)
            cand.add(new Object[]{"S" + si, SkyObjects.STARS[si][0], (double) sAlt[si], (double) sAz[si]});
        cand.sort((a, b) -> Double.compare((Double) b[2], (Double) a[2]));
        int shown = 0;
        for (Object[] c : cand) {
            double alt = (Double) c[2], az = (Double) c[3];
            float x = px(az, alt), y = py(alt);
            boolean drawn = false;
            if (shown < 6 && x > 60 * s && x < W - 60 * s && y > yh + 12 * s && y + 70 * s < lim) {
                RectF r = new RectF(x - 150 * s, y + 6 * s, x + 150 * s, y + 66 * s);
                if (!hits(placed, r)) {
                    placed.add(r);
                    double[] ev = PanoSky.events((String) c[0], ms, lat, lon);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.2f * s); p.setColor(Color.argb(230, 235, 238, 255));
                    cv.drawCircle(x, y, 8 * s, p);
                    p.setStyle(Paint.Style.FILL);
                    text(cv, c[1] + " · " + Math.round(-alt) + "° below", x, y + 36 * s, 21 * s, true, Color.rgb(235, 238, 255), Paint.Align.CENTER, 0);
                    if (ev[0] > 0) text(cv, "rises " + PanoSky.hm((long) ev[0], ms) + " · " + PanoSky.dir(ev[1]), x, y + 60 * s, 18 * s, false, Color.rgb(200, 204, 222), Paint.Align.CENTER, 0);
                    shown++; drawn = true;
                }
            }
            if (!drawn) missed.add(new Object[]{c[1], alt, az});
        }
        // constellations that lie just below the horizon (about to rise)
        if (cons) {
            for (PanoSky.Con c : PanoSky.CONS) {
                float cx = 0, cy = 0; int n = 0;
                for (int si : c.stars) {
                    if (sAlt[si] > -0.8 || sAlt[si] < -25) continue;
                    cx += px(sAz[si], sAlt[si]); cy += py(sAlt[si]); n++;
                }
                if (n < 2 || n < c.stars.length) continue;
                cx /= n; cy /= n;
                if (cx < 40 * s || cx > W - 40 * s || cy < yh || cy + 80 * s > lim) continue;
                RectF r = new RectF(cx - 200 * s, cy + 20 * s, cx + 200 * s, cy + 52 * s);
                if (hits(placed, r)) continue;
                placed.add(r);
                dash.setColor(Color.argb(120, 150, 175, 255)); dash.setStrokeWidth(2f * s);
                dash.setPathEffect(new DashPathEffect(new float[]{8 * s, 7 * s}, 0));
                for (int[] sg : c.seg) cv.drawLine(px(sAz[sg[0]], sAlt[sg[0]]), py(sAlt[sg[0]]), px(sAz[sg[1]], sAlt[sg[1]]), py(sAlt[sg[1]]), dash);
                for (int si : c.stars) {
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2f * s); p.setColor(Color.argb(200, 170, 190, 255));
                    cv.drawCircle(px(sAz[si], sAlt[si]), py(sAlt[si]), 5 * s, p);
                    p.setStyle(Paint.Style.FILL);
                }
                double[] ev = PanoSky.events("S" + c.stars[0], ms, lat, lon);
                text(cv, c.name + " · below" + (ev[0] > 0 ? " · rises " + PanoSky.hm((long) ev[0], ms) : ""), cx, cy + 44 * s, 20 * s, false, Color.rgb(170, 190, 255), Paint.Align.CENTER, 0);
            }
        }
        if (towns) townNames(cv, yh, lim, placed);
        // the pill that says which way to tilt for something that is off the screen
        if (pillY >= 0 && !missed.isEmpty()) {
            Object[] best = null;
            for (Object[] m : missed) if (best == null || (Double) m[1] > (Double) best[1]) best = m;
            double alt = (Double) best[1], az = (Double) best[2];
            double da = wrap(az - heading);
            String how = Math.abs(da) > 40 ? (da > 0 ? "turn right" : "turn left") : "tilt down";
            String t = best[0] + " " + Math.round(-alt) + "° below · " + how;
            p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL)); p.setTextSize(22 * s);
            float w = p.measureText(t) + 44 * s;
            RectF pr = new RectF(W / 2f - w / 2, pillY, W / 2f + w / 2, pillY + 46 * s);
            p.setColor(Color.argb(235, 20, 26, 50)); cv.drawRoundRect(pr, 23 * s, 23 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2f * s); p.setColor(Color.argb(210, 255, 190, 110)); cv.drawRoundRect(pr, 23 * s, 23 * s, p);
            p.setStyle(Paint.Style.FILL);
            text(cv, t, W / 2f, pillY + 31 * s, 22 * s, false, Color.rgb(255, 214, 150), Paint.Align.CENTER, 0);
        }
    }

    // ------------------------------------------------------------------ nearby towns and dams (names on the ground)

    private List<Object[]> townList() {
        if (townL != null) return townL;
        List<Object[]> l = new ArrayList<>();
        double la0 = d.lat, lo0 = d.lon, cl = Math.cos(Math.toRadians(la0));
        try {
            for (Object[] ct : RegionNames.CITIES) {
                double la = (Double) ct[1], lo = (Double) ct[2];
                double dy = (la - la0) * 111.2, dx = (lo - lo0) * 111.2 * cl, km = Math.hypot(dx, dy);
                if (km < 3.5 || km > 50) continue;
                double az = Math.toDegrees(Math.atan2(dx, dy));
                l.add(new Object[]{ct[0], az < 0 ? az + 360 : az, km});
            }
        } catch (Throwable ignored) { }
        try {
            for (DamAll.Hit h : DamAll.nearest(la0, lo0, 3, 50, false)) {
                double dy = (h.lat - la0) * 111.2, dx = (h.lon - lo0) * 111.2 * cl, km = Math.hypot(dx, dy);
                if (km < 2) continue;
                double az = Math.toDegrees(Math.atan2(dx, dy));
                String nm = h.name.toLowerCase(java.util.Locale.ROOT).contains("dam") ? h.name : h.name + " dam";
                l.add(new Object[]{nm, az < 0 ? az + 360 : az, km});
            }
        } catch (Throwable ignored) { }
        l.sort((a, b) -> Double.compare((Double) a[2], (Double) b[2]));
        townL = l;
        return l;
    }

    private void townNames(Canvas cv, float yh, float lim, List<RectF> placed) {
        int shown = 0, n = 0;
        for (Object[] t : townList()) {
            if (shown >= 5) break;
            float x = px((Double) t[1], 0);
            if (x < 20 * s || x > W - 20 * s) continue;
            float y = yh + (34 + (n % 3) * 42) * s;
            n++;
            String nm = t[0] + " · " + Math.round((Double) t[2]) + " km";
            p.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL)); p.setTextSize(21 * s);
            float w = p.measureText(nm);
            float x0 = Math.min(x + 10 * s, W - w - 8 * s);
            RectF r = new RectF(x - 8 * s, y - 24 * s, x0 + w + 6 * s, y + 8 * s);
            if (y + 12 * s > lim || hits(placed, r)) continue;
            placed.add(r);
            p.setColor(Color.rgb(255, 190, 110));
            cv.drawCircle(x, y - 8 * s, 4.5f * s, p);
            text(cv, nm, x0, y, 21 * s, false, Color.rgb(255, 214, 150), Paint.Align.LEFT, 0);
            shown++;
        }
    }

    // ------------------------------------------------------------------ sunrise / moonrise marks on the compass tape

    private void tapeMarks(Canvas cv, long ms, double lat, double lon, Astro.Pos sun, float yy, float lt) {
        double[] ev = PanoSky.events("Sun", ms, lat, lon);
        boolean up = sun.alt >= -0.83;
        double t = up ? ev[2] : ev[0], az = up ? ev[3] : ev[1];
        if (t > 0) mark(cv, az, (up ? "Sunset " : "Sunrise ") + Math.round(az) + "°", Color.rgb(255, 170, 90), yy, 0, lt);
        if (full) {
            double[] em = PanoSky.events("Moon", ms, lat, lon);
            boolean mu = PanoSky.aa("Moon", ms, lat, lon)[0] >= 0;
            double mt = mu ? em[2] : em[0], maz = mu ? em[3] : em[1];
            if (mt > 0) mark(cv, maz, (mu ? "Moonset " : "Moonrise ") + Math.round(maz) + "°", Color.rgb(225, 225, 215), yy, 1, lt);
        }
    }

    private void mark(Canvas cv, double az, String t, int col, float yy, int row, float lt) {
        float x = (float) (W / 2.0 + wrap(az - heading) * ppd);
        boolean on = x > 16 * s && x < W - 16 * s;
        float ty = (on && Math.abs(x - W / 2f) < 260 * s ? yy + 76 * s : yy + 34 * s) + row * 30 * s;
        p.setColor(col);
        Path tri = new Path();
        if (on) {
            p.setStrokeWidth(3f * s);
            cv.drawLine(x, tapeYNow + 22 * s, x, yy, p);
            tri.moveTo(x, yy + 2 * s); tri.lineTo(x - 9 * s, yy + 16 * s); tri.lineTo(x + 9 * s, yy + 16 * s); tri.close();
            cv.drawPath(tri, p);
            p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD)); p.setTextSize(22 * s);
            float w = p.measureText(t);
            float x0 = Math.max(8 * s, Math.min(x - w / 2, W - w - 8 * s));
            text(cv, t, x0, ty, 22 * s, true, col, Paint.Align.LEFT, lt);
        } else {
            boolean left = wrap(az - heading) < 0;
            float ex = left ? 14 * s : W - 14 * s;
            float sg = left ? 1 : -1;
            tri.moveTo(ex, ty - 8 * s); tri.lineTo(ex + sg * 14 * s, ty - 18 * s); tri.lineTo(ex + sg * 14 * s, ty + 2 * s); tri.close();
            cv.drawPath(tri, p);
            text(cv, t, ex + sg * 22 * s, ty, 22 * s, true, col, left ? Paint.Align.LEFT : Paint.Align.RIGHT, lt);
        }
    }

    // ------------------------------------------------------------------ ridges

    private void ridges(Canvas cv, float lt, double sunAlt) {
        int[] dayC = {Color.rgb(150, 170, 202), Color.rgb(118, 140, 166), Color.rgb(48, 64, 56)};
        int[] nightC = {Color.rgb(44, 50, 86), Color.rgb(28, 32, 58), Color.rgb(11, 13, 24)};
        float yh = py(0);
        for (int b = PanoData.BANDS - 1; b >= 0; b--) {
            int ci = PanoData.BANDS - 1 - b;
            int col = lerp(nightC[ci], dayC[ci], lt);
            if (cloud > 0.2f && b < 2) col = lerp(col, grayOf(col), Math.min(0.5f, cloud * 0.5f) * lt);
            Path path = new Path();
            float minY = H;
            boolean first = true;
            for (int x = -6; x <= W + 6; x += 6) {
                double dAz0 = (x - W / 2.0) / ppd;
                double ang = vx(d.hzAt(b, heading + dAz0));
                double dAz = (x - W / 2.0) / (ppd * Math.max(0.3, Math.cos(Math.toRadians(ang))));
                ang = vx(d.hzAt(b, heading + dAz));
                float y = H * hf - (float) ((ang - pitch) * ppd);
                if (y < minY) minY = y;
                if (first) { path.moveTo(x, y); first = false; } else path.lineTo(x, y);
            }
            path.lineTo(W + 6, H + 4); path.lineTo(-6, H + 4); path.close();
            int top = col, bot = lerp(col, Color.BLACK, b == 2 ? 0.05f : 0.2f);
            p.setShader(new LinearGradient(0, minY, 0, minY + 0.2f * H, top, bot, Shader.TileMode.CLAMP));
            cv.drawPath(path, p);
            p.setShader(null);
            if (b > 0) {   // a little mist hugging the ridge
                float ma = (b == 2 ? 0.34f : 0.2f) * (0.4f + 0.6f * lt);
                int mc = lerp(Color.rgb(70, 80, 120), Color.rgb(225, 232, 240), lt);
                p.setShader(new LinearGradient(0, minY, 0, minY + 90 * s, Color.argb((int) (255 * ma), Color.red(mc), Color.green(mc), Color.blue(mc)), Color.argb(0, Color.red(mc), Color.green(mc), Color.blue(mc)), Shader.TileMode.CLAMP));
                cv.save();
                cv.clipPath(path);
                cv.drawRect(0, minY, W, minY + 90 * s, p);
                cv.restore();
                p.setShader(null);
            }
        }
    }

    // ------------------------------------------------------------------ names

    private static boolean hits(List<RectF> l, RectF r) {
        for (RectF q : l) if (RectF.intersects(q, r)) return true;
        return false;
    }

    private void labels(Canvas cv, float lt, float topLimit, int maxLabels) {
        hit.clear();
        List<RectF> placed = new ArrayList<>();
        List<PanoData.Pk> order = new ArrayList<>();
        if (selected != null) order.add(selected);
        for (PanoData.Pk k : d.peaks) if (k != selected) order.add(k);
        order.addAll(d.behindPeaks);
        int shown = 0;
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (PanoData.Pk k : order) {
            if (shown >= maxLabels) break;
            double da = wrap(k.az - heading);
            float x = (float) (W / 2.0 + da * ppd);
            if (x < -10 || x > W + 10) continue;
            double angShown = k.ang;
            if (k.behind) {      // not visible: its name sits on the ridge that hides it
                angShown = Math.max(d.hzAt(0, k.az), Math.max(d.hzAt(1, k.az), d.hzAt(2, k.az)));
                if (angShown < k.ang) angShown = k.ang;
            }
            float y = H * hf - (float) ((vx(angShown) - pitch) * ppd);
            if (y < topLimit - 50 * s || y > H) continue;
            boolean sel = k == selected;
            String sub = String.format(java.util.Locale.US, k.behind ? "%,d m · %.0f km · behind a ridge" : "%,d m · %.0f km", k.ele, k.km);
            if (!k.behind && visKm > 0 && k.km > visKm * 1.15) sub += " · faint";
            tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD)); tp.setTextSize(25 * s);
            float w1 = tp.measureText(k.name);
            tp.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL)); tp.setTextSize(19 * s);
            float w = Math.max(w1, tp.measureText(sub)) + 8 * s;
            RectF r = null;
            for (int lv = 0; lv < 7; lv++) {
                float top = y - (74 + lv * 62) * s;
                if (top < topLimit) break;
                float x0 = Math.min(x + 4 * s, W - w - 8 * s);
                RectF c = new RectF(x0, top, x0 + w, top + 52 * s);
                if (!hits(placed, c)) { r = c; break; }
            }
            boolean inside = false;
            if (r == null) {       // no room above (a close, tall hill): put the name just under the top, inside the hill
                float yh0 = py(0);
                for (int lv = 0; lv < 3; lv++) {
                    float top = y + (18 + lv * 60) * s;
                    if (top + 52 * s > yh0) break;
                    float x0 = Math.min(x + 4 * s, W - w - 8 * s);
                    RectF c = new RectF(x0, top, x0 + w, top + 52 * s);
                    if (!hits(placed, c)) { r = c; inside = true; break; }
                }
            }
            if (r == null) continue;
            placed.add(new RectF(r.left - 4 * s, r.top, r.right + 4 * s, r.bottom + 4 * s));
            if (inside) placed.add(new RectF(x - 4 * s, y, x + 4 * s, r.top)); else
            placed.add(new RectF(x - 4 * s, r.bottom, x + 4 * s, y));          // keep other names off this leader line
            shown++;
            int line = lt > 0.55f && !inside ? Color.rgb(30, 40, 62) : Color.rgb(210, 214, 235);
            p.setColor(sel ? Color.rgb(255, 190, 110) : line);
            p.setStrokeWidth(Math.max(1.5f, 1.8f * s));
            cv.drawLine(x, y, x, inside ? r.top : r.bottom, p);
            p.setColor(sel ? Color.rgb(255, 170, 90) : Color.rgb(255, 160, 70));
            if (k.behind) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(Math.max(1.8f, 2.2f * s)); cv.drawCircle(x, y, 6 * s, p); p.setStyle(Paint.Style.FILL);
            } else cv.drawCircle(x, y, 5 * s, p);
            boolean darkTxt = lt > 0.55f && !inside;
            int c1 = sel ? (darkTxt ? Color.rgb(150, 70, 0) : Color.rgb(255, 205, 130)) : (darkTxt ? Color.rgb(18, 26, 44) : Color.rgb(235, 238, 250));
            int c2 = darkTxt ? Color.rgb(36, 50, 78) : Color.rgb(172, 180, 208);
            text(cv, k.name, r.left, r.top + 24 * s, 25 * s, true, c1, Paint.Align.LEFT, lt);
            text(cv, sub, r.left, r.top + 48 * s, 19 * s, false, c2, Paint.Align.LEFT, lt);
            RectF hb = new RectF(Math.min(r.left, x - 22 * s), r.top, Math.max(r.right, x + 22 * s), y + 20 * s);
            hit.add(new Object[]{hb, k});
        }
    }

    // ------------------------------------------------------------------ compass tape

    private void tape(Canvas cv, float y, float lt) {
        float hh = 62 * s;
        p.setColor(Color.argb(175, 6, 10, 24));
        cv.drawRect(0, y, W, y + hh, p);
        int d0 = (int) Math.floor(heading - W / ppd / 2) - 1, d1 = (int) Math.ceil(heading + W / ppd / 2) + 1;
        p.setStrokeWidth(Math.max(1f, 1.6f * s));
        for (int deg = d0; deg <= d1; deg++) {
            int dg = ((deg % 360) + 360) % 360;
            if (dg % 5 != 0) continue;
            float x = (float) (W / 2.0 + (deg - heading) * ppd);
            boolean big = dg % 15 == 0;
            p.setColor(Color.rgb(200, 206, 230));
            cv.drawLine(x, y + (big ? 28 : 42) * s, x, y + hh, p);
            if (big) {
                String nm = dg == 0 ? "N" : dg == 90 ? "E" : dg == 180 ? "S" : dg == 270 ? "W" : dg == 45 ? "NE" : dg == 135 ? "SE" : dg == 225 ? "SW" : dg == 315 ? "NW" : dg + "°";
                boolean card = dg % 45 == 0;
                text(cv, nm, x, y + 25 * s, (card ? 25 : 21) * s, card, card ? Color.rgb(255, 214, 140) : Color.rgb(190, 198, 225), Paint.Align.CENTER, 0);
            }
        }
        Path tri = new Path();
        tri.moveTo(W / 2f - 9 * s, y + hh); tri.lineTo(W / 2f + 9 * s, y + hh); tri.lineTo(W / 2f, y + hh - 14 * s); tri.close();
        p.setColor(Color.rgb(255, 120, 90));
        cv.drawPath(tri, p);
    }
}
