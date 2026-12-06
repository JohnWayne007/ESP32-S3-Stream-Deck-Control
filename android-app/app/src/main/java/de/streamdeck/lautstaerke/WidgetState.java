package de.streamdeck.lautstaerke;

import android.content.Context;
import android.content.SharedPreferences;

/** Was das Widget anzeigt (wird von Widget, Hintergrund-Job und App gemeinsam gepflegt). */
final class WidgetState {
    static final int G_IDLE = 0, G_ARMED = 1, G_BUSY = 2, G_DONE = 3, G_ERROR = 4;
    static final long ARM_MS = 5000, RESULT_MS = 30000, GAME_TIMEOUT_MS = 150000;

    boolean ok;
    int volume = -1;
    boolean muted;
    String error = "";
    long time;            // letzte Abfrage

    int gPhase;
    int gIdx = -1;
    String gMsg = "";
    long gTime;           // Zeitpunkt des Phasenwechsels
    long gStart;          // Start des laufenden Auftrags

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("widget", Context.MODE_PRIVATE);
    }

    static synchronized WidgetState load(Context c) {
        SharedPreferences s = sp(c);
        WidgetState w = new WidgetState();
        w.ok = s.getBoolean("ok", false);
        w.volume = s.getInt("vol", -1);
        w.muted = s.getBoolean("muted", false);
        w.error = s.getString("err", "");
        w.time = s.getLong("t", 0);
        w.gPhase = s.getInt("gp", G_IDLE);
        w.gIdx = s.getInt("gi", -1);
        w.gMsg = s.getString("gm", "");
        w.gTime = s.getLong("gt", 0);
        w.gStart = s.getLong("gs", 0);
        return w;
    }

    synchronized void save(Context c) {
        sp(c).edit()
                .putBoolean("ok", ok).putInt("vol", volume).putBoolean("muted", muted)
                .putString("err", error).putLong("t", time)
                .putInt("gp", gPhase).putInt("gi", gIdx).putString("gm", gMsg)
                .putLong("gt", gTime).putLong("gs", gStart)
                .commit();
    }

    /** Ergebnis einer Helper-Anfrage übernehmen; true wenn sich die Anzeige ändert. */
    boolean apply(HelperClient.Result r) {
        boolean changed = r.ok != ok || (r.ok && (r.volume != volume || r.muted != muted))
                || (!r.ok && !error.equals(r.isHelper ? HelperClient.explain(r) : r.error));
        ok = r.ok;
        if (r.ok) {
            volume = r.volume;
            muted = r.muted;
            error = "";
        } else {
            error = r.isHelper ? HelperClient.explain(r) : r.error;
        }
        time = System.currentTimeMillis();
        return changed;
    }

    void setGame(int phase, int idx, String msg) {
        gPhase = phase;
        gIdx = idx;
        gMsg = msg;
        gTime = System.currentTimeMillis();
        if (phase == G_BUSY) gStart = gTime;
    }

    /** Phase unter Berücksichtigung abgelaufener Zeiten. */
    int effectivePhase(long now) {
        if (gPhase == G_ARMED && now - gTime > ARM_MS) return G_IDLE;
        if ((gPhase == G_DONE || gPhase == G_ERROR) && now - gTime > RESULT_MS) return G_IDLE;
        if (gPhase == G_BUSY && now - gStart > GAME_TIMEOUT_MS + 30000) return G_IDLE;
        return gPhase;
    }
}
