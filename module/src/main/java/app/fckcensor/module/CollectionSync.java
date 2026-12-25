package app.fckcensor.module;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.util.Arrays;

import org.json.JSONObject;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Для больших ответов, которые JsonHook пропускает по размеру.
 * Изменяем только liked, не затрагивая запрос и ревизию коллекции. */
final class CollectionSync {
    private static Method method(Class<?> owner, boolean isStatic, Class<?> result, Class<?>... args)
            throws ReflectiveOperationException {
        Method unique = null;
        for (Method m : owner.getDeclaredMethods()) {
            if (Modifier.isStatic(m.getModifiers()) != isStatic || m.getReturnType() != result
                    || !Arrays.equals(m.getParameterTypes(), args)) continue;
            if (unique != null) throw new NoSuchMethodException("Ambiguous DTO adapter");
            unique = m;
        }
        if (unique == null) throw new NoSuchMethodException("Missing DTO adapter");
        unique.setAccessible(true);
        return unique;
    }

    // У get и remove совпадают сигнатуры. Проверяем повторное чтение на своём объекте.
    private static Method getter(Class<?> obj, Class<?> elem, Method parse, Method put) throws Exception {
        Method get;
        try { get = obj.getDeclaredMethod("get", String.class); }
        catch (NoSuchMethodException obfuscated) { get = method(obj, false, elem, String.class); }
        Object sample = parse.invoke(null, "{}");
        Object value = parse.invoke(null, "[]");
        put.invoke(sample, "test", value);
        if (get.invoke(sample, "test") != value || get.invoke(sample, "test") != value)
            throw new NoSuchMethodException("Unsupported Gson accessor");
        return get;
    }

    static void install(ClassLoader cl) throws Exception {
        Class<?> adapter = cl.loadClass("com.yandex.music.shared.phonoteka.synchronization.data.model."
                + "SyncResponseBlockListDto$SyncResponseBlockListDtoJsonAdapter");
        Class<?> elem = cl.loadClass("com.google.gson.JsonElement");
        Class<?> obj = cl.loadClass("com.google.gson.JsonObject");
        Class<?> arr = cl.loadClass("com.google.gson.JsonArray");
        Method deserialize = method(adapter, false, Object.class, elem, Type.class,
                cl.loadClass("com.google.gson.JsonDeserializationContext"));
        Method put = method(obj, false, void.class, String.class, elem);
        Method parse = method(cl.loadClass("com.google.gson.JsonParser"), true, elem, String.class);

        Method get = getter(obj, elem, parse, put);
        XposedBridge.hookMethod(deserialize, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                try {
                    if (!obj.isInstance(p.args[0]) || Likes.account().isEmpty()) return;
                    Object block = get.invoke(p.args[0], "likedTracks");
                    if (!obj.isInstance(block)) return;
                    Object data = get.invoke(block, "values");
                    if (!obj.isInstance(data) || !arr.isInstance(get.invoke(data, "liked"))) return;
                    JSONObject tracks = new JSONObject(block.toString());
                    JSONObject response = new JSONObject().put("values", new JSONObject().put("likedTracks", tracks));
                    if (!Likes.mergeSync(response)) return;
                    Object result = parse.invoke(null, tracks.getJSONObject("values").getJSONArray("liked").toString());
                    if (arr.isInstance(result)) put.invoke(data, "liked", result);
                } catch (Exception e) {
                    Log.i("Сохранён исходный ответ коллекции");
                }
            }
        });
    }
}
