#!/usr/bin/env bash
# Guion corto para abrir-en-emulador.sh: compartir la letra, «Recordar para esta canción» y la lupa de Ajustes, sin recorrer lo demás.
source "$(dirname "$0")/apoyo-capturas.sh"

abrir_con ninguno false
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1" && adb shell input tap 400 1995; sleep 4
tocar "Más opciones"
tocar "Compartir letra" && { sleep 3; captura "10r-letra"; tocar "Estilo" && captura "10s-letra-estilo"; tocar "Ancha" && tocar "Claro" && captura "10t-letra-ancha"; tocar "Cuadrada" && tocar "Al centro" && captura "10u-letra-cuadrada"; }
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell input keyevent KEYCODE_MEDIA_NEXT; sleep 3
tocar "Más opciones"
tocar "Velocidad y tono" && { captura "10h-velocidad"; tocar "Recordar para esta canción"; tocar "1.25x"; captura "10i-velocidad-recordada"; }
for _ in 1 2; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
# Al final: el teclado tapa las pestañas
tocar "Ajustes"; adb shell input tap 540 430; sleep 3; adb shell input text "audifonos"; sleep 2; captura "10y-lupa-ajustes"
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
