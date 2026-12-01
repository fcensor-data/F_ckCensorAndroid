package app.fckcensor.module;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Constructor;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Ответы API до разбора: ЯМ читает JSON библиотекой Gson, и её классы не обфусцированы.
 * Конвертер Retrofit создаёт com.google.gson.stream.JsonReader прямо из потока ответа — перехватываем
 * этот конструктор, читаем JSON целиком, правим (JsonPatcher) и отдаём Gson уже исправленный текст.
 *
 * Строки (StringReader) не трогаем: так ЯМ разбирает свои настройки и сообщения, а не ответы сервера.
 * Ответ больше LIMIT символов отдаём как есть, ничего не потеряв (прочитанное начало + остаток потока).
 */
final class JsonHook {
    private static final int LIMIT = 8 * 1024 * 1024;

    private JsonHook() {}

    static void install(ClassLoader cl) {
        Class<?> jr = XposedHelpers.findClass("com.google.gson.stream.JsonReader", cl);
        Constructor<?> c = XposedHelpers.findConstructorExact(jr, Reader.class);
        XposedBridge.hookMethod(c, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                Reader in = (Reader) p.args[0];
                if (in == null || in instanceof StringReader) return;
                // ошибка get-file-info удалённого трека, превращённая в успех: тело — своё
                String rescued = ErrorRescue.body();
                if (rescued != null) {
                    try {
                        in.close();
                    } catch (IOException ignored) {
                    }
                    p.args[0] = new StringReader(rescued);
                    if (Hook.DEBUG) Log.i("[debug] тело ответа заменено: " + rescued.length() + " символов "
                            + android.util.Log.getStackTraceString(new Throwable()));
                    return;
                }
                StringBuilder sb = new StringBuilder();
                try {
                    char[] buf = new char[16 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        sb.append(buf, 0, n);
                        if (sb.length() > LIMIT) {
                            p.args[0] = new Prefixed(sb.toString(), in);
                            return;
                        }
                    }
                } catch (IOException e) {
                    // ошибку чтения отдадим Gson'у в том же месте: прочитанное + повтор ошибки
                    p.args[0] = new Prefixed(sb.toString(), new Failing(e));
                    return;
                }
                String body = sb.toString();
                if (Hook.DEBUG && body.contains("codec")) {
                    Log.i("[debug] ответ file-info: " + body.substring(0, Math.min(body.length(), 900)));
                }
                String out = null;
                if (JsonPatcher.interesting(body)) {
                    try {
                        out = JsonPatcher.patch(body);
                    } catch (Throwable t) {
                        Log.e("ответ не подменён", t);
                    }
                }
                p.args[0] = new StringReader(out != null ? out : body);
            }
        });
        Log.i("ответы API: перехват стоит");
    }

    /** Сначала уже прочитанный текст, потом остаток исходного потока */
    private static final class Prefixed extends Reader {
        private final String head;
        private final Reader rest;
        private int pos;

        Prefixed(String head, Reader rest) {
            this.head = head;
            this.rest = rest;
        }

        @Override
        public int read(char[] cbuf, int off, int len) throws IOException {
            if (pos < head.length()) {
                int n = Math.min(len, head.length() - pos);
                head.getChars(pos, pos + n, cbuf, off);
                pos += n;
                return n;
            }
            return rest.read(cbuf, off, len);
        }

        @Override
        public void close() throws IOException {
            rest.close();
        }
    }

    private static final class Failing extends Reader {
        private final IOException e;

        Failing(IOException e) {
            this.e = e;
        }

        @Override
        public int read(char[] cbuf, int off, int len) throws IOException {
            throw e;
        }

        @Override
        public void close() {
        }
    }
}
