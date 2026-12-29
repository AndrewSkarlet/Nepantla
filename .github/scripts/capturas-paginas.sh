#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: las páginas y hojas que capturas-rediseno.sh no abre (0.30.0): Inicio, filtros, audiolibros, listas y calidad. Ajustes, en capturas-ajustes.sh.
source "$(dirname "$0")/apoyo-capturas.sh"
atras() { for _ in $(seq "${1:-1}"); do adb shell input keyevent KEYCODE_BACK; sleep 2; done; }
bajar() { adb shell input swipe 540 1700 540 "${1:-600}" 400; sleep 2; }
subir() { adb shell input swipe 540 700 540 1800 200; sleep 1; adb shell input swipe 540 700 540 1800 200; sleep 2; }

# La misma búsqueda de «tocar», con el dedo un segundo encima
mantener() { eval "$(declare -f tocar | sed 's/tocar ()/tocar_largo ()/; s/adb shell input tap \$punto/adb shell input swipe $punto $punto 1200/')"; tocar_largo "$1"; }

# Un libro de dos partes, hecho con tonos. En Audiobooks, Android lo marca solo
L="$MUSICA/libro"; mkdir -p "$L"
for p in 1 2; do ffmpeg -v error -f lavfi -i "sine=f=$((150 + p * 30)):d=600" -c:a libmp3lame -b:a 64k -metadata title="Capítulo $p" -metadata artist="Quien narra" -metadata album="El libro de prueba" -metadata track="$p" -y "$L/$p.mp3"; done
adb shell mkdir -p /sdcard/Audiobooks; adb push "$L" /sdcard/Audiobooks/ > /dev/null
adb shell content call --method scan_volume --uri content://media --arg external_primary > /dev/null; sleep 3

abrir_con ninguno false; captura "a1-inicio"
adb shell input swipe 900 800 200 800 300; sleep 3; captura "a2-inicio-siguiente-mezcla"
bajar 500; captura "a3-inicio-abajo"
tocar "Radio" && tocar "Audiolibros" && captura "b1-audiolibros"
tocar "El libro de prueba" && { sleep 4; captura "b2-libro-sonando"; }
adb shell input tap 400 1995; sleep 4; captura "b3-reproductor-libro"
# A la mitad de la barra, para que «sigue donde iba» se note
tocar "Más opciones" && tocar "Marcas del audiolibro" && { sleep 1; captura "b4-marcas"; tocar "Poner marca en" && captura "b5-marca-puesta"; }
atras 2; sleep 20
abrir_con ninguno false; captura "b6-inicio-con-libro"
tocar "Radio" && tocar "Audiolibros" && captura "b7-libro-empezado"
tocar "El libro de prueba" && { sleep 4; echo "Al retomar el libro:"; sesion; captura "b8-libro-retomado"; }
tocar "Biblioteca" && tocar "Canciones" && tocar "Ordenar y filtrar" && captura "c1-ordenar-y-filtrar"
bajar; tocar "Rock" && captura "c2-genero-elegido"; tocar "Más filtros" && { bajar 400; captura "c3-mas-filtros"; }
atras; captura "c4-canciones-filtradas"
abrir_con ninguno false
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1"; sleep 5; adb shell input tap 400 1995; sleep 5
tocar "HR" && { captura "d1-calidad"; sleep 75; captura "d2-calidad-lista"; }; atras
tocar "Salida de audio" && captura "d3-donde-suena"; atras
mantener "Repetición: " && captura "d4-al-terminar"; atras 2
tocar "Listas" && tocar "Agregar una lista" && tocar "Nueva lista" && { adb shell input text "Noche"; sleep 1; tocar "Crear"; sleep 2; }
tocar "Noche" && { captura "e1-lista"; tocar "Editar lista" && captura "e3-editar-lista"; }
abrir_con ninguno false
tocar "Biblioteca" && tocar "Listas" && tocar "Más escuchadas" && { captura "e3b-lista-llena"; tocar "Más opciones" && captura "e3c-menu-lista"; }
abrir_con ninguno false
tocar "Biblioteca" && tocar "Artistas" && tocar "Las Pruebas" && tocar "Más opciones" && captura "e4-menu-artista"; atras 2
tocar "Radio" && tocar "Agregar estación" && captura "e5-estacion"; atras 2
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
