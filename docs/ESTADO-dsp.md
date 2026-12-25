# Estado del DSP (rama `motor/dsp-64`)

Al **24 de diciembre de 2026**. Las reglas fijas están en [CLAUDE.md](../CLAUDE.md).

| # | Bloque | Estado |
|---|---|---|
| 0 | Medidor de consumo, en Nepantla Depuración | Hecho. Medido el «después» (abajo) |
| 1 | 64 bits de punta a punta, una sola conversión al entregar y «Ahorro» (0.32.0) | Hecho. Andrew usó la APK el 24 dic y no vio problemas |
| 2 | EQ gráfico de 12 bandas, y los perfiles de 10 convertidos | Hecho. Andrew usó la APK el 24 dic y no vio problemas |
| 3 | Crossfeed para audífonos: suave, medio y fuerte | Hecho. Probado por Andrew el 24 dic: se oye el cambio y la música suena bien |
| 4 | Noise shaping a 16 bits y dither TPDF a 24 | Hecho. Andrew usó la APK el 24 dic y no vio problemas |

Después, en otra rama y con esta ya en `main`: `motor/usb-exclusivo`. AudioTrack, DoP y UPnP/DLNA van al final, cada uno con su plan.

## Decisiones de Andrew (24 dic 2026)

- **Ramas en orden**: USB exclusivo espera a que esta esté en `main`. Ahí se revisa libusb contra código propio.
- **EQ**: 25, 45, 80, 140, 250, 450, 800, 1400, 2500, 4500, 8000 y 14 000 Hz, Q 1.71 (12 bandas a la misma distancia).
- **Perfiles de 10 bandas**: se convierten a 12. No hace falta conservar el sonido anterior.
- **Crossfeed**: apagado de fábrica. Se permite con cable y audífonos USB; en lo demás, solo si el dispositivo se marca como audífonos.
- **Bocinas**: el efecto que abre el estéreo queda para después (ver Pendientes), no va en el bloque 3.
- **Botones**: se agregan en sus secciones, y Andrew los acomoda.
- **64 bits de fábrica en todo**, incluido DSD. No hay una ruta completa de 32 bits: un solo interruptor, «Ahorro para teléfonos modestos»,
  apagado, que activa solo lo que ahorra (DSD en 32 bits, DSD ligero y SoXR Alta en vez de Muy alta).

## Qué ahorran los 32 bits

Medido en una PC x86 el 24 dic 2026. **En un teléfono no se ha medido**, y ahí puede cambiar.

| Etapa | En 32 bits |
|---|---|
| EQ de 12 bandas | No ahorra: 34 ns por frame, contra 31 en 64. Error de −78 dBFS con un tono de 60 Hz |
| SoXR Alta | No ahorra: 112 ms de CPU por minuto de música, contra 106 en 64. Muy alta: 131 |
| DSD (filtros B y C) | DSD64: 106× tiempo real, contra 90×. DSD256: 54×, contra 46× |
| «DSD ligero» + 32 bits | DSD64: 142×. DSD256: 62× |

## Qué cuesta convertir en el callback

Medido en la misma PC (`cargo test --release --lib costo_de_entregar -- --ignored --nocapture`): 0.4 a 1.3 µs por callback de 2 ms. Antes esa cuenta
se hacía en el hilo de decodificación. El búfer ocupa el doble de memoria: 1.5 MB a 48 kHz.

## Crossfeed

- Código nuestro (`motor/src/crossfeed.rs`), con la idea de Bauer que también usa bs2b. No se copió nada.
- Pasa los graves (paso bajo de primer orden en 700 Hz) de un canal al otro: 9.5 dB más bajos en suave, 6 en medio y 4.5 en fuerte.
- Lo que es igual en los dos canales no cambia ni un bit. Con él encendido la pista no es bit-perfect: lleva limitador y, a 16 bits, dither.
- Va por salida: cable y USB cuentan como audífonos. Lo demás se marca en Audio y salida, o en Perfil › Mis dispositivos.

## Dither y noise shaping

- **A 16 bits**: dither TPDF y noise shaping. El filtro (8 coeficientes, `motor/src/salida/ruido.rs`) se calcula para cada frecuencia de salida con el umbral
  de audición de Terhardt; es nuestro, no una tabla de otro. Calculado a 48 kHz: el ruido que se oye baja 13 dB (17 entre 2 y 5 kHz) y el total sube 7.
- **A 24 bits**: solo dither TPDF.
- Si la pista cabe exacta en la salida y nada la cambia, ni una cosa ni la otra. A 32 bits y en float, tampoco.
- Android puede bajar el volumen después, por su cuenta: con el volumen muy bajo se gana menos. En el Motorola (sale en float) no se usa.

## Pendientes

- [ ] **Estéreo más abierto para bocinas Bluetooth**: un efecto aparte, sin tocar los graves y apagado de fábrica. El crossfeed no les sirve: en
      una bocina los dos canales ya se mezclan en el aire.
- [ ] **Equipos de muchos canales**: el motor saca dos. Pide su propio plan.

## Qué se midió en el G8 (24 y 25 dic 2026)

Un FLAC de 16/44.1 a 48 kHz y 16 bits, con Nepantla Red encendida. **Una sola medida de cada una**, y la primera de 34 min: no es un resultado firme.

| | 0.31.0 | 0.32.0 |
|---|---|---|
| Batería | 80.5 mA | 80.1 mA |
| CPU por hora | 322 s | 646 s |
| De eso, el hilo principal | 33 s | 218 s |
| Decodificar y convertir | 96 s | 187 s |
| Entregar a Android | 37 s | 97 s |

- **Hilo principal**: en cada sondeo se le rehacía a Media3 la fila entera, aunque nada cambiara. No es de la 0.32.0: depende de cuántas canciones tenga la fila, que en estas dos
  medidas no se anotó. Desde la 0.33.1 solo se le avisa si algo cambió (`LoDicho.kt`).
- **Decodificar y convertir**: sin explicar. En la PC, la 0.32.0 gasta un 20 % menos que la 0.31.0 con el mismo archivo.
- **Entregar a Android**: ahí se convierten ahora los 64 bits y se hace el dither. **Se queda igual** (Andrew, 25 dic 2026): abaratarlo casi no se notaría en la batería.

## Cómo medir la batería

1. El mismo teléfono, la misma lista y el mismo volumen, en modo avión. Batería entre 80 y 40 %.
2. En Nepantla Depuración › Consumo, «Medir una hora». Pon la música, desconecta el cargador y apaga la pantalla.
3. En este orden: APK de antes, de después, de después y de antes. Así, lo que cambie con las horas se reparte entre las dos.
4. Se compara primero la CPU por hora. Si dos medidas de la misma APK difieren tanto como las dos APK, no hay conclusión.

Tres casos: sin efectos; con EQ y crossfeed; y a 16 bits en el G8. El «antes» es la APK del bloque 0, que solo agrega el medidor a la 0.31.0. No
tiene crossfeed: ahí el «antes» va solo con EQ.

**Los reportes no se suben al repositorio.**
