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
