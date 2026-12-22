# Fallos por corregir (encontrados en la revisión de 0.21.0)

**Los 14 están corregidos en la 0.22.0** (ver [Pendientes-0.22.0.md](Pendientes-0.22.0.md)). Las recetas y lo que sale muestran cómo
era antes. Todo se reprodujo con el motor 0.21.0
(commit 1fea4ee) en una PC x86, con archivos hechos por `ffmpeg` o a mano; nada de esto se probó en un
teléfono. Las recetas se corrieron tal como están escritas.

Van de más a menos importante. Las correcciones propuestas son ideas, salvo las de los fallos 2 y 7,
que se probaron en una copia temporal de Symphonia (ver [PARCHES_SYMPHONIA.md](PARCHES_SYMPHONIA.md)).

| # | Fallo | De quién es |
|---|---|---|
| 1 | MP3 VBR sin cabecera Xing: se corta el final, o sale como incompleto | Ambos · corregido (`a2a0b2b`) |
| 2 | MKA/WebM con índice: buscar cae tarde o falla | Symphonia · corregido (`1976ea9`) |
| 3 | MKA/WebM dañado a la mitad: termina ahí sin aviso | Ambos · corregido (`5580a88`) |
| 4 | APE con un bloque dañado: se pierde todo lo que sigue | Nuestro · corregido (`217b743`) |
| 5 | ReplayGain ignorado si las etiquetas pasan de 1 MiB | Nuestro · corregido (`83b9095`) |
| 6 | M4A fragmentado: el motor dice que dura 0 | Ambos (se arregla en el nuestro) · corregido (`f396101`) |
| 7 | WAV ADPCM: después de buscar no hay audio | Symphonia · corregido (`e0276e3`) |
| 8 | Opus: no se aplica la ganancia de su cabecera | Nuestro · corregido (`b47e962`) |
| 9 | Ogg con una página dañada: lo que sigue suena adelantado | Nuestro · corregido (`dd4ab5c`) |
| 10 | Archivos cortados que no abren, o que no avisan | Ambos · corregido (`374cf45`) |
| 11 | Gapless no exacto en AAC (M4A) y Opus (WebM/MKA) | Ambos · corregido (`4533803`) |
| 12 | FLAC y Ogg recortados sin recodificar: buscar cae en otro sitio | Nuestro · corregido (`4c0a392`) |
| 13 | WAV y APE cortados: el informe dice mal dónde acaban los datos | Nuestro · corregido (`2c3995f`) |
| 14 | Cuatro detalles menores | Nuestro · corregidos (`d53a7fd`, `cc5515e`, `0c7ecb4`, `505839d`) |

## Preparación (una sola vez)

Hace falta `ffmpeg` (con libmp3lame, libvorbis y libopus) y `python3`. Todo se crea en `~/repro`, fuera
del repositorio: **los archivos generados y la prueba temporal no se suben**.

```bash
mkdir -p ~/repro && cd ~/repro
# Ruido de 20 s: cada trozo es distinto, así que se nota si una búsqueda cae en otro sitio
ffmpeg -y -v error -bitexact -f lavfi -i anoisesrc=r=44100:d=20:a=0.1:seed=3 -ac 2 -c:a flac r.flac
# danar ENTRADA SALIDA: cambia 200 bytes a la mitad · cortar ENTRADA SALIDA: deja el 60 %
cat > ayuda.py <<'PY'
import sys
orden, entrada, salida = sys.argv[1:4]
b = bytearray(open(entrada, 'rb').read())
if orden == 'danar':
    m = len(b) // 2
    for i in range(m, m + 200): b[i] ^= 0x5a
else:
    b = b[:len(b) * 6 // 10]
open(salida, 'wb').write(b)
PY
```

Pegar esto al final de `motor/src/pruebas_formatos.rs`, y quitarlo al terminar:

```rust
/// TEMPORAL (docs/Fallos-por-corregir-0.21.0.md): REPRO = archivos separados por comas, en ~/repro;
/// BUSCAR = milisegundos separados por comas; TRAS = ms que suenan antes de buscar; FALLA = byte
/// desde el que el almacenamiento da error
#[test]
fn repro() {
    struct Falla(std::io::Cursor<Vec<u8>>, u64);
    impl std::io::Read for Falla {
        fn read(&mut self, b: &mut [u8]) -> std::io::Result<usize> {
            if self.0.position() >= self.1 { return Err(std::io::Error::other("almacenamiento perdido")); }
            let n = b.len().min((self.1 - self.0.position()) as usize);
            self.0.read(&mut b[..n])
        }
    }
    impl std::io::Seek for Falla {
        fn seek(&mut self, p: std::io::SeekFrom) -> std::io::Result<u64> { self.0.seek(p) }
    }
    impl symphonia::core::io::MediaSource for Falla {
        fn is_seekable(&self) -> bool { true }
        fn byte_len(&self) -> Option<u64> { Some(self.0.get_ref().len() as u64) }
    }
    let var = |n: &str| std::env::var(n).unwrap_or_default();
    let falla = var("FALLA").parse().unwrap_or(u64::MAX);
    for nombre in var("REPRO").split(',') {
        let ruta = format!("{}/repro/{nombre}", var("HOME"));
        let datos = std::fs::read(&ruta).unwrap_or_else(|e| panic!("{ruta}: {e}"));
        let abre = || decodificador::abrir(Box::new(Falla(std::io::Cursor::new(datos.clone()), falla)), nombre.rsplit('.').next().unwrap());
        let mut a = match abre() {
            Ok(a) => a,
            Err(e) => { eprintln!("{nombre}: NO ABRE · {} · {}", e.codigo, e.mensaje); continue }
        };
        let hz = a.info.frecuencia.unwrap() as u64;
        let c = correr(&mut a, SIN_BUSQUEDA);
        let pico = c.salida.iter().fold(0f64, |m, x| m.max(x.abs()));
        let avisos: Vec<_> = c.avisos.iter().filter(|(k, _)| *k != "FORMATO_DECODIFICADO").map(|(k, t)| format!("{k}: {t}")).collect();
        eprintln!("{nombre}: declara {:?} frames ({:?} ms) · entrega {} · posición {} · {:?} · pico {pico:.3} · RG {:?} dB, pico {:?} · {avisos:?}",
            a.info.duracion_frames, a.info.duracion_ms, c.frames(), c.posicion, c.fin, a.replaygain.pista_db, a.replaygain.pista_pico);
        for ms in var("BUSCAR").split(',').filter_map(|x| x.parse::<u64>().ok()) {
            let mut b = abre().unwrap();
            let Ok(tras) = var("TRAS").parse::<u64>() else {
                // Dónde cae de verdad: lo que falta hasta el final
                let d = correr(&mut b, ms);
                eprintln!("  buscar {ms} ms → dice {:?} ms, cae en {} ms · entrega {} · {:?}{}", d.ms,
                    (c.frames() as i64 - d.frames() as i64) * 1000 / hz as i64, d.frames(), d.fin,
                    d.avisos_de("BUSQUEDA_FALLIDA").first().map(|t| format!(" · {t}")).unwrap_or_default());
                continue;
            };
            let (m, parar, buscar) = (Metricas::nuevas(), AtomicBool::new(false), AtomicU64::new(SIN_BUSQUEDA));
            let mut oidos = 0;
            decodificador::decodificar(&mut b, &m, &parar, &buscar, |e| match e {
                Entrega::Audio(x, canales) => {
                    let antes = oidos * 1000 / hz;
                    oidos += (x.len() / canales) as u64;
                    if antes < tras && oidos * 1000 / hz >= tras {
                        std::thread::sleep(std::time::Duration::from_millis(500)); // el adelanto se llena
                        buscar.store(ms, std::sync::atomic::Ordering::Relaxed);
                    }
                    true
                }
                Entrega::Busqueda { ms: r } => { eprintln!("  suenan {tras} ms y se busca {ms} ms → sigue en {r} ms"); false }
                _ => true,
            }, |k, _, t| if k == "BUSQUEDA_FALLIDA" { eprintln!("  {k}: {t}") });
        }
    }
}
```

Cada receta se corre dentro de `motor/`. La primera vez compila (minuto y medio, más o menos).

## 1. MP3 VBR sin cabecera Xing: se corta el final

Si la canción empieza más fuerte que el resto, se pierde el final. Si empieza en silencio pasa lo contrario:
la duración sale de más y la canción termina como `ARCHIVO_INCOMPLETO` sin estarlo.

```bash
cd ~/repro
# Empieza con ruido fuerte: Symphonia calcula una canción más corta
ffmpeg -y -v error -bitexact -f lavfi -i anoisesrc=d=1:a=0.8:r=44100:seed=5 -i r.flac -filter_complex "[0]aformat=channel_layouts=stereo[a];[a][1]concat=n=2:v=0:a=1" -c:a libmp3lame -q:a 2 -write_xing 0 fuerte.mp3
# Empieza en silencio: calcula una mucho más larga
ffmpeg -y -v error -bitexact -f lavfi -i anullsrc=r=44100:cl=stereo:d=2 -i r.flac -filter_complex "[0][1]concat=n=2:v=0:a=1" -c:a libmp3lame -q:a 2 -write_xing 0 quieto.mp3
```
```bash
REPRO=fuerte.mp3,quieto.mp3 cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
fuerte.mp3: declara Some(847872) … entrega 847872 … FinNormal
quieto.mp3: declara Some(3037824) (68884 ms) … entrega 972288 … ArchivoIncompleto
```

**Causa:** sin Xing ni VBRI, `estimate_num_mpeg_frames` (`symphonia-bundle-mp3`, `demuxer.rs`) calcula la
duración con el tamaño medio de los primeros 17 frames como mucho, y `next_packet` recorta el audio a esa duración.
`fuerte.mp3` dura 21 s (926 100 frames sin contar el relleno del codificador): se pierden unos 1,8 s.
La misma cuenta usa todo el tamaño del archivo: un MP3 CBR con una portada en APEv2 al final también
declara de más.

**Idea:** no recortar cuando la duración es estimada, y no usarla para decidir `ARCHIVO_INCOMPLETO`. Para la
duración que se muestra, contar los frames de todo el archivo o usar la de Android.

## 2. MKA/WebM con índice: buscar cae tarde o falla

Pasa en el tramo anterior a cada grupo del archivo (con `ffmpeg`, uno cada 5 s) y al final. El audio cae hasta 0,5 s
más adelante de lo que dice la barra.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c copy r.mka
```
```bash
REPRO=r.mka BUSCAR=5000,9300,9500,9700,14300,14500,19100,19300,19700 cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
buscar 5000 ms  → dice 5000 ms,  cae en 4999 ms
buscar 9300 ms  → dice 9300 ms,  cae en 9822 ms
buscar 14300 ms → dice 14300 ms, cae en 14733 ms
buscar 19100 ms → dice 19100 ms, cae en 19644 ms
buscar 19700 ms → dice 0 ms, cae en 0 ms · No se pudo buscar 19700 ms: … out-of-range
```

**Causa:** `seek_track_by_ts` (`symphonia-format-mkv`, `demuxer.rs`) divide el tiempo del índice entre 1 000 000
como si fueran nanosegundos, pero `ffmpeg` lo escribe en milisegundos: 4985 queda en 0 y los bloques de ese grupo se
marcan desde 0. De 99 búsquedas repartidas por la canción, 8 cayeron mal y 1 falló. Por esto mismo el motor no
vigila huecos después de buscar en Matroska (`marcas_dudosas`).

**Con archivos de `mkvmerge` es mucho peor:** fallan 77 de 80 búsquedas (medido el 22 de diciembre).

**Idea:** el parche 2 de [PARCHES_SYMPHONIA.md](PARCHES_SYMPHONIA.md). Con él, todas las búsquedas de la receta
caen en su sitio (a 1 ms o menos). Después se puede quitar `marcas_dudosas`.

## 3. MKA/WebM dañado a la mitad: termina ahí sin aviso

La canción se acaba en el daño y se reporta como un final normal.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c:a libopus o.webm
python3 ayuda.py danar o.webm odan.webm
```
```bash
REPRO=o.webm,odan.webm cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
o.webm:    entrega 960648 … FinNormal
odan.webm: entrega 478728 … FinNormal · []
```

**Causa:** Symphonia pierde la estructura del archivo y devuelve el final normal (`Ok(None)`). El motor, en ese
caso (`decodificar_en_linea`), solo compara con la duración de la pista, que Matroska no trae; la del
contenedor (`duracion_del_contenedor`, aquí 20 008 ms) solo la mira cuando el final es inesperado. ffmpeg
recupera 720 000 frames del mismo archivo.

**Idea:** usar también la duración del contenedor en el final normal: así saldría como `ARCHIVO_INCOMPLETO`.
Recuperar lo que hay después del daño exige buscar el grupo siguiente, y es más trabajo.

## 4. APE con un bloque dañado: se pierde todo lo que sigue

Un bloque de APE dura varios segundos; dañado uno, no suena ninguno de los siguientes. Si es el primero, la pista
falla con `ERROR_DECODIFICADOR`.

```bash
python3 - ~/repro pruebas/formatos/ape16.ape <<'PY'
# No hay codificador de APE en ffmpeg: se repite 4 veces el único bloque de ape16.ape (4 bloques de 1 s)
import struct, sys
dir, origen = sys.argv[1:]
b = open(origen, 'rb').read()
desc, cab, indice, wav, audio = struct.unpack_from('<5I', b, 8)
ini = desc + cab + indice + wav
bloque = b[ini:ini + audio]
bloque += b'\0' * (-len(bloque) % 4)
total = desc + cab + 16 + wav
d = bytearray(b[:desc + cab])
struct.pack_into('<I', d, 16, 16)                       # 4 entradas de índice
struct.pack_into('<I', d, 24, 4 * len(bloque))
muestras, = struct.unpack_from('<I', d, desc + 8)
struct.pack_into('<3I', d, desc + 4, muestras, muestras, 4)
fin = b[ini + audio:]
sano = bytes(d) + struct.pack('<4I', *(total + i * len(bloque) for i in range(4))) + b[desc + cab + indice:ini] + bloque * 4 + fin
open(dir + '/cuatro.ape', 'wb').write(sano)
malo = bytearray(sano)
for i in range(200): malo[total + len(bloque) + 5000 + i] ^= 0x5a   # el segundo bloque
open(dir + '/cuatrodan.ape', 'wb').write(malo)
PY
```
```bash
REPRO=cuatro.ape,cuatrodan.ape cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
cuatro.ape:    entrega 176400 … FinNormal
cuatrodan.ape: entrega 44100 … ArchivoIncompleto { esperados: 176400, obtenidos: 44100 }
```

**Causa:** `decodificar_propio` toma cualquier bloque ilegible como un archivo cortado y termina.

**Idea:** cada bloque de APE se decodifica por separado (`decode_frame`): poner en silencio lo que dura el
dañado, avisar `PAQUETE_DANADO` y seguir con el siguiente. Terminar solo si el dañado es el último o si el archivo
de verdad se acabó.

## 5. ReplayGain ignorado si las etiquetas pasan de 1 MiB

Con una portada grande, el volumen no se ajusta y la app analiza la canción como si no trajera ReplayGain. Afecta a
APE, WavPack, WAV, DSF y DFF. Se midió en APE, WAV y DSF; WavPack y DFF usan el mismo código.

```bash
python3 - ~/repro pruebas/formatos <<'PY'
import struct, sys
dir, formatos = sys.argv[1:]
portada = b'\xff\xd8' + b'\x11' * 1300000
def item(clave, valor, tipo=0): return struct.pack('<II', len(valor), tipo) + clave + b'\0' + valor
def apev2(items):
    d = b''.join(items)
    return d + b'APETAGEX' + struct.pack('<4I', 2000, len(d) + 32, len(items), 0) + b'\0' * 8
def ss(n): return bytes([(n >> 21) & 127, (n >> 14) & 127, (n >> 7) & 127, n & 127])
def id3(con_portada):
    t = b'\x03REPLAYGAIN_TRACK_GAIN\0-6.20 dB'
    f = b'TXXX' + ss(len(t)) + b'\0\0' + t
    if con_portada:
        a = b'\0image/jpeg\0\x03\0' + portada
        f += b'APIC' + ss(len(a)) + b'\0\0' + a
    return b'ID3\x04\0\0' + ss(len(f)) + f
rg = item(b'REPLAYGAIN_TRACK_GAIN', b'-6.20 dB')
ape = open(formatos + '/ape16.ape', 'rb').read()
wav = open(formatos + '/fuente16.wav', 'rb').read()
for nombre, grande in (('chica', False), ('grande', True)):
    items = [rg] + ([item(b'Cover Art (Front)', b'c.jpg\0' + portada, 2)] if grande else [])
    open(f'{dir}/rg_{nombre}.ape', 'wb').write(ape + apev2(items))
    d = id3(grande); d += b'\0' * (len(d) & 1)
    trozo = b'id3 ' + struct.pack('<I', len(d)) + d
    open(f'{dir}/rg_{nombre}.wav', 'wb').write(b'RIFF' + struct.pack('<I', len(wav) - 8 + len(trozo)) + wav[8:] + trozo)
PY
```
```bash
REPRO=rg_chica.ape,rg_grande.ape,rg_chica.wav,rg_grande.wav cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
rg_chica.ape:  RG Some(-6.2) dB
rg_grande.ape: RG None dB
rg_chica.wav:  RG Some(-6.2) dB
rg_grande.wav: RG None dB
```

**Causa:** `replaygain.rs` descarta la etiqueta entera si mide más de `1 << 20` bytes, en `leer_apev2`,
`leer_id3_en` y `leer_wav_id3`.

**Idea:** recorrer la etiqueta saltando la portada sin copiarla, o subir el tope a 32 MiB, como el lector de
APEv2 de `metadatos.rs`.

## 6. M4A fragmentado: el motor dice que dura 0

Es el formato típico de las descargas por partes (DASH). El audio suena entero.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c:a aac -movflags frag_keyframe+empty_moov -frag_duration 1000000 frag.m4a
```
```bash
REPRO=frag.m4a cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
frag.m4a: declara Some(0) frames (Some(0) ms) · entrega 883712 … FinNormal
```

**Causa:** estos archivos llevan la duración en cero y Symphonia la pasa tal cual. La app la toma como buena
(`ReproductorNepantla.kt`, `revisarMotor`: `it.duracionMs = dur`) y cambia por 0 la que ya tenía de Android.
**Lo de la app se vio en el código; falta confirmarlo en el teléfono.**

**Idea:** en el motor, tratar 0 como «no se sabe» (`None`); en la app, no cambiar la duración por 0.

## 7. WAV ADPCM: después de buscar no hay audio

La pista queda sin sonido y termina como `ARCHIVO_INCOMPLETO`. Sin buscar suena bien.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c:a adpcm_ima_wav ima.wav
ffmpeg -y -v error -bitexact -i r.flac -c:a adpcm_ms ms.wav
```
```bash
REPRO=ima.wav,ms.wav BUSCAR=5000,15000 cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
ima.wav: entrega 882756 … FinNormal
buscar 5000 ms → dice 5000 ms … entrega 0 · ArchivoIncompleto
(ms.wav: lo mismo)
```

**Causa:** `seek` (`symphonia-format-riff`, `wave/mod.rs`) multiplica los frames por el tamaño del bloque, pero
en ADPCM un bloque lleva muchos frames: apunta mucho más allá del final.

**Idea:** el cambio de una línea de [PARCHES_SYMPHONIA.md](PARCHES_SYMPHONIA.md). Con él, las cuatro búsquedas de
la receta caen en su sitio.

## 8. Opus: no se aplica la ganancia de su cabecera

La cabecera de Opus puede traer una ganancia que el reproductor debe aplicar siempre, aparte de ReplayGain. El motor
no la aplica y la canción suena a otro volumen.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c:a libopus o.opus
python3 - <<'PY'
# La misma canción con −12 dB en «output gain» de OpusHead (y el CRC de la página rehecho)
import struct
def crc(d):
    r = 0
    for x in d:
        r ^= x << 24
        for _ in range(8): r = ((r << 1) ^ 0x04c11db7) & 0xffffffff if r & 0x80000000 else (r << 1) & 0xffffffff
    return r
o = bytearray(open('o.opus', 'rb').read())
struct.pack_into('<h', o, o.find(b'OpusHead') + 16, -12 * 256)
o[22:26] = b'\0' * 4
o[22:26] = struct.pack('<I', crc(o[:28 + o[27]]))
open('ganancia.opus', 'wb').write(o)
PY
# Lo correcto: ffmpeg sí la aplica (12 dB menos en el segundo)
for f in o ganancia; do ffmpeg -hide_banner -i $f.opus -af volumedetect -f null - 2>&1 | grep max_volume; done
```
```bash
REPRO=o.opus,ganancia.opus cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
ffmpeg: o.opus −15.2 dB · ganancia.opus −27.2 dB
motor:  o.opus pico 0.173 · ganancia.opus pico 0.173
```

**Causa:** ni Symphonia ni `symphonia-adapter-libopus` usan ese campo (`output gain` de `OpusHead`). Las
etiquetas `R128_*` se calculan contando con él, así que ReplayGain también queda corrido.

**Idea:** leer el campo de los datos del códec al abrir y multiplicar las muestras por esa ganancia.

## 9. Ogg con una página dañada: lo que sigue suena adelantado

Se pierden 1 o 2 s de audio (sale el aviso) y no se rellenan con silencio. Hace falta `o.opus`, del fallo 8.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c:a libvorbis v.ogg
python3 ayuda.py danar v.ogg vdan.ogg
python3 ayuda.py danar o.opus odan.opus
```
```bash
REPRO=v.ogg,vdan.ogg,odan.opus cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
vdan.ogg:  entrega 836944 de 882000 · «Datos dañados en 10209 ms: se perdieron 1022 ms»
odan.opus: entrega 864000 de 960000 · «Datos dañados en 9993 ms: se perdieron 2000 ms»
```

**Causa:** en 0.21.0 el hueco se rellena solo en los formatos sin pérdida (`rellenar = !con_perdida` en
`decodificar_en_linea`). En los demás solo se suma a la posición del decodificador, y la que muestra la app
sale de lo que sonó: debería quedar atrás. Esto último se vio en el código.

**Idea:** rellenar también en los códecs con pérdida, después de comprobar que la tolerancia no inventa huecos
en archivos sanos.

## 10. Archivos cortados que no abren, o que no avisan

Una descarga a medias en MKA, AIFF, CAF o FLAC dentro de Ogg no suena nada, aunque tenga más de la mitad del audio.
En Vorbis y Opus dentro de Ogg suena, pero sin decir que está incompleta.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c:a pcm_s16be p.aiff
ffmpeg -y -v error -bitexact -i r.flac -c:a pcm_s16le p.caf
ffmpeg -y -v error -bitexact -i r.flac -c:a flac r.ogg
for f in r.mka p.aiff p.caf r.ogg v.ogg o.opus; do python3 ayuda.py cortar $f corte_$f; done
```
```bash
REPRO=corte_r.mka,corte_p.aiff,corte_p.caf,corte_r.ogg,corte_v.ogg,corte_o.opus cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
corte_r.mka:  NO ABRE · FORMATO_NO_RECONOCIDO · … mkv: missing segment element
corte_p.aiff: NO ABRE · ARCHIVO_CORRUPTO · … unexpected end of file
corte_p.caf:  NO ABRE · ARCHIVO_CORRUPTO · … unexpected end of file
corte_r.ogg:  NO ABRE · ARCHIVO_CORRUPTO · … unexpected end of file
corte_v.ogg:  declara None … entrega 495296 … FinNormal
corte_o.opus: declara None … entrega 527688 … FinNormal
```

**Causa:** al abrir, Symphonia recorre el archivo entero y falla si un bloque declara más de lo que hay (visto en
AIFF; en los demás solo se conoce el mensaje). En Ogg la duración sale de la última página, que ya no está: no hay con qué
comparar.

**Idea:** para AIFF y CAF, dar a Symphonia un lector que corrija los tamaños declarados, como se hizo con DFF. En Ogg, si
la última página no lleva la marca de fin, avisar que está incompleto. MKA es lo más difícil.

## 11. Gapless no exacto en AAC (M4A) y Opus (WebM/MKA)

Queda un trocito de más entre dos canciones: 688 frames (15,6 ms) en AAC y 648 (13,5 ms) en Opus. En Ogg Opus sale
exacto. Hace falta `o.webm` (fallo 3) y `o.opus` (fallo 8).

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c:a aac a.m4a
```
```bash
REPRO=r.flac,a.m4a,o.opus,o.webm cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
r.flac: declara Some(882000) … entrega 882000
a.m4a:  declara Some(883024) … entrega 883712
o.opus: declara Some(960312) … entrega 960000
o.webm: declara None … entrega 960648
```

**Causa:** Symphonia no aplica la lista de edición de MP4 (lo dice su código: «edits are not currently
supported»), que es donde `ffmpeg` pone el retardo del codificador. En WebM el motor no recibe ni el retardo ni el relleno.

**Idea:** leer en el motor la lista de edición o `iTunSMPB` (MP4) y `CodecDelay` / `DiscardPadding` (Matroska), y
recortar con `recortar_inicio`.

## 12. FLAC y Ogg recortados sin recodificar: buscar cae en otro sitio

Pasa con archivos partidos con `-c copy` o con editores que no recodifican. En FLAC la búsqueda cae varios segundos
antes y la duración declarada es la del original.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -ss 7.3 -c copy recorte.flac
ffmpeg -y -v error -bitexact -ss 7.3 -i v.ogg -c copy recorte.ogg
```
```bash
REPRO=recorte.flac,recorte.ogg BUSCAR=1000,5000,9000 cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
recorte.flac: declara Some(882000) … entrega 559440
buscar 5000 ms → dice 5000 ms, cae en 0 ms
buscar 9000 ms → dice 9000 ms, cae en 1685 ms
recorte.ogg: declara Some(560070) … entrega 565904
buscar 5000 ms → dice 5000 ms, cae en 5132 ms
```

**Causa:** los bloques conservan la numeración del original y la búsqueda la toma como si empezara en 0.

**Idea:** guardar al abrir la marca del primer bloque y restarla, o sumarla al buscar.

## 13. WAV y APE cortados: el informe dice mal dónde acaban los datos

Al buscar más allá del corte, `obtenidos` es la posición pedida y no hasta donde hay audio. En DSD se corrigió en
0.21.0. Hace falta `cuatro.ape`, del fallo 4.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -c:a pcm_s16le p.wav
python3 ayuda.py cortar p.wav corte_p.wav
python3 ayuda.py cortar cuatro.ape corte_cuatro.ape
```
```bash
REPRO=corte_p.wav BUSCAR=15000 cargo test --release --lib pruebas_formatos::repro -- --nocapture
REPRO=corte_cuatro.ape BUSCAR=3500 cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale:**

```text
corte_p.wav: obtenidos: 529192
buscar 15000 ms → … obtenidos: 661500
corte_cuatro.ape: obtenidos: 88200
buscar 3500 ms → … obtenidos: 154350
```

**Causa:** la búsqueda no comprueba si en ese punto hay datos, y la posición pedida queda como la alcanzada.

**Idea:** si después de buscar no llega ni un frame, contar hasta donde hay datos. En los lectores propios,
con `FuentePropia::fin_real`, como en DSD.

## 14. Detalles menores

Los cuatro comparten receta. Hace falta `r.mka`, del fallo 2.

```bash
cd ~/repro
ffmpeg -y -v error -bitexact -i r.flac -metadata REPLAYGAIN_TRACK_GAIN="-6,20 dB" -metadata REPLAYGAIN_TRACK_PEAK="0,98" -c copy coma.flac
python3 - <<'PY'
# DSF de 5 s de silencio DSD64 estéreo
import struct
bloques = 2822400 * 5 // 8 // 4096
datos = b'\x69' * (bloques * 2 * 4096)
fmt = b'fmt ' + struct.pack('<QIIIIIIQII', 52, 1, 0, 2, 2, 2822400, 1, bloques * 4096 * 8, 4096, 0)
open('silencio.dsf', 'wb').write(b'DSD ' + struct.pack('<QQQ', 28, 92 + len(datos), 0) + fmt + b'data' + struct.pack('<Q', 12 + len(datos)) + datos)
PY
```
```bash
REPRO=r.mka,coma.flac cargo test --release --lib pruebas_formatos::repro -- --nocapture
REPRO=r.mka TRAS=5000 BUSCAR=19700 cargo test --release --lib pruebas_formatos::repro -- --nocapture
REPRO=silencio.dsf FALLA=1500000 cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

**Sale, y por qué:**

- **a) El motor no da la duración de los MKA/WebM** (`r.mka: declara None`). Matroska la trae en el
  contenedor y no en la pista; el motor solo publica la de la pista. Idea: usar `duracion_del_contenedor`.
- **b) El pico de ReplayGain con coma decimal se ignora** (`coma.flac: RG Some(-6.2) dB, pico None`). En
  0.21.0 se corrigió la ganancia (`texto_a_db`) y no el pico (`texto_a_pico`, `replaygain.rs`). Sin el pico,
  la ganancia no se limita con él.
- **c) Tras una búsqueda fallida la canción se adelanta** (`suenan 5000 ms y se busca 19700 ms → sigue en 7105 ms`).
  Sigue donde iba el decodificador, que va unos 2 s por delante, y en el teléfono se suma lo que haya en el
  búfer de salida (1 s como mucho, según el código). Idea: volver a la posición que se oye.
- **d) En DSD, perder el almacenamiento a media canción sale como `ArchivoIncompleto`** y no como error de
  lectura (`PAQUETE_DANADO: Bloque ilegible: almacenamiento perdido`). `FuentePropia::siguiente` devuelve
  un texto y pierde el tipo de error. Pasa igual en APE por el mismo camino (visto en el código). Está anotado
  en `CONTRATO_INTERFAZ.md` como comportamiento conocido.

## Al terminar

Quitar la prueba `repro` de `motor/src/pruebas_formatos.rs` y borrar `~/repro`. Al corregir un fallo, agregar
su prueba definitiva y quitarlo de esta lista.
