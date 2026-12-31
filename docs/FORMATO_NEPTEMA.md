# Formato `.neptema` (tema de Nepantla), versión 1

Esta es la referencia, con todo lo que se puede escribir. Para hacer un tema desde cero, con ejemplos: [GUIA_TEMAS.md](GUIA_TEMAS.md).

Un `.neptema` es un archivo de texto en UTF-8 con la forma del CSS: una parte de la app, y entre llaves sus propiedades. No es CSS completo: Nepantla
no es una página web, y solo entiende lo de estas tablas.

```css
/* Un comentario */
tema    { version: 1; nombre: "Xochimilco"; autor: "Ana"; }
color   { acento: #FF9EB5; secundario: #7FD6B8; }
noche   { fondo: degradado(#0B2A2B, #0A1B1F); tarjetas: #14393A; texto: #E6F5EF; }
dia     { acento: #B4235A; fondo: #E3F6EF; tarjetas: #D2EBE2; texto: #0F2E2A; }
letra   { tipo: serifa; tamano: 105%; }
formas  { esquinas: 12; }
portada { velo: 70%; desenfoque: 60; }
reproductor { barra: linea; indicador: punto; color-barra: texto; controles: sueltos; portada: tarjeta; }
mini        { barra: abajo; botones: sueltos; piezas: portada textos favorita reproducir; }
navegacion  { indicador: no; pestanas: inicio buscar biblioteca ajustes; nombre-biblioteca: "Mis discos"; }
inicio      { encabezado: perfil saludo; secciones: encabezado accesos vuelve nuevas; }
biblioteca  { filas: lisas; portada: 48; }
notificacion { botones: favorita anterior reproducir siguiente; }
album       { fondo: degradado; titulo: izquierda; filas: lisas; }
widget      { acomodo: llena; controles: sueltos; anterior: no; }
widget-noche { fondo: degradado(#14393A, #0A1B1F); acento: #FFD27A; }
```

| Parte | Propiedad | Valor | Si falta |
|---|---|---|---|
| `tema` | `version` | 1. **Obligatoria** | No se abre |
| | `nombre`, `autor` | Hasta 40 letras. Dos con el mismo nombre son el mismo tema | «Tema sin nombre», y sin autor |
| | `modo` | `automatico`, o `noche`: siempre oscuro, aunque el teléfono esté de día. La persona puede encender «Modo claro», que usa la parte `dia` | `automatico` |
| `color` | `acento`, `secundario`, `terciario` | Un color, para la noche y el día | El acento lo pone la portada, como siempre |
| `noche`, `dia` | `acento`, `secundario`, `terciario` | Un color. Manda sobre el de `color` | El de `color` |
| | `fondo` | Un color, o `degradado(…)` con 2 a 4, de arriba abajo | El de Nepantla |
| | `tarjetas`, `texto` | Un color | Salen del fondo |
| `letra` | `tipo` | `google-sans`, `sistema`, `serifa`, `maquina` o `cursiva` | La que tenga la app en Apariencia |
| | `tamano` | 90 % a 115 % | 100 % |
| | `fuente` | La huella SHA-256 de su archivo, que viaja con el tema. Se pone con «Fuente propia», en el editor. Manda sobre `tipo` | Ninguna |
| `formas` | `esquinas` | 0 a 32: las de una tarjeta. Las demás guardan la proporción | 24 |
| `portada` | `velo` | 40 % a 100 %: qué tan tapada va la portada de fondo (100 %, solo el color) | 55 % (75 % antes de Android 12) |
| | `desenfoque` | 0 a 100 | 60 |

El reproductor, el mini, la barra de abajo y los álbumes. Lo que falta queda como en Nepantla Expresive, el aspecto sin tema: la primera opción de cada una.

| Parte | Propiedad | Valor |
|---|---|---|
| `reproductor` | `barra` | `onda` o `linea` |
| | `indicador` | `raya`, `punto` o `ninguno`: lo que marca por dónde va |
| | `grosor` | 2 a 14 (4). En el mini, hasta 6 |
| | `color-barra` | `acento` o `texto`. También el volumen |
| | `controles` | `bloques` o `sueltos` (íconos sin fondo) |
| | `boton` | `circulo` o `solo`. El de reproducir, con `sueltos` |
| | `color-boton` | `acento` o `texto`, con `sueltos` |
| | `aleatorio` | `abajo` o `junto` a los controles, con `sueltos`. Va con repetir |
| | `portada` | `completa` (de borde a borde) o `tarjeta` |
| | `pausa` | `igual` o `encoge`: la tarjeta, cuando la música se detiene |
| | `fondo` | `portada` (difuminada), `degradado` (un tono de la portada que baja al fondo del tema) o `liso` |
| | `titulo` | `izquierda` o `centro` |
| | `insignia` | `si` o `no`: la de calidad. Con `acomodo` no cuenta: ahí se pone la pieza |
| | `encabezado`, `acomodo` | Las piezas de arriba y las de abajo de la portada: [Piezas](#piezas) |
| | `margen` | 12 a 36: el espacio a los lados (20) |
| | `esquinas` | 0 a 48: las de la portada en `tarjeta` (20) |
| `mini` | `estilo` | `flotante` o `pegado` a los lados |
| | `esquinas` | 0 a 32 (28; pegado, 0) |
| | `barra` | `arriba`, `abajo` u `oculta` |
| | `botones` | `bloques` o `sueltos` |
| | `piezas` | Qué lleva y en qué orden: [Piezas](#piezas) |
| | `portada` | 32 a 64: su tamaño (56). Al escribirlo, el mini queda más bajo |
| | `fondo` | `vidrio`, `portada` (el color de la que suena) o `liso`. Solo si el mini va aparte de las pestañas: con `estilo` en `mini` o en `navegacion` |
| `navegacion` | `estilo` | `pegada` o `flotante` |
| | `etiquetas`, `indicador` | `si` o `no`: los nombres, y el fondo de la pestaña abierta |
| | `color` | `acento` o `texto`: el de la pestaña abierta |
| | `fondo` | `vidrio` o `liso` (el fondo del tema). Con `estilo` en `mini` o en `navegacion` |
| | `pestanas` | Cuáles y en qué orden: [Piezas](#piezas) |
| | `nombre-inicio`, `nombre-biblioteca`, `nombre-sonido`, `nombre-radio`, `nombre-ajustes`, `nombre-buscar` | Cómo se llama esa pestaña, y el título de su pantalla: hasta 14 letras. El de Inicio, con `saludo: nombre` |
| `inicio` | `encabezado`, `secciones` | Lo de arriba, y lo que sigue de arriba abajo: [Piezas](#piezas) |
| | `saludo` | `hora` («Buenas tardes») o `nombre` (el de la pestaña) |
| | `titulos` | `chicos` (del acento) o `grandes` (del texto) |
| | `portadas` | 96 a 200: el tamaño de las que se deslizan (132) |
| | `mezclas` | `carrusel` o `tarjetas` |
| `biblioteca` | `secciones` | `barra`, `fichas` o `texto`: Canciones, Álbumes, Artistas y Listas |
| | `filas` | `tarjetas`, `lisas` o `lineas`. Las de Biblioteca, la búsqueda, los artistas y las listas completas de Inicio |
| | `portada` | 40 a 64: la de cada fila (52) |
| | `esquinas-portada` | 0 a 32 (12) |
| | `boton` | `si` o `no`: el de reproducir de cada canción. Sin él se toca la fila, y la que suena conserva sus barritas |
| `notificacion` | `botones` | [Piezas](#piezas) |
| | `tinte` | 0 % a 60 %: cuánto del acento del tema se le pone encima a la portada. Vale desde la siguiente canción, y también se ve en la pantalla de bloqueo |
| `album` | `portada` | 40 % a 100 % del ancho (72 %) |
| | `esquinas` | 0 a 48: las de la portada (36) |
| | `fondo` | `portada`, `degradado` o `liso`, como en `reproductor`. Con los dos últimos, la lista va sin su panel |
| | `titulo` | `centro` o `izquierda` |
| | `botones` | `pildora`, `circulo`, `par` (dos grises, con el acento) o `lleno` (dos, el primero del color del texto) |
| | `filas` | `tarjetas`, `lisas` o `lineas` |
| | `numeros`, `duracion` | `si` o `no`, con `lisas` o `lineas` |

## Piezas

Una pantalla se arma escribiendo los nombres de lo que lleva. **Un espacio pone la siguiente pieza a un lado; una coma empieza otro renglón.** Lo que no se
escribe no sale. `ninguno` lo deja vacío. Si falta la propiedad entera, la pantalla queda como viene.

```css
reproductor {
  encabezado: cerrar contexto mas;
  acomodo: titulos(24) favorita,
           barra,
           transcurrido espacio duracion,
           aleatorio anterior reproducir(72) siguiente repetir;
}
```

- Un número entre paréntesis es su tamaño: `reproducir(80)`. Sin él, el de siempre. Si un renglón no cabe en el teléfono, se achica entero.
- `espacio` empuja lo que sigue hacia el otro lado. `hueco(30)` deja 30 vacíos; solo en su renglón, los deja hacia abajo. Son los únicos que se pueden repetir.
- Hasta 9 renglones de 7 piezas. Donde solo hay un renglón (todo lo que no es `acomodo`), las comas no cuentan.
- Una pieza que no existe, repetida o que no cabe se salta y se dice; las demás se quedan.

| Dónde | Piezas |
|---|---|
| `reproductor`: `encabezado` y `acomodo` | **Textos:** `titulos` (título y artista), `titulo`, `artista`, `album` (al tocarlo, lo abre), `contexto` («Reproduciendo de» y el álbum). Su número es la letra, de 12 a 40 |
| | **Avance:** `barra`, `transcurrido`, `duracion`, `restante` |
| | **Botones**, de 40 a 96: `anterior`, `reproducir`, `siguiente`, `aleatorio`, `repetir`, `favorita`, `letra`, `fila`, `salida`, `agregar`, `compartir`, `temporizador`, `ecualizador`, `velocidad`, `visualizador`, `detalles`, `mas`, `cerrar` |
| | **Lo demás:** `calidad` (la píldora con el formato), `insignia`, `volumen`, `espacio`, `hueco` |
| `mini`: `piezas` | `portada`, `textos`, `anterior`, `reproducir`, `siguiente`, `favorita`, `salida`, `agregar`, `espacio` |
| `navegacion`: `pestanas` | `inicio`, `biblioteca`, `sonido`, `radio`, `ajustes`, y `buscar`, que abre la búsqueda de Biblioteca |
| `inicio`: `encabezado` | `perfil`, `saludo`, `ajolote`, `juntos`, `buscar`, `ajustes`, `espacio` |
| `inicio`: `secciones` | `encabezado`, `accesos` (Favoritas y los últimos discos, de dos en dos), `mezclas`, `hechas`, `audiolibros`, `vuelve`, `nuevas` |
| `notificacion`: `botones` | `anterior`, `reproducir`, `siguiente`, `favorita`, `aleatorio`, `repetir`, `cerrar` |

Lo que la app cuida, diga lo que diga el tema:

- **Ajustes siempre se puede abrir**, porque ahí se quita el tema. Si no está en `pestanas`, ni arriba en un Inicio que sí esté, se agrega a la barra.
- **Esconder no es perder.** Las pestañas que falten salen al final de Ajustes. El reproductor se cierra también deslizándolo hacia abajo o con Atrás.
- Las estrellas y los pulgares salen si la persona los encendió, y el volumen se puede esconder desde «Más opciones» aunque el tema lo ponga.
- El reproductor de radio no usa `encabezado`, `acomodo` ni `piezas`: sus botones son otros.

### La notificación

Desde Android 13 la dibuja el sistema, y una app solo escoge los botones y la portada. **No se pueden cambiar su letra, sus colores, su forma ni sus textos.**

- Caben cinco botones: `reproducir`, uno a cada lado y dos más. El escrito justo antes de `reproducir` va a su izquierda, y el de después, a su derecha. Los demás
  van en los dos lugares que quedan, en su orden; si sobran, no salen.
- `anterior` y `siguiente` los pone Android. Para quitarlos hay que poner otro en su lugar: `favorita reproducir cerrar`.
- En Android 12 o menos, y en algunas marcas, el acomodo puede ser otro. El reloj y el auto deciden los suyos.
- `favorita` no sale mientras se controla otro teléfono.

## El widget

El de la pantalla de inicio del teléfono. **No hace falta escribirlo**: lo que falte sale del resto del tema, como dice la última columna.

| Parte | Propiedad | Valor | Si falta |
|---|---|---|---|
| `widget` | `acomodo` | `lado` (la portada a un lado), `centro` (la portada arriba) o `llena` (la portada llena el widget, y el texto va encima, abajo) | `lado` |
| | `fondo` | `portada` (difuminada), `degradado` (un tono de la portada que baja al fondo) o `liso`. Con `llena` no cuenta | El de `reproductor`; liso si «Portada de fondo» está apagada |
| | `esquinas` | 0 a 40 | Las de `formas` (sin ellas, 28) |
| | `portada` | `si` o `no`. Con `llena` no cuenta | `si` |
| | `esquinas-portada` | 0 a 40 | Dos tercios de `esquinas` |
| | `titulo` | `izquierda` o `centro` | El de `reproductor` |
| | `artista`, `anterior`, `siguiente` | `si` o `no`: si se ven. El de reproducir va siempre | `si` |
| | `controles` | `bloques` o `sueltos` (íconos sin fondo) | Los de `reproductor`, y si no, los de `mini` |
| | `boton` | `circulo` o `solo`, con `sueltos` | El de `reproductor` |
| | `color-boton` | `acento` o `texto` | El de `reproductor` |
| `widget-noche`, `widget-dia` | `acento`, `texto` | Un color | El del tema; sin él, el de la portada o el de Nepantla |
| | `fondo` | Un color, o `degradado(…)` con 2 a 4 | El del tema |
| | `tarjetas` | Un color: el de los botones que no son el principal, con `bloques` | El de las tarjetas del tema |

- **El tamaño lo escoge la persona**, al estirarlo. En un solo renglón se usa siempre una barra, y `centro` necesita unos tres renglones; si no cabe, va como `lado`.
  En lo más chico se quitan primero «anterior» y luego «siguiente».
- La letra toma `tipo` y `tamano` de `letra`. **La fuente propia y Google Sans no salen en el widget**: lo dibuja la pantalla de inicio, que solo tiene las de Android.
- Los colores pasan por la misma revisión que los demás, también con una portada muy clara o muy oscura detrás. El negro AMOLED manda sobre `fondo`.
- `velo` y `desenfoque`, de `portada`, valen también aquí.
- No tiene barra de avance: habría que despertar al teléfono cada segundo.
- Una versión de Nepantla anterior a la 0.30.0 se salta estas partes y lo dice.

`album` vale para los álbumes y las listas. La página de un artista toma de ahí solo el fondo.

El reproductor de radio conserva sus controles; solo toma la barra de volumen y las formas.

- Los colores van como `#RGB` o `#RRGGBB`. Todo es opcional, menos la versión.
- Los acentos y la eñe no importan: `día`, `tamaño` y `línea` también valen.
- Un número fuera de sus límites se lleva al más cercano.

## Lo que hace la app con él

- **Lo que no conoce se salta y se dice**, sin rechazar el tema. Un error de escritura (una llave sin cerrar) sí lo rechaza, y dice en qué línea.
- **Siempre se puede leer.** El fondo y las tarjetas de noche se oscurecen, y los de día se aclaran, hasta un límite. El texto se ajusta hasta un contraste de 4.5 y
  los acentos hasta 3 (WCAG); además, el texto de noche siempre es claro, y el de día, oscuro. Un color que ya cumple va tal cual. El velo sube si con una portada muy clara (o muy oscura, de día) no se leería.
- El negro AMOLED manda sobre el fondo del tema.
- Una versión de Nepantla anterior a la 0.36.0 se salta las piezas, `inicio`, `biblioteca` y `notificacion`, y lo dice. El tema abre con lo demás.
- Al guardarlo se escribe de nuevo: los comentarios y lo que no se conoce no se conservan.

## Con fuente propia

Un tema sin fuente es su texto. Con ella, el `.neptema` es un ZIP con `tema.css` y `fuente.ttf`, y nada más. Vale la fuente que viene, no la que diga el texto.
Si no sirve, el tema se abre sin ella y se dice.

Se aceptan `.ttf` y `.otf` de hasta 5 MB. No `.ttc` (varias juntas), `.woff` ni las que solo traen dibujos. Las variables se quedan en su grosor normal.

## Seguridad

El archivo puede ser de cualquiera. No lleva código, enlaces ni imágenes. Se lee de una pasada, sin recursión y con un tope de 64 000 letras.
Al nombre y al autor se les quitan los saltos de línea y las marcas que voltean el texto.

Una fuente la abre código de Android en C++, así que se revisa antes: que sus tablas quepan en el archivo y que sus letras estén dentro. Después se arma otra solo con
las tablas que dibujan letras, y esa es la que se guarda, con su huella por nombre. No es una garantía. Si tres veces seguidas la app no llega a los cuatro segundos
con una fuente puesta, ese tema se quita solo.

El código: `TemaPropio.kt` (leer, escribir y contraste), `AcomodoTema.kt` (las piezas), `PiezasReproductor.kt` (las del reproductor), `NotificacionDeTema.kt`, `PiezasDeTema.kt` (escogerlas con el dedo), `FuenteTema.kt` (revisar la fuente y el ZIP), `FuentesTema.kt` (guardarlas), `CambioDeTema.kt` (la animación), `TemasUsuario.kt` (guardarlos y aplicarlos) y `PantallaTemas.kt`. El widget: `AspectoWidget.kt` (qué le toca con cada tema), `DibujoWidget.kt` y `WidgetNepantla.kt`.
