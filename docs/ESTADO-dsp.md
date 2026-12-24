# Estado del DSP (rama `motor/dsp-64`)

Al **24 de diciembre de 2026**. Las reglas fijas están en [CLAUDE.md](../CLAUDE.md).

| # | Bloque | Estado |
|---|---|---|
| 0 | Medidor de consumo, en Nepantla Depuración | Hecho. **Sin probar en un teléfono** |
| 1 | 64 bits de punta a punta, y una sola conversión al entregar | Falta |
| 2 | EQ gráfico de 12 bandas | Falta |
| 3 | Crossfeed para audífonos, y algo aparte para bocinas | Falta |
| 4 | Noise shaping a 16 bits y dither TPDF a 24 | Falta |

Después, en otra rama y con esta ya en `main`: `motor/usb-exclusivo`. AudioTrack, DoP y UPnP/DLNA van al final, cada uno con su plan.

## Decisiones de Andrew (24 dic 2026)

- **Ramas en orden**: USB exclusivo espera a que esta esté en `main`. Ahí se revisa libusb contra código propio.
- **EQ**: 25, 45, 80, 140, 250, 450, 800, 1400, 2500, 4500, 8000 y 14 000 Hz, Q 1.71 (12 bandas a la misma distancia).
- **Perfiles de 10 bandas**: se convierten a 12. No hace falta conservar el sonido anterior.
- **Crossfeed**: apagado de fábrica. Se permite con cable y audífonos USB; en lo demás, solo si el dispositivo se marca como audífonos.
- **Bocinas**: si se puede, algo que les sirva a las Bluetooth estéreo y a los equipos de muchos canales.
- **Botones**: se agregan en sus secciones, y Andrew los acomoda.
- **64 bits de fábrica en todo**, incluido DSD, y un interruptor de 32 bits para teléfonos modestos. Si llevar las dos rutas complica mucho, se
  le dice antes de hacerlo.

## Qué ahorran los 32 bits

Medido en una PC x86 el 24 dic 2026. **En un teléfono no se ha medido**, y ahí puede cambiar.

| Etapa | En 32 bits |
|---|---|
| EQ de 12 bandas | No ahorra: 34 ns por frame, contra 31 en 64. Error de −78 dBFS con un tono de 60 Hz |
| SoXR Alta | No ahorra: 112 ms de CPU por minuto de música, contra 106 en 64 |
| DSD (filtros B y C) | DSD64: 106× tiempo real, contra 90×. DSD256: 54×, contra 46× |
| «DSD ligero» + 32 bits | DSD64: 142×. DSD256: 62× |

## Cómo medir la batería

1. El mismo teléfono, la misma lista y el mismo volumen, en modo avión. Batería entre 80 y 40 %.
2. En Nepantla Depuración › Consumo, «Medir una hora». Pon la música, desconecta el cargador y apaga la pantalla.
3. En este orden: APK de antes, de después, de después y de antes. Así, lo que cambie con las horas se reparte entre las dos.
4. Se compara primero la CPU por hora. Si dos medidas de la misma APK difieren tanto como las dos APK, no hay conclusión.

Tres casos: sin efectos; con EQ y crossfeed; y a 16 bits en el G8. El «antes» es la APK del bloque 0, que solo agrega el medidor a la 0.31.0. No
tiene crossfeed: ahí el «antes» va solo con EQ.

**Los reportes no se suben al repositorio.**
