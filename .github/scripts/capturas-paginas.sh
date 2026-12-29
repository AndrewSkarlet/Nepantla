#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: las páginas y hojas que capturas-rediseno.sh no abre (0.30.0): Inicio, filtros, audiolibros, calidad, Ajustes por dentro y el modo oscuro.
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
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1" && adb shell input tap 400 1995; sleep 4
tocar "SQ" && { captura "d1-calidad"; sleep 12; captura "d2-calidad-lista"; }; atras
tocar "Salida de audio" && captura "d3-donde-suena"; atras
mantener "Repetición: " && captura "d4-al-terminar"; atras 2
tocar "Listas" && tocar "Agregar una lista" && tocar "Nueva lista" && { adb shell input text "Prueba"; sleep 1; tocar "Crear"; sleep 2; }
tocar "Prueba" && { captura "e1-lista"; tocar "Más opciones" && captura "e2-menu-lista"; tocar "Editar lista" && captura "e3-editar-lista"; }
abrir_con ninguno false
tocar "Biblioteca" && tocar "Artistas" && tocar "Las Pruebas" && tocar "Más opciones" && captura "e4-menu-artista"; atras 2
tocar "Radio" && tocar "Agregar estación" && captura "e5-estacion"; atras 2
tocar "Sonido" && bajar 300; tocar "Bits y frecuencia" && captura "f1-bits-y-frecuencia"; atras
tocar "Detalles técnicos" && { captura "f2-detalles-tecnicos"; tocar "Remuestreador" && captura "f3-remuestreador"; atras; }
pagina() { abrir_con ninguno false; tocar "Ajustes"; [ "$2" = abajo ] && bajar 500; tocar "$1"; } # fila, arriba o abajo
pagina "Luz, tema y color" arriba && captura "g1-apariencia"; bajar; captura "g2-apariencia-abajo"; subir
tocar "Ver todos los temas" && { captura "g3-temas"; tocar "NepantlaBuz" && { sleep 2; captura "g4-tema-con-widget"; }; }
pagina "Visualizador, video" arriba && { captura "g5-mientras-suena"; bajar; captura "g6-mientras-suena-abajo"; }
pagina "Carpetas, artistas" arriba && { captura "g7-biblioteca"; bajar; captura "g8-biblioteca-abajo"; subir; tocar "Carpetas elegidas" && captura "g9-carpetas"; }
pagina "Carpetas, artistas" arriba && { bajar; tocar "Analizar mi música" && { captura "h1-analizar"; bajar; captura "h2-analizar-abajo"; tocar "Corregir ritmo y tono" && captura "h3-corregir"; tocar "Canción número 1" && captura "h4-corregir-una"; }; }
pagina "Otros teléfonos" arriba && { captura "h5-juntos"; bajar; captura "h6-juntos-abajo"; }
pagina "Guarda y restaura" abajo && { captura "h7-respaldo"; tocar "Cada semana" && captura "h8-respaldo-semanal"; bajar; captura "h9-respaldo-abajo"; }
pagina "De otras apps" abajo && captura "i1-extensiones"
pagina "Versiones, ayuda" abajo && { captura "i2-acerca-de"; bajar 300; captura "i3-acerca-de-abajo"; tocar "Tecnologías" && captura "i4-tecnologias"; atras; tocar "Reportar un problema" && captura "i5-reportar"; }

# De noche: los botones sin elegir se tienen que ver
adb shell cmd uimode night yes
pagina "Luz, tema y color" arriba && captura "n1-apariencia-noche"
pagina "Carpetas, artistas" arriba && tocar "Puntuar canciones" && captura "n2-puntuar-noche"
tocar "Sonido" && captura "n3-sonido-noche"
tocar "Biblioteca" && tocar "Canciones" && tocar "Ordenar y filtrar" && captura "n4-filtros-noche"
adb shell cmd uimode night no
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
