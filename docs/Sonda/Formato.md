# Nepantla Sonda: formato del informe

La Sonda (`:sonda`, `com.project.nepantla.sonda`) genera dos archivos por informe en
`Descargas/Nepantla Sonda`:

- `sonda-<modelo>-<fecha>.json`: el informe (este documento).
- `sonda-<modelo>-<fecha>.zip`: el mismo JSON y los archivos crudos.

`<modelo>` es `Build.MODEL` sin caracteres raros (`LM-G820`); `<fecha>` es `yyyyMMdd-HHmmss` de
cuando se guardó.

Core lo va a leer más adelante. **Regla:** si cambia algo que ya existe (nombre, tipo o significado
de un campo), se sube `schemaVersion` y se anota aquí. Agregar campos nuevos no sube la versión: el
lector debe ignorar lo que no conoce.

## Convenciones

- Texto en UTF-8, JSON con sangría de 2 espacios.
- Un campo que no aplica (API demasiado vieja, nivel de acceso insuficiente) vale `null`, no se omite.
- Fechas en ISO 8601 con zona: `2026-12-12T15:24:07.123-06:00`.
- Tiempos en milisegundos (`…Ms`, `ms`).
- Las direcciones MAC se enmascaran: `XX:XX:XX:XX:9A:0B`. No se recolectan IMEI, número de serie ni cuentas.

## Raíz

| Campo | Tipo | Qué es |
|---|---|---|
| `schemaVersion` | int | Versión de este formato. Hoy `1`. |
| `sonda` | objeto | `version` ("0.1.0"), `versionCode`, `commit` (git corto con que se compiló), `applicationId`. |
| `fecha` | texto | Inicio del informe (primer escenario). |
| `generado` | texto | Cuándo se guardó. |
| `nivel` | objeto | Ver [Nivel](#nivel). |
| `sistema` | objeto o null | A. Ver [Sistema](#sistema-a). |
| `politica` | objeto o null | B. Ver [Política](#política-del-fabricante-b). Se guarda una vez. |
| `capturas` | objeto o null | E. Ver [Capturas](#capturas-e). `null` sin nivel 2/3. Se guarda una vez. |
| `escenarios` | arreglo | Uno por escenario corrido, con C y D. Ver [Escenario](#escenario). |
| `experimentoDirecto` | arreglo o null | Corridas del experimento con `android::AudioTrack` nativo. Ver [Experimento directo](#experimento-directo). `null` si no se corrió. |
| `zip` | texto | Nombre del ZIP que acompaña al JSON. |

## Nivel

```json
"nivel": { "usado": "root", "numero": 3, "detectados": ["sin_permisos", "shizuku", "root"], "capturas": "root",
           "forzado": null, "uidShizuku": 2000 }
```

| Clave | Número | Qué permite |
|---|---|---|
| `sin_permisos` | 1 | APIs públicas y archivos legibles. Sin dumpsys. |
| `shizuku` | 2 | Comandos como shell con Shizuku (UserService). dumpsys, getprop completo, `cat`/`ls` de carpetas cerradas. |
| `root` | 3 | Lo mismo con `su`. Si `su` responde, se usa en lugar de Shizuku. |

- `usado`: el nivel más alto con que se corrió algún escenario (cada escenario trae el suyo).
- `detectados`: niveles disponibles al guardar.
- `capturas`: nivel con que se hicieron las capturas E (`null` si no hay).
- `forzado`: nivel elegido a mano en Inicio al guardar (`null` = automático). Sirve para probar Shizuku en un teléfono con root.
- `uidShizuku`: uid con que corre Shizuku si está listo (`2000` = shell por adb, `0` = iniciado con root), o `null`.

## Sistema (A)

| Campo | Fuente |
|---|---|
| `fabricante`, `marca`, `modelo`, `dispositivo`, `producto`, `hardware` | `Build.*` |
| `display` | `Build.DISPLAY` |
| `fingerprint` | `Build.FINGERPRINT` |
| `sdk`, `version`, `parcheSeguridad` | `Build.VERSION.*` |
| `plataforma` | `ro.board.platform` (p. ej. `msmnile`) |
| `socFabricante`, `socModelo` | `Build.SOC_*` (API 31+, si no `null`) |
| `propiedades` | Objeto clave → valor (texto) de `getprop`, solo `ro.board.platform` y los prefijos `ro.vendor.audio.`, `ro.audio.`, `persist.vendor.audio.`, `af.`, `vendor.audio.`. |
| `fuentePropiedades` | `app` (getprop como la app: SELinux oculta casi todas las del fabricante), `shizuku` o `root`. |

## Política del fabricante (B)

```json
"politica": {
  "carpetas": ["/vendor/etc", "/vendor/etc/audio", "/odm/etc", "/system/etc"],
  "carpetasSinAcceso": [],
  "principal": "/vendor/etc/audio_policy_configuration.xml",
  "archivos": [ … ],
  "politicas": [ … ],
  "errores": []
}
```

- `principal`: la que Android probablemente carga, por su orden de búsqueda
  (`/odm/etc`, `/vendor/etc/audio`, `/vendor/etc`, `/system/etc`), o `null`.
- `carpetasSinAcceso`: carpetas que existen pero no se pudieron listar.

### `archivos[]`: copiados tal cual al ZIP

| Campo | Qué es |
|---|---|
| `ruta` | Ruta en el teléfono. |
| `tipo` | `policy` (audio_policy_configuration\*.xml), `include` (archivo incluido por una política), `mixer_paths` (mixer_paths\*.xml), `platform_info` (audio_platform_info\*.xml). Los dos últimos solo se copian, no se parsean. |
| `zip` | Ruta dentro del ZIP: `politica` + ruta (`politica/vendor/etc/mixer_paths_tavil.xml`). |
| `bytes`, `sha256` | Tamaño y hash del archivo copiado. |
| `fuente` | `app` (lectura directa) o el nivel con que se leyó (`cat`). |
| `incluidoPor` | Solo en `include`: el archivo que lo incluye. |

### `politicas[]`: una por cada audio_policy_configuration\*.xml, ya con sus includes

| Campo | Qué es |
|---|---|
| `archivo` | Ruta del archivo parseado. |
| `version` | Atributo `version` de la raíz. |
| `configuracionGlobal` | Atributos de `<globalConfiguration>`. |
| `modulos[]` | Ver abajo. Incluye los módulos que vienen de `xi:include`. |
| `includes[]` | `{ desde, href, ruta, leido }`. `href` como está en el XML; `ruta` resuelta (relativa al archivo que incluye, absoluta, o encontrada por nombre en las otras carpetas); `ruta: null, leido: false` si no se encontró. |
| `errores[]` | Texto. XML inválido, includes que faltan, etc. |

Módulo:

```json
{
  "nombre": "primary", "halVersion": "2.0",
  "archivo": "/vendor/etc/audio_policy_configuration.xml",
  "attachedDevices": ["Earpiece", "Speaker"],
  "defaultOutputDevice": "Speaker",
  "mixPorts": [
    {
      "nombre": "direct_pcm", "role": "source",
      "flags": ["AUDIO_OUTPUT_FLAG_DIRECT"],
      "perfiles": [
        { "formato": "AUDIO_FORMAT_PCM_32_BIT", "tasas": [44100, 48000, 352800, 384000],
          "canales": ["AUDIO_CHANNEL_OUT_MONO", "AUDIO_CHANNEL_OUT_STEREO"], "dinamico": false }
      ],
      "maxOpenCount": 1, "maxActiveCount": 1
    }
  ],
  "devicePorts": [
    { "tagName": "Wired Headphones", "tipo": "AUDIO_DEVICE_OUT_WIRED_HEADPHONE", "role": "sink",
      "direccion": "…", "perfiles": [ … ], "formatosCodificados": ["AUDIO_FORMAT_AC3"] }
  ],
  "routes": [ { "tipo": "mix", "sink": "Wired Headphones", "sources": ["primary output", "direct_pcm"] } ]
}
```

- `flags`: los del atributo `flags` separados por `|` (`PRIMARY`, `FAST`, `DEEP_BUFFER`, `DIRECT`,
  `COMPRESS_OFFLOAD`, `NON_BLOCKING`, `HW_AV_SYNC`, `MMAP_NOIRQ`, …), tal cual, con el prefijo
  `AUDIO_OUTPUT_FLAG_` o `AUDIO_INPUT_FLAG_`. Arreglo vacío si no hay.
- `perfiles[].dinamico`: `true` si el perfil no tiene formato (lo decide el HAL al conectar).
- `maxOpenCount`, `maxActiveCount`, `direccion`, `formatosCodificados`: solo si están en el XML.
- `archivo`: dónde está declarado el módulo (puede ser un include).

## Capturas (E)

Una sola vez por informe, en reposo (antes de abrir streams), solo con nivel 2/3:

```json
"capturas": {
  "audio_flinger": { "comando": "dumpsys media.audio_flinger", "zip": "capturas/audio_flinger.txt",
                     "bytes": 412345, "ms": 180, "completo": true, "error": null },
  "audio_policy":  { … "zip": "capturas/audio_policy.txt" … },
  "audio":         { … "zip": "capturas/audio.txt" … }
}
```

`completo: false` si el comando pasó su tope (20 s); el texto guardado es lo que alcanzó a salir.

## Escenario

```json
{
  "id": 1, "tipo": "audifonos_cable", "etiqueta": "Sennheiser HD 600", "codec": null,
  "modo": "rapido", "nivel": "root",
  "inicio": "2026-12-12T15:24:07-06:00", "duracionMs": 14012, "completo": true,
  "dispositivoElegido": { "id": 41, "tipo": 4, "tipoNombre": "WIRED_HEADPHONES", "nombre": "LM-G820" },
  "android": { … },
  "pruebas": [ … ],
  "resumen": { … }
}
```

| Campo | Qué es |
|---|---|
| `tipo` | `altavoz`, `audifonos_cable`, `bluetooth`, `usb_dac`, `otro`, u `observacion` (ver [Observar otra app](#observar-otra-app)). |
| `etiqueta` | Texto libre del usuario (puede ser `""`). |
| `codec` | Códec Bluetooth que escribió el usuario, o `null`. |
| `modo` | `rapido`, `completo` u `observacion`. |
| `nivel` | Nivel de acceso con que corrió este escenario. |
| `nivelForzado` | `true` si ese nivel se forzó a mano. |
| `completo` | `false` si el usuario canceló a la mitad. |
| `dispositivoElegido` | El dispositivo de salida de las pruebas D. `tipo` es `AudioDeviceInfo.TYPE_*`. |
| `propiedades`, `fuentePropiedades` | Las propiedades de audio (mismo filtro y formato que `sistema.propiedades`) leídas al empezar **este** escenario: cambian con los ajustes del DAC (`persist.vendor.audio.hifi.enabled`, `persist.vendor.audio.ess.mode`…). `sistema.propiedades` queda como las del primer escenario. |
| `essReposo` | Solo nivel 3: controles del DAC ESS leídos con tinymix al empezar el escenario, sin streams abiertos. Ver [ESS](#ess-tinymix). `null` sin nivel 3 o si el teléfono no tiene esos controles. |

### `android` (C): lo que dice Android

| Campo | Fuente |
|---|---|
| `tasaSalida` | `PROPERTY_OUTPUT_SAMPLE_RATE` (int o null). |
| `framesPorBuffer` | `PROPERTY_OUTPUT_FRAMES_PER_BUFFER`. |
| `bajaLatencia`, `proAudio` | `FEATURE_AUDIO_LOW_LATENCY`, `FEATURE_AUDIO_PRO`. |
| `dispositivos[]` | Cada salida de `getDevices(GET_DEVICES_OUTPUTS)`, ver abajo. |
| `perfilesDirectos` | `getDirectProfilesForAttributes` (API 33+) para `USAGE_MEDIA`/`CONTENT_TYPE_MUSIC`: arreglo de perfiles. `null` antes de API 33; `{ "error": … }` si falló. |
| `soporteDirecto` | `getDirectPlaybackSupport` (API 33+): `{ formato, tasa, canales, valor, banderas }` para PCM_16BIT, PCM_24BIT_PACKED, PCM_32BIT y PCM_FLOAT a 44,1–384 kHz, y MP3, AAC_LC, OPUS, AC3, E_AC3, DTS, DTS_HD y DOLBY_TRUEHD a 48 kHz, en estéreo. `banderas` ⊂ `OFFLOAD`, `OFFLOAD_GAPLESS`, `BITSTREAM` (en PCM, Android usa `BITSTREAM` para decir «salida directa sin offload»). Si no se pudo preguntar (p. ej. `AudioFormat.Builder` rechaza la tasa), la entrada trae `error` en lugar de `valor` y `banderas`. |

Dispositivo:

| Campo | Fuente |
|---|---|
| `id`, `tipo`, `tipoNombre`, `nombre` | `getId`, `getType` (y su nombre: `BUILTIN_SPEAKER`, `WIRED_HEADPHONES`, `BLUETOOTH_A2DP`, `USB_DEVICE`…), `getProductName`. |
| `direccion` | `getAddress`, MAC enmascarada. |
| `tasas`, `canales`, `mascarasCanal`, `mascarasIndice` | `getSampleRates`, `getChannelCounts`, `getChannelMasks`, `getChannelIndexMasks` (enteros de Java: `12` = estéreo, `4` = mono). Vacío = cualquiera. |
| `codificaciones` | `getEncodings` por nombre (`PCM_16BIT`, `PCM_FLOAT`, `PCM_24BIT_PACKED`, `PCM_32BIT`, `AC3`…). |
| `modosEncapsulamiento` | `getEncapsulationModes` (API 30+). |
| `perfiles` | `getAudioProfiles` (API 31+): `{ formato, tasas, mascarasCanal, mascarasIndice, encapsulamiento }`; `null` antes. |
| `descriptores` | `getAudioDescriptors` (API 31+): `{ estandar, descriptor (hex), encapsulamiento }`; `null` antes. |
| `mixerAttributes` | `getSupportedMixerAttributes` (API 34+): `{ formato, tasa, mascaraCanal, comportamiento }`, `comportamiento` = `DEFAULT` o `BIT_PERFECT`; `null` antes. |
| `bitPerfect` | `true` si algún mixerAttribute es `MIXER_BEHAVIOR_BIT_PERFECT`; `null` antes de API 34. |

### `pruebas[]` (D): pruebas de apertura en el dispositivo elegido

```json
{
  "indice": 24, "api": "aaudio",
  "pedido":   { "tasa": 384000, "formato": "I32", "canales": 2, "sharing": "EXCLUSIVE",
                "performance": "LOW_LATENCY", "deviceId": 41 },
  "resultado": "ok", "error": null, "codigo": null,
  "obtenido": { "tasa": 384000, "formato": "I32", "canales": 2, "sharing": "SHARED",
                "performance": "NONE", "deviceId": 41, "framesPerBurst": 7680,
                "bufferCapacity": 15360, "bufferSize": 15360, "sessionId": 833, "callbacks": 3 },
  "sesion": 833, "abiertoMs": 412, "esperaPreviaMs": 0, "reintentos": 0,
  "dump": { "ms": 350, "completo": true, "conStreamAbierto": true, "error": null },
  "hilo": { "nombre": "AudioOut_10D", "tipo": "DIRECT", "ioHandle": 269, "standby": false,
            "tasaHal": 384000, "formatoHal": "AUDIO_FORMAT_PCM_32_BIT", "canales": 2, "framesHal": 15360,
            "dispositivos": "0x8 (AUDIO_DEVICE_OUT_WIRED_HEADPHONE)",
            "flagsHal": ["AUDIO_OUTPUT_FLAG_DIRECT", "AUDIO_OUTPUT_FLAG_DEEP_BUFFER"], "coincidencia": "sesion",
            "mixPort": "direct_pcm" },
  "veredicto": "directo",
  "zip": "hilos/e1/p024.txt"
}
```

| Campo | Qué es |
|---|---|
| `indice` | Orden de la prueba dentro del escenario (desde 0). |
| `api` | `aaudio` o `audiotrack`. |
| `pedido` | Lo que se pidió. `contenido`: `MUSIC`, `UNKNOWN` o `sin fijar`; `control`: la clave de la prueba de control, si es una. AAudio: `formato` ∈ `I16`, `I24_PACKED`, `I32`, `FLOAT`; `sharing` ∈ `EXCLUSIVE`, `SHARED`; `performance` ∈ `NONE`, `LOW_LATENCY`. AudioTrack: `formato` ∈ `PCM_16BIT`, `PCM_24BIT_PACKED`, `PCM_32BIT`, `PCM_FLOAT`; `preferido` = si se llamó `setPreferredDevice`. Siempre estéreo. |
| `resultado` | `ok` (abrió), `error` (no abrió) o `no_disponible` (el formato no existe en este Android: I24/I32 necesitan API 31). |
| `error`, `codigo` | Texto del error (`AAUDIO_ERROR_INVALID_FORMAT`, excepción de Java…) y código numérico si lo hay. |
| `obtenido` | Lo que concedió el sistema. AAudio: `tasa`, `formato`, `canales`, `sharing`, `performance`, `deviceId`, `framesPerBurst`, `bufferCapacity`, `bufferSize`, `sessionId`, `callbacks` (veces que el callback escribió silencio), y `errorInicio`/`errorStream` si hubo. AudioTrack: `minBufferSize` (de `getMinBufferSize`; negativo = la rechazó), `buferPedidoMs`, `tasa`, `tasaReproduccion`, `formato`, `canales`, `routedDevice` (`{ id, tipoNombre, nombre }` o null), `sessionId`, `bufferSize`, `bufferCapacity`, `underruns`, `performance`. `null` si no abrió (AudioTrack puede traer solo `minBufferSize`). |
| `sesion` | Id de sesión de audio del stream (para buscarlo en dumpsys). |
| `abiertoMs` | Cuánto vivió el stream: desde que se pidió hasta que se cerró y liberó. Sin nivel 2/3, menos de 300 ms. Con nivel 2/3 sigue abierto (escribiendo ceros) hasta que dumpsys termina, con tope de 3 s. |
| `esperaPreviaMs` | Cuánto se esperó antes de abrir para que Android soltara la salida directa de la prueba anterior: si la anterior y esta pasan de 192 kHz, hasta 1 s desde el cierre anterior (en el G8 Android tarda ~614 ms y `direct_pcm` admite una sola salida abierta). |
| `reintentos` | Veces que AAudio devolvió `AAUDIO_ERROR_INVALID_STATE` a más de 192 kHz y se volvió a intentar (hasta 4, cada 250 ms; igual que el motor). Si sigue fallando, `resultado` es `error`. |
| `dump` | Solo con nivel 2/3: `dumpsys media.audio_flinger` y las líneas `IOProfile name:` de `dumpsys media.audio_policy`, capturados juntos mientras el stream estaba abierto. `ms` = cuánto tardó dumpsys; `conStreamAbierto` = si terminó antes de cerrar el stream (si es `false`, el stream se cerró por el tope de 3 s antes de que dumpsys acabara). |
| `hilo` | El hilo de audio_flinger que atendió el stream, o `null`. `tipo` ∈ `MIXER`, `DIRECT`, `OFFLOAD`, `MMAP_PLAYBACK`, `DUPLICATING`, `SPATIALIZER`, `BIT_PERFECT`. `tasaHal`, `formatoHal`, `canales`, `framesHal` y `flagsHal` son los del stream del HAL (no los del cliente). `coincidencia`: `sesion` (se encontró la sesión del stream), `pid` (un track de la Sonda en ese hilo) o `mmap_activo` (no se vio la sesión pero había un hilo MMAP activo: en MMAP compartido el cliente es el servicio de AAudio). `mixPort`: el mixPort de la política que abrió ese hilo (se une por el I/O handle con los outputs abiertos de audio_policy), o `null` si no apareció. |
| `clientePolitica` | Solo nivel 2/3: el cliente de este stream en `dumpsys media.audio_policy` (por su sesión): lo que **pidió**. Ver [Clientes de audio_policy](#clientes-de-audio_policy). `null` si no apareció. |
| `ess` | Solo nivel 3: los mismos controles del ESS leídos mientras el stream estaba abierto (en la misma llamada que dumpsys). Ver [ESS](#ess-tinymix). |
| `veredicto` | Ver la tabla de abajo. |
| `zip` | Texto del hilo en el ZIP (`hilos/e<escenario>/p<indice>.txt`): el bloque de ese hilo en el dump o, si no se encontró, el dump entero (máximo 5 por escenario). `null` si no hay. |

Veredictos:

| Valor | Significa |
|---|---|
| `directo` | Hilo `DIRECT`: el stream llegó al HAL sin el mezclador del sistema. |
| `bit_perfect` | Hilo `BIT_PERFECT`. |
| `mmap` | Hilo `MMAP_*`: sin mezclador. |
| `offload` | Hilo `OFFLOAD`. |
| `mezclador` | Hilo `MIXER`, `DUPLICATING` o `SPATIALIZER`: el sistema mezcla y remuestrea a `tasaHal`. |
| `mmap_probable` | Sin dumpsys (nivel 1), pero AAudio concedió `EXCLUSIVE`, lo que implica MMAP. |
| `sin_datos` | Abrió, pero no se sabe la ruta (nivel 1, o no se encontró el hilo). |
| `no_abrio` | `resultado` no es `ok`. |

Combinaciones de cada modo:

- **rapido** (41 pruebas: 39 más las 2 de control). AAudio: tasas {44100, 48000, 96000, 192000, 352800, 384000} × {I16, FLOAT}, más I32 a 384000, cada una en (EXCLUSIVE + LOW_LATENCY) y (SHARED + NONE). AudioTrack: las mismas 13 tasa/formato, con `setPreferredDevice`.
- **completo** (194 pruebas: 192 más las 2 de control). AAudio: {44100, 48000, 88200, 96000, 176400, 192000, 352800, 384000} × {I16, I24_PACKED, I32, FLOAT} × {EXCLUSIVE, SHARED} × {NONE, LOW_LATENCY}. AudioTrack: las 8 tasas × {PCM_16BIT, PCM_24BIT_PACKED, PCM_32BIT, PCM_FLOAT} × con y sin `setPreferredDevice`.
- **Pruebas de control** (en los dos modos; `pedido.control`): lo mismo que pide Poweramp a 96 kHz, menos la flag
  `AUDIO_OUTPUT_FLAG_DIRECT`, que no se puede pedir con API pública.
  - `at_ct_unknown_bufer_corto`: AudioTrack 96 kHz PCM_32BIT con preferido, content type UNKNOWN y búfer igual al
    mínimo (menos de 100 ms, `obtenido.buferPedidoMs`), para que Android no active el ahorro de energía (DEEP_BUFFER).
  - `aaudio_sin_contenido`: AAudio I32 96 kHz SHARED + NONE sin `setContentType` (usage MEDIA sí).

### `mixPortsClave`

Sección aparte para los mixPorts de la salida directa del G8: `dop`, `hifi_playback` y `direct_pcm`
(siempre los tres, en ese orden, aunque el teléfono no los tenga).

```json
{
  "nombre": "direct_pcm", "enPolitica": true,
  "definiciones": [ { "archivo": "/vendor/etc/audio_policy_configuration.xml", "modulo": "primary",
                      "flags": ["AUDIO_OUTPUT_FLAG_DIRECT"], "perfiles": [ … ] } ],
  "flagsCargadas": ["AUDIO_OUTPUT_FLAG_DIRECT"],
  "conDatos": true, "llego": true,
  "pruebas": [24, 25], "porApi": { "aaudio": 2, "audiotrack": 0 },
  "nota": "2 pruebas llegaron a direct_pcm."
}
```

| Campo | Qué es |
|---|---|
| `definiciones` | Cada declaración del mixPort en las políticas parseadas (B): archivo, módulo, flags y perfiles (mismo formato que en `politica`). Vacío si no existe. |
| `flagsCargadas` | Flags con que audio_policy cargó ese perfil, de la captura E (`N. "dop"; 0x0001 (AUDIO_OUTPUT_FLAG_DIRECT)`): muestra si Android ignoró alguna flag del fabricante. `null` sin captura E. |
| `conDatos` | `true` si el escenario tiene dumps por prueba (nivel 2/3); sin eso no se puede saber el mixPort de cada hilo. |
| `pruebas`, `porApi` | `indice` de las pruebas cuyo `hilo.mixPort` es este, y cuántas por API. |
| `nota` | Texto legible. Si ninguna prueba llegó: qué flags pide el mixPort en cada política y con cuáles lo cargó Android. |

### Observar otra app

Escenario `tipo: "observacion"`, `etiqueta: "Observación: <app>"`, con `pruebas` vacío y
`observacion` lleno (en los demás escenarios `observacion` es `null`). Necesita nivel 2 o 3 y es solo
lectura: la Sonda no abre streams, no toca el volumen y de la app solo usa lo que muestran los
dumpsys (más su paquete, nombre y uid, que da el sistema al elegirla). `essReposo` es `null` (la app
está sonando) y la captura E no se toma en este escenario.

Mientras la app suena se toma una captura por segundo de reloj durante 20 s (el `indice` de cada muestra es
su segundo). Cada captura tiene un tope de 2 s: si dumpsys tarda más, la muestra queda `completo: false` y
los segundos que se pasaron quedan sin muestra. A los 20 s se corta aunque falten. Cada captura es: `dumpsys media.audio_flinger`, las líneas
`IOProfile name:` de `dumpsys media.audio_policy` y, con nivel 3, el ESS con tinymix.

```json
"observacion": {
  "app": { "paquete": "com.maxmpz.audioplayer", "nombre": "Poweramp", "uid": 10185 },
  "intervaloMs": 1000, "duracionMs": 20012,
  "muestras": [
    { "indice": 3, "tMs": 3001, "ms": 120, "completo": true, "sesionesApp": [241],
      "tracks": [
        { "coincidencia": "sesion",
          "hilo": { "nombre": "AudioOut_7D", "tipo": "DIRECT", "tasaHal": 96000, "formatoHal": "AUDIO_FORMAT_PCM_32_BIT",
                    "flagsHal": ["AUDIO_OUTPUT_FLAG_DIRECT", "AUDIO_OUTPUT_FLAG_DEEP_BUFFER"], "mixPort": "direct_pcm", … },
          "track": { "sesion": 241, "cliente": 3965, "uid": null, "id": "73", "tipo": null, "activo": true, "estado": "A",
                     "flags": "0x000", "formato": "PCM_32_BIT", "formatoCrudo": "00000003", "mascaraCanal": "00000003",
                     "tasa": 96000, "streamType": "3", "usage": "MEDIA", "contenido": "UNKNOWN" } }
      ],
      "ess": { … }, "zip": "observacion/e2/m03.txt" }
  ],
  "resumen": {
    "muestras": 18, "muestrasEsperadas": 20, "incompletas": [13], "conTrackActivo": 18,
    "rutas": { "DIRECT AudioOut_7D (direct_pcm) · HAL 96000 Hz PCM_32_BIT": 18 },
    "pedidos": { "96000 Hz PCM_32_BIT · MEDIA / UNKNOWN · flags 0x000": 18 },
    "estadosEss": { "Hifi": 18 }
  }
}
```

| Campo | Qué es |
|---|---|
| `duracionMs`, `resumen.muestrasEsperadas`, `resumen.incompletas` | Duración real (reloj), muestras esperadas (20) y segundos cuya captura pasó del tope de 2 s. |
| `muestras[].sesionesApp` | Sesiones de audio de la app según la tabla `Global session refs` (filas con su uid o su paquete). |
| `tracks[].coincidencia` | Cómo se supo que el track es de la app: `uid` (columna `Client(pid/uid)` del formato nuevo), `sesion` (una de `sesionesApp`) o `pid` (el pid de esas filas). |
| `tracks[].hilo` | El hilo que lo atiende, como en `pruebas[].hilo` (tipo, output, tasa y formato del HAL, flags del output, `mixPort`). |
| `tracks[].track` | Columnas de la fila del track: `id`, `tipo` (`F1` = fast…), `activo`, `estado`, `flags` (del track, en hexadecimal, tal cual), `formato` (`audio_format_t` con nombre; `formatoCrudo` sin traducir), `mascaraCanal`, `tasa`, `streamType`, `usage` y `contenido` (con nombre). Lo que no exista en esa versión de Android es `null`. |
| `muestras[].clientesPolitica` | Los clientes de la app en audio_policy (por su uid o sus sesiones): flags de salida pedidas y atributos. Ver [Clientes de audio_policy](#clientes-de-audio_policy). |
| `muestras[].ess` | Igual que `pruebas[].ess` (nivel 3). |
| `muestras[].zip` | La captura cruda de esa muestra en el ZIP (MAC enmascaradas). |
| `resumen.pedidosPolitica` | Cuántas muestras tuvieron un cliente activo de la app con cada combinación de flags pedidas, usage/contenido, stream, tasa, formato y mixPort. |
| `resumen.rutas`, `resumen.pedidos`, `resumen.estadosEss` | Cuántas muestras tuvieron un track activo de la app por cada ruta, por cada petición (tasa, formato, usage/contenido, flags) y por cada `Es9018 State`. |

### `resumen`

```json
"resumen": {
  "total": 39, "abrieron": 28, "fallaron": 11, "noDisponibles": 0,
  "porVeredicto": { "directo": 6, "mezclador": 22, "no_abrio": 11 },
  "sinMezclador": [18, 19, 22],
  "mezclador": [0, 1, 2],
  "tasasHal": { "48000": 22, "384000": 6 }
}
```

`essPorRuta` (solo nivel 3): por ruta (`direct_pcm`, `hifi_playback`, `dop`, `mezclador` u otro
veredicto), `{ "pruebas", "activo", "bypass", "estadoHifi" }`: en cuántas pruebas con lectura del ESS el
`Es9218 Bypass` estaba en Off o en On, y en cuántas `Es9018 State` era `Hifi`.

`sinMezclador` y `mezclador` son `indice` de `pruebas`. `sinMezclador` junta `directo`,
`bit_perfect`, `mmap` y `offload`. `tasasHal`: tasa del HAL → número de pruebas (solo con nivel 2/3).

## Clientes de audio_policy

Con cada captura (pruebas D y «Observar otra app») se guardan, de `dumpsys media.audio_policy`, las
cabeceras de los outputs y los bloques de sus clientes (`grep -E -A5 'IOProfile name:|Session ID: [0-9]+; uid'`).
Muestran lo que el cliente **pidió**, a diferencia del hilo de audio_flinger, que muestra lo que le dieron:

```json
{ "portId": 78, "sesion": 473, "uid": 10185, "estado": "Active",
  "formato": "PCM_32_BIT", "tasa": 96000, "mascaraCanal": "0x3",
  "contenido": "UNKNOWN", "uso": "MEDIA", "fuente": "INVALID", "flagsAtributos": "0x0",
  "stream": 3, "flagsPedidas": ["AUDIO_OUTPUT_FLAG_DIRECT"], "flagsPedidasCrudas": "00000001",
  "ioHandle": 133, "mixPort": "direct_pcm" }
```

- `flagsPedidas`: `audio_output_flags_t` del cliente (`Stream: 3; Flags: 00000001`), con nombre; vacío = ninguna.
  Son las flags **como las registró audio_policy**: las que pidió el cliente más las que agrega la política
  (en el G8, `DEEP_BUFFER` a todo lo de media que no pidió nada, por `audio.deep_buffer.media`). Un cliente
  que pidió `DIRECT` (Poweramp, Resonāda) aparece con `DIRECT`.
- `contenido`, `uso`, `fuente`, `flagsAtributos`: los `AudioAttributes` del cliente, sin el prefijo `AUDIO_…_`.
- `ioHandle` y `mixPort`: el output bajo el que aparece el cliente.

## ES9218P (registros)

`pruebas[].es9218` y, en el experimento directo, `experimentoDirecto[].pruebas[].es9218`: los registros
del ES9218P leídos de `/sys/kernel/es9218_dac/registers` con el stream abierto (nivel 3; solo con
`cat`, la Sonda nunca escribe en `/sys/kernel/es9218_dac`). `null` sin nivel 3, si el nodo no existe o si
la captura no alcanzó a leerlos. Los significados vienen de la hoja de datos del ES9218P (v2.0, ESS).

| Campo | Qué es |
|---|---|
| `valida` | El chip respondió. En reposo (bypass) no responde por I2C y todos los registros se leen `0x95`. |
| `dpll` | DPLL_NUM, registros #69…#66 (#66 es el byte bajo): razón entre la tasa de audio y CLK, por 2³². |
| `divisorReloj` | #65 [3:2] `CLK_GEAR_R`: CLK = XI ÷ 1, 2, 4 u 8 (el clock gearing automático lo cambia con la tasa). |
| `tasaMedidaHz` | `dpll × (mclkHz ÷ divisorReloj) / 2³²`, solo con el DPLL enganchado. `null` sin #65 o sin enganche. |
| `mclkHz` | 45 158 400: reloj XI del ES9218P en el G8, deducido de DPLL, #65 y la tasa del kernel (cuadra a 44,1, 48, 96 y 192 kHz). El driver declara 49 152 000, pero no lo usa. |
| `enganchado` | #64 [0] `LOCK_STATUS`: DPLL enganchado a la tasa de entrada (o 1 si el chip es maestro). |
| `automute` | #64 [1] `AUTOMUTE_STATUS`. |
| `mute` | #07 [0] `MUTE`. |
| `dop` | #06 [3] `DOP_ENABLE`: la lógica DoP está habilitada. |
| `dopValido` | #72 [3] `DOP_VALID`: el decodificador DoP detectó una señal DoP válida. |
| `i2sValido` | #72 [1] `I2S_SELECT`: marco y reloj de bits I2S válidos. |
| `dsdRespaldo` | #72 [0] `DSD_SELECT`: el decodificador DSD se usa como respaldo. |
| `maestro` | #10 [7] `MASTER_MODE`: el chip saca DATA_CLK y DATA1 (relojes de bit y de trama). |
| `palabraSerie` | #01 [7:6] `SERIAL_LENGTH`: pulsos de DATA_CLK por palabra (16, 24 o 32 bits). |
| `filtro` | #07 [7:5] `FILTER_SHAPE` (p. ej. `0x40` = fase mínima, caída rápida). |
| `bypassOsf` | #07 [3] `BYPASS_OSF`: salta el filtro de sobremuestreo interno (el driver lo enciende a 384 kHz). |
| `autoClockGear` | #29 [2] `AUTO_CLK_GEAR` (el driver pone #29 = `0x06`: automático, divisor máximo 4). |
| `chip` | #64 [7:2] `CHIP_ID` = `0b11010x`: ES9218P. |
| `tasaSegunDriver` | Según #06 en PCM: `48 kHz` (`0x44`), `otra` (`0x43`), `DoP` (`0x4a`) o el valor crudo; es lo que escribe el driver de LineageOS. |
| `registros` | Todos los leídos, crudos (`"07": "0x40"`). |

## ESS (tinymix)

Solo con nivel 3 (root). Controles del Quad DAC (ESS Sabre) del LG leídos con `tinymix '<nombre>'`,
**solo lectura**: cada lectura lleva un único argumento, el nombre del control; nunca se escribe un
valor. Se leen en reposo al empezar cada escenario (`essReposo`) y con cada stream abierto
(`pruebas[].ess`).

```json
"ess": {
  "bypass": false, "activo": true,
  "controles": { "Es9218 Bypass": "Off", "Es9018 State": "…", "RX HPH Mode": "CLS_H_HIFI",
                 "LGE ESS DIGITAL FILTER SETTING": "9", "Es9218 NORMAL_HARMONIC LEFT": "-1 -1 -1 -1", … }
}
```

- `bypass`: `true` si `Es9218 Bypass` = On; `activo` = lo contrario. `null` si no se pudo leer.
- `estadoChip`: `Es9018 State`. En el G8 vale `Bypass` en reposo y `Hifi` con un stream abierto hacia los
  audífonos con el DAC activado, mientras `Es9218 Bypass` sigue en On: por eso el resumen cuenta los dos.
- `controles`: nombre → valor como lo muestra tinymix (en los enum, la opción elegida; en los enteros, sin el rango).
  Se leen: `Es9218 Bypass`, `Es9018 State`, `Es9018 Chip State`, `HiFi Function`, `RX HPH Mode`,
  `HiFi Filter`, `HIFI Custom Filter`, `LGE ESS DIGITAL FILTER SETTING`, `Es9018 AVC Volume`,
  `Es9018 HEADSET TYPE`, `Es9018 Dop`, `Es9218 AUTO_MUTE`, `LGE ESS FADE INOUT`, los seis
  `*_HARMONIC` (NORMAL, ADVANCE y AUX, izquierdo y derecho), `HPH Type`, `HPHL Impedance`,
  `HPHR Impedance`, `DAC Down Conversion(…)` y `SDO data selection(…)`. Los que no existen en el teléfono no aparecen.

## Experimento directo

Abre un `android::AudioTrack` nativo (la clase de C++ que usan Poweramp y Resonāda, no la de Java) con
`AUDIO_OUTPUT_FLAG_DIRECT`, stream MUSIC y canales estéreo. Solo existe en Android 14 (API 34), donde la
versión antigua de `AudioTrack::set()` todavía está en `libaudioclient`. Corre en el proceso aislado
`:directo`: si algo falla dentro del framework, muere ese proceso y la Sonda lo anota.

Antes de crear nada, la Sonda resuelve los símbolos leyendo el ELF de cada biblioteca ya cargada en el
proceso y compara sus primeros bytes con la memoria. Además, en `libmedia_jni` del teléfono, verifica
que el framework haga `new` de 1312 bytes antes de `AudioTrack()` y que RefBase esté en el desplazamiento
`−0x18` de la vtable. Si algo no coincide: `no_disponible`.

Memoria: la reserva el `operator new` del sistema. La Sonda toma una sola referencia fuerte (`incStrong`)
y la suelta una sola vez (`decStrong`); el destructor y el `delete` los hace el sistema. Cierre:
`stop()`, luego el join del hilo de escritura con tope de 1 s, y solo entonces `decStrong`. Si el join no
termina a tiempo, no hay `decStrong`: se anota `fuga` y el proceso `:directo` se cierra.

Cada corrida:

| Campo | Tipo | Qué es |
|---|---|---|
| `corrida` | int | Número de corrida en la sesión. |
| `fecha` | texto | Cuándo empezó. |
| `nivel` | texto | `con dumpsys y logcat` (nivel 2/3) o `sin dumpsys (nivel 1)`. |
| `detenido` | texto o null | `audioserver_reiniciado` si cambió el pid de audioserver; la corrida se detiene ahí. |
| `dispositivo` | objeto o null | `id` y `tipo` (`AudioDeviceInfo`) del dispositivo de medios elegido. |
| `pruebas` | arreglo | Una por combinación, en orden. |

Cada prueba:

| Campo | Tipo | Qué es |
|---|---|---|
| `indice` | int | 1, 2, 3… |
| `pedido` | objeto | `tasa`, `formato` (`PCM_16_BIT`, `PCM_24_BIT_PACKED`, `PCM_32_BIT`, `PCM_FLOAT`), `flags` (siempre `AUDIO_OUTPUT_FLAG_DIRECT`), `stream` (`MUSIC`), `atributos` (true: `audio_attributes_t` con uso MEDIA y contenido MUSIC; false: sin atributos), `dispositivo`, `extra` (true si no es de las seis pedidas al principio), `senal` (`"ceros"` u objeto del tono) y `escuchar`. |
| `sesion` | int | Sesión de audio (`AudioManager.generateAudioSessionId()`). |
| `apertura` | objeto | Lo que respondió `:directo`: `resultado` (`abierto`, `no_disponible`, `error`, `proceso_terminado`), `pid`, `verificacion` (`tamanoObjeto`, `desplazamientoVtable`, `coincidencias`), `estadoSet`, `strongCountTrasInc`, `desplazamientoRefBase`, `tasa`, `output`. |
| `cierre` | objeto o null | `cierre` (`liberado` o `fuga`), `motivo` (`pedido`, `automatico`, `fallo_set`, `fallo_start`), `strongCountAntesDecStrong`, `bytesEscritos`, `abiertoMs`, `inicioEpochMs` (hora de `start()`), y del tono: `framesTono`, `picoTono`, `framesFundido`, `envolventeInicio`/`envolventeFinal` (pico por décimo del fundido), `msFinCerosAntes`, `msFinTono`, `msFinCerosDespues`. |
| `audioserver` | objeto | `pidAntes`, `pidDespues` (`pidof audioserver`), `reiniciado`. |
| `captura` | objeto o null | `ms`, `completo`, `intentos` de dumpsys con el stream abierto. Se captura a partir de 300 ms después de abrir y se repite si el hilo sigue en standby, todo antes de 2,5 s. |
| `hilo` | objeto o null | El hilo de AudioFlinger, como en [`pruebas[].hilo`](#pruebas-d-pruebas-de-apertura-en-el-dispositivo-elegido), más `framesEscritos` («Frames written» del hilo: lo que le entregó al HAL). |
| `clientePolitica` | objeto o null | El cliente de audio_policy de esta sesión. Ver [Clientes de audio_policy](#clientes-de-audio_policy). |
| `hal` | objeto o null | Del registro de logcat (nivel 2/3). Ver abajo. |
| `tono` | objeto | Solo en la prueba con señal: `framesEsperados`, `framesEscritos`, `completo`, `picoEscrito`, `picoEsperado` (21474836 = −40 dBFS en PCM_32), `fundidoMs`, `framesFundido`, `envolventeInicioDbfs`/`envolventeFinalDbfs`, tiempos de cada tramo y `comparacionHal` (`sin_datos`: la ROM no tiene tee sink de AudioFlinger). |
| `veredicto` | texto | Como en las pruebas D. |
| `resultado` | texto | `ok`, `audioserver_reiniciado`, `rechazado` (pruebas DoP: bloqueadas por `TERT_MI2S_RX`, con `motivo` y sin abrir nada), o el `resultado` de la apertura si no abrió. |
| `zip` | objeto | `dumpsys` y `registro`: rutas de los textos crudos en el ZIP. |

`hal` (patrón de logcat en `RegistroHal`; los nombres `es9218_*` son del kernel del G8):

| Campo | Qué es |
|---|---|
| `pedidoAlHal` | `tasa`, `formato`, `canales` y `flags` con que AudioFlinger abrió la salida (`openOutput()`). |
| `errorHal` | Si el HAL rechazó esa apertura (ej. `Unsupported sampling rate 44100 for Incall Music`). |
| `flagsDistintas` | Si AudioFlinger avisó que las flags de la salida no son las pedidas: `pedidas` y `salida`. |
| `usecase` | Usecase del HAL de Qualcomm (ej. `compress-offload-playback2`, `low-latency-playback`). |
| `dac` | `bits` y `tasa` con que se configuró el DAC (`es9218_pcm_hw_params`). `null` si no se reconfiguró. |
| `tiemposMs` | Desde el `set()` de la Sonda: `halInicio`, `essEncendido`, `essHifi`, `essFormato`, `essSinMute`, `halListo`, `sondaCierra`, `halStandby`, `essMute`, `essApagado`. |

## ZIP

```
sonda-LM-G820-20261212-152407.json      el mismo informe
politica/vendor/etc/…                    XML copiados tal cual (archivos[].zip)
capturas/audio_flinger.txt               E (nivel 2/3)
capturas/audio_policy.txt
capturas/audio.txt
hilos/e1/p024.txt                        bloque del hilo de cada prueba (pruebas[].zip)
observacion/e2/m03.txt                   captura cruda de cada muestra de «Observar otra app»
directo/c1/p01-dumpsys.txt               experimento directo: dumpsys con el stream abierto
directo/c1/p01-registro.txt              experimento directo: registro de logcat del HAL y del DAC
```

## Seguridad de las pruebas

- Todo lo que se escribe en un stream son ceros (silencio). No se cambia el volumen.
- Única excepción: la prueba con señal del experimento directo, que pide confirmación en pantalla («Baja el
  volumen y quítate los audífonos de los oídos») antes de sonar. 500 ms de ceros, tono de 1 kHz a −40 dBFS
  durante 2 s con fundido de 500 ms, 500 ms de ceros; solo 44,1 kHz PCM_32. Ese stream vive 4 s como máximo.
- Experimento directo: cada stream vive 3 s como máximo; antes y después de cada prueba se anota el pid de
  audioserver y, si cambia, la corrida se detiene.
- Cada stream se cierra y se libera siempre, aunque la prueba falle.
- La espera previa y los reintentos ocurren sin ningún stream abierto: no cuentan en `abiertoMs`.
- Sin nivel 2/3, cada prueba dura 300 ms como máximo. Con nivel 2/3, hasta que dumpsys termina, con tope de 3 s.
