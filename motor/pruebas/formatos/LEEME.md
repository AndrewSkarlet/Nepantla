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
- `../tono_truehd.mka` (0.29.0): 1 s de 440 Hz en Dolby TrueHD con ffmpeg (`-strict -2 -c:a truehd`), un códec que Core no decodifica,
  para la prueba de error. `../tono_ac3.mka`: AC-3, que era el de esa prueba y ahora suena.
- `ape_extra.ape` (Extra High, c4000) y `ape_insane.ape` (Insane, c5000) con sus referencias
  `*_ref.wav`: del mismo repositorio de `ape-decoder`.
- `aac_lc.m4a`, `aac_lc.aac` (ADTS) y `aac_lc_22050.aac`: AAC-LC hecho con ffmpeg desde `fuente16.wav`
  (0.13.0): Core los sigue leyendo completos.
- `he_aac_implicito.aac`: HE-AAC con señalización implícita armado a mano (no hay codificador HE-AAC en
  ffmpeg sin libfdk): encabezado ADTS de AAC-LC a 22,05 kHz y, en cada trama, un CPE en silencio seguido de
  `ID_FIL` con `EXT_SBR_DATA` e `ID_END`, como lo arma un codificador. ffprobe lo ve como `HE-AAC` a 44,1 kHz.
  Core debe rechazarlo al abrir («Formato aún no compatible: HE-AAC»).
- `flac48.mka`, `pcm44.mka`, `pcm44_paquetes1024.mka` (0.19.0): Matroska para la búsqueda. Tono de
  440 Hz izquierda y 660 Hz derecha a −24 dBFS hecho con ffmpeg (`sine`, que da 1/8, + `amerge`, `volume=0.5`):
  FLAC 16 bits a 48 kHz (2 s, paquetes de 96 ms); PCM 16 bits a 44,1 kHz (1,5 s) en paquetes de
  441 frames (`asetnsamples=n=441`, 10 ms: marcas de tiempo exactas) y con los de 1024 frames que
  pone ffmpeg (23,22 ms: Matroska guarda su inicio redondeado al milisegundo).
- `corto.mp3` (0.19.0): MP3 de 0,2 s (440 Hz, 44,1 kHz, 64 kb/s, sin ID3 ni Xing) hecho con ffmpeg
  (`libmp3lame`). La prueba de portadas le pone delante un ID3v2 con un APIC del tamaño que necesita.
- `flac10s.flac`, `vorbis6s.ogg` (0.21.0): 440 Hz izquierda y 660 Hz derecha a 44,1 kHz con ffmpeg (`sine` +
  `amerge`), 10 s con `volume=0.05` (441 000 frames, 16 bits) y 6 s con `volume=0.5` (`libvorbis -q:a 0`).
  Las pruebas les agregan etiquetas al final, los dañan o los cortan en memoria. `flac12s.mka`: la misma
  señal en FLAC durante 12 s, en Matroska con índice (tres grupos).
- `flac_sin_cues.mka`, `opus_sin_cues.webm` (0.21.0): `fuente16.wav` escrito por ffmpeg a una tubería, que no
  puede volver atrás a poner el índice, la duración ni los tamaños.
- `flac24.flac` (0,2 s de `fuente24.wav`), `alac16.caf` y `opus.mka` (0.21.0): FLAC de 24 bits, ALAC en CAF
  (que declara 0 bits) y Opus en Matroska con `BitDepth` 16, hechos con ffmpeg, para el formato de
  muestra que dice el motor.
- `flac10s_mkvmerge.mka`, `vorbis6s_mkvmerge.mka`, `aac_mkvmerge.mka`, `opus_mkvmerge.webm` (0.22.0): `flac10s.flac`,
  `vorbis6s.ogg`, `aac_lc.m4a` y `opus.opus` metidos en Matroska con `mkvmerge` 82.0 (`mkvmerge -o SALIDA ENTRADA`; el último con `--webm`). Guarda las
  marcas en una escala de casi una muestra y junta varios paquetes de AAC, Vorbis u Opus en cada bloque.
- `adpcm_ima.wav`, `adpcm_ms.wav` (0.22.0): 4 s de ruido a 8 kHz mono (`anoisesrc=r=8000:d=4:a=0.1:seed=3`) en ADPCM IMA
  y MS con ffmpeg.
- `vbr_sin_xing_fuerte.mp3`, `vbr_sin_xing_silencio.mp3` (0.22.0): 7 s de ruido suave que empiezan con 1 s fuerte o con 2 s
  de silencio, a 22,05 kHz mono, con ffmpeg (`libmp3lame -q:a 4 -write_xing 0`). Comandos en `docs/PARCHES_SYMPHONIA.md`.
- `fragmentado.m4a` (0.22.0): `fuente16.wav` en AAC con ffmpeg (`-movflags frag_keyframe+empty_moov -frag_duration 500000`):
  un M4A por partes, que lleva su duración en 0.
- `opus6s.opus` (0.22.0): los primeros 6 s de `flac10s.flac` con ffmpeg (`libopus -b:a 48k`).
- `vorbis_recortado.ogg`, `opus_recortado.opus` (0.22.0): `vorbis6s.ogg` y `opus6s.opus` desde el segundo 2,5 sin
  recodificar (`ffmpeg -ss 2.5 -i ENTRADA -c copy SALIDA`).
- `pcm16.caf` y `flac.ogg` (0.22.0), con ffmpeg: `fuente16.wav` en CAF, y 2 s de ruido (`anoisesrc=r=44100:d=2:a=0.1:seed=3`)
  en FLAC dentro de Ogg. Con ruido las páginas son de casi 64 KB, que es lo que hacía fallar un archivo cortado.
- `aac_con_cues.mka`, `aac_sin_cues.mka` (0.24.0): `aac_lc.m4a` en Matroska sin recodificar, con índice (`ffmpeg -i ENTRADA -c copy
  SALIDA`) y sin él (escrito a una tubería: `ffmpeg -i ENTRADA -c copy -f matroska - > SALIDA`).
- `fragmentado_con_retardo.m4a` (0.24.0): `aac_lc.m4a` por fragmentos sin recodificar, con el retardo del codificador en su
  lista de edición (`ffmpeg -i ENTRADA -c copy -movflags frag_keyframe+delay_moov -frag_duration 500000 SALIDA`).
  `fragmentado.m4a` no lo declara.
- `dts.dts`, `speex.spx` (0.29.0): 0,2 y 0,3 s de `fuente16.wav` con ffmpeg (`-strict -2 -c:a dca -b:a 768k`, y `-ac 1 -ar 16000 -c:a libspeex`).
  El DTS se prueba también con los bytes al revés, dentro de un WAV y con cosas delante: eso lo arma la prueba.
- `cinco1.dts` (0.29.0): 2 s de los mismos tonos que `cinco1.ac3`, en 5.1, con ffmpeg (`-strict -2 -c:a dca -b:a 768k`). `cinco1.mka`: lo mismo en un
  Matroska, sin recodificar.
- `tono.ac3` (0.29.0): `../tono_ac3.mka` sin el contenedor (`ffmpeg -i ENTRADA -c copy SALIDA`). `cinco1.ac3`, `cinco1.eac3`: 2 y 1 s de 5.1 a 48 kHz,
  con un tono distinto en cada canal (300, 500, 700, 50, 1100 y 1500 Hz) con ffmpeg (`aevalsrc`, `-c:a ac3 -b:a 192k` y `-c:a eac3 -b:a 128k`).
  `cinco1.mp4`: el E-AC-3 en un MP4, sin recodificar.
  `estereo48.ac3` (0.31.0): `tests/ac3/stereo_192.ac3` de Nepantla Codecs, ruido y un tono de 440 Hz en estéreo a 48 kHz.
- `musepack.mpc` (0.29.0): 0,6 s de dos tonos y ruido hechos con ffmpeg y `mpcenc` 1.30.1 (calidad `standard`). Es
  `tests/musepack/standard_44100.mpc` de Nepantla Codecs.
- `speex_estereo.spx` (0.29.0): `tests/speex/stereo_6.spx` de Nepantla Codecs, tonos y ruido hechos con ffmpeg.
- `amr.amr`, `amr_wb.awb` (0.29.0): `narrow.amr` y `wide.awb` de `tests/amr` de Nepantla Codecs: 8 s de tonos con pausas, cambiando de
  velocidad cada 7 tramas, hechos con ffmpeg y codificados con opencore-amr y vo-amrwbenc.
- `etiquetas.mka` (0.29.0): 12 s de un tono de 440 Hz con las etiquetas de `../metadatos/meta.flac` y `portada.jpg` adjunta, con ffmpeg
  (`-f lavfi -i "sine=f=440:r=44100:d=12" -i meta.flac -map 0:a -map_metadata 1 -ac 1 -c:a flac -attach portada.jpg`).
- `cinco1_acoplado.ogg` (0.34.0): 1 s de ruido en 5.1, el mismo en todos los canales a distinto volumen, para que Vorbis los junte de dos en dos
  (`-f lavfi -i "anoisesrc=r=44100:d=1:a=0.4:seed=3" -filter_complex "[0]pan=5.1|FL=c0|FR=0.5*c0|FC=0.7*c0|LFE=0.1*c0|BL=0.6*c0|BR=-0.4*c0" -c:a libvorbis -q:a 1`).
- `bloques_distintos.mp3` (0.34.0): 1 s de golpes de ruido en estéreo, distintos en cada canal (`-c:a libmp3lame -b:a 128k -joint_stereo 0`), con las cabeceras cambiadas a
  «joint stereo» con MS, y en el canal 2 el `block_type` 1 cambiado por 3 y el 3 por 1: en 6 gránulos, los dos canales llevan bloques distintos.
- `aac_96khz.m4a` (0.34.0): medio segundo de un tono de 440 Hz a 96 kHz (`-f lavfi -i "sine=f=440:r=96000:d=0.5" -c:a aac -b:a 96k`). FFmpeg deja en 0 la frecuencia del MP4.
- `mid_side_32.flac`, `left_side_32.flac`, `right_side_32.flac` (0.34.0): los de `tests/flac` de Nepantla Codecs: 0,1 s de ruido y tonos en 32 bits, con los canales
  juntos de cada forma.
- `tres_canciones.ogg`, `tres_canciones.opus` (0.34.0): tonos de 440, 880 y 660 Hz, de 1, 2 y 1,5 s, en tres archivos pegados con `cat` (`-c:a libvorbis -q:a 2` a 44,1 kHz, y
  `-c:a libopus -b:a 32k` a 48).
- `f32_corto.mka`, `u8_corto.mka`: 0,2 s de un tono de 440 Hz a 8 kHz en Matroska, sin comprimir (`-f lavfi -i "sine=f=440:r=8000:d=0.2" -c:a pcm_f32le` y
  `-c:a pcm_u8`).
- `pegado_estereo.mp3`, `pegado_mono.mp3`, `pegado_48.mp3`: 1,5 s de tonos de 440, 880 y 660 Hz, a 44,1 kHz en estéreo y en mono, y a 48 kHz en estéreo
  (`-f lavfi -i "sine=f=440:r=44100:d=1.5" -ac 2 -c:a libmp3lame -b:a 64k`; el de 48 kHz, con `-write_xing 0`). La prueba los pega.
- `con_video.ogv`: 1 s de un tono de 523 Hz en Vorbis con la imagen de prueba de FFmpeg en Theora (`-f lavfi -i testsrc=s=64x48:r=10:d=1 -f lavfi -i
  "sine=f=523:r=44100:d=1" -c:v libtheora -q:v 2 -c:a libvorbis -q:a 2`).
- `amr.3gp`, `amr_wb.3gp` (0.36.0): `tests/amr/narrow.3gp` y `wide.3gp` de Nepantla Codecs, los primeros 2 s de `amr.amr` y `amr_wb.awb` en un 3GP,
  sin recodificar (`ffmpeg -t 2 -i ENTRADA -c copy SALIDA`).
- `portada_en_pista.mka` (0.36.0): `tests/matroska/cover_track.mka` de Nepantla Codecs, 0,2 s de un tono con etiquetas y un cuadro rojo de portada
  copiado como pista de video (`-map 0 -map 1 -c:a flac -c:v copy`).
- `ruido12s_128.mp3`: 12 s de ruido rosa estéreo, para las marcas de compresión:
  `ffmpeg -f lavfi -i "anoisesrc=d=12:c=pink:r=44100:a=0.6:s=1" -f lavfi -i "anoisesrc=d=12:c=pink:r=44100:a=0.6:s=2" -filter_complex amerge -c:a libmp3lame -b:a 128k`
