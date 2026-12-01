package app.fckcensor.module;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Поиск по базе — перенос buildSearchIndex / mergeSearch из assets/inject.js. Яндекс не находит
 * удалённые и свои треки и альбомы базы (у него их нет) — подмешиваем их в первую страницу ответа
 * поиска (search/instant/mixed и search?text=…): { result: { results: [{ type, track|album|artist }] } }.
 *
 * Индекс строится в фоне после загрузки списка замен, один раз на версию списка.
 */
final class Search {
    private static final class Entry {
        final String id;
        final JSONObject dto;
        final String key, title;

        Entry(String id, JSONObject dto, String key, String title) {
            this.id = id;
            this.dto = dto;
            this.key = key;
            this.title = title;
        }
    }

    private static final class Index {
        final List<Entry> tracks = new ArrayList<>(), albums = new ArrayList<>(), artists = new ArrayList<>();
    }

    private static volatile Meta indexFor;
    private static volatile CompletableFuture<Index> index;

    private Search() {}

    static String norm(String s) {
        return s == null ? "" : s.toLowerCase().replace('ё', 'е').replaceAll("[^0-9a-zа-я]+", " ").trim();
    }

    /** Начать строить индекс для текущего списка (после загрузки списка замен) */
    static synchronized CompletableFuture<Index> rebuild() {
        Meta m = Meta.get();
        if (index != null && indexFor == m) return index;
        indexFor = m;
        index = CompletableFuture.supplyAsync(() -> {
            try {
                Index ix = build(m);
                Log.i("поиск: в индексе треков " + ix.tracks.size() + ", альбомов " + ix.albums.size() + ", исполнителей " + ix.artists.size());
                return ix;
            } catch (Throwable t) {
                Log.e("поиск: индекс не собрался", t);
                return new Index();
            }
        });
        return index;
    }

    private static String artistsOf(JSONArray list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject a = list.optJSONObject(i);
            if (a != null && !a.optString("name").isEmpty()) sb.append(a.optString("name")).append(' ');
        }
        return sb.toString();
    }

    private static Index build(Meta m) throws Exception {
        Index ix = new Index();
        // треки альбомов базы, вставки в профили и переименованные базой
        Set<String> ids = new LinkedHashSet<>();
        for (JSONObject al : m.albums.values()) {
            JSONArray vols = al.optJSONArray("volumes");
            if (vols != null) Meta.forEachVolumeId(vols, ids::add);
        }
        for (Meta.Insertions ins : m.insertions.values()) for (Meta.Insertion x : ins.tracks) ids.add(x.releaseId);
        for (Map.Entry<String, JSONObject> e : m.tracks.entrySet()) if (e.getValue().has("title")) ids.add(e.getKey());

        List<String> real = new ArrayList<>();
        for (String id : ids) if (!JsonPatcher.isCustomId(id)) real.add(id);
        Map<String, JSONObject> fetched = TrackApi.fetch(real);
        for (String id : ids) {
            JSONObject dto;
            if (JsonPatcher.isCustomId(id)) {
                dto = JsonPatcher.customTrackDto(id, m);
            } else {
                dto = fetched.get(id);
                if (dto == null) continue;
                // живой трек Яндекс найдёт сам — кроме удалённого и переименованного базой
                boolean ghost = !dto.optBoolean("available", true) || dto.has("error");
                boolean renamed = m.tracks.containsKey(id) && m.tracks.get(id).has("title");
                if (!ghost && !renamed) continue;
                if (ghost && ReplacementList.urlFor(id) == null) continue; // играть нечем
                JsonPatcher.applyTrackObject(dto, m);
            }
            if (dto == null) continue;
            String title = dto.optString("title");
            ix.tracks.add(new Entry(id, dto, norm(title + " " + artistsOf(dto.optJSONArray("artists"))), norm(title)));
        }

        // альбомы, которых в Яндекс Музыке нет (удалены или созданы в базе)
        List<String> albumIds = new ArrayList<>(m.albums.keySet());
        Map<String, JSONObject> albums = TrackApi.albums(albumIds);
        for (String id : albumIds) {
            JSONObject a = albums.get(id);
            boolean gone = a == null || a.has("error") || !a.optBoolean("available", true);
            if (!gone) continue;
            if (a == null) a = new JSONObject().put("id", Long.parseLong(id)).put("error", "not-found");
            JsonPatcher.applyAlbumObject(a, m);
            if (a.has("error")) continue;
            String title = a.optString("title");
            ix.albums.add(new Entry(id, a, norm(title + " " + artistsOf(a.optJSONArray("artists"))), norm(title)));
        }

        // исполнители со вставками, у которых в Яндексе не осталось ни одного трека
        List<String> artistIds = new ArrayList<>();
        for (String id : m.insertions.keySet()) if (id.matches("[0-9]+")) artistIds.add(id);
        Map<String, JSONObject> artists = TrackApi.artists(artistIds);
        for (String id : artistIds) {
            JSONObject a = artists.get(id);
            if (a == null || a.optString("name").isEmpty()) continue;
            JSONObject c = a.optJSONObject("counts");
            if (c != null && (c.optInt("tracks") > 0 || c.optInt("directAlbums") > 0 || c.optInt("alsoTracks") > 0)) continue;
            Meta.Insertions ins = m.insertionsOf(id);
            JSONObject counts = c == null ? new JSONObject() : c;
            counts.put("tracks", ins.tracks.size()).put("directAlbums", ins.albums.size());
            a.put("counts", counts);
            ix.artists.add(new Entry(id, a, norm(a.optString("name")), norm(a.optString("name"))));
        }
        return ix;
    }

    /** Ответ поиска: свои результаты — в первую страницу. true — что-то добавлено. */
    static boolean merge(String url, Object root, Meta m) throws Exception {
        if (!(root instanceof JSONObject)) return false;
        JSONObject o = (JSONObject) root;
        JSONObject body = o.optJSONObject("result") != null ? o.optJSONObject("result") : o;
        JSONArray results = body.optJSONArray("results");
        if (results == null) return false;
        String text = param(url, "text");
        if (text == null) text = body.optString("text", "");
        String page = param(url, "page");
        if (page != null && !page.equals("0")) return false;
        String type = param(url, "type");
        List<String> types = new ArrayList<>();
        if (type != null && !type.isEmpty() && !type.equals("all")) for (String t : type.split(",")) types.add(t);
        String q = norm(text);
        if (q.isEmpty()) return false;
        String[] words = q.split(" ");

        Index ix;
        try {
            ix = rebuild().get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            return false;
        }
        List<Object> add = new ArrayList<>();
        Comparator<Entry> byScore = Comparator.comparingInt(e -> e.title.equals(q) ? 0 : e.title.startsWith(q) ? 1 : 2);
        if (types.isEmpty() || types.contains("artist")) {
            for (Entry e : top(ix.artists, words, byScore, 3)) {
                if (!has(results, "artist", e.id)) add.add(new JSONObject().put("type", "artist").put("artist", copy(e.dto)));
            }
        }
        if (types.isEmpty() || types.contains("track")) {
            for (Entry e : top(ix.tracks, words, byScore, 10)) {
                if (!has(results, "track", e.id)) add.add(new JSONObject().put("type", "track").put("track", copy(e.dto)));
            }
        }
        if (types.isEmpty() || types.contains("album")) {
            for (Entry e : top(ix.albums, words, byScore, 5)) {
                if (!has(results, "album", e.id)) add.add(new JSONObject().put("type", "album").put("album", copy(e.dto)));
            }
        }
        if (add.isEmpty()) return false;
        // после лучшего результата Яндекса (на общей вкладке он первый), иначе — в начало
        int at = results.length() > 0 && types.isEmpty() ? 1 : 0;
        List<Object> all = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) all.add(results.opt(i));
        all.addAll(Math.min(at, all.size()), add);
        body.put("results", new JSONArray(all));
        Log.i("поиск «" + text + "»: добавлено из базы " + add.size());
        return true;
    }

    private static List<Entry> top(List<Entry> list, String[] words, Comparator<Entry> by, int n) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : list) {
            boolean all = true;
            for (String w : words) if (!e.key.contains(w)) all = false;
            if (all) out.add(e);
        }
        out.sort(by);
        return out.size() > n ? out.subList(0, n) : out;
    }

    private static boolean has(JSONArray results, String type, String id) {
        for (int i = 0; i < results.length(); i++) {
            JSONObject r = results.optJSONObject(i);
            if (r != null && type.equals(r.optString("type")) && r.optJSONObject(type) != null && id.equals(JsonPatcher.idOf(r.optJSONObject(type)))) return true;
        }
        return false;
    }

    private static String param(String url, String name) {
        if (url == null) return null;
        int q = url.indexOf('?');
        if (q < 0) return null;
        for (String kv : url.substring(q + 1).split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && kv.substring(0, e).equals(name)) {
                try {
                    return URLDecoder.decode(kv.substring(e + 1), "UTF-8");
                } catch (Exception ex) {
                    return kv.substring(e + 1);
                }
            }
        }
        return null;
    }

    private static JSONObject copy(JSONObject o) throws Exception {
        return new JSONObject(o.toString());
    }
}
