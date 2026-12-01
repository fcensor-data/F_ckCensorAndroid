package app.fckcensor.module;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Удалённый в ЯМ трек: на get-file-info сервер отвечает ошибкой (no-rights), Retrofit тело
 * не разбирает — подменять нечего, и плеер пропускает трек. Программа для ПК в таком случае
 * собирает ответ сама; здесь — так:
 *
 * 1) ответ OkHttp (его класс — первый параметр конструктора retrofit2.Response, имя обфусцировано)
 *    создаётся с кодом ошибки для get-file-info трека из списка замен — меняем код на 200 и
 *    запоминаем трек для этого потока;
 * 2) Retrofit в том же потоке разбирает тело через Gson — JsonHook отдаёт вместо тела ошибки
 *    готовый ответ с адресом замены (body()).
 */
final class ErrorRescue {
    private static final ThreadLocal<String> pending = new ThreadLocal<>();
    /** Адрес последнего ответа API в этом потоке — по нему JsonHook знает, что за ответ разбирается */
    static final ThreadLocal<String> lastUrl = new ThreadLocal<>();

    private ErrorRescue() {}

    static void install(ClassLoader cl) {
        Class<?> retrofitResponse = XposedHelpers.findClass("retrofit2.Response", cl);
        Class<?> okResponse = null;
        for (Constructor<?> c : retrofitResponse.getDeclaredConstructors()) {
            if (c.getParameterTypes().length == 3) okResponse = c.getParameterTypes()[0];
        }
        if (okResponse == null) throw new IllegalStateException("не нашёлся класс ответа OkHttp");
        int hooked = 0;
        for (Constructor<?> c : okResponse.getDeclaredConstructors()) {
            Class<?>[] ps = c.getParameterTypes();
            int codeAt = -1;
            for (int i = 0; i < ps.length; i++) if (ps[i] == int.class) { codeAt = i; break; }
            if (codeAt < 0) continue;
            final int code = codeAt;
            XposedBridge.hookMethod(c, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    int status = (Integer) p.args[code];
                    Object request = null;
                    String reqUrl = null;
                    for (Object a : p.args) {
                        String s = a == null || a instanceof String || a instanceof Number ? "" : String.valueOf(a);
                        if (s.startsWith("Request{") && s.contains("url=")) {
                            String u = s.substring(s.indexOf("url=") + 4);
                            int end = u.indexOf(',');
                            reqUrl = end > 0 ? u.substring(0, end) : u;
                            lastUrl.set(reqUrl);
                            request = a;
                            break;
                        }
                    }
                    // лайки своих треков — запоминаем всегда, а ошибку сервера заменяем успехом
                    if (reqUrl != null && reqUrl.contains("/likes/tracks/")) {
                        try {
                            String body = Likes.onRequest(reqUrl, request, status);
                            if (body != null) {
                                p.args[code] = 200;
                                pending.set(body);
                                return;
                            }
                        } catch (Throwable t) {
                            Log.e("лайки", t);
                        }
                    }
                    if (Hook.DEBUG) {
                        for (Object a : p.args) {
                            String s = a == null || a instanceof String || a instanceof Number ? "" : String.valueOf(a);
                            if (s.contains("url=") && s.contains("yandex.net")) {
                                Log.i("[debug] " + status + " " + s.replaceAll(".*url=", "").replaceAll("[,}].*", ""));
                                break;
                            }
                        }
                    }
                    if (status >= 200 && status < 300) return;
                    // запрос — тот параметр, что печатает свой адрес: Request{method=GET, url=…}
                    String url = null;
                    for (Object a : p.args) {
                        if (a == null || a instanceof String || a instanceof Number) continue;
                        String s = String.valueOf(a);
                        if (s.contains("url=")) {
                            url = s;
                            break;
                        }
                    }
                    if (url == null) return;
                    String body = rescueBody(url, status);
                    if (body == null) return;
                    p.args[code] = 200;
                    pending.set(body);
                }
            });
            hooked++;
        }
        Log.i("ошибки get-file-info: перехват стоит (" + hooked + ")");
    }

    /** Тело вместо ошибки для ответа, отмеченного в этом потоке, или null. */
    static String body() {
        String b = pending.get();
        if (b != null) pending.remove();
        return b;
    }

    /** Что ответить вместо ошибки сервера, или null — оставить ошибку */
    private static String rescueBody(String url, int status) {
        if (url.contains("file-info")) {
            String trackId = Hook.trackIdOf(url);
            if (ReplacementList.urlFor(trackId) == null) return null;
            Log.i("трек " + trackId + ": сервер не отдал звук (" + status + ") — отвечаю сам");
            return fileInfo(trackId);
        }
        return emptyFor(url);
    }

    /** Пустой ответ для профиля исполнителя со вставками из базы (вставки добавит JsonPatcher), или null */
    static String emptyFor(String url) {
        // адрес бывает строкой запроса OkHttp: Request{method=GET, url=…, headers=[…]}
        String path = ArtistPatcher.pathOf(url == null ? null : url.replaceAll(".*url=", "").replaceAll("[,}].*", ""));
        if (path != null && path.matches("artists/[0-9]+/(tracks|blocks/artist-albums|direct-albums|safe-direct-albums)")) {
            Meta.Insertions ins = Meta.get().insertionsOf(path.split("/")[1]);
            if (path.endsWith("tracks") && !ins.tracks.isEmpty()) return "{\"pager\":{\"page\":0,\"perPage\":0,\"total\":0},\"tracks\":[]}";
            if (path.endsWith("artist-albums") && !ins.albums.isEmpty()) return "{\"items\":[]}";
            if (path.endsWith("direct-albums") && !ins.albums.isEmpty()) return "{\"albums\":[],\"pager\":{\"page\":0,\"perPage\":20,\"total\":0}}";
        }
        return null;
    }

    private static String fileInfo(String trackId) {
        String url = ReplacementList.urlFor(trackId);
        if (url == null) return null;
        try {
            JSONObject info = new JSONObject()
                    .put("trackId", trackId).put("realId", trackId)
                    .put("quality", "nq").put("codec", "mp3").put("bitrate", 320)
                    .put("transport", "encraw").put("key", Hook.MAGIC_KEY)
                    .put("url", url).put("urls", new JSONArray().put(url)).put("gain", false);
            // get-file-info отдаёт { result: { downloadInfo } }, resources/v2/file-info — сами поля без
            // обёртки: кладём во все места, лишнее Gson пропустит
            JSONObject out = new JSONObject(info.toString());
            return out
                    .put("invocationInfo", new JSONObject().put("hostname", "fkc").put("req-id", "fkc").put("exec-duration-millis", 0))
                    .put("result", new JSONObject().put("downloadInfo", info).put("fileInfo", info))
                    .put("downloadInfo", info)
                    .put("fileInfo", info)
                    .toString();
        } catch (Exception e) {
            return null;
        }
    }
}
