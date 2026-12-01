package app.fckcensor.module;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Подмены метаданных из list_v2.json — как getMeta() в assets/inject.js программы для ПК:
 * tracks / albums / artists — записи, которые накладываются на ответы API (названия, обложки,
 * исполнители, трек-листы); trackAlbums — в какой альбом базы входит трек.
 * Источники сводятся «первый побеждает» (mergeFirst), потом — postProcessMeta.
 */
final class Meta {
    final Map<String, JSONObject> tracks = new HashMap<>();
    final Map<String, JSONObject> albums = new HashMap<>();
    final Map<String, JSONObject> artists = new HashMap<>();
    final Map<String, String> trackAlbums = new HashMap<>();
    /** Вставки в профили исполнителей: artistId → треки и альбомы { releaseId, index (null — в конец/по дате) } */
    final Map<String, Insertions> insertions = new HashMap<>();

    static final class Insertion {
        final String releaseId;
        final Integer index;

        Insertion(String releaseId, Integer index) {
            this.releaseId = releaseId;
            this.index = index;
        }
    }

    static final class Insertions {
        final java.util.List<Insertion> tracks = new java.util.ArrayList<>();
        final java.util.List<Insertion> albums = new java.util.ArrayList<>();
    }

    Insertions insertionsOf(String artistId) {
        Insertions i = insertions.get(artistId);
        return i == null ? new Insertions() : i;
    }

    static final Meta EMPTY = new Meta();
    private static volatile Meta current = EMPTY;

    static Meta get() {
        return current;
    }

    static void set(Meta m) {
        current = m;
    }

    static Meta parse(JSONObject json) {
        Meta m = new Meta();
        JSONArray sources = json.optJSONArray("sources");
        for (int i = 0; sources != null && i < sources.length(); i++) {
            JSONObject src = sources.optJSONObject(i);
            if (src == null || !ReplacementList.supported(src.opt("supportedVersions"))) continue;
            mergeFirst(m.tracks, src.optJSONObject("tracks"));
            mergeFirst(m.albums, src.optJSONObject("albums"));
            mergeFirst(m.artists, src.optJSONObject("artists"));
            mergeFirst(m.rawInsertions, src.optJSONObject("artistsInsertions"));
        }
        // длительность из записей хранилищ (setDuration в inject.js): у своих треков её больше негде взять
        for (int i = 0; sources != null && i < sources.length(); i++) {
            JSONObject src = sources.optJSONObject(i);
            JSONArray st = src == null ? null : src.optJSONArray("tracksStorages");
            for (int k = 0; st != null && k < st.length(); k++) {
                JSONObject storage = st.optJSONObject(k);
                if (storage == null) continue;
                JSONObject tracks = storage.optJSONObject("tracks");
                for (Iterator<String> it = tracks == null ? null : tracks.keys(); it != null && it.hasNext(); ) {
                    String id = it.next();
                    JSONObject v = tracks.optJSONObject(id);
                    if (v != null && v.has("durationMs")) m.setDuration(id, v.optLong("durationMs"));
                }
                JSONArray ids = storage.optJSONArray("trackIds");
                for (int j = 0; ids != null && j < ids.length(); j++) {
                    JSONObject v = ids.optJSONObject(j);
                    if (v != null && v.has("durationMs")) m.setDuration(String.valueOf(v.opt("id")), v.optLong("durationMs"));
                }
            }
        }
        m.postProcess();
        return m;
    }

    private void setDuration(String id, long ms) {
        try {
            JSONObject t = tracks.get(id);
            if (t == null) tracks.put(id, t = new JSONObject());
            if (!t.has("durationMs")) t.put("durationMs", ms);
        } catch (Exception ignored) {
        }
    }

    private static void mergeFirst(Map<String, JSONObject> target, JSONObject src) {
        if (src == null) return;
        for (Iterator<String> it = src.keys(); it.hasNext(); ) {
            String k = it.next();
            JSONObject v = src.optJSONObject(k);
            if (v != null && !target.containsKey(k)) target.put(k, v);
        }
    }

    /** postProcessMeta из inject.js: исполнители удалённого альбома — самые частые у его треков;
     *  трек → альбом базы; треки альбома наследуют его обложку. */
    private void postProcess() {
        for (Map.Entry<String, JSONObject> e : albums.entrySet()) {
            JSONObject album = e.getValue();
            JSONArray vols = album.optJSONArray("volumes");
            if (vols == null) continue;
            JSONArray own = album.optJSONArray("artists");
            if (own == null || own.length() == 0) {
                Map<String, Integer> count = new HashMap<>();
                Map<String, JSONArray> byKey = new HashMap<>();
                forEachVolumeId(vols, id -> {
                    JSONObject t = tracks.get(id);
                    JSONArray as = t == null ? null : t.optJSONArray("artists");
                    if (as == null || as.length() == 0) return;
                    StringBuilder key = new StringBuilder();
                    for (int i = 0; i < as.length(); i++) {
                        JSONObject a = as.optJSONObject(i);
                        key.append(a == null ? "" : a.optString("id")).append(',');
                    }
                    count.merge(key.toString(), 1, Integer::sum);
                    byKey.put(key.toString(), as);
                });
                String best = null;
                for (Map.Entry<String, Integer> c : count.entrySet()) {
                    if (best == null || c.getValue() > count.get(best)) best = c.getKey();
                }
                if (best != null) trackArtistsOf.put(e.getKey(), byKey.get(best));
            }
            String albumId = e.getKey();
            String cover = album.optString("coverUri", "");
            forEachVolumeId(vols, id -> {
                if (!trackAlbums.containsKey(id)) trackAlbums.put(id, albumId);
                JSONObject t = tracks.get(id);
                if (!cover.isEmpty() && t != null && t.length() > 0 && !t.has("coverUri")) {
                    try {
                        t.put("coverUri", cover);
                    } catch (Exception ignored) {
                    }
                }
            });
        }
        buildInsertions();
    }

    /** Явные вставки из artistsInsertions и все треки/альбомы базы с исполнителями (как postProcessMeta) */
    private void buildInsertions() {
        for (Map.Entry<String, JSONObject> e : rawInsertions.entrySet()) {
            Insertions ins = insertions.computeIfAbsent(e.getKey(), k -> new Insertions());
            addAll(ins.tracks, e.getValue().optJSONArray("tracks"));
            addAll(ins.albums, e.getValue().optJSONArray("albums"));
        }
        for (int pass = 0; pass < 2; pass++) {
            Map<String, JSONObject> map = pass == 0 ? tracks : albums;
            for (Map.Entry<String, JSONObject> e : map.entrySet()) {
                JSONObject rec = e.getValue();
                JSONObject fc = rec.optJSONObject("__fckCensor");
                JSONArray as = rec.optJSONArray("artists");
                if ((as == null || as.length() == 0) && pass == 1) as = trackArtistsOf.get(e.getKey());
                if (as == null || as.length() == 0) continue;
                if (fc != null && fc.has("insertionIndex") && fc.isNull("insertionIndex")) continue;
                Integer index = fc != null && fc.opt("insertionIndex") instanceof Number ? fc.optInt("insertionIndex") : null;
                for (int i = 0; i < as.length(); i++) {
                    JSONObject a = as.optJSONObject(i);
                    if (a == null || !a.has("id")) continue;
                    Insertions ins = insertions.computeIfAbsent(String.valueOf(a.opt("id")), k -> new Insertions());
                    (pass == 0 ? ins.tracks : ins.albums).add(new Insertion(e.getKey(), index));
                }
            }
        }
        // повторы одного релиза у исполнителя — убираем (insertionsFor в inject.js)
        for (Insertions ins : insertions.values()) {
            dedupe(ins.tracks);
            dedupe(ins.albums);
        }
    }

    private static void addAll(java.util.List<Insertion> out, JSONArray list) {
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject x = list.optJSONObject(i);
            if (x == null || !x.has("releaseId")) continue;
            out.add(new Insertion(String.valueOf(x.opt("releaseId")), x.opt("index") instanceof Number ? x.optInt("index") : null));
        }
    }

    private static void dedupe(java.util.List<Insertion> list) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        list.removeIf(x -> !seen.add(x.releaseId));
    }

    private final Map<String, JSONObject> rawInsertions = new HashMap<>();

    /** Исполнители удалённого альбома, выведенные по его трекам (album.__fckCensor.trackArtists в inject.js) */
    final Map<String, JSONArray> trackArtistsOf = new HashMap<>();

    interface IdFn {
        void on(String id);
    }

    static void forEachVolumeId(JSONArray vols, IdFn fn) {
        for (int v = 0; v < vols.length(); v++) {
            JSONArray vol = vols.optJSONArray(v);
            for (int i = 0; vol != null && i < vol.length(); i++) {
                Object x = vol.opt(i);
                fn.on(x instanceof JSONObject ? String.valueOf(((JSONObject) x).opt("id")) : String.valueOf(x));
            }
        }
    }
}
