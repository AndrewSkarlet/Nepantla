# Registro de cambios

Lo que cambió en cada versión de la app, en pocas palabras. El detalle, con los números de la interfaz y del motor, está en la app: Ajustes › Acerca de › Qué cambió en esta versión.

Todas son betas de diciembre de 2026.

## 0.36.2

- Con un tema que quita pestañas de la barra (los tres que imitan otras apps lo hacen), Ajustes saltaba solo a otra pantalla y no se podía abrir.

## 0.36.1

- La app ya no se cierra a veces al abrirla con un tema que empieza en Biblioteca.

## 0.36.0

- Los temas deciden qué lleva cada pantalla y en qué orden, y qué se esconde: el reproductor, el mini reproductor, Inicio, las pestañas y las listas de canciones.
- También los botones de la notificación.
- NepantlaFy, NepantlaBuz y NepantlaMusic cambian toda la app.
- «Piezas», en el editor de temas, para armarlos sin escribir código.

## 0.35.1

- Con Continua o Bucle, «anterior» en la primera canción de la fila pasa al álbum anterior.
- En mezclado e infinito, la fila lleva 8 canciones por venir y las 8 anteriores. Lo que agregas tú no se esconde.

## 0.35.0

- Con una llamada o cuando otra app toma el audio, la música se calla enseguida.
- Al pausar: ni un pedacito viejo al volver en BitperfectXMixed, ni un salto de volumen si se estaba adelantando.
- El compresor en Fuerte sube menos el siseo, y la reverberación ya no empieza vacía al adelantar.
- Los visualizadores no se traban al empezar, y los archivos dañados afectan menos a «Sonido más abierto» y al DSD comprimido.
- Nepantla Depuración › DAC USB queda solo con «USB Exclusive Directo».
- Al pausar con unos audífonos USB que tardan en soltarse, como los EarPods, un aviso dice que esperes unos segundos antes de abrir otra app.

## 0.34.1

- Bloquear y desbloquear el teléfono, o recibir avisos, ya no apaga BitPerfect ni BitperfectXMixed.
- Con «Soltar el DAC al pausar» apagado, los sonidos del teléfono ya no deberían cortar la música.

## 0.34.0

- Al volver de otra app, directo al DAC, la música espera a que Android termine con él: retomarlo antes la interrumpía.
- Soltar el DAC al pausar se puede apagar.
- EarPods en teléfonos que los usan como USB Audio 3: se toma solo su salida, a 48 kHz, y ya no hay que reconectarlos al salir.
- Si Android interrumpe la música, ya no se pierden unos milisegundos, y Depuración anota cuándo se suelta y se retoma el DAC.

## 0.33.0

- BitPerfect y BitperfectXMixed sueltan el DAC al pausar, para que otras apps suenen por él, y lo toman otra vez al seguir.
- Si el DAC no deja mover su volumen, BitPerfect sale siempre al máximo; la primera vez avisa y espera respuesta.
- Si Android interrumpe la música que va directo al DAC, se repite lo que faltó.
- Experimentos en Nepantla Depuración, apagados: «USB Exclusive Directo» (cada canción con sus propios bits) y seguir el ritmo de los DAC asíncronos.

## 0.32.2

- Directo al DAC, el sonido se apaga más suave al saltar y al adelantar.
- BitPerfect ya no cambia los bits del DAC entre canciones: las de 16 van dentro de 24, con las mismas muestras.

## 0.32.1

- Directo al DAC, saltar de canción o cambiar de frecuencia ya no corta el sonido de golpe.
- Un envío que el DAC no acepta ya no se toma por una desconexión: se prepara otra vez y la música sigue.
- Depuración dice por qué una canción va por BitperfectXMixed, quién baja el volumen y por qué se perdió el DAC.

## 0.32.0

- BitPerfect manda cada canción con los bits y la frecuencia de su archivo, sin suavizar nada, y dice cuánto se comprobó de lo entregado al DAC.
- Si el DAC no acepta una canción, esa va por BitperfectXMixed con aviso, o la música se detiene, como elijas.
- BitperfectXMixed puede llevar una misma frecuencia de salida para todas las canciones.
- Directo al DAC, el volumen máximo se puede subir de 100 a 120.
- Subir y bajar el volumen del DAC ya no lo deja más bajo.
- La burbuja del reproductor dice solo BitPerfect o BitperfectXMixed, en su color.

## 0.31.0

- Radio: suenan las estaciones HLS, hay estaciones de música de México y de Japón, y se buscan por nombre, también en un directorio de internet con aviso.
- Inicio: las tarjetas de arriba se encogen y crecen al deslizarlas.
- La fila del reproductor ya no cambia de color ni recarga la portada al subir y bajar.
- Las opciones de lo elegido vuelven a salir desde abajo.
- Menús con el título fijo y sin saltos de alto.
- «Disco 1» en una burbuja unida a sus canciones.
- Ajustes rápidos del ecualizador en botones unidos.
- «Cadena de audio» en lugar de la lista larga de diagnóstico: del archivo a la salida, un dato por paso.
- Compartir perfil y letra: opciones con su nombre y fondo sin cuadros.

## 0.30.0

- Con estrellas, solo las de 5 son favoritas. Las de 4 van en una lista nueva, Preferentes.
- Revisión de calidad con espectro, al tocar la insignia del reproductor.
- Audiolibros: siguen donde te quedaste y se les pueden poner marcas.
- Los bits y la frecuencia de la salida están siempre a la vista en Sonido, y valen sin encender las opciones avanzadas.
- Los géneros tienen su lugar en «Ordenar y filtrar».
- Respaldo automático cada día, semana o mes.
- Widget para la pantalla de inicio, que sigue al tema. Un `.neptema` puede traer el suyo.
- Preferir la imagen de la carpeta antes que la que trae la canción.
- Temporizador: «Fin de la canción» sigue a la que escojas al controlar otro teléfono, y los minutos cuentan aunque el teléfono duerma.
- Android 10: borrar varias canciones ya no se queda a medias.
- En el modo oscuro ya se ven las opciones sin elegir.
- Biblioteca, Ajustes, Apariencia, Temas, Perfil, Juntos y Modo fiesta, con el diseño de la propuesta.
- Inicio: varias mezclas que se deslizan. Sonido pasa al medio de la barra.

## 0.29.0

- Radio: las estaciones pasan como tarjetas, con su dial. Se pueden marcar favoritas, y quedan a la mano las que escuchaste hace poco.
- Audiolibros en la pestaña Radio, con su propia carpeta: cada carpeta de adentro, o cada archivo suelto, es un libro.
- El temporizador, la velocidad y los detalles se abren completos, con su botón a la vista.

## 0.28.0

- Ver tu música por carpetas, desde Canciones.
- Ordenar y filtrar por estrellas, y los filtros puestos se ven arriba y se quitan de uno en uno.
- La lupa de Ajustes, solo para ajustes.
- El perfil lleva alrededor de tu foto la música que suena, y se puede compartir como imagen.
- Las estaciones de radio salen en la búsqueda.
- Al quitar canciones de una lista, «Deshacer».

## 0.27.0

- Compartir la letra como imagen: hasta cinco líneas, con cuatro fondos y tres formas.
- La fila sale deslizando el reproductor hacia arriba.
- Detalles de la canción por grupos, con su ritmo y su tono.

## 0.26.0

- Temporizador a tu gusto, de 5 minutos a 3 horas.
- Velocidad por pulsos por minuto (BPM), y tocando al ritmo que quieras.
- La velocidad y el tono se pueden recordar para una sola canción.
- El ecualizador dice qué se está ajustando: el global, una lista, una pista, un álbum o un dispositivo. En el modo gráfico, la curva va sobre las barras.

## 0.25.0

- Puntuar canciones con «Me gusta» y «No me gusta», o con estrellas. Se elige en Ajustes › Biblioteca; de fábrica siguen solo las favoritas.

## 0.24.0

Primera parte del rediseño.

- Pestaña Sonido: cómo suena de verdad la canción de ahora, los tres modos (BitperfectXMixed, BitPerfect y Automática) y todo lo del audio en un solo lugar.
- Las listas están ahora en Biblioteca, junto a álbumes, canciones y artistas.
- «Juntos» es el nuevo nombre de «Conectar teléfonos»: se abre desde Inicio y desde Ajustes.
- El mini reproductor y las pestañas son una sola pieza.
- Ajustes más corto, con un solo interruptor de opciones avanzadas.
- El ajolote tiene branquias más definidas.

## 0.23.0

- Fundido al pausar y al seguir: viene encendido, corto, y se puede alargar o apagar.
- Balance y sonido mono.
- Compresor, sonido más abierto y reverberación, debajo del ecualizador. Vienen apagados.
- «Mis audífonos»: ajustes del ecualizador para unos 6000 modelos, con buscador.
- «Tu imagen»: vuelven las chispas de antes, con menos en pantalla, y la letra va al centro.

## 0.22.0

- Conectar teléfonos: a los 5 minutos sin nadie queda en reposo. Ya no busca, pero si el otro teléfono abre Nepantla se conectan solos. Su notificación se queda, y desde ahí se apaga.

## 0.21.0

- Las extensiones que son otra app vienen apagadas. Al activar una ves quién la firmó y qué permisos pide, y si cambia la firma, Nepantla vuelve a preguntarte.
- Cada una dice si es «De Nepantla» o «De terceros», comprobado con su firma.
- La política de privacidad y Ajustes › Extensiones explican quién responde por las que instalas.
- «Tu imagen»: chispas que suben y se deshacen, y una lluvia más realista: pocas en lo tranquilo y muchas cuando sube la música. Se quitó el fuego. Los medidores son más pequeños, negros, y se pueden quitar.

## 0.20.0

- Modo fiesta por turnos o abierta: en la abierta cada quien pone las canciones que quiera. Solo quien hace la fiesta acomoda la fila, arrastrando.

## 0.19.0

- «Siempre activado»: el visualizador que escojas se ve en el reproductor, y a los 5 segundos sin tocar se quitan los controles. Viene apagado.

## 0.18.0

- «Tu imagen»: se mueve con los graves, la voz o todo, con partículas, la letra y medidores redondos. Sin imagen tuya, usa la portada.
- El agujero negro lanza chorros cuando la música sube.
- Los visualizadores van más a tiempo, y se pueden retrasar si se adelantan a lo que oyes.
- Con el USB exclusivo ya se ven los videos, y no sale el aviso de que la música suena en otro teléfono.
- Al compartir biblioteca, de un álbum que ya tienes solo aparece lo que te falta.

## 0.17.0

- Modo fiesta: tus invitados entran con un QR o un código, ponen canciones y ven la fila.

## 0.16.0

- Videos musicales en el reproductor: un video junto a la canción, con su mismo nombre.
- El Descargador, la primera extensión que es una app aparte. Se instala por separado: [Nepantla Downloader](https://github.com/AndrewSkarlet/Nepantla-Downloader-).

## 0.15.0

- Extensiones, con tres visualizadores: tu imagen, un agujero negro y las bandas.

## 0.14.1 a 0.14.3

- La música vuelve sola después de una llamada larga, si los audífonos pierden el contacto un momento, o al cambiar de salida varias veces seguidas.
- Conectar teléfonos funciona con la pantalla apagada, y ya no se queda buscando sin fin.
- El temporizador de apagado funciona con la pantalla apagada.
- La versión rápida de la app ya abre.
- NepantlaFy es oscuro, con un modo claro opcional, y los temas cambian también los álbumes y las listas.

## 0.14.0

- «Recordar al abrir»: vuelve al modo directo si está tu DAC. Viene apagado.
- Si la app se cerró de golpe en modo directo, puede devolver el DAC como estaba.

## 0.13.0

- La vibración con la música se ajusta: con qué vibra, qué tan fuerte y cuánto sigue.

## 0.12.0 y 0.12.1

- Temas nuevos, listas con su propio sonido, BitperfectXMixed y vibración, juntos en una sola app.
- La letra de la app es Google Sans, o la de tu teléfono.
- **La cola, los ecualizadores y la biblioteca que guardaron versiones anteriores pueden empezar de cero.** No toca tu música.

## 0.11.0

- Los temas cambian también el reproductor y la barra de abajo, y pueden llevar su propia fuente.

## 0.10.0

- Una lista puede tener su propia velocidad, tono, cambio de canción y volumen parejo.
- El teléfono puede vibrar con los graves. Viene apagado.

## 0.9.0

- «Bit perfect»: con un DAC USB, la música le llega sin cambios, y si una canción no llega intacta te dice por qué.

## 0.8.0

- Volumen parejo en modo Automático: por álbum si oyes un disco en orden, y por canción si vas mezclando.

## 0.7.0

- Temas: colores, fondo, letra y esquinas de toda la app. Se comparten en un archivo `.neptema`.

## 0.6.0

- Numeración nueva: la app, el motor y la interfaz llevan cada uno su versión.
