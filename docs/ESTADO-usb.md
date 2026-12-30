# Estado de USB exclusivo (motor 0.45.0)

Al **30 de diciembre de 2026**. La rama de antes, `motor/usb-exclusivo`, queda como respaldo. Va en la RC, apagado de fábrica y sin ser prioridad: decisión de Andrew (26 dic 2026), que cambia la del 25. Las reglas fijas están en [CLAUDE.md](../CLAUDE.md).

| # | Bloque | Estado |
|---|---|---|
| 1 | Leer el DAC: formatos, volumen y si sirve | Hecho. Ya no tiene botón: se lee al tomarlo. Probado por Andrew con los EarPods y el KT (25 dic 2026) |
| 2 | Sonar: prototipo a 24 bits y 48 kHz, siempre apagado al abrir la app | Suena en el Motorola con los EarPods, visto por adb (24 dic): a su velocidad, sin cortes al reproducir y al saltar, y las teclas mueven el volumen. Con la pantalla apagada 20 s siguió a su paso, pero no se leyeron los cortes. **Falta que Andrew lo escuche**, y el KT y el G8 |
| 3 | Desconexión y salida | Hecho, sin probar en un teléfono. Si se va el DAC, pausa y no pasa a la bocina; al salir pide reconectarlo, y ni la música, ni la radio, ni PlaylistDJ suenan hasta entonces |
| 4 | Más formatos, y el registro de formato, búfer y cortes | Hecho, probado solo con un DAC simulado. Cada canción va en su frecuencia, a 16, 24 o 32 bits |
| 5 | DAC que llevan su propio reloj (asíncronos): leer su retorno | Versión sencilla en el motor, apagada y sin interruptor (motor 0.45.0). Probada solo con un DAC simulado: Andrew no tiene uno asíncrono |

Después: AudioTrack, DoP y UPnP/DLNA, cada uno con su plan.

## Decisiones de Andrew

- **Botón BitPerfect** (26 dic 2026): enciende el USB exclusivo y deja todo en neutro. Qué hace y qué dice, abajo.
- **Plan en cuatro bloques**, con su OK (24 dic 2026). La rama empezó al unirse `motor/dsp-64` a `main`.
- **Los formatos se leen del DAC**, no van fijos en el código.
- **Volumen seguro**: empieza bajo y nunca salta al máximo.
- **Si se desconecta o falla, pausa**, y no pasa a la bocina. Al salir, el DAC se devuelve a Android.
- **Al salir del modo exclusivo**, Nepantla pausa y pide desconectar y conectar el DAC (25 dic 2026). No suena nada hasta entonces. Desde el 26 dic, solo donde hace falta (abajo).
- **«Preguntarle más» se quitó** (25 dic 2026): las frecuencias y el volumen se leen al entrar al modo exclusivo, donde el DAC ya se toma.
- **DoP** solo con ruta exacta y un DAC que lo acepte; si no, DSD a PCM.

## Código propio, sin libusb

- libusb es LGPL. `nusb` (Rust, Apache/MIT) no tiene envíos isócronos, los que usa el audio: solo control, bulk e interrupt (mirado en la 0.2.10).
- Se habla con usbfs de Linux por el descriptor que da Android (`UsbDeviceConnection.fileDescriptor`), con lo que hace falta para un DAC.
- Los descriptores se leen con la especificación pública de USB Audio 1 y 2 (`motor/src/usb/`). USB Audio 3 se reconoce, y se dice que no se sabe usar.

## Lo que se sabe de Android

Leído en su código fuente el 25 dic 2026. Lo de tomar y devolver ya se vio en los teléfonos (abajo):

- Tomar el DAC le quita el controlador a Android, y devolverlo se lo vuelve a conectar (`releaseInterface`).
- Desde la 0.33.0 primero se intenta tomar solo la de salida (abajo). Si no se puede, se toman todas las interfaces de audio, la de control primero, y se devuelven al revés. Por lo que se conoce del controlador de Linux, tomar solo la de control lo deja a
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
- **La salida para el Motorola** (interfaz 0.9.0, aprobada por Andrew el 26 dic 2026; **sin probar todavía desde Nepantla**): avisarle a Android que el DAC se fue y volvió, con
  `setWiredDeviceConnectionState`. El otro hilo lo hizo por adb, una vez y con el KT: el error 14 se quitó, y Andrew lo oyó sonar. Pide un permiso que tiene adb y no una app, así que
  va por Shizuku (`AvisoDac.kt`), y solo en teléfonos con MediaTek y Android 13 o más nuevo. Sin Shizuku, sin permiso o si falla, se sigue pidiendo reconectar.
  - Orden: soltar el DAC, esperar a que Linux recupere la tarjeta, quitar la salida, 100 ms, quitar el micrófono, 600 ms, poner la salida, 100 ms, poner el micrófono. Solo con la salida no
    bastó en el KT. Por adb fueron unos 420 ms de espera; el mínimo no se midió.
  - Todo va en pausa: entre medias Android enciende la bocina cerca de medio segundo. No se reanuda sola.
  - El tipo, la dirección y el nombre se leen de Android cada vez. Con dos DAC conectados y sin saber cuál es, no se toca ninguno.
  - Si algo falla a la mitad, se intenta ponerlo de todos modos, salvo que el DAC ya no esté.
  - La app no puede ver el error 14: dice que Android volvió a ver el DAC, no que suena.
  - Falta: probarlo con los EarPods, y con un DAC sin micrófono, donde no se sabe si basta con la salida.
- **En el G8 la causa es otra** (Qualcomm, LineageOS, con el KT; medido por adb el 26 dic 2026 con el motor 0.35.0): Android sí recupera el DAC y le manda la música, sin errores,
  pero el volumen propio del DAC se quedaba donde lo dejó Nepantla (52 de 100, unos −24 dB) hasta reconectarlo. Desde la 0.35.1 se leen su volumen y su silencio antes de tocarlos,
  y se devuelven al salir, ya callado, y también si no se pudo entrar. Con los EarPods pasaba lo mismo: de −8 dB antes de entrar a −40 al salir. Falta comprobar el arreglo en el teléfono.
- **Visto por Andrew en el G8 con la 0.35.1** (26 dic 2026): el volumen ya regresa, pero después se oye un ruido rasposo, como de grabación vieja. Es continuo, sale en otras apps y se quita al
  reconectar. Android abre los EarPods igual antes y después (48 kHz, 16 bits), así que la causa no se sabe todavía. Lo más probable es
  que el reloj del DAC se quede en la frecuencia de la última canción: la 0.35.2 también lo guarda y lo devuelve. Si no basta, en Nepantla Depuración hay una prueba para reiniciar
  el DAC al salir (`USBDEVFS_RESET`), apagada al abrir la app.
- **Medido por el otro hilo en el G8** (26 dic 2026, EarPods, 0.35.1): el volumen vuelve a 104 de 120, el que tenía. Tras una canción de 44.1 y tras una de 48, todo lo que se ve desde
  Android es igual y sin errores, pero Andrew lo oye **raspar solo tras la de 44.1**: Android abre a 48 kHz y el DAC se queda en 44.1. El reloj no se ve desde ahí: desde la 0.35.3 se lee después de devolverlo y queda en el diagnóstico (`USB_RELOJ`). Si no contestó cuál tenía, se deja en 48 kHz.
- **Reconectar ya solo se pide en los teléfonos con MediaTek** (Andrew pidió quitarlo el 26 dic 2026, para probar en el G8). Se reconocen por el fabricante del procesador (`quedaMudoAlSalir`).
- Si Android mata la app con el modo encendido, el volumen no se devuelve: hay que reconectar el DAC.

## Probado por Andrew con la APK única (26 dic 2026)

Motorola con el KT, Nepantla 0.8.0 Beta y motor 0.37.0:

- «En general va bien». De 96 a 48 kHz se oye bien; de 48 a 44.1, un corte minúsculo: el registro dice 76 y 77 ms sin audio, por el cambio de reloj.
- El registro y la pantalla de Audio decían «mezclador» y «AAudio» aunque la música iba directo al DAC. **Era solo el texto**: corregido en el motor 0.37.1 y la interfaz 0.12.1.
- Tres cortes (20:07:19, 20:08:45 y 20:10:48), que Andrew relaciona con cambiar de aplicación o regresar a Nepantla. **La cuenta es de Nepantla, no de AAudio**: pasaron más de 50 ms
  entre dos envíos, que era todo lo que había en camino, así que el DAC sí se quedó sin música. El búfer del motor (1 s) no se vació: se atrasó el hilo que manda al USB. Lo más
  probable es que Android lo dejara sin turno en ese momento; no se ha medido.
- **Corregido en la 0.37.1, sin probar en un teléfono**: van 200 ms en camino, y 50 mientras hay silencio, para que la canción siguiente no espere más. A cambio, la pausa tarda hasta
  200 ms en oírse, y el volumen también si lo baja Nepantla (si lo baja el DAC, no). El registro anota cuánto tardó cada corte, la prioridad que Android le dejó al hilo y
  cuándo Nepantla entra y sale de la pantalla (`APP_AL_FRENTE`, `APP_ATRAS`).
- **Ecualizador encendido y plano**: el motor lo salta y la música sale exacta, comprobado de punta a punta con una salida de mentira (`por_usb_un_ecualizador_encendido_y_plano_no_toca_nada`). Un preamp
  manual distinto de 0 dB sí la cambia. También la cambian el volumen parejo, el crossfeed, el crossfade, la velocidad, el tono, y remuestrear si el DAC no tiene la frecuencia.
- Más datos de Andrew (26 dic): no pasa siempre. Con la app abierta y la pantalla encendida, no; sí al volver después de un rato fuera o al sacar las ventanas
  recientes, sobre todo si el teléfono se traba. **Falta saber si fue con la 0.37.0 (50 ms) o con la 0.37.1 (200 ms).** Desde la 0.38.1, cada corte dice cuánto
  esperó el hilo un turno de CPU y cuántas veces hubo que traer su memoria del almacenamiento. Si ninguna lo explica, el aviso del USB llegó tarde.
- Un corte se repetía en el registro de la canción siguiente si se abría otra sesión, como si fuera nuevo. Corregido en la 0.37.1.

## Botón BitPerfect (interfaz 0.13.0)

En Ajustes › Audio y salida. **Sin probar en un teléfono.**

- Los ajustes no se borran ni se guardan cambiados: solo dejan de regir mientras está encendido. Empieza apagado, como el USB exclusivo, y con el volumen bajo.
- **«Recordar al abrir»** (Andrew, 26 dic 2026; app 0.14.0, sin probar en un teléfono): apagado de fábrica. Encendido, al abrir vuelve al que estaba si hay un DAC conectado. No vuelve si hay música sonando, ni si
  la vez pasada la app se cerró justo al hacerlo. Andrew decidió ese día que el USB directo se queda en la RC, apagado de fábrica y sin ser prioridad.
- Si BitperfectXMixed ya estaba encendido, al apagar BitPerfect se vuelve a él. Si lo encendió el botón, se suelta el DAC, con lo mismo de siempre en los MediaTek.
- Core dice por cada canción si llega intacta (`cadena.cambios`). No llega: si el DAC no tiene su frecuencia o sus bits, si es DSD o de un formato con pérdida, si tiene más de dos canales, o si el volumen
  lo tiene que bajar Nepantla.
- **En dorado mientras está encendido** (Andrew, 26 dic 2026). Creía que ya había una propiedad para eso: no apareció ninguna en el código ni en su historial, y se usa el ámbar de Nepantla (`AMBAR_NEPANTLA`).
- **«BitperfectXMixed»** (Andrew, 26 dic 2026; interfaz 0.14.0): directo al DAC con todos los ajustes permitidos. Afirma que al audio solo lo procesó Nepantla, no que llegue intacto, y solo lo dice
  con una canción que va por USB. Es el modo exclusivo que estaba en Depuración: el interruptor de allá se quitó. No se puede tener a la vez que BitPerfect, y pasar de uno a otro no suelta el DAC.
- **«Nativo»** (Andrew, 26 dic 2026): desactivado, con «Próximamente», para teléfonos con un DAC interno dedicado.
- Reemplaza el interruptor «Regla de BitPerfect (prueba)».

### El archivo tal cual, y comprobado (motor 0.44.0, app 0.32.0; 29 dic 2026)

**Comprobado con un DAC simulado, sin probar en un teléfono.** Lo pidió Andrew: se escribe «BitPerfect», no cambia nada y solo queda el gapless.

- **Bits y frecuencia del archivo.** Un 16/44.1 sale a 16/44.1, aunque el DAC tenga 24. Si no tiene esos bits a esa frecuencia, va en más bits: son las mismas muestras con ceros detrás. Los DAC de Andrew
  aceptan hasta 24 bits enteros, no 32 flotante; por dentro el motor trabaja a 64.
- **Sin rampas.** Al empezar no se salta ni se suaviza nada. Al buscar, se corta y se entra en el punto más callado de unos 8 ms. Puede quedar un clic leve: Andrew tiene que oírlo con su KT.
  Si el volumen lo baja Nepantla y no el DAC, la rampa sigue: esa música ya no llega intacta.
- **La comprobación.** Las muestras se guardan al salir del decodificador, y se comparan con los bytes que se entregan al USB. Lo que no se compara: el último pedazo de cada sesión (menos de 1024 muestras)
  y lo que lleva volumen. El USB de audio no confirma lo recibido: solo se cuentan los paquetes que no salieron. Andrew: la garantía llega hasta la entrega al DAC; lo que haga por dentro es cosa suya.
- **Si el DAC no acepta una canción** (Andrew): de fábrica esa va por BitperfectXMixed, con aviso, y la siguiente vuelve. Solo se convierte: el ecualizador y los efectos siguen apagados. Con
  «Seguir si el DAC no acepta una canción» apagado, la música se detiene en ella.
- **Gapless**, solo entre canciones con los mismos bits y frecuencia: el DAC se calla al cambiar de reloj. Andrew lo acepta.
- **Salida de BitperfectXMixed**: una misma frecuencia para todas, si el DAC la tiene. Los bits, los más que acepte.
- **Volumen hasta 120** (Andrew): el tope se elige de 100 (de fábrica) a 120, y la barra y las teclas llegan ahí. Pasando de 100, cada paso son 2 puntos (0.6 dB); los 20 son 6 dB. Sube primero el DAC y,
  solo en BitperfectXMixed, lo que falte lo pone el motor (`efectos.rs`) con el limitador detrás. En BitPerfect no se tocan las muestras: **el KT y los EarPods ya dan su máximo (0 dB) en 100, así que ahí no
  ganan nada**, y la pantalla no lo ofrece.
- **Se perdía volumen al subir y bajar** (Andrew, 29 dic, en sus dos teléfonos). Encontrado en el código: si el DAC no contestaba al bajar un paso, Nepantla bajaba la señal entera (22 dB en vez de 2), y al
  volver al nivel de antes nadie lo deshacía. Ahora baja solo la diferencia y repite el nivel hasta que el DAC lo confirma. Reproducido con un DAC simulado; **que fuera eso en sus teléfonos es lo más probable,
  no está comprobado**. El reporte lleva ahora `volumen_rechazos`, `volumen_leido_db` y `volumen_de_nepantla`.
- **Burbuja del reproductor** (Andrew): directo al DAC, solo el nombre del modo, en su color. Una que BitPerfect tuvo que convertir dice BitperfectXMixed.

### Tres fallos con un MoonDrop Echo-BP en el Motorola (motor 0.44.1, app 0.32.1; 29 dic 2026)

Los encontró Andrew con la 0.32.0. **Corregido y probado solo con un DAC simulado.** El registro de entonces no decía los motivos: lo que sigue es lo que se dedujo.

- **Decía siempre BitperfectXMixed.** No había remuestreo, ecualizador ni ReplayGain, y con FLAC de 24/96 y 16/48 las muestras entregadas salen iguales. Queda el volumen: **por descarte, lo baja Nepantla
  y no el DAC**, y entonces sí se tocan las muestras. Había tres maneras de quedarse sin el volumen del DAC por un detalle, y se corrigieron: no contestar una vez al entrar, un canal con un rango imposible, y
  un primer control que no sirve con otro detrás que sí. Si de verdad no tiene, o no baja tanto, sigue siendo BitperfectXMixed: la música intacta saldría a todo volumen. En 100 no hay nada que bajar y va intacta.
- **Tronaba al saltar y al cambiar de frecuencia.** La música se cortaba en seco y el DAC se quedaba sin nada hasta la siguiente. Ahora termina en lo más callado de los siguientes 20 ms (en BitPerfect, sin
  cambiar una muestra; en BitperfectXMixed se apaga en ese rato), y sigue el silencio, por el mismo flujo, hasta la canción que viene o 2.5 s. Tras cambiarle la frecuencia o los bits van 100 ms de silencio antes de
  la música: el hueco entre dos de distinta frecuencia crece otro tanto. **Los 20 y los 100 ms no están medidos en ningún DAC.**
- **«Se desconectó».** Cualquier envío que fallara se tomaba por una desconexión, aunque el DAC siguiera ahí. Ahora se le pregunta a Linux: si sigue, se pone todo otra vez, hasta 3 veces seguidas, y la música
  continúa; lo que iba en camino (hasta 200 ms) se pierde y se cuenta como paquetes perdidos. Si el DAC de verdad se apaga solo, esto no lo arregla, pero queda dicho.
- **Registro**: `BITPERFECT` (por canción: intacta, o qué la cambia y quién baja el volumen), `USB_RECUPERADO`, y el error de Linux en `ERROR_SALIDA` y `USB_EXCLUSIVO`. El estado lleva `volumen_quien`,
  `volumen_minimo_db`, `motivo` y `recuperados`.

**Lo que dijo la prueba de Andrew con la 0.32.1** (Echo-BP, 29 dic, 17:17), y lo que cambió en el motor 0.44.2 y la app 0.32.2, sin probar en un teléfono:

- **El volumen, confirmado**: se le pidieron −28.4 dB y siguió contestando −0.9. Ese DAC no obedece su volumen por USB, así que lo baja Nepantla. Al ponerlo en 100, el registro dijo que llegaba intacta.
- **La desconexión, confirmada**: al pasar de 24 a 16 bits, el DAC dejó de contestar al alterno 0 (error 71, y luego 19: ya no estaba). La de la 0.32.0 también fue al saltar entre 16 y 24. Otros cambios iguales sí
  pasaron. Ahora en BitPerfect se usan siempre los bits del DAC, y uno de 16 va dentro de 24: las mismas muestras. **Decidido por Andrew el 30 dic**: todo a 24, con ceros. El 16 en 16 queda como experimento (abajo). Además, el silencio en
  camino termina solo en vez de cancelarse, y se descansa 30 ms antes y después del alterno.
- **Entre canciones ya no truena; al saltar, algo queda.** Con un DAC simulado no hay golpes en las muestras. Al buscar, el fundido se apretaba en un envío de 5 ms: ahora dura 20, en varios. Al saltar dura 60. En
  BitPerfect se busca el pedacito que se mueve menos, y no solo un cruce por cero. **Que fuera eso lo que oía es una suposición.**

### Solo la salida, y soltarla al pausar (motor 0.45.0, app 0.33.0; 30 dic 2026)

Pedido por Andrew. **Comprobado con un DAC simulado; la app, sin compilar en Android y sin probar en un teléfono** (Andrew pidió no generar APK hasta que avise).

**De dónde sale.** Andrew lo probó con la Sonda en el Motorola: tomando solo la interfaz de salida, la tarjeta de sonido no desaparece y no sale el errno 14, con los tres DAC. Tomar también la de control lo da siempre.

- **Al entrar** se toma solo la de salida, si el DAC tiene una sola y Core puede ponerle el volumen o la frecuencia que hace falta por ahí. Si no, se toma entero, como antes (`USB_ENTERO` en el registro dice por qué), y en
  el Motorola toca reconectar al salir.
- **Al pausar**, lo que hay en camino termina, se le devuelve al DAC su volumen y su reloj y se suelta. Al acabarse la música, lo mismo, tras 2.5 s. Al seguir, se toma otra vez. Si Android ya lo pidió en la pausa, se suelta en ese momento.
- **Mientras suena la música, lo que otra app mande a ese DAC no se oye.**
- **Android quita el extremo cuando abre o cierra su propia salida** (ENOENT; visto en la Sonda, 36 ms en volver). Core pone todo otra vez y repite lo que no llegó. La Sonda lo evita con un silencio de Android abierto (0 cortes
  en los tres DAC). Aquí solo se usa con los EarPods: hay que cerrarlo 3.5 s antes de soltar, y no dejaría soltar pronto al pausar. Si los cortes se oyen, es el siguiente intento.
- **BitPerfect al máximo** (Andrew, 30 dic: «es precio justo por esa salida exacta»): si el DAC no deja mover su volumen, BitPerfect va fijo en 100 y las teclas no hacen nada. La primera vez con cada modelo avisa y espera
  respuesta; mientras, va por BitperfectXMixed, con el volumen bajo. Al pasar de BitPerfect a BitperfectXMixed, empieza bajo otra vez.

**Los tres DAC, con la Sonda 0.6.1** (Motorola, 30 dic):

| | KT | Echo-BP | EarPods |
|---|---|---|---|
| Música directa con Android ocupado | 3 de 3 | 3 de 3 (48, 96 y 44.1 kHz) | Solo a 48 kHz: 8000 paquetes sin error |
| Volumen, por la interfaz de salida | Obedece | No contesta (EPIPE) | No contesta (EPIPE) |
| Frecuencia, por la interfaz de salida | Se pone | Se pone, sin poder leerla | No contesta (EPIPE) |

- **EarPods** (motor 0.46.0): el Motorola los deja en su configuración 2, que es UAC3 básica (siempre a 48 kHz), y Core leía la primera (UAC2). Ahora pregunta cuál está puesta y toma solo la salida. Una que no conoce se toma entera.
  - **Que los paquetes salgan sin error no garantiza que suenen.** Oído por Andrew con la Sonda 0.7.0 (30 dic, 01:45): con un silencio de Android abierto 1000, 500, 250 o 100 ms antes de tomarlos, 7 de 7 vueltas completas, con 2 s de
    pausa en medio; sin él, mudos con 4800 paquetes sin error; abriéndolo a la vez, un corte y mudos.
  - Aquí Core abre ese silencio 500 ms antes de tomarlos y lo deja mientras suena la música. Al pausar lo cierra y los suelta 3.5 s después: es la única espera con la que se sabe que lo de después se oye.
    Si se sigue antes de 2 s, lo vuelve a abrir sin soltarlos. Al salir también se esperan esos 3.5 s.
  - **Otra app que empiece dentro de esos 3.5 s queda muda** (Sonda 0.7.1, más abajo). Con soltar al pausar encendido, los demás DAC no llevan el silencio, por eso mismo: suenan sin él.
  - Una canción que no sea de 48 kHz no puede ir en BitPerfect con ellos ahí: pasa a BitperfectXMixed, con aviso. Su volumen no contesta: se aplica el aviso del máximo.

**Probado por Andrew con la 0.33.0** (Motorola, Echo-BP, 30 dic, 01:37). Al apagar el modo, Android sigue sonando sin reconectar: confirmado. Pero oyó **una saturación intermitente, más que nada al volver de otra app**. Su
registro trae tres interrupciones de Android de 1 a 4 s después de reanudar (error 108 dos veces y ENOENT una). Encajan, pero que sean lo que oyó no está comprobado. Lo más probable: Android cierra su salida unos 3 s después de
su último sonido, y ahí le quita el extremo a Nepantla en mitad de la música.

En BitPerfect el motor no puede saturar: sin perilla manda las muestras del archivo, sin subirlas. Al retomarlo tampoco se pasa del nivel que tenía. Si es el DAC a su máximo, bajarlo solo se puede en BitperfectXMixed.

Lo que cambió, en el motor 0.46.0 y la app 0.34.0, **comprobado con un DAC simulado y sin probar en un teléfono**:

- **Al seguir se espera a Android** (idea de Andrew): la app avisa cuando otra suena y cuando se calla, y el DAC se retoma 3.5 s después de su último sonido. Si no sonó nadie, no se espera. El tope son 5 s, porque puede no callarse
  nunca. Los toques de la pantalla no cuentan. Una notificación en mitad de la música todavía la puede interrumpir.
- **Soltar al pausar es opcional** (Andrew, 30 dic): Sonido › Detalles técnicos. Encendido de fábrica.
- **Un pedazo sí se perdía**: con el error 108, el envío en que se notaba no se repetía (hasta 5 ms). Ahora sí. Esa parte (`usbfs.rs`) solo se compiló: el DAC simulado no pasa por ahí.
- El registro dice cuándo se suelta y se retoma, y cuánto se esperó (`USB_SUELTO`, `USB_RETOMADO`), y el volumen se dice como es: al máximo, o cuánto baja Nepantla.
- **Si aún se oye**: el silencio de Android abierto mientras suena, como en la Sonda. Su espera al soltar no se puede acortar (Sonda 0.7.1, abajo).

**Probado por Andrew con la 0.34.0** (Motorola, Echo-BP, BitperfectXMixed, soltar al pausar apagado; 30 dic, 08:55): al apagar la pantalla, encenderla y desbloquear con notificaciones, **el modo se caía**. Android interrumpió la
música cuatro veces en nueve segundos (error 108), y Core se rendía a la cuarta. Con el teléfono en vibración no pasa: son los sonidos del sistema. En el motor 0.46.1, **comprobado con un DAC simulado y sin probar en un teléfono**:

- Con medio segundo de música entre una y otra ya no cuentan como seguidas. Se deja solo si falla 5 veces sin llegar a sonar, o más de 30 con menos de 5 s entre ellas.
- **Con «Soltar el DAC al pausar» apagado**, cualquier DAC tomado solo por su salida lleva el silencio de Android, como los EarPods. La Sonda no tuvo cortes así, tampoco con otra app y un aviso. Sigue abierto en pausa; cuánta
  batería gasta no se ha medido. Al salir se esperan 3.5 s. Si se apaga con la música sonando, vale desde la siguiente vez que se tome el DAC.
- Con soltar al pausar encendido, los sonidos del teléfono todavía pueden dar un corte corto (unos 0.2 s) cada vez. Ahí sigue sin silencio, por lo que dio la Sonda 0.7.1.

**Otra app justo después de soltar** (Sonda 0.7.1, Motorola, EarPods y Echo-BP, los dos igual; oído por Andrew el 30 dic). Con el silencio de Android abierto antes:

| Cuándo empieza la otra app | Se oye |
|---|---|
| 3.5 s después de cerrar el silencio, ya soltada la interfaz | Sí |
| Tras soltar, con el silencio cerrado solo 1 s antes, o después de soltar | No: muda los 4 s que duró |
| A los 0.5 s de cerrarlo, dentro de la espera | No: muda antes y después de soltar (6 s) |

- Android reutiliza la salida que abrió antes de que tomáramos la interfaz, y esa ya no llega al DAC. No hay errno 14 y su AudioTrack avanza normal: **no se puede detectar por ahí**.
- **Los 3.5 s no se acortan**, y soltar antes no ayuda. Queda el hueco: la app que entre ahí seguiría muda hasta que pare unos 3 s (supuesto, sin probar).
- Con el Echo-BP y el KT, soltar al pausar encendido y sin silencio, se puede soltar enseguida si Android ya cerró su salida (deducido del registro; no se oyó, y el KT no se probó). Si otra app o un aviso sonó en los 3 s de antes,
  tienen el mismo hueco.
- **Aviso al pausar** (app 0.35.0; pedido por Andrew el 30 dic, para cualquier salida así y no solo los EarPods): «Espera unos segundos antes de abrir otra app: con esta salida, si empieza antes no se oye». Sale si Core dice
  que ese DAC lleva el silencio y se suelta al pausar. Hoy Core lo pone solo en los que son USB Audio 3; no detecta por sí mismo otros que lo necesiten. No sale si la pausa la causó otra app al empezar a sonar: ahí ya sería
  tarde. **Sin compilar en Android y sin probar en un teléfono.**

**Al pausar, dos arreglos** (motor 0.46.2; los encontró Duet en el código, con prueba y sin oírse en un teléfono): si Android quita el extremo justo cuando termina el fundido de la pausa, en BitperfectXMixed ya no se repite ese final al
volver (en BitPerfect sí se repite: ahí no hay fundido y es música que falta); y al pausar mientras se busca, los dos fundidos avanzan a la vez.

**Falta probar en un teléfono:** pausar y abrir otra app; abrir un video con la música sonando; seguir tras una pausa larga; el aviso del máximo con el Echo-BP, **sin los audífonos puestos**; y salir en el Motorola sin reconectar.

### Dos experimentos en Depuración (app 0.33.0; 30 dic 2026)

Pedidos por Andrew. Los dos se apagan al cerrar la app, y ninguno se ha probado en un teléfono.

- **«USB Exclusive Directo»**: BitPerfect con los bits de cada canción (16 en 16, 24 en 24), sin rellenar. Es lo que hacía la 0.32.1, con lo que el Echo-BP se apagó dos veces al cambiar de bits.
- **«Seguir el ritmo del DAC»** (`motor/src/usb/retorno.rs`): solo para una salida que diga ser asíncrona y traiga retorno. El DAC dice cuánta música quiere, y algún paquete lleva una muestra más o menos por canal; las
  muestras y su orden no cambian. Las lecturas se suavizan, se les hace caso hasta un 0.5 %, y si el DAC calla 2 s se vuelve a la frecuencia de la canción. Si el retorno falla, la música sigue.
  - Comprobado con un DAC simulado: tres horas con relojes de −300 a +100 partes por millón sin pasar de 1 ms de más o de menos, con basura entre medias; y los paquetes de los demás DAC salen iguales que antes.
  - **Sin comprobar**: un DAC de verdad, y la parte que le pide el retorno a Linux (`usbfs.rs`), que solo se compiló. Los formatos son los conocidos (10.14 y 16.16); la norma no se pudo abrir.

### Lo que se quitó de Depuración (app 0.35.0, interfaz 0.38.3; 30 dic 2026)

Pedido por Andrew: eran cosas de la fase de implementación. En «DAC USB» queda solo «USB Exclusive Directo».

- Leer el DAC y su ficha, «Directo al DAC», «Ahora» y los botones de volumen. Lo que decían sigue en «Exportar reporte», desde que se toma el DAC.
- «Reiniciar el DAC al salir (prueba)». También se quitó del motor (0.46.2).
- «Seguir el ritmo del DAC»: solo el interruptor. El manejo de los asíncronos sigue en el motor, apagado, y `MotorNepantla.usbSeguirRetorno` lo enciende.
- «Devolver el DAC sin reconectarlo (prueba)»: la fila que pedía el permiso de Shizuku. Si Nepantla ya lo tiene, el aviso a Android sigue funcionando al salir; quien no lo tenga tendría que darlo dentro de Shizuku (supuesto, sin
  probar). Solo importa en un teléfono MediaTek con un DAC que se tenga que tomar entero: los tres de Andrew no lo necesitan.

## Cómo suena (bloque 2)

- `motor/src/usb/exclusivo.rs`: entrar, mandar el audio y el volumen. `usbfs.rs`: hablar con Linux. `UsbDac.kt`: el permiso, tomar el DAC y soltarlo.
- La cadena no cambia: el USB entra donde se abre la salida (`salida::abrir`). Con el modo encendido, es el DAC o nada.
- **Volumen**: antes de abrir la salida se pone el del DAC en −40 dB y se lee otra vez. Si no obedeció, lo baja Nepantla. Sube 25 dB por segundo como mucho y baja enseguida. Va de
  mudo a 0 dB en pasos de 2 dB, y lo mueven las teclas, la barra del reproductor y Nepantla Depuración. Si lo baja el DAC, la música sale exacta.
- **Envíos** de 5 ms, con 200 ms en camino (50 en silencio).
- **Frecuencia**: la de cada canción, si el DAC la tiene (`la_del_dac`, en `salida/plan.rs`). Si no: un múltiplo suyo; si no, la siguiente más alta; y si el DAC no llega, la que la
  divide exacto o la más alta. Entre canciones de la misma frecuencia sigue el gapless; al cambiar de frecuencia hay un corte corto, porque el DAC se calla para cambiar el reloj.
- **Bits**: siempre los mismos en un DAC, los que tengan más frecuencias (`descriptores::modos`). Una canción de 16 bits cabe exacta en 24.
- **Si otra canción le cambia la frecuencia al DAC antes de que esta empiece** (motor 0.40.2, 27 dic 2026), la vuelve a poner; si no puede, lo dice y la app reabre la salida. Antes se
  quedaba quieta 8 s, sin error, hasta que se saltaba. Además, una sesión a la que ya le pidieron parar no abre la salida. Probado con un DAC simulado, no en un teléfono.
- Tras cambiar la frecuencia se pone otra vez el volumen, antes de mandar nada: un DAC puede volver a su máximo. Si no obedece, no suena.
- **Qué es un corte** (motor 0.40.2, 27 dic 2026): que Nepantla tarde más de lo que había en camino con el envío anterior. Antes se comparaba siempre con 200 ms, y al empezar la música
  solo van 50: una traba ahí no se contaba. Solo cambia la cuenta, no el sonido. Probado con un DAC simulado.
- **En pausa** no se manda nada, y se suelta el DAC si solo se tomó su salida (0.45.0).
- **Registro**, en Nepantla Depuración y en su reporte: formato, búfer, paquetes perdidos, veces que el DAC se quedó sin música y lo más que tardó un envío.
- **Si la app se cierra de golpe con el modo encendido** (Andrew, 26 dic 2026, en el Motorola): al abrirla y volver a activarlo, sí suena. Cuadra con lo de arriba: el directo no pasa por
  `usb_offload`, que es lo que queda mudo. Pero el DAC se quedaba con el volumen y el reloj de Nepantla, y al volver a entrar se tomaban por suyos.
  **Corregido en el motor 0.40.1 y la interfaz 0.19.1, probado solo con un DAC simulado:**
  - Al entrar se guarda cómo estaba el DAC (`RegistroDac`), y se borra al salir. Si al abrir sigue ahí, Nepantla avisa. No enciende el modo.
  - No lo devuelve sola: lo hace el botón «Devolver el DAC», en Audio y salida, que pide bajar antes el volumen del teléfono. Quien lo subió para compensar oiría un golpe.
  - Solo vale para la misma conexión: nombre que le da Android, fabricante, producto y encendido del teléfono. Con otro DAC, o reconectado, se borra y no se toca nada.
  - En MediaTek sin Shizuku no hay botón: hay que reconectarlo, y con eso el DAC vuelve a lo suyo.

## Cómo probar los bloques 2 a 4

**Sin los audífonos puestos la primera vez.**

1. Encender «BitperfectXMixed» (Ajustes › Audio y salida) y dar play. Acercarse poco a poco: debe oírse bajo.
2. Subir y bajar con las teclas y con la barra. Pausar, saltar, cambiar de canción, y apagar la pantalla unos minutos: sin cortes ni ruidos.
3. Poner seguidas una de 44.1 kHz, otra de 48 y, en el KT, una de 96: suenan a su velocidad y el volumen no salta.
4. Desconectar el DAC con la música sonando: pausa, y nada sale por la bocina.
5. Apagar el modo y dar play sin reconectar. En el G8 debe sonar limpio y con su volumen, en Nepantla y en otra app. En el Motorola no suena, y dice por qué: ahí, reconectar.
   Con Shizuku iniciado y con permiso, en el Motorola debe sonar en unos segundos sin tocar el cable.
6. Al final, «Exportar reporte».

