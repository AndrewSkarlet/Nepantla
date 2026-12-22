# Pendientes de la 0.22.0

Nada de esto está corregido. Los dos primeros salieron al probar la 0.21.0 (commit 3c85ee7) en un Motorola
edge 60 fusion con Android 17. **Ninguno es nuevo de la 0.21.0**: en `main` (6d8a37d, motor 0.20.0) los mismos
archivos de prueba dan el mismo resultado.

## 1. MKA y WebM sin duración: el WebM queda sin barra ni búsqueda

**Lo que pasa.** El WebM con Opus suena, pero sin tiempo, sin barra que avance y sin poder buscar. El MKA con
FLAC sí marca tiempo y busca bien. En los dos, el motor informa `duracion_ms` vacío.

**Causa.** El motor toma la duración de la pista, y Matroska solo la trae en el contenedor. Falta en los dos
sitios donde se publica:

| Dónde | Para qué la usa la app |
|---|---|
| `decodificador::abrir` (`InfoOrigen.duracion_ms`) | La canción que suena (`revisarMotor`) |
| `metadatos::de_symphonia` (`Metadatos.duracion_ms`) | La biblioteca propia (`BibliotecaPropia.kt`) |

**Por qué el MKA sí funciona.** En ese teléfono, Android tenía el MKA en su biblioteca (MediaStore) y la app usó esa
duración. El WebM no estaba ahí: entró por la biblioteca propia, que depende solo del motor. Sin duración, la app
guarda 0; el tiempo y el punto de la barra se calculan con ella, así que se quedan en 0:00.

**Qué hacer.**

1. Publicar `duracion_del_contenedor` (ya existe en `decodificador.rs`) cuando la pista no traiga duración, en
   los dos sitios de la tabla. Es redondeada, al milisegundo en los archivos de `ffmpeg`: sirve para mostrar y buscar, no
   para decidir si el archivo está incompleto con el margen de siempre. Conviene dejar `duracion_frames` vacío.
2. **Renovar la caché de la biblioteca propia** (`nepantla_archivos.db`, tabla `archivos`). Guarda lo que leyó
   el motor y solo lo vuelve a leer si el archivo cambia: sin esto, un WebM ya escaneado seguiría sin duración
   en la biblioteca aunque el motor la dé.
3. Decidir qué muestra la app cuando de verdad no hay duración (un WebM o MKA escrito de corrido, sin índice): al
   menos el tiempo transcurrido.

**Cómo reproducir.** En el teléfono: poner un `.webm` con Opus en una carpeta agregada a la app y reproducirlo. En la
PC, con `r.mka` y `o.webm` de [Fallos-por-corregir-0.21.0.md](Fallos-por-corregir-0.21.0.md) (preparación y
fallos 2 y 3):

```bash
REPRO=r.mka,o.webm cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

Los dos salen con `declara None frames (None ms)`. Con el arreglo deben dar unos 20 000 ms.

**Al terminar:** quitar el detalle 14 a) de la lista de la 0.21.0, que es este mismo fallo.

## 2. Un MKA sale como «contenedor desconocido»

**Lo que pasa.** El informe dice `contenedor desconocido · flac` y `contenedor` queda vacío. El audio no se afecta.

**Causa.** El motor no mira el contenedor: pone la extensión que le manda la app en mayúsculas
(`InfoOrigen.contenedor`). Con un archivo de MediaStore la app la saca del tipo MIME, `extensionDe`
(`MotorNepantla.kt`) no conoce el de Matroska, y la dirección (`content://…/22117`) no lleva extensión: manda un
texto vacío. El WebM salió bien (`WEBM`) porque su dirección sí terminaba en `.webm`.

**Qué hacer.**

1. En el motor, si no hay extensión, usar el contenedor que Symphonia reconoció (`format_info()`). Para
   Matroska da `matroska`, sin distinguir MKA de WebM.
2. En la app, agregar a `extensionDe` los tipos de Matroska y WebM. Hay que confirmar en el teléfono cuál da
   Android para un `.mka`; el informe no lo trae.

**Cómo reproducir.** En el teléfono: reproducir un `.mka` que Android tenga en su biblioteca y exportar el
informe. En la PC: `decodificador::abrir` con cualquier `.mka` y la extensión `""` deja `contenedor` en `None`.

## Lo demás

Los 14 fallos de [Fallos-por-corregir-0.21.0.md](Fallos-por-corregir-0.21.0.md) siguen abiertos. Falta decidir
cuáles entran en la 0.22.0.
