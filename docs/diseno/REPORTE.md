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
- «Volver a revisar» tampoco: lo ya analizado vale mientras el archivo no cambie.
- El texto de Novedades lo escribí a partir de los commits: conviene leerlo antes de publicar.

## Lo que no se comprobó
- Los estados «En vivo» y «No se pudo conectar» de la radio, y «Controlando …»: no hay función que los provoque.
- Al oído: el estilo Cálido (sí se vio que el motor quedó en fase mínima y siguió sonando) y el ecualizador por lista.
- Un análisis completo ni una reconstrucción de la biblioteca: se vieron las pantallas, pero no se corrieron con tu música.
- Otros teléfonos y otros tamaños de pantalla.

## Para seguir en la nube
- Clonar la rama `interfaz/1.2.0`. Leer `docs/diseno/PENDIENTE.md` (reglas), este reporte y la sección «Interfaz 1.2.0» de `docs/CONTRATO_INTERFAZ.md`.
- Pruebas: `./gradlew :app:testDebugUnitTest`. Pide el SDK de Android y Java 17 o posterior.
- Sin Rust y cargo-ndk la app compila, pero sin motor: no reproduce. Lo que se tenga que oír o ver en un teléfono se prueba en la PC.
