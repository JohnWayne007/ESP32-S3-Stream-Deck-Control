package de.streamdeck.lautstaerke;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.Button;
import android.widget.TextView;

/** Kleine Helfer für die im Code gebaute Oberfläche (dunkles Design). */
final class Ui {
    static final int BG = Color.parseColor("#0D1117");
    static final int CARD = Color.parseColor("#161B22");
    static final int LINE = Color.parseColor("#2A313C");
    static final int TEXT = Color.parseColor("#E6EDF3");
    static final int MUTED = Color.parseColor("#8B949E");
    static final int ACCENT = Color.parseColor("#FF8C42");
    static final int OK = Color.parseColor("#3FB950");
    static final int BAD = Color.parseColor("#F85149");
    static final int BLUE = Color.parseColor("#1F4E8C");
    static final int GREY = Color.parseColor("#30363D");
    static final int RED = Color.parseColor("#C62828");
    static final int TEAL = Color.parseColor("#0E6E6E");
    static final int YELLOW = Color.parseColor("#D4A017");
    static final int GREEN = Color.parseColor("#238636");
    static final int DARK = Color.parseColor("#111111");

    private Ui() { }

    static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static GradientDrawable box(Context c, int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, 14));
        if (stroke != 0) d.setStroke(dp(c, 1), stroke);
        return d;
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static Button button(Context c, String s, float sp, int bg, int fg) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(box(c, bg, 0));
        b.setGravity(Gravity.CENTER);
        b.setStateListAnimator(null);
        return b;
    }

    /** Schrift passt sich der Größe des Feldes an (Angaben in dp, unabhängig von der System-Schriftgröße). */
    static <T extends TextView> T autosize(T t, int minDp, int maxDp) {
        t.setAutoSizeTextTypeUniformWithConfiguration(minDp, maxDp, 1, TypedValue.COMPLEX_UNIT_DIP);
        return t;
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static void recolor(Button b, int bg) {
        b.setBackground(box(b.getContext(), bg, 0));
    }
}
