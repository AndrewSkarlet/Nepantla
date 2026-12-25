# Estado de USB exclusivo (rama `motor/usb-exclusivo`)

Al **25 de diciembre de 2026**. Las reglas fijas están en [CLAUDE.md](../CLAUDE.md).

| # | Bloque | Estado |
|---|---|---|
| 1 | Leer el DAC: formatos, volumen y si sirve, en Nepantla Depuración | Hecho. Probado por Andrew con los EarPods y el KT (25 dic 2026) |
| 2 | Sonar: prototipo a 24 bits y 48 kHz, siempre apagado al abrir la app | Suena en el Motorola con los EarPods, visto por adb (24 dic): a su velocidad, sin cortes al reproducir y al saltar, y las teclas mueven el volumen. Con la pantalla apagada 20 s siguió a su paso, pero no se leyeron los cortes. **Falta que Andrew lo escuche**, y el KT y el G8 |
| 3 | Desconexión y salida | A medias: si se va el DAC, pausa y no pasa a la bocina; al salir pide reconectarlo. Falta no dejar tocar nada hasta entonces |
| 4 | Más formatos, y el registro de formato, búfer y cortes | Falta |

Después: AudioTrack, DoP y UPnP/DLNA, cada uno con su plan.

## Decisiones de Andrew

- **Plan en cuatro bloques**, con su OK (24 dic 2026). La rama empezó al unirse `motor/dsp-64` a `main`.
- **Los formatos se leen del DAC**, no van fijos en el código.
- **Volumen seguro**: empieza bajo y nunca salta al máximo.
- **Si se desconecta o falla, pausa**, y no pasa a la bocina. Al salir, el DAC se devuelve a Android.
- **Al salir del modo exclusivo**, Nepantla pausa y pide desconectar y conectar el DAC (25 dic 2026). No suena nada hasta entonces.
- **«Preguntarle más» se quitó** (25 dic 2026): las frecuencias y el volumen se leen al entrar al modo exclusivo, donde el DAC ya se toma.
- **DoP** solo con ruta exacta y un DAC que lo acepte; si no, DSD a PCM.

## Código propio, sin libusb

- libusb es LGPL. `nusb` (Rust, Apache/MIT) no tiene envíos isócronos, los que usa el audio: solo control, bulk e interrupt (mirado en la 0.2.10).
- Se habla con usbfs de Linux por el descriptor que da Android (`UsbDeviceConnection.fileDescriptor`), con lo que hace falta para un DAC.
- Los descriptores se leen con la especificación pública de USB Audio 1 y 2 (`motor/src/usb/`). USB Audio 3 se reconoce, y se dice que no se sabe usar.

## Lo que se sabe de Android

Leído en su código fuente el 25 dic 2026. Lo de tomar y devolver ya se vio en los teléfonos (abajo):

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
- **Quitarle el DAC a Android deja mudo todo el teléfono hasta reconectarlo**, aunque se le devuelva. Pasa en el Motorola y en el G8, con los dos DAC, y lo hacía el botón
  «Preguntarle más», que se quitó.
- **La causa, vista por adb en el Motorola** (MediaTek mt6878, Android 17, con los EarPods): Linux sí recupera el DAC (misma tarjeta, con sus archivos nuevos) y Android lo da por
  bueno, pero manda la música por un camino que ahorra batería (`usb_offload`) y ese ya no arranca: `AudioUSBOffload: enableUSBStream(), ioctl enable playback fail! ret -1 errno 14`.
  Se queda mudo todo el sistema, y la app no tiene cómo enterarse. Desconectar y conectar el DAC lo arregla.
- **Reiniciar el puerto (`USBDEVFS_RESET`) no lo arregla**. Probado por adb el 24 dic, con los EarPods recién conectados, sonando bien y en reposo: Linux lo reinicia, Android lo ve, y
  `usb_offload` da el mismo error 14. Lo más probable es que ese módulo solo se prepare cuando Android ve conectar el DAC, y una app no puede mandar ese aviso.
- En el G8 (Qualcomm, LineageOS) el efecto es el mismo, según Andrew. No se ha mirado su registro por adb: la causa puede ser parecida, pero no está comprobada.

## Cómo suena (bloque 2)

- `motor/src/usb/exclusivo.rs`: entrar, mandar el audio y el volumen. `usbfs.rs`: hablar con Linux. `UsbDac.kt`: el permiso, tomar el DAC y soltarlo.
- La cadena no cambia: el USB entra donde se abre la salida (`salida::abrir`). Con el modo encendido, es el DAC o nada.
- **Volumen**: antes de abrir la salida se pone el del DAC en −40 dB y se lee otra vez. Si no obedeció, lo baja Nepantla. Sube 25 dB por segundo como mucho y baja enseguida. Va de
  mudo a 0 dB en pasos de 2 dB, y lo mueven las teclas, la barra del reproductor y Nepantla Depuración. Si lo baja el DAC, la música sale exacta.
- **Envíos** de 5 ms, con 50 ms en camino. Solo 48 kHz y 24 bits en 3 bytes; lo demás se convierte antes, como siempre.
- En pausa se sigue mandando silencio, y eso gasta. Queda para el bloque 4.

## Cómo probar el bloque 2

**Sin los audífonos puestos la primera vez.** Ajustes › Nepantla Depuración › DAC USB:

1. Encender «Modo exclusivo» y dar play. Acercarse poco a poco: debe oírse bajo.
2. Subir y bajar con las teclas y con la barra. Pausar, saltar, cambiar de canción, y apagar la pantalla unos minutos: sin cortes ni ruidos.
3. Desconectar el DAC con la música sonando: pausa, y nada sale por la bocina.
4. Apagar el modo, reconectar el DAC, y ver que Android vuelve a sonar.

## Cómo probar el bloque 1

En Ajustes › Nepantla Depuración › DAC USB, con el KT y con los EarPods, en los dos teléfonos:

1. «Leer el DAC», y dar el permiso. Sale qué es y sus formatos. La música no se corta.
2. «Exportar reporte» lleva todo.
