# Historial reescrito (19 de diciembre de 2026)

El 19 de diciembre de 2026 se reescribió el historial de **todas las ramas** de Nepantla para quitar
datos que no sirven para desarrollar y que no deben estar en un repositorio público:

- `docs/DumpsAudio/` (127 archivos: dumps de `dumpsys`, logcat e informes `.nadreport`/`.txt` de los
  teléfonos de prueba, con el historial de canciones escuchadas).
- `.idea/deploymentTargetSelector.xml` (traía la ruta de la carpeta de usuario de la PC).

Además, **Nepantla Sonda salió de este repositorio**: vive en `AndrewSkarlet/Nepantla-Sonda` (privado),
con su propio `mapa.md`. Sus commits de la rama `sonda/0.1.0` se pasaron allá con identificadores nuevos.

Como cambió el contenido, **cambió el identificador (SHA) de casi todos los commits**. El código de cada
commit es el mismo; solo faltan esos archivos. Este documento dice dónde quedó cada commit viejo.

## Cómo usar esta tabla (para Claude Code)

- Si un documento, un commit o una conversación cita un SHA viejo, búscalo en la columna **Antes** y
  usa el de **Ahora** (en el repositorio que dice **Dónde quedó**).
- Los mensajes de los commits que citaban SHAs viejos ya se actualizaron solos al reescribir.
- **Un clon viejo no sirve tal cual.** No hagas `git pull` ni `merge` sobre él: traería de regreso los
  dumps. Haz un clon nuevo, o en el clon viejo: `git fetch origin` y `git reset --hard origin/<rama>`
  en cada rama (solo si no tiene trabajo sin subir).
- **Trabajo sin subir en un clon viejo** (por ejemplo la rama local `interfaz/1.0.2` de la PC): no lo
  subas ni lo fusiones tal cual. Trasplántalo encima de la rama nueva:
  ```bash
  git fetch origin
  # BASE_VIEJA = el commit viejo de donde salió tu rama; BASE_NUEVA = su "Ahora" en la tabla
  git rebase --onto BASE_NUEVA BASE_VIEJA mi-rama
  git log --all --format=%h -- docs/DumpsAudio   # debe salir vacío antes de hacer push
  ```

## Puntas de rama y etiquetas

| Rama o etiqueta | Antes | Ahora |
|---|---|---|
| `ajustes-de-interfaz` | `089e5e5a11` | `57199679a5` |
| `claude/vigilant-allen-hue1pg` | `f8a52b8226` | `800a08443f` |
| `estabilizacion/0.11.0` | `9caf239ded` | `392b4b8684` |
| `interfaz/1.0.1` | `5e0d4d4240` | `80fbac06c7` |
| `limpieza/separar-sonda` | `9cac0fce91` | Fusionada en `main` |
| `main` | `6f1d1c1f75` | `dd7036ef2f`, y encima la limpieza `21f0b58e2f` |
| `motor/0.12.0` | `8df81c2231` | `aa70641249` |
| `motor/0.13.0` | `bb85baa416` | `3244b2460e` |
| `motor/0.14.0` | `75d18b9591` | `abbda98961` |
| `motor/0.15.0` | `0fbc08df88` | `5a85b1e24a` |
| `motor/0.16.0` | `6f13071146` | `41b45d896a` |
| `sonda/0.1.0` | `af994a4d44` | Pasó a Nepantla-Sonda (`main`) |
| etiqueta `V0.11.0` | `9caf239ded` | `392b4b8684` (la etiqueta en GitHub aún apunta al viejo) |
| etiqueta `V0.12.0` | `8df81c2231` | `aa70641249` (la etiqueta en GitHub aún apunta al viejo) |
| etiqueta `v0.10.0` | `d65ce9d8ac` | `5d6f66bf42` (la etiqueta en GitHub aún apunta al viejo) |
| etiqueta `v0.13.0` | `521cc45dac` | `634c139c13` (la etiqueta en GitHub aún apunta al viejo) |

## Pendiente al reescribir

- Las **etiquetas** `v0.10.0`, `V0.11.0`, `V0.12.0` y `v0.13.0` (y sus releases) siguen apuntando a los
  commits viejos: no se pudieron mover desde aquí. Su commit nuevo está en la tabla de arriba.
- Las ramas `sonda/0.1.0` y `limpieza/separar-sonda` siguen en GitHub y hay que borrarlas a mano.
- GitHub guarda las referencias de los PR #1 a #9 (`refs/pull/N/head`) con los commits viejos; solo el
  soporte de GitHub puede quitarlas.

## Todos los commits

**Antes** = SHA viejo. **Ahora** = SHA nuevo. **Ramas antes** = en qué ramas estaba.
"No pasó" = commits de la Sonda que solo tocaban notas de dispositivos o el CI de este repositorio.

| Antes | Ahora | Dónde quedó | Fecha | Mensaje | Ramas antes |
|---|---|---|---|---|---|
| `9cac0fce91` | `21f0b58e2f` | Nepantla | 2026-12-18 | Limpieza: fuera los dumps de pruebas y datos de la PC; la Sonda pasa a su repositorio | limpieza/separar-sonda |
| `6f13071146` | `41b45d896a` | Nepantla | 2026-12-17 | Revertir «Interfaz: nombre y pistas de los álbumes juntos en la página del artista» | motor/0.16.0 |
| `c6896c87f2` | `b57597cf3d` | Nepantla | 2026-12-17 | Interfaz: nombre y pistas de los álbumes juntos en la página del artista | motor/0.16.0 |
| `1f0256d1d8` | `dbd3c6ff9d` | Nepantla | 2026-12-17 | Nepantla 0.16.0 #4B: el ecualizador de cada pista en la API del motor | motor/0.16.0 |
| `199d5b3e0b` | `b357c0d36b` | Nepantla | 2026-12-17 | Nepantla 0.16.0 #4A: origen de playlist en la cola y su persistencia | motor/0.16.0 |
| `eb29f2fa4b` | `6ce34795eb` | Nepantla | 2026-12-17 | Nepantla 0.16.0 #3: importar y exportar EQ | motor/0.16.0 |
| `f639e8afa5` | `49292d3c23` | Nepantla | 2026-12-17 | Nepantla 0.16.0 #2c: precedencia con álbum | motor/0.16.0 |
| `a7551ff96a` | `c672784df9` | Nepantla | 2026-12-17 | Nepantla 0.16.0 #2b: Curva de respuesta del ecualizador por JNI | motor/0.16.0 |
| `c992a771eb` | `7159bfdfca` | Nepantla | 2026-12-17 | Nepantla 0.16.0 #2: Precedencia del ecualizador global, de playlist y de canción | motor/0.16.0 |
| `6f1d1c1f75` | `dd7036ef2f` | Nepantla | 2026-12-16 | Merge pull request #9 from AndrewSkarlet/motor/0.15.0 | limpieza/separar-sonda, main |
| `202c13b60c` | `c4afbbac36` | Nepantla | 2026-12-17 | Nepantla 0.16.0 #1: Perfiles paramétricos y perfiles con nombre | motor/0.16.0 |
| `0fbc08df88` | `5a85b1e24a` | Nepantla | 2026-12-17 | Nepantla 0.15.0 #6: Modo Avanzado con bits, frecuencia, salida y remuestreador completo | 4 ramas |
| `61659ee384` | `2ec8a8a818` | Nepantla | 2026-12-16 | Nepantla 0.15.0 #5: Modos de salida y pestaña Audio | 4 ramas |
| `4378ee5eae` | `ac6d191a19` | Nepantla | 2026-12-16 | Nepantla 0.15.0 #4.2: Botón «Avanzado» de Ajustes habilitado (temporal) | 4 ramas |
| `76855a3007` | `52eea5c1e2` | Nepantla | 2026-12-16 | Nepantla 0.15.0 #4.1: Respaldo de formato y la siguiente que no llega a tiempo | 4 ramas |
| `967e476502` | `7a635a681b` | Nepantla | 2026-12-16 | Nepantla 0.15.0 #4: Salida float, procesado en 64 bits y niveles de Rubato Sinc | 4 ramas |
| `755161f57b` | `58ecd7ea1e` | Nepantla | 2026-12-16 | Nepantla 0.15.0 #3: Los cambios de remuestreo se aplican al instante en la canción que suena | 4 ramas |
| `fac6042ea2` | `7ccaa99c1f` | Nepantla | 2026-12-16 | Nepantla 0.15.0 #2: El reproductor usa el remuestreador elegido (SoXR, Rubato FFT o Rubato Sinc) | 4 ramas |
| `e43e244c1d` | `122def7e4a` | Nepantla | 2026-12-16 | Nepantla 0.15.0 #1: Estado BUFFERING hacia Media3 y docs/CONTRATO_INTERFAZ.md | 4 ramas |
| `634444aef6` | `de5bd34563` | Nepantla | 2026-12-16 | Merge pull request #8 from AndrewSkarlet/motor/0.14.0 | 4 ramas |
| `75d18b9591` | `abbda98961` | Nepantla | 2026-12-16 | Nepantla 0.14.0: fusión de main (interfaz 1.0.1, A1 a A4) en motor/0.14.0 | 5 ramas |
| `4666f00750` | `4a04119164` | Nepantla | 2026-12-16 | Nepantla 0.14.0 #4b: Receptor del botón de los audífonos | 5 ramas |
| `b853cd6dd3` | `bc579949bd` | Nepantla | 2026-12-16 | Nepantla 0.14.0 #4: Guardar y recuperar la cola y la posición | 5 ramas |
| `10ef623be6` | `e65f4fc002` | Nepantla | 2026-12-16 | Nepantla 0.14.0 #4a: El aleatorio baraja de verdad en Core | 5 ramas |
| `e29c286e28` | `2f9536e957` | Nepantla | 2026-12-16 | Merge pull request #7 from AndrewSkarlet/interfaz/1.0.1 | 5 ramas |
| `5e0d4d4240` | `80fbac06c7` | Nepantla | 2026-12-16 | Nepantla Interfaz 1.0.1 #4: Regex de Letras compiladas una sola vez | 6 ramas |
| `92657e6afe` | `6b50b3543f` | Nepantla | 2026-12-16 | Nepantla Interfaz 1.0.1 #3: el respaldo sin espacios usa textos ya preparados | 6 ramas |
| `ec9f0ae75d` | `a47cf483f2` | Nepantla | 2026-12-16 | Nepantla Interfaz 1.0.1 #2: Artistas y Discografía normalizan una vez por elemento | 6 ramas |
| `04af06778b` | `400f176144` | Nepantla | 2026-12-16 | Nepantla Interfaz 1.0.1 #1: ordenarBiblioteca normaliza una vez por elemento | 6 ramas |
| `c15f562cb3` | `09a42db01c` | Nepantla | 2026-12-16 | Nepantla 0.14.0 #3: Limpieza del motor (auditoría §7.1) | 5 ramas |
| `7696afbbde` | `20e6fd336d` | Nepantla | 2026-12-15 | Nepantla 0.14.0 #2: Documentos y comentarios al día (auditoría §7.2) | 5 ramas |
| `6a7e11ac5a` | `b1ce3b3dd1` | Nepantla | 2026-12-15 | Nepantla 0.14.0 #1: Auditoría del motor (docs/AUDITORIA_MOTOR.md) | 5 ramas |
| `7c6f08aefc` | `a2c39f9f5a` | Nepantla | 2026-12-15 | Merge pull request #6 from AndrewSkarlet/ajustes-de-interfaz | 6 ramas |
| `089e5e5a11` | `57199679a5` | Nepantla | 2026-12-15 | Nepantla 1.2.0 Alpha: motor 0.13.0, interfaz 1.0.0 | 7 ramas |
| `8b7ba88a09` | `0a7ca073c5` | Nepantla | 2026-12-15 | Nepantla Interfaz X #6.1 | 7 ramas |
| `28d2bbb478` | `9300e8ff14` | Nepantla | 2026-12-15 | Nepantla Interfaz X #6 | 7 ramas |
| `833a2ca755` | `54b81c6f01` | Nepantla | 2026-12-15 | Nepantla Interfaz X #5.1 | 7 ramas |
| `f5a75f915e` | `274378a481` | Nepantla | 2026-12-15 | Nepantla Interfaz X #5 | 7 ramas |
| `cc8a71b7a3` | `1abf6e8dc5` | Nepantla | 2026-12-15 | Nepantla Interfaz X #4 | 7 ramas |
| `7ab30b13b0` | `b017d809ed` | Nepantla | 2026-12-15 | Nepantla Interfaz X #3.1 | 7 ramas |
| `59214d47ff` | `3586293ece` | Nepantla | 2026-12-15 | Nepantla Interfaz X #3 | 7 ramas |
| `2d649778e5` | `50b4d154fe` | Nepantla | 2026-12-15 | Nepantla Interfaz X #2.1 | 7 ramas |
| `67af0104a2` | `18852449cf` | Nepantla | 2026-12-15 | Nepantla Interfaz X #2 | 7 ramas |
| `c132eea567` | `521ac9d758` | Nepantla | 2026-12-15 | Nepantla Interfaz X #1.2 | 7 ramas |
| `a81dea2ec2` | `b93b2c0289` | Nepantla | 2026-12-15 | Nepantla Interfaz X #1.1 | 7 ramas |
| `a46a66e39b` | `e78e006485` | Nepantla | 2026-12-15 | Nepantla Interfaz X #1 | 7 ramas |
| `cc413c7486` | `43e8cbae3b` | Nepantla | 2026-12-15 | Biblioteca: la lista de álbumes usa el mismo estilo que la de Canciones | 7 ramas |
| `f49c0a7fe4` | `0360225c51` | Nepantla | 2026-12-15 | Artistas: marca discreta «Sin verificar» para identidades no verificadas | 7 ramas |
| `a0c3ddfaec` | `7b1d0913b8` | Nepantla | 2026-12-15 | Artistas: créditos resueltos por evidencia, colaboraciones unificadas y evidencia de MusicBrainz | 7 ramas |
| `c71696d4f9` | `d9df7986c6` | Nepantla | 2026-12-15 | Biblioteca: zoom de cuadrícula en un paso por gesto y barra A–Z que se separa de la orilla | 7 ramas |
| `dee259b0ca` | `9606872517` | Nepantla | 2026-12-15 | Biblioteca: encabezado con filtro, zoom de cuadrícula, contenido centrado y animaciones | 7 ramas |
| `a7181e65d9` | `ab3dafaf53` | Nepantla | 2026-12-15 | Biblioteca: lógica de orden y filtros avanzados, con pruebas | 7 ramas |
| `d9f00846c3` | `51ef03785f` | Nepantla | 2026-12-15 | Ajustes → Biblioteca → Artistas y datos de MusicBrainz en la página del artista | 7 ramas |
| `1ae1280e3c` | `c27675e344` | Nepantla | 2026-12-15 | MusicBrainz opcional: cliente, resolutor, límite de ritmo, caché y cola de enriquecimiento | 7 ramas |
| `3cc82fa7fc` | `b5b308039e` | Nepantla | 2026-12-15 | Biblioteca: lista de artistas única y nueva página del artista | 7 ramas |
| `32dd8ed942` | `0226c7e5ab` | Nepantla | 2026-12-15 | Artistas: modelo con identidad normalizada, Album Artist, invitados, discografía e imágenes | 7 ramas |
| `fc3d2d0568` | `82d11c4543` | Nepantla | 2026-12-15 | Búsqueda: la portada de la lista sigue su imagen y su orden; la búsqueda pasa por el coordinador | 7 ramas |
| `8380b7b3fd` | `e813be9566` | Nepantla | 2026-12-15 | Búsqueda: coordinador de proveedores (consultas simultáneas, parciales y ranking global) | 7 ramas |
| `95ea1caf69` | `189310f9c3` | Nepantla | 2026-12-15 | Biblioteca: la búsqueda usa el proveedor local (difusa, por álbum y con sección Listas) | 7 ramas |
| `6cca648f0b` | `8488b80337` | Nepantla | 2026-12-15 | Búsqueda: motor local con normalización, coincidencia difusa y contrato de proveedores | 7 ramas |
| `b839ebc3c8` | `a2d7127104` | Nepantla | 2026-12-15 | Listas: orden manual y automático, portada por orden, panel de selección y orientación de fotos | 7 ramas |
| `6bfc689a85` | `0fe618f645` | Nepantla | 2026-12-15 | Ajustes en la Interfaz #2 | 7 ramas |
| `f03cc5b95c` | `5a485a27b9` | Nepantla | 2026-12-14 | Ajustes de interfaz | 7 ramas |
| `ee64feb887` | `323715c022` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.12: Pendientes: la latencia de la salida pasa a segunda prioridad | 7 ramas |
| `521cc45dac` | `634c139c13` | Nepantla | 2026-12-14 | Merge pull request #5 from AndrewSkarlet/motor/0.13.0 | 7 ramas |
| `bb85baa416` | `3244b2460e` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.11: Pendientes: latencia de la salida y Rubato en AAudio | 8 ramas |
| `f8a52b8226` | `800a08443f` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.10: Pendientes para la 0.14.0 | 9 ramas |
| `ae61f14042` | `d809da9f75` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.9: App 0.0.2 Alpha y comentario del ducking al día | 9 ramas |
| `2735a33f28` | `1915974bdc` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.8: Nepantla Core 0.7.0 | 9 ramas |
| `54eb47f2d0` | `e60e30df27` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.7: Pendiente: la app pedirá bits_16 con el perfil de la Sonda | 9 ramas |
| `314543ad74` | `4c76c0db25` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.6: Documentación del punto D | 9 ramas |
| `fdc22065cc` | `3a3d6f6c9c` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.5: Ajustes y detector sin salida directa: la app siempre pide el mezclador | 9 ramas |
| `f60442a2cc` | `274a9a2840` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.4: Core sale siempre por el mezclador (fuera la ruta directa) | 9 ramas |
| `525b23a349` | `19d20519be` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.3: La app sigue a Core sin modo exclusivo y deja las notas que ya mide la Sonda | 9 ramas |
| `3fbe15838f` | `e3bf357636` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.2: Core sin experimento de salida, sin modo exclusivo y sin notas que ya mide la Sonda | 9 ramas |
| `a1a065daf3` | `cd8774e764` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #4.1: Fuera del Laboratorio la pestaña «Salida directa» y el modo exclusivo | 9 ramas |
| `36121c6d14` | `31f5969100` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.11: Origen, licencia y mantenimiento del lector AAC de Symphonia | 9 ramas |
| `f94edc8ea7` | `41e66f4b15` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.10: El acceso directo «Ecualizador» de inicio abre la pantalla temporal del EQ | 9 ramas |
| `1460cb5f44` | `f5efb48da1` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.9: La opción «Ecualizador» del reproductor abre la pantalla temporal del EQ | 9 ramas |
| `a208fc60af` | `24bd84b4bc` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.8: La app recuerda el preamp adaptativo por canción y perfil | 9 ramas |
| `049e79b79e` | `96dbaab5fd` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.7: Core arranca cada pista con el preamp adaptativo recordado | 9 ramas |
| `7e68aed494` | `68cbf17ad1` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.6: Fuera media3-exoplayer: Nepantla Core es el único motor | 9 ramas |
| `ebbc31c23a` | `ef32f32108` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.3b: El inicio de la grabación ya no nombra el motor elegido | 9 ramas |
| `110ff7bd14` | `a6d5ab82b6` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.6a: El CI compila la APK rapida y revisa lo que quita R8 | 9 ramas |
| `d0fe2db173` | `982cb517c4` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.5: Portadas de la notificación sin media3-datasource | 9 ramas |
| `30a67b8817` | `7862c09eb8` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.4: El diagnóstico deja la parte de ExoPlayer (esquema 6) | 9 ramas |
| `7010b4e35d` | `c7e8e0d1a8` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.3: Nepantla Core es el único motor (sin respaldo ni selector) | 9 ramas |
| `b1f374e80a` | `a96e1767e8` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.2: «Velocidad y tono» visible pero deshabilitada (Próximamente) | 9 ramas |
| `b51c34289c` | `a012f3ef13` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.1: Core rechaza HE-AAC en lugar de reproducirlo a medias | 9 ramas |
| `7b8504963d` | `7ecdfdb8b1` | Nepantla | 2026-12-14 | Nepantla 0.13.0 #3.0: Inventario de ExoPlayer al día, plan de retiro y propuesta de modos de salida | 9 ramas |
| `af994a4d44` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #47: moto-edge-60-fusion.md: Poweramp con USB Exclusive y descriptores USB del adaptador | sonda/0.1.0 |
| `6780e5618d` | `64d09f4115` | Nepantla-Sonda | 2026-12-13 | Nepantla Sonda 0.1.0 #46: Descriptores USB con UsbManager (solo lectura, sin abrir el dispositivo) | sonda/0.1.0 |
| `e73eedeabb` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #45: moto-edge-60-fusion.md: Poweramp Hi-Res a 96 kHz por el adaptador | sonda/0.1.0 |
| `cf33fc52f2` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #44: moto-edge-60-fusion.md: Poweramp por el adaptador USB-C | sonda/0.1.0 |
| `21644aaeab` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #43: moto-edge-60-fusion.md: adaptador USB-C (KT USB Audio) | sonda/0.1.0 |
| `5008f2e3d5` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #42: moto-edge-60-fusion.md: Poweramp por el altavoz | sonda/0.1.0 |
| `ed4a9c72da` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #41: lg-g8.md: EXCLUSIVE y LOW_LATENCY en duda (la Sonda pedía sesión) | sonda/0.1.0 |
| `22e97792b0` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #40: moto-edge-60-fusion.md: mapeo y altavoz | sonda/0.1.0 |
| `f88b579eb2` | `7c4f706d24` | Nepantla-Sonda | 2026-12-13 | Nepantla Sonda 0.1.0 #39: AAudio LOW_LATENCY sin sesión, para que pueda abrir MMAP | sonda/0.1.0 |
| `3b8bfb9baa` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #38: lg-g8.md: «Pendiente para DAP OS» con los dos parches al HAL y el XI de 45,1584 MHz | sonda/0.1.0 |
| `23794e69a2` | `2f25a59af0` | Nepantla-Sonda | 2026-12-13 | Nepantla Sonda 0.1.0 #37: La Sonda rechaza DoP por TERT_MI2S_RX | sonda/0.1.0 |
| `0e5a5d9d3a` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #36: Docs con la hoja de datos del ES9218P: DoP por TERT_MI2S_RX descartado y la ruta TDM | sonda/0.1.0 |
| `b6876c1caa` | `39d264ad98` | Nepantla-Sonda | 2026-12-13 | Nepantla Sonda 0.1.0 #35: Registros del ES9218P según la hoja de datos (tasa medida, enganche, DOP_VALID) | sonda/0.1.0 |
| `32aeaf7ad9` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #34: experimento-dop-g8.md: reloj de TERT_MI2S y la prueba DoP en dos etapas | sonda/0.1.0 |
| `3e0492534f` | `8cf3c53182` | Nepantla-Sonda | 2026-12-13 | Nepantla Sonda 0.1.0 #33: Prueba DoP64 en el experimento directo (sin ejecutar) | sonda/0.1.0 |
| `677bbfb5b8` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #32: Diseño del experimento DoP al ES9218P (sin ejecutar) | sonda/0.1.0 |
| `52208964cf` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #31b: Nota del parche: el kernel acepta TERT_MI2S_RX a 44,1 kHz | sonda/0.1.0 |
| `f276990162` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #31: Parche propuesto al HAL: backend TERT_MI2S_RX para el Quad DAC (sin compilar) | sonda/0.1.0 |
| `88d98e2487` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-13 | Nepantla Sonda 0.1.0 #30: lg-g8.md: interfaz del ES9218, prueba A y TERT_MI2S_RX Format | sonda/0.1.0 |
| `56298b78d2` | `87fed23829` | Nepantla-Sonda | 2026-12-13 | Nepantla Sonda 0.1.0 #29b: El DPLL del ES9218P no da la tasa | sonda/0.1.0 |
| `64ada33e5e` | `c07a123769` | Nepantla-Sonda | 2026-12-13 | Nepantla Sonda 0.1.0 #29: Registros del ES9218P en cada prueba (nivel 3, solo lectura) | sonda/0.1.0 |
| `91c3f879dc` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-12 | Nepantla Sonda 0.1.0 #28: lg-g8.md: hifi_audio no es la causa del 16 bits / 48 kHz | sonda/0.1.0 |
| `8d7ae3d9c5` | `592dd1b5d1` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #27: Controles por API pública y lista corta en el experimento directo | sonda/0.1.0 |
| `65c30156c0` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-12 | Nepantla Sonda 0.1.0 #26: lg-g8.md con el experimento directo, el formato del DAC y los tiempos del ESS | sonda/0.1.0 |
| `9b0cb4df34` | `ded8b95bcb` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #25: Experimento directo en el informe, la pantalla y Formato.md | sonda/0.1.0 |
| `2977ec9042` | `e1d075498c` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #24e: Tono con fundido y ceros configurables, envolvente medida y escucha de solo ceros | sonda/0.1.0 |
| `190e1da9d3` | `8a9f0aebf7` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #24d: Prueba con señal en la vía directa: tono de 1 kHz a −40 dBFS con confirmación | sonda/0.1.0 |
| `2eb3b0cc57` | `fc4a4da6e0` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #24c: Tope de 2 s por captura en el experimento directo | sonda/0.1.0 |
| `5411f1702d` | `42fe7faca9` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #24b: El experimento espera a que el hilo salga de standby y anota sus frames escritos | sonda/0.1.0 |
| `c894315c6d` | `8da1bc2331` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #24: Experimento con android::AudioTrack nativo y AUDIO_OUTPUT_FLAG_DIRECT (API 34) | sonda/0.1.0 |
| `cf3f0eb257` | `beaecc1d83` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #23: Proceso aislado y lector de símbolos para el experimento con AudioTrack nativo | sonda/0.1.0 |
| `41bdcb56e7` | `cd9879962c` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #22b: Observación con tope de 2 s por captura y corte a los 20 s de reloj | sonda/0.1.0 |
| `df566033cc` | `52134b64b1` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #22: Clientes de audio_policy: flags y atributos pedidos | sonda/0.1.0 |
| `91a6c5708c` | `bcaeeef1d0` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #21: Pruebas de control con API pública a 96 kHz | sonda/0.1.0 |
| `20026abf19` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-12 | Nepantla Sonda 0.1.0 #20: lg-g8.md: direct_pcm a la tasa del archivo pidiendo DIRECT | sonda/0.1.0 |
| `9029e2fcff` | `052e710f06` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #19: Modo «Observar otra app» (nivel 2 o 3, solo lectura) | sonda/0.1.0 |
| `96d6230a77` | `7853db5502` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #18: soporteDirecto anota las consultas que Android no deja hacer | sonda/0.1.0 |
| `ab48e194c1` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-12 | Nepantla Sonda 0.1.0 #17: Conclusiones del LG G8 en docs/Dispositivos/lg-g8.md | sonda/0.1.0 |
| `91588dc11f` | `054b800f2f` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #16: Nombre correcto de Es9218 AUX_HARMONIC RIGHT | sonda/0.1.0 |
| `e29f68a103` | `0202178eac` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #15: Propiedades por escenario y estado del Quad DAC (ESS) con tinymix | sonda/0.1.0 |
| `afe3355b31` | `1116927c86` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #14: Espera a que Android suelte la salida directa entre pruebas | sonda/0.1.0 |
| `bd1a862d3c` | `e90f96b946` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #13: Forzar el nivel de acceso (1, 2 o 3) desde Inicio | sonda/0.1.0 |
| `d246a2fe83` | `4279153b0f` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #12: Sección de mixPorts clave: dop, hifi_playback y direct_pcm | sonda/0.1.0 |
| `581a412b05` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-12 | Nepantla Sonda 0.1.0 #11: CI compila :sonda y nombra su APK | sonda/0.1.0 |
| `4464abb6f3` | `ab8db20ed9` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #10: Formato del informe en docs/Sonda/Formato.md | sonda/0.1.0 |
| `62eb262dd6` | `5aab828357` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #9: Informe JSON y ZIP en Descargas, con botón de compartir | sonda/0.1.0 |
| `35ca4c80af` | `6ffd07ea73` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #8: Escenarios, modos y resumen en pantalla | sonda/0.1.0 |
| `dd005254c7` | `a69068cf90` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #7: Extractor de hilos de dumpsys y captura completa (E) | sonda/0.1.0 |
| `3c7d5e514b` | `b3642cce91` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #6: Pruebas AAudio y AudioTrack | sonda/0.1.0 |
| `9eb5083ec6` | `f95df17f81` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #5: Mapeo C: dispositivos de salida y capacidades por API | sonda/0.1.0 |
| `2bd7854448` | `8233a347ca` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #4: Mapeo A y B: sistema, getprop y política del fabricante | sonda/0.1.0 |
| `44b6275def` | `9e9e82c99c` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #3: Niveles de acceso: Shizuku (UserService) y root | sonda/0.1.0 |
| `a926fb5821` | `9d5367ce29` | Nepantla-Sonda | 2026-12-12 | Nepantla Sonda 0.1.0 #2: Módulo :sonda con firma, Compose y pantalla de inicio | sonda/0.1.0 |
| `67a29412bc` | — | No pasó (notas del G8/Motorola o CI) | 2026-12-12 | Nepantla Sonda 0.1.0 #1: Base de CI por ramas (cherry-pick de 0.13.0 #1.5) | sonda/0.1.0 |
| `4b2138c893` | `576547a2e2` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.16b: Prueba del preamp adaptativo con la línea en su lugar | 9 ramas |
| `5a4ddadf9c` | `ec40a02320` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.16: El informe y la pantalla de prueba muestran el preamp adaptativo | 9 ramas |
| `c33a1b3330` | `75b113fe44` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.15: Con el ecualizador, 16 bits ya no es «exacto»: dither y texto correctos | 9 ramas |
| `88ca080e40` | `10cbbbd9e7` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.14: Preamp adaptativo del ecualizador para masters recortados | 9 ramas |
| `dd21d52366` | `7a3c126812` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.13: Pantalla temporal del ecualizador en el Laboratorio | 9 ramas |
| `d4871c9124` | `b0770c2fd4` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.12: El informe de diagnóstico muestra el ecualizador (esquema 4) | 9 ramas |
| `a4b53c8f4c` | `c8939176f3` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.11: El informe del motor muestra el ecualizador | 9 ramas |
| `f170df6b5c` | `4f5a6ae376` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.10: Pruebas de cambios de perfil seguidos y del preamp automático | 9 ramas |
| `a896190ef9` | `5c4f3e6fbc` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.9: El cierre cuenta el adelanto del decodificador que se tira | 9 ramas |
| `5d5c7701ac` | `0d586539e1` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.8: Pruebas del búfer adaptable sin depender de la velocidad de la PC | 9 ramas |
| `ad2ccde524` | `daec3cf92e` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.7: Perfiles de prueba del ecualizador en el Laboratorio | 9 ramas |
| `a7687e5870` | `1804609321` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.6: El limitador entra y sale con el ecualizador a mitad de pista | 9 ramas |
| `9f25b534a2` | `40893a3e9a` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.5: Búfer adaptable con la pantalla del ecualizador abierta | 9 ramas |
| `9925095ab4` | `6491afb601` | Nepantla | 2026-12-12 | Merge branch 'claude/vigilant-allen-hue1pg' of https://github.com/AndrewSkarlet/Nepantla into motor/0.13.0 | 9 ramas |
| `3c11e06775` | `b07d571589` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.4: La app guarda el perfil del ecualizador y se lo manda a Core | 9 ramas |
| `5e52c197b9` | `3451c7a9f3` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.3: JNI del ecualizador y documentación del perfil v1 | 9 ramas |
| `16de3e1732` | `3a162e5f9e` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.2: El ecualizador entra en la cadena de Core | 9 ramas |
| `b83c864591` | `8eeaa2ced3` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #2.1: Ecualizador v1 en Core: filtros, perfil y procesamiento | 9 ramas |
| `1dd7840ee5` | `d17bc66a31` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #1.5: CI compila las ramas de trabajo y nombra las APK por rama | 9 ramas |
| `f4482adf01` | `2b9f1b5eed` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #1.4: Core respeta el resultado del foco y lo abandona cuando toca | 9 ramas |
| `66ee0e821c` | `9b5adf0472` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #1.3b: Diálogo «Motor no disponible» y línea de estado en Ajustes | 9 ramas |
| `9492b9a3c0` | `9d9ac9e807` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #1.3a: Core sin la librería nativa no se cuelga (detrás de RESPALDO_EXOPLAYER) | 9 ramas |
| `321958aa61` | `3bb6ac0c8a` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #1.2: Wake lock de Core mientras suena | 9 ramas |
| `b18a99d960` | `9f938ab5cf` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #1.1: Core reanuda al volver el foco solo si la pausa fue del foco | 9 ramas |
| `1f0354032c` | `78bcc3c486` | Nepantla | 2026-12-12 | Nepantla 0.13.0 #0: Inventario de ExoPlayer y Media3 | 9 ramas |
| `44b94f57de` | `0b274858f8` | Nepantla | 2026-12-11 | Merge pull request #4 from AndrewSkarlet/motor/0.12.0 | 10 ramas |
| `8df81c2231` | `aa70641249` | Nepantla | 2026-12-12 | Nepantla 0.12.0 #7.29b: Comentario del flujo de CI al día | 11 ramas |
| `a55649fcaa` | `f7939e66ca` | Nepantla | 2026-12-12 | Nepantla 0.12.0 #7.29: CI también en los pull requests hacia main | 11 ramas |
| `cba1d5c8ea` | `60fd6a9c77` | Nepantla | 2026-12-12 | Nepantla 0.12.0 #7.28: Todos los dumps de las pruebas, por versión | 11 ramas |
| `1aedf90f36` | `38145f346a` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.27: Reconexión: solo un microcorte sigue sonando | 11 ramas |
| `70a1ca34c6` | `a017851167` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.26: Reconexión del mismo dispositivo y aviso de altavoz | 11 ramas |
| `73e46d19bf` | `b49903712f` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.25: El flujo se reutiliza solo en el mismo dispositivo, en los dos perfiles | 11 ramas |
| `3fe1735dfd` | `db2c39fe16` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.24: Documentación de las correcciones de la #7.20 | 11 ramas |
| `217c6bed16` | `ce57aa8cd7` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.23: Documentación del parche de libsoxr | 11 ramas |
| `c52dc06f21` | `6554a0fd84` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.22: Perfil Eficiente a 16 bits con dither TPDF y etiqueta correcta | 11 ramas |
| `1a22269cad` | `a041ba166f` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.21: El sondeo del motor sale del hilo principal | 11 ramas |
| `4b670c35bc` | `7f8ef2bf46` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.20: Documentación de las revisiones del motor | 11 ramas |
| `5893115834` | `2b86c191b9` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.19: Callback de 32 bits sin tramo intermedio y ReplayGain con margen en una pasada | 11 ramas |
| `e3516e3a7e` | `53133f9536` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.18: Análisis de sonoridad que se puede cancelar y cede ante DSD y APE | 11 ramas |
| `de88e457de` | `2280077cbf` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.17: Menos despertares y sondeo más liviano cuando no se graba | 11 ramas |
| `1c449c1524` | `17a5cdfb15` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.16: Perfil de salida «Eficiente» | 11 ramas |
| `41b9853cfd` | `1428353cae` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.15: ReplayGain de APE y WavPack sin extensión | 11 ramas |
| `01cbb92c46` | `e46ab7f20e` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.14: Descriptores que no se fugan y vigilante que duerme sin sesión | 11 ramas |
| `88b2802549` | `586ad5309c` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.13: Frontera continua entre pistas con el mismo remuestreo | 11 ramas |
| `863f66f892` | `b579adacf2` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.12: libsoxr con candados de verdad para varios hilos | 11 ramas |
| `3c61e400de` | `032f2d6191` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.11: El vigilante no cuenta la espera de la pista siguiente | 11 ramas |
| `bf93d7000a` | `0c2ed47b02` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.10: Documentación del bloque 7 | 11 ramas |
| `d946fc0209` | `2d144fd733` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.9: Limitador con camino rápido en reposo y limpieza del motor | 11 ramas |
| `dc639e456c` | `66d7e8f37e` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.8: Portadas de los formatos nuevos y portada de la carpeta | 11 ramas |
| `6776e82b40` | `ac977578f0` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.7: La desviación del remuestreo se cuenta por pista | 11 ramas |
| `794fcb0d57` | `1f8cb3e00b` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.6: El informe exportado lleva el título de la canción | 11 ramas |
| `107c28a750` | `8708959e70` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.5: SoXR «alta» por defecto en la ruta directa; «muy alta» como opción | 11 ramas |
| `76ca48fdcf` | `3e3445e242` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.4: DSD con un hilo por canal y NEON (FMLA) en las etapas B y C | 11 ramas |
| `e81850b650` | `141132e266` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.3: Cambiar de pista sin trabajo pesado en el hilo principal | 11 ramas |
| `57f27ad3f9` | `81579d65b0` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.2: La pista siguiente llega con su primer tramo decodificado y remuestreado | 11 ramas |
| `aeba544f2b` | `82325dcd53` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #7.1: Búsqueda con fundidos, búfer relleno y su tiempo en el diagnóstico | 11 ramas |
| `ad3cc90caa` | `673f97629e` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.14: Documentación del bloque 6 | 11 ramas |
| `3d5b61c630` | `f9c7574652` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.13: Requisitos de la compilación local y error claro si falta algo | 11 ramas |
| `fb5a8ce9d7` | `7ccb3069e5` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.12: Nivel RMS de la salida en el diagnóstico | 11 ramas |
| `317b5c3dd8` | `a1d8bfa105` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.11: DECODIFICADOR_CREADO dice quién decodifica de verdad | 11 ramas |
| `51eca411e9` | `56c57bfb46` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.10: El informe exportado incluye el nombre de la canción | 11 ramas |
| `13aa0d2706` | `90a92e707c` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.9: Aviso de formato no compatible (E-AC-3 ya no se salta en silencio) | 11 ramas |
| `4883af7cdd` | `3cfc9565d3` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.6: Carpetas de la biblioteca: «Solo estas carpetas» | 11 ramas |
| `3e1777390f` | `29339fa21b` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.7: «Recién agregados» en la biblioteca | 11 ramas |
| `3e8e08d584` | `d8ec661bf7` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.3: DSD por etapas con tablas que caben en caché (DSD256 2.7× más rápido) | 11 ramas |
| `248a17ef17` | `ceb9d5bbe0` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.4: Limitador solo cerca del techo; cuenta solo cambios reales | 11 ramas |
| `5438a8d1b6` | `78976e33aa` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.2: Vigilancia de sesiones atoradas y cierre limpio | 11 ramas |
| `5679a27995` | `32c28d843f` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.1b: Búsquedas con el decodificador de adelanto: la sesión las toma | 11 ramas |
| `afa877ac62` | `10fd758f75` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #6.1: Paquetes enormes sin cortes: trozos acotados y decodificación con adelanto | 11 ramas |
| `6abf16f9d8` | `9e29f50f74` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5b.4: Laboratorio › Abrir archivo (SAF) para probar cualquier formato | 11 ramas |
| `77124bf02d` | `ee91741cb9` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5b.3: Biblioteca propia: carpetas de música además de MediaStore | 11 ramas |
| `39fd58a877` | `5f6d77f23d` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5b.2: Lector de metadatos y portadas en Core | 11 ramas |
| `ab52e69dc4` | `32ec3c6189` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5b.1: Uso según Android en el diagnóstico; G8 y USAGE_GAME documentado | 11 ramas |
| `c572e5c5b2` | `98e5355b05` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5a.5: ReplayGain de APE, WavPack, DSF, DFF y Opus; Core 0.6.0 | 11 ramas |
| `ec206f1f4d` | `ddc18fb5f7` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5a.4: Downmix multicanal ITU-R BS.775 a estéreo en f64 | 11 ramas |
| `7f62b478d5` | `ed1f314547` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5a.3: DSD (DSF y DFF) a PCM en Core con filtro de diezmado | 11 ramas |
| `6c99ea1e93` | `5d5e49931f` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5a.2: APE (ape-decoder) y WavPack (libwavpack) en Core | 11 ramas |
| `bd6ebd4817` | `d7e42685f3` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #5a.1: Opus con libopus; Vorbis, ALAC y AIFF verificados; formatos de la biblioteca | 11 ramas |
| `3ca07d0ff4` | `a09662fff9` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #4.11: Privacidad del nombre del dispositivo al exportar | 11 ramas |
| `ea3546f17e` | `ea03ec2798` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #4.10: El backend se llama «AAudio nativo» | 11 ramas |
| `f2bbf35656` | `946db98bf8` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #4.9: Margen ajustable antes de remuestrear y limitador suave de pico real | 11 ramas |
| `96719e6e6c` | `69c66d0a65` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #4.8: Reutilizar el flujo de salida abierto entre canciones | 11 ramas |
| `c1eaf90527` | `42cbe95135` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #4.7b: Sondeo del mezclador sin baja latencia (uso MEDIA en el G8) | 11 ramas |
| `702b69c16e` | `2d75c95115` | Nepantla | 2026-12-11 | Nepantla 0.12.0 #4.7: Sondeo del mezclador solo al cambiar de dispositivo | 11 ramas |
| `d1184a4ee1` | `a06542d874` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #4.6: Nombre del dispositivo en todas las etiquetas de salida | 11 ramas |
| `2962250018` | `43623d003e` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #4.5: Nombre del dispositivo de salida en la píldora, Ajustes y el Laboratorio | 11 ramas |
| `4d731ea006` | `667aabb7ee` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #4.4: ReplayGain en la app, Ajustes, Laboratorio e informe | 11 ramas |
| `43c1cc2be6` | `7181d60c9a` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #4.3: Análisis de sonoridad EBU R128 en Core para archivos sin etiquetas | 11 ramas |
| `ab421acd0a` | `aad429f10b` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #4.2: ReplayGain aplicado en Core (f64, antes del margen y del remuestreo) | 11 ramas |
| `906ad4c3b3` | `5d76cf5fbd` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #4.1: Lectura de etiquetas ReplayGain y regla de ganancia en Core | 11 ramas |
| `4a10c9b169` | `0997cb62f7` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #3.6: Muestras saturadas y pico antes de 32 bits en el Laboratorio y el informe | 11 ramas |
| `fe9f13d93e` | `4f78789d36` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #3.5: Margen de −1 dB antes de remuestrear y detección en segundo plano | 11 ramas |
| `3da42bbd72` | `718bea4e63` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #3.4: Core 0.5.0 y documentación del bloque 3 | 11 ramas |
| `94674e2252` | `f0b78ac555` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #3.3: El reproductor usa el detector para elegir la ruta de salida | 11 ramas |
| `a46ced454c` | `8b34bf7407` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #3.2: Plan de salida en Core (ruta directa o mezclador) | 11 ramas |
| `dcb173620b` | `5279f61c53` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #3.1: Procesamiento interno en f64 y salida en entero de 32 bits | 11 ramas |
| `e2d243cde8` | `684b6cc974` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #3.0: Uso MEDIA / MUSIC en todos los flujos AAudio de Core | 11 ramas |
| `7722ab1aaa` | `77c2073de5` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #2c: Un solo flujo en la barra del Laboratorio y ruta directa solo con cable o USB | 11 ramas |
| `4c44781e18` | `56269755f4` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #2b: Bitácora de aperturas y espera a que Android libere la salida directa | 11 ramas |
| `73e2b88f86` | `c5931f666a` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #2: Detector de salida en el Laboratorio (perfiles directos y salida óptima) | 11 ramas |
| `f460cc3218` | `385044e133` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #1b: Laboratorio a 352.8/384 kHz, contenido UNKNOWN y consultas de salida con caché | 11 ramas |
| `76ee48fccc` | `056cb07baf` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #1: Experimento de salida directa (corrige la compilación de Kotlin) | 11 ramas |
| `bbd79b7da0` | `bc0a771dbe` | Nepantla | 2026-12-10 | Nepantla 0.12.0 #1: Experimento de salida directa en el Laboratorio (AAudio I32 y AudioTrack 32 bits) | 11 ramas |
| `9dc994d1de` | — | Eliminado (solo traía dumps) | 2026-12-10 | docs: dumps de audio G8 y Motorola | 11 ramas |
| `a6c8ea7b3f` | `30e4b62877` | Nepantla | 2026-12-09 | Integra Nepantla 0.11.0 + Core 0.4.2 (#3) | 11 ramas |
| `9caf239ded` | `392b4b8684` | Nepantla | 2026-12-10 | Nepantla 0.11.0 #17: Core en pausa: esperas con condición y salida en reposo (motor 0.4.2) | 12 ramas |
| `5fa73ea712` | `639888da3c` | Nepantla | 2026-12-10 | Nepantla 0.11.0 #16: Servicio sin sondeo en pausa y cargas de portadas canceladas al liberar | 12 ramas |
| `17843ba151` | `5e4c1ca6a9` | Nepantla | 2026-12-10 | Nepantla 0.11.0 #15: Limpieza de código sin uso y modo de color único | 12 ramas |
| `30ef34bcbc` | `9a0888a5e6` | Nepantla | 2026-12-10 | Nepantla 0.11.0 #14: Portadas en RAM visibles desde el primer fotograma (M4b) | 12 ramas |
| `9f9b0c0e82` | `2749d270c1` | Nepantla | 2026-12-10 | Nepantla 0.11.0 #13: Portadas de Reproducción rápida a 256 px (M4) | 12 ramas |
| `df4f09d382` | `5faf1c15b8` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #12: Preparación M1, se fija la entrada cromática (sin cambios de color) | 12 ramas |
| `f750736caa` | `c4a4e5bd56` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #11: favoritos y listas en bloque con una sola escritura (A4) | 12 ramas |
| `80dd5fe3cb` | `9043799700` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #10: E/S de informes y del Laboratorio fuera del hilo principal (A2) | 12 ramas |
| `3e216550e5` | `c41b1ba3d2` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #9: Sondeos de pantalla solo con la app a la vista (A1) | 12 ramas |
| `aa7fcd2498` | `643be9e5b5` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #8: Bajar el reproductor ya no lo recompone en cada cuadro (C2) | 12 ramas |
| `e8faba16f2` | `87769fa96b` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #7: El encabezado de Biblioteca ya no recompone las listas al plegarse (C1) | 12 ramas |
| `47a9df33c0` | `efa8adb219` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #6: Instrumentación de portadas solo en depuración (P0) | 12 ramas |
| `7094ddb833` | `a074e58bdf` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #5b: Menos trabajo repetido en composición (C5) | 12 ramas |
| `343da84c36` | `dab59bdb42` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #5a: Búsqueda de la biblioteca fuera del hilo principal (C5) | 12 ramas |
| `58a4fccec7` | `81f5a7b82a` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #4: Claves estables en la fila de reproducción (C4) | 12 ramas |
| `247c0e4ed5` | `b5d34f7acd` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #3: La insignia de calidad gira solo con música (B5) | 12 ramas |
| `ac80acbf18` | `c85f14be82` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #2c: Atrás e íconos solo desde la pestaña activa (B3) | 12 ramas |
| `2a28594890` | `97fa78b03f` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #2b: Pestañas sin HorizontalPager (B3) | 12 ramas |
| `9cf6888cd1` | `9a72f7b36d` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #2a: Contenedor de pestañas con estado guardado (B3) | 12 ramas |
| `8e68749a3f` | `a114708072` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #1b: Una línea de logcat por lectura de la biblioteca | 12 ramas |
| `5ee9a53dc7` | `360bf94c17` | Nepantla | 2026-12-09 | Nepantla 0.11.0 #1: Biblioteca en segundo plano y repositorio único | 12 ramas |
| `d65ce9d8ac` | `5d6f66bf42` | Nepantla | 2026-12-08 | Integra Nepantla Interfaz 0.10.0 + Core 0.4.1 (#2) | 12 ramas |
| `bb331061b7` | `85080fc024` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #10: Reproductor completo sin transparencia al abrir y cerrar | 12 ramas |
| `16110d1e2d` | `bec649e24d` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #9: Pestañas sin deslizar, «E» junto al tiempo, ficha de artista y búsqueda | 12 ramas |
| `cbf7df58b9` | `1535ecd61d` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #8: Rebote inferior del reproductor sin ver la pantalla de atrás | 12 ramas |
| `8754faad87` | `3331254b55` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #7: Acomodo predeterminado y Artistas en lista por letra | 12 ramas |
| `93b8276aad` | `b31de31cfc` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #6: Corazón del doble toque con sombra en su silueta | 12 ramas |
| `5c4447a046` | `7032d9013a` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #5b: Indicador de actualización ligero (prueba) | 12 ramas |
| `45b39f8e57` | `7ea1aa700c` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #5: Actualizar la biblioteca arrastrando hacia abajo | 12 ramas |
| `92161411b4` | `e9e4f1ad74` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #4: Artistas, búsqueda unificada y ficha de artista | 12 ramas |
| `25bf0d0ca1` | `c718644bc8` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #3: Calidad «Mixta» en álbumes e indicador E | 12 ramas |
| `ebcb22bcea` | `978cfc03ed` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #2: Notificación y favoritos con doble toque | 12 ramas |
| `b325a76d6f` | `670b9b07bd` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #1: Corrección de compilación (GrupoAlbum) | 12 ramas |
| `b8472166d8` | `74ba7b0008` | Nepantla | 2026-12-08 | Nepantla Interfaz 0.10.0 #1: Barra de tiempo y portada continua por álbum | 12 ramas |
| `ebb4b8b7fc` | `649130d144` | Nepantla | 2026-12-08 | Nepantla Motor 0.4.1 #2: Advertencia de contenido explícito con Symphonia | 12 ramas |
| `c637a61261` | `d1b9a9a7a2` | Nepantla | 2026-12-08 | Nepantla Motor 0.4.1 #1: Búsqueda con el búfer lleno (también en pausa) | 12 ramas |
| `2e88e4995d` | `3c1be9003e` | Nepantla | 2026-12-07 | Nepantla Motor 0.4.0 #7: Gapless, origen de eventos y clasificación de errores | 12 ramas |
| `56e5c4065b` | `a0ebdfbe7a` | Nepantla | 2026-12-07 | Nepantla Interfaz 0.9.0 #3: Nepantla Core por defecto, diagnóstico de reproducción y portada en notificación | 12 ramas |
| `be33e65d49` | `e950d22024` | Nepantla | 2026-12-07 | Nepantla Motor 0.3.2 #6: Batería de frecuencias, búsqueda y motor global experimental | 12 ramas |
| `05ecba39d4` | `4cf168130b` | Nepantla | 2026-12-07 | Nepantla Motor 0.3.1 #5: Pruebas PCM16, PCM24 y Float32 y fondo fijo del laboratorio | 12 ramas |
| `86fd14ea94` | `5764a8eb40` | Nepantla | 2026-12-07 | Nepantla Motor 0.3.0 #4: Symphonia 0.6.1 y remuestreadores SoXr y Rubato | 12 ramas |
| `01e9eefac3` | `40101b6f0f` | Nepantla | 2026-12-07 | Nepantla Interfaz 0.8.3 #2: Corrige cierre en lista de canciones y reproductor transparente sin portada | 12 ramas |
| `51c4dd9843` | `93a2410908` | Nepantla | 2026-12-07 | Nepantla Interfaz 0.8.2 #1: Corrige cierre al quedar vacío un álbum | 12 ramas |
| `f117eee235` | `0fa64a913c` | Nepantla | 2026-12-06 | Nepantla Motor 0.2.1 #3: Ajustes laboratorio | 12 ramas |
| `d1a0210aa7` | `b94308c0cc` | Nepantla | 2026-12-05 | Laboratorio: import de rememberSaveable | 12 ramas |
| `23accb120a` | `89971861b6` | Nepantla | 2026-12-05 | Consola de diagnóstico del motor, informe .nadreport/.txt y FileProvider | 12 ramas |
| `8cde28cfc6` | `e1bb904f3f` | Nepantla | 2026-12-05 | Motor 0.2: contratos, diagnóstico, decodificador, salidas AAudio/cpal y sesión | 12 ramas |
| `84b3f3dc14` | `84a6599b09` | Nepantla | 2026-12-05 | compilarMotor encuentra solo el NDK de Android Studio | 12 ramas |
| `ee542f38ec` | `1ea26637a9` | Nepantla | 2026-12-05 | Motor: empaquetar libc++_shared (Oboe), compilarlo desde Android Studio con Rust; solo APK debug | 12 ramas |
| `840fd17bbc` | `1b5bb53946` | Nepantla | 2026-12-05 | Motor: proteger el puente JNI de R8 y mostrar el motivo si no carga; Ajustes con scroll | 12 ramas |
| `0cef6cbb30` | `cf2c2078d4` | Nepantla | 2026-12-05 | Mostrar las librerías nativas dentro del APK | 12 ramas |
| `dc9fb75553` | `f36148b76c` | Nepantla | 2026-12-05 | Motor Nepantla fase 1: decodificador Symphonia + salida AAudio en Rust, Laboratorio en Ajustes | 12 ramas |
| `145b6128b2` | `5794d94fd3` | Nepantla | 2026-12-05 | keystore.properties también se busca dentro de app/ | 12 ramas |
| `a4cb0cb25f` | `1e7ec5a0fe` | Nepantla | 2026-12-05 | Revisar la firma con apksigner | 12 ramas |
| `122b08f1ee` | `06e58d333d` | Nepantla | 2026-12-05 | Firma AndrewDev fija: GitHub Actions (secretos) y PC (keystore.properties) | 12 ramas |
| `eaf449f62c` | `53e353b5fc` | Nepantla | 2026-12-04 | Motor de color HCT opcional, portadas blanco y negro más estrictas, 16:9 como tarjeta y velocidad/tono suaves | 12 ramas |
| `31ad0522a0` | `051343f2fa` | Nepantla | 2026-12-04 | Inicio con perfil, portada normal o ligera, íconos de barra estables y APK optimizada | 12 ramas |
| `69c6fca26b` | `e17706cab7` | Nepantla | 2026-12-04 | Portada del reproductor ligera, íconos de barra en hojas y diálogos, paleta monocromática | 12 ramas |
| `6524611661` | `f71a862cf6` | Nepantla | 2026-12-04 | Submenús del reproductor como hojas Expressive: fila, temporizador, detalles, velocidad y tono | 12 ramas |
| `1a9c7df052` | `2cdfb861ff` | Nepantla | 2026-12-04 | Panel de selección: encabezado como antes; colapsar solo baja la hoja (sin encoger ni flotar) | 12 ramas |
| `482b4109e5` | `33dd213437` | Nepantla | 2026-12-04 | Limpieza y optimización de GPU; encabezado del panel de selección con más aire | 12 ramas |
| `1ebff1b59c` | `177f49ddc9` | Nepantla | 2026-12-04 | Panel de selección colapsable con favoritos y eliminar, submenús del reproductor y portada a resolución completa | 12 ramas |
| `02188e8f43` | `1366504295` | Nepantla | 2026-12-03 | Biblioteca: estabilidad, posición conservada, selección múltiple e índice A–Z | 12 ramas |
| `992d5b56ed` | `f360ea5f52` | Nepantla | 2026-12-03 | Reproductor: modo claro real, título centrado y bajada estilo Apple Music | 12 ramas |
| `41d833f1c2` | `c205522d4a` | Nepantla | 2026-12-03 | Import faltante en Musica.kt | 12 ramas |
| `8aaa7c644a` | `bdc730073c` | Nepantla | 2026-12-03 | Modo día: reproductor oscuro y barras del sistema legibles; portadas nítidas; FLAC bien detectado | 12 ramas |
| `7f4545b585` | `9a5f479057` | Nepantla | 2026-12-03 | Reutilizar FormaPoligono existente | 12 ramas |
| `1e780f708d` | `c5f4b44d9c` | Nepantla | 2026-12-03 | Insignia: galleta de 7 lados con graphics-shapes (MaterialShapes es interno en esta versión) | 12 ramas |
| `a7577bdb4a` | `d6c479e05f` | Nepantla | 2026-12-03 | Reproductor principal, insignia de calidad, ajustes de audio y correcciones de Biblioteca/álbum | 12 ramas |
| `41118c532d` | `b52b2aac65` | Nepantla | 2026-12-02 | Edge-to-edge global, barra de pestañas de vidrio y tiempos alineados en álbum | 12 ramas |
| `d583cfa195` | `29a66258f5` | Nepantla | 2026-12-02 | Álbum de borde a borde con portada desenfocada y mini reproductor de vidrio esmerilado | 12 ramas |
| `3144cf7408` | `d5803b5d5a` | Nepantla | 2026-12-02 | Mini reproductor: gestos arreglados, barra para adelantar, fondo esmerilado; álbum más vivo; barra de notificaciones transparente | 12 ramas |
| `bd8b0df815` | `d8e9966136` | Nepantla | 2026-12-02 | Import faltante en PantallaAlbum | 12 ramas |
| `3f66029a64` | `c32e12eb53` | Nepantla | 2026-12-02 | Pantalla de álbum, menús con fila y color de portada, audiolibros, cerrar mini reproductor deslizando | 12 ramas |
| `44b96a104a` | `45bd14fb58` | Nepantla | 2026-12-02 | Agregar imports faltantes | 12 ramas |
| `a851dee04e` | `4e3d74929b` | Nepantla | 2026-12-02 | Pestañas Radio y Playlist con íconos animados; píldoras de Biblioteca flotantes | 12 ramas |
| `b5785a5b3d` | `51a15c6a02` | Nepantla | 2026-12-02 | Agregar GitHub Actions para compilar la APK | 12 ramas |
| `a420631dfa` | `80c8309eed` | Nepantla | 2026-12-02 | Inicio Alpha | 12 ramas |
