<div align="center">

<img src="https://capsule-render.vercel.app/api?type=waving&color=0:1C1710,100:FFB951&height=180&section=header&text=Nepantla&fontSize=64&fontColor=F5E6D3&animation=fadeIn" alt="Nepantla" width="100%">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.webp" width="110" alt="Icono de Nepantla">

### Fácil cuando lo necesitas, preciso cuando lo exiges

Reproductor de música para Android con motor de audio propio. Hecho en México para el mundo 🇲🇽

![Estado](https://img.shields.io/badge/estado-beta-orange)
![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)
![Rust](https://img.shields.io/badge/Motor-Rust-000000?logo=rust)
[![APK](https://github.com/AndrewSkarlet/Nepantla/actions/workflows/compilar-apk.yml/badge.svg)](https://github.com/AndrewSkarlet/Nepantla/actions/workflows/compilar-apk.yml)

</div>

> [!NOTE]
> Nepantla está en **beta**: hay funciones a medias y algunas solo se han probado en pocos teléfonos.

## ✨ Qué hace

**🎧 Sonido**
- Motor propio, **Nepantla Core**, escrito en Rust, con salida AAudio (o AudioTrack, si la eliges).
- Ecualizador gráfico y paramétrico: global, por canción, álbum o lista. Importa perfiles de Equalizer APO y AutoEq.
- Directo a tu DAC USB: «Bit perfect», sin cambios, o «BitperfectXMixed», con tus ajustes.
- Remuestreo con SoXR o Rubato.
- Gapless, crossfade de hasta 12 s, ReplayGain, y control de velocidad y tono.
- Ajustes en nivel Simple, para no pensar, o Avanzado, para controlar todo.

**📚 Tu biblioteca**
- Letras `.lrc`, `.ttml` o incrustadas, palabra por palabra si el archivo lo trae.
- Análisis de BPM, tonalidad e integridad de archivos.
- ∞ para seguir con canciones parecidas y candado para fijar las que siguen.
- Audiolibros y listas `.m3u8`.
- Playlists automáticas, y discos con hoja `.cue` o en ISO de SACD separados en sus canciones.
- Radio por internet: agrega tus estaciones con su enlace (también las que usan HLS) o búscalas por su nombre.

**📱 Entre teléfonos (misma red Wi-Fi)**
- Comparte tu biblioteca entre dos teléfonos.
- Usa uno como control remoto del otro.
- Modo fiesta: tus invitados entran con un QR y ponen canciones.

**🎨 Apariencia**
- Colores tomados de la portada, temas de día, noche y AMOLED.
- Portada animada con `cover.mp4`, y el video de una canción mientras suena.
- Temas que cambian toda la app, y los puedes hacer tú (`.neptema`): [cómo se hace uno](docs/GUIA_TEMAS.md).
- [Extensiones](docs/EXTENSIONES.md): visualizadores, y apps aparte.
- Un ajolote pixel art que te acompaña.

## 🎼 Formatos

| Tipo | Formatos |
|---|---|
| Sin pérdida | FLAC, ALAC, WAV, AIFF, CAF, WavPack, Monkey's Audio (APE) |
| Con pérdida | MP3, AAC, HE-AAC, Vorbis, Opus, Musepack, Speex, AMR |
| Cine y multicanal | AC-3, E-AC-3, DTS, DTS-HD (se mezclan a estéreo) |
| DSD | DSF, DFF e ISO de SACD, también con DST (convertidos a PCM) |

## 🚧 En camino

- DLNA y FCast
- «Preguntar antes de recibir», entre teléfonos

Qué trae cada versión: [CHANGELOG.md](CHANGELOG.md).

## 🖼️ Diseño

![Maquetas de Ecualizador, Audio y Ajustes](docs/diseno/capturas/pantallas-1.png)

<sub>Maquetas de diseño: la app puede verse distinta.</sub>

## 🧩 Cómo está hecho

| Carpeta | Qué es |
|---|---|
| `app/` | La app (Kotlin, Jetpack Compose) |
| `motor/` | Nepantla Core (Rust) |

Proyectos hermanos: [Nepantla Codecs](https://github.com/AndrewSkarlet/Nepantla-Codecs) (decodificadores propios) y
Nepantla Sonda (`AndrewSkarlet/Nepantla-Sonda`), que mide el audio de cada teléfono.

## 🛠️ Compilarlo tú

<details>
<summary><b>Ver requisitos y pasos</b></summary>

### En la PC

Android Studio compila el motor antes de cada compilación de la app **si encuentra
`cargo-ndk`** en `~/.cargo/bin`. Sin Rust, la tarea se omite y la app no puede reproducir:
Nepantla Core es el único motor desde 0.13.0 (al tocar reproducir avisa «motor no disponible»).

#### Requisitos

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

#### Variables de entorno

La tarea `compilarMotor` de Gradle las pone sola a partir de `local.properties`
(`sdk.dir`); hacen falta solo si se compila el motor a mano:

- `ANDROID_NDK_HOME`: carpeta del NDK (por ejemplo `…/Android/Sdk/ndk/27.2.12479018`).
- `PATH`: debe incluir la carpeta `bin` de CMake (por ejemplo `…/Android/Sdk/cmake/3.22.1/bin`).
- `CMAKE_GENERATOR=Ninja`: **imprescindible en Windows**. Sin ella CMake intenta usar
  Visual Studio y `opusic-sys` falla con «failed to run custom build command».

Si falta el NDK o CMake, Gradle lo dice antes de compilar («Para compilar el motor
Nepantla (Rust) falta: …»).

#### A mano

```bash
cd motor
cargo ndk -t arm64-v8a -P 26 -o ../app/src/main/jniLibs build --release
```

#### Pruebas del motor en la PC

```bash
cd motor
cargo test --lib
```

Necesitan CMake y un compilador de C en la PC (para libopus, libsoxr y libwavpack).
Las tablas de velocidad (`tabla_comparativa`, `tabla_frecuencias`, `tabla_dsd`) se
ven con `cargo test --lib --release tabla_dsd -- --nocapture`.

### Compilación en GitHub

El flujo `.github/workflows/compilar-apk.yml` corre en cada push a `main` y a las ramas de trabajo, en
los pull requests hacia `main` y a mano (`workflow_dispatch`). Dos trabajos en paralelo: uno compila el
motor y sube el APK debug; el otro corre las pruebas de la app y del motor. El APK no espera a las
pruebas: antes de usarlo, mira que el otro trabajo esté en verde. La APK «rapida» (R8) solo se compila en
pull requests y en `main`, y las tablas de velocidad, solo a mano.

</details>

## Documentación

- `docs/SalidaDirecta-0.12.0.md`: salida de audio, ReplayGain, formatos y estabilidad (0.12.0).
- `motor/ESQUEMA_DIAGNOSTICO.md`: campos y eventos del diagnóstico.
- `docs/Historial-reescrito-2026-12-19.md`: el historial se reescribió el 19/12/2026; ahí está a qué commit nuevo corresponde cada SHA viejo.

## 🙏 Créditos

Symphonia, Nepantla Codecs, libopus, WavPack, libsoxr, Rubato, Signalsmith Stretch, Jetpack Compose y más.
La lista con sus licencias está en la app: **Ajustes › Acerca de**.

## 👤 Autor

**Andrew Skarlet** ([@AndrewSkarlet](https://github.com/AndrewSkarlet)), creador y desarrollador principal.

La arquitectura, las decisiones y las pruebas son mías. Uso IA como herramienta de apoyo, sobre todo Claude Code.

## 📄 Licencia

Este repositorio todavía no tiene licencia: todos los derechos reservados. El código de terceros conserva la suya.
