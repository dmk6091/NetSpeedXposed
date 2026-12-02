package com.netspeed.xposed;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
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
    private static final double LAT_FALLBACK = 18.65;

    final PanoData d;
    float cloud = 0f;                         // 0 clear .. 1 overcast
    PanoData.Pk selected;
    /** Labels drawn in the last frame, for taps: {RectF, PanoData.Pk}. */
    final List<Object[]> hit = new ArrayList<>();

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

        // night sky
        if (dark > 0.02f) nightSky(cv, ms, lat, lst, dark);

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

        // glow of the towns behind the hills
        if (dark > 0.15f) {
            for (double[] g : d.glow) {
                float gx = px(g[0], 0);
                if (gx < -ppd * 12 || gx > W + ppd * 12) continue;
                float gw = ppd * 15f, gh = ppd * 5.5f;
                add.setAlpha((int) Math.min(190, 210 * g[1] * dark));
                cv.drawBitmap(dotCity, null, new RectF(gx - gw, yh - gh * 0.9f, gx + gw, yh + gh * 1.1f), add);
            }
        }

        ridges(cv, lt, sun.alt);

        // peak names
        labels(cv, lt, topLimit, maxLabels);

        // compass tape and hints
        if (tapeY >= 0) {
            tape(cv, tapeY, lt);
            float yy = tapeY + 62 * s;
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

    private void nightSky(Canvas cv, long ms, double lat, double lst, float dark) {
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
        // faint stars
        for (int i = 0; i < fra.length; i++) {
            double[] aa = SkyObjects.altAz(fra[i], fdec[i], lst, lat);
            if (aa[0] < 1) continue;
            float x = px(aa[1], aa[0]), y = py(aa[0]);
            if (x < 0 || x > W || y < 0 || y > H) continue;
            p.setColor(Color.argb((int) (150 * dark * cl * (1.0 - (fmag[i] - 3.6) / 3.5)), 225, 230, 255));
            cv.drawCircle(x, y, 1.3f * s, p);
        }
        // named stars
        for (Object[] st : SkyObjects.STARS) {
            double[] aa = SkyObjects.altAz((Double) st[1] * 15.0, (Double) st[2], lst, lat);
            if (aa[0] < 0.5) continue;
            float x = px(aa[1], aa[0]), y = py(aa[0]);
            if (x < 0 || x > W || y < 0 || y > H) continue;
            double mag = (Double) st[3];
            float vis = dark * cl * (float) Math.min(1, aa[0] / 6.0);
            int col = SkyObjects.color((Character) st[4]);
            float r = (float) Math.max(1.7, (4.1 - mag) * 1.1) * s;
            p.setShader(new RadialGradient(x, y, r * 4f, Color.argb((int) (110 * vis), Color.red(col), Color.green(col), Color.blue(col)), Color.argb(0, Color.red(col), Color.green(col), Color.blue(col)), Shader.TileMode.CLAMP));
            cv.drawCircle(x, y, r * 4f, p);
            p.setShader(null);
            p.setColor(Color.argb((int) (255 * vis), Color.red(col), Color.green(col), Color.blue(col)));
            cv.drawCircle(x, y, r, p);
            if (mag < 1.2 && vis > 0.4f && aa[0] > 12) text(cv, (String) st[0], x + r + 10 * s, y + 8 * s, 20 * s, false, Color.argb((int) (190 * vis), 188, 208, 255), Paint.Align.LEFT, 0);
        }
        // planets
        for (int i = 0; i < 4; i++) {
            double[] rd = SkyObjects.planetRaDec(i, ms);
            double[] aa = SkyObjects.altAz(rd[0], rd[1], lst, lat);
            if (aa[0] < 0.5) continue;
            float x = px(aa[1], aa[0]), y = py(aa[0]);
            if (x < 0 || x > W || y < 0 || y > H) continue;
            float vis = dark * cl;
            int col = SkyObjects.PLANET_COLOR[i];
            float r = Math.max(3.2f, (3.2f - SkyObjects.PLANET_MAG[i]) * 1.2f) * s;
            p.setShader(new RadialGradient(x, y, r * 4.5f, Color.argb((int) (120 * vis), Color.red(col), Color.green(col), Color.blue(col)), Color.argb(0, Color.red(col), Color.green(col), Color.blue(col)), Shader.TileMode.CLAMP));
            cv.drawCircle(x, y, r * 4.5f, p);
            p.setShader(null);
            p.setColor(Color.argb((int) (255 * vis), Color.red(col), Color.green(col), Color.blue(col)));
            cv.drawCircle(x, y, r, p);
            text(cv, SkyObjects.PLANETS[i], x + r + 10 * s, y + 8 * s, 21 * s, false, Color.argb((int) (220 * vis), 255, 232, 190), Paint.Align.LEFT, 0);
        }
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
                double ang = d.hzAt(b, heading + dAz0) * VEX;
                double dAz = (x - W / 2.0) / (ppd * Math.max(0.3, Math.cos(Math.toRadians(ang))));
                ang = d.hzAt(b, heading + dAz) * VEX;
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
        int shown = 0;
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (PanoData.Pk k : order) {
            if (shown >= maxLabels) break;
            double da = wrap(k.az - heading);
            float x = (float) (W / 2.0 + da * ppd);
            if (x < -10 || x > W + 10) continue;
            float y = H * hf - (float) ((k.ang * VEX - pitch) * ppd);
            if (y < topLimit || y > H) continue;
            boolean sel = k == selected;
            String sub = String.format(java.util.Locale.US, "%,d m · %.0f km", k.ele, k.km);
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
            if (r == null) continue;
            placed.add(new RectF(r.left - 4 * s, r.top, r.right + 4 * s, r.bottom + 4 * s));
            placed.add(new RectF(x - 4 * s, r.bottom, x + 4 * s, y));          // keep other names off this leader line
            shown++;
            int line = lt > 0.55f ? Color.rgb(30, 40, 62) : Color.rgb(210, 214, 235);
            p.setColor(sel ? Color.rgb(255, 190, 110) : line);
            p.setStrokeWidth(Math.max(1.5f, 1.8f * s));
            cv.drawLine(x, y, x, r.bottom, p);
            p.setColor(sel ? Color.rgb(255, 170, 90) : Color.rgb(255, 160, 70));
            cv.drawCircle(x, y, 5 * s, p);
            int c1 = sel ? (lt > 0.55f ? Color.rgb(150, 70, 0) : Color.rgb(255, 205, 130)) : (lt > 0.55f ? Color.rgb(18, 26, 44) : Color.rgb(235, 238, 250));
            int c2 = lt > 0.55f ? Color.rgb(36, 50, 78) : Color.rgb(172, 180, 208);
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
