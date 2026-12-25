# Parches de Nepantla sobre Symphonia

**Desde la 0.29.0 ya no se usa ninguno.** Desde la 0.34.0 el motor se compila con el **repositorio oficial** de Symphonia en un commit de su rama
principal ([abajo](#symphonia-sin-publicar-0340)): no es el fork y no lleva cambios nuestros. Lo que arreglaba cada parche lo hace
código propio de [Nepantla Codecs](https://github.com/AndrewSkarlet/Nepantla-Codecs), que el motor usa desde un solo sitio
(`motor/src/contenedores.rs`):

| Parches | Qué lo hace ahora |
|---|---|
| 1. HE-AAC sin declarar | `aac::Sbr`: lo reconoce al abrir (`revisar_he_aac`). El que se rechazaba ahora suena con el decodificador de Android |
| 2, 5, 6, 8 y 12. Matroska | `matroska::Reader`: lee el archivo entero. De Symphonia salen solo las etiquetas |
| 3. WAV ADPCM | `adpcm`: lee y decodifica |
| 4. MP3 sin Xing | `mpeg::Reader`: cuenta las tramas |
| 7 y 13. MP4 | `mp4::tracks`: el retardo y el relleno. El resto sigue en Symphonia |
| 9 y 10. AIFF y CAF cortados | `pcm`: solo si están cortados. Enteros, Symphonia |
| 11. FLAC en Ogg cortado | `ogg::last_page`: el lector termina en la última página entera. El resto sigue en Symphonia |

## Symphonia sin publicar (0.34.0)

La 0.6.1 es la última publicada y falla en cosas que ellos ya corrigieron. `motor/Cargo.toml` fija en `[patch.crates-io]` el repositorio
[`pdeljanov/Symphonia`](https://github.com/pdeljanov/Symphonia) en `a0fded45fa47152393f544ce1a65fa56c9b3a46a` (5 de diciembre de 2026), para `symphonia` y
`symphonia-core`. **Se quita cuando publiquen la versión siguiente**: se borran esas líneas y se cambian `VERSION_SYMPHONIA` (motor y Acerca de) y `COMMIT_SYMPHONIA`.

| Commit | Qué arregla | Medido aquí |
|---|---|---|
| `0eac4c5` (#604) | Vorbis: los canales juntos se separaban en el orden que no es | 5.1 de calidad 1: 5 de 6 canales daban de -2 a 3 dB contra FFmpeg; ahora, los 6, más de 137 dB |
| `675ceb0` (#557) | MP3: se perdían las tramas con bloques distintos en cada canal | Salen todas, a 128 dB de mpg123. FFmpeg se aparta a 69 dB en el canal cambiado: la secuencia de bloques no es válida |
| `aac1b10` (#571), `512451e` (#613) | MP3 con bloques mezclados | Sin medir |
| `c587865` (#577) | AAC: precisión del ruido que se inventa el decodificador | Sin medir |
| `5f879df` (#597) | FLAC de más de 655 kHz | Sin medir |
| `a0fded4` (#548) | Ogg: ciclo sin fin al buscar con varios flujos | Sin medir |

Lo que sigue fallando también en ese commit, y lo resuelve el motor (0.34.0):

| Qué | Cómo se resuelve |
|---|---|
| FLAC de 32 bits con los canales juntos: ruido a todo volumen. La diferencia de dos canales pide 33 bits | `codecs::Flac32`: esos paquetes, con Nepantla Codecs. Los demás FLAC y todos los contenedores siguen en Symphonia |
| M4A de 88.2 y 96 kHz: daba 0 Hz y no abría. El campo del MP4 tiene 16 bits | `corregir_frecuencia_aac`: manda la configuración del AAC. Con HE-AAC no se toca |
| MP3 pegados: solo el primero | `Mp3Contado`: si tras lo que dice la Xing siguen más tramas, se cuentan todas. Si cambian de frecuencia o de canales, `Encadenado` |
| Ogg con varias canciones: solo la primera | `Encadenado`: una sola pista seguida, con un decodificador nuevo en cada una. Las de otro formato, con `Convertida` |
| WAV en RF64: no abre | `PcmPropio`, con las etiquetas leídas como las de un WAV normal |

Pruebas: `vorbis_5_1_con_canales_juntos` y `mp3_con_bloques_distintos_en_cada_canal`, que fallan con la 0.6.1.

Todas las pruebas de los parches siguen y pasan con esta Symphonia. Lo de abajo queda como historia: qué fallaba y cómo se arregló
en el fork. Un resumen para Symphonia, sin enviar, está en [Observaciones-Symphonia.md](Observaciones-Symphonia.md).

---

Notas internas: qué falla en Symphonia, cómo se ve en Nepantla y qué cambia cada parche. Versión que usamos:
**0.6.1** (etiqueta `v0.6.1`, commit `ee35874`), que es también la última publicada en crates.io. La rama
principal se revisó en `a0fded4` (5 de diciembre de 2026). Revisado el 22 de diciembre de 2026.

| # | Parche | Commit en el fork | Commit en Nepantla |
|---|---|---|---|
| 1 | AAC: rechazar HE-AAC sin declarar | [`86e4928`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/86e492883eff577e6f45d0d7a0d01ea90bda9c8f) | `dc963b4` |
| 2 | Matroska: búsqueda con índice | [`6474dd0`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/6474dd05d3620f1729e55bb8e48ad4594b594847) | `1976ea9` |
| 3 | WAV ADPCM: búsqueda | [`4721ae3`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/4721ae313b2f7f684d3583bf9496e4d8b0cd0c1f) | `e0276e3` |
| 4 | MP3 sin Xing: no recortar con una duración estimada | [`f76d5fb`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/f76d5fbb5ae54865c41eba315717ed716605f7df) | `a2a0b2b` |
| 5 | Matroska: vaciar la cola al buscar | [`8ebd8a9`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/8ebd8a9b9b5514914da403c6539613c8f64d8116) | `2947d3b` |
| 6 | Matroska: buscar en el bloque que contiene lo pedido | [`ae9c5fc`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/ae9c5fc172cb51f3a93f875be7194fba75e0662f) | `f1d97e1` |
| 7 | MP4: retardo y relleno del codificador | [`e3ecfc6`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/e3ecfc6483d2a91e938e4742c41f6d01a6b48c21) | `4533803` |
| 8 | Matroska: relleno del final | [`752c7f6`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/752c7f655b480b4e644f0f1745efa16a0f66bcab) | `4533803` |
| 9 | AIFF cortado | [`5d9ce6b`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/5d9ce6b5a7aa6a92149af99afd43ebbc86d2415e) | `374cf45` |
| 10 | CAF cortado | [`3c1a747`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/3c1a7473af9a0dbfb4c9424f2e83a3cf1e2c523c) | `374cf45` |
| 11 | FLAC en Ogg cortado | [`d1c2c9c`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/d1c2c9c77d4f5350e4e4895a518b155060f8ecb0) | `374cf45` |
| 12 | MKA y WebM cortados | [`c91a3e5`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/c91a3e589e755b1f7b3a5143a42388aa79cfb52e) | `374cf45` |
| 13 | MP4 por fragmentos: retardo del codificador | [`71ee8f9`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/71ee8f9ae49cee7ca04c2fe1fd78979210fa4e7d) | 0.24.0 #12 |

Se usaron de la 0.22.0 a la 0.28.0.

**Cómo entraban.** Los commits están en el fork [`AndrewSkarlet/Symphonia-Nepantla`](https://github.com/AndrewSkarlet/Symphonia-Nepantla),
rama `nepantla/0.6.1`, que sale del commit de `v0.6.1`, en ese orden. El `main` del fork no se toca. **La etiqueta `v0.6.1`
todavía no está en el fork**: no se pudo subir desde la sesión. No afecta a la compilación, que usa los hashes.
`motor/Cargo.toml` los fijaba por hash en `[patch.crates-io]`, con dos líneas (`symphonia` y `symphonia-core`) que llevaban siempre
el mismo `rev`: el último fue `71ee8f9ae49cee7ca04c2fe1fd78979210fa4e7d`.

**Licencia.** Symphonia es MPL-2.0, y los archivos que cambian los parches siguen bajo ella: su código tiene que estar disponible
para quien reciba la app. Por eso el fork es público, y tiene que seguir así mientras circulen versiones de la 0.22.0 a la 0.28.0.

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
- **Lo que faltaba.** De 640 búsquedas medidas en siete archivos, 639 caían bien. La otra era buscar a 100 ms en un MKA con AAC de
  `mkvmerge`: empezaba 185 ms antes y repetía 8 paquetes. Lo arregla el parche 5.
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
  incompleto. Si empieza en silencio, la estimada es mucho más larga que la real: desde la 0.24.0 el motor cuenta los
  frames al abrir (`contar_mp3_ms`) y muestra la de verdad.
- **Prueba.** `mp3_vbr_sin_xing_suena_entero`, con `vbr_sin_xing_fuerte.mp3` y `vbr_sin_xing_silencio.mp3`. Falla sin el parche.
- **Commit en el fork.** [`f76d5fb`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/f76d5fbb5ae54865c41eba315717ed716605f7df).

## 5. Matroska: vaciar la cola al buscar

- **Fallo y efecto.** Si cada bloque lleva varios paquetes, como los que hace `mkvmerge` con AAC, Opus y Vorbis, buscar caía antes o
  después de lo pedido y repetía audio. Era el caso que faltaba de las 640 búsquedas, y pasaba también al volver al inicio.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal** (`a0fded4`): el archivo no ha cambiado desde la 0.6.1.
- **Dónde.** `symphonia-format-mkv/src/demuxer.rs`, `seek_track_by_ts`. Los paquetes del último bloque leído esperan en
  `self.frames`, y al saltar por el índice no se vaciaba.
- **Reproducir.** Con `aac_mkvmerge.mka` (22 KB, tono generado), que ya está en `motor/pruebas/formatos`: buscar a 0 ms entregaba 54 272
  frames, y son 46 080.
- **Qué cambia.** `self.frames.clear();` antes de fijar el grupo nuevo.

  | 81 búsquedas por archivo | Con los parches 1 a 4 | Con el 5 |
  |---|---|---|
  | AAC de `mkvmerge` | 79 bien | 81 bien |
  | WebM con Opus de `mkvmerge` | 17 bien, hasta 2 s antes | 79 bien (las otras 2, con el 6) |
  | Vorbis de `mkvmerge` | 78 bien, hasta 0,9 s antes | 81 bien |
- **Prueba.** `matroska_con_varios_paquetes_por_bloque_no_repite_al_buscar`. Falla sin el parche.
- **Commit en el fork.** [`8ebd8a9`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/8ebd8a9b9b5514914da403c6539613c8f64d8116).

## 6. Matroska: buscar en el bloque que contiene lo pedido

- **Fallo y efecto.** Si los paquetes no dicen cuánto duran, la búsqueda se quedaba con el primer bloque que empieza después: volver al
  inicio de un Opus de `mkvmerge` perdía 160 ms, y el último bloque no se encontraba.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal** (`a0fded4`): el archivo no ha cambiado desde la 0.6.1.
- **Dónde.** `symphonia-format-mkv/src/demuxer.rs`, `seek_track_by_ts_forward`.
- **Reproducir.** Buscar a 0 ms en `opus_mkvmerge.webm` (26 KB, tono generado, en `motor/pruebas/formatos`): caía en 160 ms.
- **Qué cambia.** Un paquete sin duración llega hasta la marca del bloque siguiente; si todavía no se conoce, se lee más. El último
  bloque vale si lo pedido no pasa de la duración del contenedor.
- **Prueba.** `matroska_busca_en_el_bloque_que_contiene_lo_pedido`. Falla sin el parche.
- **Commit en el fork.** [`ae9c5fc`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/ae9c5fc172cb51f3a93f875be7194fba75e0662f).

## 7. MP4: retardo y relleno del codificador

- **Fallo y efecto.** Los codificadores AAC agregan un poco de silencio al principio y al final, y la lista de edición dice cuánto quitar.
  Symphonia la lee y no la usa: entre dos canciones quedaban unos 15 a 40 ms de más.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal** (`a0fded4`): el archivo no ha cambiado desde la 0.6.1.
- **Dónde.** `symphonia-format-isomp4/src/demuxer.rs`, `TrackState::make`, y `atoms/elst.rs`.
- **Reproducir.** `aac_lc.m4a` (1 s, tono generado, en `motor/pruebas/formatos`): daba 46 080 frames, y son 44 100.
- **Qué cambia.** Si la lista solo recorta el principio y el final, sale como `delay` y `padding` de la pista. No recorta nada: lo hace
  el motor, que es quien sabe dónde está cada muestra.
- **Cambio nuestro que va con él.** Cada pista tiene un `origen`, y la posición y la búsqueda se cuentan desde ahí. El motor
  también lee `iTunSMPB`, la etiqueta que usa iTunes para lo mismo.
- **Prueba.** `gapless_exacto_en_aac_de_mp4_y_opus_de_matroska`. Falla sin el parche.
- **Commit en el fork.** [`e3ecfc6`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/e3ecfc6483d2a91e938e4742c41f6d01a6b48c21).

## 8. Matroska: relleno del final

- **Fallo y efecto.** Matroska dice en `DiscardPadding` cuánto sobra al final. Symphonia lo lee y no lo usa: un Opus en WebM o MKA terminaba
  con 13,5 ms de más.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal** (`a0fded4`): el archivo no ha cambiado desde la 0.6.1.
- **Dónde.** `symphonia-format-mkv/src/demuxer.rs`, `next_element` y `next_packet`, y `lacing.rs`.
- **Reproducir.** `opus.mka` (1 s, en `motor/pruebas/formatos`): daba 48 648 frames, y son 48 000.
- **Qué cambia.** El relleno va en `trim_end` del último paquete, en muestras, que es como lo recortan los decodificadores.
- **Prueba.** La misma del parche 7.
- **Commit en el fork.** [`752c7f6`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/752c7f655b480b4e644f0f1745efa16a0f66bcab).

## 9 a 12. Archivos cortados que no abrían

- **Fallo y efecto.** Una descarga a medias en AIFF, CAF, FLAC dentro de Ogg, MKA o WebM no abría, aunque tuviera casi todo el audio.
- **Versiones.** 0.6.0 y 0.6.1, la última. **Sigue en la rama principal** (`a0fded4`): esos archivos no han cambiado desde la 0.6.1.

| # | Contenedor | Archivo y función | Por qué fallaba | Qué cambia |
|---|---|---|---|---|
| 9 | AIFF | `symphonia-format-riff/src/aiff/mod.rs`, `try_new` | Al abrir se saltaba el audio entero para ver qué hay detrás | Si declara más de lo que hay, no busca más |
| 10 | CAF | `symphonia-format-caf/src/chunks.rs`, `AudioData::read` | Lo mismo | Se salta solo lo que hay |
| 11 | FLAC en Ogg | `symphonia-format-ogg/src/physical.rs`, `probe_stream_end` | Busca la última página en los últimos 64 KB, y cortada puede no haber ninguna entera | Mira el doble hacia atrás hasta encontrar una |
| 12 | MKA y WebM | `symphonia-format-mkv/src/ebml.rs`, `next_header`, y `demuxer.rs`, `try_new` | El segmento declara más de lo que hay, y el índice del final no está | El segmento llega hasta el final del archivo; lo que falta se ignora |

- **Reproducir.** Con los archivos de `motor/pruebas/formatos` (tonos y ruido generados, de 270 KB o menos), desde la raíz del repositorio:

  ```bash
  mkdir -p ~/repro
  head -c 150000 motor/pruebas/formatos/aiff16.aiff > ~/repro/corte.aiff
  head -c 100000 motor/pruebas/formatos/pcm16.caf > ~/repro/corte.caf
  head -c 140000 motor/pruebas/formatos/flac.ogg > ~/repro/corte.ogg
  head -c 150000 motor/pruebas/formatos/flac12s.mka > ~/repro/corte.mka
  ```
  ```bash
  REPRO=corte.aiff,corte.caf,corte.ogg,corte.mka cargo test --release --lib pruebas_formatos::repro -- --nocapture
  ```

  Sin los parches, los cuatro dan `NO ABRE`. Con ellos suenan hasta el corte y terminan como `ArchivoIncompleto`.
- **Prueba.** `cortado_suena_hasta_donde_llega_y_avisa`: 12 archivos cortados al 30, 60 y 95 %. Falla sin los parches.
- **Commits en el fork.** AIFF [`5d9ce6b`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/5d9ce6b5a7aa6a92149af99afd43ebbc86d2415e), CAF [`3c1a747`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/3c1a7473af9a0dbfb4c9424f2e83a3cf1e2c523c), FLAC en Ogg [`d1c2c9c`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/d1c2c9c77d4f5350e4e4895a518b155060f8ecb0), MKA y WebM [`c91a3e5`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/c91a3e589e755b1f7b3a5143a42388aa79cfb52e).

## 13. MP4 por fragmentos: retardo del codificador

- **Fallo y efecto.** Un M4A por fragmentos (descargas por partes, DASH) lleva la duración en 0, y el parche 7 solo miraba la lista de
  edición si el retardo era menor que la duración: el retardo del codificador (1024 frames, 23 ms) quedaba al principio.
- **Versiones.** Las del parche 7: es el mismo código.
- **Dónde.** `symphonia-format-isomp4/src/demuxer.rs`, `TrackState::make`.
- **Reproducir.** `fragmentado_con_retardo.m4a` (en `motor/pruebas/formatos`): daba 46 080 frames, 1024 de ellos antes del principio.
- **Qué cambia.** Con la duración en 0, el retardo de la lista sale como `delay`. El relleno no: sin duración no se sabe dónde empieza.
- **Si no lo declara.** Sin lista de edición ni `iTunSMPB` (`fragmentado.m4a`), el motor quita el mínimo de un AAC-LC (`RETARDO_AAC_MINIMO`).
- **Prueba.** `m4a_fragmentado_sin_el_retardo_del_codificador`. Falla sin el parche.
- **Commit en el fork.** [`71ee8f9`](https://github.com/AndrewSkarlet/Symphonia-Nepantla/commit/71ee8f9ae49cee7ca04c2fe1fd78979210fa4e7d).

---

## Rodeos en código propio (Symphonia sin tocar)

Al subir de versión, revisar si todavía hacen falta:

| Fallo o límite de Symphonia 0.6.1 | Rodeo en el motor |
|---|---|
| Buscar puede caer un poco después de lo pedido | `buscar_symphonia` busca antes y recorta |
| Matroska: marcas falsas después de buscar | `marcas_dudosas`: no se vigilan huecos. Con el lector propio quizá ya no haga falta: sin comprobar |
| MP4 y CAF: el lector no sabe volver atrás desde el final del archivo | `reabrir`: se abre otra vez sobre el mismo archivo |
| FLAC recortado: conserva la numeración y la duración del original | `primero` y `origen` |
| El adaptador de Opus quita el retardo del primer paquete que decodifica, aunque sea tras buscar | `sin_retardo_opus`: lo quita el motor |
| Opus: no se aplica la ganancia de la cabecera | `ganancia_opus` |
| Ogg cortado: nada lo dice | `ogg_sin_final` |
| Matroska: varios paquetes por bloque con la misma hora | `marca`: cada uno sigue al anterior |
| MP3 sin Xing: la duración es estimada | `con_tramas_contadas`: se cuentan sus frames al abrir |
| Matroska: la duración va en el contenedor, no en la pista | `duracion_del_contenedor` |
| FLAC: un bloque con CRC malo se descarta sin avisar | `esperado` y `Hueco`: se nota por la marca del siguiente |
| FLAC: ID3v1 o APEv2 al final estropean el último bloque | `Recortado`: el lector termina antes de la etiqueta |
| FLAC y ALAC: no dice el formato de muestra | `formato_por_bits`, `bits_alac` |
| WAV: no entrega el bloque `id3 ` | `replaygain::leer_wav_id3`, `metadatos::id3_wav` |
| No decodifica Opus | `symphonia-adapter-libopus` (dependencia normal, no es un parche) |
| No lee APE, WavPack ni DSD | Lectores propios (`propios.rs`, `dsd.rs`) |

## Al actualizar Symphonia

1. Quitar `[patch.crates-io]`, correr `cargo update -p symphonia` con la versión nueva, y la suite completa del motor.
2. Repasar la tabla de rodeos.
3. Si la versión nueva ya arregla algo de lo que hace Nepantla Codecs, se puede dejar de hacer ahí: la prueba de cada parche lo dice.
