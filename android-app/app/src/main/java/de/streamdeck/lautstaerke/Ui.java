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

    /** Fläche mit kräftigem farbigem Rahmen (z. B. orange für „eigene Spielzeit“). */
    static GradientDrawable framed(Context c, int color, int frame, int widthDp) {
        GradientDrawable d = box(c, color, 0);
        d.setStroke(dp(c, widthDp), frame);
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

    /**
     * Kopf eines Bereichs auf „Bild &amp; Ton“: Titel links, Status rechts (status darf null sein),
     * darunter eine Zeile Erklärung.
     */
    static android.widget.LinearLayout sectionHead(Context c, String title, String hint, TextView status, boolean tablet) {
        android.widget.LinearLayout box = new android.widget.LinearLayout(c);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.LinearLayout row = new android.widget.LinearLayout(c);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(text(c, title, tablet ? 22 : 17, TEXT, true));
        if (status != null) {
            status.setPadding(dp(c, 16), 0, 0, 0);
            status.setMaxLines(1);
            status.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(status, new android.widget.LinearLayout.LayoutParams(0,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        box.addView(row);
        TextView h = text(c, hint, tablet ? 15 : 13, MUTED, false);
        h.setPadding(0, dp(c, 2), 0, dp(c, 4));
        box.addView(h);
        return box;
    }

    /** dünne Trennlinie zwischen zwei Bereichen */
    static android.view.View divider(Context c) {
        android.view.View v = new android.view.View(c);
        v.setBackgroundColor(LINE);
        return v;
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    static void recolor(Button b, int bg) {
        b.setBackground(box(b.getContext(), bg, 0));
    }

    /** Rahmen um einen Teil eines Textes (z. B. die einstellbare Minutenzahl auf einer Taste). */
    static final class BoxSpan extends android.text.style.ReplacementSpan {
        private final int color, stroke, pad;
        BoxSpan(Context c, int color) { this.color = color; stroke = dp(c, 2); pad = dp(c, 6); }
        @Override public int getSize(android.graphics.Paint p, CharSequence t, int s, int e, android.graphics.Paint.FontMetricsInt fm) {
            return Math.round(p.measureText(t, s, e)) + 2 * pad;
        }
        @Override public void draw(android.graphics.Canvas c, CharSequence t, int s, int e, float x, int top, int y, int bottom,
                                   android.graphics.Paint p) {
            float w = p.measureText(t, s, e);
            android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
            android.graphics.RectF r = new android.graphics.RectF(x + stroke, y + fm.ascent + stroke, x + w + 2 * pad - stroke, y + fm.descent - stroke);
            int old = p.getColor();
            android.graphics.Paint.Style st = p.getStyle();
            float sw = p.getStrokeWidth();
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeWidth(stroke);
            p.setColor(color);
            c.drawRoundRect(r, pad, pad, p);
            p.setStyle(st);
            p.setStrokeWidth(sw);
            p.setColor(old);
            c.drawText(t, s, e, x + pad, y, p);
        }
    }
}
