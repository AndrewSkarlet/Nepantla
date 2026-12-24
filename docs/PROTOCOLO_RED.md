# Protocolo de Nepantla Red · versión 1

Cómo se hablan dos Nepantla en la misma red local. No depende de Android: con esto se puede escribir una versión de PC.
En la app está en `app/src/main/java/com/project/nepantla/red/`; solo `PiezasAndroid.kt`, `ConexionRed.kt` y
`ServicioRed.kt` usan Android.

Cada bloque agrega aquí lo suyo. Hoy: **#1, encontrarse, emparejar y conectar**.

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
| 2 | Datos (reservado para el #4) | 256 KiB |

Un largo mayor, otro tipo o algo que no es JSON cierran la conexión. Todo lo anterior a estar autorizado tiene 20 s en total.

### Primer mensaje, de quien llama

`{"hacer":"seguir","version":1}`: ya estamos emparejados. Respuesta: `{"ok":true}` y se pasa a la sección 5, o un error.

`{"hacer":"emparejar",…}`: sección 4.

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
  más dobla la espera, hasta 1 hora.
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

- `estado`: `{"nombre":…,"puerto":…,"quiero":[…],"dejo":[…]}`, con los permisos `biblioteca` y `control`. Al conectar y cada vez
  que cambia algo. Si ninguno usa nada del otro, se cierra.
- `latido`: tras 10 s sin mandar nada. Con 25 s de silencio, el otro ya no está.
- `olvidar`: quien lo recibe también olvida a quien lo manda.

Un permiso se comprueba en cada pedido, con lo que hay en ese momento: apagar un interruptor vale al instante.

**Volver a conectar.** Llama quien usa algo del otro, a donde lo ve mDNS y a las últimas direcciones conocidas. Si no contesta,
espera el doble cada vez, hasta 5 minutos; al aparecer en mDNS o al cambiar de red, llama ya.
