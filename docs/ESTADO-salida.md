# Estado de la salida de audio en Android (motor 0.34.6)

Al **26 de diciembre de 2026**. Cómo se adapta Core a AudioFlinger, el mezclador de Android: frecuencia, formato, búfer,
cambios de dispositivo y errores. **Los cambios de la 0.34.4 y AudioTrack (0.34.6) no se han probado en un teléfono.** El USB exclusivo va aparte y no entra en la RC.

## Lo que ya estaba bien (revisado en el código)

- La frecuencia sale de un sondeo de la ruta actual, y SoXR convierte a esa frecuencia exacta.
- El formato se lee del hardware (Android 14) o de un perfil medido: 16 bits con dither, o float.
- Si Android rechaza un formato, la baja latencia o una frecuencia fija, hay a dónde bajar.
- El callback no se bloquea ni pide memoria, y admite cualquier tamaño de ráfaga.
- El uso es siempre MEDIA / MÚSICA, y se comprueba lo que Android aceptó.
- Pausa larga, foco de audio y audífonos desconectados ya se atienden.

## Lo que se corrigió en la 0.34.2

| Qué pasaba | Ahora |
|---|---|
| Solo la desconexión reabría la salida. Con otro error de AAudio (Android 11 puede decir «tiempo agotado» al conectar audífonos), 8 s de silencio y se saltaba la canción | Cualquier error de la salida abre otra en la misma posición |
| Si Android no abría nada por un momento, los 3 intentos se gastaban enseguida y quedaba en pausa | Se espera 250, 500 y 1000 ms entre intentos |
| Al conectar un dispositivo, el sondeo podía leer la frecuencia del anterior, y el plan se quedaba con ella | Si el sondeo pasó por otra salida, se repite hasta dos veces, cada 150 ms |
| Antes de Android 13 no se sabía a qué dispositivo iba la música: ni nombre, ni reutilizar el flujo | Se toma del sondeo |
| La memoria de un flujo se liberaba al cerrarlo. Un aviso atrasado de Android podía leerla y cerrar la app | Se para, se espera 10 ms, se cierra y se guarda 5 s |
| Los cortes que cuenta AAudio solo se anotaban | Además, su búfer crece una ráfaga, si cabe (`BUFER_SALIDA_AGRANDADO`) |
| El aviso de que Android remuestrea se fiaba del sondeo | Manda lo que dice el flujo que suena, si Android 14 lo da |

## Música que se detiene sola (Nepantla 0.14.3, 27 de diciembre de 2026)

Andrew la reportó: a veces, con la pantalla apagada o en otra app. No hay un reporte de cuando pasa: estas causas salieron de leer el código. La primera se provocó
en el emulador con la 0.14.1 (`llamada-larga.sh`, Android 14): Android cerró el servicio durante la llamada («Stopping service due to app idle»), y al
colgar la música ya no volvió. Las otras no se han visto fallar.

| Qué pasaba | Ahora |
|---|---|
| Una llamada u otra app con el audio más de 10 minutos: Media3 quitaba el primer plano y Android cerraba el servicio: al terminar, la música ya no volvía | Se dice como «callada por el foco», no como pausa, y conserva el primer plano |
| Microcorte de los audífonos con la pantalla apagada: el teléfono se dormía en pausa y lo notaba tarde | No se duerme hasta 8 s después, y cuenta la hora en que Android avisó que volvieron |
| La salida perdida 4 veces en 10 s dejaba la música en pausa | Se insiste un minuto, cada vez con más espera (`RecuperacionSalida`) |
| Al abrir cada canción que no se encadena se volvía a pedir el foco, y si Android lo negaba, pausa | Con el foco puesto no se vuelve a pedir |

Siguen siendo pausas a propósito: otra app de música o de video que toma el audio y no lo devuelve, y quitar los audífonos.

`RegistroParadas` guarda siempre la hora y el motivo de las últimas 40, sin canciones; salen en «Exportar reporte», en «Por qué se detuvo la música».

## Qué probar en un teléfono

Con la APK de esta rama y grabando una sesión en el panel de diagnóstico. Al final, exportar el informe (no se sube al repositorio).

1. **Conectar y quitar audífonos** de cable y USB mientras suena, 5 veces cada uno. Al conectar sigue en la misma posición; al quitar,
   pausa. En el informe, `PLAN_SALIDA` lleva la frecuencia del dispositivo nuevo, y no hay `SESION_ATORADA`.
2. **Bluetooth**: conectar, apagar los audífonos y volver a encenderlos.
3. **Saltar 20 canciones deprisa** y cambiar de dispositivo a la vez. La app no se cierra.
4. **Pausar 15 s**, conectar otro dispositivo y reanudar.
5. **Media hora con la pantalla apagada** y otra app pesada abierta. Anotar cuántos `SUBDESBORDAMIENTO_SISTEMA` hay, y si detrás sale
   `BUFER_SALIDA_AGRANDADO`.
6. **Buscar `REMUESTREO_PROBABLE_ANDROID`** en el informe con cada salida. Con el ajuste automático no debería salir.
7. **Reiniciar el audio de Android** mientras suena. Solo con root (el G8 con LineageOS y «Depuración con root»):
   `adb root` y `adb shell killall audioserver`. La música vuelve sola en unos segundos.

## Lo que falta, por decidir después de medir

- **Capacidad del búfer.** Core no pide ninguna. Si `salida.capacidad_bufer_frames` es igual al tamaño, no puede crecer, y habría que pedir
  más al abrir. Es seguro para la música, pero sube la latencia. Depende de la prueba 5.
- **Códec Bluetooth que cambia a media canción** (por ejemplo, de AAC a LDAC). Desde la 0.34.4 se corrige al abrir la siguiente salida, no en el
  momento: lo que dice el flujo se lee al abrirlo.
- **Retraso del Bluetooth.** La posición cuenta lo que se entregó a Android, no lo que ya se oye. Descontarlo sería una función nueva.

## Otras marcas (0.34.4)

Decisión de Andrew (25 dic 2026): es obligatorio que se ajuste solo en Xiaomi, Samsung y otras marcas, no solo en los teléfonos que tiene.

Core no lleva una lista de marcas: mide cada teléfono al abrir la salida. Así también sirve para uno que nadie probó.

| Qué cambia entre marcas | Qué hace Core |
|---|---|
| Frecuencia del mezclador | La sondea. Desde la 0.34.4, con baja latencia, como lo que va a sonar: antes podía leer la de otro mezclador |
| Esa frecuencia cambia después (un ajuste de sonido de la marca, otro códec) | 0.34.4: si el flujo dice otra, se vuelve a sondear y se reabre una vez, con un corte breve. Solo Android 14 en adelante |
| La app va a otro dispositivo que el resto («Sonido de aplicación separado» de Samsung, Android Auto) | 0.34.4: manda la salida por la que pasó el sondeo, y con ella el nombre, el ecualizador y el crossfeed |
| 16, 24 o 32 bits | Se lee en Android 14 en adelante. Antes Android no lo dice: sale en float, salvo que haya un perfil medido |
| Directo al hardware (MMAP) o por AudioFlinger | Funciona con los dos. Desde la 0.34.4 el informe dice cuál fue (`salida.mmap`) |
| Tamaño de ráfaga y de búfer | Los decide Android, y el búfer crece si hay cortes |

Se revisó la lista de fallos por marca que Google mantiene en Oboe (`QuirksManager.cpp`). Los de Samsung con Exynos y los de Qualcomm son de grabar, de
mono o del modo exclusivo. Core sale en estéreo y compartido, así que ninguno le toca. De Xiaomi no hay ninguno anotado; eso no prueba que no los tenga.

**Efectos de la marca** (Dolby, ecualizador de Samsung o Xiaomi): es probable que no se oigan en Nepantla, porque las salidas rápidas no suelen
llevar los efectos generales. Falta comprobarlo. Desde la 0.34.6 se puede probar con AudioTrack, que no pide baja latencia.

### Qué probar en un Samsung o un Xiaomi

1. Reproducir por el altavoz, Bluetooth y USB, y exportar un informe con cada uno. Mirar `frecuencia_mezclador_sondeo`, `hardware`, `mmap` y
   `modo_rendimiento`, y que no quede `REMUESTREO_PROBABLE_ANDROID` después de `FRECUENCIA_VIEJA`.
2. **Samsung:** Ajustes › Sonidos › «Sonido de aplicación separado», con Nepantla a unos audífonos Bluetooth. La app debe mostrar los audífonos, no el altavoz.
3. **Samsung:** cambiar Dolby Atmos y el escalador UHQ mientras suena por cable o USB.
4. **Xiaomi:** encender y apagar los efectos de sonido, y media hora con la pantalla apagada. HyperOS puede cerrar apps en segundo plano: si se
   corta, anotar si estaba en «Sin restricciones» de batería.

## Android Auto por USB: cómo iría el sonido

La función se planea aparte. Lo que sigue sale de una medición ajena en un Samsung con Android 9 y conexión inalámbrica, no de una nuestra:

- Android Auto pide a Android todo lo marcado como MÚSICA y lo lleva al coche. Core ya lo marca así, por lo que debería sonar sin hacer nada.
- El teléfono lo entrega a **48 kHz**. Core convierte con SoXR a esa frecuencia. Lo que pase después, hasta la bocina, lo deciden Android Auto y el coche.
- El cable USB del coche **no es un DAC**: ahí viaja la conexión de Android Auto, así que el USB exclusivo no aplica.
- **Ojo con el LG G8 y la ROM de LG:** marca lo de baja latencia como JUEGO. Si Android Auto solo recoge MÚSICA, podría sonar en el teléfono y no en el coche.

Para probarlo hoy: conectar el teléfono al coche, poner una canción en Nepantla desde el teléfono y exportar el informe.

## AudioTrack

AAudio y AudioTrack son dos puertas al mismo mezclador. AudioTrack es la clásica, en Java; AAudio, la nueva, para código nativo como Core. Cambiar una
por otra no mejora el sonido por sí solo.

Decisión de Andrew (26 dic 2026): activarla. Desde la 0.34.6 se elige en Ajustes › Audio › Salida (fuera de Simple). **AAudio sigue puesta de fábrica**, y
quien no toque nada no nota ningún cambio. Sin probar en un teléfono.

| | AAudio | AudioTrack |
|---|---|---|
| Mezclador | El de baja latencia | El normal, que en muchos teléfonos es el de ahorro (`deep_buffer`) |
| Búfer de Android | Unas ráfagas | 120 ms, o el mínimo que pida Android si es más |
| Efectos del sistema (Dolby y otros) | Es probable que no lleguen | Es probable que sí. Depende de la marca |
| Frecuencia más alta | Hasta 384 kHz, si Android la abre | 192 kHz; con más, sale a la del mezclador |
| 24 y 32 bits enteros | Android 12 en adelante | Igual |

- El audio es el mismo: lo llena la misma función (`salida/escritor.rs` y `llenar_crudo`). Pausar, saltar y el ecualizador tardan en oírse lo que dura
  su búfer, y la posición (y la letra) puede ir esa décima por delante.
- La frecuencia se mide en el mezclador normal, que en algunas marcas no es la del de baja latencia.
- **Si no abre, sale por AAudio** (`AUDIOTRACK_NO_ABRIO`). Si falla mientras suena, la música vuelve en la misma posición por AAudio, y AudioTrack no se
  intenta en 30 s.
- La pista la crea `SalidaAudioTrack.kt`, y el motor le escribe por JNI desde un hilo propio. `SalidaAudioTrackTest` compara las firmas de los dos lados.
- La salida de bajo consumo (offload) es otra cosa: Android decodifica el MP3 o el FLAC por su cuenta, y se perdería todo lo de Core. No se hizo.

### Qué probar

1. Audio › Salida › AudioTrack con una canción sonando: sigue en la misma posición. En «Ahora», «Por» dice AudioTrack.
2. Pausar, reanudar, buscar y saltar 20 canciones deprisa. Pausar 15 s y reanudar. Un álbum sin silencios entre canciones.
3. El final de la última canción de una lista: no se corta.
4. Quitar y poner audífonos, y Bluetooth. Media hora con la pantalla apagada.
5. Comparar con AAudio los efectos del teléfono (Dolby, ecualizador de la marca).
6. Exportar un informe. Si dice `AUDIOTRACK_NO_ABRIO`, el motivo va al lado.

**Por comprobar en un teléfono (27 dic 2026):** AudioTrack puede contar un corte falso al empezar cada canción. La pista arranca vacía, y la documentación de Android dice que así ya
cuenta como sin datos. Con AudioTrack, tres canciones de principio a fin y «Exportar reporte»: si sale `SUBDESBORDAMIENTO_SISTEMA` al empezar cada una, hay que descontarlo. Mientras
no se vea, no se cambia nada. Solo afectaría la cuenta, no el sonido.

## Fuentes

- El audio de Android visto desde un reproductor: <https://nift4.org/2025/08/09/android-audio-stack-music-player/>
- Fallos por marca en Oboe: <https://github.com/google/oboe/blob/main/src/common/QuirksManager.cpp>
- Android Auto y `remote_submix`: <https://github.com/BadAccuracyID/a2dpforce>

- Guía de AAudio: <https://developer.android.com/ndk/guides/audio/aaudio/aaudio>
- Oboe, la librería de Google, leída para saber de qué fallos de Android se protege (no se copió código):
  <https://github.com/google/oboe/blob/main/src/aaudio/AudioStreamAAudio.cpp>
