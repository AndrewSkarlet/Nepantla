# Diagnóstico de reproducción — esquema 5

Informe público que se graba desde la etiqueta de formato del reproductor
(«Grabar sesión»). Vive en `files/diagnostico_reproduccion` (máx. 40) y no se
mezcla con el historial del Laboratorio (`files/historial_motor`, esquema 3).

## Estructura

| Campo | Qué es |
|---|---|
| `schema_version` | `5` (los de esquema 4 se migran al leerlos: `migrado_desde: 4`) |
| `tipo` | `NEPANTLA_DIAGNOSTICO_REPRODUCCION` |
| `inicio`, `fin`, `zona_horaria` | Reloj de pared (ISO 8601) |
| `aplicacion` | paquete, versión, `version_interfaz`, `commit_git`, `version_motor`, `version_media3` |
| `dispositivo`, `audio_android` | Igual que el esquema 3 (piezas comunes) |
| `privacidad` | `nombres_incluidos`, `rutas_incluidas: false`, `audio_incluido: false` |
| `motor_inicial`, `motor_final` | `NEPANTLA_CORE` o `EXOPLAYER` |
| `cancion` | Canción al empezar (se oculta al exportar sin nombres) |
| `instantanea_inicial`, `instantanea_final` | Ver abajo (`final` es `null` si la grabación se recuperó) |
| `estadisticas_grabacion` | duración, eventos guardados/descartados, advertencias o errores descartados, informativos desplazados, fallos de escritura, líneas ilegibles, `recuperado` |
| `eventos[]` | ver «Eventos (esquema 5)» |

## Instantánea (común a ambos motores)

`motor_activo`, `archivo`, `decodificador`, `motor`, `remuestreador`, `salida`.
Cada motor llena solo lo que de verdad informa; el resto es `null`
(«No disponible» en pantalla). Nunca se copian datos de un motor al otro.

- **Nepantla Core**: sale de `MotorNepantla.estado()` (foto del motor). Agrega `sesion_motor` y `estado_motor`.
- **ExoPlayer** (solo en informes anteriores a 0.13.0; ver «Esquema 6»): salía de `AnalyticsListener`
  (`Format` de entrada, nombre del decodificador, `AudioSink.AudioTrackConfig`, subdesbordamientos y
  errores) y agregaba `salida.offload`, `salida.tunneling` y `estadisticas`. No exponía remuestreo,
  dispositivo, modo compartido ni ráfaga. La capacidad del búfer en frames y la latencia se *calculaban*
  del tamaño en bytes (solo salida PCM).

## Privacidad

Todo lo identificable (título, artista, nombre de archivo) vive en objetos `cancion`;
`InformeReproduccion.paraCompartir(..., incluirNombres = false)` los reemplaza por
`{"oculta": true}`. Nunca se guardan rutas, audio ni nombres comerciales de dispositivos.

## Eventos (esquema 5)

Cada evento: `t_ms` (ms desde que empezó la grabación, reloj monotónico), `origen`, `motor`,
`sesion`, `pista`, `nivel`, `categoria`, `codigo`, `descripcion`, `datos` (contexto técnico).

| Campo | Valores |
|---|---|
| `origen` | `USUARIO` (acción manual), `SISTEMA` (Android: foco, dispositivos), `MOTOR` (lo que el motor observa), `AUTOMATICO` (lo que el reproductor hace solo), `APLICACION` (la app y la grabación) |
| `motor` | `NEPANTLA_CORE`, `EXOPLAYER` o `null` |
| `sesion` | sesión de Nepantla Core o `null` |
| `pista` | `media_id` de la canción o `null` (el token del motor va en `datos.token_pista`) |

Quién originó algo y qué motor lo informó son campos distintos: un subdesbordamiento es
`origen: MOTOR, motor: NEPANTLA_CORE`; una transición gapless es `origen: AUTOMATICO, motor: NEPANTLA_CORE`.

### Catálogo principal

| Código | Origen | Notas |
|---|---|---|
| `CAMBIO_PISTA_USUARIO` / `SEEK_USUARIO` / `PAUSA_USUARIO` / `REANUDACION_USUARIO` | USUARIO | `SEEK_USUARIO` solo dentro de la misma canción (un salto a otra ya es cambio de pista) |
| `PAUSA_SISTEMA` / `REANUDACION_SISTEMA` | SISTEMA | foco de audio, audífonos desconectados |
| `DISPOSITIVO_CONECTADO` / `DISPOSITIVO_DESCONECTADO` | SISTEMA | |
| `CAMBIO_PISTA_AUTOMATICO` / `REPETICION_AUTOMATICA` / `FIN_DE_COLA` / `PAUSA_AUTOMATICA` | AUTOMATICO | |
| `PREPARACION_PISTA_SIGUIENTE` / `PREPARACION_PISTA_COMPLETADA` / `PREPARACION_CANCELADA` | AUTOMATICO | del motor; `ms_preparacion` medido |
| `TRANSICION_INICIADA` / `TRANSICION_COMPLETADA` / `TRANSICION_FALLIDA` | AUTOMATICO | `tipo`, `continuidad`, `bit_perfecta`, `corte_medido_ms` |
| `CAMBIO_DECODIFICADOR` / `RECONFIGURACION_FORMATO` / `REINICIALIZACION_BACKEND` | AUTOMATICO | |
| `CODEC_NO_SOPORTADO` / `ARCHIVO_CORRUPTO` / `ARCHIVO_INCOMPLETO` (cortado: sonó lo legible) / `ERROR_LECTURA` / `ERROR_INICIALIZACION_DECODIFICADOR` / `ERROR_DECODIFICACION` / `ERROR_SALIDA_AUDIO` | MOTOR | causa del error de una pista; `datos.fase`, `datos.intentos_previos` |
| `REINTENTO` / `SALTO_AUTOMATICO_POR_ERROR` / `CONTINUACION_COLA` / `COLA_DETENIDA` / `REAPERTURA_SALIDA` | AUTOMATICO | qué se hizo después |
| `ERROR_FATAL_MOTOR` | MOTOR | el motor falló sin una pista culpable |
| `CAMBIO_MOTOR_USUARIO` / `CAMBIO_MOTOR_AUTOMATICO` / `COLA_TRANSFERIDA` | USUARIO / AUTOMATICO / APLICACION | |
| `SUBDESBORDAMIENTO_BUFER` / `SUBDESBORDAMIENTO_SISTEMA` / `SUBDESBORDAMIENTO` | MOTOR | Core: motor / AAudio (XRun); en informes anteriores a 0.13.0, ExoPlayer: AudioTrack |

Medido / informado / no disponible: las cifras con `fuente_medicion` las midió el motor (relojes o
contadores del callback); los estados (`estado_decodificador`, `remuestreo`) los informa el motor;
lo que nadie informa va en `null`.

### Ejemplo (transición gapless)

```json
{"t_ms": 183402, "origen": "AUTOMATICO", "motor": "NEPANTLA_CORE", "sesion": 12, "pista": "1043",
 "nivel": "INFO", "categoria": "MOTOR", "codigo": "TRANSICION_COMPLETADA",
 "descripcion": "Transición gapless: la salida no se interrumpió",
 "datos": {"token_pista": 31, "motor": {"tipo": "GAPLESS", "continuidad": "CONTINUA",
   "subdesbordamientos_motor_durante": 0, "bit_perfecta": true, "retraso_deteccion_frames": 216,
   "fuente_medicion": "contadores del callback (frames consumidos y faltantes)"}}}
```

### Ejemplo (Opus no soportado y recuperación)

```json
{"t_ms": 2210, "origen": "MOTOR", "motor": "NEPANTLA_CORE", "sesion": 12, "pista": "2201", "nivel": "ERROR",
 "categoria": "ERROR_PISTA", "codigo": "CODEC_NO_SOPORTADO",
 "descripcion": "Symphonia 0.6.1 no tiene decodificador para Opus",
 "datos": {"fase": "PREPARACION", "codigo_motor": "CODEC_NO_SOPORTADO", "token_pista": 32, "intentos_previos": 0}}
{"t_ms": 2211, "origen": "AUTOMATICO", "motor": "NEPANTLA_CORE", "sesion": null, "pista": "2201", "nivel": "ADVERTENCIA",
 "categoria": "RECUPERACION", "codigo": "SALTO_AUTOMATICO_POR_ERROR", "descripcion": "Se salta «Tono» (CODEC_NO_SOPORTADO)",
 "datos": {"causa": "CODEC_NO_SOPORTADO", "fase": "PREPARACION", "intentos_previos": 0}}
```

### Migración desde el esquema 4

`origen` del 4 → 5: `NEPANTLA_CORE` → `MOTOR` + `motor: NEPANTLA_CORE`; `EXOPLAYER` → `MOTOR` + `motor: EXOPLAYER`;
`SISTEMA` → `SISTEMA`; `APP` → `APLICACION` (el esquema 4 no distinguía al usuario de lo automático, así que
no se adivina). `sesion` y `pista` se rescatan de `datos` cuando existen. El valor original queda en `origen_v4`.
El archivo guardado no se modifica; la migración se hace al leerlo o exportarlo.

## Instantánea: transición entre pistas

`transiciones`: `siguiente` (`NINGUNA`/`PREPARANDO`/`LISTA`/`FALLIDA`), `ms_preparacion`, `ultima_tipo`,
`ultima_continuidad`, `ultima_bit_perfecta`, `ultima_corte_ms`, `ultima_subdesbordamientos`,
`metadatos_gapless`, `retardo_codificador_frames`, `relleno_codificador_frames`.
En informes anteriores a 0.13.0 grabados con ExoPlayer todo es `null` (Media3 encadenaba por su cuenta y
no lo informaba).

## Esquema 6 (0.13.0)

Nepantla Core es el único motor: ExoPlayer se retiró. Ya no hay instantáneas `desdeExo`, eventos de
`AnalyticsListener` ni `onPlayerError` de ExoPlayer, y `motor_inicial` siempre es `NEPANTLA_CORE`. Los
campos no cambian: un informe del esquema 5 se lee igual (`migrar()` solo sube el número y anota
`migrado_desde`) y `EXOPLAYER` se sigue reconociendo en informes viejos.

Desde 0.13.0 (punto D), sin cambiar el número de esquema: `salida.exclusivo_pedido` es `null` (Core ya
no pide modo exclusivo ni lo informa; `salida.modo` y `exclusivo_real` siguen diciendo lo que aceptó
AAudio). El informe de diagnóstico ya no agrega `audio_android.dispositivos_salida` (la lista de
AudioDeviceInfo; la mide la Sonda) y el texto ya no dice «MMAP no consultable» ni «DAC físico NO
verificado»; los informes viejos que los traen se siguen leyendo.

Desde 0.20.0, sin cambiar el número de esquema: las instantáneas (`instantanea_inicial`,
`instantanea_final` y los eventos `INSTANTANEA_CANCION`) llevan `dsd` si la pista que suena es DSD:
`tasa`, `frecuencia_dsd`, `frecuencia_salida`, `modo` (`normal` / `ligero`), `precision` (`f64` /
`f32`), `factor_tiempo_real_promedio`, `factor_tiempo_real_min`, `subdesbordamientos_motor` y
`subdesbordamientos_backend`. Las cifras son de esa pista, no de la sesión. En los demás formatos el
campo no está.
