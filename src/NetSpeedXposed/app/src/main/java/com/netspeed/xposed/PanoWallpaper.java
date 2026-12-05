package com.netspeed.xposed;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.hardware.GeomagneticField;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;

/**
 * Live wallpaper: the 360 degree view of the real sky and ridges, turning with the compass as the phone turns. The info
 * cards are drawn by SkyScene as a transparent picture and laid over it. Draws only while the screen is showing it.
 */
public class PanoWallpaper extends WallpaperService {
    @Override
    public Engine onCreateEngine() { return new Eng(); }

    private final class Eng extends Engine implements SensorEventListener {
        private HandlerThread ht;
        private Handler h;
        private SensorManager sm;
        private Sensor rot, acs, mgs;
        private final float[] accV = new float[3], magV = new float[3];
        private boolean haveAcc, haveMag;
        private float amHead = -1f, rvHead = -1f;
        private boolean vis;
        private int W = 1080, H = 2280;
        private volatile PanoDraw pd;
        private volatile Bitmap cards;
        private volatile String status = "Loading the 360° view…";
        private volatile long cardsAt, dataTry, cardsTry;
        private volatile boolean loadingData, loadingCards;
        private long drawAt;
        private volatile double lat = 18.648, lon = 73.742;
        private float head = 180f, pit = 0f, decl = 0f;
        private boolean gotSensor;
        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!vis) return;
                draw();
                ensure();
                h.postDelayed(this, gotSensor ? 2000 : 1000);
            }
        };

        @Override
        public void onCreate(SurfaceHolder holder) {
            super.onCreate(holder);
            ht = new HandlerThread("pano");
            ht.start();
            h = new Handler(ht.getLooper());
            sm = getSystemService(SensorManager.class);
            rot = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
            acs = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            mgs = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD);
        }

        @Override
        public void onSurfaceChanged(SurfaceHolder holder, int format, int w, int hh) {
            super.onSurfaceChanged(holder, format, w, hh);
            W = w; H = hh;
            cards = null; cardsAt = 0;
            if (vis) h.post(this::draw);
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            vis = visible;
            if (h == null) return;
            if (visible) {
                if (rot != null) sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_GAME, h);
                if (acs != null) sm.registerListener(this, acs, SensorManager.SENSOR_DELAY_GAME, h);
                if (mgs != null) sm.registerListener(this, mgs, SensorManager.SENSOR_DELAY_GAME, h);
                h.removeCallbacks(tick);
                h.post(tick);
            } else {
                try { sm.unregisterListener(this); } catch (Throwable ignored) { }
                h.removeCallbacks(tick);
            }
        }

        @Override
        public void onDestroy() {
            vis = false;
            try { if (sm != null) sm.unregisterListener(this); } catch (Throwable ignored) { }
            if (ht != null) ht.quitSafely();
            super.onDestroy();
        }

        /** Starts the terrain and the cards in the background when they are missing or stale. */
        private void ensure() {
            final Context c = getApplicationContext();
            long now = System.currentTimeMillis();
            if (!loadingData && (pd == null ? now - dataTry > 60_000L : now - dataTry > 90_000L)) {   // moved? the check is cheap (the saved terrain is reused within 1.5 km)
                loadingData = true; dataTry = now;
                new Thread(() -> {
                    try {
                        double[] p = DayNight.loc(c);
                        lat = p[0]; lon = p[1];
                        PanoData dd = PanoData.load(c, lat, lon);
                        if (pd == null || pd.d != dd) pd = new PanoDraw(dd);
                        status = "";
                        try { decl = new GeomagneticField((float) lat, (float) lon, dd.obsEle, System.currentTimeMillis()).getDeclination(); } catch (Throwable ignored) { }
                    } catch (Throwable t) {
                        if (pd == null) status = "Could not load the terrain (" + (String.valueOf(t.getMessage()).contains("busy") ? "servers busy" : t.getClass().getSimpleName()) + "); trying again soon";
                    }
                    loadingData = false;
                    if (vis) h.post(this::draw);
                }).start();
            }
            if (!loadingCards && (cards == null ? now - cardsTry > 60_000L : now - cardsAt > 10 * 60_000L)) {
                loadingCards = true; cardsTry = now;
                final int w = W, hh = H;
                new Thread(() -> {
                    try {
                        double[] p = DayNight.loc(c);
                        SkyScene.prepare(c, p[0], p[1]);
                        SkyScene.cardAlpha = 52;
                        try { cards = SkyScene.cardsBitmap(w, hh, p[0], p[1]); } finally { SkyScene.cardAlpha = 125; }
                        cardsAt = System.currentTimeMillis();
                        try {
                            PanoDraw.visKm = SkyScene.visibilityKm();
                            String tv = android.provider.Settings.Global.getString(c.getContentResolver(), "netspeed_twr");
                            String tr = "";
                            if (tv != null && tv.contains("|")) { String[] pr = tv.split("\\|"); if (pr.length > 1 && System.currentTimeMillis() - Long.parseLong(pr[1]) < 30 * 60_000L) tr = pr[0]; }
                            PanoDraw.towerRaw = tr;
                        } catch (Throwable ignored) { }
                    } catch (Throwable ignored) { }
                    loadingCards = false;
                    if (vis) h.post(this::draw);
                }).start();
            }
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            int ty = e.sensor.getType();
            float[] o = null;
            if (ty == Sensor.TYPE_ACCELEROMETER) {
                for (int i = 0; i < 3; i++) accV[i] = haveAcc ? accV[i] + (e.values[i] - accV[i]) * 0.15f : e.values[i];
                haveAcc = true; return;
            } else if (ty == Sensor.TYPE_MAGNETIC_FIELD) {
                for (int i = 0; i < 3; i++) magV[i] = haveMag ? magV[i] + (e.values[i] - magV[i]) * 0.15f : e.values[i];
                haveMag = true;
                if (!haveAcc) return;
                float[] a = PanoDraw.orientAm(accV, magV, decl);
                if (a == null) return;
                amHead = a[0];
                o = a;   // the plain compass is the one that drives the view
            } else if (ty == Sensor.TYPE_ROTATION_VECTOR) {
                float[] r = PanoDraw.orient(e.values, decl);
                rvHead = r[0];
                if (haveMag && haveAcc) return;   // only used when the plain compass is missing
                o = r;
            } else return;
            if (!gotSensor) { head = o[0]; pit = o[1]; gotSensor = true; }
            else {
                head = (float) ((head + PanoDraw.wrap(o[0] - head) * 0.3 + 360) % 360);
                pit += (o[1] - pit) * 0.3f;
            }
            long now = System.currentTimeMillis();
            if (now - drawAt >= 40) draw();
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

        private void draw() {
            if (!vis) return;
            SurfaceHolder sh = getSurfaceHolder();
            Canvas cv = null;
            try { cv = sh.getSurface().lockHardwareCanvas(); } catch (Throwable t) { cv = null; }
            if (cv == null) try { cv = sh.lockCanvas(); } catch (Throwable t) { cv = null; }
            if (cv == null) return;
            drawAt = System.currentTimeMillis();
            try {
                PanoDraw d = pd;
                if (d == null) {
                    cv.drawColor(Color.rgb(8, 12, 30));
                    tp.setColor(Color.rgb(190, 198, 225)); tp.setTextSize(34f * W / 1080f); tp.setTextAlign(Paint.Align.CENTER);
                    cv.drawText(status, W / 2f, H * 0.45f, tp);
                } else {
                    d.cloud = SkyScene.cloudNowFrac();
                    d.full = false; d.ground3d = true; d.cons = true; d.ghostLimit = H * 0.49f; d.pillY = -1f; d.selBody = null;
                    float hd = gotSensor ? head : 180f;
                    float pt = Math.max(-6f, Math.min(90f, gotSensor ? pit : 0f));
                    String hint = "Facing " + PanoDraw.compass(hd) + " " + Math.round(hd) + "°" + (rvHead >= 0 && amHead >= 0 ? "  (fused " + Math.round(rvHead) + "°)" : "");
                    d.render(cv, W, H, drawAt, lat, lon, hd, pt, 0.47f, H * 0.31f + 110f * W / 1080f, H * 0.31f, 6, hint);
                    Bitmap cb = cards;
                    if (cb != null) {   // the old lock picture was shown about 1.3x zoomed by Android; keep the cards the same size
                        cv.save();
                        cv.translate(0, -0.05f * H);                 // and clear of the charging line at the bottom
                        cv.scale(1.3f, 1.3f, W / 2f, H / 2f);
                        cv.drawBitmap(cb, 0, 0, null);
                        cv.restore();
                    }
                    d.drawPins(cv);
                }
            } catch (Throwable ignored) {
            } finally {
                try { sh.getSurface().unlockCanvasAndPost(cv); } catch (Throwable ignored) { }
            }
        }
    }
}
