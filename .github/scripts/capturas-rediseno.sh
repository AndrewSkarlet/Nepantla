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
# Parte 3: la letra (solo la primera canción tiene, y dura minuto y medio: se vuelve a poner), la fila al deslizar y los detalles
tocar "Canción número 1" && adb shell input tap 400 1995; sleep 4
tocar "Más opciones" && { adb shell input swipe 540 2000 540 700 400; sleep 2; }
tocar "Compartir letra" && { sleep 3; captura "10r-letra"; tocar "Estilo" && captura "10s-letra-estilo"; tocar "Ancha" && tocar "Claro" && captura "10t-letra-ancha"; tocar "Cuadrada" && tocar "Al centro" && captura "10u-letra-cuadrada"; }
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell input swipe 540 1450 540 500 500; sleep 2; captura "10n-fila-deslizando"
adb shell input swipe 540 480 540 1500 500; sleep 2; captura "10o-fila-de-vuelta"
tocar "Fila" && captura "10p-fila-boton"; adb shell input keyevent KEYCODE_BACK; sleep 2
tocar "Más opciones" && { adb shell input swipe 540 2000 540 700 400; sleep 2; }
tocar "Detalles" && { adb shell input swipe 540 2000 540 700 400; sleep 3; captura "10q-detalles"; }
for _ in 1 2; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
# Parte 2: el reproductor abierto, y sus hojas
adb shell input tap 400 1995; sleep 4
tocar "Más opciones" && { adb shell input swipe 540 2000 540 700 400; sleep 2; captura "10f-menu-reproductor"; }
tocar "Temporizador de apagado" && { tocar "Cinco minutos más"; captura "10g-temporizador"; }
tocar "Poner"
# Una recién puesta: si cambia de canción a la mitad, lo recordado es de la anterior
adb shell input keyevent KEYCODE_MEDIA_NEXT; sleep 3
tocar "Más opciones" && { adb shell input swipe 540 2000 540 700 400; sleep 2; }
tocar "Velocidad y tono" && { captura "10h-velocidad"; tocar "Recordar para esta canción"; tocar "1.25x"; captura "10i-velocidad-recordada"; }
adb shell input keyevent KEYCODE_BACK; sleep 2
tocar "Más opciones" && { adb shell input swipe 540 2000 540 700 400; sleep 2; }
tocar "Asignar EQ" && captura "10j-asignar-eq"; tocar "Rock" && { adb shell input swipe 540 1700 540 1000 400; sleep 2; captura "10k-asignar-eq-barras"; }
for _ in 1 2; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
tocar "Biblioteca" && tocar "Álbumes" && tocar "Mar de fondo" && tocar "Más opciones" && captura "10l-menu-album" && tocar "Asignar EQ" && captura "10m-eq-album"
for _ in 1 2; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
# Parte 4: carpetas, filtros, lista, lupa de Ajustes y perfil
tocar "Biblioteca" && tocar "Canciones" && tocar "Ver por carpetas" && captura "10v-carpetas"; tocar "Music" && captura "10w-carpeta"
for _ in 1 2; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
tocar "Listas" && tocar "Nueva lista" && { adb shell input text "Prueba"; sleep 1; tocar "Crear"; sleep 2; captura "10x-listas"; }
tocar "Ajustes"; tocar "Volver a Biblioteca"; tocar "Volver a Ajustes"; tocar "Busca un ajuste" && { adb shell input text "audifonos"; sleep 2; captura "10y-lupa-ajustes"; }
for _ in 1 2; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
tocar "Ajustes" && adb shell input swipe 540 700 540 1700 400; sleep 2
tocar "Perfil" && { sleep 2; captura "10z-perfil"; adb shell input swipe 540 1700 540 600 400; sleep 2; captura "10z1-perfil-abajo"; adb shell input swipe 540 600 540 1700 400; sleep 2; }
tocar "Compartir perfil" && { sleep 3; captura "10z2-perfil-historia"; tocar "Cuadrada" && tocar "Álbumes" && tocar "Tu biblioteca" && captura "10z3-perfil-cuadrada"; }
for _ in 1 2; do adb shell input keyevent KEYCODE_BACK; sleep 2; done
# Parte 5: los audiolibros (5-radio y 5b, en vivo)
tocar "Radio" && tocar "Audiolibros" && captura "10z4-audiolibros"; tocar "En vivo"; adb shell input swipe 800 700 200 700 300; sleep 2; captura "10z5-radio-dial"
tocar "Inicio" && captura "11-inicio-sonando"
tocar "Juntos: otros" && captura "12-juntos"; adb shell input keyevent KEYCODE_BACK; sleep 2
tocar "Buscar en tu música" && captura "13-busqueda"
adb shell cmd uimode night yes; abrir_con ninguno false; captura "14-inicio-noche"; tocar "Sonido" && captura "15-sonido-noche"; tocar "Biblioteca" && captura "15b-biblioteca-noche"; adb shell cmd uimode night no
abrir_con nepantlabuz false; captura "16-con-tema"
if [ -z "$(adb shell pidof $PAQUETE)" ] || [ -n "$(adb logcat -d -b crash | grep -E "Process: $PAQUETE|>>> $PAQUETE")" ]; then
  echo "::error::La app se cerró durante el recorrido"; adb logcat -d -b crash | tail -80; exit 1
fi
