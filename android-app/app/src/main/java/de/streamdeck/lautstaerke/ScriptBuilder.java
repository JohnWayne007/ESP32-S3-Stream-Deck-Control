package de.streamdeck.lautstaerke;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Füllt die Vorlage des Helper-Skripts mit den Einstellungen der App. */
public final class ScriptBuilder {

    private ScriptBuilder() { }

    /**
     * @param allowAll true = alle Geräte im Netz (nur Schlüssel)
     * @param extra    weitere erlaubte IPs (z.B. der ESP)
     */
    public static String build(String template, String key, int port, int step,
                               String tabletIp, boolean allowAll, List<String> extra) {
        List<String> allowed = new ArrayList<>();
        if (!allowAll) {
            if (tabletIp != null && !tabletIp.isEmpty()) allowed.add(tabletIp);
            for (String e : extra) if (!allowed.contains(e)) allowed.add(e);
            if (!allowed.contains("127.0.0.1")) allowed.add("127.0.0.1");
        }
        StringBuilder list = new StringBuilder();
        for (String a : allowed) {
            if (list.length() > 0) list.append(", ");
            list.append('"').append(a.replace("\"", "")).append('"');
        }
        String text = allowAll ? "alle Geraete im Netz (nur mit Schluessel)" : String.join(", ", allowed);
        String s = template
                .replace("@@KEY@@", key)
                .replace("@@PORT@@", Integer.toString(port))
                .replace("@@STEP@@", Integer.toString(step))
                .replace("@@TABLET_IP@@", tabletIp == null || tabletIp.isEmpty() ? "?" : tabletIp)
                .replace("@@ALLOWED_TEXT@@", text)
                .replace("@@ALLOWED@@", list.toString());
        return s.replace("\r\n", "\n").replace("\n", "\r\n");
    }

    /** UTF-8 mit BOM und CRLF – so liest Windows PowerShell 5.1 die Umlaute richtig. */
    public static byte[] toFileBytes(String script) {
        byte[] body = script.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[body.length + 3];
        out[0] = (byte) 0xEF;
        out[1] = (byte) 0xBB;
        out[2] = (byte) 0xBF;
        System.arraycopy(body, 0, out, 3, body.length);
        return out;
    }

    /** Zufälliger, gut abtippbarer Schlüssel. */
    public static String randomKey() {
        String chars = "abcdefghjkmnpqrstuvwxyz23456789";
        java.security.SecureRandom r = new java.security.SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 16; i++) b.append(chars.charAt(r.nextInt(chars.length())));
        return b.toString();
    }

    /** Schlüssel wie im ESP erlaubt: Buchstaben, Ziffern, - _ . */
    public static boolean validKey(String k) {
        return k != null && k.matches("[A-Za-z0-9._-]{1,63}");
    }
}
