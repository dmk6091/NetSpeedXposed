package com.netspeed.xposed;

import android.Manifest;
import android.content.Intent;
import android.widget.LinearLayout;

/** The Wake-up alarm card in the More tab. */
final class DiscWakePage {
    private final DisciplineActivity a;
    private final DiscStore st;
    private final DiscUi ui;

    DiscWakePage(DisciplineActivity act) {
        a = act;
        st = act.st;
        ui = act.ui;
    }

    private void changed() {
        DiscWake.schedule(a);
        a.refresh();
    }

    void build(LinearLayout out) {
        LinearLayout c = ui.card();
        c.addView(ui.bold("Wake-up alarm", 17, ui.fg));
        ui.add(out, c, 12);
        ui.add(c, ui.text("It rings until you walk the steps, then cold water, a minute of breathing and the pledge.", 12, ui.sub), 4);

        boolean on = DiscWake.on(st);
        ui.add(c, ui.button(on ? "Wake-up alarm: ON" : "Wake-up alarm: OFF", on, ui.accent, v -> {
            boolean now = !DiscWake.on(st);
            st.setBool("wake_on", now);
            if (now) {
                a.requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, 91);
                ui.toast("Allow physical activity so steps can be counted");
            }
            changed();
        }), 10);

        int w = DiscWake.wakeMin(st);
        ui.add(c, ui.text("Wake time: " + DiscUi.fmtTime(w / 60, w % 60), 14, ui.fg), 14);
        ui.add(c, ui.button("Change wake time", false, ui.accent, v -> ui.pickTime(a, w / 60, w % 60, (h, m) -> {
            st.setLng("wake_min", h * 60 + m);
            changed();
        })), 6);

        String mode = DiscWake.mode(st);
        ui.add(c, ui.text("When it goes off", 14, ui.fg), 14);
        LinearLayout r = ui.hrow();
        ui.addW(r, ui.button("Ring + vibrate", mode.equals("both"), ui.accent, v -> {
            st.setStr("wake_mode", "both");
            a.refresh();
        }), 0);
        ui.addW(r, ui.button("Ring", mode.equals("ring"), ui.accent, v -> {
            st.setStr("wake_mode", "ring");
            a.refresh();
        }), 6);
        ui.addW(r, ui.button("Vibrate", mode.equals("vibrate"), ui.accent, v -> {
            st.setStr("wake_mode", "vibrate");
            a.refresh();
        }), 6);
        ui.add(c, r, 6);
        ui.add(c, ui.text("Choose Vibrate if you do not want to wake anyone. Keep the phone on your body or bed.", 11, ui.sub), 4);

        ui.add(c, ui.text("Steps to stop it: " + DiscWake.steps(st), 14, ui.fg), 14);
        ui.add(c, ui.button("Change steps", false, ui.accent, v ->
                ui.prompt(a, "Steps to dismiss", "30", String.valueOf(DiscWake.steps(st)), true, false, s -> {
                    long n;
                    try {
                        n = Long.parseLong(s.trim());
                    } catch (Exception e) {
                        return;
                    }
                    st.setLng("wake_steps", Math.max(10, Math.min(300, n)));
                    a.refresh();
                })), 6);

        boolean loud = DiscWake.loud(st);
        ui.add(c, ui.button(loud ? "Gets louder every minute: YES" : "Gets louder every minute: NO", loud, ui.accent, v -> {
            st.setBool("wake_loud", !DiscWake.loud(st));
            a.refresh();
        }), 12);

        boolean blk = DiscWake.block(st);
        ui.add(c, ui.button(blk ? "Block chosen apps until I'm up: YES" : "Block chosen apps until I'm up: NO", blk, ui.accent, v -> {
            st.setBool("wake_block", !DiscWake.block(st));
            a.refresh();
        }), 8);
        ui.add(c, ui.text("Uses the apps you picked in the Distraction blocker, for 3 hours or until you finish the routine. The blocker must be on.", 11, ui.sub), 4);

        int b = DiscWake.bedMin(st);
        boolean bed = DiscWake.bedOn(st);
        ui.add(c, ui.button(bed ? "Bedtime reminder: ON at " + DiscUi.fmtTime(b / 60, b % 60) : "Bedtime reminder: OFF", bed, ui.accent, v -> {
            st.setBool("wake_bed", !DiscWake.bedOn(st));
            changed();
        }), 12);
        ui.add(c, ui.button("Change bedtime", false, ui.accent, v -> ui.pickTime(a, b / 60, b % 60, (h, m) -> {
            st.setLng("bed_min", h * 60 + m);
            changed();
        })), 6);

        ui.add(c, ui.button("Test the alarm now", false, ui.accent, v -> {
            a.requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, 91);
            try {
                a.startForegroundService(new Intent(a, DiscWakeService.class).putExtra("test", true));
            } catch (Throwable t) {
                ui.toast("Could not start the alarm: " + t.getMessage());
            }
        }), 14);
    }
}
