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
            d.render(cv, W, H, System.currentTimeMillis(), lat, lon, hd, pt, 0.40f, headerH + 62 * s + 120 * s, headerH, 14, "");
            // aim mark
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * s); p.setColor(Color.argb(170, 255, 255, 255));
            cv.drawCircle(W / 2f, H * 0.40f, 24 * s, p);
            p.setStyle(Paint.Style.FILL);
            drawHeader(cv, W, s);
            drawSheet(cv, d, W, H, s, hd);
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

        private void drawSheet(Canvas cv, PanoDraw d, int W, int H, float s, float hd) {
            float top = H * 0.60f;
            p.setColor(Color.argb(245, 10, 14, 28));
            cv.drawRoundRect(new RectF(16 * s, top, W - 16 * s, H - 16 * s), 40 * s, 40 * s, p);
            float x = 50 * s, y = top + 70 * s;
            PanoData.Pk k = d.selected;
            if (k != null) {
                txt(cv, k.name, x, y, 50 * s, true, Color.WHITE, Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "%,d m · %.0f km · bearing %.0f° %s", k.ele, k.km, k.az, PanoDraw.compass(k.az)), x, y + 46 * s, 28 * s, false, Color.rgb(212, 222, 244), Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "Rises %.1f° above your horizon · tap its name again to clear", k.ang), x, y + 88 * s, 24 * s, false, Color.rgb(160, 170, 200), Paint.Align.LEFT);
                y += 150 * s;
            } else {
                txt(cv, "Turn the phone to look around", x, y, 40 * s, true, Color.WHITE, Paint.Align.LEFT);
                txt(cv, "Tap a peak name or a row below and the compass shows which way to turn.", x, y + 44 * s, 24 * s, false, Color.rgb(160, 170, 200), Paint.Align.LEFT);
                y += 110 * s;
            }
            txt(cv, "All peaks by direction (from where you face)", x, y, 29 * s, true, Color.rgb(255, 214, 140), Paint.Align.LEFT);
            y += 22 * s;
            List<PanoData.Pk> l = new ArrayList<>(d.d.peaks);
            final float hh0 = hd;
            l.sort((a, b) -> Double.compare(((a.az - hh0) % 360 + 360) % 360, ((b.az - hh0) % 360 + 360) % 360));
            rows.clear();
            float rh = 64 * s;
            for (PanoData.Pk q : l) {
                if (y + rh > H - 40 * s) break;
                boolean sel = q == k;
                int col = sel ? Color.rgb(255, 214, 140) : Color.WHITE;
                txt(cv, q.name, x, y + 44 * s, 29 * s, sel, col, Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "%.0f° %s", q.az, PanoDraw.compass(q.az)), W * 0.50f, y + 44 * s, 26 * s, false, Color.rgb(200, 208, 232), Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "%.0f km", q.km), W * 0.69f, y + 44 * s, 26 * s, false, Color.rgb(200, 208, 232), Paint.Align.LEFT);
                txt(cv, String.format(java.util.Locale.US, "%,d m", q.ele), W - 50 * s, y + 44 * s, 26 * s, false, Color.rgb(200, 208, 232), Paint.Align.RIGHT);
                rows.add(new Object[]{new RectF(16 * s, y, W - 16 * s, y + rh), q});
                y += rh;
            }
            txt(cv, "Ridge heights are stretched " + (int) PanoDraw.VEX + "x so they can be seen", W / 2f, H - 24 * s, 20 * s, false, Color.rgb(120, 128, 154), Paint.Align.CENTER);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float s = getWidth() / 1080f;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastX = e.getX(); downY = lastY = e.getY(); moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getX() - lastX, dy = e.getY() - lastY;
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
                    if (!moved) tap(e.getX(), e.getY());
                    return true;
                default:
                    return true;
            }
        }

        private void tap(float x, float y) {
            if (backR.contains(x, y)) { finish(); return; }
            if (compR.contains(x, y)) { compassOn = !compassOn; gotSensor = false; invalidate(); return; }
            PanoDraw d = pd;
            if (d == null) return;
            for (Object[] o : d.hit) if (((RectF) o[0]).contains(x, y)) { toggle(d, (PanoData.Pk) o[1]); return; }
            for (Object[] o : rows) if (((RectF) o[0]).contains(x, y)) { toggle(d, (PanoData.Pk) o[1]); return; }
        }

        private void toggle(PanoDraw d, PanoData.Pk k) {
            d.selected = d.selected == k ? null : k;
            invalidate();
        }
    }
}
