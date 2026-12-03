package com.netspeed.xposed;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;

/** Full-screen 360 degree peak viewer: turn the phone (or drag) to look around, tap a peak to be guided to it. */
public class PanoActivity extends Activity {
    private PanoView v;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        v = new PanoView(this);
        setContentView(v);
    }

    @Override protected void onResume() { super.onResume(); v.start(); }
    @Override protected void onPause() { v.stop(); super.onPause(); }

    private final class PanoView extends View implements SensorEventListener {
        private final SensorManager sm;
        private final Sensor rot;
        private final Handler ui = new Handler(Looper.getMainLooper());
        private volatile PanoDraw pd;
        private volatile String status = "Loading the 360° view… (the first time it downloads the terrain, about 20 seconds)";
        private double lat = 18.648, lon = 73.742;
        private float head = 180f, pit = 0f, decl = 0f;
        private boolean compassOn = true, gotSensor, moved;
        private boolean showCons = true, showTowns = true, sliding;
        private long offMs;                          // time shift from the slider, ms
        private String selBody;                      // tapped star or planet key
        private volatile float[] prof;               // ground heights towards the tapped peak
        private PanoData.Pk profFor;
        private final RectF consR = new RectF(), townR = new RectF(), nowR = new RectF(), slideR = new RectF();
        private float downX, downY, lastX, lastY;
        private long lastInv;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF backR = new RectF(), compR = new RectF();
        private final List<Object[]> rows = new ArrayList<>();
        private final Runnable tick = new Runnable() {
            @Override public void run() { invalidate(); ui.postDelayed(this, 1500); }
        };

        PanoView(Context c) {
            super(c);
            sm = c.getSystemService(SensorManager.class);
            rot = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            setBackgroundColor(Color.rgb(8, 12, 30));
        }

        void start() {
            if (rot != null) sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME);
            ui.post(tick);
            if (pd == null) {
                final Context c = getContext().getApplicationContext();
                new Thread(() -> {
                    try {
                        double[] q = DayNight.loc(c);
                        lat = q[0]; lon = q[1];
                        PanoData dd = PanoData.load(c, lat, lon);
                        try { decl = new GeomagneticField((float) lat, (float) lon, dd.obsEle, System.currentTimeMillis()).getDeclination(); } catch (Throwable ignored) { }
                        pd = new PanoDraw(dd);
                        status = "";
                    } catch (Throwable t) {
                        status = "Could not load the terrain: " + (String.valueOf(t.getMessage()).contains("busy") ? "servers busy, open this page again in a minute" : t.getClass().getSimpleName() + " " + t.getMessage());
                    }
                    postInvalidate();
                }).start();
            }
        }

        void stop() {
            try { sm.unregisterListener(this); } catch (Throwable ignored) { }
            ui.removeCallbacks(tick);
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            if (!compassOn || e.sensor.getType() != Sensor.TYPE_ROTATION_VECTOR) return;
            float[] o = PanoDraw.orient(e.values, decl);
            if (!gotSensor) { head = o[0]; pit = o[1]; gotSensor = true; }
            else {
                head = (float) ((head + PanoDraw.wrap(o[0] - head) * 0.3 + 360) % 360);
                pit += (o[1] - pit) * 0.3f;
            }
            long now = System.currentTimeMillis();
            if (now - lastInv >= 33) { lastInv = now; postInvalidate(); }
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

        private void txt(Canvas cv, String t, float x, float y, float size, boolean bold, int col, Paint.Align al) {
            p.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
            p.setTextSize(size); p.setTextAlign(al); p.setColor(col);
            cv.drawText(t, x, y, p);
            p.setTextAlign(Paint.Align.LEFT);
        }

        @Override
        protected void onDraw(Canvas cv) {
            int W = getWidth(), H = getHeight();
            float s = W / 1080f;
            PanoDraw d = pd;
            if (d == null) {
                cv.drawColor(Color.rgb(8, 12, 30));
                p.setTypeface(Typeface.DEFAULT);
                txt(cv, status, W / 2f, H * 0.45f, 30 * s, false, Color.rgb(190, 198, 225), Paint.Align.CENTER);
                drawHeader(cv, W, s);
                return;
            }
            d.cloud = SkyScene.cloudNowFrac();
            float hd = gotSensor || !compassOn ? head : 180f;
            float pt = Math.max(-20f, Math.min(90f, pit));
            float headerH = 110 * s;
            d.full = true; d.cons = showCons; d.towns = showTowns; d.selBody = selBody;
            d.ghostLimit = H * 0.60f - 12 * s; d.pillY = H * 0.60f - 64 * s;
            long ms = System.currentTimeMillis() + offMs;
            d.render(cv, W, H, ms, lat, lon, hd, pt, 0.40f, headerH + 62 * s + 150 * s, headerH, 14, "");
            // aim mark
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(Color.argb(170, 255, 255, 255));
            cv.drawCircle(W / 2f, H * 0.40f, 24 * s, p);
            p.setStyle(Paint.Style.FILL);
            drawHeader(cv, W, s);
            drawSheet(cv, d, W, H, s, hd, ms);
        }

        private void drawHeader(Canvas cv, int W, float s) {
            float hh = 110 * s;
            p.setColor(Color.argb(255, 4, 6, 16));
            cv.drawRect(0, 0, W, hh, p);
            Path tri = new Path();
            tri.moveTo(54 * s, hh / 2 - 16 * s); tri.lineTo(30 * s, hh / 2); tri.lineTo(54 * s, hh / 2 + 16 * s); tri.close();
            p.setColor(Color.WHITE); cv.drawPath(tri, p);
            txt(cv, "Nearby peaks", 78 * s, hh / 2 + 13 * s, 38 * s, true, Color.WHITE, Paint.Align.LEFT);
            backR.set(0, 0, 420 * s, hh);
            String ct = compassOn ? "Compass on" : "Compass off";
            float cw = 250 * s;
            compR.set(W - cw - 20 * s, 22 * s, W - 20 * s, hh - 22 * s);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(compassOn ? Color.rgb(255, 170, 90) : Color.rgb(150, 156, 180));
            cv.drawRoundRect(compR, 30 * s, 30 * s, p);
            p.setStyle(Paint.Style.FILL);
            txt(cv, ct, compR.centerX(), compR.centerY() + 10 * s, 27 * s, false, compassOn ? Color.rgb(255, 190, 120) : Color.rgb(180, 186, 205), Paint.Align.CENTER);
        }

        private void chip(Canvas cv, RectF r, String t, boolean on, float s) {
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s);
            p.setColor(on ? Color.rgb(255, 170, 90) : Color.rgb(110, 118, 146));
            cv.drawRoundRect(r, 28 * s, 28 * s, p);
            p.setStyle(Paint.Style.FILL);
            txt(cv, t, r.centerX(), r.centerY() + 9 * s, 24 * s, false, on ? Color.rgb(255, 200, 140) : Color.rgb(160, 168, 190), Paint.Align.CENTER);
        }

        private void drawSheet(Canvas cv, PanoDraw d, int W, int H, float s, float hd, long ms) {
            float top = H * 0.60f;
            p.setColor(Color.argb(245, 10, 14, 28));
            cv.drawRoundRect(new RectF(16 * s, top, W - 16 * s, H - 16 * s), 40 * s, 40 * s, p);
            float x = 50 * s;
            // switches
            float cy0 = top + 22 * s, ch = 56 * s;
            consR.set(x, cy0, x + 270 * s, cy0 + ch);
            townR.set(x + 290 * s, cy0, x + 290 * s + 170 * s, cy0 + ch);
            nowR.set(W - 50 * s - 190 * s, cy0, W - 50 * s, cy0 + ch);
            chip(cv, consR, "Constellations " + (showCons ? "on" : "off"), showCons, s);
            chip(cv, townR, "Towns " + (showTowns ? "on" : "off"), showTowns, s);
            chip(cv, nowR, offMs == 0 ? "Time: now" : "Back to now", offMs != 0, s);
            // time slider
            float sy = cy0 + ch + 36 * s;
            String tl = new java.text.SimpleDateFormat("EEE d MMM · HH:mm", java.util.Locale.US).format(new java.util.Date(ms)) + (offMs == 0 ? "  (now)" : String.format(java.util.Locale.US, "  (%+.1f h)", offMs / 3600000.0));
            txt(cv, "Time", x, sy, 26 * s, true, Color.rgb(255, 214, 140), Paint.Align.LEFT);
            txt(cv, tl, W - 50 * s, sy, 26 * s, false, Color.WHITE, Paint.Align.RIGHT);
            float tx0 = x + 10 * s, tx1 = W - 50 * s - 10 * s, ty = sy + 42 * s;
            slideR.set(x - 10 * s, sy + 6 * s, W - 40 * s, sy + 100 * s);
            p.setStrokeWidth(4 * s); p.setColor(Color.rgb(100, 110, 150));
            cv.drawLine(tx0, ty, tx1, ty, p);
            for (int i = 0; i <= 4; i++) {
                float tx = tx0 + (tx1 - tx0) * i / 4f;
                p.setColor(Color.rgb(170, 180, 210)); cv.drawCircle(tx, ty, 5 * s, p);
                txt(cv, i == 2 ? "now" : (i < 2 ? "-" : "+") + (i == 0 || i == 4 ? "12 h" : "6 h"), tx, ty + 36 * s, 19 * s, false, Color.rgb(170, 180, 210), Paint.Align.CENTER);
            }
            float kx = tx0 + (tx1 - tx0) * (0.5f + offMs / 86400000f);
            p.setColor(Color.rgb(255, 170, 90)); cv.drawCircle(kx, ty, 17 * s, p);
            float y = ty + 74 * s;
            PanoData.Pk k = d.selected;
            rows.clear();
            if (selBody != null) {
                String[] in = PanoSky.info(selBody, ms, lat, lon);
                txt(cv, in[0], x, y + 8 * s, 46 * s, true, Color.WHITE, Paint.Align.LEFT);
                txt(cv, in[1], x, y + 50 * s, 24 * s, false, Color.rgb(190, 200, 228), Paint.Align.LEFT);
                txt(cv, in[2], x, y + 88 * s, 26 * s, true, Color.rgb(255, 214, 140), Paint.Align.LEFT);
                txt(cv, in[3], x, y + 124 * s, 24 * s, false, Color.rgb(212, 222, 244), Paint.Align.LEFT);
                y += 150 * s;
                if (selBody.equals("P2")) {
                    txt(cv, "Jupiter's moons now (as in a telescope)", x, y + 16 * s, 24 * s, true, Color.WHITE, Paint.Align.LEFT);
                    double[][] mo = PanoSky.jup(ms);
                    float cx = W / 2f, my = y + 78 * s, sc = (W / 2f - 130 * s) / 28f;
                    p.setStrokeWidth(1.5f * s); p.setColor(Color.rgb(70, 80, 110)); cv.drawLine(60 * s, my, W - 60 * s, my, p);
                    p.setColor(Color.rgb(240, 225, 195)); cv.drawCircle(cx, my, 20 * s, p);
                    p.setColor(Color.rgb(200, 160, 120)); p.setStrokeWidth(3 * s); cv.drawLine(cx - 18 * s, my - 5 * s, cx + 18 * s, my - 5 * s, p); cv.drawLine(cx - 16 * s, my + 7 * s, cx + 16 * s, my + 7 * s, p);
                    Integer[] ord = {0, 1, 2, 3};
                    final double[][] mo2 = mo;
                    java.util.Arrays.sort(ord, (u, v2) -> Double.compare(mo2[u][0], mo2[v2][0]));
                    for (int r = 0; r < 4; r++) {
                        int q = ord[r];
                        float mx = cx + (float) mo[q][0] * sc;
                        p.setColor(Color.rgb(255, 245, 225)); cv.drawCircle(mx, my, 7 * s, p);
                        float dy = r % 3 == 0 ? 34 : r % 3 == 1 ? -16 : 62;
                        txt(cv, PanoSky.MOONS[q], mx, my + dy * s, 20 * s, false, Color.rgb(200, 208, 235), Paint.Align.CENTER);
                    }
                    txt(cv, "E", 40 * s, my + 8 * s, 20 * s, true, Color.rgb(140, 150, 180), Paint.Align.CENTER);
                    txt(cv, "W", W - 40 * s, my + 8 * s, 20 * s, true, Color.rgb(140, 150, 180), Paint.Align.CENTER);
                    y += 130 * s;
                }
                txt(cv, "Tap the name again, or another one, to change", x, y + 22 * s, 21 * s, false, Color.rgb(130, 140, 168), Paint.Align.LEFT);
                y += 52 * s;
            } else if (k != null) {
                txt(cv, k.name, x, y + 8 * s, 46 * s, true, Color.WHITE, Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "%,d m · %.0f km · bearing %.0f° %s · rises %.1f° above your horizon", k.ele, k.km, k.az, PanoDraw.compass(k.az), k.ang), x, y + 48 * s, 24 * s, false, Color.rgb(212, 222, 244), Paint.Align.LEFT);
                y += 70 * s;
                drawProfile(cv, d.d, k, x, y, W - 100 * s, 190 * s, s);
                y += 215 * s;
            } else {
                txt(cv, "Turn the phone to look around", x, y + 8 * s, 40 * s, true, Color.WHITE, Paint.Align.LEFT);
                txt(cv, "Tap a peak, star or planet for details. Tilt down to see below the horizon.", x, y + 48 * s, 23 * s, false, Color.rgb(160, 170, 200), Paint.Align.LEFT);
                y += 84 * s;
            }
            txt(cv, "All peaks by direction (from where you face)", x, y + 8 * s, 27 * s, true, Color.rgb(255, 214, 140), Paint.Align.LEFT);
            y += 18 * s;
            List<PanoData.Pk> l = new ArrayList<>(d.d.peaks);
            final float hh0 = hd;
            l.sort((a, b) -> Double.compare(((a.az - hh0) % 360 + 360) % 360, ((b.az - hh0) % 360 + 360) % 360));
            float rh = 56 * s;
            for (PanoData.Pk q : l) {
                if (y + rh > H - 44 * s) break;
                boolean sel = q == k;
                int col = sel ? Color.rgb(255, 214, 140) : Color.WHITE;
                txt(cv, q.name, x, y + 38 * s, 27 * s, sel, col, Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "%.0f° %s", q.az, PanoDraw.compass(q.az)), W * 0.50f, y + 38 * s, 25 * s, false, Color.rgb(200, 208, 232), Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "%.0f km", q.km), W * 0.69f, y + 38 * s, 25 * s, false, Color.rgb(200, 208, 232), Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "%,d m", q.ele), W - 50 * s, y + 38 * s, 25 * s, false, Color.rgb(200, 208, 232), Paint.Align.RIGHT);
                rows.add(new Object[]{new RectF(16 * s, y, W - 16 * s, y + rh), q});
                y += rh;
            }
            txt(cv, "Ridge heights are stretched up to " + (int) PanoDraw.VEX + "x so they can be seen", W / 2f, H - 24 * s, 20 * s, false, Color.rgb(120, 128, 154), Paint.Align.CENTER);
        }

        /** Side view of the ground between you and the tapped peak, with the line of sight. */
        private void drawProfile(Canvas cv, PanoData pdt, PanoData.Pk k, float x, float y, float w, float h, float s) {
            if (profFor != k) { profFor = k; prof = null; loadProfile(k); }
            float[] pr = prof;
            float eye = pdt.obsEle + 1.6f;
            txt(cv, String.format(java.util.Locale.US, "Side view to %s · %.0f km · %+,d m compared with you", k.name, k.km, Math.round(k.ele - pdt.obsEle)), x, y + 18 * s, 22 * s, true, Color.WHITE, Paint.Align.LEFT);
            float y0 = y + 34 * s, hh = h - 56 * s;
            p.setColor(Color.argb(255, 16, 22, 44));
            cv.drawRoundRect(new RectF(x, y0, x + w, y0 + hh), 16 * s, 16 * s, p);
            if (pr == null) { txt(cv, "Loading the ground…", x + w / 2, y0 + hh / 2 + 8 * s, 22 * s, false, Color.rgb(150, 160, 190), Paint.Align.CENTER); return; }
            int n = pr.length;
            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            for (float v : pr) if (!Float.isNaN(v)) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
            lo = Math.min(lo, Math.min(eye, k.ele)) - 20; hi = Math.max(hi, Math.max(eye, k.ele)) + 40;
            Path ground = new Path();
            ground.moveTo(x, y0 + hh);
            float last = eye;
            for (int i = 0; i < n; i++) {
                float v = Float.isNaN(pr[i]) ? last : pr[i];
                last = v;
                ground.lineTo(x + w * i / (n - 1f), y0 + hh - (v - lo) / (hi - lo) * hh);
            }
            ground.lineTo(x + w, y0 + hh); ground.close();
            p.setColor(Color.rgb(40, 54, 96)); cv.drawPath(ground, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2.5f * s); p.setColor(Color.rgb(160, 190, 255)); cv.drawPath(ground, p);
            // line of sight and whether the ground gets in the way (same curvature allowance as the 360 view)
            boolean clear = true;
            double R = 7323000.0;
            for (int i = 1; i < n - 1; i++) {
                if (Float.isNaN(pr[i])) continue;
                double dm = k.km * 1000.0 * i / (n - 1.0);
                double a = Math.toDegrees(Math.atan2(pr[i] - eye - dm * dm / (2 * R), dm));
                if (a > k.ang + 0.1) { clear = false; break; }
            }
            float ey = y0 + hh - (eye - lo) / (hi - lo) * hh, py2 = y0 + hh - (k.ele - lo) / (hi - lo) * hh;
            p.setStrokeWidth(2f * s); p.setColor(clear ? Color.rgb(255, 214, 150) : Color.rgb(255, 120, 100));
            cv.drawLine(x, ey, x + w, py2, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.rgb(255, 120, 90)); cv.drawCircle(x, ey, 7 * s, p);
            p.setColor(Color.rgb(255, 190, 110)); cv.drawCircle(x + w, py2, 7 * s, p);
            txt(cv, "You", x + 8 * s, y0 + hh - 8 * s, 19 * s, false, Color.rgb(255, 150, 120), Paint.Align.LEFT);
            txt(cv, k.name, x + w - 8 * s, y0 + hh - 8 * s, 19 * s, false, Color.rgb(255, 214, 150), Paint.Align.RIGHT);
            txt(cv, clear ? "line of sight clear" : "ground in the way", x + w / 2, y0 + hh - 8 * s, 19 * s, false, clear ? Color.rgb(150, 220, 160) : Color.rgb(255, 150, 130), Paint.Align.CENTER);
        }

        private void loadProfile(final PanoData.Pk k) {
            new Thread(() -> {
                float[] r = null;
                try { r = PanoData.profile(lat, lon, k.az, k.km, 110); } catch (Throwable ignored) { }
                if (profFor == k) prof = r;
                postInvalidate();
            }).start();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float s = getWidth() / 1080f;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = e.getX(); downY = lastY = e.getY(); moved = false;
                    sliding = slideR.contains(downX, downY);
                    if (sliding) setSlide(downX);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - lastX, dy = e.getY() - lastY;
                    if (sliding) { setSlide(e.getX()); lastX = e.getX(); lastY = e.getY(); return true; }
                    if (Math.hypot(e.getX() - downX, e.getY() - downY) > 24 * s) moved = true;
                    if (moved && e.getY() < getHeight() * 0.60f && pd != null) {
                        compassOn = false;
                        float ppd = getWidth() / 68f;
                        head = (float) (((head - dx / ppd) % 360 + 360) % 360);
                        pit = Math.max(-20f, Math.min(90f, pit + dy / ppd));
                        invalidate();
                    }
                    lastX = e.getX(); lastY = e.getY();
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    if (sliding) { sliding = false; return true; }
                    if (!moved) tap(e.getX(), e.getY());
                    return true;
                default:
                    return true;
            }
        }

        private void setSlide(float x) {
            float s = getWidth() / 1080f;
            float tx0 = 60 * s, tx1 = getWidth() - 60 * s;
            float f = Math.max(0f, Math.min(1f, (x - tx0) / (tx1 - tx0)));
            if (Math.abs(f - 0.5f) < 0.025f) f = 0.5f;
            offMs = Math.round((f - 0.5) * 86400000.0);
            invalidate();
        }

        private void tap(float x, float y) {
            if (backR.contains(x, y)) { finish(); return; }
            if (compR.contains(x, y)) { compassOn = !compassOn; gotSensor = false; invalidate(); return; }
            PanoDraw d = pd;
            if (d == null) return;
            if (consR.contains(x, y)) { showCons = !showCons; invalidate(); return; }
            if (townR.contains(x, y)) { showTowns = !showTowns; invalidate(); return; }
            if (nowR.contains(x, y)) { offMs = 0; invalidate(); return; }
            for (Object[] o : d.hit) if (((RectF) o[0]).contains(x, y)) { selBody = null; toggle(d, (PanoData.Pk) o[1]); return; }
            for (int pass = 0; pass < 2; pass++) for (Object[] o : d.hitBody) {   // planets first, then stars
                String key = (String) o[1];
                if ((pass == 0) != (key.charAt(0) == 'P')) continue;
                if (((RectF) o[0]).contains(x, y)) { d.selected = null; selBody = key.equals(selBody) ? null : key; invalidate(); return; }
            }
            for (Object[] o : rows) if (((RectF) o[0]).contains(x, y)) { selBody = null; toggle(d, (PanoData.Pk) o[1]); return; }
        }

        private void toggle(PanoDraw d, PanoData.Pk k) {
            d.selected = d.selected == k ? null : k;
            invalidate();
        }
    }
}
