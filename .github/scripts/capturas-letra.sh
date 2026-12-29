#!/usr/bin/env bash
# Guion corto para abrir-en-emulador.sh: la revisión de calidad hasta el final, compartir la letra, «Recordar para esta canción» y la lupa de Ajustes, sin recorrer lo demás.
source "$(dirname "$0")/apoyo-capturas.sh"

abrir_con ninguno false
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1"; sleep 5; adb shell input tap 400 1995; sleep 5
# En pausa, para que no pase a otra. Aquí el motor corre traducido y tarda mucho más que en un teléfono
adb shell input keyevent KEYCODE_MEDIA_PAUSE; sleep 2
if tocar "HR"; then
  t=$SECONDS; while [ $((SECONDS - t)) -lt 480 ]; do sleep 10; ver && ! grep -q "Revisando" "$SALIDA/v.xml" && grep -q "Archivo original" "$SALIDA/v.xml" && break; done
  echo "La revisión duró unos $((SECONDS - t)) s"; captura "q1-calidad"; adb shell input swipe 540 1900 540 900 400; sleep 2; captura "q2-calidad-abajo"
  adb shell input keyevent KEYCODE_BACK; sleep 2
fi
tocar "Más opciones"
tocar "Compartir la letra" && { sleep 3; captura "10r-letra"; tocar "Estilo" && captura "10s-letra-estilo"; tocar "Ancha" && tocar "Claro" && captura "10t-letra-ancha"; tocar "Cuadrada" && tocar "Al centro" && captura "10u-letra-cuadrada"; }
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell input keyevent KEYCODE_MEDIA_NEXT; sleep 3
tocar "Más opciones"
tocar "Velocidad y tono" && { captura "10h-velocidad"; tocar "Recordar para esta canción"; tocar "1.25x"; captura "10i-velocidad-recordada"; }
for _ in 1 2; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
# Al final: el teclado tapa las pestañas
tocar "Ajustes"; tocar "Buscar un ajuste"; sleep 1; adb shell input text "audifonos"; sleep 2; captura "10y-lupa-ajustes"
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
