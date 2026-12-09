package de.streamdeck.lautstaerke;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Tab mit einer ScoreIn-Webseite (Fernsteuerung oder Deck). Der WebView bleibt beim
 * Tab-Wechsel und beim Drehen erhalten, damit die Verbindung zu ScoreIn nicht abreißt.
 */
final class WebPage {

    interface UrlSource { String url(); }

    private final Activity a;
    private final String name;
    private final UrlSource source;
    private final Runnable openSettings;
    private FrameLayout root;
    private WebView web;
    private LinearLayout panel;
    private TextView panelText;
    private String loadedUrl;
    private boolean failed;

    WebPage(Activity a, String name, UrlSource source, Runnable openSettings) {
        this.a = a;
        this.name = name;
        this.source = source;
        this.openSettings = openSettings;
    }

    /** Ansicht für den Tab; bei jedem Neuaufbau der Oberfläche wiederverwendet. */
    View view() {
        ensureRoot();
        ViewGroup parent = (ViewGroup) root.getParent();
        if (parent != null) parent.removeView(root);
        return root;
    }

    private void ensureRoot() {
        if (root == null) {
            root = new FrameLayout(a);
            root.setBackgroundColor(Ui.BG);
            panel = new LinearLayout(a);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setGravity(Gravity.CENTER);
            int p = Ui.dp(a, 32);
            panel.setPadding(p, p, p, p);
            panelText = Ui.text(a, "", 18, Ui.TEXT, false);
            panelText.setGravity(Gravity.CENTER);
            panel.addView(panelText);
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER);
            Button retry = Ui.button(a, "Erneut versuchen", 17, Ui.BLUE, Ui.TEXT);
            retry.setOnClickListener(v -> reload());
            Button settings = Ui.button(a, "Einstellungen", 17, Ui.GREY, Ui.TEXT);
            settings.setOnClickListener(v -> openSettings.run());
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(Ui.dp(a, 210), Ui.dp(a, 54));
            bl.setMargins(Ui.dp(a, 8), Ui.dp(a, 20), Ui.dp(a, 8), 0);
            row.addView(retry, bl);
            LinearLayout.LayoutParams bl2 = new LinearLayout.LayoutParams(Ui.dp(a, 210), Ui.dp(a, 54));
            bl2.setMargins(Ui.dp(a, 8), Ui.dp(a, 20), Ui.dp(a, 8), 0);
            row.addView(settings, bl2);
            panel.addView(row);
            root.addView(panel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        }
    }

    /** Tab wird angezeigt: beim ersten Mal (oder nach geänderter Adresse) laden. */
    void show() {
        String url = source.url();
        if (url == null) {
            showPanel("„" + name + "“ ist noch nicht eingerichtet.\n\n"
                    + "In den Einstellungen unter „ScoreIn-Webseiten“ den Token eintragen – oder den Link aus ScoreIn "
                    + "im Browser des Tablets öffnen und über „Teilen“ an diese App schicken.");
            return;
        }
        if (url.equals(loadedUrl) && !failed) return;
        load(url);
    }

    /** Neu laden (z.B. nach einem Neustart von ScoreIn). */
    void reload() {
        String url = source.url();
        if (url == null) { show(); return; }
        load(url);
    }

    boolean loaded() { return loadedUrl != null; }

    boolean goBack() {
        if (web != null && web.getVisibility() == View.VISIBLE && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return false;
    }

    void onPause()  { if (web != null) web.onPause(); }
    void onResume() { if (web != null) web.onResume(); }

    void destroy() {
        if (web != null) {
            web.destroy();
            web = null;
        }
    }

    private void showPanel(String text) {
        ensureRoot();
        panelText.setText(text);
        panel.setVisibility(View.VISIBLE);
        if (web != null) web.setVisibility(View.INVISIBLE);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void ensureWeb() {
        if (web != null) return;
        web = new WebView(a);
        web.setBackgroundColor(Ui.BG);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setTextZoom(100);                     // System-Schriftgröße nicht auf ScoreIn anwenden
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                Uri cur = loadedUrl == null ? null : Uri.parse(loadedUrl);
                if (cur != null && u.getHost() != null && u.getHost().equals(cur.getHost())) return false;
                try { a.startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;                    // fremde Seiten im normalen Browser öffnen
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (!failed) {
                    panel.setVisibility(View.GONE);
                    v.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (!r.isForMainFrame()) return;
                failed = true;
                showPanel("ScoreIn ist nicht erreichbar (" + e.getDescription() + ").\n\n"
                        + "Läuft ScoreIn Studio am PC " + Uri.parse(loadedUrl).getHost() + "? "
                        + "Nach einem Neustart von ScoreIn einfach „Erneut versuchen“.");
            }

            @Override
            public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse resp) {
                if (!r.isForMainFrame()) return;
                failed = true;
                int code = resp.getStatusCode();
                showPanel("ScoreIn antwortet mit Fehler " + code
                        + (code == 401 || code == 403 ? " – stimmt der Token in den Einstellungen?" : "."));
            }
        });
        root.addView(web, 0, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }

    private void load(String url) {
        ensureRoot();
        ensureWeb();
        failed = false;
        loadedUrl = url;
        panelText.setText("Verbinde mit ScoreIn …");
        panel.setVisibility(View.VISIBLE);
        web.setVisibility(View.INVISIBLE);
        web.loadUrl(url);
    }
}
