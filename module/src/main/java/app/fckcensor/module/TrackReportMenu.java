package app.fckcensor.module;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

final class TrackReportMenu {
    private static final Pattern TRACK_ID = Pattern.compile("^Track(?:\\{id='|\\(id=)([1-9]\\d{0,17})(?:'|,|\\))");
    private static final String ENDPOINT = "https://mrqlfhiqjinueibsxnof.supabase.co/rest/v1/reports";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static Selection pending;
    private static final int REPORT_LABEL = 0x7efff00c;

    private static final class Selection {
        final Activity activity;
        final String id;
        final long created = SystemClock.uptimeMillis();
        Dialog dialog;

        Selection(Activity activity, String id) {
            this.activity = activity;
            this.id = id;
        }
    }

    static void start(Application app, ClassLoader loader) {
        new Thread(() -> {
            try {
                Method entry = findEntry(app.getApplicationInfo().sourceDir, loader);
                if (entry == null) {
                    Log.i("меню жалоб: сигнатура меню трека не найдена однозначно");
                    return;
                }
                Class<?> trackType = entry.getParameterTypes()[0];
                Method row = findRow(app.getApplicationInfo().sourceDir, loader);
                int anchor = app.getResources().getIdentifier("menu_element_play_next", "string", app.getPackageName());
                if (row == null || anchor == 0) {
                    Log.i("меню жалоб: штатная строка меню не найдена однозначно");
                    return;
                }
                installNativeRow(app, row, anchor);
                XposedBridge.hookMethod(Dialog.class.getMethod("show"), new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (Looper.myLooper() != Looper.getMainLooper()) return;
                        Dialog dialog = (Dialog) param.thisObject;
                        Selection selection = pending;
                        if (selection == null || selection.dialog != null
                                || SystemClock.uptimeMillis() - selection.created > 1500) return;
                        Activity owner = activityOf(dialog.getContext());
                        if (owner == null) owner = dialog.getOwnerActivity();
                        if (selection.activity == owner) selection.dialog = dialog;
                    }
                });
                XposedBridge.hookMethod(Dialog.class.getMethod("dismiss"), new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (Looper.myLooper() == Looper.getMainLooper() && pending != null
                                && pending.dialog == param.thisObject) pending = null;
                    }
                });
                XposedBridge.hookMethod(entry, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (Looper.myLooper() != Looper.getMainLooper()) return;
                        pending = null;
                        Object track = null;
                        Activity activity = null;
                        for (Object arg : param.args) {
                            if (arg instanceof Context) activity = activityOf((Context) arg);
                            if (trackType.isInstance(arg)) track = arg;
                        }
                        if (track == null || activity == null) return;
                        Matcher match = TRACK_ID.matcher(track.toString());
                        if (match.find()) pending = new Selection(activity, match.group(1));
                    }
                });
                Log.i("меню жалоб: подключено к " + entry.getDeclaringClass().getName() + "." + entry.getName());
            } catch (Throwable error) {
                Log.e("меню жалоб не подключилось", error);
            }
        }, "fkc-report-menu").start();
    }

    private static Activity activityOf(Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) break;
            context = base;
        }
        return null;
    }

    private static void installNativeRow(Application app, Method row, int anchor) throws Exception {
        Class<?> actionType = row.getParameterTypes()[0];
        Class<?> clickType = row.getParameterTypes()[1];
        Method getText = actionType.getMethod("getText");
        getText.setAccessible(true);
        int icon = app.getResources().getIdentifier("ic_complain_24", "drawable", app.getPackageName());
        Class<?> unitType = Class.forName("kotlin.Unit", true, clickType.getClassLoader());
        Object unit = java.util.Arrays.stream(unitType.getDeclaredFields())
                .filter(f -> Modifier.isStatic(f.getModifiers()) && f.getType() == unitType)
                .findFirst().orElseThrow().get(null);
        XC_MethodHook label = new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Integer.valueOf(REPORT_LABEL).equals(param.args[0])) {
                    param.setResult("Сообщить о цензуре");
                }
            }
        };
        XposedBridge.hookMethod(android.content.res.Resources.class.getMethod("getText", int.class), label);
        XposedBridge.hookMethod(android.content.res.Resources.class.getMethod("getString", int.class), label);
        XposedBridge.hookMethod(row, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                Selection selection = pending;
                if (Looper.myLooper() != Looper.getMainLooper() || selection == null || param.hasThrowable()
                        || (selection.dialog == null && SystemClock.uptimeMillis() - selection.created > 1500)) return;
                try {
                    Object original = param.args[0];
                    if (!Integer.valueOf(anchor).equals(getText.invoke(original))) return;
                    Object action = Proxy.newProxyInstance(actionType.getClassLoader(), new Class<?>[]{actionType},
                            (proxy, method, args) -> {
                                switch (method.getName()) {
                                    case "getText": return REPORT_LABEL;
                                    case "equals": return proxy == args[0];
                                    case "hashCode": return System.identityHashCode(proxy);
                                    case "toString": return "FkcReportAction";
                                    default:
                                        if (method.getParameterCount() == 0 && method.getReturnType() == int.class && icon != 0) {
                                            return icon;
                                        }
                                        if (method.getParameterCount() == 0 && method.getReturnType() == String.class) {
                                            return "fkc_report";
                                        }
                                        method.setAccessible(true);
                                        return method.invoke(original, args);
                                }
                            });
                    Object click = Proxy.newProxyInstance(clickType.getClassLoader(), new Class<?>[]{clickType},
                            (proxy, method, args) -> {
                                switch (method.getName()) {
                                    case "invoke":
                                        MAIN.post(() -> {
                                            if (selection.dialog != null) selection.dialog.dismiss();
                                            confirm(selection);
                                        });
                                        return unit;
                                    case "equals": return proxy == args[0];
                                    case "hashCode": return System.identityHashCode(proxy);
                                    default: return "FkcReportClick";
                                }
                            });
                    Object[] values = param.args.clone();
                    values[0] = action;
                    values[1] = click;
                    values[6] = 0;
                    XposedBridge.invokeOriginalMethod(row, null, values);
                } catch (Throwable error) {
                    Log.e("не удалось отрисовать пункт жалобы", error);
                }
            }
        });
    }

    private static void confirm(Selection selection) {
        Activity activity = selection.activity;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        String replacement = ReplacementList.urlFor(selection.id);
        boolean wrong = replacement != null;
        SharedPreferences prefs = activity.getSharedPreferences("fkc_reports", Context.MODE_PRIVATE);
        String reportKey = (wrong ? "wrong:" : "track:") + selection.id;
        String revision = wrong ? UUID.nameUUIDFromBytes(replacement.getBytes(StandardCharsets.UTF_8)).toString() : "original";
        if (revision.equals(prefs.getString(reportKey, ""))) {
            Toast.makeText(activity, "Жалоба уже отправлена", Toast.LENGTH_SHORT).show();
            return;
        }
        ReportDialog.show(activity, wrong ? "В замене цензура" : "Сообщить о цензуре",
                text -> new Thread(() -> send(selection, prefs, reportKey, revision, wrong, text), "fkc-report").start());
    }

    private static synchronized void send(Selection selection, SharedPreferences prefs, String key,
                                          String revision, boolean wrong, String comment) {
        if (revision.equals(prefs.getString(key, ""))) return;
        HttpURLConnection conn = null;
        boolean sent = false;
        try {
            String clientId = prefs.getString("client_id", "");
            if (clientId.isEmpty()) {
                clientId = UUID.randomUUID().toString();
                prefs.edit().putString("client_id", clientId).apply();
            }
            JSONObject report = new JSONObject().put("track_id", Long.parseLong(selection.id))
                    .put("type", "track").put("replaced", false).put("client_id", clientId);
            if (wrong) report.put("wrong", true);
            if (!comment.isEmpty()) report.put("comment", comment);
            byte[] data = report.toString().getBytes(StandardCharsets.UTF_8);
            conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("apikey", Metrics.KEY);
            conn.setRequestProperty("Authorization", "Bearer " + Metrics.KEY);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Prefer", "return=minimal");
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(data.length);
            try (java.io.OutputStream stream = conn.getOutputStream()) {
                stream.write(data);
            }
            int status = conn.getResponseCode();
            sent = (status >= 200 && status < 300) || status == 409;
            if (sent) prefs.edit().putString(key, revision).apply();
            else Log.i("меню жалоб: сервер ответил HTTP " + status);
        } catch (Exception error) {
            Log.e("не удалось отправить жалобу", error);
        } finally {
            if (conn != null) conn.disconnect();
        }
        String message = sent ? "Жалоба отправлена" : "Не удалось отправить жалобу";
        MAIN.post(() -> Toast.makeText(selection.activity, message, Toast.LENGTH_SHORT).show());
    }

    private static Set<String> findOwners(String apk, boolean forRow) throws Exception {
        Set<String> owners = new LinkedHashSet<>();
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry origin = zip.getEntry("assets/lspatch/origin.apk");
            if (origin != null) {
                try (ZipInputStream nested = new ZipInputStream(zip.getInputStream(origin))) {
                    ZipEntry entry;
                    while ((entry = nested.getNextEntry()) != null) {
                        if (isDex(entry.getName())) readOwners(nested, owners, forRow);
                    }
                }
            } else {
                for (ZipEntry entry : java.util.Collections.list(zip.entries())) {
                    if (!isDex(entry.getName())) continue;
                    try (InputStream input = zip.getInputStream(entry)) {
                        readOwners(input, owners, forRow);
                    }
                }
            }
        }
        return owners;
    }

    private static Method findRow(String apk, ClassLoader loader) throws Exception {
        Method found = null;
        for (String name : findOwners(apk, true)) {
            for (Method method : Class.forName(name, false, loader).getDeclaredMethods()) {
                Class<?>[] params = method.getParameterTypes();
                if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class
                        || params.length != 8 || !params[0].isInterface()
                        || !params[1].getName().equals("kotlin.jvm.functions.Function0")
                        || params[3] != String.class || params[4] != String.class
                        || params[6] != int.class || params[7] != int.class) continue;
                try {
                    if (params[0].getMethod("getText").getReturnType() != int.class) continue;
                } catch (NoSuchMethodException ignored) {
                    continue;
                }
                if (found != null) return null;
                found = method;
            }
        }
        return found;
    }

    private static Method findEntry(String apk, ClassLoader loader) throws Exception {
        Method found = null;
        for (String name : findOwners(apk, false)) {
            Class<?> owner = Class.forName(name, false, loader);
            for (Method method : owner.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class) continue;
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 12 || params[0].isPrimitive() || params[1].isPrimitive()
                        || params[4] != Context.class || !params[5].getName().startsWith("androidx.fragment.app.")
                        || !params[7].getName().equals("ru.yandex.music.common.media.context.PlaybackScope")
                        || params[11] != int.class) continue;
                if (found != null) return null;
                found = method;
            }
        }
        return found;
    }

    private static boolean isDex(String name) {
        return name.matches("classes[0-9]*\\.dex");
    }

    // Ищем владельцев методов по ссылкам на типы параметров, чтобы не загружать все классы ЯМ.
    private static void readOwners(InputStream stream, Set<String> owners, boolean forRow) throws Exception {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int count;
        while ((count = stream.read(chunk)) != -1) bytes.write(chunk, 0, count);
        ByteBuffer dex = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        int strings = dex.getInt(60), types = dex.getInt(68), prototypes = dex.getInt(76);
        int methods = dex.getInt(92), methodCount = dex.getInt(88);
        Set<Integer> candidates = new LinkedHashSet<>();
        for (int i = 0; i < dex.getInt(72); i++) {
            int prototype = prototypes + 12 * i;
            int args = dex.getInt(prototype + 8);
            if (args == 0) continue;
            int argumentCount = dex.getInt(args);
            if (forRow) {
                if (argumentCount == 8
                        && "Lkotlin/jvm/functions/Function0;".equals(typeName(dex, strings, types, dex.getShort(args + 6) & 0xffff))
                        && "Ljava/lang/String;".equals(typeName(dex, strings, types, dex.getShort(args + 10) & 0xffff))
                        && "Ljava/lang/String;".equals(typeName(dex, strings, types, dex.getShort(args + 12) & 0xffff))
                        && "I".equals(typeName(dex, strings, types, dex.getShort(args + 16) & 0xffff))
                        && "I".equals(typeName(dex, strings, types, dex.getShort(args + 18) & 0xffff))
                        && "V".equals(typeName(dex, strings, types, dex.getInt(prototype + 4)))) {
                    candidates.add(i);
                }
            } else if (argumentCount == 12
                    && "Landroid/content/Context;".equals(typeName(dex, strings, types, dex.getShort(args + 12) & 0xffff))
                    && typeName(dex, strings, types, dex.getShort(args + 14) & 0xffff).startsWith("Landroidx/fragment/app/")
                    && "Lru/yandex/music/common/media/context/PlaybackScope;".equals(typeName(dex, strings, types, dex.getShort(args + 18) & 0xffff))
                    && "I".equals(typeName(dex, strings, types, dex.getShort(args + 26) & 0xffff))
                    && "V".equals(typeName(dex, strings, types, dex.getInt(prototype + 4)))) {
                candidates.add(i);
            }
        }
        for (int i = 0; i < methodCount; i++) {
            int method = methods + 8 * i;
            if (!candidates.contains(dex.getShort(method + 2) & 0xffff)) continue;
            String name = typeName(dex, strings, types, dex.getShort(method) & 0xffff);
            if (name.startsWith("L") && name.endsWith(";")) {
                owners.add(name.substring(1, name.length() - 1).replace('/', '.'));
            }
        }
    }

    private static String typeName(ByteBuffer dex, int strings, int types, int id) {
        int start = dex.getInt(strings + 4 * dex.getInt(types + 4 * id));
        while ((dex.get(start++) & 0x80) != 0) { /* пропускаем длину ULEB128 */ }
        int end = start;
        while (dex.get(end) != 0) end++;
        return new String(dex.array(), start, end - start, StandardCharsets.UTF_8);
    }
}
