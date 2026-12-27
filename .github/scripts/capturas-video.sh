#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: el video de una canción en el reproductor, vertical y horizontal. Los videos llevan un contador de segundos:
# en cada captura tiene que decir lo mismo que el tiempo del reproductor.
set -uo pipefail
PAQUETE=com.project.nepantla
SALIDA="${SALIDA:-${RUNNER_TEMP:-/tmp}/capturas}"; mkdir -p "$SALIDA"
MUSICA=$(mktemp -d)
source "$(dirname "$0")/comun-capturas.sh"

cancion() { # nombre, tamaño del video
  ffmpeg -v error -f lavfi -i "sine=f=330:d=200" -c:a libopus -b:a 64k -metadata title="$1" -metadata artist="Los Tonos" -metadata album="$1" -y "$MUSICA/Los Tonos - $1.opus" || exit 1
  ffmpeg -v error -f lavfi -i "testsrc=s=$2:d=200:r=15" -an -c:v libx264 -preset ultrafast -pix_fmt yuv420p -g 75 -y "$MUSICA/Los Tonos - $1.mp4" || exit 1
}
cancion Vertical 270x480; cancion Horizontal 480x270
adb root > /dev/null; sleep 3; adb wait-for-device
adb shell mkdir -p /sdcard/Download/Nepantla; for f in "$MUSICA"/*; do adb push "$f" /sdcard/Download/Nepantla/ > /dev/null; done
adb shell content call --method scan_volume --uri content://media --arg external_primary > /dev/null
adb shell settings put system screen_off_timeout 1800000
adb shell am force-stop $PAQUETE; adb shell am start -W -n "$PAQUETE/.MainActivity" > /dev/null; sleep 10

tocar "Biblioteca" && tocar "Canciones" && tocar "Vertical" && adb shell input tap 400 1995 && sleep 8 || exit 1
captura "vertical-1"; sleep 5; captura "vertical-1b"
adb shell input tap 540 700; sleep 4; captura "vertical-2-solo"
adb shell input tap 540 700; sleep 2
adb shell input keyevent KEYCODE_MEDIA_PAUSE; sleep 3; captura "vertical-3-pausa"
# Mover la barra: el video tiene que llegar al mismo punto
adb shell input swipe 145 1474 650 1474 600; sleep 5; captura "vertical-4-movida"
adb shell input keyevent KEYCODE_MEDIA_PLAY; sleep 3
tocar "Ver la portada"; captura "vertical-5-portada"; tocar "Ver el video"
adb shell input keyevent KEYCODE_MEDIA_NEXT; sleep 2; adb shell input keyevent KEYCODE_MEDIA_PREVIOUS; sleep 1
adb shell input keyevent KEYCODE_BACK; sleep 2; tocar "Horizontal"; adb shell input tap 400 1995; sleep 8; captura "horizontal-1"
adb logcat -d -s NepantlaVideo | tail -20
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
