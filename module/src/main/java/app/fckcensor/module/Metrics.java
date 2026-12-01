package app.fckcensor.module;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Анонимная статистика — та же, что у F_ckCensor для ПК (supabase/metrics.sql, функция submit_metrics):
 * раз в сутки одна пачка — случайный id установки, версии модуля и Яндекс Музыки, система "android"
 * и сколько раз включали треки из базы замен. Прослушивания на стороне базы складываются в общие
 * суммы «трек + день», без id установки. Обычные треки Яндекс Музыки не считаются.
 *
 * Состояние — в папке ЯМ (files/fkc_metrics.json): id установки, накопленное и день последней отправки.
 */
final class Metrics {
    private static final String URL_RPC = "https://mrqlfhiqjinueibsxnof.supabase.co/rest/v1/rpc/submit_metrics";
    // публичный ключ: им можно только вызвать submit_metrics (и отправить сообщение о цензуре)
    private static final String KEY = "sb_publishable_6yhyZv93vTD26vz-F4VQSQ_pN12qEMn";
    private static final long FIRST_MS = 60_000, EVERY_MS = 3 * 60 * 60_000L;
    /** Предзагрузка и само включение трека — два запроса звука; одно прослушивание за полчаса */
    private static final long SAME_PLAY_MS = 30 * 60_000L;

    private static File file;
    private static String ymVersion = "";
    private static final Map<String, Integer> plays = new HashMap<>();
    private static final Map<String, Long> lastCounted = new HashMap<>();
    private static String client, sentDay = "";

    private Metrics() {}

    static synchronized void start(Context ctx) {
        if (file != null) return;
        file = new File(ctx.getFilesDir(), "fkc_metrics.json");
        try {
            ymVersion = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        load();
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(FIRST_MS);
                while (true) {
                    send();
                    Thread.sleep(EVERY_MS);
                }
            } catch (InterruptedException ignored) {
            }
        }, "fkc-metrics");
        t.setDaemon(true);
        t.start();
    }

    /** Звук трека из базы замен отдан плееру. */
    static synchronized void countPlay(String trackId) {
        if (file == null || trackId == null) return;
        long now = System.currentTimeMillis();
        Long last = lastCounted.get(trackId);
        if (last != null && now - last < SAME_PLAY_MS) return;
        lastCounted.put(trackId, now);
        Integer n = plays.get(trackId);
        plays.put(trackId, n == null ? 1 : n + 1);
        save();
    }

    private static void send() {
        JSONObject body;
        Map<String, Integer> batch;
        String today = today();
        synchronized (Metrics.class) {
            if (today.equals(sentDay)) return;
            batch = new HashMap<>(plays);
            try {
                JSONObject p = new JSONObject();
                for (Map.Entry<String, Integer> e : batch.entrySet()) p.put(e.getKey(), e.getValue());
                body = new JSONObject()
                        .put("p", new JSONObject()
                                .put("client", client)
                                .put("app", BuildConfig.VERSION_NAME)
                                .put("ym", ymVersion)
                                .put("os", "android")
                                .put("patch", true)
                                .put("plays", p)
                                .put("failures", new JSONObject()));
            } catch (Exception e) {
                return;
            }
        }
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(URL_RPC).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("apikey", KEY);
            c.setRequestProperty("Authorization", "Bearer " + KEY);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            c.disconnect();
            if (code / 100 != 2) {
                Log.i("статистика: сервер ответил " + code);
                return;
            }
        } catch (Exception e) {
            return; // нет связи — в следующий раз
        }
        synchronized (Metrics.class) {
            // отправленное — вычесть: пока шёл запрос, могли добавиться новые прослушивания
            for (Map.Entry<String, Integer> e : batch.entrySet()) {
                Integer n = plays.get(e.getKey());
                if (n == null) continue;
                if (n <= e.getValue()) plays.remove(e.getKey());
                else plays.put(e.getKey(), n - e.getValue());
            }
            sentDay = today;
            save();
        }
        Log.i("статистика отправлена: треков " + batch.size());
    }

    private static String today() {
        // день — по UTC, как current_date в Supabase
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new Date());
    }

    private static void load() {
        try {
            if (file.isFile()) {
                JSONObject o = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                client = o.optString("client", null);
                sentDay = o.optString("sentDay", "");
                JSONObject p = o.optJSONObject("plays");
                for (Iterator<String> it = p == null ? null : p.keys(); it != null && it.hasNext(); ) {
                    String k = it.next();
                    plays.put(k, p.optInt(k));
                }
            }
        } catch (Exception e) {
            Log.e("статистика: файл не прочитан", e);
        }
        if (client == null || client.isEmpty()) {
            client = UUID.randomUUID().toString();
            save();
        }
    }

    private static void save() {
        try {
            JSONObject p = new JSONObject();
            for (Map.Entry<String, Integer> e : plays.entrySet()) p.put(e.getKey(), e.getValue());
            JSONObject o = new JSONObject().put("client", client).put("sentDay", sentDay).put("plays", p);
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(file)) Log.i("статистика: файл не сохранился");
        } catch (Exception e) {
            Log.e("статистика: файл не сохранился", e);
        }
    }
}
