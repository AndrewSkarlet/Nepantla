#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: enciende los visualizadores en Ajustes y captura cada uno sonando y en pausa.
# El sonido del emulador se descarta, pero la app lo entrega igual, y con él se mueven.
set -uo pipefail
PAQUETE=com.project.nepantla
SALIDA="${SALIDA:-${RUNNER_TEMP:-/tmp}/capturas}"; mkdir -p "$SALIDA"
MUSICA=$(mktemp -d)
source "$(dirname "$0")/comun-emulador.sh"

# Bombo a 128 por minuto a la izquierda y más flojo a la derecha, con un acorde y ruido: se tiene que notar en los dos VU
ffmpeg -v error -f lavfi -i "gradients=s=1200x1200:c0=0xff5a3c:c1=0x2a6bff:x0=0:y0=0:x1=1200:y1=1200:n=2" -frames:v 1 -y "$MUSICA/portada.png"
B='sin(2*PI*58*t)*exp(-9*mod(t,0.46875))*0.75'; A='0.07*(sin(2*PI*220*t)+sin(2*PI*554*t)+sin(2*PI*1318*t)+sin(2*PI*3520*t))'; R='(random(0)-0.5)*0.5*exp(-30*mod(t+0.234,0.46875))'
# Una línea cada 4 segundos, sin tiempos por palabra
LETRA=$(for i in $(seq 0 59); do printf '[%02d:%02d.00]Esta es la línea %d de la letra\n' $((i * 4 / 60)) $((i * 4 % 60)) "$i"; done)
ffmpeg -v error -f lavfi -i "aevalsrc=exprs='$B+$A+$R|0.35*($B)+$A+$R':s=48000:d=240" -i "$MUSICA/portada.png" -map 0 -map 1 -c:a flac -sample_fmt s16 -c:v mjpeg -disposition:v attached_pic -metadata LYRICS="$LETRA" \
  -metadata title="Ritmo de prueba" -metadata artist="Los Tonos" -metadata album="Visualizadores" -y "$MUSICA/ritmo.flac" || exit 1
adb root > /dev/null; sleep 3; adb wait-for-device
adb shell mkdir -p /sdcard/Music/Visualizadores; adb push "$MUSICA/ritmo.flac" /sdcard/Music/Visualizadores/ > /dev/null
# Una imagen para escoger: verde, que no se confunde con la portada
ffmpeg -v error -f lavfi -i "testsrc2=s=900x1600,hue=h=90" -frames:v 1 -y "$MUSICA/mia.png"; adb shell mkdir -p /sdcard/Pictures; adb push "$MUSICA/mia.png" /sdcard/Pictures/ > /dev/null
adb shell content call --method scan_volume --uri content://media --arg external_primary > /dev/null
adb shell settings put system screen_off_timeout 1800000
# El aviso de pantalla completa de Android tapa media pantalla y no deja deslizar
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell am force-stop $PAQUETE; adb shell am start -W -n "$PAQUETE/.MainActivity" > /dev/null; sleep 10

tocar "Ajustes"; for _ in 1 2; do adb shell input swipe 540 1700 540 500 400; sleep 2; done
tocar "Visualizadores y otras apps" || exit 1
for v in "Tu imagen" "Agujero negro" "Bandas"; do tocar "$v"; done
captura "extensiones"
adb shell input swipe 540 1700 540 700 400; sleep 2; tocar "Chispas"; tocar "General"; captura "extensiones-opciones"

# Con un visualizador abierto el emulador dibuja un cuadro por segundo, y uiautomator no contesta: lo que se escoge se escribe en los ajustes con
# la app cerrada, y dentro del visualizador se toca por coordenadas (1080 × 2400)
AJUSTES=/data/data/$PAQUETE/shared_prefs/nepantla_ajustes.xml
ajustar() { # texto|boolean clave valor
  local linea="<string name=\"$2\">$3</string>"
  [ "$1" = texto ] || linea="<boolean name=\"$2\" value=\"$3\" />"
  adb shell cat $AJUSTES | tr -d '\r' | grep -v "name=\"$2\"" | sed "s#</map>#$linea\n</map>#" > "$MUSICA/ajustes.xml"
  adb push "$MUSICA/ajustes.xml" /data/local/tmp/ajustes.xml > /dev/null
  # Con cat el archivo sigue siendo de la app: uno nuevo sería de root, y no lo podría leer
  adb shell "cat /data/local/tmp/ajustes.xml > $AJUSTES"
}
cerrar_app() { sleep 2; adb shell am force-stop $PAQUETE; sleep 1; }
abrir_reproductor() {
  adb shell am start -W -n "$PAQUETE/.MainActivity" > /dev/null; sleep 8
  tocar "Biblioteca" && tocar "Canciones" && tocar "Ritmo de prueba" && adb shell input tap 400 1995 && sleep 4
}
abrir_visualizador() { abrir_reproductor && tocar "Más opciones" && tocar "Visualizador"; }
OPCIONES="980 208"; IMAGEN="853 208"; EN_MEDIO="540 700"

abrir_visualizador || exit 1
captura "aviso"; sleep 10; captura "sin-controles"
# Las fotos tapan la pantalla más de lo que tardan en irse los controles: así se perdía la imagen escogida
adb shell input tap $EN_MEDIO; sleep 3; adb shell input tap $IMAGEN; sleep 10; captura "fotos"
tocar "Photo taken"; sleep 12; captura "imagen-escogida"
adb shell input tap $EN_MEDIO; sleep 3; adb shell input tap $OPCIONES; sleep 8; captura "opciones"
cerrar_app; adb shell rm -f /data/data/$PAQUETE/files/visualizador.jpg
# «Siempre activado»: en el reproductor, con los controles y a los 5 segundos sin ellos
ajustar boolean visual_siempre true
for v in imagen agujero; do
  ajustar texto visual_ultimo $v; abrir_reproductor; captura "siempre-$v-1"; sleep 12; captura "siempre-$v-2"
  adb shell input tap $EN_MEDIO; sleep 3; captura "siempre-$v-3-tocado"; [ $v = agujero ] || cerrar_app
done
cerrar_app; ajustar boolean visual_siempre false
# El último fue el agujero, y las partículas son de «Tu imagen»
ajustar texto visual_ultimo imagen
for t in CHISPAS LLUVIA ARENA NIEVE; do
  ajustar texto visual_particulas $t; abrir_visualizador; sleep 12; captura "particulas-$t-1"; sleep 3; captura "particulas-$t-2"; cerrar_app
done
for v in agujero bandas; do
  ajustar texto visual_ultimo $v; abrir_visualizador; sleep 10; captura "$v-1"; sleep 4; captura "$v-2"
  [ $v = bandas ] || cerrar_app
done
# Un atrás avisa; el segundo sale
adb shell input keyevent KEYCODE_BACK; sleep 2; captura "atras-1"; sleep 4
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 5; captura "atras-2"
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
