package app.fckcensor.android;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.regex.Pattern;

/** Отчёт о падении ЯМ от модуля подмены: сохраняем последний и показываем на главном экране. */
public final class CrashReceiver extends BroadcastReceiver {
    static final String ACTION = "app.fckcensor.android.CRASH";
    private static final int LIMIT = 32 * 1024;
    private static final Pattern SECONDARY_DISPLAY = Pattern.compile("\\blaunchDisplayId=[1-9]\\d*\\b");
    private static final Pattern ENTRY_ACTIVITY = Pattern.compile(
            "\\bcmp=ru\\.yandex\\.music/(?:ru\\.yandex\\.music)?\\.entry\\.EntryScreenActivity(?=\\s|\\})");

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!ACTION.equals(intent.getAction())) return;
        String report = intent.getStringExtra("report");
        if (report == null || report.isEmpty()) return;
        if (report.length() > LIMIT) report = report.substring(0, LIMIT);
        SharedPreferences p = prefs(ctx);
        if (report.equals(p.getString("report", null))) return;
        p.edit()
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

    static void markSent(Context ctx, String report) {
        SharedPreferences p = prefs(ctx);
        if (report.equals(p.getString("report", null))) {
            p.edit().putBoolean("sent", true).apply();
        }
    }

    static boolean isEntryDisplayFailure(String report) {
        if (report == null) return false;
        for (String line : report.split("\n")) {
            if (line.startsWith("Caused by: java.lang.SecurityException: Permission Denial: starting Intent ")
                    && ENTRY_ACTIVITY.matcher(line).find()
                    && SECONDARY_DISPLAY.matcher(line).find()) return true;
        }
        return false;
    }

    static void clear(Context ctx) {
        prefs(ctx).edit().clear().apply();
    }
}
