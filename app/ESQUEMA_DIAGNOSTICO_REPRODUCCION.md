# Diagnóstico de reproducción — esquema 4

Informe público que se graba desde la etiqueta de formato del reproductor
(«Grabar sesión»). Vive en `files/diagnostico_reproduccion` (máx. 40) y no se
mezcla con el historial del Laboratorio (`files/historial_motor`, esquema 3).

## Estructura

| Campo | Qué es |
|---|---|
| `schema_version` | `4` |
| `tipo` | `NEPANTLA_DIAGNOSTICO_REPRODUCCION` |
| `inicio`, `fin`, `zona_horaria` | Reloj de pared (ISO 8601) |
| `aplicacion` | paquete, versión, `version_interfaz`, `commit_git`, `version_motor`, `version_media3` |
| `dispositivo`, `audio_android` | Igual que el esquema 3 (piezas comunes) |
| `privacidad` | `nombres_incluidos`, `rutas_incluidas: false`, `audio_incluido: false` |
| `motor_inicial`, `motor_final` | `NEPANTLA_CORE` o `EXOPLAYER` |
| `cancion` | Canción al empezar (se oculta al exportar sin nombres) |
| `instantanea_inicial`, `instantanea_final` | Ver abajo (`final` es `null` si la grabación se recuperó) |
| `estadisticas_grabacion` | duración, eventos guardados/descartados, advertencias o errores descartados, informativos desplazados, fallos de escritura, líneas ilegibles, `recuperado` |
| `eventos[]` | `t_ms` (desde el inicio, reloj monotónico), `categoria`, `nivel` (`INFO`/`ADVERTENCIA`/`ERROR`), `origen` (`APP`/`SISTEMA`/`NEPANTLA_CORE`/`EXOPLAYER`), `codigo`, `descripcion`, `datos` |

## Instantánea (común a ambos motores)

`motor_activo`, `archivo`, `decodificador`, `motor`, `remuestreador`, `salida`.
Cada motor llena solo lo que de verdad informa; el resto es `null`
(«No disponible» en pantalla). Nunca se copian datos de un motor al otro.

- **Nepantla Core**: sale de `MotorNepantla.estado()` (foto del motor). Agrega `sesion_motor` y `estado_motor`.
- **ExoPlayer**: sale de `AnalyticsListener` (`Format` de entrada, nombre del decodificador,
  `AudioSink.AudioTrackConfig`, subdesbordamientos y errores). Agrega `salida.offload`,
  `salida.tunneling` y `estadisticas`. No expone remuestreo, dispositivo, modo compartido ni ráfaga.
  La capacidad del búfer en frames y la latencia se *calculan* del tamaño en bytes (solo salida PCM).

## Privacidad

Todo lo identificable (título, artista, nombre de archivo) vive en objetos `cancion`;
`InformeReproduccion.paraCompartir(..., incluirNombres = false)` los reemplaza por
`{"oculta": true}`. Nunca se guardan rutas, audio ni nombres comerciales de dispositivos.
