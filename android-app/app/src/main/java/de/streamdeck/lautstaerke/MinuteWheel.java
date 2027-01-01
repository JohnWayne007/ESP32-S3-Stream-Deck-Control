package de.streamdeck.lautstaerke;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * Rändelrad wie die Leuchtweitenregelung im Auto: ein im Display versenktes Rädchen, das man mit dem Finger
 * nach rechts (mehr) oder links (weniger) dreht. Jede Raste = 1 Minute (1–99), mit leichtem Ticken.
 * Die Zahl steht nur auf der Taste „2 × N“. Kurz antippen öffnet die Auswahlliste.
 */
final class MinuteWheel extends View {
    interface Listener {
        void changed(int value);      // beim Drehen (jede Raste)
        void released(int value);     // Finger losgelassen – Wert übernehmen
        void tapped();                // kurz angetippt
    }

    private int value = 25;
    private Listener listener;
    private final float step;         // Fingerweg je Minute
    private float lastX, downX, lastXDraw, phase;
    private boolean dragging;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    MinuteWheel(Context c) {
        super(c);
        step = Ui.dp(c, 14);
        setClickable(true);
        setContentDescription("Drehrad für die Minuten je Halbzeit");
    }

    void setListener(Listener l) { listener = l; }

    void setValue(int v) {
        v = Math.max(1, Math.min(99, v));
        if (v != value && !dragging) { value = v; invalidate(); }
    }

    int value() { return value; }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = downX = lastXDraw = e.getX();
                dragging = false;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getX() - lastX;                      // nach rechts = mehr
                if (!dragging && Math.abs(e.getX() - downX) > step / 3) dragging = true;
                if (!dragging) return true;
                phase += e.getX() - lastXDraw;                    // Riffeln laufen mit dem Finger mit
                lastXDraw = e.getX();
                int n = (int) (dx / step);
                if (n != 0) {
                    int nv = Math.max(1, Math.min(99, value + n));
                    lastX += n * step;
                    if (nv != value) {
                        value = nv;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                        if (listener != null) listener.changed(value);
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (dragging) { if (listener != null) listener.released(value); }
                else if (listener != null) { playSoundEffect(android.view.SoundEffectConstants.CLICK); listener.tapped(); }
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging && listener != null) listener.released(value);
                dragging = false;
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), d = getResources().getDisplayMetrics().density;
        float rad = 14 * d;
        // Taste (Hintergrund wie die anderen Spielzeit-Tasten)
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.TEAL);
        r.set(0, 0, w, h);
        c.drawRoundRect(r, rad, rad, p);

        // Schlitz im Display (versenkt), waagerecht
        float side = Math.min(w * 0.14f, 44 * d);                  // Platz für – und +
        float sx = side, sw = w - 2 * side, sh = Math.min(h * 0.56f, 90 * d), sy = (h - sh) / 2;
        r.set(sx, sy, sx + sw, sy + sh);
        p.setColor(0xFF050A0E);
        c.drawRoundRect(r, 8 * d, 8 * d, p);
        p.setShader(new LinearGradient(sx, 0, sx + sw, 0, new int[] { 0xCC000000, 0x00000000, 0x00000000, 0xCC000000 },
                new float[] { 0f, 0.15f, 0.85f, 1f }, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 8 * d, 8 * d, p);

        // Rad (Zylinder, Achse senkrecht): Licht in der Mitte, zu den Seiten dunkel
        float wx = sx + 3 * d, ww = sw - 6 * d, wy = sy + 5 * d, wh = sh - 10 * d;
        r.set(wx, wy, wx + ww, wy + wh);
        p.setShader(new LinearGradient(wx, 0, wx + ww, 0, new int[] { 0xFF0C0F13, 0xFF3A424C, 0xFF5B6570, 0xFF3A424C, 0xFF0C0F13 },
                new float[] { 0f, 0.3f, 0.5f, 0.7f, 1f }, Shader.TileMode.CLAMP));
        c.drawRoundRect(r, 4 * d, 4 * d, p);
        p.setShader(null);

        // Riffeln: senkrechte Rillen, zum Rand hin perspektivisch enger
        float cx = wx + ww / 2, R = ww / 2;
        int ribs = 24;
        double spacing = Math.PI / ribs;
        double off = (phase / R) % spacing;
        p.setStrokeWidth(Math.max(1.5f, 2.2f * d));
        for (int i = -ribs; i <= ribs; i++) {
            double th = i * spacing + off;
            if (th <= -Math.PI / 2 + 0.05 || th >= Math.PI / 2 - 0.05) continue;
            float x = cx + (float) (R * Math.sin(th));
            int a = (int) (40 + 190 * Math.cos(th));
            p.setColor((a << 24) | 0x00C9D1D9);
            c.drawLine(x, wy + 2 * d, x, wy + wh - 2 * d, p);
            p.setColor(((a / 2) << 24));                      // dunkle Kante daneben
            c.drawLine(x + 1.6f * d, wy + 2 * d, x + 1.6f * d, wy + wh - 2 * d, p);
        }
        // orange Marke oben und unten in der Mitte
        p.setColor(Ui.ACCENT);
        p.setStrokeWidth(3 * d);
        c.drawLine(cx, sy - 7 * d, cx, sy - 1 * d, p);
        c.drawLine(cx, sy + sh + 1 * d, cx, sy + sh + 7 * d, p);

        // nur – und + als Richtungshinweis
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.CENTER);
        p.setColor(Ui.TEXT);
        p.setTextSize(Math.min(side * 0.8f, 34 * d));
        float ty = h / 2 + p.getTextSize() * 0.35f;
        c.drawText("–", side / 2, ty, p);
        c.drawText("+", w - side / 2, ty, p);
    }
}
