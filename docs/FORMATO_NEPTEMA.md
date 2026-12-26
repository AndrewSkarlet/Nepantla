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
```

| Parte | Propiedad | Valor | Si falta |
|---|---|---|---|
| `tema` | `version` | 1. **Obligatoria** | No se abre |
| | `nombre`, `autor` | Hasta 40 letras. Dos con el mismo nombre son el mismo tema | «Tema sin nombre», y sin autor |
| `color` | `acento`, `secundario`, `terciario` | Un color, para la noche y el día | El acento lo pone la portada, como siempre |
| `noche`, `dia` | `acento`, `secundario`, `terciario` | Un color. Manda sobre el de `color` | El de `color` |
| | `fondo` | Un color, o `degradado(…)` con 2 a 4, de arriba abajo | El de Nepantla |
| | `tarjetas`, `texto` | Un color | Salen del fondo |
| `letra` | `tipo` | `sistema`, `serifa`, `maquina` o `cursiva` | La del sistema |
| | `tamano` | 90 % a 115 % | 100 % |
| `formas` | `esquinas` | 0 a 32: las de una tarjeta. Las demás guardan la proporción | 24 |
| `portada` | `velo` | 40 % a 95 %: qué tan tapada va la portada de fondo | 55 % (75 % antes de Android 12) |
| | `desenfoque` | 0 a 100 | 60 |

- Los colores van como `#RGB` o `#RRGGBB`. Todo es opcional, menos la versión.
- `día` y `tamaño`, con su acento y su eñe, también valen.
- Un número fuera de sus límites se lleva al más cercano.

## Lo que hace la app con él

- **Lo que no conoce se salta y se dice**, sin rechazar el tema. Un error de escritura (una llave sin cerrar) sí lo rechaza, y dice en qué línea.
- **Siempre se puede leer.** El fondo y las tarjetas de noche se oscurecen, y los de día se aclaran, hasta un límite. El texto se ajusta hasta un contraste de 4.5 y
  los acentos hasta 3 (WCAG); además, el texto de noche siempre es claro, y el de día, oscuro. Un color que ya cumple va tal cual. El velo sube si con una portada muy clara (o muy oscura, de día) no se leería.
- El negro AMOLED manda sobre el fondo del tema.
- Al guardarlo se escribe de nuevo: los comentarios y lo que no se conoce no se conservan.

## Seguridad

El archivo puede ser de cualquiera. No lleva código, enlaces, imágenes ni fuentes. Se lee de una pasada, sin recursión y con un tope de 64 000 letras.
Al nombre y al autor se les quitan los saltos de línea y las marcas que voltean el texto.

El código: `TemaPropio.kt` (leer, escribir y contraste), `TemasUsuario.kt` (guardarlos y aplicarlos) y `PantallaTemas.kt`.
