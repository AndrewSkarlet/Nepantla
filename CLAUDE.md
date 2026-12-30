# Nepantla: reglas para trabajar aquí

Reproductor de música para Android: la app (Kotlin, Jetpack Compose) en `app/` y el motor de audio Nepantla Core (Rust) en `motor/`.
Aquí van solo las reglas que no cambian. **Lo que está en marcha se dice en los documentos de estado:**

- **Empieza aquí:** cómo está toda la app, qué falta y qué le toca a Andrew: [docs/ESTADO-NEPANTLA.md](docs/ESTADO-NEPANTLA.md)
- Formatos y códecs: [docs/ESTADO-codecs.md](docs/ESTADO-codecs.md)
- Nepantla Red (biblioteca compartida y control remoto): [docs/ESTADO-red.md](docs/ESTADO-red.md)
- Candado, ∞, playlists automáticas y hojas `.cue`: [docs/ESTADO-funciones.md](docs/ESTADO-funciones.md)
- PlaylistDJ, la consola de DJ (experimento): [docs/ESTADO-dj.md](docs/ESTADO-dj.md)
- Extensiones (visualizadores y apps aparte): [docs/ESTADO-extensiones.md](docs/ESTADO-extensiones.md)
- Rediseño de la app, por partes: [docs/ESTADO-rediseno.md](docs/ESTADO-rediseno.md)
- Temas hechos por la gente (`.neptema`): [docs/ESTADO-temas.md](docs/ESTADO-temas.md), y la guía para hacerlos, [docs/GUIA_TEMAS.md](docs/GUIA_TEMAS.md)
- Versiones: qué número sube con cada cambio: [docs/ESTADO-versiones.md](docs/ESTADO-versiones.md)
- DSP en 64 bits, EQ de 12 bandas, crossfeed y dither: [docs/ESTADO-dsp.md](docs/ESTADO-dsp.md)
- USB exclusivo: [docs/ESTADO-usb.md](docs/ESTADO-usb.md)

## Con Andrew

- Se habla y se escribe en **español**, con palabras sencillas y al grano.
- Lo grande empieza con un plan y espera su OK. Si dice «no empieces nada nuevo», no se empieza.
- Se informa lo que de verdad pasó: si algo falló, no se probó o solo se probó con un simulador, se dice.
- Una decisión suya se anota en el documento de estado, con su fecha.

## Git

- **Sin merge ni PR si no los pide.** No se sube a `main` directo.
- Cada parte sube su propio número en el commit que la cambia: sonido, el motor; función nueva, la app; pantallas, la interfaz
  (`docs/ESTADO-versiones.md`). `versionCode` nunca baja.
- Una rama por versión: `motor/x.y.z`, `interfaz/x.y.z`. GitHub compila sola la APK de esas ramas en cada push.
- Commits en español, uno por formato o por tema, con sus pruebas. El título sale en el nombre de la APK: que se entienda.
- No se reescribe el historial ni se fuerza un push. Si un documento cita un commit que no existe, búscalo en
  `docs/Historial-reescrito-2026-12-19.md`.
- Antes de subir, todo pasa. No encadenes el push detrás de las pruebas sin mirar cómo terminaron, y después mira GitHub.

## Lo que nunca se sube

El repositorio es **público**.

- Datos personales, rutas de una máquina, informes o registros sacados de un teléfono (`*.nadreport`, `nepantla-diagnostico-*.txt`).
- La firma: `keystore.properties`, `*.jks`, `*.keystore`.
- Música, trozos de películas, ISO o cualquier archivo ajeno, aunque sean unos segundos. Las pruebas usan tonos y ruido generados.
- Lo compilado: `app/src/main/jniLibs/`, `motor/target/`, `build/`.

## Qué se toca

- Una rama de motor no cambia el reproductor, la cola, el ecualizador ni la interfaz, salvo que Andrew lo pida.
- Excepción acordada: en «Acerca de», los avisos que pidan las licencias.
- La interfaz habla con el reproductor solo por Media3 (`MediaController` y `Player`). Lo que puede observar está en
  `docs/CONTRATO_INTERFAZ.md`: si cambia, se cambia ahí en el mismo commit.
- Entre pistas seguidas de un álbum va gapless, no crossfade, mientras «Respetar álbumes» esté encendido (`motor/GAPLESS.md`).

## Interfaz

- **Antes de cualquier trabajo de interfaz, recuérdale a Andrew los pendientes de «Qué debes conectar»** de
  [docs/ESTADO-red.md](docs/ESTADO-red.md): los que sigan sin marcar (`- [ ]`), en una lista corta. Después se empieza.
- Al conectar uno, se marca ahí (`- [x]`) en el mismo commit.

## Código ajeno y licencias

- Los decodificadores nuevos van en [Nepantla Codecs](https://github.com/AndrewSkarlet/Nepantla-Codecs) (Rust, MPL-2.0), que tiene su
  propio `CLAUDE.md`. Aquí se usa fijada por hash en `motor/Cargo.toml`.
- **Nada copiado ni adaptado de GPL o LGPL.** FFmpeg, solo como programa aparte para comparar. libsoxr (LGPL) ya estaba y se compila
  aparte, en `motor/terceros/soxr`.
- Una licencia permisiva no basta: hay que mirar de dónde salió el código. Hay crates con etiqueta Apache que son copias de otro.
- Una dependencia nueva lleva su crédito en `PantallaAcerca.kt` (`CREDITOS_MOTOR` o `CREDITOS_INTERFAZ`), y al agregar o subir una se corre
  `python3 tools/licencias/generar.py`, que junta los textos de «Ver licencias». Si se olvida, falla `LicenciasTest`.
- Si algo nuevo sale del teléfono, se guarda o pide un permiso, se cambia `PRIVACIDAD` (`Licencias.kt`) en el mismo commit.
- No se usan documentos confidenciales. No se reporta nada a otros proyectos en nombre de Andrew.

## Código

- Nombres, comentarios y mensajes en español. El comentario dice **por qué**, no qué.
- Un archivo malo nunca cierra la app: ni `panic` ni ciclo sin fin. Lo que falla se dice, y lo que sigue suena.
- Un error interno del motor se atrapa en la frontera JNI: por eso `panic = "unwind"` en `motor/Cargo.toml`.
- Lo que no se sabe es `null`, nunca 0 (`motor/ESQUEMA_DIAGNOSTICO.md`).
- Versiones fijas, no se suben sin más:
  - `rusty-chromaprint` y `nepantla-cuiclatl`: otra versión da otros resultados, y habría que volver a analizar la música.
  - `VERSION_SYMPHONIA` en `PantallaAcerca.kt` es la de `motor/Cargo.toml` (lo comprueba `AcercaTest`).
  - libsoxr lleva cambios nuestros (`docs/Parches-libsoxr.md`). De lo demás de `motor/terceros/`, lo dice su `LEEME.md`.
- Todo archivo se abre por un solo sitio: `motor/src/propios.rs` si el lector es nuestro, y `motor/src/contenedores.rs` si no. Un formato
  nuevo se conecta ahí, y en todos los `match` de `Tipo`.

## Compilar y probar

Requisitos y detalles, en `README.md`. En la PC, Android Studio compila el motor solo si encuentra `cargo-ndk`.

```bash
# Motor, sin teléfono. Con esta variable tarda mucho menos
cd motor
CARGO_PROFILE_TEST_OPT_LEVEL=1 cargo test --lib

# App: pruebas, y compilar e instalar en el teléfono
./gradlew testDebugUnitTest
./gradlew installDebug

# Motor para Android, a mano
cd motor
cargo ndk -t arm64-v8a -P 26 -o ../app/src/main/jniLibs build --release
```

En PowerShell: `$env:CARGO_PROFILE_TEST_OPT_LEVEL=1; cargo test --lib`, y `.\gradlew.bat` en lugar de `./gradlew`.

- Un arreglo lleva una prueba que falla sin él.
- Los archivos de prueba van en `motor/pruebas/`, y su `LEEME.md` dice con qué comando se hicieron.
- Que las pruebas pasen no dice cómo suena: el sonido, la batería y los DAC se prueban en un teléfono.

## Dónde está cada cosa

| Tema | Dónde |
|---|---|
| Lo que ve la interfaz | `docs/CONTRATO_INTERFAZ.md` |
| Formatos y códecs: hecho, falta y decisiones | `docs/ESTADO-codecs.md` |
| Salida de audio y ReplayGain | `docs/SalidaDirecta-0.12.0.md` |
| Gapless, ecualizador y diagnóstico | `motor/GAPLESS.md`, `motor/ECUALIZADOR.md`, `motor/ESQUEMA_DIAGNOSTICO.md` |
| Qué pasaba con Symphonia y qué lo reemplaza | `docs/PARCHES_SYMPHONIA.md`, `docs/Observaciones-Symphonia.md` |
| Lo que quedó sin hacer | `docs/Pendientes-*.md` |
| Diseño de las pantallas | `docs/diseno/GUIA.md` |
