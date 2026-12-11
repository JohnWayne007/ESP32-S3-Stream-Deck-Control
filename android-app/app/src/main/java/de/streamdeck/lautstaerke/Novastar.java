package de.streamdeck.lautstaerke;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Novastar VX400 (LED-Wand-Controller): Presets laden und das aktive Preset lesen.
 *
 * Steuerprotokoll von Novastar über TCP-Port 5200. Jede Anfrage bekommt genau eine Antwort.
 * Anfrage:  55 aa | ack 00 00 | src fe | dst 00 | devtype 00 | port 00 | board 00 00 | rw (0 lesen, 1 schreiben)
 *           | 00 | Adresse (4 Byte, little endian) | Länge (2 Byte) | Daten | Prüfsumme (2 Byte)
 * Antwort:  aa 55 | ack (00 00 = OK) | src 00 | dst fe | … wie oben … | Daten (beim Lesen) | Prüfsumme
 * Prüfsumme = Summe aller Bytes ab dem dritten + 0x5555, unteres Byte zuerst.
 * Preset laden: Register 0x13510100, 1 Byte = Preset-Nummer 0–9 (Preset 1–10).
 */
final class Novastar {
    static final String DEFAULT_URL = "http://10.20.10.76:19999/web/unico/unicos/index.html";
    static final int DEFAULT_PORT = 5200;
    static final int MAX_PRESETS = 10;

    private static final long REG_MODEL = 0x00000002L;
    private static final long REG_PRESET = 0x13510100L;
    private static final int HEAD = 18;            // Bytes bis vor die Daten

    private Novastar() { }

    /** IP bzw. Hostname aus der Adresse der Weboberfläche oder einer reinen IP. */
    static String host(String url) {
        if (url == null) return "";
        String u = url.trim();
        Matcher m = Pattern.compile("^(?:[a-zA-Z][a-zA-Z0-9+.-]*://)?([A-Za-z0-9.-]+)").matcher(u);
        return m.find() ? m.group(1) : "";
    }

    static final class Result {
        boolean ok;
        String error = "";
        byte[] data = new byte[0];
    }

    static byte[] frame(boolean write, long addr, int len, byte[] data) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int[] head = { 0x55, 0xaa, 0x00, 0x00, 0xfe, 0x00, 0x00, 0x00, 0x00, 0x00, write ? 1 : 0, 0x00,
                (int) (addr & 0xff), (int) ((addr >> 8) & 0xff), (int) ((addr >> 16) & 0xff), (int) ((addr >> 24) & 0xff),
                len & 0xff, (len >> 8) & 0xff };
        for (int v : head) b.write(v);
        if (data != null) b.write(data, 0, data.length);
        byte[] f = b.toByteArray();
        int sum = 0x5555;
        for (int i = 2; i < f.length; i++) sum += f[i] & 0xff;
        b.write(sum & 0xff);
        b.write((sum >> 8) & 0xff);
        return b.toByteArray();
    }

    /** Eine Anfrage senden und die Antwort prüfen. expectLen = erwartete Datenlänge der Antwort. */
    static Result exchange(String host, int port, byte[] req, int expectLen) {
        Result r = new Result();
        if (host == null || host.isEmpty()) { r.error = "keine Adresse eingetragen"; return r; }
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), 1500);
            s.setSoTimeout(2000);
            OutputStream out = s.getOutputStream();
            out.write(req);
            out.flush();
            InputStream in = s.getInputStream();
            byte[] buf = new byte[HEAD + expectLen + 2];
            int got = 0;
            while (got < buf.length) {
                int n = in.read(buf, got, buf.length - got);
                if (n < 0) break;
                got += n;
            }
            if (got < HEAD + 2) { r.error = "keine vollständige Antwort"; return r; }
            if ((buf[0] & 0xff) != 0xaa || (buf[1] & 0xff) != 0x55) { r.error = "unbekannte Antwort"; return r; }
            int ack = (buf[2] & 0xff) | ((buf[3] & 0xff) << 8);
            if (ack != 0) { r.error = "Gerät meldet Fehler " + ack; return r; }
            int len = (buf[16] & 0xff) | ((buf[17] & 0xff) << 8);
            int n = Math.min(len, Math.max(0, got - HEAD - 2));
            r.data = new byte[n];
            System.arraycopy(buf, HEAD, r.data, 0, n);
            r.ok = true;
        } catch (java.net.SocketTimeoutException e) {
            r.error = "keine Antwort (Zeitüberschreitung)";
        } catch (Exception e) {
            r.error = "nicht erreichbar";
        }
        return r;
    }

    /** Preset laden; nr = 1–10. */
    static Result loadPreset(String host, int port, int nr) {
        return exchange(host, port, frame(true, REG_PRESET, 1, new byte[] { (byte) (nr - 1) }), 0);
    }

    /**
     * Aktives Preset lesen (1–10), 0 = unbekannt. Das Lesen dieses Registers ist von Novastar nicht
     * beschrieben; die App prüft deshalb nach jedem Umschalten, ob der gelesene Wert stimmt.
     */
    static int readPreset(String host, int port) {
        Result r = exchange(host, port, frame(false, REG_PRESET, 1, null), 1);
        if (!r.ok || r.data.length < 1) return 0;
        int v = r.data[0] & 0xff;
        return v < MAX_PRESETS ? v + 1 : 0;
    }

    /** Verbindungstest (Gerätekennung lesen). */
    static Result ping(String host, int port) {
        return exchange(host, port, frame(false, REG_MODEL, 2, null), 2);
    }
}
