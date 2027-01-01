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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bereich „Hallen-TV“ auf der Seite „Bild &amp; Ton“: zeigt, ob der Sprecher an oder aus ist, und schaltet ihn
 * mit einem Druck um (an ↔ aus). Die App fragt nicht selbst im Internet, sondern über den PC-Helper (ab 2.4), der
 * Adresse und Token des Hallen-TV kennt.
 */
final class HallPanel {
    private static final int POLL_MS = 5000;

    private final Activity a;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService ex = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private Prefs prefs;

    private LinearLayout box;
    private TextView tvState;
    private Button bOff;
    private boolean shown, sending, everRead;
    private HelperClient.HallStatus last;

    HallPanel(Activity a) {
        this.a = a;
        this.prefs = new Prefs(a);
    }

    View build(boolean tablet) {
        box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int gap = Ui.dp(a, tablet ? 6 : 4);
        tvState = Ui.text(a, "", tablet ? 18 : 14, Ui.MUTED, false);
        box.addView(Ui.sectionHead(a, "Hallen-TV", "Einstellung für die automatische Spieldokumentation.", tvState, tablet));
        bOff = Ui.autosize(Ui.button(a, "Sprecher", tablet ? 24 : 17, Ui.GREY, Ui.TEXT), 11, tablet ? 24 : 17);
        bOff.setMaxLines(2);
        bOff.setPadding(gap, 0, gap, 0);
        bOff.setOnClickListener(v -> speakerToggle());
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(a, tablet ? 72 : 52), 1);
        lp.setMargins(gap, gap, gap, gap);
        row.addView(bOff, lp);
        row.addView(new android.view.View(a), new LinearLayout.LayoutParams(0, 1, 1));   // halbe Breite
        box.addView(row);
        configure();
        return box;
    }

    void configure() {
        prefs = new Prefs(a);
        if (box == null) return;
        box.setVisibility(prefs.hallOn() ? View.VISIBLE : View.GONE);
        render();
        if (shown) { ui.removeCallbacks(poller); ui.post(poller); }
    }

    void show() {
        shown = true;
        ui.removeCallbacks(poller);
        if (prefs.hallOn()) ui.post(poller);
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
            if (!shown || !prefs.hallOn()) return;
            refresh();
            ui.postDelayed(this, POLL_MS);
        }
    };

    private void refresh() {
        final String host = prefs.host();
        if (host.isEmpty() || sending || !busy.compareAndSet(false, true)) return;
        final int port = prefs.port();
        final String key = prefs.key();
        ex.execute(() -> {
            HelperClient.HallStatus st = HelperClient.hallStatus(host, port, key);
            busy.set(false);
            ui.post(() -> { take(st); });
        });
    }

    private void take(HelperClient.HallStatus st) {
        last = st;
        if (st.ok) everRead = true;
        render();
    }

    /** Sprecher umschalten: AN → aus, AUS → an. */
    private void speakerToggle() {
        final String host = prefs.host();
        if (sending || host.isEmpty() || last == null || !last.ok || last.speaker < 0) return;
        final boolean turnOn = last.speaker == 0;
        sending = true;
        render();
        final int port = prefs.port();
        final String key = prefs.key();
        ex.execute(() -> {
            HelperClient.HallStatus st = turnOn ? HelperClient.speakerOn(host, port, key) : HelperClient.speakerOff(host, port, key);
            ui.post(() -> {
                sending = false;
                if (!st.ok) Toast.makeText(a, "Sprecher " + (turnOn ? "ein" : "aus") + " nicht möglich: " + st.error,
                        Toast.LENGTH_LONG).show();
                take(st.ok ? st : last != null ? last : st);
            });
        });
    }

    private void render() {
        if (tvState == null) return;
        boolean ok = last != null && last.ok;
        int sp = ok ? last.speaker : -1;
        if (prefs.host().isEmpty()) setState("kein PC gefunden", Ui.MUTED);
        else if (last == null) setState("frage über den PC …", Ui.MUTED);
        else if (!ok) setState(last.error, last.notSetUp ? Ui.MUTED : Ui.BAD);
        else setState("verbunden", Ui.OK);

        boolean can = ok && !sending && sp >= 0;
        bOff.setEnabled(can);
        int bg;
        String label;
        if (sending)            { bg = Ui.YELLOW; label = "Sprecher\nschaltet …"; }
        else if (sp == 1)       { bg = Ui.GREEN;  label = "Sprecher: AN\ndrücken: ausschalten"; }
        else if (sp == 0)       { bg = Ui.RED;    label = "Sprecher: AUS\ndrücken: einschalten"; }
        else                    { bg = Ui.GREY;   label = ok ? "Sprecher: Zustand unbekannt" : "Sprecher"; }
        bOff.setText(label);
        bOff.setBackground(Ui.box(a, bg, 0));
        bOff.setTextColor(sending ? Ui.DARK : (can || sp >= 0 ? Ui.TEXT : Ui.MUTED));
        bOff.setAlpha(can || sending ? 1f : 0.5f);
    }

    private void setState(String s, int color) {
        tvState.setText(s);
        tvState.setTextColor(color);
    }
}
