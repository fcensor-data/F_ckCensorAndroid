package app.fckcensor.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/** Ответ установщика: нужно подтверждение пользователя — показываем системный диалог; итог — в окно. */
public final class InstallReceiver extends BroadcastReceiver {
    /** Последний запрос подтверждения установки — открыть снова, если окно закрыли или увели назад */
    static volatile Intent pendingConfirm;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                pendingConfirm = confirm;
                ctx.startActivity(confirm);
                MainActivity.onConfirmPending();
            }
            return;
        }
        pendingConfirm = null;
        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        MainActivity.onInstallResult(status == PackageInstaller.STATUS_SUCCESS, status, msg);
    }
}
