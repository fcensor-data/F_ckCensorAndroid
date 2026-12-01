package app.fckcensor.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/** Отчёт о падении ЯМ от модуля подмены: сохраняем последний и показываем на главном экране. */
public final class CrashReceiver extends BroadcastReceiver {
    static final String ACTION = "app.fckcensor.android.CRASH";
    private static final int LIMIT = 32 * 1024;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!ACTION.equals(intent.getAction())) return;
        String report = intent.getStringExtra("report");
        if (report == null || report.isEmpty()) return;
        if (report.length() > LIMIT) report = report.substring(0, LIMIT);
        prefs(ctx).edit()
                .putString("report", report)
                .putLong("at", System.currentTimeMillis())
                .putBoolean("sent", false)
                .apply();
        MainActivity.onCrashReport();
    }

    static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("crash", Context.MODE_PRIVATE);
    }

    static String report(Context ctx) {
        return prefs(ctx).getString("report", null);
    }

    static long at(Context ctx) {
        return prefs(ctx).getLong("at", 0);
    }

    static boolean sent(Context ctx) {
        return prefs(ctx).getBoolean("sent", false);
    }

    static void markSent(Context ctx) {
        prefs(ctx).edit().putBoolean("sent", true).apply();
    }

    static void clear(Context ctx) {
        prefs(ctx).edit().clear().apply();
    }
}
