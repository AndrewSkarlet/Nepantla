# Cómo hacer un tema para Nepantla

Un tema cambia los colores, la letra y las formas de la app, y también qué lleva cada pantalla, en qué orden y qué se esconde. Es un archivo de texto que termina
en `.neptema`. No lleva programas: no puede leer tu música, usar internet ni pedir permisos.

Esta guía es para empezar. La lista completa de lo que se puede escribir está en [FORMATO_NEPTEMA.md](FORMATO_NEPTEMA.md). Las piezas necesitan Nepantla 0.36.0 o más nueva.

## Dos maneras de hacerlo

**Sin escribir código.** En Ajustes › Temas, crea uno nuevo o edita uno que ya tengas. «Colores» y «Formas» cambian el aspecto; «Piezas» agrega, mueve y quita lo que
lleva cada pantalla, y «Widget» cambia el de la pantalla de inicio. Lo que ves arriba es la vista previa.

**Escribiendo.** En el mismo editor, la pestaña «Código». O en la computadora, con cualquier editor de texto: guárdalo en UTF-8 con nombre `algo.neptema`, pásalo al
teléfono y ábrelo desde Ajustes › Temas. Lo que hagas con los controles sale en «Código», y es la forma más rápida de aprender.

## El primero, en tres líneas

```css
tema  { version: 1; nombre: "Mi tema"; autor: "Tu nombre" }
color { acento: #FF9EB5 }
noche { fondo: #101418 }
```

Solo `version` es obligatoria. **Lo que no escribas queda como en la app**, así que no hace falta copiar un tema entero para cambiar una cosa.

La forma es siempre la misma: el nombre de una parte y, entre llaves, `propiedad: valor` separadas por `;`. Lo que va entre `/*` y `*/` es un comentario.

## Colores de noche y de día

`color` vale siempre; `noche` y `dia` mandan sobre él cuando el teléfono está en uno u otro.

```css
tema    { version: 1; nombre: "Marea"; autor: "Tu nombre" }
color   { acento: #5CE1E6; secundario: #FFB86B }
noche   { fondo: degradado(#0B2A3B, #050B12); tarjetas: #12303F; texto: #E8F6FA }
dia     { acento: #00707A; fondo: #F2FBFC; tarjetas: #DDF0F2; texto: #0C2A30 }
letra   { tipo: serifa; tamano: 105% }
formas  { esquinas: 12 }
portada { velo: 100% }
```

Con `velo: 100%` el fondo es solo tu color; con menos, se asoma la portada. Si un texto no se alcanza a leer sobre tu fondo, la app ajusta el color hasta que se lea.

## Armar una pantalla con piezas

Escribes los nombres de lo que quieres, en orden. **Un espacio pone la siguiente pieza a un lado; una coma empieza otro renglón.** Lo que no escribas no sale.

```css
tema { version: 1; nombre: "Lo justo"; autor: "Tu nombre" }

reproductor {
  portada: tarjeta; controles: sueltos; margen: 24; esquinas: 16;
  encabezado: cerrar espacio mas;
  acomodo: titulos(26) favorita,
           barra,
           transcurrido espacio restante,
           hueco(12),
           anterior(64) reproducir(88) siguiente(64)
}
```

- El número entre paréntesis es el tamaño. Si un renglón no cabe, se achica entero.
- `espacio` empuja lo que sigue hacia el otro lado, y `hueco(12)` deja 12 vacíos.
- `ninguno` deja vacía esa parte: `encabezado: ninguno`.
- Son hasta 9 renglones de 7 piezas.

### El mini reproductor y las pestañas

```css
tema { version: 1; nombre: "Abajo"; autor: "Tu nombre" }

mini {
  estilo: flotante; esquinas: 12; barra: abajo; botones: sueltos;
  piezas: portada textos favorita reproducir; portada: 44; fondo: portada
}
navegacion {
  indicador: no; color: texto;
  pestanas: inicio buscar biblioteca ajustes;
  nombre-biblioteca: "Mis discos"
}
```

Las pestañas que no escribas quedan dentro de Ajustes. Y **Ajustes siempre se puede abrir**: si la quitas, la app la vuelve a poner, porque ahí se quita un tema.

### Inicio y las listas

```css
tema { version: 1; nombre: "Solo discos"; autor: "Tu nombre" }

inicio {
  encabezado: saludo espacio buscar perfil;
  titulos: grandes; portadas: 160; mezclas: tarjetas;
  secciones: encabezado accesos vuelve nuevas
}
biblioteca { secciones: fichas; filas: lisas; portada: 48; esquinas-portada: 4; boton: no }
album      { fondo: degradado; titulo: izquierda; filas: lisas; numeros: no }
```

### La notificación

```css
tema  { version: 1; nombre: "Aviso"; autor: "Tu nombre" }
color { acento: #FFB951 }
notificacion { botones: aleatorio anterior reproducir siguiente favorita; tinte: 25% }
```

Desde Android 13 la dibuja el teléfono. Un tema escoge **hasta cinco botones y el tinte de la portada**; ni la letra, ni los colores, ni los textos se pueden cambiar. El tinte se
ve desde la siguiente canción y usa el acento del tema: si no escribes uno, no hay tinte.

## Uno completo para copiar

Cámbiale el nombre y ve quitando o moviendo cosas.

```css
tema    { version: 1; nombre: "Barro negro"; autor: "Tu nombre" }
color   { acento: #E6A15C }
noche   { fondo: degradado(#1E1A18, #0C0A09); tarjetas: #2A2421; texto: #F6EDE6 }
dia     { acento: #8A4B12; fondo: #FBF5EF; tarjetas: #EFE3D8; texto: #2A1B10 }
formas  { esquinas: 10 }
portada { velo: 100% }

reproductor {
  barra: linea; indicador: punto; grosor: 4; color-barra: texto;
  controles: sueltos; boton: circulo; portada: tarjeta; fondo: degradado;
  margen: 24; esquinas: 10;
  encabezado: cerrar contexto mas;
  acomodo: titulos(24) favorita, barra, transcurrido calidad duracion,
           aleatorio anterior reproducir(72) siguiente repetir,
           letra espacio salida espacio fila
}
mini         { estilo: pegado; barra: arriba; botones: sueltos; piezas: portada textos favorita reproducir; portada: 44; fondo: liso }
navegacion   { indicador: no; pestanas: inicio biblioteca radio ajustes; nombre-inicio: "Portada" }
inicio       { encabezado: perfil saludo; titulos: grandes; secciones: encabezado accesos mezclas vuelve nuevas }
biblioteca   { secciones: texto; filas: lineas; boton: no }
notificacion { botones: anterior reproducir siguiente favorita }
album        { fondo: degradado; titulo: izquierda; filas: lineas }
```

## Antes de compartirlo

- Míralo **de noche y de día**, con una portada clara y una oscura, y con un título muy largo.
- Míralo en un teléfono chico, o con la letra del sistema en grande.
- Revisa que lo que escondiste no te haga falta: el temporizador, la letra o la fila se pueden poner como pieza, o dejar `mas`, que los trae casi todos.
- Si le pones una fuente propia, viaja dentro del archivo: comprueba que su licencia deje repartirla.
- No uses el nombre, el logo ni la tipografía de otra app como si fuera la suya.

Se comparte desde su hoja, en Ajustes › Temas. El autor lo escribe quien hace el tema, y la app no lo comprueba.

## Si algo no sale

| Qué pasa | Por qué |
|---|---|
| No se abre | Falta `tema { version: 1 }`, o hay una llave sin cerrar. La app dice cuál fue |
| Dice que se saltó algo | Esa pieza o propiedad no existe, está repetida o no cabe. El aviso dice cuál, como `mini › piezas › portda`. Lo demás sí se aplica |
| La insignia de calidad no sale | Con `acomodo`, `insignia: si` no cuenta: escribe la pieza `insignia` o `calidad` |
| `fondo` del mini no cambia nada | Hace falta escribir también `estilo` en `mini` o en `navegacion` |
| Falta un botón en la notificación | Caben cinco, y algunas marcas muestran menos |
| La radio sigue igual | Tiene sus propios botones: toma los colores, no las piezas |
| No encuentro cómo quitar el tema | Ajustes › Temas, «Reiniciar tema» |
