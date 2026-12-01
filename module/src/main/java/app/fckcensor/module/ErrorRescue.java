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
                    if (url == null || !url.contains("file-info")) return;
                    String trackId = Hook.trackIdOf(url);
                    if (ReplacementList.urlFor(trackId) == null) return;
                    p.args[code] = 200;
                    pending.set(trackId);
                    Log.i("трек " + trackId + ": сервер не отдал звук (" + status + ") — отвечаю сам");
                }
            });
            hooked++;
        }
        Log.i("ошибки get-file-info: перехват стоит (" + hooked + ")");
    }

    /** Готовый ответ get-file-info для трека, отмеченного в этом потоке, или null. */
    static String body() {
        String trackId = pending.get();
        if (trackId == null) return null;
        pending.remove();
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
