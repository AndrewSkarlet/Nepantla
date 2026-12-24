# Salida directa en Android 14: qué puede pedir una app sin root

> **Retirada en 0.13.0 (punto D).** Nepantla Core ya no usa la ruta directa: la Sonda mostró que en el
> LG G8 el DAC recibe 16 bits / 48 kHz igual, y el Moto no tiene salidas directas PCM. Este documento
> queda como historia de la investigación (ver `docs/Propuesta-ModosSalida-0.13.0.md`).

Investigación del bloque 2 de Nepantla 0.12.0. Fuentes: código de AOSP en la etiqueta
`android-14.0.0_r1` (enlaces al final) y los dumps de `docs/DumpsAudio/` (índice por versión en su `LEEME.md`).

## Por qué el bloque 1 cayó en `deep_buffer`

`AudioPolicyManager::openDirectOutput` (AudioPolicyManager.cpp, ~línea 1430) descarta la salida
directa antes de buscar perfiles:

```cpp
// skip direct output selection if the request can obviously be attached to a mixed output
// and not explicitly requested
if (((flags & AUDIO_OUTPUT_FLAG_DIRECT) == 0) &&
        audio_is_linear_pcm(config->format) && config->sample_rate <= SAMPLE_RATE_HZ_MAX &&
        audio_channel_count_from_out_mask(config->channel_mask) <= 2) {
    return NAME_NOT_FOUND;
}
```

`SAMPLE_RATE_HZ_MAX` vale **192000** (`services/audiopolicy/common/include/policy.h`). Así, PCM
estéreo ≤ 192 kHz sin el flag `AUDIO_OUTPUT_FLAG_DIRECT` va al mezclador. Con uso MEDIA, el flujo es
`AUDIO_STREAM_MUSIC`, y con `audio.deep_buffer.media=true` (Qualcomm) el flag vacío se vuelve
`DEEP_BUFFER` (`getOutputForDevices`). Esto coincide con lo medido: I32 y float a 96 kHz cayeron en
`deep_buffer`. La hipótesis queda confirmada.

Cuando sí se busca un perfil directo, gana el **primer** perfil compatible del módulo, salvo que uno
tenga offload (`searchCompatibleProfileHwModules`). En el G8, `direct_pcm` (puerto 6) va antes que
`dop` (puerto 7).

## Vías y su viabilidad en Android 14

| Vía | ¿Pide DIRECT para PCM? | Viable en el G8 | Notas |
|---|---|---|---|
| **PCM > 192 kHz** (352.8 / 384 kHz), AudioTrack o AAudio, API pública | No hace falta: el corte de arriba solo aplica a ≤ 192 kHz | **Probable** (probar con el Laboratorio) | `direct_pcm` admite PCM_32, 8_24 y 24_PACKED a 352.8/384 kHz. Implica que Core sobremuestree con SoXR ×2/×4/×8. No es bit-perfect, pero evita el mezclador y el volumen va por hardware. |
| **AAudio exclusivo (MMAP)**, API pública (NDK) | El perfil `mmap_no_irq_out` es `DIRECT\|MMAP_NOIRQ` | Probable, **solo 48 kHz / 16 bits** | Requiere `SHARING_MODE_EXCLUSIVE` + `LOW_LATENCY`. Core tendría que remuestrear a 48 kHz y reducir a 16 bits con dither él mismo: AAudio convierte sin dither. |
| **Offload** (`AudioTrack.Builder.setOffloadedPlayback`) | Sí: `COMPRESS_OFFLOAD` fuerza DIRECT (`AudioTrack.cpp` ~l. 490) | **No** | `compressed_offload` del G8 no lista ningún PCM (solo MP3, FLAC, ALAC, APE, AAC, WMA), y `AudioFormat` no tiene codificación pública para FLAC/ALAC. |
| **HW A/V sync** (`AudioAttributes.FLAG_HW_AV_SYNC`, pública) | Sí: `audio_flags_to_audio_output_flags` agrega `HW_AV_SYNC\|DIRECT` | **No** | Exige un perfil con `HW_AV_SYNC` (túnel de TV) y no puede caer al mezclador: `getOutputForDevices` devuelve error (`non_direct_output`). Además exige marcas de tiempo en los datos. |
| **USB bit-perfect** (`AudioManager.setPreferredMixerAttributes`, API 34) | Mezclador bit-perfect, no DIRECT | **No** en G8 ni Motorola | `hifi_playback` reporta `mixerBehaviors: 0` en ambos teléfonos. Útil en otros con DAC USB. |
| **AAudio / AudioTrack / OpenSL ES normales** | No | — | Los flags solo salen del modo de rendimiento (`NONE`→ninguno, `LOW_LATENCY`→`FAST\|RAW`, `POWER_SAVING`→`DEEP_BUFFER`; `AudioStreamTrack.cpp` l. 75–92) y de `AudioAttributes`. Ninguno es DIRECT. |
| **Java por reflexión** (API oculta) | No existe | — | `AudioAttributes` no tiene flag que se traduzca a `AUDIO_OUTPUT_FLAG_DIRECT` (solo `HW_AV_SYNC`, `LOW_LATENCY`, `DEEP_BUFFER`). Además, desde Android 9 la API oculta está restringida. |
| **`android::AudioTrack` nativo** (libaudioclient) con `AUDIO_OUTPUT_FLAG_DIRECT` | Sí | **Privado: no recomendado** | `libaudioclient.so` no está en `public.libraries.android.txt`. Desde Android 7 el *linker namespace* de una app (targetSdk ≥ 24) no puede cargarla. Saltarlo requiere trucos del enlazador (p. ej. invocar al cargador con una dirección de llamada de una librería del sistema). La ABI de C++ no es estable: la clase y los constructores cambian entre versiones y fabricantes. Riesgo de cierres. |

### Lo que indica el dump de Poweramp

Su pista tiene `Flags: 00000001` (DIRECT) y atributos `CT UNKNOWN / Usage MEDIA / Source INVALID`.
Ese patrón es el de un `android::AudioTrack` nativo creado con *stream type* MUSIC: al convertir un
stream type a atributos, el contenido queda `UNKNOWN`. El `CT UNKNOWN` es un efecto secundario, no la
causa. Lo que lo lleva a DIRECT es el flag. Con DVC (volumen propio), Poweramp usa una pista normal y
cae en `deep_buffer`, como Nepantla. El dump no permite saber cómo carga `libaudioclient`.

## Conclusión

- Con API pública, **la única forma de llegar a `direct_pcm` en el G8 es pedir PCM > 192 kHz**. El
  Laboratorio ya ofrece 352.8 y 384 kHz para comprobarlo.
- La segunda vía pública es **MMAP exclusivo a 48 kHz / 16 bits**. Evita el mezclador, pero obliga a
  Core a entregar 48/16 con dither.
- Igualar a Poweramp a la frecuencia del archivo (p. ej. 96 kHz) requiere la vía privada
  (libaudioclient). No se implementa sin una decisión explícita.
- Regla de diseño vigente: en ruta DIRECT, Core no aplica volumen digital.

## Resultados del Laboratorio (bloque 1b)

Dumps en `docs/DumpsAudio/02_bloque1_salida_directa/` (`g8_*`, `moto_*`, `policy_*_3528/384`, `*_g8_pa2`).

| Prueba | Resultado |
|---|---|
| G8 audífonos · AAudio I32 · 384 kHz | Hilo `type 1 (DIRECT)` a 384000 Hz, HAL `PCM_32_BIT`, flags `DIRECT\|DEEP_BUFFER` (el `DEEP_BUFFER` lo añade la política por `audio.deep_buffer.media`; no impide DIRECT). Volumen por hardware. |
| G8 audífonos · AAudio I32 · 352.8 kHz | Igual, a 352800 Hz. Cae en `direct_pcm`, no en `dop`. Tono limpio. |
| G8 · AudioTrack Java · 352.8 / 384 kHz | Rechazado: no hay pista activa en `g8_at_*` (Java no pasa de 192 kHz). |
| Motorola · EarPods USB · AAudio I32 · 352.8 / 384 kHz | Se abre, pero cae en el mezclador primario (48 kHz, HAL y procesamiento `PCM_32_BIT`, salida `USB_HEADSET`). Android remuestrea a 48 kHz y aplica −24 dB por software. |
| G8 · Poweramp (`*_g8_pa2`) | `direct_pcm` a 96 kHz / `PCM_32`; la pista pide el flag DIRECT (`Flags: 00000001`) con `CT UNKNOWN`. |

**Conclusión:** abrir a más de 192 kHz no garantiza DIRECT. Hay que decidir antes de abrir.

## Detector de salida (bloque 2)

`AudioManager.getDirectProfilesForAttributes(MEDIA/MUSIC)` (Android 13+). Regla
(`ReglaSalida.proponer`, con pruebas en `DetectorSalidaTest`):

1. Si algún perfil **PCM de 32 bits** anuncia más de 192 kHz → **AAudio I32** a 352.8 kHz (familia
   44.1) o 384 kHz (familia 48), rendimiento *Ninguno*, sobremuestreo en Core con SoXR y **sin volumen
   digital**. Si falta la de la familia, se usa la otra frecuencia alta.
2. Si no → **mezclador**: la frecuencia de la ruta actual (sondeo AAudio; si falla, la propiedad del
   primario), **I32**, **baja latencia** (FAST, nunca `deep_buffer`), volumen en Core.

Límites conocidos:

- La lista **junta** los perfiles de todas las salidas DIRECT del dispositivo
  (`getProfilesForDevices`): en el G8 trae `direct_pcm`, `dop`, offload, voip… sin decir de cuál viene
  cada uno. Un perfil PCM 32 que solo tiene 176.4/352.8 kHz es la firma de DoP; el detector avisa, y en
  el G8 el dump confirma que gana `direct_pcm`.
- La lista sale **vacía** si hay un efecto activo que no se puede descargar al hardware
  (`isNonOffloadableEffectEnabled`), p. ej. un ecualizador del sistema. Entonces la regla elige el
  mezclador.
- El **formato** del mezclador no se puede consultar con API pública (AAudio por la vía clásica abre en
  float si no se pide formato; `getSupportedMixerAttributes` solo existe para USB en Android 14+). Se
  elige I32: coincide con el Motorola (HAL y procesamiento `PCM_32_BIT`), y si el mezclador procesa en
  float, la conversión desde 32 bits no pierde nada audible.
- En el mezclador, Android sigue aplicando el volumen del sistema además del de Core.

## Pruebas del detector (bloque 2) y la caída a `deep_buffer`

Dumps `docs/DumpsAudio/03_bloque2_detector/` (`g8_det_aud_*` y `moto_det_aud_*`). Línea de tiempo del G8 sacada del historial
de hilos de `media.audio_flinger` (pistas de Nepantla):

| Hora | Prueba | Aperturas | Resultado |
|---|---|---|---|
| 11:47:09 | altavoz, 384 kHz | **4 en 530 ms** (sesiones 1361, 1369, 1377, 1385) | la 1.ª abrió `AudioOut_22D` DIRECT; las otras 3 cayeron en `deep_buffer`; el hilo DIRECT se cerró a las 09.950 tras escribir un búfer (30 724 frames) |
| 11:48:18 | altavoz, 352.8 kHz | 1 | DIRECT (`AudioOut_23D`) |
| 11:49:33 | audífonos, 352.8 kHz | 1 | DIRECT (`AudioOut_26D`) |
| 11:49:56.900 | audífonos, 384 kHz | 1 | `deep_buffer`: `AudioOut_26D` (el de 352.8) **se cerró a las 11:49:57.514**, 0.6 s después de pedir la nueva |

Motorola: en las cuatro pruebas (USB y altavoz, ambas familias), pista FAST en `AudioOut_1D` a 48 kHz / `PCM_32_BIT`, sin remuestreo.

**Causa:** el experimento cierra el flujo AAudio anterior (`requestStop` + `close`, síncronos) antes de
abrir el nuevo, pero Android libera la salida directa **después**. Como `direct_pcm` admite una sola
salida abierta (`maxOpenCount: 1`), `openDirectOutput` no puede abrir otra y la política manda el flujo
al mezclador (`non_direct_output`). A las 11:47:09 pasó lo mismo cuatro veces seguidas. Cuatro aperturas
en medio segundo solo pueden venir de cuatro llamadas a `iniciar` (el experimento nunca reabre solo):
lo más probable son toques repetidos antes de que el botón se deshabilitara.

**Corrección (bloque 2b, solo el experimento):**

- Core espera a que Android libere la salida: si el flujo anterior o el nuevo pasan de 192 kHz y el
  cierre fue hace menos de 1 s, espera el resto antes de abrir (`espera_necesaria`). Medido: 614 ms.
- Un toque mientras hay una apertura en curso se ignora y queda anotado.
- Bitácora en el Laboratorio: cada pedido, apertura (frecuencia aceptada, deviceId, sesión, ráfaga),
  arranque, rechazo, cierre (con lo que tardó), reapertura, desconexión/error (desde el callback de
  error de AAudio) y espera, con hora local en milisegundos para cruzarla con dumpsys.
- Para el motor (bloques 3 y 4): todo cambio de frecuencia en ruta DIRECT tiene que esperar a que se
  libere la salida, o reutilizar la misma salida si la frecuencia no cambia.

## Bloque 2c: altavoz del G8 y controles del Laboratorio

- **Altavoz del G8 en DIRECT:** con 352.8 o 384 kHz el hilo DIRECT al altavoz se abre (latencia
  `unavail`), pero no suena. Empieza a sonar solo al bloquear el teléfono (`screen_state=off` hacia el
  HAL) y se corta otra vez al cambiar la prueba. Es un fallo del HAL. **Regla del detector:** la ruta
  directa solo se propone para `TYPE_WIRED_HEADPHONES`, `TYPE_WIRED_HEADSET`, `TYPE_LINE_ANALOG`,
  `TYPE_LINE_DIGITAL` y `TYPE_USB_*`. Altavoz, auricular, Bluetooth y dispositivo desconocido van
  siempre al mezclador, aunque haya perfiles directos, y «Por qué» lo explica.
- **Un solo flujo en el Laboratorio:** la propuesta y la prueba manual comparten el flujo del
  experimento. La barra inferior lo pausa (`requestPause`/`requestStart` en AAudio, `pause`/`play` en
  AudioTrack) y lo detiene («Detener»), igual que la prueba del motor. Abrir una prueba detiene antes lo
  que esté sonando, con la espera de liberación DIRECT.

## Bloque 3: el detector en el motor de reproducción (Core 0.5.0)

- **Plan de salida.** El reproductor arma el plan con el detector
  (`ReglaSalida.plan`) y Core lo aplica a cada pista (`salida/plan.rs`):
  - **Directa** (audífonos con cable, línea o USB con perfil PCM 32 bits a más de
    192 kHz): AAudio I32 a 384 kHz fijos (predeterminado, nunca reabre) o por familia
    (352.8 / 384 kHz, reabre al cambiar de familia), rendimiento Ninguno.
  - **Mezclador** (todo lo demás): AAudio I32 a la frecuencia del mezclador (sondeo de la
    ruta actual), baja latencia (FAST, nunca `deep_buffer`).
- **Procesamiento.** Decodificación en f64 (16/24/32 bits y float32 exactos), SoXR en f64
  de calidad alta o muy alta a la frecuencia exacta de la salida y conversión final a
  entero de 32 bits (sin dither: el redondeo queda en ~−186 dBFS). Dentro de la misma
  frecuencia de salida nunca se reabre (gapless).
- **Nunca fallar.** Si Android rechaza la directa, la pista se reconfigura al mezclador
  (`RUTA_ALTERNA`); si rechaza baja latencia, se reintenta sin FAST (`SALIDA_REINTENTO`).
  Antes de abrir se espera la liberación de la salida directa anterior
  (`ESPERA_LIBERACION_SALIDA`).
- **Volumen.** En las dos rutas manda el volumen del sistema (la barra del reproductor
  mueve `STREAM_MUSIC`). Core no aplica volumen digital; hoy no hay normalización ni
  preamp.
- **Uso.** Todo flujo AAudio de Core (reproducción, sondeo, experimento) sale con
  `USAGE_MEDIA` / `CONTENT_TYPE_MUSIC`. Antes, los flujos del crate `ndk` no podían fijar el
  uso y en el G8 las pistas de baja latencia salían como `USAGE_GAME`.
- **Cambio de dispositivo.** Si AAudio desconecta el flujo, el reproductor vuelve a
  detectar y abre una sesión nueva en la misma posición (máximo 3 intentos en 10 s). Si
  cambia un dispositivo sin desconexión y la salida que toca es otra, también reabre.
  La sesión anterior se detiene y se espera su hilo antes de abrir la nueva.
- **Ruta visible.** Píldora del reproductor (modo avanzado), Ajustes y Laboratorio:
  «Directa 384 kHz» / «Mezclador 48 kHz» (« · alterna» si Android rechazó la directa).

## Bloque 3b: margen anti-saturación y detección en segundo plano

- **Margen de −1 dB** en f64 antes de remuestrear (siempre en la directa fija a 384 kHz),
  constante `MARGEN_REMUESTREO_DB` en `motor/src/remuestreo.rs`. Medido con SoXR muy alta
  44.1 → 384 kHz: una cuadrada limitada en banda con pico de muestra de −0.01 dBFS da
  **+0.29 dBFS** entre muestras (−1 dB alcanza); una cuadrada sin limitar a escala completa
  (peor caso sintético) da **+3.0 dBFS** (−1 dB no alcanza y queda `MUESTRAS_SATURADAS`).
- **Detección fuera del hilo principal.** Si la detección está en caché, el plan va con la
  sesión. Si no, el reproductor arranca la sesión con el plan pendiente: Core abre el archivo
  y lo espera antes de abrir la salida (máximo 3 s; después sigue sin plan), mientras un hilo
  aparte detecta y lo entrega con `nativeFijarPlan`. La revisión al cambiar de dispositivo
  también corre en ese hilo.

## Bloque 4: ReplayGain en Core

**Etiquetas.** Core las lee al abrir la pista (`motor/src/replaygain.rs`):

| Contenedor | Etiquetas |
|---|---|
| FLAC, Ogg Vorbis | `REPLAYGAIN_TRACK_GAIN/PEAK`, `REPLAYGAIN_ALBUM_GAIN/PEAK` |
| MP3 | ID3v2 `TXXX:REPLAYGAIN_*` o APEv2 |
| M4A | átomos libres `----:com.apple.iTunes:REPLAYGAIN_*` |
| Ogg Opus | `R128_TRACK_GAIN` / `R128_ALBUM_GAIN` (Q7.8, referencia −23 LUFS) |
| WAV | bloque RIFF `id3 ` con `TXXX:REPLAYGAIN_*` |

La ganancia de una etiqueta se lleva de su referencia a la elegida: `g + ref − ref_etiqueta`. RG 2.0 usa −18 LUFS y R128 usa −23 LUFS.

**Modos.**
- Álbum (predeterminado): usa el valor de álbum y, si falta, el de pista.
- Pista.
- Apagado.

El preamp va de −6 a +6 dB y la referencia puede ser −23, −18, −16 o −14 LUFS.

**Sin etiquetas.**
- La app pide a Core un análisis EBU R128 (crate `ebur128`: integrada, pico real y pico de muestra) en un hilo de prioridad mínima.
- Guarda el resultado en su propia base `nepantla_sonoridad.db`, por id de MediaStore. Nunca escribe en los archivos del usuario.
- El análisis se usa desde la siguiente reproducción.
- El valor de álbum existe solo cuando están analizadas todas las pistas del álbum que conoce MediaStore. Se calcula como la media de potencia ponderada por duración, una aproximación de la integrada del álbum que no repite el compuerteo sobre todos los bloques juntos.

**Dónde se aplica.**
- La ganancia va en f64, justo después de la decodificación y antes del margen de −1 dB y de SoXR.
- Protección de pico: si se conoce el pico (de la etiqueta o del análisis), la ganancia se limita para que el pico no supere 0 dBFS.
- El volumen del sistema no cambia. ReplayGain es la única ganancia de Core además del margen.
- En la ruta directa también se aplica: es una ganancia por pista, no un control de volumen.

**Dónde se ve.**
- La píldora añade «RG» cuando hay ganancia aplicada.
- Ajustes tiene la sección ReplayGain.
- El Laboratorio muestra la fila «ReplayGain» en Resumen y la etapa ReplayGain en Pipeline.
- El informe exportado incluye la línea «ReplayGain» con modo, preamp, referencia, pico y fuente.
- La bitácora registra el evento `GANANCIA_APLICADA`.

**Límite conocido.** Core todavía no decodifica Opus. Las etiquetas R128 se leen y tienen pruebas, pero reproducir `.opus` queda para un bloque siguiente.

## Bloque 4b: nombre del dispositivo de salida

La píldora, «Ahora:» en Ajustes y el Laboratorio muestran `AudioDeviceInfo.getProductName()` después de quitarle prefijos como «USB-Audio - ».

Se muestra el tipo traducido en lugar del nombre cuando el nombre:
- está vacío;
- es igual a `Build.MODEL`, que Android usa para el altavoz y el auricular;
- es «h2w», el conector de 3.5 mm;
- es genérico («USB Audio», «Generic»…).

| Tipo de Android | Se muestra |
|---|---|
| USB | «Audífonos USB» |
| Cable | «Audífonos con cable» |
| Altavoz | «Altavoz» |
| Bluetooth | «Bluetooth» |

La bitácora registra el nombre crudo, el tipo y el código de tipo en `PLAN_SALIDA` (campo `dispositivo_android`) y en `DISPOSITIVO_SALIDA`, que se emite cada vez que cambia el nombre mostrado.

## Correcciones tras las pruebas en teléfono (#4.7 a #4.11)

1. **Uso GAME.** En los dumps del G8, toda pista FAST de Nepantla aparece con `Usg e` (GAME), aunque Core pide MEDIA. El contenido MUSIC (`CT 2`) sí se respeta, y las pistas sin baja latencia salen MEDIA.
   - El sondeo del mezclador ahora se abre sin FAST y se hace solo al cambiar de dispositivo. Core guarda la frecuencia y, si hay plan, usa la de la app.
   - La pista FAST del mezclador se deja en baja latencia (decisión de las pruebas): en el G8 `deep_buffer` mezcla en enteros de 16 bits y el hilo primario en float; se prefiere la calidad.
2. **Reutilizar el flujo.** Al terminar una sesión, el flujo AAudio sano queda estacionado dando silencio 2.5 s.
   - Si la siguiente sesión pide la misma frecuencia, formato, canales, ruta y dispositivo, lo adopta con su búfer vacío: no se cierra el hilo DIRECT ni se espera la liberación.
   - Un cambio de dispositivo, un error o el Laboratorio lo descartan.
3. **Margen ajustable y limitador.**
   - «Margen antes de remuestrear»: de 0 a −9 dB, −3 dB por defecto. Si ReplayGain ya baja la señal, se aplica solo lo que falta.
   - Limitador suave después de SoXR: techo −0.3 dBFS de pico de muestra sin rodilla, anticipación 1.5 ms. (Bloque 6: ya no estima picos entre muestras; con un pico de −0.62 dBFS limitaba 178 056 muestras en el Motorola. Solo cuentan las muestras cuya ganancia bajó más de 0.001 dB.)
   - Ambos actúan solo con remuestreo.
4. **Nombre del backend.** El backend se llama «AAudio nativo» (`AAUDIO_NATIVO`).
5. **Privacidad al exportar.** En lo exportado, los nombres Bluetooth (y de prótesis auditivas) se cambian por el tipo, salvo con «Incluir nombres de dispositivos al exportar». Los nombres de chips USB se quedan.

## Bloque 5a: formatos (Core 0.6.0)

| Formato | Quién lo lee | Notas |
|---|---|---|
| FLAC, MP3, AAC-LC, ALAC, WAV, AIFF, CAF, Vorbis | Symphonia 0.6.1 | ALAC y AIFF verificados idénticos a su WAV |
| Opus | libopus (adaptador de Symphonia, compilada con el motor) | Solo hasta 2 canales |
| APE | ape-decoder 0.3 (Rust) | 8 a 32 bits |
| WavPack | libwavpack 5.6.0 (BSD, `terceros/wavpack`) | Con WavPack DSD desde 0.29.0; sin el formato anterior a 4.0 |
| DSF, DFF | Conversión propia de Core | Sin DST ni DoP |

**DSD.**
- Se diezma con un FIR de fase lineal (Kaiser, 110 dB): plano hasta 30 kHz y −100 dB o menos desde 100 kHz.
- La salida va a 352.8 kHz (o 384 kHz en la familia de 48 kHz). Después sigue el plan:
  - directa por familia: sin remuestrear;
  - directa fija o mezclador: SoXR.
- Ganancia 1: 0 dB SACD equivale a −6 dBFS.

**Multicanal.**
- Downmix ITU-R BS.775 en f64 por las posiciones del archivo: centro y envolventes −3 dB, LFE descartado.
- Normalizado para no saturar (5.1: −7.66 dB).

**ReplayGain.**
- APE y WavPack: APEv2.
- DSF: ID3v2. DFF: bloque «ID3 ».
- Opus: `R128_*`, que ya suena de punta a punta.

**Formatos de la biblioteca.** El Laboratorio (pestaña Formatos) cuenta la biblioteca por extensión y marca lo que Core todavía no lee.

## Comportamiento conocido: LG G8 marca las pistas FAST como USAGE_GAME

- **Qué pasa:** en el LG G8 (ROM de LG), toda pista de baja latencia (FAST) queda registrada en AudioFlinger con `USAGE_GAME` (`Usg e`), aunque Core pide `USAGE_MEDIA` con `AAudioStreamBuilder_setUsage`. El contenido `MUSIC` sí se respeta.
- **Dónde no pasa:**
  - las pistas sin baja latencia del G8 (la ruta directa) quedan `MEDIA`;
  - en el Motorola, la pista FAST queda `MEDIA`.
- **Conclusión:** es un cambio de la ROM del G8, no de Nepantla.
- **Decisión:** la ruta del mezclador sigue siendo FAST. Sin FAST quedaría `MEDIA`, pero iría a `deep_buffer`, que en el G8 mezcla en enteros de 16 bits (el primario, en float).
- **Qué hace Core:** el sondeo del mezclador ya no usa baja latencia (solo lee la frecuencia).
- **Cómo verlo:**
  - En el Laboratorio › Formatos › «Aceptado por la salida», **«Uso / contenido pedidos»** es lo que Core pidió y AAudio confirma.
  - **«Uso según Android»** es lo que Android registró para la pista (`AudioManager.getActivePlaybackConfigurations()`), con la salida de Core marcada.
  - El informe exportado lo incluye en `audio_android.reproducciones_activas`.

## Bloque 5b: biblioteca propia y «Abrir archivo»

**Por qué.** La biblioteca salía solo de MediaStore, que no indexa APE, WavPack ni DSD. Aunque Core los decodificara, nunca aparecían.

**Escaneo propio** (`BibliotecaPropia.kt`).
- **Qué recorre:**
  - las carpetas elegidas en Ajustes › Carpetas de música (selector de Android, permiso de solo lectura persistente);
  - Música y Descargas, si Android deja leerlas directamente (Android 12 o anterior).
  - En Android 13 o más hay que elegir la carpeta para ver APE/WavPack/DSD.
- **Qué agrega:** solo lo que Core lee y MediaStore no tiene. Mismo nombre y tamaño cuentan como el mismo archivo, y se queda el de MediaStore.
- **Etiquetas y portadas:** las lee Core (`metadatos.rs`): Symphonia, APEv2, e ID3 de DSF/DFF/WAV. Se guardan en caché en `nepantla_archivos.db` por URI, tamaño y fecha.
- **Ids:** negativos y estables (FNV-1a del URI), así no chocan con los de MediaStore. Favoritos y cola sobreviven entre ejecuciones.

**Abrir archivo.** Laboratorio › Resumen › «Abrir archivo» reproduce con Core cualquier archivo elegido con el selector de Android, sin pasar por la biblioteca. Usa el mismo plan, ReplayGain y margen que «Probar».

## Bloque 6: estabilidad y rendimiento

**Paquetes enormes** (APE Extra High / Insane: más de 1 000 000 de frames por paquete, más de 1 s para decodificar cada uno).
- El decodificador trabaja en su propio hilo con adelanto adaptativo: al menos 2 s de audio, o 2.5 veces el paquete más lento medido.
- La sesión recibe trozos de 4 096 frames como máximo, así que margen, SoXR, limitador y búfer nunca ven un paquete entero.

**Sesiones atoradas.**
- Un vigilante declara `SESION_ATORADA` si no hay avance en 8 s fuera de pausa. La pista se salta con un aviso.
- Una sesión que terminó mal no deja su salida AAudio para la siguiente.
- Detener espera al hilo de la sesión 3 s como máximo; si no termina, registra `HILO_NO_TERMINO`.

**DSD por etapas.**
- A: de 1 bit a 705.6 kHz (352.8 kHz en DSD64) con tablas por byte que caben en la caché L1: 22 KB en DSD128, antes 147 KB.
- B: media banda ×2, polifásica.
- C: el filtro fino 30/100 kHz.
- Misma respuesta (plana a 20 kHz, −100 dB o menos desde 100 kHz) y mismo nivel.

Medición en la PC (misma máquina, alternando versiones):

| | Antes | Ahora |
|---|---|---|
| DSD64 | 91× | 115× |
| DSD128 | 44× | 64× |
| DSD256 | 21× | 56× |

En el teléfono la mejora debería ser mayor por la caché: hay que medirla allí (Laboratorio › Rendimiento). CI publica esta tabla en el resumen de cada compilación.

**Limitador.** Detecta el pico de muestra a la frecuencia de salida, con techo duro de −0.3 dBFS, sin rodilla y con anticipación. Con un pico de −0.62 dBFS ya no toca nada. Solo cuentan las muestras cuya ganancia bajó más de 0.001 dB.

**Biblioteca y detalles.**
- «Recién agregados» en la biblioteca.
- «Solo estas carpetas» en Ajustes › Carpetas de música.
- Aviso «Formato no compatible: …» al saltar una pista, y `FORMATO_NO_COMPATIBLE` en el diagnóstico.
- El informe incluye el título por defecto (solo se anonimizan los nombres Bluetooth).
- `DECODIFICADOR_CREADO` dice quién decodifica de verdad.
- Nivel RMS junto al pico.
- Requisitos de la compilación local en el README.

## Bloque 7: fluidez en el G8 y el Motorola (pruebas de la #6.14)

Referencias que ya estaban bien: APE Insane a 384 kHz en el G8 con 0 subdesbordamientos,
APE → DSF → WavPack, limitador con 0 muestras limitadas y RMS correcto en el informe.

**Búsqueda (#7.1).** En el G8, buscar en un APE de bloques grandes por la ruta directa daba
hasta 105 subdesbordamientos: el búfer seguía sonando mientras el decodificador terminaba el
bloque (~1 s) y se vaciaba de golpe. Ahora el callback apaga lo que sonaba con un fundido de
8 ms, tira el resto del búfer y da silencio que no cuenta como corte; con 0.5 s de audio de la
posición nueva vuelve a sonar con un fundido de entrada (solo si se buscó sonando). Cada
búsqueda deja `BUSQUEDA_COMPLETADA` con su tiempo (posicionar/decodificar y rellenar).

**Transiciones (#7.2).** La preparación de la pista siguiente (hilo de prioridad baja) deja
decodificado al menos 1.5 s y, si se sabe la ruta, también remuestreado con el remuestreador de
esa pista. En la transición solo falta el limitador y copiarlo al búfer, mientras el
decodificador sigue con lo demás; el resultado es idéntico a convertir de corrido.

**Saltos rápidos (#7.3).** Cerrar y arrancar sesiones, abrir archivos y preparar la siguiente
corre en el hilo «nepantla-motor» de la app; con saltos rápidos solo arranca la última pedida.
El hilo principal se mide (trazas `nepantla:<orden>`, evento `HILO_PRINCIPAL_LENTO` sobre
32 ms). En los saltos rápidos la ruta directa caía al mezclador con
`AAUDIO_ERROR_INVALID_STATE`: ahora se espera la liberación de la salida directa y ese error se
reintenta hasta 4 veces cada 250 ms.

**DSD (#7.4).** En el G8, DSD128 → 352.8 kHz iba a 7.05× (mínimo 5.33×). Cada mitad de los
canales va en su propio hilo (estado de cada canal alineado a 128 bytes para no compartir
líneas de caché; sub-bloques de 4 KB para que lo intermedio quepa en la caché) y, en ARM, las
etapas B y C usan NEON con multiplicación y suma fusionadas (FMLA). La etapa A ya es la forma
exacta más barata (11–22 lecturas de tabla por salida). En la PC (VM compartida, con mucha
variación): DSD128 de ~67× a 62–81×; sin sincronizar por vuelta, dos canales escalan 2.0×. La
FMLA no se puede medir en la PC. Estimación para el G8: 10–15× promedio en DSD128 si el
segundo hilo cae en un núcleo grande; cerca de 10× si cae en uno pequeño. Falta confirmarlo en
el Laboratorio.

**SoXR en la ruta directa (#7.5).** «Alta» (20 bits) a 384 kHz deja THD+N cerca de −130 dB y
respuesta plana ±0.008 dB hasta 20 kHz, y es 1.14–1.33× más rápida que «muy alta»
(−186 a −200 dB). Es el valor por defecto en la ruta directa; «muy alta» queda en Ajustes ›
«Calidad de SoXr en la salida directa». En el mezclador manda el ajuste del remuestreo.

**Errores (#7.6–#7.8).** El informe del Laboratorio toma la canción de la sesión que muestra
(la del reproductor por su token); el texto distingue «no incluida al exportar» de
«desconocida», y el de reproducción muestra los títulos. La desviación del remuestreo se cuenta
por pista (marcaba −491 004 622 al pasar de ×8 a ×1.088). Portadas: APEv2, ID3 de DSF/DFF y
METADATA_BLOCK_PICTURE de Opus/Vorbis confirmadas con archivos de muestra; si el archivo no trae
portada, se usa la de su carpeta (cover, folder, front…) donde la app la puede ver.

**Motor (#7.9).** El limitador tiene un camino rápido en reposo (idéntico muestra por
muestra): de 249× a 884× en la PC a 384 kHz, donde costaba tanto como SoXR.

**Revisiones del motor (#7.11–#7.19).** El vigilante ya no cuenta la espera de la pista
siguiente; libsoxr tiene candados de verdad (su caché global de FFT se corrompía con dos
remuestreadores en hilos distintos: era la falla intermitente de las pruebas); pistas con la
misma frecuencia siguen con el mismo SoXR y limitador (frontera continua); descriptores que no
se fugan; vigilante, hilo de la sesión y decodificador despiertan mucho menos; ReplayGain de APE
y WavPack sin extensión; análisis de sonoridad cancelable y en espera mientras suena DSD o APE.
Nuevo perfil «Eficiente» (Ajustes › Perfil de salida): siempre el mezclador, 16 bits, modo de
ahorro de energía y Android remuestrea (Core solo baja lo que pasa de 192 kHz). Sin grabar una
sesión, el sondeo usa un estado ligero y baja a 1 vez por segundo con la pantalla apagada;
grabando, todo sigue como antes.

**Pruebas de la #7.20 (#7.21–#7.23).** El sondeo del motor salió del hilo principal (registraba
35–101 ms en el G8): un hilo de fondo pide y lee el estado y el principal solo lo procesa. En el
perfil Eficiente la salida a 16 bits lleva dither TPDF cuando el audio se procesa o tiene más de
16 bits (un archivo de 16 bits sin procesar pasa exacto) y la etiqueta dice «Entero 16». El
parche de libsoxr quedó documentado en `docs/Parches-libsoxr.md`.

**Búsqueda en APE Insane (pendiente).** Cada búsqueda tarda 1.1–1.4 s porque ape-decoder
decodifica el bloque completo (`decode_frame`) y verifica su CRC al final; no tiene forma de
entregar audio a mitad del bloque. Hacerlo incremental exigiría copiar y modificar la biblioteca
(su ciclo por bloques) y perder la verificación del CRC antes de sonar. Queda para valorar; la
búsqueda ya no produce cortes ni ruidos (#7.1), solo tarda.

## Fuentes

- AudioPolicyManager.cpp (`openDirectOutput`, `getOutputForDevices`, `getRelevantFlags`,
  `searchCompatibleProfileHwModules`):
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/services/audiopolicy/managerdefault/AudioPolicyManager.cpp
- `SAMPLE_RATE_HZ_MAX = 192000`:
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/services/audiopolicy/common/include/policy.h
- AudioTrack.cpp (DIRECT forzado solo para no-PCM, offload y HW A/V sync):
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/libaudioclient/AudioTrack.cpp
- `audio_flags_to_audio_output_flags`:
  https://android.googlesource.com/platform/system/media/+/refs/tags/android-14.0.0_r1/audio/include/system/audio.h
- AAudio legado, modo de rendimiento → flags, y atributos:
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/libaaudio/src/legacy/AudioStreamTrack.cpp
- AAudio sin contenido UNKNOWN (sin fijar → MUSIC, `AudioStream.cpp` l. 92–94):
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/libaaudio/src/core/AudioStream.cpp
- Librerías nativas públicas (no incluye libaudioclient):
  https://android.googlesource.com/platform/system/core/+/refs/tags/android-14.0.0_r1/rootdir/etc/public.libraries.android.txt
- Namespaces del enlazador: https://source.android.com/docs/core/permissions/namespaces_libraries
- Cambios de Android 7 (apps no pueden enlazar librerías privadas):
  https://developer.android.com/about/versions/nougat/android-7.0-changes#ndk
- APIs nativas estables del NDK: https://developer.android.com/ndk/guides/stable_apis
- `getDirectProfilesForAttributes` → `getProfilesForDevices` (AudioPolicyManager.cpp, mismo enlace de
  arriba) y `IOProfile::isCompatibleProfileForFlags` (excluye MMAP y HW A/V sync):
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/services/audiopolicy/common/managerdefinitions/src/IOProfile.cpp
- AAudio por la vía clásica usa float si no se pide formato (AudioStreamTrack.cpp, l. 101–103, mismo
  enlace de arriba).
- Pistas FAST: cualquier PCM lineal a la frecuencia del hilo, si tiene FastMixer (Threads.cpp,
  `createTrack_l`):
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/services/audioflinger/Threads.cpp
- Atributos de mezclador preferidos / bit-perfect (API 34):
  https://developer.android.com/reference/android/media/AudioManager#setPreferredMixerAttributes(android.media.AudioAttributes,%20android.media.AudioDeviceInfo,%20android.media.AudioMixerAttributes)
