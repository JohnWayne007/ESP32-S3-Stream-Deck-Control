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
import android.widget.SeekBar;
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

    static final int TAB_BOARD = 0, TAB_VOLUME = 1, TAB_GAME = 2, TAB_REMOTE = 3, TAB_DECK = 4, TAB_NULIGA = 5,
            TAB_SETTINGS = 6, TAB_CLOSE = 7;
    private static final String[] TAB_NAMES =
            { "Stream Deck", "Lautstärke", "Spiel einstellen", "ScoreIn Fernbedienung", "Spielsteuerung", "NuLiga Import", "Einstellungen",
              "Schließen" };
    private final View[] pages = new View[TAB_CLOSE];
    private LinearLayout statusBox;
    private final Button[] tabButtons = new Button[TAB_NAMES.length];
    private int tab = TAB_BOARD;                     // beim Öffnen der App immer „Stream Deck“ (ab 5.1)
    private DeckBoard board;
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
    private SeekBar seek;
    private Button bMute, bDown, bUp, bMax;

    // ScoreIn mit Spiel starten
    private static final int[] GAME_MIN = { 15, 20, 25, 30 };
    private static final int GAME_POLL_MS = 1000, GAME_TIMEOUT_MS = 150000, GAME_SHOW_MS = 20000;
    private final Button[] bGame = new Button[GAME_MIN.length];
    private TextView tvGameTitle, tvGame;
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
        board = new DeckBoard(this);
        pages[TAB_BOARD] = board.view();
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

    /** Tab wählen; „NuLiga Import“ und „Einstellungen“ erst nach Bestätigung. */
    private void requestTab(int i) {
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
        for (int k = 0; k < TAB_CLOSE; k++) {     // gewählt: orange; sonst dunkle Taste mit Rand
            tabButtons[k].setBackground(k == i ? Ui.box(this, Ui.ACCENT, 0) : Ui.box(this, Ui.GREY, Ui.MUTED));
            tabButtons[k].setTextColor(k == i ? Ui.BG : Ui.TEXT);
        }
        if (i == TAB_REMOTE) remotePage.show();
        if (i == TAB_DECK) deckPage.show();
        if (i == TAB_NULIGA) nuligaPage.show();
        if (i == TAB_BOARD) board.show(); else board.hide();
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
        Toast.makeText(this, !p.deckToken.isEmpty() ? "Spielsteuerung eingerichtet" : "ScoreIn Fernbedienung eingerichtet",
                Toast.LENGTH_LONG).show();
        WebPage page = !p.deckToken.isEmpty() ? deckPage : remotePage;
        selectTab(!p.deckToken.isEmpty() ? TAB_DECK : TAB_REMOTE);
        page.reload();
    }

    @Override
    public void onBackPressed() {
        if (tab == TAB_REMOTE && remotePage.goBack()) return;
        if (tab == TAB_DECK && deckPage.goBack()) return;
        if (tab == TAB_NULIGA && nuligaPage.goBack()) return;
        if (tab != TAB_BOARD) { selectTab(TAB_BOARD); return; }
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
        int gap = Ui.dp(this, tablet ? 10 : 5);
        int big = tablet ? Ui.clamp(ss / 4, 110, 200) : Ui.clamp(ss / 3, 64, 140);   // Prozentanzeige (dp)
        int btn = tablet ? 40 : 28;                                                     // Tastenschrift (dp)
        int btnH = tablet ? Ui.clamp(ss / 5, 110, 160) : Ui.clamp(ss / 5, 64, 110);    // Tastenhöhe (dp)
        if (prefs.novaOn()) btnH = btnH * 3 / 4;                                       // Platz für die LED-Wand
        if (prefs.hallOn()) btnH = btnH * 7 / 8;                                       // Platz für das Hallen-TV

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, gap, pad, pad);

        tvVolume = Ui.autosize(Ui.text(this, "– %", big, Ui.TEXT, true), 28, big);
        tvVolume.setGravity(Gravity.CENTER);
        tvVolume.setMaxLines(1);
        root.addView(tvVolume, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 3));
        tvMuted = Ui.text(this, "", tablet ? 26 : 20, Ui.MUTED, true);
        tvMuted.setGravity(Gravity.CENTER);
        tvMuted.setMaxLines(1);
        root.addView(tvMuted, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        seek = new SeekBar(this);
        seek.setMax(100);
        seek.setPadding(Ui.dp(this, 28), Ui.dp(this, 14), Ui.dp(this, 28), Ui.dp(this, 14));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) tvVolume.setText(p + " %");
            }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                command("set?v=" + s.getProgress());
            }
        });
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                Ui.dp(this, tablet ? 72 : 56));
        sl.topMargin = gap * 2;
        root.addView(seek, sl);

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
        for (Button b : new Button[] { bMute, bDown, bUp, bMax }) {
            b.setPadding(gap, gap, gap, gap);
            b.setMaxLines(1);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(gap, gap, gap, gap);
            row.addView(b, lp);
        }
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, btnH));
        rl.topMargin = gap * 2;
        root.addView(row, rl);
        LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        nl.topMargin = gap * 3;
        root.addView(novaPanel.build(tablet), nl);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hl.topMargin = gap * 3;
        root.addView(hallPanel.build(tablet), hl);
        root.addView(new View(this), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        return centered(root, 1100);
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
        root.setPadding(pad, gap, pad, pad);
        tvGameTitle = Ui.text(this, gameTitle, tablet ? 26 : 20, Ui.TEXT, true);
        tvGameTitle.setGravity(Gravity.CENTER);
        tvGameTitle.setMaxLines(2);
        root.addView(tvGameTitle);
        TextView hint = Ui.text(this, "ScoreIn wird dabei am PC neu gestartet und das Spiel mit der gewählten Spielzeit geöffnet.",
                tablet ? 17 : 14, Ui.MUTED, false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, gap, 0, gap * 2);
        root.addView(hint);

        int perLine = wide || !tablet ? 2 : 2;
        LinearLayout line = null;
        for (int i = 0; i < GAME_MIN.length; i++) {
            if (i % perLine == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                root.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, btnH)));
            }
            final int idx = i;
            bGame[i] = Ui.autosize(Ui.button(this, "", btn, Ui.TEAL, Ui.TEXT), 14, btn);
            bGame[i].setPadding(gap, gap, gap, gap);
            bGame[i].setMaxLines(2);
            bGame[i].setOnClickListener(v -> startGame(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(gap, gap, gap, gap);
            line.addView(bGame[i], lp);
        }
        tvGame = Ui.text(this, "", tablet ? 20 : 16, Ui.MUTED, false);
        tvGame.setGravity(Gravity.CENTER);
        tvGame.setMaxLines(4);
        tvGame.setEllipsize(TextUtils.TruncateAt.END);
        tvGame.setPadding(gap, gap * 2, gap, 0);
        root.addView(tvGame);
        return centered(root, 900);
    }

    /** Nach dem Neuaufbau den letzten Stand wieder anzeigen. */
    private void restoreUi() {
        tvGame.setText(gameMsg);
        tvGame.setTextColor(gameMsgColor);
        if (lastResult != null) show(lastHost, lastResult, true);
        else tvStatus.setText(prefs.host().isEmpty() ? "" : "PC " + prefs.host() + " …");
        showUpdate();
    }

    private void setGameMsg(String msg, int color) {
        gameMsg = msg;
        gameMsgColor = color;
        tvGame.setText(msg);
        tvGame.setTextColor(color);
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
        if (tab == TAB_BOARD) board.show();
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
        board.hide();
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
        board.destroy();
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
            if (!dragging) {
                tvVolume.setText(r.volume + " %");
                seek.setProgress(Math.max(0, r.volume));
            }
            tvVolume.setTextColor(r.muted ? Ui.BAD : Ui.TEXT);
            tvMuted.setText(r.muted ? "STUMM" : "Ton an");
            tvMuted.setTextColor(r.muted ? Ui.BAD : Ui.OK);
            Ui.recolor(bMute, r.muted ? Ui.RED : Ui.BLUE);
            bMute.setText(r.muted ? "Ton an" : "Mute");
            boolean wasConnected = connected;
            setButtonsEnabled(true);
            if (!wasConnected && !gameRunning) refreshGameInfo();
            return;
        }
        failures++;
        String why = r.isHelper ? HelperClient.explain(r) : r.error;
        tvStatus.setText("PC " + host + ": " + why);
        tvStatus.setTextColor(Ui.BAD);
        tvMuted.setText("");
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
        seek.setEnabled(on);
        renderGames();
    }

    // ---------- ScoreIn mit Spiel starten ----------

    /** Tasten einfärben: türkis = bereit, gelb = startet, grün = gestartet, rot = Fehler, grau = gesperrt. */
    private void renderGames() {
        if (bGame[0] == null) return;
        long now = System.currentTimeMillis();
        boolean showResult = gameShown >= 0 && !gameRunning && resultUntil > now;
        for (int i = 0; i < GAME_MIN.length; i++) {
            Button b = bGame[i];
            String label = "2 × " + GAME_MIN[i] + "\nMin.";
            int bg = Ui.TEAL, fg = Ui.TEXT;
            boolean enabled = connected && !gameRunning;
            if (gameRunning && i == gameMin) {
                bg = Ui.YELLOW; fg = Ui.DARK;
                label = "2 × " + GAME_MIN[i] + "\nstartet …";
            } else if (showResult && i == gameShown) {
                bg = resultOk ? Ui.GREEN : Ui.RED;
                label = "2 × " + GAME_MIN[i] + (resultOk ? "\n✓ gestartet" : "\n✗ Fehler");
            }
            b.setText(label);
            b.setTextColor(fg);
            Ui.recolor(b, bg);
            b.setEnabled(enabled);
            b.setAlpha(enabled || (gameRunning && i == gameMin) || (showResult && i == gameShown) ? 1f : 0.4f);
        }
    }

    private boolean resultOk;
    private long resultUntil;

    private void startGame(int idx) {
        final String host = prefs.host();
        if (host.isEmpty() || gameRunning || !connected) return;
        gameRunning = true;
        gameMin = idx;
        gameShown = idx;
        gameT0 = System.currentTimeMillis();
        setGameMsg("Auftrag wird gesendet …", Ui.ACCENT);
        widgetGame(WidgetState.G_BUSY, idx, "ScoreIn startet (aus der App) …");
        renderGames();
        final int port = prefs.port();
        final String key = prefs.key();
        final int min = GAME_MIN[idx];
        net.execute(() -> {
            HelperClient.Result r = HelperClient.startGame(host, port, key, min);
            ui.post(() -> {
                if (!r.ok) {
                    finishGame(false, r.isHelper ? HelperClient.explain(r) : r.error);
                    return;
                }
                setGameMsg("ScoreIn wird neu gestartet und das Spiel mit 2 × " + min + " Min. geöffnet …", Ui.ACCENT);
                ui.postDelayed(gamePoller, 2000);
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
                        if (st.ok && !st.busy) {
                            finishGame(st.lastOk, st.last.isEmpty() ? (st.lastOk ? "gestartet" : "fehlgeschlagen") : st.last);
                            return;
                        }
                        setGameMsg("ScoreIn startet … " + (System.currentTimeMillis() - gameT0) / 1000 + " s", Ui.ACCENT);
                    });
                });
            }
            ui.postDelayed(this, GAME_POLL_MS);
        }
    };

    private void finishGame(boolean ok, String msg) {
        gameRunning = false;
        ui.removeCallbacks(gamePoller);
        resultOk = ok;
        resultUntil = System.currentTimeMillis() + GAME_SHOW_MS;
        setGameMsg(ok ? "✓ " + msg + " – am Stream Deck Taste 8 drücken" : "✗ " + msg, ok ? Ui.OK : Ui.BAD);
        widgetGame(ok ? WidgetState.G_DONE : WidgetState.G_ERROR, gameMin, ok ? "✓ " + msg : "✗ " + msg);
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
                if (st.ok) {
                    if (!st.game.isEmpty()) {
                        gameTitle = "ScoreIn mit Spiel „" + st.game + "“ starten";
                        tvGameTitle.setText(gameTitle);
                    }
                    if (st.busy && !gameRunning) {           // z.B. vom Stream Deck oder Widget ausgelöst
                        setGameMsg("ScoreIn wird gerade gestartet …", Ui.ACCENT);
                    }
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
