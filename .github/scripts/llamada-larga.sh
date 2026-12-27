#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: una llamada de más de 10 minutos con la música sonando y la pantalla apagada. Al colgar, la música
# tiene que volver y seguir. Antes de la 0.14.2 volvía sin el servicio en primer plano, y Android podía detenerla.
set -uo pipefail
PAQUETE=com.project.nepantla
SALIDA="${SALIDA:-${RUNNER_TEMP:-/tmp}/capturas}"; mkdir -p "$SALIDA"
MINUTOS="${MINUTOS:-11}"
source "$(dirname "$0")/comun-emulador.sh"
command -v ffmpeg > /dev/null || { sudo apt-get update -qq; sudo apt-get install -y -qq ffmpeg > /dev/null 2>&1; }

ffmpeg -v error -f lavfi -i "sine=f=330:d=3000" -c:a libmp3lame -b:a 64k -metadata title="Tono largo" -metadata artist="Prueba" -metadata album="Prueba" -y "$SALIDA/tono.mp3"
adb root > /dev/null; sleep 3; adb wait-for-device
adb push "$SALIDA/tono.mp3" /sdcard/Music/ > /dev/null
adb shell content call --method scan_volume --uri content://media --arg external_primary > /dev/null
adb shell am force-stop "$PAQUETE"; adb shell am start -W -n "$PAQUETE/.MainActivity" > /dev/null; sleep 10

primer_plano() { adb shell dumpsys activity services "$PAQUETE/.PlaybackService" | grep -oE "isForeground=(true|false)" | head -1; }
suena() { sesion | grep -qE "state=(PLAYING|3)"; }
estado() { vivo; echo "== $1 · $(date +%T)"; sesion; echo "Servicio: $(primer_plano || true)"; }

tocar "Biblioteca" && tocar "Canciones" && tocar "Tono largo"
adb shell input keyevent KEYCODE_HOME; sleep 2; adb shell input keyevent KEYCODE_SLEEP; sleep 5
estado "Sonando, con la pantalla apagada"
suena || { echo "::error::La música no empezó"; captura "no-empezo"; exit 1; }

adb emu gsm call 5551234; sleep 5; adb emu gsm accept 5551234; sleep 5
estado "En la llamada"
suena && { echo "::error::La llamada no calló la música: esta prueba no sirve"; exit 1; }
for m in $(seq 1 "$MINUTOS"); do sleep 60; [ $((m % 5)) -eq 0 ] && estado "Minuto $m de la llamada"; done
estado "Antes de colgar"
adb emu gsm cancel 5551234; sleep 10
estado "Al colgar"
for m in 1 2 3 4; do sleep 60; estado "$m min después"; done
FINAL=$(primer_plano)
adb logcat -d | grep -E "ForegroundServiceStartNotAllowed|Stopping service due to app idle|Background start not allowed" | grep -i nepantla | tail -5
suena || { echo "::error::La música no siguió después de la llamada"; exit 1; }
[ "$FINAL" = "isForeground=true" ] || { echo "::error::La música sigue, pero sin primer plano: Android puede detenerla"; exit 1; }
echo "La música volvió sola y siguió, en primer plano"
