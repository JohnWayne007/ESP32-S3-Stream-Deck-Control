package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.text.TextUtils;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fernbedienung für den ScoreIn-PC:
 * Lautstärke (Mute · leiser · Anzeige in % · lauter · 100 %, Schieberegler) und
 * ScoreIn mit Spiel starten (2 × 15/20/25/30 Min., wie die Tasten 25–28 am Stream Deck).
 */
public class MainActivity extends Activity implements SettingsPage.Host {

    static final int TAB_VOLUME = 0, TAB_GAME = 1, TAB_DECK = 2, TAB_REMOTE = 3, TAB_NULIGA = 4,
            TAB_SETTINGS = 5, TAB_CLOSE = 6;
    private static final String[] TAB_NAMES =
            { "Bild & Ton", "Spiel einstellen", "Spielsteuerung", "ScoreIn Fernbedienung", "NuLiga Import", "Einstellungen",
              "Schließen" };
    private final View[] pages = new View[TAB_CLOSE];
    private LinearLayout statusBox;
    private final Button[] tabButtons = new Button[TAB_NAMES.length];
    private int tab = TAB_DECK;                      // beim Öffnen der App immer „Spielsteuerung“
    private FrameLayout content;
    private WebPage remotePage, deckPage, nuligaPage;
    private SettingsPage settingsPage;
    private NovaPanel novaPanel;
    private HallPanel hallPanel;

    private static final int POLL_MS = 2000;

    private Prefs prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final AtomicBoolean scanning = new AtomicBoolean(false);
    private final AtomicBoolean pollBusy = new AtomicBoolean(false);
    private boolean visible;
    private boolean dragging;
    private int failures;

    private TextView tvStatus, tvVolume, tvMuted;
    private Button bMute, bDown, bUp, bMax;

    // ScoreIn mit Spiel starten
    private static final int[] GAME_MIN = { 15, 20, 25, 30 };
    private static final int GAME_POLL_MS = 1000, GAME_TIMEOUT_MS = 150000, GAME_SHOW_MS = 20000;
    private final Button[] bGame = new Button[GAME_MIN.length + 1];   // dazu: eigene Spielzeit
    private MinuteWheel bTimeSet;           // Drehrad für die eigene Spielzeit (Taste „2 × N“)
    private TextView tvGameTitle, tvGame;
    private LinearLayout planBox;
    private TextView tvStep, tvPc;
    private String stepText = "";
    private int stepNo, stepCount;
    private boolean pcBusy;
    private java.util.List<String[]> plan = new java.util.ArrayList<>();
    private java.util.Map<String, String> results = new java.util.HashMap<>();
    private String stageKey = "";                 // Start läuft am PC (auch von Stream Deck oder Menü ausgelöst)
    private boolean planDone;               // letzter Start abgeschlossen (alle Schritte ✓ bzw. Fehler)
    private int gameMin, gameShown = -1;      // laufender bzw. zuletzt angezeigter Auftrag (Index)
    private long gameT0;
    private boolean gameRunning, connected;
    private final AtomicBoolean gamePollBusy = new AtomicBoolean(false);
    private String gameTitle = "ScoreIn mit Spiel starten", gameMsg = "";
    private int gameMsgColor = Ui.MUTED;
    private HelperClient.Result lastResult;
    private String lastHost = "";

    // App-Update
    private TextView tvUpdate;
    private Updater.Info updateAvail;
    private String updateMsg = "";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        remotePage = new WebPage(this, "ScoreIn Fernbedienung", () -> {
            Prefs p = new Prefs(this);
            return ScoreInLinks.studioUrl(p.siHost(), p.siPort(), p.siStudioToken());
        }, () -> requestTab(TAB_SETTINGS));
        deckPage = new WebPage(this, "Spielsteuerung (ScoreIn-Deck)", () -> {
            Prefs p = new Prefs(this);
            return ScoreInLinks.deckUrl(p.siHost(), p.siPort(), p.siDeckToken());
        }, () -> requestTab(TAB_SETTINGS));
        nuligaPage = new WebPage(this, "NuLiga Import", () -> {
            Prefs p = new Prefs(this);
            String u = p.nuligaUrl();
            return u.isEmpty() ? ScoreInLinks.nuligaUrl(p.siHost()) : u;
        }, () -> requestTab(TAB_SETTINGS));
        settingsPage = new SettingsPage(this, this);
        novaPanel = new NovaPanel(this);
        hallPanel = new HallPanel(this);
        setContentView(buildUi());
        handleShared(getIntent());
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        dragging = false;
        setContentView(buildUi());          // neu aufbauen: andere Größe / Ausrichtung / Fenster
        restoreUi();
    }

    /**
     * Oberfläche passend zur Fenstergröße: Höhen über Gewichte, Schriftgrößen passen sich
     * automatisch der Fläche an (unabhängig von der System-Schriftgröße). Breite Fenster
     * (Tablet quer) bekommen zwei Spalten: links Lautstärke, rechts Spielstart.
     */
    // ------------------------------------------------------------------ Tabs

    private View buildUi() {
        Configuration cfg = getResources().getConfiguration();
        int shortSide = Math.min(cfg.screenWidthDp, cfg.screenHeightDp);
        boolean tablet = shortSide >= 600;
        LinearLayout shell = new LinearLayout(this);
        shell.setBackgroundColor(Ui.BG);
        shell.setOrientation(LinearLayout.VERTICAL);

        // Navigation oben
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Ui.BG);
        int g = Ui.dp(this, tablet ? 4 : 2);
        bar.setPadding(g, g, g, g);
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            boolean close = i == TAB_CLOSE;
            tabButtons[i] = Ui.autosize(Ui.button(this, TAB_NAMES[i], tablet ? 15 : 12,
                    close ? Ui.RED : Ui.GREY, Ui.TEXT), 9, tablet ? 15 : 12);
            tabButtons[i].setMaxLines(2);
            tabButtons[i].setPadding(g, 0, g, 0);
            tabButtons[i].setOnClickListener(v -> { if (idx == TAB_CLOSE) closeApp(); else requestTab(idx); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT,
                    close ? 0.8f : (i == TAB_REMOTE ? 1.35f : 1f));
            lp.setMargins(g, 0, g, 0);
            bar.addView(tabButtons[i], lp);
        }
        shell.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, tablet ? 54 : 46)));

        // Statuszeile (PC-Verbindung) und Update-Hinweis – für „Lautstärke“ und „Spiel einstellen“
        int pad = Ui.dp(this, tablet ? 24 : 12);
        statusBox = new LinearLayout(this);
        statusBox.setOrientation(LinearLayout.VERTICAL);
        statusBox.setPadding(pad, Ui.dp(this, 10), pad, 0);
        tvStatus = Ui.text(this, "", tablet ? 18 : 15, Ui.MUTED, false);
        tvStatus.setMaxLines(2);
        tvStatus.setEllipsize(TextUtils.TruncateAt.END);
        tvStatus.setOnClickListener(v -> { if (prefs.autoMode()) startScan(); });   // Antippen = neu suchen
        tvStatus.addTextChangedListener(new android.text.TextWatcher() {             // Kopie in der Status-Karte
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) { ui.post(MainActivity.this::mirrorPc); }
        });
        statusBox.addView(tvStatus);
        tvUpdate = Ui.text(this, "", tablet ? 18 : 16, Ui.BG, true);
        tvUpdate.setBackground(Ui.box(this, Ui.ACCENT, 0));
        tvUpdate.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        tvUpdate.setVisibility(View.GONE);
        tvUpdate.setOnClickListener(v -> { if (updateAvail != null) UpdateFlow.install(this, updateAvail, this::onUpdateState); });
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        up.topMargin = Ui.dp(this, 8);
        statusBox.addView(tvUpdate, up);
        shell.addView(statusBox);

        content = new FrameLayout(this);
        FrameLayout.LayoutParams full = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        pages[TAB_VOLUME] = buildVolumePage();
        pages[TAB_GAME] = buildGamePage();
        pages[TAB_REMOTE] = remotePage.view();
        pages[TAB_DECK] = deckPage.view();
        pages[TAB_NULIGA] = nuligaPage.view();
        pages[TAB_SETTINGS] = settingsPage.view();
        for (int i = 0; i < TAB_CLOSE; i++) content.addView(pages[i], new FrameLayout.LayoutParams(full));
        shell.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setButtonsEnabled(false);
        renderGames();
        selectTab(tab);
        return shell;
    }

    /** „Schließen“: App beenden und aus der Liste der letzten Apps nehmen. */
    private void closeApp() {
        finishAndRemoveTask();
    }

    /** Vollbild: Android-Statusleiste und Navigationsleiste ausblenden (Wischen vom Rand zeigt sie kurz). */
    @SuppressWarnings("deprecation")
    private void applyFullscreen() {
        View d = getWindow().getDecorView();
        if (!prefs.fullscreen()) {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) c.show(WindowInsets.Type.systemBars());
            } else {
                d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyFullscreen();
    }

    /** Tab wählen; „ScoreIn Fernbedienung“, „NuLiga Import“ und „Einstellungen“ erst nach Bestätigung. */
    private void requestTab(int i) {
        if (i == TAB_REMOTE && i != tab) {
            new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle("Achtung! ScoreIn Fernbedienung")
                    .setMessage("Die Fernbedienung steuert ScoreIn am Hallen-PC direkt – jede Eingabe wirkt sofort auf "
                            + "Spiel, Anzeige und Ausgaben in der Halle. Für den normalen Spielbetrieb reicht die "
                            + "„Spielsteuerung“.\n\nFernbedienung wirklich öffnen?")
                    .setPositiveButton("Öffnen", (d, w) -> selectTab(i))
                    .setNegativeButton("Abbrechen", null)
                    .show();
            return;
        }
        if (i == tab || (i != TAB_SETTINGS && i != TAB_NULIGA)) { selectTab(i); return; }
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Achtung! Sensible Einstellungen")
                .setMessage("„" + TAB_NAMES[i] + "“ enthält Einstellungen, die den Spielbetrieb beeinflussen. Wirklich öffnen?")
                .setPositiveButton("OK", (d, w) -> selectTab(i))
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void selectTab(int i) {
        if (tab == TAB_SETTINGS && i != TAB_SETTINGS) hideKeyboard();
        tab = i;
        for (int k = 0; k < TAB_CLOSE; k++) pages[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
        statusBox.setVisibility(i == TAB_VOLUME || i == TAB_GAME ? View.VISIBLE : View.GONE);
        tvStatus.setVisibility(View.GONE);   // „Bild & Ton“ zeigt den Stand im Bereich, „Spiel einstellen“ in der Status-Karte
        if (i == TAB_GAME && !gameRunning) {                    // Spielname und eigene Spielzeit frisch aus dem Helper
            refreshGameInfo();
            HelperSync.pull(this, c -> { if (c.ok) renderGames(); });
        }
        for (int k = 0; k < TAB_CLOSE; k++) {     // gewählt: orange; sonst dunkle Taste mit Rand
            tabButtons[k].setBackground(k == i ? Ui.box(this, Ui.ACCENT, 0) : Ui.box(this, Ui.GREY, Ui.MUTED));
            tabButtons[k].setTextColor(k == i ? Ui.BG : Ui.TEXT);
        }
        if (i == TAB_REMOTE) remotePage.show();
        if (i == TAB_DECK) deckPage.show();
        if (i == TAB_NULIGA) nuligaPage.show();
        if (i == TAB_SETTINGS) settingsPage.onResume();
        if (i == TAB_VOLUME) { novaPanel.show(); hallPanel.show(); } else { novaPanel.hide(); hallPanel.hide(); }
    }

    private void hideKeyboard() {
        View f = getCurrentFocus();
        if (f == null) return;
        InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(f.getWindowToken(), 0);
        f.clearFocus();
    }

    @Override
    public void settingsSaved() {
        prefs = new Prefs(this);
        failures = 0;
        applyFullscreen();
        novaPanel.configure();
        hallPanel.configure();
        if (prefs.host().isEmpty()) startScan();
        refreshGameInfo();
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        settingsPage.onActivityResult(req, result, data);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShared(intent);
    }

    /** Geteilter ScoreIn-Link (Browser → Teilen → diese App): Tokens übernehmen und Tab öffnen. */
    private void handleShared(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        intent.setAction(Intent.ACTION_MAIN);           // nicht beim Drehen erneut auswerten
        ScoreInLinks.Parsed p = ScoreInLinks.parse(text);
        if (!p.any()) {
            Toast.makeText(this, "Kein ScoreIn-Link erkannt (…:5174/…studioToken=… oder …#/deck?token=…)",
                    Toast.LENGTH_LONG).show();
            return;
        }
        prefs.applyLink(p);
        prefs = new Prefs(this);
        settingsPage.reloadValues();
        // im PC-Helper speichern (gilt dann für alle Tablets)
        java.util.List<String> kv = new java.util.ArrayList<>();
        if (!p.studioToken.isEmpty()) { kv.add("studioToken"); kv.add(p.studioToken); }
        if (!p.deckToken.isEmpty()) { kv.add("deckToken"); kv.add(p.deckToken); }
        if (p.port > 0) { kv.add("siPort"); kv.add(Integer.toString(p.port)); }
        final String what = !p.deckToken.isEmpty() ? "Spielsteuerung" : "ScoreIn Fernbedienung";
        HelperSync.push(this, c -> Toast.makeText(this, c.ok ? what + " eingerichtet (im PC-Helper gespeichert)"
                : what + " eingerichtet, aber nicht im PC-Helper gespeichert: " + c.error, Toast.LENGTH_LONG).show(),
                kv.toArray(new String[0]));
        WebPage page = !p.deckToken.isEmpty() ? deckPage : remotePage;
        selectTab(!p.deckToken.isEmpty() ? TAB_DECK : TAB_REMOTE);
        page.reload();
    }

    @Override
    public void onBackPressed() {
        if (tab == TAB_REMOTE && remotePage.goBack()) return;
        if (tab == TAB_DECK && deckPage.goBack()) return;
        if (tab == TAB_NULIGA && nuligaPage.goBack()) return;
        if (tab != TAB_DECK) { selectTab(TAB_DECK); return; }
        super.onBackPressed();
    }

    /** Nach einem Neustart von ScoreIn die Webseiten neu verbinden. */
    private void reloadWebPagesSoon() {
        ui.postDelayed(() -> {
            if (remotePage.loaded()) remotePage.reload();
            if (deckPage.loaded()) deckPage.reload();
        }, 2000);
    }

    // ------------------------------------------------------------------ Tab „Lautstärke“

    /** Maße für Tablet/Handy aus der Fenstergröße (dp). */
    private int shortSide() {
        Configuration cfg = getResources().getConfiguration();
        return Math.min(cfg.screenWidthDp, cfg.screenHeightDp);
    }

    /** Inhalt mittig, auf großen Bildschirmen höchstens maxDp breit. */
    private View centered(View inner, int maxDp) {
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(Ui.BG);
        int w = Math.min(getResources().getConfiguration().screenWidthDp, maxDp);
        f.addView(inner, new FrameLayout.LayoutParams(Ui.dp(this, w), FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_HORIZONTAL));
        return f;
    }

    private View buildVolumePage() {
        int ss = shortSide();
        boolean tablet = ss >= 600;
        int pad = Ui.dp(this, tablet ? 28 : 12);
        int gap = Ui.dp(this, tablet ? 8 : 4);
        int btn = tablet ? 34 : 24;                                                     // Tastenschrift (dp)
        int btnH = tablet ? Ui.clamp(ss / 7, 80, 120) : Ui.clamp(ss / 6, 56, 90);      // Tastenhöhe (dp)

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, gap, pad, pad);

        // --- Lautstärke Hallen-PC ---
        tvMuted = Ui.text(this, "", tablet ? 18 : 14, Ui.MUTED, false);
        tvMuted.setOnClickListener(v -> { if (prefs.autoMode()) startScan(); });       // Antippen = PC neu suchen
        root.addView(Ui.sectionHead(this, "Lautstärke Hallen-PC",
                "Hiermit wird die Lautstärke der Audiowiedergabe vom Hallen-PC gesteuert, auch z. B. die Hallen-Hupe.",
                tvMuted, tablet));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        bMute = Ui.autosize(Ui.button(this, "Mute", btn, Ui.BLUE, Ui.TEXT), 14, btn);
        bDown = Ui.autosize(Ui.button(this, "–", btn, Ui.BLUE, Ui.TEXT), 14, (int) (btn * 1.4f));
        bUp = Ui.autosize(Ui.button(this, "+", btn, Ui.BLUE, Ui.TEXT), 14, (int) (btn * 1.4f));
        bMax = Ui.autosize(Ui.button(this, "100 %", btn, Ui.BLUE, Ui.TEXT), 14, btn);
        bMute.setOnClickListener(v -> command("mute"));
        bDown.setOnClickListener(v -> command("down"));
        bUp.setOnClickListener(v -> command("up"));
        bMax.setOnClickListener(v -> command("max"));
        // 5. Rechteck: tatsächliche Lautstärke in %
        tvVolume = Ui.autosize(Ui.text(this, "– %", btn, Ui.MUTED, true), 14, (int) (btn * 1.2f));
        tvVolume.setGravity(Gravity.CENTER);
        tvVolume.setBackground(Ui.box(this, Ui.CARD, Ui.LINE));
        for (TextView b : new TextView[] { bMute, bDown, bUp, bMax, tvVolume }) {
            b.setPadding(gap, gap, gap, gap);
            b.setMaxLines(1);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(gap, gap, gap, gap);
            row.addView(b, lp);
        }
        root.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, btnH)));

        // --- LED-Wand ---
        addDivider(root, gap);
        root.addView(novaPanel.build(tablet), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // --- Hallen-TV ---
        addDivider(root, gap);
        root.addView(hallPanel.build(tablet, btnH, gap), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(new View(this), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(root);
        return centered(sv, 1100);
    }

    private void addDivider(LinearLayout root, int gap) {
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        dl.setMargins(0, gap * 3, 0, gap * 3);
        root.addView(Ui.divider(this), dl);
    }

    private View buildGamePage() {
        int ss = shortSide();
        boolean tablet = ss >= 600;
        boolean wide = getResources().getConfiguration().screenWidthDp > getResources().getConfiguration().screenHeightDp;
        int pad = Ui.dp(this, tablet ? 28 : 12);
        int gap = Ui.dp(this, tablet ? 12 : 6);
        int btn = tablet ? 44 : 30;
        int btnH = tablet ? Ui.clamp(ss / 4, 130, 200) : Ui.clamp(ss / 4, 80, 140);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, gap, pad, gap);                  // ohne Scrollen: Tasten teilen sich die Resthöhe
        tvGameTitle = Ui.text(this, gameTitle, tablet ? 22 : 18, Ui.TEXT, true);
        tvGameTitle.setGravity(Gravity.CENTER);
        tvGameTitle.setMaxLines(2);
        root.addView(tvGameTitle);
        root.addView(new View(this), new LinearLayout.LayoutParams(1, gap));

        // zwei Reihen mit je drei gleich großen Tasten: links die festen Spielzeiten, rechts die eigene
        int[][] rows = { { 0, 1, GAME_MIN.length }, { 2, 3, GAME_MIN.length + 1 } };
        for (int[] r : rows) {
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            root.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            for (int i : r) {
                final int idx = i;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
                lp.setMargins(gap, gap, gap, gap);
                if (i > GAME_MIN.length) {                      // Drehrad statt „Minuten wählen …“
                    bTimeSet = new MinuteWheel(this);
                    bTimeSet.setValue(prefs.customMin());
                    bTimeSet.setListener(new MinuteWheel.Listener() {
                        @Override public void changed(int v) { prefs.setCustomMin(v); renderGames(); }
                        @Override public void released(int v) {
                            prefs.setCustomMin(v);
                            renderGames();
                            HelperSync.push(MainActivity.this, c -> { if (!c.ok) Toast.makeText(MainActivity.this,
                                    "Spielzeit nicht im PC-Helper gespeichert: " + c.error, Toast.LENGTH_LONG).show(); },
                                    "gameMin", Integer.toString(v));   // gilt dann auch für das Stream Deck
                        }
                        @Override public void tapped() { askCustomMinutes(); }
                    });
                    line.addView(bTimeSet, lp);
                    continue;
                }
                Button b = Ui.autosize(Ui.button(this, "", btn, Ui.TEAL, Ui.TEXT), 14, btn);
                b.setPadding(gap, gap, gap, gap);
                b.setMaxLines(2);
                bGame[i] = b;
                b.setOnClickListener(v -> startGame(idx));
                line.addView(b, lp);
            }
        }

        // Statusanzeige (kompakt, damit nichts gescrollt werden muss): Schritt, Balken, Meldung
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.box(this, Ui.CARD, Ui.LINE));
        card.setPadding(gap * 2, gap, gap * 2, gap);
        tvStep = Ui.text(this, "", tablet ? 16 : 14, Ui.TEXT, true);
        tvStep.setSingleLine(true);
        tvStep.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(tvStep);
        planBox = new LinearLayout(this);                     // Schritte in Spalten, mit Haken
        planBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.setMargins(0, gap / 2, 0, 0);
        card.addView(planBox, bp);
        tvPc = Ui.text(this, "", tablet ? 13 : 12, Ui.MUTED, false);          // Verbindung zum PC
        tvPc.setSingleLine(true);
        tvPc.setEllipsize(TextUtils.TruncateAt.END);
        tvPc.setOnClickListener(v -> { if (prefs.autoMode()) startScan(); });
        card.addView(tvPc, 0);
        mirrorPc();
        tvGame = Ui.text(this, "", tablet ? 13 : 12, Ui.MUTED, false);
        tvGame.setMaxLines(2);
        tvGame.setEllipsize(TextUtils.TruncateAt.END);
        tvGame.setPadding(0, gap / 2, 0, 0);
        card.addView(tvGame);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.setMargins(gap, gap, gap, 0);
        root.addView(card, cp);
        renderPlan();
        return centered(root, 900);
    }

    /** Nach dem Neuaufbau den letzten Stand wieder anzeigen. */
    private void restoreUi() {
        tvGame.setText(gameMsg);
        tvGame.setTextColor(gameMsgColor);
        tvGame.setVisibility(gameMsg.isEmpty() ? View.GONE : View.VISIBLE);
        if (lastResult != null) show(lastHost, lastResult, true);
        else tvStatus.setText(prefs.host().isEmpty() ? "" : "PC " + prefs.host() + " …");
        showUpdate();
    }

    private void setGameMsg(String msg, int color) {
        gameMsg = msg;
        gameMsgColor = color;
        tvGame.setText(msg);
        tvGame.setTextColor(color);
        tvGame.setVisibility(msg == null || msg.isEmpty() ? View.GONE : View.VISIBLE);
    }

    // ---------- App-Update ----------

    private void onUpdateState(String msg, int color, Updater.Info avail) {
        updateAvail = avail;
        updateMsg = avail != null ? msg : "";
        showUpdate();
    }

    private void showUpdate() {
        if (tvUpdate == null) return;
        if (updateAvail == null) {
            tvUpdate.setVisibility(View.GONE);
            return;
        }
        String text = updateMsg.startsWith("Neue Version") || updateMsg.isEmpty()
                ? "Update auf Version " + updateAvail.versionName + " verfügbar – hier antippen zum Installieren"
                : updateMsg;
        tvUpdate.setText(text);
        tvUpdate.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        prefs = new Prefs(this);                // Einstellungen können sich geändert haben
        applyFullscreen();
        if (prefs.keepScreenOn()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        visible = true;
        failures = 0;
        remotePage.onResume();
        deckPage.onResume();
        nuligaPage.onResume();
        if (tab == TAB_SETTINGS) settingsPage.onResume();
        if (tab == TAB_VOLUME) { novaPanel.show(); hallPanel.show(); }
        if (prefs.host().isEmpty()) startScan();
        ui.post(poller);
        if (gameRunning) ui.post(gamePoller);
        else refreshGameInfo();
        // App-Update
        String im = prefs.updateMsg();
        if (!im.isEmpty()) { updateMsg = im; prefs.setUpdateMsg(""); }
        updateAvail = UpdateFlow.cached(this);
        showUpdate();
        UpdateFlow.autoCheck(this, this::onUpdateState);
    }

    @Override
    protected void onStop() {
        super.onStop();
        settingsPage.forgetToken();             // GitHub-Token nie liegen lassen
    }

    @Override
    protected void onPause() {
        super.onPause();
        remotePage.onPause();
        deckPage.onPause();
        nuligaPage.onPause();
        novaPanel.hide();
        hallPanel.hide();
        visible = false;
        ui.removeCallbacks(poller);
        ui.removeCallbacks(gamePoller);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        remotePage.destroy();
        deckPage.destroy();
        nuligaPage.destroy();
        novaPanel.destroy();
        hallPanel.destroy();
        net.shutdownNow();
    }

    private final Runnable poller = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            if (!scanning.get() && !prefs.host().isEmpty() && pollBusy.compareAndSet(false, true)) {
                final String host = prefs.host();
                final int port = prefs.port();
                final String key = prefs.key();
                net.execute(() -> {
                    HelperClient.Result r = HelperClient.send(host, port, key, "status", 1500, 2000);
                    pollBusy.set(false);
                    ui.post(() -> show(host, r, false));
                });
            }
            ui.postDelayed(this, POLL_MS);
        }
    };

    private void command(String cmd) {
        final String host = prefs.host();
        if (host.isEmpty() || scanning.get()) return;
        final int port = prefs.port();
        final String key = prefs.key();
        net.execute(() -> {
            HelperClient.Result r = HelperClient.send(host, port, key, cmd, 1500, 2500);
            ui.post(() -> show(host, r, true));
        });
    }

    private void show(String host, HelperClient.Result r, boolean fromCommand) {
        lastHost = host;
        lastResult = r;
        syncWidget(r);
        if (r.ok) {
            failures = 0;
            tvStatus.setText("PC " + host + ":" + prefs.port() + " · verbunden" + (prefs.autoMode() ? " (automatisch gefunden)" : ""));
            tvStatus.setTextColor(Ui.MUTED);
            tvVolume.setText(r.muted ? "STUMM" : r.volume + " %");
            tvVolume.setTextColor(r.muted ? Ui.BAD : Ui.OK);
            tvMuted.setText("verbunden · " + (r.muted ? "STUMM" : "Ton an"));
            tvMuted.setTextColor(r.muted ? Ui.BAD : Ui.OK);
            Ui.recolor(bMute, r.muted ? Ui.RED : Ui.BLUE);
            bMute.setText(r.muted ? "Ton an" : "Mute");
            boolean wasConnected = connected;
            setButtonsEnabled(true);
            if (!wasConnected && !gameRunning) {
                refreshGameInfo();
                HelperSync.pull(this, c -> { if (c.ok) renderGames(); });   // Einstellungen aus dem Helper
            }
            return;
        }
        failures++;
        String why = r.isHelper ? HelperClient.explain(r) : r.error;
        tvStatus.setText("PC " + host + ": " + why);
        tvStatus.setTextColor(Ui.BAD);
        tvMuted.setText("nicht erreichbar – " + why + (prefs.autoMode() ? " (antippen = neu suchen)" : ""));
        tvMuted.setTextColor(Ui.BAD);
        tvVolume.setText("– %");
        tvVolume.setTextColor(Ui.MUTED);
        setButtonsEnabled(false);
        // Im Automatik-Modus nach einigen Fehlversuchen neu suchen (IP des PCs geändert?)
        if (!r.isHelper && prefs.autoMode() && failures >= 3 && !fromCommand) startScan();
    }

    /** Widget auf dem Startbildschirm mit dem aktuellen Stand versorgen. */
    private void syncWidget(HelperClient.Result r) {
        final Context c = getApplicationContext();
        net.execute(() -> {
            if (!VolumeWidget.hasWidgets(c)) return;
            WidgetState w = WidgetState.load(c);
            if (w.apply(r)) { w.save(c); VolumeWidget.renderAll(c); }
            else w.save(c);
        });
    }

    private void widgetGame(int phase, int idx, String msg) {
        final Context c = getApplicationContext();
        net.execute(() -> {
            if (!VolumeWidget.hasWidgets(c)) return;
            WidgetState w = WidgetState.load(c);
            w.setGame(phase, idx, msg);
            w.save(c);
            VolumeWidget.renderAll(c);
            if (phase == WidgetState.G_BUSY) VolumeWidget.scheduleGameJob(c);   // Widget verfolgt den Start selbst weiter
        });
    }

    private void setButtonsEnabled(boolean on) {
        connected = on;
        for (Button b : new Button[] { bMute, bDown, bUp, bMax }) {
            b.setEnabled(on);
            b.setAlpha(on ? 1f : 0.4f);
        }
        renderGames();
    }

    // ---------- ScoreIn mit Spiel starten ----------

    /** Tasten einfärben: türkis = bereit, gelb = startet, grün = gestartet, rot = Fehler, grau = gesperrt. */
    private void renderGames() {
        if (bGame[0] == null) return;
        long now = System.currentTimeMillis();
        boolean showResult = gameShown >= 0 && !gameRunning && resultUntil > now;
        for (int i = 0; i < bGame.length; i++) {
            Button b = bGame[i];
            int m = gameMinutes(i);
            String label = "2 × " + m + "\nMin.";
            int bg = Ui.TEAL, fg = Ui.TEXT;
            boolean enabled = connected && !gameRunning;
            if (gameRunning && i == gameMin) {
                bg = Ui.YELLOW; fg = Ui.DARK;
                label = "2 × " + m + "\nstartet …";
            } else if (showResult && i == gameShown) {
                bg = resultOk ? Ui.GREEN : Ui.RED;
                label = "2 × " + m + (resultOk ? "\n✓ gestartet" : "\n✗ Fehler");
                fg = Ui.TEXT;
            }
            if (i == GAME_MIN.length) {                      // einstellbare Taste: orangener Rahmen nur um die Zahl
                android.text.SpannableString sp = new android.text.SpannableString(label);
                int a = label.indexOf("× ") + 2;                 // Zahl hinter „× “ (nicht die vordere 2, z. B. bei 2 × 2)
                if (a >= 2) sp.setSpan(new Ui.BoxSpan(this, Ui.ACCENT), a, a + String.valueOf(m).length(), 0);
                b.setText(sp);
            } else b.setText(label);
            b.setTextColor(fg);
            if (i == curMatch()) b.setBackground(Ui.framed(this, bg, LIGHT_GREEN, 4));     // so ist das Spiel eingestellt
            else Ui.recolor(b, bg);
            b.setEnabled(enabled);
            b.setAlpha(enabled || (gameRunning && i == gameMin) || (showResult && i == gameShown) ? 1f : 0.4f);
        }
        if (bTimeSet != null) {
            bTimeSet.setValue(prefs.customMin());
            bTimeSet.setEnabled(!gameRunning);
            bTimeSet.setAlpha(gameRunning ? 0.4f : 1f);
        }
        renderPlan();
    }

    private boolean resultOk;
    private long resultUntil;

    /** Taste gedrückt: läuft die Spieluhr, erst nachfragen (der Helper würde sie anhalten). */
    private void startGame(int idx) {
        final String host = prefs.host();
        if (host.isEmpty() || gameRunning || !connected || clockAsk) return;
        clockAsk = true;
        final int port = prefs.port();
        final String key = prefs.key();
        net.execute(() -> {
            HelperClient.ScoreInStatus st = HelperClient.scoreInStatus(host, port, key);
            ui.post(() -> {
                clockAsk = false;
                if (!st.ok || !st.clockRunning) { startGameNow(idx); return; }
                new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle("Die Spieluhr läuft!")
                        .setMessage("In ScoreIn läuft gerade ein Spiel. Der Start hält die Uhr an, setzt das Spiel "
                                + (st.game.isEmpty() ? "" : "„" + st.game + "“ ") + "auf 2 × " + gameMinutes(idx)
                                + " Minuten und – je nach Einstellung im Helper – zurück.\n\nWirklich starten?")
                        .setPositiveButton("Uhr anhalten und starten", (d, w) -> startGameNow(idx))
                        .setNegativeButton("Abbrechen", null)
                        .show();
            });
        });
    }

    private void startGameNow(int idx) {
        final String host = prefs.host();
        if (host.isEmpty() || gameRunning || !connected) return;
        gameRunning = true;
        planDone = false;
        stepText = ""; stepNo = 0; stepCount = 0;
        gameMin = idx;
        gameShown = idx;
        gameT0 = System.currentTimeMillis();
        setGameMsg("Auftrag wird gesendet …", Ui.ACCENT);
        widgetGame(WidgetState.G_BUSY, idx, "ScoreIn startet (aus der App) …");
        renderGames();
        final int port = prefs.port();
        final String key = prefs.key();
        final int min = gameMinutes(idx);
        net.execute(() -> {
            HelperClient.Result r = HelperClient.startGame(host, port, key, min);
            ui.post(() -> {
                if (!r.ok) {
                    finishGame(false, r.isHelper ? HelperClient.explain(r) : r.error);
                    return;
                }
                setGameMsg("Auftrag an den PC gesendet", Ui.MUTED);
                ui.postDelayed(gamePoller, 300);
            });
        });
    }

    private final Runnable gamePoller = new Runnable() {
        @Override public void run() {
            if (!gameRunning || !visible) return;
            long el = System.currentTimeMillis() - gameT0;
            if (el > GAME_TIMEOUT_MS) {
                finishGame(false, "keine Rückmeldung vom Helper (Zeitüberschreitung)");
                return;
            }
            if (gamePollBusy.compareAndSet(false, true)) {
                final String host = prefs.host();
                final int port = prefs.port();
                final String key = prefs.key();
                net.execute(() -> {
                    HelperClient.ScoreInStatus st = HelperClient.scoreInStatus(host, port, key);
                    gamePollBusy.set(false);
                    ui.post(() -> {
                        if (!gameRunning) return;
                        takePlan(st);
                        if (st.ok && !st.busy) {
                            finishGame(st.lastOk, st.last.isEmpty() ? (st.lastOk ? "gestartet" : "fehlgeschlagen") : st.last);
                            return;
                        }
                        setGameMsg("läuft seit " + (System.currentTimeMillis() - gameT0) / 1000 + " s", Ui.MUTED);
                    });
                });
            }
            ui.postDelayed(this, GAME_POLL_MS);
        }
    };

    /** Kurzname eines Schritts für das Raster (sonst der Text des Helpers). */
    private String shortStep(String[] s) {
        switch (s[0]) {
            case "scorein": return "ScoreIn bereit";
            case "api": return "Studio-API";
            case "clock": return "Uhr anhalten";
            case "half": return "Spielzeit setzen";
            case "open": return "Spiel öffnen";
            case "reset": return "Zurücksetzen";
            case "blackout": return "Black-Out aus";
            case "led": return "LED-Wand hell";
            case "preset": return "LED-Preset";
            case "hotkey": {                                   // Hotkey (Name der im Helper gewählten Vorlage)
                int a = s[1].indexOf('„'), b = s[1].indexOf('“', a + 1);
                return a >= 0 && b > a ? "Hotkey (" + s[1].substring(a + 1, b) + ")" : "Hotkey";
            }
            default: return s[1];
        }
    }

    /** Status: Schritte in Spalten (✓ erledigt, ✗ nicht positiv/nicht erreicht, ▶ läuft, ○ offen),
     *  darunter eine Zeile mit dem laufenden Schritt bzw. dem Ergebnis. */
    private void renderPlan() {
        if (tvStep == null) return;
        boolean running = gameRunning || pcBusy;
        boolean tablet = shortSide() >= 600;
        boolean showRes = running || planDone;
        planBox.removeAllViews();
        int cols = tablet ? 5 : 2;
        LinearLayout row = null;
        for (int k = 0; k < plan.size(); k++) {
            if (k % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                planBox.addView(row);
            }
            String key = plan.get(k)[0], r = showRes ? results.get(key) : null;
            String mark = "○";
            int col = Ui.MUTED;
            boolean bold = false;
            if ("ok".equals(r))        { mark = "✓"; col = Ui.OK; }
            else if ("fail".equals(r)) { mark = "✗"; col = Ui.BAD; bold = true; }
            else if (running && key.equals(stageKey)) { mark = "▶"; col = Ui.ACCENT; bold = true; }
            else if (r != null || (planDone && !running)) { mark = "✗"; col = Ui.BAD; bold = true; }   // nicht positiv (z. B. nicht erreichbar)
            TextView tv = Ui.text(this, mark + " " + shortStep(plan.get(k)), tablet ? 14 : 12, col, bold);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setPadding(0, Ui.dp(this, 1), Ui.dp(this, 6), Ui.dp(this, 1));
            row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        if (row != null) for (int k = plan.size() % cols; k > 0 && k < cols; k++)   // letzte Zeile auffüllen
            row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        planBox.setVisibility(plan.isEmpty() ? View.GONE : View.VISIBLE);
        if (running) {
            String s = stepText.isEmpty() ? "Spiel wird gestartet …" : stepText;
            if (stepNo > 0 && stepCount > 0) s = stepNo + "/" + stepCount + "  " + s;
            tvStep.setText("▶  " + s);
            tvStep.setTextColor(Ui.ACCENT);
        } else if (planDone) {
            tvStep.setText(resultOk ? "✓  Spiel gestartet" : "✗  Start fehlgeschlagen");
            tvStep.setTextColor(resultOk ? Ui.OK : Ui.BAD);
        } else {
            tvStep.setText(connected ? (plan.isEmpty() ? "Bereit" : "Bereit – diese Schritte macht der PC beim Start:")
                    : "PC-Helper nicht erreichbar");
            tvStep.setTextColor(connected ? Ui.TEXT : Ui.MUTED);
        }
    }

    private void mirrorPc() {
        if (tvPc == null || tvStatus == null) return;
        tvPc.setText(tvStatus.getText());
        tvPc.setTextColor(tvStatus.getCurrentTextColor());
    }

    private void takePlan(HelperClient.ScoreInStatus st) {
        if (!st.ok) return;
        pcBusy = st.busy;
        if (!st.busy && st.gameHalf > 0 && st.gameHalf != curHalf) { takePlanHalf = st.gameHalf; ui.post(() -> takeGameHalf(takePlanHalf)); }
        if (!st.plan.isEmpty()) plan = st.plan;
        results = st.results;
        stageKey = st.stage;
        stepText = st.stageText;
        stepNo = st.step;
        stepCount = st.steps;
        if (stepText.isEmpty() && !st.stage.isEmpty()) {     // Helper ohne stageText: Text aus dem Ablauf
            for (int k = 0; k < st.plan.size(); k++)
                if (st.plan.get(k)[0].equals(st.stage)) { stepText = st.plan.get(k)[1] + " …"; stepNo = k + 1; }
            stepCount = st.plan.size();
        }
        if (results.isEmpty() && st.busy && stepNo > 0) {   // Helper ohne Einzelergebnisse: frühere Schritte gelten als erledigt
            results = new java.util.HashMap<>();
            for (int k = 0; k < stepNo - 1 && k < plan.size(); k++) results.put(plan.get(k)[0], "ok");
        }
        renderPlan();
    }

    /** Minuten je Halbzeit für Taste idx (0–3 fest, 4 = eigene Spielzeit). */
    /** Helles Grün: Rahmen der Taste, die der Spielzeit des eingestellten Spiels entspricht. */
    private static final int LIGHT_GREEN = android.graphics.Color.parseColor("#8EF0A8");
    private int curHalf, takePlanHalf;
    private boolean clockAsk;               // Abfrage „läuft die Uhr?“ unterwegs                    // Minuten je Halbzeit des eingestellten Spiels (0 = unbekannt)

    /** Taste, die dem eingestellten Spiel entspricht (feste Zeiten zuerst), sonst -1. */
    private int curMatch() {
        if (curHalf <= 0) return -1;
        for (int i = 0; i <= GAME_MIN.length; i++) if (gameMinutes(i) == curHalf) return i;
        return -1;
    }

    /** Spielzeit des Spiels übernehmen; gibt es sie nicht als Taste, bekommt die einstellbare Taste diese Zeit. */
    private void takeGameHalf(int half) {
        if (half <= 0 || half > 99) return;
        curHalf = half;
        boolean preset = false;
        for (int m : GAME_MIN) preset |= m == half;
        if (!preset && prefs.customMin() != half) {
            prefs.setCustomMin(half);
            HelperSync.push(this, null, "gameMin", Integer.toString(half));
        }
        renderGames();
    }

    private int gameMinutes(int idx) {
        return idx < GAME_MIN.length ? GAME_MIN[idx] : prefs.customMin();
    }

    /** Eigene Spielzeit wählen: 1 bis 99 Minuten je Halbzeit (ungültige Werte sind nicht wählbar). */
    private void askCustomMinutes() {
        final android.widget.NumberPicker np = new android.widget.NumberPicker(this);
        np.setMinValue(1);
        np.setMaxValue(99);
        np.setValue(prefs.customMin());
        np.setWrapSelectorWheel(false);
        np.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        FrameLayout f = new FrameLayout(this);
        f.setPadding(0, Ui.dp(this, 12), 0, 0);
        f.addView(np, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Minuten je Halbzeit für die Taste „2 × …“")
                .setMessage("2 × … Minuten (1 bis 99). Über 45 Minuten braucht streamdeck-helper.exe ab 2.5.")
                .setView(f)
                .setPositiveButton("OK", (d, w) -> {
                    int m = np.getValue();
                    if (m < 1 || m > 99) return;
                    prefs.setCustomMin(m);
                    renderGames();
                    HelperSync.push(this, c -> { if (!c.ok) Toast.makeText(this, "Spielzeit nicht im PC-Helper gespeichert: " + c.error, Toast.LENGTH_LONG).show(); },
                            "gameMin", Integer.toString(m));   // gilt dann auch für das Stream Deck
                    Toast.makeText(this, "Eigene Spielzeit: 2 × " + m + " Minuten", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void finishGame(boolean ok, String msg) {
        gameRunning = false;
        planDone = true;
        pcBusy = false;
        ui.postDelayed(() -> { if (!gameRunning) { planDone = false; renderPlan(); } }, GAME_SHOW_MS);
        ui.removeCallbacks(gamePoller);
        resultOk = ok;
        resultUntil = System.currentTimeMillis() + GAME_SHOW_MS;
        setGameMsg(ok ? "✓ " + msg : "✗ " + msg, ok ? Ui.OK : Ui.BAD);
        widgetGame(ok ? WidgetState.G_DONE : WidgetState.G_ERROR, gameMin, ok ? "✓ " + msg : "✗ " + msg);
        refreshGameInfo();                          // Endergebnis je Schritt holen
        if (ok) reloadWebPagesSoon();
        renderGames();
        ui.postDelayed(this::renderGames, GAME_SHOW_MS + 100);
    }

    /** Eingestelltes Spiel und laufenden Auftrag beim Helper abfragen (z.B. nach App-Start). */
    private void refreshGameInfo() {
        final String host = prefs.host();
        if (host.isEmpty()) return;
        final int port = prefs.port();
        final String key = prefs.key();
        net.execute(() -> {
            HelperClient.ScoreInStatus st = HelperClient.scoreInStatus(host, port, key);
            ui.post(() -> {
                if (!gameRunning) {
                    boolean was = pcBusy;
                    takePlan(st);
                    if (st.ok && st.busy) setGameMsg("am PC gestartet (Stream Deck oder Menü)", Ui.MUTED);
                    else if (was && st.ok) setGameMsg((st.lastOk ? "✓ " : "✗ ") + st.last, st.lastOk ? Ui.OK : Ui.BAD);
                }
                if (st.ok) {
                    if (!st.game.isEmpty()) {
                        gameTitle = "ScoreIn mit Spiel „" + st.game + "“ starten";
                        tvGameTitle.setText(gameTitle);
                    }
                    if (st.busy && !gameRunning && visible)  // vom Stream Deck oder Menü ausgelöst: Schritte mitverfolgen
                        ui.postDelayed(this::refreshGameInfo, GAME_POLL_MS);
                } else if (st.error.contains("2.0")) {
                    setGameMsg("Für den Spielstart muss am PC streamdeck-helper.exe ab Version 2.0 laufen "
                            + "(das PowerShell-Skript kann das nicht).", Ui.MUTED);
                }
            });
        });
    }

    private void startScan() {
        if (!prefs.autoMode() || !scanning.compareAndSet(false, true)) return;
        failures = 0;
        final String me = Discovery.localIPv4();
        final String prefix = Discovery.prefixOf(me);
        if (prefix == null) {
            scanning.set(false);
            tvStatus.setText("Kein WLAN – bitte mit dem Netz des ScoreIn-PCs verbinden");
            tvStatus.setTextColor(Ui.BAD);
            return;
        }
        tvStatus.setText("Suche den ScoreIn-PC im WLAN (" + prefix + ".x) …");
        tvStatus.setTextColor(Ui.ACCENT);
        setButtonsEnabled(false);
        final int port = prefs.port();
        final String key = prefs.key();
        new Thread(() -> {
            Discovery.Found f = Discovery.scan(prefix, port, key, me);
            ui.post(() -> {
                scanning.set(false);
                if (f == null) {
                    tvStatus.setText("Kein PC mit Helper gefunden – läuft das Skript am PC? Firewall freigegeben? "
                            + "(Einstellungen → Helper-Skript)");
                    tvStatus.setTextColor(Ui.BAD);
                    return;
                }
                prefs.setFoundHost(f.host);
                show(f.host, f.result, false);
            });
        }, "suche").start();
    }
}
