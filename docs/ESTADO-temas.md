# Estado de los temas

Andrew pidió el 25 de diciembre de 2026 temas y extensiones hechos por la gente. El 26, que se avanzara en una de tres cosas (conexión por internet, temas o
extensiones); se escogieron los temas. Ese día agregó que quiere «libertad de modificar todo», con CSS o con JavaScript en una máquina virtual.

## Hecho (interfaz 0.10.0). Sin probar en un teléfono

- Archivos `.neptema`, parecidos al CSS: [FORMATO_NEPTEMA.md](FORMATO_NEPTEMA.md). Colores, fondo y degradados, letra, esquinas y portada de fondo.
- En Ajustes › Extensiones y temas, y en Apariencia: escoger, crear (con controles o escribiendo el código), abrir, compartir y guardar en un archivo.
- Cinco de muestra: Xochimilco, Cempasúchil, Talavera, Terminal y Obsidiana. **Los nombres y colores los propuso Claude; faltan de aprobar.**
- De fábrica no hay ninguno puesto, y todo se ve como antes. Entran en el respaldo `.nep`.
- PlaylistDJ no usa el tema: conserva sus colores.

**Falta ver en un teléfono:** cada muestra de noche y de día, en Inicio, Biblioteca, un álbum, un artista, el reproductor, la radio y los diálogos; «Esquinas» en 0;
el editor con el teclado abierto; y abrir un tema que llegó por mensaje.

**Límites:** «Esquinas» cambia las tarjetas, los botones en grupo, los menús y los diálogos; las portadas y algunas piezas sueltas conservan las suyas. El
reproductor sigue pintando su fondo con la portada o con el acento del tema. Los colores que significan algo (Hi-Res, errores, avisos) no cambian.

## Temas con JavaScript: evaluado, sin hacer

La interfaz es nativa (Compose). No hay una página a la que aplicarle CSS o JavaScript: un programa solo podría cambiar lo que la app le ofrezca.

| Nivel | Qué permite | Riesgo |
|---|---|---|
| 1. `.neptema` (hecho) | Colores, letra, formas y fondo | Casi ninguno: son datos |
| 2. Más propiedades, sin programas | Acomodar u ocultar secciones de Inicio y botones del reproductor, tamaños, imágenes de fondo | Bajo. Cada una se conecta en la app |
| 3. JavaScript que calcula un tema | Colores que cambian con la hora, la canción o el ritmo | Medio: programa ajeno, aunque aislado. Gasta mientras corre |
| 4. JavaScript que dibuja pantallas | Casi todo | Alto. Puede imitar una pantalla de la app; cada versión de Nepantla puede romperlo. Pide su propio proyecto |

**Medido el 26 de diciembre de 2026 en la PC, no en un teléfono**, con QuickJS (licencia MIT) desde Python:

- La biblioteca, para PC de 64 bits y sin símbolos: 1.06 MB, 0.5 MB comprimida.
- Empezar: 0.2 ms, y unos 0.9 MB de memoria.
- Una función que calcula ocho colores: 12 µs. Llamarla 60 veces por segundo ocupa menos del 0.1 % de un núcleo. **Lo que gastaría batería es volver a pintar la
  pantalla 60 veces por segundo, no el JavaScript.** Eso solo se sabe midiéndolo en un teléfono.
- Un ciclo sin fin se cortó a los 50 ms, y uno que llenaba la memoria, en 16 MB. No tiene red ni archivos si la app no se los da.

La otra opción es `androidx.javascriptengine`, de Google: corre en un proceso aparte, usa el WebView del teléfono y casi no pesa, pero no está en todos los
teléfonos: hay que preguntar si lo soporta. QuickJS correría dentro de la app, y una falla suya de seguridad quedaría dentro de Nepantla.

**Propuesta de Claude, sin aprobar:** el nivel 1 en la RC; el 2 después, según lo que pida Andrew; el 3 como experimento en su propia rama, con
`androidx.javascriptengine`, y el 4, no por ahora.
