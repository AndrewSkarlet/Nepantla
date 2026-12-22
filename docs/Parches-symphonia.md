# Parches de Nepantla sobre Symphonia

El motor usa Symphonia **0.6.1** de crates.io, que es la última publicada (visto en diciembre de 2026).
Hoy lleva **un solo parche**. Lo demás que hacemos por sus fallos está en código propio, sin tocar la
biblioteca. Los cambios a libsoxr van aparte, en [Parches-libsoxr.md](Parches-libsoxr.md).

## 1. Parche aplicado: AAC rechaza HE-AAC

| | |
|---|---|
| Crate | `symphonia-codec-aac` 0.6.1 |
| Dónde vive | `motor/terceros/symphonia-codec-aac` |
| Cómo entra | `[patch.crates-io]` en `motor/Cargo.toml` |
| Archivo cambiado | `src/aac/mod.rs`, elemento `ID_FIL`, marcado con «Nepantla:» |
| Desde | 0.13.0 |

**Problema.** Symphonia solo decodifica AAC-LC. Con HE-AAC sin declarar (SBR dentro del flujo) seguía como
si nada: sonaba solo el núcleo, a la mitad de la frecuencia y sin agudos.

**Cambio.** Al encontrar SBR devuelve `unsupported_error("aac: SBR (HE-AAC)")`. El motor lo ve al abrir
(`decodificador::revisar_he_aac`) y rechaza la pista con «Formato aún no compatible: HE-AAC (SBR/PS)».

**Comprobado.** Comparada con la de crates.io, en el código la copia solo tiene ese cambio. El diff, la
licencia (MPL-2.0) y los pasos para actualizar están en
[LEEME-NEPANTLA.md](../motor/terceros/symphonia-codec-aac/LEEME-NEPANTLA.md); el texto para proponerlo a
Symphonia, en [PROPUESTA-SYMPHONIA.md](../motor/terceros/symphonia-codec-aac/PROPUESTA-SYMPHONIA.md).

**Prueba.** `he_aac_implicito_se_rechaza_al_abrir` y `aac_lc_se_sigue_leyendo_completo`.

## 2. Parches propuestos (no aplicados)

Los números son los de [Fallos-por-corregir-0.21.0.md](Fallos-por-corregir-0.21.0.md). Los dos primeros se
probaron en una copia temporal con las recetas de esa lista, y todas las búsquedas cayeron en su sitio. **No se
corrió la suite completa con ellos.**

### `symphonia-format-mkv`: tiempo del índice (fallo 2)

`src/demuxer.rs`, en `seek_track_by_ts`:

```diff
-            let timestamp = target_cue_point.time.into_segment_ticks(
-                self.media_info.time_base.expect("media info time base always populated"),
-            );
+            let timestamp = SegmentTicks::from(target_cue_point.time.get());
```

El índice ya viene en la unidad del segmento (milisegundos en los archivos de `ffmpeg`, los únicos
probados); no hay que dividirlo. Falta probar archivos de otros programas, como mkvmerge.

### `symphonia-format-riff`: búsqueda en ADPCM (fallo 7)

`src/wave/mod.rs`, en `seek`:

```diff
-            self.data_start_pos + (actual_ts.get() as u64 * self.packet_info.block_size.get());
+            self.data_start_pos + (actual_ts.get() as u64 / self.packet_info.frames_per_block.get()
+                * self.packet_info.block_size.get());
```

En PCM cada bloque es de un frame, así que la cuenta no cambia.

### `symphonia-bundle-mp3`: recorte con una duración estimada (fallo 1)

Sin escribir ni probar. `next_packet` (`src/demuxer.rs`) recorta el audio a `num_frames` aunque ese número
sea una estimación; debería hacerlo solo cuando viene de Xing o VBRI.

### Cómo se agregaría uno

Igual que el de AAC: copiar el crate a `motor/terceros/`, cambiar la línea con un comentario «Nepantla:»,
agregarlo a `[patch.crates-io]`, escribir su `LEEME-NEPANTLA.md` con la licencia y agregar una prueba.

## 3. Rodeos en código propio (Symphonia sin tocar)

Al subir de versión, revisar si todavía hacen falta:

| Fallo o límite de Symphonia 0.6.1 | Rodeo en el motor |
|---|---|
| Matroska: buscar cae en el bloque que empieza después de lo pedido | `buscar_symphonia` busca antes y recorta |
| Matroska: marcas falsas después de buscar (fallo 2) | `marcas_dudosas`: no se vigilan huecos |
| Matroska: la duración va en el contenedor, no en la pista | `duracion_del_contenedor` |
| FLAC: un bloque con CRC malo se descarta sin avisar | `esperado` y `Hueco`: se nota por la marca del siguiente |
| FLAC: ID3v1 o APEv2 al final estropean el último bloque | `Recortado`: el lector termina antes de la etiqueta |
| FLAC y ALAC: no dice el formato de muestra | `formato_por_bits`, `bits_alac` |
| WAV: no entrega el bloque `id3 ` | `replaygain::leer_wav_id3`, `metadatos::id3_wav` |
| No decodifica Opus | `symphonia-adapter-libopus` (dependencia normal, no es un parche) |
| No lee APE, WavPack ni DSD | Lectores propios (`propios.rs`, `dsd.rs`) |

## Al actualizar Symphonia

1. `[patch.crates-io]` solo vale para la versión copiada: si no coincide, cargo avisa y **el parche deja
   de usarse**. Seguir los pasos de `LEEME-NEPANTLA.md`.
2. Repasar las tablas 2 y 3: quitar lo que la versión nueva ya arregle.
3. Correr `cargo test --release` completo y las recetas de los fallos que sigan abiertos.
