# Experimento DoP al ES9218P (LG G8, LineageOS 21) · diseño para revisar

Estado: **diseño, no ejecutado**. Nada de esto se ha aplicado en el teléfono.

Objetivo: saber si una señal DoP64 (DSD64 empaquetado en PCM de 24 bits a 176,4 kHz) puede llegar
intacta al ES9218P por la ruta directa de la Sonda (`android::AudioTrack` nativo con `DIRECT`,
`compress-offload-playback2`, `TERT_MI2S_RX`) y si el chip la reproduce como DSD.

## Qué hace el driver con DoP (es9218p.c, lineage-21)

- El control `Es9018 Dop` (0, 64 o 128) solo guarda el valor (`g_dop_flag`); no escribe el chip al
  momento. Se aplica al abrir el siguiente stream (`es9218p_sabre_bypass2hifi`, `es9218_pcm_hw_params`):
  #01 = `0x80` («32bit-serial only»), #06 = `0x4a` (bit `DOP_EN 0x08`), #10 = `0x82` («DoP64/128 Master
  mode enable») y #00 = `0x04` en DoP64 (`MCLK/2`) o `0x00` en DoP128.
- En DoP, `es9218_pcm_hw_params` solo escribe #00: no revisa ni ajusta nada según la tasa o el formato
  del bus.
- **No hay registro ni bit que diga que el chip detectó DoP.** El driver solo lee `CHIPSTATUS` (para el
  identificador del chip), #00, #07 y #44. #72 se llama `INPUT_SELECTION_AND_AUTOMUTE_STATUS`, pero el
  driver no define sus bits ni lo lee; en PCM vale `0x02` (una vez `0x12` al arrancar). Por eso **la
  confirmación final tiene que ser auditiva, con una señal DSD de bajo nivel**. #72 se anota crudo en
  cada prueba como pista, no como prueba.

## Seguridad

- **Salida:** modo Aux del Quad DAC, con cable a un equipo de línea con su volumen en cero. Desconectar
  el jack no sirve: sin nada conectado la ruta va a la bocina.
- **Si el chip no reconoce DoP, reproduce las muestras como PCM.** Con silencio DSD (`0x69`) cada
  muestra es `0x056969` o `0xFA6969`: unos −27 dBFS, alternando en cada muestra, es decir, una onda
  cuadrada de 88,2 kHz. No se oye, pero es energía ultrasónica: el volumen del equipo de línea se sube
  poco a poco y nunca con tweeters a alto volumen.
- Durante el experimento no debe sonar ninguna otra app: con el bind puesto, todo lo que vaya al ES9218P
  pasa por el bus a 176,4 kHz y con el chip en modo DoP. No se sabe si el ES9218P vuelve solo a PCM
  cuando faltan los marcadores.
- La Sonda no escribe con tinymix: todo cambio de controles va por un bind temporal de `mixer_paths`.

## Volumen unitario en toda la cadena

Bajar el volumen en cualquier punto antes del chip rompe los marcadores DoP.

| Punto | Qué se necesita | Cómo se verifica (solo lectura) |
|---|---|---|
| `android::AudioTrack` de la Sonda | Volumen de pista 1,0, sin VolumeShaper (lo normal en la vía privada) | — |
| Volumen de medios de Android | Al máximo (15/15): en la salida directa, AudioFlinger le pasa el volumen al HAL | `dumpsys audio` |
| DSP (volumen de compress offload) | Ganancia unitaria: `Compress Playback N Volume` = `8192 8192` (`0x2000`) en el dispositivo PCM del stream | tinymix (lectura) con el stream abierto |
| Efectos | Ninguno en la sesión ni en el hilo DIRECT (AudioFX de LineageOS desactivado) | `dumpsys media.audio_flinger`, «Effect Chains» del hilo |
| Conversión de formato en el DSP | La entrada es PCM_32 con los 8 bits bajos en cero; el bus es `S24_LE`. Recortar a 24 bits no cambia nada si el DSP no agrega dither ni procesamiento | No se puede verificar sin captura: es lo que decide la prueba auditiva |
| Volumen del ES9218P (#15/#16, AVC) | No afecta: se aplica después de decodificar DSD | Registros |

## Cambios temporales

1. **Bind de `mixer_paths_tavil.xml`** (mismo procedimiento que en § 1f de lg-g8.md: copia en
   `/data/local/tmp` con la etiqueta `vendor_configs_file`, `su -mm -c mount --bind`,
   `setprop ctl.restart vendor.audio-hal`, audio de vuelta en 10 s). Agrega a la ruta
   `headphones-hifi-dac` (la que aplica el amplificador también en modo Aux):
   ```xml
   <ctl name="TERT_MI2S_RX Format" value="S24_LE" />
   <ctl name="TERT_MI2S_RX SampleRate" value="KHZ_176P4" />
   <ctl name="Es9018 Dop" value="64" />
   ```
   La ruta se aplica antes de que el kernel arranque el ES9218P (lo muestra el registro de ayer), así que
   el driver encuentra `g_dop_flag = 64` al abrir el stream. Hay que mostrar el diff antes de aplicarlo.
2. **La Sonda** (commit aparte, después de aprobar este diseño): una prueba «DoP» en el experimento
   directo, a 176,4 kHz PCM_32 por la vía privada, con aviso antes de sonar. Escribe palabras DoP64:
   marcador `0x05`/`0xFA` en los bits 31:24, alternando en cada muestra, y 16 bits DSD por canal en los
   bits 23:8. Tres tramos: 500 ms de silencio DSD (`0x69`), 2 s de un tono DSD de 1 kHz a bajo nivel
   (modulador sigma-delta de 2.º orden a 2,8224 MHz, −40 dB respecto al 0 dB DSD, con fundidos) y 500 ms
   de silencio DSD.

## Qué se mide

| Comprobación | Qué indica | Fuente |
|---|---|---|
| `es9218_pcm_hw_params(): bps : 24 , rate : 176400` y «DOP Format Running» | El bus y el driver están en DoP | Kernel (logcat) |
| #06 = `0x4a`, #10 = `0x82`, #00 = `0x04`, #01 = `0x80` | El driver activó DoP64 | Registros (Sonda, nivel 3) |
| #72 en PCM con ceros, en silencio DSD y con el tono DSD | Pista: si cambia de forma consistente, puede ser el estado de DoP del chip (sin documentar) | Registros |
| `Compress Playback N Volume` = `8192 8192`; sin efectos en el hilo | Volumen unitario | tinymix y dumpsys (lectura) |
| Errores de la interfaz (AFE, MI2S) | El modo maestro de #10 = `0x82` podría chocar con el reloj de `TERT_MI2S_RX` | Kernel |
| **Auditiva** (equipo de línea, volumen subiendo desde cero) | Tono limpio de 1 kHz: el chip decodificó DoP y la cadena fue intacta. Silencio o siseo: no | Tú |

## Cómo se regresa todo

1. Quitar el bind: `su -mm -c umount /vendor/etc/mixer_paths_tavil.xml`, borrar la copia de
   `/data/local/tmp` y `setprop ctl.restart vendor.audio-hal`.
2. **Reiniciar el teléfono (`adb reboot`).** Al reiniciar el HAL, `TERT_MI2S_RX Format` se queda con su
   último valor (comprobado) y lo más probable es que `Es9018 Dop` también: el HAL nuevo toma los
   valores actuales como iniciales. Solo el reinicio deja `g_dop_flag = 0` y el bus en `S16_LE` / 48 kHz.
3. Tú: modo del DAC y volumen de medios como estaban.
4. Línea base: una prueba de ceros a 44,1 kHz PCM_32 debe dar ES9218P a 16 bits / 48 kHz, #01 = `0x00`,
   #06 = `0x44`.

## Riesgos y preguntas abiertas

- No se sabe si el DSP deja intactas las muestras en `compress-offload-playback2` (topología del COPP,
  posibles efectos de Qualcomm). Si no, el tono DSD no se oirá aunque todo lo demás esté bien.
- #10 = `0x82` pone al ES9218P en un modo maestro para DoP; LG usaba otra interfaz (`TERT_TDM_RX_0`, «Gen
  Compr») para esa ruta. Podría haber ruido, silencio o errores de reloj.
- No se sabe si el chip vuelve solo a PCM cuando no hay marcadores DoP.
- DoP128 (352,8 kHz) no es posible por esta interfaz: `TERT_MI2S_RX SampleRate` no tiene `KHZ_352P8`.
