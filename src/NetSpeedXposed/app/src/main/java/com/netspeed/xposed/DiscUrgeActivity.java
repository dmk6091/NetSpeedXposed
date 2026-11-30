package com.netspeed.xposed;

import android.app.Activity;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.Locale;
import java.util.Random;

/** The urge screen: a 15 minute timer, breathing, one thing to do now, and your reasons. Also panic mode (screen pinned). */
public class DiscUrgeActivity extends Activity {
    private DiscStore st;
    private DiscUi ui;
    private TextView timerTv, breathTv, actionTv;
    private CountDownTimer timer;
    private final Handler h = new Handler(Looper.getMainLooper());
    private int bt = 0;
    private boolean panic;
    private final Random rnd = new Random();

    private final Runnable breathe = new Runnable() {
        @Override
        public void run() {
            int p = bt % 14;
            String s = p < 4 ? "Breathe in… " + (4 - p) : p < 8 ? "Hold… " + (8 - p) : "Breathe out… " + (14 - p);
            breathTv.setText(s);
            bt++;
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        st = new DiscStore(this);
        ui = new DiscUi(this);
        panic = getIntent() != null && getIntent().getBooleanExtra("panic", false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(ui.bg);
        LinearLayout col = ui.col();
        col.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(32));
        sv.addView(col);
        sv.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(0, s.top, 0, s.bottom);
            return in;
        });

        TextView head = ui.bold(panic ? "Panic mode" : "Ride it out", 28, ui.red);
        head.setGravity(Gravity.CENTER);
        col.addView(head);
        TextView sub = ui.text("The urge peaks and passes. Do not act on it. Stay here for 15 minutes.", 14, ui.sub);
        sub.setGravity(Gravity.CENTER);
        ui.add(col, sub, 4);

        timerTv = ui.bold("15:00", 56, ui.fg);
        timerTv.setGravity(Gravity.CENTER);
        ui.add(col, timerTv, 12);
        breathTv = ui.text("", 20, ui.accent);
        breathTv.setGravity(Gravity.CENTER);
        ui.add(col, breathTv, 4);

        LinearLayout a = ui.card();
        a.addView(ui.text("Do this now", 12, ui.sub));
        actionTv = ui.bold(DiscText.URGE_ACTIONS[rnd.nextInt(DiscText.URGE_ACTIONS.length)], 20, ui.fg);
        a.addView(actionTv);
        TextView other = ui.button("Another idea", false, ui.accent, v ->
                actionTv.setText(DiscText.URGE_ACTIONS[rnd.nextInt(DiscText.URGE_ACTIONS.length)]));
        ui.add(a, other, 10);
        ui.add(col, a, 16);

        LinearLayout r = ui.card();
        r.addView(ui.bold("Remember why", 16, ui.fg));
        r.addView(ui.text(DiscText.PLEDGE, 14, ui.fg));
        int d = st.streakDays();
        ui.add(r, ui.text("Your streak is " + d + (d == 1 ? " day" : " days") + ". Don't throw it away for a few minutes.", 14, ui.accent), 8);
        long visit = st.timeOf("done");
        if (visit > System.currentTimeMillis())
            ui.add(r, ui.text("The Done viewpoint is " + DiscUi.daysLeft(visit) + " days away. Reach it clean.", 14, ui.fg), 8);
        String letter = st.str("letter", "");
        if (!letter.isEmpty()) {
            ui.add(r, ui.text("Your letter to yourself", 12, ui.sub), 10);
            r.addView(ui.text(letter, 15, ui.fg));
        }
        ui.add(col, r, 12);

        HorizontalScrollView strip = reasonPhotos();
        if (strip != null) ui.add(col, strip, 12);

        LinearLayout btns = ui.hrow();
        ui.addW(btns, ui.button("Urge passed", true, ui.green, v -> {
            st.logUrge(true, "");
            DiscWidgets.refreshAll(this);
            ui.toast("Well done. Stronger every time.");
            endPanic();
            finish();
        }), 0);
        ui.addW(btns, ui.button("I slipped", false, ui.red, v -> {
            st.logUrge(false, "");
            ui.slipFlow(this, st, () -> {
                DiscWidgets.refreshAll(this);
                endPanic();
                finish();
            });
        }), 10);
        ui.add(col, btns, 16);
        if (panic) ui.add(col, ui.button("End panic mode early", false, ui.sub, v -> {
            endPanic();
            finish();
        }), 10);

        setContentView(sv);

        timer = new CountDownTimer(15 * 60 * 1000L, 1000) {
            @Override
            public void onTick(long ms) {
                timerTv.setText(String.format(Locale.US, "%02d:%02d", ms / 60000, (ms / 1000) % 60));
            }

            @Override
            public void onFinish() {
                timerTv.setText("00:00");
                breathTv.setText("");
                h.removeCallbacks(breathe);
                actionTv.setText("15 minutes done. The urge has passed. You stayed in control.");
            }
        }.start();
        h.post(breathe);

        if (panic) {
            try {
                startLockTask();
            } catch (Throwable ignored) {
            }
        }
    }

    private HorizontalScrollView reasonPhotos() {
        JSONArray p = st.photos();
        LinearLayout row = null;
        for (int i = p.length() - 1; i >= 0; i--) {
            JSONObject x = p.optJSONObject(i);
            if (x == null || !x.optBoolean("urge")) continue;
            File f = new File(new File(getFilesDir(), "memories"), x.optString("f"));
            if (!f.exists()) continue;
            if (row == null) row = ui.hrow();
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(110), ui.dp(110));
            lp.rightMargin = ui.dp(8);
            row.addView(iv, lp);
            DiscMemories.loadInto(iv, f, ui.dp(110));
        }
        if (row == null) return null;
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row);
        return hs;
    }

    private void endPanic() {
        if (panic) {
            try {
                stopLockTask();
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (timer != null) timer.cancel();
        h.removeCallbacks(breathe);
    }
}
