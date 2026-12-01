package app.fckcensor.module;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AccountManagerCallback;
import android.accounts.AccountManagerFuture;
import android.accounts.AuthenticatorDescription;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.lang.reflect.Method;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/**
 * Аккаунт Яндекса без системного AccountManager.
 *
 * Passport SDK хранит вход в системных аккаунтах типа com.yandex.passport. Владеет этим типом
 * то приложение Яндекса, что встало первым (Банк, Go, Диск…). У пропатченной ЯМ подпись другая,
 * и Android не даёт ей добавить такой аккаунт: «cannot explicitly add accounts of type».
 * Тогда отвечаем на вызовы AccountManager для этого типа сами и храним аккаунт в файле ЯМ.
 * Если тип принадлежит самой ЯМ (других приложений Яндекса нет) — ничего не меняем.
 *
 * Ставится во всех процессах ЯМ: вход идёт в процессе :passport, а читает аккаунт главный.
 * Поэтому общий файл и блокировка на запись.
 */
final class Accounts {
    static final String TYPE = "com.yandex.passport";

    private static File store;
    private static File lock;
    /** null — ещё не решили; решаем при первом вызове по владельцу типа в системе */
    private static volatile Boolean emulate;

    private Accounts() {}

    static void install(String dataDir) {
        File dir = new File(dataDir, "files");
        dir.mkdirs();
        store = new File(dir, "fkc_accounts.json");
        lock = new File(dir, "fkc_accounts.lock");

        hook("getAuthenticatorTypes", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                if (!active(p)) return;
                AuthenticatorDescription[] in = (AuthenticatorDescription[]) p.getResult();
                List<AuthenticatorDescription> out = new ArrayList<>();
                AuthenticatorDescription old = null;
                if (in != null) for (AuthenticatorDescription d : in) {
                    if (TYPE.equals(d.type)) old = d;
                    else out.add(d);
                }
                // для Passport владелец типа — сама ЯМ
                out.add(new AuthenticatorDescription(TYPE, Hook.YM,
                        old != null ? old.labelId : 0, old != null ? old.iconId : 0,
                        old != null ? old.smallIconId : 0, old != null ? old.accountPreferencesId : 0));
                p.setResult(out.toArray(new AuthenticatorDescription[0]));
            }
        });
        hook("getAccountsByType", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (!TYPE.equals(p.args[0]) || !active(p)) return;
                JSONArray a = read().optJSONArray("accounts");
                List<Account> out = new ArrayList<>();
                for (int i = 0; a != null && i < a.length(); i++) {
                    out.add(new Account(a.optJSONObject(i).optString("name"), TYPE));
                }
                p.setResult(out.toArray(new Account[0]));
            }
        });
        hook("addAccountExplicitly", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                Account acc = (Account) p.args[0];
                if (!ours(acc) || !active(p)) return;
                String password = (String) p.args[1];
                Bundle data = (Bundle) p.args[2];
                p.setResult(write(root -> {
                    if (find(root, acc.name) != null) return false;
                    JSONObject o = new JSONObject();
                    o.put("name", acc.name);
                    if (password != null) o.put("password", password);
                    JSONObject ud = new JSONObject();
                    if (data != null) for (String k : data.keySet()) {
                        Object v = data.get(k);
                        if (v != null) ud.put(k, String.valueOf(v));
                    }
                    o.put("userdata", ud);
                    accounts(root).put(o);
                    Log.i("аккаунт сохранён в ЯМ (тип " + TYPE + " в системе занят другим приложением)");
                    return true;
                }));
            }
        });
        hook("getPassword", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                Account acc = (Account) p.args[0];
                if (!ours(acc) || !active(p)) return;
                JSONObject o = find(read(), acc.name);
                p.setResult(o == null || o.isNull("password") ? null : o.optString("password"));
            }
        });
        hook("setPassword", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                Account acc = (Account) p.args[0];
                if (!ours(acc) || !active(p)) return;
                String password = (String) p.args[1];
                write(root -> {
                    JSONObject o = find(root, acc.name);
                    if (o == null) return false;
                    if (password == null) o.remove("password");
                    else o.put("password", password);
                    return true;
                });
                p.setResult(null);
            }
        });
        hook("getUserData", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                Account acc = (Account) p.args[0];
                if (!ours(acc) || !active(p)) return;
                JSONObject o = find(read(), acc.name);
                JSONObject ud = o == null ? null : o.optJSONObject("userdata");
                String key = (String) p.args[1];
                p.setResult(ud == null || ud.isNull(key) ? null : ud.optString(key));
            }
        });
        hook("setUserData", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                Account acc = (Account) p.args[0];
                if (!ours(acc) || !active(p)) return;
                String key = (String) p.args[1];
                String value = (String) p.args[2];
                write(root -> {
                    JSONObject o = find(root, acc.name);
                    if (o == null) return false;
                    JSONObject ud = o.optJSONObject("userdata");
                    if (ud == null) o.put("userdata", ud = new JSONObject());
                    if (value == null) ud.remove(key);
                    else ud.put(key, value);
                    return true;
                });
                p.setResult(null);
            }
        });
        hook("removeAccountExplicitly", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                Account acc = (Account) p.args[0];
                if (!ours(acc) || !active(p)) return;
                p.setResult(remove(acc.name));
            }
        });
        // removeAccount(Account, Activity, AccountManagerCallback, Handler) — асинхронный, с ответом в колбэк
        hook("removeAccount", new XC_MethodHook() {
            @Override
            @SuppressWarnings("unchecked")
            protected void beforeHookedMethod(MethodHookParam p) {
                if (p.args.length != 4 || !(p.args[0] instanceof Account)) return;
                Account acc = (Account) p.args[0];
                if (!ours(acc) || !active(p)) return;
                Bundle b = new Bundle();
                b.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, remove(acc.name));
                Done f = new Done(b);
                AccountManagerCallback<Bundle> cb = (AccountManagerCallback<Bundle>) p.args[2];
                if (cb != null) {
                    Handler h = p.args[3] != null ? (Handler) p.args[3] : new Handler(Looper.getMainLooper());
                    h.post(() -> cb.run(f));
                }
                p.setResult(f);
            }
        });
        hook("setAccountVisibility", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (ours((Account) p.args[0]) && active(p)) p.setResult(true);
            }
        });
        hook("getPackagesAndVisibilityForAccount", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam p) {
                if (ours((Account) p.args[0]) && active(p)) p.setResult(new HashMap<String, Integer>());
            }
        });
        Log.i("аккаунты: перехват стоит");
    }

    private static void hook(String name, XC_MethodHook h) {
        try {
            XposedBridge.hookAllMethods(AccountManager.class, name, h);
        } catch (Throwable t) {
            Log.e("аккаунты: не встал перехват " + name, t);
        }
    }

    private static boolean ours(Account a) {
        return a != null && TYPE.equals(a.type);
    }

    /** Отвечаем сами, только если тип com.yandex.passport в системе принадлежит не ЯМ */
    private static boolean active(XC_MethodHook.MethodHookParam p) {
        Boolean e = emulate;
        if (e != null) return e;
        synchronized (Accounts.class) {
            if (emulate != null) return emulate;
            String owner = null;
            try {
                Method m = AccountManager.class.getMethod("getAuthenticatorTypes");
                AuthenticatorDescription[] ds =
                        (AuthenticatorDescription[]) XposedBridge.invokeOriginalMethod(m, p.thisObject, new Object[0]);
                if (ds != null) for (AuthenticatorDescription d : ds) if (TYPE.equals(d.type)) owner = d.packageName;
            } catch (Throwable t) {
                Log.e("аккаунты: не узнал владельца типа", t);
            }
            emulate = !Hook.YM.equals(owner);
            Log.i("аккаунты: тип " + TYPE + " у " + owner + (emulate ? " — храним вход в ЯМ" : " — системные аккаунты"));
            return emulate;
        }
    }

    // ---- файл ----

    private interface Edit {
        boolean apply(JSONObject root) throws Exception;
    }

    private static JSONArray accounts(JSONObject root) throws Exception {
        JSONArray a = root.optJSONArray("accounts");
        if (a == null) root.put("accounts", a = new JSONArray());
        return a;
    }

    private static JSONObject find(JSONObject root, String name) {
        JSONArray a = root.optJSONArray("accounts");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && name.equals(o.optString("name"))) return o;
        }
        return null;
    }

    private static boolean remove(String name) {
        return write(root -> {
            JSONArray a = root.optJSONArray("accounts");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && name.equals(o.optString("name"))) {
                    a.remove(i);
                    return true;
                }
            }
            return false;
        });
    }

    private static synchronized JSONObject read() {
        try {
            if (!store.exists()) return new JSONObject();
            return new JSONObject(new String(Files.readAllBytes(store.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.e("аккаунты: файл не прочитался", e);
            return new JSONObject();
        }
    }

    /** Чтение-правка-запись под блокировкой файла: пишут и главный процесс, и :passport */
    private static synchronized boolean write(Edit edit) {
        try (RandomAccessFile raf = new RandomAccessFile(lock, "rw");
             FileChannel ch = raf.getChannel();
             FileLock ignored = ch.lock()) {
            JSONObject root = read();
            if (!edit.apply(root)) return false;
            File tmp = new File(store.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(store)) throw new java.io.IOException("не переименовался " + tmp);
            return true;
        } catch (Exception e) {
            Log.e("аккаунты: файл не записался", e);
            return false;
        }
    }

    /** Готовый ответ removeAccount */
    private static final class Done implements AccountManagerFuture<Bundle> {
        private final Bundle result;

        Done(Bundle result) {
            this.result = result;
        }

        @Override public boolean cancel(boolean b) { return false; }
        @Override public boolean isCancelled() { return false; }
        @Override public boolean isDone() { return true; }
        @Override public Bundle getResult() { return result; }
        @Override public Bundle getResult(long t, TimeUnit u) { return result; }
    }
}
