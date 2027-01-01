package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Seite „Stream Deck“: dieselbe Anordnung wie die Statusanzeige des ESP am Stream Deck XL (8 × 4 Kacheln),
 * mit den Unterseiten „Hallen-TV“ und „eigene Spielzeit“ (Ziffernblock).
 * Unterschied zum ESP: „ScoreIn starten“ übergibt kein Stream Deck, sondern holt am PC die Spielsteuerung nach vorne.
 */
final class DeckBoard {
    private static final int COLS = 8, ROWS = 4, N = COLS * ROWS;
    private static final int POLL_MS = 2000, NOVA_POLL_MS = 4000, HALL_POLL_MS = 5000;
    private static final int CONFIRM_MS = 3000, SHOW_MS = 6000, GAME_SHOW_MS = 20000;

    // Farben wie in der Firmware (deck_ui.c)
    private static final int C_GREEN = 0xFF1E9E4A, C_RED = 0xFFC62828, C_BLUE = 0xFF1F4E8C, C_YELLOW = 0xFFD29922,
            C_ORANGE = 0xFFD9730D, C_GREY = 0xFF3A3F47, C_WHITE = 0xFFFFFFFF, C_DIM = 0xFFAAAAAA, C_DARK = 0xFF111111,
            C_TEAL = 0xFF0E6E6E, C_BLACK = 0xFF050505;

    // Hauptseite (Tasten-Index 0..31 = Taste 1..32)
    private static final int K_PC = 0, K_SCOREIN = 1, K_LED = 2, K_HALL = 3, K_START = 7;
    private static final int K_MUTE = 8, K_DOWN = 9, K_VOL = 10, K_UP = 11, K_MAX = 12, K_SPEAKER = 14, K_HALL_MORE = 15;
    private static final int K_NOVA_FIRST = 16, NOVA_KEYS = 7, K_BLACK = 23;
    private static final int K_GAME_FIRST = 24, K_GAME_CUSTOM = 29, K_TIME_SET = 30;
    private static final int[] GAME_MIN = { 15, 20, 25, 30 };
    // Seite Hallen-TV: Anordnung wie auf der Webseite, Zurück in Spalte 5
    private static final String[] HALL_ID = { "auto-off", "auto-off-60", "sprecher", "musik", "caches",
            "restart-videodj", "restart-desktop", "reboot", "tv-on", "tv-off" };
    private static final String[][] HALL_LABEL = { { "Auto Off", null }, { "Auto Off", "60 sek" }, { "Sprecher", "Off" },
            { "Musik", "Off" }, { "Caches", "löschen" }, { "Restart", "Videodj" }, { "Restart", "Desktop" },
            { "Reboot", null }, { "TV", "On" }, { "TV", "Off" } };
    private static final boolean[] HALL_CONFIRM = { false, false, false, false, true, true, true, true, false, false };
    private static final int HALL_TOGGLES = 4;
    // Umschalter: Name und Zustandswörter (grün = an, rot = aus – wie auf der Webseite)
    private static final String[] TOG_NAME = { "Auto Off", "Auto Off 60s", "Sprecher", "Musik" };
    private static final String[] TOG_ON = { "AKTIV", "AKTIV", "AN", "AN" };
    private static final String[] TOG_OFF = { "INAKTIV", "INAKTIV", "AUS", "AUS" };
    private static final String[] TOG_ACT_ON = { "→ deaktivieren", "→ deaktivieren", "drücken: aus", "drücken: aus" };
    private static final String[] TOG_ACT_OFF = { "→ aktivieren", "→ aktivieren", "drücken: an", "drücken: an" };
    private static final int[] HALL_KEY = { 0, 1, 2, 3, 8, 9, 10, 11, 16, 17 };
    private static final int K_PAGE_BACK = 4;
    // Ziffernblock: Index = Ziffer
    private static final int[] PAD_KEY = { 19, 0, 1, 2, 8, 9, 10, 16, 17, 18 };
    private static final int K_PAD_SHOW = 3, K_PAD_CANCEL = 4, K_PAD_DEL = 12, K_PAD_OK = 20;

    private static final int PG_MAIN = 0, PG_HALL = 1, PG_TIME = 2;

    private final Activity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService poll = Executors.newSingleThreadExecutor();
    private final ExecutorService act = Executors.newSingleThreadExecutor();
    private final AtomicBoolean polling = new AtomicBoolean(false);
    private Prefs prefs;

    private LinearLayout root;
    private final TextView[] tiles = new TextView[N];
    private boolean shown;
    private int page = PG_MAIN;
    private String pad = "";
    private int confirmIdx = -1;
    private long confirmT;

    // zuletzt gelesene Zustände
    private HelperClient.Result vol;
    private HelperClient.HallStatus hall;
    private HelperClient.ScoreInStatus si;
    private Novastar.Result nova;
    private long lastNova, lastHall;
    private int hallBusy = -1, hallResIdx = -1;     // Hallen-TV: läuft / letzte Schaltfläche
    private boolean hallResOk;
    private long hallResT;
    private int novaLoading = -1;
    private boolean blackBusy;
    private int gameMin;                            // laufender bzw. letzter Spielstart
    private int gamePhase;                          // 0 nichts, 1 läuft, 2 ok, 3 Fehler
    private long gameT0, gameT1;
    private String gameMsg = "";

    DeckBoard(Activity a) {
        this.a = a;
        this.prefs = new Prefs(a);
    }

    View view() {
        if (root != null) return root;
        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        int pad = Ui.dp(a, 6), gap = Ui.dp(a, 4);
        root.setPadding(pad, pad, pad, pad);
        for (int r = 0; r < ROWS; r++) {
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < COLS; c++) {
                final int k = r * COLS + c;
                TextView t = new TextView(a);
                t.setGravity(Gravity.CENTER);
                t.setTypeface(Typeface.DEFAULT_BOLD);
                t.setMaxLines(3);
                t.setPadding(gap, gap, gap, gap);
                Ui.autosize(t, 9, 26);
                t.setOnClickListener(v -> onKey(k));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
                lp.setMargins(gap, gap, gap, gap);
                row.addView(t, lp);
                tiles[k] = t;
            }
            root.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        }
        render();
        return root;
    }

    void show() {
        prefs = new Prefs(a);
        shown = true;
        ui.removeCallbacks(poller);
        ui.post(poller);
    }

    void hide() {
        shown = false;
        ui.removeCallbacks(poller);
    }

    void destroy() {
        hide();
        poll.shutdownNow();
        act.shutdownNow();
    }

    // ------------------------------------------------------------------ Abfragen

    private final Runnable poller = new Runnable() {
        @Override public void run() {
            if (!shown) return;
            refresh();
            render();
            ui.postDelayed(this, page == PG_MAIN ? POLL_MS : 1000);
        }
    };

    private void refresh() {
        final String host = prefs.host();
        if (!polling.compareAndSet(false, true)) return;
        final int port = prefs.port();
        final String key = prefs.key();
        final boolean novaOn = prefs.novaOn();
        final String novaUrl = prefs.novaUrl();
        final long now = System.currentTimeMillis();
        final boolean doNova = novaOn && now - lastNova >= NOVA_POLL_MS;
        final boolean doHall = now - lastHall >= (page == PG_HALL ? 2000 : HALL_POLL_MS);
        poll.execute(() -> {
            HelperClient.Result v = null;
            HelperClient.HallStatus h = null;
            HelperClient.ScoreInStatus s = null;
            Novastar.Result n = null;
            if (!host.isEmpty()) {
                v = HelperClient.send(host, port, key, "status", 1500, 2000);
                if (v.ok) {
                    s = HelperClient.scoreInStatus(host, port, key);
                    if (doHall) h = HelperClient.hallStatus(host, port, key);
                }
            }
            if (doNova) n = Novastar.presets(novaUrl);
            final HelperClient.Result fv = v;
            final HelperClient.HallStatus fh = h;
            final HelperClient.ScoreInStatus fs = s;
            final Novastar.Result fn = n;
            ui.post(() -> {
                polling.set(false);
                vol = fv;
                if (fv == null || !fv.ok) { si = null; hall = null; }
                if (fs != null) si = fs;
                if (fh != null) { hall = fh; lastHall = now; }
                if (fn != null) { nova = fn; lastNova = now; }
                followGame();
                render();
            });
        });
    }

    private void followGame() {
        if (gamePhase != 1 || si == null || !si.ok) return;
        long el = System.currentTimeMillis() - gameT0;
        if (el < 2500) return;                     // Helper hat den Auftrag evtl. noch nicht angenommen
        if (si.busy && el < 150000) return;
        gamePhase = si.busy ? 3 : (si.lastOk ? 2 : 3);
        gameMsg = si.busy ? "keine Rückmeldung" : si.last;
        gameT1 = System.currentTimeMillis();
    }

    // ------------------------------------------------------------------ Tasten

    private void onKey(int k) {
        if (page == PG_HALL) { hallKey(k); render(); return; }
        if (page == PG_TIME) { padKey(k); render(); return; }
        final String host = prefs.host();
        final int port = prefs.port();
        final String key = prefs.key();
        switch (k) {
            case K_START:
                if (host.isEmpty()) { toast("Kein PC gefunden"); return; }
                act.execute(() -> {
                    HelperClient.Result r = HelperClient.focusScoreIn(host, port, key);
                    String m = r.ok ? HelperClient.message(r)
                            : r.error.contains("unbekannter Befehl") ? "braucht streamdeck-helper.exe ab Version 2.5"
                            : HelperClient.explain(r);
                    ui.post(() -> toast(r.ok ? m : "Spielsteuerung: " + m));
                });
                return;
            case K_MUTE: volCmd("mute"); return;
            case K_DOWN: volCmd("down"); return;
            case K_UP: volCmd("up"); return;
            case K_MAX: volCmd("max"); return;
            case K_SPEAKER: speakerToggle(); return;
            case K_HALL_MORE: setPage(PG_HALL); return;
            case K_BLACK: blackToggle(); return;
            case K_TIME_SET: pad = ""; setPage(PG_TIME); return;
            case K_GAME_CUSTOM: startGame(prefs.customMin()); return;
            default:
        }
        if (k >= K_GAME_FIRST && k < K_GAME_FIRST + GAME_MIN.length) { startGame(GAME_MIN[k - K_GAME_FIRST]); return; }
        if (k >= K_NOVA_FIRST && k < K_NOVA_FIRST + NOVA_KEYS) novaApply(k - K_NOVA_FIRST);
    }

    private void setPage(int p) {
        page = p;
        confirmIdx = -1;
        if (p == PG_HALL) lastHall = 0;           // gleich frisch abfragen
        render();
        if (shown) { ui.removeCallbacks(poller); ui.post(poller); }
    }

    private void volCmd(String cmd) {
        final String host = prefs.host();
        if (host.isEmpty()) return;
        final int port = prefs.port();
        final String key = prefs.key();
        act.execute(() -> {
            HelperClient.Result r = HelperClient.send(host, port, key, cmd, 1500, 2000);
            ui.post(() -> { if (r.ok) vol = r; render(); });
        });
    }

    private void startGame(int min) {
        if (gamePhase == 1) return;
        final String host = prefs.host();
        if (host.isEmpty() || vol == null || !vol.ok) { toast("PC-Helper nicht erreichbar"); return; }
        final int port = prefs.port();
        final String key = prefs.key();
        gameMin = min;
        gamePhase = 1;
        gameT0 = System.currentTimeMillis();
        gameMsg = "";
        render();
        act.execute(() -> {
            HelperClient.Result r = HelperClient.startGame(host, port, key, min);
            ui.post(() -> {
                if (!r.ok) {
                    gamePhase = 3;
                    gameMsg = r.error.contains("ungültig") ? "Helper 2.5 nötig (über 45 Min.)" : HelperClient.explain(r);
                    gameT1 = System.currentTimeMillis();
                    toast("Spielstart: " + gameMsg);
                }
                render();
            });
        });
    }

    private void speakerToggle() {
        if (hall == null || !hall.ok || hall.speaker < 0 || hallBusy >= 0) return;
        final boolean on = hall.speaker == 0;
        final String host = prefs.host();
        final int port = prefs.port();
        final String key = prefs.key();
        hallBusy = 2;
        render();
        act.execute(() -> {
            HelperClient.HallStatus h = on ? HelperClient.speakerOn(host, port, key) : HelperClient.speakerOff(host, port, key);
            ui.post(() -> hallDone(2, h));
        });
    }

    private void hallPress(int i) {
        if (hallBusy >= 0) return;
        final String host = prefs.host();
        final int port = prefs.port();
        final String key = prefs.key();
        hallBusy = i;
        render();
        act.execute(() -> {
            HelperClient.HallStatus h = HelperClient.hallPress(host, port, key, HALL_ID[i], HALL_CONFIRM[i]);
            ui.post(() -> hallDone(i, h));
        });
    }

    private void hallDone(int i, HelperClient.HallStatus h) {
        hallBusy = -1;
        hallResIdx = i;
        hallResOk = h.ok;
        hallResT = System.currentTimeMillis();
        if (h.ok) { hall = h; lastHall = hallResT; }
        else toast("Hallen-TV: " + h.error);
        render();
    }

    private void hallKey(int k) {
        if (k == K_PAGE_BACK) { setPage(PG_MAIN); return; }
        long now = System.currentTimeMillis();
        for (int i = 0; i < HALL_KEY.length; i++) {
            if (HALL_KEY[i] != k) continue;
            if (HALL_CONFIRM[i] && !(confirmIdx == i && now - confirmT < CONFIRM_MS)) {
                confirmIdx = i;                     // erster Druck: „nochmal drücken“
                confirmT = now;
                ui.postDelayed(this::render, CONFIRM_MS + 50);
                return;
            }
            confirmIdx = -1;
            if (i == 2) speakerToggle(); else hallPress(i);
        }
    }

    private int padValue() {
        try { return pad.isEmpty() ? 0 : Integer.parseInt(pad); } catch (NumberFormatException e) { return 0; }
    }

    private void padKey(int k) {
        if (k == K_PAD_CANCEL) { setPage(PG_MAIN); return; }
        if (k == K_PAD_DEL) { if (!pad.isEmpty()) pad = pad.substring(0, pad.length() - 1); return; }
        if (k == K_PAD_OK) {
            int m = padValue();
            if (m >= 1 && m <= 99) {
                prefs.setCustomMin(m);
                toast("Eigene Spielzeit: 2 × " + m + " Minuten");
                setPage(PG_MAIN);
            }
            return;
        }
        for (int d = 0; d <= 9; d++) {
            if (PAD_KEY[d] != k) continue;
            if (pad.length() >= 2) return;          // höchstens 99
            if (pad.isEmpty() && d == 0) return;    // keine führende Null
            pad += d;
        }
    }

    private void novaApply(int i) {
        if (nova == null || !nova.ok || i >= nova.presets.size() || novaLoading >= 0) return;
        final Novastar.Preset p = nova.presets.get(i);
        final String url = prefs.novaUrl();
        novaLoading = i;
        render();
        act.execute(() -> {
            Novastar.Result r = Novastar.apply(url, p);
            ui.post(() -> {
                novaLoading = -1;
                if (r.ok) nova = r; else toast("LED-Wand: " + r.error);
                lastNova = 0;
                render();
            });
        });
    }

    private void blackToggle() {
        if (nova == null || !nova.ok || nova.black < 0 || blackBusy) return;
        final boolean on = nova.black != 1;
        final String url = prefs.novaUrl();
        blackBusy = true;
        render();
        act.execute(() -> {
            Novastar.Result r = Novastar.setBlack(url, on);
            ui.post(() -> {
                blackBusy = false;
                if (r.ok) nova.black = r.black >= 0 ? r.black : (on ? 1 : 0); else toast("LED-Wand: " + r.error);
                render();
            });
        });
    }

    private void toast(String s) {
        Toast.makeText(a, s, Toast.LENGTH_LONG).show();
    }

    // ------------------------------------------------------------------ Zeichnen

    private void tile(int k, int bg, int fg, String l1, String l2, String l3) {
        TextView t = tiles[k];
        if (t == null) return;
        t.setBackground(Ui.box(a, bg, 0));
        t.setTextColor(fg);
        SpannableStringBuilder b = new SpannableStringBuilder();
        if (l1 != null) {
            b.append(l1);
            b.setSpan(new RelativeSizeSpan(1.25f), 0, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        for (String l : new String[] { l2, l3 }) {
            if (l == null) continue;
            if (b.length() > 0) b.append('\n');
            b.append(l);
        }
        t.setText(b);
        t.setClickable(l1 != null);
    }

    private void blank(int k) { tile(k, C_BLACK, C_DIM, null, null, null); }

    private void render() {
        if (root == null) return;
        for (int k = 0; k < N; k++) blank(k);
        if (page == PG_HALL) renderHall();
        else if (page == PG_TIME) renderPad();
        else renderMain();
    }

    private boolean helperOk() { return vol != null && vol.ok; }

    private void renderMain() {
        String host = prefs.host();
        // Reihe 1: Zustand
        if (host.isEmpty())   tile(K_PC, C_RED, C_WHITE, "PC-Helper", "kein PC", "gefunden");
        else if (helperOk())  tile(K_PC, C_GREEN, C_WHITE, "PC-Helper", "verbunden", host);
        else                  tile(K_PC, C_RED, C_WHITE, "PC-Helper", "nicht erreichbar", host);
        if (si != null && si.ok) tile(K_SCOREIN, si.busy ? C_YELLOW : C_GREEN, si.busy ? C_DARK : C_WHITE, "ScoreIn",
                si.busy ? "startet …" : "Spiel", si.game.isEmpty() ? null : si.game);
        else                  tile(K_SCOREIN, C_GREY, C_DIM, "ScoreIn", "?", null);
        if (!prefs.novaOn())  blank(K_LED);
        else if (nova != null && nova.ok) tile(K_LED, C_GREEN, C_WHITE, "LED-Wand", "verbunden", null);
        else                  tile(K_LED, nova == null ? C_GREY : C_RED, C_WHITE, "LED-Wand", nova == null ? "…" : "nicht erreichbar", null);
        if (hall != null && hall.ok) tile(K_HALL, C_GREEN, C_WHITE, "Hallen-TV", "verbunden", null);
        else if (hall != null) tile(K_HALL, C_GREY, C_DIM, "Hallen-TV", hall.notSetUp ? "einrichten" : "nicht erreichbar", null);
        else                  tile(K_HALL, C_GREY, C_DIM, "Hallen-TV", "…", null);
        if (helperOk())       tile(K_START, C_GREEN, C_WHITE, "ScoreIn", "Spielsteuerung", "▶ nach vorne");
        else                  tile(K_START, C_GREY, C_DIM, "ScoreIn", "Spielsteuerung", "wartet");

        // Reihe 2: Lautstärke, Sprecher, Hallen-TV erweitert
        if (!helperOk()) {
            String why = host.isEmpty() ? "kein PC" : "PC-Helper fehlt";
            tile(K_MUTE, C_GREY, C_DIM, "Mute", null, null);
            tile(K_DOWN, C_GREY, C_DIM, "–", "leiser", null);
            tile(K_VOL, C_GREY, C_DIM, "Lautstärke", "?", why);
            tile(K_UP, C_GREY, C_DIM, "+", "lauter", null);
            tile(K_MAX, C_GREY, C_DIM, "100 %", "max", null);
        } else {
            String pct = vol.volume + " %";
            if (vol.muted) tile(K_MUTE, C_RED, C_WHITE, "Mute", "STUMM", "Ton aus");
            else           tile(K_MUTE, C_BLUE, C_WHITE, "Mute", "Ton an", null);
            tile(K_DOWN, C_BLUE, C_WHITE, "–", "leiser", null);
            tile(K_VOL, vol.muted ? C_RED : C_GREEN, C_WHITE, "Lautstärke", pct, vol.muted ? "stumm" : null);
            tile(K_UP, C_BLUE, C_WHITE, "+", "lauter", null);
            tile(K_MAX, C_BLUE, C_WHITE, "100 %", "max", null);
        }
        if (hallBusy == 2)                            tile(K_SPEAKER, C_YELLOW, C_DARK, "Sprecher", "schaltet …", null);
        else if (hall == null || !helperOk())         tile(K_SPEAKER, C_GREY, C_DIM, "Sprecher", "?", null);
        else if (!hall.ok)                            tile(K_SPEAKER, C_GREY, C_DIM, "Sprecher", hall.notSetUp ? "Hallen-TV" : "?", hall.notSetUp ? "einrichten" : "Hallen-TV?");
        else if (hall.speaker == 1)                   tile(K_SPEAKER, C_GREEN, C_WHITE, "Sprecher", "AN", "drücken: aus");
        else if (hall.speaker == 0)                   tile(K_SPEAKER, C_RED, C_WHITE, "Sprecher", "AUS", "drücken: an");
        else                                          tile(K_SPEAKER, C_GREY, C_DIM, "Sprecher", "?", "unbekannt");
        tile(K_HALL_MORE, hall != null && hall.ok ? C_TEAL : C_GREY, hall != null && hall.ok ? C_WHITE : C_DIM,
                "Hallen-TV", "erweitert", "öffnen ▶");

        // Reihe 3: LED-Wand
        if (prefs.novaOn()) renderNova();

        // Reihe 4: Spielstart
        long now = System.currentTimeMillis();
        boolean busy = gamePhase == 1;
        boolean showRes = (gamePhase == 2 || gamePhase == 3) && now - gameT1 < GAME_SHOW_MS;
        int custom = prefs.customMin();
        for (int g = 0; g <= GAME_MIN.length; g++) {
            int k = g < GAME_MIN.length ? K_GAME_FIRST + g : K_GAME_CUSTOM;
            int min = g < GAME_MIN.length ? GAME_MIN[g] : custom;
            String t = "2 × " + min;
            boolean mine = gameMin == min;
            if (busy && mine)                      tile(k, C_YELLOW, C_DARK, t, "Minuten", "startet … " + (now - gameT0) / 1000 + " s");
            else if (showRes && mine && gamePhase == 2) tile(k, C_GREEN, C_WHITE, t, "✓ gestartet", null);
            else if (showRes && mine)              tile(k, C_RED, C_WHITE, t, "✗ Fehler", shortErr(gameMsg));
            else if (busy)                         tile(k, C_GREY, C_DIM, t, "Minuten", "bitte warten");
            else if (!helperOk())                  tile(k, C_GREY, C_DIM, t, "Minuten", host.isEmpty() ? "kein PC" : "PC-Helper fehlt");
            else                                   tile(k, g < GAME_MIN.length ? C_TEAL : C_ORANGE, C_WHITE, t, "Minuten", "Spiel starten ▶");
        }
        tile(K_TIME_SET, busy ? C_GREY : C_DARK, busy ? C_DIM : C_WHITE, "Eigene", "Spielzeit", "festlegen ▶");
    }

    private static String shortErr(String m) {
        if (m == null) return "siehe PC";
        if (m.contains("Helper 2.5")) return "Helper 2.5 nötig";
        if (m.contains("nicht erreichbar")) return "PC-Helper fehlt";
        if (m.contains("Spiel")) return "Spiel fehlt";
        return "siehe PC";
    }

    private void renderNova() {
        if (blackBusy)                                        tile(K_BLACK, C_YELLOW, C_DARK, "Schwarz", "schaltet …", null);
        else if (nova == null || !nova.ok || nova.black < 0)  tile(K_BLACK, C_GREY, C_DIM, "Schwarz", "LED-Wand", "?");
        else if (nova.black == 1)                             tile(K_BLACK, C_RED, C_WHITE, "SCHWARZ", "● Wand aus", "drücken: hell");
        else                                                  tile(K_BLACK, C_DARK, C_WHITE, "Schwarz", "LED-Wand", "abblenden");
        if (nova == null) { tile(K_NOVA_FIRST, C_GREY, C_DIM, "LED-Wand", "…", null); return; }
        if (!nova.ok) { tile(K_NOVA_FIRST, C_GREY, C_DIM, "LED-Wand", "nicht erreichbar", null); return; }
        List<Novastar.Preset> ps = nova.presets;
        if (ps.isEmpty()) { tile(K_NOVA_FIRST, C_GREY, C_DIM, "LED-Wand", "keine Presets", null); return; }
        for (int i = 0; i < NOVA_KEYS && i < ps.size(); i++) {
            Novastar.Preset p = ps.get(i);
            int k = K_NOVA_FIRST + i;
            if (novaLoading == i)       tile(k, C_YELLOW, C_DARK, p.name, "lädt …", null);
            else if (p.active)          tile(k, C_ORANGE, C_WHITE, p.name, "● läuft", "LED-Wand");
            else if (novaLoading >= 0)  tile(k, C_GREY, C_DIM, p.name, "LED-Wand", "bitte warten");
            else                        tile(k, C_BLUE, C_WHITE, p.name, "LED-Wand", "laden ▶");
        }
    }

    private void renderHall() {
        long now = System.currentTimeMillis();
        if (confirmIdx >= 0 && now - confirmT >= CONFIRM_MS) confirmIdx = -1;
        boolean ok = hall != null && hall.ok;
        for (int i = 0; i < HALL_KEY.length; i++) {
            int k = HALL_KEY[i];
            String l1 = HALL_LABEL[i][0], l2 = HALL_LABEL[i][1];
            boolean show = hallResIdx == i && now - hallResT < SHOW_MS;
            if (hallBusy == i)                    tile(k, C_YELLOW, C_DARK, l1, l2, "sendet …");
            else if (confirmIdx == i)             tile(k, C_ORANGE, C_WHITE, l1, l2, "nochmal drücken");
            else if (show && !hallResOk)          tile(k, C_RED, C_WHITE, l1, "✗ Fehler", null);
            else if (!ok)                         tile(k, C_GREY, C_DIM, l1, l2, hall != null && hall.notSetUp ? "einrichten" : "?");
            else if (i < HALL_TOGGLES) {
                int st = i == 2 ? hall.speaker : hall.toggle(HALL_ID[i]);
                if (st == 1)                      tile(k, C_GREEN, C_WHITE, TOG_NAME[i], TOG_ON[i], TOG_ACT_ON[i]);
                else if (st == 0)                 tile(k, C_RED, C_WHITE, TOG_NAME[i], TOG_OFF[i], TOG_ACT_OFF[i]);
                else                              tile(k, C_GREY, C_WHITE, TOG_NAME[i], "?", "umschalten");
            } else if (show)                      tile(k, C_GREEN, C_WHITE, l1, l2, "✓ gesendet");
            else if (HALL_CONFIRM[i])             tile(k, C_BLUE, C_WHITE, l1, l2, "2× drücken");
            else                                  tile(k, C_BLUE, C_WHITE, l1, l2, null);
        }
        tile(K_PAGE_BACK, C_RED, C_WHITE, "◀ Zurück", null, null);
        tile(K_PAGE_BACK + 1, C_DARK, C_DIM, "Hallen-TV", ok ? "verbunden" : hall != null && hall.notSetUp ? "einrichten" : "nicht erreichbar", null);
        tiles[K_PAGE_BACK + 1].setClickable(false);
    }

    private void renderPad() {
        for (int d = 0; d <= 9; d++) {
            boolean ok = pad.length() < 2 && !(pad.isEmpty() && d == 0);
            tile(PAD_KEY[d], ok ? C_BLUE : C_GREY, ok ? C_WHITE : C_DIM, String.valueOf(d), null, null);
        }
        tile(K_PAD_SHOW, C_DARK, C_WHITE, "2 × " + (pad.isEmpty() ? "…" : pad), "Minuten",
                pad.isEmpty() ? "bisher " + prefs.customMin() : null);
        tiles[K_PAD_SHOW].setClickable(false);
        tile(K_PAD_CANCEL, C_RED, C_WHITE, "Abbruch", null, null);
        tile(K_PAD_DEL, C_GREY, C_WHITE, "Löschen", null, null);
        int m = padValue();
        if (m >= 1 && m <= 99) tile(K_PAD_OK, C_GREEN, C_WHITE, "OK", "2 × " + m, "bestätigen");
        else                   tile(K_PAD_OK, C_GREY, C_DIM, "OK", "1 bis 99", "Minuten");
    }
}
