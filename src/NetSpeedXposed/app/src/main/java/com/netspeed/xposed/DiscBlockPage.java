package com.netspeed.xposed;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The Distraction blocker card in the More tab. */
final class DiscBlockPage {
    private static final long WAIT_MS = 10 * 60 * 1000L;
    private final DisciplineActivity a;
    private final DiscStore st;
    private final DiscUi ui;

    DiscBlockPage(DisciplineActivity act) {
        a = act;
        st = act.st;
        ui = act.ui;
    }

    private boolean serviceOn() {
        try {
            String s = Settings.Secure.getString(a.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (s == null) return false;
            String me = new ComponentName(a, DiscBlockService.class).flattenToString();
            String short1 = a.getPackageName() + "/" + DiscBlockService.class.getName();
            return s.contains(me) || s.contains(short1);
        } catch (Throwable t) {
            return false;
        }
    }

    void build(LinearLayout out) {
        LinearLayout c = ui.card();
        c.addView(ui.bold("Distraction blocker", 17, ui.fg));
        ui.add(out, c, 12);
        boolean on = DiscBlock.on(st);

        ui.add(c, ui.text("Adult sites are blocked all day. Your chosen apps are blocked at night and during focus blocks.", 12, ui.sub), 4);

        boolean svc = serviceOn();
        ui.add(c, ui.text(svc ? "Accessibility service: ON" : "Accessibility service: OFF (needed to block apps and sites)", 13,
                svc ? ui.green : ui.red), 10);
        if (!svc) {
            ui.add(c, ui.button("Open accessibility settings", false, ui.accent, v -> {
                try {
                    a.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Throwable t) {
                    ui.toast("Open Settings > Accessibility yourself");
                }
            }), 6);
            ui.add(c, ui.text("Find Field Atlas, then switch it on. If it is greyed out: App info > three dots > Allow restricted settings.", 11, ui.sub), 4);
        }

        // master switch
        long offAt = st.lng("blk_off_at", 0);
        if (!on) {
            ui.add(c, ui.button("Turn blocker ON", true, ui.accent, v -> {
                st.setBool("blk_on", true);
                st.setLng("blk_off_at", 0);
                DiscDns.sync(a);
                ui.toast("Blocker is on");
                a.refresh();
            }), 12);
        } else if (offAt == 0) {
            ui.add(c, ui.text("Blocker is ON. While it is on you can only add more apps and sites, not remove them.", 12, ui.green), 12);
            ui.add(c, ui.button("Turn off (10 min wait + pledge)", false, ui.red, v -> {
                st.setLng("blk_off_at", System.currentTimeMillis() + WAIT_MS);
                a.refresh();
            }), 6);
        } else {
            long left = offAt - System.currentTimeMillis();
            if (left > 0) {
                long mins = (left + 59999) / 60000;
                ui.add(c, ui.text("Waiting... about " + mins + " min left before you can turn it off. Think about why you started.", 13, ui.fg), 12);
                ui.add(c, ui.button("Refresh", false, ui.accent, v -> a.refresh()), 6);
                ui.add(c, ui.button("Cancel, keep it on", true, ui.accent, v -> {
                    st.setLng("blk_off_at", 0);
                    a.refresh();
                }), 6);
            } else {
                ui.add(c, ui.text("Wait is over. Type the pledge exactly to turn it off.", 13, ui.fg), 12);
                ui.add(c, ui.button("Type pledge and turn off", true, ui.red, v -> offDialog()), 6);
                ui.add(c, ui.button("Cancel, keep it on", false, ui.accent, v -> {
                    st.setLng("blk_off_at", 0);
                    a.refresh();
                }), 6);
            }
        }

        // apps
        Set<String> sel = DiscBlock.apps(st);
        ui.add(c, ui.text("Blocked apps: " + sel.size() + " chosen", 14, ui.fg), 16);
        ui.add(c, ui.button("Choose apps from installed apps", false, ui.accent, v -> pickApps()), 6);

        // hours
        ui.add(c, ui.text("Apps blocked from " + DiscUi.fmtTime(DiscBlock.fromMin(st) / 60, DiscBlock.fromMin(st) % 60)
                + " to " + DiscUi.fmtTime(DiscBlock.toMin(st) / 60, DiscBlock.toMin(st) % 60), 13, ui.fg), 14);
        LinearLayout hr = ui.hrow();
        ui.addW(hr, ui.button("Start time", false, ui.accent, v -> {
            if (DiscBlock.on(st)) {
                ui.toast("Locked while the blocker is on");
                return;
            }
            int m = DiscBlock.fromMin(st);
            ui.pickTime(a, m / 60, m % 60, (h, mi) -> {
                st.setLng("blk_from", h * 60 + mi);
                a.refresh();
            });
        }), 0);
        ui.addW(hr, ui.button("End time", false, ui.accent, v -> {
            if (DiscBlock.on(st)) {
                ui.toast("Locked while the blocker is on");
                return;
            }
            int m = DiscBlock.toMin(st);
            ui.pickTime(a, m / 60, m % 60, (h, mi) -> {
                st.setLng("blk_to", h * 60 + mi);
                a.refresh();
            });
        }), 8);
        ui.add(c, hr, 6);

        boolean focus = st.bool("blk_focus", true);
        ui.add(c, ui.button(focus ? "Also block during focus blocks: YES" : "Also block during focus blocks: NO", focus, ui.accent, v -> {
            if (DiscBlock.on(st) && st.bool("blk_focus", true)) {
                ui.toast("Locked while the blocker is on");
                return;
            }
            st.setBool("blk_focus", !st.bool("blk_focus", true));
            a.refresh();
        }), 8);

        // sites
        ui.add(c, ui.text("Adult sites (all day, browsers)", 14, ui.fg), 16);
        boolean sites = st.bool("blk_sites", true);
        ui.add(c, ui.button(sites ? "Site blocking: ON" : "Site blocking: OFF", sites, ui.accent, v -> {
            if (DiscBlock.on(st) && st.bool("blk_sites", true)) {
                ui.toast("Locked while the blocker is on");
                return;
            }
            st.setBool("blk_sites", !st.bool("blk_sites", true));
            a.refresh();
        }), 6);
        ui.add(c, ui.button("Add a site or word to block", false, ui.accent, v ->
                ui.prompt(a, "Site (example.com) or a word", "example.com", "", false, false, s -> {
                    String t = s.trim().toLowerCase();
                    if (t.isEmpty()) return;
                    String cur = st.str("blk_custom", "");
                    st.setStr("blk_custom", cur.isEmpty() ? t : cur + "\n" + t);
                    a.refresh();
                })), 6);
        String custom = st.str("blk_custom", "");
        if (!custom.isEmpty()) {
            int n = custom.split("\n").length;
            ui.add(c, ui.text(n + " of your own entries (they can't be removed while the blocker is on)", 11, ui.sub), 4);
            if (!on) {
                ui.add(c, ui.button("Clear my own entries", false, ui.red, v -> {
                    st.setStr("blk_custom", "");
                    a.refresh();
                }), 6);
            }
        }

        // root hosts
        File_status(c);

        ui.add(c, ui.text("Blocked so far: " + st.lng("blk_total", 0) + " times", 12, ui.sub), 12);

        ui.add(c, ui.text("What the blocker last saw", 14, ui.fg), 16);
        ui.add(c, ui.text(st.str("blk_dbg", "Nothing yet. Open a browser, then tap Refresh."), 12, ui.sub), 4);
        ui.add(c, ui.button("Refresh", false, ui.accent, v -> a.refresh()), 6);
    }

    private void File_status(LinearLayout c) {
        ui.add(c, ui.text("Whole-phone block with root (all apps and browsers)", 14, ui.fg), 16);
        java.io.File f = new java.io.File(a.getFilesDir(), "blocklist.txt");
        ui.add(c, ui.text(f.exists() ? "Adult list downloaded." : "Adult list not downloaded yet (a small built-in list is used).", 12, ui.sub), 4);
        ui.add(c, ui.button("Download adult list", false, ui.accent, v -> {
            ui.toast("Downloading...");
            new Thread(() -> {
                String msg;
                try {
                    int n = DiscBlock.download(a);
                    msg = "Saved " + n + " sites";
                } catch (Throwable t) {
                    msg = "Failed: " + t.getMessage();
                }
                final String m = msg;
                a.runOnUiThread(() -> {
                    ui.toast(m);
                    a.refresh();
                });
            }).start();
        }), 6);
        boolean dns = st.bool("blk_dns", false);
        ui.add(c, ui.text("Keyword filter (root): blocks any adult name or keyword in every browser and app, even new mirror sites.", 12, ui.sub), 10);
        ui.add(c, ui.button(dns ? "Keyword filter: ON" : "Keyword filter: OFF", dns, ui.accent, v -> {
            boolean cur = st.bool("blk_dns", false);
            if (cur && DiscBlock.on(st)) {
                ui.toast("Locked while the blocker is on");
                return;
            }
            st.setBool("blk_dns", !cur);
            st.setStr("blk_dns_status", "");
            DiscDns.sync(a);
            a.refresh();
        }), 6);
        String ds = st.str("blk_dns_status", "");
        if (dns) ui.add(c, ui.text((ds.isEmpty() ? "Starting..." : ds) + "  Names blocked so far: " + st.lng("blk_dns_total", 0)
                + (st.str("blk_dns_last", "").isEmpty() ? "" : ". Last: " + st.str("blk_dns_last", "")), 12, ui.sub), 4);
        ui.add(c, ui.text("Apps using their own secure DNS (Chrome 'Secure DNS', Private DNS) skip the hosts file. Turn those off.", 11, ui.sub), 4);
        boolean rootOn = st.bool("blk_root", false);
        ui.add(c, ui.button(rootOn ? "Re-apply hosts file (root)" : "Apply hosts file (root)", false, ui.accent, v -> {
            ui.toast("Applying...");
            new Thread(() -> {
                int n = DiscBlock.applyRoot(a, st);
                a.runOnUiThread(() -> {
                    if (n >= 0) {
                        st.setBool("blk_root", true);
                        ui.toast("Blocking " + n + " lines. Force-stop apps that still open sites, or reboot once.");
                    } else {
                        ui.toast("Root failed. Is Field Atlas allowed in your root manager?");
                    }
                    a.refresh();
                });
            }).start();
        }), 6);
    }

    private void offDialog() {
        EditText e = ui.input("Type the pledge", "", false, true);
        LinearLayout box = ui.col();
        box.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        box.addView(ui.text(DiscBlock.SHORT_PLEDGE, 14, ui.fg));
        box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(a).setTitle("Turn the blocker off").setView(box)
                .setPositiveButton("Turn off", (d, w) -> {
                    if (DiscBlock.normalize(e.getText().toString()).equals(DiscBlock.normalize(DiscBlock.SHORT_PLEDGE))) {
                        st.setBool("blk_on", false);
                        st.setLng("blk_off_at", 0);
                        DiscDns.sync(a);
                        if (st.bool("blk_root", false)) {
                            st.setBool("blk_root", false);
                            new Thread(DiscBlock::removeRoot).start();
                        }
                        ui.toast("Blocker is off");
                    } else {
                        ui.toast("That's not the pledge. Still on.");
                    }
                    a.refresh();
                })
                .setNegativeButton("Keep it on", null).show();
    }

    // ------------------------------------------------------------ app picker

    private static final class Row {
        String pkg;
        String label;
        Drawable icon;
    }

    private void pickApps() {
        PackageManager pm = a.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
        List<Row> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : ris) {
            String p = r.activityInfo.packageName;
            if (p.equals(a.getPackageName()) || !seen.add(p)) continue;
            Row w = new Row();
            w.pkg = p;
            w.label = String.valueOf(r.loadLabel(pm));
            w.icon = r.loadIcon(pm);
            rows.add(w);
        }
        Collections.sort(rows, (x, y) -> x.label.compareToIgnoreCase(y.label));

        final Set<String> original = DiscBlock.apps(st);
        final boolean locked = DiscBlock.on(st);
        final Set<String> chosen = new HashSet<>(original);

        LinearLayout box = ui.col();
        box.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0);
        EditText filter = ui.input("Search apps", "", false, false);
        box.addView(filter, new LinearLayout.LayoutParams(-1, -2));
        if (locked) box.addView(ui.text("Blocker is on: you can add apps, not remove them.", 11, ui.sub));
        LinearLayout list = ui.col();
        ScrollView sv = new ScrollView(a);
        sv.addView(list);
        box.addView(sv, new LinearLayout.LayoutParams(-1, ui.dp(380)));

        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            list.removeAllViews();
            String q = filter.getText().toString().trim().toLowerCase();
            for (Row w : rows) {
                if (!q.isEmpty() && !w.label.toLowerCase().contains(q)) continue;
                LinearLayout r = ui.hrow();
                r.setGravity(Gravity.CENTER_VERTICAL);
                r.setPadding(0, ui.dp(4), 0, ui.dp(4));
                ImageView iv = new ImageView(a);
                iv.setImageDrawable(w.icon);
                r.addView(iv, new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36)));
                TextView tv = ui.text(w.label, 14, ui.fg);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                lp.leftMargin = ui.dp(10);
                r.addView(tv, lp);
                CheckBox cb = new CheckBox(a);
                cb.setChecked(chosen.contains(w.pkg));
                final boolean fixed = locked && original.contains(w.pkg);
                cb.setEnabled(!fixed);
                cb.setOnCheckedChangeListener((b, on) -> {
                    if (on) chosen.add(w.pkg);
                    else chosen.remove(w.pkg);
                });
                r.addView(cb);
                list.addView(r);
            }
        };
        filter.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int x, int y, int z) {
            }

            @Override
            public void onTextChanged(CharSequence s, int x, int y, int z) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                fill[0].run();
            }
        });
        fill[0].run();

        new AlertDialog.Builder(a).setTitle("Apps to block").setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    Set<String> res = new HashSet<>(chosen);
                    if (locked) res.addAll(original);
                    DiscBlock.saveApps(st, res);
                    a.refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }
}
