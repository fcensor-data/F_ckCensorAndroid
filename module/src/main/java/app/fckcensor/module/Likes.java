package app.fckcensor.module;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Лайки своих треков базы (600000001…): Яндекс их отклоняет (400 «Illegal track id»), и такой лайк
 * пропал бы при следующей синхронизации. Как в программе для ПК: лайк хранит модуль
 * (files/fkc_likes.json в папке ЯМ), ответ сервера становится успешным, а в списки лайков из
 * collection/sync свои лайки подмешиваются.
 */
final class Likes {
    private static final Pattern PATH = Pattern.compile("users/([0-9]+)/likes/tracks/(?:actions/)?(add|add-multiple|remove)$");
    private static final Pattern PATH_ONE = Pattern.compile("users/([0-9]+)/likes/tracks/([0-9:]+)/remove$");
    private static final Pattern JSON_IDS = Pattern.compile("\"(?:trackIds|track-ids|trackId|track-id)\"\\s*:\\s*\\[?([^\\]}]*)");

    private static File file;
    /** uid → лайки { id, albumId, timestamp }, новые первыми */
    private static final JSONObject likes = new JSONObject();
    private static int revision;

    private Likes() {}

    static synchronized void start(Context ctx) {
        file = new File(ctx.getFilesDir(), "fkc_likes.json");
        try {
            if (file.isFile()) {
                JSONObject o = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                    String k = it.next();
                    likes.put(k, o.get(k));
                }
            }
        } catch (Exception e) {
            Log.e("лайки: файл не прочитан", e);
        }
    }

    /**
     * Запрос лайка или снятия лайка (вызывается при создании ответа OkHttp). Свои треки — в свой
     * список. Тело вместо ошибки сервера, если в запросе только свои треки, иначе null.
     */
    static String onRequest(String url, Object request, int status) {
        String path = ArtistPatcher.pathOf(url);
        if (path == null) return null;
        String uid, op;
        List<String> entries = new ArrayList<>();
        Matcher m = PATH.matcher(path);
        Matcher one = PATH_ONE.matcher(path);
        if (m.find()) {
            uid = m.group(1);
            op = m.group(2).equals("remove") ? "remove" : "add";
        } else if (one.find()) {
            uid = one.group(1);
            op = "remove";
            entries.add(one.group(2));
        } else {
            return null;
        }
        entries.addAll(idsInRequest(request));
        int custom = 0;
        for (String e : entries) {
            String[] p = e.split(":");
            if (!JsonPatcher.isCustomId(p[0])) continue;
            custom++;
            String albumId = p.length > 1 ? p[1] : Meta.get().trackAlbums.getOrDefault(p[0], "");
            apply(uid, op, p[0], albumId);
        }
        if (custom == 0) return null;
        Log.i("лайки: " + (op.equals("add") ? "лайк" : "снят лайк") + " своих треков: " + custom + " (сервер ответил " + status + ")");
        if (status < 400 || custom != entries.size()) return null;
        synchronized (Likes.class) {
            revision++;
            return "{\"invocationInfo\":{\"hostname\":\"fkc\",\"req-id\":\"fkc\",\"exec-duration-millis\":0},\"result\":{\"revision\":" + revision + "}}";
        }
    }

    private static synchronized void apply(String uid, String op, String id, String albumId) {
        try {
            JSONArray old = likes.optJSONArray(uid);
            JSONArray list = new JSONArray();
            if (op.equals("add")) {
                list.put(new JSONObject().put("id", id).put("albumId", albumId == null ? "" : albumId).put("timestamp", now()));
            }
            for (int i = 0; old != null && i < old.length(); i++) {
                JSONObject l = old.optJSONObject(i);
                if (l != null && !id.equals(l.optString("id"))) list.put(l);
            }
            likes.put(uid, list);
            save();
        } catch (Exception e) {
            Log.e("лайки: не сохранились", e);
        }
    }

    /** collection/sync: values.likedTracks.values.liked — свои лайки к лайкам Яндекса */
    static boolean mergeSync(JSONObject body) throws Exception {
        JSONObject values = body.optJSONObject("values");
        JSONObject lt = values == null ? null : values.optJSONObject("likedTracks");
        if (lt == null) return false;
        JSONObject info = lt.optJSONObject("info");
        if (info != null) {
            synchronized (Likes.class) {
                revision = Math.max(revision, info.optInt("revision", 0));
            }
        }
        JSONObject vals = lt.optJSONObject("values");
        JSONArray liked = vals == null ? null : vals.optJSONArray("liked");
        if (liked == null) return false;
        java.util.Set<String> have = new java.util.HashSet<>();
        for (int i = 0; i < liked.length(); i++) {
            JSONObject x = liked.optJSONObject(i);
            if (x != null) have.add(String.valueOf(x.opt("trackId")));
        }
        boolean changed = false;
        synchronized (Likes.class) {
            for (Iterator<String> it = likes.keys(); it.hasNext(); ) {
                JSONArray list = likes.optJSONArray(it.next());
                for (int i = 0; list != null && i < list.length(); i++) {
                    JSONObject l = list.optJSONObject(i);
                    if (l == null || have.contains(l.optString("id"))) continue;
                    if (ReplacementList.urlFor(l.optString("id")) == null) continue; // трек убрали из базы
                    JSONObject e = new JSONObject().put("trackId", l.optString("id")).put("timestamp", l.optString("timestamp"));
                    if (!l.optString("albumId").isEmpty()) e.put("albumId", l.optString("albumId"));
                    liked.put(e);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static String now() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date());
    }

    private static void save() throws Exception {
        if (file == null) return;
        File tmp = new File(file.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(likes.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(file)) Log.i("лайки: файл не сохранился");
    }

    // ---- тело запроса: форма OkHttp (списки имён и значений) или JSON ----

    /** id «трек[:альбом]» из тела запроса. Классы OkHttp обфусцированы — ищем по содержимому полей. */
    static List<String> idsInRequest(Object request) {
        List<String> out = new ArrayList<>();
        List<List<?>> lists = new ArrayList<>();
        List<byte[]> bytes = new ArrayList<>();
        collect(request, 0, lists, bytes, new IdentityHashMap<>());
        // форма: список имён и такой же длины список значений
        for (List<?> names : lists) {
            for (int i = 0; i < names.size(); i++) {
                Object n = names.get(i);
                if (!(n instanceof String) || !((String) n).matches("track-ids?|trackIds")) continue;
                for (List<?> vals : lists) {
                    if (vals == names || vals.size() != names.size() || !(vals.get(i) instanceof String)) continue;
                    addIds(out, decode((String) vals.get(i)));
                }
            }
        }
        for (byte[] b : bytes) {
            Matcher m = JSON_IDS.matcher(new String(b, StandardCharsets.UTF_8));
            while (m.find()) addIds(out, m.group(1));
        }
        return out;
    }

    private static void addIds(List<String> out, String s) {
        for (String x : s.replace("\"", "").split("[,\\s]+")) {
            if (x.matches("[0-9]+(:[0-9]+)?") && !out.contains(x)) out.add(x);
        }
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static void collect(Object o, int depth, List<List<?>> lists, List<byte[]> bytes, Map<Object, Boolean> seen) {
        if (o == null || depth > 4 || seen.put(o, Boolean.TRUE) != null) return;
        if (o instanceof List) {
            lists.add((List<?>) o);
            return;
        }
        if (o instanceof byte[]) {
            if (((byte[]) o).length <= 64 * 1024) bytes.add((byte[]) o);
            return;
        }
        Class<?> c = o.getClass();
        if (c.isPrimitive() || o instanceof String || o instanceof Number || c.getName().startsWith("java.")
                || c.getName().startsWith("android.") || c.getName().startsWith("kotlin.")) return;
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                try {
                    f.setAccessible(true);
                    collect(f.get(o), depth + 1, lists, bytes, seen);
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
