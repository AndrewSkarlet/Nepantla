# libsoxr 0.1.3 (SoX Resampler)

Código C original de libsoxr (LGPL v2.1, ver `LICENCE`), tomado del paquete
`soxr-sys` 0.1.3. Cambio de Nepantla: `soxr-config.h` activa `WITH_CR64`
(motor de doble precisión) para que la calidad "Muy alta" (28 bits) use de
verdad 64 bits. Se compila con `build.rs` (crate `cc`).
