package com.dmk.ostweaks;

import android.animation.ValueAnimator;
import android.app.BroadcastOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Advanced reboot sliders at the top of the ColorOS power menu (long press power):
 * Restart System UI, Soft reboot, Reboot to Recovery, Reboot to Bootloader.
 * Drag the knob all the way right to run one. System UI restarts itself; the other three need
 * root, so they are passed to the OxygenOS Tweaks app (RebootReceiver), which has it.
 */
final class PowerMenuReboot {
    private PowerMenuReboot() {}

    static final String TAG = "OSTweaks: ";

    static void install(ClassLoader cl) {
        try {
            Class<?> svc = XposedHelpers.findClass("com.oplus.systemui.shutdown.ShutdownViewControl", cl);
            final Class<?> lpC = XposedHelpers.findClass(
                    "androidx.constraintlayout.widget.ConstraintLayout$LayoutParams", cl);
            int n = XposedBridge.hookAllConstructors(svc, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        ViewGroup box = (ViewGroup) XposedHelpers.getObjectField(p.thisObject,
                                "mOplusShutdownViewContainer");
                        add(box, lpC);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "power menu sliders: " + t);
                    }
                }
            }).size();
            XposedBridge.log(TAG + "power menu reboot sliders (" + n + " hook)");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "power menu reboot: " + t);
        }
    }

    static void add(ViewGroup box, Class<?> lpC) throws Exception {
        Context c = box.getContext();
        float dp = c.getResources().getDisplayMetrics().density;
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        String[][] items = {
                {"sysui", "Restart System UI"},
                {"soft", "Soft reboot"},
                {"recovery", "Reboot to Recovery"},
                {"bootloader", "Reboot to Bootloader"}};
        int[] icons = {android.R.drawable.ic_menu_rotate, android.R.drawable.ic_menu_revert,
                android.R.drawable.ic_menu_info_details, android.R.drawable.ic_menu_manage};
        for (int i = 0; i < items.length; i++) {
            Bar b = new Bar(c, items[i][0], items[i][1], icons[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, (int) (32 * dp));
            if (i > 0) lp.topMargin = (int) (6 * dp);
            col.addView(b, lp);
        }
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) lpC.getConstructor(int.class, int.class)
                .newInstance(0, -2);
        XposedHelpers.setIntField(lp, "topToTop", 0);
        XposedHelpers.setIntField(lp, "startToStart", 0);
        XposedHelpers.setIntField(lp, "endToEnd", 0);
        lp.leftMargin = lp.rightMargin = (int) (22 * dp);
        lp.topMargin = (int) (44 * dp);
        box.addView(col, lp);
        // portrait only: in landscape the stock slider needs the room
        col.setVisibility(c.getResources().getConfiguration().orientation
                == Configuration.ORIENTATION_LANDSCAPE ? View.GONE : View.VISIBLE);
    }

    static void run(Context c, String mode) {
        if ("sysui".equals(mode)) {
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> android.os.Process.killProcess(android.os.Process.myPid()), 250);
            return;
        }
        try {
            Intent i = new Intent("com.dmk.ostweaks.REBOOT")
                    .setComponent(new ComponentName("com.dmk.ostweaks", "com.dmk.ostweaks.RebootReceiver"))
                    .putExtra("mode", mode)
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND);
            if (Build.VERSION.SDK_INT >= 34) {
                BroadcastOptions o = BroadcastOptions.makeBasic();
                o.setShareIdentityEnabled(true);
                c.sendBroadcast(i, null, o.toBundle());
            } else {
                c.sendBroadcast(i);
            }
            String what = "soft".equals(mode) ? "Soft rebooting" : "recovery".equals(mode)
                    ? "Rebooting to Recovery" : "Rebooting to Bootloader";
            Toast.makeText(c, what + "…", Toast.LENGTH_SHORT).show();
            XposedBridge.log(TAG + "power menu: " + mode + " requested");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "power menu " + mode + ": " + t);
            Toast.makeText(c, "OxygenOS Tweaks could not " + mode + ": " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Pill track with a round knob; drag the knob to the right end to confirm. */
    static final class Bar extends View {
        final String mode, label;
        final Drawable icon;
        final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), knob = new Paint(Paint.ANTI_ALIAS_FLAG),
                text = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        float off, downX, startOff;
        boolean dragging, done;
        ValueAnimator back;

        Bar(Context c, String mode, String label, int iconRes) {
            super(c);
            this.mode = mode;
            this.label = label;
            Drawable d = null;
            try { d = android.content.res.Resources.getSystem().getDrawable(iconRes, null).mutate(); }
            catch (Throwable ignored) {}
            if (d != null) d.setTint(0xFF333333);
            icon = d;
            track.setColor(0x2EFFFFFF);
            knob.setColor(0xEBFFFFFF);
            text.setColor(0xD9FFFFFF);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            setContentDescription(label);
        }

        float pad() { return getHeight() * 0.09f; }
        float kd() { return getHeight() - 2 * pad(); }
        float maxOff() { return getWidth() - 2 * pad() - kd(); }

        @Override protected void onDraw(Canvas cv) {
            float h = getHeight(), w = getWidth();
            r.set(0, 0, w, h);
            cv.drawRoundRect(r, h / 2, h / 2, track);
            text.setTextSize(h * 0.40f);
            float frac = maxOff() > 0 ? off / maxOff() : 0;
            text.setAlpha((int) (217 * (1 - Math.min(1, frac * 1.6f))));
            cv.drawText(label, w / 2 + kd() / 2, h / 2 - (text.descent() + text.ascent()) / 2, text);
            float cx = pad() + off + kd() / 2, cy = h / 2;
            cv.drawCircle(cx, cy, kd() / 2, knob);
            if (icon != null) {
                int s = (int) (kd() * 0.62f);
                icon.setBounds((int) (cx - s / 2f), (int) (cy - s / 2f), (int) (cx + s / 2f), (int) (cy + s / 2f));
                icon.draw(cv);
            }
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (done) return true;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (back != null) back.cancel();
                    float kx = pad() + off;
                    dragging = e.getX() >= kx - 8 && e.getX() <= kx + kd() + 8;
                    downX = e.getX();
                    startOff = off;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true; // keep the tap from reaching the menu (outside tap = close)
                case MotionEvent.ACTION_MOVE:
                    if (dragging) {
                        off = Math.max(0, Math.min(maxOff(), startOff + e.getX() - downX));
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging && e.getActionMasked() == MotionEvent.ACTION_UP && off >= maxOff() * 0.92f) {
                        done = true;
                        off = maxOff();
                        invalidate();
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                        run(getContext(), mode);
                    } else {
                        back = ValueAnimator.ofFloat(off, 0);
                        back.setDuration(220);
                        back.addUpdateListener(a -> { off = (float) a.getAnimatedValue(); invalidate(); });
                        back.start();
                    }
                    dragging = false;
                    return true;
            }
            return true;
        }
    }
}
