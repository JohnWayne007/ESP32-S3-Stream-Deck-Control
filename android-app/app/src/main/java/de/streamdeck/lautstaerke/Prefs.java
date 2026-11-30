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
