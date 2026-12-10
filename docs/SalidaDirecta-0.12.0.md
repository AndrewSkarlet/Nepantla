# Salida directa en Android 14: qué puede pedir una app sin root

Investigación del bloque 2 de Nepantla 0.12.0. Fuentes: código de AOSP en la etiqueta
`android-14.0.0_r1` (enlaces al final) y los dumps de `docs/DumpsAudio/`.

## Por qué el bloque 1 cayó en `deep_buffer`

`AudioPolicyManager::openDirectOutput` (AudioPolicyManager.cpp, ~línea 1430) descarta la salida
directa antes de buscar perfiles:

```cpp
// skip direct output selection if the request can obviously be attached to a mixed output
// and not explicitly requested
if (((flags & AUDIO_OUTPUT_FLAG_DIRECT) == 0) &&
        audio_is_linear_pcm(config->format) && config->sample_rate <= SAMPLE_RATE_HZ_MAX &&
        audio_channel_count_from_out_mask(config->channel_mask) <= 2) {
    return NAME_NOT_FOUND;
}
```

`SAMPLE_RATE_HZ_MAX` vale **192000** (`services/audiopolicy/common/include/policy.h`). Así, PCM
estéreo ≤ 192 kHz sin el flag `AUDIO_OUTPUT_FLAG_DIRECT` va al mezclador. Con uso MEDIA, el flujo es
`AUDIO_STREAM_MUSIC`, y con `audio.deep_buffer.media=true` (Qualcomm) el flag vacío se vuelve
`DEEP_BUFFER` (`getOutputForDevices`). Esto coincide con lo medido: I32 y float a 96 kHz cayeron en
`deep_buffer`. La hipótesis queda confirmada.

Cuando sí se busca un perfil directo, gana el **primer** perfil compatible del módulo, salvo que uno
tenga offload (`searchCompatibleProfileHwModules`). En el G8, `direct_pcm` (puerto 6) va antes que
`dop` (puerto 7).

## Vías y su viabilidad en Android 14

| Vía | ¿Pide DIRECT para PCM? | Viable en el G8 | Notas |
|---|---|---|---|
| **PCM > 192 kHz** (352.8 / 384 kHz), AudioTrack o AAudio, API pública | No hace falta: el corte de arriba solo aplica a ≤ 192 kHz | **Probable** (probar con el Laboratorio) | `direct_pcm` admite PCM_32, 8_24 y 24_PACKED a 352.8/384 kHz. Implica que Core sobremuestree con SoXR ×2/×4/×8. No es bit-perfect, pero evita el mezclador y el volumen va por hardware. |
| **AAudio exclusivo (MMAP)**, API pública (NDK) | El perfil `mmap_no_irq_out` es `DIRECT\|MMAP_NOIRQ` | Probable, **solo 48 kHz / 16 bits** | Requiere `SHARING_MODE_EXCLUSIVE` + `LOW_LATENCY`. Core tendría que remuestrear a 48 kHz y reducir a 16 bits con dither él mismo: AAudio convierte sin dither. |
| **Offload** (`AudioTrack.Builder.setOffloadedPlayback`) | Sí: `COMPRESS_OFFLOAD` fuerza DIRECT (`AudioTrack.cpp` ~l. 490) | **No** | `compressed_offload` del G8 no lista ningún PCM (solo MP3, FLAC, ALAC, APE, AAC, WMA), y `AudioFormat` no tiene codificación pública para FLAC/ALAC. |
| **HW A/V sync** (`AudioAttributes.FLAG_HW_AV_SYNC`, pública) | Sí: `audio_flags_to_audio_output_flags` agrega `HW_AV_SYNC\|DIRECT` | **No** | Exige un perfil con `HW_AV_SYNC` (túnel de TV) y no puede caer al mezclador: `getOutputForDevices` devuelve error (`non_direct_output`). Además exige marcas de tiempo en los datos. |
| **USB bit-perfect** (`AudioManager.setPreferredMixerAttributes`, API 34) | Mezclador bit-perfect, no DIRECT | **No** en G8 ni Motorola | `hifi_playback` reporta `mixerBehaviors: 0` en ambos teléfonos. Útil en otros con DAC USB. |
| **AAudio / AudioTrack / OpenSL ES normales** | No | — | Los flags solo salen del modo de rendimiento (`NONE`→ninguno, `LOW_LATENCY`→`FAST\|RAW`, `POWER_SAVING`→`DEEP_BUFFER`; `AudioStreamTrack.cpp` l. 75–92) y de `AudioAttributes`. Ninguno es DIRECT. |
| **Java por reflexión** (API oculta) | No existe | — | `AudioAttributes` no tiene flag que se traduzca a `AUDIO_OUTPUT_FLAG_DIRECT` (solo `HW_AV_SYNC`, `LOW_LATENCY`, `DEEP_BUFFER`). Además, desde Android 9 la API oculta está restringida. |
| **`android::AudioTrack` nativo** (libaudioclient) con `AUDIO_OUTPUT_FLAG_DIRECT` | Sí | **Privado: no recomendado** | `libaudioclient.so` no está en `public.libraries.android.txt`. Desde Android 7 el *linker namespace* de una app (targetSdk ≥ 24) no puede cargarla. Saltarlo requiere trucos del enlazador (p. ej. invocar al cargador con una dirección de llamada de una librería del sistema). La ABI de C++ no es estable: la clase y los constructores cambian entre versiones y fabricantes. Riesgo de cierres. |

### Lo que indica el dump de Poweramp

Su pista tiene `Flags: 00000001` (DIRECT) y atributos `CT UNKNOWN / Usage MEDIA / Source INVALID`.
Ese patrón es el de un `android::AudioTrack` nativo creado con *stream type* MUSIC: al convertir un
stream type a atributos, el contenido queda `UNKNOWN`. El `CT UNKNOWN` es un efecto secundario, no la
causa. Lo que lo lleva a DIRECT es el flag. Con DVC (volumen propio), Poweramp usa una pista normal y
cae en `deep_buffer`, como Nepantla. El dump no permite saber cómo carga `libaudioclient`.

## Conclusión

- Con API pública, **la única forma de llegar a `direct_pcm` en el G8 es pedir PCM > 192 kHz**. El
  Laboratorio ya ofrece 352.8 y 384 kHz para comprobarlo.
- La segunda vía pública es **MMAP exclusivo a 48 kHz / 16 bits**. Evita el mezclador, pero obliga a
  Core a entregar 48/16 con dither.
- Igualar a Poweramp a la frecuencia del archivo (p. ej. 96 kHz) requiere la vía privada
  (libaudioclient). No se implementa sin una decisión explícita.
- Regla de diseño vigente: en ruta DIRECT, Core no aplica volumen digital.

## Fuentes

- AudioPolicyManager.cpp (`openDirectOutput`, `getOutputForDevices`, `getRelevantFlags`,
  `searchCompatibleProfileHwModules`):
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/services/audiopolicy/managerdefault/AudioPolicyManager.cpp
- `SAMPLE_RATE_HZ_MAX = 192000`:
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/services/audiopolicy/common/include/policy.h
- AudioTrack.cpp (DIRECT forzado solo para no-PCM, offload y HW A/V sync):
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/libaudioclient/AudioTrack.cpp
- `audio_flags_to_audio_output_flags`:
  https://android.googlesource.com/platform/system/media/+/refs/tags/android-14.0.0_r1/audio/include/system/audio.h
- AAudio legado, modo de rendimiento → flags, y atributos:
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/libaaudio/src/legacy/AudioStreamTrack.cpp
- AAudio sin contenido UNKNOWN (sin fijar → MUSIC, `AudioStream.cpp` l. 92–94):
  https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-14.0.0_r1/media/libaaudio/src/core/AudioStream.cpp
- Librerías nativas públicas (no incluye libaudioclient):
  https://android.googlesource.com/platform/system/core/+/refs/tags/android-14.0.0_r1/rootdir/etc/public.libraries.android.txt
- Namespaces del enlazador: https://source.android.com/docs/core/permissions/namespaces_libraries
- Cambios de Android 7 (apps no pueden enlazar librerías privadas):
  https://developer.android.com/about/versions/nougat/android-7.0-changes#ndk
- APIs nativas estables del NDK: https://developer.android.com/ndk/guides/stable_apis
- Atributos de mezclador preferidos / bit-perfect (API 34):
  https://developer.android.com/reference/android/media/AudioManager#setPreferredMixerAttributes(android.media.AudioAttributes,%20android.media.AudioDeviceInfo,%20android.media.AudioMixerAttributes)
