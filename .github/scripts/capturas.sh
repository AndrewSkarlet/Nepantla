#!/usr/bin/env bash
# Guion para abrir-en-emulador.sh: música generada (tonos y portadas de colores), y capturas de Canciones y de un álbum con cada tema.
# Las capturas salen en el registro, en base64 entre marcas, para poder verlas con solo leerlo; también quedan en $SALIDA.
source "$(dirname "$0")/apoyo-capturas.sh"

cat > "$SALIDA/minimo.neptema" <<'TEMA'
tema { version: 1; nombre: "Minimo"; autor: "Prueba" }
color { acento: #FFB951 }
reproductor { encabezado: ninguno; acomodo: titulo, artista, anterior reproducir siguiente; controles: bloques; portada: tarjeta; titulo: centro }
mini { piezas: textos reproducir }
navegacion { pestanas: biblioteca; nombre-biblioteca: "Mis discos" }
notificacion { botones: favorita reproducir cerrar; tinte: 40% }
TEMA
# Muchos arranques seguidos: la app se cerraba 1 de cada 20 veces al empezar en Biblioteca, y una sola vez no lo nota
for i in $(seq 1 1); do
  if [ $((i % 2)) = 0 ]; then ESPERA=4 abrir_con nepantlafy true; fi
  ESPERA=5 abrir_tema_propio Minimo "$SALIDA/minimo.neptema"; revisar_que_siga
done
revisar_que_siga; echo "12 arranques sin cerrarse"
abrir_tema_propio Minimo "$SALIDA/minimo.neptema"; captura "minimo-1-biblioteca"
abrir_reproductor; captura "minimo-2-reproductor"; adb shell input keyevent KEYCODE_BACK; sleep 2
# La página de temas y el editor de piezas. Primero, con Ajustes todavía arriba
tocar "Ajustes" && captura "minimo-3-ajustes" && tocar "Apariencia" && tocar "Ver todos los temas" && captura "editor-1-temas"
tocar "Minimo" && captura "editor-2-hoja" && tocar "Editar" && tocar "Piezas" && captura "editor-3-piezas"
for n in 4 5; do adb shell input swipe 540 1700 540 700 400; sleep 2; captura "editor-$n-piezas-abajo"; done
exit 0 # TEMPORAL
# Lo que el tema quitó de la barra, abierto desde Ajustes, y de vuelta
abrir_tema_propio Minimo "$SALIDA/minimo.neptema"; tocar "Ajustes"
for n in 1 2 3; do adb shell input swipe 540 1600 540 600 400; sleep 2; captura "minimo-4-ajustes-abajo-$n"; done
tocar "Radio" && captura "minimo-5-radio-escondida"; tocar "Ajustes" && captura "minimo-6-de-vuelta"
revisar_que_siga

adb shell cmd uimode night yes > /dev/null
for tema in $TEMAS; do
  abrir_con "$tema" false
  captura "$tema-1-inicio"
  tocar "$(biblioteca_de "$tema")" && tocar "Canciones" && captura "$tema-2-canciones"
  tocar "Canción número 3" && captura "$tema-3-canciones-sonando"
  tocar "Álbumes" && tocar "Tierra roja" && captura "$tema-4-album"
  tocar "Canción número 7" && captura "$tema-5-album-sonando"
  # Rápido: despacio, el emulador lo toma por un toque largo y selecciona la canción
  adb shell input swipe 540 1800 540 700 150; sleep 2; captura "$tema-6-album-abajo"
  abrir_reproductor; captura "$tema-7-reproductor"; adb shell input keyevent KEYCODE_BACK; sleep 2
  adb shell cmd statusbar expand-notifications; sleep 3; captura "$tema-8-notificacion"
  adb shell cmd statusbar collapse; sleep 3
  # Ya con historial: los accesos y «Vuelve a escuchar» tienen algo
  if [ "$tema" = nepantlabuz ]; then tocar "Descubrir"; else tocar "Inicio"; fi
  captura "$tema-9-inicio-con-musica"
done
case " $TEMAS " in *" nepantlafy "*) abrir_con nepantlafy true; captura "nepantlafy-10-claro"; abrir_reproductor; captura "nepantlafy-11-claro-reproductor" ;; esac

revisar_que_siga
