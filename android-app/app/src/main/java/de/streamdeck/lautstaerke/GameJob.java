package de.streamdeck.lautstaerke;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;

/**
 * Verfolgt im Hintergrund einen vom Widget ausgelösten ScoreIn-Start
 * (fragt den Helper jede Sekunde, bis zu 150 s) und aktualisiert dabei das Widget.
 */
public class GameJob extends JobService {

    private volatile boolean stopped;

    @Override
    public boolean onStartJob(JobParameters params) {
        stopped = false;
        new Thread(() -> {
            try { follow(getApplicationContext()); } catch (Exception ignored) { }
            jobFinished(params, false);
        }, "spielstart").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        return false;
    }

    private void follow(Context c) {
        Prefs p = new Prefs(c);
        VolumeWidget.sleep(1500);
        while (!stopped) {
            WidgetState w = WidgetState.load(c);
            if (w.gPhase != WidgetState.G_BUSY) return;
            long el = System.currentTimeMillis() - w.gStart;
            if (el > WidgetState.GAME_TIMEOUT_MS) {
                w.setGame(WidgetState.G_ERROR, w.gIdx, "keine Rückmeldung vom Helper (Zeitüberschreitung)");
                w.save(c);
                break;
            }
            HelperClient.ScoreInStatus st = HelperClient.scoreInStatus(p.host(), p.port(), p.key());
            w = WidgetState.load(c);
            if (w.gPhase != WidgetState.G_BUSY) return;
            if (st.ok && !st.busy) {
                boolean ok = st.lastOk;
                String msg = st.last.isEmpty() ? (ok ? "gestartet" : "fehlgeschlagen") : st.last;
                w.setGame(ok ? WidgetState.G_DONE : WidgetState.G_ERROR, w.gIdx,
                        ok ? "✓ " + msg + " – Taste 8 drücken" : "✗ " + msg);
                w.save(c);
                break;
            }
            w.gMsg = "ScoreIn startet … " + el / 1000 + " s";
            w.save(c);
            VolumeWidget.renderAll(c);
            VolumeWidget.sleep(1000);
        }
        VolumeWidget.renderAll(c);
        // Ergebnis eine Weile zeigen, dann wieder normale Tasten
        long left = WidgetState.RESULT_MS + 500;
        while (!stopped && left > 0) { VolumeWidget.sleep(1000); left -= 1000; }
        VolumeWidget.renderAll(c);
    }
}
