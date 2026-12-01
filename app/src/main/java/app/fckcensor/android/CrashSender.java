package app.fckcensor.android;

import android.os.Build;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Отправка отчёта о падении в базу (supabase/crash_reports.sql, функция submit_crash) —
 * только по кнопке «отправить»: пользователь видит, что именно уходит.
 */
final class CrashSender {
    private static final String URL_RPC = "https://mrqlfhiqjinueibsxnof.supabase.co/rest/v1/rpc/submit_crash";
    // публичный ключ: им можно только вызывать открытые функции (статистика, отчёты)
    private static final String KEY = "sb_publishable_6yhyZv93vTD26vz-F4VQSQ_pN12qEMn";

    private CrashSender() {}

    /** Бросает исключение, если не ушло */
    static void send(String report, String title) throws Exception {
        JSONObject p = new JSONObject();
        p.put("os", "android");
        p.put("app", BuildConfig.VERSION_NAME);
        p.put("module", field(report, "модуль: "));
        p.put("ym", field(report, "ям: "));
        String device = field(report, "устройство: ");
        p.put("device", device.isEmpty() ? Build.MANUFACTURER + " " + Build.MODEL + ", android " + Build.VERSION.RELEASE : device);
        p.put("title", title);
        p.put("report", report);
        JSONObject body = new JSONObject().put("p", p);

        HttpURLConnection c = (HttpURLConnection) new URL(URL_RPC).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("apikey", KEY);
            c.setRequestProperty("Authorization", "Bearer " + KEY);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new java.io.IOException("сервер ответил " + code);
        } finally {
            c.disconnect();
        }
    }

    /** Значение строки «ключ: значение» из шапки отчёта */
    private static String field(String report, String prefix) {
        for (String l : report.split("\n")) {
            if (l.startsWith(prefix)) return l.substring(prefix.length()).trim();
        }
        return "";
    }
}
