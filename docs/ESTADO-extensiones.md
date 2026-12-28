# Estado de las extensiones

Andrew pidió el 27 de diciembre de 2026 crear las extensiones: visualizadores y un descargador de música con yt-dlp. Son sencillas, y el descargador es además el
ejemplo público para que otros entiendan cómo se hace y se empaqueta una.

## Cómo son

- **Las que trae la app** se encienden en Ajustes › Extensiones. De fábrica, apagadas. Hoy son los visualizadores.
- **Las de otras apps** son una APK aparte. Nepantla las enseña en esa misma página y las abre, y no les da datos ni permisos: [EXTENSIONES.md](EXTENSIONES.md).

## Visualizadores (app 0.19.0, interfaz 0.25.0, motor 0.41.2)

Se abren desde los tres puntos del reproductor, a pantalla completa. Tocar esconde los controles; deslizar cambia de uno a otro. Atrás dos veces para salir.

| Visualizador | Qué hace |
|---|---|
| Tu imagen | La portada de la canción, o una imagen escogida. Crece con los graves, la voz o todo. Está dividida en 24 partes, cada una con una banda: cuanto más suena, más color lleva. Un VU redondo por canal, la letra si está sincronizada, y partículas (apagadas de fábrica) |
| Agujero negro | Como el de *Interstellar*. Avanza y gira según el BPM de la biblioteca por la velocidad puesta. Sin BPM, según el que Core estima al momento, que puede ser el doble o la mitad. Los chorros crecen en la parte fuerte de la canción, contra los últimos 20 s |
| Bandas | 24 barras de 45 Hz a 16 kHz con su tope, su reflejo y una cinta de luz detrás |

**Lo que dijo Andrew el 27 de diciembre de 2026**, con la 0.16.0 en su teléfono: «Tu imagen» y el agujero negro le gustan, y pidió lo que ahora hacen; «Bandas» se queda como está.
El aviso no debe quedarse fijo: aparece al entrar, dice cómo salir y se quita.

- Core mide una copia de lo que ya se escribió en el búfer y dice lo que se oye en ese momento, descontando el retraso de la salida (`motor/src/visual.rs`). El sonido es
  idéntico (comprobado con una prueba), y sin un visualizador abierto no se mide nada.
- **Los VU** leen cada canal por separado al final de la cadena: después del ecualizador, ReplayGain y lo demás, y antes del volumen del teléfono o del DAC. 0 VU son −9 dBFS de
  volumen medio. Con los −18 dBFS de un estudio, la música de hoy dejaría la aguja pegada al final.
- **Segunda ronda** (Andrew, 27 dic 2026): VU a la mitad de tamaño, negros y con opción para quitarlos (`visual_vu`). El fuego se quitó: no le convenció. Las chispas suben
  desde abajo y se deshacen en pedazos, al estilo de las partículas de Sapphire (el parecido, sin usar nada suyo). La lluvia, con pocas gotas y su salpicadura. Pocas o muchas según
  `MusicaVisible.subida`, que junta el empuje con la parte fuerte de la canción. Arena y nieve, como estaban.
- **Tercera ronda** (Andrew, 28 dic 2026): vuelven las chispas de la 0.19.0, que le gustaban más, y salen cerca de la mitad. La letra, al centro de la pantalla.
- **El adelanto:** un golpe se dibujaba hasta 21 ms antes de oírse, porque se fechaba con el centro de su ventana. Corregido, con prueba. Lo que un DAC o unos audífonos tarden y no digan a
  Android no se puede saber: para eso está «Retrasar el dibujo» (0 a 400 ms).
- **La voz es aproximada:** 300 a 3000 Hz de la mezcla, como en la vibración.
- **«Siempre activado»** (Andrew, 27 dic 2026; apagado de fábrica): el último visualizador que se vio va en el reproductor, detrás de los controles. A los 5 segundos sin tocar se
  desvanecen, y al tocar regresan. No en pausa, con la letra abierta, con un menú, con TalkBack ni al controlar otro teléfono. Si la canción tiene video, va el video.
- **La imagen que no cambiaba:** la guardaba la barra de arriba, que se esconde a los 4 segundos, y al esconderse cancelaba el guardado. Ahora la guarda la app.
- **El aviso equivocado:** el USB exclusivo también se anuncia a Android como salida remota. Que se controla otro teléfono lo dice `EstadoReproductor.enOtroTelefono`.
- El agujero negro es un programa AGSL, que pide Android 13. Antes va uno más sencillo, con formas. Se dibuja en 0.9 megapixeles y se estira, para gastar menos.
- La imagen escogida es una copia dentro de la app, y no va en el respaldo `.nep`. Lo que se elige de los visualizadores sí va.

**Falta ver en un teléfono:** que vayan a tiempo con la música, también por Bluetooth y con USB exclusivo; que el agujero negro no se trabe ni caliente; cuánta batería gastan, y el agujero
sencillo en Android 12 o anterior.

**Límites:** no hay visualizador en la radio, en PlaylistDJ ni al controlar otro teléfono (la música no pasa por este). Van en vertical.

## Descargador (0.1.1, en [su repositorio](https://github.com/AndrewSkarlet/Nepantla-Downloader-)). Sin probar en un teléfono ni con YouTube

- Andrew, 27 de diciembre de 2026: una APK aparte y pública, **sin GPL** (la opción que escogió). Prefiere Opus; si no hay, AAC. También videos, que se vean en el
  reproductor, en vertical. **Licencia MIT**, a nombre de Andrew Skarlet, y en su propio
  repositorio público (decisión suya, 27 dic 2026). El aviso lleva el enlace al código original: la MIT obliga a conservarlo en las copias, no a enseñarlo en la pantalla.
- `extensiones/descargador/` es la copia de antes de separarlo. Falta que Andrew decida si se quita.
- **Activarlas** (Andrew, 27 dic 2026; app 0.21.0): apagadas hasta aceptarlas en un aviso con la firma, los permisos y la responsabilidad. Se guarda la huella del certificado, y con otra
  se vuelve a preguntar (`FirmaDeExtension.kt`). No detecta programas maliciosos. No va en el respaldo `.nep`: se acepta en cada teléfono.
- **«De Nepantla» o «De terceros»** (Andrew, 27 dic 2026): la primera, solo si la firma es la misma que la de la app instalada. Un descargador compilado sin la llave AndrewDev dice
  «De terceros».
- Las extensiones son responsabilidad de quien las instala (Andrew, 27 dic 2026): se dice en Ajustes › Extensiones, en la política de privacidad y en `docs/EXTENSIONES.md`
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
