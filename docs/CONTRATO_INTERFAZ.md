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
