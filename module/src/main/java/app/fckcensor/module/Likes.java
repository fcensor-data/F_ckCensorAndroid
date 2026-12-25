package app.fckcensor.module;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

    private static File file;
    private static volatile SharedPreferences accounts;
    private static final Map<String, Integer> revisions = new HashMap<>();
    /** uid → лайки { id, albumId, timestamp }, новые первыми. */
    private static JSONObject likes = new JSONObject();

    private Likes() {}

    static String account() {
        if (accounts == null) return "";
        try {
            String value = accounts.getString("current_account_uid", "");
            if (value != null && value.matches("-?[0-9]+:[1-9][0-9]{0,18}")) {
                return value.substring(value.indexOf(':') + 1);
            }
        } catch (ClassCastException ignored) {
            // Формат хранилища изменился. Не угадываем профиль по содержимому файла.
        }
        return "";
    }

    static synchronized void start(Context ctx) {
        accounts = ctx.getSharedPreferences("yandex_am_storage", Context.MODE_PRIVATE);
        revisions.clear();
        likes = new JSONObject();
        File path = new File(ctx.getFilesDir(), "fkc_likes.json");
        try {
            if (path.isFile()) {
                likes = new JSONObject(new String(Files.readAllBytes(path.toPath()), StandardCharsets.UTF_8));
            }
            file = path;
        } catch (Exception e) {
            file = null;
            Log.e("лайки: файл не прочитан, запись отключена", e);
        }
    }

    static synchronized JSONArray snapshot(String uid) {
        JSONArray result = new JSONArray();
        if (uid.isEmpty() || !uid.equals(account())) return result;
        JSONArray list = likes.optJSONArray(uid);
        Set<String> seen = new HashSet<>();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject row = list.optJSONObject(i);
            if (row == null) continue;
            String id = row.optString("id");
            if (JsonPatcher.isCustomId(id) && ReplacementList.urlFor(id) != null && seen.add(id)) {
                result.put(row);
            }
        }
        return result;
    }

    /**
     * Запрос лайка или снятия лайка (вызывается при создании ответа OkHttp). Свои треки — в свой
     * список. Тело вместо ошибки сервера, если в запросе только свои треки, иначе null.
     */
    static synchronized String onRequest(String url, Object request, int status) {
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
        if (file == null) return null;
        try {
            JSONArray list = likes.optJSONArray(uid);
            int custom = 0;
            for (String entry : entries) {
                String[] parts = entry.split(":");
                if (parts.length == 0 || !JsonPatcher.isCustomId(parts[0])) continue;
                custom++;
                list = update(list, parts[0], parts.length > 1 ? parts[1] : null, op.equals("add"));
            }
            if (custom == 0) return null;
            if (list != likes.optJSONArray(uid)) save(uid, list);
            if (status < 400 || custom != entries.size()) return null;
            int revision = revisions.getOrDefault(uid, 0) + 1;
            revisions.put(uid, revision);
            return "{\"invocationInfo\":{\"hostname\":\"fkc\",\"req-id\":\"fkc\",\"exec-duration-millis\":0},\"result\":{\"revision\":" + revision + "}}";
        } catch (Exception e) {
            Log.e("лайки: не удалось сохранить изменения", e);
            return null;
        }
    }

    static synchronized void nativeAction(String uid, String id, String album, boolean add) throws Exception {
        if (file == null || uid.isEmpty() || !uid.equals(account()) || !JsonPatcher.isCustomId(id)) return;
        JSONArray old = likes.optJSONArray(uid);
        JSONArray next = update(old, id, album, add);
        if (next != old) save(uid, next);
    }

    // Одна отметка может прийти из центра лайков и затем с сетевым запросом.
    private static JSONArray update(JSONArray old, String id, String album, boolean add) throws Exception {
        if (album == null || album.isEmpty()) album = Meta.get().trackAlbums.get(id);
        if (album == null) album = "";
        JSONArray list = new JSONArray();
        boolean found = false;
        if (add) list.put(new JSONObject().put("id", id).put("albumId", album).put("timestamp", now()));
        for (int i = 0; old != null && i < old.length(); i++) {
            JSONObject entry = old.getJSONObject(i);
            if (id.equals(entry.optString("id"))) {
                if (add && (album.isEmpty() || album.equals(entry.optString("albumId")))) return old;
                found = true;
            } else {
                list.put(entry);
            }
        }
        return add || found ? list : old;
    }

    /** Объединяем только лайки активного аккаунта. Порядок серверных записей сохраняется. */
    static synchronized boolean mergeSync(JSONObject body) throws Exception {
        String uid = account();
        if (uid.isEmpty()) return false;
        JSONObject values = body.optJSONObject("values");
        JSONObject block = values == null ? null : values.optJSONObject("likedTracks");
        if (block == null || !block.isNull("error")) return false;
        JSONObject info = block.optJSONObject("info");
        if (info != null) revisions.put(uid, Math.max(revisions.getOrDefault(uid, 0), info.optInt("revision")));
        JSONObject data = block.optJSONObject("values");
        JSONArray liked = data == null ? null : data.optJSONArray("liked");
        JSONArray local = snapshot(uid);
        if (liked == null || local.length() == 0) return false;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < liked.length(); i++) {
            JSONObject track = liked.optJSONObject(i);
            if (track == null || !track.has("trackId")) return false;
            seen.add(track.optString("trackId"));
        }
        List<JSONObject> extra = new ArrayList<>();
        for (int i = 0; i < local.length(); i++) {
            JSONObject like = local.getJSONObject(i);
            String id = like.getString("id");
            if (!seen.add(id)) continue;
            JSONObject entry = new JSONObject().put("trackId", id).put("timestamp", like.getString("timestamp"));
            if (!like.optString("albumId").isEmpty()) entry.put("albumId", like.getString("albumId"));
            extra.add(entry);
        }
        if (extra.isEmpty()) return false;
        extra.sort((a, b) -> when(b).compareTo(when(a)));
        JSONArray combined = new JSONArray();
        int j = 0;
        for (int i = 0; i < liked.length(); i++) {
            JSONObject server = liked.getJSONObject(i);
            Instant ts = when(server);
            while (j < extra.size() && !when(extra.get(j)).isBefore(ts)) combined.put(extra.get(j++));
            combined.put(server);
        }
        while (j < extra.size()) combined.put(extra.get(j++));
        if (!uid.equals(account())) return false;
        data.put("liked", combined);
        return true;
    }

    private static Instant when(JSONObject entry) {
        try {
            return Instant.parse(entry.optString("timestamp"));
        } catch (java.time.format.DateTimeParseException e) {
            return Instant.MIN;
        }
    }

    private static String now() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'+00:00'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date());
    }

    private static void save(String uid, JSONArray list) throws Exception {
        JSONObject updated = new JSONObject(likes.toString()).put(uid, list);
        File tmp = File.createTempFile("fkc_likes", ".tmp", file.getParentFile());
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(updated.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            likes = updated;
        } finally {
            tmp.delete();
        }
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
            try {
                JSONObject body = new JSONObject(new String(b, StandardCharsets.UTF_8));
                JSONArray tracks = body.optJSONArray("tracks");
                for (int i = 0; tracks != null && i < tracks.length(); i++) {
                    JSONObject track = tracks.optJSONObject(i);
                    if (track != null) addIds(out, track.optString("trackId"));
                }
                for (String key : new String[]{"trackIds", "track-ids", "trackId", "track-id"}) {
                    JSONArray ids = body.optJSONArray(key);
                    if (ids == null) addIds(out, body.optString(key));
                    else for (int i = 0; i < ids.length(); i++) addIds(out, ids.optString(i));
                }
            } catch (org.json.JSONException ignored) {
                // Поля запроса могут содержать и не-JSON данные.
            }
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
