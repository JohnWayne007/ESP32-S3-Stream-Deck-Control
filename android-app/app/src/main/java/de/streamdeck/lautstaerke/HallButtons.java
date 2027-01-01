package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Einstellungen → Bereich „Hallen-TV – Schaltflächen“: alle zehn Schaltflächen der Service-Seite des Hallen-TV
 * (über den PC-Helper ab 2.5), angeordnet wie auf der Webseite. Umschalter zeigen ihren Zustand in Farbe und Worten;
 * Reboot, Restart und Caches löschen fragen vorher nach.
 */
final class HallButtons {
    private static final String[] ID = { "auto-off", "auto-off-60", "sprecher", "musik", "caches",
            "restart-videodj", "restart-desktop", "reboot", "tv-on", "tv-off" };
    private static final String[] NAME = { "Auto Off", "Auto Off 60 sek", "Sprecher", "Musik", "Caches löschen",
            "Restart Videodj", "Restart Desktop", "Reboot", "TV On", "TV Off" };
    private static final boolean[] CONFIRM = { false, false, false, false, true, true, true, true, false, false };
    private static final int TOGGLES = 4;
    private static final String[] ON = { "AKTIV", "AKTIV", "AN", "AN" };
    private static final String[] OFF = { "INAKTIV", "INAKTIV", "AUS", "AUS" };
    private static final String[] ACT_ON = { "→ deaktivieren", "→ deaktivieren", "drücken: aus", "drücken: aus" };
    private static final String[] ACT_OFF = { "→ aktivieren", "→ aktivieren", "drücken: an", "drücken: an" };
    private static final int[] ROWS = { 4, 4, 2 };          // wie auf der Webseite

    private final Activity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final Button[] b = new Button[ID.length];
    private TextView tvState;
    private HelperClient.HallStatus last;
    private int busy = -1;

    HallButtons(Activity a) { this.a = a; }

    /** Baut den Bereich in die Einstellungsspalte. */
    void build(LinearLayout col) {
        tvState = Ui.text(a, "", 14, Ui.MUTED, false);
        tvState.setPadding(0, 0, 0, Ui.dp(a, 6));
        col.addView(tvState);
        int k = 0, gap = Ui.dp(a, 4);
        for (int n : ROWS) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 4; c++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(a, 64), 1);
                lp.setMargins(gap, gap, gap, gap);
                if (c >= n) { row.addView(new View(a), lp); continue; }
                final int i = k++;
                b[i] = Ui.autosize(Ui.button(a, NAME[i], 15, Ui.GREY, Ui.TEXT), 10, 15);
                b[i].setMaxLines(2);
                b[i].setPadding(gap, 0, gap, 0);
                b[i].setOnClickListener(v -> press(i));
                row.addView(b[i], lp);
            }
            col.addView(row);
        }
        Button bRefresh = Ui.button(a, "Stand abfragen", 16, Ui.GREY, Ui.TEXT);
        bRefresh.setOnClickListener(v -> refresh());
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(a, 48));
        rp.topMargin = Ui.dp(a, 8);
        col.addView(bRefresh, rp);
        render();
    }

    void refresh() {
        Prefs p = new Prefs(a);
        if (p.host().isEmpty() || tvState == null) { render(); return; }
        tvState.setText("frage das Hallen-TV über den PC …");
        ex.execute(() -> {
            HelperClient.HallStatus h = HelperClient.hallStatus(p.host(), p.port(), p.key());
            ui.post(() -> { last = h; render(); });
        });
    }

    void destroy() { ex.shutdownNow(); }

    private void press(int i) {
        if (busy >= 0) return;
        if (CONFIRM[i]) {
            new AlertDialog.Builder(a, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle("Hallen-TV: " + NAME[i])
                    .setMessage("„" + NAME[i] + "“ am Hallen-TV wirklich ausführen?")
                    .setPositiveButton("Ausführen", (d, w) -> send(i))
                    .setNegativeButton("Abbrechen", null)
                    .show();
        } else {
            send(i);
        }
    }

    private void send(int i) {
        Prefs p = new Prefs(a);
        if (p.host().isEmpty()) { Toast.makeText(a, "Kein PC gefunden", Toast.LENGTH_SHORT).show(); return; }
        busy = i;
        render();
        ex.execute(() -> {
            HelperClient.HallStatus h;
            if (i == 2 && last != null && last.ok && last.speaker >= 0) {     // Sprecher gezielt umschalten
                h = last.speaker == 1 ? HelperClient.speakerOff(p.host(), p.port(), p.key())
                                      : HelperClient.speakerOn(p.host(), p.port(), p.key());
            } else {
                h = HelperClient.hallPress(p.host(), p.port(), p.key(), ID[i], CONFIRM[i]);
            }
            ui.post(() -> {
                busy = -1;
                if (h.ok) {
                    last = h;
                    Toast.makeText(a, i < TOGGLES ? NAME[i] + ": " + word(i, state(i)) : "„" + NAME[i] + "“ gesendet",
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(a, NAME[i] + ": " + h.error, Toast.LENGTH_LONG).show();
                }
                render();
            });
        });
    }

    private int state(int i) {
        if (last == null || !last.ok) return -1;
        return i == 2 ? last.speaker : last.toggle(ID[i]);
    }

    private static String word(int i, int st) {
        return st == 1 ? ON[i] + " (grün)" : st == 0 ? OFF[i] + " (rot)" : "Zustand unbekannt";
    }

    private void render() {
        if (tvState == null) return;
        boolean ok = last != null && last.ok;
        if (last == null) tvState.setText("Stand noch nicht abgefragt.");
        else if (!ok) tvState.setText(last.error);
        else tvState.setText("Verbunden. Farbe wie auf der Webseite: grün = an, rot = aus.");
        tvState.setTextColor(last != null && !ok ? Ui.BAD : Ui.MUTED);
        for (int i = 0; i < b.length; i++) {
            if (b[i] == null) continue;
            int bg = Ui.GREY, fg = Ui.TEXT;
            String label = NAME[i];
            if (busy == i) { bg = Ui.YELLOW; fg = Ui.DARK; label = NAME[i] + "\nsendet …"; }
            else if (i < TOGGLES) {
                int st = state(i);
                if (st == 1) { bg = Ui.GREEN; label = NAME[i] + ": " + ON[i] + "\n" + ACT_ON[i]; }
                else if (st == 0) { bg = Ui.RED; label = NAME[i] + ": " + OFF[i] + "\n" + ACT_OFF[i]; }
            } else if (CONFIRM[i]) {
                bg = Ui.BLUE; label = NAME[i] + " …";
            } else {
                bg = Ui.BLUE;
            }
            b[i].setText(label);
            b[i].setTextColor(fg);
            b[i].setBackground(Ui.box(a, bg, 0));
            b[i].setEnabled(busy < 0 && ok);
            b[i].setAlpha(busy < 0 && ok || busy == i ? 1f : 0.45f);
        }
    }
}
