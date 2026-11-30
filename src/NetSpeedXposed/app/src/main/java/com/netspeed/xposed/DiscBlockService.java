package com.netspeed.xposed;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Sends you home when a chosen app opens at a blocked time, or a browser shows an adult site. */
public class DiscBlockService extends AccessibilityService {
    private DiscStore st;
    private long lastAction;
    private Set<String> browsers = new HashSet<>();
    private long browsersAt;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        st = new DiscStore(this);
    }

    private Set<String> browsers() {
        long now = System.currentTimeMillis();
        if (!browsers.isEmpty() && now - browsersAt < 10 * 60 * 1000L) return browsers;
        Set<String> s = new HashSet<>();
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com"));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            List<ResolveInfo> l = getPackageManager().queryIntentActivities(i, PackageManager.MATCH_ALL);
            for (ResolveInfo r : l) if (r.activityInfo != null) s.add(r.activityInfo.packageName);
        } catch (Throwable ignored) {
        }
        browsers = s;
        browsersAt = now;
        return s;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        try {
            if (e == null || e.getPackageName() == null) return;
            if (st == null) st = new DiscStore(this);
            if (!DiscBlock.on(st)) return;
            String pkg = e.getPackageName().toString();
            if (pkg.equals(getPackageName())) return;
            long now = System.currentTimeMillis();
            if (now - lastAction < 1500) return;

            if (DiscBlock.appsBlockedNow(st) && DiscBlock.apps(st).contains(pkg)) {
                kick("This app is blocked right now. Go back to your goals.");
                return;
            }

            if (st.bool("blk_sites", true) && e.getEventType() == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                    && e.getText() != null && DiscBlock.hasKeyword(st, e.getText().toString())) {
                kick("Blocked. You typed something you promised to avoid.");
                return;
            }

            if (st.bool("blk_sites", true) && !isSystemUi(pkg)) {
                AccessibilityNodeInfo r2 = getRootInActiveWindow();
                if (r2 != null) {
                    StringBuilder fields = new StringBuilder();
                    StringBuilder page = new StringBuilder();
                    collect(r2, fields, page, 0, browsers().contains(pkg));
                    if (DiscBlock.hasKeyword(st, fields.toString())
                            || (browsers().contains(pkg) && DiscBlock.hasKeyword(st, page.toString()))) {
                        kick("Blocked. Every woman is your sister.");
                        return;
                    }
                }
            }

            if (st.bool("blk_sites", true) && browsers().contains(pkg)) {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root == null) return;
                StringBuilder url = new StringBuilder();
                StringBuilder all = new StringBuilder();
                scan(root, url, all, 0);
                if (url.length() > 0 && DiscBlock.matches(this, st, url.toString().split("\n")[0], url + " " + all)) {
                    kick("Adult site blocked. Every woman is your sister.");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean isSystemUi(String pkg) {
        return pkg.equals("com.android.systemui") || pkg.contains("inputmethod") || pkg.contains("keyboard");
    }

    /** Collects text typed in input boxes, and (for browsers) all visible page text. */
    private void collect(AccessibilityNodeInfo n, StringBuilder fields, StringBuilder page, int depth, boolean pageToo) {
        if (n == null || depth > 30 || page.length() > 20000) return;
        CharSequence t = n.getText();
        if (t != null && t.length() > 0 && t.length() < 500) {
            if (n.isEditable()) fields.append(t).append(' ');
            else if (pageToo) page.append(t).append(' ');
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c != null) {
                collect(c, fields, page, depth + 1, pageToo);
                c.recycle();
            }
        }
    }

    private void scan(AccessibilityNodeInfo n, StringBuilder url, StringBuilder all, int depth) {
        if (n == null || depth > 25 || all.length() > 4000) return;
        CharSequence id = n.getViewIdResourceName();
        CharSequence t = n.getText();
        boolean edit = "android.widget.EditText".contentEquals(n.getClassName() == null ? "" : n.getClassName());
        if (t != null && t.length() > 0 && t.length() < 300) {
            boolean bar = id != null && (id.toString().contains("url") || id.toString().contains("location_bar"));
            if (bar || edit) {
                url.append(t).append('\n');
                all.append(t).append(' ');
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c != null) {
                scan(c, url, all, depth + 1);
                c.recycle();
            }
        }
    }

    private void kick(String msg) {
        lastAction = System.currentTimeMillis();
        st.setLng("blk_total", st.lng("blk_total", 0) + 1);
        performGlobalAction(GLOBAL_ACTION_HOME);
        try {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onInterrupt() {
    }
}
