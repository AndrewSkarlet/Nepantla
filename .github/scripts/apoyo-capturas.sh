#!/usr/bin/env bash
# Lo común de los recorridos en el emulador (capturas.sh, fiesta.sh): música generada, y la app con el tema que se pida.
# Se incluye con «source».
set -uo pipefail
PAQUETE=com.project.nepantla
SALIDA="${SALIDA:-${RUNNER_TEMP:-/tmp}/capturas}"; mkdir -p "$SALIDA"
TEMAS="${TEMAS:-ninguno nepantlafy nepantlabuz nepantlamusic}"
MUSICA=$(mktemp -d)
source "$(dirname "$0")/comun-emulador.sh"

n=0
for disco in "Mar de fondo|Las Pruebas|0x1f6f8b|0xf2c14e" "Tierra roja|Los Tonos|0xb23a2e|0x2b1a3d"; do
  IFS='|' read -r album artista c1 c2 <<< "$disco"
  mkdir -p "$MUSICA/$album"
  ffmpeg -v error -f lavfi -i "gradients=s=600x600:c0=$c1:c1=$c2:x0=0:y0=0:x1=600:y1=600" -frames:v 1 -y "$MUSICA/portada.png"
  for p in 1 2 3 4 5 6; do
    n=$((n + 1))
    ffmpeg -v error -f lavfi -i "sine=f=$((200 + n * 40)):d=$((90 + n * 7))" -i "$MUSICA/portada.png" -map 0 -map 1 -c:a libmp3lame -b:a 128k -c:v mjpeg -disposition:v attached_pic \
      -metadata title="Canción número $n" -metadata artist="$artista" -metadata album_artist="$artista" -metadata album="$album" -metadata track="$p" -y "$MUSICA/$album/$p.mp3"
    # La primera, en FLAC y con letra (inventada para esto)
    if [ $n = 1 ]; then
      ffmpeg -v error -i "$MUSICA/$album/$p.mp3" -map 0 -c:a flac -c:v copy -disposition:v attached_pic -metadata genre="Rock" -metadata date="2026-08-07" \
        -metadata LYRICS="$(printf '[00:01.00]La marea trae tu voz\n[00:06.00]y la deja en mi ventana\n[00:12.00]Cuento barcos de papel\n[00:18.00]hasta que llega la mañana\n[00:24.00]Nada pesa si te quedas\n[00:30.00]nada duele si es verdad\n[00:40.00]La marea trae tu voz\n[00:50.00]y se la vuelve a llevar')" -y "$MUSICA/$album/$p.flac"
      rm "$MUSICA/$album/$p.mp3"
    fi
  done
done
adb root > /dev/null; sleep 3; adb wait-for-device
adb push "$MUSICA/Mar de fondo" "$MUSICA/Tierra roja" /sdcard/Music/ > /dev/null
adb shell content call --method scan_volume --uri content://media --arg external_primary > /dev/null
adb shell settings put system screen_off_timeout 1800000
# El emulador se atora a veces, y su «Process system isn't responding» tapa la app el resto del recorrido. Si se cierra Nepantla, se nota igual: se mira el registro
adb shell settings put global hide_error_dialogs 1

# Pone un .neptema propio y lo escoge: nombre, archivo
abrir_tema_propio() {
  adb shell am force-stop "$PAQUETE"
  local datos="/data/data/$PAQUETE/shared_prefs"
  local dueno; dueno=$(adb shell stat -c %U "/data/data/$PAQUETE" | tr -d '\r')
  python3 - "$1" "$2" > "$SALIDA/temas.xml" <<'PY'
import json, sys
from xml.sax.saxutils import escape
print(f'<map><string name="elegido">{sys.argv[1].lower()}</string><string name="guardados">{escape(json.dumps([open(sys.argv[2]).read()]))}</string></map>')
PY
  adb push "$SALIDA/temas.xml" "$datos/nepantla_temas.xml" > /dev/null
  adb shell "chown -R $dueno:$dueno $datos && restorecon -R $datos"
  adb shell am start -W -n "$PAQUETE/.MainActivity" > /dev/null; sleep "${ESPERA:-10}"
}
abrir_con() { # tema, claro (true o false)
  adb shell am force-stop "$PAQUETE"
  local datos="/data/data/$PAQUETE/shared_prefs"
  local dueno; dueno=$(adb shell stat -c %U "/data/data/$PAQUETE" | tr -d '\r')
  adb shell "mkdir -p $datos && echo '<map><string name=\"elegido\">$1</string><boolean name=\"claro\" value=\"$2\" /></map>' > $datos/nepantla_temas.xml && chown -R $dueno:$dueno $datos && restorecon -R $datos"
  adb shell am start -W -n "$PAQUETE/.MainActivity" > /dev/null; sleep "${ESPERA:-10}"
}
