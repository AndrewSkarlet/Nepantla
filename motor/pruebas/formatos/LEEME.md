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
- `aac_lc.m4a`, `aac_lc.aac` (ADTS) y `aac_lc_22050.aac`: AAC-LC hecho con ffmpeg desde `fuente16.wav`
  (0.13.0): Core los sigue leyendo completos.
- `he_aac_implicito.aac`: HE-AAC con señalización implícita armado a mano (no hay codificador HE-AAC en
  ffmpeg sin libfdk): encabezado ADTS de AAC-LC a 22,05 kHz y, en cada trama, un CPE en silencio seguido de
  `ID_FIL` con `EXT_SBR_DATA` e `ID_END`, como lo arma un codificador. ffprobe lo ve como `HE-AAC` a 44,1 kHz.
  Core debe rechazarlo al abrir («Formato aún no compatible: HE-AAC»).
