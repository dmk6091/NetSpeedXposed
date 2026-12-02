package com.netspeed.xposed;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Extra sky data for the 360 view: constellation lines, all seven planets (with phase and distance), the four
 * Galilean moons of Jupiter, Saturn's ring tilt, and rise / set / highest times for any body. Low-precision
 * formulas (Standish elements, Meeus chapter 44); good to a fraction of a degree, far finer than a screen pixel.
 */
final class PanoSky {
    private PanoSky() {}

    static final String[] PL = {"Venus", "Mars", "Jupiter", "Saturn", "Mercury", "Uranus", "Neptune"};
    static final int[] PCOL = {0xFFFFFBEA, 0xFFFF9C6A, 0xFFFFF0D0, 0xFFF4E3B0, 0xFFDCCDBE, 0xFF96E6E6, 0xFF8CB4FF};
    static final float[] PMAG = {-4.2f, 0.8f, -2.3f, 0.8f, 0.0f, 5.7f, 7.8f};
    static final float[] PRAD = {8f, 5f, 8.5f, 6.5f, 3.8f, 3f, 2.8f};
    static final String[] MOONS = {"Io", "Europa", "Ganymede", "Callisto"};

    private static final double[][] EL2 = {
            {0.38709843, 0.20563661, 7.00559432, 252.25166724, 77.45771895, 48.33961819,
                    0.00000000, 0.00002123, -0.00590158, 149472.67486623, 0.15940013, -0.12214182},
            {19.18916464, 0.04725744, 0.77263783, 313.23810451, 170.95427630, 74.01692503,
                    -0.00196176, -0.00004397, -0.00242939, 428.48202785, 0.40805281, 0.04240589},
            {30.06992276, 0.00859048, 1.77004347, -55.12002969, 44.96476227, 131.78422574,
                    0.00026291, 0.00005105, 0.00035372, 218.45945325, -0.32241464, -0.00508664},
    };

    // ------------------------------------------------------------------ planets

    /** {ra deg, dec deg, lit fraction, distance from Earth AU, ecliptic longitude deg, ecliptic latitude deg}. */
    static double[] geo(int i, long ms) {
        double t = (Astro.jd(ms) - 2451545.0) / 36525.0;
        double[] k = i < 4 ? SkyObjects.EL[i] : EL2[i - 4];
        double[] p = SkyObjects.helio(k, t), e = SkyObjects.helio(SkyObjects.EARTH, t);
        double x = p[0] - e[0], y = p[1] - e[1], z = p[2] - e[2];
        double rg = Math.sqrt(x * x + y * y + z * z), rp = Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
        double cosi = (p[0] * x + p[1] * y + p[2] * z) / (rp * rg);
        double eps = Math.toRadians(23.43928);
        double ye = y * Math.cos(eps) - z * Math.sin(eps), ze = y * Math.sin(eps) + z * Math.cos(eps);
        double ra = Math.toDegrees(Math.atan2(ye, x));
        double lam = Math.toDegrees(Math.atan2(y, x));
        return new double[]{ra < 0 ? ra + 360 : ra, Math.toDegrees(Math.atan2(ze, Math.hypot(x, ye))), (1 + cosi) / 2, rg,
                lam < 0 ? lam + 360 : lam, Math.toDegrees(Math.asin(z / rg))};
    }

    /** How open Saturn's rings are, 0 (edge-on) .. 1, from the ring pole direction. */
    static double ringOpen(long ms) {
        double[] g = geo(3, ms);
        double i = Math.toRadians(28.06), om = Math.toRadians(169.51), lam = Math.toRadians(g[4]), be = Math.toRadians(g[5]);
        return Math.abs(-Math.sin(i) * Math.cos(be) * Math.sin(lam - om) - Math.cos(i) * Math.sin(be));
    }

    /** Ecliptic (lon, lat degrees) to {ra, dec} degrees. */
    static double[] eclToEq(double lam, double bet) {
        double eps = Math.toRadians(23.43928), l = Math.toRadians(lam), b = Math.toRadians(bet);
        double ra = Math.toDegrees(Math.atan2(Math.sin(l) * Math.cos(eps) - Math.tan(b) * Math.sin(eps), Math.cos(l)));
        double dec = Math.toDegrees(Math.asin(Math.sin(b) * Math.cos(eps) + Math.cos(b) * Math.sin(eps) * Math.sin(l)));
        return new double[]{ra < 0 ? ra + 360 : ra, dec};
    }

    /** Galilean moons: {X, Y} in Jupiter radii, X positive towards the west (Meeus ch. 44, low accuracy). */
    static double[][] jup(long ms) {
        double d = Astro.jd(ms) - 2451545.0;
        double V = 172.74 + 0.00111588 * d, M = 357.529 + 0.9856003 * d;
        double N = 20.020 + 0.0830853 * d + 0.329 * sn(V), J = 66.115 + 0.9025179 * d - 0.329 * sn(V);
        double A = 1.915 * sn(M) + 0.020 * sn(2 * M), B = 5.555 * sn(N) + 0.168 * sn(2 * N);
        double K = J + A - B;
        double R = 1.00014 - 0.01671 * cs(M) - 0.00014 * cs(2 * M), r = 5.20872 - 0.25208 * cs(N) - 0.00611 * cs(2 * N);
        double D = Math.sqrt(r * r + R * R - 2 * r * R * cs(K));
        double psi = Math.toDegrees(Math.asin(Math.max(-1, Math.min(1, R / D * sn(K)))));
        double lam = 34.35 + 0.083091 * d + 0.329 * sn(V) + B;
        double DS = 3.12 * sn(lam + 42.8);
        double DE = DS - 2.22 * sn(psi) * cs(lam + 22) - 1.30 * (r - D) / D * sn(lam - 100.5);
        double dd = d - D / 173.0;
        double u1 = 163.8069 + 203.4058646 * dd + psi - B, u2 = 358.4140 + 101.2916335 * dd + psi - B;
        double u3 = 5.7176 + 50.2345180 * dd + psi - B, u4 = 224.8092 + 21.4879800 * dd + psi - B;
        double G = 331.18 + 50.310482 * dd, H = 87.45 + 21.569231 * dd;
        u1 += 0.472 * sn(2 * (u1 - u2)); u2 += 1.073 * sn(2 * (u2 - u3)); u3 += 0.174 * sn(G); u4 += 0.845 * sn(H);
        double r1 = 5.9057 - 0.0244 * cs(2 * (u1 - u2)), r2 = 9.3966 - 0.0882 * cs(2 * (u2 - u3));
        double r3 = 14.9883 - 0.0216 * cs(G), r4 = 26.3627 - 0.1939 * cs(H);
        double[] us = {u1, u2, u3, u4}, rs = {r1, r2, r3, r4};
        double[][] o = new double[4][2];
        for (int i = 0; i < 4; i++) { o[i][0] = rs[i] * sn(us[i]); o[i][1] = -rs[i] * cs(us[i]) * sn(DE); }
        return o;
    }

    private static double sn(double d) { return Math.sin(Math.toRadians(d)); }
    private static double cs(double d) { return Math.cos(Math.toRadians(d)); }

    // ------------------------------------------------------------------ constellations

    static final class Con {
        String name;
        int[][] seg;
        int[] stars;
    }

    static final List<Con> CONS = new ArrayList<>();

    private static int starIdx(String n) {
        for (int i = 0; i < SkyObjects.STARS.length; i++) if (n.equals(SkyObjects.STARS[i][0])) return i;
        return -1;
    }

    private static void add(String name, String... segs) {
        Con c = new Con();
        c.name = name;
        List<int[]> l = new ArrayList<>();
        List<Integer> st = new ArrayList<>();
        for (String s : segs) {
            String[] ab = s.split("-");
            int a = starIdx(ab[0]), b = starIdx(ab[1]);
            if (a < 0 || b < 0) continue;
            l.add(new int[]{a, b});
            if (!st.contains(a)) st.add(a);
            if (!st.contains(b)) st.add(b);
        }
        if (l.isEmpty()) return;
        c.seg = l.toArray(new int[0][]);
        c.stars = new int[st.size()];
        for (int i = 0; i < c.stars.length; i++) c.stars[i] = st.get(i);
        CONS.add(c);
    }

    static {
        add("Orion", "Betelgeuse-Bellatrix", "Betelgeuse-Alnitak", "Bellatrix-Mintaka", "Alnitak-Alnilam", "Alnilam-Mintaka", "Alnitak-Saiph", "Mintaka-Rigel");
        add("Scorpius", "Dschubba-Antares", "Antares-Sargas", "Sargas-Shaula");
        add("Big Dipper", "Dubhe-Merak", "Merak-Phecda", "Phecda-Alioth", "Alioth-Mizar", "Mizar-Alkaid");
        add("Cassiopeia", "Caph-Schedar", "Schedar-Navi");
        add("Summer Triangle", "Vega-Deneb", "Deneb-Altair", "Altair-Vega");
        add("Cygnus", "Deneb-Sadr");
        add("Leo", "Regulus-Algieba", "Algieba-Denebola", "Regulus-Denebola");
        add("Gemini", "Castor-Pollux", "Pollux-Alhena");
        add("Canis Major", "Mirzam-Sirius", "Sirius-Wezen", "Wezen-Adhara", "Sirius-Adhara");
        add("Taurus", "Aldebaran-Elnath");
        add("Pegasus", "Alpheratz-Scheat", "Scheat-Markab", "Enif-Markab", "Alpheratz-Mirach", "Mirach-Almach");
        add("Southern Cross", "Acrux-Gacrux");
    }

    // ------------------------------------------------------------------ position of any body

    /** {alt, az} of "Sun", "Moon", "P0".."P6" or "S<index>". */
    static double[] aa(String key, long ms, double lat, double lon) {
        if (key.equals("Sun")) { Astro.Pos s = Astro.sun(ms, lat, lon); return new double[]{s.alt, s.az}; }
        if (key.equals("Moon")) { Astro.Moon m = Astro.moon(ms, lat, lon); return new double[]{m.alt, m.az}; }
        double lst = SkyObjects.lst(ms, lon);
        if (key.charAt(0) == 'P') {
            double[] g = geo(Integer.parseInt(key.substring(1)), ms);
            return SkyObjects.altAz(g[0], g[1], lst, lat);
        }
        Object[] st = SkyObjects.STARS[Integer.parseInt(key.substring(1))];
        return SkyObjects.altAz((Double) st[1] * 15.0, (Double) st[2], lst, lat);
    }

    static String name(String key) {
        if (key.equals("Sun") || key.equals("Moon")) return key;
        if (key.charAt(0) == 'P') return PL[Integer.parseInt(key.substring(1))];
        return (String) SkyObjects.STARS[Integer.parseInt(key.substring(1))][0];
    }

    // ------------------------------------------------------------------ rise / set

    private static final HashMap<String, double[]> CACHE = new HashMap<>();

    /** {nextRiseMs, riseAz, nextSetMs, setAz, highestAlt, highestMs}; -1 where there is none within about 26 hours. */
    static synchronized double[] events(String key, long ms, double lat, double lon) {
        String ck = key + "|" + (ms / 60000L) + "|" + Math.round(lat * 10);
        double[] c = CACHE.get(ck);
        if (c != null) return c;
        if (CACHE.size() > 300) CACHE.clear();
        double th = key.equals("Sun") ? -0.83 : 0.0;
        double[] r = {-1, 0, -1, 0, -90, -1};
        double[] prev = aa(key, ms, lat, lon);
        long step = 10 * 60000L, tp = ms;
        for (int i = 1; i <= 156; i++) {
            long t = ms + i * step;
            double[] cur = aa(key, t, lat, lon);
            if (cur[0] > r[4] && t - ms <= 24 * 3600000L) { r[4] = cur[0]; r[5] = t; }
            if (r[0] < 0 && prev[0] - th < 0 && cur[0] - th >= 0) {
                double f = (th - prev[0]) / (cur[0] - prev[0]);
                r[0] = tp + f * step; r[1] = cur[1];
            }
            if (r[2] < 0 && prev[0] - th >= 0 && cur[0] - th < 0) {
                double f = (prev[0] - th) / (prev[0] - cur[0]);
                r[2] = tp + f * step; r[3] = cur[1];
            }
            prev = cur; tp = t;
        }
        CACHE.put(ck, r);
        return r;
    }

    static String hm(long t, long now) {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm", Locale.US);
        String s = f.format(new java.util.Date(t));
        SimpleDateFormat d = new SimpleDateFormat("yyyyMMdd", Locale.US);
        if (!d.format(new java.util.Date(t)).equals(d.format(new java.util.Date(now)))) s += " (next day)";
        return s;
    }

    static String dir(double az) { return Math.round(az) + "° " + PanoDraw.compass(az); }

    /** Lines for the info card of a tapped body: {title, what, now, times}. */
    static String[] info(String key, long ms, double lat, double lon) {
        double[] a = aa(key, ms, lat, lon), ev = events(key, ms, lat, lon);
        String title = name(key), what;
        Locale L = Locale.US;
        if (key.charAt(0) == 'P') {
            int i = Integer.parseInt(key.substring(1));
            double[] g = geo(i, ms);
            what = String.format(L, "planet · brightness %.1f · %.2f AU from Earth", (double) PMAG[i], g[3]);
            if (i == 0 || i == 4) what += String.format(L, " · %d%% lit", Math.round(g[2] * 100));
        } else {
            Object[] st = SkyObjects.STARS[Integer.parseInt(key.substring(1))];
            what = String.format(L, "star · brightness %.1f", (Double) st[3]);
        }
        String now = a[0] >= 0 ? String.format(L, "Up now · %.0f° high · %s", a[0], dir(a[1])) : String.format(L, "Below the horizon · %.0f° under it · %s", -a[0], dir(a[1]));
        StringBuilder t = new StringBuilder();
        if (a[0] >= 0) {
            if (ev[2] > 0) t.append("sets ").append(hm((long) ev[2], ms)).append(" at ").append(dir(ev[3]));
        } else if (ev[0] > 0) t.append("rises ").append(hm((long) ev[0], ms)).append(" at ").append(dir(ev[1]));
        if (ev[5] > 0) t.append(t.length() > 0 ? " · " : "").append(String.format(L, "highest %.0f° at %s", ev[4], hm((long) ev[5], ms)));
        if (t.length() == 0) t.append(a[0] >= 0 ? "stays up all day" : "does not rise today");
        return new String[]{title, what, now, t.toString()};
    }
}
