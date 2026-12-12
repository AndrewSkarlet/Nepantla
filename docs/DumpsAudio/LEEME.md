# Dumps de las pruebas de Nepantla 0.12.0

Todo lo que se sacó en los teléfonos de prueba durante 0.12.0, en el orden de las versiones:
LG G8 (Android 14, salida directa por el DAC de audífonos) y Motorola edge 60 fusion
(Android 17, sin salida directa; audífonos USB-C EarPods). Son lecturas de `dumpsys`
(`media.audio_flinger`, `media.audio_policy`) y los informes que exporta Nepantla
(`nepantla-diagnostico-*` del Laboratorio y `nepantla-reproduccion-*` de «Grabar sesión»:
`.txt` para leer y `.nadreport` en JSON).

| Carpeta | Versión | Qué se probó |
|---|---|---|
| `01_bloque0_punto_de_partida` | 0.11.0 (antes de 0.12.0) | Cómo sonaban el reproductor de entonces y Poweramp: hilos de AudioFlinger y política con audífonos, bocina y USB. |
| `02_bloque1_salida_directa` | #1 / #2 | Salida directa a 352.8 y 384 kHz por AAudio y AudioTrack (`g8_*`, `moto_*`, `policy_*`), y Poweramp como referencia (`*_g8_pa2`). |
| `03_bloque2_detector` | #2b | Detector de salida en el Laboratorio: audífonos y bocina a 44.1 y 48 kHz en los dos teléfonos. |
| `04_bloque3_detector_en_el_motor` | bloque 3 | El plan de salida en el motor: familias 44.1/48, 96 kHz, ruta alterna, reconexión, gapless antes y después, audífonos Bluetooth y USB. |
| `05_5a.5_core_0.6.0_formatos` | #5a.5 (Core 0.6.0) | Formatos nuevos (Opus, APE, WavPack, DSD): informes del Laboratorio en el G8 y el Motorola. De aquí salió el bloque 6. |
| `06_6.14_estabilidad` | #6.14 | Paquetes APE enormes, DSD, limitador y RMS. De aquí salió el bloque 7 (búsqueda en APE, transiciones, saltos rápidos). |
| `07_7.20_perfil_eficiente` | #7.20 | Perfil Eficiente en los dos teléfonos (`lg_eficiente`, `Moto_eficiente`), sondeo en el hilo principal y la desconexión de los EarPods por el puerto USB-C. |
| `08_7.27_final` | #7.27 | Versión final: todo funcionó. |

## Privacidad

El repositorio es público. Los informes de Nepantla cambian los nombres de dispositivos
Bluetooth por «Bluetooth» al exportarse (salvo que se pida lo contrario) y nunca llevan rutas
de archivos. Del logcat completo del Motorola (`07_7.20_perfil_eficiente`) solo se guardó lo
de audio y USB (`moto_usb_logcat_audio.txt`, 867 de 25 750 líneas), con la red Wi‑Fi, las
direcciones MAC y un id de grupo de mensajería tapados; el resto del registro del teléfono no
tiene que ver con el audio.
