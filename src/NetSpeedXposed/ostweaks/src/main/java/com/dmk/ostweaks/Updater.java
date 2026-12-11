package com.dmk.ostweaks;

import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * "Updates" card: checks the GitHub release (modules-other) when the app opens.
 * OxygenOSTweaks.txt next to the APK holds "<version> <source hash>"; a different source hash means
 * this module changed. Update downloads the APK and installs it with root from a detached script
 * (the install stops this app), which then restarts System UI and the launcher and reopens the app.
 */
final class Updater {
    static final String BASE = "https://github.com/dmk6091/NetSpeedXposed/releases/download/modules-other/";

    private final MainActivity a;
    private TextView title, sub;
    private Button btn;
    private ProgressBar bar;
    private String remoteVer;

    private Updater(MainActivity a) { this.a = a; }

    static void card(MainActivity a, LinearLayout root) {
        new Updater(a).build(root);
    }

    private String localVer() {
        try { return a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName; }
        catch (Throwable t) { return "?"; }
    }

    private void build(LinearLayout root) {
        LinearLayout c = a.card(root, "UPDATES");
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, a.dp(8), 0, a.dp(4));
        LinearLayout left = new LinearLayout(a);
        left.setOrientation(LinearLayout.VERTICAL);
        title = a.text("Version " + localVer(), 15, MainActivity.TXT, false);
        sub = a.text("Checking GitHub…", 12, MainActivity.DIM, false);
        left.addView(title);
        left.addView(sub);
        r.addView(left, a.lp(1));
        btn = new Button(a);
        btn.setAllCaps(false);
        btn.setTextColor(0xFFFFFFFF);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF2F6FE8);
        g.setCornerRadius(a.dp(20));
        btn.setBackground(g);
        btn.setText("Check");
        btn.setOnClickListener(v -> check());
        r.addView(btn, new LinearLayout.LayoutParams(-2, a.dp(40)));
        c.addView(r);
        bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setVisibility(View.GONE);
        c.addView(bar, new LinearLayout.LayoutParams(-1, a.dp(10)));
        check();
    }

    private void state(String t, String s, String button, View.OnClickListener l) {
        a.ui.post(() -> {
            title.setText(t);
            sub.setText(s);
            if (button == null) btn.setVisibility(View.GONE);
            else { btn.setVisibility(View.VISIBLE); btn.setText(button); btn.setOnClickListener(l); }
        });
    }

    private void check() {
        state("Version " + localVer(), "Checking GitHub…", null, null);
        new Thread(() -> {
            try {
                String txt = new String(get(BASE + "OxygenOSTweaks.txt", null), "UTF-8").trim();
                String[] f = txt.split("\\s+");
                remoteVer = f[0];
                String remoteHash = f.length > 1 ? f[1] : "";
                String mine = a.getString(R.string.ost_src_hash);
                if (remoteHash.equals(mine))
                    state("Version " + localVer(), "Up to date", "Check", v -> check());
                else
                    state("Update available", localVer() + " → " + remoteVer, "Update", v -> update());
            } catch (Throwable t) {
                state("Version " + localVer(), "Couldn't check (" + t.getClass().getSimpleName() + ")", "Check", v -> check());
            }
        }).start();
    }

    private void update() {
        state("Installing " + remoteVer + "…", "Downloading, then installing with root", null, null);
        a.ui.post(() -> { bar.setVisibility(View.VISIBLE); bar.setProgress(0); });
        new Thread(() -> {
            try {
                File apk = new File(a.getCacheDir(), "update.apk");
                try (OutputStream o = new FileOutputStream(apk)) { get(BASE + "OxygenOSTweaks.apk", o); }
                File sh = new File(a.getCacheDir(), "update.sh");
                String tmp = "/data/local/tmp/ostweaks_update.apk";
                String script = "#!/system/bin/sh\n"
                        // leave this app's process group, the install stops the app
                        + "echo $$ > /sys/fs/cgroup/cgroup.procs 2>/dev/null\n"
                        + "sleep 1\n"
                        + "cp '" + apk.getAbsolutePath() + "' " + tmp + "; chmod 644 " + tmp + "\n"
                        + "pm install -r " + tmp + " > /data/local/tmp/ostweaks_update.log 2>&1\n"
                        + "rm -f " + tmp + "\n"
                        + "if grep -q Success /data/local/tmp/ostweaks_update.log; then\n"
                        + "  kill $(pidof com.android.systemui); am force-stop com.android.launcher; am force-stop com.android.settings\n"
                        + "  sleep 3; am start -n com.dmk.ostweaks/.MainActivity --es updated '" + remoteVer + "'\n"
                        + "else\n"
                        + "  am start -n com.dmk.ostweaks/.MainActivity --es updated 'failed: '\"$(tail -n1 /data/local/tmp/ostweaks_update.log)\"\n"
                        + "fi\n";
                try (OutputStream o = new FileOutputStream(sh)) { o.write(script.getBytes("UTF-8")); }
                String out = MainActivity.su("setsid sh '" + sh.getAbsolutePath() + "' </dev/null >/dev/null 2>&1 &");
                if (out == null) {
                    a.ui.post(() -> { bar.setVisibility(View.GONE); Toast.makeText(a, "Root not available", Toast.LENGTH_SHORT).show(); });
                    state("Update available", localVer() + " → " + remoteVer, "Update", v -> update());
                }
            } catch (Throwable t) {
                a.ui.post(() -> bar.setVisibility(View.GONE));
                state("Update available", "Download failed (" + t.getClass().getSimpleName() + ")", "Retry", v -> update());
            }
        }).start();
    }

    /** GET url; writes to out (with progress) or returns the bytes when out is null. Follows redirects. */
    private byte[] get(String url, OutputStream out) throws Exception {
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("Cache-Control", "no-cache");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) { url = c.getHeaderField("Location"); c.disconnect(); continue; }
            if (code != 200) throw new Exception("HTTP " + code);
            long len = c.getContentLengthLong();
            java.io.ByteArrayOutputStream mem = out == null ? new java.io.ByteArrayOutputStream() : null;
            OutputStream o = out != null ? out : mem;
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[16384];
                long done = 0;
                int n;
                while ((n = in.read(buf)) > 0) {
                    o.write(buf, 0, n);
                    done += n;
                    if (out != null && len > 0) { final int pc = (int) (done * 100 / len); a.ui.post(() -> bar.setProgress(pc)); }
                }
            }
            return mem == null ? null : mem.toByteArray();
        }
        throw new Exception("too many redirects");
    }
}
