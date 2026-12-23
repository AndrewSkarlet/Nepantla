# Reporte de la interfaz 1.2.0

Fecha: 23-12-2026. Rama `interfaz/1.2.0`. Bloques A, B y C terminados. Sin merge ni PR: hace falta el OK de Andrew.
780 pruebas sin fallas. Probado en el LG G8 (Android 14).

## Correcciones de Andrew sobre el bloque B
- **Contenedores**: cada función lleva su icono en un contenedor y las opciones van en píldoras rellenas (Ajustes, Apariencia, Editar lista, Conectar).
- **Reproductor con video**: volvió la portada borrosa detrás de los controles. Se calcula una vez, no en cada cuadro (24 ms por cuadro en el G8).
- **Álbum con video**: el video se queda quieto y sube la tarjeta de pistas.

## Bloque C
| Pantalla | Qué hay |
|---|---|
| Inicio de Ajustes | Secciones nuevas, Simple/Avanzado (con aviso la primera vez) y ajolote |
| Audio y salida | Simple (Exacto, Cálido, Flexible), A tu gusto y Avanzado. Incluye lo que estaba en «Salidas» |
| Motor y mezcla | Lo de «Sonido», solo en Avanzado |
| Biblioteca | Avance, buscar cambios, reconstruir y «Analizar mi música» |
| Analizar mi música | Pausar y seguir, solo mientras carga, archivos dañados, corregir BPM y tonalidad de cualquier canción |
| Perfil | Este mes / Mes pasado / Todo, Mis dispositivos, Lo más escuchado y «Ver top 5» |
| Acerca de | Novedades, creador, reportar, créditos (con Signalsmith Stretch) |
| Icono | La imagen provisional completa, sin cambiar el dibujo |

## Avisan «Próximamente»
Conectar teléfonos, reproducir radio, velocidad, cambio de canción y volumen por lista, ecualizador por dispositivo, política de privacidad, código fuente,
licencias completas, mandar un reporte, extensiones, AudioTrack y USB exclusivo.

## Decisiones para revisar
- `READ_MEDIA_VIDEO` es un permiso nuevo. Solo se pide desde Apariencia, y sirve para los `cover.mp4` fuera de las carpetas elegidas.
- La búsqueda de cambios no se puede cancelar, así que no se puso el botón «Cancelar» de la maqueta.
- El texto de Novedades lo escribí a partir de los commits: conviene leerlo antes de publicar.

## Correcciones de Andrew sobre el bloque C (hechas en la nube)
- **Video de la portada: SIGUE SIN FUNCIONAR** en el teléfono de Andrew (APK de `43b5d77`). El cambio de `a9060aa` se hizo sin poder reproducir el
  fallo; ver «Pendiente: el video» abajo.
- **Línea clara arriba con video**: la portada de abajo ya no se dibuja cuando el video la tapa, el video sobra 1 % por lado, el reproductor
  baja en pixeles enteros y el relleno de la lista del Álbum empieza en la última pista. Falta verlo en un teléfono.
- **Álbum**: el velo de abajo empieza más tarde (60 % en vez de 45 %) y el de arriba es más corto.
- **Analizar mi música**: «Volver a analizar» para toda la música y para una canción, y el aviso «Playlists por ritmo» (Próximamente).
- **Espacios**: la misma separación entre bloques y el mismo margen interior en todas las páginas de Ajustes; los botones de una fila miden lo
  mismo si caben; los textos de los botones conectados se achican en vez de cortarse («Mes pasado»).

## Ecualizador (hecho en la nube)
- Las dos pantallas de `Main.dc.html` y `EqLista.dc.html`: gráfico y paramétrico (8 tipos, 16 filtros, los rangos de siempre), curva de Core, ajustes
  rápidos, perfiles (renombrar, duplicar, exportar, borrar), importar .txt y «Establecer a esta lista».
- «Establecer EQ» en el menú de una canción y al elegir una sola. «Tus ecualizadores» y «Restablecer todos los EQ» al final del global.
- «Aplicar automáticamente con» una salida: Próximamente.
- Se quitaron las dos pantallas temporales, con sus «perfiles de prueba»; en Importar hay un ejemplo.
- Probado en la PC con Core de verdad (curva, preamp y arrastrar una banda). Falta oírlo en un teléfono.

## Pendiente: el video (`VideoPortada.kt`), con el teléfono por adb
1. Precisar el fallo: si no arranca nunca o si se detiene al poner una canción, y si pasa en el Álbum, en el Reproductor o en los dos.
2. `adb logcat -s NepantlaVideo`: dice «No se pudo abrir» o «Se detuvo», con la causa. Si no sale nada, el decodificador no falló y el problema está en
   mandar los cuadros o en dibujarlos.
3. Comparar con `501fe5d` (antes del cambio). Si ahí sí arrancaba, lo rompió `a9060aa`. Sospechoso: el siguiente cuadro espera a
   `onSurfaceTextureUpdated`; si ese aviso no llega, tras un segundo se manda uno más y ya no sigue (`insistio`).
4. Si el fallo es el de antes: revisar el cambio de salida entre Álbum y Reproductor (`cambiarSalida`), y si al poner una canción cambia
   `rememberVideoPortada`.
5. Descartar lo simple: «Animaciones» encendidas (en la app y en Android) y el permiso de videos en Apariencia.

## Lo que no se comprobó
- Los estados «En vivo» y «No se pudo conectar» de la radio, y «Controlando …»: no hay función que los provoque.
- Al oído: el estilo Cálido (sí se vio que el motor quedó en fase mínima y siguió sonando) y el ecualizador por lista.
- Un análisis completo ni una reconstrucción de la biblioteca: se vieron las pantallas, pero no se corrieron con tu música.
- Otros teléfonos y otros tamaños de pantalla.

## Para seguir en la nube
- Clonar la rama `interfaz/1.2.0`. Leer `docs/diseno/PENDIENTE.md` (reglas), este reporte y la sección «Interfaz 1.2.0» de `docs/CONTRATO_INTERFAZ.md`.
- Pruebas: `./gradlew :app:testDebugUnitTest`. Pide el SDK de Android y Java 17 o posterior.
- Sin Rust y cargo-ndk la app compila, pero sin motor: no reproduce. Lo que se tenga que oír o ver en un teléfono se prueba en la PC.
