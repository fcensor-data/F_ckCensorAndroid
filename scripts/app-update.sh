#!/usr/bin/env bash
# Собрать приложение с текущим модулем, поставить в эмулятор и обновить подмену в ЯМ через само
# приложение (кнопка «Обновить подмену» → «Обновить»). Для проверки модуля так, как у пользователя.
set -e
export MSYS_NO_PATHCONV=1
A="${LOCALAPPDATA}/Android"
ADB="$A/Sdk/platform-tools/adb.exe"
cd "$(dirname "$0")/.."
JAVA_HOME="$A/jdk21" ./gradlew :app:assembleDebug -q
"$ADB" install -r "$(cygpath -m "$PWD")/app/build/outputs/apk/debug/app-debug.apk" | tail -1
"$ADB" shell am force-stop app.fckcensor.android
"$ADB" shell am start -n app.fckcensor.android/.MainActivity >/dev/null
# ждём кнопку «Обновить подмену» / «Пропатчить заново» и нажимаем её
tap_text() {
    for i in $(seq 1 20); do
        "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
        B=$("$ADB" shell cat /sdcard/ui.xml | grep -o "text=\"$1\"[^>]*bounds=\"[^\"]*\"" | grep -o '\[[0-9]*,[0-9]*\]' | head -1 | tr -d '[]')
        if [ -n "$B" ]; then "$ADB" shell input tap $((${B%,*} + 40)) $((${B#*,} + 40)); return 0; fi
        sleep 1
    done
    return 1
}
sleep 3
tap_text "Обновить подмену" || tap_text "Пропатчить заново" || { echo "кнопки нет"; exit 1; }
for i in $(seq 1 60); do
    sleep 2
    "$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    if "$ADB" shell cat /sdcard/ui.xml | grep -q 'text="Update"'; then
        B=$("$ADB" shell cat /sdcard/ui.xml | grep -o 'text="Update"[^>]*bounds="[^"]*"' | grep -o '\[[0-9]*,[0-9]*\]' | head -1 | tr -d '[]')
        "$ADB" shell input tap $((${B%,*} + 40)) $((${B#*,} + 40))
        sleep 15
        echo "подмена обновлена"
        "$ADB" logcat -c
        exit 0
    fi
done
echo "диалог обновления не появился"; exit 1
