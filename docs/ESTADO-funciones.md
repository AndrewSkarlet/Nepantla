# Estado de las funciones de motor/0.30.0

La lógica de las cuatro está hecha y probada en la PC. **Nada se ha probado en un teléfono.** En la interfaz están
el candado y ∞, en «A continuación», y las playlists automáticas, en Inicio.

| # | Función | Lógica | Interfaz |
|---|---|---|---|
| 1 | Bloquear las siguientes | Lista | Conectada |
| 2 | ∞: seguir con parecidas | Lista | Conectada |
| 3 | Playlists automáticas | Lista | Conectada |
| 4 | Hojas `.cue` e ISO de SACD | Lista | Conectada |

## Listas avanzadas y ecualizador apagado

Pedido de Andrew, 26 de diciembre de 2026: activar los ajustes de las listas avanzadas, y que el ecualizador apagado no se pueda mover. Hecho en Nepantla
0.10.0 e interfaz 0.14.0. **Sin probar en un teléfono.** Cómo funciona, en `CONTRATO_INTERFAZ.md` («Listas Estándar y Personalizadas»).

- **Elección de Claude, por confirmar:** mover la velocidad en el reproductor mientras suena una lista con la suya cambia la de la lista, no la general.
- **Falta oír:** entrar y salir de una lista con otra velocidad, mezcla o volumen parejo; editarla mientras suena; y con bit perfect encendido.
- Favoritas, Más escuchadas y las automáticas no tienen «Avanzada»: usan los generales.

## Vibrar con la música

Pedido de Andrew, 26 de diciembre de 2026 (Nepantla 0.10.0, motor 0.39.0, interfaz 0.14.0). En Ajustes › Comportamiento, apagado de fábrica. Andrew dudó entre
Comportamiento y Apariencia; escogió Claude. **Sin probar en un teléfono.**

- El motor busca los golpes (de fábrica, los graves: hasta 100 Hz) en una copia de lo que ya va al búfer (`motor/src/vibracion.rs`). El sonido sale idéntico, también con
  bit perfect: lo comprueba `pruebas_cadena/vibracion.rs`. Apagado no analiza nada.
- **A tiempo con lo que se oye:** cada salida dice cuánto le falta por sonar. AAudio y AudioTrack lo miden; en USB exclusivo son los 200 ms de su búfer. Por
  Bluetooth depende de que los audífonos le digan su retraso al teléfono.
- Vibra la app (`Vibracion.kt`), solo mientras suena algo en este teléfono, música o radio. En pausa, al buscar o al saltar se olvida lo que iba en camino.
- Sin control de intensidad, los golpes flojos no se sienten y los fuertes duran más.
- **Andrew la probó** el 26 de diciembre de 2026: «me gusta como está». Pidió poder configurarla (Nepantla 0.13.0, motor 0.40.0, interfaz 0.19.0; **sin
  probar en un teléfono**): con qué vibra (graves, voz o general), intensidad de 10 a 150 % y cuánto sigue, de «poco» a «detallado». De fábrica queda como
  la que probó. La «voz» son los tonos de 300 a 3000 Hz de la mezcla: aproximada, no la voz separada. Un cambio se siente en 1 s o menos.
- **Supuestos por comprobar en un teléfono:** los 20 ms de adelanto por lo que tarda el motor de vibración, que siga con la pantalla apagada, y que Android la
  calle con el ahorro de batería o si la vibración de multimedia está apagada en sus ajustes.
- **Límites:** en un audiolibro, una voz grave puede hacerlo vibrar. PlaylistDJ no vibra.

## Respaldos `.nep`

Pedido de Andrew, 26 de diciembre de 2026: exportar las configuraciones a un archivo `.nep` y poder restablecerlas. Hecho en la interfaz 1.6.1, en
Ajustes › Respaldo. **Sin probar en un teléfono.** El formato, en [FORMATO_NEP.md](FORMATO_NEP.md).

- **Interpretación de Claude, por confirmar con Andrew:** además de los ajustes lleva ecualizadores, favoritos, listas, historial, radio, correcciones de BPM y
  tonalidad, audiolibros marcados, perfil e imágenes elegidas.
- Restaurar **reemplaza**, no junta. Antes se guarda solo lo que había, y «Deshacer la última restauración» vuelve ahí. La app se vuelve a abrir.
- Cada canción se busca por sus señas, no por su id. Las que falten se reconocen si llegan después; las pistas de `.cue` y SACD, no: se restaura otra vez.
- Un ajuste nuevo va en `AJUSTES_NEP` o en `AJUSTES_FUERA` (`Respaldo.kt`). Si se olvida, falla `RespaldoTest`.
- **Falta ver en un teléfono:** guardar en el teléfono y en la nube, restaurar en el mismo y en otro, que la app vuelva a abrirse sola, y deshacer.

## Radio, «Compartir letra» y ecualizador por dispositivo

Decisión de Andrew, 25 de diciembre de 2026: lo que decía «Próximamente» no se esconde, se hace. En la radio, estaciones de muestra que se puedan borrar, y cada
quien agrega sus enlaces. Las tres están conectadas (`CONTRATO_INTERFAZ.md`). La radio ya suena en el teléfono de Andrew (25 de
diciembre); de «Compartir letra» y del ecualizador por dispositivo no ha dicho nada.

- **Pedido de Andrew, 25 de diciembre de 2026:** la pantalla de la radio se queda como está, y se minimiza deslizándola como el reproductor principal. La radio va en
  el mini reproductor, sin tiempos: un toque vuelve a su pantalla y deslizarla la quita. Usa el ecualizador y el remuestreador que él eligió. Hecho, sin probar en un teléfono.

- **Pedido de Andrew, 29 de diciembre de 2026:** HLS (`FlujoHls.kt`), más estaciones integradas (de música de México y de Japón), buscarlas por su nombre, y también
  en un directorio de internet, con aviso y con la privacidad al día. Se escogió Radio Browser (`DirectorioRadio.kt`): abierto, sin cuenta y con sus datos de dominio
  público. Los enlaces integrados de Japón y Suiza son los que publica cada estación; los del IMER (México) salen de una lista de GitHub. **Ninguno de los nuevos se
  ha oído:** HLS está probado con tonos generados, y el directorio, con respuestas inventadas.
- **De la radio falta:** mostrar el título cuando se oye y no cuando llega. Entre canciones de una estación en Ogg se vuelve a conectar, y
  puede haber un corte.
- **Se quitó el corazón** del reproductor de radio («Guardar en tus estaciones»): todas las que hay ya son suyas.
- **«Otras TV y bocinas»** (DLNA y FCast) espera un plan.

## Fotos y descripciones de artistas y álbumes

Pedido de Andrew, 26 de diciembre de 2026, para la RC. Hecho en la interfaz 1.6.1. **Sin probar en un teléfono ni contra los servicios de verdad:** las pruebas
usan respuestas inventadas con la forma que documenta cada uno.

- Apagado de fábrica: Ajustes › Biblioteca › Artistas › «Fotos y descripciones». Se consulta al abrir un artista o un álbum, o todos con «Descargar las que faltan».
- **De dónde sale:** MusicBrainz identifica, y Wikidata lleva al artículo de Wikipedia (en español; si no hay, en inglés) y a la foto de Wikimedia Commons. La
  portada, de Cover Art Archive y solo si el álbum no tiene. Hay descripción de un álbum solo si tiene artículo en Wikipedia y MusicBrainz lo enlaza.
- **Con duda no se muestra nada.** El artista, con las reglas de `ResolutorMusicBrainz`; el álbum, con las de `elegirAlbum`: mismo nombre (sin «Deluxe», «SACD»…),
  mismo artista y un solo candidato.
- **Orden de la imagen del artista:** la que eligió la persona, la de internet, la portada de un álbum, la inicial.
- Una foto sin licencia conocida no se usa. Bajo el texto van la fuente y la licencia, con sus enlaces.
- Se guarda en `noBackupFilesDir/fichas`: no entra en la copia de Android ni en los archivos de música.
- **Por aprobar por Andrew:** el texto nuevo de la política de privacidad («Fotos y descripciones»).
- **Límites:** «Descargar las que faltan» sigue solo mientras Android no cierre la app. Las portadas de Cover Art Archive son de sus discográficas.
- **Ritmo** (interfaz 0.8.2, pedido de Andrew, 26 dic 2026): el límite de MusicBrainz se cuenta de inicio a inicio, y se bajan hasta tres fichas a la vez para que Wikipedia conteste
  mientras MusicBrainz obliga a esperar. A cada servicio, de una en una. Si pide esperar, esperan todos y se va más despacio un rato. En pantalla solo se cuenta una
  espera de más de 10 segundos: antes, cada «espera» de MusicBrainz salía como «Esperando conexión Wi-Fi».

## Qué debes conectar

### 3 · Playlists automáticas

Conectadas en la interfaz 1.4.0 (25 dic 2026): Andrew las quiere en la RC, y comprobó en su teléfono que se arman. Ese día decidió que van en
**Inicio** y no donde uno guarda sus playlists: se movieron en la 1.4.1. **Falta ver la fila de Inicio en un teléfono.**

- [x] `PlaylistsAutomaticas.actualizar(context)` al abrir Inicio, al cambiar la biblioteca y al terminar el análisis. También al empezar a buscar o al
      volver a una de ellas, si aún no están armadas.
- [x] Se ven en Inicio, en «Hechas para ti» (`FilaDePlaylists`), y solo las que tienen al menos 8 canciones. En Listas quedan Favoritas, Más escuchadas y las tuyas.
- [x] Al abrirlas conservan su orden (`ordenInicialDeAutomatica`), y su `detalle` va bajo el título.
- [x] «Playlists por ritmo» (`PantallaAnalizador.kt`) ya no dice «Próximamente».
- [x] Salen al buscar (`automaticasBuscables`).

| Playlist | De dónde sale |
|---|---|
| Tu mezcla | Análisis e historial: lo parecido a las 5 que más escuchas, sin ellas |
| En repetición | Historial: 2 veces o más entre este mes y el anterior |
| Redescubre | Historial: 3 veces o más, y ninguna en esos dos meses |
| Sin escuchar | Historial: nunca, las más nuevas primero |
| Con energía / Tranquilas | Análisis: el tercio más intenso o más suave **de tu biblioteca** |
| Para correr | Análisis: 150 a 185 BPM, o la mitad |

Las del análisis cambian cada día y van encadenadas por ritmo y tonalidad. Sin «Analizar mi música», no salen.

### 4 · Hojas `.cue` e ISO de SACD

Conectadas en la interfaz 1.5.4 y el motor 0.34.4 (pedido de Andrew, 25 dic 2026). **Sin probar en un teléfono.**

- [x] Cada disco en un solo archivo sale separado en sus pistas, en Canciones, Álbumes, Artistas y la búsqueda (`conPistasDeCue`, en
      `DatosBiblioteca.desde`). El disco entero ya no sale en las listas, pero sigue en `porId`: una playlist o una fila de antes que lo tenga no lo pierde.
- [x] Lo mismo con las ISO de SACD: Core lee su índice (`pistas` en `nativeMetadatos`) y se guarda en la tabla `indices`. Las que ya estaban en la
      biblioteca se leen solas al volver a recorrer las carpetas. Si la ISO tiene además su `.cue`, manda la hoja.
- [x] **La hoja dentro del FLAC** (etiqueta CUESHEET, motor 0.36.0, 26 dic 2026): Core la entrega (`cue`) y sigue el camino del índice de una ISO. Solo se abren los FLAC
      de 10 minutos o más. Si hay además un `.cue` aparte, manda ese. Una canción ya separada que conserva la hoja del disco entero no se toca. **Sin probar en un teléfono.**
- [x] Varios discos del mismo álbum que no dicen su número se numeran por el nombre del archivo («CD1», «CD2»). Un disco de varios artistas es un solo álbum.
- [x] «Agregar carpeta», en Ajustes › Biblioteca, dice que hace falta para las ISO y los `.cue`.
- [x] «Eliminar» explica que no se borra por pistas; «Compartir» avisa que va el disco completo, y «Detalles» dice en qué archivo está.
- [x] **Portada** (interfaz 1.5.5): una ISO no trae ninguna, así que se busca en su carpeta: la que se llama como el disco, las de siempre (`cover`, `folder`…),
      una que diga «front» o «portada», la única que haya, o dentro de «Scans», «Artwork» y parecidas. «Buscar cambios» vuelve a buscar las que faltaban.
- [x] «Enviar» a otro teléfono manda el archivo, con su `.cue`.

Una pista ya es una `Cancion` normal (con `tramo`): reproducirla, encolarla, favoritas, listas y el EQ por canción
funcionan sin cambios.

## Ya conectado, para revisar en el teléfono

### 1 · Candado

- Al cerrarlo, las que siguen quedan fijas: no las cambian el aleatorio, arrastrar ni tocar otra canción. Esa suena ya y
  después siguen las bloqueadas.
- «Reproducir siguiente» y «Agregar a la fila» ponen lo nuevo **detrás de las bloqueadas**. El aviso lo dice:
  «Sonarán después de las bloqueadas».
- Se abre solo al llegar a la última bloqueada. Se guarda con la fila.
- Está en el encabezado, primero de los cinco botones (40 dp cada uno). Si no caben junto al título, bajan los cinco a un
  renglón propio.

### 2 · ∞

- Al sonar la última, agrega 10 parecidas, y así sin fin. No repite lo de la fila hasta que haya sonado media biblioteca.
- Si la canción no está analizada, sigue con el mismo artista y luego al azar.
- Es aparte del modo de repetición: solo actúa con «Hasta el final» y «Continua». Con los demás, el aviso lo dice.
- Después de un audiolibro no agrega nada.

## Límites conocidos

- **Codificación de un `.cue`**: se leen UTF-8, UTF-16, Windows-1252 y Shift-JIS. Una hoja no dice cuál usa: gana aquella
  con la que existe el archivo que nombra y, si el nombre no lo aclara, la que parece por su contenido. Otras (chino,
  coreano, cirílico antiguos) salen con letras cambiadas.
- **`.cue` dentro del archivo**: solo en FLAC y como etiqueta CUESHEET. Ni en APE o WavPack, ni en el bloque CUESHEET propio del FLAC, que no lleva títulos.
- **ReplayGain de un `.cue`**: todas las pistas usan el del archivo entero, como un álbum. No se leen los `REM REPLAYGAIN`.
- **Análisis de un `.cue`**: el BPM, la tonalidad y la energía son del archivo entero, así que sus pistas no salen en las
  playlists automáticas ni como parecidas.
- **Otro teléfono**: ve el disco entero como una sola canción, y una pista suelta no se le puede prestar al controlarlo.
- **Títulos de un SACD** en japonés, chino o coreano: no se leen, y salen como «Pista 3».
- **El mismo álbum en dos formatos** (la ISO y un FLAC con `.cue`) sale junto, como disco 1 y disco 2.
- **Letra**: una pista muestra la del archivo entero, si trae.
- **Exportar a `.m3u8`** una lista con pistas de `.cue` escribe la ruta del archivo entero.
- **MKA con `.cue`**: entre dos pistas se puede perder o repetir hasta 1 ms (Matroska redondea sus tiempos). En los demás
  formatos sin pérdida la unión es exacta.

## Unida con los códecs

`motor/0.29.0` (los formatos nuevos) se juntó con esto en la **0.31.0**: el PR sale de esa rama. Los formatos y lo que les falta, en
[ESTADO-codecs.md](ESTADO-codecs.md). Una pista de un `.cue` también puede ser un trozo de un archivo de esos formatos.
