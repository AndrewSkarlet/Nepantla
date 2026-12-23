# libwavpack 5.6.0 (decodificación de WavPack en Nepantla Core)

Copia sin cambios de las fuentes de la biblioteca de WavPack (https://www.wavpack.com,
David Bryant, licencia BSD-3-Clause en `COPYING`), tomadas de `wavpack-sys` 0.4.0.
Se compilan con `cc` en `build.rs` (sin cmake ni bindgen), con WavPack DSD desde 0.29.0
(`ENABLE_DSD`) y sin el formato anterior a 4.0. El motor solo usa la lectura
(`WavpackOpenFileInputEx64`); las pruebas también escriben, para hacer WavPack DSD.
