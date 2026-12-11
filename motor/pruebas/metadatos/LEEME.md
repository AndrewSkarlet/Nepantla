# Archivos de prueba de metadatos

- `portada.jpg`: imagen de 225 bytes para las portadas incrustadas.
- `meta.flac`, `meta.wv`, `meta.ape`: etiquetas y portada (comentarios Vorbis / APEv2).
- `meta.opus`, `meta.ogg` (bloque 7): las mismas etiquetas y la portada en
  `METADATA_BLOCK_PICTURE` (bloque de imagen FLAC en base64 dentro de los comentarios
  Vorbis), escritas con mutagen sobre `../formatos/opus.opus` y `../formatos/vorbis.ogg`.
- DSF y DFF con ID3v2 se arman en la prueba (`metadatos_y_portada_de_dsf_y_dff`).
