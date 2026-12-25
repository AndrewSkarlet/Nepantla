# Estado de las funciones de motor/0.30.0

La lógica de las cuatro está hecha y probada en la PC. **Nada se ha probado en un teléfono.** En la interfaz están
el candado y ∞, en «A continuación», y las playlists automáticas, en Inicio.

| # | Función | Lógica | Interfaz |
|---|---|---|---|
| 1 | Bloquear las siguientes | Lista | Conectada |
| 2 | ∞: seguir con parecidas | Lista | Conectada |
| 3 | Playlists automáticas | Lista | Conectada |
| 4 | Hojas `.cue` | Lista | **Falta conectar** |

## Radio, «Compartir letra» y ecualizador por dispositivo

Decisión de Andrew, 25 de diciembre de 2026: lo que decía «Próximamente» no se esconde, se hace. En la radio, estaciones de muestra que se puedan borrar, y cada
quien agrega sus enlaces. Las tres están conectadas (`CONTRATO_INTERFAZ.md`). La radio ya suena en el teléfono de Andrew (25 de
diciembre); de «Compartir letra» y del ecualizador por dispositivo no ha dicho nada.

- **Pedido de Andrew, 25 de diciembre de 2026:** la pantalla de la radio se queda como está, y se minimiza deslizándola como el reproductor principal. La radio va en
  el mini reproductor, sin tiempos: un toque vuelve a su pantalla y deslizarla la quita. Usa el ecualizador y el remuestreador que él eligió. Hecho, sin probar en un teléfono.

- **De la radio falta:** HLS (`.m3u8`), y mostrar el título cuando se oye y no cuando llega. Entre canciones de una estación en Ogg se vuelve a conectar, y
  puede haber un corte.
- **Se quitó el corazón** del reproductor de radio («Guardar en tus estaciones»): todas las que hay ya son suyas.
- **«Otras TV y bocinas»** (DLNA y FCast) espera un plan.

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

### 4 · Hojas `.cue`

- [ ] **Mostrar las pistas en la biblioteca.** Ya se leen y están en `DatosBiblioteca.cue`, pero las listas siguen
      enseñando el archivo entero. En `DatosBiblioteca.desde` (`RepositorioBiblioteca.kt`), usar
      `conPistasDeCue(canciones, cue)` en lugar de `canciones`: cada disco cambia por sus pistas, también en Álbumes,
      Artistas y la búsqueda. `cue` y `porId` no cambian.
- [ ] Avisar que hay que elegir la carpeta en Ajustes › Biblioteca: Android no deja ver los `.cue` de otra forma (igual que
      los `.lrc`).
- [ ] «Eliminar» en una pista no borra nada, y dice que los archivos de las carpetas elegidas no se borran. Conviene un
      aviso propio, u ocultarlo cuando `cancion.tramo != null`.
- [ ] «Compartir» y «Detalles» usan el archivo entero: ocultarlos o decirlo.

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
- **`.cue` dentro del FLAC** (etiqueta CUESHEET): no se lee, solo el archivo aparte.
- **ReplayGain de un `.cue`**: todas las pistas usan el del archivo entero, como un álbum. No se leen los `REM REPLAYGAIN`.
- **Análisis de un `.cue`**: el BPM, la tonalidad y la energía son del archivo entero, así que sus pistas no salen en las
  playlists automáticas ni como parecidas.
- **Letra**: una pista muestra la del archivo entero, si trae.
- **Exportar a `.m3u8`** una lista con pistas de `.cue` escribe la ruta del archivo entero.
- **MKA con `.cue`**: entre dos pistas se puede perder o repetir hasta 1 ms (Matroska redondea sus tiempos). En los demás
  formatos sin pérdida la unión es exacta.

## Unida con los códecs

`motor/0.29.0` (los formatos nuevos) se juntó con esto en la **0.31.0**: el PR sale de esa rama. Los formatos y lo que les falta, en
[ESTADO-codecs.md](ESTADO-codecs.md). Una pista de un `.cue` también puede ser un trozo de un archivo de esos formatos.
