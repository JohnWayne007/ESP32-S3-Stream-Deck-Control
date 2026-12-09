package de.streamdeck.lautstaerke;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sucht auf GitHub nach einer neueren App-Version und lädt sie herunter.
 *
 * Im Repository liegt downloads/android-app.json, z.B.:
 * {"versionCode":3,"versionName":"3.0","apk":"StreamDeck-Lautstaerke-3.0.apk",
 *  "sha256":"…","size":123456,"notes":"…"}
 * "apk" ist ein Dateiname neben der JSON-Datei oder eine volle https-Adresse auf GitHub.
 * Reines Java (ohne Android), damit es auch am PC getestet werden kann.
 */
public final class Updater {

    public static final String REPO = "JohnWayne007/ESP32-S3-Stream-Deck-Control";
    public static final String MANIFEST_URL =
            "https://raw.githubusercontent.com/" + REPO + "/main/downloads/android-app.json";
    /** Für private Repositories: GitHub-REST-API mit Zugriffstoken */
    public static final String API_DOWNLOADS =
            "https://api.github.com/repos/" + REPO + "/contents/downloads/";
    public static final String API_MANIFEST = API_DOWNLOADS + "android-app.json";
    static final long MAX_APK = 60L * 1024 * 1024;

    /** Inhalt von android-app.json */
    public static final class Info {
        public int versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String sha256 = "";
        public long size;
        public String notes = "";
        public String json = "";
        /** Zugriffstoken für ein privates Repository – nur im Arbeitsspeicher, wird nie gespeichert. */
        public transient String token = "";
    }

    public interface Progress { void percent(int p); }

    private Updater() { }

    private static final Pattern P_CODE = Pattern.compile("\"versionCode\"\\s*:\\s*(\\d+)");
    private static final Pattern P_SIZE = Pattern.compile("\"size\"\\s*:\\s*(\\d+)");

    private static String str(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? HelperClient.unescape(m.group(1)) : "";
    }

    /** JSON auswerten; baseUrl = Adresse der JSON-Datei (für relative APK-Namen). null bei Fehler. */
    public static Info parse(String json, String baseUrl) {
        Matcher m = P_CODE.matcher(json);
        if (!m.find()) return null;
        Info i = new Info();
        i.json = json;
        i.versionCode = Integer.parseInt(m.group(1));
        i.versionName = str(json, "versionName");
        i.sha256 = str(json, "sha256").toLowerCase();
        i.notes = str(json, "notes");
        Matcher s = P_SIZE.matcher(json);
        if (s.find()) i.size = Long.parseLong(s.group(1));
        String apk = str(json, "apk");
        if (apk.isEmpty()) return null;
        if (!apk.startsWith("https://")) {
            if (apk.contains("/") || apk.contains("..") || apk.contains("?")) return null;
            apk = baseUrl.substring(0, baseUrl.lastIndexOf('/') + 1) + apk;
        } else if (baseUrl.startsWith(API_DOWNLOADS)) {
            return null;                                   // mit Token nur Dateien aus downloads/
        }
        if (!trusted(apk) || !i.sha256.matches("[0-9a-f]{64}")) return null;
        i.apkUrl = apk;
        return i;
    }

    /** Nur Downloads aus dem eigenen GitHub-Repository. */
    static boolean trusted(String url) {
        return url.startsWith("https://raw.githubusercontent.com/" + REPO + "/")
                || url.startsWith("https://github.com/" + REPO + "/")
                || url.startsWith(API_DOWNLOADS);
    }

    /** android-app.json von GitHub holen (öffentliches Repository). */
    public static Info fetch() throws IOException {
        return fetch(null);
    }

    /**
     * android-app.json holen. token = GitHub-Zugriffstoken für ein privates Repository
     * (null/leer = öffentlich). Das Token wird nur für diese Abfrage und den Download benutzt.
     */
    public static Info fetch(String token) throws IOException {
        boolean priv = token != null && !token.isEmpty();
        String url = priv ? API_MANIFEST : MANIFEST_URL;
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        getTo(priv ? url + "?ref=main" : url + "?t=" + System.currentTimeMillis() / 60000,
                64 * 1024, buf, 0, null, priv ? token : null);
        String json = new String(buf.toByteArray(), StandardCharsets.UTF_8);
        Info i = parse(json, url);
        if (i == null) throw new IOException("Versionsdatei auf GitHub ist ungültig");
        if (priv) i.token = token;
        return i;
    }

    /** APK nach dest laden und Prüfsumme kontrollieren. */
    public static void download(Info i, File dest, Progress p) throws IOException {
        try (OutputStream out = new FileOutputStream(dest)) {
            boolean priv = i.token != null && !i.token.isEmpty();
            if (priv && !i.apkUrl.startsWith(API_DOWNLOADS)) throw new IOException("ungültige Download-Adresse");
            byte[] digest = getTo(priv ? i.apkUrl + "?ref=main" : i.apkUrl, MAX_APK, out, i.size, p, priv ? i.token : null);
            String hex = hex(digest);
            if (!hex.equals(i.sha256)) {
                throw new IOException("Prüfsumme stimmt nicht – Download beschädigt");
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
            throw e;
        }
    }

    static String hex(byte[] d) {
        StringBuilder b = new StringBuilder();
        for (byte x : d) b.append(String.format("%02x", x & 0xff));
        return b.toString();
    }

    /** Lädt url nach out, gibt SHA-256 zurück. */
    private static byte[] getTo(String url, long max, OutputStream out, long expected, Progress p, String token)
            throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "StreamDeck-Lautstaerke-App");
        c.setRequestProperty("Cache-Control", "no-cache");
        if (token != null) {
            // Token nur an api.github.com, nie an eine Umleitung weitergeben
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", "application/vnd.github.raw+json");
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        } else {
            c.setInstanceFollowRedirects(true);
        }
        try {
            int code = c.getResponseCode();
            if (token != null && (code == 401)) throw new IOException("GitHub-Token ungültig oder abgelaufen");
            if (token != null && (code == 403)) throw new IOException("GitHub verweigert den Zugriff (Token ohne Leserecht für das Repository?)");
            if (code == 404) throw new IOException(token != null
                    ? "auf GitHub nicht gefunden (hat das Token Zugriff auf " + REPO + "?)"
                    : "auf GitHub nicht gefunden – ist das Repository privat? Dann in den Einstellungen mit Token suchen");
            if (code != 200) throw new IOException("GitHub antwortet mit HTTP " + code);
            long total = expected > 0 ? expected : c.getContentLengthLong();
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = c.getInputStream()) {
                byte[] b = new byte[16384];
                long done = 0;
                int n, last = -1;
                while ((n = in.read(b)) > 0) {
                    done += n;
                    if (done > max) throw new IOException("Datei zu groß");
                    md.update(b, 0, n);
                    out.write(b, 0, n);
                    if (p != null && total > 0) {
                        int pc = (int) Math.min(100, done * 100 / total);
                        if (pc != last) { p.percent(pc); last = pc; }
                    }
                }
            }
            return md.digest();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        } catch (java.net.UnknownHostException e) {
            throw new IOException("keine Internetverbindung");
        } catch (java.net.SocketTimeoutException e) {
            throw new IOException("GitHub antwortet nicht");
        } finally {
            c.disconnect();
        }
    }
}
