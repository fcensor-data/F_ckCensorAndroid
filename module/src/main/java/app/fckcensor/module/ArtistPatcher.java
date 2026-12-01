package app.fckcensor.module;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Треки и альбомы из базы в профиле исполнителя — перенос insertArtistTracks, artistAlbumBlock,
 * ensureTracksBlock / ensureAlbumsBlock и insertArtistAlbums из assets/inject.js. Ответ определяется
 * по адресу запроса (artists/{id}/…), объекты треков и альбомов берутся из API или из базы.
 */
final class ArtistPatcher {
    private ArtistPatcher() {}

    /** Правки по адресу ответа; true — что-то поменялось. */
    static boolean route(String url, Object root, Meta m) throws Exception {
        String path = pathOf(url);
        if (path == null || !path.startsWith("artists/")) return false;
        String[] p = path.split("/");
        if (p.length < 3 || !p[1].matches("[0-9]+")) return false;
        String id = p[1], sub = p[2];
        Meta.Insertions ins = m.insertionsOf(id);
        if (ins.tracks.isEmpty() && ins.albums.isEmpty()) return false;
        JSONObject body = resultOf(root);
        if (body == null) return false;
        switch (sub) {
            case "tracks":
                return insertTracks(id, body, m);
            case "direct-albums":
            case "safe-direct-albums":
                return insertAlbums(id, body, url, m);
            case "blocks":
                return p.length > 3 && p[3].equals("artist-albums") && albumBlock(id, body, m);
            case "skeletons":
                boolean a = ensureTracksBlock(id, body, m);
                boolean b = ensureAlbumsBlock(id, body, m);
                return a || b;
            default:
                return false;
        }
    }

    static String pathOf(String url) {
        if (url == null) return null;
        int i = url.indexOf("api.music.yandex.net/");
        if (i < 0) return null;
        String p = url.substring(i + "api.music.yandex.net/".length());
        int q = p.indexOf('?');
        return q >= 0 ? p.substring(0, q) : p;
    }

    private static JSONObject resultOf(Object root) {
        if (!(root instanceof JSONObject)) return null;
        JSONObject o = (JSONObject) root;
        Object r = o.opt("result");
        return r instanceof JSONObject ? (JSONObject) r : o;
    }

    // ---- популярные треки: artists/{id}/tracks → { pager, tracks } ----

    /** Вставки треков исполнителя: сначала по популярности из базы (artists[id].__fckCensor.popular) */
    private static List<Meta.Insertion> trackInsertions(String artistId, Meta m) {
        List<Meta.Insertion> ins = new ArrayList<>(m.insertionsOf(artistId).tracks);
        JSONObject a = m.artists.get(artistId);
        JSONObject fc = a == null ? null : a.optJSONObject("__fckCensor");
        JSONArray pop = fc == null ? null : fc.optJSONArray("popular");
        if (pop == null || pop.length() == 0) return ins;
        List<String> order = new ArrayList<>();
        for (int i = 0; i < pop.length(); i++) order.add(String.valueOf(pop.opt(i)));
        List<Meta.Insertion> sorted = new ArrayList<>(ins);
        sorted.sort((x, y) -> {
            int rx = order.indexOf(x.releaseId), ry = order.indexOf(y.releaseId);
            rx = rx < 0 ? order.size() : rx;
            ry = ry < 0 ? order.size() : ry;
            return rx != ry ? Integer.compare(rx, ry) : Integer.compare(ins.indexOf(x), ins.indexOf(y));
        });
        return sorted;
    }

    private static boolean insertTracks(String artistId, JSONObject body, Meta m) throws Exception {
        JSONObject pager = body.optJSONObject("pager");
        if (pager != null && pager.optInt("page", 0) > 0) return false;
        // у исполнителя, чьи треки удалили, Яндекс отдаёт только pager — без списка tracks
        JSONArray list = body.optJSONArray("tracks");
        if (list == null) {
            if (pager == null) return false;
            list = new JSONArray();
            body.put("tracks", list);
        }
        List<Meta.Insertion> ins = new ArrayList<>();
        for (Meta.Insertion x : trackInsertions(artistId, m)) if (!containsId(list, x.releaseId)) ins.add(x);
        if (ins.isEmpty()) return false;
        List<String> real = new ArrayList<>();
        for (Meta.Insertion x : ins) if (!JsonPatcher.isCustomId(x.releaseId)) real.add(x.releaseId);
        Map<String, JSONObject> fetched = real.isEmpty() ? new HashMap<>() : TrackApi.fetch(real);
        List<Object> items = toList(list);
        int added = 0;
        for (Meta.Insertion x : ins) {
            JSONObject t = JsonPatcher.isCustomId(x.releaseId) ? JsonPatcher.customTrackDto(x.releaseId, m) : fetched.get(x.releaseId);
            if (t == null) continue;
            insertAt(items, t, x.index);
            added++;
        }
        body.put("tracks", new JSONArray(items));
        if (pager != null && pager.has("total")) {
            pager.put("total", pager.optInt("total") + added);
            // perPage 0 — клиент решит, что на странице нет ни одного трека
            if (pager.optInt("perPage", 0) < items.size()) pager.put("perPage", items.size());
        }
        return added > 0;
    }

    // ---- альбомы: целые объекты из API, удалённые — из базы ----

    private static Map<String, JSONObject> albumObjects(List<String> ids, Meta m) throws Exception {
        Map<String, JSONObject> fetched = TrackApi.albums(ids);
        Map<String, JSONObject> out = new HashMap<>();
        for (String id : ids) {
            JSONObject a = fetched.get(id);
            // API недоступен или альбома там нет совсем — заглушка, её оживит запись базы
            if (a == null && m.albums.containsKey(id)) a = new JSONObject().put("id", Long.parseLong(id)).put("error", "not-found");
            if (a == null) continue;
            JsonPatcher.applyAlbumObject(a, m);
            if (!a.has("error")) out.put(id, a);
        }
        return out;
    }

    private static Long albumDate(JSONObject a) {
        if (a == null) return null;
        String d = a.optString("releaseDate", "");
        if (d.isEmpty() && a.has("year")) d = a.optInt("year") + "-01-01";
        if (d.length() < 10) return null;
        try {
            return java.time.LocalDate.parse(d.substring(0, 10)).toEpochDay();
        } catch (Exception e) {
            return null;
        }
    }

    /** Блок «Популярные альбомы»: { items: [{ type: album_item, data: { album, artists, releaseDate } }] } */
    private static boolean albumBlock(String artistId, JSONObject body, Meta m) throws Exception {
        JSONArray arr = body.optJSONArray("items");
        if (arr == null) {
            arr = new JSONArray();
            body.put("items", arr);
        }
        List<Object> items = toList(arr);
        boolean changed = false;
        for (Object it : items) changed |= albumItemSpoof(it, m);
        List<Meta.Insertion> ins = new ArrayList<>();
        for (Meta.Insertion x : m.insertionsOf(artistId).albums) {
            boolean has = false;
            for (Object it : items) if (x.releaseId.equals(itemAlbumId(it))) has = true;
            if (!has) ins.add(x);
        }
        if (!ins.isEmpty()) {
            List<String> ids = new ArrayList<>();
            for (Meta.Insertion x : ins) ids.add(x.releaseId);
            Map<String, JSONObject> albums = albumObjects(ids, m);
            for (Meta.Insertion x : ins) {
                JSONObject a = albums.get(x.releaseId);
                if (a == null) continue;
                JSONObject item = albumItemFrom(a);
                if (x.index != null) insertAt(items, item, x.index);
                else insertByDate(items, item, albumDate(a));
                changed = true;
            }
        }
        if (changed) body.put("items", new JSONArray(items));
        return changed;
    }

    private static String itemAlbumId(Object it) {
        JSONObject data = it instanceof JSONObject ? ((JSONObject) it).optJSONObject("data") : null;
        JSONObject al = data == null ? null : data.optJSONObject("album");
        return al == null ? null : JsonPatcher.idOf(al);
    }

    /** Урезанный альбом блока: название, обложка, исполнители и дата — из базы (albumItemSpoof) */
    private static boolean albumItemSpoof(Object it, Meta m) throws Exception {
        String id = itemAlbumId(it);
        if (id == null) return false;
        JSONObject sp = JsonPatcher.albumSpoof(id, m);
        if (sp == null) return false;
        JSONObject data = ((JSONObject) it).getJSONObject("data");
        JSONObject al = data.getJSONObject("album");
        if (sp.has("title")) al.put("title", sp.get("title"));
        if (sp.has("coverUri")) {
            JSONObject cover = al.optJSONObject("cover");
            if (cover == null) al.put("cover", cover = new JSONObject());
            cover.put("uri", sp.get("coverUri"));
        }
        JSONArray as = sp.optJSONArray("artists");
        if (as != null && as.length() > 0) data.put("artists", as);
        if (sp.has("releaseDate")) data.put("releaseDate", sp.get("releaseDate"));
        return true;
    }

    private static JSONObject albumItemFrom(JSONObject a) throws Exception {
        String date = a.optString("releaseDate", a.has("year") ? a.optInt("year") + "-01-01T12:00:00.000Z" : "");
        String cover = a.optString("coverUri", a.optJSONObject("cover") != null ? a.optJSONObject("cover").optString("uri", "") : "");
        JSONArray artists = new JSONArray();
        JSONArray src = a.optJSONArray("artists");
        for (int i = 0; src != null && i < src.length(); i++) {
            JSONObject ar = src.optJSONObject(i);
            if (ar == null) continue;
            JSONObject o = new JSONObject().put("id", ar.opt("id")).put("name", ar.optString("name")).put("various", ar.optBoolean("various"));
            if (ar.has("cover")) o.put("cover", ar.get("cover"));
            artists.put(o);
        }
        JSONObject data = new JSONObject()
                .put("album", new JSONObject().put("id", a.opt("id")).put("title", a.optString("title"))
                        .put("cover", new JSONObject().put("uri", cover))
                        .put("contentRestrictions", new JSONObject().put("available", true).put("disclaimers", new JSONArray())))
                .put("artists", artists);
        if (!date.isEmpty()) data.put("releaseDate", date);
        return new JSONObject().put("type", "album_item").put("data", data);
    }

    // ---- скелет страницы: блоки популярных треков и альбомов, если их нет ----

    private static void scan(JSONArray blocks, List<JSONArray> lists, Map<String, JSONObject> byType) {
        if (blocks == null) return;
        lists.add(blocks);
        for (int i = 0; i < blocks.length(); i++) {
            JSONObject b = blocks.optJSONObject(i);
            if (b == null) continue;
            byType.putIfAbsent(b.optString("type"), b);
            JSONObject d = b.optJSONObject("data");
            if (d == null) continue;
            JSONArray tabs = d.optJSONArray("tabs");
            for (int t = 0; tabs != null && t < tabs.length(); t++) {
                JSONObject tab = tabs.optJSONObject(t);
                if (tab != null) scan(tab.optJSONArray("blocks"), lists, byType);
            }
            scan(d.optJSONArray("blocks"), lists, byType);
        }
    }

    private static boolean hasType(JSONArray l, String type) {
        for (int i = 0; i < l.length(); i++) {
            JSONObject b = l.optJSONObject(i);
            if (b != null && type.equals(b.optString("type"))) return true;
        }
        return false;
    }

    private static int indexOfType(JSONArray l, String type) {
        for (int i = 0; i < l.length(); i++) {
            JSONObject b = l.optJSONObject(i);
            if (b != null && type.equals(b.optString("type"))) return i;
        }
        return -1;
    }

    /** Вкладка «Артист»: список, где лежат популярные треки, «Знакомое вам» или альбомы */
    private static JSONArray artistTab(List<JSONArray> lists) {
        String[] marks = {"ARTIST_POPULAR_TRACKS", "ARTIST_POPULAR_TRACKS_AND_RELEASES", "FAMILIAR_YOU",
                "FAMILIAR_YOU_AND_ARTIST_PICK", "ARTIST_ALBUMS", "ARTIST_WAVE"};
        for (JSONArray l : lists) for (String t : marks) if (hasType(l, t)) return l;
        return lists.isEmpty() ? null : lists.get(0);
    }

    private static boolean ensureTracksBlock(String artistId, JSONObject body, Meta m) throws Exception {
        if (m.insertionsOf(artistId).tracks.isEmpty()) return false;
        List<JSONArray> lists = new ArrayList<>();
        Map<String, JSONObject> byType = new HashMap<>();
        scan(body.optJSONArray("blocks"), lists, byType);
        if (byType.containsKey("ARTIST_POPULAR_TRACKS")) return false;
        JSONObject block = new JSONObject().put("id", "artist_popular_tracks").put("type", "ARTIST_POPULAR_TRACKS")
                .put("data", new JSONObject().put("title", "Популярные треки").put("showPolicy", "SHOW_AND_LOAD")
                        .put("viewAllAction", new JSONObject().put("deeplink", "yandexmusic://artist/" + artistId + "/all/tracks")
                                .put("weblink", "/artist/" + artistId + "/tracks"))
                        .put("source", new JSONObject().put("uri", "/artists/" + artistId + "/tracks").put("countWeb", 0).put("count", 0)));
        JSONObject wrapper = byType.get("ARTIST_POPULAR_TRACKS_AND_RELEASES");
        if (wrapper != null) {
            JSONObject d = wrapper.optJSONObject("data");
            if (d == null) wrapper.put("data", d = new JSONObject());
            JSONArray bl = d.optJSONArray("blocks");
            List<Object> items = bl == null ? new ArrayList<>() : toList(bl);
            items.add(0, block);
            d.put("blocks", new JSONArray(items));
            return true;
        }
        JSONArray list = artistTab(lists);
        if (list == null) return false;
        insertInto(list, 0, block);
        return true;
    }

    private static boolean ensureAlbumsBlock(String artistId, JSONObject body, Meta m) throws Exception {
        if (m.insertionsOf(artistId).albums.isEmpty()) return false;
        List<JSONArray> lists = new ArrayList<>();
        Map<String, JSONObject> byType = new HashMap<>();
        scan(body.optJSONArray("blocks"), lists, byType);
        if (byType.containsKey("ARTIST_ALBUMS")) return false;
        JSONArray list = artistTab(lists);
        if (list == null) return false;
        int at = -1;
        for (String t : new String[]{"ARTIST_WAVE", "FAMILIAR_YOU", "FAMILIAR_YOU_AND_ARTIST_PICK", "ARTIST_POPULAR_TRACKS", "ARTIST_POPULAR_TRACKS_AND_RELEASES"}) {
            at = Math.max(at, indexOfType(list, t));
        }
        JSONObject block = new JSONObject().put("id", "artist_albums").put("type", "ARTIST_ALBUMS")
                .put("data", new JSONObject().put("title", "Популярные альбомы").put("showPolicy", "SHOW_AND_LOAD")
                        .put("viewAllAction", new JSONObject().put("deeplink", "yandexmusic://artist/" + artistId + "/all/albums")
                                .put("weblink", "/artist/" + artistId + "/albums"))
                        .put("source", new JSONObject().put("uri", "/artists/" + artistId + "/blocks/artist-albums").put("countWeb", 0).put("count", 0)));
        insertInto(list, at < 0 ? Math.min(1, list.length()) : at + 1, block);
        return true;
    }

    // ---- все альбомы исполнителя: artists/{id}/direct-albums → { albums, pager } ----

    /** artistId → { страница, дата последнего альбома на ней } — граница для следующей страницы */
    private static final Map<String, long[]> albumPages = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Все альбомы исполнителя приходят страницами по дате (?page=N&sort-by=year). Альбом с номером
     * места — на первую страницу; альбом «по дате» — на ту страницу, в чей промежуток дат он входит:
     * от конца прошлой страницы до конца этой (insertArtistAlbums в inject.js).
     */
    private static boolean insertAlbums(String artistId, JSONObject body, String url, Meta m) throws Exception {
        JSONArray arr = body.optJSONArray("albums");
        if (arr == null) return false;
        JSONObject pager = body.optJSONObject("pager");
        int page = pager == null ? 0 : pager.optInt("page", 0);
        int size = pager == null ? arr.length() : Math.max(pager.optInt("perPage", arr.length()), 1);
        boolean isLast = pager == null || arr.length() < size || (long) (page + 1) * size >= pager.optInt("total", 0);
        boolean byYear = url == null || url.contains("sort-by=year");
        long[] seen = albumPages.get(artistId);
        Long prev = page == 0 ? Long.MAX_VALUE : seen != null && seen[0] == page - 1 ? (seen[1] == Long.MIN_VALUE ? null : seen[1]) : null;
        Long last = null;
        for (int i = 0; i < arr.length(); i++) {
            Long d = albumDate(arr.optJSONObject(i));
            if (d != null) last = d;
        }
        albumPages.put(artistId, new long[]{page, last == null ? Long.MIN_VALUE : last});

        List<Object> items = toList(arr);
        List<Meta.Insertion> all = new ArrayList<>();
        for (Meta.Insertion x : m.insertionsOf(artistId).albums) if (!containsId(arr, x.releaseId)) all.add(x);
        if (all.isEmpty()) return false;
        List<String> ids = new ArrayList<>();
        for (Meta.Insertion x : all) ids.add(x.releaseId);
        Map<String, JSONObject> albums = albumObjects(ids, m);
        boolean added = false;
        for (Meta.Insertion x : all) {
            if (x.index == null || page != 0) continue;
            JSONObject a = albums.get(x.releaseId);
            if (a == null) continue;
            insertAt(items, a, x.index);
            added = true;
        }
        for (Meta.Insertion x : all) {
            if (x.index != null) continue;
            JSONObject a = albums.get(x.releaseId);
            if (a == null) continue;
            Long d = albumDate(a);
            if (!byYear) {
                if (page == 0) {
                    items.add(a);
                    added = true;
                }
                continue;
            }
            boolean fits = prev != null && (d == null ? isLast : d < prev && (last == null || d >= last || isLast));
            if (fits) {
                insertByDate(items, a, d);
                added = true;
            }
        }
        body.put("albums", new JSONArray(items));
        // в общем числе — все вставки, чтобы клиент правильно считал страницы
        if (pager != null && pager.has("total")) pager.put("total", pager.optInt("total") + all.size());
        return added;
    }

    // ---- списки ----

    private static boolean containsId(JSONArray list, String id) {
        for (int i = 0; i < list.length(); i++) if (id.equals(JsonPatcher.idOf(list.opt(i)))) return true;
        return false;
    }

    private static List<Object> toList(JSONArray a) {
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) out.add(a.opt(i));
        return out;
    }

    /** insertAt из inject.js: отрицательный индекс — с конца, null — в конец */
    private static void insertAt(List<Object> list, Object item, Integer index) {
        int i = index == null ? -1 : index;
        i = i < 0 ? list.size() + i + 1 : i;
        list.add(Math.max(0, Math.min(list.size(), i)), item);
    }

    /** Список от новых к старым: ставим перед первым, который старше */
    private static void insertByDate(List<Object> list, Object item, Long d) {
        int at = list.size();
        if (d != null) {
            for (int i = 0; i < list.size(); i++) {
                Object x = list.get(i);
                JSONObject xo = x instanceof JSONObject ? (JSONObject) x : null;
                JSONObject data = xo == null ? null : xo.optJSONObject("data");
                Long xd = albumDate(data != null ? data : xo);
                if (xd != null && xd < d) {
                    at = i;
                    break;
                }
            }
        }
        list.add(at, item);
    }

    private static void insertInto(JSONArray arr, int at, Object item) throws Exception {
        List<Object> items = toList(arr);
        items.add(Math.max(0, Math.min(items.size(), at)), item);
        for (int i = arr.length() - 1; i >= 0; i--) arr.remove(i);
        for (Object o : items) arr.put(o);
    }
}
