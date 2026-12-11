# Archivos de muestra de formatos (bloque 5a)

- `fuente16.wav` / `fuente24.wav`: referencia (440 Hz izquierda, 660 Hz derecha, −6 dBFS, 1 s).
  De ellos salen, con ffmpeg: `alac16.m4a`, `alac24.m4a`, `aiff16.aiff`, `aiff24.aiff`,
  `vorbis.ogg`, `wavpack16.wv`, `wavpack24.wv`, `opus.opus`.
- `ape16.ape`, `ape24.ape` y sus referencias `ape16_ref.wav` (`ape24_ref.wav` si existe):
  de las pruebas del crate `ape-decoder` (MIT OR Apache-2.0,
  https://github.com/OMBS-IO/ape-decoder, tests/fixtures).
- DSD (DSF/DFF): se generan en las pruebas con un modulador sigma-delta.
