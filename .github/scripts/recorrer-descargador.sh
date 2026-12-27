#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: el descargador baja una canción con su video de un servidor de aquí (tonos, nada ajeno), y se revisa lo guardado.
# No prueba YouTube: a los servidores de GitHub los bloquea, y no hace falta bajar nada de nadie.
set -uo pipefail
PAQUETE=com.project.nepantla.descargador
SALIDA="${SALIDA:-${RUNNER_TEMP:-/tmp}/capturas}"; mkdir -p "$SALIDA"
source "$(dirname "$0")/comun-emulador.sh"

SITIO=$(mktemp -d); T=$(mktemp -d)
ffmpeg -v error -f lavfi -i testsrc=s=360x640:d=8:r=24 -f lavfi -i "sine=f=330:d=8" -map 0 -map 1 -map 1 -c:v libx264 -preset ultrafast -c:a:0 aac -c:a:1 libopus \
  -dash_segment_type auto -init_seg_name 'i$RepresentationID$.$ext$' -media_seg_name 's$RepresentationID$-$Number$.$ext$' \
  -adaptation_sets "id=0,streams=v id=1,streams=1 id=2,streams=2" -f dash "$SITIO/tono.mpd" || exit 1
python3 -m http.server 8123 -d "$SITIO" > /dev/null 2>&1 &
trap 'kill %1' EXIT

tocar "Acerca de" && sleep 8; captura "acerca"
if ! grep -q "QuickJS 0\." "$SALIDA/v.xml"; then adb shell uiautomator dump /sdcard/v.xml > /dev/null; adb pull /sdcard/v.xml "$SALIDA/v.xml" > /dev/null; fi
grep -o 'yt-dlp [^"]*' "$SALIDA/v.xml" | head -1
grep -q "QuickJS 0\." "$SALIDA/v.xml" || { echo "::error::QuickJS no se pudo ejecutar"; exit 1; }
tocar "Cerrar"

# Como lo mandaría otra app con «Compartir». 10.0.2.2 es esta máquina, vista desde el emulador
adb shell "am start -W -n $PAQUETE/.PantallaDescargador -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT 'Mira: http://10.0.2.2:8123/tono.mpd'" > /dev/null
sleep 12; captura "encontrada"
tocar "Canción y video" && tocar "Bajar" || exit 1
for _ in $(seq 20); do adb shell ls /sdcard/Download/Nepantla 2>/dev/null | grep -q mp4 && break; sleep 3; done
sleep 2; captura "lista"
adb shell ls -l /sdcard/Download/Nepantla
adb shell content query --uri content://media/external/audio/media --projection _display_name:mime_type:title:duration:is_music
adb shell content query --uri content://media/external/video/media --projection _display_name:mime_type:width:height
adb root > /dev/null; sleep 3; adb wait-for-device
adb pull /sdcard/Download/Nepantla "$T" > /dev/null
AUDIO=$(find "$T" -name '*.opus' | head -1); VIDEO=$(find "$T" -name '*.mp4' | head -1)
[ -n "$AUDIO" ] && [ "${AUDIO%.*}" = "${VIDEO%.*}" ] || { echo "::error::No quedaron la canción y su video con el mismo nombre"; adb logcat -d | grep -iE "python|descargador" | tail -60; exit 1; }
for f in "$AUDIO" "$VIDEO"; do ffprobe -v error -show_entries stream=codec_name,width,height:format=duration -of compact "$f" || exit 1; done
if [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then echo "::error::La app se cerró"; adb logcat -d -b crash | tail -80; exit 1; fi
