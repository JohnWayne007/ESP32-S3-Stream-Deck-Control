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
            if (apk.contains("/") || apk.contains("..")) return null;
            apk = baseUrl.substring(0, baseUrl.lastIndexOf('/') + 1) + apk;
        }
        if (!trusted(apk) || !i.sha256.matches("[0-9a-f]{64}")) return null;
        i.apkUrl = apk;
        return i;
    }

    /** Nur Downloads aus dem eigenen GitHub-Repository. */
    static boolean trusted(String url) {
        return url.startsWith("https://raw.githubusercontent.com/" + REPO + "/")
                || url.startsWith("https://github.com/" + REPO + "/");
    }

    /** android-app.json von GitHub holen. */
    public static Info fetch() throws IOException {
        String json = new String(get(MANIFEST_URL, 64 * 1024, null, null), StandardCharsets.UTF_8);
        Info i = parse(json, MANIFEST_URL);
        if (i == null) throw new IOException("Versionsdatei auf GitHub ist ungültig");
        return i;
    }

    /** APK nach dest laden und Prüfsumme kontrollieren. */
    public static void download(Info i, File dest, Progress p) throws IOException {
        try (OutputStream out = new FileOutputStream(dest)) {
            byte[] digest = getTo(i.apkUrl, MAX_APK, out, i.size, p);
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

    private static byte[] get(String url, long max, Progress p, Long expected) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        getTo(url + (url.contains("?") ? "&" : "?") + "t=" + System.currentTimeMillis() / 60000, max, buf,
                expected == null ? 0 : expected, p);
        return buf.toByteArray();
    }

    /** Lädt url nach out, gibt SHA-256 zurück. */
    private static byte[] getTo(String url, long max, OutputStream out, long expected, Progress p) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "StreamDeck-Lautstaerke-App");
        c.setRequestProperty("Cache-Control", "no-cache");
        try {
            int code = c.getResponseCode();
            if (code == 404) throw new IOException("auf GitHub nicht gefunden");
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
