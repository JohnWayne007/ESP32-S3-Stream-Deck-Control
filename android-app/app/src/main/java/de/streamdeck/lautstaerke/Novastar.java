package de.streamdeck.lautstaerke;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Novastar VX400 (LED-Wand): Presets über die Schnittstelle der Weboberfläche (Port 19999) lesen und laden.
 *
 * Am Gerät geprüft (13.12.2026):
 *  - Jede Anfrage trägt die Kopfzeilen ip (= IP des Geräts), port 8088 und protocol http.
 *  - GET /unico/v1/node/open-detail liefert Seriennummer (sn) und Startzeit (startTime).
 *  - Schlüssel (Kopfzeile Authorization) = JWT (HS256) mit {"SN": sn}, signiert mit der Startzeit.
 *    Er ändert sich, wenn der VX400 neu startet; dann holt die App ihn neu.
 *  - GET /unico/v1/preset liefert die Presets: guid, serial, name, currentRegion (Bit 2 = läuft).
 *  - POST /unico/v1/preset/apply lädt ein Preset (wie es auch die Weboberfläche tut).
 *  - Schwarz (FTB, Fade to Black): Zustand je Bildschirm in GET /unico/v1/screen/list-detail ("ftb":{"enable":0|1});
 *    schalten wie die Weboberfläche mit {"screenGuidList":[…],"ftb":{"enable":0|1,"time":…}} an ucenter/screen/ftb.
 *    Geschaltet werden die Bildschirme, die in den Presets vorkommen (die LED-Wand, nicht der Monitorausgang).
 */
final class Novastar {
    static final String DEFAULT_URL = "http://10.20.10.76:19999/web/unico/unicos/index.html";
    static final int DEFAULT_WEB_PORT = 19999;
    private static final String NODE_PORT = "8088";
    private static final int CODE_BAD_TOKEN = 8273;

    private Novastar() { }

    static final class Preset {
        String guid = "";
        int serial;
        String name = "";
        boolean active;
        int effectType, effectTime;
        List<String> screens = new ArrayList<>();
    }

    static final class Result {
        boolean ok;
        String error = "";
        List<Preset> presets = new ArrayList<>();
        /** LED-Wand schwarz (FTB): 1 ja, 0 nein, -1 unbekannt */
        int black = -1;
        List<String> wall = new ArrayList<>();
        int ftbTime;
        boolean configured;       // über den Helper: Adresse im Helper eingetragen
        String host = "";         // über den Helper: IP des VX400
        boolean listValid;        // Preset-Liste gültig (auch wenn gerade nicht erreichbar)
        /** Helper ab 3.1: Modus der Taste „Schwarz“ – "on", "off", "auto" ("" = älterer Helper) */
        String mode = "";
        boolean autoAvail;        // „automatisch schwarz“ im Helper aktiviert
        int autoMin;              // eingestellte Minuten (für „Auto (15 Min.)“)
        int autoLeft = -1;        // Sekunden bis schwarz (nur bei auto), 0 = geschaltet

        Preset active() {
            for (Preset p : presets) if (p.active) return p;
            return null;
        }
    }

    /** IP bzw. Hostname aus der Adresse der Weboberfläche oder einer reinen IP. */
    static String host(String url) {
        if (url == null) return "";
        Matcher m = Pattern.compile("^(?:[a-zA-Z][a-zA-Z0-9+.-]*://)?([A-Za-z0-9.-]+)").matcher(url.trim());
        return m.find() ? m.group(1) : "";
    }

    /** Port der Weboberfläche aus der Adresse, sonst 19999. */
    static int webPort(String url) {
        if (url == null) return DEFAULT_WEB_PORT;
        Matcher m = Pattern.compile("^(?:[a-zA-Z][a-zA-Z0-9+.-]*://)?[A-Za-z0-9.-]+:(\\d{1,5})").matcher(url.trim());
        if (m.find()) {
            int p = Integer.parseInt(m.group(1));
            if (p > 0 && p < 65536) return p;
        }
        return DEFAULT_WEB_PORT;
    }

    // ------------------------------------------------------------------ öffentliche Aufrufe

    private static String token, tokenHost;

    /** Alle Presets mit Namen und dem gerade laufenden. */
    static synchronized Result presets(String url) {
        Result r = new Result();
        try {
            Map<?, ?> resp = authed(url, "GET", "/unico/v1/preset", null);
            Object list = path(resp, "data", "list");
            if (list instanceof List) {
                for (Object o : (List<?>) list) {
                    if (!(o instanceof Map)) continue;
                    Map<?, ?> m = (Map<?, ?>) o;
                    Preset p = new Preset();
                    p.guid = str(m.get("guid"));
                    p.serial = num(m.get("serial"));
                    p.name = str(m.get("name")).trim();
                    if (p.name.isEmpty()) p.name = "Preset " + p.serial;
                    p.active = (num(m.get("currentRegion")) & 2) != 0;
                    p.effectType = num(path(m, "switchEffect", "type"));
                    p.effectTime = num(path(m, "switchEffect", "time"));
                    Object scr = m.get("screens");
                    if (scr instanceof List) for (Object so : (List<?>) scr) {
                        String g = str(path(so, "guid"));
                        if (!g.isEmpty()) p.screens.add(g);
                    }
                    if (!p.guid.isEmpty()) r.presets.add(p);
                }
            }
            Collections.sort(r.presets, (a, b) -> Integer.compare(a.serial, b.serial));
            r.ok = true;
            readBlack(url, r);
        } catch (Exception e) {
            r.error = message(e);
        }
        return r;
    }

    /** Preset auf die LED-Wand laden. */
    static synchronized Result apply(String url, Preset p) {
        Result r = new Result();
        String body = "{\"auxiliary\":{\"keyFrame\":{\"enable\":1},\"switchEffect\":{\"type\":" + p.effectType
                + ",\"time\":" + p.effectTime + "},\"swapEnable\":1,\"effect\":{\"enable\":1}},\"serial\":" + p.serial
                + ",\"targetRegion\":2,\"presetId\":\"" + p.guid.replace("\"", "") + "\"}";
        try {
            authed(url, "POST", "/unico/v1/preset/apply", body);
            r.ok = true;
        } catch (Exception e) {
            r.error = message(e);
        }
        return r;
    }

    /** Bildschirme der LED-Wand und ob sie schwarz sind (Fehler hier lassen die Preset-Liste gelten). */
    private static void readBlack(String url, Result r) {
        try {
            List<String> wall = new ArrayList<>();
            for (Preset p : r.presets) for (String g : p.screens) if (!wall.contains(g)) wall.add(g);
            Map<?, ?> resp = authed(url, "GET", "/unico/v1/screen/list-detail", null);
            Object list = path(resp, "data", "list");
            if (!(list instanceof List)) return;
            int on = 0, seen = 0;
            for (Object o : (List<?>) list) {
                String g = str(path(o, "guid"));
                int type = num(path(o, "screenIdObj", "type"));
                // ohne Presets: alle Bildschirme außer dem Monitorausgang (MVR, Typ 8)
                boolean isWall = wall.isEmpty() ? type != 8 && type != 0 : wall.contains(g);
                if (!isWall) continue;
                if (wall.isEmpty() || !r.wall.contains(g)) r.wall.add(g);
                seen++;
                if (num(path(o, "ftb", "enable")) == 1) on++;
                r.ftbTime = Math.max(r.ftbTime, num(path(o, "ftb", "time")));
            }
            if (seen > 0) r.black = on > 0 ? 1 : 0;
        } catch (Exception ignored) {
            r.black = -1;
        }
    }

    /** LED-Wand schwarz schalten (on = true) oder wieder hell; prüft danach, ob es gewirkt hat. */
    static synchronized Result setBlack(String url, boolean on) {
        Result r = presets(url);
        if (!r.ok) return r;
        if (r.wall.isEmpty()) { r.ok = false; r.error = "kein Bildschirm der LED-Wand gefunden"; return r; }
        StringBuilder g = new StringBuilder();
        for (String s : r.wall) g.append(g.length() > 0 ? "," : "").append('"').append(s.replace("\"", "")).append('"');
        String ftb = "{\"enable\":" + (on ? 1 : 0) + ",\"time\":" + r.ftbTime + "}";
        String err = "";
        // 1) wie die Weboberfläche (ucenter), 2) direkt am Bildschirm
        String[][] tries = {
                { "POST", "/unico/v1/ucenter/screen/ftb", "{\"screenGuidList\":[" + g + "],\"ftb\":" + ftb + "}" },
                { "PUT", "/unico/v1/screen/ftb", "{\"screenGuidList\":[" + g + "],\"ftb\":" + ftb + "}" },
        };
        for (String[] t : tries) {
            try {
                authed(url, t[0], t[1], t[2]);
                try { Thread.sleep(400); } catch (InterruptedException ignored) { }
                Result after = presets(url);
                if (after.ok && after.black == (on ? 1 : 0)) return after;
                err = "VX400 hat nicht umgeschaltet";
            } catch (java.io.FileNotFoundException e) {
                if (err.isEmpty()) err = "VX400 nimmt den Befehl „Schwarz“ nicht an";
            } catch (Exception e) {
                err = message(e);
            }
        }
        r.ok = false;
        r.error = err;
        return r;
    }

    // ------------------------------------------------------------------ Schlüssel und HTTP

    private static final class ApiError extends Exception {
        final int code;
        ApiError(int code, String msg) { super(msg); this.code = code; }
    }

    private static String message(Exception e) {
        if (e instanceof ApiError) return "Gerät meldet: " + e.getMessage();
        if (e instanceof java.net.SocketTimeoutException) return "keine Antwort (Zeitüberschreitung)";
        if (e instanceof java.io.FileNotFoundException) return "Schnittstelle nicht gefunden (falsche Adresse?)";
        String m = e.getMessage();
        return e instanceof java.io.IOException ? "nicht erreichbar" : (m == null ? e.toString() : m);
    }

    /** Aufruf mit Schlüssel; ist er ungültig (z. B. nach Neustart des VX400), einmal neu holen. */
    private static Map<?, ?> authed(String url, String method, String path, String body) throws Exception {
        String h = host(url);
        if (h.isEmpty()) throw new Exception("keine Adresse eingetragen");
        int port = webPort(url);
        for (int attempt = 0; ; attempt++) {
            if (token == null || !h.equals(tokenHost)) {
                Map<?, ?> open = call(h, port, "GET", "/unico/v1/node/open-detail", null, null);
                String sn = str(path(open, "data", "sn"));
                String start = str(path(open, "data", "startTime"));
                if (sn.isEmpty() || start.isEmpty()) throw new Exception("Gerät nennt keine Seriennummer");
                token = jwt(sn, start);
                tokenHost = h;
            }
            try {
                return call(h, port, method, path, body, token);
            } catch (ApiError e) {
                if (attempt > 0) throw e;
                token = null;          // Schlüssel neu holen und noch einmal versuchen
            }
        }
    }

    static String jwt(String sn, String secret) throws Exception {
        Base64.Encoder b = Base64.getUrlEncoder().withoutPadding();
        String head = b.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String body = b.encodeToString(("{\"SN\":\"" + sn + "\"}").getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = b.encodeToString(mac.doFinal((head + "." + body).getBytes(StandardCharsets.UTF_8)));
        return head + "." + body + "." + sig;
    }

    private static Map<?, ?> call(String host, int port, String method, String path, String body, String auth) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + ":" + port + path).openConnection();
        try {
            c.setConnectTimeout(2500);
            c.setReadTimeout(method.equals("POST") ? 15000 : 4000);
            c.setRequestMethod(method);
            c.setRequestProperty("ip", host);
            c.setRequestProperty("port", NODE_PORT);
            c.setRequestProperty("protocol", "http");
            c.setRequestProperty("Accept", "application/json");
            if (auth != null) c.setRequestProperty("Authorization", auth);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
            }
            int status = c.getResponseCode();
            if (status == 404) throw new java.io.FileNotFoundException(path);
            InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            if (in != null) {
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) buf.write(b, 0, n);
                in.close();
            }
            Object json = Json.parse(new String(buf.toByteArray(), StandardCharsets.UTF_8));
            if (!(json instanceof Map)) throw new Exception("unerwartete Antwort (HTTP " + status + ")");
            Map<?, ?> m = (Map<?, ?>) json;
            int code = num(m.get("code"));
            if (code != 0 && code != 200) {
                String msg = str(m.get("message")).replaceFirst("^:\\s*", "");
                throw new ApiError(code, (msg.isEmpty() ? "Fehler" : msg) + " (" + code + ")");
            }
            return m;
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ kleine Helfer

    static Object path(Object o, String... keys) {
        for (String k : keys) {
            if (!(o instanceof Map)) return null;
            o = ((Map<?, ?>) o).get(k);
        }
        return o;
    }

    static String str(Object o) { return o == null ? "" : String.valueOf(o instanceof Double && (Double) o == Math.rint((Double) o) ? String.valueOf(((Double) o).longValue()) : o); }

    static int num(Object o) {
        if (o instanceof Number) return ((Number) o).intValue();
        try { return Integer.parseInt(String.valueOf(o).trim()); } catch (Exception e) { return 0; }
    }

    /** Minimaler JSON-Leser (Objekte → Map, Listen → List, Zahlen → Double). */
    static final class Json {
        private final String s;
        private int i;

        private Json(String s) { this.s = s; }

        static Object parse(String s) throws Exception {
            Json j = new Json(s);
            j.ws();
            Object v = j.value();
            return v;
        }

        private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        private Object value() throws Exception {
            ws();
            if (i >= s.length()) throw new Exception("JSON zu kurz");
            char ch = s.charAt(i);
            if (ch == '{') {
                i++;
                Map<String, Object> m = new LinkedHashMap<>();
                ws();
                if (s.charAt(i) == '}') { i++; return m; }
                while (true) {
                    ws();
                    String k = string();
                    ws();
                    expect(':');
                    m.put(k, value());
                    ws();
                    if (s.charAt(i) == ',') { i++; continue; }
                    expect('}');
                    return m;
                }
            }
            if (ch == '[') {
                i++;
                List<Object> l = new ArrayList<>();
                ws();
                if (s.charAt(i) == ']') { i++; return l; }
                while (true) {
                    l.add(value());
                    ws();
                    if (s.charAt(i) == ',') { i++; continue; }
                    expect(']');
                    return l;
                }
            }
            if (ch == '"') return string();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            int st = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (st == i) throw new Exception("JSON: unerwartetes Zeichen bei " + i);
            return Double.parseDouble(s.substring(st, i));
        }

        private void expect(char c) throws Exception {
            if (i >= s.length() || s.charAt(i) != c) throw new Exception("JSON: '" + c + "' erwartet bei " + i);
            i++;
        }

        private String string() throws Exception {
            expect('"');
            StringBuilder b = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c != '\\') { b.append(c); continue; }
                char e = s.charAt(i++);
                switch (e) {
                    case 'n': b.append('\n'); break;
                    case 't': b.append('\t'); break;
                    case 'r': b.append('\r'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break;
                    default: b.append(e);
                }
            }
            throw new Exception("JSON: Text nicht beendet");
        }
    }
}
