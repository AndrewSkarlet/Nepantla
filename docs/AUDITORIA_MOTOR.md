# Auditoría del motor de Nepantla (rama `motor/0.14.0`)

Solo lectura: no se tocó código ni dependencias. Base: `main` en `7c6f08a` (fusión de
`ajustes-de-interfaz`, que trae `motor/0.13.0`). Las líneas citadas son las de esa base. La Sonda se
leyó en la rama `sonda/0.1.0` (`af994a4`), que **no** está fusionada en `main`.

Fecha: 15-12-2026.

**Cómo leer las marcas**

- **[V]** verificado en el código (con archivo:línea).
- **[S]** supuesto: lo infiero del código o de un documento, sin confirmarlo.
- **[PC]** por confirmar: hace falta compilar, correr pruebas o probar en el teléfono.

No compilé la app ni el motor y no corrí pruebas. Todo lo que dependa de eso queda en [S] o [PC].

---

## Resumen

1. **ExoPlayer ya no está.** `media3-exoplayer` se quitó en 0.13.0 (#3.1–#3.6). Queda Media3 solo
   para la sesión, la notificación y la interfaz `Player` (`media3-session`, que trae `media3-common`).
   Core es el único motor. [V]
2. Core cumple casi todo lo que hacía ExoPlayer. **Faltan:** velocidad y tono, guardar la cola y la
   posición, crossfade (nunca existió) y el estado `BUFFERING`. **El aleatorio no barajaba** (corrección
   del 16-12-2026; arreglado en 0.14.0 #4a, ver §2). El ecualizador está completo en el motor pero su
   pantalla es temporal.
3. **Formatos:** Core decodifica con Symphonia, libopus, ape-decoder, libwavpack y su propio DSD → PCM.
   **No hay FFmpeg en el código.** HE-AAC/v2 y AC-3/E-AC-3 se rechazan con un aviso. AMR y 3GP
   también deberían rechazarse, pero ninguna prueba lo cubre.
4. **Salidas:** AAudio (lo usa el reproductor) y cpal/Oboe (solo desde el Laboratorio). AAudio siempre
   sale en entero de 32 bits con baja latencia. **No existen** los modos Automático / Manual / Avanzado,
   ni la salida float, ni Rubato en AAudio. Lo único ya preparado en Core es `bits_16` con dither TPDF.

---

## 1. ExoPlayer / Media3: dependencias, imports y clases

### 1.1 Dependencias

| Dependencia | Dónde | Estado |
|---|---|---|
| `androidx.media3:media3-session:1.11.1` | `app/build.gradle.kts:109` | Se queda. Trae `media3-common` de forma transitiva [V: comentario en `:107-108`; transitividad: S] |
| `media3-exoplayer` | — | **No existe** en `app/build.gradle.kts` ni en `gradle/libs.versions.toml` [V] |
| `media3-datasource` | — | No se declara. `CargadorPortadas` ya no la usa (`CargadorPortadas.kt:26-27`) [V] |

Tampoco hay ningún `import androidx.media3.exoplayer.*` en `app/src` [V: grep sin resultados].

La CI vigila que no vuelva: `.github/scripts/revisar-r8-media3.sh:31` cuenta las clases
`androidx.media3.exoplayer.*` en la APK `rapida`. El paso está en `.github/workflows/compilar-apk.yml:91-100` [V].

### 1.2 Clases que usan Media3 hoy, y para qué

| Archivo | Imports (líneas) | Para qué |
|---|---|---|
| `ReproductorNepantla.kt` | `AudioAttributes`, `C`, `MediaItem`, `Player`, `SimpleBasePlayer` (`:13-17`) | Expone Core como un `Player` de Media3 (`:39`). Es el puente con la sesión [V] |
| `PlaybackService.kt` | `Player`, `UnstableApi`, `CacheBitmapLoader`, `MediaSession`, `MediaSessionService` (`:4-8`) | Servicio en primer plano, `MediaSession`, portadas de la notificación (`:16`, `:36-46`) [V] |
| `MainActivity.kt` | `PlaybackParameters`, `MediaItem`, `MediaMetadata`, `Player`, `MediaController`, `SessionToken` (`:3`, `:14-18`) | Cliente de la sesión. `PlaybackParameters` sigue cableado a `setPlaybackParameters` (`:99-103`), **pero Core no lo atiende** (ver §2) [V] |
| `DiagnosticoReproduccion.kt` | `C`, `MediaItem`, `MediaLibraryInfo`, `Player`, `UnstableApi` (`:19-23`) | Oyente `Player.Listener` del diagnóstico. `version_media3` en el informe (`:286`) [V] |
| `CargadorPortadas.kt` | `BitmapLoader`, `UnstableApi` (`:8-9`) | Portadas de la notificación [V] |
| `Historial.kt` | `Player` (`:4`) | Oyente del historial [V] |
| `AndroidManifest.xml` | acción `androidx.media3.session.MediaSessionService` (`:44`) | Declaración del servicio [V] |

### 1.3 Restos con el nombre "ExoPlayer" (no son código de ExoPlayer)

| Dónde | Qué | ¿Se queda? |
|---|---|---|
| `DiagnosticoNucleo.kt:26`, `:184-185`, `:303`, `:353`, `:366`, `:442`; `PanelDiagnostico.kt:179` | `EXOPLAYER` / `MOTOR_EXOPLAYER` para leer informes guardados antes de 0.13.0 | Sí, a propósito (`DiagnosticoNucleo.kt:184`) [V] |
| `PreferenciasMotor.kt:5-6` | Comentario: la preferencia vieja `motor_reproduccion` se ignora | Sí [V] |
| `HojasReproductor.kt:549`, `MenuContextual.kt:74`, `ReproductorNepantla.kt:87`, pruebas | Comentarios históricos | Sí [V] |
| `app/ESQUEMA_DIAGNOSTICO_REPRODUCCION.md:30-33`, `:71`, `:112` | Todavía describe ExoPlayer como fuente de datos (aunque `:116-117` aclara que se retiró) | **Desactualizado** (ver §7) [V] |
| `motor/GAPLESS.md:86-89` | Sección "ExoPlayer: se retiró" | Bien [V] |

---

## 2. Tabla de responsabilidades

"Core" incluye la capa Kotlin (`ReproductorNepantla`) y el motor en Rust. "Media3" es solo
sesión, notificación y `Player` (no ExoPlayer). **ExoPlayer no cumple nada:** ya no está.

| Responsabilidad | Quién la cumple hoy | Estado | Evidencia |
|---|---|---|---|
| **Cola** (siguiente, anterior, repetir, mover, quitar) | Core sobre el `Timeline` de `SimpleBasePlayer` (Media3 common) | Hecho | `ReproductorNepantla.kt:470-481` (`getNextWindowIndex` con repetición), `:920-968` (set/add/move/remove), `:1023-1038` [V]. Candado e ∞ no existen (decisión de 0.13.0, `docs/historial/InventarioExoPlayer.md` §6) [V] |
| **Aleatorio** (corregido el 16-12-2026; antes decía «Hecho» dentro de Cola) | Nadie en `7c6f08a` | **No funcionaba** | El `Timeline` de `SimpleBasePlayer` de Media3 1.11.1 no tiene orden aleatorio (`// TODO: Support shuffle order.`, `SimpleBasePlayer.java:1307-1309`) y el de base avanza de uno en uno (`Timeline.java:1081-1097`). Core solo guardaba la bandera (`ReproductorNepantla.kt:1029-1033`). «Reproducción mixta» empezaba en una canción al azar y seguía en orden [V]. **Arreglado en 0.14.0 #4a**: Core baraja la cola misma y recuerda el orden original (`OrdenMezcla.kt`) |
| **MediaSession y notificación** | Media3 session | Hecho | `PlaybackService.kt:16`, `:37-46`, `:73-74` [V]. Comandos que declara Core: `ReproductorNepantla.kt:881-889`. **No** declara volumen ni velocidad [V] |
| **Foco de audio** | Core | Hecho | Pide, pierde y reanuda tras una pérdida transitoria: `ReproductorNepantla.kt:204-237`, `:848-865`, `PausaPorFoco.kt`. Ducking: no se toca; lo baja Android (`:224-226`) [V]. Que el sistema baje de verdad el volumen de un flujo AAudio [PC en teléfono] |
| **Audífonos desconectados** | Core | Hecho | `ACTION_AUDIO_BECOMING_NOISY` → pausa (`ReproductorNepantla.kt:252-264`). Reconexión del mismo dispositivo (`:369-389`, `ReconexionSalida.kt`) [V] |
| **Gapless** | Core (motor + Kotlin) | Hecho | Kotlin pide la siguiente: `ReproductorNepantla.kt:432-468`, `:414-430`. Motor: `MotorNepantla.kt:118-130`, `sesion.rs:1886` (`continuar_remuestreo`), `motor/GAPLESS.md` [V]. Si cambia la frecuencia de salida se reabre (sin gapless). Con el mezclador como única ruta casi no pasa (`plan.rs:36-40`) [S] |
| **Crossfade** (fundido entre canciones) | Nadie | **Falta** | Ni el motor ni la app lo tienen (grep de crossfade y fundido cruzado: solo el EQ y animaciones de Compose) [V]. **No figura** en `docs/historial/Pendientes-0.14.0.md` [V] |
| **ReplayGain** | Core | Hecho | Motor: `replaygain.rs`, se aplica en f64 antes del margen (`sesion.rs:54-55`). Petición por pista: `ReproductorNepantla.kt:156-167`. Análisis EBU R128 de pistas sin etiquetas: `:176-183`, `MotorNepantla.kt:135-141`. Al cambiar el ajuste se aplica ya: `:330` [V] |
| **Seek** | Core | Hecho | `ReproductorNepantla.kt:1001-1021`. Fundidos de 8 ms: `salida/mod.rs:159-212`, `sesion.rs:291`. `SincronizadorPosicion` (`PosicionReproduccion.kt:13-40`) [V] |
| **Estados** (`Player.STATE_*`) | Core → Media3 | **Parcial** | Solo `IDLE`, `READY` y `ENDED` (`ReproductorNepantla.kt:897-902`). **Nunca `BUFFERING`**: `LLENANDO_BUFER` del motor se muestra como `READY` [V]. La posición se extrapola siempre a 1× (`:913-915`) [V] |
| **Retomar reproducción** (cola y posición tras matar el proceso) | Nadie | **Falta** | No se guarda cola, índice ni posición: no hay escrituras de eso en `SharedPreferences` y no existe `onPlaybackResumption` [V: grep]. Es la prioridad 1 de `docs/historial/Pendientes-0.14.0.md:5-6` [V] |
| **Ecualizador** | Core | **Parcial** | Motor completo (gráfico de 10 bandas y paramétrico de 16, preamp automático, manual y adaptativo): `motor/src/ecualizador.rs:1-51`. Interfaz temporal: `EcualizadorPrueba.kt:6-11`, `Laboratorio.kt:612-705` (§5) [V] |
| **Velocidad y tono** | Nadie | **Falta** | Motor: nada. Kotlin: hoja bloqueada (`HojasReproductor.kt:552`), opción "Próximamente" (`MenuContextual.kt:75`). `getState` no declara `COMMAND_SET_SPEED_AND_PITCH` (`ReproductorNepantla.kt:881-889`) [V] |
| Wake lock (extra) | Core | Hecho | `ReproductorNepantla.kt:86-112`, `:1077-1083` [V] |
| Errores y recuperación (extra) | Core | Hecho | `ReproductorNepantla.kt:537-591`, `:651-678` [V] |
| Sin librería nativa (extra) | Core | Hecho | `ReproductorNepantla.kt:727-729`, `:771-786`; aviso en Ajustes en `PantallaAjustes.kt:243-254` [V] |
| Latencia de la salida (extra) | Core | **Parcial** | Siempre pide baja latencia (`plan.rs:42-45`); solo baja a `NONE` si Android la rechaza (`sesion.rs:1294-1305`). Pendiente 2 (`docs/historial/Pendientes-0.14.0.md:7-11`) [V] |

---

## 3. Formatos

### 3.1 Qué decodifica Core

Decodificadores [V]: Symphonia 0.6.1 con `features = ["all"]` (`motor/Cargo.toml:13`) más libopus
(`Cargo.toml:25`, registrado en `decodificador.rs:266-274`), `ape-decoder` (`Cargo.toml:27`),
libwavpack compilado en `build.rs` y DSD → PCM propio (`dsd.rs`, `propios.rs`). Los formatos
propios se detectan por firma, antes de Symphonia (`decodificador.rs:153-156`).

**FFmpeg no está en el motor** [V: no aparece en `Cargo.toml` ni en `build.rs`]. Es el pendiente 5.

### 3.2 Tabla por códec y extensión

La lista que Core declara está en `decodificador.rs:250-258`. "Solo MediaCodec" quiere decir que
antes de 0.13.0 solo lo leía ExoPlayer, con MediaCodec de Android.

| Códec | Extensiones | Core hoy | Antes (ExoPlayer/MediaCodec) | Evidencia |
|---|---|---|---|---|
| FLAC | `flac`, en `ogg`/`oga`/`mka` | Sí (Symphonia) | Sí | `decodificador.rs:251`, `:254-255` [V] |
| MP3 / MP2 / MP1 | `mp3`, `mp2`, `mp1` | Sí (Symphonia) | Sí | `:251` [V] |
| AAC-LC | `m4a`, `mp4`, `m4b`, `aac` (ADTS) | Sí (Symphonia, con parche) | Sí | `:252`; prueba `pruebas_formatos.rs:518-531` [V] |
| HE-AAC / HE-AACv2 (SBR/PS) | `m4a`, `aac`… | **No**: se rechaza al abrir ("Formato aún no compatible") | Sí (solo MediaCodec) | `decodificador.rs:191-206`, parche `terceros/symphonia-codec-aac` (`Cargo.toml:29-32`), prueba `pruebas_formatos.rs:509-514` [V] |
| ALAC | `m4a`, `mp4` | Sí (Symphonia) | Sí [S] | `:252`; archivos `pruebas/formatos/alac16.m4a`, `alac24.m4a` [V] |
| PCM, float y ADPCM en WAV | `wav`, `wave` | Sí | Sí | `:253` [V] |
| AIFF / AIFF-C | `aif`, `aiff`, `aifc` | Sí | Sí [S] | `:253` [V] |
| CAF | `caf` | Sí | Por confirmar [PC] | `:253` [V] |
| Vorbis | `ogg`, `oga`, `mka`, `webm` | Sí | Sí | `:254-255` [V] |
| Opus | `opus`, `ogg`, `mka`, `webm` | Sí (libopus) | Sí | `:254`, `Cargo.toml:23-25` [V] |
| Monkey's Audio | `ape` | Sí (ape-decoder) | No [S] | `:256` [V] |
| WavPack | `wv` | Sí (libwavpack) | No [S] | `:256`, `build.rs` [V] |
| DSD (DSF / DFF sin DST) | `dsf`, `dff` | Sí, convertido a PCM | No [S] | `:257` [V] |
| AC-3 / E-AC-3 | `ac3`, `eac3`, dentro de MP4/MKV | **No**: `CODEC_NO_SOPORTADO` | Sí (solo MediaCodec, si el teléfono lo trae) [S] | `decodificador.rs:186-190`, `:380-381` [V]. No hay archivo de prueba [V] |
| AMR-NB / AMR-WB | `amr`, `3gp` | **No** [S] | Sí (solo MediaCodec) | No hay código ni prueba propios. Un `.amr` debería caer en `FORMATO_NO_RECONOCIDO` (`decodificador.rs:170`) y un 3GP con AMR en `CODEC_NO_SOPORTADO` (`:186-190`) **[PC]** |
| 3GP (contenedor) | `3gp`, `3g2` | Solo si lleva AAC-LC [S] | Sí | Por confirmar con un archivo [PC] |
| DTS, WMA, Speex, Musepack | `dts`, `wma`, `spx`, `mpc` | No | DTS solo con hardware; WMA no [S] | `decodificador.rs:382-385` [V] |

Nota [V]: `MotorNepantla.kt:150-164` traduce el MIME a una pista de extensión, y `audio/aac` se
convierte en `"m4a"` aunque sea un ADTS. Como Symphonia también reconoce el formato por contenido,
probablemente no importa. **[PC]** con un `.aac` abierto desde `content://`.

---

## 4. Salidas, modos y remuestreadores

### 4.1 Salidas implementadas

| Backend | Quién lo usa | Qué hace | Evidencia |
|---|---|---|---|
| **AAudio nativo** (ndk-sys + dlsym) | El reproductor, siempre | Entero de 32 bits (o 16 si el plan pide `bits_16`), modo compartido, MEDIA/MÚSICA, baja latencia con reintento sin FAST. Rechaza la salida si Android cambia la frecuencia, los canales o el formato. El flujo queda estacionado 2,5 s para reutilizarlo | `salida/aaudio.rs:255-353`, `:298-309`; `salida/mod.rs:256-257`; `sesion.rs:1302-1326`; `ReproductorNepantla.kt:759` [V] |
| **cpal / Oboe** | Solo el Laboratorio | Float, `BufferSize::Default`. No informa lo que Android aceptó | `salida/cpal_oboe.rs:29-72`; `Laboratorio.kt:111`, `:442-464` [V] |
| Sondeo del mezclador | Detector de salida | Abre un flujo FLOAT sin frecuencia y sin FAST y lee la frecuencia | `aaudio.rs:358-383`; `DetectorSalida.kt:125-149` [V] |

Otros hechos [V]:

- AAudio **no** llama a `setDeviceId`. El id del dispositivo del plan solo decide si un flujo
  estacionado se puede reutilizar (`salida/mod.rs:241-253`, `aaudio.rs:267-282`). El destino lo sigue
  eligiendo Android.
- El plan tiene una sola ruta: el mezclador a su frecuencia (`plan.rs:1-7`, `:36-40`). La ruta
  directa a 352,8/384 kHz se retiró en 0.13.0.

### 4.2 Modos Automático / Manual / Avanzado frente al diseño (`docs/Propuesta-ModosSalida-0.13.0.md`)

| Diseño | Hoy | Estado |
|---|---|---|
| Regla: entregar en el formato del hilo (16 → dither TPDF; 32/float → **float**) | Siempre entero de 32 bits (`plan.rs:47-50`, `aaudio.rs:263`). `bits_16` existe y está probado en Core (`plan.rs:28-33`; `contratos.rs:315-365`; `pruebas_cadena.rs:1744-1761`), pero **la app no lo manda** (`DetectorSalida.kt:92-96`, sin `bits_16`). **Core no tiene salida float en AAudio**: `aaudio.rs:258` y `:263` solo eligen I16 o I32 | Falta |
| Automático: la tasa del hilo; con un DAC USB que sigue la tasa, la de la canción | Siempre la del mezclador (`plan.rs:38-40`) | Falta (depende del perfil de la Sonda) |
| Automático: Preciso / Natural / Ligero | Ajustes ofrece SoXR **alta o muy alta**, fase y filtro (`PantallaAjustes.kt:256-305`) | Falta (Ligero espera las pruebas de batería) |
| Manual: elegir SoXR, Rubato FFT o Rubato Sinc | Con plan se fuerza SoXR (`sesion.rs:2383-2392`); la app también lo fuerza (`CalidadAudio.kt:306`, `PreferenciasMotor.kt:37-43`) | Falta |
| Avanzado: tasa fija, forzar bits, ajustes de cada remuestreador, margen y limitador | Solo margen y limitador (`PantallaAjustes.kt:308-341`) | Falta |
| Perfil de dispositivo (JSON v1) leído por Core | Ni la app ni el motor lo leen [V: grep] | Falta (pendiente de la Sonda) |

Choque de nombres [V]: ya existe `AjustesAudio.modoAvanzado` (`CalidadAudio.kt:174-176`), pero solo
cambia el texto de la píldora (`:335-341`, `PantallaAjustes.kt:400-401`). Al crear el modo de salida
"Avanzado" hay que cambiarle el nombre a uno de los dos.

### 4.3 Remuestreadores

| Remuestreador | Motor | Ruta AAudio (reproductor) | Laboratorio | Evidencia |
|---|---|---|---|---|
| SoXR (libsoxr con parches; calidad, fase, filtro empinado) | Sí | **Sí**, el único | Sí | `remuestreo.rs:5-6`, `:125-130`; `build.rs`; `docs/Parches-libsoxr.md` [V] |
| Rubato FFT | Sí | **Sí** desde 0.15.0 #2 (antes con plan se cambiaba por SoXR) | Sí | `remuestreo.rs:128`; `sesion.rs:2387-2392`; `Laboratorio.kt:153-156` [V] |
| Rubato Sinc | Sí | **Sí** desde 0.15.0 #2 | Sí | `remuestreo.rs:129` [V] |
| Ninguno | Sí (`decidir`) | Solo si el plan no llega y en Ajustes no hay SoXR, y la app siempre manda SoXR | Solo con cpal | `remuestreo.rs:110-119`; `sesion.rs:2314-2333` [V] |

Detalle [V]: en el Laboratorio con AAudio, lo que se elija en "Remuestreo" (`Laboratorio.kt:267-272`;
por defecto `NINGUNO`, `:112`) **se cambia en silencio** por SoXR muy alta, porque el Laboratorio manda
el plan (`:153-156`) y `remuestreador_del_plan` lo fuerza (`sesion.rs:2383-2392`). La interfaz no lo
avisa.

---

## 5. Ecualizadores

**Qué existe** [V]

- **Motor v1** (`motor/src/ecualizador.rs`, `motor/ECUALIZADOR.md`): biquads RBJ en f64 después del
  remuestreador y antes del limitador (`ecualizador.rs:8-13`).
  - Modo gráfico de 10 bandas de una octava (`ECUALIZADOR.md:100-104`) y paramétrico de hasta 16
    bandas con 8 tipos que se corresponden con los de Equalizer APO (`ecualizador.rs:29`;
    `ECUALIZADOR.md:106-117`).
  - Rampas y fundidos de 30 ms (`ecualizador.rs:31`).
  - Preamp automático, manual y adaptativo, con memoria por canción y perfil (`ECUALIZADOR.md:124-149`;
    `MemoriaAdaptativo.kt`; `ReproductorNepantla.kt:156-174`).
  - Dither a 16 bits con el EQ activo (`pruebas_cadena.rs:2098-2117`).
  - Búfer bajo mientras la pantalla del EQ está abierta (`lib.rs:420-425`; `sesion.rs:191-192`,
    `:782`, `:1641-1645`).
- **Interfaz temporal**: `ContenidoEqPrueba` (`Laboratorio.kt:628-705`), gráfico de 10 bandas,
  preamp y encendido. La abren la opción "Ecualizador" del reproductor (`PantallaReproductor.kt:645`) y
  Ajustes › Ecualizador (`PantallaAjustes.kt:176`).
- **Perfiles de prueba** en el Laboratorio (`Laboratorio.kt:530-611`).
- El perfil se guarda (`CLAVE_ECUALIZADOR`, `PreferenciasMotor.kt:9`) y se aplica al iniciar el motor
  (`MotorNepantla.kt:75-76`).

**Qué falta**

- La **pantalla final** del EQ, que diseña el dueño (`docs/historial/Pendientes-0.14.0.md:20-21`) [V].
- **El modo paramétrico no tiene interfaz**: la pantalla temporal solo arma perfiles `GRAFICO`
  (`EcualizadorPrueba.kt:26-33`). El paramétrico solo se usa en los 3 perfiles fijos del Laboratorio
  (`Laboratorio.kt:533-539`) [V].
- **EQ por canción o playlist**: diseñado, no implementado (`ECUALIZADOR.md:151-155`) [V].
- **Importador de Equalizer APO / AutoEq**: no existe; solo está la tabla de códigos
  (`ECUALIZADOR.md:119-122`) [V].
- Gráficos de 15 o 31 bandas: no existen; agregarlos sería añadir su tabla (`ECUALIZADOR.md:102-104`) [V].
- El costo en el teléfono no se ha medido; solo hay la cifra de la PC (`ECUALIZADOR.md:169-170`) [V].
- El EQ del sistema (`AudioEffect`) no actúa sobre AAudio de Core y ya no se ofrece
  (`docs/historial/InventarioExoPlayer.md` §7 y §9) [V en el documento; que el sistema no actúe: S].

---

## 6. Laboratorio frente a la Sonda

**Contexto** [V]: la Sonda es otro módulo Gradle (`:sonda`), otra APK, y vive solo en
`sonda/0.1.0`. Su `settings.gradle.kts` agrega `include(":sonda")` con el comentario "no depende de
:app ni de Core". No comparte código con la app, así que **nada se duplica dentro del mismo
binario**. Lo que se repite es lógica.

### 6.1 Lógica repetida entre la app/Core y la Sonda

| Qué | App / Core | Sonda | ¿Se puede borrar? |
|---|---|---|---|
| Dispositivo al que va MEDIA (`getAudioDevicesForAttributes` + búsqueda en `getDevices`) | `DetectorSalida.kt:129-136` | `mapeo/DispositivosSalida.kt:38-44` | No: Core lo necesita en cada reproducción. Se podría compartir con un módulo común [S] |
| Nombres de tipos de dispositivo | `InformesComunes.kt:67`, `DetectorSalida.kt:32-44` | `informe/Nombres.kt:5-25` | No (módulos separados). Candidato a módulo común [S] |
| Privacidad de nombres y direcciones Bluetooth | `InformesComunes.kt:230-250` (quita nombres Bluetooth) | `informe/Privacidad.kt:7-16` (enmascara MAC) | No: hacen cosas distintas [V] |
| Abrir AAudio y leer lo aceptado | `aaudio.rs:255-353`, sondeo en `:358-383` | `cpp/sonda_aaudio.cpp`, `pruebas/AAudioNativo.kt` | No: la Sonda mide (solo ceros) y Core reproduce. El diseño mantiene el sondeo sin perfil (`Propuesta-ModosSalida-0.13.0.md`, Automático) [V] |

### 6.2 Qué del Laboratorio sobra o se repite

| Pieza del Laboratorio | Situación | Propuesta |
|---|---|---|
| Pestaña "Salida directa", heurística de DoP, perfil Calidad/Eficiente | **Ya se borraron** (#4.1–#4.5). No hay referencias en `Laboratorio.kt` [V: grep "DoP"/"directa"] | Nada |
| Selector AAudio / cpal (`Laboratorio.kt:111`, `:442-464`) | cpal es hoy la única forma de oír Rubato. El diseño decidió conservarlo (`Propuesta-ModosSalida-0.13.0.md`, Estado) [V] | Revisar **después** de "Rubato en AAudio" (pendiente 8) |
| Controles de remuestreo (`:267-272`) | Con AAudio no hacen nada (ver §4.3) [V] | Avisar o desactivarlos con AAudio, o quitarlos cuando exista el modo Manual |
| Perfiles de prueba del EQ (`:530-611`) | Repiten parte de `ContenidoEqPrueba` (`:628-705`) [V] | Borrar cuando exista la pantalla final del EQ |
| Pantalla temporal del EQ (`:612-705`, `EcualizadorPrueba.kt`) | La usan el reproductor y Ajustes, así que no es solo del Laboratorio [V] | Mudarla fuera del Laboratorio o reemplazarla por la final |
| Archivos de prueba (`:489-528`, `generador.rs`) | La Sonda no genera señal (solo ceros, `sonda_aaudio.cpp:2`) [V] | Se queda |
| Pestañas Pipeline, Rendimiento, Formatos, Eventos e Historial | Diagnóstico de Core; la Sonda no lo tiene [V] | Se quedan |

**Conclusión:** gracias a la Sonda ya no queda nada más que borrar. Lo que sobra en el Laboratorio
sobra por pendientes propios (EQ final, Rubato en AAudio, modos), no por la Sonda.

---

## 7. Código sin uso, TODOs y deuda técnica

**TODOs:** no hay `TODO`, `FIXME`, `XXX`, `HACK`, `todo!()` ni `unimplemented!()` en `motor/src`,
`motor/build.rs`, `app/src/main` ni `app/src/test` [V: grep]. Los pendientes están en comentarios y
documentos.

### 7.1 Código sin uso o sin efecto

| Dónde | Qué | Marca |
|---|---|---|
| `MainActivity.kt:99-103`, `Musica.kt:297`, `HojasReproductor.kt:480-517` (`AjusteVelocidad`, rampa) | Cablean `setPlaybackParameters`, pero Core no declara el comando, así que Media3 lo ignora. Además la hoja no se puede abrir: la tarjeta está deshabilitada con `{}` (`MenuContextual.kt:75`), aunque `PantallaReproductor.kt:646`, `:660` y `HojasReproductor.kt:538` siguen ahí | V (que Media3 lo ignore: S) |
| `plan.rs:38` (`_frecuencia_archivo`), `sesion.rs:2383` (`_plan`) | Parámetros que ya no se usan desde que solo hay una ruta | V |
| `plan.rs:52-59` (`volumen()`, `nombre()`) | Devuelven constantes | V |
| `remuestreo.rs:534-556` (`tabla_soxr_384`, `alta_a_384_khz_basta`) y su paso en `compilar-apk.yml:60` | Miden la ruta directa a 384 kHz, que ya no existe | V |
| `motor/Cargo.toml:44` (crate `ndk` 0.9) | No hay `ndk::` en `src/`; AAudio usa `ndk-sys` (`aaudio.rs:1`). Puede ser que cpal lo necesite | S, **[PC]** compilando sin ella |
| `motor/Cargo.toml:45-47` | El comentario de `ndk-sys` dice "Experimento de salida directa (0.12.0)", pero hoy es la salida de siempre | V |
| `MotorNepantla.TipoRemuestreo.NINGUNO`, `RUBATO_*`; `Backend.CPAL` | Solo se alcanzan desde el Laboratorio | V |
| `--link-libcxx-shared` (`app/build.gradle.kts:144`), `oboe-shared-stdcxx` (`Cargo.toml:41-42`) | `libc++_shared.so` parece hacer falta solo por Oboe (cpal). Sin cpal quizá sobraría | S |

### 7.2 Textos y documentos desactualizados

| Dónde | Qué dice | Realidad |
|---|---|---|
| `motor/src/lib.rs:1-4` | "Motor de audio de Nepantla 0.3" y "AAudio nativo o cpal/Oboe, a elegir" | Motor 0.13.0 (`Cargo.toml:3`); el reproductor solo usa AAudio [V] |
| `MotorNepantla.kt:173-174` | "el motor podrá bajar el búfer… (búfer adaptable, pendiente)" | Ya está hecho (§8) [V] |
| `motor/GAPLESS.md:91-95` | "El soporte Opus queda pendiente" | Opus funciona con libopus [V] |
| `app/ESQUEMA_DIAGNOSTICO_REPRODUCCION.md:30-33`, `:71`, `:112` | Describe la fuente ExoPlayer | ExoPlayer se retiró (`:116-117`) [V] |
| `plan.rs:5`, `aaudio.rs:264` | "nunca deep_buffer" | Correcto hoy, pero contradice el pendiente 2 [V] |

### 7.3 Deuda técnica del motor

1. **Latencia fija en FAST** (`plan.rs:42-45`). Gasta más batería y en el Moto se queda en 48 kHz
   (`docs/historial/Pendientes-0.14.0.md:7-11`) [V el código; el efecto en el Moto viene de la Sonda: S].
   Además `ClaveFlujo` incluye el rendimiento (`salida/mod.rs:231-253`): cambiar a FAST al abrir el EQ
   obligaría a **reabrir el flujo** [V], con un posible corte [PC].
2. **Sin estado `BUFFERING`** hacia Media3 (§2) [V].
3. **La posición se extrapola a 1×** (`ReproductorNepantla.kt:913-915`) [V]. Cuando haya velocidad,
   habrá que cambiarlo.
4. **Sondeo por JSON** cada 250 ms (`ReproductorNepantla.kt:270-305`, `:1085-1096`) [V]. Ya se movió
   fuera del hilo principal y existe `estadoLigero`. Su costo en el teléfono no está medido aquí [PC].
5. **Copia local de `symphonia-codec-aac`** (`Cargo.toml:29-32`) con la propuesta a Symphonia sin
   enviar (`terceros/symphonia-codec-aac/PROPUESTA-SYMPHONIA.md`) [V]. Hay que mantenerla en cada
   versión de Symphonia.
6. **libsoxr y libwavpack vendidos** en `terceros/` y compilados con `cc` (`build.rs`) [V]. Parches
   en `docs/Parches-libsoxr.md`.
7. **Solo arm64-v8a** (`app/build.gradle.kts:141`, `:144`) [V]. En x86 y 32 bits no suena (decidido).
8. **Comandos de `Player` incompletos** para controles externos: sin volumen ni velocidad
   (`ReproductorNepantla.kt:881-889`) [V]. Qué pasa con Android Auto o Wear [PC].

---

## 8. Pendientes que ya están hechos

| Figuraba como pendiente en… | Qué | Evidencia de que está hecho |
|---|---|---|
| `historial/InventarioExoPlayer.md` §4–§5 | Foco que reanuda tras una pérdida transitoria | `ReproductorNepantla.kt:217-223`, `:848-860`; `PausaPorFoco.kt` [V] |
| idem | Wake lock en Core | `ReproductorNepantla.kt:86-112` [V] |
| idem | Mensaje claro sin `.so` | `ReproductorNepantla.kt:771-786`; `PantallaAjustes.kt:248-249` [V] |
| idem §8 (R1–R6) | Retirar `media3-exoplayer`, el selector de motor, `RecuperacionExo` y `OyenteExo` | `app/build.gradle.kts:107-109`; `PlaybackService.kt:62`; sin imports de exoplayer [V] |
| idem R5 | Portadas sin `media3-datasource` | `CargadorPortadas.kt:26-27`; `PlaybackService.kt:41` [V] |
| idem riesgo 3 | Revisar R8 en la APK `rapida` | `.github/scripts/revisar-r8-media3.sh` [V] |
| idem §7 | Opción "Ecualizador" con Core (antes abría el panel del sistema, sin efecto) | `PantallaReproductor.kt:645` → `PantallaEqPrueba` [V] |
| `motor/GAPLESS.md:91-95` | Opus | `Cargo.toml:23-25`; `decodificador.rs:266-274`; `pruebas/formatos/opus.opus` [V] |
| `MotorNepantla.kt:173-174` | Búfer adaptable con la pantalla del EQ | `lib.rs:420-425`; `sesion.rs:191-192`, `:782`, `:826`, `:1641-1645`; prueba `pruebas_cadena.rs:1851` [V] |
| `historial/InventarioExoPlayer.md` §8 riesgo 1 | HE-AAC rechazado en lugar de sonar a medias | `decodificador.rs:191-206`; `pruebas_formatos.rs:509-514` [V] |
| Propuesta de modos, punto 4 | `bits_16` con dither TPDF en Core | `plan.rs:28-33`; `contratos.rs:315-365`. **La parte de la app sigue pendiente** [V] |

De `docs/historial/Pendientes-0.14.0.md` **no hay ninguno terminado** [V]. Resumen de cada uno:

1. Cola: falta.
2. Latencia: sigue en FAST.
3. Modos: no existen.
4. Velocidad: no existe.
5. FFmpeg: no está.
6. EQ final: falta.
7. Propuesta a Symphonia: borrador sin enviar.
8. Rubato en AAudio: no existe.

---

## 9. Riesgos de quitar ExoPlayer y orden de pasos propuesto

### 9.1 Estado

**ExoPlayer ya se quitó en 0.13.0** [V, §1]. Este punto ya no trata de "cómo quitarlo", sino de
**qué riesgos quedan abiertos** y **qué falta para que Core cubra lo que ExoPlayer cubría** (más lo
que nunca existió).

### 9.2 Riesgos que siguen abiertos

1. **Formatos perdidos**: HE-AAC/v2, AC-3/E-AC-3, AMR y 3GP no suenan hasta que llegue FFmpeg (§3).
   El rechazo de AMR y 3GP no tiene prueba [PC].
2. **Velocidad y tono** no existen. La interfaz dice "Próximamente" [V].
3. **Sin respaldo** en dispositivos que no son arm64 (decidido) [V].
4. **R8**: la CI lo revisa en la APK `rapida`, pero no corrí esa revisión [PC].
5. **Controles externos** sin volumen ni velocidad (§7.3 punto 8) [PC con Android Auto o Wear].
6. **Ducking**: se confía en que Android baje el volumen de AAudio [PC en los dos teléfonos].
7. **Proceso muerto = cola perdida**: no es una regresión (ExoPlayer tampoco la guardaba), pero sin
   ExoPlayer no hay nada más que la cubra [V].
8. **Informes viejos con `EXOPLAYER`**: se leen. No hay que borrar esa rama [V].

### 9.3 Orden de pasos propuesto (un bloque y un commit por paso)

Formato de commit: el de las ramas de motor, `Nepantla 0.14.0 #N: …`. Los primeros pasos son de bajo
riesgo; después siguen las prioridades de `docs/historial/Pendientes-0.14.0.md`. **Nada se empieza sin tu OK.**

| # | Bloque | Archivos | Cómo se verifica | Riesgo |
|---|---|---|---|---|
| 1 | Esta auditoría | `docs/AUDITORIA_MOTOR.md` | Tu revisión | Ninguno |
| 2 | Documentos y comentarios al día (§7.2), sin cambiar lógica | `motor/src/lib.rs:1-4`, `MotorNepantla.kt:173-174`, `motor/GAPLESS.md:91-95`, `app/ESQUEMA_DIAGNOSTICO_REPRODUCCION.md`, `motor/Cargo.toml:45` | Compila igual | Muy bajo |
| 3 | Limpiar lo sin uso del motor: pruebas y paso de CI de 384 kHz, parámetros `_`, y el crate `ndk` **si** compila sin él | `remuestreo.rs:534-556`, `compilar-apk.yml:60`, `plan.rs`, `sesion.rs:2383`, `Cargo.toml:44` | `cargo test --lib` y `cargo ndk … build` en CI | Bajo |
| 4 | **Guardar y recuperar la cola y la posición** (pendiente 1) | `ReproductorNepantla.kt` (o una clase nueva en la app), `PlaybackService.kt`. Decidir si también va `onPlaybackResumption` de Media3 | Matar el proceso con `adb` y volver | Medio |
| 5 | **Latencia**: `NONE` o `POWER_SAVING` al reproducir y FAST solo con la pantalla del EQ (pendiente 2) | `plan.rs:42-45`, `sesion.rs:1294-1305`, `salida/mod.rs` (`ClaveFlujo`), `ReproductorNepantla.kt` | La Sonda confirma `deep_buffer`; probar el corte al abrir el EQ | Medio-alto (reabrir el flujo) |
| 6 | Estado `BUFFERING` hacia Media3 mientras el motor llena el búfer | `ReproductorNepantla.kt:897-902` | Notificación y diagnóstico (`DiagnosticoReproduccion.kt:568`) | Bajo |
| 7 | **Rubato en AAudio** (pendiente 8): que el plan respete el remuestreador pedido | `sesion.rs:2383-2392`, `PreferenciasMotor.kt:37-43`, `CalidadAudio.kt:306` | `pruebas_cadena` con Rubato y plan; escucha en el teléfono | Medio |
| 8 | **Regla de salida y modos Automático / Manual / Avanzado** (pendiente 3). Incluye `bits_16` desde la app, salida float y el cambio de nombre de `modoAvanzado` | `DetectorSalida.kt`, `plan.rs`, `aaudio.rs`, `PantallaAjustes.kt`, `CalidadAudio.kt` | **Bloqueado** hasta tener el perfil de dispositivo de la Sonda y las pruebas de batería | Alto |
| 9 | **Velocidad y tono en Core** (pendiente 4) | Motor (etapa nueva; Rubato Sinc es la base prevista, `remuestreo.rs:8-9`), `ReproductorNepantla.kt:881-889` y `:913-915`, `HojasReproductor.kt:552` | Pruebas de cadena; gapless con velocidad ≠ 1 | Alto |
| 10 | **FFmpeg** para HE-AAC, AC-3/E-AC-3, AMR y 3GP (pendiente 5) | `motor/Cargo.toml`, `decodificador.rs`, `build.gradle.kts` | Archivos de prueba nuevos en `motor/pruebas/formatos` | Alto (licencia y tamaño del APK [S]) |

Los pasos 2, 3 y 6 no dependen de nada. El 7 conviene antes del 8, porque el modo Manual lo necesita.
El crossfade (§2) no está en ninguna lista: **decisión tuya** si entra en 0.14.0.
