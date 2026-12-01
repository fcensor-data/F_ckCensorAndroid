package app.fckcensor.module;

import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Отчёт о падении ЯМ: стек ошибки, устройство, версии и последние строки лога модуля.
 * Передаётся в приложение F_ckCensor (там кнопка «скопировать отчёт») — чтобы тестер без
 * компьютера и adb мог прислать, что сломалось. Если отправить не вышло (упали раньше, чем
 * появилось приложение-контекст), отчёт ждёт в файле и уходит при следующем запуске.
 */
final class Crash {
    private static final String APP = "app.fckcensor.android";
    private static final String RECEIVER = APP + ".CrashReceiver";
    static final String ACTION = APP + ".CRASH";
    private static final int LIMIT = 24 * 1024;

    private static File pending;
    private static String process;
    private static volatile boolean reported;

    private Crash() {}

    static void install(String dataDir, String processName) {
        process = processName;
        File dir = new File(dataDir, "files");
        dir.mkdirs();
        pending = new File(dir, "fkc_crash.txt");

        // dispatchUncaughtException вызывается для любого необработанного исключения потока —
        // до обработчиков ЯМ (AppMetrica и др.), какие бы они ни были
        XposedBridge.hookAllMethods(Thread.class, "dispatchUncaughtException", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (reported) return;
                reported = true;
                try {
                    report((Thread) p.thisObject, (Throwable) p.args[0]);
                } catch (Throwable ignored) {
                }
            }
        });

        // отчёт, не ушедший в прошлый раз
        XposedBridge.hookAllMethods(Application.class, "onCreate", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (!pending.exists()) return;
                try {
                    String text = new String(Files.readAllBytes(pending.toPath()), StandardCharsets.UTF_8);
                    if (send((Context) p.thisObject, text)) pending.delete();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private static void report(Thread t, Throwable e) {
        Context ctx = currentApp();
        StringBuilder sb = new StringBuilder();
        sb.append("f_ckcensor: яндекс музыка упала\n");
        sb.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date())).append('\n');
        sb.append("процесс: ").append(process).append(", поток: ").append(t.getName()).append('\n');
        sb.append("модуль: ").append(BuildConfig.VERSION_NAME).append('\n');
        try {
            if (ctx != null) {
                sb.append("ям: ").append(ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName).append('\n');
            }
        } catch (Throwable ignored) {
        }
        sb.append("устройство: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", android ").append(Build.VERSION.RELEASE).append(" (sdk ").append(Build.VERSION.SDK_INT)
                .append("), ").append(Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?").append('\n');
        sb.append('\n').append(Log.getStackTraceString(e));
        String recent = app.fckcensor.module.Log.recent();
        if (!recent.isEmpty()) sb.append("\nлог модуля:\n").append(recent);
        String text = sb.length() > LIMIT ? sb.substring(0, LIMIT) : sb.toString();

        app.fckcensor.module.Log.e("ЯМ упала", e);
        try (FileOutputStream out = new FileOutputStream(pending)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        }
        if (ctx != null && send(ctx, text)) pending.delete();
    }

    private static Context currentApp() {
        try {
            return (Context) Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean send(Context ctx, String text) {
        try {
            Intent i = new Intent(ACTION)
                    .setComponent(new ComponentName(APP, RECEIVER))
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    .putExtra("report", text);
            ctx.sendBroadcast(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
