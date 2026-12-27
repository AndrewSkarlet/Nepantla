# Estado de los temas

Andrew pidió el 25 de diciembre de 2026 temas y extensiones hechos por la gente. El 26, que se avanzara en una de tres cosas (conexión por internet, temas o
extensiones); se escogieron los temas. Ese día agregó que quiere «libertad de modificar todo», con CSS o con JavaScript en una máquina virtual.

## Hecho (interfaz 0.10.0). Sin probar en un teléfono

- Archivos `.neptema`, parecidos al CSS: [FORMATO_NEPTEMA.md](FORMATO_NEPTEMA.md). Colores, fondo y degradados, letra, esquinas y portada de fondo.
- En Ajustes › Temas (hasta la interfaz 0.20.0, «Extensiones y temas»), y en Apariencia: escoger, crear (con controles o escribiendo el código), abrir, compartir y guardar en un archivo.
- Cinco de muestra: Xochimilco, Cempasúchil, Talavera, Terminal y Obsidiana. **Los nombres y colores los propuso Claude; faltan de aprobar.**
- De fábrica no hay ninguno puesto, y todo se ve como antes. Entran en el respaldo `.nep`.
- PlaylistDJ no usa el tema: conserva sus colores.

**Falta ver en un teléfono:** cada muestra de noche y de día, en Inicio, Biblioteca, un álbum, un artista, el reproductor, la radio y los diálogos; «Esquinas» en 0;
el editor con el teclado abierto; y abrir un tema que llegó por mensaje.

**Límites:** «Esquinas» cambia las tarjetas, los botones en grupo, los menús y los diálogos; las portadas y algunas piezas sueltas conservan las suyas. El
reproductor sigue pintando su fondo con la portada o con el acento del tema. Los colores que significan algo (Hi-Res, errores, avisos) no cambian.

## Segunda parte (app 0.11.0, interfaz 0.15.0). Sin probar en un teléfono

Andrew, 27 de diciembre de 2026: le gustan los temas y quiere que hagan más. Pidió que cambien la barra de reproducción «y eso», una animación al cambiar, fuente
propia, las variantes, y las barritas como las de «Velocidad y tono». Los cinco sencillos se quedan como están. Las variantes, «sin copiar, solo que se parezcan
mucho», con lo que tiene la app. Y un tema morado, ZoeTheme, arriba de los otros.

- Un tema cambia el reproductor, el mini reproductor y la barra de abajo (partes `reproductor`, `mini` y `navegacion`), sin programas: es el nivel 2 de abajo.
- **ZoeTheme**, morado, el primero de la lista.
- **NepantlaFy, NepantlaBuz y NepantlaMusic**: los colores y el acomodo recuerdan a Spotify, Qobuz y Apple Music. No llevan sus logos, íconos ni tipografías. Se
  hicieron de memoria y con notas de prensa, sin las apps delante: **falta que Andrew diga qué tanto se parecen**. NepantlaMusic lleva el acento rosa de
  siempre; la Apple Music 7.0 de Android (octubre de 2026) lo tiene azul.
- Fuente propia: `.ttf` u `.otf`, hasta 5 MB. Se revisa y se arma de nuevo antes de guardarla. Va en el `.neptema` y en el respaldo `.nep`.
- La animación: un círculo que crece desde donde se tocó. Con las animaciones apagadas, el cambio es de golpe.

**Falta ver en un teléfono:** cada variante, de noche y de día, con portadas claras, oscuras y panorámicas; el reproductor en una pantalla chica; la animación, que
no se trabe; una fuente de verdad; y restaurar un `.nep` con fuente.

## La letra de la app (interfaz 0.17.0). Sin probar en un teléfono

Andrew, 27 de diciembre de 2026: Google Sans por defecto, la de uso libre, y después la del sistema. Está en Apariencia › Letra; un tema puede pedir cualquiera de las dos.

- La de Google Fonts es OFL 1.1 y sin nombre reservado: se puede recortar y repartir con la app, con su licencia. Está en «Ver licencias».
- Entera pesa 5 MB. `tools/fuentes/google_sans.py` deja 318 KB: latino (también vietnamita), griego y cirílico, de 400 a 700 de grosor. Lo demás lo pone el teléfono.
- El recorte quita las uniones que dibujan el logo de Google: la licencia es de las letras, no de la marca.

## Ajustes de Andrew (27 dic 2026, interfaz 0.18.0)

- Probó los temas en su teléfono: «todo bien», salvo NepantlaBuz con títulos largos. Se le quita el sello de calidad, el título se centra de verdad y se achica antes de
  cortarse, y la «E» va con el artista. Lo mismo en los otros con la portada en tarjeta.
- Sin tema, el aspecto se llama «Nepantla Expresive» (así lo escribió).
- Color: solo Clásico y Vibrante, cada uno con Suave, Fiel y Vivo, y Sistema. Se quitaron la hoja «Estilo de color», el ámbar fijo y los estilos Contenido y Expresivo.
  Clásico no tenía intensidades: «Fiel» es como era, y las otras dos cambian su saturación. Vibrante lleva las tres que ya había.
- Con un tema puesto, esas opciones se apagan, y «Reiniciar tema» lo quita.

## NepantlaFy oscuro, y los álbumes de cada variante (interfaz 0.20.0)

Andrew, 27 de diciembre de 2026: NepantlaFy tiene que ser siempre negro, como la app original, con una opción para el modo claro; y los álbumes tienen que
cambiar con cada variante, como en sus apps.

- `modo: noche` en un tema: se ve oscuro aunque el teléfono esté de día. «Modo claro», en Apariencia y en Temas, lo pone claro; mientras tanto, Día, Noche y
  Automático no responden. Solo lo lleva NepantlaFy.
- El velo de las tres variantes es de 100 %: el fondo es de un solo color. Con 90 %, la portada lo teñía y NepantlaFy se veía verdoso (visto en el emulador).
- La parte `album`: NepantlaFy, con un tono de la portada arriba, el título a la izquierda, el botón verde a la derecha y las canciones sin número;
  NepantlaBuz, fondo liso, dos botones, números, duración y líneas; NepantlaMusic, portada grande al centro, dos botones grises y líneas.
- Las listas cambian igual, y la página de un artista toma el fondo.
- Se hicieron de memoria: en internet no se encontró una descripción completa de esas pantallas. **Falta que Andrew diga qué tanto se parecen.** El álbum de la Apple
  Music de 2026 lleva detrás un color de la portada; NepantlaMusic lo lleva liso.

## Temas con JavaScript: evaluado, sin hacer

La interfaz es nativa (Compose). No hay una página a la que aplicarle CSS o JavaScript: un programa solo podría cambiar lo que la app le ofrezca.

| Nivel | Qué permite | Riesgo |
|---|---|---|
| 1. `.neptema` (hecho) | Colores, letra, formas y fondo | Casi ninguno: son datos |
| 2. Más propiedades, sin programas (hecho en parte) | El reproductor, el mini, la barra de abajo y la fuente. Falta: secciones de Inicio, imágenes de fondo | Bajo. Cada una se conecta en la app |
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
