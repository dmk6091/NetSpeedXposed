package com.netspeed.xposed;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/** Small view and dialog helpers shared by the Discipline screens (same look as the rest of Field Atlas). */
final class DiscUi {
    final Context ctx;
    final boolean dark;
    final int bg, card, fg, sub, accent, red, green;

    DiscUi(Context c) {
        ctx = c;
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? 0xFF0B1220 : 0xFFEAF2F7;
        card = dark ? 0xFF111C2E : 0xFFFFFFFF;
        fg = dark ? 0xFFDFE8F2 : 0xFF10202F;
        sub = dark ? 0xFF7F93AB : 0xFF5A6B7D;
        accent = dark ? 0xFF7AE7C7 : 0xFF0B7A66;
        red = dark ? 0xFFFF8A80 : 0xFFC62828;
        green = dark ? 0xFF8CE99A : 0xFF2E7D32;
    }

    int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    TextView text(String t, int sp, int color) {
        TextView v = new TextView(ctx);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        return v;
    }

    TextView bold(String t, int sp, int color) {
        TextView v = text(t, sp, color);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }

    LinearLayout col() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout hrow() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    LinearLayout card() {
        LinearLayout c = col();
        GradientDrawable g = new GradientDrawable();
        g.setColor(card);
        g.setCornerRadius(dp(20));
        g.setStroke(dp(1), (accent & 0x00FFFFFF) | 0x22000000);
        c.setBackground(g);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        return c;
    }

    /** Adds a child with a top margin (dp). */
    void add(LinearLayout p, View v, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topDp);
        p.addView(v, lp);
    }

    /** Adds a child that shares the row equally, with a left margin (dp). */
    void addW(LinearLayout p, View v, int leftDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = dp(leftDp);
        p.addView(v, lp);
    }

    TextView button(String label, boolean filled, int color, View.OnClickListener l) {
        TextView b = text(label, 14, filled ? (dark ? 0xFF0B1220 : 0xFFFFFFFF) : color);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), dp(11), dp(12), dp(11));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        if (filled) g.setColor(color);
        else g.setStroke(dp(1), color);
        b.setBackground(g);
        b.setOnClickListener(l);
        return b;
    }

    View bar(int pct, int color) {
        LinearLayout track = new LinearLayout(ctx);
        GradientDrawable g = new GradientDrawable();
        g.setColor((fg & 0x00FFFFFF) | 0x22000000);
        g.setCornerRadius(dp(4));
        track.setBackground(g);
        View fill = new View(ctx);
        GradientDrawable f = new GradientDrawable();
        f.setColor(color);
        f.setCornerRadius(dp(4));
        fill.setBackground(f);
        int p = Math.max(0, Math.min(100, pct));
        track.addView(fill, new LinearLayout.LayoutParams(0, dp(8), Math.max(p, 1)));
        View rest = new View(ctx);
        track.addView(rest, new LinearLayout.LayoutParams(0, dp(8), Math.max(100 - p, 0.001f)));
        return track;
    }

    EditText input(String hint, String initial, boolean number, boolean multi) {
        EditText e = new EditText(ctx);
        e.setHint(hint);
        e.setText(initial == null ? "" : initial);
        e.setTextColor(fg);
        e.setHintTextColor(sub);
        if (number) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        else if (multi) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setMinLines(3);
            e.setGravity(Gravity.TOP);
        } else e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        return e;
    }

    // ------------------------------------------------------------ formats

    static String fmtDate(long t) {
        return new SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(new Date(t));
    }

    static String fmtDateTime(long t) {
        return new SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(new Date(t));
    }

    static String fmtTime(int h, int m) {
        return String.format(Locale.US, "%02d:%02d", h, m);
    }

    static String money(long v) {
        return "₹" + String.format(Locale.US, "%,d", v);
    }

    /** "12 days 4 h 30 m" until t, or "now". */
    static String left(long t) {
        long ms = t - System.currentTimeMillis();
        if (ms <= 0) return "now";
        long d = ms / DiscStore.DAY, h = (ms % DiscStore.DAY) / 3600000L, m = (ms % 3600000L) / 60000L;
        return d + " d " + h + " h " + m + " m";
    }

    static int daysLeft(long t) {
        return (int) Math.ceil((t - System.currentTimeMillis()) / (double) DiscStore.DAY);
    }

    // ------------------------------------------------------------ dialogs

    void toast(String s) {
        Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show();
    }

    void prompt(Activity a, String title, String hint, String initial, boolean number, boolean multi, Consumer<String> ok) {
        EditText e = input(hint, initial, number, multi);
        LinearLayout box = col();
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(a).setTitle(title).setView(box)
                .setPositiveButton("Save", (d, w) -> ok.accept(e.getText().toString().trim()))
                .setNegativeButton("Cancel", null).show();
    }

    void confirm(Activity a, String msg, Runnable yes) {
        new AlertDialog.Builder(a).setMessage(msg)
                .setPositiveButton("Yes", (d, w) -> yes.run())
                .setNegativeButton("No", null).show();
    }

    void pickDateTime(Activity a, long initial, LongConsumer ok) {
        final Calendar c = Calendar.getInstance();
        c.setTimeInMillis(initial > 0 ? initial : System.currentTimeMillis());
        new DatePickerDialog(a, (v, y, m, d) -> {
            final Calendar r = Calendar.getInstance();
            r.set(y, m, d, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), 0);
            r.set(Calendar.MILLISECOND, 0);
            new TimePickerDialog(a, (tv, h, mi) -> {
                r.set(Calendar.HOUR_OF_DAY, h);
                r.set(Calendar.MINUTE, mi);
                ok.accept(r.getTimeInMillis());
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), true).show();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    void pickTime(Activity a, int h, int m, BiConsumer<Integer, Integer> ok) {
        new TimePickerDialog(a, (tv, hh, mm) -> ok.accept(hh, mm), h, m, true).show();
    }

    /** Asks what led to a slip, restarts the streak and shows a gentle message. */
    void slipFlow(Activity a, DiscStore st, Runnable after) {
        final int[] sel = {0};
        new AlertDialog.Builder(a).setTitle("What led to it?")
                .setSingleChoiceItems(DiscStore.TRIGGERS, 0, (d, w) -> sel[0] = w)
                .setPositiveButton("Log it and restart", (d, w) -> {
                    st.slip(DiscStore.TRIGGERS[sel[0]], "");
                    afterSlip(a, st, after);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void afterSlip(Activity a, DiscStore st, Runnable after) {
        String letter = st.str("letter", "");
        StringBuilder sb = new StringBuilder(DiscText.thought(true));
        sb.append("\n\nYour streak starts again today. Your best is ").append(st.bestDays()).append(" days.");
        if (!letter.isEmpty()) sb.append("\n\nYour letter to yourself:\n").append(letter);
        AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Start again").setMessage(sb.toString())
                .setCancelable(false)
                .setPositiveButton("Start again", (d, w) -> {
                    if (after != null) after.run();
                });
        final String ph = st.str("friend_phone", "");
        if (!ph.isEmpty()) {
            b.setNeutralButton("Message friend", (d, w) -> {
                try {
                    Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + ph));
                    i.putExtra("sms_body", "I slipped today and I'm restarting my streak. Please check on me this week.");
                    a.startActivity(i);
                } catch (Exception ignored) {
                }
                if (after != null) after.run();
            });
        }
        b.show();
    }
}
