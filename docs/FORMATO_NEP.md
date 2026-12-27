# Formato `.nep` (respaldo de Nepantla), versión 1

Un `.nep` es un ZIP. Sus entradas, en este orden:

| Entrada | Qué es |
|---|---|
| `respaldo.json` | Todo menos las imágenes. Va primero: si no, no es un respaldo |
| `imagenes/perfil.jpg` | La foto de perfil |
| `imagenes/listas/<nombre>.jpg`, `imagenes/artistas/<id>.jpg` | Las imágenes elegidas. El nombre va en Base64 para direcciones, como en el teléfono |
| `fuentes/<sha256>.ttf` | Las fuentes de tus temas. Al restaurar se revisan otra vez |
| `fin` | Vacía. Si falta, el archivo está cortado |

## `respaldo.json`

| Campo | Qué es |
|---|---|
| `formato` | `nepantla-respaldo` |
| `version` | 1. Una mayor que la que se conoce no se lee: se pide actualizar la app |
| `creado`, `app` | Cuándo (ms desde 1970) y con qué versión de la app (hasta la interfaz 1.6.1, la de la interfaz). Solo informa: no se compara |
| `instalacion` | Un número al azar de esa instalación. No identifica al teléfono ni a la persona |
| `ajustes` | Archivo de ajustes → clave → valor. Solo lo de `AJUSTES_NEP`, y con su tipo; lo demás se ignora |
| `ecualizadores` | `perfiles`, `usos` (quién usa cada uno), `propios` (el que se creó para cada quien) y `sin_guardar` |
| `canciones` | Las señas de cada canción que se nombra: `id`, `nombre`, `tamano`, `segundos` (su fecha), `duracion_ms`, `titulo`, `artista`, `album`, `ruta` e `inicio` (solo pistas de `.cue` o SACD, en cuadros de 1/75 s) |

Los ids son los del teléfono donde se hizo. Al restaurar, cada canción se busca así, y la primera que coincide gana:

1. El mismo sitio, sin contar cómo se llama la memoria, y además el mismo tamaño o el mismo título y artista.
2. El mismo nombre de archivo y el mismo tamaño.
3. El mismo nombre de archivo, título y artista, y una duración que no difiera más de 2 s.
4. El mismo título, artista y álbum, y esa duración. Sin el mismo álbum, solo si hay una sola.

La que no aparece se apunta en `desaparecidos` (`Mudanza.kt`) con un id que no es de nadie.

## Qué no lleva, y por qué

La música; las carpetas elegidas (el permiso de Android no se puede pasar); la fila; los teléfonos emparejados (su llave no sale del teléfono); MusicBrainz y las fotos y
descripciones (salen a internet y se aceptan en cada teléfono), y lo que se vuelve a calcular: el análisis, la sonoridad y las portadas.

No va cifrado. Lleva nombres y rutas de canciones, el historial y los nombres de los dispositivos de audio con ecualizador propio.
