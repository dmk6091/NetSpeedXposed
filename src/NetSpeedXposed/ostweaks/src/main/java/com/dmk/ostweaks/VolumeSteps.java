package com.dmk.ostweaks;

import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Volume steps (Sound & vibration > Volume button function > Volume steps).
 *
 * Media: ColorOS keeps 160 fine media levels but moves 10 per volume-key press (AudioService
 * adjustStreamVolume uses a fixed step of 100 internal units). The step passed to rescaleStep is
 * replaced with range / chosen steps, live, no restart.
 * Calls and ring/notifications/alarm: their maximum is fixed when AudioService starts, so the new
 * maximum is put in place before createStreamStates() and the saved volume levels are rescaled
 * once, so nothing gets louder. Applies after a restart.
 */
final class VolumeSteps {
    private VolumeSteps() {}

    static final String TAG = "OSTweaks: ";
    static final String K_MEDIA = "ostweaks_vol_media", K_CALL = "ostweaks_vol_call", K_RING = "ostweaks_vol_ring";
    static final File STATE = new File("/data/system/ostweaks_volsteps");
    static final int[] MEDIA = {16, 32, 50, 80, 160}, CALL = {9, 15, 20}, RING = {16, 32};

    // ---------------------------------------------------------------- system_server

    static void installSystem(ClassLoader cl) {
        final Class<?> as = XposedHelpers.findClassIfExists("com.android.server.audio.AudioService", cl);
        if (as == null) { XposedBridge.log(TAG + "volume steps: no AudioService"); return; }
        int a = XposedBridge.hookAllMethods(as, "rescaleStep", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    if (p.args.length != 3 || (Integer) p.args[0] != 100) return;
                    int src = (Integer) p.args[1], dst = (Integer) p.args[2];
                    if (src != 3 && dst != 3) return;
                    Context c = (Context) XposedHelpers.getObjectField(p.thisObject, "mContext");
                    int n = Settings.System.getInt(c.getContentResolver(), K_MEDIA, 16);
                    if (n == 16 || n < 2) return;
                    int range = (Integer) XposedHelpers.callMethod(p.thisObject, "getIndexRange", src);
                    p.args[0] = Math.max(1, Math.round(range / (float) n));
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "volume steps media: " + t);
                }
            }
        }).size();
        int b = XposedBridge.hookAllMethods(as, "createStreamStates", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                try { applyMax(p.thisObject, as); } catch (Throwable t) {
                    XposedBridge.log(TAG + "volume steps calls/ring: " + t);
                }
            }
        }).size();
        XposedBridge.log(TAG + "volume steps (" + a + "+" + b + " hooks)");
    }

    static int[] arr(Class<?> as, String name) throws Exception {
        Field f = as.getDeclaredField(name);
        f.setAccessible(true);
        return (int[]) f.get(null);
    }

    static void applyMax(Object svc, Class<?> as) throws Exception {
        Context c = (Context) XposedHelpers.getObjectField(svc, "mContext");
        ContentResolver cr = c.getContentResolver();
        int[] max = arr(as, "MAX_STREAM_VOLUME");
        int call = Settings.System.getInt(cr, K_CALL, 0), ring = Settings.System.getInt(cr, K_RING, 0);
        // what the saved levels were written for: last applied values, else the ROM's own
        int[] last = {max[0], max[2], max[5], max[4]};
        try {
            String[] s = new String(Files.readAllBytes(STATE.toPath()), StandardCharsets.UTF_8).trim().split(" ");
            for (int i = 0; i < 4 && i < s.length; i++) last[i] = Integer.parseInt(s[i]);
        } catch (Throwable ignored) {}
        int[] want = {call > 0 ? call : max[0], ring > 0 ? ring : max[2], ring > 0 ? ring : max[5], ring > 0 ? ring : max[4]};
        int[] stream = {0, 2, 5, 4};
        String[] key = {"volume_voice", "volume_ring", "volume_notification", "volume_alarm"};
        int[] def = null;
        try { def = arr(Class.forName("android.media.AudioSystem"), "DEFAULT_STREAM_VOLUME"); }
        catch (Throwable ignored) {}
        StringBuilder log = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            int s = stream[i];
            if (want[i] != last[i]) rescaleSaved(cr, key[i], last[i], want[i]);
            max[s] = want[i];
            if (def != null && def[s] > want[i]) def[s] = want[i];
            log.append(key[i]).append('=').append(want[i]).append(' ');
        }
        try (FileOutputStream o = new FileOutputStream(STATE)) {
            o.write((want[0] + " " + want[1] + " " + want[2] + " " + want[3]).getBytes(StandardCharsets.UTF_8));
        }
        XposedBridge.log(TAG + "volume steps: " + log);
    }

    /** saved levels (volume_ring, volume_ring_speaker, ...) from the old maximum to the new one */
    static void rescaleSaved(ContentResolver cr, String prefix, int from, int to) {
        if (from <= 0 || to <= 0) return;
        try (Cursor cu = cr.query(Settings.System.CONTENT_URI, new String[]{"name", "value"}, null, null, null)) {
            if (cu == null) return;
            while (cu.moveToNext()) {
                String n = cu.getString(0), v = cu.getString(1);
                if (n == null || v == null) continue;
                if (!(n.equals(prefix) || n.startsWith(prefix + "_"))) continue;
                if (n.contains("mute") || n.contains("last")) continue;
                int old;
                try { old = Integer.parseInt(v); } catch (NumberFormatException e) { continue; }
                if (old < 0 || old > from) continue;
                int nv = Math.min(to, Math.round(old * to / (float) from));
                if (old > 0 && nv == 0) nv = 1;
                Settings.System.putInt(cr, n, nv);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "volume steps rescale " + prefix + ": " + t);
        }
    }

    // ---------------------------------------------------------------- Settings

    static final String ROW = "ost_volume_steps";

    static void installSettings(final ClassLoader cl) {
        Class<?> frag = XposedHelpers.findClassIfExists("com.oplus.settings.feature.sound.SoundSettingsFragment", cl);
        if (frag == null) { XposedBridge.log(TAG + "volume steps: no SoundSettingsFragment"); return; }
        int n = XposedBridge.hookAllMethods(frag, "onResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                try { addRow(p.thisObject, cl); } catch (Throwable t) { XposedBridge.log(TAG + "volume steps row: " + t); }
            }
        }).size();
        XposedBridge.log(TAG + "Settings: volume steps row (" + n + ")");
    }

    static int media(Context c) { return Settings.System.getInt(c.getContentResolver(), K_MEDIA, 16); }

    static int savedCall(Context c, AudioManager am) {
        return Settings.System.getInt(c.getContentResolver(), K_CALL, am.getStreamMaxVolume(0));
    }

    static int savedRing(Context c, AudioManager am) {
        return Settings.System.getInt(c.getContentResolver(), K_RING, am.getStreamMaxVolume(2));
    }

    static String summary(Context c) {
        AudioManager am = c.getSystemService(AudioManager.class);
        int call = savedCall(c, am), ring = savedRing(c, am);
        boolean pending = call != am.getStreamMaxVolume(0) || ring != am.getStreamMaxVolume(2);
        return "Media " + media(c) + " · Calls " + call + " · Ring " + ring + (pending ? " (restart to apply)" : "");
    }

    static void addRow(final Object frag, ClassLoader cl) throws Throwable {
        final Context ctx = (Context) XposedHelpers.callMethod(frag, "getContext");
        if (ctx == null) return;
        Object row = XposedHelpers.callMethod(frag, "findPreference", (CharSequence) ROW);
        if (row == null) {
            Object group = XposedHelpers.callMethod(frag, "findPreference", (CharSequence) "volume_key_category");
            if (group == null) group = XposedHelpers.callMethod(frag, "getPreferenceScreen");
            if (group == null) return;
            Class<?> jc = XposedHelpers.findClassIfExists("com.coui.appcompat.preference.COUIJumpPreference", cl);
            if (jc == null) jc = XposedHelpers.findClass("androidx.preference.Preference", cl);
            row = jc.getConstructor(Context.class).newInstance(ctx);
            XposedHelpers.callMethod(row, "setKey", ROW);
            XposedHelpers.callMethod(row, "setTitle", (CharSequence) "Volume steps");
            XposedHelpers.callMethod(row, "setPersistent", false);
            int count = (Integer) XposedHelpers.callMethod(group, "getPreferenceCount"), top = 0;
            for (int i = 0; i < count; i++)
                top = Math.max(top, (Integer) XposedHelpers.callMethod(XposedHelpers.callMethod(group, "getPreference", i), "getOrder"));
            XposedHelpers.callMethod(row, "setOrder", top + 1);
            Class<?> lis = XposedHelpers.findClass("androidx.preference.Preference$OnPreferenceClickListener", cl);
            final Object fr = row;
            Object listener = Proxy.newProxyInstance(cl, new Class<?>[]{lis}, (proxy, m, args) -> {
                if ("onPreferenceClick".equals(m.getName())) {
                    Context act = (Context) XposedHelpers.callMethod(frag, "getActivity");
                    show(act != null ? act : ctx, fr);
                    return true;
                }
                if ("hashCode".equals(m.getName())) return System.identityHashCode(proxy);
                if ("equals".equals(m.getName())) return proxy == args[0];
                if ("toString".equals(m.getName())) return "VolumeStepsListener";
                return null;
            });
            XposedHelpers.callMethod(row, "setOnPreferenceClickListener", listener);
            XposedHelpers.callMethod(group, "addPreference", row);
        }
        XposedHelpers.callMethod(row, "setSummary", (CharSequence) summary(ctx));
    }

    // ---------------------------------------------------------------- dialog

    static int accent(Context c) {
        TypedValue tv = new TypedValue();
        if (c.getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true) && tv.type >= TypedValue.TYPE_FIRST_COLOR_INT) {
            int v = tv.data;
            // some ColorOS themes resolve this to white / transparent: then use ColorOS blue
            double lum = (0.299 * Color.red(v) + 0.587 * Color.green(v) + 0.114 * Color.blue(v)) / 255;
            if (Color.alpha(v) > 200 && lum < 0.75) return v;
        }
        return 0xFF3478F6;
    }

    static boolean dark(Context c) {
        return (c.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    interface Pick { void on(int v); }

    static LinearLayout chips(final Context c, final int[] vals, int sel, final Pick pick) {
        final float dp = c.getResources().getDisplayMetrics().density;
        final int acc = accent(c);
        final int off = dark(c) ? 0x22FFFFFF : 0xFFEEF0F4, offText = dark(c) ? 0xFFE6E6E6 : 0xFF222222;
        final LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final TextView[] tvs = new TextView[vals.length];
        for (int i = 0; i < vals.length; i++) {
            final int idx = i;
            TextView t = new TextView(c);
            t.setText(String.valueOf(vals[i]));
            t.setGravity(Gravity.CENTER);
            t.setTextSize(15);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, (int) (40 * dp), 1f);
            if (i > 0) lp.leftMargin = (int) (8 * dp);
            row.addView(t, lp);
            tvs[i] = t;
            t.setOnClickListener(v -> {
                for (int j = 0; j < tvs.length; j++) style(tvs[j], j == idx, acc, off, offText, dp);
                pick.on(vals[idx]);
            });
        }
        for (int j = 0; j < tvs.length; j++) style(tvs[j], vals[j] == sel, acc, off, offText, dp);
        return row;
    }

    static void style(TextView t, boolean on, int acc, int off, int offText, float dp) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(20 * dp);
        g.setColor(on ? acc : off);
        t.setBackground(g);
        t.setTextColor(on ? Color.WHITE : offText);
    }

    static TextView label(Context c, String text, String tag, boolean live) {
        float dp = c.getResources().getDisplayMetrics().density;
        TextView t = new TextView(c);
        android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(text + "   " + tag);
        sb.setSpan(new android.text.style.ForegroundColorSpan(live ? 0xFF2F6CF6 : 0xFFB26A00),
                text.length() + 3, sb.length(), 0);
        sb.setSpan(new android.text.style.RelativeSizeSpan(0.82f), text.length() + 3, sb.length(), 0);
        t.setText(sb);
        t.setTextSize(14);
        t.setTextColor(dark(c) ? 0xFFBBBBBB : 0xFF555555);
        t.setPadding(0, (int) (16 * dp), 0, (int) (8 * dp));
        return t;
    }

    static void show(final Context c, final Object row) {
        final ContentResolver cr = c.getContentResolver();
        final AudioManager am = c.getSystemService(AudioManager.class);
        final int curCall = am.getStreamMaxVolume(0), curRing = am.getStreamMaxVolume(2);
        final int[] pend = {savedCall(c, am), savedRing(c, am)};
        float dp = c.getResources().getDisplayMetrics().density;

        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (24 * dp), (int) (4 * dp), (int) (24 * dp), (int) (8 * dp));
        TextView sub = new TextView(c);
        sub.setText("More steps give finer control with the volume buttons.");
        sub.setTextSize(13);
        sub.setTextColor(dark(c) ? 0xFF9A9A9A : 0xFF777777);
        box.addView(sub);

        box.addView(label(c, "Media", "applies instantly", true));
        box.addView(chips(c, MEDIA, media(c), v -> Settings.System.putInt(cr, K_MEDIA, v)));
        box.addView(label(c, "Calls", "after restart", false));
        box.addView(chips(c, withCurrent(CALL, curCall), pend[0], v -> pend[0] = v));
        box.addView(label(c, "Ring, notifications & alarm", "after restart", false));
        box.addView(chips(c, withCurrent(RING, curRing), pend[1], v -> pend[1] = v));

        final AlertDialog d = new AlertDialog.Builder(c)
                .setTitle("Volume steps")
                .setView(box)
                .setPositiveButton("Done", null)
                .create();
        d.setOnDismissListener(x -> {
            try { XposedHelpers.callMethod(row, "setSummary", (CharSequence) summary(c)); } catch (Throwable ignored) {}
        });
        d.setOnShowListener(x -> {
            android.widget.Button ok = d.getButton(AlertDialog.BUTTON_POSITIVE);
            ok.setTextColor(accent(c));
            ok.setOnClickListener(v -> {
                Settings.System.putInt(cr, K_CALL, pend[0]);
                Settings.System.putInt(cr, K_RING, pend[1]);
                d.dismiss();
                if (pend[0] != curCall || pend[1] != curRing) askRestart(c);
            });
        });
        round(d, c);
        d.show();
    }

    static void round(AlertDialog d, Context c) {
        try {
            float dp = c.getResources().getDisplayMetrics().density;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(28 * dp);
            g.setColor(dark(c) ? 0xFF242424 : Color.WHITE);
            d.getWindow().setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(g, (int) (16 * dp)));
        } catch (Throwable ignored) {}
    }

    static void colorButtons(AlertDialog d, Context c) {
        d.setOnShowListener(x -> {
            for (int w : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE}) {
                android.widget.Button b = d.getButton(w);
                if (b != null) b.setTextColor(accent(c));
            }
        });
    }

    /** the ROM's own maximum is always offered, so the current value can be kept */
    static int[] withCurrent(int[] opts, int cur) {
        for (int o : opts) if (o == cur) return opts;
        int[] r = new int[opts.length + 1];
        r[0] = cur;
        System.arraycopy(opts, 0, r, 1, opts.length);
        java.util.Arrays.sort(r);
        return r;
    }

    static void askRestart(final Context c) {
        AlertDialog r = new AlertDialog.Builder(c)
                .setTitle("Restart to apply?")
                .setMessage("The new call and ring volume steps apply after a restart. Your current volume levels are kept.")
                .setNegativeButton("Later", null)
                .setPositiveButton("Restart now", (x, y) -> {
                    try { c.getSystemService(PowerManager.class).reboot(null); }
                    catch (Throwable t) { XposedBridge.log(TAG + "volume steps restart: " + t); }
                })
                .create();
        colorButtons(r, c);
        round(r, c);
        r.show();
    }
}
