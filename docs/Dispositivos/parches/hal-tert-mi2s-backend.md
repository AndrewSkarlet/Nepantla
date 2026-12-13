# Parche: backend TERT_MI2S_RX para el Quad DAC del G8

`hal-tert-mi2s-backend.patch` · **no compilado ni probado** · solo para revisar.

Base: `LineageOS/android_hardware_qcom_audio`, rama `lineage-21.0-caf-sm8150`, archivos
`hal/msm8974/platform.h` y `hal/msm8974/platform.c` (último commit en `platform.c`: `df0a378293`,
2023-01-13). Es el HAL de audio del LG G8 con LineageOS 21 (`/vendor/lib/hw/audio.primary.msmnile.so`).

## Problema

Con el Quad DAC encendido, el plugin de LG del HAL (`audio_amplifier.lge.so`) cambia la etiqueta de backend
de `SND_DEVICE_OUT_HEADPHONES` a `TERT_MI2S_RX`, la interfaz del ES9218P. Pero `platform_get_backend_index()`
no conoce esa etiqueta y cae a `DEFAULT_CODEC_BACKEND`, cuyos controles son `SLIM_0_RX Format` y
`SLIM_0_RX SampleRate`. El HAL calcula bits y tasa para los audífonos y los escribe en `SLIM_0_RX`; nadie
escribe `TERT_MI2S_RX Format` ni `SampleRate`, y el ES9218P queda en 16 bits / 48 kHz
([lg-g8.md § 1e y § 1f](../lg-g8.md#1f-la-interfaz-del-es9218-tert_mi2s_rx)).

Los nombres de los controles de cada backend están fijos en `platform.c`; `audio_platform_info.xml` solo
asigna etiqueta e interfaz por dispositivo, así que no se puede arreglar solo con XML.

## Qué hace

1. `platform.h`: un índice nuevo, `TERT_MI2S_RX_BACKEND`, entre `DISP_PORT1_RX_BACKEND` y
   `USB_AUDIO_RX_BACKEND` (queda por debajo de `MAX_RX_CODEC_BACKENDS`, así que se trata como salida).
2. `platform.c`, al iniciar: le asigna los controles `TERT_MI2S_RX Format`, `TERT_MI2S_RX SampleRate` y
   `TERT_MI2S_RX Channels`.
3. `platform_get_backend_index()`: la etiqueta `TERT_MI2S_RX` lleva a ese índice. La etiqueta no cambia, así
   que las rutas de `mixer_paths_tavil.xml` (`… TERT_MI2S_RX`) y el plugin de LG siguen igual.
4. `platform_check_codec_backend_cfg()`: el índice nuevo puede usar la familia de 44,1 kHz, como los de
   audífonos. Sin `native_audio_mode` en `audio_platform_info.xml`, el HAL sigue redondeando
   44,1 → 48, 88,2 → 96 y 176,4/352,8/384 → 192 kHz y limita a 24 bits; con el parche, definir
   `native_audio_mode` tendría efecto en el ES9218P.

## Riesgos

- **Hay que compilar y reemplazar un binario del sistema** (`audio.primary.msmnile.so`). Si falla, no hay
  audio hasta quitarlo (módulo de Magisk con modo seguro, o reflashear).
- **`TERT_MI2S_RX SampleRate` no tiene `KHZ_352P8`** (sí `KHZ_44P1`, `KHZ_88P2`, `KHZ_176P4`, `KHZ_192` y
  `KHZ_384`). Si el HAL pidiera 352,8 kHz, la escritura del control fallaría.
- **El driver del ES9218P no declara 44,1 ni 88,2 kHz** en `ES9218_RATES` (`es9218p.c`), **pero el kernel
  acepta el bus a 44,1 kHz**: prueba del 13-12-2026 con un bind de `mixer_paths` (`TERT_MI2S_RX` en
  `S24_LE` + `KHZ_44P1`), ceros por la vía privada a 44,1/96/192/384 kHz: `es9218_pcm_hw_params(): bps : 24 ,
  rate : 44100`, el driver ajusta tasa y rampa de volumen a 44100 sin error, #06 = `0x43`, el hilo entrega
  datos y no hay errores de la interfaz (solo el `ADSP_ENOTREADY` al cerrar, que también sale sin bind).
  Con `KHZ_96`, igual a 24 bits / 96 kHz. 88,2 kHz no se probó.
- **`TERT_MI2S_RX Format` queda pegado**: el control del kernel conserva su último valor hasta reiniciar el
  teléfono, también al reiniciar el HAL.
- **No es bit-perfect**: la ruta directa sigue pasando por el DSP (`compress-offload-playback2`). Evita la
  conversión de tasa y el recorte a 16 bits, pero el DSP puede aplicar volumen u otro procesamiento.
- El mismo HAL compila para otros equipos sm8150; el índice nuevo no se usa si nadie pone la etiqueta
  `TERT_MI2S_RX`, pero cambia la numeración de `USB_AUDIO_RX_BACKEND` y `CALL_PROXY_RX_BACKEND` (solo se usan
  por nombre en el código).
