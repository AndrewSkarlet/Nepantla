# Pendientes de la 0.22.0

**Todos están corregidos en `motor/0.22.0`**, un commit por fallo, con su prueba. Falta probarla en un teléfono.

## Los que salieron al probar la 0.21.0

| Fallo | Commit |
|---|---|
| Regresión de la 0.21.0: silencios en los MKA de `mkvmerge` | `dd94fb8` |
| MKA y WebM sin duración: el WebM quedaba sin tiempo, barra ni búsqueda | `d53a7fd` |
| Un MKA salía como «contenedor desconocido» | `bd100cb` |
| «Anterior» se atoraba con una pista dañada | `971c306` |
| Búsqueda en AAC, Opus y Vorbis de `mkvmerge` | `2947d3b`, `f1d97e1` |

## Los 14 de la revisión de la 0.21.0

Detalle y recetas en [Fallos-por-corregir-0.21.0.md](Fallos-por-corregir-0.21.0.md).

| # | Fallo | Commit |
|---|---|---|
| 1 | MP3 sin Xing | `a2a0b2b` |
| 2 | Búsqueda en MKA/WebM | `1976ea9` |
| 3 | MKA/WebM dañado a la mitad | `5580a88` |
| 4 | APE con un bloque dañado | `217b743` |
| 5 | ReplayGain con portada grande | `83b9095` |
| 6 | M4A que dura 0 | `f396101` |
| 7 | Búsqueda en WAV ADPCM | `e0276e3` |
| 8 | Ganancia de la cabecera de Opus | `b47e962` |
| 9 | Ogg con una página dañada | `dd4ab5c` |
| 10 | Archivos cortados que no abren o no avisan | `374cf45` |
| 11 | Gapless en AAC y Opus | `4533803` |
| 12 | Archivos recortados sin recodificar | `4c0a392` |
| 13 | Dónde acaban los datos de un WAV o APE cortado | `2c3995f` |
| 14 | Detalles | `d53a7fd`, `cc5515e`, `0c7ecb4`, `505839d` |

## Uno más, encontrado al corregirlos

**Buscar en los últimos segundos dejaba la canción sin audio** en M4A (AAC y ALAC), CAF y Matroska (`4839d56`). El
decodificador va por delante: cerca del final ya leyó todo, y Symphonia no sabe volver atrás desde ahí. Venía de antes de la 0.20.0.

## El audio, comparado con la 0.20.0

Se decodificaron 252 archivos con las dos versiones: todos los formatos, de 8 a 96 kHz, mono a 7.1, y DSD64 a DSD256.

- **214 dan exactamente las mismas muestras.** Entre ellos están todos los formatos sin pérdida.
- **38 cambian, y solo en dónde empieza o termina.** Las muestras que quedan son idénticas bit a bit:

| Archivos | Diferencia | Por qué |
|---|---|---|
| AAC en M4A | 1024 frames menos al principio (394 en los recortados) y de 342 a 960 al final | Retardo y relleno del codificador (fallo 11) |
| Opus, Vorbis y MP3 en MKA o WebM | De 44 a 648 frames menos al final | Relleno del codificador (fallo 11) |
| MP3 VBR sin Xing que empieza fuerte | Entre 18 432 y 93 312 frames **más** al final | El final que se perdía (fallo 1) |
| Ogg recortado sin recodificar | Entre 5 834 y 24 000 frames menos al principio | Lo que hay antes de su principio (fallo 12) |

## Qué probar en el teléfono

1. Un WebM con Opus de la biblioteca propia: tiempo, barra y búsqueda. La primera vez se vuelve a leer.
2. Un M4A: buscar hacia atrás en los últimos 3 segundos, y el paso a la canción siguiente.
3. «Anterior» con una pista dañada en medio, y con ella de primera en la cola; también desde la notificación.
4. Un M4A fragmentado: la duración no debe cambiar a 0.
