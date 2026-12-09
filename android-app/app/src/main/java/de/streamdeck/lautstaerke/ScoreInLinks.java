package de.streamdeck.lautstaerke;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adressen der ScoreIn-Webseiten (Port 5174 am ScoreIn-PC):
 *   Fernsteuerung: http://PC:5174/?studioToken=…#/
 *   Deck (Tasten):  http://PC:5174/#/deck?token=…
 * Reines Java, damit es am PC getestet werden kann.
 */
final class ScoreInLinks {
    static final int DEFAULT_PORT = 5174;

    /** Aus einem geteilten oder eingefügten Text gelesene Werte (leer/0 = nicht enthalten). */
    static final class Parsed {
        String host = "";
        int port;
        String studioToken = "";
        String deckToken = "";
        boolean any() { return !studioToken.isEmpty() || !deckToken.isEmpty(); }
    }

    private static final Pattern URL = Pattern.compile("https?://([A-Za-z0-9.-]+)(?::(\\d{1,5}))?(/[^\\s\"'<>]*)?");
    private static final Pattern STUDIO = Pattern.compile("[?&]studioToken=([A-Za-z0-9_-]{8,128})");
    private static final Pattern DECK = Pattern.compile("deck[^\\s]*?[?&]token=([A-Za-z0-9_-]{8,128})");

    private ScoreInLinks() { }

    /** Sucht im Text nach ScoreIn-Links (auch mehrere, z.B. beide auf einmal). */
    static Parsed parse(String text) {
        Parsed p = new Parsed();
        if (text == null) return p;
        Matcher u = URL.matcher(text);
        while (u.find()) {
            String rest = u.group(3) == null ? "" : u.group(3);
            Matcher s = STUDIO.matcher(rest);
            Matcher d = DECK.matcher(rest);
            boolean hit = false;
            if (d.find()) { p.deckToken = d.group(1); hit = true; }
            else if (s.find()) { p.studioToken = s.group(1); hit = true; }
            if (hit) {
                p.host = u.group(1);
                if (u.group(2) != null) {
                    int port = Integer.parseInt(u.group(2));
                    if (port > 0 && port < 65536) p.port = port;
                }
            }
        }
        return p;
    }

    static boolean validHost(String h) {
        return h != null && h.matches("[A-Za-z0-9.-]{1,253}");
    }

    static boolean validToken(String t) {
        return t != null && t.matches("[A-Za-z0-9_-]{8,128}");
    }

    static String studioUrl(String host, int port, String token) {
        if (!validHost(host) || !validToken(token)) return null;
        return "http://" + host + ":" + port + "/?studioToken=" + token + "#/";
    }

    static String deckUrl(String host, int port, String token) {
        if (!validHost(host) || !validToken(token)) return null;
        return "http://" + host + ":" + port + "/#/deck?token=" + token;
    }

    static String base(String host, int port) {
        return "http://" + host + ":" + port + "/";
    }
}
