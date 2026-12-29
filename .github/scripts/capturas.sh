#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: música generada (tonos y portadas de colores), y capturas de Canciones y de un álbum con cada tema.
# Las capturas salen en el registro, en base64 entre marcas, para poder verlas con solo leerlo; también quedan en $SALIDA.
source "$(dirname "$0")/apoyo-capturas.sh"

# «Fin de la canción» con la pantalla apagada: ahí la pantalla suelta su control del reproductor, y nunca pausaba
abrir_con ninguno false
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1" && adb shell input tap 400 1995 && sleep 4 && captura "temporizador-1-reproductor"
if tocar "Más opciones" && tocar "Temporizador" && tocar "Al terminar la canción"; then
  captura "temporizador-2-puesto"; adb shell input keyevent KEYCODE_SLEEP
  echo "Al apagar la pantalla:"; sesion
  sleep 60; echo "Al minuto:"; sesion
  sleep 60; echo "A los dos minutos (la canción dura 97 s):"; sesion
  sesion | grep -qE "state=(PLAYING|3)" && FALLO_TEMPORIZADOR=1
  adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard; sleep 3; captura "temporizador-3-despues"
fi
[ -z "${FALLO_TEMPORIZADOR:-}" ] || { echo "::error::El temporizador no pausó con la pantalla apagada"; exit 1; }

for tema in $TEMAS; do
  abrir_con "$tema" false
  captura "$tema-1-inicio"
  tocar "Biblioteca" && tocar "Canciones" && captura "$tema-2-canciones"
  tocar "Canción número 3" && captura "$tema-3-canciones-sonando"
  tocar "Álbumes" && tocar "Tierra roja" && captura "$tema-4-album"
  tocar "Canción número 7" && captura "$tema-5-album-sonando"
  adb shell input swipe 540 1800 540 700 400; sleep 2; captura "$tema-6-album-abajo"
done
case " $TEMAS " in *" nepantlafy "*) abrir_con nepantlafy true; captura "nepantlafy-7-claro" ;; esac
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
