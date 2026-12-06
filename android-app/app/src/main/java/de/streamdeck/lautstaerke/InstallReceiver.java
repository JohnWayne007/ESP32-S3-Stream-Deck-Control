package de.streamdeck.lautstaerke;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

/** Rückmeldung des Android-Paketinstallers zum App-Update. */
public class InstallReceiver extends BroadcastReceiver {

    static final String ACTION = "de.streamdeck.lautstaerke.UPDATE_STATUS";

    @Override
    public void onReceive(Context c, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @SuppressWarnings("deprecation")
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    c.startActivity(confirm);
                    return;
                } catch (Exception e) {
                    report(c, "Installation konnte nicht angezeigt werden – App öffnen und nochmal tippen.");
                }
            }
            return;
        }
        if (status == PackageInstaller.STATUS_SUCCESS) {
            new Prefs(c).setUpdateJson("");
            report(c, "");
            return;
        }
        String why;
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED: why = "Installation abgebrochen"; break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                why = "Update passt nicht zur installierten App (anders signiert). "
                        + "Bitte die neue APK von GitHub einmal von Hand installieren "
                        + "(vorher die alte App deinstallieren; die Einstellungen müssen dann neu eingegeben werden)."; break;
            case PackageInstaller.STATUS_FAILURE_STORAGE: why = "Zu wenig Speicherplatz"; break;
            case PackageInstaller.STATUS_FAILURE_INVALID: why = "Die heruntergeladene APK ist ungültig"; break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED: why = "Installation wurde von Android blockiert"; break;
            default:
                String m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                why = "Installation fehlgeschlagen" + (m == null ? "" : ": " + m);
        }
        report(c, why);
    }

    private static void report(Context c, String msg) {
        new Prefs(c).setUpdateMsg(msg);
        if (!msg.isEmpty()) Toast.makeText(c, msg, Toast.LENGTH_LONG).show();
    }
}
