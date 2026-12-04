package app.fckcensor.module;

import java.lang.reflect.Constructor;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * Падение ЯМ «UNIQUE constraint failed: tracks_cache.track_id, quality, storage».
 *
 * Перед воспроизведением ЯМ берёт из tracks_cache лучшую строку трека (любого качества). Если её
 * файл потерян или битый, ЯМ удаляет эту строку и заново спрашивает звук, а новую вставляет
 * INSERT OR ABORT с ключом из запроса (другое качество или хранилище). Если строка с таким ключом
 * уже есть, вставка падает, и с ней вся ЯМ. Подменённые треки доводят до этого чаще: их кэш-файл
 * ЯМ нередко считает неполным.
 *
 * ЯМ и так собиралась заменить запись свежей, поэтому делаем вставку INSERT OR REPLACE.
 * Перехватываем SQLiteProgram из io.requery: эти классы ЯМ не обфусцирует, и перехват не
 * зависит от версии.
 */
final class CacheInsertFix {
    private static final String FROM = "INSERT OR ABORT INTO `tracks_cache`";
    private static final String TO = "INSERT OR REPLACE INTO `tracks_cache`";
    private static boolean logged;

    private CacheInsertFix() {}

    static void install(ClassLoader cl) {
        Class<?> program = XposedHelpers.findClassIfExists("io.requery.android.database.sqlite.SQLiteProgram", cl);
        if (program == null) {
            Log.i("кэш звука: SQLiteProgram не нашёлся — вставку не правлю");
            return;
        }
        int hooked = 0;
        for (Constructor<?> c : program.getDeclaredConstructors()) {
            Class<?>[] ps = c.getParameterTypes();
            int sqlAt = -1;
            for (int i = 0; i < ps.length; i++) if (ps[i] == String.class) { sqlAt = i; break; }
            if (sqlAt < 0) continue;
            final int at = sqlAt;
            XposedBridge.hookMethod(c, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam p) {
                    Object sql = p.args[at];
                    if (!(sql instanceof String) || !((String) sql).startsWith(FROM)) return;
                    p.args[at] = TO + ((String) sql).substring(FROM.length());
                    if (!logged) {
                        logged = true;
                        Log.i("кэш звука: вставка в tracks_cache — с заменой (INSERT OR REPLACE)");
                    }
                }
            });
            hooked++;
        }
        Log.i("кэш звука: перехват вставки стоит (" + hooked + ")");
    }
}
