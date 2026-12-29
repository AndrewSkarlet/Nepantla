#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: lo que cambió en la 0.31.0. No toca internet: el directorio de radio se queda en su aviso.
source "$(dirname "$0")/apoyo-capturas.sh"
atras() { for _ in $(seq "${1:-1}"); do adb shell input keyevent KEYCODE_BACK; sleep 2; done; }
bajar() { adb shell input swipe 540 1700 540 "${1:-600}" 400; sleep 2; }
mantener() { eval "$(declare -f tocar | sed 's/tocar ()/tocar_largo ()/; s/adb shell input tap \$punto/adb shell input swipe $punto $punto 1200/')"; tocar_largo "$1"; }
# Un álbum de dos discos
D="$MUSICA/doble"; mkdir -p "$D"
for i in 1 2 3 4; do ffmpeg -v error -f lavfi -i "sine=f=$((300 + i * 50)):d=60" -i "$MUSICA/portada.png" -map 0 -map 1 -c:a libmp3lame -b:a 128k -c:v mjpeg -disposition:v attached_pic -metadata title="Pista doble $i" -metadata artist="Las Pruebas" -metadata album_artist="Las Pruebas" -metadata album="Doble" -metadata disc="$(((i + 1) / 2))/2" -metadata track="$(((i - 1) % 2 + 1))" -y "$D/$i.mp3"; done
adb push "$D" /sdcard/Music/ > /dev/null
adb shell content call --method scan_volume --uri content://media --arg external_primary > /dev/null; sleep 3

abrir_con ninguno false; captura "a1-inicio"
adb shell input motionevent DOWN 800 800; for x in 700 600 500 400; do adb shell input motionevent MOVE $x 800; done; sleep 1; captura "a2-inicio-a-la-mitad"
adb shell input motionevent UP 400 800; sleep 3; captura "a3-inicio-siguiente"
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1"; sleep 4
mantener "Canción número 2" && captura "b1-seleccion"
adb shell input swipe 540 900 540 700 300; sleep 2; captura "b2-seleccion-plegada"
tocar "1 seleccionado" && tocar "Seleccionar todo" && captura "b3-seleccion-todas"; tocar "Salir de la selección" && captura "b4-sin-seleccion"
tocar "Listas" && mantener "Favoritas" && captura "b5-listas-elegidas"; tocar "Salir de la selección"
tocar "Álbumes" && tocar "Doble" && { sleep 2; captura "c1-discos"; bajar 1000; captura "c2-discos-abajo"; mantener "Pista doble 2" && captura "c3-disco-seleccion"; }
abrir_con ninguno false
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1"; adb shell input tap 400 1995; sleep 4
adb shell input keyevent KEYCODE_MEDIA_PAUSE; sleep 2
tocar "Más opciones"; tocar "Compartir la letra" && { sleep 3; captura "d1-letra"; tocar "Estilo" && captura "d2-letra-estilo"; adb shell input swipe 540 1950 540 1750 300; sleep 2; captura "d3-letra-estilo-abajo"; }
atras; captura "e0-reproductor"
# A medio camino, con el dedo puesto: el emulador es lento para verlo en video
arrastrar() { # nombre, desde, y las alturas donde se mira
  adb shell input motionevent DOWN 540 "$2"; local k=0 y
  for y in "${@:3}"; do adb shell input motionevent MOVE 540 "$y"; sleep 1; k=$((k + 1)); captura "$1-$k"; done
  adb shell input motionevent UP 540 "$y"; sleep 3
}
tocar "Altavoz" && { captura "k1-cadena"; tocar "Remuestreador" && captura "k2-cadena-abierta"; bajar 900; captura "k3-cadena-abajo"; }; atras
arrastrar "e1-fila-sube" 1450 1350 1100 800 500; captura "e2-fila"
arrastrar "e3-fila-baja" 480 600 850 1150 1500; captura "e4-de-vuelta"
abrir_con ninguno false
tocar "Ajustes"; tocar "AndrewDev" && tocar "Compartir perfil" && { sleep 3; captura "f1-perfil"; tocar "Álbumes" && captura "f2-perfil-albumes"; tocar "Estilo" && captura "f3-perfil-estilo"; tocar "Cuadrada" && captura "f4-perfil-cuadrada"; }
abrir_con ninguno false
tocar "Ajustes"; tocar "Apariencia" && { captura "g1-apariencia"; bajar 1300; captura "g2-apariencia-abajo"; adb shell input swipe 900 1200 300 1200 300; sleep 2; captura "g3-apariencia-de-lado"; }
atras; bajar 1200; captura "g4-ajustes-abajo"
tocar "Sonido" && bajar 1200; captura "h1-sonido-abajo"
tocar "Ecualizador y efectos" && { captura "h2-ecualizador"; bajar 1200; captura "h3-ajustes-rapidos"; tocar "Rock" && captura "h4-rock"; }
atras; tocar "Radio" && captura "i1-radio"
tocar "Buscar estaciones por nombre"; adb shell input text "jazz"; sleep 2; captura "i2-radio-busca"; adb shell input keyevent KEYCODE_ENTER; sleep 2; captura "i2b-sin-teclado"
tocar "Buscar en internet" && captura "i3-radio-aviso"
adb shell cmd uimode night yes; abrir_con ninguno false; captura "j1-inicio-noche"
tocar "Biblioteca" && tocar "Canciones" && mantener "Canción número 2" && captura "j2-seleccion-noche"; adb shell cmd uimode night no
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
