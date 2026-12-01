package app.fckcensor.module;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Подмена источника звука в разобранном ответе get-file-info — без имён классов.
 *
 * Классы ответа ЯМ обфусцирует, и в каждой версии они называются по-разному (GetFileInfoDto,
 * потом kqm/iqm, z2e…). Устройство же одно: объект «информация о файле» с полями
 * quality, codec, bitrate, (transport), key (32 символа), url, gain, urls. Его и ищем в теле
 * ответа по признакам: есть поле-список адресов http(s) и строка-кодек. Найденные поля
 * переписываем на месте: адреса → замена, кодек → mp3, ключ → ключ подмены, битрейт → 320.
 */
final class FileInfoPatcher {
    static final Set<String> CODECS = new HashSet<>(Arrays.asList(
            "mp3", "aac", "he-aac", "flac", "aac-mp4", "he-aac-mp4", "flac-mp4", "opus", "ogg"));

    private FileInfoPatcher() {}

    /** Переписать все найденные «информации о файле» в теле ответа. Возвращает их число. */
    static int patch(Object body, String url) {
        List<Object> found = new ArrayList<>();
        find(body, 0, found, new IdentityHashMap<>());
        int n = 0;
        for (Object info : found) if (rewrite(info, url)) n++;
        return n;
    }

    private static void find(Object o, int depth, List<Object> out, Map<Object, Boolean> seen) {
        if (o == null || depth > 4 || seen.put(o, Boolean.TRUE) != null) return;
        Class<?> c = o.getClass();
        if (c.isPrimitive() || c.isArray() || o instanceof String || o instanceof Number || o instanceof Boolean) return;
        String cn = c.getName();
        if (cn.startsWith("java.") || cn.startsWith("android.") || cn.startsWith("kotlin.")) {
            // список объектов (пакетный ответ) — смотрим элементы
            if (o instanceof List) for (Object x : (List<?>) o) find(x, depth + 1, out, seen);
            return;
        }
        if (looksLikeFileInfo(o)) {
            out.add(o);
            return;
        }
        for (Field f : fields(c)) {
            try {
                find(f.get(o), depth + 1, out, seen);
            } catch (Throwable ignored) {
            }
        }
    }

    /** Есть список адресов http(s) и строка-кодек — это «информация о файле». */
    static boolean looksLikeFileInfo(Object o) {
        boolean urls = false, codec = false;
        for (Field f : fields(o.getClass())) {
            try {
                Object v = f.get(o);
                if (v instanceof List && isUrlList((List<?>) v)) urls = true;
                else if (v instanceof String && CODECS.contains(v)) codec = true;
            } catch (Throwable ignored) {
            }
        }
        return urls && codec;
    }

    private static boolean isUrlList(List<?> l) {
        if (l.isEmpty()) return false;
        for (Object x : l) if (!(x instanceof String) || !((String) x).startsWith("http")) return false;
        return true;
    }

    private static boolean rewrite(Object info, String url) {
        boolean urlDone = false;
        for (Field f : fields(info.getClass())) {
            try {
                Object v = f.get(info);
                Class<?> t = f.getType();
                if (v instanceof List && isUrlList((List<?>) v)) {
                    f.set(info, new ArrayList<>(Collections.singletonList(url)));
                    urlDone = true;
                } else if (v instanceof String) {
                    String s = (String) v;
                    if (s.startsWith("http")) f.set(info, url);
                    else if (CODECS.contains(s)) f.set(info, "mp3");
                    // ключ: 32 hex-символа, а у незашифрованного ответа — пустая строка
                    else if (s.isEmpty() || (s.length() == 32 && s.matches("[0-9a-fA-F]+"))) f.set(info, Hook.MAGIC_KEY);
                } else if (v instanceof Integer && t == Integer.class && isBitrate((Integer) v)) {
                    f.set(info, 320);
                }
            } catch (Throwable t) {
                Log.e("не получилось переписать поле " + f.getName(), t);
            }
        }
        return urlDone;
    }

    private static boolean isBitrate(int v) {
        return v == 64 || v == 128 || v == 192 || v == 256 || v == 320 || v == 0;
    }

    private static List<Field> fields(Class<?> c) {
        List<Field> out = new ArrayList<>();
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    out.add(f);
                } catch (Throwable ignored) {
                }
            }
        }
        return out;
    }
}
