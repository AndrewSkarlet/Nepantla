# Estado de las extensiones

Andrew pidió el 27 de diciembre de 2026 crear las extensiones: visualizadores y un descargador de música con yt-dlp. Son sencillas, y el descargador es además el
ejemplo público para que otros entiendan cómo se hace y se empaqueta una.

## Cómo son

- **Las que trae la app** se encienden en Ajustes › Extensiones. De fábrica, apagadas. Hoy son los visualizadores.
- **Las de otras apps** son una APK aparte. Nepantla las enseña en esa misma página y las abre, y no les da datos ni permisos: [EXTENSIONES.md](EXTENSIONES.md).

## Visualizadores (app 0.15.0, interfaz 0.21.0, motor 0.41.0). Sin probar en un teléfono

Se abren desde los tres puntos del reproductor, a pantalla completa. Tocar esconde los controles; deslizar cambia de uno a otro.

| Visualizador | Qué hace |
|---|---|
| Tu imagen | Crece con los graves. Está dividida en 24 partes, cada una con una banda: cuanto más suena, más color lleva. Abajo, un VU de aguja por canal. Sin una imagen escogida, la portada |
| Agujero negro | Avanza y gira según el BPM de la biblioteca por la velocidad puesta. Sin BPM, según el que Core estima al momento, que puede ser el doble o la mitad. En silencio casi se detiene |
| Bandas | 24 barras de 45 Hz a 16 kHz con su tope, su reflejo y una cinta de luz detrás |

- Core mide una copia de lo que ya se escribió en el búfer y dice lo que se oye en ese momento, descontando el retraso de la salida (`motor/src/visual.rs`). El sonido es
  idéntico (comprobado con una prueba), y sin un visualizador abierto no se mide nada.
- 0 VU son −9 dBFS de volumen medio. Con los −18 dBFS de un estudio, la música de hoy dejaría la aguja pegada al final.
- El agujero negro es un programa AGSL, que pide Android 13. Antes va uno más sencillo, con formas. Se dibuja en 0.9 megapixeles y se estira, para gastar menos.
- La imagen escogida es una copia dentro de la app, y no va en el respaldo `.nep`. Qué visualizadores están encendidos sí va.
- «Bandas» se hizo sin el PSP delante: **falta que Andrew diga si es el que recuerda.**

**Falta ver en un teléfono:** que vayan a tiempo con la música, también por Bluetooth; que el agujero negro no se trabe ni caliente; cuánta batería gastan, y el agujero
sencillo en Android 12 o anterior.

**Límites:** no hay visualizador en la radio, en PlaylistDJ ni al controlar otro teléfono (la música no pasa por este). Van en vertical.

## Descargador (0.1.0, `extensiones/descargador/`). Sin probar en un teléfono ni con YouTube

- Andrew, 27 de diciembre de 2026: una APK aparte y pública, **sin GPL** (la opción que escogió). Prefiere Opus; si no hay, AAC. También videos, que se vean en el
  reproductor, en vertical. **Su licencia, sin escoger.**
- Piezas: yt-dlp (Unlicense) sobre Chaquopy (MIT), y QuickJS (MIT) para YouTube, que desde noviembre de 2025 pide un motor de JavaScript. `youtubedl-android` se
  descartó: es GPL 3.0. FFmpeg estaba permitido y no hizo falta: el Opus se pasa de WebM a Ogg, y el AAC recibe sus etiquetas, con código nuestro.
- El video se baja aparte y sin sonido, con el nombre de su canción, a `Descargas/Nepantla`. Cómo está hecho y cómo se compila: `extensiones/descargador/README.md`.
- Las condiciones de YouTube prohíben descargar sin permiso: no iría en Google Play. La app avisa de bajar solo lo que se tenga permiso de bajar.
- Lo prueba `descargador.yml`: el núcleo contra archivos generados (el sonido decodificado es idéntico), y la app en un emulador contra un servidor propio.

## El video de una canción (app 0.16.0, interfaz 0.22.0). Sin probar en un teléfono

- Un `.mp4`, `.webm`, `.mkv` o `.m4v` junto a la canción y con su mismo nombre se ve en el reproductor mientras suena, con cualquier tema. Suena la canción, por Core y
  sin cambios; del video solo se ven los cuadros (`VideoCancion.kt`). Uno vertical llena la pantalla; uno horizontal va entero, sobre la portada difuminada.
- Tocar el video quita los controles, y entonces la pantalla no se apaga. El botón de arriba cambia entre video y portada, y se recuerda.
- De fábrica, encendido: solo hace algo si hay un video. Desde Android 13 pide el permiso de videos, en Ajustes › Extensiones.
- **Límites:** no se ve al controlar otro teléfono, en las pistas de un `.cue` ni de una ISO. Nepantla Red manda la canción sin su video.
- En el emulador de GitHub, el contador del video coincidió con el tiempo de la canción en pausa y después de mover la barra; sonando, a uno o dos segundos, porque ahí se dibuja
  menos de un cuadro por segundo. **Falta ver en un teléfono** que vaya a tiempo, también por Bluetooth, y cuánta batería gasta.
