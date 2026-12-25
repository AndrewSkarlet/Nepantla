# Estado de la salida de audio en Android (motor 0.34.2)

Al **25 de diciembre de 2026**. Cómo se adapta Core a AudioFlinger, el mezclador de Android: frecuencia, formato, búfer,
cambios de dispositivo y errores. **Nada de la 0.34.2 se ha probado en un teléfono.** El USB exclusivo va aparte y no entra en la RC.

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
- **Dos mezcladores a distinta frecuencia.** El sondeo va sin baja latencia y puede pasar por otro mezclador que lo que suena. Ahora se
  avisa; si la prueba 6 lo encuentra, se propone reabrir a la frecuencia del flujo real.
- **Códec Bluetooth que cambia con el dispositivo ya conectado** (por ejemplo, de AAC a LDAC). Android no avisa a la app como un dispositivo
  nuevo, así que no se vuelve a sondear. Es una suposición: falta verlo en un teléfono.
- **Retraso del Bluetooth.** La posición cuenta lo que se entregó a Android, no lo que ya se oye. Descontarlo sería una función nueva.

## Fuentes

- Guía de AAudio: <https://developer.android.com/ndk/guides/audio/aaudio/aaudio>
- Oboe, la librería de Google, leída para saber de qué fallos de Android se protege (no se copió código):
  <https://github.com/google/oboe/blob/main/src/aaudio/AudioStreamAAudio.cpp>
