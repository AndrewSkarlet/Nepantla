# Diseño de Nepantla (Material 3 Expressive)

## Cómo usar esto
- `pantallas/*.dc.html` es la especificación: textos, colores, tamaños, estados y lo que hace cada botón. NO es código para la app; se recrea en Jetpack Compose.
- `capturas/` muestra cómo se ve cada pantalla (tomadas antes de un arreglo menor: el menú de abajo de Ajustes y Audio va sin subrayado).
- Nombres, portadas, cifras, estaciones y dispositivos son de ejemplo.

## Regla principal: la app actual manda
- NO rediseñar ni reemplazar pantallas que ya existen. Muchas maquetas son copias aproximadas de la app y difieren en detalles: en esos casos se queda como está en la app.
- Solo agregar lo nuevo, usando los componentes, colores, tipografía e iconos que la app ya tiene. La sección "Estilo" de abajo solo describe la maqueta.
- Si algo nuevo obliga a mover o cambiar algo existente, preguntar antes.

## Lo nuevo
- Inicio y Biblioteca: etiquetas Álbum / Single / Canción y Vinyl rip.
- Álbum: cover.mp4 de fondo (igual que ya lo hace el reproductor), Disco n y Lado A/B/C.
- Radio: quitar FM; reproductor de radio en vivo.
- Listas: etiqueta Estándar / Personalizada; en Editar lista, Simple / Avanzada con EQ, velocidad y tono, cambio de canción y volumen parejo por lista.

## Cambios a pantallas existentes que se pidieron en el diseño
Ecualizador y Ajustes (niveles Simple / A tu gusto / Avanzado, mascota, Perfil, Apariencia, Biblioteca, Acerca de, Analizar mi música, Monitor del motor). Antes de tocar cada una, comparar con la app, listar las diferencias y esperar aprobación.

## Funciones que aún no existen o apenas se implementan
Biblioteca compartida y control remoto (Conectar teléfonos, etiqueta "De <teléfono>", filtro por origen).
- Dejar la interfaz lista y conectada a una interfaz de código (contrato) sin lógica real.
- Mantenerla oculta para el usuario hasta que la función esté conectada. No mostrar datos de ejemplo en la app.
- No implementar la red ni modificar lo que ya se esté construyendo para esto.

## Estilo
- Fuente Montserrat. Menú inferior igual en todas: Inicio, Biblioteca, Radio, Listas, Ajustes.
- Ajustes: fondo #130f0a, texto #f0e0cf, acento #ffb951 (sobre él #3f2800), tarjetas #2b241c / #3b3329, secundario #52422a / #ffdeb0, texto tenue #d5c4b0.
- Pantallas de música: fondo #0d0906.
- Botones y campos táctiles de 44 dp o más.

## Pantallas
- Música: Inicio, MiMusica (Biblioteca), Album, AlbumVinilo, Artista, Reproductor, Radio, ReproductorRadio.
- Listas: Playlist, Lista, Favoritas, MisPruebas, EditarLista, EqLista.
- Ajustes: Ajustes, Audio, AudioAvanzado, Main (ecualizador), Motor, Apariencia, Biblioteca, Perfil, Extensiones, Conectar, Analizador, Monitor, Acerca.

## Reglas que no se ven en la maqueta
- Radio: solo internet (sin FM). En vivo: sin barra de avance, aleatorio ni repetir. Si la estación no manda título, ocultar "Está sonando". Si no conecta, avisar "No se pudo conectar" con botón para reintentar.
- cover.mp4: si existe, es el fondo del álbum y del reproductor, en bucle, sin audio, con UN solo reproductor de video para que estén sincronizados. Si no existe, portada normal. Respetar la opción de animaciones apagadas.
- Etiquetas: en Recién agregadas, Álbum / Single / Canción; en la cuadrícula de álbumes solo Single y Vinyl rip; dentro del álbum, Disco n y Lado A/B/C. Sacarlas de los metadatos del archivo; si no hay dato, no inventar etiqueta.
- Lista avanzada: su EQ, velocidad/tono, cambio de canción y volumen parejo aplican solo mientras suena esa lista; al salir vuelven los generales.
- Biblioteca compartida: se mezcla con la local, con la etiqueta "De <teléfono>" y filtro por origen. Si el otro teléfono se desconecta, sus canciones no deben poder quedar como disponibles.
- Extensiones de remuestreadores: aún no existen; no implementarlas.

## Antes de publicar la app
- Resolver libsoxr (LGPL 2.1: .so aparte y su código fuente).
- Publicar el fork Symphonia-Nepantla (MPL 2.0).
- Confirmar la política de privacidad y a dónde llegan los reportes.
