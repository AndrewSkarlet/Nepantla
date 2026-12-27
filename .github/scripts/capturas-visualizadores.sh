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
adb shell input swipe 540 1700 540 700 400; sleep 2; tocar "Fuego"; tocar "General"; captura "extensiones-opciones"
tocar "Biblioteca" && tocar "Canciones" && tocar "Ritmo de prueba" && adb shell input tap 400 1995 && sleep 4
tocar "Más opciones" && captura "menu" && tocar "Visualizador" || exit 1
captura "aviso"; sleep 5; captura "sin-controles"
# Las fotos tapan la pantalla más de lo que tardan en irse los controles: así se perdía la imagen escogida
adb shell input tap 540 700; sleep 1; tocar "Escoger la imagen"; sleep 8; captura "fotos"
adb shell input tap 170 1150; sleep 4; captura "imagen-escogida"
adb shell input tap 540 700; sleep 1; tocar "Opciones del visualizador" && captura "opciones"
for t in Chispas Lluvia Arena Nieve; do
  tocar "$t"; adb shell input keyevent KEYCODE_BACK; sleep 3; captura "particulas-$t"
  adb shell input tap 540 700; sleep 1; tocar "Opciones del visualizador"
done
tocar "Fuego"; tocar "Volver a la portada"; adb shell input keyevent KEYCODE_BACK; sleep 2; captura "portada-otra-vez"
adb shell input tap 540 700; sleep 1
for v in imagen agujero bandas; do
  captura "$v-1-controles"; sleep 6; captura "$v-2"; sleep 1; captura "$v-3"
  adb shell dumpsys gfxinfo $PAQUETE | grep -E "Total frames|Janky frames:|50th|90th" ; adb shell dumpsys gfxinfo $PAQUETE reset > /dev/null
  adb shell input swipe 950 900 100 900 2500; sleep 6
done
# «Siempre activado»: en el reproductor, con los controles y a los 5 segundos sin ellos
adb shell input tap 540 700; sleep 1; tocar "Opciones del visualizador"; tocar "Siempre activado"; captura "siempre-opcion"
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 0.3; adb shell input keyevent KEYCODE_BACK; sleep 1; captura "siempre-1-controles"
sleep 9; captura "siempre-2-solo"; adb shell input tap 540 700; sleep 1; captura "siempre-3-tocado"
tocar "Más opciones" && tocar "Visualizador"
# En pausa todo baja y los controles se quedan
adb shell input keyevent KEYCODE_MEDIA_PAUSE; sleep 3; captura "bandas-4-pausa"
# Un atrás avisa; el segundo sale
adb shell input keyevent KEYCODE_BACK; sleep 1; captura "atras-1"
adb shell input keyevent KEYCODE_BACK; sleep 0.3; adb shell input keyevent KEYCODE_BACK; sleep 2; captura "atras-2"
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
