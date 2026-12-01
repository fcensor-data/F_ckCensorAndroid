#!/usr/bin/env bash
# Движок LSPatch (GPL-3.0, https://github.com/JingMatrix/LSPatch) для приложения:
# скачивает выпуск, проверяет его и раскладывает
#   app/libs/lspatch-core.jar        — классы патчера (без ресурсов)
#   app/src/main/assets/lspatch/     — загрузчик и нативные библиотеки, которые вшиваются в ЯМ
# Патчер читает их через getClassLoader().getResourceAsStream("assets/lspatch/…") —
# в Android это файлы из assets нашего APK.
set -euo pipefail

VERSION=492
URL="https://github.com/JingMatrix/LSPatch/releases/download/canary-$VERSION/lspatch-v1.2-$VERSION-release.jar"
SHA256=576e6ef5a9023b0ab585ef1427a10fd12c15dbb89e1483a6234e821d9163cb41

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$ROOT/build/lspatch"
LIBS="$ROOT/app/libs"
ASSETS="$ROOT/app/src/main/assets/lspatch"

if [ -f "$LIBS/lspatch-core.jar" ] && [ -f "$ASSETS/loader.dex" ] && [ -f "$ROOT/app/src/main/assets/public.xml" ] && [ "$(cat "$LIBS/.version" 2>/dev/null)" = "$VERSION" ]; then
    echo "LSPatch $VERSION уже на месте"
    exit 0
fi

rm -rf "$WORK" && mkdir -p "$WORK/x" "$LIBS" "$ASSETS"
curl -fsSL -o "$WORK/lspatch.jar" "$URL"
echo "$SHA256  $WORK/lspatch.jar" | sha256sum -c - >/dev/null || { echo "контрольная сумма LSPatch не совпала"; exit 1; }

cd "$WORK/x"
unzip -q ../lspatch.jar
# загрузчик и библиотеки — в assets приложения
rm -rf "$ASSETS" && mkdir -p "$ASSETS"
cp -r assets/lspatch/. "$ASSETS/"
# public.xml — id атрибутов android:*: по нему редактор манифеста пишет android:name и прочие
cp assets/public.xml "$ROOT/app/src/main/assets/public.xml"
# классы: без ресурсов, подписей и служебного для настольной Java (d8 их не переварит)
rm -rf assets META-INF/*.SF META-INF/*.RSA META-INF/*.DSA META-INF/versions module-info.class
find . -name module-info.class -delete
rm -f "$LIBS/lspatch-core.jar"
if command -v jar >/dev/null 2>&1; then
    jar cf "$LIBS/lspatch-core.jar" .
else
    python -c "import shutil,sys; shutil.make_archive(sys.argv[1], 'zip', '.')" "$LIBS/lspatch-core" && mv "$LIBS/lspatch-core.zip" "$LIBS/lspatch-core.jar"
fi
echo "$VERSION" > "$LIBS/.version"
echo "LSPatch $VERSION готов"
