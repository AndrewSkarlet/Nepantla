# Archivos de prueba de metadatos

- `portada.jpg`: imagen de 225 bytes para las portadas incrustadas.
- `meta.flac`, `meta.wv`, `meta.ape`: etiquetas y portada (comentarios Vorbis / APEv2).
- `meta.opus`, `meta.ogg` (bloque 7): las mismas etiquetas y la portada en
  `METADATA_BLOCK_PICTURE` (bloque de imagen FLAC en base64 dentro de los comentarios
  Vorbis), escritas con mutagen sobre `../formatos/opus.opus` y `../formatos/vorbis.ogg`.
- DSF y DFF con ID3v2 se arman en la prueba (`metadatos_y_portada_de_dsf_y_dff`).
- `lanzamiento.{flac,mp3,m4a,wv}` (0.27.0): 0,2 s de 440 Hz con ffmpeg y etiquetas de mutagen: RELEASETYPE, MEDIA y
  disco 2 con las claves que usa Picard en cada formato. El M4A lleva además `stik`, que no es MEDIA.
- `musica.{flac,mp3,m4a,wv}` (0.28.0): el mismo audio, solo con BPM y tonalidad en las claves de cada formato.
- `portada.m4a`: 0,2 s de 440 Hz en AAC con `portada.jpg` como portada (attached_pic), hecho con ffmpeg.
  Lo usa `portada_sola_igual_que_la_de_leer`.
- `cue.flac` (0.36.0): 2 s de 440 Hz a 8 kHz con una hoja `.cue` de dos pistas en la etiqueta CUESHEET, con ffmpeg
  (`-f lavfi -i "sine=f=440:r=8000:d=2" -c:a flac -metadata TITLE=Luz -metadata CUESHEET="$(cat hoja.cue)"`).
