# Esquema de diagnóstico de Nepantla — versión 3

Los campos nuevos se **agregan**; ninguno existente cambió de nombre ni de
significado en la 0.3.1. Lo desconocido siempre es `null` (nunca 0).

## Agregados en motor 0.3.1

| Campo | Tipo | Significado |
|---|---|---|
| `motor.origen.formato_muestra` | texto o null | Formato de las muestras **en el archivo**: `ENTERO_16`, `ENTERO_24`, `ENTERO_32`, `FLOTANTE_32`, `FLOTANTE_64`… Se toma de los parámetros del códec, del nombre del códec PCM (`pcm_s24le`) o, si nada lo declara, del búfer que entrega el decodificador (evento `FORMATO_DECODIFICADO`). |
| `motor.origen.conversion_pcm` | texto o null | Cómo llegan esas muestras a Float64 (desde 0.12.0). Entero 16/24/32 y Float32 → Float64 son exactas; **no aumenta la resolución** del archivo. |
| `motor.origen.bits` | entero o null | Bits del archivo. Si el contenedor no los declara, se toman del nombre del códec PCM (`pcm_f32le` → 32). |
| `motor.remuestreo.vaciado` | texto o null | Vaciado final del filtro: `COMPLETO`, `NO_EJECUTADO` (sesión detenida o con error) o `ERROR`. |
| `motor.remuestreo.frames_vaciado` | entero (frames de salida) o null | Frames que entregó ese vaciado. |
| `motor.salida.dispositivo_id` | entero o null | Id del dispositivo según AAudio (0 = sin especificar). |
| `motor.salida.mmap_en_uso` | booleano o null | Siempre null: la API pública no lo expone. Un modo `EXCLUSIVO` concedido implica MMAP. |
| `motor.dac.verificado` | booleano | Siempre `false`: Android no da evidencia de lo que recibe físicamente el DAC. |
| `motor.dac.nota` | texto | Explicación de lo anterior. |

## Separación de conceptos (no se mezclan)

1. **Archivo**: `origen.bits`, `origen.formato_muestra`.
2. **Representación interna**: `pcm.precision_procesamiento` (`FLOTANTE_64` desde 0.12.0; la salida es `ENTERO_32`).
3. **Pedido a la salida**: `salida.formato_solicitado`, `salida.frecuencia_solicitada`.
4. **Aceptado por la salida**: `salida.formato_aceptado`, `salida.frecuencia_aceptada`, `salida.modo_compartido`.
5. **DAC físico**: `dac` (no verificado).

## Unidades

- `*_frames`: frames (una muestra por canal). `*_ms`: milisegundos. `*_hz`: hercios.
- `factor_tiempo_real`: audio procesado ÷ tiempo de CPU (más alto = más holgura).
- `desviacion_frames`: frames producidos − (frames de entrada × razón), redondeado.


## Foto del motor (0.4.0): cadena de pistas

`nativeEstado()` agrega: `pista_actual` (token que se oye), `pista_decodificando`, `transicion_pendiente`,
`siguiente` (`estado`, `token`, `ms_preparacion`, `error`), `errores_pistas` (últimos 8: `token`, `categoria`,
`codigo`, `mensaje`, `fase`), `transiciones` (últimas 8) y `gapless_pista` (encoder delay/padding declarados).
Los eventos del registro llevan `pista` (token) cuando se refieren a una pista. Ver `GAPLESS.md`.

## Motor 0.4.2: pausa larga

Eventos nuevos (los existentes no cambian): `SALIDA_EN_REPOSO` (tras `REPOSO_SALIDA_TRAS_MS` = 10 s en
pausa se detiene la salida de Android: sin callbacks de silencio) y `SALIDA_REANUDADA` (vuelve a arrancar
al reanudar o al buscar). Si Android no la vuelve a arrancar: `ERROR_SALIDA` y `salida_desconectada = true`
(la app abre una sesión nueva en la misma posición). El hilo de la sesión ya no sondea cada 2–3 ms: espera
con condición (20 ms sonando con el búfer lleno, 250 ms en pausa; lo despiertan pausa, reanudar, buscar,
detener y la pista siguiente lista).

## Motor 0.5.0: plan de salida, f64 y salida en 32 bits

| Campo / evento | Qué es |
|---|---|
| `ruta_salida` (foto) | Ruta activa: `ruta` (`DIRECTA`, `MEZCLADOR` o `SIN_PLAN`), `frecuencia` de salida, `formato` aceptado (`ENTERO_32`), `rendimiento`, `volumen` (`HARDWARE` en la directa, `SISTEMA_EN_EL_MEZCLADOR` en el mezclador), `frecuencia_directa` (`FIJA_384` / `POR_FAMILIA`), `alterna` (true si Android rechazó la directa), `dispositivo`, `dispositivo_id`. |
| `salida.uso`, `salida.contenido` | Uso y tipo de contenido con que quedó el flujo AAudio (se pide siempre `MEDIA` / `MUSICA`). null en Android < 9. |
| `pcm.precision_procesamiento` | `FLOTANTE_64`. La conversión final a `ENTERO_32` aparece en `conversiones`. |
| `RUTA_ALTERNA` | Android rechazó la ruta directa: la pista se reconfiguró al mezclador. |
| `SALIDA_REINTENTO` | Android rechazó baja latencia: se reintentó sin FAST. |
| `ESPERA_LIBERACION_SALIDA` | Se esperó (ms) a que Android liberara la salida directa anterior antes de abrir otra. |
| `MUESTRAS_SATURADAS` | Una pista traía muestras sobre escala completa: se recortaron al convertir a 32 bits. |
| `remuestreo.margen_db` | Margen efectivo en f64 antes de remuestrear (dB). Se ajusta de 0 a −9 dB, −3 por defecto (`margen_db` de la petición de ganancia). Si ReplayGain ya baja la señal, es solo lo que falte del pedido. null si no hay remuestreo. También aparece en `conversiones`. |
| `remuestreo.margen_pedido_db` | El margen pedido en Ajustes. |
| `remuestreo.crossfeed` | 0.32.0: nivel del crossfeed que lleva la pista (`suave`, `medio`, `fuerte`); null = ninguno |
| `remuestreo.efectos` | 0.42.0: los efectos que lleva la pista, en palabras («compresor suave, mono»); null = ninguno |
| `remuestreo.limitador` | Limitador suave con anticipación después del remuestreo: techo −0.3 dBFS de pico de muestra, sin rodilla, anticipación 1.5 ms (bloque 6: ya no estima picos entre muestras). null sin remuestreo. |
| `remuestreo.muestras_limitadas`, `remuestreo.pico_previo_dbfs` | Muestras a las que el limitador bajó la ganancia más de 0.001 dB, y el pico tras el remuestreo antes del limitador. |
| `PLAN_RECIBIDO` | La app calculó el plan en segundo plano y la sesión lo recibió (ms de espera) antes de abrir la salida. |
| `PLAN_NO_LLEGO` | El plan no llegó en 3 s: la sesión siguió sin plan (frecuencia del archivo o del mezclador). |
| `remuestreo.muestras_saturadas`, `remuestreo.pico`, `remuestreo.pico_dbfs` | De la pista que suena: muestras recortadas y pico, medidos en f64 justo antes de convertir a 32 bits (después de SoXR y del margen si hay remuestreo). Solo lectura. |
| `metricas.nivel` | Lo mismo para toda la sesión: `muestras_saturadas` y `muestras_limitadas` (sumas), `pico` y `pico_dbfs` (máximo). Va en el informe exportado. |
| `ganancia` (foto) / `remuestreo.ganancia` | ReplayGain de la pista que suena: `modo` (`ALBUM`/`PISTA`/`APAGADO`), `origen` (`ETIQUETA_ALBUM`, `ETIQUETA_PISTA`, `ANALISIS_ALBUM`, `ANALISIS_PISTA`, `NINGUNO`, `APAGADO`), `ganancia_db` aplicada, `base_db` (fuente llevada a la referencia), `preamp_db`, `referencia_lufs`, `pico` conocido, `limitada_por_pico`, `tiene_etiquetas`, `fuente`. Se aplica en f64 antes del margen y del remuestreo. |
| `GANANCIA_APLICADA` | Al configurar cada pista: la ganancia de ReplayGain y su origen (o por qué no hay). |

## Bloque 5a: formatos y canales

| Campo / evento | Qué es |
|---|---|
| `origen.decodificador` | Quién decodifica: `Symphonia 0.6.1`, `Nepantla Codecs 0.1.0`, `Decodificador de AAC de Android`, `libopus (adaptador de Symphonia)`, `ape-decoder 0.3 (Rust)`, `libwavpack 5.6.0` o `DSD → PCM de Nepantla Core (…)`. |
| `decodificador.nombre`, `decodificador.version` | Lo mismo, separado y sin el detalle (0.31.0; antes decía siempre `Symphonia`). En DSD, la versión es la del motor. null si no hay pista abierta, o si no se sabe la versión. |
| `origen.posiciones_canales` | Posiciones que declara el archivo («FL FR FC LFE BL BR»); null si solo se conoce la cantidad. |
| `DOWNMIX_MULTICANAL` | Más de 2 canales: downmix ITU-R BS.775 a estéreo en f64 (centro y envolventes −3 dB, centro trasero −6 dB, LFE descartado), normalizado para no saturar (5.1: −7.66 dB). Reemplaza a `MULTICANAL_REDUCIDO`. |
| DSD | `origen.frecuencia` es la del PCM tras el diezmado (352.8 o 384 kHz); `origen.formato_muestra` dice el DSD y su frecuencia de 1 bit. |
| `remuestreo.rms_dbfs`, `metricas.nivel.rms_dbfs` | Bloque 6: nivel RMS de la salida de la pista y de toda la sesión, medido en el mismo punto que el pico (justo antes de 32 bits). 10·log10 de la media de los cuadrados: un seno a escala completa da −3.01 dBFS. |
| `SESION_ATORADA`, `HILO_NO_TERMINO` | Bloque 6: la sesión no avanzó en 8 s fuera de pausa y se canceló; el hilo de una sesión no terminó en 3 s al detenerla. |
| `BUSQUEDA_COMPLETADA`, `metricas.busquedas` | Bloque 7: al buscar, fundido de salida de 8 ms, búfer vaciado y silencio que no cuenta como subdesbordamiento; con 0.5 s de audio de la posición nueva vuelve a sonar con fundido de entrada (solo si se buscó sonando). El evento da `ms_total` (de pedirla a volver a sonar), `ms_posicionar` (decodificar desde la posición nueva) y `ms_rellenar`; `metricas.busquedas` lleva `cantidad`, `ms_ultima`, `ms_max` y `ms_promedio`. |
| `PREPARACION_PISTA_COMPLETADA` (`estado_decodificador`, `segundos_tramo`, `frames_tramo_salida`), `TRAMO_PREVIO_USADO`, `TRAMO_PREVIO_DESCARTADO` | Bloque 7: al preparar la pista siguiente, su hilo (prioridad baja) deja decodificado al menos 1.5 s (`PRIMER_TRAMO_DECODIFICADO`) y, si ya se sabe la ruta, también remuestreado (`PRIMER_TRAMO_REMUESTREADO`). En la transición solo falta el limitador y copiarlo al búfer mientras el decodificador sigue con lo demás. Si la ruta cambió entre tanto, el tramo se vuelve a remuestrear (`TRAMO_PREVIO_DESCARTADO`). Lo decodificado al prepararla se suma a las métricas de la sesión solo si la pista llega a usarse. |
| `HILO_PRINCIPAL_LENTO` (app), notas de `salida` al abrir | Bloque 7: cerrar y arrancar sesiones, abrir archivos y preparar la siguiente corre en el hilo «nepantla-motor» de la app; el hilo principal solo actualiza el estado y mide cada orden (trazas `nepantla:<orden>`; evento si pasa de 32 ms; resumen «Hilo principal» en el informe). En AAudio, si un flujo directo estacionado no sirve y se cierra, se espera a que Android libere la salida; `AAUDIO_ERROR_INVALID_STATE` al abrir la directa se reintenta hasta 4 veces cada 250 ms (queda en las notas de la salida). |
| plan `calidad_directa` (`ALTA` / `MUY_ALTA`), `remuestreo.descripcion` | Bloque 7: en la ruta directa SoXR va en «alta» (20 bits) por defecto: THD+N de un 1 kHz cerca de −130 dB y respuesta plana ±0.008 dB hasta 20 kHz, ~25 % más rápida que «muy alta». «Muy alta» queda como opción (Ajustes › Calidad de SoXr en la salida directa). En el mezclador manda el ajuste del remuestreo. |

## Esquema 5 (0.13.0, punto D): fuera lo que ya mide la Sonda

`version_esquema` pasa a 5. Se **quitan** (la app ya no lee los informes de esquemas anteriores, desde la 0.12.1):

| Campo | Por qué |
|---|---|
| `exclusivo_pedido` (informe y foto) y el dato del evento `SESION_INICIADA` | Core ya no pide modo exclusivo: Android nunca lo concedió en las pruebas. `salida.modo_compartido` sigue diciendo lo que aceptó AAudio. |
| `dac` (`verificado`, `nota`) | Siempre decía «no verificado». Lo que llega al DAC lo mide la Sonda (kernel, registros) en su perfil del dispositivo. |
| `salida.mmap_en_uso` y la nota «El uso de MMAP no se puede consultar…» | Siempre era null. |

Se quita también el experimento de salida directa (funciones JNI `nativeExperimento*`). La limitación «No se puede
verificar qué frecuencia y profundidad llegan físicamente al DAC» sigue en `limitaciones`.

### Plan de salida: solo el mezclador (0.13.0, punto D)

El plan ya no tiene `ruta`, `perfil`, `frecuencia_directa`, `calidad_directa`, `directas` ni `alterna` (si
llegan, se ignoran). Lleva `mezclador_hz`, `dispositivo`, `dispositivo_id` y `bits_16` (salida en entero de
16 con dither TPDF; hoy la app no lo pide). En la foto, `ruta_salida.ruta` siempre es `MEZCLADOR` (o
`SIN_PLAN`), `volumen` siempre `SISTEMA_EN_EL_MEZCLADOR`, y ya no están `frecuencia_directa` ni `alterna`.
Dejan de aparecer los eventos `RUTA_ALTERNA` y `ESPERA_LIBERACION_SALIDA`, y las notas de la salida sobre la
espera de liberación y los reintentos por `AAUDIO_ERROR_INVALID_STATE`. Lo de arriba sobre la ruta directa y
`calidad_directa` queda como historia.

Desde la 0.37.1, en USB exclusivo `backend` es `USB_EXCLUSIVO` (antes decía `AAUDIO_NATIVO`), y `ruta_salida.ruta` y `volumen` también. `SUBDESBORDAMIENTO_SISTEMA` lleva `espera_ms`: lo que
tardó Nepantla en mandarle más música al DAC (null con AAudio y AudioTrack, que no lo dicen).

## Motor 0.20.0: ajustes DSD en el diagnóstico

- **`DSD_ABIERTO`** agrega `modo` (`normal` o `ligero`: la etapa C diezma ×2 y la salida queda a
  176.4 o 192 kHz) y `precision` (`f64`, o `f32` en las etapas B y C). El texto termina en
  «· modo M · P». En el modo ligero, `frecuencia_salida`, `frames_total`, `retardo_frames` y
  `retardo_exacto` van en frames de 176.4 / 192 kHz.
- **Foto (`nativeEstado`) e informe (`nativeInforme`)**: sección `dsd` de la pista que se oye, en
  cualquier momento de la sesión. En los demás formatos es `null` en la foto y no aparece en el
  informe (el esquema sigue en 5 porque es un campo opcional nuevo):
  `tasa`, `frecuencia_dsd`, `frecuencia_salida`, `modo`, `precision`,
  `factor_tiempo_real_promedio` y `factor_tiempo_real_min` (veces tiempo real del decodificador,
  conversión DSD → PCM incluida), `subdesbordamientos_motor` y `subdesbordamientos_backend`
  (null si AAudio no los da). El ritmo y los subdesbordamientos son solo de esa pista, también con
  gapless: el ritmo cuenta lo decodificado de ella (el mínimo, por ventanas de 1 s de audio: null
  hasta el primer segundo) y los subdesbordamientos, desde que empieza a oírse. Los campos son
  contrato con la app: `pruebas/diagnostico/foto_dsd.json`.

## Hardware de la salida (0.25.0)

`salida.hardware` y `ultimo_sondeo.hardware` salen de `AAudioStream_getHardwareSampleRate`, `getHardwareFormat` y
`getHardwareChannelCount`, buscadas con `dlsym` (Android 14 en adelante; antes, null). Se añaden campos: `version_esquema` no cambia.

Desde 0.26.0 `ruta_salida.hardware` repite el del flujo que suena (foto y foto ligera).

### Compararlo con `dumpsys media.audio_flinger`

Con una canción sonando, la pantalla encendida y el panel de diagnóstico abierto:

```bash
adb shell 'P=$(pidof com.project.nepantla); echo "pid $P"; dumpsys media.audio_flinger | grep -E "^Output thread|^  (Standby|Sample rate|HAL format|Channel count|Haptic channel mask|Output devices|AudioStreamOut):| yes +$P |^ +$P +[0-9]+ +[0-9]+ +[0-9A-F]{8} "'
```

El hilo que cuenta es el que tiene debajo una línea con el pid de la app (`yes` = pista activa; con `MMAP_PLAYBACK`
la línea empieza por el pid). Los demás son otros mezcladores.

| Panel | `dumpsys`, en ese hilo |
|---|---|
| Frecuencia | `Sample rate` |
| Formato | `HAL format` (no `Processing format`, que es el interno del mezclador) |
| Canales | `Channel count`, más los de `Haptic channel mask` si aparece |

| `HAL format` | Panel |
|---|---|
| `AUDIO_FORMAT_PCM_16_BIT` (0x1) | `ENTERO_16` |
| `AUDIO_FORMAT_PCM_32_BIT` (0x3) | `ENTERO_32` |
| `AUDIO_FORMAT_PCM_8_24_BIT` (0x4) y `AUDIO_FORMAT_PCM_24_BIT_PACKED` (0x6) | `ENTERO_24_O_8_24` |
| `AUDIO_FORMAT_PCM_FLOAT` (0x5) | `FLOTANTE_32` |

El sondeo se cierra enseguida, así que no sale en `dumpsys`. Si su hardware no coincide con el del flujo que suena, búscalo
entre los otros hilos con el mismo `Output devices`: suele ser el que dice `DEEP_BUFFER` en `AudioStreamOut`, o el mezclador principal.

## Salida de audio (0.34.2)

- `salida_desconectada` es true con cualquier error de la salida, no solo si se desconectó: el flujo ya no suena y la app abre otra sesión.
- `BUFER_SALIDA_AGRANDADO` (`antes_frames`, `ahora_frames`): tras un `SUBDESBORDAMIENTO_SISTEMA`, el búfer de AAudio creció una ráfaga.
  `salida.latencia_estimada_ms` cambia con él.
- `SALIDA_REINTENTO` con `espera_ms` e `intento`: Android no abrió ningún formato y se espera antes de volver a probar.
- `REMUESTREO_PROBABLE_ANDROID` lleva `leido_del_flujo`: true si `mezclador_hz` es la frecuencia del hardware del flujo que suena; false, la del sondeo.

## AudioTrack (0.34.6)

- `cadena.cambios` (0.38.0): lista con lo que cambia la canción antes de llegar al DAC; vacía = llega intacta, null = no se sabe. Las claves, en `docs/CONTRATO_INTERFAZ.md`.
- `backend` y `backend_salida` pueden decir `AUDIOTRACK`. `cadena.backend` y `cadena.mezclador_hz` son null si no hay salida abierta.
- `AUDIOTRACK_NO_ABRIO` (`frecuencia`, `error`, `mensaje`): se eligió AudioTrack y no abrió; la sesión sale por AAudio. Con el error
  `AUDIOTRACK_FALLO_RECIENTE` no se intentó, porque falló sonando hace menos de 30 s.
- Con AudioTrack, `salida.hardware` y `salida.mmap` son null: no los dice. `frames_por_rafaga` es lo que Core escribe de una vez (20 ms).
- `metricas.backend.subdesbordamientos` sale entonces de `AudioTrack.getUnderrunCount`.

## Foto en pausa y al terminar (25 dic 2026)

- `metricas.bufer.ocupado_frames`, `libre_frames`, `ocupacion_porcentaje` y `audio_ms` de la foto son lo que falta por oír en ese momento, también entre dos
  escrituras. Antes eran los de la última escritura, y casi siempre decían 100 %. Con la sesión terminada son 0; cuánto se quedó sin sonar lo dice
  `cierre.frames_pendientes_al_final`. En el informe no cambian.
- `tiempo_sesion_ms` se detiene cuando la sesión termina.
- `decodificacion.factor_tiempo_real_ventana` es el de la última ventana de 1 s decodificada: en pausa o terminada no cambia, y no es de ahora.

## Otras marcas (0.34.4)

- `salida.mmap`: true si el flujo va por MMAP, casi directo al hardware; false si pasa por AudioFlinger; null si este Android no lo dice.
- `ultimo_sondeo.modo_rendimiento` es ahora `BAJA_LATENCIA`, como lo que suena; `NINGUNO` si Android la rechazó.
- `FRECUENCIA_VIEJA` (informe de reproducción): la salida que suena va a otra frecuencia que la del plan, y se vuelve a sondear.
