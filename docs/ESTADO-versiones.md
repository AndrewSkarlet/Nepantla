# Versiones de Nepantla

Decisión de Andrew, 26 de diciembre de 2026: la app, el motor y la interfaz llevan cada uno su número, y **sube el de lo que cambia**.
«Acerca de» separa el ecosistema Nepantla de las tecnologías externas, con la versión de cada una.

## Qué número sube

| Parte | Hoy | Sube cuando cambia | Dónde se escribe |
|---|---|---|---|
| Nepantla (la app) | 0.32.0 Beta | Algo nuevo de la app: una función | `versionName`, en `app/build.gradle.kts` |
| Motor (Nepantla Core) | 0.44.0 | El sonido: formatos, salida, procesamiento y análisis | `version`, en `motor/Cargo.toml` (y `Cargo.lock`) |
| Interfaz | 0.37.0 | Las pantallas | `VERSION_INTERFAZ`, en `app/build.gradle.kts` |
| Nepantla Codecs | 0.2.0 | Su propio repositorio | `VERSION_CODECS`, en `PantallaAcerca.kt` |
| Nepantla Cuiclatl | 0.5.0 | Su propio repositorio | `VERSION_CUICLATL`, en `PantallaAcerca.kt` |

- Un cambio que toca dos partes sube las dos.
- Propuesta de Claude, sin confirmar por Andrew: lo nuevo sube el número de en medio (0.8.1 → 0.9.0), y un arreglo, el último (0.8.1 → 0.8.2).
- Codecs y Cuiclatl dicen la versión que lleva el motor, no la última de su repositorio.
- Lo que sube se cuenta en `NOVEDADES` (`PantallaAcerca.kt`), en el mismo commit. `AcercaTest` falla si un número y las novedades, o lo que se
  compila, no coinciden.
- `CHANGELOG.md` cuenta lo mismo en corto, por versión de la app. Al subirla, se agrega ahí: `AcercaTest` también lo mira.
- **`versionCode` nunca baja**: sube uno cada vez que sube la versión de la app. Con uno menor, Android no instala la APK encima. Va en 31.
- La app 0.15.0 salió de dos ramas a la vez: el modo fiesta y los visualizadores. La 0.17.0 las junta, y en «Qué cambió» el modo fiesta quedó en ella.
- La interfaz 0.9.0 es la de la rama del USB exclusivo; por eso los temas llevan la 0.10.0.
- La app 0.10.0 la usan dos ramas a la vez (vibrar con la música, y listas avanzadas); por eso la segunda parte de los temas es la 0.11.0, con la interfaz 0.15.0. El
  `versionCode` es 7 en las tres, para poder instalar una encima de otra.

## Sin compatibilidad con versiones anteriores

Decisión de Andrew, 26 de diciembre de 2026: la app es interna, y se pueden borrar los datos que guarda para que quede limpia. Desde la 0.12.1:

- **Una base con otra versión de sus tablas se borra y se hace de nuevo** (`desdeCero`, en `AlmacenEq.kt`): la cola, los ecualizadores, la
  biblioteca, las medidas de volumen y las bibliotecas de otros teléfonos. Al cambiar unas tablas, sube su `VERSION`; no se escribe una conversión.
- Se quitó: la conversión de la cola y del ecualizador, el paso del ecualizador suelto al perfil «Global», los perfiles de 10 bandas (guardados,
  importados o en un `.nep`), las cachés de antes de la 0.27.0, el borrado de ajustes en desuso (`motor_reproduccion`, `dsd_ligero`, `dsd_f32`,
  `bitperfect_prueba`) y la lectura de grabaciones de esquemas viejos y de ExoPlayer.
- **Se queda, porque no es compatibilidad**: `VERSION_LECTOR` y las demás que hacen volver a leer o analizar un archivo; la versión del `.nep`,
  de los temas y de la conexión entre teléfonos; la mudanza de ids de MediaStore, y lo que depende de la versión de Android.
- Se queda por privacidad: quitar los títulos de dos eventos al compartir una grabación (`CODIGOS_CON_TITULO`). Las de antes de la interfaz 0.9.1
  los traen en su texto.

Cuando haya gente usando la app, esto se vuelve a decidir: ahí sí se perderían sus datos.

## El cambio de numeración

| Parte | Antes | Desde el 26 de diciembre de 2026 |
|---|---|---|
| Nepantla | 1.2.0 Alpha | 0.6.0 Beta |
| Interfaz | 1.6.1 | 0.8.1 |
| Motor | 0.34.6 | Sigue igual |

Los documentos, los comentarios y las novedades de antes conservan el número que tenían: «interfaz 1.4.1» es anterior a la 0.8.1.
Nada en la app compara estos números. El `.nep` y la conexión entre teléfonos llevan su propia versión de formato, que no cambió.
