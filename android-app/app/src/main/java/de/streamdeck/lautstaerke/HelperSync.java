package de.streamdeck.lautstaerke;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

/**
 * Einstellungen, die der PC-Helper (ab 2.7) für App und ESP speichert: eigene Spielzeit, Schlüssel und Port der
 * ScoreIn-Webseiten, NuLiga-Adresse, Adresse der LED-Wand. Die App hält davon nur eine Kopie (für den Fall, dass
 * der PC gerade nicht erreichbar ist) und schreibt Änderungen immer in den Helper.
 * Beim ersten Kontakt werden Werte, die bisher nur in der App standen, einmal in den Helper übertragen.
 */
final class HelperSync {
    interface Done { void done(HelperClient.Config c); }

    private static final Handler UI = new Handler(Looper.getMainLooper());

    private HelperSync() { }

    /** Werte aus dem Helper holen (im Hintergrund) und in die Kopie der App übernehmen. */
    static void pull(Context ctx, Done done) {
        final Prefs p = new Prefs(ctx);
        final String host = p.host(), key = p.key();
        final int port = p.port();
        if (host.isEmpty()) return;
        new Thread(() -> {
            HelperClient.Config c = HelperClient.config(host, port, key);
            if (c.ok && !p.migrated()) c = migrate(p, host, port, key, c);
            final HelperClient.Config res = c;
            UI.post(() -> {
                Prefs now = new Prefs(ctx);
                if (res.ok && now.migrated()) take(now, res);   // nie eigene Werte verlieren, solange nicht übertragen
                if (done != null) done.done(res);
            });
        }, "helper-config").start();
    }

    /** Bisher nur in der App gespeicherte Werte einmal in den Helper übertragen (nur, was dort noch fehlt). */
    private static HelperClient.Config migrate(Prefs p, String host, int port, String key, HelperClient.Config c) {
        java.util.List<String> kv = new java.util.ArrayList<>();
        if (c.studioToken.isEmpty() && !p.siStudioToken().isEmpty()) { kv.add("studioToken"); kv.add(p.siStudioToken()); }
        if (c.deckToken.isEmpty() && !p.siDeckToken().isEmpty()) { kv.add("deckToken"); kv.add(p.siDeckToken()); }
        if (c.nuligaUrl.isEmpty() && !p.nuligaUrl().isEmpty()) { kv.add("nuligaUrl"); kv.add(p.nuligaUrl()); }
        if (c.novaUrl.isEmpty() && !p.novaUrlRaw().isEmpty()) { kv.add("novaUrl"); kv.add(p.novaUrlRaw()); }
        if (c.gameMin == 25 && p.customMin() != 25) { kv.add("gameMin"); kv.add(Integer.toString(p.customMin())); }
        if (p.siPort() != ScoreInLinks.DEFAULT_PORT && c.siPort == ScoreInLinks.DEFAULT_PORT) { kv.add("siPort"); kv.add(Integer.toString(p.siPort())); }
        if (kv.isEmpty()) { p.setMigrated(); return c; }
        HelperClient.Config n = HelperClient.setConfig(host, port, key, kv.toArray(new String[0]));
        if (n.ok) { p.setMigrated(); return n; }
        return c;
    }

    private static void take(Prefs p, HelperClient.Config c) {
        p.saveScoreIn(p.siHostManual(), c.siPort > 0 ? c.siPort : ScoreInLinks.DEFAULT_PORT, c.studioToken, c.deckToken);
        p.setNuligaUrl(c.nuligaUrl);
        p.setNovaUrlCopy(c.novaUrl);
        if (c.gameMin >= 1 && c.gameMin <= 99) p.setCustomMin(c.gameMin);
    }

    /** Werte in den Helper schreiben (Paare Name, Wert), danach die Kopie aktualisieren. */
    static void push(Context ctx, Done done, String... kv) {
        final Prefs p = new Prefs(ctx);
        final String host = p.host(), key = p.key();
        final int port = p.port();
        if (host.isEmpty()) { if (done != null) { HelperClient.Config c = new HelperClient.Config(); c.error = "PC-Helper nicht gefunden"; done.done(c); } return; }
        new Thread(() -> {
            HelperClient.Config c = HelperClient.setConfig(host, port, key, kv);
            UI.post(() -> {
                if (c.ok) take(new Prefs(ctx), c);
                if (done != null) done.done(c);
            });
        }, "helper-config-set").start();
    }
}
