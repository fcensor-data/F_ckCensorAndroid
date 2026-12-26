package app.fckcensor.module;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Имена классов и группы экспериментов проверены для 2026.12.3 #178gpr. */
final class InterfaceHook {
    private static final String KEY = "mode";
    private final SharedPreferences prefs;
    private final InterfaceMode active;
    private boolean enabled;

    private InterfaceHook(Context context) {
        prefs = context.getSharedPreferences("fckcensor_interface", Context.MODE_PRIVATE);
        active = saved();
    }

    private InterfaceMode saved() {
        return InterfaceMode.read(prefs.getString(KEY, null));
    }

    private static Method unique(Class<?> owner, Class<?> result, Class<?>... types) throws NoSuchMethodException {
        Method match = null;
        for (Method m : owner.getDeclaredMethods()) {
            if (!Modifier.isStatic(m.getModifiers()) || m.getReturnType() != result
                    || !Arrays.equals(m.getParameterTypes(), types)) continue;
            if (match != null) throw new NoSuchMethodException("Несколько подходящих методов");
            match = m;
        }
        if (match == null) throw new NoSuchMethodException("Нет совместимого метода");
        match.setAccessible(true);
        return match;
    }

    static void install(Context context, ClassLoader loader) throws Exception {
        if (context.getPackageManager().getPackageInfo(Hook.YM, 0).versionCode != 24026631) return;
        InterfaceHook ui = new InterfaceHook(context);
        Class<?> exp = loader.loadClass("wgf");
        Method group = unique(exp, String.class, exp, String.class);
        // Без доступного пункта настроек нельзя оставлять пользователя в принудительном режиме.
        ui.addRow(loader);
        if (ui.active != InterfaceMode.AUTO) {
            XC_MethodHook.Unhook flags = XposedBridge.hookMethod(group, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam p) {
                    if (p.hasThrowable()) return;
                    String replacement = ui.active.override((String) p.args[1]);
                    if (replacement != null) p.setResult(replacement);
                }
            });
            if (flags == null) throw new IllegalStateException("Не установлен хук экспериментов");
        }
        ui.enabled = true;
    }

    private void addRow(ClassLoader loader) throws Exception {
        Class<?> click = loader.loadClass("kotlin.jvm.functions.Function0");
        Class<?> help = loader.loadClass("dwh");
        Method render = unique(loader.loadClass("rhw"), void.class, String.class, String.class, click,
                loader.loadClass("d4o"), Integer.class, loader.loadClass("op7"), int.class, int.class);
        Method actionName = help.getMethod("getName");
        Method receiver = help.getMethod("getBoundReceiver");
        Object modifier = loader.loadClass("a4o").getField("a").get(null);
        Object unit = loader.loadClass("kotlin.Unit").getField("a").get(null);
        XC_MethodHook.Unhook row = XposedBridge.hookMethod(render, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                // k8b.e вызывает «Справку» с 3120, 0. Отдельная рекомпозиция
                // строки (wt1.invoke) выставляет младший бит и не должна добавлять соседа.
                Object action = p.args[2];
                if (!enabled || p.hasThrowable() || !help.isInstance(action)
                        || !Integer.valueOf(3120).equals(p.args[6]) || !Integer.valueOf(0).equals(p.args[7])) return;
                try {
                    if (!"onOpenHelpClick".equals(actionName.invoke(action))) return;
                    Object presenter = receiver.invoke(action);
                    Object navigation = presenter.getClass().getField("b").get(presenter);
                    Activity host = (Activity) navigation.getClass().getField("a").get(navigation);
                    if (host == null || host.isDestroyed() || host.isFinishing()) return;
                    Object onClick = selectorClick(host, click, unit);
                    InterfaceMode selected = saved();
                    String label = selected.label + (selected == active ? "" : " · после перезапуска");
                    XposedBridge.invokeOriginalMethod(render, null, new Object[]{
                            "Дизайн приложения", label, onClick, modifier, null, p.args[5], 3072, 16});
                } catch (Throwable t) {
                    Log.e("не удалось добавить пункт после справки", t);
                }
            }
        });
        if (row == null) throw new IllegalStateException("Не установлен хук настроек");
    }

    // Function0 и Unit должны принадлежать загрузчику Музыки.
    private Object selectorClick(Activity host, Class<?> click, Object unit) {
        return Proxy.newProxyInstance(click.getClassLoader(), new Class<?>[]{click}, (proxy, method, args) -> {
            switch (method.getName()) {
                case "invoke":
                    if (!host.isFinishing() && !host.isDestroyed()) choose(host);
                    return unit;
                case "equals": return proxy == args[0];
                case "hashCode": return System.identityHashCode(proxy);
                case "toString": return "F_ckCensor.Interface";
                default: throw new UnsupportedOperationException(method.getName());
            }
        });
    }

    private void choose(Activity host) {
        InterfaceMode[] modes = InterfaceMode.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = modes[i].label;
        new AlertDialog.Builder(host)
                .setTitle("Дизайн приложения")
                .setSingleChoiceItems(labels, saved().ordinal(), (dialog, which) -> {
                    InterfaceMode choice = modes[which];
                    prefs.edit().putString(KEY, choice.name()).apply();
                    dialog.dismiss();
                    if (choice != active) {
                        Toast.makeText(host, "Для смены дизайна остановите Музыку в настройках Android "
                                + "и откройте снова", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }
}
