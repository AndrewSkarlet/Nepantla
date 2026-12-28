#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: el modo fiesta de verdad. Primero toca el emulador, y dos invitados (FiestaEnEmuladorTest, en esta PC) piden
# canciones y mandan una suya; después al revés, el emulador es el invitado. Se hablan por la red del emulador, con TLS y todo.
source "$(dirname "$0")/apoyo-capturas.sh"
export NEPANTLA_FIESTA; NEPANTLA_FIESTA=$(mktemp -d)
ffmpeg -v error -f lavfi -i "sine=f=330:d=40" -c:a libmp3lame -b:a 128k -metadata title="La que manda Luis" -metadata artist="Luis" -y "$NEPANTLA_FIESTA/prestada.mp3"
chmod +x gradlew
# Se compila antes, y la app va sin animaciones: con el procesador ocupado, uiautomator no contesta (null root node). ANIMADA=si las deja
./gradlew compileDebugUnitTestKotlin --console=plain > "$SALIDA/compila.txt" 2>&1 || { tail -40 "$SALIDA/compila.txt"; exit 1; }
./gradlew testDebugUnitTest --tests '*FiestaEnEmuladorTest*' --console=plain > "$SALIDA/invitados.txt" 2>&1 &
INVITADOS=$!
terminar() { echo "::error::$1"; tail -60 "$SALIDA/invitados.txt"; adb logcat -d -s NepantlaRed AndroidRuntime | tail -80; exit 1; }
# Espera a que la prueba deje un archivo
espera() { for _ in $(seq 1 "$2"); do [ -e "$NEPANTLA_FIESTA/$1" ] && return 0; kill -0 "$INVITADOS" 2> /dev/null || break; sleep 1; done; captura "sin-$1"; terminar "Los invitados no llegaron a «$1»"; }

# ----- El emulador toca -----
if [ "${ANIMADA:-no}" != si ]; then
  adb shell am force-stop "$PAQUETE"; D="/data/data/$PAQUETE/shared_prefs"; U=$(adb shell stat -c %U "/data/data/$PAQUETE" | tr -d '\r')
  adb shell "mkdir -p $D && echo '<map><boolean name=\"animaciones\" value=\"false\" /></map>' > $D/nepantla_ajustes.xml && chown -R $U:$U $D && restorecon -R $D"
fi
abrir_con ninguno false
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1"
tocar "Ajustes" && tocar "Conectar teléfonos" && tocar "Modo fiesta" && captura "fiesta-1-pestana"
tocar "Empezar una fiesta"; sleep 4; captura "fiesta-2-empieza"
CODIGO=""
for _ in 1 2 3 4 5 6 7 8; do ver && CODIGO=$(grep -oE 'Código [0-9]( [0-9]){5}' "$SALIDA/v.xml" | tr -cd '0-9'); [ -n "$CODIGO" ] && break; sleep 1; done
[ ${#CODIGO} = 6 ] || terminar "Sin código en la pantalla"
adb shell ip -4 addr | grep inet
adb emu redir add tcp:47815:47815
espera listo 600
echo "$CODIGO" > "$NEPANTLA_FIESTA/codigo.tmp"; mv "$NEPANTLA_FIESTA/codigo.tmp" "$NEPANTLA_FIESTA/codigo"
espera pedidas 60; sleep 2; captura "fiesta-3-invitados"
adb shell input swipe 540 1800 540 700 400; sleep 2; captura "fiesta-4-abajo"
tocar "Abierta" && captura "fiesta-4b-abierta"; tocar "Por turnos"
tocar "Ver la fila" && captura "fiesta-5-fila"
# El centro de lo que tiene esa descripción
centro() { ver; grep -oE "content-desc=\"$1\"[^>]*bounds=\"[^\"]+\"" "$SALIDA/v.xml" | head -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"/\1 \2 \3 \4/' | awk '{print int(($1+$3)/2), int(($2+$4)/2)}'; }
# La última, arrastrada hasta arriba; y de vuelta a los turnos
read -r X Y1 <<< "$(centro "Acomodar Canción número 7")"; read -r _ Y2 <<< "$(centro "Acomodar Canción número 5")"
adb shell input draganddrop "$X" "$Y1" "$X" "$((Y2 - 40))" 1500; sleep 2; captura "fiesta-5b-acomodada"
ver; grep -q "como las acomodaste" "$SALIDA/v.xml" || terminar "No se acomodó la fila"
[ "$(centro "Acomodar Canción número 7" | cut -d' ' -f2)" -lt "$(centro "Acomodar Canción número 5" | cut -d' ' -f2)" ] || terminar "La canción no quedó arriba"
tocar "Volver a los turnos"; ver; grep -q "Siguen, por turnos" "$SALIDA/v.xml" || terminar "No volvió a los turnos"
# La primera pudo acabar sola: se pasa hasta la de Luis, sin contar cuántas
for _ in 1 2 3; do sesion | grep -q "La que manda Luis" && break; adb shell cmd media_session dispatch next; sleep 4; done; sleep 2; captura "fiesta-6-suena-la-prestada"; sesion
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input swipe 540 700 540 1900 300; sleep 2
tocar "Compartir invitación" && captura "fiesta-7-invitacion"
tocar "Compartir animada"; sleep 12; captura "fiesta-8-compartir"
DATOS="/data/data/$PAQUETE/cache/informes"; adb shell ls -la "$DATOS"; adb pull "$DATOS/Fiesta en Nepantla.gif" "$NEPANTLA_FIESTA/invitacion.gif"
adb shell input keyevent KEYCODE_BACK; sleep 3; tocar "Atrás"
# Por la orilla y despacio: empezando sobre un botón, el emulador lento lo tomaba como un toque
for _ in 1 2 3 4 5 6 7 8; do adb shell input swipe 40 1800 40 500 600; sleep 1; ver && grep -q '"Terminar la fiesta"' "$SALIDA/v.xml" && break; done; adb shell input swipe 40 1800 40 500 600; sleep 2; captura "fiesta-8b-abajo"
tocar "Terminar la fiesta" && captura "fiesta-9-terminar" && tocar "Terminar"; captura "fiesta-10-termino"; sesion
touch "$NEPANTLA_FIESTA/terminada"
espera olvidados 40

# ----- El emulador es el invitado -----
tocar "Cerrar"
espera enlace 60
adb shell "am start -W -a android.intent.action.VIEW -d '$(cat "$NEPANTLA_FIESTA/enlace")'" > /dev/null; sleep 3; captura "invitado-1-pregunta"
tocar "Entrar"; espera entro 60; sleep 4; captura "invitado-2-su-musica"
tocar "Poner" && captura "invitado-3-puesta"
tocar "Mi teléfono" && tocar "Enviar" && captura "invitado-4-mi-telefono"
tocar "La fila" && captura "invitado-5-fila"
espera recibida 60
touch "$NEPANTLA_FIESTA/acabar"; sleep 5; captura "invitado-6-termino"
wait "$INVITADOS" || terminar "Falló la prueba de los invitados"
grep -E "PASSED|FAILED|Fiesta" "$SALIDA/invitados.txt" | head
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante la fiesta"; adb logcat -d -b crash | tail -80; exit 1
fi
adb logcat -d -s NepantlaRed | tail -40
