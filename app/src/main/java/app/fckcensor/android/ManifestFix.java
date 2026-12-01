package app.fckcensor.android;

import com.android.tools.build.apkzlib.zip.StoredEntry;
import com.android.tools.build.apkzlib.zip.ZFile;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import pxb.android.axml.Axml;
import pxb.android.axml.AxmlReader;
import pxb.android.axml.AxmlWriter;

/**
 * ЯМ объявляет разрешения, общие для приложений Яндекса (com.yandex.permission.READ_CREDENTIALS и др.).
 * Объявить разрешение, которым уже владеет приложение с другой подписью (например, Яндекс Банк),
 * Android не даёт: INSTALL_FAILED_DUPLICATE_PERMISSION. Подпись у нас своя — поэтому убираем
 * из манифеста объявления чужих разрешений. Запросы на них (uses-permission) остаются:
 * с чужой подписью их всё равно не выдают, а ЯМ работает и без них.
 */
final class ManifestFix {
    private static final int ATTR_NAME = 0x01010003;
    private static final String OWN_PREFIX = YandexMusic.PACKAGE + ".";

    private ManifestFix() {}

    /** Правит AndroidManifest.xml в apk на месте. Возвращает убранные разрешения. */
    static List<String> stripForeignPermissions(File apk) throws IOException {
        List<String> removed = new ArrayList<>();
        try (ZFile z = ZFile.openReadWrite(apk)) {
            StoredEntry e = z.get("AndroidManifest.xml");
            if (e == null) throw new IOException("в base.apk нет AndroidManifest.xml");
            Axml axml = new Axml();
            new AxmlReader(e.read()).accept(axml);
            for (Axml.Node root : axml.firsts) {
                if (!"manifest".equals(root.name)) continue;
                root.children.removeIf(n -> {
                    if (!n.name.startsWith("permission")) return false; // permission, -group, -tree
                    String name = nameOf(n);
                    if (name == null || name.startsWith(OWN_PREFIX)) return false;
                    removed.add(name);
                    return true;
                });
            }
            if (removed.isEmpty()) return removed;
            AxmlWriter w = new AxmlWriter();
            axml.accept(w);
            z.add("AndroidManifest.xml", new ByteArrayInputStream(w.toByteArray()));
        }
        return removed;
    }

    private static String nameOf(Axml.Node n) {
        for (Axml.Node.Attr a : n.attrs) {
            if (a.resourceId == ATTR_NAME || "name".equals(a.name)) {
                return a.value == null ? null : a.value.toString();
            }
        }
        return null;
    }
}
