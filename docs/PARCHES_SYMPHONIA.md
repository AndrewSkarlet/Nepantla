# Parches de Nepantla sobre Symphonia

Notas internas: qué falla en Symphonia, cómo se ve en Nepantla y qué cambia cada parche. Versión que usamos:
**0.6.1** (etiqueta `v0.6.1`, commit `ee35874`), que es también la última publicada en crates.io. La rama
principal se revisó en `a0fded4` (5 de diciembre de 2026). Revisado el 22 de diciembre de 2026.

| # | Parche | Estado | Commit en el fork |
|---|---|---|---|
| 1 | AAC: rechazar HE-AAC sin declarar | **En uso**, desde `motor/terceros/` | Pendiente |
| 2 | Matroska: búsqueda con índice | Propuesto, probado en una copia local | Pendiente |
| 3 | WAV ADPCM: búsqueda | Propuesto, probado en una copia local | Pendiente |
| 4 | MP3 sin Xing: no recortar con una duración estimada | Propuesto, probado en una copia local | Pendiente |

El fork será `AndrewSkarlet/Symphonia-Nepantla`. Los commits se crean cuando se apruebe el plan; entonces se
anota aquí el hash de cada uno. Con los cuatro juntos, la suite del motor pasa completa (375 pruebas).

**Para reproducir** se usa la prueba temporal `repro` de
[Fallos-por-corregir-0.21.0.md](Fallos-por-corregir-0.21.0.md) (sección «Preparación»). Los archivos son ruido o
silencio generado, sin música, y pesan 270 KB o menos.

---

## 1. AAC: rechazar HE-AAC sin declarar

- **Fallo y efecto.** Symphonia solo decodifica AAC-LC. Si el archivo se declara AAC-LC pero trae SBR dentro (HE-AAC
  implícito), lo ignora y sigue: suena a la mitad de la frecuencia y sin agudos, sin ningún error.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal**: el archivo no ha cambiado desde la 0.6.1.
- **Dónde.** `symphonia-codec-aac/src/aac/mod.rs`, lectura del bloque de datos, elemento `ID_FIL`.
- **Reproducir.** `motor/pruebas/formatos/he_aac_implicito.aac` (850 bytes, silencio, armado a mano). Sin el parche se abre y suena; con
  él, «Formato aún no compatible: HE-AAC».
- **Qué cambia.**

  ```diff
  -                            0xd | 0xe => self.asc.sbr_present = true,
  +                            0xd | 0xe => {
  +                                self.asc.sbr_present = true;
  +                                return unsupported_error("aac: SBR (HE-AAC)");
  +                            }
  ```
- **Prueba.** `he_aac_implicito_se_rechaza_al_abrir` (falla sin el parche) y `aac_lc_se_sigue_leyendo_completo`.
- **Commit en el fork.** Pendiente.

## 2. Matroska: búsqueda con índice

- **Fallo y efecto.** Buscar cae en otro sitio o falla. Con archivos de `ffmpeg` pasa en algunos tramos: 7 de 80 búsquedas
  mal y 1 fallida. **Con archivos de `mkvmerge` falla casi siempre**: 77 de 80 en un MKA con FLAC.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal**: el archivo no ha cambiado desde la 0.6.1.
- **Dónde.** `symphonia-format-mkv/src/demuxer.rs`, `MkvReader::seek_track_by_ts`. Son tres errores juntos:
  1. compara el tiempo pedido con el del índice en unidades distintas (coinciden por casualidad con la escala
     de 1 ms de `ffmpeg`; `mkvmerge` usa otra, de una muestra más o menos);
  2. toma el tiempo del índice como nanosegundos y lo divide: casi siempre queda en 0;
  3. lo usa como hora de todo el grupo, aunque el índice puede apuntar a un bloque a mitad del grupo.
- **Reproducir.** Hace falta `mkvmerge` (paquete `mkvtoolnix`) para el segundo archivo.

  ```bash
  cd ~/repro
  ffmpeg -y -v error -bitexact -f lavfi -i anoisesrc=r=8000:d=12:a=0.1:seed=3 -c:a flac chico.flac
  ffmpeg -y -v error -bitexact -i chico.flac -c copy chico.mka
  mkvmerge -q -o chico_mm.mka chico.flac
  ```
  ```bash
  REPRO=chico.mka,chico_mm.mka BUSCAR=2000,4900,7000,9900,11800 cargo test --release --lib pruebas_formatos::repro -- --nocapture
  ```

  | Se pide | `chico.mka` sin parche | `chico_mm.mka` sin parche | Los dos con parche |
  |---|---|---|---|
  | 2000 ms | 2000 | cae fuera de sitio | 2000 |
  | 4900 ms | 4900 | falla | 4900 |
  | 7000 ms | 7000 | falla | 7000 |
  | 9900 ms | **9936** | falla | 9900 |
  | 11800 ms | **falla** | falla | 11800 |
- **Qué cambia.** Compara en la unidad de la pista, y la hora del grupo se lee del propio grupo (`Timestamp`).

  ```diff
  -            let ts = SignedTrackTicks::from(ts)
  -                .try_into_matroska_ticks(tb)
  -                .ok_or(Error::SeekError(SeekErrorKind::OutOfRange))?;
  +            let ts = u64::try_from(ts.get()).map_err(|_| Error::SeekError(SeekErrorKind::OutOfRange))?;
  +            let scale = self.track_states.get(&id).map_or(1.0, |t| t.track_timestamp_scale);

               for cue_point in &cues.points {
  -                if cue_point.time > ts {
  +                if SegmentTicks::from(cue_point.time.get()).into_track_ticks(scale).get() > ts {
  @@
  -            let timestamp = target_cue_point.time.into_segment_ticks(
  -                self.media_info.time_base.expect("media info time base always populated"),
  -            );
  -
               // Update the current cluster metadata.
               self.current_cluster =
  -                Some(ClusterState { timestamp: Some(timestamp), start: cluster.pos() });
  +                Some(ClusterState { timestamp: None, start: cluster.pos() });

               // Descend into the cluster element.
               self.iter.push_element()?;

  +            while let Some(child) = self.iter.next_header()? {
  +                if child.element_type() == MkvElement::Timestamp {
  +                    if let Some(cc) = self.current_cluster.as_mut() {
  +                        cc.timestamp = self.iter.read_u64()?.map(SegmentTicks::from);
  +                    }
  +                    break;
  +                }
  +            }
  ```

  **Corrige la versión anterior de esta nota**, que proponía cambiar una sola línea: esa solo servía con
  archivos de `ffmpeg`.
- **Prueba.** Por escribir, en el motor: barrido de búsquedas en los dos archivos, comparando el audio con el FLAC.
  Medido con el parche: 639 de 640 bien en siete archivos (FLAC, MP3 y AAC); la que queda es de AAC de `mkvmerge` y cae 185 ms antes.
- **Lo que no arregla.** Opus y Vorbis de `mkvmerge`: los bloques llevan varios paquetes sin decir cuánto dura cada uno y todos
  quedan con la misma hora. Buscar puede caer hasta 2 s antes. Está en [Pendientes-0.22.0.md](Pendientes-0.22.0.md).
- **Commit en el fork.** Pendiente.

## 3. WAV ADPCM: búsqueda

- **Fallo y efecto.** Después de buscar no hay más audio y la pista termina como incompleta. Pasa con IMA y con MS.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal**: el archivo no ha cambiado desde la 0.6.1.
- **Dónde.** `symphonia-format-riff/src/wave/mod.rs`, `seek`. Multiplica frames por el tamaño del bloque, pero en ADPCM un bloque
  lleva muchos frames: apunta mucho más allá del final.
- **Reproducir.**

  ```bash
  cd ~/repro
  ffmpeg -y -v error -bitexact -f lavfi -i anoisesrc=r=8000:d=4:a=0.1:seed=3 -c:a adpcm_ima_wav chico_ima.wav
  ffmpeg -y -v error -bitexact -f lavfi -i anoisesrc=r=8000:d=4:a=0.1:seed=3 -c:a adpcm_ms chico_ms.wav
  ```
  ```bash
  REPRO=chico_ima.wav,chico_ms.wav BUSCAR=2000 cargo test --release --lib pruebas_formatos::repro -- --nocapture
  ```

  Sin parche: `entrega 0 · ArchivoIncompleto` en los dos. Con parche: caen en 2000 ms y entregan 16 656 y 16 576 frames.
- **Qué cambia.** En PCM cada bloque es de un frame, así que la cuenta queda igual.

  ```diff
  -            self.data_start_pos + (actual_ts.get() as u64 * self.packet_info.block_size.get());
  +            self.data_start_pos + (actual_ts.get() as u64 / self.packet_info.frames_per_block.get()
  +                * self.packet_info.block_size.get());
  ```
- **Prueba.** Por escribir, en el motor: buscar en los dos archivos da lo mismo que decodificar entero desde ahí.
- **Commit en el fork.** Pendiente.

## 4. MP3 sin Xing: no recortar con una duración estimada

- **Fallo y efecto.** En un MP3 VBR sin cabecera Xing ni VBRI, Symphonia estima la duración con los primeros frames y
  **recorta el audio ahí**. Si empieza fuerte, se pierde el final; si empieza en silencio, declara de más.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal**: el archivo no ha cambiado desde la 0.6.1.
- **Dónde.** `symphonia-bundle-mp3/src/demuxer.rs`: `estimate_num_mpeg_frames` estima, y `next_packet` recorta con ese número.
- **Reproducir.**

  ```bash
  cd ~/repro
  ffmpeg -y -v error -bitexact -f lavfi -i anoisesrc=r=22050:d=1:a=0.8:seed=5 -f lavfi -i anoisesrc=r=22050:d=6:a=0.01:seed=3 -filter_complex "[0][1]concat=n=2:v=0:a=1" -c:a libmp3lame -q:a 4 -write_xing 0 chico_fuerte.mp3
  ffmpeg -y -v error -bitexact -f lavfi -i anullsrc=r=22050:cl=mono:d=2 -f lavfi -i anoisesrc=r=22050:d=5:a=0.1:seed=3 -filter_complex "[0][1]concat=n=2:v=0:a=1" -c:a libmp3lame -q:a 4 -write_xing 0 chico_quieto.mp3
  ```
  ```bash
  REPRO=chico_fuerte.mp3,chico_quieto.mp3 cargo test --release --lib pruebas_formatos::repro -- --nocapture
  ```

  | | Sin parche | Con parche |
  |---|---|---|
  | `chico_fuerte.mp3` | entrega 137 088 frames (faltan 18 432) | entrega 155 520 |
  | `chico_quieto.mp3` | declara 618 624 y sale como incompleto | final normal |
- **Qué cambia.** La estimación deja de ser el número exacto de frames y queda solo como duración aproximada.

  ```diff
  -                    track.with_num_frames(n_mpeg_frames * u64::from(header.num_frames()));
  +                    track.with_duration(Duration::from(n_mpeg_frames * u64::from(header.num_frames())));
  ```
- **Necesita un cambio nuestro a la vez.** El motor solo lee el número exacto: con el parche solo, estos MP3 quedarían
  sin duración. Tiene que mostrar la aproximada y no usarla para decidir si el archivo está incompleto.
- **Prueba.** Por escribir, en el motor: los dos archivos entregan todo su audio y terminan normal.
- **Commit en el fork.** Pendiente.

---

## Rodeos en código propio (Symphonia sin tocar)

Al aplicar un parche o subir de versión, revisar si todavía hacen falta:

| Fallo o límite de Symphonia 0.6.1 | Rodeo en el motor |
|---|---|
| Matroska: buscar cae en el bloque que empieza después de lo pedido | `buscar_symphonia` busca antes y recorta |
| Matroska: marcas falsas después de buscar (parche 2) | `marcas_dudosas`: no se vigilan huecos |
| Matroska: la duración va en el contenedor, no en la pista | `duracion_del_contenedor` |
| FLAC: un bloque con CRC malo se descarta sin avisar | `esperado` y `Hueco`: se nota por la marca del siguiente |
| FLAC: ID3v1 o APEv2 al final estropean el último bloque | `Recortado`: el lector termina antes de la etiqueta |
| FLAC y ALAC: no dice el formato de muestra | `formato_por_bits`, `bits_alac` |
| WAV: no entrega el bloque `id3 ` | `replaygain::leer_wav_id3`, `metadatos::id3_wav` |
| No decodifica Opus | `symphonia-adapter-libopus` (dependencia normal, no es un parche) |
| No lee APE, WavPack ni DSD | Lectores propios (`propios.rs`, `dsd.rs`) |

## Al actualizar Symphonia

1. Para cada parche, ver si la versión nueva ya lo trae: correr su reproducción sin el parche.
2. Crear en el fork una rama desde la etiqueta nueva, pasar solo los que sigan haciendo falta, uno por commit, y anotar
   aquí los hashes nuevos.
3. Repasar la tabla de rodeos y correr la suite completa del motor.
