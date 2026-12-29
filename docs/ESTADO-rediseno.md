# Rediseño de la app

Andrew aprobó empezarlo el 28 de diciembre de 2026, sobre unas maquetas. Va por partes, cada una con su APK. Nada se une a `main` sin su orden.

## Las partes

| Parte | Qué lleva | Estado |
|---|---|---|
| 1. La base | Cinco pestañas (Inicio, Biblioteca, Radio, Sonido y Ajustes), mini y pestañas en una pieza, Listas en Biblioteca, Juntos en Inicio y Ajustes, ajolote | App 0.24.0, interfaz 0.29.0. Sin probar en un teléfono |
| 2. Sonido | Ecualizador global, de lista y de canción; su gráfica nueva; temporizador con tiempo a gusto; velocidad con BPM | App 0.26.0, interfaz 0.31.0. Sin probar en un teléfono |
| 3. Reproductor | La fila al deslizar hacia arriba, compartir la letra como imagen y detalles de la canción | Puntuar, en la app 0.25.0 (`Puntuar.kt`); lo demás, en la 0.27.0, interfaz 0.32.0 (`FilaDelReproductor.kt`, `CompartirLetra.kt`, `DetallesDeCancion.kt`). Los detalles no dicen el sello ni el ISRC: Core no los entrega. Sin probar en un teléfono |
| 4. Biblioteca y perfil | Lista y artista como el álbum, carpetas, filtros, lupa en Ajustes, perfil y compartirlo | App 0.28.0, interfaz 0.33.0 (`Carpetas.kt`, `BuscarAjuste.kt`, `PortadaDeLista.kt`, `PerfilConMusica.kt`, `CompartirPerfil.kt`, `AvisoDeshacer.kt`). El artista ya era como el álbum y no cambió. Sin probar en un teléfono |
| 5. Radio | Carrusel y dial, escuchadas hace poco, carpeta de audiolibros | App 0.29.0, interfaz 0.34.0 (`RadioEnVivo.kt`, `AudiolibrosEnRadio.kt`, `MarcasAudiolibro.kt`). Sin probar en un teléfono |
| Revisión de calidad con espectro | Se abre al tocar la insignia. Mide Cuiclatl 0.5.0 | Andrew la pidió ya el 28 dic 2026 (19:44). Hecha en `adrcldev/project-thread-txz99w`; falta el teléfono. Sin «Guardar» ni «Comparar», que salían en el dibujo |
| 6. Después de la RC, si Andrew quiere | Podcasts, radio por país | Sin decidir |

## Decisiones de Andrew (28 de diciembre de 2026)

- El modo de salida son dos botones arriba, BitperfectXMixed y BitPerfect, y Automática en grande abajo. Así van los grupos de varias opciones.
- BitperfectXMixed va en RGB que se mueve, porque es lo personalizado; BitPerfect, en dorado.
- El reproductor grande se queda como está, y el ecualizador conserva su diseño. La onda es la que la app ya genera del audio.
- Los artistas van en forma de galleta, y las listas en cuadrado con cuatro portadas.
- El ecualizador de Sonido es solo el global. El de una lista sale al mantenerla presionada o en sus opciones; el de una canción, en su menú; el de un álbum, en el suyo.
- De su revisión de la 0.29.0 (28 dic 2026, 20:00): en oscuro no se veían las opciones sin elegir; Sonido va en medio de la barra; el cuadro de Inicio lleva varias mezclas; la foto del perfil, la forma de los artistas; una opción para preferir la imagen de la carpeta, y un respaldo automático. Pidió revisar pantalla por pantalla contra la propuesta, porque varias quedaron con el diseño de antes.
- 28 dic 2026, 20:39: un filtro por géneros en «Ordenar y filtrar»; retomar los audiolibros y ponerles marcas; y los bits y los kHz de la salida, que no encontraba. En su carpeta de Drive no había ningún audiolibro: se prueba con datos generados.
- El ajolote, con las branquias más definidas: aprobado ese día.
- Puntuar se cambia entre «Me gusta» y estrellas, y en el reproductor van más pequeños que en la maqueta.
- Solo las de 5 estrellas son favoritas; las de 4 son las preferentes, un poco más abajo (28 dic 2026, 19:42). Que sea una lista propia es lectura de Claude.

## Decisiones de Andrew (29 de diciembre de 2026), al probar la 0.30.0

Hechas en la app 0.31.0, interfaz 0.36.0. Falta que las vea en su teléfono.

- La barra de arriba para lo elegido no le gustó: vuelve el panel que sale desde abajo (`DesdeAbajo`, en `SeleccionEIndice.kt`, y `PanelListas.kt`).
- En los menús, el título fijo y lo demás se mueve, como en Biblioteca (`PaginaFija.kt`). Nada cambia de alto al deslizar.
- Las tarjetas de Inicio, con la animación de su video. La fila del reproductor, sin cambio de color ni recarga de la portada.
- «Disco 1» en una burbuja unida a la lista, con el mismo aire arriba y abajo.
- Los ajustes rápidos del ecualizador, como los demás grupos: Plano va abajo en grande, porque quita lo demás.
- Compartir perfil y letra: una etiqueta por opción, y el fondo sin cuadros.
- «Diagnóstico de reproducción» pasa a ser «Cadena de audio» (`CadenaDeAudio.kt`), aprobada a las 13:17: un renglón por paso, lleno si cambia o lleva la música y vacío si está apagado; lo
  técnico, al tocarlo. El orden es el de Core. Elección de Claude: canales, velocidad, crossfeed, efectos y limitador solo salen si hacen algo, y el motor y la transición van en un renglón aparte.
- Radio: HLS, estaciones de México y Japón integradas, buscar por nombre y consultar un directorio de internet con aviso (`docs/ESTADO-funciones.md`).

## Elecciones de Claude, por confirmar

- El orden de las pestañas, y que Juntos deje de ser una: es un botón en Inicio y una fila en Ajustes.
- «Preferentes» solo sale si se puntúa con estrellas, y la mezcla de hoy prefiere las de 4 y 5. Una favorita sin estrellas vale 5. Ordenar y filtrar por estrellas va en la parte 4.
- La gráfica del ecualizador es la curva sobre las barras, y es la que calcula el motor: donde dos bandas se suman, pasa de los tiradores.
- En el reproductor quedan los dos ecualizadores, el global y «Asignar EQ». Los efectos solo están en el global.
- «Recordar para esta canción» manda sobre la lista. Al encenderlo, la velocidad general vuelve a 1x.
- «Deshacer» sale al quitar canciones de una lista. Borrar una lista entera sigue preguntando antes, porque también se van su imagen y su sonido.
- Una lista con canciones de menos de cuatro álbumes lleva una sola portada. En la búsqueda, siempre una.
- La imagen del perfil empieza con el nombre, las cifras, las canciones y los artistas; los álbumes y la biblioteca se agregan.
- Mover el dial cambia de estación solo si la radio ya sonaba; en silencio, nada más la enseña. Las estaciones favoritas van primero.
- En Radio no aparece «Podcasts» mientras no existan. Una carpeta de audiolibros queda también entre las de música: al quitarla, sus archivos vuelven a la música.
- Un tema que dice el estilo de su mini reproductor o de su barra los conserva separados, como antes.
- El cuadro de Inicio lleva «Mezcla de hoy» y hasta cuatro de las que se arman solas, que cada día empiezan por otra. El botón de mezclar toda la biblioteca se quitó de ahí: está en Biblioteca › Canciones.
- De noche, una opción sin elegir es un velo claro sobre lo que tenga debajo, no otra superficie: así se ve también con la portada detrás y en negro AMOLED (`OpcionesDeNocheTest`).
- Imagen de la carpeta (`CarpetasMusica.portadaDeCarpeta`): apagado, como hoy: manda la que trae la canción y la de su carpeta es el respaldo. Encendido, al revés. Android solo deja ver las imágenes de las carpetas elegidas en Ajustes, y la app lo dice.
- Bits y frecuencia (`planDelModo`): antes solo contaban en Avanzado. Como ahora siempre se ven, cuentan siempre; de fábrica van en automático y no cambian nada. Lo que se haya escogido antes en Avanzado vuelve a valer.
- Audiolibros (`LibrosEnCurso.kt`, `HojasDeLibro.kt`): se apunta por archivo. Tocar un libro lo sigue; sus partes están en ⋮. En Inicio va primero el que se está oyendo. A menos de 5 segundos del final, una parte cuenta como acabada. Las marcas y el avance van en el respaldo `.nep`.
- Repaso pantalla por pantalla: lo que se queda distinto del dibujo. Volumen parejo sigue con botones, como él lo pidió. «Dónde suena» no enlista los audífonos: Android no deja cambiarse a ellos desde la app, y se abre su ventana. Los archivos dañados salen en una hoja y no en una página. No se quitó ningún texto; las tecnologías externas pasaron de «Acerca de» a su propia página.
- Respaldo automático (`RespaldoAutomatico.kt`): apagado de fábrica; cada día, semana o mes; conserva 3, 5 o 10 y solo borra los que hizo él. Sin permiso nuevo: tras reiniciar el teléfono sigue al abrir la app. Escogió Claude los tiempos y los números.
