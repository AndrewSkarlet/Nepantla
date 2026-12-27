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

## Descargador: decidido, en curso

- Andrew, 27 de diciembre de 2026: una APK aparte y pública, **sin GPL** (la opción que escogió). Prefiere Opus; si no hay, AAC. También videos, que se vean en el
  reproductor, en vertical.
- Piezas: yt-dlp (Unlicense) sobre Chaquopy (MIT), y QuickJS (MIT) para YouTube, que desde noviembre de 2025 pide un motor de JavaScript. `youtubedl-android` se
  descartó: es GPL 3.0.
- Las condiciones de YouTube prohíben descargar sin permiso: no iría en Google Play.
