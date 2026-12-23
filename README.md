# Nepantla

Reproductor de música para Android: la app (Kotlin / Jetpack Compose) en `app/` y el
motor de audio Nepantla Core (Rust) en `motor/`.

Nepantla Sonda, la herramienta que mide el audio de cada teléfono, vive en su propio
repositorio (`AndrewSkarlet/Nepantla-Sonda`).

## Compilar en la PC

Android Studio compila el motor antes de cada compilación de la app **si encuentra
`cargo-ndk`** en `~/.cargo/bin`. Sin Rust, la tarea se omite y la app no puede reproducir:
Nepantla Core es el único motor desde 0.13.0 (al tocar reproducir avisa «motor no disponible»).

### Requisitos

| Qué | Versión | Cómo |
|---|---|---|
| Rust | estable reciente (CI usa la estable del día) | https://rustup.rs |
| Objetivo de Android | `aarch64-linux-android` | `rustup target add aarch64-linux-android` |
| cargo-ndk | la más reciente | `cargo install cargo-ndk --locked` |
| Android NDK | r27 o más nuevo (CI: el más reciente de GitHub) | Android Studio › SDK Manager › SDK Tools › **NDK (Side by side)** |
| CMake | 3.22 o más nuevo, con Ninja | SDK Manager › SDK Tools › **CMake** (trae Ninja) |

CMake hace falta porque libopus (el decodificador de Opus, crate `opusic-sys`) se
compila desde su código fuente con CMake. libsoxr y libwavpack se compilan con el
compilador del NDK, sin CMake.

### Variables de entorno

La tarea `compilarMotor` de Gradle las pone sola a partir de `local.properties`
(`sdk.dir`); hacen falta solo si se compila el motor a mano:

- `ANDROID_NDK_HOME`: carpeta del NDK (por ejemplo `…/Android/Sdk/ndk/27.2.12479018`).
- `PATH`: debe incluir la carpeta `bin` de CMake (por ejemplo `…/Android/Sdk/cmake/3.22.1/bin`).
- `CMAKE_GENERATOR=Ninja`: **imprescindible en Windows**. Sin ella CMake intenta usar
  Visual Studio y `opusic-sys` falla con «failed to run custom build command».

Si falta el NDK o CMake, Gradle lo dice antes de compilar («Para compilar el motor
Nepantla (Rust) falta: …»).

### A mano

```bash
cd motor
cargo ndk -t arm64-v8a -P 26 -o ../app/src/main/jniLibs build --release
```

### Pruebas del motor en la PC

```bash
cd motor
cargo test --lib
```

Necesitan CMake y un compilador de C en la PC (para libopus, libsoxr y libwavpack).
Las tablas de velocidad (`tabla_comparativa`, `tabla_frecuencias`, `tabla_dsd`) se
ven con `cargo test --lib --release tabla_dsd -- --nocapture`.

## Compilación en GitHub

El flujo `.github/workflows/compilar-apk.yml` corre en cada push a `main` y a las ramas de trabajo, en
los pull requests hacia `main` y a mano (`workflow_dispatch`). Dos trabajos en paralelo: uno compila el
motor y sube el APK debug; el otro corre las pruebas de la app y del motor. El APK no espera a las
pruebas: antes de usarlo, mira que el otro trabajo esté en verde. La APK «rapida» (R8) solo se compila en
pull requests y en `main`, y las tablas de velocidad, solo a mano.

## Documentación

- `docs/SalidaDirecta-0.12.0.md`: salida de audio, ReplayGain, formatos y estabilidad (0.12.0).
- `motor/ESQUEMA_DIAGNOSTICO.md`: campos y eventos del diagnóstico.
- `docs/Historial-reescrito-2026-12-19.md`: el historial se reescribió el 19/12/2026; ahí está a qué commit nuevo corresponde cada SHA viejo.
