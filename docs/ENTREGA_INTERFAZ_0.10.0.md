# Entrega: Interfaz 0.10.0 + Nepantla Core 0.4.1

Rama `interfaz-0.10.0`, que sale de `main` (Interfaz 0.9.1 / Core 0.4.0, commit `2e88e49`).
Las APK de esta entrega son de prueba y no son versiones finales.

## 1. Auditoría (antes de modificar)

| Área | Lo que había | Qué se hizo |
|---|---|---|
| Listas | `FilaGrupo`, `FilaCancion`, `FilaCancionAgrupada`, `ListaCanciones`, `ListaAlbumes`, `CuadriculaAlbumes` | Se reutilizan en la búsqueda y en la ficha de artista |
| Formas | `FormasExpresivas[0]` ya era la galleta de 9 lados | `FormaArtista` la reutiliza; no se creó una forma nueva |
| Selector | `GrupoConectado` (Álbumes · Canciones · Artistas) | El mismo se usa en la ficha de artista |
| Favoritos | `Colecciones` (SharedPreferences + estado de Compose) | Se reutiliza en el doble toque. Persiste y se sincroniza sola |
| Escaneo | `EstadoUI.versionBiblioteca` → `escanearMusica` en IO | Se reutiliza en el gesto de arrastrar |
| Calidad | `infoDeAudio` (caché en memoria) | Ahora se calcula con todas las pistas del álbum |
| Barra de tiempo | `MainActivity` sondeaba cada 250 ms y pisaba el valor recién elegido. En pausa, Core no atendía la búsqueda porque el búfer estaba lleno | Se corrigió en Core y en la app |
| Portada | `produceState` usaba el id de la **canción** como clave: se recargaba en cada pista | Ahora se usa la identidad del álbum |
| Álbumes | Se agrupaban **por nombre** | Ahora se agrupan por `ALBUM_ID` |
| Notificación | No había `setSessionActivity` | Se agregó |
| Reproductor | El resorte rebotaba y había fundido al cerrar, así que se veía la app detrás. El vidrio de Haze se mezclaba con la opacidad | Ver bloque 6 |

## 2. Plan por bloques

Se hizo un commit y una compilación por bloque. Un bloque solo empezaba cuando el anterior compilaba y pasaba sus pruebas.

| Commit | Contenido |
|---|---|
| Motor 0.4.1 #1 | Búsqueda con el búfer lleno (también en pausa) |
| Motor 0.4.1 #2 | Advertencia de contenido explícito con Symphonia + JNI |
| Interfaz 0.10.0 #1 | Barra de tiempo + portada continua por álbum (`ALBUM_ID`). Lleva un commit extra que corrige la compilación |
| Interfaz 0.10.0 #2 | Notificación + favoritos con doble toque |
| Interfaz 0.10.0 #3 | Calidad «Mixta» + indicador E |
| Interfaz 0.10.0 #4 | Artistas con galleta de 9 lados, búsqueda unificada, ficha de artista, Canciones en lista |
| Interfaz 0.10.0 #5 | Arrastrar para actualizar (Inicio y Biblioteca) |
| Interfaz 0.10.0 #6 | Reproductor sin huecos y barra sin parpadeo del blur |

## 3. Archivos modificados

**Nepantla Core** (solo los dos cambios que se acordaron):

- `motor/src/sesion.rs`:
  - `empujar()` le da prioridad a la búsqueda.
  - `esperar_siguiente()` atiende la búsqueda cuando la pista ya está decodificada.
- `motor/src/diagnostico/metricas.rs`: métrica nueva `frames_omitidos_busqueda`. Se incluye en `cuadra_decodificacion`.
- `motor/src/etiquetas.rs` (nuevo), `motor/src/lib.rs` (JNI `nativeAdvertencia`).
- `motor/src/pruebas_cadena.rs`, `motor/pruebas/etiquetas/*` (archivos de prueba reales).
- `motor/Cargo.toml` (0.4.1), `motor/GAPLESS.md`.

**App:**

- Nuevos:
  - `IdentidadAlbum.kt`
  - `PosicionReproduccion.kt`
  - `PantallaArtista.kt`
  - `ActualizacionBiblioteca.kt`
- Modificados:
  - `MainActivity.kt`, `ReproductorNepantla.kt`, `PlaybackService.kt`, `Musica.kt`
  - `NepantlaApp.kt`, `EstadoUI.kt`
  - `PantallaReproductor.kt`, `MiniReproductor.kt`
  - `Biblioteca.kt`, `BibliotecaVistas.kt`, `BibliotecaBusqueda.kt`
  - `PantallaAlbum.kt`, `PantallaInicio.kt`, `Perfil.kt`
  - `CalidadAudio.kt`, `Componentes.kt`
  - `MotorNepantla.kt`, `DiagnosticoReproduccion.kt`
  - `app/build.gradle.kts` (`VERSION_INTERFAZ` 0.10.0)

## 4. Capturas / demostraciones

No hay capturas: en el entorno donde se hizo el trabajo no había emulador ni teléfono. Todo se compiló y se probó en GitHub Actions. Lista para revisar en el LG G8:

1. **Barra de tiempo**
   - En pausa, arrastra la barra a la mitad y suelta. No debe regresar.
   - Dale Play: debe sonar desde ahí, sin un fragmento de la posición anterior.
   - Repite lo mismo mientras suena.
2. **Mismo álbum**
   - Pasa a la siguiente pista. La portada, el fondo y los colores no deben parpadear.
   - Solo se desvanecen el título, el artista y la insignia de calidad.
3. **Otro álbum**: la portada pasa directo a la nueva, sin paso vacío ni borroso.
4. **Notificación**
   - Tocar el cuerpo abre el reproductor.
   - Play, pausa, siguiente y anterior funcionan sin abrir la app.
   - Revisa lo mismo en la pantalla de bloqueo.
5. **Favoritos**
   - Doble toque en la portada: aparece un corazón que late y otro corazón sobre el título.
   - Otro doble toque lo quita.
   - Cierra la app y vuelve a abrirla: debe conservarse. Revísalo también en Favoritos.
6. **Álbum con pistas de calidades diferentes**: debe decir «Mixta». Un álbum uniforme dice «FLAC · 24-bit · 96 kHz».
7. **Canción con `ITUNESADVISORY=1`**: debe mostrar una «E» junto al título en el reproductor y en las listas.
8. **Búsqueda**
   - Un artista abre su ficha. Desde ahí, un álbum se abre para elegir canción.
   - «Atrás» regresa a la ficha y luego a la búsqueda, que conserva sus resultados.
9. **Canciones**: empieza en lista compacta.
10. **Arrastrar para actualizar**: arrastra hacia abajo en Inicio y en Biblioteca. Aparece la estrella y luego el aviso con el resultado.
11. **Reproductor**
    - Al abrirlo y cerrarlo no se ve la app detrás.
    - Baja un poco y suelta: no aparece un hueco abajo.
    - Al cerrarlo, la barra de pestañas no parpadea.

## 5. Pruebas ejecutadas

- **Core:** 82 de 82 (antes 67).
  - Nuevas de búsqueda: en pausa con el búfer lleno, búsquedas repetidas, con la siguiente pista preparada (gapless intacto), con la pista ya decodificada y búsqueda mientras suena. Todas comparan muestra por muestra lo que «sonó».
  - Se comprobó que las tres de pausa **fallan sin la corrección** y pasan con ella.
  - Nuevas de etiquetas: FLAC, OGG, MP3, M4A (explícito, limpio, censurado, sin etiqueta) y datos ilegibles.
- **App:** 60 de 60 (antes 30). Pruebas nuevas:
  - `SincronizadorPosicionTest`, `IdentidadAlbumTest`, `PortadaContinuaTest`
  - `CalidadAlbumTest`, `ContenidoExplicitoTest`
  - `NavegacionBibliotecaTest`, `ResultadoActualizacionTest`
- **Compilación de la APK:** correcta en cada bloque (GitHub Actions, arm64 con el motor incluido).

## 6. Problemas detectados y corregidos

- **Core:** el decodificador no atendía la búsqueda mientras esperaba espacio en un búfer lleno, que en pausa es siempre. Además, si la pista ya estaba decodificada por completo, la búsqueda se perdía.
- **Symphonia 0.6.1:** tiene mal escrita la descripción TXXX `itunesadvistory`, así que en MP3 no traducía la advertencia. Se interpreta la etiqueta cruda.
- **Biblioteca:** dos álbumes con el mismo nombre se mezclaban. Además, sus claves de lista se repetían.
- **Búsqueda:** «Atrás» cancelaba la búsqueda en lugar de cerrar el álbum que se abrió desde ella.
- **Compilación del bloque 1:** `GrupoAlbum` como `data class` chocaba con sus `component1/2`. Se corrigió en un commit aparte.

## 7. Limitaciones pendientes

- **Formato de muestra** (entero o flotante): todavía no entra en la comparación de «Mixta». `InfoAudio` no lo tiene; Core sí lo conoce para la pista que suena y se puede exponer después.
- **«E» sin Core:** solo aparece cuando Core está cargado. Con ExoPlayer como motor, el lector de etiquetas sigue funcionando si la librería nativa está presente.
- **Caché de la «E»:** vive en memoria. Al abrir la app se vuelve a leer cuando cada canción aparece en pantalla, dos a la vez como máximo. Si hace falta, se puede guardar en disco.
- **MP3 con portadas muy grandes en ID3:** leer la «E» carga la etiqueta completa una vez por canción.
- **Portadas por pista dentro de un álbum:** si un mismo `ALBUM_ID` trae portadas distintas por pista (raro), se conserva la de la primera que sonó.
- **`ALBUM_ID`:** solo vale en este teléfono y en esta base de MediaStore. Nunca se guarda.
- **Doble toque:** la zona cubre el área de la portada. Si el título largo se sube sobre ella, un doble toque ahí también cuenta.
- **APK por bloque:** la compilación de cada bloque se lanzó a mano en Actions; un push a una rama que no sea `main` no compila solo.

## 8. APK de prueba

Cada bloque tiene su APK en Actions, con el nombre de su commit (p. ej. «Nepantla Interfaz 0.10.0 #6 - Reproductor sin huecos…»). La del bloque 6 incluye todo.
