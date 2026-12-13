# Experimento DoP al ES9218P (LG G8, LineageOS 21) · diseño para revisar

Estado: **DoP por `TERT_MI2S_RX` descartado** (contienda de reloj, ver abajo). La prueba de la Sonda está
escrita pero nunca se ejecutó, y desde #37 la Sonda **rechaza cualquier DoP por `TERT_MI2S_RX`** (aunque el
bind esté puesto) y deja los botones deshabilitados; nada de esto se aplicó en el teléfono. DoP por `TERT_TDM_RX_0` queda como
pendiente de DAP OS ([al final](#pendiente-de-dap-os-dop-por-tert_tdm_rx_0)).

Fuentes: el driver de LineageOS (`techpack/audio/asoc/codecs/es9218p.c`, lineage-21), el device tree del G8 y
la hoja de datos del ES9218P (v2.0, ESS).

Objetivo: saber si una señal DoP64 (DSD64 empaquetado en PCM de 24 bits a 176,4 kHz) puede llegar
intacta al ES9218P por la ruta directa de la Sonda (`android::AudioTrack` nativo con `DIRECT`,
`compress-offload-playback2`, `TERT_MI2S_RX`) y si el chip la reproduce como DSD.

## Qué hace el driver con DoP (es9218p.c, lineage-21)

- El control `Es9018 Dop` (0, 64 o 128) solo guarda el valor (`g_dop_flag`); no escribe el chip al
  momento. Se aplica al abrir el siguiente stream (`es9218p_sabre_bypass2hifi`, `es9218_pcm_hw_params`).
  Lo que escribe, según la hoja de datos:

  | Registro | Valor en DoP | Significado (hoja de datos) |
  |---|---|---|
  | #00 SYSTEM | `0x04` (DoP64) / `0x00` (DoP128) | [3:2] `CLK_GEAR` = `01`: CLK = XI ÷ 2 (DoP64); `00`: CLK = XI (DoP128) |
  | #01 INPUT SELECTION | `0x80` | [7:6] `SERIAL_LENGTH` = 32 pulsos por palabra; [5:4] I2S; [3:2] `AUTO_SELECT` apagado; [1:0] entrada serie |
  | #06 | `0x4a` | [3] `DOP_ENABLE` = 1 (lógica DoP habilitada); [2:0] `VOLUME_RATE` = 2 |
  | #10 MASTER MODE | `0x82` | **[7] `MASTER_MODE` = 1: el chip saca DATA_CLK y DATA1** (reloj de bits y de trama); [6:5] `MASTER_DIV` = `00` (DATA_CLK = CLK ÷ 2); [3:0] `LOCK_SPEED` = 2 |

  La hoja dice además «For DoP support, please contact your local FAE» y «Contact your local FAE for DoP
  master mode support»: el modo DoP maestro no está documentado en la versión pública.
- En DoP, `es9218_pcm_hw_params` solo escribe #00: no revisa ni ajusta nada según la tasa o el formato
  del bus.
- **Sí hay un bit que dice que el chip detectó DoP: #72 [3] `DOP_VALID`** («el decodificador DoP detectó una
  señal DoP válida»). El driver no lo lee (solo lee `CHIPSTATUS`, #00, #07 y #44), por eso antes lo di por
  inexistente: me equivoqué. En PCM, #72 = `0x02` ([1] `I2S_SELECT`: marco y reloj de bits válidos); el
  `0x12` que se vio una vez al arrancar es además [4] `AUTOMUTE_STATUS` del canal 1. La Sonda anota
  `dopValido` en cada prueba (#35). La prueba auditiva sigue sirviendo para saber si los datos DSD llegaron
  intactos, no solo los marcadores.

## Quién da el reloj en TERT_MI2S (solo leído)

- **El SoC es el maestro de `TERT_MI2S`.** Device tree vivo del G8:
  `/sys/firmware/devicetree/base/soc/qcom,msm-audio-apr/sound-tavil/qcom,msm-mi2s-master = <1 1 1 1 1>`
  (PRIM, SEC, TERT, QUAT y QUIN; igual en `sm8150-alpha_common-sound.dtsi` de LineageOS). El driver de la
  máquina (`techpack/audio/asoc/sm8150.c`, `msm_mi2s_snd_startup`) lo lee al arrancar: con 1 enciende el
  reloj de bits del SoC y usa `SND_SOC_DAIFMT_CBS_CFS` (códec esclavo); solo con 0 usaría
  `SND_SOC_DAIFMT_CBM_CFM` y el reloj externo.
- **El ES9218P en PCM es esclavo**: el driver escribe #10 = `0x02` («Slave mode») y su `set_dai_fmt` está
  vacío (no mira el formato que le pide la máquina).
- **En DoP el driver escribe #10 = `0x82`, y la hoja de datos confirma que el bit 7 es `MASTER_MODE`**:
  «Enables master mode which causes the ES9218P to drive the DATA_CLK and DATA1 signals when in I2S mode».
  En I2S, DATA_CLK es el reloj de bits y DATA1 el de trama (tabla de pines PCM y DoP). Con el SoC también
  como maestro de `TERT_MI2S`, **los dos manejarían las mismas líneas de reloj: contienda de reloj**, con
  riesgo eléctrico además de ruido, silencio o errores de la interfaz.
- **La ruta DoP de LG usaba reloj externo**: en el mismo device tree, `qcom,msm-dai-tdm-tert-rx` tiene
  `qcom,msm-cpudai-tdm-clk-rate = 0 /* external clk */`, `qcom,msm-cpudai-tdm-clk-internal = 0` y el puerto
  `qcom,msm-dai-q6-tdm-tert-rx-0` tiene `qcom,msm-cpudai-tdm-sync-src = 0 /* external source */` (leído también
  en el teléfono). Es decir, para DoP LG ponía al ES9218P como maestro y a `TERT_TDM_RX_0` del SoC como esclavo.
- **No se puede poner `TERT_MI2S` como esclavo sin tocar el device tree**: el maestro/esclavo se lee del DT al
  arrancar (`qcom,msm-mi2s-master`) y no hay control del mezclador para cambiarlo. Haría falta un dtbo
  modificado y reiniciar. La otra vía, sin DT, sería enrutar por `TERT_TDM_RX_0` (que ya espera reloj
  externo) cambiando las rutas en el bind; no está verificado qué controles de TDM existen ni si `TERT_MI2S` y
  `TERT_TDM` comparten pines (probable, por ser la misma interfaz terciaria; inferencia).
- **Conclusión: DoP por `TERT_MI2S_RX` queda descartado.** Causaría contienda de reloj entre el SoC y el
  ES9218P. La prueba DoP de la Sonda (#33) no debe correrse por esta ruta; solo tendría sentido con la
  interfaz del SoC como esclava (ver abajo).
- Un detalle de la hoja (requisitos de XI): en modo serie normal pide CLK > 128 × FSR. En DoP64 el driver
  pone CLK = XI ÷ 2 = 22,5792 MHz (con XI = 45,1584 MHz en el G8), que es **exactamente** 128 × 176,4 kHz;
  la igualdad solo está contemplada en modo síncrono (128FS). Otra razón para no improvisar DoP sin el FAE.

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

## Pendiente de DAP OS: DoP por TERT_TDM_RX_0

Resumen de lo que haría falta (no implementado; solo leído en el device tree, el kernel, los XML del HAL y la
hoja de datos):

- **Reloj (ya resuelto en el device tree, sin dtbo):** `qcom,msm-dai-tdm-tert-rx` está declarado con reloj
  externo (`qcom,msm-cpudai-tdm-clk-rate = 0`, `clk-internal = 0`, el puerto con `sync-src = 0`). Es decir, el
  SoC es esclavo en `TERT_TDM_RX_0` y el ES9218P, con #10 [7] `MASTER_MODE`, puede dar DATA_CLK y DATA1: es
  la combinación que LG diseñó para DoP. El device tree también trae `sync-mode = 1` (sincronía larga),
  `invert-sync = 1`, `data-delay = 1`, `data-align = 0` y `data-out = 0`.
- **Pines:** al arrancar `TERT_TDM_RX_0`, el driver de la máquina (`sm8150.c`, `sm8150_tdm_snd_startup`) pone
  el estado de pines `STATE_TDM_ACTIVE`; con `TERT_MI2S` usa `STATE_TERT_MI2S_ACTIVE`. Son las mismas líneas
  terciarias reconfiguradas (inferencia por los nombres; no leí la definición de pines). Hay que asegurarse de
  que `TERT_MI2S` no esté activa a la vez.
- **Controles del kernel (existen hoy):** `TERT_TDM_RX_0 SampleRate` (incluye `KHZ_176P4` y `KHZ_352P8`, así
  que DoP128 también cabría), `TERT_TDM_RX_0 Format`, `TERT_TDM_RX_0 Channels`, `TERT_TDM_RX_0 Data Format`
  (`LPCM` / `Compr` / `Gen Compr`), `TERT_TDM_RX_0 Header`/`Header Type` y los mezcladores
  `TERT_TDM_RX_0 Audio Mixer MultiMedia*`. La interfaz del ES9218P también está enlazada a `TERT_TDM_RX_0`
  (`msm-dai-q6-tdm.36896` → `es9218-hifi`).
- **Rutas (están en `mixer_paths_tavil.xml`, sin uso):** `dop-playback TERT_TDM_RX_0` manda MultiMedia2 a
  `TERT_TDM_RX_0` con `Data Format = Gen Compr` (comprimido genérico: paso sin procesar del DSP, según el
  nombre; no verificado) y apaga las rutas de `TERT_MI2S_RX`. `headphones-hifi-dacdop*` solo ajustan
  volumen y tipo de auricular del ES9018/9218. Falta poner `Es9018 Dop = 64/128` y la tasa y formato de TDM.
- **HAL (hace falta código):** `audio_platform_info.xml` declara `SND_DEVICE_LGE_OUT_HEADPHONES_HIFI_DACDOP*`
  con backend `TERT_TDM_RX_0`, pero el HAL de CAF no tiene esos dispositivos ni el usecase `dop-playback`
  (solo conoce el nombre `TERT_TDM_RX_0`). Haría falta un parche al HAL (como el de
  `parches/hal-tert-mi2s-backend.patch`) que: (1) reconozca una salida DoP (por ejemplo DIRECT a 176,4 kHz
  PCM_32 con un parámetro `dop=64` de la app, porque Android quita `AUDIO_OUTPUT_FLAG_DOP`), (2) la enrute
  por `TERT_TDM_RX_0` con su usecase y `Gen Compr`, (3) ponga `Es9018 Dop` y la tasa del TDM, y (4) regrese
  a PCM al cerrar.
- **No hace falta dtbo** para el reloj de TDM (ya es externo). Sí hace falta compilar el HAL (y probarlo con
  cuidado: es la ruta que LG usaba, pero con un HAL que nunca la tuvo).
- **Riesgos:** pines compartidos con `TERT_MI2S` (no deben activarse las dos), el modo DoP maestro no
  documentado públicamente (FAE), y que «Gen Compr» realmente evite todo procesamiento del DSP.

## Riesgos y preguntas abiertas

- No se sabe si el DSP deja intactas las muestras en `compress-offload-playback2` (topología del COPP,
  posibles efectos de Qualcomm). Si no, el tono DSD no se oirá aunque todo lo demás esté bien.
- #10 = `0x82` pone al ES9218P en un modo maestro para DoP; LG usaba otra interfaz (`TERT_TDM_RX_0`, «Gen
  Compr») para esa ruta. Podría haber ruido, silencio o errores de reloj.
- No se sabe si el chip vuelve solo a PCM cuando no hay marcadores DoP.
- DoP128 (352,8 kHz) no es posible por esta interfaz: `TERT_MI2S_RX SampleRate` no tiene `KHZ_352P8`.
