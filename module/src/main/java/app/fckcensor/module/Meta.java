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
        }
        m.postProcess();
        return m;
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
    }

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
