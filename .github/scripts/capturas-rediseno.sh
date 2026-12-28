#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: recorre las pantallas del rediseño (docs/ESTADO-rediseno.md) con música generada, de día, de noche y con un tema.
source "$(dirname "$0")/apoyo-capturas.sh"

abrir_con ninguno false
captura "1-inicio-sin-sonar"
tocar "Sonido" && captura "2-sonido-sin-sonar"
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1" && captura "3-canciones-sonando"
tocar "Listas" && captura "4-listas"
tocar "Favoritas" && captura "4b-lista-abierta"; adb shell input keyevent KEYCODE_BACK; sleep 2
tocar "Radio" && captura "5-radio"
tocar "Sonido" && captura "6-sonido"
adb shell input swipe 540 1700 540 500 400; sleep 2; captura "7-sonido-abajo"
for p in "Ecualizador y efectos" "Estilo" "Volumen parejo" "Cambio de canción" "Audífonos" "Mis dispositivos" "Detalles técnicos"; do
  # Lo de abajo queda detrás del mini reproductor hasta que se desliza
  [ "$p" = "Audífonos" ] && { adb shell input swipe 540 1700 540 300 400; sleep 2; }
  tocar "$p" && captura "8-$(echo "$p" | tr ' ' '-')"
  adb shell input keyevent KEYCODE_BACK; sleep 2
done
tocar "Audífonos" && tocar "Mis audífonos" && captura "8b-mis-audifonos"
for _ in 1 2 3; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
tocar "Ajustes" && captura "9-ajustes"
adb shell input swipe 540 1700 540 500 400; sleep 2; captura "10-ajustes-abajo"
adb shell input swipe 540 700 540 1700 400; sleep 2
# «Biblioteca» es también una pestaña: se toca por lo que dice su fila
tocar "Carpetas y artistas" && tocar "Puntuar canciones" && tocar "Estrellas" && captura "10b-puntuar"
tocar "Me gusta o no" && captura "10c-puntuar-gusta"; tocar "Estrellas"
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1" && adb shell input tap 400 1995 && sleep 4
tocar "4 estrellas" && captura "10d-reproductor-estrellas"
adb shell input keyevent KEYCODE_BACK; sleep 2; captura "10e-canciones-estrellas"
tocar "Inicio" && captura "11-inicio-sonando"
tocar "Juntos: otros" && captura "12-juntos"; adb shell input keyevent KEYCODE_BACK; sleep 2
tocar "Buscar en tu música" && captura "13-busqueda"
adb shell cmd uimode night yes; abrir_con ninguno false; captura "14-inicio-noche"; tocar "Sonido" && captura "15-sonido-noche"; tocar "Biblioteca" && captura "15b-biblioteca-noche"; adb shell cmd uimode night no
abrir_con nepantlabuz false; captura "16-con-tema"
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
