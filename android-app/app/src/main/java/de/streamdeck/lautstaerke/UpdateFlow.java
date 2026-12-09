package de.streamdeck.lautstaerke;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * App-Update von GitHub: suchen, herunterladen, Prüfsumme kontrollieren, mit dem
 * Android-Paketinstaller installieren (Android fragt dabei immer selbst nach).
 */
final class UpdateFlow {

    static final long AUTO_INTERVAL_MS = 6L * 60 * 60 * 1000;

    interface Listener {
        /** Zustand für die Anzeige; avail = gefundenes neueres Update oder null. */
        void update(String msg, int color, Updater.Info avail);
    }

    private static volatile boolean busy;
    private static final Handler ui = new Handler(Looper.getMainLooper());

    private UpdateFlow() { }

    static int installedCode(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return (int) pi.getLongVersionCode();
        } catch (Exception e) {
            return 0;
        }
    }

    static String installedName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    /** Zuletzt gefundenes Update, falls es noch neuer als die installierte Version ist. */
    static Updater.Info cached(Context c) {
        Prefs p = new Prefs(c);
        String j = p.updateJson();
        if (j.isEmpty()) return null;
        Updater.Info i = Updater.parse(j, Updater.MANIFEST_URL);
        if (i == null || i.versionCode <= installedCode(c)) {
            p.setUpdateJson("");
            return null;
        }
        return i;
    }

    /** Automatische Suche (höchstens alle 6 Stunden), nur wenn eingeschaltet. */
    static void autoCheck(Activity a, Listener l) {
        Prefs p = new Prefs(a);
        if (!p.autoUpdate() || System.currentTimeMillis() - p.lastUpdateCheck() < AUTO_INTERVAL_MS) return;
        check(a, l, true, null);
    }

    static void check(Activity a, Listener l, boolean quiet) {
        check(a, l, quiet, null);
    }

    /** token: GitHub-Zugriffstoken für ein privates Repository (nur im Speicher, wird nicht gesichert). */
    static void check(Activity a, Listener l, boolean quiet, String token) {
        if (busy) return;
        busy = true;
        final Context c = a.getApplicationContext();
        if (!quiet) l.update("Suche auf GitHub nach einer neuen Version …", Ui.ACCENT, null);
        new Thread(() -> {
            String msg;
            int color;
            Updater.Info avail = null;
            Prefs p = new Prefs(c);
            try {
                Updater.Info i = Updater.fetch(token);
                p.setLastUpdateCheck(System.currentTimeMillis());
                if (i.versionCode > installedCode(c)) {
                    avail = i;
                    if (i.token.isEmpty()) p.setUpdateJson(i.json);   // nur öffentliche Funde merken
                    msg = "Neue Version " + i.versionName + " verfügbar" + (i.notes.isEmpty() ? "" : ": " + i.notes);
                    color = Ui.ACCENT;
                } else {
                    p.setUpdateJson("");
                    msg = "Die App ist aktuell (Version " + installedName(c) + ").";
                    color = Ui.OK;
                }
            } catch (Exception e) {
                msg = "Update-Suche fehlgeschlagen: " + e.getMessage();
                color = Ui.BAD;
            }
            busy = false;
            final String m = msg;
            final int col = color;
            final Updater.Info av = avail;
            ui.post(() -> { if (!quiet || av != null) l.update(m, col, av); });
        }, "update-suche").start();
    }

    /** Herunterladen und Installation anstoßen. */
    static void install(Activity a, Updater.Info i, Listener l) {
        if (busy) return;
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            l.update("Bitte „Apps aus dieser Quelle installieren“ für diese App erlauben, "
                    + "dann zurückkehren und nochmal tippen.", Ui.ACCENT, i);
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (Exception ignored) { }
            return;
        }
        busy = true;
        final Context c = a.getApplicationContext();
        l.update("Lade Version " + i.versionName + " …", Ui.ACCENT, i);
        new Thread(() -> {
            File dir = new File(c.getCacheDir(), "update");
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File apk = new File(dir, "update.apk");
            try {
                Updater.download(i, apk, pc -> ui.post(() ->
                        l.update("Lade Version " + i.versionName + " … " + pc + " %", Ui.ACCENT, i)));
                ui.post(() -> l.update("Installiere Version " + i.versionName + " – bitte bestätigen …", Ui.ACCENT, i));
                commit(c, apk);
            } catch (Exception e) {
                ui.post(() -> l.update("Update fehlgeschlagen: " + e.getMessage(), Ui.BAD, i));
            } finally {
                busy = false;
            }
        }, "update-laden").start();
    }

    private static void commit(Context c, File apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(c.getPackageName());
        sp.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) sp.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(sp);
        PackageInstaller.Session s = pi.openSession(id);
        try {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = s.openWrite("app.apk", 0, apk.length())) {
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                s.fsync(out);
            }
            Intent cb = new Intent(c, InstallReceiver.class).setAction(InstallReceiver.ACTION);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent pend = PendingIntent.getBroadcast(c, id, cb, flags);
            s.commit(pend.getIntentSender());
        } catch (Exception e) {
            s.abandon();
            throw e;
        } finally {
            s.close();
        }
    }
}
