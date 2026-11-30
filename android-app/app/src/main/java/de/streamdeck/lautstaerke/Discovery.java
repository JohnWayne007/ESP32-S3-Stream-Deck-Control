package de.streamdeck.lautstaerke;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Sucht den PC mit dem Helper im eigenen WLAN: alle Adressen des /24-Netzes
 * werden parallel auf dem Helper-Port angefragt.
 */
public final class Discovery {

    public static final class Found {
        public String host;
        public HelperClient.Result result;
    }

    private Discovery() { }

    /** Eigene IPv4-Adresse im WLAN (bevorzugt wlan*), sonst null. */
    public static String localIPv4() {
        try {
            String fallback = null;
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    if (ni.getName().startsWith("wlan")) return ip;
                    if (fallback == null) fallback = ip;
                }
            }
            return fallback;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Durchsucht prefix.1 .. prefix.254 (prefix z.B. "192.168.178").
     * Liefert bevorzugt einen Helper, der den Befehl akzeptiert; sonst einen,
     * der zwar antwortet, aber z.B. den Schlüssel ablehnt; sonst null.
     */
    public static Found scan(String prefix, int port, String key, String skipHost) {
        AtomicReference<Found> good = new AtomicReference<>();
        AtomicReference<Found> other = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(48);
        for (int i = 1; i <= 254; i++) {
            final String host = prefix + "." + i;
            if (host.equals(skipHost)) continue;
            pool.execute(() -> {
                if (good.get() != null) return;
                HelperClient.Result r = HelperClient.send(host, port, key, "status", 400, 1500);
                if (!r.isHelper) return;
                Found f = new Found();
                f.host = host;
                f.result = r;
                if (r.ok) good.compareAndSet(null, f);
                else other.compareAndSet(null, f);
            });
        }
        pool.shutdown();
        try {
            pool.awaitTermination(20, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) { }
        pool.shutdownNow();
        return good.get() != null ? good.get() : other.get();
    }

    /** Netz-Präfix "a.b.c" zu einer IPv4-Adresse */
    public static String prefixOf(String ip) {
        if (ip == null) return null;
        int i = ip.lastIndexOf('.');
        return i > 0 ? ip.substring(0, i) : null;
    }

    /** Liste "a, b; c" -> bereinigte Einträge */
    public static List<String> splitList(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        for (String p : s.split("[,;\\s]+")) {
            p = p.trim();
            if (!p.isEmpty() && !out.contains(p)) out.add(p);
        }
        return out;
    }
}
