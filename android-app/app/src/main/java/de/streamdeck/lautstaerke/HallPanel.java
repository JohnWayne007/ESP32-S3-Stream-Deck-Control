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
 * Bereich „Hallen-TV“ auf der Seite „Lautstärke“: zeigt, ob der Sprecher an oder aus ist, und schaltet ihn
 * mit „Sprecher aus“ ab. Die App fragt nicht selbst im Internet, sondern über den PC-Helper (ab 2.4), der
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
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        int gap = Ui.dp(a, tablet ? 6 : 4);
        LinearLayout text = new LinearLayout(a);
        text.setOrientation(LinearLayout.VERTICAL);
        text.addView(Ui.text(a, "Hallen-TV", tablet ? 20 : 16, Ui.MUTED, true));
        tvState = Ui.text(a, "", tablet ? 22 : 17, Ui.MUTED, true);
        tvState.setMaxLines(2);
        tvState.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(tvState);
        box.addView(text, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f));
        bOff = Ui.autosize(Ui.button(a, "Sprecher aus", tablet ? 22 : 16, Ui.DARK, Ui.TEXT), 11, tablet ? 22 : 16);
        bOff.setMaxLines(2);
        bOff.setPadding(gap, 0, gap, 0);
        bOff.setOnClickListener(v -> speakerOff());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(a, tablet ? 64 : 48), 1);
        lp.setMargins(gap, gap, gap, gap);
        box.addView(bOff, lp);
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

    private void speakerOff() {
        final String host = prefs.host();
        if (sending || host.isEmpty()) return;
        sending = true;
        render();
        final int port = prefs.port();
        final String key = prefs.key();
        ex.execute(() -> {
            HelperClient.HallStatus st = HelperClient.speakerOff(host, port, key);
            ui.post(() -> {
                sending = false;
                if (!st.ok) Toast.makeText(a, "Sprecher aus nicht möglich: " + st.error, Toast.LENGTH_LONG).show();
                take(st.ok ? st : last != null ? last : st);
            });
        });
    }

    private void render() {
        if (tvState == null) return;
        boolean ok = last != null && last.ok;
        int sp = ok ? last.speaker : -1;
        if (prefs.host().isEmpty()) setState("kein PC gefunden", Ui.MUTED);
        else if (sending) setState("schalte Sprecher aus …", Ui.ACCENT);
        else if (last == null) setState("frage über den PC …", Ui.MUTED);
        else if (!ok) setState(last.error, last.notSetUp ? Ui.MUTED : Ui.BAD);
        else if (sp == 1) setState("Sprecher ist AN", Ui.OK);
        else if (sp == 0) setState("Sprecher ist AUS", Ui.BAD);
        else setState("Sprecher: Zustand unbekannt", Ui.TEXT);

        boolean can = ok && !sending && sp != 0;
        bOff.setEnabled(can);
        bOff.setText(sending ? "…" : sp == 0 ? "● Sprecher aus" : "Sprecher aus");
        bOff.setBackground(sp == 0 ? Ui.box(a, Ui.RED, 0) : Ui.box(a, Ui.DARK, Ui.MUTED));
        bOff.setTextColor(can || sp == 0 ? Ui.TEXT : Ui.MUTED);
    }

    private void setState(String s, int color) {
        tvState.setText(s);
        tvState.setTextColor(color);
    }
}
