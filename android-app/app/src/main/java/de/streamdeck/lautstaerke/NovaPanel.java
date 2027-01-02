package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bereich „LED-Wand (Novastar)“ auf der Seite „Bild & Ton“: zeigt genau die Presets, die es auf dem VX400 gibt,
 * mit ihren Namen, markiert das laufende und lädt ein Preset per Taste.
 * Ist der VX400 nicht erreichbar, bleiben die zuletzt gelesenen Presets grau stehen.
 * Dazu kommt die Taste der LED-Wand (ab Helper 3.1): An → Aus (schwarz) → Auto (N Min.) → An. „Auto“ gibt es nur,
 * wenn im PC-Helper „automatisch schwarz“ aktiviert ist; dann zeigt die Taste die dort eingestellte Zeit in Klammern.
 * Mit älterem Helper bleibt es die Taste „Schwarz“ (abblenden / wieder hell).
 * Ab 5.13 läuft alles über den PC-Helper (ab 2.7): Er kennt die Adresse des VX400 und steuert ihn.
 */
final class NovaPanel {
    private static final int POLL_MS = 5000;
    private static final int PER_ROW = 4;

    private final Activity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private Prefs prefs;

    private LinearLayout box, grid;
    private TextView tvState;
    private boolean tablet, shown;

    private List<Novastar.Preset> presets = new ArrayList<>();
    private String shownKey = null;    // welche Tasten gerade aufgebaut sind
    private final List<Button> btns = new ArrayList<>();
    private boolean reachable, everRead;
    private String lastError = "";
    private String loadingGuid = null;
    private String host = "";            // IP des VX400 laut Helper
    private boolean configured = true;
    private int black = -1;               // LED-Wand schwarz: 1 ja, 0 nein, -1 unbekannt
    private boolean blackBusy;
    private Button bBlack;
    private String mode = "";             // Helper ab 3.1: "on", "off", "auto"; "" = älterer Helper
    private boolean autoAvail;
    private int autoMin;

    NovaPanel(Activity a) {
        this.a = a;
        this.prefs = new Prefs(a);
        presets = fromCache(prefs.novaCache());
    }

    View build(boolean tablet) {
        this.tablet = tablet;
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        tvState = Ui.text(a, "", tablet ? 18 : 14, Ui.MUTED, false);
        box.addView(Ui.sectionHead(a, "LED-Wand", "Steuerung der Eingänge der großen Anzeige (Novastar VX400).",
                tvState, tablet));
        grid = new LinearLayout(a);
        grid.setOrientation(LinearLayout.VERTICAL);
        box.addView(grid);
        shownKey = null;
        configure();
        return box;
    }

    /** Einstellungen (neu) übernehmen. */
    void configure() {
        prefs = new Prefs(a);
        if (box == null) return;
        box.setVisibility(prefs.novaOn() ? View.VISIBLE : View.GONE);
        render();
        if (shown) { ui.removeCallbacks(poller); ui.post(poller); }
    }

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
            refresh();
            ui.postDelayed(this, POLL_MS);
        }
    };

    private void refresh() {
        if (loadingGuid != null || blackBusy || !busy.compareAndSet(false, true)) return;
        final String h = prefs.host(), k = prefs.key();
        final int pt = prefs.port();
        ex.execute(() -> {
            Novastar.Result r = HelperClient.novaStatus(h, pt, k);
            busy.set(false);
            ui.post(() -> take(r));
        });
    }

    private void take(Novastar.Result r) {
        reachable = r.ok;
        lastError = r.error;
        if (!r.host.isEmpty()) host = r.host;
        configured = r.configured || r.ok;
        if (r.ok) {
            everRead = true;
            presets = r.presets;
            black = r.black;
            mode = r.mode;
            autoAvail = r.autoAvail;
            autoMin = r.autoMin;
            prefs.setNovaCache(toCache(presets));
        } else {
            for (Novastar.Preset p : presets) p.active = false;   // unbekannt
        }
        render();
    }

    private void toggleBlack() {
        if (blackBusy || loadingGuid != null || !reachable) return;
        final boolean on = black != 1;
        final boolean modes = !mode.isEmpty();          // Helper ab 3.1: An → Aus → Auto → An
        blackBusy = true;
        render();
        final String h = prefs.host(), k = prefs.key();
        final int pt = prefs.port();
        ex.execute(() -> {
            Novastar.Result r = modes ? HelperClient.novaMode(h, pt, k, "next") : HelperClient.novaBlack(h, pt, k, on);
            ui.post(() -> {
                blackBusy = false;
                if (r.ok) take(r);
                else {
                    Toast.makeText(a, (modes ? "Umschalten" : on ? "Schwarz" : "Wieder hell") + " nicht möglich: " + r.error, Toast.LENGTH_LONG).show();
                    render();
                }
            });
        });
    }

    private void load(Novastar.Preset p) {
        if (loadingGuid != null || blackBusy || !reachable) return;
        loadingGuid = p.guid;
        render();
        final String h = prefs.host(), k = prefs.key();
        final int pt = prefs.port();
        ex.execute(() -> {
            Novastar.Result r = HelperClient.novaPreset(h, pt, k, p.serial);
            Novastar.Result after = r.ok ? r : null;
            ui.post(() -> {
                loadingGuid = null;
                if (!r.ok) Toast.makeText(a, "„" + p.name + "“ nicht geladen: " + r.error, Toast.LENGTH_LONG).show();
                if (after != null) take(after); else render();
            });
        });
    }

    private void render() {
        if (tvState == null) return;
        Novastar.Preset act = null;
        for (Novastar.Preset p : presets) if (p.active) act = p;
        if (!configured) {
            setState("Adresse des VX400 fehlt – in den Einstellungen (wird im PC-Helper gespeichert)", Ui.BAD);
        } else if (loadingGuid != null) {
            setState("lade " + nameOf(loadingGuid) + " …", Ui.ACCENT);
        } else if (blackBusy) {
            setState(!mode.isEmpty() ? "LED-Wand wird umgeschaltet …" : black == 1 ? "LED-Wand wird wieder hell …" : "LED-Wand wird schwarz …", Ui.ACCENT);
        } else if (reachable && black == 1) {
            setState("LED-Wand ist SCHWARZ" + (act != null ? " · Preset: " + act.name : ""), Ui.BAD);
        } else if (!reachable) {
            if (lastError.isEmpty() && !everRead) setState("frage den PC-Helper …", Ui.MUTED);
            else if (shortErr().contains("nicht erreichbar")) setState(shortErr(), Ui.BAD);
            else setState("nicht erreichbar" + (host.isEmpty() ? "" : " (" + host + ")") + " – " + shortErr(), Ui.BAD);
        } else if (presets.isEmpty()) {
            setState("keine Presets auf dem VX400 gespeichert", Ui.TEXT);
        } else if (act != null) {
            setState("aktiv: " + act.name + ("auto".equals(mode) ? " · Auto: schwarz nach " + autoMin + " Min. ohne Tablet/ESP" : ""), Ui.OK);
        } else {
            setState("verbunden · kein Preset aktiv", Ui.TEXT);
        }

        // Tasten nur neu aufbauen, wenn sich Presets oder Namen geändert haben
        StringBuilder key = new StringBuilder(everRead ? "R" : "-");
        for (Novastar.Preset p : presets) key.append(p.guid).append('|').append(p.name).append('\n');
        if (!key.toString().equals(shownKey)) {
            shownKey = key.toString();
            buildButtons();
        }
        for (int i = 0; i < btns.size() && i < presets.size(); i++) {
            Novastar.Preset p = presets.get(i);
            Button b = btns.get(i);
            boolean on = loadingGuid != null ? p.guid.equals(loadingGuid) : p.active && reachable;
            b.setBackground(on ? Ui.box(a, Ui.ACCENT, 0) : Ui.box(a, Ui.GREY, Ui.MUTED));
            b.setTextColor(on ? Ui.BG : (reachable ? Ui.TEXT : Ui.MUTED));
            b.setEnabled(reachable && loadingGuid == null && !blackBusy);
        }
        if (bBlack != null) {
            boolean on = black == 1;
            if (mode.isEmpty()) {                                  // älterer Helper: Taste „Schwarz“
                bBlack.setText(blackBusy ? "…" : on ? "● Schwarz\nantippen: hell" : "Schwarz");
                bBlack.setBackground(on ? Ui.box(a, Ui.RED, 0) : Ui.box(a, Ui.DARK, Ui.MUTED));
            } else {
                bBlack.setText(blackBusy ? "…" : modeLabel(mode, autoMin, on));
                if ("off".equals(mode) || on) bBlack.setBackground(Ui.box(a, Ui.RED, 0));
                else if ("auto".equals(mode)) bBlack.setBackground(Ui.box(a, Ui.DARK, Ui.ACCENT));
                else bBlack.setBackground(Ui.box(a, Ui.GREEN, 0));
            }
            bBlack.setTextColor(reachable ? Ui.TEXT : Ui.MUTED);
            bBlack.setEnabled(reachable && loadingGuid == null && !blackBusy);
        }
    }

    /** Beschriftung der LED-Taste: „An“, „Aus“, „Auto (15 Min.)“ – bei Auto und schon schwarz mit zweiter Zeile. */
    static String modeLabel(String mode, int autoMin, boolean black) {
        switch (mode) {
            case "off": return "Aus\nschwarz";
            case "auto": return "Auto (" + autoMin + " Min.)" + (black ? "\njetzt schwarz" : "");
            default: return black ? "An\n(noch schwarz)" : "An";
        }
    }

    private void buildButtons() {
        grid.removeAllViews();
        btns.clear();
        bBlack = null;
        int n = presets.size();
        if (n == 0 && !everRead) return;
        int gap = Ui.dp(a, tablet ? 6 : 4);
        int h = Ui.dp(a, tablet ? 64 : 48);
        int total = n + 1;                                  // + Taste „Schwarz“
        int perRow = total <= 5 ? total : PER_ROW;
        LinearLayout row = null;
        for (int i = 0; i < total; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h + 2 * gap));
            }
            if (i == n) {
                bBlack = Ui.autosize(Ui.button(a, "Schwarz", tablet ? 22 : 16, Ui.DARK, Ui.TEXT), 11, tablet ? 22 : 16);
                bBlack.setMaxLines(2);
                bBlack.setPadding(gap, 0, gap, 0);
                bBlack.setOnClickListener(v -> toggleBlack());
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
                lp.setMargins(gap, gap, gap, gap);
                row.addView(bBlack, lp);
                break;
            }
            final Novastar.Preset p = presets.get(i);
            Button b = Ui.autosize(Ui.button(a, p.name, tablet ? 22 : 16, Ui.GREY, Ui.TEXT), 11, tablet ? 22 : 16);
            b.setMaxLines(2);
            b.setPadding(gap, 0, gap, 0);
            b.setOnClickListener(v -> load(p));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(gap, gap, gap, gap);
            row.addView(b, lp);
            btns.add(b);
        }
        int rest = total % perRow;
        if (rest != 0) for (int i = rest; i < perRow; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(gap, gap, gap, gap);
            row.addView(new View(a), lp);
        }
    }

    private void setState(String s, int color) {
        tvState.setText(s);
        tvState.setTextColor(color);
    }

    private String shortErr() {
        return lastError.isEmpty() ? "keine Antwort" : lastError;
    }

    private String nameOf(String guid) {
        for (Novastar.Preset p : presets) if (p.guid.equals(guid)) return "„" + p.name + "“";
        return "Preset";
    }

    // Zwischenspeicher: guid \t serial \t name, eine Zeile je Preset
    static String toCache(List<Novastar.Preset> l) {
        StringBuilder b = new StringBuilder();
        for (Novastar.Preset p : l) {
            b.append(p.guid).append('\t').append(p.serial).append('\t').append(p.name.replace('\t', ' ').replace('\n', ' '))
                    .append('\t').append(p.effectType).append('\t').append(p.effectTime).append('\n');
        }
        return b.toString();
    }

    static List<Novastar.Preset> fromCache(String s) {
        List<Novastar.Preset> l = new ArrayList<>();
        if (s == null) return l;
        for (String line : s.split("\n")) {
            String[] f = line.split("\t");
            if (f.length < 3 || f[0].isEmpty()) continue;
            Novastar.Preset p = new Novastar.Preset();
            p.guid = f[0];
            p.serial = Novastar.num(f[1]);
            p.name = f[2];
            if (f.length >= 5) { p.effectType = Novastar.num(f[3]); p.effectTime = Novastar.num(f[4]); }
            l.add(p);
        }
        return l;
    }
}
