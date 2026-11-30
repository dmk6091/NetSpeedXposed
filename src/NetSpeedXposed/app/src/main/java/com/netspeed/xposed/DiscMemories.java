package com.netspeed.xposed;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.media.ExifInterface;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.LruCache;
import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Photo memories: kept in the app's private folder with the time and the place they were taken. */
public final class DiscMemories {
    static final int REQ_PICK = 71, REQ_CAM = 72, REQ_LOC = 73;
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(48);
    private static Uri camUri;

    private final DisciplineActivity a;
    private final DiscStore st;
    private final DiscUi ui;
    private boolean pendingCam;

    DiscMemories(DisciplineActivity act) {
        a = act;
        st = act.st;
        ui = act.ui;
    }

    // ------------------------------------------------------------ images

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "memories");
        d.mkdirs();
        return d;
    }

    static Bitmap decode(File f, int px) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int s = 1;
            while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = s;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (b == null) return null;
            int rot = 0;
            try {
                int ori = new ExifInterface(f.getAbsolutePath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                if (ori == ExifInterface.ORIENTATION_ROTATE_90) rot = 90;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_180) rot = 180;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_270) rot = 270;
            } catch (Throwable ignored) {
            }
            if (rot != 0) {
                Matrix m = new Matrix();
                m.postRotate(rot);
                b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    static void loadInto(final ImageView iv, final File f, final int px) {
        final String key = f.getName() + "@" + px;
        iv.setTag(key);
        Bitmap c = CACHE.get(key);
        if (c != null) {
            iv.setImageBitmap(c);
            return;
        }
        iv.setImageDrawable(null);
        POOL.execute(() -> {
            final Bitmap b = decode(f, px);
            if (b == null) return;
            CACHE.put(key, b);
            iv.post(() -> {
                if (key.equals(iv.getTag())) iv.setImageBitmap(b);
            });
        });
    }

    // ------------------------------------------------------------ adding photos

    void addFromGallery() {
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        a.startActivityForResult(Intent.createChooser(i, "Add photos"), REQ_PICK);
    }

    private boolean hasLocPermission() {
        return a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || a.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    void addFromCamera() {
        if (!hasLocPermission()) {
            pendingCam = true;
            a.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            return;
        }
        launchCamera();
    }

    void onPermission(int req) {
        if (req == REQ_LOC && pendingCam) {
            pendingCam = false;
            launchCamera();
        }
    }

    private void launchCamera() {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "memory_" + System.currentTimeMillis() + ".jpg");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            camUri = a.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, camUri);
            a.startActivityForResult(i, REQ_CAM);
        } catch (Throwable e) {
            ui.toast("No camera app found");
        }
    }

    void onResult(int req, int res, Intent data) {
        if (req == REQ_PICK && res == Activity.RESULT_OK && data != null) {
            List<Uri> uris = new ArrayList<>();
            ClipData cd = data.getClipData();
            if (cd != null) for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            if (!uris.isEmpty()) importUris(uris, false);
        } else if (req == REQ_CAM) {
            Uri u = camUri;
            camUri = null;
            if (u == null) return;
            if (res == Activity.RESULT_OK) {
                List<Uri> one = new ArrayList<>();
                one.add(u);
                importUris(one, true);
            } else {
                try {
                    a.getContentResolver().delete(u, null, null);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void importUris(final List<Uri> uris, final boolean camera) {
        ui.toast("Saving…");
        new Thread(() -> {
            Location loc = camera ? locationNow() : null;
            for (Uri u : uris) {
                importOne(u, camera, loc);
                if (camera) {
                    try {
                        a.getContentResolver().delete(u, null, null);
                    } catch (Throwable ignored) {
                    }
                }
            }
            a.runOnUiThread(() -> {
                a.refresh();
                ui.toast("Saved to memories");
            });
        }).start();
    }

    private void importOne(Uri u, boolean camera, Location loc) {
        long now = System.currentTimeMillis();
        String name = "m_" + now + "_" + (int) (Math.random() * 1000) + ".jpg";
        File out = new File(dir(a), name);
        try (InputStream in = a.getContentResolver().openInputStream(u); FileOutputStream fo = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) fo.write(buf, 0, n);
        } catch (Exception e) {
            out.delete();
            return;
        }
        long taken = now;
        boolean tk = false, hasLoc = false;
        double lat = 0, lon = 0;
        try {
            SimpleDateFormat exf = new SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US);
            ExifInterface ex = new ExifInterface(out.getAbsolutePath());
            String dt = ex.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
            if (dt == null) dt = ex.getAttribute(ExifInterface.TAG_DATETIME);
            if (dt != null) {
                Date d = exf.parse(dt);
                if (d != null) {
                    taken = d.getTime();
                    tk = true;
                }
            }
            float[] ll = new float[2];
            if (ex.getLatLong(ll)) {
                lat = ll[0];
                lon = ll[1];
                hasLoc = true;
            }
            if (camera) {
                if (!tk) {
                    taken = now;
                    tk = true;
                    ex.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, exf.format(new Date(now)));
                }
                if (!hasLoc && loc != null) {
                    lat = loc.getLatitude();
                    lon = loc.getLongitude();
                    hasLoc = true;
                    setGps(ex, lat, lon);
                }
                ex.saveAttributes();
            }
        } catch (Throwable ignored) {
        }
        String place = hasLoc ? placeName(lat, lon) : "";
        JSONObject rec = DiscStore.o("f", name, "added", now, "taken", taken, "tk", tk, "loc", hasLoc,
                "lat", lat, "lon", lon, "place", place, "note", "", "urge", false);
        synchronized (DiscMemories.class) {
            JSONArray p = st.photos();
            p.put(rec);
            st.savePhotos(p);
        }
    }

    /** Writes a position into the photo's EXIF tags (the framework class has no setter for it). */
    private static void setGps(ExifInterface ex, double lat, double lon) {
        ex.setAttribute(ExifInterface.TAG_GPS_LATITUDE, dms(lat));
        ex.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, lat >= 0 ? "N" : "S");
        ex.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, dms(lon));
        ex.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, lon >= 0 ? "E" : "W");
    }

    private static String dms(double v) {
        v = Math.abs(v);
        int d = (int) v;
        double mf = (v - d) * 60;
        int m = (int) mf;
        long sec = Math.round((mf - m) * 60 * 10000);
        return d + "/1," + m + "/1," + sec + "/10000";
    }

    private Location locationNow() {
        if (!hasLocPermission()) return null;
        LocationManager lm = (LocationManager) a.getSystemService(Context.LOCATION_SERVICE);
        Location best = null;
        try {
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (Throwable ignored) {
        }
        if (best != null && System.currentTimeMillis() - best.getTime() < 5 * 60000L) return best;
        final Location[] got = new Location[1];
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            String prov = lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER
                    : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER : null;
            if (prov != null) {
                lm.getCurrentLocation(prov, null, a.getMainExecutor(), loc -> {
                    got[0] = loc;
                    latch.countDown();
                });
                latch.await(10, TimeUnit.SECONDS);
            }
        } catch (Throwable ignored) {
        }
        return got[0] != null ? got[0] : best;
    }

    private String placeName(double lat, double lon) {
        try {
            if (!Geocoder.isPresent()) return "";
            List<Address> l = new Geocoder(a, Locale.getDefault()).getFromLocation(lat, lon, 1);
            if (l == null || l.isEmpty()) return "";
            Address ad = l.get(0);
            List<String> parts = new ArrayList<>();
            for (String s : new String[]{ad.getSubLocality(), ad.getLocality(), ad.getAdminArea()})
                if (s != null && !s.isEmpty() && !parts.contains(s)) parts.add(s);
            if (parts.isEmpty() && ad.getMaxAddressLineIndex() >= 0) return ad.getAddressLine(0);
            StringBuilder sb = new StringBuilder();
            for (String s : parts) sb.append(sb.length() > 0 ? ", " : "").append(s);
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    // ------------------------------------------------------------ the page

    void build(LinearLayout out) {
        out.addView(ui.bold("Memories", 26, ui.fg));
        ui.add(out, ui.text("Photos stay on this phone with the date, time and place they were taken. "
                + "Take one at Done, or add old ones.", 13, ui.sub), 2);
        LinearLayout btns = ui.hrow();
        ui.addW(btns, ui.button("Add from gallery", true, ui.accent, v -> addFromGallery()), 0);
        ui.addW(btns, ui.button("Take photo", false, ui.accent, v -> addFromCamera()), 10);
        ui.add(out, btns, 12);

        List<JSONObject> list = sorted();
        if (list.isEmpty()) {
            LinearLayout c = ui.card();
            c.addView(ui.text("No memories yet. Add your first photo, then it will appear here with its date and place.", 14, ui.sub));
            ui.add(out, c, 14);
            return;
        }
        ui.add(out, ui.text(list.size() + (list.size() == 1 ? " memory" : " memories"), 13, ui.sub), 12);

        // a year ago
        long yearAgo = System.currentTimeMillis() - 365 * DiscStore.DAY;
        List<JSONObject> ya = new ArrayList<>();
        for (JSONObject r : list) if (Math.abs(r.optLong("taken") - yearAgo) < 3 * DiscStore.DAY) ya.add(r);
        if (!ya.isEmpty()) {
            LinearLayout c = ui.card();
            c.addView(ui.bold("A year ago", 16, ui.fg));
            HorizontalScrollView hs = new HorizontalScrollView(a);
            LinearLayout row = ui.hrow();
            for (JSONObject r : ya) row.addView(thumb(r, ui.dp(110)), margins(ui.dp(110), 0, 8));
            hs.addView(row);
            ui.add(c, hs, 8);
            ui.add(out, c, 10);
        }

        int w = (a.getResources().getDisplayMetrics().widthPixels - ui.dp(32) - ui.dp(12)) / 3;
        String lastMonth = "";
        LinearLayout row = null;
        int inRow = 0;
        SimpleDateFormat mf = new SimpleDateFormat("MMMM yyyy", Locale.getDefault());
        for (JSONObject r : list) {
            String m = mf.format(new Date(r.optLong("taken")));
            if (!m.equals(lastMonth)) {
                lastMonth = m;
                ui.add(out, ui.bold(m, 15, ui.accent), 16);
                row = null;
                inRow = 0;
            }
            if (row == null || inRow == 3) {
                row = ui.hrow();
                ui.add(out, row, 6);
                inRow = 0;
            }
            row.addView(thumb(r, w), margins(w, 0, inRow == 2 ? 0 : 6));
            inRow++;
        }
        ui.add(out, ui.button("Save a copy of all photos to Pictures", false, ui.accent, v -> exportAll()), 20);
    }

    private LinearLayout.LayoutParams margins(int size, int top, int right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.topMargin = ui.dp(top);
        lp.rightMargin = ui.dp(right);
        return lp;
    }

    private List<JSONObject> sorted() {
        JSONArray p = st.photos();
        List<JSONObject> l = new ArrayList<>();
        for (int i = 0; i < p.length(); i++) {
            JSONObject x = p.optJSONObject(i);
            if (x != null && new File(dir(a), x.optString("f")).exists()) l.add(x);
        }
        Collections.sort(l, new Comparator<JSONObject>() {
            @Override
            public int compare(JSONObject x, JSONObject y) {
                return Long.compare(y.optLong("taken"), x.optLong("taken"));
            }
        });
        return l;
    }

    private View thumb(final JSONObject r, int size) {
        ImageView iv = new ImageView(a);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(ui.card);
        final String f = r.optString("f");
        loadInto(iv, new File(dir(a), f), size);
        iv.setOnClickListener(v -> viewer(f));
        return iv;
    }

    // ------------------------------------------------------------ viewer and edits

    private JSONObject find(String f) {
        JSONArray p = st.photos();
        for (int i = 0; i < p.length(); i++) {
            JSONObject x = p.optJSONObject(i);
            if (x != null && f.equals(x.optString("f"))) return x;
        }
        return null;
    }

    private void update(String f, String key, Object val) {
        synchronized (DiscMemories.class) {
            JSONArray p = st.photos();
            for (int i = 0; i < p.length(); i++) {
                JSONObject x = p.optJSONObject(i);
                if (x != null && f.equals(x.optString("f"))) DiscStore.put(x, key, val);
            }
            st.savePhotos(p);
        }
    }

    private void viewer(final String f) {
        final JSONObject r = find(f);
        if (r == null) return;
        ScrollView sv = new ScrollView(a);
        LinearLayout col = ui.col();
        col.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        sv.addView(col);
        ImageView iv = new ImageView(a);
        iv.setAdjustViewBounds(true);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        col.addView(iv, new LinearLayout.LayoutParams(-1, -2));
        loadInto(iv, new File(dir(a), f), 1400);

        long t = r.optLong("taken");
        boolean tk = r.optBoolean("tk");
        ui.add(col, ui.bold((tk ? "Taken " : "Added ") + DiscUi.fmtDateTime(tk ? t : r.optLong("added")), 15, ui.fg), 10);
        if (r.optBoolean("loc")) {
            String place = r.optString("place");
            String ll = String.format(Locale.US, "%.5f, %.5f", r.optDouble("lat"), r.optDouble("lon"));
            ui.add(col, ui.text((place.isEmpty() ? "" : place + "\n") + ll, 14, ui.sub), 4);
            ui.add(col, ui.button("Open in maps", false, ui.accent, v -> {
                try {
                    String q = r.optDouble("lat") + "," + r.optDouble("lon");
                    a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + q + "?q=" + q)));
                } catch (Throwable e) {
                    ui.toast("No maps app found");
                }
            }), 8);
        } else ui.add(col, ui.text("No place saved for this photo.", 14, ui.sub), 4);
        String note = r.optString("note");
        if (!note.isEmpty()) ui.add(col, ui.text(note, 15, ui.fg), 8);
        if (r.optBoolean("urge")) ui.add(col, ui.text("Shown on the urge screen", 13, ui.accent), 6);

        new AlertDialog.Builder(a).setView(sv)
                .setPositiveButton("Close", null)
                .setNegativeButton("Delete", (d, w) -> ui.confirm(a, "Delete this memory from the phone?", () -> delete(f)))
                .setNeutralButton("More", (d, w) -> more(f))
                .show();
    }

    private void more(final String f) {
        final JSONObject r = find(f);
        if (r == null) return;
        boolean urge = r.optBoolean("urge");
        String[] items = {"Edit note", urge ? "Remove from the urge screen" : "Show on the urge screen",
                r.optBoolean("loc") ? "Update place to where I am now" : "Set place to where I am now"};
        new AlertDialog.Builder(a).setItems(items, (d, which) -> {
            if (which == 0) ui.prompt(a, "Note", "What was this moment?", r.optString("note"), false, true, s -> {
                update(f, "note", s);
                a.refresh();
            });
            else if (which == 1) {
                update(f, "urge", !urge);
                a.refresh();
            } else setPlaceNow(f);
        }).show();
    }

    private void setPlaceNow(final String f) {
        if (!hasLocPermission()) {
            a.requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            return;
        }
        ui.toast("Finding your location…");
        new Thread(() -> {
            Location l = locationNow();
            if (l == null) {
                a.runOnUiThread(() -> ui.toast("Couldn't get your location"));
                return;
            }
            String place = placeName(l.getLatitude(), l.getLongitude());
            update(f, "loc", true);
            update(f, "lat", l.getLatitude());
            update(f, "lon", l.getLongitude());
            update(f, "place", place);
            a.runOnUiThread(() -> {
                a.refresh();
                ui.toast("Place saved");
            });
        }).start();
    }

    private void delete(String f) {
        synchronized (DiscMemories.class) {
            JSONArray p = st.photos();
            JSONArray b = new JSONArray();
            for (int i = 0; i < p.length(); i++) {
                JSONObject x = p.optJSONObject(i);
                if (x != null && !f.equals(x.optString("f"))) b.put(x);
            }
            st.savePhotos(b);
        }
        new File(dir(a), f).delete();
        a.refresh();
    }

    void exportAll() {
        ui.toast("Saving copies…");
        new Thread(() -> {
            final int[] n = {0};
            SimpleDateFormat nf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
            for (JSONObject r : sorted()) {
                try {
                    File src = new File(dir(a), r.optString("f"));
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Images.Media.DISPLAY_NAME, "memory_" + nf.format(new Date(r.optLong("taken"))) + ".jpg");
                    v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Field Atlas memories");
                    v.put(MediaStore.Images.Media.DATE_TAKEN, r.optLong("taken"));
                    Uri u = a.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                    if (u == null) continue;
                    try (OutputStream os = a.getContentResolver().openOutputStream(u); InputStream is = new FileInputStream(src)) {
                        byte[] buf = new byte[65536];
                        int k;
                        while ((k = is.read(buf)) > 0) os.write(buf, 0, k);
                    }
                    n[0]++;
                } catch (Throwable ignored) {
                }
            }
            a.runOnUiThread(() -> ui.toast(n[0] + " photos saved to Pictures/Field Atlas memories"));
        }).start();
    }
}
