#!/usr/bin/env bash
# Lo común de los recorridos en el emulador (capturas.sh, fiesta.sh): música generada, capturas en el registro, y tocar por texto.
# Se incluye con «source».
set -uo pipefail
PAQUETE=com.project.nepantla
SALIDA="${SALIDA:-${RUNNER_TEMP:-/tmp}/capturas}"; mkdir -p "$SALIDA"
TEMAS="${TEMAS:-ninguno nepantlafy nepantlabuz nepantlamusic}"
MUSICA=$(mktemp -d)
# Si el emulador se cae, adb espera para siempre: con tope se termina y se dice
adb() { timeout 60 adb "$@"; }
vivo() { adb get-state > /dev/null 2>&1 || { echo "::error::Se cayó el emulador (no la app)"; tail -30 "${RUNNER_TEMP:-/tmp}/emulador.txt"; exit 1; }; }
command -v ffmpeg > /dev/null || { sudo apt-get update -qq; sudo apt-get install -y -qq ffmpeg > /dev/null 2>&1; }
command -v ffmpeg > /dev/null || { echo "::error::Sin ffmpeg no hay capturas"; exit 1; }

n=0
for disco in "Mar de fondo|Las Pruebas|0x1f6f8b|0xf2c14e" "Tierra roja|Los Tonos|0xb23a2e|0x2b1a3d"; do
  IFS='|' read -r album artista c1 c2 <<< "$disco"
  mkdir -p "$MUSICA/$album"
  ffmpeg -v error -f lavfi -i "gradients=s=600x600:c0=$c1:c1=$c2:x0=0:y0=0:x1=600:y1=600" -frames:v 1 -y "$MUSICA/portada.png"
  for p in 1 2 3 4 5 6; do
    n=$((n + 1))
    ffmpeg -v error -f lavfi -i "sine=f=$((200 + n * 40)):d=$((90 + n * 7))" -i "$MUSICA/portada.png" -map 0 -map 1 -c:a libmp3lame -b:a 128k -c:v mjpeg -disposition:v attached_pic \
      -metadata title="Canción número $n" -metadata artist="$artista" -metadata album_artist="$artista" -metadata album="$album" -metadata track="$p" -y "$MUSICA/$album/$p.mp3"
  done
done
adb root > /dev/null; sleep 3; adb wait-for-device
adb push "$MUSICA/Mar de fondo" "$MUSICA/Tierra roja" /sdcard/Music/ > /dev/null
adb shell content call --method scan_volume --uri content://media --arg external_primary > /dev/null
adb shell settings put system screen_off_timeout 1800000

captura() {
  vivo
  adb exec-out screencap -p > "$SALIDA/$1.png"
  ffmpeg -v error -i "$SALIDA/$1.png" -vf scale=420:-1 -q:v 5 -y "$SALIDA/$1.jpg"
  echo "INICIO_CAPTURA $1"; base64 -w 2000 "$SALIDA/$1.jpg"; echo "FIN_CAPTURA"
}
# Toca lo que tenga ese texto o esa descripción. Con algo que se mueve sin parar, uiautomator puede no contestar: se intenta varias veces
tocar() {
  local punto=""
  for _ in 1 2 3 4; do
    adb shell uiautomator dump /sdcard/v.xml > /dev/null 2>&1
    adb pull /sdcard/v.xml "$SALIDA/v.xml" > /dev/null 2>&1
    punto=$(python3 - "$SALIDA/v.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try: raiz = ET.parse(sys.argv[1]).getroot()
except Exception: sys.exit()
for exacto in (True, False):
    for nodo in raiz.iter("node"):
        for t in (nodo.get("text", ""), nodo.get("content-desc", "")):
            if t == sys.argv[2] if exacto else sys.argv[2] in t:
                a, b, c, d = map(int, re.findall(r"\d+", nodo.get("bounds")))
                print((a + c) // 2, (b + d) // 2); sys.exit()
PY
)
    [ -n "$punto" ] && break
    sleep 2
  done
  if [ -z "$punto" ]; then echo "No encontré «$1»"; captura "no-encontre-$RANDOM"; return 1; fi
  # shellcheck disable=SC2086
  adb shell input tap $punto; sleep 3
}
abrir_con() { # tema, claro (true o false)
  adb shell am force-stop "$PAQUETE"
  local datos="/data/data/$PAQUETE/shared_prefs"
  local dueno; dueno=$(adb shell stat -c %U "/data/data/$PAQUETE" | tr -d '\r')
  adb shell "mkdir -p $datos && echo '<map><string name=\"elegido\">$1</string><boolean name=\"claro\" value=\"$2\" /></map>' > $datos/nepantla_temas.xml && chown -R $dueno:$dueno $datos && restorecon -R $datos"
  adb shell am start -W -n "$PAQUETE/.MainActivity" > /dev/null; sleep 10
}
# Qué suena, según Android
sesion() { adb shell dumpsys media_session | grep -A 25 "package=$PAQUETE" | grep -m 2 -E "state=PlaybackState|description=" | cut -c 1-170; }
