# Versiones de Nepantla

Decisión de Andrew, 26 de diciembre de 2026: la app, el motor y la interfaz llevan cada uno su número, y **sube el de lo que cambia**.
«Acerca de» separa el ecosistema Nepantla de las tecnologías externas, con la versión de cada una.

## Qué número sube

| Parte | Hoy | Sube cuando cambia | Dónde se escribe |
|---|---|---|---|
| Nepantla (la app) | 0.12.0 Beta | Algo nuevo de la app: una función | `versionName`, en `app/build.gradle.kts` |
| Motor (Nepantla Core) | 0.39.1 | El sonido: formatos, salida, procesamiento y análisis | `version`, en `motor/Cargo.toml` (y `Cargo.lock`) |
| Interfaz | 0.17.0 | Las pantallas | `VERSION_INTERFAZ`, en `app/build.gradle.kts` |
| Nepantla Codecs | 0.2.0 | Su propio repositorio | `VERSION_CODECS`, en `PantallaAcerca.kt` |
| Nepantla Cuiclatl | 0.4.0 | Su propio repositorio | `VERSION_CUICLATL`, en `PantallaAcerca.kt` |

- Un cambio que toca dos partes sube las dos.
- Propuesta de Claude, sin confirmar por Andrew: lo nuevo sube el número de en medio (0.8.1 → 0.9.0), y un arreglo, el último (0.8.1 → 0.8.2).
- Codecs y Cuiclatl dicen la versión que lleva el motor, no la última de su repositorio.
- Lo que sube se cuenta en `NOVEDADES` (`PantallaAcerca.kt`), en el mismo commit. `AcercaTest` falla si un número y las novedades, o lo que se
  compila, no coinciden.
- **`versionCode` nunca baja**: sube uno cada vez que sube la versión de la app. Con uno menor, Android no instala la APK encima. Va en 8.
- La interfaz 0.9.0 es la de la rama del USB exclusivo; por eso los temas llevan la 0.10.0.
- La app 0.10.0 la usan dos ramas a la vez (vibrar con la música, y listas avanzadas); por eso la segunda parte de los temas es la 0.11.0, con la interfaz 0.15.0. El
  `versionCode` es 7 en las tres, para poder instalar una encima de otra.

## El cambio de numeración

| Parte | Antes | Desde el 26 de diciembre de 2026 |
|---|---|---|
| Nepantla | 1.2.0 Alpha | 0.6.0 Beta |
| Interfaz | 1.6.1 | 0.8.1 |
| Motor | 0.34.6 | Sigue igual |

Los documentos, los comentarios y las novedades de antes conservan el número que tenían: «interfaz 1.4.1» es anterior a la 0.8.1.
Nada en la app compara estos números. El `.nep` y la conexión entre teléfonos llevan su propia versión de formato, que no cambió.
