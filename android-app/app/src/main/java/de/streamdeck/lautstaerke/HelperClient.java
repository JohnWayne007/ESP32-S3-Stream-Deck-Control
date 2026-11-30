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
 * Spricht mit dem PowerShell-Helper (streamdeck-helper.ps1) auf dem ScoreIn-PC:
 * GET /status|mute|down|up|max|set?v=..&key=..  ->  {"ok":true,"volume":45,"muted":false}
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
            while ((n = in.read(b)) > 0 && buf.size() < 4096) buf.write(b, 0, n);
            String resp = buf.toString("UTF-8");
            int body = resp.indexOf("\r\n\r\n");
            String json = body >= 0 ? resp.substring(body + 4) : resp;
            Matcher m = P_OK.matcher(json);
            if (!m.find()) {
                r.error = "keine Antwort vom Helper";
                return r;
            }
            r.isHelper = json.contains("\"volume\"") || json.contains("Schluessel") || json.contains("nicht erlaubt");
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

    /** Fehlermeldung des Helpers in verständlichen Text übersetzen. */
    public static String explain(Result r) {
        if (r.ok) return "";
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
