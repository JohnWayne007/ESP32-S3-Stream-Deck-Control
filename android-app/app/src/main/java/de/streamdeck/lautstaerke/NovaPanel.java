package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bereich „LED-Wand (Novastar)“ auf der Seite „Lautstärke“: aktives Preset anzeigen und per Taste umschalten.
 *
 * Das aktive Preset wird am Gerät gelesen. Ob das Gerät dabei den richtigen Wert liefert, prüft die App beim
 * ersten Umschalten: Stimmt der gelesene Wert danach nicht, zeigt sie stattdessen das zuletzt von der App
 * geladene Preset an.
 */
final class NovaPanel {
    private static final int POLL_MS = 5000;
    private static final int PER_ROW = 5;

    private final Activity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private Prefs prefs;

    private LinearLayout box, grid;
    private TextView tvState;
    private Button[] btns = new Button[0];
    private boolean tablet, shown;

    /** null = noch nicht geprüft, true = Lesen stimmt, false = Lesen unzuverlässig */
    private Boolean readTrusted;
    private boolean reachable;
    private int deviceActive;          // gelesen, 0 = unbekannt
    private int loading;               // gerade umschaltend (1–10), 0 = nichts
    private String lastError = "";

    NovaPanel(Activity a) {
        this.a = a;
        this.prefs = new Prefs(a);
    }

    View build(boolean tablet) {
        this.tablet = tablet;
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = Ui.text(a, "LED-Wand (Novastar)", tablet ? 20 : 16, Ui.MUTED, true);
        head.addView(title);
        tvState = Ui.text(a, "", tablet ? 18 : 14, Ui.MUTED, false);
        tvState.setPadding(Ui.dp(a, 16), 0, 0, 0);
        tvState.setMaxLines(1);
        tvState.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(tvState, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        box.addView(head);
        grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        box.addView(grid);
        configure();
        return box;
    }

    /** Einstellungen (neu) übernehmen: Tasten aufbauen, Bereich ein-/ausblenden. */
    void configure() {
        prefs = new Prefs(a);
        if (box == null) return;
        box.setVisibility(prefs.novaOn() ? View.VISIBLE : View.GONE);
        grid.removeAllViews();
        int count = Math.max(1, Math.min(Novastar.MAX_PRESETS, prefs.novaCount()));
        btns = new Button[count];
        int gap = Ui.dp(a, tablet ? 6 : 4);
        int h = Ui.dp(a, tablet ? 64 : 48);
        int perRow = count <= 6 ? count : PER_ROW;
        LinearLayout row = null;
        for (int i = 0; i < count; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h + 2 * gap));
            }
            final int nr = i + 1;
            Button b = Ui.autosize(Ui.button(a, label(nr), tablet ? 22 : 16, Ui.GREY, Ui.TEXT), 11, tablet ? 22 : 16);
            b.setMaxLines(2);
            b.setPadding(gap, 0, gap, 0);
            b.setOnClickListener(v -> load(nr));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(gap, gap, gap, gap);
            row.addView(b, lp);
            btns[i] = b;
        }
        // letzte Reihe auffüllen, damit alle Tasten gleich breit sind
        int rest = count % perRow;
        if (rest != 0) for (int i = rest; i < perRow; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(gap, gap, gap, gap);
            row.addView(new View(a), lp);
        }
        readTrusted = null;
        deviceActive = 0;
        render();
        if (shown) { ui.removeCallbacks(poller); ui.post(poller); }
    }

    private String label(int nr) {
        String n = prefs.novaName(nr);
        return n.equals("Preset " + nr) ? n : nr + " · " + n;
    }

    /** Seite „Lautstärke“ sichtbar: regelmäßig lesen. */
    void show() {
        shown = true;
        ui.removeCallbacks(poller);
        if (prefs.novaOn()) ui.post(poller);
    }

    void hide() {
        shown = false;
        ui.removeCallbacks(poller);
    }

    void destroy() {
        hide();
        ex.shutdownNow();
    }

    private final Runnable poller = new Runnable() {
        @Override public void run() {
            if (!shown || !prefs.novaOn()) return;
            if (loading == 0 && busy.compareAndSet(false, true)) {
                final String host = prefs.novaHost();
                final int port = prefs.novaPort();
                ex.execute(() -> {
                    Novastar.Result ping = Novastar.ping(host, port);
                    int act = ping.ok && !Boolean.FALSE.equals(readTrusted) ? Novastar.readPreset(host, port) : 0;
                    busy.set(false);
                    ui.post(() -> {
                        reachable = ping.ok;
                        lastError = ping.error;
                        deviceActive = act;
                        render();
                    });
                });
            }
            ui.postDelayed(this, POLL_MS);
        }
    };

    private void load(int nr) {
        if (loading != 0) return;
        loading = nr;
        render();
        final String host = prefs.novaHost();
        final int port = prefs.novaPort();
        ex.execute(() -> {
            Novastar.Result r = Novastar.loadPreset(host, port, nr);
            int back = 0;
            if (r.ok) {
                try { Thread.sleep(800); } catch (InterruptedException ignored) { }
                back = Novastar.readPreset(host, port);
            }
            final int readBack = back;
            ui.post(() -> {
                loading = 0;
                reachable = r.ok || !r.error.equals("nicht erreichbar");
                if (r.ok) {
                    prefs.setNovaLast(nr);
                    if (readTrusted == null) readTrusted = readBack == nr;   // erstes Umschalten entscheidet
                    else if (Boolean.TRUE.equals(readTrusted) && readBack != nr) readTrusted = false;
                    deviceActive = Boolean.TRUE.equals(readTrusted) ? readBack : 0;
                    lastError = "";
                } else {
                    lastError = r.error;
                    android.widget.Toast.makeText(a, prefs.novaName(nr) + " nicht geladen: " + r.error,
                            android.widget.Toast.LENGTH_LONG).show();
                }
                render();
            });
        });
    }

    /** Welches Preset gilt als aktiv (0 = unbekannt), und woher stammt die Angabe. */
    private int active() {
        if (Boolean.TRUE.equals(readTrusted) && deviceActive > 0) return deviceActive;
        if (readTrusted == null && deviceActive > 0) return deviceActive;
        return prefs.novaLast();
    }

    private void render() {
        if (tvState == null) return;
        int act = active();
        boolean fromDevice = deviceActive > 0 && !Boolean.FALSE.equals(readTrusted);
        String hp = prefs.novaHost() + ":" + prefs.novaPort();
        if (loading != 0) {
            tvState.setText("lade " + prefs.novaName(loading) + " …");
            tvState.setTextColor(Ui.ACCENT);
        } else if (prefs.novaHost().isEmpty()) {
            tvState.setText("Adresse fehlt – in den Einstellungen eintragen");
            tvState.setTextColor(Ui.BAD);
        } else if (!reachable) {
            tvState.setText("nicht erreichbar (" + hp + ")" + (act > 0 ? " · zuletzt: " + prefs.novaName(act) : ""));
            tvState.setTextColor(Ui.BAD);
        } else if (act > 0) {
            tvState.setText("aktiv: " + prefs.novaName(act) + (fromDevice ? "" : " (zuletzt von der App geladen)"));
            tvState.setTextColor(fromDevice ? Ui.OK : Ui.TEXT);
        } else {
            tvState.setText("verbunden · aktives Preset unbekannt");
            tvState.setTextColor(Ui.TEXT);
        }
        for (int i = 0; i < btns.length; i++) {
            int nr = i + 1;
            boolean on = nr == (loading != 0 ? loading : act);
            btns[i].setBackground(on ? Ui.box(a, Ui.ACCENT, 0) : Ui.box(a, Ui.GREY, Ui.MUTED));
            btns[i].setTextColor(on ? Ui.BG : Ui.TEXT);
            btns[i].setEnabled(loading == 0);
        }
    }
}
