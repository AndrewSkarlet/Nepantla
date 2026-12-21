# Inventario de ExoPlayer y Media3 (rama `motor/0.13.0`)

Solo inventario: no se tocó código. Base: `main` en `44b94f5` (fusión de `motor/0.12.0`).
Las líneas son las de esa base.

## 1. Hallazgo principal: no hay "dos reproductores", hay una carcasa Media3

Nepantla Core **no reemplaza a Media3: vive dentro de él**. `ReproductorNepantla`
(`ReproductorNepantla.kt:39`) es un `SimpleBasePlayer` de Media3 que traduce cada orden a
llamadas JNI al motor en Rust. Toda la cadena de la app (`MediaSession` → notificación →
pantalla de bloqueo → `MediaController` de la interfaz) habla la interfaz `Player` de Media3,
y el motor que haya detrás es intercambiable.

Consecuencia: "sacar ExoPlayer" son en realidad **tres cosas distintas**:

| Pieza | Artefacto | ¿Se puede quitar? |
|---|---|---|
| `ExoPlayer` (el reproductor y su `AudioTrack`) | `media3-exoplayer` | **Sí**, es lo que se retira |
| La interfaz `Player` / `SimpleBasePlayer` / `MediaItem` / `PlaybackParameters` | `media3-common` | **No**: Core está construido sobre ella |
| `MediaSession`, `MediaSessionService`, `MediaController`, notificación | `media3-session` | **No** (categoría C): es lo que da notificación, bloqueo, Bluetooth |

Así que la meta realista es: **quitar `media3-exoplayer`, conservar `media3-common` y
`media3-session`**. Quitar también la fachada Media3 sería otro proyecto (reescribir sesión,
notificación y comandos externos a mano) y no está en este alcance.

Otros hechos del estado actual:

- Core **ya es el predeterminado** (`CalidadAudio.kt:198`, `PreferenciasMotor.kt:12`). ExoPlayer
  hoy solo suena en dos casos: el usuario lo elige en Ajustes, o el `.so` nativo no cargó
  (`CalidadAudio.kt:203`, `PlaybackService.kt:51`).
- ExoPlayer **es el único lugar donde existen velocidad y tono** (`HojasReproductor.kt:446`).
- El motor nativo se compila **solo para `arm64-v8a`** (`app/build.gradle.kts:140`). Cualquier
  dispositivo/emulador x86 o ARM de 32 bits hoy cae a ExoPlayer; sin él, esa app no reproduciría nada.

## 2. Tabla de usos

Esfuerzo: **B**ajo (< ½ día, mecánico) · **M**edio (1–3 días, lógica o pruebas) · **A**lto (> 3 días o riesgo de audio).
Categoría: **A** Core ya lo cubre (borrar el uso de ExoPlayer) · **B** falta en Core · **C** se queda en Media3 (sesión), conectar a Core.

### 2.1 Dependencias, manifiesto, documentación

| # | Archivo:línea | Qué hace | Cat. | Esf. |
|---|---|---|---|---|
| 1 | `app/build.gradle.kts:107` | `media3-exoplayer:1.11.1` | **A** (se borra al final) | B |
| 2 | `app/build.gradle.kts:108` | `media3-session:1.11.1` | **C** | – |
| 3 | `app/build.gradle.kts:134` (comentario) | "la app funciona con ExoPlayer" sin Rust | A (actualizar texto) | B |
| 4 | `AndroidManifest.xml:33-40` | `PlaybackService` como `MediaSessionService`, `foregroundServiceType="mediaPlayback"` | **C** | – |
| 5 | `AndroidManifest.xml:6-8` | permisos `FOREGROUND_SERVICE` / `_MEDIA_PLAYBACK` | **C** | – |
| 6 | `README.md:10` | "sin Rust la app funciona con ExoPlayer" | A (actualizar texto) | B |
| 7 | `motor/GAPLESS.md:86-90` | sección "ExoPlayer" | A (actualizar texto) | B |
| 8 | `app/ESQUEMA_DIAGNOSTICO_REPRODUCCION.md` (líneas 14, 17, 30, 49, 71, 102, 112) | esquema con `EXOPLAYER` y `version_media3` | A (versionar el esquema) | M |

### 2.2 Servicio y sesión (`PlaybackService.kt`)

| # | Archivo:línea | Qué hace | Cat. | Esf. |
|---|---|---|---|---|
| 9 | `PlaybackService.kt:20` | `MediaSessionService` | **C** | – |
| 10 | `PlaybackService.kt:40-49` | `MediaSession.Builder` + `CacheBitmapLoader` + `setSessionActivity` | **C** | – |
| 11 | `PlaybackService.kt:44` | `DataSourceBitmapLoader` (viene de `media3-datasource`, **transitivo de exoplayer**) | **C** con riesgo (ver §5) | M |
| 12 | `PlaybackService.kt:136` | `onGetSession` | **C** | – |
| 13 | `PlaybackService.kt:70-71` | `crearReproductor()` elige Core o Exo | A (queda solo Core) | B |
| 14 | `PlaybackService.kt:81-113` | `cambiarMotor()` en vivo (copia cola y posición entre motores) | A (se borra con la preferencia) | B |
| 15 | `PlaybackService.kt:115-133` | `crearExo()`: `ExoPlayer.Builder`, `AudioAttributes`, foco de audio, `setHandleAudioBecomingNoisy` | A (Core ya lo hace, ver §3) | B |
| 16 | `PlaybackService.kt:51-55` | caída automática a ExoPlayer si el `.so` no cargó | **B** (¿qué pasa sin motor?) | M |
| 17 | `PlaybackService.kt:56`, `:140` | gancho `alCambiarMotor` | A | B |
| 18 | `PlaybackService.kt:153-209` | `RecuperacionExo`: política de errores para ExoPlayer | A (Core tiene la suya, `ReproductorNepantla.kt:466-519`) | B |

### 2.3 Core como `Player` de Media3 (`ReproductorNepantla.kt`)

| # | Archivo:línea | Qué hace | Cat. | Esf. |
|---|---|---|---|---|
| 19 | `ReproductorNepantla.kt:39` | `SimpleBasePlayer`: Core expuesto como `Player` | **C** (es el puente) | – |
| 20 | `:743-780` | `getState()`: comandos disponibles, playlist, estado, `AudioAttributes` | **C** | – |
| 21 | `:783-901` | `handleSetMediaItems/Add/Move/Remove/Prepare/SetPlayWhenReady/Seek/Repeat/Shuffle/Stop` | **C** | – |
| 22 | `:903-918` | `handleRelease` | **C** | – |
| 23 | `:744-751` | **No** declara `COMMAND_SET_SPEED_AND_PITCH` ni expone `PlaybackParameters` | **B** | A |

### 2.4 Interfaz y cliente (`MainActivity`, `Musica`, hojas)

| # | Archivo:línea | Qué hace | Cat. | Esf. |
|---|---|---|---|---|
| 24 | `MainActivity.kt:17-18, 227-232` | `MediaController` + `SessionToken` hacia el servicio | **C** | – |
| 25 | `MainActivity.kt:3, 97-101` | `PlaybackParameters` → `controller.setPlaybackParameters` (velocidad/tono) | **B** (Core lo ignora) | A (con #23) |
| 26 | `MainActivity.kt:14-16, 68-93, 168-205` | `MediaItem`, `MediaMetadata`, `Player.REPEAT_*`, siguiente/anterior/aleatorio/mover/saltar | **C** (interfaz `Player`, se queda) | – |
| 27 | `MainActivity.kt:127-133` | `onNewIntent` / `ACCION_ABRIR_REPRODUCTOR` desde la notificación | **C** | – |
| 28 | `Musica.kt:50-51, 286` | `estado.velocidad/tono` y `fijarVelocidadTono` | **B** (depende de #23) | B |
| 29 | `HojasReproductor.kt:373-410` | `AjusteVelocidad`: rampa de 16 pasos × 30 ms que llama `setPlaybackParameters` | **B** (la rampa por JNI cada 30 ms puede ser demasiado) | M |
| 30 | `HojasReproductor.kt:444-450` | aviso "Disponible con ExoPlayer…" y controles bloqueados con Core | **B** (se borra cuando Core lo implemente) | B |
| 31 | `HojasReproductor.kt:164, 192` | `OpcionPista.ECUALIZADOR` / `VELOCIDAD` | – (interfaz; el ecualizador aún no existe) | – |

### 2.5 Selección de motor (preferencias y Ajustes)

| # | Archivo:línea | Qué hace | Cat. | Esf. |
|---|---|---|---|---|
| 32 | `PreferenciasMotor.kt:6-12` | enum `MotorReproduccion { NEPANTLA, EXOPLAYER }` | A | B |
| 33 | `CalidadAudio.kt:196-203` | `motor`, `motorNepantla`, `motorEfectivo` (cae a Exo sin `.so`) | A | B |
| 34 | `CalidadAudio.kt:306-310, 341` | `cambiarMotor`, lectura de `CLAVE_MOTOR` | A (migrar la preferencia guardada) | B |
| 35 | `PantallaAjustes.kt:130, 139` | texto/interruptor de Salida directa según motor | A | B |
| 36 | `PantallaAjustes.kt:148-168` | selector "Motor de reproducción" Core / ExoPlayer | A (se quita el selector) | B |
| 37 | `HojasReproductor.kt:446` | `motorEfectivo == NEPANTLA` para bloquear velocidad | B (ver #30) | B |
| 38 | `CalidadAudio.kt:132, 172` | comentarios "null = ExoPlayer…" de la píldora de calidad | A | B |
| 39 | `Laboratorio.kt:52, 145` | comentarios "ExoPlayer se pausa"; `acciones?.pausar()` | A (la pausa se queda, el texto no) | B |

### 2.6 Diagnóstico (el mayor volumen de menciones)

| # | Archivo:línea | Qué hace | Cat. | Esf. |
|---|---|---|---|---|
| 40 | `DiagnosticoReproduccion.kt:19-29` | imports `exoplayer.*` (`AnalyticsListener`, `DecoderCounters`, `AudioSink`, `DecoderReuseEvaluation`) | A | B |
| 41 | `DiagnosticoReproduccion.kt:72-76` | `datosExo`, `reiniciarDatosExo()` | A | B |
| 42 | `DiagnosticoReproduccion.kt:137` | `motorActivo()` devuelve `EXOPLAYER` | A | B |
| 43 | `DiagnosticoReproduccion.kt:259-266` | `instantanea()` rama Exo (`desdeExo`) | A | B |
| 44 | `DiagnosticoReproduccion.kt:271, 304` | `MediaLibraryInfo.VERSION` → `version_media3` (de `media3-common`, **se queda**) | **C** | – |
| 45 | `DiagnosticoReproduccion.kt:292-313` | `motor_inicial` con rama Exo | A | B |
| 46 | `DiagnosticoReproduccion.kt:524-601` | `OyenteReproduccion` (`Player.Listener`: pista, pausa, búsqueda, fin) | **C** (vale para Core) | – |
| 47 | `DiagnosticoReproduccion.kt:592-601` | `onPlayerError` solo para ExoPlayer | A | B |
| 48 | `DiagnosticoReproduccion.kt:606-691` | `OyenteExo` (`AnalyticsListener`, 11 callbacks) | A | M |
| 49 | `DiagnosticoNucleo.kt:26, 109-…` | `MotoresDiag.EXOPLAYER`, `CausasError.deExoPlayer` (códigos 2005/3001/4001…) | A (conservar solo para leer informes viejos) | B |
| 50 | `DiagnosticoNucleo.kt:192-216, 325-371` | `DatosExo`, `InstantaneaAudio.desdeExo`, `MOTOR_EXOPLAYER` | A | M |
| 51 | `DiagnosticoNucleo.kt:446-459, 535` | migración de esquema y etiqueta "Exo" en la tabla de eventos | A (**conservar** lectura de informes antiguos) | B |
| 52 | `PanelDiagnostico.kt:150, 184` | notas y nombre "ExoPlayer" | A | B |
| 53 | `InformesComunes.kt` (6 menciones de motor/audio) | contexto de informes | A (revisar) | B |

### 2.7 Portadas

| # | Archivo:línea | Qué hace | Cat. | Esf. |
|---|---|---|---|---|
| 54 | `CargadorPortadas.kt:8-9, 29` | `BitmapLoader` + `@UnstableApi` de Media3, para la notificación | **C** | – |

### 2.8 Pruebas

| # | Archivo:línea | Qué hace | Cat. | Esf. |
|---|---|---|---|---|
| 55 | `DiagnosticoTest.kt:21-22` | `exoplayer_sigue_disponible_y_se_conserva` | A (se borra con el enum) | B |
| 56 | `DiagnosticoTest.kt:159-185, 251-254, 300-314, 425-426` | `desdeExo`, `DatosExo`, informes con `EXOPLAYER` | A (conservar los de lectura de informes viejos) | M |
| 57 | `DiagnosticoTest.kt:394-402` | `errores_de_exoplayer_se_clasifican_igual` | A | B |
| 58 | `ClavesColaTest.kt:10` | comentario sobre `MediaController.moveMediaItem` | **C** | – |

## 3. Revisión específica: ¿qué hace Core hoy y qué hace ExoPlayer?

| Tema | ExoPlayer (hoy) | Core (hoy) | Veredicto |
|---|---|---|---|
| **Foco de audio** | `setAudioAttributes(..., handleAudioFocus = true)` (`PlaybackService.kt:119-125`): pausa, **reanuda tras una pérdida transitoria** y baja el volumen ("ducking") solos | `AudioFocusRequest` propio (`ReproductorNepantla.kt:161-174, 740`). **Pausa** en `LOSS` y `LOSS_TRANSIENT`; **no reanuda** al volver el foco (`AUDIOFOCUS_GAIN`) ni maneja `LOSS_TRANSIENT_CAN_DUCK` | **Parcial → B** |
| **Pausa al desconectar audífonos/BT** | `setHandleAudioBecomingNoisy(true)` | `receptorRuido` con `ACTION_AUDIO_BECOMING_NOISY` (`:189-199, 248-251`) + `ReconexionSalida` (reanuda solo un microcorte) | **A**, y Core hace *más* |
| **Cola: siguiente/anterior/repetir/aleatorio** | `Timeline` interno | Delegado a `SimpleBasePlayer` (usa `Timeline` de Media3) + `getNextWindowIndex` con `repeatMode`/`shuffle` (`:399-418`); move/add/remove (`:797-830`) | **A** |
| **Candado y ∞** | – | **No implementado.** Son funciones nuevas (candado: bloquea la fila para que no cambie; ∞: al acabarse la fila continúa con canciones parecidas o las siguientes). Fuera de 0.13.0 | **No implementado** (no se clasifica A/B/C) |
| **Gapless y precarga** | Interno de Media3 (extractores Xing/LAME, listas de edición) | `prepararSiguiente`/tokens, misma salida, sin cerrar AAudio (`:361-396`, `motor/GAPLESS.md`) | **A**. Salvedad: con frecuencias distintas y «Sin remuestreo» hay `REINICIALIZACION_BACKEND` (no gapless); con el plan de 0.12.0 siempre se remuestrea, así que el caso casi no ocurre |
| **Servicio en primer plano** | `MediaSessionService` (Media3 lo promueve a primer plano al sonar, tipo `mediaPlayback`) | **El mismo servicio**: Core no maneja el primer plano, lo hace Media3 porque `ReproductorNepantla` es el `Player` de la sesión | **C** (ya conectado) |
| **Wake lock** | Ninguno: `setWakeMode` no se usa (`grep` de `WakeLock`/`PARTIAL_WAKE_LOCK` en todo `app/` y `motor/`: **0 resultados**) | Ninguno | **B, decidido: se agrega a Core** (`PARTIAL_WAKE_LOCK` mientras suena; se libera al pausar, detener o liberar). Necesita el permiso `WAKE_LOCK` en el manifiesto. Medir en pruebas de batería |
| **Recuperación: archivo corrupto / códec** | `RecuperacionExo` (`PlaybackService.kt:158-209`), misma política | `decidirTrasError` + `PoliticaErrores` (`ReproductorNepantla.kt:466-519`): salta, reintenta 1 vez, reabre salida; cola solo se detiene si todas fallaron | **A** |
| **Cambio de salida a media canción** | `onPlayerError` con errores de `AudioTrack` → `prepare()` (máx. 2) | `recuperarSalida` (máx. 3 en 10 s), `reiniciarActual("CAMBIO_DE_SALIDA…")`, `ReconexionSalida` | **A**, Core más completo |
| **Guardar/restaurar posición** | **No existe** en ninguno | **No existe**: no hay persistencia de cola, índice ni posición (`SharedPreferences` solo para ajustes/bibliotecas). Al matar el servicio se pierde la cola | **B, diferido:** final de 0.13.0 o 0.14. No bloquea retirar ExoPlayer |
| **Velocidad y tono** | `setPlaybackParameters` | No existe (ni en el motor Rust ni en `getState`) | **B, la mayor** |
| **Bluetooth y controles externos** (botones, auriculares, auto) | `MediaSession` | `MediaSession` (mismo) con los comandos que declara `getState()` (`:744-751`) | **C**: Core solo declara PLAY_PAUSE, SEEK, PREVIOUS/NEXT, REPEAT, SHUFFLE, STOP. Faltan `COMMAND_GET_VOLUME`, `COMMAND_SET_SPEED_AND_PITCH`, `COMMAND_GET_DEVICE_VOLUME`… (ver riesgos) |
| **Portada de notificación** | `CargadorPortadas` | mismo | **C** |

## 4. Resumen

### Usos por categoría

Se cuentan las filas de la tabla del §2 (las de categoría C o "–" simplemente se quedan).

| Categoría | Filas | Nota |
|---|---|---|
| **A** Core ya lo cubre (se borra el uso) | 32 | La mayoría es mecánica: enum, selector, diagnóstico y pruebas de ExoPlayer |
| **B** Falta en Core | 7 | #16, #23, #25, #28, #29, #30, #37 (todas de velocidad/tono salvo #16, la caída sin `.so`) |
| **C** Se queda en Media3 (sesión) | 18 | Servicio, `MediaSession`, `MediaController`, `SimpleBasePlayer`, notificación, portadas, `MediaItem` |
| Sin categoría | 1 | #31 (el ecualizador aún no existe) |

Total: 58 filas. Aparte de la tabla, la revisión del §3 agrega **tres lagunas de categoría B que no son un uso de ExoPlayer**: foco de audio que reanude/baje volumen, wake lock (no existe en ninguno) y persistencia de cola/posición (no existe en ninguno). Candado y ∞ quedan como "no implementado" (funciones nuevas, fuera de 0.13.0).

### Orden de retiro recomendado

1. **Antes de borrar nada, lo de Categoría B que no es velocidad/tono:** mensaje claro si no hay `.so` (#16), wake lock en Core, y foco que reanude y baje volumen. La persistencia de cola queda para el final de 0.13.0 o 0.14.
2. **Velocidad y tono en Core** (#23, #25, #28-30). Es el único motivo funcional para conservar ExoPlayer; mientras no exista, el selector debe quedarse. Va primero porque desbloquea todo lo demás **y** es la base de la meta de ecualizadores.
3. **Diagnóstico**: quitar `OyenteExo`/`DatosExo`/`desdeExo` (#40-53, #55-57) conservando la lectura de informes antiguos y subiendo la versión del esquema.
4. **Preferencia y Ajustes**: migrar `CLAVE_MOTOR` guardada (quien tenía ExoPlayer elegido pasa a Core), quitar el selector (#32-39).
5. **Servicio**: borrar `crearExo`, `RecuperacionExo`, `cambiarMotor` (#13-18).
6. **Gradle**: quitar `media3-exoplayer` (#1) y compilar. Si falla `DataSourceBitmapLoader` (#11), declarar `media3-datasource` explícito.
7. **Documentos** (#3, #6-8).

Cada paso compila y se puede probar solo; los pasos 3-5 se pueden fusionar si quieres menos ramas.

### Riesgos

1. **Sin fallback (aceptado).** Hoy, si el `.so` no carga, suena ExoPlayer (`PlaybackService.kt:51`). Sin él, esa app queda muda. El `.so` solo existe para **arm64-v8a**: emulador x86, 32 bits o un build sin Rust (README) dejarían de reproducir. Decisión: se acepta fallar con un mensaje claro (los teléfonos de prueba son arm64 y el proyecto es interno).
2. **`media3-datasource` desaparece como dependencia transitiva.** `DataSourceBitmapLoader` (`PlaybackService.kt:44`) vive ahí. No lo puedo confirmar sin compilar (no hay SDK de Android en este entorno); se resuelve declarándolo.
3. **R8/optimización.** `release` y `rapida` usan `optimization { enable = true }` con `packageScope = androidx.**`; `rules.keep` está vacío. Quitar ExoPlayer cambia qué clases de `androidx.media3.*` sobreviven. Hay que probar la APK `rapida`, no solo `debug`.
4. **Comandos externos incompletos.** `getState()` de Core declara una lista corta de comandos. Auriculares Bluetooth, Android Auto o Wear que pidan volumen o velocidad hoy se ignoran con Core; con ExoPlayer los resolvía Media3. Es la parte de Categoría C que puede romper cosas "invisibles".
5. **Foco de audio parcial** (ver §3): una llamada breve deja la música en pausa para siempre, y con ExoPlayer no ocurría.
6. **Informes antiguos.** Hay informes de diagnóstico guardados con `EXOPLAYER` (`AlmacenInformes`, máx. 40) y el panel los lee. Borrar el código sin conservar la lectura los rompe.
7. **Preferencia guardada.** Usuarios con ExoPlayer elegido (`CLAVE_MOTOR`) deben migrar sin sorpresas.
8. **No se midió nada.** Este inventario es lectura de código; no compilé la app ni corrí las pruebas (el entorno no tiene Android SDK ni NDK).

## 5. Piezas de Categoría B más riesgosas

1. **Velocidad y tono en Core (#23-30), riesgo alto.** Requiere un estirador de tiempo (WSOLA/Rubato/Signalsmith) en la cadena del motor, entre decodificador y salida. Toca la posición mostrada (`SincronizadorPosicion`, `getExtrapolating(posicionMs, 1f)` asume velocidad 1), el gapless entre pistas (hay que mantener el factor entre sesiones), la frontera en frames de `GAPLESS.md` y el recorte bit-perfect (con velocidad ≠ 1 ya no es bit-perfect). Además la rampa de la UI manda 16 `setPlaybackParameters` en 0.5 s: por JNI habría que cambiar el factor en el motor sin reconstruir el remuestreador.
2. **Mensaje claro sin `.so` (#16), riesgo medio.** Ya decidido; lo riesgoso es que el fallo no sea silencioso ni cuelgue el servicio (`MediaSession` necesita un `Player` válido aunque no haya motor). Hacerlo antes de borrar la dependencia.
3. **Wake lock y foco de audio completos (§3), riesgo medio-alto.** El wake lock no debe quedar retenido (pausa, fin de cola, error fatal, `release`).  Reanudar tras pérdida transitoria y bajar volumen: es poco código pero fácil de hacer mal (reanudar cuando el usuario pausó a mano, carreras con `ReconexionSalida`). Se nota en el uso diario.
4. **Persistencia de cola y posición, riesgo medio.** No es regresión (nunca existió), pero al matar el servicio se pierde todo. Con ExoPlayer fuera y el sistema matando procesos, se va a notar más.

## 6. Decisiones tomadas (respuestas del dueño)

1. **Candado y ∞:** funciones nuevas, **no implementado**, fuera de 0.13.0.
2. **Wake lock:** se agrega a Core: `PARTIAL_WAKE_LOCK` mientras suena, liberado al pausar o detener; medirlo en las pruebas de batería. Nota: en el código actual ExoPlayer **no** llama a `setWakeMode` (su valor por defecto es sin wake lock), así que no es paridad con ExoPlayer sino una mejora para Core.
3. **Persistencia de cola y posición:** final de 0.13.0 o 0.14; no bloquea retirar ExoPlayer.
4. **Dispositivos no arm64:** se acepta fallar con un mensaje claro; sin respaldo con ExoPlayer.
5. **Media3:** `media3-common` y `media3-session` se quedan; solo se retira `media3-exoplayer`.

Pendiente de definir: dónde se muestra el mensaje de "motor no disponible" (inicio, Ajustes o al tocar play).

---

## 7. Estado al 14-12-2026 (después de los bloques 1 y 2)

Responsabilidad por responsabilidad: quién la cumple hoy con Core como motor, y qué depende todavía de
`media3-exoplayer`. **Media3 fuera de ExoPlayer se queda** (`media3-session` y `media3-common`:
`ReproductorNepantla` es un `SimpleBasePlayer` y `PlaybackService` usa `MediaSession`).

| Responsabilidad | Con Core | ¿Depende de ExoPlayer? |
|---|---|---|
| Decodificación | Symphonia 0.6 + propios: FLAC, MP3/MP2/MP1, AAC-LC y ALAC en MP4, WAV, AIFF/AIFF-C, CAF, Ogg Vorbis/Opus/FLAC, Opus (libopus), Matroska/WebM, APE, WavPack, DSF/DFF → PCM | **Sí, en parte**: lo que solo lee MediaCodec vía ExoPlayer: **HE-AAC / HE-AACv2** (Symphonia solo trae AAC-LC: sin SBR/PS), **AC-3 / E-AC-3**, AMR-NB/WB, 3GP. Con Core dan `CODEC_NO_SOPORTADO` con aviso. |
| Gapless y precarga | Core (cadena de pistas, frontera continua, mismo remuestreador) | No |
| Búsqueda (seek) | Core (búsqueda precisa, fundido, `SincronizadorPosicion`) | No |
| Cola: siguiente, anterior, repetir, aleatorio | `SimpleBasePlayer` (Media3 common) + `ReproductorNepantla` | No |
| MediaSession, notificación, pantalla de bloqueo, Bluetooth | `media3-session` + `CargadorPortadas` | No (se queda) |
| Foco de audio (pausa, reanudar tras pérdida transitoria, resultado de la petición, abandonar) | Core (#1.1, #1.4); ducking: el sistema (opción A) | No |
| Pausa al desconectar audífonos (ruido) y reconexión | Core (`receptorRuido`, `ReconexionSalida`) | No |
| Wake lock | Core (#1.2) | No |
| Errores y recuperación (archivo dañado, códec, salida perdida) | Core (`PoliticaErrores`, `recuperarSalida`) | No |
| ReplayGain, limitador, ecualizador | Core | No |
| Metadatos de la biblioteca | MediaStore + `MotorNepantla.metadatos` (Core); los del `MediaItem` los arma la app | No |
| **Velocidad y tono** | **No existe en Core** | **Sí: es lo único funcional que sigue siendo solo de ExoPlayer** (`MainActivity.fijarVelocidadTono` → `setPlaybackParameters`) |
| Respaldo sin la librería nativa | `RESPALDO_EXOPLAYER = true` y caída automática en `PlaybackService` | **Sí** (decidido: se quita y se avisa, #1.3a/b ya preparado) |
| Opción «Ecualizador» del reproductor | Abre el panel de efectos del sistema (`AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL`) | No usa ExoPlayer, pero **con Core no hace nada**: el panel del sistema actúa por sesión de audio y AAudio de Core no la anuncia. Lo reemplaza el ecualizador de Core (bloque C). |
| Diagnóstico de ExoPlayer | `OyenteExo`, `DatosExo`, `InstantaneaAudio.desdeExo`, `CausasError.deExoPlayer`, `RecuperacionExo` | Sí (se borra; se conserva la lectura de informes viejos con `EXOPLAYER`) |
| Guardar cola y posición al morir el proceso | Nadie (ni Core ni ExoPlayer) | No (pendiente, aparte) |
| Volumen del `Player` (`setVolume`) | No se usa en la app | No |

Archivos de la app que hoy nombran ExoPlayer o su selección: `PlaybackService`, `ReproductorNepantla`,
`MotorNepantla`, `MainActivity`, `CalidadAudio`, `PreferenciasMotor`, `PantallaAjustes`,
`HojasReproductor`, `DiagnosticoNucleo`, `DiagnosticoReproduccion`, `PanelDiagnostico`, `Laboratorio`,
`EstadoUI`, `NepantlaApp`; pruebas: `DiagnosticoTest`, `MotorNoDisponibleTest`.

**Falta en Core antes de retirar ExoPlayer:** solo velocidad y tono. Lo demás que faltaba (foco
completo, wake lock, mensaje sin librería) se cerró en el bloque 1. Los formatos de MediaCodec se
pierden: hay que decidir si se aceptan (ver § 8, riesgos).

## 8. Plan para retirar ExoPlayer (Core único motor) — pendiente de OK

Commits de app salvo que se diga otra cosa; cada uno compila solo.

| # | Qué | Archivos |
|---|---|---|
| R1 | **Velocidad y tono fuera de la interfaz** mientras Core no los tenga: se oculta la opción «Velocidad y tono» de la hoja del reproductor y se quita `setPlaybackParameters`; `AjusteVelocidad` y `HojaVelocidadTono` se borran (se rehacen con Core). | `HojasReproductor`, `PantallaReproductor`, `MainActivity`, `Musica` (`fijarVelocidadTono`, `estado.velocidad/tono`) |
| R2 | **Sin respaldo**: `RESPALDO_EXOPLAYER = false` activa el diálogo y la línea de Ajustes ya preparados; se quitan `MotorReproduccion`, la preferencia `motor_reproduccion` (se ignora la guardada), `motorEfectivo`, `cambiarMotor`, el selector de motor de Ajustes y los textos «con ExoPlayer». | `PreferenciasMotor`, `CalidadAudio`, `PantallaAjustes`, `PlaybackService`, `EstadoUI`, `NepantlaApp`, `MotorNoDisponibleTest` |
| R3 | **Servicio**: se borran `crearExo`, `RecuperacionExo`, `cambiarMotor` y la caída automática; `crearReproductor` devuelve siempre `ReproductorNepantla` (sin librería: el Player válido en pausa de #1.3a). | `PlaybackService` |
| R4 | **Diagnóstico**: se borran `OyenteExo`, `DatosExo`, `desdeExo`, `deExoPlayer`, la rama Exo de `instantanea()`, `onPlayerError` y los textos de ExoPlayer del panel. Se conserva `MotoresDiag.EXOPLAYER` y la etiqueta «Exo» **solo para leer informes viejos**. Esquema del diagnóstico de reproducción 5 → 6 (sin migración de datos: lo viejo se lee igual). | `DiagnosticoReproduccion`, `DiagnosticoNucleo`, `PanelDiagnostico`, `DiagnosticoTest`, `app/ESQUEMA_DIAGNOSTICO_REPRODUCCION.md` |
| R5 | **Portadas sin `media3-datasource`**: `CargadorPortadas` usa hoy `DataSourceBitmapLoader` como respaldo (viene de forma transitiva por `media3-exoplayer`). Toda portada de Nepantla es `nepantla://portada/<id>`; el respaldo pasa a `BitmapFactory` para `decodeBitmap(bytes)` y un error para otras URI. Así no hace falta declarar `media3-datasource`. | `CargadorPortadas`, `PlaybackService` |
| R6 | **Gradle**: se quita `media3-exoplayer`; quedan `media3-session` (que trae `media3-common`). Comentarios de `build.gradle.kts`, `README.md` y `motor/GAPLESS.md` al día. CI compila `debug` y `rapida` (R8). | `app/build.gradle.kts`, `README.md`, `motor/GAPLESS.md`, `MotorNepantla` (comentarios) |

**Riesgos y decisiones:**

1. **Formatos solo de MediaCodec** (HE-AAC/v2, AC-3/E-AC-3, AMR, 3GP): se dejarían de reproducir. Con
   HE-AAC el riesgo es mayor que un error: Symphonia puede decodificar solo el núcleo LC (sonaría a la
   mitad de ancho de banda) en lugar de rechazarlo. Propongo verificarlo con un archivo HE-AAC antes de R6
   y, si pasa, que Core lo rechace con el aviso de formato no compatible. Decodificar con MediaCodec desde
   Core (NDK `AMediaCodec`) es posible pero es otro bloque.
2. **Velocidad y tono** desaparecen hasta que Core los tenga (R1).
3. **Sin librería** (x86, 32 bits, compilación sin Rust): la app no suena y lo dice (aceptado).
4. **R8**: con `optimization` sobre `androidx.**`, quitar ExoPlayer cambia qué clases de Media3 quedan;
   hay que probar la APK `rapida`.
5. **Controles externos**: el `getState()` de Core sigue sin volumen ni velocidad; no cambia con R1–R6.

## 9. Retiro hecho (0.13.0, #3.1–#3.6)

| Paso | Commit | Qué |
|---|---|---|
| Formatos | #3.1 | HE-AAC/v2 (también el implícito: copia parchada de symphonia-codec-aac), AC-3/E-AC-3, AMR y 3GP: «Formato aún no compatible», nunca a medias |
| R1 | #3.2 | «Velocidad y tono» visible, deshabilitada, «Próximamente» |
| R2 + R3 | #3.3, #3.3b | Sin respaldo ni selector; el servicio crea siempre `ReproductorNepantla` |
| R4 | #3.4 | Diagnóstico sin ExoPlayer (esquema 6; los informes viejos se leen igual) |
| R5 | #3.5 | Portadas sin `media3-datasource` |
| R8 | #3.6a | El CI compila la APK `rapida` y revisa que R8 no quite clases de Media3 que se usan |
| R6 | #3.6 | Fuera `media3-exoplayer` (quedan `media3-session` y `media3-common`) |

Después del retiro (punto C): la opción «Ecualizador» del reproductor (#3.9) y el acceso directo de
inicio (#3.10) abren la pantalla temporal del ecualizador de Core (la del Laboratorio), ya no el panel de
efectos del sistema. La memoria del preamp adaptativo quedó en #3.7 (Core) y #3.8 (app).
