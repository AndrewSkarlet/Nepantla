# libsoxr 0.1.3 (SoX Resampler)

Código C original de libsoxr (LGPL v2.1, ver `LICENCE`; el texto completo, en `COPYING.LGPL-2.1`), tomado del paquete
`soxr-sys` 0.1.3. Cambio de Nepantla: `soxr-config.h` activa `WITH_CR64`
(motor de doble precisión) para que la calidad "Muy alta" (28 bits) use de
verdad 64 bits. Se compila con `build.rs` (crate `cc`).

Cambio del bloque 7: sin OpenMP, `ccrw2.h` dejaba los candados de lectores y
escritores vacíos, y la caché global de tablas FFT (`fft4g_cache.h`) crecía
con `realloc` mientras otro hilo la leía. Ahora usa `pthread_rwlock_t` y la
caché se inicia con el candado tomado. Es necesario desde que el motor usa
SoXR en dos hilos a la vez (la sesión y la preparación de la pista
siguiente).

Detalle, motivo y prueba: `docs/Parches-libsoxr.md` (conservar estos cambios si se
actualiza la biblioteca).
