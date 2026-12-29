#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: Sonido y Ajustes por dentro, y el modo oscuro.
source "$(dirname "$0")/apoyo-capturas.sh"
atras() { for _ in $(seq "${1:-1}"); do adb shell input keyevent KEYCODE_BACK; sleep 2; done; }
bajar() { adb shell input swipe 540 1700 540 "${1:-600}" 400; sleep 2; }
subir() { adb shell input swipe 540 700 540 1800 200; sleep 1; adb shell input swipe 540 700 540 1800 200; sleep 2; }

# La misma búsqueda de «tocar», con el dedo un segundo encima
mantener() { eval "$(declare -f tocar | sed 's/tocar ()/tocar_largo ()/; s/adb shell input tap \$punto/adb shell input swipe $punto $punto 1200/')"; tocar_largo "$1"; }

pagina() { abrir_con ninguno false; tocar "Ajustes"; [ "$2" = abajo ] && bajar 500; tocar "$1"; } # fila, arriba o abajo
abrir_con ninguno false
tocar "Biblioteca" && tocar "Canciones" && tocar "Canción número 1"; sleep 3
tocar "Sonido" && bajar 300 && bajar 300; captura "f0-sonido-abajo"; tocar "Bits y frecuencia" && { captura "f1-bits-y-frecuencia"; tocar "Remuestreador" && captura "f3-remuestreador"; atras; bajar 300; captura "f4-detalles-abajo"; }
pagina "Apariencia" arriba && captura "g1-apariencia"; bajar; captura "g2-apariencia-abajo"; subir
tocar "Ver todos los temas" && { captura "g3-temas"; tocar "NepantlaBuz" && { sleep 2; captura "g4-tema-con-widget"; }; }
pagina "Visualizador, video" arriba && { captura "g5-mientras-suena"; bajar; captura "g6-mientras-suena-abajo"; }
pagina "Carpetas, artistas" arriba && { captura "g7-biblioteca"; bajar; captura "g8-biblioteca-abajo"; subir; tocar "Carpetas elegidas" && captura "g9-carpetas"; }
pagina "Carpetas, artistas" arriba && { bajar; bajar; tocar "Analizar mi música" && { captura "h1-analizar"; bajar; captura "h2-analizar-abajo"; tocar "Corregir ritmo y tono" && captura "h3-corregir"; tocar "Corregir" && captura "h4-corregir-una"; }; }
pagina "Otros teléfonos" arriba && { captura "h5-juntos"; bajar; captura "h6-juntos-abajo"; }
pagina "Guarda y restaura" abajo && { captura "h7-respaldo"; bajar; captura "h9-respaldo-abajo"; }
pagina "De otras apps" abajo && captura "i1-extensiones"
pagina "Nepantla 0." abajo && { captura "i2-acerca-de"; bajar 300; bajar 300; captura "i3-acerca-de-abajo"; tocar "Tecnologías" && { captura "i4-tecnologias"; atras; }; tocar "Reportar un problema" && captura "i5-reportar"; }

# De noche: los botones sin elegir se tienen que ver
adb shell cmd uimode night yes
pagina "Apariencia" arriba && captura "n1-apariencia-noche"
pagina "Carpetas, artistas" arriba && tocar "Puntuar canciones" && captura "n2-puntuar-noche"
tocar "Sonido" && captura "n3-sonido-noche"
tocar "Biblioteca" && tocar "Canciones" && tocar "Ordenar y filtrar" && captura "n4-filtros-noche"
adb shell cmd uimode night no
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
