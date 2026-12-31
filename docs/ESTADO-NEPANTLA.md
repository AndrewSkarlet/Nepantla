# Cómo está Nepantla (30 de diciembre de 2026)

Para empezar un trabajo nuevo, lee esto. El detalle está en los enlaces y las reglas fijas en [CLAUDE.md](../CLAUDE.md). Quien termine algo, actualiza este archivo.

## Versiones y ramas

| Parte | Versión | Dónde | Estado |
|---|---|---|---|
| Nepantla en `main` (punto de retorno) | app 0.31.0, motor 0.43.0, interfaz 0.36.0 | `main` `8a88d0e` | Probada por Andrew el 29 dic: «salió bien» |
| Nepantla en curso | app 0.35.1, motor 0.46.2, interfaz 0.38.4 | `adrcldev/project-thread-kvkaoo`, PR 42 abierto, sin unir | Añade BitPerfect y USB directo. La 0.35.1 arregla «anterior» con Continua y Bucle, y en mezclado e infinito la fila lleva 8 por venir y 8 anteriores. La 0.35.0 lleva el aviso al pausar, Depuración sin las pruebas del DAC y ocho arreglos. Sin probar en teléfono, como la 0.34.1 |
| Motor de temas | app 0.36.2, motor 0.46.2, interfaz 0.39.0 | `adrcldev/project-thread-uw26wk`, sale de la rama de arriba; sin PR ni merge | Lleva todo lo de la 0.35.1 y los temas que arman las pantallas. Sin probar en teléfono |
| Codecs | 0.2.0 | `main`; Nepantla fija `459c7ff` | Ver [ESTADO-codecs](ESTADO-codecs.md) |
| Cuiclatl (BPM, tonalidad, golpes) | 0.5.0 | `main`; Nepantla fija `6571fee` | Falta medir con más música |
| Sonda (pruebas en teléfono) | 0.7.1 | `adrcldev/project-thread-5p36dq`, por delante de su `main` | «Otra app justo después de soltar», probada con los EarPods y el Echo-BP |
| Symphonia | 0.6.1 publicada | Nepantla ya no usa el fork | — |

Qué número sube con cada cambio: [ESTADO-versiones](ESTADO-versiones.md).

## Qué lleva la app, y qué se comprobó en un teléfono

| Parte | Comprobado en teléfono | Detalle |
|---|---|---|
| Formatos y decodificadores | Los de la 0.31.0 y anteriores, en el Motorola. Varios arreglos posteriores, sin probar | [ESTADO-codecs](ESTADO-codecs.md) |
| Salida por el mezclador de Android | AAudio y AudioTrack suenan. Samsung y Xiaomi, sin probar | [ESTADO-salida](ESTADO-salida.md) |
| DSP: 64 bits, EQ, crossfeed, efectos | El EQ y el crossfeed, oídos por Andrew | [ESTADO-dsp](ESTADO-dsp.md) |
| USB directo, BitPerfect y BitperfectXMixed | Motorola: suena con el Echo-BP, el KT y los EarPods (estos, en la Sonda). Los arreglos de la 0.34.x, sin probar | [ESTADO-usb](ESTADO-usb.md) |
| Nepantla Red | Casi todo probado. Modo fiesta y reposo, sin probar | [ESTADO-red](ESTADO-red.md) |
| Candado, ∞, playlists automáticas, `.cue`, respaldos, radio | Andrew dio por buena la 0.31.0, sin decir qué probó de cada una | [ESTADO-funciones](ESTADO-funciones.md) |
| Rediseño | Igual. Dijo que la interfaz en partes no le convence y que quiere pensar cómo organizarla | [ESTADO-rediseno](ESTADO-rediseno.md) |
| Temas, extensiones, PlaylistDJ | Temas y extensiones, sin confirmar. De PlaylistDJ, solo la primera versión | [temas](ESTADO-temas.md), [extensiones](ESTADO-extensiones.md), [DJ](ESTADO-dj.md) |

## Qué falta

1. **Probar la 0.35.1** y decidir si la rama se une a `main`.
2. **USB directo** ([ESTADO-usb](ESTADO-usb.md)):
   - Con «Soltar el DAC al pausar» encendido, los sonidos del teléfono aún pueden dar un corte corto. Se queda así: con el silencio que lo evita, otra app que empiece antes de 3.5 s quedaría muda (Sonda 0.7.1).
   - Sin probar: el LG, una sesión larga, batería, el clic al buscar y un DAC asíncrono.
3. **Los seis fallos del 29 dic**, corregidos en el motor 0.46.2 (Andrew dio el sí el 30 dic), sin probar en un teléfono. Queda un límite: un DFF comprimido sin índice, o con el índice entero dañado, se sigue recorriendo desde el
   principio la primera vez que se adelanta.
4. **Para la RC** (Andrew la quiere hacia el 30 de enero de 2027; el orden no está aprobado): licencia de Nepantla, qué hacer con libsoxr (LGPL, enlazada estática), versión y release, pruebas largas.
5. **Para después, sin empezar:** «Preguntar antes de recibir» en Nepantla Red (tras la RC), Android Auto, Nepantla para PC, A-B y saltar silencios, y pasar el audio del sistema por Nepantla (analizado; Andrew lo dejó para otro momento).

## Qué le toca a Andrew

- Probar los temas de la 0.36.0 y decir qué tanto se parecen las tres variantes a sus servicios: [«Un tema arma las pantallas»](ESTADO-temas.md).
- Probar la 0.35.1: con el Echo-BP y el sonido del teléfono encendido, apagar «Soltar el DAC al pausar», bloquear y desbloquear con avisos.
- Oír los ocho arreglos: una llamada con el fundido en «Largo», pausar mientras se adelanta, el compresor en Fuerte, la reverberación al adelantar y un visualizador al empezar una canción.
- Con Continua, tocar la primera canción de un álbum y luego «anterior» (0.35.1): pasa a la última del álbum de antes.
- Mezclar la biblioteca y ver «A continuación»: 8 por venir y 8 anteriores. Regresar más de 8, apagar el aleatorio, y cerrar y abrir la app.
- Probar los EarPods en la app: que suenen, pausar, seguir y salir sin reconectar.
- Decir cuándo unir la rama, cuándo empezar los fallos anotados y qué licencia lleva Nepantla.
- Las pruebas pendientes de Red: [«Por probar»](ESTADO-red.md#por-probar).

## Cómo se trabaja

- De preferencia, un solo hilo a la vez. Una sola APK que junte los cambios, no una por arreglo (Andrew, 30 dic).
- Sin PR ni merge sin que lo pida. La APK se compila a mano: «Compilar APK» sobre la rama; un push no la lanza.
- Pruebas: en [CLAUDE.md](../CLAUDE.md#compilar-y-probar). Que pasen no dice cómo suena: eso se prueba en el teléfono.
