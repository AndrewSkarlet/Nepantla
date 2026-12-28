# Rediseño de la app

Andrew aprobó empezarlo el 28 de diciembre de 2026, sobre unas maquetas. Va por partes, cada una con su APK. Nada se une a `main` sin su orden.

## Las partes

| Parte | Qué lleva | Estado |
|---|---|---|
| 1. La base | Cinco pestañas (Inicio, Biblioteca, Radio, Sonido y Ajustes), mini y pestañas en una pieza, Listas en Biblioteca, Juntos en Inicio y Ajustes, ajolote | App 0.24.0, interfaz 0.29.0. Sin probar en un teléfono |
| 2. Sonido | Ecualizador global, de lista y de canción; su gráfica nueva; temporizador con tiempo a gusto; velocidad con BPM | Falta |
| 3. Reproductor | La fila al deslizar hacia arriba, compartir la letra como imagen y detalles de la canción | Puntuar, en la app 0.25.0 (`Puntuar.kt`). Lo demás, falta |
| 4. Biblioteca y perfil | Lista y artista como el álbum, carpetas, filtros, lupa en Ajustes, perfil y compartirlo | Falta |
| 5. Radio | Carrusel y dial, escuchadas hace poco, carpeta de audiolibros | Falta |
| 6. Después de la RC, si Andrew quiere | Podcasts, radio por país, revisión de calidad con espectro | Sin decidir |

## Decisiones de Andrew (28 de diciembre de 2026)

- El modo de salida son dos botones arriba, BitperfectXMixed y BitPerfect, y Automática en grande abajo. Así van los grupos de varias opciones.
- BitperfectXMixed va en RGB que se mueve, porque es lo personalizado; BitPerfect, en dorado.
- El reproductor grande se queda como está, y el ecualizador conserva su diseño. La onda es la que la app ya genera del audio.
- Los artistas van en forma de galleta, y las listas en cuadrado con cuatro portadas.
- El ajolote, con las branquias más definidas: aprobado ese día.
- Puntuar se cambia entre «Me gusta» y estrellas, y en el reproductor van más pequeños que en la maqueta.

## Elecciones de Claude, por confirmar

- El orden de las pestañas, y que Juntos deje de ser una: es un botón en Inicio y una fila en Ajustes.
- Las de 4 y 5 estrellas cuentan como favoritas, y una favorita sin estrellas vale 5. Ordenar y filtrar por estrellas va en la parte 4.
- La gráfica del ecualizador será la curva sobre las barras.
- Un tema que dice el estilo de su mini reproductor o de su barra los conserva separados, como antes.
