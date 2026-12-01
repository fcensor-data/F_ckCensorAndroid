#!/usr/bin/env bash
# Для разработки модуля: сборка модуля, патч ЯМ с вшитым модулем с компьютера и установка в эмулятор.
# (Пользователи патчат приложением app/ на телефоне.)
# Нужны JDK 21, Android SDK и lspatch.jar в %LOCALAPPDATA%\Android; части APK ЯМ (base.apk и сплиты из .apks) — в %LOCALAPPDATA%\Android\work\new\in.
set -e
export MSYS_NO_PATHCONV=1
A="${LOCALAPPDATA}/Android"
cd "$(dirname "$0")/.."
JAVA_HOME="$A/jdk21" ./gradlew :module:assembleDebug -q
MODULE="$(cygpath -m "$PWD")/module/build/outputs/apk/debug/module-debug.apk"
[ -f "$MODULE" ] || { echo "нет модуля: $MODULE"; exit 1; }
cd "$A/work/new"
rm -rf out && mkdir -p out
# патчим только base.apk; сплиты (ресурсы, нативные библиотеки) лишь переподписываем тем же ключом,
# что и LSPatch (его keystore по умолчанию: пароль 123456, alias key0) — иначе Android их не поставит
"$A/jdk21/bin/java" -jar "$A/tools/lspatch.jar" in/base.apk -m "$MODULE" -l 2 -o out -f | tail -1
for s in config.x86_64 config.ru config.en config.xxhdpi; do
    "$A/Sdk/build-tools/34.0.0/apksigner.bat" sign --ks "$A/tools/lspks/assets/keystore" --ks-pass pass:123456         --ks-key-alias key0 --key-pass pass:123456 --out "out/$s.apk" "in/$s.apk"
done
rm -f out/*.idsig
ADB="$A/Sdk/platform-tools/adb.exe"
"$ADB" install-multiple -r out/*.apk | tail -1
"$ADB" shell am force-stop ru.yandex.music
"$ADB" logcat -c
"$ADB" shell monkey -p ru.yandex.music -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
echo "ЯМ запущена. Лог: adb logcat -s FkCensor"
