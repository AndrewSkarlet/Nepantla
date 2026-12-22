# Parches de Nepantla sobre Symphonia

Notas internas: qué falla en Symphonia, cómo se ve en Nepantla y qué cambia cada parche. Versión que usamos:
**0.6.1** (etiqueta `v0.6.1`, commit `ee35874`), que es también la última publicada en crates.io. La rama
principal se revisó en `a0fded4` (5 de diciembre de 2026). Revisado el 22 de diciembre de 2026.

| # | Parche | Estado | Commit en el fork |
|---|---|---|---|
| 1 | AAC: rechazar HE-AAC sin declarar | En uso | [`86e4928`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/86e492883eff577e6f45d0d7a0d01ea90bda9c8f) |
| 2 | Matroska: búsqueda con índice | En uso desde 0.22.0 | [`6474dd0`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/6474dd05d3620f1729e55bb8e48ad4594b594847) |
| 3 | WAV ADPCM: búsqueda | En uso desde 0.22.0 | [`4721ae3`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/4721ae313b2f7f684d3583bf9496e4d8b0cd0c1f) |
| 4 | MP3 sin Xing: no recortar con una duración estimada | En uso desde 0.22.0 | [`f76d5fb`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/f76d5fbb5ae54865c41eba315717ed716605f7df) |
| 5 | Matroska: vaciar la cola al buscar | **Propuesto**, probado en una copia local | Sin publicar |

**Cómo entran.** Los commits están en el fork [`AndrewSkarlet/Symphonia-Nepantla`](https://github.com/AndrewSkarlet/Symphonia-Nepantla),
rama `nepantla/0.6.1`, que sale del commit de `v0.6.1`, en ese orden. El `main` del fork no se toca. **La etiqueta `v0.6.1`
todavía no está en el fork**: no se pudo subir desde la sesión. No afecta a la compilación, que usa los hashes.
`motor/Cargo.toml` los fija por hash en `[patch.crates-io]`, con dos líneas (`symphonia` y `symphonia-core`) que llevan siempre
el mismo `rev`: hoy `f76d5fbb5ae54865c41eba315717ed716605f7df`.

**Licencia.** Symphonia es MPL-2.0, y los archivos que cambian los parches siguen bajo ella: su código tiene que estar disponible
para quien reciba la app. Por eso el fork es público.

**Para reproducir** se usa la prueba temporal `repro` de
[Fallos-por-corregir-0.21.0.md](Fallos-por-corregir-0.21.0.md) (sección «Preparación»). Los archivos son ruido o
silencio generado, sin música, y pesan 330 KB o menos.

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
- **Commit en el fork.** [`86e4928`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/86e492883eff577e6f45d0d7a0d01ea90bda9c8f).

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
- **Qué cambia.** El tiempo del índice se lee en la unidad del segmento, se compara en la de la pista, y la hora del grupo
  se lee del propio grupo (`Timestamp`). También cambia el tipo del campo en `segment.rs` y quita dos funciones que
  quedaban sin uso.

  ```diff
  -            let ts = SignedTrackTicks::from(ts)
  -                .try_into_matroska_ticks(tb)
  -                .ok_or(Error::SeekError(SeekErrorKind::OutOfRange))?;
  +            let ts = u64::try_from(ts.get())
  +                .map_err(|_| Error::SeekError(SeekErrorKind::OutOfRange))?;
  +            let scale = self.track_states.get(&id).map_or(1.0, |t| t.track_timestamp_scale);

               for cue_point in &cues.points {
  -                if cue_point.time > ts {
  +                if cue_point.time.into_track_ticks(scale).get() > ts {
  @@
  -            let timestamp = target_cue_point.time.into_segment_ticks(
  -                self.media_info.time_base.expect("media info time base always populated"),
  -            );
  -
               // Update the current cluster metadata.
  -            self.current_cluster =
  -                Some(ClusterState { timestamp: Some(timestamp), start: cluster.pos() });
  +            self.current_cluster = Some(ClusterState { timestamp: None, start: cluster.pos() });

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
- **Prueba.** `matroska_con_indice_busca_en_su_sitio`: busca cada 100 ms en `flac12s.mka` (ffmpeg) y
  `flac10s_mkvmerge.mka`, y compara el audio con el de decodificar entero. Falla sin el parche.
- **Lo que todavía falla.** De 640 búsquedas medidas en siete archivos, 639 caen bien. La otra es **buscar a 100 ms en un MKA con
  AAC de `mkvmerge`: empieza 185 ms antes y repite 8 paquetes** (8192 frames de más). Medido después, también pasa al
  volver al inicio (0 ms), que no estaba entre las 640. Es otro error de la misma función: ver el parche 5.
- **Commit en el fork.** [`6474dd0`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/6474dd05d3620f1729e55bb8e48ad4594b594847).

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
  -        let seek_pos =
  -            self.data_start_pos + (actual_ts.get() as u64 * self.packet_info.block_size.get());
  +        let seek_pos = self.data_start_pos
  +            + (actual_ts.get() as u64 / self.packet_info.frames_per_block.get()
  +                * self.packet_info.block_size.get());
  ```
- **Prueba.** `wav_adpcm_busca_en_su_sitio`: busca cada 250 ms en `adpcm_ima.wav` y `adpcm_ms.wav` y compara con decodificar
  entero desde ahí. Falla sin el parche.
- **Commit en el fork.** [`4721ae3`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/4721ae313b2f7f684d3583bf9496e4d8b0cd0c1f).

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
- **Cambio nuestro que va con él.** Con el parche solo, estos MP3 quedarían sin duración. El motor
  (`duracion_aproximada_ms`) muestra la estimada en la pista y en los metadatos, y no la usa para decidir si el archivo está
  incompleto. Si empieza en silencio, la que se muestra sigue siendo mucho más larga que la real.
- **Prueba.** `mp3_vbr_sin_xing_suena_entero`, con `vbr_sin_xing_fuerte.mp3` y `vbr_sin_xing_silencio.mp3`. Falla sin el parche.
- **Commit en el fork.** [`f76d5fb`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/f76d5fbb5ae54865c41eba315717ed716605f7df).

## 5. Matroska: vaciar la cola al buscar (propuesto)

- **Fallo y efecto.** Si cada bloque lleva varios paquetes, como los que hace `mkvmerge` con AAC, Opus y Vorbis, buscar puede caer
  antes o después de lo pedido y repetir audio. Es el caso que falta de las 640 búsquedas.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal** (`a0fded4`): en ninguna se vacía la cola.
- **Dónde.** `symphonia-format-mkv/src/demuxer.rs`, `seek_track_by_ts`. Los paquetes del último bloque leído esperan en
  `self.frames`, y al saltar por el índice no se vacía: la búsqueda se conforma con uno viejo.
- **Reproducir.** Con `r.flac` de la sección «Preparación»; pesa unos 330 KB.

  ```bash
  cd ~/repro
  ffmpeg -y -v error -bitexact -i r.flac -c:a aac a.m4a
  mkvmerge -q -o mma.mka a.m4a
  ```
  ```bash
  REPRO=mma.mka BUSCAR=0,100,350 cargo test --release --lib pruebas_formatos::repro -- --nocapture
  ```

  Salen `buscar 0 ms → … cae en -185 ms` y `buscar 100 ms → … cae en -85 ms`. Deben caer en 0 y en 100, como la de 350 ms, que
  ya cae bien.
- **Qué cambiaría.** Una línea, justo antes de fijar el grupo nuevo:

  ```diff
  +            self.frames.clear();
  +
               // Update the current cluster metadata.
  ```

  | 81 búsquedas por archivo | Con los parches 1 a 4 | Con esta línea |
  |---|---|---|
  | AAC de `mkvmerge` | 79 bien | 81 bien |
  | WebM con Opus de `mkvmerge` | 17 bien, hasta 2 s antes | 79 bien; las otras 2 (0 y 100 ms) caen en 160 ms |
  | Vorbis de `mkvmerge` | 78 bien, hasta 0,9 s antes | 81 bien |
  | FLAC y MP3 (4 archivos) | todas bien | todas bien |

  Resuelve casi todo el punto 4 de [Pendientes-0.22.0.md](Pendientes-0.22.0.md). No se corrió la suite completa con ella.
- **Prueba.** Por escribir: buscar en `vorbis6s_mkvmerge.mka` y `opus_mkvmerge.webm`, que ya están en el repositorio.
- **Commit en el fork.** Sin publicar.

---

## Rodeos en código propio (Symphonia sin tocar)

Al aplicar un parche o subir de versión, revisar si todavía hacen falta:

| Fallo o límite de Symphonia 0.6.1 | Rodeo en el motor |
|---|---|
| Matroska: buscar cae en el bloque que empieza después de lo pedido | `buscar_symphonia` busca antes y recorta |
| Matroska: marcas falsas después de buscar (parches 2 y 5) | `marcas_dudosas`: no se vigilan huecos. Se podrá quitar con el parche 5 |
| Matroska: varios paquetes por bloque con la misma hora | `marca`: cada uno sigue al anterior |
| MP3 sin Xing: la duración es estimada (parche 4) | `duracion_aproximada_ms` |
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
