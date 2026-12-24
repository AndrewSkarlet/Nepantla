# Estado de los códecs (motor 0.29.0)

Al **23 de diciembre de 2026**. Las reglas fijas están en [CLAUDE.md](../CLAUDE.md). Quien termine algo, actualiza este documento.

## Dónde estamos

- Los formatos nuevos están programados y sus pruebas pasan, menos DTS, DST, ISO de SACD y WMA.
- **La interfaz ya está en `main`.** Con eso se cumple lo que esperaban las pistas virtuales.
- **Esta noche la PC prueba esta rama** ([qué probar](#prueba-de-esta-noche-en-la-pc)). Hasta entonces, ninguno se ha oído en un teléfono.
- Andrew pasó archivos reales y pidió trabajar con ellos (24 dic): [resultados](#con-archivos-reales-en-el-servidor-24-dic-2026). Lo nuevo (ISO de SACD, DST) **espera su OK**.

## Ramas y commits

| Repositorio | Rama | Qué es |
|---|---|---|
| Nepantla | `motor/0.29.0` | Este trabajo. Sale de `d651371`. Último commit de código: `91ba669` |
| Nepantla | `main` | `ece8480`: 27 commits que esta rama **no tiene** (interfaz y limpieza del motor) |
| Nepantla-Codecs | `adrcldev/happy-hawking-7igos8` | La librería. Su `main` solo tiene la licencia |

**Commit fijado de Nepantla-Codecs:** `a7a8b4ca9762188e90259c240edbdaacc0aa5aff`, en `motor/Cargo.toml`. El siguiente de su rama, `57f9517`, solo
agrega su `CLAUDE.md`. Para cambiarlo: se cambia `rev`, se corre `cargo update -p nepantla-codecs` y toda la suite.

Sin merge ni PR en ninguno de los dos.

### Cuando se junte con `main`

Probado el 23 de diciembre en una copia, sin tocar las ramas. Git las junta sin conflictos, **pero no compila**: en `main` hay una función
nueva, `metadatos::portada`, que no conoce los formatos nuevos. Con este cambio en `motor/src/metadatos.rs` compila, y pasa la suite del
motor (527 pasan, 0 fallan y 8 ignoradas):

```diff
+use symphonia::core::formats::probe::Hint;
+use symphonia::core::formats::FormatOptions;
-use symphonia::core::meta::{RawValue, StandardTag, StandardVisualKey};
+use symphonia::core::meta::{MetadataOptions, RawValue, StandardTag, StandardVisualKey};

 pub fn portada(…)
-    let tipo = crate::propios::detectar(&mut *fuente);
+    let tipo = crate::propios::detectar(&mut *fuente).filter(|t| *t != Tipo::Adpcm);
-        Some(Tipo::Ape) | Some(Tipo::WavPack) => apev2(…)
+        Some(Tipo::Ape) | Some(Tipo::WavPack) | Some(Tipo::Musepack) => apev2(…)
+        Some(Tipo::Speex) => crate::codecs::etiquetas_speex(&mut *fuente).and_then(|e| de_vorbis(&e).imagen),
+        Some(Tipo::Ac3) | Some(Tipo::Amr) | Some(Tipo::Adpcm) => None,
```

Las pruebas de la app no se corrieron sobre la copia.

## Decisiones

| Fecha | Decisión |
|---|---|
| 23 dic 2026 | Los decodificadores van en Nepantla Codecs (repo aparte, Rust, MPL-2.0), para que otros los usen |
| 23 dic 2026 | AC-3, E-AC-3, DTS y DTS-HD, desde las normas. Musepack, Speex y AMR, pasados a Rust desde sus bibliotecas BSD y Apache |
| 23 dic 2026 | HE-AAC, con el decodificador de Android |
| 23 dic 2026 | Lo que se parchaba en Symphonia se reescribe en Nepantla Codecs, pieza por pieza. Lo demás se queda en Symphonia |
| 23 dic 2026 | WMA queda pendiente: no hay norma pública, y no es viable sin FFmpeg |
| 23 dic 2026 | ISO de SACD: primero como una sola canción, con su lista de pistas lista; luego, con pistas virtuales |
| 23 dic 2026 | **La norma de DST no se compra por ahora.** Se buscan [otras formas](#dst-otras-formas) |
| 23 dic 2026 | Andrew consigue una ISO de SACD para deducir su estructura ([qué archivos](#archivos-que-hacen-falta)) |
| 24 dic 2026 | De la norma de DST, solo una copia legítima (propia o de biblioteca). Mientras, DST espera |
| Sin decidir | De dónde sale la tabla que le falta a DTS |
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

- **Symphonia sin fork** (`91ba669`): es la 0.6.1 publicada. Los 13 parches los reemplaza Nepantla Codecs; cuál a cuál, en
  [PARCHES_SYMPHONIA.md](PARCHES_SYMPHONIA.md).
- **MKA y WebM** los lee Nepantla Codecs (`0a5ed34`): saltos exactos, y también cortados.
- Un `.dts` suelto ya no se abre como MP3: avisa «Formato aún no compatible: DTS» (`4d2f099`).
- Créditos en Acerca de, y resumen para Symphonia en [Observaciones-Symphonia.md](Observaciones-Symphonia.md), **sin enviar**.
- Una etiqueta ID3 pegada delante de un MKA, WebM o MP4 ya no impide que suene. Salió al probar un WebM real.

**Pruebas:** motor, 525 pasan, 0 fallan y 7 ignoradas; las de la app pasan en GitHub. La librería del motor pesa 6,5 MB (0,5 más que antes).

## Falta

**Para probar o cerrar 0.29.0**
1. Oír los formatos en un teléfono. **HE-AAC es el primero**: solo se probó con un decodificador simulado.
2. Los textos de las licencias: «Ver licencias» en Acerca de dice «Próximamente». BSD y Apache piden que acompañen a la app: hay que ponerlos
   antes de repartirla. Están en `LICENSES/` de Nepantla-Codecs.
3. Las novedades de Motor 0.29.0 en Acerca de.

**Formatos**
4. **DTS y DTS-HD.** El decodificador está en la librería, sin conectar. Le faltan una tabla que la norma no publica (la usan 21 de 21 archivos reales con
   núcleo) y un lector de archivos.
5. **DTS dentro de un WAV o un CD:** se abre como PCM y suena a ruido. Se puede avisar sin tener la tabla.
6. **AMR dentro de 3GP o MP4:** dice «El archivo no tiene pista de audio».
7. **HE-AAC en MP4 con los canales descritos aparte** (`program config element`): no abre, por un límite de Symphonia.
8. **MKA hechos con ffmpeg:** no salen el título, el álbum ni la carátula, y el artista aparece como artista del álbum. Es de antes de esta rama.
9. **ISO de SACD:** [la estructura ya se entiende](#iso-de-sacd-lo-que-se-sabe), con un disco. Falta programarla (espera el OK de Andrew) y ver un disco sin
   comprimir. El primero trae DST: sin DST no suena.
10. **DST** (en SACD y en `.dff`) y **WMA.**

**Al final: pistas virtuales** (archivo, inicio y fin, en 1/75 de segundo), para los `.cue` y el índice de la ISO. Aquí sí se tocan la biblioteca, la cola y el
reproductor, en una rama nueva desde `main`. Lo acordado:
- Gapless con el mismo decodificador si la pista siguiente continúa en el mismo archivo.
- `.cue` de varios archivos, y que no vienen en UTF-8 (UTF-16, Windows-1252, Shift-JIS…): gana la codificación con la que existe el nombre del archivo.
- Borrar una pista nunca borra el disco entero.

Lo que falta dentro de la librería, lo que falló y las propuestas están en el `CLAUDE.md` de Nepantla-Codecs.

### Con archivos reales, en el servidor (24 dic 2026)

Se abren con el motor y se comparan con FFmpeg, muestra por muestra. **No dice cómo suenan en un teléfono.**

| Formato | Archivos | Resultado |
|---|---|---|
| Musepack 7 | 3 | Iguales (73 a 85 dB; FFmpeg redondea a 16 bits). Duración, etiquetas y 180 saltos, bien |
| Opus en WebM | 2 | Idénticos a libopus. 120 saltos, bien |
| AC-3 5.1 en Matroska, cortado | 1 | Suena hasta el corte y avisa. No abría por una ID3 delante: arreglado. Los agudos solo se diferencian en su ruido aleatorio |
| WavPack 5.1 a 96 kHz | 1 | El archivo llegó dañado (93 % ceros): avisa y no se cuelga. Su parte buena, idéntica |
| DFF DSD128 | 1 | Abre, dura lo que debe, y 30 saltos bien. No trae DST |

Faltan archivos reales de HE-AAC, AMR, Speex, Musepack 8, E-AC-3, DTS y DST.

### ISO de SACD: lo que se sabe

Deducido de los datos de un disco. Se comprobó armando 110 s de audio: 8289 tramas seguidas, que FFmpeg decodifica sin errores.
De código ajeno, antes se vieron la cabecera de `sacddec.c` de FFmpeg (LGPL) y unas 40 líneas sueltas de `sacd-rs` (nombres de las marcas y
tamaños de bloque). Ningún algoritmo, y no hay que abrir más.

- **Bloques** de 2048 bytes, o de 2064 (12 de cabecera, 2048 de datos y 4 al final), según quién hizo la copia. Hay que leer los dos.
- **Índice del disco** (`SACDMTOC`), en el bloque 510, con copias en 520 y 530: título, artista, fecha, y dónde está cada área (estéreo y
  multicanal), también con copia.
- **Índice del área** (`TWOCHTOC`): canales, duración, número de pistas, primer y último bloque. Le siguen el bloque donde empieza y cuánto ocupa cada pista
  (`SACDTRL1`), su inicio y duración en 1/75 s (`SACDTRL2`), una lista para saltar cada 50 tramas (`SACD_ACC`) y los títulos (`SACDTTxt`).
- **Audio:** cada bloque dice cuántos trozos trae, su tamaño y si es DST. Una trama es 1/75 s, y lleva su tiempo.
- **Sin ver todavía:** un disco sin comprimir, títulos que no estén en inglés y el área multicanal por dentro.

### DST: otras formas

Nada de esto está empezado ni comprobado, salvo donde se dice.

| Camino | Qué se sabe |
|---|---|
| Pasar el disco a DSF en la PC, con otro programa | **Sirve hoy**: Nepantla ya lee DSF, y salen las pistas separadas |
| Consultar la norma (ISO/IEC 14496-3) sin comprarla | Bibliotecas de universidades u organismos de normas. Por averiguar. DST es su parte 10, desde la edición de 2009 |
| Comprar solo lo de DST | Es la enmienda 6 de 2005 (41 páginas), que se vende suelta: unos 135 USD en iTeh. La de 2009 completa aparece en Nueva Zelanda por unos 142 NZD (sin comprobar) |
| Las patentes de Philips (US 6,269,338 y US 6,348,879, vencidas) | **No alcanzan solas**: explican el método y cómo se reparten filtros y tablas, pero no los detalles exactos del decodificador aritmético ni de los coeficientes |
| El programa de referencia de la ISO (14496-5) | Por ver si se descarga gratis. Su aviso solo da permiso para productos que cumplan MPEG-4 Audio, y advierte de patentes |
| Crate `dst-decoder` | **No como está**: dice Apache 2.0, pero su README cuenta que es una versión en Rust del código de referencia, tomado de `sacd-ripper` |
| Crate `sacd-rs` (lee la ISO) | **Tampoco**: su README dice que se basa en `sacd-ripper` y en la especificación marcada como confidencial |

## Cómo compilar y probar

Requisitos, en el [README](../README.md). La primera vez hace falta internet: cargo descarga Nepantla-Codecs de GitHub.

```powershell
git fetch origin
git switch motor/0.29.0
git pull --ff-only

# Motor: deben pasar 525, con 7 ignoradas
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

## Prueba de esta noche en la PC

**La interfaz de esta rama es la de antes de los 27 commits de `main`.** Que falten cambios de pantalla es normal: aquí se prueban los formatos.

1. Compilar y pasar las pruebas de arriba.
2. En Acerca de: Motor **0.29.0** y Symphonia **0.6.1**.
3. Copiar los archivos de prueba y elegir esa carpeta en la app (Android no muestra solo algunos de estos formatos):

   ```powershell
   adb push motor/pruebas/formatos /sdcard/Music/PruebasNepantla
   ```

   Son tonos y ruido, algunos de menos de un segundo. **Baja el volumen.**
4. Con archivos reales: sonido, duración, adelantar y retroceder, y el paso a la siguiente canción. Anotar aquí el resultado:

| Qué | Archivo de prueba del repo | Qué debe pasar | Resultado |
|---|---|---|---|
| HE-AAC | Ninguno con sonido: hace falta uno real | Suena con agudos, a 44,1 o 48 kHz, sin cortes al buscar | |
| AC-3 | `tono.ac3`, `cinco1.ac3` | Suena; en 5.1, un tono distinto por canal | |
| E-AC-3 | `cinco1.eac3`, `cinco1.mp4` | Igual | |
| Musepack | `musepack.mpc` | Suena medio segundo | |
| Speex | `speex_estereo.spx` | Suena menos de medio segundo | |
| AMR | `amr.amr`, `amr_wb.awb` | Tonos con pausas, 8 s | |
| ADPCM | `adpcm_ima.wav`, `adpcm_ms.wav` | 4 s, y buscar cae en su sitio | |
| Matroska | `flac12s.mka`, `opus_mkvmerge.webm` | Buscar cae en su sitio | |
| MP3 sin duración | `vbr_sin_xing_fuerte.mp3` | Suena hasta el final | |
| DTS | `dts.dts` | Avisa «Formato aún no compatible: DTS» y no suena ruido | |
| Lo de siempre | FLAC, MP3, AAC, Opus, WavPack, APE y DSD tuyos | Igual que antes | |

Si algo falla: el nombre del formato, qué dijo la app y el informe de diagnóstico, **sin subirlo al repositorio**.

## Archivos que hacen falta

Son para probar en privado: **ninguno se sube a un repositorio**. Que sean de discos y grabaciones propias, y nada privado.

**ISO de SACD** (con dos discos basta, si entre los dos cubren la lista). Pesan de 1 a 8 GB: se quedan en la PC, y de ahí se saca solo el índice y un
trozo del audio.
1. Una con el estéreo **sin comprimir** (DSD). Es la más importante: es la única que se podría oír sin DST.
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
