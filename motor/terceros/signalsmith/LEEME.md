# Signalsmith Stretch (velocidad y tono)

Copia sin cambios de dos librerías de Signalsmith Audio, solo encabezados de C++:

| Qué | Versión | De dónde | Licencia |
|---|---|---|---|
| `signalsmith-stretch.h` | 1.4.0 | https://github.com/Signalsmith-Audio/signalsmith-stretch | MIT (`LICENSE.txt`) |
| `signalsmith-linear/` | 0.6.6, la que pide Stretch | https://github.com/Signalsmith-Audio/linear | MIT (`signalsmith-linear/LICENSE.txt`) |

El `version[3]` de `signalsmith-stretch.h` dice 1.3.2 también en la etiqueta `1.4.0`, que es la que está copiada (mismo SHA-256);
una 1.3.2 no se publicó.

`envoltura.cpp` es de Nepantla: la interfaz de C que usa `motor/src/tempo.rs`. Se compila en `build.rs`,
con la biblioteca estándar de C++ **dentro** de `libnepantla_motor.so` (en Android, `c++_static`): el APK no
lleva `libc++_shared.so`.

Configuración: `presetDefault`, la normal del autor, en `double`.

## Por qué no un crate

- `signalsmith-stretch` 0.1.3 trae la 1.3.1, trabaja solo en `float`, no expone `outputSeek` (empezar alineado
  tras una búsqueda) ni la semilla, y necesita `bindgen` (libclang) en cada máquina que compile.
- `ssstretch` 0.1.0 usa una versión más vieja, con otra librería de FFT.

## Actualizar

Copiar los encabezados nuevos (y los de la versión de Linear que pida su `CMakeLists.txt`), cambiar esta tabla
y correr las pruebas de `tempo` y `pruebas_cadena::tempo`.
