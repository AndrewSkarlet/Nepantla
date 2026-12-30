# Estado de los códecs (motor 0.34.0)

Al **25 de diciembre de 2026**. Las reglas fijas están en [CLAUDE.md](../CLAUDE.md). Quien termine algo, actualiza este documento.

## Dónde estamos

- Los formatos nuevos están hechos, menos WMA. Cada uno, en [Hecho](#hecho).
- **Probados en un teléfono** (24 dic, Motorola Edge 60 Fusion, Android 17): [resultados](#en-un-teléfono-24-dic-2026). Andrew los oyó y dice que **todo suena bien**.
- **Esta rama ya trae `main`** (0.30.0 y Nepantla Red) y lleva el número **0.31.0**. Andrew pidió el PR a `main` el 24 de diciembre. La unión pasa las pruebas, pero **no se ha probado
  en un teléfono**: lo que se oyó fue la rama antes de juntarla.
- **DST, hecho** (0.33.0, rama `motor/0.33.0`): suenan las ISO de SACD comprimidas. **Probado en el teléfono de Andrew** con su disco (24 dic, `c0889fc`): suena bien.
- **0.34.0** (rama `motor/0.34.0`, sobre la 0.33.0): Symphonia sin publicar y [siete arreglos](#los-siete-arreglos-de-la-0340). **Sin probar en un teléfono.**

## Ramas y commits

| Repositorio | Rama | Qué es |
|---|---|---|
| Nepantla | `motor/0.29.0` | Este trabajo, ya con `main` (`190e6b5`). Conserva el nombre, aunque la versión es la 0.31.0 |
| Nepantla | `motor/0.33.0` | DST en las ISO de SACD. Sale de `main` (`2d162b9`). [PR 30](https://github.com/AndrewSkarlet/Nepantla/pull/30), unido a `main` |
| Nepantla y Nepantla-Codecs | `adrcldev/project-thread-olb4nr` | Motor 0.36.0 y Codecs 0.2.0: [lo del 26 de diciembre](#motor-0360-26-dic-2026). Sin PR |
| Nepantla | `motor/0.34.0` | Los siete arreglos. Sale de `motor/0.33.0`, que ya está en `main`. Sin PR |
| Nepantla-Codecs | `adrcldev/bold-maxwell-h5fwkq` | DST y lo de la 0.34.0. [PR 2](https://github.com/AndrewSkarlet/Nepantla-Codecs/pull/2), unido a `main` |
| Nepantla-Codecs | `adrcldev/happy-hawking-7igos8` | La librería. Su [PR 1](https://github.com/AndrewSkarlet/Nepantla-Codecs/pull/1) a `main` ya está unido |

**Commit fijado de Nepantla-Codecs:** `459c7ff69ac0ec93d9d061ca21095179410e6d9d`, en `motor/Cargo.toml` (la 0.33.0 usa `928d1af`; la 0.34.0, `94707b4`; la 0.34.3, `e2d35bf`). Está en la
rama `adrcldev/project-thread-olb4nr`, **sin unir a su `main`**: se une antes que la de aquí. Para cambiarlo: se cambia `rev`, se corre
`cargo update -p nepantla-codecs` y toda la suite. Ese commit no se puede
perder, o el motor no compila: su PR se une con «Create a merge commit», no con «squash».

## Decisiones

| Fecha | Decisión |
|---|---|
| 23 dic 2026 | Los decodificadores van en Nepantla Codecs (repo aparte, Rust, MPL-2.0), para que otros los usen |
| 23 dic 2026 | AC-3, E-AC-3, DTS y DTS-HD, desde las normas. Musepack, Speex y AMR, pasados a Rust desde sus bibliotecas BSD y Apache |
| 23 dic 2026 | HE-AAC, con el decodificador de Android |
| 23 dic 2026 | Lo que se parchaba en Symphonia se reescribe en Nepantla Codecs, pieza por pieza. Lo demás se queda en Symphonia |
| 23 dic 2026 | WMA queda pendiente: no hay norma pública, y no es viable sin FFmpeg |
| 23 dic 2026 | ISO de SACD: primero como una sola canción, con su lista de pistas lista; luego, con pistas virtuales |
| 23 dic 2026 | **La norma de DST no se compra por ahora.** Se buscan otras formas ([cómo se hizo](#dst-cómo-se-hizo)) |
| 23 dic 2026 | Andrew consigue una ISO de SACD para deducir su estructura ([qué archivos](#archivos-que-hacen-falta)) |
| 24 dic 2026 | El lector de la ISO se hace ya, aunque el disco de Andrew no suene hasta tener DST |
| 24 dic 2026 | De la norma de DST, solo una copia legítima (propia o de biblioteca). Mientras, DST espera |
| 24 dic 2026 | **DTS:** su tabla se midió con FFmpeg como programa aparte, y va en Nepantla Codecs con el programa que la mide |
| 24 dic 2026 | No se porta nada de `dcadec` ni de las tablas de FFmpeg: son LGPL |
| 24 dic 2026 | PR de esta rama a `main`, y otro de Nepantla-Codecs al suyo. El número 0.31.0 se escogió al juntarla: la 0.30.0 ya estaba usada |
| 25 dic 2026 | Andrew leyó la norma de DST en una biblioteca y pasó sus apuntes. DST va en Nepantla Codecs, y se conecta aquí en `motor/0.33.0` |
| 25 dic 2026 | Andrew pide fijar Symphonia en un commit de su rama principal hasta que publiquen la siguiente. No es volver al fork |
| 25 dic 2026 | **Ogg con varias canciones de distinto formato:** las que no son como la primera se pasan a su frecuencia y sus canales |
| 25 dic 2026 | La salida de más de dos canales no se hace por ahora: es del motor, y Andrew no tiene un equipo para probarla |
| Sin decidir | La licencia de este repositorio |

## Hecho

| Formato | Extensiones | Quién decodifica | Commit |
|---|---|---|---|
| AC-3 y E-AC-3 | `ac3`, `eac3`, `ec3`, y dentro de MKA y MP4 | Nepantla Codecs | `7601497` |
| Musepack 7 y 8 | `mpc` | Nepantla Codecs | `57a8b3b` |
| Speex | `spx` | Nepantla Codecs | `9aa757d` |
| AMR y AMR-WB | `amr`, `awb` | Nepantla Codecs | `5bee241` |
| ADPCM (IMA y Microsoft) | `wav` | Nepantla Codecs | `c4a4c76` |
| HE-AAC v1 y v2 | `m4a`, `mp4`, `aac` | Android (`AMediaCodec`) | `e2be0e8` |
| WavPack con DSD | `wv` | libwavpack | `a6884e5` |
| DTS y DTS-HD Master Audio | `dts`, `dtshd`, y dentro de MKA y de un WAV de CD | Nepantla Codecs | `3a5d021` |
| ISO de SACD, sin comprimir | `iso` | Nepantla Codecs la lee, y se convierte lo mismo que un DFF | `2355a1f` |
| ISO de SACD con DST | `iso` | Nepantla Codecs la lee y la descomprime | 0.33.0 |
| DFF con DST | `dff` | Nepantla Core lo lee y Nepantla Codecs lo descomprime | 0.36.0 |
| AMR y AMR-WB en 3GP o MP4 | `3gp`, `mp4` | Nepantla Codecs | 0.36.0 |
| WAV de más de 4 GB (RF64 y BW64) | `wav` | Nepantla Codecs lo lee | 0.34.0 |

- **Symphonia sin fork** (`91ba669`): es la 0.6.1 publicada. Los 13 parches los reemplaza Nepantla Codecs; cuál a cuál, en
  [PARCHES_SYMPHONIA.md](PARCHES_SYMPHONIA.md).
- **MKA y WebM** los lee Nepantla Codecs (`0a5ed34`): saltos exactos, y también cortados.
- **DTS:** suelto se abría como MP3 sin sonar, y en un WAV o un CD sonaba a ruido. De DTS-ES, 96/24 y High Resolution suena su núcleo, y de
  Master Audio a más de 48 kHz, también. DTS Express no suena.
- Créditos en Acerca de, y resumen para Symphonia en [Observaciones-Symphonia.md](Observaciones-Symphonia.md), **sin enviar**.
- **El diagnóstico dice quién decodifica** cada canción. Antes ponía «Symphonia» con todo, también con el DSD, que es de Nepantla Core.
- Las pistas de una hoja `.cue` (0.30.0) también funcionan sobre estos formatos: probado con AC-3, DTS, Musepack y ADPCM.
- Una etiqueta ID3 pegada delante de un MKA, WebM o MP4 ya no impide que suene. Salió al probar un WebM real.

**Revisión del PR (24 dic).** Se encontró y se arregló esto, cada cosa con su prueba. **Ningún arreglo se ha probado en un teléfono.**
- Un MP4 roto a propósito, con cajas dentro de cajas sin fin, cerraba la app entera.
- Un `.ac3` que cambia de canales a la mitad, como lo grabado de la televisión, sonaba acelerado y revuelto desde ahí.
- Un `.aac` suelto de velocidad variable podía perder el final, o salir como «incompleto» estando entero: Symphonia calcula cuánto dura y lo da como exacto.
- En una ISO de SACD dañada, volver atrás justo desde el daño dejaba en silencio audio bueno.
- Una ISO que no es de SACD (un CD, un instalador) salía en la biblioteca como canción.
- Un `.dts` cortado a media trama seguía sin sonar si Android lo tenía en su lista: la app no le pasaba la extensión al motor.
- Lo que un motor anterior marcó como «no compatible» se vuelve a analizar con cada versión nueva. Y con la 0.31.0 se vuelven a leer una vez las etiquetas de
  toda la música, en segundo plano.

**Pruebas:** motor, 545 pasan, 0 fallan y 8 ignoradas; app, 921 pasan y 0 fallan. La librería del motor pesa 6,5 MB (0,5 más que antes).

### Los siete arreglos de la 0.34.0

En el servidor, con archivos generados, el 25 de diciembre. **Sin probar en un teléfono.** Cada uno tiene su prueba.

| Qué | Antes | Ahora |
|---|---|---|
| Vorbis 5.1 de calidad baja | 5 de 6 canales, de -2 a 3 dB contra FFmpeg | Los 6, más de 137 dB |
| MP3 con bloques distintos en cada canal | Se perdían 14 paquetes de uno de 3 s | Sale entero |
| FLAC de 32 bits con los canales juntos | Ruido a todo volumen | Idéntico a FFmpeg en `mid_side`, `left_side` y `right_side`, y la MD5 coincide |
| M4A de 88.2 y 96 kHz | No abría | 134 dB contra FFmpeg, también con 48000 escrito en el campo |
| Matroska con un grupo que dice medir 0 | La búsqueda se quedaba en un ciclo sin fin | Suena igual que el sano. 540 000 búsquedas en 100 000 archivos dañados: 4 ms la peor |
| MP3 pegados | Sonaba el primero | Suenan todos, idénticos a cada uno por separado. Entre dos queda el silencio que agrega el codificador, unos 40 ms |
| Ogg con varias canciones (Vorbis, Opus y FLAC) | Sonaba la primera | Suenan todas, idénticas a cada una por separado y sin hueco |
| WAV en RF64 | No abría | Idéntico, en estéreo de 16 bits y en 5.1 float. Uno cortado suena hasta el corte y avisa |

- El título y el artista son los de la primera canción, en los MP3 pegados y en los Ogg con varias.
- **Ogg con canciones de distinto formato** (códec, frecuencia o canales): las que no son como la primera se convierten a su formato (`motor/src/convertida.rs`), a 152 dB
  de FFmpeg desde 22,05, 48 y 96 kHz. Un 5.1 tras un estéreo pasa por la mezcla de siempre; un estéreo tras un 5.1 suena en los dos canales de adelante.
- **Ogg grabado de una radio:** empieza a media canción y acaba cortado en otra. Suenan los dos extremos, sin huecos. Si empieza en Vorbis, tras un salto el tiempo
  que se muestra puede ir 23 ms corrido.
- Si dos canciones llevan el mismo número de serie (el mismo archivo pegado consigo mismo), solo suena hasta la primera, como antes.
- **FLAC de uno o dos bloques, de Symphonia:** en uno de 0,1 s de ruido a 32 bits, buscar sale vacío. Por lo que se lee en su código, la búsqueda cae dentro del último
  bloque y se topa con el final. Con 2 s de audio no pasa, ni en los últimos 10 ms. No se tocó.

### Correcciones del 25 dic 2026

En el servidor, con archivos generados y una prueba para cada una. **Sin probar en un teléfono.**

| Qué | Antes | Ahora |
|---|---|---|
| Buscar en un WavPack cortado, o sin almacenamiento | Podía cerrar la app | Se abre otra vez y sigue donde se oía; si no se puede leer, lo dice |
| Un archivo que declara menos de 1000 Hz | Intentaba convertirlo sin fin | `FRECUENCIA_NO_SOPORTADA` al sonar, como siguiente y al analizar |
| Ogg con una canción que no se puede leer | La música acababa ahí, o no abría | Se salta, sale `PAQUETE_DANADO` con cuántas fueron, y el análisis no lo da por bueno |
| Ogg con un video en medio | Duraba lo que no era | Cuentan solo las marcas del audio |
| HE-AAC en que el SBR o el PS llegan tarde | Sonaba a la mitad de la velocidad, o sin un canal | Se pasa a lo que se anunció al abrir. Comprobado con el decodificador simulado |
| HE-AAC con un paquete que Android no acepta | La canción acababa | Su sitio va en silencio, y se dice |
| Matroska con PCM en flotante o de 8 bits | Se anunciaba como entero de 32 bits, o con signo | Lo que es |
| Matroska con 65 536 canales o marcas de tiempo extremas | Abría sin canales, o se desbordaba la cuenta | No abre, o la cuenta se queda en el límite |
| BPM de un archivo que dice durar más de lo que tiene | Sin BPM, o con unos segundos | Los últimos dos minutos que hubo. Los demás se miden igual |
| CAF y RF64 con tamaños imposibles | Un ciclo sin fin, o una duración de miles de años | Cuenta lo que hay |
| MP3 pegados de distinta frecuencia o canales | Sonaba solo el primero | Suenan todos, convertidos al formato del primero, como en un Ogg |

- En los MP3 pegados, una parte de menos de 32 tramas (unos 0,8 s) se toma como un daño y no suena.
- **Falta probar en un teléfono:** buscar en un WavPack, una grabación de radio en Ogg, un HE-AAC de verdad y unos MP3 pegados.
- **Hecho el 26 dic 2026 (lo aprobó Andrew):** medir el volumen de la canción que suena ya no espera a que el análisis de la biblioteca acabe con la suya. La biblioteca
  la deja a medias y la repite después (`TurnoDeAnalisis.kt`). Solo cede ante la que suena: el resto del álbum espera su turno. La medida se sigue usando desde la
  siguiente vez que suena. Hay prueba en la JVM; **falta en un teléfono:** con el análisis de la biblioteca en marcha, poner una canción sin etiquetas y ver que se mide pronto.
- **ReplayGain automático, hecho el 26 dic 2026 (lo pidió Andrew):** es el modo de fábrica, y al actualizar queda
  puesto aunque antes hubiera otro (lo guardado de versiones anteriores y sus `.nep` no cuenta: también lo decidió él). Por álbum cuando se oye un disco en su orden, y por canción al mezclar. En la
  pantalla, Automático, Por álbum y Por canción arriba, y abajo «Desactivado», a todo lo ancho.
  - Elegido por Claude, fácil de cambiar: en Simple, «Encendido» usa Automático; y cuenta como disco tener tres o más canciones
    seguidas del mismo álbum en orden (o dos, si no hay más en la fila), sin aleatorio y con número de pista.
  - Se decide al preparar cada canción, y al reabrir la que suena se conserva: el volumen no salta a la mitad. Core no cambia: recibe Álbum o Pista.
  - **Falta en un teléfono:** oír un disco y luego una lista variada, y ver las opciones en Simple, A tu gusto y Avanzado.

### Motor 0.36.0 (26 dic 2026)

Con archivos generados y una prueba para cada cosa. **Sin probar en un teléfono, ni con archivos reales de DFF con DST o de 3GP.**

| Qué | Antes | Ahora |
|---|---|---|
| DFF con DST | Avisaba y no sonaba | Suena igual, muestra por muestra, que el mismo DFF sin comprimir, también al saltar. FFmpeg, aparte, saca de los dos el mismo sonido |
| AMR en 3GP o MP4 | «El archivo no tiene pista de audio» | Idéntico al mismo AMR suelto, y los saltos caen en su sitio |
| MKA y WebM de ffmpeg | Sin título, álbum, números ni portada, y el artista como el del álbum | Todo en su sitio, también la portada copiada como pista de video |

- **Las etiquetas de Matroska** ya no salen de Symphonia, sino de Nepantla Codecs. ffmpeg no dice de qué nivel son, y la norma manda leerlas como del álbum: aquí, sin nivel,
  son de la canción. De Symphonia siguen saliendo los capítulos.
- **DFF con DST sin índice** (`DSTI`, que es opcional): saltar recorre las cabeceras hasta ese punto, y en un disco entero puede tardar. Con parte del índice dañada se recorre desde la entrada buena más cercana (motor 0.46.2). Tampoco se une sin corte con la pista que sigue, porque
  habría que recorrerlo al abrir.
- **3GP por fragmentos:** no suena. Si el 3GP lleva AAC, lo sigue leyendo Symphonia.
- La biblioteca vuelve a leer una vez las etiquetas de toda la música, en segundo plano, por lo de los MKA.

## Falta

**Para cerrar la 0.31.0**
1. Probar la APK del PR en un teléfono: es la primera con los formatos nuevos, la 0.30.0 y Nepantla Red juntos.
2. ~~Los textos de las licencias~~: hecho el 25 dic 2026. «Ver licencias», «Código fuente» y «Política de privacidad» ya abren. Los textos los junta
   `tools/licencias/generar.py`: se corre al cambiar una dependencia, y `LicenciasTest` avisa si se olvidó.
3. Unir el PR de Nepantla-Codecs a su `main`, para que el commit fijado no dependa de una rama de trabajo.

**Formatos**
4. ~~AMR dentro de 3GP o MP4~~: hecho en la 0.36.0.
5. **HE-AAC en MP4 con los canales descritos aparte** (`program config element`): no abre, por un límite de Symphonia.
6. ~~Etiquetas de los MKA hechos con ffmpeg~~ y 7. ~~DST en un `.dff`~~: hechos en la 0.36.0.
8. **WMA.**

**Para la interfaz:** la etiqueta de calidad trata como sin pérdida a AC-3, DTS, Musepack y los demás formatos nuevos (`CalidadAudio.kt`).

**Pistas virtuales:** las hojas `.cue` llegaron con la 0.30.0 ([ESTADO-funciones.md](ESTADO-funciones.md)). El índice de la ISO de SACD usa lo mismo desde la 0.34.4.

Lo que falta dentro de la librería, lo que falló y las propuestas están en el `CLAUDE.md` de Nepantla-Codecs.

### En un teléfono (24 dic 2026)

Motorola Edge 60 Fusion, Android 17. El motor de `f941a2e` compilado como programa suelto y corrido con `adb`, con la salida de audio de verdad. Los números dicen que no
falla ni se corta. Cómo suena lo dijo Andrew, en la app: **bien**, también con un E-AC-3 suyo.

| Formato | Decodifica (veces el tiempo real) | Suena 6 s, con un salto en medio |
|---|---|---|
| HE-AAC v1 y v2, con el decodificador de Android | 34 a 98 | Sin cortes |
| DTS y DTS en MKA | 65 a 91 | Sin probar: solo decodificado |
| DTS-HD Master Audio 7.1 | 40 | Sin cortes |
| AC-3 (un archivo de Andrew, 7 min) y E-AC-3 7.1 | 110 y 64 | Sin cortes |
| AMR | 830 | Sin cortes |
| Musepack 7 y 8 | 208 y 230 | El 8, sin cortes |
| Speex | 280 | Sin probar: solo decodificado |
| DFF DSD128 | 25 | Sin probar: solo decodificado |
| AMR-WB dentro de un 3GP | No abre: «El archivo no tiene pista de audio» | |
| ISO de SACD con DST (4,3 GB) | Título, artista, año y duración, y el aviso. En la app sale en la biblioteca; el aviso no se vio en pantalla | No sonaba: es DST |
| La misma ISO, en la app con la 0.33.0 (`c0889fc`) | 10 de media y 7 de mínima, con la conversión a PCM | Sin errores, y Andrew dice que suena bien. Nueve saltos, de 55 a 80 ms. Un subdesbordamiento, al conectar unos audífonos USB |

Salieron dos fallos, ya arreglados. El diagnóstico decía «Symphonia» con todos los formatos. Y en un DTS-HD 7.1 con altavoces «anchos» (y en un E-AC-3 con «anchos» o «directos»), esos dos canales se perdían en la mezcla a estéreo.

Una ISO, un DFF o cualquier otro archivo que Android no indexa solo sale en la biblioteca si está en una **carpeta elegida** en la app. Android no deja elegir Descargas
entera: hay que ponerlo en Música, por ejemplo.

### Con archivos reales, en el servidor (24 dic 2026)

Se abren con el motor y se comparan con FFmpeg, muestra por muestra. **No dice cómo suenan en un teléfono.**

| Formato | Archivos | Resultado |
|---|---|---|
| Musepack 7 | 3 | Iguales (73 a 85 dB; FFmpeg redondea a 16 bits). Duración, etiquetas y 180 saltos, bien |
| Opus en WebM | 2 | Idénticos a libopus. 120 saltos, bien |
| AC-3 5.1 en Matroska, cortado | 1 | Suena hasta el corte y avisa. No abría por una ID3 delante: arreglado. Los agudos solo se diferencian en su ruido aleatorio |
| WavPack 5.1 a 96 kHz | 1 | El archivo llegó dañado (93 % ceros): avisa y no se cuelga. Su parte buena, idéntica |
| DFF DSD128 | 1 | Abre, dura lo que debe, y 30 saltos bien. No trae DST |
| ISO de SACD | 2 | La de Andrew (DST): título, artista, año, 12 pistas y 62:39. Sus primeros 110 s (8289 tramas), idénticos a FFmpeg en las 77 982 912 muestras, también por el motor entero, con sus saltos (25 dic). La de FFmpeg: suena igual, muestra por muestra, que un DFF con sus datos |
| DTS y DTS-HD (de la colección de FFmpeg) | 22 | Todas sus tramas suenan. El núcleo, a unos 135 dB bajo el máximo. Los saltos, bien. En MKA, igual que sueltos |

Faltan archivos propios de HE-AAC, AMR, Speex, Musepack 8, E-AC-3, y DTS de un disco propio.

### ISO de SACD: lo que se sabe

Deducido de los datos de dos discos: el de Andrew, todo en DST, y uno muy corto de la colección de FFmpeg, con el estéreo sin comprimir. Del primero se
armaron 110 s: 8289 tramas seguidas, que FFmpeg decodifica sin errores. Del segundo suenan sus dos tonos, uno por canal. El lector está en
`sacd` de Nepantla Codecs, y `motor/src/sacd.rs` lo conecta: el archivo suena entero, y desde la 0.34.4 la app lo muestra separado
en sus pistas, con el título y el artista de cada una.
De código ajeno, antes se vieron la cabecera de `sacddec.c` de FFmpeg (LGPL) y unas 40 líneas sueltas de `sacd-rs` (nombres de las marcas y
tamaños de bloque). Ningún algoritmo, y no hay que abrir más.

- **Bloques** de 2048 bytes, o de 2064 (12 de cabecera, 2048 de datos y 4 al final), según quién hizo la copia. Se leen los dos.
- **Índice del disco** (`SACDMTOC`), en el bloque 510, con copias en 520 y 530: título, artista, fecha, y dónde está cada área (estéreo y
  multicanal), también con copia.
- **Índice del área** (`TWOCHTOC`): canales, duración, número de pistas, primer y último bloque. Le siguen el bloque donde empieza y cuánto ocupa cada pista
  (`SACDTRL1`), su inicio y duración en 1/75 s (`SACDTRL2`), una lista para saltar cada 50 tramas (`SACD_ACC`) y los títulos (`SACDTTxt`).
- **Audio:** cada bloque dice cuántos trozos trae, su tamaño y si es DST. Una trama es 1/75 s, y lleva su tiempo.
- **Sin comprimir** van tres tramas exactas en cada 14 bloques, y en cada bloque hay además un trozo que no es audio.
- **Sin ver todavía:** un disco comercial sin comprimir, y títulos en japonés, chino o coreano: esos no se muestran.
- **Cuál suena:** el estéreo. El multicanal, solo si no hay estéreo. Las pistas son las de esa misma área.

### DST: cómo se hizo

Andrew leyó la norma (ISO/IEC 14496-3, subparte 10) en una biblioteca y pasó sus apuntes, y la cabecera sale de una patente vencida de Philips (US 6,348,879). Lo
demás está medido con archivos de prueba y con FFmpeg como programa aparte. No se abrió código ajeno. Los detalles y la procedencia, en el `CLAUDE.md` de Nepantla-Codecs.

- **El disco de Andrew entero se descomprime sin errores**, en estéreo y en 5.1 (563 964 tramas), en su teléfono y con Termux. En la app se oyeron unos minutos, en estéreo: el disco de principio a fin y con la pantalla apagada, sin probar.
- **Lo que no se sabe leer:** tramas con segmentos y tablas de una sola entrada. Ningún disco visto las trae. Si las trae la primera trama o la de en medio, se avisa
  al abrir; sueltas, van en silencio y con aviso.
- `dst-decoder` y `sacd-rs` siguen sin usarse: dicen Apache 2.0, pero vienen de `sacd-ripper`.

## Cómo compilar y probar

Requisitos, en el [README](../README.md). La primera vez hace falta internet: cargo descarga Nepantla-Codecs de GitHub.

```powershell
git fetch origin
git switch motor/0.29.0   # o main, cuando el PR se una
git pull --ff-only

# Motor: deben pasar 545, con 8 ignoradas
cd motor
$env:CARGO_PROFILE_TEST_OPT_LEVEL=1
cargo test --lib
cd ..

# App: pruebas, y compilar e instalar (compila también el motor)
.\gradlew.bat testDebugUnitTest
.\gradlew.bat installDebug
```

La APK también sale en GitHub (Actions › Compilar APK), sin compilar nada. Las pruebas del motor no se han corrido en Windows: si algo falla solo ahí,
anótalo como tal.

## Probar en un teléfono

1. En Acerca de: Motor **0.31.0** y Symphonia **0.6.1**.
2. Copiar los archivos de prueba y elegir esa carpeta en la app (Android no muestra solo algunos de estos formatos):

   ```powershell
   adb push motor/pruebas/formatos /sdcard/Music/PruebasNepantla
   ```

   Son tonos y ruido, algunos de menos de un segundo. **Baja el volumen.**
3. Con archivos reales: sonido, duración, adelantar y retroceder, y el paso a la siguiente canción. En el diagnóstico, el decodificador debe ser el de esta tabla:

| Qué | Archivo de prueba del repo | Qué debe pasar | Decodificador |
|---|---|---|---|
| HE-AAC | Ninguno con sonido: hace falta uno real | Suena con agudos, a 44,1 o 48 kHz, sin cortes al buscar | Decodificador de AAC de Android |
| AC-3 | `tono.ac3`, `cinco1.ac3` | Suena; en 5.1, un tono distinto por canal | Nepantla Codecs |
| E-AC-3 | `cinco1.eac3`, `cinco1.mp4` | Igual | Nepantla Codecs |
| AMR en 3GP | `amr.3gp`, `amr_wb.3gp`, y una grabación tuya | Suena, y buscar cae en su sitio | Nepantla Codecs |
| DFF con DST | Ninguno en el repo: hace falta uno propio | Suena entero, y buscar cae en su sitio | Nepantla Codecs (DST) |
| Musepack | `musepack.mpc` | Suena medio segundo | Nepantla Codecs |
| Speex | `speex_estereo.spx` | Suena menos de medio segundo | Nepantla Codecs |
| AMR | `amr.amr`, `amr_wb.awb` | Tonos con pausas, 8 s | Nepantla Codecs |
| ADPCM | `adpcm_ima.wav`, `adpcm_ms.wav` | 4 s, y buscar cae en su sitio | Nepantla Codecs |
| ISO de SACD con DST | Ninguno en el repo: hace falta un disco propio | Suena el estéreo entero, sin cortes, y buscar cae en su sitio | Nepantla Codecs (DST) |
| Matroska | `flac12s.mka`, `opus_mkvmerge.webm` | Buscar cae en su sitio | El de lo que traiga: Symphonia o libopus |
| MP3 sin duración | `vbr_sin_xing_fuerte.mp3` | Suena hasta el final | Symphonia |
| DTS | `cinco1.dts`, `cinco1.mka` | Suena 2 s, un tono distinto por canal | Nepantla Codecs |
| Lo de siempre | FLAC, MP3, AAC, Opus, WavPack, APE y DSD tuyos | Igual que antes | Symphonia, libopus, libwavpack, ape-decoder, o «DSD → PCM de Nepantla Core» |

Si algo falla: el nombre del formato, qué dijo la app y el informe de diagnóstico, **sin subirlo al repositorio**.

## Archivos que hacen falta

Son para probar en privado: **ninguno se sube a un repositorio**. Que sean de discos y grabaciones propias, y nada privado.

**ISO de SACD** (con dos discos basta, si entre los dos cubren la lista). Pesan de 1 a 8 GB: se quedan en la PC, y de ahí se saca solo el índice y un
trozo del audio.
1. Una con el estéreo **sin comprimir** (DSD). Es la más importante: todavía no se ha visto ningún disco comercial así.
2. Una con el estéreo **en DST**.
3. Una con **multicanal**, además del estéreo.
4. Si se puede, una con títulos con acentos o en japonés.
5. De cada una, **el mismo disco pasado a DSF o DFF** con otro programa, y su lista de pistas con duraciones. Es contra lo que se compara.

**Para los demás formatos**
| Formato | Qué archivo |
|---|---|
| HE-AAC | Dos o tres `.m4a` o `.aac` de 64 kbps o menos (radio, podcasts), de v1 y de v2 |
| AC-3 y E-AC-3 | Un `.ac3`, y un `.eac3`, `.ec3` o MKV con Dolby Digital Plus, mejor si es 7.1 |
| DTS | Un `.dts`, un WAV sacado de un CD DTS y un MKA o MKV con DTS-HD Master Audio |
| DST | Un `.dff` con DST, y la misma canción en DSF |
| AMR | Un `.3gp` y un `.amr` grabados con un teléfono |
| Musepack y Speex | Un `.mpc` antiguo (versión 7), uno nuevo (8) y un `.spx` |
| Matroska | Un MKA hecho con MKVToolNix y un `.webm` de música |
| MP3 | Uno viejo de velocidad variable que muestre mal su duración |
| Pistas virtuales | Un disco en un solo FLAC con su `.cue`; un `.cue` de varios archivos y uno en japonés o con acentos rotos |
