package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Fernbedienung für die Lautstärke des ScoreIn-PCs:
 * Mute · leiser · Anzeige in % · lauter · 100 %, dazu ein Schieberegler.
 */
public class MainActivity extends Activity {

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

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        setContentView(buildUi());
    }

    private View buildUi() {
        int pad = Ui.dp(this, 20);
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
        titles.addView(Ui.text(this, "ScoreIn-PC · Lautstärke", 22, Ui.TEXT, true));
        tvStatus = Ui.text(this, "", 15, Ui.MUTED, false);
        tvStatus.setOnClickListener(v -> { if (prefs.autoMode()) startScan(); });   // Antippen = neu suchen
        titles.addView(tvStatus);
        head.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button bSettings = Ui.button(this, "Einstellungen", 16, Ui.GREY, Ui.TEXT);
        bSettings.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        bSettings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        head.addView(bSettings, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48)));
        root.addView(head);

        // Anzeige
        LinearLayout show = new LinearLayout(this);
        show.setOrientation(LinearLayout.VERTICAL);
        show.setGravity(Gravity.CENTER);
        tvVolume = Ui.text(this, "– %", 110, Ui.TEXT, true);
        tvVolume.setGravity(Gravity.CENTER);
        tvMuted = Ui.text(this, "", 26, Ui.MUTED, true);
        tvMuted.setGravity(Gravity.CENTER);
        show.addView(tvVolume);
        show.addView(tvMuted);
        root.addView(show, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        // Schieberegler
        seek = new SeekBar(this);
        seek.setMax(100);
        seek.setPadding(Ui.dp(this, 24), Ui.dp(this, 16), Ui.dp(this, 24), Ui.dp(this, 16));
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
        root.addView(seek, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 64)));

        // Tasten
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        bMute = Ui.button(this, "Mute", 30, Ui.BLUE, Ui.TEXT);
        bDown = Ui.button(this, "–", 44, Ui.BLUE, Ui.TEXT);
        bUp = Ui.button(this, "+", 44, Ui.BLUE, Ui.TEXT);
        bMax = Ui.button(this, "100 %", 30, Ui.BLUE, Ui.TEXT);
        bMute.setOnClickListener(v -> command("mute"));
        bDown.setOnClickListener(v -> command("down"));
        bUp.setOnClickListener(v -> command("up"));
        bMax.setOnClickListener(v -> command("max"));
        int gap = Ui.dp(this, 8);
        for (Button b : new Button[] { bMute, bDown, bUp, bMax }) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 120), 1);
            lp.setMargins(gap, gap, gap, gap);
            row.addView(b, lp);
        }
        root.addView(row);
        setButtonsEnabled(false);
        return root;
    }

    @Override
    protected void onResume() {
        super.onResume();
        prefs = new Prefs(this);                // Einstellungen können sich geändert haben
        if (prefs.keepScreenOn()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        visible = true;
        failures = 0;
        if (prefs.host().isEmpty()) startScan();
        ui.post(poller);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        ui.removeCallbacks(poller);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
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
            setButtonsEnabled(true);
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

    private void setButtonsEnabled(boolean on) {
        for (Button b : new Button[] { bMute, bDown, bUp, bMax }) {
            b.setEnabled(on);
            b.setAlpha(on ? 1f : 0.4f);
        }
        seek.setEnabled(on);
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
