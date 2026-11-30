package com.netspeed.xposed;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/** Shown when the wake-up alarm rings: walk the steps, then cold water, breathing and the pledge. */
public class DiscWakeActivity extends Activity {
    private DiscStore st;
    private DiscUi ui;
    private final Handler h = new Handler(Looper.getMainLooper());
    private LinearLayout alarmBox, routineBox, idleBox;
    private TextView stepsTv, hintTv, clockTv, waterTv, breathTv, pledgeTv;
    private ProgressBar bar;
    private View fallbackBtn;
    private boolean water, breath, pledge, breathing;
    private CountDownTimer timer;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            update();
            h.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        st = new DiscStore(this);
        ui = new DiscUi(this);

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

        clockTv = ui.bold("", 56, ui.fg);
        clockTv.setGravity(Gravity.CENTER);
        col.addView(clockTv);

        alarmBox = ui.col();
        TextView msg = ui.text("Get up. Walk to stop the alarm.", 16, ui.sub);
        msg.setGravity(Gravity.CENTER);
        ui.add(alarmBox, msg, 8);
        stepsTv = ui.bold("0 / 30", 40, ui.accent);
        stepsTv.setGravity(Gravity.CENTER);
        ui.add(alarmBox, stepsTv, 16);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        ui.add(alarmBox, bar, 8);
        hintTv = ui.text("", 13, ui.red);
        hintTv.setGravity(Gravity.CENTER);
        ui.add(alarmBox, hintTv, 10);
        fallbackBtn = ui.button("Steps not counting? Type the pledge to stop", false, ui.sub, v -> stopByPledge());
        ui.add(alarmBox, fallbackBtn, 20);
        fallbackBtn.setVisibility(View.GONE);
        col.addView(alarmBox);

        routineBox = ui.col();
        TextView rt = ui.bold("Morning routine", 20, ui.fg);
        rt.setGravity(Gravity.CENTER);
        ui.add(routineBox, rt, 8);

        LinearLayout c1 = ui.card();
        waterTv = ui.text("○  Splash cold water on your face", 16, ui.fg);
        c1.addView(waterTv);
        c1.setOnClickListener(v -> {
            water = !water;
            drawRoutine();
        });
        ui.add(routineBox, c1, 10);

        LinearLayout c2 = ui.card();
        breathTv = ui.text("○  Breathe for 1 minute (tap to start)", 16, ui.fg);
        c2.addView(breathTv);
        c2.setOnClickListener(v -> startBreathing());
        ui.add(routineBox, c2, 10);

        LinearLayout c3 = ui.card();
        pledgeTv = ui.text("○  Type the pledge", 16, ui.fg);
        c3.addView(pledgeTv);
        ui.add(c3, ui.text(DiscBlock.SHORT_PLEDGE, 13, ui.sub), 4);
        EditText e = ui.input("Type the pledge here", "", false, true);
        e.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b2, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b2, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                pledge = DiscBlock.normalize(s.toString()).equals(DiscBlock.normalize(DiscBlock.SHORT_PLEDGE));
                drawRoutine();
            }
        });
        ui.add(c3, e, 8);
        ui.add(routineBox, c3, 10);

        ui.add(routineBox, ui.button("I'm up, unlock my phone", true, ui.accent, v -> finishRoutine()), 16);
        col.addView(routineBox);

        idleBox = ui.col();
        TextView idle = ui.text("No alarm is ringing.", 16, ui.sub);
        idle.setGravity(Gravity.CENTER);
        ui.add(idleBox, idle, 16);
        ui.add(idleBox, ui.button("Close", false, ui.accent, v -> finish()), 12);
        col.addView(idleBox);

        setContentView(sv);
        drawRoutine();
    }

    @Override
    protected void onResume() {
        super.onResume();
        h.post(poll);
    }

    @Override
    protected void onPause() {
        h.removeCallbacks(poll);
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
    }

    @Override
    public void onBackPressed() {
        if (DiscWakeService.running) return;
        super.onBackPressed();
    }

    private boolean routinePhase() {
        return (DiscStore.today() + ":routine").equals(st.str("wake_phase", ""));
    }

    private void update() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        clockTv.setText(DiscUi.fmtTime(c.get(java.util.Calendar.HOUR_OF_DAY), c.get(java.util.Calendar.MINUTE)));
        boolean ringing = DiscWakeService.running;
        alarmBox.setVisibility(ringing ? View.VISIBLE : View.GONE);
        routineBox.setVisibility(!ringing && routinePhase() ? View.VISIBLE : View.GONE);
        idleBox.setVisibility(!ringing && !routinePhase() ? View.VISIBLE : View.GONE);
        if (ringing) {
            int t = Math.max(1, DiscWakeService.target);
            stepsTv.setText(DiscWakeService.steps + " / " + t);
            bar.setProgress(Math.min(100, DiscWakeService.steps * 100 / t));
            long secs = (System.currentTimeMillis() - DiscWakeService.startedAt) / 1000;
            if (DiscWakeService.louder) hintTv.setText("Louder in " + (60 - secs % 60) + " seconds");
            else hintTv.setText("");
            boolean noSensor = !DiscWakeService.sensorOk;
            fallbackBtn.setVisibility(noSensor || secs > 180 ? View.VISIBLE : View.GONE);
        }
    }

    private void stopByPledge() {
        final EditText e = ui.input("Type the pledge", "", false, true);
        LinearLayout box = ui.col();
        box.setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0);
        box.addView(ui.text(DiscBlock.SHORT_PLEDGE, 14, ui.fg));
        box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new android.app.AlertDialog.Builder(this).setTitle("Stop the alarm").setView(box)
                .setPositiveButton("Stop", (d, w) -> {
                    if (DiscBlock.normalize(e.getText().toString()).equals(DiscBlock.normalize(DiscBlock.SHORT_PLEDGE))) {
                        startService(new Intent(this, DiscWakeService.class).setAction("stop"));
                    } else {
                        ui.toast("That's not the pledge. The alarm keeps ringing.");
                    }
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void drawRoutine() {
        waterTv.setText((water ? "✓  " : "○  ") + "Splash cold water on your face");
        waterTv.setTextColor(water ? ui.green : ui.fg);
        if (!breathing) breathTv.setText((breath ? "✓  " : "○  ") + "Breathe for 1 minute" + (breath ? "" : " (tap to start)"));
        breathTv.setTextColor(breath ? ui.green : ui.fg);
        pledgeTv.setText((pledge ? "✓  " : "○  ") + "Type the pledge");
        pledgeTv.setTextColor(pledge ? ui.green : ui.fg);
    }

    private void startBreathing() {
        if (breathing || breath) return;
        breathing = true;
        timer = new CountDownTimer(60000, 1000) {
            @Override
            public void onTick(long ms) {
                long s = ms / 1000;
                long p = (60 - s) % 14;
                String w = p < 4 ? "Breathe in" : p < 8 ? "Hold" : "Breathe out";
                breathTv.setText("◔  " + w + "…  " + s + "s");
            }

            @Override
            public void onFinish() {
                breathing = false;
                breath = true;
                drawRoutine();
            }
        }.start();
    }

    private void finishRoutine() {
        if (!(water && breath && pledge)) {
            ui.toast("Finish all three steps first");
            return;
        }
        boolean test = st.bool("wake_test", false);
        st.setStr("wake_phase", "");
        if (!test) {
            st.setStr("wake_up_day", DiscStore.today());
            try {
                st.setDone("pledge", true);
                DiscReminders.cancelNotification(this, "pledge");
                DiscWidgets.refreshAll(this);
            } catch (Throwable ignored) {
            }
        }
        st.setBool("wake_test", false);
        ((android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).cancel(95);
        ui.toast(test ? "Test finished" : "Phone unlocked. Have a strong day.");
        finish();
    }

    @Override
    protected void onDestroy() {
        if (timer != null) timer.cancel();
        super.onDestroy();
    }
}
