# Contrato con la interfaz (motor 0.15.0)

Qué puede observar la interfaz del motor y cómo. La interfaz **solo** habla con el
reproductor por la API estándar de Media3 (`MediaController` / `Player`); no lee el motor de
Rust ni `ReproductorNepantla` directamente. Cada bloque de 0.15.0 agrega aquí su sección.

---

## #1 · Estado de reproducción: `Player.STATE_BUFFERING`

**Dónde se observa:** `Player.getPlaybackState()` y `Player.Listener.onPlaybackStateChanged()`.

| Estado | Cuándo |
|---|---|
| `STATE_IDLE` | No hay cola, o la cola no está preparada (tras `stop()`). |
| `STATE_BUFFERING` | No hay audio listo todavía (ver abajo). |
| `STATE_READY` | Hay audio listo: sonando, en pausa, o cola restaurada sin sesión del motor. |
| `STATE_ENDED` | La cola terminó. |

**`STATE_BUFFERING` ocurre en estos casos:**

1. **Al empezar una canción** (incluida la siguiente cuando no pudo encadenarse sin cortes):
   desde que se pide hasta que el motor llena el búfer inicial (≈0.5 s).
2. **Al saltar** (`seekToNext`, `seekToPrevious`, `seekTo(índice, …)`): igual que al empezar.
3. **Al hacer seek** dentro de la canción (`seekTo(posición)`): hasta que el motor confirma la
   posición nueva (tolerancia 400 ms, máximo 3 s) y rellena el búfer ahí.

Mientras el motor está en cualquiera de `INICIALIZANDO`, `LEYENDO`, `DECODIFICANDO`,
`PROCESANDO`, `LLENANDO_BUFER` o `INICIANDO_SALIDA` también se reporta `BUFFERING`.

**Qué NO cambia el estado:** pausar/reanudar, cambio gapless automático entre canciones
(el motor encadena sin cerrar la salida), repetición, aleatorio, errores de pista (se salta o
se reabre como antes) y el vaciado final del búfer (`VACIANDO`), que sigue siendo `READY`.

**Consecuencias para la interfaz:**

- Con `BUFFERING`, `isPlaying` es `false` aunque `playWhenReady` sea `true`. Para el icono y el
  alternar play/pausa se usa `sonandoOCargando(isPlaying, playWhenReady, playbackState)`
  (`ReproductorNepantla.kt`): muestra «pausa» mientras carga si el usuario ya pidió reproducir.
- Mientras otra app tiene el audio un momento (una llamada), `playWhenReady` sigue en `true`, `isPlaying` es `false` y
  `playbackSuppressionReason` es `TRANSIENT_AUDIO_FOCUS_LOSS` (0.14.3). El botón muestra «reproducir», y la música vuelve sola. Antes se veía como una
  pausa, y Media3 quitaba el servicio de primer plano a los 10 minutos.
- La posición no avanza durante `BUFFERING` (no se extrapola); durante un seek se muestra la
  posición pedida.
- La carga es breve (decenas o pocos cientos de ms): conviene no mostrar un indicador de
  carga antes de ~300 ms de `BUFFERING` continuo.
- `DiagnosticoReproduccion` registra `CARGANDO` en cada entrada a `BUFFERING`.

**Implementación:** `estadoReproduccion(...)` (función pura, probada en
`EstadoBufferingTest`) decide el estado a partir de: sesión del motor arrancando, último estado
del pipeline reportado por el sondeo y búsqueda pendiente. No se modificó el motor de Rust.

---

## #2 · Remuestreador elegido: SoXR, Rubato FFT o Rubato Sinc

Hasta 0.14.0 el reproductor (ruta AAudio con plan de salida) convertía **siempre** con SoXR,
pidiera lo que pidiera la app. Desde 0.15.0 #2 el plan respeta el remuestreador elegido.
**Predeterminado: SoXR muy alta, fase lineal** (nada cambia mientras no se elija otro).

### Funciones (Kotlin)

| Qué | Dónde | Notas |
|---|---|---|
| Leer lo elegido | `AjustesAudio.remuestreo` (`MotorNepantla.ConfigRemuestreo`, estado de Compose) | `tipo`: `SOXR`, `RUBATO_FFT`, `RUBATO_SINC`; `calidad`, `fase`, `empinado` solo valen con SoXR |
| Cambiarlo | `AjustesAudio.cambiarRemuestreo(config)` | Se guarda en `nepantla_ajustes`. Aplica desde la **siguiente canción que empiece una sesión** (tocar otra, saltar, seek a otra pista). La que suena y la siguiente encadenada sin cortes siguen con el de su sesión |
| Opciones para el selector | `REMUESTREADORES_REPRODUCTOR` (`PreferenciasMotor.kt`) | Los tres, en orden. `NINGUNO` no se ofrece: con plan no cabe |
| Normalizar lo guardado | `remuestreoParaElPlan(config)` | Rubato tal cual; SoXR sube a calidad alta o muy alta; `NINGUNO` → SoXR muy alta |
| Volver al predeterminado | `AjustesAudio.cambiarRemuestreo(REMUESTREO_PREDETERMINADO)` | |

En el motor el equivalente es `remuestreador_del_plan` (`sesion.rs`), con la misma regla.

**Fila temporal en Ajustes → Sonido → Remuestreo:** «Remuestreador (temporal, para pruebas)»
con tres botones. Con Rubato se ocultan Calidad, Fase y Filtro empinado (son de SoXR). Es solo
para probar: el diseño final lo hace la interfaz.

### Estado observable

No pasa por Media3. Se ve en la foto del motor (`MotorNepantla.estado()`, objeto `remuestreo`)
y en el informe de diagnóstico:

- `remuestreo.estado`: `ACTIVO` (convierte) · `NO_NECESARIO` (el archivo ya está a la
  frecuencia de la ruta) · `ERROR`.
- `remuestreo.solicitado.tipo` y `remuestreo.descripcion`: lo que usa la pista que suena.
- `remuestreo.motor`: `libsoxr 0.1.3 (cr64)` / `rubato 5.1.1 · FFT` / `rubato 5.1.1 · Sinc`.
- `remuestreo.retardo_frames`: retardo del filtro.
- Eventos: `REMUESTREO_ACTIVO` (dice cuál), `REMUESTREO_CONTINUO` (gapless con la misma
  frecuencia: el mismo remuestreador sigue), `REMUESTREO_VACIADO`, `TRAMO_PREVIO_USADO`.
- `RutaSalidaActual.texto` no cambia (es la ruta de salida, no el remuestreador).

### Comportamiento verificado (pruebas de cadena en la PC)

| Caso | SoXR | Rubato FFT | Rubato Sinc |
|---|---|---|---|
| Suena exactamente lo que da el remuestreador para la pista | Sí | Sí | Sí |
| Gapless con la misma frecuencia (`continuar_remuestreo`): continuo, sin clic | Sí | Sí | Sí |
| Gapless entre familias (44.1 → 88.2 kHz): tramo previo, vaciado, sin pérdidas ni duplicados | Sí | Sí | Sí |
| Seek sonando: exacto tras el fundido, sin clic | Sí | Sí | Sí |
| Salto en la frontera **entre familias** (seno 1 kHz; el seno salta 0.046) | 0.11 | 0.11 | **0.27** ⚠ |

⚠ **Caso conocido, sin arreglar (pendiente de aprobación):** entre pistas de distinta frecuencia
(p. ej. 44.1 kHz y luego 96 kHz, en gapless) la anterior termina como si siguiera silencio y la
nueva empieza desde silencio: hay un pequeño transitorio en la frontera con todos. Con Rubato
Sinc es unas 2.5 veces mayor que con SoXR o FFT (recorta los bordes en otro punto: el último
frame de la anterior cae y la nueva empieza más arriba). Puede oírse como un «tic» leve solo en
ese caso; con la misma frecuencia no ocurre.

### Nombres y descripciones propuestos (para aprobación)

| Clave | Nombre | Descripción corta | Descripción larga |
|---|---|---|---|
| `SOXR` | **Preciso** (SoXR) | El de siempre. Máxima fidelidad. | Convierte con la referencia de calidad del audio profesional. Es el predeterminado: si no sabes cuál elegir, déjalo así. |
| `RUBATO_FFT` | **Rápido** (Rubato FFT) | Igual de fiel, menos batería. | Hace la conversión en bloques con matemática rápida. Suena igual de limpio y usa menos procesador. |
| `RUBATO_SINC` | **Flexible** (Rubato Sinc) | Para pruebas; gasta más batería. | Puede ajustar la velocidad sobre la marcha; es la base para cambiar velocidad y tono en el futuro. Hoy no aporta nada al oído y usa más procesador. |

Tiempo de remuestreo medido en la PC (30 s de audio, `cargo test --release`; en el teléfono
será más lento, pero en la misma proporción):

| | SoXR muy alta | Rubato FFT | Rubato Sinc (256) |
|---|---|---|---|
| 44.1 → 48 kHz | 55 ms (546× tiempo real) | 23 ms (1317×) | 268 ms (112×) |
| 96 → 48 kHz | 17 ms (797×) | 13 ms (1029×) | 120 ms (115×) |

Título de la opción: **«Conversión de frecuencia»** · ayuda: *«Tu música y tu teléfono no
siempre usan la misma frecuencia. Nepantla la convierte antes de que suene.»*

---

## #3 · Los cambios de remuestreo se oyen al instante

Cambiar remuestreador, calidad, fase o filtro empinado de SoXR se aplica **a la canción que
suena**, sin esperar a la siguiente.

### Funciones

| Qué | Dónde | Notas |
|---|---|---|
| Cambiar la configuración | `AjustesAudio.cambiarRemuestreo(config)` | Igual que antes: la interfaz no hace nada más. Si `config` es igual a la actual no pasa nada |
| Aviso al reproductor | `AjustesAudio.alCambiarRemuestreo` | Lo registra `ReproductorNepantla`; la interfaz no lo toca |
| Reaplicar (general) | `ReproductorNepantla.reaplicarConfiguracion(motivo)` | Agrupa cambios seguidos: reabre **una vez, 300 ms después del último** (`REAPLICAR_ESPERA_MS`) |
| Motor | `MotorNepantla.cerrarParaReabrir(sesion)` y `reproducirUri(…, fundidoEntrada = true)` | Core: `Sesion::apagar_para_reabrir`, `Sesion::entrar_con_fundido` |

ReplayGain, margen y limitador siguen con su reinicio de antes (`reiniciarActual`, sin fundidos
ni agrupación); pasarlos a `reaplicarConfiguracion` es un cambio de una línea si se quiere.

### Qué pasa al reaplicar

1. Core apaga lo que suena con el **fundido de salida** de una búsqueda (8 ms), tira el resto
   del búfer y ya no vuelve a sonar nada en esa sesión. Devuelve la posición exacta (contando
   el fundido) y la pista que se oye.
2. La sesión se cierra; su flujo de AAudio queda estacionado.
3. La sesión nueva (configuración nueva) abre la misma canción en esa posición, **reutiliza el
   flujo de AAudio** si la frecuencia, formato y dispositivo no cambian (con plan, cambiar de
   remuestreador nunca cambia la frecuencia) y entra con el **fundido de entrada** (8 ms).
4. La canción precargada para gapless se pierde con la sesión vieja y se vuelve a pedir: se
   prepara con la configuración nueva.

| Situación | Resultado |
|---|---|
| Sonando | Fundido de salida → fundido de entrada en la misma posición. Media3 pasa por `STATE_BUFFERING` unos ms (ver #1) |
| En pausa | Se reabre en la misma posición y **sigue en pausa** (sin fundidos: nada suena). Al reanudar, suena exacto desde ahí |
| Arrancando (aún no sonaba) | Se vuelve a pedir la canción con la configuración nueva |
| Sin sesión (cola restaurada sin tocar play, fin de la cola, detenido) | Nada; la siguiente canción que empiece ya la usa |
| Llega un salto, búsqueda o stop mientras se reabre | Manda esa orden; la reapertura se descarta |
| Búsqueda aún sin confirmar | Se reabre en la posición pedida |
| Ya se oía la siguiente (gapless) y el sondeo no lo notaba | El índice avanza y se reabre la que se oye |

**No cambian:** la cola, el índice, `playWhenReady` ni la posición (la guardada sigue siendo la
misma canción y posición).

### Estado observable

- Media3: `STATE_BUFFERING` breve; `currentMediaItemIndex` y la posición no cambian.
- Diagnóstico de la app: `CONFIGURACION_REAPLICADA` (origen USUARIO) con `motivos`, `accion`
  (`REABRIR`, `VOLVER_A_PEDIR` o `NADA`), `posicion_ms`, `en_pausa` y el `remuestreo` nuevo.
- Motor: `SALIDA_APAGADA_PARA_REABRIR` (sesión vieja: posición, pista, si sonaba) y
  `ENTRADA_CON_FUNDIDO` (sesión nueva). La salida dice `reutilizado: true` cuando se reutilizó
  el flujo de AAudio.

### Verificado (pruebas de cadena en la PC)

- Sin clic en el punto de reinicio (SoXR → Rubato FFT, Rubato Sinc y SoXR alta): lo de antes y
  lo de después pegados no saltan más que el propio seno. Sin el fundido de entrada la prueba
  falla.
- Posición continua: lo que sonó en la sesión vieja cuadra al ms con donde empieza la nueva, y
  la nueva es exactamente la pista convertida desde ahí.
- En pausa: no suena nada, queda en pausa, al reanudar es exacto y sin fundido.
- Canción precargada: la nueva sesión la prepara con el remuestreador nuevo y el paso es gapless.
- Cambios rápidos: apagar antes de sonar o dos veces no espera ni falla; varias reaperturas
  seguidas terminan sonando con la última configuración.

**Fuera de este bloque:** el salto de Rubato Sinc en gapless entre frecuencias (#2) se
resuelve con el crossfade.

---

## #4 · Motor: salida float, procesado en 64 bits, niveles de Sinc

Sin pantalla. Prepara lo que mostrarán los modos de salida (#5 y #6).

### Formato de salida: el del mezclador de Android

Regla (`docs/Propuesta-ModosSalida-0.13.0.md`): Core entrega en el formato del mezclador. Desde 0.26.0 ese
formato se lee de cada salida (sección «Motor 0.26.0»); lo de abajo vale cuando Android no lo dice.

| Mezclador | Core entrega | Dither |
|---|---|---|
| 16 bits | Entero 16 (`AAUDIO_FORMAT_PCM_I16`) | TPDF (salvo archivo de 16 bits sin procesar: exacto) |
| Float o 32 bits, o sin perfil medido | **Float 32** (`AAUDIO_FORMAT_PCM_FLOAT`) | No |

Android no publica el formato de su mezclador. Lo decide `ReglaSalida.mezcladorDe16Bits(modelo,
rom)` con lo **medido con la Sonda**:

- **LG G8 con LineageOS** (`Build.MODEL` empieza por `LM-G820` y `Build.DISPLAY` contiene
  `lineage`): mezclador de 16 bits → **entero 16 con dither**. Es el único caso especial.
- **Todos los demás** (Moto Edge 60 Fusion incluido, mezclador de 32 bits): **float 32**. El G8
  con otra ROM no se midió y sigue esta regla.

Antes de 0.15.0 la salida era siempre entero de 32. El plan nuevo lleva `bits_16` y `flotante`;
un plan sin `flotante` (app anterior) sigue en entero de 32.

**Para la interfaz:**
- `ReglaSalida.Plan.formato`: «Float 32», «Entero 16 con dither TPDF» o «Entero 32» (lo pedido).
- Lo que **AAudio aceptó**: `ruta_salida.formato` de la foto del motor (`FLOTANTE_32`,
  `ENTERO_16`, `ENTERO_32`). Si AAudio no acepta el formato pedido, la sesión falla con
  `FORMATO_SALIDA_NO_ACEPTADO` (no hay vuelta atrás silenciosa).
- Lo que hace **el mezclador** con eso (16 o 32 bits) **no se puede verificar** sin Shizuku o root:
  es «detectado» (perfil de la Sonda), nunca «medido».
- `bit_perfecta` (informe) ahora también exige que el formato guarde exactas las muestras del
  archivo: float 32 guarda enteros de hasta 24 bits y float 32; **un archivo de enteros de 32 bits
  ya no es bit-perfect con salida float** (`exacta_en_formato`).

### Procesado interno a 64 bits: dónde sí y dónde no

Revisado en el código antes de que la interfaz lo afirme:

| Etapa | Precisión |
|---|---|
| Decodificación → PCM interno | f64. Enteros de 8–32 bits y float 32 pasan **exactos** |
| Códecs con pérdida (MP3, AAC, Vorbis, Opus) | ⚠ el códec entrega **float 32** (Symphonia, libopus); de ahí a f64 es exacto. La fuente tiene 24 bits de mantisa |
| ReplayGain, margen, downmix, mono → estéreo | f64 |
| DSD → PCM (FIR de diezmado) | f64 |
| Ecualizador (biquads, rampas, fundidos, preamp adaptativo) | f64 |
| Rubato FFT y Rubato Sinc | f64 (`Resampler<f64>`) |
| SoXR, todas las calidades | f64 (motor `cr64`). Hasta la 0.31.0, de Alta para abajo era f32 (`cr32`) |
| Limitador suave | f64 |
| Búfer hacia la salida | f64 (desde la 0.32.0) |
| Fundidos del callback, dither y conversión al formato de salida | f64, y una sola conversión, al entregar |

Conclusión: desde la 0.32.0, «Procesado interno a 64 bits» es cierto siempre, salvo en DSD con «Ahorro» encendido.

### ReplayGain, margen y limitador al instante

Pasan por `reaplicarConfiguracion()` (#3): se oyen ya en la canción que suena, con fundidos, y
cambios seguidos (arrastrar el control del margen) reabren una sola vez. Motivo en el
diagnóstico: `AJUSTE_GANANCIA`.

`AjustesAudio.modoRg`: `AUTOMATICO` (de fábrica), `ALBUM`, `PISTA` o `APAGADO`. Automático se resuelve en la app
para cada canción (`modoAutomatico`): a Core solo le llegan los otros tres.

### Rubato Sinc: los mismos niveles que SoXR

| Nivel | Interpolación | Puntos | Peor caso medido (15 kHz, 44.1 → 48) | Comparable a |
|---|---|---|---|---|
| Alta | cuadrática | 256 | 139.5 dB | SoXR Alta: 147 dB |
| Muy alta (predeterminado) | cúbica | 256 | 183.6 dB | SoXR Muy alta: 189 dB |

- 256 puntos siempre (Automático y Manual). **512 solo en Avanzado** (#6).
- Por qué el nivel no cambia la longitud: con 128 puntos el filtro ya cae 0.9 dB a 20 kHz y el
  alias de 25 kHz (96 → 48 kHz) queda en −64 dB; con 256 es plano hasta 20 kHz y −104 dB; con 512,
  −172 dB. La longitud es la pendiente del filtro; la interpolación, la precisión.
- `ConfigRemuestreo.calidad` vale para SoXR y para Sinc; `remuestreoParaElPlan` lo deja en Alta o
  Muy alta y fija 256 puntos. El motor acepta `{"tipo":"RUBATO_SINC","longitud":256,"calidad":"ALTA"}`;
  sin `calidad`, Muy alta (lo de antes).
- Rubato FFT no tiene niveles (un solo ajuste, ~196 dB a 1 kHz).

---

## #4.1 · Respaldo de formato y la siguiente que no llega a tiempo

### Si Android rechaza el formato

Core ya no falla si AAudio no abre el formato del plan: prueba la cadena **float → entero 32 →
entero 16** (cada uno en FAST y sin FAST) y **solo falla si ninguno abre** (`FLUJO_NO_ABIERTO`
o `FORMATO_SALIDA_NO_ACEPTADO`, como antes).

| Pedido | Se intenta |
|---|---|
| Float 32 | float → entero 32 → entero 16 |
| Entero 32 | entero 32 → entero 16 |
| Entero 16 (G8) | entero 16 |

- Evento **`FORMATO_SALIDA_DEGRADADO`** (advertencia, módulo Salida) con `pedido`, `entregado` y
  `rechazos` (formato, código y mensaje de cada uno que no abrió).
- La pista se reconfigura antes de escribir nada: cuantización, dither (con 16 bits),
  «bit-perfect» y el último paso de su lista de conversiones dicen el formato real.
- Las pistas siguientes de la misma sesión ya usan el de respaldo (gapless intacto). Cada sesión
  nueva vuelve a intentar el del plan; en un teléfono que rechazara float, eso cuesta un intento
  fallido al empezar cada canción y que el flujo estacionado no se reutilice (en la práctica
  AAudio acepta float desde Android 8; es una red de seguridad).
- Para el panel (#5): **lo entregado** es `ruta_salida.formato` (lo que AAudio aceptó), no el
  plan. Si difiere del plan, mostrar el aviso.

### La siguiente canción que no llega a tiempo

Tiempo de preparar la siguiente (abrir, decodificar y remuestrear su primer tramo de 1.5 s),
**release en la PC** (tabla `tabla_preparacion`, también en el resumen de cada CI):

| Remuestreador | 44.1 kHz | 96 kHz |
|---|---|---|
| SoXR Muy alta | 3 ms | 3 ms |
| SoXR Alta | 2 ms | 2 ms |
| Rubato FFT | 1 ms | 2 ms |
| Rubato Sinc Alta | 13 ms | 12 ms |
| Rubato Sinc Muy alta | 15 ms | 15 ms |
| Rubato Sinc 512 | 28 ms | 28 ms |

(WAV; FLAC o APE suman su decodificación.) **En el teléfono** el dato real está en cada
transición: evento `PREPARACION_PISTA_COMPLETADA`, campo `ms_preparacion`.

Qué pasa si no llega a tiempo (prueba `si_la_siguiente_no_llega_a_tiempo_hay_un_hueco_y_nada_se_pierde`):

1. La actual suena completa.
2. Con el búfer casi vacío (¼ de su capacidad o la mitad del objetivo), la cola de su
   remuestreador se entrega ya (`REMUESTREO_VACIADO`): esa frontera deja de ser continua.
3. Si el búfer se vacía antes de que llegue, hay un **hueco de silencio**, contado como corte
   (`subdesbordamientos_motor`).
4. Cuando llega, suena completa en la misma salida. No se pierde ni se repite ninguna muestra.
5. Si tarda más de 10 s: `TRANSICION_FALLIDA`, la sesión termina y la app abre la siguiente
   en una sesión nueva (sin gapless).

Además del tiempo de preparación, la app pide la siguiente cuando ve la sesión viva (primer
sondeo, ~250 ms después de empezar). Con canciones de menos de ~1 s puede haber hueco con
cualquier remuestreador. Desde ~2 s no debería haberlo ni con Sinc de 512 puntos (estimado:
supone el teléfono hasta ~5 veces más lento que la PC; confirmar con `ms_preparacion`).

---

## #4.2 · Botón «Avanzado» de Ajustes habilitado (temporal)

El selector «Simple · Avanzado» de la pantalla principal de Ajustes ya funciona y se guarda
(`AjustesAudio.ajustesAvanzados`, `cambiarAjustesAvanzados(valor)`; preferencia
`ajustes_avanzados`). Es **temporal**: lo reemplazan los modos Automático / Manual / Avanzado
de #5 y #6. No es `AjustesAudio.modoAvanzado` (ese decide la píldora del reproductor).

Qué muestra hoy, en Sonido → Remuestreo:

| | Simple | Avanzado |
|---|---|---|
| Remuestreador (SoXR, Rubato FFT, Rubato Sinc) | Sí | Sí |
| Calidad Alta / Muy alta | SoXR y **Rubato Sinc** | SoXR y Rubato Sinc |
| Fase y filtro empinado | SoXR | SoXR |
| **Longitud del filtro de Sinc** (64, 128, 256, 512) | No (256) | **Sí** |

- La longitud elegida se guarda (`remuestreo_longitud_sinc`); `remuestreoParaElPlan(config,
  avanzado)` solo la respeta en Avanzado. Al volver a Simple, Sinc vuelve a 256 puntos y se
  reaplica en la canción que suena.
- Todo cambio se aplica al instante (`reaplicarConfiguracion`, #3).

---

## #5 · Modos de salida y pestaña «Audio»

Desde la interfaz 0.29.0 está en la pestaña **Sonido** (`PantallaSonido.kt` y `PaginasDeSonido.kt`). El
remuestreo sale de Ajustes → Sonido y la fila temporal de #2 desaparece.

### Modo de salida

`AjustesAudio.modoAudio` (`ModoAudio`: `AUTOMATICO`, `MANUAL`, `AVANZADO`), cambio con
`AjustesAudio.cambiarModoAudio(modo)`; preferencia `modo_audio`. **Predeterminado: Automático.**
(Quien había activado la vista Avanzado temporal de #4.2 entra en Avanzado.)

| Modo | Remuestreo que usa el motor (`remuestreoDelModo`) | Qué se elige |
|---|---|---|
| Automático | SoXR Muy alta, fase lineal (`REMUESTREO_PREDETERMINADO`) | Nada |
| Manual | El elegido: SoXR, Rubato FFT o Rubato Sinc, nivel Alto o Muy alto. Fase lineal, sin filtro empinado, Sinc a 256 puntos | Remuestreador y nivel |
| Avanzado | Todo lo elegido (fase, filtro empinado, Sinc 64–512) | Lo de Manual + lo de #6 |

- Lo elegido (`AjustesAudio.remuestreoElegido`, `cambiarRemuestreo(config)`) se conserva al
  pasar a Automático; `AjustesAudio.remuestreo` es lo que usa el motor.
- Todo cambio de modo o de elección que cambie lo que usa el motor se oye ya
  (`reaplicarConfiguracion`, #3). Cambiar algo en Automático no cambia nada de lo que suena.
- El selector **«Simple · Avanzado»** de la pantalla principal de Ajustes queda como atajo:
  Avanzado = modo Avanzado; Simple desde Avanzado = Manual.
- Los niveles Preciso / Natural / Ligero **no** están (esperan las pruebas de batería).

### Cambio de nombre: `modoAvanzado` → `pildoraMuestraRuta`

`AjustesAudio.modoAvanzado` chocaba con el modo Avanzado. Ahora es
**`AjustesAudio.pildoraMuestraRuta`** (y `cambiarPildoraMuestraRuta(valor)`): la píldora del
reproductor muestra la ruta de salida en vez del formato del archivo. Misma preferencia
(`audioAvanzado`), así que no se pierde lo guardado. En Ajustes → Salidas la fila se llama «Ruta
de salida en el reproductor».

### BitPerfect (motor 0.38.0, interfaz 0.13.0)

- `UsbDac.encenderBitPerfect(context)` (suspendida) y `UsbDac.apagarBitPerfect()`, en el hilo principal. Encenderlo entra al USB exclusivo; si no se puede, se queda apagado y `UsbDac.aviso` dice por qué.
- `UsbDac.encenderXMixed(context)` (0.14.0, suspendida): BitperfectXMixed, directo al DAC con todos los ajustes. Está encendido si `UsbDac.exclusivo != null` y `AjustesAudio.bitPerfect` es false; se apaga
  con `UsbDac.apagarDirecto()`. `estadoXMixed(cadena, dac)` afirma que solo lo procesa Nepantla únicamente si `cadena.backend` es `USB_EXCLUSIVO`.
- `AjustesAudio.bitPerfect`: encendido, no rigen el ecualizador (ni el de cada canción), el volumen parejo (`modoRgVigente`), el crossfade, el crossfeed, la velocidad ni el tono. **Los
  ajustes guardados no se tocan**, así que al apagarlo, o si la app se cierra, siguen como estaban. Empieza apagado, y se apaga si se va el DAC.
- Velocidad y tono (app 0.26.0): rige el de la canción (`Colecciones.tempos`), si no el de su lista (`sonidoDeLista.tempo`), si no el general (`tempoPedido`); `tempoElegido` ya lo resuelve.
  `cancionConTempo` es la que suena si manda el suyo, y entonces `cambiarTempo` guarda en ella. `recordarTempo(id, si)` lo enciende o lo quita. Dos canciones con distinto tempo no se encadenan sin cortes.
- `AjustesAudio.recordarDirecto` (app 0.14.0; `cambiarRecordarDirecto`): al abrir, `UsbDac.volverAlDirecto` vuelve al modo que quedó encendido. Se apaga a mano con `UsbDac.apagarBitPerfect()` o `apagarDirecto()`, no con `salir()`.
- `UsbDac.pideMaximo` (0.33.0): nombre del DAC que no deja mover su volumen, mientras BitPerfect espera la respuesta; null = nada que preguntar. Se contesta con `UsbDac.responderMaximo(si)`, y se recuerda por
  modelo (`AjustesAudio.dacsAlMaximo`). Mientras, va por BitperfectXMixed. Con `UsbDac.volumenFijo`, el volumen de la sesión se queda en 100 y las teclas no lo mueven.
- `AjustesAudio.soltarAlPausar` (0.34.0; `cambiarSoltarAlPausar`): encendido de fábrica. Apagado, el DAC se queda con Nepantla en pausa, y Android toca un silencio para no interrumpir (0.34.1). Al volver de otra app, el reproductor puede estar en «reproduciendo» hasta 5 s sin avanzar: espera a Android. Al pausar, si la salida necesita ese silencio aunque se suelte (`UsbDac.tardaEnSoltarse`), el reproductor muestra un aviso breve (0.35.0).
- `UsbDac.bitsDelArchivo` (0.33.0): experimento de Depuración, con `fijarBitsDelArchivo`. No se guarda.
- `UsbDac.porDevolver` (0.19.1): la app se cerró con el DAC tomado. `UsbDac.devolver(context)` se lo devuelve a Android como estaba.
- La burbuja del reproductor (0.17.1): `textoPildora(info)`. «EarPods · 24-bit · 48 kHz», sin el formato del archivo. Directo al DAC, solo el nombre del modo (0.37.0), y `modoEnPildora()` da su color: «BitPerfect» solo si
  `cadena.cambios` está vacía, o «BitperfectXMixed». Con BitPerfect encendido, una
  que no llega intacta dice «BitperfectXMixed» (0.37.0).
- `cadena.cambios` (`CadenaCore.cambios`): todo lo que cambia la canción que suena antes de llegar al DAC. `[]` = llega intacta; null = no se sabe. Claves: `REMUESTREO`, `FORMATO` (no cabe exacta
  en los bits de la salida), `VOLUMEN_PAREJO`, `CANALES`, `ECUALIZADOR`, `CROSSFEED`, `EFECTOS`, `MEZCLA`, `VELOCIDAD_Y_TONO`, `ANDROID` (no va directo por USB), `VOLUMEN` (lo baja Nepantla y no el DAC)
  y `MUESTRAS` (0.44.0: lo entregado no salió igual al archivo; sería una falla nuestra).
- `cadena.comprobado` (0.44.0; `CadenaCore.comprobado`): `{iguales, distintas, paquetes_perdidos}` de la canción que suena, en muestras, o null si no se comprueba. La app lo guarda en segundos.
- `AjustesAudio.seguirSiNoCabe` (app 0.32.0, encendido de fábrica): una que el DAC no acepta sigue, convertida, y se avisa. Apagado, el motor termina con `DAC_NO_ACEPTA` y el reproductor se pausa en ella.
- `AjustesAudio.frecuenciaXMixed` (app 0.32.0; null = la de cada canción): la misma para todas en BitperfectXMixed, si está en `UsbDac.frecuencias()`.
- `AjustesAudio.topeVolumen` (app 0.32.0): de 100 (de fábrica) a 120, solo directo al DAC. El volumen va de 0 a `UsbDac.pasosMaximos()`, que es el `maxVolume` de la sesión: 30 pasos hasta 100, y luego
  uno por cada 2 puntos (0.6 dB). `UsbDac.maximoDb`: lo más que da el volumen del DAC.
- El plan de salida lleva en BitPerfect `modos_dac` (`[[bits, hz], …]`) y `detener_si_no_cabe`.
- `estadoBitPerfect(cadena, dac)` lo pone en palabras. Es lo que Core entrega: que el DAC no le haga nada después no se puede saber.

### La cadena real: `RutaSalidaActual.cadena`

El motor manda en cada sondeo el objeto **`cadena`** (`Sesion::cadena`, también en la foto
completa), y la app lo deja en `RutaSalidaActual.cadena` (`CadenaCore`, estado de Compose):

| Campo | Qué es |
|---|---|
| `proceso_bits` | 64 (todo el procesado de Core es f64) |
| `remuestreo.estado`, `solicitado`, `motor`, `entrada_hz`, `salida_hz` | El remuestreo de la pista que suena |
| `remuestreo.bits` | **64** (32 solo si libsoxr dijera otra cosa que `cr64`); null si no remuestrea |
| `fuente.formato_muestra`, `fuente.codec_float32` | Formato del archivo; `codec_float32` = códec con pérdida (llega en float 32) |
| `formato_pedido`, `formato_entregado`, `frecuencia_entregada` | Lo que pidió el plan y lo que **aceptó Android** (difieren con el respaldo de #4.1) |

**Resumen** (`textoResumenCadena(modo, cadena)`): cada parte sale de la cadena; si el motor no
dice algo, esa parte no aparece.

- Automático con SoXR Muy alta, float a 48 kHz: «Procesado interno a 64 bits · Ajustado al
  dispositivo · Entregando: 32 float, 48 kHz · Remuestrado por SoXR automático Muy alto».
- Con MP3/AAC/Opus se agrega «Fuente en float 32 (códec con pérdida)».
- Sin remuestreo: «Sin remuestrear (ya está a 48 kHz)».

### Panel «Nepantla Core» → «Salida de audio»

`panelSalida(cadena, mezcladorHz, mezclador16, dispositivo)` → filas (Formato, Frecuencia, Por) y
avisos. Izquierda: lo que entrega Core (lo aceptó AAudio: verificado). Derecha: lo que reporta
Android.

| Dato de la derecha | Fuente | Marca |
|---|---|---|
| Frecuencia del mezclador | Propiedad y sondeo AAudio (detector) | **detectado** |
| Formato del mezclador | Leído del hardware (Android 14, 0.26.0) o con perfil medido (G8 con LineageOS: 16 bits) | **detectado**; si no: «No se puede leer sin Shizuku o root» |
| Dispositivo | `AudioDeviceInfo` (detector) | — |

Avisos: frecuencia distinta («44.1 kHz → 48 kHz: Android reconvierte la frecuencia»), float o 32
hacia un mezclador de 16 bits («Android reduce los bits sin el dither de Core») y formato
degradado («Android no aceptó 32 float: Core entrega 32 bits»).

---

## #6 · Modo Avanzado: bits, frecuencia, salida y remuestreador completo

Los bits, la frecuencia y la salida se ven y valen en todos los modos desde la app 0.30.0 (fila «Bits y
frecuencia» de Sonido). El remuestreador completo solo se ve con «Opciones avanzadas». Todo cambio se oye ya (`reaplicarConfiguracion`, motivo
`AJUSTE_SALIDA` o `AJUSTE_REMUESTREO`).

### Bits del motor — `AjustesAudio.bitsSalida` (`BitsSalida`), `cambiarBitsSalida`

| Opción | Qué entrega Core | Estado |
|---|---|---|
| Automático | El de la salida: 16 con dither si trabaja a 16, float en las demás (0.26.0) | ✓ |
| Seguir pista | Enteros ≤ 16 bits → entero 16 (exacto sin procesar); 24 y 32 → entero 32; float, DSD, MP3/AAC/Opus → float. Si cambia entre canciones, la salida se reabre (sin gapless) | ✓ |
| 16 bits | Entero 16 con dither TPDF y noise shaping (0.32.0) | ✓ |
| 24 bits | `bits_24` | Entero de 24 en 3 bytes (`PCM_I24_PACKED`), con dither si se procesa (0.32.0). Android 12 en adelante; si no abre: 32, float, 16 (0.24.0) |
| 32 bits | Entero 32 | ✓ |
| 32 float | Float 32, sin dither | ✓ |

Con los respaldos de #4.1 si Android no abre el formato.

### Frecuencia de muestreo — `AjustesAudio.frecuenciaSalida`, `cambiarFrecuenciaSalida(hz)`

`FRECUENCIA_AUTOMATICA` (0: la del mezclador), `FRECUENCIA_PISTA` (−1) o fija:
**44.1, 48, 88.2, 96, 176.4, 192, 352.8, 384 kHz** (`FRECUENCIAS_AVANZADO`: todas las que SoXR y
Rubato convierten).

- **Fija**: Core convierte cada canción a esa frecuencia (gapless entre canciones).
- **Seguir pista**: sin remuestreo de Core; si cambia entre canciones, la salida se reabre (sin
  gapless). Remuestreador «Desactivado» obliga a esto.
- **Si Android no abre la frecuencia pedida**: Core usa la del mezclador (vuelve a configurar la
  pista y la convierte), evento **`FRECUENCIA_SALIDA_DEGRADADA`** (`pedida`, `entregada`, error),
  y las canciones siguientes a esa frecuencia ya van ahí sin reintentar. El panel avisa: «Android
  no abrió 384 kHz: Core entrega a 48 kHz, la del mezclador».
- Si Android la abre pero su mezclador va a otra, el panel avisa (#5): «96 kHz → 48 kHz: Android
  reconvierte la frecuencia (detectado)».

### Salida — `AjustesAudio.backendSalida`, `cambiarBackendSalida(b)`

| Opción | Estado |
|---|---|
| AAudio | ✓ la de siempre, y la que viene puesta |
| AudioTrack | ✓ desde la 0.34.6. Vale en todos los modos, y «Restablecer a automático» vuelve a AAudio |

Al cambiarla, la canción que suena se reabre en la misma posición. Si AudioTrack no abre, el motor sale por AAudio: por dónde sale de
verdad lo dice `cadena.backend` (`AAUDIO_NATIVO`, `AUDIOTRACK`, `USB_EXCLUSIVO` desde la 0.37.1, o null), y `cadena.mezclador_hz`, a qué va el mezclador que le tocó.

### Remuestreador

`REMUESTREADORES_AVANZADO`: SoXR, Rubato FFT, Rubato Sinc y **Desactivado** (`NINGUNO`).

- SoXR: **todas sus calidades** (Rápida, Baja, Media, Alta, Muy alta; solo Muy alta es de 64
  bits por dentro, el resumen lo dice), fase (lineal, intermedia, mínima) y filtro empinado.
- Rubato Sinc: nivel Alto o Muy alto y longitud 64, 128, 256 o 512.
- Desactivado: la salida sigue la frecuencia de la canción.
- El motor ya no sube las calidades bajas de SoXR a Muy alta con plan: lo limita la app en
  Automático y Manual (`remuestreoParaElPlan`).

### Motor

- Plan (`PlanSalida`): `frecuencia_fija`, `frecuencia_pista`, `bits_pista`, `bits_24` (además de `bits_16`
  y `flotante`). `destino_para(frecuencia, mezclador)` y `formato_para(formato_muestra)`.
- La salida se reabre entre canciones si cambia la frecuencia **o el formato**.
- `cadena` lleva además `frecuencia_pedida` y el `formato_pedido` de cada pista.

Preferencias: `bits_salida`, `frecuencia_salida`.

---

# Motor 0.16.0 — Ecualizador (lógica, sin pantalla nueva)

## 0.30.0 · Por dónde va un audiolibro, y sus marcas

`LibrosEnCurso` (hilo principal). `puntos` y `marcas` son estado de Compose, por id de archivo.

- El servicio apunta cada 10 s mientras suena, y al pausar, al mover la barra y al cambiar de archivo (`ApuntadorDeLibros`). Solo los
  archivos que son audiolibros en este teléfono; controlando otro, no.
- `avanceDe(pistas, puntos)`: en qué parte y en qué momento sigue un libro, y cuánto falta. null = no se ha empezado.
- `acciones.reproducir(lista, i)` ya empieza un audiolibro donde se quedó; `reproducir(lista, i, 0L)`, desde el principio.

## 0.16.0 #1 · Perfiles paramétricos y perfiles con nombre

Lógica de la app (`PerfilEq.kt`, `AlmacenEq.kt`). El motor no cambia: sigue recibiendo el
perfil v1 (`motor/ECUALIZADOR.md`) por `AjustesAudio.cambiarEcualizador(texto)`.

### Modelo — `PerfilEq`

| Campo | Qué es |
|---|---|
| `activo` | Encendido o no |
| `modo` | `ModoEq.GRAFICO` o `ModoEq.PARAMETRICO` (solo suena la sección del modo; la otra se conserva) |
| `preampAutomatico`, `preampDb` | Automático, o manual de −24 a +12 dB |
| `graficoDb` | 10 ganancias, ±12 dB (centros `CENTROS_GRAFICO_EQ`) |
| `bandas` | Hasta 16 `BandaEq` |

`BandaEq`: `tipo` (`TipoFiltroEq`), `frecuenciaHz` (20–20 000), `q` (0.1–10; notch hasta 30;
0.7071 si falta), `pendiente` (solo shelves, 0.1–1.0), `gananciaDb` (±15; solo pico y shelves),
`activa`.

`TipoFiltroEq` (8): `PICO`, `SHELF_BAJO`, `SHELF_ALTO`, `PASO_BAJO`, `PASO_ALTO`, `PASO_BANDA`,
`NOTCH`, `PASO_TODO`, con `nombre` para mostrar, `codigoApo`, `usaGanancia`, `esShelf`, `qMax`.

- `perfil.aJson(nombre?)` → texto v1 para Core (el `nombre` viaja como dato extra).
- `PerfilEq.desdeJson(texto)` → `ResultadoEq<PerfilEq>`.

### Validación — igual que el motor

`validarPerfilEq(perfil)` → **todos** los errores (`ErrorEq(codigo, mensaje, banda, campo)`), con
los mismos códigos y rangos que `ecualizador::leer_perfil` (que se detiene en el primero):
`JSON_INVALIDO`, `SIN_VERSION`, `VERSION_DESCONOCIDA`, `PERFIL_INVALIDO`, `FALTA_SECCION`,
`BANDAS_NO_ADMITIDAS`, `DEMASIADAS_BANDAS`, `FUERA_DE_RANGO`. `banda` y `campo` dicen dónde
marcarlo. Como en Core: solo se revisan los rangos de la sección del modo; las bandas inactivas
también se revisan; la ganancia de los tipos sin ganancia se ignora.

Los dos lados prueban los mismos archivos: `motor/pruebas/ecualizador/perfiles/` (`valido_*`,
`error_<CODIGO>_*`; 27 casos).

### Edición — `EditorEq`

Cada operación devuelve `ResultadoEq` con el perfil nuevo **o** sus errores (nunca a medias):

| Función | Notas |
|---|---|
| `agregarBanda(p, banda = BANDA_NUEVA)` | Pico de 1 kHz, Q 1, 0 dB; `DEMASIADAS_BANDAS` con 16 |
| `quitarBanda(p, i)`, `cambiarBanda(p, i, banda)`, `moverBanda(p, de, a)` | `BANDA_INEXISTENTE` si `i` no existe |
| `cambiarTipo(p, i, tipo)` | Conserva lo que pueda: Q acotada al máximo del tipo nuevo; pendiente solo en shelves |
| `ordenarPorFrecuencia(p)` | |
| `cambiarGrafico(p, i, db)`, `cambiarModo(p, modo)` | |
| `preampAutomatico(p)`, `preampManual(p, db)`, `activar(p, activo)` | |

### Perfiles con nombre — `PerfilesEq` (SQLite)

`AlmacenEq.perfiles(context)` → `PerfilesEq` sobre `nepantla_eq.db` (tabla `perfiles_eq`).
**Síncrono: llamar fuera del hilo principal.**

| Función | Devuelve | Errores |
|---|---|---|
| `listar()` | `List<PerfilGuardado>` por nombre (sin mayúsculas) | — |
| `obtener(id)` | `PerfilGuardado?` | — |
| `crear(nombre, perfil)` | `ResultadoEq<PerfilGuardado>` | `NOMBRE_VACIO`, `NOMBRE_LARGO` (> 60), `NOMBRE_REPETIDO`, los del perfil |
| `guardar(id, perfil)` | ídem (cambia el contenido y `modificado`) | `PERFIL_INEXISTENTE`, los del perfil |
| `renombrar(id, nombre)` | ídem | los del nombre (cambiar solo mayúsculas del propio nombre sí se puede) |
| `duplicar(id, nombre?)` | ídem; sin nombre: «X (copia)», «X (copia 2)»… | |
| `borrar(id)` | `true` si existía | — |
| `nombreOcupado(nombre, salvo?)` | para validar mientras se escribe | |

`PerfilGuardado(id, nombre, perfil, creado, modificado)`. Nombres: se recortan los espacios y son
únicos sin distinguir mayúsculas.

### Qué falta para conectar a la interfaz

1. **Pantalla del paramétrico**: lista de bandas con tipo, frecuencia, Q / pendiente, ganancia
   y activa; cada control llama a `EditorEq` y muestra `errores` en la banda y el campo que dicen.
2. **Oírlo mientras se edita**: mandar `perfil.aJson()` con `AjustesAudio.cambiarEcualizador`
   (ya existe; Core hace la rampa o el fundido) y avisar la pantalla abierta
   (`MotorNepantla.pantallaEcualizador`, como la temporal).
3. **Gráfico de respuesta**: hoy no hay una función de la app que calcule la curva; la tiene el
   motor (`respuesta_db`). Falta exponerla por JNI (no cambia el DSP) o portar el cálculo.
4. **Lista de perfiles guardados**: `listar()` en un hilo de fondo; crear / duplicar / renombrar /
   borrar con sus errores; «guardar como» con `crear`.
5. **Cuál suena**: lo decide el bloque #2 (precedencia); hasta entonces la pantalla temporal sigue
   mandando su perfil global.

---

## 0.16.0 #2 · Qué ecualizador suena: playlist, canción, álbum o global

Lógica de la app (`PrecedenciaEq.kt`), guardada en `nepantla_eq.db` (esquema v3: `eq_global`,
`eq_playlist`, `eq_cancion`, `eq_album`). Cuatro **campos distintos**, cada uno apunta a un perfil
guardado (#1). Regla final de **#2c** (reemplaza la primera versión de #2).

### La regla — `perfilEfectivo(contexto, asignaciones)` (pura)

De mayor a menor prioridad; gana el primero que exista:

| # | EQ | Cuándo cuenta |
|---|---|---|
| 1 | De la playlist | Solo si la canción se eligió **desde esa playlist** y esa playlist **tiene** EQ |
| 2 | De la canción | Siempre que la canción tenga EQ (venga de donde venga) |
| 3 | Del álbum | Si el álbum de la canción tiene EQ |
| 4 | Global | Si hay EQ global |
| 5 | Ninguno | |

- `ContextoEq(mediaId, album, playlist)`: de **cada canción de la cola**. `playlist` = la clave
  de la playlist desde la que se eligió (su nombre, o Favoritas / Más escuchadas), o `null`.
  `ContextoEq.de(cancion, playlist)` lo arma desde una `Cancion`.
- **El origen solo importa para la playlist**: biblioteca, álbum, artista y búsqueda son lo mismo.
- Si la playlist de origen **no** tiene EQ, no se salta nada: siguen canción, álbum y global.
- El EQ de playlist deja de aplicar en cuanto la canción ya no viene de ella (otro origen, fin de
  la cola): se evalúa por canción, sin estado extra. Mezclar no cambia el resultado de cada canción.
- Un perfil asignado que ya no existe se salta (sigue el siguiente nivel).
- Resultado: `EqEfectivo(fuente, perfilId)`, `fuente` = `PLAYLIST`, `CANCION`, `ALBUM`, `GLOBAL` o
  `NINGUNO` (para que la interfaz diga «EQ del álbum “…”»).

### Clave del álbum — `claveAlbumEq`

La identidad de álbum de la app es `identidadAlbum` (`IdentidadAlbum.kt`): `id:<ALBUM_ID>` si
MediaStore da un id; si no, `nombre:<álbum>|<artista del álbum, o de la pista>` (sin mayúsculas).
`IdentidadAlbum.kt` dice que el `ALBUM_ID` **nunca se guarda**: solo vale en este teléfono y cambia
si Android reconstruye MediaStore. Por eso el EQ de álbum se guarda con la **identidad por
nombre** de esa misma función: `claveAlbumEq(album, artistaAlbum, artista)` =
`identidadAlbum(0, …)`, y `Cancion.claveAlbumEq`. Así sobrevive a las reconstrucciones; el costo:
dos álbumes con el mismo nombre y el mismo artista de álbum comparten EQ.

### Guardado — `AlmacenEq.asignaciones(context)` → `AsignacionesEqSql` (fuera del hilo principal)

| Función | Notas |
|---|---|
| `global()`, `fijarGlobal(perfilId?)` | `null` = quitar |
| `dePlaylist(clave)`, `fijarPlaylist(clave, perfilId?)` | |
| `deCancion(mediaId)`, `fijarCancion(mediaId, perfilId?)` | |
| `deAlbum(claveAlbumEq)`, `fijarAlbum(claveAlbumEq, perfilId?)` | #2c |
| `efectivo(contexto)` | La regla con lo guardado (lee solo las filas que importan) |
| `renombrarPlaylist(viejo, nuevo)`, `borrarPlaylist(clave)` | Para cuando la playlist cambie de nombre o se borre |
| `usosDe(perfilId)` → `UsosEq(global, playlists, canciones, albumes)` | «Usado por…» antes de borrar |

- `fijar…` con un perfil que no existe → `PERFIL_INEXISTENTE` y no cambia nada.
- `PerfilesEq.borrar(id)` quita también sus asignaciones (las cuatro tablas).
- `AlmacenEq.efectivo(context, contexto)` → el `EqEfectivo` y el `PerfilGuardado` que suena.
- Una base de otra versión se borra y se hace de nuevo (`desdeCero`, app 0.12.1).

### Qué falta para conectar a la interfaz

1. **El origen de cada canción**: hoy `AccionesReproductor.reproducir(lista, índice)` no dice si
   se eligió desde una playlist. Hay que pasar la clave de la playlist (o nada) con cada canción,
   guardarla en los extras del `MediaItem` y en la cola guardada (0.14.0 #4).
2. **Cambiar de EQ en la frontera de cada canción**: hoy Core tiene **un** perfil global
   (`nativeFijarEcualizador`) y el decodificador va ~1 s adelantado: cambiarlo al empezar la
   canción lo aplicaría antes de tiempo. Hace falta que el motor reciba el perfil **con cada pista**
   (como hoy recibe `ganancia`) y lo cambie en la frontera con su fundido. No es DSP nuevo (rampa
   y fundido ya existen), pero sí plomería en el motor: es un bloque propio.
3. **Pantallas**: EQ global; «Ecualizador de esta playlist», «… de esta canción» y «… de este
   álbum» en sus menús; mostrar la `fuente` del que suena.
4. **Colecciones**: llamar a `renombrarPlaylist` / `borrarPlaylist` desde
   `Colecciones.renombrarLista` / `borrarLista`.
5. **Migración del global de hoy**: el texto de la pantalla temporal (`AjustesAudio.perfilEcualizador`)
   puede guardarse como perfil «Global» y asignarse con `fijarGlobal` la primera vez.

---

## 0.16.0 #2b · Curva de respuesta del ecualizador

Core calcula la curva con **la misma `respuesta_db` y los mismos coeficientes que suenan** (solo
análisis: el procesado no cambia). `ecualizador::curva_respuesta` en el motor; JNI
`nativeRespuestaEcualizador(perfil, frecuencia, puntos)`.

**App**: `MotorNepantla.respuestaEcualizador(perfil = perfilEq.aJson(), frecuencia = 48_000,
puntos = 256)` → `ResultadoEq<CurvaEq>` (o el error del perfil, o `MOTOR_NO_DISPONIBLE`).

| `CurvaEq` | Qué es |
|---|---|
| `frecuenciasHz` | `puntos` frecuencias logarítmicas de 20 Hz a min(20 kHz, 0.49·fs) (2…2048; 0 = 256) |
| `porBandaDb` | Cada banda activa del modo, por separado (para dibujarlas) |
| `bandasDb` | La suma de las bandas, sin preamp |
| `preampDb`, `picoDb` | El preamp que se aplicaría (automático: −pico) y el pico de la suma |
| `totalDb` | Lo que suena: bandas + preamp; **todo 0** si el perfil está apagado o plano (se salta) |
| `suena` | false si apagado o plano |

- `frecuencia`: la de salida (la que muestra el panel de Audio, `RutaSalidaActual.cadena`): las
  bandas por encima de 0.45·fs se acotan igual que al sonar, y la curva lo refleja.
- Rápida (256 puntos × 16 bandas: decenas de µs en la PC), pero conviene pedirla fuera del hilo
  principal mientras se arrastra un control.

**Qué falta para la interfaz**: dibujarla (eje de frecuencia logarítmico, ±15 dB) y volver a
pedirla en cada cambio del perfil (con un pequeño retraso mientras se arrastra).

---

## 0.16.0 #3 · Importar y exportar Equalizer APO / AutoEq

Lógica de la app (`ApoEq.kt`), pura. El DSP no cambia. Formato de texto de Equalizer APO, el
mismo que escribe AutoEq en sus `ParametricEQ.txt`:

```
Preamp: -6.3 dB
Filter 1: ON LSC Fc 105 Hz Gain 6.5 dB Q 0.70
Filter 2: ON PK Fc 125 Hz Gain -2.7 dB Q 0.55
```

### Importar — `ApoEq.importar(texto)` → `ResultadoEq<ImportacionEq>`

`ImportacionEq(perfil, nombre, avisos)`: un `PerfilEq` **paramétrico** listo para `PerfilesEq.crear`
(o gráfico si lo exportó Nepantla desde el modo gráfico), el `nombre` si el archivo lo trae
(exportado por Nepantla; AutoEq no lo trae: proponer el nombre del archivo) y `avisos` (lo
ignorado; no impide importar). Si hay **cualquier** error no se devuelve perfil: nada a medias.

| APO | Nepantla |
|---|---|
| `PK`, `PEQ` | Pico (necesita `Gain` y `Q` o `BW Oct`) |
| `LSC` / `HSC` | Shelf bajo / alto (`Gain`; sin `Q`: 0.7071) |
| `LP`, `LPQ` / `HP`, `HPQ` | Paso bajo / alto (sin `Q`: 0.7071) |
| `BP`, `NO`, `AP` | Paso banda, notch, paso todo (necesitan `Q` o `BW Oct`) |
| `BW Oct n` | Q = √(2ⁿ)/(2ⁿ − 1) |
| `OFF` | Banda inactiva (se conserva) |
| `Preamp:` (uno o varios) | Preamp manual: la suma, como en APO. **Sin `Preamp`: automático** (aviso) |
| `Device:`, `Channel: all` / `L R`, comentarios `#` | Se ignoran (aviso) |

Mayúsculas indistintas; `Filter`, `Filter 3` o `Filter3`; `Hz`/`dB` opcionales; fin de línea de
Windows y BOM.

### Errores que la interfaz debe mostrar

Cada `ErrorEq` trae `codigo`, `mensaje` (ya empieza con «Línea N:») y `linea`; se devuelven
**todos** los del archivo, no solo el primero.

| Código | Cuándo |
|---|---|
| `TIPO_DESCONOCIDO` | Un tipo que APO no define o Nepantla no conoce |
| `TIPO_NO_ADMITIDO` | `LS`/`HS` sin «C» (frecuencia central) y `LS 6dB`/`HS 12dB` (pendiente en dB/oct): sin equivalente; el mensaje sugiere `LSC`/`HSC` |
| `FALTA_PARAMETRO` | Sin `Fc`; pico o shelf sin `Gain`; pico, paso banda, notch o paso todo sin `Q`/`BW Oct` |
| `NUMERO_INVALIDO` | Un valor que no es número (p. ej. `1,5k`) o `Preamp` mal escrito |
| `LINEA_INVALIDA` | Línea o parámetro que no se entiende; filtro sin `ON`/`OFF` |
| `DEMASIADAS_BANDAS` | Más de 16 filtros (los `OFF` cuentan) |
| `FUERA_DE_RANGO` | Los rangos de Core (#1): Fc 20–20 000, ganancia ±15, Q 0.1–10 (notch 30), Preamp −24…+12, `BW Oct` ≤ 0 |
| `CANALES_NO_ADMITIDOS` | `Channel:` de un solo canal (Nepantla ecualiza los dos igual) |
| `GRAFICO_APO_NO_ADMITIDO` | `GraphicEQ:` (curva de puntos): usar el `ParametricEQ` de AutoEq |
| `COMANDO_NO_ADMITIDO` | `Include`, `Convolution`, `Copy`, `Delay`, `Stage`, `If`, `Eval`… |
| `SIN_FILTROS` | Ni `Preamp` ni `Filter` |

### Exportar — `ApoEq.exportar(perfil, nombre?)` → texto

Equalizer APO lo entiende y `importar` lo vuelve a leer **igual** (prueba de ida y vuelta con los 8
tipos, bandas apagadas, preamp manual y automático, modo gráfico, perfil apagado, pendiente). Lo
que APO no puede expresar va en comentarios `# Nepantla-…` que APO ignora:

- `# Nepantla-nombre:`, `# Nepantla-modo: GRAFICO` (el gráfico sale como 10 `PK` a sus centros con
  Q √2), `# Nepantla-activo: no` (en APO sonaría igual: no tiene «apagado»).
- Preamp automático: sin línea `Preamp` (comentario que lo dice).
- Shelf con pendiente: APO recibe la **Q equivalente** (el mismo filtro RBJ); la pendiente vuelve
  por `# Nepantla-banda N: q … pendiente …`. Sin esa línea (editado en APO) vuelve como Q.
- Solo se exporta la sección del modo activo (la otra se pierde al importar).

### Pruebas

Ejemplos reales de AutoEq (Sennheiser HD 600 y HD 650, Sony WH-1000XM4, Moondrop Blessing 2;
`app/src/test/resources/autoeq`, licencia MIT de AutoEq incluida), el `GraphicEQ` del HD 600
(rechazado), variantes aceptadas, cada error con su línea, todos los errores juntos, límites de
rango y de 16 bandas, e ida y vuelta.

### Qué falta para conectar a la interfaz

1. **Importar**: elegir un archivo (`ACTION_OPEN_DOCUMENT`, `text/plain`), leerlo, `importar`; si
   hay errores, listarlos con su línea; si no, mostrar los avisos y pedir el nombre (el del
   archivo sin «ParametricEQ.txt») y `PerfilesEq.crear`.
2. **Exportar**: `ACTION_CREATE_DOCUMENT` con «<nombre> ParametricEQ.txt», o compartir el texto.
3. Ofrecerlo desde la lista de perfiles guardados (#1).

---

## 0.16.0 #4 · El motor recibe el EQ de cada pista y lo cambia en la frontera

Diseño aprobado; cuatro sub-bloques: A (origen en la cola), B (API del motor), C (frontera),
D (conexión en la app).

### #4A · La playlist de origen de cada canción de la cola

**Acciones** — `AccionesReproductor` (las llamadas no cambian):

- `reproducir`, `mezclar`, `reproducirSiguiente` y `agregarAFila` llevan la playlist de origen de
  la vista (`acciones.playlist`; null = no es una playlist).
- `acciones.desdePlaylist(clave)` → las mismas acciones con lo que se reproduzca **o encole**
  marcado como venido de esa playlist (agregar a la fila desde una playlist cuenta).
- Ya lo usan: la vista de una playlist (`VistaDeLista`, en Biblioteca y en Inicio),
  el menú de una canción abierto desde ella, y reproducir / encolar **una** lista seleccionada en
  la cuadrícula de listas (con varias seleccionadas: sin origen).
- La clave es la de la playlist: su nombre, o la de Favoritas / Más escuchadas.

**En cada canción de la cola**: extra `EXTRA_PLAYLIST` (`"nepantla.playlist"`) en los metadatos del
`MediaItem` (`mediaItemDe(cancion, playlist)`), leído con `MediaItem.playlistOrigen`. Viaja con la
canción: mezclar, mover o restaurar la cola no lo pierde.

**Cola guardada** — `nepantla_cola.db` versión 3: columna `playlist` en `cola` (`FilaCola.playlist`).

- Una cola guardada por otra versión de las tablas se descarta (`desdeCero`, app 0.12.1).
- El SQL de la cola pasó a `TablasCola` (sobre `BaseSql`): mismo comportamiento, ahora probado con
  SQLite real.

**Qué falta** (#4D): calcular el EQ de cada canción con su `ContextoEq.de(cancion, playlistOrigen)`;
y, si se quiere, al renombrar una playlist actualizar el origen de las canciones ya encoladas (si no,
caen con seguridad a canción, álbum o global).

### #4B · API del motor: el ecualizador de cada pista

En #4B el perfil de cada pista **se recibe, se valida y se guarda** por token; el audio sigue con
el ecualizador global de siempre (el cambio en la frontera llega con #4C).

**Campo `eq` en la petición por pista** (el JSON de `ganancia` que ya viaja con `reproducirUri` y
`prepararSiguiente`, junto a ReplayGain y la memoria del preamp adaptativo):

| `eq` | Significa |
|---|---|
| ausente | El ecualizador **global** (`AjustesAudio.cambiarEcualizador`), como hasta hoy |
| `null` | Esta pista **sin** ecualizador |
| objeto | Un perfil v1 (`PerfilEq.aJson()` como objeto, no como texto) |

- Con perfil, `eq_perfil` debe ser el hash de **ese** perfil (`MemoriaAdaptativo.hashPerfil(texto)`):
  es el que identifica la memoria del preamp adaptativo de la pista. Si falta, Core usa el hash del
  texto que recibió.
- **Perfil inválido**: la pista suena **sin** ecualizador (nunca falla) y queda el evento
  **`EQ_PISTA_INVALIDO`** (token, código y mensaje del error del perfil).

**Cambiar el EQ de una pista ya pedida** — `MotorNepantla.fijarEcualizadorPista(token, perfil, hash)`
(JNI `nativeFijarEcualizadorPista`):

| `perfil` | Queda |
|---|---|
| `""` | Global |
| `"null"` | Sin ecualizador |
| texto de un perfil v1 | Ese perfil (`hash`: el de la memoria; `""` = el del texto) |

- Respuesta: `{"ok": true, "token", "eq": {estado, hash, activo, plano, modo, bandas}}`, o
  `{"error": {codigo, mensaje}}`: `TOKEN_DESCONOCIDO` (la pista no es de la sesión que suena),
  `SIN_SESION`, o el error del perfil (que entonces queda **inválido**: pista sin EQ).
- Evento **`EQ_PISTA_ACTUALIZADO`** en cada cambio.
- Sirve para la pista que suena y para la siguiente ya preparada (por su token).

**Estado observable**: la foto completa del motor (`MotorNepantla.estado()`) trae
`"eq_pistas": {"<token>": {"estado": "GLOBAL" | "NINGUNO" | "PERFIL" | "INVALIDO", …}}` de las
pistas recientes (se recuerdan las últimas 8).

### #4C · El cambio en la frontera

Desde #4C el campo `eq` **suena**: cada pista lleva su ecualizador y Core lo cambia en la frontera.
La app no cambia nada de lo que manda (#4B); si no manda `eq`, todo es como antes del #4 (el global
manda en vivo).

**Dónde cambia**: en la **primera muestra de salida** de la pista nueva, en el orden del búfer (es
justo cuando empieza a sonar).

- Si el remuestreador sigue de A a B (gapless con la misma frecuencia), todavía debe unos frames de
  A (su retardo); el cambio se difiere exactamente esos frames y el trozo se parte ahí.
- Si A se vacía (otra frecuencia) o no hay remuestreo, B empieza en su primera muestra.
- **Mismo perfil** (el global o el propio, aunque llegue por otro camino): **no se toca nada** (sin
  rampa, sin fundido, sin reiniciar filtros): idéntico bit a bit a lo de siempre.
- **Perfil distinto**: la transición de siempre del ecualizador, desde esa muestra: rampa de
  parámetros de 30 ms con la misma estructura (mismos tipos en el mismo orden), fundido cruzado de
  30 ms si cambia la estructura o si una de las dos va sin EQ.
- **Primera pista**: toma su perfil de una, sin fundido desde el global (nada sonó todavía). Igual si
  la salida se reabre a mitad de una pista (reaplicar).
- **Búsqueda**: se rehace con el perfil de la pista que suena (si el cambio de la frontera aún
  estaba pendiente, se aplica ya).
- **Mientras una pista tiene su propio EQ (perfil o `null`), el global no la toca**; una pista sin
  `eq` sigue al global en vivo, como siempre.
- **En vivo** (`fijarEcualizadorPista`): si es la pista que se decodifica se aplica en el siguiente
  trozo (con rampa o fundido); si su frontera aún no llega, reemplaza lo que va a empezar; si es la
  siguiente, empieza con lo nuevo.

**Preamp adaptativo**: se reinicia en cada pista como antes. La memoria (`eq_adaptativo_db` +
`eq_perfil`) vale si el hash es el del perfil **de la pista** (con perfil propio, el `eq_perfil` que
mandó la app; si no, el del global).

**Observable**:

- Evento **`EQ_PISTA_FRONTERA`** (pista, nivel informativo) cuando la pista trae su propio EQ o
  cuando el EQ cambia en la frontera: `{"token", "eq": {estado, hash, …}, "cambia": bool,
  "frames_diferido": n}`. Sin `eq` y sin cambio no hay evento.
- `foto.ecualizador` agrega `"origen": "GLOBAL" | "PISTA"`; `perfil_hash` es el del perfil de la
  pista cuando tiene el suyo.

**Pruebas** (`motor/src/pruebas_cadena.rs`, con 6 rutas: sin remuestreo; SoXR muy alta, SoXR alta,
Rubato FFT y Rubato Sinc 256 siguiendo de A a B; SoXR vaciado de 44.1 a 48 kHz):

- Idéntico bit a bit: mismo perfil por cualquier camino (global, propio, global distinto con las dos
  con el suyo) = el EQ global de siempre; `null` en las dos = sin ecualizador.
- Frontera exacta: con otro perfil en B (fundido, rampa, sin EQ), todo lo de antes es exactamente
  lo de A con su perfil y el primer frame distinto es el primero de B, calculado aparte
  (`round(frames_A · 48/44.1)` o lo que da A sola): 144 040 en las rutas con remuestreo, 60 017 sin él.
  Frames diferidos: SoXR muy alta 755, SoXR alta 261, Rubato FFT 520, Rubato Sinc 404.
- Sin chasquido: seno continuo partido en A y B; el salto máximo no pasa del de las referencias
  (+5 %); de golpe sería unas 3.5–5 veces mayor.
- Unitarias del ecualizador: partir el trozo en cualquier punto (también en su borde) da lo mismo
  bit a bit que cambiar a mano; búsqueda con el cambio pendiente; el global no toca una pista con
  perfil propio; cambio en vivo antes de la frontera.

### #4D · La app manda el EQ de cada canción

Desde #4D el reproductor manda **siempre** el campo `eq` en la petición de cada canción
(`reproducirUri` y `prepararSiguiente`): el perfil que gana por la precedencia de #2c, o `null`
(sin EQ). El global de Core (`fijarEcualizador`) queda para lo que no trae `eq` (el Laboratorio).

**Cálculo** (`EqPorPista.kt`, `ReproductorNepantla`):

- `AlmacenEq.eqDePista(context, contexto)` → `EqDePista(fuente, perfilId, nombre, texto)`; `hash` =
  `MemoriaAdaptativo.hashPerfil(texto)` (el mismo que calcula Core). El contexto sale del
  `MediaItem`: `contextoEqDe(mediaId, álbum, artista del álbum, artista, playlistOrigen)`; el álbum
  con la misma clave que `Cancion.claveAlbumEq`.
- Se calcula en el hilo del motor al arrancar una canción y al preparar la siguiente, con una caché
  por contexto (`CacheEqPistas`) que se vacía cuando cambia `AlmacenEq.generacion()`.
- `peticionConEq(peticion, eq, memoria)`: `eq` (objeto o `null`), `eq_perfil` = hash del perfil de
  esa canción y, si hay, `eq_adaptativo_db` recordado para esa canción **con ese perfil**.
- Si la base de los EQ no se puede leer, la canción va sin `eq` (el global de Core, como antes).

**Generación y avisos** (`AlmacenEq`):

- `generacion()` sube con cada cambio de `PerfilesEq` (crear, guardar, renombrar, duplicar, borrar)
  y de `AsignacionesEqSql` (global, playlist, canción, álbum, renombrar y borrar playlist), ya
  confirmado en la base.
- `alCambiar(oyente)` / `quitarOyente(oyente)`: el oyente corre en el hilo que hizo el cambio (debe
  ser rápido).

**Edición en vivo**: con cada cambio el reproductor recalcula la canción que suena y la siguiente
(junta los cambios seguidos: una vez, 60 ms después del último) y llama a `fijarEcualizadorPista`
**solo si cambió el hash**. Un cambio de nivel o de nombre con el mismo contenido no toca el audio.
Core cambia la actual con rampa o fundido y la siguiente empieza con lo nuevo (#4C).

**La pantalla temporal del EQ** (deslizadores y perfiles fijos del Laboratorio) edita el perfil
**asignado como global** (si no hay, usa o crea «Global» y lo asigna; «Sin EQ» = sin global). Guarda
solo el último de una serie de cambios seguidos. `AjustesAudio.reflejarEcualizadorGlobal(texto)`:
el global cambió desde fuera (fila temporal); Core y la pantalla lo siguen sin reescribir la base.

**Playlist renombrada o borrada** — `PlaylistsEnCola.renombrada(context, viejo, nuevo)` y
`PlaylistsEnCola.borrada(context, nombre)` (hilo principal; los llaman Editar lista y Borrar
listas):

- Cola en memoria: `ReproductorNepantla.renombrarPlaylistEnCola(viejo, nuevo | null)`.
- Cola guardada: `UPDATE cola SET playlist = …` (borrada: `NULL`, deja de venir de una playlist).
- EQ de la playlist: `renombrarPlaylist` (se mueve con ella) o `borrarPlaylist` (se va).
- Renombrar con EQ asignado no cambia lo que suena (mismo hash); borrar la playlist hace que la
  canción caiga a canción, álbum o global, y se aplica en vivo.

**Evento de la app `EQ_PISTA_APLICADO`** (diagnóstico, categoría `ECUALIZADOR`): por canción, al
empezar a sonar (`motivo`: `INICIO` al arrancar, `FRONTERA` en el gapless) y al cambiar por una
edición (`EDICION`). Datos: `nivel` (`PLAYLIST` | `CANCION` | `ALBUM` | `GLOBAL` | `NINGUNO`),
`perfil` (nombre), `perfil_id`, `hash`, `token`, `playlist_origen`.

**Fila temporal en Ajustes → Ecualizador** («EQ por canción (temporal)», desechable): muestra la
canción que suena y qué EQ ganó; asigna o quita un perfil a la canción, a su álbum y a su playlist
de origen (si viene de una) y elige el global. Botones para crear perfiles de prueba y para guardar
el EQ de la pantalla temporal como un perfil nuevo. Se va con la interfaz definitiva.

**Pruebas** (`EqPorPistaTest`): petición con `eq` y memoria del perfil de la canción, contexto desde
el `MediaItem`, solo se manda a Core si cambia el hash, caché invalidada por la generación, avisos de
cada cambio, playlist renombrada (mismo hash) y borrada, cola guardada que sigue a la playlist.

### #4D · Correcciones tras la prueba en el teléfono

- **La consola dice el cambio**: el objeto `eq` (y el texto de `fijarEcualizadorPista`) lleva
  `"nombre"` y `"nivel"` (`PLAYLIST` | `CANCION` | `ALBUM` | `GLOBAL`) como datos extra: Core los
  muestra en sus eventos y no cambian el sonido ni el hash (`eq_perfil` es el del perfil sin ellos).
  - `EQ_PISTA_FRONTERA`: «Ecualizador de la pista: «Rock» (playlist); cambia desde su primera
    muestra | dentro de N frames | el mismo que sonaba».
  - `EQ_PISTA_ACTUALIZADO`: «… cambiado en vivo: «Jazz» (canción) (la que suena: cambia ya… | la
    siguiente: empieza con este)».
  - **Nuevo `EQ_PISTA_EN_VIVO`**: cuando el hilo de decodificación ya aplicó el cambio («aplicado
    ya, con rampa o fundido de 30 ms»), o lo dejó para la frontera de la pista.
  - `EQ_PISTA_APLICADO` es de la app: va al diagnóstico de reproducción (solo con una captura
    activa), no a la consola del motor.
- **`fijarEcualizadorPista` con `perfil` null** (Java): `ARGUMENTO_INVALIDO`, sin cambiar nada.
  «Sin EQ» es el texto `"null"` (`MotorNepantla.EQ_PISTA_SIN_EQ`); `""` es volver al global
  (`EQ_PISTA_GLOBAL`). `respuestaEcualizador` con null: `ARGUMENTO_INVALIDO` (antes, curva plana).
- **El EQ de una pista ya no se olvida**: se recuerdan 8 pistas, pero nunca se olvida la que suena,
  la que se decodifica, las que están en el búfer ni la siguiente (aunque se prepare 10 veces).
- **`fijarEcualizadorPista`** comprueba el token y guarda con el mismo candado.
- **16 bits**: al apagar el EQ a mitad de una pista de 16 bits sale su dither (como su limitador):
  el resto vuelve a ser 16 bits exacto. El EQ ya no cuenta al decidir si una pista de 16 bits es
  exacta al configurarla (antes miraba el global y no el de la pista): el dither lo pone el
  Nivelador en cuanto el EQ altera el audio.
- **Eficiencia**: el EQ filtra en el mismo búfer de la cadena (sin copiar cada trozo; solo un
  fundido guarda la señal de antes); el techo y el tope del preamp adaptativo son constantes; la
  curva de respuesta calcula cada punto de cada banda una sola vez (mismo resultado bit a bit).

# Motor 0.18.0 — DSD: archivos dañados, cortados y diagnóstico

Desde 0.18.0 un DSD (DSF o DFF) dañado o hostil nunca cierra la app, no se cuelga ni reserva
memoria absurda: da un error limpio. Uno cortado suena hasta donde hay datos y avisa.

## Códigos

| Código | Qué pasó | Cómo llega | Categoría (`categoria_error`) |
|---|---|---|---|
| `ARCHIVO_CORRUPTO` | La cabecera del DSD miente o está rota: cortada a la mitad, tamaños que se desbordan, bloque de 0 bytes, 0 o más de 8 canales, bloque DSF de más de 1 MiB (o grupo de más de 8 MiB), bloque data más corto que lo declarado, datos DFF más allá de FRM8, más de 256 bloques en DFF o en PROP, sub-bloque FS/CHNL más corto que su valor, cero muestras. | Error de pista con `fase` `APERTURA` (la que suena) o `PREPARACION` (la siguiente), en `errores_pistas` de la foto y en los eventos `PISTA_CON_ERROR` / `PREPARACION_FALLIDA`. La pista no suena. | `ARCHIVO_CORRUPTO` |
| `ARCHIVO_INCOMPLETO` | El archivo está cortado: hay menos datos de los que declara la cabecera. | Lo legible suena completo y la cadena sigue. Evento de advertencia `ARCHIVO_INCOMPLETO` (módulo `LECTOR`) y error de pista con `fase` `DECODIFICACION`. | `ARCHIVO_CORRUPTO` |
| `DSD_ABIERTO` | Un DSD se abrió bien (informativo). | Evento `INFO` (módulo `DECODIFICADOR`), por pista. | — |

### Datos de los eventos

- **`ARCHIVO_INCOMPLETO`**:
  - Texto: «`<archivo>`: declara N frames pero solo se pudieron leer M (faltaron K): parece cortado».
  - Datos: `archivo` (nombre del archivo; «pista N» si Android no da la ruta del descriptor), `esperados`, `obtenidos`, `faltan` (frames del origen decodificado; en DSD, a 352.8 o 384 kHz) y `ms_faltan`.
  - Avisa aunque falte poco, porque el lector DSD sabe que el archivo se cortó. Un archivo completo nunca lo da (tampoco si solo le falta el relleno del último bloque DSF).
- **`DSD_ABIERTO`**:
  - Texto: «DSD64 · 2 canales · N frames declarados a 352.8 kHz · retardo R frames (exacto) · abierto en X ms · modo normal · f64».
  - Datos: `tasa` (DSD64…DSD512, o «… (familia de 48 kHz)»), `frecuencia_dsd`, `contenedor`, `canales`, `frames_total` (declarados), `frecuencia_salida`, `retardo_frames`, `retardo_exacto`, `ms_apertura` (toda la apertura), `ms_cabecera_y_filtros`, `archivo`, `modo` (`normal` / `ligero`) y `precision` (`f64` / `f32`) (0.20.0).

Los tres llegan a la grabación de «Diagnóstico de reproducción» (sección «Eventos») mientras hay
una grabación activa.

## Qué hace la app hoy

- **`ARCHIVO_CORRUPTO` al abrir o preparar**: salta la pista sin reintentos (`PoliticaErrores`) y
  la cola sigue. Solo queda en el diagnóstico: no hay aviso visible.
- **`ARCHIVO_INCOMPLETO`**: la pista suena hasta donde hay datos y la cola sigue sola (no cuenta
  como «fallida»). En el diagnóstico queda como advertencia `ARCHIVO_INCOMPLETO`, también en el
  error de pista (0.20.0: antes ese segundo aviso decía `ARCHIVO_CORRUPTO`, la categoría del motor;
  la app mira primero `codigo`, con `CausasError.de`).

## Qué debe mostrar la interfaz

- **`ARCHIVO_CORRUPTO`**:
  - Un aviso breve, no modal, una vez por canción: «No se puede reproducir «Título»: el archivo
    está dañado».
  - Sin diálogo y sin detener la cola, que sigue con la siguiente. No ofrecer «reintentar»: el
    archivo no va a cambiar.
  - Opcional: marcar la canción en la lista (por ejemplo, un ícono de archivo dañado) hasta que
    el archivo cambie (otro tamaño o fecha).
- **`ARCHIVO_INCOMPLETO`**:
  - Al terminar esa canción, un aviso discreto: «“Título” está incompleto: faltan m:ss», con
    `ms_faltan`.
  - No interrumpir mientras suena: lo legible es audio bueno.
  - Puede marcarse igual que el dañado, con otro texto («incompleto»).
- **El nombre del archivo** de los eventos es para el diagnóstico. La interfaz muestra el título
  de la canción (del token de la pista).
- **`DSD_ABIERTO`** no se muestra al usuario: es para la consola de diagnóstico.

## Probarlo

- `tools/dsd-archivos-prueba/`: genera, a partir de un DSD pequeño, los archivos válidos,
  cortados al 50 % y hostiles, con una tabla de qué debe pasar con cada uno.
- En la PC, `revisar_carpeta_dsd` los abre como la app.

# Motor 0.20.0 — Ajustes de la conversión DSD (temporales)

> **Desde la 0.32.0 las dos filas ya no existen**: van juntas en «Ahorro para teléfonos modestos» (ver «Motor dsp-64»).

Dos ajustes para medir en el teléfono cuánto cuesta convertir DSD. Los dos van **apagados por
defecto**: así la salida es la de siempre, bit a bit. Son **temporales**: las filas de Ajustes
están marcadas `TEMPORAL` y se rediseñan después.

## Los ajustes

| Ajuste (fila) | Clave (`nepantla_ajustes`) | Por defecto | Qué cambia |
|---|---|---|---|
| «DSD ligero» | `dsd_ligero` | `false` | La etapa C diezma ×2: la salida queda a 176.4 kHz (familia de 44.1) o 192 kHz (familia de 48) en vez de 352.8 / 384 kHz. El filtro es el mismo; lo que se pliega sobre 0–30 kHz queda ≥ 110 dB abajo (medido: −116.6 dB y −121.1 dB). |
| «DSD en f32» | `dsd_f32` | `false` | Las etapas B y C (coeficientes, colas y productos) en f32; la A sigue en f64 y se entrega en f64. Diferencia contra f64 bajo −130 dBFS; el silencio sigue siendo 0.0 exacto. |

- **Dónde están**: Ajustes → Sonido → sección «Motor», debajo de «Motor de reproducción». Solo se
  ven si el motor cargó.
- **Cuándo se aplican**: la app los manda al motor (`MotorNepantla.nativeOpcionesDsd(ligero, f32)`)
  antes de cada `nativeReproducir` y `nativePrepararSiguiente`. Cada pista se queda con los que
  había cuando se pidió: cambiar el interruptor no toca la canción que suena; se nota en la
  siguiente que se abra (o al volver a abrir la actual).
- **Solo DSF y DFF**: los demás formatos no los usan.
- **Con DSD ligero**, todo lo que el motor dice de la pista va a 176.4 / 192 kHz: la frecuencia del
  origen, `frames_total`, la duración en frames, las posiciones de búsqueda y el retardo. La
  duración en ms y la posición en ms son las mismas.

## Diagnóstico

- **Evento `DSD_ABIERTO`** (por pista): agrega `modo` (`normal` / `ligero`) y `precision`
  (`f64` / `f32`); el texto termina en «· modo M · P».
- **Foto e informe del motor** (`nativeEstado`, `nativeInforme`): sección `dsd` de la pista que se
  oye, solo si es DSD. No hace falta que la sesión termine:

  | Campo | Qué es |
  |---|---|
  | `tasa`, `frecuencia_dsd` | DSD64…DSD512 y su frecuencia en Hz |
  | `frecuencia_salida` | 352 800 / 384 000, o 176 400 / 192 000 con DSD ligero |
  | `modo`, `precision` | Los ajustes con los que se abrió la pista |
  | `factor_tiempo_real_promedio`, `factor_tiempo_real_min` | Veces tiempo real del decodificador (incluye la conversión DSD → PCM) |
  | `subdesbordamientos_motor` | Huecos que la salida llenó con silencio porque el búfer estaba vacío |
  | `subdesbordamientos_backend` | Los que reporta AAudio (`null` si no se pueden consultar) |

  El ritmo y los subdesbordamientos son solo de esa pista, también con gapless. El mínimo es `null`
  hasta que se decodifica el primer segundo.
- **Informe exportado** (grabación de «Diagnóstico de reproducción»): en el `.nadreport`,
  `instantanea_inicial.dsd` e `instantanea_final.dsd` (lo que sonaba al empezar y al detener), y en
  cada evento `INSTANTANEA_CANCION`; en el `.txt`, una línea «dsd: …» en «Al empezar» y «Al
  terminar». No se muestra nada en pantalla.

## Qué debe mostrar la interfaz

Nada nuevo por ahora, aparte de las dos filas temporales. Al rediseñarlas: decir que se aplican a la
siguiente canción, y que «DSD ligero» cambia la frecuencia que muestra la píldora en las pistas
DSD (176.4 / 192 kHz).

## Correcciones DSD (0.20.0)

Sin códigos ni pantallas nuevas:

- **DFF cortado que llevaba etiquetas después del audio**: suena hasta donde hay datos y avisa
  `ARCHIVO_INCOMPLETO`. Antes daba `ARCHIVO_CORRUPTO` y se saltaba entero.
- **Fallo del almacenamiento al abrir un DSD**: `ERROR_LECTURA` (la app reintenta una vez). Antes,
  `ARCHIVO_CORRUPTO`.
- **Fallo pasajero al leer mientras suena**: se reintenta y no se nota. Si el almacenamiento se
  perdió, la pista termina como antes (`ARCHIVO_INCOMPLETO`; desde la 0.22.0, `ERROR_LECTURA`).
- **Gapless entre dos DSD de la misma tasa y canales**: continuo también en los filtros de la
  conversión (discos en vivo). Vale entre DSF y DFF. Si la siguiente se prepara cuando la actual ya
  se decodificó entera, la actual termina en silencio, como antes.

# Motor 0.21.0 — Hilos de la conversión DSD según el perfil

- **`hilos_dsd`** de `perfiles_audio.json` dice cuántos hilos convierten una pista DSD en ese
  teléfono. La app lo manda con `MotorNepantla.nativeHilosDsd(hilos)` antes de cada
  `nativeReproducir` y `nativePrepararSiguiente`; vale para las pistas que se abran después.
- **Sin valor** (`null`, sin perfil, o 0): los elige el motor, como antes: 2 si la pista tiene más de
  un canal y el teléfono al menos 2 núcleos; si no, 1. Con valor, nunca más de uno por canal.
- El número que se usa sale en la conversión del origen («…; 2 hilos»). El audio es el mismo, bit a
  bit, con cualquier número.
- Los hilos viven mientras la pista está abierta (antes se abría uno en cada vuelta).

# Motor 0.22.0 — Duración, contenedor y archivos dañados

Sin funciones nativas nuevas. Lo que cambia para la app:

- **`duracion_ms`** ya viene en MKA, WebM y MP3 sin Xing. En ellos es aproximada: sirve para mostrarla y para la barra. Si el archivo no
  la dice (un WebM escrito de corrido, un M4A fragmentado) va vacía, nunca 0; la app conserva la de Android.
- **`contenedor`**: sin extensión, el que reconoció el motor (`MATROSKA`, `MP4`, `WAV`…), y ya no vacío.
- **Una búsqueda que falla** sigue en lo que se oía, no donde iba el decodificador.
- **`ARCHIVO_INCOMPLETO`** sale también en MKA y WebM dañados, y en AIFF, CAF, MKA, WebM y Ogg cortados. En un Ogg no se sabe cuánto falta:
  `esperados` es igual a `obtenidos` y `faltan` es 0.
- **`ERROR_LECTURA`** si el almacenamiento se pierde a media canción en DSD, APE o WavPack (antes, `ARCHIVO_INCOMPLETO`).
- **`PAQUETE_DANADO`** en APE, y en Vorbis y Opus, va acompañado de silencio en el lugar de lo perdido: la posición no se corre.
- **`retardo_codificador_frames` y `relleno_codificador_frames`** vienen también en AAC de MP4 y, el retardo, en Opus de Matroska.

# Motor 0.23.0 — Crossfade

El motor mezcla el final de una canción con el principio de la otra **en la misma salida**. Apagado
(por defecto) todo es como antes, bit a bit. Las filas de Ajustes son **temporales** (sección
«Crossfade (temporal)»): se rediseñan después.

## Ajustes (`nepantla_ajustes`)

| Fila | Clave | Por defecto | Qué hace |
|---|---|---|---|
| Duración | `crossfade_s` | `0` | Segundos, de 0 (gapless) a 12 |
| Curva | `crossfade_lineal` | `false` | `false`: potencia constante (el volumen se mantiene). `true`: lineal (a la mitad baja 3 dB) |
| Respetar álbumes | `crossfade_respeta_albumes` | `true` | Gapless entre pistas seguidas de un álbum (mismo álbum y número siguiente) |

## Entre qué canciones

- **Paso automático**: sí, salvo al repetir una, entre pistas seguidas de un álbum y con BitPerfect.
- **«Siguiente» y «anterior»** (app, notificación, audífonos): sí, con los mismos segundos, también dentro de
  un álbum. En pausa o eligiendo otra canción de la cola, como siempre.
- Dura como mucho **la mitad de la canción más corta**; si quedan menos de 0.5 s, gapless.
- **Gapless** también si el archivo no dice cuánto dura (MP3 sin Xing, WebM escrito de corrido) o la
  siguiente no está lista a tiempo.
- **«Seguir pista»**: hay crossfade si las dos salen con la misma frecuencia y formato. Si no, por ahora se
  reabre la salida como antes; cómo se haría está en [Pendientes-0.23.0.md](Pendientes-0.23.0.md).

## Lo que ve la interfaz

- `pista_actual` pasa a la nueva **cuando empieza el fundido**, y `posicion_ms` cuenta desde su principio.
- **Buscar durante el fundido no lo corta**: la que sale sigue bajando y la que entra vuelve a entrar desde
  abajo en la posición nueva, en 2 s y sin pasar de su curva normal (la posición vieja se apaga en 50 ms).
  Cada búsqueda empieza la subida de nuevo; si la otra ya acabó, termina de subir igual. Vale hasta que el fundido se
  oye entero, también en pausa y varias veces seguidas. Sus eventos `BUSQUEDA` y `BUSQUEDA_COMPLETADA`
  llevan `en_crossfade: true` y el `token`.
- Con «siguiente» y «anterior» la interfaz cambia al tocar; el motor empieza la mezcla unos 60 ms después
  de tener lista la pista. Hasta que se oye, la posición se queda en 0:00.
- `transiciones` y `TRANSICION_COMPLETADA`: `tipo` = `CROSSFADE`, con `crossfade: {"ms", "salto"}`
  (`salto`: con «siguiente» o «anterior»). En gapless, `crossfade` es `null`.
- La lista de conversiones de la nueva dice «Crossfade de N s con la pista anterior». `bit_perfecta` es
  `false` en esa pista: su principio sonó mezclado. Fuera del fundido las muestras no se tocan.
- `metricas.cierre.frames_rehechos`: lo que se volvió a mezclar antes de oírse, al saltar.

## Funciones nativas nuevas

- `nativeCrossfade(ms, lineal)`: los segundos de Ajustes (0 apaga). Vale para lo que suena y lo que venga.
- `crossfade_ms` en la petición de la pista (la de ReplayGain y EQ): los ms del paso automático entre la que
  suena y ESA. 0 o ausente = gapless.
- `nativeSaltar(token, ms)`: pasa con crossfade a la pista ya pedida con `nativePrepararSiguiente` (no
  hace falta que esté lista). `false` = no se puede: abrir una sesión nueva.

- `nativeBuscarEn(token, ms)`: como `nativeBuscar`, en la pista `token`, que puede ser la que está entrando
  y aún no se oye. `false` = no es ella ni la que suena.

## En la mezcla

Cada canción lleva su ReplayGain, su remuestreo y su ecualizador. La suma puede pasar de 0 dBFS: durante la
mezcla va el limitador y, a 16 bits, el dither; los dos salen al terminar si la pista no los pedía.

# Motor 0.23.0 — Velocidad y tono

Con Signalsmith Stretch 1.4.0 (MIT), en su configuración normal (`presetDefault`) y en 64 bits. A 1× y tono 0 la
etapa **no existe**: la salida es la de siempre, bit a bit. Se usa desde el **reproductor**: menú de la canción →
«Velocidad y tono» (`HojaVelocidadTono`); si hay algo puesto, el menú lo dice («1.25x · +2 semitonos»). Queda
guardado aunque se cierre la app.

## Ajustes (`nepantla_ajustes`)

| Control | Clave | Por defecto | Rango |
|---|---|---|---|
| Velocidad | `velocidad` | `1.0` | 0.5 a 2 (suena mejor entre 0.75 y 1.5) |
| Tono | `tono_semitonos` | `0` | −12 a 12 semitonos |
| Mantener el tono | `mantener_tono` | `true` | `false`: el tono sigue a la velocidad, como un disco |

Todo pasa por `AjustesAudio.cambiarTempo(AjusteTempo(...))`. Otros controles pueden usar `setPlaybackParameters`
de Media3 (`COMMAND_SET_SPEED_AND_PITCH`): llega al mismo sitio.

## Lo que ve la interfaz

- `posicion_ms` y `duracion_ms` son **de la canción**, no del reloj: a 1.5× la posición avanza 1.5 s por segundo.
  Media3 ya lo sabe (`playbackParameters`), y `EstadoReproductor.velocidad` lo lleva a las letras.
- `tempo` en las dos fotos: `{"velocidad", "tono", "mantener_tono", "activo", "veces_tiempo_real"}` (la última, lo que cuesta en ese teléfono; sale en el informe).
- La lista de conversiones dice «Signalsmith Stretch 1.4.0 en f64: …» y `bit_perfecta` es `false`.
- Evento `TEMPO_CAMBIADO` con cada cambio.

## Reglas

- **En vivo**: cambia sin cortes, con rampa. Tarda lo que haya en el búfer (1 s); mientras la hoja está
  abierta, 0.2 s (0.4 con APE y DSD), con el mismo aviso de la pantalla del EQ: `pantallaEcualizador(true)` cada
  10 s y `false` al salir.
- **Orden**: después del remuestreo y antes del ecualizador, así el EQ actúa sobre lo que se oye. Va el
  limitador y, a 16 bits, el dither.
- **Gapless** sigue sin corte y con la frontera en su sitio. **Crossfade**: dura los segundos pedidos, los que se
  oyen, a cualquier velocidad.
- **DSD**: igual que el resto; ya es PCM cuando llega aquí.
- **BitPerfect** los anula, como al crossfade.
- **«Seguir pista»**: con velocidad o tono se sale a la frecuencia y formato del mezclador; al volver a lo normal,
  la salida se reabre como la pista. Una frecuencia fija se respeta: a 192 kHz o más, estirar cuesta mucho.

## Función nativa nueva

- `nativeVelocidadTono(velocidad, semitonos, mantenerTono)`: vale para lo que suena y lo que venga. Fuera de rango,
  se acota.

# Motor 0.24.0

- **24 bits** (`BitsSalida.B24`, `bits_24` en el plan): entero de 24 bits en 3 bytes. Exacto para archivos de 16 y 24
  bits sin procesar; lo demás se redondea, sin dither. `formato_entregado` dice `ENTERO_24_EMPACADO`. Si Android no lo
  abre (antes de Android 12), `FORMATO_SALIDA_DEGRADADO` y sigue en 32 bits, float o 16.
- **`siguiente`** va también en la foto ligera: `{"estado": "NINGUNA" | "PREPARANDO" | "LISTA" | "FALLIDA", "token"}`. La app
  espera hasta 30 s a que se abra la pista a la que se saltó con crossfade, y 4 s desde que está lista.
- **`nativeBuscar` y `nativeBuscarEn`**: un ms más allá del final es el final.
- **Duración** de un MP3 sin Xing ni VBRI: exacta (se cuentan sus frames al abrirlo), salvo si pasa de ~7 h.
- Si truena el hilo de una canción durante el crossfade: si es la que entra, `errores_pistas` con
  `ERROR_DECODIFICADOR` y sigue la siguiente; si es la que sale, solo un aviso.
- **`metadatos_gapless`** puede valer `SUPUESTOS_AAC`: un M4A por fragmentos que no declara su retardo; se quita el mínimo.
- **`corte_tarde_max_frames`** (métricas, sección `cierre`): lo más tarde que empezó a oírse una mezcla rehecha al saltar o
  buscar durante un crossfade. 0 = siempre a tiempo.
- **BitPerfect** quita `COMMAND_SET_SPEED_AND_PITCH`. `setPlaybackSpeed` conserva los semitonos y el modo («Mantener tono»).
- **Temporizador en «Fin de la canción»**: la siguiente entra sin crossfade. Desde la interfaz 0.20.0 lo cumple el servicio, también con la
  pantalla apagada: la siguiente no se prepara y queda en pausa, como con «Una y parar». Si se escoge otra canción, vale para esa.

# Motor 0.25.0

Fase 1: solo se lee y se muestra. No cambia el plan de salida ni cómo suena.

- **`salida.hardware`** (foto, informe y evento `FLUJO_SALIDA_ABIERTO`): `{"frecuencia", "formato", "canales"}` que usa el
  hardware según Android 14 o posterior, del flujo que suena. Es lo que Android entrega al HAL, no lo que recibe el DAC.
  Antes de Android 14, los tres son null: la interfaz dice «No disponible».
- **`ultimo_sondeo`** (foto, también sin sesión, e informe): `{"frecuencia", "uso", "contenido", "modo_rendimiento",
  "dispositivo_id", "hardware"}`. Desde la 0.34.4 el sondeo pide baja latencia, como lo que suena; aun así puede pasar por otro mezclador.
- **`formato`**: los códigos de siempre, más `ENTERO_24_O_8_24` (AAudio no los distingue) y `NO_RECONOCIDO_POR_AAUDIO`.
- En la instantánea del panel son las secciones `hardware` y `hardware_sondeo`, aparte de `salida`.
- **Cuándo cambia**: Android lo fija al abrir cada flujo. Al conectar o quitar un dispositivo se vuelve a sondear y se
  reabre la salida, también en pausa; sin sesión, lo sondea el panel mientras está abierto.
- Cómo compararlo con `dumpsys`: `motor/ESQUEMA_DIAGNOSTICO.md`.

# Motor 0.26.0

Fase 2: el formato de entrega sale de lo que usa cada salida. `PlanSalida` no cambia.

| Hardware leído | Core entrega |
|---|---|
| 16 bits | Entero 16 con dither TPDF (exacto si la pista ya es de 16 y no se procesa) |
| 24, 32 o float | Float 32: Android mezcla en float |
| Sin dato (Android 13 o anterior, o formato que AAudio no reconoce) | Lo del perfil medido del teléfono; si no hay, float |

- **Quién decide**, en orden: lo elegido en Avanzado; el perfil de la salida; el sondeo; el perfil medido del teléfono
  (`perfiles_audio.json`); float. Un DAC USB que abre a 24 o 32 en el G8 ya no sale a 16.
- **Perfil de la salida** (`PerfilSalida.kt`): por tipo y nombre (en altavoz, auricular y cable, solo el tipo; los tipos
  USB cuentan como uno). Guarda el formato y los canales que dijo el flujo que suena, lo que decía el sondeo, la versión de
  Android y la fecha. **No guarda la frecuencia**: es la del sondeo, que se repite en cada cambio de salida.
- **Si el flujo y el sondeo no coinciden**, manda el flujo, desde la siguiente vez que se abre la salida (evento
  `PERFIL_SALIDA`). Si el sondeo dice otra cosa que cuando se aprendió, lo aprendido no vale. Con otra versión de Android se
  aprende de nuevo.
- **Privacidad**: el archivo no entra en la copia de seguridad; al compartir un informe, los nombres Bluetooth se ocultan.
- **Quién baja los bits** (`quienBajaLosBits`): con salida de 16 y Core entregando 16, Core con dither; si en Avanzado se
  eligió otra cosa, Android, que redondea sin dither. El volumen lo aplica Android después y vuelve a redondear a 16: la
  ventaja del dither de Core es completa solo con el volumen al máximo.
- **Con el ecualizador** el dither va una sola vez, lo pida la pista, el EQ o los dos.
- **Interfaz**: fila «Perfil de la salida» en la pestaña Audio (temporal, sin diseño); sección `perfil_salida` en la
  instantánea, la grabación y el informe: `{"salida", "formato", "origen", "formato_flujo", "formato_sondeo",
  "formato_entregado", "baja_los_bits"}`.
- **Motor**: `nativeSondearSalida()` (JSON de `ultimo_sondeo`, `{}` si no se pudo) sustituye a `nativeSondearMezclador()`.
  `ruta_salida` lleva `hardware`, también en la foto ligera (null si no hay flujo abierto).

# App y motor 0.27.0

## La biblioteca sale de una base

`nepantla_biblioteca.db` (`BaseBiblioteca.kt`, `FuenteBaseDatos.kt`), fuera de la copia de seguridad. `RepositorioBiblioteca` se usa igual: `estado` con
`datos`, `cargada`, `cargando`, `problema` y `version`.

- **Al abrir** se publica lo guardado (`cargada = true`, `cargando = true`) y luego se busca qué cambió. Si nada cambió,
  `datos` es la misma instancia y `version` no sube. La primera vez, sin base, es como antes: vacío hasta terminar.
- **Qué se lee al abrir**: la tabla `vista` (qué se veía y en qué orden) con solo las columnas de la lista. Deja de valer si cambia
  un archivo o un ajuste de carpetas o audiolibros; entonces se lee todo y se vuelve a decidir. Si cambian las reglas de
  `armarBiblioteca` o de `ReglasAudiolibro`, hay que subir `VERSION_REGLAS`.
- **`actualizar(alcance)`**: `COMPLETO` (predeterminado) recorre también las carpetas; `ANDROID`, solo MediaStore (lo pide
  la app sola cuando Android avisa); `BASE` vuelve a armar con lo guardado.
- **Borrados**: lo que falta se borra; si su tarjeta no está o la carpeta no se pudo leer, se oculta y vuelve sin leerse otra vez.
- **Ids**: los de siempre. Playlists, favoritos, historial, EQ, cola y perfiles están en otros archivos.
- **Si un archivo cambia de id** (se movió, o Android rehízo su base), favoritos, playlists, historial, marcas de audiolibro, EQ por canción y correcciones
  pasan al nuevo antes de publicar (`Mudanza.kt`). Un favorito que falta se recuerda y vuelve si el archivo aparece otra vez. `Colecciones` se pide con
  `Colecciones.de(context)`: es una para toda la app. **No cubre** la cola guardada, las pistas de un `.cue` ni pasar a otro teléfono: allí la copia de
  seguridad trae los ids de este.
- **Segundo plano**: Core abre una vez cada archivo nuevo o cambiado. `AnalisisArchivos.progreso` = (hechos, total) o null.
  Al terminar se publica si cambió algo que se ve. Para que Core vuelva a leer todo en una versión futura: `VERSION_LECTOR`.
- **Reconstruir**: `BibliotecaCompartida.reconstruir(context)`. La fila de Ajustes es temporal, sin diseño.

**Nuevo en `Cancion`**: `disco` (0 = no se sabe), `tipoLanzamiento` (RELEASETYPE tal como viene: «album; live») y `medio`
(MEDIA: «CD»). Los dos últimos solo se guardan: álbumes, EP y sencillos se siguen clasificando por nombre y número de pistas.

**Orden**: `ordenarPistasDeAlbum` va por disco y pista. `EXTRA_PISTA` lleva disco · 1000 + pista.

**Tabla `analisis`** (id, clase, valor, versión, tamaño, fecha del archivo): lugar para huella, BPM, tonalidad y archivos
dañados. La llena la 0.28.0 (abajo). Reconstruir la conserva; si el archivo cambia, se borra lo suyo.

## Buscar por la letra

- **Qué se guarda**: la incrustada y la del `.ttml` o `.lrc`, cada una en su fila, con el texto y el tiempo de cada línea.
  Manda la del archivo (el `.ttml` antes que el `.lrc`), como al mostrarla. Si un archivo de letra cambia, se lee solo ese.
- **Índice**: se guarda en `indice_letras.bin` (fuera de la copia de seguridad) y al abrir se lee tal cual. Solo se rehace entero si
  no es de las letras que hay; si cambia una letra, se cambia esa. Si cambia `Normalizacion`, hay que subir `FORMATO` en
  `IndiceLetras`.
- **Dónde se ven los cambios**: al abrir la app, con «Volver a buscar» y al abrir la letra de esa canción. Los `.ttml` y
  `.lrc` solo se leen en las carpetas elegidas, igual que antes.
- **`TipoContenido.LETRA`** en `busqueda/`: lo da `ProveedorLocal`, con `detalle` (la línea) y `posicionMs` (null = sin
  sincronizar). Todas las palabras tienen que ir en una línea o en dos seguidas. Mínimo 3 letras; máximo 50 canciones.
- **Interfaz**: sección «Letras» al final de los resultados (temporal, sin diseño). Al tocar,
  `AccionesReproductor.reproducir(lista, indice, desdeMs)`.

## Motor

`nativeMetadatos` lleva `tipo_lanzamiento` y `medio` (null si el archivo no los trae).

# App y motor 0.28.0

## Análisis de la música

Core decodifica cada canción completa una sola vez (`nativeAnalizarArchivo`, `motor/src/analisis`) y cada dato va en su fila de
la tabla `analisis`. Entra lo que se ve como música; los audiolibros, no. Nunca se escribe en tus archivos.

| `ClaseAnalisis` | Qué guarda |
|---|---|
| `DANADO` | `EstadoArchivo` (bien, dañado, no compatible, sin analizar), `MotivoDano`, cuántos daños y detalles |
| `SONORIDAD` | LUFS, rango de sonoridad (LRA), pico real y pico de muestra (lineales, 1.0 = 0 dBFS) |
| `RECORTE` | Muestras recortadas. Entero: tramos de 3 o más seguidas a tope. Con pérdida o flotante: las que pasan de 0 dBFS |
| `RANGO` | Rango dinámico en dB, con el método del medidor DR |
| `ENERGIA` | De 0 a 1: volumen (45 %), golpes (30 %) y brillo (25 %). Medida propia, para comparar canciones entre sí |
| `HUELLA` | Chromaprint de los primeros 2 minutos, como la da `fpcalc` (AcoustID) |
| `BPM`, `TONALIDAD` | Lo detectado en los 2 minutos del centro, su confianza (0 a 1), lo que dice la etiqueta y con qué librería |
| `CALIDAD` | Para la revisión de calidad: espectro, hasta dónde llegan los agudos, corte, marcas de compresión, bits con música y suma MD5 |

- **Leer**: `TablasBiblioteca.analisis(clase)` (toda la biblioteca), `analisisDe(id)`, `danados()`. Se interpretan con
  `leerRevision`, `leerSonoridad`, `leerBpm` y `leerTonalidad`. Siempre en un hilo de fondo.
- **La revisión de calidad** (la abre la insignia; Andrew, 28 de diciembre de 2026): `leerCalidad` da los datos, `veredicto` y `puntosRevisados` lo que
  se dice (`RevisionCalidad.kt`). Solo las marcas de compresión dicen «puede venir de un MP3»; un corte sin marcas es «No es seguro». `CALIDAD` va
  aparte (`ClaseAnalisis.aparte`): lo analizado antes **no** se repite. A esas canciones se les mide al abrir su hoja, con `repetirUna`; a las nuevas, en su
  análisis de siempre. «-» quiere decir que se midió y no hay nada que decir.
- **La segunda opción de BPM** (motor 0.34.7): `leerBpm(...).otro` es el BPM que sigue si se contó mal (el doble, la mitad, o tres por cada
  dos), y `confianzaCuenta`, de 0 a 1, qué tan seguro es que `valor` sea el bueno. `confianza` solo dice qué tan marcado está el ritmo. Son
  null en lo analizado antes. En las canciones lentas, `confianzaCuenta` sale alta aunque se haya contado el doble. Ninguna pantalla los usa.
  Para corregir, «÷2» y «×2» en «Corregir BPM y tonalidad» (`bpmPorVeces`): Andrew los pidió el 26 de diciembre de 2026.
- **BPM menor de 70**: vale lo que dijo Core. Hasta el motor 0.34.6, `leerBpm` lo doblaba.
- **Rango dinámico 0.0 es un valor válido**: una canción tan comprimida que su nivel llega al pico (daría un poco menos de cero, y se
  deja en 0). Lo que no se pudo medir queda vacío.
- **Cuándo se repite**: si cambian el tamaño o la fecha del archivo, o si sube la `version` de una clase. Lo que salió como
  `NO_COMPATIBLE`, también con cada versión nueva del motor (0.31.0). Reconstruir no lo borra.
  Si Android le cambia el id a un archivo que no cambió, lo analizado pasa al id nuevo.
- **Daños que no se notan**: un MP3 casi nunca trae sumas de control, así que ahí solo se ven los graves. Los que más
  se comprueban: FLAC (cada bloque y el MD5 del audio), WavPack, APE y Ogg (cada bloque).
- **Un video sin audio** (`cover.mp4`, la portada animada de un disco), o una ISO que no es de SACD (0.31.0), no es una canción ni está dañado: Core lo dice en
  `nativeMetadatos` (`sin_audio`) y no entra en la biblioteca. Los que ya estaban salen solos al volver a leer las carpetas.
- **Un FLAC con su hoja `.cue` dentro** (0.36.0, etiqueta CUESHEET) trae `cue`: el texto de la hoja, sin tocar. Sin ella, el campo no está.
- **La ISO de un SACD** (0.34.4) trae además `pistas`: `[{"numero","titulo","artista","inicio","fin"}]`, en cuadros (75 por segundo). `titulo` y `artista` pueden
  ser `null`. Sin índice que se entienda, el campo no está. La interfaz no lo lee: las pistas llegan como `Cancion` con `tramo`, igual que las de un `.cue`, en todas las
  listas de `DatosBiblioteca`. El archivo entero está en `DatosBiblioteca.cue` y en `porId`.
- **No es un daño**: un error de lectura (tarjeta retirada). Se vuelve a intentar al abrir la app otra vez.

### Correrlo

`AnalizadorBiblioteca`: `iniciar`, `pausar`, `activo`, `soloCargando` / `fijarSoloCargando` y `avance` (estado de Compose:
corriendo, hechas, total, dañadas y ms por canción; `textoAvance` lo escribe). Se guarda canción por canción: al seguir solo se
repite la que quedó a medias.

- **Solo mientras carga** (de fábrica): un trabajo de `JobScheduler`; Android lo corta cada 10 a 30 minutos y lo relanza. Si el
  cable ya está puesto al pedirlo, empieza el servicio: Android puede tardar 15 minutos en lanzar el trabajo. Tras reiniciar el teléfono hay que abrir la app una vez.
- **Con batería**: `ServicioAnalisis`, con notificación y «Pausar». Tipo `mediaProcessing` desde Android 15 y `dataSync` antes; se pone sin
  `ServiceCompat`, que borra el primero y Android no lo deja empezar. Desde Android 15, 6 horas al día como máximo.
- **Reproducción**: Core se espera mientras suena DSD o APE, se abre la siguiente, hay un crossfade o el búfer baja de la mitad.
- **Memoria**: buscar el BPM y la tonalidad pide unos 35 MB (medido en la PC, contando los 2 minutos de audio; antes, 280). Va de una en una, junto con el de ReplayGain.
- **ReplayGain**: lo medido aquí ya no se vuelve a medir (`Sonoridad.registrar`). Lo medido caduca si el archivo cambia.
- `logcat -s NepantlaAnalisis`: el ritmo, cada 50 canciones.

## BPM, tonalidad y energía de una canción

`perfilMusicalDe(context, id)` o `perfilesMusicales(context)` (todas) → `PerfilMusical`: cada dato con su `confianza` y su
`origen`. Manda lo escrito a mano (`MANO`, 1.0), luego la etiqueta (`ETIQUETA`, 0.9) y luego lo detectado (`DETECTADO`).

- **Corregir**: `CorreccionesMusicales.fijarBpm(context, id, bpm)` y `fijarTonalidad(context, id, tonalidad)`; null quita la
  corrección. Van en sus preferencias, dentro de la copia de seguridad: ni reconstruir ni un archivo que cambia las borra.
- **`Tonalidad`**: `nombre` («Am»), `camelot` («8A»), `deTexto` y `compatibleCon` (0 a 1).
- **La confianza no es una probabilidad**, y ningún resultado se descarta por tenerla baja. El detector es
  [Nepantla Cuiclatl](https://github.com/AndrewSkarlet/Nepantla-Cuiclatl); cuánto acierta, en su README. En la tonalidad, 0.6 o más suele estar
  bien. En el BPM dice qué tan marcado está el ritmo (menos de 0.3, casi nada), y no si contó el doble o la mitad.

## Canciones parecidas

`suspend cancionesParecidas(context, id, limite = 30, porArtista = 3)` → `List<Parecida>`, de más a menos: `cancion`, `puntos` (0 a 1) y
`rasgos` (cuánto se parece en cada cosa, para decir por qué). Compara BPM (25 %), tonalidad (20 %), energía (25 %), género (20 %) e
historial (10 %). Vacía si de la canción no se sabe nada. Aún no tiene pantalla.

## Informe de 30 canciones (retirado)

Era una prueba para comparar el BPM y la tonalidad detectados con los reales (sección «Diagnóstico técnico» de Analizar mi música).
Ya cumplió: se quitó con `InformeMusical.kt`, `pedirInforme`, `informe` y `compartirInforme`.

## Motor

- `nativeMetadatos` lleva `bpm` (número) y `tonalidad` (como la escribió el archivo).
- `nativeCancelarAnalisisBiblioteca` detiene solo el de la biblioteca; `nativeCancelarAnalisis`, solo el de ReplayGain.
  Al medir la canción que suena, `TurnoDeAnalisis` cancela el de la biblioteca, que repite esa canción después.
- **WavPack**: un bloque cuya suma no coincide da `PAQUETE_DANADO`, también al reproducir. Antes pasaba sin aviso.
- **Librerías nuevas**, con la versión fija en `Cargo.toml`:

| Librería | Versión | Licencia | Para |
|---|---|---|---|
| `nepantla-cuiclatl` | 0.5.0 (por hash) | Nuestra; su licencia, por escoger | BPM, tonalidad y calidad. Hasta la 0.34, `stratum-dsp` |
| `rusty-chromaprint` | 0.3.0 | MIT | Huella |

- **Cambiar de detector**: `analisis/musical.rs` define `DetectorMusical` (recibe mono a 44.1 kHz, devuelve BPM y tonalidad con su
  confianza). Solo `analisis/cuiclatl.rs` conoce la librería. Se escribe otro, se cambia `detector()` y se sube la versión de `BPM` y
  `TONALIDAD` en `ClaseAnalisis`: las canciones se vuelven a analizar y las correcciones a mano se quedan.

# Interfaz 1.2.0

## Modos de repetición

Media3 solo conoce tres; `ModoRepeticion` (`ModosRepeticion.kt`) tiene seis. El de verdad lo lleva `ReproductorNepantla.modo` y se cambia con
`fijarModo` (la app, por `AccionesReproductor.cambiarRepeticion`). A Media3 se le dice el más parecido.

| Modo | Media3 | Guardado en la cola |
|---|---|---|
| Hasta el final | `OFF` | 0 |
| Una y parar | `OFF` | 3 |
| Repetir lista | `ALL` | 2 |
| Continua | `OFF` | 4 |
| Repetir canción | `ONE` | 1 |
| Bucle | `ALL` | 5 |

- 0, 1 y 2 son las constantes de Media3 que ya guardaban las colas de antes: conservan su modo.
- **Una y parar**: no se prepara la siguiente; al terminar queda en pausa en ella, en 0:00.
- **Continua y Bucle**: al empezar la última de la fila se agrega el siguiente álbum (o las siguientes de Canciones, si la fila salió de ahí:
  `ORIGEN_CANCIONES`), en el orden elegido en Biblioteca, que queda fijo mientras dura la fila. Al cambiar de modo se quita lo agregado que
  aún no suena. Con la primera de la fila sonando, el álbum anterior (o las canciones de antes) se agrega antes de ella, y `currentMediaItemIndex`
  crece: así «anterior» no se queda ahí (0.35.1). Continua no pasa del primero de la biblioteca; Bucle va al último. Si no se volvió a él, se quita al
  cambiar de modo o al tocar el aleatorio. En una playlist son Hasta el final y Repetir lista.
- **Mezclado e infinito** (0.35.1, pedido por Andrew; `VentanaFila.kt`): la fila que ve Media3 lleva 8 por venir y 8 anteriores, y se corre con cada
  canción: un índice guardado deja de valer. Las demás esperan aparte, en su orden; se guardan con la cola y vuelven al apagar el aleatorio. Lo que
  agrega la persona y lo del candado no se esconde. ∞ empieza al sonar la primera tanda de parecidas: un álbum en orden se ve entero hasta ahí. Guardar
  la fila como lista guarda lo que se ve.

## Depuración

`Depuracion` (activa, grabación) y `ConsolaDepuracion`: lo que pasa por `DiagnosticoReproduccion.registrar` se ve ahí aunque no se grabe. Core no
mide cuánto tarda cada callback: se muestra cuántos frames pide.

«Exportar reporte» es `InformeDiagnostico.crear(contexto, cancion, carga, lineas, secciones)` y después `compartir`, con `DialogoExportar`. Para agregarle una
parte se pasa una `SeccionReporte(titulo, lineas)`. En `registrar`, el título de una canción va en `datos.cancion` (`cancionDe`), nunca en la descripción: solo
así se puede quitar. Los campos, en `app/ESQUEMA_DIAGNOSTICO_REPRODUCCION.md`.

Core conserva la última sesión al detenerse, así que hay foto aunque no suene nada: `momentoDelMotor(foto)` dice si está activo, en pausa o sin nada. En
pausa el búfer se queda como está y la velocidad de decodificación es «—»; sin nada en reproducción, también el búfer, la carga y la latencia.

## Conectar teléfonos

La interfaz solo habla con `ConexionTelefonos` (`ConectarTelefonos.kt`). `Telefonos.conexion` es `ConexionRed` (Nepantla Red): solo por la red local, con
seis dígitos o un QR. Lo que ya existe y falta conectar, y qué hace hoy cada bloque, está en `ESTADO-red.md`.

**Modo fiesta** (0.15.0): `Telefonos.conexion.fiesta` es un `ControlFiesta` (`ModoFiesta.kt`). `estado.propia` es la de este teléfono (código, QR, invitados, lo que suena, la fila, lo
que falta aprobar y los ajustes) y `estado.ajena`, la de otro en la que se está; `null` = no hay. La pantalla es `CapaFiesta`, sobre toda la app, y se abre con
`FiestaUI.abierta`.

- **Interruptores**: están encendidos mientras hay código (`codigoParaCompartir`, `codigoParaControlar`). El código cambia tras cada intento.
- **`cercanos`**: su `id` vale solo para `escucharDe` y `controlar`. El de `emparejados`, `invitados`, `biblioteca` y `controlando` es el del teléfono.
- **`mirar(si)`**: la pantalla lo llama al verse y al dejar de verse; mientras, se buscan teléfonos.
- **Código**: 6 dígitos (`limpiarCodigo`, `codigoCompleto`). La pantalla solo entrega códigos completos y nunca inventa uno.
- **`origenes`** (id de canción → teléfono): de ahí salen la etiqueta «De \<teléfono\>» y el filtro «Origen». La biblioteca compartida se mezcla con la
  local. Al desconectarse, la conexión quita esas canciones de `origenes` y de la biblioteca.
- **Mientras se controla**, la sesión de Media3 usa `ReproductorRemoto`: el `MediaController` de siempre muestra y maneja la fila del otro. Lo que Media3
  no conoce (modos, candado, ∞) se pide a `ReproductorEnUso.actual`, no a `ReproductorNepantla.activo`. Las canciones que solo están en el otro
  teléfono están en `DatosBiblioteca.porId`, y no en las listas.
- **Las canciones de otro teléfono** son `Cancion` normales, con id negativo (siempre el mismo), en todas las listas de `DatosBiblioteca`;
  `DatosBiblioteca.remotas` dice cuáles son. `RepositorioBiblioteca.propia` es lo de este teléfono, sin mezclar.
- **`controlando`**: mientras no es `null`, se ve «Controlando \<nombre\>» sobre el mini reproductor. `enviarAqui()` es «Enviar a este teléfono»: lo que
  suena allá sigue aquí, en la misma posición.

## Radio

`Radio.estaciones` (`Radio.kt`) son las de la persona, en su orden: `Radio.poner(e)` agrega o cambia, y `Radio.borrar(e)` quita (y la calla si suena). Trae
unas integradas (`ejemplo`), de México, Japón y Suiza, que se borran como las demás y no vuelven. `pais`, vacío si no se sabe. `enlaceDeRadio(texto)` da el enlace corregido, o `null` si no lo es.

`Radio.fuente` es `RadioNucleo`. `ahora` dice de qué estación es el estado (`estacion`); `ahora.de(e)` es lo que toca ver en la pantalla de `e`.

- **Estados:** `DETENIDA`, `CONECTANDO`, `EN_VIVO` y `SIN_CONEXION`, que trae el `motivo` para mostrarlo. Un corte se reconecta solo: vuelve a `CONECTANDO`, y
  a los cuatro intentos seguidos sin sonar 10 segundos se rinde. `enPausa`: se detuvo y se puede seguir, desde la app, la notificación o los audífonos.
- **Detener o quitar:** `pausar()` la calla y la deja en el mini y en la notificación (los botones, el temporizador y otra app). `detener()` además la quita.
- **En el mini reproductor** (`MiniReproductorRadio`) mientras `ahora.enMini`, en el lugar de la música: sin barra ni tiempos. Tocarla abre su pantalla;
  deslizar el cuadro de color la quita (`detener`), y deslizar el texto cambia de estación. Al quitarla vuelve la música, en pausa. Su pantalla se minimiza deslizándola hacia abajo,
  como la del reproductor (`HojaDeslizable`).
- **`titulo`** es el que manda la estación: sin él no se ve «Está sonando». Puede cambiar unos segundos antes de oírse. `formato`, solo si se sabe.
- **Con la música:** solo suena una. `escuchar` pausa la música y suelta su sesión de Core, sin tocar la cola; al dar play a la música, la radio se calla.
- **No pasa por el `MediaController` de la app:** ese sigue siendo la música. La radio tiene otra sesión de Media3 (`ReproductorDeRadio`) para la
  notificación, la pantalla de bloqueo y los audífonos.
- **El temporizador** calla lo que suene al cumplirse, música o radio.
- **Formatos:** MP3, AAC, HE-AAC (con Android), Vorbis, Opus y FLAC, por http o https, y listas `.m3u` y `.pls`. HLS (`.m3u8`) con AAC o MP3 (`FlujoHls.kt`); protegido (SAMPLE-AES, DRM), no.
- **Sonido:** pasa por Core con el remuestreador elegido, y por el ecualizador del dispositivo o el general. El ecualizador cambia sin cortes; el remuestreador, el
  volumen parejo y la salida de Avanzado se toman al abrir, así que al cambiarlos se vuelve a conectar sola (un corte breve). La velocidad no se aplica:
  llega al ritmo que se oye.

## Listas Estándar y Personalizadas

`Colecciones.avanzadas` guarda cuáles son «Avanzada» (sigue a la lista al renombrarla o borrarla). También cuenta como personalizada la que ya tenía
ecualizador (`AsignacionesEqSql.playlists()`). Su ecualizador se pone en la pantalla del EQ, con «Establecer a esta lista»; al guardarla como Simple se
quita la asignación, no el perfil.

Velocidad y tono, cambio de canción y volumen parejo propios: `Colecciones.sonido(nombre)` y `fijarSonido` (`SonidoDeLista`; `null` en una parte = usa el
general). Se guardan al guardar la lista, y como Simple se quitan.

- **Rigen** mientras suena una canción elegida desde esa lista (`playlistOrigen`). `AjustesAudio.sonidoDeLista` y `listaQueSuena` dicen lo que rige ahora;
  `tempoPedido`, `crossfadeS` y `modoRg` siguen siendo los generales. Con BitPerfect no se aplica nada.
- **Velocidad y tono** en el reproductor muestra `tempoElegido`: si la lista tiene los suyos, `cambiarTempo` cambia los de la lista.
- **Mezcla:** manda la de la canción que termina. «No mezclar dentro de un álbum» y la curva son siempre los generales.
- **De una velocidad a otra no se encadena:** si la siguiente de la fila lleva otra velocidad u otro tono, abre su propia sesión, con un silencio breve.

Con el ecualizador apagado (`PerfilEq.activo` en `false`) sus controles, los perfiles, «Importar» y «Restablecer» están bloqueados. Siguen el interruptor, a qué se aplica
y guardar.

## Apariencia

- **Color** (`PreferenciasVisuales.color`): Clásico, Vibrante (los dos, de la portada) o Sistema (Android 12 o más, igual en todas las pantallas). La **intensidad**
  (`.intensidad`: Suave, Fiel, Vivo) vale en los dos primeros. Con un tema puesto no se pueden cambiar.
- **Letra** (`PreferenciasVisuales.letra`): Google Sans, de fábrica, o la del sistema. Llega sola por `MaterialTheme.typography`: no se pone `fontFamily` a mano.
- **Temas** (`TemasUsuario.elegido`; `null`, de fábrica: «Nepantla Expresive»): los colores, la letra y las formas llegan solos por `MaterialTheme`. Una tarjeta con esquinas propias usa
  `esquina(24)` en vez de `24.dp`. Una pantalla que calcule su fondo mira antes `fondoDeTema(oscuro)`, y su acento, `acentoDeTema(oscuro)`. El formato, en `FORMATO_NEPTEMA.md`.
  El acomodo del reproductor, el mini y la barra de abajo está en `elegido.reproductor`, `.mini` y `.navegacion` (`null` en una propiedad: como viene). Lo de Inicio,
  las listas y la notificación, en `.inicio`, `.biblioteca` y `.notificacion`. Las pestañas se piden con `pestanasDeTema`, `nombreDePestana` y `pestanasEscondidas`, no con
  `Pestana.entries`: así Ajustes nunca se pierde. Para ir a una que puede no estar en la barra, `EstadoUI.pestanaPedida`. Una fila de lista mira `estiloDeFilas()`. Para cambiar
  de tema desde una pantalla, `CambioDeTema.con(context) { … }`: hace el cambio y lo anima.
- **Animaciones** (`EscalaAnimaciones`): apagadas, la escala de duración de Compose es 0 en toda la app y `RelojAnimacion` no avanza. Encendidas, se
  respeta la del sistema. Una animación nueva hecha con Compose no necesita nada más.
- **Mostrar al ajolote** (`PreferenciasVisuales.ajolote`): todo dibujo de la mascota debe mirarlo.

## Portada animada (`cover.mp4`)

- `rememberVideoPortada(id)` da el video de la carpeta de la canción, o `null` si no hay, si no se puede ver o con «Animaciones» apagadas (también con
  «Quitar animaciones» de Android). Álbum y Reproductor ponen encima `VideoDePortada`; sin video, la portada normal.
- **Alcance**: las carpetas elegidas en Ajustes y, fuera de ellas, lo que Android indexó junto a la canción. Eso último pide `READ_MEDIA_VIDEO` desde
  Android 13. No se pide al abrir la app: solo con «Permitir portadas animadas», en Apariencia.
- **Un cuadro a la vez** (`pasoDelCuadro`): el siguiente se manda cuando la vista ya tomó el anterior (`onSurfaceTextureUpdated`); si no llega a tiempo
  se salta. `alCubrir` avisa que el video ya tapa la portada, que entonces no se dibuja (`Modifier.salvo`).
- **Un solo decodificador** (`MotorVideoPortada`), solo con la pista de video: nunca abre una salida de audio. Dibuja en la última pantalla que lo pidió y
  conserva el punto al cambiar de una a otra. Con la app fuera de la vista no decodifica.

## Ajustes

- **Páginas** (`SeccionAjustes`, en `PantallaAjustes.kt`): cada una dice su grupo, si solo se ve en Avanzado y de qué página cuelga (`padre`).
  `gruposDeAjustes` arma el inicio. Avanzado es también `ModoAudio.AVANZADO`; la primera vez se avisa (`acepto_avanzado`).
- **Piezas** (`ComponentesAjustes.kt`): `IconoEnContenedor`, `GrupoOpciones` (píldoras; las que no existen dicen «pronto»), `TarjetaFuncion`,
  `TarjetaAjolote` y `DialogoPregunta`. Una función nueva va en una de ellas, no suelta.
- **Espacios**: entre bloques va `MARGEN_DE_BLOQUE` (lo ponen las piezas, no la página) y dentro de una tarjeta, 16 dp.
- **Volver a analizar**: `AnalizadorBiblioteca.olvidarLoHecho` marca toda la música como pendiente (después, `iniciar`) y `repetirUna` hace una sola,
  ahora mismo. Lo de antes vale mientras se rehace y las correcciones a mano se quedan.
- **Estilos de sonido** (`EstiloSonido`): Exacto = Automático; Cálido = Manual con SoXR Muy alta y fase mínima; Flexible = Manual con Rubato Sinc.
  En Manual la fase sigue siendo lineal, salvo cuando lo elegido es exactamente Cálido (`esCalido`). Si no hay que remuestrear, los tres suenan igual.
- **Mis dispositivos** sale de `PerfilesSalida.todas`: las salidas por las que ya sonó música. Al tocar una, «Ecualizador de este dispositivo».
- **Ecualizador**: ver abajo.
- **Acerca de**: al cambiar de versión de Symphonia hay que actualizar `VERSION_SYMPHONIA` (lo comprueba `AcercaTest`), y al añadir o
  subir una dependencia, los créditos, que llevan su versión. Cada parte de Nepantla tiene su número: [ESTADO-versiones.md](ESTADO-versiones.md). Las novedades están en `NOVEDADES`.

## Ecualizador

`PantallaEcualizador(destino, …)` es la misma para los dos diseños: sin `destino`, el general (Global, Esta pista, Álbum); con él, el de una lista o una
canción (`DestinoEq`), o el de un dispositivo. Solo arma el perfil v1 de `PerfilEq.kt`. Precedencia: playlist > canción > álbum > dispositivo > global.

- **Borradores** (`EqBorradores.kt`): lo que se mueve es un `BorradorEq` de su `ObjetivoEq`, en memoria y en la tabla `eq_borrador`; el perfil solo cambia al
  guardar. En su nivel va antes que el perfil asignado (`eqConBorradores`). `suena = false`: el de una lista o canción sin establecer; solo se oye al ajustarlo.
- **Se oye al instante** (`AlmacenEq.escuchar`): mientras se mueve algo, lo que suena usa ese ajuste aunque le toque otro EQ. Al salir, cambiar de nivel o pasar a
  segundo plano vuelve el suyo. El reproductor junta los cambios seguidos (60 ms), como antes.
- **Guardar perfil** (`EdicionEq.guardar`): con el mismo nombre lo actualiza; con otro crea uno. Nunca pisa el de otro nombre.
- **Establecer** (`EdicionEq.establecer`): crea un perfil con el nombre de la lista o la canción y lo recuerda en `eq_propio`; después actualiza ese, también si
  se había quitado con «Usar el general». Si el nombre es de otro perfil, «Rock (lista)». Un perfil elegido sin cambios se asigna tal cual, sin copiarlo.
- **El global de Core** se pone con `sincronizarGlobalEq` después de guardar, asignar o borrar.
- **Por dispositivo** (25 dic 2026): ocupa el lugar del global mientras suena por esa salida. La clave es `claveSalida`, en la tabla `eq_dispositivo`.
  `DetectorSalida.detectar` avisa la salida a `AlmacenEq.fijarSalida`, y la canción que suena y la siguiente se recalculan. Se pone en Perfil › Mis dispositivos o al
  guardar un perfil del global («Usar en»). Si Android no dice por dónde suena (antes de Android 13), vale el global.
- **`LocalEcualizarCancion`** abre el EQ de una canción desde cualquier menú. Las de carpetas elegidas (id negativo) ya pueden tener el suyo.

# Motor dsp-64

## Medidor de consumo

`Consumo` (`MedidorConsumo.kt`), en Nepantla Depuración › Consumo. Es para comparar dos APK.

- **Se observa**: `estado` (`APAGADO`, `ESPERANDO`, `ASENTANDO`, `MIDIENDO`), `aviso` (por qué se perdió o no se guardó la última; `null` = nada) y
  `mediciones` (las 20 últimas, la más nueva primero). **Órdenes**: `preparar()`, `detener()` y `borrar()`. Textos: `textoMedicion` y `detalleMedicion`.
- Empieza sola un minuto después de que suene, sin cargador y con la pantalla apagada. Termina a la hora, o antes si algo de eso cambia.
- La CPU es la de la app, con sus hilos. La batería es la de todo el teléfono; `null` si el teléfono no tiene contador de carga.

## Ahorro para teléfonos modestos (0.32.0)

`AjustesAudio.ahorro` y `cambiarAhorro(valor)`; clave `ahorro_modesto`, apagado de fábrica. Está en Motor y mezcla.

- Encendido, el motor recibe SoXR Alta donde esté elegida Muy alta (`conAhorro`), y DSD ligero con sus filtros en 32 bits.
- `AjustesAudio.remuestreo` sigue siendo lo elegido. Lo que se manda al motor es `remuestreoDelMotor`, y la cadena real dice «SoXR Alto».
- El remuestreo cambia en la canción que suena. Lo de DSD, en la siguiente que se abra.

## Una sola conversión (0.32.0)

- El búfer lleva f64 (`motor/src/salida/bufer.rs`) y el callback convierte al entregar, con los fundidos y el dither ya hechos.
- El formato que se entrega y los campos del informe no cambian. A 24 bits ya no se redondea dos veces.
- **Dither** si algo cambia las muestras, o si no caben exactas: a 16 bits, TPDF con noise shaping; a 24, TPDF. La lista de conversiones lo dice («Entero 16 con dither TPDF
  y noise shaping», «Entero 24 con dither TPDF», «Entero 24 exacto»).
- El medio paso se redondea alejándose del cero en los dos sentidos (antes, siempre hacia arriba).
- **La fase y el filtro empinado de SoXR no se aplicaban** hasta la 0.31.0: la fase mínima (el estilo Cálido) usaba otro motor de libsoxr, de 32 bits.

## Ecualizador gráfico de 12 bandas (0.32.0)

- `BANDAS_GRAFICO_EQ` es 12 y `CENTROS_GRAFICO_EQ` va de 25 Hz a 14 kHz, con `Q_GRAFICO_EQ` = 1.71. Son los de Core; lo comprueba `PerfilEqTest`.
- Un perfil de 10 bandas ya no se lee (desde la app 0.12.1).
- Core rechaza cualquier otra cantidad (`BANDAS_NO_ADMITIDAS`).

## Crossfeed para audífonos (0.32.0)

- `AjustesAudio.crossfeed` y `cambiarCrossfeed(nivel)` (`NivelCrossfeed`: `APAGADO`, `SUAVE`, `MEDIO`, `FUERTE`); clave `crossfeed`, apagado de fábrica.
- Solo se manda a Core si la salida son audífonos (`crossfeedVigente`) y sin BitPerfect. Se revisa cada vez que se detecta la salida.
- `Audifonos.fijar(clave, si)` marca una salida; `esAudifonos(clave, marca)` dice qué cuenta. Las marcas no entran en la copia de seguridad.
- Un cambio se oye cuando termina lo que ya estaba en el búfer: 1 s o menos.

## Efectos de sonido y fundido al pausar (motor 0.42.0, app 0.23.0)

- `AjustesAudio.efectos` (`EfectosSonido`: `fundidoPausa`, `balance` de −100 a 100, `mono`, `compresor`, `ancho` y `reverberacion` de 0 a 100, `sala`) y
  `cambiarEfectos(e)`, que lo guarda y lo manda a Core. De fábrica solo está el fundido, corto (250 ms).
- Con `AjustesAudio.bitPerfect` no rige ninguno (`efectosVigentes`). Los demás se oyen como el crossfeed: 1 s o menos.
- `MotorNepantla.pausar(pausa, deGolpe)`: `deGolpe` se salta el fundido (se fueron los audífonos o el DAC).
- `CatalogoAudifonos.leer(lineas)` lee `assets/audifonos.txt`; `buscar(texto)` da los modelos, y `MedicionAudifonos.ajuste()`, el perfil paramétrico.

# Interfaz 1.3.0

## Nepantla Red en la interfaz

- **Pantalla**: `PantallaConectar.kt`. Todo sale de `EstadoTelefonos`, y cada botón es una orden de `ConexionTelefonos`.
- **Menús**: `opcionesDeRed(canciones, estado)` dice qué se puede hacer (enviar, guardar, conservar) y `tarjetasDeRed` lo dibuja. El álbum y la selección abren
  `HojaOtroTelefono`. Con álbumes enteros van también sus imágenes y sus `.cue`.
- **Etiquetas**: `EtiquetaDeRed(ids)` dice «De <teléfono>», «Temporal» y «Disponible en…», también en la fila. Lee `LocalOrigenes` y `LocalMarcasRed`.
- **Volumen**: `EstadoReproductor.volumenRemoto` es el del teléfono que se controla (`null` = suena este). `ControlVolumen` lo usa solo. Se cambia con su `fijar`, nunca con
  `MediaController.setDeviceVolume`: si se conectó antes de empezar a controlar, no hace nada.
- **QR**: `HojaLectorQr` lo lee; `NepantlaApp` pregunta antes de aceptarlo, venga de la cámara o de un enlace.

## PlaylistDJ (experimento)

La consola no es el reproductor y no pasa por Media3: `ConsolaDj` habla con `MotorConsola`, y se abre en `ActividadConsola`. Qué hace y qué falta, en
[ESTADO-dj.md](ESTADO-dj.md).

---

## Visualizadores (motor 0.41.0)

- `MotorNepantla.visual(si)`: encendido, Core mide lo que suena. Se apaga al cerrar el visualizador y con la app detrás. No cambia el sonido.
- `MotorNepantla.cuadroVisual(destino)`: llena un `FloatArray(NUMEROS_VISUALES)` con lo que se oye **ahora**, ya descontado el retraso de la salida. Se puede llamar en cada cuadro
  de la pantalla. `false` = no suena nada (pausa, sin sesión, o recién encendido: tarda hasta 1 s), y no toca el arreglo.
- El orden: volumen medio izquierdo y derecho (RMS, 1.0 = 0 dBFS), máximo izquierdo y derecho, graves (0 a 1, contra lo más fuerte de los últimos segundos), BPM estimado (`NaN` = no se
  sabe) y 24 bandas de 45 Hz a 16 kHz (0 a 1).
- `MusicaVisible` le da movimiento a eso: es lo que leen los dibujos. `empuje` sigue lo elegido en `AjustesVisual.fuente` (graves, voz o general).
- `EstadoReproductor.enOtroTelefono`: se controla otro teléfono y aquí no suena nada. `volumenRemoto` no lo dice: también existe con el USB exclusivo.

## El video de la canción (interfaz 0.22.0)

- `rememberVideoDeCancion(estado)`: el video que va junto a la canción que suena, o `null`. `VideoDeCancion(video, estado)` lo dibuja y sigue a la música.
- No pasa por Core ni abre una salida de audio: solo lee `progreso`, `duracionMs`, `reproduciendo` y `velocidad` de `EstadoReproductor`. Hay un único decodificador de video para toda
  la app, el de `cover.mp4`.
