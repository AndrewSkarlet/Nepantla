# Archivos de muestra de formatos (bloque 5a)

- `fuente16.wav` / `fuente24.wav`: referencia (440 Hz izquierda, 660 Hz derecha, −6 dBFS, 1 s).
  De ellos salen, con ffmpeg: `alac16.m4a`, `alac24.m4a`, `aiff16.aiff`, `aiff24.aiff`,
  `vorbis.ogg`, `wavpack16.wv`, `wavpack24.wv`, `opus.opus`.
- `ape16.ape`, `ape24.ape` y sus referencias `ape16_ref.wav` (`ape24_ref.wav` si existe):
  de las pruebas del crate `ape-decoder` (MIT OR Apache-2.0,
  https://github.com/OMBS-IO/ape-decoder, tests/fixtures).
- DSD (DSF/DFF): se generan en las pruebas con un modulador sigma-delta.
- `cinco1.flac`, `cinco1.ogg`: 5.1 con un tono por canal (FL 200 Hz, FR 300, FC 400, LFE 50,
  envolventes 600 / 700; seno de ffmpeg a 1/8), para el downmix ITU.
- `../tono_ac3.mka`: AC-3 (códec que Core no decodifica) para la prueba de error.
- `ape_extra.ape` (Extra High, c4000) y `ape_insane.ape` (Insane, c5000) con sus referencias
  `*_ref.wav`: del mismo repositorio de `ape-decoder`.
