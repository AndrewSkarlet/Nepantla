# Parches de Nepantla sobre libsoxr

El motor compila libsoxr 0.1.3 desde `motor/terceros/soxr` (código C de `soxr-sys` 0.1.3,
LGPL v2.1). Si se actualiza la biblioteca, **hay que volver a aplicar estos cambios** (o
comprobar que la versión nueva ya los trae) y correr `cargo test --lib hilos_soxr` y la suite
completa varias veces seguidas.

## 1. Motor de doble precisión (`soxr-config.h`)

`WITH_CR64` activado: la calidad «Muy alta» (28 bits) usa de verdad el motor de 64 bits.

## 2. Candados de lectores y escritores (`ccrw2.h`, `fft4g_cache.h`) — bloque 7, #7.12

**Problema.** libsoxr guarda una caché global de tablas FFT (`fft4g_cache.h`: `LSX_FFT_BR`,
`LSX_FFT_SC`, `FFT_LEN`). Cuando hace falta una FFT más larga, la agranda con `realloc`. La
protegen las macros de `ccrw2.h`, pero **sin OpenMP esas macros estaban vacías**: un hilo podía
agrandar (mover) las tablas mientras otro las leía. Desde el bloque 7 el motor usa SoXR en dos
hilos a la vez (la sesión y la preparación de la pista siguiente, que deja remuestreado su primer
tramo), así que de vez en cuando salían tablas corruptas: audio distinto, y pruebas que fallaban
una de cada pocas corridas («alta a 384 kHz», DSD → 44.1 kHz, el limitador).

**Cambio.**
- `ccrw2.h`, rama sin `_OPENMP`: `ccrw2_t` es un `pthread_rwlock_t` y las macros toman y sueltan
  el candado de lectura o escritura. Un `pthread_rwlock_t` en ceros equivale a
  `PTHREAD_RWLOCK_INITIALIZER` en bionic (Android) y glibc, así que la variable estática ya está
  lista sin iniciarla; `ccrw2_init` y `ccrw2_clear` no hacen nada (no se destruye: otros hilos
  pueden usarla hasta el final del proceso).
- `fft4g_cache.h`, `LSX_INIT_FFT_CACHE`: la primera inicialización se hace con el candado de
  escritura tomado (dos hilos podían llegar a la vez); se quitaron sus `assert`.
- `motor/build.rs` vigila toda la carpeta de libsoxr (antes no recompilaba al cambiar un
  encabezado, y el arreglo no entraba).

**Prueba.** `remuestreo::hilos_soxr::varios_hilos_dan_lo_mismo_que_uno`: seis conversiones
distintas en seis hilos a la vez dan exactamente lo mismo que en uno. Con el arreglo, la suite
completa pasó 6 veces seguidas; antes fallaba alguna de cada pocas corridas.

**Alternativa si se actualiza.** Compilar libsoxr con OpenMP también activa los candados, pero
agrega la dependencia de OpenMP en Android; por eso se prefirió pthreads.
