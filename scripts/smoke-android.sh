#!/usr/bin/env bash
set -euo pipefail
pkg=baby.silly.server
mkdir -p smoke-artifacts
trap 'adb logcat -d -t 2000 > smoke-artifacts/logcat.txt || true' EXIT
adb shell input keyevent 82
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm clear "$pkg"
adb logcat -c
launch() {
    adb shell am start -W -n "$pkg/.MainActivity" | tee smoke-artifacts/start-"$1".txt
    sleep 4
    adb shell pidof "$pkg" | grep -E '[0-9]+'
    adb shell uiautomator dump /sdcard/silly-window.xml
    adb pull /sdcard/silly-window.xml smoke-artifacts/window-"$1".xml
    adb exec-out screencap -p > smoke-artifacts/screen-"$1".png
    python3 - "smoke-artifacts/window-$1.xml" "$2" <<'PY'
import sys
from xml.etree import ElementTree as ET
root=ET.parse(sys.argv[1])
labels={n.attrib.get(k,"") for n in root.iter("node") for k in ("text","content-desc")}
for expected in ("Silly Server", "Túnel HTTPS", "Adicionar MP4", "Iniciar Servidor",sys.argv[2]):
    assert expected in labels, f"Interface não encontrada: {expected}; {labels}"
PY
}
launch first "Servidor parado"
adb shell am force-stop "$pkg"
launch restart "Servidor parado"
adb shell am force-stop "$pkg"
adb shell "run-as $pkg sh -c 'printf invalid > no_backup/catalog.json'"
launch invalid-catalog "Erro"
test "$(adb shell "run-as $pkg cat no_backup/catalog.json" | tr -d '\r')" = invalid
adb shell am force-stop "$pkg"
adb shell pm clear "$pkg"
launch recovery "Servidor parado"
adb logcat -d -s AndroidRuntime:E > smoke-artifacts/android-runtime.txt
if grep -F "Process: $pkg," smoke-artifacts/android-runtime.txt; then
    echo 'Crash do aplicativo durante a verificação' >&2
    exit 1
fi
