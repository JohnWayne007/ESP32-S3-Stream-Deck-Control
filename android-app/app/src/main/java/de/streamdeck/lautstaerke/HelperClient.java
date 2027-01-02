package de.streamdeck.lautstaerke;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spricht mit dem Stream-Deck-Helper (streamdeck-helper.exe oder .ps1) auf dem ScoreIn-PC:
 * GET /status|mute|down|up|max|set?v=..&key=..  ->  {"ok":true,"volume":45,"muted":false}
 * Nur streamdeck-helper.exe ab 2.0:
 * GET /scorein/start?min=20&key=..  ->  {"ok":true,"started":true}
 * GET /scorein/status?key=..        ->  {"ok":true,"scorein":{"busy":"starting"|"","last":"…","lastOk":true}}
 * Ab 2.4: GET /halltv/status bzw. /halltv/sprecher-off -> {"ok":true,"halltv":{"speaker":"on"|"off"|"unknown",…}}
 * Reines Java (ohne Android), damit es auch am PC getestet werden kann.
 */
public final class HelperClient {

    /** Ergebnis einer Anfrage. */
    public static final class Result {
        public boolean reachable;     // TCP-Verbindung aufgebaut
        public boolean isHelper;      // Antwort stammt vom Stream-Deck-Helper
        public boolean ok;            // Befehl ausgeführt
        public int volume = -1;
        public boolean muted;
        public String error = "";
        public String json = "";      // Antwort im Rohtext (für ScoreIn-Status)

        @Override public String toString() {
            return "reachable=" + reachable + " helper=" + isHelper + " ok=" + ok
                    + " vol=" + volume + " muted=" + muted + " err=" + error;
        }
    }

    private static final Pattern P_OK = Pattern.compile("\"ok\"\\s*:\\s*(true|false)");
    private static final Pattern P_VOL = Pattern.compile("\"volume\"\\s*:\\s*(-?\\d+)");
    private static final Pattern P_MUTED = Pattern.compile("\"muted\"\\s*:\\s*(true|false)");
    private static final Pattern P_ERR = Pattern.compile("\"error\"\\s*:\\s*\"([^\"]*)\"");

    private HelperClient() { }

    /** cmd z.B. "status", "mute", "down", "up", "max", "set?v=60" */
    public static Result send(String host, int port, String key, String cmd, int connectTimeoutMs, int readTimeoutMs) {
        Result r = new Result();
        String path = "/" + cmd + (cmd.contains("?") ? "&" : "?") + "key=" + enc(key);
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), connectTimeoutMs);
            r.reachable = true;
            s.setSoTimeout(readTimeoutMs);
            OutputStream out = s.getOutputStream();
            out.write(("GET " + path + " HTTP/1.0\r\nHost: " + host + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = s.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[512];
            int n;
            while ((n = in.read(b)) > 0 && buf.size() < 16384) buf.write(b, 0, n);
            String resp = buf.toString("UTF-8");
            int body = resp.indexOf("\r\n\r\n");
            String json = body >= 0 ? resp.substring(body + 4) : resp;
            r.json = json;
            Matcher m = P_OK.matcher(json);
            if (!m.find()) {
                r.error = "keine Antwort vom Helper";
                return r;
            }
            r.isHelper = json.contains("\"volume\"") || json.contains("\"scorein\"") || json.contains("\"halltv\"") || json.contains("\"started\"")
                    || json.contains("\"nova\"") || json.contains("\"config\"")
                    || json.contains("Schluessel") || json.contains("nicht erlaubt") || json.contains("unbekannter Befehl");
            r.ok = m.group(1).equals("true");
            Matcher v = P_VOL.matcher(json);
            if (v.find()) r.volume = Integer.parseInt(v.group(1));
            Matcher mu = P_MUTED.matcher(json);
            if (mu.find()) r.muted = mu.group(1).equals("true");
            Matcher e = P_ERR.matcher(json);
            if (e.find()) r.error = e.group(1);
            if (!r.ok && r.error.isEmpty()) r.error = "Fehler";
        } catch (java.net.SocketTimeoutException e) {
            r.error = r.reachable ? "Helper antwortet nicht" : "PC nicht erreichbar";
        } catch (Exception e) {
            r.error = r.reachable ? "Verbindung abgebrochen" : "PC nicht erreichbar";
        }
        return r;
    }

    // ---------------------------------------------------------------- LED-Wand über den Helper (ab 2.7)

    /** Stand der LED-Wand (Presets, Schwarz) – der Helper fragt den VX400 ab. */
    public static Novastar.Result novaStatus(String host, int port, String key) {
        return nova(send(host, port, key, "nova/status", 1500, 8000));
    }

    public static Novastar.Result novaPreset(String host, int port, String key, int serial) {
        return nova(send(host, port, key, "nova/preset?serial=" + serial, 1500, 14000));
    }

    public static Novastar.Result novaBlack(String host, int port, String key, boolean on) {
        return nova(send(host, port, key, "nova/black?on=" + (on ? 1 : 0), 1500, 14000));
    }

    /** Modus der Taste „Schwarz“ setzen (Helper ab 3.1): "on", "off", "auto" oder "next". */
    public static Novastar.Result novaMode(String host, int port, String key, String mode) {
        return nova(send(host, port, key, "nova/mode?set=" + mode, 1500, 14000));
    }

    private static Novastar.Result nova(Result r) {
        Novastar.Result n = new Novastar.Result();
        if (!r.reachable || !r.isHelper) { n.error = r.reachable ? "Helper ab 2.7 nötig" : "PC-Helper nicht erreichbar"; return n; }
        try {
            Object root = Novastar.Json.parse(r.json);
            Object nv = Novastar.path(root, "nova");
            if (!(nv instanceof java.util.Map)) { n.error = r.error.isEmpty() ? "Helper ab 2.7 nötig" : r.error; return n; }
            boolean reach = Boolean.TRUE.equals(Novastar.path(nv, "reachable"));
            n.configured = Boolean.TRUE.equals(Novastar.path(nv, "configured"));
            n.host = Novastar.str(Novastar.path(nv, "host"));
            n.black = Novastar.num(Novastar.path(nv, "black"));
            n.mode = Novastar.str(Novastar.path(nv, "mode"));
            n.autoAvail = Boolean.TRUE.equals(Novastar.path(nv, "autoAvail"));
            n.autoMin = Novastar.num(Novastar.path(nv, "autoMin"));
            Object al = Novastar.path(nv, "autoLeft");
            n.autoLeft = al == null ? -1 : Novastar.num(al);
            Object list = Novastar.path(nv, "presets");
            if (list instanceof java.util.List) for (Object o : (java.util.List<?>) list) {
                Novastar.Preset p = new Novastar.Preset();
                p.serial = Novastar.num(Novastar.path(o, "serial"));
                p.guid = Novastar.str(Novastar.path(o, "guid"));
                p.name = Novastar.str(Novastar.path(o, "name"));
                p.active = Boolean.TRUE.equals(Novastar.path(o, "active"));
                if (!p.guid.isEmpty()) n.presets.add(p);
            }
            String err = Novastar.str(Novastar.path(root, "error"));
            if (err.isEmpty()) err = Novastar.str(Novastar.path(nv, "error"));
            n.ok = r.ok && reach;
            n.error = n.ok ? "" : (err.isEmpty() ? "LED-Wand nicht erreichbar" : err);
            n.listValid = reach || !n.presets.isEmpty();
        } catch (Exception e) {
            n.error = "Antwort des Helpers unlesbar";
        }
        return n;
    }

    // ---------------------------------------------------------------- Einstellungen im Helper (ab 2.7)

    /** Einstellungen, die der Helper für App und ESP speichert. */
    public static final class Config {
        public boolean ok;
        public String error = "";
        public int gameMin, siPort;
        public String studioToken = "", deckToken = "", nuligaUrl = "", novaUrl = "";
        public boolean hallConfigured;
        /** LED-Wand automatisch schwarz (Helper ab 3.0): hasAutoBlack = vom Helper gemeldet; autoBlackLeft in s, -1 = aus, 0 = geschaltet */
        public boolean hasAutoBlack, autoBlack;
        public int autoBlackMin = 15, autoBlackLeft = -1;
    }

    public static Config config(String host, int port, String key) {
        return parseConfig(send(host, port, key, "config", 1500, 3000));
    }

    /** Nur die übergebenen Werte ändern: Paare Name, Wert (leerer Wert = löschen). */
    public static Config setConfig(String host, int port, String key, String... kv) {
        StringBuilder q = new StringBuilder("config/set");
        for (int i = 0; i + 1 < kv.length; i += 2) q.append(i == 0 ? '?' : '&').append(kv[i]).append('=').append(enc(kv[i + 1]));
        return parseConfig(send(host, port, key, q.toString(), 1500, 4000));
    }

    private static Config parseConfig(Result r) {
        Config c = new Config();
        if (!r.reachable) { c.error = "PC-Helper nicht erreichbar"; return c; }
        try {
            Object root = Novastar.Json.parse(r.json);
            Object cf = Novastar.path(root, "config");
            if (!(cf instanceof java.util.Map)) { c.error = r.error.isEmpty() || "unbekannter Befehl".equals(r.error) ? "Helper ab 2.7 nötig" : r.error; return c; }
            c.gameMin = Novastar.num(Novastar.path(cf, "gameMin"));
            c.siPort = Novastar.num(Novastar.path(cf, "siPort"));
            c.studioToken = Novastar.str(Novastar.path(cf, "studioToken"));
            c.deckToken = Novastar.str(Novastar.path(cf, "deckToken"));
            c.nuligaUrl = Novastar.str(Novastar.path(cf, "nuligaUrl"));
            c.novaUrl = Novastar.str(Novastar.path(cf, "novaUrl"));
            c.hallConfigured = Boolean.TRUE.equals(Novastar.path(cf, "hallConfigured"));
            Object ab = Novastar.path(cf, "autoBlack");
            if (ab instanceof Boolean) {
                c.hasAutoBlack = true;
                c.autoBlack = (Boolean) ab;
                int m = Novastar.num(Novastar.path(cf, "autoBlackMin"));
                if (m > 0) c.autoBlackMin = m;
                Object l = Novastar.path(cf, "autoBlackLeft");
                c.autoBlackLeft = l == null ? -1 : Novastar.num(l);
            }
            c.ok = true;
        } catch (Exception e) {
            c.error = "Antwort des Helpers unlesbar";
        }
        return c;
    }

    /** Zustand eines ScoreIn-Starts beim Helper. */
    public static final class ScoreInStatus {
        public boolean ok;            // Abfrage erfolgreich
        public boolean busy;          // Helper startet/beendet gerade ScoreIn
        public boolean lastOk;
        public String last = "";      // Meldung des letzten Auftrags
        public String game = "";      // eingestelltes Spiel, z.B. "Heim gegen Gast"
        public String error = "";
        /** Ablauf beim Spielstart (Helper ab 2.5.2): je Schritt {key, text}; leer bei älterem Helper */
        public final java.util.List<String[]> plan = new java.util.ArrayList<>();
        public String stage = "";     // Schritt, der gerade läuft
        public String stageText = ""; // z. B. "Spiel wird zurückgesetzt …"
        public int step, steps;       // Schritt 3 von 7 (0 = unbekannt)
        /** Ergebnis je Schritt des letzten Starts (Helper ab 2.5.3): ok, fail, skip */
        public final java.util.Map<String, String> results = new java.util.HashMap<>();
        public boolean clockRunning;  // Spieluhr läuft (Helper ab 2.7)
        public int gameHalf;          // Minuten je Halbzeit des eingestellten Spiels (Helper ab 2.5.5; 0 = unbekannt)
    }

    private static final Pattern P_GAMEHALF = Pattern.compile("\"gameHalf\"\\s*:\\s*(\\d+)");

    private static final Pattern P_RESULTS = Pattern.compile("\"results\"\\s*:\\s*\\{([^}]*)\\}");
    private static final Pattern P_RES = Pattern.compile("\"([a-z]+)\"\\s*:\\s*\"([a-z]+)\"");

    private static final Pattern P_STAGETEXT = Pattern.compile("\"stageText\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern P_STEPNO = Pattern.compile("\"step\"\\s*:\\s*(\\d+)");
    private static final Pattern P_STEPS = Pattern.compile("\"steps\"\\s*:\\s*(\\d+)");

    private static final Pattern P_PLAN = Pattern.compile("\"plan\"\\s*:\\s*\\[(.*?)\\]");
    private static final Pattern P_STEP = Pattern.compile(
            "\\{\"key\":\"([a-z]+)\",\"text\":\"((?:[^\"\\\\]|\\\\.)*)\"\\}");
    private static final Pattern P_STAGE = Pattern.compile("\"stage\"\\s*:\\s*\"([a-z]*)\"");

    private static final Pattern P_BUSY = Pattern.compile("\"busy\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern P_LAST = Pattern.compile("\"last\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern P_GAME = Pattern.compile("\"game\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern P_LASTOK = Pattern.compile("\"lastOk\"\\s*:\\s*(true|false)");

    /** Startet ScoreIn mit dem im Helper eingestellten Spiel und 2 × min Minuten. */
    public static Result startGame(String host, int port, String key, int min) {
        return send(host, port, key, "scorein/start?min=" + min, 1500, 4000);
    }

    public static ScoreInStatus scoreInStatus(String host, int port, String key) {
        ScoreInStatus st = new ScoreInStatus();
        Result r = send(host, port, key, "scorein/status", 1500, 3000);
        if (!r.ok) {
            st.error = explain(r);
            return st;
        }
        st.ok = true;
        Matcher m = P_BUSY.matcher(r.json);
        st.busy = m.find() && !m.group(1).isEmpty();
        m = P_LAST.matcher(r.json);
        if (m.find()) st.last = unescape(m.group(1));
        m = P_GAME.matcher(r.json);
        if (m.find()) st.game = unescape(m.group(1));
        m = P_LASTOK.matcher(r.json);
        st.lastOk = m.find() && m.group(1).equals("true");
        m = P_PLAN.matcher(r.json);
        if (m.find()) {
            Matcher s = P_STEP.matcher(m.group(1));
            while (s.find()) st.plan.add(new String[] { s.group(1), unescape(s.group(2)) });
        }
        m = P_STAGE.matcher(r.json);
        if (m.find()) st.stage = m.group(1);
        m = P_STAGETEXT.matcher(r.json);
        if (m.find()) st.stageText = unescape(m.group(1));
        m = P_STEPNO.matcher(r.json);
        if (m.find()) st.step = Integer.parseInt(m.group(1));
        m = P_STEPS.matcher(r.json);
        if (m.find()) st.steps = Integer.parseInt(m.group(1));
        st.clockRunning = r.json.contains("\"clockRunning\":true");
        m = P_GAMEHALF.matcher(r.json);
        if (m.find()) st.gameHalf = Integer.parseInt(m.group(1));
        m = P_RESULTS.matcher(r.json);
        if (m.find()) {
            Matcher e = P_RES.matcher(m.group(1));
            while (e.find()) st.results.put(e.group(1), e.group(2));
        }
        return st;
    }

    /** JSON-String-Escapes auflösen (\" \\ \n \\uXXXX). */
    static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) { b.append(c); continue; }
            char n = s.charAt(++i);
            switch (n) {
                case 'n': b.append('\n'); break;
                case 't': b.append('\t'); break;
                case 'u':
                    if (i + 4 < s.length()) {
                        try { b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; break; }
                        catch (NumberFormatException e) { /* weiter */ }
                    }
                    b.append(n); break;
                default: b.append(n);
            }
        }
        return b.toString();
    }

    /** Hallen-TV (über den Helper ab 2.4): Zustand des Sprechers. */
    public static final class HallStatus {
        public boolean ok;            // Abfrage erfolgreich
        public int speaker = -1;      // 1 = Sprecher an, 0 = aus, -1 = unbekannt
        public boolean notSetUp;      // im Helper keine Adresse/kein Token
        public String error = "";
        /** Umschalter (ab Helper 2.5): id -> 1 grün (an), 0 rot (aus), -1 unbekannt */
        public final java.util.Map<String, Integer> toggles = new java.util.HashMap<>();
        public int toggle(String id) { Integer v = toggles.get(id); return v == null ? -1 : v; }
    }

    private static final Pattern P_TOGGLES = Pattern.compile("\"toggles\"\\s*:\\s*\\{([^}]*)\\}");
    private static final Pattern P_PAIR = Pattern.compile("\"([a-z0-9-]+)\"\\s*:\\s*\"(on|off|unknown)\"");

    /** GET /halltv/sprecher-on */
    public static HallStatus speakerOn(String host, int port, String key) {
        return hall(send(host, port, key, "halltv/sprecher-on", 1500, 14000));
    }

    /** GET /halltv/press?id=… (ab Helper 2.5); confirm für Reboot, Restart, Caches löschen. */
    public static HallStatus hallPress(String host, int port, String key, String id, boolean confirm) {
        return hall(send(host, port, key, "halltv/press?id=" + enc(id) + (confirm ? "&confirm=1" : ""), 1500, 14000));
    }

    /** GET /scorein/focus (ab Helper 2.5): ScoreIn nach vorne holen, Spielsteuerung öffnen. */
    public static Result focusScoreIn(String host, int port, String key) {
        return send(host, port, key, "scorein/focus", 1500, 10000);
    }

    private static final Pattern P_MESSAGE = Pattern.compile("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** Meldung „message“ aus einer Antwort des Helpers. */
    public static String message(Result r) {
        Matcher m = P_MESSAGE.matcher(r.json);
        return m.find() ? unescape(m.group(1)) : "";
    }

    private static final Pattern P_SPEAKER = Pattern.compile("\"speaker\"\\s*:\\s*\"(on|off|unknown)\"");

    /** GET /halltv/status */
    public static HallStatus hallStatus(String host, int port, String key) {
        return hall(send(host, port, key, "halltv/status", 1500, 9000));
    }

    /** GET /halltv/sprecher-off: sendet „Sprecher Off“ und liefert den neuen Zustand. */
    public static HallStatus speakerOff(String host, int port, String key) {
        return hall(send(host, port, key, "halltv/sprecher-off", 1500, 14000));
    }

    static HallStatus hall(Result r) {
        HallStatus h = new HallStatus();
        if (!r.ok) {
            h.notSetUp = r.error.contains("nicht eingerichtet");
            h.error = r.error.contains("unbekannter Befehl") ? "Hallen-TV braucht streamdeck-helper.exe ab Version 2.5"
                    : h.notSetUp ? "im Helper nicht eingerichtet (Adresse und Token am PC eintragen)" : explain(r);
            return h;
        }
        h.ok = true;
        Matcher m = P_SPEAKER.matcher(r.json);
        if (m.find()) h.speaker = m.group(1).equals("on") ? 1 : m.group(1).equals("off") ? 0 : -1;
        Matcher t = P_TOGGLES.matcher(r.json);
        if (t.find()) {
            Matcher p = P_PAIR.matcher(t.group(1));
            while (p.find()) h.toggles.put(p.group(1), p.group(2).equals("on") ? 1 : p.group(2).equals("off") ? 0 : -1);
        } else {
            h.toggles.put("sprecher", h.speaker);
        }
        return h;
    }

    /** Fehlermeldung des Helpers in verständlichen Text übersetzen. */
    public static String explain(Result r) {
        if (r.ok) return "";
        if (r.error.contains("unbekannter Befehl")) return "Spielstart braucht streamdeck-helper.exe ab Version 2.0 am PC";
        if (r.error.contains("Schluessel")) return "Schlüssel passt nicht zum Helper-Skript";
        if (r.error.contains("nicht erlaubt")) return "Helper erlaubt dieses Tablet nicht – Skript neu erzeugen";
        return r.error;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
