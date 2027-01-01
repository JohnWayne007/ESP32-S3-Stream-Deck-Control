package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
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
    private EditText eRemote, eDeckUrl, eGhToken, eNuliga;
    private EditText eNovaUrl;
    private CheckBox cNova, cHall;
    private HallButtons hallButtons;
    private TextView tvConn;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private EditText eHost, ePort, eKey, eStep, eExtra;
    private Button bShowKey;
    private static final int KEY_HIDDEN = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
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
        eRemote.setText("");
        eDeckUrl.setText("");
        eNuliga.setText("");
        showUrls();
        updateFound();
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

        LinearLayout root = col;
        // --- Hallen-TV ---
        col = card(root, "Hallen-TV (Handball Display System)");
        col.addView(hint("Bereich „Hallen-TV“ mit der Taste Sprecher ein/aus auf der Seite „Bild & Ton“. "
                + "Die App fragt über den PC-Helper (ab Version 2.5); Adresse und Token des Hallen-TV werden dort in den "
                + "Einstellungen eingetragen, nicht hier."));
        cHall = check(col, "Bereich „Hallen-TV“ auf der Seite „Bild & Ton“ anzeigen", prefs.hallOn());

        sub(col, "Schaltflächen");
        col.addView(hint("Alle Schaltflächen der Service-Seite des Hallen-TV. Reboot, Restart und Caches löschen "
                + "fragen vorher nach."));
        hallButtons = new HallButtons(a);
        hallButtons.build(col);

        // --- ScoreIn-PC ---
        col = card(root, "Verbindung zum Hallen-PC (ScoreIn-PC)");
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
        // Schlüssel verdeckt; „Anzeigen“ blendet ihn ein
        eKey = field(keyCol, "Schlüssel (muss im Helper-Skript am PC gleich sein)", prefs.key(), KEY_HIDDEN, "");
        eKey.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        keyRow.addView(keyCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bShowKey = Ui.button(a, "Anzeigen", 16, Ui.GREY, Ui.TEXT);
        bShowKey.setOnClickListener(v -> {
            boolean hidden = eKey.getTransformationMethod() instanceof PasswordTransformationMethod;
            eKey.setTransformationMethod(hidden ? HideReturnsTransformationMethod.getInstance()
                    : PasswordTransformationMethod.getInstance());
            eKey.setSelection(eKey.getText().length());
            bShowKey.setText(hidden ? "Ausblenden" : "Anzeigen");
        });
        LinearLayout.LayoutParams shp = new LinearLayout.LayoutParams(Ui.dp(a, 130), Ui.dp(a, 48));
        shp.setMargins(Ui.dp(a, 8), 0, 0, Ui.dp(a, 2));
        keyRow.addView(bShowKey, shp);
        Button bNewKey = Ui.button(a, "Neu", 16, Ui.GREY, Ui.TEXT);
        bNewKey.setOnClickListener(v -> eKey.setText(ScriptBuilder.randomKey()));
        LinearLayout.LayoutParams kp = new LinearLayout.LayoutParams(Ui.dp(a, 90), Ui.dp(a, 48));
        kp.setMargins(Ui.dp(a, 8), 0, 0, Ui.dp(a, 2));
        keyRow.addView(bNewKey, kp);
        col.addView(keyRow);
        // --- LED-Wand (Novastar VX400) ---
        col = card(root, "LED-Wand (Novastar VX400)");
        col.addView(hint("Die Presets des VX400 auf der Seite „Bild & Ton“ anzeigen und per Taste laden. Der PC-Helper "
                + "(ab 2.7) liest die Presets mit ihren Namen vom Gerät und steuert es – die App spricht nur mit dem Helper. "
                + "Die Adresse wird im PC-Helper gespeichert; als Adresse genügt die der Novastar-Weboberfläche oder nur die IP."));
        cNova = check(col, "Presets der LED-Wand auf der Seite „Bild & Ton“ anzeigen", prefs.novaOn());
        eNovaUrl = field(col, "Adresse der Novastar (Weboberfläche oder IP) – wird im PC-Helper gespeichert", prefs.novaUrl(),
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, Novastar.DEFAULT_URL);
        Button bNovaWeb = Ui.button(a, "Novastar-Weboberfläche öffnen", 17, Ui.GREY, Ui.TEXT);
        bNovaWeb.setOnClickListener(v -> {
            String u = eNovaUrl.getText().toString().trim();
            if (u.isEmpty()) u = Novastar.DEFAULT_URL;
            if (!u.matches("(?i)https?://.*")) u = "http://" + u;
            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); }
            catch (Exception e) { toast("Kein Browser gefunden"); }
        });
        col.addView(bNovaWeb, rowParams());

        // --- ScoreIn-Webseiten (Tabs „ScoreIn Fernbedienung“, „Spielsteuerung“, „NuLiga Import“) ---
        col = card(root, "ScoreIn-Webseiten (vollständige Adressen)");
        col.addView(hint("Die Schlüssel (Token) und die NuLiga-Adresse werden im PC-Helper gespeichert (ab 2.7) und gelten damit für alle Tablets. "
                + "Die Adressen werden automatisch aus der IP des ScoreIn-PCs gebaut, sobald der PC bekannt ist. "
                + "Bei Fernbedienung und Spielsteuerung fehlt dann nur noch der Token am Ende. Am einfachsten: den "
                + "Link aus ScoreIn im Browser des Tablets öffnen und über „Teilen“ an diese App schicken – oder den Token "
                + "hier am Ende der Adresse einfügen. Automatisch gebaute Adressen ziehen bei einer neuen PC-IP mit."));
        eRemote = field(col, "ScoreIn Fernbedienung", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "http://PC:5174/?studioToken=…#/");
        eDeckUrl = field(col, "Spielsteuerung (Deck)", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "http://PC:5174/#/deck?token=…");
        eNuliga = field(col, "NuLiga Import", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, "http://PC:" + ScoreInLinks.NULIGA_PORT + "/");
        showUrls();

        // --- Verbindungen ---
        col = card(root, "Verbindungen prüfen");
        col.addView(hint("Prüft PC-Helper, ScoreIn-Webseiten, die LED-Wand (Novastar) und das Stream-Deck-Dock (ESP, aus „Weitere erlaubte Geräte“)."));
        Button bConn = Ui.button(a, "Verbindungen prüfen", 17, Ui.BLUE, Ui.TEXT);
        bConn.setOnClickListener(v -> checkConnections());
        col.addView(bConn, rowParams());
        tvConn = Ui.text(a, "", 15, Ui.TEXT, false);
        tvConn.setPadding(0, Ui.dp(a, 8), 0, 0);
        col.addView(tvConn);

        // --- Tablet & Anzeige ---
        col = card(root, "Tablet & Anzeige");
        cKeepOn = check(col, "Bildschirm in der App nicht ausschalten", prefs.keepScreenOn());
        cFull = check(col, "Vollbild – Android-Leisten ausblenden (vom Bildschirmrand wischen zeigt sie kurz)", prefs.fullscreen());
        cWidgetConfirm = check(col, "Widget: Spiel erst nach zweitem Tippen starten (Schutz vor versehentlichem Tippen)",
                prefs.widgetConfirm());


        // --- Helper-Skript ---
        col = card(root, "Helper-Skript für den PC");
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
        col = card(root, "App-Update (GitHub)");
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
        col = card(root, "Info & Lizenzen");
        col.addView(hint(Licenses.TEXT));

        col = root;

        tvMsg = Ui.text(a, "", 15, Ui.MUTED, false);
        tvMsg.setPadding(0, Ui.dp(a, 14), 0, 0);
        col.addView(tvMsg);

        Button bStore = Ui.button(a, "Speichern", 18, Ui.ACCENT, Ui.BG);
        bStore.setOnClickListener(v -> {
            if (!store()) return;
            host.settingsSaved();
            msg("Gespeichert – übertrage in den PC-Helper …", Ui.ACCENT);
            Prefs p = new Prefs(a);
            HelperSync.push(a, c -> {
                if (c.ok) { toast("Gespeichert"); msg("Gespeichert (im PC-Helper).", Ui.OK); }
                else msg("In der App gespeichert, aber nicht im PC-Helper: " + c.error, Ui.BAD);
            }, "studioToken", p.siStudioToken(), "deckToken", p.siDeckToken(), "siPort", Integer.toString(p.siPort()),
                    "nuligaUrl", p.nuligaUrl(), "novaUrl", p.novaUrlRaw());
        });
        LinearLayout.LayoutParams stp = rowParams();
        stp.height = Ui.dp(a, 56);
        stp.topMargin = Ui.dp(a, 18);
        col.addView(bStore, stp);
        return scroll;
    }

    // ---------------------------------------------------------------------

    /** Bereich als abgesetzte Karte mit Überschrift; Inhalt wird in die zurückgegebene Spalte gelegt. */
    private LinearLayout card(LinearLayout root, String title) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.box(a, Ui.CARD, Ui.LINE));
        int p = Ui.dp(a, 16);
        c.setPadding(p, Ui.dp(a, 4), p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(a, 16);
        root.addView(c, lp);
        section(c, title);
        return c;
    }

    /** Zwischenüberschrift innerhalb einer Karte */
    private void sub(LinearLayout col, String title) {
        TextView t = Ui.text(a, title, 15, Ui.TEXT, true);
        t.setPadding(0, Ui.dp(a, 14), 0, Ui.dp(a, 2));
        col.addView(t);
    }

    private void section(LinearLayout col, String title) {
        TextView t = Ui.text(a, title.toUpperCase(), 14, Ui.ACCENT, true);
        t.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 4));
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
        e.setSingleLine(true);       // zuerst: setSingleLine() würde sonst die Passwort-Verdeckung aufheben
        e.setInputType(type);
        if ((type & InputType.TYPE_MASK_VARIATION) == InputType.TYPE_TEXT_VARIATION_PASSWORD) {
            e.setTransformationMethod(PasswordTransformationMethod.getInstance());
        }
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

    /** Gespeicherte bzw. automatisch gebaute Adressen in leere Felder schreiben. */
    private void showUrls() {
        Prefs p = new Prefs(a);
        String host = p.siHost();
        if (eRemote.getText().toString().trim().isEmpty())
            eRemote.setText(ScoreInLinks.studioShown(host, p.siPort(), p.siStudioToken()));
        if (eDeckUrl.getText().toString().trim().isEmpty())
            eDeckUrl.setText(ScoreInLinks.deckShown(host, p.siPort(), p.siDeckToken()));
        if (eNuliga.getText().toString().trim().isEmpty()) {
            String u = p.nuligaUrl().isEmpty() ? ScoreInLinks.nuligaUrl(host) : p.nuligaUrl();
            eNuliga.setText(u == null ? "" : u);
        }
    }

    /** Schlüssel wieder verdecken (beim Öffnen des Tabs). */
    void hideKey() {
        if (eKey == null || eKey.getTransformationMethod() instanceof PasswordTransformationMethod) return;
        eKey.setTransformationMethod(PasswordTransformationMethod.getInstance());
        if (bShowKey != null) bShowKey.setText("Anzeigen");
    }

    /** Ist der PC (inzwischen) bekannt: leere Adressfelder automatisch füllen. */
    void fillAuto() {
        if (eRemote == null) return;
        showUrls();
    }

    void onResume() {
        HelperSync.pull(a, c -> {
            if (!c.ok || eRemote == null) return;
            prefs = new Prefs(a);
            eRemote.setText("");
            eDeckUrl.setText("");
            eNuliga.setText("");
            if (!c.novaUrl.isEmpty()) eNovaUrl.setText(c.novaUrl);
            showUrls();
        });
        if (hallButtons != null) hallButtons.refresh();
        fillAuto();
        hideKey();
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

    /** Werte aus einem Link in die Felder übernehmen. */
    void applyParsed(ScoreInLinks.Parsed p) {
        int port = p.port > 0 ? p.port : ScoreInLinks.DEFAULT_PORT;
        String host = p.host.isEmpty() ? new Prefs(a).siHost() : p.host;
        if (!p.studioToken.isEmpty()) eRemote.setText(ScoreInLinks.studioUrl(host, port, p.studioToken));
        if (!p.deckToken.isEmpty()) eDeckUrl.setText(ScoreInLinks.deckUrl(host, port, p.deckToken));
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
                b.append(r.ok ? "✓ PC-Helper http://" + h + ":" + p.port() + "/ – Lautstärke " + r.volume + " %"
                        : "✗ PC-Helper http://" + h + ":" + p.port() + "/ – " + (r.isHelper ? HelperClient.explain(r) : r.error)).append('\n');
                HelperClient.ScoreInStatus st = HelperClient.scoreInStatus(h, p.port(), p.key());
                if (st.ok) b.append("✓ ScoreIn-Steuerung im Helper").append(st.game.isEmpty() ? "" : " – Spiel „" + st.game + "“").append('\n');
                if (p.hallOn()) {
                    HelperClient.HallStatus hs = HelperClient.hallStatus(h, p.port(), p.key());
                    b.append(hs.ok ? "✓ Hallen-TV – Sprecher " + (hs.speaker == 1 ? "an" : hs.speaker == 0 ? "aus" : "unbekannt")
                            : "✗ Hallen-TV – " + hs.error).append('\n');
                }
            }
            String sh = p.siHost();
            if (sh.isEmpty()) b.append("✗ ScoreIn-Webseiten: Adresse unbekannt\n");
            else {
                String base = ScoreInLinks.base(sh, p.siPort());
                int code = httpStatus(base);
                String ok = code == 200 ? "✓ " : "✗ ";
                String why = code == 200 ? "" : " – " + (code < 0 ? "nicht erreichbar (läuft ScoreIn?)" : "HTTP " + code);
                b.append(ok).append("ScoreIn Fernbedienung: ").append(ScoreInLinks.studioShown(sh, p.siPort(), p.siStudioToken()))
                        .append(p.siStudioToken().isEmpty() ? " – Token fehlt" : "").append(why).append('\n');
                b.append(ok).append("Spielsteuerung: ").append(ScoreInLinks.deckShown(sh, p.siPort(), p.siDeckToken()))
                        .append(p.siDeckToken().isEmpty() ? " – Token fehlt" : "").append(why).append('\n');
                String nu = p.nuligaUrl().isEmpty() ? ScoreInLinks.nuligaUrl(sh) : p.nuligaUrl();
                int nc = httpStatus(nu);
                b.append(nc >= 200 && nc < 400 ? "✓ " : "✗ ").append("NuLiga Import: ").append(nu)
                        .append(nc >= 200 && nc < 400 ? "" : " – " + (nc < 0 ? "nicht erreichbar" : "HTTP " + nc)).append('\n');
            }
            if (p.novaOn() && !h.isEmpty()) {
                Novastar.Result nr = HelperClient.novaStatus(h, p.port(), p.key());
                String nh = nr.host;
                if (nr.ok) {
                    Novastar.Preset act = nr.active();
                    b.append("✓ LED-Wand (Novastar) ").append(nh).append(" – ").append(nr.presets.size()).append(" Presets")
                            .append(act != null ? ", aktiv: " + act.name : "").append('\n');
                } else {
                    b.append("✗ LED-Wand (Novastar, über den Helper) ").append(nh.isEmpty() ? "– " + nr.error : nh + " – " + nr.error).append('\n');
                }
            }
            for (String ip : Discovery.splitList(p.extraAllowed())) {
                int code = httpStatus("http://" + ip + "/");
                b.append(code == 200 ? "✓ Stream-Deck-Dock (ESP) http://" + ip + "/" : "✗ Gerät http://" + ip + "/ nicht erreichbar").append('\n');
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
        String rUrl = eRemote.getText().toString().trim();
        String dUrl = eDeckUrl.getText().toString().trim();
        String nuliga = eNuliga.getText().toString().trim();
        ScoreInLinks.Parsed rh = ScoreInLinks.hostPort(rUrl), dh = ScoreInLinks.hostPort(dUrl);
        if (!rUrl.isEmpty() && rh.host.isEmpty()) { msg("ScoreIn Fernbedienung: Adresse muss mit http:// beginnen", Ui.BAD); return false; }
        if (!dUrl.isEmpty() && dh.host.isEmpty()) { msg("Spielsteuerung: Adresse muss mit http:// beginnen", Ui.BAD); return false; }
        if (!nuliga.isEmpty() && !nuliga.matches("https?://[^\\s]+")) { msg("NuLiga Import: Adresse muss mit http:// oder https:// beginnen", Ui.BAD); return false; }
        String studio = ScoreInLinks.parse(rUrl).studioToken;
        String deck = ScoreInLinks.parse(dUrl).deckToken;
        if (rUrl.matches(".*studioToken=[^#&]+.*") && studio.isEmpty()) { msg("ScoreIn Fernbedienung: Token ungültig", Ui.BAD); return false; }
        if (dUrl.matches(".*token=[^#&]+.*") && deck.isEmpty()) { msg("Spielsteuerung: Token ungültig", Ui.BAD); return false; }
        String siHost = !rh.host.isEmpty() ? rh.host : dh.host;
        int siPort = rh.port > 0 ? rh.port : dh.port > 0 ? dh.port : ScoreInLinks.DEFAULT_PORT;
        String pcHost = host.isEmpty() ? prefs.foundHost() : host;   // PC des Helpers (fest oder gefunden)
        String effective = siHost.isEmpty() ? pcHost : siHost;
        if (siHost.equals(pcHost)) siHost = "";                  // gleicher PC wie der Helper: automatisch mitziehen
        if (nuliga.equals(ScoreInLinks.nuligaUrl(effective)) || nuliga.equals(ScoreInLinks.nuligaUrl(pcHost))) nuliga = "";
        String novaUrl = eNovaUrl.getText().toString().trim();
        if (cNova.isChecked() && Novastar.host(novaUrl).isEmpty()) { msg("Novastar: Adresse fehlt (z. B. " + Novastar.DEFAULT_URL + ")", Ui.BAD); return false; }
        prefs.saveNova(cNova.isChecked(), novaUrl);
        prefs.setHallOn(cHall.isChecked());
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
