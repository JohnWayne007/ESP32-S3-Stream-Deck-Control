package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** Einstellungen: PC (automatisch/fest), Port, Schlüssel, Skript-Erzeugung. */
public class SettingsActivity extends Activity {

    private static final int REQ_SAVE = 1;

    private Prefs prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText eHost, ePort, eKey, eStep, eExtra;
    private CheckBox cAllowAll, cKeepOn, cWidgetConfirm, cAutoUpdate;
    private TextView tvUpd;
    private LinearLayout column;
    private Button bInstall;
    private Updater.Info updateAvail;
    private TextView tvMsg, tvFound;
    private byte[] pendingScript;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        setContentView(buildUi());
    }

    private View buildUi() {
        int pad = Ui.dp(this, 20);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        // Auf großen Tablets nicht über die ganze Breite ziehen
        int maxW = Ui.dp(this, 760);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        android.widget.FrameLayout.LayoutParams cl = new android.widget.FrameLayout.LayoutParams(
                Math.min(maxW, screenW), android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL);
        scroll.addView(col, cl);
        column = col;

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(Ui.text(this, "Einstellungen", 24, Ui.TEXT, true),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button back = Ui.button(this, "Zurück", 16, Ui.GREY, Ui.TEXT);
        back.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48)));
        col.addView(head);

        // --- ScoreIn-PC ---
        section(col, "ScoreIn-PC");
        eHost = field(col, "PC-IP-Adresse (leer = automatisch im WLAN suchen)", prefs.manualHost(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "automatisch");
        tvFound = Ui.text(this, "", 14, Ui.MUTED, false);
        col.addView(tvFound);
        updateFound();
        Button bScan = Ui.button(this, "PC jetzt suchen", 17, Ui.GREY, Ui.TEXT);
        bScan.setOnClickListener(v -> scan());
        col.addView(bScan, rowParams());
        ePort = field(col, "Port", Integer.toString(prefs.port()), InputType.TYPE_CLASS_NUMBER, "8765");
        LinearLayout keyRow = new LinearLayout(this);
        keyRow.setGravity(Gravity.BOTTOM);
        LinearLayout keyCol = new LinearLayout(this);
        keyCol.setOrientation(LinearLayout.VERTICAL);
        eKey = field(keyCol, "Schlüssel (muss im Helper-Skript am PC gleich sein)", prefs.key(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "");
        keyRow.addView(keyCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button bNewKey = Ui.button(this, "Neu", 16, Ui.GREY, Ui.TEXT);
        bNewKey.setOnClickListener(v -> eKey.setText(ScriptBuilder.randomKey()));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(Ui.dp(this, 90), Ui.dp(this, 48));
        kp.setMargins(Ui.dp(this, 8), 0, 0, Ui.dp(this, 2));
        keyRow.addView(bNewKey, kp);
        col.addView(keyRow);
        cKeepOn = check(col, "Bildschirm in der App nicht ausschalten", prefs.keepScreenOn());
        cWidgetConfirm = check(col, "Widget: Spiel erst nach zweitem Tippen starten (Schutz vor versehentlichem Tippen)",
                prefs.widgetConfirm());

        // --- Helper-Skript ---
        section(col, "Helper-Skript für den PC");
        col.addView(hint("Das Skript läuft am ScoreIn-PC und stellt dort die Lautstärke ein. Es wird mit den Einstellungen "
                + "von hier erzeugt (Schlüssel, Port, erlaubte Geräte). Die Anleitung zum Einrichten steht oben im Skript. "
                + "„Speichern“ legt die Datei z.B. in Downloads oder Google Drive ab, „Teilen“ schickt sie z.B. per E-Mail an den PC."));
        eStep = field(col, "Schrittweite für + / – in Prozent", Integer.toString(prefs.step()), InputType.TYPE_CLASS_NUMBER, "5");
        eExtra = field(col, "Weitere erlaubte Geräte (IP-Adressen, mit Komma getrennt – z.B. das Stream-Deck-Dock/ESP)",
                prefs.extraAllowed(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "z.B. 192.168.178.61");
        cAllowAll = check(col, "Alle Geräte im Netz erlauben (nur mit Schlüssel) – nötig, wenn das Tablet keine feste IP hat",
                prefs.allowAll());
        LinearLayout scriptRow = new LinearLayout(this);
        Button bSave = Ui.button(this, "Skript speichern …", 17, Ui.BLUE, Ui.TEXT);
        Button bShare = Ui.button(this, "Skript teilen …", 17, Ui.BLUE, Ui.TEXT);
        bSave.setOnClickListener(v -> saveScript());
        bShare.setOnClickListener(v -> shareScript());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, Ui.dp(this, 56), 1);
        sp.setMargins(0, Ui.dp(this, 10), Ui.dp(this, 8), 0);
        scriptRow.addView(bSave, sp);
        LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 56), 1);
        sp2.setMargins(Ui.dp(this, 8), Ui.dp(this, 10), 0, 0);
        scriptRow.addView(bShare, sp2);
        col.addView(scriptRow);

        // --- App-Update ---
        section(col, "App-Update (GitHub)");
        col.addView(hint("Installiert: Version " + UpdateFlow.installedName(this) + ". Neue Versionen werden auf GitHub ("
                + Updater.REPO + ") veröffentlicht. Android fragt vor der Installation immer nach."));
        cAutoUpdate = check(col, "Beim Öffnen der App automatisch nach Updates suchen", prefs.autoUpdate());
        LinearLayout updRow = new LinearLayout(this);
        Button bCheck = Ui.button(this, "Jetzt nach Update suchen", 17, Ui.GREY, Ui.TEXT);
        bCheck.setOnClickListener(v -> UpdateFlow.check(this, this::onUpdateState, false));
        bInstall = Ui.button(this, "Installieren", 17, Ui.ACCENT, Ui.BG);
        bInstall.setVisibility(View.GONE);
        bInstall.setOnClickListener(v -> { if (updateAvail != null) UpdateFlow.install(this, updateAvail, this::onUpdateState); });
        LinearLayout.LayoutParams u1 = new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1);
        u1.setMargins(0, Ui.dp(this, 10), 0, 0);
        updRow.addView(bCheck, u1);
        LinearLayout.LayoutParams u2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 52), 1);
        u2.setMargins(Ui.dp(this, 16), Ui.dp(this, 10), 0, 0);
        updRow.addView(bInstall, u2);
        col.addView(updRow);
        tvUpd = Ui.text(this, "", 15, Ui.MUTED, false);
        tvUpd.setPadding(0, Ui.dp(this, 8), 0, 0);
        col.addView(tvUpd);
        updateAvail = UpdateFlow.cached(this);
        if (updateAvail != null) onUpdateState("Neue Version " + updateAvail.versionName + " verfügbar", Ui.ACCENT, updateAvail);

        tvMsg = Ui.text(this, "", 15, Ui.MUTED, false);
        tvMsg.setPadding(0, Ui.dp(this, 14), 0, 0);
        col.addView(tvMsg);

        Button bStore = Ui.button(this, "Speichern", 18, Ui.ACCENT, Ui.BG);
        bStore.setOnClickListener(v -> { if (store()) { toast("Gespeichert"); finish(); } });
        LinearLayout.LayoutParams stp = rowParams();
        stp.height = Ui.dp(this, 56);
        stp.topMargin = Ui.dp(this, 18);
        col.addView(bStore, stp);
        return scroll;
    }

    // ---------------------------------------------------------------------

    private void section(LinearLayout col, String title) {
        TextView t = Ui.text(this, title.toUpperCase(), 14, Ui.MUTED, true);
        t.setPadding(0, Ui.dp(this, 24), 0, Ui.dp(this, 4));
        t.setLetterSpacing(0.06f);
        col.addView(t);
    }

    private TextView hint(String s) {
        TextView t = Ui.text(this, s, 14, Ui.MUTED, false);
        t.setPadding(0, 0, 0, Ui.dp(this, 6));
        return t;
    }

    private EditText field(LinearLayout col, String label, String value, int type, String placeholder) {
        TextView l = Ui.text(this, label, 14, Ui.MUTED, false);
        l.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        col.addView(l);
        EditText e = new EditText(this);
        e.setText(value);
        e.setHint(placeholder);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        e.setTextSize(18);
        e.setBackground(Ui.box(this, Ui.CARD, Ui.LINE));
        int p = Ui.dp(this, 12);
        e.setPadding(p, p, p, p);
        col.addView(e, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private CheckBox check(LinearLayout col, String label, boolean on) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setTextColor(Ui.TEXT);
        c.setTextSize(16);
        c.setChecked(on);
        c.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), 0, Ui.dp(this, 10));
        col.addView(c);
        return c;
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 52));
        lp.topMargin = Ui.dp(this, 10);
        return lp;
    }

    private void updateFound() {
        String f = prefs.foundHost();
        tvFound.setText(f.isEmpty() ? "Noch kein PC automatisch gefunden." : "Zuletzt automatisch gefunden: " + f);
    }

    private void onUpdateState(String m, int color, Updater.Info avail) {
        updateAvail = avail;
        tvUpd.setText(m);
        tvUpd.setTextColor(color);
        bInstall.setVisibility(avail != null ? View.VISIBLE : View.GONE);
        if (avail != null) bInstall.setText("Version " + avail.versionName + " installieren");
    }

    @Override
    protected void onResume() {
        super.onResume();
        String im = prefs.updateMsg();
        if (!im.isEmpty()) { prefs.setUpdateMsg(""); tvUpd.setText(im); tvUpd.setTextColor(Ui.BAD); }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        // Eingaben behalten: nur die Spaltenbreite anpassen
        if (column == null) return;
        android.widget.FrameLayout.LayoutParams cl = (android.widget.FrameLayout.LayoutParams) column.getLayoutParams();
        cl.width = Math.min(Ui.dp(this, 760), Ui.dp(this, c.screenWidthDp));
        column.setLayoutParams(cl);
    }

    private void msg(String s, int color) {
        tvMsg.setText(s);
        tvMsg.setTextColor(color);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    /** Eingaben prüfen und speichern; false bei Fehler (Meldung wird angezeigt). */
    private boolean store() {
        String host = eHost.getText().toString().trim();
        String key = eKey.getText().toString().trim();
        String extra = eExtra.getText().toString().trim();
        int port, step;
        try { port = Integer.parseInt(ePort.getText().toString().trim()); } catch (NumberFormatException e) { port = -1; }
        try { step = Integer.parseInt(eStep.getText().toString().trim()); } catch (NumberFormatException e) { step = -1; }
        if (!host.isEmpty() && !host.matches("[A-Za-z0-9.-]+")) { msg("PC-IP ungültig", Ui.BAD); return false; }
        if (port < 1 || port > 65535) { msg("Port muss zwischen 1 und 65535 liegen", Ui.BAD); return false; }
        if (!ScriptBuilder.validKey(key)) { msg("Schlüssel: nur Buchstaben, Ziffern, - _ . (max. 63 Zeichen)", Ui.BAD); return false; }
        if (step < 1 || step > 50) { msg("Schrittweite: 1 bis 50 %", Ui.BAD); return false; }
        for (String ip : Discovery.splitList(extra)) {
            if (!ip.matches("\\d{1,3}(\\.\\d{1,3}){3}")) { msg("Keine gültige IP-Adresse: " + ip, Ui.BAD); return false; }
        }
        prefs.save(host, port, key, step, String.join(", ", Discovery.splitList(extra)),
                cAllowAll.isChecked(), cKeepOn.isChecked());
        prefs.setWidgetConfirm(cWidgetConfirm.isChecked());
        prefs.setAutoUpdate(cAutoUpdate.isChecked());
        return true;
    }

    private void scan() {
        if (!store()) return;
        String me = Discovery.localIPv4();
        String prefix = Discovery.prefixOf(me);
        if (prefix == null) { msg("Kein WLAN verbunden", Ui.BAD); return; }
        msg("Suche im WLAN " + prefix + ".x …", Ui.ACCENT);
        final int port = prefs.port();
        final String key = prefs.key();
        new Thread(() -> {
            Discovery.Found f = Discovery.scan(prefix, port, key, me);
            ui.post(() -> {
                if (f == null) {
                    msg("Kein PC mit Helper gefunden. Läuft das Skript am PC, ist die Firewall freigegeben und stimmt der Port?", Ui.BAD);
                    return;
                }
                prefs.setFoundHost(f.host);
                updateFound();
                if (f.result.ok) msg("Gefunden: " + f.host + " – Lautstärke " + f.result.volume + " %", Ui.OK);
                else msg("Helper gefunden auf " + f.host + ", aber: " + HelperClient.explain(f.result), Ui.BAD);
            });
        }, "suche").start();
    }

    private String readTemplate() throws Exception {
        try (InputStream in = getAssets().open("streamdeck-helper-template.ps1")) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private String makeScript() {
        if (!store()) return null;
        try {
            return ScriptBuilder.build(readTemplate(), prefs.key(), prefs.port(), prefs.step(),
                    Discovery.localIPv4(), prefs.allowAll(), Discovery.splitList(prefs.extraAllowed()));
        } catch (Exception e) {
            msg("Skript konnte nicht erzeugt werden: " + e.getMessage(), Ui.BAD);
            return null;
        }
    }

    private void saveScript() {
        String s = makeScript();
        if (s == null) return;
        pendingScript = ScriptBuilder.toFileBytes(s);
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/octet-stream");
        i.putExtra(Intent.EXTRA_TITLE, "streamdeck-helper.ps1");
        startActivityForResult(i, REQ_SAVE);
    }

    private void shareScript() {
        String s = makeScript();
        if (s == null) return;
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "streamdeck-helper.ps1");
        i.putExtra(Intent.EXTRA_TEXT, s);
        startActivity(Intent.createChooser(i, "Helper-Skript teilen"));
        msg("Tipp: Am PC den Text im Editor einfügen und als streamdeck-helper.ps1 speichern.", Ui.MUTED);
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req != REQ_SAVE) return;
        if (result != RESULT_OK || data == null || data.getData() == null || pendingScript == null) return;
        Uri uri = data.getData();
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new Exception("Datei nicht beschreibbar");
            out.write(pendingScript);
            msg("Skript gespeichert. Jetzt auf den PC kopieren (z.B. C:\\StreamDeck\\) und der Anleitung oben im Skript folgen.", Ui.OK);
        } catch (Exception e) {
            msg("Speichern fehlgeschlagen: " + e.getMessage(), Ui.BAD);
        }
        pendingScript = null;
    }
}
