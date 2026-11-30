package com.netspeed.xposed;

import android.content.Context;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** What the distraction blocker blocks, when, and the root hosts file that blocks adult sites everywhere. */
final class DiscBlock {
    private DiscBlock() {
    }

    static final String LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/alternates/porn-only/hosts";
    static final String SHORT_PLEDGE = "Every woman is my sister. I choose my goals over my urges.";
    static final String LIST2_URL = "https://raw.githubusercontent.com/blocklistproject/Lists/master/porn.txt";
    static final int MAX_HOSTS_LINES = 150000;
    static final int MAX_STORED = 200000;

    static final String[] KEYWORDS = {"porn", "xvideos", "xnxx", "xhamster", "redtube", "youporn", "hentai", "brazzers",
            "chaturbate", "stripchat", "nsfw", "camgirl", "xxx", "chudai", "bhabhi", "desisex", "indiansex", "sexvideo",
            "sexstor", "blowjob", "nudes"};
    static final String[] BASE = {"pornhub.com", "xvideos.com", "xnxx.com", "xhamster.com", "redtube.com", "youporn.com",
            "spankbang.com", "eporner.com", "chaturbate.com", "stripchat.com", "onlyfans.com", "hentaihaven.xxx"};

    private static Set<String> cache;
    private static String cacheKey = "";

    // ------------------------------------------------------------ settings

    static boolean on(DiscStore st) {
        return st.bool("blk_on", false);
    }

    static Set<String> apps(DiscStore st) {
        Set<String> s = new HashSet<>();
        JSONArray a = st.arr("blk_apps");
        for (int i = 0; i < a.length(); i++) s.add(a.optString(i));
        return s;
    }

    static void saveApps(DiscStore st, Set<String> s) {
        st.putArr("blk_apps", new JSONArray(s));
    }

    static int fromMin(DiscStore st) {
        return (int) st.lng("blk_from", 22 * 60 + 30);
    }

    static int toMin(DiscStore st) {
        return (int) st.lng("blk_to", 6 * 60);
    }

    static boolean nightNow(DiscStore st) {
        Calendar c = Calendar.getInstance();
        int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        int f = fromMin(st), t = toMin(st);
        return f <= t ? (m >= f && m < t) : (m >= f || m < t);
    }

    /** Chosen apps are blocked at night and, if set, while a focus block runs. */
    static boolean appsBlockedNow(DiscStore st) {
        return nightNow(st) || DiscWake.blockWindow(st)
                || (st.bool("blk_focus", true) && st.focusEnd() > System.currentTimeMillis());
    }

    static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
    }

    // ------------------------------------------------------------ matching

    static Set<String> customKeywords(DiscStore st) {
        Set<String> s = new HashSet<>();
        for (String l : st.str("blk_custom", "").split("\n")) {
            String t = l.trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty() && t.indexOf('.') < 0) s.add(t);
        }
        return s;
    }

    static synchronized Set<String> domains(Context c, DiscStore st) {
        File f = new File(c.getFilesDir(), "blocklist.txt");
        String custom = st.str("blk_custom", "");
        String key = f.lastModified() + ":" + f.length() + ":" + custom.hashCode();
        if (cache != null && key.equals(cacheKey)) return cache;
        Set<String> s = new java.util.LinkedHashSet<>(Arrays.asList(BASE));
        if (f.exists()) {
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String l;
                while ((l = r.readLine()) != null) {
                    l = l.trim().toLowerCase(Locale.ROOT);
                    if (!l.isEmpty()) s.add(l);
                }
            } catch (Exception ignored) {
            }
        }
        for (String l : custom.split("\n")) {
            String t = host(l);
            if (t.indexOf('.') > 0) s.add(t);
        }
        cache = s;
        cacheKey = key;
        return s;
    }

    static String host(String t) {
        String s = t == null ? "" : t.trim().toLowerCase(Locale.ROOT);
        int i = s.indexOf("://");
        if (i >= 0) s = s.substring(i + 3);
        int e = s.length();
        for (int k = 0; k < s.length(); k++) {
            char ch = s.charAt(k);
            if (ch == '/' || ch == '?' || ch == '#' || ch == ':' || ch == ' ') {
                e = k;
                break;
            }
        }
        s = s.substring(0, e);
        if (s.startsWith("www.")) s = s.substring(4);
        return s;
    }

    static boolean hasKeyword(DiscStore st, String text) {
        String low = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (low.isEmpty()) return false;
        for (String k : KEYWORDS) if (low.contains(k)) return true;
        for (String k : customKeywords(st)) if (low.contains(k)) return true;
        return false;
    }

    /** urlText is the address bar; allText is the address bar plus any text typed on the page. */
    static boolean matches(Context c, DiscStore st, String urlText, String allText) {
        String low = allText == null ? "" : allText.toLowerCase(Locale.ROOT);
        for (String k : KEYWORDS) if (low.contains(k)) return true;
        for (String k : customKeywords(st)) if (low.contains(k)) return true;
        String h = host(urlText);
        if (h.indexOf('.') <= 0) return false;
        Set<String> d = domains(c, st);
        while (h.indexOf('.') > 0) {
            if (d.contains(h)) return true;
            h = h.substring(h.indexOf('.') + 1);
        }
        return false;
    }

    // ------------------------------------------------------------ blocklist file and root hosts

    private static boolean broadEnough(String d) {
        String[] p = d.split("\\.");
        if (p.length <= 2) return true;
        return p.length == 3 && p[2].length() == 2
                && (p[1].equals("co") || p[1].equals("com") || p[1].equals("org") || p[1].equals("net")
                || p[1].equals("in") || p[1].equals("ac") || p[1].equals("or"));
    }

    private static int readList(String url, boolean onlyBroad, java.util.LinkedHashSet<String> out) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(90000);
        if (con.getResponseCode() != 200) throw new Exception("GitHub answered " + con.getResponseCode());
        int n = 0;
        try (InputStream in = con.getInputStream();
             BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) {
                l = l.trim();
                if (l.isEmpty() || l.startsWith("#")) continue;
                String[] p = l.split("\\s+");
                if (p.length < 2) continue;
                if (!(p[0].equals("0.0.0.0") || p[0].equals("127.0.0.1"))) continue;
                String d = p[1].toLowerCase(Locale.ROOT);
                if (d.indexOf('.') <= 0 || d.equals("localhost") || d.equals("0.0.0.0")) continue;
                if (onlyBroad && !broadEnough(d)) continue;
                if (out.size() >= MAX_STORED) break;
                if (out.add(d)) n++;
            }
        }
        return n;
    }

    /** Downloads two adult-site lists (the second one thinned to main domains) and saves the names. Returns how many. */
    static int download(Context c) throws Exception {
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>();
        readList(LIST_URL, false, all);
        try {
            readList(LIST2_URL, true, all);
        } catch (Exception ignored) {
        }
        if (all.size() < 100) throw new Exception("The list looked empty");
        File tmp = new File(c.getFilesDir(), "blocklist.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            for (String d : all) out.write((d + "\n").getBytes(StandardCharsets.UTF_8));
        }
        File dst = new File(c.getFilesDir(), "blocklist.txt");
        dst.delete();
        if (!tmp.renameTo(dst)) throw new Exception("Couldn't save the list");
        return all.size();
    }

    private static String sh(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String l;
                while ((l = r.readLine()) != null) sb.append(l).append('\n');
            }
            p.waitFor();
            return sb.toString();
        } catch (Throwable t) {
            return "ERR " + t.getMessage();
        }
    }

    /** Builds a hosts file from the list and mounts it over /system/etc/hosts with root. Returns the number of lines, or -1. */
    /** Builds a hosts file and bind-mounts it over /system/etc/hosts in init, zygote and system_server namespaces. Returns lines, or -1. */
    static int applyRoot(Context c, DiscStore st) {
        try {
            Set<String> d = domains(c, st);
            java.util.LinkedHashSet<String> order = new java.util.LinkedHashSet<>(Arrays.asList(BASE));
            for (String l : st.str("blk_custom", "").split("\n")) {
                String t = host(l);
                if (t.indexOf('.') > 0) order.add(t);
            }
            order.addAll(d);
            File f = new File(c.getFilesDir(), "hosts.txt");
            int n = 0;
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write("# Field Atlas blocklist\n127.0.0.1 localhost\n::1 localhost\n".getBytes(StandardCharsets.UTF_8));
                for (String x : order) {
                    if (n >= MAX_HOSTS_LINES) break;
                    out.write(("0.0.0.0 " + x + "\n").getBytes(StandardCharsets.UTF_8));
                    n++;
                    if (n < 2000 && !x.startsWith("www.")) {
                        out.write(("0.0.0.0 www." + x + "\n").getBytes(StandardCharsets.UTF_8));
                        n++;
                    }
                }
            }
            String src = f.getAbsolutePath();
            String cmd = "cp " + src + " /data/adb/disc_hosts && chmod 644 /data/adb/disc_hosts"
                    + " && chcon u:object_r:system_file:s0 /data/adb/disc_hosts;"
                    + " for p in 1 $(pidof zygote zygote64 system_server); do"
                    + " nsenter -t $p -m -- sh -c 'while umount /system/etc/hosts 2>/dev/null; do :; done;"
                    + " mount -o bind /data/adb/disc_hosts /system/etc/hosts' 2>/dev/null; done;"
                    + " grep -q 'Field Atlas blocklist' /system/etc/hosts && echo FA_OK";
            String out = sh(cmd);
            return out.contains("FA_OK") ? n : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    static void removeRoot() {
        sh("for p in 1 $(pidof zygote zygote64 system_server); do"
                + " nsenter -t $p -m -- sh -c 'while umount /system/etc/hosts 2>/dev/null; do :; done' 2>/dev/null; done;"
                + " while umount /system/etc/hosts 2>/dev/null; do :; done; rm -f /data/adb/disc_hosts");
    }
}
