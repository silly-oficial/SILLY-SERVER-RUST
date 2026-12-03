#!/usr/bin/env bash
set -euo pipefail
pkg=baby.silly.server
mkdir -p smoke-artifacts
capture() {
    local rc=$?
    trap - EXIT
    adb logcat -b crash -d > smoke-artifacts/crash.txt || true
    adb logcat -b all -d > smoke-artifacts/logcat.txt || true
    adb shell dumpsys activity exit-info "$pkg" > smoke-artifacts/exit-info.txt || true
    adb shell dumpsys activity activities > smoke-artifacts/activities.txt || true
    if [ "$rc" -ne 0 ]; then
        cat smoke-artifacts/crash.txt smoke-artifacts/exit-info.txt
        grep -E 'AndroidRuntime|SillyServer|baby.silly.server|Fatal signal|Abort message' smoke-artifacts/logcat.txt | tail -150 || true
    fi
    exit "$rc"
}
trap capture EXIT
adb shell input keyevent 82
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm clear "$pkg"
adb logcat -b all -c
launch() {
    adb shell am start -W -n "$pkg/.MainActivity" | tee smoke-artifacts/start-"$1".txt
    sleep 4
    if ! adb shell pidof "$pkg" | grep -E '[0-9]+'; then echo "App encerrou após abertura"; return 1; fi
    adb shell dumpsys activity activities | grep -E "topResumedActivity|mResumedActivity" | grep -F "$pkg/.MainActivity"
    adb shell uiautomator dump /sdcard/silly-window.xml
    adb pull /sdcard/silly-window.xml smoke-artifacts/window-"$1".xml
    adb exec-out screencap -p > smoke-artifacts/screen-"$1".png
    python3 - "smoke-artifacts/window-$1.xml" "$2" <<'PY'
import sys
from xml.etree import ElementTree as ET
root=ET.parse(sys.argv[1])
labels={n.attrib.get(k,"") for n in root.iter("node") for k in ("text","content-desc")}
for expected in ("Silly Server", "Acesso pela internet", "Adicionar vídeo", "Ligar servidor",sys.argv[2]):
    assert expected in labels, f"Interface não encontrada: {expected}; {labels}"
PY
}
adb shell dumpsys deviceidle whitelist -"$pkg"
launch first "Desligado"
grep -F 'Mantenha o app funcionando' smoke-artifacts/window-first.xml
adb shell dumpsys deviceidle whitelist +"$pkg"
launch battery-exempt "Desligado"
if grep -F 'Mantenha o app funcionando' smoke-artifacts/window-battery-exempt.xml; then
    echo 'Aviso de bateria não foi ocultado após autorização' >&2; exit 1
fi
adb shell dumpsys deviceidle whitelist -"$pkg"
launch battery-restored "Desligado"
grep -F 'Mantenha o app funcionando' smoke-artifacts/window-battery-restored.xml
adb shell am force-stop "$pkg"
launch restart "Desligado"
adb shell am force-stop "$pkg"
adb shell "run-as $pkg sh -c 'printf invalid > no_backup/catalog.json'"
launch invalid-catalog "Não foi possível ligar"
test "$(adb shell "run-as $pkg cat no_backup/catalog.json" | tr -d '\r')" = invalid
adb shell am force-stop "$pkg"
adb shell pm clear "$pkg"
launch recovery "Desligado"
adb logcat -b crash -d > smoke-artifacts/android-runtime.txt
if grep -F "Process: $pkg," smoke-artifacts/android-runtime.txt; then
    echo 'Crash do aplicativo durante a verificação' >&2
    exit 1
fi
