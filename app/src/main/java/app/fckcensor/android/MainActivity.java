package app.fckcensor.android;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Экран F_ckCensor: что с Яндекс Музыкой и одна-две кнопки.
 * Порядок: собрать файлы ЯМ → пропатчить → (удалить оригинальную ЯМ) → установить пропатченную.
 */
public final class MainActivity extends Activity {
    private static final int PICK = 1;
    private static final ExecutorService bg = Executors.newSingleThreadExecutor();
    private static final Handler ui = new Handler(Looper.getMainLooper());

    /** Готовые к установке файлы — переживают пересоздание окна (поворот, возврат из диалогов) */
    private static List<File> ready;
    private static boolean busy;
    /** Попросили удалить оригинальную ЯМ — когда её не станет, ставим пропатченную сами */
    private static boolean awaitingUninstall;
    private static final StringBuilder journal = new StringBuilder();
    private static WeakReference<MainActivity> current = new WeakReference<>(null);

    private TextView status, log;
    private Button primary, secondary;
    private ScrollView logScroll;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        current = new WeakReference<>(this);
        int pad = dp(20);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad * 2, pad, pad);

        TextView title = new TextView(this);
        title.setText("F_ckCensor");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Оригинальные версии треков в Яндекс Музыке");
        sub.setAlpha(0.7f);
        sub.setPadding(0, dp(4), 0, dp(20));
        root.addView(sub);

        status = new TextView(this);
        status.setTextSize(16);
        status.setLineSpacing(0, 1.2f);
        root.addView(status);

        primary = new Button(this);
        secondary = new Button(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        root.addView(primary, lp);
        root.addView(secondary, new LinearLayout.LayoutParams(lp));

        log = new TextView(this);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextSize(11);
        log.setAlpha(0.75f);
        logScroll = new ScrollView(this);
        logScroll.addView(log);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        lp2.topMargin = dp(16);
        root.addView(logScroll, lp2);

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        current = new WeakReference<>(this);
        refresh();
    }

    private void refresh() {
        log.setText(journal);
        YandexMusic ym = YandexMusic.detect(this);
        secondary.setVisibility(View.VISIBLE);
        secondary.setText("Выбрать файл Яндекс Музыки (.apk, .apks)");
        secondary.setOnClickListener(v -> pick());
        primary.setEnabled(!busy);
        secondary.setEnabled(!busy);

        if (busy) {
            status.setText("Работаю…");
            primary.setVisibility(View.GONE);
            return;
        }
        primary.setVisibility(View.VISIBLE);

        // файлы уже пропатчены — осталось поставить
        if (ready != null) {
            if (ym.kind == YandexMusic.Kind.ORIGINAL || ym.kind == YandexMusic.Kind.PATCHED_OTHER) {
                status.setText("Пропатченная Яндекс Музыка готова.\n\nОсталось удалить установленную: у пропатченной другая подпись, "
                        + "и поверх Android её не поставит. После установки войдите в аккаунт заново.");
                primary.setText("Удалить установленную Яндекс Музыку");
                primary.setOnClickListener(v -> {
                    awaitingUninstall = true;
                    Installer.uninstallOriginal(this);
                });
            } else if (awaitingUninstall && ym.kind == YandexMusic.Kind.NONE) {
                awaitingUninstall = false;
                install();
                return;
            } else {
                status.setText("Пропатченная Яндекс Музыка готова к установке.");
                primary.setText("Установить");
                primary.setOnClickListener(v -> install());
            }
            return;
        }

        switch (ym.kind) {
            case NONE:
                status.setText("Яндекс Музыка не установлена.\n\nВыберите файл Яндекс Музыки (.apk или набор .apks) — "
                        + "F_ckCensor вшьёт в неё подмену и установит.");
                primary.setVisibility(View.GONE);
                break;
            case ORIGINAL:
                status.setText("Установлена Яндекс Музыка " + ym.version + " без F_ckCensor.");
                primary.setText("Пропатчить");
                primary.setOnClickListener(v -> patchInstalled(ym));
                break;
            case PATCHED_BY_US:
                if (ym.moduleCurrent) {
                    status.setText("✓ Яндекс Музыка " + ym.version + " с F_ckCensor — всё работает.\n\n"
                            + "Обновить Яндекс Музыку: скачайте новую версию и выберите файл ниже.");
                    primary.setText("Пропатчить заново");
                } else {
                    status.setText("Яндекс Музыка " + ym.version + " с F_ckCensor, но вышла новая версия подмены.");
                    primary.setText("Обновить подмену");
                }
                primary.setOnClickListener(v -> patchInstalled(ym));
                break;
            case PATCHED_OTHER:
                status.setText("Установлена Яндекс Музыка " + ym.version + ", пропатченная другим приложением.\n\n"
                        + "Её можно пропатчить заново — понадобится удалить её и войти в аккаунт ещё раз.");
                primary.setText("Пропатчить");
                primary.setOnClickListener(v -> patchInstalled(ym));
                break;
        }
    }

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PICK);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK && res == RESULT_OK && data != null && data.getData() != null) patchPicked(data.getData());
    }

    private void patchInstalled(YandexMusic ym) {
        run(p -> p.patch(p.collectInstalled(ym)));
    }

    private void patchPicked(Uri uri) {
        run(p -> p.patch(p.collectPicked(uri)));
    }

    private interface Job {
        List<File> go(Patcher p) throws Exception;
    }

    private void run(Job job) {
        busy = true;
        ready = null;
        journal.setLength(0);
        refresh();
        bg.execute(() -> {
            Patcher p = new Patcher(getApplicationContext(), MainActivity::append);
            try {
                List<File> out = job.go(p);
                append("Готово: " + out.size() + " файл(ов) к установке");
                ui.post(() -> {
                    busy = false;
                    ready = out;
                    MainActivity a = current.get();
                    if (a != null) {
                        a.refresh();
                        // если ставить можно сразу — сразу и ставим
                        YandexMusic ym = YandexMusic.detect(a);
                        if (ym.kind == YandexMusic.Kind.NONE || ym.kind == YandexMusic.Kind.PATCHED_BY_US) a.install();
                    }
                });
            } catch (Throwable t) {
                append("Не получилось: " + t);
                android.util.Log.e("FkCensor", "патч не удался", t);
                p.cleanup();
                ui.post(() -> {
                    busy = false;
                    MainActivity a = current.get();
                    if (a != null) a.refresh();
                });
            }
        });
    }

    private void install() {
        if (!getPackageManager().canRequestPackageInstalls()) {
            append("Разрешите F_ckCensor устанавливать приложения и вернитесь назад");
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        List<File> files = ready;
        if (files == null) return;
        busy = true;
        refresh();
        append("Устанавливаю…");
        bg.execute(() -> {
            try {
                Installer.install(getApplicationContext(), files);
            } catch (Throwable t) {
                onInstallResult(false, -1, t.toString());
            }
        });
    }

    static void onInstallResult(boolean ok, int status, String msg) {
        ui.post(() -> {
            busy = false;
            if (ok) {
                append("✓ Установлено. Откройте Яндекс Музыку.");
                ready = null;
                MainActivity a = current.get();
                if (a != null) new Patcher(a.getApplicationContext(), x -> {}).cleanup();
            } else {
                append("Установка не удалась (" + status + "): " + msg);
            }
            MainActivity a = current.get();
            if (a != null) a.refresh();
        });
    }

    static void append(String line) {
        ui.post(() -> {
            journal.append(line).append('\n');
            MainActivity a = current.get();
            if (a != null) {
                a.log.setText(journal);
                a.logScroll.post(() -> a.logScroll.fullScroll(View.FOCUS_DOWN));
            }
        });
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
