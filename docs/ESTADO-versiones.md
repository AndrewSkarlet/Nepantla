# Versiones de Nepantla

Decisión de Andrew, 26 de diciembre de 2026: la app, el motor y la interfaz llevan cada uno su número, y **sube el de lo que cambia**.
«Acerca de» separa el ecosistema Nepantla de las tecnologías externas, con la versión de cada una.

## Qué número sube

| Parte | Hoy | Sube cuando cambia | Dónde se escribe |
|---|---|---|---|
| Nepantla (la app) | 0.6.0 Beta | Algo nuevo de la app: una función | `versionName`, en `app/build.gradle.kts` |
| Motor (Nepantla Core) | 0.34.6 | El sonido: formatos, salida, procesamiento y análisis | `version`, en `motor/Cargo.toml` (y `Cargo.lock`) |
| Interfaz | 0.9.1 | Las pantallas | `VERSION_INTERFAZ`, en `app/build.gradle.kts` |
| Nepantla Codecs | 0.1.0 | Su propio repositorio | `VERSION_CODECS`, en `PantallaAcerca.kt` |
| Nepantla Cuiclatl | 0.3.0 | Su propio repositorio | `VERSION_CUICLATL`, en `PantallaAcerca.kt` |

- Un cambio que toca dos partes sube las dos.
- Propuesta de Claude, sin confirmar por Andrew: lo nuevo sube el número de en medio (0.8.1 → 0.9.0), y un arreglo, el último (0.8.1 → 0.8.2).
- Codecs y Cuiclatl dicen la versión que lleva el motor, no la última de su repositorio.
- Lo que sube se cuenta en `NOVEDADES` (`PantallaAcerca.kt`), en el mismo commit. `AcercaTest` falla si un número y las novedades, o lo que se
  compila, no coinciden.
- La 0.9.0 de la interfaz es la del USB exclusivo, que sigue en su rama: por eso el reporte de Depuración es la 0.9.1.
- **`versionCode` nunca baja**: sube uno cada vez que sube la versión de la app. Con uno menor, Android no instala la APK encima. Va en 3.

## El cambio de numeración

| Parte | Antes | Desde el 26 de diciembre de 2026 |
|---|---|---|
| Nepantla | 1.2.0 Alpha | 0.6.0 Beta |
| Interfaz | 1.6.1 | 0.8.1 |
| Motor | 0.34.6 | Sigue igual |

Los documentos, los comentarios y las novedades de antes conservan el número que tenían: «interfaz 1.4.1» es anterior a la 0.8.1.
Nada en la app compara estos números. El `.nep` y la conexión entre teléfonos llevan su propia versión de formato, que no cambió.
