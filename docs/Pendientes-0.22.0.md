# Pendientes de la 0.22.0

Nada de esto está corregido. Los puntos 1 a 3 salieron al probar la 0.21.0 (commit 3c85ee7) en un Motorola
edge 60 fusion con Android 17. **Ninguno de los tres es nuevo de la 0.21.0**: en `main` (6d8a37d, motor 0.20.0) pasan
igual.

## Urgente: la 0.21.0 mete silencios en los MKA de mkvmerge

**Es una regresión de la 0.21.0, ya en `main`** (commit 0b1d83b, punto 4: vigilar bloques dañados). Conviene
corregirla antes que nada.

**Lo que pasa.** En un MKA sano con FLAC hecho por `mkvmerge` (MKVToolNix), el motor cree que faltan datos y mete una
muestra de silencio cada medio segundo, más o menos: 51 en 20 s, con 40 avisos `PAQUETE_DANADO`. El audio deja de ser idéntico al
original. Con Opus y Vorbis de `mkvmerge` el audio no cambia, pero salen más de 100 avisos falsos y la posición del
decodificador acaba al doble. Los MKA de `ffmpeg` no se afectan.

| 20 s de prueba | 0.20.0 | 0.21.0 |
|---|---|---|
| MKA con FLAC de `mkvmerge` | idéntico al FLAC, sin avisos | 882 051 frames en vez de 882 000 |
| WebM con Opus de `mkvmerge` | sin avisos | 143 avisos, posición 1 920 648 en vez de 960 648 |

**Causa.** Dos cosas en `decodificar_en_linea`. `mkvmerge` guarda el tiempo en una escala de una muestra más o menos y
redondea: `tolerancia_hueco` da 0 con esa escala y cuenta el redondeo como hueco. Y con varios paquetes por bloque,
Symphonia les pone a todos la misma hora y duración 0, así que cada bloque parece saltar.

**Qué hacer.** Tolerar el redondeo siempre que la base de tiempo no sea exactamente la frecuencia de la pista, y
no vigilar huecos cuando los paquetes no dicen cuánto duran. Prueba: MKA de `mkvmerge` idéntico a su FLAC, sin avisos.

**Cómo reproducir.** Con `r.flac` y la prueba `repro` de la lista de la 0.21.0, y `mkvtoolnix` instalado:

```bash
cd ~/repro
mkvmerge -q -o mm.mka r.flac
```
```bash
REPRO=mm.mka cargo test --release --lib pruebas_formatos::repro -- --nocapture
```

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

## 3. «Anterior» se atora con una pista dañada

**Lo que pasa.** Si la canción anterior está dañada, la app la salta hacia adelante y regresa a la misma de la que se
venía: no se puede pasar de ahí hacia atrás, salvo tocando dos veces muy rápido. En el informe del Motorola pasa
dos veces: de la pista 4 a la 3 (un DFF dañado a propósito) y de vuelta a la 4. El código es el mismo en `main`.

**Causa.** Tras un error, `decidirTrasError` (`ReproductorNepantla.kt`, `SALTO_DE_PISTA`) siempre busca con
`siguienteSinFallar`. No sabe si a la pista dañada se llegó yendo hacia adelante o hacia atrás.

**Qué debe hacer.**

| Caso | Resultado |
|---|---|
| La anterior está dañada | Sigue hacia atrás hasta la primera que se pueda reproducir |
| Hay varias dañadas seguidas | Las pasa todas, también hacia atrás |
| **La dañada es la primera de la cola** (o lo están todas las de atrás) | Ya no hay más atrás: vuelve una sola vez hacia adelante, a la primera que sirva (normalmente, de donde se venía), y se queda ahí |
| «Repetir todo» y la dañada es la primera | Hacia atrás sigue la última de la cola, sin pasar dos veces por la misma |
| «Repetir una» | Igual que sin repetir. Hoy, si la pista falla, la cola se detiene |
| Todas están dañadas | La cola se detiene, como hoy (`COLA_DETENIDA`) |
| «Siguiente», o el final de una canción | Sin cambios: hacia adelante |

**Que no quede en bucle.** Cada pista se intenta una vez por orden de la persona (`fallidas` ya las recuerda; falta
usarlo también hacia atrás), y el sentido cambia como mucho una vez: de atrás hacia adelante, nunca al revés.
Hacia atrás hay que seguir el mismo orden que usa la cola (`getPreviousWindowIndex`), para que el aleatorio
funcione igual.

**Cómo reproducir.** En el teléfono, con cualquier archivo que la app rechace al abrir (por ejemplo, `corte_p.aiff` de la
lista de la 0.21.0, fallo 10):

1. Cola «buena A · dañada · buena B». Reproducir B y tocar «anterior»: hoy vuelve a B; debe sonar A.
2. Cola «dañada · buena B». Reproducir B y tocar «anterior»: debe volver a B una sola vez y seguir sonando.
3. Repetir los dos con «repetir todo», con «repetir una» y desde la notificación.

**Pruebas.** `PoliticaErrores.siguienteSinFallar` ya se prueba sin teléfono en `DiagnosticoTest`: agregar ahí los casos
de la tabla para el sentido contrario.

## 4. Opus y Vorbis de mkvmerge: buscar cae hasta 2 s antes

**Lo que pasa.** Hoy buscar en esos archivos falla casi siempre (78 de 80 en un WebM con Opus). Con el parche 2 de
[PARCHES_SYMPHONIA.md](PARCHES_SYMPHONIA.md) ya no falla, pero a veces cae antes de lo pedido: en Opus, 63 de 80
veces y hasta 2 s; en Vorbis, 3 de 80 y hasta 0,9 s.

**Causa.** Cada bloque lleva varios paquetes y el archivo no dice cuánto dura cada uno. Symphonia les pone a todos la
hora del primero, y el motor confía en ella. Es de los dos.

**Qué hacer.** En el motor, después de buscar, contar los frames desde el primer paquete del bloque en vez de creer la
hora de cada uno. Falta estudiarlo; no hay arreglo probado.

## Lo demás

Los 14 fallos de [Fallos-por-corregir-0.21.0.md](Fallos-por-corregir-0.21.0.md) siguen abiertos. Falta decidir
cuáles entran en la 0.22.0.
