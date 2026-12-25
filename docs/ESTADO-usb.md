# Estado de USB exclusivo (rama `motor/usb-exclusivo`)

Al **25 de diciembre de 2026**. Las reglas fijas están en [CLAUDE.md](../CLAUDE.md).

| # | Bloque | Estado |
|---|---|---|
| 1 | Leer el DAC: formatos, frecuencias, volumen y si sirve, en Nepantla Depuración | Hecho. Lee bien los EarPods y el KT (Andrew, 25 dic 2026). **Al devolverlos, el Motorola se queda mudo hasta reconectarlos**, y no se puede arreglar desde la app |
| 2 | Sonar: prototipo a 24 bits y 48 kHz, apagado de fábrica | Falta |
| 3 | Desconexión y salida | Falta |
| 4 | Más formatos, y el registro de formato, búfer y cortes | Falta |

Después: AudioTrack, DoP y UPnP/DLNA, cada uno con su plan.

## Decisiones de Andrew

- **Plan en cuatro bloques**, con su OK (24 dic 2026). La rama empezó al unirse `motor/dsp-64` a `main`.
- **Los formatos se leen del DAC**, no van fijos en el código.
- **Volumen seguro**: empieza bajo y nunca salta al máximo.
- **Si se desconecta o falla, pausa**, y no pasa a la bocina. Al salir, el DAC se devuelve a Android.
- **DoP** solo con ruta exacta y un DAC que lo acepte; si no, DSD a PCM.

## Código propio, sin libusb

- libusb es LGPL. `nusb` (Rust, Apache/MIT) no tiene envíos isócronos, los que usa el audio: solo control, bulk e interrupt (mirado en la 0.2.10).
- Se habla con usbfs de Linux por el descriptor que da Android (`UsbDeviceConnection.fileDescriptor`), con lo que hace falta para un DAC.
- Los descriptores se leen con la especificación pública de USB Audio 1 y 2 (`motor/src/usb/`). USB Audio 3 se reconoce, y se dice que no se sabe usar.

## Lo que se sabe de Android

Leído en su código fuente el 25 dic 2026; **falta verlo en los teléfonos**:

- Tomar el DAC le quita el controlador a Android, y devolverlo se lo vuelve a conectar (`releaseInterface`).
- Se toman todas las interfaces de audio, la de control primero, y se devuelven al revés. Por lo que se conoce del controlador de Linux, tomar solo una lo deja a
  medias y no puede recuperar el DAC.
- Un DAC con micrófono no pide el permiso de grabar: Android solo avisa. Con el micrófono apagado en los ajustes de privacidad, no deja abrirlo.

## Los DAC de Andrew

Leídos con el bloque 1:

| | EarPods USB-C (en el Motorola) | KT USB Audio (en el Motorola) |
|---|---|---|
| Clase | USB Audio 2 | USB Audio 1 |
| Formatos | 24 y 16 bits, estéreo, 44.1 y 48 kHz | 24 y 16 bits, estéreo, 44.1, 48 y 96 kHz |
| Quién lleva el ritmo | El reloj del USB (síncrono, sin retorno) | El teléfono (adaptativo) |
| Volumen propio | Uno por canal, de −60 a 0 dB | Uno por canal, de −50 a 0 dB |
| Sirve para el prototipo | Sí | Sí |

- **Los dos estaban en 0 dB, su máximo**, al leerlos: Android baja el volumen antes, en el teléfono. En modo exclusivo eso ya no pasa, así que mandar la música tal cual
  sonaría a todo volumen. El bloque 2 tiene que bajar el volumen **antes** de mandar la primera muestra.
- Ninguno de los dos pide retorno: a 48 kHz bastan paquetes del mismo tamaño; a 44.1 kHz no son todos iguales.
- **«Preguntarle más» deja a Android sin sonido por el DAC, con los dos.** «Leer el DAC», que no se lo quita, no. `releaseInterface` contesta que sí con solo soltarlo: no dice si el
  controlador de Android volvió, y no se comprobaba. Ahora se mira quién lo tiene (`motor/src/usb/devolucion.rs`), se insiste hasta 3 s y el informe lo dice.
- **La causa, vista por adb en el Motorola** (MediaTek mt6878, Android 17, con los EarPods): Linux sí recupera el DAC (misma tarjeta, con sus archivos nuevos) y Android lo da por
  bueno, pero manda la música por un camino que ahorra batería (`usb_offload`) y ese ya no arranca: `AudioUSBOffload: enableUSBStream(), ioctl enable playback fail! ret -1 errno 14`.
  Se queda mudo todo el sistema, y la app no tiene cómo enterarse. Desconectar y conectar el DAC lo arregla.
- **Reiniciar el puerto (`USBDEVFS_RESET`) no lo arregla**. Probado por adb el 24 dic, con los EarPods recién conectados, sonando bien y en reposo: Linux lo reinicia, Android lo ve, y
  `usb_offload` da el mismo error 14. Lo más probable es que ese módulo solo se prepare cuando Android ve conectar el DAC, y una app no puede mandar ese aviso.
- **Falta decidir (Andrew)**: en estos teléfonos, al salir del modo exclusivo, pedir que se desconecte y conecte el DAC, y no tocar nada hasta entonces. Y si «Preguntarle más» se queda
  con un aviso o se quita: esos datos se pueden leer al entrar al modo exclusivo. En el G8 (Qualcomm) falta mirar si pasa.

## Cómo probar el bloque 1

En Ajustes › Nepantla Depuración › DAC USB, con el KT y con los EarPods, en los dos teléfonos:

1. «Leer el DAC», y dar el permiso. Sale qué es y sus formatos. La música no se corta.
2. En pausa, «Preguntarle más». Salen sus frecuencias y su volumen.
3. Dar play: debe sonar por el DAC como siempre. Si no, desconectarlo y conectarlo, y anotarlo.
4. La última línea, «Al devolverlo», dice cómo quedó. Si no suena, probar también con otra app antes de desconectarlo.
5. «Exportar reporte» lleva todo.
