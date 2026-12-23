# Gapless en Nepantla Core (motor 0.4.2)

## Por qué había un silencio entre canciones (hasta 0.3.3)

Cada canción era una sesión completa del motor. Al llegar al final del archivo:

1. `sesion::correr` esperaba a que se vaciara el búfer, dormía 60 ms y **cerraba el flujo de AAudio**.
2. `ReproductorNepantla` se enteraba con su sondeo de 250 ms (estado `COMPLETADO`).
3. La canción siguiente abría el archivo, sondeaba otra vez el mezclador (con un flujo de AAudio temporal),
   creaba remuestreador y búfer nuevos, **abría otro flujo de AAudio** y no sonaba hasta llenar 0.5 s.

Resultado: de ≈150 ms a medio segundo sin audio. Preparar antes el decodificador no bastaba: el corte
venía de cerrar/reabrir la salida y de volver a llenar el búfer.

## Cómo funciona ahora

Una sesión es una **cadena de pistas** que comparten la salida y el búfer:

```
app (Kotlin) ──prepararSiguiente(fd, token)──▶ hilo "nepantla-preparacion"
                                                abre contenedor + decodificador (no toca audio)
hilo "nepantla-sesion":  pista A ─decodifica─▶ búfer SPSC (≈1 s) ─▶ callback AAudio
                         fin de A → toma la pista lista → configura B → sigue escribiendo
                         en el MISMO búfer; marca la frontera en frames
callback (tiempo real):  sin cambios: solo atómicos y pop del búfer
hilo de la sesión:       cuando los frames consumidos pasan la frontera → "se oye B"
                         (posición, token, datos de la pista); TRANSICION_COMPLETADA
```

- La frontera se guarda como `frames escritos − frames descartados` en el momento en que B entra al búfer.
  El callback no sabe nada de pistas: el hilo de la sesión compara su contador de frames consumidos.
- La posición de la pista que se oye es `frames consumidos − base_pista` (la base la ajustan la frontera y las búsquedas).
- Si la siguiente necesita **otra frecuencia de salida** (solo pasa con «Sin remuestreo»), se espera a que se
  oiga todo lo de A, se cierra y se reabre la salida a la frecuencia nueva y la pista arranca con 0.1 s de búfer:
  `REINICIALIZACION_BACKEND`, transición **no gapless**, con el corte medido (`corte_medido_ms`).
- Con SoXr/Rubato activos todo sale a la frecuencia del mezclador: la salida no se reabre y la transición
  es gapless, pero esas pistas se marcan `bit_perfecta: false`.
- Sin crossfade (0.23.0, apagado por defecto; ver `src/sesion/cruce.rs`), nada se mezcla ni se funde: las muestras de A terminan y las de B empiezan tal cual. Cada pista tiene su propio
  remuestreador (con su retardo recortado y su vaciado exacto), así que nada se pierde ni se duplica.

### Encoder delay / padding

Se recortan cuando el contenedor los declara: **MP3 con encabezado LAME/Xing**, **Vorbis**, **Opus** y **AAC en M4A**
(`iTunSMPB` o la lista de edición, con los parches 7 y 13 de Symphonia). FLAC, ALAC, WAV y AIFF no tienen.
El diagnóstico dice por pista si el dato existe (`metadatos_gapless`).

**M4A por fragmentos** (descargas por partes): no dice cuánto dura, así que se quita el retardo pero no el relleno del
final (como mucho, 23 ms). Si tampoco declara el retardo, se quita el mínimo de cualquier AAC-LC, un paquete de 1024
frames, que nunca es música (`SUPUESTOS_AAC`, 0.24.0). Es exacto con los de ffmpeg; uno hecho con el codificador de Apple
(2112) conserva 1088 frames, unos 25 ms: el archivo no trae con qué saberlo.

### Pistas virtuales (0.30.0, hojas `.cue`)

Una pista puede ser un trozo de un archivo: la app manda `tramo` (`inicio` y `fin`, en cuadros de 1/75 s) en la petición
de la pista, y `src/virtuales.rs` lo cumple por encima del decodificador, en todos los formatos. Se busca un poco antes
del principio y se recorta por frames; al llegar al final se deja de leer. Dos trozos seguidos dan el archivo **bit a
bit** en los formatos sin pérdida. Excepción: en Matroska las marcas van redondeadas al ms, y la unión puede perder o
repetir hasta 1 ms.

## Casos y qué pasa

| Caso | Resultado |
|---|---|
| Pausa / reanudar en plena transición | Normal (el callback no consume en pausa) |
| Pausa larga (0.4.2, más de 10 s) | La salida de Android se detiene (`SALIDA_EN_REPOSO`) y vuelve a arrancar al reanudar o buscar: el búfer y la frontera se conservan, la transición sigue siendo gapless |
| Búsqueda dentro de la canción | Normal |
| Búsqueda en pausa con el búfer lleno (0.4.1) | Tiene prioridad sobre la espera de espacio: el bloque viejo pendiente se omite (`frames_omitidos_busqueda`), el callback tira el búfer y la posición pasa a la nueva sin reanudar |
| Búsqueda con la pista ya decodificada por completo y sin transición (0.4.1) | La cadena vuelve a decodificar la misma pista desde la posición pedida; la siguiente preparada se conserva |
| Búsqueda cuando el decodificador ya va en la siguiente | El motor la rechaza (`BUSQUEDA_RECHAZADA`); la app reinicia la pista en esa posición |
| Siguiente / anterior / elegir canción | Sesión nueva (lo pide el usuario) |
| Repetir una | Se encadena la misma canción con un token nuevo |
| Aleatorio, repetición o cola cambian | Se cancela o rehace la preparación; si el decodificador ya entró en la vieja, se reinicia la pista actual |
| Cambio de motor | La sesión se cierra; la preparación muere con ella |
| USB/audífonos desconectados | Igual que 0.3.3: sesión nueva en la misma posición |
| La siguiente no se puede preparar | Se anota la causa; la app prepara la que sigue (salta la mala) mientras A suena |
| Archivo truncado | Suena lo legible y la cadena sigue (`ARCHIVO_CORRUPTO`, recuperable) |

## Pruebas (en la PC, `cargo test`)

`src/pruebas_cadena.rs` sustituye AAudio por una salida simulada que llama al mismo `llenar()` del callback
y guarda exactamente los frames consumidos. Comprueban: A+B idéntico muestra por muestra a la
decodificación por separado; ningún cero agregado; cero subdesbordamientos; una sola apertura de la salida;
varias fronteras pendientes; reapertura con otra frecuencia (bit a bit en cada salida); SoXr sin reabrir;
cancelar y reemplazar la siguiente; Opus real (no soportado) en preparación y como primera pista; archivo
truncado; búsqueda rechazada durante la transición; detener a media preparación; MP3 LAME con recorte exacto.
Una prueba de mutación (meter 100 frames de silencio en la transición) hace fallar la prueba principal.

## Rendimiento

- **CPU**: abrir la siguiente es un sondeo del contenedor + crear el decodificador (una vez por canción,
  en un hilo aparte). La decodificación de la siguiente empieza cuando la actual ya terminó de decodificarse
  (igual que antes empezaba la sesión nueva): no hay dos decodificaciones a la vez.
- **Memoria**: un decodificador abierto de más mientras suena la canción (su contenedor y su estado; no hay
  búfer PCM extra). El búfer sigue siendo de ≈1 s; no se agrandó.
- **Callback**: sin cambios (mismo `llenar()`).
- Falta medirlo en los teléfonos (no se declara cero impacto).

## ExoPlayer

Se retiró en 0.13.0: Nepantla Core es el único motor (Media3 se queda solo para la sesión, la
notificación y la interfaz `Player`).

## Opus

Symphonia 0.6.1 abre el contenedor OGG pero no trae decodificador Opus. Desde el bloque 5a Core lo
decodifica con libopus (`symphonia-adapter-libopus`, registrado en `decodificador::codecs()`), así que un
`.opus` entra en la cadena gapless como cualquier otra pista. Prueba: `pruebas/formatos/opus.opus`.

## Validar en el teléfono

1. Ajustes → Motor: Nepantla Core. Remuestreo: «Sin remuestreo» para la prueba bit a bit.
2. Un álbum continuo (en vivo o con pistas enlazadas) en FLAC o WAV, todas a la misma frecuencia.
3. Grabar sesión desde la etiqueta de formato, escuchar 2–3 cambios de pista y detener.
4. En el informe: `TRANSICION_COMPLETADA` con `tipo: GAPLESS`, `continuidad: CONTINUA`,
   `subdesbordamientos_motor_durante: 0`, y ningún `REINICIALIZACION_BACKEND`.
5. Mezclar frecuencias (44.1 → 96 kHz) con «Sin remuestreo»: debe aparecer `REINICIALIZACION_BACKEND`
   y `corte_medido_ms`. Con SoXr: gapless con `bit_perfecta: false`.
6. Agregar a la cola un formato que Core aún no lee (p. ej. HE-AAC): avisa «Formato aún no compatible»,
   se salta (`CODEC_NO_SOPORTADO` + `SALTO_AUTOMATICO_POR_ERROR`) y sigue la siguiente.
