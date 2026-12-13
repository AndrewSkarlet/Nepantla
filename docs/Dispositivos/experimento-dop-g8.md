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

## Quién da el reloj en TERT_MI2S (solo leído)

- **El SoC es el maestro de `TERT_MI2S`.** Device tree vivo del G8:
  `/sys/firmware/devicetree/base/soc/qcom,msm-audio-apr/sound-tavil/qcom,msm-mi2s-master = <1 1 1 1 1>`
  (PRIM, SEC, TERT, QUAT y QUIN; igual en `sm8150-alpha_common-sound.dtsi` de LineageOS). El driver de la
  máquina (`techpack/audio/asoc/sm8150.c`, `msm_mi2s_snd_startup`) lo lee al arrancar: con 1 enciende el
  reloj de bits del SoC y usa `SND_SOC_DAIFMT_CBS_CFS` (códec esclavo); solo con 0 usaría
  `SND_SOC_DAIFMT_CBM_CFM` y el reloj externo.
- **El ES9218P en PCM es esclavo**: el driver escribe #10 = `0x02` («Slave mode») y su `set_dai_fmt` está
  vacío (no mira el formato que le pide la máquina).
- **En DoP el driver escribe #10 = `0x82`** («DoP64/128 Master mode enable»). Si ese bit hace que el chip
  saque los relojes por sus pines, habría **dos maestros en la misma línea** (SoC y ES9218P): no solo un
  conflicto de reloj (ruido, silencio, errores de la interfaz), sino contienda eléctrica entre dos salidas.
  El driver no dice qué hace exactamente ese bit y no tengo la hoja de datos del ES9218P.
- **La ruta DoP de LG usaba reloj externo**: en el mismo device tree, `qcom,msm-dai-tdm-tert-rx` tiene
  `qcom,msm-cpudai-tdm-clk-rate = 0 /* external clk */`, `qcom,msm-cpudai-tdm-clk-internal = 0` y el puerto
  `qcom,msm-dai-q6-tdm-tert-rx-0` tiene `qcom,msm-cpudai-tdm-sync-src = 0 /* external source */` (leído también
  en el teléfono). Es decir, para DoP LG ponía al ES9218P como maestro y a `TERT_TDM_RX_0` del SoC como esclavo.
- **No se puede poner `TERT_MI2S` como esclavo sin tocar el device tree**: el maestro/esclavo se lee del DT al
  arrancar (`qcom,msm-mi2s-master`) y no hay control del mezclador para cambiarlo. Haría falta un dtbo
  modificado y reiniciar. La otra vía, sin DT, sería enrutar por `TERT_TDM_RX_0` (que ya espera reloj
  externo) cambiando las rutas en el bind; no está verificado qué controles de TDM existen ni si `TERT_MI2S` y
  `TERT_TDM` comparten pines (probable, por ser la misma interfaz terciaria; inferencia).
- **Consecuencia:** antes de la etapa 1 hay que saber qué hace el bit 7 de #10 (hoja de datos del ES9218P). Si
  saca los relojes por los pines, **no se debe correr DoP por `TERT_MI2S_RX`** con el SoC como maestro.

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
2. **La Sonda** (escrita en el commit #33, **sin ejecutar**): en la tarjeta del experimento, «DoP etapa 1» y
   «DoP etapa 2», cada una con su aviso, a 176,4 kHz PCM_32 por la vía privada. `GeneradorDop` escribe
   palabras DoP64: marcador `0x05`/`0xFA` en los bits 31:24, alternando en cada muestra, y 16 bits DSD por
   canal en los bits 23:8. Tres tramos de 3 s en total: 500 ms de silencio DSD (`0x69`), 2 s de silencio
   (etapa 1) o de un tono DSD de 1 kHz a −40 dB respecto al 0 dB DSD (etapa 2; modulador sigma-delta de
   2.º orden a 2,8224 MHz, fundidos de 500 ms) y 500 ms de silencio. Después repite silencio DSD hasta
   cerrar, nunca ceros PCM. La prueba unitaria convierte el DSD de vuelta a PCM (CIC de orden 5, diezmado
   ×64): −40 dB a 1 kHz con 41 dB de SNR en banda, y el silencio DSD da cero exacto.
   **Antes de abrir nada**, la Sonda comprueba solo leyendo que el DAC esté en modo Aux
   (`persist.vendor.audio.ess.mode = 2`), que el HAL vea el bind (`Es9018 Dop` y `KHZ_176P4` en su
   `mixer_paths`) y que el volumen de medios esté al máximo; si falta algo, responde «no_preparado» sin abrir
   el stream. Con el stream abierto lee `Es9018 Dop`, `TERT_MI2S_RX` y el volumen del DSP, y del kernel anota
   si el driver entró en modo DoP o PCM.

## Ejecución en dos etapas

1. **Etapa 1, solo silencio DSD, con el equipo de línea en volumen cero.** Solo se miran el kernel, los
   registros, los controles y los errores. No hay nada que escuchar.
2. **Etapa 2, el tono DSD, solo con tu OK** después de revisar la etapa 1, por el equipo de línea a volumen
   bajo. **Nunca por audífonos.**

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
