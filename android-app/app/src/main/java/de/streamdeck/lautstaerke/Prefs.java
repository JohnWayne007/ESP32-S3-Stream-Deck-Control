package de.streamdeck.lautstaerke;

import android.content.Context;
import android.content.SharedPreferences;

/** Einstellungen der App (alles selbst einstellbar). */
final class Prefs {
    static final int DEFAULT_PORT = 8765;

    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences("einstellungen", Context.MODE_PRIVATE);
        if (key().isEmpty()) sp.edit().putString("key", ScriptBuilder.randomKey()).apply();
    }

    /** Fest eingetragene PC-IP; leer = automatisch suchen */
    String manualHost()        { return sp.getString("host_manual", ""); }
    /** Zuletzt automatisch gefundene PC-IP */
    String foundHost()         { return sp.getString("host_found", ""); }
    int port()                 { return sp.getInt("port", DEFAULT_PORT); }
    String key()               { return sp.getString("key", ""); }
    int step()                 { return sp.getInt("step", 5); }
    String extraAllowed()      { return sp.getString("extra", ""); }
    boolean allowAll()         { return sp.getBoolean("allow_all", false); }
    boolean keepScreenOn()     { return sp.getBoolean("keep_on", true); }

    // ScoreIn-Webseiten (Fernsteuerung und Deck) am ScoreIn-PC
    /** Adresse des ScoreIn-PCs für die Webseiten; leer = derselbe PC wie der Helper */
    String siHostManual()      { return sp.getString("si_host", ""); }
    int siPort()               { return sp.getInt("si_port", ScoreInLinks.DEFAULT_PORT); }
    String siStudioToken()     { return sp.getString("si_studio", ""); }
    String siDeckToken()       { return sp.getString("si_deck", ""); }
    /** Tatsächlich benutzte Adresse */
    String siHost()            { String h = siHostManual(); return h.isEmpty() ? host() : h; }
    void saveScoreIn(String host, int port, String studio, String deck) {
        sp.edit().putString("si_host", host).putInt("si_port", port)
                .putString("si_studio", studio).putString("si_deck", deck).apply();
    }
    /** Werte aus einem geteilten Link übernehmen; nur Enthaltenes wird überschrieben. */
    void applyLink(ScoreInLinks.Parsed p) {
        SharedPreferences.Editor e = sp.edit();
        if (!p.studioToken.isEmpty()) e.putString("si_studio", p.studioToken);
        if (!p.deckToken.isEmpty()) e.putString("si_deck", p.deckToken);
        if (p.port > 0) e.putInt("si_port", p.port);
        if (!p.host.isEmpty()) e.putString("si_host", p.host.equals(host()) ? "" : p.host);
        e.apply();
    }

    /** Seite für den Tab „NuLiga Import“; leer = ScoreIn-Startseite (Fernsteuerung) */
    String nuligaUrl()         { return sp.getString("nuliga_url", ""); }
    void setNuligaUrl(String u) { sp.edit().putString("nuliga_url", u).apply(); }

    // Novastar VX400 (LED-Wand): Presets auf der Seite „Bild & Ton“
    boolean novaOn()           { return sp.getBoolean("nova_on", true); }
    /** Adresse der Weboberfläche (oder nur die IP) */
    String novaUrl()           { return sp.getString("nova_url", Novastar.DEFAULT_URL); }
    String novaHost()          { return Novastar.host(novaUrl()); }
    /** gespeicherte Adresse ohne Vorgabe (für die Übertragung in den Helper) */
    String novaUrlRaw()        { return sp.getString("nova_url", ""); }
    void setNovaUrlCopy(String u) { sp.edit().putString("nova_url", u).apply(); }
    /** Werte aus der App wurden in den Helper (ab 2.7) übertragen */
    boolean migrated()         { return sp.getBoolean("helper_migrated", false); }
    void setMigrated()         { sp.edit().putBoolean("helper_migrated", true).apply(); }
    void saveNovaOn(boolean on) { sp.edit().putBoolean("nova_on", on).apply(); }
    void saveNova(boolean on, String url) {
        sp.edit().putBoolean("nova_on", on).putString("nova_url", url).remove("nova_port").remove("nova_count")
                .remove("nova_names").remove("nova_last").apply();
    }
    /** Zuletzt vom VX400 gelesene Presets (für die Anzeige, solange er nicht erreichbar ist) */
    String novaCache()         { return sp.getString("nova_cache", ""); }
    void setNovaCache(String s) { sp.edit().putString("nova_cache", s).apply(); }

    // eigene Spielzeit (Stream-Deck-Seite, Taste 30/31), 1–99 Minuten je Halbzeit
    int customMin()            { return Ui.clamp(sp.getInt("custom_min", 25), 1, 99); }
    void setCustomMin(int m)   { sp.edit().putInt("custom_min", Ui.clamp(m, 1, 99)).apply(); }

    // Hallen-TV (über den PC-Helper): „Sprecher aus“ auf der Seite „Bild & Ton“
    boolean hallOn()           { return sp.getBoolean("hall_on", true); }
    void setHallOn(boolean on) { sp.edit().putBoolean("hall_on", on).apply(); }

    /** Vollbild: Android-Leisten ausblenden */
    boolean fullscreen()       { return sp.getBoolean("fullscreen", true); }
    void setFullscreen(boolean on) { sp.edit().putBoolean("fullscreen", on).apply(); }

    /** Widget: Spielstart erst nach zweitem Tippen */
    boolean widgetConfirm()    { return sp.getBoolean("w_confirm", true); }
    /** Beim App-Start auf GitHub nach einer neuen Version suchen */
    boolean autoUpdate()       { return sp.getBoolean("upd_auto", true); }
    long lastUpdateCheck()     { return sp.getLong("upd_last", 0); }
    void setLastUpdateCheck(long t) { sp.edit().putLong("upd_last", t).apply(); }
    void setWidgetConfirm(boolean on) { sp.edit().putBoolean("w_confirm", on).apply(); }
    void setAutoUpdate(boolean on)    { sp.edit().putBoolean("upd_auto", on).apply(); }

    /** Zuletzt gefundenes Update (JSON aus android-app.json), leer = keins */
    String updateJson()        { return sp.getString("upd_json", ""); }
    void setUpdateJson(String j) { sp.edit().putString("upd_json", j).apply(); }
    /** Meldung des letzten Installationsversuchs (vom InstallReceiver) */
    String updateMsg()         { return sp.getString("upd_msg", ""); }
    void setUpdateMsg(String m) { sp.edit().putString("upd_msg", m).apply(); }

    boolean autoMode()         { return manualHost().isEmpty(); }
    String host()              { return autoMode() ? foundHost() : manualHost(); }

    void setFoundHost(String h) { sp.edit().putString("host_found", h).apply(); }

    void save(String manualHost, int port, String key, int step, String extra, boolean allowAll, boolean keepOn) {
        sp.edit()
          .putString("host_manual", manualHost)
          .putInt("port", port)
          .putString("key", key)
          .putInt("step", step)
          .putString("extra", extra)
          .putBoolean("allow_all", allowAll)
          .putBoolean("keep_on", keepOn)
          .apply();
    }
}
