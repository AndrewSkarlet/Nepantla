# Motorola edge 60 fusion: rutas de audio según Nepantla Sonda

Conclusiones de las corridas de Nepantla Sonda 0.1.0 del 13-12-2026 en el Motorola edge 60 fusion
(`scout`, `scout_g_sysn`, Android 17 `A171SVCH.41-15-2`, API 37, build `user`, parche de seguridad
2026-11-01, MediaTek MT6878).

Todas las pruebas escriben silencio y son con **nivel 2 (Shizuku, uid 2000), solo lectura**: sin root, sin
binds, sin `setprop`, sin tinymix y **sin la vía privada** (el experimento con `android::AudioTrack` nativo
no se usa en este teléfono). La ruta real sale del hilo de `dumpsys media.audio_flinger` capturado con el
stream abierto (`pruebas[].hilo`) y el mixPort, de los outputs de `dumpsys media.audio_policy`. El pid de
audioserver se vigila antes y después de cada escenario (por adb) y no cambió en ninguna corrida. El
formato de los informes está en [docs/Sonda/Formato.md](../Sonda/Formato.md).

## Informes citados

Están en el teléfono, en `Descargas/Nepantla Sonda/`. Los cito por la hora del nombre:
**153924** = `sonda-motorola_edge_60_fusion-20261213-153924.json`.

| Informe | Escenarios | Nivel | Código |
|---|---|---|---|
| 153642 | 1: Altavoz, rápido (41 pruebas) | Shizuku | #38 (AAudio pedía sesión: sin MMAP, ver § 3) |
| 153924 | 1: Altavoz, rápido (41 pruebas) | Shizuku | #38 + #39 (AAudio LOW_LATENCY sin sesión) |
| 154819 | 2: Observar otra app: Poweramp, canción de 44,1 kHz por el altavoz (salida normal) | Shizuku | #38 + #39 |
| 155716 | 3: USB DAC, rápido (41 pruebas): adaptador Ugreen USB-C a 3,5 mm con carga (KT USB Audio) | Shizuku | #38 + #39 |
| 160153 | 4: Observar otra app: Poweramp (salida Hi-Res), canción de 44,1 kHz por el adaptador USB-C | Shizuku | #38 + #39 |
| 160555 | 5: Observar otra app: Poweramp (salida Hi-Res), canción de 96 kHz por el adaptador USB-C | Shizuku | #38 + #39 |
| 160922 | 6: Observar otra app: Poweramp con USB Exclusive, canción de 44,1 kHz | Shizuku | #38 + #39 |
| 161219 | 7: Observar otra app: Poweramp con USB Exclusive, canción de 96 kHz | Shizuku | #38 + #39 |
| 161435 | 1: Observar otra app: Poweramp con USB Exclusive (96 kHz), con los descriptores USB | Shizuku | #46 |

155716 a 161219 son el mismo informe de la sesión, guardado después de cada escenario; 161435 es una
sesión nueva (se reinstaló la Sonda con #46). Con el adaptador conectado, adb por USB
deja de ver el teléfono; esa corrida se hizo con adb por Wi-Fi.

`sonda.commit` en los dos dice `3b8bfb9` (#38): el APK de 153924 se compiló con el cambio de #39 antes del
commit.

## 1. Altavoz: todo al mezclador de 48 kHz

153924: de 41 pruebas, 36 abren y **las 36 terminan en un mezclador a 48 kHz, PCM_32**; las 5 que fallan
son AudioTrack a más de 192 kHz.

| Petición | Hilo | Pruebas |
|---|---|---|
| AAudio LOW_LATENCY (EXCLUSIVE pedido) | MIXER `fast` (`AudioOut_1D`) | 13 |
| AAudio NONE (SHARED), 44,1–192 kHz; AudioTrack | MIXER `deep_buffer` (`AudioOut_15`) | 18 |
| AAudio NONE (SHARED), 352,8 y 384 kHz | MIXER `primary output` (`AudioOut_D`) | 5 |
| AudioTrack a 352,8 o 384 kHz | no abre: `Invalid sample rate` | 5 |

- **Ninguna salida directa, a ninguna tasa ni formato.** AAudio acepta pedir hasta 384 kHz y hace la
  conversión al mezclador.
- **LOW_LATENCY solo se concede a 48 kHz** (`obtenido.performance`); a 44,1 kHz y a otras tasas AAudio
  devuelve NONE, aunque el hilo sea `fast`.
- **AudioTrack no pasa de 192 kHz** en Android 17, igual que en el G8 con Android 14.

## 2. La política del fabricante

Android cargó **`/vendor/etc/audio_policy_configuration_a2dp_offload_enable_cg_enable.xml`** (`Config source`
en `dumpsys media.audio_policy`). Hay 16 archivos de política en `/vendor/etc` (variantes de A2DP offload,
Bluetooth, USB y r_submix), copiados en el ZIP.

Salidas del módulo `primary` en el archivo cargado:

| mixPort | Flags | Perfiles |
|---|---|---|
| `primary output` | PRIMARY | PCM_32 y PCM_16 a 44,1/48 kHz |
| `deep_buffer` | DEEP_BUFFER | PCM_32 y PCM_16 a 44,1/48 kHz |
| `fast` | FAST | PCM_32 y PCM_16 a 44,1/48 kHz |
| `compress_offload` | COMPRESS_OFFLOAD, NON_BLOCKING, DIRECT, GAPLESS_OFFLOAD | MP3 hasta 48 kHz, AAC-LC hasta 96 kHz (no PCM) |
| `mmap_no_irq_out` | DIRECT, MMAP_NOIRQ | PCM_16 a 48 kHz |
| `voip_rx` | VOIP_RX | PCM_32/16 a 16/48 kHz |
| `incall_music_uplink` | INCALL_MUSIC | PCM_32/16 a 44,1/48 kHz |
| `hifi_playback` | ninguna | sin perfiles (dinámico) |

- **No hay ningún mixPort PCM directo** (ni `direct_pcm` ni nada a más de 48 kHz). El único DIRECT para PCM
  es `mmap_no_irq_out`, a 48 kHz y 16 bits, y no se pudo abrir (§ 3). `dop` no existe.
- En reposo hay cinco salidas abiertas: `primary output`, `deep_buffer`, `fast`, `voip_rx` e
  `incall_music_uplink`.

## 3. AAudio EXCLUSIVE / MMAP: no abre

- **153642 no sirve para esto**: la Sonda pedía siempre una sesión de audio en AAudio, y AAudio no usa MMAP
  si se pide una sesión (`build() MMAP not used because sessionId specified`). Corregido en #39: las
  pruebas LOW_LATENCY ya no piden sesión.
- **153924, con la corrección:** AAudio intenta MMAP (`AAudioServiceEndpointMMAP: openWithConfig()`), pero
  el HAL lo rechaza: `MmapStreamInterface: openMmapStream failed with status: -38` (`INVALID_OPERATION`) en
  todas las pruebas, también a 48 kHz I16. AAudio vuelve a la ruta normal (`got Legacy`) y el stream va al
  mezclador `fast`. **EXCLUSIVE no se concede nunca** (`obtenido.sharing` = SHARED).
- Propiedades: `aaudio.mmap_policy = 2` y `aaudio.mmap_exclusive_policy = 2` (automático).

## 4. Formato del mezclador

Los hilos de mezcla trabajan a **48 kHz y le entregan al HAL PCM de 32 bits entero** (`HAL format: 0x3
(AUDIO_FORMAT_PCM_32_BIT)` en los cinco hilos):

| Hilo | HAL format | Processing format | Frames del HAL |
|---|---|---|---|
| `primary output` (`AudioOut_D`) | PCM_32 | PCM_32 | 1024 |
| `deep_buffer` (`AudioOut_15`) | PCM_32 | PCM_32 | 2048 |
| `fast` (`AudioOut_1D`) | PCM_32 | FLOAT | 256 (768 normal) |

Lo que el HAL le entrega al códec (bits reales en la interfaz) no se ve con nivel 2:
`/proc/asound` da «Permission denied» como shell.

## 5. Lo que dice Android

- `AudioManager`: `PROPERTY_OUTPUT_SAMPLE_RATE` = 48000, `PROPERTY_OUTPUT_FRAMES_PER_BUFFER` = 256; sin
  `FEATURE_AUDIO_LOW_LATENCY` ni `FEATURE_AUDIO_PRO`.
- Altavoz (id 3): PCM_16, PCM_32 y FLOAT a 44,1/48 kHz, estéreo. **`getDirectProfilesForAttributes` vacío**,
  **`getDirectPlaybackSupport` = 0** (no soportado) en todas las combinaciones, y **sin
  `getSupportedMixerAttributes`** (sin bit-perfect).
- Propiedades de audio visibles como shell: `vendor.audio.usb.super_hifi = true`,
  `ro.audio.usb.period_us = 16000`, `vendor.audio.deep_buffer.ringtone = true`.

## 6. Poweramp por el altavoz

Poweramp no ofrece su salida Hi-Res para el altavoz en este teléfono (coincide con que no hay ruta directa).
Con su salida normal y una canción de 44,1 kHz (154819, 20 de 20 muestras con el track activo):

| Qué | Valor |
|---|---|
| API | AAudio (`dumpsys audio`: `type:AAudio`, `deviceIds:[3]`) |
| Track en audio_flinger | sesión 8033, **48000 Hz, PCM_16_BIT**, estéreo, flags `0x000`, MEDIA / MUSIC |
| Cliente en audio_policy | flags pedidas `00000008` (**`DEEP_BUFFER`**, no `DIRECT`), stream 3, atributos `0x8200` |
| Hilo | MIXER `AudioOut_15` (`deep_buffer`), HAL 48 kHz PCM_32, altavoz |

- **Poweramp ya entrega 48 kHz**: el track tiene la misma tasa que el hilo, así que Android no remuestrea;
  la conversión de 44,1 a 48 kHz la hace Poweramp. Android solo pasa de 16 a 32 bits y mezcla.
- **Poweramp entrega 16 bits** en esta salida (`PCM_16_BIT`).

## 7. Adaptador USB-C (Ugreen, KT USB Audio)

**Cómo lo ve Android** (155716): `USB_HEADSET`, id 407, «USB-Audio - KT USB Audio», dirección
`card=1;device=0`; en `dumpsys usb`, fabricante KTMicro (vendor 4817, product 16).

| Formato | Tasas | Canales |
|---|---|---|
| PCM_16 | 44,1, 48 y 96 kHz | estéreo |
| PCM_24_PACKED | 44,1, 48 y 96 kHz | estéreo |
| PCM_FLOAT | 44,1, 48 y 96 kHz | estéreo |

- **`getSupportedMixerAttributes` sí responde: 12 combinaciones** (PCM_16 y PCM_24_PACKED a 44,1/48/96 kHz,
  con máscara estéreo o sin máscara), **todas con comportamiento `DEFAULT`; ninguna `BIT_PERFECT`.** La API
  `setPreferredMixerAttributes` existe (Android 14+), pero este teléfono no ofrece modo bit-perfect para el
  adaptador. Con `DEFAULT` serviría para pedir el formato y la tasa del mezclador (por ejemplo 44,1 kHz o 24
  bits); no se probó porque cambia el estado del audio.
- `getDirectProfilesForAttributes` solo da MP3 y AAC-LC (offload), y `getDirectPlaybackSupport` solo dice que
  sí a MP3 y AAC-LC a 48 kHz (`OFFLOAD`, `OFFLOAD_GAPLESS`): **ninguna salida PCM directa**.

**Rutas** (41 pruebas, ceros): las 36 que abren van a un mezclador; ninguna directa. Lo nuevo es que
**`deep_buffer` cambia su tasa según el stream, hasta el máximo del adaptador**:

| Petición | Hilo | HAL |
|---|---|---|
| AAudio NONE y AudioTrack a 44,1 o 48 kHz | `deep_buffer` | **48 kHz** PCM_32 (también con 44,1) |
| AAudio NONE y AudioTrack a 96 kHz | `deep_buffer` | **96 kHz** PCM_32 (4096 frames) |
| AAudio NONE y AudioTrack a 192 kHz | `deep_buffer` | **96 kHz** PCM_32 (el máximo del adaptador) |
| AAudio NONE a 352,8 y 384 kHz | `primary output` | 48 kHz PCM_32 |
| AAudio LOW_LATENCY (EXCLUSIVE pedido), todas las tasas | `fast` | 48 kHz PCM_32 |
| AudioTrack a 352,8 y 384 kHz | no abre (`Invalid sample rate`) | — |

- La familia de 44,1 kHz no llega nativa: 44,1 kHz sale a 48 kHz aunque el adaptador acepte 44,1.
- El HAL recibe PCM_32 aunque el adaptador declare 16 y 24 bits; la conversión a 24 bits la hace la ruta USB
  (no se ve con nivel 2).
- AAudio EXCLUSIVE tampoco se concede por USB (SHARED, mezclador `fast`).

## 8. Poweramp por el adaptador USB-C

Con la **salida Hi-Res de Poweramp activada** (Poweramp la ofrece con el adaptador; con el altavoz, no).
20 de 20 muestras con el track activo en cada caso:

| Qué | Altavoz, 44,1 kHz (154819) | USB, 44,1 kHz (160153) | USB, 96 kHz (160555) |
|---|---|---|---|
| Salida de Poweramp | normal | Hi-Res | Hi-Res |
| API | AAudio | AAudio | AAudio |
| Track en audio_flinger | 48000 Hz, PCM_16 | **44100 Hz, PCM_FLOAT** | **96000 Hz, PCM_FLOAT** |
| Cliente en audio_policy | `DEEP_BUFFER`, atributos `0x8200` | `DEEP_BUFFER` (no `DIRECT`), atributos `0x0` | `DEEP_BUFFER` (no `DIRECT`) |
| Hilo | `deep_buffer`, 48 kHz PCM_32 | `deep_buffer`, **48 kHz** PCM_32, USB | `deep_buffer`, **96 kHz** PCM_32, USB |

- Por el adaptador, **Poweramp entrega la tasa del archivo (44,1 kHz) en FLOAT y Android remuestrea a 48 kHz**
  en el mezclador; por el altavoz, Poweramp remuestrea él y entrega 48 kHz en 16 bits.
- **Su cliente no pide `DIRECT` en ningún caso** en Android 17: siempre `DEEP_BUFFER`.
- El mezclador no subió a 44,1 kHz aunque el adaptador acepte 44,1 (igual que en las pruebas de § 7); a
  96 kHz sí sube, así que **a 96 kHz Android no remuestrea**, pero el audio sigue pasando por el mezclador
  (volumen y conversión de FLOAT a PCM_32).

## 9. Poweramp con USB Exclusive

Con «USB Exclusive» activado en Poweramp (160922 a 44,1 kHz y 161219 a 96 kHz; 20 muestras cada una):

| Qué | Hi-Res normal (160153 / 160555) | USB Exclusive (160922 / 161219) |
|---|---|---|
| Track de Poweramp en audio_flinger | sí (44,1 o 96 kHz, FLOAT) | **no** (0 de 20 muestras) |
| Cliente en audio_policy | `DEEP_BUFFER` | **ninguno** |
| Reproducción en `dumpsys audio` | `type:AAudio`, con sesión | **`type:external proxy`**, `sessionId:0` |
| Hilos de Android por USB (`primary`, `deep_buffer`, `fast`) | `deep_buffer` activo | **los tres en standby** |
| Permiso USB del adaptador (`dumpsys usb`) | — | **concedido al uid 10447 (Poweramp)** |

- **Poweramp manda el audio por su propio controlador USB**: no pasa por audio_flinger ni por el mezclador.
  Android solo lo registra como reproductor externo, sin hilo, tasa ni formato visibles; la tasa y los bits
  que le manda al adaptador no se pueden leer con nivel 2.
- Android sigue listando el adaptador como `usb_headset` y conserva sus hilos (en standby). No se probó qué
  pasa si otra app suena a la vez (cambiaría el estado).
- Pendiente: la tasa y los bits que muestra Poweramp como salida en cada canción (no llegaron en el mensaje).

## 10. Descriptores USB del adaptador (lo que necesitaría un controlador propio)

Leídos con la API pública `UsbManager.getDeviceList()` (#46, 161435), **sin abrir el dispositivo ni reclamar
interfaces**, con Poweramp sonando en exclusivo:

- **Dispositivo:** vendor `0x12D1`, product `0x0010`, «KTMicro» / «KT USB Audio», versión `1.00`, clase en las
  interfaces; una configuración, 100 mA.
- **USB Audio Class 1 (UAC1)** en todas las interfaces de audio (protocolo `0x00`).

| Interfaz | Alterna | Clase | Endpoint | Tipo | Paquete máx. | Intervalo |
|---|---|---|---|---|---|---|
| 0 | 0 | AudioControl | — | — | — | — |
| 1 | 0 | AudioStreaming (entrada) | — (apagada) | — | — | — |
| 1 | 1 | AudioStreaming (entrada) | `0x81` IN | isócrono, asíncrono, datos | 96 B | 1 |
| 2 | 0 | AudioStreaming (salida) | — (apagada) | — | — | — |
| 2 | 1 | AudioStreaming (salida) | `0x01` OUT | isócrono, **adaptativo**, datos | **384 B** | 1 |
| 2 | 2 | AudioStreaming (salida) | `0x01` OUT | isócrono, **adaptativo**, datos | **576 B** | 1 |
| 3 | 0 | HID | `0x82` IN / `0x02` OUT | interrupción | 16 B | 1 |

- **Lectura de los tamaños** (inferencia; los formatos exactos están en los descriptores de clase, que no se
  pueden leer sin abrir el dispositivo): con UAC1 a velocidad completa hay un paquete por milisegundo, así que
  384 B = 96 kHz × 2 canales × 2 bytes (**alterna 1: 16 bits**) y 576 B = 96 kHz × 2 × 3 bytes (**alterna 2:
  24 bits**). Cuadra con lo que dice Android (PCM_16 y PCM_24 a 44,1/48/96 kHz, § 7). La entrada (96 B) cuadra
  con un micrófono de 48 kHz, 1 canal, 16 bits.
- **Lo que necesitaría un controlador USB propio en Nepantla** (como el de Poweramp): permiso USB del usuario
  para abrir el dispositivo; leer los descriptores de clase (`getRawDescriptors`) para las tasas exactas;
  reclamar la interfaz 2 y elegir la alterna 1 (16 bits) o 2 (24 bits); fijar la tasa con la petición de
  clase UAC1 `SET_CUR` / `SAMPLING_FREQ_CONTROL` al endpoint `0x01`; y mandar un paquete isócrono por
  milisegundo. Como el endpoint es **adaptativo y no tiene endpoint de realimentación**, el adaptador se
  ajusta al reloj del teléfono y el controlador debe repartir las muestras exactas por paquete (a 44,1 kHz,
  44 o 45 frames por milisegundo). La interfaz HID (botones) es aparte. Android no expone transferencias
  isócronas en la API pública de Java (`UsbDeviceConnection` solo hace control, bulk e interrupción): haría
  falta usbfs desde código nativo con el descriptor de archivo de `UsbDeviceConnection`, como hacen las apps
  con controlador USB propio (inferencia).

## Pendiente

- Bluetooth (códec activo, tasa y bits).
- Probar `setPreferredMixerAttributes` (comportamiento `DEFAULT`) para fijar el mezclador del adaptador a
  44,1 kHz o 24 bits: cambia el estado del audio, así que va con tu OK.
- Poweramp con su salida Hi-Res por el adaptador USB-C, si la ofrece: si su cliente pide DIRECT y a qué hilo
  llega.
