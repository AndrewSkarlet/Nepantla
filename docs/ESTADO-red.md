# Estado de Nepantla Red (biblioteca compartida y control remoto)

Rama `red/biblioteca-compartida`. El protocolo está en `PROTOCOLO_RED.md`.

| # | Bloque | Lógica | Interfaz |
|---|---|---|---|
| 1 | Encontrarse, emparejar y conectar | Lista. **Probada por Andrew** en AP y en Wi-Fi con los teléfonos en bandas distintas (23 dic 2026) | Conectada |
| 2 | Control remoto | Lista. **Probada por Andrew** (23 dic 2026) | Conectada: el reproductor de siempre maneja al otro |
| 3 | Biblioteca compartida | Lista. **Probada por Andrew** (23 dic 2026) | Conectada: se mezcla en las listas, con su etiqueta y el filtro de origen |
| 4 | Streaming y caché | Lista. **Probada por adb** en el LG G8 (Android 14) con canciones del Motorola Edge 60 Fusion (Android 17), 23 dic 2026: FLAC 24/96, DSD de 228 MB, saltos, paso entre pistas y 40 s sin Wi-Fi a media canción sin que se note | Conectada, con la caché |
| 5 | Envío de canciones y álbumes | Lista. **Probada por adb** entre el LG y el Motorola (23 dic 2026): álbum con letras y portada, los dos sentidos, corte de Wi-Fi y cancelar | Conectada: menús de canción, álbum y selección, y «Envíos» |
| 6 | Repetidas | Lista. **Probada por adb** en los dos (24 dic 2026): 234 repetidas entre 484 y 3461 canciones; «Preferir la mejor» con un DSD, y al cortar el Wi-Fi sigue la de aquí. Sin probar: por Bluetooth, que pide tres teléfonos | Conectada: salen una vez y suena la de aquí. Con «Disponible en…» y el ajuste |
| 7 | Temporales en modo control | Lista. **Probada por adb** (24 dic 2026): el Motorola controla al LG sin compartir la biblioteca; suena, se conserva con su letra y se borra al terminar | Conectada, con «Conservar» |
| 8 | Modo fiesta | Lista (`red/Fiesta.kt`, `FiestaRed.kt`). Probada en la PC, con la conexión de verdad entre tres teléfonos de mentira. **Falta en teléfonos** | Conectada: `PantallaFiesta.kt`, animada |

## Decisiones de Andrew (23 dic 2026)

- Solo por la red local, con seis dígitos o QR. Sin Bluetooth: se quitó de la pantalla.
- TLS 1.3, con la llave de cada teléfono en Android Keystore y fijada al emparejar. Intentos limitados. Todo lo recibido se valida,
  aunque venga de un emparejado.
- Emparejar la biblioteca comparte en los dos sentidos. Opción «Solo compartir».
- Repetidas: suena siempre la local. La más ligera se elige solo entre copias remotas; si no hay ligera, la que exista, avisando
  que puede tardar.
- Caché interna amplia y configurable, con opción de vaciarla. Exponer el estado y el avance del envío, para mostrar ahí la mascota.
- Se envía `cover.mp4` o `canvas.mp4`, el que exista.
- **Controlar incluye ver la música del que suena** (24 dic 2026), sin otro código y solo mientras se controla. Al revés no: para eso se comparte la biblioteca.
- **Modo fiesta** (27 dic 2026): «un teléfono se vuelve administrador y varios se conectan momentáneamente para mandarle canciones y pueden ver la fila». Animado, y en
  una rama aparte sin unir hasta su sí. De sus dibujos salen: 3 canciones por persona, turnos encendidos y aprobar apagado, de fábrica.
- **Por turnos o abierta** (27 dic 2026, 0.20.0): el anfitrión escoge. En la abierta «cada quien pone canciones», sin límite por persona (50 esperando, para que la fila
  no crezca sin fin). En las dos, «solo el anfitrión las puede acomodar». Lo que acomoda se queda fijo y lo que llega va detrás.
- Bouncy Castle (MIT) y ZXing (Apache 2.0), con su crédito en Acerca de.

## Qué debes conectar

**Todo conectado en la interfaz 1.3.0 (24 dic 2026)**, en su pantalla y con el diseño de siempre; Andrew lo acomoda después. **Sin probar en un teléfono**: la
pantalla se dibujó en la PC y sus botones mandan la orden que toca. La cámara y el volumen del otro teléfono no se han visto funcionar.

- Las opciones de una canción, un álbum o una selección salen de `opcionesDeRed` (`OpcionesRed.kt`): sin otro teléfono conectado no aparece ninguna.
- El QR lo lee `LectorQr.kt` con camera2 y ZXing, sin librerías nuevas. El permiso de cámara se pide al tocar «Leer».
- «Editar etiquetas» no existe todavía en la app: no había nada que ocultar.

Todo está en `Telefonos.conexion` (`ConectarTelefonos.kt`): datos en `estado`, órdenes en `ConexionTelefonos`.

### 1 · Conexión

- [x] **Escribir la IP** si el teléfono no aparece: `escucharEn(direccion, codigo)` y `controlarEn(direccion, codigo)`. Devuelven
      `false` si está mal escrita. Mostrar en el otro teléfono `estado.direccion`.
- [x] **Mostrar el QR**: `estado.qrParaCompartir` y `estado.qrParaControlar` son su texto; `CuadrosQr.de(texto)` da los cuadros para
      dibujarlo. Va siempre oscuro sobre blanco, también en modo noche. Cambia junto con los seis dígitos.
- [x] **Leer el QR**: es un enlace `nepantla://`, que algunas cámaras abren y otras solo muestran como texto. Para no depender de
      eso, conviene un lector propio, que pide permiso de cámara: lo leído va a `recibirEnlace(texto)`.
- [x] **Preguntar antes de aceptar un QR**: con `estado.enlacePendiente`, mostrar «¿Conectar con <nombre>?» y llamar a
      `responderEnlace(true o false)`. Sin esto, abrir un QR no hace nada: cualquier página web podría abrir uno.
- [x] **Olvidar**: `estado.emparejados` y `olvidar(telefono)`. `estado.conectados` dice cuáles están ahora.
- [x] **«Solo compartir»**: `estado.soloCompartir` y `fijarSoloCompartir(si)`.
- [x] **Interruptor de todo**: `estado.encendida` y `encender(si)`. Recuerda el papel de cada teléfono.
- [x] Opcional: `estado.emparejando` (esperando al otro) y `estado.esperaSegundos` (tras muchos códigos malos). Hoy el resultado sale
      en un aviso corto.

### 2 · Control remoto

No hay que conectar nada para usarlo: mientras se controla, el reproductor, la fila, el mini reproductor y la notificación son los del
otro teléfono. Queda, si quieres:

- [x] **Volver a controlar (o a escuchar) sin código**, desde la lista de emparejados: `volverAControlar(telefono)` y
      `volverAEscuchar(telefono)`. `estado.puedoControlar` y `estado.puedoEscuchar` dicen con cuáles se puede.
- [x] **Volumen del otro teléfono** en la pantalla: se lee de `deviceVolume` y `deviceInfo.maxVolume` del `MediaController`, y se cambia con `ReproductorEnUso.fijarVolumenRemoto`. Las teclas de volumen ya lo mueven.

### 3 · Biblioteca

Las canciones, los álbumes, los artistas, la búsqueda, la etiqueta «De <teléfono>» y el filtro ya funcionan. Queda, si quieres:

- [x] **Cómo va la copia**: `estado.sincronizacion` (de quién, `COPIANDO`, `AL_DIA` o `REINTENTANDO`, el avance de 0 a 1 y cuántas canciones); `null` = de nadie. Sale sobre el
      mini reproductor en cualquier pantalla, y en Conectar teléfonos (interfaz 1.3.1). `estado.sinBiblioteca`: por qué no llega la del que se controla.
- [x] **Menú de una canción de otro teléfono** (está en `estado.origenes`): ocultar «Eliminar», «Compartir» y «Editar etiquetas», que son del
      archivo. «Eliminar» no borra nada, pero avisa que es de una carpeta elegida, y no es verdad.

### 4 · Escuchar por la red y caché

- [x] **Caché de canciones**: `estado.cacheUsada` y `estado.cacheMaxima` (bytes; se miden al ver la pantalla), `fijarCache(bytes)` y `vaciarCache()`.
      De fábrica, 2 GB. Sugerencia: 0 (solo lo que suena), 1, 2, 5, 10 y 20 GB. Nunca deja el teléfono con menos de 500 MB.

### 5 · Enviar

- [x] **Enviar** (menú de una canción, de un álbum y de la selección): `enviar(telefono, canciones, albumCompleto)`. A quién: `estado.emparejados` que estén
      en `estado.conectados`. Con `albumCompleto` van todas las imágenes y los `.cue`; sin él, la letra, la portada y el video de cada canción.
- [x] **Guardar en este teléfono** (las que están en `estado.origenes`): `guardarAqui(canciones, albumCompleto)`.
- [x] **Cómo va**, con la mascota: `estado.envios`, lo último primero. Cada `Envio` trae `titulo`, `telefono`, `recibo` (llega o sale), `estado`, `avance` (0 a 1),
      `hechos` de `total` archivos, `bytes` de `bytesTotal` y `motivo` si falló. `ESPERANDO`: el otro se fue y sigue solo cuando vuelva. `LISTO` con `motivo` `YA_ESTABA`: el otro
      ya tenía esos archivos, en cualquier carpeta. `cancelarEnvio(envio)` y
      `limpiarEnvios()`.

### 6 · Repetidas

- [x] **«Disponible en FLAC 24/96»**: `estado.disponibles[cancion.id]`, de una canción de aquí que en el otro teléfono está mejor. El texto es
      `textoDisponible(d)`; `d.telefono` dice en cuál, y `d.cancion` es esa copia, por si se quiere `guardarAqui(listOf(d.cancion))`.
- [x] **Ajuste «Preferir siempre la mejor disponible»**: `estado.preferirMejor` y `fijarPreferirMejor(si)`. Apagado de fábrica.

### 7 · Temporales

- [x] **«Conservar»**: en una canción que esté en `estado.temporales` (en el teléfono que suena) o en `estado.prestadas` (en el que controla):
      `conservar(canciones)`. Se guarda en el que suena, con su letra y su portada, y se ve en `estado.envios` como cualquier envío.
- [x] Opcional: marcar esas canciones en la fila como «Temporal».

Mientras tanto se puede probar por adb, solo con la APK de depuración:
`adb shell am broadcast -n com.project.nepantla/.PruebasRed --es hacer enviar --es titulo "…"` (o `guardar`, `cancelar`, `estado`; con `--ez album true`, el
álbum). Contesta en `adb logcat -s NepantlaPrueba`.

## Cómo probar

Los dos teléfonos en el mismo Wi-Fi común (o uno en el AP del otro), con esta misma APK.

### 1 · Conexión

1. En los dos: Ajustes › Conectar teléfonos. Android 17 pide permiso de dispositivos cercanos.
2. En A, encender «Compartir mi música». Sale un código y una notificación.
3. En B, A aparece en la lista. Tocar «Conectar» y escribir el código. En los dos debe decir que están conectados.
4. Código malo: avisa, y A muestra otro. Al quinto, hay que esperar un minuto.
5. Apagar el Wi-Fi de B y encenderlo: vuelve solo, en unos segundos.
6. Cerrar la app en B y abrirla: vuelve sin código.
7. Pantallas apagadas 10 minutos: al volver, siguen conectados.
8. Apagar todo en los dos: desaparece la notificación.
9. Si hay una VPN, repetir el 3 con ella encendida.

### 2 · Control remoto

A es el que suena; B, el control.

1. En A: Conectar teléfonos › Control remoto › «Dejar que me controlen». En B: «Conectar» y el código.
2. B muestra «Controlando A» y lo que tenga A en la fila. Lo que sonaba en B se pausa.
3. Desde B: play, pausa, siguiente, anterior, mover la barra, y las teclas de volumen. Suena en A.
4. Desde B: abrir «A continuación», arrastrar, quitar, tocar otra; mixta, repetición, candado e ∞. A debe quedar igual.
5. Cambiar algo en A: B lo muestra.
6. En B, tocar una canción de su biblioteca que A también tenga: suena en A. Una que A no tenga: avisa y no cambia nada.
7. **A con la pantalla apagada y en pausa unos minutos**: play desde B. Es lo que Android 17 vigila más.
8. Apagar el Wi-Fi de B menos de 8 s: sigue igual. Más: vuelve el reproductor de B, en pausa; al volver el Wi-Fi, controla otra vez.
9. «Enviar a este teléfono» en B: sigue en B, en la misma posición, y A se pausa. Solo si B tiene esa canción.
10. «Salir»: B vuelve a lo suyo.

### 3 · Biblioteca

1. En A, «Compartir mi música»; en B, conectar con el código. Desde ahí los dos ven las canciones de los dos.
2. En Biblioteca aparecen mezcladas, con «De <teléfono>». Los filtros «Solo este teléfono» y «Solo compartidas». Buscar una de A desde B.
3. Las carátulas llegan al ir bajando; la segunda vez, al momento.
4. En A, copiar una canción nueva y borrar otra: en B cambian en unos segundos, sin copiar todo.
5. Apagar el Wi-Fi de B más de 5 s: las de A desaparecen de las listas, las playlists y la fila, sin nada en gris. Al volver, están
   enseguida.
6. Marcar como favorita una de A: al irse A desaparece de Favoritas, y al volver está ahí.
7. «Desconectar» en B: se van las de A; A sigue viendo las de B.
8. Medir cuánto tarda la primera copia, y con cuántas canciones.

### 4 · Escuchar por la red

1. En B, tocar una canción de A: MP3, FLAC y, si hay, DSD o APE. ¿Cuánto tarda en empezar?
2. Mover la barra a la mitad y casi al final nada más empezar.
3. Un álbum de A sin cortes entre pistas, y con crossfade.
4. Mezclar toda la biblioteca: pasa de unas a otras sin notarlo.
5. Apagar el Wi-Fi a media canción: sigue hasta donde haya llegado, que suele ser hasta el final. Prenderlo antes de unos 20 s: retoma.
6. Tocar otra vez la misma: empieza al momento, sin pedirla.
7. Con la pantalla de B apagada, un álbum entero.
8. Con el control remoto: desde B, tocar en A una canción que solo tiene B. Suena en A, por la red.

**Con el AP de uno de los dos** (sin router): encender el AP en A y conectar B a él. Después, lo mismo desde el paso 1, y también al
revés: que comparta B y escuche A. Si no aparece en la lista, «Con un código» en B llama a A directamente.

Si algo falla, el aviso lo distingue: «No aparece» (no se llega al otro teléfono) o «contestó, pero la conexión se cortó (motivo)».

### 6 · Repetidas

1. Un álbum que esté en los dos: sale una vez, y suena el de este teléfono (con el Wi-Fi apagado, igual).
2. Un álbum con unas canciones aquí y otras allá: sale completo, en uno solo.
3. Con «Preferir la mejor», una canción que aquí es MP3 y allá FLAC: suena la del otro. Los dos tienen que haber estado un rato cargando y conectados.
4. Con tres teléfonos y audífonos Bluetooth: entre dos copias remotas, suena la más ligera.

### 7 · Temporales

A suena y B controla, **sin** compartir la biblioteca.

1. En B, tocar una canción que A no tenga: suena en A, con su portada.
2. Un álbum entero de B: suena seguido en A.
3. En B, «Salir»: A termina la que suena y las demás se van de su fila. En Ajustes de Android, el espacio de Nepantla en A vuelve a ser el de antes.
4. Con «Conservar» (o `--es hacer conservar`): la canción aparece en la biblioteca de A.

## Fallos encontrados probando

- **La barra de volumen del control remoto regresaba** (24 dic 2026, Andrew). **Causa encontrada y repetida en la PC**: si la app ya estaba abierta al empezar a
  controlar, su `MediaController` no se entera de que el reproductor nuevo acepta órdenes de volumen, y las descarta sin avisar. Reabrir la app lo arreglaba, y
  la barra de Android va por otro camino. Ahora la orden va directo al reproductor remoto (`ReproductorEnUso.fijarVolumenRemoto`). **Confirmado por Andrew** (25 dic 2026).

- **Vinculando primero el control, la biblioteca no aparecía** (24 dic 2026, Andrew). El control no la incluía, y el otro teléfono, ya conectado, no salía en la
  lista para vincularla. Ahora la incluye, y sale con «Falta el código para esto».
  **Andrew lo probó el 25 dic y siguió sin aparecer.** En la PC, con la versión nueva en los dos, llegan las 1200 canciones de prueba. Con la anterior en el que suena no
  llega ninguna, porque es él quien da el permiso, y no se avisaba. Desde la interfaz 1.3.1 se dice. **Con la misma APK en los dos ya funciona** (Andrew, 25 dic 2026).

- **Del Motorola al LG no sonaba** (23 dic 2026). Se actualizó el Motorola antes que el LG; el LG, con la app anterior, copió la biblioteca sin la fecha
  de los archivos y anotó que estaba al día. Ahora, cuando `FichaBiblioteca` guarda un dato nuevo hay que subir `TablasRed.LECTOR`: se copia todo otra vez.

- **A veces no mandaba la canción con el teléfono suspendido** (27 dic 2026, Andrew). No se ha repetido en un teléfono: las causas salen de leer el código.
  La CPU solo se sostenía con alguien ya conectado, así que tras un corte el teléfono se dormía sin alcanzar a contestar al que volvía; y quien escuchaba
  esperaba cada vez más entre llamadas, hasta 5 minutos. Además, desde Android 14 el sostén del Wi-Fi (`WIFI_MODE_FULL_HIGH_PERF`) solo vale con la pantalla
  encendida (documentación de Android), y no hay otro. Ahora la CPU se sostiene mientras vive el servicio, se llama cada 15 s como mucho, y pedir una
  canción recién cortada la conexión llama ya.
- **Al desconectarse seguía buscando sin fin** (27 dic 2026, Andrew), con su notificación. Ahora descansa (`Nodo.SIN_NADIE_MS`). Comprobado en la PC.

- **Modo de reposo** (0.22.0, **experimento**: Andrew aprobó el 27 dic meterlo en la APK única para probarlo). Andrew, 27 dic 2026: los 5 minutos están bien, y pidió que siga pendiente sin buscar
  tanto, para conectarse si alguien lo activa. Cómo funciona, en `PROTOCOLO_RED.md` (5). No pide permisos nuevos. Se descartó el Bluetooth de bajo consumo: pide el
  permiso de dispositivos cercanos para anunciarse y buscar, y Andrew ya lo había quitado; y las revisiones espaciadas: con el teléfono suspendido Android las
  retrasa, y mientras tanto nadie contesta. La batería no se ha medido.
- **La misma canción en otro álbum** sale en los dos: «déjalo así por ahora» (Andrew, 27 dic 2026).

- **Tenía el álbum y le salían las del otro teléfono** (27 dic 2026, Andrew). Juntar repetidas existía desde el 24 de diciembre, pero pedía el título, el artista y el
  álbum escritos casi igual, y no veía los discos en un solo archivo. Corregido y comprobado en la PC con datos inventados; no se sabe cuál de los casos era el suyo.
  El registro dice cuántas juntó: `Biblioteca: … repetidas`, con la etiqueta `NepantlaRed`.

## Pendientes

Anotados por Andrew el 24 dic 2026.

### Por probar

- [ ] **Modo fiesta** (0.15.0), con dos teléfonos o más y esta misma APK en todos:
  - Empezar una fiesta con algo sonando y con el reproductor vacío; entrar con el QR y con el código, dos invitados a la vez.
  - Poner una de su música y una de «Mi teléfono»; apagar la pantalla del invitado antes de que le toque.
  - Turnos con dos invitados, el límite, aprobar, quitar y sacar a alguien. Con mixta y con el candado puestos.
  - Por turnos y abierta. Acomodar la fila arrastrando, también mientras llegan otras o cambia la canción.
  - Terminar: lo que mandaron se va de la fila (la que suena acaba) y los teléfonos no quedan en «Mis teléfonos».
  - Que otro teléfono lea el QR de la invitación compartida, en GIF y en imagen, después de pasar por WhatsApp.
- [ ] **Lo corregido el 27 dic 2026** (0.14.2), en los dos teléfonos:
  - A comparte, con la pantalla apagada 15 minutos o más y sin cargar; desde B, tocar canciones que no estén en la caché.
  - Apagar el Wi-Fi de B unos 30 segundos y encenderlo, con A suspendido: vuelve en segundos.
- [ ] **Modo de reposo** (0.22.0, experimento), con esta APK en los dos teléfonos:
  - Cerrar la app en B. A los 5 minutos la notificación de A dice «En reposo». Con A bloqueado 30 minutos o más, abrir Nepantla en B: se conectan solos, sin tocar A.
  - Lo mismo tras una noche, y tras salir de casa con A y volver.
  - Ver en los ajustes de batería de Android cuánto gastó Nepantla esa noche.
- [ ] **Lo corregido el 25 dic 2026**, comprobado en la PC y no en un teléfono:
  - Enviar y recibir entre los dos: recibir archivos lo decide este teléfono, y lo que se deja de compartir se cancela.
  - «Conservar» una canción prestada, y controlar con y sin biblioteca.
  - La pantalla para conectar dice qué se comparte antes de aceptar.
  - Volver a conectar un teléfono ya emparejado cuando alguien escribió mal un código: el límite de intentos es solo para el código de seis números.
  - Una fila de reproducción larga, que tiene el mismo tope al mandarla y al recibirla.
- [ ] **Consumo de batería**: con otro teléfono conectado, en reposo y sonando por la red, con la pantalla apagada.
- [ ] **Red mesh (Deco)**: los dos teléfonos en nodos distintos, y pasar de un nodo a otro mientras suena.
- [ ] **Copia ligera por Bluetooth**: entre dos copias remotas, la más ligera. Pide tres teléfonos y unos audífonos.

### Por hacer (sin empezar)

- [ ] **Opción «Preguntar antes de recibir» archivos.** Hoy, si los dos comparten su música, lo que envía el otro se recibe sin preguntar.
- [x] **No pedir código al volver a conectar un teléfono ya emparejado.** Hecho en la interfaz 1.3.0: sale con «Volver».

## Límites

- **Fiesta: caben 20 teléfonos** entre los invitados y los que ya estaban emparejados.
- **Fiesta: el código es el mismo hasta que termina**, porque es para todos. Los intentos malos siguen contados: tras varios hay que esperar.
- **Fiesta: solo se busca en la música de ese teléfono**, no en la que le comparta otro. Las pistas de un `.cue` se ven con su álbum en «Mi teléfono», pero no se mandan.
- **Fiesta: si se cierra la app de quien toca, se acaba.** Y sola, tras 3 horas sin ningún invitado conectado. Un invitado que no la encuentra en 10 minutos sale.
- **Fiesta: con «Repetir canción» o «Una y parar»** las de los invitados no sonarían: la pantalla lo avisa y ofrece quitarlo.
- **Android 10 o posterior**: antes no hay TLS 1.3. En Android 8 y 9 la pantalla lo avisa.
- **Al reiniciar el teléfono, o si Android cierra la app**, hay que abrirla una vez: desde el fondo no podría hacer sonar nada.
- **Con alguien conectado, y hasta 5 minutos después**, la CPU no se duerme. Falta medir la batería (Pendientes).
- **En reposo no se anuncia**: el otro lo llama a su última dirección. Si el router le dio otra mientras B estaba apagado o fuera, puede no encontrarlo hasta
  abrir Nepantla en él. Tampoco si el router, o el ahorro de batería de la marca, no dejan pasar la llamada con la pantalla apagada.
- **Un teléfono ya emparejado que se soltó** aparece en la lista: al tocarlo la pantalla pide el código, pero entra con cualquiera,
  porque ya se conoce su llave. Para quitarle el paso está «Olvidar».
- **Repetidas: salen una vez si son del mismo álbum**, con el mismo título y artista. No cuentan acentos, signos, la edición («Deluxe», «Remaster») ni el
  número escrito en el título. Hasta 2 s de diferencia, o 10 s si es la misma pista. En otro álbum (un sencillo, un recopilatorio) salen las dos, para no
  dejar huecos.
- **Repetidas: un disco en un solo archivo** del otro teléfono no sale si aquí están sus canciones y juntas duran lo mismo. Al revés, sus pistas separadas aquí
  por un `.cue` o una ISO cuentan como canciones.
- **Repetidas: la huella de audio** solo se calcula con el teléfono cargando, y solo de las que se parecen. Mientras falta, la canción sale una vez y suena
  la de aquí; pero no se cambia por la del otro, ni con «Preferir la mejor», hasta estar seguros. El mismo archivo en los dos no la necesita.
- **Repetidas: con «Preferir la mejor»**, si la del otro no llega, suena la de aquí desde donde iba.
- **Biblioteca: los filtros de formato y calidad, el BPM y la búsqueda por letra** no conocen las canciones del otro teléfono. Al sonar se ve
  la letra que traiga el archivo; un `.lrc` aparte, todavía no.
- **Escuchar: usa una función de Android para leer un archivo por partes** (`openProxyFileDescriptor`). Se prueba una vez en cada teléfono, con datos
  inventados; donde no sirve, la canción se baja entera antes de empezar. Lo dice el registro de Depuración (`LECTURA_POR_PARTES`), y también por qué no
  llegó una canción (`DESCARGA`).
- **Escuchar: el motor no se tocó.** Espera hasta 6 s por los datos; después, el reproductor lo intenta 4 veces más donde iba y pasa a la
  siguiente.
- **Biblioteca: una canción del otro teléfono en la fila** se quita al irse él, y no vuelve sola a la fila.
- **Enviar: lo recibido va a `Descargas/Nepantla/Artista/Álbum`**. En Música, Android solo deja a una app poner audio, y la letra, la portada y el video no
  podrían ir con su canción. Se ve siempre, también con «Solo estas carpetas».
- **Enviar: la letra, la portada y el video que van son los que la app puede ver** en el teléfono que envía: los de las carpetas elegidas en Ajustes ›
  Biblioteca, o los que recibió. La portada de dentro del archivo va siempre.
- **Enviar: quien recibe no tiene que aceptar**, si los dos se comparten la música. Se avisa al llegar.
- **Enviar: `canvas.mp4` se envía y se guarda, pero la app solo muestra `cover.mp4`.**
- **Enviar: al desinstalar la app, lo recibido se queda**, pero la reinstalada ya no puede leer sus letras y portadas sueltas sin que se elija la carpeta.
- **Control: las canciones se reconocen por título, artista y duración.** Las que el otro no tiene suenan prestadas.
- **Temporales: se borran al dejar de controlar**, también si se conservó una: la guardada queda en la biblioteca, pero sale de la fila.
- **Temporales: si el control se va a media canción**, suena hasta donde llegó, que suele ser hasta el final.
- **Control: el ecualizador, la calidad y «Velocidad y tono»** de la pantalla son los del teléfono que se tiene en la mano, no los del que suena.
- **Control: el historial** lo anota el que suena.
- **Redes de invitados**, y algunas mesh, no dejan que dos aparatos se vean: ahí no conecta ni con la IP.
- **El anuncio en la red** lleva el nombre del teléfono: lo ve quien esté en el mismo Wi-Fi, solo mientras está encendido.
