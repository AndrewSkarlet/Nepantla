# LG G8 (LM-G820): rutas de audio según Nepantla Sonda

Conclusiones de las corridas de Nepantla Sonda 0.1.0 del 12-12-2026 en el LG G8 (`LM-G820`,
LineageOS 14 `lineage_alphaplus-userdebug 14 AP2A.240905.003`, API 34, plataforma `msmnile` / SM8150),
con audífonos de cable (`WIRED_HEADPHONES`, «h2w», id 247) y con el altavoz.

Todas las pruebas escriben silencio. Salvo que se diga otra cosa, son con nivel 3 (root):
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

Los informes intermedios (161517, 162612, 163033, 163724) son el mismo informe 164146 guardado
después de cada escenario.

## 1. Rutas por tasa y formato (audífonos)

Modo completo: 192 combinaciones. AAudio pide tasa × formato × sharing × performance;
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
- **Hasta 192 kHz nada va directo**, en ningún formato, API ni modo del DAC: todo pasa por el
  mezclador a 48 kHz en 16 bits (`resumen.tasasHal`: `48000: 152`).
- **I16 nunca va directo**: `direct_pcm` declara 16 bits solo hasta 192 kHz, y por debajo de
  192 kHz Android no busca salida directa sin pedirla.
- **EXCLUSIVE nunca se concede**: en todas las aperturas AAudio `obtenido.sharing` es `SHARED`
  (164146, los 5 escenarios). No hay hilos MMAP.
- **Al mezclador**: LOW_LATENCY → `primary output` (`PRIMARY|FAST`, `AudioOut_D`), NONE y AudioTrack →
  `deep_buffer` (`AudioOut_15`) (164146 esc. 5, `hilo.mixPort`).

## 2. LOW_LATENCY

A más de 192 kHz, AAudio FLOAT, I24_PACKED o I32 con LOW_LATENCY (EXCLUSIVE o SHARED) **no abre**:
`AAUDIO_ERROR_INVALID_STATE` incluso tras 4 reintentos de 250 ms (164146 esc. 5: 12 errores
`AAUDIO_ERROR_INVALID_STATE`, todos con `reintentos: 4`). Por debajo de 192 kHz, LOW_LATENCY abre
siempre en el mezclador `primary output` (FAST) a 48 kHz. **LOW_LATENCY no tiene ruta directa en el
G8**: para salida directa hay que pedir NONE.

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

- Salida directa en el G8 = **AAudio, performance NONE, 352,8 o 384 kHz, FLOAT / I24_PACKED / I32**.
  Todo lo demás pasa por el mezclador a 48 kHz.
- No usar LOW_LATENCY para la salida directa; no esperar EXCLUSIVE/MMAP.
- Esperar ~1 s antes de reabrir una salida de más de 192 kHz, y reintentar ante `INVALID_STATE`.
- AudioTrack no sirve para más de 192 kHz en Android 14.
- El Quad DAC y su modo se aplican igual al mezclador y a la ruta directa; no hay ruta «hifi» propia
  (`hifi_playback`, `dop`) alcanzable desde una app.

## Pendiente

- Bluetooth y USB DAC.
- Repetir con la ROM de fábrica de LG (la flag `DOP` y `hifi_playback` podrían comportarse distinto).
