package app.fckcensor.android;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

/** Установка пропатченной ЯМ (base.apk и сплиты одним сеансом) и удаление оригинальной. */
final class Installer {
    static final String ACTION_RESULT = "app.fckcensor.android.INSTALL_RESULT";

    private Installer() {}

    static void install(Context ctx, List<File> apks) throws Exception {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(YandexMusic.PACKAGE);
        int id = pi.createSession(params);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            for (File f : apks) {
                try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite(f.getName(), 0, f.length())) {
                    byte[] b = new byte[256 * 1024];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    s.fsync(out);
                }
            }
            Intent i = new Intent(ctx, InstallReceiver.class).setAction(ACTION_RESULT);
            PendingIntent pending = PendingIntent.getBroadcast(ctx, id, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            s.commit(pending.getIntentSender());
        }
    }

    /** Системный диалог удаления оригинальной ЯМ: у пропатченной другая подпись, поверх не встанет */
    static void uninstallOriginal(Context ctx) {
        Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + YandexMusic.PACKAGE));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }
}
