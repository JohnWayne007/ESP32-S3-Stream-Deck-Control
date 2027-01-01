package de.streamdeck.lautstaerke;

import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.widget.RemoteViews;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Startbildschirm-Widget: ab 6.3 nur noch das Bild der Hallenanzeige mit „Hier geht's zur Hallenanzeige!“ –
 * ein Tippen öffnet die App. (Lautstärke und Spielstart gibt es nur noch in der App.)
 */
public class VolumeWidget extends AppWidgetProvider {

    static final String A_CMD = "de.streamdeck.lautstaerke.W_CMD";
    static final String A_GAME = "de.streamdeck.lautstaerke.W_GAME";
    static final String A_REFRESH = "de.streamdeck.lautstaerke.W_REFRESH";
    static final String X_CMD = "cmd", X_IDX = "idx";
    static final int[] GAME_MIN = { 15, 20, 25, 30 };
    static final int JOB_ID = 4711;
    private static final int DIM = 0x66E6EDF3;
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());

    private static final int[] G_IDS = { R.id.w_g0, R.id.w_g1, R.id.w_g2, R.id.w_g3 };

    // ---------------------------------------------------------------- Ereignisse

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        renderAll(c);
        refreshAsync(this, c);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle opts) {
        m.updateAppWidget(id, build(c, m, id, WidgetState.load(c)));
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        super.onReceive(c, intent);
        String a = intent.getAction();
        if (A_CMD.equals(a)) {
            final String cmd = intent.getStringExtra(X_CMD);
            if (cmd == null) return;
            async(this, () -> {
                Prefs p = new Prefs(c);
                if (p.host().isEmpty()) return;
                WidgetState w = WidgetState.load(c);
                w.apply(HelperClient.send(p.host(), p.port(), p.key(), cmd, 1500, 2500));
                w.save(c);
                renderAll(c);
            });
        } else if (A_REFRESH.equals(a)) {
            refreshAsync(this, c);
        } else if (A_GAME.equals(a)) {
            onGame(c, intent.getIntExtra(X_IDX, -1));
        }
    }

    private void onGame(Context c, int idx) {
        if (idx < 0 || idx >= GAME_MIN.length) return;
        Prefs p = new Prefs(c);
        if (p.host().isEmpty()) return;
        WidgetState w = WidgetState.load(c);
        long now = System.currentTimeMillis();
        int phase = w.effectivePhase(now);
        if (phase == WidgetState.G_BUSY) return;                        // läuft schon
        boolean armed = phase == WidgetState.G_ARMED && w.gIdx == idx;
        if (p.widgetConfirm() && !armed) {                              // erstes Tippen: scharf schalten
            w.setGame(WidgetState.G_ARMED, idx, "");
            w.save(c);
            renderAll(c);
            // Nach Ablauf wieder die normale Taste zeigen. Nicht mit goAsync() warten: Android stellt
            // weitere Widget-Klicks hinten an, solange ein Empfänger noch läuft – das zweite Tippen
            // käme dann erst nach Ablauf an und würde nur erneut „scharf schalten“.
            final Context app = c.getApplicationContext();
            MAIN.postDelayed(() -> renderAll(app), WidgetState.ARM_MS + 200);
            return;
        }
        w.setGame(WidgetState.G_BUSY, idx, "Auftrag wird gesendet …");
        w.save(c);
        renderAll(c);
        final int min = GAME_MIN[idx];
        async(this, () -> {
            HelperClient.Result r = HelperClient.startGame(p.host(), p.port(), p.key(), min);
            WidgetState s = WidgetState.load(c);
            if (!r.ok) {
                s.setGame(WidgetState.G_ERROR, idx, r.isHelper ? HelperClient.explain(r) : r.error);
                s.save(c);
                renderAll(c);
                return;
            }
            s.gMsg = "ScoreIn startet …";
            s.save(c);
            renderAll(c);
            scheduleGameJob(c);
        });
    }

    // ---------------------------------------------------------------- Hilfen

    static void scheduleGameJob(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js == null) return;
        ComponentName cn = new ComponentName(c, GameJob.class);
        int res = JobScheduler.RESULT_FAILURE;
        if (Build.VERSION.SDK_INT >= 31) {
            try { res = js.schedule(new JobInfo.Builder(JOB_ID, cn).setExpedited(true).build()); }
            catch (Exception ignored) { }
        }
        if (res != JobScheduler.RESULT_SUCCESS) {
            try { js.schedule(new JobInfo.Builder(JOB_ID, cn).setOverrideDeadline(0).build()); }
            catch (Exception ignored) { }
        }
    }

    private static void refreshAsync(BroadcastReceiver br, Context c) {
        async(br, () -> {
            Prefs p = new Prefs(c);
            if (p.host().isEmpty()) { renderAll(c); return; }
            WidgetState w = WidgetState.load(c);
            w.apply(HelperClient.send(p.host(), p.port(), p.key(), "status", 1500, 2000));
            w.save(c);
            renderAll(c);
        });
    }

    private static void async(BroadcastReceiver br, Runnable r) {
        final BroadcastReceiver.PendingResult pr = br.goAsync();
        new Thread(() -> {
            try { r.run(); } catch (Exception ignored) { } finally { pr.finish(); }
        }, "widget").start();
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    static boolean hasWidgets(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        return m != null && m.getAppWidgetIds(new ComponentName(c, VolumeWidget.class)).length > 0;
    }

    /** Alle Widgets neu zeichnen. */
    static void renderAll(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        if (m == null) return;
        int[] ids = m.getAppWidgetIds(new ComponentName(c, VolumeWidget.class));
        if (ids.length == 0) return;
        WidgetState w = WidgetState.load(c);
        for (int id : ids) m.updateAppWidget(id, build(c, m, id, w));
    }

    private static PendingIntent bc(Context c, int req, Intent i) {
        i.setClass(c, VolumeWidget.class);
        return PendingIntent.getBroadcast(c, req, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Höhe des Widgets in dp (je nach Ausrichtung), 0 = unbekannt. */
    private static int heightDp(Context c, AppWidgetManager m, int id) {
        Bundle o = m.getAppWidgetOptions(id);
        if (o == null) return 0;
        boolean land = c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        return o.getInt(land ? AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT : AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
    }

    /** Ab 6.3: nur das Bild der Hallenanzeige; ein Tippen öffnet die App (kein Spielstart mehr aus dem Widget). */
    static RemoteViews build(Context c, AppWidgetManager m, int id, WidgetState w) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_hall);
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.w_hall, PendingIntent.getActivity(c, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return v;
    }

    /** bis 6.2: Lautstärke und Spielstart (nicht mehr benutzt) */
    static RemoteViews buildVolume(Context c, AppWidgetManager m, int id, WidgetState w) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_volume);
        Prefs p = new Prefs(c);
        long now = System.currentTimeMillis();
        int h = heightDp(c, m, id);
        boolean games = h == 0 || h >= 150;
        v.setViewVisibility(R.id.w_games_title, games ? View.VISIBLE : View.GONE);
        v.setViewVisibility(R.id.w_games, games ? View.VISIBLE : View.GONE);

        // Kopf / Status
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.w_head, PendingIntent.getActivity(c, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        v.setOnClickPendingIntent(R.id.w_vol, bc(c, 5, new Intent(A_REFRESH)));
        String status;
        int statusColor = Ui.MUTED;
        boolean usable = !p.host().isEmpty() && w.ok;
        if (p.host().isEmpty()) {
            status = "App öffnen und einrichten";
            statusColor = Ui.ACCENT;
        } else if (!w.ok) {
            status = w.error.isEmpty() ? "Antippen zum Aktualisieren" : w.error;
            statusColor = Ui.BAD;
        } else {
            status = "PC " + p.host() + " · " + new SimpleDateFormat("HH:mm", Locale.GERMANY).format(new Date(w.time));
        }
        int gp = w.effectivePhase(now);
        if (games && (gp == WidgetState.G_BUSY || gp == WidgetState.G_ERROR || gp == WidgetState.G_DONE) && !w.gMsg.isEmpty()) {
            status = w.gMsg;
            statusColor = gp == WidgetState.G_ERROR ? Ui.BAD : gp == WidgetState.G_DONE ? Ui.OK : Ui.YELLOW;
        }
        v.setTextViewText(R.id.w_status, status);
        v.setTextColor(R.id.w_status, statusColor);
        v.setTextViewText(R.id.w_vol, w.ok && w.volume >= 0 ? w.volume + " %" : "– %");
        v.setTextColor(R.id.w_vol, !w.ok ? Ui.MUTED : w.muted ? Ui.BAD : Ui.TEXT);

        // Lautstärke-Tasten
        v.setTextViewText(R.id.w_mute, w.ok && w.muted ? "Ton an" : "Mute");
        v.setInt(R.id.w_mute, "setBackgroundResource", w.ok && w.muted ? R.drawable.wbtn_red : R.drawable.wbtn_blue);
        int[] vb = { R.id.w_mute, R.id.w_down, R.id.w_up, R.id.w_max };
        String[] cmds = { "mute", "down", "up", "max" };
        for (int i = 0; i < vb.length; i++) {
            v.setOnClickPendingIntent(vb[i], bc(c, 1 + i, new Intent(A_CMD).putExtra(X_CMD, cmds[i])));
            v.setTextColor(vb[i], usable ? Ui.TEXT : DIM);
        }

        // Spielstart
        for (int i = 0; i < GAME_MIN.length; i++) {
            String label = "2×" + GAME_MIN[i];
            int bg = R.drawable.wbtn_teal, fg = Ui.TEXT;
            if (!usable) fg = DIM;
            if (i == w.gIdx && gp == WidgetState.G_ARMED) {
                bg = R.drawable.wbtn_orange; fg = Ui.DARK; label = "nochmal\ntippen";
            } else if (i == w.gIdx && gp == WidgetState.G_BUSY) {
                bg = R.drawable.wbtn_yellow; fg = Ui.DARK;
                label = "startet\n" + Math.max(0, (now - w.gStart) / 1000) + " s";
            } else if (i == w.gIdx && gp == WidgetState.G_DONE) {
                bg = R.drawable.wbtn_green; label = "✓ " + label;
            } else if (i == w.gIdx && gp == WidgetState.G_ERROR) {
                bg = R.drawable.wbtn_red; label = "✗ Fehler";
            } else if (gp == WidgetState.G_BUSY) {
                bg = R.drawable.wbtn_grey; fg = DIM;
            }
            v.setTextViewText(G_IDS[i], label);
            v.setTextColor(G_IDS[i], fg);
            v.setInt(G_IDS[i], "setBackgroundResource", bg);
            v.setOnClickPendingIntent(G_IDS[i], bc(c, 10 + i, new Intent(A_GAME).putExtra(X_IDX, i)));
        }
        return v;
    }
}
