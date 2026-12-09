package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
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

/**
 * Tab „Einstellungen“: PC (automatisch/fest), Port, Schlüssel, ScoreIn-Webseiten (Tokens),
 * Verbindungen prüfen, Helper-Skript, App-Update (auch privates GitHub mit Token), Info & Lizenzen.
 */
final class SettingsPage {

    static final int REQ_SAVE = 41;

    interface Host {
        /** Einstellungen wurden gespeichert. */
        void settingsSaved();
    }

    private final Activity a;
    private final Host host;
    private Prefs prefs;
    private ScrollView scrollRoot;
    private EditText eSiHost, eSiPort, eStudio, eDeck, eGhToken, eNuliga;
    private TextView tvConn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText eHost, ePort, eKey, eStep, eExtra;
    private CheckBox cAllowAll, cKeepOn, cWidgetConfirm, cAutoUpdate, cFull;
    private TextView tvUpd;
    private LinearLayout column;
    private Button bInstall;
    private Updater.Info updateAvail;
    private TextView tvMsg, tvFound;
    private byte[] pendingScript;

    SettingsPage(Activity a, Host host) {
        this.a = a;
        this.host = host;
        this.prefs = new Prefs(a);
    }

    /** Ansicht für den Tab (bleibt beim Drehen erhalten, damit Eingaben nicht verloren gehen). */
    View view() {
        if (scrollRoot == null) scrollRoot = (ScrollView) buildUi();
        android.view.ViewGroup parent = (android.view.ViewGroup) scrollRoot.getParent();
        if (parent != null) parent.removeView(scrollRoot);
        fitWidth(a.getResources().getConfiguration().screenWidthDp);
        return scrollRoot;
    }

    /** Werte neu aus den Einstellungen übernehmen (z.B. nach einem geteilten Link). */
    void reloadValues() {
        if (scrollRoot == null) return;
        prefs = new Prefs(a);
        eSiHost.setText(prefs.siHostManual());
        eSiPort.setText(Integer.toString(prefs.siPort()));
        eStudio.setText(prefs.siStudioToken());
        eDeck.setText(prefs.siDeckToken());
        eNuliga.setText(prefs.nuligaUrl());
        updateFound();
        fillAuto();
    }

    private View buildUi() {
        int pad = Ui.dp(a, 20);
        ScrollView scroll = new ScrollView(a);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        // Auf großen Tablets nicht über die ganze Breite ziehen
        int maxW = Ui.dp(a, 760);
        int screenW = a.getResources().getDisplayMetrics().widthPixels;
        android.widget.FrameLayout.LayoutParams cl = new android.widget.FrameLayout.LayoutParams(
                Math.min(maxW, screenW), android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL);
        scroll.addView(col, cl);
        column = col;

        col.addView(Ui.text(a, "Einstellungen", 24, Ui.TEXT, true));

        // --- ScoreIn-PC ---
        section(col, "ScoreIn-PC");
        eHost = field(col, "PC-IP-Adresse (leer = automatisch im WLAN suchen)", prefs.manualHost(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "automatisch");
        tvFound = Ui.text(a, "", 14, Ui.MUTED, false);
        col.addView(tvFound);
        updateFound();
        Button bScan = Ui.button(a, "PC jetzt suchen", 17, Ui.GREY, Ui.TEXT);
        bScan.setOnClickListener(v -> scan());
        col.addView(bScan, rowParams());
        ePort = field(col, "Port", Integer.toString(prefs.port()), InputType.TYPE_CLASS_NUMBER, "8765");
        LinearLayout keyRow = new LinearLayout(a);
        keyRow.setGravity(Gravity.BOTTOM);
        LinearLayout keyCol = new LinearLayout(a);
        keyCol.setOrientation(LinearLayout.VERTICAL);
        eKey = field(keyCol, "Schlüssel (muss im Helper-Skript am PC gleich sein)", prefs.key(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "");
        keyRow.addView(keyCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button bNewKey = Ui.button(a, "Neu", 16, Ui.GREY, Ui.TEXT);
        bNewKey.setOnClickListener(v -> eKey.setText(ScriptBuilder.randomKey()));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(Ui.dp(a, 90), Ui.dp(a, 48));
        kp.setMargins(Ui.dp(a, 8), 0, 0, Ui.dp(a, 2));
        keyRow.addView(bNewKey, kp);
        col.addView(keyRow);
        cKeepOn = check(col, "Bildschirm in der App nicht ausschalten", prefs.keepScreenOn());
        cFull = check(col, "Vollbild – Android-Leisten ausblenden (vom Bildschirmrand wischen zeigt sie kurz)", prefs.fullscreen());
        cWidgetConfirm = check(col, "Widget: Spiel erst nach zweitem Tippen starten (Schutz vor versehentlichem Tippen)",
                prefs.widgetConfirm());

        // --- ScoreIn-Webseiten (Tabs „ScoreIn Fernbedienung“ und „Spielsteuerung“) ---
        section(col, "ScoreIn-Webseiten (Tabs „ScoreIn Fernbedienung“ und „Spielsteuerung“)");
        col.addView(hint("ScoreIn Studio stellt am PC zwei Webseiten bereit: die Fernsteuerung (studioToken) und das Deck "
                + "mit den Tasten (token). Am einfachsten: den Link aus ScoreIn im Browser des Tablets öffnen und über "
                + "„Teilen“ an diese App schicken – oder den Link kopieren und hier „Link einfügen“ tippen."));
        eSiHost = field(col, "Adresse des ScoreIn-PCs (leer = derselbe PC wie der Helper)", prefs.siHostManual(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "wie PC-Helper");
        eSiPort = field(col, "Port der ScoreIn-Webseiten", Integer.toString(prefs.siPort()), InputType.TYPE_CLASS_NUMBER,
                Integer.toString(ScoreInLinks.DEFAULT_PORT));
        eStudio = field(col, "studioToken (Tab „ScoreIn Fernbedienung“)", prefs.siStudioToken(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "aus dem ScoreIn-Link …?studioToken=…");
        eDeck = field(col, "Deck-Token (Tab „Spielsteuerung“)", prefs.siDeckToken(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "aus dem ScoreIn-Link …#/deck?token=…");
        eNuliga = field(col, "Seite für „NuLiga Import“ (wird aus PC und studioToken automatisch eingetragen: ScoreIn-Startseite "
                + "mit der Spieleliste, dort „Importieren“ – oder eine andere Adresse eintragen)",
                prefs.nuligaUrl(), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "http://PC:5174/?studioToken=…#/");
        Button bPaste = Ui.button(a, "Link einfügen (aus der Zwischenablage)", 17, Ui.GREY, Ui.TEXT);
        bPaste.setOnClickListener(v -> pasteLink());
        col.addView(bPaste, rowParams());

        // --- Verbindungen ---
        section(col, "Verbindungen");
        col.addView(hint("Prüft PC-Helper, ScoreIn-Webseiten und das Stream-Deck-Dock (ESP, aus „Weitere erlaubte Geräte“)."));
        Button bConn = Ui.button(a, "Verbindungen prüfen", 17, Ui.BLUE, Ui.TEXT);
        bConn.setOnClickListener(v -> checkConnections());
        col.addView(bConn, rowParams());
        tvConn = Ui.text(a, "", 15, Ui.TEXT, false);
        tvConn.setPadding(0, Ui.dp(a, 8), 0, 0);
        col.addView(tvConn);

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
        LinearLayout scriptRow = new LinearLayout(a);
        Button bSave = Ui.button(a, "Skript speichern …", 17, Ui.BLUE, Ui.TEXT);
        Button bShare = Ui.button(a, "Skript teilen …", 17, Ui.BLUE, Ui.TEXT);
        bSave.setOnClickListener(v -> saveScript());
        bShare.setOnClickListener(v -> shareScript());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, Ui.dp(a, 56), 1);
        sp.setMargins(0, Ui.dp(a, 10), Ui.dp(a, 8), 0);
        scriptRow.addView(bSave, sp);
        LinearLayout.LayoutParams sp2 = new LinearLayout.LayoutParams(0, Ui.dp(a, 56), 1);
        sp2.setMargins(Ui.dp(a, 8), Ui.dp(a, 10), 0, 0);
        scriptRow.addView(bShare, sp2);
        col.addView(scriptRow);

        // --- App-Update ---
        section(col, "App-Update (GitHub)");
        col.addView(hint("Installiert: Version " + UpdateFlow.installedName(a) + ". Neue Versionen werden auf GitHub ("
                + Updater.REPO + ") veröffentlicht. Android fragt vor der Installation immer nach."));
        cAutoUpdate = check(col, "Beim Öffnen der App automatisch nach Updates suchen", prefs.autoUpdate());
        LinearLayout updRow = new LinearLayout(a);
        Button bCheck = Ui.button(a, "Jetzt nach Update suchen", 17, Ui.GREY, Ui.TEXT);
        bCheck.setOnClickListener(v -> UpdateFlow.check(a, this::onUpdateState, false));
        bInstall = Ui.button(a, "Installieren", 17, Ui.ACCENT, Ui.BG);
        bInstall.setVisibility(View.GONE);
        bInstall.setOnClickListener(v -> { if (updateAvail != null) UpdateFlow.install(a, updateAvail, this::onUpdateState); });
        LinearLayout.LayoutParams u1 = new LinearLayout.LayoutParams(0, Ui.dp(a, 52), 1);
        u1.setMargins(0, Ui.dp(a, 10), 0, 0);
        updRow.addView(bCheck, u1);
        LinearLayout.LayoutParams u2 = new LinearLayout.LayoutParams(0, Ui.dp(a, 52), 1);
        u2.setMargins(Ui.dp(a, 16), Ui.dp(a, 10), 0, 0);
        updRow.addView(bInstall, u2);
        col.addView(updRow);
        col.addView(hint("Privates GitHub-Repository: GitHub nimmt dafür kein Passwort an, sondern ein Zugriffstoken "
                + "(github.com → Settings → Developer settings → Fine-grained tokens, nur dieses Repository, "
                + "Recht „Contents: Read-only“). Das Token wird NICHT gespeichert – nur für diese eine Suche und "
                + "Installation benutzt und beim Verlassen der App gelöscht. Ohne Token wird das öffentliche Repository abgefragt."));
        eGhToken = field(col, "GitHub-Token (nur für ein privates Repository, wird nicht gespeichert)", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, "leer = öffentliches Repository");
        eGhToken.setSaveEnabled(false);
        eGhToken.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        tvUpd = Ui.text(a, "", 15, Ui.MUTED, false);
        tvUpd.setPadding(0, Ui.dp(a, 8), 0, 0);
        col.addView(tvUpd);
        updateAvail = UpdateFlow.cached(a);
        if (updateAvail != null) onUpdateState("Neue Version " + updateAvail.versionName + " verfügbar", Ui.ACCENT, updateAvail);

        // --- Info & Lizenzen ---
        section(col, "Info & Lizenzen");
        col.addView(hint(Licenses.TEXT));

        tvMsg = Ui.text(a, "", 15, Ui.MUTED, false);
        tvMsg.setPadding(0, Ui.dp(a, 14), 0, 0);
        col.addView(tvMsg);

        Button bStore = Ui.button(a, "Speichern", 18, Ui.ACCENT, Ui.BG);
        bStore.setOnClickListener(v -> { if (store()) { toast("Gespeichert"); msg("Gespeichert.", Ui.OK); host.settingsSaved(); } });
        LinearLayout.LayoutParams stp = rowParams();
        stp.height = Ui.dp(a, 56);
        stp.topMargin = Ui.dp(a, 18);
        col.addView(bStore, stp);
        return scroll;
    }

    // ---------------------------------------------------------------------

    private void section(LinearLayout col, String title) {
        TextView t = Ui.text(a, title.toUpperCase(), 14, Ui.MUTED, true);
        t.setPadding(0, Ui.dp(a, 24), 0, Ui.dp(a, 4));
        t.setLetterSpacing(0.06f);
        col.addView(t);
    }

    private TextView hint(String s) {
        TextView t = Ui.text(a, s, 14, Ui.MUTED, false);
        t.setPadding(0, 0, 0, Ui.dp(a, 6));
        return t;
    }

    private EditText field(LinearLayout col, String label, String value, int type, String placeholder) {
        TextView l = Ui.text(a, label, 14, Ui.MUTED, false);
        l.setPadding(0, Ui.dp(a, 10), 0, Ui.dp(a, 4));
        col.addView(l);
        EditText e = new EditText(a);
        e.setText(value);
        e.setHint(placeholder);
        e.setInputType(type);
        e.setSingleLine(true);
        e.setTextColor(Ui.TEXT);
        e.setHintTextColor(Ui.MUTED);
        e.setTextSize(18);
        e.setBackground(Ui.box(a, Ui.CARD, Ui.LINE));
        int p = Ui.dp(a, 12);
        e.setPadding(p, p, p, p);
        col.addView(e, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private CheckBox check(LinearLayout col, String label, boolean on) {
        CheckBox c = new CheckBox(a);
        c.setText(label);
        c.setTextColor(Ui.TEXT);
        c.setTextSize(16);
        c.setChecked(on);
        c.setPadding(Ui.dp(a, 6), Ui.dp(a, 10), 0, Ui.dp(a, 10));
        col.addView(c);
        return c;
    }

    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(a, 52));
        lp.topMargin = Ui.dp(a, 10);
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

    /**
     * Ist der PC bekannt, die Adressen sichtbar eintragen: ScoreIn-PC = PC des Helpers, NuLiga Import =
     * ScoreIn-Startseite. Beim Speichern bleiben diese automatischen Werte „automatisch“ (folgen also einer
     * neuen PC-Adresse), nur abweichende Eingaben werden fest gespeichert.
     */
    void fillAuto() {
        if (eSiHost == null) return;
        String helper = new Prefs(a).host();
        if (eSiHost.getText().toString().trim().isEmpty() && !helper.isEmpty()) eSiHost.setText(helper);
        if (eNuliga.getText().toString().trim().isEmpty()) {
            String host = eSiHost.getText().toString().trim();
            int port;
            try { port = Integer.parseInt(eSiPort.getText().toString().trim()); } catch (NumberFormatException e) { port = ScoreInLinks.DEFAULT_PORT; }
            String u = ScoreInLinks.studioUrl(host, port, eStudio.getText().toString().trim());
            if (u != null) eNuliga.setText(u);
        }
    }

    void onResume() {
        fillAuto();
        String im = prefs.updateMsg();
        if (!im.isEmpty()) { prefs.setUpdateMsg(""); tvUpd.setText(im); tvUpd.setTextColor(Ui.BAD); }
    }

    /** Spaltenbreite an die Fensterbreite anpassen (große Tablets: höchstens 760 dp, mittig). */
    private void fitWidth(int screenWidthDp) {
        if (column == null) return;
        android.widget.FrameLayout.LayoutParams cl = (android.widget.FrameLayout.LayoutParams) column.getLayoutParams();
        cl.width = Math.min(Ui.dp(a, 760), Ui.dp(a, screenWidthDp));
        column.setLayoutParams(cl);
    }

    /** GitHub-Token aus dem Feld (leer = öffentliches Repository). */
    private String ghToken() {
        String t = eGhToken.getText().toString().trim();
        return t.isEmpty() ? null : t;
    }

    /** Token-Feld leeren (beim Verlassen der App), damit es nirgends liegen bleibt. */
    void forgetToken() {
        if (eGhToken != null) eGhToken.setText("");
        if (updateAvail != null && !updateAvail.token.isEmpty()) {
            updateAvail = null;
            if (bInstall != null) bInstall.setVisibility(View.GONE);
        }
    }

    private void pasteLink() {
        ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
        ClipData clip = cm == null ? null : cm.getPrimaryClip();
        CharSequence t = clip != null && clip.getItemCount() > 0 ? clip.getItemAt(0).coerceToText(a) : null;
        ScoreInLinks.Parsed p = ScoreInLinks.parse(t == null ? "" : t.toString());
        if (!p.any()) { msg("In der Zwischenablage ist kein ScoreIn-Link (…:5174/…studioToken=… oder …#/deck?token=…).", Ui.BAD); return; }
        applyParsed(p);
        fillAuto();
        msg("Link übernommen – „Speichern“ tippen.", Ui.OK);
    }

    /** Werte aus einem Link in die Felder übernehmen. */
    void applyParsed(ScoreInLinks.Parsed p) {
        if (!p.studioToken.isEmpty()) eStudio.setText(p.studioToken);
        if (!p.deckToken.isEmpty()) eDeck.setText(p.deckToken);
        if (p.port > 0) eSiPort.setText(Integer.toString(p.port));
        if (!p.host.isEmpty()) eSiHost.setText(p.host.equals(prefs.host()) ? "" : p.host);
    }

    private void checkConnections() {
        if (!store()) return;
        tvConn.setText("Prüfe …");
        tvConn.setTextColor(Ui.ACCENT);
        final Prefs p = prefs;
        new Thread(() -> {
            StringBuilder b = new StringBuilder();
            String h = p.host();
            if (h.isEmpty()) b.append("✗ PC-Helper: noch kein PC gefunden (PC jetzt suchen)\n");
            else {
                HelperClient.Result r = HelperClient.send(h, p.port(), p.key(), "status", 1500, 2000);
                b.append(r.ok ? "✓ PC-Helper " + h + ":" + p.port() + " – Lautstärke " + r.volume + " %"
                        : "✗ PC-Helper " + h + ":" + p.port() + " – " + (r.isHelper ? HelperClient.explain(r) : r.error)).append('\n');
                HelperClient.ScoreInStatus st = HelperClient.scoreInStatus(h, p.port(), p.key());
                if (st.ok) b.append("✓ ScoreIn-Steuerung im Helper").append(st.game.isEmpty() ? "" : " – Spiel „" + st.game + "“").append('\n');
            }
            String sh = p.siHost();
            if (sh.isEmpty()) b.append("✗ ScoreIn-Webseiten: Adresse unbekannt\n");
            else {
                String base = ScoreInLinks.base(sh, p.siPort());
                int code = httpStatus(base);
                b.append(code == 200 ? "✓ ScoreIn-Webseiten " + sh + ":" + p.siPort() + " erreichbar"
                        : "✗ ScoreIn-Webseiten " + sh + ":" + p.siPort() + " – " + (code < 0 ? "nicht erreichbar (läuft ScoreIn?)" : "HTTP " + code)).append('\n');
                b.append(p.siStudioToken().isEmpty() ? "– Tab „ScoreIn Fernbedienung“: studioToken fehlt\n" : "✓ Tab „ScoreIn Fernbedienung“: studioToken eingetragen\n");
                b.append(p.siDeckToken().isEmpty() ? "– Tab „Spielsteuerung“: Deck-Token fehlt\n" : "✓ Tab „Spielsteuerung“: Deck-Token eingetragen\n");
            }
            for (String ip : Discovery.splitList(p.extraAllowed())) {
                int code = httpStatus("http://" + ip + "/");
                b.append(code == 200 ? "✓ Stream-Deck-Dock (ESP) " + ip + " erreichbar" : "✗ Gerät " + ip + " nicht erreichbar").append('\n');
            }
            String me = Discovery.localIPv4();
            b.append("Dieses Tablet: ").append(me == null ? "kein WLAN" : me);
            final String out = b.toString();
            ui.post(() -> { tvConn.setText(out); tvConn.setTextColor(Ui.TEXT); });
        }, "verbindungen").start();
    }

    /** HTTP-Status einer Adresse, -1 = nicht erreichbar. */
    private static int httpStatus(String url) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(2000);
            c.setReadTimeout(2500);
            return c.getResponseCode();
        } catch (Exception e) {
            return -1;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void msg(String s, int color) {
        tvMsg.setText(s);
        tvMsg.setTextColor(color);
    }

    private void toast(String s) {
        Toast.makeText(a, s, Toast.LENGTH_SHORT).show();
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
        String siHost = eSiHost.getText().toString().trim();
        if (siHost.equals(prefs.host())) siHost = "";          // gleicher PC wie der Helper: automatisch mitziehen
        String studio = eStudio.getText().toString().trim();
        String deck = eDeck.getText().toString().trim();
        int siPort;
        try { siPort = Integer.parseInt(eSiPort.getText().toString().trim()); } catch (NumberFormatException e) { siPort = -1; }
        if (!siHost.isEmpty() && !ScoreInLinks.validHost(siHost)) { msg("Adresse des ScoreIn-PCs ungültig", Ui.BAD); return false; }
        if (siPort < 1 || siPort > 65535) { msg("Port der ScoreIn-Webseiten: 1 bis 65535", Ui.BAD); return false; }
        if (!studio.isEmpty() && !ScoreInLinks.validToken(studio)) { msg("studioToken ungültig (Buchstaben/Ziffern)", Ui.BAD); return false; }
        if (!deck.isEmpty() && !ScoreInLinks.validToken(deck)) { msg("Deck-Token ungültig (Buchstaben/Ziffern)", Ui.BAD); return false; }
        String nuliga = eNuliga.getText().toString().trim();
        if (!nuliga.isEmpty() && !nuliga.matches("https?://[^\\s]+")) { msg("Seite für NuLiga Import: muss mit http:// oder https:// beginnen", Ui.BAD); return false; }
        String helperHost = prefs.host();
        String autoNuliga = ScoreInLinks.studioUrl(siHost.isEmpty() ? helperHost : siHost, siPort, studio);
        if (nuliga.equals(autoNuliga)) nuliga = "";             // automatische Adresse nicht fest speichern
        prefs.saveScoreIn(siHost, siPort, studio, deck);
        prefs.setNuligaUrl(nuliga);
        prefs.save(host, port, key, step, String.join(", ", Discovery.splitList(extra)),
                cAllowAll.isChecked(), cKeepOn.isChecked());
        prefs.setWidgetConfirm(cWidgetConfirm.isChecked());
        prefs.setFullscreen(cFull.isChecked());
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
                fillAuto();
                updateFound();
                if (f.result.ok) msg("Gefunden: " + f.host + " – Lautstärke " + f.result.volume + " %", Ui.OK);
                else msg("Helper gefunden auf " + f.host + ", aber: " + HelperClient.explain(f.result), Ui.BAD);
            });
        }, "suche").start();
    }

    private String readTemplate() throws Exception {
        try (InputStream in = a.getAssets().open("streamdeck-helper-template.ps1")) {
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
        a.startActivityForResult(i, REQ_SAVE);
    }

    private void shareScript() {
        String s = makeScript();
        if (s == null) return;
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, "streamdeck-helper.ps1");
        i.putExtra(Intent.EXTRA_TEXT, s);
        a.startActivity(Intent.createChooser(i, "Helper-Skript teilen"));
        msg("Tipp: Am PC den Text im Editor einfügen und als streamdeck-helper.ps1 speichern.", Ui.MUTED);
    }

    void onActivityResult(int req, int result, Intent data) {
        if (req != REQ_SAVE) return;
        if (result != Activity.RESULT_OK || data == null || data.getData() == null || pendingScript == null) return;
        Uri uri = data.getData();
        try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new Exception("Datei nicht beschreibbar");
            out.write(pendingScript);
            msg("Skript gespeichert. Jetzt auf den PC kopieren (z.B. C:\\StreamDeck\\) und der Anleitung oben im Skript folgen.", Ui.OK);
        } catch (Exception e) {
            msg("Speichern fehlgeschlagen: " + e.getMessage(), Ui.BAD);
        }
        pendingScript = null;
    }
}
