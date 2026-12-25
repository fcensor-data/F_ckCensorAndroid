package app.fckcensor.module;

import org.json.JSONArray;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Обработчики для 2026.12.3 #178gpr. Сетевой путь работает и без них. */
final class RestoredLikes {
    private static final Executor writer = Executors.newSingleThreadExecutor();

    static void install(ClassLoader loader) {
        try {
            CollectionSync.install(loader);
        } catch (Throwable t) {
            Log.e("лайки: адаптер синхронизации недоступен", t);
        }
        try {
            observe(loader);
        } catch (Throwable t) {
            Log.e("лайки: центр отметок недоступен", t);
        }
        try {
            FavouritePlaylist.install(loader);
        } catch (Throwable t) {
            Log.e("лайки: адаптер плейлиста недоступен", t);
        }
    }

    // При работе без сети команда может попасть в очередь задолго до запроса.
    private static void observe(ClassLoader loader) throws Exception {
        Class<?> centre = loader.loadClass("gn40");
        Class<?> state = loader.loadClass("mqk");
        Class<?> continuation = loader.loadClass("zs8");
        Class<?> id = loader.loadClass("ru.yandex.music.data.audio.CompositeTrackId");
        Class<?> track = loader.loadClass("ru.yandex.music.data.audio.Track");
        Method composite = track.getMethod("e");
        Method raw = id.getMethod("x");
        Method album = id.getMethod("M0");
        if (composite.getReturnType() != id || raw.getReturnType() != String.class
                || album.getReturnType() != String.class || !state.isEnum()) throw new NoSuchMethodException();

        Method byId = centre.getDeclaredMethod("j", id, state, long.class, continuation);
        Method byTrack = centre.getDeclaredMethod("k", track, state, long.class, continuation);
        Method init = centre.getDeclaredMethod("n", String.class, HashMap.class, continuation);
        Object liked = state.getField("a").get(null);
        if (!"LIKED".equals(((Enum<?>) liked).name())) return;
        XC_MethodHook watch = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    if (!state.isInstance(p.args[1]) || p.args[0] == null) return;
                    Object key = track.isInstance(p.args[0]) ? composite.invoke(p.args[0]) : p.args[0];
                    if (!id.isInstance(key)) return;
                    String value = (String) raw.invoke(key);
                    if (!JsonPatcher.isCustomId(value)) return;
                    String command = ((Enum<?>) p.args[1]).name();
                    if (!command.equals("LIKED") && !command.equals("NEUTRAL") && !command.equals("DISLIKED")) return;
                    String uid = Likes.account();
                    String albumId = (String) album.invoke(key);
                    if (!uid.isEmpty()) writer.execute(() -> {
                        try {
                            Likes.nativeAction(uid, value, albumId, command.equals("LIKED"));
                        } catch (Exception e) {
                            Log.e("лайки: не удалось сохранить отметку", e);
                        }
                    });
                } catch (Exception e) {
                    Log.i("лайки: не удалось прочитать изменение");
                }
            }
        };
        XposedBridge.hookMethod(byId, watch);
        XposedBridge.hookMethod(byTrack, watch);
        XposedBridge.hookMethod(init, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (!Likes.account().equals(p.args[0]) || !(p.args[1] instanceof HashMap)) return;
                JSONArray extra = Likes.snapshot((String) p.args[0]);
                // gn40.d использует ту же карту после применения отложенных команд.
                @SuppressWarnings("unchecked")
                Map<Object, Object> map = (Map<Object, Object>) p.args[1];
                for (int i = 0; i < extra.length(); i++) {
                    map.putIfAbsent(extra.optJSONObject(i).optString("id"), liked);
                }
            }
        });
    }
}
