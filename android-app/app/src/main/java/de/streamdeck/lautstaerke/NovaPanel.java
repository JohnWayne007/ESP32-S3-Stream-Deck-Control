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
 * Bereich „LED-Wand (Novastar)“ auf der Seite „Lautstärke“: zeigt genau die Presets, die es auf dem VX400 gibt,
 * mit ihren Namen, markiert das laufende und lädt ein Preset per Taste.
 * Ist der VX400 nicht erreichbar, bleiben die zuletzt gelesenen Presets grau stehen.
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

    NovaPanel(Activity a) {
        this.a = a;
        this.prefs = new Prefs(a);
        presets = fromCache(prefs.novaCache());
    }

    View build(boolean tablet) {
        this.tablet = tablet;
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(a, "LED-Wand (Novastar)", tablet ? 20 : 16, Ui.MUTED, true));
        tvState = Ui.text(a, "", tablet ? 18 : 14, Ui.MUTED, false);
        tvState.setPadding(Ui.dp(a, 16), 0, 0, 0);
        tvState.setMaxLines(1);
        tvState.setEllipsize(android.text.TextUtils.TruncateAt.END);
        head.addView(tvState, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        box.addView(head);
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
        if (loadingGuid != null || !busy.compareAndSet(false, true)) return;
        final String url = prefs.novaUrl();
        ex.execute(() -> {
            Novastar.Result r = Novastar.presets(url);
            busy.set(false);
            ui.post(() -> take(r));
        });
    }

    private void take(Novastar.Result r) {
        reachable = r.ok;
        lastError = r.error;
        if (r.ok) {
            everRead = true;
            presets = r.presets;
            prefs.setNovaCache(toCache(presets));
        } else {
            for (Novastar.Preset p : presets) p.active = false;   // unbekannt
        }
        render();
    }

    private void load(Novastar.Preset p) {
        if (loadingGuid != null || !reachable) return;
        loadingGuid = p.guid;
        render();
        final String url = prefs.novaUrl();
        ex.execute(() -> {
            Novastar.Result r = Novastar.apply(url, p);
            Novastar.Result after = r.ok ? Novastar.presets(url) : null;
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
        String host = prefs.novaHost();
        if (host.isEmpty()) {
            setState("Adresse fehlt – in den Einstellungen eintragen", Ui.BAD);
        } else if (loadingGuid != null) {
            setState("lade " + nameOf(loadingGuid) + " …", Ui.ACCENT);
        } else if (!reachable) {
            if (lastError.isEmpty() && !everRead) setState("verbinde mit " + host + " …", Ui.MUTED);
            else setState("nicht erreichbar (" + host + ") – " + shortErr(), Ui.BAD);
        } else if (presets.isEmpty()) {
            setState("keine Presets auf dem VX400 gespeichert", Ui.TEXT);
        } else if (act != null) {
            setState("aktiv: " + act.name, Ui.OK);
        } else {
            setState("verbunden · kein Preset aktiv", Ui.TEXT);
        }

        // Tasten nur neu aufbauen, wenn sich Presets oder Namen geändert haben
        StringBuilder key = new StringBuilder();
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
            b.setEnabled(reachable && loadingGuid == null);
        }
    }

    private void buildButtons() {
        grid.removeAllViews();
        btns.clear();
        int n = presets.size();
        if (n == 0) return;
        int gap = Ui.dp(a, tablet ? 6 : 4);
        int h = Ui.dp(a, tablet ? 64 : 48);
        int perRow = n <= 5 ? n : PER_ROW;
        LinearLayout row = null;
        for (int i = 0; i < n; i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(a);
                row.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h + 2 * gap));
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
        int rest = n % perRow;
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
