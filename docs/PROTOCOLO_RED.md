# Protocolo de Nepantla Red · versión 1

Cómo se hablan dos Nepantla en la misma red local. No depende de Android: con esto se puede escribir una versión de PC. En la app está
en `app/src/main/java/com/project/nepantla/red/`; los archivos que no usan Android (los comprueba `ConexionRedTest`) son el núcleo que
serviría tal cual en una PC.

Cada bloque agrega aquí lo suyo. Hoy: **#1, encontrarse, emparejar y conectar** (1 a 5), **#2, control remoto** (6), **#3, biblioteca** (7),
**#4, escuchar por la red** (8), **#5, enviar** (9), **#6, repetidas** (7) y **#7, temporales** (10).

## 1. Quién es cada uno

- Cada aparato tiene una llave EC P-256 que no sale de él y un certificado X.509 firmado por ella misma.
- Su **id** es el SHA-256 de la llave pública (`SubjectPublicKeyInfo` en DER), en base64 para direcciones web y sin relleno: 43 letras.
- El nombre es solo para mostrarlo. Nunca identifica a nadie.

## 2. Encontrarse

mDNS/DNS-SD, servicio `_nepantla._tcp`. Atributos del TXT:

| Clave | Valor |
|---|---|
| `v` | Versión del protocolo: `1` |
| `id` | El id |
| `n` | El nombre |
| `e` | `1` si ahora se puede emparejar, `0` si no |

El nombre de la instancia cambia cada vez que cambia un dato. Todo el anuncio es una pista sin comprobar: lo que vale es la
llave que aparece al conectar.

**Búsqueda propia.** mDNS muchas veces no pasa por el AP de un teléfono. Por eso, quien busca también pregunta por UDP, al puerto 47815
de la dirección «para todos» de cada red local y de la puerta de enlace: `{"nepantla":1,"hacer":"buscar"}`, relleno con espacios hasta
512 bytes. Quien está anunciado contesta, a la dirección y el puerto de donde vino: `{"nepantla":1,"id":…,"n":…,"p":puerto TCP,"e":true|false}`.
Una pregunta de menos de 512 bytes no se contesta, y no se contestan más de 20 por segundo. Se pregunta cada 2 s durante medio minuto, y
después cada 30 s; con 3 silencios seguidos, ya no está.

Con solo el código, se prueba también la puerta de enlace en el 47815: si la red es el AP del otro aparato, es él.

Puerto TCP: **47815**; si está ocupado, uno de los nueve siguientes; si no, cualquiera. Solo IPv4 y solo direcciones de red
local (10/8, 172.16/12, 192.168/16, 169.254/16). Cualquier otra se rechaza, al llamar y al recibir.

**QR**: `nepantla://emparejar?v=1&id=…&en=192.168.1.5:47815,…&para=biblioteca|control&s=…&n=…`. `en`: dónde está. `s`: secreto
de 128 bits, en base64 (22 letras), que sirve una vez. Quien lo lee debe preguntar antes de emparejar.

## 3. Conexión

TLS **1.3** y ninguna otra versión, con certificado de los dos lados. No se mira la fecha, ni el nombre, ni quién firma:

- Al llamar a un emparejado (o con un QR), la llave tiene que ser la suya; si no, el saludo de TLS falla.
- Al recibir, cualquier llave EC P-256 pasa el saludo, pero sin emparejar solo se atiende `emparejar`.

**Trama:** largo (4 bytes, el más significativo primero) · tipo (1 byte) · contenido.

| Tipo | Contenido | Máximo |
|---|---|---|
| 1 | JSON en UTF-8, siempre un objeto | 1 MiB (16 KiB antes de estar autorizado) |
| 2 | Datos, solo en una conexión de datos (sección 8) | 256 KiB |

Un largo mayor, otro tipo o algo que no es JSON cierran la conexión. Todo lo anterior a estar autorizado tiene 20 s en total.

### Primer mensaje, de quien llama

`{"hacer":"seguir","version":1}`: ya estamos emparejados. Respuesta: `{"ok":true}` y se pasa a la sección 5, o un error.

`{"hacer":"emparejar",…}`: sección 4.

`{"hacer":"datos","version":1}`: una conexión de datos, de un emparejado. Sección 8.

Errores, `{"error":"…"}` y se cierra: `SIN_EMPAREJAR` (quien llama debe olvidarlo también), `VERSION`, `CERRADO` (no lo tiene
encendido), `CODIGO`, `ESPERA` (con `segundos`), `OCUPADO`, `DESCONOCIDO`.

## 4. Emparejar

J-PAKE (RFC 8236) con el grupo de 3072 bits de NIST y SHA-256, como `JPAKEParticipant` de Bouncy Castle. El secreto son los
seis dígitos o el `s` del QR. El identificador de cada participante es **su id**: así, alguien en medio con otras llaves no
puede pasar los mensajes de uno a otro.

| | Quien llama | Quien recibe |
|---|---|---|
| 1 | `{"hacer":"emparejar","version":1,"permiso":"biblioteca"\|"control","metodo":"codigo"\|"qr","nombre":…}` | |
| 2 | | `{"ok":true,"nombre":…,"r1":{gx1,gx2,p1,p2}}` |
| 3 | `{"r1":{…},"r2":{a,p}}` | |
| 4 | | `{"r2":{…}}` |
| 5 | `{"r3":{m}}` | |
| 6 | | `{"r3":{m}}` y se pasa a la sección 5 |

- Los números van en hexadecimal, en minúsculas. `p1`, `p2` y `p` son `[g^v, r]`. `m` es la comprobación (HMAC): 32 bytes, 64 letras.
- Quien recibe comprueba el paso 5 **antes** de mandar el 6: quien no sabe el código no se lleva nada con qué probar otros.
- Un código sirve para un intento, salga bien o mal. A los 5 códigos malos, de quien sean, hay que esperar 1 minuto; cada fallo
  más dobla la espera, hasta 1 hora. Con `qr` no se espera, y uno equivocado no cuenta ni cambia el código: su secreto es de 128 bits.
- Se empareja de uno en uno, y hasta 20 aparatos.

**Qué se permite.** `biblioteca` es en los dos sentidos: cada uno comparte la suya y ve la del otro. `control`: quien llama manda
en quien recibe, y no al revés.

## 5. Ya conectados

Una sola conexión por pareja, la abra quien la abra. Si los dos llaman a la vez (menos de 5 s de diferencia), queda la que abrió
el de id menor; si la que había es más vieja, vale la nueva.

| Mensaje | |
|---|---|
| `{"t":"pedido","n":7,"q":"…","d":{…}}` | Lo puede mandar cualquiera de los dos. Hasta 16 a la vez |
| `{"t":"respuesta","n":7,"d":{…}}` | Con el número de su pedido. Pueden llegar en otro orden |
| `{"t":"error","n":7,"e":"CLAVE"}` | `SIN_PERMISO`, `DESCONOCIDO`, `OCUPADO`, `FALLO` |
| `{"t":"aviso","q":"…","d":{…}}` | Sin respuesta |

Avisos:

- `estado`: `{"nombre":…,"puerto":…,"quiero":[…],"dejo":[…]}`, con los permisos `biblioteca`, `control` y `fiesta`. Al conectar y cada vez
  que cambia algo. Si ninguno usa nada del otro, se cierra.
- `latido`: tras 4 s sin mandar nada. Con 12 s de silencio, el otro ya no está.
- `olvidar`: quien lo recibe también olvida a quien lo manda.

**`control` incluye `biblioteca`**, en un solo sentido (0.32.0): el control ve y usa la música del anfitrión aunque este no la comparta, y el anfitrión no ve la
del control. No se guarda: cada lado lo calcula, y termina con el control. Un teléfono con una versión anterior no lo ofrece.

Un permiso se comprueba en cada pedido, con lo que hay en ese momento: apagar un interruptor vale al instante.

**Volver a conectar.** Llama quien usa algo del otro, a donde lo ve mDNS y a las últimas direcciones conocidas. Si no contesta,
espera el doble cada vez, hasta 15 segundos si no hay nadie conectado y hasta 5 minutos si hay otro; al aparecer en mDNS, al cambiar de red o al
pedir una canción recién cortada la conexión, llama ya.

**Descansar** (0.14.2). Tras 5 minutos sin nadie conectado se deja de buscar y de anunciarse, sin olvidar nada; 30 segundos si el
último se despidió y no se espera a otro. Con la pantalla de conectar a la vista, no. Despierta al abrir la app o al tocar algo de la conexión. Quien se
desconecta manda su `estado` antes de cerrar, para que el otro sepa que no fue un corte.

**En reposo** (0.22.0, experimento). Si hay algún emparejado, al descansar queda abierto el puerto y sigue el servicio, sin sostener la CPU ni el Wi-Fi. Sin
códigos: nadie nuevo puede emparejarse. Lo despierta una llamada de un emparejado, que lo busca en su última dirección; con cada llamada se piden 20 s de
CPU para alcanzar a contestar. Al cambiar de dirección se despierta 30 s, se anuncia y llama. Al abrir la app se llama también, hasta 3 veces, a quien usa
algo de este teléfono aunque este no use nada suyo.

## 6. Control remoto

El **anfitrión** suena; el **control** manda. Todo pide el permiso `control`. La verdad es la del anfitrión: el control muestra lo que él cuenta.

**Ficha**: una canción contada con palabras, porque los ids de un aparato no valen en otro. `{"id":"123","ti":título,"ar":artista,"al":álbum,
"aa":artista del álbum,"du":ms,"pi":pista,"di":disco}`. `id` es siempre el **del anfitrión**, y falta si no se sabe. Textos de hasta 200 letras.

El anfitrión busca cada ficha por su `id`; si no trae, por título y artista (sin mayúsculas ni espacios de más) con hasta 3 s de diferencia de
duración. Entre varias, la del mismo álbum y, después, la de duración más parecida.

**Pedidos del control**

| `q` | `d` | Respuesta |
|---|---|---|
| `control.seguir` | `{}` | `{}`. Antes llegan la fila y el estado. Se repite tras cada corte |
| `control.lote` | `{"lote":n,"canciones":[ficha…]}`, hasta 200 | `{}`. Se juntan las del mismo `n`, hasta 20 000 |
| `control.orden` | `{"hacer":…}` (abajo) | `{"faltan":n}`: canciones que el anfitrión no tiene. Antes llegan la fila y el estado nuevos |
| `control.portada` | `{"id":…}` | `{"imagen":…}`, en base64, hasta 600 KB; o `NO_HAY` |

**Órdenes**: `tocar`, `pausar`, `parar` (vacía la fila), `siguiente`, `anterior`, `ir` {i, ms, v}, `poner` {lote, i, ms}, `agregar` {lote, en, v},
`mover` {desde, hasta, a, v}, `quitar` {desde, hasta, v}, `modo` {modo}, `mixta`, `infinita` y `candado` {si}, `volumen` {nivel}.

- `hasta` no se incluye. `v` es la versión de la fila que vio el control: si ya es otra, `CAMBIO`, y no se hace nada.
- `modo`: `hasta_el_final`, `una_y_parar`, `repetir_lista`, `continua`, `repetir_cancion`, `bucle`.
- `VOLUMEN`: el anfitrión pidió el cambio a Android y el volumen siguió igual.
- `NO_ESTA`: la canción que se pidió tocar no está en el anfitrión. Lo que sonaba sigue igual.

**Avisos del anfitrión**

- `control.fila`: `{"v":versión,"desde":n,"total":n,"canciones":[ficha…]}`, en partes de hasta 200 y en orden. Solo cuando cambia la fila.
- `control.estado`: `{"v","i":índice,"ms":posición,"du":duración,"sonando","carga":"nada|cargando|listo|fin","modo","mixta","bloqueadas","infinita",
  "velocidad","volumen","volumen_max"}`. Al cambiar algo y cada 5 s. Uno con otra `v` que la fila recibida no se usa. Con 15 s sin ninguno útil, el
  control vuelve a pedir `control.seguir`.

## 7. Biblioteca

Todo pide el permiso `biblioteca`. Quien comparte numera cada cambio: una canción nueva, cambiada o borrada recibe el número siguiente (su
**revisión**). Los números valen dentro de una **época**, un texto al azar que cambia si se rehace la base.

**Ficha de biblioteca**: la de la sección 6, siempre con `id`, y además, si se saben: `ab` (qué álbum es: junta sus canciones, y solo vale en ese
aparato), `ge` género, `ag` cuándo se agregó (segundos), `tl` tipo de lanzamiento, `me` medio, `fo` formato, `fr` Hz, `bi` bits, `ta` bytes, `mo` fecha del archivo y `ex` su
extensión. Nunca
la ruta ni el nombre del archivo. No se cuentan favoritas, historial, listas ni audiolibros.

| `q` | `d` | Respuesta |
|---|---|---|
| `biblioteca.cambios` | `{"epoca":…,"desde":revisión}` (la primera vez, `desde` 0) | `{"epoca","entera","hasta","faltan","canciones":[ficha…],"borradas":[id…]}` |
| `biblioteca.portada` | `{"id":…,"lado":64 a 1024}` | Como `control.portada` |

- Cada respuesta trae hasta 500 cambios, en orden. Se guarda junto con `hasta`, y se pide otra vez mientras `faltan` no sea 0. Si se corta, se
  sigue desde ahí.
- `entera`: empieza desde cero (la época es otra, o es la primera página). Hay que borrar lo que se tenía de ese aparato antes de guardarla.
- `SIN_BIBLIOTECA`: no la puede leer (le falta el permiso de música).

**Datos nuevos en la ficha.** Quien no conoce un dato lo ignora. Cuando una versión empieza a usar uno nuevo, tiene que olvidar hasta dónde copió y pedir
todo otra vez: lo copiado por la anterior no lo trae. Lo mismo si un archivo contesta `CAMBIO` y la biblioteca dice estar al día.

Aviso `biblioteca.cambio`, `{"revision":n}`: hay algo nuevo. Quien escucha pide `biblioteca.cambios`.

**Huellas.** Para confirmar que dos canciones son la misma grabación: `biblioteca.huellas`, `{"ids":[id…]}`, hasta 100. Respuesta: `{"huellas":{id:huella}}`,
solo de las que ya la tengan; las demás las prepara cuando pueda, y se vuelve a preguntar más tarde. La huella es la de Chromaprint, comprimida y en
base64url. Dos son la misma si coincide el 80 % de los bits con el mejor desfase (hasta 40 valores), y otra si coincide menos del 68 %.

## 8. Escuchar por la red

Por conexiones aparte, para que una descarga no haga esperar a una orden: las abre quien escucha, hasta 6 por aparato, con el mismo TLS. Tras
`{"hacer":"datos","version":1}` y `{"ok":true}` (o `SIN_EMPAREJAR`, `SIN_PERMISO`, `OCUPADO`), van pedidos de uno en uno. Se cierran con 2
minutos sin pedidos.

**Al revés.** Hay aparatos que reciben conexiones y no pueden abrirlas. Si quien escucha no logra llamar, pide por la conexión de siempre `datos.llama`,
`{"vez":texto al azar}`. Quien comparte lo llama con `{"hacer":"datos","version":1,"vez":el mismo}`, y tras `{"ok":true}` los pedidos los hace quien
**recibió** la llamada. `NO_LLEGO`: tampoco se pudo. Una `vez` que no se pidió se rechaza.

Pedido: `{"pide":"archivo","id":…,"tamano":ta,"version":"mo","desde":0,"hasta":262144}`, con los valores de la ficha. `hasta` no se incluye; hasta 4 MiB
por pedido.

Respuesta: `{"ok":true,"bytes":n}` y después tramas de tipo 2 que suman `n`. O un error, y la conexión sigue sirviendo:

| Error | |
|---|---|
| `NO_ESTA` | No es una canción que se comparta. Se pide siempre por id: no hay forma de pedir una ruta |
| `CAMBIO` | El archivo ya no mide eso o no es de esa fecha: hay que poner la biblioteca al día |
| `SIN_PERMISO`, `MAL_ESCRITO`, `NO_SE_PUEDE`, `DESCONOCIDO` | |

El permiso `biblioteca` se mira en cada pedido y en cada trama: al quitarlo, se corta a la mitad. Se manda el archivo original, sin tocarlo.

## 9. Enviar

Siempre baja quien recibe, por conexiones de datos (sección 8). Todo pide el permiso `biblioteca`.

1. Quien envía: `envio.toma`, `{"envio":texto al azar de 8 a 40,"titulo":…,"canciones":[id…],"album":true|false}`. Respuesta `{}`: quedó en la fila.
   Que se acepte lo decide **quien recibe**, con lo que eligió su dueño: controla a quien envía, o los dos se comparten la biblioteca. Si no, o con «Solo
   compartir» encendido, `SIN_PERMISO`. Si deja de cumplirse a la mitad, lo cancela. Quien solo quiere traerse algo empieza en el paso 2.
2. Quien recibe: `envio.lista`, `{"canciones":[id…],"album":…}`. Respuesta: `{"artista","album","archivos":[{"id","tamano","version","nombre","carpeta"}…]}`.
   `id` es el de una canción que se comparte, o una clave (`x` y 16 letras) para lo que la acompaña, que vale 6 horas y solo para ese aparato.
   `carpeta`: la del disco, si el álbum tiene varias. Con `album`, van además todas las imágenes y los `.cue` de su carpeta.
3. Pide cada archivo como en la sección 8.
4. Si lo empezó el otro, le cuenta cómo va con avisos `envio.avance`: `{"envio","estado","hechos","total","bytes","bytes_total","motivo"}`. `estado`:
   `en_fila`, `pasando`, `esperando`, `listo` (con motivo `YA_ESTABA` si no hubo que bajar nada), `fallo`, `cancelado`.

Aviso `envio.cancelar`, `{"envio":…}`: de quien envía.

**Quien recibe decide dónde.** `nombre` y `carpeta` son solo el último nombre, nunca una ruta. Hay que limpiarlos: sin `/ \ : * ? " < > |` ni caracteres de
control, sin puntos al principio ni al final, hasta 80 letras. Solo se aceptan extensiones de audio, `lrc`, `ttml`, `cue`, `jpg`, `jpeg`, `png`, `webp` y `mp4`.

## 10. Temporales: canciones prestadas mientras se controla

El control puede poner en la fila una canción que el anfitrión no tiene, aunque no se compartan la biblioteca.

1. En `control.lote`, la ficha lleva además `pr`: `{"id":el del control,"ta","mo","ex","fo","fr","bi"}`, como en la sección 7. El anfitrión solo la usa si no
   encuentra la canción.
2. El anfitrión la pide al control como en la sección 8. El control la deja pedir porque la prestó: solo esas canciones, solo a ese aparato, y con ellas su
   `biblioteca.portada`. Nada más de la biblioteca.
3. En `control.fila`, el anfitrión la marca con `"te":true`.
4. **Conservar**: el anfitrión pide `envio.lista`, o el control manda `envio.toma` (sección 9). Con canciones prestadas no hace falta el permiso
   `biblioteca`, y `album` no se tiene en cuenta.
5. **Termina** cuando el control deja de usar el permiso `control`, se le quita, o lleva 10 s sin conexión. El anfitrión las saca de la fila, menos la que
   suena, que se va al acabar, y borra sus archivos. El control las deja pedir hasta 60 s después.

## 11. Modo fiesta

El **anfitrión** suena; los **invitados** ponen canciones en su fila. Todo pide el permiso `fiesta`, que es de quien llama y no incluye ningún otro: ni ver la
biblioteca entera, ni bajar archivos, ni controlar.

- **Entrar**: como en la sección 4, con `"permiso":"fiesta"`. El código y el secreto del QR **sirven para todos los invitados** y duran lo que la fiesta; los malos
  se cuentan igual. Se está en una sola fiesta. A quien sacó el anfitrión se le contesta `CERRADO` hasta la siguiente.
- `fiesta.hola` `{"nombre"}`: al conectar. Desde ahí se le cuenta cómo va.
- `fiesta.buscar` `{"texto","desde"}` → `{"total","canciones":[…]}`: hasta 60 fichas (sección 6) con su `id`.
- `fiesta.portada` `{"id","lado"}`: una portada, como `biblioteca.portada`.
- `fiesta.pedir` `{"cancion":ficha}` → `{"en_fila":bool}`; `false` = falta que la aprueben. Con `id`, una del anfitrión. Con `pr` (sección 10), una del invitado: si el
  anfitrión tiene la misma, usa la suya, y si no, la pide prestada y la baja entera de una vez. Errores: `TOPE`, `REPETIDA`, `LLENA`, `NO_ESTA`.
- `fiesta.quitar` `{"u"}`: solo una suya. Para acomodar la fila no hay pedido: solo puede el anfitrión, en su teléfono.
- Aviso `fiesta.estado`, cada vez que cambia: `{"anfitrion","sonando":canción,"fila":[canción…],"total","quedan","turnos","gente"}`. Canción:
  `{"u","id","ti","ar","de","mia","espera"}`; `de` es el nombre de quien la pidió. Hasta 100. Sin `quedan` no hay límite.
- **Termina** con el aviso `fiesta_fin` del anfitrión (también al sacar a alguien) o `fiesta_salgo` del invitado. Los dos quitan el permiso, y **olvidan al otro si no
  quedaba nada más entre ellos**. Quien no estaba conectado se entera al volver: `SIN_EMPAREJAR`, o un `estado` sin `fiesta`.
- Lo prestado se borra como en la sección 10, pero solo al terminar o al irse el invitado: cortarse no cuenta, porque se le puede apagar la pantalla.
- El anfitrión no guarda que hay fiesta: si su app se cierra, al abrirla ya no la hay.
