package app.fckcensor.module;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Данные треков из публичного API (без входа — как fetchTracks в inject.js): нужны, чтобы собрать
 * трек-лист альбома из базы, когда Яндекс его не отдал. Ответы — в кэше на время работы ЯМ.
 */
final class TrackApi {
    private static final String API = "https://api.music.yandex.net/";
    private static final int CACHE = 2000;
    private static final long TTL_MS = 30 * 60_000L;

    private static final Map<String, Object[]> cache = new LinkedHashMap<String, Object[]>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Object[]> e) {
            return size() > CACHE;
        }
    };

    private TrackApi() {}

    /** id → объект трека (копия); чего API не вернул — нет в ответе. */
    static Map<String, JSONObject> fetch(List<String> ids) {
        return fetch("tracks", "track-ids", ids);
    }

    /** id → объект альбома (копия) — удалённые приходят заглушкой { id, error }. */
    static Map<String, JSONObject> albums(List<String> ids) {
        return fetch("albums", "album-ids", ids);
    }

    /** id → объект исполнителя (копия) */
    static Map<String, JSONObject> artists(List<String> ids) {
        return fetch("artists", "artist-ids", ids);
    }

    private static Map<String, JSONObject> fetch(String path, String param, List<String> ids) {
        Map<String, JSONObject> out = new HashMap<>();
        List<String> need = new ArrayList<>();
        long now = System.currentTimeMillis();
        synchronized (cache) {
            for (String id : ids) {
                Object[] e2 = cache.get(path + ":" + id);
                if (e2 != null && now - (Long) e2[1] < TTL_MS) out.put(id, copy((JSONObject) e2[0]));
                else need.add(id);
            }
        }
        for (int i = 0; i < need.size(); i += 100) {
            List<String> part = need.subList(i, Math.min(i + 100, need.size()));
            try {
                JSONArray list = request(path, param, String.join(",", part));
                for (int k = 0; k < list.length(); k++) {
                    JSONObject t = list.optJSONObject(k);
                    if (t == null) continue;
                    String id = JsonPatcher.idOf(t);
                    out.put(id, copy(t));
                    synchronized (cache) {
                        cache.put(path + ":" + id, new Object[]{t, now});
                    }
                }
            } catch (Exception e) {
                Log.e("данные треков не загрузились", e);
            }
        }
        return out;
    }

    private static JSONArray request(String path, String param, String ids) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(API + path).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream o = c.getOutputStream()) {
            o.write((param + "=" + URLEncoder.encode(ids, "UTF-8")).getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] b = new byte[32 * 1024];
            int n;
            while ((n = in.read(b)) > 0) buf.write(b, 0, n);
            JSONObject r = new JSONObject(buf.toString("UTF-8"));
            JSONArray res = r.optJSONArray("result");
            return res == null ? new JSONArray() : res;
        } finally {
            c.disconnect();
        }
    }

    private static JSONObject copy(JSONObject o) {
        try {
            return new JSONObject(o.toString());
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
