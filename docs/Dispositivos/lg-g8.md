# LG G8 (LM-G820): rutas de audio según Nepantla Sonda

Conclusiones de las corridas de Nepantla Sonda 0.1.0 del 12-12-2026 en el LG G8 (`LM-G820`,
LineageOS 14 `lineage_alphaplus-userdebug 14 AP2A.240905.003`, API 34, plataforma `msmnile` / SM8150),
con audífonos de cable (`WIRED_HEADPHONES`, «h2w», id 247) y con el altavoz.

Todas las pruebas escriben silencio, salvo la prueba con señal de [§ 1d](#1d-prueba-con-señal), que se
confirma en pantalla antes de sonar. Salvo que se diga otra cosa, son con nivel 3 (root):
la ruta real sale del hilo de `dumpsys media.audio_flinger` capturado con el stream abierto
(`pruebas[].hilo`), y el mixPort, de los outputs abiertos de `dumpsys media.audio_policy`
(`hilo.mixPort`). El formato de los informes está en [docs/Sonda/Formato.md](../Sonda/Formato.md).

## Informes citados

Están en el G8, en `Descargas/Nepantla Sonda/` (JSON y ZIP del mismo nombre). Los cito por la hora
del nombre: **163033** = `sonda-LM-G820-20261212-163033.json`. `sonda.commit` en cada informe es
el último commit cuando se compiló; la columna «Código» dice qué commit contiene el código que lo generó.

| Informe | Escenarios | Nivel | Código |
|---|---|---|---|
| 153810 | 1: Altavoz, rápido | root | #12 |
| 153953 | 1: Altavoz, rápido | Shizuku (forzado, uid 2000) | #13 |
| 154502 | 1: Audífonos, completo, DAC apagado, 150 ms entre pruebas | root | #13 |
| 155341 | 1: Audífonos, completo, DAC apagado | root | #14 |
| 160508 | 1: el de 155341 · 2: «Audífonos + Quad DAC», completo, DAC encendido (modo Normal) | root | #14 |
| 164146 | 1: «Audífonos + Quad DAC Normal», rápido · 2: «… Alta impedancia», rápido · 3: «… Alta impedancia», completo · 4: «… Aux con alta impedancia», rápido · 5: «… Aux con alta impedancia», completo | root | #15 (salvo el nombre de `Es9218 AUX_HARMONIC RIGHT`, corregido en #16) |
| 175711 | Observar otra app, DAC en Aux: 1: Poweramp 44,1 kHz · 2: Poweramp 96 kHz · 3: Resonāda 44,1 kHz · 4: Resonāda 96 kHz | root | #19 |
| 182120 | Observar otra app tras un reinicio: 1 y 2: Resonāda (48 kHz) | root | #19 |
| 194210 | Experimento directo (`experimentoDirecto`, corrida 1): `android::AudioTrack` nativo con `DIRECT`, 14 combinaciones, solo ceros, audífonos, DAC en Aux | root | #25 |

Los informes intermedios (161517, 162612, 163033, 163724) son el mismo informe 164146 guardado
después de cada escenario.

## 1. Rutas por tasa y formato (audífonos)

**Resumen:** `direct_pcm` acepta PCM a la tasa del archivo (44,1, 48, 96 kHz…) si el cliente pide
`AUDIO_OUTPUT_FLAG_DIRECT`, como hacen Poweramp y Resonāda (ver [§ 1b](#1b-apps-que-piden-audio_output_flag_direct)).
Esa flag solo se puede pedir por una vía privada (`android::AudioTrack` nativo); la Sonda lo comprobó
por esa misma vía ([§ 1c](#1c-la-vía-privada-desde-la-sonda)). **Con API pública (AAudio y AudioTrack)
solo se llega a `direct_pcm` por encima de 192 kHz**; lo demás va al mezclador.

**Pero el DAC recibe siempre 16 bits / 48 kHz** ([§ 1e](#1e-lo-que-recibe-el-dac-16-bits--48-khz)): la salida
directa llega al HAL a la tasa del archivo, pero pasa por el DSP (`compress-offload-playback2`) y el
DAC se configura a 16 bits / 48 kHz en todas las combinaciones probadas.

Lo que sigue son las pruebas de la Sonda, todas con API pública. Modo completo: 192 combinaciones. AAudio pide tasa × formato × sharing × performance;
AudioTrack, tasa × encoding, con y sin `setPreferredDevice`. Las dos pruebas completas con el DAC
encendido (164146, escenarios 3 y 5) y la de DAC apagado (155341) dan **exactamente las mismas rutas**:

| Petición | 44,1 – 192 kHz | 352,8 y 384 kHz |
|---|---|---|
| AAudio FLOAT, I24_PACKED o I32, performance NONE (EXCLUSIVE o SHARED) | MIXER `deep_buffer`, HAL 48 kHz PCM_16 | **DIRECT `direct_pcm`**, HAL a la tasa pedida y en el formato pedido |
| AAudio I16 (cualquier modo) | MIXER, HAL 48 kHz PCM_16 | MIXER, HAL 48 kHz PCM_16 |
| AAudio LOW_LATENCY (EXCLUSIVE o SHARED) | MIXER `primary output`, HAL 48 kHz PCM_16 | FLOAT/I24/I32: no abre (`AAUDIO_ERROR_INVALID_STATE`); I16: MIXER 48 kHz |
| AudioTrack (16, 24 packed, 32, float; con o sin preferido) | MIXER `deep_buffer`, HAL 48 kHz PCM_16 | no abre (`Invalid sample rate`) |

Totales por escenario completo: 12 directas, 152 al mezclador, 28 que no abren
(164146 esc. 3 y 5, `resumen.porVeredicto`; 155341 igual).

Detalles:

- **Las 12 directas** (164146 esc. 5, `veredicto: directo`): AAudio FLOAT, I24_PACKED e I32 a
  352,8 y 384 kHz con NONE. El HAL queda en el formato pedido: FLOAT → `AUDIO_FORMAT_PCM_FLOAT`,
  I24_PACKED → `PCM_24_BIT_PACKED`, I32 → `PCM_32_BIT` (`hilo.formatoHal`). Flags del hilo
  `DIRECT|DEEP_BUFFER`; `framesPerBurst` 14114 a 352,8 kHz y 15362 a 384 kHz, unos 40 ms
  (`obtenido.framesPerBurst`, `hilo.framesHal`).
- **Con API pública, hasta 192 kHz nada va directo**, en ningún formato, API ni modo del DAC: todo
  pasa por el mezclador a 48 kHz en 16 bits (`resumen.tasasHal`: `48000: 152`). La política de AOSP
  manda al mezclador todo PCM estéreo de 192 kHz o menos que no pida `AUDIO_OUTPUT_FLAG_DIRECT`
  (`AudioPolicyManager::openDirectOutput`), y ninguna API pública pide esa flag para PCM.
- **I16 nunca va directo**: `direct_pcm` declara 16 bits solo hasta 192 kHz, y por debajo de
  192 kHz Android no busca salida directa sin pedirla.
- **EXCLUSIVE nunca se concede**: en todas las aperturas AAudio `obtenido.sharing` es `SHARED`
  (164146, los 5 escenarios). No hay hilos MMAP. **En duda:** hasta #38 la Sonda pedía siempre una sesión de
  audio en AAudio, y AAudio no intenta MMAP si se pide una sesión (lo mostró el Motorola:
  `MMAP not used because sessionId specified`). Este resultado y el de LOW_LATENCY a más de 192 kHz
  ([§ 2](#2-low_latency)) hay que repetirlos con #39, que ya no pide sesión con LOW_LATENCY.
- **Al mezclador**: LOW_LATENCY → `primary output` (`PRIMARY|FAST`, `AudioOut_D`), NONE y AudioTrack →
  `deep_buffer` (`AudioOut_15`) (164146 esc. 5, `hilo.mixPort`).

## 1b. Apps que piden AUDIO_OUTPUT_FLAG_DIRECT

«Observar otra app» (175711, 182120), con audífonos y el DAC en Aux:

| App y archivo | Hilo | Track | HAL | Informe |
|---|---|---|---|---|
| Poweramp, 44,1 kHz | DIRECT `direct_pcm`, flags `DIRECT` | 44100 PCM_32 | 44100 PCM_32, 3552 frames | 175711 esc. 1 |
| Poweramp, 96 kHz | DIRECT `direct_pcm`, flags `DIRECT` | 96000 PCM_32 | 96000 PCM_32, 7680 frames | 175711 esc. 2 |
| Resonāda, 44,1 kHz | DIRECT `direct_pcm`, flags `DIRECT` | 44100 PCM_24_PACKED | 44100 PCM_24_PACKED | 175711 esc. 3 |
| Resonāda, 96 kHz | DIRECT `direct_pcm`, flags `DIRECT` | 96000 PCM_24_PACKED | 96000 PCM_24_PACKED | 175711 esc. 4 |
| Resonāda | DIRECT `direct_pcm`, flags `DIRECT` | 48000 PCM_24_PACKED | 48000 PCM_24_PACKED, 3840 frames | 182120 esc. 1 y 2 |

En todas, el track tiene stream type 3, usage MEDIA y **content type UNKNOWN**, y el ESS está en
`Hifi` (`observacion.muestras[].tracks[]`, `.ess`). La tasa y el formato del archivo llegan al HAL sin
remuestrear.

**Qué piden:** el cliente de Poweramp en `dumpsys media.audio_policy` lleva
`Stream: 3; Flags: 00000001` (= `AUDIO_OUTPUT_FLAG_DIRECT`) con atributos `UNKNOWN / MEDIA /
Source INVALID / Flags 0x0` (`docs/DumpsAudio/02_bloque1_salida_directa/policy_g8_pa2.txt`, mismo G8
y misma ROM, 10-12-2026). Es el patrón de un `android::AudioTrack` nativo (libaudioclient) creado con
stream type MUSIC: el content type UNKNOWN es un efecto secundario, no la causa. Resonāda muestra el
mismo patrón en audio_flinger. Esa vía es privada: `libaudioclient` no es una librería pública del NDK
(análisis en [docs/SalidaDirecta-0.12.0.md](../SalidaDirecta-0.12.0.md)).

Comparación a 96 kHz con la Sonda (164146 esc. 5): mismo formato, máscara, tasa, stream type, usage
y sesión normal; cambia la flag pedida (Poweramp `DIRECT`; AAudio NONE ninguna; AudioTrack
`DEEP_BUFFER` por el ahorro de energía automático con búfer ≥ 100 ms) y el content type (UNKNOWN
contra MUSIC). Poweramp va a `direct_pcm` a 96 kHz; la Sonda, a `deep_buffer` a 48 kHz.

## 1c. La vía privada desde la Sonda

El experimento directo de la Sonda (#24–#25) abre un `android::AudioTrack` nativo con
`AUDIO_OUTPUT_FLAG_DIRECT`, stream MUSIC y estéreo, en un proceso aislado, escribiendo ceros. Solo
funciona en Android 14 (la versión antigua de `AudioTrack::set()` sigue en `libaudioclient`). Cómo
crea y libera el objeto sin mezclar allocators: [Formato.md, Experimento directo](../Sonda/Formato.md#experimento-directo).

194210, corrida 1 (audífonos, DAC en Aux). En todas: `set()` y `start()` = 0, strongCount 1 → 1,
cierre `liberado`, audioserver 1166 → 1166, hilo fuera de standby al capturar.

| Pedido | Hilo | mixPort | HAL (hilo) | Flags del cliente | Frames escritos del hilo | DAC |
|---|---|---|---|---|---|---|
| 44,1 kHz PCM_32 | DIRECT | `direct_pcm` | 44100 PCM_32 | `00000001` | 14 208 | 16 bits / 48 kHz |
| 44,1 kHz PCM_24_PACKED | DIRECT | `direct_pcm` | 44100 PCM_24_PACKED | `00000001` | 14 208 | 16 / 48 |
| 48 kHz PCM_32 | DIRECT | `direct_pcm` | 48000 PCM_32 | `00000001` | 15 360 | 16 / 48 |
| 48 kHz PCM_24_PACKED | DIRECT | `direct_pcm` | 48000 PCM_24_PACKED | `00000001` | 19 200 | 16 / 48 |
| 96 kHz PCM_32 | DIRECT | `direct_pcm` | 96000 PCM_32 | `00000001` | 38 400 | 16 / 48 |
| 96 kHz PCM_24_PACKED | DIRECT | `direct_pcm`¹ | 96000 PCM_24_PACKED | `00000001`¹ | 30 720 | 16 / 48 |
| **44,1 kHz PCM_16** | **MIXER** | **`primary output`** | **48000 PCM_16** | **`00000000`** | (mezclador) | 16 / 48 |
| 48 kHz PCM_16 | DIRECT | `direct_pcm` | 48000 PCM_16 | `00000001` | 19 200 | 16 / 48 |
| 96 kHz FLOAT | DIRECT | `direct_pcm` | 96000 PCM_FLOAT | `00000001` | 30 720 | 16 / 48 |
| 176,4 kHz PCM_32 | DIRECT | `direct_pcm` (no `dop`) | 176400 PCM_32 | `00000001` | 70 560 | 16 / 48 |
| 352,8 kHz PCM_32 | DIRECT | `direct_pcm` | 352800 PCM_32 | `00000001` | 112 896 | 16 / 48 |
| 384 kHz PCM_32 | DIRECT | `direct_pcm` | 384000 PCM_32 | `00000001` | 122 880 | 16 / 48 |
| 44,1 kHz PCM_32, atributos MEDIA/MUSIC | DIRECT | `direct_pcm` | 44100 PCM_32 | `00000001` | 14 208 | 16 / 48 |
| 96 kHz PCM_32, atributos MEDIA/MUSIC | DIRECT | `direct_pcm` | 96000 PCM_32 | `00000001` | 30 720 | 16 / 48 |

¹ En 194210 el dumpsys de esa prueba tardó más de 2 s (`captura.completo: false`) y no trae la parte
de audio_policy; la misma combinación dio `direct_pcm` y `00000001` en la corrida de las 19:20 (no
guardada en Descargas). Las demás filas coinciden en las dos corridas.

- **La flag `DIRECT` basta**: con ella, `direct_pcm` abre a la tasa y el formato pedidos de 44,1 a
  384 kHz, igual que Poweramp. Los atributos MEDIA/MUSIC no cambian nada.
- **`dop` no gana a 176,4 kHz**: también va a `direct_pcm`.
- **44,1 kHz PCM_16 no va directo**: AudioFlinger abre la salida con flags `0x10001` (no `0x1`), el HAL
  responde `Unsupported sampling rate 44100 for Incall Music` (−22) y Android quita `DIRECT` y la manda
  al mezclador de 48 kHz (`createTrack_l(): mismatch between requested flags (00000001) and output flags
  (00000006)`). El HAL de Qualcomm tiene `vendor.audio.feature.incall_music.enable = true` y lee el bit
  `0x10000` como Incall Music; no sé qué agrega ese bit solo en este caso (a 48 kHz PCM_16 pide `0x1`).
  Para la salida directa a 44,1 kHz hay que usar PCM_24_PACKED, PCM_32 o FLOAT.

## 1d. Prueba con señal

Tono de 1 kHz a −40 dBFS durante 2 s, solo a 44,1 kHz PCM_32 por la vía directa, con aviso antes de
sonar. Primera versión (#24d, fundido de 50 ms): la Sonda entregó los 88 200 frames con pico
21 474 700 (esperado 21 474 836, −40,0 dBFS), y la envolvente calculada con la misma fórmula sube de
−73 dBFS en los primeros 5 ms a −40 dBFS a los 50 ms. Al oído **no se notó el fundido y hubo un clic
al inicio y al final**. Con la versión de #24e (fundido de 500 ms entre 500 ms de ceros) **el fundido se
nota al inicio y al final y suena bien**; la envolvente medida sobre lo que se entrega a `write()` sube de
−72 a −40 dBFS en pasos de 50 ms. Falta la prueba de solo ceros al oído, para saber si el clic es del DAC o
del amplificador ([§ 6](#6-quad-dac-ess)).

**Comparar con lo que recibió el HAL no es posible en esta ROM: no tiene el tee sink de AudioFlinger**
(`audioserver` se compiló sin `NBAIO_Tee`; BufLog no tiene escrituras compiladas; no existe una
propiedad que lo encienda; `/data/misc/audioserver` está vacío). Activarlo exigiría recompilar
audioserver. En el informe: `tono.comparacionHal: "sin_datos"`.

## 1e. Lo que recibe el DAC: 16 bits / 48 kHz

Del registro de logcat de cada prueba (`pruebas[].hal`, 194210):

- **Toda salida directa usa el usecase `compress-offload-playback2`** del HAL de Qualcomm: el PCM
  pasa por el DSP (ADSP), con 62 ms de retardo fijo (`audio_extn_utils_compress_get_dsp_latency`).
  El mezclador (44,1 kHz PCM_16) usa `low-latency-playback`.
- **El DAC se configura a 16 bits / 48 kHz en las 14 combinaciones** (`es9218_pcm_hw_params(): bps : 16
  , rate : 48000`, interfaz `TERT_MI2S_RX`), también a 96, 176,4, 352,8 y 384 kHz en 32 bits. El DSP
  convierte la tasa y recorta a 16 bits antes del DAC.
- **`vendor.audio.feature.hifi_audio.enable` no es la causa.** Prueba temporal del 12-12-2026 (19:51–19:55),
  con la propiedad en `true` y solo el HAL de audio reiniciado (`setprop ctl.restart vendor.audio-hal`;
  el HAL registró `Feature HIFI_AUDIO is ENABLED`). Se corrió la «Lista corta» con ceros: vía privada a
  44,1/96/192/384 kHz PCM_32 y AAudio I32 NONE a 96 kHz. **El ES9218 siguió en 16 bits / 48 kHz en
  todas**; las rutas y los usecases no cambiaron (`compress-offload-playback2` en la vía privada,
  `deep-buffer-playback` en AAudio), y el mezclador siguió sonando en los audífonos y en el altavoz.
  Después la propiedad volvió a `false` (su valor de `/odm/etc/build.prop`) y se reinició el HAL.
- **Por qué:** con HIFI_AUDIO activo, el HAL sí calcula un formato HiFi para la interfaz
  (`platform_check_codec_backend_cfg`: 24 bits a 96 kHz; 24 bits a 192 kHz para 384 kHz; 48 kHz para
  44,1 kHz por `napb not active - set non fractional rate`). Pero lo aplica al backend 0, **`SLIM_0_RX`**
  (`SLIM_0_RX Format` y `SLIM_0_RX SampleRate`), mientras que los audífonos salen por **`TERT_MI2S_RX`**
  (`hw_interface_table[9] = TERT_MI2S_RX`, ruta `headphones-hifi-dac`), que es la interfaz del ES9218.
  Leído con tinymix (solo lectura) durante la corrida: `SLIM_0_RX` pasó a `S24_LE` a 48, 96 y 192 kHz;
  **`TERT_MI2S_RX` se quedó todo el tiempo en `S16_LE` / `KHZ_48`**. Sin HIFI_AUDIO, las dos interfaces
  quedan en `S16_LE` / `KHZ_48`. Tampoco está `persist.vendor.audio_hal.dsp_bit_width_enforce_mode`
  (el HAL registra «DSP bitwidth feature is disabled»). El Quad DAC encendido
  (`persist.vendor.audio.hifi.enabled = true`, `ess.mode = 2`) no cambia nada de esto.
- **Conclusión para Core: en esta ROM, el G8 es un dispositivo de 16 bits / 48 kHz en cualquier ruta**
  (mezclador, `direct_pcm` por la vía privada o por la pública, cualquier tasa y formato). La ruta
  directa evita el mezclador de Android, pero el DSP convierte a 16 bits / 48 kHz antes del DAC.

## 1f. La interfaz del ES9218 (TERT_MI2S_RX)

- **Cómo se llega al ES9218:** con el Quad DAC encendido, el amplificador de LineageOS
  (`audio_amplifier.lge.so`) cambia la etiqueta de backend de `SND_DEVICE_OUT_HEADPHONES` a
  `TERT_MI2S_RX` y aplica la ruta `headphones-hifi-dac` de `mixer_paths_tavil.xml`. El HAL de CAF no
  reconoce esa etiqueta (cae al backend 0, `SLIM_0_RX`) y no tiene controles de formato para
  `TERT_MI2S_RX`. Nadie escribe `TERT_MI2S_RX Format` ni `TERT_MI2S_RX SampleRate`: quedan en
  `S16_LE` / `KHZ_48`.
- **Prueba A del 13-12-2026** (`vendor.audio.feature.hifi_audio.enable = true` y
  `persist.vendor.audio.hifi.int_codec = true`, HAL reiniciado): el HAL registra «hifi audio supported on
  internal codec» y calcula 24 bits a 48/96/192 kHz (44,1 → 48 por `napb not active`; 384 → 192), pero
  lo aplica a `SLIM_0_RX`. El ES9218 sigue en **16 bits / 48 kHz** (kernel y registros #01 = `0x00`,
  #06 = `0x44`) en la vía privada a 44,1/96/192/384 kHz y en AAudio a 96 kHz; `TERT_MI2S_RX` sigue en
  `S16_LE` / `KHZ_48`. Después se regresó `hifi_audio` a `false` y se borró `int_codec` (estaba vacía).
- **Fijar el formato en `mixer_paths` sí funciona** (prueba temporal del 12/13-12-2026 con un bind de
  `mixer_paths_tavil.xml`): agregar `TERT_MI2S_RX Format = S24_LE` y `TERT_MI2S_RX SampleRate` a la ruta
  `headphones-hifi-dac` deja al ES9218 en **24 bits / 48 kHz** (con `KHZ_48`) o **24 bits / 192 kHz**
  (con `KHZ_192`) en todas las pruebas por audífonos. La tasa queda fija: el DSP convierte todo a esa
  tasa (también 44,1 y 384 kHz). El altavoz siguió funcionando y los tonos a −40 dBFS sonaron bien.
- **`TERT_MI2S_RX Format` no se reinicia al quitar el bind ni al reiniciar el HAL**: el control del
  kernel conserva el último valor (`S24_LE`) y el HAL nuevo lo toma como valor inicial, así que el ES9218
  siguió en 24 bits / 48 kHz con el `mixer_paths` original. **Solo vuelve a `S16_LE` al reiniciar el
  teléfono** (comprobado el 13-12-2026).
- **Registros del chip** (`/sys/kernel/es9218_dac/registers`, solo lectura; significados de la hoja de datos
  del ES9218P v2.0): #01 [7:6] `SERIAL_LENGTH` (pulsos por palabra: `0x00` = 16, `0x80` = 32), #06 [3]
  `DOP_ENABLE` (el driver escribe `0x44` a 48 kHz y `0x43` a otras tasas), #07 [0] `MUTE`, #64 [0]
  `LOCK_STATUS` (DPLL enganchado; `0xD1` con señal, `0xD0` sin ella) y [7:2] `CHIP_ID` (ES9218P), #72 [3]
  `DOP_VALID` y [1] `I2S_SELECT` (`0x02` en PCM: I2S válido), #29 = `0x06` (clock gearing automático,
  divisor máximo 4). **El DPLL sí da la tasa si se combina con el divisor de reloj** (#65 [3:2]):
  tasa = DPLL × (XI ÷ divisor) / 2³², con XI = 45,1584 MHz en el G8 (no los 49,152 MHz que declara el
  driver). Cuadra exactamente con la tasa del kernel a 44,1, 48, 96 y 192 kHz; por eso el DPLL valía lo
  mismo a 48 y a 192 kHz: el divisor pasó de 4 a 1. En reposo el chip no responde (todo `0x95`). DoP
  estuvo apagado en todas las lecturas.

## 2. LOW_LATENCY

A más de 192 kHz, AAudio FLOAT, I24_PACKED o I32 con LOW_LATENCY (EXCLUSIVE o SHARED) **no abre**:
`AAUDIO_ERROR_INVALID_STATE` incluso tras 4 reintentos de 250 ms (164146 esc. 5: 12 errores
`AAUDIO_ERROR_INVALID_STATE`, todos con `reintentos: 4`). Por debajo de 192 kHz, LOW_LATENCY abre
siempre en el mezclador `primary output` (FAST) a 48 kHz. **LOW_LATENCY no tiene ruta directa en el
G8**: para salida directa hay que pedir NONE. (Medido con la Sonda pidiendo sesión, sin MMAP posible:
pendiente de repetir con #39, ver § 1.)

## 3. Liberación de la salida directa (~614 ms)

`direct_pcm` admite una sola salida abierta (`maxOpenCount: 1` en la captura E de audio_policy de
155341), y Android tarda en soltarla después de cerrar el stream: **~614 ms** medidos en el G8 en
el bloque 7 del motor (`motor/src/salida/liberacion.rs`, `ESPERA_LIBERACION_MS = 1000` con margen).

La Sonda lo confirma:

- Con 150 ms entre pruebas (154502), **ninguna** apertura llega a DIRECT: 152 al mezclador y
  40 que no abren, 24 de ellas con `AAUDIO_ERROR_INVALID_STATE`.
- Con 1 s de espera si la prueba anterior y la nueva pasan de 192 kHz, más hasta 4 reintentos
  (155341): 12 directas, las mismas en todas las corridas siguientes (`esperaPreviaMs`, `reintentos`).
- Aun con la espera, la primera apertura directa de cada tasa (I24_PACKED EXCLUSIVE NONE, que va
  después de las pruebas I16 que terminan en el mezclador) necesitó 2 reintentos
  (164146 esc. 5, pruebas 100 y 116). Los LOW_LATENCY rechazados agotan sus 4 reintentos.

## 4. Lo que dice Android y lo que pasa

Del mismo escenario (164146 esc. 5, `android`):

- `getDevices` describe los audífonos con `tasas: [48000]` y `codificaciones: [PCM_16BIT]`: no
  menciona las tasas altas que sí abren directo.
- `getDirectProfilesForAttributes` (API 33) sí lista PCM_FLOAT, PCM_24BIT_PACKED y PCM_32BIT
  hasta 384 kHz, y PCM_16BIT hasta 192 kHz: coincide con `direct_pcm`.
- `getDirectPlaybackSupport` (API 33) responde `BITSTREAM` (salida directa) para PCM 16, 24, 32 y
  float hasta 192 kHz, pero **a esas tasas todo va al mezclador**. A 352,8 y 384 kHz no se le puede
  preguntar: `AudioFormat.Builder` rechaza la tasa antes de llamar (en 164146 esas consultas no
  quedaron anotadas; desde #18 la Sonda las anota con su error). No sirve para decidir.
- `getSupportedMixerAttributes` (API 34): vacío, `bitPerfect: false`.
- `PROPERTY_OUTPUT_SAMPLE_RATE` 48000, `PROPERTY_OUTPUT_FRAMES_PER_BUFFER` 480; baja latencia y
  pro audio: sí.
- **AudioTrack no puede pedir más de 192 kHz** en este Android 14: `AudioFormat.Builder.setSampleRate`
  lanza `IllegalArgumentException: Invalid sample rate` a 352,8 y 384 kHz (y `getMinBufferSize`
  devuelve -2). Solo AAudio llega a `direct_pcm`.

## 5. La política del fabricante: dop, hifi_playback y direct_pcm

De `/vendor/etc/audio_policy_configuration.xml` (y `audio_policy_configuration_lge.xml`), copiados
en el ZIP de cada informe (`politica/vendor/etc/…`) y resumidos en `mixPortsClave`:

| mixPort | Flags en el XML | Flags con que Android lo cargó (captura E) | Perfiles |
|---|---|---|---|
| `direct_pcm` | `DIRECT` | `DIRECT` | PCM_16 hasta 192 kHz; PCM_8_24, PCM_24_PACKED y PCM_32 hasta 384 kHz |
| `dop` | `DIRECT\|DOP` (en los dos XML) | **solo `DIRECT`** | PCM_32 a 176,4 y 352,8 kHz |
| `hifi_playback` | ninguna | ninguna | dinámico (sin formato) |

**`dop` y `hifi_playback` no se alcanzan**: ninguna prueba (AAudio ni AudioTrack, ninguna tasa,
formato ni modo del DAC) terminó en un hilo de esos mixPorts (164146, `mixPortsClave`: `llego: false`
en los 5 escenarios; también en 155341 y 160508). Android descarta la flag `DOP` de LG al cargar la
política; `dop` queda como un segundo DIRECT a 176,4/352,8 kHz en 32 bits que `direct_pcm` ya cubre.
`hifi_playback` estuvo cerrado en reposo (`curOpenCount: 0`).

## 6. Quad DAC (ESS)

- Activar el Quad DAC en los ajustes de la ROM cambia **una** propiedad de audio:
  `persist.vendor.audio.hifi.enabled` `false` → `true` (155341 `sistema.propiedades` contra
  164146 `escenarios[].propiedades`).
  (`persist.vendor.audio.ess.avc_volume` cambió de -10 a -14, pero es un ajuste manual de volumen.)
- **No cambia ninguna ruta**: 160508 esc. 2 (DAC encendido) contra esc. 1 (apagado): 0 de 192
  combinaciones cambian de ruta, tasa ni formato del HAL. La política de Android en reposo es
  idéntica (mismos perfiles, flags y outputs).
- **El ESS se activa en las dos rutas**: con cualquier stream abierto a los audífonos, `Es9018 State`
  pasa de `Bypass` (reposo) a `Hifi`, tanto en el mezclador como en `direct_pcm`
  (164146, todos los escenarios: `resumen.essPorRuta`, `estadoHifi` = `pruebas` en las dos rutas).
  `Es9218 Bypass` **se queda en On** siempre: no indica si el ESS está en uso. `HiFi Function`
  sigue en Off y `RX HPH Mode` en `CLS_H_HIFI`.

- **Tiempos del ESS** (194210, `pruebas[].hal.tiemposMs`, desde el `set()` de la Sonda): el HAL
  arranca el stream a los 140–155 ms; el ESS pasa de `BYPASS` a `HIFI` entre 20 y 45 ms después
  (con un reset por GPIO, `es9218_reset_gpio_H/L`), recibe el formato y se quita el mute unos 40 ms
  después (unos 70–85 ms tras el arranque del HAL). Al cerrar, el HAL hace standby, el ESS se mutea y se
  apaga entre 280 y 400 ms después de que la Sonda cierra, y unos 2 s más tarde pasa de `HIFI` a
  `LPB` (`es9218p_sabre_hifi2lpb`). Si se oye un clic al abrir o cerrar sin señal, viene de estas
  transiciones, no de lo que escribe la app (pendiente de confirmar al oído, § 1d).

### Modos del DAC

| Modo (ajustes de la ROM) | `persist.vendor.audio.ess.mode` | `Es9018 HEADSET TYPE` (tinymix) | Informe |
|---|---|---|---|
| Normal | 0 | 1 | 164146 esc. 1 |
| Alta impedancia | 1 | 2 | 164146 esc. 2 y 3 |
| Aux con alta impedancia | 2 | 3 | 164146 esc. 4 y 5 |

Los seis controles `*_HARMONIC` (NORMAL, ADVANCE, AUX × izquierdo/derecho) valen `-1 -1 -1 -1` en
los tres modos, en reposo y con el stream abierto: **no indican el modo**. (En 164146 el
`Es9218 AUX_HARMONIC RIGHT` no se leyó por un error de nombre corregido en #16; leído a mano vale
`-1 -1 -1 -1`.) El modo **no cambia rutas, tasas ni formatos** (164146 esc. 3 contra esc. 5,
y esc. 1, 2 y 4 entre sí: 0 diferencias).

Otros controles del ESS, iguales en los tres modos: filtro digital 9 (`LGE ESS DIGITAL FILTER SETTING`,
`HIFI Custom Filter`), `Es9018 AVC Volume` 10, `Es9018 Dop` 0, impedancia medida `HPHL Impedance` 854.

**Después de reiniciar, la ROM no vuelve a aplicar `ess.mode` al chip.** En 182120 (tras un reinicio:
las sesiones de audio volvieron a números bajos, 137 y 729, y Shizuku ya no corría) las propiedades
siguen en `ess.mode = 2` y `digitalFilter = 0`, pero el ESS está en `Es9018 HEADSET TYPE = 1` (Normal)
y `LGE ESS DIGITAL FILTER SETTING = 8` (`escenarios[].propiedades` contra `muestras[].ess`). Para que
el modo elegido valga hay que volver a elegirlo en los ajustes después de cada reinicio.

## 7. Altavoz

Todo va al mezclador a 48 kHz en 16 bits: LOW_LATENCY → `primary output`, NONE y AudioTrack →
`deep_buffer` (153810: 28 al mezclador, 11 que no abren). AAudio FLOAT e I32 a 352,8/384 kHz no
abren (`INVALID_STATE`) y AudioTrack no pasa de 192 kHz.

## 8. Niveles de acceso

- Con **Shizuku** (shell, uid 2000) las rutas y los hilos salen igual que con root (153953 contra
  153810), pero **getprop como shell no ve las propiedades de audio del fabricante**: 1 propiedad
  contra 97 con root (SELinux; confirmado por adb: 0 con `shell`, 96 con `su`).
- `tinymix` (estado del ESS) solo con root.
- Sin permisos (nivel 1) no se ve el hilo: la Sonda solo sabe qué concedió AAudio/AudioTrack.

## 9. Para Nepantla

- Salida directa en el G8 **con API pública** = **AAudio, performance NONE, 352,8 o 384 kHz,
  FLOAT / I24_PACKED / I32**. Todo lo demás pasa por el mezclador a 48 kHz.
- A la tasa del archivo (44,1, 48, 96 kHz…) solo se llega pidiendo `AUDIO_OUTPUT_FLAG_DIRECT` por la
  vía privada (`android::AudioTrack` nativo), como Poweramp y Resonāda. Funciona en este Android 14
  con el esquema de memoria del experimento ([§ 1c](#1c-la-vía-privada-desde-la-sonda)); en PCM_16 a
  44,1 kHz no, por el HAL (usar 24 o 32 bits).
- **En esta ROM el G8 es un dispositivo de 16 bits / 48 kHz en cualquier ruta**
  ([§ 1e](#1e-lo-que-recibe-el-dac-16-bits--48-khz)): `direct_pcm` no es bit-perfect hasta el DAC. La
  ruta directa evita el mezclador de Android y su remuestreo, pero no el del DSP, y no hay propiedad que
  lo cambie (`hifi_audio` configura `SLIM_0_RX`, no la interfaz del ES9218).
- No usar LOW_LATENCY para la salida directa; no esperar EXCLUSIVE/MMAP (pendiente de confirmar con #39).
- Esperar ~1 s antes de reabrir una salida de más de 192 kHz, y reintentar ante `INVALID_STATE`.
- AudioTrack no sirve para más de 192 kHz en Android 14.
- El Quad DAC y su modo se aplican igual al mezclador y a la ruta directa. `hifi_playback` y `dop` no
  se alcanzan ni con API pública ni en lo observado de Poweramp y Resonāda (las dos van a `direct_pcm`).
- Tras un reinicio, el modo del DAC puede no estar aplicado aunque la propiedad lo diga.

## Pendiente

- Al oído, solo ceros: si se oye clic al abrir y unos 2 s después de cerrar (§ 1d, § 6).
- Repetir AAudio EXCLUSIVE y LOW_LATENCY con #39 (sin sesión, para que MMAP sea posible).
- El experimento directo en el Motorola (Android 17 ya no tiene la versión antigua de `set()`).
- Bluetooth y USB DAC.
- Repetir con la ROM de fábrica de LG (la flag `DOP` y `hifi_playback` podrían comportarse distinto).

## Pendiente para DAP OS

- **Dos parches al HAL de audio del G8** (`/vendor/lib/hw/audio.primary.msmnile.so`, código de
  `LineageOS/android_hardware_qcom_audio`, rama `lineage-21.0-caf-sm8150`), que van juntos porque los dos
  enseñan al HAL de CAF las interfaces del ES9218P que hoy solo conocía el HAL de LG:
  1. **Backend `TERT_MI2S_RX` (tasa por canción):** [parches/hal-tert-mi2s-backend.patch](parches/hal-tert-mi2s-backend.md)
     (escrito, sin compilar). Con él, el HAL escribiría bits y tasa del stream en `TERT_MI2S_RX` en vez de en
     `SLIM_0_RX`, y `native_audio_mode` tendría efecto para la familia de 44,1 kHz. Probado con binds de
     `mixer_paths`: el kernel acepta el bus a 24 bits y 44,1/48/96/192 kHz ([§ 1f](#1f-la-interfaz-del-es9218-tert_mi2s_rx));
     `TERT_MI2S_RX` no tiene 352,8 kHz. La prueba B (`native_audio_mode` solo) quedó descartada: sin este
     parche no llega al ES9218P.
  2. **Usecase `dop-playback` por `TERT_TDM_RX_0` (DoP):** ver [experimento-dop-g8.md](experimento-dop-g8.md#pendiente-de-dap-os-dop-por-tert_tdm_rx_0).
     Por `TERT_MI2S_RX` está descartado (en DoP el ES9218P pasa a `MASTER_MODE` y el SoC ya es maestro:
     contienda de reloj), y la Sonda lo rechaza (#37). Por `TERT_TDM_RX_0` el device tree ya declara reloj
     externo (sin dtbo); faltan en el HAL el usecase, los dispositivos `…_HIFI_DACDOP`, `Es9018 Dop` y la
     tasa del TDM. La Sonda conserva el generador DoP64 y la lectura de `DOP_VALID` (#72 [3]) para probarlo.

  Los dos exigen compilar e instalar un binario del sistema (por ejemplo con un módulo de Magisk) y
  reiniciar el teléfono después de cada prueba, porque `TERT_MI2S_RX Format` queda pegado hasta reiniciar.
  **El reloj XI del ES9218P en el G8 es de 45,1584 MHz, no los 49,152 MHz que declara el driver**
  (`es9218_mclk`, que no usa para nada): con 45,1584 MHz, DPLL × (XI ÷ divisor de #65) / 2³² da la tasa del
  kernel a 44,1, 48, 96 y 192 kHz, y con 49,152 MHz no cuadra ninguna. Importa para leer la tasa del chip y
  para DoP: en DoP64 el driver pone CLK = XI ÷ 2 = 22,5792 MHz, justo 128 × 176,4 kHz.
