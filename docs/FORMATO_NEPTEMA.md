# Formato `.neptema` (tema de Nepantla), versión 1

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
mini        { barra: abajo; botones: sueltos; }
navegacion  { indicador: no; }
album       { fondo: degradado; titulo: izquierda; filas: lisas; }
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
| | `insignia` | `si` o `no`: la de calidad |
| `mini` | `estilo` | `flotante` o `pegado` a los lados |
| | `esquinas` | 0 a 32 (28; pegado, 0) |
| | `barra` | `arriba`, `abajo` u `oculta` |
| | `botones` | `bloques` o `sueltos` |
| `navegacion` | `estilo` | `pegada` o `flotante` |
| | `etiquetas`, `indicador` | `si` o `no`: los nombres, y el fondo de la pestaña abierta |
| | `color` | `acento` o `texto`: el de la pestaña abierta |
| `album` | `portada` | 40 % a 100 % del ancho (72 %) |
| | `esquinas` | 0 a 48: las de la portada (36) |
| | `fondo` | `portada`, `degradado` o `liso`, como en `reproductor`. Con los dos últimos, la lista va sin su panel |
| | `titulo` | `centro` o `izquierda` |
| | `botones` | `pildora`, `circulo`, `par` (dos grises, con el acento) o `lleno` (dos, el primero del color del texto) |
| | `filas` | `tarjetas`, `lisas` o `lineas` |
| | `numeros`, `duracion` | `si` o `no`, con `lisas` o `lineas` |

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

El código: `TemaPropio.kt` (leer, escribir y contraste), `FuenteTema.kt` (revisar la fuente y el ZIP), `FuentesTema.kt` (guardarlas), `CambioDeTema.kt` (la animación), `TemasUsuario.kt` (guardarlos y aplicarlos) y `PantallaTemas.kt`.
