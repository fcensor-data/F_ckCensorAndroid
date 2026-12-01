package app.fckcensor.android;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;

import com.android.apksig.ApkSigner;

import org.lsposed.patch.ApkPatcher;
import org.lsposed.patch.KeystoreSpec;
import org.lsposed.patch.PatchSpec;
import org.lsposed.patch.util.Logger;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Патч Яндекс Музыки на телефоне движком LSPatch:
 * 1) собрать файлы ЯМ — из установленной (у пропатченной берём оригинал из assets/lspatch/origin.apk)
 *    или из выбранного файла .apk / .apks / .xapk;
 * 2) в base.apk вшить загрузчик и модуль подмены, подписать своим ключом;
 * 3) сплиты (ресурсы, нативные библиотеки) только переподписать тем же ключом — иначе Android
 *    не поставит их вместе с base.apk.
 */
final class Patcher {
    static final String MODULE_PACKAGE = "app.fckcensor.module";

    interface Progress {
        void log(String line);
    }

    private final Context ctx;
    private final Progress progress;
    private final File work;

    Patcher(Context ctx, Progress progress) {
        this.ctx = ctx;
        this.progress = progress;
        this.work = new File(ctx.getCacheDir(), "patch");
    }

    /** Файлы ЯМ в рабочую папку: in/base.apk и in/split_*.apk */
    List<File> collectInstalled(YandexMusic ym) throws Exception {
        File in = fresh("in");
        File[] files = ym.files();
        List<File> out = new ArrayList<>();
        File base = new File(in, "base.apk");
        if (hasEntry(files[0], "assets/lspatch/origin.apk")) {
            progress.log("беру оригинал из установленной яндекс музыки");
            extractEntry(files[0], "assets/lspatch/origin.apk", base);
        } else {
            copy(files[0], base);
        }
        out.add(base);
        for (int i = 1; i < files.length; i++) {
            File f = new File(in, files[i].getName());
            copy(files[i], f);
            out.add(f);
        }
        return out;
    }

    /** Файлы ЯМ из выбранного пользователем файла: .apk или набор .apks/.xapk (zip с base.apk и сплитами) */
    List<File> collectPicked(Uri uri) throws Exception {
        File in = fresh("in");
        File picked = new File(work, "picked.bin");
        try (InputStream s = ctx.getContentResolver().openInputStream(uri)) {
            if (s == null) throw new IOException("файл не открылся");
            copy(s, picked);
        }
        List<File> out = new ArrayList<>();
        if (hasEntry(picked, "AndroidManifest.xml")) {
            File base = new File(in, "base.apk");
            if (!picked.renameTo(base)) copy(picked, base);
            out.add(base);
        } else {
            String abi = Build.SUPPORTED_ABIS[0].replace('-', '_');
            try (ZipInputStream z = new ZipInputStream(new java.io.FileInputStream(picked))) {
                ZipEntry e;
                while ((e = z.getNextEntry()) != null) {
                    String name = new File(e.getName()).getName().replace(" ", "");
                    if (e.isDirectory() || !name.endsWith(".apk")) continue;
                    // сплит с библиотеками другого процессора телефону не нужен
                    if (isAbiSplit(name) && !name.contains(abi)) continue;
                    File f = new File(in, name);
                    copy(z, f);
                    if (name.equals("base.apk") || isBase(f)) {
                        File base = new File(in, "base.apk");
                        if (!f.equals(base) && !f.renameTo(base)) throw new IOException("не переименовался base.apk");
                        out.add(0, base);
                    } else {
                        out.add(f);
                    }
                }
            }
            picked.delete();
            if (out.isEmpty() || !out.get(0).getName().equals("base.apk")) {
                throw new IOException("в файле нет base.apk — это не Яндекс Музыка?");
            }
        }
        PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(out.get(0).getPath(), 0);
        if (pi == null || !YandexMusic.PACKAGE.equals(pi.packageName)) {
            throw new IOException("это не Яндекс Музыка" + (pi != null ? " (" + pi.packageName + ")" : ""));
        }
        progress.log("яндекс музыка " + pi.versionName + ", частей: " + out.size());
        return out;
    }

    /** Вшить модуль в base.apk и подписать сплиты. Возвращает готовые файлы для установки. */
    List<File> patch(List<File> input) throws Exception {
        Keys.ensure(ctx);
        File outDir = fresh("out");
        File module = new File(work, "module.apk");
        try (InputStream s = ctx.getAssets().open("module.apk")) {
            copy(s, module);
        }

        // общие разрешения Яндекса не дали бы поставить ЯМ рядом с Банком, Диском и т.п.
        List<String> stripped = ManifestFix.stripForeignPermissions(input.get(0));
        if (!stripped.isEmpty()) android.util.Log.i("FkCensor", "убраны разрешения: " + stripped);

        progress.log("вшиваю подмену в яндекс музыку…");
        PatchSpec spec = PatchSpec.builder()
                .apk(input.get(0))
                .outputDir(outDir)
                .sigBypassLevel(2)
                .module(module)
                .forceOverwrite(true)
                .keystore(KeystoreSpec.of(Keys.keystore(ctx), Keys.password(ctx), Keys.ALIAS, Keys.password(ctx)))
                .build();
        Logger logger = new Logger() {
            @Override
            public void d(String msg) {
            }

            @Override
            public void i(String msg) {
                // подробности LSPatch — только в logcat: в журнале на экране они ни к чему
                android.util.Log.i("FkCensor", "lspatch: " + msg);
            }

            @Override
            public void e(String msg) {
                progress.log("ошибка: " + msg);
            }
        };
        List<File> patched = new ApkPatcher(logger, spec).patch();
        if (patched.size() != 1) throw new IOException("патчер вернул " + patched.size() + " файлов");
        List<File> out = new ArrayList<>();
        File base = new File(outDir, "base.apk");
        if (!patched.get(0).renameTo(base)) throw new IOException("не переименовался результат");
        out.add(base);

        if (input.size() > 1) progress.log("подписываю части: " + (input.size() - 1));
        ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder(
                "fkc", Keys.privateKey(ctx), Collections.singletonList(Keys.certificate(ctx))).build();
        for (File split : input.subList(1, input.size())) {
            File o = new File(outDir, split.getName());
            new ApkSigner.Builder(Collections.singletonList(signer))
                    .setInputApk(split)
                    .setOutputApk(o)
                    .setMinSdkVersion(Build.VERSION.SDK_INT)
                    .build()
                    .sign();
            out.add(o);
        }
        new File(work, "in").delete();
        return out;
    }

    void cleanup() {
        deleteTree(work);
    }

    // ---- файлы ----

    private File fresh(String name) {
        File d = new File(work, name);
        deleteTree(d);
        if (!d.mkdirs() && !d.isDirectory()) throw new IllegalStateException("не создалась папка " + d);
        return d;
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static boolean isAbiSplit(String name) {
        for (String a : new String[]{"arm64_v8a", "armeabi_v7a", "x86_64", "x86"}) {
            if (name.equals("config." + a + ".apk") || name.equals("split_config." + a + ".apk")) return true;
        }
        return false;
    }

    /** base.apk в .xapk бывает назван по пакету: ru.yandex.music.apk */
    private boolean isBase(File apk) {
        PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
        return pi != null && YandexMusic.PACKAGE.equals(pi.packageName) && pi.splitNames == null
                && hasEntry(apk, "classes.dex");
    }

    static boolean hasEntry(File zip, String name) {
        try (ZipFile z = new ZipFile(zip)) {
            return z.getEntry(name) != null;
        } catch (IOException e) {
            return false;
        }
    }

    private static void extractEntry(File zip, String name, File to) throws IOException {
        try (ZipFile z = new ZipFile(zip); InputStream in = z.getInputStream(z.getEntry(name))) {
            copy(in, to);
        }
    }

    private static void copy(File from, File to) throws IOException {
        try (InputStream in = new java.io.FileInputStream(from)) {
            copy(in, to);
        }
    }

    private static void copy(InputStream in, File to) throws IOException {
        try (OutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[256 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
    }
}
