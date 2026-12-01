package app.fckcensor.android;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;

import java.io.File;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Что сейчас установлено: Яндекс Музыка, оригинальная или пропатченная, и с каким модулем. */
final class YandexMusic {
    static final String PACKAGE = "ru.yandex.music";
    /** Подпись Яндекса (SHA-256 сертификата) — так узнаём оригинальную ЯМ */
    static final String YANDEX_CERT = "aca405ded8b25cb2e8c6da69425d2b43";

    enum Kind { NONE, ORIGINAL, PATCHED_BY_US, PATCHED_OTHER }

    final Kind kind;
    final String version;
    final long versionCode;
    /** Модуль внутри установленной ЯМ совпадает с модулем этого приложения */
    final boolean moduleCurrent;
    final ApplicationInfo info;

    private YandexMusic(Kind kind, String version, long versionCode, boolean moduleCurrent, ApplicationInfo info) {
        this.kind = kind;
        this.version = version;
        this.versionCode = versionCode;
        this.moduleCurrent = moduleCurrent;
        this.info = info;
    }

    static YandexMusic detect(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        PackageInfo pi;
        try {
            pi = pm.getPackageInfo(PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException e) {
            return new YandexMusic(Kind.NONE, null, 0, false, null);
        }
        String cert = certOf(pi);
        Kind kind;
        boolean current = false;
        if (cert != null && cert.startsWith(YANDEX_CERT)) {
            kind = Kind.ORIGINAL;
        } else {
            String ours = null;
            try {
                ours = Keys.certSha256(ctx);
            } catch (Exception ignored) {
            }
            kind = cert != null && cert.equals(ours) ? Kind.PATCHED_BY_US : Kind.PATCHED_OTHER;
            if (kind == Kind.PATCHED_BY_US) current = sameModule(ctx, pi.applicationInfo.sourceDir);
        }
        return new YandexMusic(kind, pi.versionName, pi.getLongVersionCode(), current, pi.applicationInfo);
    }

    static String certOf(PackageInfo pi) {
        try {
            Signature[] s = pi.signingInfo.hasMultipleSigners() ? pi.signingInfo.getApkContentsSigners()
                    : pi.signingInfo.getSigningCertificateHistory();
            if (s == null || s.length == 0) return null;
            return Keys.hex(MessageDigest.getInstance("SHA-256").digest(s[s.length - 1].toByteArray()));
        } catch (Exception e) {
            return null;
        }
    }

    /** Модуль в пропатченной ЯМ — тот же файл, что в assets этого приложения? */
    private static boolean sameModule(Context ctx, String baseApk) {
        try (ZipFile z = new ZipFile(baseApk)) {
            ZipEntry e = z.getEntry("assets/lspatch/modules/" + Patcher.MODULE_PACKAGE + ".apk");
            if (e == null) return false;
            String inYm, ours;
            try (InputStream in = z.getInputStream(e)) {
                inYm = sha256(in);
            }
            try (InputStream in = ctx.getAssets().open("module.apk")) {
                ours = sha256(in);
            }
            return inYm.equals(ours);
        } catch (Exception e) {
            return false;
        }
    }

    static String sha256(InputStream in) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] b = new byte[64 * 1024];
        int n;
        while ((n = in.read(b)) > 0) md.update(b, 0, n);
        return Keys.hex(md.digest());
    }

    /** Файлы установленной ЯМ: base.apk и сплиты */
    File[] files() {
        String[] splits = info.splitSourceDirs == null ? new String[0] : info.splitSourceDirs;
        File[] out = new File[1 + splits.length];
        out[0] = new File(info.sourceDir);
        for (int i = 0; i < splits.length; i++) out[i + 1] = new File(splits[i]);
        return out;
    }
}
