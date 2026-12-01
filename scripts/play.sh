#!/usr/bin/env bash
# Включить трек по id в ЯМ на эмуляторе (страница трека → нажатие на строку с ним) и показать лог.
# scripts/play.sh <trackId> "<часть названия как в ЯМ>"
export MSYS_NO_PATHCONV=1
ADB="${LOCALAPPDATA}/Android/Sdk/platform-tools/adb.exe"
"$ADB" shell am start -a android.intent.action.VIEW -d "yandexmusic://track/$1" ru.yandex.music >/dev/null 2>&1
sleep 6
"$ADB" shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
B=$("$ADB" shell cat /sdcard/ui.xml | grep -o "text=\"$2[^\"]*\"[^>]*bounds=\"[^\"]*\"" | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]' | head -1)
[ -z "$B" ] && { echo "строка с «$2» не найдена на экране"; exit 1; }
read -r _ Y1 _ Y2 <<< "$(echo "$B" | tr -c "0-9" " ")"
Y=$(( (Y1 + Y2) / 2 ))
"$ADB" shell input tap 400 $Y
sleep 10
"$ADB" logcat -d -s FkCensor | grep -v "загружен в\|перехват стоит\|список замен" | cut -c1-260 | tail -5
"$ADB" shell dumpsys media_session | grep -o "state=[A-Z]*([0-9]*), position=[0-9]*\|description=[^,]*" | head -2
