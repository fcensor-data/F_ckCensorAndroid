package app.fckcensor.android;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/** Сколько треков в базе замен — для цифр на главной. Тот же list_v2.json, что у модуля. */
final class ListInfo {
    private static final String URL_LIST = "https://raw.githubusercontent.com/fcensor-data/FkCensorData/refs/heads/main/list_v2.json";
    private static final long EVERY_MS = 30 * 60_000L;

    static volatile int count;
    private static long loadedAt;
    private static boolean loading;

    private ListInfo() {}

    static synchronized void load(Context ctx, Runnable done) {
        SharedPreferences sp = ctx.getSharedPreferences("list", Context.MODE_PRIVATE);
        if (count == 0) count = sp.getInt("count", 0);
        if (loading || System.currentTimeMillis() - loadedAt < EVERY_MS) return;
        loading = true;
        new Thread(() -> {
            try {
                int n = fetch();
                if (n > 0) {
                    count = n;
                    sp.edit().putInt("count", n).apply();
                    loadedAt = System.currentTimeMillis();
                    done.run();
                }
            } catch (Exception e) {
                // нет сети — покажем прошлое число
                android.util.Log.e("FkCensor", "список замен не загрузился", e);
            } finally {
                synchronized (ListInfo.class) {
                    loading = false;
                }
            }
        }, "fkc-list-info").start();
    }

    private static int fetch() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(URL_LIST).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        String body;
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            body = buf.toString("UTF-8");
        } finally {
            c.disconnect();
        }
        Set<String> ids = new HashSet<>();
        JSONArray sources = new JSONObject(body).optJSONArray("sources");
        for (int i = 0; sources != null && i < sources.length(); i++) {
            JSONArray st = sources.optJSONObject(i) == null ? null : sources.optJSONObject(i).optJSONArray("tracksStorages");
            for (int k = 0; st != null && k < st.length(); k++) {
                JSONObject s = st.optJSONObject(k);
                if (s == null) continue;
                JSONObject tracks = s.optJSONObject("tracks");
                for (Iterator<String> it = tracks == null ? null : tracks.keys(); it != null && it.hasNext(); ) ids.add(it.next());
                JSONArray tids = s.optJSONArray("trackIds");
                for (int j = 0; tids != null && j < tids.length(); j++) {
                    Object x = tids.opt(j);
                    ids.add(x instanceof JSONObject ? String.valueOf(((JSONObject) x).opt("id")) : String.valueOf(x));
                }
            }
        }
        return ids.size();
    }
}
