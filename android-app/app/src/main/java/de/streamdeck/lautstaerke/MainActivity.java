package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.text.TextUtils;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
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

    static final int TAB_VOLUME = 0, TAB_GAME = 1, TAB_DECK = 2, TAB_SETTINGS = 3;
    private static final String[] TAB_NAMES = { "Lautstärke", "Spiel", "Deck", "Einstellungen" };
    private final Button[] tabButtons = new Button[TAB_NAMES.length];
    private int tab = TAB_VOLUME;                    // beim Start immer „Lautstärke & Spielstart“
    private FrameLayout content;
    private View volumeView;
    private WebPage gamePage, deckPage;
    private SettingsPage settingsPage;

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
        gamePage = new WebPage(this, "Spiel (ScoreIn-Fernsteuerung)", () -> {
            Prefs p = new Prefs(this);
            return ScoreInLinks.studioUrl(p.siHost(), p.siPort(), p.siStudioToken());
        }, () -> selectTab(TAB_SETTINGS));
        deckPage = new WebPage(this, "Deck (ScoreIn-Tasten)", () -> {
            Prefs p = new Prefs(this);
            return ScoreInLinks.deckUrl(p.siHost(), p.siPort(), p.siDeckToken());
        }, () -> selectTab(TAB_SETTINGS));
        settingsPage = new SettingsPage(this, this);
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
        boolean wide = cfg.screenWidthDp > cfg.screenHeightDp * 1.2f;
        volumeView = buildVolume();
        LinearLayout shell = new LinearLayout(this);
        shell.setBackgroundColor(Ui.BG);
        shell.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        content = new FrameLayout(this);
        FrameLayout.LayoutParams full = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        content.addView(volumeView, full);
        content.addView(gamePage.view(), new FrameLayout.LayoutParams(full));
        content.addView(deckPage.view(), new FrameLayout.LayoutParams(full));
        content.addView(settingsPage.view(), new FrameLayout.LayoutParams(full));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(wide ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Ui.CARD);
        int g = Ui.dp(this, 4);
        bar.setPadding(g, g, g, g);
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            tabButtons[i] = Ui.autosize(Ui.button(this, TAB_NAMES[i], 16, Ui.CARD, Ui.MUTED), 10, 18);
            tabButtons[i].setMaxLines(1);
            tabButtons[i].setPadding(g, 0, g, 0);
            tabButtons[i].setOnClickListener(v -> selectTab(idx));
            LinearLayout.LayoutParams lp = wide
                    ? new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 76))
                    : new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(g, g, g, g);
            bar.addView(tabButtons[i], lp);
        }
        if (wide) {
            shell.addView(bar, new LinearLayout.LayoutParams(Ui.dp(this, 128), LinearLayout.LayoutParams.MATCH_PARENT));
            shell.addView(content, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1));
        } else {
            shell.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            shell.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 64)));
        }
        selectTab(tab);
        return shell;
    }

    private void selectTab(int i) {
        if (tab == TAB_SETTINGS && i != TAB_SETTINGS) hideKeyboard();
        tab = i;
        volumeView.setVisibility(i == TAB_VOLUME ? View.VISIBLE : View.GONE);
        content.getChildAt(1).setVisibility(i == TAB_GAME ? View.VISIBLE : View.GONE);
        content.getChildAt(2).setVisibility(i == TAB_DECK ? View.VISIBLE : View.GONE);
        content.getChildAt(3).setVisibility(i == TAB_SETTINGS ? View.VISIBLE : View.GONE);
        for (int k = 0; k < tabButtons.length; k++) {
            Ui.recolor(tabButtons[k], k == i ? Ui.ACCENT : Ui.CARD);
            tabButtons[k].setTextColor(k == i ? Ui.BG : Ui.MUTED);
        }
        if (i == TAB_GAME) gamePage.show();
        if (i == TAB_DECK) deckPage.show();
        if (i == TAB_SETTINGS) settingsPage.onResume();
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
        Toast.makeText(this, !p.deckToken.isEmpty() ? "Deck eingerichtet" : "ScoreIn-Fernsteuerung eingerichtet",
                Toast.LENGTH_LONG).show();
        WebPage page = !p.deckToken.isEmpty() ? deckPage : gamePage;
        selectTab(!p.deckToken.isEmpty() ? TAB_DECK : TAB_GAME);
        page.reload();
    }

    @Override
    public void onBackPressed() {
        if (tab == TAB_GAME && gamePage.goBack()) return;
        if (tab == TAB_DECK && deckPage.goBack()) return;
        if (tab != TAB_VOLUME) { selectTab(TAB_VOLUME); return; }
        super.onBackPressed();
    }

    /** Nach einem Neustart von ScoreIn die Webseiten neu verbinden. */
    private void reloadWebPagesSoon() {
        ui.postDelayed(() -> {
            if (gamePage.loaded()) gamePage.reload();
            if (deckPage.loaded()) deckPage.reload();
        }, 2000);
    }

    // ------------------------------------------------------------------ Tab „Lautstärke“

    private View buildVolume() {
        Configuration cfg = getResources().getConfiguration();
        int wDp = cfg.screenWidthDp, hDp = cfg.screenHeightDp;
        boolean wide = wDp > hDp * 1.2f;
        int shortSide = Math.min(wDp, hDp);
        int pad = Ui.dp(this, Ui.clamp(shortSide / 40, 10, 28));
        int gap = Ui.dp(this, Ui.clamp(shortSide / 110, 4, 10));
        int big = Ui.clamp(shortSide / 3, 60, 260);        // Höchstgröße der Prozentanzeige (dp)
        int btn = Ui.clamp(shortSide / 14, 18, 44);        // Höchstgröße der Tastenschrift (dp)

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(pad, pad, pad, pad);

        // Kopfzeile
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.text(this, "ScoreIn-PC · Lautstärke & Spiel", shortSide < 400 ? 18 : 22, Ui.TEXT, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(title);
        tvStatus = Ui.text(this, "", 15, Ui.MUTED, false);
        tvStatus.setMaxLines(2);
        tvStatus.setEllipsize(TextUtils.TruncateAt.END);
        tvStatus.setOnClickListener(v -> { if (prefs.autoMode()) startScan(); });   // Antippen = neu suchen
        titles.addView(tvStatus);
        head.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        root.addView(head);

        // Hinweis auf ein App-Update (antippen = installieren)
        tvUpdate = Ui.text(this, "", 16, Ui.BG, true);
        tvUpdate.setBackground(Ui.box(this, Ui.ACCENT, 0));
        tvUpdate.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        tvUpdate.setVisibility(View.GONE);
        tvUpdate.setOnClickListener(v -> { if (updateAvail != null) UpdateFlow.install(this, updateAvail, this::onUpdateState); });
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        up.topMargin = gap * 2;
        root.addView(tvUpdate, up);

        // --- Lautstärke ---
        LinearLayout vol = new LinearLayout(this);
        vol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout show = new LinearLayout(this);
        show.setOrientation(LinearLayout.VERTICAL);
        tvVolume = Ui.autosize(Ui.text(this, "– %", big, Ui.TEXT, true), 28, big);
        tvVolume.setGravity(Gravity.CENTER);
        tvVolume.setMaxLines(1);
        tvMuted = Ui.autosize(Ui.text(this, "", 26, Ui.MUTED, true), 12, Ui.clamp(big / 4, 16, 40));
        tvMuted.setGravity(Gravity.CENTER);
        tvMuted.setMaxLines(1);
        show.addView(tvVolume, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 4));
        show.addView(tvMuted, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        vol.addView(show, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 3));

        seek = new SeekBar(this);
        seek.setMax(100);
        seek.setPadding(Ui.dp(this, 24), Ui.dp(this, 12), Ui.dp(this, 24), Ui.dp(this, 12));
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
        vol.addView(seek, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 56)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        bMute = Ui.autosize(Ui.button(this, "Mute", btn, Ui.BLUE, Ui.TEXT), 12, btn);
        bDown = Ui.autosize(Ui.button(this, "–", btn, Ui.BLUE, Ui.TEXT), 12, (int) (btn * 1.5f));
        bUp = Ui.autosize(Ui.button(this, "+", btn, Ui.BLUE, Ui.TEXT), 12, (int) (btn * 1.5f));
        bMax = Ui.autosize(Ui.button(this, "100 %", btn, Ui.BLUE, Ui.TEXT), 12, btn);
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
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 2);
        vol.addView(row, rowLp);

        // --- ScoreIn mit Spiel starten ---
        LinearLayout game = new LinearLayout(this);
        game.setOrientation(LinearLayout.VERTICAL);
        tvGameTitle = Ui.text(this, gameTitle, 18, Ui.MUTED, true);
        tvGameTitle.setMaxLines(1);
        tvGameTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvGameTitle.setPadding(gap, wide ? 0 : Ui.dp(this, 12), gap, 0);
        game.addView(tvGameTitle);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout line = null;
        int perLine = wide ? 2 : 4;
        for (int i = 0; i < GAME_MIN.length; i++) {
            if (i % perLine == 0) {
                line = new LinearLayout(this);
                line.setOrientation(LinearLayout.HORIZONTAL);
                grid.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
            }
            final int idx = i;
            bGame[i] = Ui.autosize(Ui.button(this, "", btn, Ui.TEAL, Ui.TEXT), 11, btn);
            bGame[i].setPadding(gap, gap, gap, gap);
            bGame[i].setMaxLines(2);
            bGame[i].setOnClickListener(v -> startGame(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(gap, gap, gap, gap);
            line.addView(bGame[i], lp);
        }
        game.addView(grid, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        tvGame = Ui.text(this, "", 15, Ui.MUTED, false);
        tvGame.setMaxLines(3);
        tvGame.setEllipsize(TextUtils.TruncateAt.END);
        tvGame.setPadding(gap, 0, gap, 0);
        game.addView(tvGame);

        if (wide) {
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.HORIZONTAL);
            body.addView(vol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.15f));
            LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.85f);
            gl.leftMargin = pad;
            gl.topMargin = gap * 2;
            body.addView(game, gl);
            root.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        } else {
            root.addView(vol, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 5));
            root.addView(game, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.9f));
        }
        setButtonsEnabled(false);
        renderGames();
        return root;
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
        if (prefs.keepScreenOn()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        visible = true;
        failures = 0;
        gamePage.onResume();
        deckPage.onResume();
        if (tab == TAB_SETTINGS) settingsPage.onResume();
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
        gamePage.onPause();
        deckPage.onPause();
        visible = false;
        ui.removeCallbacks(poller);
        ui.removeCallbacks(gamePoller);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        gamePage.destroy();
        deckPage.destroy();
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
