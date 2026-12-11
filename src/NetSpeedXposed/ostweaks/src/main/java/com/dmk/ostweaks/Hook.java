package com.dmk.ostweaks;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;

import java.util.HashMap;
import java.util.Map;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * VoNR / VoLTE icons instead of "HD".
 *
 * OplusStatusBarSignalPolicy.updateVo5GIcon picks the icon set for HD voice: the VoNR/VoLTE set
 * (stat_signal_vonr..., e.g. "VoNR 1 / VoLTE 2") when CustomizeFeatureOption.sIsSupportShowVoNR is set
 * for either SIM, otherwise the HD set. That flag comes from the per-carrier app feature
 * "com.android.systemui.show_vonr", which is off for Jio / Vi. It is forced on for both SIM slots.
 */
public class Hook implements IXposedHookLoadPackage {
    static final String TAG = "OSTweaks: ";
    static final String CFO = "com.oplusos.systemui.common.feature.CustomizeFeatureOption";

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        if (Cfg.loadedPkg == null && lp.packageName != null && lp.packageName.equals(lp.processName)) Cfg.loadedPkg = lp.packageName;
        try { DockSuggest.handle(lp); } catch (Throwable t) { XposedBridge.log(TAG + "suggest: " + t); }
        try { DockCount.handle(lp); } catch (Throwable t) { XposedBridge.log(TAG + "dock: " + t); }
        try { KeyboardGap.handle(lp); } catch (Throwable t) { XposedBridge.log(TAG + "kbgap: " + t); }
        try { ImmersiveNav.handleLoadPackage(lp); } catch (Throwable t) { XposedBridge.log(TAG + "immersive: " + t); }
        // system_server: volume steps (AudioService)
        if ("android".equals(lp.packageName) && "android".equals(lp.processName)) {
            try { VolumeSteps.installSystem(lp.classLoader); } catch (Throwable t) { XposedBridge.log(TAG + "volume steps: " + t); }
            return;
        }
        // ColorOS 17 runs the SIM page in its own process, com.android.phone:simInfo
        if ("com.android.phone".equals(lp.packageName) && lp.processName != null && lp.processName.startsWith("com.android.phone")) {
            if (Cfg.on("ostweaks_phone")) vo5gSwitch(lp.classLoader);
            return;
        }
        if ("com.android.settings".equals(lp.packageName) && "com.android.settings".equals(lp.processName)) {
            if (Cfg.on("ostweaks_settings")) settings(lp.classLoader);
            extraFeatures(lp.classLoader);
            // compact window mode (Settings' own layout for small / floating windows), on request
            if (Cfg.on("ostweaks_compact")) featuresOn(lp.classLoader, "Settings compact window", "oplus.software.windowmode.compact");
            // edge mistouch prevention slider (Accessibility & care > Haptic optimizations); System UI applies it
            if (Cfg.on("ostweaks_edge")) featuresOn(lp.classLoader, "Edge mistouch", "oplus.software.tp.edge_mistouch_prevention");
            try { VolumeSteps.installSettings(lp.classLoader); } catch (Throwable t) { XposedBridge.log(TAG + "volume steps: " + t); }
            try { HdrRatioRow.install(lp.classLoader); } catch (Throwable t) { XposedBridge.log(TAG + "HDR/SDR ratio: " + t); }
            try { FeatureProbe.install(lp.classLoader, "settings"); } catch (Throwable t) { XposedBridge.log(TAG + "probe: " + t); }
            return;
        }
        if (("com.oplus.battery".equals(lp.packageName) || "com.oplus.notificationmanager".equals(lp.packageName))
                && lp.processName != null && lp.processName.startsWith(lp.packageName)) {
            try { FeatureProbe.install(lp.classLoader, lp.packageName); } catch (Throwable t) { XposedBridge.log(TAG + "probe: " + t); }
            return;
        }
        if ("com.oplus.eyeprotect".equals(lp.packageName)) {
            // Eye Care: visual comfort switch. (eyeprotect_ai_support is left off: on the OnePlus page
            // layout Eye Care then looks up the realme-only AI switch and crashes.)
            if (Cfg.on("ostweaks_eyecare"))
                featuresOn(lp.classLoader, "Eye Care", "oplus.software.display.visual_comfort_support");
            return;
        }
        if (!"com.android.systemui".equals(lp.packageName)) return;
        if (lp.processName != null && !"com.android.systemui".equals(lp.processName)) return;
        Class<?> cfo = XposedHelpers.findClassIfExists(CFO, lp.classLoader);
        if (cfo == null) { XposedBridge.log(TAG + "not an OxygenOS / ColorOS System UI"); return; }
        if (Cfg.on("ostweaks_vonr")) {
        int n = XposedBridge.hookAllMethods(cfo, "loadAppFeatureForSlotId", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) { forceVoNr(cfo); }
        }).size();
        forceVoNr(cfo);
        XposedBridge.log(TAG + "VoNR/VoLTE icons on (" + n + " hook)");
        // 0 = OxygenOS text icons (VoNR / VoLTE / Vo WiFi), 1 = ColorOS HD+ / HD
        voStyle = Cfg.num("ostweaks_vostyle", 0);
        stockVolteIcons();
        letterVowifi(lp.classLoader, voStyle == 0);
        XposedBridge.log(TAG + "VoLTE/VoNR icon style " + (voStyle == 0 ? "OxygenOS" : "ColorOS HD"));
        voNrWhenOnNr(lp.classLoader);
        volteNotBlocked();
        voLteTextIcons(lp.classLoader);
        }
        if (Cfg.on("ostweaks_slider")) SliderPercent.install(lp.classLoader);
        operatorNameSystemUi(cfo);
        if (Cfg.on("ostweaks_2g3g")) NetTypeIcons.install(lp.classLoader);
        if (Cfg.on("ostweaks_sbauto")) SbAutoTint.install(lp.classLoader);
        StatusBarPadding.install(lp.classLoader);
        if (Cfg.on("ostweaks_edge")) EdgeMistouch.install();
        if (Cfg.on("ostweaks_pwrmenu")) PowerMenuReboot.install(lp.classLoader);
    }

    /**
     * Carrier name in the status bar. System UI only honours the Settings switch
     * (Secure carrier_info_settings_show: SIM slot, or -1 = off) when the carrier
     * feature CustomizeFeatureOption.sIsShowOperatorName is on.
     */
    static void opName(Class<?> cfo) {
        try { XposedHelpers.findField(cfo, "sIsShowOperatorName").setBoolean(null, true); }
        catch (Throwable t) { XposedBridge.log(TAG + "operator name flag: " + t); }
    }

    static void operatorNameSystemUi(final Class<?> cfo) {
        try {
            opName(cfo);
            int n = XposedBridge.hookAllMethods(cfo, "loadAppFeature", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    opName(cfo);
                }
            }).size();
            XposedBridge.log(TAG + "carrier name in status bar allowed (" + n + ")");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "operator name: " + t);
        }
    }

    /**
     * System UI shows the VoNR icon only if, besides IMS being registered over NR (registerTech 3),
     * its own "VoNR switch on" and "network type is NR" readings are true. On this port one of those
     * readings stays false even while Jio calls really run over NR. When IMS is registered over NR with
     * voice, both readings are passed as true: the icon then follows the real registration.
     * OplusMobileIconInteractorImpl.access$createImsModel(impl, phoneId, capability, isVoNrEnabled,
     * simState, isNrNetwork, z3, continuation)
     */
    static boolean loggedVoNr;

    static void voNrWhenOnNr(ClassLoader cl) {
        Class<?> c = XposedHelpers.findClassIfExists(
                "com.oplus.systemui.statusbar.pipeline.mobile.domain.interactor.OplusMobileIconInteractorImpl", cl);
        if (c == null) { XposedBridge.log(TAG + "no OplusMobileIconInteractorImpl"); return; }
        int n = XposedBridge.hookAllMethods(c, "access$createImsModel", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (p.args.length < 7 || !(p.args[3] instanceof Boolean) || !(p.args[5] instanceof Boolean)) return;
                try {
                    Object cap = p.args[2];
                    int tech = (Integer) XposedHelpers.callMethod(cap, "getRegisterTech");
                    boolean reg = (Boolean) XposedHelpers.callMethod(cap, "getImsRegistered");
                    boolean voice = (Boolean) XposedHelpers.callMethod(cap, "getVoiceCapable");
                    if (tech != 3 || !reg || !voice) return;
                    if (!loggedVoNr) {
                        loggedVoNr = true;
                        XposedBridge.log(TAG + "slot " + p.args[1] + " IMS on NR: VoNR switch read " + p.args[3]
                                + ", NR network read " + p.args[5] + " -> both set true");
                    }
                    p.args[3] = true;
                    p.args[5] = true;
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "vonr: " + t);
                }
            }
        }).size();
        XposedBridge.log(TAG + "VoNR detection hook (" + n + ")");
        // ColorOS CN only builds the VoNR state in the export region. While the IMS model is
        // built, FeatureOption.isExpRegion() answers true, so VoNR shows like on OxygenOS.
        Class<?> fo = XposedHelpers.findClassIfExists("com.oplusos.systemui.common.feature.FeatureOption", cl);
        if (fo == null) return;
        try {
            boolean exp = (Boolean) fo.getDeclaredMethod("isExpRegion").invoke(null);
            if (exp) return;   // OxygenOS: already export
        } catch (Throwable t) {
            XposedBridge.log(TAG + "isExpRegion: " + t);
        }
        XposedBridge.hookAllMethods(c, "access$createImsModel", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) { IN_IMS.set(IN_IMS.get() + 1); }
            @Override protected void afterHookedMethod(MethodHookParam p) { IN_IMS.set(IN_IMS.get() - 1); }
        });
        int k = XposedBridge.hookAllMethods(fo, "isExpRegion", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                if (IN_IMS.get() > 0) p.setResult(true);
            }
        }).size();
        XposedBridge.log(TAG + "VoNR on ColorOS CN: export IMS rules (" + k + ")");
    }

    static final ThreadLocal<Integer> IN_IMS = new ThreadLocal<Integer>() {
        @Override protected Integer initialValue() { return 0; }
    };

    /**
     * The ROM's locked overlay com.redmagic.sysui (RedMagicVoLTE_CN.apk) replaces System UI's
     * stat_signal_volte_exp* icons ("Vo / LTE" text) with Chinese-style "HD" ones. Those four icons are
     * served from this module instead: the stock Vo/LTE drawables copied from the ROM's own System UI.
     */
    static final String[][] ICONS = {
            {"stat_signal_volte_exp", "ost_volte_exp"},
            {"stat_signal_volte_exp_sim1", "ost_volte_exp_sim1"},
            {"stat_signal_volte_exp_sim2", "ost_volte_exp_sim2"},
            {"stat_signal_volte_exp_sim_both", "ost_volte_exp_sim_both"},
            // ColorOS CN: its own HD-style VoLTE / VoNR icons are swapped for the OxygenOS ones
            {"stat_signal_volte", "ost_volte_exp"},
            {"stat_signal_volte_sim1", "ost_volte_exp_sim1"},
            {"stat_signal_volte_sim2", "ost_volte_exp_sim2"},
            {"stat_signal_volte_sim_both", "ost_volte_exp_sim_both"},
            {"stat_signal_vonr", "ost_vonr"},
            {"stat_signal_vonr_sim1", "ost_vonr_sim1"},
            {"stat_signal_vonr_sim2", "ost_vonr_sim2"},
            {"stat_signal_vonr_both", "ost_vonr_both"},
            {"stat_signal_vonr1_volte2", "ost_vonr1_volte2"},
            {"stat_signal_volte1_vonr2", "ost_volte1_vonr2"},
            {"stat_signal_vo5g", "ost_vo5g"},
            {"stat_signal_vo5g_sim1", "ost_vo5g_sim1"},
            {"stat_signal_vo5g_sim2", "ost_vo5g_sim2"},
            {"stat_signal_vo5g_both", "ost_vo5g_both"},
            {"stat_signal_vo5g1_volte2", "ost_vo5g1_volte2"},
            {"stat_signal_volte1_vo5g2", "ost_volte1_vo5g2"},
    };
    /** ColorOS HD style: VoNR = HD+, VoLTE = HD (sys: = System UI's own HD+ drawables). */
    static final String[][] ICONS_HD = {
            {"stat_signal_volte_exp", "ost_hd"},
            {"stat_signal_volte_exp_sim1", "ost_hd_sim1"},
            {"stat_signal_volte_exp_sim2", "ost_hd_sim2"},
            {"stat_signal_volte_exp_sim_both", "ost_hd_both"},
            {"stat_signal_volte", "ost_hd"},
            {"stat_signal_volte_sim1", "ost_hd_sim1"},
            {"stat_signal_volte_sim2", "ost_hd_sim2"},
            {"stat_signal_volte_sim_both", "ost_hd_both"},
            {"stat_signal_vonr", "sys:stat_signal_hd_plus_newicon"},
            {"stat_signal_vonr_sim1", "sys:stat_signal_hd_plus_newicon_single_sim1"},
            {"stat_signal_vonr_sim2", "sys:stat_signal_hd_plus_newicon_single_sim2"},
            {"stat_signal_vonr_both", "sys:stat_signal_hd_plus_newicon_both"},
            {"stat_signal_vonr1_volte2", "sys:stat_signal_hd_plus_newicon_sim1"},
            {"stat_signal_volte1_vonr2", "sys:stat_signal_hd_plus_newicon_sim2"},
            {"stat_signal_vo5g", "sys:stat_signal_hd_plus_newicon"},
            {"stat_signal_vo5g_sim1", "sys:stat_signal_hd_plus_newicon_single_sim1"},
            {"stat_signal_vo5g_sim2", "sys:stat_signal_hd_plus_newicon_single_sim2"},
            {"stat_signal_vo5g_both", "sys:stat_signal_hd_plus_newicon_both"},
            {"stat_signal_vo5g1_volte2", "sys:stat_signal_hd_plus_newicon_sim1"},
            {"stat_signal_volte1_vo5g2", "sys:stat_signal_hd_plus_newicon_sim2"},
    };
    static int voStyle;
    static final Map<Integer, Integer> sysWanted = new HashMap<>();

    /** Wi-Fi calling: "Vo WiFi" text icons with the OxygenOS style, ColorOS handset icons with HD. */
    static void letterVowifi(ClassLoader cl, final boolean letter) {
        try {
            final Class<?> c = XposedHelpers.findClassIfExists("com.oplusos.systemui.common.feature.CustomizeFeatureOption", cl);
            if (c == null) return;
            final java.lang.reflect.Field f = c.getDeclaredField("sIsLetterVowifiIcon");
            f.setAccessible(true);
            f.setBoolean(null, letter);
            XposedBridge.hookAllMethods(c, "loadAppFeature", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try { f.setBoolean(null, letter); } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Vo WiFi icon style: " + t);
        }
    }

    static final Map<Integer, String> wanted = new HashMap<>();
    static Resources moduleRes;
    static boolean idsDone, logged;

    static void stockVolteIcons() {
        try {
            XposedBridge.hookAllMethods(Resources.class, "getDrawableForDensity", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length != 3 || !(p.args[0] instanceof Integer)) return;
                    Resources r = (Resources) p.thisObject;
                    if (!ids(r)) return;
                    Integer sys = sysWanted.get((Integer) p.args[0]);
                    if (sys != null) { p.args[0] = sys; return; }
                    String mine = wanted.get((Integer) p.args[0]);
                    if (mine == null) return;
                    try {
                        Resources m = module();
                        if (m == null) return;
                        int id = m.getIdentifier(mine, "drawable", "com.dmk.ostweaks");
                        if (id == 0) return;
                        Drawable d = m.getDrawable(id, null);
                        p.setResult(d);
                        if (!logged) { logged = true; XposedBridge.log(TAG + "stock Vo/LTE icon used for " + mine); }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "icon: " + t);
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "icon hook: " + t);
        }
    }

    static synchronized boolean ids(Resources r) {
        if (idsDone) return true;
        try {
            if (r.getIdentifier(ICONS[0][0], "drawable", "com.android.systemui") == 0) return false;
            for (String[] e : voStyle == 1 ? ICONS_HD : ICONS) {
                int id = r.getIdentifier(e[0], "drawable", "com.android.systemui");
                if (id == 0) continue;
                if (e[1].startsWith("sys:")) {
                    int to = r.getIdentifier(e[1].substring(4), "drawable", "com.android.systemui");
                    if (to != 0) sysWanted.put(id, to);
                } else wanted.put(id, e[1]);
            }
            idsDone = true;
        } catch (Throwable ignored) { }
        return idsDone;
    }

    static synchronized Resources module() {
        if (moduleRes != null) return moduleRes;
        try {
            Object at = Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
            if (!(at instanceof Context)) return null;
            moduleRes = ((Context) at).createPackageContext("com.dmk.ostweaks", Context.CONTEXT_IGNORE_SECURITY).getResources();
        } catch (Throwable t) {
            XposedBridge.log(TAG + "module resources: " + t);
        }
        return moduleRes;
    }

    /**
     * Settings: SIM status extras that OxygenOS hides behind app features
     * (com.android.settings.show_ims_registration_status / show_imsi / show_carrier_config_version).
     */
    static void settings(ClassLoader cl) {
        Class<?> c = XposedHelpers.findClassIfExists("com.oplus.settings.utils.CustomizeFeatureUtils", cl);
        if (c == null) { XposedBridge.log(TAG + "no CustomizeFeatureUtils in Settings"); return; }
        XC_MethodHook yes = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) { p.setResult(true); }
        };
        int n = 0;
        for (String m : new String[]{"isShowImsRegistrationStatus", "isSupportImsi", "isShowCarrierConfigVersion"}) {
            n += XposedBridge.hookAllMethods(c, m, yes).size();
        }
        XposedBridge.log(TAG + "Settings: IMS status / IMSI / carrier config version shown (" + n + ")");
        // Carrier name in status bar (Notifications & status bar), normally carrier-only
        int o = XposedBridge.hookAllMethods(c, "isOperatorSupport", yes).size();
        XposedBridge.log(TAG + "Settings: carrier name option shown (" + o + ")");
        voNrSwitch(cl);
        Class<?> sf = XposedHelpers.findClassIfExists("com.oplus.settings.utils.SysFeatureUtils", cl);
        if (sf != null) {
            // DC dimming switch (Display & brightness): writes Settings.Secure display_dc_settings_switch
            int d = XposedBridge.hookAllMethods(sf, "isSupportDCBacklight", yes).size();
            XposedBridge.log(TAG + "Settings: DC dimming switch shown (" + d + ")");
            // HDR video highlight mode (HDR brightness boost), Display & brightness
            int h = XposedBridge.hookAllMethods(sf, "isSupportHdrVideoHighLightMode", yes).size();
            XposedBridge.log(TAG + "Settings: HDR video highlight switch shown (" + h + ")");
        }
        // Keep Settings in step with Eye Care: visual comfort is switched off with auto-brightness.
        featuresOn(cl, "Settings", "oplus.software.display.visual_comfort_support");
    }

    /**
     * The VoNR switch on the SIM page (NrAdvancedCallingPreferenceController) is shown only when the
     * carrier profile has vonr_enabled_bool and vonr_setting_visibility_bool; Jio's profile hides it.
     * It is shown whenever the SIM can use 5G (the controller's own NR check still applies).
     */
    static void voNrSwitch(ClassLoader cl) {
        Class<?> c = XposedHelpers.findClassIfExists("com.android.settings.network.telephony.VoNrRepository", cl);
        if (c == null) { XposedBridge.log(TAG + "no VoNrRepository in Settings"); return; }
        int n = XposedBridge.hookAllMethods(c, "isVoNrAvailable", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.args.length != 1) return;
                Object nrOk = "?";
                try {
                    Object nr = XposedHelpers.getObjectField(p.thisObject, "nrRepository");
                    nrOk = XposedHelpers.callMethod(nr, "isNrAvailable", p.args[0]);
                } catch (Throwable t) {
                    nrOk = t.toString();
                }
                XposedBridge.log(TAG + "VoNR switch check sub " + p.args[0] + ": carrier says " + p.getResult()
                        + ", 5G available " + nrOk + " -> shown");
                p.setResult(true);
            }
        }).size();
        XposedBridge.log(TAG + "Settings: VoNR switch (" + n + ")");
    }

    /**
     * Phone app, SIM info page (com.android.simsettings): the "Vo5G calls" switch is shown only when
     * com.android.simsettings.utils.h.c(subId, context) is true, which needs the carrier config
     * vonr_enabled_bool. Jio's config in this port has it off, so the switch is hidden although Jio
     * uses VoNR. The check is answered true; the switch itself reads and sets the real VoNR state.
     */
    static void vo5gSwitch(ClassLoader cl) {
        Class<?> h = XposedHelpers.findClassIfExists("com.android.simsettings.utils.h", cl);
        if (h == null) { XposedBridge.log(TAG + "Phone: SIM settings helper not found"); return; }
        int n = XposedBridge.hookAllMethods(h, "c", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                java.lang.reflect.Method m = (java.lang.reflect.Method) p.method;
                Class<?>[] t = m.getParameterTypes();
                if (m.getReturnType() == boolean.class && t.length == 2 && t[0] == int.class
                        && android.content.Context.class.isAssignableFrom(t[1])) p.setResult(true);
            }
        }).size();
        XposedBridge.log(TAG + "Phone: Vo5G calls switch shown (" + n + ")");
        vonrSwitchProvider(cl);
    }

    /**
     * ColorOS 17: the SIM page asks VonrSwitchProvider (one per SIM) whether to show its VoNR switch
     * (call "getVisibilityAttr" -> com.oplus.settings.item_visible, 0 = shown). It is hidden unless
     * the modem reports VoNR as allowed for the SIM. The answer is made "shown"; the switch itself
     * still reads and sets the real VoNR state through ColorOS.
     */
    static void vonrSwitchProvider(ClassLoader cl) {
        Class<?> c = XposedHelpers.findClassIfExists("com.android.simsettings.demands.siminfo.vonr.VonrSwitchProvider", cl);
        if (c == null) { XposedBridge.log(TAG + "Phone: no VonrSwitchProvider"); return; }
        int n = XposedBridge.hookAllMethods(c, "call", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.args.length < 1 || !"getVisibilityAttr".equals(p.args[0])) return;
                Object r = p.getResult();
                if (r instanceof android.os.Bundle) ((android.os.Bundle) r).putInt("com.oplus.settings.item_visible", 0);
            }
        }).size();
        XposedBridge.log(TAG + "Phone: VoNR switch on the SIM page shown (" + n + ")");
        simPageVo5g(cl);
        try { NrModeRow.install(cl); } catch (Throwable t) { XposedBridge.log(TAG + "5G mode row: " + t); }
    }

    /**
     * ColorOS 17 SIM page (OplusSimInfoActivity$a): the "Vo5G calls" / VoNR switch preference is
     * removed when the page is built and only added back by z(1, true) when the modem reports VoNR as
     * allowed, which this port never does for Jio. After onResume (and whenever the VoLTE config
     * removes it again) the page is told z(1, true) to add it and z(3, state) for its real state.
     * Its change listener (already set by the page) switches VoNR through TelephonyManager.
     */
    static void simPageVo5g(ClassLoader cl) {
        final Class<?> a = XposedHelpers.findClassIfExists("com.android.simsettings.activity.OplusSimInfoActivity$a", cl);
        if (a == null) { XposedBridge.log(TAG + "Phone: no OplusSimInfoActivity$a"); return; }
        XC_MethodHook show = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if ("j".equals(p.method.getName()) && !(p.args.length == 3 && Integer.valueOf(1).equals(p.args[0]))) return;
                final Object frag = p.thisObject;
                try {
                    // Vo5G only on a SIM whose 5G switch is on (not on a 4G-only SIM like BSNL)
                    Object c5g = XposedHelpers.getObjectField(frag, "C");
                    boolean has5g = c5g != null && XposedHelpers.callMethod(c5g, "getParent") != null
                            && (Boolean) XposedHelpers.callMethod(c5g, "isChecked");
                    XposedHelpers.callMethod(frag, "z", 1, has5g);
                    Object ctl = XposedHelpers.getObjectField(frag, "A");
                    int slot = (Integer) XposedHelpers.callMethod(ctl, "r");
                    android.content.Context ctx = (android.content.Context) XposedHelpers.callMethod(frag, "getContext");
                    final android.telephony.SubscriptionManager sm = ctx.getSystemService(android.telephony.SubscriptionManager.class);
                    int[] ids = sm.getSubscriptionIds(slot);
                    if (ids == null || ids.length == 0) return;
                    final android.telephony.TelephonyManager tm = ctx.getSystemService(android.telephony.TelephonyManager.class)
                            .createForSubscriptionId(ids[0]);
                    final int sub = ids[0];
                    final android.content.Context fctx = ctx;
                    // Video calling (ViLTE) switch: B(1, true) adds it, B(3, state) its real state
                    XposedHelpers.callMethod(frag, "B", 1, true);
                    // Data roaming scope: national only (2) / domestic and international (1)
                    XposedHelpers.callMethod(frag, "G", 1, true);
                    XposedHelpers.callMethod(frag, "b", 1, true);
                    final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                    new Thread(() -> {
                        Boolean on = null, vt = null; int roam = -1;
                        try { on = (Boolean) XposedHelpers.callMethod(tm, "isVoNrEnabled"); } catch (Throwable ignored) { }
                        try {
                            Object mm = Class.forName("android.telephony.ims.ImsMmTelManager")
                                    .getMethod("createForSubscriptionId", int.class).invoke(null, sub);
                            vt = (Boolean) XposedHelpers.callMethod(mm, "isVtSettingEnabled");
                        } catch (Throwable ignored) { }
                        try {
                            java.lang.reflect.Method e = XposedHelpers.findClass("com.android.simsettings.utils.m", frag.getClass().getClassLoader())
                                    .getDeclaredMethod("e", int.class, android.content.Context.class);
                            e.setAccessible(true);
                            roam = (Integer) e.invoke(null, sub, fctx);
                        } catch (Throwable ignored) { }
                        final Boolean fOn = on, fVt = vt; final int fRoam = roam;
                        h.post(() -> {
                            try { if (fOn != null) XposedHelpers.callMethod(frag, "z", 3, (boolean) fOn); } catch (Throwable ignored) { }
                            try { if (fVt != null) XposedHelpers.callMethod(frag, "B", 3, (boolean) fVt); } catch (Throwable ignored) { }
                            try { if (fRoam >= 0) { XposedHelpers.callMethod(frag, "G", 3, fRoam == 2); XposedHelpers.callMethod(frag, "b", 3, fRoam == 1); } } catch (Throwable ignored) { }
                        });
                    }).start();
                } catch (Throwable t) {
                    XposedBridge.log(TAG + "Phone: SIM page VoNR: " + t);
                }
            }
        };
        int n = XposedBridge.hookAllMethods(a, "onResume", show).size();
        n += XposedBridge.hookAllMethods(a, "j", show).size();
        XposedBridge.log(TAG + "Phone: SIM page VoNR / video calling / roaming scope (" + n + ")");
        // 5G network mode (Automatic / NSA / NSA + SA) in Developer options: its visibility provider
        Class<?> nr = XposedHelpers.findClassIfExists("com.android.simsettings.demands.nrmode.NrModeProvider", cl);
        if (nr != null) {
            int k = XposedBridge.hookAllMethods(nr, "call", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.args.length < 1 || !"getVisibilityAttr".equals(p.args[0])) return;
                    Object r = p.getResult();
                    if (r instanceof android.os.Bundle) ((android.os.Bundle) r).putInt("com.oplus.settings.item_visible", 0);
                }
            }).size();
            XposedBridge.log(TAG + "Phone: 5G network mode in Developer options (" + k + ")");
        }
    }

    /**
     * Answers OplusFeatureConfigManager.hasFeature(name) with true for the given names, in this
     * process only (Eye Care / Settings), so the matching options are shown there.
     */
    /**
     * Settings: extra OPlus / system features from Settings.System "ostweaks_settings_features"
     * (comma separated). Used to try hidden Settings options; empty = nothing changed.
     */
    static void extraFeatures(ClassLoader cl) {
        String v = null;
        try {
            android.content.Context c = Cfg.ctx();
            if (c != null) v = android.provider.Settings.System.getString(c.getContentResolver(), "ostweaks_settings_features");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "extra features: " + t);
        }
        if (v == null || v.trim().isEmpty()) return;
        final java.util.Set<String> set = new java.util.HashSet<>();
        for (String x : v.split(",")) if (!x.trim().isEmpty()) set.add(x.trim());
        featuresOn(cl, "Settings extra", set.toArray(new String[0]));
        try {
            Class<?> apm = XposedHelpers.findClass("android.app.ApplicationPackageManager", cl);
            XposedBridge.hookAllMethods(apm, "hasSystemFeature", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (p.args.length > 0 && p.args[0] instanceof String && set.contains(p.args[0])) p.setResult(true);
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(TAG + "extra system features: " + t);
        }
    }

    static void featuresOn(ClassLoader cl, String where, String... names) {
        final java.util.Set<String> set = new java.util.HashSet<>(java.util.Arrays.asList(names));
        Class<?> m = XposedHelpers.findClassIfExists("com.oplus.content.OplusFeatureConfigManager", cl);
        if (m == null) { XposedBridge.log(TAG + where + ": no OplusFeatureConfigManager"); return; }
        int n = XposedBridge.hookAllMethods(m, "hasFeature", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.args.length > 0 && p.args[0] instanceof String && set.contains(p.args[0])) p.setResult(true);
            }
        }).size();
        XposedBridge.log(TAG + where + ": features on " + set + " (" + n + ")");
    }

    /**
     * ColorOS 17 (CN): the home status bar hides some slots through the string array
     * config_collapsed_statusbar_icon_blocklist, and "volte" is in it (the icon only showed in the
     * shade header). The slot is taken out of that list so VoLTE / VoNR shows on the home status bar too.
     */
    static volatile int blockArrayId = -1;
    static boolean loggedBlock;

    static void volteNotBlocked() {
        try {
            XposedHelpers.findAndHookMethod(Resources.class, "getStringArray", int.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    int id = (Integer) p.args[0];
                    Resources r = (Resources) p.thisObject;
                    if (blockArrayId == -1) {
                        try {
                            int want = r.getIdentifier("config_collapsed_statusbar_icon_blocklist", "array", "com.android.systemui");
                            if (want == 0) return;
                            blockArrayId = want;
                        } catch (Throwable t) { return; }
                    }
                    if (id != blockArrayId) return;
                    String[] a = (String[]) p.getResult();
                    if (a == null) return;
                    java.util.ArrayList<String> out = new java.util.ArrayList<>();
                    for (String x : a) if (!"volte".equals(x) && !"vowifi".equals(x)) out.add(x);
                    if (!loggedBlock) {
                        loggedBlock = true;
                        XposedBridge.log(TAG + "home status bar blocklist " + java.util.Arrays.toString(a) + " -> " + out);
                    }
                    if (out.size() != a.length) p.setResult(out.toArray(new String[0]));
                }
            });
            XposedBridge.log(TAG + "volte blocklist hook on");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "volte blocklist: " + t);
        }
    }

    /**
     * ColorOS CN picks the "HD" VoLTE icons (stat_signal_volte_*) unless config_isSystemUiExpSignalUi
     * is set. Only the VoLTE icon choice is switched to the export "Vo / LTE" set (VOLTE_ICON_EX);
     * the signal and network type icons stay as they are.
     */
    static void voLteTextIcons(ClassLoader cl) {
        try {
            Class<?> comp = XposedHelpers.findClassIfExists("com.oplus.systemui.statusbar.policy.MobileIconSets$Companion", cl);
            Class<?> sets = XposedHelpers.findClassIfExists("com.oplus.systemui.statusbar.policy.MobileIconSets", cl);
            if (comp == null || sets == null) { XposedBridge.log(TAG + "no MobileIconSets for Vo/LTE icons"); return; }
            int n = XposedBridge.hookAllMethods(comp, "getVolteIcon", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        int i = (Integer) p.args[1];
                        int[] ex = (int[]) XposedHelpers.findField(sets, "VOLTE_ICON_EX").get(null);
                        if (ex != null && i >= 0 && i < ex.length && ex[i] != 0) p.setResult(ex[i]);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "Vo/LTE icon: " + t);
                    }
                }
            }).size();
            XposedBridge.log(TAG + "Vo/LTE text icons instead of HD (" + n + ")");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "Vo/LTE icons: " + t);
        }
    }

    static void forceVoNr(Class<?> cfo) {
        try {
            boolean[] a = (boolean[]) XposedHelpers.findField(cfo, "sIsSupportShowVoNR").get(null);
            for (int i = 0; i < a.length; i++) a[i] = true;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "show_vonr: " + t);
        }
    }
}
