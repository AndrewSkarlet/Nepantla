# Propuesta: modos de salida de Core (0.13.0) — solo diseño

Reemplaza los modos actuales (Perfil Calidad/Eficiente, ruta Directa con Fija 384 kHz o Por familia,
Calidad de SoXR en la directa). Base: los perfiles de Nepantla Sonda (`sonda/0.1.0`,
`docs/Dispositivos/lg-g8.md`) y el resumen del Moto Edge 60 Fusion.

## Lo que dice la Sonda

- **LG G8 (LineageOS 21)**: con API pública todo hasta 192 kHz va al mezclador (`deep_buffer` o
  `primary output`) a **48 kHz / 16 bits**; solo 352,8/384 kHz llegan a `direct_pcm`, y aun así **el ES9218
  recibe siempre 16 bits / 48 kHz** (el DSP convierte). DoP imposible en esta ROM.
- **Moto Edge 60 Fusion (Android 17)**: altavoz → mezclador 48 kHz **PCM_32**, sin salidas directas PCM, sin
  MMAP ni EXCLUSIVE. **USB (DAC KTMicro 24/96)**: `deep_buffer` **sigue la tasa** hasta 96 kHz (44,1 → 48).
  Sin bit-perfect de Android.
- Lo que declara Android (`isDirectPlaybackSupported`, `getDirectPlaybackSupport`, `AudioDeviceInfo`) **no
  sirve para decidir**.

## Regla de salida (vigente desde ya)

Core remuestrea con SoXR **a la tasa del hilo que va a usar** y entrega en el formato de ese hilo: si el
mezclador es de 16 bits, dither TPDF y 16; si es de 32 bits o float, float. Nunca sube de tasa. El G8 no es
un caso especial: seguir al flinger ya es lo correcto ahí.

## Modos

### Automático (predeterminado)

- **Tasa**: la del flinger (el hilo que tocará). Con un **DAC USB que siga la tasa** (lo dice el perfil del
  dispositivo), la de la canción hasta el máximo que el perfil dice que sigue (en el Moto: 96 kHz; 44,1 → la
  que el perfil diga, hoy 48). Sin perfil: la del mezclador (sondeo de AAudio, como hoy).
- **Bits**: los del perfil (16 con dither TPDF, o float). **Sin perfil: float** (32 bits flotantes; AAudio
  `FLOAT`), que nunca pierde resolución y deja la conversión al sistema.
- **Remuestreo** (tres opciones, con su texto):
  - **Preciso** — «Máxima fidelidad. SoXR, fase lineal.» (SoXR muy alta, 28 bits, fase lineal).
  - **Natural** — «Sin preeco antes de los golpes. SoXR, fase mínima.» (SoXR muy alta, fase mínima).
  - **Ligero** — «Menor consumo. Calidad estándar.» (SoXR calidad media o Rubato FFT; propongo SoXR media,
    20 bits, para no cambiar de motor entre opciones; se decide midiendo CPU en los dos teléfonos).

### Manual (modo sencillo)

Igual que Automático en tasa y bits; el usuario elige el remuestreador: **SoXR**, **Rubato FFT** o **Rubato
Sinc**, cada uno con sus ajustes por defecto (SoXR muy alta lineal; Rubato FFT; Rubato Sinc 256).

### Avanzado (apagado por defecto; interruptor)

Todo lo demás: tasa fija o por familias (44,1 / 48), forzar bits (16 con dither / 32 / float), ajustes de
cada remuestreador (calidad, fase, filtro empinado, longitud del sinc), margen antes de remuestrear y
limitador. Lo de hoy (Perfil, Frecuencia directa, Calidad directa) se retira; nada de 352,8/384 kHz ni ×8.

## Cómo lee Core un perfil de dispositivo

La Sonda genera un informe grande (`docs/Sonda/Formato.md`, `schemaVersion` 1). Core no lo lee entero: la
app (o la Sonda) lo resume en un **perfil de dispositivo** pequeño, versionado, que la app guarda y manda
al motor junto con el plan de salida. Formato propuesto:

```json
{
  "version": 1,
  "modelo": "LM-G820",
  "huella": "lineage_alphaplus-userdebug 14 AP2A.240905.003",
  "sonda": {"schema": 1, "commit": "…", "fecha": "2026-12-12"},
  "salidas": [
    {
      "dispositivo": "AUDIFONOS_CABLE",
      "hilo": {"tipo": "MIXER", "tasa_hz": 48000, "formato": "PCM_16"},
      "sigue_tasa": null,
      "dac": {"bits": 16, "tasa_hz": 48000, "fuente": "kernel"}
    },
    {
      "dispositivo": "USB_DIADEMA",
      "nombre": "KTMicro",
      "hilo": {"tipo": "MIXER", "tasa_hz": null, "formato": "PCM_32"},
      "sigue_tasa": {"tasas_hz": [48000, 96000], "max_hz": 96000, "44100_a": 48000},
      "dac": null
    }
  ]
}
```

- **Clave de búsqueda**: `modelo` + `huella` (`Build.MODEL` + `Build.DISPLAY` o el fingerprint). Si la ROM
  cambia, el perfil deja de aplicar y Core vuelve a lo de sin perfil.
- **`hilo`**: lo que la Sonda vio en `dumpsys media.audio_flinger` para la petición que Core hace (AAudio,
  performance NONE o la que se decida). `formato` decide los bits (16 → dither; 32/float → float).
- **`sigue_tasa`**: si el hilo cambia de tasa con la petición (USB del Moto). `null` = tasa fija (`tasa_hz`).
- **`dac`**: lo que llega al DAC si la Sonda lo pudo leer (kernel, registros); solo informativo.
- Core ignora lo que no conoce (como el perfil de EQ). Sin perfil o con versión desconocida: tasa del
  mezclador y float.
- El diagnóstico dice de dónde salió cada decisión: «perfil del dispositivo (Sonda, fecha)» o «sin perfil».

## Estado

- **Diseño aprobado** por el dueño (14-12-2026).
- **Punto D hecho** (#4.1–#4.5): fuera la ruta directa (352,8/384 kHz, Fija 384 y Por familia), la calidad de
  SoXR en la directa, el perfil Calidad/Eficiente, la espera de liberación, el modo exclusivo, la pestaña
  «Salida directa» del Laboratorio y la heurística de DoP. Core sale siempre por el mezclador a su
  frecuencia, en entero de 32 bits, con el SoXR de Ajustes (alta o muy alta). Se conservan cpal y el
  sondeo del mezclador.
- **Ya preparado en Core**: el plan acepta `bits_16` (entero de 16 con dither TPDF, probado), para cuando
  el perfil diga que el hilo es de 16 bits. La app todavía no lo pide.
- **Falta**: la regla de salida completa (float sin perfil, 16 + dither con perfil de 16 bits, seguir la tasa
  de un DAC USB) y los modos Automático / Manual / Avanzado.

## Pendiente

1. **«Ligero»**: SoXR calidad media (propuesta), pendiente de las **pruebas de batería** en los dos teléfonos.
2. **Resumen del perfil del dispositivo**: lo exportará la Sonda (es quien entiende su informe). **Pendiente
   de la Sonda.**
3. Dónde vive el perfil: un JSON por dispositivo en la app (importado desde Descargas) o incluido en el
   APK para los dispositivos medidos (G8, Moto).
4. **`bits_16` desde la app**: Core ya lo acepta (se queda en Core). La app lo pedirá cuando lea el perfil
   de dispositivo exportado por la Sonda: hilo de 16 bits → salida de 16 con dither TPDF. Depende del
   punto 2 (pendiente de la Sonda).
