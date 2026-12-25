package app.fckcensor.module;

import android.os.Parcel;
import android.os.Parcelable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Если синхронизация не вернула сами треки, дополняем модель «Мне нравится» перед nkt.f.
 * Исходная модель, навигация, база и обработчики нажатий остаются у Музыки. */
final class FavouritePlaylist {
    private static final String PLAYLIST = "ru.yandex.music.data.playlist.";
    private static final String AUDIO = "ru.yandex.music.data.audio.";

    private static Field field(Class<?> owner, String name) throws Exception {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Object copy(Parcelable header, Parcelable.Creator<?> creator) {
        Parcel parcel = Parcel.obtain();
        try {
            header.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            return creator.createFromParcel(parcel);
        } finally {
            parcel.recycle();
        }
    }

    static void install(ClassLoader loader) throws Exception {
        Class<?> full = loader.loadClass("zdt");
        Class<?> header = loader.loadClass(PLAYLIST + "PlaylistHeader");
        Class<?> track = loader.loadClass(AUDIO + "Track");
        Method favourite = header.getMethod("e");
        Method playlistId = header.getMethod("O");
        Method key = loader.loadClass(PLAYLIST + "PlaylistId").getMethod("d");
        Field head = field(full, "a"), rows = field(full, "b"), similar = field(full, "c");
        Field vibe = field(full, "d"), actions = field(full, "e"), count = field(header, "g");
        Constructor<?> model = full.getDeclaredConstructor(header, List.class, List.class,
                loader.loadClass(AUDIO + "VibeButtonInfo"), loader.loadClass(AUDIO + "ActionInfo"));
        model.setAccessible(true);
        Parcelable.Creator<?> creator = (Parcelable.Creator<?>) header.getField("CREATOR").get(null);
        Class<?> dto = loader.loadClass("com.yandex.music.shared.dto.track.TrackDto");
        Class<?> gson = loader.loadClass("com.google.gson.Gson");
        Object reader = gson.getConstructor().newInstance();
        Method parse;
        try {
            parse = gson.getMethod("e", String.class, Type.class);
        } catch (NoSuchMethodException plain) {
            parse = gson.getMethod("fromJson", String.class, Type.class);
        }
        Method decode = parse;
        Method map = loader.loadClass("ej40").getDeclaredMethod("a", dto);
        Method composite = track.getMethod("e");
        Method raw = loader.loadClass(AUDIO + "CompositeTrackId").getMethod("x");
        Method present = loader.loadClass("nkt").getDeclaredMethod("f", full);
        if (map.getReturnType() != track || present.getReturnType() != loader.loadClass("ckt")
                || count.getType() != int.class || !Modifier.isStatic(map.getModifiers())
                || !Modifier.isStatic(present.getModifiers())) throw new NoSuchMethodException();
        map.setAccessible(true);
        present.setAccessible(true);

        XposedBridge.hookMethod(present, new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    Object data = p.args[0];
                    String uid = Likes.account();
                    if (data == null || uid.isEmpty()) return;
                    Object old = head.get(data);
                    if (old == null || !Boolean.TRUE.equals(favourite.invoke(old))
                            || !(uid + ":3").equals(key.invoke(playlistId.invoke(old)))) return;
                    JSONArray likes = Likes.snapshot(uid);
                    if (likes.length() == 0 || !(rows.get(data) instanceof List<?> original)) return;
                    Set<String> seen = new HashSet<>();
                    for (Object item : original) seen.add((String) raw.invoke(composite.invoke(item)));
                    List<Object> combined = new ArrayList<>();
                    Meta meta = Meta.get();
                    for (int i = 0; i < likes.length(); i++) {
                        String id = likes.getJSONObject(i).getString("id");
                        if (!seen.add(id) || !meta.tracks.containsKey(id)) continue;
                        try {
                            JSONObject json = JsonPatcher.customTrackDto(id, meta);
                            if (json == null) continue;
                            Object item = map.invoke(null, decode.invoke(reader, json.toString(), dto));
                            if (track.isInstance(item) && id.equals(raw.invoke(composite.invoke(item)))) combined.add(item);
                        } catch (Exception bad) {
                            Log.i("лайки: пропущен несовместимый трек");
                        }
                    }
                    if (combined.isEmpty() || !uid.equals(Likes.account())) return;
                    Object updated = copy((Parcelable) old, creator);
                    if (updated == old) return;
                    count.setInt(updated, Math.addExact(count.getInt(old), combined.size()));
                    combined.addAll(original);
                    p.args[0] = model.newInstance(updated, combined, similar.get(data), vibe.get(data), actions.get(data));
                } catch (Exception e) {
                    Log.e("лайки: оставлена исходная модель плейлиста", e);
                }
            }
        });
    }
}
